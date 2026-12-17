package com.dwip.flux

import com.dwip.flux.data.AutoSubSyncEngine
import com.dwip.flux.data.SubtitleCueInterval
import com.dwip.flux.data.VadAudioChunk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.GZIPOutputStream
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
    fun `telecine speed ratios take the rewrite path`() {
        assertTrue(AutoSubSyncEngine.shouldRewriteWithTransform(24.0 / 23.976))
        assertTrue(AutoSubSyncEngine.shouldRewriteWithTransform(23.976 / 24.0))
        assertTrue(AutoSubSyncEngine.shouldRewriteWithTransform(25.0 / 23.976))
        assertFalse(AutoSubSyncEngine.shouldRewriteWithTransform(1.0))
    }

    @Test
    fun `range probe only accepts range-aware responses`() {
        assertEquals(123_456L, AutoSubSyncEngine.probeTotalLength(206, "bytes 0-1/123456", "999"))
        assertEquals(123_456L, AutoSubSyncEngine.probeTotalLength(206, null, "123456"))
        assertEquals(123_456L, AutoSubSyncEngine.probeTotalLength(200, "bytes 0-1/123456", "999999"))
        // A Range-ignoring 200 with only Content-Length must NOT commit to
        // the range data source (every block fetch would then fail).
        assertEquals(null, AutoSubSyncEngine.probeTotalLength(200, null, "123456"))
        assertEquals(null, AutoSubSyncEngine.probeTotalLength(404, "bytes 0-1/123456", null))
        assertEquals(null, AutoSubSyncEngine.probeTotalLength(206, null, null))
        assertEquals(null, AutoSubSyncEngine.probeTotalLength(206, "bytes 0-1/*", "abc"))
    }

    @Test
    fun `audio track pick honours the preferred language`() {
        val langs = listOf<String?>(null, "es", "en")
        assertEquals(2, AutoSubSyncEngine.pickAudioTrackIndex(langs, "English"))
        assertEquals(1, AutoSubSyncEngine.pickAudioTrackIndex(langs, "es"))
        assertEquals(0, AutoSubSyncEngine.pickAudioTrackIndex(langs, "fr"))
        assertEquals(0, AutoSubSyncEngine.pickAudioTrackIndex(langs, null))
        assertEquals(0, AutoSubSyncEngine.pickAudioTrackIndex(listOf(null, null), "en"))
    }

    @Test
    fun `uncorrelated noise never passes the confidence gate`() {
        // Uniform-random speech bins vs sparse cues: maximizing over
        // offsets/speeds reaches correlation ~0.08, which the old formula
        // inflated past the 0.12 apply-gate. The absolute floor must hold.
        val cues = (0 until 16).map { i ->
            SubtitleCueInterval((30_000L + i * 90_000L), (34_500L + i * 90_000L))
        }
        val rng = kotlin.random.Random(42)
        val chunks = listOf(120_000L, 420_000L, 720_000L, 1_020_000L, 1_320_000L).map { startMs ->
            VadAudioChunk(startMs = startMs, binDurationMs = 100L, bins = FloatArray(200) { rng.nextFloat() })
        }
        val sync = AutoSubSyncEngine.findBestAlignment(chunks, cues, maxOffsetSec = 60.0)
        assertTrue("noise confidence ${sync.confidence} must stay below the 0.12 gate", sync.confidence < 0.12f)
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

    @Test
    fun `orderedAudioTrackIndices prioritizes matching language and decodable mimes`() {
        val langs = listOf<String?>("en", "en", "es")
        val mimes = listOf("audio/eac3", "audio/mp4a-latm", "audio/mp4a-latm")
        assertEquals(
            listOf(1, 0, 2),
            AutoSubSyncEngine.orderedAudioTrackIndices(langs, mimes, "English"),
        )
        assertEquals(
            listOf(1, 2, 0),
            AutoSubSyncEngine.orderedAudioTrackIndices(listOf(null, null, null), mimes, null),
        )
    }

    @Test
    fun `parseSubtitleCues handles TTML begin and end timestamps`() {
        val ttml = """
            <tt xmlns="http://www.w3.org/ns/ttml">
              <body><div>
                <p begin="00:01:02.500" end="00:01:05.000">Hello there</p>
                <p begin="00:02:10.000" end="00:02:12.250">General Kenobi</p>
              </div></body>
            </tt>
        """.trimIndent()
        val cues = AutoSubSyncEngine.parseSubtitleCues(ttml)
        assertEquals(2, cues.size)
        assertEquals(62_500L, cues[0].startMs)
        assertEquals(65_000L, cues[0].endMs)
        assertEquals(130_000L, cues[1].startMs)
        assertEquals(132_250L, cues[1].endMs)
    }

    @Test
    fun `extractSubtitleText unpacks gzipped subtitle payloads`() {
        val srt = "1\n00:00:01,000 --> 00:00:03,000\nLine one\n"
        val gz = ByteArrayOutputStream().apply {
            GZIPOutputStream(this).use { it.write(srt.toByteArray(Charsets.UTF_8)) }
        }.toByteArray()
        assertEquals(srt, AutoSubSyncEngine.extractSubtitleText(gz))
    }
}
