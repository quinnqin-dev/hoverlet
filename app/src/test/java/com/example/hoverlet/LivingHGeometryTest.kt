package com.example.hoverlet

import com.example.hoverlet.overlay.LivingHGeometry
import com.example.hoverlet.settings.BubbleAppearance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.hypot

class LivingHGeometryTest {
    private val sizes = listOf(36, 48, 52, 64, 72)
    private val phases = (0 until 360 step 3).map { Math.toRadians(it.toDouble()).toFloat() }

    private fun samplePath(
        part: LivingHGeometry.Part,
        phase: Float,
        amplitude: Float,
        steps: Int = 24,
    ): List<Pair<Float, Float>> {
        val buffer = FloatArray(LivingHGeometry.base(part).size)
        LivingHGeometry.fillMorphed(part, phase, amplitude, buffer)
        val points = ArrayList<Pair<Float, Float>>(LivingHGeometry.segmentCount(part) * (steps + 1))
        var i = 0
        while (i < buffer.size) {
            for (j in 0..steps) {
                points += LivingHGeometry.sampleCubic(
                    buffer[i], buffer[i + 1], buffer[i + 2], buffer[i + 3],
                    buffer[i + 4], buffer[i + 5], buffer[i + 6], buffer[i + 7], j / steps.toFloat(),
                )
            }
            i += 8
        }
        return points
    }

    @Test
    fun zeroAmplitudeOutputsMatchStaticVectorPaths() {
        for (part in LivingHGeometry.Part.entries) {
            val base = LivingHGeometry.base(part)
            val out = FloatArray(base.size)
            LivingHGeometry.fillMorphed(part, 1.7f, 0f, out)
            assertTrue(base.contentEquals(out))
        }
    }

    @Test
    fun staticLogoKeepsOriginalVisualProportion() {
        val points = LivingHGeometry.Part.entries.flatMap { samplePath(it, 0f, 0f, 48) }
        val minX = points.minOf { it.first }
        val maxX = points.maxOf { it.first }
        val minY = points.minOf { it.second }
        val maxY = points.maxOf { it.second }
        val viewToBall = BubbleAppearance.LOGO_VIEW_FRACTION / LivingHGeometry.VIEWBOX
        val widthFraction = (maxX - minX) * viewToBall
        val heightFraction = (maxY - minY) * viewToBall
        assertTrue("static width fraction=$widthFraction", widthFraction in 0.74f..0.80f)
        assertTrue("static height fraction=$heightFraction", heightFraction in 0.68f..0.74f)
    }

    @Test
    fun everyMorphPhaseStaysInsideTheBallAtAllSizes() {
        for (size in sizes) {
            val logoPx = size * BubbleAppearance.LOGO_VIEW_FRACTION
            val transform = LivingHGeometry.transform(logoPx, logoPx)
            val ballRadius = size / 2f
            for (phase in phases) {
                var minX = Float.MAX_VALUE
                var maxX = -Float.MAX_VALUE
                var minY = Float.MAX_VALUE
                var maxY = -Float.MAX_VALUE
                for (part in LivingHGeometry.Part.entries) {
                    for ((x, y) in samplePath(part, phase, 1f)) {
                        val dx = (x - LivingHGeometry.CENTER) * transform.scale
                        val dy = (y - LivingHGeometry.CENTER) * transform.scale
                        val radius = hypot(dx, dy)
                        assertTrue("size=$size phase=$phase part=$part r=$radius", radius <= ballRadius - 0.5f)
                        minX = minOf(minX, dx); maxX = maxOf(maxX, dx)
                        minY = minOf(minY, dy); maxY = maxOf(maxY, dy)
                    }
                }
                val widthFraction = (maxX - minX) / size
                val heightFraction = (maxY - minY) / size
                assertTrue("size=$size phase=$phase animated width=$widthFraction", widthFraction in 0.72f..0.82f)
                assertTrue("size=$size phase=$phase animated height=$heightFraction", heightFraction in 0.70f..0.84f)
                val centerX = (minX + maxX) / 2f
                val centerY = (minY + maxY) / 2f
                assertTrue("size=$size phase=$phase centerX=$centerX", abs(centerX) < size * 0.07f)
                assertTrue("size=$size phase=$phase centerY=$centerY", abs(centerY) < size * 0.08f)
            }
        }
    }

    @Test
    fun leftAndRightRibbonsMoveIndependentlyWithOppositePhase() {
        fun pointShift(part: LivingHGeometry.Part, x: Float, y: Float, phase: Float): Pair<Float, Float> {
            val base = FloatArray(LivingHGeometry.base(part).size)
            val moved = FloatArray(base.size)
            LivingHGeometry.fillMorphed(part, 0f, 0f, base)
            LivingHGeometry.fillMorphed(part, phase, 1f, moved)
            for (i in base.indices step 2) {
                if (base[i] == x && base[i + 1] == y) return (moved[i] - x) to (moved[i + 1] - y)
            }
            error("point ($x,$y) not found in $part")
        }
        val half = (PI / 2).toFloat()
        // At the same phase the left and right strokes bend in opposite vertical directions,
        // and each moves by a clearly visible amount.
        val leftBottom = pointShift(LivingHGeometry.Part.LEFT, 57f, 344f, half)
        val rightBottom = pointShift(LivingHGeometry.Part.RIGHT, 267f, 350f, half)
        val leftTop = pointShift(LivingHGeometry.Part.LEFT, 113f, 119f, half)
        val rightTop = pointShift(LivingHGeometry.Part.RIGHT, 317f, 132f, half)
        assertTrue("leftBottom=$leftBottom", abs(leftBottom.second) > 10f)
        assertTrue("rightBottom=$rightBottom", abs(rightBottom.second) > 10f)
        assertTrue("vertical strokes should be out of phase", leftBottom.second * rightBottom.second < 0f)
        assertTrue("top curves should be out of phase", leftTop.second * rightTop.second < 0f)
        // The connecting ribbon stays attached to both strokes at the shared joints
        // (bottom-left around y≈340 and upper-right around y≈145).
        val leftJoin = pointShift(LivingHGeometry.Part.RIBBON, 59f, 335f, half)
        val rightJoin = pointShift(LivingHGeometry.Part.RIBBON, 454f, 155f, half)
        val rightJoint = pointShift(LivingHGeometry.Part.RIGHT, 455f, 137f, half)
        assertTrue("leftJoin=$leftJoin leftBottom=$leftBottom", leftJoin.second * leftBottom.second > 0f)
        assertTrue("rightJoin=$rightJoin rightJoint=$rightJoint", rightJoin.second * rightJoint.second > 0f)
        val jointGapLeft = hypot(leftJoin.first - leftBottom.first, leftJoin.second - leftBottom.second)
        val jointGapRight = hypot(rightJoin.first - rightJoint.first, rightJoin.second - rightJoint.second)
        assertTrue("left joint gap=$jointGapLeft", jointGapLeft < 12f)
        assertTrue("right joint gap=$jointGapRight", jointGapRight < 12f)
    }

    @Test
    fun maxDisplacementIsVisibleButBounded() {
        for (part in LivingHGeometry.Part.entries) {
            val base = FloatArray(LivingHGeometry.base(part).size)
            val out = FloatArray(base.size)
            LivingHGeometry.fillMorphed(part, 0f, 0f, base)
            var maxShift = 0f
            for (phase in phases) {
                LivingHGeometry.fillMorphed(part, phase, 1f, out)
                for (i in base.indices step 2) {
                    val d = hypot(out[i] - base[i], out[i + 1] - base[i + 1])
                    if (d > maxShift) maxShift = d
                }
            }
            assertTrue("part=$part maxShift=$maxShift", maxShift in 8f..48f)
        }
    }

    @Test
    fun transformIsCenteredAndNeverShrinksTheViewbox() {
        val s = LivingHGeometry.transform(480f, 480f)
        assertEquals(480f / LivingHGeometry.VIEWBOX, s.scale, 0.0001f)
        assertEquals(0f, s.offsetX, 0.001f)
        assertEquals(0f, s.offsetY, 0.001f)
        val t = LivingHGeometry.transform(120f, 64f)
        assertTrue(abs(t.centerX - 60f) < .001f)
        assertTrue(abs(t.centerY - 32f) < .001f)
    }
}
