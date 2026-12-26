package com.example.hoverlet.ai.oauth

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Connection verification after authorization: official model discovery followed by one minimal
 * real Responses request. Only a successful inference moves the state to CONNECTION_SUCCESS.
 */
class OpenAiOssConnectionVerifier(
    private val store: OpenAiOssStore,
    private val api: OpenAiOssApi,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val clockMillis: () -> Long = { System.currentTimeMillis() },
) {
    /** Aborts an in-flight model discovery/inference network call if the transport supports it. */
    fun cancel() {
        api.cancelActiveCall()
    }

    suspend fun discoverAndVerify(
        profileId: String,
        preferredModel: String? = null,
        prompt: String = "Reply with OK.",
        isCancelled: () -> Boolean = { false },
        onState: (OpenAiOssFlowState) -> Unit,
    ): OpenAiOssFlowState = withContext(ioDispatcher) {
        if (isCancelled()) {
            return@withContext fail(onState, OpenAiOssPageFailure.CANCELLED, OpenAiOssFlowState(selectedModel = preferredModel))
        }
        val accessToken = refreshIfNeeded(profileId)
            ?: return@withContext fail(onState, OpenAiOssPageFailure.NOT_CONNECTED, OpenAiOssFlowState(selectedModel = preferredModel))
        val authorizedState = OpenAiOssFlowState(
            status = OpenAiOssStatus.CONNECTING,
            grantedScopes = store.readMetadata(profileId).grantedScopes,
            selectedModel = preferredModel,
        )
        onState(authorizedState)
        val models = try {
            api.listModels(accessToken).also { if (it.isEmpty()) return@withContext fail(onState, OpenAiOssPageFailure.NO_MODELS, authorizedState) }
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (error: OpenAiOssApi.OpenAiOssHttpException) {
            val failure = OpenAiOssErrorMapper.mapApiError(error.status, error.errorCode, error.message.orEmpty())
            return@withContext fail(onState, failure, authorizedState, errorCode = error.errorCode)
        } catch (_: java.io.IOException) {
            if (isCancelled()) return@withContext fail(onState, OpenAiOssPageFailure.CANCELLED, authorizedState)
            return@withContext fail(onState, OpenAiOssPageFailure.NETWORK, authorizedState)
        } catch (_: Throwable) {
            return@withContext fail(onState, OpenAiOssPageFailure.MODEL_DISCOVERY_FAILED, authorizedState)
        }
        if (isCancelled()) {
            return@withContext fail(onState, OpenAiOssPageFailure.CANCELLED, authorizedState, models = models)
        }
        val selected = preferredModel?.takeIf { candidate -> models.any { it.slug == candidate } }
            ?: models.first().slug
        try {
            api.responsesText(accessToken, selected, prompt)
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (error: OpenAiOssApi.OpenAiOssHttpException) {
            val failure = OpenAiOssErrorMapper.mapApiError(error.status, error.errorCode, error.message.orEmpty())
            return@withContext fail(onState, failure, authorizedState, models = models, selected = selected, errorCode = error.errorCode)
        } catch (_: java.io.IOException) {
            if (isCancelled()) {
                return@withContext fail(onState, OpenAiOssPageFailure.CANCELLED, authorizedState, models = models, selected = selected)
            }
            return@withContext fail(onState, OpenAiOssPageFailure.NETWORK, authorizedState, models = models, selected = selected)
        } catch (_: Throwable) {
            return@withContext fail(onState, OpenAiOssPageFailure.INFERENCE_FAILED, authorizedState, models = models, selected = selected)
        }
        if (isCancelled()) {
            return@withContext fail(onState, OpenAiOssPageFailure.CANCELLED, authorizedState, models = models, selected = selected)
        }
        updateMetadata(profileId, selected)
        val success = OpenAiOssFlowState(
            status = OpenAiOssStatus.CONNECTION_SUCCESS,
            grantedScopes = store.readMetadata(profileId).grantedScopes,
            models = models,
            selectedModel = selected,
            connectedModel = selected,
        )
        onState(success)
        success
    }

    /**
     * Best-effort refresh using the rotating refresh token and issued client ID. Unusable refresh
     * tokens are cleared so the user must reconnect; temporary network or server failures keep them.
     */
    private fun refreshIfNeeded(profileId: String): String? {
        val access = store.readAccessToken(profileId) ?: return null
        val metadata = store.readMetadata(profileId)
        val expiresAt = metadata.accessExpiresAtMillis
        // Refresh proactively only when expiry is known and close; otherwise try current token.
        if (expiresAt != null && expiresAt - clockMillis() > REFRESH_WINDOW_MILLIS) return access
        val refresh = store.readRefreshToken(profileId) ?: return access
        val clientId = metadata.issuedClientId ?: return access
        return try {
            val tokens = api.refresh(refresh, clientId)
            store.saveTokens(profileId, tokens.copy(refreshToken = tokens.refreshToken ?: refresh))
            store.saveSession(
                profileId,
                metadata.copy(
                    accessExpiresAtMillis = clockMillis() + java.util.concurrent.TimeUnit.SECONDS.toMillis(tokens.expiresIn.coerceAtLeast(0L)),
                    grantedScopes = tokens.scopes.ifEmpty { metadata.grantedScopes },
                ),
            )
            tokens.accessToken
        } catch (error: OpenAiOssApi.OpenAiOssHttpException) {
            if (isTerminalRefreshError(error.errorCode)) {
                if (store.readRefreshToken(profileId) == refresh) store.clearCredentials(profileId)
                null
            } else {
                access
            }
        } catch (_: Throwable) {
            access
        }
    }

    private fun isTerminalRefreshError(code: String?): Boolean = when (code?.lowercase()) {
        "invalid_grant", "invalid_refresh_token", "token_expired", "refresh_token_expired",
        "refresh_token_invalidated", "refresh_token_reused" -> true
        else -> false
    }

    private companion object {
        const val REFRESH_WINDOW_MILLIS = 120_000L
    }

    private fun updateMetadata(profileId: String, model: String) {
        val current = store.readMetadata(profileId)
        if (current.hostId.isBlank()) return
        runCatching { store.saveSession(profileId, current.copy(lastModel = model)) }
    }

    private fun fail(
        onState: (OpenAiOssFlowState) -> Unit,
        failure: OpenAiOssPageFailure,
        fallback: OpenAiOssFlowState = OpenAiOssFlowState(),
        models: List<OpenAiOssApi.ModelOption> = emptyList(),
        selected: String? = fallback.selectedModel,
        errorCode: String? = null,
    ): OpenAiOssFlowState {
        val state = fallback.copy(
            status = OpenAiOssStatus.CONNECTION_FAILED,
            failure = failure,
            models = models,
            selectedModel = selected,
            errorCode = errorCode,
        )
        onState(state)
        return state
    }
}
