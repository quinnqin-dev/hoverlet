package com.example.hoverlet

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.hoverlet.ai.provider.ProviderId
import com.example.hoverlet.settings.ApiKeyStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ApiKeyStoreTest {
    @Test fun encryptedCredentialRoundTripsAndIsProviderAndProfileScoped() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val store = ApiKeyStore(context)
        val profile = "test-${System.nanoTime()}"
        val key = "synthetic-placeholder-value"
        store.save(ProviderId.DEEPSEEK, profile, key)

        assertEquals(key, store.read(ProviderId.DEEPSEEK, profile))
        assertNull(store.read(ProviderId.OPENROUTER, profile))
        assertNull(store.read(ProviderId.DEEPSEEK, "$profile-other"))
        assertTrue(store.hasStoredCredential(ProviderId.DEEPSEEK, profile))

        val prefs = context.getSharedPreferences("hoverlet_secret", android.content.Context.MODE_PRIVATE)
        val scope = "credential_deepseek_$profile"
        val ciphertext = prefs.getString("$scope.ciphertext", null)
        assertTrue(ciphertext != null && ciphertext != key)

        store.clear(ProviderId.DEEPSEEK, profile)
        assertFalse(store.hasStoredCredential(ProviderId.DEEPSEEK, profile))
    }

    @Test fun maskedKeyCannotReplaceStoredCredential() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val store = ApiKeyStore(context)
        val profile = "mask-${System.nanoTime()}"
        val key = "synthetic-key-value"
        store.save(ProviderId.OPENROUTER, profile, key)
        assertTrue(runCatching { store.save(ProviderId.OPENROUTER, profile, "••••••••••••") }.isFailure)
        assertEquals(key, store.read(ProviderId.OPENROUTER, profile))
        store.clear(ProviderId.OPENROUTER, profile)
    }
}
