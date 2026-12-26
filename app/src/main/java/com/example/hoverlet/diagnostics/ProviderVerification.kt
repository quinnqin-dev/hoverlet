package com.example.hoverlet.diagnostics

import com.example.hoverlet.ai.TypedApiException
import com.example.hoverlet.ai.provider.ApiErrorKind
import com.example.hoverlet.ai.provider.ProviderId
import com.example.hoverlet.ai.provider.ProviderRequestException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.UUID

/** Process-local provider request status. It deliberately contains no endpoint, model, key or response. */
enum class ProviderVerificationStatus { UNVERIFIED, RUNNING, SUCCESS, FAILURE }

enum class ProviderRequestKind { NONE, CONNECTION_TEST, NORMAL_REQUEST }

data class ProviderVerificationSnapshot(
    val generation: String = "",
    val providerId: ProviderId? = null,
    val connectionMode: String = "api_key",
    val configVersion: String = "",
    val accountLabel: String? = null,
    val lastRequestKind: ProviderRequestKind = ProviderRequestKind.NONE,
    val status: ProviderVerificationStatus = ProviderVerificationStatus.UNVERIFIED,
    val errorKind: ApiErrorKind? = null,
    val startedAtMillis: Long? = null,
    val finishedAtMillis: Long? = null,
    val durationMillis: Long? = null,
) {
    val isCurrent: Boolean get() = generation.isNotEmpty()
    val isCancelled: Boolean get() = status == ProviderVerificationStatus.FAILURE && errorKind == ApiErrorKind.CANCELLED
}

/**
 * Opaque handle for one in-flight normal inference request. It binds the result to the provider,
 * connection mode and configuration version that were current when the request started.
 */
data class ProviderRequestHandle internal constructor(
    val token: String,
    val providerId: ProviderId,
    val connectionMode: String,
    val configVersion: String,
    val requestKind: ProviderRequestKind,
    val startedAtMillis: Long,
)

/**
 * Single in-process source of AI connection/request status shared by the Provider settings page,
 * App Diagnostics and the overlay Diagnostics panel.
 *
 * Ordering rules:
 *  - Every connection test and every normal inference receives a monotonically increasing attempt
 *    sequence. A completion is accepted only if its sequence is at least the last accepted result,
 *    so a late result from an older test/request can never overwrite a newer result.
 *  - [invalidate] and starting a new connection test drop in-flight attempt tokens, so results for
 *    a previous configuration or a superseded test are rejected.
 *  - Cancellation is published explicitly (FAILURE + CANCELLED) and later results for the same
 *    attempt are rejected.
 *  - A normal inference that completes after a newer connection test started supersedes the
 *    test (its job is cancelled and its late result ignored) so a real failure is never hidden
 *    behind a stale RUNNING/SUCCESS connection test.
 */
object ProviderVerification {
    private val mutableState = MutableStateFlow(ProviderVerificationSnapshot())
    val state: StateFlow<ProviderVerificationSnapshot> = mutableState.asStateFlow()
    private val lock = Any()

    private data class TestAttempt(val generation: String, val sequence: Long)

    private data class RequestAttempt(
        val handle: ProviderRequestHandle,
        val sequence: Long,
    )

    private var sequenceCounter = 0L
    private var appliedSequence = 0L
    private var activeTest: TestAttempt? = null
    private var activeTestJob: Job? = null
    private val openRequests = HashMap<String, RequestAttempt>()

    /**
     * Starts a connection test, superseding any active test and any in-flight normal requests.
     * The test shows RUNNING until it completes or is cancelled.
     */
    fun begin(
        providerId: ProviderId,
        atMillis: Long = System.currentTimeMillis(),
        configVersion: String = "",
        connectionMode: String = "api_key",
        requestKind: ProviderRequestKind = ProviderRequestKind.CONNECTION_TEST,
        accountLabel: String? = null,
    ): String = synchronized(lock) {
        beginLocked(providerId, atMillis, configVersion, connectionMode, requestKind, accountLabel)
    }

    /** Starts a connection test only when no other test is RUNNING. */
    fun beginIfIdle(
        providerId: ProviderId,
        atMillis: Long = System.currentTimeMillis(),
        configVersion: String = "",
        connectionMode: String = "api_key",
        requestKind: ProviderRequestKind = ProviderRequestKind.CONNECTION_TEST,
        accountLabel: String? = null,
    ): String? = synchronized(lock) {
        if (mutableState.value.status == ProviderVerificationStatus.RUNNING) return@synchronized null
        beginLocked(providerId, atMillis, configVersion, connectionMode, requestKind, accountLabel)
    }

    private fun beginLocked(
        providerId: ProviderId,
        atMillis: Long,
        configVersion: String,
        connectionMode: String,
        requestKind: ProviderRequestKind,
        accountLabel: String?,
    ): String {
        activeTestJob?.cancel()
        activeTestJob = null
        openRequests.clear()
        val generation = UUID.randomUUID().toString()
        val sequence = ++sequenceCounter
        activeTest = TestAttempt(generation, sequence)
        mutableState.value = ProviderVerificationSnapshot(
            generation = generation,
            providerId = providerId,
            connectionMode = connectionMode,
            configVersion = configVersion,
            accountLabel = accountLabel,
            lastRequestKind = requestKind,
            status = ProviderVerificationStatus.RUNNING,
            startedAtMillis = atMillis,
        )
        return generation
    }

    /**
     * Registers one normal inference attempt. It never changes the visible status by itself; the
     * status is updated when [completeRequest] or [cancelRequest] is called. Registering works
     * even while another provider's connection test is RUNNING so real inference results are
     * never dropped.
     */
    fun beginRequest(
        providerId: ProviderId,
        configVersion: String = "",
        connectionMode: String = "api_key",
        atMillis: Long = System.currentTimeMillis(),
        requestKind: ProviderRequestKind = ProviderRequestKind.NORMAL_REQUEST,
    ): ProviderRequestHandle = synchronized(lock) {
        val handle = ProviderRequestHandle(
            token = UUID.randomUUID().toString(),
            providerId = providerId,
            connectionMode = connectionMode,
            configVersion = configVersion,
            requestKind = requestKind,
            startedAtMillis = atMillis,
        )
        openRequests[handle.token] = RequestAttempt(handle, ++sequenceCounter)
        handle
    }

    /** Publishes the result of a normal request if it has not been superseded or invalidated. */
    fun completeRequest(
        handle: ProviderRequestHandle,
        success: Boolean,
        errorKind: ApiErrorKind? = null,
        durationMillis: Long,
        atMillis: Long = System.currentTimeMillis(),
    ): Boolean = synchronized(lock) {
        val record = openRequests.remove(handle.token) ?: return@synchronized false
        if (record.handle != handle) return@synchronized false
        if (record.sequence < appliedSequence) return@synchronized false
        // A newer connection test that is still running defines the current RUNNING state; this
        // older inference must not hide it. A test older than this result is superseded instead.
        activeTest?.let { test ->
            if (test.sequence > record.sequence) return@synchronized false
            activeTestJob?.cancel()
            activeTestJob = null
            activeTest = null
        }
        publishRequestLocked(record, success, errorKind, durationMillis, atMillis)
    }

    private fun publishRequestLocked(
        record: RequestAttempt,
        success: Boolean,
        errorKind: ApiErrorKind?,
        durationMillis: Long,
        atMillis: Long,
    ): Boolean {
        val handle = record.handle
        val safeDuration = durationMillis.coerceAtLeast(0)
        val kind = if (success) null else errorKind ?: ApiErrorKind.INVALID_RESPONSE
        mutableState.value = ProviderVerificationSnapshot(
            generation = UUID.randomUUID().toString(),
            providerId = handle.providerId,
            connectionMode = handle.connectionMode,
            configVersion = handle.configVersion,
            lastRequestKind = handle.requestKind,
            status = if (success) ProviderVerificationStatus.SUCCESS else ProviderVerificationStatus.FAILURE,
            errorKind = kind,
            startedAtMillis = (atMillis - safeDuration).coerceAtLeast(0),
            finishedAtMillis = atMillis,
            durationMillis = safeDuration,
        )
        appliedSequence = record.sequence
        return true
    }

    /** Explicitly publishes a cancelled inference so a late success can never restore it. */
    fun cancelRequest(
        handle: ProviderRequestHandle,
        atMillis: Long = System.currentTimeMillis(),
    ): Boolean = completeRequest(
        handle = handle,
        success = false,
        errorKind = ApiErrorKind.CANCELLED,
        durationMillis = (atMillis - handle.startedAtMillis).coerceAtLeast(0),
        atMillis = atMillis,
    )

    /**
     * Publishes CANCELLED for a specific in-flight request attempt only when its result is still
     * the latest applicable one. Unlike [cancelRequest], it stays a no-op when a newer attempt or
     * a newer connection test has already taken over, so an old cancelled request can never
     * overwrite newer state.
     */
    fun completeRequestCancelled(
        handle: ProviderRequestHandle,
        atMillis: Long = System.currentTimeMillis(),
    ): Boolean = synchronized(lock) {
        val open = openRequests[handle.token] ?: return@synchronized false
        if (open.handle != handle || open.sequence < appliedSequence) return@synchronized false
        activeTest?.let { test -> if (test.sequence > open.sequence) return@synchronized false }
        openRequests.remove(handle.token)
        activeTest?.let { test ->
            if (test.sequence < open.sequence) {
                activeTestJob?.cancel()
                activeTestJob = null
                activeTest = null
            }
        }
        publishRequestLocked(
            record = open,
            success = false,
            errorKind = ApiErrorKind.CANCELLED,
            durationMillis = (atMillis - handle.startedAtMillis).coerceAtLeast(0),
            atMillis = atMillis,
        )
    }

    /**
     * Replaces the current status with an UNVERIFIED snapshot for a new/provider configuration
     * binding. Any in-flight test or request for the old binding can no longer report a result.
     */
    fun invalidate(
        providerId: ProviderId? = null,
        configVersion: String = "",
        connectionMode: String = "api_key",
    ) = synchronized(lock) {
        activeTestJob?.cancel()
        activeTestJob = null
        activeTest = null
        openRequests.clear()
        mutableState.value = ProviderVerificationSnapshot(
            generation = UUID.randomUUID().toString(),
            providerId = providerId,
            connectionMode = connectionMode,
            configVersion = configVersion,
            status = ProviderVerificationStatus.UNVERIFIED,
        )
    }

    /** Attaches the coroutine job of the active connection test so cancellation can stop it. */
    fun attach(generation: String, job: Job) = synchronized(lock) {
        val current = mutableState.value
        if (activeTest?.generation == generation &&
            current.generation == generation &&
            current.status == ProviderVerificationStatus.RUNNING
        ) {
            activeTestJob = job
        } else {
            job.cancel()
        }
    }

    /**
     * Publishes the terminal result of the active connection test. [resultConfigVersion] and
     * [resultConnectionMode] let an attempt that learns its final binding (for example a ChatGPT
     * subscription model discovered during verification) publish the result under that final
     * configuration version, while still requiring the same live generation.
     */
    fun complete(
        generation: String,
        success: Boolean,
        errorKind: ApiErrorKind? = null,
        atMillis: Long = System.currentTimeMillis(),
        expectedConfigVersion: String? = null,
        resultConfigVersion: String? = null,
        resultConnectionMode: String? = null,
    ): Boolean = synchronized(lock) {
        val current = mutableState.value
        val test = activeTest ?: return@synchronized false
        if (test.generation != generation || current.generation != generation) return@synchronized false
        if (current.status != ProviderVerificationStatus.RUNNING) return@synchronized false
        if (!expectedConfigVersion.isNullOrEmpty() && current.configVersion != expectedConfigVersion) {
            return@synchronized false
        }
        if (test.sequence < appliedSequence) return@synchronized false
        val started = current.startedAtMillis ?: atMillis
        val kind = if (success) null else errorKind ?: ApiErrorKind.INVALID_RESPONSE
        mutableState.value = current.copy(
            configVersion = resultConfigVersion?.takeIf(String::isNotBlank) ?: current.configVersion,
            connectionMode = resultConnectionMode?.takeIf(String::isNotBlank) ?: current.connectionMode,
            status = if (success) ProviderVerificationStatus.SUCCESS else ProviderVerificationStatus.FAILURE,
            errorKind = kind,
            finishedAtMillis = atMillis,
            durationMillis = (atMillis - started).coerceAtLeast(0),
        )
        appliedSequence = test.sequence
        activeTest = null
        activeTestJob = null
        true
    }

    /** Explicitly cancels the active connection test and publishes the cancelled state. */
    fun cancel(
        generation: String,
        atMillis: Long = System.currentTimeMillis(),
    ): Boolean = synchronized(lock) {
        val current = mutableState.value
        val test = activeTest ?: return@synchronized false
        if (test.generation != generation || current.generation != generation) return@synchronized false
        if (current.status != ProviderVerificationStatus.RUNNING) return@synchronized false
        if (test.sequence < appliedSequence) return@synchronized false
        activeTestJob?.cancel()
        activeTestJob = null
        activeTest = null
        val started = current.startedAtMillis ?: atMillis
        mutableState.value = current.copy(
            status = ProviderVerificationStatus.FAILURE,
            errorKind = ApiErrorKind.CANCELLED,
            finishedAtMillis = atMillis,
            durationMillis = (atMillis - started).coerceAtLeast(0),
        )
        appliedSequence = test.sequence
        true
    }

    fun errorKind(error: Throwable): ApiErrorKind = when (error) {
        is TypedApiException -> error.kind
        is ProviderRequestException -> error.kind
        is CancellationException -> ApiErrorKind.CANCELLED
        is SocketTimeoutException -> ApiErrorKind.TIMEOUT
        is IOException -> ApiErrorKind.NETWORK
        else -> ApiErrorKind.INVALID_RESPONSE
    }
}

/** Opaque, non-secret fingerprint of one provider configuration binding. Never logged or exported. */
object ProviderConfigFingerprint {
    fun of(
        providerId: ProviderId,
        endpoint: String,
        model: String,
        credentialPresent: Boolean,
        credentialVersion: String = "",
        connectionMode: String = "api_key",
    ): String {
        val credentialPart = if (credentialPresent) "cred:${credentialVersion.trim()}" else "cred:none"
        val raw = "${providerId.serialized}|${endpoint.trim()}|${model.trim()}|$connectionMode|$credentialPart"
        val digest = java.security.MessageDigest.getInstance("SHA-256").digest(raw.toByteArray(Charsets.UTF_8))
        return digest.take(8).joinToString("") { "%02x".format(it) }
    }
}
