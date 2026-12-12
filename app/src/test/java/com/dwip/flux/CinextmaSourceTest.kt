package com.dwip.flux

import com.dwip.flux.data.CinextmaSource
import com.dwip.flux.data.MediaItem
import com.dwip.flux.data.MediaKind
import com.dwip.flux.data.SourceId
import com.dwip.flux.data.Sources
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CinextmaSourceTest {

    private fun provider(name: String) =
        CinextmaSource.providers.first { it.name == name }

    private fun hit(id: String, title: String, year: String?, kind: MediaKind) = MediaItem(
        id = id,
        title = title,
        poster = null,
        source = SourceId.CINEXTMA,
        year = year,
        kind = kind,
    )

    // Live-shaped TMDB /find payload (Fight Club / a same-titled show).
    private val findJson = """
        {
          "movie_results": [
            { "id": 550, "title": "Fight Club", "release_date": "1999-10-15" }
          ],
          "tv_results": [
            { "id": 999001, "name": "Fight Club: The Series", "first_air_date": "2020-01-01" }
          ]
        }
    """.trimIndent()

    @Test
    fun `find fixture prefers the requested kind and parses string ids`() {
        assertEquals(550, CinextmaSource.parseFindJson(findJson, wantSeries = false))
        assertEquals(999001, CinextmaSource.parseFindJson(findJson, wantSeries = true))

        // String-typed id (Android org.json does not coerce) still parses,
        // and a junk first entry is skipped rather than aborting.
        val stringId = """
            { "movie_results": [ { "id": "x" }, { "id": "603" } ] }
        """.trimIndent()
        assertEquals(603, CinextmaSource.parseFindJson(stringId, wantSeries = false))

        // Only the other kind present: fall back to it.
        val tvOnly = """{ "tv_results": [ { "id": 1399 } ] }"""
        assertEquals(1399, CinextmaSource.parseFindJson(tvOnly, wantSeries = false))
    }

    @Test
    fun `find parser never throws on malformed payloads`() {
        for (input in listOf("", "  ", "not json", "{}", """{"movie_results":{}}""", """{"movie_results":[{"id":0}]}""", """{"tv_results":[{"id":-5}]}""")) {
            assertNull("input=$input (movie)", CinextmaSource.parseFindJson(input, wantSeries = false))
            assertNull("input=$input (tv)", CinextmaSource.parseFindJson(input, wantSeries = true))
        }
    }

    @Test
    fun `movie embed links match upstream provider templates in order`() {
        val links = CinextmaSource.buildEmbedLinks(550, season = null, episode = null)

        assertEquals(16, links.size)
        assertEquals(
            listOf(
                "VidLink · Recommended", "VidLink 2 · Recommended", "VidKing · Recommended",
                "<Embed>", "SuperEmbed", "FilmKu", "NontonGo", "AutoEmbed 1", "AutoEmbed 2",
                "2Embed", "VidSrc 1", "VidSrc 2", "VidSrc 3", "VidSrc 4",
                "VidSrc 5 · Recommended", "MoviesAPI",
            ),
            links.map { it.label },
        )
        assertEquals(
            "https://vidlink.pro/movie/550?player=jw&primaryColor=006fee&secondaryColor=a2a2a2&iconColor=eefdec&autoplay=false&startAt=",
            links[0].url,
        )
        assertEquals("https://multiembed.mov/directstream.php?video_id=550&tmdb=1", links[4].url)
        assertEquals("https://www.vidking.net/embed/movie/550?color=006fee&autoplay=false", links[2].url)
        assertEquals("https://moviesapi.club/movie/550", links[15].url)

        // Embed shape: external-only, no direct file metadata invented.
        val first = links[0]
        assertEquals(first.url, first.externalUrl)
        assertNull(first.directUrl)
        assertFalse(first.isTorrent)
        assertTrue(first.isExternalOnly)
        assertEquals("vidlink.pro", first.host)
        assertEquals("Cinextma", first.sourceLabel)
        assertNull(first.quality)
        assertNull(first.size)
        assertTrue(first.subtitles.isEmpty())
        assertEquals(first.url, CinextmaSource.movieEmbedUrl(provider("VidLink"), 550))
    }

    @Test
    fun `tv embed links thread season and episode through every template shape`() {
        val links = CinextmaSource.buildEmbedLinks(1399, season = 1, episode = 2)
        assertEquals(16, links.size)

        assertEquals(
            "https://vidlink.pro/tv/1399/1/2?player=jw&primaryColor=f5a524&secondaryColor=a2a2a2&iconColor=eefdec&autoplay=false&startAt=",
            links[0].url,
        )
        assertEquals(
            "https://multiembed.mov/directstream.php?video_id=1399&tmdb=1&s=1&e=2",
            links[4].url,
        )
        assertEquals("https://filmku.stream/embed/series?tmdb=1399&sea=1&epi=2", links[5].url)
        assertEquals("https://autoembed.co/tv/tmdb/1399-1-2", links[7].url)
        // Upstream 2Embed TV quirk: the id and params are `&`-joined.
        assertEquals("https://www.2embed.cc/embedtv/1399&s=1&e=2", links[9].url)
        assertEquals("https://moviesapi.club/tv/1399-1-2", links[15].url)
        assertEquals("https://vidsrc.cc/v3/embed/tv/1399/1/2?autoPlay=false", links[14].url)
        assertEquals(
            links[0].url,
            CinextmaSource.tvEmbedUrl(provider("VidLink"), 1399, 1, 2),
        )
    }

    @Test
    fun `partial or invalid season-episode pairs fail closed`() {
        assertTrue(CinextmaSource.buildEmbedLinks(550, season = 1, episode = null).isEmpty())
        assertTrue(CinextmaSource.buildEmbedLinks(550, season = null, episode = 2).isEmpty())
        assertTrue(CinextmaSource.buildEmbedLinks(1399, season = -1, episode = 2).isEmpty())
        assertTrue(CinextmaSource.buildEmbedLinks(1399, season = 1, episode = 0).isEmpty())
        assertTrue(CinextmaSource.buildEmbedLinks(0, season = null, episode = null).isEmpty())
        assertTrue(CinextmaSource.buildEmbedLinks(-3, season = 1, episode = 1).isEmpty())

        // Season 0 (specials) is a legitimate TMDB season.
        assertEquals(16, CinextmaSource.buildEmbedLinks(1399, season = 0, episode = 1).size)
    }

    @Test
    fun `tmdb id arg parsing accepts flux shapes and rejects imdb ids`() {
        assertEquals(550, CinextmaSource.parseTmdbIdArg("550"))
        assertEquals(550, CinextmaSource.parseTmdbIdArg("tmdb:550"))
        assertEquals(550, CinextmaSource.parseTmdbIdArg("tmdb:550:tv"))
        assertEquals(550, CinextmaSource.parseTmdbIdArg(" 550 "))
        assertNull(CinextmaSource.parseTmdbIdArg("tt0137523"))
        assertNull(CinextmaSource.parseTmdbIdArg("0"))
        assertNull(CinextmaSource.parseTmdbIdArg("-1"))
        assertNull(CinextmaSource.parseTmdbIdArg(""))
        assertNull(CinextmaSource.parseTmdbIdArg(null))
        assertNull(CinextmaSource.parseTmdbIdArg("abc"))
    }

    @Test
    fun `find url carries v3 key as query but never leaks a jwt token`() {
        assertEquals(
            "https://api.themoviedb.org/3/find/tt0137523?external_source=imdb_id&language=en-US&api_key=abc123",
            CinextmaSource.buildFindUrl("tt0137523", "abc123"),
        )
        assertFalse(CinextmaSource.buildFindUrl("tt0137523", "").contains("api_key"))

        val jwt = "aaa.bbb.ccc"
        val jwtUrl = CinextmaSource.buildFindUrl("tt0137523", jwt)
        assertFalse(jwtUrl.contains(jwt))
        assertFalse(jwtUrl.contains("api_key"))
    }

    @Test
    fun `search pick filters by year and kind and requires title match`() {
        val hits = listOf(
            hit("tmdb:999", "Fight Club", "1999", MediaKind.SERIES),
            hit("tmdb:550", "Fight Club", "1999", MediaKind.MOVIE),
            hit("tmdb:551", "Fight Club 2: Electric Boogaloo", "2024", MediaKind.MOVIE),
            hit("tt0137523", "Fight Club", "1999", MediaKind.MOVIE),
        )
        // Movie wanted: the 1999 movie wins over the series and the 2024 sequel.
        assertEquals(550, CinextmaSource.pickTmdbIdFromSearch(hits, "Fight Club", "1999", wantSeries = false))
        // Series wanted: the series hit.
        assertEquals(999, CinextmaSource.pickTmdbIdFromSearch(hits, "Fight Club", "1999", wantSeries = true))
        // Year ±1 tolerance, but not ±2.
        assertEquals(550, CinextmaSource.pickTmdbIdFromSearch(hits, "Fight Club", "2000", wantSeries = false))
        assertNull(CinextmaSource.pickTmdbIdFromSearch(hits, "Fight Club", "2001", wantSeries = false))
        // Unknown year does not block.
        assertEquals(550, CinextmaSource.pickTmdbIdFromSearch(hits, "Fight Club", null, wantSeries = false))
        // No title match / no hits at all.
        assertNull(CinextmaSource.pickTmdbIdFromSearch(hits, "Some Other Film", "1999", wantSeries = false))
        assertNull(CinextmaSource.pickTmdbIdFromSearch(emptyList(), "Fight Club", "1999", wantSeries = false))
    }

    @Test
    fun `short titles need a whole-phrase match not vacuous word match`() {
        assertTrue(CinextmaSource.titleMatches("Up (2009)", "Up"))
        assertFalse(CinextmaSource.titleMatches("Upgraded", "Up"))
        assertFalse(CinextmaSource.titleMatches("Something Else", "Up"))
        assertTrue(CinextmaSource.titleMatches("The Fight Club Story", "Fight Club"))
        assertFalse(CinextmaSource.titleMatches("Fight Club Story", "Fight Club Zebra"))
        assertFalse(CinextmaSource.titleMatches("Fight Club", ""))
        assertFalse(CinextmaSource.titleMatches("", "Fight Club"))
    }

    @Test
    fun `probe filtering keeps originals when nothing probed usable`() {
        val links = CinextmaSource.buildEmbedLinks(550, season = null, episode = null)

        assertTrue(CinextmaSource.isUsableProbeCode(200))
        assertTrue(CinextmaSource.isUsableProbeCode(302))
        assertFalse(CinextmaSource.isUsableProbeCode(403))
        assertFalse(CinextmaSource.isUsableProbeCode(0))

        assertEquals(links, CinextmaSource.probeFiltered(links, emptySet()))
        assertEquals(links, CinextmaSource.probeFiltered(links, setOf("https://nope.example/x")))

        val kept = CinextmaSource.probeFiltered(links, setOf(links[0].url, links[2].url))
        assertEquals(listOf(links[0], links[2]), kept)
    }

    @Test
    fun `source is registered and id round-trips`() {
        assertEquals(SourceId.CINEXTMA, SourceId.from("cinextma"))
        assertEquals(SourceId.CINEXTMA, CinextmaSource.id)
        assertEquals(CinextmaSource, Sources.by(SourceId.CINEXTMA))
        assertTrue(Sources.all.contains(CinextmaSource))
    }
}
