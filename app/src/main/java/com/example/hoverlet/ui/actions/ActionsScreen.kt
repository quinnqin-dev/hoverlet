package com.example.hoverlet.ui.actions

import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.ui.res.painterResource
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.example.hoverlet.R
import com.example.hoverlet.actions.ActionEntry
import com.example.hoverlet.actions.ActionId
import com.example.hoverlet.actions.ActionInputSource
import com.example.hoverlet.actions.ActionOutputMode
import com.example.hoverlet.actions.ActionParameters
import com.example.hoverlet.actions.ActionTemplates
import com.example.hoverlet.actions.ActionsState
import com.example.hoverlet.actions.CustomAction
import com.example.hoverlet.actions.CustomActionEditorOutputState
import com.example.hoverlet.actions.CustomInstructionTemplate
import com.example.hoverlet.actions.safeOutputMode
import com.example.hoverlet.actions.PolishLevel
import com.example.hoverlet.actions.ReplyStyleCatalog
import com.example.hoverlet.actions.TranslateMode
import com.example.hoverlet.actions.TranslateSelectionMode
import com.example.hoverlet.ui.theme.UiTokens
import com.example.hoverlet.i18n.LanguageCatalog
import com.example.hoverlet.i18n.LanguageDisplayRow

private data class BuiltinMeta(val name: Int, val iconRes: Int)

private fun ActionId.meta() = when (this) {
    ActionId.POLISH -> BuiltinMeta(R.string.action_polish, R.drawable.ic_action_polish)
    ActionId.GENERATE_REPLY -> BuiltinMeta(R.string.action_generate_reply, R.drawable.ic_action_reply)
    ActionId.TRANSLATE -> BuiltinMeta(R.string.action_translate, R.drawable.ic_action_translate)
}

@Composable
fun ActionsScreen(
    state: ActionsState,
    onBack: () -> Unit,
    onToggle: (String, Boolean) -> Unit,
    onMoveTo: (String, Int) -> Unit,
    onSaveCustom: (CustomAction) -> Unit,
    onDeleteCustom: (String) -> Unit,
    onParametersChange: (original: ActionParameters, edited: ActionParameters) -> Unit,
    onRestoreDefaults: () -> Unit,
) {
    var editorAction by remember { mutableStateOf<CustomAction?>(null) }
    var parameterAction by remember { mutableStateOf<ActionId?>(null) }
    var showAddChoice by remember { mutableStateOf(false) }
    var showTemplatePicker by remember { mutableStateOf(false) }
    var showIconPicker by remember { mutableStateOf(false) }
    var pendingDeleteId by remember { mutableStateOf<String?>(null) }
    var showRestoreConfirmation by remember { mutableStateOf(false) }
    val entries = state.orderedEntries()
    val currentEntries by rememberUpdatedState(entries)
    val newId = {
        "custom_" + (state.custom.mapNotNull { it.id.removePrefix("custom_").toLongOrNull() }.maxOrNull()?.plus(1) ?: System.currentTimeMillis())
    }

    // Drag state for reordering. Keep a provisional order because repository moves are asynchronous.
    var draggedId by remember { mutableStateOf<String?>(null) }
    var dragOffset by remember { mutableFloatStateOf(0f) }
    var dragOrder by remember { mutableStateOf<List<String>>(emptyList()) }
    val measuredRowHeights = remember { mutableStateMapOf<String, Float>() }
    val density = androidx.compose.ui.platform.LocalDensity.current
    val fallbackRowHeightPx = with(density) { 96.dp.toPx() }
    val rowSpacingPx = with(density) { 8.dp.toPx() }
    val currentDragMetrics = rememberUpdatedState(fallbackRowHeightPx to rowSpacingPx)

    Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).padding(UiTokens.PageGutter)) {
        Text(stringResource(R.string.actions_title), style = MaterialTheme.typography.headlineMedium)
        Spacer(Modifier.height(12.dp))
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            itemsIndexed(
                entries,
                key = { _, entry -> when (entry) { is ActionEntry.Builtin -> entry.id.serialized; is ActionEntry.Custom -> entry.action.id } },
            ) { index, entry ->
                val id: String
                val name: String
                val iconRes: Int
                val enabled: Boolean
                when (entry) {
                    is ActionEntry.Builtin -> { id = entry.id.serialized; name = stringResource(entry.id.meta().name); iconRes = entry.id.meta().iconRes; enabled = entry.enabled }
                    is ActionEntry.Custom -> { id = entry.action.id; name = entry.action.name; iconRes = iconResource(entry.action.icon); enabled = entry.action.enabled }
                }
                val isDragging = draggedId == id
                Column(
                    Modifier
                        .fillMaxWidth()
                        .onSizeChanged { measuredRowHeights[id] = it.height.toFloat() }
                        .zIndex(if (isDragging) 1f else 0f)
                        .graphicsLayer { translationY = if (isDragging) dragOffset else 0f },
                ) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        // Drag handle: long-press and drag to reorder.
                        Icon(
                            painterResource(R.drawable.ic_drag_handle),
                            contentDescription = stringResource(R.string.action_reorder),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier
                                .sizeIn(minWidth = UiTokens.TouchTargetMinSize, minHeight = UiTokens.TouchTargetMinSize)
                                .pointerInput(entries.size, id) {
                                    detectDragGesturesAfterLongPress(
                                        onDragStart = {
                                            draggedId = id
                                            dragOffset = 0f
                                            dragOrder = currentEntries.map(::entryId)
                                        },
                                        onDrag = { change, dragAmount ->
                                            change.consume()
                                            dragOffset += dragAmount.y
                                            if (draggedId == id) {
                                                val order = dragOrder
                                                val currentIndex = order.indexOf(id)
                                                if (currentIndex >= 0) {
                                                    val metrics = currentDragMetrics.value
                                                    val result = reorderDragTarget(
                                                        order = order,
                                                        currentIndex = currentIndex,
                                                        offsetPx = dragOffset,
                                                        rowHeightsPx = measuredRowHeights,
                                                        fallbackHeightPx = metrics.first,
                                                        spacingPx = metrics.second,
                                                    )
                                                    if (result.targetIndex != currentIndex) {
                                                        onMoveTo(id, result.targetIndex)
                                                        dragOrder = order.toMutableList().apply {
                                                            removeAt(currentIndex)
                                                            add(result.targetIndex, id)
                                                        }
                                                        dragOffset = result.remainingOffsetPx
                                                    }
                                                } else {
                                                    draggedId = null
                                                    dragOffset = 0f
                                                    dragOrder = emptyList()
                                                }
                                            }
                                        },
                                        onDragEnd = { draggedId = null; dragOffset = 0f; dragOrder = emptyList() },
                                        onDragCancel = { draggedId = null; dragOffset = 0f; dragOrder = emptyList() },
                                    )
                                }
                                .padding(12.dp),
                        )
                        Row(
                            Modifier.weight(1f).clickable {
                                when (entry) {
                                    is ActionEntry.Builtin -> parameterAction = entry.id
                                    is ActionEntry.Custom -> editorAction = entry.action
                                }
                            }.padding(horizontal = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(painterResource(iconRes), contentDescription = null, modifier = Modifier.size(22.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(name, Modifier.padding(start = 8.dp), style = MaterialTheme.typography.titleMedium)
                        }
                        Switch(checked = enabled, onCheckedChange = { onToggle(id, it) })
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        if (entry is ActionEntry.Custom) {
                            TextButton(onClick = { pendingDeleteId = entry.action.id }) { Text(stringResource(R.string.action_delete)) }
                        }
                    }
                    HorizontalDivider()
                }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { showAddChoice = true }, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.action_add_custom)) }
            OutlinedButton(onClick = { showRestoreConfirmation = true }) { Text(stringResource(R.string.action_restore_defaults)) }
        }
    }

    editorAction?.let { action ->
        CustomActionEditor(
            action,
            onDismiss = { editorAction = null },
            onSave = { onSaveCustom(it); editorAction = null },
            onPickIcon = { showIconPicker = true },
        )
    }
    pendingDeleteId?.let { id ->
        AlertDialog(
            onDismissRequest = { pendingDeleteId = null },
            title = { Text(stringResource(R.string.action_delete_confirm_title)) },
            text = { Text(stringResource(R.string.action_delete_confirm_message)) },
            confirmButton = { TextButton(onClick = { onDeleteCustom(id); pendingDeleteId = null }) { Text(stringResource(R.string.action_delete)) } },
            dismissButton = { TextButton(onClick = { pendingDeleteId = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
    if (showRestoreConfirmation) {
        AlertDialog(
            onDismissRequest = { showRestoreConfirmation = false },
            title = { Text(stringResource(R.string.action_restore_confirm_title)) },
            text = { Text(stringResource(R.string.action_restore_confirm_message)) },
            confirmButton = { TextButton(onClick = { onRestoreDefaults(); showRestoreConfirmation = false }) { Text(stringResource(R.string.action_restore_defaults)) } },
            dismissButton = { TextButton(onClick = { showRestoreConfirmation = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
    if (showIconPicker) {
        AlertDialog(
            onDismissRequest = { showIconPicker = false },
            title = { Text(stringResource(R.string.action_icon)) },
            text = {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    listOf(R.drawable.ic_action_reply, R.drawable.ic_action_polish, R.drawable.ic_action_grammar, R.drawable.ic_action_translate).forEach { icon ->
                        IconButton(onClick = {
                            editorAction = editorAction?.copy(icon = iconKey(icon))
                            showIconPicker = false
                        }) { Icon(painterResource(icon), contentDescription = null) }
                    }
                }
            },
            confirmButton = {},
        )
    }
    parameterAction?.let { id ->
        ParametersDialog(id, state.parameters, onDismiss = { parameterAction = null }, onChange = onParametersChange)
    }
    if (showAddChoice) {
        AlertDialog(
            onDismissRequest = { showAddChoice = false },
            title = { Text(stringResource(R.string.action_add_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = { showAddChoice = false; editorAction = CustomAction(newId(), "", "default", "")
                            showIconPicker = false }) { Text(stringResource(R.string.action_create_scratch)) }
                    TextButton(onClick = { showAddChoice = false; showTemplatePicker = true }) { Text(stringResource(R.string.action_use_template)) }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { showAddChoice = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
    if (showTemplatePicker) {
        AlertDialog(
            onDismissRequest = { showTemplatePicker = false },
            title = { Text(stringResource(R.string.action_template_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    CustomInstructionTemplate.entries.forEach { template ->
                        val name = stringResource(template.nameResource())
                        val prompt = stringResource(template.promptResource())
                        TextButton(onClick = {
                            showTemplatePicker = false
                            editorAction = ActionTemplates.fromInstructionTemplate(template, newId(), name, prompt)
                        }, modifier = Modifier.fillMaxWidth()) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(painterResource(iconResource(template.icon)), contentDescription = null, modifier = Modifier.size(20.dp))
                                Text(name, Modifier.padding(start = 8.dp))
                            }
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { showTemplatePicker = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

internal data class DragTarget(val targetIndex: Int, val remainingOffsetPx: Float)

internal fun reorderDragTarget(
    order: List<String>,
    currentIndex: Int,
    offsetPx: Float,
    rowHeightsPx: Map<String, Float>,
    fallbackHeightPx: Float,
    spacingPx: Float,
): DragTarget {
    if (currentIndex !in order.indices || order.isEmpty()) return DragTarget(currentIndex, offsetPx)
    val direction = offsetPx.compareTo(0f)
    if (direction == 0) return DragTarget(currentIndex, offsetPx)
    var targetIndex = currentIndex
    var remainingOffset = offsetPx
    if (direction > 0) {
        while (targetIndex < order.lastIndex) {
            val nextHeight = rowHeightsPx[order[targetIndex + 1]] ?: fallbackHeightPx
            val threshold = (nextHeight + spacingPx) / 2f
            if (remainingOffset < threshold) break
            remainingOffset -= nextHeight + spacingPx
            targetIndex++
        }
    } else {
        while (targetIndex > 0) {
            val previousHeight = rowHeightsPx[order[targetIndex - 1]] ?: fallbackHeightPx
            val threshold = (previousHeight + spacingPx) / 2f
            if (remainingOffset > -threshold) break
            remainingOffset += previousHeight + spacingPx
            targetIndex--
        }
    }
    return DragTarget(targetIndex, remainingOffset)
}

private fun CustomInstructionTemplate.nameResource(): Int = when (this) {
    CustomInstructionTemplate.SUMMARY -> R.string.template_summary_name
    CustomInstructionTemplate.EXPLAIN -> R.string.template_explain_name
    CustomInstructionTemplate.CORRECT -> R.string.template_correct_name
    CustomInstructionTemplate.EXPAND -> R.string.template_expand_name
    CustomInstructionTemplate.KEY_POINTS -> R.string.template_key_points_name
    CustomInstructionTemplate.TITLE -> R.string.template_title_name
    CustomInstructionTemplate.SIMPLIFY -> R.string.template_simplify_name
}

private fun CustomInstructionTemplate.promptResource(): Int = when (this) {
    CustomInstructionTemplate.SUMMARY -> R.string.template_summary_prompt
    CustomInstructionTemplate.EXPLAIN -> R.string.template_explain_prompt
    CustomInstructionTemplate.CORRECT -> R.string.template_correct_prompt
    CustomInstructionTemplate.EXPAND -> R.string.template_expand_prompt
    CustomInstructionTemplate.KEY_POINTS -> R.string.template_key_points_prompt
    CustomInstructionTemplate.TITLE -> R.string.template_title_prompt
    CustomInstructionTemplate.SIMPLIFY -> R.string.template_simplify_prompt
}

private fun iconResource(key: String): Int = when (key) {
    "polish" -> R.drawable.ic_action_polish
    "grammar" -> R.drawable.ic_action_grammar
    "translate" -> R.drawable.ic_action_translate
    else -> R.drawable.ic_action_reply
}

private fun iconKey(icon: Int): String = when (icon) {
    R.drawable.ic_action_polish -> "polish"
    R.drawable.ic_action_grammar -> "grammar"
    R.drawable.ic_action_translate -> "translate"
    else -> "reply"
}

private fun entryId(entry: ActionEntry): String = when (entry) {
    is ActionEntry.Builtin -> entry.id.serialized
    is ActionEntry.Custom -> entry.action.id
}

@Composable
private fun CustomActionEditor(action: CustomAction, onDismiss: () -> Unit, onSave: (CustomAction) -> Unit, onPickIcon: () -> Unit) {
    var name by remember(action.id) { mutableStateOf(action.name) }
    var prompt by remember(action.id) { mutableStateOf(action.prompt) }
    var source by remember(action.id) { mutableStateOf(action.inputSource) }
    var outputState by remember(action.id) { mutableStateOf(CustomActionEditorOutputState(action.safeOutputMode())) }
    var showExitConfirmation by remember(action.id) { mutableStateOf(false) }
    val output = outputState.outputMode
    val baseline = remember(action.id) { action.copy(outputMode = action.safeOutputMode()) }
    val edited = action.copy(name = name.trim(), prompt = prompt, inputSource = source, outputMode = output)
    val dirty = edited != baseline
    fun selectSource(next: ActionInputSource) {
        outputState = outputState.selectSource(source, next)
        source = next
    }
    fun requestDismiss() {
        if (dirty) showExitConfirmation = true else onDismiss()
    }
    fun save() {
        if (name.isNotBlank() && prompt.isNotBlank()) onSave(edited.copy(outputMode = edited.safeOutputMode()))
    }
    AlertDialog(onDismissRequest = ::requestDismiss, title = {
        Text(stringResource(if (action.name.isBlank()) R.string.action_new_custom_title else R.string.action_edit_custom_title))
    }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(name, { name = it }, label = { Text(stringResource(R.string.action_name)) }, singleLine = true)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(painterResource(iconResource(action.icon)), contentDescription = null, modifier = Modifier.size(22.dp))
                TextButton(onClick = onPickIcon) { Text(stringResource(R.string.action_icon)) }
            }
            OutlinedTextField(
                prompt,
                { prompt = it },
                label = { Text(stringResource(R.string.action_prompt)) },
                placeholder = { Text(stringResource(R.string.action_prompt_example)) },
                supportingText = { Text(stringResource(R.string.action_prompt_help)) },
                minLines = 3,
            )
            Text(stringResource(R.string.action_input_source), style = MaterialTheme.typography.titleSmall)
            SourceOptions(source, ::selectSource)
            Text(
                stringResource(when (source) {
                    ActionInputSource.INPUT -> R.string.source_input_help
                    ActionInputSource.READING -> R.string.source_reading_help
                    ActionInputSource.AUTO -> R.string.source_auto_help
                }),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(stringResource(R.string.action_output_mode), style = MaterialTheme.typography.titleSmall)
            val outputOptions = buildList {
                if (source != ActionInputSource.READING) add(ActionOutputMode.REPLACE_INPUT to R.string.mode_fill_input)
                add(ActionOutputMode.SHOW_RESULT to R.string.mode_show_result)
                add(ActionOutputMode.COPY_TO_CLIPBOARD to R.string.mode_copy_clipboard)
            }
            CompactSegments(outputOptions, output) { outputState = outputState.selectOutput(it, source) }
            if (outputState.fallbackNoticeVisible) {
                Text(stringResource(R.string.action_output_fallback_notice), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
            Text(stringResource(R.string.action_menu_preview), style = MaterialTheme.typography.titleSmall)
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(painterResource(iconResource(action.icon)), contentDescription = null, modifier = Modifier.size(20.dp))
                Text(name.ifBlank { stringResource(R.string.action_name) }, Modifier.padding(start = 8.dp), maxLines = 2)
            }
        }
    }, confirmButton = { TextButton(onClick = ::save, enabled = name.isNotBlank() && prompt.isNotBlank()) { Text(stringResource(R.string.save)) } }, dismissButton = { TextButton(onClick = ::requestDismiss) { Text(stringResource(R.string.cancel)) } })
    if (showExitConfirmation) AlertDialog(
        onDismissRequest = { showExitConfirmation = false },
        title = { Text(stringResource(R.string.save_changes_title)) },
        text = { Text(stringResource(R.string.save_changes_message)) },
        confirmButton = { TextButton(onClick = ::save, enabled = name.isNotBlank() && prompt.isNotBlank()) { Text(stringResource(R.string.save_changes_save)) } },
        dismissButton = {
            Row {
                TextButton(onClick = { showExitConfirmation = false; onDismiss() }) { Text(stringResource(R.string.save_changes_discard)) }
                TextButton(onClick = { showExitConfirmation = false }) { Text(stringResource(R.string.save_changes_continue)) }
            }
        },
    )
}

@Composable
private fun SourceOptions(selected: ActionInputSource, onSelected: (ActionInputSource) -> Unit) {
    CompactSegments(
        listOf(
            ActionInputSource.AUTO to R.string.source_auto,
            ActionInputSource.INPUT to R.string.source_input,
            ActionInputSource.READING to R.string.source_reading,
        ),
        selected,
        onSelected,
    )
}

@Composable
private fun <T> CompactSegments(options: List<Pair<T, Int>>, selected: T, onSelected: (T) -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        options.forEach { (value, label) ->
            val isSelected = value == selected
            Box(
                Modifier.weight(1f)
                    .heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(if (isSelected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface)
                    .border(1.dp, if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline, RoundedCornerShape(10.dp))
                    .clickable { onSelected(value) }
                    .padding(horizontal = 5.dp, vertical = 8.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    stringResource(label),
                    style = MaterialTheme.typography.labelMedium,
                    color = if (isSelected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                )
            }
        }
    }
}

@Composable
private fun OptionRow(label: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable { onClick() }.padding(horizontal = 4.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = { onClick() })
        Text(label)
    }
}

@Composable
private fun ParametersDialog(
    id: ActionId,
    initial: ActionParameters,
    onDismiss: () -> Unit,
    onChange: (original: ActionParameters, edited: ActionParameters) -> Unit,
) {
    var params by remember(id, initial) { mutableStateOf(initial) }
    var showExitConfirmation by remember(id, initial) { mutableStateOf(false) }
    var showConflict by remember(id, initial) { mutableStateOf(false) }
    val dirty = params != initial
    val hasConflict = id == ActionId.TRANSLATE && params.translateMode == TranslateMode.SMART_SWITCH &&
        LanguageCatalog.hasSmartSwitchConflict(params.translateLangA, params.translateLangB)
    fun requestDismiss() { if (dirty) showExitConfirmation = true else onDismiss() }
    fun save() {
        if (id == ActionId.TRANSLATE && params.translateMode == TranslateMode.SMART_SWITCH &&
            LanguageCatalog.hasSmartSwitchConflict(params.translateLangA, params.translateLangB)
        ) {
            showConflict = true
            return
        }
        onChange(initial, params); onDismiss()
    }
    AlertDialog(onDismissRequest = ::requestDismiss, title = { Text(stringResource(id.meta().name) + " · " + stringResource(R.string.action_parameters)) }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            when (id) {
                ActionId.POLISH -> {
                    Text(stringResource(R.string.polish_level), style = MaterialTheme.typography.titleSmall)
                    RadioOptions(listOf(PolishLevel.LIGHT to R.string.level_light, PolishLevel.BALANCED to R.string.level_balanced, PolishLevel.STRONG to R.string.level_strong), params.polishLevel) { params = params.copy(polishLevel = it) }
                }
                ActionId.TRANSLATE -> {
                    Text(stringResource(R.string.translate_selection_mode), style = MaterialTheme.typography.titleSmall)
                    RadioOptions(
                        listOf(TranslateSelectionMode.PARAGRAPH to R.string.translate_paragraph, TranslateSelectionMode.WORD to R.string.translate_word),
                        params.translateSelectionMode,
                    ) { params = params.copy(translateSelectionMode = it) }
                    Text(stringResource(R.string.translate_mode), style = MaterialTheme.typography.titleSmall)
                    RadioOptions(listOf(TranslateMode.SMART_SWITCH to R.string.mode_smart_switch, TranslateMode.FIXED to R.string.mode_fixed), params.translateMode) { params = params.copy(translateMode = it) }
                    if (params.translateMode == TranslateMode.SMART_SWITCH) {
                        LanguageSelectRow(
                            label = stringResource(R.string.translate_lang_a),
                            value = params.translateLangA,
                            allowSystem = true,
                            recentTargets = params.recentTranslateTargets,
                            onSelect = { params = params.copy(translateLangA = it) },
                        )
                        if (params.translateLangA == LanguageCatalog.SYSTEM) {
                            Text(
                                stringResource(R.string.translate_language_a_hint),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        LanguageSelectRow(
                            label = stringResource(R.string.translate_lang_b),
                            value = params.translateLangB,
                            allowSystem = false,
                            recentTargets = params.recentTranslateTargets,
                            onSelect = { params = params.copy(translateLangB = it) },
                        )
                        if (LanguageCatalog.hasSmartSwitchConflict(params.translateLangA, params.translateLangB)) {
                            Text(
                                stringResource(R.string.translate_same_language_error),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                        Text(
                            stringResource(R.string.translate_english_special_note),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (params.translateMode == TranslateMode.FIXED) {
                        LanguageSelectRow(
                            label = stringResource(R.string.translate_fixed_target),
                            value = params.translateFixedTarget,
                            allowSystem = false,
                            recentTargets = params.recentTranslateTargets,
                            onSelect = { params = params.copy(translateFixedTarget = it) },
                        )
                    }
                }
                ActionId.GENERATE_REPLY -> {
                    Text(stringResource(R.string.reply_default_style), style = MaterialTheme.typography.titleSmall)
                    val defaultStyleLabels = mapOf(
                        "auto" to R.string.style_auto,
                        "natural" to R.string.style_natural,
                        "friendly" to R.string.style_friendly,
                        "concise" to R.string.style_concise,
                        "professional" to R.string.style_professional,
                    )
                    RadioOptions(defaultStyleLabels.map { it.key to it.value }, params.replyDefaultStyleId) {
                        params = params.copy(replyDefaultStyleId = it)
                    }
                    OutlinedTextField(params.replyPersonalStyle, { params = params.copy(replyPersonalStyle = it) }, label = { Text(stringResource(R.string.reply_personal_style)) }, placeholder = { Text(stringResource(R.string.reply_personal_style_hint)) }, minLines = 3)
                    Text(stringResource(R.string.reply_length), style = MaterialTheme.typography.titleSmall)
                    RadioOptions(listOf("Auto" to R.string.length_auto, "Short" to R.string.length_short, "Long" to R.string.length_long), params.replyLength) { params = params.copy(replyLength = it) }
                }
            }
        }
    }, confirmButton = { TextButton(onClick = { if (hasConflict) showConflict = true else save() }) { Text(stringResource(R.string.done)) } }, dismissButton = { TextButton(onClick = ::requestDismiss) { Text(stringResource(R.string.cancel)) } })
    if (showExitConfirmation) AlertDialog(
        onDismissRequest = { showExitConfirmation = false },
        title = { Text(stringResource(R.string.save_changes_title)) },
        text = { Text(stringResource(R.string.save_changes_message)) },
        confirmButton = { TextButton(onClick = { if (hasConflict) showConflict = true else save() }) { Text(stringResource(R.string.save_changes_save)) } },
        dismissButton = {
            Row {
                TextButton(onClick = { showExitConfirmation = false; onDismiss() }) { Text(stringResource(R.string.save_changes_discard)) }
                TextButton(onClick = { showExitConfirmation = false }) { Text(stringResource(R.string.save_changes_continue)) }
            }
        },
    )
    if (showConflict) AlertDialog(
        onDismissRequest = { showConflict = false },
        title = { Text(stringResource(R.string.translate_same_language_error_title)) },
        text = { Text(stringResource(R.string.translate_same_language_error)) },
        confirmButton = { TextButton(onClick = { showConflict = false }) { Text(stringResource(R.string.done)) } },
        dismissButton = {},
    )
}

@Composable
private fun LanguageSelectRow(
    label: String,
    value: String,
    allowSystem: Boolean,
    recentTargets: List<String>,
    onSelect: (String) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    val context = androidx.compose.ui.platform.LocalContext.current
    val display = when (val canonical = LanguageCatalog.canonicalOrCustom(value)) {
        null, LanguageCatalog.SYSTEM -> stringResource(R.string.translate_follow_system)
        else -> LanguageCatalog.localizedName(context, canonical)
    }
    Row(
        Modifier.fillMaxWidth().clickable { open = true }.padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(display, style = MaterialTheme.typography.bodyLarge)
        }
        Text("›", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    if (open) {
        AlertDialog(
            onDismissRequest = { open = false },
            title = { Text(stringResource(R.string.translate_language_picker_title)) },
            text = {
                val localizedNames = LanguageCatalog.languagesForPicker().associate {
                    it.id to LanguageCatalog.localizedName(context, it.id)
                }
                val groups = LanguageCatalog.pickerGroups(
                    localizedNames = localizedNames,
                    locale = context.resources.configuration.locales[0] ?: java.util.Locale.getDefault(),
                    recentIds = recentTargets,
                    query = query,
                )
                val filteredLanguages = groups.recent + groups.remaining
                val systemName = stringResource(R.string.translate_follow_system)
                val normalizedQuery = query.trim().lowercase(java.util.Locale.ROOT)
                val showSystem = allowSystem && (normalizedQuery.isEmpty() ||
                    systemName.lowercase(java.util.Locale.ROOT).contains(normalizedQuery))
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    val listMaxHeight = (maxHeight - 76.dp).coerceAtLeast(0.dp)
                    Column(
                        Modifier.fillMaxWidth().heightIn(max = maxHeight),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedTextField(
                            value = query,
                            onValueChange = { query = it },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            placeholder = { Text(stringResource(R.string.translate_language_search)) },
                        )
                        LazyColumn(Modifier.fillMaxWidth().heightIn(max = listMaxHeight)) {
                        if (showSystem) {
                            item(key = LanguageCatalog.SYSTEM) {
                                OptionRow(systemName, value == LanguageCatalog.SYSTEM) {
                                    open = false
                                    onSelect(LanguageCatalog.SYSTEM)
                                }
                            }
                        }
                        if (groups.recent.isEmpty() && groups.remaining.isEmpty() && !showSystem) {
                            item(key = "no-language-results") {
                                Text(
                                    stringResource(R.string.translate_language_no_results),
                                    modifier = Modifier.fillMaxWidth().padding(vertical = 20.dp),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        if (groups.recent.isNotEmpty()) {
                            item(key = "recent-header") {
                                Text(stringResource(R.string.translate_recent_languages), modifier = Modifier.fillMaxWidth().padding(start = 12.dp, top = 8.dp, bottom = 4.dp), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelSmall)
                            }
                        }
                        items(groups.recent, key = { "recent-${it.code}" }) { language ->
                            LanguageDisplayRow(
                                display = LanguageCatalog.rowDisplay(context, language),
                                selected = LanguageCatalog.canonicalize(value) == language.code,
                                onClick = { open = false; onSelect(language.code) },
                            )
                        }
                        if (groups.remaining.isNotEmpty() && groups.recent.isNotEmpty()) {
                            item(key = "all-header") {
                                Text(stringResource(R.string.translate_all_languages), modifier = Modifier.fillMaxWidth().padding(start = 12.dp, top = 8.dp, bottom = 4.dp), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelSmall)
                            }
                        }
                        items(groups.remaining, key = { it.code }) { language ->
                            LanguageDisplayRow(
                                display = LanguageCatalog.rowDisplay(context, language),
                                selected = LanguageCatalog.canonicalize(value) == language.code,
                                onClick = { open = false; onSelect(language.code) },
                            )
                        }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { open = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

@Composable
private fun <T> RadioOptions(options: List<Pair<T, Int>>, selected: T, onSelected: (T) -> Unit) {
    options.forEach { (value, label) ->
        OptionRow(stringResource(label), selected == value) { onSelected(value) }
    }
}
