package com.dwip.flux

import com.dwip.flux.data.CinemetaSource
import com.dwip.flux.data.DownloadService
import com.dwip.flux.data.MediaItem
import com.dwip.flux.data.MediaKind
import com.dwip.flux.data.SourceId
import com.dwip.flux.data.StremioAddonClient
import com.dwip.flux.data.StremioAddonConfig
import com.dwip.flux.data.TmdbSource
import com.dwip.flux.data.TorrentStats
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Round-4 bounty regressions for the glass-owned data parsers: string-typed
 * numbers (Android org.json does not coerce them), explicit JSON nulls
 * rendering as the string "null", garbage releaseInfo years, object-typed
 * genre lists, and download filename derivation from CDN URLs.
 */
class Round4HardeningTest {

    private fun tmdbFallback(id: String = "tmdb:27205", kind: MediaKind = MediaKind.MOVIE) = MediaItem(
        id = id,
        title = "Fallback",
        poster = null,
        source = SourceId.TMDB,
        year = null,
        kind = kind,
        backdrop = null,
        overview = "Fallback overview.",
    )

    // ------------------------------------------------------------ TMDB strings

    @Test
    fun `tmdb discover parses string id and string vote_average`() {
        val json = """{"results":[
            {"id":"27205","title":"Inception","release_date":"2010-07-15","vote_average":"8.8"},
            {"id":42,"title":"Junk Rating","vote_average":"not-a-number"}
        ]}"""
        val items = TmdbSource.parseDiscoverJson(json, MediaKind.MOVIE)
        assertEquals(2, items.size)
        assertEquals("tmdb:27205", items[0].id)
        assertEquals("8.8", items[0].rating)
        assertEquals("tmdb:42", items[1].id)
        assertNull(items[1].rating)
    }

    @Test
    fun `tmdb details parses string id runtime and episode_run_time`() {
        val movie = TmdbSource.parseDetailsJson(
            """{"id":"27205","title":"Inception","runtime":"148","vote_average":"8.8"}""",
            tmdbFallback(),
        )
        assertEquals("27205", movie.moviedbId)
        assertEquals("2h 28m", movie.runtime)
        assertEquals("8.8", movie.item.rating)

        val tv = TmdbSource.parseDetailsJson(
            """{"id":"1396","name":"Breaking Bad","episode_run_time":["49","42"]}""",
            tmdbFallback(id = "tmdb:1396", kind = MediaKind.SERIES),
        )
        assertEquals("49m", tv.runtime)
        assertEquals("1396", tv.moviedbId)
    }

    @Test
    fun `tmdb trending helper mirrors home and is blank-key safe`() = runTest {
        TmdbSource.apiKeyProvider = { "" }
        try {
            assertTrue(TmdbSource.trending().isEmpty())
            assertTrue(TmdbSource.trending("week", 2).isEmpty())
        } finally {
            TmdbSource.apiKeyProvider = { "" }
        }
        // Unknown windows fall back to the day segment, like windowSegment.
        assertTrue(TmdbSource.trendingUrl("movie", "bogus", 1, "k").contains("/trending/movie/day"))
        assertTrue(TmdbSource.trendingUrl("tv", "week", 3, "k").contains("/trending/tv/week?page=3"))
    }

    @Test
    fun `tmdb discover honours explicit media_type over endpoint kind`() {
        val json = """{"results":[
            {"id":1396,"media_type":"tv","name":"Breaking Bad","first_air_date":"2008-01-20"}
        ]}"""
        val items = TmdbSource.parseDiscoverJson(json, MediaKind.MOVIE)
        assertEquals(1, items.size)
        assertEquals(MediaKind.SERIES, items[0].kind)
    }

    // --------------------------------------------------------------- Cinemeta

    @Test
    fun `cinemeta catalog skips null ids and names and garbage years`() {
        val json = """{"metas":[
            {"id":null,"name":"Ghost","type":"movie","releaseInfo":"2024"},
            {"id":"tt1","name":null,"type":"movie"},
            {"id":"tt2","name":"Real","type":"movie","releaseInfo":"garbage-value"},
            {"id":"tt3","name":"Dated","type":"movie","releaseInfo":"1999-01-01"}
        ]}"""
        val items = CinemetaSource.parseCatalogJson(json, MediaKind.MOVIE)
        assertEquals(2, items.size)
        assertEquals("tt2", items[0].id)
        assertNull("garbage releaseInfo must not surface as a year", items[0].year)
        assertEquals("1999", items[1].year)
    }

    @Test
    fun `cinemeta object genre elements do not become garbage strings`() {
        val json = """{"metas":[
            {"id":"tt7","name":"G","type":"movie","genres":[{"name":"Action"},"Drama",42,null,"  "]}
        ]}"""
        val items = CinemetaSource.parseCatalogJson(json, MediaKind.MOVIE)
        assertEquals(listOf("Drama"), items[0].genres)
    }

    @Test
    fun `cinemeta meta parses string season and episode numbers`() {
        val json = """{"meta":{"id":"tt9","name":"Show","type":"series","videos":[
            {"id":"tt9:2:3","season":"2","episode":"3","title":"B"},
            {"id":"tt9:1:5","season":1,"number":"5","title":"A"}
        ]}}"""
        val fallback = MediaItem(
            id = "tt9", title = "Show", poster = null, source = SourceId.CINEMETA,
            year = null, kind = MediaKind.SERIES, backdrop = null,
        )
        val detail = CinemetaSource.parseMetaJson(json, fallback)
        assertEquals(2, detail.episodes.size)
        assertEquals(1, detail.episodes[0].season)
        assertEquals(5, detail.episodes[0].episode)
        assertEquals(2, detail.episodes[1].season)
        assertEquals(3, detail.episodes[1].episode)
    }

    // ---------------------------------------------------------- Stremio addon

    private fun addon() = StremioAddonConfig(
        id = "test.addon", name = "Test", baseUrl = "https://addon.example.com", supportsMeta = true,
    )

    @Test
    fun `stremio catalog skips explicit null id and name`() {
        val json = """{"metas":[
            {"id":null,"name":"Ghost","type":"movie"},
            {"id":"tt5","name":null,"type":"movie"},
            {"id":"tt6","name":"Real","type":"movie","releaseInfo":"junk","trailers":[{"source":null}]}
        ]}"""
        val items = StremioAddonClient.parseCatalogJson(json, addon(), "movie")
        assertEquals(1, items.size)
        assertEquals("tt6", items[0].id)
        assertNull(items[0].year)
        assertNull("JSON-null trailer source must not become ytId \"null\"", items[0].trailerYtId)
    }

    // --------------------------------------------------------------- Downloads

    @Test
    fun `download filename takes extension from path only`() {
        assertEquals(
            "My_Movie_1080p.mkv",
            DownloadService.buildSafeFilename("My Movie", "1080p", "https://cdn.example.com/x.mkv?token=a.mp4"),
        )
        assertEquals(
            "My_Movie.mp4",
            DownloadService.buildSafeFilename("My Movie", null, "https://cdn.example.com/X.MP4#frag.webm"),
        )
        assertEquals(
            "T.mp4",
            DownloadService.buildSafeFilename("T", null, "https://cdn.example.com/x.m4v"),
        )
        assertEquals(
            "FluxVideo.webm",
            DownloadService.buildSafeFilename("!!!", null, "https://cdn.example.com/x.webm"),
        )
    }

    @Test
    fun `download filename caps very long titles`() {
        val name = DownloadService.buildSafeFilename("A".repeat(300), "2160p", "https://cdn.example.com/x.mkv")
        assertTrue("length=${name.length}", name.length <= 110)
        assertTrue(name.endsWith(".mkv"))
        assertTrue(name.startsWith("A"))
    }

    // ------------------------------------------------------------ Torrent stats

    @Test
    fun `torrent badge clamps negative speed and peer arithmetic`() {
        val badge = TorrentStats(
            phase = "Streaming", title = "T", seeds = 10, peers = 3, downloadBps = -500,
        ).compactBadge()
        assertTrue(badge, badge.contains("10 S / 0 L"))
        assertTrue(badge, badge.contains("0 KB/s"))
    }
}
