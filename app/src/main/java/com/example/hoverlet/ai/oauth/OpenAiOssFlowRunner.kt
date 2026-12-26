package com.example.hoverlet.ai.oauth

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Runs the complete OSS ChatGPT flow in one call:
 *
 *  AUTHORIZING -> AUTHORIZATION_SUCCESS -> CONNECTING -> CONNECTION_SUCCESS
 *
 * Authorization success and connection success remain distinct states. Model discovery and a
 * minimal Responses inference run automatically after authorization, without asking the user to
 * sign in again. [cancel] always releases the loopback listener and cancels the auth attempt.
 */
class OpenAiOssFlowRunner(
    private val coordinator: OpenAiOssOAuthCoordinator,
    private val verifier: OpenAiOssConnectionVerifier,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private val cancelled = AtomicBoolean(false)

    suspend fun run(
        profileId: String,
        languageTag: String? = null,
        preferredModel: String? = null,
        timeoutMillis: Long = TimeUnit.MINUTES.toMillis(5),
        onState: (OpenAiOssFlowState) -> Unit,
    ): OpenAiOssFlowState = withContext(ioDispatcher) {
        coroutineContext[Job]?.invokeOnCompletion { cause -> if (cause != null) cancel() }
        if (cancelled.get()) {
            return@withContext OpenAiOssFlowState(
                status = OpenAiOssStatus.AUTHORIZATION_FAILED,
                failure = OpenAiOssPageFailure.CANCELLED,
                languageTag = languageTag,
            )
        }
        val authorized = coordinator.authorize(profileId, languageTag, timeoutMillis) { state ->
            if (!cancelled.get()) onState(state)
        }
        if (authorized.status != OpenAiOssStatus.AUTHORIZATION_SUCCESS) return@withContext authorized
        if (cancelled.get()) return@withContext authorized
        // The verifier emits CONNECTING before model discovery / inference; authorization success
        // stays a distinct state until then.
        verifier.discoverAndVerify(
            profileId,
            preferredModel = preferredModel,
            isCancelled = { cancelled.get() },
        ) { state ->
            if (!cancelled.get() || state.status == OpenAiOssStatus.CONNECTION_FAILED) onState(state)
        }
    }

    fun cancel() {
        cancelled.set(true)
        verifier.cancel()
        coordinator.cancel()
    }
}
