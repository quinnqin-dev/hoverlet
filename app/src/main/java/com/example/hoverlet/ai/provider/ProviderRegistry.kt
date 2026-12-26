package com.example.hoverlet.ai.provider

import com.example.hoverlet.settings.AppSettings
import java.net.URI

class ProviderConfigurationException(message: String) : IllegalArgumentException(message)

object ProviderRegistry {
    val definitions: List<ProviderDefinition> = listOf(
        ProviderDefinition(
            ProviderId.CUSTOM_OPENAI_COMPATIBLE, "Custom Provider", ProviderGroup.CUSTOM, "", AuthMethod.BEARER_API_KEY,
            Protocol.CUSTOM, "", modelsPath = "/models",
            ProviderCapabilities(modelList = CapabilitySupport.VERIFY, status = ProviderSupportStatus.BETA),
        ),
        ProviderDefinition(
            ProviderId.OPENAI, "OpenAI", ProviderGroup.API_KEY, "https://api.openai.com/v1", AuthMethod.BEARER_API_KEY,
            Protocol.OPENAI_CHAT, "gpt-4o-mini", capabilities = ProviderCapabilities(modelList = CapabilitySupport.SUPPORTED, status = ProviderSupportStatus.BETA),
        ),
        ProviderDefinition(
            ProviderId.DEEPSEEK, "DeepSeek", ProviderGroup.API_KEY, "https://api.deepseek.com", AuthMethod.BEARER_API_KEY,
            Protocol.OPENAI_CHAT, "deepseek-flash", capabilities = ProviderCapabilities(modelList = CapabilitySupport.SUPPORTED, status = ProviderSupportStatus.BETA),
        ),
        ProviderDefinition(
            ProviderId.OPENROUTER, "OpenRouter", ProviderGroup.API_KEY, "https://openrouter.ai/api/v1", AuthMethod.BEARER_API_KEY,
            Protocol.OPENAI_CHAT, "", capabilities = ProviderCapabilities(reasoning = CapabilitySupport.SUPPORTED, modelList = CapabilitySupport.SUPPORTED, status = ProviderSupportStatus.BETA),
        ),
        ProviderDefinition(ProviderId.ANTHROPIC, "Anthropic", ProviderGroup.API_KEY, "https://api.anthropic.com", AuthMethod.X_API_KEY, Protocol.ANTHROPIC_MESSAGES, "claude-sonnet-4-5", modelsPath = null),
        ProviderDefinition(ProviderId.GEMINI, "Google Gemini", ProviderGroup.API_KEY, "https://generativelanguage.googleapis.com", AuthMethod.BEARER_API_KEY, Protocol.GEMINI_NATIVE, "gemini-2.5-flash", modelsPath = null),
        ProviderDefinition(ProviderId.NVIDIA_NIM, "NVIDIA NIM", ProviderGroup.API_KEY, "https://integrate.api.nvidia.com/v1", AuthMethod.BEARER_API_KEY, Protocol.OPENAI_CHAT, "meta/llama-3.1-8b-instruct"),
        ProviderDefinition(ProviderId.GROQ, "Groq", ProviderGroup.API_KEY, "https://api.groq.com/openai/v1", AuthMethod.BEARER_API_KEY, Protocol.OPENAI_CHAT, "llama-3.3-70b-versatile"),
        ProviderDefinition(ProviderId.XAI, "xAI", ProviderGroup.API_KEY, "https://api.x.ai/v1", AuthMethod.BEARER_API_KEY, Protocol.OPENAI_CHAT, "grok-3-mini"),
        ProviderDefinition(ProviderId.KILO_GATEWAY, "Kilo Gateway", ProviderGroup.API_KEY, "https://api.kilo.ai/api/gateway", AuthMethod.BEARER_API_KEY, Protocol.OPENAI_CHAT, ""),
        ProviderDefinition(ProviderId.OLLAMA, "Ollama", ProviderGroup.LOCAL, "http://127.0.0.1:11434/v1", AuthMethod.NONE, Protocol.OLLAMA, "llama3.2", modelsPath = "/models"),
        ProviderDefinition(ProviderId.LM_STUDIO, "LM Studio", ProviderGroup.LOCAL, "http://127.0.0.1:1234/v1", AuthMethod.NONE, Protocol.OPENAI_CHAT, "", modelsPath = "/models"),
    )

    fun definition(id: ProviderId): ProviderDefinition = definitions.firstOrNull { it.id == id }
        ?: throw ProviderConfigurationException("Unknown provider")

    fun defaultConfig(id: ProviderId): ProviderConfig {
        val d = definition(id)
        return ProviderConfig(id, endpoint = d.defaultBaseUrl, model = d.defaultModel, protocol = d.protocol, capabilities = d.capabilities)
    }

    /**
     * Resolves non-secret settings consistently for UI previews and runtime requests.
     * When [useSubscriptionModel] is true (OpenAI ChatGPT subscription mode), the model chosen
     * from subscription model discovery is used without touching the API-key model configuration.
     *
     * Fails closed with [ProviderConfigurationException] when subscription mode is requested but
     * no discovered subscription model is stored: falling back to the API-key model there would
     * send an unverified model to the ChatGPT subscription endpoint.
     */
    fun resolve(
        settings: AppSettings,
        providerId: ProviderId = settings.providerId,
        useSubscriptionModel: Boolean = false,
    ): ProviderConfig {
        val d = definition(providerId)
        if (useSubscriptionModel && providerId == ProviderId.OPENAI && settings.openAiSubscriptionModel.isBlank()) {
            throw ProviderConfigurationException(
                "OpenAI ChatGPT subscription mode requires a discovered model; select one in Settings",
            )
        }
        val scoped = settings.providerConfigurations[providerId]
        val isSelectedLegacyProvider = providerId == settings.providerId &&
            (providerId == ProviderId.CUSTOM_OPENAI_COMPATIBLE || d.group == ProviderGroup.LOCAL)
        val legacyEndpoint = if (providerId == ProviderId.CUSTOM_OPENAI_COMPATIBLE && isSelectedLegacyProvider) settings.apiUrl else null
        val legacyModel = if (isSelectedLegacyProvider) settings.model else null
        val endpoint = resolveEndpoint(providerId, scoped?.endpoint ?: legacyEndpoint ?: d.defaultBaseUrl)
        val subscriptionModel = settings.openAiSubscriptionModel.takeIf {
            providerId == ProviderId.OPENAI && useSubscriptionModel
        }
        val model = subscriptionModel ?: (scoped?.model ?: legacyModel)?.takeIf(String::isNotBlank)
            ?: d.defaultModel
        return ProviderConfig(providerId, endpoint = endpoint, model = model, protocol = d.protocol, capabilities = d.capabilities)
    }

    fun validateEndpoint(providerId: ProviderId, endpoint: String) {
        val uri = runCatching { URI(endpoint.trim()) }.getOrNull()
            ?: throw ProviderConfigurationException("Invalid provider URL")
        val scheme = uri.scheme?.lowercase()
        val local = uri.host in setOf("127.0.0.1", "localhost", "::1") || uri.host?.endsWith(".local") == true
        if (scheme != "https" && !(local && scheme == "http")) {
            throw ProviderConfigurationException("Use HTTPS for cloud providers")
        }
        if (providerId == ProviderId.CUSTOM_OPENAI_COMPATIBLE && endpoint.isBlank()) {
            throw ProviderConfigurationException("Configure a provider URL")
        }
    }

    /** Applies the provider endpoint policy to direct request callers too. */
    fun resolveEndpoint(providerId: ProviderId, requestedEndpoint: String): String {
        val d = definition(providerId)
        return if (providerId == ProviderId.CUSTOM_OPENAI_COMPATIBLE) {
            requestedEndpoint.ifBlank { d.defaultBaseUrl }
        } else {
            d.defaultBaseUrl
        }
    }

    /** True for loopback or explicitly local network endpoints. */
    fun isLocalEndpoint(endpoint: String): Boolean {
        val uri = runCatching { URI(endpoint.trim()) }.getOrNull() ?: return false
        val host = uri.host?.lowercase() ?: return false
        val bare = host.removePrefix("[").removeSuffix("]")
        return bare == "127.0.0.1" || bare == "localhost" || bare == "::1" || bare.endsWith(".local")
    }

    /** Only providers declared keyless may omit credentials. */
    fun requiresCredentials(definition: ProviderDefinition): Boolean =
        definition.authMethod != AuthMethod.NONE
}
