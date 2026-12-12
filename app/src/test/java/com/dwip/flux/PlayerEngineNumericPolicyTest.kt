package com.dwip.flux

import com.dwip.flux.ui.EnginePlaybackPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Fuzz guards for [EnginePlaybackPolicy]: engine clocks from crafted
 * containers can saturate to Long.MAX, report TIME_UNSET sentinels, or
 * carry NaN/infinite speeds. These must degrade to sane values at the
 * engine boundary instead of wrapping seeks, persisting as resume
 * points, or reaching native rate setters.
 */
class PlayerEngineNumericPolicyTest {

    // ---------- clampReportedMs ----------

    @Test
    fun `clampReportedMs passes normal clocks through`() {
        assertEquals(0L, EnginePlaybackPolicy.clampReportedMs(0L))
        assertEquals(3_600_000L, EnginePlaybackPolicy.clampReportedMs(3_600_000L))
    }

    @Test
    fun `clampReportedMs maps negative sentinels to zero`() {
        assertEquals(0L, EnginePlaybackPolicy.clampReportedMs(-1L))
        // Media3 C.TIME_UNSET is Long.MIN_VALUE + 1.
        assertEquals(0L, EnginePlaybackPolicy.clampReportedMs(Long.MIN_VALUE + 1))
        assertEquals(0L, EnginePlaybackPolicy.clampReportedMs(Long.MIN_VALUE))
    }

    @Test
    fun `clampReportedMs caps saturated Long MAX clocks`() {
        assertEquals(
            EnginePlaybackPolicy.MAX_POSITION_MS,
            EnginePlaybackPolicy.clampReportedMs(Long.MAX_VALUE),
        )
        assertEquals(
            EnginePlaybackPolicy.MAX_POSITION_MS,
            EnginePlaybackPolicy.clampReportedMs(EnginePlaybackPolicy.MAX_POSITION_MS + 1),
        )
    }

    // ---------- clampSeekMs ----------

    @Test
    fun `clampSeekMs passes in-range seeks through`() {
        assertEquals(30_000L, EnginePlaybackPolicy.clampSeekMs(30_000L, 60_000L))
        assertEquals(30_000L, EnginePlaybackPolicy.clampSeekMs(30_000L, 0L))
        assertEquals(0L, EnginePlaybackPolicy.clampSeekMs(0L, 60_000L))
    }

    @Test
    fun `clampSeekMs maps negative seeks to zero`() {
        assertEquals(0L, EnginePlaybackPolicy.clampSeekMs(-5_000L, 60_000L))
        assertEquals(0L, EnginePlaybackPolicy.clampSeekMs(Long.MIN_VALUE, 0L))
    }

    @Test
    fun `clampSeekMs caps seeks at a known duration`() {
        assertEquals(60_000L, EnginePlaybackPolicy.clampSeekMs(90_000L, 60_000L))
        assertEquals(60_000L, EnginePlaybackPolicy.clampSeekMs(Long.MAX_VALUE, 60_000L))
    }

    @Test
    fun `clampSeekMs caps Long MAX seeks when duration is unknown`() {
        assertEquals(
            EnginePlaybackPolicy.MAX_POSITION_MS,
            EnginePlaybackPolicy.clampSeekMs(Long.MAX_VALUE, 0L),
        )
        // Negative sentinel durations (TIME_UNSET) count as unknown.
        assertEquals(
            EnginePlaybackPolicy.MAX_POSITION_MS,
            EnginePlaybackPolicy.clampSeekMs(Long.MAX_VALUE, Long.MIN_VALUE + 1),
        )
    }

    @Test
    fun `clampSeekMs caps a Long MAX duration itself`() {
        assertEquals(
            EnginePlaybackPolicy.MAX_POSITION_MS,
            EnginePlaybackPolicy.clampSeekMs(Long.MAX_VALUE, Long.MAX_VALUE),
        )
    }

    // ---------- sanitizeSpeed ----------

    @Test
    fun `sanitizeSpeed Float rejects NaN zero negative and infinite`() {
        assertNull(EnginePlaybackPolicy.sanitizeSpeed(Float.NaN))
        assertNull(EnginePlaybackPolicy.sanitizeSpeed(0f))
        assertNull(EnginePlaybackPolicy.sanitizeSpeed(-1f))
        assertNull(EnginePlaybackPolicy.sanitizeSpeed(Float.POSITIVE_INFINITY))
        assertNull(EnginePlaybackPolicy.sanitizeSpeed(Float.NEGATIVE_INFINITY))
    }

    @Test
    fun `sanitizeSpeed Float passes normal rates and caps absurd ones`() {
        assertEquals(1.25f, EnginePlaybackPolicy.sanitizeSpeed(1.25f))
        assertEquals(2f, EnginePlaybackPolicy.sanitizeSpeed(2f))
        assertEquals(EnginePlaybackPolicy.MAX_SPEED, EnginePlaybackPolicy.sanitizeSpeed(100f))
    }

    @Test
    fun `sanitizeSpeed Double rejects NaN zero negative and infinite`() {
        assertNull(EnginePlaybackPolicy.sanitizeSpeed(Double.NaN))
        assertNull(EnginePlaybackPolicy.sanitizeSpeed(0.0))
        assertNull(EnginePlaybackPolicy.sanitizeSpeed(-2.0))
        assertNull(EnginePlaybackPolicy.sanitizeSpeed(Double.POSITIVE_INFINITY))
        assertNull(EnginePlaybackPolicy.sanitizeSpeed(Double.NEGATIVE_INFINITY))
    }

    @Test
    fun `sanitizeSpeed Double passes normal rates and caps absurd ones`() {
        assertEquals(1.5, EnginePlaybackPolicy.sanitizeSpeed(1.5))
        assertEquals(EnginePlaybackPolicy.MAX_SPEED.toDouble(), EnginePlaybackPolicy.sanitizeSpeed(1e9))
    }

    // ---------- mpvEndFileIsError ----------

    @Test
    fun `mpv end file string encoding classifies eof stop quit redirect as non-errors`() {
        // libmpv mpv_event_to_node encodes reason as a string.
        assertFalse(EnginePlaybackPolicy.mpvEndFileIsError("eof", null, null, null))
        assertFalse(EnginePlaybackPolicy.mpvEndFileIsError("stop", null, null, null))
        assertFalse(EnginePlaybackPolicy.mpvEndFileIsError("quit", null, null, null))
        assertFalse(EnginePlaybackPolicy.mpvEndFileIsError("redirect", null, null, null))
        assertFalse(EnginePlaybackPolicy.mpvEndFileIsError("unknown", null, 0, null))
    }

    @Test
    fun `mpv end file string encoding classifies error reason and file_error as errors`() {
        assertTrue(EnginePlaybackPolicy.mpvEndFileIsError("error", null, null, null))
        assertTrue(EnginePlaybackPolicy.mpvEndFileIsError("ERROR", null, null, null))
        assertTrue(EnginePlaybackPolicy.mpvEndFileIsError(null, null, null, "opening failed"))
        assertTrue(EnginePlaybackPolicy.mpvEndFileIsError("eof", null, null, "network error"))
    }

    @Test
    fun `mpv end file numeric encoding only treats reason 4 and negative codes as errors`() {
        // libmpv enum: EOF=0, STOP=2, QUIT=3, ERROR=4, REDIRECT=5.
        assertTrue(EnginePlaybackPolicy.mpvEndFileIsError(null, 4, -13, null))
        assertFalse(EnginePlaybackPolicy.mpvEndFileIsError(null, 0, 0, null))
        assertFalse(EnginePlaybackPolicy.mpvEndFileIsError(null, 2, null, null))
        assertFalse(EnginePlaybackPolicy.mpvEndFileIsError(null, 3, null, null))
        assertFalse(EnginePlaybackPolicy.mpvEndFileIsError(null, 5, 0, null))
        assertTrue(EnginePlaybackPolicy.mpvEndFileIsError(null, null, -1, null))
    }
}
