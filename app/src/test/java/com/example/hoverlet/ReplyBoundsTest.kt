package com.example.hoverlet

import android.graphics.Rect
import com.example.hoverlet.accessibility.AccessibilityCapture
import com.example.hoverlet.accessibility.IntRect
import com.example.hoverlet.accessibility.MessageExtractor
import org.junit.Assert.assertEquals
import org.junit.Test

class ReplyBoundsTest {
    private fun rect(left: Int, top: Int, right: Int, bottom: Int) = Rect().apply {
        this.left = left; this.top = top; this.right = right; this.bottom = bottom
    }

    private fun node(
        index: Int,
        parent: Int?,
        children: List<Int> = emptyList(),
        sibling: Int = 0,
        text: String? = null,
        bounds: Rect = rect(0, index * 50, 100, index * 50 + 40),
        row: Int? = null,
        className: String = "android.view.View",
    ) = AccessibilityCapture.NodeSnapshot(
        index, parent, children, sibling, if (parent == null) 0 else 1,
        "chat.app", className, "", text, null, null, bounds, true,
        false, false, false, false, emptyList(), emptyList(), null, null, row, null,
    )

    /**
     * Collection rows in chat lists span the full width (avatar + bubble + timestamp), while only
     * the bubble leaf carries the visible bubble rect. The magnetic hit area must use the text
     * leaves, otherwise nearly the whole screen is a valid target and blank-space release cannot
     * cancel.
     */
    @Test fun collectionRowBoundsUseTextLeavesNotFullWidthRow() {
        val tree = AccessibilityCapture.StructuredTree(
            listOf(
                node(0, null, children = listOf(1, 4), bounds = rect(0, 0, 1200, 1200)),
                node(1, 0, children = listOf(2, 3), sibling = 0, row = 0, bounds = rect(0, 100, 1200, 300)),
                node(2, 1, sibling = 0, bounds = rect(20, 100, 160, 240), className = "android.widget.ImageView"),
                node(3, 1, sibling = 1, text = "First bubble", bounds = rect(180, 130, 900, 280), className = "android.widget.TextView"),
                node(4, 0, children = listOf(5), sibling = 1, row = 1, bounds = rect(0, 800, 1200, 1000)),
                node(5, 4, sibling = 0, text = "Second bubble", bounds = rect(800, 830, 1100, 980), className = "android.widget.TextView"),
            ),
            0,
            false,
        )
        val extracted = MessageExtractor.extract(tree, targetPackage = "chat.app")
        assertEquals(2, extracted.size)
        assertEquals(IntRect(180, 130, 900, 280), extracted[0].bounds)
        assertEquals(IntRect(800, 830, 1100, 980), extracted[1].bounds)
    }
}
