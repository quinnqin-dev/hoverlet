package com.example.hoverlet.oauth

import com.example.hoverlet.ai.oauth.LoopbackCallbackServer
import com.example.hoverlet.ai.oauth.OpenAiOssApi
import com.example.hoverlet.ai.oauth.OpenAiOssOAuth
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.BufferedReader
import java.net.HttpURLConnection
import java.net.URL
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.Signature
import java.util.Base64
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class OpenAiOssOAuthTest {
    @Test fun pendingAuthorizationUsesFreshRandomValuesAndLoopbackUri() {
        val first = OpenAiOssOAuth.createPendingAuthorization("http://127.0.0.1:1455/auth/callback")
        val second = OpenAiOssOAuth.createPendingAuthorization("http://127.0.0.1:1455/auth/callback")
        assertTrue(first.state != second.state)
        assertTrue(first.nonce != second.nonce)
        assertTrue(first.codeVerifier != second.codeVerifier)
        assertTrue(first.codeVerifier.length >= 43)
        assertEquals("http://127.0.0.1:1455/auth/callback", first.redirectUri)
        assertEquals(first, first.copy())
    }

    @Test fun pendingAuthorizationRejectsLocalhostAndNonLoopback() {
        for (uri in listOf("http://localhost:1455/auth/callback", "https://127.0.0.1:1455/auth/callback", "http://example.com/auth/callback")) {
            val failure = runCatching { OpenAiOssOAuth.createPendingAuthorization(uri) }.exceptionOrNull()
            assertTrue("Expected rejection for $uri", failure is IllegalArgumentException)
        }
    }

    @Test fun pkceChallengeMatchesRfc7636Example() {
        // RFC 7636 Appendix B example: verifier "dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"
        // challenge "E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM"
        val verifier = "dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"
        assertEquals("E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM", OpenAiOssOAuth.codeChallenge(verifier))
        // A different verifier must not collide with the known vector.
        assertNotEquals(
            "E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM",
            OpenAiOssOAuth.codeChallenge("different-verifier-value-0123456789"),
        )
    }

    @Test fun hostIdIsStableUrnUuidGeneratedOnce() {
        val hostId = OpenAiOssOAuth.newHostId()
        assertTrue(hostId.startsWith("urn:uuid:"))
        val uuidPart = hostId.removePrefix("urn:uuid:")
        assertTrue(uuidPart.matches(Regex("[0-9a-fA-F-]{36}")))
        // The host ID is a single UUID, not a concatenation or a repeated prefix.
        assertEquals(5, uuidPart.split("-").count { it.isNotEmpty() })
        val parsed = UUID.fromString(uuidPart)
        assertEquals(uuidPart, parsed.toString())
        assertNotEquals(hostId, OpenAiOssOAuth.newHostId())
    }

    @Test fun newRegistrationAuthorizeUrlContainsDynamicClientAndRequiredOssParameters() {
        val pending = OpenAiOssOAuth.createPendingAuthorization("http://127.0.0.1:1455/auth/callback")
        val url = OpenAiOssOAuth.buildAuthorizeUrl(pending, "urn:uuid:11111111-1111-4111-8111-111111111111")
        assertTrue(url.startsWith(OpenAiOssOAuth.AUTHORIZE_ENDPOINT + "?"))
        assertTrue(url.contains("client_id=dynamic_agent_client"))
        assertTrue(url.contains("agent_name_hint=Hoverlet"))
        assertTrue(url.contains("ext_agent_host_id=urn%3Auuid%3A11111111-1111-4111-8111-111111111111"))
        assertTrue(url.contains("redirect_uri=http%3A%2F%2F127.0.0.1%3A1455%2Fauth%2Fcallback"))
        assertTrue(url.contains("code_challenge_method=S256"))
        assertTrue(url.contains("resource=https%3A%2F%2Fapi.openai.com%2Fv1"))
        assertTrue(url.contains("chatgpt.tokens.use.direct"))
        assertTrue(url.contains("resource.invoke"))
        assertTrue(url.contains("offline_access"))
        assertTrue(url.contains("nonce="))
        assertTrue(url.contains("state="))
        assertFalse(url.contains("localhost"))
    }

    @Test fun returningAuthorizeReusesIssuedClientAndOmitsNameHint() {
        val pending = OpenAiOssOAuth.createPendingAuthorization("http://127.0.0.1:54321/auth/callback")
        val url = OpenAiOssOAuth.buildAuthorizeUrl(
            pending,
            "urn:uuid:11111111-1111-4111-8111-111111111111",
            issuedClientId = "oaiapp_example",
            idTokenHint = "header.payload.sig",
        )
        assertTrue(url.contains("client_id=oaiapp_example"))
        assertFalse(url.contains("agent_name_hint"))
        assertFalse(url.contains("dynamic_agent_client"))
        assertTrue(url.contains("ext_agent_host_id="))
        assertTrue(url.contains("id_token_hint="))
    }

    @Test fun callbackParsesIssuedClientAndScopeAndRejectsStateMismatch() {
        val pending = OpenAiOssOAuth.createPendingAuthorization("http://127.0.0.1:1455/auth/callback")
        val callback = OpenAiOssOAuth.parseCallback(
            "code=abc&scope=chatgpt.tokens.use.direct+email+offline_access+openid+profile+resource.invoke&state=${pending.state}&client_id=oaiapp_issued",
            pending.state,
        )
        assertEquals("abc", callback.code)
        assertEquals("oaiapp_issued", callback.clientId)
        assertTrue(OpenAiOssOAuth.hasPlanScope(callback.scopes))
        assertFalse(callback.isError)

        val failure = runCatching { OpenAiOssOAuth.parseCallback("code=abc&state=wrong", pending.state) }.exceptionOrNull()
        assertTrue(failure is IllegalArgumentException)
    }

    @Test fun accessDeniedCallbackCarriesErrorWithoutCode() {
        val pending = OpenAiOssOAuth.createPendingAuthorization("http://127.0.0.1:1455/auth/callback")
        val callback = OpenAiOssOAuth.parseCallback(
            "error=access_denied&error_description=user+declined&state=${pending.state}",
            pending.state,
        )
        assertTrue(callback.isError)
        assertEquals("access_denied", callback.error)
        assertEquals("user declined", callback.errorDescription)
        assertEquals(null, callback.code)
    }

    @Test fun tokenExchangeRequiresIssuedClientIdAndReusesRedirectUri() {
        val pending = OpenAiOssOAuth.createPendingAuthorization("http://127.0.0.1:54321/auth/callback")
        val form = OpenAiOssOAuth.buildTokenExchangeForm(pending, "code-123", "oaiapp_issued")
        assertTrue(form.contains("grant_type=authorization_code"))
        assertTrue(form.contains("client_id=oaiapp_issued"))
        assertTrue(form.contains("code_verifier=${pending.codeVerifier}"))
        assertTrue(form.contains("redirect_uri=http%3A%2F%2F127.0.0.1%3A54321%2Fauth%2Fcallback"))
        assertTrue(form.contains("resource=https%3A%2F%2Fapi.openai.com%2Fv1"))
        val rejected = runCatching { OpenAiOssOAuth.buildTokenExchangeForm(pending, "code", "dynamic_agent_client") }
        assertTrue(rejected.isFailure)
    }

    @Test fun refreshAndRevokeUseIssuedClientIdAndRefreshHint() {
        val refresh = OpenAiOssOAuth.buildRefreshForm("oaiapp_issued", "refresh-test-value")
        assertTrue(refresh.contains("grant_type=refresh_token"))
        assertTrue(refresh.contains("client_id=oaiapp_issued"))
        assertTrue(refresh.contains("refresh_token=" + "refresh-test-value"))
        assertFalse(formContainsKey(refresh, "scope"))

        val revoke = OpenAiOssOAuth.buildRevokeForm("oaiapp_issued", "refresh-test-value")
        assertTrue(revoke.contains("token=" + "refresh-test-value"))
        assertTrue(revoke.contains("token_type_hint=refresh_token"))
        assertTrue(revoke.contains("client_id=oaiapp_issued"))
    }

    @Test fun tokenResponseParsesRotatingRefreshAndScopes() {
        val response = OpenAiOssOAuth.parseTokenResponse(
            """{"access_token":"a","refresh_token":"r","id_token":"i","token_type":"Bearer","expires_in":3600,"scope":"chatgpt.tokens.use.direct offline_access resource.invoke","earliest_refresh_at":"2026-12-23T10:00:00Z"}""",
        )
        assertEquals("a", response.accessToken)
        assertEquals("r", response.refreshToken)
        assertEquals("i", response.idToken)
        assertEquals(3600L, response.expiresIn)
        assertTrue(OpenAiOssOAuth.hasPlanScope(response.scopes))
        assertEquals("2026-12-23T10:00:00Z", response.earliestRefreshAt)
        assertFalse(OpenAiOssOAuth.hasPlanScope(listOf("openid", "resource.invoke")))
    }

    @Test fun idTokenIsVerifiedAgainstJwksIssuerAudienceNonceAndExpiry() {
        val keyPair = rsaKeyPair()
        val now = 1_790_000_000L
        val nonce = "nonce-1"
        val issuedClient = "oaiapp_issued"
        val token = signedJwt(
            keyPair,
            JSONObject().put("alg", "RS256").put("kid", "test-key").put("typ", "JWT"),
            JSONObject()
                .put("iss", OpenAiOssOAuth.ISSUER)
                .put("sub", "user-subject")
                .put("aud", issuedClient)
                .put("email", "user@example.com")
                .put("name", "Example User")
                .put("nonce", nonce)
                .put("iat", now - 60)
                .put("exp", now + 3600),
        )
        val jwks = JSONObject().put("keys", JSONArray().put(rsaJwk(keyPair, "test-key"))).toString()
        val identity = OpenAiOssOAuth.verifyIdToken(token, jwks, issuedClient, nonce, now)
        assertEquals("user-subject", identity.subject)
        assertEquals("user@example.com", identity.email)
        assertEquals(issuedClient, identity.audience)

        // Wrong nonce, wrong audience, expired, and tampered signature must fail.
        assertTrue(runCatching { OpenAiOssOAuth.verifyIdToken(token, jwks, issuedClient, "other-nonce", now) }.isFailure)
        assertTrue(runCatching { OpenAiOssOAuth.verifyIdToken(token, jwks, "other-client", nonce, now) }.isFailure)
        assertTrue(runCatching { OpenAiOssOAuth.verifyIdToken(token, jwks, issuedClient, nonce, now + 7200) }.isFailure)
        val tampered = token.substringBeforeLast('.') + ".AAAA"
        assertTrue(runCatching { OpenAiOssOAuth.verifyIdToken(tampered, jwks, issuedClient, nonce, now) }.isFailure)
    }

    @Test fun loopbackCallbackReceivesCodeAndRejectsWrongState() {
        LoopbackCallbackServer().use { server ->
            assertTrue(server.redirectUri.startsWith("http://127.0.0.1:"))
            assertTrue(server.redirectUri.endsWith("/auth/callback"))
            val pending = OpenAiOssOAuth.createPendingAuthorization(server.redirectUri)
            val executor = Executors.newSingleThreadExecutor()
            val future = executor.submit<OpenAiOssOAuth.CallbackResult> { server.awaitCallback(pending.state, 5_000) }
            val response = httpGet("${server.redirectUri}?code=test-code&state=${pending.state}&client_id=oaiapp_issued&scope=chatgpt.tokens.use.direct+offline_access")
            assertEquals(200, response.first)
            val callback = future.get(5, TimeUnit.SECONDS)
            assertEquals("test-code", callback.code)
            assertEquals("oaiapp_issued", callback.clientId)
            assertTrue(OpenAiOssOAuth.hasPlanScope(callback.scopes))
            executor.shutdownNow()
        }
        LoopbackCallbackServer().use { server ->
            val pending = OpenAiOssOAuth.createPendingAuthorization(server.redirectUri)
            val executor = Executors.newSingleThreadExecutor()
            val future = executor.submit<OpenAiOssOAuth.CallbackResult> { server.awaitCallback(pending.state, 5_000) }
            val response = httpGet("${server.redirectUri}?code=test-code&state=wrong")
            assertEquals(400, response.first)
            val failure = runCatching { future.get(5, TimeUnit.SECONDS) }.exceptionOrNull()
            assertNotNull(failure)
            assertTrue(failure?.cause is LoopbackCallbackServer.StateMismatchException)
            executor.shutdownNow()
        }
    }

    @Test fun apiContractSendsRequiredFieldsAndParsesModelsAndSse() {
        val requests = mutableListOf<String>()
        val transport = object : OpenAiOssApi.Transport {
            override fun get(url: String, headers: Map<String, String>, timeoutSeconds: Int): OpenAiOssApi.HttpResult {
                requests += "GET $url auth=${headers["Authorization"]}"
                return OpenAiOssApi.HttpResult(200, """{"models":[{"slug":"gpt-6.1-sol","display_name":"GPT 6.1","visibility":"list"},{"slug":"hidden","display_name":"Hidden","visibility":"hide"}]}""")
            }
            override fun postForm(url: String, form: String, headers: Map<String, String>, timeoutSeconds: Int): OpenAiOssApi.HttpResult {
                requests += "FORM $url $form"
                return OpenAiOssApi.HttpResult(200, """{"access_token":"a","refresh_token":"r","id_token":"i","expires_in":3600,"scope":"chatgpt.tokens.use.direct offline_access"}""")
            }
            override fun postJsonStream(url: String, json: String, headers: Map<String, String>, timeoutSeconds: Int): OpenAiOssApi.StreamResult {
                requests += "JSON $url $json"
                val sse = listOf(
                    """data: {"type":"response.output_text.delta","delta":"OK"}""",
                    """data: {"type":"response.completed"}""",
                ).joinToString("\n\n")
                return OpenAiOssApi.StreamResult(200, sse)
            }
        }
        val api = OpenAiOssApi(transport)
        val pending = OpenAiOssOAuth.createPendingAuthorization("http://127.0.0.1:1455/auth/callback")
        val tokens = api.exchangeCode(pending, "code", "oaiapp_issued")
        assertEquals("a", tokens.accessToken)
        val models = api.listModels("a")
        assertEquals(listOf("gpt-6.1-sol"), models.map { it.slug })
        assertEquals("OK", api.responsesText("a", "gpt-6.1-sol", "Reply with OK."))
        assertTrue(requests.any { it.contains("/responses") && it.contains("\"store\":false") && it.contains("\"stream\":true") })
        assertTrue(requests.none { it.contains("backend-api") })
        assertTrue(requests.none { it.contains("client_id=dynamic_agent_client") && it.startsWith("FORM") })
    }

    private fun formContainsKey(form: String, key: String): Boolean =
        form.split('&').any { it.substringBefore('=') == key }

    private fun httpGet(url: String): Pair<Int, String> {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.connectTimeout = 3_000
        connection.readTimeout = 3_000
        connection.instanceFollowRedirects = false
        return try {
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            status to (stream?.bufferedReader()?.use(BufferedReader::readText) ?: "")
        } finally {
            connection.disconnect()
        }
    }

    private fun rsaKeyPair(): KeyPair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()

    private fun rsaJwk(pair: KeyPair, kid: String): JSONObject {
        val publicKey = pair.public as java.security.interfaces.RSAPublicKey
        fun encodeUnsigned(value: java.math.BigInteger): String {
            val bytes = value.toByteArray().let { if (it.size > 1 && it[0] == 0.toByte()) it.copyOfRange(1, it.size) else it }
            return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
        }
        return JSONObject().put("kty", "RSA").put("kid", kid).put("use", "sig").put("alg", "RS256")
            .put("n", encodeUnsigned(publicKey.modulus)).put("e", encodeUnsigned(publicKey.publicExponent))
    }

    private fun signedJwt(pair: KeyPair, header: JSONObject, payload: JSONObject): String {
        val encoder = Base64.getUrlEncoder().withoutPadding()
        val signingInput = encoder.encodeToString(header.toString().toByteArray()) + "." + encoder.encodeToString(payload.toString().toByteArray())
        val signer = Signature.getInstance("SHA256withRSA")
        signer.initSign(pair.private)
        signer.update(signingInput.toByteArray(Charsets.US_ASCII))
        return signingInput + "." + encoder.encodeToString(signer.sign())
    }
}
