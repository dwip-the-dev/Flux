package com.dwip.flux

import com.dwip.flux.data.StremioAddonClient
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StremioParityTest {

    private val manifestJson = JSONObject(
        """
        {
          "id": "community.example.addon",
          "name": "Example Addon",
          "behaviorHints": {"configurable": true},
          "catalogs": [
            {
              "type": "movie",
              "id": "top",
              "name": "Top Movies",
              "extra": [
                {"name": "genre", "options": ["Action", "Sci-Fi & Beyond"]},
                {"name": "search"},
                {"name": "skip", "isRequired": true}
              ]
            },
            {
              "type": "series",
              "id": "plain-series",
              "name": "Plain Series"
            }
          ]
        }
        """.trimIndent(),
    )

    @Test
    fun `parseCatalogInfos parses catalogs with extras and skips blank id or type`() {
        val catalogs = StremioAddonClient.parseCatalogInfos(manifestJson)
        assertEquals(2, catalogs.size)

        val movies = catalogs[0]
        assertEquals("top", movies.id)
        assertEquals("movie", movies.type)
        assertEquals("Top Movies", movies.name)
        assertEquals(3, movies.extra.size)

        val genre = movies.extra[0]
        assertEquals("genre", genre.name)
        assertFalse(genre.isRequired)
        assertEquals(listOf("Action", "Sci-Fi & Beyond"), genre.options)

        val search = movies.extra[1]
        assertEquals("search", search.name)
        assertFalse(search.isRequired)
        assertTrue(search.options.isEmpty())

        val skip = movies.extra[2]
        assertEquals("skip", skip.name)
        assertTrue(skip.isRequired)

        val plain = catalogs[1]
        assertEquals("plain-series", plain.id)
        assertEquals("series", plain.type)
        assertEquals("Plain Series", plain.name)
        assertTrue(plain.extra.isEmpty())

        // Blank id/type rows are skipped; a missing name stays null.
        val sparse = JSONObject(
            """
            {"catalogs": [
              {"id": "", "type": "movie", "name": "No Id"},
              {"id": "no-type", "type": " ", "name": "No Type"},
              {"id": "unnamed", "type": "series"}
            ]}
            """.trimIndent(),
        )
        val parsedSparse = StremioAddonClient.parseCatalogInfos(sparse)
        assertEquals(1, parsedSparse.size)
        assertEquals("unnamed", parsedSparse[0].id)
        assertNull(parsedSparse[0].name)
    }

    @Test
    fun `parseCatalogInfos returns empty for malformed manifests`() {
        assertTrue(StremioAddonClient.parseCatalogInfos(JSONObject("{}")).isEmpty())
        assertTrue(
            StremioAddonClient.parseCatalogInfos(JSONObject("""{"catalogs": "nope"}""")).isEmpty(),
        )
        assertTrue(
            StremioAddonClient.parseCatalogInfos(JSONObject("""{"catalogs": []}""")).isEmpty(),
        )
    }

    @Test
    fun `catalogExtrasOf and genreOptionsOf resolve extras by catalog id`() {
        val extras = StremioAddonClient.catalogExtrasOf(manifestJson, "top")
        assertEquals(listOf("genre", "search", "skip"), extras.map { it.name })

        assertTrue(StremioAddonClient.catalogExtrasOf(manifestJson, "plain-series").isEmpty())
        assertTrue(StremioAddonClient.catalogExtrasOf(manifestJson, "missing").isEmpty())

        assertEquals(
            listOf("Action", "Sci-Fi & Beyond"),
            StremioAddonClient.genreOptionsOf(manifestJson, "top"),
        )
        assertTrue(StremioAddonClient.genreOptionsOf(manifestJson, "plain-series").isEmpty())
        assertTrue(StremioAddonClient.genreOptionsOf(manifestJson, "missing").isEmpty())
    }

    @Test
    fun `buildCatalogUrl without extras appends query suffix exactly once at the end`() {
        val withQuestionMark = StremioAddonClient.buildCatalogUrl(
            baseUrl = "https://addon.example.com/",
            querySuffix = "?token=K",
            catalogType = "movie",
            catalogId = "top",
        )
        assertEquals("https://addon.example.com/catalog/movie/top.json?token=K", withQuestionMark)
        assertEquals(1, withQuestionMark.count { it == '?' })
        assertTrue(withQuestionMark.endsWith(".json?token=K"))

        val withoutQuestionMark = StremioAddonClient.buildCatalogUrl(
            baseUrl = "https://addon.example.com",
            querySuffix = "token=K",
            catalogType = "movie",
            catalogId = "top",
        )
        assertEquals(withQuestionMark, withoutQuestionMark)

        val blankSuffix = StremioAddonClient.buildCatalogUrl(
            baseUrl = "https://addon.example.com/",
            querySuffix = "",
            catalogType = "movie",
            catalogId = "top",
        )
        assertEquals("https://addon.example.com/catalog/movie/top.json", blankSuffix)
        assertEquals(0, blankSuffix.count { it == '?' })
    }

    @Test
    fun `buildCatalogUrl encodes extra values and skips blank values`() {
        val url = StremioAddonClient.buildCatalogUrl(
            baseUrl = "https://addon.example.com",
            querySuffix = "?token=K",
            catalogType = "movie",
            catalogId = "top",
            extra = mapOf(
                "genre" to "Sci-Fi & Beyond",
                "search" to "star wars? a=b&c",
                "skip" to "20",
            ),
        )
        assertEquals(
            "https://addon.example.com/catalog/movie/top/" +
                "genre=Sci-Fi%20%26%20Beyond/" +
                "search=star%20wars%3F%20a%3Db%26c/" +
                "skip=20.json?token=K",
            url,
        )
        // Spaces, &, = and ? inside values are encoded; the only raw ? is the suffix.
        assertFalse(url.contains("Sci-Fi &"))
        assertFalse(url.contains("&c"))
        assertFalse(url.contains("a=b"))
        assertEquals(1, url.count { it == '?' })
        assertTrue(url.endsWith(".json?token=K"))

        val blankSkipped = StremioAddonClient.buildCatalogUrl(
            baseUrl = "https://addon.example.com/",
            querySuffix = "",
            catalogType = "movie",
            catalogId = "top",
            extra = mapOf(
                "genre" to "Action",
                "search" to "   ",
                "skip" to "null",
            ),
        )
        assertEquals(
            "https://addon.example.com/catalog/movie/top/genre=Action.json",
            blankSkipped,
        )
    }

    @Test
    fun `parseMetaLinks parses wrapped meta links and skips junk rows`() {
        val wrapped = JSONObject(
            """
            {"meta": {"id": "tt1", "type": "movie", "name": "Example", "links": [
              {"name": "Jane Actor", "type": "cast", "category": "Actor",
               "url": "https://example.com/cast/jane", "id": "jane"},
              {"name": "IMDb", "type": "imdb", "category": "External",
               "url": "https://www.imdb.com/title/tt1/", "id": "tt1"},
              {"name": "Trailer", "type": "yt", "category": "Trailer",
               "url": "https://www.youtube.com/watch?v=abc123", "id": "abc123"},
              {},
              "junk",
              {"name": "  ", "url": ""}
            ]}}
            """.trimIndent(),
        )

        val links = StremioAddonClient.parseMetaLinks(wrapped)
        assertEquals(3, links.size)

        assertEquals("Jane Actor", links[0].name)
        assertEquals("cast", links[0].type)
        assertEquals("Actor", links[0].category)
        assertEquals("https://example.com/cast/jane", links[0].url)
        assertEquals("jane", links[0].id)

        assertEquals("IMDb", links[1].name)
        assertEquals("imdb", links[1].type)
        assertEquals("tt1", links[1].id)

        assertEquals("Trailer", links[2].name)
        assertEquals("yt", links[2].type)
        assertEquals("abc123", links[2].id)

        // The meta object itself as root is accepted too; absent fields stay null.
        val direct = JSONObject("""{"links": [{"name": "IMDb", "id": "tt2"}]}""")
        val directLinks = StremioAddonClient.parseMetaLinks(direct)
        assertEquals(1, directLinks.size)
        assertEquals("IMDb", directLinks[0].name)
        assertEquals("tt2", directLinks[0].id)
        assertNull(directLinks[0].type)
        assertNull(directLinks[0].category)
        assertNull(directLinks[0].url)

        assertTrue(StremioAddonClient.parseMetaLinks(JSONObject("{}")).isEmpty())
        assertTrue(StremioAddonClient.parseMetaLinks(JSONObject("""{"meta": {}}""")).isEmpty())
    }

    @Test
    fun `parseConfigurable reads behaviorHints configurable`() {
        assertTrue(StremioAddonClient.parseConfigurable(manifestJson))
        assertTrue(
            StremioAddonClient.parseConfigurable(
                JSONObject("""{"behaviorHints": {"configurable": true}}"""),
            ),
        )
        assertFalse(
            StremioAddonClient.parseConfigurable(
                JSONObject("""{"behaviorHints": {"configurable": false}}"""),
            ),
        )
        assertFalse(StremioAddonClient.parseConfigurable(JSONObject("""{"id": "x"}""")))
        assertFalse(
            StremioAddonClient.parseConfigurable(JSONObject("""{"behaviorHints": {}}""")),
        )
    }

    @Test
    fun `configUrlFor appends configure after trimming trailing slashes`() {
        assertEquals(
            "https://addon.example.com/configure",
            StremioAddonClient.configUrlFor("https://addon.example.com/"),
        )
        assertEquals(
            "https://addon.example.com/configure",
            StremioAddonClient.configUrlFor("https://addon.example.com"),
        )
        assertEquals(
            "https://addon.example.com/configure",
            StremioAddonClient.configUrlFor("https://addon.example.com///"),
        )
    }
}
