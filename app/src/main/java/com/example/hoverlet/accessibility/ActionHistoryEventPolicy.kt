package com.example.hoverlet.accessibility

/** Conservative event classification; never inspects editor contents or keyboard data. */
object ActionHistoryEventPolicy {
    fun shouldInvalidateOnClick(
        packageName: String?,
        targetPackage: String?,
        className: String?,
        viewId: String?,
        contentDescription: String?,
        text: String?,
        ownPackage: String = "com.example.hoverlet",
    ): Boolean {
        if (packageName.isNullOrBlank() || packageName == ownPackage || packageName != targetPackage) return false
        val labels = listOfNotNull(className, viewId, contentDescription, text)
            .joinToString(" ")
            .lowercase()
            .replace(Regex("[^a-z0-9\\p{L}]+"), " ")
        val hasSendIntent = listOf("send", "submit", "发送", "送出", "傳送", "送信").any(labels::contains)
        val isButton = className.orEmpty().contains("button", ignoreCase = true) ||
            viewId.orEmpty().contains("send", ignoreCase = true) ||
            viewId.orEmpty().contains("submit", ignoreCase = true)
        return hasSendIntent && isButton
    }

    /** Tracks exact self-write callbacks, including callbacks delivered after a write returns. */
    data class TextEventState(
        val expectedWrites: List<ExpectedWrite> = emptyList(),
        val historyPresent: Boolean = false,
        val activeWrite: Boolean = false,
        val invalidatedDuringWrite: Boolean = false,
    ) {
        data class ExpectedWrite(val target: String, val text: String)
        data class Result(val state: TextEventState, val invalidated: Boolean, val matchedExpectedWrite: Boolean)

        fun onEvent(target: String, text: String): Result {
            val match = expectedWrites.indexOfFirst { it.target == target && it.text == text }
            if (match >= 0) return Result(copy(expectedWrites = expectedWrites.toMutableList().also { it.removeAt(match) }), false, true)
            return Result(copy(
                expectedWrites = emptyList(),
                historyPresent = false,
                invalidatedDuringWrite = invalidatedDuringWrite || activeWrite,
            ), historyPresent, false)
        }

        fun onExpectedWrite(target: String, text: String): TextEventState =
            copy(expectedWrites = expectedWrites + ExpectedWrite(target, text))

        fun beginWrite(): TextEventState = copy(activeWrite = true, invalidatedDuringWrite = false)
        fun finishWrite(): TextEventState = copy(activeWrite = false)
        fun clearExpectedWrites(): TextEventState = copy(expectedWrites = emptyList())
    }

    /** Unknown key events might represent a send shortcut. No key code or text is retained. */
    fun shouldInvalidateOnUnclassifiedKeyEvent(isRegionSelection: Boolean): Boolean = !isRegionSelection
}
