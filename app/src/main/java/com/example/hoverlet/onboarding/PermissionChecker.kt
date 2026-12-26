package com.example.hoverlet.onboarding

import android.accessibilityservice.AccessibilityServiceInfo
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import com.example.hoverlet.accessibility.HoverletAccessibilityService

class PermissionChecker(private val context: Context) {
    fun check(): PermissionStatus = PermissionStatus(
        accessibilityEnabled = isAccessibilityEnabled(),
        batteryOptimizationIgnored = isBatteryOptimizationIgnored(),
        accessibilityConnected = HoverletAccessibilityService.current() != null,
    )

    fun openAccessibilitySettings(): Intent = accessibilitySettingsIntent()

    /** Standard application details screen; no brand-specific settings path is hardcoded. */
    fun openAppDetailsSettings(): Intent = appDetailsSettingsIntent(context.packageName)

    fun openBatterySettings(): Intent {
        val request = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
            data = Uri.parse("package:${context.packageName}")
        }
        return if (request.resolveActivity(context.packageManager) != null) request
        else Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
    }

    fun isAccessibilityEnabled(): Boolean {
        val manager = context.getSystemService(Context.ACCESSIBILITY_SERVICE) as android.view.accessibility.AccessibilityManager
        val expected = ComponentName(context, HoverletAccessibilityService::class.java)
        return manager.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK).any { info ->
            val service = info.resolveInfo?.serviceInfo ?: return@any false
            ComponentName(service.packageName, service.name) == expected
        }
    }

    private fun isBatteryOptimizationIgnored(): Boolean {
        val power = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        return power.isIgnoringBatteryOptimizations(context.packageName)
    }

    companion object {
        /** Intent for standard accessibility settings; exported for pure unit checks. */
        fun accessibilitySettingsIntent(): Intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)

        /** Intent for standard application details with an explicit package URI. */
        fun appDetailsSettingsIntent(packageName: String): Intent = Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.parse("package:$packageName"),
        )

        fun usable(enabled: Boolean, connected: Boolean): Boolean = enabled && connected

        /** Help targets shown only when the user asks why accessibility cannot be enabled. */
        fun helpTargets(): List<String> = listOf("list_downloaded_apps", "allow_restricted_settings", "open_app_info")
    }
}
