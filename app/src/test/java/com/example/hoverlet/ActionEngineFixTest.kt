package com.example.hoverlet

import com.example.hoverlet.actions.ActionExecutor
import com.example.hoverlet.actions.ActionParameters
import com.example.hoverlet.actions.ActionResult
import com.example.hoverlet.ai.ChatCompletionRequest
import com.example.hoverlet.ai.TypedApiException
import com.example.hoverlet.ai.UnifiedAiClient
import com.example.hoverlet.ai.provider.ApiErrorKind
import com.example.hoverlet.ai.provider.ProviderId
import com.example.hoverlet.settings.AppSettings
import com.example.hoverlet.settings.ProviderScopedSettings
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ActionEngineFixTest {
    private fun executorWith(transport: suspend (OkHttpClient, Request) -> String): ActionExecutor =
        ActionExecutor(client = UnifiedAiClient(transport = transport))

    private suspend fun run(
        executor: ActionExecutor,
        settings: AppSettings,
        source: String = "hello",
        apiKey: String? = null,
    ): ActionResult = executor.execute(
        actionId = null,
        custom = null,
        parameters = ActionParameters(),
        source = source,
        settings = settings,
        apiKeyStore = null,
        readApiKey = { _, _ -> apiKey },
    )

    @Test fun keylessOllamaExecutesWithoutApiKey() = runBlocking {
        val executor = executorWith { _, _ -> """{"choices":[{"message":{"content":"refined output"}}]}""" }
        val result = run(executor, AppSettings(providerId = ProviderId.OLLAMA))
        assertTrue("Ollama with no key should succeed", result is ActionResult.Text)
        assertEquals("refined output", (result as ActionResult.Text).text)
    }

    @Test fun lmStudioKeylessExecutesWithoutApiKey() = runBlocking {
        val executor = executorWith { _, _ -> """{"choices":[{"message":{"content":"ok"}}]}""" }
        val result = run(executor, AppSettings(providerId = ProviderId.LM_STUDIO, model = "local-model"))
        assertTrue("LM Studio with no key should succeed", result is ActionResult.Text)
    }

    @Test fun cloudProviderIgnoresModelSavedForAnotherProvider() = runBlocking {
        var capturedModel: String? = null
        val executor = executorWith { _, request ->
            val body = okio.Buffer().also { request.body?.writeTo(it) }.readUtf8()
            capturedModel = org.json.JSONObject(body).optString("model")
            """{"choices":[{"message":{"content":"ok"}}]}"""
        }
        val result = run(
            executor,
            AppSettings(providerId = ProviderId.OPENAI, model = "custom-model"),
            apiKey = "test-key",
        )
        assertTrue(result is ActionResult.Text)
        assertEquals("gpt-4o-mini", capturedModel)
    }

    @Test fun cloudProviderUsesItsOwnScopedModelOverride() = runBlocking {
        var capturedModel: String? = null
        val executor = executorWith { _, request ->
            val body = okio.Buffer().also { request.body?.writeTo(it) }.readUtf8()
            capturedModel = org.json.JSONObject(body).optString("model")
            """{"choices":[{"message":{"content":"ok"}}]}"""
        }
        val settings = AppSettings(
            providerId = ProviderId.OPENAI,
            providerConfigurations = mapOf(ProviderId.OPENAI to ProviderScopedSettings(model = "gateway/custom-model")),
        )
        val result = run(executor, settings, apiKey = "test-key")
        assertTrue(result is ActionResult.Text)
        assertEquals("gateway/custom-model", capturedModel)
    }

    @Test fun keylessLocalProviderUsesSavedModel() = runBlocking {
        var capturedModel: String? = null
        val executor = executorWith { _, request ->
            val body = okio.Buffer().also { request.body?.writeTo(it) }.readUtf8()
            capturedModel = org.json.JSONObject(body).optString("model")
            """{"choices":[{"message":{"content":"ok"}}]}"""
        }
        val result = run(executor, AppSettings(providerId = ProviderId.OLLAMA, model = "qwen2.5"))
        assertTrue(result is ActionResult.Text)
        assertEquals("qwen2.5", capturedModel)
    }

    @Test fun keylessProviderWithMissingModelReportsConfiguration() = runBlocking {
        val executor = executorWith { _, _ -> """{"choices":[{"message":{"content":"ok"}}]}""" }
        val result = run(executor, AppSettings(providerId = ProviderId.LM_STUDIO, model = ""))
        assertEquals(ApiErrorKind.CONFIGURATION, (result as ActionResult.Failure).kind)
    }

    @Test fun nonIoExceptionIsNotMisclassifiedAsNetwork() = runBlocking {
        val executor = executorWith { _, _ -> throw IllegalStateException("boom") }
        val result = run(executor, AppSettings(providerId = ProviderId.OPENAI), apiKey = "test-key")
        assertEquals(ApiErrorKind.INVALID_RESPONSE, (result as ActionResult.Failure).kind)
    }

    @Test fun ioExceptionMapsToNetwork() = runBlocking {
        val executor = executorWith { _, _ -> throw java.io.IOException("offline") }
        val result = run(executor, AppSettings(providerId = ProviderId.OPENAI), apiKey = "test-key")
        assertEquals(ApiErrorKind.NETWORK, (result as ActionResult.Failure).kind)
    }

    @Test fun apiExceptionMapsToItsOwnKind() = runBlocking {
        val executor = executorWith { _, _ -> throw TypedApiException(ApiErrorKind.AUTHENTICATION, "bad key") }
        val result = run(executor, AppSettings(providerId = ProviderId.OPENAI), apiKey = "test-key")
        assertEquals(ApiErrorKind.AUTHENTICATION, (result as ActionResult.Failure).kind)
    }

    @Test fun providerMissingKeyReportsConfiguration() = runBlocking {
        val executor = executorWith { _, _ -> """{"choices":[{"message":{"content":"ok"}}]}""" }
        val result = run(executor, AppSettings(providerId = ProviderId.OPENAI))
        assertEquals(ApiErrorKind.CONFIGURATION, (result as ActionResult.Failure).kind)
    }
}