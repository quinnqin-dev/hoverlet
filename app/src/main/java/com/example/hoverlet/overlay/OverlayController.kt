package com.example.hoverlet.overlay

import android.accessibilityservice.AccessibilityService
import android.animation.ValueAnimator
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import com.example.hoverlet.R
import com.example.hoverlet.accessibility.TargetCandidate
import com.example.hoverlet.accessibility.TargetPoint
import com.example.hoverlet.accessibility.TargetSelector
import com.example.hoverlet.i18n.LanguageCatalog
import com.example.hoverlet.i18n.TranslationLanguage
import com.example.hoverlet.actions.ActionId
import com.example.hoverlet.actions.ReplyStyle
import com.example.hoverlet.actions.ReplyStyleCatalog
import com.example.hoverlet.actions.ReplyStyleCategory
import com.example.hoverlet.actions.TranslateSelectionMode
import com.example.hoverlet.actions.orderedReplyStyles
import com.example.hoverlet.settings.AppSettings
import com.example.hoverlet.settings.AppearanceLimits
import com.example.hoverlet.settings.BubbleAppearance
import kotlin.math.abs

/** Native accessibility overlay UI with theme-aware Glass and Classic surfaces. */
class OverlayController(
    private val service: AccessibilityService,
    private val onPositionSaved: (Int, Int) -> Unit = { _, _ -> },
    private val onMenuOpen: () -> Unit = {},
    private val onMenuAction: (id: String, longPress: Boolean) -> Unit = { _, _ -> },
    private val onReplyStyleSelected: (styleId: String) -> Unit = {},
    private val onReplyStyleLongPress: (styleId: String) -> Unit = {},
    private val onReplyDragStart: () -> Unit = {},
    private val onReplyDragEnd: (targetId: Int?) -> Unit = {},
    private val onReplyDragCancel: () -> Unit = {},
    private val onPolishLevelSelected: (level: String) -> Unit = {},
    private val onTranslateTargetSelected: (target: String?) -> Unit = {},
    private val onTranslateDefaultTargetSelected: (target: String?) -> Unit = {},
    private val recentTranslateTargets: () -> List<String> = { emptyList() },
    private val onTranslateManualTarget: (target: String) -> Unit = {},
    private val onTranslateModeSelected: (mode: String) -> Unit = {},
    private val onTranslateDragStart: (mode: TranslateSelectionMode) -> Unit = {},
    private val onTranslateDragCancel: () -> Unit = {},
    private val onTranslateDragSelected: (targetId: Int?) -> Unit = {},
    private val onTranslateDragTargetChanged: (targetId: Int) -> Boolean = { false },
    private val translateWordAvailable: () -> Boolean = { true },
    private val onStopRequested: () -> Unit = {},
    private val onGenerationCancel: () -> Unit = {},
    private val onUndoRequested: () -> Unit = {},
    private val onClearRequested: () -> Unit = {},
    private val onResultCopy: (text: String) -> Boolean = { false },
    private val onResultUse: (text: String) -> Unit = {},
    private val onClipboardConfirm: () -> Unit = {},
    private val onClipboardDeny: () -> Unit = {},
    private val onPanelHidden: () -> Unit = {},
    private val onPanelRestored: () -> Unit = {},
    private val onPanelDismissed: () -> Unit = {},
    private val onPanelReturnToMenu: () -> Unit = {},
    private val onMenuClosed: () -> Unit = {},
    private val onTutorialSeen: (kind: String) -> Unit = {},
) {
    data class MenuItem(
        val id: String,
        val label: String,
        val iconRes: Int,
        val hasParameter: Boolean = false,
    )

    data class ReplyPickerState(
        val favorites: List<String> = emptyList(),
        val recent: List<String> = emptyList(),
        val defaultStyleId: String = "auto",
        val selectedStyleId: String? = null,
    )

    data class ResultPanelState(
        val title: String,
        val text: String,
        val allowUse: Boolean = false,
        val statusMessage: String? = null,
    )

    data class DiagnosticRow(
        val stage: String,
        val state: String,
        val detail: String,
        val stageType: com.example.hoverlet.diagnostics.DiagnosticStage,
        val stateType: com.example.hoverlet.diagnostics.DiagnosticStageState,
        val passiveState: com.example.hoverlet.diagnostics.PassiveDiagnosticState? = null,
    )

    private val windowManager = service.getSystemService(WindowManager::class.java)
    private val density = service.resources.displayMetrics.density
    private var screenWidth = service.resources.displayMetrics.widthPixels
    private var screenHeight = service.resources.displayMetrics.heightPixels
    private val handler = Handler(Looper.getMainLooper())
    private val fadeRunnable = Runnable { if (!loading) visualBallView?.alpha = 0.35f }
    private val insetRepositionRunnable = Runnable {
        val surfaces = menuView != null || panelView != null || toastView != null || undoPill != null
        if (!surfaces) return@Runnable
        // The keyboard only moves/resizes overlay surfaces. Reposition the existing windows and
        // re-measure scroll bodies in place; never tear down the menu/panel or interrupt a gesture.
        repositionForImeChange()
    }
    private val ambientRepositionRunnable = Runnable {
        if (menuView == null && panelView == null && toastView == null && undoPill == null) return@Runnable
        repositionForImeChange()
    }
    private fun repositionForImeChange() {
        if (replyDragActive || menuTouchActive || replyPressOwnsGesture) return
        val previousIme = renderedImeBottom
        repositionAll(rebuildSurfaces = false)
        if (previousIme != renderedImeBottom) relayoutScrollInPlace()
    }

    /**
     * Re-checks the IME geometry when the system reports window/topology changes. Some devices do
     * not deliver full IME insets to accessibility-overlay windows, so the inset listener alone
     * can miss the keyboard closing/opening while a surface is visible.
     */
    fun onAmbientWindowChange() {
        if (menuView == null && panelView == null && toastView == null && undoPill == null) return
        handler.removeCallbacks(ambientRepositionRunnable)
        handler.postDelayed(ambientRepositionRunnable, 80L)
    }
    private val imeListenerView = FrameLayout(service).apply {
        visibility = View.INVISIBLE
        isClickable = false
        isFocusable = false
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        setOnApplyWindowInsetsListener { _, insets ->
            handler.removeCallbacks(insetRepositionRunnable)
            handler.post(insetRepositionRunnable)
            insets
        }
    }
    private var imeListenerAttached = false
    private fun dp(value: Int) = (value * density).toInt()

    /**
     * Scrollable panel body with the same fading edge as the main menu plus a thin, palette-tinted
     * scrollbar thumb that fades out shortly after scrolling stops. Drawn by hand so it stays
     * visible on both the dark and light glass surfaces regardless of the service theme.
     */
    private inner class PanelBodyScrollView : ScrollView(service) {
        private val thumbPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val thumbRect = RectF()
        private var thumbAlpha = 0f
        private var hintShown = false
        private var thumbAnimator: ValueAnimator? = null
        private val hideThumbRunnable = Runnable { animateThumbTo(0f) }

        init {
            isFillViewport = false
            isVerticalFadingEdgeEnabled = true
            setFadingEdgeLength(dp(14))
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
        }

        override fun onScrollChanged(l: Int, t: Int, oldl: Int, oldt: Int) {
            super.onScrollChanged(l, t, oldl, oldt)
            if (t != oldt) showThumb()
        }

        override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
            super.onLayout(changed, l, t, r, b)
            if (!hintShown && (canScrollVertically(1) || canScrollVertically(-1))) {
                hintShown = true
                showThumb()
            }
        }

        override fun dispatchDraw(canvas: Canvas) {
            super.dispatchDraw(canvas)
            if (thumbAlpha <= 0.01f) return
            val child = getChildAt(0) ?: return
            val viewport = height - paddingTop - paddingBottom
            val content = child.height
            if (viewport <= 0 || content <= viewport) return
            val trackTop = (paddingTop + dp(6)).toFloat()
            val trackBottom = (height - paddingBottom - dp(6)).toFloat()
            val trackHeight = trackBottom - trackTop
            if (trackHeight <= 0f) return
            val thumbHeight = (trackHeight * viewport / content).coerceAtLeast(dp(28).toFloat()).coerceAtMost(trackHeight)
            val range = (content - viewport).coerceAtLeast(1)
            val fraction = (scrollY.toFloat() / range).coerceIn(0f, 1f)
            val top = trackTop + (trackHeight - thumbHeight) * fraction
            val thumbWidth = dp(3).toFloat()
            val right = width - dp(3).toFloat()
            thumbRect.set(right - thumbWidth, top, right, top + thumbHeight)
            val base = palette.onSurfaceVariant
            thumbPaint.color = Color.argb(
                (thumbAlpha * 0.65f * 255f).toInt().coerceIn(0, 255),
                Color.red(base),
                Color.green(base),
                Color.blue(base),
            )
            canvas.drawRoundRect(thumbRect, thumbWidth / 2f, thumbWidth / 2f, thumbPaint)
        }

        private fun showThumb() {
            removeCallbacks(hideThumbRunnable)
            thumbAnimator?.cancel()
            if (thumbAlpha < 1f) {
                thumbAlpha = 1f
                invalidate()
            }
            postDelayed(hideThumbRunnable, THUMB_HOLD_MS)
        }

        private fun animateThumbTo(target: Float) {
            if (thumbAlpha == target) return
            thumbAnimator?.cancel()
            thumbAnimator = ValueAnimator.ofFloat(thumbAlpha, target).apply {
                duration = THUMB_FADE_MS
                addUpdateListener { anim ->
                    thumbAlpha = anim.animatedValue as Float
                    invalidate()
                }
                start()
            }
        }

        override fun onDetachedFromWindow() {
            removeCallbacks(hideThumbRunnable)
            thumbAnimator?.cancel()
            thumbAnimator = null
            super.onDetachedFromWindow()
        }
    }

    /**
     * When a panel body is taller than [maxHeight], returns the bottom of the last direct child of
     * [content] that fits fully, so the viewport ends on a whole row instead of slicing one in half.
     * Falls back to [maxHeight] if no child boundary fits.
     */
    private fun snappedBodyHeight(content: View, width: Int, maxHeight: Int): Int {
        if (content !is ViewGroup || content.childCount == 0) return maxHeight
        content.measure(
            View.MeasureSpec.makeMeasureSpec(width.coerceAtLeast(dp(1)), View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
        )
        if (content.measuredHeight <= maxHeight) return content.measuredHeight
        var y = content.paddingTop
        var best = -1
        for (index in 0 until content.childCount) {
            val child = content.getChildAt(index)
            val childParams = child.layoutParams as? ViewGroup.MarginLayoutParams
            y += childParams?.topMargin ?: 0
            val childHeight = child.measuredHeight.takeIf { it > 0 }
                ?: (childParams?.height ?: 0).coerceAtLeast(0)
            y += childHeight + (childParams?.bottomMargin ?: 0)
            if (y > maxHeight) break
            best = y
        }
        return if (best >= dp(48)) best else maxHeight
    }

    private var palette: OverlayPalette = OverlayPalette.LIGHT
    private var glassAccent: Int = palette.primary
    private var glassSurface: Int = BubbleAppearance.palette(false).surface
    private var glassEdge: Int = BubbleAppearance.palette(false).edge

    private var ball: FrameLayout? = null
    private var visualBallView: FrameLayout? = null
    private var ballLabel: ImageView? = null
    private var ballSpinner: ProgressBar? = null
    private var auraView: LivingHView? = null
    private val undoDismissRunnable = Runnable { clearUndo() }
    private var undoPill: TextView? = null
    private var undoPillParams: WindowManager.LayoutParams? = null
    private var undoRunnable: Runnable? = null
    private var renderedImeBottom = Int.MIN_VALUE
    private var toastView: TextView? = null
    private var toastParams: WindowManager.LayoutParams? = null
    private var toastRunnable: Runnable? = null
    private var darkTheme = false
    private var params: WindowManager.LayoutParams? = null
    private var downX = 0f
    private var downY = 0f
    private var startX = 0
    private var startY = 0
    private var dragging = false
    private var ballGestureAccepted = false
    private val touchSlopPx = ViewConfiguration.get(service).scaledTouchSlop
    private data class PanelHeader(
        val title: String,
        val trailingIcon: Int? = null,
        val trailingDescription: String? = null,
        val onTrailingClick: (() -> Unit)? = null,
    )

    private data class DiagnosticRowViews(
        val stage: TextView,
        val state: TextView,
        val spinner: ProgressBar,
        val detail: TextView,
    )

    private data class HiddenOverlayState(
        val menuWasOpen: Boolean,
        val panelWasOpen: Boolean,
        val panelBuilder: (() -> View)?,
        val panelBackBuilder: (() -> Unit)?,
        val panelHeader: PanelHeader?,
        val panelScrollOffsets: List<Int>,
    )
    private var dragHiddenState: HiddenOverlayState? = null
    private var buttonSizeDp = AppearanceLimits.DEFAULT_SIZE_DP
    private var visualBallSizePx = 0
    private var preImeBallVisualPosition: Pair<Int, Int>? = null
    private var explicitImeRestorePosition: Pair<Int, Int>? = null
    private var buttonOpacity = AppearanceLimits.DEFAULT_OPACITY
    private var savedX: Int? = null
    private var savedY: Int? = null
    private var loading = false
    private var menuItems: List<MenuItem> = emptyList()
    private var menuView: View? = null
    private var menuParams: WindowManager.LayoutParams? = null
    private var scrimView: View? = null
    private var panelView: View? = null
    private var panelParams: WindowManager.LayoutParams? = null
    private var panelScrimView: View? = null
    private var panelScrollView: ScrollView? = null
    private var diagnosticsVisible = false
    private var panelBuilder: (() -> View)? = null
    private var panelBackBuilder: (() -> Unit)? = null
    private var panelHeader: PanelHeader? = null
    private var diagnosticRows: List<DiagnosticRow> = emptyList()
    private var diagnosticRowViews: List<DiagnosticRowViews> = emptyList()
    private var diagnosticCopyAction: (() -> Unit)? = null
    private var diagnosticReport: String = ""
    private var rebuildingPanel = false
    private var regionSelectionView: View? = null
    private var regionSelectionCancel: (() -> Unit)? = null
    private var tutorialView: View? = null
    private var tutorialDismiss: (() -> Unit)? = null
    private val tutorialAutoDismissRunnable = Runnable { dismissTutorial(notifySeen = true) }
    private var tutorialReplySeen = false
    private var tutorialRegionTranslateSeen = false
    private var magneticCursor: MagneticCursorView? = null
    private var magneticCursorAttached = false
    private var replyDragActive = false
    private var replyDragTutorialPending = false
    private var replyDragTargetsReceived = false
    private var replyDragPendingRelease = false
    private var replySelector: TargetSelector? = null
    private var replyDragDownX = 0f
    private var replyDragDownY = 0f
    private var replyDragLastX = 0f
    private var replyDragLastY = 0f
    private var replyDragCurrentTargetId: Int? = null
    private var translateSelectionMode = TranslateSelectionMode.PARAGRAPH
    private var wrappedPanelStyleAlpha = .91f
    private var panelStyleForNextBuild = .91f
    private var translatePressOwnsGesture = false
    private var translateDragActive = false
    private var translateDragDownX = 0f
    private var translateDragDownY = 0f
    private var translateDragLastX = 0f
    private var translateDragLastY = 0f
    private var translateWordSelector: TargetSelector? = null
    private var translateWordBounds = HashMap<Int, com.example.hoverlet.accessibility.IntRect>()
    private var translateWordTargetsReceived = false
    private var translateWordPendingRelease = false
    private var translateWordCurrentTargetId: Int? = null
    private var undoCount: Int = 0
    private var clearEnabled: Boolean = false

    fun applySettings(settings: AppSettings, darkTheme: Boolean) {
        screenWidth = service.resources.displayMetrics.widthPixels
        screenHeight = service.resources.displayMetrics.heightPixels
        this.darkTheme = darkTheme
        tutorialReplySeen = tutorialReplySeen || settings.tutorialReplySeen
        tutorialRegionTranslateSeen = tutorialRegionTranslateSeen || settings.tutorialRegionTranslateSeen
        val previousPalette = palette
        val previousGlass = Triple(glassAccent, glassSurface, glassEdge)
        palette = OverlayPalette.forDark(darkTheme).copy(outline = BubbleAppearance.palette(darkTheme).edge)
        val glassPalette = BubbleAppearance.palette(darkTheme)
        glassAccent = glassPalette.accent
        glassSurface = glassPalette.surface
        glassEdge = glassPalette.edge
        val requestedPositionChanged = settings.overlayX != savedX || settings.overlayY != savedY
        val previousVisualSize = visualBallSizePx
        buttonSizeDp = AppearanceLimits.clampSize(settings.buttonSizeDp)
        buttonOpacity = AppearanceLimits.clampOpacity(settings.buttonOpacity)
        savedX = settings.overlayX
        savedY = settings.overlayY
        if (requestedPositionChanged && savedX != null && savedY != null && preImeBallVisualPosition != null) {
            explicitImeRestorePosition = savedX!! to savedY!!
        }
        val view = ball ?: return
        val layout = params ?: return
        val previousVisualPosition = BallGeometry.visualPositionForWindow(
            layout.x,
            layout.y,
            visualBallSizePx,
            layout.width,
        )
        val visualSize = dp(buttonSizeDp)
        val touchSize = auraWindowSize(BallGeometry.touchSize(visualSize, dp(48)))
        val position = when {
            requestedPositionChanged && savedX != null && savedY != null -> savedX!! to savedY!!
            else -> previousVisualPosition
        }
        visualBallSizePx = visualSize
        layout.width = touchSize
        layout.height = touchSize
        val bounds = safeBounds()
        val resizedVisual = if (previousVisualSize > 0 && previousVisualSize != visualSize) {
            BallGeometry.resizedVisualPosition(
                position.first, position.second, previousVisualSize, visualSize,
                bounds.left, bounds.top, bounds.right, bounds.bottom, dp(16),
            )
        } else position
        val touchOrigin = clampBallWindow(resizedVisual.first, resizedVisual.second, visualSize, touchSize)
        layout.x = touchOrigin.first
        layout.y = touchOrigin.second
        if (savedX != null && savedY != null && (previousVisualSize != visualSize || requestedPositionChanged)) {
            savedX = resizedVisual.first
            savedY = resizedVisual.second
            onPositionSaved(resizedVisual.first, resizedVisual.second)
        }
        visualBallView?.layoutParams = FrameLayout.LayoutParams(visualSize, visualSize, Gravity.CENTER)
        val logoSize = (visualSize * BubbleAppearance.LOGO_VIEW_FRACTION).toInt()
        ballLabel?.layoutParams = FrameLayout.LayoutParams(logoSize, logoSize, Gravity.CENTER)
        auraView?.layoutParams = FrameLayout.LayoutParams(logoSize, logoSize, Gravity.CENTER)
        auraView?.setDarkTheme(darkTheme)
        runCatching { windowManager.updateViewLayout(view, layout) }.onSuccess { params = layout }
        visualBallView?.alpha = buttonOpacity
        resetFadeTimer()
        // Keep any open overlay surface in sync with the current theme and safe area.
        updateBallBackground()
        repositionAll(rebuildSurfaces = false)
        val appearanceChanged = previousPalette != palette || previousGlass != Triple(glassAccent, glassSurface, glassEdge)
        if (appearanceChanged && menuView != null && !replyDragActive) rebuildMenuInPlace()
        if (appearanceChanged && panelView != null && !replyDragActive) rebuildPanel()
        undoPill?.let { it.background = overlayPill(palette.primary, palette.primary); it.setTextColor(palette.onPrimary) }
        toastView?.let { it.background = overlayPill(palette.surface, palette.outline); it.setTextColor(palette.onSurface) }
    }

    private fun updateBallBackground() {
        visualBallView?.background = ballBackground(loading)
        ballLabel?.visibility = if (loading) View.INVISIBLE else View.VISIBLE
    }

    private fun ballBackground(generating: Boolean = loading): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(BubbleAppearance.withOpacity(glassSurface, BubbleAppearance.SURFACE_ALPHA))
        setStroke(dp(1), glassEdge)
    }

    fun setMenuItems(items: List<MenuItem>) {
        menuItems = items.toList()
        if (menuView == null) return
        // Rebuild in place instead of close()+toggle: the old code re-opened the
        // menu against stale state and could drop or duplicate items.
        if (menuParams != null) rebuildMenuInPlace()
        else toggleMenu()
    }
    fun updateMenuForScene(items: List<MenuItem>) = setMenuItems(items)

    fun setMenuActionLabel(id: String, label: String) {
        val current = menuItems
        val index = current.indexOfFirst { it.id == id }
        if (index < 0 || current[index].label == label) return
        val next = current.toMutableList().apply { this[index] = this[index].copy(label = label) }
        menuItems = next
        if (menuView != null && !menuTouchActive && !replyPressOwnsGesture && !translatePressOwnsGesture) rebuildMenuInPlace()
    }

    fun setTranslateSelectionMode(mode: TranslateSelectionMode) {
        translateSelectionMode = mode
    }

    fun setTranslateTargets(targets: List<TargetCandidate>) {
        if (!translateDragActive) return
        translateWordTargetsReceived = true
        translateWordBounds.clear()
        targets.forEach { translateWordBounds[it.id] = it.bounds }
        translateWordSelector = TargetSelector(targets, snapPaddingPx = dp(20), hysteresisPx = dp(8))
        val point = TargetPoint(translateDragLastX.toInt(), translateDragLastY.toInt())
        val selection = translateWordSelector?.select(point)
        if (translateWordPendingRelease) {
            finalizeTranslateDrag(selection?.targetId)
        } else updateTranslateWordVisual(point, selection)
    }

    fun show() {
        if (ball != null) { resetFadeTimer(); return }
        val visualSize = dp(buttonSizeDp)
        val touchSize = auraWindowSize(BallGeometry.touchSize(visualSize, dp(48)))
        visualBallSizePx = visualSize
        val label = ImageView(service).apply {
            setImageResource(R.drawable.brand_h_logo_vector)
            scaleType = ImageView.ScaleType.FIT_CENTER
            contentDescription = service.getString(R.string.app_name)
        }
        val aura = LivingHView(service).apply {
            setDarkTheme(darkTheme)
            setRunning(loading)
        }
        label.visibility = if (loading) View.INVISIBLE else View.VISIBLE
        val container = FrameLayout(service).apply {
            background = android.graphics.drawable.ColorDrawable(Color.TRANSPARENT)
            alpha = 1f
            elevation = 0f
            clipChildren = false
            clipToPadding = false
            visualBallView = FrameLayout(service).apply {
                background = ballBackground(loading)
                alpha = buttonOpacity
                elevation = dp(4).toFloat()
                addView(label, FrameLayout.LayoutParams((visualSize * BubbleAppearance.LOGO_VIEW_FRACTION).toInt(), (visualSize * BubbleAppearance.LOGO_VIEW_FRACTION).toInt(), Gravity.CENTER))
                addView(aura, FrameLayout.LayoutParams((visualSize * BubbleAppearance.LOGO_VIEW_FRACTION).toInt(), (visualSize * BubbleAppearance.LOGO_VIEW_FRACTION).toInt(), Gravity.CENTER))
            }
            addView(visualBallView, FrameLayout.LayoutParams(visualSize, visualSize, Gravity.CENTER))
            setOnTouchListener { touchedView, event ->
                if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                    val margin = (width - BallGeometry.touchSize(visualBallSizePx, dp(48))) / 2f
                    ballGestureAccepted = event.x >= margin && event.x < width - margin &&
                        event.y >= margin && event.y < height - margin
                    if (!ballGestureAccepted) return@setOnTouchListener false
                }
                if (!ballGestureAccepted) return@setOnTouchListener false
                val handled = onBallTouch(touchedView, event)
                if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
                    ballGestureAccepted = false
                }
                handled
            }
        }
        val visualPosition = if (savedX != null && savedY != null) savedX!! to savedY!! else dp(16) to (screenHeight * .45f).toInt()
        val windowPosition = clampBallWindow(visualPosition.first, visualPosition.second, visualSize, touchSize)
        val layout = WindowManager.LayoutParams(touchSize, touchSize, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS, PixelFormat.TRANSLUCENT).apply {
            gravity = Gravity.TOP or Gravity.START
            x = windowPosition.first
            y = windowPosition.second
            if (android.os.Build.VERSION.SDK_INT >= 30) fitInsetsTypes = 0
        }
        if (!runCatching { windowManager.addView(container, layout) }.isSuccess) return
        ball = container; ballLabel = label; ballSpinner = null; auraView = aura; params = layout
        attachImeListener()
        if (loading) auraView?.setRunning(true) else resetFadeTimer()
    }

    /** True while a Back press should be consumed by the overlay instead of the underlying app. */
    fun hasOpenOverlaySurface(): Boolean = panelView != null || menuView != null

    /** Closes the topmost overlay surface for Android Back, without stopping generation. */
    fun handleSystemBack(): Boolean {
        dragHiddenState = null
        if (panelView != null) {
            val returnToParent = panelBackBuilder
            hidePanel()
            if (returnToParent != null) {
                returnToParent()
            } else {
                onPanelReturnToMenu()
                if (menuView == null && !loading) toggleMenu(notifyOpen = false)
            }
            return true
        }
        if (menuView != null) { closeMenu(); return true }
        return false
    }

    fun hide() {
        dragHiddenState = null
        handler.removeCallbacks(fadeRunnable)
        if (replyDragActive) abortReplyDrag()
        replyDragTutorialPending = false
        removeMagneticCursor()
        cancelRegionSelection()
        dismissTutorial(notifySeen = false)
        closeMenu()
        hidePanel()
        clearToast()
        clearUndo()
        clearGenerating()
        ball?.let { runCatching { windowManager.removeView(it) } }
        ball = null; visualBallView = null; auraView = null; params = null
        detachImeListener()
    }

    fun release() {
        hide()
        detachImeListener()
    }

    private fun attachImeListener() {
        if (imeListenerAttached) return
        imeListenerAttached = runCatching {
            windowManager.addView(
                imeListenerView,
                overlayLayout(1, 1).apply {
                    flags = flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                    gravity = Gravity.TOP or Gravity.START
                    x = 0
                    y = 0
                },
            )
            true
        }.getOrDefault(false)
        if (imeListenerAttached) runCatching { imeListenerView.requestApplyInsets() }
    }

    private fun detachImeListener() {
        handler.removeCallbacks(insetRepositionRunnable)
        handler.removeCallbacks(ambientRepositionRunnable)
        if (imeListenerAttached) {
            runCatching { windowManager.removeView(imeListenerView) }
            imeListenerAttached = false
        }
    }

    // ---------- Picker & result panels ----------

    fun showReplyStylePicker(state: ReplyPickerState) {
        clearToast()
        panelBackBuilder = null
        replyPickerState = state
        panelHeader = PanelHeader(service.getString(R.string.reply_style_title))
        panelBuilder = { buildStylePicker(state) }
        showPanel(buildStylePicker(state)) { ball }
        replyPickerState = state
    }

    private var replyPickerState: ReplyPickerState? = null
    private var menuReplyLabel: String? = null
    private var menuTouchActive = false
    private var replyPressOwnsGesture = false
    private var menuRebuildPending = false
    private var toastTouchable = false
    private var autoTutorialRequestedFor = 0L

    /** Refreshes the open style picker (e.g. after toggling a favorite) without dismissing it. */
    fun refreshReplyStylePicker(state: ReplyPickerState) {
        if (replyPickerState == null) return
        replyPickerState = state
        panelHeader = PanelHeader(service.getString(R.string.reply_style_title))
        panelBuilder = { buildStylePicker(state) }
        showPanel(buildStylePicker(state)) { ball }
    }

    fun showPolishLevelPicker(selectedValue: String?) {
        clearToast()
        val choices = listOf(
            service.getString(R.string.level_light) to "Light",
            service.getString(R.string.level_balanced) to "Balanced",
            service.getString(R.string.level_strong) to "Strong",
        ).map { (label, value) -> if (value == selectedValue) "✓ $label" to value else label to value }
        val title = service.getString(R.string.polish_level_title)
        panelHeader = PanelHeader(title)
        panelBuilder = { buildChoicePanel(choices, onPolishLevelSelected) }
        showPanel(buildChoicePanel(choices, onPolishLevelSelected)) { ball }
    }

    fun showTranslateOptions(
        selectedMode: TranslateSelectionMode = TranslateSelectionMode.PARAGRAPH,
        selectedTarget: String? = null,
        targetIsFixed: Boolean = false,
        recentTargets: List<String> = emptyList(),
    ) {
        panelBackBuilder = null
        clearToast()
        val targetName = if (targetIsFixed && !selectedTarget.isNullOrBlank()) {
            LanguageCatalog.localizedName(service, selectedTarget)
        } else service.getString(R.string.translate_auto)
        val targetRow = service.getString(R.string.translate_default_target_value, targetName)
        fun build(): View = basePanel().also { parent ->
            parent.tag = TRANSLATE_OPTIONS_PANEL_TAG
            val wordAvailable = translateWordAvailable()
            val selected = if (wordAvailable) selectedMode else TranslateSelectionMode.PARAGRAPH
            listOf(TranslateSelectionMode.PARAGRAPH to R.string.translate_paragraph, TranslateSelectionMode.WORD to R.string.translate_word)
                .forEach { (mode, labelRes) ->
                    val label = service.getString(labelRes)
                    val isSelected = mode == selected
                    parent.addView(choiceRow(if (isSelected) "✓ $label" else label, selected = isSelected) {
                        hidePanel()
                        if (wordAvailable) onTranslateModeSelected(mode.serialized.lowercase()) else openMainMenu()
                    }.apply {
                        isEnabled = wordAvailable || mode != TranslateSelectionMode.WORD
                        if (!isEnabled) setTextColor(palette.onSurfaceVariant)
                    })
                }
            if (!wordAvailable) {
                parent.addView(TextView(service).apply {
                    text = service.getString(R.string.translate_word_chinese_unavailable)
                    textSize = 12f
                    setTextColor(palette.onSurfaceVariant)
                    setPadding(dp(12), 0, dp(12), dp(6))
                })
            }
            parent.addView(choiceRow(targetRow, selected = false) {
                showTranslateDefaultTargetPicker(selectedTarget.takeIf { targetIsFixed }, recentTranslateTargets())
            })
        }
        panelHeader = PanelHeader(service.getString(R.string.translate_options_title))
        panelBuilder = ::build
        showPanel(build()) { ball }
    }

    private fun showTranslateDefaultTargetPicker(selectedTarget: String?, recentTargets: List<String>) {
        panelStyleForNextBuild = .98f
        clearToast()
        val title = service.getString(R.string.translate_target_title)
        fun build(): View = basePanel().also { parent ->
            parent.tag = LANGUAGE_PICKER_PANEL_TAG
            val search = languageSearchField()
            parent.addView(search, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48)).apply {
                bottomMargin = dp(6)
            })
            val results = LinearLayout(service).apply { orientation = LinearLayout.VERTICAL }
            val scroll = ScrollView(service).apply {
                isFillViewport = false
                overScrollMode = View.OVER_SCROLL_NEVER
                addView(results, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            }
            parent.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, pickerListHeight()))
            fun addSection(label: String) {
                results.addView(TextView(service).apply {
                    text = label
                    setTextColor(palette.onSurfaceVariant)
                    textSize = 12f
                    setPadding(dp(12), dp(8), dp(12), dp(3))
                })
            }
            fun addRow(row: View) {
                results.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            }
            fun refresh(query: String) {
                results.removeAllViews()
                val autoName = service.getString(R.string.translate_auto)
                if (query.isBlank() || autoName.contains(query.trim(), ignoreCase = true)) {
                    addRow(languageChoiceRow(autoName, null, selected = selectedTarget == null) {
                        hidePanel()
                        onTranslateDefaultTargetSelected(null)
                    })
                }
                val localized = LanguageCatalog.languages.associate { it.id to LanguageCatalog.localizedName(service, it.id) }
                val locale = service.resources.configuration.locales[0] ?: java.util.Locale.getDefault()
                val groups = LanguageCatalog.pickerGroups(localized, locale, recentTargets, query)
                if (groups.recent.isNotEmpty()) {
                    addSection(service.getString(R.string.translate_recent_languages))
                    groups.recent.forEach { language ->
                        addRow(languageChoiceRow(
                            language.nativeName,
                            localized[language.id],
                            LanguageCatalog.canonicalize(selectedTarget) == language.id,
                            isRtl = language.isRtl,
                        ) {
                            hidePanel()
                            onTranslateDefaultTargetSelected(language.id)
                        })
                    }
                }
                if (groups.remaining.isNotEmpty()) {
                    if (groups.recent.isNotEmpty()) addSection(service.getString(R.string.translate_all_languages))
                    groups.remaining.forEach { language ->
                        addRow(languageChoiceRow(
                            language.nativeName,
                            localized[language.id],
                            LanguageCatalog.canonicalize(selectedTarget) == language.id,
                            isRtl = language.isRtl,
                        ) {
                            hidePanel()
                            onTranslateDefaultTargetSelected(language.id)
                        })
                    }
                }
                if (results.childCount == 0) results.addView(TextView(service).apply {
                    text = service.getString(R.string.translate_language_no_results)
                    setTextColor(palette.onSurfaceVariant)
                    textSize = 15f
                    gravity = Gravity.CENTER
                    minHeight = dp(64)
                })
            }
            search.addTextChangedListener(object : android.text.TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = refresh(s?.toString().orEmpty())
                override fun afterTextChanged(s: android.text.Editable?) = Unit
            })
            refresh("")
        }
        panelHeader = PanelHeader(title)
        panelBuilder = ::build
        panelBackBuilder = { showTranslateOptions(translateSelectionMode, selectedTarget, selectedTarget != null, recentTargets) }
        showPanel(build()) { ball }
        setPanelFocusable(true)
    }

    private fun setPanelFocusable(focusable: Boolean) {
        val view = panelView ?: return
        val layout = panelParams ?: return
        layout.flags = if (focusable) layout.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE.inv()
        else layout.flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        runCatching { windowManager.updateViewLayout(view, layout) }
    }

    fun showTranslateTargetPicker(
        selectedTarget: String? = null,
        targetChosen: Boolean = selectedTarget != null,
        showAuto: Boolean = true,
        savedSelectionMode: TranslateSelectionMode = translateSelectionMode,
        savedTarget: String? = null,
        savedTargetIsFixed: Boolean = false,
        recentTargets: List<String> = recentTranslateTargets(),
    ) {
        clearToast()
        val title = service.getString(R.string.translate_target_title)
        fun build(): View = basePanel().also { parent ->
            parent.tag = LANGUAGE_PICKER_PANEL_TAG
            val search = languageSearchField()
            parent.addView(search, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48)).apply { bottomMargin = dp(6) })
            val rows = LinearLayout(service).apply { orientation = LinearLayout.VERTICAL }
            val scroll = ScrollView(service).apply {
                isFillViewport = false
                overScrollMode = View.OVER_SCROLL_NEVER
                addView(rows, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            }
            parent.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, pickerListHeight()))
            val localized = LanguageCatalog.languagesForPicker().associate { it.id to LanguageCatalog.localizedName(service, it.id) }
            val locale = service.resources.configuration.locales[0] ?: java.util.Locale.getDefault()
            fun addSection(label: String) {
                rows.addView(TextView(service).apply {
                    text = label
                    textSize = 12f
                    setTextColor(palette.onSurfaceVariant)
                    setPadding(dp(12), dp(8), dp(12), dp(3))
                })
            }
            fun refresh(query: String) {
                rows.removeAllViews()
                val autoName = service.getString(R.string.translate_auto)
                if (showAuto && (query.isBlank() || autoName.contains(query.trim(), ignoreCase = true))) {
                    rows.addView(languageChoiceRow(autoName, null, !targetChosen) {
                        hidePanel()
                        onTranslateTargetSelected(null)
                    })
                }
                val groups = LanguageCatalog.pickerGroups(localized, locale, recentTargets, query)
                if (groups.recent.isNotEmpty()) {
                    addSection(service.getString(R.string.translate_recent_languages))
                    groups.recent.forEach { language ->
                        rows.addView(languageChoiceRow(
                            language.nativeName,
                            localized[language.id],
                            targetChosen && selectedTarget?.let(LanguageCatalog::canonicalize) == language.id,
                            isRtl = language.isRtl,
                        ) {
                            hidePanel()
                            onTranslateManualTarget(language.id)
                        })
                    }
                }
                if (groups.remaining.isNotEmpty()) {
                    if (groups.recent.isNotEmpty()) addSection(service.getString(R.string.translate_all_languages))
                    groups.remaining.forEach { language ->
                        rows.addView(languageChoiceRow(
                            language.nativeName,
                            localized[language.id],
                            targetChosen && selectedTarget?.let(LanguageCatalog::canonicalize) == language.id,
                            isRtl = language.isRtl,
                        ) {
                            hidePanel()
                            onTranslateManualTarget(language.id)
                        })
                    }
                }
                if (rows.childCount == 0) rows.addView(TextView(service).apply {
                    text = service.getString(R.string.translate_language_no_results)
                    textSize = 15f
                    gravity = Gravity.CENTER
                    setTextColor(palette.onSurfaceVariant)
                    minHeight = dp(64)
                })
            }
            search.addTextChangedListener(object : android.text.TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = refresh(s?.toString().orEmpty())
                override fun afterTextChanged(s: android.text.Editable?) = Unit
            })
            refresh("")
        }
        panelHeader = PanelHeader(title)
        panelBuilder = { build() }
        panelBackBuilder = {
            showTranslateOptions(savedSelectionMode, savedTarget, savedTargetIsFixed, recentTargets)
        }
        showPanel(build()) { ball }
        setPanelFocusable(true)
    }

    /** Shows the one-time gesture tutorial. Skip and completion persist the seen flag via [onTutorialSeen]. */
    fun showGestureTutorial(kind: String, onFinished: (() -> Unit)? = null) {
        dismissTutorial(notifySeen = false)
        clearToast()
        val tutorialKey = if (kind == "reply") "reply" else "region_translate"
        val titleRes = if (kind == "reply") R.string.tutorial_reply_title else R.string.tutorial_translate_title
        val bodyRes = if (kind == "reply") R.string.tutorial_reply_body else R.string.tutorial_translate_body
        val captionRes = if (kind == "reply") R.string.tutorial_reply_caption else R.string.tutorial_translate_caption
        val card = LinearLayout(service).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            background = bubbleBackground()
            elevation = dp(12).toFloat()
            setPadding(dp(18), dp(16), dp(18), dp(16))
            clipToOutline = true
        }
        card.addView(TextView(service).apply {
            text = service.getString(titleRes)
            textSize = 17f
            setTypeface(null, Typeface.BOLD)
            setTextColor(palette.onSurface)
            gravity = Gravity.CENTER
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        card.addView(GestureTutorialView(service, if (kind == "reply") "reply" else "translate_drag", palette), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(160)).apply {
            topMargin = dp(10)
            bottomMargin = dp(10)
        })
        card.addView(TextView(service).apply {
            text = service.getString(bodyRes)
            textSize = 14f
            setTextColor(palette.onSurface)
            setLineSpacing(0f, 1.1f)
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        card.addView(TextView(service).apply {
            text = service.getString(captionRes)
            textSize = 12f
            setTextColor(palette.onSurfaceVariant)
            setPadding(0, dp(6), 0, dp(10))
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        card.addView(TextView(service).apply {
            text = service.getString(R.string.tutorial_skip)
            textSize = 15f
            gravity = Gravity.CENTER
            setTypeface(null, Typeface.BOLD)
            setTextColor(palette.onPrimary)
            background = GradientDrawable().apply {
                cornerRadius = dp(22).toFloat()
                setColor(palette.primary)
            }
            minHeight = dp(48)
            setPadding(dp(18), dp(10), dp(18), dp(10))
            contentDescription = service.getString(R.string.tutorial_skip)
            setOnClickListener {
                dismissTutorial(notifySeen = false)
                if (tutorialKey == "reply") tutorialReplySeen = true else tutorialRegionTranslateSeen = true
                onTutorialSeen(tutorialKey)
                onFinished?.invoke()
            }
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        val cardWidth = minOf(dp(320), screenWidth - dp(48)).coerceAtLeast(dp(200))
        card.measure(
            View.MeasureSpec.makeMeasureSpec(cardWidth, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
        )
        val root = FrameLayout(service).apply {
            setBackgroundColor(0x66000000)
            isClickable = true
            addView(card, FrameLayout.LayoutParams(cardWidth, card.measuredHeight, Gravity.CENTER).apply {
                topMargin = safeBounds().top / 2
            })
        }
        val layout = overlayLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT)
        if (runCatching { windowManager.addView(root, layout) }.isSuccess) {
            tutorialView = root
            tutorialDismiss = {
                if (tutorialKey == "reply") tutorialReplySeen = true else tutorialRegionTranslateSeen = true
                onTutorialSeen(tutorialKey)
                onFinished?.invoke()
            }
            // The short illustration dismisses itself and records completion, allowing later gestures immediately.
            handler.postDelayed(tutorialAutoDismissRunnable, TUTORIAL_AUTO_DISMISS_MS)
        } else {
            // Do not trap callers (e.g. region selection) in a retry loop if the overlay cannot attach.
            if (tutorialKey == "reply") tutorialReplySeen = true else tutorialRegionTranslateSeen = true
            onTutorialSeen(tutorialKey)
            onFinished?.invoke()
        }
    }

    private fun dismissTutorial(notifySeen: Boolean) {
        handler.removeCallbacks(tutorialAutoDismissRunnable)
        val callback = tutorialDismiss
        tutorialDismiss = null
        tutorialView?.let { runCatching { windowManager.removeView(it) } }
        tutorialView = null
        if (notifySeen) callback?.invoke()
    }

    fun isTutorialVisible(): Boolean = tutorialView != null

    fun startRegionSelection(onSelected: (android.graphics.Rect) -> Unit, onCancelled: () -> Unit = {}) {
        hidePanel()
        closeMenu()
        cancelRegionSelection()
        val ballParams = params
        val left = ballParams?.x ?: 0
        val top = ballParams?.y ?: 0
        val right = left + (ballParams?.width ?: 0)
        val bottom = top + (ballParams?.height ?: 0)
        var downX = 0f
        var downY = 0f
        var selectingBall = false
        var selectionRect: View? = null
        val root = FrameLayout(service).apply {
            setBackgroundColor(0x22000000)
            isClickable = true
            val controls = LinearLayout(service).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = panelBackground()
                elevation = dp(8).toFloat()
                setPadding(dp(12), dp(4), dp(4), dp(4))
            }
            val hint = TextView(service).apply {
                text = service.getString(R.string.region_select_hint)
                textSize = 14f
                setTextColor(palette.onSurface)
                setPadding(dp(4), dp(8), dp(8), dp(8))
            }
            controls.addView(hint, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            controls.addView(TextView(service).apply {
                text = service.getString(R.string.cancel)
                textSize = 14f
                gravity = Gravity.CENTER
                setTextColor(palette.primary)
                setPadding(dp(12), dp(8), dp(12), dp(8))
                background = pressedRowBackground()
                contentDescription = service.getString(R.string.cancel)
                setOnClickListener { cancelRegionSelection(notify = true) }
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(48)))
            val safe = safeBounds()
            addView(controls, FrameLayout.LayoutParams((safe.width() - dp(24)).coerceAtLeast(dp(1)), ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.START).apply {
                leftMargin = safe.left + dp(12)
                topMargin = safe.top + dp(12)
            })
            setOnTouchListener { _, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        downX = event.rawX; downY = event.rawY
                        selectingBall = event.rawX >= left && event.rawX <= right && event.rawY >= top && event.rawY <= bottom
                        if (!selectingBall) {
                            selectionRect = View(service).apply {
                                background = GradientDrawable().apply {
                                    setColor(Color.argb(0x33, Color.red(palette.selectedBackground), Color.green(palette.selectedBackground), Color.blue(palette.selectedBackground)))
                                    setStroke(dp(2), palette.primary)
                                }
                                isClickable = false
                            }
                            addView(selectionRect, FrameLayout.LayoutParams(1, 1))
                        }
                        true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        if (!selectingBall) {
                            val x1 = minOf(downX, event.rawX); val y1 = minOf(downY, event.rawY)
                            val x2 = maxOf(downX, event.rawX); val y2 = maxOf(downY, event.rawY)
                            val origin = IntArray(2); getLocationOnScreen(origin)
                            (selectionRect?.layoutParams as? FrameLayout.LayoutParams)?.apply {
                                width = (x2 - x1).toInt().coerceAtLeast(1)
                                height = (y2 - y1).toInt().coerceAtLeast(1)
                                leftMargin = (x1 - origin[0]).toInt(); topMargin = (y1 - origin[1]).toInt()
                                selectionRect?.layoutParams = this
                            }
                        }
                        true
                    }
                    MotionEvent.ACTION_UP -> {
                        if (selectingBall) {
                            cancelRegionSelection(); onCancelled(); return@setOnTouchListener true
                        }
                        val x1 = minOf(downX, event.rawX).toInt(); val y1 = minOf(downY, event.rawY).toInt()
                        val x2 = maxOf(downX, event.rawX).toInt(); val y2 = maxOf(downY, event.rawY).toInt()
                        cancelRegionSelection()
                        if (x2 - x1 >= dp(12) && y2 - y1 >= dp(12)) onSelected(android.graphics.Rect(x1, y1, x2, y2)) else onCancelled()
                        true
                    }
                    MotionEvent.ACTION_CANCEL -> { cancelRegionSelection(); onCancelled(); true }
                    else -> true
                }
            }
        }
        val layout = overlayLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT)
        if (runCatching { windowManager.addView(root, layout) }.isSuccess) {
            regionSelectionView = root
            regionSelectionCancel = onCancelled
        } else onCancelled()
    }

    fun isRegionSelectionActive(): Boolean = regionSelectionView != null

    fun cancelRegionSelection(notify: Boolean = false) {
        val callback = regionSelectionCancel
        regionSelectionView?.let { runCatching { windowManager.removeView(it) } }
        regionSelectionView = null
        regionSelectionCancel = null
        if (notify) callback?.invoke()
    }

    fun setUndoState(count: Int, canClear: Boolean) {
        undoCount = count.coerceIn(0, 10)
        clearEnabled = canClear
        if (menuView != null) rebuildMenuInPlace()
    }

    fun isDiagnosticsOpen(): Boolean = diagnosticsVisible && panelView != null

    fun updateDiagnostics(rows: List<DiagnosticRow>, report: String, onCopy: () -> Unit) {
        if (!isDiagnosticsOpen()) return
        diagnosticRows = rows.toList()
        diagnosticReport = report
        diagnosticCopyAction = onCopy
        refreshDiagnosticRows()
        panelScrollView?.requestLayout()
        panelView?.requestLayout()
    }

    fun showDiagnostics(rows: List<DiagnosticRow>, report: String, onCopy: () -> Unit) {
        clearToast()
        val alreadyOpen = isDiagnosticsOpen()
        diagnosticRows = rows.toList()
        diagnosticReport = report
        diagnosticCopyAction = onCopy
        diagnosticsVisible = true
        if (alreadyOpen) {
            refreshDiagnosticRows()
            return
        }
        panelHeader = PanelHeader(
            title = service.getString(R.string.diagnostics_title),
            trailingIcon = R.drawable.ic_copy,
            trailingDescription = service.getString(R.string.diagnostics_copy_report),
            onTrailingClick = { diagnosticCopyAction?.invoke() },
        )
        panelBuilder = { buildDiagnosticsContent() }
        closeMenu()
        showPanel(buildDiagnosticsContent()) { ball }
    }

    private fun refreshDiagnosticRows(requireOpen: Boolean = true) {
        if ((requireOpen && !isDiagnosticsOpen()) || diagnosticRowViews.size != diagnosticRows.size) return
        diagnosticRows.forEachIndexed { index, row ->
            val views = diagnosticRowViews[index]
            views.stage.text = row.stage
            views.detail.text = row.detail
            val available = row.passiveState == com.example.hoverlet.diagnostics.PassiveDiagnosticState.SUCCESS
            val checking = row.passiveState == com.example.hoverlet.diagnostics.PassiveDiagnosticState.RUNNING
            views.state.text = if (available) "✓" else "×"
            views.state.contentDescription = row.state
            views.state.setTextColor(if (available) 0xFF15803D.toInt() else 0xFFB91C1C.toInt())
            views.state.visibility = if (checking) View.GONE else View.VISIBLE
            views.spinner.contentDescription = row.state
            views.spinner.visibility = if (checking) View.VISIBLE else View.GONE
        }
    }

    private fun buildDiagnosticsContent(): LinearLayout = LinearLayout(service).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(12), dp(6), dp(12), dp(0))
        diagnosticRowViews = diagnosticRows.map { row ->
            val stage = TextView(service).apply {
                text = row.stage
                textSize = 14f
                setTypeface(null, Typeface.BOLD)
                setTextColor(palette.onSurface)
            }
            val status = TextView(service).apply {
                textSize = 19f
                setTypeface(null, Typeface.BOLD)
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(dp(32), dp(32))
            }
            val spinner = ProgressBar(service).apply {
                isIndeterminate = true
                visibility = View.GONE
                layoutParams = LinearLayout.LayoutParams(dp(20), dp(20)).apply { leftMargin = dp(6); rightMargin = dp(6) }
            }
            val detail = TextView(service).apply {
                textSize = 12f
                setTextColor(palette.onSurfaceVariant)
                setPadding(0, dp(2), 0, 0)
            }
            val rowContainer = LinearLayout(service).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(4), dp(6), dp(4), dp(6))
                addView(LinearLayout(service).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    addView(stage, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                    addView(status)
                    addView(spinner)
                })
                addView(detail, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            }
            addView(rowContainer, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(6)
            })
            DiagnosticRowViews(stage, status, spinner, detail)
        }
        // Keep ~16dp breathing room below the last row after removing the footer note.
        addView(
            View(service),
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(com.example.hoverlet.diagnostics.OverlayDiagnosticsPolicy.BOTTOM_SPACING_DP),
            ),
        )
        refreshDiagnosticRows(requireOpen = false)
    }

    fun showResultPanel(state: ResultPanelState) {
        diagnosticsVisible = false
        clearToast()
        clearUndo()
        closeMenu()
        panelHeader = PanelHeader(title = state.title)
        panelBuilder = { buildResultPanel(state) }
        showPanel(buildResultPanel(state)) { ball }
    }

    /**
     * Explicit consent for a clipboard-only capture. The clipboard may contain secrets, so the
     * action is never run on clipboard contents until the user taps Confirm.
     */
    fun showClipboardConsent() {
        diagnosticsVisible = false
        clearToast()
        clearUndo()
        closeMenu()
        val content = buildClipboardConsent()
        panelBuilder = { buildClipboardConsent() }
        showPanel(content) { ball }
    }

    private fun buildClipboardConsent(): View {
        val content = basePanel(service.getString(R.string.clipboard_consent_title)).also { parent ->
            parent.addView(TextView(service).apply {
                text = service.getString(R.string.clipboard_consent_message)
                textSize = 14f
                setTextColor(palette.onSurfaceVariant)
                setPadding(0, dp(8), 0, dp(8))
            })
            val actions = LinearLayout(service).apply { orientation = LinearLayout.HORIZONTAL }
            actions.addView(actionButton(service.getString(R.string.clipboard_use), primary = true) { onClipboardConfirm() })
            actions.addView(actionButton(service.getString(R.string.clipboard_cancel), primary = false) { onClipboardDeny() })
            parent.addView(actions, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        return content
    }

    private fun buildResultPanel(state: ResultPanelState): View {
        val content = LinearLayout(service).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
            background = panelBackground()
        }
        val resultText = TextView(service).apply {
            text = state.text; textSize = 16f; setTextColor(palette.onSurface); setTextIsSelectable(true)
            setPadding(dp(12), dp(12), dp(12), dp(12))
            background = GradientDrawable().apply { setColor(palette.resultBackground); cornerRadius = dp(12).toFloat() }
        }
        val safeHeight = safeBounds().height().coerceAtLeast(dp(48))
        val resultMaxHeight = minOf(dp(240), (safeHeight * .75f).toInt()).coerceAtLeast(dp(48))
        val scroll = object : ScrollView(service) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                super.onMeasure(widthMeasureSpec, View.MeasureSpec.makeMeasureSpec(resultMaxHeight, View.MeasureSpec.AT_MOST))
            }
        }.apply { addView(resultText, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT) }
        content.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        if (!state.statusMessage.isNullOrBlank()) {
            content.addView(TextView(service).apply {
                text = state.statusMessage; textSize = 13f; setTextColor(palette.onSurfaceVariant)
                setPadding(0, dp(6), 0, 0)
            })
        }
        val actions = LinearLayout(service).apply { orientation = LinearLayout.HORIZONTAL }
        actions.addView(actionButton(service.getString(R.string.result_copy), primary = false) {
            if (onResultCopy(state.text)) {
                hidePanel()
                onPanelDismissed()
                closeMenu()
            }
        })
        if (state.allowUse) actions.addView(actionButton(service.getString(R.string.result_use), primary = true) { onResultUse(state.text) })
        content.addView(actions, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        return content
    }

    /** Rebuilds through showPanel so its wrapper, return control, and outside scrim stay consistent. */
    private fun rebuildPanel() {
        val builder = panelBuilder ?: return
        val root = panelView ?: return
        if (panelParams == null) return
        val scrollOffsets = captureScrollOffsets(root)
        val backBuilder = panelBackBuilder
        val header = panelHeader
        val pickerState = replyPickerState
        rebuildingPanel = true
        try {
            panelBuilder = builder
            panelBackBuilder = backBuilder
            panelHeader = header
            val replacement = buildPanelView(builder()) ?: return
            val replacementRoot = replacement.first
            val replacementScroll = replacement.second
            val rootContent = root as? ViewGroup ?: return
            val replacementContent = replacementRoot as? ViewGroup ?: return
            val replacementLayout = replacementRoot.layoutParams as? WindowManager.LayoutParams ?: return
            if (!root.isAttachedToWindow) return
            if (runCatching { windowManager.updateViewLayout(root, replacementLayout) }.isFailure) return
            panelParams = replacementLayout
            replacementRoot.background = bubbleBackground()
            root.background = replacementRoot.background
            root.setPadding(replacementRoot.paddingLeft, replacementRoot.paddingTop, replacementRoot.paddingRight, replacementRoot.paddingBottom)
            rootContent.removeAllViews()
            while (replacementContent.childCount > 0) {
                val child = replacementContent.getChildAt(0)
                replacementContent.removeViewAt(0)
                rootContent.addView(child, child.layoutParams)
            }
            panelScrollView = replacementScroll
            replyPickerState = pickerState
            panelScrollView?.post { restoreScrollOffsets(panelView, scrollOffsets) }
        } finally {
            rebuildingPanel = false
        }
    }

    private fun captureScrollOffsets(root: View): List<Int> {
        val offsets = mutableListOf<Int>()
        fun visit(view: View) {
            if (view is ScrollView) offsets += view.scrollY
            if (view is ViewGroup) for (index in 0 until view.childCount) visit(view.getChildAt(index))
        }
        visit(root)
        return offsets
    }

    private fun restoreScrollOffsets(root: View?, offsets: List<Int>) {
        if (root == null) return
        var index = 0
        fun visit(view: View) {
            if (view is ScrollView) {
                if (index < offsets.size) view.scrollTo(0, offsets[index])
                index++
            }
            if (view is ViewGroup) for (childIndex in 0 until view.childCount) visit(view.getChildAt(childIndex))
        }
        visit(root)
    }

    private fun maxPanelHeight(): Int = (screenHeight * .6f).toInt()

    fun hideResultPanel() { hidePanel() }

    /** Completes a successful one-tap result copy while preserving the feedback toast. */
    fun dismissResultAndMenu() {
        hidePanel()
        onPanelDismissed()
        closeMenu()
    }

    /** Dismisses any open menu or panel (used when generation starts). */
    fun closeAll() { dragHiddenState = null; clearToast(); closeMenu(); hidePanel() }

    // ---------- Generating state: spinner on ball + red Stop below it ----------

    fun setGenerating(generating: Boolean) {
        if (loading == generating) return
        loading = generating
        val view = ball ?: return
        val layout = params ?: return
        val label = ballLabel
        if (generating) {
            clearToast()
            closeMenu()
            hidePanel()
            clearUndo()
            handler.removeCallbacks(fadeRunnable)
            visualBallView?.alpha = buttonOpacity
            ballLabel?.visibility = View.INVISIBLE
            updateBallBackground()
            auraView?.setRunning(true)
            repositionAll()
        } else {
            label?.visibility = View.VISIBLE
            auraView?.setRunning(false)
            updateBallBackground()
            resetFadeTimer()
        }
        runCatching { windowManager.updateViewLayout(view, layout) }
    }

    fun showAuraOutcome(kind: String) {
        val aura = auraView ?: return
        // Cancellation cross-fades the settling shape over the static logo underneath.
        // Success/failure morph back to the original shape before restoring the label.
        if (kind != "cancelled") ballLabel?.visibility = View.INVISIBLE
        aura.showOutcome(kind) {
            if (!loading) ballLabel?.visibility = View.VISIBLE
        }
    }

    private fun clearGenerating() {
        auraView?.setRunning(false)
        ballLabel?.visibility = View.VISIBLE
        loading = false
    }

    // ---------- Lightweight transient overlays: Undo pill and error toast ----------

    fun showUndoPill() {
        clearUndo()
        clearToast()
        val ballParams = params ?: return
        val ballRect = visualBallRect(ballParams)
        val size = ballRect.width
        val pill = TextView(service).apply {
            text = service.getString(R.string.undo_action)
            textSize = 13f
            setTextColor(glassAccent)
            gravity = Gravity.CENTER
            setPadding(dp(14), dp(8), dp(14), dp(8))
            background = overlayPill(palette.surface, glassAccent)
            setOnClickListener { clearUndo(); onUndoRequested() }
        }
        val pillWidth = dp(80)
        val pillHeight = dp(34)
        val placed = (currentPlacement(
            ballRect,
            pillWidth,
            pillHeight,
        ) as? OverlayPlacementResult.Placed)?.placement
        val layout = overlayLayout(pillWidth, pillHeight).apply {
            x = placed?.rect?.left ?: clampX(ballRect.left + size / 2 - pillWidth / 2, pillWidth)
            y = placed?.rect?.top ?: (ballRect.top - pillHeight - dp(8)).coerceAtLeast(dp(4))
        }
        if (runCatching { windowManager.addView(pill, layout) }.isSuccess) {
            undoPill = pill
            undoPillParams = layout
            undoRunnable?.let { handler.removeCallbacks(it) }
            val runnable = undoDismissRunnable
            undoRunnable = runnable
            handler.postDelayed(runnable, UNDO_DURATION_MS)
        }
    }

    private fun clearUndo() {
        undoRunnable?.let { handler.removeCallbacks(it) }
        undoRunnable = null
        undoPill?.let { runCatching { windowManager.removeView(it) } }
        undoPill = null
        undoPillParams = null
    }

    /** Shows a non-blocking hint. Repeating the same message refreshes the timer without stacking. */
    fun showToast(message: String) {
        val existing = toastView?.takeIf { toastTouchable && it.text == message && it.isAttachedToWindow }
        if (existing != null) {
            val layout = toastParams ?: return
            val ballParams = params
            if (ballParams != null) {
                val ballRect = visualBallRect(ballParams)
                val placed = (currentPlacement(
                    ballRect,
                    layout.width,
                    layout.height,
                    avoid = panelAvoidRects(),
                ) as? OverlayPlacementResult.Placed)?.placement
                if (placed != null) {
                    layout.x = placed.rect.left
                    layout.y = placed.rect.top
                    runCatching { windowManager.updateViewLayout(existing, layout) }
                }
            }
            toastRunnable?.let { handler.removeCallbacks(it) }
            val runnable = Runnable { clearToast() }
            toastRunnable = runnable
            handler.postDelayed(runnable, TOAST_DURATION_MS)
            return
        }
        clearToast()
        val ballParams = params ?: return
        val ballRect = visualBallRect(ballParams)
        val size = ballRect.width
        val text = TextView(service).apply {
            isClickable = false
            isFocusable = false
            isFocusableInTouchMode = false
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            text = message
            textSize = 13f
            setTextColor(palette.onSurface)
            gravity = Gravity.CENTER
            setPadding(dp(14), dp(8), dp(14), dp(8))
            background = overlayPill(palette.surface, palette.outline)
            maxLines = 3
        }
        val maxWidth = (screenWidth * .72f).toInt().coerceAtLeast(dp(160))
        val widthSpec = View.MeasureSpec.makeMeasureSpec(maxWidth, View.MeasureSpec.AT_MOST)
        text.measure(widthSpec, View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        val width = (text.measuredWidth + dp(8)).coerceIn(dp(80), maxWidth)
        val height = (text.measuredHeight + dp(8)).coerceAtLeast(dp(34))
        val placed = (currentPlacement(
            ballRect,
            width,
            height,
            avoid = panelAvoidRects(),
        ) as? OverlayPlacementResult.Placed)?.placement
        val layout = overlayLayout(placed?.rect?.width ?: width, placed?.rect?.height ?: height).apply {
            // Hints never intercept touches, never take focus, and never close the keyboard.
            flags = flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
            x = placed?.rect?.left ?: clampX(ballRect.left + size / 2 - width / 2, width)
            y = placed?.rect?.top ?: clampY(
                if (ballRect.top > screenHeight / 2) ballRect.top - height - dp(8) else ballRect.bottom + dp(8),
                height,
            )
        }
        if (runCatching { windowManager.addView(text, layout) }.isSuccess) {
            toastView = text
            toastParams = layout
            toastTouchable = true
            val runnable = Runnable { clearToast() }
            toastRunnable = runnable
            handler.postDelayed(runnable, TOAST_DURATION_MS)
        }
    }

    private fun clearToast() {
        toastRunnable?.let { handler.removeCallbacks(it) }
        toastRunnable = null
        toastView?.let { runCatching { windowManager.removeView(it) } }
        toastView = null; toastParams = null; toastTouchable = false
    }

    private fun panelAvoidRects(): List<OverlayRect> {
        val rects = mutableListOf<OverlayRect>()
        menuParams?.let { p -> rects += OverlayRect(p.x, p.y, p.x + p.width, p.y + p.height) }
        panelParams?.let { p -> rects += OverlayRect(p.x, p.y, p.x + p.width, p.y + p.height) }
        return rects
    }

    private fun overlayPill(fill: Int, stroke: Int) = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = dp(18).toFloat()
        setColor(fill)
        setStroke(dp(1), stroke)
    }

    // ---------- Ball ----------

    private fun resetFadeTimer() {
        handler.removeCallbacks(fadeRunnable)
        if (!loading) {
            visualBallView?.alpha = buttonOpacity
            updateBallBackground()
        }
        if (ball != null && !loading) handler.postDelayed(fadeRunnable, FADE_DELAY_MS)
    }
    private fun currentPlacement(
        ball: OverlayRect,
        width: Int,
        desiredHeight: Int,
        rootBounds: OverlayRect = screenBounds(),
        avoid: List<OverlayRect> = emptyList(),
    ): OverlayPlacementResult {
        val ime = currentImeBounds()
        val safe = safeBounds()
        val safeRect = OverlayRect(safe.left, safe.top, safe.right, safe.bottom)
        val systemInsets = OverlayInsets((safeRect.left - rootBounds.left).coerceAtLeast(0), (safeRect.top - rootBounds.top).coerceAtLeast(0), (rootBounds.right - safeRect.right).coerceAtLeast(0), (rootBounds.bottom - safeRect.bottom).coerceAtLeast(0))
        return OverlayPlacementEngine.place(
            OverlayAreaInput(
                screenBounds = rootBounds,
                rootBounds = rootBounds,
                systemBars = systemInsets,
                // safeBounds() already excludes the keyboard; passing imeBounds too would subtract it twice.
                imeBounds = null,
                ball = ball,
                desiredWidth = width,
                desiredHeight = desiredHeight,
                margin = dp(6),
                maxHeight = (safe.height() * MENU_MAX_HEIGHT_FRACTION).toInt(),
                avoidRects = avoid,
            ),
        )
    }

    private fun screenBounds() = OverlayRect(0, 0, screenWidth, screenHeight)

    private fun currentImeBounds(): OverlayRect? {
        if (android.os.Build.VERSION.SDK_INT < 30) return null
        val insets = runCatching { windowManager.currentWindowMetrics.windowInsets.getInsets(android.view.WindowInsets.Type.ime()) }.getOrNull() ?: return null
        if (insets.bottom <= 0) return null
        return OverlayRect(0, (screenHeight - insets.bottom).coerceAtLeast(0), screenWidth, screenHeight)
    }

    /** Recomputes every attached overlay surface after IME, rotation, or display changes. */
    fun repositionAll(rebuildSurfaces: Boolean = true) {
        screenWidth = service.resources.displayMetrics.widthPixels
        screenHeight = service.resources.displayMetrics.heightPixels
        val layout = params
        val view = ball
        if (layout != null && view != null) {
            // Layout-derived position before any clamping, so a ball placed in the lower screen is
            // still recognized as pre-IME when the keyboard pushes safeBounds up.
            val rawVisual = unclampedVisualBallPosition(layout)
            val visible = visualBallRect(layout)
            val size = visualBallSizePx.takeIf { it > 0 } ?: layout.width
            val ime = currentImeBounds()
            val displayedPosition = if (ime != null) {
                if (preImeBallVisualPosition == null && rawVisual.second + size > ime.top) {
                    preImeBallVisualPosition = rawVisual
                }
                BallGeometry.visualPositionAvoidingIme(
                    visualX = visible.left,
                    visualY = visible.top,
                    visualSize = size,
                    imeTop = ime.top,
                    safeTop = safeBounds().top,
                    safeBottom = safeBounds().bottom,
                    gap = dp(8),
                )
            } else {
                preImeBallVisualPosition?.let { prior ->
                    val restore = if (dragging) visible.left to visible.top
                    else BallGeometry.positionAfterIme(prior, explicitImeRestorePosition)
                    preImeBallVisualPosition = null
                    explicitImeRestorePosition = null
                    restore
                } ?: (visible.left to visible.top)
            }
            val newOrigin = clampBallWindow(displayedPosition.first, displayedPosition.second, size, layout.width)
            layout.x = newOrigin.first
            layout.y = newOrigin.second
            runCatching { windowManager.updateViewLayout(view, layout) }
            repositionFloatingViews()
        }
        repositionOpenSurfacesInPlace()
        if (rebuildSurfaces) {
            if (menuView != null) rebuildMenuInPlace()
            if (panelView != null) rebuildPanel()
        }
    }

    /** Re-places the open menu/panel window and re-measures its scroll body without recreating it. */
    private fun repositionOpenSurfacesInPlace() {
        val ballParams = params
        val ballRect = ballParams?.let(::visualBallRect)
        menuView?.let { view ->
            val layout = menuParams ?: return@let
            val targetWidth = layout.width
            val maxH = (safeBounds().height() * MENU_MAX_HEIGHT_FRACTION).toInt().coerceAtLeast(dp(96))
            val newHeight = measureMenuHeight(targetWidth, maxH)
            val placed = ballRect?.let {
                (currentPlacement(it, targetWidth, newHeight) as? OverlayPlacementResult.Placed)?.placement
            }
            if (placed != null) {
                layout.x = placed.rect.left
                layout.y = placed.rect.top
                layout.width = placed.rect.width
                layout.height = placed.rect.height
                runCatching { windowManager.updateViewLayout(view, layout) }
                (view as? ScrollView)?.let { scroll ->
                    scroll.layoutParams = scroll.layoutParams?.apply { height = placed.rect.height.let { minOf(it, newHeight) } }
                    scroll.requestLayout()
                }
            }
        }
        panelView?.let { view ->
            val layout = panelParams ?: return@let
            val content = panelBuilder?.invoke()
            if (content == null) {
                val placed = ballRect?.let { (currentPlacement(it, layout.width, layout.height) as? OverlayPlacementResult.Placed)?.placement }
                if (placed != null) {
                    layout.x = placed.rect.left
                    layout.y = placed.rect.top
                    runCatching { windowManager.updateViewLayout(view, layout) }
                }
                return@let
            }
            val update = computePanelLayout(content, layout.width, keepHeader = true)
            if (update != null) {
                layout.x = update.rect.left
                layout.y = update.rect.top
                layout.width = update.rect.width
                layout.height = update.rect.height
                runCatching { windowManager.updateViewLayout(view, layout) }
                panelScrollView?.let { scroll ->
                    scroll.layoutParams = scroll.layoutParams?.apply { height = update.scrollHeight }
                    scroll.requestLayout()
                }
            }
        }
        repositionFloatingViews()
        renderedImeBottom = currentImeBounds()?.top ?: Int.MIN_VALUE
    }

    /** Re-measures the existing menu/panel scroll bodies after the keyboard toggles. */
    private fun relayoutScrollInPlace() {
        repositionOpenSurfacesInPlace()
    }

    private fun measureMenuHeight(width: Int, maxHeight: Int): Int {
        val content = buildMenuContent(width) ?: return maxHeight
        return content.measuredHeight.coerceAtMost(maxHeight)
    }

    private fun safeBounds(): android.graphics.Rect {
        val bounds = android.graphics.Rect(0, 0, screenWidth, screenHeight)
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            runCatching {
                val metrics = windowManager.currentWindowMetrics
                val systemAndIme = android.view.WindowInsets.Type.systemBars() or android.view.WindowInsets.Type.ime()
                val inset = metrics.windowInsets.getInsets(systemAndIme)
                bounds.set(metrics.bounds)
                bounds.inset(inset.left, inset.top, inset.right, inset.bottom)
            }
        }
        return bounds
    }

    private fun clampX(x: Int, size: Int): Int {
        val bounds = safeBounds()
        return x.coerceIn(bounds.left, (bounds.right - size).coerceAtLeast(bounds.left))
    }

    private fun clampY(y: Int, size: Int): Int {
        val bounds = safeBounds()
        return y.coerceIn(bounds.top, (bounds.bottom - size).coerceAtLeast(bounds.top))
    }

    /** Adds a non-interactive 6dp paint margin around the original ball window. */
    private fun auraWindowSize(baseTouchSize: Int): Int = baseTouchSize + dp(12)

    private fun clampBallWindow(visualX: Int, visualY: Int, visualSize: Int, touchSize: Int): Pair<Int, Int> {
        val bounds = safeBounds()
        return BallGeometry.windowOriginForVisual(
            visualX, visualY, visualSize, touchSize,
            bounds.left, bounds.top, bounds.right, bounds.bottom,
        )
    }

    /** Visual ball position derived from the window layout, before safe-bounds or IME clamping. */
    private fun unclampedVisualBallPosition(ballParams: WindowManager.LayoutParams): Pair<Int, Int> {
        val visualSize = visualBallSizePx.takeIf { it > 0 } ?: ballParams.width
        return BallGeometry.visualPositionForWindow(ballParams.x, ballParams.y, visualSize, ballParams.width)
    }

    private fun visualBallRect(ballParams: WindowManager.LayoutParams): OverlayRect {
        val visualSize = visualBallSizePx.takeIf { it > 0 } ?: ballParams.width
        val touchSize = ballParams.width
        val (left, top) = BallGeometry.visualPositionForWindow(ballParams.x, ballParams.y, visualSize, touchSize)
        val bounds = safeBounds()
        val visibleLeft = left.coerceIn(bounds.left, (bounds.right - visualSize).coerceAtLeast(bounds.left))
        val visibleTop = top.coerceIn(bounds.top, (bounds.bottom - visualSize).coerceAtLeast(bounds.top))
        return OverlayRect(visibleLeft, visibleTop, visibleLeft + visualSize, visibleTop + visualSize)
    }

    /** Hide current surfaces without notifying runtime close/dismiss callbacks during a drag. */
    private fun hideOverlayForDrag(): HiddenOverlayState {
        val saved = HiddenOverlayState(
            menuWasOpen = menuView != null,
            panelWasOpen = panelView != null,
            panelBuilder = panelBuilder,
            panelBackBuilder = panelBackBuilder,
            panelHeader = panelHeader,
            panelScrollOffsets = panelView?.let(::captureScrollOffsets).orEmpty(),
        )
        menuView?.let { runCatching { windowManager.removeView(it) } }
        scrimView?.let { runCatching { windowManager.removeView(it) } }
        panelView?.let { runCatching { windowManager.removeView(it) } }
        panelScrimView?.let { runCatching { windowManager.removeView(it) } }
        menuView = null
        menuParams = null
        scrimView = null
        panelView = null
        panelParams = null
        panelScrimView = null
        panelScrollView = null
        dragHiddenState = saved
        return saved
    }

    private fun restoreOverlayAfterDrag() {
        val saved = dragHiddenState ?: return
        dragHiddenState = null
        if (ball == null || loading) return
        panelBuilder = saved.panelBuilder
        panelBackBuilder = saved.panelBackBuilder
        panelHeader = saved.panelHeader
        if (saved.menuWasOpen) toggleMenu(notifyOpen = false)
        if (saved.panelWasOpen) saved.panelBuilder?.invoke()?.let { content ->
            showPanel(content) { ball }
            panelScrollView?.post { restoreScrollOffsets(panelView, saved.panelScrollOffsets) }
        }
        if (diagnosticsVisible && panelView != null) onPanelRestored()
    }

    private fun onBallTouch(view: View, event: MotionEvent): Boolean {
        val layout = params ?: return true
        resetFadeTimer()
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                preImeBallVisualPosition = null
                explicitImeRestorePosition = null
                downX = event.rawX; downY = event.rawY; startX = layout.x; startY = layout.y; dragging = false
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = event.rawX - downX; val dy = event.rawY - downY
                if (!dragging && (abs(dx) > touchSlopPx || abs(dy) > touchSlopPx)) {
                    dragging = true
                    dragHiddenState = hideOverlayForDrag()
                }
                if (dragging) {
                    val visualSize = visualBallSizePx.takeIf { it > 0 } ?: view.width
                    val desiredWindowX = (startX + dx).toInt()
                    val desiredWindowY = (startY + dy).toInt()
                    val desiredVisualX = desiredWindowX + (view.width - visualSize) / 2
                    val desiredVisualY = desiredWindowY + (view.height - visualSize) / 2
                    val touchOrigin = clampBallWindow(desiredVisualX, desiredVisualY, visualSize, view.width)
                    layout.x = touchOrigin.first
                    layout.y = touchOrigin.second
                    runCatching { windowManager.updateViewLayout(view, layout) }
                    repositionFloatingViews()
                }
                return true
            }
            MotionEvent.ACTION_UP -> {
                if (!dragging) {
                    if (loading) onGenerationCancel() else {
                        view.animate().scaleX(1.06f).scaleY(1.06f).setDuration(75L).withEndAction {
                            view.animate().scaleX(1f).scaleY(1f).setDuration(75L).start()
                        }.start()
                        toggleMenu()
                    }
                } else {
                    // Snap to the nearest screen edge and remember the position.
                    val visualSize = visualBallSizePx.takeIf { it > 0 } ?: view.width
                    val edgeVisibleX = if (layout.x < screenWidth / 2) safeBounds().left else safeBounds().right - visualSize
                    val visualY = visualBallRect(layout).top
                    val touchOrigin = clampBallWindow(edgeVisibleX, visualY, visualSize, view.width)
                    layout.x = touchOrigin.first
                    layout.y = touchOrigin.second
                    runCatching { windowManager.updateViewLayout(view, layout) }
                    val visual = visualBallRect(layout)
                    preImeBallVisualPosition = null
                    onPositionSaved(visual.left, visual.top)
                    repositionFloatingViews()
                }
                dragging = false
                restoreOverlayAfterDrag()
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                if (dragging) {
                    val visualSize = visualBallSizePx.takeIf { it > 0 } ?: view.width
                    val originalVisual = BallGeometry.visualPositionForWindow(startX, startY, visualSize, view.width)
                    val clampedOrigin = clampBallWindow(originalVisual.first, originalVisual.second, visualSize, view.width)
                    layout.x = clampedOrigin.first
                    layout.y = clampedOrigin.second
                    runCatching { windowManager.updateViewLayout(view, layout) }
                    repositionFloatingViews()
                }
                dragging = false
                restoreOverlayAfterDrag()
                resetFadeTimer()
            }
        }
        return true
    }

    /** Keeps stop/undo/toast anchored to the ball while it is dragged or moved. */
    private fun repositionFloatingViews() {
        val ballParams = params ?: return
        val ballRect = visualBallRect(ballParams)
        val size = ballRect.width
        undoPill?.let { pill ->
            val pillParams = undoPillParams
            if (pillParams != null) {
                pillParams.x = clampX(ballRect.left + size / 2 - pillParams.width / 2, pillParams.width)
                pillParams.y = (ballRect.top - pillParams.height - dp(8)).coerceAtLeast(dp(4))
                runCatching { windowManager.updateViewLayout(pill, pillParams) }
            }
        }
        toastView?.let { toast ->
            val toastLayout = toastParams
            if (toastLayout != null) {
                val placed = (currentPlacement(ballRect, toastLayout.width, toastLayout.height, avoid = panelAvoidRects())
                    as? OverlayPlacementResult.Placed)?.placement
                if (placed != null) {
                    toastLayout.x = placed.rect.left
                    toastLayout.y = placed.rect.top
                } else {
                    toastLayout.x = clampX(ballRect.left + size / 2 - toastLayout.width / 2, toastLayout.width)
                    toastLayout.y = clampY(
                        if (ballRect.top > screenHeight / 2) ballRect.top - toastLayout.height - dp(8)
                        else ballRect.bottom + dp(8),
                        toastLayout.height,
                    )
                }
                runCatching { windowManager.updateViewLayout(toast, toastLayout) }
            }
        }
    }

    /** Rebuilds the open menu in place, keeping it visible and repositioned for the ball. */
    private fun rebuildMenuInPlace() {
        val oldMenu = menuView ?: return
        val oldParams = menuParams ?: return
        if (replyDragActive || menuTouchActive || replyPressOwnsGesture) {
            // Never replace children under an active finger: that would cancel the drag/click stream.
            menuRebuildPending = true
            return
        }
        menuRebuildPending = false
        val oldScrollY = (oldMenu as? ScrollView)?.scrollY ?: 0
        val content = buildMenuContent(oldParams.width) ?: return
        val ballParams = params
        val width = content.measuredWidth.coerceAtLeast(dp(1))
        val placement = ballParams?.let {
            val ballRect = visualBallRect(it)
            (currentPlacement(ballRect, width, content.measuredHeight) as? OverlayPlacementResult.Placed)?.placement
        }
        oldParams.width = placement?.rect?.width ?: width
        oldParams.height = placement?.rect?.height ?: content.measuredHeight.coerceAtMost((safeBounds().height() * MENU_MAX_HEIGHT_FRACTION).toInt())
        if (placement != null) {
            oldParams.x = placement.rect.left
            oldParams.y = placement.rect.top
        } else if (ballParams != null) {
            oldParams.x = menuX(ballParams, width)
            oldParams.y = clampY(visualBallRect(ballParams).top.coerceAtLeast(dp(24)), content.measuredHeight)
        }
        if (runCatching { windowManager.updateViewLayout(oldMenu, oldParams) }.isFailure) return
        if (oldMenu is ViewGroup && content is ViewGroup) {
            oldMenu.removeAllViews()
            while (content.childCount > 0) {
                val child = content.getChildAt(0)
                content.removeViewAt(0)
                oldMenu.addView(child, child.layoutParams)
            }
        }
        oldMenu.layoutParams = oldParams
        menuView = oldMenu
        menuParams = oldParams
        oldMenu.post { (oldMenu as? ScrollView)?.scrollTo(0, oldScrollY) }
    }

    private fun toggleMenu(notifyOpen: Boolean = true) {
        resetFadeTimer()
        if (panelView != null) {
            val hadMenu = menuView != null
            hidePanel()
            if (hadMenu) closeMenu() else onPanelDismissed()
            return
        }
        if (menuView != null) { closeMenu(); return }
        if (loading) return
        if (notifyOpen) onMenuOpen()
        val ballParams = params ?: return
        val naturalWidth = menuNaturalWidth()
        val content = buildMenuContent(naturalWidth) ?: return
        val menuWidth = naturalWidth.coerceAtLeast(dp(152))
        val menuHeight = content.measuredHeight
        val ballRect = visualBallRect(ballParams)
        val placement = (currentPlacement(ballRect, menuWidth, menuHeight) as? OverlayPlacementResult.Placed)?.placement
        val menuLayout = overlayLayout(
            placement?.rect?.width ?: menuWidth,
            placement?.rect?.height ?: menuHeight,
        ).apply {
            x = placement?.rect?.left ?: menuX(ballParams, menuWidth)
            y = placement?.rect?.top ?: clampY(ballRect.top.coerceAtLeast(dp(24)), menuHeight)
        }
        val scrim = View(service).apply {
            setBackgroundColor(Color.TRANSPARENT)
            setOnClickListener { hidePanel(); closeMenu() }
        }
        val scrimLayout = overlayLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT)
        if (!runCatching { windowManager.addView(scrim, scrimLayout) }.isSuccess) return
        if (!runCatching { windowManager.addView(content, menuLayout) }.isSuccess) { runCatching { windowManager.removeView(scrim) }; return }
        animateIn(content)
        scrimView = scrim; menuView = content; menuParams = menuLayout
        bringBallToFront()
    }

    private fun menuNaturalWidth(): Int {
        val items = menuItems
        if (items.isEmpty()) return dp(200)
        val bounds = safeBounds()
        val availableWidth = (bounds.width() - dp(16)).coerceAtLeast(dp(1))
        val naturalWidth = items.maxOf { item ->
            val drawnLabel = if (item.id == ActionId.GENERATE_REPLY.serialized) (menuReplyLabel ?: item.label) else item.label
            val label = TextView(service).apply { text = drawnLabel; textSize = 15f }
            label.paint.measureText(drawnLabel).toInt() + dp(14 + 20 + 8 + 12 + if (item.hasParameter) 48 else 0)
        }.coerceAtMost((availableWidth - dp(12)).coerceAtLeast(dp(96)))
        return (naturalWidth + dp(12)).coerceAtMost(availableWidth)
    }

    /**
     * Builds the scrollable menu body without attaching it to the window. Only this body scrolls;
     * the menu window height is capped at [MENU_MAX_HEIGHT_FRACTION] of the safe area.
     */
    private fun buildMenuContent(width: Int = menuNaturalWidth()): View? {
        val items = menuItems
        if (items.isEmpty()) return null
        val bounds = safeBounds()
        val availableWidth = (bounds.width() - dp(16)).coerceAtLeast(dp(1))
        val menuWidth = width.coerceIn(dp(120), availableWidth)
        val content = LinearLayout(service).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(6), dp(6), dp(6), dp(6))
        }
        items.forEach { item ->
            val row = LinearLayout(service).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = pressedRowBackground()
            }
            val main = LinearLayout(service).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(48)
                setPadding(dp(14), 0, dp(8), 0)
                addView(ImageView(service).apply {
                    setImageResource(item.iconRes)
                    imageTintList = android.content.res.ColorStateList.valueOf(palette.onSurface)
                }, LinearLayout.LayoutParams(dp(20), dp(20)))
                val drawnLabel = if (item.id == ActionId.GENERATE_REPLY.serialized) (menuReplyLabel ?: item.label) else item.label
                addView(TextView(service).apply {
                    text = drawnLabel
                    textSize = 15f
                    setTextColor(palette.onSurface)
                    gravity = Gravity.CENTER_VERTICAL
                    maxWidth = menuWidth - dp(if (item.hasParameter) 96 else 64)
                    maxLines = 2
                    ellipsize = android.text.TextUtils.TruncateAt.END
                    setPadding(dp(8), dp(6), dp(4), dp(6))
                }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                if (item.id == ActionId.GENERATE_REPLY.serialized) {
                    setOnTouchListener { touched, event ->
                        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                            touched.parent?.requestDisallowInterceptTouchEvent(true)
                        }
                        handleReplyRowTouch(event)
                    }
                } else if (item.id == ActionId.TRANSLATE.serialized) {
                    setOnTouchListener { touched, event ->
                        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                            touched.parent?.requestDisallowInterceptTouchEvent(true)
                        }
                        handleTranslateRowTouch(event)
                    }
                } else {
                    setOnClickListener { resetFadeTimer(); onMenuAction(item.id, false); closeMenu() }
                }
            }
            val mainParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            fun parameterArrow(): View = FrameLayout(service).apply {
                background = pressedRowBackground()
                contentDescription = service.getString(R.string.action_parameters)
                addView(ImageView(service).apply {
                    setImageResource(R.drawable.ic_chevron_right_thin)
                    imageTintList = android.content.res.ColorStateList.valueOf(glassAccent)
                }, FrameLayout.LayoutParams(dp(16), dp(16), Gravity.CENTER))
                setOnClickListener { resetFadeTimer(); onMenuAction(item.id, true) }
            }
            row.addView(main, mainParams)
            if (item.hasParameter) row.addView(parameterArrow(), LinearLayout.LayoutParams(dp(48), dp(48)))
            content.addView(row, LinearLayout.LayoutParams(menuWidth - dp(12).coerceAtLeast(0), ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        View(service).apply {
            setBackgroundColor(palette.outline and 0x33FFFFFF)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }.also { content.addView(it, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)).apply { topMargin = dp(8); bottomMargin = dp(6) }) }
        val auxiliaries = LinearLayout(service).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), 0, dp(4), 0)
        }
        fun auxiliary(icon: Int, label: String, enabled: Boolean, count: Int?, onClick: () -> Unit): View = FrameLayout(service).apply {
            isEnabled = enabled
            alpha = if (enabled) 1f else 0.38f
            contentDescription = if (count != null && count > 0) "$label, $count" else label
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
            val iconView = ImageView(service).apply {
                setImageResource(icon)
                imageTintList = android.content.res.ColorStateList.valueOf(palette.onSurfaceVariant)
                contentDescription = null
            }
            addView(iconView, FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER))
            if (count != null && count > 0) addView(TextView(service).apply {
                text = count.toString(); textSize = 10f; setTextColor(palette.onSurface); gravity = Gravity.CENTER
            }, FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER).apply { leftMargin = dp(22); topMargin = dp(18) })
            setOnClickListener { if (enabled) onClick() }
            setOnLongClickListener { showToast(label); true }
        }
        auxiliaries.addView(auxiliary(android.R.drawable.ic_menu_revert, service.getString(R.string.undo_action), undoCount > 0, undoCount.takeIf { it > 0 }, onUndoRequested), LinearLayout.LayoutParams(0, dp(48), 1f))
        auxiliaries.addView(View(service), LinearLayout.LayoutParams(dp(12), dp(48)))
        auxiliaries.addView(auxiliary(R.drawable.ic_power, service.getString(R.string.stop_assistant), true, null, onStopRequested), LinearLayout.LayoutParams(0, dp(48), 1f))
        content.addView(auxiliaries, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48)))
        val safeHeight = (safeBounds().height() * MENU_MAX_HEIGHT_FRACTION).toInt().coerceAtLeast(dp(160))
        val wrapped = object : ScrollView(service) {
            override fun onTouchEvent(ev: MotionEvent): Boolean {
                if (replyPressOwnsGesture || replyDragActive) return true
                return super.onTouchEvent(ev)
            }

            override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
                // While a Reply press/drag owns the gesture the list must not scroll or steal MOVEs.
                if (replyPressOwnsGesture || replyDragActive) return false
                return super.onInterceptTouchEvent(ev)
            }
        }.apply {
            isFillViewport = false
            isVerticalFadingEdgeEnabled = true
            setFadingEdgeLength(dp(14))
            overScrollMode = View.OVER_SCROLL_NEVER
            background = panelBackground()
            elevation = dp(12).toFloat()
            addView(content, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        wrapped.measure(
            View.MeasureSpec.makeMeasureSpec(menuWidth, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(safeHeight, View.MeasureSpec.AT_MOST),
        )
        return wrapped
    }

    private fun pressedRowBackground() = android.graphics.drawable.StateListDrawable().apply {
        addState(intArrayOf(android.R.attr.state_pressed), GradientDrawable().apply {
            cornerRadius = dp(14).toFloat(); setColor(palette.surfaceVariant)
        })
        addState(intArrayOf(), GradientDrawable().apply {
            cornerRadius = dp(14).toFloat(); setColor(Color.TRANSPARENT)
        })
    }

    private fun menuOpensRight(width: Int): Boolean {
        val ballParams = params ?: return true
        val bounds = safeBounds()
        val ballRect = visualBallRect(ballParams)
        val gap = dp(6)
        val rightSpace = bounds.right - ballRect.right
        val leftSpace = ballRect.left - bounds.left
        return when {
            rightSpace >= width + gap + dp(4) -> true
            leftSpace >= width + gap + dp(4) -> false
            else -> ballRect.left + ballRect.width / 2 < bounds.left + bounds.width() / 2
        }
    }

    /** Position toward the side selected for the arrow and clamp within safe display bounds. */
    private fun menuX(ballParams: WindowManager.LayoutParams, width: Int = dp(MENU_WIDTH_DP)): Int {
        val gap = dp(6)
        val ballRect = visualBallRect(ballParams)
        val right = menuOpensRight(width)
        val preferred = if (right) ballRect.right + gap else ballRect.left - width - gap
        val bounds = safeBounds()
        val minX = bounds.left + dp(4)
        val maxX = (bounds.right - width - dp(4)).coerceAtLeast(minX)
        return preferred.coerceIn(minX, maxX)
    }

    /** Keeps the persistent ball touch target above modal overlay surfaces. */
    private fun bringBallToFront() {
        val view = ball ?: return
        val layout = params ?: return
        if (!view.isAttachedToWindow) return
        if (runCatching { windowManager.removeViewImmediate(view) }.isFailure) return
        if (runCatching { windowManager.addView(view, layout) }.isSuccess) resetFadeTimer()
    }

    private fun closeMenu() {
        if (dragHiddenState != null) dragHiddenState = null
        if (translateDragActive) cancelTranslateDrag()
        replyDragTutorialPending = false
        menuTouchActive = false
        replyPressOwnsGesture = false
        menuRebuildPending = false
        clearToast()
        if (replyDragActive) abortReplyDrag()
        val wasOpen = menuView != null
        menuView?.let { runCatching { windowManager.removeView(it) } }
        scrimView?.let { runCatching { windowManager.removeView(it) } }
        menuView = null; scrimView = null; menuParams = null
        if (wasOpen) onMenuClosed()
    }

    /** Re-opens the anchored main menu after a parameter picker closes without refreshing it. */
    fun openMainMenu() {
        if (menuView != null || loading) return
        val wasPanelOpen = panelView != null
        if (wasPanelOpen) {
            // hidePanel notifies listeners; suppress dismissal cleanup for an in-overlay return.
            rebuildingPanel = true
            hidePanel()
            rebuildingPanel = false
        }
        toggleMenu(notifyOpen = false)
    }

    /** Sets the Reply row label (for example "Reply · Auto") reflecting the active temporary/default style. */
    fun setReplyActionLabel(label: String) {
        val next = label.trim().takeIf { it.isNotEmpty() } ?: return
        if (next == menuReplyLabel) return
        menuReplyLabel = next
        // Updated before the menu is attached (refreshMenuForScene builds the label first), so
        // no rebuild of an already-open menu is needed here.
        if (menuView != null && !replyDragActive && !menuTouchActive && !replyPressOwnsGesture) rebuildMenuInPlace()
    }

    /** Supplies message bounds captured once for the active reply drag gesture. */
    fun setReplyTargets(targets: List<TargetCandidate>) {
        if (!replyDragActive) return
        replyDragTargetsReceived = true
        replyTargetBounds.clear()
        targets.forEach { replyTargetBounds[it.id] = it.bounds }
        replySelector = TargetSelector(targets, snapPaddingPx = dp(28), hysteresisPx = dp(12))
        val point = TargetPoint(replyDragLastX.toInt(), replyDragLastY.toInt())
        val selection = replySelector?.select(point)
        if (replyDragPendingRelease) {
            finalizeReplyDrag(selection?.targetId)
            return
        }
        updateReplyDragVisual(point, selection)
    }

    private fun handleTranslateRowTouch(event: MotionEvent): Boolean {
        return when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                resetFadeTimer()
                translatePressOwnsGesture = true
                translateDragActive = false
                translateDragDownX = event.rawX
                translateDragDownY = event.rawY
                translateDragLastX = event.rawX
                translateDragLastY = event.rawY
                translateWordTargetsReceived = false
                translateWordPendingRelease = false
                translateWordCurrentTargetId = null
                translateWordSelector = null
                translateWordBounds.clear()
                true
            }
            MotionEvent.ACTION_MOVE -> {
                translateDragLastX = event.rawX
                translateDragLastY = event.rawY
                if (!translateDragActive) {
                    val dx = event.rawX - translateDragDownX
                    val dy = event.rawY - translateDragDownY
                    if (dx * dx + dy * dy <= touchSlopPx * touchSlopPx) return true
                    translateDragActive = true
                    menuView?.animate()?.cancel()
                    menuView?.alpha = 0f
                    scrimView?.visibility = View.INVISIBLE
                    showMagneticCursor()
                    onTranslateDragStart(translateSelectionMode)
                }
                val point = TargetPoint(event.rawX.toInt(), event.rawY.toInt())
                updateTranslateWordVisual(point, translateWordSelector?.select(point))
                true
            }
            MotionEvent.ACTION_UP -> {
                translateDragLastX = event.rawX
                translateDragLastY = event.rawY
                translatePressOwnsGesture = false
                if (!translateDragActive) {
                    resetFadeTimer()
                    onMenuAction(ActionId.TRANSLATE.serialized, false)
                    if (!tutorialRegionTranslateSeen && tutorialView == null) showGestureTutorial("translate_drag")
                    flushPendingMenuRebuild()
                    return true
                }
                if (!translateWordTargetsReceived) {
                    translateWordPendingRelease = true
                    return true
                }
                val targetId = translateWordSelector?.select(TargetPoint(event.rawX.toInt(), event.rawY.toInt()))?.targetId
                finalizeTranslateDrag(targetId)
                true
            }
            MotionEvent.ACTION_CANCEL -> {
                translatePressOwnsGesture = false
                cancelTranslateDrag()
                true
            }
            else -> true
        }
    }

    private fun updateTranslateWordVisual(point: TargetPoint, selection: com.example.hoverlet.accessibility.TargetSelection?) {
        val cursor = magneticCursor ?: return
        cursor.updatePointer(point.x.toFloat(), point.y.toFloat())
        val targetId = selection?.targetId
        val changed = targetId != translateWordCurrentTargetId
        translateWordCurrentTargetId = targetId
        val bounds = translateWordBounds[targetId]
        cursor.setTarget(bounds?.let { android.graphics.RectF(it.left.toFloat(), it.top.toFloat(), it.right.toFloat(), it.bottom.toFloat()) }, changed && targetId != null)
        if (changed) {
            if (targetId != null && onTranslateDragTargetChanged(targetId)) {
                showToast(service.getString(R.string.translate_word_chinese_unavailable))
            } else clearToast()
            if (targetId != null) (ball ?: cursor).performHapticFeedback(android.view.HapticFeedbackConstants.CONTEXT_CLICK)
        }
    }

    private fun finalizeTranslateDrag(targetId: Int?) {
        if (!translateDragActive) return
        translateDragActive = false
        translateWordPendingRelease = false
        removeMagneticCursor()
        translateWordSelector = null
        translateWordTargetsReceived = false
        translateWordCurrentTargetId = null
        translateWordBounds.clear()
        onTranslateDragSelected(targetId)
        closeMenu()
    }

    private fun cancelTranslateDrag() {
        val wasDragging = translateDragActive
        translateDragActive = false
        translateWordPendingRelease = false
        translateWordTargetsReceived = false
        translateWordSelector = null
        translateWordCurrentTargetId = null
        translateWordBounds.clear()
        removeMagneticCursor()
        if (wasDragging) {
            clearToast()
            menuView?.alpha = 1f
            scrimView?.visibility = View.VISIBLE
            onTranslateDragCancel()
        }
    }

    private fun handleReplyRowTouch(event: MotionEvent): Boolean {
        return when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                resetFadeTimer()
                menuTouchActive = true
                replyPressOwnsGesture = true
                clearToast()
                replyDragDownX = event.rawX
                replyDragDownY = event.rawY
                replyDragLastX = event.rawX
                replyDragLastY = event.rawY
                replyDragActive = false
                replyDragTutorialPending = false
                replyDragTargetsReceived = false
                replyDragPendingRelease = false
                replySelector = null
                replyDragCurrentTargetId = null
                replyTargetBounds.clear()
                true
            }
            MotionEvent.ACTION_MOVE -> {
                replyDragLastX = event.rawX
                replyDragLastY = event.rawY
                if (replyDragTutorialPending) return true
                if (!replyDragActive) {
                    val dx = event.rawX - replyDragDownX
                    val dy = event.rawY - replyDragDownY
                    if (dx * dx + dy * dy <= touchSlopPx * touchSlopPx) return true
                    // Motion past Touch Slop immediately becomes the drag gesture; never wait for a long press.
                    beginReplyDrag()
                }
                val point = TargetPoint(event.rawX.toInt(), event.rawY.toInt())
                val selection = replySelector?.select(point)
                updateReplyDragVisual(point, selection)
                true
            }
            MotionEvent.ACTION_UP -> {
                menuTouchActive = false
                replyPressOwnsGesture = false
                replyDragLastX = event.rawX
                replyDragLastY = event.rawY
                if (replyDragTutorialPending) {
                    replyDragTutorialPending = false
                    return true
                }
                if (!replyDragActive) {
                    resetFadeTimer()
                    // Keep the menu open so the user can drag right away; the tap only shows the hint.
                    onMenuAction(ActionId.GENERATE_REPLY.serialized, false)
                    if (!tutorialReplySeen && tutorialView == null) {
                        // First use: lightweight hint already shown; add a short (~2.5 s) native drag illustration.
                        showGestureTutorial("reply")
                    }
                    flushPendingMenuRebuild()
                    return true
                }
                val point = TargetPoint(event.rawX.toInt(), event.rawY.toInt())
                val selection = replySelector?.select(point)
                if (!replyDragTargetsReceived) {
                    replyDragPendingRelease = true
                    updateReplyDragVisual(point, null)
                } else {
                    finalizeReplyDrag(selection?.targetId)
                }
                flushPendingMenuRebuild()
                true
            }
            MotionEvent.ACTION_CANCEL -> {
                menuTouchActive = false
                replyPressOwnsGesture = false
                replyDragTutorialPending = false
                if (replyDragActive) abortReplyDrag()
                flushPendingMenuRebuild()
                true
            }
            else -> replyDragActive
        }
    }

    private fun flushPendingMenuRebuild() {
        if (!menuRebuildPending || menuTouchActive || replyDragActive || replyPressOwnsGesture) return
        if (menuView != null) rebuildMenuInPlace()
    }

    private fun beginReplyDrag() {
        clearToast()
        menuView?.animate()?.cancel()
        menuTouchActive = false
        replyDragActive = true
        replyDragTargetsReceived = false
        replyDragPendingRelease = false
        replyDragCurrentTargetId = null
        replySelector = null
        menuView?.alpha = 0f
        scrimView?.visibility = View.INVISIBLE
        showMagneticCursor()
        onReplyDragStart()
    }

    private fun updateReplyDragVisual(point: TargetPoint, selection: com.example.hoverlet.accessibility.TargetSelection?) {
        val cursor = magneticCursor ?: return
        cursor.updatePointer(point.x.toFloat(), point.y.toFloat())
        val targetId = selection?.targetId
        val targetChanged = selection?.changed == true && targetId != null && targetId != replyDragCurrentTargetId
        replyDragCurrentTargetId = targetId
        val bounds = replyTargetBounds[targetId]
        cursor.setTarget(bounds?.let { rect -> android.graphics.RectF(rect.left.toFloat(), rect.top.toFloat(), rect.right.toFloat(), rect.bottom.toFloat()) }, targetChanged)
        if (targetChanged) {
            (ball ?: cursor).performHapticFeedback(android.view.HapticFeedbackConstants.CONTEXT_CLICK)
        }
    }

    private val replyTargetBounds = HashMap<Int, com.example.hoverlet.accessibility.IntRect>()

    private fun finalizeReplyDrag(targetId: Int?) {
        if (!replyDragActive) return
        replyDragActive = false
        menuTouchActive = false
        replyPressOwnsGesture = false
        replyDragPendingRelease = false
        // Releasing outside every valid message cancels: never fall back to the last hovered target.
        val resolvedTarget = targetId
        replySelector = null
        replyDragTargetsReceived = false
        replyDragCurrentTargetId = null
        replyTargetBounds.clear()
        removeMagneticCursor()
        // The menu is hidden (alpha 0) for the whole drag and is always closed once the gesture
        // ends. Restoring alpha here would paint the menu for a frame right before closeMenu()
        // removes it, which reads as a flash when the gesture resolves to "no target".
        onReplyDragEnd(resolvedTarget)
        closeMenu()
    }

    private fun abortReplyDrag() {
        if (!replyDragActive) { clearToast(); return }
        clearToast()
        replyDragActive = false
        menuTouchActive = false
        replyPressOwnsGesture = false
        replyDragPendingRelease = false
        replySelector = null
        replyDragTargetsReceived = false
        replyDragCurrentTargetId = null
        replyTargetBounds.clear()
        removeMagneticCursor()
        menuView?.animate()?.cancel()
        menuView?.alpha = 1f
        scrimView?.visibility = View.VISIBLE
        onReplyDragCancel()
    }

    private fun showMagneticCursor() {
        val view = magneticCursor ?: MagneticCursorView(service, palette.primary).also { magneticCursor = it }
        view.setAccent(palette.primary)
        view.reset()
        if (magneticCursorAttached) return
        val layout = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 0
            y = 0
            if (android.os.Build.VERSION.SDK_INT >= 31) {
                setBlurBehindRadius(0)
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                fitInsetsTypes = 0
            }
        }
        if (runCatching { windowManager.addView(view, layout) }.isSuccess) {
            magneticCursorAttached = true
        }
    }

    private fun removeMagneticCursor() {
        val view = magneticCursor ?: return
        if (magneticCursorAttached) {
            runCatching { windowManager.removeView(view) }
            magneticCursorAttached = false
        }
    }

    private fun overlayLayout(width: Int, height: Int) = WindowManager.LayoutParams(width, height,
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
        PixelFormat.TRANSLUCENT).apply {
        gravity = Gravity.TOP or Gravity.START
        flags = flags and WindowManager.LayoutParams.FLAG_BLUR_BEHIND.inv() and WindowManager.LayoutParams.FLAG_DIM_BEHIND.inv()
        dimAmount = 0f
        if (android.os.Build.VERSION.SDK_INT >= 30) fitInsetsTypes = 0
        if (android.os.Build.VERSION.SDK_INT >= 31) setBlurBehindRadius(0)
    }

    private fun showPanel(view: View, anchor: () -> View?) {
        // Child pages replace the menu in the same anchored overlay surface. Keep the menu
        // model (menuItems) so the fixed back control can reconstruct it without a second window.
        menuView?.let { runCatching { windowManager.removeView(it) } }
        scrimView?.let { runCatching { windowManager.removeView(it) } }
        menuView = null; menuParams = null; scrimView = null
        panelView?.let { runCatching { windowManager.removeView(it) } }
        panelScrimView?.let { runCatching { windowManager.removeView(it) } }
        panelView = null; panelParams = null; panelScrimView = null; panelScrollView = null
        val safe = safeBounds()
        val root = screenBounds()
        val width = preferredPanelWidth(view, safe.width())
        val safeRect = OverlayRect(safe.left, safe.top, safe.right, safe.bottom)
        val insets = OverlayInsets(
            (safeRect.left - root.left).coerceAtLeast(0),
            (safeRect.top - root.top).coerceAtLeast(0),
            (root.right - safeRect.right).coerceAtLeast(0),
            (root.bottom - safeRect.bottom).coerceAtLeast(0),
        )
        val ime = currentImeBounds()
        val maxHeight = (safe.height() * if (view.tag == LANGUAGE_PICKER_PANEL_TAG) .58f else MENU_MAX_HEIGHT_FRACTION).toInt()
        val panelContent = LinearLayout(service).apply { orientation = LinearLayout.VERTICAL }
        val panelAlpha = when {
            view.tag == LANGUAGE_PICKER_PANEL_TAG -> .98f
            view.tag == TRANSLATE_OPTIONS_PANEL_TAG -> .95f
            else -> panelStyleForNextBuild
        }
        panelStyleForNextBuild = .91f
        wrappedPanelStyleAlpha = panelAlpha
        val bodyScroll = PanelBodyScrollView().apply {
            addView(panelContent, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        val wrapped = LinearLayout(service).apply {
            orientation = LinearLayout.VERTICAL
            background = bubbleBackground(wrappedPanelStyleAlpha)
            elevation = dp(12).toFloat()
            setPadding(dp(10), dp(8), dp(10), dp(8))
        }
        fun attachContent(showBack: Boolean, targetWidth: Int = width) {
            wrapped.removeAllViews()
            panelContent.removeAllViews()
            panelContent.addView(view, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            if (showBack) {
                val backAtStart = (params?.let(::visualBallRect)?.let { it.left + it.width / 2 } ?: 0) < screenWidth / 2
                fun backButton(): FrameLayout = FrameLayout(service).apply {
                    tag = "back"
                    background = pressedRowBackground()
                    contentDescription = service.getString(R.string.back)
                    addView(ImageView(service).apply {
                        setImageResource(R.drawable.ic_back)
                        imageTintList = android.content.res.ColorStateList.valueOf(glassAccent)
                        contentDescription = null
                        scaleX = if (backAtStart) 1f else -1f
                    }, FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER))
                    setOnClickListener {
                        val returnToParent = panelBackBuilder
                        hidePanel()
                        if (returnToParent != null) {
                            returnToParent()
                        } else {
                            onPanelReturnToMenu()
                            if (menuParams == null) toggleMenu(notifyOpen = false)
                        }
                    }
                }
                val header = panelHeader
                if (header == null) {
                    wrapped.addView(FrameLayout(service).apply {
                        addView(backButton(), FrameLayout.LayoutParams(dp(48), dp(48), if (backAtStart) Gravity.START else Gravity.END))
                    }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48)))
                } else {
                    val row = LinearLayout(service).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                    }
                    val title = TextView(service).apply {
                        text = header.title
                        textSize = 17f
                        setTypeface(null, Typeface.BOLD)
                        setTextColor(palette.onSurface)
                        gravity = Gravity.CENTER_VERTICAL
                        maxLines = 2
                        ellipsize = android.text.TextUtils.TruncateAt.END
                        minHeight = dp(48)
                        setPadding(dp(4), dp(4), dp(4), dp(4))
                    }
                    val trailing = header.trailingIcon?.let { icon ->
                        FrameLayout(service).apply {
                            background = pressedRowBackground()
                            contentDescription = header.trailingDescription
                            addView(ImageView(service).apply {
                                setImageResource(icon)
                                imageTintList = android.content.res.ColorStateList.valueOf(glassAccent)
                                contentDescription = null
                            }, FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER))
                            setOnClickListener { header.onTrailingClick?.invoke() }
                        }
                    }
                    val back = backButton()
                    if (backAtStart) {
                        row.addView(back, LinearLayout.LayoutParams(dp(48), dp(48)))
                        row.addView(title, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { leftMargin = dp(4) })
                        if (trailing != null) row.addView(trailing, LinearLayout.LayoutParams(dp(48), dp(48)))
                    } else {
                        if (trailing != null) row.addView(trailing, LinearLayout.LayoutParams(dp(48), dp(48)))
                        row.addView(title, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { leftMargin = dp(4); rightMargin = dp(4) })
                        row.addView(back, LinearLayout.LayoutParams(dp(48), dp(48)))
                    }
                    wrapped.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
                }
            }
            val header = if (showBack) wrapped.getChildAt(0) else null
            if (header != null) {
                header.measure(
                    View.MeasureSpec.makeMeasureSpec((targetWidth - dp(20)).coerceAtLeast(dp(1)), View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(maxHeight, View.MeasureSpec.AT_MOST),
                )
            }
            val fixedHeight = if (header != null) header.measuredHeight + dp(16) else dp(8)
            val bodyWidth = (targetWidth - dp(20)).coerceAtLeast(dp(1))
            panelContent.measure(View.MeasureSpec.makeMeasureSpec(bodyWidth, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
            val maxBody = (maxHeight - fixedHeight).coerceAtLeast(dp(48))
            val scrollHeight = if (view.tag == LANGUAGE_PICKER_PANEL_TAG) {
                maxBody.coerceAtMost(panelContent.measuredHeight)
            } else if (panelContent.measuredHeight > maxBody) {
                snappedBodyHeight(view, bodyWidth, maxBody)
            } else {
                panelContent.measuredHeight
            }
            bodyScroll.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, scrollHeight)
            wrapped.addView(bodyScroll)
            wrapped.measure(View.MeasureSpec.makeMeasureSpec(targetWidth, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(maxHeight, View.MeasureSpec.AT_MOST))
        }
        attachContent(true)
        val ballParams = params
        val ballRect = ballParams?.let(::visualBallRect) ?: OverlayRect(0, 0, 1, 1)
        val inputForPlacement = OverlayAreaInput(
            screenBounds = root,
            rootBounds = root,
            systemBars = insets,
            imeBounds = null,
            ball = ballRect,
            desiredWidth = width,
            desiredHeight = wrapped.measuredHeight,
            margin = dp(6),
            maxHeight = maxHeight,
            parentPanelBounds = null,
        )
        var placed = (OverlayPlacementEngine.place(inputForPlacement) as? OverlayPlacementResult.Placed)?.placement ?: return
        val usedReplacement = true
        var placedWidth = placed.rect.width.coerceAtLeast(dp(1))
        if (placedWidth != width) {
            // Re-measure body and wrapped header at the actual narrow display width.
            attachContent(showBack = true, targetWidth = placedWidth)
            placed = (OverlayPlacementEngine.place(inputForPlacement.copy(desiredWidth = placedWidth, desiredHeight = wrapped.measuredHeight))
                as? OverlayPlacementResult.Placed)?.placement ?: return
            placedWidth = placed.rect.width.coerceAtLeast(dp(1))
        }
        val height = placed.rect.height.coerceAtMost(maxHeight)
        val layout = overlayLayout(placedWidth, height).apply {
            x = placed.rect.left
            y = placed.rect.top
        }
        // Keep an adjacent parent menu above a nonmodal panel. A replacing panel has no parent
        // menu to preserve and uses a transparent dismissal scrim.
        val usePanelScrim = true
        val panelScrim = View(service).apply {
            setBackgroundColor(Color.TRANSPARENT)
            setOnClickListener { hidePanel(); onPanelDismissed(); if (usedReplacement) closeMenu() }
        }
        if (usePanelScrim && !runCatching { windowManager.addView(panelScrim, overlayLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT)) }.isSuccess) return
        if (!runCatching { windowManager.addView(wrapped, layout) }.isSuccess) {
            if (usePanelScrim) runCatching { windowManager.removeView(panelScrim) }
            return
        }
        animateIn(wrapped)
        panelScrimView = panelScrim.takeIf { usePanelScrim }
        panelView = wrapped; panelParams = layout
        panelScrollView = bodyScroll
        bringBallToFront()
    }

    private fun preferredPanelWidth(content: View, availableWidth: Int): Int {
        content.measure(
            View.MeasureSpec.makeMeasureSpec(availableWidth.coerceAtLeast(dp(1)), View.MeasureSpec.AT_MOST),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
        )
        val measured = content.measuredWidth + dp(40)
        val maxWidth = if (content.tag == LANGUAGE_PICKER_PANEL_TAG) dp(340) else dp(300)
        return measured.coerceIn(dp(160).coerceAtMost(availableWidth), maxWidth.coerceAtMost(availableWidth))
    }

    private data class PanelLayoutUpdate(
        val rect: OverlayRect,
        val scrollHeight: Int,
    )

    /**
     * Computes the window rect and body-scroll height for [content] at the current ball position,
     * safe area and keyboard insets. Header/back stays fixed; only the body scrolls.
     */
    private fun computePanelLayout(content: View, width: Int, keepHeader: Boolean = true): PanelLayoutUpdate? {
        val safe = safeBounds()
        val root = screenBounds()
        val fraction = if (content.tag == LANGUAGE_PICKER_PANEL_TAG) .58f else MENU_MAX_HEIGHT_FRACTION
        val maxHeight = (safe.height() * fraction).toInt().coerceAtLeast(dp(96))
        val bodyWidth = (width - dp(20)).coerceAtLeast(dp(1))
        val headerHeight = dp(48)
        val fixedHeight = headerHeight + dp(16)
        val maxBody = (maxHeight - fixedHeight).coerceAtLeast(dp(48))
        content.measure(
            View.MeasureSpec.makeMeasureSpec(bodyWidth, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
        )
        val bodyHeight = if (content.tag == LANGUAGE_PICKER_PANEL_TAG) {
            maxBody.coerceAtMost(content.measuredHeight)
        } else if (content.measuredHeight > maxBody) {
            snappedBodyHeight(content, bodyWidth, maxBody)
        } else {
            content.measuredHeight
        }
        val totalHeight = (fixedHeight + bodyHeight).coerceAtMost(maxHeight)
        val ballRect = params?.let(::visualBallRect) ?: OverlayRect(0, 0, 1, 1)
        val safeRect = OverlayRect(safe.left, safe.top, safe.right, safe.bottom)
        val insets = OverlayInsets(
            (safeRect.left - root.left).coerceAtLeast(0),
            (safeRect.top - root.top).coerceAtLeast(0),
            (root.right - safeRect.right).coerceAtLeast(0),
            (root.bottom - safeRect.bottom).coerceAtLeast(0),
        )
        val placed = (OverlayPlacementEngine.place(
            OverlayAreaInput(
                screenBounds = root,
                rootBounds = root,
                systemBars = insets,
                imeBounds = null,
                ball = ballRect,
                desiredWidth = width,
                desiredHeight = totalHeight,
                margin = dp(6),
                maxHeight = maxHeight,
            ),
        ) as? OverlayPlacementResult.Placed)?.placement ?: return null
        return PanelLayoutUpdate(placed.rect, bodyHeight)
    }

    private fun buildPanelView(view: View): Pair<View, ScrollView>? {
        val safe = safeBounds()
        val rootBounds = screenBounds()
        val width = preferredPanelWidth(view, safe.width())
        val maxHeight = (safe.height() * if (view.tag == LANGUAGE_PICKER_PANEL_TAG) .58f else MENU_MAX_HEIGHT_FRACTION).toInt()
        val content = LinearLayout(service).apply { orientation = LinearLayout.VERTICAL }
        val body = PanelBodyScrollView().apply {
            addView(content, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        val wrapped = LinearLayout(service).apply {
            orientation = LinearLayout.VERTICAL
            background = bubbleBackground(wrappedPanelStyleAlpha)
            elevation = dp(12).toFloat()
            setPadding(dp(10), dp(8), dp(10), dp(8))
        }
        val header = LinearLayout(service).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), 0, dp(4), 0)
        }
        val backAtStart = (params?.let(::visualBallRect)?.let { it.left + it.width / 2 } ?: 0) < screenWidth / 2
        val back = FrameLayout(service).apply {
            background = pressedRowBackground()
            contentDescription = service.getString(R.string.back)
            addView(ImageView(service).apply {
                setImageResource(R.drawable.ic_back)
                imageTintList = android.content.res.ColorStateList.valueOf(glassAccent)
                scaleX = if (backAtStart) 1f else -1f
                contentDescription = null
            }, FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER))
            setOnClickListener {
                val returnToParent = panelBackBuilder
                hidePanel()
                if (returnToParent != null) returnToParent()
                else { onPanelReturnToMenu(); if (menuView == null) toggleMenu(notifyOpen = false) }
            }
        }
        val title = panelHeader?.let { h -> TextView(service).apply {
            text = h.title
            textSize = 17f
            setTypeface(null, Typeface.BOLD)
            setTextColor(palette.onSurface)
            maxLines = 2
            ellipsize = android.text.TextUtils.TruncateAt.END
            gravity = Gravity.CENTER_VERTICAL
            minHeight = dp(48)
            setPadding(dp(4), dp(4), dp(4), dp(4))
        } }
        val trailing = panelHeader?.trailingIcon?.let { icon -> FrameLayout(service).apply {
            background = pressedRowBackground()
            contentDescription = panelHeader?.trailingDescription
            addView(ImageView(service).apply {
                setImageResource(icon)
                imageTintList = android.content.res.ColorStateList.valueOf(glassAccent)
                contentDescription = null
            }, FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER))
            setOnClickListener { panelHeader?.onTrailingClick?.invoke() }
        } }
        if (backAtStart) {
            header.addView(back, LinearLayout.LayoutParams(dp(48), dp(48)))
            title?.let { header.addView(it, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)) }
            trailing?.let { header.addView(it, LinearLayout.LayoutParams(dp(48), dp(48))) }
        } else {
            trailing?.let { header.addView(it, LinearLayout.LayoutParams(dp(48), dp(48))) }
            title?.let { header.addView(it, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)) }
            header.addView(back, LinearLayout.LayoutParams(dp(48), dp(48)))
        }
        header.measure(
            View.MeasureSpec.makeMeasureSpec((width - dp(20)).coerceAtLeast(dp(1)), View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(maxHeight, View.MeasureSpec.AT_MOST),
        )
        val fixedHeight = header.measuredHeight + dp(16)
        wrapped.addView(header, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        content.addView(view, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        val bodyWidth = (width - dp(20)).coerceAtLeast(dp(1))
        content.measure(View.MeasureSpec.makeMeasureSpec(bodyWidth, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        val maxBody = (maxHeight - fixedHeight).coerceAtLeast(dp(48))
        val bodyHeight = if (view.tag == LANGUAGE_PICKER_PANEL_TAG) {
            maxBody.coerceAtMost(content.measuredHeight)
        } else if (content.measuredHeight > maxBody) {
            snappedBodyHeight(view, bodyWidth, maxBody)
        } else {
            content.measuredHeight
        }
        body.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, bodyHeight)
        wrapped.addView(body)
        wrapped.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(maxHeight, View.MeasureSpec.AT_MOST))
        val ballRect = params?.let(::visualBallRect) ?: OverlayRect(0, 0, 1, 1)
        val placement = (currentPlacement(ballRect, width, wrapped.measuredHeight) as? OverlayPlacementResult.Placed)?.placement ?: return null
        val layout = overlayLayout(placement.rect.width, placement.rect.height).apply { x = placement.rect.left; y = placement.rect.top }
        wrapped.layoutParams = layout
        return wrapped to body
    }

    private fun hidePanel() {
        if (dragHiddenState != null) dragHiddenState = null
        val hadPanel = panelView != null
        panelView?.let { runCatching { windowManager.removeView(it) } }
        panelScrimView?.let { runCatching { windowManager.removeView(it) } }
        panelView = null; panelParams = null; panelScrimView = null; panelScrollView = null; panelBuilder = null; panelBackBuilder = null; replyPickerState = null
        if (!rebuildingPanel) {
            diagnosticsVisible = false
            diagnosticRowViews = emptyList()
            diagnosticCopyAction = null
            diagnosticRows = emptyList()
            diagnosticReport = ""
            panelHeader = null
        }
        if (hadPanel && !rebuildingPanel) onPanelHidden()
    }

    private fun animateIn(view: View) {
        view.alpha = 0f
        view.scaleX = 0.97f
        view.scaleY = 0.97f
        view.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(170L).start()
    }

    private fun panelBackground() = bubbleBackground(0.91f)

    private fun bubbleBackground(alpha: Float = BubbleAppearance.SURFACE_ALPHA): GradientDrawable = GradientDrawable().apply {
        // Child panels gain opacity with density so text stays readable over the live app.
        setColor(BubbleAppearance.withOpacity(glassSurface, alpha.coerceIn(.82f, .98f)))
        cornerRadius = dp(24).toFloat()
        setStroke(dp(1), if (glassEdge != 0) glassEdge else palette.outline)
    }

    private fun basePanel(title: String? = null, styleCompact: Boolean = false): LinearLayout = LinearLayout(service).apply {
        orientation = LinearLayout.VERTICAL
        if (styleCompact) setPadding(dp(14), dp(12), dp(14), dp(12)) else setPadding(dp(14), dp(8), dp(14), dp(8))
        if (title != null) addView(TextView(service).apply {
            text = title; textSize = 16f; setTextColor(palette.onSurface); setTypeface(null, Typeface.BOLD)
            setPadding(dp(4), dp(2), dp(4), dp(8))
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    }

    private fun buildChoicePanel(choices: List<Pair<String, String>>, callback: (String) -> Unit): View =
        basePanel().also { parent ->
            choices.forEach { (label, value) ->
                parent.addView(choiceRow(label, selected = label.startsWith("✓")) {
                    hidePanel(); callback(value)
                })
            }
        }

    private fun pickerListHeight(): Int = (safeBounds().height() * .58f - dp(140)).toInt().coerceAtLeast(dp(96))

    private fun languageSearchField() = android.widget.EditText(service).apply {
        hint = service.getString(R.string.translate_language_search)
        isSingleLine = true
        textSize = 15f
        setTextColor(palette.onSurface)
        setHintTextColor(palette.onSurfaceVariant)
        setPadding(dp(14), dp(8), dp(14), dp(8))
        background = overlayPill(palette.surfaceVariant, palette.outline)
    }

    private fun languageChoiceRow(primary: String, secondary: String?, selected: Boolean, isRtl: Boolean = false, onClick: () -> Unit): View =
        LinearLayout(service).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(8), dp(12), dp(8))
            background = pressedRowBackground()
            minimumHeight = dp(48)
            val rtl = isRtl
            fun nameView(value: String, size: Float, color: Int, align: Int, textRtl: Boolean) = TextView(service).apply {
                text = value
                textSize = size
                gravity = align or Gravity.CENTER_VERTICAL
                textDirection = if (textRtl) View.TEXT_DIRECTION_RTL else View.TEXT_DIRECTION_LTR
                maxLines = 2
                ellipsize = android.text.TextUtils.TruncateAt.END
                setTextColor(color)
                includeFontPadding = false
            }
            addView(nameView(primary, 15f, if (selected) glassAccent else palette.onSurface, Gravity.LEFT, rtl),
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            secondary?.takeIf(String::isNotBlank)?.let { localized ->
                addView(nameView(localized, 12f, palette.onSurfaceVariant, Gravity.RIGHT, false),
                    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            }
            if (selected) addView(TextView(service).apply {
                text = "✓"
                textSize = 18f
                setTextColor(glassAccent)
                gravity = Gravity.CENTER
                contentDescription = service.getString(R.string.selected)
            }, LinearLayout.LayoutParams(dp(32), dp(48)))
            setOnClickListener { onClick() }
        }

    private fun choiceRow(label: String, selected: Boolean, onClick: () -> Unit): TextView = TextView(service).apply {
        text = label; textSize = 15f; gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(12), dp(4), dp(12), dp(4))
        setTextColor(if (selected) glassAccent else palette.onSurface)
        background = pressedRowBackground()
        minHeight = dp(48)
        setOnClickListener { onClick() }
    }

    private fun buildStylePicker(state: ReplyPickerState): View = basePanel(styleCompact = true).also { parent ->
        val stylesById = ReplyStyleCatalog.styles.associateBy { it.id }
        val favorites = state.favorites.filterNot { it == "auto" }.mapNotNull(stylesById::get)
        val rest = orderedReplyStyles(state.favorites, state.recent)
            .filterNot { it.id in state.favorites }
        val autoStyle = rest.firstOrNull { it.id == "auto" }
        val otherStyles = rest.filterNot { it.id == "auto" }
        autoStyle?.let { auto ->
            parent.addView(styleRow(auto, favorite = false), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48)).apply {
                setMargins(0, 0, 0, dp(4))
            })
        }
        fun addGrid(styles: List<ReplyStyle>) {
            // The panel content is at most 300dp wide minus its padding; decide columns from that, not the screen.
            val safeWidth = (minOf(safeBounds().width() - dp(20), dp(300)) - dp(28)).coerceAtLeast(dp(1))
            val longestLabelWidth = styles.maxOfOrNull { style ->
                val label = "${style.emoji} ${localizedStyleName(style.id, style.name)}"
                val probe = TextView(service).apply { text = label; textSize = 15f; setPadding(dp(12), dp(4), dp(12), dp(4)) }
                probe.measure(View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED), View.MeasureSpec.makeMeasureSpec(dp(48), View.MeasureSpec.AT_MOST))
                probe.measuredWidth
            } ?: dp(96)
            val columns = if (safeWidth >= longestLabelWidth * 2 + dp(12)) 2 else 1
            styles.chunked(columns).forEach { group ->
                val row = LinearLayout(service).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                group.forEach { style ->
                    row.addView(styleRow(style, favorite = style.id in state.favorites),
                        LinearLayout.LayoutParams(0, dp(48), 1f).apply { setMargins(dp(2), dp(2), dp(2), dp(2)) })
                }
                if (group.size < columns) row.addView(View(service), LinearLayout.LayoutParams(0, dp(48), 1f))
                parent.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            }
        }
        if (favorites.isNotEmpty()) {
            parent.addView(sectionLabel(service.getString(R.string.reply_favorite)))
            addGrid(favorites)
        }
        ReplyStyleCategory.entries.forEach { category ->
            val styles = otherStyles.filter { it.category == category }
            if (styles.isNotEmpty()) {
                parent.addView(sectionLabel(service.getString(categoryLabel(category))))
                addGrid(styles)
            }
        }
    }

    private fun sectionLabel(text: String) = TextView(service).apply {
        this.text = text; textSize = 12f; setTextColor(palette.onSurfaceVariant)
        setPadding(dp(8), dp(10), dp(8), dp(4))
    }

    private fun styleRow(style: ReplyStyle, favorite: Boolean): View {
        val isSelected = style.id == (replyPickerState?.selectedStyleId ?: replyPickerState?.defaultStyleId)
        val row = LinearLayout(service).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(2), dp(8), dp(2))
            background = pressedRowBackground()
            minimumHeight = dp(48)
            setOnClickListener { hidePanel(); onReplyStyleSelected(style.id) }
            setOnLongClickListener {
                onReplyStyleLongPress(style.id)
                true
            }
        }
        row.addView(TextView(service).apply {
            text = if (favorite) "★" else style.emoji
            textSize = if (favorite) 13f else 15f
            gravity = Gravity.CENTER
            setTextColor(if (isSelected) glassAccent else palette.onSurface)
        }, LinearLayout.LayoutParams(dp(22), dp(22)))
        row.addView(TextView(service).apply {
            text = "${localizedStyleName(style.id, style.name)}${if (isSelected) " ✓" else ""}"
            textSize = 14f
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            gravity = Gravity.CENTER_VERTICAL
            setTextColor(if (isSelected) glassAccent else if (favorite) palette.selectedText else palette.onSurface)
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { leftMargin = dp(4) })
        return row
    }

    private fun categoryLabel(category: ReplyStyleCategory): Int = when (category) {
        ReplyStyleCategory.GENERAL -> R.string.cat_general
        ReplyStyleCategory.FUN -> R.string.cat_fun
        ReplyStyleCategory.MOOD -> R.string.cat_mood
    }

    private fun localizedStyleName(id: String, fallback: String): String {
        // Derived from ReplyStyleCatalog.styles so the map cannot drift from the
        // catalog; each id has a matching "style_<id>" string resource. The
        // catalog's display name is the fallback if the resource is missing.
        val res = styleResourceById(id) ?: return fallback
        return service.getString(res)
    }

    private fun styleResourceById(id: String): Int? =
        ReplyStyleCatalog.styles.firstOrNull { it.id == id }?.let { style ->
            val res = service.resources.getIdentifier("style_${style.id}", "string", service.packageName)
            if (res == 0) null else res
        }

    private fun actionButton(label: String, primary: Boolean, onClick: () -> Unit): TextView = TextView(service).apply {
        text = label; textSize = 15f; gravity = Gravity.CENTER
        setTextColor(if (primary) palette.onPrimary else palette.primary)
        background = GradientDrawable().apply {
            cornerRadius = dp(12).toFloat()
            setColor(if (primary) palette.primary else Color.TRANSPARENT)
            if (!primary) setStroke(dp(1), palette.outline)
        }
        layoutParams = LinearLayout.LayoutParams(0, dp(48), 1f).apply {
            setMargins(dp(4), dp(8), dp(4), 0)
        }
        minimumHeight = dp(48)
        setOnClickListener { onClick() }
    }

    private companion object {
        const val FADE_DELAY_MS = 4_000L
        const val UNDO_DURATION_MS = 5_000L
        const val TOAST_DURATION_MS = 1_500L
        const val TUTORIAL_AUTO_DISMISS_MS = 2_800L
        const val MENU_WIDTH_DP = 200
        const val PANEL_WIDTH_DP = 260
        const val MENU_MAX_HEIGHT_FRACTION = 0.85f
        const val LANGUAGE_PICKER_PANEL_TAG = "translate-language-picker"
        const val TRANSLATE_OPTIONS_PANEL_TAG = "translate-options"
        const val THUMB_HOLD_MS = 900L
        const val THUMB_FADE_MS = 300L
    }
}

private class LivingHView(context: android.content.Context) : View(context) {
    private val leftPath = android.graphics.Path()
    private val rightPath = android.graphics.Path()
    private val ribbonPath = android.graphics.Path()
    private val leftBuffer = FloatArray(LivingHGeometry.base(LivingHGeometry.Part.LEFT).size)
    private val rightBuffer = FloatArray(LivingHGeometry.base(LivingHGeometry.Part.RIGHT).size)
    private val ribbonBuffer = FloatArray(LivingHGeometry.base(LivingHGeometry.Part.RIBBON).size)
    private val fill = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        style = android.graphics.Paint.Style.FILL
    }
    private val highlightPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        style = android.graphics.Paint.Style.FILL
    }
    private val flowMatrix = android.graphics.Matrix()

    private var leftGradient: android.graphics.LinearGradient? = null
    private var rightGradient: android.graphics.LinearGradient? = null
    private var ribbonGradient: android.graphics.LinearGradient? = null
    private var leftFlow: android.graphics.LinearGradient? = null
    private var rightFlow: android.graphics.LinearGradient? = null
    private var ribbonFlow: android.graphics.LinearGradient? = null
    private var highlightColor = 0xFFFFE6FF.toInt()

    private val clock = android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
        duration = CYCLE_MS
        repeatCount = android.animation.ValueAnimator.INFINITE
        interpolator = android.view.animation.LinearInterpolator()
        addUpdateListener {
            val fraction = it.animatedFraction
            phase = fraction * (Math.PI * 2).toFloat()
            flow = fraction
            invalidate()
        }
    }
    private var entranceAnimator: android.animation.ValueAnimator? = null
    private var entranceFinished = false
    private var outcomeAnimator: android.animation.ValueAnimator? = null
    private var phase = 0f
    private var flow = 0f
    private var runProgress = 0f
    private var outcomeProgress = 0f
    private var runOutcome: String? = null
    private var outcomeFinished: () -> Unit = {}
    private var running = false
    private var darkTheme = false
    private var clockRunning = false

    init {
        setDarkTheme(false)
    }

    fun setDarkTheme(dark: Boolean) {
        if (dark == darkTheme && leftGradient != null) return
        darkTheme = dark
        if (dark) {
            leftGradient = linear(95f, 105f, 203f, 413f, 0xFF7CF8FF.toInt(), 0xFF00C8F0.toInt(), 0xFF2D8CFF.toInt())
            rightGradient = linear(302f, 405f, 424f, 97f, 0xFFFF7AD9.toInt(), 0xFF9B5CFF.toInt(), 0xFFC77CFF.toInt())
            ribbonGradient = linear(94f, 340f, 415f, 194f, 0xFFE6FFFF.toInt(), 0xFF7CEBFF.toInt(), 0xFFC9B6FF.toInt())
            highlightColor = 0xCCFFFFFF.toInt()
        } else {
            // Light theme keeps the static vector's bright cyan/purple/pink range so the
            // running logo does not look darker than the idle one; energy comes from the
            // moving highlight band rather than a darker fill.
            leftGradient = linear(95f, 105f, 203f, 413f, 0xFF72F7F0.toInt(), 0xFF00C9E7.toInt(), 0xFF12A9F4.toInt())
            rightGradient = linear(302f, 405f, 424f, 97f, 0xFFC77CF5.toInt(), 0xFF8247F2.toInt(), 0xFFD979F5.toInt())
            ribbonGradient = linear(94f, 340f, 415f, 194f, 0xFFD8FFFF.toInt(), 0xFF83E9FF.toInt(), 0xFFF4C9FF.toInt())
            highlightColor = 0x88FFFFFF.toInt()
        }
        leftFlow = flowShade(95f, 105f, 203f, 413f)
        rightFlow = flowShade(302f, 405f, 424f, 97f)
        ribbonFlow = flowShade(94f, 340f, 415f, 194f)
        invalidate()
    }

    private fun linear(sx: Float, sy: Float, ex: Float, ey: Float, start: Int, mid: Int, end: Int) =
        android.graphics.LinearGradient(
            sx, sy, ex, ey, intArrayOf(start, mid, end), floatArrayOf(0f, .5f, 1f),
            android.graphics.Shader.TileMode.CLAMP,
        )

    private fun flowShade(sx: Float, sy: Float, ex: Float, ey: Float): android.graphics.LinearGradient =
        android.graphics.LinearGradient(
            sx, sy, ex, ey,
            intArrayOf(0x00FFFFFF, 0x00FFFFFF, highlightColor, 0x00FFFFFF, 0x00FFFFFF),
            floatArrayOf(0f, .3f, .5f, .7f, 1f),
            android.graphics.Shader.TileMode.CLAMP,
        )

    fun setRunning(value: Boolean) {
        if (running == value) return
        running = value
        val previousEntrance = entranceAnimator
        entranceAnimator = null
        previousEntrance?.cancel()
        entranceFinished = !value
        if (value) {
            cancelOutcome()
            runProgress = 0f
            if (animationsEnabled()) startEntrance() else {
                // Reduced motion: keep the branded H visible in its resting shape, without frames.
                runProgress = 1f
                entranceFinished = true
            }
        } else {
            runProgress = 0f
        }
        updateAnimationState()
        invalidate()
    }

    /** Starts (or restarts after a detach) the entrance morph toward the running shape. */
    private fun startEntrance() {
        val previousEntrance = entranceAnimator
        entranceAnimator = null
        previousEntrance?.cancel()
        if (!running || !animationsEnabled() || !isAttachedToWindow || visibility != View.VISIBLE) return
        val from = runProgress.coerceIn(0f, 1f).takeIf { it > 0f && !entranceFinished } ?: 0f
        runProgress = from
        entranceFinished = false
        entranceAnimator = android.animation.ValueAnimator.ofFloat(from, 1f).apply {
            duration = (ENTRANCE_MS * (1f - from)).toLong().coerceAtLeast(1L)
            interpolator = android.view.animation.DecelerateInterpolator()
            addUpdateListener {
                runProgress = it.animatedValue as Float
                invalidate()
            }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    if (entranceAnimator !== animation) return
                    entranceAnimator = null
                    entranceFinished = true
                    runProgress = 1f
                    invalidate()
                }
            })
            start()
        }
    }

    fun showOutcome(kind: String, onFinished: () -> Unit = {}) {
        if (running) {
            onFinished()
            return
        }
        cancelOutcome()
        if (!animationsEnabled() || !isAttachedToWindow || visibility != View.VISIBLE) {
            invalidate()
            onFinished()
            return
        }
        outcomeFinished = onFinished
        runOutcome = kind
        outcomeProgress = 1f
        val duration = when (kind) {
            "success" -> 300L
            "failure" -> 420L
            else -> 150L
        }
        outcomeAnimator = android.animation.ValueAnimator.ofFloat(1f, 0f).apply {
            this.duration = duration
            interpolator = if (kind == "success") android.view.animation.DecelerateInterpolator() else android.view.animation.AccelerateInterpolator()
            addUpdateListener {
                outcomeProgress = it.animatedValue as Float
                invalidate()
            }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    if (outcomeAnimator !== animation) return
                    outcomeAnimator = null
                    runOutcome = null
                    outcomeProgress = 0f
                    updateAnimationState()
                    invalidate()
                    val done = outcomeFinished
                    outcomeFinished = {}
                    done()
                }
            })
            start()
        }
        updateAnimationState()
        invalidate()
    }

    private fun cancelOutcome() {
        val animator = outcomeAnimator
        outcomeAnimator = null
        outcomeFinished = {}
        runOutcome = null
        outcomeProgress = 0f
        animator?.cancel()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        // Re-attaching (e.g. bringBallToFront) cancels the entrance animator in onDetachedFromWindow;
        // resume it so the running morph cannot remain frozen mid-frame.
        if (running && entranceAnimator == null && !entranceFinished) startEntrance()
        updateAnimationState()
    }

    override fun onDetachedFromWindow() {
        // Keep entranceFinished/runProgress so onAttachedToWindow can resume the morph from its
        // last frame instead of snapping back or freezing.
        val entrance = entranceAnimator
        entranceAnimator = null
        entrance?.cancel()
        val animator = outcomeAnimator
        outcomeAnimator = null
        outcomeFinished = {}
        runOutcome = null
        outcomeProgress = 0f
        animator?.cancel()
        stopClock()
        super.onDetachedFromWindow()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        updateAnimationState()
    }

    private fun animationsEnabled(): Boolean = !reducedMotion()

    private fun updateAnimationState() {
        val shouldAnimate = (running || runOutcome != null) && animationsEnabled() &&
            isAttachedToWindow && visibility == View.VISIBLE
        if (shouldAnimate) startClock() else stopClock()
    }

    private fun startClock() {
        if (clockRunning) return
        clockRunning = true
        clock.start()
    }

    private fun stopClock() {
        if (!clockRunning) return
        clockRunning = false
        clock.cancel()
    }

    private fun reducedMotion(): Boolean = runCatching {
        android.provider.Settings.Global.getFloat(
            context.contentResolver,
            android.provider.Settings.Global.ANIMATOR_DURATION_SCALE,
            1f,
        ) == 0f
    }.getOrDefault(false)

    override fun onDraw(canvas: android.graphics.Canvas) {
        super.onDraw(canvas)
        val outcome = runOutcome
        if (!running && outcome == null) return
        val transform = LivingHGeometry.transform(width.toFloat(), height.toFloat())
        val amplitude = when {
            running -> runProgress
            outcome == "success" -> outcomeProgress * .45f
            outcome == "failure" -> outcomeProgress * .55f
            else -> outcomeProgress * .25f
        }
        val alpha = when {
            running -> 1f
            outcome == "cancelled" -> outcomeProgress
            else -> 1f
        }
        val highlightAlpha = when (outcome) {
            "success" -> (outcomeProgress * 230).toInt()
            "failure" -> (outcomeProgress * 210).toInt()
            "cancelled" -> 0
            else -> Color.alpha(highlightColor)
        }
        canvas.save()
        canvas.translate(transform.offsetX, transform.offsetY)
        canvas.scale(transform.scale, transform.scale)

        fillMorphedPath(LivingHGeometry.Part.LEFT, phase, amplitude, leftBuffer, leftPath)
        fillMorphedPath(LivingHGeometry.Part.RIGHT, phase, amplitude, rightBuffer, rightPath)
        fillMorphedPath(LivingHGeometry.Part.RIBBON, phase, amplitude, ribbonBuffer, ribbonPath)

        fill.alpha = (255 * alpha).toInt()
        fill.shader = leftGradient
        canvas.drawPath(leftPath, fill)
        fill.shader = rightGradient
        canvas.drawPath(rightPath, fill)
        fill.alpha = (230 * alpha).toInt()
        fill.shader = ribbonGradient
        canvas.drawPath(ribbonPath, fill)

        if (highlightAlpha > 0 && animationsEnabled()) {
            highlightPaint.alpha = highlightAlpha
            drawFlow(canvas, leftPath, leftFlow, 95f, 105f, 203f, 413f, flow, false)
            drawFlow(canvas, rightPath, rightFlow, 302f, 405f, 424f, 97f, flow + .5f, false)
            drawFlow(canvas, ribbonPath, ribbonFlow, 94f, 340f, 415f, 194f, flow, true)
        }
        val outcomeFlash = when (outcome) {
            "failure" -> (outcomeProgress * 150).toInt()
            "success" -> (outcomeProgress * 110).toInt()
            else -> 0
        }
        if (outcomeFlash > 0) {
            highlightPaint.shader = null
            highlightPaint.color = if (outcome == "failure") 0xFFFF4D6D.toInt() else 0xFFB8FFF4.toInt()
            highlightPaint.alpha = outcomeFlash
            canvas.drawPath(leftPath, highlightPaint)
            canvas.drawPath(rightPath, highlightPaint)
            canvas.drawPath(ribbonPath, highlightPaint)
        }
        highlightPaint.shader = null
        highlightPaint.color = Color.WHITE
        fill.shader = null
        fill.alpha = 255
        canvas.restore()
    }

    private fun fillMorphedPath(
        part: LivingHGeometry.Part,
        phase: Float,
        amplitude: Float,
        buffer: FloatArray,
        path: android.graphics.Path,
    ) {
        LivingHGeometry.fillMorphed(part, phase, amplitude, buffer)
        path.reset()
        var i = 0
        while (i < buffer.size) {
            if (i == 0) path.moveTo(buffer[0], buffer[1])
            path.cubicTo(buffer[i + 2], buffer[i + 3], buffer[i + 4], buffer[i + 5], buffer[i + 6], buffer[i + 7])
            i += 8
        }
        path.close()
    }

    /**
     * Moves a narrow bright band along the part's gradient axis. The band starts and ends
     * outside the path, so the loop has no visible seam and no per-frame allocation.
     */
    private fun drawFlow(
        canvas: android.graphics.Canvas,
        path: android.graphics.Path,
        shader: android.graphics.LinearGradient?,
        sx: Float,
        sy: Float,
        ex: Float,
        ey: Float,
        progress: Float,
        ribbon: Boolean
    ) {
        if (shader == null) return
        val dx = ex - sx
        val dy = ey - sy
        val length = kotlin.math.hypot(dx, dy)
        if (length <= .001f) return
        val ux = dx / length
        val uy = dy / length
        val wrapped = ((progress % 1f) + 1f) % 1f
        val offset = (wrapped - .5f) * (length + BAND_OVERSCAN)
        flowMatrix.reset()
        flowMatrix.setTranslate(ux * offset, uy * offset)
        shader.setLocalMatrix(flowMatrix)
        highlightPaint.shader = shader
        // Ribbon energy flows across the connecting band; keep it softer than the two strokes.
        val baseAlpha = highlightPaint.alpha
        if (ribbon) highlightPaint.alpha = (baseAlpha * .8f).toInt()
        canvas.drawPath(path, highlightPaint)
        highlightPaint.alpha = baseAlpha
        highlightPaint.shader = null
    }

    private companion object {
        const val CYCLE_MS = 2_000L
        const val ENTRANCE_MS = 180L
        const val BAND_OVERSCAN = 120f
    }
}
