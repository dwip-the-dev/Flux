package com.dwip.flux

import com.dwip.flux.data.MediaItem
import com.dwip.flux.data.MediaKind
import com.dwip.flux.data.SourceId
import com.dwip.flux.data.WikimediaCommonsSource
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.URLDecoder

class WikimediaCommonsSourceTest {

    private fun fallback() = MediaItem(
        id = "File:Big Buck Bunny.webm",
        title = "Big Buck Bunny.webm",
        poster = "https://upload.wikimedia.org/thumb/Big_Buck_Bunny.webm.jpg",
        source = SourceId.WIKIMEDIA,
        kind = MediaKind.UNKNOWN,
        overview = "Fallback overview",
    )

    @Test
    fun `search fixture parses video pages, strips description HTML, skips image and missing imageinfo`() {
        val json = """
            {
              "query": {
                "pages": {
                  "101": {
                    "pageid": 101,
                    "ns": 6,
                    "title": "File:Big_Buck_Bunny.webm",
                    "index": 1,
                    "imageinfo": [
                      {
                        "url": "https://upload.wikimedia.org/wikipedia/commons/transcoded/Big_Buck_Bunny.webm",
                        "thumburl": "https://upload.wikimedia.org/thumb/Big_Buck_Bunny.webm.jpg",
                        "width": 1920,
                        "height": 1080,
                        "size": 10485760,
                        "mime": "video/webm",
                        "extmetadata": {
                          "ImageDescription": { "value": "<p>A <b>big</b> bunny &amp; friends &#39;adventure&#39;.</p>" }
                        }
                      }
                    ]
                  },
                  "102": {
                    "pageid": 102,
                    "ns": 6,
                    "title": "File:Nature_Documentary.mp4",
                    "index": 2,
                    "imageinfo": [
                      {
                        "url": "https://upload.wikimedia.org/wikipedia/commons/transcoded/Nature_Documentary.mp4",
                        "thumburl": "https://upload.wikimedia.org/thumb/Nature_Documentary.jpg",
                        "width": 1280,
                        "height": 720,
                        "size": 5242880,
                        "mime": "video/mp4",
                        "extmetadata": {
                          "ImageDescription": { "value": "<div>Wild &lt;nature&gt; &quot;film&quot;</div>" }
                        }
                      }
                    ]
                  },
                  "103": {
                    "pageid": 103,
                    "ns": 6,
                    "title": "File:Some_Picture.jpg",
                    "index": 3,
                    "imageinfo": [
                      {
                        "url": "https://upload.wikimedia.org/wikipedia/commons/Some_Picture.jpg",
                        "thumburl": "https://upload.wikimedia.org/thumb/Some_Picture.jpg",
                        "mime": "image/jpeg"
                      }
                    ]
                  },
                  "104": {
                    "pageid": 104,
                    "ns": 6,
                    "title": "File:Missing_Info.webm",
                    "index": 4
                  }
                }
              }
            }
        """.trimIndent()

        val items = WikimediaCommonsSource.parseSearchJson(json)

        // The image file is dropped by its mime, the last page by missing imageinfo.
        assertEquals(2, items.size)

        val first = items[0]
        assertEquals("File:Big_Buck_Bunny.webm", first.id) // full title kept as id
        assertEquals("Big Buck Bunny.webm", first.title) // File: stripped, underscores -> spaces
        assertEquals("https://upload.wikimedia.org/thumb/Big_Buck_Bunny.webm.jpg", first.poster)
        assertEquals(SourceId.WIKIMEDIA, first.source)
        assertEquals(MediaKind.UNKNOWN, first.kind)
        assertNull(first.year)
        assertEquals("A big bunny & friends 'adventure'.", first.overview)

        val second = items[1]
        assertEquals("File:Nature_Documentary.mp4", second.id)
        assertEquals("Nature Documentary.mp4", second.title)
        // Escaped entities survive tag stripping as literal text.
        assertEquals("Wild <nature> \"film\"", second.overview)
    }

    @Test
    fun `derivative pick is mp4-first, then largest at most 1920 wide, else original`() {
        // mp4 at 1280w beats webm at 1920w (format first), and among mp4s the
        // largest <=1920w wins over the 480p one.
        val info = JSONObject(
            """
            {
              "url": "https://upload.wikimedia.org/wikipedia/commons/original/Big_Buck_Bunny.webm",
              "width": 3840,
              "height": 2160,
              "size": 999999,
              "mime": "video/webm",
              "derivatives": [
                { "src": "https://upload.wikimedia.org/transcoded/Big_Buck_Bunny.360p.webm", "width": 640, "height": 360, "type": "video/webm", "size": 111 },
                { "src": "https://upload.wikimedia.org/transcoded/Big_Buck_Bunny.1080p.webm", "width": 1920, "height": 1080, "type": "video/webm", "size": 222 },
                { "src": "https://upload.wikimedia.org/transcoded/Big_Buck_Bunny.480p.mp4", "width": 854, "height": 480, "type": "video/mp4", "size": 444 },
                { "src": "https://upload.wikimedia.org/transcoded/Big_Buck_Bunny.h264.mp4", "width": 1280, "height": 720, "type": "video/mp4", "size": 333 }
              ]
            }
            """.trimIndent()
        )
        val best = requireNotNull(WikimediaCommonsSource.pickBestDerivative(info))
        assertEquals("https://upload.wikimedia.org/transcoded/Big_Buck_Bunny.h264.mp4", best.first)
        assertEquals(333L, best.second)

        // Webm only: the >1920w renditions (webm and mp4) are filtered out,
        // leaving the 1920w webm as the largest eligible derivative.
        val webmOnly = JSONObject(
            """
            {
              "url": "https://upload.wikimedia.org/wikipedia/commons/original/Big_Buck_Bunny.webm",
              "width": 3840,
              "height": 2160,
              "size": 999999,
              "mime": "video/webm",
              "derivatives": [
                { "src": "https://upload.wikimedia.org/transcoded/Big_Buck_Bunny.1440p.webm", "width": 2560, "height": 1440, "type": "video/webm", "size": 555 },
                { "src": "https://upload.wikimedia.org/transcoded/Big_Buck_Bunny.1440p.mp4", "width": 2560, "height": 1440, "type": "video/mp4", "size": 666 },
                { "src": "https://upload.wikimedia.org/transcoded/Big_Buck_Bunny.1080p.webm", "width": 1920, "height": 1080, "type": "video/webm", "size": 222 },
                { "src": "https://upload.wikimedia.org/transcoded/Big_Buck_Bunny.360p.webm", "width": 640, "height": 360, "type": "video/webm", "size": 111 }
              ]
            }
            """.trimIndent()
        )
        val webmBest = requireNotNull(WikimediaCommonsSource.pickBestDerivative(webmOnly))
        assertEquals("https://upload.wikimedia.org/transcoded/Big_Buck_Bunny.1080p.webm", webmBest.first)
        assertEquals(222L, webmBest.second)

        // No eligible derivative (only >1920w): fall back to the original,
        // carrying the original's own size.
        val tooWide = JSONObject(
            """
            {
              "url": "https://upload.wikimedia.org/wikipedia/commons/original/Big_Buck_Bunny.webm",
              "width": 3840,
              "height": 2160,
              "size": 999999,
              "mime": "video/webm",
              "derivatives": [
                { "src": "https://upload.wikimedia.org/transcoded/Big_Buck_Bunny.1440p.mp4", "width": 2560, "height": 1440, "type": "video/mp4", "size": 666 }
              ]
            }
            """.trimIndent()
        )
        val original = requireNotNull(WikimediaCommonsSource.pickBestDerivative(tooWide))
        assertEquals("https://upload.wikimedia.org/wikipedia/commons/original/Big_Buck_Bunny.webm", original.first)
        assertEquals(999999L, original.second)

        // Real Commons derivatives omit `size`; that yields 0 (unknown), never
        // the original's size. Nothing playable at all yields null.
        val noSizes = JSONObject(
            """
            {
              "url": "https://upload.wikimedia.org/wikipedia/commons/original/Big_Buck_Bunny.webm",
              "size": 999999,
              "derivatives": [
                { "src": "https://upload.wikimedia.org/transcoded/Big_Buck_Bunny.360p.webm", "width": 640, "height": 360, "type": "video/webm" }
              ]
            }
            """.trimIndent()
        )
        val unsized = requireNotNull(WikimediaCommonsSource.pickBestDerivative(noSizes))
        assertEquals("https://upload.wikimedia.org/transcoded/Big_Buck_Bunny.360p.webm", unsized.first)
        assertEquals(0L, unsized.second)
        assertNull(WikimediaCommonsSource.pickBestDerivative(JSONObject("""{"derivatives":[]}""")))
    }

    @Test
    fun `detail fixture yields single direct filelink with quality from derivative height`() {
        val json = """
            {
              "query": {
                "pages": {
                  "101": {
                    "pageid": 101,
                    "ns": 6,
                    "title": "File:Big_Buck_Bunny.webm",
                    "imageinfo": [
                      {
                        "url": "https://upload.wikimedia.org/wikipedia/commons/original/Big_Buck_Bunny.webm",
                        "thumburl": "https://upload.wikimedia.org/thumb/Big_Buck_Bunny.webm.jpg",
                        "width": 1920,
                        "height": 1080,
                        "size": 104857600,
                        "mime": "video/webm",
                        "extmetadata": {
                          "ImageDescription": { "value": "<p>Big Buck <i>Bunny</i> &amp; friends.</p>" }
                        },
                        "derivatives": [
                          { "src": "https://upload.wikimedia.org/transcoded/Big_Buck_Bunny.1080p.webm", "width": 1920, "height": 1080, "type": "video/webm", "size": 20971520 },
                          { "src": "https://upload.wikimedia.org/transcoded/Big_Buck_Bunny_h264.mp4", "width": 1280, "height": 720, "type": "video/mp4", "size": 10485760 }
                        ]
                      }
                    ]
                  }
                }
              }
            }
        """.trimIndent()

        val detail = WikimediaCommonsSource.parseDetailJson(json, fallback())

        assertEquals("File:Big_Buck_Bunny.webm", detail.item.id)
        assertEquals("Big Buck Bunny.webm", detail.item.title)
        assertEquals("https://upload.wikimedia.org/thumb/Big_Buck_Bunny.webm.jpg", detail.item.poster)
        assertEquals(SourceId.WIKIMEDIA, detail.item.source)
        assertEquals(MediaKind.UNKNOWN, detail.item.kind)
        assertEquals("Big Buck Bunny & friends.", detail.synopsis)
        assertEquals(detail.item.poster, detail.backdrop)

        assertEquals(1, detail.files.size)
        val file = detail.files[0]
        // mp4 wins over the larger webm; its filename carries no quality
        // token, so "720p" can only have come from the derivative height.
        assertEquals("https://upload.wikimedia.org/transcoded/Big_Buck_Bunny_h264.mp4", file.directUrl)
        assertEquals(file.directUrl, file.url)
        assertEquals("Big_Buck_Bunny_h264.mp4", file.label)
        assertEquals("720p", file.quality)
        assertEquals("10 MB", file.size)
        assertEquals("upload.wikimedia.org", file.host)
        assertEquals("Wikimedia Commons", file.sourceLabel)
    }

    @Test
    fun `detail without derivatives falls back to original with filename quality`() {
        val json = """
            {
              "query": {
                "pages": {
                  "201": {
                    "pageid": 201,
                    "title": "File:Short_Clip_360p.webm",
                    "imageinfo": [
                      {
                        "url": "https://upload.wikimedia.org/wikipedia/commons/original/Short_Clip_360p.webm",
                        "width": 426,
                        "height": 240,
                        "size": 2097152,
                        "mime": "video/webm"
                      }
                    ]
                  }
                }
              }
            }
        """.trimIndent()

        val detail = WikimediaCommonsSource.parseDetailJson(json, fallback())

        // No extmetadata in this fixture: the fallback overview is kept.
        assertEquals("Fallback overview", detail.synopsis)
        assertEquals(1, detail.files.size)
        val file = detail.files[0]
        assertEquals("https://upload.wikimedia.org/wikipedia/commons/original/Short_Clip_360p.webm", file.directUrl)
        assertEquals("Short_Clip_360p.webm", file.label)
        // Height 240 is below every threshold, so quality comes from the filename.
        assertEquals("360p", file.quality)
        assertEquals("2 MB", file.size)
    }

    @Test
    fun `malformed inputs return empty or fallback and never throw`() {
        val malformedSearch = listOf(
            "",
            "   ",
            "not json",
            "<html>503</html>",
            "{}",
            """{"query":{}}""",
            """{"query":{"pages":{}}}""",
            """{"query":{"pages":{"1":{"title":"File:X.webm"}}}}""",
            """{"query":{"pages":{"1":{"title":"File:X.webm","imageinfo":[{"mime":"video/webm"}]}}}}""",
        )
        for (input in malformedSearch) {
            assertTrue("search input=$input", WikimediaCommonsSource.parseSearchJson(input).isEmpty())
        }

        val fb = fallback()
        val malformedDetail = listOf(
            "",
            "not json",
            "<html>503</html>",
            "{}",
            """{"query":{}}""",
            """{"query":{"pages":{}}}""",
            """{"query":{"pages":{"-1":{"title":"File:Nope.webm","missing":true}}}}""",
            """{"query":{"pages":{"1":{"title":"File:X.webm"}}}}""",
        )
        for (input in malformedDetail) {
            val detail = WikimediaCommonsSource.parseDetailJson(input, fb)
            assertEquals("detail input=$input", fb, detail.item)
            assertTrue("detail input=$input", detail.files.isEmpty())
            assertEquals("Fallback overview", detail.synopsis)
        }

        // Three-arg overload: a page without a title takes id/title from
        // itemForTitle, while malformed input still returns `fallback`.
        val titled = fb.copy(id = "File:Whatever.webm", title = "Pretty Title")
        val noTitleJson = """
            {
              "query": {
                "pages": {
                  "301": {
                    "imageinfo": [
                      {
                        "url": "https://upload.wikimedia.org/wikipedia/commons/original/Whatever.webm",
                        "mime": "video/webm",
                        "size": 1048576
                      }
                    ]
                  }
                }
              }
            }
        """.trimIndent()
        val titledDetail = WikimediaCommonsSource.parseDetailJson(noTitleJson, fb, titled)
        assertEquals("File:Whatever.webm", titledDetail.item.id)
        assertEquals("Pretty Title", titledDetail.item.title)

        val malformed3 = WikimediaCommonsSource.parseDetailJson("not json", fb, titled)
        assertEquals(fb, malformed3.item)
        assertTrue(malformed3.files.isEmpty())
    }

    @Test
    fun `url builders encode query and titles as single params`() {
        assertEquals("filetype:video", WikimediaCommonsSource.homeQuery())
        assertEquals(
            "nature documentary filetype:video",
            WikimediaCommonsSource.searchQueryFor("  nature documentary  "),
        )
        assertEquals("cats & dogs filetype:video", WikimediaCommonsSource.searchQueryFor("cats & dogs"))

        val searchUrl = WikimediaCommonsSource.buildSearchUrl(
            WikimediaCommonsSource.searchQueryFor("cats & dogs"),
            limit = 20,
        )
        assertTrue(searchUrl.startsWith("https://commons.wikimedia.org/w/api.php?action=query&"))
        assertTrue(searchUrl.contains("&generator=search&"))
        assertEquals("cats & dogs filetype:video", decodedParam(searchUrl, "gsrsearch"))
        assertEquals("6", decodedParam(searchUrl, "gsrnamespace"))
        assertEquals("20", decodedParam(searchUrl, "gsrlimit"))
        assertEquals("imageinfo", decodedParam(searchUrl, "prop"))
        assertEquals("json", decodedParam(searchUrl, "format"))
        val iiprop = decodedParam(searchUrl, "iiprop")
        assertTrue(iiprop.contains("url"))
        assertTrue(iiprop.contains("thumburl"))
        assertTrue(iiprop.contains("extmetadata"))
        assertEquals("ImageDescription", decodedParam(searchUrl, "iiextmetadatafilter"))

        // Spaces are %20 and '&' is %26 in the raw value: never form-style
        // '+', and the user term cannot smuggle extra parameters.
        val rawSearch = searchUrl.substringAfter("gsrsearch=").substringBefore("&")
        assertTrue(rawSearch.contains("%20"))
        assertTrue(rawSearch.contains("%26"))
        assertFalse(rawSearch.contains("+"))
        assertFalse(rawSearch.contains(" "))

        val homeUrl = WikimediaCommonsSource.buildSearchUrl(WikimediaCommonsSource.homeQuery(), limit = 20)
        assertEquals("filetype:video", decodedParam(homeUrl, "gsrsearch"))

        // Limit is clamped to a sane range.
        assertEquals("1", decodedParam(WikimediaCommonsSource.buildSearchUrl("x filetype:video", limit = 0), "gsrlimit"))
        assertEquals("50", decodedParam(WikimediaCommonsSource.buildSearchUrl("x filetype:video", limit = 9999), "gsrlimit"))

        val detailUrl = WikimediaCommonsSource.buildDetailUrl("File:Big Buck Bunny.webm")
        assertTrue(detailUrl.startsWith("https://commons.wikimedia.org/w/api.php?action=query&"))
        assertEquals("imageinfo", decodedParam(detailUrl, "prop"))
        assertEquals("File:Big Buck Bunny.webm", decodedParam(detailUrl, "titles"))
        assertTrue(decodedParam(detailUrl, "iiprop").contains("derivatives"))
        assertEquals("json", decodedParam(detailUrl, "format"))
        val rawTitles = detailUrl.substringAfter("titles=").substringBefore("&")
        assertTrue(rawTitles.contains("%20"))
        assertFalse(rawTitles.contains("+"))
        assertFalse(rawTitles.contains(" "))
    }

    private fun decodedParam(url: String, name: String): String {
        val raw = url.substringAfter("$name=").substringBefore("&")
        return URLDecoder.decode(raw, "UTF-8")
    }
}
