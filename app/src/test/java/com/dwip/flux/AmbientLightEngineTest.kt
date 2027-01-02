package com.dwip.flux

import com.dwip.flux.ui.AmbientLightEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AmbientLightEngineTest {

    @Test
    fun `ring zones stay inside the picture rect`() {
        val zones = AmbientLightEngine.ringZones(left = 10, top = 20, right = 90, bottom = 70)
        assertEquals(16, zones.size)
        for (z in zones) {
            assertTrue(z.x >= 10 && z.x + z.w <= 90)
            assertTrue(z.y >= 20 && z.y + z.h <= 70)
        }
        // tiny rects produce no zones (never crashes)
        assertTrue(AmbientLightEngine.ringZones(0, 0, 4, 4).isEmpty())
    }

    @Test
    fun `peak-weighted zone sampling favours a bright highlight over dark bg`() {
        // 8x8 buffer: mostly dark blue, one bright green pixel.
        val w = 8
        val px = IntArray(w * w) { 0xFF000020.toInt() }
        px[3 * w + 3] = 0xFF00FF00.toInt() // pure green at (3,3)
        val zone = AmbientLightEngine.Zone(0, 0, 0, w, w)
        val out = AmbientLightEngine.sampleZone(px, w, zone)
        val g = (out shr 8) and 0xFF
        val b = out and 0xFF
        assertTrue("green should dominate: g=$g b=$b", g > b * 2)
    }

    @Test
    fun `dark floor crushes dark colors to black`() {
        val dark = AmbientLightEngine.gradeColor(0xFF101018.toInt())
        val vOut = AmbientLightEngine.rgbToHsv(
            (dark shr 16) and 0xFF, (dark shr 8) and 0xFF, dark and 0xFF,
        )[2]
        assertEquals(0f, vOut, 0.02f)
    }

    @Test
    fun `saturation boost is damped for skin tones only`() {
        // effective multiplier = output sat / input sat
        val skin = AmbientLightEngine.saturationBoost(0.4f, 20f, 1.6f) / 0.4f
        val green = AmbientLightEngine.saturationBoost(0.4f, 120f, 1.6f) / 0.4f
        assertTrue("skin boosted less than green: skin=$skin green=$green", skin < green)
        assertTrue("green boosted strongly: $green", green > 1.5f)
    }

    @Test
    fun `bright saturated color survives grading and pops`() {
        val blue = 0xFF0040FF.toInt()
        val graded = AmbientLightEngine.gradeColor(blue, 1.55f)
        val hsv = AmbientLightEngine.rgbToHsv(
            (graded shr 16) and 0xFF, (graded shr 8) and 0xFF, graded and 0xFF,
        )
        assertTrue(hsv[1] >= 0.9f)   // saturated
        assertTrue(hsv[2] > 0.9f)    // bright (above dark floor)
    }

    @Test
    fun `smoother has fast attack and slower decay`() {
        val s = AmbientLightEngine.ColorSmoother(attackFrames = 2, decayFrames = 5)
        val black = 0xFF000000.toInt()
        val white = 0xFFFFFFFF.toInt()
        s.step(black)
        var v = black
        repeat(3) { v = s.step(white) }
        val afterAttack = (v and 0xFF)
        assertTrue("attack should reach bright fast: $afterAttack", afterAttack > 150)
        // now decay with black targets
        var d = v
        repeat(3) { d = s.step(black) }
        val afterDecay = (d and 0xFF)
        assertTrue("decay should be gradual: $afterDecay", afterDecay > 30)
    }

    @Test
    fun `scene cut detector flags a big luma jump only`() {
        val det = AmbientLightEngine.SceneCutDetector(0.35f)
        assertFalse(det.update(0.2f)) // first frame: no cut
        assertFalse(det.update(0.3f)) // small change
        assertTrue(det.update(0.9f))  // big jump = cut
    }

    @Test
    fun `sub-bass bloom scales radius not brightness`() {
        val quiet = AmbientLightEngine.subBassRadiusScale(0f)
        val loud = AmbientLightEngine.subBassRadiusScale(1f)
        assertTrue(quiet >= 1.08f && quiet <= 1.09f)
        assertTrue(loud >= 1.14f && loud <= 1.16f)
    }

    @Test
    fun `transient shimmer is capped at ten percent`() {
        assertEquals(0f, AmbientLightEngine.transientShimmer(0f, 1f), 0.0001f)
        assertEquals(0.10f, AmbientLightEngine.transientShimmer(1f, 1f), 0.0001f)
        assertTrue(AmbientLightEngine.transientShimmer(1f, 0.5f) <= 0.10f)
    }

    @Test
    fun `band energies separate sub-bass and high frequency`() {
        // 1 second of 50 Hz sine -> sub-bass high, HF low
        val sr = 44100
        val n = sr
        val low = ShortArray(n) { i ->
            (kotlin.math.sin(2 * Math.PI * 50.0 * i / sr) * 12000).toInt().toShort()
        }
        val (subLow, highLow) = AmbientLightEngine.bandEnergies(low, n, sr)
        assertTrue("sub should be high: $subLow", subLow > 0.3f)
        assertTrue("high should be low: $highLow", highLow < 0.1f)

        // 10 kHz sine -> HF high, sub low
        val high = ShortArray(n) { i ->
            (kotlin.math.sin(2 * Math.PI * 10000.0 * i / sr) * 12000).toInt().toShort()
        }
        val (subHigh, highHigh) = AmbientLightEngine.bandEnergies(high, n, sr)
        assertTrue("sub should be low: $subHigh", subHigh < 0.15f)
        assertTrue("high should be higher: $highHigh", highHigh > 0.2f)
    }

    @Test
    fun `upscale expands proxy buffer nearest-neighbour`() {
        val src = intArrayOf(1, 2, 3, 4)
        val out = AmbientLightEngine.upscaleToScreen(src, 2, 2, 4, 4)
        assertEquals(16, out.size)
        assertEquals(1, out[0]); assertEquals(1, out[1]); assertEquals(2, out[3])
        assertEquals(4, out[15])
    }

    @Test
    fun `dither returns both signs`() {
        var pos = false; var neg = false
        for (x in 0 until 32) for (y in 0 until 8) {
            val d = AmbientLightEngine.dither(x, y, 0)
            if (d > 0) pos = true
            if (d < 0) neg = true
        }
        assertTrue(pos && neg)
    }
}
