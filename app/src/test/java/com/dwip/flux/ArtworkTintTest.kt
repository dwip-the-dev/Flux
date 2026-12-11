package com.dwip.flux

import com.dwip.flux.data.ArtworkTint
import com.dwip.flux.data.ArtworkTintCache
import com.dwip.flux.data.ArtworkTintRoles
import com.dwip.flux.data.OklchColor
import com.dwip.flux.data.OklchMath
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure-math tests for the artwork tint pipeline. No Coil/Palette/Bitmap:
 * the extractor needs a live ImageLoader + Bitmap, so its logic is covered
 * here through the pure functions it delegates to (OKLCH conversion,
 * re-roling, candidate rejection, cache eviction).
 */
class ArtworkTintTest {

    private fun channels(argb: Int): Triple<Int, Int, Int> = Triple(
        (argb shr 16) and 0xFF,
        (argb shr 8) and 0xFF,
        argb and 0xFF,
    )

    private fun assertArgbNear(expected: Int, actual: Int, tolerance: Int = 2) {
        assertEquals(0xFF, (actual ushr 24) and 0xFF)
        val (er, eg, eb) = channels(expected)
        val (ar, ag, ab) = channels(actual)
        assertTrue(
            "R: expected $er (+/-$tolerance) in #%08X but was $ar in #%08X".format(expected, actual),
            abs(er - ar) <= tolerance,
        )
        assertTrue(
            "G: expected $eg (+/-$tolerance) in #%08X but was $ag in #%08X".format(expected, actual),
            abs(eg - ag) <= tolerance,
        )
        assertTrue(
            "B: expected $eb (+/-$tolerance) in #%08X but was $ab in #%08X".format(expected, actual),
            abs(eb - ab) <= tolerance,
        )
    }

    private fun hueDeltaDegrees(expected: Double, actual: Double): Double {
        val raw = abs(expected - actual) % 360.0
        return if (raw > 180.0) 360.0 - raw else raw
    }

    @Test
    fun `known oklch pair encodes to the research green`() {
        // The research pair #53BE70 decodes to L=0.719, so it is the
        // L0.72 encoding (asserted here); L0.70 encodes to #4CB86A.
        assertArgbNear(0xFF53BE70.toInt(), OklchMath.oklchToSrgbArgb(0.72, 0.15, 150.0))
        assertArgbNear(0xFF4CB86A.toInt(), OklchMath.oklchToSrgbArgb(0.70, 0.15, 150.0))
    }

    @Test
    fun `known srgb decodes to its oklch values`() {
        val green = OklchMath.srgbArgbToOklch(0xFF53BE70.toInt())
        assertEquals(0.719, green.lightness, 0.01)
        assertEquals(0.150, green.chroma, 0.01)
        assertTrue(hueDeltaDegrees(150.0, green.hueDegrees) < 1.0)

        val blue = OklchMath.srgbArgbToOklch(0xFF0000FF.toInt())
        assertTrue(hueDeltaDegrees(264.1, blue.hueDegrees) < 0.5)
        assertEquals(0.313, blue.chroma, 0.01)
    }

    @Test
    fun `srgb round-trips through oklch within channel tolerance`() {
        val samples = listOf(
            0xFF53BE70.toInt(),
            0xFF253496.toInt(),
            0xFF052482.toInt(),
            0xFFFF0000.toInt(),
            0xFF00FF00.toInt(),
            0xFF0000FF.toInt(),
            0xFF808080.toInt(),
            0xFFFFFFFF.toInt(),
            0xFF000000.toInt(),
            0xFFA1A1C3.toInt(),
        )
        for (sample in samples) {
            val roundTripped = OklchMath.oklchToSrgbArgb(OklchMath.srgbArgbToOklch(sample))
            assertArgbNear(sample, roundTripped)
        }
    }

    @Test
    fun `hue is preserved when role chroma is capped`() {
        val source = OklchMath.srgbArgbToOklch(0xFF0000FF.toInt()) // pure blue, C~0.31
        val roles = ArtworkTint.rolesForOklch(source)

        val heroHue = OklchMath.srgbArgbToOklch(roles.heroGlow).hueDegrees
        val accentHue = OklchMath.srgbArgbToOklch(roles.accentOnDark).hueDegrees
        assertTrue(hueDeltaDegrees(source.hueDegrees, heroHue) < 3.0)
        assertTrue(hueDeltaDegrees(source.hueDegrees, accentHue) < 3.0)
    }

    @Test
    fun `role lightness and chroma caps are applied`() {
        val roles = ArtworkTint.rolesForArgb(0xFF0000FF.toInt()) // source C~0.31

        val hero = OklchMath.srgbArgbToOklch(roles.heroGlow)
        assertEquals(0.32, hero.lightness, 0.02)
        assertEquals(0.16, hero.chroma, 0.01)

        val accent = OklchMath.srgbArgbToOklch(roles.accentOnDark)
        assertEquals(0.72, accent.lightness, 0.02)
        assertEquals(0.12, accent.chroma, 0.01)

        val ambient = OklchMath.srgbArgbToOklch(roles.ambientSurface)
        assertEquals(0.14, ambient.lightness, 0.02)
        // Half the source chroma would be ~0.16, so the 0.05 cap binds.
        assertEquals(0.05, ambient.chroma, 0.01)

        val fill = OklchMath.srgbArgbToOklch(roles.accentFill)
        assertEquals(0.32, fill.lightness, 0.02)
        assertTrue("accentFill chroma ${fill.chroma} should cap at 0.20", fill.chroma <= 0.20 + 0.01)
        // Same lightness as heroGlow, but the higher cap keeps small fills vivid.
        assertTrue(
            "accentFill chroma ${fill.chroma} should exceed heroGlow chroma ${hero.chroma}",
            fill.chroma > hero.chroma,
        )
    }

    @Test
    fun `ambient surface uses half source chroma below the cap`() {
        // Blue hue used because C0.04 at L0.14 is representable for it in
        // 8-bit sRGB; some hues clip a channel to 0 there and lose chroma.
        val roles = ArtworkTint.rolesForOklch(OklchColor(0.5, 0.08, 264.0))
        val ambient = OklchMath.srgbArgbToOklch(roles.ambientSurface)
        assertEquals(0.04, ambient.chroma, 0.008)
        assertTrue(hueDeltaDegrees(264.0, ambient.hueDegrees) < 5.0)
    }

    @Test
    fun `gamut reduction lowers chroma until channels fit and stays blue`() {
        val mapped = OklchMath.reduceChromaToGamut(0.70, 0.30, 260.0)
        assertEquals(260.0, mapped.hueDegrees, 0.0)
        assertTrue("chroma should be reduced, was ${mapped.chroma}", mapped.chroma < 0.30)
        assertTrue("chroma should not collapse, was ${mapped.chroma}", mapped.chroma > 0.08)

        val linear = OklchMath.linearSrgbFromOklch(mapped)
        for (channel in listOf(linear.r, linear.g, linear.b)) {
            assertTrue("linear channel $channel outside [0,1]", channel in 0.0..1.0)
        }

        val argb = OklchMath.oklchToSrgbArgb(0.70, 0.30, 260.0)
        val (r, g, b) = channels(argb)
        assertTrue("blue should stay the dominant channel: r=$r g=$g b=$b", b > r && b > g)
        assertTrue(b > 150)
    }

    @Test
    fun `gamut reduction fits every hue at high chroma`() {
        var hue = 0.0
        while (hue < 360.0) {
            val mapped = OklchMath.reduceChromaToGamut(0.60, 0.35, hue)
            assertEquals(hue, mapped.hueDegrees, 0.0)
            val linear = OklchMath.linearSrgbFromOklch(mapped)
            for (channel in listOf(linear.r, linear.g, linear.b)) {
                assertTrue(
                    "hue $hue chroma ${mapped.chroma}: linear channel $channel outside [0,1]",
                    channel in -1e-6..1.0 + 1e-6,
                )
            }
            hue += 15.0
        }
    }

    @Test
    fun `grey artwork falls back to neutral indigo roles`() {
        val roles = ArtworkTint.rolesForArgb(0xFF808080.toInt())
        assertEquals(ArtworkTint.FALLBACK_ROLES, roles)
        assertEquals(ArtworkTintRoles.FALLBACK, roles)

        // Fallback constants computed through the pipeline from
        // H285 / C0.05: hero glow at L0.30, ambient at L0.14 with C halved.
        assertArgbNear(0xFF2B2A46.toInt(), roles.heroGlow)
        assertArgbNear(
            0xFF2B2A46.toInt(),
            OklchMath.oklchToSrgbArgb(0.30, 0.05, 285.0),
        )
        assertArgbNear(0xFF080813.toInt(), roles.ambientSurface)
        assertArgbNear(0xFFA1A1C3.toInt(), roles.accentOnDark)
    }

    @Test
    fun `black and white inputs also fall back`() {
        assertEquals(ArtworkTint.FALLBACK_ROLES, ArtworkTint.rolesForArgb(0xFF000000.toInt()))
        assertEquals(ArtworkTint.FALLBACK_ROLES, ArtworkTint.rolesForArgb(0xFFFFFFFF.toInt()))
    }

    @Test
    fun `low chroma threshold decides fallback`() {
        assertEquals(
            ArtworkTint.FALLBACK_ROLES,
            ArtworkTint.rolesForOklch(OklchColor(0.5, 0.029, 120.0)),
        )

        val chromatic = ArtworkTint.rolesForOklch(OklchColor(0.5, 0.04, 120.0))
        assertNotEquals(ArtworkTint.FALLBACK_ROLES, chromatic)
        val heroHue = OklchMath.srgbArgbToOklch(chromatic.heroGlow).hueDegrees
        assertTrue(hueDeltaDegrees(120.0, heroHue) < 5.0)
    }

    @Test
    fun `palette candidate rejection drops near-black near-white and grey`() {
        assertTrue(!ArtworkTint.isPaletteCandidateArgb(0xFF000000.toInt()))
        assertTrue(!ArtworkTint.isPaletteCandidateArgb(0xFF0A0A0A.toInt()))
        assertTrue(!ArtworkTint.isPaletteCandidateArgb(0xFFFFFFFF.toInt()))
        assertTrue(!ArtworkTint.isPaletteCandidateArgb(0xFFF5F5F5.toInt()))
        assertTrue(!ArtworkTint.isPaletteCandidateArgb(0xFF808080.toInt()))

        assertTrue(ArtworkTint.isPaletteCandidateArgb(0xFF0000FF.toInt()))
        assertTrue(ArtworkTint.isPaletteCandidateArgb(0xFF253496.toInt()))
        val mutedButChromatic = OklchMath.oklchToSrgbArgb(0.5, 0.04, 200.0)
        assertTrue(ArtworkTint.isPaletteCandidateArgb(mutedButChromatic))
    }

    @Test
    fun `tint cache evicts least recently used entry past capacity`() {
        val cache = ArtworkTintCache(maxEntries = 24)
        val roles = ArtworkTint.FALLBACK_ROLES
        for (index in 0 until 24) {
            cache.put("64:https://example.com/poster-$index.jpg", roles)
        }
        assertEquals(24, cache.size)

        // Touching entry 0 promotes it; entry 1 becomes the eldest.
        assertNotNull(cache.get("64:https://example.com/poster-0.jpg"))

        cache.put("64:https://example.com/poster-24.jpg", roles)
        assertEquals(24, cache.size)
        assertNull(cache.get("64:https://example.com/poster-1.jpg"))
        assertNotNull(cache.get("64:https://example.com/poster-0.jpg"))
        assertNotNull(cache.get("64:https://example.com/poster-24.jpg"))
    }

    @Test
    fun `tint cache overwriting a key refreshes it without growing`() {
        val cache = ArtworkTintCache(maxEntries = 2)
        val roles = ArtworkTint.FALLBACK_ROLES
        cache.put("64:a", roles)
        cache.put("64:b", roles)
        cache.put("64:a", roles)
        cache.put("64:c", roles)

        assertEquals(2, cache.size)
        assertNotNull(cache.get("64:a"))
        assertNull(cache.get("64:b"))
        assertNotNull(cache.get("64:c"))

        cache.clear()
        assertEquals(0, cache.size)
        assertTrue(!cache.containsKey("64:a"))
    }
}
