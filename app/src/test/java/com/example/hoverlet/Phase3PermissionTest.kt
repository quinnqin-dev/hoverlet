package com.example.hoverlet

import com.example.hoverlet.onboarding.PermissionChecker
import com.example.hoverlet.onboarding.PermissionStatus
import com.example.hoverlet.settings.AppSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Phase3PermissionTest {
    @Test fun statusIsUsableOnlyWhenEnabledAndConnected() {
        val enabledOnly = PermissionStatus(accessibilityEnabled = true, batteryOptimizationIgnored = false, accessibilityConnected = false)
        assertFalse(enabledOnly.accessibilityUsable)
        val connectedOnly = PermissionStatus(accessibilityEnabled = false, batteryOptimizationIgnored = false, accessibilityConnected = true)
        assertFalse(connectedOnly.accessibilityUsable)
        val usable = PermissionStatus(accessibilityEnabled = true, batteryOptimizationIgnored = false, accessibilityConnected = true)
        assertTrue(usable.accessibilityUsable)
    }

    @Test fun helpTargetsIncludeDownloadedAppsRestrictedSettingsAndAppInfo() {
        val targets = PermissionChecker.helpTargets()
        assertTrue(targets.contains("list_downloaded_apps"))
        assertTrue(targets.contains("allow_restricted_settings"))
        assertTrue(targets.contains("open_app_info"))
    }

    @Test fun tutorialsStartUnseenAndRememberCompletionPerKind() {
        val initial = AppSettings()
        assertFalse(initial.hasSeenTutorial("reply"))
        assertFalse(initial.hasSeenTutorial("region_translate"))
        // Unknown kinds are treated as already handled and never trigger a tutorial.
        assertTrue(initial.hasSeenTutorial("unknown"))

        val replySeen = initial.copy(tutorialReplySeen = true)
        assertTrue(replySeen.hasSeenTutorial("reply"))
        assertFalse(replySeen.hasSeenTutorial("region_translate"))

        val bothSeen = initial.copy(tutorialReplySeen = true, tutorialRegionTranslateSeen = true)
        assertTrue(bothSeen.hasSeenTutorial("reply"))
        assertTrue(bothSeen.hasSeenTutorial("region_translate"))
        assertEquals(initial.copy(), AppSettings())
    }
}
