package com.dwip.flux

import com.dwip.flux.data.MediaItem
import com.dwip.flux.data.MediaKind
import com.dwip.flux.data.PeerTubeSource
import com.dwip.flux.data.SourceId
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.URLDecoder

class PeerTubeSourceTest {

    private val instance = "https://peertube.example.org"

    private fun fallback() = MediaItem(
        id = "11111111-2222-3333-4444-555555555555",
        title = "Old Title",
        poster = "https://peertube.example.org/static/thumbnails/old.jpg",
        source = SourceId.PEERTUBE,
        year = "2000",
        kind = MediaKind.UNKNOWN,
        overview = "Fallback overview",
    )

    @Test
    fun `list fixture absolutizes thumbnails, extracts year, skips junk without id`() {
        val json = """
            {
              "total": 3,
              "data": [
                {
                  "id": 42,
                  "uuid": "11111111-2222-3333-4444-555555555555",
                  "name": "Big Buck Bunny",
                  "thumbnailUrl": "/static/thumbnails/bbb.jpg",
                  "previewUrl": "/static/previews/bbb.jpg",
                  "duration": 600,
                  "views": 9999,
                  "likes": 123,
                  "publishedAt": "2008-05-30T10:00:00.000Z",
                  "channel": {"name": "bbb", "displayName": "Big Buck Bunny"},
                  "account": {"name": "bbb@example.org"},
                  "isLocal": true,
                  "description": "A giant rabbit takes revenge."
                },
                {
                  "id": 12345,
                  "name": "Sintel Trailer",
                  "thumbnailUrl": "https://cdn.example.org/sintel.jpg",
                  "duration": 52,
                  "views": 500,
                  "publishedAt": "2010-10-01T00:00:00.000Z",
                  "channel": {"name": "sintel", "displayName": "Sintel"},
                  "account": {"name": "sintel@example.org"},
                  "isLocal": false
                },
                {
                  "name": "Junk without uuid or id",
                  "thumbnailUrl": "/static/thumbnails/junk.jpg",
                  "publishedAt": "2020-01-01T00:00:00.000Z"
                }
              ]
            }
        """.trimIndent()

        val items = PeerTubeSource.parseVideoListJson(json, instance)

        assertEquals(2, items.size)

        val bbb = items[0]
        assertEquals("11111111-2222-3333-4444-555555555555", bbb.id) // uuid preferred
        assertEquals("Big Buck Bunny", bbb.title)
        assertEquals("$instance/static/thumbnails/bbb.jpg", bbb.poster) // relative absolutized
        assertEquals("2008", bbb.year) // from publishedAt substring(0,4)
        assertEquals(MediaKind.UNKNOWN, bbb.kind)
        assertEquals(SourceId.PEERTUBE, bbb.source)
        assertEquals("A giant rabbit takes revenge.", bbb.overview)
        assertEquals("10m", bbb.runtime)
        assertNull(bbb.rating) // views/likes are intentionally ignored

        val sintel = items[1]
        assertEquals("12345", sintel.id) // numeric id fallback when uuid absent
        assertEquals("Sintel Trailer", sintel.title)
        assertEquals("https://cdn.example.org/sintel.jpg", sintel.poster) // absolute kept as-is
        assertEquals("2010", sintel.year)
        assertEquals(MediaKind.UNKNOWN, sintel.kind)
        assertNull(sintel.overview)
        assertEquals("52s", sintel.runtime)
    }

    @Test
    fun `list tolerates bad publishedAt and missing thumbnail`() {
        val json = """
            {"total": 1, "data": [
              {"uuid": "abc", "name": "No Date", "publishedAt": "abcd-01-01", "duration": 3661},
              {"uuid": "def", "name": "Short Date", "publishedAt": "99"}
            ]}
        """.trimIndent()

        val items = PeerTubeSource.parseVideoListJson(json, instance)

        assertEquals(2, items.size)
        assertNull(items[0].year)
        assertNull(items[0].poster)
        assertEquals("1h 1m 1s", items[0].runtime)
        assertNull(items[1].year)
    }

    @Test
    fun `malformed list inputs return empty and never throw`() {
        val malformed = listOf(
            "",
            "   ",
            "not json",
            "<html>503</html>",
            "{}",
            """{"total":0}""",
            """{"data":{}}""",
            """{"data":[]}""",
            """{"data":[{"name":"no id"}]}""",
        )
        for (input in malformed) {
            assertTrue("list input=$input", PeerTubeSource.parseVideoListJson(input, instance).isEmpty())
        }
    }

    @Test
    fun `detail fixture puts HLS first then mp4 files by resolution descending`() {
        val json = """
            {
              "id": 42,
              "uuid": "11111111-2222-3333-4444-555555555555",
              "name": "Big Buck Bunny (detail)",
              "thumbnailUrl": "/static/thumbnails/detail.jpg",
              "duration": 125,
              "views": 9999,
              "publishedAt": "2020-02-03T00:00:00.000Z",
              "description": "A giant rabbit takes revenge on three bullying rodents.",
              "channel": {"name": "bbb", "displayName": "Big Buck Bunny"},
              "account": {"name": "bbb@example.org"},
              "streamingPlaylists": [
                {
                  "playlistUrl": "/static/streaming-playlists/hls/abc/playlist.m3u8",
                  "files": [
                    {"resolution": {"id": 720, "label": "720p"}, "fileUrl": "$instance/static/hls/720/index.m3u8", "size": 536870912},
                    {"resolution": {"id": 1080, "label": "1080p"}, "fileUrl": "$instance/static/hls/1080/index.m3u8", "size": 536870912}
                  ]
                }
              ],
              "files": [
                {"resolution": {"id": 360, "label": "360p"}, "fileUrl": "/static/videos/abc-360p.mp4", "size": 10485760},
                {"resolution": {"id": 1080, "label": "1080p"}, "fileUrl": "$instance/static/videos/abc-1080p.mp4", "size": 1073741824}
              ]
            }
        """.trimIndent()

        val detail = PeerTubeSource.parseVideoDetailJson(json, fallback(), instance)

        assertEquals("Big Buck Bunny (detail)", detail.item.title)
        assertEquals("11111111-2222-3333-4444-555555555555", detail.item.id)
        assertEquals("$instance/static/thumbnails/detail.jpg", detail.item.poster)
        assertEquals("2020", detail.item.year)
        assertEquals(MediaKind.UNKNOWN, detail.item.kind)
        assertEquals(SourceId.PEERTUBE, detail.item.source)
        assertEquals("A giant rabbit takes revenge on three bullying rodents.", detail.synopsis)
        assertEquals(detail.synopsis, detail.item.overview)
        assertEquals(detail.item.poster, detail.backdrop)
        assertEquals("2m 5s", detail.item.runtime)

        // HLS first, then direct files sorted by resolution descending
        // (fixture deliberately lists 360p before 1080p).
        assertEquals(3, detail.files.size)

        val hls = detail.files[0]
        val hlsUrl = "$instance/static/streaming-playlists/hls/abc/playlist.m3u8"
        assertEquals(hlsUrl, hls.directUrl) // relative playlistUrl absolutized
        assertEquals(hlsUrl, hls.url)
        assertTrue(hls.directIsHls)
        assertEquals("HLS 1080p", hls.label) // max resolution across playlist files
        assertEquals("1080p", hls.quality)
        assertEquals("1.00 GB", hls.size) // 512 MB + 512 MB across playlist files
        assertEquals("peertube.example.org", hls.host)
        assertEquals("PeerTube", hls.sourceLabel)

        val mp4_1080 = detail.files[1]
        assertEquals("$instance/static/videos/abc-1080p.mp4", mp4_1080.directUrl)
        assertEquals(mp4_1080.directUrl, mp4_1080.url)
        assertFalse(mp4_1080.directIsHls)
        assertEquals("1080p", mp4_1080.label)
        assertEquals("1080p", mp4_1080.quality)
        assertEquals("1.00 GB", mp4_1080.size)

        val mp4_360 = detail.files[2]
        assertEquals("$instance/static/videos/abc-360p.mp4", mp4_360.directUrl) // relative absolutized
        assertFalse(mp4_360.directIsHls)
        assertEquals("360p", mp4_360.label)
        assertEquals("360p", mp4_360.quality)
        assertEquals("10 MB", mp4_360.size)
    }

    @Test
    fun `malformed detail returns fallback with empty files`() {
        val fb = fallback()
        val malformed = listOf("", "   ", "not json", "<html>503</html>", "{}", """{"unrelated":true}""")
        for (input in malformed) {
            val detail = PeerTubeSource.parseVideoDetailJson(input, fb, instance)
            assertEquals("detail input=$input", fb, detail.item)
            assertEquals("Fallback overview", detail.synopsis)
            assertEquals(fb.backdrop ?: fb.poster, detail.backdrop)
            assertTrue("detail input=$input", detail.files.isEmpty())
        }
    }

    @Test
    fun `searchUrl encodes spaces and specials and omits blank query`() {
        val url = PeerTubeSource.searchUrl(
            base = "https://peertube.tv/",
            query = "big buck & friends? 100% +more",
            start = 0,
            count = 20,
            sort = "-views",
        )
        assertEquals(
            "https://peertube.tv/api/v1/search/videos" +
                "?search=big%20buck%20%26%20friends%3F%20100%25%20%2Bmore" +
                "&start=0&count=20&sort=-views",
            url,
        )
        assertFalse(url.contains("+")) // spaces are %20, literal '+' is %2B
        val rawQ = url.substringAfter("search=").substringBefore("&")
        assertEquals("big buck & friends? 100% +more", URLDecoder.decode(rawQ, "UTF-8"))

        // Blank query: no search param at all, but the URL stays valid (home relies on this).
        val home = PeerTubeSource.searchUrl("https://peertube.tv/", "   ", 0, 20, "-views")
        assertEquals(
            "https://peertube.tv/api/v1/search/videos?start=0&count=20&sort=-views",
            home,
        )
        assertFalse(home.contains("search="))

        // Pagination / sort are carried through verbatim.
        val paged = PeerTubeSource.searchUrl(instance, "bbb", start = 40, count = 10, sort = "-publishedAt")
        assertEquals(
            "$instance/api/v1/search/videos?search=bbb&start=40&count=10&sort=-publishedAt",
            paged,
        )
    }

    @Test
    fun `videoUrl encodes uuid as a single path segment and normalizes base`() {
        assertEquals(
            "https://peertube.tv/api/v1/videos/abc-123",
            PeerTubeSource.videoUrl("https://peertube.tv///", "abc-123"),
        )
        assertEquals(
            "https://peertube.tv/api/v1/videos/a%20b%2Fc",
            PeerTubeSource.videoUrl("https://peertube.tv", "a b/c"),
        )
    }

    @Test
    fun `resolution mapping handles labels and ids`() {
        assertEquals("1080p", PeerTubeSource.resolutionLabelToQuality("1080p"))
        assertEquals("1080p", PeerTubeSource.resolutionLabelToQuality("1080"))
        assertEquals("1080p", PeerTubeSource.resolutionLabelToQuality(1080))
        assertEquals("720p", PeerTubeSource.resolutionLabelToQuality(" 720p "))
        assertEquals("720p", PeerTubeSource.resolutionLabelToQuality(720))
        assertEquals("720p", PeerTubeSource.resolutionLabelToQuality("720p60"))
        assertEquals("480p", PeerTubeSource.resolutionLabelToQuality("480p"))
        assertEquals("360p", PeerTubeSource.resolutionLabelToQuality(360))
        assertEquals("2160p", PeerTubeSource.resolutionLabelToQuality("2160p"))
        assertEquals("2160p", PeerTubeSource.resolutionLabelToQuality("4K"))
        // Frame-rate suffix: must not fall through to the digit scan ("4p").
        assertEquals("2160p", PeerTubeSource.resolutionLabelToQuality("4K60"))

        assertNull(PeerTubeSource.resolutionLabelToQuality(""))
        assertNull(PeerTubeSource.resolutionLabelToQuality("   "))
        assertNull(PeerTubeSource.resolutionLabelToQuality(null as String?))
        assertNull(PeerTubeSource.resolutionLabelToQuality("unknown"))
        assertNull(PeerTubeSource.resolutionLabelToQuality("0"))
        assertNull(PeerTubeSource.resolutionLabelToQuality(0))
    }

    @Test
    fun `blank search and blank-id detail short-circuit without network`() = runTest {
        assertTrue(PeerTubeSource.search("").isEmpty())
        assertTrue(PeerTubeSource.search("   ").isEmpty())

        val fb = fallback().copy(id = "  ")
        val detail = PeerTubeSource.detail(fb)
        assertEquals(fb, detail.item)
        assertTrue(detail.files.isEmpty())
        assertEquals(fb.overview, detail.synopsis)
    }

    @Test
    fun `instance base is normalized and default is peertube tv`() {
        assertEquals(SourceId.PEERTUBE, PeerTubeSource.id)
        assertEquals("peertube", PeerTubeSource.id.key)
        assertEquals("https://peertube.tv", PeerTubeSource.DEFAULT_INSTANCE)
        try {
            PeerTubeSource.instanceBaseUrl = "https://example.org///"
            assertEquals("https://example.org", PeerTubeSource.instanceBaseUrl)
            PeerTubeSource.instanceBaseUrl = "  https://example.org/  "
            assertEquals("https://example.org", PeerTubeSource.instanceBaseUrl)
        } finally {
            PeerTubeSource.instanceBaseUrl = PeerTubeSource.DEFAULT_INSTANCE
        }
        assertEquals("https://peertube.tv", PeerTubeSource.instanceBaseUrl)
    }
}
