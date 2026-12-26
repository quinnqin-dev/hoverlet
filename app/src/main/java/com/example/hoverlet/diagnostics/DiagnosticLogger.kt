package com.example.hoverlet.diagnostics

import android.util.Log
import com.example.hoverlet.BuildConfig

/** Logs only versioned serialized allowlisted data, and only in debug builds. */
internal object DiagnosticLogger {
    private const val TAG = "HoverletDiagnostics"
    fun event(report: DiagnosticReport, kind: DiagnosticKind, reason: DiagnosticReason) {
        if (!BuildConfig.DEBUG) return
        Log.d(TAG, "v${DiagnosticCodec.VERSION} ${report.id} ${kind.name} ${reason.name}")
    }

    fun persistenceFailure(report: DiagnosticReport) {
        if (!BuildConfig.DEBUG) return
        Log.w(TAG, "Failed to persist diagnostic report ${report.id}")
    }
}
