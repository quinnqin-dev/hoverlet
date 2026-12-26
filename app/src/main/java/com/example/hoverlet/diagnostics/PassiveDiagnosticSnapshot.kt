package com.example.hoverlet.diagnostics

/** Passive cached observations only. Constructing/rendering this model never performs a check. */
enum class PassiveDiagnosticState { SUCCESS, WARNING, FAILURE, RUNNING, NOT_DETECTED, NOT_APPLICABLE }
enum class DiagnosticTone { GREEN, YELLOW, RED, GRAY }

data class PassiveStageObservation(
    val stage: DiagnosticStage,
    val state: PassiveDiagnosticState,
    val summary: DiagnosticReason,
    val reason: DiagnosticReason? = null,
    val appName: String? = null,
    val detectedAtMillis: Long? = null,
)

data class PassiveDiagnosticSnapshot(
    val observations: List<PassiveStageObservation>,
    /** Configuration presence does not imply a successful remote request. */
    val aiConfigured: Boolean,
    val aiVerifiedAtMillis: Long? = null,
) {
    init { require(observations.map { it.stage }.toSet().size == observations.size) }
    fun observation(stage: DiagnosticStage) = observations.firstOrNull { it.stage == stage }
    fun sanitizedReport(): String = buildString {
        appendLine("Hoverlet diagnostics")
        appendLine("AI configured: ${if (aiConfigured) "yes" else "no"}")
        appendLine("AI verified: ${aiVerifiedAtMillis?.let(::safeTime) ?: "not detected"}")
        DiagnosticStage.values().forEach { stage ->
            val o = observation(stage)
            if (o == null) appendLine("${stage.passiveKey()}: NOT_DETECTED")
            else appendLine("${stage.passiveKey()}: ${o.state.name}; summary=${o.summary.name}; reason=${o.reason?.name ?: "NONE"}; app=${safeApp(o.appName)}; at=${o.detectedAtMillis?.let(::safeTime) ?: "not detected"}")
        }
    }.trimEnd()

    companion object {
        fun empty(aiConfigured: Boolean = false) = PassiveDiagnosticSnapshot(emptyList(), aiConfigured)
        fun tone(state: PassiveDiagnosticState): DiagnosticTone = when (state) {
            PassiveDiagnosticState.SUCCESS -> DiagnosticTone.GREEN
            PassiveDiagnosticState.WARNING -> DiagnosticTone.YELLOW
            PassiveDiagnosticState.FAILURE -> DiagnosticTone.RED
            PassiveDiagnosticState.RUNNING -> DiagnosticTone.GRAY
            PassiveDiagnosticState.NOT_DETECTED, PassiveDiagnosticState.NOT_APPLICABLE -> DiagnosticTone.GRAY
        }
        private fun safeApp(value: String?) = value?.let { candidate ->
            DiagnosticCodec.sanitize(DiagnosticReport(androidSdk = 1, deviceModel = "unknown", appName = candidate)).appName
        } ?: "unknown"
        private fun safeTime(value: Long) = value.coerceAtLeast(0).toString()

        /**
         * Builds a strictly passive snapshot from persisted reports. It never touches the active
         * accessibility root, performs a network probe, or starts a new detection session.
         */
        fun fromReports(
            reports: List<DiagnosticReport>,
            serviceConnected: Boolean,
            aiConfigured: Boolean,
            nowMillis: Long = System.currentTimeMillis(),
        ): PassiveDiagnosticSnapshot {
            val orderedReports = reports.filter { it.endedAtMillis != null }
                .sortedBy { it.endedAtMillis ?: 0L }
            val latest = orderedReports.lastOrNull()
            fun eventFor(stage: DiagnosticStage) = latest?.events?.lastOrNull { it.stage == stage }
            val detectedAt = latest?.endedAtMillis ?: latest?.startedAtMillis
            val appName = latest?.appName
            val windowAvailable = latest?.windowAvailable

            val accessibility = PassiveStageObservation(
                stage = DiagnosticStage.ACCESSIBILITY_SERVICE,
                state = if (serviceConnected) PassiveDiagnosticState.SUCCESS else PassiveDiagnosticState.FAILURE,
                summary = if (serviceConnected) DiagnosticReason.NONE else DiagnosticReason.SERVICE_UNAVAILABLE,
                reason = if (serviceConnected) DiagnosticReason.NONE else DiagnosticReason.SERVICE_UNAVAILABLE,
                appName = appName,
                detectedAtMillis = detectedAt,
            )
            val windowState = when (windowAvailable) {
                true -> PassiveDiagnosticState.SUCCESS
                false -> PassiveDiagnosticState.FAILURE
                null -> PassiveDiagnosticState.NOT_DETECTED
            }
            val window = PassiveStageObservation(
                stage = DiagnosticStage.APP_WINDOW_RECOGNITION,
                state = windowState,
                summary = when (windowState) {
                    PassiveDiagnosticState.SUCCESS -> DiagnosticReason.NONE
                    PassiveDiagnosticState.FAILURE -> DiagnosticReason.WINDOW_UNAVAILABLE
                    else -> DiagnosticReason.WINDOW_UNAVAILABLE
                },
                reason = if (windowState == PassiveDiagnosticState.NOT_DETECTED) null else DiagnosticReason.WINDOW_UNAVAILABLE,
                appName = appName,
                detectedAtMillis = detectedAt,
            )
            fun cachedStage(
                stage: DiagnosticStage,
                reason: DiagnosticReason,
                fallback: PassiveDiagnosticState,
            ): PassiveStageObservation {
                val event = eventFor(stage)
                val state = when (event?.state) {
                    DiagnosticStageState.SUCCESS -> PassiveDiagnosticState.SUCCESS
                    DiagnosticStageState.FAILURE -> PassiveDiagnosticState.FAILURE
                    DiagnosticStageState.NOT_APPLICABLE -> PassiveDiagnosticState.NOT_APPLICABLE
                    DiagnosticStageState.NOT_TESTED -> fallback
                    null -> when {
                        windowAvailable == false -> PassiveDiagnosticState.NOT_APPLICABLE
                        else -> fallback
                    }
                }
                return PassiveStageObservation(
                    stage = stage,
                    state = state,
                    summary = event?.reason ?: reason,
                    reason = event?.reason ?: if (state == PassiveDiagnosticState.NOT_DETECTED) null else reason,
                    appName = appName,
                    detectedAtMillis = detectedAt,
                )
            }
            val input = cachedStage(DiagnosticStage.INPUT_RECOGNITION, DiagnosticReason.NO_EDITOR, PassiveDiagnosticState.NOT_DETECTED)
            val content = cachedStage(DiagnosticStage.CONTENT_RECOGNITION, DiagnosticReason.INPUT_UNAVAILABLE, PassiveDiagnosticState.NOT_DETECTED)
            val cachedAiEvents = orderedReports.asSequence()
                .flatMap { it.events.asSequence() }
                .filter { it.kind == DiagnosticKind.AI_RESULT && it.stage == DiagnosticStage.AI_SERVICE }
                .toList()
            val latestAi = cachedAiEvents.lastOrNull()
            val verifiedAt = cachedAiEvents.asSequence()
                .filter { it.state == DiagnosticStageState.SUCCESS }
                .maxOfOrNull { it.atMillis }
            val ai = when {
                !aiConfigured -> PassiveStageObservation(
                    DiagnosticStage.AI_SERVICE, PassiveDiagnosticState.FAILURE,
                    DiagnosticReason.PREFLIGHT_BLOCKED, DiagnosticReason.AI_NOT_RUN, appName, detectedAt,
                )
                latestAi?.state == DiagnosticStageState.SUCCESS -> PassiveStageObservation(
                    DiagnosticStage.AI_SERVICE, PassiveDiagnosticState.SUCCESS,
                    DiagnosticReason.AI_SUCCEEDED, DiagnosticReason.NONE, appName, latestAi.atMillis,
                )
                latestAi?.state == DiagnosticStageState.FAILURE -> PassiveStageObservation(
                    DiagnosticStage.AI_SERVICE, PassiveDiagnosticState.FAILURE,
                    DiagnosticReason.AI_FAILED, DiagnosticReason.AI_FAILED, appName, latestAi.atMillis,
                )
                else -> PassiveStageObservation(
                    DiagnosticStage.AI_SERVICE, PassiveDiagnosticState.WARNING,
                    DiagnosticReason.AI_NOT_RUN, DiagnosticReason.AI_NOT_RUN, appName, detectedAt,
                )
            }
            return PassiveDiagnosticSnapshot(
                observations = listOf(accessibility, window, input, content, ai),
                aiConfigured = aiConfigured,
                aiVerifiedAtMillis = verifiedAt,
            )
        }
    }
}

fun PassiveDiagnosticState.toStageState(): DiagnosticStageState = when (this) {
    PassiveDiagnosticState.SUCCESS -> DiagnosticStageState.SUCCESS
    PassiveDiagnosticState.WARNING -> DiagnosticStageState.NOT_TESTED
    PassiveDiagnosticState.FAILURE -> DiagnosticStageState.FAILURE
    PassiveDiagnosticState.NOT_DETECTED -> DiagnosticStageState.NOT_TESTED
    PassiveDiagnosticState.RUNNING -> DiagnosticStageState.NOT_TESTED
    PassiveDiagnosticState.NOT_APPLICABLE -> DiagnosticStageState.NOT_APPLICABLE
}

fun DiagnosticStage.passiveKey(): String = when (this) {
    DiagnosticStage.ACCESSIBILITY_SERVICE -> "accessibility_service"
    DiagnosticStage.APP_WINDOW_RECOGNITION -> "app_window"
    DiagnosticStage.INPUT_RECOGNITION -> "input"
    DiagnosticStage.CONTENT_RECOGNITION -> "content"
    DiagnosticStage.AI_SERVICE -> "ai_service"
}
