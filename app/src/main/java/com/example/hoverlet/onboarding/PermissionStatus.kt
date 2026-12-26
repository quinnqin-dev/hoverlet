package com.example.hoverlet.onboarding

data class PermissionStatus(
    val accessibilityEnabled: Boolean,
    val batteryOptimizationIgnored: Boolean,
    /** True only when the accessibility service is enabled and its process connection exists. */
    val accessibilityConnected: Boolean = false,
) {
    /** Truly usable: enabled in system settings and currently connected in-process. */
    val accessibilityUsable: Boolean get() = accessibilityEnabled && accessibilityConnected
}
