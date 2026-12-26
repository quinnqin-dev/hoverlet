package com.example.hoverlet.oauth

import com.example.hoverlet.ai.ChatCompletionRequest
import com.example.hoverlet.ai.TypedApiException
import com.example.hoverlet.ai.oauth.OpenAiOssApi
import com.example.hoverlet.ai.oauth.OpenAiOssOAuth
import com.example.hoverlet.ai.oauth.OpenAiOssSessionMetadata
import com.example.hoverlet.ai.oauth.OpenAiOssStore
import com.example.hoverlet.ai.oauth.OpenAiOssSubscriptionClient
import com.example.hoverlet.ai.provider.ApiErrorKind
import com.example.hoverlet.ai.provider.ProviderId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.URLDecoder
import java.util.concurrent.CopyOnWriteArrayList

class OpenAiOssSubscriptionClientTest {
    private val profile = "default"
    private val now = 1_700_000_000_000L
    private val farFuture = now + 3_600_000L

    @Test fun completeSendsResponsesRequestWithoutOptionalSamplingFieldsAndParsesSseDeltas() = runBlocking {
        val h = Harness()
        h.seedTokens()
        h.transport.responsesHandler = {
            OpenAiOssApi.StreamResult(
                200,
                buildString {
                    append("data: {\"type\":\"response.created\"}\n\n")
                    append("data: {\"type\":\"response.output_text.delta\",\"delta\":\"Hel\"}\n\n")
                    append("data: {\"type\":\"response.output_text.delta\",\"delta\":\"lo\"}\n\n")
                    append("data: {\"type\":\"response.completed\"}\n\n")
                    append("data: [DONE]\n\n")
                },
            )
        }

        val result = h.client().complete(
            ChatCompletionRequest(
                endpoint = "https://api.openai.com/v1",
                apiKey = "",
                model = "gpt-test",
                systemPrompt = "Be brief.",
                userContent = "Hello there",
                timeoutSeconds = 45,
                providerId = ProviderId.OPENAI,
            ),
        )

        assertEquals("Hello", result)
        assertEquals(1, h.transport.jsonCalls.size)
        val call = h.transport.jsonCalls.single()
        assertEquals("${OpenAiOssOAuth.RESOURCE}/responses", call.url)
        assertEquals("Bearer synthetic-access-token", call.headers["Authorization"])
        assertEquals("application/json", call.headers["Content-Type"])
        assertEquals("text/event-stream", call.headers["Accept"])
        assertEquals(45, call.timeoutSeconds)

        val body = JSONObject(call.body)
        assertEquals("gpt-test", body.getString("model"))
        assertEquals("Be brief.", body.getString("instructions"))
        assertEquals(false, body.getBoolean("store"))
        assertEquals(true, body.getBoolean("stream"))
        val input = body.getJSONArray("input")
        assertEquals(1, input.length())
        assertEquals("user", input.getJSONObject(0).getString("role"))
        assertEquals("Hello there", input.getJSONObject(0).getString("content"))
        for (forbidden in listOf("temperature", "max_output_tokens", "top_p", "truncation", "metadata")) {
            assertFalse("Responses body must not include $forbidden", body.has(forbidden))
        }
        assertFalse("No refresh should happen for a fresh token", h.transport.forms.isNotEmpty())
    }

    @Test fun proactiveRefreshWithinWindowRotatesTokensAndUsesNewAccessToken() = runBlocking {
        val h = Harness()
        h.seedTokens(accessExpiresAtMillis = now + 60_000L) // inside 120s proactive window
        h.transport.refreshHandler = {
            OpenAiOssApi.HttpResult(
                200,
                """{"access_token":"synthetic-rotated-access","refresh_token":"synthetic-rotated-refresh","id_token":"synthetic-rotated-id","expires_in":3600,"scope":"chatgpt.tokens.use.direct resource.invoke offline_access"}""",
            )
        }

        val result = h.client().complete(openAiRequest())

        assertEquals("OK", result)
        val refreshForm = h.transport.forms.single()
        assertEquals(OpenAiOssOAuth.TOKEN_ENDPOINT, refreshForm.url)
        val params = parseForm(refreshForm.form)
        assertEquals("refresh_token", params["grant_type"])
        assertEquals("oaiapp_issued", params["client_id"])
        assertEquals("synthetic-refresh-token", params["refresh_token"])
        assertEquals(OpenAiOssOAuth.RESOURCE, params["resource"])

        assertEquals("synthetic-rotated-access", h.store.readAccessToken(profile))
        assertEquals("synthetic-rotated-refresh", h.store.readRefreshToken(profile))
        assertEquals("synthetic-rotated-id", h.store.readIdToken(profile))
        val metadata = h.store.readMetadata(profile)
        assertEquals(now + 3_600_000L, metadata.accessExpiresAtMillis)
        assertEquals("oaiapp_issued", metadata.issuedClientId)
        assertEquals("user@example.test", metadata.accountEmail)
        assertTrue(metadata.grantedScopes.contains("resource.invoke"))

        val responsesCall = h.transport.jsonCalls.single()
        assertEquals("Bearer synthetic-rotated-access", responsesCall.headers["Authorization"])
    }

    @Test fun reactive401RefreshesOnceRetriesWithNewTokenAndSecond401MapsToAuthentication() = runBlocking {
        val h = Harness()
        h.seedTokens() // fresh token, so the first 401 is reactive
        var responsesCalls = 0
        h.transport.responsesHandler = {
            responsesCalls += 1
            if (responsesCalls == 1) {
                OpenAiOssApi.StreamResult(401, """{"error":{"code":"invalid_api_key","message":"bad token"}}""")
            } else {
                sseOk("Recovered")
            }
        }
        h.transport.refreshHandler = {
            OpenAiOssApi.HttpResult(
                200,
                """{"access_token":"synthetic-refreshed-access","refresh_token":"synthetic-refreshed-refresh","expires_in":3600,"scope":"chatgpt.tokens.use.direct resource.invoke offline_access"}""",
            )
        }

        val result = h.client().complete(openAiRequest())

        assertEquals("Recovered", result)
        assertEquals(1, h.transport.forms.size)
        assertEquals(2, h.transport.jsonCalls.size)
        assertEquals("Bearer synthetic-access-token", h.transport.jsonCalls[0].headers["Authorization"])
        assertEquals("Bearer synthetic-refreshed-access", h.transport.jsonCalls[1].headers["Authorization"])
        assertEquals("synthetic-refreshed-access", h.store.readAccessToken(profile))

        // Second 401 on the retry must not refresh again and maps to AUTHENTICATION.
        val second = Harness()
        second.seedTokens()
        second.transport.responsesHandler = {
            OpenAiOssApi.StreamResult(401, """{"error":{"code":"chatpass_v2_scope_not_authorized","message":"denied"}}""")
        }
        second.transport.refreshHandler = {
            OpenAiOssApi.HttpResult(
                200,
                """{"access_token":"synthetic-refreshed-access","refresh_token":"synthetic-refreshed-refresh","expires_in":3600,"scope":"chatgpt.tokens.use.direct resource.invoke offline_access"}""",
            )
        }
        val error = runCatching { second.client().complete(openAiRequest()) }.exceptionOrNull()
        assertTrue(error is TypedApiException)
        assertEquals(ApiErrorKind.AUTHENTICATION, (error as TypedApiException).kind)
        assertEquals(1, second.transport.forms.size)
        assertEquals(2, second.transport.jsonCalls.size)
    }

    @Test fun terminalRefreshErrorClearsCredentialsButKeepsMetadataAndFailsComplete() = runBlocking {
        val h = Harness()
        h.seedTokens(accessExpiresAtMillis = now - 1_000L) // expires proactively
        h.transport.refreshHandler = {
            OpenAiOssApi.HttpResult(400, """{"error":{"code":"invalid_grant","message":"refresh token revoked"}}""")
        }

        val error = runCatching { h.client().complete(openAiRequest()) }.exceptionOrNull()

        assertTrue(error is TypedApiException)
        assertEquals(ApiErrorKind.AUTHENTICATION, (error as TypedApiException).kind)
        assertNull(h.store.readAccessToken(profile))
        assertNull(h.store.readRefreshToken(profile))
        assertNull(h.store.readIdToken(profile))
        assertFalse(h.store.hasTokens(profile))
        assertFalse("No responses call should be made after terminal refresh failure", h.transport.jsonCalls.isNotEmpty())
        val metadata = h.store.readMetadata(profile)
        assertEquals("urn:uuid:11111111-1111-4111-8111-111111111111", metadata.hostId)
        assertEquals("oaiapp_issued", metadata.issuedClientId)
        assertEquals("user@example.test", metadata.accountEmail)
    }

    @Test fun mapsOssErrorCodesAndStatusesToApiErrorKinds() = runBlocking {
        val cases = listOf(
            Triple(403, "subscription_sharing_usage_limit_exceeded", ApiErrorKind.QUOTA),
            Triple(403, "chatpass_v2_scope_not_authorized", ApiErrorKind.AUTHENTICATION),
            Triple(400, "subscription_sharing_unsupported_capability", ApiErrorKind.CONFIGURATION),
            Triple(404, null, ApiErrorKind.MODEL_UNAVAILABLE),
            Triple(429, null, ApiErrorKind.RATE_LIMIT),
            Triple(503, null, ApiErrorKind.SERVICE_UNAVAILABLE),
        )
        for ((status, code, expected) in cases) {
            val h = Harness()
            h.seedTokens()
            val body = if (code != null) {
                """{"error":{"code":"$code","message":"mapped $code"}}"""
            } else {
                """{"error":{"message":"http $status"}}"""
            }
            h.transport.responsesHandler = { OpenAiOssApi.StreamResult(status, body) }
            val error = runCatching { h.client().complete(openAiRequest()) }.exceptionOrNull()
            assertTrue("Expected TypedApiException for $status/$code, got $error", error is TypedApiException)
            assertEquals("Unexpected kind for $status/$code", expected, (error as TypedApiException).kind)
            assertTrue("HTTP error must not trigger refresh for $status/$code", h.transport.forms.isEmpty())
        }

        val io = Harness()
        io.seedTokens()
        io.transport.responsesError = IOException("synthetic socket failure")
        val networkError = runCatching { io.client().complete(openAiRequest()) }.exceptionOrNull()
        assertTrue(networkError is TypedApiException)
        assertEquals(ApiErrorKind.NETWORK, (networkError as TypedApiException).kind)
    }

    @Test fun revokeAndClearPostsRevokeFormAndClearsSessionEvenWhenRevokeThrows() = runBlocking {
        val h = Harness()
        h.seedTokens()
        h.client().revokeAndClear()

        val revoke = h.transport.forms.single()
        assertEquals(OpenAiOssOAuth.REVOKE_ENDPOINT, revoke.url)
        val params = parseForm(revoke.form)
        assertEquals("synthetic-refresh-token", params["token"])
        assertEquals("refresh_token", params["token_type_hint"])
        assertEquals("oaiapp_issued", params["client_id"])
        assertEquals("application/x-www-form-urlencoded", revoke.headers["Content-Type"])
        assertFalse(h.store.hasTokens(profile))
        assertNull(h.store.readAccessToken(profile))
        assertNull(h.store.readRefreshToken(profile))
        assertNull(h.store.readIdToken(profile))
        assertEquals(OpenAiOssSessionMetadata(hostId = ""), h.store.readMetadata(profile))

        val throwing = Harness()
        throwing.seedTokens()
        throwing.transport.formError = IOException("synthetic revoke failure")
        throwing.client().revokeAndClear()
        assertEquals(OpenAiOssOAuth.REVOKE_ENDPOINT, throwing.transport.forms.single().url)
        assertFalse(throwing.store.hasTokens(profile))
        assertNull(throwing.store.readAccessToken(profile))
        assertEquals(OpenAiOssSessionMetadata(hostId = ""), throwing.store.readMetadata(profile))
    }

    @Test fun missingAccessTokenWithRefreshTokenRefreshesInsteadOfFailing() = runBlocking {
        val h = Harness()
        h.seedTokens()
        h.store.clearCredentials(profile)
        // Keep registration/refresh metadata but simulate an access token cleared by the OS.
        h.store.saveTokens(
            profile,
            OpenAiOssOAuth.TokenResponse(
                accessToken = "",
                refreshToken = "synthetic-refresh-token",
                idToken = null,
                tokenType = "Bearer",
                expiresIn = 3600,
                scope = "chatgpt.tokens.use.direct resource.invoke offline_access",
                earliestRefreshAt = null,
            ),
        )
        val result = h.client().complete(openAiRequest())
        assertEquals("OK", result)
        assertEquals(1, h.transport.forms.size)
        assertEquals("synthetic-refreshed-access", h.store.readAccessToken(profile))
    }

    @Test fun transientRefreshNetworkErrorOn401MapsToNetworkNotAuthentication() = runBlocking {
        val h = Harness()
        h.seedTokens()
        h.transport.responsesHandler = { OpenAiOssApi.StreamResult(401, """{"error":{"code":"invalid_api_key"}}""") }
        h.transport.formError = IOException("synthetic refresh offline")
        val error = runCatching { h.client().complete(openAiRequest()) }.exceptionOrNull()
        assertTrue(error is TypedApiException)
        assertEquals(ApiErrorKind.NETWORK, (error as TypedApiException).kind)
    }

    @Test fun isConnectedReflectsStoredTokens() {
        val h = Harness()
        val client = h.client()
        assertFalse(client.isConnected())
        h.seedTokens()
        assertTrue(client.isConnected())
    }

    @Test fun emptyModelAndNonOpenAiProviderThrowConfigurationWithoutTransportCall() = runBlocking {
        val h = Harness()
        h.seedTokens()
        val client = h.client()

        val emptyModel = runCatching {
            client.complete(openAiRequest().copy(model = "   "))
        }.exceptionOrNull()
        assertTrue(emptyModel is TypedApiException)
        assertEquals(ApiErrorKind.CONFIGURATION, (emptyModel as TypedApiException).kind)

        val wrongProvider = runCatching {
            client.complete(openAiRequest().copy(providerId = ProviderId.DEEPSEEK))
        }.exceptionOrNull()
        assertTrue(wrongProvider is TypedApiException)
        assertEquals(ApiErrorKind.CONFIGURATION, (wrongProvider as TypedApiException).kind)

        assertTrue(h.transport.jsonCalls.isEmpty())
        assertTrue(h.transport.forms.isEmpty())
        assertTrue(h.transport.gets.isEmpty())
    }

    private fun openAiRequest() = ChatCompletionRequest(
        endpoint = "https://api.openai.com/v1",
        apiKey = "",
        model = "gpt-test",
        systemPrompt = "Be brief.",
        userContent = "Hello",
        timeoutSeconds = 45,
        providerId = ProviderId.OPENAI,
    )

    private fun sseOk(text: String) = OpenAiOssApi.StreamResult(
        200,
        "data: {\"type\":\"response.output_text.delta\",\"delta\":\"$text\"}\n\ndata: {\"type\":\"response.completed\"}\n\n",
    )

    private fun parseForm(form: String): Map<String, String> =
        form.split('&').filter { it.contains('=') }.associate { pair ->
            URLDecoder.decode(pair.substringBefore('='), "UTF-8") to
                URLDecoder.decode(pair.substringAfter('='), "UTF-8")
        }

    private inner class Harness {
        val store = FakeStore()
        val transport = FakeTransport()

        fun seedTokens(
            accessToken: String = "synthetic-access-token",
            refreshToken: String? = "synthetic-refresh-token",
            idToken: String? = "synthetic-id-token",
            accessExpiresAtMillis: Long? = farFuture,
        ) {
            store.saveTokens(
                profile,
                OpenAiOssOAuth.TokenResponse(
                    accessToken = accessToken,
                    refreshToken = refreshToken,
                    idToken = idToken,
                    tokenType = "Bearer",
                    expiresIn = 3600,
                    scope = "chatgpt.tokens.use.direct resource.invoke offline_access",
                    earliestRefreshAt = null,
                ),
            )
            store.saveSession(
                profile,
                OpenAiOssSessionMetadata(
                    hostId = "urn:uuid:11111111-1111-4111-8111-111111111111",
                    issuedClientId = "oaiapp_issued",
                    accountSubject = "sub-1",
                    accountEmail = "user@example.test",
                    accountName = "Synthetic User",
                    grantedScopes = listOf("chatgpt.tokens.use.direct", "resource.invoke", "offline_access"),
                    connectedAtMillis = now - 10_000L,
                    accessExpiresAtMillis = accessExpiresAtMillis,
                ),
            )
        }

        fun client(): OpenAiOssSubscriptionClient = OpenAiOssSubscriptionClient(
            store = store,
            api = OpenAiOssApi(transport),
            ioDispatcher = Dispatchers.Unconfined,
            clockMillis = { now },
            profileId = profile,
        )
    }

    private class FakeStore : OpenAiOssStore {
        private val tokens = mutableMapOf<String, OpenAiOssOAuth.TokenResponse>()
        private val metadata = mutableMapOf<String, OpenAiOssSessionMetadata>()

        override fun getOrCreateHostId(profileId: String): String {
            val existing = readMetadata(profileId).hostId
            if (existing.isNotBlank()) return existing
            val hostId = "urn:uuid:11111111-1111-4111-8111-111111111111"
            saveSession(profileId, OpenAiOssSessionMetadata(hostId = hostId))
            return hostId
        }

        override fun readMetadata(profileId: String): OpenAiOssSessionMetadata =
            metadata[profileId] ?: OpenAiOssSessionMetadata(hostId = "")

        override fun saveSession(profileId: String, metadata: OpenAiOssSessionMetadata) {
            this.metadata[profileId] = metadata
        }

        override fun saveTokens(profileId: String, tokens: OpenAiOssOAuth.TokenResponse) {
            this.tokens[profileId] = tokens
        }

        override fun readAccessToken(profileId: String): String? = tokens[profileId]?.accessToken

        override fun readRefreshToken(profileId: String): String? = tokens[profileId]?.refreshToken

        override fun readIdToken(profileId: String): String? = tokens[profileId]?.idToken

        override fun hasTokens(profileId: String): Boolean = tokens[profileId] != null

        override fun clearCredentials(profileId: String) {
            tokens.remove(profileId)
        }

        override fun clearSession(profileId: String) {
            tokens.remove(profileId)
            metadata.remove(profileId)
        }
    }

    private data class FormCall(val url: String, val form: String, val headers: Map<String, String>)

    private data class JsonCall(val url: String, val body: String, val headers: Map<String, String>, val timeoutSeconds: Int)

    private class FakeTransport : OpenAiOssApi.Transport {
        val gets = CopyOnWriteArrayList<String>()
        val forms = CopyOnWriteArrayList<FormCall>()
        val jsonCalls = CopyOnWriteArrayList<JsonCall>()

        var responsesHandler: (String) -> OpenAiOssApi.StreamResult = { sseOkDefault() }
        var responsesError: IOException? = null
        var refreshHandler: () -> OpenAiOssApi.HttpResult = {
            OpenAiOssApi.HttpResult(
                200,
                """{"access_token":"synthetic-refreshed-access","refresh_token":"synthetic-refreshed-refresh","expires_in":3600,"scope":"chatgpt.tokens.use.direct resource.invoke offline_access"}""",
            )
        }
        var formError: IOException? = null

        override fun get(url: String, headers: Map<String, String>, timeoutSeconds: Int): OpenAiOssApi.HttpResult {
            gets += url
            return OpenAiOssApi.HttpResult(404, "{}")
        }

        override fun postForm(url: String, form: String, headers: Map<String, String>, timeoutSeconds: Int): OpenAiOssApi.HttpResult {
            forms += FormCall(url, form, headers)
            formError?.let { throw it }
            return when (url) {
                OpenAiOssOAuth.TOKEN_ENDPOINT -> refreshHandler()
                OpenAiOssOAuth.REVOKE_ENDPOINT -> OpenAiOssApi.HttpResult(200, "{}")
                else -> OpenAiOssApi.HttpResult(404, "{}")
            }
        }

        override fun postJsonStream(
            url: String,
            json: String,
            headers: Map<String, String>,
            timeoutSeconds: Int,
        ): OpenAiOssApi.StreamResult {
            jsonCalls += JsonCall(url, json, headers, timeoutSeconds)
            responsesError?.let { throw it }
            return responsesHandler(json)
        }
    }

    private companion object {
        fun sseOkDefault() = OpenAiOssApi.StreamResult(
            200,
            "data: {\"type\":\"response.output_text.delta\",\"delta\":\"OK\"}\n\ndata: {\"type\":\"response.completed\"}\n\n",
        )
    }
}
