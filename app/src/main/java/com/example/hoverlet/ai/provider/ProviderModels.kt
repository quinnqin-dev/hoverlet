package com.example.hoverlet.ai.provider

enum class ProviderId(val serialized: String) {
    CUSTOM_OPENAI_COMPATIBLE("custom_openai_compatible"),
    OPENAI("openai"),
    DEEPSEEK("deepseek"),
    OPENROUTER("openrouter"),
    ANTHROPIC("anthropic"),
    GEMINI("gemini"),
    NVIDIA_NIM("nvidia_nim"),
    GROQ("groq"),
    XAI("xai"),
    KILO_GATEWAY("kilo_gateway"),
    OLLAMA("ollama"),
    LM_STUDIO("lm_studio");

    companion object {
        fun fromSerialized(value: String): ProviderId? = entries.firstOrNull { it.serialized == value }
    }
}

enum class ProviderGroup { SUBSCRIPTION, API_KEY, CUSTOM, LOCAL }
enum class Protocol { OPENAI_CHAT, ANTHROPIC_MESSAGES, GEMINI_NATIVE, OLLAMA, CUSTOM }
enum class AuthMethod { BEARER_API_KEY, X_API_KEY, NONE, OAUTH_RESEARCH }
enum class ProviderSupportStatus { VERIFIED, BETA, EXPERIMENTAL, UNSUPPORTED }
enum class CapabilitySupport { SUPPORTED, UNSUPPORTED, VERIFY }

data class ProviderCapabilities(
    val reasoning: CapabilitySupport = CapabilitySupport.UNSUPPORTED,
    val streaming: CapabilitySupport = CapabilitySupport.VERIFY,
    val modelList: CapabilitySupport = CapabilitySupport.VERIFY,
    val status: ProviderSupportStatus = ProviderSupportStatus.EXPERIMENTAL,
)

data class ProviderDefinition(
    val id: ProviderId,
    val displayName: String,
    val group: ProviderGroup,
    val defaultBaseUrl: String,
    val authMethod: AuthMethod,
    val protocol: Protocol,
    val defaultModel: String,
    val modelsPath: String? = "/models",
    val capabilities: ProviderCapabilities = ProviderCapabilities(),
)

data class ProviderConfig(
    val providerId: ProviderId,
    val profileId: String = "default",
    val endpoint: String,
    val model: String,
    val protocol: Protocol,
    val reasoningEffort: String = "",
    val customHeaders: Map<String, String> = emptyMap(),
    val capabilities: ProviderCapabilities = ProviderCapabilities(),
)
