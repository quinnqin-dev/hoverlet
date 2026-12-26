package com.example.hoverlet.i18n

import java.util.Locale

/**
 * Pure language catalog for translation settings. Language identity always uses canonical
 * BCP-47-like codes rather than display names; [SYSTEM] is a sentinel for "follow system language".
 */
data class TranslationLanguage(
    /** Stable application language ID. Display strings are never used as persisted identity. */
    val code: String,
    val englishName: String,
    val nativeName: String,
    val resourceKey: String,
    /** Canonical BCP 47 tag used by locale APIs. */
    val bcp47Tag: String = code,
    val supportsInterface: Boolean = false,
    val supportsTranslation: Boolean = true,
    val isRtl: Boolean = code in setOf("ar", "he", "fa", "ur"),
) {
    val id: String get() = code
}

data class LanguagePickerGroups(
    val recent: List<TranslationLanguage>,
    val remaining: List<TranslationLanguage>,
)

object LanguageCatalog {
    const val SYSTEM = "SYSTEM"

    val languages: List<TranslationLanguage> = listOf(
        TranslationLanguage("en", "English", "English", "lg_en", supportsInterface = true),
        TranslationLanguage("zh-Hans", "Simplified Chinese", "简体中文", "lg_zh_hans", bcp47Tag = "zh-CN", supportsInterface = true),
        TranslationLanguage("zh-Hant", "Traditional Chinese", "繁體中文", "lg_zh_hant", bcp47Tag = "zh-TW", supportsInterface = true),
        TranslationLanguage("ja", "Japanese", "日本語", "lg_ja"),
        TranslationLanguage("ko", "Korean", "한국어", "lg_ko"),
        TranslationLanguage("fr", "French", "Français", "lg_fr"),
        TranslationLanguage("de", "German", "Deutsch", "lg_de"),
        TranslationLanguage("es", "Spanish", "Español", "lg_es"),
        TranslationLanguage("ru", "Russian", "Русский", "lg_ru"),
        TranslationLanguage("pt", "Portuguese", "Português", "lg_pt"),
        TranslationLanguage("it", "Italian", "Italiano", "lg_it"),
        TranslationLanguage("ar", "Arabic", "العربية", "lg_ar"),
        TranslationLanguage("hi", "Hindi", "हिन्दी", "lg_hi"),
        TranslationLanguage("th", "Thai", "ไทย", "lg_th"),
        TranslationLanguage("vi", "Vietnamese", "Tiếng Việt", "lg_vi"),
        TranslationLanguage("id", "Indonesian", "Bahasa Indonesia", "lg_id"),
        TranslationLanguage("tr", "Turkish", "Türkçe", "lg_tr"),
        TranslationLanguage("nl", "Dutch", "Nederlands", "lg_nl"),
        TranslationLanguage("pl", "Polish", "Polski", "lg_pl"),
        TranslationLanguage("uk", "Ukrainian", "Українська", "lg_uk"),
        TranslationLanguage("bn", "Bengali", "বাংলা", "lg_bn"),
        TranslationLanguage("fil", "Filipino", "Filipino", "lg_fil"),
        TranslationLanguage("ms", "Malay", "Bahasa Melayu", "lg_ms"),
        TranslationLanguage("he", "Hebrew", "עברית", "lg_he"),
        TranslationLanguage("fa", "Persian", "فارسی", "lg_fa"),
        TranslationLanguage("ur", "Urdu", "اردو", "lg_ur"),
        TranslationLanguage("sv", "Swedish", "Svenska", "lg_sv"),
        TranslationLanguage("el", "Greek", "Ελληνικά", "lg_el"),
        TranslationLanguage("ro", "Romanian", "Română", "lg_ro"),
        TranslationLanguage("cs", "Czech", "Čeština", "lg_cs"),
    )

    private val byCode: Map<String, TranslationLanguage> = languages.associateBy { it.code.lowercase() }

    private val aliases: Map<String, String> = buildMap {
        fun add(code: String, vararg names: String) { names.forEach { put(it.trim().lowercase(), code) } }
        add("en", "en", "english", "英语", "英文", "英語")
        add("zh-Hans", "zh", "zh-hans", "zh-cn", "zh-sg", "zh_hans", "chinese", "simplified chinese", "中文", "简体中文", "简体", "chinese (simplified)", "chinesesimplified")
        add("zh-Hant", "zh-hant", "zh-tw", "zh-hk", "zh-mo", "zh_hant", "traditional chinese", "繁體中文", "繁体中文", "繁體", "繁体", "chinese (traditional)", "chinesetraditional")
        add("ja", "ja", "japanese", "日本語", "日语", "日語")
        add("ko", "ko", "korean", "한국어", "韩语", "韓語")
        add("fr", "fr", "french", "français", "francais", "法语", "法語")
        add("de", "de", "german", "deutsch", "德语", "德語")
        add("es", "es", "spanish", "español", "espanol", "西班牙语", "西班牙語")
        add("ru", "ru", "russian", "русский", "俄语", "俄語")
        add("pt", "pt", "portuguese", "português", "portugues", "葡萄牙语", "葡萄牙語")
        add("it", "it", "italian", "italiano", "意大利语", "義大利語")
        add("ar", "ar", "arabic", "العربية", "阿拉伯语", "阿拉伯語")
        add("hi", "hi", "hindi", "हिन्दी", "印地语", "印地語")
        add("th", "th", "thai", "ไทย", "泰语", "泰語")
        add("vi", "vi", "vietnamese", "tiếng việt", "vietnamese", "越南语", "越南語")
        add("id", "id", "indonesian", "bahasa indonesia", "印尼语", "印尼語")
        add("tr", "tr", "turkish", "türkçe", "turkce", "土耳其语", "土耳其語")
        add("nl", "nl", "dutch", "nederlands", "荷兰语", "荷蘭語")
        add("pl", "pl", "polish", "polski", "波兰语", "波蘭語")
        add("uk", "uk", "ukrainian", "українська", "乌克兰语", "烏克蘭語")
        add("bn", "bn", "bengali", "বাংলা", "孟加拉语", "孟加拉語")
        add("fil", "fil", "tl", "filipino", "tagalog", "filipino", "菲律宾语", "菲律賓語")
        add("ms", "ms", "malay", "bahasa melayu", "马来语", "馬來語")
        add("he", "he", "iw", "hebrew", "עברית", "希伯来语", "希伯來語")
        add("fa", "fa", "persian", "farsi", "فارسی", "波斯语", "波斯語")
        add("ur", "ur", "urdu", "اردو", "乌尔都语", "烏爾都語")
        add("sv", "sv", "swedish", "svenska", "瑞典语", "瑞典語")
        add("el", "el", "greek", "ελληνικά", "希腊语", "希臘語")
        add("ro", "ro", "romanian", "română", "romana", "罗马尼亚语", "羅馬尼亞語")
        add("cs", "cs", "czech", "čeština", "cestina", "捷克语", "捷克語")
        put("system", SYSTEM)
        put("system default", SYSTEM)
        put("跟随系统", SYSTEM)
        put("跟隨系統", SYSTEM)
    }

    fun byCodeOrNull(code: String?): TranslationLanguage? =
        code?.let { byCode[it.trim().lowercase()] }

    fun canonicalize(raw: String?): String? {
        val value = raw?.trim().orEmpty()
        if (value.isEmpty()) return null
        aliases[value.lowercase()]?.let { return it }
        val locale = runCatching { Locale.forLanguageTag(value) }.getOrNull() ?: return null
        if (locale.language.isBlank()) return null
        val tag = locale.toLanguageTag()
        aliases[tag.lowercase()]?.let { return it }
        val script = locale.script.lowercase()
        if (locale.language == "zh") {
            return when {
                script == "hant" -> "zh-Hant"
                script == "hans" -> "zh-Hans"
                locale.country.uppercase() in setOf("TW", "HK", "MO") -> "zh-Hant"
                else -> "zh-Hans"
            }
        }
        return aliases[locale.language.lowercase()]
    }

    fun canonicalOrSame(raw: String?): String {
        val value = raw?.trim().orEmpty()
        return canonicalize(value) ?: value
    }

    /**
     * Canonicalizes a language, but preserves unrecognized non-empty values verbatim instead of
     * returning null. Used for legacy free-text custom languages so a stored value is not silently
     * reinterpreted as "system" or "en"; only a blank value yields null (no custom language).
     */
    fun canonicalOrCustom(raw: String?): String? {
        val value = raw?.trim().orEmpty()
        if (value.isEmpty()) return null
        return canonicalize(value) ?: value
    }

    /** Maps a Java/Android locale to a supported canonical language code. */
    fun fromLocale(locale: Locale): String {
        val language = locale.language.lowercase()
        if (language == "zh") {
            return when {
                locale.script.equals("Hant", ignoreCase = true) -> "zh-Hant"
                locale.script.equals("Hans", ignoreCase = true) -> "zh-Hans"
                locale.country.uppercase() in setOf("TW", "HK", "MO") -> "zh-Hant"
                else -> "zh-Hans"
            }
        }
        return byCode[language]?.code
            ?: aliases[language]
            ?: "en"
    }

    /** Resolves language A; SYSTEM dynamically follows the current system locale on every call. */
    fun resolveLanguageA(configured: String?, systemLocale: Locale = Locale.getDefault()): String {
        val canonical = canonicalOrCustom(configured)
        if (canonical == null) return SYSTEM
        return if (canonical == SYSTEM) fromLocale(systemLocale) else canonical
    }

    /** B defaults to English except when language A already resolves to English. */
    fun effectiveLanguageB(configuredB: String?, resolvedA: String): String? {
        val b = canonicalOrCustom(configuredB)
        if (b == null) return if (resolvedA == "en") null else "en"
        if (resolvedA == "en") return null
        if (b == resolvedA) return "en"
        return b
    }

    fun areSameLanguage(first: String?, second: String?): Boolean {
        val a = canonicalOrCustom(first) ?: return false
        val b = canonicalOrCustom(second) ?: return false
        if (a == SYSTEM || b == SYSTEM) return false
        return a == b
    }

    /**
     * Smart Switch conflict check used by the translation parameters UI. An explicit language A
     * may never equal B. When A follows the system language, the English-system default
     * (A=SYSTEM, B=en) is allowed because English source text asks for a target at runtime;
     * other systems still reject a B that equals the resolved system language.
     */
    fun hasSmartSwitchConflict(
        configuredA: String?,
        configuredB: String?,
        systemLocale: Locale = Locale.getDefault(),
    ): Boolean {
        val b = canonicalOrCustom(configuredB) ?: return false
        val a = canonicalOrCustom(configuredA) ?: SYSTEM
        if (a != SYSTEM) return a == b
        val resolved = fromLocale(systemLocale)
        if (resolved == "en" && b == "en") return false
        return resolved == b
    }

    fun displayEnglishName(code: String): String =
        byCodeOrNull(code)?.englishName ?: canonicalOrSame(code).ifBlank { "English" }

    fun isLatinLanguage(code: String): Boolean = code in setOf("en", "fr", "de", "es", "pt", "it", "nl", "pl", "tr", "id", "vi")

    fun isCjkLanguage(code: String): Boolean = code in setOf("zh-Hans", "zh-Hant", "ja", "ko")

    /** Returns the helper name in the active interface locale, always with a visible fallback. */
    fun localizedName(context: android.content.Context, code: String): String {
        val language = byCodeOrNull(code) ?: return displayEnglishName(code)
        val res = context.resources.getIdentifier(language.resourceKey, "string", context.packageName)
        return if (res != 0) context.getString(res).ifBlank { language.englishName } else language.englishName
    }

    /** Display data shared by Compose and native overlay language rows. */
    fun rowDisplay(context: android.content.Context, language: TranslationLanguage): LanguageRowDisplay =
        LanguageRowDisplay(language.nativeName, localizedName(context, language.id), language.isRtl)

    fun languagesForPicker() = languages.filter { it.supportsTranslation }

    fun interfaceLanguages() = languages.filter { it.supportsInterface }

    fun byStableId(id: String?): TranslationLanguage? =
        id?.let { raw -> languages.firstOrNull { it.id.equals(raw.trim(), ignoreCase = true) } }

    /** Searches native/original name, current UI name, English name, stable ID and BCP 47 tag. */
    fun matchesQuery(language: TranslationLanguage, query: String, localizedName: String): Boolean {
        val needle = query.trim().lowercase(Locale.ROOT)
        if (needle.isEmpty()) return true
        return listOf(language.nativeName, localizedName, language.englishName, language.id, language.bcp47Tag)
            .any { it.lowercase(Locale.ROOT).contains(needle) }
    }

    /** Returns recents and the remaining languages sorted for the current interface locale. */
    fun pickerGroups(
        localizedNames: Map<String, String>,
        locale: Locale,
        recentIds: List<String> = emptyList(),
        query: String = "",
        interfaceOnly: Boolean = false,
    ): LanguagePickerGroups {
        val candidates = (if (interfaceOnly) interfaceLanguages() else languagesForPicker())
            .filter { matchesQuery(it, query, localizedNames[it.id] ?: it.nativeName) }
        val byId = candidates.associateBy { it.id }
        val recent = recentIds.mapNotNull { raw -> canonicalize(raw)?.let(byId::get) }
            .distinctBy { it.id }
            .take(3)
        val recentIdsSet = recent.mapTo(hashSetOf()) { it.id }
        val collator = java.text.Collator.getInstance(locale)
        val remaining = candidates.asSequence()
            .filterNot { it.id in recentIdsSet }
            .sortedWith { first, second ->
                val firstName = localizedNames[first.id] ?: first.nativeName
                val secondName = localizedNames[second.id] ?: second.nativeName
                collator.compare(firstName, secondName).takeIf { it != 0 } ?: first.id.compareTo(second.id)
            }
            .toList()
        return LanguagePickerGroups(recent, remaining)
    }
}
