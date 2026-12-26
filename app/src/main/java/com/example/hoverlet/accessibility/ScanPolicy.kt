package com.example.hoverlet.accessibility

/**
 * Pure scan-policy decisions shared by the Android tree scanner and JVM unit tests.
 *
 * Early termination is only allowed when it cannot hide ambiguity or conversation content:
 * WINDOW_ONLY needs the root metadata only, while EDITOR (multiple editors / search fields) and
 * REPLY_CONTEXT (visible messages) must inspect the whole reachable tree unless a budget forces
 * a fail-closed stop.
 */
object ScanPolicy {
    data class State(
        val visitedNodes: Int = 0,
        val nextDepth: Int = 0,
        val focusedEditorSeen: Boolean = false,
        val visibleContentSeen: Int = 0,
        val elapsedMs: Long = 0L,
        val cancelled: Boolean = false,
    )

    /** Termination reason that prevents visiting the next node; null means continue. */
    fun preVisitTermination(budget: ScanBudget, state: State): ScanTermination? = when {
        state.cancelled -> ScanTermination.CANCELLED
        state.elapsedMs >= budget.hardBudgetMs -> ScanTermination.HARD_BUDGET
        state.visitedNodes >= budget.maxNodes -> ScanTermination.NODE_LIMIT
        state.nextDepth > budget.maxDepth -> ScanTermination.DEPTH_LIMIT
        else -> null
    }

    /** True when the active goal is already satisfied by collected facts. */
    fun goalSatisfied(goal: ScanGoal, state: State): Boolean = when (goal) {
        ScanGoal.WINDOW_ONLY -> true
        // A single focused editor is not enough: another focused editor or a search field later
        // in the tree must still be discovered so classification can fail closed.
        ScanGoal.EDITOR,
        // Reply needs all visible conversation nodes, not just the first few.
        ScanGoal.REPLY_CONTEXT,
        ScanGoal.REGION_TEXT,
        ScanGoal.DIAGNOSTICS -> false
    }

    /**
     * Soft-budget stop before visiting the next node. Only allowed for non-diagnostic goals that
     * are already satisfied; otherwise scanning continues cooperatively until the hard budget.
     */
    fun shouldStopForSoftBudget(goal: ScanGoal, budget: ScanBudget, state: State): Boolean =
        goal != ScanGoal.DIAGNOSTICS && state.elapsedMs >= budget.softBudgetMs && goalSatisfied(goal, state)

    /** Whether visiting [state.visitedNodes] is enough to finish the scan without truncation. */
    fun shouldStopEarly(goal: ScanGoal, state: State): Boolean =
        goal == ScanGoal.WINDOW_ONLY && goalSatisfied(goal, state)
}
