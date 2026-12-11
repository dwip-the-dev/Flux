package com.dwip.flux.data

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/**
 * One scheduled airing/release (episode or movie) used by the release
 * calendar and by episode-release notification timing.
 */
data class AiringRef(
    val key: String,
    val title: String,
    val season: Int?,
    val episode: Int?,
    val episodeTitle: String?,
    val airEpochMs: Long,
)

/**
 * Pure logic core for the release calendar. All day boundaries are computed
 * from local dates in the supplied [ZoneId], never from fixed 24-hour
 * millisecond arithmetic, so DST spring-forward (23h) and fall-back (25h)
 * days behave correctly.
 */
object ReleaseCalendar {

    data class SeasonEpisode(val season: Int, val episode: Int)

    private const val DAY_MS: Long = 86_400_000L

    // Air time, then title, then season/episode. Unknown (null) season or
    // episode sorts after known values.
    private val airingComparator: Comparator<AiringRef> =
        compareBy<AiringRef> { it.airEpochMs }
            .thenBy { it.title }
            .thenBy { it.season ?: Int.MAX_VALUE }
            .thenBy { it.episode ?: Int.MAX_VALUE }

    // Regular seasons in ascending order; specials (season 0) after all of
    // them, in ascending episode order within each group.
    private val episodeComparator: Comparator<SeasonEpisode> =
        compareBy<SeasonEpisode> { if (it.season == 0) 1 else 0 }
            .thenBy { it.season }
            .thenBy { it.episode }

    /**
     * Airings in `[nowMs, nowMs + horizonDays * 86400000]`, ascending by air
     * time with title/season/episode tie-breaks.
     */
    fun upcoming(
        refs: List<AiringRef>,
        nowMs: Long,
        horizonDays: Int = 30,
    ): List<AiringRef> {
        val horizonMs = horizonDays.toLong() * DAY_MS
        val upperBoundMs = when {
            horizonMs > 0L && nowMs > Long.MAX_VALUE - horizonMs -> Long.MAX_VALUE
            horizonMs < 0L && nowMs < Long.MIN_VALUE - horizonMs -> Long.MIN_VALUE
            else -> nowMs + horizonMs
        }
        return refs
            .filter { it.airEpochMs >= nowMs && it.airEpochMs <= upperBoundMs }
            .sortedWith(airingComparator)
    }

    /**
     * Groups airings by their local date in [zone]. The returned
     * [LinkedHashMap] is in chronological order (keys ascending, and airings
     * within each day ascending by air time), whatever the input order.
     */
    fun groupByDay(
        refs: List<AiringRef>,
        zone: ZoneId,
    ): Map<LocalDate, List<AiringRef>> {
        val byDay = LinkedHashMap<LocalDate, MutableList<AiringRef>>()
        for (ref in refs.sortedWith(airingComparator)) {
            val day = Instant.ofEpochMilli(ref.airEpochMs).atZone(zone).toLocalDate()
            byDay.getOrPut(day) { mutableListOf() }.add(ref)
        }
        val result = LinkedHashMap<LocalDate, List<AiringRef>>(byDay.size)
        for ((day, dayRefs) in byDay) {
            result[day] = dayRefs.toList()
        }
        return result
    }

    /**
     * Earliest air time strictly after [nowMs] — the instant a release
     * notification should be scheduled for — or null when nothing is in
     * the future.
     */
    fun nextNotificationInstantMs(refs: List<AiringRef>, nowMs: Long): Long? =
        refs.filter { it.airEpochMs > nowMs }.minOfOrNull { it.airEpochMs }

    /** Local midnight at the start of the date containing [epochMs] in [zone]. */
    fun startOfDayMs(epochMs: Long, zone: ZoneId): Long =
        Instant.ofEpochMilli(epochMs).atZone(zone).toLocalDate()
            .atStartOfDay(zone)
            .toInstant()
            .toEpochMilli()

    /**
     * Whole calendar days from the local date of [nowMs] to the local date
     * of [epochMs] in [zone] (negative when [epochMs] is on an earlier
     * local date). Calendar-based, so a 23-hour DST day still counts as 1.
     */
    fun daysUntil(epochMs: Long, nowMs: Long, zone: ZoneId): Long {
        val fromDate = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
        val toDate = Instant.ofEpochMilli(epochMs).atZone(zone).toLocalDate()
        return ChronoUnit.DAYS.between(fromDate, toDate)
    }

    /**
     * First aired episode not in [watched], ordering regular seasons
     * ascending and specials (season 0) after them. Duplicates in [aired]
     * are ignored. Null when [aired] is empty or every aired episode has
     * been watched.
     */
    fun nextUnwatchedEpisode(
        aired: List<SeasonEpisode>,
        watched: Set<SeasonEpisode>,
    ): SeasonEpisode? =
        aired.distinct()
            .sortedWith(episodeComparator)
            .firstOrNull { it !in watched }

    /**
     * Aired regular-season episodes not in [watched], sorted ascending.
     * Specials (season 0) are excluded; duplicates in [aired] are ignored.
     */
    fun missingEpisodes(
        aired: List<SeasonEpisode>,
        watched: Set<SeasonEpisode>,
    ): List<SeasonEpisode> =
        aired.distinct()
            .filter { it.season != 0 && it !in watched }
            .sortedWith(episodeComparator)
}
