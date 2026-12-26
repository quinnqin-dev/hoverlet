package com.example.hoverlet

import com.example.hoverlet.accessibility.CaptureRules
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CaptureRulesTest {
    @Test fun blocksSensitivePackagesAndAllowsNormalApps() {
        assertTrue(CaptureRules.isBlockedPackage("com.google.android.inputmethod.latin"))
        assertTrue(CaptureRules.isBlockedPackage("com.example.wallet"))
        assertTrue(CaptureRules.isBlockedPackage("com.example.chat", setOf("com.example.chat")))
        assertFalse(CaptureRules.isBlockedPackage("org.telegram.messenger"))
    }

    @Test fun selectsOnlyUnambiguousForegroundWindow() {
        // A stale lastPackageName cannot authorize a background candidate.
        assertEquals(null, CaptureRules.selectForegroundWindowIndex(listOf(false, false)))
        assertEquals(1, CaptureRules.selectForegroundWindowIndex(listOf(false, true)))
        assertEquals(null, CaptureRules.selectForegroundWindowIndex(listOf(true, true)))
    }

    @Test fun recognizesHintsAndKnownPlaceholders() {
        assertTrue(CaptureRules.isEditorPlaceholder("org.telegram.messenger", "Message", false))
        assertTrue(CaptureRules.isEditorPlaceholder("com.google.android.apps.bard", "Ask Gemini", false))
        assertTrue(CaptureRules.isEditorPlaceholder("com.example.chat", "draft", true))
        assertFalse(CaptureRules.isEditorPlaceholder("org.telegram.messenger", "draft", false))
    }

    @Test fun filtersControlsDisclaimersAndTimestamps() {
        assertTrue(CaptureRules.shouldIgnoreChatText("Send"))
        assertTrue(CaptureRules.shouldIgnoreChatText("12:45"))
        assertTrue(CaptureRules.shouldIgnoreChatText("Gemini can make mistakes"))
        assertFalse(CaptureRules.shouldIgnoreChatText("Can you help me revise this?"))
    }

    @Test fun keepsNewestLinesWithinBothLimits() {
        val result = CaptureRules.limitLines(listOf("one", "two", "three", "four"), maxLines = 3, maxCharacters = 10)
        assertEquals(listOf("three", "four"), result)
    }
    @Test fun paragraphTranslationRemovesOnlyTelegramTimestampSuffix() {
        val telegram = "org.telegram.messenger"
        val body = "Meet at 20:42."
        assertEquals(body, CaptureRules.paragraphText(telegram, "$body\nReceived at 20:42"))
        assertEquals(body, CaptureRules.paragraphText(telegram, "$body\r\nSent at 8:42 PM"))
        assertEquals("$body\nReceived at 20:42", CaptureRules.paragraphText("example.reader", "$body\nReceived at 20:42"))
        assertEquals("$body\nReceived at 20:42 yesterday", CaptureRules.paragraphText(telegram, "$body\nReceived at 20:42 yesterday"))
        assertEquals("Received at 20:42", CaptureRules.paragraphText(telegram, "Received at 20:42"))
    }
}
