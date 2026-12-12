package com.dwip.flux

import com.dwip.flux.data.ArchiveOrgSource
import com.dwip.flux.data.CinemetaSource
import com.dwip.flux.data.FourKhdhubSource
import com.dwip.flux.data.Hdhub4uSource
import com.dwip.flux.data.KnabenSource
import com.dwip.flux.data.MediaItem
import com.dwip.flux.data.PeerTubeSource
import com.dwip.flux.data.PublicDomainReviewSource
import com.dwip.flux.data.SourceId
import com.dwip.flux.data.SubdlSubsSource
import com.dwip.flux.data.TmdbSource
import com.dwip.flux.data.TorrentSiteConfig
import com.dwip.flux.data.TorrentSiteParser
import com.dwip.flux.data.WikimediaCommonsSource
import com.dwip.flux.data.WpSiteConfig
import com.dwip.flux.data.WpSiteParser
import com.dwip.flux.data.YtsSource
import kotlinx.coroutines.runBlocking
import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Adversarial-input bounds for the source parsers: huge JSON arrays,
 * megabyte-long digit runs, unclosed tags, giant whitespace runs and
 * deeply nested ACF values must terminate quickly with bounded output
 * instead of hanging (quadratic regex / unbounded loops) or crashing.
 * Completion of these tests is itself the regression signal — several
 * inputs took seconds-to-timeout before the caps.
 */
class SourceAdversarialInputTest {

    // -- Wikimedia tag strip (was `<[^>]+>` regex) --------------------------

    @Test
    fun `wikimedia strip handles unclosed and empty tags like the old regex`() {
        assertEquals(
            "Big Buck Bunny & friends.",
            WikimediaCommonsSource.stripHtmlToPlainText("<p>Big <b>Buck</b> Bunny &amp; friends.</p>"),
        )
        assertEquals(
            "Wild <nature> \"film\"",
            WikimediaCommonsSource.stripHtmlToPlainText("<div>Wild &lt;nature&gt; &quot;film&quot;</div>"),
        )
        // "<>" is not a tag match (regex needed 1+ chars): stays literal.
        assertEquals("a <> b", WikimediaCommonsSource.stripHtmlToPlainText("a <> b"))
        // Nested "<" inside a tag: tag runs to the first ">".
        assertEquals("x > y", WikimediaCommonsSource.stripHtmlToPlainText("x <a <b> > y"))
    }

    @Test
    fun `wikimedia strip survives repeated unclosed tag segments`() {
        val hostile = "<" + "a".repeat(1000) + "<" + "b".repeat(1000) + " tail"
        val out = WikimediaCommonsSource.stripHtmlToPlainText(hostile)
        assertNotNull(out)
        assertTrue(out!!.contains("tail"))
    }

    @Test
    fun `wikimedia search caps pages from a huge pages object`() {
        val json = buildString {
            append("{\"query\":{\"pages\":{")
            for (i in 1..3_000) {
                if (i > 1) append(',')
                append("\"$i\":{\"title\":\"File:V$i.webm\",\"index\":$i,")
                append("\"imageinfo\":[{\"url\":\"https://upload.example/v$i.webm\",")
                append("\"mime\":\"video/webm\",\"thumburl\":\"https://upload.example/t$i.jpg\"}]}")
            }
            append("}}}")
        }
        assertEquals(1000, WikimediaCommonsSource.parseSearchJson(json).size)
    }

    // -- Episode regexes (were quadratic on long whitespace runs) ----------

    @Test
    fun `episode matching is linear on a giant whitespace run`() {
        val hostile = "ep" + " ".repeat(200_000)
        assertFalse(FourKhdhubSource.episodeFileMatches(hostile, season = null, episode = 5))
        assertFalse(Hdhub4uSource.episodeFileMatches(hostile, season = null, episode = 5))
    }

    @Test
    fun `episode matching still accepts the spaced and dashed shapes`() {
        assertTrue(FourKhdhubSource.episodeFileMatches("Episode 5 · 1080p", 1, 5))
        assertTrue(FourKhdhubSource.episodeFileMatches("EP 05 · 720p", null, 5))
        assertTrue(FourKhdhubSource.episodeFileMatches("ep-5 720p", null, 5))
        assertTrue(FourKhdhubSource.episodeFileMatches("ep - 5 720p", null, 5))
        assertTrue(Hdhub4uSource.episodeFileMatches("EP 05 · 720p", null, 5))
        assertTrue(Hdhub4uSource.episodeFileMatches("ep - 5 720p", null, 5))
        assertFalse(Hdhub4uSource.episodeFileMatches("Episode 15", null, 5))
    }

    // -- Knaben (count regex was quadratic on digit runs) ------------------

    @Test
    fun `knaben detail survives a huge digit run in the overview`() {
        val item = MediaItem(
            id = "magnet:?xt=urn:btih:224BF45881252643DFC2E71ABC7B2660A21C68C4",
            title = "Alpha 2024 1080p",
            poster = null,
            source = SourceId.KNABEN,
            overview = "9".repeat(200_000),
        )
        val detail = runBlocking { KnabenSource.detail(item) }
        assertEquals(1, detail.files.size)
        assertNull(detail.files[0].seeders)
        assertNull(detail.files[0].leechers)
    }

    @Test
    fun `knaben detail still reads normal seed and leecher counts`() {
        val item = MediaItem(
            id = "magnet:?xt=urn:btih:224BF45881252643DFC2E71ABC7B2660A21C68C4",
            title = "Alpha 2024 1080p",
            poster = null,
            source = SourceId.KNABEN,
            overview = "700 MB · 42 seeds · 7 leechers · 1337x",
        )
        val detail = runBlocking { KnabenSource.detail(item) }
        assertEquals(42, detail.files[0].seeders)
        assertEquals(7, detail.files[0].leechers)
    }

    @Test
    fun `knaben hits are capped`() {
        val json = buildString {
            append("{\"hits\":[")
            for (i in 1..3_000) {
                if (i > 1) append(',')
                append("{\"id\":\"h$i\",\"title\":\"Film $i 2024\"}")
            }
            append("]}")
        }
        assertEquals(1000, KnabenSource.parseHitsJson(json).size)
    }

    // -- Generic torrent scraper -------------------------------------------

    @Test
    fun `torrent size parsing survives a huge digit run`() {
        // Overlong digit runs are rejected as "unknown size" (null), never
        // truncated into a plausible-looking count or saturated to
        // Long.MAX_VALUE; the scan cap also bounds the work.
        assertNull(TorrentSiteParser.parseSizeBytes("9".repeat(100_000) + " GB"))
        assertEquals(1_503_238_553L, TorrentSiteParser.parseSizeBytes("1.4 GB"))
    }

    @Test
    fun `torrent search caps rows and rejects overflow seed counts`() {
        val rows = buildString {
            append("<html><body><table><tbody>")
            append("<tr><td><a href=\"/t/1\">Alpha 2024 1080p</a></td>")
            append("<td class=\"seeders\">42</td><td>700 MB</td></tr>")
            append("<tr><td><a href=\"/t/2\">Beta 2024 1080p</a></td>")
            append("<td class=\"seeders\">").append("9".repeat(50_000)).append("</td><td>700 MB</td></tr>")
            for (i in 3..3_000) {
                append("<tr><td><a href=\"/t/$i\">Film $i 2024</a></td><td>1</td><td>700 MB</td></tr>")
            }
            append("</tbody></table></body></html>")
        }
        val doc = Jsoup.parse(rows, "https://index.example/")
        val hits = TorrentSiteParser.parseSearchResults(doc, "https://index.example/", TorrentSiteConfig())
        assertEquals(1000, hits.size)
        assertEquals(42, hits[0].seeders)
        assertNull(hits[1].seeders)
    }

    // -- Cinemeta / TMDB trailer dedupe was O(n^2) --------------------------

    @Test
    fun `cinemeta catalog and tmdb trailers are capped and deduped`() {
        val metas = buildString {
            append("{\"metas\":[")
            for (i in 1..3_000) {
                if (i > 1) append(',')
                append("{\"id\":\"tt1234567\",\"name\":\"Film $i\",\"type\":\"movie\"}")
            }
            append("]}")
        }
        assertEquals(1000, CinemetaSource.parseCatalogJson(metas, com.dwip.flux.data.MediaKind.MOVIE).size)

        val videos = buildString {
            append("{\"id\":1,\"title\":\"Film\",\"videos\":{\"results\":[")
            for (i in 1..3_000) {
                if (i > 1) append(',')
                append("{\"type\":\"Trailer\",\"site\":\"YouTube\",\"key\":\"sameKey\",\"name\":\"T\"}")
            }
            append("]}}")
        }
        val fallback = MediaItem(id = "tmdb:1", title = "Film", poster = null, source = SourceId.TMDB)
        val detail = TmdbSource.parseDetailsJson(videos, fallback)
        assertEquals(1, detail.trailers.size)
    }

    // -- Archive.org ---------------------------------------------------------

    @Test
    fun `archive search is capped and joined fields are bounded`() {
        val docs = buildString {
            append("{\"response\":{\"docs\":[")
            for (i in 1..3_000) {
                if (i > 1) append(',')
                append("{\"identifier\":\"id$i\",\"title\":\"Title $i\"}")
            }
            append("]}}")
        }
        assertEquals(1000, ArchiveOrgSource.parseSearchJson(docs).size)

        val longDesc = (1..500).joinToString(",") { "\"" + "x".repeat(100) + "\"" }
        val meta = "{\"metadata\":{\"identifier\":\"x\",\"title\":\"T\",\"description\":[$longDesc]}," +
            "\"files\":[]}"
        val fallback = MediaItem(id = "x", title = "T", poster = null, source = SourceId.ARCHIVE_ORG)
        val detail = ArchiveOrgSource.parseMetadataJson(meta, fallback)
        assertTrue(detail.synopsis!!.length <= 8192)
    }

    @Test
    fun `archive file sizes tolerate separators and reject huge digit runs`() {
        val json = "{\"metadata\":{\"identifier\":\"x\",\"title\":\"T\"}," +
            "\"files\":[" +
            "{\"name\":\"a.mp4\",\"size\":\"1,073,741,824\"}," +
            "{\"name\":\"b.mp4\",\"size\":\"" + "9".repeat(100_000) + "\"}," +
            "{\"name\":\"c.mp4\",\"size\":\"1_048_576\"}]}"
        val fallback = MediaItem(id = "x", title = "T", poster = null, source = SourceId.ARCHIVE_ORG)
        val detail = ArchiveOrgSource.parseMetadataJson(json, fallback)
        assertEquals(3, detail.files.size)
        assertEquals("1.00 GB", detail.files[0].size)
        assertNull(detail.files[1].size)
        assertEquals("1 MB", detail.files[2].size)
    }

    // -- Public Domain Review ------------------------------------------------

    @Test
    fun `pdr stripHtml bounds huge fragments`() {
        val out = PublicDomainReviewSource.stripHtml("<p>" + "word ".repeat(50_000) + "</p>")
        assertTrue(out.length <= 65_536)
        assertTrue(out.startsWith("word"))
    }

    @Test
    fun `pdr acf poster nesting is depth capped but shallow values work`() {
        val fallback = MediaItem(id = "7", title = "Film", poster = null, source = SourceId.PDREVIEW)
        val shallow = "{\"id\":7,\"title\":{\"rendered\":\"Film (2020)\"}," +
            "\"acf\":{\"poster\":[\"https://example.org/p.jpg\"]}}"
        assertEquals(
            "https://example.org/p.jpg",
            PublicDomainReviewSource.parsePostDetailJson(shallow, fallback).item.poster,
        )

        val deepValue = "[".repeat(100) + "\"https://example.org/p.jpg\"" + "]".repeat(100)
        val deep = "{\"id\":7,\"title\":{\"rendered\":\"Film (2020)\"}," +
            "\"acf\":{\"poster\":$deepValue}}"
        assertNull(PublicDomainReviewSource.parsePostDetailJson(deep, fallback).item.poster)
    }

    // -- PeerTube / SubDL / YTS caps -----------------------------------------

    @Test
    fun `peertube list is capped and digit extraction is bounded`() {
        val json = buildString {
            append("{\"data\":[")
            for (i in 1..3_000) {
                if (i > 1) append(',')
                append("{\"uuid\":\"u$i\",\"name\":\"Video $i\"}")
            }
            append("]}")
        }
        assertEquals(1000, PeerTubeSource.parseVideoListJson(json, "https://peertube.example").size)
        assertNull(PeerTubeSource.resolutionLabelToQuality("9".repeat(100_000)))
        assertEquals("1080p", PeerTubeSource.resolutionLabelToQuality("1080p"))
    }

    @Test
    fun `subdl and yts lists are capped`() {
        val subs = buildString {
            append("{\"status\":true,\"subtitles\":[")
            for (i in 1..3_000) {
                if (i > 1) append(',')
                append("{\"language\":\"en\",\"n_id\":\"n$i\",\"url\":\"/subtitle/$i/f.srt\"}")
            }
            append("]}")
        }
        assertEquals(1000, SubdlSubsSource.parseSubtitlesJson(subs).size)

        val movies = buildString {
            append("{\"data\":{\"movies\":[")
            for (i in 1..3_000) {
                if (i > 1) append(',')
                append("{\"id\":$i,\"title\":\"Film $i\"}")
            }
            append("]}}")
        }
        assertEquals(1000, YtsSource.parseListJson(movies).size)
    }

    // -- WordPress cards cap ---------------------------------------------------

    @Test
    fun `wordpress card scanning is capped`() {
        val html = buildString {
            append("<html><body>")
            for (i in 1..3_000) {
                append("<article><a href=\"https://site.example/p$i/\">")
                append("<img src=\"https://site.example/p$i.jpg\" alt=\"Title $i\"></a></article>")
            }
            append("</body></html>")
        }
        val doc = Jsoup.parse(html, "https://site.example/")
        val items = WpSiteParser.parseCards(doc, "https://site.example/", WpSiteConfig(), SourceId.GENERIC_WP)
        assertTrue(items.size <= 2000)
        assertEquals(2000, items.size)
    }

    // -- Challenge probes on huge bodies ---------------------------------------

    @Test
    fun `challenge checks find markers in huge bodies without copying them`() {
        val body = "<html><head><title>Just a moment..." + "a".repeat(1_000_000)
        assertTrue(KnabenSource.isChallenge(body))
        assertTrue(YtsSource.isChallenge(body))
        assertTrue(WpSiteParser.isChallengePage(body))
        assertFalse(KnabenSource.isChallenge("<html>normal listing</html>"))
        assertFalse(YtsSource.isChallenge(""))
    }
}
