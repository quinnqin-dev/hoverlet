package com.example.hoverlet.oauth

import android.content.Intent
import android.content.pm.PackageManager
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.hoverlet.ai.oauth.LoopbackCallbackServer
import com.example.hoverlet.ai.oauth.OpenAiOssBrowser
import com.example.hoverlet.ai.oauth.OpenAiOssCredentialStore
import com.example.hoverlet.ai.oauth.OpenAiOssOAuth
import com.example.hoverlet.settings.ApiKeyStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class OpenAiOssAndroidSpikeTest {
    @Test fun androidLoopbackReceivesCallbackFromSameDevice() {
        LoopbackCallbackServer().use { server ->
            assertTrue(server.redirectUri.startsWith("http://127.0.0.1:"))
            val pending = OpenAiOssOAuth.createPendingAuthorization(server.redirectUri)
            val executor = Executors.newSingleThreadExecutor()
            try {
                val future = executor.submit<OpenAiOssOAuth.CallbackResult> { server.awaitCallback(pending.state, 5_000) }
                val connection = URL("${server.redirectUri}?code=android-code&state=${pending.state}&client_id=oaiapp_android&scope=chatgpt.tokens.use.direct+offline_access")
                    .openConnection() as HttpURLConnection
                val status = connection.responseCode
                connection.disconnect()
                assertEquals(200, status)
                val callback = future.get(5, TimeUnit.SECONDS)
                assertEquals("android-code", callback.code)
                assertEquals("oaiapp_android", callback.clientId)
                assertTrue(OpenAiOssOAuth.hasPlanScope(callback.scopes))
            } finally {
                executor.shutdownNow()
            }
        }
    }

    @Test fun returnToHoverletUriResolvesToMainActivity() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val intent = OpenAiOssBrowser.returnIntent()
        assertEquals(Intent.ACTION_VIEW, intent.action)
        val resolved = context.packageManager.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)
        assertEquals("${context.packageName}.MainActivity", resolved?.activityInfo?.name)
        assertEquals(context.packageName, resolved?.activityInfo?.packageName)
    }

    @Test fun androidKeystoreProtectsOpenAiOssTokens() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val store = OpenAiOssCredentialStore(ApiKeyStore(context))
        val profile = "spike-${System.nanoTime()}"
        val tokens = OpenAiOssOAuth.TokenResponse(
            accessToken = "synthetic-access-token",
            refreshToken = "synthetic-refresh-token",
            idToken = "synthetic-id-token",
            tokenType = "Bearer",
            expiresIn = 3600L,
            scope = "chatgpt.tokens.use.direct offline_access",
            earliestRefreshAt = null,
        )
        store.saveTokens(profile, tokens)
        assertTrue(store.hasTokens(profile))
        assertEquals("synthetic-access-token", store.readAccessToken(profile))
        assertEquals("synthetic-refresh-token", store.readRefreshToken(profile))
        assertEquals("synthetic-id-token", store.readIdToken(profile))
        store.clearTokens(profile)
        assertFalse(store.hasTokens(profile))
        assertNull(store.readAccessToken(profile))
    }
}
