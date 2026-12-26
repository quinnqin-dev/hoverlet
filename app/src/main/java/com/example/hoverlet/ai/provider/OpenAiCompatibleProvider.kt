package com.example.hoverlet.ai.provider

import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

class OpenAiCompatibleProvider(
    override val providerId: ProviderId,
    private val clientFactory: (Long) -> OkHttpClient = { seconds -> OkHttpClient.Builder().callTimeout(seconds, TimeUnit.SECONDS).build() },
) : AiProvider {
    override suspend fun complete(config: ProviderConfig, credential: String, request: CompletionRequest): CompletionResponse {
        if (credential.isBlank() && config.providerId !in setOf(ProviderId.OLLAMA, ProviderId.LM_STUDIO)) throw ProviderRequestException(ApiErrorKind.CONFIGURATION, "Configure API key")
        ProviderRegistry.validateEndpoint(config.providerId, config.endpoint)
        val body = JSONObject().apply {
            put("model", request.model)
            put("messages", JSONArray().apply {
                put(JSONObject().put("role", "system").put("content", request.systemMessage))
                put(JSONObject().put("role", "user").put("content", request.userMessage))
            })
            put("temperature", request.temperature)
            put("stream", false)
            if (request.reasoningEffort.isNotBlank() && config.capabilities.reasoning == CapabilitySupport.SUPPORTED) put("reasoning", JSONObject().put("effort", request.reasoningEffort))
        }.toString()
        val builder = Request.Builder().url(config.endpoint).header("Content-Type", "application/json")
        if (credential.isNotBlank()) builder.header("Authorization", "Bearer $credential")
        config.customHeaders.forEach { (key, value) -> builder.header(key, value) }
        val call = clientFactory(60).newCall(builder.post(body.toRequestBody("application/json".toMediaType())).build())
        return suspendCancellableCoroutine { continuation ->
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : okhttp3.Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (continuation.isCancelled) return
                    continuation.resumeWithException(ProviderRequestException(if (call.isCanceled()) ApiErrorKind.CANCELLED else ApiErrorKind.NETWORK, if (call.isCanceled()) "Request cancelled" else "Network request failed", e))
                }
                override fun onResponse(call: Call, response: okhttp3.Response) {
                    response.use {
                        if (continuation.isCancelled) return
                        if (!it.isSuccessful) {
                            val kind = when (it.code) { 401, 403 -> ApiErrorKind.AUTHENTICATION; 402 -> ApiErrorKind.QUOTA; 429 -> ApiErrorKind.RATE_LIMIT; in 500..599 -> ApiErrorKind.SERVICE_UNAVAILABLE; else -> ApiErrorKind.INVALID_RESPONSE }
                            continuation.resumeWithException(ProviderRequestException(kind, "Provider request failed (${it.code})")); return
                        }
                        try { continuation.resume(parse(it.body?.string().orEmpty())) }
                        catch (_: Exception) { continuation.resumeWithException(ProviderRequestException(ApiErrorKind.INVALID_RESPONSE, "Invalid provider response")) }
                    }
                }
            })
        }
    }

    private fun parse(raw: String): CompletionResponse {
        val root = JSONObject(raw)
        val choice = root.optJSONArray("choices")?.optJSONObject(0) ?: throw IllegalArgumentException()
        val truncated = choice.optString("finish_reason") == "length" || root.optString("finish_reason") == "length"
        val content = choice.optJSONObject("message")?.optString("content").orEmpty().trim()
        if (content.isEmpty()) throw IllegalArgumentException()
        return CompletionResponse(content, truncated)
    }
}
