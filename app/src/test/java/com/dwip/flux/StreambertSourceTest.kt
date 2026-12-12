package com.dwip.flux

import com.dwip.flux.data.MediaItem
import com.dwip.flux.data.MediaKind
import com.dwip.flux.data.SourceId
import com.dwip.flux.data.Sources
import com.dwip.flux.data.StreambertSource
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StreambertSourceTest {

    // Verified live shapes (2026-12-12): Wikidata SPARQL for
    // tt0133093 -> TMDB movie 603 / Kinopoisk 301, and tt0944947 (TV)
    // -> TMDB TV 1399 / Kinopoisk 464963. Vidrift's embed HTML carries
    // the master playlist twice with different ?cdn= switches.
    private val wikidataMovieJson = """
        {
          "head": { "vars": ["tmdbM", "tmdbT", "kp"] },
          "results": { "bindings": [ {
            "tmdbM": { "type": "literal", "value": "603" },
            "kp": { "type": "literal", "value": "301" }
          } ] }
        }
    """.trimIndent()

    private val wikidataTvJson = """
        {
          "head": { "vars": ["tmdbM", "tmdbT", "kp"] },
          "results": { "bindings": [ {
            "tmdbT": { "type": "literal", "value": "1399" },
            "kp": { "type": "literal", "value": "464963" },
            "imdb": { "type": "literal", "value": "tt0944947" }
          } ] }
        }
    """.trimIndent()

    private fun provider(id: String) = StreambertSource.PROVIDERS.first { it.id == id }

    // ------------------------------------------------------------ id parsers

    @Test
    fun `wikidata fixtures parse tmdb and kinopoisk ids per kind`() {
        val movie = StreambertSource.parseWikidataIds(wikidataMovieJson, isSeries = false)
        assertEquals("603", movie.tmdbId)
        assertEquals("301", movie.kinopoiskId)

        val tv = StreambertSource.parseWikidataIds(wikidataTvJson, isSeries = true)
        assertEquals("1399", tv.tmdbId)
        assertEquals("464963", tv.kinopoiskId)
    }

    @Test
    fun `wikidata parser is tolerant of numeric and bare-string binding values`() {
        val numeric = """{"results":{"bindings":[{"tmdbM":{"value":603},"kp":"301"}]}}"""
        val parsed = StreambertSource.parseWikidataIds(numeric, isSeries = false)
        assertEquals("603", parsed.tmdbId)
        assertEquals("301", parsed.kinopoiskId)

        // Wrong-kind fallback: a movie query still surfaces a tv tmdb id.
        val crossKind = StreambertSource.parseWikidataIds(wikidataTvJson, isSeries = false)
        assertEquals("1399", crossKind.tmdbId)
    }

    @Test
    fun `wikidata parser degrades malformed payloads to null ids`() {
        for (input in listOf(
            "", "   ", "not json", "{}", """{"results":{}}""",
            """{"results":{"bindings":[]}}""",
            """{"results":{"bindings":[{"tmdbM":{"value":"tt0133093"},"kp":{"value":"-5"}}]}}""",
        )) {
            val parsed = StreambertSource.parseWikidataIds(input, isSeries = false)
            assertNull("input=$input", parsed.tmdbId)
            assertNull("input=$input", parsed.kinopoiskId)
        }
    }

    @Test
    fun `id normalizers reject garbage and accept canonical shapes`() {
        assertEquals("tt0133093", StreambertSource.normalizeImdbId(" TT0133093 "))
        assertEquals("tt0944947", StreambertSource.normalizeImdbId("tt0944947"))
        assertNull(StreambertSource.normalizeImdbId("tt123")) // too short
        assertNull(StreambertSource.normalizeImdbId("603"))
        assertNull(StreambertSource.normalizeImdbId("tt0133093\" . ?x ; #"))
        assertNull(StreambertSource.normalizeImdbId(null))
        assertNull(StreambertSource.normalizeImdbId(""))

        assertEquals("603", StreambertSource.normalizeNumericId(" 603 "))
        assertNull(StreambertSource.normalizeNumericId("0"))
        assertNull(StreambertSource.normalizeNumericId("-301"))
        assertNull(StreambertSource.normalizeNumericId("60.3"))
        assertNull(StreambertSource.normalizeNumericId("tmdb:603"))
        assertNull(StreambertSource.normalizeNumericId(null))
    }

    @Test
    fun `sparql url carries the validated imdb id and encoded query`() {
        val url = StreambertSource.buildWikidataSparqlUrl("tt0133093")
        assertTrue(url.startsWith("https://query.wikidata.org/sparql?format=json&query="))
        assertTrue(url.contains("wdt%3AP345"))
        assertTrue(url.contains("tt0133093"))
        assertTrue(url.contains("wdt%3AP4947"))
        assertTrue(url.contains("wdt%3AP4983"))
        assertTrue(url.contains("wdt%3AP2603"))
    }

    // --------------------------------------------------------- embed URL build

    @Test
    fun `embed urls follow each provider template for movie and tv`() {
        val vidsrc = provider("vidsrc")
        assertEquals(
            "https://vsembed.su/embed/movie/603?autoplay=1",
            StreambertSource.buildEmbedUrl(vidsrc, "603", "tt0133093", "301", false, null, null),
        )
        assertEquals(
            "https://vsembed.su/embed/tv/1399/1/2?autoplay=1",
            StreambertSource.buildEmbedUrl(vidsrc, "1399", "tt0944947", null, true, 1, 2),
        )

        val aether = provider("aether")
        assertEquals(
            "https://aether.ist/media/tmdb-movie-603",
            StreambertSource.buildEmbedUrl(aether, "603", null, null, false, null, null),
        )
        assertEquals(
            "https://aether.ist/media/tmdb-tv-1399/1/2",
            StreambertSource.buildEmbedUrl(aether, "1399", null, null, true, 1, 2),
        )

        // Frembed TV puts season/episode in the query string (sa/epi).
        val frembed = provider("frembed")
        assertEquals(
            "https://frembed.uno/embed/serie/1399?sa=1&epi=2",
            StreambertSource.buildEmbedUrl(frembed, "1399", null, null, true, 1, 2),
        )

        // DeVideoSrc is the IMDb-addressed provider; season defaults to 1.
        val devideo = provider("devideosrc")
        assertEquals(
            "https://devideosrc.co/custom/movie/tt0133093?autoplay=1&muted=0",
            StreambertSource.buildEmbedUrl(devideo, null, "tt0133093", null, false, null, null),
        )
        assertEquals(
            "https://devideosrc.co/custom/serial/tt0944947/1/2?autoplay=1&muted=0",
            StreambertSource.buildEmbedUrl(devideo, null, "tt0944947", null, true, null, 2),
        )

        // KinoHub is Kinopoisk-addressed and movie-only.
        val kinohub = provider("kinohub")
        assertEquals(
            "https://on.kinohub.vip/movie/301",
            StreambertSource.buildEmbedUrl(kinohub, "603", null, "301", false, null, null),
        )
        assertNull(
            StreambertSource.buildEmbedUrl(kinohub, "1399", null, "464963", true, 1, 2),
        )
    }

    @Test
    fun `embed url builder fails closed on missing or invalid ids`() {
        val vidsrc = provider("vidsrc")
        // TMDB providers cannot be addressed by an IMDb id alone here.
        assertNull(StreambertSource.buildEmbedUrl(vidsrc, null, "tt0133093", null, false, null, null))
        assertNull(StreambertSource.buildEmbedUrl(vidsrc, "abc", null, null, false, null, null))
        assertNull(StreambertSource.buildEmbedUrl(vidsrc, "0", null, null, false, null, null))
        // TV routes need an episode (and a sane season).
        assertNull(StreambertSource.buildEmbedUrl(vidsrc, "1399", null, null, true, 1, null))
        assertNull(StreambertSource.buildEmbedUrl(vidsrc, "1399", null, null, true, 0, 2))
        assertNull(StreambertSource.buildEmbedUrl(vidsrc, "1399", null, null, true, 1, 0))
        // IMDb provider rejects malformed ids (no SPARQL/URL injection).
        val devideo = provider("devideosrc")
        assertNull(StreambertSource.buildEmbedUrl(devideo, "603", "tt0133093/../x", null, false, null, null))
    }

    // ------------------------------------------------- direct media extraction

    @Test
    fun `direct media parser finds m3u8 and dedupes cdn-switch variants`() {
        val html = """
            <html><head><title>Player</title></head><body>
            <script>var src="https://hazel9.grey58.top/p/c1c0f2f375f483d5/index.m3u8?cdn=e1";</script>
            <script>var alt='https://hazel9.grey58.top/p/c1c0f2f375f483d5/index.m3u8?cdn=pl';</script>
            </body></html>
        """.trimIndent()

        val urls = StreambertSource.parseDirectMediaUrls(html, "https://embed.vidrift.net/embed/movie/603")
        assertEquals(
            listOf("https://hazel9.grey58.top/p/c1c0f2f375f483d5/index.m3u8?cdn=e1"),
            urls,
        )
    }

    @Test
    fun `direct media parser handles escaped slashes protocol-relative and other containers`() {
        val html = """
            {"file":"https:\/\/cdn.example\/movie.1080p.mp4?token=abc"}
            <video src="//static.example/clip.webm"></video>
            <link href="https://cdn.example/playlist.mpd">
            <p>no media in this sentence about .html pages</p>
        """.trimIndent()

        val urls = StreambertSource.parseDirectMediaUrls(html, "https://vidnest.fun/movie/603")
        assertEquals(
            listOf(
                "https://cdn.example/movie.1080p.mp4?token=abc",
                "https://static.example/clip.webm",
                "https://cdn.example/playlist.mpd",
            ),
            urls,
        )
    }

    @Test
    fun `direct media parser returns empty for player shells without static media`() {
        val shell = "<html><head><title>Player</title></head><body>" +
            "<div id=\"player\"></div><script src=\"/assets/app.js\"></script></body></html>"
        assertTrue(StreambertSource.parseDirectMediaUrls(shell, "https://vsembed.su/embed/movie/603").isEmpty())
        assertTrue(StreambertSource.parseDirectMediaUrls("", "https://vsembed.su/embed/movie/603").isEmpty())
        assertTrue(StreambertSource.parseDirectMediaUrls("   ", "").isEmpty())
    }

    @Test
    fun `media file links populate direct url headers quality and size tolerantly`() {
        val vidrift = provider("vidrift")
        val embed = "https://embed.vidrift.net/embed/movie/603?title=true"
        val links = StreambertSource.mediaFileLinks(
            vidrift, embed,
            listOf(
                "https://hazel9.grey58.top/p/x/index.m3u8?cdn=e1",
                "https://cdn.example/The.Matrix.1999.1080p.1.4GB.mp4",
            ),
            cleanTitle = "The Matrix",
        )

        assertEquals(2, links.size)

        val hls = links[0]
        assertEquals("https://hazel9.grey58.top/p/x/index.m3u8?cdn=e1", hls.directUrl)
        assertTrue(hls.directIsHls)
        assertEquals(embed, hls.url)
        assertEquals(embed, hls.directHeaders["Referer"])
        assertEquals("https://embed.vidrift.net", hls.directHeaders["Origin"])
        assertEquals("Streambert", hls.sourceLabel)
        assertEquals("hazel9.grey58.top", hls.host)
        assertTrue(hls.label.contains("Vidrift"))
        assertTrue(hls.label.contains("HLS"))
        // An adaptive master playlist carries no single quality/size.
        assertNull(hls.quality)
        assertNull(hls.size)

        val mp4 = links[1]
        assertFalse(mp4.directIsHls)
        assertEquals("1080p", mp4.quality)
        assertEquals("1.4GB", mp4.size)
        assertEquals("cdn.example", mp4.host)
    }

    // ------------------------------------------------------------- findForMeta

    @Test
    fun `findForMeta without resolvable ids returns empty without network`() = runTest {
        assertTrue(
            StreambertSource.findForMeta("not-an-imdb", "The Matrix", "1999").isEmpty()
        )
        assertTrue(
            StreambertSource.findForMeta(null, "The Matrix", "1999").isEmpty()
        )
        assertTrue(
            StreambertSource.findForMeta("", "The Matrix", "1999", tmdbIdOverride = "abc").isEmpty()
        )
    }

    @Test
    fun `findForMeta series without episode fails closed`() = runTest {
        assertTrue(
            StreambertSource.findForMeta("tt0944947", "Game of Thrones", "2011", season = 1).isEmpty()
        )
        assertTrue(
            StreambertSource.findForMeta(
                "tt0944947", "Game of Thrones", "2011", season = 1, episode = 0,
            ).isEmpty()
        )
    }

    // ------------------------------------------------------------------ misc

    @Test
    fun `headers carry embed referer and provider origin`() {
        val headers = StreambertSource.headersFor(
            provider("vidsrc"), "https://vsembed.su/embed/movie/603?autoplay=1",
        )
        assertEquals("https://vsembed.su/embed/movie/603?autoplay=1", headers["Referer"])
        assertEquals("https://vsembed.su", headers["Origin"])
    }

    @Test
    fun `tmdb id extraction from tmdb-sourced items`() {
        fun item(id: String) = MediaItem(
            id = id, title = "X", poster = null, source = SourceId.TMDB,
        )
        assertEquals("603", StreambertSource.tmdbIdOf(item("tmdb:603")))
        assertEquals("603", StreambertSource.tmdbIdOf(item("603")))
        assertNull(StreambertSource.tmdbIdOf(item("tt0133093")))
        assertNull(StreambertSource.tmdbIdOf(item("")))
    }

    @Test
    fun `source is registered and id round-trips`() {
        assertEquals(SourceId.STREAMBERT, SourceId.from("streambert"))
        assertEquals(SourceId.STREAMBERT, Sources.by(SourceId.STREAMBERT).id)
        assertEquals(StreambertSource, Sources.by(SourceId.STREAMBERT))
    }
}
