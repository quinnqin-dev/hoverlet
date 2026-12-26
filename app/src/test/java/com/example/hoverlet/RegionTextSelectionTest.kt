package com.example.hoverlet

import com.example.hoverlet.accessibility.IntRect
import com.example.hoverlet.accessibility.RegionTextCandidate
import com.example.hoverlet.accessibility.RegionTextSelection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class RegionTextSelectionTest {
    private val region = IntRect(10, 10, 100, 100)

    @Test fun selectsOnlyPositiveAreaIntersections() {
        val result = RegionTextSelection.select(region, listOf(
            candidate("overlap", IntRect(99, 99, 110, 110)),
            candidate("touches edge", IntRect(100, 20, 120, 40)),
            candidate("zero width", IntRect(30, 30, 30, 60)),
        ))
        assertEquals(listOf("overlap"), result.texts)
        assertEquals(1, result.partialIntersectionCount)
    }

    @Test fun sortsByTopThenLeftThenTraversalOrder() {
        val result = RegionTextSelection.select(region, listOf(
            candidate("right", IntRect(30, 20, 40, 30), order = 0),
            candidate("late", IntRect(10, 10, 20, 20), order = 2),
            candidate("early", IntRect(10, 10, 20, 20), order = 1),
            candidate("upper", IntRect(50, 5, 60, 15), order = 0),
        ))
        assertEquals(listOf("upper", "early", "late", "right"), result.texts)
    }

    @Test fun keepsHorizontallySeparatedSameTextNodes() {
        val result = RegionTextSelection.select(region, listOf(
            candidate("same", IntRect(10, 20, 30, 30)),
            candidate("same", IntRect(31, 20, 51, 30)),
        ))
        assertEquals(listOf("same", "same"), result.texts)
    }

    @Test fun removesOverlappingSameTextNodes() {
        val result = RegionTextSelection.select(region, listOf(
            candidate("same", IntRect(10, 20, 30, 30)),
            candidate("same", IntRect(15, 22, 35, 32)),
        ))
        assertEquals(listOf("same"), result.texts)
    }

    @Test fun keepsSameTextNodesThatDoNotOverlapVertically() {
        val result = RegionTextSelection.select(region, listOf(
            candidate("same", IntRect(10, 15, 30, 25)),
            candidate("same", IntRect(10, 30, 30, 40)),
            candidate("same", IntRect(10, 45, 30, 55)),
        ))
        assertEquals(listOf("same", "same", "same"), result.texts)
    }

    @Test fun duplicateCrossingNodeDoesNotIncreasePartialCount() {
        val result = RegionTextSelection.select(region, listOf(
            candidate("same", IntRect(10, 20, 30, 30)),
            candidate("same", IntRect(0, 20, 30, 30)),
        ))
        assertEquals(listOf("same"), result.texts)
        assertEquals(0, result.partialIntersectionCount)
    }

    @Test fun filtersInvisibleEditableBlockedAndBlankCandidates() {
        val result = RegionTextSelection.select(region, listOf(
            candidate("invisible", visible = false),
            candidate("editable", editable = true),
            candidate("blocked", blocked = true),
            candidate("  \n  "),
            candidate("kept"),
        ))
        assertEquals(listOf("kept"), result.texts)
        assertEquals(0, result.partialIntersectionCount)
    }

    @Test fun keepsWholeTextAndCountsNodesCrossingRegionBoundary() {
        val result = RegionTextSelection.select(region, listOf(
            candidate("full node text", IntRect(0, 20, 30, 40)),
            candidate("inside", IntRect(20, 20, 30, 30)),
            candidate("crosses bottom", IntRect(20, 90, 30, 110)),
        ))
        assertEquals(listOf("full node text", "inside", "crosses bottom"), result.texts)
        assertEquals(2, result.partialIntersectionCount)
    }

    @Test fun returnsEmptyForEmptyRegionOrNoMatches() {
        assertEquals(
            com.example.hoverlet.accessibility.RegionTextSelectionResult(emptyList(), 0),
            RegionTextSelection.select(IntRect(10, 10, 10, 30), listOf(candidate("text"))),
        )
        assertEquals(
            com.example.hoverlet.accessibility.RegionTextSelectionResult(emptyList(), 0),
            RegionTextSelection.select(region, listOf(candidate("outside", IntRect(200, 200, 210, 210)))),
        )
    }

    @Test fun limitsSelectedTextToEightyLinesFromManyItems() {
        val selected = RegionTextSelection.select(region, (1..81).map { candidate("line $it", order = it) })
        val limited = RegionTextSelection.limit(selected)
        assertEquals(80, limited.texts.size)
        assertEquals("line 80", limited.texts.last())
    }

    @Test fun limitsSelectedTextToEightyLinesIncludingEmbeddedNewlines() {
        val selected = RegionTextSelection.select(region, listOf(candidate("line\n".repeat(80) + "last")))
        val limited = RegionTextSelection.limit(selected)
        assertEquals(80, limited.texts.single().count { it == '\n' } + 1)
        assertEquals(selected.partialIntersectionCount, limited.partialIntersectionCount)
    }

    @Test fun limitsSelectedTextToSixThousandCharacters() {
        val selected = RegionTextSelection.select(region, listOf(candidate("a".repeat(6001))))
        val limited = RegionTextSelection.limit(selected)
        assertEquals(6000, limited.texts.joinToString("\n").length)
    }

    @Test fun doesNotSplitSurrogatePairAtCharacterLimit() {
        val selected = RegionTextSelection.select(region, listOf(candidate("a".repeat(5999) + "😀")))
        val limited = RegionTextSelection.limit(selected)
        assertEquals(5999, limited.texts.joinToString("\n").length)
        assertFalse(limited.texts.single().last().isHighSurrogate())
    }

    @Test fun characterLimitCountsEmbeddedNewlinesAndSeparators() {
        val selected = RegionTextSelection.select(region, listOf(candidate("a\nb"), candidate("c", order = 1)))
        val limited = RegionTextSelection.limit(selected, maxLines = 80, maxCharacters = 4)
        assertEquals("a\nb", limited.texts.joinToString("\n"))
        assertEquals(3, limited.texts.joinToString("\n").length)
    }

    private fun candidate(
        text: String,
        bounds: IntRect = IntRect(20, 20, 40, 40),
        visible: Boolean = true,
        editable: Boolean = false,
        blocked: Boolean = false,
        order: Int = 0,
    ) = RegionTextCandidate(text, bounds, visible, editable, blocked, order)
}
