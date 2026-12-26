package com.example.hoverlet.diagnostics

import android.os.Build

/** Mutable session facade; only enum/number/boolean inputs can enter event metadata. */
class DiagnosticSession private constructor(
    private val repository: DiagnosticRepository,
    private val generation: Long,
    initial: DiagnosticReport,
) {
    private val monitor = Any()
    private var report = initial
    private var finished = false

    fun snapshot(): DiagnosticReport = synchronized(monitor) { report }

    fun event(
        kind: DiagnosticKind,
        reason: DiagnosticReason,
        durationMillis: Long? = null,
        stage: DiagnosticStage? = null,
        state: DiagnosticStageState? = null,
        nodeCount: Int? = null,
        maxDepth: Int? = null,
        textNodeCount: Int? = null,
        editableNodeCount: Int? = null,
        termination: String? = null,
    ) = synchronized(monitor) {
        if (finished) return@synchronized
        report = report.copy(events = (report.events + DiagnosticEvent(System.currentTimeMillis(), kind, reason, durationMillis, stage, state, nodeCount, maxDepth, textNodeCount, editableNodeCount, termination)).takeLast(128), reason = reason)
        repository.putAsync(report, generation)
    }

    fun updateEnvironment(
        serviceAvailable: Boolean? = null,
        windowAvailable: Boolean? = null,
        nodeCount: Int? = null,
        maxDepth: Int? = null,
        textNodeCount: Int? = null,
        editableNodeCount: Int? = null,
        scanDurationMillis: Long? = null,
        termination: String? = null,
        windowResult: String? = null,
        hoverletVersion: String? = null,
        androidVersion: String? = null,
        provider: ProviderKind? = null,
        packageName: String? = null,
        appName: String? = null,
        appVersion: String? = null,
        appChannel: InstallChannel? = null,
        systemLanguage: String? = null,
    ) = synchronized(monitor) {
        if (finished) return@synchronized
        report = report.copy(
            serviceAvailable = serviceAvailable ?: report.serviceAvailable,
            windowAvailable = windowAvailable ?: report.windowAvailable,
            nodeCount = nodeCount ?: report.nodeCount,
            maxDepth = maxDepth ?: report.maxDepth,
            textNodeCount = textNodeCount ?: report.textNodeCount,
            editableNodeCount = editableNodeCount ?: report.editableNodeCount,
            scanDurationMillis = scanDurationMillis ?: report.scanDurationMillis,
            termination = termination ?: report.termination,
            windowResult = windowResult ?: report.windowResult,
            hoverletVersion = hoverletVersion ?: report.hoverletVersion,
            androidVersion = androidVersion ?: report.androidVersion,
            provider = provider ?: report.provider,
            packageName = packageName ?: report.packageName,
            appName = appName ?: report.appName,
            appVersion = appVersion ?: report.appVersion,
            appChannel = appChannel ?: report.appChannel,
            systemLanguage = systemLanguage ?: report.systemLanguage,
        )
        repository.putAsync(report, generation)
    }

    fun finish(status: DiagnosticStatus, reason: DiagnosticReason) = synchronized(monitor) {
        require(status != DiagnosticStatus.RUNNING) { "A finished session requires a terminal status" }
        if (finished) return@synchronized
        finished = true
        report = report.copy(endedAtMillis = System.currentTimeMillis(), status = status, reason = reason,
            events = (report.events + DiagnosticEvent(System.currentTimeMillis(), DiagnosticKind.SESSION_END, reason)).takeLast(128))
        repository.putAsync(report, generation)
        DiagnosticLogger.event(report, DiagnosticKind.SESSION_END, reason)
    }

    companion object {
        fun start(repository: DiagnosticRepository): DiagnosticSession = DiagnosticSession(
            repository,
            repository.currentGeneration(),
            DiagnosticReport(androidSdk = Build.VERSION.SDK_INT, androidVersion = Build.VERSION.RELEASE?.take(16), deviceModel = Build.MODEL ?: "unknown"),
        )
    }
}
