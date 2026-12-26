package com.example.hoverlet

import com.example.hoverlet.ai.provider.ApiErrorKind
import com.example.hoverlet.ai.provider.ProviderId
import com.example.hoverlet.diagnostics.AiConnectionStatus
import com.example.hoverlet.diagnostics.AiDiagnosticsStateFactory
import com.example.hoverlet.diagnostics.OverlayDiagnosticsPolicy
import com.example.hoverlet.diagnostics.ProviderConfigFingerprint
import com.example.hoverlet.diagnostics.ProviderConnectionFormatter
import com.example.hoverlet.diagnostics.ProviderConnectionTester
import com.example.hoverlet.diagnostics.ProviderRequestKind
import com.example.hoverlet.diagnostics.ProviderVerification
import com.example.hoverlet.diagnostics.ProviderVerificationStatus
import com.example.hoverlet.settings.AppSettings
import com.example.hoverlet.settings.ProviderScopedSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class Phase4ProviderDiagnosticsTest {
    private val settings = AppSettings(
        providerId = ProviderId.OPENAI,
        providerConfigurations = mapOf(ProviderId.OPENAI to ProviderScopedSettings(endpoint = "https://api.openai.com/v1", model = "gpt-4o-mini")),
    )

    @Test fun secondsFormatterAlwaysUsesTwoDecimals() {
        assertEquals("8.91 s", ProviderConnectionFormatter.formatSeconds(8910L))
        assertEquals("0.00 s", ProviderConnectionFormatter.formatSeconds(0L))
        assertEquals("15.00 s", ProviderConnectionFormatter.formatSeconds(15000L))
        assertEquals("0.50 s", ProviderConnectionFormatter.formatSeconds(500L))
    }

    @Test fun configVersionChangesWithEndpointModelAndCredentialPresence() {
        val base = ProviderConnectionTester.configVersion(ProviderId.OPENAI, settings, credentialPresent = true)
        val withDifferentModel = ProviderConnectionTester.configVersion(
            ProviderId.OPENAI,
            settings.copy(providerConfigurations = mapOf(ProviderId.OPENAI to ProviderScopedSettings("https://api.openai.com/v1", "gpt-4o"))),
            credentialPresent = true,
        )
        val withoutCredential = ProviderConnectionTester.configVersion(ProviderId.OPENAI, settings, credentialPresent = false)
        assertNotEquals(base, withDifferentModel)
        assertNotEquals(base, withoutCredential)
        assertTrue(base.isNotBlank())
        assertFalse(base.contains("sk-"))
        // A different endpoint/model must change the fingerprint prefix, and the fingerprint
        // must be deterministic for identical input.
        assertNotEquals(ProviderConfigFingerprint.of(ProviderId.OPENAI, "https://api.openai.com/v1", "gpt-4o-mini", true),
            ProviderConfigFingerprint.of(ProviderId.OPENAI, "https://api.openai.com/v1", "gpt-4o", true))
        assertEquals(ProviderConfigFingerprint.of(ProviderId.OPENAI, "https://api.openai.com/v1", "gpt-4o-mini", true), base)
    }

    @Test fun staleConfigVersionCannotCompleteOrOverwriteNewStatus() {
        ProviderVerification.invalidate()
        val first = ProviderVerification.begin(ProviderId.OPENAI, 100L, configVersion = "v1", requestKind = ProviderRequestKind.CONNECTION_TEST)
        assertFalse(ProviderVerification.complete(first, true, atMillis = 150L, expectedConfigVersion = "v2"))
        assertTrue(ProviderVerification.state.value.status == ProviderVerificationStatus.RUNNING)
        assertTrue(ProviderVerification.complete(first, true, atMillis = 150L, expectedConfigVersion = "v1"))
        assertEquals("v1", ProviderVerification.state.value.configVersion)
        assertEquals(ProviderRequestKind.CONNECTION_TEST, ProviderVerification.state.value.lastRequestKind)
        assertEquals(50L, ProviderVerification.state.value.durationMillis)
    }

    @Test fun cancelledStatusIsExplicitlyDetectable() {
        ProviderVerification.invalidate()
        val gen = ProviderVerification.begin(ProviderId.DEEPSEEK, 100L, configVersion = "v1")
        assertTrue(ProviderVerification.cancel(gen))
        assertTrue(ProviderVerification.state.value.isCancelled)
        assertEquals(ProviderVerificationStatus.FAILURE, ProviderVerification.state.value.status)
        assertEquals(ApiErrorKind.CANCELLED, ProviderVerification.state.value.errorKind)
    }

    @Test fun sharedAiStateUsesPersistedBindingAndHidesMismatchedConfig() {
        ProviderVerification.invalidate()
        val version = ProviderConnectionTester.configVersion(ProviderId.OPENAI, settings, credentialPresent = true)
        val gen = ProviderVerification.begin(ProviderId.OPENAI, 100L, configVersion = version, requestKind = ProviderRequestKind.CONNECTION_TEST)
        ProviderVerification.complete(gen, true, atMillis = 9000L, expectedConfigVersion = version)
        val state = AiDiagnosticsStateFactory.from(settings, ProviderVerification.state.value, credentialPresent = true)
        assertEquals(AiConnectionStatus.SUCCESS, state.status)
        assertEquals(ProviderId.OPENAI, state.providerId)
        assertEquals("OpenAI", state.providerName)
        assertEquals("gpt-4o-mini", state.model)
        assertEquals("8.90 s", state.durationText)
        assertTrue(state.configured)

        val otherSettings = settings.copy(providerConfigurations = mapOf(ProviderId.OPENAI to ProviderScopedSettings("https://api.openai.com/v1", "gpt-4o")))
        val stale = AiDiagnosticsStateFactory.from(otherSettings, ProviderVerification.state.value, credentialPresent = true)
        assertEquals(AiConnectionStatus.UNVERIFIED, stale.status)
    }

    @Test fun overlayDiagnosticsHasFourRowsAndBottomSpacing() {
        assertEquals(4, OverlayDiagnosticsPolicy.visibleStages.size)
        assertEquals(16, OverlayDiagnosticsPolicy.BOTTOM_SPACING_DP)
        assertFalse(OverlayDiagnosticsPolicy.visibleStages.contains(com.example.hoverlet.diagnostics.DiagnosticStage.ACCESSIBILITY_SERVICE))
        assertTrue(OverlayDiagnosticsPolicy.visibleStages.contains(com.example.hoverlet.diagnostics.DiagnosticStage.APP_WINDOW_RECOGNITION))
    }

    @Test fun subscriptionDiagnosticsUseSubscriptionModelAndCredentialMode() {
        val subscriptionSettings = settings.copy(
            openAiConnectionMode = com.example.hoverlet.settings.OpenAiConnectionModes.CHATGPT_SUBSCRIPTION,
            openAiSubscriptionModel = "gpt-chat-picked",
        )
        val version = ProviderConnectionTester.configVersion(
            ProviderId.OPENAI,
            subscriptionSettings,
            credentialPresent = true,
            hasStoredApiKey = false,
        )
        val gen = ProviderVerification.begin(
            ProviderId.OPENAI,
            100L,
            configVersion = version,
            connectionMode = com.example.hoverlet.settings.OpenAiConnectionModes.CHATGPT_SUBSCRIPTION,
            requestKind = ProviderRequestKind.CONNECTION_TEST,
        )
        ProviderVerification.complete(gen, true, atMillis = 3200L, expectedConfigVersion = version)
        val state = AiDiagnosticsStateFactory.from(
            subscriptionSettings,
            ProviderVerification.state.value,
            credentialPresent = true,
            hasStoredApiKey = false,
        )
        assertEquals("gpt-chat-picked", state.model)
        assertEquals(com.example.hoverlet.settings.OpenAiConnectionModes.CHATGPT_SUBSCRIPTION, state.connectionMode)
        assertEquals(AiConnectionStatus.SUCCESS, state.status)
        assertEquals("3.10 s", state.durationText)
        assertTrue(state.configured)

        // Without subscription credentials the same binding is not configured and cannot be verified.
        val disconnected = AiDiagnosticsStateFactory.from(
            subscriptionSettings,
            ProviderVerification.state.value,
            credentialPresent = false,
            hasStoredApiKey = false,
        )
        assertFalse(disconnected.configured)
        assertEquals(AiConnectionStatus.UNVERIFIED, disconnected.status)

        // Switching to API Key mode invalidates the subscription fingerprint and falls back to the API model.
        val apiKeySettings = subscriptionSettings.copy(
            openAiConnectionMode = com.example.hoverlet.settings.OpenAiConnectionModes.API_KEY,
        )
        val afterSwitch = AiDiagnosticsStateFactory.from(
            apiKeySettings,
            ProviderVerification.state.value,
            credentialPresent = true,
            hasStoredApiKey = true,
        )
        assertEquals("gpt-4o-mini", afterSwitch.model)
        assertEquals(AiConnectionStatus.UNVERIFIED, afterSwitch.status)
    }
}
