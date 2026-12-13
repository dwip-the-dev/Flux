package com.dwip.flux

import com.dwip.flux.ui.AiSyncCompletionPolicy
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
}
