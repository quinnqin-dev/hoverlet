package com.example.hoverlet.settings

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.example.hoverlet.ai.provider.ApiCredential
import com.example.hoverlet.ai.provider.ProviderId
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

class ApiKeyStore(context: Context) {
    private val preferences = context.getSharedPreferences("hoverlet_secret", Context.MODE_PRIVATE)
    private val keyStoreType = "AndroidKeyStore"
    private val legacyAlias = "hoverlet_api_key_v1"

    fun save(providerId: ProviderId, profileId: String = "default", apiKey: String) {
        val normalizedKey = ApiCredential.normalize(apiKey)
        if (normalizedKey.isBlank()) return
        require(!ApiCredential.isMasked(normalizedKey)) { "Masked API key cannot be stored" }
        val scope = scope(providerId, profileId)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key(scope))
        check(
            preferences.edit()
                .putString("$scope.ciphertext", Base64.encodeToString(cipher.doFinal(normalizedKey.toByteArray(StandardCharsets.UTF_8)), Base64.NO_WRAP))
                .putString("$scope.iv", Base64.encodeToString(cipher.iv, Base64.NO_WRAP))
                // Opaque, randomly rotated version so even a same-length credential replacement
                // invalidates an older verification without revealing anything about the secret.
                .putString("$scope.credentialVersion", UUID.randomUUID().toString())
                .commit(),
        ) { "Unable to save provider API key" }
    }

    /**
     * Opaque identifier for the currently stored credential at this scope. It changes on every
     * save (even if the new key has the same length) and disappears when the credential is
     * cleared. Returns an empty string when no version has been recorded yet (legacy entry).
     */
    fun credentialVersion(providerId: ProviderId, profileId: String = "default"): String {
        val scope = scope(providerId, profileId)
        if (!hasStoredCredential(providerId, profileId)) return ""
        return preferences.getString("$scope.credentialVersion", "").orEmpty()
    }

    /** Reports credential presence without decrypting or exposing its contents. */
    fun hasStoredCredential(providerId: ProviderId, profileId: String = "default"): Boolean {
        val scope = scope(providerId, profileId)
        return preferences.contains("$scope.ciphertext") && preferences.contains("$scope.iv")
    }

    fun read(providerId: ProviderId, profileId: String = "default"): String? {
        val scope = scope(providerId, profileId)
        val ciphertext = preferences.getString("$scope.ciphertext", null) ?: return null
        val iv = preferences.getString("$scope.iv", null) ?: return null
        return runCatching {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key(scope), GCMParameterSpec(128, Base64.decode(iv, Base64.NO_WRAP)))
            String(cipher.doFinal(Base64.decode(ciphertext, Base64.NO_WRAP)), StandardCharsets.UTF_8)
        }.getOrNull()
    }

    fun clear(providerId: ProviderId, profileId: String = "default") {
        val scope = scope(providerId, profileId)
        preferences.edit().remove("$scope.ciphertext").remove("$scope.iv").remove("$scope.credentialVersion").apply()
    }

    /** One-time compatibility read for the old global key. Caller must re-save it scoped. */
    fun readLegacy(): String? {
        val ciphertext = preferences.getString("ciphertext", null) ?: return null
        val iv = preferences.getString("iv", null) ?: return null
        return runCatching {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key(legacyAlias), GCMParameterSpec(128, Base64.decode(iv, Base64.NO_WRAP)))
            String(cipher.doFinal(Base64.decode(ciphertext, Base64.NO_WRAP)), StandardCharsets.UTF_8)
        }.getOrNull()
    }

    fun clearLegacy() = preferences.edit().remove("ciphertext").remove("iv").apply()

    private fun scope(providerId: ProviderId, profileId: String): String {
        val safeProfile = profileId.trim()
        require(safeProfile.matches(Regex("[A-Za-z0-9_-]{1,64}"))) { "Invalid credential profile" }
        return "credential_${providerId.serialized}_$safeProfile"
    }

    private fun key(alias: String): SecretKey {
        val store = KeyStore.getInstance(keyStoreType).apply { load(null) }
        (store.getKey(alias, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, keyStoreType)
        generator.init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .build())
        return generator.generateKey()
    }
}
