package com.dwip.flux

import com.dwip.flux.data.HistoryEntry
import com.dwip.flux.data.MediaItem
import com.dwip.flux.data.SourceId
import com.dwip.flux.ui.NextUpAdvancePolicy
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Guards next-episode advancement: the async advance must not clobber the
 * live resume entry (rewound/re-watched episode) and must not fabricate a
 * next episode the guide doesn't contain.
 */
class NextUpAdvancePolicyTest {

    private fun entry(
        season: Int,
        episode: Int,
        progress: Float,
        isNextUp: Boolean = false,
    ) = HistoryEntry(
        item = MediaItem(id = "1399", title = "Show", poster = null, source = SourceId.TMDB),
        positionMs = (progress * 3_600_000f).toLong(),
        durationMs = 3_600_000L,
        updatedAt = 100L,
        isNextUp = isNextUp,
        season = season,
        episode = episode,
    )

    @Test
    fun `completed episode with guide hit advances`() {
        assertTrue(
            NextUpAdvancePolicy.shouldAdvance(
                current = entry(season = 1, episode = 5, progress = 0.9f),
                completedSeason = 1, completedEpisode = 5, nextEpisodeFound = true,
            )
        )
    }

    @Test
    fun `rewound entry blocks advancement`() {
        assertFalse(
            NextUpAdvancePolicy.shouldAdvance(
                current = entry(season = 1, episode = 5, progress = 0.5f),
                completedSeason = 1, completedEpisode = 5, nextEpisodeFound = true,
            )
        )
    }

    @Test
    fun `moved-on episode blocks advancement`() {
        assertFalse(
            NextUpAdvancePolicy.shouldAdvance(
                current = entry(season = 1, episode = 7, progress = 0.2f),
                completedSeason = 1, completedEpisode = 5, nextEpisodeFound = true,
            )
        )
    }

    @Test
    fun `missing guide hit never fabricates the next episode`() {
        assertFalse(
            NextUpAdvancePolicy.shouldAdvance(
                current = entry(season = 1, episode = 5, progress = 0.95f),
                completedSeason = 1, completedEpisode = 5, nextEpisodeFound = false,
            )
        )
    }

    @Test
    fun `no current entry allows advancement when guide confirms`() {
        assertTrue(
            NextUpAdvancePolicy.shouldAdvance(
                current = null,
                completedSeason = 1, completedEpisode = 5, nextEpisodeFound = true,
            )
        )
    }
}
