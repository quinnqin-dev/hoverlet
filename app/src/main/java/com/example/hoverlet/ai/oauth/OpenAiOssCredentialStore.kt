package com.example.hoverlet.ai.oauth

import com.example.hoverlet.ai.provider.ProviderId
import com.example.hoverlet.settings.ApiKeyStore
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * Android-Keystore-backed store for OSS token-sharing credentials and non-secret session metadata.
 *
 * It reuses ApiKeyStore's AES-GCM AndroidKeyStore implementation under a dedicated credential
 * profile so access, refresh, ID tokens, host ID, and account metadata never land in DataStore,
 * logs, or backups. Tokens are never written to DataStore, diagnostics, or Compose state.
 */
class OpenAiOssCredentialStore internal constructor(
    private val storage: OssCredentialStorage,
    private val newHostId: () -> String = { OpenAiOssOAuth.newHostId(UUID.randomUUID()) },
) : OpenAiOssStore {
    /** Production construction: keystore-backed [ApiKeyStore]. */
    constructor(apiKeyStore: ApiKeyStore, newHostId: () -> String = { OpenAiOssOAuth.newHostId(UUID.randomUUID()) }) :
        this(ApiKeyStoreOssStorage(apiKeyStore), newHostId)

    /** Last successfully parsed metadata per profile, used to survive transient corrupt reads. */
    private val cachedMetadata = java.util.concurrent.ConcurrentHashMap<String, OpenAiOssSessionMetadata>()

    override fun getOrCreateHostId(profileId: String): String {
        val existing = readMetadata(profileId)
        if (existing.hostId.isNotBlank()) return existing.hostId

        val raw = storage.read(OPENAI, scoped("$profileId.metadata"))
        if (raw == null) {
            val hostId = newHostId()
            saveSession(profileId, OpenAiOssSessionMetadata(hostId = hostId))
            return hostId
        }

        val parsed = runCatching { parseMetadata(raw) }.getOrNull()
        val recoverableHostId = if (parsed != null) parsed.hostId else hostIdFromRaw(raw)
        if (recoverableHostId.isNotBlank()) return recoverableHostId

        // Metadata exists but has no usable host ID (unparseable or empty). Preserve any other
        // fields that are still recoverable so creating a new host ID cannot drop the issued
        // client, account identity, granted scopes or expiry.
        val hostId = newHostId()
        if (parsed != null) {
            saveSession(profileId, parsed.copy(hostId = hostId))
        }
        // When the raw entry cannot be parsed at all we must not overwrite it: the safest
        // recoverable action is to hand back the new host ID and let the next successful
        // authorization persist it alongside the fresh registration.
        return hostId
    }

    override fun saveTokens(profileId: String, tokens: OpenAiOssOAuth.TokenResponse) {
        storage.save(OPENAI, scoped("$profileId.access"), tokens.accessToken)
        tokens.refreshToken?.let { storage.save(OPENAI, scoped("$profileId.refresh"), it) }
        tokens.idToken?.let { storage.save(OPENAI, scoped("$profileId.id"), it) }
    }

    override fun saveSession(profileId: String, metadata: OpenAiOssSessionMetadata) {
        val json = JSONObject().apply {
            put("hostId", metadata.hostId)
            metadata.issuedClientId?.let { put("issuedClientId", it) }
            metadata.accountSubject?.let { put("accountSubject", it) }
            metadata.accountEmail?.let { put("accountEmail", it) }
            metadata.accountName?.let { put("accountName", it) }
            put("grantedScopes", JSONArray(metadata.grantedScopes))
            metadata.connectedAtMillis?.let { put("connectedAtMillis", it) }
            metadata.accessExpiresAtMillis?.let { put("accessExpiresAtMillis", it) }
            metadata.lastModel?.let { put("lastModel", it) }
            metadata.credentialVersion?.takeIf(String::isNotBlank)?.let { put("credentialVersion", it) }
        }.toString()
        storage.save(OPENAI, scoped("$profileId.metadata"), json)
        cachedMetadata[profileId] = metadata
    }

    override fun readMetadata(profileId: String): OpenAiOssSessionMetadata {
        val raw = storage.read(OPENAI, scoped("$profileId.metadata"))
        if (raw == null) return OpenAiOssSessionMetadata(hostId = "")
        // If the payload exists but cannot be decrypted/parsed, return what can still be read
        // (host ID, if any) rather than a fully empty metadata object. Callers such as
        // getOrCreateHostId must not treat an unreadable entry as "no registration" and
        // overwrite it with a fresh host ID / empty metadata.
        val parsed = runCatching { parseMetadata(raw) }.getOrNull()
        if (parsed != null) {
            cachedMetadata[profileId] = parsed
            return parsed
        }
        return cachedMetadata[profileId] ?: OpenAiOssSessionMetadata(hostId = hostIdFromRaw(raw))
    }

    override fun readAccessToken(profileId: String): String? = storage.read(OPENAI, scoped("$profileId.access"))

    override fun readRefreshToken(profileId: String): String? = storage.read(OPENAI, scoped("$profileId.refresh"))

    override fun readIdToken(profileId: String): String? = storage.read(OPENAI, scoped("$profileId.id"))

    override fun hasTokens(profileId: String): Boolean = storage.hasStoredCredential(OPENAI, scoped("$profileId.access"))

    override fun clearCredentials(profileId: String) {
        storage.clear(OPENAI, scoped("$profileId.access"))
        storage.clear(OPENAI, scoped("$profileId.refresh"))
        storage.clear(OPENAI, scoped("$profileId.id"))
    }

    override fun clearSession(profileId: String) {
        clearCredentials(profileId)
        storage.clear(OPENAI, scoped("$profileId.metadata"))
    }

    /** Compatibility name for tests/callers that only need to drop credentials. */
    fun clearTokens(profileId: String) = clearCredentials(profileId)

    private fun hostIdFromRaw(raw: String): String {
        val direct = runCatching { JSONObject(raw).optString("hostId").takeIf(String::isNotBlank) }.getOrNull()
        if (direct != null) return direct
        // Fallback: scan for a urn:uuid token so a corrupt/truncated payload still yields a usable
        // host ID instead of an empty metadata object.
        return Regex("urn:uuid:[0-9a-fA-F-]{36}").find(raw)?.value.orEmpty()
    }

    private fun parseMetadata(raw: String): OpenAiOssSessionMetadata {
        val json = JSONObject(raw)
        val scopes = json.optJSONArray("grantedScopes")?.let { array ->
            (0 until array.length()).mapNotNull { array.optString(it).takeIf(String::isNotBlank) }
        }.orEmpty()
        return OpenAiOssSessionMetadata(
            hostId = json.optString("hostId"),
            issuedClientId = json.optString("issuedClientId").takeIf(String::isNotBlank),
            accountSubject = json.optString("accountSubject").takeIf(String::isNotBlank),
            accountEmail = json.optString("accountEmail").takeIf(String::isNotBlank),
            accountName = json.optString("accountName").takeIf(String::isNotBlank),
            grantedScopes = scopes,
            connectedAtMillis = json.optLong("connectedAtMillis").takeIf { it > 0L },
            accessExpiresAtMillis = json.optLong("accessExpiresAtMillis").takeIf { it > 0L },
            lastModel = json.optString("lastModel").takeIf(String::isNotBlank),
            credentialVersion = json.optString("credentialVersion").takeIf(String::isNotBlank),
        )
    }

    private fun scoped(name: String): String = "openai_oss_${name.replace(Regex("[^A-Za-z0-9_-]"), "_")}"

    private companion object {
        val OPENAI = ProviderId.OPENAI
    }
}

/** Raw encrypted key/value storage used by [OpenAiOssCredentialStore]. */
internal interface OssCredentialStorage {
    fun save(providerId: ProviderId, profileId: String, value: String)
    fun read(providerId: ProviderId, profileId: String): String?
    fun hasStoredCredential(providerId: ProviderId, profileId: String): Boolean
    fun clear(providerId: ProviderId, profileId: String)
}

/** Maps the credential store onto the production keystore-backed [ApiKeyStore]. */
internal class ApiKeyStoreOssStorage(private val apiKeyStore: ApiKeyStore) : OssCredentialStorage {
    override fun save(providerId: ProviderId, profileId: String, value: String) =
        apiKeyStore.save(providerId, profileId, value)

    override fun read(providerId: ProviderId, profileId: String): String? = apiKeyStore.read(providerId, profileId)

    override fun hasStoredCredential(providerId: ProviderId, profileId: String): Boolean =
        apiKeyStore.hasStoredCredential(providerId, profileId)

    override fun clear(providerId: ProviderId, profileId: String) = apiKeyStore.clear(providerId, profileId)
}