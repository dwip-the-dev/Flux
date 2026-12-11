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
 * Intent-based play/pause decisions.
 *
 * Engine state reaches the UI through ~500ms polls, so a decision based on
 * the last *reported* playing state can invert: e.g. the user pauses, then
 * within one poll interval the still-watching loop still sees "playing" and
 * its toggle resumes playback behind the dialog (and Continue then pauses
 * again). Callers therefore track intended playback optimistically (updated
 * synchronously on every user/automatic toggle) and ask this policy whether
 * an engine call is needed to reach a target paused state. Applying a target
 * state is idempotent — never toggle when the intent is already on target.
 */
object PlaybackIntentPolicy {

    /** True when an automatic pause is warranted: playback is intended. */
    fun shouldPause(intendedPlaying: Boolean): Boolean = intendedPlaying

    /** True when an automatic resume is warranted: playback is not intended. */
    fun shouldResume(intendedPlaying: Boolean): Boolean = !intendedPlaying

    /**
     * True when the engine must be told to change state to reach [paused]:
     * currently intended-playing matches a pause target, currently
     * intended-paused matches a resume target. False when the intent is
     * already on target (the engine call would be a redundant toggle risk).
     */
    fun shouldApplyPaused(intendedPlaying: Boolean, paused: Boolean): Boolean =
        intendedPlaying == paused

    /**
     * Still-watching prompt pause guard: pause only if playback is still
     * intended (the user has not paused since the last engine poll) and no
     * prompt is already showing.
     */
    fun shouldPauseForStillWatching(intendedPlaying: Boolean, promptShowing: Boolean): Boolean =
        intendedPlaying && !promptShowing

    /**
     * Still-watching Continue guard: resume only if playback is currently
     * intended-paused (by the prompt). If the user/engine already resumed,
     * Continue must not toggle back to paused.
     */
    fun shouldResumeAfterStillWatching(intendedPlaying: Boolean): Boolean = !intendedPlaying
}

/**
 * Cross-engine identity of a user-chosen built-in subtitle track. Track ids
 * are engine-local (ExoPlayer uses `group:track`, libmpv/VLC use stream ids
 * in different namespaces), so [label]/[langHint] are the portable keys and
 * [trackId] is only a tie-breaker between otherwise equal candidates.
 */
data class PreferredSubtitleHint(
    val trackId: String? = null,
    val label: String? = null,
    val langHint: String? = null,
)

/** Minimal subtitle-track descriptor the preference policy matches against. */
data class SubtitleTrackCandidate(
    val id: String,
    val label: String,
    val langHint: String? = null,
)

/** What a fresh engine should do about subtitle selection for a preference. */
sealed class SubtitlePreferenceAction {
    /** No preference, or no candidate matched: leave the engine default alone. */
    object Keep : SubtitlePreferenceAction()

    /** The user turned subtitles off: disable the text track type. */
    object TurnOff : SubtitlePreferenceAction()

    /** Auto-select the candidate track with this (engine-local) id. */
    data class Select(val trackId: String) : SubtitlePreferenceAction()
}

/**
 * Resolves a persisted built-in subtitle choice ([PreferredSubtitleHint] +
 * subs-off flag) against the track list of a freshly loaded engine.
 *
 * Matching is score-based because the same container track is labelled
 * differently per engine (e.g. ExoPlayer "English · EN", libmpv
 * "English · EN", VLC just the track name "English", with language carried
 * as a code in one engine and a display name in another):
 *
 * - normalized label equality: +100
 * - canonical language equality (code/name aliases unified): +80
 * - label token overlap with the hint label/language: +10/token, max +30
 * - exact track id: tie-breaker only, never sufficient on its own (ids are
 *   in different namespaces across engines, so an id-only "match" on a new
 *   engine would be a coin flip)
 *
 * The best candidate must reach [MIN_MATCH_SCORE] or the engine default is
 * kept. Subs-off always wins over a hint.
 */
object SubtitlePreferencePolicy {

    const val MIN_MATCH_SCORE = 40

    fun resolve(
        subsOff: Boolean,
        hint: PreferredSubtitleHint?,
        candidates: List<SubtitleTrackCandidate>,
    ): SubtitlePreferenceAction {
        if (subsOff) return SubtitlePreferenceAction.TurnOff
        val match = findMatch(hint, candidates) ?: return SubtitlePreferenceAction.Keep
        return SubtitlePreferenceAction.Select(match.id)
    }

    fun findMatch(
        hint: PreferredSubtitleHint?,
        candidates: List<SubtitleTrackCandidate>,
    ): SubtitleTrackCandidate? {
        if (hint == null || candidates.isEmpty()) return null
        val scored = candidates.map { it to score(hint, it) }
        val bestScore = scored.maxOfOrNull { it.second } ?: return null
        if (bestScore < MIN_MATCH_SCORE) return null
        val best = scored.filter { it.second == bestScore }.map { it.first }
        // Exact id breaks ties (same-engine reloads); otherwise keep engine order.
        return best.firstOrNull { it.id == hint.trackId } ?: best.first()
    }

    private fun score(hint: PreferredSubtitleHint, candidate: SubtitleTrackCandidate): Int {
        val hintLabel = normalize(hint.label)
        val candidateLabel = normalize(candidate.label)
        val candidateLang = canonicalLanguage(candidate.langHint)
        val languageKeys = listOfNotNull(
            canonicalLanguage(hint.langHint),
            canonicalLanguage(hint.label),
        ).filter { it.isNotEmpty() }.toSet()

        var score = 0
        val labelEqual = hintLabel.isNotEmpty() && candidateLabel == hintLabel
        if (labelEqual) score += 100
        if (candidateLang.isNotEmpty() && candidateLang in languageKeys) score += 80
        if (!labelEqual) {
            val hintTokens = (hintLabel.split(' ') + languageKeys + normalize(hint.langHint).split(' '))
                .filter { it.isNotEmpty() && it != "und" }.toSet()
            val candidateTokens = (candidateLabel.split(' ') + candidateLang.split(' '))
                .filter { it.isNotEmpty() && it != "und" }.toSet()
            score += (hintTokens.intersect(candidateTokens).size * 10).coerceAtMost(30)
        }
        return score
    }

    private fun normalize(raw: String?): String =
        raw.orEmpty().trim().lowercase(Locale.US)
            .replace(Regex("""[^\p{L}\p{N}]+"""), " ")
            .trim().replace(Regex("""\s+"""), " ")

    /** Unifies common ISO codes and English display names ("en" == "English"). */
    private fun canonicalLanguage(raw: String?): String {
        val normalized = normalize(raw)
        if (normalized == "und" || normalized == "unknown") return ""
        return LANGUAGE_ALIASES[normalized] ?: normalized
    }

    private val LANGUAGE_ALIASES = mapOf(
        "en" to "english", "eng" to "english", "english" to "english",
        "es" to "spanish", "spa" to "spanish", "spanish" to "spanish",
        "fr" to "french", "fre" to "french", "fra" to "french", "french" to "french",
        "de" to "german", "ger" to "german", "deu" to "german", "german" to "german",
        "ar" to "arabic", "ara" to "arabic", "arabic" to "arabic",
        "hi" to "hindi", "hin" to "hindi", "hindi" to "hindi",
        "ja" to "japanese", "jpn" to "japanese", "japanese" to "japanese",
        "ko" to "korean", "kor" to "korean", "korean" to "korean",
        "pt" to "portuguese", "por" to "portuguese", "portuguese" to "portuguese",
        "ru" to "russian", "rus" to "russian", "russian" to "russian",
        "it" to "italian", "ita" to "italian", "italian" to "italian",
        "bn" to "bengali", "ben" to "bengali", "bengali" to "bengali",
        "bg" to "bulgarian", "bul" to "bulgarian", "bulgarian" to "bulgarian",
        "zh" to "chinese", "zho" to "chinese", "chi" to "chinese", "chinese" to "chinese",
    )
}
