package com.dwip.flux

import com.dwip.flux.data.AiringRef
import com.dwip.flux.data.EpisodeItem
import com.dwip.flux.data.EpisodeReleaseNotifier
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EpisodeReleaseNotifierTest {

    private fun ms(isoInstant: String): Long = Instant.parse(isoInstant).toEpochMilli()

    private fun episode(
        season: Int = 1,
        episode: Int = 2,
        title: String = "The Episode",
        released: String? = "2026-03-01",
    ): EpisodeItem = EpisodeItem(
        id = "ep-$season-$episode",
        season = season,
        episode = episode,
        title = title,
        released = released,
    )

    private fun ref(
        key: String,
        airEpochMs: Long,
        title: String = "Show",
        season: Int? = 1,
        episode: Int? = 2,
        episodeTitle: String? = "The Episode",
    ): AiringRef = AiringRef(
        key = key,
        title = title,
        season = season,
        episode = episode,
        episodeTitle = episodeTitle,
        airEpochMs = airEpochMs,
    )

    // ---- refsFromEpisodes ----

    @Test
    fun `refsFromEpisodes parses date-only released at start of local day`() {
        val refs = EpisodeReleaseNotifier.refsFromEpisodes(
            seriesKey = "tt123",
            seriesTitle = "My Show",
            episodes = listOf(episode(released = "2026-03-01")),
        )

        val expectedMs = LocalDate.parse("2026-03-01")
            .atStartOfDay(ZoneId.systemDefault())
            .toInstant()
            .toEpochMilli()
        assertEquals(1, refs.size)
        assertEquals(expectedMs, refs[0].airEpochMs)
        assertEquals("tt123:S1E2", refs[0].key)
        assertEquals("My Show", refs[0].title)
        assertEquals(1, refs[0].season)
        assertEquals(2, refs[0].episode)
        assertEquals("The Episode", refs[0].episodeTitle)
    }

    @Test
    fun `refsFromEpisodes parses ISO datetime released`() {
        val refs = EpisodeReleaseNotifier.refsFromEpisodes(
            seriesKey = "tt123",
            seriesTitle = "My Show",
            episodes = listOf(
                episode(episode = 2, released = "2026-03-01T05:00:00Z"),
                episode(episode = 3, released = "2026-03-01T12:00:00+02:00"),
                episode(episode = 4, released = "2026-03-01T05:00:00.000Z"),
            ),
        )

        assertEquals(3, refs.size)
        assertEquals(ms("2026-03-01T05:00:00Z"), refs[0].airEpochMs)
        // +02:00 offset normalizes to the same instant as 10:00Z.
        assertEquals(ms("2026-03-01T10:00:00Z"), refs[1].airEpochMs)
        assertEquals(ms("2026-03-01T05:00:00Z"), refs[2].airEpochMs)
        assertEquals(listOf("tt123:S1E2", "tt123:S1E3", "tt123:S1E4"), refs.map { it.key })
    }

    @Test
    fun `refsFromEpisodes parses local datetime without offset in system zone`() {
        val refs = EpisodeReleaseNotifier.refsFromEpisodes(
            seriesKey = "tt123",
            seriesTitle = "My Show",
            episodes = listOf(episode(released = "2026-03-01T12:30:00")),
        )

        val expectedMs = LocalDateTime.parse("2026-03-01T12:30:00")
            .atZone(ZoneId.systemDefault())
            .toInstant()
            .toEpochMilli()
        assertEquals(1, refs.size)
        assertEquals(expectedMs, refs[0].airEpochMs)
    }

    @Test
    fun `refsFromEpisodes skips null blank and junk released values`() {
        val refs = EpisodeReleaseNotifier.refsFromEpisodes(
            seriesKey = "tt123",
            seriesTitle = "My Show",
            episodes = listOf(
                episode(episode = 1, released = null),
                episode(episode = 2, released = ""),
                episode(episode = 3, released = "   "),
                episode(episode = 4, released = "not-a-date"),
                episode(episode = 5, released = "2026-13-40"),
                episode(episode = 6, released = "2026-03-01"),
            ),
        )

        assertEquals(listOf("tt123:S1E6"), refs.map { it.key })
    }

    @Test
    fun `refsFromEpisodes blank episode title becomes null and empty input returns empty`() {
        val refs = EpisodeReleaseNotifier.refsFromEpisodes(
            seriesKey = "tt999",
            seriesTitle = "Other Show",
            episodes = listOf(episode(season = 2, episode = 10, title = "")),
        )

        assertEquals(1, refs.size)
        assertEquals("tt999:S2E10", refs[0].key)
        assertNull(refs[0].episodeTitle)
        assertTrue(
            EpisodeReleaseNotifier.refsFromEpisodes("tt999", "Other Show", emptyList()).isEmpty(),
        )
    }

    // ---- dueForNotification ----

    @Test
    fun `dueForNotification keeps window boundaries inclusive and drops outside`() {
        val nowMs = ms("2026-03-02T12:00:00Z")
        val windowMs = 24L * 60L * 60L * 1_000L

        val refs = listOf(
            ref("too-old", nowMs - windowMs - 1L),
            ref("at-lower-bound", nowMs - windowMs),
            ref("inside", nowMs - 1_000L),
            ref("at-now", nowMs),
            ref("future", nowMs + 1L),
        )

        val due = EpisodeReleaseNotifier.dueForNotification(refs, emptySet(), nowMs, windowMs)
        assertEquals(listOf("at-lower-bound", "inside", "at-now"), due.map { it.key })
    }

    @Test
    fun `dueForNotification uses default 24h window`() {
        val nowMs = ms("2026-03-02T12:00:00Z")

        val refs = listOf(
            ref("just-inside", nowMs - (24L * 60L * 60L * 1_000L) + 1L),
            ref("just-outside", nowMs - (24L * 60L * 60L * 1_000L) - 1L),
        )

        val due = EpisodeReleaseNotifier.dueForNotification(refs, emptySet(), nowMs)
        assertEquals(listOf("just-inside"), due.map { it.key })
    }

    @Test
    fun `dueForNotification excludes already notified keys`() {
        val nowMs = ms("2026-03-02T12:00:00Z")
        val refs = listOf(
            ref("already", nowMs - 1_000L),
            ref("fresh", nowMs - 500L),
        )

        val due = EpisodeReleaseNotifier.dueForNotification(refs, setOf("already"), nowMs)
        assertEquals(listOf("fresh"), due.map { it.key })
        assertTrue(
            EpisodeReleaseNotifier.dueForNotification(
                refs,
                setOf("already", "fresh"),
                nowMs,
            ).isEmpty(),
        )
    }

    @Test
    fun `dueForNotification sorts by air time and dedupes by key keeping earliest`() {
        val nowMs = ms("2026-03-02T12:00:00Z")
        val refs = listOf(
            ref("late", nowMs - 100L),
            ref("dup", nowMs - 300L),
            ref("early", nowMs - 1_000L),
            ref("dup", nowMs - 200L),
        )

        val due = EpisodeReleaseNotifier.dueForNotification(refs, emptySet(), nowMs)
        assertEquals(listOf("early", "dup", "late"), due.map { it.key })
        // Earliest occurrence of the duplicated key wins.
        assertEquals(nowMs - 300L, due.first { it.key == "dup" }.airEpochMs)
    }

    @Test
    fun `dueForNotification empty input returns empty`() {
        val nowMs = ms("2026-03-02T12:00:00Z")
        assertTrue(EpisodeReleaseNotifier.dueForNotification(emptyList(), emptySet(), nowMs).isEmpty())
        assertTrue(
            EpisodeReleaseNotifier.dueForNotification(
                listOf(ref("future", nowMs + 1_000L)),
                emptySet(),
                nowMs,
            ).isEmpty(),
        )
    }
}
