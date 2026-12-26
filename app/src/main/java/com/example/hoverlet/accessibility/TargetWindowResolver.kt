package com.example.hoverlet.accessibility

/** Per-window facts captured from AccessibilityService.windows, reduced to pure data for resolution. */
data class WindowCandidate(
    val windowId: Int,
    val windowType: Int,
    val packageName: String,
    val focused: Boolean,
    val active: Boolean,
    val rootClassName: String = "",
    val rootBounds: String = "",
    val rootAvailable: Boolean = true,
)

/** Outcome of resolving the single foreground application window. */
sealed class WindowResolution {
    data class Resolved(val candidate: WindowCandidate, val recoveredFromRecent: Boolean = false) : WindowResolution()
    data class Failed(val reason: WindowFailure, val candidateCount: Int = 0) : WindowResolution()
}

enum class WindowFailure { NONE, WINDOW_UNRESOLVED, AMBIGUOUS_WINDOW, ROOT_UNAVAILABLE }

/**
 * Pure resolution rules shared by Diagnostics, actions, Reply, translation and writes.
 * Input focus (the focused node package) is not required to be present; the recently valid
 * target window is retained briefly across transient focus loss, but never across window switch.
 */
object TargetWindowResolver {
    data class RecentTarget(val packageName: String, val windowId: Int, val windowType: Int, val atMs: Long)

    // Mirrors AccessibilityWindowInfo.TYPE_APPLICATION (1); kept as a literal so pure JVM tests do
    // not depend on the stubbed android.jar field value.
    const val WINDOW_TYPE_APPLICATION = 1

    const val RECENT_TARGET_WINDOW_MS = 2000L

    fun resolve(
        windows: List<WindowCandidate>,
        ownPackage: String,
        blockedPackages: Set<String> = emptySet(),
        recent: RecentTarget? = null,
        nowMs: Long = 0L,
        focusedInputPackage: String? = null,
    ): WindowResolution {
        val eligible = windows.filter { window ->
            window.windowType == WINDOW_TYPE_APPLICATION &&
                window.packageName.isNotBlank() &&
                window.packageName != ownPackage &&
                !CaptureRules.isBlockedPackage(window.packageName, blockedPackages)
        }
        if (eligible.isEmpty()) {
            // An IME/search window may be the only focused window while the app root is still
            // attached but reported without focus. Recover only via a recent valid target.
            return recoverOrFail(eligible, recent, nowMs, WindowFailure.WINDOW_UNRESOLVED)
        }
        val focusedOrActive = eligible.filter { it.focused || it.active }
        if (focusedOrActive.size == 1) {
            val chosen = focusedOrActive.single()
            return if (chosen.rootAvailable) {
                WindowResolution.Resolved(chosen)
            } else {
                WindowResolution.Failed(WindowFailure.ROOT_UNAVAILABLE, eligible.size)
            }
        }
        if (focusedOrActive.size > 1) {
            // Input focus (a focused editable node) can disambiguate split-screen/dual-window cases.
            val focusedPackageMatches = focusedInputPackage?.let { pkg ->
                focusedOrActive.filter { it.packageName == pkg }
            }.orEmpty()
            if (focusedPackageMatches.size == 1 && focusedPackageMatches.single().rootAvailable) {
                return WindowResolution.Resolved(focusedPackageMatches.single())
            }
            return WindowResolution.Failed(WindowFailure.AMBIGUOUS_WINDOW, focusedOrActive.size)
        }
        // No focused/active app window: transient focus loss (e.g. IME or overlay focus). Recover
        // only when the recently valid target window is still present and unambiguous.
        return recoverOrFail(eligible, recent, nowMs, WindowFailure.WINDOW_UNRESOLVED)
    }

    private fun recoverOrFail(
        eligible: List<WindowCandidate>,
        recent: RecentTarget?,
        nowMs: Long,
        otherwise: WindowFailure,
    ): WindowResolution {
        if (recent != null && nowMs >= recent.atMs && nowMs - recent.atMs <= RECENT_TARGET_WINDOW_MS) {
            val matches = eligible.filter {
                it.packageName == recent.packageName && it.windowId == recent.windowId && it.windowType == recent.windowType
            }
            if (matches.size == 1) {
                val chosen = matches.single()
                return if (chosen.rootAvailable) {
                    WindowResolution.Resolved(chosen, recoveredFromRecent = true)
                } else {
                    WindowResolution.Failed(WindowFailure.ROOT_UNAVAILABLE, matches.size)
                }
            }
        }
        return WindowResolution.Failed(otherwise, eligible.size)
    }
}
