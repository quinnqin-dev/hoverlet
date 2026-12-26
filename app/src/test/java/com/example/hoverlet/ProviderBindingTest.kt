package com.example.hoverlet

import com.example.hoverlet.ai.provider.ApiErrorKind
import com.example.hoverlet.ai.provider.ProviderId
import com.example.hoverlet.diagnostics.AiConnectionStatus
import com.example.hoverlet.diagnostics.AiDiagnosticsStateFactory
import com.example.hoverlet.diagnostics.ProviderBindingResolver
import com.example.hoverlet.diagnostics.ProviderConfigFingerprint
import com.example.hoverlet.diagnostics.ProviderConnectionFormatter
import com.example.hoverlet.diagnostics.ProviderConnectionTester
import com.example.hoverlet.diagnostics.ProviderRequestKind
import com.example.hoverlet.diagnostics.ProviderVerification
import com.example.hoverlet.settings.AppSettings
import com.example.hoverlet.settings.OpenAiConnectionModes
import com.example.hoverlet.settings.ProviderScopedSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Regression coverage for the single shared AI binding/status resolver. */
class ProviderBindingTest {
    private val openAiSettings = AppSettings(
        providerId = ProviderId.OPENAI,
        providerConfigurations = mapOf(ProviderId.OPENAI to ProviderScopedSettings(endpoint = "https://api.openai.com/v1", model = "gpt-test")),
    )

    @Before fun reset() {
        ProviderVerification.invalidate()
    }

    @Test fun credentialVersionChangesFingerprintEvenForEqualPresence() {
        val oldVersion = "version-a"
        val newVersion = "version-b"
        val first = ProviderBindingResolver.resolve(openAiSettings, ProviderId.OPENAI, hasStoredApiKey = true, credentialPresent = true, credentialVersion = oldVersion)
        val second = ProviderBindingResolver.resolve(openAiSettings, ProviderId.OPENAI, hasStoredApiKey = true, credentialPresent = true, credentialVersion = newVersion)
        assertNotEquals(
            "A same-length credential replacement must invalidate the binding",
            first.configVersion,
            second.configVersion,
        )
        // Removing the credential also changes the fingerprint.
        val absent = ProviderBindingResolver.resolve(openAiSettings, ProviderId.OPENAI, hasStoredApiKey = false, credentialPresent = false)
        assertNotEquals(first.configVersion, absent.configVersion)
        assertFalse(first.configVersion.contains("gpt-test"))
        assertFalse(first.configVersion.contains(oldVersion))
        assertEquals(ProviderConfigFingerprint.of(ProviderId.OPENAI, "https://api.openai.com/v1", "gpt-test", true, oldVersion), first.configVersion)
    }

    @Test fun bindingChangesWithProviderEndpointModelModeAndVersion() {
        val base = ProviderBindingResolver.resolve(openAiSettings, ProviderId.OPENAI, hasStoredApiKey = true, credentialPresent = true, credentialVersion = "v1")
        val otherModel = base.copy(model = "gpt-other")
        val otherEndpoint = base.copy(endpoint = "https://api.openai.com/v2")
        val otherProvider = ProviderBindingResolver.resolve(openAiSettings, ProviderId.DEEPSEEK, hasStoredApiKey = true, credentialPresent = true, credentialVersion = "v1")
        assertNotEquals(ProviderConfigFingerprint.of(ProviderId.OPENAI, base.endpoint, base.model, true, "v1"), otherProvider.configVersion)
        assertNotEquals(base.configVersion, ProviderConfigFingerprint.of(ProviderId.OPENAI, otherModel.endpoint, otherModel.model, true, "v1"))
        assertNotEquals(base.configVersion, ProviderConfigFingerprint.of(ProviderId.OPENAI, otherEndpoint.endpoint, otherEndpoint.model, true, "v1"))
    }

    @Test fun strictBindingMismatchHidesStatusOnEverySurface() {
        val version = ProviderBindingResolver.resolve(openAiSettings, ProviderId.OPENAI, hasStoredApiKey = true, credentialPresent = true, credentialVersion = "v1").configVersion
        val gen = ProviderVerification.begin(ProviderId.OPENAI, 100L, configVersion = version, connectionMode = OpenAiConnectionModes.API_KEY)
        ProviderVerification.complete(gen, true, atMillis = 2_150L, expectedConfigVersion = version)
        val state = AiDiagnosticsStateFactory.from(
            settings = openAiSettings,
            snapshot = ProviderVerification.state.value,
            credentialPresent = true,
            hasStoredApiKey = true,
            credentialVersion = "v1",
        )
        assertEquals(AiConnectionStatus.SUCCESS, state.status)
        assertEquals("2.05 s", state.durationText)
        assertTrue(state.bindingMatches)

        // Same provider/endpoint/model but a rotated credential version must no longer match.
        val rotated = AiDiagnosticsStateFactory.from(
            settings = openAiSettings,
            snapshot = ProviderVerification.state.value,
            credentialPresent = true,
            hasStoredApiKey = true,
            credentialVersion = "v2",
        )
        assertEquals(AiConnectionStatus.UNVERIFIED, rotated.status)
        assertFalse(rotated.bindingMatches)

        // An empty snapshot version must never wildcard-match.
        val emptySnapshot = ProviderVerification.begin(ProviderId.OPENAI, 100L, configVersion = "", connectionMode = OpenAiConnectionModes.API_KEY)
        ProviderVerification.complete(emptySnapshot, true, atMillis = 150L)
        val emptyState = AiDiagnosticsStateFactory.from(
            settings = openAiSettings,
            snapshot = ProviderVerification.state.value,
            credentialPresent = true,
            hasStoredApiKey = true,
            credentialVersion = "v1",
        )
        assertEquals(AiConnectionStatus.UNVERIFIED, emptyState.status)
        assertFalse(emptyState.bindingMatches)
    }

    @Test fun realInferenceFailureReplacesHistoricalSuccessAndCancelledIsVisible() {
        val version = ProviderBindingResolver.resolve(openAiSettings, ProviderId.OPENAI, hasStoredApiKey = true, credentialPresent = true, credentialVersion = "v1").configVersion
        val test = ProviderVerification.begin(ProviderId.OPENAI, 100L, configVersion = version, requestKind = ProviderRequestKind.CONNECTION_TEST)
        assertTrue(ProviderVerification.complete(test, true, atMillis = 1_000L, expectedConfigVersion = version))
        assertEquals(AiConnectionStatus.SUCCESS, AiDiagnosticsStateFactory.from(openAiSettings, ProviderVerification.state.value, credentialPresent = true, hasStoredApiKey = true, credentialVersion = "v1").status)

        val handle = ProviderVerification.beginRequest(ProviderId.OPENAI, version, OpenAiConnectionModes.API_KEY, atMillis = 5_000L)
        assertTrue(ProviderVerification.completeRequest(handle, false, ApiErrorKind.AUTHENTICATION, 120L, 5_120L))
        val failed = AiDiagnosticsStateFactory.from(openAiSettings, ProviderVerification.state.value, credentialPresent = true, hasStoredApiKey = true, credentialVersion = "v1")
        assertEquals(AiConnectionStatus.FAILURE, failed.status)
        assertEquals(ApiErrorKind.AUTHENTICATION, failed.errorKind)
        assertEquals("0.12 s", failed.durationText)

        val cancelHandle = ProviderVerification.beginRequest(ProviderId.OPENAI, version, OpenAiConnectionModes.API_KEY, atMillis = 6_000L)
        assertTrue(ProviderVerification.completeRequestCancelled(cancelHandle, atMillis = 6_050L))
        val cancelled = AiDiagnosticsStateFactory.from(openAiSettings, ProviderVerification.state.value, credentialPresent = true, hasStoredApiKey = true, credentialVersion = "v1")
        assertEquals(AiConnectionStatus.CANCELLED, cancelled.status)
        assertEquals(ApiErrorKind.CANCELLED, cancelled.errorKind)
    }

    @Test fun secondsFormatterUsedForDiagnosticsDetailStrings() {
        assertEquals("0.00 s", ProviderConnectionFormatter.formatSeconds(0L))
        assertEquals("1.34 s", ProviderConnectionFormatter.formatSeconds(1340L))
        assertEquals("12.30 s", ProviderConnectionFormatter.formatSeconds(12_300L))
        assertEquals("1.00 s", ProviderConnectionFormatter.formatSeconds(999L))
    }

    @Test fun subscriptionBindingUsesSessionVersionNotTokenLength() {
        val subscription = openAiSettings.copy(
            openAiConnectionMode = OpenAiConnectionModes.CHATGPT_SUBSCRIPTION,
            openAiSubscriptionModel = "gpt-chat-a",
        )
        val first = ProviderBindingResolver.resolve(subscription, ProviderId.OPENAI, hasStoredApiKey = false, credentialPresent = true, credentialVersion = "session-1")
        val samePresenceDifferentVersion = ProviderBindingResolver.resolve(subscription, ProviderId.OPENAI, hasStoredApiKey = false, credentialPresent = true, credentialVersion = "session-2")
        assertNotEquals(first.configVersion, samePresenceDifferentVersion.configVersion)
        assertEquals(OpenAiConnectionModes.CHATGPT_SUBSCRIPTION, first.connectionMode)
        assertEquals("gpt-chat-a", first.model)
        val apiKey = ProviderBindingResolver.resolve(subscription.copy(openAiConnectionMode = OpenAiConnectionModes.API_KEY), ProviderId.OPENAI, hasStoredApiKey = true, credentialPresent = true, credentialVersion = "session-1")
        assertNotEquals(first.configVersion, apiKey.configVersion)
    }

    @Test fun testerConfigVersionMatchesResolverWithVersion() {
        val version = ProviderBindingResolver.resolve(openAiSettings, ProviderId.OPENAI, hasStoredApiKey = true, credentialPresent = true, credentialVersion = "v9").configVersion
        assertEquals(version, ProviderConnectionTester.configVersion(ProviderId.OPENAI, openAiSettings, credentialPresent = true, credentialVersion = "v9"))
    }
}
