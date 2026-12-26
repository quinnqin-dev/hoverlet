package com.example.hoverlet.diagnostics

import com.example.hoverlet.ai.ChatCompletionRequest
import com.example.hoverlet.ai.ProviderRequestFactory
import com.example.hoverlet.ai.UnifiedAiClient
import com.example.hoverlet.ai.oauth.OpenAiOssCredentialStore
import com.example.hoverlet.ai.oauth.OpenAiOssSubscriptionClient
import com.example.hoverlet.ai.provider.ApiErrorKind
import com.example.hoverlet.ai.provider.ProviderId
import com.example.hoverlet.ai.provider.ProviderRegistry
import com.example.hoverlet.settings.ApiKeyStore
import com.example.hoverlet.settings.AppSettings
import com.example.hoverlet.settings.OpenAiConnectionModes
import com.example.hoverlet.settings.resolvedOpenAiConnectionMode

/** Pure display formatting shared by Settings, App Diagnostics and the overlay diagnostics panel. */
object ProviderConnectionFormatter {
    /** Always seconds with two decimals, e.g. 8910 ms -> "8.91 s". */
    fun formatSeconds(durationMillis: Long?): String {
        val seconds = (durationMillis ?: 0L).coerceAtLeast(0L) / 1000.0
        return String.format(java.util.Locale.US, "%.2f s", seconds)
    }
}

/**
 * Complete, non-secret identity of a provider configuration binding: provider, connection mode,
 * resolved endpoint and model, credential presence and an opaque credential version. It is
 * derived by one resolver so Provider settings, App Diagnostics, overlay Diagnostics and every
 * request share exactly the same binding and fingerprint.
 */
data class ProviderBinding(
    val providerId: ProviderId,
    val providerName: String,
    val connectionMode: String,
    val endpoint: String,
    val model: String,
    val credentialPresent: Boolean,
    val credentialVersion: String,
    val configured: Boolean,
    val configVersion: String,
)

/**
 * Single source of truth for binding resolution. Credential version is an opaque identifier
 * rotated whenever a credential is saved or a new subscription session is connected; it is
 * never derived from secret length or content and never logged.
 */
object ProviderBindingResolver {
    const val PROFILE = "default"
    private val safeModelPattern = Regex("[A-Za-z0-9._:@/+\\-]{1,64}")

    fun hasStoredApiKey(apiKeyStore: ApiKeyStore, providerId: ProviderId): Boolean =
        runCatching { apiKeyStore.hasStoredCredential(providerId, PROFILE) }.getOrDefault(false)

    fun apiKeyCredentialVersion(apiKeyStore: ApiKeyStore, providerId: ProviderId): String =
        runCatching { apiKeyStore.credentialVersion(providerId, PROFILE) }.getOrDefault("")

    fun subscriptionConnected(apiKeyStore: ApiKeyStore): Boolean =
        runCatching { OpenAiOssCredentialStore(apiKeyStore).hasTokens(PROFILE) }.getOrDefault(false)

    fun subscriptionCredentialVersion(apiKeyStore: ApiKeyStore): String = runCatching {
        val store = OpenAiOssCredentialStore(apiKeyStore)
        if (!store.hasTokens(PROFILE)) "" else store.readMetadata(PROFILE).effectiveCredentialVersion().orEmpty()
    }.getOrDefault("")

    /** Resolves the binding from real persisted settings + credential stores (production path). */
    fun resolveWithStore(
        settings: AppSettings,
        apiKeyStore: ApiKeyStore,
        providerId: ProviderId = settings.providerId,
    ): ProviderBinding {
        val hasApiKey = hasStoredApiKey(apiKeyStore, providerId)
        val mode = if (providerId == ProviderId.OPENAI) {
            settings.resolvedOpenAiConnectionMode(hasApiKey)
        } else {
            OpenAiConnectionModes.API_KEY
        }
        val subscription = providerId == ProviderId.OPENAI && mode == OpenAiConnectionModes.CHATGPT_SUBSCRIPTION
        val present = if (subscription) subscriptionConnected(apiKeyStore) else hasApiKey
        val version = when {
            !present -> ""
            subscription -> subscriptionCredentialVersion(apiKeyStore)
            else -> apiKeyCredentialVersion(apiKeyStore, providerId)
        }
        return resolve(
            settings = settings,
            providerId = providerId,
            hasStoredApiKey = hasApiKey,
            credentialPresent = present,
            credentialVersion = version,
        )
    }

    /** Pure resolver used by tests and any surface that already knows credential presence/version. */
    fun resolve(
        settings: AppSettings,
        providerId: ProviderId,
        hasStoredApiKey: Boolean,
        credentialPresent: Boolean,
        credentialVersion: String = "",
    ): ProviderBinding {
        val definition = runCatching { ProviderRegistry.definition(providerId) }.getOrNull()
        val connectionMode = if (providerId == ProviderId.OPENAI) {
            settings.resolvedOpenAiConnectionMode(hasStoredApiKey)
        } else {
            OpenAiConnectionModes.API_KEY
        }
        val useSubscription = providerId == ProviderId.OPENAI && connectionMode == OpenAiConnectionModes.CHATGPT_SUBSCRIPTION
        val config = runCatching {
            ProviderRegistry.resolve(settings, providerId, useSubscriptionModel = useSubscription)
        }.getOrNull()
        val effectiveCredential = when {
            useSubscription -> credentialPresent
            providerId == ProviderId.OPENAI -> hasStoredApiKey
            else -> credentialPresent
        }
        val effectiveVersion = if (effectiveCredential) credentialVersion.trim() else ""
        val endpoint = config?.endpoint.orEmpty().trim()
        val model = config?.model.orEmpty().trim()
        val configured = definition != null && config != null && endpoint.isNotBlank() && model.isNotBlank() &&
            (!ProviderRegistry.requiresCredentials(definition) || effectiveCredential)
        val configVersion = ProviderConfigFingerprint.of(
            providerId = providerId,
            endpoint = endpoint,
            model = model,
            credentialPresent = effectiveCredential,
            credentialVersion = effectiveVersion,
            connectionMode = connectionMode,
        )
        return ProviderBinding(
            providerId = providerId,
            providerName = definition?.displayName ?: providerId.serialized,
            connectionMode = connectionMode,
            endpoint = endpoint,
            model = model,
            credentialPresent = effectiveCredential,
            credentialVersion = effectiveVersion,
            configured = configured,
            configVersion = configVersion,
        )
    }

    fun safeModelLabel(binding: ProviderBinding): String =
        binding.model.trim().takeIf { safeModelPattern.matches(it) } ?: "custom"
}

/**
 * Shared connection tester used by Settings and any future surface. It sends one short fixed
 * inference request ("Reply with OK.") through the same request factory, client and response
 * parser as normal inference, with a bounded output cap that still leaves room for providers
 * that emit reasoning tokens before the final text. It never includes user text.
 */
object ProviderConnectionTester {
    const val TEST_PROMPT = "Reply with OK."
    const val TEST_TIMEOUT_SECONDS = 15
    const val TEST_MAX_OUTPUT_TOKENS = 512

    sealed interface Outcome {
        data object Success : Outcome
        data class Failure(val kind: ApiErrorKind) : Outcome
    }

    suspend fun test(
        providerId: ProviderId,
        settings: AppSettings,
        apiKeyStore: ApiKeyStore,
        client: UnifiedAiClient = UnifiedAiClient(),
        subscriptionClient: OpenAiOssSubscriptionClient? = null,
    ): Outcome = try {
        val binding = ProviderBindingResolver.resolveWithStore(settings, apiKeyStore, providerId)
        val useSubscription = binding.connectionMode == OpenAiConnectionModes.CHATGPT_SUBSCRIPTION
        val config = try {
            ProviderRegistry.resolve(settings, providerId, useSubscriptionModel = useSubscription)
        } catch (_: com.example.hoverlet.ai.provider.ProviderConfigurationException) {
            return Outcome.Failure(ApiErrorKind.CONFIGURATION)
        }
        val request: ChatCompletionRequest = ProviderRequestFactory.build(
            config = config,
            apiKey = if (useSubscription) "" else runCatching { apiKeyStore.read(providerId, ProviderBindingResolver.PROFILE) }.getOrNull().orEmpty(),
            systemPrompt = "",
            userContent = TEST_PROMPT,
            temperature = 0.4,
            timeoutSeconds = TEST_TIMEOUT_SECONDS,
            reasoningEffort = "",
            maxOutputTokens = TEST_MAX_OUTPUT_TOKENS,
        )
        if (useSubscription) {
            val subscription = subscriptionClient ?: OpenAiOssSubscriptionClient(OpenAiOssCredentialStore(apiKeyStore))
            subscription.complete(request)
        } else {
            client.complete(request)
        }
        Outcome.Success
    } catch (failure: kotlinx.coroutines.CancellationException) {
        throw failure
    } catch (failure: Throwable) {
        Outcome.Failure(ProviderVerification.errorKind(failure))
    }

    /**
     * Opaque fingerprint of the binding, derived from the shared resolver. [credentialVersion]
     * is the opaque store version; callers with an [ApiKeyStore] should use
     * [ProviderBindingResolver.resolveWithStore] instead of passing presence booleans directly.
     */
    fun configVersion(
        providerId: ProviderId,
        settings: AppSettings,
        credentialPresent: Boolean,
        hasStoredApiKey: Boolean = credentialPresent,
        credentialVersion: String = "",
    ): String = ProviderBindingResolver.resolve(
        settings = settings,
        providerId = providerId,
        hasStoredApiKey = hasStoredApiKey,
        credentialPresent = credentialPresent,
        credentialVersion = credentialVersion,
    ).configVersion
}

enum class AiConnectionStatus { UNVERIFIED, RUNNING, SUCCESS, FAILURE, CANCELLED }

/** Shared non-secret AI state read by provider settings, App Diagnostics and overlay diagnostics. */
data class AiDiagnosticsState(
    val providerId: ProviderId,
    val providerName: String,
    val connectionMode: String,
    val model: String,
    val configured: Boolean,
    val status: AiConnectionStatus,
    val errorKind: ApiErrorKind?,
    val durationMillis: Long?,
    val requestKind: ProviderRequestKind,
    val bindingMatches: Boolean,
) {
    val durationText: String get() = ProviderConnectionFormatter.formatSeconds(durationMillis)
    val isRunning: Boolean get() = status == AiConnectionStatus.RUNNING
}

object AiDiagnosticsStateFactory {
    /**
     * Compatibility entry point for callers/tests that pass credential presence directly.
     * Production surfaces should use [fromStore] so credential versions come from the stores.
     */
    fun from(
        settings: AppSettings,
        snapshot: ProviderVerificationSnapshot,
        credentialPresent: Boolean,
        providerId: ProviderId = settings.providerId,
        hasStoredApiKey: Boolean = credentialPresent,
        credentialVersion: String = "",
    ): AiDiagnosticsState = fromBinding(
        snapshot = snapshot,
        binding = ProviderBindingResolver.resolve(
            settings = settings,
            providerId = providerId,
            hasStoredApiKey = hasStoredApiKey,
            credentialPresent = credentialPresent,
            credentialVersion = credentialVersion,
        ),
    )

    fun fromStore(
        settings: AppSettings,
        snapshot: ProviderVerificationSnapshot,
        apiKeyStore: ApiKeyStore,
        providerId: ProviderId = settings.providerId,
    ): AiDiagnosticsState = fromBinding(
        snapshot = snapshot,
        binding = ProviderBindingResolver.resolveWithStore(settings, apiKeyStore, providerId),
    )

    fun fromBinding(
        snapshot: ProviderVerificationSnapshot,
        binding: ProviderBinding,
    ): AiDiagnosticsState {
        val providerId = binding.providerId
        val bindingMatches = snapshot.providerId == providerId &&
            snapshot.isCurrent &&
            snapshot.configVersion.isNotEmpty() &&
            snapshot.configVersion == binding.configVersion &&
            snapshot.connectionMode == binding.connectionMode
        val status = when {
            !bindingMatches -> AiConnectionStatus.UNVERIFIED
            snapshot.status == ProviderVerificationStatus.RUNNING -> AiConnectionStatus.RUNNING
            snapshot.status == ProviderVerificationStatus.SUCCESS -> AiConnectionStatus.SUCCESS
            snapshot.status == ProviderVerificationStatus.FAILURE && snapshot.errorKind == ApiErrorKind.CANCELLED -> AiConnectionStatus.CANCELLED
            snapshot.status == ProviderVerificationStatus.FAILURE -> AiConnectionStatus.FAILURE
            else -> AiConnectionStatus.UNVERIFIED
        }
        return AiDiagnosticsState(
            providerId = providerId,
            providerName = binding.providerName,
            connectionMode = binding.connectionMode,
            model = ProviderBindingResolver.safeModelLabel(binding),
            configured = binding.configured,
            status = status,
            errorKind = if (status == AiConnectionStatus.FAILURE || status == AiConnectionStatus.CANCELLED) snapshot.errorKind else null,
            durationMillis = if (status == AiConnectionStatus.SUCCESS || status == AiConnectionStatus.FAILURE || status == AiConnectionStatus.CANCELLED) snapshot.durationMillis else null,
            requestKind = if (bindingMatches) snapshot.lastRequestKind else ProviderRequestKind.NONE,
            bindingMatches = bindingMatches,
        )
    }
}
