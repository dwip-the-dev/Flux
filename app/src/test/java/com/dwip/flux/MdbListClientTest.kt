package com.dwip.flux

import com.dwip.flux.data.MdbListClient
import com.dwip.flux.data.MdbListEntry
import com.dwip.flux.data.mdblistTrendingUrl
import com.dwip.flux.data.parseMdbListJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MdbListClientTest {

    private fun entry(
        title: String,
        mediatype: String = "movie",
        year: Int? = null,
        imdbId: String? = null,
        tmdbId: Int? = null,
        posterUrl: String? = null,
        rating: Float? = null,
        rank: Int? = null,
    ) = MdbListEntry(
        title = title,
        mediatype = mediatype,
        year = year,
        imdbId = imdbId,
        tmdbId = tmdbId,
        posterUrl = posterUrl,
        rating = rating,
        rank = rank,
    )

    @Test
    fun `mdb list array fixture parses movie and tv rows with rating rank and poster expansion`() {
        val json = """
            [
              {
                "title": "Inception",
                "mediatype": "movie",
                "release_year": 2010,
                "imdbid": "tt1375666",
                "tmdb_id": 27205,
                "poster_path": "/9gk7adHYeDvHkCSEqAvQNLV5Uge.jpg",
                "rating": 8.8,
                "rank": 1
              },
              {
                "name": "Breaking Bad",
                "type": "series",
                "first_air_date": "2008-01-20",
                "imdb_id": "tt0903747",
                "tmdbId": "1396",
                "poster": "https://example.com/bb.jpg",
                "vote_average": "9.5",
                "rank": "2"
              }
            ]
        """.trimIndent()

        val entries = MdbListClient.parseMdbListJson(json)

        assertEquals(2, entries.size)

        val movie = entries[0]
        assertEquals("Inception", movie.title)
        assertEquals("movie", movie.mediatype)
        assertEquals(2010, movie.year)
        assertEquals("tt1375666", movie.imdbId)
        assertEquals(27205, movie.tmdbId)
        assertEquals(
            "https://image.tmdb.org/t/p/w500/9gk7adHYeDvHkCSEqAvQNLV5Uge.jpg",
            movie.posterUrl,
        )
        assertEquals(8.8f, movie.rating)
        assertEquals(1, movie.rank)

        val tv = entries[1]
        assertEquals("Breaking Bad", tv.title)
        assertEquals("tv", tv.mediatype) // "series" normalised to "tv"
        assertEquals(2008, tv.year)
        assertEquals("tt0903747", tv.imdbId)
        assertEquals(1396, tv.tmdbId) // numeric String accepted
        assertEquals("https://example.com/bb.jpg", tv.posterUrl)
        assertEquals(9.5f, tv.rating)
        assertEquals(2, tv.rank)
    }

    @Test
    fun `mdb list wrapper objects items results and list are accepted`() {
        val row = """
            {"title":"Inception","mediatype":"movie","year":2010,"imdbId":"tt1375666","communityRating":8.8}
        """.trimIndent()

        for (wrapper in listOf("items", "results", "list")) {
            val entries = MdbListClient.parseMdbListJson("""{"$wrapper":[$row]}""")
            assertEquals("wrapper=$wrapper", 1, entries.size)
            assertEquals("Inception", entries[0].title)
            assertEquals("tt1375666", entries[0].imdbId)
            assertEquals(8.8f, entries[0].rating)
        }
    }

    @Test
    fun `mdb list skips blank titles drops invalid imdb ids and keeps junk neighbours`() {
        val json = """
            [
              {"title": "   ", "mediatype": "movie", "imdbid": "tt0000001"},
              {
                "name": "No Imdb Movie",
                "media_type": "movie",
                "year": "2020-05-01",
                "imdbid": "nm1234567",
                "tmdb": "not-a-number",
                "poster_path": "/x.jpg",
                "communityRating": 7.25
              },
              "junk",
              {"title": "Valid Show", "mediatype": "tv", "release_year": "2019", "imdbId": "tt0000002"}
            ]
        """.trimIndent()

        val entries = MdbListClient.parseMdbListJson(json)

        assertEquals(2, entries.size)
        assertEquals("No Imdb Movie", entries[0].title)
        assertNull(entries[0].imdbId) // "nm..." does not match ^tt\d+$
        assertNull(entries[0].tmdbId)
        assertEquals(2020, entries[0].year)
        assertEquals("https://image.tmdb.org/t/p/w500/x.jpg", entries[0].posterUrl)
        assertEquals(7.25f, entries[0].rating)
        assertEquals("Valid Show", entries[1].title)
        assertEquals("tv", entries[1].mediatype)
        assertEquals(2019, entries[1].year)
    }

    @Test
    fun `tmdb results fixture maps id infers tv from name and first air date and expands poster`() {
        val json = """
            {
              "page": 1,
              "results": [
                {
                  "id": 27205,
                  "title": "Inception",
                  "release_date": "2010-07-15",
                  "poster_path": "/inc.jpg",
                  "vote_average": 8.8
                },
                {
                  "id": 1396,
                  "name": "Breaking Bad",
                  "first_air_date": "2008-01-20",
                  "poster_path": "/bb.jpg",
                  "vote_average": 9.5
                },
                {
                  "id": 999,
                  "name": "Explicit Show",
                  "media_type": "tv",
                  "first_air_date": "2021-03-01",
                  "poster_path": null,
                  "vote_average": 7
                }
              ]
            }
        """.trimIndent()

        val entries = MdbListClient.parseTmdbListJson(json)

        assertEquals(3, entries.size)

        assertEquals("Inception", entries[0].title)
        assertEquals("movie", entries[0].mediatype)
        assertEquals(27205, entries[0].tmdbId)
        assertEquals(2010, entries[0].year)
        assertEquals("https://image.tmdb.org/t/p/w500/inc.jpg", entries[0].posterUrl)
        assertEquals(8.8f, entries[0].rating)
        assertNull(entries[0].imdbId)
        assertNull(entries[0].rank)

        assertEquals("Breaking Bad", entries[1].title)
        assertEquals("tv", entries[1].mediatype) // inferred: name + first_air_date, no media_type
        assertEquals(1396, entries[1].tmdbId)
        assertEquals(2008, entries[1].year)
        assertEquals("https://image.tmdb.org/t/p/w500/bb.jpg", entries[1].posterUrl)
        assertEquals(9.5f, entries[1].rating)

        assertEquals("Explicit Show", entries[2].title)
        assertEquals("tv", entries[2].mediatype)
        assertEquals(999, entries[2].tmdbId)
        assertNull(entries[2].posterUrl)
        assertEquals(7f, entries[2].rating)
    }

    @Test
    fun `malformed inputs return empty list for both parsers and never throw`() {
        val malformed = listOf(
            "",
            "   ",
            "not json",
            "{",
            "[",
            "{}",
            "[]",
            """{"foo":[]}""",
            """{"results":{}}""",
            "123",
            "<html>503</html>",
        )
        for (input in malformed) {
            assertTrue("mdb input=$input", MdbListClient.parseMdbListJson(input).isEmpty())
            assertTrue("tmdb input=$input", MdbListClient.parseTmdbListJson(input).isEmpty())
        }
    }

    @Test
    fun `dedupe entries prefers imdb then tmdb then lowercased title`() {
        val entries = listOf(
            entry("Inception", imdbId = "tt1375666", tmdbId = 27205),
            entry("Inception Duplicate", imdbId = "tt1375666", tmdbId = 999999),
            entry("Tmdb Only", tmdbId = 27205),
            entry("Tmdb Only Duplicate", tmdbId = 27205),
            entry("Same Title"),
            entry("SAME TITLE"),
            entry("Inception"), // no ids: keyed by title, distinct from the imdb-keyed first entry
        )

        val deduped = MdbListClient.dedupeEntries(entries)

        assertEquals(
            listOf("Inception", "Tmdb Only", "Same Title", "Inception"),
            deduped.map { it.title },
        )
        assertTrue(MdbListClient.dedupeEntries(emptyList()).isEmpty())
    }

    @Test
    fun `url builders build expected urls and never embed the api key`() {
        val apiKey = "dummy-test-key"

        val listUrl = MdbListClient.mdblistListJsonUrl("12345")
        assertEquals("https://api.mdblist.com/lists/12345", listUrl)

        val headers = MdbListClient.mdblistAuthHeaders(apiKey)
        assertEquals(mapOf("X-API-Key" to apiKey), headers)

        assertFalse(listUrl.contains(apiKey))
        assertFalse(MdbListClient.mdblistTrendingUrl("movie").contains(apiKey))
        assertFalse(MdbListClient.mdblistWebUrl("user/top-250").contains(apiKey))

        assertEquals(
            "https://api.mdblist.com/lists/trending/movie?limit=20",
            MdbListClient.mdblistTrendingUrl("movie"),
        )
        assertEquals(
            "https://api.mdblist.com/lists/trending/tv?limit=5",
            MdbListClient.mdblistTrendingUrl("tv", 5),
        )
        assertEquals(
            "https://mdblist.com/lists/user/top-250",
            MdbListClient.mdblistWebUrl("user/top-250"),
        )

        // Top-level delegates agree with the object API.
        assertEquals(listUrl, MdbListClient.mdblistListJsonUrl("12345"))
        assertEquals(
            "https://api.mdblist.com/lists/trending/movie?limit=20",
            mdblistTrendingUrl("movie"),
        )
        assertEquals(1, parseMdbListJson("""[{"title":"Inception"}]""").size)
    }
}
