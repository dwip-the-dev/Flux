package com.dwip.flux

import com.dwip.flux.data.AniListClient
import com.dwip.flux.data.AniListMedia
import com.dwip.flux.data.AniListStatus
import com.dwip.flux.data.ENDPOINT
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AniListClientTest {

    @Test
    fun `endpoint const is the anilist graphql url`() {
        assertEquals("https://graphql.anilist.co", ENDPOINT)
        assertEquals("https://graphql.anilist.co", AniListClient.ENDPOINT)
    }

    @Test
    fun `auth headers bearer trims token and blank token gives empty map`() {
        assertEquals(
            mapOf("Authorization" to "Bearer abc123"),
            AniListClient.authHeaders("  abc123  "),
        )
        assertTrue(AniListClient.authHeaders("").isEmpty())
        assertTrue(AniListClient.authHeaders("   ").isEmpty())
    }

    @Test
    fun `status mapping round-trips all values`() {
        val expected = mapOf(
            AniListStatus.CURRENT to "watching",
            AniListStatus.PLANNING to "planned",
            AniListStatus.COMPLETED to "completed",
            AniListStatus.DROPPED to "dropped",
            AniListStatus.PAUSED to "paused",
            AniListStatus.REPEATING to "rewatching",
        )
        assertEquals(expected.size, AniListStatus.entries.size)
        for ((status, flux) in expected) {
            assertEquals(flux, status.toFluxStatus())
            assertEquals(status, AniListStatus.fromFluxStatus(flux))
            // Round-trip through the flux string lands back on the same status.
            assertEquals(status, AniListStatus.fromFluxStatus(status.toFluxStatus()))
        }
    }

    @Test
    fun `fromFluxStatus accepts raw anilist names case-insensitively and trims`() {
        assertEquals(AniListStatus.CURRENT, AniListStatus.fromFluxStatus("CURRENT"))
        assertEquals(AniListStatus.PLANNING, AniListStatus.fromFluxStatus("planning"))
        assertEquals(AniListStatus.COMPLETED, AniListStatus.fromFluxStatus("Completed"))
        assertEquals(AniListStatus.DROPPED, AniListStatus.fromFluxStatus(" Dropped "))
        assertEquals(AniListStatus.PAUSED, AniListStatus.fromFluxStatus("PAUSED"))
        assertEquals(AniListStatus.REPEATING, AniListStatus.fromFluxStatus("Repeating"))
        assertEquals(AniListStatus.CURRENT, AniListStatus.fromFluxStatus("Watching"))
        assertEquals(AniListStatus.PLANNING, AniListStatus.fromFluxStatus("PLANNED"))
        assertEquals(AniListStatus.REPEATING, AniListStatus.fromFluxStatus("rewatching"))
    }

    @Test
    fun `fromFluxStatus unknown blank and null give null`() {
        assertNull(AniListStatus.fromFluxStatus("unknown-status"))
        assertNull(AniListStatus.fromFluxStatus("watch"))
        assertNull(AniListStatus.fromFluxStatus(""))
        assertNull(AniListStatus.fromFluxStatus("   "))
        assertNull(AniListStatus.fromFluxStatus(null))
    }

    @Test
    fun `display title prefers english then romaji then native then unknown id`() {
        fun media(
            native: String? = null,
            romaji: String? = null,
            english: String? = null,
        ) = AniListMedia(
            id = 42,
            titleNative = native,
            titleRomaji = romaji,
            titleEnglish = english,
            coverImage = null,
            bannerImage = null,
            averageScore = null,
            episodes = null,
            seasonYear = null,
            format = null,
            trailerYtId = null,
            status = null,
        )

        assertEquals("English", media(native = "Native", romaji = "Romaji", english = "English").displayTitle())
        assertEquals("Romaji", media(native = "Native", romaji = "Romaji").displayTitle())
        assertEquals("Native", media(native = "Native").displayTitle())
        assertEquals("Unknown 42", media().displayTitle())
    }

    @Test
    fun `search payload carries query and variables without token`() {
        val token = "secret-token-123"

        val payload = AniListClient.searchPayload("Cowboy Bebop", page = 2, perPage = 10, type = "ANIME")
        val root = JSONObject(payload)

        val variables = root.getJSONObject("variables")
        assertEquals("Cowboy Bebop", variables.getString("search"))
        assertEquals("ANIME", variables.getString("type"))
        assertEquals(2, variables.getInt("page"))
        assertEquals(10, variables.getInt("perPage"))

        val query = root.getString("query")
        assertTrue(query.contains("Page"))
        assertTrue(query.contains("media"))
        assertTrue(query.contains("coverImage"))
        assertTrue(query.contains("large"))
        assertTrue(query.contains("trailer"))
        assertTrue(query.contains("bannerImage"))
        assertTrue(query.contains("averageScore"))

        assertFalse(payload.contains(token))
        assertFalse(payload.contains("Authorization"))
        // The token only ever lives in the header map.
        assertEquals("Bearer $token", AniListClient.authHeaders(token)["Authorization"])
        assertFalse(ENDPOINT.contains(token))
    }

    @Test
    fun `search payload defaults are page 1 perPage 20 type ANIME`() {
        val variables = JSONObject(AniListClient.searchPayload("Naruto")).getJSONObject("variables")
        assertEquals("Naruto", variables.getString("search"))
        assertEquals("ANIME", variables.getString("type"))
        assertEquals(1, variables.getInt("page"))
        assertEquals(20, variables.getInt("perPage"))
    }

    @Test
    fun `save entry payload has mutation and variables and contains no token`() {
        val token = "secret-token-123"

        val payload = AniListClient.saveEntryPayload(
            mediaId = 21,
            status = AniListStatus.CURRENT,
            progress = 7,
            score = 8.5f,
        )
        val root = JSONObject(payload)

        val query = root.getString("query")
        assertTrue(query.contains("mutation SaveMediaListEntry"))
        assertTrue(query.contains("SaveMediaListEntry"))
        assertTrue(query.contains("\$mediaId"))
        assertTrue(query.contains("\$status"))
        assertTrue(query.contains("\$progress"))
        assertTrue(query.contains("\$score"))

        val variables = root.getJSONObject("variables")
        assertEquals(21, variables.getInt("mediaId"))
        assertEquals("CURRENT", variables.getString("status"))
        assertEquals(7, variables.getInt("progress"))
        assertEquals(8.5, variables.getDouble("score"), 0.001)

        assertFalse(payload.contains(token))
        assertFalse(payload.contains("Authorization"))
        assertFalse(payload.contains("Bearer"))
    }

    @Test
    fun `save entry payload omits null progress and score`() {
        val root = JSONObject(
            AniListClient.saveEntryPayload(
                mediaId = 5,
                status = AniListStatus.PLANNING,
                progress = null,
                score = null,
            )
        )
        val variables = root.getJSONObject("variables")
        assertEquals(5, variables.getInt("mediaId"))
        assertEquals("PLANNING", variables.getString("status"))
        assertFalse(variables.has("progress"))
        assertFalse(variables.has("score"))
    }

    @Test
    fun `viewer payload queries id and name with no variables`() {
        val payload = AniListClient.viewerPayload()
        val root = JSONObject(payload)
        val query = root.getString("query")
        assertTrue(query.contains("Viewer"))
        assertTrue(query.contains("id"))
        assertTrue(query.contains("name"))
        // Query takes no variables, so the key is absent (see viewerPayload docs).
        assertFalse(root.has("variables"))
    }

    @Test
    fun `search fixture parses two media with trailer rules and fields`() {
        val json = """
            {
              "data": {
                "Page": {
                  "media": [
                    {
                      "id": 21,
                      "title": {
                        "romaji": "Cowboy Bebop",
                        "native": "カウボーイビバップ",
                        "english": "Cowboy Bebop",
                        "userPreferred": "Cowboy Bebop"
                      },
                      "coverImage": { "large": "https://cdn.example/21.jpg" },
                      "bannerImage": "https://cdn.example/21-banner.jpg",
                      "averageScore": 86,
                      "episodes": 26,
                      "seasonYear": 1998,
                      "format": "TV",
                      "status": "FINISHED",
                      "trailer": { "id": "qig4KOK2RTo", "site": "youtube" }
                    },
                    {
                      "id": 22,
                      "title": {
                        "romaji": "Trigun",
                        "native": "トライガン",
                        "english": null,
                        "userPreferred": "Trigun"
                      },
                      "coverImage": { "large": "https://cdn.example/22.jpg" },
                      "bannerImage": null,
                      "averageScore": 78,
                      "episodes": 26,
                      "seasonYear": 1998,
                      "format": "TV",
                      "status": "FINISHED",
                      "trailer": { "id": "dailymotion123", "site": "dailymotion" }
                    },
                    {
                      "id": 23,
                      "title": { "romaji": "Monster", "native": null, "english": null },
                      "coverImage": null,
                      "bannerImage": null,
                      "averageScore": null,
                      "episodes": null,
                      "seasonYear": null,
                      "format": "TV",
                      "status": "FINISHED",
                      "trailer": null
                    },
                    { "id": 0, "title": { "romaji": "Zero Id" } },
                    { "id": -3, "title": { "romaji": "Negative Id" } }
                  ]
                }
              }
            }
        """.trimIndent()

        val media = AniListClient.parseSearchResponse(json)

        // Zero/negative ids are skipped.
        assertEquals(3, media.size)

        val bebop = media[0]
        assertEquals(21, bebop.id)
        assertEquals("カウボーイビバップ", bebop.titleNative)
        assertEquals("Cowboy Bebop", bebop.titleRomaji)
        assertEquals("Cowboy Bebop", bebop.titleEnglish)
        assertEquals("Cowboy Bebop", bebop.displayTitle())
        assertEquals("https://cdn.example/21.jpg", bebop.coverImage)
        assertEquals("https://cdn.example/21-banner.jpg", bebop.bannerImage)
        assertEquals(86, bebop.averageScore)
        assertEquals(26, bebop.episodes)
        assertEquals(1998, bebop.seasonYear)
        assertEquals("TV", bebop.format)
        assertEquals("FINISHED", bebop.status)
        assertEquals("qig4KOK2RTo", bebop.trailerYtId)

        val trigun = media[1]
        assertEquals(22, trigun.id)
        assertNull(trigun.titleEnglish)
        assertEquals("Trigun", trigun.displayTitle()) // romaji fallback
        assertEquals("https://cdn.example/22.jpg", trigun.coverImage)
        assertNull(trigun.bannerImage)
        assertEquals(78, trigun.averageScore)
        // Trailer exists but is not on YouTube, so no YT id is kept.
        assertNull(trigun.trailerYtId)

        val monster = media[2]
        assertEquals(23, monster.id)
        assertNull(monster.coverImage)
        assertNull(monster.averageScore)
        assertNull(monster.episodes)
        assertNull(monster.seasonYear)
        // Trailer is JSON null on the wire.
        assertNull(monster.trailerYtId)
    }

    @Test
    fun `entry fixture parses fields including integer score as float`() {
        val json = """
            {
              "data": {
                "SaveMediaListEntry": {
                  "id": 9001,
                  "mediaId": 21,
                  "status": "CURRENT",
                  "progress": 12,
                  "score": 8
                }
              }
            }
        """.trimIndent()

        val entry = AniListClient.parseEntryResponse(json)
        assertEquals(9001, entry?.id)
        assertEquals(21, entry?.mediaId)
        assertEquals(AniListStatus.CURRENT, entry?.status)
        assertEquals("watching", entry?.status?.toFluxStatus())
        assertEquals(12, entry?.progress)
        assertEquals(8f, entry?.score)
    }

    @Test
    fun `entry fixture parses fractional score and null fields`() {
        val json = """
            {
              "data": {
                "SaveMediaListEntry": {
                  "id": 9002,
                  "mediaId": 22,
                  "status": "PLANNING",
                  "progress": null,
                  "score": 7.5
                }
              }
            }
        """.trimIndent()

        val entry = AniListClient.parseEntryResponse(json)
        assertEquals(9002, entry?.id)
        assertEquals(22, entry?.mediaId)
        assertEquals(AniListStatus.PLANNING, entry?.status)
        assertNull(entry?.progress)
        assertEquals(7.5f, entry?.score)
    }

    @Test
    fun `viewer fixture parses id and name`() {
        val json = """
            {
              "data": {
                "Viewer": { "id": 424242, "name": "spike" }
              }
            }
        """.trimIndent()

        assertEquals(424242 to "spike", AniListClient.parseViewerResponse(json))
        assertEquals(
            7 to null,
            AniListClient.parseViewerResponse("""{"data":{"Viewer":{"id":7}}}"""),
        )
    }

    @Test
    fun `malformed and empty inputs return empty or null and never throw`() {
        val malformed = listOf(
            "",
            "   ",
            "not json",
            "{",
            "[",
            "{}",
            "[]",
            """{"data":{}}""",
            """{"data":{"Page":{}}}""",
            """{"data":{"Page":{"media":{}}}}""",
            """{"errors":[{"message":"boom"}]}""",
            "123",
            "<html>503</html>",
        )
        for (input in malformed) {
            assertTrue("search input=$input", AniListClient.parseSearchResponse(input).isEmpty())
            assertNull("entry input=$input", AniListClient.parseEntryResponse(input))
            assertNull("viewer input=$input", AniListClient.parseViewerResponse(input))
        }

        // Present-but-empty containers are malformed for entry/viewer too.
        assertNull(AniListClient.parseEntryResponse("""{"data":{"SaveMediaListEntry":{}}}"""))
        assertNull(AniListClient.parseViewerResponse("""{"data":{"Viewer":{}}}"""))
        assertNull(AniListClient.parseEntryResponse("""{"data":{"SaveMediaListEntry":{"id":1}}}"""))
        assertTrue(
            AniListClient.parseSearchResponse("""{"data":{"Page":{"media":[]}}}""").isEmpty()
        )
    }
}
