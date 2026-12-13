package com.dwip.flux

import com.dwip.flux.data.SubtitleTrack
import com.dwip.flux.ui.EnginePlaybackPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Guards [EnginePlaybackPolicy.matchExternalSubtitleTrack]: the instant
 * (no-reload) external-subtitle path in ExoPlayer picks the already-loaded
 * text track whose identity matches the chosen external subtitle — exact
 * format id (the subtitle URL is used as the Media3 configuration id),
 * then exact "LANG · source" label, then language-code equivalence.
 * No match must yield null so the caller falls back to rebuilding the
 * media item instead of silently selecting the wrong track.
 */
class ExoSubtitleInstantTest {

    private fun candidate(
        group: Int = 0,
        track: Int = 0,
        formatId: String? = null,
        language: String? = null,
        label: String? = null,
    ) = EnginePlaybackPolicy.ExoTextTrackCandidate(
        groupIndex = group, trackIndex = track, formatId = formatId, language = language, label = label,
    )

    private fun sub(url: String = "https://subs.test/en.srt", lang: String = "en", source: String = "SubDL") =
        SubtitleTrack(url = url, lang = lang, source = source)

    @Test
    fun `exact format id wins over an earlier language match`() {
        val candidates = listOf(
            candidate(group = 0, track = 0, formatId = "https://subs.test/other.srt", language = "en", label = "EN"),
            candidate(group = 0, track = 1, formatId = "https://subs.test/en.srt", language = "es", label = "ES"),
        )
        val match = EnginePlaybackPolicy.matchExternalSubtitleTrack(candidates, sub())
        assertEquals(1, match?.trackIndex)
    }

    @Test
    fun `label with language and source wins over language alone`() {
        val candidates = listOf(
            candidate(track = 0, language = "en", label = "EN"),
            candidate(track = 1, language = "fr", label = "EN · SubDL"),
        )
        val match = EnginePlaybackPolicy.matchExternalSubtitleTrack(candidates, sub())
        assertEquals(1, match?.trackIndex)
    }

    @Test
    fun `language-only matches do not instant-match (fallback rebuild loads the right sub)`() {
        // A same-language built-in track must never hijack selection of an
        // external/AI-synced subtitle: only exact format-id (the URL) or
        // exact "LANG · source" label may take the instant path.
        val byCode = listOf(candidate(language = "en"))
        assertNull(EnginePlaybackPolicy.matchExternalSubtitleTrack(byCode, sub(lang = "eng")))
        assertNull(EnginePlaybackPolicy.matchExternalSubtitleTrack(byCode, sub(lang = "English")))
        val byLongName = listOf(candidate(language = "English"))
        assertNull(EnginePlaybackPolicy.matchExternalSubtitleTrack(byLongName, sub(lang = "en-US")))
    }

    @Test
    fun `ambiguous language-only candidates yield null`() {
        val candidates = listOf(
            candidate(track = 0, language = "en", label = "EN"),
            candidate(track = 1, language = "en", label = "EN"),
        )
        assertNull(EnginePlaybackPolicy.matchExternalSubtitleTrack(candidates, sub(source = "OpenSubtitles")))
    }

    @Test
    fun `subtitle mime follows the uri path, not query substrings`() {
        // Extensionless signed CDN urls with tokens: path decides.
        assertEquals(
            androidx.media3.common.MimeTypes.TEXT_VTT,
            EnginePlaybackPolicy.subtitleMimeType("https://cdn.test/subs/en.vtt?token=abc123"),
        )
        assertEquals(
            androidx.media3.common.MimeTypes.TEXT_SSA,
            EnginePlaybackPolicy.subtitleMimeType("https://cdn.test/subs/en.ass?token=x"),
        )
        assertEquals(
            androidx.media3.common.MimeTypes.APPLICATION_TTML,
            EnginePlaybackPolicy.subtitleMimeType("https://cdn.test/subs/en.ttml"),
        )
        // A .vtt appearing only in the query must not flip an .srt path.
        assertEquals(
            androidx.media3.common.MimeTypes.APPLICATION_SUBRIP,
            EnginePlaybackPolicy.subtitleMimeType("https://cdn.test/subs/en.srt?next=.vtt"),
        )
        assertEquals(
            androidx.media3.common.MimeTypes.APPLICATION_SUBRIP,
            EnginePlaybackPolicy.subtitleMimeType("https://cdn.test/subs/en.SRT?token=x"),
        )
    }

    @Test
    fun `subtitle mime sniffs body when the path has no extension`() {
        assertEquals(
            androidx.media3.common.MimeTypes.TEXT_VTT,
            EnginePlaybackPolicy.subtitleMimeType("https://cdn.test/subs/12345?token=x", bodyHint = "WEBVTT\n\n00:01.000 --> 00:04.000"),
        )
        assertEquals(
            androidx.media3.common.MimeTypes.TEXT_SSA,
            EnginePlaybackPolicy.subtitleMimeType("https://cdn.test/subs/12345", bodyHint = "[Script Info]\nTitle: x"),
        )
        assertEquals(
            androidx.media3.common.MimeTypes.APPLICATION_TTML,
            EnginePlaybackPolicy.subtitleMimeType("https://cdn.test/subs/12345", bodyHint = "<?xml version=\"1.0\"?><tt xmlns=\"http://www.w3.org/ns/ttml\">"),
        )
        assertEquals(
            androidx.media3.common.MimeTypes.APPLICATION_SUBRIP,
            EnginePlaybackPolicy.subtitleMimeType("https://cdn.test/subs/12345"),
        )
    }

    @Test
    fun `unrelated candidates and empty lists yield null`() {
        assertNull(
            EnginePlaybackPolicy.matchExternalSubtitleTrack(
                listOf(candidate(language = "es", label = "ES")),
                sub(),
            )
        )
        assertNull(EnginePlaybackPolicy.matchExternalSubtitleTrack(emptyList(), sub()))
    }
}
