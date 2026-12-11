package com.dwip.flux

import com.dwip.flux.data.SubtitleSpeechAligner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Guards [SubtitleSpeechAligner.consensusOffset]: per-window best offsets must collapse
 * to a robust median-of-inliers, reject disagreement across 3+ windows, tolerate tiny
 * samples by returning their median, and ignore non-finite values.
 */
class SubtitleSpeechAlignerTest {

    @Test
    fun `agreeing windows return their median`() {
        val result = SubtitleSpeechAligner.consensusOffset(listOf(5.0, 5.2, 4.8))
        assertEquals(5.0, result!!, 1e-9)
    }

    @Test
    fun `outlier windows are rejected around the median`() {
        // Median 2.05; 40.0 is >1.5s away and dropped. Median of inliers
        // [1.9, 2.0, 2.05, 2.1] is the mean of the middle pair, 2.025.
        val result = SubtitleSpeechAligner.consensusOffset(listOf(2.0, 2.1, 1.9, 2.05, 40.0))
        assertEquals(2.025, result!!, 1e-9)
    }

    @Test
    fun `empty input returns null`() {
        assertNull(SubtitleSpeechAligner.consensusOffset(emptyList()))
    }

    @Test
    fun `single window returns itself`() {
        assertEquals(3.5, SubtitleSpeechAligner.consensusOffset(listOf(3.5))!!, 1e-9)
    }

    @Test
    fun `two agreeing windows return the mean of the pair`() {
        assertEquals(1.2, SubtitleSpeechAligner.consensusOffset(listOf(1.0, 1.4))!!, 1e-9)
    }

    @Test
    fun `two disagreeing windows still return their median`() {
        // Fewer than 3 windows: weak median beats no estimate at all.
        assertEquals(5.0, SubtitleSpeechAligner.consensusOffset(listOf(0.0, 10.0))!!, 1e-9)
    }

    @Test
    fun `three or more disagreeing windows return null`() {
        // Median 10.0 has only itself within 1.5s (< minWindows=3) -> no consensus.
        assertNull(SubtitleSpeechAligner.consensusOffset(listOf(0.0, 10.0, 20.0)))
        assertNull(SubtitleSpeechAligner.consensusOffset(listOf(-30.0, 0.0, 10.0, 20.0, 45.0)))
    }

    @Test
    fun `non-finite values are filtered before consensus`() {
        val result = SubtitleSpeechAligner.consensusOffset(
            listOf(Double.NaN, 2.0, Double.POSITIVE_INFINITY, 2.1, 1.9, Double.NEGATIVE_INFINITY),
        )
        assertEquals(2.0, result!!, 1e-9)
    }

    @Test
    fun `all non-finite input returns null`() {
        assertNull(
            SubtitleSpeechAligner.consensusOffset(
                listOf(Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY),
            ),
        )
    }

    @Test
    fun `median handles odd and even counts`() {
        // Odd: middle element.
        assertEquals(
            2.0,
            SubtitleSpeechAligner.consensusOffset(listOf(3.0, 1.0, 2.0))!!,
            1e-9,
        )
        // Even: mean of the two middle values; all four are inliers of 2.5.
        assertEquals(
            2.5,
            SubtitleSpeechAligner.consensusOffset(listOf(1.0, 2.0, 3.0, 4.0))!!,
            1e-9,
        )
    }

    @Test
    fun `custom minWindows relaxes the inlier requirement`() {
        // Median 50.0; inliers within 1.5s are [50.0, 51.0] (2 windows).
        val offsets = listOf(0.0, 0.5, 50.0, 51.0, 52.0)
        assertNull(SubtitleSpeechAligner.consensusOffset(offsets))
        val relaxed = SubtitleSpeechAligner.consensusOffset(offsets, minWindows = 2)
        assertEquals(50.5, relaxed!!, 1e-9)
    }

    @Test
    fun `consensus result is always finite when non-null`() {
        val result = requireNotNull(SubtitleSpeechAligner.consensusOffset(listOf(-1.0, -0.9, -1.1, Double.NaN)))
        assertTrue(result.isFinite())
        assertEquals(-1.0, result, 1e-9)
    }
}
