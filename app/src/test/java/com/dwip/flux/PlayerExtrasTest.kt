package com.dwip.flux

import com.dwip.flux.data.AutoSubtitlePolicy
import com.dwip.flux.data.ChapterList
import com.dwip.flux.data.EscalatingSkipPolicy
import com.dwip.flux.data.EscalatingSkipTracker
import com.dwip.flux.data.FailoverDebouncePolicy
import com.dwip.flux.data.HoldSpeedPolicy
import com.dwip.flux.data.PlaybackIntentPolicy
import com.dwip.flux.data.ProgressSavePolicy
import com.dwip.flux.data.StallProgressPolicy
import com.dwip.flux.data.PlayerAudioConfig
import com.dwip.flux.data.PlayerChapter
import com.dwip.flux.data.PlayerDefaults
import com.dwip.flux.data.PlayerDefaultsKeys
import com.dwip.flux.data.PlayerDefaultsPolicy
import com.dwip.flux.data.PreferredSubtitleHint
import com.dwip.flux.data.SeekbarTimeMode
import com.dwip.flux.data.SeekbarTimePolicy
import com.dwip.flux.data.SleepTimerPolicy
import com.dwip.flux.data.SelectedVideoFormat
import com.dwip.flux.data.StillWatchingPolicy
import com.dwip.flux.data.StreamInfoPolicy
import com.dwip.flux.data.SubtitlePreferenceAction
import com.dwip.flux.data.SubtitlePreferencePolicy
import com.dwip.flux.data.SubtitleTrackCandidate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import java.util.TimeZone
import org.junit.Test

class PlayerExtrasTest {

    private fun chapter(title: String, startMs: Long, endMs: Long = 0L) =
        PlayerChapter(title = title, startMs = startMs, endMs = endMs)

    // ---------- ChapterList.normalize ----------

    @Test
    fun `normalize sorts drops negative starts fills ends and names blank chapters`() {
        val normalized = ChapterList.normalize(
            raw = listOf(
                chapter("C", 20_000L),
                chapter("Intro", 0L),
                chapter("   ", 10_000L),
                chapter("Bad", -5_000L, 1_000L),
            ),
            durationMs = 30_000L,
        )

        assertEquals(listOf(0L, 10_000L, 20_000L), normalized.map { it.startMs })
        assertEquals(listOf(10_000L, 20_000L, 30_000L), normalized.map { it.endMs })
        // Blank title at final index 1 falls back to "Chapter 2".
        assertEquals(listOf("Intro", "Chapter 2", "C"), normalized.map { it.title })
    }

    @Test
    fun `normalize trims titles and preserves a valid end`() {
        val normalized = ChapterList.normalize(
            raw = listOf(
                chapter("  Opening  ", 0L, 4_000L),
                chapter("Main", 10_000L),
            ),
            durationMs = 20_000L,
        )

        assertEquals("Opening", normalized[0].title)
        assertEquals(4_000L, normalized[0].endMs) // valid end kept, not filled to next start
        assertEquals(20_000L, normalized[1].endMs) // last chapter fills to duration
    }

    @Test
    fun `normalize dedupes same start preferring first non-blank title`() {
        val normalized = ChapterList.normalize(
            raw = listOf(
                chapter("", 5_000L),
                chapter("  Real  ", 5_000L),
                chapter("Later Duplicate", 5_000L),
                chapter("Second", 9_000L),
            ),
            durationMs = 12_000L,
        )

        assertEquals(2, normalized.size)
        assertEquals("Real", normalized[0].title)
        assertEquals(9_000L, normalized[0].endMs)
        assertEquals(12_000L, normalized[1].endMs)
    }

    @Test
    fun `normalize dedupe with all blank titles falls back to Chapter 1`() {
        val normalized = ChapterList.normalize(
            raw = listOf(chapter("  ", 5_000L), chapter("", 5_000L)),
            durationMs = 0L,
        )

        assertEquals(1, normalized.size)
        assertEquals("Chapter 1", normalized[0].title)
        assertEquals(5_001L, normalized[0].endMs)
    }

    @Test
    fun `normalize with unknown duration ends last chapter at max of raw end and start plus 1`() {
        val normalized = ChapterList.normalize(
            raw = listOf(chapter("A", 0L), chapter("B", 5_000L)),
            durationMs = 0L,
        )

        assertEquals(5_000L, normalized[0].endMs) // filled from next start
        assertEquals(5_001L, normalized[1].endMs) // max(raw 0, 5000 + 1)
    }

    @Test
    fun `normalize last chapter starting at or past a known duration ends at start plus 1`() {
        val normalized = ChapterList.normalize(
            raw = listOf(chapter("Only", 5_000L)),
            durationMs = 3_000L,
        )

        assertEquals(1, normalized.size)
        assertEquals(5_001L, normalized[0].endMs)
    }

    @Test
    fun `normalize returns empty for empty or all-negative input`() {
        assertTrue(ChapterList.normalize(emptyList(), 60_000L).isEmpty())
        assertTrue(
            ChapterList.normalize(
                listOf(chapter("Bad", -1L, 1_000L), chapter("Worse", -100L)),
                60_000L,
            ).isEmpty(),
        )
    }

    // ---------- chapterAt / nextChapter ----------

    private val sampleChapters = ChapterList.normalize(
        raw = listOf(
            chapter("Intro", 0L),
            chapter("Middle", 10_000L),
            chapter("End", 20_000L),
        ),
        durationMs = 30_000L,
    )

    @Test
    fun `chapterAt handles before-first exact-start between and after-last positions`() {
        val offsetChapters = ChapterList.normalize(
            raw = listOf(chapter("Late Start", 5_000L), chapter("Second", 15_000L)),
            durationMs = 30_000L,
        )
        assertNull(ChapterList.chapterAt(offsetChapters, 0L))
        assertNull(ChapterList.chapterAt(offsetChapters, 4_999L))
        assertNull(ChapterList.chapterAt(emptyList(), 0L))

        assertEquals("Intro", ChapterList.chapterAt(sampleChapters, 0L)?.title) // exact first start
        assertEquals("Middle", ChapterList.chapterAt(sampleChapters, 10_000L)?.title) // exact start
        assertEquals("Middle", ChapterList.chapterAt(sampleChapters, 15_000L)?.title) // between
        assertEquals("Middle", ChapterList.chapterAt(sampleChapters, 19_999L)?.title)
        assertEquals("End", ChapterList.chapterAt(sampleChapters, 20_000L)?.title)
        assertEquals("End", ChapterList.chapterAt(sampleChapters, 999_999L)?.title) // after last end
    }

    @Test
    fun `nextChapter returns first chapter starting after the position`() {
        assertEquals("Middle", ChapterList.nextChapter(sampleChapters, 0L)?.title)
        assertEquals("Middle", ChapterList.nextChapter(sampleChapters, 9_999L)?.title)
        assertEquals("End", ChapterList.nextChapter(sampleChapters, 10_000L)?.title) // exact start -> following
        assertEquals("End", ChapterList.nextChapter(sampleChapters, 19_999L)?.title)
        assertNull(ChapterList.nextChapter(sampleChapters, 20_000L))
        assertNull(ChapterList.nextChapter(sampleChapters, 999_999L))
        assertNull(ChapterList.nextChapter(emptyList(), 0L))
    }

    // ---------- parseMpvChapterListText ----------

    @Test
    fun `parseMpvChapterListText parses sample lines and skips junk lines`() {
        val text = """
            [chapter0] time=0.000000 title=Intro
            [chapter1] time=12.500000 title=Main Feature
            random junk line without fields
            [chapter2] time=90 title=
            [chapter3] title=NoTimeField
            garbage time=abc title=BadNumber
        """.trimIndent()

        val parsed = ChapterList.parseMpvChapterListText(text)

        assertEquals(3, parsed.size)
        assertEquals(PlayerChapter("Intro", 0L, 0L), parsed[0])
        assertEquals(PlayerChapter("Main Feature", 12_500L, 0L), parsed[1])
        assertEquals(PlayerChapter("", 90_000L, 0L), parsed[2]) // endMs=0 sentinel, blank title kept
    }

    @Test
    fun `parseMpvChapterListText tolerates field order case spaces and equals in title`() {
        val text = """
            [chapter0] TITLE=Part = One time = 1.500000
            [chapter1] Time=2 title=Second
        """.trimIndent()

        val parsed = ChapterList.parseMpvChapterListText(text)

        // Title is captured to end-of-line, so a following time= stays in it;
        // the time field itself is still found anywhere on the line.
        assertEquals(2, parsed.size)
        assertEquals(1_500L, parsed[0].startMs)
        assertEquals("Part = One time = 1.500000", parsed[0].title)
        assertEquals(PlayerChapter("Second", 2_000L, 0L), parsed[1])
    }

    @Test
    fun `parseMpvChapterListText returns empty for blank or junk-only text`() {
        assertTrue(ChapterList.parseMpvChapterListText("").isEmpty())
        assertTrue(ChapterList.parseMpvChapterListText("   \n\n  ").isEmpty())
        assertTrue(ChapterList.parseMpvChapterListText("no chapters here\njust junk").isEmpty())
    }

    @Test
    fun `parsed mpv chapters normalize into a filled chapter list`() {
        val text = """
            [chapter0] time=0.000000 title=Intro
            [chapter1] time=12.500000 title=Main Feature
            [chapter2] time=90 title=
        """.trimIndent()

        val normalized = ChapterList.normalize(
            ChapterList.parseMpvChapterListText(text),
            durationMs = 120_000L,
        )

        assertEquals(listOf(0L, 12_500L, 90_000L), normalized.map { it.startMs })
        assertEquals(listOf(12_500L, 90_000L, 120_000L), normalized.map { it.endMs })
        assertEquals(listOf("Intro", "Main Feature", "Chapter 3"), normalized.map { it.title })
    }

    // ---------- StillWatchingPolicy ----------

    @Test
    fun `still watching default threshold is three hours`() {
        assertEquals(10_800_000L, StillWatchingPolicy.DEFAULT_THRESHOLD_MS)
    }

    @Test
    fun `shouldPrompt fires only at or past threshold once per cycle`() {
        val threshold = StillWatchingPolicy.DEFAULT_THRESHOLD_MS
        assertFalse(StillWatchingPolicy.shouldPrompt(0L, alreadyPrompted = false))
        assertFalse(StillWatchingPolicy.shouldPrompt(threshold - 1L, alreadyPrompted = false))
        assertTrue(StillWatchingPolicy.shouldPrompt(threshold, alreadyPrompted = false))
        assertTrue(StillWatchingPolicy.shouldPrompt(threshold * 2L, alreadyPrompted = false))
        assertFalse(StillWatchingPolicy.shouldPrompt(threshold * 2L, alreadyPrompted = true))
    }

    @Test
    fun `shouldPrompt respects custom thresholds and disabled non-positive thresholds`() {
        assertFalse(StillWatchingPolicy.shouldPrompt(999L, alreadyPrompted = false, thresholdMs = 1_000L))
        assertTrue(StillWatchingPolicy.shouldPrompt(1_000L, alreadyPrompted = false, thresholdMs = 1_000L))
        assertFalse(StillWatchingPolicy.shouldPrompt(Long.MAX_VALUE, alreadyPrompted = false, thresholdMs = 0L))
        assertFalse(StillWatchingPolicy.shouldPrompt(Long.MAX_VALUE, alreadyPrompted = false, thresholdMs = -1L))
    }

    @Test
    fun `nextPromptAfter counts down remaining playing time and clamps at zero`() {
        val threshold = StillWatchingPolicy.DEFAULT_THRESHOLD_MS
        assertEquals(threshold, StillWatchingPolicy.nextPromptAfter(0L))
        assertEquals(1L, StillWatchingPolicy.nextPromptAfter(threshold - 1L))
        assertEquals(0L, StillWatchingPolicy.nextPromptAfter(threshold))
        assertEquals(0L, StillWatchingPolicy.nextPromptAfter(threshold * 2L))
        assertEquals(750L, StillWatchingPolicy.nextPromptAfter(250L, thresholdMs = 1_000L))
        assertEquals(0L, StillWatchingPolicy.nextPromptAfter(-500L, thresholdMs = 0L))
    }

    @Test
    fun `accumulatedAfterPrompt resets the accumulator to zero`() {
        assertEquals(0L, StillWatchingPolicy.accumulatedAfterPrompt())
    }

    // ---------- PlayerAudioConfig ----------

    @Test
    fun `audio config defaults have no delay and no night mode`() {
        val config = PlayerAudioConfig.DEFAULT
        assertEquals(0, config.delayMs)
        assertFalse(config.nightMode)
        assertEquals(0, config.clampedDelayMs())
        assertEquals(0.0, config.delaySec, 0.0)
        assertEquals(PlayerAudioConfig(), config)
    }

    @Test
    fun `audio config clamps delay to plus or minus two seconds`() {
        assertEquals(-2000, PlayerAudioConfig(delayMs = -5000).clampedDelayMs())
        assertEquals(2000, PlayerAudioConfig(delayMs = 5000).clampedDelayMs())
        assertEquals(-2000, PlayerAudioConfig(delayMs = -2000).clampedDelayMs())
        assertEquals(2000, PlayerAudioConfig(delayMs = 2000).clampedDelayMs())
        assertEquals(250, PlayerAudioConfig(delayMs = 250).clampedDelayMs())
        assertEquals(-250, PlayerAudioConfig(delayMs = -250).clampedDelayMs())
    }

    // ---------- PlaybackIntentPolicy ----------

    @Test
    fun `shouldApplyPaused only fires when intent differs from the target state`() {
        // Intended playing -> pause target applies; resume target does not.
        assertTrue(PlaybackIntentPolicy.shouldApplyPaused(intendedPlaying = true, paused = true))
        assertFalse(PlaybackIntentPolicy.shouldApplyPaused(intendedPlaying = true, paused = false))
        // Intended paused -> resume target applies; pause target does not.
        assertTrue(PlaybackIntentPolicy.shouldApplyPaused(intendedPlaying = false, paused = false))
        assertFalse(PlaybackIntentPolicy.shouldApplyPaused(intendedPlaying = false, paused = true))
    }

    @Test
    fun `still watching pause guard respects a manual pause inside the poll lag`() {
        // User paused <500ms ago: optimistic intent is already paused even
        // though the engine poll still reports playing. The prompt must not
        // toggle (that would resume behind the dialog).
        assertFalse(PlaybackIntentPolicy.shouldPauseForStillWatching(intendedPlaying = false, promptShowing = false))
        assertTrue(PlaybackIntentPolicy.shouldPauseForStillWatching(intendedPlaying = true, promptShowing = false))
        // Never pause twice while the prompt is showing.
        assertFalse(PlaybackIntentPolicy.shouldPauseForStillWatching(intendedPlaying = true, promptShowing = true))
    }

    @Test
    fun `still watching continue only resumes when intended paused`() {
        // Prompt-paused: Continue resumes.
        assertTrue(PlaybackIntentPolicy.shouldResumeAfterStillWatching(intendedPlaying = false))
        // Already playing (pause lost the race / user resumed): Continue
        // must not toggle back to paused.
        assertFalse(PlaybackIntentPolicy.shouldResumeAfterStillWatching(intendedPlaying = true))
    }

    @Test
    fun `shouldPause and shouldResume mirror the intended state`() {
        assertTrue(PlaybackIntentPolicy.shouldPause(intendedPlaying = true))
        assertFalse(PlaybackIntentPolicy.shouldPause(intendedPlaying = false))
        assertTrue(PlaybackIntentPolicy.shouldResume(intendedPlaying = false))
        assertFalse(PlaybackIntentPolicy.shouldResume(intendedPlaying = true))
    }

    @Test
    fun `reconciledIntent keeps a fresh intent against a stale engine poll`() {
        // User just paused: the next poll still reports the pre-pause
        // playing state. Inside the confirm window the intent wins, so
        // the poll cannot resurrect playback behind the pause.
        assertFalse(
            PlaybackIntentPolicy.reconciledIntent(
                intendedPlaying = false, reportedPlaying = true,
                intentChangedAtMs = 10_000L, nowMs = 10_300L,
            ),
        )
        assertTrue(
            PlaybackIntentPolicy.reconciledIntent(
                intendedPlaying = true, reportedPlaying = false,
                intentChangedAtMs = 10_000L, nowMs = 10_500L,
            ),
        )
        // Boundary: exactly at the window end the intent still wins.
        assertFalse(
            PlaybackIntentPolicy.reconciledIntent(
                intendedPlaying = false, reportedPlaying = true,
                intentChangedAtMs = 10_000L, nowMs = 12_000L,
            ),
        )
    }

    @Test
    fun `reconciledIntent adopts a persistent engine initiated change`() {
        // Past the window a disagreement is engine-initiated (EOF, noisy
        // pause): adopt the report so the intent self-heals.
        assertFalse(
            PlaybackIntentPolicy.reconciledIntent(
                intendedPlaying = true, reportedPlaying = false,
                intentChangedAtMs = 10_000L, nowMs = 12_001L,
            ),
        )
        // Agreement always returns the agreed state, whatever the clock.
        assertTrue(
            PlaybackIntentPolicy.reconciledIntent(
                intendedPlaying = true, reportedPlaying = true,
                intentChangedAtMs = 0L, nowMs = 999_999L,
            ),
        )
        // Backwards clock / non-positive window adopt the report.
        assertFalse(
            PlaybackIntentPolicy.reconciledIntent(
                intendedPlaying = true, reportedPlaying = false,
                intentChangedAtMs = 10_000L, nowMs = 9_000L,
            ),
        )
        assertTrue(
            PlaybackIntentPolicy.reconciledIntent(
                intendedPlaying = false, reportedPlaying = true,
                intentChangedAtMs = 10_000L, nowMs = 10_100L, confirmWindowMs = 0L,
            ),
        )
    }

    // ---------- StallProgressPolicy ----------

    @Test
    fun `stall progress compares consecutive reports not the displayed position`() {
        // First report counts as progress activity at load.
        assertTrue(StallProgressPolicy.isProgress(previousReportedMs = null, reportedMs = 0L))
        // The stuck resume case: engine keeps reporting 0 while the
        // display holds the resume target. Compared report-to-report
        // there is no progress (the old displayed-position comparison
        // refreshed the stall clock forever here).
        assertFalse(StallProgressPolicy.isProgress(previousReportedMs = 0L, reportedMs = 0L))
        assertFalse(StallProgressPolicy.isProgress(previousReportedMs = 90_000L, reportedMs = 90_000L))
        // Movement in either direction (play, seek) is progress.
        assertTrue(StallProgressPolicy.isProgress(previousReportedMs = 0L, reportedMs = 500L))
        assertTrue(StallProgressPolicy.isProgress(previousReportedMs = 90_000L, reportedMs = 10_000L))
        // Negative reports are not real positions.
        assertFalse(StallProgressPolicy.isProgress(previousReportedMs = 0L, reportedMs = -1L))
        assertFalse(StallProgressPolicy.isProgress(previousReportedMs = null, reportedMs = -1L))
    }

    // ---------- ProgressSavePolicy ----------

    @Test
    fun `progress save requires playing past the intro and a moved position`() {
        assertTrue(ProgressSavePolicy.shouldSave(previousSavedPosMs = null, posMs = 6_000L, playing = true))
        assertFalse(ProgressSavePolicy.shouldSave(previousSavedPosMs = null, posMs = 6_000L, playing = false))
        assertFalse(ProgressSavePolicy.shouldSave(previousSavedPosMs = null, posMs = 5_000L, playing = true))
        assertFalse(ProgressSavePolicy.shouldSave(previousSavedPosMs = 100_000L, posMs = 104_999L, playing = true))
        assertTrue(ProgressSavePolicy.shouldSave(previousSavedPosMs = 100_000L, posMs = 105_000L, playing = true))
        // Seeking back by a full interval also persists the new position.
        assertTrue(ProgressSavePolicy.shouldSave(previousSavedPosMs = 100_000L, posMs = 95_000L, playing = true))
        // A corrupt/negative previous save behaves like no previous save.
        assertTrue(ProgressSavePolicy.shouldSave(previousSavedPosMs = -1L, posMs = 6_000L, playing = true))
    }

    // ---------- FailoverDebouncePolicy ----------

    @Test
    fun `failover debounce allows new signatures and expires after the window`() {
        val key = FailoverDebouncePolicy.failureKey("http://x/v.mkv", 61_000L, "boom")
        assertEquals("http://x/v.mkv|30|boom", key)
        // No previous failure / different signature: always allowed.
        assertTrue(FailoverDebouncePolicy.shouldAllow(null, 0L, 1_000L, key))
        assertTrue(FailoverDebouncePolicy.shouldAllow("other", 1_000L, 1_100L, key))
        // Same signature inside the window: swallowed (error flapping).
        assertFalse(FailoverDebouncePolicy.shouldAllow(key, 1_000L, 5_999L, key))
        // At/after the window (incl. the watchdog's slower re-arm): allowed.
        assertTrue(FailoverDebouncePolicy.shouldAllow(key, 1_000L, 6_000L, key))
        assertTrue(FailoverDebouncePolicy.shouldAllow(key, 1_000L, 60_000L, key))
        // Backwards clock allows rather than latching forever.
        assertTrue(FailoverDebouncePolicy.shouldAllow(key, 10_000L, 9_000L, key))
        // A 2s position-bucket change is a different signature.
        val laterKey = FailoverDebouncePolicy.failureKey("http://x/v.mkv", 63_000L, "boom")
        assertTrue(FailoverDebouncePolicy.shouldAllow(key, 1_000L, 1_100L, laterKey))
    }

    // ---------- SubtitlePreferencePolicy ----------

    private fun candidate(id: String, label: String, lang: String? = null) =
        SubtitleTrackCandidate(id = id, label = label, langHint = lang)

    @Test
    fun `subs off wins over a hint and over candidates`() {
        val hint = PreferredSubtitleHint(trackId = "1", label = "English · EN", langHint = "en")
        assertEquals(
            SubtitlePreferenceAction.TurnOff,
            SubtitlePreferencePolicy.resolve(true, hint, listOf(candidate("1", "English · EN", "en"))),
        )
        assertEquals(
            SubtitlePreferenceAction.TurnOff,
            SubtitlePreferencePolicy.resolve(true, null, emptyList()),
        )
    }

    @Test
    fun `no hint keeps the engine default`() {
        assertEquals(
            SubtitlePreferenceAction.Keep,
            SubtitlePreferencePolicy.resolve(false, null, listOf(candidate("1", "English · EN", "en"))),
        )
        assertEquals(
            SubtitlePreferenceAction.Keep,
            SubtitlePreferencePolicy.resolve(false, PreferredSubtitleHint(), listOf(candidate("1", "English · EN", "en"))),
        )
    }

    @Test
    fun `exact label and language pick the matching flavour among same-language tracks`() {
        // SDH and full tracks share the language; only the label separates them.
        val hint = PreferredSubtitleHint(trackId = "9", label = "English · EN", langHint = "en")
        val candidates = listOf(
            candidate("3", "English · SDH", "en"),
            candidate("4", "English · EN", "en"),
            candidate("5", "Spanish · ES", "es"),
        )
        assertEquals(
            "4",
            (SubtitlePreferencePolicy.resolve(false, hint, candidates) as SubtitlePreferenceAction.Select).trackId,
        )
    }

    @Test
    fun `language name hint matches language code candidates across engines`() {
        // VLC exposes only the track name ("English"); Exo/mpV candidates
        // carry the code "en" in langHint and "English · EN" as the label.
        val hint = PreferredSubtitleHint(label = "English", langHint = "English")
        val candidates = listOf(
            candidate("0:0", "Spanish · ES", "es"),
            candidate("0:1", "English · EN", "en"),
        )
        assertEquals(
            "0:1",
            (SubtitlePreferencePolicy.resolve(false, hint, candidates) as SubtitlePreferenceAction.Select).trackId,
        )
        // And the reverse direction: code hint against name-only candidates
        // (VLC sets langHint = track name, so the name arrives as the language).
        val codeHint = PreferredSubtitleHint(label = "English · EN", langHint = "en")
        val nameCandidates = listOf(
            candidate("7", "Spanish", "Spanish"),
            candidate("8", "English", "English"),
        )
        assertEquals(
            "8",
            (SubtitlePreferencePolicy.resolve(false, codeHint, nameCandidates) as SubtitlePreferenceAction.Select).trackId,
        )
    }

    @Test
    fun `multiword and regional language strings canonicalize by token`() {
        // Real engine labels carry qualifiers ("English SDH") and regional
        // codes ("en-US"); whole-string alias lookup missed both, so the
        // +80 language score never fired and the hint was dropped.
        val hint = PreferredSubtitleHint(label = "English SDH", langHint = "en-US")
        val candidates = listOf(
            candidate("3", "Spanish · ES", "es"),
            candidate("4", "English · EN", "en"),
        )
        assertEquals(
            "4",
            (SubtitlePreferencePolicy.resolve(false, hint, candidates) as SubtitlePreferenceAction.Select).trackId,
        )
        // Dutch name<->code in both directions (alias table extension).
        val nlHint = PreferredSubtitleHint(label = "Dutch · NL", langHint = "nl")
        val nlCandidates = listOf(candidate("8", "Nederlands", "Dutch"))
        assertEquals(
            "8",
            (SubtitlePreferencePolicy.resolve(false, nlHint, nlCandidates) as SubtitlePreferenceAction.Select).trackId,
        )
    }

    @Test
    fun `exact track id breaks ties between equally matching candidates`() {
        val hint = PreferredSubtitleHint(trackId = "7", label = "English", langHint = "en")
        val candidates = listOf(
            candidate("3", "English", "en"),
            candidate("7", "English", "en"),
        )
        assertEquals(
            "7",
            (SubtitlePreferencePolicy.resolve(false, hint, candidates) as SubtitlePreferenceAction.Select).trackId,
        )
    }

    @Test
    fun `track id alone never matches across engine id namespaces`() {
        // Same numeric id on the new engine is a different (Spanish) track:
        // with no label/language evidence the policy must keep the default.
        val hint = PreferredSubtitleHint(trackId = "3")
        val candidates = listOf(candidate("3", "Spanish · ES", "es"))
        assertEquals(
            SubtitlePreferenceAction.Keep,
            SubtitlePreferencePolicy.resolve(false, hint, candidates),
        )
    }

    @Test
    fun `unmatched hint language keeps the engine default`() {
        val hint = PreferredSubtitleHint(label = "Portuguese · PT", langHint = "pt")
        val candidates = listOf(
            candidate("1", "English · EN", "en"),
            candidate("2", "Spanish · ES", "es"),
        )
        assertEquals(
            SubtitlePreferenceAction.Keep,
            SubtitlePreferencePolicy.resolve(false, hint, candidates),
        )
        // Empty candidate list (tracks not reported yet / no subs) also keeps.
        assertEquals(
            SubtitlePreferenceAction.Keep,
            SubtitlePreferencePolicy.resolve(false, hint, emptyList()),
        )
        assertNull(SubtitlePreferencePolicy.findMatch(null, candidates))
    }

    // ---------- SeekbarTimePolicy ----------

    private val utc: TimeZone = TimeZone.getTimeZone("UTC")

    @Test
    fun `seekbar mode cycles elapsed remaining ends-at elapsed`() {
        assertEquals(SeekbarTimeMode.REMAINING, SeekbarTimePolicy.next(SeekbarTimeMode.ELAPSED))
        assertEquals(SeekbarTimeMode.ENDS_AT, SeekbarTimePolicy.next(SeekbarTimeMode.REMAINING))
        assertEquals(SeekbarTimeMode.ELAPSED, SeekbarTimePolicy.next(SeekbarTimeMode.ENDS_AT))
    }

    @Test
    fun `seekbar labels render elapsed and remaining against duration`() {
        // 62s elapsed of 184s: remaining is 122s = 2:02.
        assertEquals(
            "1:02 / 3:04",
            SeekbarTimePolicy.label(SeekbarTimeMode.ELAPSED, 62_000L, 184_000L, 1f, 0L, utc),
        )
        assertEquals(
            "-2:02 / 3:04",
            SeekbarTimePolicy.label(SeekbarTimeMode.REMAINING, 62_000L, 184_000L, 1f, 0L, utc),
        )
    }

    @Test
    fun `remaining clamps at zero past the end and with negative position`() {
        assertEquals(0L, SeekbarTimePolicy.remainingMs(200_000L, 184_000L))
        assertEquals(184_000L, SeekbarTimePolicy.remainingMs(-5_000L, 184_000L))
        assertEquals(
            "-0:00 / 3:04",
            SeekbarTimePolicy.label(SeekbarTimeMode.REMAINING, 999_000L, 184_000L, 1f, 0L, utc),
        )
    }

    @Test
    fun `unknown duration falls back to elapsed label for remaining and ends-at`() {
        val elapsed = SeekbarTimePolicy.label(SeekbarTimeMode.ELAPSED, 62_000L, 0L, 1f, 0L, utc)
        assertEquals("1:02 / 0:00", elapsed)
        assertEquals(
            elapsed,
            SeekbarTimePolicy.label(SeekbarTimeMode.REMAINING, 62_000L, 0L, 1f, 0L, utc),
        )
        assertEquals(
            elapsed,
            SeekbarTimePolicy.label(SeekbarTimeMode.ENDS_AT, 62_000L, -1L, 1f, 0L, utc),
        )
        assertNull(SeekbarTimePolicy.finishEpochMs(0L, 0L, 0L, 1f))
        assertEquals(0L, SeekbarTimePolicy.remainingMs(62_000L, 0L))
    }

    @Test
    fun `canScrub requires a known positive duration`() {
        assertTrue(SeekbarTimePolicy.canScrub(1L))
        assertTrue(SeekbarTimePolicy.canScrub(3_600_000L))
        assertFalse(SeekbarTimePolicy.canScrub(0L))
        assertFalse(SeekbarTimePolicy.canScrub(-1L))
        assertFalse(SeekbarTimePolicy.canScrub(Long.MIN_VALUE))
    }

    @Test
    fun `ends-at is speed-aware and formats as Ends HH colon mm`() {
        // One hour remaining at epoch 0 UTC: 1x -> 01:00, 2x -> 00:30, 0.5x -> 02:00.
        assertEquals(
            "Ends 01:00",
            SeekbarTimePolicy.label(SeekbarTimeMode.ENDS_AT, 0L, 3_600_000L, 1f, 0L, utc),
        )
        assertEquals(
            "Ends 00:30",
            SeekbarTimePolicy.label(SeekbarTimeMode.ENDS_AT, 0L, 3_600_000L, 2f, 0L, utc),
        )
        assertEquals(
            "Ends 02:00",
            SeekbarTimePolicy.label(SeekbarTimeMode.ENDS_AT, 0L, 3_600_000L, 0.5f, 0L, utc),
        )
        assertEquals(
            1_800_000L,
            SeekbarTimePolicy.finishEpochMs(0L, 0L, 3_600_000L, 2f),
        )
        // Half the media already played: only the other half counts.
        assertEquals(
            1_800_000L,
            SeekbarTimePolicy.finishEpochMs(0L, 1_800_000L, 3_600_000L, 1f),
        )
    }

    @Test
    fun `ends-at wraps past midnight via the clock formatter`() {
        // 23:00 UTC + 2h remaining at 1x -> 01:00 next day.
        val elevenPmUtc = 23L * 3_600_000L
        assertEquals(
            "Ends 01:00",
            SeekbarTimePolicy.label(SeekbarTimeMode.ENDS_AT, 0L, 7_200_000L, 1f, elevenPmUtc, utc),
        )
        assertEquals("23:41", SeekbarTimePolicy.formatClockTime((23L * 3600L + 41L * 60L) * 1000L, utc))
        assertEquals("00:00", SeekbarTimePolicy.formatClockTime(0L, utc))
    }

    @Test
    fun `effective speed sanitizes non-finite and non-positive speeds`() {
        assertEquals(1f, SeekbarTimePolicy.effectiveSpeed(0f), 0f)
        assertEquals(1f, SeekbarTimePolicy.effectiveSpeed(-2f), 0f)
        assertEquals(1f, SeekbarTimePolicy.effectiveSpeed(Float.NaN), 0f)
        assertEquals(1f, SeekbarTimePolicy.effectiveSpeed(Float.POSITIVE_INFINITY), 0f)
        assertEquals(1.25f, SeekbarTimePolicy.effectiveSpeed(1.25f), 0f)
        // Invalid speed in ends-at behaves as 1x.
        assertEquals(
            3_600_000L,
            SeekbarTimePolicy.finishEpochMs(0L, 0L, 3_600_000L, Float.NaN),
        )
    }

    @Test
    fun `formatMediaTime truncates sub-second negatives and formats hours`() {
        assertEquals("0:00", SeekbarTimePolicy.formatMediaTime(0L))
        assertEquals("0:00", SeekbarTimePolicy.formatMediaTime(999L))
        assertEquals("0:00", SeekbarTimePolicy.formatMediaTime(-5_000L))
        assertEquals("1:01:01", SeekbarTimePolicy.formatMediaTime(3_661_000L))
        assertEquals("10:00", SeekbarTimePolicy.formatMediaTime(600_000L))
    }

    @Test
    fun `hold speed overrides base speed at two x and releases to sanitized base`() {
        assertEquals(2f, HoldSpeedPolicy.SPEED, 0f)
        assertEquals(2f, HoldSpeedPolicy.effectiveSpeed(holdActive = true, baseSpeed = 1.25f), 0f)
        assertEquals(2f, HoldSpeedPolicy.effectiveSpeed(holdActive = true, baseSpeed = 0f), 0f)
        assertEquals(1.25f, HoldSpeedPolicy.effectiveSpeed(holdActive = false, baseSpeed = 1.25f), 0f)
        assertEquals(1f, HoldSpeedPolicy.effectiveSpeed(holdActive = false, baseSpeed = Float.NaN), 0f)
    }

    // ---------- StreamInfoPolicy ----------

    @Test
    fun `hostOf strips scheme userinfo port path and query`() {
        assertEquals("CDN.Example.com", StreamInfoPolicy.hostOf("https://user:pass@CDN.Example.com:8443/a/b.mkv?x=1"))
        assertEquals("cdn.example.com", StreamInfoPolicy.hostOf("https://cdn.example.com/movie.mkv"))
        assertEquals("[::1]", StreamInfoPolicy.hostOf("http://[::1]:54321/stream/abc.mkv"))
        assertEquals("", StreamInfoPolicy.hostOf(""))
        assertEquals("", StreamInfoPolicy.hostOf("https://"))
        assertEquals("movie.mkv", StreamInfoPolicy.hostOf("movie.mkv"))
    }

    @Test
    fun `isLoopbackUrl only matches exact loopback hosts`() {
        assertTrue(StreamInfoPolicy.isLoopbackUrl("http://127.0.0.1:54321/stream"))
        assertTrue(StreamInfoPolicy.isLoopbackUrl("http://LOCALHOST:8090/play"))
        assertTrue(StreamInfoPolicy.isLoopbackUrl("http://[::1]:54321/stream"))
        assertFalse(StreamInfoPolicy.isLoopbackUrl("http://127.0.0.1.evil.example/movie.mkv"))
        assertFalse(StreamInfoPolicy.isLoopbackUrl("https://cdn.example.com/movie.mkv"))
        assertFalse(StreamInfoPolicy.isLoopbackUrl("movie.mkv"))
    }

    @Test
    fun `formatVideoSummary joins known fields and omits unknowns`() {
        assertEquals(
            "1920x1080 · 23.976 fps · 8.0 Mbps",
            StreamInfoPolicy.formatVideoSummary(
                SelectedVideoFormat(width = 1920, height = 1080, frameRate = 23.976f, bitrateBps = 8_000_000),
            ),
        )
        assertEquals(
            "1280x720 · 24 fps · 850 kbps",
            StreamInfoPolicy.formatVideoSummary(
                SelectedVideoFormat(width = 1280, height = 720, frameRate = 24f, bitrateBps = 850_000),
            ),
        )
        assertEquals(
            "29.97 fps",
            StreamInfoPolicy.formatVideoSummary(SelectedVideoFormat(frameRate = 29.97f)),
        )
        assertNull(StreamInfoPolicy.formatVideoSummary(null))
        assertNull(StreamInfoPolicy.formatVideoSummary(SelectedVideoFormat()))
        assertNull(
            StreamInfoPolicy.formatVideoSummary(
                SelectedVideoFormat(width = 1920, height = 0, frameRate = Float.NaN),
            ),
        )
    }

    @Test
    fun `audio delaySec is derived from the clamped delay`() {
        assertEquals(-2.0, PlayerAudioConfig(delayMs = -5000).delaySec, 0.0)
        assertEquals(2.0, PlayerAudioConfig(delayMs = 5000).delaySec, 0.0)
        assertEquals(0.25, PlayerAudioConfig(delayMs = 250).delaySec, 0.0)
        assertEquals(-0.25, PlayerAudioConfig(delayMs = -250, nightMode = true).delaySec, 0.0)
        assertTrue(PlayerAudioConfig(delayMs = 100, nightMode = true).nightMode)
    }

    // ---------- SleepTimerPolicy ----------

    @Test
    fun `sleep timer presets are off fifteen thirty sixty ninety`() {
        assertEquals(listOf(0, 15, 30, 60, 90), SleepTimerPolicy.PRESET_MINUTES)
        assertEquals(0, SleepTimerPolicy.OFF_MINUTES)
        assertTrue(SleepTimerPolicy.isPreset(0))
        assertTrue(SleepTimerPolicy.isPreset(90))
        assertFalse(SleepTimerPolicy.isPreset(45))
    }

    @Test
    fun `sleep timer durations and custom clamping`() {
        assertEquals(0L, SleepTimerPolicy.durationMsForMinutes(0))
        assertEquals(0L, SleepTimerPolicy.durationMsForMinutes(-5))
        assertEquals(900_000L, SleepTimerPolicy.durationMsForMinutes(15))
        assertEquals(5_400_000L, SleepTimerPolicy.durationMsForMinutes(90))
        assertEquals(45, SleepTimerPolicy.clampCustomMinutes(45))
        assertEquals(1, SleepTimerPolicy.clampCustomMinutes(0))
        assertEquals(1, SleepTimerPolicy.clampCustomMinutes(-30))
        assertEquals(480, SleepTimerPolicy.clampCustomMinutes(10_000))
        assertEquals(0, SleepTimerPolicy.normalizeMinutes(0))
        assertEquals(0, SleepTimerPolicy.normalizeMinutes(-1))
        assertEquals(480, SleepTimerPolicy.normalizeMinutes(10_000))
        // A custom duration beyond the max clamps instead of overflowing.
        assertEquals(480L * 60_000L, SleepTimerPolicy.durationMsForMinutes(10_000))
    }

    @Test
    fun `sleep timer counts only while playing and not buffering`() {
        assertTrue(SleepTimerPolicy.shouldCount(isPlaying = true, isBuffering = false, playIntent = true))
        assertFalse(SleepTimerPolicy.shouldCount(isPlaying = true, isBuffering = true, playIntent = true))
        assertFalse(SleepTimerPolicy.shouldCount(isPlaying = false, isBuffering = false, playIntent = false))
        // Poll lag: engine still reports playing but intent is paused.
        assertFalse(SleepTimerPolicy.shouldCount(isPlaying = true, isBuffering = false, playIntent = false))
        assertEquals(0L, SleepTimerPolicy.accumulatedAfterPick())
        assertEquals(1_000L, SleepTimerPolicy.advanceAccumulated(0L, 1_000L, counts = true))
        assertEquals(5_000L, SleepTimerPolicy.advanceAccumulated(5_000L, 1_000L, counts = false))
        assertEquals(0L, SleepTimerPolicy.advanceAccumulated(-100L, 1_000L, counts = false))
    }

    @Test
    fun `sleep timer remaining and expiry respect off and boundaries`() {
        val fifteenMin = SleepTimerPolicy.durationMsForMinutes(15)
        assertEquals(fifteenMin, SleepTimerPolicy.remainingMs(fifteenMin, 0L))
        assertEquals(1L, SleepTimerPolicy.remainingMs(fifteenMin, fifteenMin - 1L))
        assertEquals(0L, SleepTimerPolicy.remainingMs(fifteenMin, fifteenMin))
        assertEquals(0L, SleepTimerPolicy.remainingMs(fifteenMin, fifteenMin * 2L))
        assertFalse(SleepTimerPolicy.shouldExpire(fifteenMin, fifteenMin - 1L))
        assertTrue(SleepTimerPolicy.shouldExpire(fifteenMin, fifteenMin))
        // Off never expires, however long playback ran.
        assertEquals(0L, SleepTimerPolicy.remainingMs(0L, Long.MAX_VALUE / 2))
        assertFalse(SleepTimerPolicy.shouldExpire(0L, Long.MAX_VALUE / 2))
    }

    @Test
    fun `sleep timer remaining label rounds up to whole minutes`() {
        assertEquals("0m", SleepTimerPolicy.formatRemainingLabel(0L))
        assertEquals("0m", SleepTimerPolicy.formatRemainingLabel(-5_000L))
        assertEquals("1m", SleepTimerPolicy.formatRemainingLabel(1L))
        assertEquals("1m", SleepTimerPolicy.formatRemainingLabel(60_000L))
        assertEquals("2m", SleepTimerPolicy.formatRemainingLabel(61_000L))
        assertEquals("15m", SleepTimerPolicy.formatRemainingLabel(900_000L))
        assertEquals("59m", SleepTimerPolicy.formatRemainingLabel(59L * 60_000L))
        assertEquals("1h 00m", SleepTimerPolicy.formatRemainingLabel(60L * 60_000L))
        assertEquals("1h 30m", SleepTimerPolicy.formatRemainingLabel(90L * 60_000L))
        assertEquals("2h 05m", SleepTimerPolicy.formatRemainingLabel(125L * 60_000L))
    }

    // ---------- EscalatingSkipPolicy / Tracker ----------

    @Test
    fun `escalating skip ladder is ten thirty sixty one eighty`() {
        assertEquals(listOf(10_000L, 30_000L, 60_000L, 180_000L), EscalatingSkipPolicy.STEPS_MS)
        assertEquals(10_000L, EscalatingSkipPolicy.BASE_STEP_MS)
        assertEquals(600L, EscalatingSkipPolicy.WINDOW_MS)
        assertEquals(30_000L, EscalatingSkipPolicy.nextStepMs(10_000L))
        assertEquals(60_000L, EscalatingSkipPolicy.nextStepMs(30_000L))
        assertEquals(180_000L, EscalatingSkipPolicy.nextStepMs(60_000L))
        assertEquals(180_000L, EscalatingSkipPolicy.nextStepMs(180_000L)) // capped
        assertEquals(10_000L, EscalatingSkipPolicy.nextStepMs(0L))
        assertEquals(10_000L, EscalatingSkipPolicy.nextStepMs(5_000L)) // off-ladder restarts
    }

    @Test
    fun `escalating skip tracker escalates rapid same-direction taps and caps`() {
        val tracker = EscalatingSkipTracker()
        assertEquals(10_000L, tracker.record(direction = 1, nowMs = 1_000L))
        assertEquals(30_000L, tracker.record(direction = 1, nowMs = 1_400L))
        assertEquals(60_000L, tracker.record(direction = 1, nowMs = 1_800L))
        assertEquals(180_000L, tracker.record(direction = 1, nowMs = 2_200L))
        assertEquals(180_000L, tracker.record(direction = 1, nowMs = 2_600L)) // stays capped
        assertEquals(1, tracker.lastDirection)
        assertEquals(180_000L, tracker.lastStepMs)
        assertEquals(2_600L, tracker.lastTapMs ?: -1L)
    }

    @Test
    fun `escalating skip resets after the window and on direction change`() {
        val tracker = EscalatingSkipTracker()
        assertEquals(10_000L, tracker.record(direction = -1, nowMs = 0L))
        assertEquals(30_000L, tracker.record(direction = -1, nowMs = 600L)) // exactly at window edge escalates
        assertEquals(10_000L, tracker.record(direction = -1, nowMs = 1_201L)) // 601ms gap resets
        assertEquals(30_000L, tracker.record(direction = -1, nowMs = 1_500L))
        assertEquals(10_000L, tracker.record(direction = 1, nowMs = 1_700L)) // direction change resets
        assertEquals(30_000L, tracker.record(direction = 1, nowMs = 1_900L))
        // Backwards clock also resets instead of escalating.
        assertEquals(10_000L, tracker.record(direction = 1, nowMs = 1_000L))
    }

    @Test
    fun `escalating skip stateless step matches tracker rules and zero direction resets`() {
        assertEquals(10_000L, EscalatingSkipPolicy.stepMs(0, 0L, null, 100L, 1))
        assertEquals(10_000L, EscalatingSkipPolicy.stepMs(1, 10_000L, 100L, 200L, 0))
        assertEquals(30_000L, EscalatingSkipPolicy.stepMs(1, 10_000L, 100L, 200L, 1))
        assertEquals(10_000L, EscalatingSkipPolicy.stepMs(-1, 30_000L, 100L, 200L, 1))
        assertEquals(10_000L, EscalatingSkipPolicy.stepMs(1, 30_000L, 100L, 701L, 1))
        // Extreme backwards clock: the subtraction would overflow into
        // the escalation window; the guard must restart at the base step.
        assertEquals(10_000L, EscalatingSkipPolicy.stepMs(1, 10_000L, Long.MAX_VALUE, 0L, 1))
        assertEquals(-30_000L, EscalatingSkipPolicy.signedStepMs(30_000L, -1))
        assertEquals(30_000L, EscalatingSkipPolicy.signedStepMs(30_000L, 7))
        assertEquals(0L, EscalatingSkipPolicy.signedStepMs(30_000L, 0))

        val tracker = EscalatingSkipTracker()
        assertEquals(10_000L, tracker.record(direction = 1, nowMs = 0L))
        assertEquals(10_000L, tracker.record(direction = 0, nowMs = 100L))
        assertNull(tracker.lastTapMs)
        assertEquals(10_000L, tracker.record(direction = 1, nowMs = 200L)) // streak was reset
        tracker.reset()
        assertEquals(0, tracker.lastDirection)
        assertEquals(10_000L, tracker.record(direction = -1, nowMs = 300L))
    }

    @Test
    fun `escalating skip label shows the actual signed step`() {
        assertEquals("-10s", EscalatingSkipPolicy.formatLabel(-10_000L))
        assertEquals("+10s", EscalatingSkipPolicy.formatLabel(10_000L))
        assertEquals("+30s", EscalatingSkipPolicy.formatLabel(30_000L))
        assertEquals("-60s", EscalatingSkipPolicy.formatLabel(-60_000L))
        assertEquals("+180s", EscalatingSkipPolicy.formatLabel(180_000L))
        assertEquals("0s", EscalatingSkipPolicy.formatLabel(0L))
    }

    @Test
    fun `clamped seek target saturates and clamps instead of wrapping`() {
        assertEquals(40_000L, EscalatingSkipPolicy.clampedSeekTarget(30_000L, 10_000L, 60_000L))
        assertEquals(0L, EscalatingSkipPolicy.clampedSeekTarget(5_000L, -10_000L, 60_000L))
        assertEquals(60_000L, EscalatingSkipPolicy.clampedSeekTarget(55_000L, 10_000L, 60_000L))
        // Unknown duration: only the lower clamp applies.
        assertEquals(40_000L, EscalatingSkipPolicy.clampedSeekTarget(30_000L, 10_000L, 0L))
        assertEquals(0L, EscalatingSkipPolicy.clampedSeekTarget(5_000L, -10_000L, 0L))
        // Overflow saturates to the corresponding end instead of wrapping.
        assertEquals(
            60_000L,
            EscalatingSkipPolicy.clampedSeekTarget(Long.MAX_VALUE - 1_000L, 10_000L, 60_000L),
        )
        assertEquals(
            Long.MAX_VALUE,
            EscalatingSkipPolicy.clampedSeekTarget(Long.MAX_VALUE - 1_000L, 10_000L, 0L),
        )
        assertEquals(
            0L,
            EscalatingSkipPolicy.clampedSeekTarget(Long.MIN_VALUE + 1_000L, -10_000L, 60_000L),
        )
    }

    @Test
    fun `chapter seek target clamps a past-the-end chapter to the known duration`() {
        // Malformed containers can list a chapter starting past the reported
        // duration (normalize keeps it); the seek must land at the end, not
        // seek beyond EOF and end playback.
        val chapters = ChapterList.normalize(
            listOf(
                PlayerChapter(title = "Intro", startMs = 0L, endMs = 0L),
                PlayerChapter(title = "Bogus tail", startMs = 120_000L, endMs = 0L),
            ),
            durationMs = 60_000L,
        )
        assertEquals(2, chapters.size)
        val bogus = chapters.last()
        assertEquals(
            60_000L,
            EscalatingSkipPolicy.clampedSeekTarget(bogus.startMs, 0L, 60_000L),
        )
        // In-range chapters and unknown durations pass through unchanged.
        assertEquals(
            0L,
            EscalatingSkipPolicy.clampedSeekTarget(chapters.first().startMs, 0L, 60_000L),
        )
        assertEquals(
            120_000L,
            EscalatingSkipPolicy.clampedSeekTarget(bogus.startMs, 0L, 0L),
        )
    }

    @Test
    fun `chapter count is clamped into a sane range`() {
        assertEquals(0, ChapterList.clampedChapterCount(-5))
        assertEquals(0, ChapterList.clampedChapterCount(0))
        assertEquals(12, ChapterList.clampedChapterCount(12))
        assertEquals(ChapterList.MAX_CHAPTERS, ChapterList.clampedChapterCount(Int.MAX_VALUE))
    }

    // ---------- PlayerDefaultsPolicy / Keys ----------

    @Test
    fun `player default keys are stable and distinct from the subtitle language pref`() {
        assertEquals("player_default_audio_lang_v1", PlayerDefaultsKeys.KEY_AUDIO_LANG_HINT)
        assertEquals("player_default_subtitle_lang_v1", PlayerDefaultsKeys.KEY_SUB_LANG_HINT)
        assertEquals("player_default_sub_delay_sec_v1", PlayerDefaultsKeys.KEY_SUB_DELAY_SEC)
        assertEquals("player_default_audio_delay_ms_v1", PlayerDefaultsKeys.KEY_AUDIO_DELAY_MS)
    }

    @Test
    fun `saved player defaults win over per-episode hints when resolving`() {
        assertEquals("es", PlayerDefaultsPolicy.resolveAudioHint("es", "en"))
        assertEquals("en", PlayerDefaultsPolicy.resolveAudioHint(null, "en"))
        assertEquals("en", PlayerDefaultsPolicy.resolveAudioHint("  ", "en"))
        assertEquals("en", PlayerDefaultsPolicy.resolveAudioHint(" en ", null)!!.trim())
        assertNull(PlayerDefaultsPolicy.resolveAudioHint(null, null))
        assertNull(PlayerDefaultsPolicy.resolveAudioHint("", "  "))

        val saved = PreferredSubtitleHint(label = "Spanish", langHint = "es")
        val perEpisode = PreferredSubtitleHint(label = "English", langHint = "en")
        assertEquals(saved, PlayerDefaultsPolicy.resolveSubHint(saved, perEpisode))
        assertEquals(perEpisode, PlayerDefaultsPolicy.resolveSubHint(null, perEpisode))
        assertNull(PlayerDefaultsPolicy.resolveSubHint(null, null))
    }

    @Test
    fun `sub hint from a saved language is matchable and blank yields null`() {
        val hint = PlayerDefaultsPolicy.subHintFromLangHint("es")!!
        assertEquals("es", hint.langHint)
        assertEquals("es", hint.label)
        assertEquals("es", PlayerDefaultsPolicy.subHintFromLangHint("  es  ")!!.langHint)
        assertNull(PlayerDefaultsPolicy.subHintFromLangHint(null))
        assertNull(PlayerDefaultsPolicy.subHintFromLangHint(""))
        assertNull(PlayerDefaultsPolicy.subHintFromLangHint("   "))
    }

    @Test
    fun `player default delays clamp to the player ranges`() {
        assertEquals(60.0, PlayerDefaultsPolicy.clampedSubDelaySec(999.0), 0.0)
        assertEquals(-60.0, PlayerDefaultsPolicy.clampedSubDelaySec(-999.0), 0.0)
        assertEquals(0.25, PlayerDefaultsPolicy.clampedSubDelaySec(0.25), 0.0)
        assertEquals(0.0, PlayerDefaultsPolicy.clampedSubDelaySec(Double.NaN), 0.0)
        assertEquals(0.0, PlayerDefaultsPolicy.clampedSubDelaySec(Double.POSITIVE_INFINITY), 0.0)
        assertEquals(2000, PlayerDefaultsPolicy.clampedAudioDelayMs(9_999))
        assertEquals(-2000, PlayerDefaultsPolicy.clampedAudioDelayMs(-9_999))
        assertEquals(150, PlayerDefaultsPolicy.clampedAudioDelayMs(150))
    }

    @Test
    fun `player defaults hasAny reflects hints and non-zero clamped delays`() {
        assertFalse(PlayerDefaults().hasAny())
        assertFalse(PlayerDefaults(audioLangHint = "  ", subLangHint = "").hasAny())
        assertTrue(PlayerDefaults(audioLangHint = "es").hasAny())
        assertTrue(PlayerDefaults(subLangHint = "en").hasAny())
        assertTrue(PlayerDefaults(subDelaySec = 0.5).hasAny())
        assertTrue(PlayerDefaults(audioDelayMs = -100).hasAny())
        // Out-of-range values clamp to a non-zero delay rather than vanishing.
        assertTrue(PlayerDefaults(subDelaySec = 999.0).hasAny())
    }

    // ---------- AutoSubtitlePolicy ----------

    @Test
    fun `back seek of ten seconds or more auto-enables subs when guards pass`() {
        assertTrue(
            AutoSubtitlePolicy.shouldEnableAfterBackSeek(
                backSeekDeltaMs = -10_000L, hasSubTrack = true, subsOff = false, subAlreadySelected = false,
            ),
        )
        assertTrue(
            AutoSubtitlePolicy.shouldEnableAfterBackSeek(
                backSeekDeltaMs = -180_000L, hasSubTrack = true, subsOff = false, subAlreadySelected = false,
            ),
        )
        // Just under the trigger, forward seeks and zero deltas never fire.
        assertFalse(
            AutoSubtitlePolicy.shouldEnableAfterBackSeek(
                backSeekDeltaMs = -9_999L, hasSubTrack = true, subsOff = false, subAlreadySelected = false,
            ),
        )
        assertFalse(
            AutoSubtitlePolicy.shouldEnableAfterBackSeek(
                backSeekDeltaMs = 10_000L, hasSubTrack = true, subsOff = false, subAlreadySelected = false,
            ),
        )
        assertFalse(
            AutoSubtitlePolicy.shouldEnableAfterBackSeek(
                backSeekDeltaMs = 0L, hasSubTrack = true, subsOff = false, subAlreadySelected = false,
            ),
        )
    }

    @Test
    fun `auto subs never override explicit none already-on or no-track states`() {
        // Explicit "None" this session blocks both triggers.
        assertFalse(
            AutoSubtitlePolicy.shouldEnableAfterBackSeek(
                backSeekDeltaMs = -60_000L, hasSubTrack = true, subsOff = true, subAlreadySelected = false,
            ),
        )
        assertFalse(
            AutoSubtitlePolicy.shouldEnableWhenMuted(
                streamVolume = 0, hasSubTrack = true, subsOff = true, subAlreadySelected = false,
            ),
        )
        // Already showing: nothing to do.
        assertFalse(
            AutoSubtitlePolicy.shouldEnableAfterBackSeek(
                backSeekDeltaMs = -60_000L, hasSubTrack = true, subsOff = false, subAlreadySelected = true,
            ),
        )
        assertFalse(
            AutoSubtitlePolicy.shouldEnableWhenMuted(
                streamVolume = 0, hasSubTrack = true, subsOff = false, subAlreadySelected = true,
            ),
        )
        // No subtitle track exists to show.
        assertFalse(
            AutoSubtitlePolicy.shouldEnableAfterBackSeek(
                backSeekDeltaMs = -60_000L, hasSubTrack = false, subsOff = false, subAlreadySelected = false,
            ),
        )
        assertFalse(
            AutoSubtitlePolicy.shouldEnableWhenMuted(
                streamVolume = 0, hasSubTrack = false, subsOff = false, subAlreadySelected = false,
            ),
        )
    }

    @Test
    fun `muted trigger requires exactly zero stream volume and combined gate respects trigger kind`() {
        assertEquals(10_000L, AutoSubtitlePolicy.BACK_SEEK_TRIGGER_MS)
        assertTrue(
            AutoSubtitlePolicy.shouldEnableWhenMuted(
                streamVolume = 0, hasSubTrack = true, subsOff = false, subAlreadySelected = false,
            ),
        )
        assertFalse(
            AutoSubtitlePolicy.shouldEnableWhenMuted(
                streamVolume = 1, hasSubTrack = true, subsOff = false, subAlreadySelected = false,
            ),
        )
        // Combined: a muted check fires only on the volume gesture/play path...
        assertTrue(
            AutoSubtitlePolicy.shouldAutoEnable(
                backSeekDeltaMs = 0L, streamVolume = 0, mutedTrigger = true,
                hasSubTrack = true, subsOff = false, subAlreadySelected = false,
            ),
        )
        assertFalse(
            AutoSubtitlePolicy.shouldAutoEnable(
                backSeekDeltaMs = 0L, streamVolume = 0, mutedTrigger = false,
                hasSubTrack = true, subsOff = false, subAlreadySelected = false,
            ),
        )
        // ...while a back-seek fires regardless of the muted flag/volume.
        assertTrue(
            AutoSubtitlePolicy.shouldAutoEnable(
                backSeekDeltaMs = -30_000L, streamVolume = 5, mutedTrigger = false,
                hasSubTrack = true, subsOff = false, subAlreadySelected = false,
            ),
        )
        assertFalse(
            AutoSubtitlePolicy.shouldAutoEnable(
                backSeekDeltaMs = -30_000L, streamVolume = 0, mutedTrigger = true,
                hasSubTrack = true, subsOff = true, subAlreadySelected = false,
            ),
        )
    }
}
