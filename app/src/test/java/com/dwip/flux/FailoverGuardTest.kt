package com.dwip.flux

import com.dwip.flux.ui.FailoverGuard
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FailoverGuardTest {

    @Test
    fun `first failure is allowed when there is no previous failover`() {
        assertTrue(
            FailoverGuard.shouldFailover(
                lastAtMs = 0L,
                lastKey = null,
                nowMs = 1_000L,
                key = "https://example.com/stream.m3u8",
            ),
        )
        // Even at the same instant, a null lastKey means nothing to dedupe against.
        assertTrue(
            FailoverGuard.shouldFailover(
                lastAtMs = 1_000L,
                lastKey = null,
                nowMs = 1_000L,
                key = "https://example.com/stream.m3u8",
            ),
        )
    }

    @Test
    fun `same key within 4999ms is blocked`() {
        assertFalse(
            FailoverGuard.shouldFailover(
                lastAtMs = 10_000L,
                lastKey = "https://example.com/stream.m3u8",
                nowMs = 14_999L,
                key = "https://example.com/stream.m3u8",
            ),
        )
        assertFalse(
            FailoverGuard.shouldFailover(
                lastAtMs = 10_000L,
                lastKey = "https://example.com/stream.m3u8",
                nowMs = 10_000L,
                key = "https://example.com/stream.m3u8",
            ),
        )
    }

    @Test
    fun `same key at exactly 5000ms is allowed`() {
        assertTrue(
            FailoverGuard.shouldFailover(
                lastAtMs = 10_000L,
                lastKey = "https://example.com/stream.m3u8",
                nowMs = 15_000L,
                key = "https://example.com/stream.m3u8",
            ),
        )
    }

    @Test
    fun `different key is allowed immediately`() {
        assertTrue(
            FailoverGuard.shouldFailover(
                lastAtMs = 10_000L,
                lastKey = "https://example.com/a.m3u8",
                nowMs = 10_001L,
                key = "https://example.com/b.m3u8",
            ),
        )
    }

    @Test
    fun `blank or null key is allowed`() {
        assertTrue(
            FailoverGuard.shouldFailover(
                lastAtMs = 10_000L,
                lastKey = "https://example.com/stream.m3u8",
                nowMs = 10_001L,
                key = null,
            ),
        )
        assertTrue(
            FailoverGuard.shouldFailover(
                lastAtMs = 10_000L,
                lastKey = "https://example.com/stream.m3u8",
                nowMs = 10_001L,
                key = "",
            ),
        )
        assertTrue(
            FailoverGuard.shouldFailover(
                lastAtMs = 10_000L,
                lastKey = "https://example.com/stream.m3u8",
                nowMs = 10_001L,
                key = "   ",
            ),
        )
        // Blank never dedupes, even against a blank lastKey.
        assertTrue(
            FailoverGuard.shouldFailover(
                lastAtMs = 10_000L,
                lastKey = "   ",
                nowMs = 10_001L,
                key = "   ",
            ),
        )
    }

    @Test
    fun `clock jumping backwards does not block failover`() {
        // Wall clock moved backwards (NTP correction / manual change):
        // the negative elapsed interval must not dedupe-block forever.
        assertTrue(
            FailoverGuard.shouldFailover(
                lastAtMs = 10_000L,
                lastKey = "key-a",
                nowMs = 9_000L,
                key = "key-a",
            ),
        )
        assertTrue(
            FailoverGuard.shouldFailover(
                lastAtMs = 10_000L,
                lastKey = "key-a",
                nowMs = 0L,
                key = "key-a",
            ),
        )
    }

    @Test
    fun `custom interval is respected`() {
        // Longer interval: still blocked just before it, allowed exactly at it.
        assertFalse(
            FailoverGuard.shouldFailover(
                lastAtMs = 10_000L,
                lastKey = "key-a",
                nowMs = 19_999L,
                key = "key-a",
                minIntervalMs = 10_000L,
            ),
        )
        assertTrue(
            FailoverGuard.shouldFailover(
                lastAtMs = 10_000L,
                lastKey = "key-a",
                nowMs = 20_000L,
                key = "key-a",
                minIntervalMs = 10_000L,
            ),
        )
        // Shorter interval: allowed sooner than the 5s default would permit.
        assertFalse(
            FailoverGuard.shouldFailover(
                lastAtMs = 10_000L,
                lastKey = "key-a",
                nowMs = 10_999L,
                key = "key-a",
                minIntervalMs = 1_000L,
            ),
        )
        assertTrue(
            FailoverGuard.shouldFailover(
                lastAtMs = 10_000L,
                lastKey = "key-a",
                nowMs = 11_000L,
                key = "key-a",
                minIntervalMs = 1_000L,
            ),
        )
    }
}
