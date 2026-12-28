package com.dwip.flux

import com.dwip.flux.data.SubtitleTrack
import com.dwip.flux.ui.AiSyncApplyPolicy
import com.dwip.flux.ui.AiSyncCompletionPolicy
import com.dwip.flux.ui.AiSyncSubtitlePolicy
import com.dwip.flux.ui.SubtitleDelayEnginePolicy
import com.dwip.flux.ui.VlcSubtitleDedupePolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Guards two player subtitle invariants:
 *  - a non-zero subtitle delay only renders under libmpv, so the player
 *    must be on MPV whenever a delay is in effect (seeded defaults and
 *    manual engine cycles included) instead of silently discarding it;
 *  - an AI-sync result may only be applied to the exact stream URL it was
 *    started on — completions arriving after a source/episode switch are
 *    dropped, never applied to whatever is playing now.
 */
class SubtitleEngineGuardPolicyTest {

    @Test
    fun `non-zero delay requires mpv`() {
        assertTrue(SubtitleDelayEnginePolicy.requiresMpv(0.5))
        assertTrue(SubtitleDelayEnginePolicy.requiresMpv(-2.0))
        assertFalse(SubtitleDelayEnginePolicy.requiresMpv(0.0))
        assertFalse(SubtitleDelayEnginePolicy.requiresMpv(Double.NaN))
        assertFalse(SubtitleDelayEnginePolicy.requiresMpv(Double.POSITIVE_INFINITY))
    }

    @Test
    fun `ai sync completion applies only to its originating stream`() {
        assertTrue(AiSyncCompletionPolicy.shouldApply("https://cdn.test/a.mkv", "https://cdn.test/a.mkv"))
        assertFalse(AiSyncCompletionPolicy.shouldApply("https://cdn.test/a.mkv", "https://cdn.test/b.mkv"))
        assertFalse(AiSyncCompletionPolicy.shouldApply(null, "https://cdn.test/a.mkv"))
        assertFalse(AiSyncCompletionPolicy.shouldApply("", ""))
        assertFalse(AiSyncCompletionPolicy.shouldApply("https://cdn.test/a.mkv", null))
    }

    @Test
    fun `vlc subtitle dedupe key changes with the media so a new episode starts empty`() {
        // The addSlave dedupe set is remembered under this key. If it were
        // keyed on the composition only, a subtitle picked on episode 1 and
        // re-picked on episode 2 would be skipped and never render.
        assertEquals(
            VlcSubtitleDedupePolicy.key("https://cdn.test/ep1.mkv"),
            VlcSubtitleDedupePolicy.key("https://cdn.test/ep1.mkv"),
        )
        assertNotEquals(
            VlcSubtitleDedupePolicy.key("https://cdn.test/ep1.mkv"),
            VlcSubtitleDedupePolicy.key("https://cdn.test/ep2.mkv"),
        )
        assertNotEquals(
            VlcSubtitleDedupePolicy.key("https://cdn.test/ep1.mkv"),
            VlcSubtitleDedupePolicy.key("https://other.test/ep1.mkv"),
        )
    }

    private fun sub(url: String, lang: String, source: String = "OpenSubtitles v3") =
        SubtitleTrack(url = url, lang = lang, source = source)

    @Test
    fun `ai sync candidates put the active external sub first, then preferred language`() {
        val active = sub("https://subs.test/active.srt", "es")
        val en1 = sub("https://subs.test/en1.srt", "en")
        val en2 = sub("https://subs.test/en2.srt", "English")
        val fr = sub("https://subs.test/fr.srt", "fr")
        val ordered = AiSyncSubtitlePolicy.orderedCandidates(active, listOf(en1, fr, en2), "en")
        assertEquals(listOf(active, en1, en2, fr), ordered)
    }

    @Test
    fun `ai sync candidates fall back to listed order without an active sub`() {
        val fr = sub("https://subs.test/fr.srt", "fr")
        val en = sub("https://subs.test/en.srt", "eng")
        assertEquals(listOf(en, fr), AiSyncSubtitlePolicy.orderedCandidates(null, listOf(fr, en), "en"))
        assertEquals(listOf(fr, en), AiSyncSubtitlePolicy.orderedCandidates(null, listOf(fr, en), null))
    }

    @Test
    fun `ai sync apply policy rejects huge offsets only when confidence is weak`() {
        assertTrue(AiSyncApplyPolicy.shouldApplyOffset(2.0, 0.5f))
        assertTrue(AiSyncApplyPolicy.shouldApplyOffset(45.0, 0.5f))
        assertFalse(AiSyncApplyPolicy.shouldApplyOffset(45.0, 0.1f))
        assertFalse(AiSyncApplyPolicy.shouldApplyOffset(Double.NaN, 0.5f))
        assertFalse(AiSyncApplyPolicy.shouldApplyOffset(Double.POSITIVE_INFINITY, 0.5f))
    }

    @Test
    fun `ai sync candidates drop blank urls and duplicates`() {
        val en = sub("https://subs.test/en.srt", "en")
        val blankActive = sub("", "en")
        val ordered = AiSyncSubtitlePolicy.orderedCandidates(blankActive, listOf(en, en.copy(), sub("   ", "en")), "en")
        assertEquals(listOf(en), ordered)
        assertEquals(emptyList<SubtitleTrack>(), AiSyncSubtitlePolicy.orderedCandidates(null, listOf(sub("", "en")), "en"))
    }
}
