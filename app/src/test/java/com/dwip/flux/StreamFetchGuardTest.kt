package com.dwip.flux

import com.dwip.flux.ui.StreamFetchGuard
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamFetchGuardTest {

    @Test
    fun `matching seq and id is current`() {
        assertTrue(
            StreamFetchGuard.isCurrent(
                capturedSeq = 3,
                currentSeq = 3,
                capturedItemId = "tt1234567",
                currentItemId = "tt1234567",
            ),
        )
        assertTrue(
            StreamFetchGuard.isCurrent(
                capturedSeq = 0,
                currentSeq = 0,
                capturedItemId = "cinemeta:movie/1",
                currentItemId = "cinemeta:movie/1",
            ),
        )
    }

    @Test
    fun `seq mismatch is not current`() {
        // Newer fetch started (currentSeq advanced past the captured one).
        assertFalse(
            StreamFetchGuard.isCurrent(
                capturedSeq = 3,
                currentSeq = 4,
                capturedItemId = "tt1234567",
                currentItemId = "tt1234567",
            ),
        )
        // Older captured seq against a smaller current seq (e.g. after reset) also differs.
        assertFalse(
            StreamFetchGuard.isCurrent(
                capturedSeq = 4,
                currentSeq = 3,
                capturedItemId = "tt1234567",
                currentItemId = "tt1234567",
            ),
        )
    }

    @Test
    fun `id mismatch is not current`() {
        // Slow fetch for A completing after the user opened B.
        assertFalse(
            StreamFetchGuard.isCurrent(
                capturedSeq = 3,
                currentSeq = 3,
                capturedItemId = "tt1111111",
                currentItemId = "tt2222222",
            ),
        )
    }

    @Test
    fun `null or blank captured id is never current`() {
        assertFalse(
            StreamFetchGuard.isCurrent(
                capturedSeq = 3,
                currentSeq = 3,
                capturedItemId = null,
                currentItemId = "tt1234567",
            ),
        )
        assertFalse(
            StreamFetchGuard.isCurrent(
                capturedSeq = 3,
                currentSeq = 3,
                capturedItemId = "",
                currentItemId = "",
            ),
        )
        assertFalse(
            StreamFetchGuard.isCurrent(
                capturedSeq = 3,
                currentSeq = 3,
                capturedItemId = "   ",
                currentItemId = "   ",
            ),
        )
        // Even when both are null, a blank captured id must not match.
        assertFalse(
            StreamFetchGuard.isCurrent(
                capturedSeq = 3,
                currentSeq = 3,
                capturedItemId = null,
                currentItemId = null,
            ),
        )
    }

    @Test
    fun `null current id is not current`() {
        // Detail was closed / nothing on screen while the fetch was in flight.
        assertFalse(
            StreamFetchGuard.isCurrent(
                capturedSeq = 3,
                currentSeq = 3,
                capturedItemId = "tt1234567",
                currentItemId = null,
            ),
        )
        assertFalse(
            StreamFetchGuard.isCurrent(
                capturedSeq = 3,
                currentSeq = 3,
                capturedItemId = "tt1234567",
                currentItemId = "",
            ),
        )
    }

    // ---- episode identity (same series, different episode) ----

    @Test
    fun `parseEpisodeKey parses padded, spaced and titled labels`() {
        assertEquals(2 to 3, StreamFetchGuard.parseEpisodeKey("S02E03 · The Episode"))
        assertEquals(2 to 3, StreamFetchGuard.parseEpisodeKey("S2 E3"))
        assertEquals(10 to 12, StreamFetchGuard.parseEpisodeKey("s10e12"))
        assertNull(StreamFetchGuard.parseEpisodeKey(null))
        assertNull(StreamFetchGuard.parseEpisodeKey(""))
        assertNull(StreamFetchGuard.parseEpisodeKey("   "))
        assertNull(StreamFetchGuard.parseEpisodeKey("The Episode"))
        assertNull(StreamFetchGuard.parseEpisodeKey("S2"))
    }

    @Test
    fun `episodeMatches blocks a fetch for the previous episode`() {
        // Same series, next episode now current: the old fetch is stale
        // even though item id and seq-based checks alone would pass.
        assertFalse(
            StreamFetchGuard.episodeMatches(
                capturedSeason = 1,
                capturedEpisode = 2,
                currentLabel = "S1 E3",
            ),
        )
        // Same episode number in a different season is still a mismatch.
        assertFalse(
            StreamFetchGuard.episodeMatches(
                capturedSeason = 1,
                capturedEpisode = 2,
                currentLabel = "S02E02 · Finale",
            ),
        )
        assertTrue(
            StreamFetchGuard.episodeMatches(
                capturedSeason = 2,
                capturedEpisode = 3,
                currentLabel = "S02E03 · The Episode",
            ),
        )
        assertTrue(
            StreamFetchGuard.episodeMatches(
                capturedSeason = 2,
                capturedEpisode = 3,
                currentLabel = "S2 E3",
            ),
        )
    }

    @Test
    fun `episodeMatches ignores unspecified captures and blank current labels`() {
        // Movies / unspecified targets: nothing to mismatch against.
        assertTrue(StreamFetchGuard.episodeMatches(null, null, "S1 E9"))
        assertTrue(StreamFetchGuard.episodeMatches(1, null, "S1 E9"))
        assertTrue(StreamFetchGuard.episodeMatches(null, 2, "S1 E9"))
        // No episode switch recorded yet (blank current label).
        assertTrue(StreamFetchGuard.episodeMatches(1, 2, null))
        assertTrue(StreamFetchGuard.episodeMatches(1, 2, ""))
        assertTrue(StreamFetchGuard.episodeMatches(1, 2, "   "))
    }

    @Test
    fun `episodeLabelsMatch compares parsed pairs across formats`() {
        assertTrue(StreamFetchGuard.episodeLabelsMatch("S01E02 · Pilot", "S1 E2"))
        assertTrue(StreamFetchGuard.episodeLabelsMatch(null, null))
        assertFalse(StreamFetchGuard.episodeLabelsMatch("S01E02 · Pilot", "S1 E3"))
        assertFalse(StreamFetchGuard.episodeLabelsMatch("S1E2", "S2E2"))
        assertFalse(StreamFetchGuard.episodeLabelsMatch("S1E2", null))
        assertFalse(StreamFetchGuard.episodeLabelsMatch(null, "S1E2"))
        // Unparseable labels fall back to exact equality.
        assertTrue(StreamFetchGuard.episodeLabelsMatch("Special", "Special"))
        assertFalse(StreamFetchGuard.episodeLabelsMatch("Special", "Other"))
    }
}
