package com.dwip.flux

import com.dwip.flux.data.ChapterList
import com.dwip.flux.data.PlayerAudioConfig
import com.dwip.flux.data.PlayerChapter
import com.dwip.flux.data.StillWatchingPolicy
import com.dwip.flux.data.SubtitleFonts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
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

    @Test
    fun `audio delaySec is derived from the clamped delay`() {
        assertEquals(-2.0, PlayerAudioConfig(delayMs = -5000).delaySec, 0.0)
        assertEquals(2.0, PlayerAudioConfig(delayMs = 5000).delaySec, 0.0)
        assertEquals(0.25, PlayerAudioConfig(delayMs = 250).delaySec, 0.0)
        assertEquals(-0.25, PlayerAudioConfig(delayMs = -250, nightMode = true).delaySec, 0.0)
        assertTrue(PlayerAudioConfig(delayMs = 100, nightMode = true).nightMode)
    }

    // ---------- SubtitleFonts ----------

    @Test
    fun `subtitle font keys are exactly the supported set`() {
        assertEquals(
            listOf("sans", "serif", "monospace", "sans_bold"),
            SubtitleFonts.KEYS,
        )
    }

    @Test
    fun `subtitle font normalizeKey trims lowercases and falls back to sans`() {
        assertEquals("sans", SubtitleFonts.normalizeKey(null))
        assertEquals("sans", SubtitleFonts.normalizeKey(""))
        assertEquals("sans", SubtitleFonts.normalizeKey("   "))
        assertEquals("sans", SubtitleFonts.normalizeKey("unknown"))
        assertEquals("sans", SubtitleFonts.normalizeKey("sans"))
        assertEquals("serif", SubtitleFonts.normalizeKey("serif"))
        assertEquals("serif", SubtitleFonts.normalizeKey("  SERIF "))
        assertEquals("monospace", SubtitleFonts.normalizeKey("Monospace"))
        assertEquals("sans_bold", SubtitleFonts.normalizeKey("sans_bold"))
    }

    @Test
    fun `subtitle font labels match keys and unknown keys label as Sans`() {
        assertEquals("Sans", SubtitleFonts.labelFor("sans"))
        assertEquals("Serif", SubtitleFonts.labelFor("serif"))
        assertEquals("Monospace", SubtitleFonts.labelFor("monospace"))
        assertEquals("Sans Bold", SubtitleFonts.labelFor("sans_bold"))
        assertEquals("Sans", SubtitleFonts.labelFor("bogus"))
        assertEquals("Serif", SubtitleFonts.labelFor(" SERIF "))
    }
}
