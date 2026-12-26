package com.example.hoverlet

import com.example.hoverlet.accessibility.TargetWindowResolver
import com.example.hoverlet.accessibility.WindowCandidate
import com.example.hoverlet.accessibility.WindowFailure
import com.example.hoverlet.accessibility.WindowResolution
import org.junit.Assert.assertEquals
import org.junit.Test

class TargetWindowResolverTest {
    private fun window(
        id: Int,
        packageName: String = "chat.app",
        type: Int = 1,
        focused: Boolean = false,
        active: Boolean = false,
        rootAvailable: Boolean = true,
    ) = WindowCandidate(id, type, packageName, focused, active, rootAvailable = rootAvailable)

    private fun failure(result: WindowResolution, reason: WindowFailure) {
        assertEquals(reason, (result as WindowResolution.Failed).reason)
    }

    @Test fun selectsFocusedApplicationWindow() {
        assertEquals(WindowResolution.Resolved(window(1, focused = true)), TargetWindowResolver.resolve(
            listOf(window(1, focused = true)), ownPackage = "hoverlet.app",
        ))
    }

    @Test fun ignoresOwnBlockedAndNonApplicationWindows() {
        val own = window(1, "hoverlet.app", focused = true)
        val blocked = window(2, "blocked.app", focused = true)
        val system = window(3, "chat.app", type = 3, focused = true)
        failure(TargetWindowResolver.resolve(listOf(own, blocked, system), "hoverlet.app", setOf("blocked.app")), WindowFailure.WINDOW_UNRESOLVED)
    }

    @Test fun ambiguousFocusedWindowsCanBeDisambiguatedByInputPackage() {
        val first = window(1, "one.app", focused = true)
        val second = window(2, "two.app", active = true)
        val windows = listOf(first, second)
        failure(TargetWindowResolver.resolve(windows, "hoverlet.app"), WindowFailure.AMBIGUOUS_WINDOW)
        assertEquals(WindowResolution.Resolved(second), TargetWindowResolver.resolve(
            windows, "hoverlet.app", focusedInputPackage = "two.app",
        ))
    }

    @Test fun recoversRecentStillPresentWindowWithinTwoSeconds() {
        val target = window(7, focused = false, active = false)
        val recent = TargetWindowResolver.RecentTarget("chat.app", 7, 1, 100L)
        assertEquals(WindowResolution.Resolved(target, recoveredFromRecent = true), TargetWindowResolver.resolve(
            listOf(target), "hoverlet.app", recent = recent, nowMs = 2100L,
        ))
    }

    @Test fun rejectsExpiredOrAbsentRecentTarget() {
        val target = window(7)
        val recent = TargetWindowResolver.RecentTarget("chat.app", 7, 1, 100L)
        failure(TargetWindowResolver.resolve(listOf(target), "hoverlet.app", recent = recent, nowMs = 2101L), WindowFailure.WINDOW_UNRESOLVED)
        failure(TargetWindowResolver.resolve(listOf(target), "hoverlet.app", nowMs = 100L), WindowFailure.WINDOW_UNRESOLVED)
    }

    @Test fun reportsUnavailableRootForFocusedWindow() {
        failure(TargetWindowResolver.resolve(listOf(window(1, focused = true, rootAvailable = false)), "hoverlet.app"), WindowFailure.ROOT_UNAVAILABLE)
    }

    @Test fun recentTargetMustMatchPackageWindowIdAndType() {
        val recent = TargetWindowResolver.RecentTarget("chat.app", 7, 1, 100L)
        failure(TargetWindowResolver.resolve(listOf(window(7, "different.app")), "hoverlet.app", recent = recent, nowMs = 200L), WindowFailure.WINDOW_UNRESOLVED)
    }
}
