package com.example.hoverlet

import com.example.hoverlet.actions.TranslateMode
import com.example.hoverlet.overlay.TranslateTargetDestination
import com.example.hoverlet.overlay.translateModeForTargetSelection
import com.example.hoverlet.overlay.translateTargetDestination
import org.junit.Assert.assertEquals
import org.junit.Test

class TranslateTargetDestinationTest {
    @Test
    fun pendingRegionResumesRegionTranslation() {
        assertEquals(TranslateTargetDestination.REGION, translateTargetDestination(pendingRegion = true, pendingInput = false))
    }

    @Test
    fun pendingInputResumesInputTranslation() {
        assertEquals(TranslateTargetDestination.INPUT, translateTargetDestination(pendingRegion = false, pendingInput = true))
    }

    @Test
    fun selectingAutoOrExplicitTargetForcesAskEachTimeButNoSelectionPreservesMode() {
        listOf(TranslateMode.FIXED, TranslateMode.SMART_SWITCH).forEach { configured ->
            assertEquals(configured, translateModeForTargetSelection(configured, targetChosen = false))
            assertEquals(TranslateMode.ASK_EACH_TIME, translateModeForTargetSelection(configured, targetChosen = true))
        }
    }

    @Test
    fun explicitTargetReturnsToOptions() {
        assertEquals(TranslateTargetDestination.OPTIONS, translateTargetDestination(pendingRegion = false, pendingInput = false))
    }
}
