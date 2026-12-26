package com.example.hoverlet

import com.example.hoverlet.overlay.*
import org.junit.Assert.*
import org.junit.Test

class OverlayPlacementTest {
    private fun input(ball: OverlayRect, ime: OverlayRect? = null, screen: OverlayRect = OverlayRect(0, 0, 400, 800)) = OverlayAreaInput(screen, screen, OverlayInsets(0, 24, 0, 24), ime, ball, 180, 300, margin = 8, maxHeight = 400)

    @Test fun placesAtEdgesWithoutBallOverlap() {
        listOf(OverlayRect(0, 350, 48, 398), OverlayRect(352, 350, 400, 398), OverlayRect(176, 24, 224, 72), OverlayRect(176, 728, 224, 776)).forEach { ball ->
            val result = OverlayPlacementEngine.place(input(ball)) as OverlayPlacementResult.Placed
            assertFalse(result.placement.rect.intersects(ball))
            assertTrue(result.placement.rect.left >= 0 && result.placement.rect.right <= 400)
            assertTrue(result.placement.rect.top >= 24 && result.placement.rect.bottom <= 776)
        }
    }

    @Test fun imeShrinksAreaAndRequestsScrollWhenNeeded() {
        val r = OverlayPlacementEngine.place(input(OverlayRect(180, 300, 228, 348), OverlayRect(0, 520, 400, 800)).copy(desiredHeight = 600)) as OverlayPlacementResult.Placed
        assertTrue(r.placement.rect.bottom <= 520)
        assertTrue(r.placement.scrollRequired)
    }

    @Test fun insetRootIsNotInsetTwiceAndTinyScreenCanBeUnavailable() {
        val root = OverlayRect(0, 24, 400, 776)
        val result = OverlayPlacementEngine.place(OverlayAreaInput(OverlayRect(0, 0, 400, 800), root, OverlayInsets(0, 24, 0, 24), null, OverlayRect(180, 350, 228, 398), 160, 200)) as OverlayPlacementResult.Placed
        assertTrue(result.placement.rect.top >= 24)
        val tiny = OverlayPlacementEngine.place(OverlayAreaInput(OverlayRect(0, 0, 50, 50), OverlayRect(0, 0, 50, 50), ball = OverlayRect(0, 0, 50, 50), desiredWidth = 40, desiredHeight = 40))
        assertEquals(OverlayPlacementResult.Unavailable, tiny)
    }

    @Test fun floatingImeCollisionIsAvoidedAndReplacementIsExplicit() {
        val base = OverlayAreaInput(OverlayRect(0, 0, 400, 800), OverlayRect(0, 0, 400, 800), imeBounds = OverlayRect(180, 250, 300, 500), ball = OverlayRect(10, 10, 50, 50), desiredWidth = 180, desiredHeight = 200, parentPanelBounds = OverlayRect(80, 80, 320, 340))
        val placed = OverlayPlacementEngine.place(base) as OverlayPlacementResult.Placed
        assertFalse(placed.placement.rect.intersects(base.imeBounds!!))
        val blocked = base.copy(ball = OverlayRect(0, 0, 400, 800), parentPanelBounds = OverlayRect(0, 0, 400, 800))
        assertEquals(OverlayPlacementResult.Unavailable, OverlayPlacementEngine.place(blocked))
    }

    @Test fun narrowSafeAreaClampsPanelWidthAndHeight() {
        val input = OverlayAreaInput(
            screenBounds = OverlayRect(0, 0, 220, 360),
            rootBounds = OverlayRect(0, 0, 220, 360),
            systemBars = OverlayInsets(0, 20, 0, 20),
            ball = OverlayRect(80, 105, 128, 153),
            desiredWidth = 280,
            desiredHeight = 500,
            maxHeight = 150,
        )
        val placed = OverlayPlacementEngine.place(input) as OverlayPlacementResult.Placed
        assertTrue(placed.placement.rect.width <= 220)
        assertTrue(placed.placement.rect.height <= 150)
        assertTrue(placed.placement.scrollRequired)
    }

    @Test fun replacementCanScrollWhenParentMenuHasLessHeight() {
        val input = OverlayAreaInput(
            screenBounds = OverlayRect(0, 0, 300, 260),
            rootBounds = OverlayRect(0, 0, 300, 260),
            systemBars = OverlayInsets(0, 10, 0, 10),
            ball = OverlayRect(130, 100, 178, 148),
            desiredWidth = 90,
            desiredHeight = 220,
            maxHeight = 220,
            parentPanelBounds = OverlayRect(0, 10, 300, 110),
        )
        val placed = OverlayPlacementEngine.place(input) as OverlayPlacementResult.Placed
        assertEquals(OverlayPresentation.REPLACE_WITH_BACK, placed.placement.presentation)
        assertTrue(placed.placement.rect.height <= 100)
        assertTrue(placed.placement.scrollRequired)
    }

    @Test fun rightEdgeBallAvoidsOverlapWithMenuUsingTopOuterCandidate() {
        val input = OverlayAreaInput(
            screenBounds = OverlayRect(0, 0, 1200, 2670),
            rootBounds = OverlayRect(0, 0, 1200, 2670),
            systemBars = OverlayInsets(0, 140, 0, 60),
            ball = OverlayRect(1031, 963, 1200, 1132),
            desiredWidth = 568,
            desiredHeight = 660,
            margin = 18,
            maxHeight = 2000,
        )
        val placed = OverlayPlacementEngine.place(input) as OverlayPlacementResult.Placed
        assertFalse(placed.placement.rect.intersects(input.ball))
        assertTrue(placed.placement.rect.right <= input.ball.left)
        assertTrue(placed.placement.rect.left >= 0)
        assertTrue(placed.placement.rect.top >= input.systemBars.top)
    }

    @Test fun rotationUsesNewBoundsDeterministically() {
        val portrait = OverlayPlacementEngine.place(input(OverlayRect(176, 600, 224, 648))) as OverlayPlacementResult.Placed
        val landscapeInput = OverlayAreaInput(OverlayRect(0, 0, 800, 400), OverlayRect(0, 0, 800, 400), OverlayInsets(0, 20, 0, 20), null, OverlayRect(700, 150, 748, 198), 180, 200)
        val landscape = OverlayPlacementEngine.place(landscapeInput) as OverlayPlacementResult.Placed
        assertNotEquals(portrait.placement.rect, landscape.placement.rect)
        assertFalse(landscape.placement.rect.intersects(landscapeInput.ball))
    }
}
