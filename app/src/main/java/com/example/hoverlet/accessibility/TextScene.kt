package com.example.hoverlet.accessibility

enum class Scene { INPUT, READING }

data class TextSource(
    val text: String,
    val scene: Scene,
    val inputAvailable: Boolean,
    val fromSelection: Boolean = false,
    val fromClipboard: Boolean = false,
)

fun availableActions(scene: Scene, hasReplyContext: Boolean): List<String> = when (scene) {
    Scene.INPUT -> listOf("polish", "generate_reply", "translate")
    Scene.READING -> buildList {
        add("translate")
        if (hasReplyContext) add("generate_reply")
    }
}

fun detectScene(hasUsableInput: Boolean, hasSelectedText: Boolean): Scene =
    if (hasUsableInput) Scene.INPUT else Scene.READING

fun extractSelection(text: String?, start: Int, end: Int): String? {
    if (text == null || start < 0 || end <= start || end > text.length) return null
    return text.substring(start, end).trim().takeIf { it.isNotEmpty() }
}
