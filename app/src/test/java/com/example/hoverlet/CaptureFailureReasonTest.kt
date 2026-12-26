package com.example.hoverlet

import com.example.hoverlet.accessibility.CaptureFailureReason
import com.example.hoverlet.accessibility.ScanTermination
import org.junit.Assert.assertEquals
import org.junit.Test

class CaptureFailureReasonTest {
    @Test fun mapsEveryTerminationToExplicitFailureReason() {
        assertEquals(CaptureFailureReason.ROOT_UNAVAILABLE, CaptureFailureReason.fromTermination(ScanTermination.ROOT_UNAVAILABLE))
        assertEquals(CaptureFailureReason.DEPTH_LIMIT, CaptureFailureReason.fromTermination(ScanTermination.DEPTH_LIMIT))
        assertEquals(CaptureFailureReason.NODE_LIMIT, CaptureFailureReason.fromTermination(ScanTermination.NODE_LIMIT))
        assertEquals(CaptureFailureReason.TIME_BUDGET, CaptureFailureReason.fromTermination(ScanTermination.HARD_BUDGET))
        assertEquals(CaptureFailureReason.TIME_BUDGET, CaptureFailureReason.fromTermination(ScanTermination.SOFT_BUDGET))
        assertEquals(CaptureFailureReason.CANCELLED, CaptureFailureReason.fromTermination(ScanTermination.CANCELLED))
        assertEquals(CaptureFailureReason.WINDOW_CHANGED, CaptureFailureReason.fromTermination(ScanTermination.WINDOW_CHANGED))
        assertEquals(null, CaptureFailureReason.fromTermination(ScanTermination.COMPLETED))
    }
}
