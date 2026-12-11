package com.dwip.flux

import com.dwip.flux.data.ExternalPlayerIntents
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExternalPlayerIntentsTest {

    @Test
    fun `vlcSpec targets VLC package with trimmed title and position`() {
        val spec = ExternalPlayerIntents.vlcSpec(title = "  Dune: Part Two  ", startMs = 90_000L)

        assertEquals(ExternalPlayerIntents.VLC_PACKAGE, spec.packageName)
        assertEquals("org.videolan.vlc", spec.packageName)
        assertEquals("Dune: Part Two", spec.extras["title"])
        assertEquals("90000", spec.extras["position"])
        assertEquals(
            mapOf("title" to "Dune: Part Two", "position" to "90000"),
            spec.extras,
        )
    }

    @Test
    fun `vlcSpec omits position for negative startMs and never emits a negative value`() {
        val spec = ExternalPlayerIntents.vlcSpec(title = "Dune", startMs = -5_000L)

        assertEquals("Dune", spec.extras["title"])
        assertFalse(spec.extras.containsKey("position"))
        assertTrue(spec.extras.values.none { it.startsWith("-") })
    }

    @Test
    fun `vlcSpec omits position for zero startMs`() {
        val spec = ExternalPlayerIntents.vlcSpec(title = "Dune", startMs = 0L)

        assertEquals("Dune", spec.extras["title"])
        assertFalse(spec.extras.containsKey("position"))
    }

    @Test
    fun `vlcSpec omits blank or null title`() {
        val blank = ExternalPlayerIntents.vlcSpec(title = "   ", startMs = 1_000L)
        assertFalse(blank.extras.containsKey("title"))
        assertEquals("1000", blank.extras["position"])

        val nullTitle = ExternalPlayerIntents.vlcSpec(title = null, startMs = 0L)
        assertTrue(nullTitle.extras.isEmpty())

        val empty = ExternalPlayerIntents.vlcSpec(title = "", startMs = 0L)
        assertTrue(empty.extras.isEmpty())
    }

    @Test
    fun `mxSpec targets MX package with same title and position rules`() {
        val spec = ExternalPlayerIntents.mxSpec(title = "  Inception ", startMs = 42_000L)

        assertEquals(ExternalPlayerIntents.MX_PACKAGE, spec.packageName)
        assertEquals("com.mxtech.videoplayer.ad", spec.packageName)
        assertEquals("Inception", spec.extras["title"])
        assertEquals("42000", spec.extras["position"])

        // Same omission rules as vlcSpec: blank/null title and non-positive start.
        assertTrue(ExternalPlayerIntents.mxSpec(title = null, startMs = 0L).extras.isEmpty())
        assertTrue(ExternalPlayerIntents.mxSpec(title = "  ", startMs = -1L).extras.isEmpty())
        assertFalse(
            ExternalPlayerIntents.mxSpec(title = "Inception", startMs = -1L)
                .extras.containsKey("position"),
        )
    }

    @Test
    fun `chooserSpec has null package and carries both title keys`() {
        val spec = ExternalPlayerIntents.chooserSpec(title = "  Play with  ")

        assertNull(spec.packageName)
        assertEquals("Play with", spec.extras["title"])
        assertEquals("Play with", spec.extras["android.intent.extra.title"])
        assertEquals(
            mapOf(
                "title" to "Play with",
                "android.intent.extra.title" to "Play with",
            ),
            spec.extras,
        )
    }

    @Test
    fun `chooserSpec omits both title keys for blank or null title`() {
        val blank = ExternalPlayerIntents.chooserSpec(title = "   ")
        assertNull(blank.packageName)
        assertTrue(blank.extras.isEmpty())

        val nullTitle = ExternalPlayerIntents.chooserSpec(title = null)
        assertNull(nullTitle.packageName)
        assertTrue(nullTitle.extras.isEmpty())
    }

    @Test
    fun `mpvSpec targets mpv-android package with same title and position rules`() {
        val spec = ExternalPlayerIntents.mpvSpec(title = "  Inception ", startMs = 42_000L)

        assertEquals(ExternalPlayerIntents.MPV_PACKAGE, spec.packageName)
        assertEquals("is.xyz.mpv", spec.packageName)
        assertEquals("Inception", spec.extras["title"])
        assertEquals("42000", spec.extras["position"])
        assertTrue(ExternalPlayerIntents.mpvSpec(title = null, startMs = 0L).extras.isEmpty())
    }

    @Test
    fun `knownPlayerPackages lists VLC then MX free then MX Pro then mpv`() {
        assertEquals(
            listOf(
                ExternalPlayerIntents.VLC_PACKAGE,
                ExternalPlayerIntents.MX_PACKAGE,
                ExternalPlayerIntents.MX_PRO_PACKAGE,
                ExternalPlayerIntents.MPV_PACKAGE,
            ),
            ExternalPlayerIntents.knownPlayerPackages,
        )
        assertEquals(
            listOf(
                "org.videolan.vlc",
                "com.mxtech.videoplayer.ad",
                "com.mxtech.videoplayer.pro",
                "is.xyz.mpv",
            ),
            ExternalPlayerIntents.knownPlayerPackages,
        )
        assertTrue(ExternalPlayerIntents.isKnownPlayer(ExternalPlayerIntents.MPV_PACKAGE))
        assertTrue(ExternalPlayerIntents.isKnownPlayer("is.xyz.mpv"))
    }

    @Test
    fun `isKnownPlayer is true only for known packages and false for others and null`() {
        assertTrue(ExternalPlayerIntents.isKnownPlayer(ExternalPlayerIntents.VLC_PACKAGE))
        assertTrue(ExternalPlayerIntents.isKnownPlayer(ExternalPlayerIntents.MX_PACKAGE))
        assertTrue(ExternalPlayerIntents.isKnownPlayer(ExternalPlayerIntents.MX_PRO_PACKAGE))
        assertTrue(ExternalPlayerIntents.isKnownPlayer("org.videolan.vlc"))

        assertFalse(ExternalPlayerIntents.isKnownPlayer("com.example.player"))
        assertFalse(ExternalPlayerIntents.isKnownPlayer(""))
        assertFalse(ExternalPlayerIntents.isKnownPlayer("ORG.VIDEOLAN.VLC"))
        assertFalse(ExternalPlayerIntents.isKnownPlayer(null))
    }
}
