package com.example.hoverlet.ai.oauth

import com.example.hoverlet.ai.ChatCompletionRequest
import com.example.hoverlet.ai.TypedApiException
import com.example.hoverlet.ai.provider.ApiErrorKind
import com.example.hoverlet.ai.provider.ProviderId
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Uses the saved ChatGPT subscription credentials for model discovery and Responses inference.
 * Tokens are refreshed proactively before expiry and once reactively on HTTP 401. No token or
 * response body is ever logged.
 */
class OpenAiOssSubscriptionClient(
    private val store: OpenAiOssStore,
    private val api: OpenAiOssApi = OpenAiOssApi(),
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val clockMillis: () -> Long = { System.currentTimeMillis() },
    private val profileId: String = "default",
) {
    fun isConnected(): Boolean = store.hasTokens(profileId)

    suspend fun complete(request: ChatCompletionRequest): String = withContext(ioDispatcher) {
        if (request.providerId != ProviderId.OPENAI) {
            throw TypedApiException(ApiErrorKind.CONFIGURATION, "ChatGPT subscription is only available for OpenAI")
        }
        val model = request.model.trim()
        if (model.isEmpty()) throw TypedApiException(ApiErrorKind.CONFIGURATION, "Model is not selected")
        val token = try {
            accessToken(forceRefresh = false, allowAccessFallback = true)
        } catch (typed: TypedApiException) {
            throw typed
        } catch (_: IOException) {
            throw TypedApiException(ApiErrorKind.NETWORK, "Network request failed")
        } ?: throw TypedApiException(ApiErrorKind.CONFIGURATION, "Connect ChatGPT in Settings")
        try {
            api.responsesText(
                accessToken = token,
                model = model,
                prompt = request.userContent,
                instructions = request.systemPrompt,
                timeoutSeconds = request.timeoutSeconds,
                // Only bounded verification requests carry an explicit output cap; normal
                // responses requests keep the OSS flow's minimal shape without sampling fields.
                maxOutputTokens = if (isBoundedTestRequest(request)) request.maxOutputTokens else null,
            )
        } catch (error: OpenAiOssApi.OpenAiOssHttpException) {
            if (error.status == 401) {
                val refreshed = try {
                    accessToken(forceRefresh = true, allowAccessFallback = false)
                } catch (typed: TypedApiException) {
                    throw typed
                } catch (refreshFailure: OpenAiOssApi.OpenAiOssHttpException) {
                    throw mapError(refreshFailure)
                } catch (_: IOException) {
                    throw TypedApiException(ApiErrorKind.NETWORK, "Network request failed")
                } ?: throw TypedApiException(ApiErrorKind.AUTHENTICATION, "ChatGPT session expired")
                try {
                    api.responsesText(
                        accessToken = refreshed,
                        model = model,
                        prompt = request.userContent,
                        instructions = request.systemPrompt,
                        timeoutSeconds = request.timeoutSeconds,
                        maxOutputTokens = if (isBoundedTestRequest(request)) request.maxOutputTokens else null,
                    )
                } catch (retryError: OpenAiOssApi.OpenAiOssHttpException) {
                    throw mapError(retryError)
                } catch (_: IOException) {
                    throw TypedApiException(ApiErrorKind.NETWORK, "Network request failed")
                }
            } else {
                throw mapError(error)
            }
        } catch (_: IOException) {
            throw TypedApiException(ApiErrorKind.NETWORK, "Network request failed")
        }
    }

    suspend fun listModels(): List<OpenAiOssApi.ModelOption>? = withContext(ioDispatcher) {
        val token = runCatching { accessToken(forceRefresh = false, allowAccessFallback = true) }.getOrNull() ?: return@withContext null
        try {
            api.listModels(token)
        } catch (error: OpenAiOssApi.OpenAiOssHttpException) {
            if (error.status == 401) {
                val refreshed = runCatching { accessToken(forceRefresh = true, allowAccessFallback = false) }.getOrNull()
                    ?: return@withContext null
                runCatching { api.listModels(refreshed) }.getOrNull()
            } else {
                null
            }
        } catch (_: Throwable) {
            null
        }
    }

    suspend fun revokeAndClear() = withContext(ioDispatcher) {
        val metadata = store.readMetadata(profileId)
        val refresh = store.readRefreshToken(profileId)
        val clientId = metadata.issuedClientId
        if (!refresh.isNullOrBlank() && !clientId.isNullOrBlank()) {
            runCatching { api.revoke(refresh, clientId) }
        }
        store.clearSession(profileId)
    }

    private val refreshLock = Any()

    private fun accessToken(forceRefresh: Boolean, allowAccessFallback: Boolean): String? = synchronized(refreshLock) {
        val access = store.readAccessToken(profileId)
        val metadata = store.readMetadata(profileId)
        val expiresAt = metadata.accessExpiresAtMillis
        val missingAccess = access.isNullOrBlank()
        val needsRefresh = forceRefresh || missingAccess ||
            (expiresAt != null && expiresAt - clockMillis() <= REFRESH_WINDOW_MILLIS)
        if (!needsRefresh) return access!!
        val refresh = store.readRefreshToken(profileId) ?: return if (forceRefresh || missingAccess) null else access
        val clientId = metadata.issuedClientId ?: return if (forceRefresh || missingAccess) null else access
        return try {
            val forced = forceRefresh || missingAccess
            val tokens = api.refresh(refresh, clientId)
            if (!OpenAiOssOAuth.hasRequiredScopes(tokens.scopes.ifEmpty { metadata.grantedScopes })) {
                throw OpenAiOssApi.OpenAiOssHttpException(403, "required_scope_missing", "Required ChatGPT permissions were not granted")
            }
            store.saveTokens(profileId, tokens.copy(refreshToken = tokens.refreshToken ?: refresh))
            store.saveSession(
                profileId,
                metadata.copy(
                    accessExpiresAtMillis = clockMillis() + TimeUnit.SECONDS.toMillis(tokens.expiresIn.coerceAtLeast(0L)),
                    grantedScopes = tokens.scopes.ifEmpty { metadata.grantedScopes },
                ),
            )
            tokens.accessToken
        } catch (error: OpenAiOssApi.OpenAiOssHttpException) {
            if (isTerminalRefreshError(error.errorCode)) {
                // Only clear credentials if the rotating refresh token we attempted is still the
                // stored one; a concurrent request may have already rotated it successfully.
                if (store.readRefreshToken(profileId) == refresh) store.clearCredentials(profileId)
                // Thrown (rather than returning null) so the proactive and reactive 401 paths
                // surface the same kind for invalid_grant: an invalid refresh token is an
                // authentication failure, not a missing configuration.
                throw TypedApiException(ApiErrorKind.AUTHENTICATION, "ChatGPT session expired; reconnect in Settings")
            } else if (!allowAccessFallback) {
                // A forced/refreshed attempt must fail with the original error even when a stale
                // access token could be substituted, so terminal and transient refresh failures
                // map consistently to the same kind on every path.
                throw error
            } else if (access != null) {
                access
            } else {
                null
            }
        } catch (error: IOException) {
            // A network failure must surface as NETWORK rather than being mistaken for a
            // missing session (CONFIGURATION). Fall back to the cached access token only when
            // the caller allows a stale token and one actually exists.
            if (!allowAccessFallback || access == null) throw error
            access
        } catch (_: Throwable) {
            if (forceRefresh || missingAccess) null else access
        }
    }

    private fun isTerminalRefreshError(code: String?): Boolean = when (code?.lowercase()) {
        "invalid_grant", "invalid_refresh_token", "token_expired", "refresh_token_expired",
        "refresh_token_invalidated", "refresh_token_reused" -> true
        else -> false
    }

    private fun mapError(error: OpenAiOssApi.OpenAiOssHttpException): TypedApiException {
        val code = error.errorCode?.lowercase()
        val kind = when (code) {
            "subscription_sharing_usage_limit_exceeded", "insufficient_quota" -> ApiErrorKind.QUOTA
            "subscription_sharing_user_not_eligible", "subscription_sharing_usage_unavailable",
            "subscription_sharing_user_unavailable" -> ApiErrorKind.QUOTA
            "chatpass_v2_scope_not_authorized", "chatpass_v2_invalid_authorization_context",
            "invalid_api_key", "subscription_sharing_invalid_user" -> ApiErrorKind.AUTHENTICATION
            "subscription_sharing_unsupported_capability", "subscription_sharing_route_not_supported" -> ApiErrorKind.CONFIGURATION
            // Responses stream / provider error codes.
            "content_filter", "content_policy_violation", "refusal" -> ApiErrorKind.CONTENT_FILTER
            "response_incomplete", "max_output_tokens", "incomplete" -> ApiErrorKind.TRUNCATED
            "response_failed", "empty_response", "server_error", "internal_error" -> ApiErrorKind.PROVIDER_ERROR
            "model_not_found", "model_unavailable" -> ApiErrorKind.MODEL_UNAVAILABLE
            "rate_limit_exceeded" -> ApiErrorKind.RATE_LIMIT
            "invalid_request_error", "bad_request", "context_length_exceeded", "invalid_value", "unsupported_parameter" -> ApiErrorKind.PROVIDER_ERROR
            else -> when {
                error.status == 200 -> ApiErrorKind.PROVIDER_ERROR
                error.status == 401 || error.status == 403 -> ApiErrorKind.AUTHENTICATION
                error.status == 402 -> ApiErrorKind.QUOTA
                error.status == 404 -> ApiErrorKind.MODEL_UNAVAILABLE
                error.status == 408 -> ApiErrorKind.TIMEOUT
                error.status == 429 -> ApiErrorKind.RATE_LIMIT
                error.status in 500..599 -> ApiErrorKind.SERVICE_UNAVAILABLE
                else -> ApiErrorKind.INVALID_RESPONSE
            }
        }
        return TypedApiException(kind, error.message ?: "ChatGPT request failed")
    }

    /** True only for the bounded connection-test request (fixed short prompt + explicit cap). */
    private fun isBoundedTestRequest(request: ChatCompletionRequest): Boolean =
        request.userContent == TEST_PROMPT && request.maxOutputTokens <= TEST_MAX_OUTPUT_TOKENS

    private companion object {
        const val REFRESH_WINDOW_MILLIS = 120_000L
        const val TEST_PROMPT = "Reply with OK."
        const val TEST_MAX_OUTPUT_TOKENS = 512
    }

}
