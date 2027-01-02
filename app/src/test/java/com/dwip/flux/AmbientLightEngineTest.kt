package com.dwip.flux

import com.dwip.flux.ui.AmbientLightEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AmbientLightEngineTest {

    @Test
    fun `zone energy gates dark regions to zero`() {
        assertEquals(0f, AmbientLightEngine.zoneEnergy(0.05f, 0.2f), 0.0001f)
        assertTrue("normal scene should emit soft light", AmbientLightEngine.zoneEnergy(0.45f, 0.35f) > 0.05f)
        assertTrue(AmbientLightEngine.zoneEnergy(0.95f, 0.9f) > 0.8f)
    }

    @Test
    fun `32 zone rects cover all four sides inside picture bounds`() {
        val rects = AmbientLightEngine.zoneRects(48, 27)
        assertEquals(32, rects.size)
        for (z in rects) {
            assertTrue(z[0] >= 0 && z[0] + z[2] <= 48)
            assertTrue(z[1] >= 0 && z[1] + z[3] <= 27)
        }
        assertEquals(listOf(0, 1, 2, 3), rects.map { it[4] }.distinct().sorted())
    }

    @Test
    fun `sample zone favours a bright highlight over dark background`() {
        val px = IntArray(64) { 0xFF000020.toInt() }
        px[4 * 8 + 4] = 0xFF00FF00.toInt()
        val c = AmbientLightEngine.sampleZone(px, 8, 0, 0, 8, 8)
        val g = (c shr 8) and 0xFF
        val b = c and 0xFF
        assertTrue("g=$g b=$b", g > b * 2)
    }

    @Test
    fun `neighbor blur removes scallops while preserving locality`() {
        val e = FloatArray(32)
        e[9] = 1f
        val b = AmbientLightEngine.neighborBlur(e)
        assertEquals(0.6f, b[9], 0.001f)
        assertEquals(0.2f, b[8], 0.001f)
        assertEquals(0.2f, b[10], 0.001f)
        assertEquals(0f, b[0], 0.001f)
    }

    @Test
    fun `envelope snaps on attack, holds peak, then decays`() {
        val env = AmbientLightEngine.ZoneEnvelope(attack = 0.6f, holdFrames = 2, decay = 0.2f)
        val a = env.step(1f)
        assertTrue("attack: $a", a > 0.5f)
        val h1 = env.step(0f)
        assertEquals(a, h1, 0.001f)
        val h2 = env.step(0f)
        assertEquals(a, h2, 0.001f)
        val d = env.step(0f)
        assertTrue("decay: $d", d < a && d > 0f)
    }

    @Test
    fun `reinhard tonemap never clips to flat white`() {
        assertEquals(0.5f, AmbientLightEngine.reinhard(1f), 0.001f)
        assertTrue(AmbientLightEngine.reinhard(10f) < 0.95f)
    }

    @Test
    fun `temperature shift desaturates core and saturates outer edge`() {
        val coreC = AmbientLightEngine.temperatureShift(255, 90, 10, 0f)
        val outerC = AmbientLightEngine.temperatureShift(255, 90, 10, 1f)
        val core = AmbientLightEngine.rgbToHsv(
            (coreC shr 16) and 0xFF, (coreC shr 8) and 0xFF, coreC and 0xFF,
        )
        val outer = AmbientLightEngine.rgbToHsv(
            (outerC shr 16) and 0xFF, (outerC shr 8) and 0xFF, outerC and 0xFF,
        )
        assertTrue("core less saturated than outer: ${core[1]} vs ${outer[1]}", core[1] < outer[1])
    }

    @Test
    fun `rim falloff steep and dither within one lsb`() {
        assertTrue(AmbientLightEngine.rimFalloff(48f) < 0.2f)
        for (x in 0 until 32) for (y in 0 until 16) {
            val d = AmbientLightEngine.dither(x, y, 0)
            assertTrue(d in -1..1)
        }
    }

    @Test
    fun `detect picture rect excludes baked-in black bars`() {
        val w = 48; val h = 27
        val px = IntArray(w * h) { 0xFF000000.toInt() }
        for (y in 4 until 23) for (x in 5 until 43) px[y * w + x] = 0xFFCC8844.toInt()
        val r = AmbientLightEngine.detectPictureRect(px, w, h)
        assertTrue(r[1] > 0.1f && r[3] < 0.9f)
        assertTrue(r[0] > 0.08f && r[2] < 0.92f)
    }

    @Test
    fun `detect ignores scattered controls in letterbox`() {
        val w = 48; val h = 27
        val px = IntArray(w * h) { 0xFF000000.toInt() }
        for (y in 4 until 23) for (x in 0 until w) px[y * w + x] = 0xFFCC8844.toInt()
        for (x in listOf(2, 14, 26, 38)) px[1 * w + x] = 0xFFFFFFFF.toInt()
        val r = AmbientLightEngine.detectPictureRect(px, w, h)
        assertEquals(4f / 27f, r[1], 0.001f)
    }

    @Test
    fun `skin tones graded with damped saturation`() {
        val skin = AmbientLightEngine.gradeColor(0xFFC08050.toInt(), 1.6f)
        val hsv = AmbientLightEngine.rgbToHsv(
            (skin shr 16) and 0xFF, (skin shr 8) and 0xFF, skin and 0xFF,
        )
        assertTrue(AmbientLightEngine.isSkinTone(20f, 0.4f))
        assertFalse(AmbientLightEngine.isSkinTone(180f, 0.9f))
        assertTrue("skin sat ${hsv[1]}", hsv[1] < 0.6f)
    }
}
