package com.example.hoverlet.accessibility

/** Point in screen pixels supplied by the active pointer gesture. */
data class TargetPoint(val x: Int, val y: Int)

/** Snapshot of a candidate message rectangle used for magnetic selection. */
data class TargetCandidate(
    val id: Int,
    val bounds: IntRect,
)

data class TargetSelection(
    val targetId: Int?,
    val snapped: Boolean,
    val changed: Boolean,
)

/**
 * Pure geometric target selection with magnetic snap and hysteresis. It never touches
 * accessibility nodes: callers capture candidates once when the gesture begins and feed only
 * pointer coordinates on each move event.
 */
class TargetSelector(
    private val candidates: List<TargetCandidate>,
    private val snapPaddingPx: Int = 32,
    private val hysteresisPx: Int = 14,
) {
    private var currentId: Int? = null

    val currentTargetId: Int? get() = currentId

    fun select(point: TargetPoint): TargetSelection {
        val scored = candidates.mapNotNull { candidate ->
            val distance = distanceToRect(point, candidate.bounds)
            if (distance > snapPaddingPx) null else candidate to distance
        }
        val nearest = scored.minByOrNull { it.second }
        var nextId = nearest?.first?.id
        // Look the locked candidate up directly: a candidate outside the snap padding is filtered
        // out of `scored`, yet it may still be inside the hysteresis margin and must keep the lock.
        val current = currentId?.let { id -> candidates.firstOrNull { it.id == id }?.let { it to distanceToRect(point, it.bounds) } }
        if (current != null) {
            if (nextId == null) {
                // Still inside the hysteresis margin around the locked target: keep the lock until
                // the pointer clearly leaves the snap area.
                if (current.second <= snapPaddingPx + hysteresisPx) nextId = current.first.id
            } else if (nextId != current.first.id) {
                // Require the challenger to be meaningfully closer so adjacent message borders do not
                // oscillate under small finger movements.
                if (nearest!!.second + hysteresisPx >= current.second) {
                    nextId = current.first.id
                }
            }
        }
        val changed = nextId != currentId
        currentId = nextId
        return TargetSelection(targetId = nextId, snapped = nextId != null, changed = changed)
    }

    fun clear(): TargetSelection {
        val changed = currentId != null
        currentId = null
        return TargetSelection(targetId = null, snapped = false, changed = changed)
    }

    private fun distanceToRect(point: TargetPoint, rect: IntRect): Int {
        if (!rect.hasPositiveArea()) return Int.MAX_VALUE
        val dx = when {
            point.x < rect.left -> rect.left - point.x
            point.x > rect.right -> point.x - rect.right
            else -> 0
        }
        val dy = when {
            point.y < rect.top -> rect.top - point.y
            point.y > rect.bottom -> point.y - rect.bottom
            else -> 0
        }
        return dx + dy
    }
}
