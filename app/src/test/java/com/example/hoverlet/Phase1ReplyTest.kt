package com.example.hoverlet

import android.graphics.Rect
import com.example.hoverlet.accessibility.AccessibilityCapture
import com.example.hoverlet.accessibility.ContextBuilder
import com.example.hoverlet.accessibility.DirectedReplyContext
import com.example.hoverlet.accessibility.IntRect
import com.example.hoverlet.accessibility.MessageExtractor
import com.example.hoverlet.accessibility.ReplyMessageCandidate
import com.example.hoverlet.accessibility.SenderIdentity
import com.example.hoverlet.accessibility.SenderIdentityResolver
import com.example.hoverlet.accessibility.TargetCandidate
import com.example.hoverlet.accessibility.TargetPoint
import com.example.hoverlet.accessibility.TargetSelector
import com.example.hoverlet.actions.ActionId
import com.example.hoverlet.actions.ActionPrompts
import com.example.hoverlet.actions.ActionParameters
import com.example.hoverlet.actions.ActionRequestBuilder
import com.example.hoverlet.actions.ReplyStyleCatalog
import com.example.hoverlet.overlay.ReplyFlowState
import com.example.hoverlet.overlay.ReplyGesturePhase
import com.example.hoverlet.overlay.ReplyReleaseDecision
import com.example.hoverlet.overlay.ReplyStyleSession
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Phase1ReplyTest {
    private fun rect(left: Int, top: Int, right: Int, bottom: Int) = Rect().apply {
        this.left = left; this.top = top; this.right = right; this.bottom = bottom
    }

    private fun node(
        index: Int,
        parent: Int?,
        children: List<Int> = emptyList(),
        sibling: Int = 0,
        text: String? = null,
        description: String? = null,
        viewId: String = "",
        bounds: Rect = rect(0, index * 50, 100, index * 50 + 40),
        clickable: Boolean = false,
        editable: Boolean = false,
        row: Int? = null,
    ) = AccessibilityCapture.NodeSnapshot(
        index, parent, children, sibling, if (parent == null) 0 else 1,
        "chat.app", "TextView", viewId, text, description, null, bounds, true,
        clickable, editable, false, false, emptyList(), emptyList(), null, null, row, null,
    )

    @Test fun selectorSnapsInsideAndNearTargetAndReportsChangesOnce() {
        val selector = TargetSelector(
            listOf(
                TargetCandidate(1, IntRect(0, 0, 100, 100)),
                TargetCandidate(2, IntRect(0, 120, 100, 220)),
            ),
            snapPaddingPx = 32,
            hysteresisPx = 14,
        )
        val first = selector.select(TargetPoint(50, 50))
        assertEquals(1, first.targetId)
        assertTrue(first.snapped)
        assertTrue(first.changed)
        val again = selector.select(TargetPoint(55, 55))
        assertEquals(1, again.targetId)
        assertFalse(again.changed)
        val outside = selector.select(TargetPoint(500, 500))
        assertNull(outside.targetId)
        assertFalse(outside.snapped)
        assertTrue(outside.changed)
    }

    @Test fun selectorHysteresisPreventsFlickerAtBoundary() {
        val selector = TargetSelector(
            listOf(
                TargetCandidate(1, IntRect(0, 0, 100, 100)),
                TargetCandidate(2, IntRect(0, 120, 100, 220)),
            ),
            snapPaddingPx = 32,
            hysteresisPx = 14,
        )
        assertEquals(1, selector.select(TargetPoint(50, 90)).targetId)
        // Still within the hysteresis margin of the locked target: stays on it.
        assertEquals(1, selector.select(TargetPoint(50, 110)).targetId)
        // Clearly inside the second message beyond hysteresis: switches.
        assertEquals(2, selector.select(TargetPoint(50, 130)).targetId)
    }

    @Test fun selectorKeepsHysteresisLockOutsideSnapPadding() {
        val selector = TargetSelector(
            listOf(
                TargetCandidate(1, IntRect(0, 0, 100, 100)),
                TargetCandidate(2, IntRect(0, 300, 100, 400)),
            ),
            snapPaddingPx = 32,
            hysteresisPx = 14,
        )
        assertEquals(1, selector.select(TargetPoint(50, 50)).targetId)
        // Outside the snap padding of message 1 but within the hysteresis margin: the lock holds.
        assertEquals(1, selector.select(TargetPoint(50, 140)).targetId)
        // Beyond snapPadding + hysteresis: the lock is released.
        assertNull(selector.select(TargetPoint(50, 150)).targetId)
    }

    @Test fun selectorKeepsShortTouchWithinPaddingAndClears() {
        val selector = TargetSelector(listOf(TargetCandidate(1, IntRect(0, 0, 100, 100))), snapPaddingPx = 32)
        assertEquals(1, selector.select(TargetPoint(110, 50)).targetId)
        val cleared = selector.clear()
        assertNull(cleared.targetId)
        assertTrue(cleared.changed)
        assertNull(selector.currentTargetId)
    }

    @Test fun selectionMovesBetweenWordsWithoutKeepingThePreviousLine() {
        val selector = TargetSelector(
            listOf(
                TargetCandidate(1, IntRect(0, 0, 34, 18)),
                TargetCandidate(2, IntRect(40, 0, 76, 18)),
                TargetCandidate(3, IntRect(0, 36, 38, 54)),
            ),
            snapPaddingPx = 5,
            hysteresisPx = 3,
        )
        assertEquals(1, selector.select(TargetPoint(20, 9)).targetId)
        assertEquals(2, selector.select(TargetPoint(58, 9)).targetId)
        assertNull(selector.select(TargetPoint(20, 27)).targetId)
        assertEquals(3, selector.select(TargetPoint(20, 45)).targetId)
    }

    @Test fun senderIdentityUsesExplicitEvidenceNeverPosition() {
        assertEquals(SenderIdentity.UNKNOWN, SenderIdentityResolver.fromEvidence(null, null, null))
        assertEquals(SenderIdentity.SELF, SenderIdentityResolver.fromEvidence("You", null, null))
        assertEquals(SenderIdentity.OTHER, SenderIdentityResolver.fromEvidence("Incoming", null, null))
        assertEquals(SenderIdentity.UNKNOWN, SenderIdentityResolver.fromEvidence("left bubble", null, "row_1"))
    }

    @Test fun senderIdentityRejectsSentenceLikeDescriptions() {
        // Message bodies that merely contain role-like words must stay unknown.
        assertEquals(SenderIdentity.UNKNOWN, SenderIdentityResolver.fromEvidence(null, "Do you know?", null))
        assertEquals(SenderIdentity.UNKNOWN, SenderIdentityResolver.fromEvidence(null, "other people said so", null))
        assertEquals(SenderIdentity.UNKNOWN, SenderIdentityResolver.fromEvidence(null, "Do you know", null))
        assertEquals(SenderIdentity.UNKNOWN, SenderIdentityResolver.fromEvidence(null, "我昨天去了", null))
        assertEquals(SenderIdentity.UNKNOWN, SenderIdentityResolver.fromEvidence(null, "对方已经回复了", null))
        // Explicit CJK role labels still resolve.
        assertEquals(SenderIdentity.SELF, SenderIdentityResolver.fromEvidence("我", null, null))
        assertEquals(SenderIdentity.OTHER, SenderIdentityResolver.fromEvidence("对方", null, null))
    }

    @Test fun contextBuilderUsesTargetAsCoreAndLimitsBeforeAndAfter() {
        val messages = (1..15).map { ReplyMessageCandidate(it, "m$it", IntRect(0, it * 10, 100, it * 10 + 8)) }
        val context = ContextBuilder.build(messages, targetId = 10, beforeLimit = 10, afterLimit = 3)
        assertNotNull(context)
        assertEquals("m10", context!!.targetText)
        assertEquals((1..9).map { "m$it" }, context.before.map { it.text })
        assertEquals(listOf("m11", "m12", "m13"), context.after.map { it.text })
        assertTrue(context.hasAuxiliaryContext)
    }

    @Test fun contextBuilderFallsBackToTargetOnlyWithoutSurroundingMessages() {
        val context = ContextBuilder.build(listOf(ReplyMessageCandidate(7, "only", IntRect(0, 0, 10, 10))), 7)
        assertNotNull(context)
        assertEquals("only", context!!.targetText)
        assertTrue(context.before.isEmpty())
        assertTrue(context.after.isEmpty())
        assertFalse(context.hasAuxiliaryContext)
    }

    @Test fun contextBuilderPrioritizesSameSenderInMultiParticipantContextButKeepsChronology() {
        // Self plus two non-self participants (p1 and p2) make sender prioritization legitimate.
        // p2 messages sit after the target, but group mode is decided on the full window.
        val messages = listOf(
            ReplyMessageCandidate(1, "a1", null, SenderIdentity.OTHER, participantId = "p1"),
            ReplyMessageCandidate(2, "b1", null, SenderIdentity.SELF, participantId = "me"),
            ReplyMessageCandidate(3, "a2", null, SenderIdentity.OTHER, participantId = "p1"),
            ReplyMessageCandidate(4, "target", null, SenderIdentity.OTHER, participantId = "p1"),
            ReplyMessageCandidate(5, "b2", null, SenderIdentity.SELF, participantId = "me"),
            ReplyMessageCandidate(6, "a3", null, SenderIdentity.OTHER, participantId = "p1"),
            ReplyMessageCandidate(7, "c1", null, SenderIdentity.OTHER, participantId = "p2"),
            ReplyMessageCandidate(8, "c2", null, SenderIdentity.OTHER, participantId = "p2"),
        )
        val context = ContextBuilder.build(messages, targetId = 4, beforeLimit = 2, afterLimit = 2)!!
        assertTrue(context.sameSenderOnly)
        // Nearest messages claim the limit first; chronology is preserved.
        assertEquals(listOf("b1", "a2"), context.before.map { it.text })
        assertEquals(listOf("b2", "a3"), context.after.map { it.text })
    }

    @Test fun contextBuilderKeepsUnknownIdentityMessagesInPrivateChat() {
        val messages = listOf(
            ReplyMessageCandidate(1, "unknown before", null, SenderIdentity.UNKNOWN),
            ReplyMessageCandidate(2, "target", null, SenderIdentity.SELF),
            ReplyMessageCandidate(3, "other after", null, SenderIdentity.OTHER),
        )
        val context = ContextBuilder.build(messages, 2)!!
        // Private chat: every message is kept, including the opposite sender's, and the target is
        // not treated as a group.
        assertEquals(listOf("unknown before"), context.before.map { it.text })
        assertEquals(listOf("other after"), context.after.map { it.text })
        assertFalse(context.sameSenderOnly)
    }

    @Test fun contextBuilderNeverDropsOppositeSenderMessagesInPrivateChat() {
        val messages = listOf(
            ReplyMessageCandidate(1, "old other", null, SenderIdentity.OTHER),
            ReplyMessageCandidate(2, "self before", null, SenderIdentity.SELF),
            ReplyMessageCandidate(3, "target", null, SenderIdentity.SELF),
            ReplyMessageCandidate(4, "other after", null, SenderIdentity.OTHER),
        )
        val context = ContextBuilder.build(messages, 3, beforeLimit = 2, afterLimit = 2)!!
        // Nearest-N window includes both participants; nothing is dropped.
        assertEquals(listOf("old other", "self before"), context.before.map { it.text })
        assertEquals(listOf("other after"), context.after.map { it.text })
        assertFalse(context.sameSenderOnly)
    }

    @Test fun contextBuilderFillsRemainingSlotsFromNearestOut() {
        val messages = listOf(
            ReplyMessageCandidate(1, "p1 far", null, SenderIdentity.OTHER, participantId = "p1"),
            ReplyMessageCandidate(2, "p2 far", null, SenderIdentity.OTHER, participantId = "p2"),
            ReplyMessageCandidate(3, "me", null, SenderIdentity.SELF, participantId = "me"),
            ReplyMessageCandidate(4, "target", null, SenderIdentity.OTHER, participantId = "p1"),
            ReplyMessageCandidate(5, "me next", null, SenderIdentity.SELF, participantId = "me"),
            ReplyMessageCandidate(6, "p2 near", null, SenderIdentity.OTHER, participantId = "p2"),
        )
        val context = ContextBuilder.build(messages, 4, beforeLimit = 2, afterLimit = 2)!!
        // Capacity is filled from the nearest messages out while preserving chronology.
        assertEquals(listOf("p2 far", "me"), context.before.map { it.text })
        assertEquals(listOf("me next", "p2 near"), context.after.map { it.text })
    }

    @Test fun contextBuilderUsesNearestWindowWhenNotGroupChat() {
        val messages = (1..15).map { i -> ReplyMessageCandidate(i, "m$i", null, if (i == 8) SenderIdentity.OTHER else SenderIdentity.SELF, participantId = if (i == 8) "other" else "me") }
        val context = ContextBuilder.build(messages, targetId = 8, beforeLimit = 3, afterLimit = 3)!!
        assertEquals(listOf("m5", "m6", "m7"), context.before.map { it.text })
        assertEquals(listOf("m9", "m10", "m11"), context.after.map { it.text })
    }

    @Test fun messageExtractorReturnsBoundsAndSenderEvidence() {
        val tree = AccessibilityCapture.StructuredTree(
            listOf(
                node(0, null, children = listOf(1, 2)),
                node(1, 0, sibling = 0, text = "First", description = "Incoming", row = 0, bounds = rect(0, 0, 80, 30)),
                node(2, 0, sibling = 1, text = "Second", viewId = "composer", row = 1, bounds = rect(0, 40, 80, 70)),
            ),
            0,
            false,
        )
        val extracted = MessageExtractor.extract(tree, targetPackage = "chat.app")
        assertEquals(2, extracted.size)
        assertEquals(IntRect(0, 0, 80, 30), extracted[0].bounds)
        // "Incoming" is explicit evidence; the view id "composer" is not.
        assertEquals(SenderIdentity.OTHER, extracted[0].sender)
        assertEquals(SenderIdentity.UNKNOWN, extracted[1].sender)
    }

    @Test fun replyFlowStateRequiresTargetAndNeverAutoCancelsSilently() {
        val pressed = ReplyFlowState().beginPress()
        assertEquals(ReplyGesturePhase.PRESSING, pressed.phase)
        val noTarget = pressed.startDrag("witty").release()
        assertTrue(noTarget is ReplyReleaseDecision.Cancel)
        assertEquals("no_target", (noTarget as ReplyReleaseDecision.Cancel).reason)

        val dragging = pressed.startDrag("witty").updateTarget(4)
        assertEquals(ReplyGesturePhase.LOCKED, dragging.phase)
        assertEquals(ReplyReleaseDecision.Generate(4, "witty"), dragging.release())
        val finished = dragging.finish()
        assertNull(finished.targetId)
        assertNull(finished.temporaryStyleId)

        val cancelled = dragging.cancel()
        assertTrue(cancelled.release() is ReplyReleaseDecision.Cancel)
    }

    @Test fun replyStyleSessionIsTemporaryAndClears() {
        val session = ReplyStyleSession()
        assertEquals("auto", session.current("auto"))
        session.select("savage")
        assertTrue(session.hasTemporarySelection)
        assertEquals("savage", session.current("auto"))
        session.clear()
        assertFalse(session.hasTemporarySelection)
        assertEquals("auto", session.current("auto"))
    }

    @Test fun messageExtractorDuplicateTextPrefersSameParentUniqueDescription() {
        val tree = AccessibilityCapture.StructuredTree(
            listOf(
                node(0, null, children = listOf(1, 2, 3, 4, 5)),
                node(1, 0, text = "Hi", row = 0, bounds = rect(0, 0, 80, 30)),
                node(2, 0, text = "Hi", description = "You", row = 1, bounds = rect(0, 40, 80, 70)),
                node(3, 0, text = "OK", row = 2, bounds = rect(0, 80, 80, 110)),
                node(4, 0, text = "OK", description = "Incoming", row = 3, bounds = rect(0, 120, 80, 150)),
                node(5, 0, text = "OK", description = "You", row = 4, bounds = rect(0, 160, 80, 190)),
            ),
            0,
            false,
        )
        val extracted = MessageExtractor.extract(tree, targetPackage = "chat.app")
        assertEquals(5, extracted.size)
        // "Hi" has one unique same-parent duplicate description, so it resolves.
        assertEquals(SenderIdentity.SELF, extracted[0].sender)
        // "OK" has conflicting duplicate descriptions, so it stays unknown instead of guessing.
        assertEquals(SenderIdentity.UNKNOWN, extracted[2].sender)
        // Owners with their own explicit description still resolve directly.
        assertEquals(SenderIdentity.OTHER, extracted[3].sender)
        assertEquals(SenderIdentity.SELF, extracted[4].sender)
    }

    @Test fun directedPromptSeparatesTargetFromAuxiliaryContext() {
        val context = DirectedReplyContext(
            targetId = 2,
            targetText = "Where are we meeting?",
            targetSender = SenderIdentity.OTHER,
            before = listOf(ReplyMessageCandidate(1, "Bring your umbrella.", null, SenderIdentity.SELF)),
            after = emptyList(),
            sameSenderOnly = false,
            hasAuxiliaryContext = true,
        )
        val prompt = ActionPrompts.generateDirectedReply(
            ReplyStyleCatalog.byId("witty"), "Be warm", "Short", context,
        )
        assertTrue(prompt.contains("TARGET_MESSAGE"))
        assertTrue(prompt.contains("AUXILIARY_CONTEXT"))
        assertTrue(prompt.contains("Where are we meeting?"))
        assertTrue(prompt.contains("Reply ONLY to the TARGET_MESSAGE"))
        assertTrue(prompt.contains("[SELF]"))
        assertTrue(prompt.contains("[OTHER]"))
        assertTrue(prompt.contains("Be warm"))
        assertTrue(prompt.contains("Do not answer or reply to AUXILIARY_CONTEXT"))
        // Target-only context does not invent auxiliary messages.
        val targetOnly = ActionPrompts.generateDirectedReply(
            ReplyStyleCatalog.byId("auto"), "", "Auto", context.copy(before = emptyList(), hasAuxiliaryContext = false),
        )
        assertFalse(targetOnly.contains("AUXILIARY_CONTEXT (use only"))
        assertFalse(targetOnly.contains("Bring your umbrella."))
    }

    @Test fun requestBuilderPrefersDirectedContextWhenPresent() {
        val context = DirectedReplyContext(
            targetId = 0,
            targetText = "Ping?",
            targetSender = SenderIdentity.UNKNOWN,
            before = emptyList(),
            after = emptyList(),
            sameSenderOnly = false,
            hasAuxiliaryContext = false,
        )
        val built = ActionRequestBuilder.build(
            ActionId.GENERATE_REPLY, null, ActionParameters(), context.targetText,
            replyStyle = ReplyStyleCatalog.byId("natural"), directedReplyContext = context,
        )
        assertTrue(built.systemPrompt.contains("TARGET_MESSAGE"))
        assertTrue(built.systemPrompt.contains("Ping?"))
        assertFalse(built.systemPrompt.contains("Speaker identity: unknown"))
    }
}
