package com.dwip.flux

import com.dwip.flux.data.MediaKind
import com.dwip.flux.data.TmdbPersonClient
import com.dwip.flux.data.TmdbSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TmdbPersonClientTest {

    private val jwtKey =
        "eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9.eyJhdWQiOiIxMjM0NTY3ODkwIiwic3ViIjoiYSIsInNjb3BlcyI6WyJhcGlfcmVhZCJdLCJ2IjoxfQ.SflKxwRJSMeKKF2QT4fwpMeJf36POk6yJV_adQssw5c"
    private val v3Key = "0123456789abcdef0123456789abcdef"

    @Test
    fun `jwt key never appears in person client urls`() {
        val urls = listOf(
            TmdbPersonClient.creditsUrl("27205", MediaKind.MOVIE, null, null, jwtKey),
            TmdbPersonClient.creditsUrl("1396", MediaKind.SERIES, null, null, jwtKey),
            TmdbPersonClient.creditsUrl("1396", MediaKind.SERIES, 0, 1, jwtKey),
            TmdbPersonClient.personSearchUrl("Brad Pitt", jwtKey),
            TmdbPersonClient.personDetailUrl(287, jwtKey),
        )
        for (url in urls) {
            assertFalse("jwt leaked into url: $url", url.contains(jwtKey))
            assertFalse("api_key leaked into url: $url", url.contains("api_key"))
        }
        assertEquals(
            mapOf("Authorization" to "Bearer $jwtKey"),
            TmdbSource.authHeaders(jwtKey),
        )
    }

    @Test
    fun `v3 key rides the query string in person client urls`() {
        assertTrue(
            TmdbPersonClient.creditsUrl("27205", MediaKind.MOVIE, null, null, v3Key)
                .endsWith("credits?api_key=$v3Key"),
        )
        assertTrue(
            TmdbPersonClient.personSearchUrl("Brad Pitt", v3Key)
                .contains("query=Brad+Pitt&api_key=$v3Key"),
        )
        assertTrue(
            TmdbPersonClient.personDetailUrl(287, v3Key)
                .contains("append_to_response=combined_credits,external_ids&api_key=$v3Key"),
        )
    }

    @Test
    fun `series without valid season episode uses aggregate credits`() {
        val url = TmdbPersonClient.creditsUrl("1396", MediaKind.SERIES, -1, 0, v3Key)
        assertTrue(url.contains("/tv/1396/aggregate_credits"))
    }

    @Test
    fun `credits cast skips null names and dedupes case insensitively`() {
        val json = """
            {"cast":[
              {"name":null,"character":"Ghost"},
              {"name":"Leonardo DiCaprio","character":"Dom Cobb","profile_path":"/leo.jpg"},
              {"name":"leonardo dicaprio","character":"Duplicate"},
              {"name":"Elliot Page","character":null}
            ],"crew":[]}
        """.trimIndent()

        val cast = TmdbPersonClient.parseTmdbCreditsCast(json)

        assertEquals(2, cast.size)
        assertEquals("Leonardo DiCaprio", cast[0].name)
        assertEquals("https://image.tmdb.org/t/p/w500/leo.jpg", cast[0].photo)
        assertNull(cast[1].role)
    }

    @Test
    fun `person pick prefers exact name match over first hit`() {
        val json = """
            {"results":[
              {"id":111,"name":"John Smith (actor)"},
              {"id":222,"name":"john smith"},
              {"id":333,"name":"Other"}
            ]}
        """.trimIndent()

        assertEquals(222, TmdbPersonClient.pickTmdbPersonId(json, "John Smith"))
        // No exact match: fall back to the first hit, as before.
        assertEquals(111, TmdbPersonClient.pickTmdbPersonId(json, "Nobody Here"))
        assertNull(TmdbPersonClient.pickTmdbPersonId("not json", "John Smith"))
    }

    @Test
    fun `person json null name returns null instead of a person named null`() {
        assertNull(TmdbPersonClient.parseTmdbPersonJson("""{"id":1,"name":null}"""))
    }

    @Test
    fun `person credits validate dates and dedupe by tmdb id not title year`() {
        val json = """
            {
              "id": 525,
              "name": "Christopher Nolan",
              "birthday": "1970-07-30",
              "combined_credits": {
                "cast": [
                  {"id":27205,"media_type":"movie","title":"Inception","release_date":"garbage-date","character":"Man in Hotel Cafe"},
                  {"id":999,"media_type":"movie","title":"Inception","release_date":"2010-07-15","character":"Remake"},
                  {"id":1396,"name":"Breaking Bad","first_air_date":"2008-01-20","character":"Guest"}
                ],
                "crew": [
                  {"id":27205,"media_type":"movie","title":"Inception","release_date":"2010-07-15","job":"Director"}
                ]
              }
            }
        """.trimIndent()

        val person = TmdbPersonClient.parseTmdbPersonJson(json)!!

        // Cast+crew Inception (same TMDB id) collapses to one row even
        // though the cast entry's date is garbage; the distinct same-title
        // film 999 survives. The garbage date yields no year/date string.
        assertEquals(3, person.allCreditsCount)
        val inception = person.popularCredits.first { it.mediaItem.id == "tmdb:27205" }
        assertNull(inception.mediaItem.year)
        assertNull(inception.releaseDate)
        val remake = person.popularCredits.first { it.mediaItem.id == "tmdb:999" }
        assertEquals("2010", remake.mediaItem.year)
        // media_type absent on the TV entry: inferred series from fields.
        val show = person.popularCredits.first { it.mediaItem.id == "tmdb:1396" }
        assertEquals(MediaKind.SERIES, show.mediaItem.kind)
        assertEquals("2008", show.mediaItem.year)
    }

    @Test
    fun `keyless wikidata credits include movies and tv with imdb ids`() {
        val json = """
            {
              "results": {
                "bindings": [
                  {
                    "work": {"value": "http://www.wikidata.org/entity/Q1"},
                    "workLabel": {"value": "Fight Club"},
                    "imdb": {"value": "tt0137523"},
                    "date": {"value": "1999-10-15T00:00:00Z"},
                    "type": {"value": "http://www.wikidata.org/entity/Q11424"}
                  },
                  {
                    "work": {"value": "http://www.wikidata.org/entity/Q2"},
                    "workLabel": {"value": "Mindhunter"},
                    "imdb": {"value": "tt5290382"},
                    "date": {"value": "2017-10-13T00:00:00Z"},
                    "type": {"value": "http://www.wikidata.org/entity/Q5398426"}
                  }
                ]
              }
            }
        """.trimIndent()
        val credits = TmdbPersonClient.parseWikidataCredits(json)
        assertEquals(2, credits.size)
        val movie = credits.first { it.mediaItem.imdbId == "tt0137523" }
        assertEquals(MediaKind.MOVIE, movie.mediaItem.kind)
        assertEquals("Fight Club", movie.mediaItem.title)
        assertEquals("1999", movie.mediaItem.year)
        val show = credits.first { it.mediaItem.imdbId == "tt5290382" }
        assertEquals(MediaKind.SERIES, show.mediaItem.kind)
        assertEquals("2017", show.mediaItem.year)
    }

    @Test
    fun `birthday line tolerates invalid deathday and year only birthdays`() {
        assertTrue(
            TmdbPersonClient.formatTmdbBirthday("1970-07-30", "2020-13-01")!!.startsWith("Born Jul 30, 1970"),
        )
        assertEquals("Born 1970", TmdbPersonClient.formatTmdbBirthday("1970", null))
        assertNull(TmdbPersonClient.formatTmdbBirthday("1970-13-40", null))
        assertNull(TmdbPersonClient.formatTmdbBirthday("not-a-date", null))
        assertNull(TmdbPersonClient.formatTmdbBirthday(null, null))
        // Death before birth (bad data) shows no age.
        assertEquals(
            "Born Jul 30, 1970",
            TmdbPersonClient.formatTmdbBirthday("1970-07-30", "1960-01-01"),
        )
    }
}
