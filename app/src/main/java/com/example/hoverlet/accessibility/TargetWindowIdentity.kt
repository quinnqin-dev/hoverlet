package com.example.hoverlet.accessibility

/** Stable, content-free identity for one currently resolved application window. */
data class TargetWindowIdentity(
    val packageName: String,
    val windowId: Int,
    val windowType: Int,
    val focused: Boolean,
    val active: Boolean,
    val rootClassName: String,
    val rootBounds: String,
) {
    /** Window identity narrows the target but cannot establish a chat/session identity by itself. */
    fun sameWindow(other: TargetWindowIdentity): Boolean =
        packageName == other.packageName && windowId == other.windowId && windowType == other.windowType
}
