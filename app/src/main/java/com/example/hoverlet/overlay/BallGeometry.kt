package com.example.hoverlet.overlay

/** Geometry helpers keep a larger transparent touch window from moving the visible ball. */
data class BallWindowGeometry(
    val touchSize: Int,
    val visualInset: Int,
    val windowX: Int,
    val windowY: Int,
    val visualX: Int,
    val visualY: Int,
)

object BallGeometry {
    fun touchSize(visualSize: Int, minimumTouchSize: Int): Int = maxOf(visualSize, minimumTouchSize)

    fun visualInset(visualSize: Int, touchSize: Int): Int = (touchSize - visualSize) / 2

    /** Clamps the visual ball first, then positions its touch window inside safe bounds. */
    fun windowOriginForVisual(
        visualX: Int,
        visualY: Int,
        visualSize: Int,
        minimumTouchSize: Int,
        boundsLeft: Int,
        boundsTop: Int,
        boundsRight: Int,
        boundsBottom: Int,
    ): Pair<Int, Int> {
        val touch = touchSize(visualSize, minimumTouchSize)
        val inset = visualInset(visualSize, touch)
        val visibleLeft = visualX.coerceIn(boundsLeft, (boundsRight - visualSize).coerceAtLeast(boundsLeft))
        val visibleTop = visualY.coerceIn(boundsTop, (boundsBottom - visualSize).coerceAtLeast(boundsTop))
        // The outer transparent touch target may extend beyond safe bounds because the
        // overlay window uses FLAG_LAYOUT_NO_LIMITS; keep the visible ball at the edge.
        val windowX = visibleLeft - inset
        val windowY = visibleTop - inset
        return windowX to windowY
    }

    /** Resizes around the visual center while keeping a ball already at either edge anchored there. */
    fun resizedVisualPosition(
        visualX: Int,
        visualY: Int,
        oldVisualSize: Int,
        newVisualSize: Int,
        boundsLeft: Int,
        boundsTop: Int,
        boundsRight: Int,
        boundsBottom: Int,
        edgeThreshold: Int,
    ): Pair<Int, Int> {
        val oldRight = visualX + oldVisualSize
        val atLeft = visualX <= boundsLeft + edgeThreshold
        val atRight = oldRight >= boundsRight - edgeThreshold
        val left = when {
            atLeft -> boundsLeft
            atRight -> boundsRight - newVisualSize
            else -> visualX + (oldVisualSize - newVisualSize) / 2
        }
        val top = visualY + (oldVisualSize - newVisualSize) / 2
        return left.coerceIn(boundsLeft, (boundsRight - newVisualSize).coerceAtLeast(boundsLeft)) to
            top.coerceIn(boundsTop, (boundsBottom - newVisualSize).coerceAtLeast(boundsTop))
    }

    /** Chooses the position to restore after temporary IME displacement. */
    fun positionAfterIme(prior: Pair<Int, Int>, explicitPosition: Pair<Int, Int>?): Pair<Int, Int> = explicitPosition ?: prior

    /** Temporarily moves an overlapping visible ball just above a bottom-attached IME. */
    fun visualPositionAvoidingIme(
        visualX: Int,
        visualY: Int,
        visualSize: Int,
        imeTop: Int?,
        safeTop: Int,
        safeBottom: Int,
        gap: Int,
    ): Pair<Int, Int> {
        if (imeTop == null || visualY + visualSize <= imeTop) return visualX to visualY
        val maxTop = (safeBottom - visualSize).coerceAtLeast(safeTop)
        var top = (imeTop - visualSize - gap).coerceIn(safeTop, maxTop)
        if (top + visualSize > imeTop) {
            val aboveIme = imeTop - visualSize - gap
            top = if (aboveIme >= safeTop) minOf(top, aboveIme) else safeTop
        }
        return visualX to top
    }

    fun windowPositionForVisual(visualX: Int, visualY: Int, visualSize: Int, minimumTouchSize: Int): Pair<Int, Int> {
        val inset = visualInset(visualSize, touchSize(visualSize, minimumTouchSize))
        return (visualX - inset) to (visualY - inset)
    }

    fun visualPositionForWindow(windowX: Int, windowY: Int, visualSize: Int, touchSize: Int): Pair<Int, Int> {
        val inset = visualInset(visualSize, touchSize)
        return (windowX + inset) to (windowY + inset)
    }
}
