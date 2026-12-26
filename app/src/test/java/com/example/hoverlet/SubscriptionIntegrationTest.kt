package com.example.hoverlet

import com.example.hoverlet.actions.ActionExecutor
import com.example.hoverlet.actions.ActionId
import com.example.hoverlet.actions.ActionParameters
import com.example.hoverlet.actions.ActionResult
import com.example.hoverlet.ai.ChatCompletionRequest
import com.example.hoverlet.ai.oauth.OpenAiOssApi
import com.example.hoverlet.ai.oauth.OpenAiOssBrowser
import com.example.hoverlet.ai.oauth.OpenAiOssOAuth
import com.example.hoverlet.ai.oauth.OpenAiOssSessionMetadata
import com.example.hoverlet.ai.oauth.OpenAiOssStore
import com.example.hoverlet.ai.oauth.OpenAiOssSubscriptionClient
import com.example.hoverlet.ai.oauth.OpenAiOssUiState
import com.example.hoverlet.ai.oauth.OpenAiOssPageFailure
import com.example.hoverlet.ai.oauth.reasonStringRes
import com.example.hoverlet.ai.provider.ApiErrorKind
import com.example.hoverlet.ai.provider.ProviderId
import com.example.hoverlet.ai.provider.ProviderRegistry
import com.example.hoverlet.diagnostics.AiDiagnosticsStateFactory
import com.example.hoverlet.diagnostics.ProviderConnectionTester
import com.example.hoverlet.diagnostics.ProviderVerification
import com.example.hoverlet.settings.AppSettings
import com.example.hoverlet.settings.OpenAiConnectionModes
import com.example.hoverlet.settings.ProviderScopedSettings
import com.example.hoverlet.settings.resolvedOpenAiConnectionMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class SubscriptionIntegrationTest {
    private val now = 1_700_000_000_000L

    private fun openAiSettings(
        model: String? = null,
        subscriptionModel: String = "",
        mode: String = "",
    ) = AppSettings(
        providerId = ProviderId.OPENAI,
        providerConfigurations = mapOf(
            ProviderId.OPENAI to ProviderScopedSettings(
                endpoint = "https://api.openai.com/v1",
                model = model,
            ),
        ),
        openAiConnectionMode = mode,
        openAiSubscriptionModel = subscriptionModel,
    )

    @Test fun connectionModeDefaultsKeepExistingApiKeyUsersAndDefaultNewUsersToSubscription() {
        assertEquals(OpenAiConnectionModes.API_KEY, AppSettings().resolvedOpenAiConnectionMode(hasStoredApiKey = true))
        assertEquals(
            OpenAiConnectionModes.CHATGPT_SUBSCRIPTION,
            AppSettings().resolvedOpenAiConnectionMode(hasStoredApiKey = false),
        )
        // Explicit choice wins even when an API key is present.
        assertEquals(
            OpenAiConnectionModes.CHATGPT_SUBSCRIPTION,
            AppSettings(openAiConnectionMode = OpenAiConnectionModes.CHATGPT_SUBSCRIPTION)
                .resolvedOpenAiConnectionMode(hasStoredApiKey = true),
        )
        assertEquals(
            OpenAiConnectionModes.API_KEY,
            AppSettings(openAiConnectionMode = OpenAiConnectionModes.API_KEY)
                .resolvedOpenAiConnectionMode(hasStoredApiKey = false),
        )
    }

    @Test fun subscriptionModelIsUsedOnlyForOpenAiSubscriptionMode() {
        val settings = openAiSettings(model = "gpt-4o-mini", subscriptionModel = "gpt-chat-discovered")
        assertEquals("gpt-chat-discovered", ProviderRegistry.resolve(settings, ProviderId.OPENAI, useSubscriptionModel = true).model)
        assertEquals("gpt-4o-mini", ProviderRegistry.resolve(settings, ProviderId.OPENAI, useSubscriptionModel = false).model)
        assertEquals("deepseek-flash", ProviderRegistry.resolve(settings, ProviderId.DEEPSEEK, useSubscriptionModel = true).model)
        // API-key configuration object is not mutated by the subscription model.
        assertEquals(
            ProviderScopedSettings("https://api.openai.com/v1", "gpt-4o-mini"),
            settings.providerConfigurations[ProviderId.OPENAI],
        )
    }

    @Test fun configVersionTracksConnectionModeAndSubscriptionModelWithoutExposingSecrets() {
        val subscriptionBase = openAiSettings(
            mode = OpenAiConnectionModes.CHATGPT_SUBSCRIPTION,
            subscriptionModel = "gpt-chat-a",
        )
        val apiKeyMode = subscriptionBase.copy(openAiConnectionMode = OpenAiConnectionModes.API_KEY)
        val otherModel = subscriptionBase.copy(openAiSubscriptionModel = "gpt-chat-b")
        val subscriptionVersion = ProviderConnectionTester.configVersion(
            ProviderId.OPENAI, subscriptionBase, credentialPresent = true, hasStoredApiKey = false,
        )
        assertNotEquals(
            subscriptionVersion,
            ProviderConnectionTester.configVersion(ProviderId.OPENAI, apiKeyMode, credentialPresent = true, hasStoredApiKey = true),
        )
        assertNotEquals(
            subscriptionVersion,
            ProviderConnectionTester.configVersion(ProviderId.OPENAI, otherModel, credentialPresent = true, hasStoredApiKey = false),
        )
        assertFalse(subscriptionVersion.contains("gpt-chat"))
        assertFalse(subscriptionVersion.contains("sk-"))

        val state = AiDiagnosticsStateFactory.from(
            settings = subscriptionBase,
            snapshot = ProviderVerification.state.value,
            credentialPresent = true,
            hasStoredApiKey = false,
        )
        assertEquals(OpenAiConnectionModes.CHATGPT_SUBSCRIPTION, state.connectionMode)
        assertEquals("gpt-chat-a", state.model)
        assertTrue(state.configured)
    }

    @Test fun sharedDiagnosticsReportsSubscriptionUnverifiedWithoutApiKeyButConfiguredWhenConnected() {
        ProviderVerification.invalidate()
        val settings = openAiSettings(
            mode = OpenAiConnectionModes.CHATGPT_SUBSCRIPTION,
            subscriptionModel = "gpt-chat-discovered",
        )
        val disconnected = AiDiagnosticsStateFactory.from(
            settings = settings,
            snapshot = ProviderVerification.state.value,
            credentialPresent = false,
            hasStoredApiKey = false,
        )
        assertFalse(disconnected.configured)
        assertEquals(OpenAiConnectionModes.CHATGPT_SUBSCRIPTION, disconnected.connectionMode)

        val connected = AiDiagnosticsStateFactory.from(
            settings = settings,
            snapshot = ProviderVerification.state.value,
            credentialPresent = true,
            hasStoredApiKey = false,
        )
        assertTrue(connected.configured)
        assertEquals("gpt-chat-discovered", connected.model)
    }

    @Test fun subscriptionClientUsesDiscoveryModelAndResponsesEndpoint() = runBlocking {
        ProviderVerification.invalidate()
        val settings = openAiSettings(
            mode = OpenAiConnectionModes.CHATGPT_SUBSCRIPTION,
            subscriptionModel = "gpt-chat-discovered",
        )
        val harness = SubscriptionHarness(settings = settings, seed = true)
        harness.transport.responsesHandler = {
            OpenAiOssApi.StreamResult(200, "data: {\"type\":\"response.output_text.delta\",\"delta\":\"OK\"}\n\ndata: {\"type\":\"response.completed\"}\n\n")
        }
        val result = harness.client().complete(
            ChatCompletionRequest(
                endpoint = "https://api.openai.com/v1",
                apiKey = "",
                model = ProviderRegistry.resolve(settings, useSubscriptionModel = true).model,
                systemPrompt = "",
                userContent = "Reply with OK.",
                providerId = ProviderId.OPENAI,
            ),
        )
        assertEquals("OK", result)
        val call = harness.transport.jsonCalls.single()
        assertEquals("gpt-chat-discovered", org.json.JSONObject(call.second.first).getString("model"))
        assertTrue(call.first.endsWith("/responses"))
        assertFalse(call.second.first.contains("temperature"))
    }

    @Test fun actionExecutorSubscriptionBranchRequiresConnectionAndUsesResponses() = runBlocking {
        val settings = openAiSettings(
            mode = OpenAiConnectionModes.CHATGPT_SUBSCRIPTION,
            subscriptionModel = "gpt-chat-discovered",
        )
        val disconnected = SubscriptionHarness(settings, seed = false)
        val failed = ActionExecutor(
            client = com.example.hoverlet.ai.UnifiedAiClient(transport = { _, _ -> error("API key path must not run") }),
            subscriptionClient = disconnected.client(),
        ).execute(
            actionId = ActionId.POLISH,
            custom = null,
            parameters = ActionParameters(),
            source = "hello",
            settings = settings,
            apiKeyStore = null,
            useChatGptSubscription = true,
            readApiKey = { _, _ -> error("API key must not be read in subscription mode") },
        )
        assertTrue(failed is ActionResult.Failure)
        assertEquals(ApiErrorKind.CONFIGURATION, (failed as ActionResult.Failure).kind)
        assertTrue(disconnected.transport.jsonCalls.isEmpty())

        val connected = SubscriptionHarness(settings, seed = true)
        connected.transport.responsesHandler = {
            OpenAiOssApi.StreamResult(200, "data: {\"type\":\"response.output_text.delta\",\"delta\":\"Polished\"}\n\ndata: {\"type\":\"response.completed\"}\n\n")
        }
        val ok = ActionExecutor(
            client = com.example.hoverlet.ai.UnifiedAiClient(transport = { _, _ -> error("API key path must not run") }),
            subscriptionClient = connected.client(),
        ).execute(
            actionId = ActionId.POLISH,
            custom = null,
            parameters = ActionParameters(),
            source = "hello",
            settings = settings,
            apiKeyStore = null,
            useChatGptSubscription = true,
            readApiKey = { _, _ -> error("API key must not be read in subscription mode") },
        )
        assertEquals(ActionResult.Text("Polished"), ok)
        val call = connected.transport.jsonCalls.single()
        assertEquals("gpt-chat-discovered", org.json.JSONObject(call.second.first).getString("model"))
        assertEquals("Bearer synthetic-access-token", call.second.second["Authorization"])
        assertTrue(call.first.endsWith("/responses"))
    }

    @Test fun apiKeyModeStillWorksWhenSubscriptionTokensExistButModeIsApiKey() = runBlocking {
        val settings = openAiSettings(mode = OpenAiConnectionModes.API_KEY, model = "gpt-4o-mini")
        var capturedApiKey: String? = null
        val executor = ActionExecutor(
            client = com.example.hoverlet.ai.UnifiedAiClient(transport = { _, request ->
                capturedApiKey = request.header("Authorization")
                """{"choices":[{"message":{"content":"ok"}}]}"""
            }),
            subscriptionClient = SubscriptionHarness(settings, seed = true).client(),
        )
        val result = executor.execute(
            actionId = ActionId.POLISH,
            custom = null,
            parameters = ActionParameters(),
            source = "hello",
            settings = settings,
            apiKeyStore = null,
            useChatGptSubscription = false,
            readApiKey = { _, _ -> "synthetic-api-key" },
        )
        assertEquals(ActionResult.Text("ok"), result)
        assertEquals("Bearer synthetic-api-key", capturedApiKey)
    }

    @Test fun returnUriPartsAcceptOnlyExactOAuthReturn() {
        assertTrue(OpenAiOssBrowser.isReturnUriParts("hoverlet", "oauth", "/return"))
        assertFalse(OpenAiOssBrowser.isReturnUriParts("hoverlet", "oauth", "/callback"))
        assertFalse(OpenAiOssBrowser.isReturnUriParts("hoverlet", "other", "/return"))
        assertFalse(OpenAiOssBrowser.isReturnUriParts("https", "oauth", "/return"))
        assertFalse(OpenAiOssBrowser.isReturnUriParts("hoverlet", "oauth", "/return/extra"))
        assertFalse(OpenAiOssBrowser.isReturnUriParts(null, null, null))
    }

    @Test fun everyFailureReasonMapsToANonZeroStringResource() {
        val failures = OpenAiOssPageFailure.entries
        assertTrue(failures.isNotEmpty())
        for (failure in failures) {
            assertTrue("Missing string resource mapping for $failure", failure.reasonStringRes() != 0)
        }
        // Spot-check distinctness for common failure categories.
        assertNotEquals(
            OpenAiOssPageFailure.USER_DENIED.reasonStringRes(),
            OpenAiOssPageFailure.TIMEOUT.reasonStringRes(),
        )
        assertFalse(OpenAiOssUiState().isRunning)
    }

    private inner class SubscriptionHarness(
        private val settings: AppSettings,
        seed: Boolean = true,
    ) {
        val store = SubscriptionStore()
        val transport = SubscriptionTransport()

        init {
            if (seed) {
                store.saveTokens(
                    "default",
                    OpenAiOssOAuth.TokenResponse(
                        accessToken = "synthetic-access-token",
                        refreshToken = "synthetic-refresh-token",
                        idToken = "synthetic-id-token",
                        tokenType = "Bearer",
                        expiresIn = 3600,
                        scope = "chatgpt.tokens.use.direct resource.invoke offline_access",
                        earliestRefreshAt = null,
                    ),
                )
                store.saveSession(
                    "default",
                    OpenAiOssSessionMetadata(
                        hostId = "urn:uuid:11111111-1111-4111-8111-111111111111",
                        issuedClientId = "oaiapp_issued",
                        accountSubject = "sub-1",
                        accountEmail = "user@example.test",
                        accountName = "Synthetic User",
                        grantedScopes = listOf("chatgpt.tokens.use.direct", "resource.invoke", "offline_access"),
                        connectedAtMillis = now,
                        accessExpiresAtMillis = now + 3_600_000L,
                    ),
                )
            }
        }

        fun client() = OpenAiOssSubscriptionClient(
            store = store,
            api = OpenAiOssApi(transport),
            ioDispatcher = Dispatchers.Unconfined,
            clockMillis = { now },
            profileId = "default",
        )
    }

    private class SubscriptionStore : OpenAiOssStore {
        private val tokens = mutableMapOf<String, OpenAiOssOAuth.TokenResponse>()
        private val metadata = mutableMapOf<String, OpenAiOssSessionMetadata>()

        override fun getOrCreateHostId(profileId: String): String =
            readMetadata(profileId).hostId.ifBlank { "urn:uuid:11111111-1111-4111-8111-111111111111" }

        override fun readMetadata(profileId: String): OpenAiOssSessionMetadata =
            metadata[profileId] ?: OpenAiOssSessionMetadata(hostId = "")

        override fun saveSession(profileId: String, metadata: OpenAiOssSessionMetadata) {
            this.metadata[profileId] = metadata
        }

        override fun saveTokens(profileId: String, tokens: OpenAiOssOAuth.TokenResponse) {
            this.tokens[profileId] = tokens
        }

        override fun readAccessToken(profileId: String): String? = tokens[profileId]?.accessToken

        override fun readRefreshToken(profileId: String): String? = tokens[profileId]?.refreshToken

        override fun readIdToken(profileId: String): String? = tokens[profileId]?.idToken

        override fun hasTokens(profileId: String): Boolean = tokens[profileId] != null

        override fun clearCredentials(profileId: String) {
            tokens.remove(profileId)
        }

        override fun clearSession(profileId: String) {
            tokens.remove(profileId)
            metadata.remove(profileId)
        }
    }

    private class SubscriptionTransport : OpenAiOssApi.Transport {
        val jsonCalls = mutableListOf<Pair<String, Pair<String, Map<String, String>>>>()
        var responsesHandler: (String) -> OpenAiOssApi.StreamResult = {
            OpenAiOssApi.StreamResult(200, "data: {\"type\":\"response.completed\"}\n\n")
        }

        override fun get(url: String, headers: Map<String, String>, timeoutSeconds: Int): OpenAiOssApi.HttpResult =
            throw IOException("unexpected GET $url")

        override fun postForm(
            url: String,
            form: String,
            headers: Map<String, String>,
            timeoutSeconds: Int,
        ): OpenAiOssApi.HttpResult = throw IOException("unexpected POST $url")

        override fun postJsonStream(
            url: String,
            json: String,
            headers: Map<String, String>,
            timeoutSeconds: Int,
        ): OpenAiOssApi.StreamResult {
            jsonCalls += url to (json to headers)
            return responsesHandler(json)
        }
    }
}
