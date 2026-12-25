package com.dwip.flux

import androidx.media3.common.MimeTypes
import com.dwip.flux.data.AutoSubSyncEngine
import com.dwip.flux.data.SubdlSubsSource
import com.dwip.flux.data.SubtitleTrack
import com.dwip.flux.ui.AiSyncSubtitlePolicy
import com.dwip.flux.ui.EnginePlaybackPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Regression guards for subtitle loading/selection and AI subtitle sync:
 *  - hour-less WebVTT timestamps parse and rewrite,
 *  - TTML timing attributes rewrite and use the .ttml extension,
 *  - the selected external/AI-synced track survives the 32-track engine cap,
 *  - extensionless subtitle URLs use the upstream format hint,
 *  - a second AI sync never re-syncs an already rewritten local file.
 */
class SubtitleSyncFixTest {

    @Test
    fun `hourless webvtt cues parse and rewrite`() {
        val vtt = "WEBVTT\n\n00:01.000 --> 00:03.000 align:start\nHello\n"
        val cues = AutoSubSyncEngine.parseSubtitleCues(vtt)
        assertEquals(1, cues.size)
        assertEquals(1_000L, cues[0].startMs)
        assertEquals(3_000L, cues[0].endMs)

        val shifted = AutoSubSyncEngine.rewriteSrtWithTransform(vtt, offsetSec = 2.0, speedRatio = 1.0)
        assertTrue(shifted.contains("00:00:03.000 --> 00:00:05.000"))
        // Cue settings after the timing line must be preserved.
        assertTrue(shifted.contains("align:start"))
    }

    @Test
    fun `ttml timing attributes rewrite and keep ttml extension`() {
        val ttml = """
            <tt xmlns="http://www.w3.org/ns/ttml">
              <body><div>
                <p begin="00:01:02.500" end="00:01:05.000">Hello</p>
              </div></body>
            </tt>
        """.trimIndent()
        assertEquals("ttml", AutoSubSyncEngine.subtitleFileExtension(ttml))
        val shifted = AutoSubSyncEngine.rewriteSrtWithTransform(ttml, offsetSec = 2.0, speedRatio = 1.0)
        assertTrue(shifted.contains("""begin="00:01:04.500""""))
        assertTrue(shifted.contains("""end="00:01:07.000""""))
        assertTrue(shifted.contains(">Hello</p>"))
    }

    @Test
    fun `selected subtitle survives the 32 track engine cap`() {
        val subs = (1..40).map { i ->
            SubtitleTrack(url = "https://subs.test/$i.srt", lang = "en", source = "Test")
        }
        val ai = SubtitleTrack(
            url = "file:///cache/vad_synced.srt",
            lang = "en",
            source = "SubDL · VAD Synced",
        )
        val loaded = EnginePlaybackPolicy.limitSubtitles(subs + ai, selectedUrl = ai.url, max = 32)
        assertEquals(32, loaded.size)
        assertEquals(ai.url, loaded.first().url)
    }

    @Test
    fun `extensionless subdl urls use the upstream format hint`() {
        val vttUrl = "https://dl.subdl.com/subtitle/123/456"
        assertEquals(
            MimeTypes.TEXT_VTT,
            EnginePlaybackPolicy.subtitleMimeType(
                vttUrl,
                formatHint = SubdlSubsSource.normalizeFormat("VTT"),
            ),
        )
        assertEquals(
            MimeTypes.TEXT_SSA,
            EnginePlaybackPolicy.subtitleMimeType(vttUrl, formatHint = "ass"),
        )
        assertEquals(
            MimeTypes.APPLICATION_TTML,
            EnginePlaybackPolicy.subtitleMimeType(vttUrl, formatHint = "ttml"),
        )
    }

    @Test
    fun `ai sync skips already rewritten file when online subtitle exists`() {
        val online = SubtitleTrack(url = "https://subs.test/en.srt", lang = "en", source = "SubDL")
        val synced = SubtitleTrack(
            url = "file:///cache/vad_synced.srt",
            lang = "en",
            source = "SubDL · VAD Synced",
        )
        val ordered = AiSyncSubtitlePolicy.orderedCandidates(
            activeExternal = synced,
            all = listOf(synced, online),
            preferredLanguage = "en",
        )
        assertEquals(listOf(online.url), ordered.map { it.url })
    }
}
