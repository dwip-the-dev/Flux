package com.dwip.flux.data

import java.util.Locale
import kotlin.math.roundToLong

/**
 * Pure-logic cores for player extras: Matroska/player chapters, the
 * still-watching prompt policy, audio delay / night-mode config, and subtitle
 * font keys. No Android, mpv, or network dependencies so every rule here is
 * unit-testable on the JVM; the UI/engine layer owns fetching raw chapters,
 * applying audio/subtitle settings to an engine, and driving the prompt.
 */

/**
 * One player chapter. [startMs]/[endMs] are media-clock milliseconds.
 * An [endMs] <= [startMs] (including the 0 sentinel produced by
 * [ChapterList.parseMpvChapterListText]) means "unknown end, fill it in" and
 * is resolved by [ChapterList.normalize].
 */
data class PlayerChapter(
    val title: String,
    val startMs: Long,
    val endMs: Long,
)

/** Normalization and lookup helpers for [PlayerChapter] lists. */
object ChapterList {

    /**
     * Drops chapters with `startMs < 0`, sorts by start, dedupes identical
     * starts (preferring the first non-blank title; if every duplicate title
     * is blank the survivor gets the "Chapter N" fallback), trims titles, and
     * fills ends:
     *
     * - a kept `endMs > startMs` is preserved as-is;
     * - otherwise a non-last chapter ends where the next chapter starts;
     * - otherwise (last chapter) it ends at [durationMs] when that is greater
     *   than the start, at `startMs + 1` when a known duration is not greater
     *   than the start, and — when [durationMs] <= 0 (duration unknown) — at
     *   `maxOf(rawEndMs, startMs + 1)`.
     *
     * Chapters that still have `endMs <= startMs` after filling are dropped
     * (the fill rules above make that impossible in practice, and the last
     * chapter always survives with at least a 1ms span). Blank titles become
     * `"Chapter ${index + 1}"` using the index in the final sorted list.
     */
    fun normalize(raw: List<PlayerChapter>, durationMs: Long): List<PlayerChapter> {
        if (raw.isEmpty()) return emptyList()
        val sorted = raw.filter { it.startMs >= 0L }.sortedBy { it.startMs }
        if (sorted.isEmpty()) return emptyList()

        // Stable sort keeps input order within one startMs, so the first
        // non-blank title encountered for a start wins the dedupe.
        val byStart = LinkedHashMap<Long, PlayerChapter>()
        for (chapter in sorted) {
            val existing = byStart[chapter.startMs]
            if (existing == null || (existing.title.isBlank() && chapter.title.isNotBlank())) {
                byStart[chapter.startMs] = chapter
            }
        }
        val deduped = byStart.values.toList()

        val filled = deduped.mapIndexed { index, chapter ->
            val filledEndMs = when {
                chapter.endMs > chapter.startMs -> chapter.endMs
                index < deduped.lastIndex -> deduped[index + 1].startMs
                durationMs > chapter.startMs -> durationMs
                durationMs > 0L -> chapter.startMs + 1L
                else -> maxOf(chapter.endMs, chapter.startMs + 1L)
            }
            chapter.copy(endMs = filledEndMs)
        }

        return filled
            .filter { it.endMs > it.startMs }
            .mapIndexed { index, chapter ->
                chapter.copy(
                    title = chapter.title.trim().ifBlank { "Chapter ${index + 1}" },
                )
            }
    }

    /**
     * Last chapter with `startMs <= positionMs`, or null when the list is
     * empty or [positionMs] is before the first chapter. Lookup is purely by
     * start, so a position past the last chapter's end still returns it.
     * Expects normalized (sorted) input but tolerates any order.
     */
    fun chapterAt(chapters: List<PlayerChapter>, positionMs: Long): PlayerChapter? =
        chapters.filter { it.startMs <= positionMs }.maxByOrNull { it.startMs }

    /**
     * First chapter with `startMs > positionMs`, or null when no chapter
     * starts after [positionMs]. Expects normalized (sorted) input but
     * tolerates any order.
     */
    fun nextChapter(chapters: List<PlayerChapter>, positionMs: Long): PlayerChapter? =
        chapters.filter { it.startMs > positionMs }.minByOrNull { it.startMs }

    private val TIME_REGEX = Regex("""\btime\s*=\s*(-?\d+(?:\.\d+)?)""", RegexOption.IGNORE_CASE)
    private val TITLE_REGEX = Regex("""\btitle\s*=\s*(.*)$""", RegexOption.IGNORE_CASE)

    /**
     * Parses the text form of mpv's `chapter-list` property when it is
     * encountered, e.g. `"[chapter0] time=12.500000 title=Intro"`. Tolerance:
     * keys are case-insensitive and may have spaces around `=`, the two
     * fields may appear in either order, `time` is seconds (fractional ok,
     * rounded to ms), and `title` captures the rest of the line (so it may
     * itself contain `=`). Lines without a parseable `time=` are skipped;
     * a missing `title=` yields an empty title for [normalize] to replace.
     * Chapters are returned in line order with `endMs = 0` as the
     * "unknown end" sentinel — pass them through [normalize] to sort, dedupe
     * and fill ends. When the format differs entirely this returns an empty
     * list and the caller falls back to per-index properties
     * (`chapter-list/count`, `chapter-list/N/time`, `chapter-list/N/title`)
     * or the JSON form.
     */
    fun parseMpvChapterListText(text: String): List<PlayerChapter> {
        if (text.isBlank()) return emptyList()
        return text.lineSequence().mapNotNull { line ->
            val timeMatch = TIME_REGEX.find(line) ?: return@mapNotNull null
            val seconds = timeMatch.groupValues[1].toDoubleOrNull() ?: return@mapNotNull null
            if (!seconds.isFinite()) return@mapNotNull null
            val title = TITLE_REGEX.find(line)?.groupValues?.getOrNull(1)?.trim().orEmpty()
            PlayerChapter(
                title = title,
                startMs = (seconds * 1000.0).roundToLong(),
                endMs = 0L,
            )
        }.toList()
    }
}

/**
 * Still-watching ("are you still watching?") prompt policy.
 *
 * The caller accumulates *playing* time only (paused/buffering time does not
 * advance the accumulator) and calls [shouldPrompt] to decide whether to show
 * the prompt. On Continue the caller resets its accumulator to
 * [accumulatedAfterPrompt] and clears its prompted flag, so the next prompt
 * fires another full threshold of playing time later.
 */
object StillWatchingPolicy {

    /** Default prompt threshold: 3 hours of accumulated playing time. */
    const val DEFAULT_THRESHOLD_MS: Long = 10_800_000L

    /**
     * True when [accumulatedPlayingMs] has reached a positive
     * [thresholdMs] and no prompt is already showing/has fired for this
     * accumulation cycle ([alreadyPrompted]). A non-positive threshold
     * disables prompting entirely.
     */
    fun shouldPrompt(
        accumulatedPlayingMs: Long,
        alreadyPrompted: Boolean,
        thresholdMs: Long = DEFAULT_THRESHOLD_MS,
    ): Boolean = thresholdMs > 0L && !alreadyPrompted && accumulatedPlayingMs >= thresholdMs

    /**
     * Playing milliseconds remaining before the next prompt fires for the
     * given accumulator, clamped at 0 once the threshold is reached.
     */
    fun nextPromptAfter(
        accumulatedPlayingMs: Long,
        thresholdMs: Long = DEFAULT_THRESHOLD_MS,
    ): Long = (thresholdMs - accumulatedPlayingMs.coerceAtLeast(0L)).coerceAtLeast(0L)

    /** Accumulator value after the user taps Continue on the prompt: start over. */
    fun accumulatedAfterPrompt(): Long = 0L
}

/**
 * Audio delay / night-mode settings for the player. [delayMs] is the raw
 * user setting; engines always consume the clamped [clampedDelayMs] /
 * [delaySec] values so an out-of-range persisted value can never reach mpv
 * (`audio-delay`) or ExoPlayer. Field names are part of the persistence
 * contract — keep them exactly `delayMs` / `nightMode`.
 */
data class PlayerAudioConfig(
    val delayMs: Int = 0,
    val nightMode: Boolean = false,
) {
    fun clampedDelayMs(): Int = delayMs.coerceIn(-2000, 2000)

    val delaySec: Double get() = clampedDelayMs() / 1000.0

    companion object {
        val DEFAULT: PlayerAudioConfig = PlayerAudioConfig()
    }
}

/**
 * Subtitle font keys. The UI layer maps each key to a platform typeface
 * (e.g. Android `Typeface` for ExoPlayer captions, mpv `sub-font` for libmpv,
 * Compose `FontFamily` for previews); only the stable keys/labels live here.
 */
object SubtitleFonts {

    val KEYS: List<String> = listOf("sans", "serif", "monospace", "sans_bold")

    private const val DEFAULT_KEY = "sans"

    fun labelFor(key: String): String = when (normalizeKey(key)) {
        "serif" -> "Serif"
        "monospace" -> "Monospace"
        "sans_bold" -> "Sans Bold"
        else -> "Sans"
    }

    /** Trims and lowercases [key]; null/blank/unknown keys become `"sans"`. */
    fun normalizeKey(key: String?): String {
        val normalized = key?.trim()?.lowercase(Locale.ROOT)
        return if (normalized != null && normalized in KEYS) normalized else DEFAULT_KEY
    }
}
