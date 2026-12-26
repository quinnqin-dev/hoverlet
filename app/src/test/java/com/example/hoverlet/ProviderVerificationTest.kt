package com.example.hoverlet

import com.example.hoverlet.ai.provider.ApiErrorKind
import com.example.hoverlet.ai.provider.ProviderId
import com.example.hoverlet.diagnostics.ProviderRequestKind
import com.example.hoverlet.diagnostics.ProviderVerification
import com.example.hoverlet.diagnostics.ProviderVerificationStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class ProviderVerificationTest {
    @Before fun reset() {
        ProviderVerification.invalidate()
    }

    @Test fun oldGenerationCannotOverwriteNewConfigResult() {
        val old = ProviderVerification.begin(ProviderId.OPENAI, 100L)
        val current = ProviderVerification.begin(ProviderId.DEEPSEEK, 200L)
        assertFalse(ProviderVerification.complete(old, true, atMillis = 300L))
        assertTrue(ProviderVerification.complete(current, false, ApiErrorKind.AUTHENTICATION, 400L))
        val state = ProviderVerification.state.value
        assertEquals(current, state.generation)
        assertEquals(ProviderId.DEEPSEEK, state.providerId)
        assertEquals(ProviderVerificationStatus.FAILURE, state.status)
        assertEquals(ApiErrorKind.AUTHENTICATION, state.errorKind)
        assertEquals(200L, state.durationMillis)
    }

    @Test fun invalidationRemovesStaleSuccessWithoutSecretBearingIdentity() {
        val generation = ProviderVerification.begin(ProviderId.OPENAI, 100L)
        ProviderVerification.complete(generation, true, atMillis = 120L)
        ProviderVerification.invalidate(ProviderId.OPENAI)
        val state = ProviderVerification.state.value
        assertEquals(ProviderVerificationStatus.UNVERIFIED, state.status)
        assertNull(state.errorKind)
        assertNull(state.startedAtMillis)
        assertTrue(state.generation.isNotEmpty())
    }

    @Test fun normalRequestPublishesSuccessAndFailureWithItsBinding() {
        val handle = ProviderVerification.beginRequest(
            providerId = ProviderId.DEEPSEEK,
            configVersion = "v1",
            connectionMode = "api_key",
            atMillis = 1_000L,
        )
        assertTrue(ProviderVerification.completeRequest(handle, true, durationMillis = 250L, atMillis = 1_250L))
        val success = ProviderVerification.state.value
        assertEquals(ProviderVerificationStatus.SUCCESS, success.status)
        assertEquals(ProviderRequestKind.NORMAL_REQUEST, success.lastRequestKind)
        assertEquals("v1", success.configVersion)
        assertEquals(250L, success.durationMillis)

        val failing = ProviderVerification.beginRequest(ProviderId.DEEPSEEK, "v1", "api_key", atMillis = 2_000L)
        assertTrue(ProviderVerification.completeRequest(failing, false, ApiErrorKind.QUOTA, 80L, 2_080L))
        val failure = ProviderVerification.state.value
        assertEquals(ProviderVerificationStatus.FAILURE, failure.status)
        assertEquals(ApiErrorKind.QUOTA, failure.errorKind)
        assertEquals(80L, failure.durationMillis)
    }

    @Test fun activeVerificationForAnotherProviderIsNotInterruptedByNormalRequestStart() {
        val active = ProviderVerification.begin(ProviderId.DEEPSEEK, 100L)
        // Starting an unrelated request for another provider must not disturb the running test.
        val handle = ProviderVerification.beginRequest(ProviderId.OPENAI, "v-openai", "api_key", atMillis = 110L)
        assertEquals(active, ProviderVerification.state.value.generation)
        assertEquals(ProviderVerificationStatus.RUNNING, ProviderVerification.state.value.status)
        // Completing that request succeeds and publishes its own binding.
        assertTrue(ProviderVerification.completeRequest(handle, true, durationMillis = 20L, atMillis = 130L))
        assertEquals(ProviderId.OPENAI, ProviderVerification.state.value.providerId)
        assertEquals(ProviderVerificationStatus.SUCCESS, ProviderVerification.state.value.status)
    }

    @Test fun requestRegisteredBeforeANewerTestCannotHideThatTest() {
        val request = ProviderVerification.beginRequest(ProviderId.DEEPSEEK, "v1", "api_key", atMillis = 100L)
        val test = ProviderVerification.begin(ProviderId.DEEPSEEK, 110L)
        assertFalse(ProviderVerification.completeRequest(request, true, durationMillis = 30L, atMillis = 140L))
        assertEquals(test, ProviderVerification.state.value.generation)
        assertEquals(ProviderVerificationStatus.RUNNING, ProviderVerification.state.value.status)
    }

    @Test fun staleRequestHandleCannotOverwriteNewerState() {
        val handle = ProviderVerification.beginRequest(ProviderId.OPENAI, "v1", "api_key", atMillis = 100L)
        ProviderVerification.invalidate(ProviderId.OPENAI, "v2")
        assertFalse(ProviderVerification.completeRequest(handle, true, durationMillis = 10L, atMillis = 120L))
        assertEquals(ProviderVerificationStatus.UNVERIFIED, ProviderVerification.state.value.status)
        assertEquals("v2", ProviderVerification.state.value.configVersion)

        val second = ProviderVerification.beginRequest(ProviderId.OPENAI, "v2", "api_key", atMillis = 200L)
        val third = ProviderVerification.beginRequest(ProviderId.OPENAI, "v2", "api_key", atMillis = 210L)
        assertTrue(ProviderVerification.completeRequest(third, false, ApiErrorKind.NETWORK, 15L, 225L))
        assertFalse(ProviderVerification.completeRequest(second, true, durationMillis = 20L, atMillis = 230L))
        assertEquals(ApiErrorKind.NETWORK, ProviderVerification.state.value.errorKind)
    }

    @Test fun cancellationIsPublishedExplicitlyAndLateSuccessIsRejected() {
        val handle = ProviderVerification.beginRequest(ProviderId.OPENAI, "v1", "api_key", atMillis = 100L)
        assertTrue(ProviderVerification.completeRequestCancelled(handle, atMillis = 180L))
        val cancelled = ProviderVerification.state.value
        assertEquals(ProviderVerificationStatus.FAILURE, cancelled.status)
        assertEquals(ApiErrorKind.CANCELLED, cancelled.errorKind)
        assertEquals(80L, cancelled.durationMillis)
        assertTrue(ProviderVerification.completeRequest(handle, true, durationMillis = 200L, atMillis = 300L) == false)
        assertEquals(ApiErrorKind.CANCELLED, ProviderVerification.state.value.errorKind)
    }

    @Test fun cancelledRequestCannotOverwriteNewerConnectionTest() {
        val handle = ProviderVerification.beginRequest(ProviderId.OPENAI, "v1", "api_key", atMillis = 100L)
        val test = ProviderVerification.begin(ProviderId.OPENAI, 150L, configVersion = "v2")
        // Cancelling the old request must not replace the active newer test.
        assertFalse(ProviderVerification.completeRequestCancelled(handle, atMillis = 160L))
        assertEquals(test, ProviderVerification.state.value.generation)
        assertEquals(ProviderVerificationStatus.RUNNING, ProviderVerification.state.value.status)
    }

    @Test fun normalInferenceFailureSupersedesOlderConnectionTest() {
        val test = ProviderVerification.begin(ProviderId.OPENAI, 100L, configVersion = "v1")
        val handle = ProviderVerification.beginRequest(ProviderId.OPENAI, "v1", "api_key", atMillis = 120L)
        assertTrue(ProviderVerification.completeRequest(handle, false, ApiErrorKind.AUTHENTICATION, 40L, 160L))
        val state = ProviderVerification.state.value
        assertEquals(ProviderVerificationStatus.FAILURE, state.status)
        assertEquals(ApiErrorKind.AUTHENTICATION, state.errorKind)
        assertEquals(ProviderRequestKind.NORMAL_REQUEST, state.lastRequestKind)
        // The superseded connection test can no longer finish or overwrite the real failure.
        assertFalse(ProviderVerification.complete(test, true, atMillis = 170L))
        assertEquals(ApiErrorKind.AUTHENTICATION, ProviderVerification.state.value.errorKind)
    }

    @Test fun cancelledVerificationCannotLaterBecomeSuccessful() {
        val generation = ProviderVerification.begin(ProviderId.OPENAI, 100L)
        assertTrue(ProviderVerification.cancel(generation))
        assertFalse(ProviderVerification.complete(generation, true, atMillis = 150L))
        assertEquals(ApiErrorKind.CANCELLED, ProviderVerification.state.value.errorKind)
    }

    @Test fun terminalResultCanPublishDiscoveredModelVersion() {
        val generation = ProviderVerification.begin(
            ProviderId.OPENAI,
            100L,
            configVersion = "before-model-discovery",
            connectionMode = "chatgpt_subscription",
            requestKind = ProviderRequestKind.CONNECTION_TEST,
        )
        assertTrue(
            ProviderVerification.complete(
                generation = generation,
                success = true,
                atMillis = 3_100L,
                expectedConfigVersion = "before-model-discovery",
                resultConfigVersion = "after-model-discovery",
                resultConnectionMode = "chatgpt_subscription",
            ),
        )
        val state = ProviderVerification.state.value
        assertEquals(ProviderVerificationStatus.SUCCESS, state.status)
        assertEquals("after-model-discovery", state.configVersion)
        assertEquals("chatgpt_subscription", state.connectionMode)
        assertEquals(3_000L, state.durationMillis)
    }

    @Test fun unequalAttemptsGetDistinctGenerationTokens() {
        val first = ProviderVerification.begin(ProviderId.OPENAI, 100L)
        val second = ProviderVerification.begin(ProviderId.OPENAI, 200L)
        assertNotEquals(first, second)
        assertTrue(ProviderVerification.complete(second, true, atMillis = 220L))
        assertFalse(ProviderVerification.complete(first, true, atMillis = 230L))
    }
}
