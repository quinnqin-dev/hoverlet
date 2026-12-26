package com.example.hoverlet

import com.example.hoverlet.accessibility.ScanBudget
import com.example.hoverlet.accessibility.ScanBudgets
import com.example.hoverlet.accessibility.ScanCancellation
import com.example.hoverlet.accessibility.ScanClock
import com.example.hoverlet.accessibility.ScanClockBudget
import com.example.hoverlet.accessibility.ScanTermination
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScanBudgetTest {
    @Test fun defaultsMatchGlobalLimits() {
        val budget = ScanBudgets.DEFAULT
        assertEquals(120, budget.maxDepth)
        assertEquals(10_000, budget.maxNodes)
        assertEquals(300L, budget.softBudgetMs)
        assertEquals(1500L, budget.hardBudgetMs)
    }

    @Test fun detectsSoftDeadlineWithFakeClock() {
        var now = 10L
        val clock = ScanClock { now }
        val budget = ScanClockBudget(ScanBudget(softBudgetMs = 30, hardBudgetMs = 100), clock)
        assertFalse(budget.softDeadlineReached())
        now = 40L
        assertTrue(budget.softDeadlineReached())
        assertFalse(budget.hardDeadlineReached())
    }

    @Test fun hardDeadlineTerminatesBeforeNextVisit() {
        var now = 0L
        val budget = ScanClockBudget(ScanBudget(softBudgetMs = 10, hardBudgetMs = 20), ScanClock { now })
        now = 20L
        assertTrue(budget.hardDeadlineReached())
        assertEquals(ScanTermination.HARD_BUDGET, budget.checkBeforeVisit(0, 0))
    }

    @Test fun enforcesNodeAndDepthLimits() {
        val budget = ScanClockBudget(ScanBudget(maxDepth = 2, maxNodes = 3), ScanClock { 0L })
        assertEquals(ScanTermination.NODE_LIMIT, budget.checkNodeLimit(3, 1))
        assertEquals(ScanTermination.DEPTH_LIMIT, budget.checkNodeLimit(2, 3))
        assertEquals(null, budget.checkNodeLimit(2, 2))
    }

    @Test fun cancellationTerminatesBeforeVisit() {
        val budget = ScanClockBudget(ScanBudget(), ScanClock { 0L }, ScanCancellation { true })
        assertEquals(ScanTermination.CANCELLED, budget.checkBeforeVisit(0, 0))
    }

    @Test fun rejectsSoftBudgetLongerThanHardBudget() {
        try {
            ScanBudget(softBudgetMs = 11, hardBudgetMs = 10)
            throw AssertionError("Expected invalid budget to be rejected")
        } catch (_: IllegalArgumentException) {
            // Expected.
        }
    }
}
