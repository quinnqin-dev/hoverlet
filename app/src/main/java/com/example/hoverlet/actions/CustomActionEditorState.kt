package com.example.hoverlet.actions

/** Output selection state for the custom instruction editor's source/output controls. */
data class CustomActionEditorOutputState(
    val outputMode: ActionOutputMode,
    val outputModeBeforeReading: ActionOutputMode? = null,
    val fallbackNoticeVisible: Boolean = false,
) {
    fun selectSource(currentSource: ActionInputSource, nextSource: ActionInputSource): CustomActionEditorOutputState {
        if (currentSource == nextSource) return this
        if (nextSource == ActionInputSource.READING) {
            val remembered = outputMode.takeIf { it != ActionOutputMode.REPLACE_INPUT }
                ?: ActionOutputMode.REPLACE_INPUT
            val needsFallback = outputMode == ActionOutputMode.REPLACE_INPUT
            return copy(
                outputMode = if (needsFallback) ActionOutputMode.SHOW_RESULT else outputMode,
                outputModeBeforeReading = remembered,
                fallbackNoticeVisible = needsFallback,
            )
        }
        if (currentSource == ActionInputSource.READING) {
            val restored = outputModeBeforeReading ?: outputMode
            return copy(
                outputMode = if (restored == ActionOutputMode.REPLACE_INPUT) restored else outputMode,
                outputModeBeforeReading = null,
                fallbackNoticeVisible = false,
            )
        }
        return copy(fallbackNoticeVisible = false)
    }

    fun selectOutput(mode: ActionOutputMode, source: ActionInputSource): CustomActionEditorOutputState {
        val safeMode = if (source == ActionInputSource.READING && mode == ActionOutputMode.REPLACE_INPUT) {
            ActionOutputMode.SHOW_RESULT
        } else mode
        return copy(
            outputMode = safeMode,
            outputModeBeforeReading = if (source == ActionInputSource.READING) safeMode else outputModeBeforeReading,
            fallbackNoticeVisible = false,
        )
    }
}
