package com.dwip.flux

import com.dwip.flux.data.ChapterList
import com.dwip.flux.data.HoldSpeedPolicy
import com.dwip.flux.data.PlaybackIntentPolicy
import com.dwip.flux.data.PlayerAudioConfig
import com.dwip.flux.data.PlayerChapter
import com.dwip.flux.data.PreferredSubtitleHint
import com.dwip.flux.data.SeekbarTimeMode
import com.dwip.flux.data.SeekbarTimePolicy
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
}
