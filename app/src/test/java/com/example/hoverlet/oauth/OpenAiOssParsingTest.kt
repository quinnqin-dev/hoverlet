package com.example.hoverlet.oauth

import com.example.hoverlet.ai.ChatCompletionRequest
import com.example.hoverlet.ai.TypedApiException
import com.example.hoverlet.ai.oauth.FakeOssCredentialStorage
import com.example.hoverlet.ai.oauth.OpenAiOssApi
import com.example.hoverlet.ai.oauth.OpenAiOssCredentialStore
import com.example.hoverlet.ai.oauth.OpenAiOssOAuth
import com.example.hoverlet.ai.oauth.OpenAiOssSessionMetadata
import com.example.hoverlet.ai.oauth.OpenAiOssSubscriptionClient
import com.example.hoverlet.ai.provider.ApiErrorKind
import com.example.hoverlet.ai.provider.ProviderId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

/** Regression tests for Responses SSE/error parsing and subscription session binding metadata. */
class OpenAiOssParsingTest {
    private val profile = "default"
    private val now = 1_700_000_000_000L

    private fun sse(vararg events: String): String = events.joinToString("\n\n") { "data: $it" } + "\n\n"

    @Test fun parseSseAcceptsOutputTextDoneAndCompletedOutputFallback() {
        val api = OpenAiOssApi(transport = NoopTransport)
        val fromDone = sse(
            """{"type":"response.output_text.done","text":"Done text"}""",
            """{"type":"response.completed","response":{"status":"completed","output":[{"type":"message","content":[{"type":"output_text","text":"Final from completed"}]}]}}""",
        )
        assertEquals("Final from completed", api.parseResponsesSse(fromDone))
        val deltas = sse(
            """{"type":"response.output_text.delta","delta":"Hi "}""",
            """{"type":"response.output_text.delta","delta":"there"}""",
            """{"type":"response.completed","response":{"status":"completed"}}""",
        )
        assertEquals("Hi there", api.parseResponsesSse(deltas))
    }

    @Test fun parseSseClassifiesRefusalContentFilterIncompleteAndMissingCompleted() {
        val api = OpenAiOssApi(transport = NoopTransport)
        val cases = listOf(
            sse("""{"type":"response.refusal.delta","delta":"I can't"}""", """{"type":"response.completed","response":{"status":"completed"}}""") to "refusal",
            sse("""{"type":"response.incomplete","response":{"incomplete_details":{"reason":"max_output_tokens"}}}""") to "max_output_tokens",
            sse("""{"type":"response.incomplete","response":{"incomplete_details":{"reason":"content_filter"}}}""") to "content_filter",
            sse("""{"type":"response.output_text.delta","delta":"partial"}""") to null,
            sse("""{"type":"response.completed","response":{"status":"completed"}}""") to "empty_response",
        )
        for ((raw, expectedCode) in cases) {
            val error = runCatching { api.parseResponsesSse(raw) }.exceptionOrNull()
            assertTrue("Expected OpenAiOssHttpException for $raw, got $error", error is OpenAiOssApi.OpenAiOssHttpException)
            val http = error as OpenAiOssApi.OpenAiOssHttpException
            assertEquals("Unexpected code for $raw", expectedCode, http.errorCode)
            assertEquals(200, http.status)
        }
    }

    @Test fun parseSseTreatsPlainJson200ErrorEnvelopeAsProviderError() {
        val api = OpenAiOssApi(transport = NoopTransport)
        val quota = runCatching { api.parseResponsesSse("""{"error":{"code":"insufficient_quota","message":"no quota"}}""") }.exceptionOrNull()
        assertTrue(quota is OpenAiOssApi.OpenAiOssHttpException)
        assertEquals("insufficient_quota", (quota as OpenAiOssApi.OpenAiOssHttpException).errorCode)
        val notStream = runCatching { api.parseResponsesSse("""{"result":"ok"}""") }.exceptionOrNull()
        assertTrue(notStream is OpenAiOssApi.OpenAiOssHttpException)
    }

    @Test fun parseSseCompletedWithContentFilterStatusIsFailure() {
        val api = OpenAiOssApi(transport = NoopTransport)
        val raw = sse("""{"type":"response.completed","response":{"status":"incomplete","incomplete_details":{"reason":"content_filter"}}}""")
        val error = runCatching { api.parseResponsesSse(raw) }.exceptionOrNull()
        assertEquals("content_filter", (error as OpenAiOssApi.OpenAiOssHttpException).errorCode)
    }

    @Test fun subscriptionClientMapsProviderStreamErrorsToSpecificKinds() = runBlocking {
        val cases = listOf(
            Triple(200, "content_filter", ApiErrorKind.CONTENT_FILTER),
            Triple(200, "response_incomplete", ApiErrorKind.TRUNCATED),
            Triple(200, "response_failed", ApiErrorKind.PROVIDER_ERROR),
            Triple(200, "invalid_request_error", ApiErrorKind.PROVIDER_ERROR),
            Triple(400, "context_length_exceeded", ApiErrorKind.PROVIDER_ERROR),
            Triple(200, "empty_response", ApiErrorKind.PROVIDER_ERROR),
        )
        for ((status, code, expected) in cases) {
            var handler = Harness()
            handler.seedTokens()
            val body = when (status) {
                200 -> sse("""{"type":"response.failed","response":{"error":{"code":"$code"}}}""")
                else -> """{"error":{"code":"$code","message":"m"}}"""
            }
            handler.transport.responsesHandler = { OpenAiOssApi.StreamResult(status, body) }
            val error = runCatching { handler.client().complete(request()) }.exceptionOrNull()
            assertTrue("Expected TypedApiException for $status/$code, got $error", error is TypedApiException)
            assertEquals("Unexpected kind for $status/$code", expected, (error as TypedApiException).kind)
        }
    }

    @Test fun subscriptionTestRequestCarriesBoundedOutputCapButNormalRequestDoesNot() = runBlocking {
        val harness = Harness()
        harness.seedTokens()
        harness.transport.responsesHandler = { OpenAiOssApi.StreamResult(200, sse("""{"type":"response.output_text.delta","delta":"OK"}""", """{"type":"response.completed"}""")) }
        harness.client().complete(request())
        val normalBody = JSONObject(harness.transport.jsonCalls.last().second.first)
        assertFalse(normalBody.has("max_output_tokens"))

        harness.client().complete(
            ChatCompletionRequest(
                endpoint = "https://api.openai.com/v1",
                apiKey = "",
                model = "gpt-test",
                systemPrompt = "",
                userContent = "Reply with OK.",
                timeoutSeconds = 15,
                providerId = ProviderId.OPENAI,
                maxOutputTokens = 512,
            ),
        )
        val testBody = JSONObject(harness.transport.jsonCalls.last().second.first)
        assertEquals(512, testBody.getInt("max_output_tokens"))
        assertFalse(testBody.has("instructions"))
    }

    @Test fun sessionMetadataPersistsOpaqueCredentialVersionAndFallsBackToLegacyTimestamp() {
        val storage = FakeOssCredentialStorage()
        val store = OpenAiOssCredentialStore(storage)
        val metadata = OpenAiOssSessionMetadata(
            hostId = "urn:uuid:11111111-1111-4111-8111-111111111111",
            connectedAtMillis = now,
            credentialVersion = "version-123",
        )
        store.saveSession(profile, metadata)
        assertEquals("version-123", store.readMetadata(profile).credentialVersion)
        assertEquals("version-123", store.readMetadata(profile).effectiveCredentialVersion())

        // Refreshing must preserve the version rather than rotate it.
        store.saveSession(profile, store.readMetadata(profile).copy(accessExpiresAtMillis = now + 1000L))
        assertEquals("version-123", store.readMetadata(profile).effectiveCredentialVersion())

        // Legacy metadata without a version still yields a stable non-secret identifier.
        val legacy = OpenAiOssSessionMetadata(hostId = metadata.hostId, connectedAtMillis = now)
        assertEquals("legacy-$now", legacy.effectiveCredentialVersion())
        assertNotNull(legacy.effectiveCredentialVersion())
    }

    private fun request() = ChatCompletionRequest(
        endpoint = "https://api.openai.com/v1",
        apiKey = "",
        model = "gpt-test",
        systemPrompt = "Be brief.",
        userContent = "Hello",
        timeoutSeconds = 45,
        providerId = ProviderId.OPENAI,
    )

    private object NoopTransport : OpenAiOssApi.Transport {
        override fun get(url: String, headers: Map<String, String>, timeoutSeconds: Int): OpenAiOssApi.HttpResult = throw IOException("unexpected")
        override fun postForm(url: String, form: String, headers: Map<String, String>, timeoutSeconds: Int): OpenAiOssApi.HttpResult = throw IOException("unexpected")
        override fun postJsonStream(url: String, json: String, headers: Map<String, String>, timeoutSeconds: Int): OpenAiOssApi.StreamResult = throw IOException("unexpected")
    }

    private inner class Harness {
        val transport = Transport()
        private val tokens = mutableMapOf<String, OpenAiOssOAuth.TokenResponse>()
        private val metadata = mutableMapOf<String, OpenAiOssSessionMetadata>()
        val store = object : com.example.hoverlet.ai.oauth.OpenAiOssStore {
            override fun getOrCreateHostId(profileId: String): String = "urn:uuid:11111111-1111-4111-8111-111111111111"
            override fun readMetadata(profileId: String): OpenAiOssSessionMetadata = metadata[profileId] ?: OpenAiOssSessionMetadata(hostId = "")
            override fun saveSession(profileId: String, metadata: OpenAiOssSessionMetadata) { this@Harness.metadata[profileId] = metadata }
            override fun saveTokens(profileId: String, tokens: OpenAiOssOAuth.TokenResponse) { this@Harness.tokens[profileId] = tokens }
            override fun readAccessToken(profileId: String): String? = tokens[profileId]?.accessToken
            override fun readRefreshToken(profileId: String): String? = tokens[profileId]?.refreshToken
            override fun readIdToken(profileId: String): String? = tokens[profileId]?.idToken
            override fun hasTokens(profileId: String): Boolean = tokens[profileId] != null
            override fun clearCredentials(profileId: String) { tokens.remove(profileId) }
            override fun clearSession(profileId: String) { tokens.remove(profileId); metadata.remove(profileId) }
        }

        fun seedTokens() {
            tokens[profile] = OpenAiOssOAuth.TokenResponse(
                accessToken = "synthetic-access",
                refreshToken = "synthetic-refresh",
                idToken = "synthetic-id",
                tokenType = "Bearer",
                expiresIn = 3600,
                scope = "chatgpt.tokens.use.direct resource.invoke offline_access",
                earliestRefreshAt = null,
            )
            metadata[profile] = OpenAiOssSessionMetadata(
                hostId = "urn:uuid:11111111-1111-4111-8111-111111111111",
                issuedClientId = "oaiapp_issued",
                grantedScopes = listOf("chatgpt.tokens.use.direct", "resource.invoke", "offline_access"),
                connectedAtMillis = now,
                accessExpiresAtMillis = now + 3_600_000L,
            )
        }

        fun client() = OpenAiOssSubscriptionClient(
            store = store,
            api = OpenAiOssApi(transport),
            ioDispatcher = Dispatchers.Unconfined,
            clockMillis = { now },
            profileId = profile,
        )
    }

    private class Transport : OpenAiOssApi.Transport {
        val jsonCalls = mutableListOf<Pair<String, Pair<String, Map<String, String>>>>()
        var responsesHandler: (String) -> OpenAiOssApi.StreamResult = { OpenAiOssApi.StreamResult(200, "") }
        override fun get(url: String, headers: Map<String, String>, timeoutSeconds: Int): OpenAiOssApi.HttpResult = throw IOException("unexpected GET")
        override fun postForm(url: String, form: String, headers: Map<String, String>, timeoutSeconds: Int): OpenAiOssApi.HttpResult = throw IOException("unexpected POST")
        override fun postJsonStream(url: String, json: String, headers: Map<String, String>, timeoutSeconds: Int): OpenAiOssApi.StreamResult {
            jsonCalls += url to (json to headers)
            return responsesHandler(json)
        }
    }
}
