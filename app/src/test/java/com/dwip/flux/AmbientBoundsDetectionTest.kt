package com.dwip.flux

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class AmbientBoundsDetectionTest {

    // Mirrors AmbientLightOverlay.detectPictureRect / longestRun for pure-JVM verification.
    private fun longestRun(counts: IntArray, threshold: Int): IntArray {
        var bestStart = 0; var bestLen = 0; var i = 0
        while (i < counts.size) {
            if (counts[i] >= threshold) {
                val s0 = i
                while (i < counts.size && counts[i] >= threshold) i++
                if (i - s0 > bestLen) { bestLen = i - s0; bestStart = s0 }
            } else i++
        }
        return intArrayOf(bestStart, bestStart + bestLen - 1, bestLen)
    }

    @Test
    fun `letterboxed 2_39 picture bounds are detected despite baked-in black bars`() {
        // 96x54 proxy: black top rows 0..5 and bottom rows 48..53,
        // black left cols 0..9 and right cols 86..95, bright picture in between.
        val w = 96; val h = 54
        val px = IntArray(w * h) { 0xFF000000.toInt() }
        for (y in 6 until 48) for (x in 10 until 86) px[y * w + x] = 0xFFCC8844.toInt()
        val rowLit = IntArray(h) { y -> (0 until w).count { px[y * w + it] != 0xFF000000.toInt() } }
        val colLit = IntArray(w) { x -> (0 until h).count { px[it * w + x] != 0xFF000000.toInt() } }
        val rows = longestRun(rowLit, w / 3)
        val cols = longestRun(colLit, h / 3)
        assertEquals(6, rows[0]); assertEquals(47, rows[1])
        assertEquals(10, cols[0]); assertEquals(85, cols[1])
        // Normalized: glow must be drawn over the top (0..0.11) and bottom (0.89..1)
        // bars, as well as left/right.
        assertTrue(rows[0].toFloat() / h < 0.15f)
        assertTrue((rows[1] + 1f) / h > 0.85f)
    }

    @Test
    fun `scattered control icons in letterbox bars do not extend bounds`() {
        val w = 96; val h = 54
        val px = IntArray(w * h) { 0xFF000000.toInt() }
        for (y in 6 until 48) for (x in 0 until w) px[y * w + x] = 0xFFCC8844.toInt()
        // scattered bright control dots in the top black bar (< 33% of row)
        for (x in listOf(4, 20, 36, 52, 68, 84)) px[2 * w + x] = 0xFFFFFFFF.toInt()
        val rowLit = IntArray(h) { y -> (0 until w).count { px[y * w + it] != 0xFF000000.toInt() } }
        val rows = longestRun(rowLit, w / 3)
        assertEquals(6, rows[0]); assertEquals(47, rows[1])
    }

    @Test
    fun `rect stability tolerance rejects one-frame jitter`() {
        fun close(a: FloatArray, b: FloatArray) =
            abs(a[0] - b[0]) < 0.02f && abs(a[1] - b[1]) < 0.02f &&
                abs(a[2] - b[2]) < 0.02f && abs(a[3] - b[3]) < 0.02f
        val stable = floatArrayOf(0.1f, 0.11f, 0.9f, 0.89f)
        assertTrue(close(stable, floatArrayOf(0.101f, 0.112f, 0.899f, 0.888f)))
        assertTrue(!close(stable, floatArrayOf(0.1f, 0.2f, 0.9f, 0.89f)))
    }
}
