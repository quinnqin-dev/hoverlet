package com.example.hoverlet

import com.example.hoverlet.ui.actions.reorderDragTarget
import org.junit.Assert.assertEquals
import org.junit.Test

class ActionDragReorderTest {
    @Test fun crossesUnequalRowsDownAndUp() {
        val order = listOf("a", "b", "c")
        val heights = mapOf("a" to 40f, "b" to 80f, "c" to 30f)

        assertEquals(1, reorderDragTarget(order, 0, 44f, heights, 96f, 8f).targetIndex)
        val downBeforeSecondThreshold = reorderDragTarget(order, 0, 106f, heights, 96f, 8f)
        assertEquals(1, downBeforeSecondThreshold.targetIndex)
        val downAcrossBothRows = reorderDragTarget(order, 0, 107f, heights, 96f, 8f)
        assertEquals(2, downAcrossBothRows.targetIndex)
        assertEquals(-19f, downAcrossBothRows.remainingOffsetPx, 0f)
        assertEquals(1, reorderDragTarget(order, 2, -44f, heights, 96f, 8f).targetIndex)
        val upBeforeSecondThreshold = reorderDragTarget(order, 2, -111f, heights, 96f, 8f)
        assertEquals(1, upBeforeSecondThreshold.targetIndex)
        val upAcrossBothRows = reorderDragTarget(order, 2, -112f, heights, 96f, 8f)
        assertEquals(0, upAcrossBothRows.targetIndex)
        assertEquals(24f, upAcrossBothRows.remainingOffsetPx, 0f)
    }

    @Test fun exactThresholdAndBoundaryAreHandled() {
        val order = listOf("a", "b")
        val heights = mapOf("b" to 40f)

        assertEquals(1, reorderDragTarget(order, 0, 24f, heights, 96f, 8f).targetIndex)
        val atBoundary = reorderDragTarget(order, 1, 100f, heights, 96f, 8f)
        assertEquals(1, atBoundary.targetIndex)
        assertEquals(100f, atBoundary.remainingOffsetPx, 0f)
    }

    @Test fun missingMeasurementsUseFallbackHeight() {
        val result = reorderDragTarget(listOf("a", "b"), 0, 52f, emptyMap(), 96f, 8f)
        assertEquals(1, result.targetIndex)
        assertEquals(-52f, result.remainingOffsetPx, 0f)
    }
}
