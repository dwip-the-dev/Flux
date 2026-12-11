package com.dwip.flux

import com.dwip.flux.data.AiringRef
import com.dwip.flux.data.ReleaseCalendar
import com.dwip.flux.data.ReleaseCalendar.SeasonEpisode
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReleaseCalendarTest {

    private val newYork: ZoneId = ZoneId.of("America/New_York")

    private fun ms(isoInstant: String): Long = Instant.parse(isoInstant).toEpochMilli()

    private fun ref(
        key: String,
        airEpochMs: Long,
        title: String = "Show",
        season: Int? = 1,
        episode: Int? = 1,
    ): AiringRef = AiringRef(
        key = key,
        title = title,
        season = season,
        episode = episode,
        episodeTitle = null,
        airEpochMs = airEpochMs,
    )

    private fun ep(season: Int, episode: Int) = SeasonEpisode(season, episode)

    // ---- upcoming ----

    @Test
    fun `upcoming filters past and beyond-horizon and sorts by air then title season episode`() {
        val nowMs = ms("2026-03-01T12:00:00Z")

        val past = ref("past", nowMs - 1L)
        val atNow = ref("at-now", nowMs)
        val tieBeta = ref("tie-beta", ms("2026-03-04T12:00:00Z"), title = "Beta", season = 1, episode = 1)
        val tieAlphaS1E10 = ref("tie-alpha-s1e10", ms("2026-03-04T12:00:00Z"), title = "Alpha", season = 1, episode = 10)
        val tieAlphaS1E2 = ref("tie-alpha-s1e2", ms("2026-03-04T12:00:00Z"), title = "Alpha", season = 1, episode = 2)
        val tieAlphaS2E1 = ref("tie-alpha-s2e1", ms("2026-03-04T12:00:00Z"), title = "Alpha", season = 2, episode = 1)
        val tieAlphaMovie = ref("tie-alpha-movie", ms("2026-03-04T12:00:00Z"), title = "Alpha", season = null, episode = null)
        val atHorizonEdge = ref("at-horizon-edge", nowMs + 7L * 86_400_000L)
        val beyondHorizon = ref("beyond-horizon", nowMs + 7L * 86_400_000L + 1L)

        val result = ReleaseCalendar.upcoming(
            refs = listOf(beyondHorizon, tieBeta, past, tieAlphaS2E1, atHorizonEdge, tieAlphaMovie, tieAlphaS1E10, atNow, tieAlphaS1E2),
            nowMs = nowMs,
            horizonDays = 7,
        )

        // Inclusive at both ends: nowMs and nowMs + 7 days are kept, -1ms and
        // +7days+1ms are dropped. Unknown (null) season/episode sorts last
        // among the same-title ties.
        assertEquals(
            listOf("at-now", "tie-alpha-s1e2", "tie-alpha-s1e10", "tie-alpha-s2e1", "tie-alpha-movie", "tie-beta", "at-horizon-edge"),
            result.map { it.key },
        )
    }

    @Test
    fun `upcoming with zero horizon includes only airings exactly at now`() {
        val nowMs = ms("2026-03-01T12:00:00Z")
        val result = ReleaseCalendar.upcoming(
            refs = listOf(ref("before", nowMs - 1L), ref("exact", nowMs), ref("after", nowMs + 1L)),
            nowMs = nowMs,
            horizonDays = 0,
        )
        assertEquals(listOf("exact"), result.map { it.key })
    }

    @Test
    fun `upcoming empty input returns empty list`() {
        assertEquals(
            emptyList<AiringRef>(),
            ReleaseCalendar.upcoming(emptyList(), ms("2026-03-01T12:00:00Z")),
        )
    }

    // ---- groupByDay / DST ----

    @Test
    fun `groupByDay across DST spring-forward assigns distinct local dates in chronological order`() {
        // America/New_York springs forward on 2026-03-08: 02:00 EST jumps to
        // 03:00 EDT, so that local day is 23 hours long.
        val mar7Noon = ref("mar7-noon", ms("2026-03-07T17:00:00Z")) // 12:00 EST Mar 7
        val mar8BeforeGap = ref("mar8-0130-est", ms("2026-03-08T06:30:00Z")) // 01:30 EST Mar 8
        val mar8AfterGap = ref("mar8-0330-edt", ms("2026-03-08T07:30:00Z")) // 03:30 EDT Mar 8
        val mar8LateNight = ref("mar8-2330-edt", ms("2026-03-09T03:30:00Z")) // 23:30 EDT Mar 8
        val mar9Early = ref("mar9-0030-edt", ms("2026-03-09T04:30:00Z")) // 00:30 EDT Mar 9

        // Deliberately unsorted input.
        val grouped = ReleaseCalendar.groupByDay(
            refs = listOf(mar9Early, mar8AfterGap, mar7Noon, mar8LateNight, mar8BeforeGap),
            zone = newYork,
        )

        assertTrue(grouped is LinkedHashMap<*, *>)
        assertEquals(
            listOf(LocalDate.of(2026, 3, 7), LocalDate.of(2026, 3, 8), LocalDate.of(2026, 3, 9)),
            grouped.keys.toList(),
        )
        assertEquals(listOf("mar7-noon"), grouped[LocalDate.of(2026, 3, 7)]?.map { it.key })
        assertEquals(
            listOf("mar8-0130-est", "mar8-0330-edt", "mar8-2330-edt"),
            grouped[LocalDate.of(2026, 3, 8)]?.map { it.key },
        )
        assertEquals(listOf("mar9-0030-edt"), grouped[LocalDate.of(2026, 3, 9)]?.map { it.key })
    }

    @Test
    fun `groupByDay empty input returns empty map`() {
        assertTrue(ReleaseCalendar.groupByDay(emptyList(), newYork).isEmpty())
    }

    // ---- nextNotificationInstantMs ----

    @Test
    fun `nextNotificationInstantMs returns earliest instant strictly after now`() {
        val nowMs = ms("2026-03-01T12:00:00Z")
        val result = ReleaseCalendar.nextNotificationInstantMs(
            refs = listOf(
                ref("past", ms("2026-03-01T11:00:00Z")),
                ref("exact-now-not-eligible", nowMs),
                ref("later", ms("2026-03-03T12:00:00Z")),
                ref("soonest", ms("2026-03-01T13:00:00Z")),
            ),
            nowMs = nowMs,
        )
        assertEquals(ms("2026-03-01T13:00:00Z"), result)
    }

    @Test
    fun `nextNotificationInstantMs returns null when only past or exactly-now airings exist`() {
        val nowMs = ms("2026-03-01T12:00:00Z")
        assertNull(
            ReleaseCalendar.nextNotificationInstantMs(
                refs = listOf(ref("past", nowMs - 1L), ref("exact", nowMs)),
                nowMs = nowMs,
            ),
        )
        assertNull(ReleaseCalendar.nextNotificationInstantMs(emptyList(), nowMs))
    }

    // ---- startOfDayMs / daysUntil ----

    @Test
    fun `startOfDayMs returns local midnight across DST offsets`() {
        // Mar 8 2026 starts at 00:00 EST (UTC-5) = 05:00Z, even for an
        // instant after the 02:00 -> 03:00 jump.
        assertEquals(
            ms("2026-03-08T05:00:00Z"),
            ReleaseCalendar.startOfDayMs(ms("2026-03-08T07:30:00Z"), newYork),
        )
        // Mar 9 2026 starts at 00:00 EDT (UTC-4) = 04:00Z.
        assertEquals(
            ms("2026-03-09T04:00:00Z"),
            ReleaseCalendar.startOfDayMs(ms("2026-03-09T04:30:00Z"), newYork),
        )
    }

    @Test
    fun `daysUntil counts calendar days across the 23-hour DST day`() {
        // Mar 8 local midnight (05:00Z, EST) to Mar 9 local midnight
        // (04:00Z, EDT) is only 23 elapsed hours, but 1 calendar day.
        val mar8StartMs = ms("2026-03-08T05:00:00Z")
        val mar9StartMs = ms("2026-03-09T04:00:00Z")
        assertEquals(23L * 3_600_000L, mar9StartMs - mar8StartMs)

        assertEquals(1L, ReleaseCalendar.daysUntil(mar9StartMs, mar8StartMs, newYork))
        assertEquals(-1L, ReleaseCalendar.daysUntil(mar8StartMs, mar9StartMs, newYork))
        assertEquals(0L, ReleaseCalendar.daysUntil(mar8StartMs, mar8StartMs, newYork))

        // Same local date at very different times is still 0 calendar days.
        assertEquals(
            0L,
            ReleaseCalendar.daysUntil(ms("2026-03-08T07:30:00Z"), ms("2026-03-08T06:30:00Z"), newYork),
        )
    }

    // ---- nextUnwatchedEpisode / missingEpisodes ----

    @Test
    fun `nextUnwatchedEpisode returns first gap in aired episodes`() {
        val aired = listOf(ep(1, 1), ep(1, 2), ep(1, 3), ep(2, 1))
        val watched = setOf(ep(1, 1), ep(1, 3))
        assertEquals(ep(1, 2), ReleaseCalendar.nextUnwatchedEpisode(aired, watched))
    }

    @Test
    fun `nextUnwatchedEpisode puts specials after regular seasons`() {
        val aired = listOf(ep(0, 1), ep(1, 2), ep(0, 2), ep(1, 1))
        // Nothing watched: a regular episode wins over specials.
        assertEquals(ep(1, 1), ReleaseCalendar.nextUnwatchedEpisode(aired, emptySet()))
        // All regular episodes watched: specials come next, in episode order.
        assertEquals(
            ep(0, 1),
            ReleaseCalendar.nextUnwatchedEpisode(aired, setOf(ep(1, 1), ep(1, 2))),
        )
    }

    @Test
    fun `nextUnwatchedEpisode returns null when all aired watched or aired empty and ignores duplicates`() {
        val airedWithDupes = listOf(ep(1, 1), ep(1, 1), ep(1, 2), ep(0, 1), ep(0, 1))
        assertNull(
            ReleaseCalendar.nextUnwatchedEpisode(
                airedWithDupes,
                setOf(ep(1, 1), ep(1, 2), ep(0, 1)),
            ),
        )
        assertNull(ReleaseCalendar.nextUnwatchedEpisode(emptyList(), emptySet()))
        // A duplicated first episode still resolves to the next unwatched one.
        assertEquals(
            ep(1, 2),
            ReleaseCalendar.nextUnwatchedEpisode(airedWithDupes, setOf(ep(1, 1))),
        )
    }

    @Test
    fun `missingEpisodes returns unwatched regular episodes sorted excluding specials`() {
        val aired = listOf(ep(1, 3), ep(0, 1), ep(1, 1), ep(1, 2), ep(1, 2), ep(2, 1), ep(0, 2))
        val watched = setOf(ep(1, 1), ep(0, 1))

        assertEquals(
            listOf(ep(1, 2), ep(1, 3), ep(2, 1)),
            ReleaseCalendar.missingEpisodes(aired, watched),
        )
        // All regular seasons watched -> nothing missing, specials aside.
        assertEquals(
            emptyList<SeasonEpisode>(),
            ReleaseCalendar.missingEpisodes(aired, setOf(ep(1, 1), ep(1, 2), ep(1, 3), ep(2, 1))),
        )
        assertEquals(
            emptyList<SeasonEpisode>(),
            ReleaseCalendar.missingEpisodes(emptyList(), emptySet()),
        )
    }
}
