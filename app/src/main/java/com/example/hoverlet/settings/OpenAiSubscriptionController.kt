package com.example.hoverlet.settings

import android.content.Context
import com.example.hoverlet.ai.oauth.LoopbackCallbackServer
import com.example.hoverlet.ai.oauth.OpenAiOssApi
import com.example.hoverlet.ai.oauth.OpenAiOssBrowser
import com.example.hoverlet.ai.oauth.OpenAiOssBrowserLauncher
import com.example.hoverlet.ai.oauth.OpenAiOssConnectionVerifier
import com.example.hoverlet.ai.oauth.OpenAiOssCredentialStore
import com.example.hoverlet.ai.oauth.OpenAiOssFlowRunner
import com.example.hoverlet.ai.oauth.OpenAiOssFlowState
import com.example.hoverlet.ai.oauth.OpenAiOssOAuthCoordinator
import com.example.hoverlet.ai.oauth.OpenAiOssStatus
import com.example.hoverlet.ai.oauth.OpenAiOssSubscriptionClient
import com.example.hoverlet.ai.oauth.OpenAiOssUiState
import com.example.hoverlet.ai.provider.ApiErrorKind
import com.example.hoverlet.ai.provider.ProviderId
import com.example.hoverlet.diagnostics.ProviderBindingResolver
import com.example.hoverlet.diagnostics.ProviderRequestKind
import com.example.hoverlet.diagnostics.ProviderVerification
import kotlinx.coroutines.CompletableDeferred
import com.example.hoverlet.i18n.AppLanguage
import com.example.hoverlet.i18n.AppLocale
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * Owns the in-app ChatGPT subscription UI flow: Continue with ChatGPT, automatic model discovery
 * and inference verification after authorization, reconnect, disconnect, and model selection.
 * It never stores tokens in Compose state, logs, or diagnostics.
 */
class OpenAiSubscriptionController(
    private val context: Context,
    private val scope: CoroutineScope,
    private val settingsRepository: SettingsRepository,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val storeFactory: (ApiKeyStore) -> OpenAiOssCredentialStore = { OpenAiOssCredentialStore(it) },
) {
    private val preferenceStore = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val mutableState = MutableStateFlow(OpenAiOssUiState())
    val state: StateFlow<OpenAiOssUiState> = mutableState.asStateFlow()
    private var runner: OpenAiOssFlowRunner? = null
    private var activeJob: Job? = null
    private var activeApiKeyStore: ApiKeyStore? = null
    private val attemptCancelled = java.util.concurrent.atomic.AtomicBoolean(false)
    private var attemptSequence = 0L
    @Volatile private var attemptStartedAt: Long? = null
    private var disconnectInFlight = false
    @Volatile private var disconnectStartedAt = 0L
    private val mirrorLock = Any()
    private var mirrorAttempt: Long = 0L
    private var mirrorGeneration: String? = null
    private var mirrorVersion: String = ""
    private var mirrorStartedAt: Long = 0L
    private val mirrorReady = HashMap<Long, CompletableDeferred<String?>>()

    fun prepare(apiKeyStore: ApiKeyStore) {
        if (!OpenAiConnectionModes.SUBSCRIPTION_AVAILABLE) return
        activeApiKeyStore = apiKeyStore
        val credentialStore = storeFactory(apiKeyStore)
        val metadata = runCatching { credentialStore.readMetadata(PROFILE) }.getOrNull()
        val connected = runCatching { credentialStore.hasTokens(PROFILE) }.getOrDefault(false)
        val model = metadata?.lastModel?.takeIf { it.isNotBlank() }
        mutableState.value = mutableState.value.copy(
            hasSavedAuthorization = connected,
            selectedModel = model?.takeIf { it in mutableState.value.models.map { option -> option.slug } }
                ?: model,
        )
    }

    fun refreshSavedModel(apiKeyStore: ApiKeyStore) {
        if (!OpenAiConnectionModes.SUBSCRIPTION_AVAILABLE) return
        val credentialStore = storeFactory(apiKeyStore)
        val metadata = runCatching { credentialStore.readMetadata(PROFILE) }.getOrNull()
        mutableState.value = mutableState.value.copy(
            hasSavedAuthorization = runCatching { credentialStore.hasTokens(PROFILE) }.getOrDefault(false),
        )
    }

    fun startAuthorization(apiKeyStore: ApiKeyStore, preferredModel: String? = null) {
        if (!OpenAiConnectionModes.SUBSCRIPTION_AVAILABLE) return
        if (activeJob?.isActive == true) return
        if (disconnectInFlight) return
        val credentialStore = storeFactory(apiKeyStore)
        val api = OpenAiOssApi()
        val coordinator = OpenAiOssOAuthCoordinator(
            store = credentialStore,
            api = api,
            browser = OpenAiOssBrowserLauncher { url -> OpenAiOssBrowser.launch(context.applicationContext, url) },
            ioDispatcher = ioDispatcher,
            loopbackFactory = { LoopbackCallbackServer() },
        )
        val verifier = OpenAiOssConnectionVerifier(credentialStore, api, ioDispatcher)
        val newRunner = OpenAiOssFlowRunner(coordinator, verifier, ioDispatcher)
        runner = newRunner
        attemptCancelled.set(false)
        val attempt = ++attemptSequence
        attemptStartedAt = System.currentTimeMillis()
        val language = appLanguageTag()
        mutableState.value = OpenAiOssUiState(
            flow = OpenAiOssFlowState(status = OpenAiOssStatus.AUTHORIZING, languageTag = language),
            hasSavedAuthorization = mutableState.value.hasSavedAuthorization,
        )
        beginVerificationMirror(attempt, apiKeyStore)
        activeJob = scope.launch {
            try {
                val finalState = newRunner.run(
                    profileId = PROFILE,
                    languageTag = language,
                    preferredModel = preferredModel,
                    onState = { next ->
                        if (attempt == attemptSequence && (!attemptCancelled.get() || next.status == OpenAiOssStatus.CONNECTION_FAILED || next.status == OpenAiOssStatus.AUTHORIZATION_FAILED)) {
                            publish(next, credentialStore, attempt)
                        }
                    },
                )
                if (finalState.status == OpenAiOssStatus.AUTHORIZATION_SUCCESS) {
                    // The runner only returns AUTHORIZATION_SUCCESS if verification did not run;
                    // normally it continues into CONNECTING automatically.
                    publish(finalState, credentialStore, attempt)
                }
            } finally {
                if (runner === newRunner) {
                    runner = null
                    activeJob = null
                }
            }
        }
    }

    fun cancelAuthorization() {
        val current = mutableState.value
        val cancelledAttempt = attemptSequence
        attemptCancelled.set(true)
        attemptSequence++
        runner?.cancel()
        runner = null
        activeJob?.cancel()
        activeJob = null
        val status = current.flow.status
        if (status == OpenAiOssStatus.AUTHORIZING || status == OpenAiOssStatus.CONNECTING) {
            mutableState.value = current.copy(
                flow = current.flow.copy(
                    status = if (status == OpenAiOssStatus.AUTHORIZING) OpenAiOssStatus.AUTHORIZATION_FAILED
                    else OpenAiOssStatus.CONNECTION_FAILED,
                    failure = com.example.hoverlet.ai.oauth.OpenAiOssPageFailure.CANCELLED,
                    errorCode = null,
                ),
            )
        }
        if (status == OpenAiOssStatus.AUTHORIZING || status == OpenAiOssStatus.CONNECTING) {
            cancelVerificationMirror(cancelledAttempt)
        }
    }

    fun selectModel(model: String, apiKeyStore: ApiKeyStore) {
        val trimmed = model.trim()
        if (trimmed.isEmpty()) return
        val current = mutableState.value
        val modelChangedFromVerified = current.flow.status == OpenAiOssStatus.CONNECTION_SUCCESS &&
            current.flow.connectedModel != null && current.flow.connectedModel != trimmed
        val nextFlow = if (modelChangedFromVerified) {
            OpenAiOssFlowState(status = OpenAiOssStatus.IDLE, selectedModel = trimmed)
        } else {
            current.flow.copy(selectedModel = trimmed)
        }
        val selectionChanged = current.selectedModel != null && current.selectedModel != trimmed
        mutableState.value = current.copy(selectedModel = trimmed, flow = nextFlow)
        if (selectionChanged || modelChangedFromVerified) {
            val snapshot = ProviderVerification.state.value
            if (snapshot.providerId == ProviderId.OPENAI &&
                snapshot.connectionMode == OpenAiConnectionModes.CHATGPT_SUBSCRIPTION
            ) {
                ProviderVerification.invalidate(ProviderId.OPENAI, "", OpenAiConnectionModes.CHATGPT_SUBSCRIPTION)
            }
        }
        scheduleModelPreference(apiKeyStore, trimmed)
    }

    fun testConnection(apiKeyStore: ApiKeyStore, preferredModel: String? = null) {
        if (!OpenAiConnectionModes.SUBSCRIPTION_AVAILABLE) return
        if (activeJob?.isActive == true) return
        if (disconnectInFlight) return
        val credentialStore = storeFactory(apiKeyStore)
        val api = OpenAiOssApi()
        val verifier = OpenAiOssConnectionVerifier(credentialStore, api, ioDispatcher)
        val newApiKeyStore = apiKeyStore
        attemptCancelled.set(false)
        val attempt = ++attemptSequence
        attemptStartedAt = System.currentTimeMillis()
        beginVerificationMirror(attempt, apiKeyStore)
        val job = scope.launch {
            try {
                val finalState = verifier.discoverAndVerify(
                    PROFILE,
                    preferredModel = preferredModel,
                    isCancelled = { attemptCancelled.get() },
                ) { next ->
                    publish(next, credentialStore, attempt)
                }
                if (finalState.status in setOf(OpenAiOssStatus.CONNECTION_FAILED, OpenAiOssStatus.CONNECTION_SUCCESS)) {
                    publish(finalState, credentialStore, attempt)
                }
            } finally {
                if (attempt == attemptSequence) {
                    activeJob = null
                    refreshSavedModel(newApiKeyStore)
                }
            }
        }
        activeJob = job
    }

    fun disconnect(apiKeyStore: ApiKeyStore) {
        if (disconnectInFlight && System.currentTimeMillis() - disconnectStartedAt < 30_000L) return
        disconnectInFlight = true
        disconnectStartedAt = System.currentTimeMillis()
        val cancelledAttempt = attemptSequence
        attemptCancelled.set(true)
        attemptSequence++
        activeJob?.cancel()
        runner?.cancel()
        runner = null
        activeJob = null
        cancelVerificationMirror(cancelledAttempt, publishCancelled = false)
        val snapshot = ProviderVerification.state.value
        if (snapshot.providerId == ProviderId.OPENAI &&
            snapshot.connectionMode == OpenAiConnectionModes.CHATGPT_SUBSCRIPTION
        ) {
            ProviderVerification.invalidate(ProviderId.OPENAI, "", OpenAiConnectionModes.CHATGPT_SUBSCRIPTION)
        }
        mutableState.value = OpenAiOssUiState(flow = OpenAiOssFlowState(status = OpenAiOssStatus.IDLE))
        val credentialStore = storeFactory(apiKeyStore)
        val client = OpenAiOssSubscriptionClient(credentialStore, OpenAiOssApi(), ioDispatcher, profileId = PROFILE)
        // Run cleanup outside the Activity lifecycle so recreation cannot skip revocation/clearing.
        CoroutineScope(ioDispatcher).launch {
            try {
                runCatching { client.revokeAndClear() }
                preferenceStore.edit().remove(PREF_MODEL).apply()
                runCatching { settingsRepository.setOpenAiSubscriptionModel("") }
                mutableState.value = OpenAiOssUiState(flow = OpenAiOssFlowState(status = OpenAiOssStatus.IDLE))
            } finally {
                disconnectInFlight = false
            }
        }
    }

    fun onReturnFromBrowser() {
        // The OAuth flow continues independently in this process; returning just brings the UI
        // back. If the process was recreated, refresh the saved connection metadata on the next
        // prepare() call.
        activeApiKeyStore?.let { keyStore ->
            refreshSavedModel(keyStore)
            val metadata = runCatching { storeFactory(keyStore).readMetadata(PROFILE) }.getOrNull()
            val savedModel = metadata?.lastModel?.takeIf { it.isNotBlank() }
            if (savedModel != null && mutableState.value.selectedModel == null) {
                mutableState.value = mutableState.value.copy(selectedModel = savedModel)
            }
        }
    }

    fun clearTransientFailure() {
        val current = mutableState.value
        if (current.flow.status == OpenAiOssStatus.AUTHORIZATION_FAILED || current.flow.status == OpenAiOssStatus.CONNECTION_FAILED) {
            mutableState.value = current.copy(flow = current.flow.copy(status = OpenAiOssStatus.IDLE, failure = null, errorCode = null))
        }
    }

    private fun publish(next: OpenAiOssFlowState, credentialStore: OpenAiOssCredentialStore, attempt: Long) {
        if (attempt != attemptSequence) return
        val metadata = runCatching { credentialStore.readMetadata(PROFILE) }.getOrNull()
        val connected = runCatching { credentialStore.hasTokens(PROFILE) }.getOrDefault(false)
        val current = mutableState.value
        val chosen = next.selectedModel ?: current.selectedModel ?: metadata?.lastModel
        val nextUi = current.copy(
            flow = next,
            hasSavedAuthorization = connected,
            models = next.models.ifEmpty { current.models },
            selectedModel = chosen,
        )
        mutableState.value = nextUi
        if (next.status == OpenAiOssStatus.CONNECTION_SUCCESS && !next.connectedModel.isNullOrBlank()) {
            activeApiKeyStore?.let { apiKeyStore ->
                scheduleModelPreference(apiKeyStore, next.connectedModel)
            }
        }
        if (next.status == OpenAiOssStatus.CONNECTION_SUCCESS || next.status == OpenAiOssStatus.CONNECTION_FAILED) {
            syncProviderVerification(next, attempt)
        }
    }

    /**
     * Mirrors the subscription verification attempt into the shared ProviderVerification state.
     * RUNNING is published when the attempt starts, CANCELLED when the user cancels, and the
     * terminal result is bound to the same explicit configuration version (including a model
     * discovered during verification). Results from superseded attempts are rejected.
     */
    private fun beginVerificationMirror(attempt: Long, apiKeyStore: ApiKeyStore) {
        val ready = CompletableDeferred<String?>()
        synchronized(mirrorLock) {
            mirrorAttempt = attempt
            mirrorGeneration = null
            mirrorVersion = ""
            mirrorStartedAt = System.currentTimeMillis()
            mirrorReady[attempt] = ready
            // Drop bookkeeping for superseded attempts so the map cannot grow unboundedly.
            mirrorReady.keys.filter { it < attempt }.forEach { mirrorReady.remove(it) }
        }
        scope.launch(ioDispatcher) {
            val generation = runCatching {
                val settings = settingsRepository.settings.first()
                if (settings.providerId != ProviderId.OPENAI) return@runCatching null
                val binding = ProviderBindingResolver.resolveWithStore(settings, apiKeyStore, ProviderId.OPENAI)
                if (binding.connectionMode != OpenAiConnectionModes.CHATGPT_SUBSCRIPTION) return@runCatching null
                synchronized(mirrorLock) {
                    if (mirrorAttempt != attempt || mirrorReady[attempt] !== ready) return@runCatching null
                    mirrorVersion = binding.configVersion
                    val generation = ProviderVerification.begin(
                        providerId = ProviderId.OPENAI,
                        atMillis = mirrorStartedAt,
                        configVersion = binding.configVersion,
                        connectionMode = binding.connectionMode,
                        requestKind = ProviderRequestKind.CONNECTION_TEST,
                    )
                    mirrorGeneration = generation
                    generation
                }
            }.getOrNull()
            ready.complete(generation)
        }
    }

    private fun cancelVerificationMirror(attempt: Long, publishCancelled: Boolean = true) {
        val ready = synchronized(mirrorLock) {
            if (mirrorAttempt != attempt) return
            mirrorReady.remove(attempt)
        } ?: return
        scope.launch(ioDispatcher) {
            val generation = ready.await()
            if (generation != null && publishCancelled) {
                synchronized(mirrorLock) {
                    if (mirrorAttempt == attempt) {
                        ProviderVerification.cancel(generation)
                        mirrorGeneration = null
                    }
                }
            }
        }
    }

    private fun syncProviderVerification(next: OpenAiOssFlowState, attempt: Long) {
        val keyStore = activeApiKeyStore ?: return
        val ready = synchronized(mirrorLock) { if (mirrorAttempt == attempt) mirrorReady.remove(attempt) else null } ?: return
        val startedAt = synchronized(mirrorLock) { mirrorStartedAt }
        scope.launch(ioDispatcher) {
            val generation = ready.await() ?: return@launch
            if (attempt != attemptSequence) return@launch
            val settings = runCatching { settingsRepository.settings.first() }.getOrNull() ?: return@launch
            if (settings.providerId != ProviderId.OPENAI) return@launch
            val currentBinding = ProviderBindingResolver.resolveWithStore(settings, keyStore, ProviderId.OPENAI)
            if (currentBinding.connectionMode != OpenAiConnectionModes.CHATGPT_SUBSCRIPTION) return@launch
            val success = next.status == OpenAiOssStatus.CONNECTION_SUCCESS
            val finalModel = next.connectedModel?.takeIf { it.isNotBlank() }
            val finalBinding = if (success && finalModel != null) {
                ProviderBindingResolver.resolveWithStore(
                    settings = settings.copy(openAiSubscriptionModel = finalModel),
                    apiKeyStore = keyStore,
                    providerId = ProviderId.OPENAI,
                )
            } else {
                currentBinding
            }
            val initialVersion = synchronized(mirrorLock) { mirrorVersion }
            synchronized(mirrorLock) {
                if (mirrorAttempt != attempt) return@launch
                ProviderVerification.complete(
                    generation = generation,
                    success = success,
                    errorKind = if (success) null else failureKind(next.failure),
                    atMillis = System.currentTimeMillis(),
                    expectedConfigVersion = initialVersion,
                    resultConfigVersion = finalBinding.configVersion,
                    resultConnectionMode = finalBinding.connectionMode,
                )
                mirrorGeneration = null
            }
        }
    }

    private fun failureKind(failure: com.example.hoverlet.ai.oauth.OpenAiOssPageFailure?): ApiErrorKind =
        when (failure) {
            com.example.hoverlet.ai.oauth.OpenAiOssPageFailure.CANCELLED,
            com.example.hoverlet.ai.oauth.OpenAiOssPageFailure.USER_DENIED,
            com.example.hoverlet.ai.oauth.OpenAiOssPageFailure.TIMEOUT,
            -> ApiErrorKind.CANCELLED
            com.example.hoverlet.ai.oauth.OpenAiOssPageFailure.USAGE_LIMIT_EXCEEDED,
            com.example.hoverlet.ai.oauth.OpenAiOssPageFailure.USAGE_UNAVAILABLE -> ApiErrorKind.QUOTA
            com.example.hoverlet.ai.oauth.OpenAiOssPageFailure.AUTHENTICATION_FAILED,
            com.example.hoverlet.ai.oauth.OpenAiOssPageFailure.NOT_CONNECTED -> ApiErrorKind.AUTHENTICATION
            com.example.hoverlet.ai.oauth.OpenAiOssPageFailure.NETWORK -> ApiErrorKind.NETWORK
            com.example.hoverlet.ai.oauth.OpenAiOssPageFailure.UNSUPPORTED_CAPABILITY,
            com.example.hoverlet.ai.oauth.OpenAiOssPageFailure.ROUTE_NOT_SUPPORTED,
            com.example.hoverlet.ai.oauth.OpenAiOssPageFailure.NO_MODELS -> ApiErrorKind.CONFIGURATION
            com.example.hoverlet.ai.oauth.OpenAiOssPageFailure.MODEL_DISCOVERY_FAILED,
            com.example.hoverlet.ai.oauth.OpenAiOssPageFailure.USER_NOT_ELIGIBLE -> ApiErrorKind.MODEL_UNAVAILABLE
            com.example.hoverlet.ai.oauth.OpenAiOssPageFailure.CONTENT_FILTERED -> ApiErrorKind.CONTENT_FILTER
            com.example.hoverlet.ai.oauth.OpenAiOssPageFailure.RESPONSE_TRUNCATED -> ApiErrorKind.TRUNCATED
            com.example.hoverlet.ai.oauth.OpenAiOssPageFailure.INFERENCE_FAILED,
            com.example.hoverlet.ai.oauth.OpenAiOssPageFailure.PROVIDER_REJECTED -> ApiErrorKind.PROVIDER_ERROR
            else -> ApiErrorKind.INVALID_RESPONSE
        }

    private fun scheduleModelPreference(apiKeyStore: ApiKeyStore, model: String): Job = scope.launch(ioDispatcher) {
        if (disconnectInFlight) return@launch
        val credentialStore = storeFactory(apiKeyStore)
        // Never recreate a session that was disconnected/cleared after this coroutine started.
        if (!runCatching { credentialStore.hasTokens(PROFILE) }.getOrDefault(false)) return@launch
        val current = runCatching { credentialStore.readMetadata(PROFILE) }.getOrNull() ?: return@launch
        if (current.hostId.isBlank()) return@launch
        runCatching { credentialStore.saveSession(PROFILE, current.copy(lastModel = model)) }
        preferenceStore.edit().putString(PREF_MODEL, model).apply()
        runCatching { settingsRepository.setOpenAiSubscriptionModel(model) }
    }

    private fun appLanguageTag(): String? {
        val selection = AppLocale.readPreference(context.applicationContext)
        return when (selection) {
            AppLanguage.SIMPLIFIED_CHINESE -> "zh-CN"
            AppLanguage.TRADITIONAL_CHINESE -> "zh-TW"
            AppLanguage.ENGLISH -> "en"
            AppLanguage.SYSTEM -> when (Locale.getDefault().language.lowercase(Locale.ROOT)) {
                "zh" -> if (Locale.getDefault().country.equals("TW", ignoreCase = true) ||
                    Locale.getDefault().country.equals("HK", ignoreCase = true) ||
                    Locale.getDefault().toLanguageTag().contains("Hant", ignoreCase = true)
                ) "zh-TW" else "zh-CN"
                else -> "en"
            }
        }
    }

    companion object {
        private const val PROFILE = "default"
        private const val PREFS = "hoverlet_openai_subscription"
        private const val PREF_MODEL = "selected_model"

        @Volatile private var sharedInstance: OpenAiSubscriptionController? = null

        /**
         * Process-wide controller backed by an application scope so browser sign-in and
         * verification are not cancelled by Activity recreation (rotation, locale change).
         */
        fun shared(context: Context, settingsRepository: SettingsRepository): OpenAiSubscriptionController =
            sharedInstance ?: synchronized(this) {
                sharedInstance ?: OpenAiSubscriptionController(
                    context = context.applicationContext,
                    scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
                    settingsRepository = settingsRepository,
                ).also { sharedInstance = it }
            }
    }
}
