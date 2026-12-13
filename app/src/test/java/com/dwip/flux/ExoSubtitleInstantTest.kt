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
    fun `language codes match across iso variants and long names`() {
        val byCode = listOf(candidate(language = "en"))
        assertEquals(0, EnginePlaybackPolicy.matchExternalSubtitleTrack(byCode, sub(lang = "eng"))?.trackIndex)
        assertEquals(0, EnginePlaybackPolicy.matchExternalSubtitleTrack(byCode, sub(lang = "English"))?.trackIndex)
        val byLongName = listOf(candidate(language = "English"))
        assertEquals(0, EnginePlaybackPolicy.matchExternalSubtitleTrack(byLongName, sub(lang = "en-US"))?.trackIndex)
    }

    @Test
    fun `ambiguous language-only matches resolve deterministically to the first`() {
        val candidates = listOf(
            candidate(track = 0, language = "en", label = "EN"),
            candidate(track = 1, language = "en", label = "EN"),
        )
        val match = EnginePlaybackPolicy.matchExternalSubtitleTrack(candidates, sub(source = "OpenSubtitles"))
        assertEquals(0, match?.trackIndex)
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
