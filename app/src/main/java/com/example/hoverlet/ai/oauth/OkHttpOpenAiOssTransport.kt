package com.example.hoverlet.ai.oauth

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

/** OkHttp-backed transport for the OSS token-sharing flow. Never logs headers or bodies. */
class OkHttpOpenAiOssTransport(
    private val clientFactory: (Int) -> OkHttpClient = { seconds ->
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(seconds.toLong(), TimeUnit.SECONDS)
            .callTimeout(seconds.toLong(), TimeUnit.SECONDS)
            .build()
    },
) : OpenAiOssApi.Transport {
    override fun get(url: String, headers: Map<String, String>, timeoutSeconds: Int): OpenAiOssApi.HttpResult =
        execute(Request.Builder().url(url).apply { headers.forEach { (k, v) -> header(k, v) } }.get().build(), timeoutSeconds)

    override fun postForm(url: String, form: String, headers: Map<String, String>, timeoutSeconds: Int): OpenAiOssApi.HttpResult {
        val request = Request.Builder().url(url)
            .apply { headers.forEach { (k, v) -> header(k, v) } }
            .post(form.toRequestBody("application/x-www-form-urlencoded".toMediaType()))
            .build()
        return execute(request, timeoutSeconds)
    }

    @Volatile private var activeCall: okhttp3.Call? = null

    /** Cancels the in-flight inference call, if any; used when the user cancels verification. */
    fun cancelActiveCall() {
        runCatching { activeCall?.cancel() }
    }

    override fun postJsonStream(url: String, json: String, headers: Map<String, String>, timeoutSeconds: Int): OpenAiOssApi.StreamResult {
        val request = Request.Builder().url(url)
            .apply { headers.forEach { (k, v) -> header(k, v) } }
            .post(json.toRequestBody("application/json".toMediaType()))
            .build()
        val call = clientFactory(timeoutSeconds).newCall(request)
        activeCall = call
        try {
            return call.execute().use { response ->
                // Streams are read to completion; only text deltas are parsed by the caller.
                val body = response.body?.string().orEmpty()
                OpenAiOssApi.StreamResult(response.code, body)
            }
        } finally {
            if (activeCall === call) activeCall = null
        }
    }

    private fun execute(request: Request, timeoutSeconds: Int): OpenAiOssApi.HttpResult {
        val call = clientFactory(timeoutSeconds).newCall(request)
        activeCall = call
        try {
            return call.execute().use { response ->
                OpenAiOssApi.HttpResult(response.code, response.body?.string().orEmpty())
            }
        } finally {
            if (activeCall === call) activeCall = null
        }
    }
}
