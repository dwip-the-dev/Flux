package com.dwip.flux

import com.dwip.flux.data.MediaKind
import com.dwip.flux.data.SourceId
import com.dwip.flux.data.Sources
import com.dwip.flux.data.X1337xSource
import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class X1337xSourceTest {

    private val base = "https://1337x.to"
    private val hash = "0123456789abcdef0123456789abcdef01234567"

    @Test
    fun `search fixture parses 1337x rows, skips junk row, maps fields`() {
        val html = """
            <html><body>
            <table class="table-list table table-responsive table-striped">
              <thead><tr>
                <th class="coll-1 name">name</th><th class="coll-2">se</th>
                <th class="coll-3">le</th><th class="coll-date">date</th>
                <th class="coll-4">size</th><th class="coll-5">uploader</th>
              </tr></thead>
              <tbody>
                <tr>
                  <td class="coll-1 coll-name"><i class="flaticon-divx"></i>
                    <a href="/torrent/12345/Alpha-Movie-2024-1080p/">Alpha Movie 2024 1080p BluRay x264</a></td>
                  <td class="coll-2 seeds">1,234</td>
                  <td class="coll-3 leeches">56</td>
                  <td class="coll-date">Jan. 2nd 2024</td>
                  <td class="coll-4 size mob-uploader">1.4 GB<span class="mob-seeds">1,234</span></td>
                  <td class="coll-5 user"><a href="/user/tester/">tester</a></td>
                </tr>
                <tr>
                  <td class="coll-1 coll-name"><i class="flaticon-tv"></i>
                    <a href="/torrent/67890/Beta-Show-S01E02-720p/">Beta Show S01E02 720p WEB-DL</a></td>
                  <td class="coll-2 seeds">42</td>
                  <td class="coll-3 leeches">7</td>
                  <td class="coll-date">Feb. 3rd 2024</td>
                  <td class="coll-4 size mob-uploader">700 MB</td>
                  <td class="coll-5 user"><a href="/user/tester/">tester</a></td>
                </tr>
                <tr>
                  <td class="coll-1 coll-name">Sponsored junk without a link</td>
                  <td class="coll-2 seeds">999</td>
                </tr>
              </tbody>
            </table>
            </body></html>
        """.trimIndent()

        val items = X1337xSource.parseListing(
            Jsoup.parse(html, "$base/search/alpha/1/"),
            "$base/search/alpha/1/",
        )

        assertEquals(2, items.size)

        val movie = items[0]
        assertEquals("$base/torrent/12345/Alpha-Movie-2024-1080p/", movie.id)
        assertEquals("Alpha Movie 2024 1080p BluRay x264", movie.title)
        assertEquals(SourceId.X1337X, movie.source)
        assertEquals("2024", movie.year)
        assertEquals("1080p", movie.quality)
        assertEquals(MediaKind.UNKNOWN, movie.kind)
        assertEquals("torrent", movie.rawType)
        assertEquals("1.4 GB · 1234 seeds · 56 leechers", movie.overview)

        val episode = items[1]
        assertEquals("$base/torrent/67890/Beta-Show-S01E02-720p/", episode.id)
        assertEquals(MediaKind.SERIES, episode.kind)
        assertEquals("720p", episode.quality)
        assertEquals("700 MB · 42 seeds · 7 leechers", episode.overview)
    }

    @Test
    fun `detail fixture extracts magnet and description`() {
        val html = """
            <html><body>
              <h1>Alpha Movie 2024 1080p BluRay x264</h1>
              <div class="box-info"><ul>
                <li>Category: Movies</li><li>Size: 1.4 GB</li>
              </ul></div>
              <div id="description">A film about things.</div>
              <a href="magnet:?xt=urn:btih:$hash&dn=Alpha+Movie">Download Magnet</a>
            </body></html>
        """.trimIndent()
        val doc = Jsoup.parse(html, "$base/torrent/12345/Alpha-Movie-2024-1080p/")

        val magnet = X1337xSource.parseDetailMagnet(doc)
        assertTrue(magnet.orEmpty().startsWith("magnet:?xt=urn:btih:$hash"))
        assertEquals("A film about things.", X1337xSource.parseDetailDescription(doc))
    }

    @Test
    fun `detail description falls back to info lines`() {
        val html = """
            <html><body>
              <div class="box-info"><ul>
                <li>Category: Movies</li><li>Language: English</li>
              </ul></div>
            </body></html>
        """.trimIndent()
        val doc = Jsoup.parse(html, "$base/")

        assertEquals(
            "Category: Movies · Language: English",
            X1337xSource.parseDetailDescription(doc),
        )
    }

    @Test
    fun `url builders encode path segments and clamp pages`() {
        assertEquals(
            "https://1337x.to/search/Alpha%20Movie/1/",
            X1337xSource.buildSearchUrl("https://1337x.to/", "Alpha Movie", 1),
        )
        assertEquals(
            "https://1337x.to/search/Alpha%20Movie/1/",
            X1337xSource.buildSearchUrl(base, "Alpha Movie", 0),
        )
        assertEquals(
            "https://1337x.to/cat/Movies/2/",
            X1337xSource.buildCategoryUrl(base, "Movies", 2),
        )
        // A query can never smuggle extra path segments.
        assertFalse(
            X1337xSource.buildSearchUrl(base, "a/b?c=d", 1).contains("/b?"),
        )
    }

    @Test
    fun `malformed pages parse to empty and challenge detection works`() {
        assertTrue(
            X1337xSource.parseListing(Jsoup.parse("", "$base/"), base).isEmpty()
        )
        assertTrue(
            X1337xSource.parseListing(
                Jsoup.parse("<html><body>no table here</body></html>", "$base/"),
                base,
            ).isEmpty()
        )
        assertTrue(X1337xSource.isChallenge("<html><head><title>Just a moment...</title></head>"))
        assertTrue(X1337xSource.isChallenge("<title>Attention Required! | Cloudflare</title>"))
        assertFalse(X1337xSource.isChallenge("<html>normal listing</html>"))
        // Legit pages embed Cloudflare scripts; that alone is not a challenge.
        assertFalse(
            X1337xSource.isChallenge(
                "<script src=\"https://challenges.cloudflare.com/turnstile/v0/api.js\"></script>ok"
            )
        )
        assertFalse(X1337xSource.isChallenge(""))

        // Mirror-probe site marker: real listings link to /torrent/ pages;
        // parked/dead mirrors answering 200 must not pass the probe.
        assertTrue(
            X1337xSource.looksLikeSite(
                "<table class=\"table-list\"><a href=\"/torrent/1/x/\">x</a>"
            )
        )
        assertFalse(X1337xSource.looksLikeSite("<html>parked domain for sale</html>"))
        assertFalse(X1337xSource.looksLikeSite(""))
    }

    @Test
    fun `source is registered and id round-trips`() {
        assertEquals(SourceId.X1337X, SourceId.from("1337x"))
        assertEquals(SourceId.X1337X, Sources.by(SourceId.X1337X).id)
        assertEquals(X1337xSource, Sources.by(SourceId.X1337X))
    }
}
