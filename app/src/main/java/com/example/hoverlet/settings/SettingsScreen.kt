package com.example.hoverlet.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.semantics.password
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.size
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.Image
import androidx.compose.ui.layout.ContentScale
import com.example.hoverlet.R
import com.example.hoverlet.ai.provider.ProviderDefinition
import com.example.hoverlet.ai.provider.ProviderGroup
import com.example.hoverlet.ai.provider.ProviderId
import com.example.hoverlet.ai.provider.ProviderRegistry
import com.example.hoverlet.diagnostics.ProviderVerificationSnapshot
import com.example.hoverlet.diagnostics.ProviderVerificationStatus
import com.example.hoverlet.diagnostics.ProviderConnectionFormatter
import com.example.hoverlet.diagnostics.ProviderBindingResolver
import com.example.hoverlet.diagnostics.ProviderConnectionTester
import com.example.hoverlet.ai.oauth.OpenAiOssStatus
import com.example.hoverlet.ai.oauth.OpenAiOssUiState
import com.example.hoverlet.ai.oauth.reasonStringRes
import com.example.hoverlet.ai.provider.ApiErrorKind
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import com.example.hoverlet.ui.theme.UiTokens
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
fun SettingsScreen(
    settings: AppSettings,
    apiKeyStore: ApiKeyStore,
    onSave: suspend (ProviderId, DraftSettings) -> Unit,
    verification: ProviderVerificationSnapshot = ProviderVerificationSnapshot(),
    verificationRunningAnywhere: Boolean = verification.status == ProviderVerificationStatus.RUNNING,
    onRetryVerification: (ProviderId) -> Unit = {},
    onCancelVerification: () -> Unit = {},
    onConfigurationEdited: (ProviderId) -> Unit = {},
    onBack: () -> Unit,
    subscriptionState: OpenAiOssUiState = OpenAiOssUiState(),
    onConnectionModeSelected: (String) -> Unit = {},
    onStartChatGptAuthorization: (String?) -> Unit = {},
    onCancelChatGptAuthorization: () -> Unit = {},
    subscriptionModelSave: (String) -> Unit = {},
    onTestChatGptConnection: (String?) -> Unit = {},
    onDisconnectChatGpt: () -> Unit = {},
    onRefreshChatGptModels: () -> Unit = {},
    detailRequestToken: Int = 0,
) {
    var selected by remember(detailRequestToken) {
        mutableStateOf<ProviderId?>(if (detailRequestToken > 0) ProviderId.OPENAI else null)
    }
    BackHandler(enabled = selected != null) { selected = null }
    if (selected == null) {
        ProviderListScreen(
            onBack = onBack,
            onSelect = { selected = it },
        )
    } else {
        ProviderDetailScreen(
            definition = ProviderRegistry.definition(selected!!),
            settings = settings,
            apiKeyStore = apiKeyStore,
            verification = verification,
            verificationRunningAnywhere = verificationRunningAnywhere,
            onRetryVerification = onRetryVerification,
            onCancelVerification = onCancelVerification,
            onConfigurationEdited = onConfigurationEdited,
            onBack = { selected = null },
            onSave = onSave,
            subscriptionState = subscriptionState,
            onConnectionModeSelected = onConnectionModeSelected,
            onStartChatGptAuthorization = onStartChatGptAuthorization,
            onCancelChatGptAuthorization = onCancelChatGptAuthorization,
            subscriptionModelSave = subscriptionModelSave,
            onTestChatGptConnection = onTestChatGptConnection,
            onDisconnectChatGpt = onDisconnectChatGpt,
            onRefreshChatGptModels = onRefreshChatGptModels,
        )
    }
}

@Composable
private fun ProviderListScreen(
    onBack: () -> Unit,
    onSelect: (ProviderId) -> Unit,
) {
    val context = LocalContext.current
    val apiProviders = listOf(ProviderId.OPENAI, ProviderId.DEEPSEEK, ProviderId.OPENROUTER)
        .map(ProviderRegistry::definition)
    Column(
        modifier = Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).verticalScroll(rememberScrollState()).padding(horizontal = UiTokens.PageGutter, vertical = UiTokens.PageGutter),
        verticalArrangement = Arrangement.spacedBy(0.dp),
    ) {
        Text(stringResource(R.string.ai_provider), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold)
        apiProviders.forEach { provider ->
            ProviderRow(provider.displayName, "", providerIconRes(provider.id), enabled = true) { onSelect(provider.id) }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = .55f), modifier = Modifier.padding(top = 8.dp))
        ProviderRow(context.getString(R.string.custom_provider), context.getString(R.string.openai_compatible), providerIconRes(ProviderId.CUSTOM_OPENAI_COMPATIBLE), enabled = true) {
            onSelect(ProviderId.CUSTOM_OPENAI_COMPATIBLE)
        }
    }
}

@Composable
private fun ProviderRow(title: String, subtitle: String, iconRes: Int, enabled: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = UiTokens.SettingsRowMinHeight).clickable(enabled = enabled, onClick = onClick).padding(vertical = 13.dp),
        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Image(
            painter = painterResource(iconRes),
            contentDescription = title,
            colorFilter = if (iconRes == R.drawable.ic_provider_custom) ColorFilter.tint(MaterialTheme.colorScheme.onSurfaceVariant) else null,
            modifier = Modifier.size(28.dp),
            contentScale = ContentScale.Inside,
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurface.copy(alpha = .45f))
            if (subtitle.isNotBlank()) Text(subtitle, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Text("›", style = MaterialTheme.typography.headlineLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}


@Composable
private fun ProviderDetailScreen(
    definition: ProviderDefinition,
    settings: AppSettings,
    apiKeyStore: ApiKeyStore,
    verification: ProviderVerificationSnapshot,
    verificationRunningAnywhere: Boolean = verification.status == ProviderVerificationStatus.RUNNING,
    onRetryVerification: (ProviderId) -> Unit,
    onCancelVerification: () -> Unit,
    onConfigurationEdited: (ProviderId) -> Unit,
    onBack: () -> Unit,
    onSave: suspend (ProviderId, DraftSettings) -> Unit,
    subscriptionState: OpenAiOssUiState = OpenAiOssUiState(),
    onConnectionModeSelected: (String) -> Unit = {},
    onStartChatGptAuthorization: (String?) -> Unit = {},
    onCancelChatGptAuthorization: () -> Unit = {},
    subscriptionModelSave: (String) -> Unit = {},
    onTestChatGptConnection: (String?) -> Unit = {},
    onDisconnectChatGpt: () -> Unit = {},
    onRefreshChatGptModels: () -> Unit = {},
) {
    val resolved = ProviderRegistry.resolve(settings, definition.id)
    val initialDraft = remember(definition.id) {
        DraftSettings(
            resolved.endpoint,
            resolved.model,
            runCatching { apiKeyStore.read(definition.id, "default") }.getOrNull().orEmpty(),
        )
    }
    val hasStoredApiKey = remember(definition.id) {
        runCatching { apiKeyStore.hasStoredCredential(definition.id, "default") }.getOrDefault(false)
    }
    val connectionMode = if (definition.id == ProviderId.OPENAI) {
        settings.resolvedOpenAiConnectionMode(hasStoredApiKey)
    } else {
        OpenAiConnectionModes.API_KEY
    }
    var baseline by remember(definition.id) { mutableStateOf(initialDraft) }
    var apiUrl by remember(definition.id) { mutableStateOf(initialDraft.apiUrl) }
    var model by remember(definition.id) { mutableStateOf(initialDraft.model) }
    var apiKey by remember(definition.id) { mutableStateOf(initialDraft.apiKey) }
    var hasStoredKey by remember(definition.id) { mutableStateOf(initialDraft.apiKey.isNotEmpty()) }
    // Derive the binding from the persisted settings and credential store (not from the editable
    // draft key field), so this page uses the exact same binding/fingerprint as App Diagnostics,
    // the overlay diagnostics panel and the request runtime.
    val binding = ProviderBindingResolver.resolveWithStore(settings, apiKeyStore, definition.id)
    val currentConfigVersion = binding.configVersion
    val verificationMatches = verification.providerId == definition.id &&
        verification.isCurrent &&
        verification.connectionMode == binding.connectionMode &&
        verification.configVersion.isNotEmpty() &&
        verification.configVersion == currentConfigVersion
    var saved by remember(definition.id) { mutableStateOf(false) }
    var showExitConfirmation by remember(definition.id) { mutableStateOf(false) }
    var saving by remember(definition.id) { mutableStateOf(false) }
    var saveFailed by remember(definition.id) { mutableStateOf(false) }
    val dialogSaveFailed = remember(definition.id) { mutableStateOf(false) }
    var showRetrySavePrompt by remember(definition.id) { mutableStateOf(false) }
    var hadVerificationFailure by remember(definition.id) {
        mutableStateOf(verification.providerId == definition.id && verification.status == ProviderVerificationStatus.FAILURE)
    }
    fun markConfigurationEdited() {
        // Draft edits only hide the persisted status locally; saved configuration keeps its
        // last verification state until a save actually changes the configuration.
    }
    val draft = DraftSettings(apiUrl.trim(), model.trim(), apiKey)
    val dirty = draft != baseline
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    BackHandler(enabled = true) {
        if (saving) return@BackHandler
        if (dirty) showExitConfirmation = true else onBack()
    }
    val savedKeyReadFailed = definition.authMethod != com.example.hoverlet.ai.provider.AuthMethod.NONE &&
        apiKeyStore.hasStoredCredential(definition.id, "default") && !hasStoredKey
    val canSave = !saving && !savedKeyReadFailed && model.isNotBlank() &&
        (definition.id != ProviderId.CUSTOM_OPENAI_COMPATIBLE || apiUrl.isNotBlank()) &&
        (definition.authMethod == com.example.hoverlet.ai.provider.AuthMethod.NONE ||
            com.example.hoverlet.ai.provider.ApiCredential.normalize(apiKey).isNotBlank())
    fun saveDraft(onSuccess: () -> Unit, fromDialog: Boolean = false) {
        if (!canSave) return
        scope.launch {
            saving = true
            saveFailed = false
            try {
                onSave(definition.id, draft)
                baseline = draft
                apiKey = draft.apiKey
                hasStoredKey = draft.apiKey.isNotEmpty()
                hadVerificationFailure = false
                saved = true
                onSuccess()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                saveFailed = true
                if (fromDialog) dialogSaveFailed.value = true
            } finally {
                saving = false
            }
        }
    }

    Column(modifier = Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).imePadding().verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(definition.displayName, style = MaterialTheme.typography.headlineMedium)
        if (definition.id == ProviderId.OPENAI && OpenAiConnectionModes.SUBSCRIPTION_AVAILABLE) {
            OpenAiConnectionModeSelector(
                selectedMode = connectionMode,
                enabled = !subscriptionState.isRunning && !saving,
                onSelect = { mode ->
                    if (mode != connectionMode) onConnectionModeSelected(mode)
                },
            )
        }
        if (definition.id == ProviderId.OPENAI && connectionMode == OpenAiConnectionModes.CHATGPT_SUBSCRIPTION) {
            OpenAiSubscriptionSection(
                state = subscriptionState,
                onStart = { onStartChatGptAuthorization(subscriptionState.selectedModel) },
                onCancel = onCancelChatGptAuthorization,
                onSelectModel = { model ->
                    subscriptionModelSave(model)
                },
                onTest = { onTestChatGptConnection(subscriptionState.selectedModel) },
                onReconnect = { onStartChatGptAuthorization(subscriptionState.selectedModel) },
                onDisconnect = onDisconnectChatGpt,
                onRefreshModels = onRefreshChatGptModels,
            )
            return@Column
        }
        if (!dirty) {
            val effectiveStatus = if (verificationMatches) verification.status else ProviderVerificationStatus.UNVERIFIED
            val effectiveError = if (verificationMatches) verification.errorKind else null
            val effectiveDuration = if (verificationMatches) verification.durationMillis else null
            Row(Modifier.fillMaxWidth().heightIn(min = UiTokens.SettingsRowMinHeight), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                when (effectiveStatus) {
                    ProviderVerificationStatus.RUNNING -> {
                        androidx.compose.material3.CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                        Text(stringResource(R.string.provider_test_running), modifier = Modifier.weight(1f))
                        TextButton(onClick = onCancelVerification) { Text(stringResource(R.string.cancel)) }
                    }
                    ProviderVerificationStatus.SUCCESS -> {
                        Text("✓", color = Color(0xFF15803D))
                        Text(
                            stringResource(R.string.provider_test_success, ProviderConnectionFormatter.formatSeconds(effectiveDuration)),
                            modifier = Modifier.weight(1f),
                            color = Color(0xFF15803D),
                        )
                    }
                    ProviderVerificationStatus.FAILURE -> {
                        Text("×", color = MaterialTheme.colorScheme.error)
                        val cancelled = effectiveError == ApiErrorKind.CANCELLED
                        val message = if (cancelled) {
                            stringResource(R.string.provider_test_cancelled)
                        } else {
                            stringResource(R.string.provider_test_failed, stringResource(providerErrorString(effectiveError)))
                        }
                        Text(message, modifier = Modifier.weight(1f), color = MaterialTheme.colorScheme.error)
                    }
                    ProviderVerificationStatus.UNVERIFIED -> {
                        Text(stringResource(R.string.provider_test_unverified), modifier = Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
        if (hadVerificationFailure && verification.status != ProviderVerificationStatus.FAILURE) {
            TextButton(onClick = {
                if (dirty) showRetrySavePrompt = true
                else {
                    hadVerificationFailure = false
                    onRetryVerification(definition.id)
                }
            }) { Text(stringResource(R.string.retry)) }
        }
        Text(stringResource(R.string.api_configuration), style = MaterialTheme.typography.titleLarge)
        if (definition.id == ProviderId.CUSTOM_OPENAI_COMPATIBLE) {
            Text(stringResource(R.string.api_url_https), style = MaterialTheme.typography.labelLarge)
            OutlinedTextField(apiUrl, { if (!saving) { apiUrl = it; saved = false; markConfigurationEdited() } }, modifier = Modifier.fillMaxWidth(), singleLine = true, enabled = !saving)
        } else {
            Text(stringResource(R.string.endpoint, definition.defaultBaseUrl), style = MaterialTheme.typography.bodyMedium)
        }
        if (definition.authMethod != com.example.hoverlet.ai.provider.AuthMethod.NONE) {
            Text(stringResource(R.string.api_key), style = MaterialTheme.typography.labelLarge)
            ProviderConfigField(
                value = apiKey,
                onValueChange = { value -> if (!saving) { apiKey = value; saved = false; markConfigurationEdited() } },
                password = true,
                enabled = !saving,
                onClear = { if (!saving) { apiKey = ""; saved = false; markConfigurationEdited() } },
            )
        }
        Text(stringResource(R.string.model_id), style = MaterialTheme.typography.labelLarge)
        ProviderConfigField(
            value = model,
            onValueChange = { value -> if (!saving) { model = value; saved = false; markConfigurationEdited() } },
            password = false,
            enabled = !saving,
            onClear = { if (!saving) { model = ""; saved = false; markConfigurationEdited() } },
        )
        if (saveFailed) Text(stringResource(R.string.settings_save_failed), color = MaterialTheme.colorScheme.error)
        Button(onClick = { saveDraft(onSuccess = {}) }, enabled = !saved && canSave, modifier = Modifier.fillMaxWidth()) { Text(context.getString(if (saved) R.string.saved else R.string.save)) }
        val testingThisProvider = verificationRunningAnywhere && verification.providerId != definition.id ||
            verification.providerId == definition.id && verification.status == ProviderVerificationStatus.RUNNING
        OutlinedButton(
            onClick = {
                if (dirty) showRetrySavePrompt = true
                else if (!testingThisProvider) onRetryVerification(definition.id)
            },
            enabled = !saving && !testingThisProvider,
            modifier = Modifier.fillMaxWidth(),
        ) { Text(stringResource(R.string.provider_test_connection)) }
    }
    if (showRetrySavePrompt) AlertDialog(
        onDismissRequest = { showRetrySavePrompt = false },
        title = { Text(stringResource(R.string.provider_test_connection)) },
        text = { Text(stringResource(R.string.provider_retry_save_first)) },
        confirmButton = {
            TextButton(
                onClick = {
                    showRetrySavePrompt = false
                    saveDraft(onSuccess = { onRetryVerification(definition.id) })
                },
                enabled = canSave,
            ) { Text(stringResource(R.string.save)) }
        },
        dismissButton = { TextButton(onClick = { showRetrySavePrompt = false }) { Text(stringResource(R.string.cancel)) } },
    )
    if (showExitConfirmation) AlertDialog(
        onDismissRequest = { showExitConfirmation = false },
        title = { Text(stringResource(R.string.save_changes_title)) },
        text = { Column { Text(stringResource(R.string.save_changes_message)); if (dialogSaveFailed.value) Text(stringResource(R.string.settings_save_failed), color = MaterialTheme.colorScheme.error) } },
        confirmButton = { TextButton(onClick = { saveDraft({ showExitConfirmation = false; onBack() }, fromDialog = true) }, enabled = canSave) { Text(stringResource(R.string.save_changes_save)) } },
        dismissButton = {
            Row {
                TextButton(onClick = { showExitConfirmation = false; onBack() }, enabled = !saving) { Text(stringResource(R.string.save_changes_discard)) }
                TextButton(onClick = { showExitConfirmation = false; dialogSaveFailed.value = false }, enabled = !saving) { Text(stringResource(R.string.save_changes_continue)) }
            }
        },
    )
}

@Composable
private fun OpenAiConnectionModeSelector(
    selectedMode: String,
    enabled: Boolean,
    onSelect: (String) -> Unit,
) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(
            selected = selectedMode == OpenAiConnectionModes.CHATGPT_SUBSCRIPTION,
            onClick = { onSelect(OpenAiConnectionModes.CHATGPT_SUBSCRIPTION) },
            enabled = enabled,
            label = { Text(stringResource(R.string.openai_mode_chatgpt)) },
            modifier = Modifier.weight(1f),
        )
        FilterChip(
            selected = selectedMode == OpenAiConnectionModes.API_KEY,
            onClick = { onSelect(OpenAiConnectionModes.API_KEY) },
            enabled = enabled,
            label = { Text(stringResource(R.string.openai_mode_api_key)) },
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun OpenAiSubscriptionSection(
    state: OpenAiOssUiState,
    onStart: () -> Unit,
    onCancel: () -> Unit,
    onSelectModel: (String) -> Unit,
    onTest: () -> Unit,
    onReconnect: () -> Unit,
    onDisconnect: () -> Unit,
    onRefreshModels: () -> Unit,
) {
    val context = LocalContext.current
    val flow = state.flow
    val running = state.isRunning
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        when (flow.status) {
            OpenAiOssStatus.AUTHORIZING -> {
                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                    Text(stringResource(R.string.openai_status_authorizing), modifier = Modifier.weight(1f))
                }
                Text(stringResource(R.string.openai_authorizing_hint), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedButton(onClick = onCancel, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.cancel)) }
            }
            OpenAiOssStatus.AUTHORIZATION_SUCCESS -> {
                Text(stringResource(R.string.openai_status_authorization_success), color = Color(0xFF15803D))
                Text(stringResource(R.string.openai_authorization_success_desc), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            OpenAiOssStatus.CONNECTING -> {
                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                    Text(stringResource(R.string.openai_status_connecting), modifier = Modifier.weight(1f))
                }
                Text(stringResource(R.string.openai_connecting_hint), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedButton(onClick = onCancel, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.cancel)) }
            }
            OpenAiOssStatus.CONNECTION_SUCCESS -> {
                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("✓", color = Color(0xFF15803D))
                    Text(stringResource(R.string.openai_status_connection_success), color = Color(0xFF15803D), modifier = Modifier.weight(1f))
                }
                Text(stringResource(R.string.openai_connection_success_desc), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                ConnectedAccountAndModels(
                    state = state,
                    running = false,
                    onSelectModel = onSelectModel,
                    onTest = onTest,
                    onReconnect = onReconnect,
                    onDisconnect = onDisconnect,
                    onRefreshModels = onRefreshModels,
                )
            }
            OpenAiOssStatus.CONNECTION_FAILED -> {
                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("×", color = MaterialTheme.colorScheme.error)
                    Text(stringResource(R.string.openai_status_connection_failed), color = MaterialTheme.colorScheme.error, modifier = Modifier.weight(1f))
                }
                val reason = flow.failure?.reasonStringRes()?.let { stringResource(it) }
                    ?: stringResource(R.string.provider_verify_error_unknown)
                Text(stringResource(R.string.provider_test_failed, reason), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                if (state.hasSavedAuthorization) {
                    Text(stringResource(R.string.openai_authorized_but_not_connected), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                ConnectedAccountAndModels(
                    state = state.copy(flow = flow),
                    running = false,
                    onSelectModel = onSelectModel,
                    onTest = onTest,
                    onReconnect = onReconnect,
                    onDisconnect = onDisconnect,
                    onRefreshModels = onRefreshModels,
                    showModels = state.hasSavedAuthorization,
                    allowTest = state.hasSavedAuthorization && flow.failure != com.example.hoverlet.ai.oauth.OpenAiOssPageFailure.AUTHENTICATION_FAILED &&
                        flow.failure != com.example.hoverlet.ai.oauth.OpenAiOssPageFailure.NOT_CONNECTED,
                )
            }
            OpenAiOssStatus.AUTHORIZATION_FAILED -> {
                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("×", color = MaterialTheme.colorScheme.error)
                    Text(stringResource(R.string.openai_status_authorization_failed), color = MaterialTheme.colorScheme.error, modifier = Modifier.weight(1f))
                }
                val reason = flow.failure?.reasonStringRes()?.let { stringResource(it) }
                    ?: stringResource(R.string.provider_verify_error_unknown)
                Text(reason, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                Button(onClick = onStart, enabled = !running, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.openai_try_again)) }
            }
            OpenAiOssStatus.IDLE -> {
                if (state.hasSavedAuthorization) {
                    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("✓", color = Color(0xFF15803D))
                        Text(stringResource(R.string.openai_account_connected), color = Color(0xFF15803D), modifier = Modifier.weight(1f))
                    }
                    Text(stringResource(R.string.openai_connected_unverified), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    ConnectedAccountAndModels(
                        state = state,
                        running = running,
                        onSelectModel = onSelectModel,
                        onTest = onTest,
                        onReconnect = onReconnect,
                        onDisconnect = onDisconnect,
                        onRefreshModels = onRefreshModels,
                    )
                } else {
                    Text(stringResource(R.string.openai_connect_title), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                    Text(stringResource(R.string.openai_connect_description), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(stringResource(R.string.openai_connect_eligibility), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Button(onClick = onStart, enabled = !running, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.openai_continue_with_chatgpt))
                    }
                }
            }
        }
    }
}

@Composable
private fun ConnectedAccountAndModels(
    state: OpenAiOssUiState,
    running: Boolean,
    onSelectModel: (String) -> Unit,
    onTest: () -> Unit,
    onReconnect: () -> Unit,
    onDisconnect: () -> Unit,
    onRefreshModels: () -> Unit,
    showModels: Boolean = true,
    allowTest: Boolean = true,
) {
    val context = LocalContext.current
    if (showModels && state.models.isNotEmpty()) {
        Text(stringResource(R.string.openai_available_models), style = MaterialTheme.typography.labelLarge)
        state.models.forEach { model ->
            val selected = model.slug == state.selectedModel
            Row(
                modifier = Modifier.fillMaxWidth().clickable(enabled = !running) { onSelectModel(model.slug) }.padding(vertical = 8.dp),
                verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(if (selected) "●" else "○", color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                Text(model.displayName, modifier = Modifier.weight(1f))
            }
        }
    } else if (showModels && state.selectedModel != null) {
        Text(stringResource(R.string.openai_selected_model, state.selectedModel), style = MaterialTheme.typography.bodyMedium)
    }
    if (allowTest) {
        OutlinedButton(onClick = onTest, enabled = !running, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.provider_test_connection))
        }
    }
    if (showModels && state.models.isEmpty()) {
        OutlinedButton(onClick = onRefreshModels, enabled = !running, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.openai_refresh_models))
        }
    }
    OutlinedButton(onClick = onReconnect, enabled = !running, modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(R.string.openai_reconnect))
    }
    OutlinedButton(
        onClick = { runCatching { context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("https://chatgpt.com/#settings"))) } },
        enabled = !running,
        modifier = Modifier.fillMaxWidth(),
    ) { Text(stringResource(R.string.openai_manage_usage)) }
    OutlinedButton(onClick = onDisconnect, enabled = !running, modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(R.string.openai_disconnect))
    }
}

private fun providerErrorString(kind: ApiErrorKind?): Int = when (kind) {
    ApiErrorKind.AUTHENTICATION -> R.string.provider_verify_error_auth
    ApiErrorKind.MODEL_UNAVAILABLE -> R.string.provider_verify_error_model
    ApiErrorKind.RATE_LIMIT -> R.string.provider_verify_error_rate
    ApiErrorKind.NETWORK -> R.string.provider_verify_error_network
    ApiErrorKind.TIMEOUT -> R.string.provider_verify_error_timeout
    ApiErrorKind.SERVICE_UNAVAILABLE -> R.string.provider_verify_error_server
    ApiErrorKind.CANCELLED -> R.string.provider_verify_error_cancelled
    ApiErrorKind.CONFIGURATION -> R.string.provider_verify_error_config
    ApiErrorKind.QUOTA -> R.string.provider_verify_error_quota
    ApiErrorKind.CONTENT_FILTER -> R.string.provider_verify_error_content
    ApiErrorKind.TRUNCATED -> R.string.provider_verify_error_truncated
    ApiErrorKind.PROVIDER_ERROR -> R.string.provider_verify_error_provider
    ApiErrorKind.INVALID_RESPONSE, null -> R.string.provider_verify_error_unknown
}

data class DraftSettings(val apiUrl: String, val model: String, val apiKey: String)
