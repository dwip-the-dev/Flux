package com.dwip.flux.data

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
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
     * Upper bound on chapters read from an engine property count. A
     * malformed container can claim an absurd count; reading that many
     * per-index properties on the MPV event thread would hang FILE_LOADED
     * handling (and every later property event) for minutes. Real chapter
     * lists are far below this.
     */
    const val MAX_CHAPTERS = 512

    /** Clamps a raw engine chapter count into `0..MAX_CHAPTERS`. */
    fun clampedChapterCount(rawCount: Int): Int = rawCount.coerceIn(0, MAX_CHAPTERS)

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
    val ambientLight: Boolean = false,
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

    /**
     * How long a stale engine report may disagree with a just-recorded
     * intent before the intent adopts the report. Engine polls lag the
     * optimistic intent by up to ~500ms per hop (plus MPV's serial command
     * queue), so a disagreement inside this window is the in-flight report
     * of the *old* state and must not revert the intent; a disagreement
     * that persists past the window is an engine-initiated change (EOF,
     * audio-focus/noisy pause, …) and is adopted so the intent self-heals.
     */
    const val INTENT_CONFIRM_WINDOW_MS: Long = 2_000L

    /**
     * Reconciles the optimistic [intendedPlaying] with an engine-reported
     * [reportedPlaying] at [nowMs] (both elapsed-realtime based).
     * [intentChangedAtMs] is when the intent last changed. Agreement keeps
     * the intent; disagreement inside the confirm window keeps the intent
     * (stale poll); disagreement past it adopts the report. A backwards
     * clock or a non-positive window adopts the report immediately.
     */
    fun reconciledIntent(
        intendedPlaying: Boolean,
        reportedPlaying: Boolean,
        intentChangedAtMs: Long,
        nowMs: Long,
        confirmWindowMs: Long = INTENT_CONFIRM_WINDOW_MS,
    ): Boolean {
        if (reportedPlaying == intendedPlaying) return intendedPlaying
        if (confirmWindowMs <= 0L) return reportedPlaying
        val elapsedMs = nowMs - intentChangedAtMs
        return if (elapsedMs in 0L..confirmWindowMs) intendedPlaying else reportedPlaying
    }
}

/**
 * Position-progress detection for the stall watchdog.
 *
 * Progress is a change between consecutive *reported* positions, never a
 * comparison against the displayed position: while a resume target is being
 * sought the display intentionally holds the resume position while the
 * engine reports 0, so `reported != displayed` is permanently true there
 * and would refresh the stall clock on every poll, disabling the watchdog
 * for exactly the stuck-at-load case it exists for. A repeated report of
 * the same position (0 or anything else) is not progress.
 */
object StallProgressPolicy {

    /** True when [reportedMs] is a real report that moved from [previousReportedMs]. */
    fun isProgress(previousReportedMs: Long?, reportedMs: Long): Boolean {
        if (reportedMs < 0L) return false
        val previous = previousReportedMs ?: return true
        return reportedMs != previous
    }
}

/**
 * Throttles progress persistence: engine polls (and MPV property events)
 * arrive several times a second, far faster than a resume point needs to
 * be written. A save is due only while playing, past the 5s intro guard
 * (unchanged from the previous unconditional `pos > 5_000` check), and at
 * least [MIN_SAVE_INTERVAL_MS] from the last saved position. The exit path
 * saves unconditionally, so at most one interval is ever lost.
 */
object ProgressSavePolicy {

    const val MIN_SAVE_INTERVAL_MS: Long = 5_000L

    fun shouldSave(
        previousSavedPosMs: Long?,
        posMs: Long,
        playing: Boolean,
        minIntervalMs: Long = MIN_SAVE_INTERVAL_MS,
    ): Boolean {
        if (!playing || posMs <= 5_000L) return false
        val previous = previousSavedPosMs
        if (previous == null || previous < 0L) return true
        if (minIntervalMs <= 0L) return true
        // Positions are engine clocks (>= 0); saturate instead of overflowing.
        val delta = when {
            posMs >= previous -> posMs - previous
            else -> previous - posMs
        }
        return delta >= minIntervalMs
    }
}

/**
 * Debounces automatic failover so a flapping engine (repeated fatal-error
 * events, or an error listener firing during release) cannot storm the
 * source switcher several times a second. The same failure signature
 * (url + 2s position bucket + message) is allowed once per
 * [WINDOW_MS]; a different signature, a manual retry (which clears the
 * remembered failure), or the stall watchdog's much slower re-arm are
 * never blocked. A backwards clock allows the attempt.
 */
object FailoverDebouncePolicy {

    const val WINDOW_MS: Long = 5_000L

    fun failureKey(url: String, posMs: Long, error: String?): String =
        "$url|${posMs.coerceAtLeast(0L) / 2_000L}|${error.orEmpty()}"

    fun shouldAllow(
        previousKey: String?,
        previousAtMs: Long,
        nowMs: Long,
        key: String,
        windowMs: Long = WINDOW_MS,
    ): Boolean {
        if (previousKey == null || previousKey != key) return true
        if (windowMs <= 0L) return true
        val elapsedMs = nowMs - previousAtMs
        return elapsedMs < 0L || elapsedMs >= windowMs
    }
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

    /**
     * Unifies common ISO codes and English display names ("en" == "English").
     * Tokenizes first (real engine labels carry qualifiers/regions like
     * "English SDH" / "en-US"): the first token that maps through the alias
     * table, or the first 2-letter code token, wins; unknown multiword
     * strings fall back to the whole normalized form (legacy behavior).
     */
    internal fun canonicalLanguage(raw: String?): String {
        val normalized = normalize(raw)
        if (normalized.isEmpty() || normalized == "und" || normalized == "unknown") return ""
        for (token in normalized.split(' ')) {
            LANGUAGE_ALIASES[token]?.let { return it }
            if (token.length == 2) return token
        }
        return normalized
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
        "nl" to "dutch", "nld" to "dutch", "dut" to "dutch", "dutch" to "dutch",
        "tr" to "turkish", "tur" to "turkish", "turkish" to "turkish",
        "sv" to "swedish", "swe" to "swedish", "swedish" to "swedish",
        "da" to "danish", "dan" to "danish", "danish" to "danish",
        "fi" to "finnish", "fin" to "finnish", "finnish" to "finnish",
        "cs" to "czech", "ces" to "czech", "cze" to "czech", "czech" to "czech",
        "hu" to "hungarian", "hun" to "hungarian", "hungarian" to "hungarian",
    )
}

/** Which time the seekbar label shows; tapping the label cycles in this order. */
enum class SeekbarTimeMode { ELAPSED, REMAINING, ENDS_AT }

/**
 * Pure seekbar-time / clock policy (Stremio-style player info density).
 *
 * [label] renders the mode-dependent seekbar text: elapsed keeps the classic
 * `"pos / dur"`, remaining prefixes the (clamped) remaining time, and ends-at
 * estimates wall-clock finish as `now + remaining / speed` formatted
 * `"Ends HH:mm"`. Unknown duration (`durationMs <= 0`) makes remaining and
 * ends-at fall back to the elapsed label, so the cycle never shows a bogus
 * `-0:00` / finish time for live or still-buffering media.
 */
object SeekbarTimePolicy {

    fun next(mode: SeekbarTimeMode): SeekbarTimeMode = when (mode) {
        SeekbarTimeMode.ELAPSED -> SeekbarTimeMode.REMAINING
        SeekbarTimeMode.REMAINING -> SeekbarTimeMode.ENDS_AT
        SeekbarTimeMode.ENDS_AT -> SeekbarTimeMode.ELAPSED
    }

    /** Non-finite/non-positive speeds are treated as 1x (engines ignore them too). */
    fun effectiveSpeed(speed: Float): Float =
        if (speed.isFinite() && speed > 0f) speed else 1f

    /**
     * True when a scrub gesture can map a fraction onto a known duration.
     * With an unknown duration a scrub can never seek, so the seekbar must
     * not enter its scrubbing state (which freezes the displayed position)
     * for a gesture that is guaranteed to be discarded on release.
     */
    fun canScrub(durationMs: Long): Boolean = durationMs > 0L

    /** Remaining media time clamped to 0; 0 when the duration is unknown. */
    fun remainingMs(positionMs: Long, durationMs: Long): Long {
        if (durationMs <= 0L) return 0L
        return (durationMs - positionMs.coerceAtLeast(0L)).coerceAtLeast(0L)
    }

    /** Estimated finish epoch ms at [speed], or null when the duration is unknown. */
    fun finishEpochMs(
        nowEpochMs: Long,
        positionMs: Long,
        durationMs: Long,
        speed: Float,
    ): Long? {
        if (durationMs <= 0L) return null
        val remaining = remainingMs(positionMs, durationMs).toDouble()
        return nowEpochMs + (remaining / effectiveSpeed(speed).toDouble()).roundToLong()
    }

    /** Media-clock format used across the player (`0:00`, `12:34`, `1:02:03`). */
    fun formatMediaTime(ms: Long): String {
        if (ms <= 0L) return "0:00"
        val totalSec = ms / 1000L
        val h = totalSec / 3600L
        val m = (totalSec % 3600L) / 60L
        val s = totalSec % 60L
        return if (h > 0) {
            String.format(Locale.US, "%d:%02d:%02d", h, m, s)
        } else {
            String.format(Locale.US, "%d:%02d", m, s)
        }
    }

    /** 24-hour wall clock (`23:41`) for [epochMs] in [timeZone]. */
    fun formatClockTime(epochMs: Long, timeZone: TimeZone = TimeZone.getDefault()): String {
        val fmt = SimpleDateFormat("HH:mm", Locale.US)
        fmt.timeZone = timeZone
        return fmt.format(Date(epochMs))
    }

    fun label(
        mode: SeekbarTimeMode,
        positionMs: Long,
        durationMs: Long,
        speed: Float,
        nowEpochMs: Long,
        timeZone: TimeZone = TimeZone.getDefault(),
    ): String {
        val elapsed = "${formatMediaTime(positionMs)} / ${formatMediaTime(durationMs)}"
        return when (mode) {
            SeekbarTimeMode.ELAPSED -> elapsed
            SeekbarTimeMode.REMAINING ->
                if (durationMs <= 0L) elapsed
                else "-${formatMediaTime(remainingMs(positionMs, durationMs))} / ${formatMediaTime(durationMs)}"
            SeekbarTimeMode.ENDS_AT ->
                finishEpochMs(nowEpochMs, positionMs, durationMs, speed)
                    ?.let { "Ends ${formatClockTime(it, timeZone)}" }
                    ?: elapsed
        }
    }
}

/** Press-and-hold temporary speed-up policy (release restores the base speed). */
object HoldSpeedPolicy {
    const val SPEED: Float = 2f

    fun effectiveSpeed(holdActive: Boolean, baseSpeed: Float): Float =
        if (holdActive) SPEED else SeekbarTimePolicy.effectiveSpeed(baseSpeed)
}

/** Selected-video-track format surfaced by ExoPlayer's TrackFormat (plain values). */
data class SelectedVideoFormat(
    val width: Int = 0,
    val height: Int = 0,
    val frameRate: Float = 0f,
    val bitrateBps: Int = 0,
)

/** Pure stream-info formatting/host policy for the player info panel. */
object StreamInfoPolicy {

    /**
     * Host (no port/userinfo/path) of [url] by manual authority parsing, so
     * malformed engine URLs never throw. IPv6 literals keep their brackets.
     * A scheme-less string yields its authority-like head (e.g. a losing
     * relative path simply returns that first segment).
     */
    fun hostOf(url: String): String {
        if (url.isBlank()) return ""
        val afterScheme = url.substringAfter("://", url)
        val authority = afterScheme.takeWhile { it != '/' && it != '?' && it != '#' }
        val hostPort = authority.substringAfterLast('@', authority)
        return if (hostPort.startsWith("[")) {
            hostPort.substringBefore("]", "").let { if (it.isEmpty()) hostPort else "$it]" }
        } else {
            hostPort.substringBefore(":")
        }
    }

    fun isLoopbackUrl(url: String): Boolean = when (hostOf(url).lowercase(Locale.US)) {
        "127.0.0.1", "localhost", "[::1]" -> true
        else -> false
    }

    /**
     * `"1920x1080 · 23.976 fps · 8.0 Mbps"` from whichever fields are known;
     * null when nothing is known. Bitrate uses Mbps at >= 1 Mbit/s, else kbps.
     */
    fun formatVideoSummary(format: SelectedVideoFormat?): String? {
        if (format == null) return null
        val parts = mutableListOf<String>()
        if (format.width > 0 && format.height > 0) {
            parts += "${format.width}x${format.height}"
        }
        if (format.frameRate.isFinite() && format.frameRate > 0f) {
            val fps = if (format.frameRate == format.frameRate.toInt().toFloat()) {
                format.frameRate.toInt().toString()
            } else {
                String.format(Locale.US, "%.3f", format.frameRate)
                    .trimEnd('0').trimEnd('.')
            }
            if (fps.isNotEmpty() && fps != "0") parts += "$fps fps"
        }
        if (format.bitrateBps > 0) {
            parts += if (format.bitrateBps >= 1_000_000) {
                String.format(Locale.US, "%.1f Mbps", format.bitrateBps / 1_000_000f)
            } else {
                "${(format.bitrateBps + 500) / 1000} kbps"
            }
        }
        return parts.joinToString(" · ").ifEmpty { null }
    }
}

/**
 * Sleep-timer policy (Kodi-style).
 *
 * The timer counts *playing* time only: paused or buffering time never
 * advances the accumulator ([shouldCount]), so a manual pause/seek does not
 * cancel the timer — it merely suspends the countdown. Picking a new timer
 * (preset or custom) resets the accumulator ([accumulatedAfterPick]).
 * A duration of 0 minutes means Off and never expires.
 */
object SleepTimerPolicy {

    const val OFF_MINUTES = 0
    const val MIN_CUSTOM_MINUTES = 1
    const val MAX_CUSTOM_MINUTES = 480

    /** Preset choices offered by the picker; 0 is Off. */
    val PRESET_MINUTES: List<Int> = listOf(0, 15, 30, 60, 90)

    /** Clamps a custom-minute entry into [MIN_CUSTOM_MINUTES]..[MAX_CUSTOM_MINUTES]. */
    fun clampCustomMinutes(minutes: Int): Int =
        minutes.coerceIn(MIN_CUSTOM_MINUTES, MAX_CUSTOM_MINUTES)

    /** Any picked value normalized for storage: <= 0 is Off, otherwise clamped. */
    fun normalizeMinutes(minutes: Int): Int =
        if (minutes <= 0) OFF_MINUTES else clampCustomMinutes(minutes)

    fun isPreset(minutes: Int): Boolean = minutes in PRESET_MINUTES

    /** Timer length in ms for [minutes]; 0 (Off) for non-positive values. */
    fun durationMsForMinutes(minutes: Int): Long =
        if (minutes <= 0) 0L else normalizeMinutes(minutes) * 60_000L

    /** True only while actually playing: intended playing and not buffering. */
    fun shouldCount(isPlaying: Boolean, isBuffering: Boolean, playIntent: Boolean): Boolean =
        isPlaying && playIntent && !isBuffering

    /** Accumulator after one tick: advances only when [counts] is true. */
    fun advanceAccumulated(accumulatedMs: Long, tickMs: Long, counts: Boolean): Long {
        val base = accumulatedMs.coerceAtLeast(0L)
        return if (counts) (base + tickMs.coerceAtLeast(0L)) else base
    }

    /** Accumulator value right after the user picks a new timer: start over. */
    fun accumulatedAfterPick(): Long = 0L

    /** Playing ms left until expiry; 0 when Off or already expired. */
    fun remainingMs(durationMs: Long, accumulatedMs: Long): Long {
        if (durationMs <= 0L) return 0L
        return (durationMs - accumulatedMs.coerceAtLeast(0L)).coerceAtLeast(0L)
    }

    /** True once a positive duration has been fully counted down. */
    fun shouldExpire(durationMs: Long, accumulatedMs: Long): Boolean =
        durationMs > 0L && accumulatedMs.coerceAtLeast(0L) >= durationMs

    /**
     * Compact remaining-time label for the indicator chip, rounded up to whole
     * minutes so a freshly picked 15m timer reads "15m", never "14m":
     * under an hour `"29m"`, from an hour up `"1h 05m"`.
     */
    fun formatRemainingLabel(remainingMs: Long): String {
        if (remainingMs <= 0L) return "0m"
        val totalMinutes = (remainingMs + 59_999L) / 60_000L
        val hours = totalMinutes / 60L
        val minutes = totalMinutes % 60L
        return if (hours > 0L) {
            String.format(Locale.US, "%dh %02dm", hours, minutes)
        } else {
            "${minutes}m"
        }
    }
}

/**
 * Escalating skip-step policy (Kodi-style): rapid same-direction seeks
 * escalate 10s -> 30s -> 60s -> 180s. A tap more than [WINDOW_MS] after the
 * previous one, a backwards clock, or a direction change restarts at 10s.
 */
object EscalatingSkipPolicy {

    const val BASE_STEP_MS: Long = 10_000L
    const val WINDOW_MS: Long = 600L

    val STEPS_MS: List<Long> = listOf(10_000L, 30_000L, 60_000L, 180_000L)

    fun normalizedDirection(direction: Int): Int = when {
        direction < 0 -> -1
        direction > 0 -> 1
        else -> 0
    }

    /** Next step after [currentStepMs] in the ladder, capped at the last rung. */
    fun nextStepMs(currentStepMs: Long): Long {
        val index = STEPS_MS.indexOf(currentStepMs)
        if (index < 0) return BASE_STEP_MS
        return STEPS_MS[(index + 1).coerceAtMost(STEPS_MS.lastIndex)]
    }

    /**
     * Step for a tap given the previous tap's timestamp/direction/step.
     * Stateless core of [EscalatingSkipTracker.record].
     */
    fun stepMs(
        previousDirection: Int,
        previousStepMs: Long,
        previousTapMs: Long?,
        nowMs: Long,
        direction: Int,
    ): Long {
        val dir = normalizedDirection(direction)
        if (dir == 0 || previousTapMs == null) return BASE_STEP_MS
        // Check the backwards clock before subtracting: for extreme
        // timestamps the subtraction itself can overflow into the window.
        if (nowMs < previousTapMs) return BASE_STEP_MS
        val deltaMs = nowMs - previousTapMs
        if (deltaMs > WINDOW_MS) return BASE_STEP_MS
        if (normalizedDirection(previousDirection) != dir) return BASE_STEP_MS
        return nextStepMs(previousStepMs)
    }

    fun signedStepMs(stepMs: Long, direction: Int): Long =
        normalizedDirection(direction) * stepMs.coerceAtLeast(0L)

    /**
     * Seek target for [positionMs] + [signedStepMs], clamped to
     * `0..durationMs` (or just `>= 0` when the duration is unknown).
     * The addition saturates instead of overflowing: a position reported
     * near [Long.MAX_VALUE] by a misbehaving engine must clamp to the
     * end (or the start), never wrap around to the opposite end.
     */
    fun clampedSeekTarget(positionMs: Long, signedStepMs: Long, durationMs: Long): Long {
        val saturated = try {
            Math.addExact(positionMs, signedStepMs)
        } catch (overflow: ArithmeticException) {
            if (signedStepMs > 0L) Long.MAX_VALUE else Long.MIN_VALUE
        }
        val upper = if (durationMs > 0L) durationMs else Long.MAX_VALUE
        return saturated.coerceIn(0L, upper)
    }

    /** Seek-pulse label showing the actual step used, e.g. `"-10s"`, `"+180s"`. */
    fun formatLabel(signedStepMs: Long): String {
        if (signedStepMs == 0L) return "0s"
        val seconds = kotlin.math.abs(signedStepMs) / 1000L
        return (if (signedStepMs < 0L) "-" else "+") + "${seconds}s"
    }
}

/**
 * Stateful escalating-skip tracker for the player UI: feed every double-tap
 * seek zone / skip-orb tap through [record] and apply the returned step.
 * Main-thread UI state only; not thread-safe by design.
 */
class EscalatingSkipTracker {
    var lastDirection: Int = 0
        private set
    var lastStepMs: Long = 0L
        private set
    var lastTapMs: Long? = null
        private set

    /** Records a tap in [direction] (-1 back, +1 forward) and returns its step ms. */
    fun record(direction: Int, nowMs: Long): Long {
        val step = EscalatingSkipPolicy.stepMs(lastDirection, lastStepMs, lastTapMs, nowMs, direction)
        val dir = EscalatingSkipPolicy.normalizedDirection(direction)
        if (dir == 0) {
            reset()
        } else {
            lastDirection = dir
            lastStepMs = step
            lastTapMs = nowMs
        }
        return step
    }

    fun reset() {
        lastDirection = 0
        lastStepMs = 0L
        lastTapMs = null
    }
}

/**
 * Global "set as default for all" player defaults (Kodi OSD), captured from
 * the current playback session by the track-picker button and persisted by
 * the Prefs/ViewModel layer (see [PlayerDefaultsKeys] for the storage keys).
 *
 * Precedence at load (documented contract):
 * 1. an explicit per-episode manual choice made this session (subtitle
 *    "None" via subsOff, or a picked track) wins — it is seeded from the
 *    default at episode start and overwrites it when the user picks;
 * 2. otherwise these saved defaults win over every automatic hint (the
 *    engine/stream's own default track and the global preferred-subtitle
 *    language setting);
 * 3. otherwise the engine default stands.
 *
 * Audio delay needs no new application path on the next load: it is already
 * persisted globally as `PlayerAudioConfig` and applied by the engines, so
 * the integrator may store [audioDelayMs] into that same pref. A null
 * [PlayerDefaults] (vs. a present instance with zero delays) means "no
 * defaults saved yet".
 */
data class PlayerDefaults(
    val audioLangHint: String? = null,
    val subLangHint: String? = null,
    val subDelaySec: Double = 0.0,
    val audioDelayMs: Int = 0,
) {
    fun hasAny(): Boolean =
        !audioLangHint.isNullOrBlank() || !subLangHint.isNullOrBlank() ||
            PlayerDefaultsPolicy.clampedSubDelaySec(subDelaySec) != 0.0 ||
            PlayerDefaultsPolicy.clampedAudioDelayMs(audioDelayMs) != 0
}

/** SharedPreferences keys the integrator uses to persist [PlayerDefaults]. */
object PlayerDefaultsKeys {
    const val KEY_AUDIO_LANG_HINT = "player_default_audio_lang_v1"
    const val KEY_SUB_LANG_HINT = "player_default_subtitle_lang_v1"
    const val KEY_SUB_DELAY_SEC = "player_default_sub_delay_sec_v1"
    const val KEY_AUDIO_DELAY_MS = "player_default_audio_delay_ms_v1"
}

/** Pure resolution/clamping rules for [PlayerDefaults]. */
object PlayerDefaultsPolicy {

    /** Saved default wins over the per-episode/automatic hint when non-blank. */
    fun resolveAudioHint(playerDefault: String?, perEpisodeHint: String?): String? =
        playerDefault?.trim()?.takeIf { it.isNotEmpty() }
            ?: perEpisodeHint?.trim()?.takeIf { it.isNotEmpty() }

    /** Saved default hint wins over the per-episode hint when present. */
    fun resolveSubHint(
        playerDefault: PreferredSubtitleHint?,
        perEpisodeHint: PreferredSubtitleHint?,
    ): PreferredSubtitleHint? = playerDefault ?: perEpisodeHint

    /** Builds a matchable subtitle hint from a bare saved language hint. */
    fun subHintFromLangHint(langHint: String?): PreferredSubtitleHint? {
        val clean = langHint?.trim().orEmpty()
        if (clean.isEmpty()) return null
        return PreferredSubtitleHint(label = clean, langHint = clean)
    }

    /** Subtitle delay clamped to the range the player UI allows (+/-60s). */
    fun clampedSubDelaySec(delaySec: Double): Double =
        if (delaySec.isFinite()) delaySec.coerceIn(-60.0, 60.0) else 0.0

    /** Audio delay clamped to the range [PlayerAudioConfig] allows. */
    fun clampedAudioDelayMs(delayMs: Int): Int = delayMs.coerceIn(-2000, 2000)
}

/**
 * Auto-subtitle triggers (Apple TV-style), kept conservative: subtitles are
 * only ever *enabled*, never auto-disabled, and never against an explicit
 * per-session "None" choice ([subsOff]) or when a subtitle is already on.
 */
object AutoSubtitlePolicy {

    /** Backward seek magnitude that counts as a skip-back trigger. */
    const val BACK_SEEK_TRIGGER_MS: Long = 10_000L

    /**
     * True after a skip-back of at least [BACK_SEEK_TRIGGER_MS] (negative
     * [backSeekDeltaMs]) when a subtitle track exists, the user has not
     * explicitly turned subtitles off this session, and none is showing.
     */
    fun shouldEnableAfterBackSeek(
        backSeekDeltaMs: Long,
        hasSubTrack: Boolean,
        subsOff: Boolean,
        subAlreadySelected: Boolean,
    ): Boolean = hasSubTrack && !subsOff && !subAlreadySelected &&
        backSeekDeltaMs <= -BACK_SEEK_TRIGGER_MS

    /**
     * True when the media stream volume is exactly 0 at trigger time and the
     * same guards as [shouldEnableAfterBackSeek] pass.
     */
    fun shouldEnableWhenMuted(
        streamVolume: Int,
        hasSubTrack: Boolean,
        subsOff: Boolean,
        subAlreadySelected: Boolean,
    ): Boolean = hasSubTrack && !subsOff && !subAlreadySelected && streamVolume == 0

    /**
     * Combined gate for the two triggers. [mutedTrigger] distinguishes a
     * volume/play-resume check (where [streamVolume] is consulted) from a
     * pure back-seek check (where it is ignored).
     */
    fun shouldAutoEnable(
        backSeekDeltaMs: Long,
        streamVolume: Int,
        mutedTrigger: Boolean,
        hasSubTrack: Boolean,
        subsOff: Boolean,
        subAlreadySelected: Boolean,
    ): Boolean =
        shouldEnableAfterBackSeek(backSeekDeltaMs, hasSubTrack, subsOff, subAlreadySelected) ||
            (mutedTrigger &&
                shouldEnableWhenMuted(streamVolume, hasSubTrack, subsOff, subAlreadySelected))
}
