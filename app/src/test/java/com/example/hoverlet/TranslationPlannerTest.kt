package com.example.hoverlet

import com.example.hoverlet.actions.ActionId
import com.example.hoverlet.actions.ActionParameters
import com.example.hoverlet.actions.ActionRequestBuilder
import com.example.hoverlet.actions.TranslateSelectionMode.PARAGRAPH
import com.example.hoverlet.actions.TranslateSelectionMode.WORD
import com.example.hoverlet.actions.ActionSerialization
import com.example.hoverlet.actions.TranslateMode
import com.example.hoverlet.actions.TranslationPlanner
import com.example.hoverlet.actions.TranslationTarget
import com.example.hoverlet.i18n.LanguageCatalog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class TranslationPlannerTest {
    private fun params(
        mode: TranslateMode = TranslateMode.SMART_SWITCH,
        a: String = "SYSTEM",
        b: String = "en",
        fixed: String = "en",
    ) = ActionParameters(
        translateMode = mode,
        translateLangA = a,
        translateLangB = b,
        translateFixedTarget = fixed,
    )

    @Test fun defaultsAreSystemAEnglishBAndModernCodes() {
        val p = ActionParameters()
        assertEquals(TranslateMode.SMART_SWITCH, p.translateMode)
        assertEquals(LanguageCatalog.SYSTEM, p.translateLangA)
        assertEquals("en", p.translateLangB)
        assertEquals("en", p.translateFixedTarget)
    }

    @Test fun legacyDisplayNamesMigrateToCanonicalCodesAndIgnoreBlankLegacyValues() {
        val legacy = listOf("Balanced", "SmartSwitch", "Chinese", "Japanese", "French", "Auto", "", "auto").joinToString("\u001F")
        val decoded = ActionSerialization.decodeParameters(legacy)
        assertEquals("zh-Hans", decoded.translateLangA)
        assertEquals("ja", decoded.translateLangB)
        assertEquals("fr", decoded.translateFixedTarget)

        val blankLegacy = listOf("Balanced", "SmartSwitch", "", "", "", "Auto", "", "auto").joinToString("\u001F")
        val fallback = ActionSerialization.decodeParameters(blankLegacy)
        assertEquals("SYSTEM", fallback.translateLangA)
        assertEquals("en", fallback.translateLangB)
    }

    @Test fun systemLanguageAIsResolvedDynamicallyFromLocale() {
        assertEquals("zh-Hans", LanguageCatalog.resolveLanguageA("SYSTEM", Locale.SIMPLIFIED_CHINESE))
        assertEquals("zh-Hant", LanguageCatalog.resolveLanguageA("SYSTEM", Locale.TRADITIONAL_CHINESE))
        assertEquals("ja", LanguageCatalog.resolveLanguageA("SYSTEM", Locale.JAPAN))
        assertEquals("fr", LanguageCatalog.resolveLanguageA("SYSTEM", Locale.FRANCE))
        assertEquals("en", LanguageCatalog.resolveLanguageA("SYSTEM", Locale.US))
        // An explicit choice does not follow the system locale.
        assertEquals("ja", LanguageCatalog.resolveLanguageA("ja", Locale.FRANCE))
    }

    @Test fun smartSwitchTranslatesAIntoBAndNonAIntoAForNonEnglishSystem() {
        val mode = TranslateMode.SMART_SWITCH

        // Chinese system, default B=en: Chinese source -> English; English source -> Simplified Chinese.
        val zhParams = params(a = "SYSTEM", b = "en")
        val zhToEn = TranslationPlanner.plan(mode, null, zhParams, "你好，今天怎么样？", Locale.SIMPLIFIED_CHINESE)
        assertEquals("zh-Hans", zhToEn.resolvedLanguageA)
        assertEquals("en", zhToEn.effectiveLanguageB)
        assertEquals(TranslationTarget.Language("en"), zhToEn.target)
        val enToZh = TranslationPlanner.plan(mode, null, zhParams, "Hello, how are you today?", Locale.SIMPLIFIED_CHINESE)
        assertEquals(TranslationTarget.Language("zh-Hans"), enToZh.target)

        // Japanese system: Japanese -> English; English -> Japanese.
        val jaParams = params(a = "SYSTEM", b = "en")
        assertEquals(TranslationTarget.Language("en"), TranslationPlanner.plan(mode, null, jaParams, "こんにちは、元気ですか", Locale.JAPAN).target)
        assertEquals(TranslationTarget.Language("ja"), TranslationPlanner.plan(mode, null, jaParams, "Hello, how are you today?", Locale.JAPAN).target)

        // French system: French -> English; English -> French.
        val frParams = params(a = "SYSTEM", b = "en")
        assertEquals(TranslationTarget.Language("en"), TranslationPlanner.plan(mode, null, frParams, "Bonjour, comment allez-vous aujourd'hui ?", Locale.FRANCE).target)
        assertEquals(TranslationTarget.Language("fr"), TranslationPlanner.plan(mode, null, frParams, "Hello, how are you today?", Locale.FRANCE).target)
    }

    @Test fun englishSystemUsesSavedFallbackTargetWithoutAskingOnEachTranslation() {
        val p = params(a = "SYSTEM", b = "en", fixed = "fr")
        val english = TranslationPlanner.plan(TranslateMode.SMART_SWITCH, null, p, "Hello, how are you today?", Locale.US)
        assertEquals("en", english.resolvedLanguageA)
        assertNull(english.effectiveLanguageB)
        assertEquals(TranslationTarget.Language("fr"), english.target)

        val chinese = TranslationPlanner.plan(TranslateMode.SMART_SWITCH, null, p, "你好，今天怎么样？", Locale.US)
        assertEquals(TranslationTarget.Language("fr"), chinese.target)
    }

    @Test fun smartSwitchKeepsExplicitDifferentBAndNeverTreatsEqualABAsSwitchTarget() {
        val p = params(a = "zh-Hans", b = "ja")
        assertEquals(TranslationTarget.Language("ja"), TranslationPlanner.plan(TranslateMode.SMART_SWITCH, null, p, "你好").target)
        val englishSource = TranslationPlanner.plan(TranslateMode.SMART_SWITCH, null, p, "Hello there")
        assertEquals(TranslationTarget.Language("zh-Hans"), englishSource.target)
        assertTrue(LanguageCatalog.areSameLanguage("zh-Hans", "zh-Hans"))
        assertFalse(LanguageCatalog.areSameLanguage("zh-Hans", "zh-Hant"))
        assertEquals("zh-Hans", LanguageCatalog.canonicalize(LanguageCatalog.canonicalize("Chinese")))

        // When B is omitted (blank) on a non-English system, the effective fallback is English.
        val implicitB = params(a = "ja", b = "")
        val plan = TranslationPlanner.plan(TranslateMode.SMART_SWITCH, null, implicitB, "こんにちは")
        assertEquals("en", plan.effectiveLanguageB)
        assertEquals(TranslationTarget.Language("en"), plan.target)
    }

    @Test fun smartSwitchConflictAllowsEnglishSystemDefaultButRejectsSameExplicitLanguages() {
        // English system default A=SYSTEM, B=en is valid: a saved fallback target is used when A and B coincide.
        assertFalse(LanguageCatalog.hasSmartSwitchConflict("SYSTEM", "en", Locale.US))
        // Non-English systems reject SYSTEM when B equals the resolved system language.
        assertTrue(LanguageCatalog.hasSmartSwitchConflict("SYSTEM", "zh-Hans", Locale.SIMPLIFIED_CHINESE))
        assertTrue(LanguageCatalog.hasSmartSwitchConflict("SYSTEM", "ja", Locale.JAPAN))
        assertFalse(LanguageCatalog.hasSmartSwitchConflict("SYSTEM", "en", Locale.SIMPLIFIED_CHINESE))
        // Explicit A=B is always rejected, regardless of system locale.
        assertTrue(LanguageCatalog.hasSmartSwitchConflict("zh-Hans", "Chinese", Locale.US))
        assertTrue(LanguageCatalog.hasSmartSwitchConflict("en", "en", Locale.SIMPLIFIED_CHINESE))
        assertFalse(LanguageCatalog.hasSmartSwitchConflict("zh-Hans", "ja", Locale.US))
        assertFalse(LanguageCatalog.hasSmartSwitchConflict("zh-Hans", "", Locale.US))
    }

    @Test fun fixedAndAskEachTimeModesRespectExplicitTargetAndKeepSource() {
        val fixed = params(mode = TranslateMode.FIXED, fixed = "Japanese")
        assertEquals(TranslationTarget.Language("ja"), TranslationPlanner.plan(TranslateMode.FIXED, null, fixed, "hello").target)

        val ask = params(mode = TranslateMode.ASK_EACH_TIME)
        assertEquals(TranslationTarget.KeepSourceLanguage, TranslationPlanner.plan(TranslateMode.ASK_EACH_TIME, null, ask, "hello").target)
        assertEquals(TranslationTarget.Language("fr"), TranslationPlanner.plan(TranslateMode.ASK_EACH_TIME, "French", ask, "hello").target)
    }

    @Test fun temporaryTargetOnlyAppliesToAskEachTimeRequestAndDoesNotChangeDefaults() {
        val defaults = params(mode = TranslateMode.SMART_SWITCH, a = "SYSTEM", b = "en")
        val requestMode = com.example.hoverlet.overlay.translateModeForTargetSelection(defaults.translateMode, targetChosen = true)
        assertEquals(TranslateMode.ASK_EACH_TIME, requestMode)
        val plan = TranslationPlanner.plan(requestMode, "French", defaults, "你好", Locale.SIMPLIFIED_CHINESE)
        assertEquals(TranslationTarget.Language("fr"), plan.target)
        // App default parameters remain untouched.
        assertEquals(TranslateMode.SMART_SWITCH, defaults.translateMode)
        assertEquals("en", defaults.translateLangB)
    }

    @Test fun wordAvailabilityUsesBothResolvedLanguages() {
        val english = "Hello, how are you today?"
        val simplified = "你好，今天怎么样？"
        val traditional = "你好，這本書怎麼樣？"
        val cases = listOf(
            Triple(english, "Chinese", true),
            Triple(simplified, "English", false),
            Triple(traditional, "French", false),
            Triple(simplified, "Chinese", true),
            Triple(traditional, "zh-TW", true),
            Triple(traditional, "zh-CN", false),
            Triple(english, "English", true),
        )
        for ((source, target, wordAvailable) in cases) {
            val plan = TranslationPlanner.plan(TranslateMode.FIXED, null, params(fixed = target), source, Locale.US)
            assertEquals(TranslationTarget.Language(LanguageCatalog.canonicalize(target)!!), plan.target)
            assertEquals("$source → $target", wordAvailable, plan.wordAvailable)
            assertEquals(PARAGRAPH, plan.selectionMode(PARAGRAPH))
            assertEquals(if (wordAvailable) WORD else PARAGRAPH, plan.selectionMode(WORD))
        }
    }

    @Test fun movingBetweenSmartSwitchSourcesRestoresTheSavedWordMode() {
        val settings = params(a = "SYSTEM", b = "en").copy(translateSelectionMode = WORD)
        val effectiveModes = listOf("Hello there", "你好，今天怎么样？", "Hello again").map { source ->
            TranslationPlanner.plan(settings.translateMode, null, settings, source, Locale.SIMPLIFIED_CHINESE)
                .selectionMode(settings.translateSelectionMode)
        }
        assertEquals(listOf(WORD, PARAGRAPH, WORD), effectiveModes)
        assertEquals(WORD, settings.translateSelectionMode)
    }

    @Test fun changingTheExplicitTargetRestoresWordForTheSameChineseSource() {
        val settings = params(mode = TranslateMode.ASK_EACH_TIME).copy(translateSelectionMode = WORD)
        val modes = listOf("en", "zh-CN", null).map { target ->
            TranslationPlanner.plan(settings.translateMode, target, settings, "你好", Locale.US)
                .selectionMode(settings.translateSelectionMode)
        }
        assertEquals(listOf(PARAGRAPH, WORD, WORD), modes)
    }

    @Test fun chineseWordFallbackBuildsAParagraphPromptForTheResolvedTarget() {
        val settings = params(a = "zh-Hans", b = "en").copy(translateSelectionMode = WORD)
        val plan = TranslationPlanner.plan(settings.translateMode, null, settings, "你好", Locale.US)
        val mode = plan.selectionMode(settings.translateSelectionMode)
        val paragraph = ActionRequestBuilder.build(
            actionId = ActionId.TRANSLATE,
            custom = null,
            parameters = settings.copy(translateSelectionMode = mode),
            source = "你好",
            translationPlan = plan,
        )
        assertTrue(paragraph.systemPrompt.contains("English (en)"))
        assertTrue(paragraph.systemPrompt.contains("Translate all selected text"))
        assertFalse(paragraph.systemPrompt.contains("Translate only the selected word"))
    }

    @Test fun restoreDefaultsProducesSmartSwitchSystemLanguageRules() {
        val p = ActionParameters(translateMode = TranslateMode.FIXED, translateLangA = "ja", translateLangB = "fr", translateFixedTarget = "de")
        val restored = ActionParameters()
        assertEquals(TranslateMode.SMART_SWITCH, restored.translateMode)
        assertEquals(LanguageCatalog.SYSTEM, restored.translateLangA)
        assertEquals("en", restored.translateLangB)
        assertTrue(p != restored)
    }
}
