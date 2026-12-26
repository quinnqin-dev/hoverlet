package com.example.hoverlet

import com.example.hoverlet.accessibility.ScanBudget
import com.example.hoverlet.accessibility.ScanClock
import com.example.hoverlet.accessibility.ScanClockBudget
import com.example.hoverlet.accessibility.ScanGoal
import com.example.hoverlet.accessibility.ScanPolicy
import com.example.hoverlet.accessibility.ScanTermination
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScanPolicyTest {
    private val budget = ScanBudget(softBudgetMs = 100, hardBudgetMs = 500)

    @Test fun windowOnlyStopsAfterRootOnly() {
        val state = ScanPolicy.State(visitedNodes = 1)
        assertTrue(ScanPolicy.shouldStopEarly(ScanGoal.WINDOW_ONLY, state))
        assertFalse(ScanPolicy.shouldStopEarly(ScanGoal.EDITOR, state))
    }

    @Test fun editorDoesNotStopAtFirstFocusedEditorBecauseAmbiguityRequiresFullScan() {
        val state = ScanPolicy.State(visitedNodes = 5, focusedEditorSeen = true)
        assertFalse(ScanPolicy.shouldStopEarly(ScanGoal.EDITOR, state))
        assertFalse(ScanPolicy.goalSatisfied(ScanGoal.EDITOR, state))
        assertFalse(ScanPolicy.shouldStopForSoftBudget(ScanGoal.EDITOR, budget, state.copy(elapsedMs = 101)))
        assertFalse(ScanPolicy.shouldStopForSoftBudget(ScanGoal.EDITOR, budget, state.copy(elapsedMs = 499)))
    }

    @Test fun replyContextDoesNotStopBeforeAllVisibleMessagesAreCollected() {
        val state = ScanPolicy.State(visitedNodes = 10, focusedEditorSeen = true, visibleContentSeen = 10)
        assertFalse(ScanPolicy.shouldStopEarly(ScanGoal.REPLY_CONTEXT, state))
        assertFalse(ScanPolicy.shouldStopForSoftBudget(ScanGoal.REPLY_CONTEXT, budget, state.copy(elapsedMs = 300)))
    }

    @Test fun hardBudgetAlwaysStopsNonDiagnosticGoals() {
        val state = ScanPolicy.State(visitedNodes = 10, elapsedMs = 500)
        assertEquals(ScanTermination.HARD_BUDGET, ScanPolicy.preVisitTermination(budget, state))
        assertEquals(ScanTermination.HARD_BUDGET, ScanPolicy.preVisitTermination(budget, state.copy(elapsedMs = 501)))
    }

    @Test fun cancellationAndLimitsPrecedeTimeBudget() {
        val state = ScanPolicy.State(visitedNodes = 10, elapsedMs = 600, cancelled = true)
        assertEquals(ScanTermination.CANCELLED, ScanPolicy.preVisitTermination(budget, state))
        val small = ScanBudget(maxDepth = 2, maxNodes = 3, softBudgetMs = 100, hardBudgetMs = 500)
        assertEquals(ScanTermination.NODE_LIMIT, ScanPolicy.preVisitTermination(small, ScanPolicy.State(visitedNodes = 3)))
        assertEquals(ScanTermination.DEPTH_LIMIT, ScanPolicy.preVisitTermination(small, ScanPolicy.State(visitedNodes = 2, nextDepth = 3)))
        assertEquals(null, ScanPolicy.preVisitTermination(small, ScanPolicy.State(visitedNodes = 2, nextDepth = 2)))
    }

    @Test fun regionScanReachesLaterTextUntilTheHardDeadline() {
        val state = ScanPolicy.State(visitedNodes = 100, nextDepth = 12, visibleContentSeen = 10, elapsedMs = 499)
        assertFalse(ScanPolicy.shouldStopEarly(ScanGoal.REGION_TEXT, state))
        assertFalse(ScanPolicy.shouldStopForSoftBudget(ScanGoal.REGION_TEXT, budget, state))
        assertEquals(null, ScanPolicy.preVisitTermination(budget, state))
        assertEquals(ScanTermination.HARD_BUDGET, ScanPolicy.preVisitTermination(budget, state.copy(elapsedMs = 500)))
    }

    @Test fun diagnosticsNeverStopsOnSoftBudget() {
        val state = ScanPolicy.State(visitedNodes = 1, focusedEditorSeen = true, elapsedMs = 100)
        assertFalse(ScanPolicy.shouldStopForSoftBudget(ScanGoal.DIAGNOSTICS, budget, state))
        assertFalse(ScanPolicy.shouldStopForSoftBudget(ScanGoal.REGION_TEXT, budget, state))
    }

    @Test fun clockBudgetMatchesPolicyPreVisitBehavior() {
        val clockBudget = ScanClockBudget(budget, ScanClock { 0L })
        assertEquals(null, clockBudget.checkBeforeVisit(0, 0))
    }
}
