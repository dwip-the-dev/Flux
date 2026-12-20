package com.dwip.flux

import com.dwip.flux.data.HistoryEntry
import com.dwip.flux.data.MediaItem
import com.dwip.flux.data.MediaKind
import com.dwip.flux.data.SourceId
import com.dwip.flux.data.WatchedMediaRecord
import com.dwip.flux.ui.computeTasteDnaStats
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TasteDnaTest {

    @Test
    fun `series counts each watched episode as an object in Taste DNA`() {
        val actionMovie = MediaItem(
            id = "tt1",
            title = "Action Flick",
            poster = null,
            kind = MediaKind.MOVIE,
            genres = listOf("Action"),
            source = SourceId.ADDON,
        )
        val comedySeries = MediaItem(
            id = "tt2",
            title = "Sitcom Show",
            poster = null,
            kind = MediaKind.SERIES,
            genres = listOf("Comedy"),
            source = SourceId.ADDON,
        )

        val stats = computeTasteDnaStats(
            watchedRecords = listOf(
                WatchedMediaRecord(item = actionMovie, plays = 1, watchedEpisodesCount = 1),
                WatchedMediaRecord(item = comedySeries, plays = 10, watchedEpisodesCount = 10),
            ),
            watchedEpisodes = emptyMap(),
            watchlist = emptyList(),
            history = emptyList(),
        )

        assertEquals(2, stats.size)
        // 10 comedy episodes vs 1 action movie => Comedy ~90.9%, Action ~9.1%
        assertEquals("Comedy", stats[0].first)
        assertTrue(stats[0].second > 85f)
        assertEquals("Action", stats[1].first)
        assertTrue(stats[1].second < 15f)
    }

    @Test
    fun `watchedEpisodes map and history episodes weight series genres accurately`() {
        val dramaSeries = MediaItem(
            id = "tt3",
            title = "Prestige Drama",
            poster = null,
            kind = MediaKind.SERIES,
            genres = listOf("Drama"),
            source = SourceId.ADDON,
        )
        val scifiMovie = MediaItem(
            id = "tt4",
            title = "Space Movie",
            poster = null,
            kind = MediaKind.MOVIE,
            genres = listOf("Sci-Fi"),
            source = SourceId.ADDON,
        )

        val stats = computeTasteDnaStats(
            watchedRecords = emptyList(),
            watchedEpisodes = mapOf("tt3" to setOf("S01E01", "S01E02", "S01E03", "S01E04")),
            watchlist = listOf(scifiMovie),
            history = listOf(
                HistoryEntry(
                    item = dramaSeries,
                    positionMs = 100_000L,
                    durationMs = 2_400_000L,
                    updatedAt = 1_700_000_000_000L,
                    season = 1,
                    episode = 5,
                ),
            ),
        )

        // 5 distinct Drama episodes vs 1 Sci-Fi movie => ~83.3% / ~16.7%
        assertEquals("Drama", stats[0].first)
        assertEquals(83.33f, stats[0].second, 0.2f)
        assertEquals("Sci-Fi", stats[1].first)
        assertEquals(16.67f, stats[1].second, 0.2f)
    }
}
