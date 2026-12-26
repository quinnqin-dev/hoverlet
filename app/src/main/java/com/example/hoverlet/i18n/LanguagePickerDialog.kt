package com.example.hoverlet.i18n

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.hoverlet.R
import java.util.Locale

@Composable
fun LanguagePickerDialog(
    currentLanguage: AppLanguage,
    onDismiss: () -> Unit,
    onSelect: (AppLanguage) -> Unit,
) {
    var query by remember { mutableStateOf("") }
    val context = LocalContext.current
    val locale = context.resources.configuration.locales[0] ?: Locale.getDefault()
    val localizedNames = remember(context) {
        LanguageCatalog.interfaceLanguages().associate { it.id to LanguageCatalog.localizedName(context, it.id) }
    }
    val groups = LanguageCatalog.pickerGroups(
        localizedNames = localizedNames,
        locale = locale,
        query = query,
        interfaceOnly = true,
    )
    val appLanguages = groups.remaining.mapNotNull { language ->
        AppLanguage.fromRegistryId(language.id)?.let { language to it }
    }
    val systemName = stringResource(R.string.language_system)
    val showSystem = query.isBlank() || systemName.contains(query.trim(), ignoreCase = true)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.language_dialog_title)) },
        text = {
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
                            item(key = "system") {
                                LanguageDisplayRow(
                                    display = LanguageRowDisplay(systemName, systemName, false),
                                    selected = currentLanguage == AppLanguage.SYSTEM,
                                    onClick = { onSelect(AppLanguage.SYSTEM) },
                                )
                            }
                        }
                        val matches = appLanguages
                        if (matches.isEmpty() && !showSystem) {
                            item(key = "no-results") {
                                Text(
                                    stringResource(R.string.translate_language_no_results),
                                    Modifier.fillMaxWidth().padding(vertical = 18.dp),
                                )
                            }
                        }
                        items(matches, key = { it.first.id }) { (language, appLanguage) ->
                            val selected = currentLanguage == appLanguage
                            LanguageDisplayRow(
                                display = LanguageCatalog.rowDisplay(context, language),
                                selected = selected,
                                onClick = { onSelect(appLanguage) },
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}
