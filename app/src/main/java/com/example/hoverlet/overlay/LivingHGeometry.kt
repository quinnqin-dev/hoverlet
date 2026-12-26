package com.example.hoverlet.overlay

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin

/**
 * Shared 512-unit viewbox, base vector paths and bounded local morph for the Living H logo.
 *
 * The viewbox mapping is identical to the static `brand_h_logo_vector` drawable: the logo is
 * never scaled down as a whole. Only individual cubic control points move, and any control point
 * that would leave the safe circle inside the view is pulled back along its own radius.
 */
object LivingHGeometry {
    const val VIEWBOX = 512f
    const val CENTER = 256f

    /** Largest radius (in viewbox units) a morphed control point may reach. */
    const val SAFE_RADIUS = 254f
    const val MORPH_AMPLITUDE = 26f
    const val MORPH_SWAY = 6f
    private const val WARP = 1.25f * PI.toFloat()

    enum class Part { LEFT, RIGHT, RIBBON }

    data class Transform(
        val scale: Float,
        val offsetX: Float,
        val offsetY: Float,
        val centerX: Float,
        val centerY: Float,
    )

    // Base paths copied from res/drawable/brand_h_logo_vector.xml (512 x 512 viewport).
    // Every entry is one cubic segment: p0.x, p0.y, c1.x, c1.y, c2.x, c2.y, p3.x, p3.y.
    private val LEFT_BASE = floatArrayOf(
        57f, 344f, 74f, 273f, 96f, 179f, 113f, 119f,
        113f, 119f, 124f, 80f, 151f, 70f, 181f, 77f,
        181f, 77f, 218f, 86f, 255f, 108f, 249f, 150f,
        249f, 150f, 239f, 211f, 215f, 308f, 197f, 373f,
        197f, 373f, 186f, 417f, 167f, 439f, 136f, 438f,
        136f, 438f, 101f, 437f, 68f, 416f, 58f, 383f,
        58f, 383f, 54f, 371f, 54f, 357f, 57f, 344f,
    )
    private val RIGHT_BASE = floatArrayOf(
        267f, 350f, 280f, 288f, 301f, 190f, 317f, 132f,
        317f, 132f, 330f, 88f, 359f, 71f, 390f, 75f,
        390f, 75f, 426f, 80f, 458f, 102f, 455f, 137f,
        455f, 137f, 451f, 178f, 430f, 259f, 413f, 330f,
        413f, 330f, 401f, 379f, 391f, 414f, 368f, 431f,
        368f, 431f, 341f, 451f, 300f, 434f, 280f, 410f,
        280f, 410f, 265f, 393f, 262f, 373f, 267f, 350f,
    )
    private val RIBBON_BASE = floatArrayOf(
        59f, 335f, 91f, 285f, 128f, 247f, 183f, 226f,
        183f, 226f, 224f, 210f, 270f, 215f, 316f, 208f,
        316f, 208f, 365f, 200f, 405f, 177f, 442f, 149f,
        442f, 149f, 450f, 143f, 455f, 146f, 454f, 155f,
        454f, 155f, 451f, 188f, 434f, 225f, 401f, 250f,
        401f, 250f, 363f, 279f, 323f, 294f, 276f, 299f,
        276f, 299f, 226f, 304f, 181f, 296f, 143f, 312f,
        143f, 312f, 108f, 326f, 80f, 352f, 59f, 377f,
        59f, 377f, 55f, 363f, 55f, 349f, 59f, 335f,
    )

    fun base(part: Part): FloatArray = when (part) {
        Part.LEFT -> LEFT_BASE
        Part.RIGHT -> RIGHT_BASE
        Part.RIBBON -> RIBBON_BASE
    }

    fun segmentCount(part: Part): Int = base(part).size / 8

    /** Same viewbox mapping as the static 512-unit logo; no logo-wide shrink. */
    fun transform(width: Float, height: Float): Transform {
        val scale = min(width, height) / VIEWBOX
        val cx = width / 2f
        val cy = height / 2f
        return Transform(scale, cx - VIEWBOX * scale / 2f, cy - VIEWBOX * scale / 2f, cx, cy)
    }

    /**
     * Writes the morphed cubic segments for [part] at [phase] into [out] (8 floats per segment).
     * [amplitude] scales the displacement so the run can ease in from the original shape.
     * The output buffer is reused by the view; no allocation happens here.
     */
    fun fillMorphed(part: Part, phase: Float, amplitude: Float, out: FloatArray) {
        val src = base(part)
        require(out.size >= src.size) { "output buffer too small" }
        if (amplitude <= 0f) {
            src.copyInto(out, 0, 0, src.size)
            return
        }
        var i = 0
        while (i < src.size) {
            var j = 0
            while (j < 8) {
                morphPoint(part, src[i + j], src[i + j + 1], phase, amplitude, out, i + j)
                j += 2
            }
            i += 8
        }
    }

    private fun morphPoint(
        part: Part,
        x: Float,
        y: Float,
        phase: Float,
        amplitude: Float,
        out: FloatArray,
        index: Int,
    ) {
        val local = when (part) {
            Part.LEFT -> ((y - 70f) / 381f).coerceIn(0f, 1f) * WARP
            Part.RIGHT -> ((y - 70f) / 381f).coerceIn(0f, 1f) * WARP + PI.toFloat()
            // The connecting ribbon blends from the left stroke's phase at its left end to the
            // right stroke's phase at its right end, so both joins stay attached while moving.
            Part.RIBBON -> ((y - 70f) / 381f).coerceIn(0f, 1f) * WARP +
                ((x - 59f) / 395f).coerceIn(0f, 1f) * PI.toFloat()
        }
        val p = phase + local
        var nx = x + MORPH_SWAY * cos(p) * amplitude
        var ny = y + MORPH_AMPLITUDE * sin(p) * amplitude
        val dx = nx - CENTER
        val dy = ny - CENTER
        val distance = hypot(dx, dy)
        if (distance > SAFE_RADIUS) {
            val ratio = SAFE_RADIUS / distance
            nx = CENTER + dx * ratio
            ny = CENTER + dy * ratio
        }
        out[index] = nx
        out[index + 1] = ny
    }

    fun sampleCubic(x0: Float, y0: Float, x1: Float, y1: Float, x2: Float, y2: Float, x3: Float, y3: Float, t: Float): Pair<Float, Float> {
        val mt = 1f - t
        val a = mt * mt * mt
        val b = 3f * mt * mt * t
        val c = 3f * mt * t * t
        val d = t * t * t
        return (a * x0 + b * x1 + c * x2 + d * x3) to (a * y0 + b * y1 + c * y2 + d * y3)
    }

    fun viewPointInsideBall(x: Float, y: Float, width: Float, height: Float): Boolean {
        val t = transform(width, height)
        val dx = (x - CENTER) * t.scale
        val dy = (y - CENTER) * t.scale
        return hypot(dx, dy) <= SAFE_RADIUS * t.scale + .001f
    }
}
