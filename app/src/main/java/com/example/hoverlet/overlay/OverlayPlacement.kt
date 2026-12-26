package com.example.hoverlet.overlay

/** Integer pixel rectangle in screen coordinates. Right and bottom are exclusive. */
data class OverlayRect(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val width get() = (right - left).coerceAtLeast(0)
    val height get() = (bottom - top).coerceAtLeast(0)
    val isEmpty get() = width == 0 || height == 0
    fun intersects(other: OverlayRect) = left < other.right && other.left < right && top < other.bottom && other.top < bottom
    fun intersection(other: OverlayRect): OverlayRect = OverlayRect(maxOf(left, other.left), maxOf(top, other.top), minOf(right, other.right), minOf(bottom, other.bottom))
    fun clampInside(bounds: OverlayRect): OverlayRect {
        val w = minOf(width, bounds.width); val h = minOf(height, bounds.height)
        val x = left.coerceIn(bounds.left, bounds.right - w); val y = top.coerceIn(bounds.top, bounds.bottom - h)
        return OverlayRect(x, y, x + w, y + h)
    }
}

data class OverlayAreaInput(
    val screenBounds: OverlayRect,
    val rootBounds: OverlayRect,
    /** Insets in pixels. Bars are applied to the screen/root intersection. */
    val systemBars: OverlayInsets = OverlayInsets(),
    /** Optional IME bounds in screen coordinates; null means no visible IME. */
    val imeBounds: OverlayRect? = null,
    val ball: OverlayRect,
    val desiredWidth: Int,
    val desiredHeight: Int,
    val margin: Int = 8,
    val maxHeight: Int = Int.MAX_VALUE,
    /** Measured parent panel bounds; enables a full-size in-place replacement fallback. */
    val parentPanelBounds: OverlayRect? = null,
    /** Other visible overlay surfaces (menu/panel) that a floating hint must not cover. */
    val avoidRects: List<OverlayRect> = emptyList(),
)
data class OverlayInsets(val left: Int = 0, val top: Int = 0, val right: Int = 0, val bottom: Int = 0)
enum class OverlayPresentation { ADJACENT, OUTER, REPLACE_WITH_BACK }
data class OverlayPlacement(val rect: OverlayRect, val presentation: OverlayPresentation, val scrollRequired: Boolean, val maxContentHeight: Int)
sealed interface OverlayPlacementResult {
    data class Placed(val placement: OverlayPlacement) : OverlayPlacementResult
    data object Unavailable : OverlayPlacementResult
}

/** Pure deterministic placement. All bounds and sizes are physical pixels in the same screen coordinate space. */
object OverlayPlacementEngine {
    fun place(input: OverlayAreaInput): OverlayPlacementResult {
        val s = input.screenBounds
        val i = input.systemBars
        val insetScreen = OverlayRect(s.left + i.left.coerceAtLeast(0), s.top + i.top.coerceAtLeast(0), s.right - i.right.coerceAtLeast(0), s.bottom - i.bottom.coerceAtLeast(0))
        // Root may already exclude system bars; intersecting prevents applying them twice.
        var safe = insetScreen.intersection(input.rootBounds)
        if (safe.isEmpty) return OverlayPlacementResult.Unavailable
        input.imeBounds?.intersection(safe)?.takeUnless { it.isEmpty }?.let { ime ->
            // Only subtract an edge-attached IME. A floating keyboard is handled by placement collision checks.
            if (ime.bottom >= safe.bottom) safe = safe.copy(bottom = minOf(safe.bottom, ime.top))
            else if (ime.top <= safe.top) safe = safe.copy(top = maxOf(safe.top, ime.bottom))
        }
        if (safe.isEmpty) return OverlayPlacementResult.Unavailable
        val width = input.desiredWidth.coerceAtLeast(1).coerceAtMost(safe.width)
        val h = input.desiredHeight.coerceAtLeast(1)
        val maxH = minOf(safe.height, input.maxHeight.coerceAtLeast(1))
        val actualH = minOf(h, maxH)
        val scroll = h > actualH
        val b = input.ball
        val gap = input.margin.coerceAtLeast(0)
        val candidates = listOfNotNull(
            OverlayRect(b.right + gap, b.top, b.right + gap + width, b.top + actualH) to OverlayPresentation.ADJACENT,
            OverlayRect(b.left - gap - width, b.top, b.left - gap, b.top + actualH) to OverlayPresentation.ADJACENT,
            OverlayRect(b.left, b.bottom + gap, b.left + width, b.bottom + gap + actualH) to OverlayPresentation.ADJACENT,
            OverlayRect(b.left, b.top - gap - actualH, b.left + width, b.top - gap) to OverlayPresentation.ADJACENT,
            OverlayRect(safe.left, b.top, safe.left + width, b.top + actualH) to OverlayPresentation.OUTER,
            OverlayRect(safe.right - width, b.top, safe.right, b.top + actualH) to OverlayPresentation.OUTER,
            OverlayRect(safe.left, safe.bottom - actualH, safe.left + width, safe.bottom) to OverlayPresentation.OUTER,
            OverlayRect(safe.left, safe.top, safe.left + width, safe.top + actualH) to OverlayPresentation.OUTER,
        )
        for ((candidate, mode) in candidates) {
            val placed = candidate.clampInside(safe)
            val intersectsIme = input.imeBounds?.let(placed::intersects) == true
            val intersectsParent = input.parentPanelBounds?.let(placed::intersects) == true
            val intersectsAvoid = input.avoidRects.any(placed::intersects)
            if (!placed.intersects(b) && !intersectsIme && !intersectsParent && !intersectsAvoid && placed.width > 0 && placed.height > 0) {
                return OverlayPlacementResult.Placed(OverlayPlacement(placed, mode, scroll, actualH))
            }
        }
        input.parentPanelBounds?.intersection(safe)?.takeUnless { it.isEmpty }?.let { parent ->
            val replacementHeight = minOf(actualH, parent.height)
            if (width <= parent.width && replacementHeight > 0) {
                val replacement = OverlayRect(parent.left, parent.top, parent.left + width, parent.top + replacementHeight)
                if (!replacement.intersects(b) && input.imeBounds?.let(replacement::intersects) != true) {
                    return OverlayPlacementResult.Placed(
                        OverlayPlacement(replacement, OverlayPresentation.REPLACE_WITH_BACK, h > replacementHeight, replacementHeight),
                    )
                }
            }
        }
        return OverlayPlacementResult.Unavailable
    }
}
