package com.dwip.flux

import com.dwip.flux.ui.PlayerBufferPolicy
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Guards the seek-cache tuning: enough forward buffer and a retained
 * back-cache so ±20–30s seeks replay from cache instead of rebuffering,
 * and loopback (torrent-engine) hosts are classified so they bypass the
 * disk stream cache (their bytes already live on disk; re-caching them
 * would only churn the eviction budget).
 */
class PlayerBufferPolicyTest {

    @Test
    fun `buffer durations keep at least fifteen seconds ahead`() {
        assertTrue(PlayerBufferPolicy.MIN_BUFFER_MS >= 15_000)
        assertTrue(PlayerBufferPolicy.MAX_BUFFER_MS >= 45_000)
        assertTrue(PlayerBufferPolicy.MAX_BUFFER_MS >= PlayerBufferPolicy.MIN_BUFFER_MS)
        assertTrue(PlayerBufferPolicy.PLAYBACK_BUFFER_MS <= PlayerBufferPolicy.MIN_BUFFER_MS)
        assertTrue(PlayerBufferPolicy.REBUFFER_BUFFER_MS >= PlayerBufferPolicy.PLAYBACK_BUFFER_MS)
    }

    @Test
    fun `disk cache is sized for recent segments`() {
        assertTrue(PlayerBufferPolicy.CACHE_SIZE_BYTES >= 256L * 1024 * 1024)
    }

    @Test
    fun `loopback hosts are classified for cache bypass`() {
        assertTrue(PlayerBufferPolicy.isLoopbackHost("127.0.0.1"))
        assertTrue(PlayerBufferPolicy.isLoopbackHost("127.0.0.2"))
        assertTrue(PlayerBufferPolicy.isLoopbackHost("localhost"))
        assertTrue(PlayerBufferPolicy.isLoopbackHost("LOCALHOST"))
        assertTrue(PlayerBufferPolicy.isLoopbackHost("::1"))
        assertTrue(PlayerBufferPolicy.isLoopbackHost("[::1]"))
    }

    @Test
    fun `public hosts are not loopback`() {
        assertFalse(PlayerBufferPolicy.isLoopbackHost("cdn.example.com"))
        assertFalse(PlayerBufferPolicy.isLoopbackHost("127.example.com"))
        assertFalse(PlayerBufferPolicy.isLoopbackHost("192.168.1.20"))
        assertFalse(PlayerBufferPolicy.isLoopbackHost(""))
        assertFalse(PlayerBufferPolicy.isLoopbackHost(null))
    }
}
