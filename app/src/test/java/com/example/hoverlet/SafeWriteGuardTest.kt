package com.example.hoverlet

import android.graphics.Rect
import com.example.hoverlet.accessibility.AccessibilityCapture
import com.example.hoverlet.accessibility.SafeWriteGuard
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SafeWriteGuardTest {
    private val signature = AccessibilityCapture.NodeSignature("com.example.chat", "EditText", "composer", Rect(0, 100, 500, 200))
    private val snapshot = SafeWriteGuard.Snapshot(signature, "com.example.chat", "old", "context")

    @Test fun rejectsChangedTextNodeContextOrCancellation() {
        assertTrue(SafeWriteGuard.canFill(snapshot, signature, "old", "context", false))
        assertFalse(SafeWriteGuard.canFill(snapshot, signature, "changed", "context", false))
        assertFalse(SafeWriteGuard.canFill(snapshot, signature, "old", "changed", false))
        assertFalse(SafeWriteGuard.canFill(snapshot, signature, "old", "context", true))
        assertFalse(SafeWriteGuard.canFill(snapshot, signature.copy(viewId = "other"), "old", "context", false))
    }

    @Test fun undoRequiresGeneratedTextAndUnchangedContext() {
        assertTrue(SafeWriteGuard.canUndo(snapshot, signature, "generated", "generated", "context"))
        assertFalse(SafeWriteGuard.canUndo(snapshot, signature, "old", "generated", "context"))
        assertFalse(SafeWriteGuard.canUndo(snapshot, signature, "generated", "generated", "changed"))
    }

    @Test fun replySnapshotAcceptsAnUnchangedEmptyOrNonEmptyDraftAndRejectsMutation() {
        val emptyDraft = snapshot.copy(originalText = "", replyContext = "chat A")
        assertTrue(SafeWriteGuard.canFill(emptyDraft, signature, "", "chat A", cancelled = false))
        assertFalse(SafeWriteGuard.canFill(emptyDraft, signature, "new draft", "chat A", cancelled = false))
        assertFalse(SafeWriteGuard.canFill(emptyDraft, signature, "", "chat B", cancelled = false))

        val nonEmptyDraft = snapshot.copy(originalText = "user draft", replyContext = "chat A")
        assertTrue(SafeWriteGuard.canFill(nonEmptyDraft, signature, "user draft", "chat A", cancelled = false))
        assertFalse(SafeWriteGuard.canFill(nonEmptyDraft, signature, "edited draft", "chat A", cancelled = false))
        assertFalse(SafeWriteGuard.canFill(nonEmptyDraft, signature, "user draft", "chat B", cancelled = false))
    }
}
