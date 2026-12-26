package com.example.hoverlet.accessibility

/**
 * Pure editor-target classification over candidate facts captured from one window. It uses generic
 * signals (focus, visibility, editability, hint/description text, input actions, structure, and
 * screen position) rather than class names, package names or app-specific view ids.
 */
object EditorClassifier {
    data class Candidate(
        val signatureKey: String,
        val focused: Boolean,
        val editable: Boolean,
        val visible: Boolean,
        val password: Boolean = false,
        val text: String = "",
        val hintText: String? = null,
        val contentDescription: String? = null,
        val className: String = "",
        val actionIds: List<Int> = emptyList(),
        val actionLabels: List<String> = emptyList(),
        val boundsTop: Int = 0,
        val boundsBottom: Int = 0,
        val screenHeight: Int = 0,
    )

    sealed class Resolution {
        data class Selected(val index: Int) : Resolution()
        data object Ambiguous : Resolution()
        data object None : Resolution()
    }

    // Search/filter affordances use generic wording rather than a single language or package.
    // Latin-script words use letter/digit lookarounds (Java's \b is ASCII-only and CJK has no word
    // boundaries); CJK/Japanese/Korean terms are matched by substring so composite hints like
    // "搜尋訊息" are recognized.
    private val searchWording = Regex(
        "(?:^|[^\\p{L}\\p{N}])(?:search|find|filter|query|buscar|pesquisar|rechercher|suchen|suche|çari|cari|tìm kiếm|ara)(?![\\p{L}\\p{N}])",
        RegexOption.IGNORE_CASE,
    )
    private val cjkSearchWording = listOf(
        "搜尋", "搜索", "查找", "篩選", "筛", "输入关键词", "輸入關鍵字", "輸入關鍵詞", "検索", "찾기", "검색",
    )
    private val searchClass = Regex("(?:Search|AutoComplete|Query)", RegexOption.IGNORE_CASE)

    /** Returns true when hint/description/action wording or structure clearly indicates a search field. */
    fun looksLikeSearch(candidate: Candidate): Boolean {
        fun matches(value: String?): Boolean {
            val v = value?.trim().orEmpty()
            if (v.isEmpty()) return false
            return searchWording.containsMatchIn(v) || cjkSearchWording.any { v.contains(it, ignoreCase = true) }
        }
        if (matches(candidate.hintText) || matches(candidate.contentDescription) || matches(candidate.text)) return true
        if (candidate.actionLabels.any(::matches)) return true
        if (searchClass.containsMatchIn(candidate.className)) return true
        return false
    }

    /**
     * Selection order:
     * 1. Exactly one usable focused editor wins.
     * 2. Multiple usable focused editors are ambiguous.
     * 3. Without focus, multiple usable editors are ambiguous.
     * 4. A single unfocused editor is selected unless it looks like a search/filter field, in which
     *    case it is left unresolved instead of being silently filled.
     */
    fun classify(candidates: List<Candidate>): Resolution {
        val usable = candidates.indices.filter { index ->
            val c = candidates[index]
            c.visible && c.editable && !c.password
        }
        if (usable.isEmpty()) return Resolution.None
        val focused = usable.filter { candidates[it].focused }
        if (focused.size == 1) return Resolution.Selected(focused.single())
        if (focused.size > 1) return Resolution.Ambiguous
        if (usable.size > 1) {
            // Several unfocused editors: a search/filter box alongside exactly one regular composer
            // is a common chat layout. Select the composer only when the other candidates are
            // clearly search fields; otherwise stay ambiguous rather than guess.
            val regular = usable.filterNot { looksLikeSearch(candidates[it]) }
            if (regular.size == 1) return Resolution.Selected(regular.single())
            return Resolution.Ambiguous
        }

        val only = usable.single()
        return if (looksLikeSearch(candidates[only])) Resolution.Ambiguous else Resolution.Selected(only)
    }
}
