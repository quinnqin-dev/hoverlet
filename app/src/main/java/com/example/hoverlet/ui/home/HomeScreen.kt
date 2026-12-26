package com.example.hoverlet.ui.home

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.TextButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.hoverlet.R
import com.example.hoverlet.i18n.AppLanguage
import com.example.hoverlet.i18n.LanguagePickerDialog
import com.example.hoverlet.settings.providerIconRes
import com.example.hoverlet.ui.theme.UiTokens
import com.example.hoverlet.ai.provider.ProviderId

/**
 * Home screen: service status, permission warnings, and entry points to the
 * AI provider, Actions, Appearance and Language. The floating ball itself is
 * owned by the accessibility service; this screen only configures it.
 */
@Composable
fun HomeScreen(
    serviceEnabled: Boolean,
    accessibilityEnabled: Boolean,
    accessibilityConnected: Boolean = false,
    batteryOptimizationIgnored: Boolean,
    currentLanguage: AppLanguage,
    providerId: ProviderId,
    versionName: String,
    onServiceEnabledChange: (Boolean) -> Unit,
    onLanguageChange: (AppLanguage) -> Unit,
    onOpenAbout: () -> Unit,
    onOpenProvider: () -> Unit,
    onOpenActions: () -> Unit,
    onOpenAppearance: () -> Unit,
    onOpenDiagnostics: () -> Unit,
    onFixPermissions: () -> Unit,
    onFixBatteryOptimization: () -> Unit,
    onOpenHowToUse: () -> Unit = {},
    onOpenAppDetails: () -> Unit = {},
) {
    var showLanguagePicker by remember { mutableStateOf(false) }
    var showAccessibilityDisclosure by remember { mutableStateOf(false) }
    var showAccessibilityHelp by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.systemBars).padding(horizontal = UiTokens.PageGutter, vertical = 16.dp),
    ) {
        Column(
            modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(bottom = 4.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = stringResource(R.string.app_name),
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                IconButton(onClick = onOpenAbout) {
                    Icon(
                        painter = painterResource(R.drawable.ic_info),
                        contentDescription = stringResource(R.string.about_title),
                    )
                }
            }

            if (accessibilityEnabled) {
                Text(stringResource(R.string.home_status_normal), style = MaterialTheme.typography.titleLarge)
                Card(Modifier.fillMaxWidth().heightIn(min = UiTokens.SettingsRowMinHeight)) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = stringResource(if (serviceEnabled) R.string.home_service_status_on else R.string.home_service_status_off),
                                style = MaterialTheme.typography.titleMedium,
                            )
                            Text(
                                text = stringResource(if (accessibilityConnected) R.string.home_service_toggle else R.string.permission_accessibility_enabled_not_connected),
                                style = MaterialTheme.typography.bodyMedium,
                                color = if (accessibilityConnected) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
                            )
                        }
                        Switch(checked = serviceEnabled, onCheckedChange = onServiceEnabledChange)
                    }
                }
            } else {
                Text(stringResource(R.string.home_status_exception), style = MaterialTheme.typography.titleLarge)
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(stringResource(R.string.home_service_not_running), style = MaterialTheme.typography.titleMedium)
                                Text(
                                    stringResource(R.string.home_permission_not_enabled),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.error,
                                )
                            }
                            Switch(
                            checked = false,
                            onCheckedChange = { if (it) showAccessibilityDisclosure = true },
                        )
                        }
                        Button(onClick = { showAccessibilityDisclosure = true }, modifier = Modifier.fillMaxWidth()) {
                            Text(stringResource(R.string.home_restore_permission))
                        }
                    }
                }
            }
            if (!batteryOptimizationIgnored) {
                PermissionWarning(R.string.home_permission_battery, onFixBatteryOptimization)
            }

            HomeRow(R.string.home_ai_provider, providerIconRes(providerId), null, onOpenProvider)
            HomeRow(R.string.home_actions, R.drawable.ic_home_actions, null, onOpenActions)
            HomeRow(R.string.home_appearance, R.drawable.ic_appearance, null, onOpenAppearance)
            HomeRow(R.string.how_to_use_title, R.drawable.ic_action_reply, null, onOpenHowToUse)
            HomeRow(
                label = R.string.home_language,
                icon = R.drawable.ic_language,
                subtitle = stringResource(languageLabel(currentLanguage)),
                onClick = { showLanguagePicker = true },
            )
            HomeRow(R.string.home_diagnostics, R.drawable.ic_diagnostics, null, onOpenDiagnostics)
        }

        Text(
            text = stringResource(R.string.home_version, versionName),
            modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }

    if (showAccessibilityDisclosure) {
        AlertDialog(
            onDismissRequest = { showAccessibilityDisclosure = false; showAccessibilityHelp = false },
            title = { Text(stringResource(R.string.permission_accessibility_dialog_title)) },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(stringResource(R.string.permissions_accessibility_desc))
                    Text(stringResource(R.string.permissions_privacy_note))
                    Text(stringResource(R.string.permission_accessibility_steps_title), style = MaterialTheme.typography.titleSmall)
                    Text(stringResource(R.string.permission_accessibility_step1))
                    Text(stringResource(R.string.permission_accessibility_step2))
                    Text(stringResource(R.string.permission_accessibility_step3))
                    TextButton(onClick = { showAccessibilityHelp = !showAccessibilityHelp }) {
                        Text(stringResource(R.string.permission_accessibility_help_link))
                    }
                    if (showAccessibilityHelp) {
                        Text(stringResource(R.string.permission_accessibility_help_not_found), style = MaterialTheme.typography.bodySmall)
                        Text(stringResource(R.string.permission_accessibility_help_restricted), style = MaterialTheme.typography.bodySmall)
                        OutlinedButton(onClick = {
                            showAccessibilityDisclosure = false
                            showAccessibilityHelp = false
                            onOpenAppDetails()
                        }) { Text(stringResource(R.string.permission_open_app_details)) }
                    }
                }
            },
            confirmButton = {
                Button(onClick = {
                    showAccessibilityDisclosure = false
                    showAccessibilityHelp = false
                    onFixPermissions()
                }) { Text(stringResource(R.string.home_open_accessibility_settings)) }
            },
            dismissButton = {
                TextButton(onClick = { showAccessibilityDisclosure = false; showAccessibilityHelp = false }) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }

    if (showLanguagePicker) {
        LanguagePickerDialog(
            currentLanguage = currentLanguage,
            onDismiss = { showLanguagePicker = false },
            onSelect = { language ->
                showLanguagePicker = false
                onLanguageChange(language)
            },
        )
    }
}

@Composable
private fun PermissionWarning(message: Int, onClick: () -> Unit) {
    Card(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
        Text(
            text = stringResource(message),
            modifier = Modifier.padding(16.dp),
            color = MaterialTheme.colorScheme.error,
        )
    }
}

@Composable
private fun HomeRow(label: Int, icon: Int, subtitle: String?, onClick: () -> Unit) {
    Card(onClick = onClick, modifier = Modifier.fillMaxWidth().heightIn(min = UiTokens.SettingsRowMinHeight)) {
        Row(
            modifier = Modifier.fillMaxWidth().heightIn(min = UiTokens.SettingsRowMinHeight).padding(UiTokens.CardPadding),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Image(
                painter = painterResource(icon),
                contentDescription = null,
                colorFilter = if (icon in setOf(R.drawable.ic_provider_openai, R.drawable.ic_provider_deepseek, R.drawable.ic_provider_openrouter)) null else ColorFilter.tint(MaterialTheme.colorScheme.onSurfaceVariant),
                modifier = Modifier.size(28.dp),
            )
            Column(Modifier.weight(1f)) {
                Text(stringResource(label), style = MaterialTheme.typography.titleMedium)
                if (subtitle != null) {
                    Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Text("›", style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun languageLabel(language: AppLanguage): Int = when (language) {
    AppLanguage.SYSTEM -> R.string.language_system
    AppLanguage.ENGLISH -> R.string.language_english
    AppLanguage.SIMPLIFIED_CHINESE -> R.string.language_simplified_chinese
    AppLanguage.TRADITIONAL_CHINESE -> R.string.language_traditional_chinese
}