package com.dwip.flux

import com.dwip.flux.data.MediaItem
import com.dwip.flux.data.MediaKind
import com.dwip.flux.data.SourceId
import com.dwip.flux.data.Sources
import com.dwip.flux.data.YtsSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class YtsSourceTest {

    private val hashA = "0123456789ABCDEF0123456789ABCDEF01234567"
    private val hashB = "fedcba9876543210fedcba9876543210fedcba98"

    private fun fallback() = MediaItem(
        id = "123",
        title = "Old Title",
        poster = null,
        source = SourceId.YTS,
        year = "1999",
        kind = MediaKind.MOVIE,
        overview = "Fallback overview",
    )

    private val listJson = """
        {
          "status": "ok",
          "data": {
            "movie_count": 3,
            "movies": [
              {
                "id": 123,
                "title": "Alpha Movie",
                "title_long": "Alpha Movie (2024)",
                "slug": "alpha-movie-2024",
                "imdb_code": "tt1234567",
                "year": 2024,
                "rating": 7.5,
                "genres": ["Drama", "Thriller"],
                "description_full": "A film about things.",
                "summary": "Short summary.",
                "medium_cover_image": "https://img.example/alpha-medium.jpg",
                "large_cover_image": "https://img.example/alpha-large.jpg",
                "background_image": "https://img.example/alpha-bg.jpg"
              },
              {
                "id": 0,
                "title": "Beta Movie",
                "slug": "beta-movie-2023",
                "year": 2023,
                "genres": []
              },
              {
                "title": "Junk without any reference"
              }
            ]
          }
        }
    """.trimIndent()

    @Test
    fun `list fixture parses movies, maps fields, skips junk movie`() {
        val items = YtsSource.parseListJson(listJson)

        assertEquals(2, items.size)

        val alpha = items[0]
        assertEquals("123", alpha.id)
        assertEquals("Alpha Movie", alpha.title)
        assertEquals(SourceId.YTS, alpha.source)
        assertEquals(MediaKind.MOVIE, alpha.kind)
        assertEquals("2024", alpha.year)
        assertEquals("7.5", alpha.rating)
        assertEquals(listOf("Drama", "Thriller"), alpha.genres)
        assertEquals("https://img.example/alpha-medium.jpg", alpha.poster)
        assertEquals("https://img.example/alpha-bg.jpg", alpha.backdrop)
        assertEquals("tt1234567", alpha.imdbId)
        assertEquals("A film about things.", alpha.overview)
        assertEquals("torrent", alpha.rawType)

        // No positive numeric id: the slug becomes the reference.
        assertEquals("beta-movie-2023", items[1].id)
        assertEquals("Beta Movie", items[1].title)
        assertEquals("2023", items[1].year)
    }

    @Test
    fun `detail fixture maps torrents to torrent file links and skips hashless torrent`() {
        val json = """
            {
              "status": "ok",
              "data": {
                "movie": {
                  "id": 123,
                  "title": "Alpha Movie",
                  "title_long": "Alpha Movie (2024)",
                  "slug": "alpha-movie-2024",
                  "imdb_code": "tt1234567",
                  "year": 2024,
                  "rating": 7.5,
                  "genres": ["Drama"],
                  "description_full": "A film about things.",
                  "medium_cover_image": "https://img.example/alpha-medium.jpg",
                  "background_image": "https://img.example/alpha-bg.jpg",
                  "torrents": [
                    {
                      "hash": "$hashA",
                      "quality": "1080p",
                      "type": "bluray",
                      "size": "1.4 GB",
                      "size_bytes": 1503238553,
                      "seeds": 1234,
                      "peers": 56
                    },
                    {
                      "quality": "720p",
                      "type": "web",
                      "size": "700 MB",
                      "seeds": 10,
                      "peers": 2
                    },
                    {
                      "hash": "$hashB",
                      "quality": "2160p",
                      "type": "web",
                      "seeds": 5,
                      "peers": 1
                    }
                  ]
                }
              }
            }
        """.trimIndent()

        val detail = YtsSource.parseDetailJson(json, fallback())

        assertEquals("Alpha Movie", detail.item.title)
        assertEquals("2024", detail.item.year)
        assertEquals("A film about things.", detail.synopsis)
        assertEquals("https://img.example/alpha-bg.jpg", detail.backdrop)
        assertEquals("tt1234567", detail.item.imdbId)

        // The hashless 720p torrent is dropped; the other two survive.
        assertEquals(2, detail.files.size)

        val first = detail.files[0]
        assertEquals("Alpha Movie (2024) 1080p bluray", first.label)
        assertEquals(hashA.lowercase(), first.infoHash)
        assertTrue(first.url.startsWith("magnet:?xt=urn:btih:${hashA.lowercase()}"))
        assertTrue(first.isTorrent)
        assertNull(first.directUrl)
        assertEquals("1080p", first.quality)
        assertEquals("1.4 GB", first.size)
        assertEquals(1234, first.seeders)
        assertEquals(56, first.leechers)
        assertEquals("YTS", first.sourceLabel)

        val second = detail.files[1]
        assertEquals(hashB, second.infoHash)
        assertEquals("4K", second.quality) // Util.qualityOf normalizes 2160p to 4K
        assertNull(second.size)
        assertEquals(5, second.seeders)
        assertEquals(1, second.leechers)
    }

    @Test
    fun `malformed inputs return empty or fallback and never throw`() {
        for (input in listOf("", "   ", "not json", "{}", """{"data":{}}""", """{"data":{"movies":{}}}""")) {
            assertTrue("list input=$input", YtsSource.parseListJson(input).isEmpty())
        }

        // Bot-check detection is title-based: legit YTS pages embed
        // Cloudflare challenge scripts and must not false-positive.
        assertTrue(YtsSource.isChallenge("<html><head><title>Just a moment...</title></head>"))
        assertFalse(
            YtsSource.isChallenge(
                "<script src=\"/cdn-cgi/challenge-platform/scripts/x.js\"></script>ok"
            )
        )

        val fb = fallback()
        for (input in listOf("", "not json", "{}", """{"data":{}}""", """{"data":{"movie":{}}}""")) {
            val detail = YtsSource.parseDetailJson(input, fb)
            assertEquals("detail input=$input", fb, detail.item)
            assertTrue("detail input=$input", detail.files.isEmpty())
            assertEquals("Fallback overview", detail.synopsis)
        }
    }

    @Test
    fun `url builders encode params and clamp limit and page`() {
        assertEquals(
            "https://yts.mx/api/v2/list_movies.json?limit=20&page=1&sort_by=date_added",
            YtsSource.buildListUrl("https://yts.mx/", queryTerm = null, page = 1, limit = 20, sortBy = "date_added"),
        )

        val search = YtsSource.buildListUrl(
            "https://yts.mx", queryTerm = "Alpha Movie", page = 0, limit = 999, sortBy = "download_count",
        )
        assertTrue(search.contains("limit=50"))
        assertTrue(search.contains("page=1"))
        assertTrue(search.contains("sort_by=download_count"))
        assertTrue(search.contains("query_term=Alpha%20Movie"))

        assertEquals(
            "https://yts.mx/api/v2/movie_details.json?movie_id=123&with_cast=true",
            YtsSource.buildDetailsUrl("https://yts.mx/", "123"),
        )
        assertEquals(
            "https://yts.mx/api/v2/movie_details.json?imdb_id=tt1234567&with_cast=true",
            YtsSource.buildDetailsUrl("https://yts.mx/", "tt1234567"),
        )
    }

    @Test
    fun `movie without numeric id prefers imdb code over slug for detail lookup`() {
        val json = """
            {
              "status": "ok",
              "data": {
                "movies": [
                  {
                    "id": 0,
                    "title": "Gamma Movie",
                    "slug": "gamma-movie-2024",
                    "imdb_code": "tt7654321",
                    "year": 2024
                  }
                ]
              }
            }
        """.trimIndent()

        val items = YtsSource.parseListJson(json)

        // movie_details.json takes movie_id/imdb_id only: sending the slug as
        // movie_id (the old preference) could never resolve a detail page.
        assertEquals(1, items.size)
        assertEquals("tt7654321", items[0].id)
        assertEquals("tt7654321", items[0].imdbId)
    }

    @Test
    fun `mirror redirect guard accepts known yts hosts and rejects parked hosts`() {
        assertTrue(YtsSource.acceptsMirrorRedirect("https://yts.ag", "https://yts.pw"))
        assertTrue(YtsSource.acceptsMirrorRedirect("https://yts.mx", "https://yts.mx/"))
        assertTrue(YtsSource.acceptsMirrorRedirect("https://movies-api.accel.li", "https://movies-api.accel.li"))
        assertFalse(YtsSource.acceptsMirrorRedirect("https://yts.mx", "https://parked-domain.example/"))
        assertFalse(YtsSource.acceptsMirrorRedirect("https://yts.pw", ""))
    }

    @Test
    fun `failure cache expires only after the retry window`() {
        val retryMs = 10 * 60 * 1000L
        val t0 = 1_000_000L
        // Success caches carry failedAtMs == 0 and never expire.
        assertFalse(YtsSource.failureCacheExpired(0L, t0 + retryMs * 10))
        assertFalse(YtsSource.failureCacheExpired(t0, t0))
        assertFalse(YtsSource.failureCacheExpired(t0, t0 + retryMs - 1))
        assertTrue(YtsSource.failureCacheExpired(t0, t0 + retryMs))
        // A backwards-moving clock must not expire the cache early.
        assertFalse(YtsSource.failureCacheExpired(t0, t0 - 1))
    }

    @Test
    fun `source is registered and id round-trips`() {
        assertEquals(SourceId.YTS, SourceId.from("yts"))
        assertEquals(SourceId.YTS, Sources.by(SourceId.YTS).id)
        assertEquals(YtsSource, Sources.by(SourceId.YTS))
    }
}
