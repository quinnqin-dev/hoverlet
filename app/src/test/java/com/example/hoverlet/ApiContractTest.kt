package com.example.hoverlet

import com.example.hoverlet.ai.ChatApiClient
import com.example.hoverlet.ai.ChatCompletionRequest
import com.example.hoverlet.ai.ChatRequest
import com.example.hoverlet.ai.TypedApiException
import com.example.hoverlet.ai.UnifiedAiClient
import com.example.hoverlet.ai.provider.ApiCredential
import com.example.hoverlet.ai.provider.ApiErrorKind
import com.example.hoverlet.ai.provider.ProviderId
import com.example.hoverlet.diagnostics.ProviderVerification
import com.example.hoverlet.settings.AppSettings
import com.example.hoverlet.settings.ProviderScopedSettings
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ApiContractTest {
    @Test fun bearerCredentialIsTrimmedAndNeverDuplicated() {
        assertEquals("synthetic-placeholder", ApiCredential.normalize("  Bearer  Bearer synthetic-placeholder  "))
        assertTrue(ApiCredential.isMasked("  ••••••••••••  "))
        assertTrue(ApiCredential.isMasked("•"))
        assertFalse(ApiCredential.isMasked("synthetic-placeholder"))
        assertEquals("•••••", ApiCredential.maskForDisplay(5))
    }

    @Test fun httpStatusMappingDoesNotTreatOtherErrorsAsAuthentication() {
        assertEquals(ApiErrorKind.AUTHENTICATION, com.example.hoverlet.ai.mapHttpError(401))
        assertEquals(ApiErrorKind.AUTHENTICATION, com.example.hoverlet.ai.mapHttpError(403))
        assertEquals(ApiErrorKind.INVALID_RESPONSE, com.example.hoverlet.ai.mapHttpError(400))
        assertEquals(ApiErrorKind.MODEL_UNAVAILABLE, com.example.hoverlet.ai.mapHttpError(404))
        assertEquals(ApiErrorKind.RATE_LIMIT, com.example.hoverlet.ai.mapHttpError(429))
        assertEquals(ApiErrorKind.SERVICE_UNAVAILABLE, com.example.hoverlet.ai.mapHttpError(503))
    }

    @Test fun deepSeekAndOpenRouterUseSingleBearerAndExpectedEndpointAndModel() = runBlocking {
        suspend fun verify(id: ProviderId, endpoint: String, model: String) {
            val captured = CapturingRequest()
            val client = UnifiedAiClient(transport = { _, request ->
                captured.capture(request)
                """{"choices":[{"message":{"content":"ok"}}]}"""
            })
            client.complete(ChatCompletionRequest(endpoint, "  Bearer synthetic-placeholder  ", model, "", "synthetic", providerId = id))
            assertEquals("Bearer synthetic-placeholder", captured.authorization)
            assertTrue(captured.url.startsWith(endpoint))
            assertTrue(captured.body.contains("\"model\":\"$model\""))
        }
        verify(ProviderId.DEEPSEEK, "https://api.deepseek.com", "deepseek-flash")
        verify(ProviderId.OPENROUTER, "https://openrouter.ai/api/v1", "openai/gpt-4o-mini")
    }

    @Test fun maskedCredentialIsRejectedBeforeTransport() = runBlocking {
        val calls = AtomicCounter()
        val client = UnifiedAiClient(transport = { _, _ -> calls.increment(); "unused" })
        val failure = runCatching {
            client.complete(ChatCompletionRequest("https://api.deepseek.com", "••••••••••••", "deepseek-flash", "", "synthetic", providerId = ProviderId.DEEPSEEK))
        }.exceptionOrNull()
        assertTrue(failure is TypedApiException)
        assertEquals(ApiErrorKind.CONFIGURATION, (failure as TypedApiException).kind)
        assertEquals(0, calls.count)
    }
    @Test fun rejectsNonHttpsWithoutSending() = runBlocking {
        val calls = AtomicCounter()
        val client = UnifiedAiClient(transport = { _, _ -> calls.increment(); "unused" })
        val error = runCatching {
            client.complete(ChatCompletionRequest("http://example.com", "key", "model", "sys", "text"))
        }.exceptionOrNull()
        assertTrue(error is TypedApiException)
        assertEquals("Use an HTTPS API URL", (error as TypedApiException).message)
        assertEquals(0, calls.count)
    }

    @Test fun customInstructionsAreOnlyAddedForCustomStyle() {
        val request = ChatRequest(
            endpoint = "https://example.com",
            apiKey = "key",
            model = "model",
            mode = ChatRequest.Mode.REFINE,
            source = "text",
            refineStyle = "Minimal",
            customRefine = "secret preference",
        )
        val minimalPrompt = ChatApiClient().buildSystemPrompt(request)
        assertTrue("Minimal style must not embed custom refinement instructions", !minimalPrompt.contains("secret preference"))
        assertTrue(minimalPrompt.contains("Style: Correct only necessary errors"))

        val customPrompt = ChatApiClient().buildSystemPrompt(request.copy(refineStyle = "Custom"))
        assertTrue("Custom style must embed the refinement instruction", customPrompt.contains("secret preference"))
    }

    @Test fun providerRequestUsesBuiltInEndpointAndModel() {
        val request = ChatRequest.fromSettings(
            AppSettings(providerId = ProviderId.OPENAI, apiUrl = "https://custom.invalid", model = "custom-model"),
            providerApiKey = "openai-key",
            mode = ChatRequest.Mode.REPLY,
            source = "hello",
        )

        assertEquals(ProviderId.OPENAI, request.providerId)
        assertEquals("https://api.openai.com/v1", request.endpoint)
        assertEquals("gpt-4o-mini", request.model)
        assertEquals("openai-key", request.apiKey)
    }

    @Test fun providerRequestUsesProviderScopedModelWithoutChangingEndpoint() {
        val request = ChatRequest.fromSettings(
            AppSettings(
                providerId = ProviderId.OPENAI,
                providerConfigurations = mapOf(ProviderId.OPENAI to ProviderScopedSettings(endpoint = "https://ignored.example", model = "openai/custom-route")),
            ),
            providerApiKey = "openai-key",
            mode = ChatRequest.Mode.REFINE,
            source = "hello",
        )
        assertEquals("https://api.openai.com/v1", request.endpoint)
        assertEquals("openai/custom-route", request.model)
    }

    @Test fun openRouterRequiresAUserSelectedModel() {
        val request = ChatRequest.fromSettings(
            AppSettings(providerId = ProviderId.OPENROUTER),
            providerApiKey = "router-key",
            mode = ChatRequest.Mode.REFINE,
            source = "hello",
        )
        assertEquals("", request.model)
    }

    @Test fun providerRequestPreservesCustomEndpointAndModel() {
        val request = ChatRequest.fromSettings(
            AppSettings(providerId = ProviderId.CUSTOM_OPENAI_COMPATIBLE, apiUrl = "https://custom.example/v1", model = "custom-model"),
            providerApiKey = "custom-key",
            mode = ChatRequest.Mode.REFINE,
            source = "hello",
        )

        assertEquals(ProviderId.CUSTOM_OPENAI_COMPATIBLE, request.providerId)
        assertEquals("https://custom.example/v1", request.endpoint)
        assertEquals("custom-model", request.model)
        assertEquals("custom-key", request.apiKey)
    }

    @Test fun ollamaRequestSendsNoAuthorizationHeader() = runBlocking {
        val captured = CapturingRequest()
        val client = UnifiedAiClient(transport = { _, request ->
            captured.capture(request)
            """{"choices":[{"message":{"content":"ok"}}]}"""
        })
        val result = client.complete(
            ChatCompletionRequest(
                endpoint = "http://127.0.0.1:11434/v1",
                apiKey = "stale-key",
                model = "llama3.2",
                systemPrompt = "sys",
                userContent = "text",
                providerId = ProviderId.OLLAMA,
            ),
        )
        assertEquals("ok", result)
        assertNull("Local provider must not send Authorization", captured.authorization)
    }

    @Test fun anthropicUsesXApiKeyAndMessagesProtocol() = runBlocking {
        val captured = CapturingRequest()
        val client = UnifiedAiClient(transport = { _, request ->
            captured.capture(request)
            """{"content":[{"type":"text","text":"hi"}]}"""
        })
        val result = client.complete(
            ChatCompletionRequest(
                endpoint = "https://api.anthropic.com",
                apiKey = "sk-ant",
                model = "claude-sonnet-4-5",
                systemPrompt = "sys",
                userContent = "text",
                providerId = ProviderId.ANTHROPIC,
            ),
        )
        assertEquals("hi", result)
        assertNull("Anthropic must not use Bearer", captured.authorization)
        assertEquals("sk-ant", captured.apiKeyHeader)
        assertTrue("Must use ANTHROPIC_MESSAGES body", captured.body.contains("\"messages\""))
        assertTrue("Must not use OpenAI chat shape", !captured.body.contains("\"choices\""))
        assertTrue("Must use /v1/messages path", captured.url.contains("/v1/messages"))
    }

    @Test fun geminiUsesNativeShapeAndKeyInQuery() = runBlocking {
        val captured = CapturingRequest()
        val client = UnifiedAiClient(transport = { _, request ->
            captured.capture(request)
            """{"candidates":[{"content":{"parts":[{"text":"hi"}]}}]}"""
        })
        val result = client.complete(
            ChatCompletionRequest(
                endpoint = "https://generativelanguage.googleapis.com",
                apiKey = "gemini-key",
                model = "gemini-2.5-flash",
                systemPrompt = "sys",
                userContent = "text",
                providerId = ProviderId.GEMINI,
            ),
        )
        assertEquals("hi", result)
        assertNull("Gemini must not use Bearer", captured.authorization)
        assertTrue("Must include key in query", captured.url.contains("key=gemini-key"))
        assertTrue("Must use generateContent path", captured.url.contains(":generateContent"))
        assertTrue("Must use GEMINI_NATIVE body", captured.body.contains("\"contents\""))
        assertTrue("Must not use OpenAI chat shape", !captured.body.contains("\"choices\""))
    }

    @Test fun reasoningEffortIsSentForReasoningSupportedProvider() = runBlocking {
        val captured = CapturingRequest()
        val client = UnifiedAiClient(transport = { _, request ->
            captured.capture(request)
            """{"choices":[{"message":{"content":"ok"}}]}"""
        })
        client.complete(
            ChatCompletionRequest(
                endpoint = "https://api.deepseek.com",
                apiKey = "key",
                model = "deepseek-flash",
                systemPrompt = "sys",
                userContent = "text",
                reasoningEffort = "high",
                providerId = ProviderId.DEEPSEEK,
            ),
        )
        // DeepSeek is not advertised as reasoning-capable; it must be omitted rather than sent blind.
        assertFalse(captured.body.contains("reasoning"))

        val openRouterCaptured = CapturingRequest()
        val openRouterClient = UnifiedAiClient(transport = { _, request ->
            openRouterCaptured.capture(request)
            """{"choices":[{"message":{"content":"ok"}}]}"""
        })
        openRouterClient.complete(
            ChatCompletionRequest(
                endpoint = "https://openrouter.ai/api/v1",
                apiKey = "key",
                model = "openai/gpt-4o-mini",
                systemPrompt = "sys",
                userContent = "text",
                reasoningEffort = "high",
                providerId = ProviderId.OPENROUTER,
            ),
        )
        assertTrue("Reasoning-capable provider must receive effort", openRouterCaptured.body.contains("\"effort\":\"high\""))
    }

    @Test fun outputTokenLimitUsesProviderCompatibleParameter() = runBlocking {
        suspend fun bodyFor(providerId: ProviderId, model: String): String {
            val captured = CapturingRequest()
            val client = UnifiedAiClient(transport = { _, request ->
                captured.capture(request)
                """{"choices":[{"message":{"content":"ok"}}]}"""
            })
            client.complete(
                ChatCompletionRequest(
                    endpoint = "https://api.openai.com/v1",
                    apiKey = "key",
                    model = model,
                    systemPrompt = "sys",
                    userContent = "text",
                    providerId = providerId,
                    maxOutputTokens = 128,
                ),
            )
            return captured.body
        }

        val openAiBody = bodyFor(ProviderId.OPENAI, "gpt-4o-mini")
        assertTrue(openAiBody.contains("\"max_completion_tokens\":128"))
        assertFalse(openAiBody.contains("\"max_tokens\""))

        for ((providerId, model) in listOf(
            ProviderId.OPENROUTER to "openai/o3-mini",
            ProviderId.CUSTOM_OPENAI_COMPATIBLE to "o3-mini",
            ProviderId.OLLAMA to "llama3.2",
        )) {
            val body = bodyFor(providerId, model)
            assertTrue("$providerId must retain max_tokens", body.contains("\"max_tokens\":128"))
            assertFalse("$providerId must not also send max_completion_tokens", body.contains("max_completion_tokens"))
        }
    }

    @Test fun verificationCanUseBoundedSyntheticPromptWithoutProviderSecretInStatus() = runBlocking {
        val captured = CapturingRequest()
        val client = UnifiedAiClient(transport = { _, request ->
            captured.capture(request)
            """{"choices":[{"message":{"content":"OK"}}]}"""
        })
        client.complete(
            ChatCompletionRequest(
                endpoint = "https://api.openai.com/v1",
                apiKey = "redacted-test-credential",
                model = "gpt-4o-mini",
                systemPrompt = "",
                userContent = "Reply with OK.",
                timeoutSeconds = 15,
                providerId = ProviderId.OPENAI,
                maxOutputTokens = 8,
            ),
        )
        assertTrue(captured.body.contains("Reply with OK."))
        assertTrue(captured.body.contains("\"max_completion_tokens\":8"))
        assertFalse(captured.body.contains("\"max_tokens\""))

        val generation = ProviderVerification.begin(ProviderId.OPENAI, 100L)
        val failure = TypedApiException(ApiErrorKind.AUTHENTICATION, "Rejected key redacted-test-credential")
        assertTrue(ProviderVerification.complete(generation, false, ProviderVerification.errorKind(failure), 120L))
        val status = ProviderVerification.state.value
        assertEquals(ApiErrorKind.AUTHENTICATION, status.errorKind)
        assertFalse(status.toString().contains("redacted-test-credential"))
    }

    @Test fun apiErrorKeepsKind() = runBlocking {
        val client = UnifiedAiClient(transport = { _, _ -> throw TypedApiException(ApiErrorKind.RATE_LIMIT, "rate") })
        val error = runCatching {
            client.complete(
                ChatCompletionRequest("https://api.openai.com/v1", "k", "m", "s", "u", providerId = ProviderId.OPENAI),
            )
        }.exceptionOrNull()
        assertTrue(error is TypedApiException)
        assertEquals(ApiErrorKind.RATE_LIMIT, (error as TypedApiException).kind)
    }

    private class CapturingRequest {
        var url: String = ""
        var body: String = ""
        var authorization: String? = null
        var apiKeyHeader: String? = null

        fun capture(request: okhttp3.Request) {
            url = request.url.toString()
            body = okio.Buffer().also { request.body?.writeTo(it) }.readUtf8()
            authorization = request.header("Authorization")
            apiKeyHeader = request.header("x-api-key")
        }
    }

    private class AtomicCounter {
        @Volatile var count = 0
        fun increment(): Int = ++count
    }
}