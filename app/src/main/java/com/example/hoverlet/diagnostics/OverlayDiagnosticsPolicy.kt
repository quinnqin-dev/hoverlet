package com.example.hoverlet.diagnostics

/** Layout contract for the floating diagnostics panel: four visible rows and ~16dp bottom breathing room. */
object OverlayDiagnosticsPolicy {
    const val BOTTOM_SPACING_DP = 16
    /** Accessibility connection status is merged into the app/window row instead of a separate row. */
    val visibleStages: List<DiagnosticStage> = listOf(
        DiagnosticStage.APP_WINDOW_RECOGNITION,
        DiagnosticStage.INPUT_RECOGNITION,
        DiagnosticStage.CONTENT_RECOGNITION,
        DiagnosticStage.AI_SERVICE,
    )
}
