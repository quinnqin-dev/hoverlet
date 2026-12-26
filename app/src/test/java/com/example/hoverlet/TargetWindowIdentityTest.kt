package com.example.hoverlet

import com.example.hoverlet.accessibility.TargetWindowIdentity
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TargetWindowIdentityTest {
    private fun identity(windowId: Int, packageName: String = "chat.app") = TargetWindowIdentity(
        packageName = packageName,
        windowId = windowId,
        windowType = 1,
        focused = true,
        active = true,
        rootClassName = "Root",
        rootBounds = "0,0,100,200",
    )

    @Test fun sameWindowRequiresPackageAndAccessibilityWindowId() {
        assertTrue(identity(7).sameWindow(identity(7)))
        assertFalse(identity(7).sameWindow(identity(8)))
        assertFalse(identity(7).sameWindow(identity(7, "other.app")))
    }
}
