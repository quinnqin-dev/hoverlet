package com.example.hoverlet

import com.example.hoverlet.accessibility.CaptureRules
import com.example.hoverlet.accessibility.Scene
import com.example.hoverlet.accessibility.availableActions
import com.example.hoverlet.accessibility.detectScene
import com.example.hoverlet.accessibility.extractSelection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TextSceneTest {
    @Test
    fun detectsInputOnlyWhenUsableInputExists() {
        assertEquals(Scene.INPUT, detectScene(hasUsableInput = true, hasSelectedText = false))
        assertEquals(Scene.INPUT, detectScene(hasUsableInput = true, hasSelectedText = true))
        assertEquals(Scene.READING, detectScene(hasUsableInput = false, hasSelectedText = true))
        assertEquals(Scene.READING, detectScene(hasUsableInput = false, hasSelectedText = false))
    }

    @Test
    fun inputActionsAreOrderedByDefaultPriority() {
        assertEquals(
            listOf("polish", "generate_reply", "translate"),
            availableActions(Scene.INPUT, hasReplyContext = false),
        )
    }

    @Test
    fun readingActionsIncludeReplyOnlyWithContext() {
        assertEquals(
            listOf("translate"),
            availableActions(Scene.READING, hasReplyContext = false),
        )
        assertEquals(
            listOf("translate", "generate_reply"),
            availableActions(Scene.READING, hasReplyContext = true),
        )
    }

    @Test
    fun extractsValidTrimmedSelection() {
        assertEquals("hello", extractSelection("  hello world  ", 2, 7))
        assertNull(extractSelection(null, 0, 1))
        assertNull(extractSelection("hello", -1, 2))
        assertNull(extractSelection("hello", 3, 2))
        assertNull(extractSelection("hello", 0, 8))
        assertNull(extractSelection("   ", 0, 3))
    }

    @Test
    fun captureRulesKeepSensitivePackagesAndPlaceholdersBlocked() {
        assertTrue(CaptureRules.isBlockedPackage("com.example.banking"))
        assertTrue(CaptureRules.isBlockedPackage("com.example.chat", setOf("com.example.chat")))
        assertFalse(CaptureRules.isBlockedPackage("com.example.chat"))
        assertTrue(CaptureRules.isEditorPlaceholder("org.telegram.messenger", "Message", false))
        assertTrue(CaptureRules.shouldIgnoreChatText("Send"))
        assertEquals(listOf("first", "second"), CaptureRules.limitLines(listOf("first", "second"), 2, 20))
    }
}
