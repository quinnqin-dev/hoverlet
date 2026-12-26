package com.example.hoverlet

import com.example.hoverlet.accessibility.ActionHistoryEventPolicy
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ActionHistoryEventPolicyTest {
    @Test fun recognizesSemanticallyLabeledSendButtonsWithoutReadingBodyText() {
        assertTrue(ActionHistoryEventPolicy.shouldInvalidateOnClick(
            "chat.app", "chat.app", "android.widget.ImageButton", "composer_send", "Send message", null,
        ))
        assertTrue(ActionHistoryEventPolicy.shouldInvalidateOnClick(
            "chat.app", "chat.app", "Button", "action", null, "发送",
        ))
    }

    @Test fun unlabeledSendButtonCannotBeReliablyRecognized() {
        assertFalse(ActionHistoryEventPolicy.shouldInvalidateOnClick(
            "chat.app", "chat.app", "android.widget.ImageButton", "composer_action", null, null,
        ))
    }

    @Test fun ignoresUnrelatedClicksAndHoverletEvents() {
        assertFalse(ActionHistoryEventPolicy.shouldInvalidateOnClick(
            "chat.app", "chat.app", "Button", "emoji", "Emoji", null,
        ))
        assertFalse(ActionHistoryEventPolicy.shouldInvalidateOnClick(
            "com.example.hoverlet", "chat.app", "Button", "send", "Send", null,
        ))
    }

    @Test fun consumesMatchingSynchronousAndDelayedSelfWriteEvents() {
        val state = ActionHistoryEventPolicy.TextEventState(historyPresent = true)
            .onExpectedWrite("target", "generated")
        val synchronous = state.beginWrite().onEvent("target", "generated")
        assertTrue(synchronous.matchedExpectedWrite)
        assertFalse(synchronous.invalidated)
        assertTrue(synchronous.state.historyPresent)

        val delayed = state.onEvent("target", "generated")
        assertTrue(delayed.matchedExpectedWrite)
        assertFalse(delayed.invalidated)
        assertTrue(delayed.state.historyPresent)
    }

    @Test fun mismatchedTargetOrTextInvalidatesAndMarksActiveWrite() {
        val state = ActionHistoryEventPolicy.TextEventState(historyPresent = true)
            .onExpectedWrite("target", "generated")
        val wrongTarget = state.onEvent("other", "generated")
        assertTrue(wrongTarget.invalidated)
        assertFalse(wrongTarget.state.historyPresent)
        val wrongText = state.beginWrite().onEvent("target", "manual edit")
        assertTrue(wrongText.state.invalidatedDuringWrite)
        assertFalse(wrongText.state.historyPresent)
    }

    @Test fun successiveWritesKeepAllDelayedExpectationsAndFailureCanClearThem() {
        var state = ActionHistoryEventPolicy.TextEventState(historyPresent = true)
            .onExpectedWrite("target", "first")
            .onExpectedWrite("target", "second")
        state = state.onEvent("target", "first").state
        val second = state.onEvent("target", "second")
        assertTrue(second.matchedExpectedWrite)
        assertTrue(second.state.historyPresent)
        assertTrue(second.state.clearExpectedWrites().expectedWrites.isEmpty())
    }

    @Test fun unknownKeyEventsInvalidateExceptDuringRegionSelection() {
        assertTrue(ActionHistoryEventPolicy.shouldInvalidateOnUnclassifiedKeyEvent(isRegionSelection = false))
        assertFalse(ActionHistoryEventPolicy.shouldInvalidateOnUnclassifiedKeyEvent(isRegionSelection = true))
    }
}
