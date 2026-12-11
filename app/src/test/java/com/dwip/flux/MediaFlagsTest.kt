package com.dwip.flux

import com.dwip.flux.ui.MediaFlagGroup
import com.dwip.flux.ui.MediaFlags
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaFlagsTest {

    private fun labels(flags: MediaFlags): List<String> = flags.allFlags.map { it.label }

    @Test
    fun `parse extracts resolution codec hdr audio and source from a dotted release name`() {
        val flags = MediaFlags.parse("Movie.2024.2160p.WEB-DL.DV.HDR10+.TrueHD.Atmos.x265-GRP")

        assertEquals("4K", flags.resolution)
        assertEquals(listOf("HEVC"), flags.videoCodecs)
        assertEquals(listOf("DV", "HDR10+"), flags.hdrFormats)
        assertEquals(listOf("TrueHD", "Atmos"), flags.audio)
        assertEquals("WEB", flags.source)
        // Grouped order: resolution, video, HDR, audio, source.
        assertEquals(
            listOf(
                "4K" to MediaFlagGroup.RESOLUTION,
                "HEVC" to MediaFlagGroup.VIDEO,
                "DV" to MediaFlagGroup.HDR,
                "HDR10+" to MediaFlagGroup.HDR,
                "TrueHD" to MediaFlagGroup.AUDIO,
                "Atmos" to MediaFlagGroup.AUDIO,
                "WEB" to MediaFlagGroup.SOURCE,
            ),
            flags.allFlags.map { it.label to it.group },
        )
    }

    @Test
    fun `parse handles h264 aac hdtv and quality-only resolution`() {
        val flags = MediaFlags.parse("Show.S01E01.720p.HDTV.x264.AAC")

        assertEquals("720p", flags.resolution)
        assertEquals(listOf("H.264"), flags.videoCodecs)
        assertEquals(listOf("AAC"), flags.audio)
        assertEquals("HDTV", flags.source)
        assertEquals("1080p", MediaFlags.parse("", "1080p").resolution)
        assertEquals("480p", MediaFlags.parse("Old.Movie.480p.BluRay.DTS").resolution)
        assertEquals("BluRay", MediaFlags.parse("Old.Movie.480p.BluRay.DTS").source)
    }

    @Test
    fun `parse picks highest resolution when several are listed`() {
        assertEquals("1080p", MediaFlags.parse("Pack.480p.720p.1080p.WEB").resolution)
        assertEquals("4K", MediaFlags.parse("Pack.1080p.2160p.WEB").resolution)
        assertEquals("1080p", MediaFlags.parse("Movie.1080p60.WEB").resolution)
    }

    @Test
    fun `parse distinguishes HDR flavours and falls back to bare HDR only when alone`() {
        assertEquals(listOf("HDR10+"), MediaFlags.parse("Movie.1080p.WEB.HDR10+").hdrFormats)
        assertEquals(listOf("HDR10"), MediaFlags.parse("Movie.1080p.WEB.HDR10").hdrFormats)
        assertEquals(listOf("HLG"), MediaFlags.parse("Movie.1080p.WEB.HLG").hdrFormats)
        assertEquals(listOf("HDR"), MediaFlags.parse("Movie.1080p.WEB.HDR").hdrFormats)
        assertEquals(
            listOf("DV", "HDR10"),
            MediaFlags.parse("Movie.1080p.WEB.DOLBY VISION.HDR10").hdrFormats,
        )
        // DV inside a word (Adventure/DVD) is not a token.
        assertTrue(MediaFlags.parse("Adventure.Time.2023.480p.WEBRip.AV1.EAC3").hdrFormats.isEmpty())
        assertTrue(MediaFlags.parse("Adventure.Time.2023.480p.WEBRip.AV1.EAC3").videoCodecs.contains("AV1"))
    }

    @Test
    fun `parse reads audio variants without confusing AC3 and EAC3`() {
        val eac3 = MediaFlags.parse("Movie.720p.WEB.DD+5.1.AAC")
        assertEquals(listOf("EAC3", "AAC"), eac3.audio)

        val ac3 = MediaFlags.parse("Movie.720p.WEB.AC3")
        assertEquals(listOf("AC3"), ac3.audio)

        val dts = MediaFlags.parse("Movie.1080p.BluRay.DTS-HD.MA.True-HD")
        assertEquals(listOf("TrueHD", "DTS"), dts.audio)
        assertEquals("BluRay", dts.source)

        val dtsX = MediaFlags.parse("Movie.1080p.WEB.DTS:X.Atmos")
        assertEquals(listOf("DTS", "Atmos"), dtsX.audio)
    }

    @Test
    fun `parse reads CAM and TS sources`() {
        assertEquals("CAM", MediaFlags.parse("Film.CAM.AC3").source)
        assertEquals("TS", MediaFlags.parse("Film.720p.TS").source)
        assertEquals("TS", MediaFlags.parse("Film.TELESYNC").source)
    }

    @Test
    fun `parse of blank input is empty`() {
        val flags = MediaFlags.parse("", null)
        assertTrue(flags.isEmpty)
        assertNull(flags.resolution)
        assertNull(flags.source)
        assertTrue(MediaFlags.parse(null, null).isEmpty)
        assertTrue(MediaFlags.parse("Some Title 2024").isEmpty)
    }

    @Test
    fun `badgesExcluding drops flags already shown by the quality badge`() {
        val flags = MediaFlags.parse("Movie.2024.1080p.WEB-DL.x265.TrueHD")

        // No existing badge: everything renders, resolution included.
        assertEquals(
            listOf("1080p", "HEVC", "TrueHD", "WEB"),
            flags.badgesExcluding(null).map { it.label },
        )
        // Quality badge already says 1080p: resolution is deduped away only.
        assertEquals(
            listOf("HEVC", "TrueHD", "WEB"),
            flags.badgesExcluding("1080p").map { it.label },
        )
        // A different existing badge keeps the parsed resolution.
        assertTrue(flags.badgesExcluding("4K").any { it.label == "1080p" })
        // Codec tokens in the existing badge also dedupe (x265 == HEVC).
        assertEquals(
            listOf("TrueHD", "WEB"),
            flags.badgesExcluding("1080p x265").map { it.label },
        )
    }
}
