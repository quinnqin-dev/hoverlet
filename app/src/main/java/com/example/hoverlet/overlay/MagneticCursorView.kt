package com.example.hoverlet.overlay

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.RectF
import android.view.View
import android.view.animation.DecelerateInterpolator
import kotlin.math.max
import kotlin.math.min

/**
 * Single Windows-style magnetic cursor view reused for the whole reply drag gesture.
 * The owning controller adds it once when the gesture starts and removes it once at the end;
 * pointer moves only invalidate this view and never scan accessibility nodes or touch windows.
 */
class MagneticCursorView(context: Context, accent: Int) : View(context) {
    private val density = resources.displayMetrics.density
    private var accentColor = accent
    private val basePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        maskFilter = android.graphics.BlurMaskFilter(8f * density, android.graphics.BlurMaskFilter.Blur.NORMAL)
    }
    private val path = Path()
    private val highlightPath = Path()
    private val measure = PathMeasure()
    private val currentRect = RectF()
    private val targetRect = RectF()
    private val startRect = RectF()
    private var pointerX = 0f
    private var pointerY = 0f
    private var hasPointer = false
    private var targetAmount = 0f
    private var startAmount = 0f
    private var morphFraction = 1f
    private var shimmerPhase = 0f
    private var hasTarget = false

    private val morph = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 160L
        interpolator = DecelerateInterpolator()
        addUpdateListener {
            morphFraction = it.animatedValue as Float
            invalidate()
        }
    }
    private val shimmer = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 1400L
        repeatCount = ValueAnimator.INFINITE
        addUpdateListener {
            shimmerPhase = it.animatedValue as Float
            invalidate()
        }
    }

    init {
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        setLayerType(LAYER_TYPE_SOFTWARE, null)
    }

    fun setAccent(color: Int) {
        accentColor = color
        invalidate()
    }

    fun reset() {
        hasPointer = false
        hasTarget = false
        targetAmount = 0f
        startAmount = 0f
        morphFraction = 1f
        currentRect.setEmpty()
        targetRect.setEmpty()
        startRect.setEmpty()
        invalidate()
        if (isAttachedToWindow && !shimmer.isStarted) shimmer.start()
        if (morph.isStarted) morph.cancel()
    }

    fun updatePointer(x: Float, y: Float) {
        pointerX = x
        pointerY = y
        hasPointer = true
        if (!hasTarget) {
            invalidate()
        }
    }

    fun setTarget(bounds: RectF?, changed: Boolean) {
        if (bounds == null) {
            if (hasTarget) {
                hasTarget = false
                startAmount = targetAmount
                startRect.set(currentRect)
                morph.cancel()
                morph.removeAllUpdateListeners()
                morph.addUpdateListener {
                    val f = it.animatedValue as Float
                    morphFraction = 1f - f
                    targetAmount = startAmount * (1f - f)
                    invalidate()
                }
                morph.start()
            }
            return
        }
        val pad = 6f * density
        val next = RectF(bounds.left - pad, bounds.top - pad, bounds.right + pad, bounds.bottom + pad)
        if (hasTarget && !changed && next == targetRect) return
        hasTarget = true
        startRect.set(if (targetAmount > 0f) currentRect else circleCenterRect())
        startAmount = targetAmount
        targetRect.set(next)
        morph.cancel()
        morph.removeAllUpdateListeners()
        morph.addUpdateListener {
            val f = it.animatedValue as Float
            morphFraction = f
            targetAmount = startAmount + (1f - startAmount) * f
            invalidate()
        }
        morph.start()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (!shimmer.isStarted) shimmer.start()
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        if (shimmer.isStarted) shimmer.cancel()
        if (morph.isStarted) morph.cancel()
    }

    private fun radiusPx(): Float = 20f * density

    private fun circleCenterRect(): RectF {
        val r = radiusPx()
        return RectF(pointerX - r, pointerY - r, pointerX + r, pointerY + r)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (!hasPointer) return
        val circle = circleCenterRect()
        val base = if (targetAmount > 0f) {
            // Interpolate between the pointer ring and the snapped rounded rectangle.
            val from = if (hasTarget && startRect.isEmpty()) circle else startRect
            val to = if (hasTarget) targetRect else circle
            val eased = smoothStep(targetAmount)
            RectF(
                from.left + (to.left - from.left) * eased,
                from.top + (to.top - from.top) * eased,
                from.right + (to.right - from.right) * eased,
                from.bottom + (to.bottom - from.bottom) * eased,
            )
        } else {
            circle
        }
        currentRect.set(base)
        val radius = (1f - smoothStep(targetAmount)) * radiusPx() +
            smoothStep(targetAmount) * min(14f * density, min(base.width(), base.height()) * 0.22f)

        path.reset()
        path.addRoundRect(base, radius, radius, Path.Direction.CW)

        // Soft translucent fill so the highlighted message remains readable.
        fillPaint.color = colorWithAlpha(accentColor, (0.08f + 0.06f * smoothStep(targetAmount)) * 255f)
        canvas.drawPath(path, fillPaint)

        // Glow underlay.
        glowPaint.strokeWidth = 7f * density
        glowPaint.color = colorWithAlpha(accentColor, 48f)
        canvas.drawPath(path, glowPaint)

        // Base stroke.
        basePaint.strokeWidth = 2.6f * density
        basePaint.color = colorWithAlpha(accentColor, 225f)
        canvas.drawPath(path, basePaint)

        // Travelling shimmer segment only while snapped to a target.
        if (targetAmount > 0.25f) {
            measure.setPath(path, false)
            val length = measure.length
            if (length > 1f) {
                val seg = max(length * 0.18f, 30f * density).coerceAtMost(length * 0.5f)
                val start = (shimmerPhase * length) % length
                highlightPath.reset()
                val a = if (start + seg <= length) start else start - length
                var remaining = seg
                var cursor = start
                while (remaining > 0.5f) {
                    val end = min(cursor + remaining, length)
                    measure.getSegment(cursor, end, highlightPath, true)
                    remaining -= (end - cursor)
                    cursor = 0f
                }
                if (a < 0f) { /* wrapped segment already drawn from zero */ }
                basePaint.strokeWidth = 3.2f * density
                basePaint.color = Color.WHITE
                basePaint.alpha = (200f * smoothStep(targetAmount)).toInt()
                canvas.drawPath(highlightPath, basePaint)
            }
        }
    }

    private fun smoothStep(v: Float): Float {
        val c = v.coerceIn(0f, 1f)
        return c * c * (3f - 2f * c)
    }

    private fun colorWithAlpha(color: Int, alpha: Float): Int =
        Color.argb(alpha.coerceIn(0f, 255f).toInt(), Color.red(color), Color.green(color), Color.blue(color))
}
