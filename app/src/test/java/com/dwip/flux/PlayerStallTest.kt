package com.dwip.flux

import com.dwip.flux.ui.PlayerStallWatchdog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerStallTest {

    @Test
    fun `buffering and playing beyond stall window is stalled`() {
        // 100_000 - 79_999 = 20_001ms > default 20_000ms window.
        assertTrue(
            PlayerStallWatchdog.isStalled(
                buffering = true,
                playing = true,
                nowMs = 100_000L,
                lastProgressMs = 79_999L,
            ),
        )
    }

    @Test
    fun `exactly at stall window boundary is not stalled`() {
        // 100_000 - 80_000 = 20_000ms, not > 20_000ms.
        assertFalse(
            PlayerStallWatchdog.isStalled(
                buffering = true,
                playing = true,
                nowMs = 100_000L,
                lastProgressMs = 80_000L,
            ),
        )
    }

    @Test
    fun `not buffering is never stalled`() {
        assertFalse(
            PlayerStallWatchdog.isStalled(
                buffering = false,
                playing = true,
                nowMs = 1_000_000L,
                lastProgressMs = 0L,
            ),
        )
    }

    @Test
    fun `paused is never stalled`() {
        assertFalse(
            PlayerStallWatchdog.isStalled(
                buffering = true,
                playing = false,
                nowMs = 1_000_000L,
                lastProgressMs = 0L,
            ),
        )
    }

    @Test
    fun `local torrent server URLs get the longer stall window`() {
        assertEquals(
            45_000L,
            PlayerStallWatchdog.stallAfterMsFor("http://127.0.0.1:54321/stream/abc.mkv"),
        )
        assertEquals(45_000L, PlayerStallWatchdog.stallAfterMsFor("http://127.0.0.1"))
        assertEquals(45_000L, PlayerStallWatchdog.stallAfterMsFor("http://127.0.0.1/path"))
    }

    @Test
    fun `localhost hostname and ipv6 loopback also get the longer stall window`() {
        assertEquals(45_000L, PlayerStallWatchdog.stallAfterMsFor("http://localhost:8090/play/movie.mkv"))
        assertEquals(45_000L, PlayerStallWatchdog.stallAfterMsFor("http://localhost/movie.mkv"))
        assertEquals(45_000L, PlayerStallWatchdog.stallAfterMsFor("http://[::1]:54321/stream/abc.mkv"))
        assertEquals(45_000L, PlayerStallWatchdog.stallAfterMsFor("https://127.0.0.1:8443/stream/abc.mkv"))
        assertEquals(45_000L, PlayerStallWatchdog.stallAfterMsFor("HTTP://LOCALHOST:8090/play/movie.mkv"))
        assertEquals(45_000L, PlayerStallWatchdog.stallAfterMsFor("http://127.0.0.1?token=1"))
    }

    @Test
    fun `remote URLs keep the default stall window`() {
        assertEquals(
            20_000L,
            PlayerStallWatchdog.stallAfterMsFor("https://cdn.example.com/movie.mkv"),
        )
        // A look-alike host that merely starts with the loopback digits is remote.
        assertEquals(
            20_000L,
            PlayerStallWatchdog.stallAfterMsFor("http://127.0.0.1.evil.example/movie.mkv"),
        )
        assertEquals(
            20_000L,
            PlayerStallWatchdog.stallAfterMsFor("http://localhost.evil.example/movie.mkv"),
        )
        assertEquals(20_000L, PlayerStallWatchdog.stallAfterMsFor("movie.mkv"))
        assertEquals(20_000L, PlayerStallWatchdog.stallAfterMsFor(""))
    }

    @Test
    fun `custom stall window is respected`() {
        // Shorter custom window: 5_001ms > 5_000ms stalls, exactly 5_000ms does not.
        assertTrue(
            PlayerStallWatchdog.isStalled(
                buffering = true,
                playing = true,
                nowMs = 10_001L,
                lastProgressMs = 5_000L,
                stallAfterMs = 5_000L,
            ),
        )
        assertFalse(
            PlayerStallWatchdog.isStalled(
                buffering = true,
                playing = true,
                nowMs = 10_000L,
                lastProgressMs = 5_000L,
                stallAfterMs = 5_000L,
            ),
        )
        // Longer custom window: 30_000ms of no progress is within a 60_000ms window.
        assertFalse(
            PlayerStallWatchdog.isStalled(
                buffering = true,
                playing = true,
                nowMs = 30_000L,
                lastProgressMs = 0L,
                stallAfterMs = 60_000L,
            ),
        )
    }
}
