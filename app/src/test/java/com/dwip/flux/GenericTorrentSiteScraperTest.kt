package com.dwip.flux

import com.dwip.flux.data.GenericTorrentSiteScraper
import com.dwip.flux.data.TorrentSearchHit
import com.dwip.flux.data.TorrentSiteConfig
import com.dwip.flux.data.TorrentSiteParser
import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GenericTorrentSiteScraperTest {

    private val base = "https://example.com"

    // Valid 40-char hex info hashes used inside the fixture magnets.
    private val hashA = "0123456789abcdef0123456789abcdef01234567"
    private val hashB = "fedcba9876543210fedcba9876543210fedcba98"

    @Test
    fun `default config parses table rows with inline magnet, detail-only row, and skips junk row`() {
        val html = """
            <html><body>
            <table>
              <thead><tr><th>Title</th><th>Seeders</th><th>Leechers</th><th>Size</th></tr></thead>
              <tbody>
                <tr>
                  <td><a href="/torrent/111/alpha-movie-2024-1080p/">Alpha Movie 2024 1080p BluRay</a>
                      <a href="magnet:?xt=urn:btih:$hashA&dn=Alpha+Movie">Magnet</a></td>
                  <td><span class="seed">1,234</span></td>
                  <td><span class="leech">56</span></td>
                  <td>1.4 GB</td>
                </tr>
                <tr>
                  <td><a href="/torrent/222/beta-show-720p/">Beta Show 720p WEB-DL</a></td>
                  <td><span class="seeders">42</span></td>
                  <td><span class="leechers">7</span></td>
                  <td>700 MB</td>
                </tr>
                <tr>
                  <td>Newsletter signup without any link</td>
                  <td>300</td>
                </tr>
              </tbody>
            </table>
            </body></html>
        """.trimIndent()

        val hits = TorrentSiteParser.parseSearchResults(
            Jsoup.parse(html, "$base/"),
            base,
            TorrentSiteConfig(),
        )

        // Junk row (no anchor) is skipped; the two real rows survive.
        assertEquals(2, hits.size)

        val alpha = hits[0]
        assertEquals("Alpha Movie 2024 1080p BluRay", alpha.title)
        assertEquals("$base/torrent/111/alpha-movie-2024-1080p/", alpha.detailUrl)
        assertNotNull(alpha.magnetUri)
        assertTrue(alpha.magnetUri!!.startsWith("magnet:?xt=urn:btih:$hashA"))
        assertEquals(hashA, alpha.infoHash)
        // Seed/leecher counts come from the .seed/.leech class heuristic.
        assertEquals(1234, alpha.seeders)
        assertEquals(56, alpha.leechers)
        assertEquals("1.4 GB", alpha.sizeLabel)
        assertEquals(1503238553L, alpha.sizeBytes)

        val beta = hits[1]
        assertEquals("Beta Show 720p WEB-DL", beta.title)
        assertEquals("$base/torrent/222/beta-show-720p/", beta.detailUrl)
        // Detail-link-only row: no inline magnet, enrichment happens in search().
        assertNull(beta.magnetUri)
        assertNull(beta.infoHash)
        assertEquals(42, beta.seeders)
        assertEquals(7, beta.leechers)
        assertEquals("700 MB", beta.sizeLabel)
        assertEquals(734003200L, beta.sizeBytes)
    }

    @Test
    fun `custom selectors parse an alternate layout`() {
        val html = """
            <html><body>
              <div class="res">
                <a class="t" href="/x/1">Gamma Movie 2024 2160p</a>
                <span class="s">9,876</span><span class="l">12</span><span class="z">2 TB</span>
              </div>
              <div class="res">
                <a class="t" href="/x/2">Delta Show 2023 720p</a>
                <span class="s">5</span><span class="l">0</span><span class="z">512 KB</span>
              </div>
              <div class="other">
                <a href="/x/3">Not A Result 2024 1080p</a>
              </div>
            </body></html>
        """.trimIndent()

        val config = TorrentSiteConfig(
            rowSelector = ".res",
            titleLinkSelector = "a.t",
            seedersSelector = ".s",
            leechersSelector = ".l",
            sizeSelector = ".z",
        )
        val hits = TorrentSiteParser.parseSearchResults(
            Jsoup.parse(html, "$base/"),
            base,
            config,
        )

        assertEquals(2, hits.size)

        val gamma = hits[0]
        assertEquals("Gamma Movie 2024 2160p", gamma.title)
        assertEquals("$base/x/1", gamma.detailUrl)
        assertEquals(9876, gamma.seeders)
        assertEquals(12, gamma.leechers)
        assertEquals("2 TB", gamma.sizeLabel)
        assertEquals(2199023255552L, gamma.sizeBytes)

        val delta = hits[1]
        assertEquals("Delta Show 2023 720p", delta.title)
        assertEquals("$base/x/2", delta.detailUrl)
        assertEquals(5, delta.seeders)
        assertEquals(0, delta.leechers)
        assertEquals("512 KB", delta.sizeLabel)
        assertEquals(524288L, delta.sizeBytes)
    }

    @Test
    fun `class heuristic does not let a seed-leech wrapper hijack leecher count`() {
        val html = """
            <html><body>
            <table><tbody>
              <tr>
                <td><a href="/torrent/333/zeta-2024-1080p/">Zeta Movie 2024 1080p</a>
                    <a href="magnet:?xt=urn:btih:$hashA">Magnet</a></td>
                <td class="seed-leech"><span class="seed">5</span><span class="leech">2</span></td>
                <td>900 MB</td>
              </tr>
            </tbody></table>
            </body></html>
        """.trimIndent()

        val hits = TorrentSiteParser.parseSearchResults(
            Jsoup.parse(html, "$base/"),
            base,
            TorrentSiteConfig(),
        )

        assertEquals(1, hits.size)
        assertEquals(5, hits[0].seeders)
        // The wrapper td names both roles and precedes its children in
        // document order: the old first-match took its first integer (5)
        // for leechers too. Shortest-text (leaf) candidates must win.
        assertEquals(2, hits[0].leechers)
    }

    @Test
    fun `magnet-only row takes its title from the heading not the magnet anchor text`() {
        val html = """
            <html><body>
            <table><tbody>
              <tr>
                <td><h3>Epsilon Movie 2024 1080p</h3>
                    <a href="magnet:?xt=urn:btih:$hashB">Magnet</a></td>
                <td><span class="seed">88</span></td>
                <td>900 MB</td>
              </tr>
            </tbody></table>
            </body></html>
        """.trimIndent()

        val hits = TorrentSiteParser.parseSearchResults(
            Jsoup.parse(html, "$base/"),
            base,
            TorrentSiteConfig(),
        )

        assertEquals(1, hits.size)
        assertEquals("Epsilon Movie 2024 1080p", hits[0].title)
        assertNull(hits[0].detailUrl)
        assertEquals(hashB, hits[0].infoHash)
        assertEquals(88, hits[0].seeders)
        assertEquals(943718400L, hits[0].sizeBytes)
    }

    @Test
    fun `parseDetailMagnet default finds first magnet and preserves it raw`() {
        val magnet = "magnet:?xt=urn:btih:$hashA"
        val html = """
            <html><body>
              <a href="/download/alpha">Download</a>
              <a href="$magnet">Magnet Download</a>
              <a href="magnet:?xt=urn:btih:$hashB">Second Magnet</a>
            </body></html>
        """.trimIndent()

        val result = TorrentSiteParser.parseDetailMagnet(
            Jsoup.parse(html, "$base/torrent/111/"),
            TorrentSiteConfig(),
        )
        assertEquals(magnet, result)

        // Scheme matching is case-insensitive; the raw href is returned as-is.
        val upper = "MAGNET:?xt=urn:btih:$hashB"
        val upperResult = TorrentSiteParser.parseDetailMagnet(
            Jsoup.parse("<html><body><a href=\"$upper\">M</a></body></html>", "$base/"),
            TorrentSiteConfig(),
        )
        assertEquals(upper, upperResult)
    }

    @Test
    fun `parseDetailMagnet configured selector picks its anchor only`() {
        val chosen = "magnet:?xt=urn:btih:$hashA&dn=Chosen"
        val html = """
            <html><body>
              <a class="mag" href="$chosen">Chosen Magnet</a>
              <a href="magnet:?xt=urn:btih:$hashB">Other Magnet</a>
            </body></html>
        """.trimIndent()

        val result = TorrentSiteParser.parseDetailMagnet(
            Jsoup.parse(html, "$base/"),
            TorrentSiteConfig(magnetLinkSelector = "a.mag"),
        )
        assertEquals(chosen, result)

        // A configured selector landing on a non-magnet anchor yields null,
        // not some other magnet elsewhere on the page.
        val strictHtml = """
            <html><body>
              <a class="dl" href="/download/alpha">Download</a>
              <a href="magnet:?xt=urn:btih:$hashB">Unrelated Magnet</a>
            </body></html>
        """.trimIndent()
        val strictResult = TorrentSiteParser.parseDetailMagnet(
            Jsoup.parse(strictHtml, "$base/"),
            TorrentSiteConfig(magnetLinkSelector = "a.dl"),
        )
        assertNull(strictResult)
    }

    @Test
    fun `parseDetailMagnet returns null when the page has no magnet`() {
        val html = """
            <html><body>
              <a href="https://example.com/files/alpha.mkv">Direct File</a>
              <a href="/torrent/111/">Back To Detail</a>
            </body></html>
        """.trimIndent()

        assertNull(
            TorrentSiteParser.parseDetailMagnet(
                Jsoup.parse(html, "$base/"),
                TorrentSiteConfig(),
            ),
        )
        assertNull(
            TorrentSiteParser.parseDetailMagnet(
                Jsoup.parse(html, "$base/"),
                TorrentSiteConfig(magnetLinkSelector = "a.mag"),
            ),
        )
        assertNull(
            TorrentSiteParser.parseDetailMagnet(
                Jsoup.parse("", "$base/"),
                TorrentSiteConfig(),
            ),
        )
    }

    @Test
    fun `parseSizeBytes handles TB GB MB KB and rejects garbage`() {
        // 1024-based: 1.4 * 1024^3 truncated, matching Util.sizeToBytes.
        assertEquals(1503238553L, TorrentSiteParser.parseSizeBytes("1.4 GB"))
        assertEquals(734003200L, TorrentSiteParser.parseSizeBytes("700 MB"))
        assertEquals(2199023255552L, TorrentSiteParser.parseSizeBytes("2 TB"))
        assertEquals(524288L, TorrentSiteParser.parseSizeBytes("512 KB"))

        // No space / lowercase / surrounding text are all fine.
        assertEquals(1503238553L, TorrentSiteParser.parseSizeBytes("1.4GB"))
        assertEquals(734003200L, TorrentSiteParser.parseSizeBytes("  700 mb  "))
        assertEquals(734003200L, TorrentSiteParser.parseSizeBytes("Size: 700 MB approx"))

        // Garbage: no number+unit token.
        assertNull(TorrentSiteParser.parseSizeBytes("hello"))
        assertNull(TorrentSiteParser.parseSizeBytes(""))
        assertNull(TorrentSiteParser.parseSizeBytes(null))
        assertNull(TorrentSiteParser.parseSizeBytes("123"))
        assertNull(TorrentSiteParser.parseSizeBytes("1.4 XB"))
        assertNull(TorrentSiteParser.parseSizeBytes("GB"))
    }

    @Test
    fun `toFileLink is null without magnet or hash and maps fields with a magnet`() {
        val noMagnet = TorrentSearchHit(
            title = "No Magnet Movie 2024 1080p",
            detailUrl = "$base/torrent/999/",
            magnetUri = null,
            infoHash = null,
            seeders = 10,
            leechers = 2,
            sizeBytes = 734003200L,
            sizeLabel = "700 MB",
        )
        assertNull(noMagnet.toFileLink("Custom Index"))

        val magnet = "magnet:?xt=urn:btih:$hashA&dn=Alpha+Movie"
        val withMagnet = TorrentSearchHit(
            title = "Alpha Movie 2024 1080p BluRay",
            detailUrl = "$base/torrent/111/",
            magnetUri = magnet,
            infoHash = hashA,
            seeders = 1234,
            leechers = 56,
            sizeBytes = 1503238553L,
            sizeLabel = "1.4 GB",
        )
        val link = withMagnet.toFileLink("Custom Index")
        assertNotNull(link)
        assertEquals("Alpha Movie 2024 1080p BluRay", link!!.label)
        assertEquals(magnet, link.url)
        assertEquals(hashA, link.infoHash)
        assertEquals(1234, link.seeders)
        assertEquals(56, link.leechers)
        assertEquals("1.4 GB", link.size)
        assertEquals("1080p", link.quality)
        assertEquals("Custom Index", link.host)
        assertEquals("Custom Index", link.sourceLabel)
        assertNull(link.directUrl)
        assertTrue(link.isTorrent)
    }

    @Test
    fun `toFileLink derives hash from magnet and builds magnet from hash-only hits`() {
        // Magnet present, infoHash field missing: hash is extracted.
        val magnetOnly = TorrentSearchHit(
            title = "Beta Show 720p WEB-DL",
            detailUrl = null,
            magnetUri = "magnet:?xt=urn:btih:$hashB",
            infoHash = null,
            seeders = null,
            leechers = null,
            sizeBytes = null,
            sizeLabel = null,
        )
        val magnetLink = magnetOnly.toFileLink("Custom Index")
        assertNotNull(magnetLink)
        assertEquals(hashB, magnetLink!!.infoHash)
        assertEquals("magnet:?xt=urn:btih:$hashB", magnetLink.url)
        assertEquals("720p", magnetLink.quality)

        // Hash only: a magnet URI is built with the title as display name.
        val hashOnly = TorrentSearchHit(
            title = "Gamma Movie 2024 2160p",
            detailUrl = "$base/x/1",
            magnetUri = null,
            infoHash = hashA,
            seeders = 3,
            leechers = null,
            sizeBytes = null,
            sizeLabel = null,
        )
        val hashLink = hashOnly.toFileLink("Custom Index")
        assertNotNull(hashLink)
        assertTrue(hashLink!!.url.startsWith("magnet:?xt=urn:btih:$hashA"))
        assertTrue(hashLink.url.contains("Gamma"))
        assertEquals(hashA, hashLink.infoHash)
        assertEquals("4K", hashLink.quality)
    }

    @Test
    fun `buildSearchUrl encodes the query and normalizes a trailing-slash base`() {
        val withSlash = GenericTorrentSiteScraper("$base/", TorrentSiteConfig(), "Custom Index")
        val withoutSlash = GenericTorrentSiteScraper(base, TorrentSiteConfig(), "Custom Index")

        // URLEncoder form encoding with '+' folded to %20; '/', '?', '&'
        // are percent-encoded so they cannot reshape the path/query.
        val expected = "$base/search/a%20b%26c%2Fd%3F/1/"
        assertEquals(expected, withSlash.buildSearchUrl("a b&c/d?"))
        assertEquals(expected, withoutSlash.buildSearchUrl("a b&c/d?"))

        val customPath = GenericTorrentSiteScraper(
            "$base/",
            TorrentSiteConfig(searchPath = "/?s={query}"),
            "Custom Index",
        )
        assertEquals("$base/?s=a%20b", customPath.buildSearchUrl("a b"))
    }

    @Test
    fun `adversarial detail hrefs never become followed detail urls`() {
        val html = """
            <html><body>
            <table><tbody>
              <tr><td>
                <a href="javascript:alert(1)">Fake JS Title</a>
                <a href="data:text/html;base64,AAAA">Fake Data Title</a>
                <a href="file:///etc/passwd">Fake File Title</a>
                <a href="/torrent/real/">Real Title 2024 1080p</a>
              </td></tr>
              <tr><td>
                <a href="https://other.example/torrent/2/">Cross Host Title</a>
                <a href="magnet:?xt=urn:btih:$hashA">Magnet</a>
              </td></tr>
              <tr><td><a href="//other.example/torrent/3/">Protocol Relative Cross</a></td></tr>
              <tr><td><a href="//example.com/torrent/4/">Protocol Relative Same</a></td></tr>
              <tr><td><a href="https://example.com@other.example/torrent/5/">Credential Trick</a></td></tr>
              <tr><td><a href="https:\other.example\torrent\6">Backslash Trick</a></td></tr>
              <tr><td><a href="http://2130706433/torrent/7/">Decimal Loopback</a></td></tr>
            </tbody></table>
            </body></html>
        """.trimIndent()

        val hits = TorrentSiteParser.parseSearchResults(
            Jsoup.parse(html, "$base/"),
            base,
            TorrentSiteConfig(),
        )

        // Only the real same-host rows survive as followable detail pages.
        // The cross-host row survives solely via its valid inline magnet.
        assertEquals(
            listOf("Real Title 2024 1080p", "Cross Host Title", "Protocol Relative Same"),
            hits.map { it.title },
        )
        assertEquals("$base/torrent/real/", hits[0].detailUrl)
        assertNull(hits[1].detailUrl)
        assertEquals(hashA, hits[1].infoHash)
        assertEquals("$base/torrent/4/", hits[2].detailUrl)
    }

    @Test
    fun `magnet extraction ignores script and text magnets and bogus or oversized magnet anchors`() {
        val oversized = "magnet:?xt=urn:btih:$hashB&dn=" + "a".repeat(9000)
        val html = """
            <html><body>
              <script>var m = "magnet:?xt=urn:btih:$hashA";</script>
              <p>magnet:?xt=urn:btih:$hashA</p>
              <a href="magnet:not-a-real-hash">Bogus Magnet</a>
              <a href="$oversized">Oversized Magnet</a>
              <a href="magnet:?xt=urn:btih:$hashB">Real Magnet</a>
            </body></html>
        """.trimIndent()

        assertEquals(
            "magnet:?xt=urn:btih:$hashB",
            TorrentSiteParser.parseDetailMagnet(Jsoup.parse(html, "$base/"), TorrentSiteConfig()),
        )
    }

    @Test
    fun `toFileLink rejects bogus magnets and hashes and strips control payloads`() {
        fun hit(magnet: String?, hash: String?) = TorrentSearchHit(
            title = "Some Movie 2024 1080p",
            detailUrl = null,
            magnetUri = magnet,
            infoHash = hash,
            seeders = null,
            leechers = null,
            sizeBytes = null,
            sizeLabel = null,
        )

        assertNull(hit("magnet:hello", null).toFileLink("Custom Index"))
        assertNull(hit(null, "not-a-hash").toFileLink("Custom Index"))
        assertNull(hit("magnet:?xt=urn:btih:$hashA\njavascript:alert(1)", null).toFileLink("Custom Index"))

        // Control-tainted magnet is dropped as a magnet; the valid bare
        // hash field still yields a clean built magnet (no raw payload).
        val cleaned = hit("magnet:?xt=urn:btih:$hashA\njavascript:alert(1)", hashA).toFileLink("Custom Index")
        assertNotNull(cleaned)
        assertTrue(cleaned!!.url.startsWith("magnet:?xt=urn:btih:$hashA"))
        assertFalse(cleaned.url.contains("javascript"))
        assertEquals(hashA, cleaned.infoHash)
    }

    @Test
    fun `giant digit runs and overflowing sizes parse to null instead of truncated values`() {
        assertNull(TorrentSiteParser.parseSizeBytes("999999999999 TB"))
        assertNull(TorrentSiteParser.parseSizeBytes("9".repeat(100) + " GB"))

        val html = """
            <html><body>
            <table><tbody>
              <tr>
                <td><a href="/torrent/9/">Giant Movie 2024 1080p</a></td>
                <td><span class="seed">${"9".repeat(100)}</span></td>
                <td><span class="leech">5</span></td>
                <td>${"9".repeat(100)} GB</td>
              </tr>
            </tbody></table>
            </body></html>
        """.trimIndent()

        val hits = TorrentSiteParser.parseSearchResults(
            Jsoup.parse(html, "$base/"),
            base,
            TorrentSiteConfig(),
        )
        assertEquals(1, hits.size)
        assertNull(hits[0].seeders)
        assertEquals(5, hits[0].leechers)
        assertNull(hits[0].sizeLabel)
        assertNull(hits[0].sizeBytes)
    }

    @Test
    fun `configured size fallback and titles are capped and deep nesting still parses`() {
        val longSize = "a".repeat(5000)
        val html = """
            <html><body>
              <div class="res">
                <a class="t" href="/x/1">${"A".repeat(5000)}</a>
                <span class="z">$longSize</span>
              </div>
            </body></html>
        """.trimIndent()
        val config = TorrentSiteConfig(rowSelector = ".res", sizeSelector = ".z")
        val hits = TorrentSiteParser.parseSearchResults(Jsoup.parse(html, "$base/"), base, config)
        assertEquals(1, hits.size)
        assertEquals(1024, hits[0].title.length)
        assertEquals(128, hits[0].sizeLabel?.length)

        val deep = "<html><body><table><tbody><tr><td>" + "<div>".repeat(2000) +
            "<a href=\"/deep/\">Deep Movie 2024</a>" + "</div>".repeat(2000) +
            "</td></tr></tbody></table></body></html>"
        val deepHits = TorrentSiteParser.parseSearchResults(
            Jsoup.parse(deep, "$base/"),
            base,
            TorrentSiteConfig(),
        )
        assertEquals(1, deepHits.size)
        assertEquals("Deep Movie 2024", deepHits[0].title)
        assertEquals("$base/deep/", deepHits[0].detailUrl)
    }

    @Test
    fun `same site helper folds credential and decimal ip tricks to the real host`() {
        assertTrue(TorrentSiteParser.isSameSiteUrl("https://www.example.com/x", "https://example.com/"))
        assertFalse(TorrentSiteParser.isSameSiteUrl("https://example.com@other.example/x", "https://example.com/"))
        assertFalse(TorrentSiteParser.isSameSiteUrl("https://example.com.other.example/x", "https://example.com/"))
        assertFalse(TorrentSiteParser.isSameSiteUrl("http://2130706433/x", "https://example.com/"))
    }

    @Test
    fun `custom entity declarations stay inert in html parsing`() {
        val html = "<!DOCTYPE html [ <!ENTITY xxe SYSTEM \"file:///etc/passwd\"> ]>" +
            "<html><body><a href=\"magnet:?xt=urn:btih:$hashA\">Magnet</a></body></html>"
        val magnet = TorrentSiteParser.parseDetailMagnet(
            Jsoup.parse(html, "$base/"),
            TorrentSiteConfig(),
        )
        assertEquals("magnet:?xt=urn:btih:$hashA", magnet)
    }

    @Test
    fun `config defaults are the generic patterns and scraper keeps public params`() {
        val config = TorrentSiteConfig()
        assertEquals("table tbody tr, .torrent-row, .result-row", config.rowSelector)
        assertNull(config.titleLinkSelector)
        assertNull(config.magnetLinkSelector)
        assertNull(config.seedersSelector)
        assertNull(config.leechersSelector)
        assertNull(config.sizeSelector)
        assertEquals("/search/{query}/1/", config.searchPath)

        val scraper = GenericTorrentSiteScraper(base, config, "Custom Index")
        assertEquals(base, scraper.baseUrl)
        assertEquals(config, scraper.config)
        assertEquals("Custom Index", scraper.sourceLabel)
    }
}
