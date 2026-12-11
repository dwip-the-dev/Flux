package com.dwip.flux

import com.dwip.flux.data.ExternalPlayerIntents
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Subtitle / skip-segment forwarding added to the pure external-player specs.
 * VLC reads the String extra "subtitles_location" (verified in VLC-Android
 * source); MX/mpv read Uri-array "subs" extras that the string-only spec
 * layer cannot encode, so those specs carry the values as fields instead.
 * Default (no forwarding args) specs must be byte-identical to before.
 */
class ExternalPlayerForwardingTest {

    @Test
    fun `vlcSpec forwards subtitle url as subtitles_location extra when provided`() {
        val spec = ExternalPlayerIntents.vlcSpec(
            title = "Dune",
            startMs = 90_000L,
            subtitleUrl = "  https://subs.example/dune.en.srt  ",
            subtitleLanguage = " en ",
        )
        assertEquals(ExternalPlayerIntents.VLC_PACKAGE, spec.packageName)
        assertEquals("https://subs.example/dune.en.srt", spec.extras["subtitles_location"])
        assertEquals(
            mapOf(
                "title" to "Dune",
                "position" to "90000",
                "subtitles_location" to "https://subs.example/dune.en.srt",
            ),
            spec.extras,
        )
        assertEquals("https://subs.example/dune.en.srt", spec.subtitleUrl)
        assertEquals("en", spec.subtitleLanguage)
    }

    @Test
    fun `vlcSpec without subtitle url keeps the legacy extras exactly`() {
        val spec = ExternalPlayerIntents.vlcSpec(title = "Dune", startMs = 90_000L)
        assertFalse(spec.extras.containsKey("subtitles_location"))
        assertEquals(mapOf("title" to "Dune", "position" to "90000"), spec.extras)
        assertNull(spec.subtitleUrl)
        assertNull(spec.subtitleLanguage)
    }

    @Test
    fun `blank subtitle url is dropped from both extras and fields`() {
        val spec = ExternalPlayerIntents.vlcSpec(
            title = "Dune",
            startMs = 0L,
            subtitleUrl = "   ",
            subtitleLanguage = "  ",
        )
        assertFalse(spec.extras.containsKey("subtitles_location"))
        assertNull(spec.subtitleUrl)
        assertNull(spec.subtitleLanguage)
        assertEquals(mapOf("title" to "Dune"), spec.extras)
    }

    @Test
    fun `mxSpec and mpvSpec carry subtitle as a field without a string subs extra`() {
        val mx = ExternalPlayerIntents.mxSpec(
            title = "Inception",
            startMs = 42_000L,
            subtitleUrl = "https://subs.example/inception.fr.srt",
            subtitleLanguage = "fr",
        )
        assertEquals("https://subs.example/inception.fr.srt", mx.subtitleUrl)
        assertEquals("fr", mx.subtitleLanguage)
        // MX/mpv expect "subs" as a Uri *array*; a String extra of that name
        // would be silently ignored, so the spec must not emit one.
        assertFalse(mx.extras.containsKey("subs"))
        assertFalse(mx.extras.containsKey("subs.enable"))
        assertEquals(mapOf("title" to "Inception", "position" to "42000"), mx.extras)

        val mpv = ExternalPlayerIntents.mpvSpec(
            title = "Inception",
            startMs = 42_000L,
            subtitleUrl = "https://subs.example/inception.fr.srt",
        )
        assertEquals("https://subs.example/inception.fr.srt", mpv.subtitleUrl)
        assertFalse(mpv.extras.containsKey("subs"))
        assertEquals(mapOf("title" to "Inception", "position" to "42000"), mpv.extras)
    }

    @Test
    fun `valid intro and outro segments land on spec fields`() {
        val spec = ExternalPlayerIntents.mxSpec(
            title = "Show S01E01",
            startMs = 0L,
            introStartMs = 30_000L,
            introEndMs = 120_000L,
            outroStartMs = 3_400_000L,
            outroEndMs = 3_600_000L,
        )
        assertEquals(30_000L, spec.introStartMs)
        assertEquals(120_000L, spec.introEndMs)
        assertEquals(3_400_000L, spec.outroStartMs)
        assertEquals(3_600_000L, spec.outroEndMs)
        // No player documents a string extra for skip segments: fields only.
        assertEquals(mapOf("title" to "Show S01E01"), spec.extras)
    }

    @Test
    fun `invalid or partial segments are dropped as a pair`() {
        val reversed = ExternalPlayerIntents.vlcSpec(
            title = "X",
            startMs = 0L,
            introStartMs = 120_000L,
            introEndMs = 30_000L,
            outroStartMs = 5_000L,
            outroEndMs = 5_000L,
        )
        assertNull(reversed.introStartMs)
        assertNull(reversed.introEndMs)
        assertNull(reversed.outroStartMs)
        assertNull(reversed.outroEndMs)

        val partial = ExternalPlayerIntents.vlcSpec(
            title = "X",
            startMs = 0L,
            introStartMs = 30_000L,
        )
        assertNull(partial.introStartMs)
        assertNull(partial.introEndMs)
    }

    @Test
    fun `negative segment start is clamped to zero`() {
        val spec = ExternalPlayerIntents.mpvSpec(
            title = "X",
            startMs = 0L,
            introStartMs = -5_000L,
            introEndMs = 60_000L,
        )
        assertEquals(0L, spec.introStartMs)
        assertEquals(60_000L, spec.introEndMs)
    }

    @Test
    fun `chooserSpec forwarding fields default to null`() {
        val spec = ExternalPlayerIntents.chooserSpec(title = "Play with")
        assertNull(spec.subtitleUrl)
        assertNull(spec.introStartMs)
        assertNull(spec.introEndMs)
        assertNull(spec.outroStartMs)
        assertNull(spec.outroEndMs)
        assertTrue(spec.extras.keys.none { it.contains("sub") || it.contains("intro") })
    }
}
