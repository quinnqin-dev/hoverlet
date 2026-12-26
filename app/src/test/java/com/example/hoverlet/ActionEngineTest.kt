package com.example.hoverlet

import com.example.hoverlet.actions.ActionId
import com.example.hoverlet.actions.ActionInputSource
import com.example.hoverlet.actions.ActionOutputMode
import com.example.hoverlet.actions.ActionParameters
import com.example.hoverlet.actions.ActionPrompts
import com.example.hoverlet.actions.ActionRequestBuilder
import com.example.hoverlet.actions.ActionSerialization
import com.example.hoverlet.actions.ActionTemplates
import com.example.hoverlet.actions.CustomAction
import com.example.hoverlet.actions.CustomInstructionTemplate
import com.example.hoverlet.actions.PolishLevel
import com.example.hoverlet.actions.ReplyPreferences
import com.example.hoverlet.actions.ReplyStyleCatalog
import com.example.hoverlet.actions.safeOutputMode
import com.example.hoverlet.actions.TranslateMode
import com.example.hoverlet.actions.TranslateSelectionMode
import com.example.hoverlet.actions.orderedReplyStyles
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ActionEngineTest {
    @Test fun defaultOrderHasThreeBuiltinsInPriorityOrder() {
        assertEquals(
            listOf("polish", "generate_reply", "translate"),
            ActionSerialization.defaultOrder(),
        )
    }

    @Test fun normalizeOrderDropsLegacyCustomPromptAndKeepsCustom() {
        val order = ActionSerialization.normalizeOrder(
            listOf("translate", "custom_prompt", "custom_1"),
            listOf("custom_1"),
        )
        assertEquals("translate", order[0])
        assertFalse(order.contains("custom_prompt"))
        assertTrue(order.containsAll(listOf("polish", "generate_reply", "translate", "custom_1")))
        assertEquals(order.size, order.distinct().size)
    }

    @Test fun legacyGrammarMigrationIsIdempotentAndPreservesUnrelatedState() {
        val custom = CustomAction("custom_1", "Keep me", "grammar", "Keep my prompt")
        val originalOrder = listOf("fix_grammar", "custom_1", "polish")
        val originalEnabled = mapOf("fix_grammar" to false, "custom_1" to true, "polish" to false)
        val first = ActionSerialization.migrateLegacyGrammar(originalOrder, originalEnabled, listOf(custom))
        assertEquals(listOf("custom_1", "polish"), first.order)
        assertEquals(mapOf("custom_1" to true, "polish" to false), first.enabled)
        assertEquals(first, ActionSerialization.migrateLegacyGrammar(first.order, first.enabled, listOf(custom)))
        assertEquals("Keep my prompt", custom.prompt)
    }

    @Test fun legacyGrammarMigrationKeepsCollidingCustomActionAndState() {
        val custom = CustomAction("fix_grammar", "My custom grammar action", "grammar", "User prompt")
        val order = listOf("fix_grammar", "polish")
        val enabled = mapOf("fix_grammar" to false, "polish" to true)
        val migrated = ActionSerialization.migrateLegacyGrammar(order, enabled, listOf(custom))
        assertEquals(order, migrated.order)
        assertEquals(enabled, migrated.enabled)
        assertEquals(custom, ActionSerialization.decodeCustom(ActionSerialization.encodeCustom(listOf(custom))).single())
    }

    @Test fun customEditorRestoresOutputAfterReadingAndKeepsExplicitReadingOutput() {
        val replaceState = com.example.hoverlet.actions.CustomActionEditorOutputState(ActionOutputMode.REPLACE_INPUT)
            .selectSource(ActionInputSource.INPUT, ActionInputSource.READING)
        assertEquals(ActionOutputMode.SHOW_RESULT, replaceState.outputMode)
        assertTrue(replaceState.fallbackNoticeVisible)
        val restoredReplace = replaceState.selectSource(ActionInputSource.READING, ActionInputSource.INPUT)
        assertEquals(ActionOutputMode.REPLACE_INPUT, restoredReplace.outputMode)
        assertFalse(restoredReplace.fallbackNoticeVisible)

        val copyState = com.example.hoverlet.actions.CustomActionEditorOutputState(ActionOutputMode.REPLACE_INPUT)
            .selectSource(ActionInputSource.INPUT, ActionInputSource.READING)
            .selectOutput(ActionOutputMode.COPY_TO_CLIPBOARD, ActionInputSource.READING)
            .selectSource(ActionInputSource.READING, ActionInputSource.AUTO)
        assertEquals(ActionOutputMode.COPY_TO_CLIPBOARD, copyState.outputMode)

        val readOnlyState = com.example.hoverlet.actions.CustomActionEditorOutputState(ActionOutputMode.SHOW_RESULT)
            .selectSource(ActionInputSource.READING, ActionInputSource.INPUT)
        assertEquals(ActionOutputMode.SHOW_RESULT, readOnlyState.outputMode)
    }

    @Test fun customOutputModesRoundTripAndReadingNeverKeepsReplace() {
        val reading = CustomAction("c1", "Summarize", "reply", "Summarize the text", ActionInputSource.READING, false, ActionOutputMode.SHOW_RESULT)
        val migrated = ActionSerialization.decodeCustom(ActionSerialization.encodeCustom(listOf(reading))).single()
        assertEquals(reading, migrated)
        val unsafe = reading.copy(outputMode = ActionOutputMode.REPLACE_INPUT)
        assertEquals(ActionOutputMode.SHOW_RESULT, unsafe.safeOutputMode())
        assertEquals(ActionOutputMode.COPY_TO_CLIPBOARD, ActionOutputMode.fromSerialized("clipboard"))
    }

    @Test fun legacyCustomRecordsMapAnyToAutoAndPreserveSafeOutputSemantics() {
        val sixField = listOf("c1", "Summarize", "reply", "Summarize the text", "reading", "false").joinToString("\u001F")
        val legacyReading = ActionSerialization.decodeCustom(sixField).single()
        assertEquals("c1", legacyReading.id)
        assertEquals(ActionInputSource.READING, legacyReading.inputSource)
        assertFalse(legacyReading.enabled)
        assertEquals(ActionOutputMode.SHOW_RESULT, legacyReading.outputMode)

        val legacyAny = listOf("c2", "Correct", "polish", "Fix grammar", "any", "true", "result").joinToString("\u001F")
        val migrated = ActionSerialization.decodeCustom(legacyAny).single()
        assertEquals(ActionInputSource.AUTO, migrated.inputSource)
        assertEquals(ActionOutputMode.SHOW_RESULT, migrated.outputMode)
        assertEquals(ActionInputSource.AUTO, ActionInputSource.fromSerialized("any"))
    }

    @Test fun reorderMovesEntryAndClamps() {
        assertEquals(listOf("b", "a", "c"), ActionSerialization.reorder(listOf("a", "b", "c"), 0, 1))
        assertEquals(listOf("b", "c", "a"), ActionSerialization.reorder(listOf("a", "b", "c"), 0, 99))
        assertEquals(listOf("a", "b", "c"), ActionSerialization.reorder(listOf("a", "b", "c"), 1, 1))
    }

    @Test fun templateCopiesBuiltinWithoutChangingIt() {
        val params = ActionParameters(polishLevel = PolishLevel.STRONG)
        val custom = ActionTemplates.fromBuiltin(ActionId.POLISH, params, "custom_9", "My Polish", "✨")
        assertEquals("custom_9", custom.id)
        assertEquals(ActionPrompts.polish(PolishLevel.STRONG), custom.prompt)
        assertEquals(ActionOutputMode.REPLACE_INPUT, custom.outputMode)
        assertTrue(ActionTemplates.promptFor(ActionId.TRANSLATE, params).contains("translation assistant"))
        assertTrue(ActionTemplates.promptFor(ActionId.GENERATE_REPLY, params).isNotBlank())
    }

    @Test fun instructionTemplatesDefineSafeSourcesAndOutputs() {
        assertEquals(7, CustomInstructionTemplate.entries.size)
        CustomInstructionTemplate.entries.forEach { template ->
            val action = ActionTemplates.fromInstructionTemplate(template, "custom_${template.id}", "Name", "Prompt")
            assertEquals(template.inputSource, action.inputSource)
            assertEquals(template.outputMode, action.outputMode)
            assertEquals("Prompt", action.prompt)
            if (template.inputSource == ActionInputSource.READING) assertEquals(ActionOutputMode.SHOW_RESULT, action.outputMode)
        }
    }

    @Test fun enabledRoundTrip() {
        val map = mapOf("polish" to false, "translate" to true)
        assertEquals(map, ActionSerialization.decodeEnabled(ActionSerialization.encodeEnabled(map)))
    }

    @Test fun polishPromptsDifferByLevelAndCoverSubstantiveEditing() {
        val prompts = listOf(PolishLevel.LIGHT, PolishLevel.BALANCED, PolishLevel.STRONG).map { ActionPrompts.polish(it) }
        assertEquals(3, prompts.distinct().size)
        assertTrue(prompts.all { it.contains("Return only the edited text") })
        assertTrue(prompts.all { it.contains("Do not add information") })
        assertTrue(prompts[1].contains("sentence structure"))
        assertTrue(prompts[2].contains("Rewrite substantially rather than making only light edits"))
        assertTrue(prompts[2].contains("replace them with more precise and natural choices"))
        assertTrue(prompts[2].contains("reorder ideas or paragraphs"))
        assertTrue(prompts[2].contains("same intended meaning, facts, stance"))
        assertTrue(prompts.any { it.contains("chat stays natural and concise") })
    }

    @Test fun replyDefaultStyleIsPersistedAndLegacyParametersStillDefaultToAuto() {
        val encoded = listOf("Balanced", "SmartSwitch", "Chinese", "English", "English", "Auto", "", "friendly").joinToString("\u001F")
        assertEquals("friendly", ActionSerialization.decodeParameters(encoded).replyDefaultStyleId)
        val legacy = listOf("Balanced", "SmartSwitch", "Chinese", "English", "English", "Auto", "").joinToString("\u001F")
        assertEquals("auto", ActionSerialization.decodeParameters(legacy).replyDefaultStyleId)
    }

    @Test fun translateSelectionPreferenceAndRecentTargetsRoundTripAndOldRecordsDefaultSafely() {
        val params = ActionParameters(
            polishLevel = PolishLevel.STRONG,
            replyDefaultStyleId = "friendly",
            translateSelectionMode = TranslateSelectionMode.WORD,
            recentTranslateTargets = listOf("ja", "fr", "de"),
        )
        assertEquals(params, ActionSerialization.decodeParameters(ActionSerialization.encodeParameters(params)))
        val old = listOf("Balanced", "SmartSwitch", "SYSTEM", "en", "en", "Auto", "", "auto").joinToString("\u001F")
        val decoded = ActionSerialization.decodeParameters(old)
        assertEquals(TranslateSelectionMode.PARAGRAPH, decoded.translateSelectionMode)
        assertTrue(decoded.recentTranslateTargets.isEmpty())
    }

    @Test fun appDraftMergeKeepsConcurrentOverlayChangesAndOnlyAppliesEditedFields() {
        val original = ActionParameters(translateSelectionMode = TranslateSelectionMode.PARAGRAPH)
        val edited = original.copy(translateLangB = "fr")
        val latest = original.copy(translateSelectionMode = TranslateSelectionMode.WORD, polishLevel = PolishLevel.STRONG)
        val merged = ActionSerialization.mergeParameterEdits(latest, original, edited)
        assertEquals("fr", merged.translateLangB)
        assertEquals(TranslateSelectionMode.WORD, merged.translateSelectionMode)
        assertEquals(PolishLevel.STRONG, merged.polishLevel)
    }

    @Test fun legacyAskEachTimePreferenceMigratesToSavedSmartSwitch() {
        val legacy = listOf("Balanced", "AskEachTime", "SYSTEM", "en", "fr", "Auto", "").joinToString("\u001F")
        assertEquals(TranslateMode.SMART_SWITCH, ActionSerialization.decodeParameters(legacy).translateMode)
    }

    @Test fun wordTranslationPromptUsesContextOnlyForSelectedWord() {
        val params = ActionParameters(translateSelectionMode = TranslateSelectionMode.WORD)
        val prompt = ActionRequestBuilder.build(
            ActionId.TRANSLATE, null, params, "Selected word: bank\nContext: I sat by the bank.",
        ).systemPrompt
        assertTrue(prompt.contains("Translate only the selected word"))
        assertTrue(prompt.contains("Do not translate the context sentence"))
    }

    @Test fun replyCatalogHas15StylesInThreeCategories() {
        assertEquals(15, ReplyStyleCatalog.styles.size)
        assertEquals(15, ReplyStyleCatalog.styles.map { it.id }.distinct().size)
        assertTrue(ReplyStyleCatalog.styles.any { it.name == "Auto" })
        assertTrue(ReplyStyleCatalog.styles.any { it.name == "Savage" })
        assertTrue(ReplyStyleCatalog.styles.any { it.name == "Assertive" })
    }

    @Test fun orderedReplyStylesPutsFavoritesThenRecentThenRest() {
        val ordered = orderedReplyStyles(listOf("savage", "unknown"), listOf("witty", "savage", "witty"))
        assertEquals(listOf("savage", "witty", "auto"), ordered.take(3).map { it.id })
        assertEquals(15, ordered.size)
        assertEquals(15, ordered.map { it.id }.distinct().size)
    }

    @Test fun replyPreferencesRememberRecentStyles() {
        var prefs = ReplyPreferences()
        (1..7).forEach { prefs = prefs.withRecent("s$it") }
        assertEquals(listOf("s7", "s6", "s5", "s4", "s3"), prefs.recent)
        prefs = prefs.withRecent("s5")
        assertEquals("s5", prefs.recent.first())
        assertEquals(5, prefs.recent.distinct().size)
        assertTrue(prefs.toggledFavorite("auto").isFavorite("auto"))
        assertFalse(prefs.toggledFavorite("auto").toggledFavorite("auto").isFavorite("auto"))
    }

    @Test fun generateReplyPromptRequestsOneReplyWithStyle() {
        val style = ReplyStyleCatalog.byId("sarcastic")
        val prompt = ActionPrompts.generateReply(style, "Be brief", "Short")
        assertTrue(prompt.contains("ONE reply"))
        assertTrue(prompt.contains(style.instruction))
        assertTrue(prompt.contains("Be brief"))
        assertTrue(prompt.contains("one sentence"))
        assertFalse(prompt.contains("THREE"))
        assertFalse(prompt.contains("candidate"))
    }

    @Test fun repeatedReplyPromptAvoidsPreviousReply() {
        val prompt = ActionPrompts.generateReply(
            ReplyStyleCatalog.byId("natural"), "", "Auto",
            previousReply = "Sure thing!",
        )
        assertTrue(prompt.contains("Do not repeat"))
        assertTrue(prompt.contains("Sure thing!"))
    }

    @Test fun smartSwitchTranslatesChineseToEnglishWhenAIsChinese() {
        val target = ActionPrompts.smartDetectTarget("你好，今天怎么样？", "Chinese", "English")
        assertEquals("English", target)
        val reverse = ActionPrompts.smartDetectTarget("Hello, how are you?", "Chinese", "English")
        assertEquals("Chinese", reverse)
    }

    @Test fun askEachTimeAutoPreservesSourceLanguageAndExplicitTargetIsHonored() {
        val params = ActionParameters(
            translateMode = TranslateMode.ASK_EACH_TIME,
            translateFixedTarget = "Japanese",
        )
        val autoPrompt = ActionRequestBuilder.build(
            ActionId.TRANSLATE, null, params, "hello", translateTarget = null,
        ).systemPrompt
        assertTrue(autoPrompt.contains("preserving that same language"))
        assertTrue(autoPrompt.contains("Do not translate it into another language"))
        assertFalse(autoPrompt.contains("into Japanese"))
        assertFalse(autoPrompt.contains("into null"))

        val explicitPrompt = ActionRequestBuilder.build(
            ActionId.TRANSLATE, null, params, "hello", translateTarget = "French",
        ).systemPrompt
        assertTrue(explicitPrompt.contains("into French"))
        assertFalse(explicitPrompt.contains("preserving that same language"))
    }

    @Test fun translateBuilderUsesFixedTarget() {
        val p = ActionParameters(translateMode = TranslateMode.FIXED, translateFixedTarget = "Japanese")
        val built = ActionRequestBuilder.build(ActionId.TRANSLATE, null, p, "hi", translateTarget = null)
        assertTrue(built.systemPrompt.contains("Japanese"))
    }

    @Test fun replyBuilderUsesSelectedStyle() {
        val built = ActionRequestBuilder.build(
            ActionId.GENERATE_REPLY, null, ActionParameters(), "ctx",
            replyStyle = ReplyStyleCatalog.byId("witty"),
        )
        assertTrue(built.systemPrompt.contains("Witty"))
        assertFalse(built.systemPrompt.contains("Savage"))
    }

    @Test fun replyPromptIncludesOnlyConservativeStructuralEvidence() {
        val context = com.example.hoverlet.accessibility.ReplyContextResolver.resolve(
            com.example.hoverlet.accessibility.AccessibilityCapture.StructuredTree(
                listOf(
                    com.example.hoverlet.accessibility.AccessibilityCapture.NodeSnapshot(0, null, listOf(1, 2), 0, 0, "chat.app", "Root", "", null, null, null, android.graphics.Rect(0, 0, 100, 100), true, false, false, false, false, emptyList(), emptyList(), null, null, null, null),
                    com.example.hoverlet.accessibility.AccessibilityCapture.NodeSnapshot(1, 0, emptyList(), 0, 1, "chat.app", "TextView", "", "Hello there", null, null, android.graphics.Rect(0, 0, 50, 20), true, false, false, false, false, emptyList(), emptyList(), null, null, null, null),
                    com.example.hoverlet.accessibility.AccessibilityCapture.NodeSnapshot(2, 0, emptyList(), 1, 1, "chat.app", "TextView", "", "How are you?", null, null, android.graphics.Rect(0, 20, 50, 40), true, false, false, false, false, emptyList(), emptyList(), null, null, null, null),
                ),
                0,
                false,
            ),
        )
        val built = ActionRequestBuilder.build(ActionId.GENERATE_REPLY, null, ActionParameters(), context.text, replyContext = context)
        assertTrue(built.systemPrompt.contains("Speaker identity: unknown"))
        assertTrue(built.systemPrompt.contains("Quote relationship: unknown"))
        assertTrue(built.systemPrompt.contains("do not assume private chat, group chat, or comments"))
    }

    @Test fun customActionBuilderEmbedsInstruction() {
        val custom = CustomAction("c1", "Rhyme", "🎵", "Make it rhyme")
        val built = ActionRequestBuilder.build(null, custom, ActionParameters(), "x")
        assertTrue(built.systemPrompt.contains("Make it rhyme"))
    }
}
