package com.dwip.flux

import com.dwip.flux.data.MediaItem
import com.dwip.flux.data.MediaKind
import com.dwip.flux.data.SourceId
import com.dwip.flux.data.TmdbSource
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TmdbSourceTest {

    // JWT-shaped (three base64url segments) TMDB v4 read-access token fixture.
    private val jwtKey =
        "eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9.eyJhdWQiOiIxMjM0NTY3ODkwIiwic3ViIjoiYSIsInNjb3BlcyI6WyJhcGlfcmVhZCJdLCJ2IjoxfQ.SflKxwRJSMeKKF2QT4fwpMeJf36POk6yJV_adQssw5c"

    // v3 API key fixture: 32 hex chars, no dots.
    private val v3Key = "0123456789abcdef0123456789abcdef"

    private fun fallbackItem(
        id: String = "tmdb:27205",
        kind: MediaKind = MediaKind.MOVIE,
    ) = MediaItem(
        id = id,
        title = "Inception",
        poster = null,
        source = SourceId.TMDB,
        year = null,
        kind = kind,
        backdrop = null,
        overview = "Fallback overview.",
    )

    @Test
    fun `discover fixture parses movie shape by defaultKind`() {
        val json = """
            {
              "page": 1,
              "results": [
                {
                  "id": 27205,
                  "title": "Inception",
                  "release_date": "2010-07-15",
                  "poster_path": "/inc.jpg",
                  "backdrop_path": "/inc-back.jpg",
                  "vote_average": 8.8,
                  "genre_ids": [28, 878],
                  "overview": "A thief who steals secrets from deep within the subconscious."
                },
                {
                  "id": 155,
                  "title": "The Dark Knight",
                  "release_date": "2008-07-18",
                  "poster_path": "/dk.jpg",
                  "backdrop_path": null,
                  "vote_average": 8.5
                },
                {"id": 0, "title": "Zero Id", "release_date": "2020-01-01"},
                {"id": 42, "title": "   ", "release_date": "2020-01-01"},
                "junk"
              ],
              "total_pages": 5
            }
        """.trimIndent()

        val items = TmdbSource.parseDiscoverJson(json, MediaKind.MOVIE)

        assertEquals(2, items.size)

        val inception = items[0]
        assertEquals("tmdb:27205", inception.id)
        assertEquals("Inception", inception.title)
        assertEquals(MediaKind.MOVIE, inception.kind)
        assertEquals("movie", inception.rawType)
        assertEquals(SourceId.TMDB, inception.source)
        assertEquals("2010", inception.year)
        assertEquals("https://image.tmdb.org/t/p/w500/inc.jpg", inception.poster)
        assertEquals("https://image.tmdb.org/t/p/w1280/inc-back.jpg", inception.backdrop)
        assertEquals("8.8", inception.rating)
        assertTrue(inception.genres.isEmpty()) // genre_ids intentionally ignored
        assertEquals(
            "A thief who steals secrets from deep within the subconscious.",
            inception.overview,
        )
        assertNull(inception.imdbId)

        val darkKnight = items[1]
        assertEquals("tmdb:155", darkKnight.id)
        assertEquals("The Dark Knight", darkKnight.title)
        assertEquals("2008", darkKnight.year)
        assertEquals("https://image.tmdb.org/t/p/w500/dk.jpg", darkKnight.poster)
        assertNull(darkKnight.backdrop)
        assertEquals("8.5", darkKnight.rating)
    }

    @Test
    fun `discover fixture parses tv shape by defaultKind`() {
        val json = """
            {
              "page": 1,
              "results": [
                {
                  "id": 1396,
                  "name": "Breaking Bad",
                  "first_air_date": "2008-01-20",
                  "poster_path": "/bb.jpg",
                  "backdrop_path": "/bb-back.jpg",
                  "vote_average": 9.5,
                  "genre_ids": [18]
                }
              ]
            }
        """.trimIndent()

        val items = TmdbSource.parseDiscoverJson(json, MediaKind.SERIES)

        assertEquals(1, items.size)
        val show = items[0]
        assertEquals("tmdb:1396", show.id)
        assertEquals("Breaking Bad", show.title)
        assertEquals(MediaKind.SERIES, show.kind)
        assertEquals("series", show.rawType)
        assertEquals(SourceId.TMDB, show.source)
        assertEquals("2008", show.year)
        assertEquals("https://image.tmdb.org/t/p/w500/bb.jpg", show.poster)
        assertEquals("https://image.tmdb.org/t/p/w1280/bb-back.jpg", show.backdrop)
        assertEquals("9.5", show.rating)
        assertTrue(show.genres.isEmpty())
    }

    @Test
    fun `search fixture keeps movie and tv and skips person`() {
        val json = """
            {
              "page": 1,
              "results": [
                {
                  "id": 27205,
                  "media_type": "movie",
                  "title": "Inception",
                  "release_date": "2010-07-15",
                  "poster_path": "/inc.jpg",
                  "backdrop_path": "/inc-back.jpg",
                  "vote_average": 8.8
                },
                {
                  "id": 1396,
                  "media_type": "tv",
                  "name": "Breaking Bad",
                  "first_air_date": "2008-01-20",
                  "poster_path": "/bb.jpg",
                  "vote_average": 9.5
                },
                {
                  "id": 287,
                  "media_type": "person",
                  "name": "Brad Pitt",
                  "profile_path": "/bp.jpg"
                },
                {
                  "id": 999,
                  "media_type": "collection",
                  "name": "Some Collection"
                }
              ]
            }
        """.trimIndent()

        val items = TmdbSource.parseSearchJson(json)

        assertEquals(2, items.size)
        assertTrue(items.none { it.title == "Brad Pitt" })

        assertEquals("tmdb:27205", items[0].id)
        assertEquals("Inception", items[0].title)
        assertEquals(MediaKind.MOVIE, items[0].kind)
        assertEquals("2010", items[0].year)
        assertEquals("8.8", items[0].rating)

        assertEquals("tmdb:1396", items[1].id)
        assertEquals("Breaking Bad", items[1].title)
        assertEquals(MediaKind.SERIES, items[1].kind)
        assertEquals("series", items[1].rawType)
        assertEquals("2008", items[1].year)
        assertEquals("9.5", items[1].rating)
    }

    @Test
    fun `details fixture enriches genres runtime trailer and imdb id`() {
        val json = """
            {
              "id": 27205,
              "title": "Inception",
              "overview": "A skilled thief who steals secrets from deep within the subconscious.",
              "release_date": "2010-07-15",
              "poster_path": "/inc.jpg",
              "backdrop_path": "/inc-back.jpg",
              "vote_average": 8.8,
              "runtime": 148,
              "status": "Released",
              "original_language": "en",
              "genres": [
                {"id": 28, "name": "Action"},
                {"id": 878, "name": "Science Fiction"}
              ],
              "external_ids": {"imdb_id": "tt1375666"},
              "videos": {
                "results": [
                  {"key": "teaserYT", "site": "YouTube", "type": "Teaser", "name": "Teaser"},
                  {"key": "vimeoTrailer", "site": "Vimeo", "type": "Trailer", "name": "Vimeo Trailer"},
                  {"key": "realTrailer", "site": "YouTube", "type": "Trailer", "name": "Official Trailer"},
                  {"key": "secondTrailer", "site": "YouTube", "type": "Trailer", "name": "Trailer 2"}
                ]
              }
            }
        """.trimIndent()

        val detail = TmdbSource.parseDetailsJson(json, fallbackItem())

        // TMDB is metadata-only: no files, no cast.
        assertTrue(detail.files.isEmpty())
        assertTrue(detail.cast.isEmpty())

        val item = detail.item
        assertEquals("tmdb:27205", item.id)
        assertEquals("Inception", item.title)
        assertEquals(SourceId.TMDB, item.source)
        assertEquals(MediaKind.MOVIE, item.kind)
        assertEquals("2010", item.year)
        assertEquals("https://image.tmdb.org/t/p/w500/inc.jpg", item.poster)
        assertEquals("https://image.tmdb.org/t/p/w1280/inc-back.jpg", item.backdrop)
        assertEquals("8.8", item.rating)
        assertEquals(listOf("Action", "Science Fiction"), item.genres)
        assertEquals(
            "A skilled thief who steals secrets from deep within the subconscious.",
            item.overview,
        )
        assertEquals("tt1375666", item.imdbId)

        // runtime 148 minutes -> "2h 28m" on both the detail and the item.
        assertEquals("2h 28m", detail.runtime)
        assertEquals("2h 28m", item.runtime)

        // Trailer (YouTube) is picked over the earlier teaser and the Vimeo trailer.
        assertEquals("realTrailer", item.trailerYtId)
        assertEquals(listOf("realTrailer", "secondTrailer"), detail.trailers.map { it.ytId })
        assertEquals("Official Trailer", detail.trailers[0].title)

        assertEquals("Released", detail.status)
        assertEquals("27205", detail.moviedbId)
        assertEquals("2010-07-15", detail.releaseInfo)
        assertEquals(item.overview, detail.synopsis)
        assertEquals("https://image.tmdb.org/t/p/w1280/inc-back.jpg", detail.backdrop)
    }

    @Test
    fun `details fixture for tv uses first episode_run_time and first_air_date`() {
        val json = """
            {
              "id": 1396,
              "name": "Breaking Bad",
              "overview": "A chemistry teacher diagnosed with terminal cancer turns to cooking crystal meth.",
              "first_air_date": "2008-01-20",
              "poster_path": "/bb.jpg",
              "backdrop_path": "/bb-back.jpg",
              "vote_average": 9.5,
              "episode_run_time": [49, 42],
              "status": "Returning Series",
              "genres": [{"id": 18, "name": "Drama"}],
              "external_ids": {"imdb_id": "tt0903747"},
              "videos": {"results": []}
            }
        """.trimIndent()

        val fallback = fallbackItem(id = "tmdb:1396", kind = MediaKind.SERIES)
            .copy(title = "Breaking Bad")
        val detail = TmdbSource.parseDetailsJson(json, fallback)

        assertTrue(detail.files.isEmpty())
        assertEquals(MediaKind.SERIES, detail.item.kind)
        assertEquals("series", detail.item.rawType)
        assertEquals("Breaking Bad", detail.item.title)
        assertEquals("2008", detail.item.year)
        assertEquals(listOf("Drama"), detail.item.genres)
        assertEquals("49m", detail.runtime)
        assertEquals("49m", detail.item.runtime)
        assertEquals("tt0903747", detail.item.imdbId)
        assertEquals("Returning Series", detail.status)
        assertNull(detail.item.trailerYtId)
        assertTrue(detail.trailers.isEmpty())
    }

    @Test
    fun `jwt shaped key uses bearer header only and never appears in urls`() {
        assertTrue(TmdbSource.isJwtShaped(jwtKey))
        assertEquals("", TmdbSource.authQuery(jwtKey))
        assertEquals(mapOf("Authorization" to "Bearer $jwtKey"), TmdbSource.authHeaders(jwtKey))

        val urls = listOf(
            TmdbSource.discoverUrl("movie", 2, jwtKey),
            TmdbSource.discoverUrl("tv", 1, jwtKey),
            TmdbSource.trendingUrl("tv", "week", 3, jwtKey),
            TmdbSource.searchUrl("dark knight", 1, jwtKey),
            TmdbSource.detailsUrl(27205, "movie", jwtKey),
            TmdbSource.detailsUrl("27205", "movie", jwtKey),
        )
        for (url in urls) {
            assertFalse("jwt leaked into url: $url", url.contains(jwtKey))
            assertFalse("api_key leaked into url: $url", url.contains("api_key"))
        }
        assertEquals(
            "https://api.themoviedb.org/3/discover/movie?sort_by=popularity.desc&page=2",
            TmdbSource.discoverUrl("movie", 2, jwtKey),
        )
        assertEquals(
            "https://api.themoviedb.org/3/trending/tv/week?page=3",
            TmdbSource.trendingUrl("tv", "week", 3, jwtKey),
        )
    }

    @Test
    fun `v3 key uses api_key query param and no auth header`() {
        assertFalse(TmdbSource.isJwtShaped(v3Key))
        assertEquals("api_key=$v3Key", TmdbSource.authQuery(v3Key))
        assertEquals("api_key=$v3Key", TmdbSource.authQuery("  $v3Key  "))
        assertTrue(TmdbSource.authHeaders(v3Key).isEmpty())

        assertEquals(
            "https://api.themoviedb.org/3/discover/movie?sort_by=popularity.desc&page=2&api_key=$v3Key",
            TmdbSource.discoverUrl("movie", 2, v3Key),
        )
        assertEquals(
            "https://api.themoviedb.org/3/discover/tv?sort_by=popularity.desc&page=1&api_key=$v3Key",
            TmdbSource.discoverUrl("tv", 1, v3Key),
        )
        assertEquals(
            "https://api.themoviedb.org/3/trending/movie/day?page=1&api_key=$v3Key",
            TmdbSource.trendingUrl("movie", "day", 1, v3Key),
        )
        assertEquals(
            "https://api.themoviedb.org/3/search/multi?query=dark+knight&include_adult=false&page=1&api_key=$v3Key",
            TmdbSource.searchUrl("dark knight", 1, v3Key),
        )
        assertEquals(
            "https://api.themoviedb.org/3/movie/27205?append_to_response=credits,videos,external_ids&api_key=$v3Key",
            TmdbSource.detailsUrl(27205, "movie", v3Key),
        )
    }

    @Test
    fun `non-jwt shapes and blank keys never produce a bearer header`() {
        // Two segments, an empty segment and four segments are not JWT-shaped:
        // they are treated as v3 keys (api_key query param, no header).
        for (key in listOf("aaa.bbb", "aaa..ccc", "aaa.bbb.ccc.ddd")) {
            assertFalse("key=$key", TmdbSource.isJwtShaped(key))
            assertTrue("key=$key", TmdbSource.authHeaders(key).isEmpty())
            assertEquals("key=$key", "api_key=$key", TmdbSource.authQuery(key))
        }
        // Short three-segment tokens still count as JWT-shaped.
        assertTrue(TmdbSource.isJwtShaped("header.payload.signature"))

        for (key in listOf("", "   ")) {
            assertFalse(TmdbSource.isJwtShaped(key))
            assertEquals("", TmdbSource.authQuery(key))
            assertTrue(TmdbSource.authHeaders(key).isEmpty())
            assertFalse(TmdbSource.discoverUrl("movie", 1, key).contains("api_key"))
        }
    }

    @Test
    fun `bounded get is used only when no bearer header is needed`() {
        // v3/blank keys need no custom header, so fetchPage may use the
        // bounded Http.get client; JWT keys must use Http.request.
        assertTrue(TmdbSource.canUseBoundedGet(v3Key))
        assertTrue(TmdbSource.canUseBoundedGet(""))
        assertFalse(TmdbSource.canUseBoundedGet(jwtKey))
    }

    @Test
    fun `malformed inputs return empty lists and fallback detail`() {
        val malformed = listOf("", "   ", "not json", "{", "[", "123", "<html>503</html>", "{}")
        for (input in malformed) {
            assertTrue("discover input=$input", TmdbSource.parseDiscoverJson(input, MediaKind.MOVIE).isEmpty())
            assertTrue("search input=$input", TmdbSource.parseSearchJson(input).isEmpty())
        }

        val fallback = fallbackItem()
        val detail = TmdbSource.parseDetailsJson("not json", fallback)
        assertEquals(fallback, detail.item)
        assertEquals(fallback.overview, detail.synopsis)
        assertEquals(fallback.backdrop ?: fallback.poster, detail.backdrop)
        assertTrue(detail.files.isEmpty())
        assertTrue(detail.trailers.isEmpty())
    }

    @Test
    fun `empty api key makes home and search empty and detail fall back`() = runTest {
        TmdbSource.apiKeyProvider = { "" }
        try {
            assertTrue(TmdbSource.home().isEmpty())
            assertTrue(TmdbSource.search("inception").isEmpty())

            val fallback = fallbackItem()
            val detail = TmdbSource.detail(fallback)
            assertEquals(fallback, detail.item)
            assertTrue(detail.files.isEmpty())
            assertEquals(fallback.overview, detail.synopsis)
        } finally {
            TmdbSource.apiKeyProvider = { "" }
        }
    }

    @Test
    fun `search without media_type infers kind from fields and skips name-only rows`() {
        val json = """
            {"results":[
              {"id":27205,"title":"Inception","release_date":"2010-07-15"},
              {"id":1396,"name":"Breaking Bad","first_air_date":"2008-01-20"},
              {"id":287,"name":"Brad Pitt","profile_path":"/bp.jpg"},
              {"id":10,"name":"Some Collection","poster_path":"/c.jpg"},
              {"id":999,"media_type":"person","name":"Person With Type"}
            ]}
        """.trimIndent()

        val items = TmdbSource.parseSearchJson(json)

        // Absent media_type no longer drops movie/tv hits; person-shaped
        // and name-only dateless rows (Brad Pitt, collection) stay out.
        assertEquals(2, items.size)
        assertEquals(MediaKind.MOVIE, items[0].kind)
        assertEquals("2010", items[0].year)
        assertEquals(MediaKind.SERIES, items[1].kind)
        assertEquals("2008", items[1].year)
    }

    @Test
    fun `duplicate rows within a page are deduped by kind and id`() {
        val json = """
            {"results":[
              {"id":27205,"title":"Inception","release_date":"2010-07-15"},
              {"id":27205,"title":"Inception","release_date":"2010-07-15"},
              {"id":1396,"media_type":"tv","name":"Breaking Bad","first_air_date":"2008-01-20"}
            ]}
        """.trimIndent()

        val items = TmdbSource.parseDiscoverJson(json, MediaKind.MOVIE)

        assertEquals(2, items.size)
        assertEquals("tmdb:27205", items[0].id)
        assertEquals(MediaKind.SERIES, items[1].kind)
    }

    @Test
    fun `invalid and out of window dates emit no year and no releaseInfo`() {
        val listJson = """
            {"results":[
              {"id":1,"title":"Bad Month","release_date":"2010-02-30"},
              {"id":2,"title":"Zero Year","release_date":"0000-01-01"},
              {"id":3,"title":"Far Future","release_date":"9999-01-01"},
              {"id":4,"title":"Good","release_date":"1999-12-31"}
            ]}
        """.trimIndent()
        val items = TmdbSource.parseDiscoverJson(listJson, MediaKind.MOVIE)
        assertEquals(4, items.size)
        assertNull(items[0].year)
        assertNull(items[1].year)
        assertNull(items[2].year)
        assertEquals("1999", items[3].year)

        val fallback = fallbackItem().copy(year = "2010")
        val detail = TmdbSource.parseDetailsJson(
            """{"id":27205,"title":"Inception","release_date":"2010-13-45"}""",
            fallback,
        )
        assertNull(detail.releaseInfo)
        assertEquals("2010", detail.item.year) // falls back, never garbage
    }

    @Test
    fun `image paths reject scheme tricks and protocol relative values`() {
        val json = """
            {"results":[
              {"id":1,"title":"A","poster_path":"httposter.jpg"},
              {"id":2,"title":"B","poster_path":"//evil.example.com/x.jpg"},
              {"id":3,"title":"C","poster_path":"javascript:alert(1)"},
              {"id":4,"title":"D","poster_path":"/../../secret.jpg"},
              {"id":5,"title":"E","poster_path":"https://cdn.example.com/e.jpg"},
              {"id":6,"title":"F","poster_path":"bare.jpg"},
              {"id":7,"title":"G","poster_path":"http://cdn.example.com/g.jpg"}
            ]}
        """.trimIndent()

        val items = TmdbSource.parseDiscoverJson(json, MediaKind.MOVIE)

        // Bare relative filename builds a CDN url (it is not an http URL).
        assertEquals("https://image.tmdb.org/t/p/w500/httposter.jpg", items[0].poster)
        assertNull(items[1].poster)
        assertNull(items[2].poster)
        assertNull(items[3].poster)
        assertEquals("https://cdn.example.com/e.jpg", items[4].poster)
        assertEquals("https://image.tmdb.org/t/p/w500/bare.jpg", items[5].poster)
        assertEquals("http://cdn.example.com/g.jpg", items[6].poster)
    }

    @Test
    fun `fractional and saturating numbers do not become runtimes or ratings`() {
        val fractional = TmdbSource.parseDetailsJson(
            """{"id":27205,"title":"Inception","runtime":148.9,"vote_average":85.0}""",
            fallbackItem(),
        )
        assertNull(fractional.runtime)
        assertNull(fractional.item.rating)

        val integralDouble = TmdbSource.parseDetailsJson(
            """{"id":27205,"title":"Inception","runtime":148.0}""",
            fallbackItem(),
        )
        assertEquals("2h 28m", integralDouble.runtime)
    }

    @Test
    fun `retry after parsing accepts sane seconds only`() {
        assertEquals(5, TmdbSource.parseRetryAfterSeconds(mapOf("Retry-After" to "5")))
        assertEquals(0, TmdbSource.parseRetryAfterSeconds(mapOf("retry-after" to " 0 ")))
        assertNull(TmdbSource.parseRetryAfterSeconds(mapOf("Retry-After" to "999")))
        assertNull(TmdbSource.parseRetryAfterSeconds(mapOf("Retry-After" to "soon")))
        assertNull(TmdbSource.parseRetryAfterSeconds(emptyMap()))
    }

    @Test
    fun `source id is tmdb`() {
        assertEquals(SourceId.TMDB, TmdbSource.id)
        assertEquals("tmdb", TmdbSource.id.key)
    }
}
