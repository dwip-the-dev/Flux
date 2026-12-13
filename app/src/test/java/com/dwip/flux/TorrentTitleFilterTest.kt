package com.dwip.flux

import com.dwip.flux.ui.TorrentTitleFilter
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Guards meta-search torrent filtering: hits for a specific episode must
 * actually be that episode (SxxExx token), and movie hits must match the
 * requested title (and year when the label carries one) — otherwise the
 * sheet (and autoplay) can land on the wrong episode/movie entirely.
 */
class TorrentTitleFilterTest {

    @Test
    fun `episode hits require the exact episode token`() {
        assertTrue(
            TorrentTitleFilter.matches(
                label = "Game of Thrones S02E05 1080p WEB-DL",
                title = "Game of Thrones", year = "2011", season = 2, episode = 5,
            )
        )
        assertFalse(
            TorrentTitleFilter.matches(
                label = "Game of Thrones S02E06 1080p WEB-DL",
                title = "Game of Thrones", year = "2011", season = 2, episode = 5,
            )
        )
        assertFalse(
            TorrentTitleFilter.matches(
                label = "Game of Thrones Complete 1080p",
                title = "Game of Thrones", year = "2011", season = 2, episode = 5,
            )
        )
    }

    @Test
    fun `episode tokens accept the 2x05 form and season zero`() {
        assertTrue(
            TorrentTitleFilter.matches(
                label = "Doctor Who 0x03 720p",
                title = "Doctor Who", year = "2005", season = 0, episode = 3,
            )
        )
    }

    @Test
    fun `movie hits require title and compatible year`() {
        assertTrue(
            TorrentTitleFilter.matches(
                label = "Dune Part Two 2024 2160p WEB-DL",
                title = "Dune: Part Two", year = "2024", season = null, episode = null,
            )
        )
        assertFalse(
            TorrentTitleFilter.matches(
                label = "Dune 2021 1080p BluRay",
                title = "Dune: Part Two", year = "2024", season = null, episode = null,
            )
        )
        assertFalse(
            TorrentTitleFilter.matches(
                label = "Dune Part Two 2021 1080p",
                title = "Dune: Part Two", year = "2024", season = null, episode = null,
            )
        )
    }

    @Test
    fun `labels without a year still match on title alone`() {
        assertTrue(
            TorrentTitleFilter.matches(
                label = "Unknown Indie Film 1080p",
                title = "Unknown Indie Film", year = "2020", season = null, episode = null,
            )
        )
    }
}
