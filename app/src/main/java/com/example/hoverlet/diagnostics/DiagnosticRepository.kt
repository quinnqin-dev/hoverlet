package com.example.hoverlet.diagnostics

import android.content.Context
import java.io.File
import android.util.AtomicFile
import java.nio.charset.StandardCharsets
import java.util.concurrent.locks.ReentrantLock
import java.util.concurrent.Executors
import kotlin.concurrent.withLock

/** Single bounded local store. Every outward representation uses DiagnosticCodec. */
class DiagnosticRepository(context: Context) {
    private val file = File(context.applicationContext.filesDir, "diagnostics/reports.json")
    private val atomicFile = AtomicFile(file)

    fun list(): List<DiagnosticReport> = lock.withLock { load().filter { it.endedAtMillis != null } }
    fun getExportText(): String = lock.withLock { load().filter { it.endedAtMillis != null }.joinToString("\n") { DiagnosticCodec.encode(it) } }
    fun clear() = lock.withLock {
        generation++
        atomicFile.delete()
    }

    internal fun currentGeneration(): Long = lock.withLock { generation }

    internal fun putAsync(report: DiagnosticReport, expectedGeneration: Long) {
        writer.execute {
            runCatching { put(report, expectedGeneration) }
                .onFailure { DiagnosticLogger.persistenceFailure(report) }
        }
    }

    fun put(report: DiagnosticReport) = put(report, expectedGeneration = null)

    internal fun put(report: DiagnosticReport, expectedGeneration: Long?) = lock.withLock {
        if (expectedGeneration != null && expectedGeneration != generation) return@withLock
        val safe = DiagnosticCodec.sanitize(report)
        val encoded = DiagnosticCodec.encode(safe)
        if (encoded.toByteArray(StandardCharsets.UTF_8).size > DiagnosticCodec.MAX_REPORT_BYTES) return
        val persisted = load().filterNot { it.id == safe.id }
        val records = (persisted + safe).takeLast(10).toMutableList()
        while (records.isNotEmpty() && totalBytes(records) > MAX_TOTAL_BYTES) records.removeAt(0)
        file.parentFile?.mkdirs()
        val bytes = records.joinToString("\n") { DiagnosticCodec.encode(it) }.toByteArray(Charsets.UTF_8)
        if (bytes.size > MAX_TOTAL_BYTES) return
        var stream: java.io.FileOutputStream? = null
        try {
            stream = atomicFile.startWrite()
            stream.write(bytes)
            atomicFile.finishWrite(stream)
        } catch (failure: Exception) {
            if (stream != null) atomicFile.failWrite(stream)
            throw IllegalStateException("Unable to persist diagnostic report", failure)
        }
    }

    private fun load(): List<DiagnosticReport> {
        if (!file.exists()) return emptyList()
        val rows = runCatching { atomicFile.openRead().bufferedReader(Charsets.UTF_8).useLines { lines -> lines.mapNotNull(DiagnosticCodec::decode).toList() }.takeLast(10) }.getOrElse {
            runCatching { atomicFile.delete() }
            emptyList()
        }.filter { it.endedAtMillis != null || it.status == DiagnosticStatus.RUNNING }
        val bounded = rows.toMutableList()
        while (bounded.isNotEmpty() && totalBytes(bounded) > MAX_TOTAL_BYTES) bounded.removeAt(0)
        return bounded
    }

    private fun totalBytes(rows: List<DiagnosticReport>) = rows.sumOf { DiagnosticCodec.encode(it).toByteArray(StandardCharsets.UTF_8).size + 1 }

    companion object {
        const val MAX_TOTAL_BYTES = 2 * 1024 * 1024
        private val lock = ReentrantLock()
        private val writer = Executors.newSingleThreadExecutor { runnable -> Thread(runnable, "HoverletDiagnosticsWriter").apply { isDaemon = true } }
        private var generation = 0L
    }
}
