package com.example.hoverlet.ai

import com.example.hoverlet.ai.provider.ProviderId
import com.example.hoverlet.ai.provider.ProviderRegistry
import com.example.hoverlet.settings.ApiKeyStore
import com.example.hoverlet.settings.AppSettings

/**
 * Compatibility facade over [UnifiedAiClient].
 *
 * The previous implementation hardcoded the OpenAI chat-completions shape and a Bearer
 * Authorization header, so it could not serve ANTHROPIC/GEMINI or keyless local providers.
 * All transport now goes through [UnifiedAiClient], which branches on the provider definition.
 */
class ChatApiClient(
    private val client: UnifiedAiClient = UnifiedAiClient(),
) {
    suspend fun complete(request: ChatRequest): String {
        val resolvedEndpoint = ProviderRegistry.resolveEndpoint(request.providerId, request.endpoint)
        val temperature = if (request.mode == ChatRequest.Mode.REFINE) 0.3 else 0.65
        return client.complete(
            ChatCompletionRequest(
                endpoint = resolvedEndpoint,
                apiKey = request.apiKey,
                model = request.model,
                systemPrompt = buildSystemPrompt(request),
                userContent = request.source,
                temperature = temperature,
                timeoutSeconds = request.timeoutSeconds,
                reasoningEffort = request.reasoningEffort,
                providerId = request.providerId,
            ),
        )
    }

    /** Prompt for the current mode; exported so tests and callers can assert on it. */
    internal fun buildSystemPrompt(request: ChatRequest): String = when (request.mode) {
        ChatRequest.Mode.REFINE -> Prompts.REFINE_SYSTEM + refineSuffix(request)
        ChatRequest.Mode.REPLY -> Prompts.REPLY_SYSTEM + replySuffix(request)
    }

    private fun refineSuffix(request: ChatRequest): String {
        val style = when (request.refineStyle) {
            "Minimal" -> "\nStyle: Correct only necessary errors."
            "Natural" -> "\nStyle: Use natural wording."
            "Concise" -> "\nStyle: Remove redundancy without losing meaning."
            "Professional" -> "\nStyle: Use professional wording."
            "Structured" -> "\nStyle: Improve logical organization."
            "Custom" -> "\nFollow custom refinement preferences: ${request.customRefine}"
            else -> "\nStyle: Adapt to the source."
        }
        return style
    }

    private fun replySuffix(request: ChatRequest): String {
        val style = when (request.replyStyle) {
            "Casual" -> "\nStyle: Natural everyday conversation."
            "Friendly" -> "\nStyle: Warm and approachable without exaggeration."
            "Concise" -> "\nStyle: Short and direct."
            "Professional" -> "\nStyle: Clear, courteous and professional."
            "Analytical" -> "\nStyle: Logical and substantive."
            "Custom" -> "\nFollow custom style instructions: ${request.customReply}"
            else -> "\nStyle: Adapt to context."
        }
        val language = when (request.replyLanguage) {
            "Auto" -> ""
            "Custom" -> "\nReply language: ${request.customLanguage}"
            else -> "\nReply language: ${request.replyLanguage}"
        }
        return style + language
    }
}


data class ChatRequest(
    val endpoint: String,
    val apiKey: String,
    val model: String,
    val mode: Mode,
    val source: String,
    val refineStyle: String = "Auto",
    val replyStyle: String = "Auto",
    val customRefine: String = "",
    val customReply: String = "",
    val replyLanguage: String = "Auto",
    val customLanguage: String = "",
    val reasoningEffort: String = "",
    val timeoutSeconds: Int = 60,
    val providerId: ProviderId = ProviderId.CUSTOM_OPENAI_COMPATIBLE,
) {
    enum class Mode { REFINE, REPLY }

    companion object {
        fun fromSettings(
            settings: AppSettings,
            apiKeyStore: ApiKeyStore,
            mode: Mode,
            source: String,
        ): ChatRequest = fromSettings(
            settings = settings,
            providerApiKey = apiKeyStore.read(settings.providerId, "default").orEmpty(),
            mode = mode,
            source = source,
        )

        fun fromSettings(
            settings: AppSettings,
            providerApiKey: String,
            mode: Mode,
            source: String,
        ): ChatRequest {
            val config = ProviderRegistry.resolve(settings)
            return ChatRequest(
                endpoint = config.endpoint,
                apiKey = providerApiKey,
                model = config.model,
                mode = mode,
                source = source,
                refineStyle = settings.refineStyle,
                replyStyle = settings.replyStyle,
                customRefine = settings.customRefine,
                customReply = settings.customReply,
                replyLanguage = settings.replyLanguage,
                customLanguage = settings.customLanguage,
                reasoningEffort = settings.reasoningEffort,
                timeoutSeconds = settings.timeoutSeconds,
                providerId = settings.providerId,
            )
        }
    }
}