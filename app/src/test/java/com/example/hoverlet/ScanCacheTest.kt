package com.example.hoverlet

import com.example.hoverlet.accessibility.ScanCache
import org.junit.Assert.assertEquals
import org.junit.Test

class ScanCacheTest {
    @Test fun computesOnceForSameKeyWindowAndRevisionWithinTtl() {
        val cache = ScanCache(ttlMs = 100L)
        var calls = 0
        val first = cache.getOrCompute("scan", 0L, "window-a", 10L) { ++calls }
        val second = cache.getOrCompute("scan", 0L, "window-a", 110L) { ++calls }
        assertEquals(1, first)
        assertEquals(1, second)
        assertEquals(1, calls)
    }

    @Test fun differentWindowSignatureRecomputes() {
        val cache = ScanCache()
        var calls = 0
        cache.getOrCompute("scan", 0L, "window-a", 10L) { ++calls }
        val value = cache.getOrCompute("scan", 0L, "window-b", 11L) { ++calls }
        assertEquals(2, value)
        assertEquals(2, calls)
    }

    @Test fun invalidateForcesRecomputation() {
        val cache = ScanCache()
        var calls = 0
        cache.getOrCompute("scan", 0L, "window-a", 10L) { ++calls }
        cache.invalidate()
        val value = cache.getOrCompute("scan", cache.currentRevision(), "window-a", 11L) { ++calls }
        assertEquals(2, value)
        assertEquals(2, calls)
    }

    @Test fun timeBeyondTtlRecomputes() {
        val cache = ScanCache(ttlMs = 100L)
        var calls = 0
        cache.getOrCompute("scan", 0L, "window-a", 10L) { ++calls }
        val value = cache.getOrCompute("scan", 0L, "window-a", 111L) { ++calls }
        assertEquals(2, value)
        assertEquals(2, calls)
    }

    @Test fun computedOldRevisionIsNotCachedAfterInvalidationDuringCompute() {
        val cache = ScanCache()
        var calls = 0
        val first = cache.getOrCompute("scan", 0L, "window-a", 10L) {
            calls++
            cache.invalidate()
            "old-result"
        }
        assertEquals("old-result", first)
        val second = cache.getOrCompute("scan", cache.currentRevision(), "window-a", 11L) {
            calls++
            "new-result"
        }
        assertEquals("new-result", second)
        assertEquals(2, calls)
    }
}
