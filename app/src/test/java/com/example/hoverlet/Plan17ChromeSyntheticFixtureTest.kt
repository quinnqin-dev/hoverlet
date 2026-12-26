package com.example.hoverlet

import com.example.hoverlet.accessibility.IntRect
import com.example.hoverlet.accessibility.RegionTextCandidate
import com.example.hoverlet.accessibility.RegionTextSelection
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Geometry fixture captured from a local synthetic article in Chrome 159 on Android 17. */
class Plan17ChromeSyntheticFixtureTest {
    @Test
    fun selectingOneObservedParagraphExcludesAdjacentParagraphAndAdNodes() {
        val result = RegionTextSelection.select(
            region = IntRect(100, 1160, 1100, 1400),
            candidates = observedTextNodes.mapIndexed(::toCandidate),
        )

        assertEquals(listOf("paragraph-1"), result.texts)
        assertEquals(1, result.partialIntersectionCount)
    }

    @Test
    fun selectingAcrossObservedParagraphsKeepsTheirNodeBoundaries() {
        val result = RegionTextSelection.select(
            region = IntRect(100, 1160, 1100, 1850),
            candidates = observedTextNodes.mapIndexed(::toCandidate),
        )

        assertEquals(listOf("paragraph-1", "paragraph-2"), result.texts)
        assertEquals(2, result.partialIntersectionCount)
    }

    @Test
    fun fullSanitizedTreeFixturePreservesStructureWithoutTextValues() {
        val fixtureText = javaClass.getResourceAsStream("/plan17/chrome_synthetic_article.json")
            ?.bufferedReader()?.use { it.readText() }
            ?: error("Sanitized Chrome fixture is missing")
        val fixture = JSONObject(fixtureText)
        val root = fixture.getJSONObject("root")

        assertEquals(41, fixture.getInt("node_count"))
        assertEquals(41, countNodes(root))
        assertEquals("com.android.chrome", root.getString("package"))
        assertEquals("not exposed by UIAutomator XML; this is not a Hoverlet scanner result", fixture.getString("scanner_termination_and_truncation"))
        assertEquals("android.widget.TextView", observedTextNodes[2].nodeClass)
        assertEquals(webPath + 1, observedTextNodes[2].hierarchyPath)
        assertEquals(149, observedTextNodes[2].textLength)
        assertTrue(observedTextNodes.all { it.resourceId.isEmpty() })
        assertTrue(observedTextNodes.none { it.clickable || it.editable || it.scrollable || it.contentDescriptionPresent })
        assertSanitizedTree(root)
    }

    private fun countNodes(node: JSONObject): Int {
        val children = node.getJSONArray("children")
        return 1 + (0 until children.length()).sumOf { countNodes(children.getJSONObject(it)) }
    }

    private fun assertSanitizedTree(node: JSONObject) {
        for (fieldName in listOf("text", "content_description", "hint")) {
            val field = node.getJSONObject(fieldName)
            assertFalse(field.has("value"))
            assertTrue(field.has("present"))
            assertTrue(field.has("length"))
        }
        assertEquals("not exposed by UIAutomator XML", node.getString("character_location_availability"))
        assertEquals("not exposed by UIAutomator XML", node.getString("collection_metadata"))
        assertEquals("not exposed by UIAutomator XML", node.getString("visible_to_user"))
        val children = node.getJSONArray("children")
        for (index in 0 until children.length()) assertSanitizedTree(children.getJSONObject(index))
    }

    private companion object {

        // Raw page text is omitted. UTF-16 lengths and bounds are retained. Hierarchy paths are
        // child-index paths from the UIAutomator tree. UIAutomator does not provide Hoverlet's
        // scanner termination stats or AccessibilityNodeInfo character-location extras.
        private data class ObservedNode(
            val label: String,
            val hierarchyPath: List<Int>,
            val nodeClass: String,
            val resourceId: String,
            val bounds: IntRect,
            val textLength: Int,
            val contentDescriptionPresent: Boolean = false,
            val clickable: Boolean = false,
            val editable: Boolean = false,
            val scrollable: Boolean = false,
        )

        private val webPath = listOf(0, 0, 0, 0, 0, 0, 0, 0, 1, 0, 1)
        private val observedTextNodes = listOf(
            ObservedNode(
                "navigation", listOf(0, 0, 0, 0, 0, 0, 0, 0, 1, 0, 0),
                "com.google.android.material.navigation.NavigationView", "",
                IntRect(0, 140, 1200, 338), 36,
            ),
            ObservedNode(
                "headline", webPath + 0, "android.widget.TextView", "",
                IntRect(55, 468, 1144, 1017), 39,
            ),
            ObservedNode(
                "paragraph-1", webPath + 1, "android.widget.TextView", "",
                IntRect(55, 1092, 1144, 1459), 149,
            ),
            ObservedNode(
                "paragraph-2", webPath + 2, "android.widget.TextView", "",
                IntRect(55, 1518, 1144, 1885), 147,
            ),
            ObservedNode(
                "advertisement", webPath + 3, "android.widget.TextView", "",
                IntRect(55, 1947, 1144, 2249), 53,
            ),
            ObservedNode(
                "paragraph-3", webPath + 4, "android.widget.TextView", "",
                IntRect(55, 2311, 1144, 2421), 133,
            ),
            // This node was in the tree but had zero-height bounds; production capture filters it.
            ObservedNode(
                "paragraph-4", webPath + 5, "android.widget.TextView", "",
                IntRect(55, 2421, 1144, 2421), 87,
            ),
        )

        private fun toCandidate(order: Int, node: ObservedNode) = RegionTextCandidate(
            text = node.label,
            bounds = node.bounds,
            visible = node.bounds.hasPositiveArea(),
            editable = node.editable,
            blocked = false,
            traversalOrder = order,
        )
    }
}
