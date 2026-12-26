package com.example.hoverlet

import com.example.hoverlet.settings.AppearanceLimits
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.mutablePreferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import com.example.hoverlet.settings.BubbleAppearance
import com.example.hoverlet.settings.migrateAppearancePreferences
import org.junit.Assert.assertEquals
import org.junit.Test

class AppearanceLimitsTest {
    @Test
    fun clampSizeKeepsValuesWithinBounds() {
        assertEquals(AppearanceLimits.MIN_SIZE_DP, AppearanceLimits.clampSize(1))
        assertEquals(52, AppearanceLimits.clampSize(52))
        assertEquals(AppearanceLimits.MAX_SIZE_DP, AppearanceLimits.clampSize(100))
    }

    @Test
    fun clampOpacityKeepsValuesWithinBounds() {
        assertEquals(AppearanceLimits.MIN_OPACITY, AppearanceLimits.clampOpacity(0f))
        assertEquals(0.75f, AppearanceLimits.clampOpacity(0.75f))
        assertEquals(AppearanceLimits.MAX_OPACITY, AppearanceLimits.clampOpacity(2f))
    }

    @Test
    fun appearanceMigrationRemovesLegacyKeysAndPreservesCurrentPreferences() {
        val preferences = mutablePreferencesOf(
            stringPreferencesKey("bubble_style") to "classic",
            stringPreferencesKey("ball_color") to "purple",
            stringPreferencesKey("theme") to "Dark",
            intPreferencesKey("button_size_dp") to 64,
            intPreferencesKey("button_opacity_bp") to 7_500,
            intPreferencesKey("overlay_x") to 123,
            intPreferencesKey("overlay_y") to 456,
            stringPreferencesKey("other") to "keep-me",
        )
        migrateAppearancePreferences(preferences)
        migrateAppearancePreferences(preferences)

        assertEquals(null, preferences[stringPreferencesKey("bubble_style")])
        assertEquals(null, preferences[stringPreferencesKey("ball_color")])
        assertEquals("Dark", preferences[stringPreferencesKey("theme")])
        assertEquals(64, preferences[intPreferencesKey("button_size_dp")])
        assertEquals(7_500, preferences[intPreferencesKey("button_opacity_bp")])
        assertEquals(123, preferences[intPreferencesKey("overlay_x")])
        assertEquals(456, preferences[intPreferencesKey("overlay_y")])
        assertEquals("keep-me", preferences[stringPreferencesKey("other")])
    }

    @Test
    fun bubbleAppearanceUsesGlobalThemeColorsAndSharedLogoOpacityRules() {
        val light = BubbleAppearance.palette(dark = false)
        val dark = BubbleAppearance.palette(dark = true)
        assertEquals(0xFF6941A5.toInt(), light.accent)
        assertEquals(0xFFFFFFFF.toInt(), light.surface)
        assertEquals(0x886941A5.toInt(), light.edge)
        assertEquals(0xFFFF8CC8.toInt(), dark.accent)
        assertEquals(0xFF19151B.toInt(), dark.surface)
        assertEquals(0x88FF8CC8.toInt(), dark.edge)
        assertEquals(0.76f, BubbleAppearance.LOGO_VISIBLE_FRACTION)
        assertEquals(232, BubbleAppearance.outputAlpha(255, BubbleAppearance.SURFACE_ALPHA))
        assertEquals(178, BubbleAppearance.outputAlpha(255, 0.7f))
    }

    @Test
    fun appearanceDefaultsMatchRequirement() {
        assertEquals("System", AppearanceLimits.DEFAULT_THEME)
        assertEquals(52, AppearanceLimits.DEFAULT_SIZE_DP)
        assertEquals(1f, AppearanceLimits.DEFAULT_OPACITY)
    }
}
