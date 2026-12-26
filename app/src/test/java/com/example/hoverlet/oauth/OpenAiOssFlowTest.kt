package com.example.hoverlet.oauth

import com.example.hoverlet.ai.oauth.LoopbackCallbackServer
import com.example.hoverlet.ai.oauth.OpenAiOssApi
import com.example.hoverlet.ai.oauth.OpenAiOssBrowserLauncher
import com.example.hoverlet.ai.oauth.OpenAiOssCallbackPages
import com.example.hoverlet.ai.oauth.OpenAiOssConnectionVerifier
import com.example.hoverlet.ai.oauth.OpenAiOssFlowRunner
import com.example.hoverlet.ai.oauth.OpenAiOssFlowState
import com.example.hoverlet.ai.oauth.OpenAiOssOAuth
import com.example.hoverlet.ai.oauth.OpenAiOssOAuthCoordinator
import com.example.hoverlet.ai.oauth.OpenAiOssPageFailure
import com.example.hoverlet.ai.oauth.OpenAiOssSessionMetadata
import com.example.hoverlet.ai.oauth.OpenAiOssStatus
import com.example.hoverlet.ai.oauth.OpenAiOssStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedReader
import java.math.BigInteger
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLDecoder
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.Signature
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

class OpenAiOssFlowTest {
    private val profile = "default"

    @Test fun browserCallbackPagesContainLocalizedContentWithoutSecretsOrExternalResources() {
        val successEn = OpenAiOssCallbackPages.success("en").html
        assertTrue(successEn.contains("Authorization successful"))
        assertTrue(successEn.contains("Your ChatGPT account is now connected to Hoverlet."))
        assertTrue(successEn.contains("Return to Hoverlet"))
        assertTrue(successEn.contains("You can safely close this page."))
        assertTrue(successEn.contains("aria-label=\"Hoverlet\""))
        assertTrue(successEn.contains("success-bg"))
        assertTrue(successEn.contains("history.replaceState"))
        assertTrue(successEn.contains("href=\"${OpenAiOssCallbackPages.RETURN_URI}\""))
        assertTrue(successEn.contains("prefers-color-scheme:dark"))
        assertTrue(successEn.contains("--primary:#6941A5"))
        assertTrue(successEn.contains("--primary:#FF8CC8"))

        val successZh = OpenAiOssCallbackPages.success("zh-CN").html
        assertTrue(successZh.contains("授权成功"))
        assertTrue(successZh.contains("返回 Hoverlet"))
        assertTrue(successZh.contains("你可以安全关闭此页面。"))
        val successTw = OpenAiOssCallbackPages.success("zh-TW").html
        assertTrue(successTw.contains("授權成功"))
        assertTrue(successTw.contains("返回 Hoverlet"))

        for (language in listOf("en", "zh-CN", "zh-TW", null)) {
            val failure = OpenAiOssCallbackPages.failure(language, OpenAiOssPageFailure.TOKEN_EXCHANGE_FAILED).html
            assertTrue(failure.contains("Return to Hoverlet") || failure.contains("返回 Hoverlet"))
            assertFalse(failure.contains("access_token"))
            assertFalse(failure.contains("refresh_token"))
            assertFalse(failure.contains("code="))
            assertFalse(failure.contains("state="))
        }
        val expectedHtmlLanguages = mapOf("en" to "en", "zh-CN" to "zh-CN", "zh-TW" to "zh-TW")
        val failureDefaults = mapOf(
            "en" to "Authorization could not be completed.",
            "zh-CN" to "无法完成授权。",
            "zh-TW" to "無法完成授權。",
        )
        expectedHtmlLanguages.forEach { (language, htmlLanguage) ->
            OpenAiOssPageFailure.entries.forEach { reason ->
                val html = OpenAiOssCallbackPages.failure(language, reason).html
                assertTrue("Wrong lang for $language/$reason", html.contains("<html lang=\"$htmlLanguage\">"))
                val description = Regex("""<p class="description">(.*?)</p>""").find(html)?.groupValues?.get(1)
                assertTrue("Missing localized reason for $language/$reason", description != null && description != failureDefaults.getValue(language))
            }
        }
        for (page in listOf(
            OpenAiOssCallbackPages.success("en"),
            OpenAiOssCallbackPages.failure("en", OpenAiOssPageFailure.NETWORK),
        )) {
            val withoutXmlns = page.html.replace("xmlns=\"http://www.w3.org/2000/svg\"", "")
            assertFalse("Page must not load external resources", withoutXmlns.contains("https://") || withoutXmlns.contains("http://"))
            assertFalse("Page must not contain external script URLs", Regex("""(?:src|href)\s*=\s*["']https?://""").containsMatchIn(page.html))
            assertFalse(page.html.contains("<link"))
            assertFalse(page.html.contains("<img"))
            assertFalse(page.html.contains("<iframe"))
            assertFalse(page.html.contains("fonts.googleapis"))
        }
        assertTrue(OpenAiOssCallbackPages.failure("en", OpenAiOssPageFailure.USER_DENIED).status == 400)
        assertTrue(OpenAiOssCallbackPages.success("en").status == 200)
    }

    @Test fun loopbackExchangesCodeAndShowsSuccessOnlyAfterHandlerCompletes() {
        val listener = LoopbackCallbackServer(preferredPort = 0)
        val pending = OpenAiOssOAuth.createPendingAuthorization(listener.redirectUri)
        val handlerStarted = CountDownLatch(1)
        val releaseHandler = CountDownLatch(1)
        val responseBody = AtomicReference<String>()
        val responseStatus = AtomicInteger()
        val executor = Executors.newFixedThreadPool(3)
        try {
            val future = executor.submit<com.example.hoverlet.ai.oauth.CallbackPageOutcome> {
                listener.awaitCallbackPage(pending.state, "en", 5_000) {
                    handlerStarted.countDown()
                    assertTrue(releaseHandler.await(5, TimeUnit.SECONDS))
                    com.example.hoverlet.ai.oauth.OpenAiOssPageResult(OpenAiOssCallbackPages.success("en"), null)
                }
            }
            val callbackUrl = "${listener.redirectUri}?code=test-code&state=${pending.state}&client_id=oaiapp_issued&scope=chatgpt.tokens.use.direct+resource.invoke"
            val request = executor.submit {
                val (status, body) = httpGet(callbackUrl)
                responseStatus.set(status)
                responseBody.set(body)
            }
            assertTrue(handlerStarted.await(3, TimeUnit.SECONDS))
            // While the handler (token exchange/validation) is still running, no success page is sent.
            Thread.sleep(150)
            assertEquals(0, responseStatus.get())
            releaseHandler.countDown()
            val outcome = future.get(5, TimeUnit.SECONDS)
            request.get(5, TimeUnit.SECONDS)
            assertEquals(200, responseStatus.get())
            assertTrue(responseBody.get().contains("Authorization successful"))
            assertTrue(outcome.pageResult.isSuccess)
            assertEquals("test-code", outcome.callback.code)
            assertTrue(listener.isClosed)
        } finally {
            releaseHandler.countDown()
            listener.close()
            executor.shutdownNow()
        }
    }

    @Test fun duplicateCallbackDoesNotTriggerSecondExchangeAndDoesNotBreakFirst() {
        val listener = LoopbackCallbackServer(preferredPort = 0)
        val pending = OpenAiOssOAuth.createPendingAuthorization(listener.redirectUri)
        val handlerStarted = CountDownLatch(1)
        val releaseHandler = CountDownLatch(1)
        val handlerCalls = AtomicInteger(0)
        val executor = Executors.newFixedThreadPool(4)
        try {
            val future = executor.submit<com.example.hoverlet.ai.oauth.CallbackPageOutcome> {
                listener.awaitCallbackPage(pending.state, "en", 5_000) {
                    handlerCalls.incrementAndGet()
                    handlerStarted.countDown()
                    releaseHandler.await(5, TimeUnit.SECONDS)
                    com.example.hoverlet.ai.oauth.OpenAiOssPageResult(OpenAiOssCallbackPages.success("en"), null)
                }
            }
            val url = "${listener.redirectUri}?code=first&state=${pending.state}&client_id=oaiapp_issued"
            val first = executor.submit<Pair<Int, String>> { httpGet(url) }
            assertTrue(handlerStarted.await(3, TimeUnit.SECONDS))
            val duplicate = executor.submit<Pair<Int, String>> { httpGet("${listener.redirectUri}?code=second&state=${pending.state}&client_id=oaiapp_issued") }
            val duplicateResponse = duplicate.get(5, TimeUnit.SECONDS)
            assertEquals(400, duplicateResponse.first)
            assertTrue(duplicateResponse.second.contains("already been used"))
            assertEquals(1, handlerCalls.get())
            releaseHandler.countDown()
            val firstResponse = first.get(5, TimeUnit.SECONDS)
            assertEquals(200, firstResponse.first)
            val outcome = future.get(5, TimeUnit.SECONDS)
            assertEquals("first", outcome.callback.code)
            assertEquals(1, handlerCalls.get())
            assertTrue(listener.isClosed)
        } finally {
            releaseHandler.countDown()
            listener.close()
            executor.shutdownNow()
        }
    }

    @Test fun loopbackTimeoutAndStateMismatchReleaseListener() {
        LoopbackCallbackServer(preferredPort = 0).use { listener ->
            val pending = OpenAiOssOAuth.createPendingAuthorization(listener.redirectUri)
            val failure = runCatching {
                listener.awaitCallbackPage(pending.state, "en", 120) {
                    com.example.hoverlet.ai.oauth.OpenAiOssPageResult(OpenAiOssCallbackPages.success("en"), null)
                }
            }.exceptionOrNull()
            assertTrue(failure is LoopbackCallbackServer.CallbackTimeoutException)
            assertTrue(listener.isClosed)
        }
        LoopbackCallbackServer(preferredPort = 0).use { listener ->
            val pending = OpenAiOssOAuth.createPendingAuthorization(listener.redirectUri)
            val executor = Executors.newSingleThreadExecutor()
            val future = executor.submit<com.example.hoverlet.ai.oauth.CallbackPageOutcome> {
                listener.awaitCallbackPage(pending.state, "en", 5_000) {
                    com.example.hoverlet.ai.oauth.OpenAiOssPageResult(OpenAiOssCallbackPages.success("en"), null)
                }
            }
            val response = httpGet("${listener.redirectUri}?code=abc&state=wrong")
            assertEquals(400, response.first)
            assertTrue(response.second.contains("could not be verified"))
            val failure = runCatching { future.get(5, TimeUnit.SECONDS) }.exceptionOrNull()
            assertTrue(failure?.cause is LoopbackCallbackServer.StateMismatchException)
            assertTrue(listener.isClosed)
            executor.shutdownNow()
        }
    }

    @Test fun fullFlowSeparatesAuthorizationFromConnectionAndVerifiesInference() = runBlocking {
        val harness = Harness()
        val states = CopyOnWriteArrayList<OpenAiOssFlowState>()
        val finalState = harness.runner().run(profile, "en", onState = { states += it })
        assertEquals(OpenAiOssStatus.CONNECTION_SUCCESS, finalState.status)
        assertTrue(finalState.authorizationSucceeded)
        assertTrue(finalState.connectionSucceeded)
        assertEquals("gpt-test", finalState.selectedModel)
        assertEquals("gpt-test", finalState.connectedModel)
        assertEquals(listOf("gpt-test"), finalState.models.map { it.slug })
        val statuses = states.map { it.status }
        assertTrue(statuses.contains(OpenAiOssStatus.AUTHORIZING))
        assertTrue(statuses.contains(OpenAiOssStatus.AUTHORIZATION_SUCCESS))
        assertTrue(statuses.contains(OpenAiOssStatus.CONNECTING))
        assertEquals(OpenAiOssStatus.CONNECTION_SUCCESS, statuses.last())
        // Authorization success must appear before connecting attempts.
        assertTrue(statuses.indexOf(OpenAiOssStatus.AUTHORIZATION_SUCCESS) < statuses.indexOf(OpenAiOssStatus.CONNECTING))

        val tokens = harness.store.savedTokens.getValue(profile)
        assertEquals("synthetic-access", tokens.accessToken)
        assertEquals("synthetic-refresh", tokens.refreshToken)
        val metadata = harness.store.readMetadata(profile)
        assertEquals("oaiapp_issued", metadata.issuedClientId)
        assertEquals("sub-1", metadata.accountSubject)
        assertTrue(metadata.grantedScopes.contains("chatgpt.tokens.use.direct"))
        assertTrue(metadata.hostId.startsWith("urn:uuid:"))
        assertTrue(harness.listenerRef.get().isClosed)

        val tokenForm = harness.transport.forms.single { it.first == OpenAiOssOAuth.TOKEN_ENDPOINT }.second
        assertTrue(tokenForm.contains("client_id=oaiapp_issued"))
        assertFalse(tokenForm.contains("client_id=dynamic_agent_client"))
        val responseBody = harness.transport.jsonBodies.single()
        assertTrue(responseBody.contains("\"store\":false"))
        assertTrue(responseBody.contains("\"stream\":true"))
        val parsed = JSONObject(responseBody)
        assertFalse(parsed.has("temperature"))
        assertFalse(parsed.has("max_output_tokens"))
        assertFalse(parsed.has("top_p"))
        assertFalse(parsed.has("truncation"))
        assertFalse(parsed.has("metadata"))
        assertTrue(harness.transport.requests.none { it.contains("backend-api") })
    }

    @Test fun userDeniedAndStateMismatchFailAuthorizationWithoutExchangingCode() = runBlocking {
        val denied = Harness(callbackMode = CallbackMode.DENIED)
        val deniedFinal = denied.runner().run(profile, "en", onState = {})
        assertEquals(OpenAiOssStatus.AUTHORIZATION_FAILED, deniedFinal.status)
        assertEquals(OpenAiOssPageFailure.USER_DENIED, deniedFinal.failure)
        assertFalse(deniedFinal.connectionSucceeded)
        assertTrue(denied.transport.forms.isEmpty())
        assertFalse(denied.store.hasTokens(profile))
        assertTrue(denied.listenerRef.get().isClosed)

        val mismatch = Harness(callbackMode = CallbackMode.WRONG_STATE)
        val mismatchFinal = mismatch.runner().run(profile, "en", onState = {})
        assertEquals(OpenAiOssStatus.AUTHORIZATION_FAILED, mismatchFinal.status)
        assertEquals(OpenAiOssPageFailure.STATE_MISMATCH, mismatchFinal.failure)
        assertTrue(mismatch.transport.forms.isEmpty())
        assertFalse(mismatch.store.hasTokens(profile))
        assertTrue(mismatch.listenerRef.get().isClosed)
    }

    @Test fun tokenExchangeFailureAndMissingRegistrationFailCleanly() = runBlocking {
        val exchangeFailure = Harness(tokenFailureCode = "invalid_grant")
        val final = exchangeFailure.runner().run(profile, "en", onState = {})
        assertEquals(OpenAiOssStatus.AUTHORIZATION_FAILED, final.status)
        assertEquals(OpenAiOssPageFailure.TOKEN_EXCHANGE_FAILED, final.failure)
        assertFalse(exchangeFailure.store.hasTokens(profile))
        assertTrue(exchangeFailure.listenerRef.get().isClosed)

        val incomplete = Harness(callbackMode = CallbackMode.NO_CLIENT_ID)
        val incompleteFinal = incomplete.runner().run(profile, "en", onState = {})
        assertEquals(OpenAiOssStatus.AUTHORIZATION_FAILED, incompleteFinal.status)
        assertEquals(OpenAiOssPageFailure.REGISTRATION_INCOMPLETE, incompleteFinal.failure)
        assertTrue(incomplete.transport.forms.isEmpty())
    }

    @Test fun authorizationTimeoutReleasesListener() = runBlocking {
        val harness = Harness(callbackMode = CallbackMode.NONE)
        val final = harness.runner().run(profile, "en", onState = {}, timeoutMillis = 150)
        assertEquals(OpenAiOssStatus.AUTHORIZATION_FAILED, final.status)
        assertEquals(OpenAiOssPageFailure.TIMEOUT, final.failure)
        assertTrue(harness.listenerRef.get().isClosed)
        assertFalse(harness.store.hasTokens(profile))
    }

    @Test fun cancellationReleasesListenerAndPreventsLateTokenPersistence() = runBlocking {
        val harness = Harness(
            callbackMode = CallbackMode.NONE,
            tokenDelayMillis = 300,
        )
        val states = CopyOnWriteArrayList<OpenAiOssFlowState>()
        val job = launch(Dispatchers.IO) {
            harness.runner().run(profile, "en", timeoutMillis = 5_000, onState = { states += it })
        }
        withTimeout(3_000) {
            while (states.none { it.status == OpenAiOssStatus.AUTHORIZING }) delay(10)
        }
        harness.coordinator.cancel()
        withTimeout(3_000) { job.join() }
        assertTrue(states.any { it.status == OpenAiOssStatus.AUTHORIZATION_FAILED && it.failure == OpenAiOssPageFailure.CANCELLED })
        assertTrue(harness.listenerRef.get().isClosed)
        assertFalse(harness.store.hasTokens(profile))
    }

    @Test fun cancellationDuringTokenExchangeDoesNotPersistLateResult() = runBlocking {
        val harness = Harness(
            callbackMode = CallbackMode.SUCCESS,
            tokenDelayMillis = 400,
        )
        val states = CopyOnWriteArrayList<OpenAiOssFlowState>()
        val job = launch(Dispatchers.IO) {
            harness.runner().run(profile, "en", timeoutMillis = 5_000, onState = { states += it })
        }
        withTimeout(3_000) {
            while (harness.transport.forms.none { it.first == OpenAiOssOAuth.TOKEN_ENDPOINT }) delay(10)
        }
        harness.coordinator.cancel()
        withTimeout(3_000) { job.join() }
        assertTrue(states.any { it.status == OpenAiOssStatus.AUTHORIZATION_FAILED && it.failure == OpenAiOssPageFailure.CANCELLED })
        assertFalse(harness.store.hasTokens(profile))
        assertTrue(harness.listenerRef.get().isClosed)
    }

    @Test fun immediateCancelBeforeRunStartsDoesNotOpenListener() = runBlocking {
        val harness = Harness(callbackMode = CallbackMode.NONE)
        val runner = harness.runner()
        runner.cancel()
        val states = CopyOnWriteArrayList<OpenAiOssFlowState>()
        val result = runner.run(profile, "en", timeoutMillis = 200, onState = { states += it })
        assertEquals(OpenAiOssStatus.AUTHORIZATION_FAILED, result.status)
        assertEquals(OpenAiOssPageFailure.CANCELLED, result.failure)
        assertTrue(harness.listenerRef.get() == null)
        assertTrue(states.isEmpty())
    }

    @Test fun cancellationDuringConnectingStopsVerificationAndReportsCancelled() = runBlocking {
        val harness = Harness(inferenceDelayMillis = 500)
        val states = CopyOnWriteArrayList<OpenAiOssFlowState>()
        val runner = harness.runner()
        val job = launch(Dispatchers.IO) {
            runner.run(profile, "en", timeoutMillis = 5_000, onState = { states += it })
        }
        withTimeout(3_000) {
            while (states.none { it.status == OpenAiOssStatus.CONNECTING }) delay(10)
        }
        runner.cancel()
        withTimeout(3_000) { job.join() }
        assertTrue(states.any { it.status == OpenAiOssStatus.AUTHORIZATION_SUCCESS })
        val last = states.last()
        assertEquals(OpenAiOssStatus.CONNECTION_FAILED, last.status)
        assertEquals(OpenAiOssPageFailure.CANCELLED, last.failure)
        assertNull(last.connectedModel)
    }

    @Test fun tokenResponseWithoutScopeUsesValidatedCallbackScopes() = runBlocking {
        val harness = Harness(omitTokenScope = true)
        val final = harness.runner().run(profile, "en", onState = {})
        assertEquals(OpenAiOssStatus.CONNECTION_SUCCESS, final.status)
        val scopes = harness.store.readMetadata(profile).grantedScopes
        assertTrue(scopes.contains("chatgpt.tokens.use.direct"))
        assertTrue(scopes.contains("resource.invoke"))
    }

    @Test fun connectionFailureAfterSuccessDoesNotMisreportAuthorization() = runBlocking {
        val harness = Harness(modelsFailureCode = "subscription_sharing_user_not_eligible")
        val states = CopyOnWriteArrayList<OpenAiOssFlowState>()
        val final = harness.runner().run(profile, "en", onState = { states += it })
        assertEquals(OpenAiOssStatus.CONNECTION_FAILED, final.status)
        assertEquals(OpenAiOssPageFailure.USER_NOT_ELIGIBLE, final.failure)
        assertTrue(final.authorizationSucceeded)
        assertFalse(final.connectionSucceeded)
        assertTrue(states.any { it.status == OpenAiOssStatus.AUTHORIZATION_SUCCESS })
        assertTrue(harness.store.hasTokens(profile))
        assertEquals(null, final.connectedModel)
        assertTrue(harness.listenerRef.get().isClosed)

        val inferenceHarness = Harness(inferenceFailureCode = "subscription_sharing_usage_limit_exceeded")
        val inferenceFinal = inferenceHarness.runner().run(profile, "en", onState = {})
        assertEquals(OpenAiOssStatus.CONNECTION_FAILED, inferenceFinal.status)
        assertEquals(OpenAiOssPageFailure.USAGE_LIMIT_EXCEEDED, inferenceFinal.failure)
        assertTrue(inferenceFinal.authorizationSucceeded)
        assertEquals(listOf("gpt-test"), inferenceFinal.models.map { it.slug })
        assertNull(inferenceFinal.connectedModel)
    }

    @Test fun expiredAccessTokenRefreshesAndRotatesCredentials() = runBlocking {
        val harness = Harness()
        val expired = System.currentTimeMillis() - 10_000L
        harness.store.saveTokens(
            profile,
            OpenAiOssOAuth.TokenResponse(
                accessToken = "old-access",
                refreshToken = "old-refresh",
                idToken = "old-id",
                tokenType = "Bearer",
                expiresIn = 3600,
                scope = "chatgpt.tokens.use.direct offline_access",
                earliestRefreshAt = null,
            ),
        )
        harness.store.saveSession(
            profile,
            OpenAiOssSessionMetadata(
                hostId = "urn:uuid:11111111-1111-4111-8111-111111111111",
                issuedClientId = "oaiapp_issued",
                accountSubject = "sub-1",
                grantedScopes = listOf("chatgpt.tokens.use.direct", "resource.invoke", "offline_access"),
                accessExpiresAtMillis = expired,
            ),
        )
        harness.transport.refreshResponse = OpenAiOssApi.HttpResult(
            200,
            """{"access_token":"new-access","refresh_token":"new-refresh","id_token":"synthetic-id","expires_in":3600,"scope":"chatgpt.tokens.use.direct resource.invoke offline_access"}""",
        )
        val final = harness.verifier().discoverAndVerify(profile, onState = {})
        assertEquals(OpenAiOssStatus.CONNECTION_SUCCESS, final.status)
        val refreshForm = harness.transport.forms.single { it.first == OpenAiOssOAuth.TOKEN_ENDPOINT }.second
        assertTrue(refreshForm.contains("grant_type=refresh_token"))
        assertTrue(refreshForm.contains("client_id=oaiapp_issued"))
        assertTrue(refreshForm.contains("refresh_token=old-refresh"))
        assertEquals("new-access", harness.store.readAccessToken(profile))
        assertEquals("new-refresh", harness.store.readRefreshToken(profile))
        assertTrue(harness.transport.requests.any { it.contains("Bearer new-access") })
    }

    @Test fun terminalRefreshFailureClearsUnusableCredentialsButKeepsRegistration() = runBlocking {
        val harness = Harness()
        harness.store.saveTokens(
            profile,
            OpenAiOssOAuth.TokenResponse(
                accessToken = "old-access",
                refreshToken = "old-refresh",
                idToken = "old-id",
                tokenType = "Bearer",
                expiresIn = 3600,
                scope = "chatgpt.tokens.use.direct",
                earliestRefreshAt = null,
            ),
        )
        harness.store.saveSession(
            profile,
            OpenAiOssSessionMetadata(
                hostId = "urn:uuid:11111111-1111-4111-8111-111111111111",
                issuedClientId = "oaiapp_issued",
                accountSubject = "sub-1",
                grantedScopes = listOf("chatgpt.tokens.use.direct", "resource.invoke"),
                accessExpiresAtMillis = System.currentTimeMillis() - 10_000L,
            ),
        )
        harness.transport.refreshErrorCode = "invalid_grant"
        val final = harness.verifier().discoverAndVerify(profile, onState = {})
        assertEquals(OpenAiOssStatus.CONNECTION_FAILED, final.status)
        assertEquals(OpenAiOssPageFailure.NOT_CONNECTED, final.failure)
        assertFalse(harness.store.hasTokens(profile))
        assertEquals("oaiapp_issued", harness.store.readMetadata(profile).issuedClientId)
        assertTrue(harness.transport.requests.none { it.contains("/models") })
    }

    private enum class CallbackMode { SUCCESS, DENIED, WRONG_STATE, NO_CLIENT_ID, NONE }

    private inner class Harness(
        callbackMode: CallbackMode = CallbackMode.SUCCESS,
        private val tokenFailureCode: String? = null,
        private val modelsFailureCode: String? = null,
        private val inferenceFailureCode: String? = null,
        private val tokenDelayMillis: Long = 0L,
        private val omitTokenScope: Boolean = false,
        private val inferenceDelayMillis: Long = 0L,
    ) {

        private val keyPair: KeyPair = rsaKeyPair()
        private val jwks: String = JSONObject().put("keys", JSONArray().put(rsaJwk(keyPair, "test-key"))).toString()
        private val callbackMode = callbackMode
        val store = FakeStore()
        val listenerRef = AtomicReference<LoopbackCallbackServer>()
        private val pendingRef = AtomicReference<OpenAiOssOAuth.PendingAuthorization>()
        private val callbackCompleted = CountDownLatch(1)
        lateinit var transport: FakeTransport
        init {
          transport = FakeTransport(
            jwks = jwks,
            inferenceDelayMillis = inferenceDelayMillis,
            tokenHandler = { form ->
                if (tokenDelayMillis > 0) Thread.sleep(tokenDelayMillis)
                val failureCode = tokenFailureCode
                if (failureCode != null) {
                    OpenAiOssApi.HttpResult(400, JSONObject().put("error", JSONObject().put("code", failureCode)).toString())
                } else if (form.contains("grant_type=refresh_token")) {
                    if (transport.refreshErrorCode != null) {
                        OpenAiOssApi.HttpResult(400, JSONObject().put("error", JSONObject().put("code", transport.refreshErrorCode)).toString())
                    } else {
                        transport.refreshResponse ?: OpenAiOssApi.HttpResult(
                            200,
                            """{"access_token":"synthetic-access","refresh_token":"synthetic-refresh","id_token":"synthetic-id","expires_in":3600,"scope":"chatgpt.tokens.use.direct resource.invoke offline_access"}""",
                        )
                    }
                } else {
                    val pending = pendingRef.get() ?: error("pending authorization missing")
                    val idToken = signedIdToken(keyPair, pending.nonce, "oaiapp_issued", "sub-1")
                    OpenAiOssApi.HttpResult(
                        200,
                        JSONObject()
                            .put("access_token", "synthetic-access")
                            .put("refresh_token", "synthetic-refresh")
                            .put("id_token", idToken)
                            .put("token_type", "Bearer")
                            .put("expires_in", 3600)
                            .apply {
                                if (!omitTokenScope) {
                                    put("scope", "openid profile email offline_access resource.invoke chatgpt.tokens.use.direct")
                                }
                            }
                            .toString(),
                    )
                }
            },
            modelsHandler = {
                val failureCode = modelsFailureCode
                if (failureCode != null) {
                    OpenAiOssApi.HttpResult(403, JSONObject().put("error", JSONObject().put("code", failureCode)).toString())
                } else {
                    OpenAiOssApi.HttpResult(
                        200,
                        """{"models":[{"slug":"gpt-test","display_name":"GPT Test","visibility":"list"},{"slug":"hidden","display_name":"Hidden","visibility":"hide"}]}""",
                    )
                }
            },
            responsesHandler = { body ->
                val failureCode = inferenceFailureCode
                if (failureCode != null) {
                    OpenAiOssApi.StreamResult(200, "data: {\"type\":\"response.failed\",\"response\":{\"error\":{\"code\":\"$failureCode\"}}}\n\n")
                } else {
                    OpenAiOssApi.StreamResult(
                        200,
                        "data: {\"type\":\"response.output_text.delta\",\"delta\":\"OK\"}\n\ndata: {\"type\":\"response.completed\"}\n\n",
                    )
                }
            },
        )
        }
        val api = OpenAiOssApi(transport)
        val browser = OpenAiOssBrowserLauncher { authorizeUrl ->
            Thread({
                try {
                    when (callbackMode) {
                        CallbackMode.NONE -> Unit
                        else -> {
                            Thread.sleep(60)
                            val params = parseQuery(authorizeUrl.substringAfter('?'))
                            val redirect = URLDecoder.decode(params.getValue("redirect_uri"), "UTF-8")
                            val state = when (callbackMode) {
                                CallbackMode.WRONG_STATE -> "wrong-state"
                                else -> params.getValue("state")
                            }
                            val extra = when (callbackMode) {
                                CallbackMode.DENIED -> "error=access_denied&error_description=user+declined"
                                CallbackMode.NO_CLIENT_ID -> "code=test-code"
                                else -> "code=test-code&client_id=oaiapp_issued&scope=chatgpt.tokens.use.direct+resource.invoke+offline_access+openid+profile"
                            }
                            runCatching { httpGet("$redirect?state=$state&$extra") }
                        }
                    }
                } finally {
                    callbackCompleted.countDown()
                }
            }, "test-browser").start()
            true
        }
        val coordinator = OpenAiOssOAuthCoordinator(
            store = store,
            api = api,
            browser = browser,
            ioDispatcher = Dispatchers.IO,
            loopbackFactory = { LoopbackCallbackServer(preferredPort = 0).also(listenerRef::set) },
            random = { redirectUri -> OpenAiOssOAuth.createPendingAuthorization(redirectUri).also(pendingRef::set) },
        )
        fun verifier(): OpenAiOssConnectionVerifier = OpenAiOssConnectionVerifier(store, api, Dispatchers.IO)
        fun runner(): OpenAiOssFlowRunner = OpenAiOssFlowRunner(coordinator, verifier(), Dispatchers.IO)
    }

    private class FakeStore : OpenAiOssStore {
        val savedTokens = mutableMapOf<String, OpenAiOssOAuth.TokenResponse>()
        private val metadata = mutableMapOf<String, OpenAiOssSessionMetadata>()

        override fun getOrCreateHostId(profileId: String): String {
            val existing = readMetadata(profileId).hostId
            if (existing.isNotBlank()) return existing
            val hostId = "urn:uuid:11111111-1111-4111-8111-111111111111"
            saveSession(profileId, OpenAiOssSessionMetadata(hostId = hostId))
            return hostId
        }

        override fun readMetadata(profileId: String): OpenAiOssSessionMetadata =
            metadata[profileId] ?: OpenAiOssSessionMetadata(hostId = "")

        override fun saveSession(profileId: String, metadata: OpenAiOssSessionMetadata) {
            this.metadata[profileId] = metadata
        }

        override fun saveTokens(profileId: String, tokens: OpenAiOssOAuth.TokenResponse) {
            savedTokens[profileId] = tokens
        }

        override fun readAccessToken(profileId: String): String? = savedTokens[profileId]?.accessToken

        override fun readRefreshToken(profileId: String): String? = savedTokens[profileId]?.refreshToken

        override fun readIdToken(profileId: String): String? = savedTokens[profileId]?.idToken

        override fun hasTokens(profileId: String): Boolean = savedTokens[profileId] != null

        override fun clearCredentials(profileId: String) {
            savedTokens.remove(profileId)
        }

        override fun clearSession(profileId: String) {
            savedTokens.remove(profileId)
            metadata.remove(profileId)
        }
    }

    private class FakeTransport(
        private val jwks: String,
        private val tokenHandler: (String) -> OpenAiOssApi.HttpResult,
        private val modelsHandler: () -> OpenAiOssApi.HttpResult,
        private val responsesHandler: (String) -> OpenAiOssApi.StreamResult,
        private val inferenceDelayMillis: Long = 0L,
    ) : OpenAiOssApi.Transport {
        var refreshResponse: OpenAiOssApi.HttpResult? = null
        var refreshErrorCode: String? = null
        val requests = CopyOnWriteArrayList<String>()
        val forms = CopyOnWriteArrayList<Pair<String, String>>()
        val jsonBodies = CopyOnWriteArrayList<String>()

        override fun get(url: String, headers: Map<String, String>, timeoutSeconds: Int): OpenAiOssApi.HttpResult {
            requests += "GET $url ${headers["Authorization"].orEmpty()}"
            return when (url) {
                OpenAiOssOAuth.JWKS_URI -> OpenAiOssApi.HttpResult(200, jwks)
                "${OpenAiOssOAuth.RESOURCE}/models" -> modelsHandler()
                else -> OpenAiOssApi.HttpResult(404, "{}")
            }
        }

        override fun postForm(url: String, form: String, headers: Map<String, String>, timeoutSeconds: Int): OpenAiOssApi.HttpResult {
            requests += "FORM $url"
            forms += url to form
            return if (url == OpenAiOssOAuth.TOKEN_ENDPOINT) tokenHandler(form) else OpenAiOssApi.HttpResult(200, "{}")
        }

        override fun postJsonStream(url: String, json: String, headers: Map<String, String>, timeoutSeconds: Int): OpenAiOssApi.StreamResult {
            if (inferenceDelayMillis > 0 && url.endsWith("/responses")) Thread.sleep(inferenceDelayMillis)
            requests += "JSON $url ${headers["Authorization"].orEmpty()}"
            jsonBodies += json
            return if (url == "${OpenAiOssOAuth.RESOURCE}/responses") responsesHandler(json) else OpenAiOssApi.StreamResult(404, "{}")
        }
    }

    private fun parseQuery(query: String): Map<String, String> =
        query.split('&').filter { it.contains('=') }.associate { pair ->
            URLDecoder.decode(pair.substringBefore('='), "UTF-8") to URLDecoder.decode(pair.substringAfter('='), "UTF-8")
        }

    private fun httpGet(url: String): Pair<Int, String> {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.connectTimeout = 3_000
        connection.readTimeout = 5_000
        connection.instanceFollowRedirects = false
        return try {
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            status to (stream?.bufferedReader()?.use(BufferedReader::readText) ?: "")
        } finally {
            connection.disconnect()
        }
    }

    private fun rsaKeyPair(): KeyPair =
        KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()

    private fun rsaJwk(pair: KeyPair, kid: String): JSONObject {
        val publicKey = pair.public as java.security.interfaces.RSAPublicKey
        fun encodeUnsigned(value: BigInteger): String {
            val bytes = value.toByteArray().let { if (it.size > 1 && it[0] == 0.toByte()) it.copyOfRange(1, it.size) else it }
            return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
        }
        return JSONObject().put("kty", "RSA").put("kid", kid).put("use", "sig").put("alg", "RS256")
            .put("n", encodeUnsigned(publicKey.modulus)).put("e", encodeUnsigned(publicKey.publicExponent))
    }

    private fun signedIdToken(pair: KeyPair, nonce: String, clientId: String, subject: String): String {
        val encoder = Base64.getUrlEncoder().withoutPadding()
        val now = System.currentTimeMillis() / 1000L
        val header = JSONObject().put("alg", "RS256").put("kid", "test-key").put("typ", "JWT")
        val payload = JSONObject()
            .put("iss", OpenAiOssOAuth.ISSUER)
            .put("sub", subject)
            .put("aud", clientId)
            .put("nonce", nonce)
            .put("iat", now - 10)
            .put("exp", now + 3600)
        val signingInput = encoder.encodeToString(header.toString().toByteArray()) + "." + encoder.encodeToString(payload.toString().toByteArray())
        val signer = Signature.getInstance("SHA256withRSA")
        signer.initSign(pair.private)
        signer.update(signingInput.toByteArray(Charsets.US_ASCII))
        return signingInput + "." + encoder.encodeToString(signer.sign())
    }
}
