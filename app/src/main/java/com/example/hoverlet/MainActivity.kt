package com.example.hoverlet

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Image
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.systemBars
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.size
import androidx.lifecycle.lifecycleScope
import com.example.hoverlet.ai.provider.ProviderId
import com.example.hoverlet.ai.provider.ProviderRegistry
import com.example.hoverlet.ai.oauth.OpenAiOssBrowser
import com.example.hoverlet.ai.oauth.OpenAiOssCredentialStore
import com.example.hoverlet.actions.ActionParameters
import com.example.hoverlet.actions.ActionsRepository
import com.example.hoverlet.actions.ActionsState
import com.example.hoverlet.i18n.AppLanguage
import com.example.hoverlet.i18n.AppLocale
import com.example.hoverlet.i18n.LocaleController
import com.example.hoverlet.onboarding.PermissionChecker
import com.example.hoverlet.onboarding.PermissionStatus
import com.example.hoverlet.settings.ApiKeyStore
import com.example.hoverlet.settings.AppSettings
import com.example.hoverlet.settings.AppearanceLimits
import com.example.hoverlet.settings.DraftSettings
import com.example.hoverlet.settings.OpenAiSubscriptionController
import com.example.hoverlet.settings.OpenAiConnectionModes
import com.example.hoverlet.settings.SettingsRepository
import com.example.hoverlet.settings.resolvedOpenAiConnectionMode
import com.example.hoverlet.settings.SettingsScreen
import com.example.hoverlet.ui.about.AboutScreen
import com.example.hoverlet.ui.actions.ActionsScreen
import com.example.hoverlet.ui.appearance.AppearanceScreen
import com.example.hoverlet.ui.home.HomeScreen
import com.example.hoverlet.diagnostics.DiagnosticsScreen
import com.example.hoverlet.ui.help.HowToUseScreen
import com.example.hoverlet.diagnostics.ProviderVerificationStatus
import com.example.hoverlet.diagnostics.ProviderBindingResolver
import com.example.hoverlet.diagnostics.ProviderConnectionTester
import com.example.hoverlet.diagnostics.ProviderVerification
import com.example.hoverlet.diagnostics.ProviderRequestKind
import com.example.hoverlet.diagnostics.AiDiagnosticsStateFactory
import com.example.hoverlet.ui.theme.HoverletTheme
import com.example.hoverlet.ui.theme.resolveDarkTheme
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

enum class MainScreen { HOME, PROVIDER, APPEARANCE, ACTIONS, ABOUT, DIAGNOSTICS, HOW_TO_USE }

@Composable
private fun BrandSplashScreen(animateOnEnter: Boolean) {
    val logoEntered = remember { mutableStateOf(!animateOnEnter) }
    val nameEntered = remember { mutableStateOf(!animateOnEnter) }
    val taglineEntered = remember { mutableStateOf(!animateOnEnter) }
    val logoAlpha = androidx.compose.animation.core.animateFloatAsState(
        if (logoEntered.value) 1f else 0f, androidx.compose.animation.core.tween(520), label = "splash-logo",
    )
    val nameAlpha = androidx.compose.animation.core.animateFloatAsState(
        if (nameEntered.value) 1f else 0f, androidx.compose.animation.core.tween(520), label = "splash-name",
    )
    val taglineAlpha = androidx.compose.animation.core.animateFloatAsState(
        if (taglineEntered.value) 1f else 0f, androidx.compose.animation.core.tween(520), label = "splash-tagline",
    )
    LaunchedEffect(animateOnEnter) {
        if (animateOnEnter) {
            logoEntered.value = true
            kotlinx.coroutines.delay(90)
            nameEntered.value = true
            kotlinx.coroutines.delay(80)
            taglineEntered.value = true
        }
    }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Image(
                painter = painterResource(R.drawable.brand_h_logo),
                contentDescription = stringResource(R.string.app_name),
                modifier = Modifier.size(116.dp).graphicsLayer { alpha = logoAlpha.value }.padding(bottom = 22.dp),
            )
            Text(
                text = stringResource(R.string.app_name),
                style = MaterialTheme.typography.headlineMedium,
                color = MaterialTheme.colorScheme.onBackground,
                modifier = Modifier.graphicsLayer { alpha = nameAlpha.value },
            )
            Text(
                text = stringResource(R.string.splash_tagline),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.graphicsLayer { alpha = taglineAlpha.value }.padding(top = 8.dp),
            )
        }
    }
}

@Composable
private fun StartupLoadingScreen() {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            CircularProgressIndicator()
            Text(stringResource(R.string.startup_loading_settings), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun StartupErrorScreen(onRetry: () -> Unit) {
    Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.startup_settings_failed), color = MaterialTheme.colorScheme.error)
            Button(onClick = onRetry) { Text(stringResource(R.string.retry)) }
        }
    }
}

const val EXTRA_OPEN_DIAGNOSTICS = "com.example.hoverlet.OPEN_DIAGNOSTICS"

class MainActivity : ComponentActivity() {
    private lateinit var settingsRepository: SettingsRepository
    private lateinit var actionsRepository: ActionsRepository
    private lateinit var apiKeyStore: ApiKeyStore
    private lateinit var permissionChecker: PermissionChecker
    private val providerVerification = com.example.hoverlet.diagnostics.ProviderVerification
    private val providerVerificationState = providerVerification.state
    private lateinit var localeController: LocaleController
    private lateinit var openAiSubscription: OpenAiSubscriptionController
    private val providerSaveMutex = Mutex()
    private fun openAiHasStoredCredential(): Boolean = runCatching {
        apiKeyStore.hasStoredCredential(ProviderId.OPENAI, "default") ||
            OpenAiOssCredentialStore(apiKeyStore).hasTokens("default")
    }.getOrDefault(false)
    private fun openAiHasStoredApiKey(): Boolean = runCatching {
        apiKeyStore.hasStoredCredential(ProviderId.OPENAI, "default")
    }.getOrDefault(false)
    private var pendingSubscriptionReturnRefresh = false
    private var openAiDetailRequestToken = 0
    private val permissionStatus = mutableStateOf(PermissionStatus(false, batteryOptimizationIgnored = false))
    private val startupRetry = mutableStateOf(0)
    private val startupLoadError = mutableStateOf<Throwable?>(null)
    private val brandSplashVisible = mutableStateOf(true)
    private val startupMinimumElapsed = mutableStateOf(false)
    private var startupContentReady = false
    private var animateSplashOnEntry = false
    private val currentScreen: MutableState<MainScreen?> = mutableStateOf(null)
    private val screenBackStack = mutableListOf<MainScreen>()
    private val diagnosticReports = mutableStateOf(emptyList<com.example.hoverlet.diagnostics.DiagnosticReport>())
    private lateinit var diagnosticRepository: com.example.hoverlet.diagnostics.DiagnosticRepository

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLocale.wrapContext(newBase))
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.getBooleanExtra(EXTRA_OPEN_DIAGNOSTICS, false)) {
            screenBackStack.clear()
            screenBackStack += MainScreen.HOME
            currentScreen.value = MainScreen.DIAGNOSTICS
            refreshDiagnostics()
        }
        if (OpenAiConnectionModes.SUBSCRIPTION_AVAILABLE && OpenAiOssBrowser.isReturnUri(intent.data)) {
            screenBackStack.clear()
            screenBackStack += MainScreen.HOME
            openAiDetailRequestToken++
            currentScreen.value = MainScreen.PROVIDER
            if (::openAiSubscription.isInitialized) {
                openAiSubscription.onReturnFromBrowser()
                openAiSubscription.refreshSavedModel(apiKeyStore)
            } else {
                pendingSubscriptionReturnRefresh = true
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (::permissionChecker.isInitialized) permissionStatus.value = permissionChecker.check()
        if (::openAiSubscription.isInitialized && pendingSubscriptionReturnRefresh) {
            pendingSubscriptionReturnRefresh = false
            openAiSubscription.onReturnFromBrowser()
            openAiSubscription.refreshSavedModel(apiKeyStore)
        }
        // The process-wide subscription flow may finish while the Activity was stopped; refresh
        // non-secret saved state when returning to the foreground.
        if (::openAiSubscription.isInitialized) openAiSubscription.refreshSavedModel(apiKeyStore)
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        if (::permissionChecker.isInitialized) permissionStatus.value = permissionChecker.check()
    }

    private fun beginSplashGate(isActivityRecreation: Boolean) {
        val (elapsed, shouldShowBrand, shouldAnimate) = synchronized(STARTUP_LOCK) {
            if (!isActivityRecreation || startupGateStartedAt == 0L) {
                startupGateStartedAt = SystemClock.elapsedRealtime()
                startupGateCompleted = false
                startupAnimationStarted = false
            }
            val shouldAnimate = !startupAnimationStarted && !startupGateCompleted
            if (!startupGateCompleted) startupAnimationStarted = true
            Triple(
                SystemClock.elapsedRealtime() - startupGateStartedAt,
                !startupGateCompleted,
                shouldAnimate,
            )
        }
        animateSplashOnEntry = shouldAnimate
        brandSplashVisible.value = shouldShowBrand
        startupMinimumElapsed.value = !shouldShowBrand || elapsed >= SPLASH_TARGET_MS
        // Compose's brand layer is prepared while the OS layer remains visible; remove the
        // native layer only after Compose has produced its first frame.
        splashScreen.setOnExitAnimationListener { provider -> provider.remove() }
        if (!shouldShowBrand || startupMinimumElapsed.value) return
        lifecycleScope.launch {
            delay((SPLASH_TARGET_MS - elapsed).coerceAtLeast(0L))
            startupMinimumElapsed.value = true
            finishBrandSplashIfReady()
        }
    }

    private fun finishBrandSplashIfReady() {
        if (!startupContentReady || !startupMinimumElapsed.value) return
        synchronized(STARTUP_LOCK) {
            startupGateCompleted = true
            startupGateStartedAt = 0L
        }
        brandSplashVisible.value = false
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        beginSplashGate(savedInstanceState != null)
        if (savedInstanceState != null) screenBackStack.clear()
        settingsRepository = SettingsRepository(applicationContext)
        actionsRepository = ActionsRepository(applicationContext)
        diagnosticRepository = com.example.hoverlet.diagnostics.DiagnosticRepository(applicationContext)
        diagnosticReports.value = diagnosticRepository.list()
        apiKeyStore = ApiKeyStore(applicationContext)
        migrateLegacyApiKey()
        permissionChecker = PermissionChecker(applicationContext)
        localeController = LocaleController(this)
        openAiSubscription = OpenAiSubscriptionController.shared(applicationContext, settingsRepository)
        openAiSubscription.prepare(apiKeyStore)
        permissionStatus.value = permissionChecker.check()
        if (intent.getBooleanExtra(EXTRA_OPEN_DIAGNOSTICS, false)) {
            screenBackStack += MainScreen.HOME
            currentScreen.value = MainScreen.DIAGNOSTICS
        }
        if (OpenAiConnectionModes.SUBSCRIPTION_AVAILABLE && OpenAiOssBrowser.isReturnUri(intent.data)) {
            screenBackStack += MainScreen.HOME
            openAiDetailRequestToken++
            currentScreen.value = MainScreen.PROVIDER
            pendingSubscriptionReturnRefresh = true
        }
        enableEdgeToEdge()
        setContent {
            val verification by providerVerificationState.collectAsState()
            val retryAttempt = startupRetry.value
            val settingsFlow = remember(retryAttempt) {
                startupLoadError.value = null
                settingsRepository.settings
                    .onEach { startupLoadError.value = null }
                    .catch { error -> startupLoadError.value = error }
            }
            val settings by settingsFlow.collectAsState(initial = null)
            val actionsState by actionsRepository.state.collectAsState(initial = ActionsState())
            LaunchedEffect(settings != null, startupLoadError.value != null) {
                startupContentReady = settings != null || startupLoadError.value != null
                finishBrandSplashIfReady()
            }
            val darkTheme = resolveDarkTheme(settings?.theme ?: "System", isSystemInDarkTheme())
            HoverletTheme(darkTheme = darkTheme) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    androidx.compose.animation.Crossfade(targetState = brandSplashVisible.value, label = "startup-content") { showingSplash ->
                        when {
                            showingSplash -> BrandSplashScreen(animateSplashOnEntry)
                            startupLoadError.value != null -> StartupErrorScreen { startupRetry.value++ }
                            settings != null -> RenderScreen(settings!!, actionsState)
                            else -> StartupLoadingScreen()
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun RenderScreen(settings: AppSettings, actionsState: ActionsState) {
        val destination = currentScreen.value
        BackHandler(enabled = destination != null && screenBackStack.isNotEmpty()) {
            popScreen()
        }
        when (destination ?: MainScreen.HOME) {
                MainScreen.HOME -> HomeScreen(
                    serviceEnabled = settings.serviceEnabled,
                    accessibilityEnabled = permissionStatus.value.accessibilityEnabled,
                    accessibilityConnected = permissionStatus.value.accessibilityConnected,
                    batteryOptimizationIgnored = permissionStatus.value.batteryOptimizationIgnored,
                    currentLanguage = AppLanguage.fromSerialized(settings.appLanguage),
                    providerId = settings.providerId,
                    versionName = BuildConfig.VERSION_NAME,
                    onServiceEnabledChange = { enabled -> lifecycleScope.launch { settingsRepository.update { it.serviceEnabled = enabled } } },
                    onLanguageChange = ::onLanguageChange,
                    onOpenAbout = { navigateTo(MainScreen.ABOUT) },
                    onOpenProvider = { navigateTo(MainScreen.PROVIDER) },
                    onOpenActions = { navigateTo(MainScreen.ACTIONS) },
                    onOpenAppearance = { navigateTo(MainScreen.APPEARANCE) },
                    onOpenDiagnostics = { refreshDiagnostics(); navigateTo(MainScreen.DIAGNOSTICS) },
                    onOpenHowToUse = { navigateTo(MainScreen.HOW_TO_USE) },
                    onOpenAppDetails = { openPermissionSettings { permissionChecker.openAppDetailsSettings() } },
                    onFixPermissions = { openPermissionSettings { permissionChecker.openAccessibilitySettings() } },
                    onFixBatteryOptimization = { openPermissionSettings { permissionChecker.openBatterySettings() } },
                )
                MainScreen.PROVIDER -> SettingsScreen(
                    settings = settings,
                    apiKeyStore = apiKeyStore,
                    onSave = { id, draft -> saveProviderSettings(id, draft) },
                    verification = providerVerification.state.collectAsState().value,
                    verificationRunningAnywhere = providerVerification.state.value.status == ProviderVerificationStatus.RUNNING,
                    onRetryVerification = { providerId ->
                        val snapshot = providerVerification.state.value
                        val runningAnywhere = snapshot.status == ProviderVerificationStatus.RUNNING
                        // Retry for the current provider whenever no check is in flight. Do not
                        // require snapshot.providerId == providerId: the initial snapshot is
                        // null and a stale snapshot from another provider must not block retry.
                        if (!runningAnywhere) startProviderVerification(providerId)
                    },
                    onCancelVerification = { providerVerification.cancel(providerVerification.state.value.generation) },
                    onConfigurationEdited = { providerVerification.invalidate(it) },
                    onBack = { popScreen() },
                    subscriptionState = openAiSubscription.state.collectAsState().value,
                    onConnectionModeSelected = { mode ->
                        lifecycleScope.launch {
                            settingsRepository.setOpenAiConnectionMode(mode)
                            val current = settingsRepository.settings.first()
                            val binding = ProviderBindingResolver.resolveWithStore(current, apiKeyStore, ProviderId.OPENAI)
                            providerVerification.invalidate(ProviderId.OPENAI, binding.configVersion, binding.connectionMode)
                            if (mode == OpenAiConnectionModes.CHATGPT_SUBSCRIPTION) openAiSubscription.refreshSavedModel(apiKeyStore)
                        }
                    },
                    onStartChatGptAuthorization = { model ->
                        openAiSubscription.startAuthorization(apiKeyStore, model)
                    },
                    onCancelChatGptAuthorization = { openAiSubscription.cancelAuthorization() },
                    subscriptionModelSave = { model -> openAiSubscription.selectModel(model, apiKeyStore) },
                    onTestChatGptConnection = { model -> openAiSubscription.testConnection(apiKeyStore, model) },
                    onDisconnectChatGpt = { openAiSubscription.disconnect(apiKeyStore) },
                    onRefreshChatGptModels = { openAiSubscription.testConnection(apiKeyStore, openAiSubscription.state.value.selectedModel) },
                    detailRequestToken = openAiDetailRequestToken,
                )
                MainScreen.APPEARANCE -> AppearanceScreen(
                    settings = settings,
                    onBack = { popScreen() },
                    onThemeChange = { value -> updateSettings { it.theme = value } },
                    isDarkTheme = resolveDarkTheme(settings.theme, isSystemInDarkTheme()),
                    onButtonSizeChange = { value -> updateSettings { it.buttonSizeDp = AppearanceLimits.clampSize(value) } },
                    onButtonOpacityChange = { value -> updateSettings { it.buttonOpacity = AppearanceLimits.clampOpacity(value) } },
                    onResetToDefault = { lifecycleScope.launch { settingsRepository.resetAppearance() } },
                )
                MainScreen.ACTIONS -> ActionsScreen(
                    state = actionsState,
                    onBack = { popScreen() },
                    onToggle = { id, enabled -> lifecycleScope.launch { actionsRepository.setEnabled(id, enabled) } },
                    onMoveTo = { id, target -> lifecycleScope.launch { actionsRepository.moveAction(id, target) } },
                    onSaveCustom = { action -> lifecycleScope.launch { actionsRepository.saveCustom(action) } },
                    onDeleteCustom = { id -> lifecycleScope.launch { actionsRepository.removeCustom(id) } },
                    onParametersChange = { original, edited ->
                        lifecycleScope.launch { actionsRepository.saveTranslationDraft(original, edited) }
                    },
                    onRestoreDefaults = { lifecycleScope.launch { actionsRepository.restoreDefaults() } },
                )
                MainScreen.ABOUT -> AboutScreen(
                    versionName = BuildConfig.VERSION_NAME,
                    onBack = { popScreen() },
                )
                MainScreen.DIAGNOSTICS -> DiagnosticsScreen(
                    reports = diagnosticReports.value,
                    onBack = ::popScreen,
                    onCopy = ::copyDiagnostics,
                    onExport = ::exportDiagnostics,
                    onClear = { diagnosticRepository.clear(); refreshDiagnostics() },
                    aiState = AiDiagnosticsStateFactory.fromStore(
                        settings = settings,
                        snapshot = providerVerification.state.collectAsState().value,
                        apiKeyStore = apiKeyStore,
                    ),
                )
                MainScreen.HOW_TO_USE -> HowToUseScreen(onBack = ::popScreen)
        }
    }

    private fun refreshDiagnostics() {
        if (::diagnosticRepository.isInitialized) diagnosticReports.value = diagnosticRepository.list()
    }

    private fun copyDiagnostics(text: String) {
        runCatching {
            val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
            clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Hoverlet diagnostics", text))
            Toast.makeText(this, R.string.diagnostics_copied, Toast.LENGTH_SHORT).show()
        }
    }

    private fun exportDiagnostics(text: String) {
        pendingDiagnosticExport = text
        runCatching { exportDiagnosticsLauncher.launch("hoverlet-diagnostics.json") }
            .onFailure { pendingDiagnosticExport = null }
    }

    private val exportDiagnosticsLauncher = registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        val text = pendingDiagnosticExport
        pendingDiagnosticExport = null
        if (uri != null && text != null) {
            runCatching {
                checkNotNull(contentResolver.openOutputStream(uri)) { "Unable to open diagnostics output stream" }
                    .bufferedWriter(Charsets.UTF_8).use { it.write(text) }
            }.onFailure {
                Toast.makeText(this, R.string.diagnostics_export_failed, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private var pendingDiagnosticExport: String? = null

    /** Migrate the old encrypted global credential without exposing it to UI or logs. */
    private fun migrateLegacyApiKey() {
        lifecycleScope.launch {
            LEGACY_KEY_MIGRATION_MUTEX.withLock {
                val providerId = settingsRepository.settings.first().providerId
                if (apiKeyStore.hasStoredCredential(providerId, "default")) return@withLock
                val legacy = apiKeyStore.readLegacy() ?: return@withLock
                runCatching {
                    apiKeyStore.save(providerId, "default", legacy)
                    apiKeyStore.clearLegacy()
                }
            }
        }
    }

    private fun navigateTo(screen: MainScreen) {
        val current = currentScreen.value ?: MainScreen.HOME
        if (current != screen) screenBackStack += current
        currentScreen.value = screen
    }

    private fun popScreen() {
        currentScreen.value = screenBackStack.removeLastOrNull()
    }

    private fun updateSettings(transform: (com.example.hoverlet.settings.MutableSettings) -> Unit) {
        lifecycleScope.launch { settingsRepository.update(transform) }
    }

    private fun openPermissionSettings(intentFactory: () -> Intent) {
        runCatching { startActivity(intentFactory()) }.onFailure { Toast.makeText(this, R.string.permission_open_failed, Toast.LENGTH_SHORT).show() }
    }

    private fun onLanguageChange(language: AppLanguage) {
        // Persist before applying the locale: on API 33+ setting applicationLocales
        // triggers a configuration change that can recreate the activity, cancelling
        // any still-running write in this scope and leaving the stored language stale.
        lifecycleScope.launch {
            try {
                settingsRepository.update { it.appLanguage = language.serialized }
            } catch (e: Exception) {
                // Leave the stored language untouched so the next write retries cleanly;
                // do not apply the locale or recreate on a failed write.
                return@launch
            }
            localeController.apply(language)
            recreate()
        }
    }

    private suspend fun saveProviderSettings(providerId: ProviderId, draft: DraftSettings) {
        val endpoint = if (providerId == ProviderId.CUSTOM_OPENAI_COMPATIBLE) draft.apiUrl.trim()
            else ProviderRegistry.definition(providerId).defaultBaseUrl
        ProviderRegistry.validateEndpoint(providerId, endpoint)
        val model = draft.model.trim()
        require(model.isNotBlank()) { "Model is required" }
        val replacement = com.example.hoverlet.ai.provider.ApiCredential.normalize(draft.apiKey)
        if (replacement.isNotEmpty()) require(!com.example.hoverlet.ai.provider.ApiCredential.isMasked(replacement)) { "Enter a real API key" }
        providerSaveMutex.withLock {
            val previous = settingsRepository.settings.first()
            val previousConfig = runCatching { ProviderRegistry.resolve(previous, providerId) }.getOrNull()
            val previousKeyRead = apiKeyStore.read(providerId, "default")
            require(previousKeyRead != null || !apiKeyStore.hasStoredCredential(providerId, "default")) {
                "Stored API key could not be decrypted; refusing to overwrite it"
            }
            val previousKey = previousKeyRead.orEmpty()
            require(replacement.isEmpty() || !com.example.hoverlet.ai.provider.ApiCredential.isMasked(replacement))
            require(!ProviderRegistry.requiresCredentials(ProviderRegistry.definition(providerId)) || replacement.isNotBlank())
            val previousBinding = ProviderBindingResolver.resolveWithStore(previous, apiKeyStore, providerId)
            val keyReplaced = replacement.isNotEmpty() && replacement != previousKey
            // Save replacement credentials before committing the selected provider. The encrypted
            // key write is atomic on its own; if it fails, persisted provider settings stay untouched.
            if (keyReplaced) {
                LEGACY_KEY_MIGRATION_MUTEX.withLock {
                    apiKeyStore.save(providerId, "default", replacement)
                }
            }
            try {
                settingsRepository.updateProviderConfiguration(providerId, endpoint, model)
            } catch (failure: Throwable) {
                if (keyReplaced) {
                    if (previousKey.isNotEmpty()) apiKeyStore.save(providerId, "default", previousKey)
                    else apiKeyStore.clear(providerId, "default")
                }
                throw failure
            }
            val definition = ProviderRegistry.definition(providerId)
            val persisted = settingsRepository.settings.first()
            val newBinding = ProviderBindingResolver.resolveWithStore(persisted, apiKeyStore, providerId)
            val changed = previous.providerId != providerId || previousConfig?.endpoint != endpoint ||
                previousConfig?.model != model || keyReplaced ||
                previousBinding.configVersion != newBinding.configVersion
            if (changed) {
                providerVerification.invalidate(providerId, newBinding.configVersion, newBinding.connectionMode)
            }
            val completeConfig = newBinding.configured
            if (completeConfig && changed && newBinding.connectionMode == OpenAiConnectionModes.CHATGPT_SUBSCRIPTION) {
                // Subscription mode is verified through the ChatGPT flow (credentials live in the
                // OAuth store), never by sending the API-key request path. The controller mirrors
                // RUNNING/CANCELLED/terminal states into the shared verification state.
                val latest = runCatching { settingsRepository.settings.first() }.getOrNull()
                val subscriptionModel = latest?.openAiSubscriptionModel?.takeIf { it.isNotBlank() }
                    ?: openAiSubscription.state.value.selectedModel
                openAiSubscription.testConnection(apiKeyStore, subscriptionModel)
            } else if (completeConfig && changed) {
                // A changed saved configuration always re-tests once; unchanged saves never re-request.
                startProviderVerification(providerId)
            } else if (!completeConfig) {
                providerVerification.invalidate(providerId, newBinding.configVersion, newBinding.connectionMode)
            }
        }
    }

    private fun startProviderVerification(providerId: ProviderId) {
        if (providerVerification.state.value.status == ProviderVerificationStatus.RUNNING) return
        lifecycleScope.launch {
            val current = runCatching { settingsRepository.settings.first() }.getOrNull() ?: return@launch
            val binding = ProviderBindingResolver.resolveWithStore(current, apiKeyStore, providerId)
            val generation = providerVerification.beginIfIdle(
                providerId,
                configVersion = binding.configVersion,
                connectionMode = binding.connectionMode,
                requestKind = ProviderRequestKind.CONNECTION_TEST,
            ) ?: return@launch
            val job = launch {
                val outcome = try {
                    val latest = settingsRepository.settings.first()
                    ProviderConnectionTester.test(providerId, latest, apiKeyStore)
                } catch (failure: Throwable) {
                    if (failure is kotlinx.coroutines.CancellationException) {
                        providerVerification.cancel(generation)
                        throw failure
                    }
                    ProviderConnectionTester.Outcome.Failure(ProviderVerification.errorKind(failure))
                }
                when (outcome) {
                    is ProviderConnectionTester.Outcome.Success ->
                        providerVerification.complete(generation, true, expectedConfigVersion = binding.configVersion)
                    is ProviderConnectionTester.Outcome.Failure ->
                        providerVerification.complete(generation, false, outcome.kind, expectedConfigVersion = binding.configVersion)
                }
            }
            providerVerification.attach(generation, job)
            job.invokeOnCompletion { cause ->
                if (cause is kotlinx.coroutines.CancellationException) {
                    providerVerification.cancel(generation)
                }
            }
        }
    }

    private companion object {
        val LEGACY_KEY_MIGRATION_MUTEX = Mutex()
        val STARTUP_LOCK = Any()
        var startupGateStartedAt = 0L
        var startupAnimationStarted = false
        var startupGateCompleted = false
        const val SPLASH_TARGET_MS = 1_500L
    }
}
