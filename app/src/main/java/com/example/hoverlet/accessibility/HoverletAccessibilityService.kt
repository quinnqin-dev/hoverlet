package com.example.hoverlet.accessibility

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.example.hoverlet.actions.ActionsRepository
import com.example.hoverlet.overlay.ActionRuntime
import com.example.hoverlet.overlay.OverlayController
import com.example.hoverlet.settings.SettingsRepository
import com.example.hoverlet.ui.theme.resolveDarkTheme
import android.content.res.Configuration
import java.lang.ref.WeakReference
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Owns the cross-app accessibility connection. Product logic will query this
 * service through a weak reference and always revalidate nodes before writes.
 */
class HoverletAccessibilityService : AccessibilityService() {
    private var overlay: OverlayController? = null
    private var runtime: ActionRuntime? = null
    private lateinit var settingsRepository: SettingsRepository
    private var serviceScope: CoroutineScope? = null
    private var lastSavedOverlayPosition: Pair<Int, Int>? = null
    private var latestSettings: com.example.hoverlet.settings.AppSettings? = null

    override fun onServiceConnected() {
        // Accessibility services can reconnect without the process dying. Tear down the previous
        // runtime first so its collector and overlay do not survive alongside the new instance.
        runtime?.stop()
        runtime = null
        overlay?.release()
        overlay = null
        serviceScope?.cancel()
        serviceScope = null
        latestSettings = null
        instance = WeakReference(this)
        settingsRepository = SettingsRepository(applicationContext)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        serviceScope = scope
        val runtime = ActionRuntime(this, scope, settingsRepository, ActionsRepository(applicationContext))
        this.runtime = runtime
        val controller = OverlayController(
            service = this,
            onPositionSaved = { x, y ->
                val position = x to y
                if (lastSavedOverlayPosition != position) {
                    lastSavedOverlayPosition = position
                    scope.launch { settingsRepository.saveOverlayPosition(x, y) }
                }
            },
            onMenuOpen = { runtime.refreshMenuForScene() },
            onMenuAction = { id, longPress ->
                if (id == INFO_MENU_ACTION) runtime.showDiagnostics()
                else runtime.onMenuAction(id, longPress)
            },
            onReplyStyleSelected = { styleId -> runtime.onReplyStyleSelected(styleId) },
            onReplyStyleLongPress = { styleId -> runtime.onReplyStyleLongPress(styleId) },
            onReplyDragStart = { runtime.onReplyDragStart() },
            onReplyDragEnd = { targetId -> runtime.onReplyDragEnd(targetId) },
            onReplyDragCancel = { runtime.onReplyDragCancel() },
            onPolishLevelSelected = { level -> runtime.onPolishLevelSelected(level) },
            onTranslateTargetSelected = { target -> runtime.onTranslateTargetSelected(target) },
            onTranslateDefaultTargetSelected = { target -> runtime.onTranslateDefaultTargetSelected(target) },
            recentTranslateTargets = { runtime.currentRecentTranslateTargets() },
            onTranslateManualTarget = { target -> runtime.onTranslateTargetSelected(target) },
            onTranslateModeSelected = { mode -> runtime.onTranslateModeSelected(mode) },
            onTranslateDragStart = { mode -> runtime.onTranslateDragStart(mode) },
            onTranslateDragCancel = { runtime.onTranslateDragCancel() },
            onTranslateDragSelected = { targetId -> runtime.onTranslateDragSelected(targetId) },
            onTranslateDragTargetChanged = { targetId -> runtime.onTranslateDragTargetChanged(targetId) },
            translateWordAvailable = { runtime.translateWordAvailable() },
            onStopRequested = { runtime.onStopRequested() },
            onGenerationCancel = { runtime.cancelGenerationFromOverlay() },
            onUndoRequested = { runtime.onUndoRequested() },
            onClearRequested = { runtime.onClearRequested() },
            onResultCopy = { text -> runtime.onResultCopy(text) },
            onResultUse = { text -> runtime.onResultUse(text) },
            onClipboardConfirm = { runtime.onClipboardConfirmRequested() },
            onClipboardDeny = { runtime.onClipboardDenyRequested() },
            onPanelHidden = { runtime.onPanelHidden() },
            onPanelRestored = { runtime.onDiagnosticsPanelRestored() },
            onPanelDismissed = { runtime.onPanelDismissed() },
            onPanelReturnToMenu = { runtime.onPanelReturnToMenu() },
            onMenuClosed = { runtime.onMenuClosed() },
            onTutorialSeen = { kind -> runtime.onTutorialSeen(kind) },
        )
        overlay = controller
        runtime.overlay = controller
        runtime.start()
        scope.launch {
            settingsRepository.settings.collectLatest { settings ->
                latestSettings = settings
                lastSavedOverlayPosition = if (settings.overlayX != null && settings.overlayY != null) {
                    settings.overlayX to settings.overlayY
                } else {
                    null
                }
                overlay?.applySettings(settings, resolveDarkTheme(settings.theme, systemDark = isSystemDark()))
                if (settings.serviceEnabled) overlay?.show() else overlay?.hide()
            }
        }
        serviceInfo = serviceInfo.apply {
            flags = flags or android.accessibilityservice.AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS or
                android.accessibilityservice.AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS or
                android.accessibilityservice.AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (latestSettings?.serviceEnabled != true) return
        event ?: return
        val packageName = event.packageName?.toString().orEmpty()
        if (isTargetPackage(packageName)) {
            lastPackageName = packageName
            runtime?.onForegroundPackageChanged(packageName)
        }
        when (event.eventType) {
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED, AccessibilityEvent.TYPE_WINDOWS_CHANGED -> {
                // A different foreground package or window topology change invalidates the recent
                // target immediately; transient focus-only events do not.
                if (isTargetPackage(packageName)) recordRecentTarget(packageName) else recentTargetWindow = null
            }
        }
        when (event.eventType) {
            AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED -> runtime?.onAccessibilityTextChanged(event.source)
            AccessibilityEvent.TYPE_VIEW_FOCUSED -> runtime?.onAccessibilityTargetFocused(event.source)
            AccessibilityEvent.TYPE_VIEW_CLICKED -> runtime?.onAccessibilityClick(event)
        }
        val diagnosticRelevant = when (event.eventType) {
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED,
            AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED,
            AccessibilityEvent.TYPE_VIEW_FOCUSED,
            AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED,
            AccessibilityEvent.TYPE_VIEW_SCROLLED -> true
            else -> android.os.Build.VERSION.SDK_INT >= 24 && event.eventType == AccessibilityEvent.TYPE_WINDOWS_CHANGED
        }
        if (diagnosticRelevant) {
            runtime?.onAccessibilityContentChanged()
            runtime?.onDiagnosticsAccessibilityEvent(packageName)
            overlay?.onAmbientWindowChange()
        }
    }

    override fun onKeyEvent(event: KeyEvent): Boolean {
        if (latestSettings?.serviceEnabled != true) return false
        val controller = overlay ?: return false
        if (event.keyCode == KeyEvent.KEYCODE_BACK && controller.isRegionSelectionActive()) {
            if (event.action == KeyEvent.ACTION_UP) controller.cancelRegionSelection(notify = true)
            return true
        }
        if (event.keyCode == KeyEvent.KEYCODE_BACK) {
            // Consume Back while an overlay surface is open so the underlying app does not also
            // navigate away (a filtered service only reliably sees ACTION_UP when it consumes
            // ACTION_DOWN). The surface itself is closed once on ACTION_UP.
            if (event.action == KeyEvent.ACTION_UP) {
                // The menu is removed without touching the input or the in-flight generation, so
                // an active reply keeps writing normally once the user taps the ball again.
                return controller.handleSystemBack()
            }
            if (event.action == KeyEvent.ACTION_DOWN && controller.hasOpenOverlaySurface()) return true
            return false
        }
        if (event.action == KeyEvent.ACTION_UP) runtime?.onUnclassifiedKeyEvent()
        return false
    }

    override fun onInterrupt() = Unit


    override fun onDestroy() {
        runtime?.stop()
        runtime = null
        overlay?.release()
        overlay = null
        serviceScope?.cancel()
        instance = null
        super.onDestroy()
    }

    private fun isSystemDark(): Boolean =
        (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        // Respond to system light/dark changes while theme is System.
        val current = latestSettings ?: return
        overlay?.applySettings(current, resolveDarkTheme(current.theme, systemDark = isSystemDark()))
    }

    fun currentPackageName(): String = activeTargetPackageName()

    data class ResolvedTargetWindow(
        val root: AccessibilityNodeInfo,
        val identity: TargetWindowIdentity,
    )

    /** Resolve one unambiguous foreground application root and its window identity together. */
    fun resolveTargetWindow(): ResolvedTargetWindow? {
        // Keep the recently valid window for transient focus loss only; explicit window/package
        // change events clear it immediately so stale targets never authorize reads or writes.
        val applicationWindows = runCatching { windows }.getOrNull().orEmpty()
            .filter { it.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION }
        val candidates = applicationWindows.mapNotNull { window ->
            val root = runCatching { window.root }.getOrNull()
            val packageName = root?.let { runCatching { it.packageName?.toString().orEmpty() }.getOrDefault("") }.orEmpty()
            if (root != null && !isTargetPackage(packageName)) {
                runCatching { root.recycle() }
                return@mapNotNull null
            }
            WindowCandidate(
                windowId = window.id,
                windowType = window.type,
                packageName = packageName,
                focused = runCatching { window.isFocused }.getOrDefault(false),
                active = runCatching { window.isActive }.getOrDefault(false),
                rootAvailable = root != null,
            ) to root
        }
        val resolution = TargetWindowResolver.resolve(
            windows = candidates.map { it.first },
            ownPackage = packageName,
            recent = recentTargetWindow,
            nowMs = android.os.SystemClock.elapsedRealtime(),
        )
        val selectedId = (resolution as? WindowResolution.Resolved)?.candidate?.windowId
        val selectedPair = selectedId?.let { id -> candidates.firstOrNull { it.first.windowId == id } }
        val selectedRoot = selectedPair?.second
        candidates.forEach { (candidate, root) ->
            if (root != null && (selectedId == null || candidate.windowId != selectedId)) runCatching { root.recycle() }
        }
        if (selectedPair == null || selectedRoot == null) return null
        val window = selectedPair.first
        val identity = TargetWindowIdentity(
            packageName = window.packageName,
            windowId = window.windowId,
            windowType = window.windowType,
            focused = window.focused,
            active = window.active,
            rootClassName = runCatching { selectedRoot.className?.toString().orEmpty() }.getOrDefault(""),
            rootBounds = android.graphics.Rect().also { runCatching { selectedRoot.getBoundsInScreen(it) } }.flattenToString(),
        )
        // Refresh the recent record only from confirmed foreground evidence, never from a recovered
        // transient read, so the recovery window cannot extend itself indefinitely.
        val recovered = (resolution as? WindowResolution.Resolved)?.recoveredFromRecent == true
        if (!recovered) {
            recentTargetWindow = TargetWindowResolver.RecentTarget(
                packageName = identity.packageName,
                windowId = identity.windowId,
                windowType = identity.windowType,
                atMs = android.os.SystemClock.elapsedRealtime(),
            )
        }
        return ResolvedTargetWindow(root = selectedRoot, identity = identity)
    }

    /** Last confirmed foreground application window; cleared on window/package changes. */
    @Volatile
    private var recentTargetWindow: TargetWindowResolver.RecentTarget? = null

    private fun recordRecentTarget(packageName: String) {
        if (!isTargetPackage(packageName)) {
            recentTargetWindow = null
            return
        }
        val window = runCatching { windows }.getOrNull().orEmpty().firstOrNull { candidate ->
            candidate.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION &&
                (candidate.isFocused || candidate.isActive)
        } ?: return
        recentTargetWindow = TargetWindowResolver.RecentTarget(
            packageName = packageName,
            windowId = window.id,
            windowType = window.type,
            atMs = android.os.SystemClock.elapsedRealtime(),
        )
    }

    /** Returns only the root of an unambiguous visible application window. Caller owns the node. */
    fun activeRoot(): AccessibilityNodeInfo? = resolveTargetWindow()?.root

    fun currentTargetWindowIdentity(): TargetWindowIdentity? {
        val target = resolveTargetWindow() ?: return null
        return try { target.identity } finally { runCatching { target.root.recycle() } }
    }

    private fun activeTargetPackageName(): String = currentTargetWindowIdentity()?.packageName.orEmpty()

    private fun isTargetPackage(packageName: String): Boolean = packageName.isNotBlank() &&
        packageName != this.packageName && !CaptureRules.isBlockedPackage(packageName)

    fun capture(blockedPackages: Set<String> = emptySet()): AccessibilityCapture =
        AccessibilityCapture(::activeRoot, { activeTargetPackageName() }, blockedPackages, screenHeightPixels())

    fun screenHeightPixels(): Int = resources.displayMetrics.heightPixels

    companion object {
        private const val INFO_MENU_ACTION = "hoverlet_info"
        private var instance: WeakReference<HoverletAccessibilityService>? = null
        @Volatile var lastPackageName: String = ""
            private set
        fun current(): HoverletAccessibilityService? = instance?.get()
    }
}
