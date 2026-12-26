package com.example.hoverlet.overlay

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.RectF
import android.view.View
import android.view.animation.LinearInterpolator

/**
 * Tiny native looping tutorial animation (~2.4s) for the two gestures.
 * It draws with Canvas and a single ValueAnimator; no video, GIF, OCR or extra dependency.
 */
class GestureTutorialView(
    context: Context,
    private val kind: String,
    private val palette: OverlayPalette,
) : View(context) {
    private val density = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3f * density
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val bubble = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = palette.surfaceVariant
        style = Paint.Style.FILL
    }
    private var progress = 0f
    private val animator = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 2500L
        repeatCount = 0
        interpolator = LinearInterpolator()
        addUpdateListener {
            progress = it.animatedValue as Float
            invalidate()
        }
    }

    init {
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (!animator.isStarted) animator.start()
    }

    override fun onDetachedFromWindow() {
        animator.cancel()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        val bubbleW = w * 0.64f
        val bubbleH = h * 0.18f
        val left = w * 0.08f
        val bubbles = listOf(
            RectF(left, h * 0.09f, left + bubbleW, h * 0.09f + bubbleH),
            RectF(w * 0.28f, h * 0.37f, w * 0.28f + bubbleW, h * 0.37f + bubbleH),
            RectF(left, h * 0.65f, left + bubbleW, h * 0.65f + bubbleH),
        )
        bubbles.forEach { canvas.drawRoundRect(it, it.height() / 2f, it.height() / 2f, bubble) }
        val accent = palette.primary
        if (kind == "reply" || kind == "translate_drag") {
            val startX = w * 0.90f
            val startY = h * 0.88f
            val target = bubbles[1]
            val endX = target.centerX()
            val endY = target.centerY()
            val t = (progress / 0.78f).coerceIn(0f, 1f)
            val eased = t * t * (3f - 2f * t)
            val px = startX + (endX - startX) * eased
            val py = startY + (endY - startY) * eased
            paint.color = Color.argb(64, Color.red(accent), Color.green(accent), Color.blue(accent))
            canvas.drawCircle(px, py, 12f * density, paint)
            paint.color = accent
            canvas.drawCircle(px, py, 7f * density, paint)
            if (progress > 0.72f) {
                val pulse = ((progress - 0.72f) / 0.28f).coerceIn(0f, 1f)
                stroke.color = accent
                stroke.pathEffect = DashPathEffect(floatArrayOf(8f * density, 6f * density), pulse * 18f * density)
                val pad = 4f * density
                val rect = RectF(target.left - pad, target.top - pad, target.right + pad, target.bottom + pad)
                canvas.drawRoundRect(rect, rect.height() / 2f, rect.height() / 2f, stroke)
                stroke.pathEffect = null
            }
        } else {
            val grow = (progress / 0.82f).coerceIn(0f, 1f)
            val box = RectF(
                w * 0.16f,
                bubbles[1].top - 4f * density,
                w * 0.92f,
                bubbles[1].top - 4f * density + (bubbles[2].bottom - bubbles[1].top + 12f * density) * grow,
            )
            stroke.color = accent
            stroke.pathEffect = DashPathEffect(floatArrayOf(8f * density, 6f * density), progress * 18f * density)
            canvas.drawRoundRect(box, 10f * density, 10f * density, stroke)
            stroke.pathEffect = null
        }
    }
}
