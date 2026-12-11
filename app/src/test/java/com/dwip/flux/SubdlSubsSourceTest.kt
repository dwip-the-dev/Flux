package com.dwip.flux

import com.dwip.flux.data.MediaItem
import com.dwip.flux.data.MediaKind
import com.dwip.flux.data.SourceId
import com.dwip.flux.data.SubdlSubsSource
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Fixtures mirror the documented SubDL v1 shape (https://subdl.com/api-doc):
 * `{status, results[], subtitles[]}`; a subtitle `url` is a dl.subdl.com
 * path (usually a .zip pack) and `unpack_files[]` carries the raw files
 * inside packs (`file_n_id`, `season`, `episode`, `language`, `url`).
 * No live network: only the pure parser, URL builder and the blank-key
 * short-circuit are exercised.
 */
class SubdlSubsSourceTest {

    // Verbatim shape of the api-doc usage-example response.
    private val packJson = """
        {
          "status": true,
          "results": [
            {
              "imdb_id": "tt1375666",
              "tmdb_id": 27205,
              "type": "movie",
              "name": "Inception",
              "sd_id": 123456,
              "first_air_date": null,
              "year": 2010
            }
          ],
          "subtitles": [
            {
              "release_name": "Season Pack",
              "name": "Season.Pack.zip",
              "url": "/subtitle/3197651-3213944.zip",
              "season": 1,
              "episode": 1,
              "framerate": 2,
              "fps": "23.976",
              "hi": false,
              "episode_from": 1,
              "episode_end": 10,
              "full_season": true,
              "unpack_files": [
                {
                  "file_n_id": "file123",
                  "name": "Episode.One.srt",
                  "release_name": "Episode One",
                  "season": 1,
                  "episode": 1,
                  "language": "EN",
                  "hi": false,
                  "format": "srt",
                  "size": 12345,
                  "md5": "example-md5",
                  "url": "/subtitle/parent_n_id/file123"
                }
              ]
            }
          ]
        }
    """.trimIndent()

    @Test
    fun `parses documented season pack via its unpacked episode file`() {
        val subs = SubdlSubsSource.parseSubtitlesJson(packJson, season = 1, episode = 1)
        assertEquals(1, subs.size)
        assertEquals("https://dl.subdl.com/subtitle/parent_n_id/file123", subs[0].url)
        assertEquals("en", subs[0].lang)
        assertEquals("file123", subs[0].id)
        assertEquals("Subdl", subs[0].source)
    }

    @Test
    fun `pack files for other episodes are excluded and the zip is not emitted`() {
        val subs = SubdlSubsSource.parseSubtitlesJson(packJson, season = 1, episode = 2)
        assertTrue(subs.isEmpty())
    }

    @Test
    fun `movie subtitle with raw parent url and lang field parses`() {
        // v2 files/search documents this subtitle shape ("lang":"english").
        val json = """
            {
              "status": true,
              "results": [],
              "subtitles": [
                {
                  "n_id": "abc123",
                  "release_name": "Inception.2010.1080p.BluRay",
                  "lang": "english",
                  "url": "/subtitle/abc123/inception.srt"
                }
              ]
            }
        """.trimIndent()
        val subs = SubdlSubsSource.parseSubtitlesJson(json)
        assertEquals(1, subs.size)
        assertEquals("https://dl.subdl.com/subtitle/abc123/inception.srt", subs[0].url)
        assertEquals("english", subs[0].lang)
        assertEquals("abc123", subs[0].id)
    }

    @Test
    fun `zip-only subtitle without unpack files is skipped as unplayable`() {
        val json = """
            {
              "status": true,
              "results": [],
              "subtitles": [
                { "name": "Movie.zip", "lang": "en", "url": "/subtitle/999-888.zip" }
              ]
            }
        """.trimIndent()
        assertTrue(SubdlSubsSource.parseSubtitlesJson(json).isEmpty())
    }

    @Test
    fun `error payloads and malformed bodies degrade to empty`() {
        assertTrue(
            SubdlSubsSource.parseSubtitlesJson("""{"status":false,"error":"Invalid API key"}""")
                .isEmpty()
        )
        assertTrue(SubdlSubsSource.parseSubtitlesJson("not json at all").isEmpty())
        assertTrue(SubdlSubsSource.parseSubtitlesJson("""{"status":true}""").isEmpty())
        assertTrue(SubdlSubsSource.parseSubtitlesJson("").isEmpty())
    }

    @Test
    fun `duplicate download urls are deduped`() {
        val json = """
            {
              "status": true,
              "subtitles": [
                { "lang": "en", "url": "/subtitle/1/a.srt" },
                { "lang": "en", "url": "/subtitle/1/a.srt" },
                { "lang": "fr", "url": "https://dl.subdl.com/subtitle/2/b.srt" }
              ]
            }
        """.trimIndent()
        val subs = SubdlSubsSource.parseSubtitlesJson(json)
        assertEquals(2, subs.size)
        assertEquals("en", subs[0].lang)
    }

    @Test
    fun `search url prefers imdb and scopes season episode`() {
        val item = MediaItem(
            id = "tt0903747",
            title = "Breaking Bad",
            poster = null,
            source = SourceId.CINEMETA,
            year = "2008",
            kind = MediaKind.SERIES,
            imdbId = "tt0903747",
        )
        val url = SubdlSubsSource.buildSearchUrl(item, season = 5, episode = 14, apiKey = "key-1")!!
        assertTrue(url.startsWith("https://api.subdl.com/api/v1/subtitles?"))
        assertTrue(url.contains("api_key=key-1"))
        assertTrue(url.contains("imdb_id=tt0903747"))
        assertTrue(url.contains("type=tv"))
        assertTrue(url.contains("season_number=5"))
        assertTrue(url.contains("episode_number=14"))
        assertTrue(url.contains("unpack=1"))
        assertTrue(!url.contains("film_name="))
    }

    @Test
    fun `search url falls back to film name and year without imdb`() {
        val item = MediaItem(
            id = "27205",
            title = "The Dark Knight",
            poster = null,
            source = SourceId.TMDB,
            year = "2008",
            kind = MediaKind.MOVIE,
        )
        val url = SubdlSubsSource.buildSearchUrl(item, apiKey = "key-1")!!
        assertTrue(url.contains("film_name=The%20Dark%20Knight"))
        assertTrue(url.contains("year=2008"))
        assertTrue(url.contains("type=movie"))
        assertTrue(!url.contains("imdb_id="))
    }

    @Test
    fun `search url is null without key or identifiers`() {
        val item = MediaItem(
            id = "x",
            title = "",
            poster = null,
            source = SourceId.TMDB,
        )
        assertNull(SubdlSubsSource.buildSearchUrl(item, apiKey = "key-1"))
        assertNull(
            SubdlSubsSource.buildSearchUrl(item.copy(title = "Inception"), apiKey = "  ")
        )
    }

    @Test
    fun `download urls resolve against dl host and zip detection ignores query`() {
        assertEquals(
            "https://dl.subdl.com/subtitle/1/2.zip",
            SubdlSubsSource.resolveDownloadUrl("/subtitle/1/2.zip"),
        )
        assertEquals(
            "https://dl.subdl.com/subtitle/1/2.srt",
            SubdlSubsSource.resolveDownloadUrl("subtitle/1/2.srt"),
        )
        assertEquals(
            "https://example.com/a.srt",
            SubdlSubsSource.resolveDownloadUrl("https://example.com/a.srt"),
        )
        assertNull(SubdlSubsSource.resolveDownloadUrl(" "))
        assertNull(SubdlSubsSource.resolveDownloadUrl(null))
        assertTrue(SubdlSubsSource.isZipUrl("https://dl.subdl.com/subtitle/1.ZIP?api_key=k"))
        assertTrue(!SubdlSubsSource.isZipUrl("https://dl.subdl.com/subtitle/1/file123"))
    }

    @Test
    fun `blank api key short-circuits fetch without network`() = runTest {
        val item = MediaItem(
            id = "tt1375666",
            title = "Inception",
            poster = null,
            source = SourceId.CINEMETA,
            imdbId = "tt1375666",
        )
        assertTrue(SubdlSubsSource.fetchSubtitles(item, apiKey = "").isEmpty())
        assertTrue(SubdlSubsSource.fetchSubtitles(item, apiKey = "   ").isEmpty())
    }
}
