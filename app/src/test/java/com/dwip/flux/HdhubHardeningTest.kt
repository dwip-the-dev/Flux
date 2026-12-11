package com.dwip.flux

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
}
