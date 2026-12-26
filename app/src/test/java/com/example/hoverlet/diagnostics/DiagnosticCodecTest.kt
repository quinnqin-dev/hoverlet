package com.example.hoverlet.diagnostics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.json.JSONObject

class DiagnosticCodecTest {
    @Test
    fun reportRoundTripsWithOnlyAllowlistedMetadata() {
        val original = DiagnosticReport(
            packageName = "com.example.chat",
            appName = "ChatGPT",
            appVersion = "1.2.3",
            appChannel = InstallChannel.GOOGLE_PLAY,
            systemLanguage = "zh-Hans",
            androidSdk = 37,
            deviceModel = "Xiaomi 15",
            serviceAvailable = true,
            windowAvailable = true,
            nodeCount = 512,
            maxDepth = 61,
            textNodeCount = 23,
            provider = ProviderKind.OPENROUTER,
            status = DiagnosticStatus.SUCCEEDED,
            reason = DiagnosticReason.NONE,
            endedAtMillis = 456L,
            events = listOf(DiagnosticEvent(123L, DiagnosticKind.AI_RESULT, DiagnosticReason.AI_SUCCEEDED, 250L)),
        )
        val decoded = DiagnosticCodec.decode(DiagnosticCodec.encode(original))
        assertNotNull(decoded)
        assertEquals(original, decoded)
    }

    @Test
    fun encoderDropsUnrecognizedOrSensitiveFields() {
        val serialized = DiagnosticCodec.encode(
            DiagnosticReport(
                packageName = "https://private.example/path?key=secret",
                appName = "private chat title",
                appVersion = "key=sk-private",
                systemLanguage = "locale=private",
                androidSdk = 37,
                deviceModel = "contains/key",
            ),
        )
        assertFalse(serialized.contains("private chat title"))
        assertFalse(serialized.contains("secret"))
        assertFalse(serialized.contains("sk-private"))
        assertFalse(serialized.contains("https://"))
        assertFalse(serialized.contains("locale=private"))
        assertTrue(serialized.contains("\"device\":\"unknown\""))
    }

    @Test
    fun typedStagesRoundTripAndClampSafeStructureMetadata() {
        val events = DiagnosticStageState.entries.mapIndexed { index, state ->
            DiagnosticEvent(index.toLong(), DiagnosticKind.SCENE_RESULT, DiagnosticReason.NONE, stage = DiagnosticStage.INPUT_RECOGNITION, state = state, nodeCount = 999_999)
        }
        val decoded = DiagnosticCodec.decode(DiagnosticCodec.encode(DiagnosticReport(androidSdk = 37, deviceModel = "Xiaomi 15", events = events)))
        assertNotNull(decoded)
        assertEquals(DiagnosticStageState.entries.toList(), decoded!!.events.mapNotNull { it.state })
        assertEquals(100_000, decoded.events.first().nodeCount)
    }

    @Test
    fun versionOneReportRemainsReadableWithoutInventingStageState() {
        val current = JSONObject(DiagnosticCodec.encode(DiagnosticReport(androidSdk = 37, deviceModel = "Xiaomi 15", events = listOf(DiagnosticEvent(123, DiagnosticKind.AI_RESULT, DiagnosticReason.AI_SUCCEEDED)))))
        current.put("v", 1)
        listOf("editables", "scanMs", "termination", "windowResult", "hoverletVersion", "androidVersion").forEach(current::remove)
        val legacyEvents = current.getJSONArray("events")
        val legacyEvent = legacyEvents.getJSONObject(0)
        listOf("stage", "state", "nodes", "depth", "textNodes", "editables", "termination").forEach(legacyEvent::remove)
        val decoded = DiagnosticCodec.decode(current.toString())
        assertNotNull(decoded)
        assertNull(decoded!!.events.single().stage)
        assertNull(decoded.events.single().state)
    }

    @Test
    fun replyFailureReasonsRoundTripWithoutCapturingChatText() {
        val report = DiagnosticReport(
            androidSdk = 37,
            deviceModel = "Xiaomi 15",
            status = DiagnosticStatus.FAILED,
            reason = DiagnosticReason.REPLY_TARGET_UNRESOLVED,
            events = listOf(
                DiagnosticEvent(
                    atMillis = 123,
                    kind = DiagnosticKind.SCENE_RESULT,
                    reason = DiagnosticReason.NO_ACCESSIBLE_CHAT_TEXT,
                    stage = DiagnosticStage.CONTENT_RECOGNITION,
                    state = DiagnosticStageState.FAILURE,
                    nodeCount = 0,
                    maxDepth = 0,
                    textNodeCount = 0,
                ),
            ),
        )
        val decoded = DiagnosticCodec.decode(DiagnosticCodec.encode(report))
        assertNotNull(decoded)
        assertEquals(DiagnosticReason.REPLY_TARGET_UNRESOLVED, decoded!!.reason)
        assertEquals(DiagnosticReason.NO_ACCESSIBLE_CHAT_TEXT, decoded.events.single().reason)
        assertEquals(0, decoded.events.single().textNodeCount)
    }

    @Test
    fun reportBoundsValuesAndRepairsInvalidId() {
        val report = DiagnosticCodec.sanitize(
            DiagnosticReport(
                id = "not-a-uuid",
                androidSdk = 999,
                deviceModel = "contains/key",
            ),
        )
        assertEquals(100, report.androidSdk)
        assertEquals("unknown", report.deviceModel)
        assertTrue(runCatching { java.util.UUID.fromString(report.id) }.isSuccess)
    }

    @Test
    fun versionThreeScanFieldsRoundTripAndOldVersionsRemainReadable() {
        val original = DiagnosticReport(
            androidSdk = 37,
            androidVersion = "15",
            deviceModel = "Xiaomi 15",
            hoverletVersion = "1.0",
            windowResult = "RESOLVED",
            termination = "COMPLETED",
            nodeCount = 410,
            maxDepth = 74,
            textNodeCount = 52,
            editableNodeCount = 3,
            scanDurationMillis = 42L,
            events = listOf(
                DiagnosticEvent(
                    123L, DiagnosticKind.SCENE_RESULT, DiagnosticReason.NO_TEXT_NODES,
                    stage = DiagnosticStage.CONTENT_RECOGNITION, state = DiagnosticStageState.FAILURE,
                    nodeCount = 410, maxDepth = 74, textNodeCount = 0, editableNodeCount = 2, termination = "NODE_LIMIT",
                ),
            ),
        )
        val decoded = DiagnosticCodec.decode(DiagnosticCodec.encode(original))
        assertNotNull(decoded)
        assertEquals(original, decoded)

        val v2 = JSONObject(DiagnosticCodec.encode(original))
        v2.put("v", 2)
        listOf("editables", "scanMs", "termination", "windowResult", "hoverletVersion", "androidVersion").forEach(v2::remove)
        val legacyEvent = v2.getJSONArray("events").getJSONObject(0)
        listOf("editables", "termination").forEach(legacyEvent::remove)
        val decodedV2 = DiagnosticCodec.decode(v2.toString())
        assertNotNull(decodedV2)
        assertNull(decodedV2!!.editableNodeCount)
        assertNull(decodedV2.events.single().termination)
    }

    @Test
    fun decoderRejectsUnknownOrExtraFields() {
        val encoded = DiagnosticCodec.encode(DiagnosticReport(androidSdk = 37, deviceModel = "Xiaomi 15"))
        assertNull(DiagnosticCodec.decode(encoded.dropLast(1) + ",\"unexpected\":true}"))
    }
}
