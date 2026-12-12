package com.dwip.flux

import com.dwip.flux.data.CineproSource
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CineproSourceTest {

    // Live-verified 2026-12-12 against data.vidsrc.sh (movie 27205): the
    // metadata response carries no stream_urls without the &stream_urls flag.
    private val metadataOnlyJson = """
        {"status_code":"200","data":{"title":"Inception 2010","imdb_id":"tt1375666","file_name":"Inception (2010) [1080p]/Inception.2010.1080p.BrRip.x264.YIFY.mp4","stream_urls_api_host":"homemadenaturalcleaningproducts.space","backdrop":"https://image.tmdb.org/t/p/w1280/8ZTVqvKDQ8emSGUEMjsS4yHAwrp.jpg"},"default_subs":[],"thumbnails_url":"https://vidapi.cloud/static/x/thumbnails.vtt"}
    """.trimIndent()

    // Live-verified shape when protection is on: stream_urls is one encrypted
    // base64 string plus a sibling vs.wasm_url (ChaCha20-WASM; not ported).
    private val encryptedJson = """
        {"status_code":"200","data":{"title":"Inception 2010","imdb_id":"tt1375666","file_name":"Inception (2010) [1080p]/Inception.2010.1080p.BrRip.x264.YIFY.mp4","stream_urls_api_host":"homemadenaturalcleaningproducts.space","backdrop":"https://image.tmdb.org/t/p/w1280/8ZTVqvKDQ8emSGUEMjsS4yHAwrp.jpg","stream_urls":"MI7Im9jIzQMQ4zHJhV4B9J0lT6zOqxcumSlxHQ4KS8TAweX1ZpYgq6catVaLmYdlIFJOgUTbneLoidhPwAw/kV/Sq8Hb1XNvYzkl+mwIGHW8BKlh2LXk7X95CbfCfSoCJiTKIlqhB8x7Bxgjmf9cuSuimveM4eeZSFkNlemUQpbhSFYX5K68fXKDrcLkElBPbRWFruccrizUri8HlJfSG3g9wNWpK4j5zjJFewn+Fvw56wC5iteWeBGDfy6JDn2uICsvrZV/wALEMrsqXxqPlXUS8uZFWQd7wAE3ecsuNGQrJM5r3yjmXoAAkz2mF/qCns6jjL8jvA5svDtZOSQfFnb/YZ31JAqMytVFLP5XpMlHgSs4DrNKZr8xxXwzbXlOymAIj84QVJlegg=="},"default_subs":[],"thumbnails_url":"https://vidapi.cloud/static/x/thumbnails.vtt","vs":{"w":5990260,"wasm_url":"https://data.vidsrc.sh/wasm.php?w=5990260&_=1797078291"}}
    """.trimIndent()

    private val plainJson = """
        {
          "status_code": "200",
          "data": {
            "title": "Inception 2010",
            "imdb_id": "tt1375666",
            "file_name": "Inception (2010) [1080p]/Inception.2010.1080p.BrRip.x264.YIFY.mp4",
            "stream_urls": [
              "https://cdn.example-pool.space/plp/abc123",
              "https://cdn.example-pool.space/plp/def456",
              "not-a-url",
              ""
            ]
          },
          "default_subs": [
            {"lang": "English", "code": "en", "url": "https://subs.example/en.vtt"},
            {"lang": "French", "url": "https://subs.example/fr.vtt"},
            {"lang": "Broken", "code": "xx", "url": "ftp://subs.example/xx.vtt"},
            {"code": "de"}
          ]
        }
    """.trimIndent()

    @Test
    fun `vidapi plain array fixture maps direct links, quality from file name, and subs`() {
        val links = CineproSource.VidApi.parseStreamUrlsJson(
            plainJson,
            referer = "https://pool.example/embed/player/movie/27205?vs=t",
        )

        assertEquals(2, links.size)
        val first = links[0]
        assertEquals("Inception.2010.1080p.BrRip.x264.YIFY.mp4", first.label)
        assertEquals("https://cdn.example-pool.space/plp/abc123", first.directUrl)
        assertEquals(first.url, first.directUrl)
        assertEquals("1080p", first.quality)
        assertEquals("cdn.example-pool.space", first.host)
        assertEquals("CinePro · VidSrc", first.sourceLabel)
        assertFalse(first.directIsHls)
        assertEquals(
            "https://pool.example/embed/player/movie/27205?vs=t",
            first.directHeaders["Referer"],
        )

        // English (code) + French (lang fallback, truncated to 3) survive;
        // the ftp URL and the url-less entry are dropped.
        assertEquals(2, first.subtitles.size)
        assertEquals("en", first.subtitles[0].lang)
        assertEquals("https://subs.example/en.vtt", first.subtitles[0].url)
        assertEquals("fre", first.subtitles[1].lang)
        assertEquals(first.subtitles, links[1].subtitles)
    }

    @Test
    fun `vidapi numeric status_code 200 is tolerated`() {
        val json = plainJson.replace("\"status_code\": \"200\"", "\"status_code\": 200")
        val links = CineproSource.VidApi.parseStreamUrlsJson(json, referer = "")
        assertEquals(2, links.size)
        assertTrue(links.all { it.directHeaders.isEmpty() })
    }

    @Test
    fun `vidapi encrypted, metadata-only, 404 and junk payloads fail closed`() {
        // Protection on: encrypted string + vs.wasm_url -> empty ( documented WASM limit).
        assertTrue(CineproSource.VidApi.parseStreamUrlsJson(encryptedJson, "https://pool.example/").isEmpty())
        // Live-verified shapes without usable stream_urls.
        assertTrue(CineproSource.VidApi.parseStreamUrlsJson(metadataOnlyJson, "").isEmpty())
        assertTrue(CineproSource.VidApi.parseStreamUrlsJson("""{"status_code":404}""", "").isEmpty())
        assertTrue(CineproSource.VidApi.parseStreamUrlsJson("""{"status_code":"403","error":"invalid api token"}""", "").isEmpty())
        for (bad in listOf("", "not json", "{}", """{"data":{}}""", """{"status_code":"200","data":{"stream_urls":[123,true,null]}}""")) {
            assertTrue("input=$bad", CineproSource.VidApi.parseStreamUrlsJson(bad, "").isEmpty())
        }
    }

    @Test
    fun `vidapi url builders match upstream shapes`() {
        assertEquals(
            "https://streamdata.vaplayer.ru/api.php?tmdb=27205&type=movie",
            CineproSource.VidApi.buildLegacyUrl("27205", isSeries = false, season = null, episode = null),
        )
        assertEquals(
            "https://streamdata.vaplayer.ru/api.php?tmdb=1396&type=tv&season=1&episode=1",
            CineproSource.VidApi.buildLegacyUrl("1396", isSeries = true, season = 1, episode = 1),
        )
        assertEquals(
            "https://vsembed.ru/vs_src.php?type=movie&id=27205",
            CineproSource.VidApi.buildVsSrcUrl("27205", isSeries = false, season = null, episode = null),
        )
        assertEquals(
            "https://vsembed.ru/vs_src.php?type=tv&id=1396&season=1&episode=1",
            CineproSource.VidApi.buildVsSrcUrl("1396", isSeries = true, season = 1, episode = 1),
        )
        assertEquals(
            "https://vsembed.ru/embed/movie?tmdb=27205",
            CineproSource.VidApi.buildEmbedUrl("27205", isSeries = false, season = null, episode = null),
        )
        assertEquals(
            "https://vsembed.ru/embed/tv?tmdb=1396&season=1&episode=1",
            CineproSource.VidApi.buildEmbedUrl("1396", isSeries = true, season = 1, episode = 1),
        )
    }

    @Test
    fun `vidapi vs_src and player-object extraction follow the live chain`() {
        // Live-verified gate response shape.
        val gate = """{"src":"https://stellarconductornexus.com/embed/movie/27205?vs=tok123"}"""
        assertEquals(
            "https://stellarconductornexus.com/embed/movie/27205?vs=tok123",
            CineproSource.VidApi.parseVsSrcJson(gate),
        )
        assertNull(CineproSource.VidApi.parseVsSrcJson("""{"src":"/relative"}"""))
        assertNull(CineproSource.VidApi.parseVsSrcJson("{}"))
        assertNull(CineproSource.VidApi.parseVsSrcJson("not json"))

        // Landing CFG uses \u0026 escapes; braces inside quoted values must not
        // terminate the object early.
        val landing = """
            <script>window.CFG = {"metaApi":"https://data.vidsrc.sh/api.php?type=movie\u0026tmdb=27205","playerUrl":"/embed/player/movie/{brace}/27205?vs=t","epLabel":"} tricky"};</script>
        """.trimIndent()
        val cfg = CineproSource.VidApi.extractJsObject(landing, "CFG")
        assertEquals(
            "https://data.vidsrc.sh/api.php?type=movie&tmdb=27205",
            cfg?.optString("metaApi"),
        )
        assertEquals("/embed/player/movie/{brace}/27205?vs=t", cfg?.optString("playerUrl"))

        // Player CONFIG: api + single-use apiToken.
        val player = """<script>window.CONFIG = {"api":"https://data.vidsrc.sh/api.php?type=movie\u0026tmdb=27205\u0026stream_urls","apiToken":"tok-abc"};</script>"""
        val config = CineproSource.VidApi.extractJsObject(player, "CONFIG")
        assertEquals(
            "https://data.vidsrc.sh/api.php?type=movie&tmdb=27205&stream_urls",
            config?.optString("api"),
        )
        assertEquals("tok-abc", config?.optString("apiToken"))

        assertNull(CineproSource.VidApi.extractJsObject("<html>no config here</html>", "CONFIG"))
        assertNull(CineproSource.VidApi.extractJsObject("", "CONFIG"))
        assertNull(CineproSource.VidApi.extractJsObject("""window.CONFIG = {"api":"unterminated""", "CONFIG"))

        // Relative player URLs resolve against the gate origin; absolute pass through.
        assertEquals(
            "https://stellarconductornexus.com/embed/player/movie/27205?vs=t",
            CineproSource.VidApi.resolveAgainst(
                "https://stellarconductornexus.com/embed/movie/27205?vs=g",
                "/embed/player/movie/27205?vs=t",
            ),
        )
        assertEquals(
            "https://other.example/p",
            CineproSource.VidApi.resolveAgainst("https://pool.example/e", "https://other.example/p"),
        )
    }

    @Test
    fun `vidrock encryptItemId matches live-verified vectors`() {
        // Vectors captured from the live vidrock.net route (AES-CBC, fixed IV):
        // GET /api/movie/<enc> answered 200 JSON for these encodings.
        assertEquals("suHqth6os9zgCL5PoU5HNQ", CineproSource.VidRock.encryptItemId("27205"))
        assertEquals("qErwS62hJBj6_QguqtJEZQ", CineproSource.VidRock.encryptItemId("603692"))
        assertEquals("8VZLvwN8RHHCbhvENs8kjg", CineproSource.VidRock.encryptItemId("1396_1_1"))

        assertEquals(
            "https://vidrock.net/api/movie/suHqth6os9zgCL5PoU5HNQ",
            CineproSource.VidRock.buildStreamsUrl("27205", isSeries = false, season = null, episode = null),
        )
        assertEquals("1396_1_1", CineproSource.VidRock.buildItemId("1396", isSeries = true, season = 1, episode = 1))
        assertEquals(
            "https://sub.vdrk.site/v2/movie/27205",
            CineproSource.VidRock.buildSubtitlesUrl("27205", isSeries = false, season = null, episode = null),
        )
        assertEquals(
            "https://sub.vdrk.site/v2/tv/1396/1/1",
            CineproSource.VidRock.buildSubtitlesUrl("1396", isSeries = true, season = 1, episode = 1),
        )
    }

    @Test
    fun `vidrock server skeleton fixture skips blank urls and sorts by name`() {
        // Live-verified skeleton: every named server present, urls empty.
        val skeleton = """
            {"Nova":{"url":"","language":"","flag":"","type":""},"Atlas":{"url":"","language":"","flag":"","type":""}}
        """.trimIndent()
        assertTrue(CineproSource.VidRock.parseServersJson(skeleton).isEmpty())

        val mixed = """
            {
              "Nova": {"url": "https://cdn.example/nova.m3u8", "language": "English", "type": "hls"},
              "Atlas": {"url": "", "language": "", "type": ""},
              "Broken": "not-an-object",
              "Astra": {"url": "https://hls2.vdrk.site/x.m3u8", "language": "Hindi", "type": "hls"}
            }
        """.trimIndent()
        val servers = CineproSource.VidRock.parseServersJson(mixed)
        assertEquals(listOf("Astra", "Nova"), servers.map { it.name })
        assertEquals("English", servers[1].language)
        assertEquals("hls", servers[1].type)

        for (bad in listOf("", "not json", "[]", "null")) {
            assertTrue("input=$bad", CineproSource.VidRock.parseServersJson(bad).isEmpty())
        }
    }

    @Test
    fun `vidrock cdn unwrap, quality and subtitle fixtures`() {
        val cdn = """
            [
              {"url": "https://proxy.vidrock.store/https%3A%2F%2Fcdn.example%2Fv%2F1080.m3u8", "resolution": "1080"},
              {"url": "https://cdn.example/plain.mp4", "resolution": 720},
              {"url": "", "resolution": "480"},
              {"resolution": "360"}
            ]
        """.trimIndent()
        val parsed = CineproSource.VidRock.parseCdnJson(cdn)
        assertEquals(2, parsed.size)
        assertEquals("1080", parsed[0].second)
        assertEquals("720", parsed[1].second)

        assertEquals(
            "https://cdn.example/v/1080.m3u8",
            CineproSource.VidRock.unwrapProxyUrl(parsed[0].first),
        )
        assertEquals(
            "https://cdn.example/plain.mp4",
            CineproSource.VidRock.unwrapProxyUrl("https://cdn.example/plain.mp4"),
        )
        // '+' inside the encoded path stays literal (decodeURIComponent semantics).
        assertEquals(
            "https://cdn.example/a+b.mp4",
            CineproSource.VidRock.unwrapProxyUrl(
                "https://proxy.vidrock.store/https%3A%2F%2Fcdn.example%2Fa+b.mp4",
            ),
        )

        assertEquals("1080p", CineproSource.VidRock.qualityFromResolution("1080"))
        assertEquals("720p", CineproSource.VidRock.qualityFromResolution("720p"))
        assertEquals("4K", CineproSource.VidRock.qualityFromResolution("2160"))
        assertNull(CineproSource.VidRock.qualityFromResolution("unknown"))

        // Live-verified subtitle shape.
        val subs = CineproSource.VidRock.parseSubtitlesJson(
            """[{"label":"English","file":"https://cache.vdrk.site/v3/movie/27205/English.vtt"},{"label":"French","file":"https://cache.vdrk.site/v3/movie/27205/French.vtt"},{"label":"Broken","file":""},{"file":123}]""",
        )
        assertEquals(2, subs.size)
        assertEquals("eng", subs[0].lang)
        assertEquals("https://cache.vdrk.site/v3/movie/27205/English.vtt", subs[0].url)
        assertTrue(subs[0].source.contains("English"))
        assertEquals("fre", subs[1].lang)
        assertTrue(CineproSource.VidRock.parseSubtitlesJson("not json").isEmpty())
    }

    @Test
    fun `cinesu manifest urls match upstream pattern`() {
        assertEquals(
            "https://cine.su/v1/stream/master/movie/27205.m3u8",
            CineproSource.CineSu.buildManifestUrl("27205", isSeries = false, season = null, episode = null),
        )
        assertEquals(
            "https://cine.su/v1/stream/master/tv/1396/1/1.m3u8",
            CineproSource.CineSu.buildManifestUrl("1396", isSeries = true, season = 1, episode = 1),
        )
    }

    @Test
    fun `icefy urls and stream fixture, degraded error shape fails closed`() {
        assertEquals(
            "https://streams.icefy.top/movie/27205",
            CineproSource.Icefy.buildApiUrl("27205", isSeries = false, season = null, episode = null),
        )
        assertEquals(
            "https://streams.icefy.top/tv/1396/1/1",
            CineproSource.Icefy.buildApiUrl("1396", isSeries = true, season = 1, episode = 1),
        )
        assertEquals(
            "https://cdn.example/stream.m3u8?tok=1",
            CineproSource.Icefy.parseStreamJson("""{"stream":"https://cdn.example/stream.m3u8?tok=1"}"""),
        )
        // Live-verified degraded answer for every tested id.
        assertNull(CineproSource.Icefy.parseStreamJson("""{"error":"No suitable backup"}"""))
        assertNull(CineproSource.Icefy.parseStreamJson("""{"stream":""}"""))
        assertNull(CineproSource.Icefy.parseStreamJson("""{"stream":"ftp://cdn.example/x"}"""))
        assertNull(CineproSource.Icefy.parseStreamJson("not json"))
    }

    @Test
    fun `tmdb id normalization accepts bare and prefixed ids, rejects imdb and junk`() {
        assertEquals("27205", CineproSource.normalizeTmdbId("27205"))
        assertEquals("27205", CineproSource.normalizeTmdbId(" tmdb:27205 "))
        assertEquals("27205", CineproSource.normalizeTmdbId("tmdb/27205"))
        assertEquals("27205", CineproSource.normalizeTmdbId("TMDB:27205"))
        assertNull(CineproSource.normalizeTmdbId("tt1375666"))
        assertNull(CineproSource.normalizeTmdbId("TT1375666"))
        assertNull(CineproSource.normalizeTmdbId(""))
        assertNull(CineproSource.normalizeTmdbId(null))
        assertNull(CineproSource.normalizeTmdbId("27205x"))
        assertNull(CineproSource.normalizeTmdbId("1234567890123")) // >12 digits
        assertNull(CineproSource.normalizeTmdbId("movie/27205"))
    }

    @Test
    fun `findForMeta without tmdb id or with series lacking episode fails closed without network`() = runTest {
        assertTrue(CineproSource.findForMeta(imdbId = "tt1375666", tmdbId = null, title = "Inception").isEmpty())
        assertTrue(CineproSource.findForMeta(imdbId = null, tmdbId = "tt1375666", title = "Inception").isEmpty())
        assertTrue(CineproSource.findForMeta(tmdbId = "", title = "Inception").isEmpty())
        assertTrue(
            CineproSource.findForMeta(
                tmdbId = "1396",
                title = "Breaking Bad",
                isSeries = true,
                season = 1,
                episode = null,
            ).isEmpty(),
        )
        assertTrue(
            CineproSource.findForMeta(
                tmdbId = "1396",
                title = "Breaking Bad",
                isSeries = true,
                season = 0,
                episode = 1,
            ).isEmpty(),
        )
    }

    @Test
    fun `scalar helpers tolerate numbers, blanks and nulls`() {
        val obj = org.json.JSONObject("""{"n":200,"s":"200","b":true,"x":null,"e":""}""")
        assertEquals("200", CineproSource.scalarString(obj, "n"))
        assertEquals("200", CineproSource.scalarString(obj, "s"))
        assertEquals("true", CineproSource.scalarString(obj, "b"))
        assertNull(CineproSource.scalarString(obj, "x"))
        assertNull(CineproSource.scalarString(obj, "e"))
        assertNull(CineproSource.scalarString(obj, "missing"))

        assertTrue(CineproSource.isHttpUrl(" https://cdn.example/x "))
        assertFalse(CineproSource.isHttpUrl("ftp://cdn.example/x"))
        assertFalse(CineproSource.isHttpUrl(null))
        assertEquals("https://pool.example:8443", CineproSource.originOf("https://pool.example:8443/embed/x?y=1"))
        assertEquals("a%20b%26c", CineproSource.encodeQuery("a b&c"))
    }
}
