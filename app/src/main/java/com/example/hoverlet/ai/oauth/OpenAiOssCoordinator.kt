package com.example.hoverlet.ai.oauth

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Orchestrates the official OSS Sign in with ChatGPT flow and the two distinct post-login
 * verification gates:
 *
 *  1. Authorization (callback + token exchange + ID token validation + secure storage), and
 *  2. Connection (official model discovery + real Responses inference).
 *
 * Statuses are intentionally separate: a callback alone never marks authorization successful, and
 * authorization success never marks the AI connection verified. The loopback listener is always
 * released when an attempt finishes, fails, times out, or is cancelled.
 */
enum class OpenAiOssStatus {
    IDLE,
    AUTHORIZING,
    AUTHORIZATION_SUCCESS,
    CONNECTING,
    CONNECTION_SUCCESS,
    AUTHORIZATION_FAILED,
    CONNECTION_FAILED,
}

data class OpenAiOssFlowState(
    val status: OpenAiOssStatus = OpenAiOssStatus.IDLE,
    val failure: OpenAiOssPageFailure? = null,
    val grantedScopes: List<String> = emptyList(),
    val models: List<OpenAiOssApi.ModelOption> = emptyList(),
    val selectedModel: String? = null,
    val connectedModel: String? = null,
    val errorCode: String? = null,
    val languageTag: String? = null,
) {
    val authorizing: Boolean get() = status == OpenAiOssStatus.AUTHORIZING
    val connecting: Boolean get() = status == OpenAiOssStatus.CONNECTING
    val authorizationSucceeded: Boolean get() = status == OpenAiOssStatus.AUTHORIZATION_SUCCESS ||
        status == OpenAiOssStatus.CONNECTING || status == OpenAiOssStatus.CONNECTION_SUCCESS ||
        status == OpenAiOssStatus.CONNECTION_FAILED
    val connectionSucceeded: Boolean get() = status == OpenAiOssStatus.CONNECTION_SUCCESS
}

fun interface OpenAiOssBrowserLauncher {
    fun launch(url: String): Boolean
}

object OpenAiOssBrowsers {
    @Suppress("UNUSED_VARIABLE")
    val NO_OP = OpenAiOssBrowserLauncher { false }
}

private class AttemptHandle(
    val token: String,
    val listener: LoopbackCallbackServer,
) {
    val active = AtomicBoolean(true)
}

/**
 * Owns one interactive authorization attempt at a time. [authorize] opens the system browser and
 * suspends while the user completes (or cancels) sign-in. [cancel] releases the loopback listener
 * and prevents any in-flight token exchange result from being stored; a late result is ignored.
 */
class OpenAiOssOAuthCoordinator(
    private val store: OpenAiOssStore,
    private val api: OpenAiOssApi,
    private val browser: OpenAiOssBrowserLauncher,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val clockMillis: () -> Long = { System.currentTimeMillis() },
    private val loopbackFactory: () -> LoopbackCallbackServer = { LoopbackCallbackServer() },
    private val random: (redirectUri: String) -> OpenAiOssOAuth.PendingAuthorization =
        { redirectUri -> OpenAiOssOAuth.createPendingAuthorization(redirectUri) },
    private val idTokenVerifier: (idToken: String, jwksJson: String, clientId: String, nonce: String, nowSeconds: Long) -> OpenAiOssOAuth.VerifiedIdentity =
        OpenAiOssOAuth::verifyIdToken,
) {
    private val lock = Any()
    private var activeAttempt: AttemptHandle? = null

    suspend fun authorize(
        profileId: String,
        languageTag: String? = null,
        timeoutMillis: Long = TimeUnit.MINUTES.toMillis(5),
        onState: (OpenAiOssFlowState) -> Unit,
    ): OpenAiOssFlowState = withContext(ioDispatcher) {
        val listener = try {
            loopbackFactory()
        } catch (_: Throwable) {
            return@withContext fail(onState, languageTag, OpenAiOssPageFailure.BROWSER_UNAVAILABLE)
        }
        val attempt = AttemptHandle(OpenAiOssOAuth.randomToken(byteCount = 16), listener)
        val superseded: AttemptHandle?
        synchronized(lock) {
            superseded = activeAttempt
            activeAttempt = attempt
        }
        // Starting a new attempt supersedes and cancels any older one. Flip the active flag
        // under the same lock processCallback uses so an in-flight exchange cannot persist
        // credentials after supersession.
        superseded?.let { old ->
            synchronized(lock) { old.active.set(false) }
            runCatching { old.listener.close() }
        }
        onState(OpenAiOssFlowState(status = OpenAiOssStatus.AUTHORIZING, languageTag = languageTag))
        try {
            val pending = random(listener.redirectUri)
            val hostId = store.getOrCreateHostId(profileId)
            val metadata = store.readMetadata(profileId)
            val issuedClientId = metadata.issuedClientId
            val existingIdToken = store.readIdToken(profileId)
            val authorizeUrl = OpenAiOssOAuth.buildAuthorizeUrl(
                pending = pending,
                hostId = hostId,
                issuedClientId = issuedClientId,
                idTokenHint = existingIdToken,
            )
            if (!browser.launch(authorizeUrl)) {
                return@withContext fail(onState, languageTag, OpenAiOssPageFailure.BROWSER_UNAVAILABLE)
            }
            val outcome = listener.awaitCallbackPage(
                expectedState = pending.state,
                languageTag = languageTag,
                timeoutMillis = timeoutMillis,
            ) { callback ->
                processCallback(profileId, pending, metadata, callback, languageTag, attempt)
            }
            if (!attempt.active.get()) {
                return@withContext cancelledResult(onState, languageTag, attempt)
            }
            val result = outcome.pageResult
            if (result.isSuccess) {
                val next = OpenAiOssFlowState(
                    status = OpenAiOssStatus.AUTHORIZATION_SUCCESS,
                    grantedScopes = store.readMetadata(profileId).grantedScopes.ifEmpty { outcome.callback.scopes },
                    languageTag = languageTag,
                )
                onState(next)
                next
            } else {
                fail(onState, languageTag, result.failure ?: OpenAiOssPageFailure.UNKNOWN, result.errorCode)
            }
        } catch (_: kotlinx.coroutines.CancellationException) {
            cancelledResult(onState, languageTag, attempt)
            throw kotlinx.coroutines.CancellationException("OAuth authorization cancelled")
        } catch (timeout: LoopbackCallbackServer.CallbackTimeoutException) {
            attempt.active.set(false)
            fail(onState, languageTag, OpenAiOssPageFailure.TIMEOUT)
        } catch (state: LoopbackCallbackServer.StateMismatchException) {
            attempt.active.set(false)
            fail(onState, languageTag, OpenAiOssPageFailure.STATE_MISMATCH)
        } catch (_: java.io.IOException) {
            if (!attempt.active.get()) {
                cancelledResult(onState, languageTag, attempt)
            } else {
                attempt.active.set(false)
                fail(onState, languageTag, OpenAiOssPageFailure.NETWORK)
            }
        } catch (_: Throwable) {
            if (!attempt.active.get()) {
                cancelledResult(onState, languageTag, attempt)
            } else {
                attempt.active.set(false)
                fail(onState, languageTag, OpenAiOssPageFailure.UNKNOWN)
            }
        } finally {
            attempt.active.set(false)
            synchronized(lock) {
                if (activeAttempt === attempt) activeAttempt = null
            }
            runCatching { listener.close() }
        }
    }

    private fun cancelledResult(
        onState: (OpenAiOssFlowState) -> Unit,
        languageTag: String?,
        attempt: AttemptHandle,
    ): OpenAiOssFlowState {
        // Only emit a cancelled state if this attempt is still the current one; a superseded
        // attempt must never overwrite the newer attempt's UI state.
        val state = synchronized(lock) {
            if (activeAttempt !== attempt && activeAttempt != null) return OpenAiOssFlowState(status = OpenAiOssStatus.IDLE)
            OpenAiOssFlowState(
                status = OpenAiOssStatus.AUTHORIZATION_FAILED,
                failure = OpenAiOssPageFailure.CANCELLED,
                languageTag = languageTag,
            )
        }
        onState(state)
        return state
    }

    private fun processCallback(
        profileId: String,
        pending: OpenAiOssOAuth.PendingAuthorization,
        metadata: OpenAiOssSessionMetadata,
        callback: OpenAiOssOAuth.CallbackResult,
        languageTag: String?,
        attempt: AttemptHandle,
    ): OpenAiOssPageResult {
        if (!attempt.active.get()) return pageFailure(languageTag, OpenAiOssPageFailure.CANCELLED)
        if (callback.isError) {
            val failure = when (callback.error?.lowercase()) {
                "access_denied" -> OpenAiOssPageFailure.USER_DENIED
                else -> OpenAiOssPageFailure.OAUTH_ERROR
            }
            return pageFailure(languageTag, failure)
        }
        val code = callback.code
        if (code.isNullOrBlank()) {
            return pageFailure(languageTag, OpenAiOssPageFailure.REGISTRATION_INCOMPLETE)
        }
        val issuedClientId = callback.clientId?.takeIf { it.isNotBlank() }
        val selectedClientId = when {
            metadata.issuedClientId != null -> {
                if (issuedClientId != null && issuedClientId != metadata.issuedClientId) {
                    return pageFailure(languageTag, OpenAiOssPageFailure.ACCOUNT_MISMATCH)
                }
                metadata.issuedClientId
            }
            else -> {
                if (issuedClientId == null || issuedClientId == OpenAiOssOAuth.DYNAMIC_CLIENT_ID) {
                    return pageFailure(languageTag, OpenAiOssPageFailure.REGISTRATION_INCOMPLETE)
                }
                issuedClientId
            }
        }
        val tokens = try {
            api.exchangeCode(pending, code, selectedClientId)
        } catch (error: OpenAiOssApi.OpenAiOssHttpException) {
            val failure = OpenAiOssErrorMapper.mapTokenError(error.status, error.errorCode, error.message.orEmpty())
            return pageFailure(languageTag, failure, error.errorCode)
        } catch (_: java.io.IOException) {
            return pageFailure(languageTag, OpenAiOssPageFailure.NETWORK)
        } catch (_: Throwable) {
            return pageFailure(languageTag, OpenAiOssPageFailure.TOKEN_EXCHANGE_FAILED)
        }
        // The user may have cancelled (or started a new attempt) while the exchange was in flight;
        // never validate or persist tokens for an attempt that is no longer active.
        if (!attempt.active.get()) return pageFailure(languageTag, OpenAiOssPageFailure.CANCELLED)

        // Some token endpoints omit scope when it matches the authorization request; fall back
        // to the validated callback scope so granted plan/required scopes are not misread as empty.
        val grantedScopes = tokens.scopes.ifEmpty { callback.scopes }
        val idToken = tokens.idToken
        if (idToken.isNullOrBlank()) {
            return pageFailure(languageTag, OpenAiOssPageFailure.SECURITY_VALIDATION_FAILED)
        }
        val jwks = try {
            api.fetchJwks()
        } catch (_: java.io.IOException) {
            return pageFailure(languageTag, OpenAiOssPageFailure.NETWORK)
        } catch (_: Throwable) {
            return pageFailure(languageTag, OpenAiOssPageFailure.SECURITY_VALIDATION_FAILED)
        }
        if (!attempt.active.get()) return pageFailure(languageTag, OpenAiOssPageFailure.CANCELLED)
        val identity = try {
            idTokenVerifier(idToken, jwks, selectedClientId, pending.nonce, clockMillis() / 1000L)
        } catch (_: Throwable) {
            return pageFailure(languageTag, OpenAiOssPageFailure.SECURITY_VALIDATION_FAILED)
        }
        if (metadata.accountSubject != null && metadata.accountSubject != identity.subject) {
            return pageFailure(languageTag, OpenAiOssPageFailure.ACCOUNT_MISMATCH)
        }
        if (!OpenAiOssOAuth.hasPlanScope(grantedScopes)) {
            return pageFailure(languageTag, OpenAiOssPageFailure.PLAN_SCOPE_MISSING)
        }
        if (!OpenAiOssOAuth.hasRequiredScopes(grantedScopes)) {
            return pageFailure(languageTag, OpenAiOssPageFailure.REQUIRED_SCOPE_MISSING)
        }
        val cancelled = synchronized(lock) {
            if (!attempt.active.get() || attempt.listener.isClosed || activeAttempt !== attempt) {
                return pageFailure(languageTag, OpenAiOssPageFailure.CANCELLED)
            }
            val previousAccess = store.readAccessToken(profileId)
            val previousRefresh = store.readRefreshToken(profileId)
            val previousIdToken = store.readIdToken(profileId)
            try {
                store.saveTokens(profileId, tokens.copy(refreshToken = tokens.refreshToken ?: previousRefresh))
                store.saveSession(
                    profileId,
                    OpenAiOssSessionMetadata(
                        hostId = metadata.hostId,
                        issuedClientId = selectedClientId,
                        accountSubject = identity.subject,
                        accountEmail = identity.email,
                        accountName = identity.name,
                        grantedScopes = grantedScopes,
                        connectedAtMillis = clockMillis(),
                        accessExpiresAtMillis = clockMillis() + TimeUnit.SECONDS.toMillis(tokens.expiresIn.coerceAtLeast(0L)),
                        lastModel = metadata.lastModel,
                        credentialVersion = java.util.UUID.randomUUID().toString(),
                    ),
                )
                false
            } catch (_: Throwable) {
                runCatching {
                    if (previousAccess != null) {
                        store.saveTokens(
                            profileId,
                            OpenAiOssOAuth.TokenResponse(
                                accessToken = previousAccess,
                                refreshToken = previousRefresh,
                                idToken = previousIdToken,
                                tokenType = tokens.tokenType,
                                expiresIn = 0L,
                                scope = null,
                                earliestRefreshAt = null,
                            ),
                        )
                    } else {
                        store.clearCredentials(profileId)
                    }
                }
                true
            }
        }
        if (cancelled) return pageFailure(languageTag, OpenAiOssPageFailure.CREDENTIAL_STORAGE_FAILED)
        return OpenAiOssPageResult(OpenAiOssCallbackPages.success(languageTag), null)
    }

    private fun pageFailure(
        languageTag: String?,
        failure: OpenAiOssPageFailure,
        errorCode: String? = null,
    ): OpenAiOssPageResult = OpenAiOssPageResult(
        page = OpenAiOssCallbackPages.failure(languageTag, failure),
        failure = failure,
        errorCode = errorCode,
    )

    private fun fail(
        onState: (OpenAiOssFlowState) -> Unit,
        languageTag: String?,
        failure: OpenAiOssPageFailure,
        errorCode: String? = null,
    ): OpenAiOssFlowState {
        val state = OpenAiOssFlowState(
            status = OpenAiOssStatus.AUTHORIZATION_FAILED,
            failure = failure,
            languageTag = languageTag,
            errorCode = errorCode,
        )
        onState(state)
        return state
    }

    /**
     * Releases the current loopback listener and cancels the pending attempt, if any. Safe to call
     * from the main thread; the blocked callback wait exits and the listener is closed immediately.
     */
    fun cancel() {
        val attempt: AttemptHandle?
        synchronized(lock) {
            attempt = activeAttempt
            activeAttempt = null
            attempt?.active?.set(false)
        }
        attempt?.let {
            runCatching { it.listener.close() }
        }
    }
}
