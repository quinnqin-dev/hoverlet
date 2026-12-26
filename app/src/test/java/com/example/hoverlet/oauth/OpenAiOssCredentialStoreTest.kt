package com.example.hoverlet.oauth

import com.example.hoverlet.ai.oauth.FakeOssCredentialStorage
import com.example.hoverlet.ai.oauth.OpenAiOssCredentialStore
import com.example.hoverlet.ai.oauth.OpenAiOssSessionMetadata
import com.example.hoverlet.ai.provider.ProviderId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Test

class OpenAiOssCredentialStoreTest {
    private val profile = "default"
    private val hostId = "urn:uuid:11111111-1111-4111-8111-111111111111"
    private val openAi = ProviderId.OPENAI

    @Test fun getOrCreateHostIdReusesExistingHostId() {
        val storage = FakeOssCredentialStorage()
        val store = OpenAiOssCredentialStore(storage)
        store.saveSession(profile, metadata(hostId = hostId))
        assertEquals(hostId, store.getOrCreateHostId(profile))
        assertEquals(hostId, store.readMetadata(profile).hostId)
    }

    @Test fun getOrCreateHostIdCreatesAndPersistsWhenEmpty() {
        val storage = FakeOssCredentialStorage()
        val store = OpenAiOssCredentialStore(storage) { "urn:uuid:22222222-2222-4222-8222-222222222222" }
        assertEquals("urn:uuid:22222222-2222-4222-8222-222222222222", store.getOrCreateHostId(profile))
        assertEquals("urn:uuid:22222222-2222-4222-8222-222222222222", store.readMetadata(profile).hostId)
        assertFalse(storage.hasStoredCredential(openAi, "$profile.access"))
    }

    @Test fun getOrCreateHostIdPreservesRegistrationFieldsWhenHostIdIsBlank() {
        val storage = FakeOssCredentialStorage()
        val store = OpenAiOssCredentialStore(storage) { "urn:uuid:33333333-3333-4333-8333-333333333333" }
        store.saveSession(
            profile,
            metadata(
                hostId = hostId,
                issuedClientId = "oaiapp_issued",
                accountEmail = "user@example.test",
                grantedScopes = listOf("chatgpt.tokens.use.direct", "offline_access"),
                accessExpiresAtMillis = 1_700_000_000_000L,
            ),
        )

        // A metadata payload that parses but carries a blank host ID must not be replaced by a
        // bare host ID; the issued client / account / scopes / expiry must survive.
        val withBlankHost = store.readMetadata(profile).copy(hostId = "")
        store.saveSession(profile, withBlankHost)
        assertEquals("urn:uuid:33333333-3333-4333-8333-333333333333", store.getOrCreateHostId(profile))
        val saved = store.readMetadata(profile)
        assertEquals("urn:uuid:33333333-3333-4333-8333-333333333333", saved.hostId)
        assertEquals("oaiapp_issued", saved.issuedClientId)
        assertEquals("user@example.test", saved.accountEmail)
        assertEquals(listOf("chatgpt.tokens.use.direct", "offline_access"), saved.grantedScopes)
        assertEquals(1_700_000_000_000L, saved.accessExpiresAtMillis)
    }

    @Test fun getOrCreateHostIdSurvivesTransientMetadataReadFailure() {
        val storage = FakeOssCredentialStorage()
        val store = OpenAiOssCredentialStore(storage) { "urn:uuid:44444444-4444-4444-8444-444444444444" }
        store.saveSession(profile, metadata(hostId = hostId, issuedClientId = "oaiapp_issued"))

        // A transient decrypt/parse failure must neither report an empty host ID nor overwrite
        // the stored registration: the next call must still return the original host ID and keep
        // the issued client.
        storage.corruptReads = 1
        val firstRead = store.readMetadata(profile)
        assertEquals(hostId, firstRead.hostId)
        assertEquals("oaiapp_issued", firstRead.issuedClientId)
        storage.corruptReads = 0
        assertEquals(hostId, store.getOrCreateHostId(profile))
        assertEquals(hostId, store.getOrCreateHostId(profile))
        assertEquals("oaiapp_issued", store.readMetadata(profile).issuedClientId)
    }

    @Test fun readMetadataReturnsRawHostIdWhenPayloadIsUnparseable() {
        val storage = FakeOssCredentialStorage()
        val store = OpenAiOssCredentialStore(storage)
        store.saveSession(profile, metadata(hostId = hostId, issuedClientId = "oaiapp_issued"))
        storage.corruptReads = 1

        // A corrupt payload yields at minimum a usable host ID (read from the raw entry) rather
        // than an empty metadata object that callers would overwrite with a fresh registration.
        val metadata = store.readMetadata(profile)
        assertEquals(hostId, metadata.hostId)
        storage.corruptReads = 0
    }

    @Test fun getOrCreateHostIdCreatesNewOnlyWhenEntryTrulyMissing() {
        val storage = FakeOssCredentialStorage()
        val store = OpenAiOssCredentialStore(storage) { "urn:uuid:55555555-5555-4555-8555-555555555555" }
        assertEquals("urn:uuid:55555555-5555-4555-8555-555555555555", store.getOrCreateHostId(profile))
        assertEquals("urn:uuid:55555555-5555-4555-8555-555555555555", store.readMetadata(profile).hostId)
        assertNotEquals(hostId, store.getOrCreateHostId(profile))
    }

    private fun metadata(
        hostId: String,
        issuedClientId: String? = null,
        accountEmail: String? = null,
        grantedScopes: List<String> = emptyList(),
        accessExpiresAtMillis: Long? = null,
    ): OpenAiOssSessionMetadata = OpenAiOssSessionMetadata(
        hostId = hostId,
        issuedClientId = issuedClientId,
        accountSubject = "sub-1",
        accountEmail = accountEmail,
        accountName = "Synthetic User",
        grantedScopes = grantedScopes,
        connectedAtMillis = 1_699_999_999_000L,
        accessExpiresAtMillis = accessExpiresAtMillis,
        lastModel = "gpt-test",
    )
}
