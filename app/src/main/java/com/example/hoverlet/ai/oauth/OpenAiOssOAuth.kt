package com.example.hoverlet.ai.oauth

import org.json.JSONObject
import java.math.BigInteger
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.Signature
import java.security.spec.RSAPublicKeySpec
import java.util.Base64
import java.util.UUID

/**
 * Pure OAuth helpers for OpenAI's open-source "Sign in with ChatGPT" token-sharing flow.
 *
 * This is the public-client OSS flow described at
 * https://developers.openai.com/siwc/token-sharing-open-source/sign-in:
 * dynamic client registration, a 127.0.0.1 loopback callback, PKCE S256, and a persistent
 * ext_agent_host_id. No client secret or partner API key is used.
 */
object OpenAiOssOAuth {
    const val AUTHORIZE_ENDPOINT = "https://auth.openai.com/api/accounts/authorize"
    const val TOKEN_ENDPOINT = "https://auth.openai.com/api/accounts/oauth/token"
    const val REVOKE_ENDPOINT = "https://auth.openai.com/api/accounts/oauth/revoke"
    const val JWKS_URI = "https://auth.openai.com/.well-known/jwks.json"
    const val ISSUER = "https://auth.openai.com"
    const val RESOURCE = "https://api.openai.com/v1"
    const val SCOPE = "openid profile email offline_access resource.invoke chatgpt.tokens.use.direct"
    const val DYNAMIC_CLIENT_ID = "dynamic_agent_client"
    const val APP_NAME_HINT = "Hoverlet"
    const val LOOPBACK_HOST = "127.0.0.1"
    const val LOOPBACK_PATH = "/auth/callback"
    const val DEFAULT_LOOPBACK_PORT = 1455

    data class PendingAuthorization(
        val state: String,
        val nonce: String,
        val codeVerifier: String,
        val redirectUri: String,
    )

    data class CallbackResult(
        val code: String?,
        val state: String?,
        val clientId: String?,
        val scope: String?,
        val error: String?,
        val errorDescription: String?,
    ) {
        val isError: Boolean get() = !error.isNullOrBlank()
        val scopes: List<String>
            get() = scope.orEmpty().split(Regex("\\s+")).map(String::trim).filter(String::isNotEmpty)
    }

    data class TokenResponse(
        val accessToken: String,
        val refreshToken: String?,
        val idToken: String?,
        val tokenType: String?,
        val expiresIn: Long,
        val scope: String?,
        val earliestRefreshAt: String?,
    ) {
        val scopes: List<String>
            get() = scope.orEmpty().split(Regex("\\s+")).map(String::trim).filter(String::isNotEmpty)
    }

    data class VerifiedIdentity(
        val issuer: String,
        val subject: String,
        val audience: String,
        val email: String?,
        val name: String?,
        val expiresAtSeconds: Long,
        val nonce: String?,
    )

    fun createPendingAuthorization(
        redirectUri: String,
        random: SecureRandom = SecureRandom(),
    ): PendingAuthorization {
        require(redirectUri.startsWith("http://$LOOPBACK_HOST:")) {
            "OSS callback must use HTTP loopback on 127.0.0.1"
        }
        return PendingAuthorization(
            state = randomToken(random, 32),
            nonce = randomToken(random, 32),
            codeVerifier = randomToken(random, 64),
            redirectUri = redirectUri,
        )
    }

    fun newHostId(randomUuid: UUID = UUID.randomUUID()): String = "urn:uuid:$randomUuid"

    fun randomToken(random: SecureRandom = SecureRandom(), byteCount: Int = 32): String {
        val bytes = ByteArray(byteCount)
        random.nextBytes(bytes)
        return base64UrlNoPadding(bytes)
    }

    fun codeChallenge(verifier: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(StandardCharsets.US_ASCII))
        return base64UrlNoPadding(digest)
    }

    /** Builds the authorization URL for first-time registration or returning sign-in. */
    fun buildAuthorizeUrl(
        pending: PendingAuthorization,
        hostId: String,
        issuedClientId: String? = null,
        idTokenHint: String? = null,
        loginHint: String? = null,
    ): String {
        val params = linkedMapOf(
            "client_id" to (issuedClientId?.takeIf(String::isNotBlank) ?: DYNAMIC_CLIENT_ID),
            "ext_agent_host_id" to hostId,
            "response_type" to "code",
            "redirect_uri" to pending.redirectUri,
            "scope" to SCOPE,
            "resource" to RESOURCE,
            "state" to pending.state,
            "nonce" to pending.nonce,
            "code_challenge_method" to "S256",
            "code_challenge" to codeChallenge(pending.codeVerifier),
        )
        if (issuedClientId.isNullOrBlank()) {
            params["agent_name_hint"] = APP_NAME_HINT
        }
        if (!idTokenHint.isNullOrBlank()) params["id_token_hint"] = idTokenHint
        if (!loginHint.isNullOrBlank()) params["login_hint"] = loginHint
        return "$AUTHORIZE_ENDPOINT?${encodeForm(params)}"
    }

    /** Parses a raw callback query string and rejects a callback whose state does not match. */
    fun parseCallback(query: String?, expectedState: String): CallbackResult {
        val params = parseQuery(query)
        val returnedState = params["state"]
        require(returnedState == expectedState) { "OAuth state mismatch" }
        return CallbackResult(
            code = params["code"],
            state = returnedState,
            clientId = params["client_id"],
            scope = params["scope"],
            error = params["error"],
            errorDescription = params["error_description"],
        )
    }

    /** Form body for authorization_code exchange; client_id is the issued ID, never the dynamic placeholder. */
    fun buildTokenExchangeForm(
        pending: PendingAuthorization,
        code: String,
        issuedClientId: String,
    ): String {
        require(issuedClientId.isNotBlank() && issuedClientId != DYNAMIC_CLIENT_ID) {
            "Token exchange requires the issued client_id"
        }
        return encodeForm(
            linkedMapOf(
                "grant_type" to "authorization_code",
                "client_id" to issuedClientId,
                "code" to code,
                "code_verifier" to pending.codeVerifier,
                "redirect_uri" to pending.redirectUri,
                "resource" to RESOURCE,
            ),
        )
    }

    fun buildRefreshForm(clientId: String, refreshToken: String): String {
        require(clientId.isNotBlank() && clientId != DYNAMIC_CLIENT_ID) { "Refresh requires issued client_id" }
        return encodeForm(
            linkedMapOf(
                "grant_type" to "refresh_token",
                "client_id" to clientId,
                "refresh_token" to refreshToken,
                "resource" to RESOURCE,
            ),
        )
    }

    fun buildRevokeForm(clientId: String, refreshToken: String): String = encodeForm(
        linkedMapOf(
            "token" to refreshToken,
            "token_type_hint" to "refresh_token",
            "client_id" to clientId,
        ),
    )

    fun parseTokenResponse(raw: String): TokenResponse {
        val json = JSONObject(raw)
        val access = json.optString("access_token")
        require(access.isNotBlank()) { "Token response did not include access_token" }
        return TokenResponse(
            accessToken = access,
            refreshToken = json.optString("refresh_token").takeIf(String::isNotBlank),
            idToken = json.optString("id_token").takeIf(String::isNotBlank),
            tokenType = json.optString("token_type").takeIf(String::isNotBlank),
            expiresIn = json.optLong("expires_in", 3600L),
            scope = json.optString("scope").takeIf(String::isNotBlank),
            earliestRefreshAt = json.optString("earliest_refresh_at").takeIf(String::isNotBlank),
        )
    }

    fun hasPlanScope(scopes: List<String>): Boolean = scopes.any { it == "chatgpt.tokens.use.direct" }

    fun hasRequiredScopes(scopes: List<String>): Boolean =
        hasPlanScope(scopes) && scopes.any { it == "resource.invoke" }

    /**
     * Verifies an ID token against OpenAI's JWKS. The caller validates and persists only the
     * returned identity; raw tokens must never be logged.
     */
    fun verifyIdToken(
        idToken: String,
        jwksJson: String,
        expectedClientId: String,
        expectedNonce: String,
        nowSeconds: Long = System.currentTimeMillis() / 1000L,
        clockSkewSeconds: Long = 60L,
    ): VerifiedIdentity {
        val parts = idToken.split('.')
        require(parts.size == 3) { "ID token is not a JWT" }
        val header = JSONObject(String(decodeBase64Url(parts[0]), StandardCharsets.UTF_8))
        val payload = JSONObject(String(decodeBase64Url(parts[1]), StandardCharsets.UTF_8))
        require(header.optString("alg") == "RS256") { "Unsupported ID token algorithm" }
        val kid = header.optString("kid")
        val keys = JSONObject(jwksJson).optJSONArray("keys") ?: throw IllegalArgumentException("JWKS has no keys")
        var jwk: JSONObject? = null
        for (index in 0 until keys.length()) {
            val candidate = keys.optJSONObject(index) ?: continue
            if (candidate.optString("kty") == "RSA" && (kid.isBlank() || candidate.optString("kid") == kid)) {
                jwk = candidate
                break
            }
        }
        requireNotNull(jwk) { "No matching JWKS key" }
        val modulus = BigInteger(1, decodeBase64Url(jwk.optString("n")))
        val exponent = BigInteger(1, decodeBase64Url(jwk.optString("e")))
        val publicKey = KeyFactory.getInstance("RSA").generatePublic(RSAPublicKeySpec(modulus, exponent))
        val verifier = Signature.getInstance("SHA256withRSA")
        verifier.initVerify(publicKey)
        verifier.update("${parts[0]}.${parts[1]}".toByteArray(StandardCharsets.US_ASCII))
        require(verifier.verify(decodeBase64Url(parts[2]))) { "ID token signature is invalid" }

        val issuer = payload.optString("iss")
        require(issuer == ISSUER) { "ID token issuer mismatch" }
        require(audienceMatches(payload.opt("aud"), expectedClientId)) { "ID token audience mismatch" }
        val exp = payload.optLong("exp", 0L)
        require(exp > nowSeconds - clockSkewSeconds) { "ID token is expired" }
        val tokenNonce = payload.optString("nonce")
        require(tokenNonce == expectedNonce) { "ID token nonce mismatch" }
        val subject = payload.optString("sub")
        require(subject.isNotBlank()) { "ID token has no subject" }
        return VerifiedIdentity(
            issuer = issuer,
            subject = subject,
            audience = expectedClientId,
            email = payload.optString("email").takeIf(String::isNotBlank),
            name = payload.optString("name").takeIf(String::isNotBlank),
            expiresAtSeconds = exp,
            nonce = tokenNonce,
        )
    }

    private fun audienceMatches(aud: Any?, expectedClientId: String): Boolean = when (aud) {
        is String -> aud == expectedClientId
        is org.json.JSONArray -> (0 until aud.length()).any { aud.optString(it) == expectedClientId }
        else -> false
    }

    private fun encodeForm(params: Map<String, String>): String = params.entries.joinToString("&") {
        "${URLEncoder.encode(it.key, "UTF-8")}=${URLEncoder.encode(it.value, "UTF-8")}"
    }

    private fun parseQuery(query: String?): Map<String, String> {
        if (query.isNullOrBlank()) return emptyMap()
        return query.split('&').mapNotNull { pair ->
            val index = pair.indexOf('=')
            if (index <= 0) null else {
                val key = java.net.URLDecoder.decode(pair.substring(0, index), "UTF-8")
                val value = java.net.URLDecoder.decode(pair.substring(index + 1), "UTF-8")
                key to value
            }
        }.toMap()
    }

    private fun base64UrlNoPadding(bytes: ByteArray): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)

    private fun decodeBase64Url(value: String): ByteArray =
        Base64.getUrlDecoder().decode(value)
}
