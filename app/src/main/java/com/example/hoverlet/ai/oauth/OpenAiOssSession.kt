package com.example.hoverlet.ai.oauth

import android.content.Context
import android.content.Intent
import android.net.Uri

/** Persistent, non-secret OAuth metadata saved next to the Keystore credential. */
data class OpenAiOssSessionMetadata(
    val hostId: String,
    val issuedClientId: String? = null,
    val accountSubject: String? = null,
    val accountEmail: String? = null,
    val accountName: String? = null,
    val grantedScopes: List<String> = emptyList(),
    val connectedAtMillis: Long? = null,
    val accessExpiresAtMillis: Long? = null,
    val lastModel: String? = null,
    /** Opaque version of this authorized session; rotates on each new connection, never on refresh. */
    val credentialVersion: String? = null,
) {
    /**
     * Stable opaque credential identifier for diagnostics binding. Falls back to the connection
     * timestamp for legacy metadata written before versions existed; never exposes tokens.
     */
    fun effectiveCredentialVersion(): String? =
        credentialVersion?.takeIf(String::isNotBlank)
            ?: connectedAtMillis?.takeIf { it > 0L }?.let { "legacy-$it" }
}

object OpenAiOssErrorMapper {
    fun mapTokenError(status: Int, code: String?, message: String): OpenAiOssPageFailure = when (code?.lowercase()) {
        "invalid_grant", "invalid_refresh_token", "token_expired", "refresh_token_expired",
        "refresh_token_invalidated", "refresh_token_reused", "invalid_client" -> OpenAiOssPageFailure.TOKEN_EXCHANGE_FAILED
        else -> when (status) {
            400, 401, 403 -> OpenAiOssPageFailure.TOKEN_EXCHANGE_FAILED
            in 500..599 -> OpenAiOssPageFailure.NETWORK
            else -> OpenAiOssPageFailure.UNKNOWN
        }
    }

    fun mapApiError(status: Int, code: String?, message: String): OpenAiOssPageFailure = when (code?.lowercase()) {
        "subscription_sharing_user_not_eligible" -> OpenAiOssPageFailure.USER_NOT_ELIGIBLE
        "subscription_sharing_usage_limit_exceeded" -> OpenAiOssPageFailure.USAGE_LIMIT_EXCEEDED
        "subscription_sharing_usage_unavailable", "subscription_sharing_user_unavailable" -> OpenAiOssPageFailure.USAGE_UNAVAILABLE
        "subscription_sharing_unsupported_capability" -> OpenAiOssPageFailure.UNSUPPORTED_CAPABILITY
        "subscription_sharing_route_not_supported" -> OpenAiOssPageFailure.ROUTE_NOT_SUPPORTED
        "subscription_sharing_invalid_user" -> OpenAiOssPageFailure.AUTHENTICATION_FAILED
        "chatpass_v2_scope_not_authorized", "chatpass_v2_invalid_authorization_context",
        "invalid_api_key", "insufficient_quota" -> OpenAiOssPageFailure.AUTHENTICATION_FAILED
        // Standard provider error codes must not all collapse into "inference failed".
        "model_not_found", "model_unavailable", "model_not_available" -> OpenAiOssPageFailure.MODEL_DISCOVERY_FAILED
        "content_filter", "content_policy_violation", "refusal" -> OpenAiOssPageFailure.CONTENT_FILTERED
        "response_incomplete", "max_output_tokens", "length", "truncated" -> OpenAiOssPageFailure.RESPONSE_TRUNCATED
        "response_failed", "empty_response" -> OpenAiOssPageFailure.PROVIDER_REJECTED
        "rate_limit_exceeded" -> OpenAiOssPageFailure.USAGE_LIMIT_EXCEEDED
        else -> when (status) {
            401, 403 -> OpenAiOssPageFailure.AUTHENTICATION_FAILED
            404 -> OpenAiOssPageFailure.MODEL_DISCOVERY_FAILED
            429 -> OpenAiOssPageFailure.USAGE_LIMIT_EXCEEDED
            in 500..599 -> OpenAiOssPageFailure.USAGE_UNAVAILABLE
            else -> OpenAiOssPageFailure.INFERENCE_FAILED
        }
    }
}

/**
 * Opens the official HTTPS authorize URL in the system browser. Inline WebViews are never used.
 * The page is expected to redirect back to the local 127.0.0.1 loopback listener.
 */
object OpenAiOssBrowser {
    fun isReturnUri(uri: Uri?): Boolean =
        uri != null && isReturnUriParts(uri.scheme, uri.host, uri.path)

    internal fun isReturnUriParts(scheme: String?, host: String?, path: String?): Boolean =
        scheme == "hoverlet" && host == "oauth" && path == "/return"

    fun launch(context: Context, url: String): Boolean {
        val uri = Uri.parse(url)
        val browser = Intent(Intent.ACTION_VIEW, uri).apply {
            addCategory(Intent.CATEGORY_BROWSABLE)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching { context.startActivity(browser) }.isSuccess
    }

    /** Intent filter for the browser-independent "Return to Hoverlet" button. */
    fun returnIntent(): Intent = Intent(Intent.ACTION_VIEW, Uri.parse(OpenAiOssCallbackPages.RETURN_URI)).apply {
        addCategory(Intent.CATEGORY_BROWSABLE)
        addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
    }
}
