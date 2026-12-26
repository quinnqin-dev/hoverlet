package com.example.hoverlet.diagnostics

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.ui.res.stringResource
import com.example.hoverlet.R
import com.example.hoverlet.settings.OpenAiConnectionModes
import com.example.hoverlet.ui.theme.UiTokens
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import java.text.DateFormat
import java.util.Date

/** Reusable diagnostics UI. Host owns navigation, clipboard and document-picker integration. */
@Composable
fun DiagnosticsScreen(
    reports: List<DiagnosticReport>,
    onBack: () -> Unit,
    onCopy: (String) -> Unit,
    onExport: (String) -> Unit,
    onClear: () -> Unit,
    aiState: AiDiagnosticsState? = null,
) {
    val safeReports = remember(reports) { reports.map(DiagnosticCodec::sanitize) }
    val confirmClear = remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).padding(UiTokens.PageGutter), verticalArrangement = Arrangement.spacedBy(UiTokens.SectionGap)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(stringResource(R.string.diagnostics_title), style = MaterialTheme.typography.titleLarge)
            TextButton(onClick = { confirmClear.value = true }, enabled = reports.isNotEmpty()) { Text(stringResource(R.string.diagnostics_clear)) }
        }
        if (aiState != null) {
            val statusText = when (aiState.status) {
                AiConnectionStatus.RUNNING -> stringResource(R.string.provider_test_running)
                AiConnectionStatus.SUCCESS -> stringResource(R.string.provider_test_success, aiState.durationText)
                AiConnectionStatus.FAILURE -> stringResource(R.string.provider_test_failed, stringResource(providerErrorString(aiState.errorKind)))
                AiConnectionStatus.CANCELLED -> stringResource(R.string.provider_test_cancelled)
                AiConnectionStatus.UNVERIFIED -> stringResource(R.string.provider_test_unverified)
            }
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(stringResource(R.string.diagnostics_ai_card_title), style = MaterialTheme.typography.titleMedium)
                    val modeLabel = when (aiState.connectionMode) {
                        OpenAiConnectionModes.CHATGPT_SUBSCRIPTION -> stringResource(R.string.openai_mode_chatgpt)
                        else -> stringResource(R.string.openai_mode_api_key)
                    }
                    Text("${aiState.providerName} · $modeLabel · ${aiState.model}", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        statusText,
                        style = MaterialTheme.typography.bodyMedium,
                        color = when (aiState.status) {
                            AiConnectionStatus.SUCCESS -> androidx.compose.ui.graphics.Color(0xFF15803D)
                            AiConnectionStatus.FAILURE, AiConnectionStatus.CANCELLED -> MaterialTheme.colorScheme.error
                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    )
                }
            }
        }
        if (reports.isNotEmpty()) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { onCopy(safeReports.joinToString("\n") { DiagnosticCodec.encode(it) }) }) { Text(stringResource(R.string.diagnostics_copy_all)) }
                Button(onClick = { onExport(safeReports.joinToString("\n") { DiagnosticCodec.encode(it) }) }) { Text(stringResource(R.string.diagnostics_export)) }
            }
        }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(safeReports, key = { it.id }) { report ->
                val expanded = remember(report.id) { mutableStateOf(false) }
                Card(Modifier.fillMaxWidth().clickable { expanded.value = !expanded.value }) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("${stringResource(reportStatusLabel(report.status))} · ${stringResource(reportReasonLabel(report.reason))}", style = MaterialTheme.typography.titleMedium)
                        Text("${DateFormat.getDateTimeInstance().format(Date(report.startedAtMillis))} · ${report.id}", style = MaterialTheme.typography.bodySmall)
                        if (expanded.value) {
                            Text(stringResource(R.string.diagnostics_app_line, report.appName ?: report.packageName ?: stringResource(R.string.diagnostics_unavailable)))
                            Text(stringResource(R.string.diagnostics_device_line, report.androidSdk, report.deviceModel))
                            val unavailable = stringResource(R.string.diagnostics_unavailable)
                            Text(stringResource(R.string.diagnostics_service_line, report.serviceAvailable?.toString() ?: unavailable, report.windowAvailable?.toString() ?: unavailable))
                            Text(stringResource(R.string.diagnostics_nodes_line, report.nodeCount?.toString() ?: unavailable, report.maxDepth?.toString() ?: unavailable, report.textNodeCount?.toString() ?: unavailable))
                            val terminationLabel = report.termination?.let(::reportTerminationLabel) ?: unavailable
                            val windowResultLabel = report.windowResult?.let(::reportWindowResultLabel) ?: unavailable
                            Text(stringResource(R.string.diagnostics_scan_line, report.editableNodeCount?.toString() ?: unavailable, report.scanDurationMillis?.toString() ?: unavailable, terminationLabel, windowResultLabel))
                            Text(stringResource(R.string.diagnostics_provider_line, report.provider?.name ?: stringResource(R.string.diagnostics_not_run), report.events.size))
                            report.events.forEach { event ->
                                val eventTime = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.MEDIUM).format(Date(event.atMillis))
                                val stage = when (event.stage) {
                                    DiagnosticStage.ACCESSIBILITY_SERVICE -> stringResource(R.string.diag_stage_accessibility)
                                    DiagnosticStage.APP_WINDOW_RECOGNITION -> stringResource(R.string.diag_stage_window)
                                    DiagnosticStage.INPUT_RECOGNITION -> stringResource(R.string.diag_stage_input)
                                    DiagnosticStage.CONTENT_RECOGNITION -> stringResource(R.string.diag_stage_content)
                                    DiagnosticStage.AI_SERVICE -> stringResource(R.string.diag_stage_ai)
                                    null -> stringResource(R.string.diagnostics_legacy_stage)
                                }
                                val state = when (event.state) {
                                    DiagnosticStageState.SUCCESS -> stringResource(R.string.diag_event_success)
                                    DiagnosticStageState.FAILURE -> stringResource(R.string.diag_event_failure)
                                    DiagnosticStageState.NOT_TESTED -> stringResource(R.string.diag_event_not_tested)
                                    DiagnosticStageState.NOT_APPLICABLE -> stringResource(R.string.diag_event_not_applicable)
                                    null -> stringResource(R.string.diagnostics_not_recorded)
                                }
                                // AI/connection event durations use the shared seconds formatter; only
                                // non-AI events (e.g. scan) keep millisecond numbers.
                                val duration = event.durationMillis?.let {
                                    if (event.kind == DiagnosticKind.AI_RESULT || event.stage == DiagnosticStage.AI_SERVICE) {
                                        stringResource(R.string.diagnostics_duration, ProviderConnectionFormatter.formatSeconds(it))
                                    } else {
                                        stringResource(R.string.diagnostics_duration, "${it} ms")
                                    }
                                }.orEmpty()
                                Text("$eventTime · $stage · $state · ${stringResource(reportReasonLabel(event.reason))}$duration", style = MaterialTheme.typography.bodySmall)
                                if (event.nodeCount != null || event.maxDepth != null || event.textNodeCount != null) {
                                    Text(stringResource(R.string.diagnostics_structure, event.nodeCount?.toString() ?: unavailable, event.maxDepth?.toString() ?: unavailable, event.textNodeCount?.toString() ?: unavailable), style = MaterialTheme.typography.bodySmall)
                                }
                            }
                            TextButton(onClick = { onCopy(DiagnosticCodec.encode(report)) }) { Text(stringResource(R.string.diagnostics_copy_report)) }
                        }
                    }
                }
            }
        }
    }
    if (confirmClear.value) AlertDialog(
        onDismissRequest = { confirmClear.value = false },
        title = { Text(stringResource(R.string.diagnostics_clear_title)) },
        text = { Text(stringResource(R.string.diagnostics_clear_message)) },
        confirmButton = { TextButton(onClick = { confirmClear.value = false; onClear() }) { Text(stringResource(R.string.diagnostics_clear)) } },
        dismissButton = { TextButton(onClick = { confirmClear.value = false }) { Text(stringResource(R.string.diagnostics_cancel)) } },
    )
}

private fun reportStatusLabel(status: DiagnosticStatus): Int = when (status) {
    DiagnosticStatus.RUNNING -> R.string.diagnostics_status_running
    DiagnosticStatus.MENU_ONLY -> R.string.diagnostics_status_menu_only
    DiagnosticStatus.SUCCEEDED -> R.string.diagnostics_status_succeeded
    DiagnosticStatus.FAILED -> R.string.diag_event_failure
    DiagnosticStatus.CANCELLED -> R.string.diagnostics_status_cancelled
    DiagnosticStatus.TARGET_CHANGED -> R.string.diagnostics_status_target_changed
}

private fun reportReasonLabel(reason: DiagnosticReason): Int = when (reason) {
    DiagnosticReason.NONE -> R.string.diagnostics_reason_none
    DiagnosticReason.SERVICE_UNAVAILABLE -> R.string.diagnostics_reason_service_unavailable
    DiagnosticReason.WINDOW_UNAVAILABLE -> R.string.diagnostics_reason_window_unavailable
    DiagnosticReason.NO_EDITOR -> R.string.diagnostics_reason_no_editor
    DiagnosticReason.EDITOR_FOUND -> R.string.diagnostics_reason_editor_found
    DiagnosticReason.AI_NOT_RUN -> R.string.diagnostics_reason_ai_not_run
    DiagnosticReason.AI_SUCCEEDED -> R.string.diagnostics_reason_ai_succeeded
    DiagnosticReason.AI_FAILED -> R.string.diagnostics_reason_ai_failed
    DiagnosticReason.INPUT_UNAVAILABLE -> R.string.diagnostics_reason_input_unavailable
    DiagnosticReason.WRITE_REJECTED -> R.string.diagnostics_reason_write_rejected
    DiagnosticReason.WRITE_FAILED -> R.string.diagnostics_reason_write_failed
    DiagnosticReason.REFRESH_FAILED -> R.string.diagnostics_reason_refresh_failed
    DiagnosticReason.USER_CANCELLED -> R.string.diagnostics_reason_user_cancelled
    DiagnosticReason.TARGET_CHANGED -> R.string.diagnostics_reason_target_changed
    DiagnosticReason.PREFLIGHT_BLOCKED -> R.string.diagnostics_reason_preflight_blocked
    DiagnosticReason.REPLY_TARGET_UNRESOLVED -> R.string.diagnostics_reason_reply_target_unresolved
    DiagnosticReason.NO_ACCESSIBLE_CHAT_TEXT -> R.string.diagnostics_reason_no_accessible_chat_text
    DiagnosticReason.WINDOW_UNRESOLVED -> R.string.diagnostics_reason_window_unresolved
    DiagnosticReason.AMBIGUOUS_WINDOW -> R.string.diagnostics_reason_ambiguous_window
    DiagnosticReason.ROOT_UNAVAILABLE -> R.string.diagnostics_reason_root_unavailable
    DiagnosticReason.NO_TEXT_NODES -> R.string.diagnostics_reason_no_text_nodes
    DiagnosticReason.MULTIPLE_EDITORS -> R.string.diagnostics_reason_multiple_editors
    DiagnosticReason.DEPTH_LIMIT -> R.string.diagnostics_reason_depth_limit
    DiagnosticReason.NODE_LIMIT -> R.string.diagnostics_reason_node_limit
    DiagnosticReason.TIME_BUDGET -> R.string.diagnostics_reason_time_budget
    DiagnosticReason.WINDOW_CHANGED -> R.string.diagnostics_reason_window_changed
}
private fun reportTerminationLabel(token: String): Int = when (token) {
    "COMPLETED" -> R.string.diagnostics_termination_completed
    "ROOT_UNAVAILABLE" -> R.string.diagnostics_reason_root_unavailable
    "DEPTH_LIMIT" -> R.string.diagnostics_reason_depth_limit
    "NODE_LIMIT" -> R.string.diagnostics_reason_node_limit
    "SOFT_BUDGET", "HARD_BUDGET" -> R.string.diagnostics_reason_time_budget
    "CANCELLED" -> R.string.diagnostics_reason_user_cancelled
    "WINDOW_CHANGED" -> R.string.diagnostics_reason_window_changed
    else -> R.string.diagnostics_unavailable
}

private fun reportWindowResultLabel(token: String): Int = when (token) {
    "RESOLVED" -> R.string.diagnostics_window_resolved
    "WINDOW_UNRESOLVED" -> R.string.diagnostics_reason_window_unresolved
    else -> R.string.diagnostics_unavailable
}

private fun providerErrorString(kind: com.example.hoverlet.ai.provider.ApiErrorKind?): Int = when (kind) {
    com.example.hoverlet.ai.provider.ApiErrorKind.AUTHENTICATION -> R.string.provider_verify_error_auth
    com.example.hoverlet.ai.provider.ApiErrorKind.MODEL_UNAVAILABLE -> R.string.provider_verify_error_model
    com.example.hoverlet.ai.provider.ApiErrorKind.RATE_LIMIT -> R.string.provider_verify_error_rate
    com.example.hoverlet.ai.provider.ApiErrorKind.NETWORK -> R.string.provider_verify_error_network
    com.example.hoverlet.ai.provider.ApiErrorKind.TIMEOUT -> R.string.provider_verify_error_timeout
    com.example.hoverlet.ai.provider.ApiErrorKind.SERVICE_UNAVAILABLE -> R.string.provider_verify_error_server
    com.example.hoverlet.ai.provider.ApiErrorKind.CANCELLED -> R.string.provider_verify_error_cancelled
    com.example.hoverlet.ai.provider.ApiErrorKind.CONFIGURATION -> R.string.provider_verify_error_config
    com.example.hoverlet.ai.provider.ApiErrorKind.QUOTA -> R.string.provider_verify_error_quota
    com.example.hoverlet.ai.provider.ApiErrorKind.CONTENT_FILTER -> R.string.provider_verify_error_content
    com.example.hoverlet.ai.provider.ApiErrorKind.TRUNCATED -> R.string.provider_verify_error_truncated
    com.example.hoverlet.ai.provider.ApiErrorKind.PROVIDER_ERROR -> R.string.provider_verify_error_provider
    com.example.hoverlet.ai.provider.ApiErrorKind.INVALID_RESPONSE, null -> R.string.provider_verify_error_unknown
}
