package com.example.hoverlet

import com.example.hoverlet.accessibility.EditorClassifier
import org.junit.Assert.assertEquals
import org.junit.Test

class EditorClassifierTest {
    private fun candidate(
        key: String,
        focused: Boolean = false,
        editable: Boolean = true,
        visible: Boolean = true,
        password: Boolean = false,
        hint: String? = null,
        className: String = "",
    ) = EditorClassifier.Candidate(
        signatureKey = key,
        focused = focused,
        editable = editable,
        visible = visible,
        password = password,
        hintText = hint,
        className = className,
    )

    @Test fun selectsSingleFocusedEditor() {
        assertEquals(EditorClassifier.Resolution.Selected(1), EditorClassifier.classify(listOf(
            candidate("a"), candidate("b", focused = true),
        )))
    }

    @Test fun multipleFocusedEditorsAreAmbiguous() {
        assertEquals(EditorClassifier.Resolution.Ambiguous, EditorClassifier.classify(listOf(
            candidate("a", focused = true), candidate("b", focused = true),
        )))
    }

    @Test fun multipleUnfocusedEditorsAreAmbiguous() {
        assertEquals(EditorClassifier.Resolution.Ambiguous, EditorClassifier.classify(listOf(
            candidate("a"), candidate("b"),
        )))
    }

    @Test fun selectsSingleUnfocusedNormalEditor() {
        assertEquals(EditorClassifier.Resolution.Selected(0), EditorClassifier.classify(listOf(candidate("a"))))
    }

    @Test fun unfocusedSearchHintsAndClassesAreAmbiguous() {
        listOf(candidate("en", hint = "Search"), candidate("zh", hint = "搜索"),
            candidate("class", className = "android.widget.SearchView")).forEach { item ->
            assertEquals(EditorClassifier.Resolution.Ambiguous, EditorClassifier.classify(listOf(item)))
        }
    }

    @Test fun ignoresPasswordInvisibleAndNonEditableCandidates() {
        val candidates = listOf(
            candidate("password", password = true),
            candidate("invisible", visible = false),
            candidate("readonly", editable = false),
            candidate("valid"),
        )
        assertEquals(EditorClassifier.Resolution.Selected(3), EditorClassifier.classify(candidates))
    }

    @Test fun selectsSoleNonSearchEditorWhenSearchBoxIsAlsoPresent() {
        assertEquals(EditorClassifier.Resolution.Selected(1), EditorClassifier.classify(listOf(
            candidate("search", hint = "搜索"),
            candidate("composer"),
        )))
        // Two regular editors are still ambiguous.
        assertEquals(EditorClassifier.Resolution.Ambiguous, EditorClassifier.classify(listOf(
            candidate("a"), candidate("b"),
        )))
        // Only search fields: still ambiguous.
        assertEquals(EditorClassifier.Resolution.Ambiguous, EditorClassifier.classify(listOf(
            candidate("search1", hint = "Search"), candidate("search2", className = "android.widget.SearchView"),
        )))
    }

    @Test fun returnsNoneWithoutEditableCandidates() {
        assertEquals(EditorClassifier.Resolution.None, EditorClassifier.classify(listOf(
            candidate("readonly", editable = false), candidate("invisible", visible = false),
        )))
    }
}
