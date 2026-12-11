package com.dwip.flux

import com.dwip.flux.data.KnabenSource
import com.dwip.flux.data.MediaItem
import com.dwip.flux.data.MediaKind
import com.dwip.flux.data.SourceId
import com.dwip.flux.data.Sources
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KnabenSourceTest {

    private val hashA = "224BF45881252643DFC2E71ABC7B2660A21C68C4"
    private val hashB = "FEDCBA9876543210FEDCBA9876543210FEDCBA98"

    private fun item(id: String, title: String = "Alpha Movie 2024 1080p") = MediaItem(
        id = id,
        title = title,
        poster = null,
        source = SourceId.KNABEN,
    )

    @Test
    fun `hits fixture parses magnets, live counts preferred, torrent fields mapped`() {
        val json = """
            {
              "total": {"relation": "eq", "value": 88},
              "hits": [
                {
                  "id": "1afc3cd683c9fbea76504e7540ed334bcb34fcc2",
                  "title": "Inception (2010) 1080p BrRip x264 - 1.85GB - YIFY",
                  "magnetUrl": "magnet:?xt=urn:btih:$hashA&dn=Inception",
                  "hash": "$hashA",
                  "bytes": 1986422374,
                  "liveSeeders": 772,
                  "seeders": 780,
                  "livePeers": 59,
                  "peers": 64,
                  "category": "Movies / HD",
                  "tracker": "The Pirate Bay",
                  "date": "2012-06-12T23:00:00+00:00",
                  "description": "Uploader: YIFY<br>Inception"
                },
                {
                  "id": "2afc3cd683c9fbea76504e7540ed334bcb34fcc2",
                  "title": "Beta Show S01E02 720p WEB-DL",
                  "magnetUrl": null,
                  "hash": "$hashB",
                  "bytes": 734003200,
                  "liveSeeders": null,
                  "seeders": 42,
                  "livePeers": null,
                  "peers": 7,
                  "category": "TV / HD",
                  "tracker": "1337x",
                  "date": "2024-01-01T00:00:00+00:00"
                },
                {}
              ]
            }
        """.trimIndent()

        val items = KnabenSource.parseHitsJson(json)

        assertEquals(2, items.size)

        val inception = items[0]
        assertTrue(inception.id.startsWith("magnet:?xt=urn:btih:${hashA.lowercase()}"))
        assertEquals("Inception (2010) 1080p BrRip x264 - 1.85GB - YIFY", inception.title)
        assertEquals(SourceId.KNABEN, inception.source)
        assertEquals("2010", inception.year)
        assertEquals("1080p", inception.quality)
        assertEquals(MediaKind.UNKNOWN, inception.kind)
        assertEquals(listOf("Movies", "HD"), inception.genres)
        // liveSeeders (772) wins over the cached seeders total (780).
        assertEquals("1.85 GB · 772 seeds · 59 leechers · The Pirate Bay", inception.overview)
        assertEquals("torrent", inception.rawType)

        val beta = items[1]
        assertEquals(hashB.lowercase(), beta.id)
        assertEquals(MediaKind.SERIES, beta.kind)
        assertEquals("2024", beta.year) // no year in title: taken from date
        assertEquals("720p", beta.quality)
        // live counts are null here: falls back to seeders/peers totals.
        assertEquals("700 MB · 42 seeds · 7 leechers · 1337x", beta.overview)
    }

    @Test
    fun `string-encoded numeric fields parse like numbers via torrent files`() {
        // Android org.json optLong does not coerce numeric strings (desktop
        // test json does), so intField/longField must go through the tolerant
        // reader: "bytes"/"liveSeeders" as strings must not fall back to null.
        val json = """
            {
              "hits": [
                {
                  "id": "1afc3cd683c9fbea76504e7540ed334bcb34fcc2",
                  "title": "Inception (2010) 1080p BrRip x264 - 1.85GB - YIFY",
                  "magnetUrl": "magnet:?xt=urn:btih:$hashA&dn=Inception",
                  "hash": "$hashA",
                  "bytes": "1986422374",
                  "liveSeeders": "772",
                  "livePeers": "59"
                },
                {
                  "id": "2afc3cd683c9fbea76504e7540ed334bcb34fcc2",
                  "title": "Beta Show S01E02 720p WEB-DL",
                  "magnetUrl": null,
                  "hash": "$hashB",
                  "bytes": "734003200",
                  "liveSeeders": null,
                  "seeders": "42",
                  "livePeers": null,
                  "peers": "7"
                }
              ]
            }
        """.trimIndent()

        val files = KnabenSource.parseTorrentFilesJson(json)

        assertEquals(2, files.size)
        // sizeBytes string -> formatted size label (FileLink carries no raw bytes).
        assertEquals("1.85 GB", files[0].size)
        assertEquals(772, files[0].seeders)
        assertEquals(59, files[0].leechers)
        // Null live counts still fall back to the (string) cached totals.
        assertEquals("700 MB", files[1].size)
        assertEquals(42, files[1].seeders)
        assertEquals(7, files[1].leechers)
    }

    @Test
    fun `magnetForItem accepts magnet ids and bare hashes, rejects other ids`() {
        val magnet = "magnet:?xt=urn:btih:${hashA.lowercase()}&dn=Alpha"
        assertEquals(magnet, KnabenSource.magnetForItem(item(magnet)))

        val built = KnabenSource.magnetForItem(item(hashA))
        assertTrue(
            built.orEmpty().startsWith(
                "magnet:?xt=urn:btih:${hashA.lowercase()}&dn=Alpha+Movie+2024+1080p"
            )
        )

        assertNull(KnabenSource.magnetForItem(item("12345")))
        assertNull(KnabenSource.magnetForItem(item("https://example.com/torrent/abc")))
        assertNull(KnabenSource.magnetForItem(item("")))
    }

    @Test
    fun `url builders encode query and clamp size`() {
        assertEquals(
            "https://api.knaben.org/v2/search?q=Alpha%20Movie&o=seeders&d=desc&s=40&f=0",
            KnabenSource.buildSearchUrl("https://api.knaben.org/", "Alpha Movie"),
        )
        assertTrue(
            KnabenSource.buildSearchUrl("https://api.knaben.org", "x", size = 999)
                .contains("&s=100&")
        )
        assertEquals(
            "https://api.knaben.org/v2/browse?s=20&f=0&c=3000000",
            KnabenSource.buildBrowseUrl("https://api.knaben.org/", size = 20, categoryId = 3000000),
        )
        assertEquals(
            "https://api.knaben.org/v2/browse?s=20&f=0",
            KnabenSource.buildBrowseUrl("https://api.knaben.org", size = 20),
        )
    }

    @Test
    fun `malformed inputs return empty and never throw`() {
        for (input in listOf("", "   ", "not json", "{}", """{"hits":{}}""", """{"hits":[1,2]}""")) {
            assertTrue("input=$input", KnabenSource.parseHitsJson(input).isEmpty())
        }
        assertTrue(KnabenSource.isChallenge("<html><head><title>Just a moment...</title></head>"))
        assertFalseJsonChallenge()
    }

    private fun assertFalseJsonChallenge() {
        assertTrue(
            !KnabenSource.isChallenge(
                "<script src=\"/cdn-cgi/challenge-platform/x.js\"></script>{\"hits\":[]}"
            )
        )
    }

    @Test
    fun `source is registered and id round-trips`() {
        assertEquals(SourceId.KNABEN, SourceId.from("knaben"))
        assertEquals(SourceId.KNABEN, Sources.by(SourceId.KNABEN).id)
        assertEquals(KnabenSource, Sources.by(SourceId.KNABEN))
    }
}
