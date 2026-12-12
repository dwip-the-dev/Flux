package com.dwip.flux

import com.dwip.flux.data.MediaItem
import com.dwip.flux.data.MediaKind
import com.dwip.flux.data.SourceId
import com.dwip.flux.data.StremioAddonClient
import com.dwip.flux.data.StremioAddonConfig
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Round-2 deep tolerance for addon install URLs, manifest/catalog parsing
 * and stream routing: variants real addons send (bare-string/single-object
 * resources, string extras, repeated manifest suffixes, uppercase schemes,
 * http URLs carrying tokens) must not silently disable the addon, break
 * endpoint URLs, or leak tokens over plaintext.
 */
class StremioManifestUrlToleranceTest {

    // ------------------------------------------------------------- URLs

    @Test
    fun `normalizeAddonUrl handles casing repeated suffixes fragments and blank queries`() {
        val upper = StremioAddonClient.normalizeAddonUrl("HTTPS://Example.COM/Manifest.JSON")
        assertEquals("https://Example.COM", upper?.baseUrl)
        assertEquals("https://Example.COM/manifest.json", upper?.fullManifestUrl)
        assertNull(upper?.querySuffix)

        val repeated = StremioAddonClient.normalizeAddonUrl("https://host.example/manifest.json/manifest.json?token=K")
        assertEquals("https://host.example", repeated?.baseUrl)
        assertEquals("?token=K", repeated?.querySuffix)
        assertEquals("https://host.example/manifest.json?token=K", repeated?.fullManifestUrl)

        val slashes = StremioAddonClient.normalizeAddonUrl("https://host.example/base///")
        assertEquals("https://host.example/base", slashes?.baseUrl)

        val fragment = StremioAddonClient.normalizeAddonUrl("https://host.example/base/manifest.json#frag?x=1")
        assertEquals("https://host.example/base", fragment?.baseUrl)
        assertNull(fragment?.querySuffix)

        val blankQuery = StremioAddonClient.normalizeAddonUrl("https://host.example/manifest.json?")
        assertNull(blankQuery?.querySuffix)
        assertEquals("https://host.example/manifest.json", blankQuery?.fullManifestUrl)

        val schemeRelative = StremioAddonClient.normalizeAddonUrl("//host.example/manifest.json")
        assertEquals("https://host.example", schemeRelative?.baseUrl)
    }

    @Test
    fun `normalizeAddonUrl rejects host-less and non-http inputs`() {
        assertNull(StremioAddonClient.normalizeAddonUrl("https:///manifest.json"))
        assertNull(StremioAddonClient.normalizeAddonUrl("https://"))
        assertNull(StremioAddonClient.normalizeAddonUrl("ftp://host.example/manifest.json"))
        assertNull(StremioAddonClient.normalizeAddonUrl(""))
        assertNull(StremioAddonClient.normalizeAddonUrl("   "))
    }

    @Test
    fun `normalizeAddonUrl upgrades public http but keeps loopback and LAN http`() {
        val pub = StremioAddonClient.normalizeAddonUrl("http://addon.example.com/manifest.json?token=K")
        assertEquals("https://addon.example.com", pub?.baseUrl)
        assertEquals("?token=K", pub?.querySuffix)
        assertEquals("https://addon.example.com/manifest.json?token=K", pub?.fullManifestUrl)

        assertEquals(
            "http://127.0.0.1:11470",
            StremioAddonClient.normalizeAddonUrl("http://127.0.0.1:11470/manifest.json")?.baseUrl,
        )
        assertEquals(
            "http://192.168.1.20:8080/base",
            StremioAddonClient.normalizeAddonUrl("http://192.168.1.20:8080/base/manifest.json")?.baseUrl,
        )
        assertEquals(
            "http://nas:8080",
            StremioAddonClient.normalizeAddonUrl("http://nas:8080/manifest.json")?.baseUrl,
        )
        assertEquals(
            "https://addon.example.com/manifest.json",
            StremioAddonClient.extractInstallUrlFromIntent(
                "flux://install?url=http%3A%2F%2Faddon.example.com%2Fmanifest.json",
            ),
        )
    }

    // --------------------------------------------------------- manifest

    @Test
    fun `parseStremioManifest handles bare string and single-object resources`() {
        val bare = StremioAddonClient.parseStremioManifest(
            JSONObject("""{"id":"a.bare","name":"Bare","types":"movie","resources":"stream"}"""),
            "https://bare.example",
        )
        assertTrue(bare.supportsStreams)
        assertEquals(listOf("movie"), bare.streamTypes)
        assertTrue(bare.streamIdPrefixes.isEmpty())

        val single = StremioAddonClient.parseStremioManifest(
            JSONObject(
                """{"id":"a.single","name":"Single",
                "resources":{"name":"stream","types":"series","idPrefixes":"tt"}}""",
            ),
            "https://single.example/",
        )
        assertTrue(single.supportsStreams)
        assertEquals(listOf("series"), single.streamTypes)
        assertEquals(listOf("tt"), single.streamIdPrefixes)
        assertEquals("https://single.example", single.baseUrl)
    }

    @Test
    fun `parseStremioManifest handles string extras required skip and duplicate catalogs`() {
        val addon = StremioAddonClient.parseStremioManifest(
            JSONObject(
                """{"id":"a.cats","name":"Cats","resources":["catalog"],
                "catalogs":[
                  {"type":"movie","id":" top ","name":null,"extra":[{"name":"skip","isRequired":"true"}]},
                  {"type":"movie","id":"top","name":"Duplicate Top"},
                  {"type":"series","id":"searchable","extra":["search"]},
                  {"type":"movie","id":"needs-genre","extra":[{"name":"genre","isRequired":true}]}
                ]}""",
            ),
            "https://cats.example",
        )
        // Required-skip catalog kept (paging is handled by fetchCatalog);
        // required-genre catalog without search still dropped; the
        // duplicate/casing variant collapses to one trimmed id.
        assertEquals(2, addon.catalogs.size)
        assertEquals("top", addon.catalogs[0].id)
        assertFalse(addon.catalogs[0].name == "null")
        assertTrue(addon.catalogs[0].name.contains("Cats"))
        assertEquals("searchable", addon.catalogs[1].id)
        assertTrue(addon.catalogs[1].supportsSearch)
    }

    @Test
    fun `parseCatalogInfos handles string extras and object option garbage`() {
        val infos = StremioAddonClient.parseCatalogInfos(
            JSONObject(
                """{"catalogs":[
                  {"type":"movie","id":"top","name":"NULL",
                   "extra":["search",{"name":"genre","options":["Action",{"x":1},28,null]}]},
                  {"type":"movie","id":"top","name":"Duplicate"}
                ]}""",
            ),
        )
        assertEquals(1, infos.size)
        assertNull(infos[0].name)
        assertEquals(listOf("search", "genre"), infos[0].extra.map { it.name })
        assertEquals(listOf("Action", "28"), infos[0].extra[1].options)
        assertTrue(StremioAddonClient.parseConfigurable(JSONObject("""{"behaviorHints":{"configurable":"true"}}""")))
    }

    @Test
    fun `parseMetaLinks drops object-typed fields`() {
        val links = StremioAddonClient.parseMetaLinks(
            JSONObject(
                """{"meta":{"links":[
                  {"name":{"x":1},"url":123},
                  {"name":"IMDb","id":999,"url":"https://imdb.example/tt1"}
                ]}}""",
            ),
        )
        assertEquals(1, links.size)
        assertEquals("IMDb", links[0].name)
        assertEquals("999", links[0].id)
    }

    // ----------------------------------------------------- stored addons

    @Test
    fun `addon config fromJson cleans stored base and tolerates string booleans`() {
        val cfg = StremioAddonConfig.fromJson(
            JSONObject(
                """{"id":"stored.addon","name":{"en":"Stored"},
                "baseUrl":"http://LOCALHOST:8080/manifest.json?token=abc",
                "description":["nope"],"logo":{"u":"https://img.example/x.png"},
                "enabled":"false","builtIn":1,"supportsStreams":"true","supportsMeta":0,
                "querySuffix":"null",
                "streamTypes":["movie",{"x":1},123,null,"series"],
                "streamIdPrefixes":"tt",
                "catalogs":[
                  {"type":"movie","id":"top","name":null,"supportsSearch":"true"},
                  {"type":"movie","id":"top","name":"Duplicate"}
                ]}""",
            ),
        )
        assertEquals("stored.addon", cfg?.id)
        assertEquals("stored.addon", cfg?.name)
        assertEquals("http://LOCALHOST:8080", cfg?.baseUrl)
        assertEquals("?token=abc", cfg?.querySuffix)
        assertEquals("", cfg?.description)
        assertNull(cfg?.logo)
        assertFalse(cfg?.enabled ?: true)
        assertTrue(cfg?.builtIn ?: false)
        assertTrue(cfg?.supportsStreams ?: false)
        assertFalse(cfg?.supportsMeta ?: true)
        assertEquals(listOf("movie", "123", "series"), cfg?.streamTypes)
        assertEquals(listOf("tt"), cfg?.streamIdPrefixes)
        assertEquals(1, cfg?.catalogs?.size)
        assertEquals("top", cfg?.catalogs?.firstOrNull()?.name)
        assertTrue(cfg?.catalogs?.firstOrNull()?.supportsSearch ?: false)
        assertEquals("http://LOCALHOST:8080/stream/tt.json?token=abc", cfg?.buildEndpointUrl("/stream/tt.json"))

        val deep = buildString {
            repeat(300) { append("{\"a\":") }
            append("1")
            repeat(300) { append("}") }
        }
        assertTrue(StremioAddonConfig.listFromJson(deep).isEmpty())
        assertEquals(
            1,
            StremioAddonConfig.listFromJson(
                """{"id":"one","name":"One","baseUrl":"https://one.example"}""",
            ).size,
        )
    }

    // ---------------------------------------------------------- catalogs

    private fun catalogAddon() = StremioAddonConfig(
        id = "test.addon", name = "Test", baseUrl = "https://addon.example.com", supportsMeta = true,
    )

    @Test
    fun `parseCatalogJson tolerates mixed types dedupes and validates imdb ids`() {
        val json = """{"metas":[
            {"id":"tt0111161","name":"Real","type":"movie","genres":[{"name":"Action"},"Drama",123],
             "certification":null,"ageRating":"PG-13","imdbRating":8.5,
             "trailers":[{},{"source":"yt123"}]},
            {"id":"tt0111161","name":"Duplicate","type":"movie"},
            {"name":{"x":1},"id":"tt2"},
            {"imdb_id":"tt0068646","name":"By Imdb Id","type":{"bad":1}},
            {"id":"custom:1","name":"Custom","imdb_id":"ttbogus","type":"movie"},
            {"id":"tt3","name":"Genre Fallback","genres":[],"genre":["Comedy"]}
        ]}"""
        val items = StremioAddonClient.parseCatalogJson(json, catalogAddon(), "movie")
        assertEquals(4, items.size)

        val real = items.first { it.id == "tt0111161" }
        assertEquals(listOf("Drama", "123"), real.genres)
        assertEquals("PG-13", real.certification)
        assertEquals("8.5", real.rating)
        assertEquals("yt123", real.trailerYtId)
        assertEquals("tt0111161", real.imdbId)

        val byImdb = items.first { it.id == "tt0068646" }
        assertEquals("movie", byImdb.rawType)

        val custom = items.first { it.id == "custom:1" }
        assertNull(custom.imdbId)
        assertNull(custom.poster)

        assertEquals(listOf("Comedy"), items.first { it.id == "tt3" }.genres)
    }

    @Test
    fun `parseCatalogJson caps huge pages`() {
        val huge = buildString {
            append("{\"metas\":[")
            repeat(1_500) { i ->
                if (i > 0) append(',')
                append("{\"id\":\"id").append(i).append("\",\"name\":\"Title ").append(i).append("\"}")
            }
            append("]}")
        }
        assertEquals(1_000, StremioAddonClient.parseCatalogJson(huge, catalogAddon(), "movie").size)
    }

    // ------------------------------------------------------- stream routing

    @Test
    fun `pickStreamTypeAndId normalizes tmdb ids and rejects junk candidates`() {
        val addon = StremioAddonConfig(
            id = "x", name = "X", baseUrl = "https://x.example",
            supportsStreams = true,
            streamTypes = listOf("MOVIE"),
            streamIdPrefixes = listOf("tmdb:"),
        )
        val item = MediaItem(
            id = "custom:1", title = "T", poster = null,
            source = SourceId.ADDON, kind = MediaKind.MOVIE,
        )
        assertEquals("movie" to "tmdb:27205", StremioAddonClient.pickStreamTypeAndId(addon, item, moviedbId = "tmdb:27205"))
        assertNull(StremioAddonClient.pickStreamTypeAndId(addon, item, moviedbId = "0"))
        assertEquals("movie" to "tmdb:27205", StremioAddonClient.pickStreamTypeAndId(addon, item, moviedbId = "27205", season = 0, episode = 3))

        val noPrefixes = addon.copy(streamTypes = listOf("movie"), streamIdPrefixes = emptyList())
        val bogusImdb = item.copy(imdbId = "ttbogus")
        assertEquals("movie" to "custom:1", StremioAddonClient.pickStreamTypeAndId(noPrefixes, bogusImdb))
    }
}
