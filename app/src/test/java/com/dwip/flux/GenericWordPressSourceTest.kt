package com.dwip.flux

import com.dwip.flux.data.GenericWordPressPresets
import com.dwip.flux.data.GenericWordPressSource
import com.dwip.flux.data.MediaItem
import com.dwip.flux.data.MediaKind
import com.dwip.flux.data.SourceId
import com.dwip.flux.data.WpSiteConfig
import com.dwip.flux.data.WpSiteParser
import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.URLDecoder

class GenericWordPressSourceTest {

    private val base = "https://example.com"

    private fun detailItem() = MediaItem(
        id = "$base/alpha-movie-2024/",
        title = "Alpha Movie",
        poster = null,
        source = SourceId.GENERIC_WP,
    )

    @Test
    fun `parseCards extracts normal and lazy cards and dedupes by href`() {
        val html = """
            <html><body>
              <article class="movie-card">
                <a href="/alpha-movie-2024/">
                  <img src="https://example.com/posters/alpha.jpg" alt="Alpha Movie" />
                  <h3>Alpha Movie</h3>
                  <span class="meta">2024 · 1080p</span>
                </a>
              </article>
              <div class="poster">
                <a href="/beta-show/">
                  <img src="https://example.com/assets/placeholder.gif"
                       data-src="https://example.com/posters/beta.jpg" alt="Beta Show" />
                  <h3>Beta Show Season 1</h3>
                  <span class="meta">2023 · 720p</span>
                </a>
              </div>
              <article class="movie-card">
                <a href="/alpha-movie-2024/">
                  <img src="https://example.com/posters/alpha-duplicate.jpg" alt="Alpha Duplicate" />
                  <h3>Alpha Duplicate</h3>
                </a>
              </article>
            </body></html>
        """.trimIndent()

        val items = WpSiteParser.parseCards(
            Jsoup.parse(html, "$base/"),
            base,
            WpSiteConfig(),
            SourceId.GENERIC_WP,
        )

        // Third card repeats the first href: first occurrence wins.
        assertEquals(2, items.size)

        val alpha = items[0]
        assertEquals("$base/alpha-movie-2024/", alpha.id)
        assertEquals("Alpha Movie", alpha.title)
        assertEquals("https://example.com/posters/alpha.jpg", alpha.poster)
        assertEquals(SourceId.GENERIC_WP, alpha.source)
        assertEquals("2024", alpha.year)
        assertEquals("1080p", alpha.quality)
        assertEquals(MediaKind.MOVIE, alpha.kind)

        val beta = items[1]
        assertEquals("$base/beta-show/", beta.id)
        assertEquals("Beta Show Season 1", beta.title)
        // data-src is tried before src, and the placeholder src is skipped.
        assertEquals("https://example.com/posters/beta.jpg", beta.poster)
        assertEquals("2023", beta.year)
        assertEquals("720p", beta.quality)
        assertEquals(MediaKind.SERIES, beta.kind)
    }

    @Test
    fun `parseCards titleSelector overrides heading and alt inference`() {
        val html = """
            <html><body>
              <div class="movie-card">
                <a href="/gamma-movie/">
                  <img src="https://example.com/posters/gamma.jpg" alt="Gamma Alt" />
                  <h3>Gamma Heading</h3>
                  <span class="custom-title">Gamma Custom</span>
                  <span class="meta">2022</span>
                </a>
              </div>
            </body></html>
        """.trimIndent()

        val items = WpSiteParser.parseCards(
            Jsoup.parse(html, "$base/"),
            base,
            WpSiteConfig(titleSelector = ".custom-title"),
            SourceId.GENERIC_WP,
        )

        assertEquals(1, items.size)
        assertEquals("Gamma Custom", items[0].title)
        assertEquals("2022", items[0].year)
    }

    @Test
    fun `parseDetail with default config accepts file hosts and rejects zip and social links`() {
        val html = """
            <html><head>
              <meta property="og:description" content="Meta description synopsis for Alpha Movie." />
              <meta property="og:image" content="https://example.com/posters/alpha-backdrop.jpg" />
            </head><body>
              <h1>Alpha Movie (2024)</h1>
              <p>Alpha Movie follows a daring explorer on a journey across a fictional
                 landscape to recover a lost family heirloom.</p>
              <div class="download-item">
                <span>Alpha Movie 2024 1080p BluRay 1.4 GB</span>
                <a href="https://hubcloud.example/drive/abc123">Download HubCloud</a>
              </div>
              <div class="download-item">
                <span>Alpha Movie 2024 Zip Archive</span>
                <a href="https://example.com/files/alpha.zip">Download Zip</a>
              </div>
              <div class="download-item">
                <a href="https://t.me/examplechannel">Join Telegram</a>
              </div>
              <div class="download-item">
                <a href="https://wa.me/1234567890">WhatsApp Updates</a>
              </div>
            </body></html>
        """.trimIndent()

        val detail = WpSiteParser.parseDetail(
            Jsoup.parse(html, "$base/alpha-movie-2024/"),
            detailItem(),
            base,
            WpSiteConfig(),
        )

        assertEquals("Alpha Movie (2024)", detail.item.title)
        assertEquals("https://example.com/posters/alpha-backdrop.jpg", detail.item.poster)
        assertEquals(detail.item.poster, detail.backdrop)
        assertTrue(detail.synopsis.orEmpty().contains("daring explorer"))

        // Only the hubcloud-ish link survives: .zip is not a file host /
        // direct media, and telegram/whatsapp anchors are skipped.
        assertEquals(1, detail.files.size)
        val file = detail.files[0]
        assertEquals("https://hubcloud.example/drive/abc123", file.url)
        assertEquals("hubcloud.example", file.host)
        assertEquals("1080p", file.quality)
        assertEquals("1.4 GB", file.size)
        assertEquals("Custom Site", file.sourceLabel)
        assertTrue(file.label.contains("Alpha Movie 2024 1080p BluRay 1.4 GB"))
        assertTrue(file.label.contains("HubCloud"))
    }

    @Test
    fun `parseDetail falls back to og description when there is no paragraph`() {
        val html = """
            <html><head>
              <meta property="og:description" content="Og synopsis for Alpha Movie." />
            </head><body>
              <h1>Alpha Movie</h1>
            </body></html>
        """.trimIndent()

        val detail = WpSiteParser.parseDetail(
            Jsoup.parse(html, "$base/alpha-movie-2024/"),
            detailItem(),
            base,
            WpSiteConfig(),
        )

        assertEquals("Og synopsis for Alpha Movie.", detail.synopsis)
        assertTrue(detail.files.isEmpty())
    }

    @Test
    fun `parseDetail custom detailLinkContains accepts non-file-host and replaces default rule`() {
        val html = """
            <html><body>
              <h1>Gamma Movie (2022)</h1>
              <p>Gamma Movie synopsis paragraph that is long enough to be picked up
                 as the detail synopsis by the generic parser.</p>
              <div class="download-item">
                <span>Gamma Movie 720p 700 MB</span>
                <a href="https://cdn.example.net/get-direct/gamma-file">Download Gamma</a>
              </div>
              <div class="download-item">
                <span>Gamma Movie 1080p HubCloud 1.1 GB</span>
                <a href="https://hubcloud.example/drive/xyz789">Download HubCloud</a>
              </div>
              <div class="download-item">
                <a href="https://t.me/get-direct/gamma-channel">Join Telegram</a>
              </div>
            </body></html>
        """.trimIndent()

        val detail = WpSiteParser.parseDetail(
            Jsoup.parse(html, "$base/gamma-movie/"),
            detailItem(),
            base,
            // Uppercase needle pins case-insensitive matching.
            WpSiteConfig(detailLinkContains = listOf("/GET-DIRECT/")),
        )

        // The cdn link is not a known file host but matches the needle.
        // The hubcloud link would pass the default rule but not the needle,
        // and the telegram link is skipped even though it contains the needle.
        assertEquals(1, detail.files.size)
        val file = detail.files[0]
        assertEquals("https://cdn.example.net/get-direct/gamma-file", file.url)
        assertEquals("cdn.example.net", file.host)
        assertEquals("720p", file.quality)
        assertEquals("700 MB", file.size)
    }

    @Test
    fun `buildSearchUrl form-encodes query and normalizes trailing slash`() {
        val withSlash = WpSiteParser.buildSearchUrl("$base/", WpSiteConfig(), "a b&c")
        val withoutSlash = WpSiteParser.buildSearchUrl(base, WpSiteConfig(), "a b&c")
        assertEquals(withoutSlash, withSlash)

        // URLEncoder: space -> '+', '&' -> %26 (no extra query parameter).
        assertEquals("https://example.com/?s=a+b%26c", withSlash)
        val encoded = withSlash.substringAfter("?s=")
        assertFalse(encoded.contains("&"))
        assertEquals("a b&c", URLDecoder.decode(encoded, "UTF-8"))

        val custom = WpSiteParser.buildSearchUrl(
            base,
            WpSiteConfig(searchPath = "/search?q="),
            "a b&c",
        )
        assertEquals("a b&c", URLDecoder.decode(custom.substringAfter("?q="), "UTF-8"))
    }

    @Test
    fun `parseCards and parseDetail return empty for malformed or empty documents`() {
        val config = WpSiteConfig()
        assertTrue(
            WpSiteParser.parseCards(Jsoup.parse("", base), base, config, SourceId.GENERIC_WP).isEmpty(),
        )
        assertTrue(
            WpSiteParser.parseCards(
                Jsoup.parse("<html><body><p>No listings here</p></body></html>", "$base/"),
                base,
                config,
                SourceId.GENERIC_WP,
            ).isEmpty(),
        )

        // Cards with a blank href or no resolvable title are skipped.
        val junkCards = """
            <html><body>
              <div class="movie-card">
                <a href=""><img src="https://example.com/posters/x.jpg" alt="" /></a>
              </div>
              <div class="movie-card">
                <a href="/no-title/"><img src="https://example.com/posters/y.jpg" /></a>
              </div>
            </body></html>
        """.trimIndent()
        assertTrue(
            WpSiteParser.parseCards(Jsoup.parse(junkCards, "$base/"), base, config, SourceId.GENERIC_WP).isEmpty(),
        )

        val emptyDetail = WpSiteParser.parseDetail(Jsoup.parse("", base), detailItem(), base, config)
        assertTrue(emptyDetail.files.isEmpty())
        assertNull(emptyDetail.synopsis)
        assertEquals("Alpha Movie", emptyDetail.item.title)
    }

    @Test
    fun `parseCards skips magnet-only cards and isChallengePage is title-narrow`() {
        val html = """
            <html><body>
              <div class="movie-card">
                <a href="magnet:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567">
                  <img src="https://example.com/posters/magnet.jpg" alt="Magnet Movie" />
                  <h3>Magnet Movie</h3>
                </a>
              </div>
              <div class="movie-card">
                <a href="/real-movie/">
                  <img src="https://example.com/posters/real.jpg" alt="Real Movie" />
                  <h3>Real Movie</h3>
                </a>
              </div>
            </body></html>
        """.trimIndent()

        val items = WpSiteParser.parseCards(
            Jsoup.parse(html, "$base/"),
            base,
            WpSiteConfig(),
            SourceId.GENERIC_WP,
        )

        // The magnet href is not a detail page Http.get could fetch; it used
        // to become a MediaItem whose detail fetch always came back empty.
        assertEquals(1, items.size)
        assertEquals("Real Movie", items[0].title)

        assertTrue(WpSiteParser.isChallengePage("<html><head><title>Just a moment...</title></head>"))
        assertFalse(
            WpSiteParser.isChallengePage(
                "<script src=\"/cdn-cgi/challenge-platform/x.js\"></script><title>Real Movie</title>"
            )
        )
    }

    @Test
    fun `parseCards pins items to the listing site host`() {
        val html = """
            <html><body>
              <article class="movie-card"><a href="/real/"><h3>Real Movie</h3></a></article>
              <article class="movie-card"><a href="https://www.example.com/www-movie/"><h3>Www Movie</h3></a></article>
              <article class="movie-card"><a href="https://other.example/cross/"><h3>Cross Movie</h3></a></article>
              <article class="movie-card"><a href="//other.example/proto/"><h3>Proto Movie</h3></a></article>
              <article class="movie-card"><a href="https://example.com@other.example/cred/"><h3>Cred Movie</h3></a></article>
              <article class="movie-card"><a href="https:\other.example\backslash"><h3>Backslash Movie</h3></a></article>
              <article class="movie-card"><a href="http://2130706433/loopback/"><h3>Loopback Movie</h3></a></article>
              <article class="movie-card"><a href="magnet:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567"><h3>Magnet Movie</h3></a></article>
            </body></html>
        """.trimIndent()

        val items = WpSiteParser.parseCards(
            Jsoup.parse(html, "$base/"),
            base,
            WpSiteConfig(),
            SourceId.GENERIC_WP,
        )

        assertEquals(listOf("Real Movie", "Www Movie"), items.map { it.title })
        assertEquals("$base/real/", items[0].id)
        assertEquals("https://www.example.com/www-movie/", items[1].id)
    }

    @Test
    fun `parseDetail rejects backslash credential private odd scheme and data file links`() {
        val html = """
            <html><body>
              <h1>Alpha Movie (2024)</h1>
              <p>Alpha Movie follows a daring explorer on a journey across a fictional
                 landscape to recover a lost family heirloom.</p>
              <div class="download-item">
                <span>Legit 1080p 1.4 GB</span>
                <a href="https://hubcloud.example/drive/legit">Download Legit</a>
              </div>
              <div class="download-item">
                <span>Backslash 1080p</span>
                <a href="https:\hubcloud.example\drive\backslash">Download Backslash</a>
              </div>
              <div class="download-item">
                <span>Credential 1080p</span>
                <a href="https://user:pass@hubcloud.example/drive/cred">Download Cred</a>
              </div>
              <div class="download-item">
                <span>Private 1080p</span>
                <a href="http://192.168.1.5/movie.mp4">Download Private</a>
              </div>
              <div class="download-item">
                <span>Loopback 1080p</span>
                <a href="http://2130706433/movie.mp4">Download Loopback</a>
              </div>
              <div class="download-item">
                <span>Odd Scheme 1080p</span>
                <a href="httpxyz://hubcloud.example/drive/odd.mp4">Download Odd</a>
              </div>
              <div class="download-item">
                <span>Data 1080p</span>
                <a href="data:text/html;base64,AAAA.mp4">Download Data</a>
              </div>
            </body></html>
        """.trimIndent()

        val detail = WpSiteParser.parseDetail(
            Jsoup.parse(html, "$base/alpha-movie-2024/"),
            detailItem(),
            base,
            WpSiteConfig(),
        )

        assertEquals(1, detail.files.size)
        assertEquals("https://hubcloud.example/drive/legit", detail.files[0].url)
    }

    @Test
    fun `parseCards rejects backslash and private posters`() {
        val html = """
            <html><body>
              <article class="movie-card">
                <a href="/bp/"><img src="https:\cdn.example\poster.jpg" alt="Backslash Poster" /><h3>Backslash Poster</h3></a>
              </article>
              <article class="movie-card">
                <a href="/pp/"><img src="http://192.168.1.5/poster.jpg" alt="Private Poster" /><h3>Private Poster</h3></a>
              </article>
              <article class="movie-card">
                <a href="/gp/"><img src="https://cdn.example/poster.jpg" alt="Good Poster" /><h3>Good Poster</h3></a>
              </article>
            </body></html>
        """.trimIndent()

        val items = WpSiteParser.parseCards(
            Jsoup.parse(html, "$base/"),
            base,
            WpSiteConfig(),
            SourceId.GENERIC_WP,
        )

        assertEquals(3, items.size)
        assertNull(items[0].poster)
        assertNull(items[1].poster)
        assertEquals("https://cdn.example/poster.jpg", items[2].poster)
    }

    @Test
    fun `detail url guard folds host tricks and allows a configured lan host`() {
        assertTrue(WpSiteParser.isSafeDetailUrl("https://example.com/movie/", base))
        assertTrue(WpSiteParser.isSafeDetailUrl("https://www.example.com/movie/", base))
        assertTrue(WpSiteParser.isSafeDetailUrl("http://192.168.1.5/post", "http://192.168.1.5"))
        assertFalse(WpSiteParser.isSafeDetailUrl("https://example.com@other.example/movie/", base))
        assertFalse(WpSiteParser.isSafeDetailUrl("https://other.example/movie/", base))
        assertFalse(WpSiteParser.isSafeDetailUrl("http://2130706433/movie/", base))
        assertFalse(WpSiteParser.isSafeDetailUrl("https:\\example.com\\movie", base))
        assertFalse(WpSiteParser.isSafeDetailUrl("java\tscript:alert(1)", base))
        assertFalse(WpSiteParser.isSafeDetailUrl("data:text/html;base64,AAAA", base))
    }

    @Test
    fun `huge titles and synopsis are capped deep nesting parses and custom entities stay inert`() {
        val deepHtml = "<html><body>" + "<div>".repeat(2000) +
            "<article class=\"movie-card\"><a href=\"/deep/\"><h3>Deep Movie</h3></a></article>" +
            "</div>".repeat(2000) + "</body></html>"
        val deepItems = WpSiteParser.parseCards(
            Jsoup.parse(deepHtml, "$base/"),
            base,
            WpSiteConfig(),
            SourceId.GENERIC_WP,
        )
        assertEquals(1, deepItems.size)
        assertEquals("Deep Movie", deepItems[0].title)

        val hugeTitleHtml = """
            <html><body>
              <article class="movie-card"><a href="/huge/"><h3>${"B".repeat(5000)}</h3></a></article>
            </body></html>
        """.trimIndent()
        val hugeItems = WpSiteParser.parseCards(
            Jsoup.parse(hugeTitleHtml, "$base/"),
            base,
            WpSiteConfig(),
            SourceId.GENERIC_WP,
        )
        assertEquals(1, hugeItems.size)
        assertEquals(1024, hugeItems[0].title.length)

        val detailHtml = "<html><body><h1>Alpha Movie</h1>" +
            "<p>Synopsis &xxe; " + "a".repeat(20000) + "</p></body></html>"
        val detail = WpSiteParser.parseDetail(
            Jsoup.parse(detailHtml, "$base/alpha-movie-2024/"),
            detailItem(),
            base,
            WpSiteConfig(),
        )
        assertEquals(8192, detail.synopsis?.length)
        assertFalse(detail.synopsis.orEmpty().contains("root:"))
    }

    @Test
    fun `source normalizes base url and preset pins the wordpress defaults`() {
        val source = GenericWordPressSource(" $base/ ", WpSiteConfig())
        assertEquals(base, source.baseUrl)
        assertEquals(SourceId.GENERIC_WP, source.id)

        val preset = GenericWordPressPresets.WORDPRESS_DEFAULT
        assertEquals(WpSiteConfig(), preset)
        assertEquals(".movie-card, .poster, article", preset.cardSelector)
        assertNull(preset.titleSelector)
        assertEquals(listOf("data-src", "src", "data-lazy-src"), preset.posterAttrs)
        assertTrue(preset.detailLinkContains.isEmpty())
        assertEquals(".download-item, .dload, .download-link", preset.fileItemSelector)
        assertEquals("/?s=", preset.searchPath)
    }
}
