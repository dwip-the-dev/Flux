package com.dwip.flux

import com.dwip.flux.data.CinejoySource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CinejoySourceTest {

    @Test
    fun `resolver url builds movie and series shapes`() {
        val movie = CinejoySource.buildResolverUrl(
            server = "Light", title = "Fight Club", year = "1999",
            imdbId = "tt0137523", tmdbId = "550", isSeries = false, season = null, episode = null,
        )
        assertEquals(
            "https://api.wing.st/?title=Fight%20Club&type=movie&year=1999&imdb=tt0137523&tmdb=550&server=Light",
            movie,
        )
        val series = CinejoySource.buildResolverUrl(
            server = "Light", title = "Game of Thrones", year = "2011",
            imdbId = "tt0944947", tmdbId = "1399", isSeries = true, season = 1, episode = 2,
        )
        assertEquals(
            "https://api.wing.st/?title=Game%20of%20Thrones&type=series&year=2011&imdb=tt0944947&tmdb=1399&server=Light&season=1&episode=2",
            series,
        )
    }

    @Test
    fun `id normalizer accepts tmdb shapes only`() {
        assertEquals("550", CinejoySource.normalizeNumericId("550"))
        assertEquals("550", CinejoySource.normalizeNumericId("tmdb:550"))
        assertEquals("550", CinejoySource.normalizeNumericId("tmdb:550:movie"))
        assertEquals("550", CinejoySource.normalizeNumericId(" 550 "))
        assertNull(CinejoySource.normalizeNumericId("tt0133093"))
        assertNull(CinejoySource.normalizeNumericId(""))
        assertNull(CinejoySource.normalizeNumericId(null))
    }

    @Test
    fun `servers json keeps ok servers with 4k first`() {
        val json = """
            {"servers":[
              {"name":"Light","status":"ok","4k":true},
              {"name":"Nebula","status":"ok","4k":false},
              {"name":"Dead","status":"down"},
              {"name":"","status":"ok"}
            ]}
        """.trimIndent()
        assertEquals(listOf("Light", "Nebula"), CinejoySource.parseServers(json))
    }

    @Test
    fun `streams json parses hls playlist and captions, drops junk`() {
        val json = """
            {"status":200,"result":{"data":{"stream":[
              {"type":"hls","id":"primary",
               "playlist":"https://lightspeed.st/hls/abc/1/master.m3u8",
               "captions":[
                 {"type":"vtt","id":"en","url":"https://lightspeed.st/hls/abc/1/subtitles/sub-en.vtt","language":"en"},
                 {"type":"vtt","id":"xx","url":"javascript:alert(1)","language":"xx"}
               ]},
              {"type":"hls","playlist":"http://127.0.0.1/evil.m3u8"},
              "junk"
            ]}}}
        """.trimIndent()
        val parsed = CinejoySource.parseStreams(json, "Light")
        assertEquals(1, parsed.size)
        assertEquals("https://lightspeed.st/hls/abc/1/master.m3u8", parsed[0].directUrl)
        assertTrue(parsed[0].directIsHls)
        assertEquals("https://cinejoy.pk/", parsed[0].directHeaders["Referer"])
        assertEquals(1, parsed[0].subtitles.size)
        assertEquals("en", parsed[0].subtitles[0].lang)
    }

    @Test
    fun `streams json tolerates malformed payloads`() {
        assertTrue(CinejoySource.parseStreams("not json", "Light").isEmpty())
        assertTrue(CinejoySource.parseStreams("{}", "Light").isEmpty())
        assertTrue(CinejoySource.parseStreams("""{"status":500}""", "Light").isEmpty())
        assertTrue(CinejoySource.parseServers("garbage").isEmpty())
    }
}
