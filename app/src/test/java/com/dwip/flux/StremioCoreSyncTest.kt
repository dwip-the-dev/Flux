package com.dwip.flux

import com.dwip.flux.data.CoreLibraryItem
import com.dwip.flux.data.HistoryEntry
import com.dwip.flux.data.MediaItem
import com.dwip.flux.data.MediaKind
import com.dwip.flux.data.SourceId
import com.dwip.flux.data.StremioAddonConfig
import com.dwip.flux.data.StremioCatalogRef
import com.dwip.flux.data.StremioCoreSync
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StremioCoreSyncTest {

    @Test
    fun `parseAuthResponse parses authKey user id and email`() {
        val session = StremioCoreSync.parseAuthResponse(
            """
            {
              "authKey": "key123abc",
              "user": {
                "id": "u42",
                "email": "user@example.com",
                "fbid": "fb-999"
              }
            }
            """.trimIndent(),
        )

        assertEquals("key123abc", session?.authKey)
        assertEquals("u42", session?.userId)
        assertEquals("user@example.com", session?.email)
    }

    @Test
    fun `parseAuthResponse returns null for missing blank or malformed authKey`() {
        assertNull(StremioCoreSync.parseAuthResponse("""{"user": {"id": "u1", "email": "a@b.c"}}"""))
        assertNull(StremioCoreSync.parseAuthResponse("""{"authKey": "   ", "user": {"id": "u1"}}"""))
        assertNull(StremioCoreSync.parseAuthResponse("""{"authKey": "", "user": {"id": "u1"}}"""))
        assertNull(StremioCoreSync.parseAuthResponse("""{"authKey": null, "user": {"id": "u1"}}"""))
        assertNull(StremioCoreSync.parseAuthResponse("not json"))
        assertNull(StremioCoreSync.parseAuthResponse(""))
        assertNull(StremioCoreSync.parseAuthResponse("{}"))
    }

    @Test
    fun `parseAuthResponse tolerates alternate user id fields and missing user fields`() {
        // user._id fallback, wrapped in a result object.
        val wrapped = StremioCoreSync.parseAuthResponse(
            """{"result": {"authKey": "k9", "user": {"_id": "u9"}}}""",
        )
        assertEquals("k9", wrapped?.authKey)
        assertEquals("u9", wrapped?.userId)
        assertNull(wrapped?.email)

        val noUser = StremioCoreSync.parseAuthResponse("""{"authKey": "k9"}""")
        assertEquals("k9", noUser?.authKey)
        assertNull(noUser?.userId)
        assertNull(noUser?.email)
    }

    @Test
    fun `loginPayload contains trimmed email and untrimmed password without auth header strings`() {
        val payload = StremioCoreSync.loginPayload("  user@example.com ", "  pass word  ")
        val body = JSONObject(payload)

        assertEquals("user@example.com", body.optString("email"))
        assertEquals("  pass word  ", body.optString("password"))
        assertFalse(payload.contains("Authorization"))
        assertFalse(payload.contains("Bearer"))
        assertFalse(payload.contains("authKey"))
    }

    @Test
    fun `registerPayload contains trimmed email and untrimmed password without auth header strings`() {
        val payload = StremioCoreSync.registerPayload("  new@example.com ", "  s3cret  ")
        val body = JSONObject(payload)

        assertEquals("new@example.com", body.optString("email"))
        assertEquals("  s3cret  ", body.optString("password"))
        assertFalse(payload.contains("Authorization"))
        assertFalse(payload.contains("Bearer"))
        assertFalse(payload.contains("authKey"))
    }

    @Test
    fun `parseAuthError surfaces server error messages`() {
        assertEquals(
            "Incorrect email or password",
            StremioCoreSync.parseAuthError("""{"error": {"message": "Incorrect email or password"}}"""),
        )
        assertEquals(
            "Login failed",
            StremioCoreSync.parseAuthError("""{"error": "Login failed"}"""),
        )
        assertEquals(
            "invalid_password",
            StremioCoreSync.parseAuthError("""{"error": {"code": "invalid_password"}}"""),
        )
        assertNull(StremioCoreSync.parseAuthError("""{"result": {"authKey": "k"}}"""))
        assertNull(StremioCoreSync.parseAuthError("not json"))
        assertNull(StremioCoreSync.parseAuthError(""))
    }

    @Test
    fun `base constants match the official api endpoint`() {
        assertEquals("https://api.strem.io/api", StremioCoreSync.API_BASE)
        assertEquals(StremioCoreSync.API_BASE, StremioCoreSync.AUTH_BASE)
        assertEquals(StremioCoreSync.API_BASE, StremioCoreSync.CORE_BASE)
        assertEquals("libraryItem", StremioCoreSync.LIBRARY_COLLECTION)
    }

    @Test
    fun `datastoreGetPayload merges authKey into body with collection and ids`() {
        val payload = StremioCoreSync.datastoreGetPayload(
            authKey = "key123abc",
            collection = "libraryItem",
            keys = listOf("tt0111161", "tt0068646"),
        )
        val body = JSONObject(payload)

        assertEquals("key123abc", body.optString("authKey"))
        assertEquals("libraryItem", body.optString("collection"))
        assertEquals(
            listOf("tt0111161", "tt0068646"),
            body.optJSONArray("ids")?.toStringList(),
        )
        assertFalse(body.has("params"))
        assertFalse(body.has("method"))
        assertFalse(body.has("keys"))
    }

    @Test
    fun `datastorePutPayload merges authKey into body and converts lastWatched ms to seconds`() {
        val payload = StremioCoreSync.datastorePutPayload(
            authKey = "key123abc",
            collection = "libraryItem",
            changes = listOf(
                CoreLibraryItem(
                    id = "tt0111161",
                    removed = false,
                    name = "The Shawshank Redemption",
                    lastWatchedMs = 1_700_000_000_123L,
                    progressMs = 3_600_000L,
                    durationMs = 8_520_000L,
                    videoId = "tt0111161",
                ),
            ),
        )
        val body = JSONObject(payload)

        assertEquals("key123abc", body.optString("authKey"))
        assertEquals("libraryItem", body.optString("collection"))
        assertFalse(body.has("params"))

        val changes = body.optJSONArray("changes")
        assertEquals(1, changes?.length())
        val change = changes?.optJSONObject(0)
        assertEquals("tt0111161", change?.optString("_id"))
        assertFalse(change?.optBoolean("removed") ?: true)
        val state = change?.optJSONObject("state")
        assertEquals(3_600_000L, state?.optLong("timeOffset"))
        assertEquals(8_520_000L, state?.optLong("duration"))
        // 1_700_000_000_123 ms -> 1_700_000_000 seconds (sub-second truncated).
        assertEquals(1_700_000_000L, state?.optLong("lastWatched"))
    }

    @Test
    fun `datastorePutPayload omits null state fields and omits state when all null`() {
        val payload = StremioCoreSync.datastorePutPayload(
            authKey = "key123abc",
            collection = "libraryItem",
            changes = listOf(
                CoreLibraryItem(
                    id = "tt0111161",
                    removed = false,
                    progressMs = 1_000L,
                    durationMs = null,
                    lastWatchedMs = null,
                ),
                CoreLibraryItem(
                    id = "tt0068646",
                    removed = true,
                    progressMs = null,
                    durationMs = null,
                    lastWatchedMs = null,
                ),
                CoreLibraryItem(id = "   ", removed = false, progressMs = 5L),
            ),
        )
        val changes = JSONObject(payload).optJSONArray("changes")

        // The blank-id item is skipped.
        assertEquals(2, changes?.length())

        val first = changes?.optJSONObject(0)
        assertEquals("tt0111161", first?.optString("_id"))
        val state = first?.optJSONObject("state")
        assertEquals(1_000L, state?.optLong("timeOffset"))
        assertFalse(state?.has("duration") ?: true)
        assertFalse(state?.has("lastWatched") ?: true)

        val removed = changes?.optJSONObject(1)
        assertEquals("tt0068646", removed?.optString("_id"))
        assertTrue(removed?.optBoolean("removed") ?: false)
        assertFalse(removed?.has("state") ?: true)
    }

    @Test
    fun `parseDatastoreItems parses watched and removed items from result array`() {
        val json = """
            {
              "id": 1,
              "result": [
                {
                  "_id": "tt0111161",
                  "name": "The Shawshank Redemption",
                  "type": "movie",
                  "poster": "https://example.com/posters/tt0111161.jpg",
                  "posterShape": "poster",
                  "year": 1994,
                  "imdbRating": "9.3",
                  "genres": ["Drama"],
                  "releaseInfo": "1994",
                  "removed": false,
                  "state": {
                    "lastWatched": 1700000000,
                    "timeWatched": 3600,
                    "timeOffset": 3600000,
                    "duration": 8520000,
                    "video_id": "tt0111161",
                    "overallTimeWatched": 3600,
                    "timesWatched": 2,
                    "watched": true
                  }
                },
                {
                  "_id": "tt0068646",
                  "name": "The Godfather",
                  "type": "movie",
                  "removed": true,
                  "state": {
                    "lastWatched": 1700000000000,
                    "timeOffset": 1000,
                    "duration": 10500000,
                    "video_id": "tt0068646"
                  }
                }
              ]
            }
        """.trimIndent()

        val items = StremioCoreSync.parseDatastoreItems(json)
        assertEquals(2, items.size)

        val watched = items[0]
        assertEquals("tt0111161", watched.id)
        assertFalse(watched.removed)
        assertEquals("The Shawshank Redemption", watched.name)
        assertEquals("movie", watched.type)
        assertEquals("https://example.com/posters/tt0111161.jpg", watched.poster)
        assertEquals("1994", watched.year)
        assertEquals(1_700_000_000_000L, watched.lastWatchedMs)
        assertEquals(3_600_000L, watched.progressMs)
        assertEquals(8_520_000L, watched.durationMs)
        assertEquals("tt0111161", watched.videoId)

        val removed = items[1]
        assertEquals("tt0068646", removed.id)
        assertTrue(removed.removed)
        assertEquals("The Godfather", removed.name)
        assertEquals("movie", removed.type)
        assertNull(removed.poster)
        assertNull(removed.year)
        assertEquals(1_700_000_000_000L, removed.lastWatchedMs)
        assertEquals(1_000L, removed.progressMs)
        assertEquals(10_500_000L, removed.durationMs)
        assertEquals("tt0068646", removed.videoId)
    }

    @Test
    fun `parseDatastoreItems converts lastWatched seconds and passes through millisecond values`() {
        val json = """
            {"result": [
              {"_id": "tt1", "removed": false, "state": {"lastWatched": 1700000000}},
              {"_id": "tt2", "removed": false, "state": {"lastWatched": 1700000000000}},
              {"_id": "tt3", "removed": false, "state": {"lastWatched": "1690000000"}}
            ]}
        """.trimIndent()

        val items = StremioCoreSync.parseDatastoreItems(json)
        assertEquals(3, items.size)
        // Seconds (< 100_000_000_000) are multiplied by 1000.
        assertEquals(1_700_000_000_000L, items[0].lastWatchedMs)
        // Already-milliseconds values are left unchanged.
        assertEquals(1_700_000_000_000L, items[1].lastWatchedMs)
        // Numeric strings are tolerated the same way.
        assertEquals(1_690_000_000_000L, items[2].lastWatchedMs)
    }

    @Test
    fun `parseDatastoreItems accepts top-level array and skips blank id and junk items`() {
        val json = """
            [
              {"_id": "tt1", "name": "One", "removed": false},
              {"_id": "   ", "name": "Blank Id", "removed": false},
              {"name": "No Id", "removed": false},
              "junk",
              {"id": "tt2", "name": "Two", "removed": "true", "year": "2001"}
            ]
        """.trimIndent()

        val items = StremioCoreSync.parseDatastoreItems(json)
        assertEquals(2, items.size)
        assertEquals("tt1", items[0].id)
        assertEquals("One", items[0].name)
        assertFalse(items[0].removed)
        assertNull(items[0].lastWatchedMs)
        assertNull(items[0].progressMs)
        assertNull(items[0].durationMs)
        assertNull(items[0].videoId)

        // Falls back to `id` when `_id` is absent; string booleans parse.
        assertEquals("tt2", items[1].id)
        assertTrue(items[1].removed)
        assertEquals("2001", items[1].year)
    }

    @Test
    fun `parseDatastorePutResult accepts success object and boolean true and rejects others`() {
        assertTrue(StremioCoreSync.parseDatastorePutResult("""{"result": {"success": true}}"""))
        assertTrue(StremioCoreSync.parseDatastorePutResult("""{"result": true}"""))
        assertTrue(StremioCoreSync.parseDatastorePutResult("""{"id": 3, "result": {"success": true}}"""))
        assertTrue(StremioCoreSync.parseDatastorePutResult("""{"result": ["tt0111161"]}"""))
        assertFalse(StremioCoreSync.parseDatastorePutResult("""{"error": {"message": "unauthorized"}}"""))

        assertFalse(StremioCoreSync.parseDatastorePutResult("""{"result": {"success": false}}"""))
        assertFalse(StremioCoreSync.parseDatastorePutResult("""{"result": false}"""))
        assertFalse(StremioCoreSync.parseDatastorePutResult("""{"result": {}}"""))
        assertFalse(StremioCoreSync.parseDatastorePutResult("""{}"""))
    }

    @Test
    fun `malformed inputs parse to empty false and null without throwing`() {
        assertTrue(StremioCoreSync.parseDatastoreItems("not json").isEmpty())
        assertTrue(StremioCoreSync.parseDatastoreItems("").isEmpty())
        assertTrue(StremioCoreSync.parseDatastoreItems("   ").isEmpty())
        assertTrue(StremioCoreSync.parseDatastoreItems("{}").isEmpty())
        assertTrue(StremioCoreSync.parseDatastoreItems("""{"result": {"success": true}}""").isEmpty())
        assertTrue(StremioCoreSync.parseDatastoreItems("""{"result": "nope"}""").isEmpty())
        assertTrue(StremioCoreSync.parseDatastoreItems("""{"result": []}""").isEmpty())

        assertFalse(StremioCoreSync.parseDatastorePutResult("not json"))
        assertFalse(StremioCoreSync.parseDatastorePutResult(""))
        assertFalse(StremioCoreSync.parseDatastorePutResult("""{"result": ["""))

        assertNull(StremioCoreSync.parseAuthResponse("not json"))
        assertNull(StremioCoreSync.parseAuthResponse("""[{"authKey": "k"}]"""))
    }

    @Test
    fun `parseStoredUserJson parses web-app stored user session`() {
        val session = StremioCoreSync.parseStoredUserJson(
            """{"authKey": "key123abc", "email": "user@example.com", "_id": "u42"}"""
        )
        assertEquals("key123abc", session?.authKey)
        assertEquals("u42", session?.userId)
        assertEquals("user@example.com", session?.email)

        val wrapped = StremioCoreSync.parseStoredUserJson(
            """{"user": {"authKey": "k9", "email": "wrap@example.com"}}"""
        )
        assertEquals("k9", wrapped?.authKey)
        assertEquals("wrap@example.com", wrapped?.email)

        assertNull(StremioCoreSync.parseStoredUserJson("""{"email": "no-auth@example.com"}"""))
        assertNull(StremioCoreSync.parseStoredUserJson(""))
        assertNull(StremioCoreSync.parseStoredUserJson(null))
        assertNull(StremioCoreSync.parseStoredUserJson("not json"))
    }

    @Test
    fun `parseStoredAuthKeyRaw strips quotes and rejects blanks`() {
        assertEquals("key123abc", StremioCoreSync.parseStoredAuthKeyRaw("\"key123abc\""))
        assertEquals("key123abc", StremioCoreSync.parseStoredAuthKeyRaw("  key123abc  "))
        assertNull(StremioCoreSync.parseStoredAuthKeyRaw("\"\""))
        assertNull(StremioCoreSync.parseStoredAuthKeyRaw("null"))
        assertNull(StremioCoreSync.parseStoredAuthKeyRaw(""))
        assertNull(StremioCoreSync.parseStoredAuthKeyRaw(null))
    }

    @Test
    fun `parseStoredAuthKeyRaw rejects JSON blobs partial quotes and whitespace`() {
        // Double-stringified values unwrap fully.
        assertEquals("key123abc", StremioCoreSync.parseStoredAuthKeyRaw("\"\"key123abc\"\""))
        // A whole stored JSON blob must never be mistaken for the raw key.
        assertNull(StremioCoreSync.parseStoredAuthKeyRaw("""{"authKey":"abc123","email":"a@b.c"}"""))
        assertNull(StremioCoreSync.parseStoredAuthKeyRaw("""{"theme":"dark"}"""))
        assertNull(StremioCoreSync.parseStoredAuthKeyRaw("[1,2,3]"))
        assertNull(StremioCoreSync.parseStoredAuthKeyRaw("\"key123abc"))
        assertNull(StremioCoreSync.parseStoredAuthKeyRaw("key 123 abc"))
    }

    @Test
    fun `parseStoredLocalStorageDump does not turn a non-session blob under an auth key into a key`() {
        val dump = JSONObject().put("auth", """{"theme":"dark"}""").toString()
        assertNull(StremioCoreSync.parseStoredLocalStorageDump(dump))
    }

    @Test
    fun `parseStoredUserJson accepts auth_key spelling`() {
        val session = StremioCoreSync.parseStoredUserJson(
            """{"auth_key": "k9snake", "email": "snake@example.com"}""",
        )
        assertEquals("k9snake", session?.authKey)
        assertEquals("snake@example.com", session?.email)
    }

    @Test
    fun `extractSessionFromStoredText finds authKey nested in a core profile blob`() {
        val session = StremioCoreSync.extractSessionFromStoredText(
            """{"profile":{"auth":{"user":{"_id":"u7","email":"core@example.com","authKey":"COREKEY1"}},"settings":{}}}"""
        )
        assertEquals("COREKEY1", session?.authKey)
        assertEquals("u7", session?.userId)
        assertEquals("core@example.com", session?.email)

        // Guest/anonymous profile: no authKey anywhere.
        assertNull(
            StremioCoreSync.extractSessionFromStoredText(
                """{"profile":{"auth":null,"settings":{"theme":"dark"}}}"""
            )
        )
        assertNull(StremioCoreSync.extractSessionFromStoredText(""))
        assertNull(StremioCoreSync.extractSessionFromStoredText(null))
        assertNull(StremioCoreSync.extractSessionFromStoredText("not json at all"))
    }

    @Test
    fun `parseStoredLocalStorageDump extracts session from a full storage dump`() {
        val dump = JSONObject()
            .put("settings", """{"theme":"dark"}""")
            .put(
                "ctx",
                """{"profile":{"auth":{"user":{"email":"dump@example.com","authKey":"DUMPKEY9"}}}}""",
            )
            .toString()
        val session = StremioCoreSync.parseStoredLocalStorageDump(dump)
        assertEquals("DUMPKEY9", session?.authKey)
        assertEquals("dump@example.com", session?.email)

        // Flat legacy layout inside the dump still works.
        val legacy = JSONObject()
            .put("user", """{"authKey":"LEGACY1","email":"leg@example.com"}""")
            .toString()
        assertEquals("LEGACY1", StremioCoreSync.parseStoredLocalStorageDump(legacy)?.authKey)

        // Raw authKey entry (JSON-stringified) under an auth-ish key.
        val raw = JSONObject().put("authKey", "\"RAWKEY42\"").toString()
        assertEquals("RAWKEY42", StremioCoreSync.parseStoredLocalStorageDump(raw)?.authKey)

        // Guest dump: nothing signed in.
        val guest = JSONObject()
            .put("ctx", """{"profile":{"auth":null}}""")
            .put("settings", """{"theme":"dark"}""")
            .toString()
        assertNull(StremioCoreSync.parseStoredLocalStorageDump(guest))
        assertNull(StremioCoreSync.parseStoredLocalStorageDump(""))
        assertNull(StremioCoreSync.parseStoredLocalStorageDump(null))
    }

    @Test
    fun `link code response parses code link and qrcode`() {
        val parsed = StremioCoreSync.parseLinkCodeResponse(
            """{"result":{"success":true,"code":"GMVB","link":"https://link.stremio.com/GMVB","qrcode":"https://link.stremio.com/qr?data=x"}}"""
        )
        assertEquals("GMVB", parsed?.code)
        assertEquals("https://link.stremio.com/GMVB", parsed?.link)
        assertTrue(parsed?.qrcode?.startsWith("https://link.stremio.com/qr") == true)
        assertNull(StremioCoreSync.parseLinkCodeResponse(""))
        assertNull(StremioCoreSync.parseLinkCodeResponse(null))
        assertNull(StremioCoreSync.parseLinkCodeResponse("""{"result":{"success":true}}"""))
        assertNull(StremioCoreSync.parseLinkCodeResponse("not json"))
    }

    @Test
    fun `link read response maps success pending and failures`() {
        val success = StremioCoreSync.parseLinkReadResponse(
            """{"result":{"authKey":"AUTHKEY123","success":true}}"""
        )
        assertTrue(success is StremioCoreSync.LinkReadResult.Success)
        assertEquals("AUTHKEY123", (success as StremioCoreSync.LinkReadResult.Success).authKey)

        // Live-verified pending shape before the user authorizes.
        val pending = StremioCoreSync.parseLinkReadResponse(
            """{"error":{"code":101,"message":"Invalid or expired token"}}"""
        )
        assertTrue(pending is StremioCoreSync.LinkReadResult.Pending)

        val failed = StremioCoreSync.parseLinkReadResponse(
            """{"error":{"code":400,"message":"bad code"}}"""
        )
        assertTrue(failed is StremioCoreSync.LinkReadResult.Failed)
        assertEquals("bad code", (failed as StremioCoreSync.LinkReadResult.Failed).message)

        // Blank/malformed bodies keep polling rather than failing the flow.
        assertTrue(StremioCoreSync.parseLinkReadResponse("") is StremioCoreSync.LinkReadResult.Pending)
        assertTrue(StremioCoreSync.parseLinkReadResponse(null) is StremioCoreSync.LinkReadResult.Pending)
        assertTrue(StremioCoreSync.parseLinkReadResponse("garbage") is StremioCoreSync.LinkReadResult.Pending)
    }

    @Test
    fun `link urls are well formed`() {
        assertEquals("https://link.stremio.com/api/v2/create?type=Create", StremioCoreSync.createLinkUrl())
        assertEquals(
            "https://link.stremio.com/api/v2/read?type=Read&code=GMVB",
            StremioCoreSync.readLinkUrl("GMVB"),
        )
    }

    @Test
    fun `profile auth key shape is extracted from stored user and dump`() {
        // Current stremio-web: localStorage "profile" = {"auth":{"key": "...", "user": {...}}}
        val profileJson = """{"auth":{"key":"PROFILEKEY123","user":{"_id":"u9","email":"p@example.com"}}}"""
        val fromUser = StremioCoreSync.parseStoredUserJson(profileJson)
        assertEquals("PROFILEKEY123", fromUser?.authKey)
        assertEquals("u9", fromUser?.userId)
        assertEquals("p@example.com", fromUser?.email)

        val fromExtract = StremioCoreSync.extractSessionFromStoredText(profileJson)
        assertEquals("PROFILEKEY123", fromExtract?.authKey)
        assertEquals("p@example.com", fromExtract?.email)

        val dump = JSONObject()
            .put("settings", """{"theme":"dark"}""")
            .put("profile", profileJson)
            .toString()
        val fromDump = StremioCoreSync.parseStoredLocalStorageDump(dump)
        assertEquals("PROFILEKEY123", fromDump?.authKey)
        assertEquals("p@example.com", fromDump?.email)

        // Guest profile: auth key absent -> no session.
        assertNull(
            StremioCoreSync.extractSessionFromStoredText(
                """{"auth":{"user":{"_id":"guest","email":""}} }"""
            )
        )
    }

    @Test
    fun `parseAddonCollection maps account addons to configs`() {
        val json = """{"result":{"addons":[
            {"transportUrl":"https://v3-cinemeta.strem.io/manifest.json","transportName":"Cinemeta",
             "manifest":{"id":"com.linvo.cinemeta","name":"Cinemeta","description":"Catalogs",
               "resources":[{"name":"meta","types":["movie","series"],"idPrefixes":["tt"]},
                            {"name":"stream","types":["movie","series"],"idPrefixes":["tt"]}],
               "catalogs":[{"type":"movie","id":"top","name":"Top Movies","extra":[{"name":"search"}]}]}},
            {"transportUrl":"https://opensubtitles.strem.io/stremio/v1","transportName":"OpenSubtitles",
             "manifest":{"id":"org.stremio.opensubtitles","name":"OpenSubtitles","resources":["subtitles"]}},
            {"transportUrl":"","manifest":{"id":"broken"}},
            42
        ],"lastModified":"2026-12-10T18:38:14.697Z"}}"""
        val addons = StremioCoreSync.parseAddonCollection(json)
        assertEquals(2, addons.size)

        val cinemeta = addons[0]
        assertEquals("com.linvo.cinemeta", cinemeta.id)
        assertEquals("Cinemeta", cinemeta.name)
        assertEquals("https://v3-cinemeta.strem.io", cinemeta.baseUrl)
        assertTrue(cinemeta.supportsMeta)
        assertTrue(cinemeta.supportsStreams)
        assertEquals(listOf("movie", "series"), cinemeta.streamTypes)
        assertEquals(listOf("tt"), cinemeta.streamIdPrefixes)
        assertEquals(1, cinemeta.catalogs.size)
        assertEquals("top", cinemeta.catalogs[0].id)
        assertTrue(cinemeta.catalogs[0].supportsSearch)

        val subs = addons[1]
        assertEquals("org.stremio.opensubtitles", subs.id)
        assertEquals("https://opensubtitles.strem.io/stremio/v1", subs.baseUrl)
        assertTrue(subs.supportsSubtitles)
        assertFalse(subs.supportsStreams)

        assertTrue(StremioCoreSync.parseAddonCollection("").isEmpty())
        assertTrue(StremioCoreSync.parseAddonCollection("not json").isEmpty())
        assertTrue(StremioCoreSync.parseAddonCollection("""{"result":{}}""").isEmpty())
    }

    @Test
    fun `link read response accepts string error codes`() {
        // Android optInt does not coerce numeric strings: "101" pending must
        // stay Pending instead of falling through to Failed.
        assertTrue(
            StremioCoreSync.parseLinkReadResponse("""{"error":{"code":"101","message":"Invalid or expired token"}}""")
                is StremioCoreSync.LinkReadResult.Pending,
        )
        val failed = StremioCoreSync.parseLinkReadResponse("""{"error":{"code":"400","message":"bad code"}}""")
        assertTrue(failed is StremioCoreSync.LinkReadResult.Failed)
        assertEquals("bad code", (failed as StremioCoreSync.LinkReadResult.Failed).message)
    }

    @Test
    fun `session extraction survives deeply nested blobs without throwing`() {
        // 2,000-deep nesting: the JSON parser and/or the bounded search must
        // terminate (StackOverflowError must never escape as an Error).
        val deepNoAuth = buildString {
            repeat(2_000) { append("{\"a\":") }
            append("1")
            repeat(2_000) { append("}") }
        }
        assertNull(StremioCoreSync.extractSessionFromStoredText(deepNoAuth))

        // With an authKey at the bottom the depth-bounded walk may miss it,
        // but the raw-text regex fallback must still surface it.
        val deepWithAuth = buildString {
            repeat(2_000) { append("{\"a\":") }
            append("{\"authKey\":\"DEEPKEY1\"}")
            repeat(2_000) { append("}") }
        }
        assertEquals("DEEPKEY1", StremioCoreSync.extractSessionFromStoredText(deepWithAuth)?.authKey)
    }

    @Test
    fun `session extraction rejects oversized stored text`() {
        val oversized = " ".repeat(StremioCoreSync.MAX_STORED_TEXT_CHARS) + """{"authKey":"TOOLATE1"}"""
        assertNull(StremioCoreSync.extractSessionFromStoredText(oversized))
        assertNull(StremioCoreSync.parseStoredLocalStorageDump(oversized))
        // Shallow, small blobs are unaffected.
        assertEquals(
            "SMALLKEY1",
            StremioCoreSync.extractSessionFromStoredText("""{"authKey":"SMALLKEY1"}""")?.authKey,
        )
    }

    // ------------------------------------------------------------------
    // Round 2 (deep): epoch edges, datastore round-trips, collection merge
    // ------------------------------------------------------------------

    @Test
    fun `parseDatastoreItems maps zero negative and saturated epochs to null`() {
        val json = """
            {"result":[
              {"_id":"tt0","state":{"lastWatched":0,"timeOffset":100,"duration":200}},
              {"_id":"ttneg","state":{"lastWatched":-1700000000,"timeOffset":-500,"duration":-1}},
              {"_id":"tthuge","state":{"lastWatched":"99999999999999999999","timeOffset":"NaN","duration":"Infinity"}},
              {"_id":"ttok","state":{"lastWatched":1700000000,"timeOffset":"3600000","duration":8520000.9}},
              {"_id":"ttfallback","state":{"lastWatched":"abc","timeOffset":"abc"},"timeOffset":42000,"duration":1000}
            ]}
        """.trimIndent()
        val items = StremioCoreSync.parseDatastoreItems(json).associateBy { it.id }
        assertEquals(5, items.size)

        // Epoch 0 / negative are "never watched", not timestamps.
        assertNull(items.getValue("tt0").lastWatchedMs)
        assertEquals(100L, items.getValue("tt0").progressMs)
        assertNull(items.getValue("ttneg").lastWatchedMs)
        // Negative progress/duration are junk, not resume positions.
        assertNull(items.getValue("ttneg").progressMs)
        assertNull(items.getValue("ttneg").durationMs)
        // Saturated junk strings must not become Long.MAX timestamps that
        // would round-trip back to the server.
        assertNull(items.getValue("tthuge").lastWatchedMs)
        assertNull(items.getValue("tthuge").progressMs)
        assertNull(items.getValue("tthuge").durationMs)

        val ok = items.getValue("ttok")
        assertEquals(1_700_000_000_000L, ok.lastWatchedMs)
        assertEquals(3_600_000L, ok.progressMs)
        assertEquals(8_520_000L, ok.durationMs)

        // Junk nested values fall back to valid top-level fields.
        val fb = items.getValue("ttfallback")
        assertNull(fb.lastWatchedMs)
        assertEquals(42_000L, fb.progressMs)
        assertEquals(1_000L, fb.durationMs)
    }

    @Test
    fun `datastorePutPayload drops implausible magnitudes and dedupes ids`() {
        val payload = StremioCoreSync.datastorePutPayload(
            authKey = "k",
            collection = "libraryItem",
            changes = listOf(
                CoreLibraryItem(
                    id = "tt1", removed = false,
                    progressMs = Long.MAX_VALUE, durationMs = -1L, lastWatchedMs = Long.MAX_VALUE,
                ),
                CoreLibraryItem(id = "tt2", removed = false, progressMs = 1_000L),
                CoreLibraryItem(id = " tt2 ", removed = true, progressMs = 2_000L, lastWatchedMs = 1_700_000_000_123L),
            ),
        )
        val changes = JSONObject(payload).optJSONArray("changes")
        assertEquals(2, changes?.length())

        val first = changes?.optJSONObject(0)
        assertEquals("tt1", first?.optString("_id"))
        assertFalse(first?.has("state") ?: true)

        val second = changes?.optJSONObject(1)
        assertEquals("tt2", second?.optString("_id"))
        assertTrue(second?.optBoolean("removed") ?: false)
        val state = second?.optJSONObject("state")
        assertEquals(2_000L, state?.optLong("timeOffset"))
        assertEquals(1_700_000_000L, state?.optLong("lastWatched"))
    }

    @Test
    fun `datastoreGetPayload trims and dedupes ids`() {
        val body = JSONObject(
            StremioCoreSync.datastoreGetPayload(
                authKey = "k",
                collection = "libraryItem",
                keys = listOf(" tt1 ", "tt1", "", "tt2", "tt2"),
            ),
        )
        assertEquals(listOf("tt1", "tt2"), body.optJSONArray("ids")?.toStringList())
    }

    @Test
    fun `parseDatastoreItems dedupes by id keeping last and caps huge arrays`() {
        val dup = """
            {"result":[
              {"_id":"tt1","removed":false,"state":{"timeOffset":100}},
              {"_id":"tt1","removed":true,"state":{"timeOffset":200}}
            ]}
        """.trimIndent()
        val items = StremioCoreSync.parseDatastoreItems(dup)
        assertEquals(1, items.size)
        assertTrue(items[0].removed)
        assertEquals(200L, items[0].progressMs)

        val huge = buildString {
            append("{\"result\":[")
            repeat(10_500) { i ->
                if (i > 0) append(',')
                append("{\"_id\":\"tt").append(i).append("\"}")
            }
            append("]}")
        }
        assertEquals(StremioCoreSync.MAX_LIBRARY_ITEMS, StremioCoreSync.parseDatastoreItems(huge).size)
    }

    @Test
    fun `parseAddonCollection normalizes transport urls and dedupes variants`() {
        val json = """{"result":{"addons":[
            {"transportUrl":"HTTPS://Example.COM/Manifest.JSON?token=SECRET","manifest":{"id":"a.one","name":"One","resources":["stream"]}},
            {"transportUrl":"https://example.com/","manifest":{"id":"a.one","name":"One Dup","resources":["stream"]}},
            {"transportUrl":"https://other.example/manifest.json/","manifest":{"id":"b.two","name":"Two","resources":"stream","types":"movie","idPrefixes":"tt"}},
            {"transportUrl":"https:///manifest.json","manifest":{"id":"broken","name":"Broken"}}
        ]}}"""
        val addons = StremioCoreSync.parseAddonCollection(json)
        assertEquals(2, addons.size)

        val one = addons.first { it.id == "a.one" }
        assertEquals("https://Example.COM", one.baseUrl)
        assertEquals("?token=SECRET", one.querySuffix)
        assertEquals("https://Example.COM/stream/movie/tt1.json?token=SECRET", one.buildEndpointUrl("/stream/movie/tt1.json"))

        val two = addons.first { it.id == "b.two" }
        assertEquals("https://other.example", two.baseUrl)
        assertTrue(two.supportsStreams)
        assertEquals(listOf("movie"), two.streamTypes)
        assertEquals(listOf("tt"), two.streamIdPrefixes)
    }

    @Test
    fun `parseAddonCollection unions multiple stream resources and single-string forms`() {
        val json = """{"result":{"addons":[
            {"transportUrl":"https://multi.example/manifest.json",
             "manifest":{"id":"multi","name":"Multi",
               "resources":[
                 {"name":"stream","types":["movie"],"idPrefixes":["tt"]},
                 {"name":" Stream ","types":"series","idPrefixes":"kitsu"},
                 {"name":"META"}
               ],
               "catalogs":[{"type":"movie","id":"top","extra":{"name":"search"}}]}},
            {"transportUrl":"https://single.example/manifest.json",
             "manifest":{"id":"single","name":"Single",
               "resources":{"name":"stream","types":["anime"]},
               "catalogs":[{"type":"movie","id":"c1","extra":"search"}]}}
        ]}}"""
        val addons = StremioCoreSync.parseAddonCollection(json)
        assertEquals(2, addons.size)

        val multi = addons.first { it.id == "multi" }
        assertTrue(multi.supportsStreams)
        assertTrue(multi.supportsMeta)
        assertEquals(listOf("movie", "series"), multi.streamTypes)
        assertEquals(listOf("tt", "kitsu"), multi.streamIdPrefixes)
        assertTrue(multi.catalogs[0].supportsSearch)

        val single = addons.first { it.id == "single" }
        assertTrue(single.supportsStreams)
        assertEquals(listOf("anime"), single.streamTypes)
        assertTrue(single.catalogs[0].supportsSearch)
    }

    @Test
    fun `datastore and collection parsers survive deeply nested payloads`() {
        val deep = buildString {
            append("{\"result\":")
            repeat(500) { append("{\"a\":") }
            append("1")
            repeat(500) { append("}") }
            append("}")
        }
        assertTrue(StremioCoreSync.parseAddonCollection(deep).isEmpty())
        assertTrue(StremioCoreSync.parseDatastoreItems(deep).isEmpty())
        assertFalse(StremioCoreSync.parseDatastorePutResult(deep))
        assertNull(StremioCoreSync.parseAuthResponse(deep))
        assertTrue(StremioCoreSync.parseLinkReadResponse(deep) is StremioCoreSync.LinkReadResult.Pending)
    }

    @Test
    fun `datastoreMetaPayload and parseDatastoreMetaIds roundtrip pairs and objects`() {
        val req = JSONObject(StremioCoreSync.datastoreMetaPayload("key1", "libraryItem"))
        assertEquals("key1", req.optString("authKey"))
        assertEquals("libraryItem", req.optString("collection"))

        val ids = StremioCoreSync.parseDatastoreMetaIds(
            """{"result":[["tt0111161",1700000000],["tt0068646",1700000100],"tt0111161"]}""",
        )
        assertEquals(listOf("tt0111161", "tt0068646"), ids)
    }

    @Test
    fun `mergeAddonCollectionForPush preserves remote addons and appends new local ones`() {
        val rawRemote = """
            {
              "result": {
                "addons": [
                  {"transportUrl":"https://v3-cinemeta.strem.io/manifest.json","transportName":"Cinemeta","manifest":{"id":"com.linvo.cinemeta","name":"Cinemeta"}}
                ]
              }
            }
        """.trimIndent()
        val local = listOf(
            StremioAddonConfig(
                id = "com.linvo.cinemeta",
                name = "Cinemeta",
                baseUrl = "https://v3-cinemeta.strem.io",
                enabled = true,
                builtIn = true,
            ),
            StremioAddonConfig(
                id = "org.torrentio",
                name = "Torrentio",
                baseUrl = "https://torrentio.strem.fun",
                enabled = true,
                builtIn = false,
                supportsStreams = true,
                streamTypes = listOf("movie", "series"),
                catalogs = listOf(StremioCatalogRef(type = "movie", id = "top", name = "Top", supportsSearch = true)),
            ),
            StremioAddonConfig(
                id = "org.disabled",
                name = "Disabled",
                baseUrl = "https://disabled.example.com",
                enabled = false,
                builtIn = false,
            ),
        )
        val (arr, pushedCount) = StremioCoreSync.mergeAddonCollectionForPush(rawRemote, local)
        assertEquals(1, pushedCount)
        assertEquals(2, arr.length())
        assertEquals("https://torrentio.strem.fun/manifest.json", arr.getJSONObject(1).optString("transportUrl"))
        assertEquals("Torrentio", arr.getJSONObject(1).getJSONObject("manifest").optString("name"))
    }

    @Test
    fun `planTwoWayLibrarySync pulls remote additions and pushes new local items`() {
        val localMovie = MediaItem(
            id = "tt1000001",
            imdbId = "tt1000001",
            title = "Local Only Movie",
            poster = null,
            kind = MediaKind.MOVIE,
            source = SourceId.ADDON,
        )
        val localShow = MediaItem(
            id = "tt2000002",
            imdbId = "tt2000002",
            title = "Shared Show",
            poster = null,
            kind = MediaKind.SERIES,
            source = SourceId.ADDON,
        )
        val plan = StremioCoreSync.planTwoWayLibrarySync(
            localWatchlist = listOf(localMovie, localShow),
            localHistory = listOf(
                HistoryEntry(
                    item = localShow,
                    positionMs = 120_000L,
                    durationMs = 2_400_000L,
                    updatedAt = 1_700_000_000_000L,
                    episodeLabel = "S1 E1",
                    season = 1,
                    episode = 1,
                ),
            ),
            localWatchedIds = setOf("tt1000001"),
            localWatchedEpisodes = emptyMap(),
            remoteItems = listOf(
                CoreLibraryItem(
                    id = "tt3000003",
                    removed = false,
                    name = "Remote Only Series",
                    type = "series",
                    year = "2024",
                    lastWatchedMs = 1_700_001_000_000L,
                    progressMs = 600_000L,
                    durationMs = 2_400_000L,
                    videoId = "tt3000003:2:3",
                ),
                CoreLibraryItem(
                    id = "tt2000002",
                    removed = false,
                    name = "Shared Show",
                    type = "series",
                    lastWatchedMs = 1_700_002_000_000L,
                    progressMs = 2_300_000L,
                    durationMs = 2_400_000L,
                    videoId = "tt2000002:1:2",
                ),
            ),
        )
        assertTrue(plan.mergedWatchlist.any { it.id == "tt3000003" })
        assertTrue(plan.mergedWatchedEpisodes["tt2000002"]?.contains("S01E02") == true)
        assertTrue(plan.mergedHistory.any { it.item.id == "tt3000003" && it.season == 2 && it.episode == 3 })
        assertTrue(plan.toPush.any { it.id == "tt1000001" })
        assertTrue(plan.pulledCount >= 3)
    }

    private fun JSONArray.toStringList(): List<String> =
        (0 until length()).map { optString(it) }
}
