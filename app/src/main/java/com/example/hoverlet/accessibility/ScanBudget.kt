package com.example.hoverlet.accessibility

/** Centralized, feature-independent scan limits. Every traversal reads these defaults instead of keeping private caps. */
data class ScanBudget(
    val maxDepth: Int = 120,
    val maxNodes: Int = 10_000,
    val softBudgetMs: Long = 300L,
    val hardBudgetMs: Long = 1500L,
) {
    init {
        require(maxDepth >= 0) { "maxDepth must be non-negative" }
        require(maxNodes >= 0) { "maxNodes must be non-negative" }
        require(softBudgetMs >= 0L) { "softBudgetMs must be non-negative" }
        require(hardBudgetMs >= softBudgetMs) { "hardBudgetMs must not be shorter than softBudgetMs" }
    }

    companion object {
        const val DIAGNOSTICS_DEBOUNCE_MS = 200L
    }
}

object ScanBudgets {
    /** Global defaults requested for every feature; not tuned to individual apps. */
    val DEFAULT = ScanBudget(
        maxDepth = 120,
        maxNodes = 10_000,
        softBudgetMs = 300L,
        hardBudgetMs = 1500L,
    )
}

/** Why a traversal stopped. COMPLETED means the whole reachable tree inside the limits was visited. */
enum class ScanTermination {
    COMPLETED,
    SOFT_BUDGET,
    HARD_BUDGET,
    DEPTH_LIMIT,
    NODE_LIMIT,
    CANCELLED,
    ROOT_UNAVAILABLE,
    WINDOW_CHANGED;

    val isTruncated: Boolean
        get() = this == DEPTH_LIMIT || this == NODE_LIMIT || this == SOFT_BUDGET || this == HARD_BUDGET ||
            this == CANCELLED || this == WINDOW_CHANGED
}

/** What a feature is trying to learn from one traversal. */
enum class ScanGoal {
    /** Application/window recognition only; window metadata is enough, no full tree walk. */
    WINDOW_ONLY,

    /** Locate and validate the target editor, then stop. */
    EDITOR,

    /** Locate the editor and collect visible recent conversation text from the same traversal. */
    REPLY_CONTEXT,

    /** Collect visible text in a region without requiring an editor. */
    REGION_TEXT,

    /** One traversal supplies window, input and content counts for every diagnostics row. */
    DIAGNOSTICS,
}

data class ScanStats(
    val depth: Int = 0,
    val nodes: Int = 0,
    val textNodes: Int = 0,
    val editableNodes: Int = 0,
    val elapsedMs: Long = 0L,
    val termination: ScanTermination = ScanTermination.COMPLETED,
) {
    val truncated: Boolean get() = termination.isTruncated
}

/** Injectable clock so traversal deadlines can be unit tested without real sleeping. */
fun interface ScanClock {
    fun nowMs(): Long

    companion object {
        val Realtime = ScanClock { android.os.SystemClock.elapsedRealtime() }
    }
}

/** Cooperative cancellation checked between node visits; never interrupts an in-flight binder call. */
fun interface ScanCancellation {
    fun isCancelled(): Boolean

    companion object {
        val None = ScanCancellation { false }
        fun of(job: kotlinx.coroutines.Job?): ScanCancellation = ScanCancellation { job?.isActive == false }
    }
}

/** Pure deadline helper shared by the Android scanner and JVM tests. */
class ScanClockBudget(
    private val budget: ScanBudget,
    private val clock: ScanClock,
    private val cancellation: ScanCancellation = ScanCancellation.None,
) {
    private val startedAtMs = clock.nowMs()

    fun elapsedMs(): Long = (clock.nowMs() - startedAtMs).coerceAtLeast(0L)

    /** Returns the termination reason when the scan must stop before visiting another node. */
    fun checkCancellation(): ScanTermination? =
        if (cancellation.isCancelled()) ScanTermination.CANCELLED else null

    fun hardDeadlineReached(): Boolean = elapsedMs() >= budget.hardBudgetMs

    fun softDeadlineReached(): Boolean = elapsedMs() >= budget.softBudgetMs

    /** Returns a limit termination if a node count or depth cannot be exceeded. */
    fun checkNodeLimit(visitedNodes: Int, nextDepth: Int): ScanTermination? = when {
        visitedNodes >= budget.maxNodes -> ScanTermination.NODE_LIMIT
        nextDepth > budget.maxDepth -> ScanTermination.DEPTH_LIMIT
        else -> null
    }

    fun checkBeforeVisit(visitedNodes: Int, nextDepth: Int): ScanTermination? =
        checkCancellation()
            ?: if (hardDeadlineReached()) ScanTermination.HARD_BUDGET else null
            ?: checkNodeLimit(visitedNodes, nextDepth)
}
