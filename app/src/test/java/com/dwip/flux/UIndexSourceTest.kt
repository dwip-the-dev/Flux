package com.dwip.flux

import com.dwip.flux.data.MediaKind
import com.dwip.flux.data.SourceId
import com.dwip.flux.data.Sources
import com.dwip.flux.data.UIndexSource
import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UIndexSourceTest {

    private val base = "https://uindex.org"
    private val hashA = "0123456789abcdef0123456789abcdef01234567"
    private val hashB = "fedcba9876543210fedcba9876543210fedcba98"

    private fun row(rank: Int, hash: String, title: String, detailsId: Int,
                    size: String, seeds: String, leeches: String) = """
        <tr>
          <td class="c-rank">$rank</td>
          <td class="c-name"><div class="uk-name">
            <a class="uk-mag" href="magnet:?xt=urn:btih:$hash&dn=$title" title="Download with the magnet link">icon</a>
            <a class="uk-link" href="/details.php?id=$detailsId">$title</a>
          </div></td>
          <td class="c-size">$size</td>
          <td class="c-age">1 d</td>
          <td class="c-seed"><span class="uk-s">$seeds</span></td>
          <td class="c-leech"><span class="uk-l">$leeches</span></td>
        </tr>
    """.trimIndent()

    private val html = """
        <html><body>
        <table class="uk-table"><tbody>
          ${row(1, hashA, "Alpha Movie 2024 1080p BluRay", 111, "1.43 GB", "3,866", "601")}
          ${row(2, hashB, "Beta Show S01E02 720p WEB-DL", 222, "700 MB", "42", "7")}
        </tbody></table>
        <table class="uk-table"><tbody>
          ${row(1, hashA, "Other Category Movie 2024 720p", 333, "900 MB", "5", "1")}
        </tbody></table>
        </body></html>
    """.trimIndent()

    @Test
    fun `listing fixture parses all tables, magnet becomes the id`() {
        val items = UIndexSource.parseListing(Jsoup.parse(html, base), base)

        assertEquals(3, items.size)

        val alpha = items[0]
        assertTrue(alpha.id.startsWith("magnet:?xt=urn:btih:$hashA"))
        assertEquals("Alpha Movie 2024 1080p BluRay", alpha.title)
        assertEquals(SourceId.UINDEX, alpha.source)
        assertEquals("2024", alpha.year)
        assertEquals("1080p", alpha.quality)
        assertEquals(MediaKind.UNKNOWN, alpha.kind)
        assertEquals("1.43 GB · 3866 seeds · 601 leechers", alpha.overview)

        val beta = items[1]
        assertEquals(MediaKind.SERIES, beta.kind)
        assertEquals("720p", beta.quality)
        assertEquals("700 MB · 42 seeds · 7 leechers", beta.overview)
    }

    @Test
    fun `home listing keeps only the first table`() {
        val items = UIndexSource.parseHomeListing(Jsoup.parse(html, base), base)

        assertEquals(2, items.size)
        assertTrue(items.none { it.title.contains("Other Category") })
        assertEquals("Alpha Movie 2024 1080p BluRay", items[0].title)
    }

    @Test
    fun `detail magnet and description fixtures parse`() {
        val doc = Jsoup.parse(
            """
            <html><body>
              <div class="uk-desc">A film about things.</div>
              <a href="magnet:?xt=urn:btih:$hashA&dn=Alpha">Magnet</a>
            </body></html>
            """.trimIndent(),
            base,
        )

        assertTrue(
            UIndexSource.parseDetailMagnet(doc).orEmpty()
                .startsWith("magnet:?xt=urn:btih:$hashA")
        )
        assertEquals("A film about things.", UIndexSource.parseDetailDescription(doc))
    }

    @Test
    fun `url builder encodes the search term`() {
        assertEquals(
            "https://uindex.org/search.php?search=Alpha%20Movie",
            UIndexSource.buildSearchUrl("https://uindex.org/", "Alpha Movie"),
        )
    }

    @Test
    fun `malformed pages parse to empty and challenge detection works`() {
        assertTrue(UIndexSource.parseListing(Jsoup.parse("", base), base).isEmpty())
        assertTrue(UIndexSource.parseHomeListing(Jsoup.parse("", base), base).isEmpty())
        assertTrue(
            UIndexSource.parseListing(
                Jsoup.parse("<html><body>no tables</body></html>", base),
                base,
            ).isEmpty()
        )
        assertTrue(UIndexSource.isChallenge("<html><head><title>Just a moment...</title></head>"))
        assertFalse(UIndexSource.isChallenge("<html>normal listing</html>"))
        assertFalse(UIndexSource.isChallenge(""))
    }

    @Test
    fun `source is registered and id round-trips`() {
        assertEquals(SourceId.UINDEX, SourceId.from("uindex"))
        assertEquals(SourceId.UINDEX, Sources.by(SourceId.UINDEX).id)
        assertEquals(UIndexSource, Sources.by(SourceId.UINDEX))
    }
}
