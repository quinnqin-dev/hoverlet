package com.example.hoverlet

import com.example.hoverlet.ui.theme.resolveDarkTheme
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ThemeResolutionTest {
    @Test fun explicitLightOverridesDarkSystem() {
        assertFalse(resolveDarkTheme("Light", systemDark = true))
    }

    @Test fun explicitDarkOverridesLightSystem() {
        assertTrue(resolveDarkTheme("Dark", systemDark = false))
    }

    @Test fun systemFollowsDeviceTheme() {
        assertTrue(resolveDarkTheme("System", systemDark = true))
        assertFalse(resolveDarkTheme("System", systemDark = false))
    }
}
