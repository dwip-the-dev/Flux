package com.dwip.flux

import com.dwip.flux.data.AutoSubSyncEngine
import com.dwip.flux.data.ChapterInfo
import com.dwip.flux.data.CinemetaSource
import com.dwip.flux.data.CloudStreamClient
import com.dwip.flux.data.DebridItemKind
import com.dwip.flux.data.DebridProvider
import com.dwip.flux.data.DebridResolver
import com.dwip.flux.data.DeviceCapabilities
import com.dwip.flux.data.DeviceVideoCapabilities
import com.dwip.flux.data.FileLink
import com.dwip.flux.data.FourKhdhubSource
import com.dwip.flux.data.Hdhub4uSource
import com.dwip.flux.data.HouseholdProfile
import com.dwip.flux.data.IntroSkipClient
import com.dwip.flux.data.IntroSkipKind
import com.dwip.flux.data.MediaItem
import com.dwip.flux.data.MediaKind
import com.dwip.flux.data.NuvioPluginClient
import com.dwip.flux.data.NuvioPluginEngine
import com.dwip.flux.data.SimklAndListsClient
import com.dwip.flux.data.SongIdClient
import com.dwip.flux.data.SourceId
import com.dwip.flux.data.StreamResolver
import com.dwip.flux.data.StremioAddonClient
import com.dwip.flux.data.TmdbPersonClient
import com.dwip.flux.data.TorrentHttpRange
import com.dwip.flux.data.TraktClient
import com.dwip.flux.data.Util
import com.dwip.flux.data.VadAudioChunk
import kotlin.math.abs
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class ScraperUnitTest {

    private val resolver = StreamResolver()

    private fun b64(s: String): String =
        Base64.getEncoder().encodeToString(s.toByteArray(Charsets.UTF_8))

    private fun rot13(s: String): String = buildString {
        for (c in s) {
            append(
                when (c) {
                    in 'a'..'z' -> 'a' + (c - 'a' + 13) % 26
                    in 'A'..'Z' -> 'A' + (c - 'A' + 13) % 26
                    else -> c
                },
            )
        }
    }

    @Test
    fun `decodes greenmotors rot13 payload via s() pattern`() = runTest {
        val target = "https://hubcloud.mov/drive/toop81ltwldsot0"
        val json = """{"w":10,"l":"https://greenmotors.cc/x/","o":"${b64(target)}"}"""
        val payload = b64(b64(rot13(b64(json))))
        val html = """<script>s('o','$payload',180000);</script>"""

        val resolved = resolver.resolveRedirectorHtml(html, "https://greenmotors.cc/?id=1")
        assertEquals(target, resolved)
    }

    @Test
    fun `decodes ck() payload without rot13`() = runTest {
        val target = "https://hubcloud.one/drive/abc123"
        val json = """{"o":"${b64(target)}"}"""
        val payload = b64(b64(json))
        val html = """<script>ck('_wp_http_1','$payload')</script>"""

        val resolved = resolver.resolveRedirectorHtml(html, "https://gadgetsweb.xyz/?id=1")
        assertEquals(target, resolved)
    }

    @Test
    fun `decodes triple base64 payload`() = runTest {
        val target = "https://hubdrive.blog/file/999"
        val json = """{"o":"${b64(target)}"}"""
        val payload = b64(b64(b64(json)))
        val html = """<script>localStorage.setItem('o','$payload')</script>"""

        val resolved = resolver.resolveRedirectorHtml(html, "https://gadgetsweb.xyz/?id=2")
        assertEquals(target, resolved)
    }

    @Test
    fun `decodes hubcdn r= base64 link parameter`() {
        val inner = "https://hubcdn.club/dl/?link=https://pub-49bc80.r2.dev/3eb53589"
        val html = """<script>var reurl = "https://inventoryidea.com/?r=${b64(inner)}";</script>"""
        assertEquals("https://pub-49bc80.r2.dev/3eb53589", resolver.decodeHubCdn(html))
        assertTrue(Util.isDirectMedia("https://pub-49bc80.r2.dev/3eb53589"))
    }

    @Test
    fun `parses hubcloud gamerxyt server buttons in priority order`() {
        val watchInner = b64("https://r2.cloudflarestorage.com/hub3/movie.mkv")
        val html = """
            <html><body>
              <a href="https://pixeldrain.dev/u/abc123">Download [PixelServer : 2]</a>
              <a href="https://6273.r2.cloudflarestorage.com/hub/file.mkv">Download [FSL Server]</a>
              <a href="https://5561.r2.cloudflarestorage.com/hub3/file.mkv">Download [FSLv2 Server]</a>
              <a href="https://hubcloud.mov/drive/t3dl.php?id=xyz">Download [T3 Server]</a>
              <a href="https://hbplay.pages.dev/?u=$watchInner">Watch Online</a>
              <a href="https://example.com/archive.zip">Download Zip</a>
            </body></html>
        """.trimIndent()

        val options = resolver.parseServerPage(html, "https://gamerxyt.com/hubcloud.php")
        assertEquals(5, options.size)
        assertEquals("HubCloud · FSLv2", options[0].label)
        assertEquals("HubCloud · FSL", options[1].label)
        assertEquals("HubCloud · T3 Server", options[2].label)
        assertEquals("PixelServer", options[3].label)
        assertTrue(options[3].url.startsWith("https://pixeldrain.dev/api/file/abc123"))
        assertEquals("Watch Online", options[4].label)
        assertFalse(options.any { it.url.endsWith(".zip") })
    }

    @Test
    fun `device aware comparator prefers 1080p over 4K when hardware lacks 4K Main10`() {
        val f4k = FileLink("4K 10bit HEVC", "https://a", quality = "4K", likelyHevc10Bit = true)
        val f1080 = FileLink("1080p x264", "https://b", quality = "1080p", likelyHevc10Bit = false)
        val f720 = FileLink("720p x264", "https://c", quality = "720p", likelyHevc10Bit = false)

        val no4kSorted = listOf(f4k, f720, f1080).sortedWith(Util.fileComparator(decodes4kMain10 = false))
        assertEquals("1080p", no4kSorted.first().quality)

        val with4kSorted = listOf(f720, f1080, f4k).sortedWith(Util.fileComparator(decodes4kMain10 = true))
        assertEquals("4K", with4kSorted.first().quality)
    }

    @Test
    fun `cinemeta catalog and meta parser extracts series episodes and cast`() {
        val catJson = """
            {
              "metas": [
                {
                  "id": "tt0903747",
                  "imdb_id": "tt0903747",
                  "type": "series",
                  "name": "Breaking Bad",
                  "releaseInfo": "2008-2013",
                  "imdbRating": "9.5",
                  "genres": ["Crime", "Drama"]
                }
              ]
            }
        """.trimIndent()
        val items = CinemetaSource.parseCatalogJson(catJson, MediaKind.SERIES)
        assertEquals(1, items.size)
        assertEquals("tt0903747", items[0].imdbId)
        assertEquals(MediaKind.SERIES, items[0].kind)
        assertEquals("2008", items[0].year)

        val metaJson = """
            {
              "meta": {
                "id": "tt0903747",
                "type": "series",
                "name": "Breaking Bad",
                "description": "A chemistry teacher diagnosed with cancer turns to manufacturing meth.",
                "cast": ["Bryan Cranston", "Aaron Paul"],
                "videos": [
                  { "id": "tt0903747:1:1", "season": 1, "episode": 1, "title": "Pilot" },
                  { "id": "tt0903747:1:2", "season": 1, "episode": 2, "title": "Cat's in the Bag..." }
                ]
              }
            }
        """.trimIndent()
        val detail = CinemetaSource.parseMetaJson(metaJson, items[0])
        assertEquals(2, detail.episodes.size)
        assertEquals("Pilot", detail.episodes[0].title)
        assertEquals(listOf("Bryan Cranston", "Aaron Paul"), detail.cast)
    }

    @Test
    fun `hdhub4u search json rewrites stale domain to active base`() {
        val json = """
            {
              "hits": [
                {
                  "document": {
                    "imdb_id": "tt16539454",
                    "permalink": "https://new2.hdhub4u.free/pushpa-2-2024/",
                    "post_title": "Pushpa 2 (2024) 1080p Dual Audio",
                    "post_thumbnail": "https://catimages.org/pushpa.jpg"
                  }
                }
              ]
            }
        """.trimIndent()

        val results = Hdhub4uSource.parseSearchJson(json, "https://new17.hdhub4u.cl")
        assertEquals(1, results.size)
        assertEquals("https://new17.hdhub4u.cl/pushpa-2-2024/", results[0].id)
        assertEquals("tt16539454", results[0].imdbId)
    }

    @Test
    fun `4khdhub parseCards and parseDetail extract cards and greenmotors links`() {
        val searchHtml = """
            <html><body>
              <a href="/inception-movie-509/" class="movie-card">
                <div class="movie-card-image">
                  <span class="quality-badge">4K</span>
                  <img src="https://image.tmdb.org/t/p/w500/inc.jpg" alt="Inception" />
                </div>
                <div class="movie-card-content">
                  <h3 class="movie-card-title">Inception</h3>
                  <p class="movie-card-meta">2010</p>
                </div>
              </a>
            </body></html>
        """.trimIndent()

        val cards = FourKhdhubSource.parseCards(Jsoup.parse(searchHtml, "https://4khdhub.one/"))
        assertEquals(1, cards.size)
        assertEquals("https://4khdhub.one/inception-movie-509/", cards[0].id)

        val detailHtml = """
            <html><body>
              <h1>Inception (2010)</h1>
              <div class="download-item">
                <span class="file-title">Inception 2160p BluRay</span>
                <span class="badge-size">12.5 GB</span>
                <a href="https://greenmotors.club/?id=hc1">Download HubCloud</a>
                <a href="https://greenmotors.club/?id=hd1">Download HubDrive</a>
              </div>
            </body></html>
        """.trimIndent()
        val detail = FourKhdhubSource.parseDetail(
            Jsoup.parse(detailHtml, "https://4khdhub.one/inception-movie-509/"),
            cards[0],
        )
        assertNotNull(detail)
        assertEquals(2, detail.files.size)
        assertEquals("4K", detail.files[0].quality)
    }

    @Test
    fun `stremio addons normalize urls and parse rich tmdb cast photos`() {
        assertEquals(
            "https://94c8cb9f702d-tmdb-addon.baby-beamup.club",
            StremioAddonClient.normalizeAddonBaseUrl("stremio://94c8cb9f702d-tmdb-addon.baby-beamup.club/manifest.json"),
        )
        assertTrue(StremioAddonClient.defaultAddons().size >= 8)

        val metaJson = """
            {
              "meta": {
                "id": "tmdb:27205",
                "imdb_id": "tt1375666",
                "type": "movie",
                "name": "Inception",
                "ageRating": "PG-13",
                "awards": "Won 4 Oscars",
                "app_extras": {
                  "cast": [
                    {"name": "Leonardo DiCaprio", "character": "Dom Cobb", "photo": "https://image.tmdb.org/t/p/w276_and_h350_face/leo.jpg"}
                  ]
                }
              }
            }
        """.trimIndent()
        val detail = CinemetaSource.parseMetaJson(
            metaJson,
            MediaItem(id = "tmdb:27205", title = "Inception", poster = null, source = SourceId.ADDON),
        )
        assertEquals("tt1375666", detail.item.imdbId)
        assertEquals("PG-13", detail.ageRating)
        assertEquals("Won 4 Oscars", detail.awards)
        assertEquals(1, detail.castMembers.size)
        assertEquals("Dom Cobb", detail.castMembers[0].role)
        assertEquals("https://image.tmdb.org/t/p/w276_and_h350_face/leo.jpg", detail.castMembers[0].photo)
    }

    @Test
    fun `parses torrentio manifest resources and torrent infoHash plus debrid http streams`() {
        val manifestJson = JSONObject(
            """
            {
              "id": "com.stremio.torrentio.addon",
              "name": "Torrentio",
              "types": ["movie", "series", "anime"],
              "idPrefixes": ["tt", "kitsu"],
              "resources": ["stream"]
            }
            """.trimIndent(),
        )
        val norm = StremioAddonClient.normalizeAddonUrl("stremio://torrentio.strem.fun/sort=quality|realdebrid=XYZ/manifest.json?flag=1")
        assertNotNull(norm)
        assertEquals("https://torrentio.strem.fun/sort=quality|realdebrid=XYZ", norm?.baseUrl)
        assertEquals("?flag=1", norm?.querySuffix)

        val addon = StremioAddonClient.parseStremioManifest(manifestJson, norm!!.baseUrl, norm.querySuffix)
        assertTrue(addon.supportsStreams)
        assertEquals(listOf("movie", "series", "anime"), addon.streamTypes)
        assertEquals(listOf("tt", "kitsu"), addon.streamIdPrefixes)
        assertEquals(
            "https://torrentio.strem.fun/sort=quality|realdebrid=XYZ/stream/movie/tt1375666.json?flag=1",
            addon.buildEndpointUrl("/stream/movie/tt1375666.json"),
        )

        val streamsJson = """
            {
              "streams": [
                {
                  "name": "Torrentio\n4k HDR",
                  "title": "Inception 2010 2160p BluRay x265\n👤 330 💾 8.91 GB ⚙️ 1337x",
                  "infoHash": "0123456789abcdef0123456789abcdef01234567",
                  "fileIdx": 0,
                  "sources": ["tracker:udp://tracker.opentrackr.org:1337/announce"],
                  "behaviorHints": {
                    "filename": "Inception.2010.2160p.mkv",
                    "videoSize": 9567039488
                  }
                },
                {
                  "name": "[RD+] Torrentio\n1080p",
                  "description": "Inception 2010 1080p WEB-DL · 4.20 GB",
                  "url": "https://torrentio.strem.fun/resolve/realdebrid/KEY/HASH/null/0/file.mkv",
                  "behaviorHints": {
                    "proxyHeaders": { "request": { "Referer": "https://example.com" } }
                  },
                  "subtitles": [
                    { "id": "en1", "url": "https://subs.example.com/en.vtt", "lang": "eng" }
                  ]
                }
              ]
            }
        """.trimIndent()

        val links = StremioAddonClient.parseStreamsJson(streamsJson, "Torrentio")
        assertEquals(2, links.size)

        val p2p = links[0]
        assertTrue(p2p.isTorrent)
        assertEquals("4K", p2p.quality)
        assertEquals("8.91 GB", p2p.size)
        assertEquals(330, p2p.seeders)
        assertEquals("1337x", p2p.trackerSource)
        assertTrue(p2p.url.startsWith("magnet:?xt=urn:btih:0123456789abcdef"))
        assertEquals(0, p2p.fileIdx)

        val debrid = links[1]
        assertFalse(debrid.isTorrent)
        assertEquals("1080p", debrid.quality)
        assertEquals("4.20 GB", debrid.size)
        assertEquals("https://example.com", debrid.directHeaders["Referer"])
        assertEquals(1, debrid.subtitles.size)
        assertEquals("eng", debrid.subtitles[0].lang)
    }

    @Test
    fun `parses imdb parental guide advisories and stremio external subtitles`() {
        val html = """
            <html><body>
              <section id="advisory-violence"><span class="ipl-status-pill">Severe</span></section>
              <section id="advisory-frightening"><span class="ipl-status-pill">Severe</span></section>
              <section id="advisory-nudity"><span class="ipl-status-pill">Mild</span></section>
              <section id="advisory-profanity"><span class="ipl-status-pill">Moderate</span></section>
              <section id="advisory-alcohol"><span class="ipl-status-pill">None</span></section>
            </body></html>
        """.trimIndent()
        val advisories = StremioAddonClient.parseParentalGuideHtml(html)
        assertEquals(4, advisories.size)
        assertEquals("Violence", advisories[0].category)
        assertEquals("Severe", advisories[0].severity)
        assertEquals("Nudity", advisories[2].category)
        assertEquals("Mild", advisories[2].severity)

        val subsJson = """
            {
              "subtitles": [
                { "id": "sub1", "url": "https://opensubtitles-v3.strem.io/sub/1.srt", "lang": "eng" },
                { "id": "sub2", "url": "https://opensubtitles-v3.strem.io/sub/2.srt", "lang": "ara" }
              ]
            }
        """.trimIndent()
        val subs = StremioAddonClient.parseSubtitlesJson(subsJson, "OpenSubtitles v3")
        assertEquals(2, subs.size)
        assertEquals("OpenSubtitles v3", subs[0].source)
        assertEquals("ara", subs[1].lang)
    }

    @Test
    fun `parses trakt sync payloads and cloudstream plugin manifests`() {
        val watchedMovies = TraktClient.parseWatchedMoviesJson(
            """[{"movie":{"ids":{"imdb":"tt1375666"}}}]""",
        )
        assertEquals(setOf("tt1375666"), watchedMovies)

        val watchedShows = TraktClient.parseWatchedShowsJson(
            """[{"show":{"ids":{"imdb":"tt0903747"}},"seasons":[{"number":1,"episodes":[{"number":1},{"number":2}]}]}]""",
        )
        assertEquals(setOf("S01E01", "S01E02"), watchedShows["tt0903747"])

        val ratings = TraktClient.parseRatingsJson(
            """[{"rating":8,"type":"movie","movie":{"ids":{"imdb":"tt1375666"}}}]""",
        )
        assertEquals(8, ratings["tt1375666"])

        val watchlist = TraktClient.parseWatchlistJson(
            """[{"type":"movie","movie":{"title":"Inception","year":2010,"ids":{"imdb":"tt1375666"}}}]""",
        )
        assertEquals(1, watchlist.size)
        assertEquals("Inception", watchlist[0].title)

        val playback = TraktClient.parsePlaybackJson(
            """[{"progress":42.5,"type":"episode","show":{"title":"Dexter","year":2021,"ids":{"imdb":"tt14164730"}},"episode":{"season":1,"number":4,"title":"H Is for Hero"}}]""",
        )
        assertEquals(1, playback.size)
        assertEquals("S1 E4", playback[0].episodeLabel)
        assertEquals("H Is for Hero", playback[0].episodeTitle)

        val csRepo = """{"name":"Hexated Repo","manifestVersion":1,"pluginLists":["https://example.com/plugins.json"]}"""
        assertTrue(CloudStreamClient.looksLikeCloudStreamRepo(csRepo, "https://example.com/repo.json"))
        val csPluginsJson = """[{"name":"SuperStream","internalName":"SuperStream","url":"https://example.com/SuperStream.cs3","language":"en","tvTypes":["Movie","TvSeries"],"status":1}]"""
        val csPlugins = CloudStreamClient.parsePluginsArrayJson(csPluginsJson, "Hexated Repo", "https://example.com/repo.json")
        assertEquals(1, csPlugins.size)
        assertEquals("SuperStream", csPlugins[0].name)
        assertEquals("https://example.com/SuperStream.cs3", csPlugins[0].pluginUrl)
    }

    @Test
    fun `parses nuvio repository manifest and executes JS scraper in QuickJS engine`() = runTest {
        val repoJson = """
            {
              "name": "Yoru's Repo",
              "version": "1.0.0",
              "scrapers": [
                {
                  "id": "vixsrc",
                  "name": "VixSrc",
                  "description": "Fast direct HLS",
                  "supportedTypes": ["movie", "tv"],
                  "filename": "providers/vixsrc.js",
                  "enabled": true
                }
              ]
            }
        """.trimIndent()

        val (repoName, plugins) = NuvioPluginClient.parseRepoManifest(
            repoJson,
            "https://raw.githubusercontent.com/tapframe/nuvio-providers/main/manifest.json",
        )
        assertEquals("Yoru's Repo", repoName)
        assertEquals(1, plugins.size)
        assertEquals(
            "https://raw.githubusercontent.com/tapframe/nuvio-providers/main/providers/vixsrc.js",
            plugins[0].scriptUrl,
        )

        val samplePluginJs = """
            const cheerio = require("cheerio-without-node-native");
            function getStreams(tmdbId, mediaType, season, episode) {
              const $ = cheerio.load("<div class='item'><a href='https://cdn.example.com/stream/" + tmdbId + ".m3u8' data-q='1080p'>Play " + mediaType + "</a></div>");
              const out = [];
              $(".item a").each((_, el) => {
                const href = $(el).attr("href");
                const q = $(el).data("q");
                out.push({
                  name: "SampleNuvio",
                  title: $(el).text() + " " + q + " 1.4 GB",
                  url: href
                });
              });
              return Promise.resolve(out);
            }
            module.exports = { getStreams };
        """.trimIndent()

        val rawOut = NuvioPluginEngine.executeGetStreams(
            script = samplePluginJs,
            tmdbId = "27205",
            mediaType = "movie",
            season = null,
            episode = null,
        )
        val parsed = NuvioPluginClient.parsePluginStreamsJson(rawOut, "SampleNuvio")
        assertEquals("Raw JS output was: $rawOut", 1, parsed.size)
        assertEquals("https://cdn.example.com/stream/27205.m3u8", parsed[0].directUrl)
        assertTrue(parsed[0].directIsHls)
        assertEquals("1080p", parsed[0].quality)
        assertEquals("1.4 GB", parsed[0].size)
    }

    @Test
    fun `extracts install manifest url from stremio nuvio and https deep links`() {
        assertEquals(
            "https://torrentio.strem.fun/realdebrid=ABC/manifest.json",
            StremioAddonClient.extractInstallUrlFromIntent("stremio://torrentio.strem.fun/realdebrid=ABC/manifest.json"),
        )
        assertEquals(
            "https://raw.githubusercontent.com/tapframe/nuvio-providers/main/manifest.json",
            StremioAddonClient.extractInstallUrlFromIntent(
                "nuvio://install?url=https%3A%2F%2Fraw.githubusercontent.com%2Ftapframe%2Fnuvio-providers%2Fmain%2Fmanifest.json",
            ),
        )
        assertEquals(
            "https://comet.elfhosted.com/manifest.json",
            StremioAddonClient.extractInstallUrlFromIntent("flux://addon?url=https://comet.elfhosted.com/manifest.json"),
        )
        assertEquals(
            "https://mediafusion.elfhosted.com/manifest.json",
            StremioAddonClient.extractInstallUrlFromIntent("https://mediafusion.elfhosted.com/manifest.json"),
        )
    }

    @Test
    fun `parses torrent HTTP byte ranges and picks best video file`() {
        val full = TorrentHttpRange.parseRangeHeader(null, 1000L)
        assertEquals(0L, full?.start)
        assertEquals(999L, full?.end)
        assertFalse(full!!.partial)

        val openEnd = TorrentHttpRange.parseRangeHeader("bytes=256-", 1000L)
        assertEquals(256L, openEnd?.start)
        assertEquals(999L, openEnd?.end)
        assertTrue(openEnd!!.partial)

        val slice = TorrentHttpRange.parseRangeHeader("bytes=100-199", 1000L)
        assertEquals(100L, slice?.start)
        assertEquals(199L, slice?.end)

        val suffix = TorrentHttpRange.parseRangeHeader("bytes=-128", 1000L)
        assertEquals(872L, suffix?.start)
        assertEquals(999L, suffix?.end)

        val files = listOf(
            "readme.txt" to 1024L,
            "Sample/sample.mkv" to 15_000_000L,
            "Movie.2025.1080p.mkv" to 2_400_000_000L,
        )
        assertEquals(2, TorrentHttpRange.pickBestVideoFile(files, null))
        assertEquals(2, TorrentHttpRange.pickBestVideoFile(files, 0)) // ignores tiny readme even if requested
        assertEquals(1, TorrentHttpRange.pickBestVideoFile(files, 1)) // honors explicit large video fileIdx
    }

    @Test
    fun `unified stream deduplication groups duplicate infoHashes across addons`() {
        val hash = "a1b2c3d4e5f60718293a4b5c6d7e8f9012345678"
        val links = listOf(
            FileLink(
                label = "Torrentio 2160p REMUX",
                url = "magnet:?xt=urn:btih:$hash",
                size = null,
                quality = "4K",
                host = "Torrent",
                sourceLabel = "Torrentio",
                infoHash = hash,
                fileIdx = 0,
                seeders = 42,
            ),
            FileLink(
                label = "MediaFusion 4K HDR",
                url = "magnet:?xt=urn:btih:${hash.uppercase()}&dn=Movie",
                size = "48.2 GB",
                quality = "4K",
                host = "Torrent",
                sourceLabel = "MediaFusion",
                infoHash = hash.uppercase(),
                fileIdx = 0,
                seeders = 128,
            ),
            FileLink(
                label = "KnightCrawler 4K",
                url = "magnet:?xt=urn:btih:$hash",
                size = "48.2 GB",
                quality = "4K",
                host = "Torrent",
                sourceLabel = "KnightCrawler",
                infoHash = hash,
                fileIdx = 0,
                seeders = 85,
            ),
            FileLink(
                label = "Unique 1080p",
                url = "https://cdn.example.com/movie_1080p.mp4",
                quality = "1080p",
                host = "CDN",
                sourceLabel = "Nuvio",
                directUrl = "https://cdn.example.com/movie_1080p.mp4",
            ),
        )
        val merged = Util.deduplicateStreams(links)
        assertEquals(2, merged.size)
        val torrent = merged.first { it.infoHash != null }
        assertEquals(128, torrent.seeders)
        assertEquals("48.2 GB", torrent.size)
        assertTrue(torrent.sourceLabel.contains("MediaFusion"))
        assertTrue(torrent.sourceLabel.contains("Torrentio"))
        assertTrue(torrent.sourceLabel.contains("KnightCrawler"))
    }

    @Test
    fun `parses debrid cloud responses across Real-Debrid TorBox and AllDebrid`() {
        val rdTorrents = """[{"id":"rd1","filename":"Dune.Part.Two.2160p.mkv","hash":"abc","bytes":10737418240,"status":"downloaded","added":"2026-01-02T10:00:00Z","links":["https://real-debrid.com/d/123"]}]"""
        val parsedRd = DebridResolver.parseRealDebridTorrents(rdTorrents)
        assertEquals(1, parsedRd.size)
        assertEquals(DebridProvider.REAL_DEBRID, parsedRd[0].provider)
        assertEquals(DebridItemKind.TORRENT, parsedRd[0].kind)
        assertEquals("https://real-debrid.com/d/123", parsedRd[0].lockedLink)

        val rdDownloads = """[{"id":"dl1","filename":"Movie.mp4","filesize":2147483648,"download":"https://cdn.rd.com/Movie.mp4","generated":"2026-01-03T10:00:00Z"}]"""
        val parsedDl = DebridResolver.parseRealDebridDownloads(rdDownloads)
        assertEquals(1, parsedDl.size)
        assertEquals("https://cdn.rd.com/Movie.mp4", parsedDl[0].directUrl)

        val tbJson = """{"data":[{"id":77,"name":"Pack","size":5000000,"download_state":"cached","updated_at":"2026-01-04","files":[{"id":3,"name":"sample.txt","size":100},{"id":9,"name":"Movie.mkv","size":4999900}]}]}"""
        val parsedTb = DebridResolver.parseTorBoxCloud(tbJson)
        assertEquals(1, parsedTb.size)
        assertEquals(9, parsedTb[0].fileId)

        val adJson = """{"data":{"magnets":[{"id":55,"filename":"Show.S01E01.mkv","size":1500000,"status":"Ready","links":[{"link":"https://alldebrid.com/f/abc","filename":"Show.S01E01.mkv","size":1500000}]}]}}"""
        val parsedAd = DebridResolver.parseAllDebridCloud(adJson)
        assertEquals(1, parsedAd.size)
        assertEquals("https://alldebrid.com/f/abc", parsedAd[0].lockedLink)
    }

    @Test
    fun `parses IntroDB segments and embedded chapter markers`() {
        val introDbJson = """
            {"imdb_id":"tt0944947","season":1,"episode":2,
             "intro":{"start_ms":6000,"end_ms":105000},
             "outro":{"start_sec":3252,"end_sec":3320}}
        """.trimIndent()
        val parsed = IntroSkipClient.parseIntroDbJson(introDbJson)
        assertEquals(6_000L, parsed.intro?.startMs)
        assertEquals(105_000L, parsed.intro?.endMs)
        assertEquals(3_252_000L, parsed.outro?.startMs)

        val chapters = listOf(
            ChapterInfo("Recap: Previously on", 0L, 45_000L),
            ChapterInfo("Opening Theme", 45_000L, 125_000L),
            ChapterInfo("Main Act", 125_000L, 2_000_000L),
            ChapterInfo("End Credits", 2_000_000L, 2_090_000L),
        )
        val fromCh = IntroSkipClient.parseChapterMarkers(chapters)
        assertEquals(IntroSkipKind.RECAP, fromCh.recap?.kind)
        assertEquals(45_000L, fromCh.intro?.startMs)
        assertEquals(2_000_000L, fromCh.outro?.startMs)
    }

    @Test
    fun `parses Simkl sync payloads and Letterboxd RSS HTML lists`() {
        val simklMovies = """{"movies":[{"user_rating":9,"movie":{"title":"Inception","year":2010,"ids":{"imdb":"tt1375666"}}}]}"""
        assertEquals(setOf("tt1375666"), SimklAndListsClient.parseSimklCompletedMovies(simklMovies))
        assertEquals(mapOf("tt1375666" to 9), SimklAndListsClient.parseSimklRatings(simklMovies, "movies"))

        val simklShows = """{"shows":[{"show":{"ids":{"imdb":"tt0903747"}},"seasons":[{"number":1,"episodes":[{"number":1},{"number":2}]}]}]}"""
        assertEquals(setOf("S01E01", "S01E02"), SimklAndListsClient.parseSimklWatchedShows(simklShows)["tt0903747"])

        val lbRss = """
            <rss><channel>
              <item><letterboxd:filmTitle>Interstellar</letterboxd:filmTitle><letterboxd:filmYear>2014</letterboxd:filmYear></item>
              <item><letterboxd:filmTitle>Arrival</letterboxd:filmTitle><letterboxd:filmYear>2016</letterboxd:filmYear></item>
            </channel></rss>
        """.trimIndent()
        val stubs = SimklAndListsClient.parseLetterboxdRss(lbRss)
        assertEquals(2, stubs.size)
        assertEquals("Interstellar", stubs[0].title)
        assertEquals("2014", stubs[0].year)
    }

    @Test
    fun `multi-chunk VAD finds 25s intro offset and detects 25fps drift`() {
        val srt = buildString {
            val baseTimesSec = listOf(45.0, 95.0, 165.0, 260.0, 390.0, 520.0, 680.0, 840.0, 1020.0)
            baseTimesSec.forEachIndexed { idx, s ->
                val h1 = (s.toInt() / 3600); val m1 = (s.toInt() / 60) % 60; val sec1 = s.toInt() % 60
                val e = s + 4.5
                val h2 = (e.toInt() / 3600); val m2 = (e.toInt() / 60) % 60; val sec2 = e.toInt() % 60
                append("${idx + 1}\n")
                append(String.format("%02d:%02d:%02d,000 --> %02d:%02d:%02d,500\n", h1, m1, sec1, h2, m2, sec2))
                append("Dialogue line $idx\n\n")
            }
        }
        val cues = AutoSubSyncEngine.parseSubtitleCues(srt)
        assertEquals(9, cues.size)

        // Simulate audio shifted +25.0s later than subtitle cues across 7 spaced chunks (handling the >10s intro offset)
        val trueOffsetSec = 25.0
        val sampleStartsSec = listOf(65.0, 185.0, 280.0, 410.0, 540.0, 700.0, 860.0)
        val chunks = sampleStartsSec.map { chunkStartSec ->
            val chunkStartMs = (chunkStartSec * 1000.0).toLong()
            val bins = FloatArray(120) { i ->
                val audioMs = chunkStartMs + i * 100L
                val matchingSubMs = audioMs - (trueOffsetSec * 1000.0).toLong()
                if (cues.any { matchingSubMs in it.startMs..it.endMs }) 0.95f else 0f
            }
            VadAudioChunk(startMs = chunkStartMs, binDurationMs = 100L, bins = bins)
        }

        val sync = AutoSubSyncEngine.findBestAlignment(chunks, cues, maxOffsetSec = 60.0)
        assertTrue("Expected ~+25.0s offset but got ${sync.offsetSec}", abs(sync.offsetSec - 25.0) <= 0.35)
        assertTrue(sync.confidence > 0.3f)

        val rewritten = AutoSubSyncEngine.rewriteSrtWithTransform(srt, offsetSec = 2.0, speedRatio = 25.0 / 23.976)
        assertTrue(rewritten.contains("-->"))
    }

    @Test
    fun `rewriteSrtWithTransform preserves ASS structure and VTT separators`() {
        val ass = """
            [Script Info]
            Title: test

            [Events]
            Format: Layer, Start, End, Style, Text
            Dialogue: 0,0:00:10.00,0:00:14.50,Default,,Hello, world
        """.trimIndent()
        val rewrittenAss = AutoSubSyncEngine.rewriteSrtWithTransform(ass, offsetSec = 2.0, speedRatio = 1.0)
        assertTrue(rewrittenAss.contains("[Script Info]"))
        assertTrue(rewrittenAss.contains("Dialogue: 0,0:00:12.00,0:00:16.50,Default,,Hello, world"))
        assertFalse(rewrittenAss.contains("-->"))
        assertEquals("ass", AutoSubSyncEngine.subtitleFileExtension(ass))

        val vtt = """
            WEBVTT

            00:00:10.000 --> 00:00:14.500
            Hello
        """.trimIndent()
        val rewrittenVtt = AutoSubSyncEngine.rewriteSrtWithTransform(vtt, offsetSec = 1.0, speedRatio = 1.0)
        assertTrue(rewrittenVtt.contains("00:00:11.000 --> 00:00:15.500"))
        assertEquals("vtt", AutoSubSyncEngine.subtitleFileExtension(vtt))

        assertEquals("srt", AutoSubSyncEngine.subtitleFileExtension("1\n00:00:01,000 --> 00:00:02,000\nHi"))
    }

    @Test
    fun `extractSubtitleText handles zip packs BOM and plain text`() {
        val srt = "1\n00:00:01,000 --> 00:00:02,000\nHello\n"
        // Plain UTF-8 with BOM.
        val bomBytes = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) +
            srt.toByteArray(Charsets.UTF_8)
        assertEquals(srt, AutoSubSyncEngine.extractSubtitleText(bomBytes))
        // ZIP pack (how dl.opensubtitles.org / SubDL packs arrive).
        val zipOut = java.io.ByteArrayOutputStream()
        java.util.zip.ZipOutputStream(zipOut).use { zos ->
            zos.putNextEntry(java.util.zip.ZipEntry("movie.srt"))
            zos.write(srt.toByteArray(Charsets.UTF_8))
            zos.closeEntry()
            zos.putNextEntry(java.util.zip.ZipEntry("readme.txt"))
            zos.write("ignore me".toByteArray(Charsets.UTF_8))
            zos.closeEntry()
        }
        assertEquals(srt, AutoSubSyncEngine.extractSubtitleText(zipOut.toByteArray()))
        // Empty/garbage input stays empty (caller falls to next candidate).
        assertEquals("", AutoSubSyncEngine.extractSubtitleText(ByteArray(0)))
    }

    @Test
    fun `household profiles isolate data and enforce parental and addon filters`() {
        val kids = HouseholdProfile(
            id = "kids",
            name = "Kids",
            isKids = true,
            maxCertification = "PG",
            blockUnrated = true,
            blockedAddonIds = listOf("com.adult.addon"),
        )
        val pgMovie = MediaItem("tt1", "Finding Nemo", null, SourceId.CINEMETA, certification = "G", genres = listOf("Animation", "Family"))
        val rMovie = MediaItem("tt2", "Deadpool", null, SourceId.CINEMETA, certification = "R", genres = listOf("Action"))
        val unratedMovie = MediaItem("tt3", "Indie Doc", null, SourceId.CINEMETA, certification = null)
        val blockedAddonMovie = MediaItem("tt4", "Cartoon", null, SourceId.ADDON, certification = "G", addonName = "Adult", addonBaseUrl = "https://adult.example.com")

        assertTrue(Util.isAllowedForProfile(pgMovie, kids))
        assertFalse(Util.isAllowedForProfile(rMovie, kids))
        assertFalse(Util.isAllowedForProfile(unratedMovie, kids))
        assertFalse(Util.isAllowedForProfile(blockedAddonMovie, kids, setOf("adult.example.com")))

        val json = HouseholdProfile.listToJson(listOf(kids))
        val restored = HouseholdProfile.listFromJson(json)
        assertEquals(1, restored.size)
        assertTrue(restored[0].isKids)
        assertEquals("PG", restored[0].maxCertification)
    }

    @Test
    fun `hardware codec and HDR guardrail flags incompatible releases`() {
        val limitedDevice = DeviceVideoCapabilities(
            hasHardwareHevc = true,
            hasHevcMain10 = true,
            decodes4kHevcMain10 = false,
            hasHardwareAv1 = false,
            decodes4kAv1 = false,
            hasDolbyVision = true,
            hasDolbyVisionProfile7 = false,
            hasHardwareTrueHd = false,
            hasHardwareDts = false,
        )
        val dvP7 = DeviceCapabilities.checkStreamCompatibility("Movie.2024.2160p.UHD.BluRay.DV.P7.REMUX", "4K", limitedDevice)
        assertFalse(dvP7.compatible)
        assertTrue(dvP7.warningBadge?.contains("DV P7") == true)

        val av1 = DeviceCapabilities.checkStreamCompatibility("Show.S01E01.1080p.AV1.WEB-DL", "1080p", limitedDevice)
        assertFalse(av1.compatible)
        assertTrue(av1.warningBadge?.contains("AV1") == true)

        val okH264 = DeviceCapabilities.checkStreamCompatibility("Movie.2024.1080p.WEB-DL.x264.AAC", "1080p", limitedDevice)
        assertTrue(okH264.compatible)
        assertEquals(null, okH264.warningBadge)
    }

    @Test
    fun `parses TMDB person bio and credits plus AudD song fingerprint response`() {
        val tmdbJson = """
            {
              "id": 525,
              "name": "Christopher Nolan",
              "birthday": "1970-07-30",
              "place_of_birth": "Westminster, London, England, UK",
              "known_for_department": "Directing",
              "biography": "British and American filmmaker.",
              "profile_path": "/nolan.jpg",
              "combined_credits": {
                "cast": [],
                "crew": [
                  {"id": 27205, "media_type": "movie", "title": "Inception", "release_date": "2010-07-15", "popularity": 95.0, "job": "Director", "poster_path": "/inc.jpg"},
                  {"id": 872585, "media_type": "movie", "title": "Oppenheimer", "release_date": "2023-07-19", "popularity": 120.0, "job": "Director", "poster_path": "/opp.jpg"}
                ]
              }
            }
        """.trimIndent()
        val person = TmdbPersonClient.parseTmdbPersonJson(tmdbJson)!!
        assertEquals("Christopher Nolan", person.name)
        assertTrue(person.birthdayLine?.contains("Jul 30, 1970") == true)
        assertEquals("Known for: Directing", person.knownFor)
        assertEquals("Oppenheimer", person.popularCredits.first().mediaItem.title)
        assertEquals("Oppenheimer", person.latestCredits.first().mediaItem.title)

        val auddJson = """
            {"status":"success","result":{"artist":"Hans Zimmer","title":"Time","album":"Inception OST","release_date":"2010-07-13"}}
        """.trimIndent()
        val song = SongIdClient.parseAudDResponse(auddJson)!!
        assertEquals("Time", song.title)
        assertEquals("Hans Zimmer", song.artist)

        val wav = SongIdClient.wrapPcmAsWav(ByteArray(3200), 16000, 1, 16)
        assertEquals('R', wav[0].toInt().toChar())
        assertEquals('I', wav[1].toInt().toChar())
        assertEquals(3244, wav.size)
    }

    @Test
    fun `trakt full watched sync preserves movies shows episodes runtimes and genres`() {
        val watchedMoviesJson = """
            [{"plays":2,"last_watched_at":"2026-10-12T10:00:00Z","movie":{"title":"Inception","year":2010,"runtime":148,"genres":["action","sci-fi"],"ids":{"imdb":"tt1375666"}}}]
        """.trimIndent()
        val mRecs = TraktClient.parseWatchedMovieRecords(watchedMoviesJson)
        assertEquals(1, mRecs.size)
        assertEquals("Inception", mRecs[0].item.title)
        assertEquals(148, mRecs[0].runtimeMinutes)
        assertEquals(2, mRecs[0].plays)
        assertTrue(mRecs[0].isCompleted)

        val watchedShowsJson = """
            [{"plays":62,"last_watched_at":"2026-11-01T10:00:00Z","show":{"title":"Breaking Bad","year":2008,"runtime":47,"aired_episodes":62,"genres":["crime","drama"],"ids":{"imdb":"tt0903747"}},"seasons":[{"number":1,"episodes":[{"number":1},{"number":2}]}]}]
        """.trimIndent()
        val sRecs = TraktClient.parseWatchedShowRecords(watchedShowsJson)
        assertEquals(1, sRecs.size)
        assertEquals(2, sRecs[0].watchedEpisodesCount)
        assertEquals(62, sRecs[0].totalEpisodesCount)
        assertFalse(sRecs[0].isCompleted)
        assertEquals(94, sRecs[0].runtimeMinutes)

        val epMap = TraktClient.parseWatchedShowsJson(watchedShowsJson)
        assertEquals(setOf("S01E01", "S01E02"), epMap["tt0903747"])
    }

    @Test
    fun `filters out non-video sources such as YouTube trailers, external pages and config cards`() {
        val rawStreamsJson = """
            {
              "streams": [
                {"name": "Trailer", "title": "Watch Trailer", "ytId": "dQw4w9WgXcQ"},
                {"name": "Addon", "title": "Configure Debrid Key", "externalUrl": "https://torrentio.example/configure"},
                {"name": "Addon", "title": "No streams found", "url": "https://addon.example/info.html"},
                {"name": "Addon", "title": "Please configure API key", "url": "https://addon.example/setup"},
                {"name": "Torrentio", "title": "Movie.2025.1080p.WEB-DL.mkv\n👤 84 💾 2.4 GB ⚙️ YTS", "infoHash": "0123456789abcdef0123456789abcdef01234567"},
                {"name": "NuvioCDN", "title": "Movie.2025.1080p.mp4", "url": "https://cdn.example/movie.mp4"}
              ]
            }
        """.trimIndent()
        val parsed = StremioAddonClient.parseStreamsJson(rawStreamsJson, "TestAddon")
        assertEquals(2, parsed.size)
        assertTrue(parsed.all { Util.isPlayableVideoSource(it) })
        assertTrue(parsed.any { it.isTorrent && it.infoHash == "0123456789abcdef0123456789abcdef01234567" })
        assertTrue(parsed.any { it.directUrl == "https://cdn.example/movie.mp4" })

        val badLink = FileLink("Sub", "https://subs.example/en.srt", "SRT", null, "Sub", "Sub")
        assertFalse(Util.isPlayableVideoSource(badLink))
    }

    @Test
    fun `nuvio-style trakt sync handles activities signature, hidden shows, tmdb fallback and scrobble dedup`() {
        val activities = """
            {
              "movies": {"watched_at":"2026-11-28T10:00:00Z","paused_at":"2026-11-29T09:00:00Z"},
              "episodes": {"watched_at":"2026-11-29T08:00:00Z","paused_at":"2026-11-29T09:15:00Z"},
              "shows": {"hidden_at":"2026-11-20T01:00:00Z"}
            }
        """.trimIndent()
        val sig = TraktClient.parseLastActivitiesSig(activities)
        assertTrue(sig.contains("2026-11-29T09:15:00Z"))

        val hiddenJson = """[{"show":{"title":"Dropped Show","ids":{"imdb":"tt1112223"}}}]"""
        val hidden = TraktClient.parseHiddenShowsJson(hiddenJson)
        assertTrue("tt1112223" in hidden)

        val tmdbOnly = """[{"plays":1,"last_watched_at":"2026-11-28T10:00:00Z","movie":{"title":"Anime Film","year":2024,"runtime":110,"ids":{"tmdb":987654}}}]"""
        val recs = TraktClient.parseWatchedMovieRecords(tmdbOnly)
        assertEquals(1, recs.size)
        assertEquals("tmdb:987654", recs[0].item.id)

        val playbackJson = """
            [
              {"progress":45.0,"paused_at":"2026-11-29T10:00:00Z","type":"movie","movie":{"title":"Inception","year":2010,"runtime":148,"ids":{"imdb":"tt1375666"}}},
              {"progress":99.0,"paused_at":"2026-11-29T11:00:00Z","type":"movie","movie":{"title":"Finished","year":2010,"runtime":100,"ids":{"imdb":"tt0000001"}}}
            ]
        """.trimIndent()
        val history = TraktClient.parsePlaybackJson(playbackJson)
        assertEquals(1, history.size)
        assertEquals("Inception", history[0].item.title)

        assertTrue(TraktClient.isScrobbleDuplicate("pause", "tt1375666:0:0", 42.0f, 10_000L, "pause", "tt1375666:0:0", 43.0f, 15_000L))
        assertFalse(TraktClient.isScrobbleDuplicate("pause", "tt1375666:0:0", 78.0f, 10_000L, "stop", "tt1375666:0:0", 85.0f, 12_000L))

        val showsWithOngoing = """
            [
              {"plays":4,"last_watched_at":"2026-11-29T12:00:00Z","show":{"title":"Ongoing Show","year":2024,"runtime":45,"aired_episodes":10,"ids":{"imdb":"tt2222222"}},"seasons":[{"number":1,"episodes":[{"number":1},{"number":2},{"number":3},{"number":4}]}]},
              {"plays":5,"last_watched_at":"2026-11-28T12:00:00Z","show":{"title":"Finished Show","year":2019,"runtime":60,"aired_episodes":5,"ids":{"imdb":"tt7366338"}},"seasons":[{"number":1,"episodes":[{"number":1},{"number":2},{"number":3},{"number":4},{"number":5}]}]}
            ]
        """.trimIndent()
        val seeds = TraktClient.parseOngoingShowSeeds(showsWithOngoing)
        assertEquals(1, seeds.size)
        assertEquals("Ongoing Show", seeds[0].item.title)
        assertTrue(seeds[0].isNextUp)
        assertEquals(1, seeds[0].season)
        assertEquals(5, seeds[0].episode)
        assertEquals("S1 E5", seeds[0].episodeLabel)
    }

    // ---- Bug-bounty batch 1 regressions ----

    @Test
    fun `qualityOf returns highest mentioned and handles fps suffixes`() {
        assertEquals("1080p", Util.qualityOf("Pack 480p/720p/1080p"))
        assertEquals("4K", Util.qualityOf("Movie 4k60 HEVC"))
        assertEquals("4K", Util.qualityOf("Movie.2160p60"))
        assertEquals("720p", Util.qualityOf("Show 720p x264"))
    }

    @Test
    fun `fileComparator orders sizes numerically not lexicographically`() {
        val nine = FileLink("A 1080p", "https://a", size = "9 GB", quality = "1080p")
        val twelve = FileLink("B 1080p", "https://b", size = "12 GB", quality = "1080p")
        val small = FileLink("C 1080p", "https://c", size = "700 MB", quality = "1080p")
        val sorted = listOf(nine, small, twelve).sortedWith(Util.fileComparator(decodes4kMain10 = true))
        assertEquals(listOf("12 GB", "9 GB", "700 MB"), sorted.map { it.size })
        assertEquals(12L * 1024 * 1024 * 1024, Util.sizeToBytes("12 GB"))
        assertEquals(null, Util.sizeToBytes("huge"))
    }

    @Test
    fun `isLikelyHevc10Bit does not match Adventure DVDRip or bare HEVC`() {
        assertFalse(Util.isLikelyHevc10Bit("Adventure Time 1080p x264"))
        assertFalse(Util.isLikelyHevc10Bit("Movie DVDrip"))
        assertFalse(Util.isLikelyHevc10Bit("Movie 1080p HEVC x265"))
        assertTrue(Util.isLikelyHevc10Bit("Movie 2160p DV HDR10"))
        assertTrue(Util.isLikelyHevc10Bit("Movie 2160p 10bit HEVC"))
    }

    @Test
    fun `isDirectMedia checks final path segment only`() {
        assertFalse(Util.isDirectMedia("https://p/x?next=a.mp4"))
        assertFalse(Util.isDirectMedia("https://p/a.mp4.html"))
        assertTrue(Util.isDirectMedia("https://p/a.mp4?tok=1"))
        assertTrue(Util.isDirectMedia("https://pub-49bc80.r2.dev/3eb53589"))
    }

    @Test
    fun `extractInfoHash handles space terminator and bare base32`() {
        val hex = "a".repeat(40)
        assertEquals(hex, Util.extractInfoHash("magnet:?xt=urn:btih:$hex "))
        assertEquals("a".repeat(32), Util.extractInfoHash("a".repeat(32)))
        assertEquals(null, Util.extractInfoHash("magnet:?xt=urn:btih:short"))
    }

    @Test
    fun `listFromJson keeps valid entries around a junk element`() {
        val raw = """[{"id":"tt1","title":"Ok"},"junk",{"id":"tt2","title":"Ok2"}]"""
        val items = MediaItem.listFromJson(raw)
        assertEquals(2, items.size)
        assertEquals("tt1", items[0].id)
        assertEquals("tt2", items[1].id)
    }

    @Test
    fun `torrServeIndex converts zero based fileIdx to one based`() {
        assertEquals(1, DebridResolver.torrServeIndex(0))
        assertEquals(2, DebridResolver.torrServeIndex(1))
        assertEquals(3, DebridResolver.torrServeIndex(2))
        assertEquals(1, DebridResolver.torrServeIndex(null))
        assertEquals(1, DebridResolver.torrServeIndex(-3))
    }

    @Test
    fun `cinemeta malformed meta falls back and tmdb ids are not imdbIds`() {
        val fallback = MediaItem(id = "tt1", title = "Fallback", poster = null, source = SourceId.CINEMETA)
        val detail = CinemetaSource.parseMetaJson("<html>503</html>", fallback)
        assertEquals("tt1", detail.item.id)
        assertTrue(detail.files.isEmpty())

        val catalog = CinemetaSource.parseCatalogJson(
            """{"metas":[{"id":"tmdb:27205","type":"movie","name":"Inception"}]}""",
            MediaKind.MOVIE,
        )
        assertEquals(1, catalog.size)
        assertEquals(null, catalog[0].imdbId)
    }

    @Test
    fun `cinemeta explicit json nulls never become literal null strings`() {
        // org.json optString returns the literal "null" for JSON nulls on
        // Android and desktop alike; ifBlank-only reads must not let that
        // leak through as an id, title, type, episode or trailer title.
        val catalog = CinemetaSource.parseCatalogJson(
            """
            {"metas":[
              {"id":null,"imdb_id":null,"name":"Ghost No Id"},
              {"id":"tt1234567","imdb_id":null,"name":null},
              {"id":"tt1234567","imdb_id":null,"type":null,"name":"Real Movie"}
            ]}
            """.trimIndent(),
            MediaKind.MOVIE,
        )
        assertEquals(1, catalog.size)
        assertEquals("tt1234567", catalog[0].id)
        assertEquals("Real Movie", catalog[0].title)
        assertEquals(MediaKind.MOVIE, catalog[0].kind)

        val fallback = MediaItem(
            id = "tt7654321",
            title = "Fallback Title",
            poster = null,
            source = SourceId.CINEMETA,
            overview = "Fallback overview",
        )
        val detail = CinemetaSource.parseMetaJson(
            """
            {"meta":{
              "id":null,"imdb_id":null,"type":null,"name":null,
              "description":null,"runtime":null,"releaseInfo":null,
              "app_extras":{"cast":[
                {"name":null,"character":"Ghost Role"},
                {"name":"Real Person","character":null,"photo":null}
              ]},
              "trailerStreams":[{"ytId":"abc123","title":null}],
              "trailers":[{"source":"def456","type":null}],
              "videos":[
                {"id":null,"season":1,"episode":2,"title":null,"name":null,"overview":null,"released":null}
              ]
            }}
            """.trimIndent(),
            fallback,
        )
        assertEquals("tt7654321", detail.item.id)
        assertEquals("Fallback Title", detail.item.title)
        assertEquals("movie", detail.item.rawType)
        assertEquals("Fallback overview", detail.synopsis)
        assertEquals(1, detail.castMembers.size)
        assertEquals("Real Person", detail.castMembers[0].name)
        assertEquals(null, detail.castMembers[0].role)
        assertEquals(listOf("Trailer", "Official Trailer"), detail.trailers.map { it.title })
        assertEquals(1, detail.episodes.size)
        assertEquals("tt7654321:1:2", detail.episodes[0].id)
        assertEquals("Episode 2", detail.episodes[0].title)
        assertEquals(null, detail.episodes[0].overview)
        assertEquals(null, detail.episodes[0].released)
    }

    @Test
    fun `parseStreamsJson rejects invalid infoHash and negative fileIdx`() {
        val raw = """
            {"streams":[
              {"name":"Bad","title":"Movie","infoHash":"zzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzz"},
              {"name":"Good","title":"Movie","infoHash":"0123456789abcdef0123456789abcdef01234567","fileIdx":-1}
            ]}
        """.trimIndent()
        val links = StremioAddonClient.parseStreamsJson(raw, "TestAddon")
        assertEquals(1, links.size)
        assertEquals(null, links[0].fileIdx)
    }

    @Test
    fun `parseServerPage extracts pixeldrain file ids from slash file urls`() {
        val html = """
            <html><body>
              <a href="https://pixeldrain.com/file/abc123">Download [PixelServer : 2]</a>
            </body></html>
        """.trimIndent()
        val options = resolver.parseServerPage(html, "https://gamerxyt.com/hubcloud.php")
        assertEquals(1, options.size)
        assertEquals("https://pixeldrain.com/api/file/abc123?download", options[0].url)
    }

    @Test
    fun `torrent range parser handles case invalid and unsatisfiable ranges`() {
        val cased = TorrentHttpRange.parseRangeHeader("Bytes=0-99", 1000L)
        assertEquals(0L, cased?.start)
        assertEquals(99L, cased?.end)
        assertTrue(cased!!.partial)

        val invalid = TorrentHttpRange.parseRangeHeader("bytes=abc", 1000L)
        assertEquals(0L, invalid?.start)
        assertEquals(999L, invalid?.end)
        assertFalse(invalid!!.partial)

        assertFalse(TorrentHttpRange.parseRangeHeader("bytes=900-100", 1000L)!!.partial)
        assertFalse(TorrentHttpRange.parseRangeHeader("bytes=-0", 1000L)!!.partial)
        assertEquals(null, TorrentHttpRange.parseRangeHeader("bytes=2000-", 1000L))
    }
}
