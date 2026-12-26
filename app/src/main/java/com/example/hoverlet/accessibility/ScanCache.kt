package com.example.hoverlet.accessibility

/**
 * Short-lived, event-invalidated cache for immutable scan summaries. It never stores an
 * AccessibilityNodeInfo tree; entries are invalidated immediately on window/content/scroll events
 * and expire after [ttlMs] so stale results can never label a new window.
 */
class ScanCache(private val ttlMs: Long = DEFAULT_TTL_MS) {
    private var revision = 0L
    private var entry: Entry? = null

    private data class Entry(val key: String, val revision: Long, val createdAtMs: Long, val value: Any)

    @Synchronized
    fun invalidate() {
        revision++
        entry = null
    }

    @Synchronized
    fun currentRevision(): Long = revision

    @Synchronized
    fun getOrCompute(
        key: String,
        windowRevision: Long,
        windowSignature: String,
        nowMs: Long,
        compute: () -> Any,
    ): Any {
        val cached = entry
        val cacheKey = "$key|$windowSignature"
        if (cached != null &&
            cached.key == cacheKey &&
            cached.revision == windowRevision &&
            nowMs >= cached.createdAtMs &&
            nowMs - cached.createdAtMs <= ttlMs
        ) {
            return cached.value
        }
        val computed = compute()
        // Only cache values computed for the current window revision; a concurrent invalidation
        // must not allow an old-window result to be stored.
        if (windowRevision == revision) {
            entry = Entry(cacheKey, windowRevision, nowMs, computed)
        }
        return computed
    }

    companion object {
        const val DEFAULT_TTL_MS = 300L
    }
}
