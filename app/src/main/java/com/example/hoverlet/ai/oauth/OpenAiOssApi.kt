package com.example.hoverlet.ai.oauth

import org.json.JSONObject
import java.io.IOException

/**
 * Minimal OpenAI OSS token-sharing HTTP client used by the ChatGPT subscription connection.
 *
 * Endpoints and request shapes follow the official OSS docs:
 *   POST https://auth.openai.com/api/accounts/oauth/token (form-encoded)
 *   GET  https://api.openai.com/v1/models                (Bearer access token)
 *   POST https://api.openai.com/v1/responses             (store=false, stream=true)
 *
 * It never calls a private ChatGPT endpoint and never logs tokens or response bodies.
 */
class OpenAiOssApi(
    private val transport: Transport = OkHttpOpenAiOssTransport(),
) {
    interface Transport {
        fun get(url: String, headers: Map<String, String>, timeoutSeconds: Int): HttpResult
        fun postForm(url: String, form: String, headers: Map<String, String>, timeoutSeconds: Int): HttpResult
        fun postJsonStream(url: String, json: String, headers: Map<String, String>, timeoutSeconds: Int): StreamResult
    }

    data class HttpResult(val status: Int, val body: String)
    data class StreamResult(val status: Int, val body: String)

    class OpenAiOssHttpException(val status: Int, val errorCode: String?, message: String) : IOException(message)

    /** Cancels an in-flight blocking transport call when supported (user cancellation). */
    fun cancelActiveCall() {
        (transport as? OkHttpOpenAiOssTransport)?.cancelActiveCall()
    }

    fun fetchJwks(): String {
        val result = transport.get(OpenAiOssOAuth.JWKS_URI, emptyMap(), 20)
        if (result.status !in 200..299) throw OpenAiOssHttpException(result.status, null, "JWKS request failed (${result.status})")
        return result.body
    }

    fun exchangeCode(pending: OpenAiOssOAuth.PendingAuthorization, code: String, issuedClientId: String): OpenAiOssOAuth.TokenResponse {
        val form = OpenAiOssOAuth.buildTokenExchangeForm(pending, code, issuedClientId)
        val result = transport.postForm(
            OpenAiOssOAuth.TOKEN_ENDPOINT,
            form,
            mapOf("Content-Type" to "application/x-www-form-urlencoded", "Accept" to "application/json"),
            30,
        )
        if (result.status !in 200..299) throw oauthError(result.status, result.body)
        return OpenAiOssOAuth.parseTokenResponse(result.body)
    }

    fun refresh(refreshToken: String, issuedClientId: String): OpenAiOssOAuth.TokenResponse {
        val form = OpenAiOssOAuth.buildRefreshForm(issuedClientId, refreshToken)
        val result = transport.postForm(
            OpenAiOssOAuth.TOKEN_ENDPOINT,
            form,
            mapOf("Content-Type" to "application/x-www-form-urlencoded", "Accept" to "application/json"),
            30,
        )
        if (result.status !in 200..299) throw oauthError(result.status, result.body)
        return OpenAiOssOAuth.parseTokenResponse(result.body)
    }

    fun revoke(refreshToken: String, issuedClientId: String): HttpResult {
        val form = OpenAiOssOAuth.buildRevokeForm(issuedClientId, refreshToken)
        return transport.postForm(
            OpenAiOssOAuth.REVOKE_ENDPOINT,
            form,
            mapOf("Content-Type" to "application/x-www-form-urlencoded"),
            20,
        )
    }

    data class ModelOption(val slug: String, val displayName: String)

    fun listModels(accessToken: String): List<ModelOption> {
        val result = transport.get(
            "${OpenAiOssOAuth.RESOURCE}/models",
            mapOf("Authorization" to "Bearer $accessToken", "Accept" to "application/json"),
            30,
        )
        if (result.status !in 200..299) throw apiError(result.status, result.body)
        val root = JSONObject(result.body)
        val models = root.optJSONArray("models") ?: root.optJSONArray("data")
            ?: throw OpenAiOssHttpException(result.status, null, "Model response has no model list")
        val output = ArrayList<ModelOption>(models.length())
        for (index in 0 until models.length()) {
            val item = models.optJSONObject(index) ?: continue
            if (item.optString("visibility") != "list") continue
            val slug = item.optString("slug").ifBlank { item.optString("id") }
            if (slug.isBlank()) continue
            output += ModelOption(slug, item.optString("display_name").ifBlank { slug })
        }
        return output
    }

    /** Sends one minimal Responses request with store=false and stream=true as required by the OSS flow. */
    fun responsesText(
        accessToken: String,
        model: String,
        prompt: String,
        instructions: String = "",
        timeoutSeconds: Int = 60,
        maxOutputTokens: Int? = null,
    ): String {
        val request = JSONObject().apply {
            put("model", model)
            if (instructions.isNotBlank()) put("instructions", instructions)
            put(
                "input",
                org.json.JSONArray().put(
                    JSONObject().put("role", "user").put("content", prompt),
                ),
            )
            put("store", false)
            put("stream", true)
            if (maxOutputTokens != null && maxOutputTokens > 0) put("max_output_tokens", maxOutputTokens)
        }.toString()
        val result = transport.postJsonStream(
            "${OpenAiOssOAuth.RESOURCE}/responses",
            request,
            mapOf(
                "Authorization" to "Bearer $accessToken",
                "Content-Type" to "application/json",
                "Accept" to "text/event-stream",
            ),
            timeoutSeconds.coerceIn(1, 600),
        )
        if (result.status !in 200..299) throw apiError(result.status, result.body)
        return parseResponsesSse(result.body, result.status)
    }

    /**
     * Parses a Responses API stream. A stream or HTTP 200 body only counts as success when the
     * provider reports completion AND delivers non-empty final text. Provider error envelopes
     * (both SSE events and plain JSON bodies returned with HTTP 200) are classified with their
     * error code instead of being reported as an invalid response; refusals, content filters and
     * incomplete replies get dedicated codes so the UI can distinguish them. Raw bodies are
     * never included in exceptions.
     */
    internal fun parseResponsesSse(raw: String, status: Int = 200): String {
        val trimmed = raw.trimStart()
        // Some gateways return a plain JSON error object with HTTP 200 instead of an event stream.
        if (trimmed.startsWith("{") && !raw.lineSequence().any { it.startsWith("data:") }) {
            val root = runCatching { JSONObject(trimmed) }.getOrNull()
            val error = root?.optJSONObject("error")
            if (error != null) {
                val code = error.optString("code").takeIf { it.isNotBlank() }
                    ?: error.optString("type").takeIf { it.isNotBlank() }
                throw OpenAiOssHttpException(status, normalizeCode(code), "Responses request failed")
            }
            throw OpenAiOssHttpException(status, null, "Responses response was not an event stream")
        }
        val deltas = StringBuilder()
        var completed = false
        var completedOutputText: String? = null
        var failedCode: String? = null
        var failedType: String? = null
        var failedMessage: String? = null
        var sawEvent = false

        fun classifyError(code: String?, type: String?, message: String?): String? {
            val normalizedCode = normalizeCode(code)
            val normalizedType = normalizeCode(type)
            val text = (message.orEmpty() + " " + code.orEmpty() + " " + type.orEmpty()).lowercase(java.util.Locale.ROOT)
            return when {
                normalizedCode != null -> normalizedCode
                text.contains("content_filter") || text.contains("content filter") || text.contains("content_policy") ||
                    text.contains("safety") || text.contains("moderation") -> "content_filter"
                text.contains("refusal") || text.contains("refused") -> "refusal"
                normalizedType != null -> normalizedType
                else -> "response_failed"
            }
        }

        fun responseErrorCode(response: JSONObject): String? {
            val error = response.optJSONObject("error")
            val incomplete = response.optJSONObject("incomplete_details")
            val incompleteReason = incomplete?.optString("reason")?.takeIf { it.isNotBlank() }
            val code = error?.optString("code")?.takeIf { it.isNotBlank() }
                ?: error?.optString("type")?.takeIf { it.isNotBlank() }
                ?: incompleteReason
            return classifyError(code, code, error?.optString("message"))
        }

        raw.lineSequence().forEach { line ->
            if (!line.startsWith("data:")) return@forEach
            val data = line.removePrefix("data:").trim()
            if (data.isEmpty() || data == "[DONE]") return@forEach
            val event = runCatching { JSONObject(data) }.getOrNull() ?: return@forEach
            sawEvent = true
            val type = event.optString("type")
            when (type) {
                "response.output_text.delta" -> deltas.append(event.optString("delta"))
                "response.completed" -> {
                    completed = true
                    completedOutputText = extractOutputText(event.optJSONObject("response"))
                    val status = event.optJSONObject("response")?.optString("status")
                    if (status == "incomplete") {
                        failedCode = responseErrorCode(event.optJSONObject("response") ?: JSONObject()) ?: "response_incomplete"
                    }
                }
                "response.failed" -> {
                    val response = event.optJSONObject("response")
                    failedCode = if (response != null) responseErrorCode(response) ?: "response_failed" else "response_failed"
                }
                "response.incomplete" -> {
                    val response = event.optJSONObject("response")
                    failedCode = if (response != null) responseErrorCode(response) ?: "response_incomplete" else "response_incomplete"
                }
                "response.refusal.delta" -> {
                    failedCode = "refusal"
                }
                "response.refusal.done" -> {
                    failedCode = "refusal"
                }
                "response.content_part.done" -> {
                    val part = event.optJSONObject("part")
                    if (part != null && part.optString("type") == "refusal") failedCode = "refusal"
                }
                "response.output_item.done" -> {
                    val item = event.optJSONObject("item")
                    if (item != null && item.optString("type") == "message") {
                        for (i in 0 until (item.optJSONArray("content")?.length() ?: 0)) {
                            val part = item.optJSONArray("content")?.optJSONObject(i) ?: continue
                            if (part.optString("type") == "refusal" && part.optString("refusal").isNotBlank()) failedCode = "refusal"
                        }
                    }
                }
                "error" -> {
                    val error = event.optJSONObject("error") ?: event
                    failedCode = classifyError(error.optString("code"), error.optString("type") ?: event.optString("type"), error.optString("message"))
                }
            }
        }
        if (failedCode != null) throw OpenAiOssHttpException(200, failedCode, "Responses request failed")
        if (!sawEvent && !completed) throw OpenAiOssHttpException(status, null, "Responses stream ended without response.completed")
        if (!completed) throw OpenAiOssHttpException(status, null, "Responses stream ended without response.completed")
        val text = deltas.toString().trim().ifBlank { completedOutputText?.trim().orEmpty() }
        if (text.isEmpty()) throw OpenAiOssHttpException(status, "empty_response", "Responses stream returned empty text")
        return text
    }

    private fun normalizeCode(code: String?): String? =
        code?.trim()?.takeIf { it.isNotBlank() }?.lowercase(java.util.Locale.ROOT)

    private fun extractOutputText(response: JSONObject?): String? {
        if (response == null) return null
        response.optString("output_text").takeIf { it.isNotBlank() }?.let { return it }
        val output = response.optJSONArray("output") ?: return null
        val builder = StringBuilder()
        for (i in 0 until output.length()) {
            val item = output.optJSONObject(i) ?: continue
            val content = item.optJSONArray("content") ?: continue
            for (j in 0 until content.length()) {
                val part = content.optJSONObject(j) ?: continue
                if (part.optString("type") == "output_text") builder.append(part.optString("text"))
            }
        }
        return builder.toString().takeIf { it.isNotBlank() }
    }

    private fun oauthError(status: Int, body: String): OpenAiOssHttpException {
        val error = runCatching { JSONObject(body).optJSONObject("error") }.getOrNull()
        val code = error?.optString("code")?.takeIf { it.isNotBlank() }
            ?: error?.optString("error")?.takeIf { it.isNotBlank() }
            ?: runCatching { JSONObject(body).optString("error") }.getOrNull()?.takeIf { it.isNotBlank() }
        val message = error?.optString("message")?.takeIf(String::isNotBlank) ?: "OAuth request failed ($status)"
        return OpenAiOssHttpException(status, code, message)
    }

    private fun apiError(status: Int, body: String): OpenAiOssHttpException {
        val error = runCatching { JSONObject(body).optJSONObject("error") }.getOrNull()
        val code = error?.optString("code")?.takeIf { it.isNotBlank() }
        val message = error?.optString("message")?.takeIf { it.isNotBlank() }
            ?: runCatching { JSONObject(body).optString("detail") }.getOrNull()?.takeIf { it.isNotBlank() }
            ?: "API request failed ($status)"
        return OpenAiOssHttpException(status, code, message)
    }
}
