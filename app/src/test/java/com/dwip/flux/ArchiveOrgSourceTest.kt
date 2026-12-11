package com.dwip.flux

import com.dwip.flux.data.ArchiveOrgSource
import com.dwip.flux.data.MediaItem
import com.dwip.flux.data.MediaKind
import com.dwip.flux.data.SourceId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.URLDecoder

class ArchiveOrgSourceTest {

    private fun fallback() = MediaItem(
        id = "night_of_the_living_dead",
        title = "Old Title",
        poster = null,
        source = SourceId.ARCHIVE_ORG,
        year = "1968",
        kind = MediaKind.MOVIE,
        overview = "Fallback overview",
    )

    @Test
    fun `search fixture parses docs, maps kinds and skips doc without identifier`() {
        val json = """
            {
              "response": {
                "numFound": 4,
                "docs": [
                  {
                    "identifier": "night_of_the_living_dead",
                    "title": "Night of the Living Dead",
                    "mediatype": "movies",
                    "year": "1968",
                    "creator": "George A. Romero",
                    "description": "A stranded group fights for survival."
                  },
                  {
                    "identifier": "bbb",
                    "title": "Big Buck Bunny",
                    "mediatype": "shorts",
                    "year": 2008
                  },
                  {
                    "title": "Junk without identifier",
                    "mediatype": "movies",
                    "year": "2020"
                  },
                  {
                    "identifier": "some_tv_show",
                    "title": "Some TV Show",
                    "mediatype": "television",
                    "year": "1970"
                  }
                ]
              }
            }
        """.trimIndent()

        val items = ArchiveOrgSource.parseSearchJson(json)

        assertEquals(3, items.size)

        val movie = items[0]
        assertEquals("night_of_the_living_dead", movie.id)
        assertEquals("Night of the Living Dead", movie.title)
        assertEquals(MediaKind.MOVIE, movie.kind)
        assertEquals("movies", movie.rawType)
        assertEquals("1968", movie.year)
        assertEquals("https://archive.org/services/img/night_of_the_living_dead", movie.poster)
        assertEquals(SourceId.ARCHIVE_ORG, movie.source)
        assertEquals("A stranded group fights for survival.", movie.overview)

        val short = items[1]
        assertEquals("bbb", short.id)
        assertEquals(MediaKind.MOVIE, short.kind)
        assertEquals("2008", short.year) // numeric year on the wire

        val series = items[2]
        assertEquals("some_tv_show", series.id)
        assertEquals(MediaKind.SERIES, series.kind)
        assertEquals("1970", series.year)
    }

    @Test
    fun `metadata fixture keeps only video files with formatted sizes and encoded urls`() {
        val json = """
            {
              "metadata": {
                "title": "Night of the Living Dead",
                "description": "A stranded group fights for survival.",
                "creator": "George A. Romero",
                "date": "1968-11-01",
                "mediatype": "movies"
              },
              "files": [
                { "name": "Night of the Living Dead 1080p.mp4", "format": "h.264", "size": "1073741824" },
                { "name": "night_of_living_dead.mkv", "format": "Matroska", "size": "536870912" },
                { "name": "__ia_thumb.jpg", "format": "Thumbnail", "size": "12345" },
                { "name": "night_files.xml", "format": "Metadata", "size": "999" },
                { "name": "notes.txt", "format": "Text", "size": "123" },
                { "name": "sneaky__thumb.mp4", "format": "h.264", "size": "1024" },
                { "name": "UPPER.WEBM", "format": "WebM", "size": "1048576" }
              ]
            }
        """.trimIndent()

        val detail = ArchiveOrgSource.parseMetadataJson(json, fallback())

        assertEquals("Night of the Living Dead", detail.item.title)
        assertEquals("1968", detail.item.year) // year extracted from date
        assertEquals(MediaKind.MOVIE, detail.item.kind)
        assertEquals("movies", detail.item.rawType)
        assertEquals(
            "https://archive.org/services/img/night_of_the_living_dead",
            detail.item.poster,
        )
        assertEquals(detail.item.poster, detail.backdrop)
        assertTrue(detail.synopsis.orEmpty().contains("A stranded group fights for survival."))
        assertTrue(detail.synopsis.orEmpty().contains("Creator: George A. Romero"))

        // Only the three real videos survive: thumb/jpg, xml and txt are
        // dropped by extension, sneaky__thumb.mp4 by the __thumb guard.
        assertEquals(3, detail.files.size)

        val mp4 = detail.files[0]
        assertEquals("Night of the Living Dead 1080p.mp4", mp4.label)
        assertEquals(
            "https://archive.org/download/night_of_the_living_dead/" +
                "Night%20of%20the%20Living%20Dead%201080p.mp4",
            mp4.url,
        )
        assertEquals(mp4.url, mp4.directUrl)
        assertEquals("1.00 GB", mp4.size)
        assertEquals("1080p", mp4.quality)
        assertEquals("archive.org", mp4.host)
        assertEquals("Internet Archive", mp4.sourceLabel)

        val mkv = detail.files[1]
        assertEquals("night_of_living_dead.mkv", mkv.label)
        assertEquals("512 MB", mkv.size)
        assertNull(mkv.quality)

        val webm = detail.files[2]
        assertEquals("UPPER.WEBM", webm.label) // extension match is case-insensitive
        assertEquals("1 MB", webm.size)

        assertTrue(detail.files.none { it.url.contains("__ia_thumb") || it.url.endsWith(".txt") || it.url.endsWith(".xml") })
    }

    @Test
    fun `metadata description and creator arrays are joined`() {
        val json = """
            {
              "metadata": {
                "title": "Joined",
                "description": ["One part.", "Two part."],
                "creator": ["A One", "B Two"],
                "date": "2001"
              },
              "files": []
            }
        """.trimIndent()

        val detail = ArchiveOrgSource.parseMetadataJson(json, fallback())

        assertEquals("One part. Two part.\n\nCreator: A One B Two", detail.synopsis)
        assertEquals("2001", detail.item.year)
        assertTrue(detail.files.isEmpty())
    }

    @Test
    fun `malformed inputs return empty or fallback and never throw`() {
        val fb = fallback()
        val malformedSearch = listOf(
            "",
            "   ",
            "not json",
            "<html>503</html>",
            "{}",
            """{"response":{}}""",
            """{"response":{"docs":{}}}""",
            """{"response":{"docs":[]}}""",
            """{"response":{"docs":[{"title":"no id"}]}}""",
        )
        for (input in malformedSearch) {
            assertTrue("search input=$input", ArchiveOrgSource.parseSearchJson(input).isEmpty())
        }

        val malformedDetail = listOf(
            "",
            "not json",
            "<html>503</html>",
            "{}",
            """{"files":[]}""",
        )
        for (input in malformedDetail) {
            val detail = ArchiveOrgSource.parseMetadataJson(input, fb)
            assertEquals("detail input=$input", fb, detail.item)
            assertTrue("detail input=$input", detail.files.isEmpty())
            assertEquals("Fallback overview", detail.synopsis)
        }

        // Present-but-empty metadata: no throw, fallback fields kept, files
        // empty (the poster is still derived from the identifier).
        val emptyMeta = ArchiveOrgSource.parseMetadataJson("""{"metadata":{}}""", fb)
        assertEquals(fb.title, emptyMeta.item.title)
        assertEquals(fb.year, emptyMeta.item.year)
        assertEquals(
            "https://archive.org/services/img/night_of_the_living_dead",
            emptyMeta.item.poster,
        )
        assertTrue(emptyMeta.files.isEmpty())
        assertEquals("Fallback overview", emptyMeta.synopsis)
    }

    @Test
    fun `query builders and search url are encoded as specified`() {
        assertEquals("mediatype:(movies)", ArchiveOrgSource.homeQuery())
        assertEquals(
            "title:(Night of the Living Dead) AND mediatype:(movies OR shorts OR television)",
            ArchiveOrgSource.titleSearchQuery("  Night of the Living Dead  "),
        )

        val homeUrl = ArchiveOrgSource.buildSearchUrl(ArchiveOrgSource.homeQuery(), rows = 20)
        assertTrue(homeUrl.startsWith("https://archive.org/advancedsearch.php?q="))
        assertTrue(homeUrl.contains("&rows=20&output=json"))
        for (field in listOf("identifier", "title", "mediatype", "year", "creator", "description")) {
            assertTrue("missing fl[]=$field in $homeUrl", homeUrl.contains("fl[]=$field"))
        }
        assertEquals(ArchiveOrgSource.homeQuery(), decodedQueryParam(homeUrl))

        val searchUrl = ArchiveOrgSource.buildSearchUrl(
            ArchiveOrgSource.titleSearchQuery("Night of the Living Dead"),
            rows = 40,
        )
        assertTrue(searchUrl.contains("&rows=40&output=json"))
        assertEquals(
            "title:(Night of the Living Dead) AND mediatype:(movies OR shorts OR television)",
            decodedQueryParam(searchUrl),
        )
        // Spaces are %20 (path-style), never form-style '+'.
        val rawQ = searchUrl.substringAfter("q=").substringBefore("&")
        assertTrue(rawQ.contains("%20"))
        assertFalse(rawQ.contains("+"))

        // Rows are clamped to a sane range.
        assertTrue(ArchiveOrgSource.buildSearchUrl("x", rows = 0).contains("&rows=1&"))
    }

    @Test
    fun `titleSearchQuery escapes lucene specials and keeps plain titles identical`() {
        // Plain titles (incl. ordinary punctuation) are unchanged.
        assertEquals(
            "title:(Night of the Living Dead) AND mediatype:(movies OR shorts OR television)",
            ArchiveOrgSource.titleSearchQuery("Night of the Living Dead"),
        )
        assertEquals(
            "title:(Fast & Furious - Director's Cut) AND mediatype:(movies OR shorts OR television)",
            ArchiveOrgSource.titleSearchQuery("Fast & Furious - Director's Cut"),
        )

        // Structural specials are backslash-escaped inside the title group,
        // so a title cannot close the group, start a field clause, or open
        // a phrase/range/wildcard.
        assertEquals(
            "title:(Mission\\: Impossible \\(Fallout\\)) AND mediatype:(movies OR shorts OR television)",
            ArchiveOrgSource.titleSearchQuery("Mission: Impossible (Fallout)"),
        )
        assertEquals("a\\:b\\(c\\)", ArchiveOrgSource.escapeLucene("a:b(c)"))
        assertEquals("Back\\\\Slash", ArchiveOrgSource.escapeLucene("Back\\Slash"))
        assertEquals("\\\"Quoted\\\" \\[Rec\\] \\{x\\} \\^ \\~ \\* \\? \\!", ArchiveOrgSource.escapeLucene("\"Quoted\" [Rec] {x} ^ ~ * ? !"))
    }

    @Test
    fun `url builders encode path segments`() {
        assertEquals(
            "https://archive.org/metadata/night_of_the_living_dead",
            ArchiveOrgSource.metadataUrl("night_of_the_living_dead"),
        )
        assertEquals(
            "https://archive.org/services/img/night_of_the_living_dead",
            ArchiveOrgSource.posterUrl("night_of_the_living_dead"),
        )
        assertEquals(
            "https://archive.org/download/my%20id/my%20file%201080p.mp4",
            ArchiveOrgSource.downloadUrl("my id", "my file 1080p.mp4"),
        )
    }

    private fun decodedQueryParam(url: String): String {
        val raw = url.substringAfter("q=").substringBefore("&")
        return URLDecoder.decode(raw, "UTF-8")
    }
}
