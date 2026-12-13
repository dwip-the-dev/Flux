package com.dwip.flux

import com.dwip.flux.data.MediaItem
import com.dwip.flux.data.MediaKind
import com.dwip.flux.data.SourceId
import com.dwip.flux.data.StreamOption
import com.dwip.flux.data.StreamResolver
import com.dwip.flux.data.StremioAddonClient
import com.dwip.flux.data.StremioAddonConfig
import com.dwip.flux.data.Util
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Live-verified PenguPlay (pengu.uk, manifest id com.penguplay) stream shapes:
 * HLS sources hide behind a redirecting https://pengu.uk/play/<token> URL (no
 * ".m3u8" visible to the client) and descriptions carry a bitrate ("8.1 Mbps")
 * next to the real size ("7.82 GB" / behaviorHints.videoSize=8400990000).
 */
class PenguCompatTest {

    // Live shape, first playable entry (movie tt0816692). The leading donate
    // entry is externalUrl-only and must stay skipped.
    private val penguHlsJson = """{"streams":[
        {"name":"🐧 PenguPlay 🧊 Donate","externalUrl":"https://pengu.uk/donate"},
        {
          "name":"🐧 PenguPlay 🧊 1080p • Cinejoy · Light",
          "description":"🍿 Interstellar (2014)\n🎞️ 1080p • HLS • H.264 • 8.1 Mbps\n🛰️ Source: Cinejoy · Light\n💾 7.82 GB\n🎧 Audio: English",
          "url":"https://pengu.uk/play/TOKENHls",
          "behaviorHints":{
            "notWebReady":true,
            "videoSize":8400990000,
            "filename":"1080pHLSH.2648.1Mbps1080phlsh.2648.1mbps.pad-Cinejoy",
            "proxyHeaders":{"request":{"Referer":"https://cinejoy.pk/","Origin":"https://cinejoy.pk"}},
            "bingeGroup":"penguplay-1ranking-cinejoy-1080p"
          }
        }
    ]}"""

    // Same proxy shape for an MKV source: format token and squashed filename
    // both say MKV, bitrate 2.9 Mbps next to a multi-GB videoSize.
    private val penguMkvJson = """{"streams":[{
          "name":"🐧 PenguPlay 🧊 1080p • Cinejoy · Light",
          "description":"🍿 Interstellar (2014)\n🎞️ 1080p • MKV • H.264 • 2.9 Mbps\n🛰️ Source: Cinejoy · Light\n💾 2.89 GB\n🎧 Audio: English",
          "url":"https://pengu.uk/play/TOKENMkv",
          "behaviorHints":{
            "notWebReady":true,
            "videoSize":3100000000,
            "filename":"1080pMKVH.264~2.9Mbps1080pmkvh.264.pad-Cinejoy",
            "proxyHeaders":{"request":{"Referer":"https://cinejoy.pk/","Origin":"https://cinejoy.pk"}}
          }
        }]}"""

    @Test
    fun `Pengu HLS stream prefers videoSize over bitrate and is marked HLS`() {
        val links = StremioAddonClient.parseStreamsJson(penguHlsJson, "PenguPlay")
        assertEquals(1, links.size)
        val link = links[0]
        // 8400990000 bytes formatted, NOT the "8.1 MB" a regex makes of "8.1 Mbps".
        assertEquals("7.82 GB", link.size)
        // Redirector URL has no ".m3u8"; the standalone HLS token must flag it.
        assertTrue(link.directIsHls)
        assertEquals("https://pengu.uk/play/TOKENHls", link.directUrl)
        assertEquals("https://cinejoy.pk/", link.directHeaders["Referer"])
        assertEquals("https://cinejoy.pk", link.directHeaders["Origin"])
    }

    @Test
    fun `Pengu MKV stream is not marked HLS`() {
        val links = StremioAddonClient.parseStreamsJson(penguMkvJson, "PenguPlay")
        assertEquals(1, links.size)
        assertFalse(links[0].directIsHls)
        // videoSize (3100000000 bytes) wins over the "2.9 Mbps" bitrate text.
        assertEquals("2.89 GB", links[0].size)
    }

    @Test
    fun `parseStreamsJson falls back to text size when videoSize is absent`() {
        val links = StremioAddonClient.parseStreamsJson(
            """{"streams":[{
                "name":"PenguPlay 1080p",
                "description":"Movie 1080p • HLS • H.264 • 8.1 Mbps 💾 7.82 GB",
                "url":"https://pengu.uk/play/TOKENNoSize"
            }]}""",
            "PenguPlay",
        )
        assertEquals(1, links.size)
        assertEquals("7.82 GB", links[0].size)
        assertTrue(links[0].directIsHls)
    }

    @Test
    fun `sizeOf rejects Mbps bitrates but still finds real sizes`() {
        assertNull(Util.sizeOf("🎞️ 1080p • HLS • H.264 • 8.1 Mbps"))
        assertNull(Util.sizeOf("1080p 8.1Mbps"))
        assertNull(Util.sizeOf("1080p 8.1 mbps"))
        assertEquals("7.82 GB", Util.sizeOf("8.1 Mbps 💾 7.82 GB"))
        assertEquals("1.4 GB", Util.sizeOf("Movie 2024 1080p 1.4 GB"))
        assertEquals("700 MB", Util.sizeOf("Movie 700 MB"))
        assertEquals("12GB", Util.sizeOf("12GB pack"))
    }

    @Test
    fun `sizeToBytes rejects Mbps bitrates`() {
        assertNull(Util.sizeToBytes("8.1 Mbps"))
        assertNull(Util.sizeToBytes("8.1Mbps"))
        assertEquals(12L * 1024 * 1024 * 1024, Util.sizeToBytes("12 GB"))
        assertEquals(700L * 1024 * 1024, Util.sizeToBytes("700 MB"))
    }

    @Test
    fun `HLS token detection is word bounded`() {
        assertTrue(Util.hasStandaloneHlsToken("1080p • HLS • H.264 • 8.1 Mbps"))
        assertTrue(Util.hasStandaloneHlsToken("Movie.1080p.HLS.x264"))
        assertTrue(Util.hasStandaloneHlsToken("movie hls stream"))
        // Squashed Pengu filename form: quality + HLS + codec glued together.
        assertTrue(Util.hasStandaloneHlsToken("1080pHLSH.2648.1Mbps1080phlsh.2648.1mbps.pad-Cinejoy"))
        assertFalse(Util.hasStandaloneHlsToken("1080p • MKV • H.264 • 2.9 Mbps"))
        assertFalse(Util.hasStandaloneHlsToken("1080pMKVH.264~2.9Mbps.pad-Cinejoy"))
        // "HLS" buried inside another word must not fire.
        assertFalse(Util.hasStandaloneHlsToken("Movie SHLSX edition 1080p"))
        assertFalse(Util.hasStandaloneHlsToken("1080pHLSomething weird"))
    }

    @Test
    fun `sizeOf and sizeToBytes handle commas TB and GiB`() {
        // Thousands separators must not degrade "1,234 MB" to "234 MB".
        assertEquals("1234 MB", Util.sizeOf("💾 1,234 MB"))
        assertEquals(1234L * 1024 * 1024, Util.sizeToBytes("1,234 MB"))
        assertEquals("1.4 TB", Util.sizeOf("Complete pack 1.4 TB"))
        assertEquals((1.4 * 1024.0 * 1024 * 1024 * 1024).toLong(), Util.sizeToBytes("1.4 TB"))
        assertEquals("1.4 GiB", Util.sizeOf("Movie 1.4 GiB"))
        assertEquals((1.4 * 1024.0 * 1024 * 1024).toLong(), Util.sizeToBytes("1.4 GiB"))
        // Ranges resolve to the upper bound; throughput is not a size.
        assertEquals("30 MB", Util.sizeOf("size 20-30 MB"))
        assertNull(Util.sizeToBytes("8 MB/s"))
        // Bare byte counts (no unit) still parse as bytes for sorting.
        assertEquals(2147483648L, Util.sizeToBytes("2147483648"))
    }

    @Test
    fun `parseStreamsJson reads top level size fields and unit string videoSize`() {
        val topLevel = StremioAddonClient.parseStreamsJson(
            """{"streams":[{
                "name":"PenguPlay 1080p",
                "description":"Movie 1080p • MKV • 4.0 Mbps 💾 5.03 GB",
                "url":"https://pengu.uk/play/TOKEN1",
                "size":5400921375
            }]}""",
            "PenguPlay",
        )
        assertEquals(1, topLevel.size)
        assertEquals("5.03 GB", topLevel[0].size)

        val unitString = StremioAddonClient.parseStreamsJson(
            """{"streams":[{
                "name":"PenguPlay 1080p",
                "description":"Movie 1080p • MKV • 4.0 Mbps",
                "url":"https://pengu.uk/play/TOKEN2",
                "behaviorHints":{"videoSize":"5.03 GB"}
            }]}""",
            "PenguPlay",
        )
        assertEquals(1, unitString.size)
        assertEquals("5.03 GB", unitString[0].size)
    }

    @Test
    fun `parseStreamsJson accepts magnet carried in url or infoHash field`() {
        val hash = "0123456789abcdef0123456789abcdef01234567"
        val magnet = "magnet:?xt=urn:btih:$hash&dn=Movie&tr=udp%3A%2F%2Ftracker.example%3A1337%2Fannounce"
        val links = StremioAddonClient.parseStreamsJson(
            """{"streams":[
                {"name":"A","description":"Movie 2024 1080p 1.4 GB","url":"$magnet"},
                {"name":"B","description":"Movie 2024 720p","infoHash":"magnet:?xt=urn:btih:$hash","sources":["udp://tracker.example:1337/announce"]}
            ]}""",
            "TestAddon",
        )
        assertEquals(2, links.size)
        assertEquals(hash, links[0].infoHash)
        assertTrue(links[0].isTorrent)
        assertEquals(listOf("udp://tracker.example:1337/announce"), links[0].trackers)
        assertEquals(hash, links[1].infoHash)
    }

    @Test
    fun `parseStreamsJson merges alternate header shapes`() {
        val links = StremioAddonClient.parseStreamsJson(
            """{"streams":[{
                "name":"PenguPlay 1080p",
                "description":"Movie 1080p",
                "url":"https://cdn.example.com/movie.mp4",
                "behaviorHints":{"requestHeaders":{"Referer":"https://embed.example/"}},
                "headers":{"Origin":"https://embed.example"}
            }]}""",
            "PenguPlay",
        )
        assertEquals(1, links.size)
        assertEquals("https://embed.example/", links[0].directHeaders["Referer"])
        assertEquals("https://embed.example", links[0].directHeaders["Origin"])
    }

    @Test
    fun `parseStremioManifest handles Pengu resources and single string types`() {
        // Live-verified PenguPlay manifest shape (resources as objects).
        val pengu = StremioAddonClient.parseStremioManifest(
            JSONObject(
                """{"id":"com.penguplay","name":"PenguPlay",
                "types":["movie","series","tv"],
                "resources":[
                  {"name":"stream","types":["movie","series","tv"],"idPrefixes":["tt","pp-live:"]},
                  {"name":"meta","types":["tv","movie","series"],"idPrefixes":["pp-live:","tt"]},
                  {"name":"subtitles","types":["movie","series"],"idPrefixes":["tt"]}
                ],"catalogs":[]}""",
            ),
            "https://pengu.uk",
        )
        assertTrue(pengu.supportsStreams)
        assertTrue(pengu.supportsMeta)
        assertTrue(pengu.supportsSubtitles)
        assertEquals(listOf("movie", "series", "tv"), pengu.streamTypes)
        assertTrue("pp-live:" in pengu.streamIdPrefixes)

        // Sloppy variant: single-string types/idPrefixes instead of arrays.
        val sloppy = StremioAddonClient.parseStremioManifest(
            JSONObject(
                """{"id":"com.example.sloppy","name":"Sloppy",
                "types":"movie","idPrefixes":"tt",
                "resources":[{"name":"stream","types":"series","idPrefixes":"tt"}],
                "catalogs":[]}""",
            ),
            "https://addon.example",
        )
        assertTrue(sloppy.supportsStreams)
        assertEquals(listOf("series"), sloppy.streamTypes)
        assertEquals(listOf("tt"), sloppy.streamIdPrefixes)
    }

    @Test
    fun `pickStreamTypeAndId keeps tv type for live channels`() {
        val addon = StremioAddonConfig(
            id = "com.penguplay",
            name = "PenguPlay",
            baseUrl = "https://pengu.uk",
            supportsStreams = true,
            streamTypes = listOf("movie", "series", "tv"),
            streamIdPrefixes = listOf("tt", "pp-live:"),
        )
        val live = MediaItem(
            id = "pp-live:42", title = "Channel", poster = null,
            source = SourceId.ADDON, kind = MediaKind.SERIES, rawType = "tv",
        )
        assertEquals("tv" to "pp-live:42", StremioAddonClient.pickStreamTypeAndId(addon, live))

        val movie = MediaItem(
            id = "tt15398776", title = "Oppenheimer", poster = null,
            source = SourceId.ADDON, kind = MediaKind.MOVIE, imdbId = "tt15398776",
        )
        assertEquals("movie" to "tt15398776", StremioAddonClient.pickStreamTypeAndId(addon, movie))
    }

    @Test
    fun `pickStreamTypeAndId appends season zero specials`() {
        val addon = StremioAddonConfig(
            id = "com.example", name = "Example", baseUrl = "https://example.test",
            supportsStreams = true, streamTypes = listOf("series"),
        )
        val special = MediaItem(
            id = "tt9999999", title = "Show Special", poster = null,
            source = SourceId.ADDON, kind = MediaKind.SERIES, imdbId = "tt9999999",
        )
        assertEquals(
            "series" to "tt9999999:0:3",
            StremioAddonClient.pickStreamTypeAndId(addon, special, season = 0, episode = 3),
        )
    }

    @Test
    fun `resolver cache round trips headers and tolerates legacy entries`() {
        val resolver = StreamResolver()
        val json = resolver.serializeOptions(
            listOf(
                StreamOption(
                    label = "PixelServer",
                    url = "https://pixeldrain.example/api/file/x?download",
                    headers = mapOf("Referer" to "https://page.example/x"),
                ),
            ),
        )
        val back = resolver.deserializeOptions(json)
        assertEquals(1, back.size)
        assertEquals("https://page.example/x", back[0].headers["Referer"])

        // Entries written before headers were serialized: empty headers, no crash.
        val legacy = resolver.deserializeOptions(
            """[{"label":"A","url":"https://cdn.example.com/f.mp4","isHls":false,"prefersMpv":false}]""",
        )
        assertEquals(1, legacy.size)
        assertTrue(legacy[0].headers.isEmpty())
    }

    @Test
    fun `extractEncryptedCandidates is capped`() {
        val html = buildString {
            append("\"").append("B".repeat(9000)).append("\" ")
            repeat(80) { append("\"").append("A".repeat(200)).append("\" ") }
        }
        val candidates = StreamResolver().extractEncryptedCandidates(html)
        assertTrue(candidates.size <= 48)
        assertTrue(candidates.all { it.length <= 8192 })
    }
}
