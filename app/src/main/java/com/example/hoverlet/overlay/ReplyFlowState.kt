package com.example.hoverlet.overlay

/** Pure state machine for the directed reply gesture and its temporary style selection. */
enum class ReplyGesturePhase { IDLE, PRESSING, DRAGGING, LOCKED, RELEASING }

sealed interface ReplyReleaseDecision {
    data class Generate(val targetId: Int, val styleId: String) : ReplyReleaseDecision
    data class Cancel(val reason: String) : ReplyReleaseDecision
}

data class ReplyFlowState(
    val phase: ReplyGesturePhase = ReplyGesturePhase.IDLE,
    val temporaryStyleId: String? = null,
    val targetId: Int? = null,
    val cancelled: Boolean = false,
    val token: Long = 0L,
) {
    fun withTemporaryStyle(styleId: String?): ReplyFlowState =
        copy(temporaryStyleId = styleId?.takeIf { it.isNotBlank() }, cancelled = false)

    fun beginPress(): ReplyFlowState = copy(
        phase = ReplyGesturePhase.PRESSING,
        targetId = null,
        cancelled = false,
    )

    fun startDrag(defaultStyleId: String): ReplyFlowState = copy(
        phase = ReplyGesturePhase.DRAGGING,
        temporaryStyleId = temporaryStyleId ?: defaultStyleId,
        cancelled = false,
    )

    fun updateTarget(targetId: Int?): ReplyFlowState = copy(
        phase = when {
            cancelled -> ReplyGesturePhase.IDLE
            targetId != null -> ReplyGesturePhase.LOCKED
            phase == ReplyGesturePhase.DRAGGING || phase == ReplyGesturePhase.LOCKED -> ReplyGesturePhase.DRAGGING
            else -> phase
        },
        targetId = targetId,
    )

    fun release(): ReplyReleaseDecision {
        if (cancelled || targetId == null) return ReplyReleaseDecision.Cancel(if (cancelled) "cancelled" else "no_target")
        return ReplyReleaseDecision.Generate(
            targetId = targetId,
            styleId = temporaryStyleId ?: "auto",
        )
    }

    fun cancel(): ReplyFlowState = copy(phase = ReplyGesturePhase.IDLE, targetId = null, cancelled = true)

    /** Completes/cancels the gesture; temporary style never persists past this point. */
    fun finish(): ReplyFlowState = copy(
        phase = ReplyGesturePhase.IDLE,
        temporaryStyleId = null,
        targetId = null,
        cancelled = false,
    )
}

/** Keeps the temporary style local to one gesture and clears it after selection or dismissal. */
class ReplyStyleSession {
    private var temporaryStyleId: String? = null

    fun select(styleId: String) {
        temporaryStyleId = styleId
    }

    fun current(defaultStyleId: String): String = temporaryStyleId ?: defaultStyleId

    fun clear() {
        temporaryStyleId = null
    }

    val hasTemporarySelection: Boolean get() = temporaryStyleId != null
}
