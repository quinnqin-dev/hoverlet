package com.example.hoverlet.ai

import android.util.Log
import com.example.hoverlet.ai.provider.ApiCredential
import com.example.hoverlet.ai.provider.ApiErrorKind
import com.example.hoverlet.ai.provider.CapabilitySupport
import com.example.hoverlet.ai.provider.ProviderConfig
import com.example.hoverlet.ai.provider.ProviderDefinition
import com.example.hoverlet.ai.provider.ProviderId
import com.example.hoverlet.ai.provider.ProviderRegistry
import com.example.hoverlet.ai.provider.Protocol
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.URI
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Typed one-shot completion request used by the unified action engine. */
data class ChatCompletionRequest(
    val endpoint: String,
    val apiKey: String,
    val model: String,
    val systemPrompt: String,
    val userContent: String,
    val temperature: Double = 0.4,
    val timeoutSeconds: Int = 60,
    val reasoningEffort: String = "",
    val providerId: ProviderId = ProviderId.CUSTOM_OPENAI_COMPATIBLE,
    val maxOutputTokens: Int = 2048,
)

/** Typed API failure so callers can show precise, localized error states. */
class TypedApiException(val kind: ApiErrorKind, message: String, cause: Throwable? = null) : IOException(message, cause)

internal fun mapHttpError(code: Int): ApiErrorKind = when (code) {
    401, 403 -> ApiErrorKind.AUTHENTICATION
    402 -> ApiErrorKind.QUOTA
    429 -> ApiErrorKind.RATE_LIMIT
    404 -> ApiErrorKind.MODEL_UNAVAILABLE
    in 500..599 -> ApiErrorKind.SERVICE_UNAVAILABLE
    else -> ApiErrorKind.INVALID_RESPONSE
}

/**
 * Classifies provider error envelopes (HTTP 4xx/5xx bodies and HTTP 200 error objects) by their
 * machine-readable code/type before falling back to the HTTP status. Raw messages and bodies
 * are never surfaced or logged. When no envelope is recognized, [mapHttpError] is used so
 * status-only behavior stays stable.
 */
internal fun classifyProviderError(status: Int, code: String?, type: String?, message: String?): ApiErrorKind {
    val normalizedCode = code?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
    val normalizedType = type?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
    val text = listOfNotNull(normalizedCode, normalizedType, message?.lowercase())
        .joinToString(" ")
        .trim()
    return when {
        normalizedCode == "insufficient_quota" || normalizedCode == "billing_hard_limit_reached" ||
            text.contains("insufficient_quota") || text.contains("quota") && normalizedType == "insufficient_quota" ->
            ApiErrorKind.QUOTA
        normalizedCode == "rate_limit_exceeded" || normalizedCode == "rate_limit_error" ||
            normalizedType == "rate_limit_error" || normalizedType == "rate_limit_exceeded" ||
            text.contains("rate limit") || text.contains("rate_limit") ->
            ApiErrorKind.RATE_LIMIT
        normalizedCode == "content_filter" || normalizedCode == "content_policy_violation" ||
            normalizedCode == "refusal" || normalizedType == "content_filter" ||
            text.contains("content_filter") || text.contains("content filter") ||
            text.contains("content_policy") || text.contains("content policy") ||
            text.contains("safety") || text.contains("moderation") ||
            text.contains("recitation") || text.contains("prohibited_content") ||
            text.contains("blocklist") ->
            ApiErrorKind.CONTENT_FILTER
        normalizedCode == "max_output_tokens" || normalizedCode == "response_incomplete" ||
            normalizedCode == "length" || normalizedCode == "truncated" ||
            text.contains("max_tokens") && text.contains("length") ->
            ApiErrorKind.TRUNCATED
        normalizedCode == "model_not_found" || normalizedCode == "model_unavailable" ||
            normalizedCode == "model_not_available" || text.contains("model_not_found") ||
            text.contains("model not exist") || text.contains("does not exist") && text.contains("model") ->
            ApiErrorKind.MODEL_UNAVAILABLE
        normalizedCode == "invalid_api_key" || normalizedCode == "authentication_error" ||
            normalizedType == "authentication_error" || normalizedCode == "permission_error" ||
            normalizedType == "permission_error" || normalizedCode == "unauthorized" ->
            ApiErrorKind.AUTHENTICATION
        normalizedCode == "overloaded_error" || normalizedType == "overloaded_error" ||
            normalizedCode == "api_error" || normalizedType == "api_error" ||
            normalizedCode == "service_unavailable" -> ApiErrorKind.SERVICE_UNAVAILABLE
        normalizedCode == "context_length_exceeded" || normalizedCode == "invalid_request_error" ||
            normalizedCode == "bad_request" || normalizedType == "invalid_request_error" ||
            normalizedCode == "unsupported_parameter" || normalizedCode == "invalid_value" ||
            normalizedCode == "response_failed" || normalizedCode == "server_error" ||
            normalizedCode == "internal_error" || normalizedCode == "empty_response" ||
            normalizedCode == "invalid_json" || normalizedCode == "bad_response" ->
            ApiErrorKind.PROVIDER_ERROR
        status == 200 && (normalizedCode != null || normalizedType != null) -> ApiErrorKind.PROVIDER_ERROR
        status == 400 || status == 422 -> if (normalizedCode != null || normalizedType != null) {
            ApiErrorKind.PROVIDER_ERROR
        } else {
            mapHttpError(status)
        }
        else -> mapHttpError(status)
    }
}

/**
 * Reads a non-null string field. org.json's optString coerces JSONObject.NULL to the literal
 * "null" on Android, which would turn `"refusal": null` or `"reasoning_content": null` into
 * non-blank text. Only real strings/numbers are accepted here.
 */
private fun JSONObject.nonBlankField(key: String): String? = when (val value = opt(key)) {
    is String -> value.takeIf { it.isNotBlank() }
    is Number -> value.toString()
    else -> null
}

/** Extracts machine-readable code/type/message from an OpenAI/Anthropic/Gemini-style error body. */
private fun parseErrorEnvelope(body: String): Triple<String?, String?, String?>? {
    val root = runCatching { JSONObject(body) }.getOrNull() ?: return null
    val error = root.optJSONObject("error") ?: root.optJSONObject("error_response")
    return if (error != null) {
        Triple(error.nonBlankField("code"), error.nonBlankField("type"), error.nonBlankField("message"))
    } else {
        val code = root.nonBlankField("code")
        val message = root.nonBlankField("message")
        if (code != null || message != null) Triple(code, null, message) else null
    }
}

private fun classifyBody(status: Int, body: String): ApiErrorKind {
    val envelope = parseErrorEnvelope(body) ?: return mapHttpError(status)
    return classifyProviderError(status, envelope.first, envelope.second, envelope.third)
}

/** Safe message for a classified provider failure; never includes body content or credentials. */
private fun safeMessageFor(kind: ApiErrorKind, status: Int?): String = when (kind) {
    ApiErrorKind.CONTENT_FILTER -> "Provider content filter blocked the request"
    ApiErrorKind.TRUNCATED -> "Output truncated"
    ApiErrorKind.PROVIDER_ERROR -> "Provider rejected the request"
    ApiErrorKind.AUTHENTICATION -> "API authentication failed" + (status?.let { " ($it)" } ?: "")
    ApiErrorKind.QUOTA -> "Insufficient API quota" + (status?.let { " ($it)" } ?: "")
    ApiErrorKind.RATE_LIMIT -> "API rate limit reached"
    ApiErrorKind.MODEL_UNAVAILABLE -> "Model unavailable" + (status?.let { " ($it)" } ?: "")
    ApiErrorKind.SERVICE_UNAVAILABLE -> "AI service unavailable" + (status?.let { " ($it)" } ?: "")
    ApiErrorKind.TIMEOUT -> "Request timed out"
    ApiErrorKind.NETWORK -> "Network request failed"
    ApiErrorKind.CANCELLED -> "Request cancelled"
    ApiErrorKind.CONFIGURATION -> "Provider configuration is invalid"
    ApiErrorKind.INVALID_RESPONSE -> "Provider returned an invalid response"
}

/** Shared request construction used by connection tests and normal inference alike. */
object ProviderRequestFactory {
    fun build(
        config: ProviderConfig,
        apiKey: String,
        systemPrompt: String,
        userContent: String,
        temperature: Double = 0.4,
        timeoutSeconds: Int = 60,
        reasoningEffort: String = "",
        maxOutputTokens: Int = 2048,
    ): ChatCompletionRequest = ChatCompletionRequest(
        endpoint = config.endpoint,
        apiKey = apiKey,
        model = config.model,
        systemPrompt = systemPrompt,
        userContent = userContent,
        temperature = temperature,
        timeoutSeconds = timeoutSeconds,
        reasoningEffort = reasoningEffort,
        providerId = config.providerId,
        maxOutputTokens = maxOutputTokens,
    )
}

private const val ERROR_BODY_LIMIT_BYTES = 16L * 1024L

/** Suspends an HTTP call and resolves with the raw response body, or throws a typed error. */
typealias Transport = suspend (OkHttpClient, Request) -> String

private fun defaultClientFactory(timeout: Long): OkHttpClient =
    OkHttpClient.Builder().callTimeout(timeout, TimeUnit.SECONDS).build()

private suspend fun executeWith(client: OkHttpClient, request: Request): String =
    suspendCancellableCoroutine { continuation ->
        val call = client.newCall(request)
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : okhttp3.Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (continuation.isCancelled) return
                val kind = if (call.isCanceled()) ApiErrorKind.CANCELLED else ApiErrorKind.NETWORK
                continuation.resumeWithException(
                    TypedApiException(kind, if (kind == ApiErrorKind.CANCELLED) "Request cancelled" else "Network request failed", e),
                )
            }

            override fun onResponse(call: Call, response: okhttp3.Response) {
                response.use {
                    if (continuation.isCancelled) return
                    if (!it.isSuccessful) {
                        // Read a bounded error body to classify the provider's machine-readable
                        // error code; never log or surface the body itself.
                        val errorBody = runCatching { it.peekBody(ERROR_BODY_LIMIT_BYTES).string() }.getOrDefault("")
                        val errorKind = classifyBody(it.code, errorBody)
                        Log.w("HoverletAI", "Provider request failed: status=${it.code}, category=$errorKind")
                        continuation.resumeWithException(
                            TypedApiException(errorKind, safeMessageFor(errorKind, it.code)),
                        )
                        return
                    }
                    continuation.resume(it.body?.string().orEmpty())
                }
            }
        })
    }

/** Single HTTP transport for every AI feature. UI features must go through this. */
class UnifiedAiClient(
    private val clientFactory: (Long) -> OkHttpClient = ::defaultClientFactory,
    private val transport: Transport = ::executeWith,
) {
    suspend fun complete(request: ChatCompletionRequest): String {
        val definition = ProviderRegistry.definition(request.providerId)
        validate(request, definition)
        val protocol = definition.protocol
        val raw = transport(clientFactory(request.timeoutSeconds.toLong()), buildRequest(request, definition, protocol))
        return parseResponse(raw, protocol)
    }

    private fun buildRequest(request: ChatCompletionRequest, definition: ProviderDefinition, protocol: Protocol): Request {
        val body = requestBody(request, definition, protocol)
        return Request.Builder()
            .url(resolveUrl(request, definition, protocol))
            .header("Content-Type", "application/json")
            .apply { applyHeaders(this, request, definition, protocol) }
            .post(body.toString().toRequestBody("application/json".toMediaType()))
            .build()
    }

    private fun resolveUrl(request: ChatCompletionRequest, definition: ProviderDefinition, protocol: Protocol): String {
        val base = request.endpoint.trim()
        val path = runCatching { URI(base) }.getOrNull()?.path.orEmpty()
        val url = when (protocol) {
            Protocol.ANTHROPIC_MESSAGES ->
                if (path.endsWith("/messages") || path.endsWith("/v1/messages")) base
                else if (path.endsWith("/v1")) "$base/messages"
                else "$base/v1/messages"
            Protocol.GEMINI_NATIVE ->
                if (base.contains("/generateContent", ignoreCase = true)) base
                else "$base/v1beta/models/${request.model.trim()}:generateContent"
            Protocol.OPENAI_CHAT, Protocol.CUSTOM, Protocol.OLLAMA ->
                // Append the chat path unless the endpoint already targets a full chat or completions route.
                if (path.endsWith("/chat/completions") || path.endsWith("/completions") || path.endsWith("/v1/chat")) base
                else "$base/chat/completions"
            else -> base
        }
        return if (protocol == Protocol.GEMINI_NATIVE && url.contains("key=", ignoreCase = true).not()) {
            val separator = if ('?' in url) '&' else '?'
            "$url${separator}key=${URLEncoder.encode(request.apiKey.trim(), StandardCharsets.UTF_8.toString())}"
        } else {
            url
        }
    }

    private fun applyHeaders(builder: Request.Builder, request: ChatCompletionRequest, definition: ProviderDefinition, protocol: Protocol) {
        val key = ApiCredential.normalize(request.apiKey)
        when (protocol) {
            Protocol.ANTHROPIC_MESSAGES -> {
                if (key.isNotEmpty()) builder.header("x-api-key", key)
                builder.header("anthropic-version", "2023-06-01")
            }
            Protocol.GEMINI_NATIVE -> Unit // key travels in the query string; no Authorization header
            Protocol.OLLAMA -> Unit // AuthMethod.NONE: never forward a stale credential to local Ollama
            else -> if (definition.authMethod != com.example.hoverlet.ai.provider.AuthMethod.NONE && key.isNotEmpty()) {
                builder.header("Authorization", "Bearer $key")
            }
        }
    }

    private fun requestBody(request: ChatCompletionRequest, definition: ProviderDefinition, protocol: Protocol): JSONObject {
        val reasoning = request.reasoningEffort.trim()
        val reasoningSupported = definition.capabilities.reasoning == CapabilitySupport.SUPPORTED
        val systemPrompt = request.systemPrompt.trim()
        return when (protocol) {
            Protocol.ANTHROPIC_MESSAGES -> JSONObject().apply {
                put("model", request.model.trim())
                put("max_tokens", request.maxOutputTokens)
                // Omit a blank system prompt instead of sending an empty system block.
                if (systemPrompt.isNotEmpty()) put("system", request.systemPrompt)
                put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", request.userContent)))
                if (reasoning.isNotBlank() && reasoningSupported) {
                    put("thinking", JSONObject().put("type", "enabled").put("budget_tokens", 1024))
                }
            }

            Protocol.GEMINI_NATIVE -> JSONObject().apply {
                val combined = if (systemPrompt.isNotEmpty()) "$systemPrompt\n\n${request.userContent}" else request.userContent
                put(
                    "contents",
                    JSONArray().put(
                        JSONObject().put("role", "user").put(
                            "parts",
                            JSONArray().put(JSONObject().put("text", combined)),
                        ),
                    ),
                )
                put("generationConfig", JSONObject().put("temperature", request.temperature).put("maxOutputTokens", request.maxOutputTokens))
            }

            else -> JSONObject().apply {
                put("model", request.model.trim())
                put(
                    "messages",
                    JSONArray().apply {
                        // Blank system prompts are omitted so providers that reject empty system
                        // messages (and verification tests with no system prompt) stay valid.
                        if (systemPrompt.isNotEmpty()) {
                            put(JSONObject().put("role", "system").put("content", request.systemPrompt))
                        }
                        put(JSONObject().put("role", "user").put("content", request.userContent))
                    },
                )
                put("temperature", request.temperature)
                put(openAiOutputTokenParameter(definition), request.maxOutputTokens)
                put("stream", false)
                // Gate on the provider's advertised capability, not on a substring of the host.
                if (reasoning.isNotBlank() && reasoningSupported) put("reasoning", JSONObject().put("effort", reasoning))
                // DeepSeek V4 models enable thinking mode by default. Hoverlet sends quick
                // utility requests (connection test, polish, reply) that do not request
                // reasoning, and thinking tokens share max_tokens with the final answer; left
                // enabled, the visible content can be empty while the budget is spent on
                // reasoning. Use DeepSeek's documented toggle to select non-thinking mode.
                if (definition.id == ProviderId.DEEPSEEK) {
                    put("thinking", JSONObject().put("type", "disabled"))
                }
            }
        }
    }

    /** OpenAI uses max_completion_tokens; compatible gateways retain their established max_tokens field. */
    private fun openAiOutputTokenParameter(definition: ProviderDefinition): String =
        if (definition.id == ProviderId.OPENAI) "max_completion_tokens" else "max_tokens"

    private fun validate(request: ChatCompletionRequest, definition: ProviderDefinition) {
        val endpoint = request.endpoint.trim()
        val https = endpoint.startsWith("https://", true)
        val local = ProviderRegistry.isLocalEndpoint(endpoint)
        if (!https && !local) throw TypedApiException(ApiErrorKind.CONFIGURATION, "Use an HTTPS API URL")
        if (ProviderRegistry.requiresCredentials(definition) &&
            (ApiCredential.normalize(request.apiKey).isBlank() || ApiCredential.isMasked(request.apiKey))) {
            throw TypedApiException(ApiErrorKind.CONFIGURATION, "Configure API key in Settings")
        }
        if (request.model.isBlank()) throw TypedApiException(ApiErrorKind.CONFIGURATION, "Configure Model in Settings")
        if (request.userContent.isBlank()) throw TypedApiException(ApiErrorKind.CONFIGURATION, "Input is empty")
        if (request.timeoutSeconds !in 1..600) throw TypedApiException(ApiErrorKind.CONFIGURATION, "Invalid timeout")
        if (request.maxOutputTokens !in 1..2048) throw TypedApiException(ApiErrorKind.CONFIGURATION, "Invalid output limit")
    }

    /**
     * Parses every provider's non-streaming response. HTTP 200 alone is never success: the body
     * must contain final assistant text. Error envelopes inside a 200 body, refusals, content
     * filters and truncation are classified with distinct error kinds; reasoning/thinking fields
     * are never treated as the final answer.
     */
    private fun parseResponse(raw: String, protocol: Protocol): String {
        val rawTrimmed = raw.trim()
        if (rawTrimmed.isEmpty()) throw TypedApiException(ApiErrorKind.INVALID_RESPONSE, "Empty API response")
        val root = runCatching { JSONObject(rawTrimmed) }.getOrNull()
            ?: throw TypedApiException(ApiErrorKind.INVALID_RESPONSE, "Invalid API response")
        // A provider error object delivered with HTTP 200 is a real provider error, not success.
        root.optJSONObject("error")?.let { error ->
            val kind = classifyProviderError(
                status = 200,
                code = error.nonBlankField("code"),
                type = error.nonBlankField("type"),
                message = error.nonBlankField("message"),
            )
            throw TypedApiException(kind, safeMessageFor(kind, null))
        }
        val content = when (protocol) {
            Protocol.ANTHROPIC_MESSAGES -> parseAnthropic(root)
            Protocol.GEMINI_NATIVE -> parseGemini(root)
            else -> parseOpenAiCompatible(root)
        }
        if (content.isEmpty()) throw TypedApiException(ApiErrorKind.INVALID_RESPONSE, "Empty API response")
        return content
    }

    private fun parseAnthropic(root: JSONObject): String {
        val blocks = root.optJSONArray("content")
            ?: throw TypedApiException(ApiErrorKind.INVALID_RESPONSE, "Invalid API response")
        val text = StringBuilder()
        var sawRefusal = false
        for (index in 0 until blocks.length()) {
            val block = blocks.optJSONObject(index) ?: continue
            when (block.optString("type")) {
                // Thinking/redacted_thinking blocks precede the visible answer; never treat them
                // as the answer and never fail just because they come first.
                "thinking", "redacted_thinking", "tool_use", "server_tool_use", "web_search_tool_result" -> Unit
                "text" -> block.nonBlankField("text")?.let { text.append(it) }
                "refusal" -> sawRefusal = true
                else -> Unit
            }
        }
        val stopReason = root.nonBlankField("stop_reason")
        if (sawRefusal) throw TypedApiException(ApiErrorKind.CONTENT_FILTER, safeMessageFor(ApiErrorKind.CONTENT_FILTER, null))
        if (stopReason == "refusal") throw TypedApiException(ApiErrorKind.CONTENT_FILTER, safeMessageFor(ApiErrorKind.CONTENT_FILTER, null))
        val trimmed = text.toString().trim()
        if (stopReason == "max_tokens") {
            // Truncation with no visible text is a failure; partial text is still reported as
            // truncated so callers know it was cut off rather than silently accepting it.
            throw TypedApiException(ApiErrorKind.TRUNCATED, safeMessageFor(ApiErrorKind.TRUNCATED, null))
        }
        if (trimmed.isEmpty()) {
            if (blocks.length() == 0 || stopReason == "end_turn") {
                throw TypedApiException(ApiErrorKind.INVALID_RESPONSE, "Empty API response")
            }
            throw TypedApiException(ApiErrorKind.INVALID_RESPONSE, "Empty API response")
        }
        return trimmed
    }

    private fun parseGemini(root: JSONObject): String {
        // Blocked prompt/response: promptFeedback.blockReason or candidates[0].finishReason.
        val promptBlock = root.optJSONObject("promptFeedback")?.nonBlankField("blockReason").orEmpty()
        if (promptBlock.isNotBlank() && promptBlock != "BLOCK_REASON_UNSPECIFIED") {
            throw TypedApiException(ApiErrorKind.CONTENT_FILTER, safeMessageFor(ApiErrorKind.CONTENT_FILTER, null))
        }
        val candidates = root.optJSONArray("candidates")
        if (candidates == null) {
            // Some Gemini-compatible gateways report errors with HTTP 200 in an error object.
            val kind = classifyProviderError(
                status = 200,
                code = root.nonBlankField("code"),
                type = root.nonBlankField("status"),
                message = root.nonBlankField("message"),
            )
            throw TypedApiException(kind, safeMessageFor(kind, null))
        }
        val candidate = candidates.optJSONObject(0)
            ?: throw TypedApiException(ApiErrorKind.INVALID_RESPONSE, "Invalid API response")
        val finishReason = candidate.nonBlankField("finishReason").orEmpty()
        val blocks = candidate.optJSONObject("content")?.optJSONArray("parts")
        val text = StringBuilder()
        if (blocks != null) {
            for (index in 0 until blocks.length()) {
                val part = blocks.optJSONObject(index) ?: continue
                // Thought parts are internal reasoning; never treat them as the final answer.
                if (part.optBoolean("thought", false)) continue
                part.nonBlankField("text")?.let { text.append(it) }
            }
        }
        val trimmed = text.toString().trim()
        when (finishReason) {
            "SAFETY", "RECITATION", "BLOCKLIST", "PROHIBITED_CONTENT", "SPII", "IMAGE_SAFETY" ->
                throw TypedApiException(ApiErrorKind.CONTENT_FILTER, safeMessageFor(ApiErrorKind.CONTENT_FILTER, null))
            "MAX_TOKENS" -> throw TypedApiException(ApiErrorKind.TRUNCATED, safeMessageFor(ApiErrorKind.TRUNCATED, null))
            "MALFORMED_FUNCTION_CALL", "UNEXPECTED_TOOL_CALL" -> if (trimmed.isEmpty()) {
                throw TypedApiException(ApiErrorKind.PROVIDER_ERROR, safeMessageFor(ApiErrorKind.PROVIDER_ERROR, null))
            }
        }
        if (trimmed.isEmpty()) throw TypedApiException(ApiErrorKind.INVALID_RESPONSE, "Empty API response")
        return trimmed
    }

    private fun parseOpenAiCompatible(root: JSONObject): String {
        val choice = root.optJSONArray("choices")?.optJSONObject(0)
            ?: throw TypedApiException(ApiErrorKind.INVALID_RESPONSE, "Invalid API response")
        val message = choice.optJSONObject("message")
        val finishReason = choice.nonBlankField("finish_reason") ?: root.nonBlankField("finish_reason")
        if (message != null) {
            // Use opt() rather than optString(): a JSON null refusal must not become "null".
            val refusal = message.opt("refusal")
            if (refusal is String && refusal.isNotBlank()) {
                throw TypedApiException(ApiErrorKind.CONTENT_FILTER, safeMessageFor(ApiErrorKind.CONTENT_FILTER, null))
            }
            if (message.optBoolean("refusal") || message.optJSONObject("refusal") != null) {
                throw TypedApiException(ApiErrorKind.CONTENT_FILTER, safeMessageFor(ApiErrorKind.CONTENT_FILTER, null))
            }
        }
        when (finishReason) {
            "content_filter" ->
                throw TypedApiException(ApiErrorKind.CONTENT_FILTER, safeMessageFor(ApiErrorKind.CONTENT_FILTER, null))
            "length" -> throw TypedApiException(ApiErrorKind.TRUNCATED, safeMessageFor(ApiErrorKind.TRUNCATED, null))
            // DeepSeek-specific terminal reasons: neither is an invalid response format.
            "insufficient_system_resource" ->
                throw TypedApiException(ApiErrorKind.SERVICE_UNAVAILABLE, safeMessageFor(ApiErrorKind.SERVICE_UNAVAILABLE, null))
            "aborted" -> throw TypedApiException(ApiErrorKind.PROVIDER_ERROR, safeMessageFor(ApiErrorKind.PROVIDER_ERROR, null))
        }
        val content = extractChatContent(message)
        // reasoning_content / reasoning are provider-internal traces and are never the final
        // answer. If only reasoning exists (e.g. token budget exhausted before text), it must not
        // be reported as success.
        if (content.isEmpty()) {
            val hasReasoning = message?.nonBlankField("reasoning_content") != null ||
                message?.nonBlankField("reasoning") != null
            if (hasReasoning) {
                val toolCalls = message?.optJSONArray("tool_calls")
                if (toolCalls != null && toolCalls.length() > 0) {
                    throw TypedApiException(ApiErrorKind.PROVIDER_ERROR, safeMessageFor(ApiErrorKind.PROVIDER_ERROR, null))
                }
                throw TypedApiException(ApiErrorKind.TRUNCATED, safeMessageFor(ApiErrorKind.TRUNCATED, null))
            }
            val toolCalls = message?.optJSONArray("tool_calls")
            if (toolCalls != null && toolCalls.length() > 0) {
                throw TypedApiException(ApiErrorKind.PROVIDER_ERROR, safeMessageFor(ApiErrorKind.PROVIDER_ERROR, null))
            }
            throw TypedApiException(ApiErrorKind.INVALID_RESPONSE, "Empty API response")
        }
        return content
    }

    /** Extracts final assistant text from string or multi-part OpenAI-compatible content. */
    private fun extractChatContent(message: JSONObject?): String {
        if (message == null) return ""
        val raw = message.opt("content")
        val text = StringBuilder()
        when (raw) {
            is String -> text.append(raw)
            is JSONArray -> {
                for (index in 0 until raw.length()) {
                    val part = raw.optJSONObject(index) ?: continue
                    val type = part.nonBlankField("type").orEmpty()
                    when (type) {
                        "text", "output_text", "input_text" -> text.append(part.optString("text"))
                        "refusal" -> throw TypedApiException(ApiErrorKind.CONTENT_FILTER, safeMessageFor(ApiErrorKind.CONTENT_FILTER, null))
                        // Reasoning parts are never final text.
                        "reasoning", "thinking", "redacted_thinking" -> Unit
                        else -> {
                            // Some gateways omit type and only supply text.
                            if (type.isBlank() && part.has("text")) text.append(part.optString("text"))
                        }
                    }
                }
            }
            else -> Unit
        }
        return text.toString().trim()
    }
}