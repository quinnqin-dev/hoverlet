package com.example.hoverlet

import com.example.hoverlet.accessibility.UndoHistory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UndoHistoryTest {
    @Test fun keepsOnlyTheTenMostRecentEntries() {
        val history = UndoHistory()
        repeat(11) { index -> history.pushSuccessfulReplacement("target", "original-$index", "generated-$index") }

        assertEquals(10, history.count())
        assertEquals("generated-10", history.peek()?.generatedText)
        repeat(10) { offset ->
            val index = 10 - offset
            assertEquals("generated-$index", history.peek()?.generatedText)
            assertEquals("original-$index", history.popIfRestored("target", "original-$index")?.originalText)
        }
        assertEquals(0, history.count())
    }

    @Test fun preservesNullAndEmptyOriginalText() {
        val history = UndoHistory()
        history.pushSuccessfulReplacement("empty", "", "generated")
        assertTrue(history.canUndo("empty", "generated"))
        assertEquals("", history.popIfRestored("empty", "")?.originalText)

        history.pushSuccessfulReplacement("null", null, "generated")
        val nullOriginalEntry = history.popIfRestored("null", null)
        assertTrue(nullOriginalEntry != null)
        assertNull(nullOriginalEntry?.originalText)
        assertEquals(0, history.count())
    }

    @Test fun allowsConsecutiveUndoAfterEachTextIsRestored() {
        val history = UndoHistory()
        history.pushSuccessfulReplacement("target", "first", "second")
        history.pushSuccessfulReplacement("target", "second", "third")

        assertTrue(history.canUndo("target", "third"))
        assertEquals("second", history.popIfRestored("target", "second")?.originalText)
        assertTrue(history.canUndo("target", "second"))
        assertEquals("first", history.popIfRestored("target", "first")?.originalText)
        assertEquals(0, history.count())
    }

    @Test fun wrongTargetCannotUndoOrPop() {
        val history = UndoHistory()
        history.pushSuccessfulReplacement("target-a", "before", "after")

        assertFalse(history.canUndo("target-b", "after"))
        assertFalse(history.canUndo("target-a", "other"))
        assertNull(history.popIfRestored("target-b", "before"))
        assertEquals(1, history.count())
    }

    @Test fun mismatchedRestoredTextDoesNotPop() {
        val history = UndoHistory()
        history.pushSuccessfulReplacement("target", "before", "after")

        assertNull(history.popIfRestored("target", "other"))
        assertEquals(1, history.count())
        assertEquals("after", history.peek()?.generatedText)
    }

    @Test fun unchangedReplacementIsNotAdded() {
        val history = UndoHistory()
        history.pushSuccessfulReplacement("target", "same", "same")

        assertEquals(0, history.count())
        assertNull(history.peek())
        assertFalse(history.canUndo("target", "same"))
    }

    @Test fun invalidateAllClearsHistory() {
        val history = UndoHistory()
        history.pushSuccessfulReplacement("target", "before", "after")
        history.invalidateAll()

        assertEquals(0, history.count())
        assertNull(history.peek())
    }
}
