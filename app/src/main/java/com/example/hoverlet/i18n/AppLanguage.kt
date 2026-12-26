package com.example.hoverlet.i18n

import android.content.Context
import android.os.Build
import android.os.LocaleList
import android.content.res.Configuration
import java.util.Locale

/** User-facing application language selection and its persisted representation. */
enum class AppLanguage(
    val serialized: String,
    val registryId: String?,
) {
    SYSTEM("system", null),
    ENGLISH("en", "en"),
    SIMPLIFIED_CHINESE("zh-CN", "zh-Hans"),
    TRADITIONAL_CHINESE("zh-TW", "zh-Hant");

    /** BCP 47 tags come from the shared registry rather than a second language mapping. */
    val localeTag: String? get() = registryId?.let(LanguageCatalog::byStableId)?.bcp47Tag

    companion object {
        fun fromSerialized(value: String?): AppLanguage {
            val raw = value?.trim().orEmpty()
            if (raw.equals("system", ignoreCase = true) || raw.equals("SYSTEM", ignoreCase = true)) return SYSTEM
            val canonical = LanguageCatalog.canonicalize(raw) ?: return SYSTEM
            return fromRegistryId(canonical) ?: SYSTEM
        }

        fun fromRegistryId(id: String?): AppLanguage? = entries.firstOrNull {
            it.registryId == id && id != null && LanguageCatalog.byStableId(id)?.supportsInterface == true
        }
    }
}

object AppLocale {
    private const val PREFERENCES_NAME = "hoverlet_locale"
    private const val LANGUAGE_KEY = "language"

    fun wrapContext(base: Context): Context {
        val language = LocaleController.readSelection(base)
        val tag = language.localeTag ?: return base
        val locale = Locale.forLanguageTag(tag)
        val configuration = Configuration(base.resources.configuration)
        configuration.setLocale(locale)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            configuration.setLocales(LocaleList(locale))
        }
        return base.createConfigurationContext(configuration)
    }

    internal fun readPreference(base: Context): AppLanguage = readStoredPreference(base) ?: AppLanguage.SYSTEM

    /** Synchronous bootstrap cache for attachBaseContext; Settings DataStore remains authoritative. */
    internal fun readStoredPreference(base: Context): AppLanguage? {
        val preferences = base.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)
        if (!preferences.contains(LANGUAGE_KEY)) return null
        return AppLanguage.fromSerialized(preferences.getString(LANGUAGE_KEY, null))
    }

    internal fun persist(base: Context, language: AppLanguage) {
        base.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(LANGUAGE_KEY, language.serialized)
            .commit()
    }
}

/** Migration priority for the pre-existing locale copies; after migration Settings DataStore wins. */
object AppLanguageMigrationPolicy {
    fun select(platformLocale: String?, cachedPreference: AppLanguage?, storedSetting: String?): AppLanguage {
        parseSupported(platformLocale)?.takeIf { it != AppLanguage.SYSTEM }?.let { return it }
        parseSupported(storedSetting)?.let { return it }
        return cachedPreference ?: AppLanguage.SYSTEM
    }

    private fun parseSupported(value: String?): AppLanguage? {
        val raw = value?.trim().orEmpty()
        if (raw.isEmpty()) return null
        if (raw.equals("system", ignoreCase = true)) return AppLanguage.SYSTEM
        val canonical = LanguageCatalog.canonicalize(raw) ?: return null
        return AppLanguage.entries.firstOrNull {
            it.registryId == canonical && LanguageCatalog.byStableId(canonical)?.supportsInterface == true
        }
    }
}

class LocaleController(private val context: Context) {
    /** Writes the DataStore authority first at the caller, then refreshes synchronous/platform mirrors. */
    fun apply(language: AppLanguage) {
        AppLocale.persist(context, language)
        syncPlatform(context, language)
    }

    companion object {
        internal fun readSelection(base: Context): AppLanguage = AppLanguageMigrationPolicy.select(
            platformLocale = readPlatformSelection(base),
            cachedPreference = AppLocale.readStoredPreference(base),
            storedSetting = null,
        )

        internal fun readPlatformSelection(base: Context): String? {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return null
            return runCatching {
                base.getSystemService(android.app.LocaleManager::class.java)
                    ?.applicationLocales
                    ?.takeIf { !it.isEmpty }
                    ?.get(0)
                    ?.toLanguageTag()
            }.getOrNull()?.takeIf(String::isNotBlank)
        }

        internal fun syncPlatform(base: Context, language: AppLanguage) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                runCatching {
                    val localeManager = base.getSystemService(android.app.LocaleManager::class.java)
                    localeManager?.applicationLocales = if (language == AppLanguage.SYSTEM) {
                        LocaleList.getEmptyLocaleList()
                    } else {
                        LocaleList.forLanguageTags(language.localeTag.orEmpty())
                    }
                }
            }
        }
    }
}
