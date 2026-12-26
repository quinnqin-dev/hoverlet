package com.example.hoverlet

import android.graphics.Rect
import com.example.hoverlet.accessibility.AccessibilityCapture
import com.example.hoverlet.accessibility.CaptureFailureReason
import com.example.hoverlet.accessibility.ChatSenderEvidence
import com.example.hoverlet.accessibility.MissingReplyContextReason
import com.example.hoverlet.accessibility.ReplyContextResolver
import com.example.hoverlet.accessibility.ReplyEvidence
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ReplyContextResolverTest {
    private fun node(
        index: Int,
        parent: Int?,
        children: List<Int> = emptyList(),
        sibling: Int = 0,
        text: String? = null,
        editable: Boolean = false,
        clickable: Boolean = false,
        packageName: String = "chat.app",
        row: Int? = null,
    ) = AccessibilityCapture.NodeSnapshot(
        index, parent, children, sibling, if (parent == null) 0 else 1,
        packageName, "TextView", "", text, null, null, Rect(0, 0, 10, 10), true,
        clickable, editable, false, false, emptyList(), emptyList(), null, null, row, null,
    )

    @Test fun resolvesCollectionOrderedMessagesAndLeavesSenderUnknown() {
        val tree = AccessibilityCapture.StructuredTree(
            listOf(node(0, null, listOf(1, 2)), node(1, 0, sibling = 0, text = "First", row = 0), node(2, 0, sibling = 1, text = "Second", row = 1)), 0, false,
        )
        val result = ReplyContextResolver.resolve(tree)
        assertEquals("First\nSecond", result.text)
        assertEquals(listOf(ChatSenderEvidence.UNKNOWN, ChatSenderEvidence.UNKNOWN), result.messages.map { it.sender })
        assertTrue(result.messages.all { ReplyEvidence.COLLECTION_ORDER in it.evidence })
        assertEquals(null, result.sceneHint)
        assertEquals(null, result.quotedTarget)
    }

    @Test fun rejectsUngroupedPageText() {
        val tree = AccessibilityCapture.StructuredTree(listOf(node(0, null, text = "Page heading")), 0, false)
        val result = ReplyContextResolver.resolve(tree)
        assertEquals("", result.text)
        assertEquals(MissingReplyContextReason.CONTENT_NOT_STRUCTURALLY_GROUPED, result.missingContextReason)
    }

    @Test fun rejectsTwoRootSiblingPageLabelsWithoutConversationStructure() {
        val tree = AccessibilityCapture.StructuredTree(
            listOf(
                node(0, null, listOf(1, 2)),
                node(1, 0, sibling = 0, text = "Settings"),
                node(2, 0, sibling = 1, text = "Search"),
            ),
            0,
            false,
        )
        val result = ReplyContextResolver.resolve(tree)
        assertEquals("", result.text)
        assertEquals(MissingReplyContextReason.CONTENT_NOT_STRUCTURALLY_GROUPED, result.missingContextReason)
    }

    @Test fun excludesComposerControlsAndHoverletNodes() {
        val tree = AccessibilityCapture.StructuredTree(
            listOf(
                node(0, null, listOf(1, 2, 3, 4)),
                node(1, 0, sibling = 0, text = "Message one"),
                node(2, 0, sibling = 1, text = "draft text", editable = true),
                node(3, 0, sibling = 2, text = "Send", clickable = true),
                node(4, 0, sibling = 3, text = "Hoverlet panel", packageName = "com.example.hoverlet"),
            ), 0, false,
        )
        val result = ReplyContextResolver.resolve(tree, ownPackages = setOf("com.example.hoverlet"))
        assertEquals("", result.text)
        assertEquals(MissingReplyContextReason.CONTENT_NOT_STRUCTURALLY_GROUPED, result.missingContextReason)
    }

    @Test fun acceptsTextInsideClickableMessageContainers() {
        val tree = AccessibilityCapture.StructuredTree(
            listOf(
                node(0, null, listOf(1, 4)),
                node(1, 0, listOf(2), clickable = true),
                node(2, 1, text = "First message"),
                node(4, 0, listOf(5), clickable = true),
                node(5, 4, text = "Second message"),
            ), 0, false,
        )
        assertEquals("First message\nSecond message", ReplyContextResolver.resolve(tree).text)
    }

    @Test fun acceptsOneMessageInsideAnExplicitClickableContainer() {
        val tree = AccessibilityCapture.StructuredTree(
            listOf(node(0, null, listOf(1)), node(1, 0, listOf(2), clickable = true), node(2, 1, text = "Single message")),
            0, false,
        )
        val result = ReplyContextResolver.resolve(tree)
        assertEquals("Single message", result.text)
        assertTrue(ReplyEvidence.MESSAGE_CONTAINER in result.evidence)
    }

    @Test fun excludesComposerAndControlsWhenConversationSiblingsRemain() {
        val tree = AccessibilityCapture.StructuredTree(
            listOf(
                node(0, null, listOf(1, 2, 3, 4)),
                node(1, 0, sibling = 0, text = "Message one", row = 0),
                node(2, 0, sibling = 1, text = "Message two", row = 1),
                node(3, 0, sibling = 2, text = "unsent draft", editable = true),
                node(4, 0, sibling = 3, text = "Send", clickable = true),
            ), 0, false,
        )
        assertEquals("Message one${'\n'}Message two", ReplyContextResolver.resolve(tree).text)
    }

    @Test fun separatesNestedFeedCardsWhenAccessibilityExposesDistinctContainers() {
        val tree = AccessibilityCapture.StructuredTree(
            listOf(
                node(0, null, listOf(1, 5, 9)),
                node(1, 0, listOf(2, 3, 4), sibling = 0, row = 0),
                node(2, 1, text = "Profile A"),
                node(3, 1, text = "First post"),
                node(4, 1, text = "Reply", clickable = true),
                node(5, 0, listOf(6, 7, 8), sibling = 1, row = 1),
                node(6, 5, text = "Profile B"),
                node(7, 5, text = "Second post"),
                node(8, 5, text = "Reply", clickable = true),
                node(9, 0, editable = true, text = "draft"),
            ),
            0,
            false,
        )
        val result = ReplyContextResolver.resolve(tree)
        assertEquals(listOf("Profile A${'\n'}First post", "Profile B${'\n'}Second post"), result.messages.map { it.text })
    }

    @Test fun rejectsTruncatedTreeInsteadOfUsingPartialConversation() {
        val tree = AccessibilityCapture.StructuredTree(
            listOf(node(0, null, listOf(1, 2)), node(1, 0, text = "Partial message", row = 0)), 0, true,
        )
        val result = ReplyContextResolver.resolve(tree)
        assertTrue(result.text.isEmpty())
        assertEquals(MissingReplyContextReason.CONTENT_NOT_STRUCTURALLY_GROUPED, result.missingContextReason)
    }

    @Test fun preservesMessageTextThatMatchesCommonNavigationLabels() {
        val tree = AccessibilityCapture.StructuredTree(
            listOf(node(0, null, listOf(1, 2)), node(1, 0, sibling = 0, text = "Settings", row = 0), node(2, 0, sibling = 1, text = "Search", row = 1)),
            0,
            false,
        )
        assertEquals("Settings${'\n'}Search", ReplyContextResolver.resolve(tree).text)
    }

    @Test fun usesCollectionOrderAndKeepsNonEnglishMessageText() {
        val tree = AccessibilityCapture.StructuredTree(
            listOf(node(0, null, listOf(1, 2)), node(1, 0, sibling = 1, text = "later message", row = 1), node(2, 0, sibling = 0, text = "earlier message", row = 0)), 0, false,
        )
        val result = ReplyContextResolver.resolve(tree)
        assertEquals("earlier message${'\n'}later message", result.text)
        assertTrue(result.messages.all { ReplyEvidence.COLLECTION_ORDER in it.evidence })
    }

    @Test fun groupsNestedMessageContainersAndUsesTheirTreeOrder() {
        val tree = AccessibilityCapture.StructuredTree(
            listOf(
                node(0, null, listOf(1, 4)),
                node(1, 0, listOf(2, 3), sibling = 0),
                node(2, 1, sibling = 0, text = "Alice"),
                node(3, 1, sibling = 1, text = "First body"),
                node(4, 0, listOf(5, 6), sibling = 1),
                node(5, 4, sibling = 0, text = "Bob"),
                node(6, 4, sibling = 1, text = "Second body"),
            ),
            0,
            false,
        )
        val result = ReplyContextResolver.resolve(tree)
        assertEquals("Alice${'\n'}First body${'\n'}Bob${'\n'}Second body", result.text)
        assertEquals(2, result.messages.size)
        assertTrue(result.messages.all { it.sender == ChatSenderEvidence.UNKNOWN })
    }

    @Test fun capsOversizedMultilineMessageAndPreservesItsOwner() {
        val tree = AccessibilityCapture.StructuredTree(
            listOf(node(0, null, listOf(1)), node(1, 0, sibling = 0, text = "one\ntwo\nthree", row = 0)), 0, false,
        )
        val result = ReplyContextResolver.resolve(tree, maxLines = 2, maxCharacters = 20)
        assertEquals("one\ntwo", result.text)
        assertEquals(listOf(1), result.messages.map { it.nodeIndex })
        assertEquals(listOf("one\ntwo"), result.messages.map { it.text })
        assertEquals(result.messages.joinToString("\n") { it.text }, result.text)
    }

    @Test fun capsTotalCharactersAcrossMessagesWithoutSplittingSurrogatePairs() {
        val tree = AccessibilityCapture.StructuredTree(
            listOf(
                node(0, null, listOf(1, 2)),
                node(1, 0, sibling = 0, text = "old", row = 0),
                node(2, 0, sibling = 1, text = "new😀", row = 1),
            ), 0, false,
        )
        val result = ReplyContextResolver.resolve(tree, maxLines = 10, maxCharacters = 8)
        assertEquals("ol\nnew😀", result.text)
        assertEquals(listOf(1, 2), result.messages.map { it.nodeIndex })
        assertEquals(result.messages.joinToString("\n") { it.text }, result.text)
        assertTrue(result.messages.all { ReplyEvidence.COLLECTION_ORDER in it.evidence })
    }

    @Test fun doesNotSplitSurrogatePairAtCharacterLimit() {
        val tree = AccessibilityCapture.StructuredTree(
            listOf(node(0, null, listOf(1, 2)), node(1, 0, text = "old", row = 0), node(2, 0, text = "new😀tail", row = 1)), 0, false,
        )
        val result = ReplyContextResolver.resolve(tree, maxLines = 10, maxCharacters = 4)
        assertEquals("new", result.text)
        assertEquals(listOf(2), result.messages.map { it.nodeIndex })
        assertEquals(result.messages.joinToString("\n") { it.text }, result.text)
    }

    @Test fun nonPositiveLimitsReturnNoMessages() {
        val tree = AccessibilityCapture.StructuredTree(
            listOf(node(0, null, listOf(1)), node(1, 0, text = "message", row = 0)), 0, false,
        )
        assertTrue(ReplyContextResolver.resolve(tree, maxLines = 0).messages.isEmpty())
        assertTrue(ReplyContextResolver.resolve(tree, maxCharacters = -1).messages.isEmpty())
    }

    @Test fun distinguishesMissingAndAmbiguousInputTargets() {
        assertEquals(CaptureFailureReason.NO_INPUT, CaptureFailureReason.forInputResolution(0, resolved = false))
        assertEquals(CaptureFailureReason.AMBIGUOUS_INPUT, CaptureFailureReason.forInputResolution(2, resolved = false))
        assertEquals(null, CaptureFailureReason.forInputResolution(1, resolved = true))
    }

    @Test fun truncatedTreeFailsClosedInsteadOfUsingPartialConversation() {
        val tree = AccessibilityCapture.StructuredTree(
            listOf(node(0, null, listOf(1, 2)), node(1, 0, text = "Partial message", row = 0)),
            0,
            true,
        )
        val result = ReplyContextResolver.resolve(tree)
        assertEquals("", result.text)
        assertEquals(MissingReplyContextReason.CONTENT_NOT_STRUCTURALLY_GROUPED, result.missingContextReason)
    }

    @Test fun emptyTreeHasExplicitMissingReason() {
        val result = ReplyContextResolver.resolve(AccessibilityCapture.StructuredTree(emptyList(), null, false))
        assertEquals(MissingReplyContextReason.TREE_EMPTY, result.missingContextReason)
    }
}
