package com.example.hoverlet.ai.provider

data class CompletionRequest(
    val systemMessage: String,
    val userMessage: String,
    val model: String,
    val temperature: Double,
    val reasoningEffort: String = "",
)

data class CompletionResponse(val content: String, val truncated: Boolean = false)

enum class ApiErrorKind {
    AUTHENTICATION, RATE_LIMIT, QUOTA, MODEL_UNAVAILABLE, SERVICE_UNAVAILABLE, TIMEOUT, NETWORK,
    INVALID_RESPONSE, CANCELLED, CONFIGURATION, CONTENT_FILTER, TRUNCATED, PROVIDER_ERROR,
}

class ProviderRequestException(val kind: ApiErrorKind, message: String, cause: Throwable? = null) : java.io.IOException(message, cause)

interface AiProvider {
    val providerId: ProviderId
    suspend fun complete(config: ProviderConfig, credential: String, request: CompletionRequest): CompletionResponse
}
