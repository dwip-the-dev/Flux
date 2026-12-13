package com.dwip.flux

import com.dwip.flux.data.VidSrcMoonGetterSource
import com.ead.lib.moongetter.models.Video
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VidSrcMoonGetterTest {

    // ------------------------------------------------------------ embed URLs

    @Test
    fun `movie embed url follows the vidsrc tmdb pattern`() {
        assertEquals(
            "https://vidsrc.net/embed/movie?tmdb=550",
            VidSrcMoonGetterSource.buildEmbedUrl(tmdbId = 550, isSeries = false, season = null, episode = null),
        )
    }

    @Test
    fun `tv embed url carries season and episode`() {
        assertEquals(
            "https://vidsrc.net/embed/tv?tmdb=1399&season=1&episode=2",
            VidSrcMoonGetterSource.buildEmbedUrl(tmdbId = 1399, isSeries = true, season = 1, episode = 2),
        )
    }

    @Test
    fun `season zero specials are valid, episode zero is not`() {
        assertEquals(
            "https://vidsrc.net/embed/tv?tmdb=1399&season=0&episode=1",
            VidSrcMoonGetterSource.buildEmbedUrl(tmdbId = 1399, isSeries = true, season = 0, episode = 1),
        )
        assertNull(VidSrcMoonGetterSource.buildEmbedUrl(tmdbId = 1399, isSeries = true, season = 1, episode = 0))
    }

    @Test
    fun `partial or invalid episode identity fails closed`() {
        assertNull(VidSrcMoonGetterSource.buildEmbedUrl(tmdbId = 1399, isSeries = true, season = 1, episode = null))
        assertNull(VidSrcMoonGetterSource.buildEmbedUrl(tmdbId = 1399, isSeries = true, season = null, episode = 2))
        assertNull(VidSrcMoonGetterSource.buildEmbedUrl(tmdbId = 1399, isSeries = true, season = null, episode = null))
        assertNull(VidSrcMoonGetterSource.buildEmbedUrl(tmdbId = 0, isSeries = false, season = null, episode = null))
        assertNull(VidSrcMoonGetterSource.buildEmbedUrl(tmdbId = -3, isSeries = false, season = null, episode = null))
    }

    @Test
    fun `custom base is trimmed and non-http bases are rejected`() {
        assertEquals(
            "https://vsembed.ru/embed/movie?tmdb=550",
            VidSrcMoonGetterSource.buildEmbedUrl(
                tmdbId = 550, isSeries = false, season = null, episode = null,
                baseUrl = "https://vsembed.ru/",
            ),
        )
        assertNull(
            VidSrcMoonGetterSource.buildEmbedUrl(
                tmdbId = 550, isSeries = false, season = null, episode = null,
                baseUrl = "file:///etc/passwd",
            )
        )
        assertNull(
            VidSrcMoonGetterSource.buildEmbedUrl(
                tmdbId = 550, isSeries = false, season = null, episode = null,
                baseUrl = "",
            )
        )
    }

    // ------------------------------------------------------------ iframe hunt

    @Test
    fun `static iframe src is resolved against the embed page`() {
        val html = """
            <html><body>
              <iframe id="player_iframe" src="https://streamtape.com/e/abc123XYZ/" allowfullscreen></iframe>
            </body></html>
        """.trimIndent()
        assertEquals(
            "https://streamtape.com/e/abc123XYZ/",
            VidSrcMoonGetterSource.extractIframeSrc(html, "https://vidsrc.net/embed/movie?tmdb=550"),
        )
    }

    @Test
    fun `relative and protocol-relative iframe srcs are absolutized`() {
        val relative = """<iframe src="/embed2/movie/550"></iframe>"""
        assertEquals(
            "https://vidsrc.net/embed2/movie/550",
            VidSrcMoonGetterSource.extractIframeSrc(relative, "https://vidsrc.net/embed/movie?tmdb=550"),
        )
        val protocolRelative = """<iframe src="//filemoon.to/e/zz9"></iframe>"""
        assertEquals(
            "https://filemoon.to/e/zz9",
            VidSrcMoonGetterSource.extractIframeSrc(protocolRelative, "https://vidsrc.net/embed/movie?tmdb=550"),
        )
    }

    @Test
    fun `blank and placeholder iframes are skipped for the first usable one`() {
        val html = """
            <iframe src="about:blank"></iframe>
            <iframe></iframe>
            <iframe src="javascript:void(0)"></iframe>
            <iframe src="https://voe.sx/e/qwerty"></iframe>
            <iframe src="https://example.com/late"></iframe>
        """.trimIndent()
        assertEquals(
            "https://voe.sx/e/qwerty",
            VidSrcMoonGetterSource.extractIframeSrc(html, "https://vidsrc.net/embed/movie?tmdb=550"),
        )
    }

    @Test
    fun `pages without a usable iframe yield null`() {
        assertNull(VidSrcMoonGetterSource.extractIframeSrc("<p>no player here</p>", "https://vidsrc.net/embed/movie?tmdb=550"))
        assertNull(VidSrcMoonGetterSource.extractIframeSrc("", "https://vidsrc.net/embed/movie?tmdb=550"))
        assertNull(VidSrcMoonGetterSource.extractIframeSrc("<iframe src='about:blank'></iframe>", "https://vidsrc.net/embed/movie?tmdb=550"))
    }

    @Test
    fun `data-api gate endpoint is extracted and absolutized`() {
        val html = """<div id="player" data-api="/vs_src.php?type=movie&amp;id=550"></div>"""
        assertEquals(
            "https://vsembed.ru/vs_src.php?type=movie&id=550",
            VidSrcMoonGetterSource.extractDataApiUrl(html, "https://vsembed.ru/embed/movie?tmdb=550"),
        )
        assertNull(VidSrcMoonGetterSource.extractDataApiUrl("<div id='player'></div>", "https://vsembed.ru/embed/movie?tmdb=550"))
    }

    // ------------------------------------------------------------ Video mapping

    private fun video(quality: String?, url: String, method: String = "GET", headers: Map<String, String>? = null) =
        Video(quality = quality, url = url, method = method, headers = headers)

    @Test
    fun `videos map to direct file links with quality host and headers preserved`() {
        val links = VidSrcMoonGetterSource.videosToFileLinks(
            serverName = "Filemoon",
            videos = listOf(
                video(
                    quality = "1080p",
                    url = "https://cdn.filemoon.to/hls/abc/master.m3u8",
                    headers = mapOf("Referer" to "https://filemoon.to/e/zz9", "User-Agent" to "FluxTest"),
                ),
                video(quality = null, url = "https://cdn.filemoon.to/v/xyz.mp4?token=1"),
            ),
            referer = "https://filemoon.to/e/zz9",
        )
        assertEquals(2, links.size)
        val first = links[0]
        assertEquals("https://cdn.filemoon.to/hls/abc/master.m3u8", first.directUrl)
        assertEquals(first.url, first.directUrl)
        assertEquals("1080p", first.quality)
        assertEquals("cdn.filemoon.to", first.host)
        assertEquals("VidSrc · MoonGetter", first.sourceLabel)
        assertEquals("https://filemoon.to/e/zz9", first.directHeaders["Referer"])
        assertEquals("FluxTest", first.directHeaders["User-Agent"])
        assertTrue(first.directIsHls)
        assertTrue(links[1].let { !it.directIsHls })
    }

    @Test
    fun `post videos and non-http urls are dropped and duplicates collapse`() {
        val links = VidSrcMoonGetterSource.videosToFileLinks(
            serverName = "Voe",
            videos = listOf(
                video(quality = "720p", url = "https://voe.sx/dl/aaa/opaque"),
                video(quality = "720p", url = "https://voe.sx/dl/aaa/opaque"),
                video(quality = "720p", url = "https://voe.sx/dl/bbb/opaque", method = "POST"),
                video(quality = "720p", url = "ftp://voe.sx/dl/ccc"),
                video(quality = "720p", url = ""),
                video(quality = "720p", url = "not a url"),
            ),
            referer = "https://voe.sx/e/qwerty",
        )
        assertEquals(1, links.size)
        assertEquals("https://voe.sx/dl/aaa/opaque", links[0].directUrl)
        // The embed referer is present so hosts that check it still play.
        assertEquals("https://voe.sx/e/qwerty", links[0].directHeaders["Referer"])
    }

    @Test
    fun `invalid headers are stripped from mapped links`() {
        val links = VidSrcMoonGetterSource.videosToFileLinks(
            serverName = "Streamtape",
            videos = listOf(
                video(
                    quality = "360p",
                    url = "https://streamtape.com/get_token/xyz/streamtapefile.mp4",
                    headers = mapOf(
                        "Referer" to "https://streamtape.com/e/abc",
                        "Bad Header" to "x",
                        "X-Injected" to "value\r\nforged: yes",
                    ),
                )
            ),
            referer = "https://streamtape.com/e/abc",
        )
        assertEquals(1, links.size)
        assertTrue(!links[0].directHeaders.containsKey("Bad Header"))
        assertTrue(!links[0].directHeaders.containsKey("X-Injected"))
        assertEquals("https://streamtape.com/e/abc", links[0].directHeaders["Referer"])
    }

    @Test
    fun `empty video list maps to empty links`() {
        assertTrue(
            VidSrcMoonGetterSource.videosToFileLinks(
                serverName = "Doodstream",
                videos = emptyList(),
                referer = "https://dood.stream/d/zz",
            ).isEmpty()
        )
    }

    @Test
    fun `quality falls back to the token in the file url`() {
        val links = VidSrcMoonGetterSource.videosToFileLinks(
            serverName = "Streamwish",
            videos = listOf(video(quality = null, url = "https://cdnwish.test/movie.720p.WEB.mp4")),
            referer = "https://streamwish.test/e/xyz",
        )
        assertEquals(1, links.size)
        assertEquals("720p", links[0].quality)
    }

    // ------------------------------------------------------------ iframe preference

    @Test
    fun `player iframe wins over an earlier ad iframe`() {
        val html = """
            <iframe src="https://ads.example.test/banner.html"></iframe>
            <iframe id="player_iframe" src="https://filemoon.to/e/zz9"></iframe>
        """.trimIndent()
        assertEquals(
            "https://filemoon.to/e/zz9",
            VidSrcMoonGetterSource.extractIframeSrc(html, "https://vidsrc.net/embed/movie?tmdb=550"),
        )
    }

    @Test
    fun `class-marked player iframe wins over an earlier plain iframe`() {
        val html = """
            <iframe src="https://ads.example.test/banner.html"></iframe>
            <iframe class="video-player" src="https://voe.sx/e/qwerty"></iframe>
        """.trimIndent()
        assertEquals(
            "https://voe.sx/e/qwerty",
            VidSrcMoonGetterSource.extractIframeSrc(html, "https://vidsrc.net/embed/movie?tmdb=550"),
        )
    }

    // ------------------------------------------------------------ TMDB id picking

    private fun hit(id: String, title: String, kind: com.dwip.flux.data.MediaKind, year: String?) =
        com.dwip.flux.data.MediaItem(
            id = id, title = title, poster = null,
            source = com.dwip.flux.data.SourceId.TMDB, year = year, kind = kind,
        )

    @Test
    fun `explicit tmdb id beats find and search candidates`() {
        assertEquals(
            550,
            VidSrcMoonGetterSource.pickTmdbId(
                explicit = 550, imdbFindId = 999,
                searchHits = listOf(hit("111", "Fight Club", com.dwip.flux.data.MediaKind.MOVIE, "1999")),
                title = "Fight Club", year = "1999", wantSeries = false,
            ),
        )
    }

    @Test
    fun `imdb find id beats title search hits`() {
        assertEquals(
            999,
            VidSrcMoonGetterSource.pickTmdbId(
                explicit = null, imdbFindId = 999,
                searchHits = listOf(hit("111", "Fight Club", com.dwip.flux.data.MediaKind.MOVIE, "1999")),
                title = "Fight Club", year = "1999", wantSeries = false,
            ),
        )
    }

    @Test
    fun `search fallback prefers matching kind and year`() {
        val hits = listOf(
            hit("1399", "Game of Thrones", com.dwip.flux.data.MediaKind.SERIES, "2011"),
            hit("222", "Game of Thrones", com.dwip.flux.data.MediaKind.MOVIE, "2011"),
        )
        assertEquals(
            1399,
            VidSrcMoonGetterSource.pickTmdbId(
                explicit = null, imdbFindId = null, searchHits = hits,
                title = "Game of Thrones", year = "2011", wantSeries = true,
            ),
        )
    }

    @Test
    fun `no candidate anywhere yields null`() {
        assertNull(
            VidSrcMoonGetterSource.pickTmdbId(
                explicit = null, imdbFindId = null, searchHits = emptyList(),
                title = "Nope", year = null, wantSeries = false,
            )
        )
    }
}
