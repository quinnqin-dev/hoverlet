package com.example.hoverlet.ai.oauth

import com.example.hoverlet.ai.provider.ProviderId
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap

/**
 * In-memory [OssCredentialStorage] that supports transient read failures (decrypt returns null)
 * and corrupt payloads (read succeeds but JSON is unparseable) so credential-store robustness can
 * be unit tested without Android.
 */
internal class FakeOssCredentialStorage : OssCredentialStorage {
    private class Entry(val encoded: String)
    private val entries: ConcurrentHashMap<String, Entry> = ConcurrentHashMap()

    /** Queued results consumed by the next reads; null = decrypt failure, string = corrupt payload. */
    val queuedReads: ConcurrentHashMap<String, MutableList<String?>> = ConcurrentHashMap()

    /** When > 0, the next N reads return an unparseable payload (simulates corrupt/decrypt-garbled JSON). */
    @Volatile var corruptReads: Int = 0

    override fun save(providerId: ProviderId, profileId: String, value: String) {
        entries["$providerId|$profileId"] = Entry(encode(value))
    }

    override fun read(providerId: ProviderId, profileId: String): String? {
        val key = "$providerId|$profileId"
        val queued = queuedReads[key]
        if (queued != null && queued.isNotEmpty()) return queued.removeFirst()
        val remainingCorrupt = corruptReads
        if (remainingCorrupt > 0) {
            corruptReads = remainingCorrupt - 1
            return "{corrupt-payload"
        }
        val entry = entries[key] ?: return null
        return decode(entry.encoded)
    }

    override fun hasStoredCredential(providerId: ProviderId, profileId: String): Boolean =
        entries.containsKey("$providerId|$profileId")

    override fun clear(providerId: ProviderId, profileId: String) {
        entries.remove("$providerId|$profileId")
    }

    fun queueRead(providerId: ProviderId, profileId: String, value: String?) {
        queuedReads.computeIfAbsent("$providerId|$profileId") { mutableListOf() }.add(value)
    }

    private fun encode(value: String): String = Base64.getUrlEncoder().withoutPadding().encodeToString(value.toByteArray())
    private fun decode(value: String): String = String(Base64.getUrlDecoder().decode(value))
}
