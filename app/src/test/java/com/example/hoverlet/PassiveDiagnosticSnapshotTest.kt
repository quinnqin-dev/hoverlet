package com.example.hoverlet

import com.example.hoverlet.diagnostics.*
import org.junit.Assert.*
import org.junit.Test

class PassiveDiagnosticSnapshotTest {
    @Test fun mapsEveryStateToExpectedTone() {
        assertEquals(DiagnosticTone.GREEN, PassiveDiagnosticSnapshot.tone(PassiveDiagnosticState.SUCCESS))
        assertEquals(DiagnosticTone.YELLOW, PassiveDiagnosticSnapshot.tone(PassiveDiagnosticState.WARNING))
        assertEquals(DiagnosticTone.RED, PassiveDiagnosticSnapshot.tone(PassiveDiagnosticState.FAILURE))
        assertEquals(DiagnosticTone.GRAY, PassiveDiagnosticSnapshot.tone(PassiveDiagnosticState.NOT_DETECTED))
        assertEquals(DiagnosticTone.GRAY, PassiveDiagnosticSnapshot.tone(PassiveDiagnosticState.NOT_APPLICABLE))
    }

    @Test fun reportContainsOnlyClosedVocabularyAndSeparatesConfigurationFromVerification() {
        val s = PassiveDiagnosticSnapshot(listOf(PassiveStageObservation(DiagnosticStage.AI_SERVICE, PassiveDiagnosticState.WARNING, DiagnosticReason.AI_NOT_RUN, DiagnosticReason.AI_NOT_RUN, "WeChat", 42)), true)
        val report = s.sanitizedReport()
        assertTrue(report.contains("AI configured: yes")); assertTrue(report.contains("AI verified: not detected"))
        assertFalse(report.contains("secret")); assertTrue(report.contains("app=WeChat"))
        val redacted = PassiveDiagnosticSnapshot(listOf(PassiveStageObservation(DiagnosticStage.APP_WINDOW_RECOGNITION, PassiveDiagnosticState.SUCCESS, DiagnosticReason.EDITOR_FOUND, appName = "Private application")), false).sanitizedReport()
        assertTrue(redacted.contains("app=unknown"))
    }

    @Test fun missingCachedInputAndContentStayNotDetected() {
        val report = DiagnosticReport(
            startedAtMillis = 10,
            endedAtMillis = 20,
            windowAvailable = true,
            androidSdk = 35,
            deviceModel = "unknown",
        )
        val snapshot = PassiveDiagnosticSnapshot.fromReports(listOf(report), serviceConnected = true, aiConfigured = true)
        assertEquals(PassiveDiagnosticState.NOT_DETECTED, snapshot.observation(DiagnosticStage.INPUT_RECOGNITION)?.state)
        assertEquals(PassiveDiagnosticState.NOT_DETECTED, snapshot.observation(DiagnosticStage.CONTENT_RECOGNITION)?.state)
        assertEquals(PassiveDiagnosticState.WARNING, snapshot.observation(DiagnosticStage.AI_SERVICE)?.state)
        assertTrue(snapshot.sanitizedReport().contains("input: NOT_DETECTED"))
    }

    @Test fun cachedFailureDoesNotBecomeUntestedAndAiSuccessRemainsHistorical() {
        val report = DiagnosticReport(
            startedAtMillis = 10,
            endedAtMillis = 20,
            windowAvailable = true,
            androidSdk = 35,
            deviceModel = "unknown",
            events = listOf(
                DiagnosticEvent(12, DiagnosticKind.SCENE_RESULT, DiagnosticReason.NO_EDITOR, stage = DiagnosticStage.INPUT_RECOGNITION, state = DiagnosticStageState.FAILURE),
                DiagnosticEvent(13, DiagnosticKind.AI_RESULT, DiagnosticReason.AI_SUCCEEDED, stage = DiagnosticStage.AI_SERVICE, state = DiagnosticStageState.SUCCESS),
            ),
        )
        val snapshot = PassiveDiagnosticSnapshot.fromReports(listOf(report), serviceConnected = true, aiConfigured = true)
        assertEquals(PassiveDiagnosticState.FAILURE, snapshot.observation(DiagnosticStage.INPUT_RECOGNITION)?.state)
        assertEquals(13L, snapshot.aiVerifiedAtMillis)
    }

    @Test fun missingStagesAreExplicitAndDuplicateStageRejected() {
        assertTrue(PassiveDiagnosticSnapshot.empty().sanitizedReport().contains("accessibility_service: NOT_DETECTED"))
        try {
            PassiveDiagnosticSnapshot(listOf(PassiveStageObservation(DiagnosticStage.INPUT_RECOGNITION, PassiveDiagnosticState.SUCCESS, DiagnosticReason.EDITOR_FOUND), PassiveStageObservation(DiagnosticStage.INPUT_RECOGNITION, PassiveDiagnosticState.FAILURE, DiagnosticReason.NO_EDITOR)), false)
            fail("duplicate stage accepted")
        } catch (_: IllegalArgumentException) { }
    }
}
