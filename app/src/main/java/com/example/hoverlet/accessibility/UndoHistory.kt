package com.example.hoverlet.accessibility

/** In-memory LIFO history for successful text replacements. */
class UndoHistory {
    data class Entry(
        val targetKey: String,
        val originalText: String?,
        val generatedText: String,
    )

    private val entries = ArrayDeque<Entry>()

    fun pushSuccessfulReplacement(targetKey: String, originalText: String?, generatedText: String) {
        if (generatedText == originalText) return
        entries.addLast(Entry(targetKey, originalText, generatedText))
        while (entries.size > MAX_ENTRIES) entries.removeFirst()
    }

    fun canUndo(targetKey: String, currentText: String?): Boolean {
        val top = entries.lastOrNull() ?: return false
        return top.targetKey == targetKey && top.generatedText == currentText
    }

    fun peek(): Entry? = entries.lastOrNull()

    fun popIfRestored(targetKey: String, restoredText: String?): Entry? {
        val top = entries.lastOrNull() ?: return null
        if (top.targetKey != targetKey || top.originalText != restoredText) return null
        return entries.removeLast()
    }

    fun invalidateAll() {
        entries.clear()
    }

    fun count(): Int = entries.size

    private companion object {
        const val MAX_ENTRIES = 10
    }
}
