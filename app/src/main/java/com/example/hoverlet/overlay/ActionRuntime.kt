package com.example.hoverlet.overlay

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import com.example.hoverlet.R
import com.example.hoverlet.accessibility.AccessibilityTextIo
import java.util.concurrent.atomic.AtomicReference
import com.example.hoverlet.accessibility.ContextBuilder
import com.example.hoverlet.accessibility.DirectedReplyContext
import com.example.hoverlet.accessibility.ReplyMessageCandidate
import com.example.hoverlet.accessibility.RegionTextSelection
import com.example.hoverlet.accessibility.RegionTextSelectionResult
import com.example.hoverlet.accessibility.TargetWindowIdentity
import com.example.hoverlet.accessibility.SenderIdentity
import com.example.hoverlet.accessibility.TargetCandidate
import com.example.hoverlet.accessibility.HoverletAccessibilityService
import com.example.hoverlet.accessibility.UndoHistory
import com.example.hoverlet.accessibility.Scene
import com.example.hoverlet.accessibility.readClipboardOnce
import com.example.hoverlet.actions.ActionEntry
import com.example.hoverlet.actions.ActionExecutor
import com.example.hoverlet.actions.ActionId
import com.example.hoverlet.actions.ActionInputSource
import com.example.hoverlet.actions.ActionOutputMode
import com.example.hoverlet.actions.ActionParameters
import com.example.hoverlet.actions.ActionResult
import com.example.hoverlet.actions.ActionsRepository
import com.example.hoverlet.actions.ActionsState
import com.example.hoverlet.actions.CustomAction
import com.example.hoverlet.actions.safeOutputMode
import com.example.hoverlet.actions.PolishLevel
import com.example.hoverlet.actions.ReplyPreferences
import com.example.hoverlet.actions.ReplyStyleCatalog
import com.example.hoverlet.actions.TranslateMode
import com.example.hoverlet.actions.TranslationPlan
import com.example.hoverlet.actions.LanguageDetector
import com.example.hoverlet.actions.TranslateSelectionMode
import com.example.hoverlet.actions.TranslationPlanner
import com.example.hoverlet.actions.TranslationTarget
import com.example.hoverlet.i18n.LanguageCatalog
import com.example.hoverlet.ai.UnifiedAiClient
import com.example.hoverlet.ai.provider.ApiErrorKind
import com.example.hoverlet.ai.provider.ProviderId
import com.example.hoverlet.ai.provider.ProviderRegistry
import com.example.hoverlet.settings.ApiKeyStore
import com.example.hoverlet.settings.AppSettings
import com.example.hoverlet.settings.SettingsRepository
import com.example.hoverlet.settings.OpenAiConnectionModes
import com.example.hoverlet.settings.resolvedOpenAiConnectionMode
import com.example.hoverlet.ai.oauth.OpenAiOssCredentialStore
import com.example.hoverlet.ai.oauth.OpenAiOssSubscriptionClient
import com.example.hoverlet.diagnostics.DiagnosticKind
import com.example.hoverlet.diagnostics.DiagnosticReason
import com.example.hoverlet.diagnostics.DiagnosticRepository
import com.example.hoverlet.diagnostics.DiagnosticSession
import com.example.hoverlet.diagnostics.DiagnosticStatus
import com.example.hoverlet.diagnostics.ProviderKind
import com.example.hoverlet.diagnostics.ProviderBindingResolver
import com.example.hoverlet.diagnostics.ProviderRequestHandle
import com.example.hoverlet.diagnostics.ProviderRequestKind
import com.example.hoverlet.diagnostics.ProviderConnectionFormatter
import com.example.hoverlet.diagnostics.AiDiagnosticsStateFactory
import com.example.hoverlet.diagnostics.InstallChannel
import com.example.hoverlet.diagnostics.passiveKey
import com.example.hoverlet.diagnostics.toStageState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * Connects the overlay UI with accessibility text I/O and the unified action engine.
 * Every action is triggered explicitly by the user; nothing is captured or uploaded in the background.
 *
 * Lifecycle: IDLE -> SELECTING (menu/picker) -> GENERATING (ball spinner + red Stop) -> COMPLETED / CANCELLED / FAILED.
 */
internal enum class TranslateTargetDestination { REGION, INPUT, OPTIONS }

internal fun translateTargetDestination(pendingRegion: Boolean, pendingInput: Boolean): TranslateTargetDestination = when {
    pendingRegion -> TranslateTargetDestination.REGION
    pendingInput -> TranslateTargetDestination.INPUT
    else -> TranslateTargetDestination.OPTIONS
}

internal fun translateModeForTargetSelection(configured: TranslateMode, targetChosen: Boolean): TranslateMode =
    if (targetChosen) TranslateMode.ASK_EACH_TIME else configured

class ActionRuntime(
    private val service: HoverletAccessibilityService,
    private val scope: CoroutineScope,
    private val settingsRepository: SettingsRepository,
    private val actionsRepository: ActionsRepository,
) {
    enum class ExecutionState { IDLE, SELECTING, GENERATING, COMPLETED, CANCELLED, FAILED }

    private val textIo = AccessibilityTextIo(service)
    private val apiKeyStore = ApiKeyStore(service.applicationContext)
    private val subscriptionClient = OpenAiOssSubscriptionClient(
        store = OpenAiOssCredentialStore(apiKeyStore),
        profileId = "default",
    )
    private val executor = ActionExecutor(UnifiedAiClient(), subscriptionClient)
    private val diagnosticRepository = DiagnosticRepository(service.applicationContext)
    private var diagnosticSession: DiagnosticSession? = null
    private var menuActionSelected = false
    private var openingParameterPanel = false

    private var settings = AppSettings()
    private var actions = ActionsState()
    private var replyPreferences = ReplyPreferences()
    private var favoriteMutationToken = 0L

    private var activeJob: Job? = null
    private var diagnosticRefreshJob: Job? = null
    private var captureJob: Job? = null
    private val diagnosticDebounceMs = com.example.hoverlet.accessibility.ScanBudget.DIAGNOSTICS_DEBOUNCE_MS
    private val scanCache = com.example.hoverlet.accessibility.ScanCache()
    private val scanRevision = java.util.concurrent.atomic.AtomicLong(0L)
    @Volatile private var menuCaptureToken = 0L
    private val providerVerification = com.example.hoverlet.diagnostics.ProviderVerification
    private fun usesChatGptSubscription(settings: AppSettings = this.settings): Boolean {
        if (!OpenAiConnectionModes.SUBSCRIPTION_AVAILABLE || settings.providerId != ProviderId.OPENAI) return false
        val hasApiKey = runCatching { apiKeyStore.hasStoredCredential(ProviderId.OPENAI, "default") }.getOrDefault(false)
        return settings.resolvedOpenAiConnectionMode(hasApiKey) == OpenAiConnectionModes.CHATGPT_SUBSCRIPTION
    }
    /** Resolves the effective provider config, including the separate subscription model in subscription mode. */
    private fun resolveProviderConfig(settings: AppSettings = this.settings) = runCatching {
        ProviderRegistry.resolve(settings, useSubscriptionModel = usesChatGptSubscription(settings))
    }.getOrNull()
    private var generationToken = 0L
    private var activeRequestHandle: ProviderRequestHandle? = null
    private var state: ExecutionState = ExecutionState.IDLE
    private var stopped = false

    private var lastTicket: AccessibilityTextIo.WriteTicket? = null
    private val undoHistory = UndoHistory()
    private var textEventState = com.example.hoverlet.accessibility.ActionHistoryEventPolicy.TextEventState()
    private var pendingRegionTarget = false
    private var pendingInputTranslateTarget = false
    private var temporaryTranslateTarget: String? = null
    private var temporaryTranslateTargetChosen = false
    private var temporaryReplyStyleId: String? = null
    private var pendingAskTranslationRequest: PendingRequest? = null
    private var pendingAskTranslationSource: CapturedSource? = null
    private var replyDragToken = 0L
    private var replyDragCaptureJob: Job? = null
    private var replyDragCapture: ReplyDragCapture? = null
    private var translateDragCaptureJob: Job? = null
    private var translateDragToken = 0L
    private var translateDragWindow: TargetWindowIdentity? = null
    private var translateDragCandidates = emptyList<TranslateCandidate>()
    private var lastTranslateSource: Pair<TargetWindowIdentity, String?>? = null

    private data class TranslateCandidate(
        val bounds: android.graphics.Rect,
        val text: String,
        val mode: TranslateSelectionMode,
        val sourceLanguage: String?,
    )

    /** Title of the currently open result panel, so a rejected Use can re-present it with the right heading. */
    private var lastResultTitle: String? = null

    /** Original input captured when the current result panel was presented. */
    private var resultExpectedInputText: String? = null

    /** The action awaiting explicit confirmation to read the clipboard as its source. */
    private var pendingClipboardRequest: PendingRequest? = null

    /** Remembers the last auto-filled reply so a re-generation can overwrite safely and reuse the original context. */
    private data class LastFill(
        val signature: com.example.hoverlet.accessibility.AccessibilityCapture.NodeSignature,
        val packageName: String,
        val originalInputText: String,
        val originalContext: String,
        val generatedText: String,
        val styleId: String,
        val windowSignature: String,
    )

    private var lastFill: LastFill? = null
    private var menuTargetSnapshot: TargetSnapshot? = null

    /** Identity-only snapshot taken before overlay windows are attached; never stores text. */
    private data class TargetSnapshot(
        val packageName: String,
        val rootSignature: String,
        val inputSignature: com.example.hoverlet.accessibility.AccessibilityCapture.NodeSignature?,
        val targetWindow: com.example.hoverlet.accessibility.TargetWindowIdentity?,
    )

    private data class CapturedSource(
        val text: String,
        val scene: Scene,
        val input: AccessibilityTextIo.SourceText?,
        val packageName: String,
        val explicitSelection: Boolean = false,
        val captureReason: com.example.hoverlet.accessibility.CaptureFailureReason? = null,
        val regionTranslation: Boolean = false,
        val partialIntersectionCount: Int = 0,
        val targetWindow: com.example.hoverlet.accessibility.TargetWindowIdentity? = input?.targetWindow,
        val translationSelectionMode: TranslateSelectionMode? = null,
        val translationSourceLanguage: String? = null,
    )

    private data class ReplyDragCapture(
        val token: Long,
        val captured: AccessibilityTextIo.DirectedReplySource,
        val messages: List<ReplyMessageCandidate>,
    )

    private data class PendingRequest(
        val actionId: ActionId?,
        val custom: CustomAction? = null,
        val styleId: String = "auto",
        val translateTarget: String? = null,
        val translateTargetChosen: Boolean = false,
        val polishLevelOverride: PolishLevel? = null,
        /** Reply context preserved across repeated generations; null means re-capture. */
        val contextOverride: String? = null,
        val previousReply: String? = null,
        val overwriteInputText: String? = null,
        val undoText: String? = null,
        /** Never replace the input even when it looks editable (e.g. user edited the last reply). */
        val preventOverwrite: Boolean = false,
        val regionTranslation: Boolean = false,
        /** Non-null for the directed reply gesture: only this target message is answered. */
        val directedReplyContext: DirectedReplyContext? = null,
    )

    lateinit var overlay: OverlayController

    fun start() {
        stopped = false
        scope.launch {
            providerVerification.state.collectLatest { snapshot ->
                if (overlay.isDiagnosticsOpen()) {
                    diagnosticRefreshJob?.cancel()
                    diagnosticRefreshJob = scope.launch {
                        delay(diagnosticDebounceMs)
                        if (!stopped && overlay.isDiagnosticsOpen()) showDiagnostics()
                    }
                }
            }
        }
        scope.launch { settingsRepository.settings.collectLatest { if (!stopped) settings = it } }
        scope.launch { actionsRepository.state.collectLatest { if (!stopped) actions = it } }
        scope.launch { actionsRepository.replyPreferences.collectLatest { if (!stopped) replyPreferences = it } }
    }

    fun stop() {
        stopped = true
        cancelReplyDragCapture()
        cancelTranslateDragCapture()
        favoriteMutationToken++
        diagnosticRefreshJob?.cancel()
        diagnosticRefreshJob = null
        pendingClipboardRequest = null
        diagnosticSession?.finish(DiagnosticStatus.CANCELLED, DiagnosticReason.USER_CANCELLED)
        diagnosticSession = null
        cancelActive()
    }

    private fun setState(next: ExecutionState) { state = next }

    // ---------- Ball & menu ----------

    /** Enabled actions remain available; runtime preflight decides whether they can execute. */
    fun refreshMenuForScene() {
        if (state == ExecutionState.GENERATING) return
        setState(ExecutionState.SELECTING)
        if (diagnosticSession == null) diagnosticSession = DiagnosticSession.start(diagnosticRepository)
        else if (!menuActionSelected) {
            diagnosticSession?.finish(DiagnosticStatus.MENU_ONLY, DiagnosticReason.USER_CANCELLED)
            diagnosticSession = DiagnosticSession.start(diagnosticRepository)
        }
        // Single background capture: window identity, target app metadata and editor candidate all
        // come from one resolution/scan instead of four separate main-thread traversals.
        val token = ++menuCaptureToken
        captureJob?.cancel()
        captureJob = scope.launch {
            val captured = runCatching {
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                    refreshMenuCapture()
                }
            }.getOrNull() ?: return@launch
            if (stopped || state != ExecutionState.SELECTING || token != menuCaptureToken) return@launch
            applyMenuRefresh(captured)
        }
    }

    /** Called for relevant accessibility events so short-lived scan cache entries expire immediately. */
    fun onAccessibilityContentChanged() {
        scanCache.invalidate()
        scanRevision.incrementAndGet()
    }

    private data class MenuCapture(
        val serviceAvailable: Boolean,
        val targetIdentity: com.example.hoverlet.accessibility.TargetWindowIdentity?,
        val rootSignature: String?,
        val menuInput: com.example.hoverlet.accessibility.AccessibilityCapture.InputCandidate?,
        val targetName: String?,
        val targetVersion: String?,
        val installChannel: InstallChannel,
    )

    private fun refreshMenuCapture(): MenuCapture {
        val resolvedTarget = service.resolveTargetWindow()
        val identity = resolvedTarget?.identity
        val rootSignature = identity?.let(::rootSignatureFor)
        val menuInput = runCatching { textIo.captureInputText().input }.getOrNull()
        resolvedTarget?.root?.let { runCatching { it.recycle() } }
        val packageName = identity?.packageName.orEmpty()
        val (targetName, targetVersion, installChannel) = targetAppMetadata(packageName)
        return MenuCapture(
            serviceAvailable = true,
            targetIdentity = identity,
            rootSignature = rootSignature,
            menuInput = menuInput,
            targetName = targetName,
            targetVersion = targetVersion,
            installChannel = installChannel,
        )
    }

    private fun applyMenuRefresh(captured: MenuCapture) {
        diagnosticSession?.updateEnvironment(
            serviceAvailable = captured.serviceAvailable,
            windowAvailable = captured.targetIdentity != null,
            windowResult = if (captured.targetIdentity != null) "RESOLVED" else "WINDOW_UNRESOLVED",
            hoverletVersion = runCatching {
                service.packageManager.getPackageInfo(service.packageName, 0).versionName.orEmpty()
            }.getOrNull(),
            androidVersion = android.os.Build.VERSION.RELEASE?.take(16),
            packageName = captured.targetIdentity?.packageName,
            appName = captured.targetName,
            appVersion = captured.targetVersion,
            appChannel = captured.installChannel,
            systemLanguage = java.util.Locale.getDefault().toLanguageTag(),
            provider = when (settings.providerId) {
                ProviderId.OPENAI -> ProviderKind.OPENAI_COMPATIBLE
                ProviderId.DEEPSEEK -> ProviderKind.DEEPSEEK
                ProviderId.OPENROUTER -> ProviderKind.OPENROUTER
                ProviderId.CUSTOM_OPENAI_COMPATIBLE -> ProviderKind.CUSTOM
                else -> ProviderKind.UNKNOWN
            },
        )
        diagnosticSession?.event(DiagnosticKind.MENU_OPEN, DiagnosticReason.NONE)
        menuTargetSnapshot = TargetSnapshot(
            packageName = captured.targetIdentity?.packageName.orEmpty(),
            rootSignature = captured.rootSignature ?: "unavailable",
            inputSignature = captured.menuInput?.signature,
            targetWindow = captured.targetIdentity,
        )
        overlay.setTranslateSelectionMode(actions.parameters.translateSelectionMode)
        val items = actions.orderedEntries().mapNotNull { entry ->
            when (entry) {
                is ActionEntry.Builtin -> if (!entry.enabled) null
                    else OverlayController.MenuItem(
                        entry.id.serialized, builtinMenuLabel(entry.id), builtinIcon(entry.id),
                        hasParameter = entry.id in setOf(ActionId.POLISH, ActionId.GENERATE_REPLY, ActionId.TRANSLATE),
                    )
                is ActionEntry.Custom -> if (!entry.action.enabled) null
                    else OverlayController.MenuItem(entry.action.id, entry.action.name, customIcon(entry.action.icon))
            }
        }
        overlay.setUndoState(undoHistory.count(), canClearCurrentInput())
        overlay.setReplyActionLabel(replyRowLabel())
        overlay.setMenuItems(items + OverlayController.MenuItem(
            id = "hoverlet_info",
            label = service.getString(R.string.diagnostics_title),
            iconRes = R.drawable.ic_diagnostics,
        ))
    }

    fun onDiagnosticsPanelRestored() {
        if (overlay.isDiagnosticsOpen()) showDiagnostics()
    }

    /** Debounces relevant events only while the diagnostic overlay is actually visible. */
    fun onDiagnosticsAccessibilityEvent(packageName: String?) {
        if (packageName == service.packageName || !overlay.isDiagnosticsOpen()) return
        diagnosticRefreshJob?.cancel()
        diagnosticRefreshJob = scope.launch {
            delay(diagnosticDebounceMs)
            if (!stopped && overlay.isDiagnosticsOpen()) refreshDiagnosticsCaptured()
        }
    }

    /** Single background count-only traversal, then apply on the main dispatcher. */
    private fun refreshDiagnosticsCaptured() {
        diagnosticRefreshJob?.cancel()
        diagnosticRefreshJob = scope.launch {
            val revision = scanRevision.get()
            val live = runCatching {
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                    service.capture().diagnosticSummary()
                }
            }.getOrNull() ?: return@launch
            if (stopped || revision != scanRevision.get() || !overlay.isDiagnosticsOpen()) return@launch
            applyDiagnostics(live)
        }
    }

    fun showDiagnostics() {
        if (overlay.isDiagnosticsOpen()) {
            refreshDiagnosticsCaptured()
            return
        }
        val live = service.capture().diagnosticSummary()
        applyDiagnostics(live)
    }

    private fun aiDiagnosticDetail(state: com.example.hoverlet.diagnostics.AiDiagnosticsState): String {
        val providerLabel = state.providerName
        val modelLabel = state.model
        val modeLabel = when (state.connectionMode) {
            OpenAiConnectionModes.CHATGPT_SUBSCRIPTION -> service.getString(R.string.openai_mode_chatgpt)
            else -> service.getString(R.string.openai_mode_api_key)
        }
        val base = "$providerLabel · $modeLabel · $modelLabel"
        val statusText = when (state.status) {
            com.example.hoverlet.diagnostics.AiConnectionStatus.SUCCESS ->
                service.getString(
                    R.string.provider_test_success,
                    ProviderConnectionFormatter.formatSeconds(state.durationMillis),
                )
            com.example.hoverlet.diagnostics.AiConnectionStatus.RUNNING -> service.getString(R.string.provider_test_running)
            com.example.hoverlet.diagnostics.AiConnectionStatus.FAILURE -> service.getString(
                R.string.provider_test_failed,
                service.getString(providerErrorString(state.errorKind)),
            )
            com.example.hoverlet.diagnostics.AiConnectionStatus.CANCELLED -> service.getString(R.string.provider_test_cancelled)
            com.example.hoverlet.diagnostics.AiConnectionStatus.UNVERIFIED -> service.getString(R.string.provider_test_unverified)
        }
        return base + " · " + statusText
    }

    private fun applyDiagnostics(live: com.example.hoverlet.accessibility.AccessibilityCapture.DiagnosticSummary) {
        val updatingVisiblePanel = overlay.isDiagnosticsOpen()
        menuActionSelected = true
        // Local diagnostics read only count/name metadata from one bounded tree traversal. They
        // never retain or copy node text, mutate input, or issue a network request.
        val reports = diagnosticRepository.list()
        val definition = runCatching { ProviderRegistry.definition(settings.providerId) }.getOrNull()
        val config = resolveProviderConfig()
        val aiDiagnosticsBinding = ProviderBindingResolver.resolveWithStore(settings, apiKeyStore, settings.providerId)
        val configured = aiDiagnosticsBinding.configured
        // One count-only accessibility traversal supplies the live local rows. No node text is
        // copied into this screen, a diagnostic record, a log, or the clipboard report.
        val hoverletVersionName = runCatching {
            service.packageManager.getPackageInfo(service.packageName, 0).versionName.orEmpty()
        }.getOrDefault("")
        val windowResolutionLabel = if (live.rootAccessible) "RESOLVED" else (live.failureReason?.name ?: "WINDOW_UNRESOLVED")
        val scanTerminationLabel = live.stats.termination.name
        val snapshot = com.example.hoverlet.diagnostics.PassiveDiagnosticSnapshot.fromReports(
            reports = reports,
            serviceConnected = HoverletAccessibilityService.current() != null,
            aiConfigured = configured,
        )
        val timeFormat = android.text.format.DateFormat.getTimeFormat(service)
        fun fmt(at: Long?) = at?.let { timeFormat.format(java.util.Date(it)) } ?: service.getString(R.string.diag_status_not_detected)
        val appPackage = live.rootPackage?.takeIf { it != service.packageName }
        val resolvedAppLabel = appPackage?.let { packageName ->
            runCatching {
                val info = service.packageManager.getApplicationInfo(packageName, 0)
                service.packageManager.getApplicationLabel(info).toString().takeIf(String::isNotBlank)
            }.getOrNull()
        }
        val appRecognized = live.rootAccessible && !resolvedAppLabel.isNullOrBlank()
        val safeAppLabel = resolvedAppLabel ?: service.getString(R.string.diag_status_not_detected)
        val detected = System.currentTimeMillis()
        val providerVerificationSnapshot = providerVerification.state.value
        val stageLabels = mapOf(
            com.example.hoverlet.diagnostics.DiagnosticStage.ACCESSIBILITY_SERVICE to service.getString(R.string.diag_stage_accessibility),
            com.example.hoverlet.diagnostics.DiagnosticStage.APP_WINDOW_RECOGNITION to service.getString(R.string.diag_stage_window),
            com.example.hoverlet.diagnostics.DiagnosticStage.INPUT_RECOGNITION to service.getString(R.string.diag_stage_input),
            com.example.hoverlet.diagnostics.DiagnosticStage.CONTENT_RECOGNITION to service.getString(R.string.diag_stage_content),
            com.example.hoverlet.diagnostics.DiagnosticStage.AI_SERVICE to service.getString(R.string.diag_stage_ai),
        )
        val currentAiState = AiDiagnosticsStateFactory.fromStore(settings, providerVerificationSnapshot, apiKeyStore)
        fun detailFor(observation: com.example.hoverlet.diagnostics.PassiveStageObservation): String {
            val stage = observation.stage
            val summary = observation.summary
            return when (stage) {
                com.example.hoverlet.diagnostics.DiagnosticStage.ACCESSIBILITY_SERVICE ->
                    service.getString(R.string.diag_detail_service_connected) + " · " + safeAppLabel + " · " + fmt(detected)
                com.example.hoverlet.diagnostics.DiagnosticStage.APP_WINDOW_RECOGNITION -> if (appRecognized) {
                    service.getString(R.string.diag_live_app_name, safeAppLabel)
                } else service.getString(R.string.diag_live_window_unavailable)
                com.example.hoverlet.diagnostics.DiagnosticStage.INPUT_RECOGNITION -> if (!live.rootAccessible) {
                    service.getString(R.string.diag_live_input_unavailable)
                } else if (live.editableInputCount == 0) {
                    service.getString(R.string.diag_live_no_inputs)
                } else service.getString(R.string.diag_live_inputs, live.editableInputCount, live.focusedInputCount)
                com.example.hoverlet.diagnostics.DiagnosticStage.CONTENT_RECOGNITION -> if (!live.rootAccessible) {
                    service.getString(R.string.diag_live_content_unavailable)
                } else if (live.textNodeCount == 0) {
                    service.getString(R.string.diag_live_no_content)
                } else service.getString(R.string.diag_live_content, live.textNodeCount, live.characterCount)
                com.example.hoverlet.diagnostics.DiagnosticStage.AI_SERVICE -> aiDiagnosticDetail(currentAiState)
                            }
        }
        fun stateLabel(state: com.example.hoverlet.diagnostics.PassiveDiagnosticState): String = service.getString(
            when (state) {
                com.example.hoverlet.diagnostics.PassiveDiagnosticState.SUCCESS -> R.string.diag_status_available
                com.example.hoverlet.diagnostics.PassiveDiagnosticState.WARNING -> R.string.diag_status_configured_unverified
                com.example.hoverlet.diagnostics.PassiveDiagnosticState.RUNNING -> R.string.provider_verify_running
                com.example.hoverlet.diagnostics.PassiveDiagnosticState.FAILURE -> R.string.diag_status_failed
                com.example.hoverlet.diagnostics.PassiveDiagnosticState.NOT_DETECTED -> R.string.diag_status_not_detected
                com.example.hoverlet.diagnostics.PassiveDiagnosticState.NOT_APPLICABLE -> R.string.diag_status_not_applicable
            },
        )
        val aiState = currentAiState
        val serviceConnected = HoverletAccessibilityService.current() != null
        val visibleStages = com.example.hoverlet.diagnostics.OverlayDiagnosticsPolicy.visibleStages
        val rows = visibleStages.map { stage ->
            val observation = snapshot.observation(stage)
            val state = when (stage) {
                com.example.hoverlet.diagnostics.DiagnosticStage.ACCESSIBILITY_SERVICE ->
                    if (serviceConnected) com.example.hoverlet.diagnostics.PassiveDiagnosticState.SUCCESS else com.example.hoverlet.diagnostics.PassiveDiagnosticState.FAILURE
                com.example.hoverlet.diagnostics.DiagnosticStage.APP_WINDOW_RECOGNITION -> when {
                    live.rootAccessible && appRecognized && serviceConnected -> com.example.hoverlet.diagnostics.PassiveDiagnosticState.SUCCESS
                    else -> com.example.hoverlet.diagnostics.PassiveDiagnosticState.FAILURE
                }
                com.example.hoverlet.diagnostics.DiagnosticStage.INPUT_RECOGNITION -> if (live.rootAccessible && live.editableInputCount > 0) com.example.hoverlet.diagnostics.PassiveDiagnosticState.SUCCESS else com.example.hoverlet.diagnostics.PassiveDiagnosticState.FAILURE
                com.example.hoverlet.diagnostics.DiagnosticStage.CONTENT_RECOGNITION -> if (live.rootAccessible && live.textNodeCount > 0) com.example.hoverlet.diagnostics.PassiveDiagnosticState.SUCCESS else com.example.hoverlet.diagnostics.PassiveDiagnosticState.FAILURE
                com.example.hoverlet.diagnostics.DiagnosticStage.AI_SERVICE -> when (aiState.status) {
                    com.example.hoverlet.diagnostics.AiConnectionStatus.SUCCESS -> com.example.hoverlet.diagnostics.PassiveDiagnosticState.SUCCESS
                    com.example.hoverlet.diagnostics.AiConnectionStatus.FAILURE, com.example.hoverlet.diagnostics.AiConnectionStatus.CANCELLED -> com.example.hoverlet.diagnostics.PassiveDiagnosticState.FAILURE
                    com.example.hoverlet.diagnostics.AiConnectionStatus.RUNNING -> com.example.hoverlet.diagnostics.PassiveDiagnosticState.RUNNING
                    com.example.hoverlet.diagnostics.AiConnectionStatus.UNVERIFIED -> com.example.hoverlet.diagnostics.PassiveDiagnosticState.WARNING
                }
            }
            val label = when (stage) {
                com.example.hoverlet.diagnostics.DiagnosticStage.AI_SERVICE -> when (aiState.status) {
                    com.example.hoverlet.diagnostics.AiConnectionStatus.SUCCESS -> service.getString(R.string.diag_status_available)
                    com.example.hoverlet.diagnostics.AiConnectionStatus.RUNNING -> service.getString(R.string.provider_test_running)
                    com.example.hoverlet.diagnostics.AiConnectionStatus.FAILURE, com.example.hoverlet.diagnostics.AiConnectionStatus.CANCELLED -> service.getString(R.string.diag_status_failed)
                    com.example.hoverlet.diagnostics.AiConnectionStatus.UNVERIFIED -> if (aiState.configured) service.getString(R.string.diag_status_configured_unverified) else service.getString(R.string.diag_detail_ai_incomplete)
                }
                com.example.hoverlet.diagnostics.DiagnosticStage.APP_WINDOW_RECOGNITION -> when {
                    !serviceConnected -> service.getString(R.string.diag_status_failed)
                    appRecognized -> service.getString(R.string.diag_status_available)
                    else -> service.getString(R.string.diag_status_not_detected)
                }
                com.example.hoverlet.diagnostics.DiagnosticStage.ACCESSIBILITY_SERVICE ->
                    if (state == com.example.hoverlet.diagnostics.PassiveDiagnosticState.SUCCESS) service.getString(R.string.diag_status_connected) else service.getString(R.string.diag_status_failed)
                else -> stateLabel(state)
            }
            val detail = when (stage) {
                com.example.hoverlet.diagnostics.DiagnosticStage.APP_WINDOW_RECOGNITION -> when {
                    !serviceConnected -> service.getString(R.string.diag_detail_service_missing)
                    appRecognized -> service.getString(R.string.diag_live_app_name, safeAppLabel) + " · " + service.getString(R.string.diag_detail_service_connected)
                    else -> service.getString(R.string.diag_live_window_unavailable)
                }
                com.example.hoverlet.diagnostics.DiagnosticStage.AI_SERVICE -> aiDiagnosticDetail(aiState)
                else -> observation?.let(::detailFor) ?: service.getString(R.string.diag_live_window_unavailable)
            }
            OverlayController.DiagnosticRow(
                stage = stageLabels.getValue(stage),
                state = label,
                detail = detail,
                stageType = stage,
                stateType = state.toStageState(),
                passiveState = state,
            )
        }
        val reportTime = java.text.DateFormat.getDateTimeInstance().format(java.util.Date(detected))
        val appVersion = runCatching {
            service.packageManager.getPackageInfo(service.packageName, 0).versionName.orEmpty()
        }.getOrDefault("")
        // Build the clipboard report from an explicit whitelist. App labels and historical summaries
        // can be arbitrary strings, so only include fixed localized reasons and numeric live counts.
        val reportRows = rows.map { row ->
            val detail = when (row.stageType) {
                com.example.hoverlet.diagnostics.DiagnosticStage.ACCESSIBILITY_SERVICE -> service.getString(
                    if (serviceConnected) R.string.diag_detail_service_connected else R.string.diag_detail_service_missing,
                )
                com.example.hoverlet.diagnostics.DiagnosticStage.APP_WINDOW_RECOGNITION -> service.getString(
                    if (live.rootAccessible && appRecognized && serviceConnected) R.string.diag_status_available else R.string.diag_live_window_unavailable,
                )
                com.example.hoverlet.diagnostics.DiagnosticStage.INPUT_RECOGNITION -> when {
                    !live.rootAccessible -> service.getString(R.string.diag_live_input_unavailable)
                    live.editableInputCount == 0 -> service.getString(R.string.diag_live_no_inputs)
                    else -> service.getString(R.string.diag_live_inputs, live.editableInputCount, live.focusedInputCount)
                }
                com.example.hoverlet.diagnostics.DiagnosticStage.CONTENT_RECOGNITION -> when {
                    !live.rootAccessible -> service.getString(R.string.diag_live_content_unavailable)
                    live.textNodeCount == 0 -> service.getString(R.string.diag_live_no_content)
                    else -> service.getString(R.string.diag_live_content, live.textNodeCount, live.characterCount)
                }
                com.example.hoverlet.diagnostics.DiagnosticStage.AI_SERVICE -> aiDiagnosticDetail(aiState)
            }
            row.stage to row.state to detail
        }
        val safeReport = buildString {
            appendLine(service.getString(R.string.diagnostics_title))
            appendLine("$reportTime · Android ${android.os.Build.VERSION.RELEASE} (API ${android.os.Build.VERSION.SDK_INT}) · Hoverlet $appVersion")
            appPackage?.takeIf { it.matches(Regex("[A-Za-z][A-Za-z0-9_]*(?:\\.[A-Za-z][A-Za-z0-9_]*)+")) }?.let { pkg ->
                appendLine("App: $pkg ${appVersionForPackage(pkg)}")
            }
            appendLine(
                "Window: $windowResolutionLabel · scan ms=${live.stats.elapsedMs} · nodes=${live.stats.nodes} · depth=${live.stats.depth}" +
                    " · textNodes=${live.stats.textNodes} · editables=${live.stats.editableNodes} · stop=${scanTerminationLabel}" +
                    " · failure=${live.failureReason?.name ?: "NONE"}",
            )
            diagnosticSession?.updateEnvironment(
                windowAvailable = live.rootAccessible,
                windowResult = windowResolutionLabel,
                nodeCount = live.stats.nodes,
                maxDepth = live.stats.depth,
                textNodeCount = live.stats.textNodes,
                editableNodeCount = live.stats.editableNodes,
                scanDurationMillis = live.stats.elapsedMs,
                termination = scanTerminationLabel,
                hoverletVersion = hoverletVersionName.takeIf(String::isNotBlank),
                androidVersion = android.os.Build.VERSION.RELEASE?.take(16),
                packageName = live.rootPackage?.takeIf { it != service.packageName },
                appName = resolvedAppLabel?.takeIf { it in setOf("ChatGPT", "WeChat", "QQ", "Telegram", "OpenAI", "DeepSeek", "OpenRouter", "Hoverlet", "Custom provider", "Android system") },
            )
            reportRows.forEach { (stageAndState, detail) ->
                appendLine()
                appendLine("${stageAndState.first}: ${stageAndState.second}")
                append(detail)
            }
        }
        val copyReport: () -> Unit = { onResultCopy(safeReport); Unit }
        if (updatingVisiblePanel) overlay.updateDiagnostics(rows, safeReport, copyReport)
        else overlay.showDiagnostics(rows, safeReport, copyReport)
        diagnosticSession?.finish(DiagnosticStatus.MENU_ONLY, DiagnosticReason.AI_NOT_RUN)
        diagnosticSession = null
        menuActionSelected = false
    }

    fun onMenuAction(id: String, longPress: Boolean) {
        if (state == ExecutionState.GENERATING) return
        setState(ExecutionState.SELECTING)
        val builtin = ActionId.fromSerialized(id)
        if (builtin != null) {
            menuActionSelected = true
            runAction(builtin, longPress)
            return
        }
        val custom = actions.customById(id) ?: return
        menuActionSelected = true
        when (custom.inputSource) {
            ActionInputSource.READING -> startCustomReadingSelection(custom)
            ActionInputSource.INPUT, ActionInputSource.AUTO -> execute(PendingRequest(actionId = null, custom = custom))
        }
    }

    fun onMenuClosed() {
        openingParameterPanel = false
        // Any menu close tears down transient UI state; a leftover target or a pending
        // language question must never survive into the next menu.
        clearTemporaryTranslateTarget()
        clearTemporaryReplyStyle()
        pendingRegionTarget = false
        pendingInputTranslateTarget = false
        if (!menuActionSelected) {
            diagnosticSession?.finish(DiagnosticStatus.MENU_ONLY, DiagnosticReason.USER_CANCELLED)
            diagnosticSession = null
            menuTargetSnapshot = null
        }
        menuActionSelected = false
    }

    fun onPanelDismissed() {
        clearTemporaryTranslateTarget()
        clearTemporaryReplyStyle()
        diagnosticSession?.finish(DiagnosticStatus.MENU_ONLY, DiagnosticReason.USER_CANCELLED)
        diagnosticSession = null
        menuTargetSnapshot = null
        menuActionSelected = false
    }

    fun onPanelReturnToMenu() {
        clearTemporaryTranslateTarget()
        clearTemporaryReplyStyle()
        pendingRegionTarget = false
        pendingInputTranslateTarget = false
        menuActionSelected = false
    }

    private fun runAction(actionId: ActionId, longPress: Boolean) {
        when (actionId) {
            ActionId.POLISH -> {
                if (longPress) {
                    openingParameterPanel = true
                    overlay.showPolishLevelPicker(actions.parameters.polishLevel.serialized)
                    openingParameterPanel = false
                } else execute(PendingRequest(actionId = ActionId.POLISH))
            }
            ActionId.GENERATE_REPLY -> {
                if (longPress) {
                    openingParameterPanel = true
                    overlay.showReplyStylePicker(
                        OverlayController.ReplyPickerState(
                            favorites = replyPreferences.favorites,
                            recent = replyPreferences.recent,
                            defaultStyleId = actions.parameters.replyDefaultStyleId,
                            selectedStyleId = temporaryReplyStyleId,
                        ),
                    )
                    // The picker owns no menu state; do not let a later menu close swallow
                    // the teardown of whatever user flow is actually active.
                    openingParameterPanel = false
                } else {
                    // A plain tap only hints the drag gesture; generation starts on release over a target.
                    overlay.showToast(service.getString(R.string.reply_drag_hint))
                }
            }
            ActionId.TRANSLATE -> {
                if (longPress) {
                    openingParameterPanel = true
                    overlay.showTranslateOptions(
                        selectedMode = actions.parameters.translateSelectionMode,
                        selectedTarget = actions.parameters.translateFixedTarget,
                        targetIsFixed = actions.parameters.translateMode == TranslateMode.FIXED,
                    )
                    openingParameterPanel = false
                } else {
                    overlay.showToast(service.getString(R.string.translate_drag_hint))
                    menuActionSelected = false
                    setState(ExecutionState.IDLE)
                }
            }
        }
    }

    fun onPolishLevelSelected(level: String) {
        val parsed = PolishLevel.fromSerialized(level)
        persistActionParameters { it.copy(polishLevel = parsed) }
    }

    private fun persistActionParameters(transform: (ActionParameters) -> ActionParameters) {
        val optimistic = transform(actions.parameters)
        actions = actions.copy(parameters = optimistic)
        overlay.setMenuActionLabel(ActionId.POLISH.serialized, polishMenuLabel(optimistic.polishLevel))
        overlay.setReplyActionLabel(replyRowLabel())
        overlay.setMenuActionLabel(ActionId.TRANSLATE.serialized, builtinMenuLabel(ActionId.TRANSLATE))
        overlay.setTranslateSelectionMode(optimistic.translateSelectionMode)
        scope.launch {
            runCatching { actionsRepository.updateTranslationParameters(transform) }
                .onFailure { overlay.showToast(service.getString(R.string.error_generic)) }
        }
        overlay.openMainMenu()
    }

    fun onTranslateSelectionModeSelected(mode: String) {
        val parsed = TranslateSelectionMode.fromSerialized(mode)
        persistActionParameters { it.copy(translateSelectionMode = parsed) }
    }

    fun currentRecentTranslateTargets(): List<String> = actions.parameters.recentTranslateTargets

    fun onTranslateDefaultTargetSelected(target: String?) {
        val canonical = target?.let(LanguageCatalog::canonicalize)
        persistActionParameters { latest ->
            if (canonical == null) latest.copy(translateMode = TranslateMode.SMART_SWITCH)
            else latest.copy(
                translateMode = TranslateMode.FIXED,
                translateFixedTarget = canonical,
                recentTranslateTargets = (listOf(canonical) + latest.recentTranslateTargets.filterNot { it == canonical }).take(3),
            )
        }
    }

    private fun translationPlan(sourceLanguage: String?, target: String?, targetChosen: Boolean, parameters: ActionParameters): TranslationPlan =
        TranslationPlanner.planForSourceLanguage(
            translateModeForTargetSelection(parameters.translateMode, targetChosen), target, parameters, sourceLanguage,
        )

    fun translateWordAvailable(): Boolean {
        val window = menuTargetSnapshot?.targetWindow ?: service.currentTargetWindowIdentity()
        val sourceLanguage = lastTranslateSource?.takeIf { window?.sameWindow(it.first) == true }?.second
        return translationPlan(sourceLanguage, temporaryTranslateTarget, temporaryTranslateTargetChosen, actions.parameters).wordAvailable
    }

    fun onTranslateDragStart(mode: TranslateSelectionMode) {
        cancelTranslateDragCapture()
        val token = ++translateDragToken
        val expectedWindow = menuTargetSnapshot?.targetWindow ?: service.currentTargetWindowIdentity()
        val parameters = actions.parameters
        val target = temporaryTranslateTarget
        val targetChosen = temporaryTranslateTargetChosen
        translateDragCaptureJob = scope.launch {
            val candidates = runCatching {
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                    val languages = mutableMapOf<String, String?>()
                    fun languageOf(text: String): String? = languages.getOrPut(text) { LanguageDetector.detect(text) }
                    fun modeFor(language: String?) = translationPlan(language, target, targetChosen, parameters).selectionMode(mode)

                    val words = if (mode == TranslateSelectionMode.WORD) {
                        textIo.captureWordCandidates(expectedWindow).words.mapNotNull { word ->
                            val language = languageOf(word.context.ifBlank { word.word })
                            if (modeFor(language) != TranslateSelectionMode.WORD) null
                            else TranslateCandidate(word.bounds, "Selected word: ${word.word}\nContext: ${word.context}", mode, language)
                        }
                    } else emptyList()
                    val needsParagraphs = mode == TranslateSelectionMode.PARAGRAPH ||
                        listOf("zh-Hans", "zh-Hant").any { modeFor(it) == TranslateSelectionMode.PARAGRAPH }
                    val paragraphs = if (needsParagraphs) {
                        textIo.captureParagraphCandidates(expectedWindow).paragraphs.mapNotNull { paragraph ->
                            val language = languageOf(paragraph.text)
                            val text = RegionTextSelection.limit(RegionTextSelectionResult(listOf(paragraph.text), 0)).texts.singleOrNull()
                            if (modeFor(language) != TranslateSelectionMode.PARAGRAPH || text == null) null
                            else TranslateCandidate(paragraph.bounds, text, TranslateSelectionMode.PARAGRAPH, language)
                        }
                    } else emptyList()
                    words + paragraphs
                }
            }.getOrDefault(emptyList())
            if (stopped || token != translateDragToken) return@launch
            translateDragCaptureJob = null
            translateDragWindow = expectedWindow
            translateDragCandidates = candidates
            overlay.setTranslateTargets(candidates.mapIndexedNotNull { index, candidate ->
                val bounds = candidate.bounds
                if (bounds.isEmpty) null
                else TargetCandidate(index, com.example.hoverlet.accessibility.IntRect(bounds.left, bounds.top, bounds.right, bounds.bottom))
            })
        }
    }

    fun onTranslateDragTargetChanged(targetId: Int): Boolean {
        val window = translateDragWindow ?: return false
        val candidate = translateDragCandidates.getOrNull(targetId) ?: return false
        lastTranslateSource = window to candidate.sourceLanguage
        return candidate.mode == TranslateSelectionMode.PARAGRAPH &&
            actions.parameters.translateSelectionMode == TranslateSelectionMode.WORD
    }

    fun onTranslateDragCancel() {
        cancelTranslateDragCapture()
        overlay.setMenuActionLabel(ActionId.TRANSLATE.serialized, builtinMenuLabel(ActionId.TRANSLATE))
    }

    private fun cancelTranslateDragCapture() {
        translateDragToken++
        translateDragCaptureJob?.cancel()
        translateDragCaptureJob = null
        translateDragWindow = null
        translateDragCandidates = emptyList()
    }

    fun onTranslateDragSelected(targetId: Int?) {
        menuActionSelected = true
        val candidate = targetId?.let(translateDragCandidates::getOrNull)
        val expectedWindow = translateDragWindow
        cancelTranslateDragCapture()
        val sameWindow = expectedWindow != null && service.currentTargetWindowIdentity()?.let(expectedWindow::sameWindow) == true
        if (candidate == null || expectedWindow == null || !sameWindow) {
            clearTemporaryTranslateTarget()
            menuTargetSnapshot = null
            diagnosticSession?.finish(DiagnosticStatus.FAILED, DiagnosticReason.NO_ACCESSIBLE_CHAT_TEXT)
            diagnosticSession = null
            overlay.showToast(service.getString(R.string.translate_selection_unavailable))
            setState(ExecutionState.IDLE)
            return
        }
        lastTranslateSource = expectedWindow to candidate.sourceLanguage
        val captured = CapturedSource(
            text = candidate.text,
            scene = Scene.READING,
            input = null,
            packageName = expectedWindow.packageName,
            explicitSelection = true,
            regionTranslation = true,
            targetWindow = expectedWindow,
            translationSelectionMode = candidate.mode,
            translationSourceLanguage = candidate.sourceLanguage,
        )
        val request = PendingRequest(
            actionId = ActionId.TRANSLATE,
            translateTarget = temporaryTranslateTarget,
            translateTargetChosen = temporaryTranslateTargetChosen,
            regionTranslation = true,
        )
        clearTemporaryTranslateTarget()
        execute(request, captured)
    }

    fun onReplyStyleSelected(styleId: String) {
        // Choosing a style is a temporary choice for the next directed reply; it never overwrites the default.
        temporaryReplyStyleId = styleId
        scope.launch { actionsRepository.recordRecentStyle(styleId) }
        overlay.setReplyActionLabel(replyRowLabel())
        overlay.openMainMenu()
        overlay.showToast(service.getString(R.string.reply_drag_hint))
    }

    private fun replyRowLabel(): String {
        val styleId = temporaryReplyStyleId ?: actions.parameters.replyDefaultStyleId
        val style = ReplyStyleCatalog.byId(styleId)
        val res = service.resources.getIdentifier("style_${style.id}", "string", service.packageName)
        val name = if (res != 0) service.getString(res) else style.name
        return service.getString(R.string.reply_action_with_style, builtinLabel(ActionId.GENERATE_REPLY), name)
    }

    // ---------- Directed reply drag gesture ----------

    fun onReplyDragStart() {
        // Stop any in-flight menu refresh so it cannot rebuild the menu under the active gesture.
        menuCaptureToken++
        cancelReplyDragCapture()
        val token = ++replyDragToken
        menuActionSelected = true
        replyDragCaptureJob = scope.launch {
            val capturedHolder = AtomicReference<AccessibilityTextIo.DirectedReplySource?>(null)
            var handedOff = false
            try {
                val captured = runCatching {
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                        textIo.captureDirectedReplyCandidates()?.also { capturedHolder.set(it) }
                    }
                }.getOrNull()
                if (stopped || token != replyDragToken) return@launch
                replyDragCaptureJob = null
                if (captured == null) {
                    replyDragCapture = null
                    overlay.setReplyTargets(emptyList())
                    return@launch
                }
                replyDragCapture = ReplyDragCapture(token, captured, captured.messages)
                handedOff = true
                val targets = captured.messages.mapNotNull { message ->
                    message.bounds?.takeIf { it.hasPositiveArea() }?.let { TargetCandidate(message.id, it) }
                }
                overlay.setReplyTargets(targets)
            } finally {
                // Cancellation during withContext can discard its return value; the holder still
                // references the retained editor node so it can be recycled here instead of leaking.
                if (!handedOff) capturedHolder.get()?.source?.input?.let { textIo.releaseRetainedInput(it) }
            }
        }
    }

    fun onTutorialSeen(kind: String) {
        scope.launch { settingsRepository.markTutorialSeen(kind) }
    }

    fun onReplyDragCancel() {
        cancelReplyDragCapture()
        clearTemporaryReplyStyle()
        // The gesture ended without choosing an action; let the menu behave like a freshly opened
        // one so its eventual close finishes the diagnostics session instead of leaving it RUNNING.
        menuActionSelected = false
    }

    /** Ends a directed-reply gesture that produced no valid target: no AI request is made. */
    private fun finishReplyDragCancelled() {
        clearTemporaryReplyStyle()
        menuActionSelected = false
        diagnosticSession?.finish(DiagnosticStatus.CANCELLED, DiagnosticReason.REPLY_TARGET_UNRESOLVED)
        diagnosticSession = null
    }

    fun onReplyDragEnd(targetId: Int?) {
        val capture = replyDragCapture
        replyDragCapture = null
        replyDragCaptureJob = null
        replyDragToken++
        if (capture == null) {
            finishReplyDragCancelled()
            return
        }
        if (targetId == null) {
            textIo.releaseRetainedInput(capture.captured.source.input)
            finishReplyDragCancelled()
            overlay.showToast(service.getString(R.string.reply_target_missing))
            return
        }
        val directed = ContextBuilder.build(capture.messages, targetId)
        if (directed == null || directed.targetText.isBlank()) {
            textIo.releaseRetainedInput(capture.captured.source.input)
            finishReplyDragCancelled()
            overlay.showToast(service.getString(R.string.reply_target_missing))
            return
        }
        val styleId = temporaryReplyStyleId ?: actions.parameters.replyDefaultStyleId
        temporaryReplyStyleId = null
        val source = capture.captured.source
        val pushed = CapturedSource(
            text = directed.targetText,
            scene = Scene.READING,
            input = source,
            packageName = source.input?.signature?.packageName ?: service.currentPackageName(),
            captureReason = source.captureReason,
            targetWindow = source.targetWindow,
        )
        val request = planReply(styleId).copy(directedReplyContext = directed)
        overlay.setReplyActionLabel(replyRowLabel())
        execute(request, pushed)
    }

    /** Drops the one-shot Reply style and restores the Reply row label to the saved default. */
    private fun clearTemporaryReplyStyle() {
        temporaryReplyStyleId = null
        overlay.setReplyActionLabel(replyRowLabel())
    }

    private fun cancelReplyDragCapture() {
        replyDragToken++
        replyDragCaptureJob?.cancel()
        replyDragCaptureJob = null
        replyDragCapture?.captured?.source?.input?.let { textIo.releaseRetainedInput(it) }
        replyDragCapture = null
    }

    fun onReplyStyleLongPress(styleId: String) {
        val previous = replyPreferences
        val mutationToken = ++favoriteMutationToken
        // Apply locally first so the picker reflects the tap immediately...
        val optimistic = previous.toggledFavorite(styleId)
        replyPreferences = optimistic
        val message = service.getString(if (styleId in optimistic.favorites) R.string.reply_favorite_added else R.string.reply_favorite_removed)
        overlay.refreshReplyStylePicker(OverlayController.ReplyPickerState(
            optimistic.favorites,
            optimistic.recent,
            actions.parameters.replyDefaultStyleId,
            selectedStyleId = temporaryReplyStyleId ?: actions.parameters.replyDefaultStyleId,
        ))
        overlay.showToast(message)
        // Persist the exact proposed state. The repository returns the resulting state, but a
        // failed edit may leave that value at its default, so treat exceptions and mismatches as
        // failures and restore the prior in-memory/UI state.
        scope.launch {
            val saved = runCatching { actionsRepository.toggleFavoriteStyle(styleId) }
                .getOrNull()
            if (stopped) return@launch
            if (mutationToken == favoriteMutationToken &&
                saved != optimistic.isFavorite(styleId) &&
                replyPreferences == optimistic
            ) {
                replyPreferences = previous
                overlay.refreshReplyStylePicker(OverlayController.ReplyPickerState(
                    previous.favorites,
                    previous.recent,
                    actions.parameters.replyDefaultStyleId,
                    selectedStyleId = temporaryReplyStyleId ?: actions.parameters.replyDefaultStyleId,
                ))
                overlay.showToast(service.getString(R.string.toast_favorite_sync_failed))
            }
        }
    }

    fun onTranslateModeSelected(mode: String) {
        if (mode == TranslateSelectionMode.PARAGRAPH.serialized.lowercase() || mode == TranslateSelectionMode.WORD.serialized.lowercase()) {
            onTranslateSelectionModeSelected(mode)
            return
        }
        when (mode) {
            "region" -> {
                pendingInputTranslateTarget = false
                if (temporaryTranslateTargetChosen) {
                    temporaryTranslateTargetChosen = false
                    startRegionTranslation(temporaryTranslateTarget, targetChosen = true)
                } else if (actions.parameters.translateMode == TranslateMode.ASK_EACH_TIME) {
                    pendingRegionTarget = true
                    pendingInputTranslateTarget = false
                    openingParameterPanel = true
                    overlay.showTranslateTargetPicker(
                        savedSelectionMode = actions.parameters.translateSelectionMode,
                        savedTarget = actions.parameters.translateFixedTarget,
                        savedTargetIsFixed = actions.parameters.translateMode == TranslateMode.FIXED,
                        recentTargets = actions.parameters.recentTranslateTargets,
                    )
                    openingParameterPanel = false
                } else startRegionTranslation(null)
            }
            "input" -> if (actions.parameters.translateMode == TranslateMode.ASK_EACH_TIME && !temporaryTranslateTargetChosen) {
                pendingRegionTarget = false
                pendingInputTranslateTarget = true
                openingParameterPanel = true
                overlay.showTranslateTargetPicker(
                    savedSelectionMode = actions.parameters.translateSelectionMode,
                    savedTarget = actions.parameters.translateFixedTarget,
                    savedTargetIsFixed = actions.parameters.translateMode == TranslateMode.FIXED,
                    recentTargets = actions.parameters.recentTranslateTargets,
                )
                openingParameterPanel = false
            } else {
                pendingRegionTarget = false
                pendingInputTranslateTarget = false
                execute(PendingRequest(actionId = ActionId.TRANSLATE, translateTarget = temporaryTranslateTarget, translateTargetChosen = temporaryTranslateTargetChosen))
            }
            "target" -> {
                // Choosing a concrete language here goes straight into region selection.
                pendingRegionTarget = true
                pendingInputTranslateTarget = false
                openingParameterPanel = true
                if (temporaryTranslateTargetChosen) overlay.showTranslateTargetPicker(
                    temporaryTranslateTarget,
                    targetChosen = true,
                    showAuto = false,
                    savedSelectionMode = actions.parameters.translateSelectionMode,
                    savedTarget = actions.parameters.translateFixedTarget,
                    savedTargetIsFixed = actions.parameters.translateMode == TranslateMode.FIXED,
                    recentTargets = actions.parameters.recentTranslateTargets,
                ) else overlay.showTranslateTargetPicker(
                    showAuto = false,
                    savedSelectionMode = actions.parameters.translateSelectionMode,
                    savedTarget = actions.parameters.translateFixedTarget,
                    savedTargetIsFixed = actions.parameters.translateMode == TranslateMode.FIXED,
                    recentTargets = actions.parameters.recentTranslateTargets,
                )
                openingParameterPanel = false
            }
        }
    }

    fun onTranslateTargetSelected(target: String?) {
        val selectedTarget = target?.let(LanguageCatalog::canonicalize)
        val targetChosen = selectedTarget != null
        if (selectedTarget != null) {
            val updatedRecents = (listOf(selectedTarget) + actions.parameters.recentTranslateTargets.filterNot { it == selectedTarget }).take(3)
            actions = actions.copy(parameters = actions.parameters.copy(recentTranslateTargets = updatedRecents))
            scope.launch {
                runCatching { actionsRepository.recordRecentTranslationTarget(selectedTarget) }
                    .onFailure { overlay.showToast(service.getString(R.string.error_generic)) }
            }
        }
        // If a Smart Switch English-system translation paused to ask for a target, resume it now.
        // Clearing the stored pair first guarantees a stale ask cannot outlive this selection.
        val pendingAsk = pendingAskTranslationRequest
        if (pendingAsk != null) {
            val source = pendingAskTranslationSource
            clearTemporaryTranslateTarget()
            temporaryTranslateTarget = selectedTarget
            temporaryTranslateTargetChosen = targetChosen
            if (source != null) {
                val resumed = if (pendingAsk.regionTranslation) {
                    val request = pendingAsk.copy(translateTarget = selectedTarget, translateTargetChosen = true)
                    execute(request, source)
                    null
                } else pendingAsk.copy(translateTarget = selectedTarget, translateTargetChosen = true)
                if (resumed != null) execute(resumed)
            } else execute(pendingAsk.copy(translateTarget = selectedTarget, translateTargetChosen = true))
            return
        }
        val resumeRegion = pendingRegionTarget
        val resumeInput = pendingInputTranslateTarget
        pendingRegionTarget = false
        pendingInputTranslateTarget = false
        when (translateTargetDestination(resumeRegion, resumeInput)) {
            TranslateTargetDestination.REGION -> {
                temporaryTranslateTarget = selectedTarget
                temporaryTranslateTargetChosen = targetChosen
                startRegionTranslation(selectedTarget, targetChosen = targetChosen)
            }
            TranslateTargetDestination.INPUT -> {
                temporaryTranslateTarget = selectedTarget
                temporaryTranslateTargetChosen = targetChosen
                val request = PendingRequest(actionId = ActionId.TRANSLATE, translateTarget = selectedTarget, translateTargetChosen = targetChosen)
                clearTemporaryTranslateTarget()
                execute(request)
            }
            TranslateTargetDestination.OPTIONS -> {
                // Selecting a concrete target language immediately starts region selection; the
                // temporary override applies to this translation only and never updates app defaults.
                temporaryTranslateTarget = selectedTarget
                temporaryTranslateTargetChosen = targetChosen
                startRegionTranslation(selectedTarget, targetChosen = targetChosen)
            }
        }
    }

    private fun clearTemporaryTranslateTarget() {
        temporaryTranslateTarget = null
        temporaryTranslateTargetChosen = false
        pendingAskTranslationRequest = null
        pendingAskTranslationSource = null
    }

    fun onTranslateDragSelected(bounds: android.graphics.Rect, mode: TranslateSelectionMode) {
        menuActionSelected = true
        completeRegionTranslation(bounds, temporaryTranslateTarget, temporaryTranslateTargetChosen, mode)
    }

    private fun startCustomReadingSelection(custom: CustomAction) {
        menuActionSelected = true
        val expectedWindow = menuTargetSnapshot?.targetWindow ?: service.currentTargetWindowIdentity()
        overlay.startRegionSelection(
            onSelected = { bounds ->
                val region = runCatching { textIo.captureRegionText(bounds, expectedWindow) }.getOrNull()
                if (region == null || region.text.isBlank()) {
                    menuTargetSnapshot = null
                    overlay.showToast(service.getString(R.string.region_no_text))
                    setState(ExecutionState.IDLE)
                    return@startRegionSelection
                }
                val captured = CapturedSource(
                    text = region.text,
                    scene = Scene.READING,
                    input = null,
                    packageName = region.packageName.ifBlank { service.currentPackageName() },
                    explicitSelection = true,
                    targetWindow = region.targetWindow,
                )
                menuTargetSnapshot = null
                execute(PendingRequest(actionId = null, custom = custom), captured)
            },
            onCancelled = {
                menuTargetSnapshot = null
                menuActionSelected = false
                setState(ExecutionState.IDLE)
            },
        )
    }

    private fun startRegionTranslation(target: String?, targetChosen: Boolean = false) {
        menuActionSelected = true
        overlay.startRegionSelection(
            onSelected = { bounds -> completeRegionTranslation(bounds, target, targetChosen, actions.parameters.translateSelectionMode) },
            onCancelled = {
                pendingRegionTarget = false
                pendingInputTranslateTarget = false
                clearTemporaryTranslateTarget()
                menuTargetSnapshot = null
                diagnosticSession?.finish(DiagnosticStatus.CANCELLED, DiagnosticReason.USER_CANCELLED)
                diagnosticSession = null
                setState(ExecutionState.IDLE)
            },
        )
    }

    private fun completeRegionTranslation(
        bounds: android.graphics.Rect,
        target: String?,
        targetChosen: Boolean,
        selectionMode: TranslateSelectionMode,
    ) {
        val expectedWindow = menuTargetSnapshot?.targetWindow ?: service.currentTargetWindowIdentity()
        val words = if (selectionMode == TranslateSelectionMode.WORD) textIo.captureWordCandidates(expectedWindow) else null
        val chosen = words?.words?.mapNotNull { word ->
            val intersection = android.graphics.Rect(word.bounds)
            if (!intersection.intersect(bounds) || intersection.isEmpty) null
            else word to intersection.width().toLong() * intersection.height()
        }?.maxByOrNull { it.second }?.first
        val wordLanguage = chosen?.let { LanguageDetector.detect(it.context.ifBlank { it.word }) }
        val wordAvailable = translationPlan(wordLanguage, target, targetChosen, actions.parameters).wordAvailable
        val captured = if (words != null && chosen != null && wordAvailable) {
            CapturedSource(
                text = "Selected word: ${chosen.word}\nContext: ${chosen.context}",
                scene = Scene.READING,
                input = null,
                packageName = words.packageName.ifBlank { service.currentPackageName() },
                explicitSelection = true,
                regionTranslation = true,
                targetWindow = words.targetWindow,
                translationSelectionMode = TranslateSelectionMode.WORD,
                translationSourceLanguage = wordLanguage,
            )
        } else {
            val region = textIo.captureRegionText(bounds, expectedWindow)
            val regionLanguage = LanguageDetector.detect(region.text)
            val regionMode = translationPlan(regionLanguage, target, targetChosen, actions.parameters).selectionMode(selectionMode)
            if (region.text.isBlank() || (wordAvailable && regionMode == TranslateSelectionMode.WORD)) {
                clearTemporaryTranslateTarget()
                menuTargetSnapshot = null
                diagnosticSession?.finish(DiagnosticStatus.FAILED, DiagnosticReason.NO_ACCESSIBLE_CHAT_TEXT)
                diagnosticSession = null
                val reason = if (selectionMode == TranslateSelectionMode.WORD) R.string.translate_selection_unavailable else R.string.region_no_text
                overlay.showToast(service.getString(reason))
                setState(ExecutionState.IDLE)
                return
            }
            CapturedSource(
                text = region.text,
                scene = Scene.READING,
                input = null,
                packageName = region.packageName.ifBlank { service.currentPackageName() },
                regionTranslation = true,
                partialIntersectionCount = region.partialIntersectionCount,
                targetWindow = region.targetWindow,
                translationSelectionMode = TranslateSelectionMode.PARAGRAPH,
                translationSourceLanguage = regionLanguage,
            )
        }
        captured.targetWindow?.let { lastTranslateSource = it to captured.translationSourceLanguage }
        val request = PendingRequest(actionId = ActionId.TRANSLATE, translateTarget = target, translateTargetChosen = targetChosen, regionTranslation = true)
        clearTemporaryTranslateTarget()
        execute(request, captured)
    }

    // ---------- Reply planning & target safety ----------

    /**
     * Decides whether a new Reply can overwrite the input. When the previous generated reply is still in the
     * input untouched, we generate from the original conversation context (never treating our own draft as a
     * message) and overwrite it; if the user edited the text or switched input/app, the new reply is shown in
     * the result panel instead.
     */
    private fun planReply(styleId: String): PendingRequest {
        val fill = lastFill
        val currentPackage = service.currentPackageName()
        if (fill != null && fill.packageName.isNotBlank() && currentPackage.isNotBlank() && fill.packageName != currentPackage) {
            // Switched to another app: never reuse the old app's context or overwrite its input.
            lastFill = null
            return PendingRequest(actionId = ActionId.GENERATE_REPLY, styleId = styleId)
        }
        if (fill != null) {
            val located = textIo.locateInput(fill.signature)
            val sameWindow = fill.windowSignature.isNotBlank() && textIo.isCurrentWindow(fill.windowSignature)
            val current = located?.let { runCatching { it.text?.toString().orEmpty() }.getOrNull() }
            if (located != null && current == fill.generatedText && sameWindow) {
                return PendingRequest(
                    actionId = ActionId.GENERATE_REPLY,
                    styleId = styleId,
                    previousReply = fill.generatedText,
                    overwriteInputText = fill.generatedText,
                    undoText = fill.originalInputText,
                )
            }
            if (!sameWindow) {
                lastFill = null
            } else if (located != null && current != null && current != fill.originalInputText) {
                // The user edited the text: never overwrite, show the new reply in the result panel.
                return PendingRequest(
                    actionId = ActionId.GENERATE_REPLY,
                    styleId = styleId,
                    previousReply = fill.generatedText,
                    preventOverwrite = true,
                )
            }
            if (sameWindow && located == null) {
                // The editor disappeared within the same window: keep dedup text but re-capture context.
                return PendingRequest(
                    actionId = ActionId.GENERATE_REPLY,
                    styleId = styleId,
                    previousReply = fill.generatedText,
                )
            }
        }


            // A pre-existing draft is part of the target snapshot and is preserved as the
            // write expectation. The chat tree is the source; the user's draft is never read as
            // conversation content. If it changes before write-back, the write guard rejects it.
            return PendingRequest(actionId = ActionId.GENERATE_REPLY, styleId = styleId)
    }

    // ---------- Execution ----------

    private fun execute(request: PendingRequest, overrideCaptured: CapturedSource? = null) {
        if (state == ExecutionState.GENERATING) {
            releaseDirectedInput(request, overrideCaptured)
            return
        }
        // A directed reply snapshot is only read for its signature/text from here on; release
        // the retained node immediately so an early cancellation cannot leak it.
        releaseDirectedInput(request, overrideCaptured)
        cancelActive()
        val token = generationToken
        // Capture runs off the main thread with a cooperative cancellation token derived from the
        // existing generation counter; late captures are discarded before any UI or write decision.
        captureJob = scope.launch {
            val capturedRaw = if (overrideCaptured != null) overrideCaptured else runCatching {
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                    captureSource(request)
                }
            }.getOrNull()
            if (stopped || token != generationToken) return@launch
            captureJob = null
            executeCaptured(request, capturedRaw)
        }
    }

    /** Releases the node retained by a directed reply capture once its snapshot is consumed or discarded. */
    private fun releaseDirectedInput(request: PendingRequest, captured: CapturedSource?) {
        if (request.directedReplyContext == null) return
        textIo.releaseRetainedInput(captured?.input?.input)
    }

    private fun executeCaptured(request: PendingRequest, captured: CapturedSource?) {
        if (state == ExecutionState.GENERATING) return
        val rootAvailable = service.currentTargetWindowIdentity() != null
        val captureStats = captured?.input?.scanStats
        val terminationLabel = captureStats?.termination?.name
        diagnosticSession?.event(
            DiagnosticKind.SCENE_RESULT,
            if (rootAvailable) DiagnosticReason.NONE else DiagnosticReason.WINDOW_UNRESOLVED,
            stage = com.example.hoverlet.diagnostics.DiagnosticStage.APP_WINDOW_RECOGNITION,
            state = if (rootAvailable) com.example.hoverlet.diagnostics.DiagnosticStageState.SUCCESS else com.example.hoverlet.diagnostics.DiagnosticStageState.FAILURE,
            nodeCount = captureStats?.nodes,
            maxDepth = captureStats?.depth,
            textNodeCount = captureStats?.textNodes,
            editableNodeCount = captureStats?.editableNodes,
            termination = terminationLabel,
        )
        val inputFailure = captured?.input?.let { input ->
            when {
                input.input != null -> null
                input.captureReason == com.example.hoverlet.accessibility.CaptureFailureReason.AMBIGUOUS_INPUT -> DiagnosticReason.MULTIPLE_EDITORS
                input.captureReason != null -> diagnosticReasonFor(input.captureReason)
                else -> DiagnosticReason.NO_EDITOR
            }
        }
        diagnosticSession?.event(
            DiagnosticKind.SCENE_RESULT,
            if (captured?.input?.input != null) DiagnosticReason.EDITOR_FOUND else (inputFailure ?: DiagnosticReason.NO_EDITOR),
            stage = com.example.hoverlet.diagnostics.DiagnosticStage.INPUT_RECOGNITION,
            state = if (captured?.input?.input != null) com.example.hoverlet.diagnostics.DiagnosticStageState.SUCCESS else com.example.hoverlet.diagnostics.DiagnosticStageState.FAILURE,
            nodeCount = captureStats?.nodes,
            maxDepth = captureStats?.depth,
            textNodeCount = captureStats?.textNodes,
            editableNodeCount = captureStats?.editableNodes,
            termination = terminationLabel,
        )
        val contentReady = !captured?.text.isNullOrBlank()
        val contentFailure = when {
            contentReady -> DiagnosticReason.NONE
            captureStats?.textNodes == 0 -> DiagnosticReason.NO_TEXT_NODES
            captureStats?.truncated == true -> diagnosticReasonForStats(captureStats)
            captured?.captureReason != null -> diagnosticReasonFor(captured.captureReason)
            else -> DiagnosticReason.INPUT_UNAVAILABLE
        }
        diagnosticSession?.event(
            DiagnosticKind.SCENE_RESULT,
            contentFailure,
            stage = com.example.hoverlet.diagnostics.DiagnosticStage.CONTENT_RECOGNITION,
            state = if (!contentReady) com.example.hoverlet.diagnostics.DiagnosticStageState.FAILURE else com.example.hoverlet.diagnostics.DiagnosticStageState.SUCCESS,
            nodeCount = captureStats?.nodes,
            maxDepth = captureStats?.depth,
            textNodeCount = captureStats?.textNodes,
            editableNodeCount = captureStats?.editableNodes,
            termination = terminationLabel,
        )
        val expectedTarget = menuTargetSnapshot
        menuTargetSnapshot = null
        if (expectedTarget != null && captured != null && !matchesSnapshot(expectedTarget, captured, request.regionTranslation)) {
            diagnosticSession?.event(DiagnosticKind.SCENE_RESULT, DiagnosticReason.TARGET_CHANGED)
            diagnosticSession?.finish(DiagnosticStatus.TARGET_CHANGED, DiagnosticReason.TARGET_CHANGED)
            diagnosticSession = null
            setState(ExecutionState.FAILED)
            overlay.showToast(service.getString(R.string.toast_no_text))
            setState(ExecutionState.IDLE)
            return
        }
        val custom = request.custom
        if (custom?.inputSource == ActionInputSource.AUTO) {
            val input = captured?.input?.input
            val hasUsableDraft = captured?.scene == Scene.INPUT && input != null && captured.text.isNotBlank() &&
                textIo.hasUniqueUsableInput(input, input.text)
            val hasExplicitReadingSelection = captured?.scene == Scene.READING && captured.explicitSelection
            if (!hasUsableDraft && !hasExplicitReadingSelection) {
                startCustomReadingSelection(custom)
                return
            }
        }
        if (request.actionId == ActionId.GENERATE_REPLY) {
            val reason = when {
                captured?.captureReason == com.example.hoverlet.accessibility.CaptureFailureReason.AMBIGUOUS_INPUT -> R.string.toast_reply_target_unknown
                captured?.input?.let { textIo.hasUniqueUsableInput(it.input) } != true -> R.string.toast_no_editor
                captured.text.isBlank() -> R.string.toast_no_readable_content
                else -> null
            }
            if (reason != null) {
                val diagnosticReason = when {
                    captured?.captureReason == com.example.hoverlet.accessibility.CaptureFailureReason.AMBIGUOUS_INPUT -> DiagnosticReason.REPLY_TARGET_UNRESOLVED
                    reason == R.string.toast_no_editor -> DiagnosticReason.NO_EDITOR
                    else -> DiagnosticReason.NO_ACCESSIBLE_CHAT_TEXT
                }
                diagnosticSession?.event(DiagnosticKind.SCENE_RESULT, diagnosticReason)
                diagnosticSession?.finish(DiagnosticStatus.FAILED, diagnosticReason)
                diagnosticSession = null
                setState(ExecutionState.FAILED)
                overlay.showToast(service.getString(reason))
                setState(ExecutionState.IDLE)
                return
            }
        }
        if (captured == null || captured.text.isBlank()) {
            val blocked = captured?.let { preflightFailure(request, it) } ?: R.string.toast_no_editor
            diagnosticSession?.event(DiagnosticKind.SCENE_RESULT, DiagnosticReason.PREFLIGHT_BLOCKED)
            diagnosticSession?.finish(DiagnosticStatus.FAILED, DiagnosticReason.PREFLIGHT_BLOCKED)
            diagnosticSession = null
            setState(ExecutionState.FAILED)
            overlay.showToast(service.getString(blocked))
            setState(ExecutionState.IDLE)
            return
        }
        val preflightReason = preflightFailure(request, captured)
        if (preflightReason != null) {
            diagnosticSession?.event(DiagnosticKind.SCENE_RESULT, DiagnosticReason.PREFLIGHT_BLOCKED)
            diagnosticSession?.finish(DiagnosticStatus.FAILED, DiagnosticReason.PREFLIGHT_BLOCKED)
            diagnosticSession = null
            setState(ExecutionState.FAILED)
            overlay.showToast(service.getString(preflightReason))
            setState(ExecutionState.IDLE)
            return
        }
        diagnosticSession?.event(DiagnosticKind.SCENE_RESULT, if (captured.scene == Scene.INPUT) DiagnosticReason.EDITOR_FOUND else DiagnosticReason.NONE)
        runGeneration(request, captured)
    }

    /** Blocks requests before transport when any required input or provider setting is absent. */
    private fun preflightFailure(request: PendingRequest, captured: CapturedSource): Int? {
        val custom = request.custom
        if (request.actionId == ActionId.TRANSLATE) {
            if (request.regionTranslation) {
                if (captured.text.isBlank()) return R.string.region_no_text
            } else {
                val sourceInput = captured.input?.input ?: return R.string.toast_no_editor
                if (!textIo.hasUniqueUsableInput(sourceInput, sourceInput.text)) return R.string.toast_no_editor
                if (sourceInput.text.isBlank()) return R.string.toast_empty_input
            }
        } else if (custom != null) {
            val candidate = captured.input?.input
            if (custom.inputSource == ActionInputSource.INPUT) {
                val sourceInput = candidate ?: return R.string.toast_no_editor
                if (!textIo.hasUniqueUsableInput(sourceInput, sourceInput.text)) return R.string.toast_no_editor
                if (sourceInput.text.isBlank()) return R.string.toast_empty_input
            } else if (custom.inputSource == ActionInputSource.AUTO && captured.scene == Scene.INPUT) {
                val sourceInput = candidate ?: return R.string.toast_no_editor
                if (!textIo.hasUniqueUsableInput(sourceInput, sourceInput.text)) return R.string.toast_no_editor
                if (sourceInput.text.isBlank()) return R.string.toast_empty_input
            }
            val sourceMatches = when (custom.inputSource) {
                ActionInputSource.INPUT -> candidate != null && candidate.text.isNotBlank()
                ActionInputSource.READING -> captured.scene == Scene.READING && captured.explicitSelection && captured.text.isNotBlank()
                ActionInputSource.AUTO -> when (captured.scene) {
                    Scene.INPUT -> candidate != null && candidate.text.isNotBlank()
                    Scene.READING -> captured.explicitSelection && captured.text.isNotBlank()
                }
            }
            if (!sourceMatches) return R.string.toast_no_readable_content
        } else {
            val sourceInput = captured.input?.input ?: return R.string.toast_no_editor
            if (!textIo.hasUniqueUsableInput(sourceInput, sourceInput.text)) return R.string.toast_no_editor
            if (sourceInput.text.isBlank() && request.actionId != ActionId.GENERATE_REPLY && !captured.explicitSelection) return R.string.toast_empty_input
        }
        val definition = runCatching { ProviderRegistry.definition(settings.providerId) }.getOrNull()
            ?: return R.string.error_config
        val config = resolveProviderConfig()
            ?: return R.string.error_config
        if (config.endpoint.isBlank() || config.model.isBlank() || settings.timeoutSeconds !in 1..600) {
            return R.string.error_config
        }
        val endpointValid = runCatching { ProviderRegistry.validateEndpoint(settings.providerId, config.endpoint) }.isSuccess
        if (!endpointValid) return R.string.error_config
        if (usesChatGptSubscription()) {
            if (!subscriptionClient.isConnected()) return R.string.openai_reason_not_connected
        } else if (ProviderRegistry.requiresCredentials(definition) && apiKeyStore.read(settings.providerId, "default").isNullOrBlank()) {
            return R.string.error_config
        }
        return null
    }

    private fun runGeneration(request: PendingRequest, captured: CapturedSource) {
        val baseParameters = effectiveParameters(request)
        val plan = if (request.actionId == ActionId.TRANSLATE && request.custom == null) {
            val sourceLanguage = if (captured.translationSelectionMode != null) captured.translationSourceLanguage
                else LanguageDetector.detect(captured.text)
            TranslationPlanner.planForSourceLanguage(baseParameters.translateMode, request.translateTarget, baseParameters, sourceLanguage)
        } else null
        if (plan != null) {
            if (captured.translationSelectionMode == TranslateSelectionMode.WORD && !plan.wordAvailable) {
                diagnosticSession?.finish(DiagnosticStatus.FAILED, DiagnosticReason.PREFLIGHT_BLOCKED)
                diagnosticSession = null
                overlay.showToast(service.getString(R.string.translate_word_chinese_unavailable))
                setState(ExecutionState.IDLE)
                return
            }
            if (plan.target is TranslationTarget.AskTarget) {
                pendingAskTranslationRequest = request
                pendingAskTranslationSource = captured
                setState(ExecutionState.SELECTING)
                openingParameterPanel = true
                overlay.showTranslateTargetPicker(
                    targetChosen = false,
                    showAuto = false,
                    savedSelectionMode = actions.parameters.translateSelectionMode,
                    savedTarget = actions.parameters.translateFixedTarget,
                    savedTargetIsFixed = actions.parameters.translateMode == TranslateMode.FIXED,
                    recentTargets = actions.parameters.recentTranslateTargets,
                )
                openingParameterPanel = false
                overlay.showToast(service.getString(R.string.translate_ask_target_prompt))
                return
            }
        }
        val parameters = if (plan == null) baseParameters else baseParameters.copy(
            translateSelectionMode = plan.selectionMode(captured.translationSelectionMode ?: baseParameters.translateSelectionMode),
        )
        val token = ++generationToken
        setState(ExecutionState.GENERATING)
        overlay.setGenerating(true)
        val reply = request.actionId == ActionId.GENERATE_REPLY && request.custom == null
        val contextText = if (reply) {
            captured.text // always use the current structured chat capture, never a stale draft
        } else request.contextOverride ?: captured.text
        val baseTicket: AccessibilityTextIo.WriteTicket? = captured.input?.input?.let { input ->
            val expected = request.overwriteInputText ?: input.text
            textIo.prepareWrite(
                input = input,
                generatedText = "",
                expectedCurrentText = expected,
                undoText = request.undoText ?: expected,
                replyContext = if (reply) captured.input?.replyContext?.text else null,
                expectedWindowSignature = if (reply) captured.input?.windowSignature else null,
                expectedTargetWindow = captured.input?.targetWindow ?: service.currentTargetWindowIdentity(),
            )
        }
        if (request.overwriteInputText != null && baseTicket == null) {
            failNoInput(token)
            return
        }

        val requestSettings = settings
        val requestProviderId = requestSettings.providerId
        val requestBinding = ProviderBindingResolver.resolveWithStore(requestSettings, apiKeyStore, requestProviderId)
        val requestMode = requestBinding.connectionMode
        val requestHandle = providerVerification.beginRequest(
            providerId = requestProviderId,
            configVersion = requestBinding.configVersion,
            connectionMode = requestMode,
            requestKind = ProviderRequestKind.NORMAL_REQUEST,
        )
        activeRequestHandle = requestHandle
        activeJob = scope.launch {
            val startedAt = System.currentTimeMillis()
            val result = executor.execute(
                actionId = request.actionId,
                custom = request.custom,
                parameters = parameters,
                source = contextText,
                settings = requestSettings,
                apiKeyStore = apiKeyStore,
                useChatGptSubscription = usesChatGptSubscription(requestSettings),
                replyStyle = ReplyStyleCatalog.byId(request.styleId),
                translateTarget = request.translateTarget,
                previousReply = request.previousReply,
                replyContext = if (request.actionId == ActionId.GENERATE_REPLY) captured.input?.replyContext else null,
                directedReplyContext = if (request.actionId == ActionId.GENERATE_REPLY) request.directedReplyContext else null,
                translationPlan = plan,
            )
            val elapsed = (System.currentTimeMillis() - startedAt).coerceAtLeast(0)
            val published = providerVerification.completeRequest(
                handle = requestHandle,
                success = result is ActionResult.Text,
                errorKind = when (result) {
                    is ActionResult.Failure -> result.kind
                    is ActionResult.Cancelled -> ApiErrorKind.CANCELLED
                    else -> null
                },
                durationMillis = elapsed,
            )
            if (activeRequestHandle == requestHandle) activeRequestHandle = null
            if (token != generationToken) {
                // The user cancelled this attempt. If publish happened above it is already the
                // explicit CANCELLED state; if a newer attempt took over, leave it untouched.
                return@launch
            }
            activeJob = null
            // The temporary target belongs to this request only; clear it on every terminal
            // path (success, failure and cancellation) so the next flow never reuses it.
            if (request.actionId == ActionId.TRANSLATE) clearTemporaryTranslateTarget()
            when (result) {
                is ActionResult.Text -> {
                    diagnosticSession?.event(
                        DiagnosticKind.AI_RESULT, DiagnosticReason.AI_SUCCEEDED, System.currentTimeMillis() - startedAt,
                        stage = com.example.hoverlet.diagnostics.DiagnosticStage.AI_SERVICE,
                        state = com.example.hoverlet.diagnostics.DiagnosticStageState.SUCCESS,
                    )
                    setState(ExecutionState.COMPLETED)
                    overlay.setGenerating(false)
                    handleTextResult(request, captured, result.text, reply, baseTicket)
                }
                is ActionResult.Cancelled -> {
                    diagnosticSession?.event(DiagnosticKind.AI_RESULT, DiagnosticReason.USER_CANCELLED, System.currentTimeMillis() - startedAt)
                    diagnosticSession?.finish(DiagnosticStatus.CANCELLED, DiagnosticReason.USER_CANCELLED)
                    diagnosticSession = null
                    finishCancelled(token)
                }
                is ActionResult.Failure -> {
                    diagnosticSession?.event(
                        DiagnosticKind.AI_RESULT, DiagnosticReason.AI_FAILED, System.currentTimeMillis() - startedAt,
                        stage = com.example.hoverlet.diagnostics.DiagnosticStage.AI_SERVICE,
                        state = com.example.hoverlet.diagnostics.DiagnosticStageState.FAILURE,
                    )
                    diagnosticSession?.finish(DiagnosticStatus.FAILED, DiagnosticReason.AI_FAILED)
                    diagnosticSession = null
                    setState(ExecutionState.FAILED)
                    overlay.setGenerating(false)
                    overlay.showAuraOutcome("failure")
                    overlay.showToast(errorMessage(result.kind))
                    setState(ExecutionState.IDLE)
                }
            }
        }
    }

    private fun failNoInput(token: Long) {
        if (token != generationToken) return
        setState(ExecutionState.FAILED)
        overlay.setGenerating(false)
        overlay.showAuraOutcome("failure")
        overlay.showToast(service.getString(R.string.toast_no_text))
    }

    private fun finishCustomWithoutWrite() {
        diagnosticSession?.event(DiagnosticKind.WRITE_RESULT, DiagnosticReason.AI_NOT_RUN)
        diagnosticSession?.finish(DiagnosticStatus.SUCCEEDED, DiagnosticReason.NONE)
        diagnosticSession = null
    }

    private fun handleTextResult(
        request: PendingRequest,
        captured: CapturedSource,
        text: String,
        isReply: Boolean,
        baseTicket: AccessibilityTextIo.WriteTicket?,
    ) {
        val title = titleFor(request)
        lastResultTitle = title
        val custom = request.custom
        val customOutput = custom?.safeOutputMode()
        if (custom != null && customOutput == ActionOutputMode.COPY_TO_CLIPBOARD) {
            finishCustomWithoutWrite()
            if (onResultCopy(text)) {
                overlay.dismissResultAndMenu()
                overlay.showToast(service.getString(R.string.result_copied))
                setState(ExecutionState.IDLE)
                return
            }
            setState(ExecutionState.IDLE)
            resultExpectedInputText = null
            overlay.showResultPanel(OverlayController.ResultPanelState(title = title, text = text, allowUse = false))
            return
        }
        if (custom != null && customOutput == ActionOutputMode.SHOW_RESULT) {
            finishCustomWithoutWrite()
            setState(ExecutionState.IDLE)
            resultExpectedInputText = null
            overlay.showResultPanel(OverlayController.ResultPanelState(title = title, text = text, allowUse = false))
            return
        }
        val input = captured.input?.input
        val customReplacementIsSafe = custom == null || (
            customOutput == ActionOutputMode.REPLACE_INPUT &&
                custom.inputSource != ActionInputSource.READING &&
                captured.scene == Scene.INPUT && input != null && baseTicket != null
            )
        if (!request.preventOverwrite && customReplacementIsSafe && input != null) {
            val ticket = if (baseTicket != null) {
                baseTicket.copy(generatedText = text)
            } else {
                textIo.prepareWrite(input, text)
            }
            expectSelfWrite(ticket, ticket.generatedText)
            textEventState = textEventState.beginWrite()
            val write = try { textIo.writeToInput(ticket) } finally { textEventState = textEventState.finishWrite() }
            val invalidatedDuringWrite = textEventState.invalidatedDuringWrite
            if (write !is AccessibilityTextIo.WriteResult.Success) textEventState = textEventState.clearExpectedWrites()
            if (write is AccessibilityTextIo.WriteResult.Success && !invalidatedDuringWrite) {
                diagnosticSession?.event(DiagnosticKind.WRITE_RESULT, DiagnosticReason.NONE)
                diagnosticSession?.finish(DiagnosticStatus.SUCCEEDED, DiagnosticReason.NONE)
                diagnosticSession = null
                lastTicket = ticket
                undoHistory.pushSuccessfulReplacement(
                    textIo.targetKey(ticket.signature, ticket.windowSignature),
                    ticket.originalText,
                    ticket.generatedText,
                )
                textEventState = textEventState.copy(historyPresent = undoHistory.count() > 0)
                overlay.showAuraOutcome("success")
                if (isReply) {
                    if (request.directedReplyContext != null) onTutorialSeen("reply")
                    lastFill = LastFill(
                        signature = ticket.signature,
                        packageName = ticket.packageName,
                        originalInputText = ticket.undoText,
                        originalContext = captured.text,
                        generatedText = text,
                        styleId = request.styleId,
                        windowSignature = captured.input?.windowSignature.orEmpty(),
                    )
                } else {
                    lastFill = null
                }
                diagnosticSession?.event(DiagnosticKind.WRITE_RESULT, DiagnosticReason.NONE)
                diagnosticSession?.finish(DiagnosticStatus.SUCCEEDED, DiagnosticReason.NONE)
                diagnosticSession = null
                setState(ExecutionState.IDLE)
                overlay.setUndoState(undoHistory.count(), canClearCurrentInput())
                overlay.showUndoPill()
                return
            }
            textEventState = textEventState.clearExpectedWrites().copy(historyPresent = false)
            undoHistory.invalidateAll()
            overlay.showAuraOutcome("failure")
            val writeReason = when ((write as? AccessibilityTextIo.WriteResult.Failed)?.reason) {
                "input_unavailable" -> DiagnosticReason.INPUT_UNAVAILABLE
                "write_rejected" -> DiagnosticReason.WRITE_REJECTED
                "refresh_failed" -> DiagnosticReason.REFRESH_FAILED
                else -> DiagnosticReason.WRITE_FAILED
            }
            diagnosticSession?.event(DiagnosticKind.WRITE_RESULT, writeReason)
            diagnosticSession?.finish(DiagnosticStatus.FAILED, writeReason)
            diagnosticSession = null
            setState(ExecutionState.IDLE)
            resultExpectedInputText = null
            overlay.showToast(service.getString(R.string.toast_blocked_overwrite))
            overlay.showResultPanel(OverlayController.ResultPanelState(title = title, text = text, allowUse = false))
            return
        }
        setState(ExecutionState.IDLE)
        resultExpectedInputText = null
        diagnosticSession?.event(DiagnosticKind.WRITE_RESULT, DiagnosticReason.AI_NOT_RUN)
        diagnosticSession?.finish(DiagnosticStatus.SUCCEEDED, DiagnosticReason.NONE)
        diagnosticSession = null
        overlay.showAuraOutcome("success")
        overlay.showResultPanel(
            OverlayController.ResultPanelState(
                title = title,
                text = text,
                allowUse = false,
                statusMessage = if (request.regionTranslation && captured.partialIntersectionCount > 0) service.getString(R.string.region_partial_notice) else null,
            ),
        )
    }

    private fun finishCancelled(token: Long) {
        if (token != generationToken) return
        diagnosticSession?.finish(DiagnosticStatus.CANCELLED, DiagnosticReason.USER_CANCELLED)
        diagnosticSession = null
        setState(ExecutionState.CANCELLED)
        overlay.setGenerating(false)
        overlay.showAuraOutcome("cancelled")
        setState(ExecutionState.IDLE)
    }

    fun onStopRequested() {
        cancelActive()
        menuCaptureToken++
        diagnosticRefreshJob?.cancel()
        diagnosticRefreshJob = null
        pendingClipboardRequest = null
        clearTemporaryTranslateTarget()
        temporaryReplyStyleId = null
        pendingRegionTarget = false
        pendingInputTranslateTarget = false
        cancelReplyDragCapture()
        menuTargetSnapshot = null
        lastTicket = null
        lastFill = null
        undoHistory.invalidateAll()
        textEventState = com.example.hoverlet.accessibility.ActionHistoryEventPolicy.TextEventState()
        diagnosticSession?.finish(DiagnosticStatus.CANCELLED, DiagnosticReason.USER_CANCELLED)
        diagnosticSession = null
        setState(ExecutionState.CANCELLED)
        overlay.hide()
        setState(ExecutionState.IDLE)
        scope.launch { settingsRepository.update { it.serviceEnabled = false } }
    }

    fun cancelActive() {
        generationToken++
        activeRequestHandle?.let { handle ->
            providerVerification.completeRequestCancelled(handle)
        }
        activeRequestHandle = null
        captureJob?.cancel()
        captureJob = null
        activeJob?.cancel()
        activeJob = null
    }

    fun cancelGenerationFromOverlay() {
        if (state != ExecutionState.GENERATING) return
        cancelActive()
        diagnosticSession?.finish(DiagnosticStatus.CANCELLED, DiagnosticReason.USER_CANCELLED)
        diagnosticSession = null
        setState(ExecutionState.IDLE)
        overlay.setGenerating(false)
        overlay.showAuraOutcome("cancelled")
    }

    fun onPanelHidden() {
        diagnosticRefreshJob?.cancel()
        diagnosticRefreshJob = null
        if (state != ExecutionState.GENERATING) {
            captureJob?.cancel()
            captureJob = null
            menuCaptureToken++
        }
        lastResultTitle = null
        resultExpectedInputText = null
        lastTicket = null
        pendingClipboardRequest = null
        // A hidden panel is a terminal state for any transient picker or selection too,
        // so a later menu cannot inherit a stale target/selection pair.
        if (state != ExecutionState.GENERATING) clearTemporaryTranslateTarget()
        temporaryReplyStyleId = null
        if (!menuActionSelected && diagnosticSession != null) {
            diagnosticSession?.finish(DiagnosticStatus.MENU_ONLY, DiagnosticReason.USER_CANCELLED)
            diagnosticSession = null
            menuTargetSnapshot = null
        }
    }

    // ---------- Undo & result panel actions ----------

    fun onUndoRequested() {
        val entry = undoHistory.peek() ?: return
        val candidate = runCatching { textIo.captureRawInputText().input }.getOrNull()
        val key = candidate?.let { textIo.targetKey(it.signature) }
        if (candidate == null || key == null || !undoHistory.canUndo(key, candidate.text) || entry.originalText == null) {
            undoHistory.invalidateAll()
            textEventState = textEventState.clearExpectedWrites().copy(historyPresent = false)
            lastFill = null
            overlay.setUndoState(0, canClearCurrentInput())
            overlay.showToast(service.getString(R.string.toast_undo_unavailable))
            return
        }
        val ticket = textIo.prepareWrite(
            input = candidate,
            generatedText = entry.generatedText,
            expectedCurrentText = entry.generatedText,
            undoText = entry.originalText,
        )
        expectSelfWrite(ticket, ticket.undoText)
        textEventState = textEventState.beginWrite()
        val undoResult = try { textIo.undo(ticket) } finally { textEventState = textEventState.finishWrite() }
        val invalidatedDuringWrite = textEventState.invalidatedDuringWrite
        if (undoResult !is AccessibilityTextIo.UndoResult.Success) textEventState = textEventState.clearExpectedWrites()
        if (undoResult is AccessibilityTextIo.UndoResult.Success && !invalidatedDuringWrite) {
            val restored = runCatching { textIo.captureRawInputText().input?.text }.getOrNull()
            if (undoHistory.popIfRestored(key, restored) == null) {
                undoHistory.invalidateAll()
                textEventState = textEventState.clearExpectedWrites().copy(historyPresent = false)
                overlay.showToast(service.getString(R.string.toast_undo_unavailable))
            } else {
                textEventState = textEventState.copy(historyPresent = undoHistory.count() > 0)
                if (lastFill?.generatedText == entry.generatedText) lastFill = null
                overlay.showToast(service.getString(R.string.undo_done))
            }
        } else {
            textEventState = textEventState.clearExpectedWrites().copy(historyPresent = false)
            undoHistory.invalidateAll()
            lastFill = null
            overlay.showToast(service.getString(R.string.toast_undo_unavailable))
        }
        overlay.setUndoState(undoHistory.count(), canClearCurrentInput())
    }

    fun onClearRequested() {
        val candidate = runCatching { textIo.captureRawInputText().input }.getOrNull()
        if (candidate == null || candidate.text.isEmpty() || !textIo.hasUniqueUsableInput(candidate, candidate.text)) {
            overlay.setUndoState(undoHistory.count(), false)
            return
        }
        val ticket = textIo.prepareWrite(
            input = candidate,
            generatedText = "",
            expectedCurrentText = candidate.text,
            undoText = candidate.text,
        )
        expectSelfWrite(ticket, "")
        textEventState = textEventState.beginWrite()
        val clearResult = try { textIo.writeToInput(ticket) } finally { textEventState = textEventState.finishWrite() }
        val invalidatedDuringWrite = textEventState.invalidatedDuringWrite
        if (clearResult !is AccessibilityTextIo.WriteResult.Success) textEventState = textEventState.clearExpectedWrites()
        if (clearResult is AccessibilityTextIo.WriteResult.Success && !invalidatedDuringWrite) {
            undoHistory.pushSuccessfulReplacement(textIo.targetKey(ticket.signature, ticket.windowSignature), ticket.originalText, "")
            textEventState = textEventState.copy(historyPresent = undoHistory.count() > 0)
            lastTicket = null
            lastFill = null
            overlay.setUndoState(undoHistory.count(), false)
            overlay.showToast(service.getString(R.string.clear_done))
        } else {
            textEventState = textEventState.clearExpectedWrites().copy(historyPresent = false)
            undoHistory.invalidateAll()
            overlay.setUndoState(0, canClearCurrentInput())
            overlay.showToast(service.getString(R.string.toast_undo_unavailable))
        }
    }

    private fun canClearCurrentInput(): Boolean {
        val candidate = runCatching { textIo.captureRawInputText().input }.getOrNull() ?: return false
        return candidate.text.isNotEmpty() && textIo.hasUniqueUsableInput(candidate, candidate.text)
    }

    fun onForegroundPackageChanged(packageName: String) {
        if (packageName.isBlank() || packageName == "com.example.hoverlet") return
        val top = undoHistory.peek() ?: return
        if (!top.targetKey.startsWith("$packageName|")) invalidateUndoHistory()
    }

    fun onAccessibilityTargetFocused(node: android.view.accessibility.AccessibilityNodeInfo?) {
        node ?: return
        val top = undoHistory.peek() ?: return
        if (runCatching { service.capture().isUsableEditor(node) }.getOrDefault(false)) {
            val signature = runCatching { textIo.nodeSignature(node) }.getOrNull() ?: return
            if (textIo.targetKey(signature) != top.targetKey) invalidateUndoHistory()
        }
    }

    private fun invalidateUndoHistory() {
        textEventState = textEventState.clearExpectedWrites().copy(historyPresent = false)
        undoHistory.invalidateAll()
        textEventState = textEventState.copy(historyPresent = false)
        lastFill = null
        overlay.setUndoState(0, canClearCurrentInput())
    }

    fun onAccessibilityTextChanged(node: android.view.accessibility.AccessibilityNodeInfo?) {
        node ?: return
        if (runCatching { !service.capture().isUsableEditor(node) }.getOrDefault(true)) return
        val signature = runCatching { textIo.nodeSignature(node) }.getOrNull() ?: return
        val key = textIo.targetKey(signature)
        val text = runCatching { if (node.isShowingHintText) "" else node.text?.toString().orEmpty() }.getOrNull() ?: return
        val result = textEventState.onEvent(key, text)
        textEventState = result.state
        if (result.invalidated) {
            undoHistory.invalidateAll()
            lastFill = null
            overlay.setUndoState(0, canClearCurrentInput())
        }
    }

    private fun expectSelfWrite(ticket: AccessibilityTextIo.WriteTicket, newText: String) {
        textEventState = textEventState.onExpectedWrite(textIo.targetKey(ticket.signature, ticket.windowSignature), newText)
    }

    fun onAccessibilityClick(event: android.view.accessibility.AccessibilityEvent) {
        val packageName = event.packageName?.toString()
        val source = event.source
        val invalidates = com.example.hoverlet.accessibility.ActionHistoryEventPolicy.shouldInvalidateOnClick(
            packageName = packageName,
            targetPackage = undoHistory.peek()?.targetKey?.substringBefore('|'),
            className = source?.className?.toString(),
            viewId = runCatching { source?.viewIdResourceName }.getOrNull(),
            contentDescription = source?.contentDescription?.toString(),
            text = null,
        )
        if (invalidates) invalidateUndoHistory()
    }

    fun onUnclassifiedKeyEvent() {
        if (com.example.hoverlet.accessibility.ActionHistoryEventPolicy.shouldInvalidateOnUnclassifiedKeyEvent(overlay.isRegionSelectionActive())) {
            invalidateUndoHistory()
        }
    }

    fun onClipboardConfirmRequested() {
        if (stopped) return
        val request = pendingClipboardRequest ?: return
        pendingClipboardRequest = null
        // Only the confirmed request is allowed to read the clipboard, and only for this run.
        val clipboard = readClipboardOnce(service)
        if (clipboard.isNullOrBlank()) {
            diagnosticSession?.finish(DiagnosticStatus.FAILED, DiagnosticReason.NO_EDITOR)
            diagnosticSession = null
            overlay.showToast(service.getString(R.string.toast_no_text))
            return
        }
        val captured = CapturedSource(clipboard, Scene.READING, null, service.currentPackageName())
        val safeRequest = request.copy(overwriteInputText = null, undoText = null)
        val preflightReason = preflightFailure(safeRequest, captured)
        if (preflightReason != null) {
            diagnosticSession?.event(DiagnosticKind.SCENE_RESULT, DiagnosticReason.PREFLIGHT_BLOCKED)
            diagnosticSession?.finish(DiagnosticStatus.FAILED, DiagnosticReason.PREFLIGHT_BLOCKED)
            diagnosticSession = null
            overlay.showToast(service.getString(preflightReason))
            return
        }
        // Clipboard is read-only context: never overwrite an input field, even if the
        // pending request carried an overwrite intent.
        runGeneration(safeRequest, captured)
    }

    fun onClipboardDenyRequested() {
        if (stopped) return
        pendingClipboardRequest = null
        diagnosticSession?.finish(DiagnosticStatus.CANCELLED, DiagnosticReason.USER_CANCELLED)
        diagnosticSession = null
        overlay.hideResultPanel()
        overlay.showToast(service.getString(R.string.toast_no_text))
    }

    fun onResultCopy(text: String): Boolean {
        val copied = runCatching {
            val clipboard = service.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return@runCatching false
            clipboard.setPrimaryClip(ClipData.newPlainText(service.getString(R.string.app_name), text))
            true
        }.getOrDefault(false)
        overlay.showToast(service.getString(if (copied) R.string.result_copied else R.string.result_copy_failed))
        return copied
    }

    fun onResultUse(text: String) {
        val captured = runCatching { textIo.captureSceneText() }.getOrNull()
        if (captured == null || captured.scene != Scene.INPUT || captured.input == null) {
            overlay.showToast(service.getString(R.string.toast_no_input))
            return
        }
        // Re-read the field immediately before writing and pass its current contents as the
        // expectation. SafeWriteGuard then rejects the write if the text changed between
        // capture and apply, instead of clobbering a newer value the user typed.
        val capturedInput = captured.input
        val currentInput = textIo.locateInput(capturedInput.signature)
        if (currentInput == null) {
            overlay.showToast(service.getString(R.string.toast_no_input))
            return
        }
        // Read the node again immediately before preparing the ticket. The guard performs a
        // second validation during the write, so any edit between these two calls is rejected.
        val currentText = runCatching { currentInput.text?.toString().orEmpty() }.getOrNull()
        if (currentText == null) {
            overlay.showToast(service.getString(R.string.toast_no_input))
            return
        }
        val currentCandidate = com.example.hoverlet.accessibility.AccessibilityCapture.InputCandidate(
            node = currentInput,
            signature = textIo.nodeSignature(currentInput),
            text = currentText,
        )
        val ticket = textIo.prepareWrite(
            input = currentCandidate,
            generatedText = text,
            expectedCurrentText = resultExpectedInputText ?: currentText,
            undoText = resultExpectedInputText ?: currentText,
        )
        expectSelfWrite(ticket, ticket.generatedText)
        textEventState = textEventState.beginWrite()
        val write = try { textIo.writeToInput(ticket) } finally { textEventState = textEventState.finishWrite() }
        val invalidatedDuringWrite = textEventState.invalidatedDuringWrite
        if (write !is AccessibilityTextIo.WriteResult.Success) textEventState = textEventState.clearExpectedWrites()
        if (write is AccessibilityTextIo.WriteResult.Success && !invalidatedDuringWrite) {
            lastTicket = ticket
            undoHistory.pushSuccessfulReplacement(
                textIo.targetKey(ticket.signature, ticket.windowSignature),
                ticket.originalText,
                ticket.generatedText,
            )
            textEventState = textEventState.copy(historyPresent = undoHistory.count() > 0)
            lastFill = null
            overlay.hideResultPanel()
            overlay.showUndoPill()
        } else {
            textEventState = textEventState.clearExpectedWrites().copy(historyPresent = false)
            undoHistory.invalidateAll()
            overlay.setUndoState(0, canClearCurrentInput())
            // Write rejected (field changed, node replaced, or invalidated): keep the result
            // visible and selectable, but hide the primary Use action so the stale text is
            // never silently applied. Copy and the remaining actions still work.
            overlay.showResultPanel(
                OverlayController.ResultPanelState(
                    title = lastResultTitle ?: titleFor(PendingRequest(actionId = ActionId.POLISH)),
                    text = text,
                    allowUse = false,
                ),
            )
            overlay.showToast(service.getString(R.string.toast_blocked_overwrite))
        }
    }

    // ---------- Helpers ----------

    private fun appVersionForPackage(packageName: String): String = runCatching {
        service.packageManager.getPackageInfo(packageName, 0).versionName.orEmpty().take(40).takeIf { it.matches(Regex("[A-Za-z0-9._+-]+")) }
    }.getOrNull() ?: "unknown"

    private fun targetAppMetadata(packageName: String): Triple<String?, String?, InstallChannel> {
        val name = runCatching {
            val appInfo = service.packageManager.getApplicationInfo(packageName, 0)
            appInfo.loadLabel(service.packageManager).toString()
        }.getOrNull()?.takeIf {
            it in setOf("ChatGPT", "WeChat", "QQ", "Telegram", "OpenAI", "DeepSeek", "OpenRouter", "Hoverlet", "Android system")
        }
        val version = runCatching { service.packageManager.getPackageInfo(packageName, 0).versionName }.getOrNull()
        val installer = runCatching {
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                service.packageManager.getInstallSourceInfo(packageName).installingPackageName
            } else {
                @Suppress("DEPRECATION")
                service.packageManager.getInstallerPackageName(packageName)
            }
        }.getOrNull()
        val channel = when (installer) {
            "com.android.vending" -> InstallChannel.GOOGLE_PLAY
            null, "" -> InstallChannel.UNKNOWN
            else -> InstallChannel.OTHER_STORE
        }
        return Triple(name, version, channel)
    }

    private fun matchesSnapshot(snapshot: TargetSnapshot, captured: CapturedSource, regionTranslation: Boolean = false): Boolean {
        val currentSignature = captured.input?.input?.signature
        val targetPackage = currentSignature?.packageName ?: captured.packageName
        if (snapshot.packageName.isBlank() || targetPackage.isBlank() || snapshot.packageName != targetPackage) return false
        val currentWindow = service.currentTargetWindowIdentity()
        val expectedWindow = snapshot.targetWindow
        val capturedWindow = captured.targetWindow ?: captured.input?.targetWindow
        if (regionTranslation) {
            // captureRegionText already validated the region against the live window; the menu
            // snapshot may be missing or stale, so only compare the identities that are available.
            if (capturedWindow == null) return expectedWindow == null
            if (currentWindow != null && !capturedWindow.sameWindow(currentWindow)) return false
            if (expectedWindow != null && !capturedWindow.sameWindow(expectedWindow)) return false
            return true
        }
        val current = currentWindow ?: return false
        if (expectedWindow == null || capturedWindow == null) return false
        if (!expectedWindow.sameWindow(current) || !expectedWindow.sameWindow(capturedWindow) || !capturedWindow.sameWindow(current)) return false
        if (snapshot.rootSignature != rootSignatureFor(current)) return false
        return snapshot.inputSignature == currentSignature
    }

    private fun diagnosticReasonFor(reason: com.example.hoverlet.accessibility.CaptureFailureReason): DiagnosticReason = when (reason) {
        com.example.hoverlet.accessibility.CaptureFailureReason.WINDOW_UNRESOLVED,
        com.example.hoverlet.accessibility.CaptureFailureReason.AMBIGUOUS_WINDOW -> DiagnosticReason.WINDOW_UNRESOLVED
        com.example.hoverlet.accessibility.CaptureFailureReason.ROOT_UNAVAILABLE -> DiagnosticReason.ROOT_UNAVAILABLE
        com.example.hoverlet.accessibility.CaptureFailureReason.DEPTH_LIMIT -> DiagnosticReason.DEPTH_LIMIT
        com.example.hoverlet.accessibility.CaptureFailureReason.NODE_LIMIT -> DiagnosticReason.NODE_LIMIT
        com.example.hoverlet.accessibility.CaptureFailureReason.TIME_BUDGET -> DiagnosticReason.TIME_BUDGET
        com.example.hoverlet.accessibility.CaptureFailureReason.WINDOW_CHANGED -> DiagnosticReason.WINDOW_CHANGED
        com.example.hoverlet.accessibility.CaptureFailureReason.CANCELLED -> DiagnosticReason.USER_CANCELLED
        com.example.hoverlet.accessibility.CaptureFailureReason.AMBIGUOUS_INPUT -> DiagnosticReason.MULTIPLE_EDITORS
        com.example.hoverlet.accessibility.CaptureFailureReason.NO_INPUT -> DiagnosticReason.NO_EDITOR
        com.example.hoverlet.accessibility.CaptureFailureReason.NO_CHAT_CONTEXT -> DiagnosticReason.NO_ACCESSIBLE_CHAT_TEXT
    }

    private fun diagnosticReasonForStats(stats: com.example.hoverlet.accessibility.ScanStats): DiagnosticReason = when (stats.termination) {
        com.example.hoverlet.accessibility.ScanTermination.DEPTH_LIMIT -> DiagnosticReason.DEPTH_LIMIT
        com.example.hoverlet.accessibility.ScanTermination.NODE_LIMIT -> DiagnosticReason.NODE_LIMIT
        com.example.hoverlet.accessibility.ScanTermination.HARD_BUDGET,
        com.example.hoverlet.accessibility.ScanTermination.SOFT_BUDGET -> DiagnosticReason.TIME_BUDGET
        com.example.hoverlet.accessibility.ScanTermination.WINDOW_CHANGED -> DiagnosticReason.WINDOW_CHANGED
        com.example.hoverlet.accessibility.ScanTermination.CANCELLED -> DiagnosticReason.USER_CANCELLED
        com.example.hoverlet.accessibility.ScanTermination.ROOT_UNAVAILABLE -> DiagnosticReason.ROOT_UNAVAILABLE
        com.example.hoverlet.accessibility.ScanTermination.COMPLETED -> DiagnosticReason.NONE
    }

    private fun rootSignatureFor(identity: com.example.hoverlet.accessibility.TargetWindowIdentity): String =
        "${identity.packageName}|${identity.windowType}|${identity.windowId}|${identity.rootClassName}"

    /** Short-lived cache helper used by diagnostics/menu paths; only immutable summaries are stored. */
    @Suppress("unused")
    private fun cachedScanSummary(
        key: String,
        window: com.example.hoverlet.accessibility.TargetWindowIdentity,
        compute: () -> Any,
    ): Any = scanCache.getOrCompute(
        key = key,
        windowRevision = scanCache.currentRevision(),
        windowSignature = "${window.packageName}|${window.windowType}|${window.windowId}",
        nowMs = android.os.SystemClock.elapsedRealtime(),
        compute = compute,
    )

    private fun captureSource(request: PendingRequest): CapturedSource? {
        val customSource = request.custom?.inputSource
        val captured = if (request.actionId == ActionId.GENERATE_REPLY) {
            runCatching { textIo.captureReplyText() }.getOrNull()
        } else if (request.actionId == ActionId.TRANSLATE) {
            runCatching { textIo.captureInputText() }.getOrNull()
        } else when (customSource) {
            ActionInputSource.INPUT, ActionInputSource.AUTO -> runCatching { textIo.captureInputText() }.getOrNull()
            ActionInputSource.READING -> null // Reading actions always enter explicit rectangle selection first.
            null -> runCatching { textIo.captureSceneText() }.getOrNull()
        }
        if (captured != null) {
            return CapturedSource(
                captured.text,
                captured.scene,
                captured,
                captured.input?.signature?.packageName ?: service.currentPackageName(),
                explicitSelection = captured.explicitSelection,
                captureReason = captured.captureReason,
            )
        }
        // Never feed the clipboard implicitly: it may hold passwords, card numbers, or other
        // sensitive data, and tapping an action is not consent to send it to the model. The
        // clipboard is used only when the user explicitly confirms the pending request.
        return null
    }

    private fun effectiveParameters(request: PendingRequest): ActionParameters {
        val base = actions.parameters
        val withTemporaryPolish = request.polishLevelOverride?.let { base.copy(polishLevel = it) } ?: base
        return withTemporaryPolish.copy(
            translateMode = translateModeForTargetSelection(
                withTemporaryPolish.translateMode,
                targetChosen = request.actionId == ActionId.TRANSLATE && request.translateTargetChosen,
            ),
        )
    }

    private fun titleFor(request: PendingRequest?): String = when {
        request == null -> service.getString(R.string.app_name)
        request.custom != null -> request.custom.name
        request.actionId != null -> builtinLabel(request.actionId)
        else -> service.getString(R.string.app_name)
    }

    private fun providerErrorString(kind: ApiErrorKind?): Int = when (kind) {
        ApiErrorKind.AUTHENTICATION -> R.string.provider_verify_error_auth
        ApiErrorKind.MODEL_UNAVAILABLE -> R.string.provider_verify_error_model
        ApiErrorKind.RATE_LIMIT -> R.string.provider_verify_error_rate
        ApiErrorKind.NETWORK -> R.string.provider_verify_error_network
        ApiErrorKind.TIMEOUT -> R.string.provider_verify_error_timeout
        ApiErrorKind.SERVICE_UNAVAILABLE -> R.string.provider_verify_error_server
        ApiErrorKind.CANCELLED -> R.string.provider_verify_error_cancelled
        ApiErrorKind.CONFIGURATION -> R.string.provider_verify_error_config
        ApiErrorKind.QUOTA -> R.string.provider_verify_error_quota
        ApiErrorKind.CONTENT_FILTER -> R.string.provider_verify_error_content
        ApiErrorKind.TRUNCATED -> R.string.provider_verify_error_truncated
        ApiErrorKind.PROVIDER_ERROR -> R.string.provider_verify_error_provider
        ApiErrorKind.INVALID_RESPONSE, null -> R.string.provider_verify_error_unknown
    }

    private fun builtinMenuLabel(id: ActionId): String = when (id) {
        ActionId.POLISH -> polishMenuLabel(actions.parameters.polishLevel)
        ActionId.GENERATE_REPLY -> replyRowLabel()
        ActionId.TRANSLATE -> translateMenuLabel(
            if (translateWordAvailable()) actions.parameters.translateSelectionMode else TranslateSelectionMode.PARAGRAPH,
        )
    }

    private fun polishMenuLabel(level: PolishLevel): String {
        val label = service.getString(when (level) {
            PolishLevel.LIGHT -> R.string.level_light
            PolishLevel.BALANCED -> R.string.level_balanced
            PolishLevel.STRONG -> R.string.level_strong
        })
        return service.getString(R.string.reply_action_with_style, builtinLabel(ActionId.POLISH), label)
    }

    private fun translateMenuLabel(mode: TranslateSelectionMode): String {
        val label = service.getString(if (mode == TranslateSelectionMode.WORD) R.string.translate_word else R.string.translate_paragraph)
        return service.getString(R.string.reply_action_with_style, builtinLabel(ActionId.TRANSLATE), label)
    }

    private fun builtinLabel(id: ActionId): String = service.getString(
        when (id) {
            ActionId.POLISH -> R.string.action_polish
            ActionId.GENERATE_REPLY -> R.string.action_generate_reply
            ActionId.TRANSLATE -> R.string.action_translate
        },
    )

    private fun builtinIcon(id: ActionId): Int = when (id) {
        ActionId.POLISH -> R.drawable.ic_action_polish
        ActionId.GENERATE_REPLY -> R.drawable.ic_action_reply
        ActionId.TRANSLATE -> R.drawable.ic_action_translate
    }

    private fun customIcon(key: String): Int = when (key) {
        "polish" -> R.drawable.ic_action_polish
        "grammar" -> R.drawable.ic_action_grammar
        "translate" -> R.drawable.ic_action_translate
        else -> R.drawable.ic_action_reply
    }

    private fun errorMessage(kind: ApiErrorKind): String = service.getString(
        when (kind) {
            ApiErrorKind.AUTHENTICATION -> R.string.error_auth
            ApiErrorKind.QUOTA -> R.string.error_quota
            ApiErrorKind.RATE_LIMIT -> R.string.error_rate
            ApiErrorKind.MODEL_UNAVAILABLE -> R.string.error_model
            ApiErrorKind.NETWORK, ApiErrorKind.TIMEOUT -> R.string.error_network
            ApiErrorKind.SERVICE_UNAVAILABLE -> R.string.error_server
            ApiErrorKind.CONFIGURATION -> R.string.error_config
            ApiErrorKind.CONTENT_FILTER -> R.string.error_content
            ApiErrorKind.TRUNCATED -> R.string.error_truncated
            ApiErrorKind.PROVIDER_ERROR -> R.string.error_provider
            else -> R.string.error_generic
        },
    )
}
