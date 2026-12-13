package com.dwip.flux

import com.dwip.flux.data.AutoSubSyncEngine
import com.dwip.flux.data.SubtitleCueInterval
import com.dwip.flux.data.VadAudioChunk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/**
 * Hardening guards for the AI subtitle auto-sync:
 *  - analysis windows are 20 seconds (user-visible spec),
 *  - windows spread across the whole runtime (drift baseline),
 *  - 24/23.976 telecine drift is detected, not just PAL 25fps,
 *  - silent audio can never produce a confident sync.
 */
class AutoSubSyncHardeningTest {

    @Test
    fun `chunk duration is twenty seconds`() {
        assertEquals(20_000L, AutoSubSyncEngine.CHUNK_DURATION_MS)
    }

    @Test
    fun `two hour film gets seven windows spread across the runtime`() {
        val durationMs = 2L * 3_600_000L
        val targets = AutoSubSyncEngine.chunkTargets(durationMs)
        assertEquals(7, targets.size)
        assertEquals(targets.sorted(), targets)
        assertEquals(targets.distinct().size, targets.size)
        assertTrue("first window starts after the intro: ${targets.first()}", targets.first() >= 45_000L)
        assertTrue(
            "last window ends before credits: ${targets.last()}",
            targets.last() + 20_000L <= durationMs - 45_000L,
        )
        assertTrue(
            "drift baseline spans most of the film: ${targets.last() - targets.first()}",
            targets.last() - targets.first() > 5_000_000L,
        )
    }

    @Test
    fun `short content still yields in-bounds windows`() {
        val targets = AutoSubSyncEngine.chunkTargets(600_000L)
        assertTrue(targets.isNotEmpty())
        assertTrue(targets.all { it >= 0L && it + 20_000L <= 600_000L })
        assertEquals(targets.sorted(), targets)
    }

    @Test
    fun `tiny and empty durations degrade safely`() {
        assertEquals(listOf(40_000L), AutoSubSyncEngine.chunkTargets(60_000L))
        assertEquals(listOf(0L), AutoSubSyncEngine.chunkTargets(10_000L))
        assertTrue(AutoSubSyncEngine.chunkTargets(0L).isEmpty())
        assertTrue(AutoSubSyncEngine.chunkTargets(-5_000L).isEmpty())
    }

    @Test
    fun `telecine drift at 24 over 23_976 is detected across late windows`() {
        // Cues every ~90s across 25 minutes.
        val cues = (0 until 16).map { i ->
            val startSec = 30.0 + i * 90.0
            SubtitleCueInterval((startSec * 1000).toLong(), ((startSec + 4.5) * 1000).toLong())
        }
        val trueSpeed = 24.0 / 23.976
        val trueOffsetSec = 3.0
        val chunks = listOf(120.0, 420.0, 720.0, 1020.0, 1320.0).map { chunkStartSec ->
            val chunkStartMs = (chunkStartSec * 1000).toLong()
            val bins = FloatArray(200) { i ->
                val audioMs = chunkStartMs + i * 100L
                val matchingSubMs = ((audioMs / 1000.0 - trueOffsetSec) / trueSpeed * 1000.0).toLong()
                if (cues.any { matchingSubMs in it.startMs..it.endMs }) 0.95f else 0f
            }
            VadAudioChunk(startMs = chunkStartMs, binDurationMs = 100L, bins = bins)
        }
        val sync = AutoSubSyncEngine.findBestAlignment(chunks, cues, maxOffsetSec = 60.0)
        assertTrue(
            "expected speed ~$trueSpeed but got ${sync.speedRatio}",
            abs(sync.speedRatio - trueSpeed) <= 0.001,
        )
        assertTrue(
            "expected offset ~$trueOffsetSec but got ${sync.offsetSec}",
            abs(sync.offsetSec - trueOffsetSec) <= 0.6,
        )
        assertTrue("confidence too low: ${sync.confidence}", sync.confidence > 0.3f)
    }

    @Test
    fun `all-silent audio never yields confidence`() {
        val cues = (0 until 8).map { i ->
            SubtitleCueInterval((30_000L + i * 90_000L), (34_500L + i * 90_000L))
        }
        val chunks = listOf(120_000L, 420_000L).map { startMs ->
            VadAudioChunk(startMs = startMs, binDurationMs = 100L, bins = FloatArray(200))
        }
        val sync = AutoSubSyncEngine.findBestAlignment(chunks, cues, maxOffsetSec = 60.0)
        assertEquals(0f, sync.confidence, 0f)
    }
}
