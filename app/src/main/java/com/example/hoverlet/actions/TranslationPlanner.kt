package com.example.hoverlet.actions

import com.example.hoverlet.i18n.LanguageCatalog
import java.util.Locale

/** Lightweight script/character heuristic; no OCR or external model is involved. */
object LanguageDetector {
    private val han = Regex("[\\u4e00-\\u9fff\\u3400-\\u4dbf]")
    private val kana = Regex("[\\u3040-\\u30ff]")
    private val hangul = Regex("[\\uac00-\\ud7af\\u1100-\\u11ff]")
    private val cyrillic = Regex("[\\u0400-\\u04ff]")
    private val arabic = Regex("[\\u0600-\\u06ff]")
    private val thai = Regex("[\\u0e00-\\u0e7f]")
    private val devanagari = Regex("[\\u0900-\\u097f]")
    private val latin = Regex("[A-Za-z\\u00c0-\\u024f]")
    private val traditionalHan = "體臺灣萬與為這們來時會說國學點書開關間問嗎還沒樣讓對個發現經濟醫療車輛東風雲龍廣場".toSet()
    private val simplifiedHan = "体台湾万与为这们来时会说国学点书开关间问吗还没样让对个发现经济医疗车辆东风云龙广场".toSet()

    private val wordHints: Map<String, Set<String>> = mapOf(
        "fr" to setOf("le", "la", "les", "est", "bonjour", "merci", "vous", "je", "pas", "pour", "avec", "une", "des", "et"),
        "de" to setOf("der", "die", "das", "und", "ich", "nicht", "ist", "danke", "hallo", "mit", "ein", "eine", "sie", "zu"),
        "es" to setOf("el", "la", "que", "de", "hola", "gracias", "por", "para", "una", "los", "las", "con", "es"),
        "pt" to setOf("não", "nao", "obrigado", "obrigada", "você", "voce", "que", "para", "uma", "com", "os", "das"),
        "it" to setOf("ciao", "grazie", "che", "non", "sono", "per", "una", "con", "del", "della", "come"),
        "nl" to setOf("het", "een", "niet", "dank", "ik", "je", "van", "met", "hallo", "goedemorgen"),
        "tr" to setOf("merhaba", "teşekkür", "tesekkur", "nasıl", "nasil", "için", "icin", "bir", "ve"),
        "pl" to setOf("dzień", "dzien", "dziękuję", "dziekuje", "cześć", "czesc", "nie", "jest", "jak", "się", "sie"),
        "id" to setOf("selamat", "terima", "kasih", "yang", "dan", "tidak", "apa", "kabar", "saya"),
        "vi" to setOf("xin", "chào", "chao", "cảm", "cam", "ơn", "on", "không", "khong", "tôi", "toi", "bạn", "ban"),
        "en" to setOf("the", "and", "you", "is", "are", "hello", "thanks", "please", "how", "what", "this", "that", "with", "for"),
    )

    /** Returns the dominant canonical language code, or null when the text has no clear signal. */
    fun detect(text: String): String? {
        val letters = text.filter { it.isLetter() }
        if (letters.isEmpty()) return null
        val total = letters.length.toDouble()
        val kanaCount = kana.findAll(text).count()
        val hanCount = han.findAll(text).count()
        val hangulCount = hangul.findAll(text).count()
        val cyrillicCount = cyrillic.findAll(text).count()
        val arabicCount = arabic.findAll(text).count()
        val thaiCount = thai.findAll(text).count()
        val devanagariCount = devanagari.findAll(text).count()
        val latinCount = latin.findAll(text).count()
        val counts = listOf(
            "ja" to (kanaCount + hanCount * 0.5),
            "ko" to hangulCount.toDouble(),
            "cjk" to hanCount * 0.5,
            "ru" to cyrillicCount.toDouble(),
            "ar" to arabicCount.toDouble(),
            "th" to thaiCount.toDouble(),
            "hi" to devanagariCount.toDouble(),
            "latin" to latinCount.toDouble(),
        )
        val (dominant, count) = counts.maxByOrNull { it.second } ?: return null
        if (count / total < 0.35) return null
        return when (dominant) {
            "ja" -> if (kanaCount > 0) "ja" else chineseVariant(text, hanCount)
            "ko" -> "ko"
            "cjk" -> if (kanaCount > 0) "ja" else chineseVariant(text, hanCount)
            "ru" -> if (text.any { it in "іїєґІЇЄҐ" }) "uk" else "ru"
            "ar" -> "ar"
            "th" -> "th"
            "hi" -> "hi"
            "latin" -> detectLatin(text)
            else -> null
        }
    }

    private fun chineseVariant(text: String, hanCount: Int): String {
        val traditional = text.count { it in traditionalHan }
        val simplified = text.count { it in simplifiedHan }
        return if (traditional > simplified) "zh-Hant" else "zh-Hans"
    }

    private fun detectLatin(text: String): String {
        val lower = text.lowercase(Locale.ROOT)
        val words = Regex("[a-z\\u00c0-\\u024f]+").findAll(lower).map { it.value }.toList()
        if (words.isEmpty()) return "en"
        val scores = HashMap<String, Int>()
        wordHints.forEach { (code, hints) ->
            scores[code] = words.count { it in hints }
        }
        // Diacritic signals.
        if (lower.any { it in "äöüß" }) scores["de"] = (scores["de"] ?: 0) + 2
        if (lower.any { it in "éèêàçœëîï" }) scores["fr"] = (scores["fr"] ?: 0) + 2
        if (lower.any { it in "ñ¿¡" }) scores["es"] = (scores["es"] ?: 0) + 2
        if (lower.any { it in "ãõ" }) scores["pt"] = (scores["pt"] ?: 0) + 2
        if (lower.any { it in "ğış" }) scores["tr"] = (scores["tr"] ?: 0) + 2
        if (lower.any { it in "łśźżćń" }) scores["pl"] = (scores["pl"] ?: 0) + 2
        if (lower.any { it in "ơưđạảấầẩẫậắằẳẵặẹẻẽếềểễệỉịọỏốồổỗộớờởỡợụủứừửữựỳỵỷỹ" }) scores["vi"] = (scores["vi"] ?: 0) + 3
        val best = scores.filterValues { it > 0 }.maxByOrNull { it.value }
        return when {
            best != null && best.value >= 2 -> best.key
            best != null && best.key != "en" && best.value > (scores["en"] ?: 0) -> best.key
            else -> "en"
        }
    }
}

/** Result of deciding what language a translation should produce. */
sealed interface TranslationTarget {
    /** Translate into the canonical language code. */
    data class Language(val code: String) : TranslationTarget
    /** Ask each time with Auto: keep the source language. */
    data object KeepSourceLanguage : TranslationTarget
    /** English system with no separate language B and an already-English source: ask the user. */
    data class AskTarget(val resolvedLanguageA: String, val effectiveLanguageB: String?) : TranslationTarget
}

data class TranslationPlan(
    val mode: TranslateMode,
    val resolvedLanguageA: String,
    val effectiveLanguageB: String?,
    val detectedSourceLanguage: String?,
    val target: TranslationTarget,
) {
    val wordAvailable: Boolean
        get() = detectedSourceLanguage !in chineseLanguages ||
            target !is TranslationTarget.Language || LanguageCatalog.areSameLanguage(detectedSourceLanguage, target.code)

    fun selectionMode(preferred: TranslateSelectionMode): TranslateSelectionMode =
        if (wordAvailable) preferred else TranslateSelectionMode.PARAGRAPH

    private companion object {
        val chineseLanguages = setOf("zh-Hans", "zh-Hant")
    }
}

object TranslationPlanner {
    fun plan(
        mode: TranslateMode,
        explicitTarget: String?,
        parameters: ActionParameters,
        sourceText: String,
        systemLocale: Locale = Locale.getDefault(),
    ): TranslationPlan = planForSourceLanguage(mode, explicitTarget, parameters, LanguageDetector.detect(sourceText), systemLocale)

    fun planForSourceLanguage(
        mode: TranslateMode,
        explicitTarget: String?,
        parameters: ActionParameters,
        sourceLanguage: String?,
        systemLocale: Locale = Locale.getDefault(),
    ): TranslationPlan {
        val resolvedA = LanguageCatalog.resolveLanguageA(parameters.translateLangA, systemLocale)
        val effectiveB = LanguageCatalog.effectiveLanguageB(parameters.translateLangB, resolvedA)
        val target: TranslationTarget = when (mode) {
            TranslateMode.FIXED -> {
                val fixed = LanguageCatalog.canonicalize(parameters.translateFixedTarget) ?: "en"
                TranslationTarget.Language(fixed)
            }
            TranslateMode.ASK_EACH_TIME -> {
                val explicit = LanguageCatalog.canonicalize(explicitTarget)
                if (explicit != null) TranslationTarget.Language(explicit) else TranslationTarget.KeepSourceLanguage
            }
            TranslateMode.SMART_SWITCH -> {
                when {
                    effectiveB == null -> TranslationTarget.Language(
                        LanguageCatalog.canonicalize(parameters.translateFixedTarget) ?: "en",
                    )
                    sourceLanguage != null && sourceLanguage == resolvedA -> TranslationTarget.Language(effectiveB)
                    else -> TranslationTarget.Language(resolvedA)
                }
            }
        }
        return TranslationPlan(mode, resolvedA, effectiveB, sourceLanguage, target)
    }
}
