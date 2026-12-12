package com.dwip.flux

import com.dwip.flux.ui.PlaybackProgressPersistPolicy
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackProgressPersistPolicyTest {

    @Test
    fun `first save for a key always persists`() {
        assertFalse(
            PlaybackProgressPersistPolicy.isThrottled(
                lastPersistMs = 0L,
                lastKey = "",
                key = "tt1|S01E01",
                nowMs = 1_000L,
                durationMs = 3_600_000L,
            ),
        )
    }

    @Test
    fun `same key within 30s is throttled, at 30s it persists again`() {
        assertTrue(
            PlaybackProgressPersistPolicy.isThrottled(
                lastPersistMs = 10_000L,
                lastKey = "tt1|S01E01",
                nowMs = 39_999L,
                key = "tt1|S01E01",
                durationMs = 3_600_000L,
            ),
        )
        assertFalse(
            PlaybackProgressPersistPolicy.isThrottled(
                lastPersistMs = 10_000L,
                lastKey = "tt1|S01E01",
                nowMs = 40_000L,
                key = "tt1|S01E01",
                durationMs = 3_600_000L,
            ),
        )
    }

    @Test
    fun `different episode or title always persists`() {
        assertFalse(
            PlaybackProgressPersistPolicy.isThrottled(
                lastPersistMs = 10_000L,
                lastKey = "tt1|S01E01",
                nowMs = 11_000L,
                key = "tt1|S01E02",
                durationMs = 3_600_000L,
            ),
        )
    }

    @Test
    fun `duration-less close saves always persist`() {
        assertFalse(
            PlaybackProgressPersistPolicy.isThrottled(
                lastPersistMs = 10_000L,
                lastKey = "tt1|S01E01",
                nowMs = 11_000L,
                key = "tt1|S01E01",
                durationMs = 0L,
            ),
        )
    }

    @Test
    fun `backwards wall clock never throttles forever`() {
        assertFalse(
            PlaybackProgressPersistPolicy.isThrottled(
                lastPersistMs = 50_000L,
                lastKey = "tt1|S01E01",
                nowMs = 10_000L,
                key = "tt1|S01E01",
                durationMs = 3_600_000L,
            ),
        )
        // ...but the next tick after re-stamping is throttled normally.
        assertTrue(
            PlaybackProgressPersistPolicy.isThrottled(
                lastPersistMs = 10_000L,
                lastKey = "tt1|S01E01",
                nowMs = 10_500L,
                key = "tt1|S01E01",
                durationMs = 3_600_000L,
            ),
        )
    }
}
