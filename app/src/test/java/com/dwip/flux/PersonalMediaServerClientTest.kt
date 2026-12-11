package com.dwip.flux

import com.dwip.flux.data.PersonalMediaServerClient
import com.dwip.flux.data.ServerKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PersonalMediaServerClientTest {

    @Test
    fun `plex sections parse key title type`() {
        val json = """
            {
              "MediaContainer": {
                "size": 2,
                "Directory": [
                  {"key": "1", "title": "Movies", "type": "movie"},
                  {"key": "2", "title": "TV Shows", "type": "show"}
                ]
              }
            }
        """.trimIndent()

        val sections = PersonalMediaServerClient.parsePlexSections(json)

        assertEquals(2, sections.size)
        assertEquals("1", sections[0].key)
        assertEquals("Movies", sections[0].title)
        assertEquals("movie", sections[0].type)
        assertEquals("2", sections[1].key)
        assertEquals("TV Shows", sections[1].title)
        assertEquals("show", sections[1].type)
    }

    @Test
    fun `plex items parse movie and episode with guids`() {
        val json = """
            {
              "MediaContainer": {
                "size": 2,
                "Metadata": [
                  {
                    "ratingKey": "12345",
                    "title": "Inception",
                    "type": "movie",
                    "year": 2010,
                    "rating": 8.8,
                    "summary": "A thief who steals corporate secrets through dream-sharing.",
                    "thumb": "/library/metadata/12345/thumb/1710000000",
                    "art": "/library/metadata/12345/art/1710000000",
                    "duration": 8880000,
                    "guid": "imdb://tt1375666",
                    "Guid": [
                      {"id": "imdb://tt1375666"},
                      {"id": "tmdb://27205"}
                    ]
                  },
                  {
                    "ratingKey": "67890",
                    "title": "Pilot",
                    "type": "episode",
                    "grandparentTitle": "Breaking Bad",
                    "parentIndex": 1,
                    "index": 1,
                    "year": 2008,
                    "rating": 9.0,
                    "summary": "A chemistry teacher learns he has terminal cancer.",
                    "thumb": "/library/metadata/67890/thumb/1710000000",
                    "art": "/library/metadata/67890/art/1710000000",
                    "duration": 2820000,
                    "Guid": [
                      {"id": "imdb://tt0959621"}
                    ]
                  }
                ]
              }
            }
        """.trimIndent()
        val base = "http://plex.local:32400"

        val items = PersonalMediaServerClient.parsePlexItems(json, base)

        assertEquals(2, items.size)

        val movie = items[0]
        assertEquals("12345", movie.id)
        assertEquals("Inception", movie.title)
        assertEquals("movie", movie.type)
        assertEquals(2010, movie.year)
        assertEquals(8.8f, movie.rating!!, 0.001f)
        assertEquals("A thief who steals corporate secrets through dream-sharing.", movie.overview)
        assertEquals("$base/library/metadata/12345/thumb/1710000000", movie.posterUrl)
        assertEquals("$base/library/metadata/12345/art/1710000000", movie.backdropUrl)
        assertEquals("tt1375666", movie.imdbId)
        assertEquals("27205", movie.tmdbId)
        assertNull(movie.season)
        assertNull(movie.episode)
        assertNull(movie.seriesTitle)
        assertEquals(8_880_000L, movie.durationMs)

        val episode = items[1]
        assertEquals("67890", episode.id)
        assertEquals("Pilot", episode.title)
        assertEquals("episode", episode.type)
        assertEquals(2008, episode.year)
        assertEquals(9.0f, episode.rating!!, 0.001f)
        assertEquals("$base/library/metadata/67890/thumb/1710000000", episode.posterUrl)
        assertEquals("$base/library/metadata/67890/art/1710000000", episode.backdropUrl)
        assertEquals("tt0959621", episode.imdbId)
        assertNull(episode.tmdbId)
        assertEquals(1, episode.season)
        assertEquals(1, episode.episode)
        assertEquals("Breaking Bad", episode.seriesTitle)
        assertEquals(2_820_000L, episode.durationMs)
    }

    @Test
    fun `plex items join trailing slash base without double slash`() {
        val json = """{"MediaContainer":{"Metadata":[{"ratingKey":"1","title":"Clip","type":"clip","thumb":"/thumb/1"}]}}"""

        val items = PersonalMediaServerClient.parsePlexItems(json, "http://plex.local:32400/")

        assertEquals(1, items.size)
        assertEquals("video", items[0].type)
        assertEquals("http://plex.local:32400/thumb/1", items[0].posterUrl)
        assertNull(items[0].backdropUrl)
    }

    @Test
    fun `emby items parse movie with provider ids and episode with series parents`() {
        val json = """
            {
              "Items": [
                {
                  "Id": "abc123",
                  "Name": "Inception",
                  "Type": "Movie",
                  "ProductionYear": 2010,
                  "PremiereDate": "2010-07-16T00:00:00Z",
                  "CommunityRating": 8.8,
                  "Overview": "A thief who steals corporate secrets through dream-sharing.",
                  "Genres": ["Sci-Fi", "Action"],
                  "ImageTags": {"Primary": "tagPrimary"},
                  "BackdropImageTags": ["tagBackdrop"],
                  "ProviderIds": {"Imdb": "tt1375666", "Tmdb": "27205"},
                  "RunTimeTicks": 88800000000
                },
                {
                  "Id": "ep1",
                  "Name": "Pilot",
                  "Type": "Episode",
                  "ProductionYear": 2008,
                  "CommunityRating": 9.0,
                  "Overview": "A chemistry teacher learns he has terminal cancer.",
                  "ImageTags": {"Primary": "epTag"},
                  "ProviderIds": {"Imdb": "tt0959621"},
                  "ParentIndexNumber": 1,
                  "IndexNumber": 2,
                  "SeriesName": "Breaking Bad",
                  "RunTimeTicks": 28200000000
                }
              ],
              "TotalRecordCount": 2
            }
        """.trimIndent()
        val base = "http://jelly.local:8096/"

        val items = PersonalMediaServerClient.parseEmbyItems(json, base)

        assertEquals(2, items.size)

        val movie = items[0]
        assertEquals("abc123", movie.id)
        assertEquals("Inception", movie.title)
        assertEquals("movie", movie.type)
        assertEquals(2010, movie.year)
        assertEquals(8.8f, movie.rating!!, 0.001f)
        assertEquals("A thief who steals corporate secrets through dream-sharing.", movie.overview)
        assertEquals("http://jelly.local:8096/Items/abc123/Images/Primary?tag=tagPrimary", movie.posterUrl)
        assertEquals("http://jelly.local:8096/Items/abc123/Images/Backdrop?tag=tagBackdrop", movie.backdropUrl)
        assertEquals("tt1375666", movie.imdbId)
        assertEquals("27205", movie.tmdbId)
        assertNull(movie.season)
        assertNull(movie.episode)
        assertNull(movie.seriesTitle)
        assertEquals(8_880_000L, movie.durationMs)

        val episode = items[1]
        assertEquals("ep1", episode.id)
        assertEquals("Pilot", episode.title)
        assertEquals("episode", episode.type)
        assertEquals(2008, episode.year)
        assertEquals(9.0f, episode.rating!!, 0.001f)
        assertEquals("Breaking Bad", episode.seriesTitle)
        assertEquals(1, episode.season)
        assertEquals(2, episode.episode)
        assertEquals("tt0959621", episode.imdbId)
        assertNull(episode.tmdbId)
        assertEquals("http://jelly.local:8096/Items/ep1/Images/Primary?tag=epTag", episode.posterUrl)
        assertNull(episode.backdropUrl)
        assertEquals(2_820_000L, episode.durationMs)
    }

    @Test
    fun `emby omits tag param when absent and falls back to premiere date year`() {
        val json = """
            {
              "Items": [
                {
                  "Id": "vid1",
                  "Name": "Home Movie",
                  "Type": "Video",
                  "PremiereDate": "2014-03-02T00:00:00Z",
                  "Overview": "Family video."
                }
              ],
              "TotalRecordCount": 1
            }
        """.trimIndent()

        val items = PersonalMediaServerClient.parseEmbyItems(json, "http://emby.local:8096")

        assertEquals(1, items.size)
        val item = items[0]
        assertEquals("video", item.type)
        assertEquals(2014, item.year)
        assertEquals("http://emby.local:8096/Items/vid1/Images/Primary", item.posterUrl)
        assertFalse(item.posterUrl!!.contains("tag="))
        assertNull(item.backdropUrl)
        assertNull(item.durationMs)
    }

    @Test
    fun `malformed and empty json parse to empty lists`() {
        val badInputs = listOf("", "   ", "not json", "<html>503</html>", "{", "{}", "[]")
        for (bad in badInputs) {
            assertTrue(PersonalMediaServerClient.parsePlexSections(bad).isEmpty())
            assertTrue(PersonalMediaServerClient.parsePlexItems(bad, "http://plex.local:32400").isEmpty())
            assertTrue(PersonalMediaServerClient.parseEmbyItems(bad, "http://jelly.local:8096").isEmpty())
        }
        assertTrue(PersonalMediaServerClient.parsePlexSections("""{"MediaContainer":{}}""").isEmpty())
        assertTrue(PersonalMediaServerClient.parseEmbyItems("""{"Items":[]}""", "http://jelly.local:8096").isEmpty())
    }

    @Test
    fun `auth headers per kind`() {
        val token = "SECRET_TOKEN_123"

        assertEquals(
            mapOf("X-Plex-Token" to token),
            PersonalMediaServerClient.authHeaders(ServerKind.PLEX, token),
        )

        val embyExpected = mapOf(
            "X-Emby-Token" to token,
            "Authorization" to "MediaBrowser Token=\"$token\"",
        )
        assertEquals(embyExpected, PersonalMediaServerClient.authHeaders(ServerKind.EMBY, token))
        assertEquals(embyExpected, PersonalMediaServerClient.authHeaders(ServerKind.JELLYFIN, token))
        assertEquals(embyExpected, PersonalMediaServerClient.authHeaders(ServerKind.MEDIA_BROWSER, token))

        assertTrue(PersonalMediaServerClient.authHeaders(ServerKind.PLEX, "  ").isEmpty())
        assertTrue(PersonalMediaServerClient.authHeaders(ServerKind.EMBY, "").isEmpty())
    }

    @Test
    fun `url builders contain no token string`() {
        val token = "SECRET_TOKEN_123"
        val plexBase = "http://plex.local:32400"
        val embyBase = "http://jelly.local:8096"

        val urls = listOf(
            PersonalMediaServerClient.plexSectionsUrl(plexBase),
            PersonalMediaServerClient.plexSectionsUrl("$plexBase/"),
            PersonalMediaServerClient.plexSectionItemsUrl(plexBase, "2"),
            PersonalMediaServerClient.plexSectionItemsUrl(plexBase, "2", start = 50, limit = 25),
            PersonalMediaServerClient.plexSearchUrl(plexBase, "breaking bad"),
            PersonalMediaServerClient.embyItemsUrl(embyBase, parentId = null, searchTerm = "inception"),
            PersonalMediaServerClient.embyItemsUrl(embyBase, parentId = "abc123", startIndex = 10, limit = 5),
            PersonalMediaServerClient.embyItemsUrl(
                embyBase,
                parentId = null,
                searchTerm = null,
                startIndex = 0,
                limit = 100,
                includeItemTypes = "Movie,Series",
            ),
            PersonalMediaServerClient.embyImageUrl(embyBase, "abc123", "Primary", "tagPrimary"),
            PersonalMediaServerClient.embyImageUrl(embyBase, "abc123"),
            PersonalMediaServerClient.embyStreamUrl(embyBase, "abc123"),
        )

        for (url in urls) {
            assertFalse("token leaked into url: $url", url.contains(token))
        }

        // Token belongs in headers only.
        assertTrue(PersonalMediaServerClient.authHeaders(ServerKind.PLEX, token).values.any { it.contains(token) })
        assertTrue(PersonalMediaServerClient.authHeaders(ServerKind.JELLYFIN, token).values.any { it.contains(token) })
    }

    @Test
    fun `plex url builders shape`() {
        val base = "http://plex.local:32400"
        assertEquals("$base/library/sections", PersonalMediaServerClient.plexSectionsUrl(base))
        assertEquals("$base/library/sections", PersonalMediaServerClient.plexSectionsUrl("$base/"))

        val defaults = PersonalMediaServerClient.plexSectionItemsUrl(base, "2")
        assertEquals("$base/library/sections/2/all?containerStart=0&containerSize=100", defaults)

        val paged = PersonalMediaServerClient.plexSectionItemsUrl(base, "2", start = 50, limit = 25)
        assertTrue(paged.contains("/library/sections/2/all"))
        assertTrue(paged.contains("containerStart=50"))
        assertTrue(paged.contains("containerSize=25"))

        val search = PersonalMediaServerClient.plexSearchUrl(base, "breaking bad")
        assertEquals("$base/library/sections/all?title=breaking%20bad", search)
    }

    @Test
    fun `emby url builders shape`() {
        val base = "http://jelly.local:8096"

        val recursive = PersonalMediaServerClient.embyItemsUrl(
            base,
            parentId = null,
            searchTerm = "breaking bad",
            includeItemTypes = "Movie,Series",
        )
        assertTrue(recursive.startsWith("$base/Items?"))
        assertTrue(recursive.contains("Recursive=true"))
        assertTrue(recursive.contains("SearchTerm=breaking%20bad"))
        assertTrue(recursive.contains("IncludeItemTypes=Movie,Series"))
        assertTrue(recursive.contains("StartIndex=0"))
        assertTrue(recursive.contains("Limit=100"))

        val byParent = PersonalMediaServerClient.embyItemsUrl(base, parentId = "abc123", startIndex = 10, limit = 5)
        assertTrue(byParent.contains("ParentId=abc123"))
        assertFalse(byParent.contains("Recursive=true"))
        assertTrue(byParent.contains("StartIndex=10"))
        assertTrue(byParent.contains("Limit=5"))

        assertEquals(
            "$base/Items/abc123/Images/Primary?tag=tagPrimary",
            PersonalMediaServerClient.embyImageUrl(base, "abc123", "Primary", "tagPrimary"),
        )
        assertEquals(
            "$base/Items/abc123/Images/Primary",
            PersonalMediaServerClient.embyImageUrl(base, "abc123"),
        )
        assertEquals(
            "$base/Items/abc123/Images/Backdrop?tag=tagBackdrop",
            PersonalMediaServerClient.embyImageUrl(base, "abc123", "Backdrop", "tagBackdrop"),
        )
        assertEquals(
            "$base/Videos/abc123/stream?static=true",
            PersonalMediaServerClient.embyStreamUrl(base, "abc123"),
        )
    }
}
