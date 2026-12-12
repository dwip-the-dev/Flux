package com.dwip.flux

import com.dwip.flux.data.FourKhdhubSource
import com.dwip.flux.data.Hdhub4uSource
import com.dwip.flux.data.MediaItem
import com.dwip.flux.data.SourceId
import org.json.JSONObject
import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.URLDecoder

class HdhubHardeningTest {

    private fun item(id: String, title: String) =
        MediaItem(id = id, title = title, poster = null, source = SourceId.HDHUB4U)

    // ---- Poster extraction in parseCards ----

    @Test
    fun `parseCards resolves protocol-relative, data-src and placeholder fallbacks`() {
        val html = """
            <html><body>
              <figure><a href="/proto-relative-movie/"><img class="nx-poster" src="//cdn.example.com/posters/proto.jpg" alt="Proto Relative Movie"></a></figure>
              <figure><a href="/data-src-movie/"><img class="nx-poster" data-src="/wp-content/uploads/datasrc.jpg" alt="Data Src Movie"></a></figure>
              <figure><a href="/placeholder-fallback/"><img class="nx-poster" src="https://cdn.example.com/PLACEHOLDER.gif" data-src="https://cdn.example.com/posters/real.jpg" alt="Placeholder Fallback Movie"></a></figure>
              <figure><a href="/data-uri-lazy/"><img class="nx-poster" src="data:image/gif;base64,R0lGODlhAQABAAAAACw=" data-lazy-src="https://cdn.example.com/posters/lazy.jpg" data-original="https://cdn.example.com/posters/original-loses.jpg" alt="Data Uri Lazy Movie"></a></figure>
              <figure><a href="/blank-original/"><img class="nx-poster" src="https://cdn.example.com/blank.gif" data-original="https://cdn.example.com/posters/original.jpg" alt="Blank Original Movie"></a></figure>
              <figure><a href="/src-wins/"><img class="nx-poster" src="https://cdn.example.com/posters/src-wins.jpg" data-src="https://cdn.example.com/posters/data-loses.jpg" alt="Src Wins Movie"></a></figure>
              <figure><a href="/spinner-only/"><img class="nx-poster" src="https://cdn.example.com/assets/spinner-loader.gif" alt="Spinner Only Movie"></a></figure>
            </body></html>
        """.trimIndent()

        val base = "https://new17.hdhub4u.cl"
        val items = Hdhub4uSource.parseCards(Jsoup.parse(html, "$base/"), base)

        assertEquals(7, items.size)
        fun posterFor(slug: String) = items.single { it.id.contains(slug) }.poster

        // Protocol-relative src resolved against the https document base.
        assertEquals("https://cdn.example.com/posters/proto.jpg", posterFor("proto-relative"))
        // data-src only (relative) resolved against the document base.
        assertEquals("https://new17.hdhub4u.cl/wp-content/uploads/datasrc.jpg", posterFor("data-src-movie"))
        // placeholder src skipped (case-insensitive), data-src wins.
        assertEquals("https://cdn.example.com/posters/real.jpg", posterFor("placeholder-fallback"))
        // data: URI src skipped, data-lazy-src wins over data-original.
        assertEquals("https://cdn.example.com/posters/lazy.jpg", posterFor("data-uri-lazy"))
        // blank.gif src skipped, data-original wins.
        assertEquals("https://cdn.example.com/posters/original.jpg", posterFor("blank-original"))
        // A usable src wins over data-src.
        assertEquals("https://cdn.example.com/posters/src-wins.jpg", posterFor("src-wins"))
        // Only a loader/spinner placeholder -> no usable poster.
        assertNull(posterFor("spinner-only"))
    }

    // ---- isHomeRedirect ----

    @Test
    fun `isHomeRedirect empty results are treated as redirect`() {
        assertTrue(Hdhub4uSource.isHomeRedirect(emptyList(), setOf("https://h/1"), "pushpa"))
        assertTrue(Hdhub4uSource.isHomeRedirect(emptyList(), emptySet(), ""))
    }

    @Test
    fun `isHomeRedirect same first item but different rest is not a redirect`() {
        val results = listOf(
            item("https://h/1", "Alpha Movie"),
            item("https://h/2", "Beta Movie"),
            item("https://h/3", "Gamma Movie"),
            item("https://h/4", "Delta Movie"),
        )
        // Only the first id overlaps home (1 < max(2, 4/2)); the old
        // first-item-only check would have rejected this genuine result.
        assertFalse(Hdhub4uSource.isHomeRedirect(results, setOf("https://h/1", "https://h/99"), "zebra"))
        // A single result that is also home's first item is likewise accepted.
        assertFalse(
            Hdhub4uSource.isHomeRedirect(results.take(1), setOf("https://h/1"), "zebra"),
        )
    }

    @Test
    fun `isHomeRedirect majority overlap is a redirect`() {
        val results = listOf(
            item("https://h/1", "Alpha Movie"),
            item("https://h/2", "Beta Movie"),
            item("https://h/3", "Gamma Movie"),
            item("https://h/4", "Delta Movie"),
        )
        // 3 of 4 in home, no title matches the query -> homepage listing.
        assertTrue(
            Hdhub4uSource.isHomeRedirect(
                results,
                setOf("https://h/1", "https://h/2", "https://h/3"),
                "zebra",
            ),
        )
        // No overlap at all -> not a redirect.
        assertFalse(Hdhub4uSource.isHomeRedirect(results, setOf("https://h/99"), "zebra"))
    }

    @Test
    fun `isHomeRedirect overlap explained by query when every title matches a query token`() {
        val homeIds = setOf("https://h/1", "https://h/2", "https://h/3", "https://h/4")
        val allMatch = listOf(
            item("https://h/1", "Pushpa Alpha"),
            item("https://h/2", "Pushpa Beta"),
            item("https://h/3", "The Pushpa Gamma"),
            item("https://h/4", "Pushpa Delta"),
        )
        // Full overlap, but every title contains the >2-char token "pushpa".
        assertFalse(Hdhub4uSource.isHomeRedirect(allMatch, homeIds, "pushpa"))
        // Only some titles match -> the exception does not apply.
        val someMatch = listOf(
            item("https://h/1", "Pushpa Alpha"),
            item("https://h/2", "Pushpa Beta"),
            item("https://h/3", "Gamma Movie"),
            item("https://h/4", "Delta Movie"),
        )
        assertTrue(Hdhub4uSource.isHomeRedirect(someMatch, homeIds, "pushpa"))
        // Query with no token longer than 2 chars: exception cannot apply.
        assertTrue(Hdhub4uSource.isHomeRedirect(allMatch, homeIds, "a to"))
    }

    @Test
    fun `isHomeRedirect threshold is max of 2 and half the results`() {
        val results = (1..5).map { item("https://h/$it", "Movie Number $it") }
        // size 5 -> threshold max(2, 2) = 2; exactly 2 overlapping, titles
        // do not match "zebra" -> redirect.
        assertTrue(Hdhub4uSource.isHomeRedirect(results, setOf("https://h/1", "https://h/2"), "zebra"))
        // 1 overlapping -> below threshold.
        assertFalse(Hdhub4uSource.isHomeRedirect(results, setOf("https://h/1"), "zebra"))
    }

    // ---- Search query / body escaping ----

    @Test
    fun `buildSearchUrl percent-encodes backslash and quote in the query`() {
        val hostile = "Back\\Slash \"Quoted\" &page=99"
        val url = Hdhub4uSource.buildSearchUrl(
            "https://search.example/collections/post/documents/search",
            hostile,
        )
        assertFalse(url.contains("\\"))
        assertFalse(url.contains("\""))
        assertTrue(url.contains("%5C"))
        assertTrue(url.contains("%22"))
        // The q value round-trips to the original hostile query.
        val encodedQ = url.substringAfter("?q=").substringBefore("&")
        assertEquals(hostile, URLDecoder.decode(encodedQ, "UTF-8"))
        // No injected second page parameter; the real one is intact.
        assertEquals(1, url.split("&page=").size - 1)
        assertTrue(url.endsWith("&limit=40&highlight_fields=none&use_cache=true&page=1"))
    }

    @Test
    fun `buildSearchJsonBody escapes backslash and quote via JSONObject`() {
        val hostile = "Back\\Slash \"Quoted\" &page=99"
        val body = Hdhub4uSource.buildSearchJsonBody(hostile)
        assertTrue(body.contains("\\\""))
        assertTrue(body.contains("\\\\"))
        assertEquals(hostile, JSONObject(body).optString("q"))
    }

    @Test
    fun `escapeJsonString escapes backslash before quote`() {
        assertEquals("a\\\"b\\\\c", Hdhub4uSource.escapeJsonString("a\"b\\c"))
        assertEquals("Pushpa 2", Hdhub4uSource.escapeJsonString("Pushpa 2"))
    }

    // ---- parseSearchJson malformed hits ----

    @Test
    fun `parseSearchJson skips a non-object hit instead of truncating the rest`() {
        val json = """
            {
              "hits": [
                {"document": {"permalink": "https://new2.hdhub4u.free/alpha-2024/", "post_title": "Alpha (2024) 1080p"}},
                "junk",
                {"document": {"permalink": "https://new2.hdhub4u.free/beta-2024/", "post_title": "Beta (2024) 720p"}}
              ]
            }
        """.trimIndent()

        val items = Hdhub4uSource.parseSearchJson(json, "https://new17.hdhub4u.cl")

        // getJSONObject would throw on "junk" and the outer runCatching would
        // silently drop Beta; optJSONObject skips only the junk hit.
        assertEquals(2, items.size)
        assertEquals("Alpha (2024) 1080p", items[0].title)
        assertEquals("Beta (2024) 720p", items[1].title)
    }

    // ---- findForMeta title/episode matching (Hdhub4u + FourKhdhub) ----

    @Test
    fun `titleMatchesQuery short titles require a whole-phrase match`() {
        // No >2-char words: the old `all {}` on the empty list matched anything.
        assertTrue(Hdhub4uSource.titleMatchesQuery("Up (2009)", "Up", "Up"))
        assertFalse(Hdhub4uSource.titleMatchesQuery("Super Mario Bros (2023)", "Up", "Up"))
        assertTrue(FourKhdhubSource.titleMatchesQuery("It (2017)", "It", "It"))
        assertFalse(FourKhdhubSource.titleMatchesQuery("Winter Storm (2020)", "It", "It"))
        // Normal titles keep the substring/long-word behaviour.
        assertTrue(Hdhub4uSource.titleMatchesQuery("Pushpa 2 (2024)", "Pushpa 2", "Pushpa 2"))
        assertTrue(FourKhdhubSource.titleMatchesQuery("Alpha Movie (2024)", "Alpha Movie", "Alpha Movie"))
        assertFalse(FourKhdhubSource.titleMatchesQuery("Beta Film (2024)", "Alpha Movie", "Alpha Movie"))
    }

    @Test
    fun `hdhub episodeFileMatches gates on explicit Season labels`() {
        // parseDetail prefixes the season heading, so this label carries its
        // season in words: S02E05 must not be handed the Season 1 file.
        assertFalse(Hdhub4uSource.episodeFileMatches("Season 1 · Episode 5 Download", season = 2, episode = 5))
        assertTrue(Hdhub4uSource.episodeFileMatches("Season 1 · Episode 5 Download", season = 1, episode = 5))
        assertTrue(Hdhub4uSource.episodeFileMatches("Season 1 · Episode 5 Download", season = null, episode = 5))
        // SxxExx labels still require both numbers.
        assertFalse(Hdhub4uSource.episodeFileMatches("Show S01E05 1080p", season = 2, episode = 5))
        assertTrue(Hdhub4uSource.episodeFileMatches("Show S01E05 1080p", season = 1, episode = 5))
        // Unmarked season: episode marker alone decides (existing design).
        assertTrue(Hdhub4uSource.episodeFileMatches("E05 Download", season = 2, episode = 5))
        // No/wrong episode marker never matches.
        assertFalse(Hdhub4uSource.episodeFileMatches("Episode 15", season = 1, episode = 5))
        assertFalse(Hdhub4uSource.episodeFileMatches("720p WEB-DL", season = 1, episode = 5))
    }

    @Test
    fun `4khdhub episodeFileMatches accepts spaced episode markers and gates season`() {
        // The old pattern had no \s* between marker and number, so the spaced
        // forms a badge can carry never matched.
        assertTrue(FourKhdhubSource.episodeFileMatches("Episode 5 · 1080p", season = 2, episode = 5))
        assertTrue(FourKhdhubSource.episodeFileMatches("EP 05 · 720p", season = null, episode = 5))
        assertTrue(FourKhdhubSource.episodeFileMatches("E05 1080p", season = 1, episode = 5))
        assertFalse(FourKhdhubSource.episodeFileMatches("Episode 15", season = 1, episode = 5))
        // An explicit wrong season in words must no longer slip past via the
        // old "no Sxx token present" bypass.
        assertFalse(FourKhdhubSource.episodeFileMatches("Season 1 Episode 5 · 1080p", season = 2, episode = 5))
        assertTrue(FourKhdhubSource.episodeFileMatches("Season 1 Episode 5 · 1080p", season = 1, episode = 5))
        assertFalse(FourKhdhubSource.episodeFileMatches("S01E05 1080p", season = 2, episode = 5))
        assertTrue(FourKhdhubSource.episodeFileMatches("S02E05 1080p", season = 2, episode = 5))
        assertFalse(FourKhdhubSource.episodeFileMatches("1080p WEB-DL", season = 1, episode = 5))
    }

    @Test
    fun `4khdhub parseDetail prefixes ancestor season onto episode badges`() {
        // Live shape: individual-episode badges ("Episode-01") carry no season;
        // the season lives on the ancestor .episode-item ("S05"). Without the
        // prefix, findForMeta's episode-only fallback accepted S01E01 when
        // S05E01 was requested.
        val html = """
            <html><body>
              <h1>Breaking Bad</h1>
              <div class="season-item episode-item">
                <div class="episode-header">
                  <div class="episode-number">S05</div>
                  <div class="episode-info"><h3 class="episode-title">S05 1080p BluRay H265</h3></div>
                </div>
                <div class="download-item episode-download-item">
                  <div class="episode-file-title">Breaking.Bad.S05E01.1080p.BluRay.x264</div>
                  <div class="episode-file-info"><span class="badge-psa">Episode-01</span><span class="badge-size">1.65 GB</span></div>
                  <div class="episode-links"><a href="https://hubcloud.one/file-s05e01" target="_blank">HubCloud</a></div>
                </div>
              </div>
              <div class="season-item episode-item">
                <div class="episode-header">
                  <div class="episode-number">S01</div>
                  <div class="episode-info"><h3 class="episode-title">S01 1080p BluRay H264</h3></div>
                </div>
                <div class="download-item episode-download-item">
                  <div class="episode-file-title">Breaking.Bad.S01E01.1080p.BluRay.x264</div>
                  <div class="episode-file-info"><span class="badge-psa">Episode-01</span><span class="badge-size">1.40 GB</span></div>
                  <div class="episode-links"><a href="https://hubcloud.one/file-s01e01" target="_blank">HubCloud</a></div>
                </div>
              </div>
            </body></html>
        """.trimIndent()

        val detail = FourKhdhubSource.parseDetail(
            Jsoup.parse(html, "https://4khdhub.one/"),
            item("https://4khdhub.one/breaking-bad-series-1385/", "Breaking Bad"),
        )
        assertEquals(2, detail.files.size)
        val s05 = detail.files.first { it.url.contains("s05e01") }
        val s01 = detail.files.first { it.url.contains("s01e01") }
        assertTrue(s05.label.startsWith("S05"))
        assertTrue(s01.label.startsWith("S01"))
        // The gate that matters: requested S05E01 must reject the S01 file.
        assertTrue(FourKhdhubSource.episodeFileMatches(s05.label, season = 5, episode = 1))
        assertFalse(FourKhdhubSource.episodeFileMatches(s01.label, season = 5, episode = 1))
        assertTrue(FourKhdhubSource.episodeFileMatches(s01.label, season = 1, episode = 1))
    }

    // ---- Mirror base() failure-cache retry ----

    @Test
    fun `failure caches expire after ten minutes, success caches never do`() {
        val retryMs = 10 * 60 * 1000L
        val t0 = 1_000_000L
        val checks = listOf(
            Hdhub4uSource::failureCacheExpired,
            FourKhdhubSource::failureCacheExpired,
        )
        for (expired in checks) {
            assertFalse(expired(0L, t0 + retryMs * 10))
            assertFalse(expired(t0, t0))
            assertFalse(expired(t0, t0 + retryMs - 1))
            assertTrue(expired(t0, t0 + retryMs))
            assertFalse(expired(t0, t0 - 1))
        }
    }

    // ---- FourKhdhub base/card hardening ----

    @Test
    fun `4khdhub isCloudflareChallenge detects interstitials only`() {
        assertTrue(FourKhdhubSource.isCloudflareChallenge("<html><head><title>Just a moment...</title></head>"))
        assertTrue(FourKhdhubSource.isCloudflareChallenge("<title>Attention Required! | Cloudflare</title>"))
        assertFalse(FourKhdhubSource.isCloudflareChallenge("<html><body><a class=\"movie-card\">Real Listing</a></body></html>"))
        assertFalse(FourKhdhubSource.isCloudflareChallenge(""))
    }

    @Test
    fun `4khdhub parseCards title-less first card does not poison dedup`() {
        val html = """
            <html><body>
              <a href="/dup-movie/" class="movie-card">
                <img src="https://img.example/untitled.jpg" />
              </a>
              <a href="/dup-movie/" class="movie-card">
                <h3 class="movie-card-title">Dup Movie</h3>
                <img src="https://img.example/dup.jpg" alt="Dup Movie" />
              </a>
            </body></html>
        """.trimIndent()

        val items = FourKhdhubSource.parseCards(Jsoup.parse(html, "https://4khdhub.one/"))

        // Dedup ran before the title check, so the untitled first card used
        // to block the titled duplicate for the same href entirely.
        assertEquals(1, items.size)
        assertEquals("Dup Movie", items[0].title)
    }
}
