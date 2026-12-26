package com.example.hoverlet

import com.example.hoverlet.ai.ChatCompletionRequest
import com.example.hoverlet.ai.TypedApiException
import com.example.hoverlet.ai.UnifiedAiClient
import com.example.hoverlet.ai.classifyProviderError
import com.example.hoverlet.ai.mapHttpError
import com.example.hoverlet.ai.provider.ApiErrorKind
import com.example.hoverlet.ai.provider.ProviderId
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Regression tests for shared request construction and response/error parsing. */
class AiResponseParsingTest {
    private suspend fun completeRaw(
        raw: String,
        protocolProvider: ProviderId,
        endpoint: String = "https://api.example.test/v1",
        apiKey: String = "synthetic-key",
        model: String = "synthetic-model",
        systemPrompt: String = "",
        requestBody: (String) -> Unit = {},
    ): Result<String> = runCatching {
        val captured = StringBuilder()
        val client = UnifiedAiClient(transport = { _, request ->
            captured.append(okio.Buffer().also { request.body?.writeTo(it) }.readUtf8())
            requestBody(captured.toString())
            raw
        })
        client.complete(
            ChatCompletionRequest(
                endpoint = endpoint,
                apiKey = apiKey,
                model = model,
                systemPrompt = systemPrompt,
                userContent = "Reply with OK.",
                providerId = protocolProvider,
                maxOutputTokens = 64,
            ),
        )
    }

    private fun errorKind(result: Result<String>): ApiErrorKind =
        (result.exceptionOrNull() as TypedApiException).kind

    @Test fun blankSystemPromptIsOmittedFromChatBodyButNonBlankIsIncluded() = runBlocking {
        var blankBody = ""
        completeRaw("""{"choices":[{"message":{"content":"ok"}}]}""", ProviderId.DEEPSEEK, requestBody = { blankBody = it })
        assertFalse("Blank system prompt must not be sent as a system message", blankBody.contains("\"role\":\"system\""))

        var withSystem = ""
        completeRaw(
            """{"choices":[{"message":{"content":"ok"}}]}""",
            ProviderId.DEEPSEEK,
            systemPrompt = "Be brief.",
            requestBody = { withSystem = it },
        )
        assertTrue(withSystem.contains("\"role\":\"system\""))
        assertTrue(withSystem.contains("Be brief."))
    }

    @Test fun openAiContentPartsAreJoinedAndRefusalIsContentFilter() = runBlocking {
        val parts = """{"choices":[{"finish_reason":"stop","message":{"content":[{"type":"text","text":"Hel"},{"type":"text","text":"lo"}]}}]}"""
        assertEquals("Hello", completeRaw(parts, ProviderId.OPENAI, endpoint = "https://api.openai.com/v1").getOrThrow())

        val refusal = """{"choices":[{"finish_reason":"stop","message":{"content":null,"refusal":"I cannot help with that."}}]}"""
        assertEquals(ApiErrorKind.CONTENT_FILTER, errorKind(completeRaw(refusal, ProviderId.OPENAI, endpoint = "https://api.openai.com/v1")))

        val refusalPart = """{"choices":[{"finish_reason":"stop","message":{"content":[{"type":"refusal","refusal":"no"}]}}]}"""
        assertEquals(ApiErrorKind.CONTENT_FILTER, errorKind(completeRaw(refusalPart, ProviderId.OPENAI, endpoint = "https://api.openai.com/v1")))
    }

    @Test fun deepSeekRequestDisablesDefaultThinkingMode() = runBlocking {
        var body = ""
        completeRaw("""{"choices":[{"message":{"content":"OK"}}]}""", ProviderId.DEEPSEEK, requestBody = { body = it })
        assertTrue("DeepSeek V4 enables thinking by default; Hoverlet must opt out", body.contains("\"thinking\":{\"type\":\"disabled\"}"))
        // Non-DeepSeek compatible providers must not receive the DeepSeek-only thinking field.
        var openRouterBody = ""
        completeRaw(
            """{"choices":[{"message":{"content":"OK"}}]}""",
            ProviderId.OPENROUTER,
            endpoint = "https://openrouter.ai/api/v1",
            requestBody = { openRouterBody = it },
        )
        assertFalse(openRouterBody.contains("\"thinking\""))
    }

    @Test fun jsonNullFieldsAreNotTreatedAsText() = runBlocking {
        // On Android org.json, optString("refusal") on JSON null returns "null"; this must not
        // turn a normal response into a refusal or a reasoning-only trace into a provider error.
        val normal = """{"choices":[{"finish_reason":"stop","message":{"content":"OK","refusal":null,"reasoning_content":null,"reasoning":null}}]}"""
        assertEquals("OK", completeRaw(normal, ProviderId.DEEPSEEK).getOrThrow())

        val emptyNoReasoning = """{"choices":[{"finish_reason":"stop","message":{"content":null,"reasoning_content":null,"refusal":null}}]}"""
        assertEquals(ApiErrorKind.INVALID_RESPONSE, errorKind(completeRaw(emptyNoReasoning, ProviderId.DEEPSEEK)))
    }

    @Test fun deepSeekTerminalFinishReasonsAreClassifiedAsProviderStates() = runBlocking {
        val insufficient = """{"choices":[{"finish_reason":"insufficient_system_resource","message":{"content":null}}]}"""
        assertEquals(ApiErrorKind.SERVICE_UNAVAILABLE, errorKind(completeRaw(insufficient, ProviderId.DEEPSEEK)))

        val aborted = """{"choices":[{"finish_reason":"aborted","message":{"content":null}}]}"""
        assertEquals(ApiErrorKind.PROVIDER_ERROR, errorKind(completeRaw(aborted, ProviderId.DEEPSEEK)))
    }

    @Test fun reasoningContentAloneIsNotFinalAnswerAndTruncationIsClassified() = runBlocking {
        val reasoningOnly = """{"choices":[{"finish_reason":"length","message":{"content":"","reasoning_content":"thinking..."}}]}"""
        assertEquals(ApiErrorKind.TRUNCATED, errorKind(completeRaw(reasoningOnly, ProviderId.DEEPSEEK)))

        val reasoningOnlyStop = """{"choices":[{"finish_reason":"stop","message":{"content":null,"reasoning_content":"thinking..."}}]}"""
        assertEquals(ApiErrorKind.TRUNCATED, errorKind(completeRaw(reasoningOnlyStop, ProviderId.DEEPSEEK)))

        val reasoningPlusText = """{"choices":[{"finish_reason":"stop","message":{"content":"final","reasoning_content":"thinking..."}}]}"""
        assertEquals("final", completeRaw(reasoningPlusText, ProviderId.DEEPSEEK).getOrThrow())

        val contentFilter = """{"choices":[{"finish_reason":"content_filter","message":{"content":null}}]}"""
        assertEquals(ApiErrorKind.CONTENT_FILTER, errorKind(completeRaw(contentFilter, ProviderId.DEEPSEEK)))
    }

    @Test fun http200ErrorEnvelopeIsNotSuccessAndProviderCodesAreClassified() = runBlocking {
        val quota = """{"error":{"code":"insufficient_quota","message":"no quota"}}"""
        assertEquals(ApiErrorKind.QUOTA, errorKind(completeRaw(quota, ProviderId.DEEPSEEK, endpoint = "https://api.deepseek.com")))

        val invalidRequest = """{"error":{"code":"invalid_request_error","message":"bad params"}}"""
        assertEquals(ApiErrorKind.PROVIDER_ERROR, errorKind(completeRaw(invalidRequest, ProviderId.DEEPSEEK, endpoint = "https://api.deepseek.com")))

        val content = """{"error":{"code":"content_filter","message":"blocked"}}"""
        assertEquals(ApiErrorKind.CONTENT_FILTER, errorKind(completeRaw(content, ProviderId.DEEPSEEK, endpoint = "https://api.deepseek.com")))
    }

    @Test fun anthropicSkipsLeadingThinkingBlocksAndClassifiesMaxTokens() = runBlocking {
        val thinkingFirst = """{"stop_reason":"end_turn","content":[{"type":"thinking","thinking":"internal"},{"type":"text","text":"Answer"}]}"""
        assertEquals("Answer", completeRaw(thinkingFirst, ProviderId.ANTHROPIC, endpoint = "https://api.anthropic.com").getOrThrow())

        val onlyThinking = """{"stop_reason":"end_turn","content":[{"type":"thinking","thinking":"internal"}]}"""
        assertEquals(ApiErrorKind.INVALID_RESPONSE, errorKind(completeRaw(onlyThinking, ProviderId.ANTHROPIC, endpoint = "https://api.anthropic.com")))

        val truncated = """{"stop_reason":"max_tokens","content":[{"type":"text","text":"Partial"}]}"""
        assertEquals(ApiErrorKind.TRUNCATED, errorKind(completeRaw(truncated, ProviderId.ANTHROPIC, endpoint = "https://api.anthropic.com")))

        val refusal = """{"stop_reason":"refusal","content":[{"type":"text","text":"No"}]}"""
        assertEquals(ApiErrorKind.CONTENT_FILTER, errorKind(completeRaw(refusal, ProviderId.ANTHROPIC, endpoint = "https://api.anthropic.com")))
    }

    @Test fun geminiSkipsThoughtPartsAndClassifiesSafetyAndMaxTokens() = runBlocking {
        val withThought = """{"candidates":[{"finishReason":"STOP","content":{"parts":[{"text":"internal","thought":true},{"text":"Answer"}]}}]}"""
        assertEquals("Answer", completeRaw(withThought, ProviderId.GEMINI, endpoint = "https://generativelanguage.googleapis.com").getOrThrow())

        val safety = """{"candidates":[{"finishReason":"SAFETY","content":{"parts":[]}}]}"""
        assertEquals(ApiErrorKind.CONTENT_FILTER, errorKind(completeRaw(safety, ProviderId.GEMINI, endpoint = "https://generativelanguage.googleapis.com")))

        val truncated = """{"candidates":[{"finishReason":"MAX_TOKENS","content":{"parts":[{"text":"Partial"}]}}]}"""
        assertEquals(ApiErrorKind.TRUNCATED, errorKind(completeRaw(truncated, ProviderId.GEMINI, endpoint = "https://generativelanguage.googleapis.com")))

        val blockedPrompt = """{"promptFeedback":{"blockReason":"SAFETY"}}"""
        assertEquals(ApiErrorKind.CONTENT_FILTER, errorKind(completeRaw(blockedPrompt, ProviderId.GEMINI, endpoint = "https://generativelanguage.googleapis.com")))
    }

    @Test fun http400WithProviderErrorEnvelopeIsNotInvalidResponse() = runBlocking {
        // Status-only mapping still returns INVALID_RESPONSE for an empty/unrecognized 400...
        assertEquals(ApiErrorKind.INVALID_RESPONSE, mapHttpError(400))
        // ...but a machine-readable provider envelope is classified as a real provider error.
        assertEquals(ApiErrorKind.PROVIDER_ERROR, classifyProviderError(400, "invalid_request_error", null, "bad params"))
        assertEquals(ApiErrorKind.CONTENT_FILTER, classifyProviderError(400, null, null, "Blocked by content_filter"))
        assertEquals(ApiErrorKind.MODEL_UNAVAILABLE, classifyProviderError(404, "model_not_found", null, "missing"))
        assertEquals(ApiErrorKind.AUTHENTICATION, classifyProviderError(401, "invalid_api_key", null, "bad key"))
        assertEquals(ApiErrorKind.QUOTA, classifyProviderError(429, "insufficient_quota", null, "no quota"))
        assertEquals(ApiErrorKind.PROVIDER_ERROR, classifyProviderError(200, "invalid_request_error", null, "bad"))
    }
}
