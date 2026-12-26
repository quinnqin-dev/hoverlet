package com.example.hoverlet

import com.example.hoverlet.overlay.BallGeometry
import org.junit.Assert.assertEquals
import org.junit.Test

class BallGeometryTest {
    @Test fun expandsSmallVisualBallToMinimumTouchTarget() {
        assertEquals(48, BallGeometry.touchSize(36, 48))
        assertEquals(72, BallGeometry.touchSize(72, 48))
    }

    @Test fun savedVisualPositionRoundTripsThroughCenteredTouchWindow() {
        val window = BallGeometry.windowPositionForVisual(100, 200, visualSize = 36, minimumTouchSize = 48)
        assertEquals(94 to 194, window)
        assertEquals(100 to 200, BallGeometry.visualPositionForWindow(window.first, window.second, 36, 48))
    }

    @Test fun resizingTouchWindowPreservesVisibleBallPosition() {
        val oldVisualSize = 36
        val oldTouchSize = BallGeometry.touchSize(oldVisualSize, 48)
        val oldWindow = BallGeometry.windowPositionForVisual(100, 200, oldVisualSize, 48)

        val previousVisual = BallGeometry.visualPositionForWindow(oldWindow.first, oldWindow.second, oldVisualSize, oldTouchSize)
        val newVisualSize = 60
        val newTouchSize = BallGeometry.touchSize(newVisualSize, 48)
        val newWindow = BallGeometry.windowPositionForVisual(previousVisual.first, previousVisual.second, newVisualSize, 48)

        assertEquals(100 to 200, BallGeometry.visualPositionForWindow(newWindow.first, newWindow.second, newVisualSize, newTouchSize))
    }

    @Test fun resizingTouchWindowPreservesVisibleBallWhenShrinking() {
        val oldVisualSize = 60
        val oldTouchSize = BallGeometry.touchSize(oldVisualSize, 48)
        val oldWindow = BallGeometry.windowPositionForVisual(100, 200, oldVisualSize, 48)

        val previousVisual = BallGeometry.visualPositionForWindow(oldWindow.first, oldWindow.second, oldVisualSize, oldTouchSize)
        val newVisualSize = 36
        val newTouchSize = BallGeometry.touchSize(newVisualSize, 48)
        val newWindow = BallGeometry.windowPositionForVisual(previousVisual.first, previousVisual.second, newVisualSize, 48)

        assertEquals(100 to 200, BallGeometry.visualPositionForWindow(newWindow.first, newWindow.second, newVisualSize, newTouchSize))
    }

    @Test fun edgeClampingPreservesRequestedVisibleBallPositionWhenTouchWindowFits() {
        assertEquals(-6 to 94, BallGeometry.windowOriginForVisual(0, 100, 36, 48, 0, 0, 400, 800))
        assertEquals(358 to 94, BallGeometry.windowOriginForVisual(364, 100, 36, 48, 0, 0, 400, 800))
    }

    @Test fun imeRestoreUsesLivePositionUnlessSettingsExplicitlyChangedIt() {
        val liveBeforeIme = 18 to 620
        val explicitSettingsPosition = 330 to 150

        assertEquals(liveBeforeIme, BallGeometry.positionAfterIme(liveBeforeIme, null))
        assertEquals(explicitSettingsPosition, BallGeometry.positionAfterIme(liveBeforeIme, explicitSettingsPosition))
    }

    @Test fun imeAvoidanceOnlyMovesAnOverlappingBallAboveKeyboard() {
        assertEquals(20 to 352, BallGeometry.visualPositionAvoidingIme(20, 500, 40, 400, 24, 760, 8))
        assertEquals(20 to 340, BallGeometry.visualPositionAvoidingIme(20, 340, 40, 400, 24, 760, 8))
        assertEquals(20 to 24, BallGeometry.visualPositionAvoidingIme(20, 500, 40, 30, 24, 760, 8))
    }

    @Test fun resizePreservesCenterAndNearestEdgeAnchor() {
        assertEquals(112 to 212, BallGeometry.resizedVisualPosition(100, 200, 60, 36, 0, 0, 400, 800, 12))
        assertEquals(0 to 212, BallGeometry.resizedVisualPosition(2, 200, 60, 36, 0, 0, 400, 800, 12))
        assertEquals(364 to 212, BallGeometry.resizedVisualPosition(338, 200, 60, 36, 0, 0, 400, 800, 12))
    }
}
