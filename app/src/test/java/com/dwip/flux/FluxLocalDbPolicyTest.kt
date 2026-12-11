package com.dwip.flux

import com.dwip.flux.data.FluxDbPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FluxLocalDbPolicyTest {

    // ---- streamCacheKey ----

    @Test
    fun `streamCacheKey is stable for the same url`() {
        val url = "https://example.com/stream/tt1234567.mkv?token=abc"
        assertEquals(FluxDbPolicy.streamCacheKey(url), FluxDbPolicy.streamCacheKey(url))
    }

    @Test
    fun `streamCacheKey is 64-char lowercase hex`() {
        val key = FluxDbPolicy.streamCacheKey("https://example.com/a.m3u8")
        assertEquals(64, key.length)
        assertTrue(key.matches(Regex("[0-9a-f]{64}")))
    }

    @Test
    fun `streamCacheKey matches known SHA-256 vectors`() {
        // SHA-256("abc") and SHA-256("") are published test vectors.
        assertEquals(
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            FluxDbPolicy.streamCacheKey("abc"),
        )
        assertEquals(
            "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
            FluxDbPolicy.streamCacheKey(""),
        )
    }

    @Test
    fun `streamCacheKey differs for different urls`() {
        assertNotEquals(
            FluxDbPolicy.streamCacheKey("https://example.com/a.mkv"),
            FluxDbPolicy.streamCacheKey("https://example.com/b.mkv"),
        )
        assertNotEquals(
            FluxDbPolicy.streamCacheKey("https://example.com/a.mkv?x=1"),
            FluxDbPolicy.streamCacheKey("https://example.com/a.mkv?x=2"),
        )
    }

    @Test
    fun `streamCacheKey ignores surrounding whitespace`() {
        assertEquals(
            FluxDbPolicy.streamCacheKey("https://example.com/a.mkv"),
            FluxDbPolicy.streamCacheKey("  https://example.com/a.mkv\t\n"),
        )
    }

    // ---- isExpired ----

    @Test
    fun `isExpired is false before expiry and true at and after expiry`() {
        assertFalse(FluxDbPolicy.isExpired(expiresAtMs = 1_000L, nowMs = 999L))
        assertFalse(FluxDbPolicy.isExpired(expiresAtMs = 1_000L, nowMs = 0L))
        // Boundary: now == expiry already counts as expired.
        assertTrue(FluxDbPolicy.isExpired(expiresAtMs = 1_000L, nowMs = 1_000L))
        assertTrue(FluxDbPolicy.isExpired(expiresAtMs = 1_000L, nowMs = 1_001L))
        assertTrue(FluxDbPolicy.isExpired(expiresAtMs = 1L, nowMs = Long.MAX_VALUE))
    }

    @Test
    fun `isExpired treats zero expiry as never expiring`() {
        assertFalse(FluxDbPolicy.isExpired(expiresAtMs = 0L, nowMs = 0L))
        assertFalse(FluxDbPolicy.isExpired(expiresAtMs = 0L, nowMs = 1_000L))
        assertFalse(FluxDbPolicy.isExpired(expiresAtMs = 0L, nowMs = Long.MAX_VALUE))
    }

    @Test
    fun `isExpired treats negative expiry as never expiring`() {
        assertFalse(FluxDbPolicy.isExpired(expiresAtMs = -1L, nowMs = 1_000L))
        assertFalse(FluxDbPolicy.isExpired(expiresAtMs = Long.MIN_VALUE, nowMs = Long.MAX_VALUE))
    }

    // ---- cacheExpiryMs ----

    @Test
    fun `cacheExpiryMs returns zero for non-positive ttl`() {
        assertEquals(0L, FluxDbPolicy.cacheExpiryMs(nowMs = 1_000L, ttlMs = 0L))
        assertEquals(0L, FluxDbPolicy.cacheExpiryMs(nowMs = 1_000L, ttlMs = -1L))
        assertEquals(0L, FluxDbPolicy.cacheExpiryMs(nowMs = 0L, ttlMs = Long.MIN_VALUE))
    }

    @Test
    fun `cacheExpiryMs adds ttl to now`() {
        assertEquals(1_500L, FluxDbPolicy.cacheExpiryMs(nowMs = 1_000L, ttlMs = 500L))
        assertEquals(500L, FluxDbPolicy.cacheExpiryMs(nowMs = 0L, ttlMs = 500L))
        assertEquals(
            1_700_000_000_000L + 3_600_000L,
            FluxDbPolicy.cacheExpiryMs(nowMs = 1_700_000_000_000L, ttlMs = 3_600_000L),
        )
    }

    @Test
    fun `cacheExpiryMs saturates at Long MAX_VALUE on overflow`() {
        assertEquals(
            Long.MAX_VALUE,
            FluxDbPolicy.cacheExpiryMs(nowMs = Long.MAX_VALUE - 10L, ttlMs = 100L),
        )
        assertEquals(
            Long.MAX_VALUE,
            FluxDbPolicy.cacheExpiryMs(nowMs = Long.MAX_VALUE, ttlMs = 1L),
        )
        assertEquals(
            Long.MAX_VALUE,
            FluxDbPolicy.cacheExpiryMs(nowMs = 1_000L, ttlMs = Long.MAX_VALUE),
        )
        // Landing exactly on MAX_VALUE is not overflow and stays exact.
        assertEquals(
            Long.MAX_VALUE,
            FluxDbPolicy.cacheExpiryMs(nowMs = Long.MAX_VALUE - 100L, ttlMs = 100L),
        )
    }

    @Test
    fun `cacheExpiryMs result is not expired before and is expired at that instant`() {
        val expiry = FluxDbPolicy.cacheExpiryMs(nowMs = 5_000L, ttlMs = 2_500L)
        assertEquals(7_500L, expiry)
        assertFalse(FluxDbPolicy.isExpired(expiresAtMs = expiry, nowMs = 7_499L))
        assertTrue(FluxDbPolicy.isExpired(expiresAtMs = expiry, nowMs = 7_500L))
        // A no-expiry entry (ttl <= 0) never expires.
        val noExpiry = FluxDbPolicy.cacheExpiryMs(nowMs = 5_000L, ttlMs = 0L)
        assertFalse(FluxDbPolicy.isExpired(expiresAtMs = noExpiry, nowMs = Long.MAX_VALUE))
    }

    // ---- schema constants ----

    @Test
    fun `schema constants name the v1 database and tables`() {
        assertEquals("flux.db", FluxDbPolicy.DB_NAME)
        assertEquals(1, FluxDbPolicy.DB_VERSION)
        assertEquals("media_cache", FluxDbPolicy.TABLE_MEDIA_CACHE)
        assertEquals("stream_cache", FluxDbPolicy.TABLE_STREAM_CACHE)
        assertEquals("episode_guide", FluxDbPolicy.TABLE_EPISODE_GUIDE)
    }
}
