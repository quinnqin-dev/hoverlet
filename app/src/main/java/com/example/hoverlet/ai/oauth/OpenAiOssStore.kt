package com.example.hoverlet.ai.oauth

/**
 * Abstraction over the protected OAuth credential/metadata store so the flow coordinator and
 * connection verifier can be tested without Android Keystore. Production uses
 * [OpenAiOssCredentialStore].
 */
interface OpenAiOssStore {
    fun getOrCreateHostId(profileId: String): String
    fun readMetadata(profileId: String): OpenAiOssSessionMetadata
    fun saveSession(profileId: String, metadata: OpenAiOssSessionMetadata)
    fun saveTokens(profileId: String, tokens: OpenAiOssOAuth.TokenResponse)
    fun readAccessToken(profileId: String): String?
    fun readRefreshToken(profileId: String): String?
    fun readIdToken(profileId: String): String?
    fun hasTokens(profileId: String): Boolean
    /** Clears access/refresh/ID tokens but keeps host ID and issued client ID metadata. */
    fun clearCredentials(profileId: String)
    /** Clears tokens and metadata (disconnect/reconnect from scratch). */
    fun clearSession(profileId: String)
}
