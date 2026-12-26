package com.example.hoverlet.settings

import android.content.Context
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.hoverlet.ai.provider.ProviderId
import com.example.hoverlet.i18n.AppLanguage
import com.example.hoverlet.i18n.AppLanguageMigrationPolicy
import com.example.hoverlet.i18n.AppLocale
import com.example.hoverlet.i18n.LocaleController
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart

private val Context.settingsDataStore by preferencesDataStore(name = "hoverlet_settings")

/** Non-secret application preferences. API keys are deliberately excluded. */
data class AppSettings(
    val providerId: ProviderId = ProviderId.CUSTOM_OPENAI_COMPATIBLE,
    val apiUrl: String = "",
    val model: String = "",
    val refineStyle: String = "Auto",
    val replyStyle: String = "Auto",
    val replyLanguage: String = "Auto",
    val customLanguage: String = "",
    val customReply: String = "",
    val customRefine: String = "",
    val autoFill: Boolean = true,
    val contextLines: Int = 80,
    val contextCharacters: Int = 6000,
    val timeoutSeconds: Int = 60,
    val reasoningEffort: String = "",
    val theme: String = "System",
    val appLanguage: String = "System",
    val overlayX: Int? = null,
    val overlayY: Int? = null,
    // Master service switch: controls Hoverlet's working state and overlay visibility.
    val serviceEnabled: Boolean = true,
    // Appearance settings for the floating button.
    val buttonSizeDp: Int = 52,
    val buttonOpacity: Float = 1f,
    val providerConfigurations: Map<ProviderId, ProviderScopedSettings> = emptyMap(),
    /** Tutorials are only shown once on first use; the user can replay them from How to Use. */
    val tutorialReplySeen: Boolean = false,
    val tutorialRegionTranslateSeen: Boolean = false,
    /** Explicit OpenAI connection mode; blank means not chosen yet (migrated on first use). */
    val openAiConnectionMode: String = "",
    /** Model chosen from ChatGPT subscription model discovery; kept separate from API-key config. */
    val openAiSubscriptionModel: String = "",
) {
    fun hasSeenTutorial(kind: String): Boolean = when (kind) {
        "reply" -> tutorialReplySeen
        "region_translate" -> tutorialRegionTranslateSeen
        else -> true
    }
}

data class ProviderScopedSettings(val endpoint: String? = null, val model: String? = null)

object OpenAiConnectionModes {
    const val SUBSCRIPTION_AVAILABLE = false
    const val CHATGPT_SUBSCRIPTION = "chatgpt_subscription"
    const val API_KEY = "api_key"
}

/**
 * Resolves the OpenAI connection mode without discarding an existing API-key configuration:
 * an explicit saved choice always wins, otherwise existing API-key users keep API Key while new
 * users default to ChatGPT subscription.
 */
fun AppSettings.resolvedOpenAiConnectionMode(hasStoredApiKey: Boolean): String = when (openAiConnectionMode) {
    OpenAiConnectionModes.API_KEY, OpenAiConnectionModes.CHATGPT_SUBSCRIPTION -> openAiConnectionMode
    else -> if (hasStoredApiKey) OpenAiConnectionModes.API_KEY else OpenAiConnectionModes.CHATGPT_SUBSCRIPTION
}

/** Validated bounds for user-configurable appearance values. */
object AppearanceLimits {
    const val MIN_SIZE_DP = 36
    const val MAX_SIZE_DP = 72
    const val DEFAULT_SIZE_DP = 52
    const val MIN_OPACITY = 0.3f
    const val MAX_OPACITY = 1f
    const val DEFAULT_OPACITY = 1f
    const val DEFAULT_THEME = "System"

    fun clampSize(sizeDp: Int): Int = sizeDp.coerceIn(MIN_SIZE_DP, MAX_SIZE_DP)
    fun clampOpacity(opacity: Float): Float = opacity.coerceIn(MIN_OPACITY, MAX_OPACITY)
}

internal fun migrateAppearancePreferences(p: MutablePreferences) {
    p.remove(stringPreferencesKey("bubble_style"))
    p.remove(stringPreferencesKey("ball_color"))
}

private object Keys {
    val providerId = stringPreferencesKey("provider_id")
    val apiUrl = stringPreferencesKey("api_url")
    val model = stringPreferencesKey("model")
    val providerConfigMigrationComplete = booleanPreferencesKey("provider_config_migration_complete")
    val localeMigrationComplete = booleanPreferencesKey("locale_migration_complete")
    fun providerEndpoint(id: ProviderId) = stringPreferencesKey("provider_${id.serialized}_endpoint")
    fun providerModel(id: ProviderId) = stringPreferencesKey("provider_${id.serialized}_model")
    val refineStyle = stringPreferencesKey("refine_style")
    val replyStyle = stringPreferencesKey("reply_style")
    val replyLanguage = stringPreferencesKey("reply_language")
    val customLanguage = stringPreferencesKey("custom_language")
    val customReply = stringPreferencesKey("custom_reply")
    val customRefine = stringPreferencesKey("custom_refine")
    val autoFill = booleanPreferencesKey("auto_fill")
    val contextLines = intPreferencesKey("context_lines")
    val contextCharacters = intPreferencesKey("context_characters")
    val timeoutSeconds = intPreferencesKey("timeout_seconds")
    val reasoningEffort = stringPreferencesKey("reasoning_effort")
    val theme = stringPreferencesKey("theme")
    val appLanguage = stringPreferencesKey("app_language")
    val overlayX = intPreferencesKey("overlay_x")
    val overlayY = intPreferencesKey("overlay_y")
    val serviceEnabled = booleanPreferencesKey("service_enabled")
    val buttonSizeDp = intPreferencesKey("button_size_dp")
    val buttonOpacity = intPreferencesKey("button_opacity_bp")
    val tutorialReplySeen = booleanPreferencesKey("tutorial_reply_seen")
    val tutorialRegionTranslateSeen = booleanPreferencesKey("tutorial_region_translate_seen")
    val openAiConnectionMode = stringPreferencesKey("openai_connection_mode")
    val openAiSubscriptionModel = stringPreferencesKey("openai_subscription_model")
}

class SettingsRepository(private val context: Context) {
    val settings: Flow<AppSettings> = context.settingsDataStore.data
        .onStart { migrateLegacySettings() }
        .map { p -> p.toAppSettings() }

    suspend fun update(transform: (MutableSettings) -> Unit) {
        migrateLegacySettings()
        context.settingsDataStore.edit { p ->
            MutableSettings.from(p).apply(transform).writeTo(p)
        }
    }

    /** Writes the complete scoped configuration and selected provider in one DataStore edit. */
    suspend fun updateProviderConfiguration(providerId: ProviderId, endpoint: String?, model: String?) = update {
        it.providerConfigurations = it.providerConfigurations + (providerId to ProviderScopedSettings(endpoint, model))
        it.providerId = providerId
    }

    private suspend fun migrateLegacySettings() {
        var migratedLanguage: AppLanguage? = null
        context.settingsDataStore.edit { p ->
            migrateAppearancePreferences(p)
            p.remove(booleanPreferencesKey("first_run_complete"))
            p.remove(stringPreferencesKey("onboarding_stage"))

            if (p[Keys.localeMigrationComplete] != true) {
                val selected = AppLanguageMigrationPolicy.select(
                    platformLocale = LocaleController.readPlatformSelection(context),
                    cachedPreference = AppLocale.readStoredPreference(context),
                    storedSetting = p[Keys.appLanguage],
                )
                p[Keys.appLanguage] = selected.serialized
                p[Keys.localeMigrationComplete] = true
                migratedLanguage = selected
            }
            if (p[Keys.providerConfigMigrationComplete] == true) return@edit
            val selected = p[Keys.providerId]?.let(ProviderId::fromSerialized) ?: ProviderId.CUSTOM_OPENAI_COMPATIBLE
            val eligible = selected == ProviderId.CUSTOM_OPENAI_COMPATIBLE ||
                selected == ProviderId.OLLAMA || selected == ProviderId.LM_STUDIO
            if (eligible) {
                val legacyEndpoint = p[Keys.apiUrl].orEmpty()
                val legacyModel = p[Keys.model].orEmpty()
                if (selected == ProviderId.CUSTOM_OPENAI_COMPATIBLE && legacyEndpoint.isNotEmpty() && p[Keys.providerEndpoint(selected)] == null) {
                    p[Keys.providerEndpoint(selected)] = legacyEndpoint
                }
                if (legacyModel.isNotEmpty() && p[Keys.providerModel(selected)] == null) {
                    p[Keys.providerModel(selected)] = legacyModel
                }
            }
            p[Keys.providerConfigMigrationComplete] = true
        }
        migratedLanguage?.let { language ->
            AppLocale.persist(context, language)
            LocaleController.syncPlatform(context, language)
        }
    }

    suspend fun saveOverlayPosition(x: Int, y: Int) = update {
        it.overlayX = x
        it.overlayY = y
    }

    suspend fun resetAppearance() = update {
        it.theme = AppearanceLimits.DEFAULT_THEME
        it.buttonSizeDp = AppearanceLimits.DEFAULT_SIZE_DP
        it.buttonOpacity = AppearanceLimits.DEFAULT_OPACITY
    }

    suspend fun markTutorialSeen(kind: String) = update {
        when (kind) {
            "reply" -> it.tutorialReplySeen = true
            "region_translate" -> it.tutorialRegionTranslateSeen = true
        }
    }

    suspend fun setOpenAiConnectionMode(mode: String) = update {
        it.openAiConnectionMode = when (mode) {
            OpenAiConnectionModes.API_KEY -> OpenAiConnectionModes.API_KEY
            else -> OpenAiConnectionModes.CHATGPT_SUBSCRIPTION
        }
    }

    suspend fun setOpenAiSubscriptionModel(model: String) = update {
        val trimmed = model.trim()
        require(trimmed.length <= 128) { "Invalid subscription model" }
        it.openAiSubscriptionModel = trimmed
    }
}

private fun Preferences.toAppSettings() = AppSettings(
    providerId = this[Keys.providerId]?.let(ProviderId::fromSerialized) ?: ProviderId.CUSTOM_OPENAI_COMPATIBLE,
    apiUrl = this[Keys.apiUrl].orEmpty(),
    model = this[Keys.model].orEmpty(),
    providerConfigurations = ProviderId.entries.mapNotNull { id ->
        val endpoint = this[Keys.providerEndpoint(id)]
        val model = this[Keys.providerModel(id)]
        if (endpoint == null && model == null) null else id to ProviderScopedSettings(endpoint, model)
    }.toMap(),
    refineStyle = this[Keys.refineStyle] ?: "Auto",
    replyStyle = this[Keys.replyStyle] ?: "Auto",
    replyLanguage = this[Keys.replyLanguage] ?: "Auto",
    customLanguage = this[Keys.customLanguage].orEmpty(),
    customReply = this[Keys.customReply].orEmpty(),
    customRefine = this[Keys.customRefine].orEmpty(),
    autoFill = this[Keys.autoFill] ?: true,
    contextLines = this[Keys.contextLines] ?: 80,
    contextCharacters = this[Keys.contextCharacters] ?: 6000,
    timeoutSeconds = this[Keys.timeoutSeconds] ?: 60,
    reasoningEffort = this[Keys.reasoningEffort].orEmpty(),
    theme = this[Keys.theme] ?: "System",
    appLanguage = this[Keys.appLanguage] ?: "System",
    overlayX = this[Keys.overlayX],
    overlayY = this[Keys.overlayY],
    serviceEnabled = this[Keys.serviceEnabled] ?: true,
    buttonSizeDp = AppearanceLimits.clampSize(this[Keys.buttonSizeDp] ?: 52),
    buttonOpacity = AppearanceLimits.clampOpacity((this[Keys.buttonOpacity] ?: 10_000) / 10_000f),
    tutorialReplySeen = this[Keys.tutorialReplySeen] ?: false,
    tutorialRegionTranslateSeen = this[Keys.tutorialRegionTranslateSeen] ?: false,
    openAiConnectionMode = if (OpenAiConnectionModes.SUBSCRIPTION_AVAILABLE) {
        this[Keys.openAiConnectionMode].orEmpty()
    } else {
        OpenAiConnectionModes.API_KEY
    },
    openAiSubscriptionModel = this[Keys.openAiSubscriptionModel].orEmpty(),
)

class MutableSettings private constructor(
    var providerId: ProviderId,
    var apiUrl: String,
    var model: String,
    var providerConfigurations: Map<ProviderId, ProviderScopedSettings>,
    var refineStyle: String,
    var replyStyle: String,
    var replyLanguage: String,
    var customLanguage: String,
    var customReply: String,
    var customRefine: String,
    var autoFill: Boolean,
    var contextLines: Int,
    var contextCharacters: Int,
    var timeoutSeconds: Int,
    var reasoningEffort: String,
    var theme: String,
    var appLanguage: String,
    var overlayX: Int?,
    var overlayY: Int?,
    var serviceEnabled: Boolean,
    var buttonSizeDp: Int,
    var buttonOpacity: Float,
    var tutorialReplySeen: Boolean,
    var tutorialRegionTranslateSeen: Boolean,
    var openAiConnectionMode: String,
    var openAiSubscriptionModel: String,
) {
    fun writeTo(p: MutablePreferences) {
        p[Keys.providerId] = providerId.serialized
        p[Keys.apiUrl] = apiUrl
        p[Keys.model] = model
        providerConfigurations.forEach { (id, config) ->
            config.endpoint?.let { p[Keys.providerEndpoint(id)] = it } ?: p.remove(Keys.providerEndpoint(id))
            config.model?.let { p[Keys.providerModel(id)] = it } ?: p.remove(Keys.providerModel(id))
        }
        ProviderId.entries.filterNot(providerConfigurations::containsKey).forEach { id ->
            p.remove(Keys.providerEndpoint(id))
            p.remove(Keys.providerModel(id))
        }
        p[Keys.refineStyle] = refineStyle
        p[Keys.replyStyle] = replyStyle
        p[Keys.replyLanguage] = replyLanguage
        p[Keys.customLanguage] = customLanguage
        p[Keys.customReply] = customReply
        p[Keys.customRefine] = customRefine
        p[Keys.autoFill] = autoFill
        p[Keys.contextLines] = contextLines
        p[Keys.contextCharacters] = contextCharacters
        p[Keys.timeoutSeconds] = timeoutSeconds
        p[Keys.reasoningEffort] = reasoningEffort
        p[Keys.theme] = theme
        p[Keys.appLanguage] = appLanguage
        overlayX?.let { p[Keys.overlayX] = it }
        overlayY?.let { p[Keys.overlayY] = it }
        p[Keys.serviceEnabled] = serviceEnabled
        p[Keys.buttonSizeDp] = AppearanceLimits.clampSize(buttonSizeDp)
        p[Keys.buttonOpacity] = (AppearanceLimits.clampOpacity(buttonOpacity) * 10_000f).toInt()
        p[Keys.tutorialReplySeen] = tutorialReplySeen
        p[Keys.tutorialRegionTranslateSeen] = tutorialRegionTranslateSeen
        if (openAiConnectionMode.isBlank()) p.remove(Keys.openAiConnectionMode) else p[Keys.openAiConnectionMode] = openAiConnectionMode
        if (openAiSubscriptionModel.isBlank()) p.remove(Keys.openAiSubscriptionModel) else p[Keys.openAiSubscriptionModel] = openAiSubscriptionModel
        p.remove(stringPreferencesKey("ball_color"))
    }

    companion object {
        fun from(p: Preferences) = p.toAppSettings().let {
            MutableSettings(it.providerId, it.apiUrl, it.model, it.providerConfigurations, it.refineStyle, it.replyStyle, it.replyLanguage,
                it.customLanguage, it.customReply, it.customRefine, it.autoFill, it.contextLines,
                it.contextCharacters, it.timeoutSeconds, it.reasoningEffort, it.theme, it.appLanguage,
                it.overlayX, it.overlayY,
                it.serviceEnabled, it.buttonSizeDp, it.buttonOpacity,
                it.tutorialReplySeen, it.tutorialRegionTranslateSeen, it.openAiConnectionMode, it.openAiSubscriptionModel)
        }
    }
}
