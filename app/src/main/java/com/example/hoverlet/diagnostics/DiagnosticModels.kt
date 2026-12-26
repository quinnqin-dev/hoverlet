package com.example.hoverlet.diagnostics

import org.json.JSONArray
import org.json.JSONObject
import java.nio.charset.StandardCharsets
import java.util.UUID

/** Closed diagnostic vocabulary. Free-form app labels are intentionally absent. */
enum class DiagnosticKind { MENU_OPEN, SCENE_RESULT, AI_RESULT, WRITE_RESULT, SESSION_END }
enum class DiagnosticStatus { RUNNING, MENU_ONLY, SUCCEEDED, FAILED, CANCELLED, TARGET_CHANGED }
enum class DiagnosticReason { NONE, SERVICE_UNAVAILABLE, WINDOW_UNAVAILABLE, NO_EDITOR, EDITOR_FOUND, AI_NOT_RUN, AI_SUCCEEDED, AI_FAILED, INPUT_UNAVAILABLE, WRITE_REJECTED, WRITE_FAILED, REFRESH_FAILED, USER_CANCELLED, TARGET_CHANGED, PREFLIGHT_BLOCKED, REPLY_TARGET_UNRESOLVED, NO_ACCESSIBLE_CHAT_TEXT, WINDOW_UNRESOLVED, AMBIGUOUS_WINDOW, ROOT_UNAVAILABLE, NO_TEXT_NODES, MULTIPLE_EDITORS, DEPTH_LIMIT, NODE_LIMIT, TIME_BUDGET, WINDOW_CHANGED }
enum class DiagnosticStage { ACCESSIBILITY_SERVICE, APP_WINDOW_RECOGNITION, INPUT_RECOGNITION, CONTENT_RECOGNITION, AI_SERVICE }
enum class DiagnosticStageState { SUCCESS, FAILURE, NOT_TESTED, NOT_APPLICABLE }
enum class ProviderKind { OPENAI_COMPATIBLE, DEEPSEEK, OPENROUTER, CUSTOM, UNKNOWN }
enum class InstallChannel { GOOGLE_PLAY, OTHER_STORE, SIDELOAD, UNKNOWN }

data class DiagnosticEvent(
    val atMillis: Long,
    val kind: DiagnosticKind,
    val reason: DiagnosticReason,
    val durationMillis: Long? = null,
    val stage: DiagnosticStage? = null,
    val state: DiagnosticStageState? = null,
    val nodeCount: Int? = null,
    val maxDepth: Int? = null,
    val textNodeCount: Int? = null,
    val editableNodeCount: Int? = null,
    val termination: String? = null,
)
data class DiagnosticReport(
    val id: String = UUID.randomUUID().toString(),
    val startedAtMillis: Long = System.currentTimeMillis(),
    val endedAtMillis: Long? = null,
    val packageName: String? = null,
    val appName: String? = null,
    val appVersion: String? = null,
    val appChannel: InstallChannel = InstallChannel.UNKNOWN,
    val systemLanguage: String? = null,
    val androidSdk: Int,
    val deviceModel: String,
    val serviceAvailable: Boolean? = null,
    val windowAvailable: Boolean? = null,
    val nodeCount: Int? = null,
    val maxDepth: Int? = null,
    val textNodeCount: Int? = null,
    val editableNodeCount: Int? = null,
    val scanDurationMillis: Long? = null,
    val termination: String? = null,
    val windowResult: String? = null,
    val hoverletVersion: String? = null,
    val androidVersion: String? = null,
    val provider: ProviderKind? = null,
    val status: DiagnosticStatus = DiagnosticStatus.RUNNING,
    val reason: DiagnosticReason = DiagnosticReason.NONE,
    val events: List<DiagnosticEvent> = emptyList(),
)

internal object DiagnosticCodec {
    const val VERSION = 3
    const val MAX_REPORT_BYTES = 128 * 1024
    private const val MAX_EVENTS = 128
    private const val MAX_PACKAGE = 255
    private const val MAX_NAME = 120

    fun sanitize(report: DiagnosticReport): DiagnosticReport = report.copy(
        id = runCatching { UUID.fromString(report.id).toString() }.getOrElse { UUID.randomUUID().toString() },
        packageName = report.packageName?.take(MAX_PACKAGE)?.takeIf { it.matches(Regex("[A-Za-z][A-Za-z0-9_]*(?:\\.[A-Za-z][A-Za-z0-9_]*)+")) },
        appName = report.appName?.takeIf { it in setOf("ChatGPT", "WeChat", "QQ", "Telegram", "OpenAI", "DeepSeek", "OpenRouter", "Hoverlet", "Custom provider", "Android system") },
        appVersion = report.appVersion?.take(40)?.takeIf { it.matches(Regex("[A-Za-z0-9._+-]+")) },
        systemLanguage = report.systemLanguage?.take(16)?.takeIf { it.matches(Regex("[A-Za-z0-9-]+")) },
        androidSdk = report.androidSdk.coerceIn(1, 100),
        deviceModel = report.deviceModel.takeIf { it == "unknown" || it.length <= MAX_NAME && it.all { c -> c.isLetterOrDigit() || c.isWhitespace() || c in "._-" } } ?: "unknown",
        nodeCount = report.nodeCount?.coerceIn(0, 100_000), maxDepth = report.maxDepth?.coerceIn(0, 10_000),
        textNodeCount = report.textNodeCount?.coerceIn(0, 100_000),
        editableNodeCount = report.editableNodeCount?.coerceIn(0, 100_000),
        scanDurationMillis = report.scanDurationMillis?.coerceIn(0, 86_400_000),
        termination = report.termination?.take(40)?.takeIf { it.matches(Regex("[A-Z_]{1,40}")) },
        windowResult = report.windowResult?.take(40)?.takeIf { it.matches(Regex("[A-Z_]{1,40}")) },
        hoverletVersion = report.hoverletVersion?.take(40)?.takeIf { it.matches(Regex("[A-Za-z0-9._+-]+")) },
        androidVersion = report.androidVersion?.take(16)?.takeIf { it.matches(Regex("[A-Za-z0-9._+-]+")) },
        events = report.events.takeLast(MAX_EVENTS).map { it.copy(
            durationMillis = it.durationMillis?.coerceIn(0, 86_400_000),
            nodeCount = it.nodeCount?.coerceIn(0, 100_000), maxDepth = it.maxDepth?.coerceIn(0, 10_000),
            textNodeCount = it.textNodeCount?.coerceIn(0, 100_000),
            editableNodeCount = it.editableNodeCount?.coerceIn(0, 100_000),
            termination = it.termination?.take(40)?.takeIf { v -> v.matches(Regex("[A-Z_]{1,40}")) },
            // A state without a stage is ambiguous and therefore discarded.
            state = it.state?.takeIf { _ -> it.stage != null },
        ) },
    )

    fun encode(report: DiagnosticReport): String {
        val r = sanitize(report)
        val events = JSONArray()
        r.events.forEach { e -> events.put(JSONObject().put("at", e.atMillis).put("kind", e.kind.name).put("reason", e.reason.name).put("duration", e.durationMillis ?: JSONObject.NULL).put("stage", e.stage?.name ?: JSONObject.NULL).put("state", e.state?.name ?: JSONObject.NULL).put("nodes", e.nodeCount ?: JSONObject.NULL).put("depth", e.maxDepth ?: JSONObject.NULL).put("textNodes", e.textNodeCount ?: JSONObject.NULL).put("editables", e.editableNodeCount ?: JSONObject.NULL).put("termination", e.termination ?: JSONObject.NULL)) }
        return JSONObject().put("v", VERSION).put("id", r.id).put("started", r.startedAtMillis)
            .put("ended", r.endedAtMillis ?: JSONObject.NULL).put("package", r.packageName ?: JSONObject.NULL)
            .put("name", r.appName ?: JSONObject.NULL).put("appVersion", r.appVersion ?: JSONObject.NULL)
            .put("channel", r.appChannel.name).put("language", r.systemLanguage ?: JSONObject.NULL)
            .put("sdk", r.androidSdk).put("device", r.deviceModel)
            .put("service", r.serviceAvailable ?: JSONObject.NULL).put("window", r.windowAvailable ?: JSONObject.NULL)
            .put("nodes", r.nodeCount ?: JSONObject.NULL).put("depth", r.maxDepth ?: JSONObject.NULL)
            .put("textNodes", r.textNodeCount ?: JSONObject.NULL).put("editables", r.editableNodeCount ?: JSONObject.NULL)
            .put("scanMs", r.scanDurationMillis ?: JSONObject.NULL).put("termination", r.termination ?: JSONObject.NULL)
            .put("windowResult", r.windowResult ?: JSONObject.NULL).put("hoverletVersion", r.hoverletVersion ?: JSONObject.NULL)
            .put("androidVersion", r.androidVersion ?: JSONObject.NULL).put("provider", r.provider?.name ?: JSONObject.NULL)
            .put("status", r.status.name).put("reason", r.reason.name).put("events", events).toString()
    }

    fun decode(raw: String): DiagnosticReport? = runCatching {
        require(raw.toByteArray(StandardCharsets.UTF_8).size <= MAX_REPORT_BYTES)
        val o = JSONObject(raw); val version = o.getInt("v"); require(version == 1 || version == 2 || version == VERSION)
        val reportKeys = when (version) {
            1, 2 -> setOf("v", "id", "started", "ended", "package", "name", "appVersion", "channel", "language", "sdk", "device", "service", "window", "nodes", "depth", "textNodes", "provider", "status", "reason", "events")
            else -> setOf("v", "id", "started", "ended", "package", "name", "appVersion", "channel", "language", "sdk", "device", "service", "window", "nodes", "depth", "textNodes", "editables", "scanMs", "termination", "windowResult", "hoverletVersion", "androidVersion", "provider", "status", "reason", "events")
        }
        require(o.keys().asSequence().toSet() == reportKeys)
        val events = o.getJSONArray("events"); require(events.length() <= MAX_EVENTS)
        fun nullableLong(k: String) = if (o.isNull(k)) null else o.getLong(k)
        fun nullableInt(k: String) = if (o.isNull(k)) null else o.getInt(k)
        fun nullableString(k: String) = if (o.isNull(k)) null else o.getString(k)
        fun <T : Enum<T>> enumOrNull(k: String, values: Array<T>): T? = nullableString(k)?.let { s -> values.firstOrNull { it.name == s } ?: error("enum") }
        val parsedEvents = (0 until events.length()).map { i ->
            val e = events.getJSONObject(i)
            val expectedEventKeys = when {
                version == 1 -> setOf("at", "kind", "reason", "duration")
                version == 2 -> setOf("at", "kind", "reason", "duration", "stage", "state", "nodes", "depth", "textNodes")
                else -> setOf("at", "kind", "reason", "duration", "stage", "state", "nodes", "depth", "textNodes", "editables", "termination")
            }
            require(e.keys().asSequence().toSet() == expectedEventKeys)
            DiagnosticEvent(e.getLong("at"), enumValueOf(e.getString("kind")), enumValueOf(e.getString("reason")), if (e.isNull("duration")) null else e.getLong("duration"),
                if (version == 1) null else if (e.isNull("stage")) null else enumValueOf<DiagnosticStage>(e.getString("stage")),
                if (version == 1) null else if (e.isNull("state")) null else enumValueOf<DiagnosticStageState>(e.getString("state")),
                if (version == 1 || e.isNull("nodes")) null else e.getInt("nodes"),
                if (version == 1 || e.isNull("depth")) null else e.getInt("depth"),
                if (version == 1 || e.isNull("textNodes")) null else e.getInt("textNodes"),
                if (version < 3 || e.isNull("editables")) null else e.getInt("editables"),
                if (version < 3 || e.isNull("termination")) null else e.getString("termination"))
        }
        sanitize(DiagnosticReport(
            id = o.getString("id"), startedAtMillis = o.getLong("started"), endedAtMillis = nullableLong("ended"),
            packageName = nullableString("package"), appName = nullableString("name"),
            appVersion = nullableString("appVersion"), appChannel = enumValueOf(o.getString("channel")),
            systemLanguage = nullableString("language"), androidSdk = o.getInt("sdk"), deviceModel = o.getString("device"),
            serviceAvailable = if (o.isNull("service")) null else o.getBoolean("service"),
            windowAvailable = if (o.isNull("window")) null else o.getBoolean("window"),
            nodeCount = nullableInt("nodes"), maxDepth = nullableInt("depth"), textNodeCount = nullableInt("textNodes"),
            editableNodeCount = if (version < 3) null else nullableInt("editables"),
            scanDurationMillis = if (version < 3) null else nullableLong("scanMs"),
            termination = if (version < 3) null else nullableString("termination"),
            windowResult = if (version < 3) null else nullableString("windowResult"),
            hoverletVersion = if (version < 3) null else nullableString("hoverletVersion"),
            androidVersion = if (version < 3) null else nullableString("androidVersion"),
            provider = enumOrNull("provider", ProviderKind.values()), status = enumValueOf(o.getString("status")),
            reason = enumValueOf(o.getString("reason")), events = parsedEvents,
        ))
    }.getOrNull()
}
