package com.dwip.flux

import com.dwip.flux.data.TorrServeHealth
import com.dwip.flux.data.TorrServeProfile
import com.dwip.flux.data.TorrServeProfiles
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TorrServeProfilesTest {

    private fun profile(name: String, url: String) = TorrServeProfile(name = name, baseUrl = url)

    // ------------------------------------------------------------------ normalize

    @Test
    fun `normalize trims whitespace and strips trailing slashes`() {
        assertEquals(
            "http://127.0.0.1:8090",
            TorrServeProfiles.normalizeBaseUrl("  http://127.0.0.1:8090/  "),
        )
        assertEquals(
            "http://127.0.0.1:8090",
            TorrServeProfiles.normalizeBaseUrl("http://127.0.0.1:8090///"),
        )
        assertEquals(
            "https://example.com/path",
            TorrServeProfiles.normalizeBaseUrl("https://example.com/path///"),
        )
        assertEquals(
            "http://192.168.1.10:8090",
            TorrServeProfiles.normalizeBaseUrl("http://192.168.1.10:8090"),
        )
    }

    @Test
    fun `normalize lowercases scheme but preserves host as-is`() {
        // Documented behavior: scheme is lowercased, host casing is untouched.
        assertEquals(
            "http://Example.COM",
            TorrServeProfiles.normalizeBaseUrl("HTTP://Example.COM/"),
        )
        assertEquals(
            "https://Example.COM:8443",
            TorrServeProfiles.normalizeBaseUrl("HtTpS://Example.COM:8443/"),
        )
    }

    @Test
    fun `normalize rejects blank missing-scheme and host-less inputs`() {
        assertNull(TorrServeProfiles.normalizeBaseUrl(null))
        assertNull(TorrServeProfiles.normalizeBaseUrl(""))
        assertNull(TorrServeProfiles.normalizeBaseUrl("   "))
        // Missing / wrong scheme.
        assertNull(TorrServeProfiles.normalizeBaseUrl("127.0.0.1:8090"))
        assertNull(TorrServeProfiles.normalizeBaseUrl("//127.0.0.1:8090"))
        assertNull(TorrServeProfiles.normalizeBaseUrl("ftp://example.com"))
        assertNull(TorrServeProfiles.normalizeBaseUrl("http:example.com"))
        // Scheme but no host.
        assertNull(TorrServeProfiles.normalizeBaseUrl("http://"))
        assertNull(TorrServeProfiles.normalizeBaseUrl("https://"))
        assertNull(TorrServeProfiles.normalizeBaseUrl("http:///"))
        assertNull(TorrServeProfiles.normalizeBaseUrl("http://:8090"))
        assertNull(TorrServeProfiles.normalizeBaseUrl("http:// /"))
    }

    // ------------------------------------------------------------------ validity

    @Test
    fun `isValid requires non-blank name and normalizable url`() {
        assertTrue(TorrServeProfiles.isValid(profile("Home", "http://127.0.0.1:8090")))
        // A not-yet-normalized (trailing slash) url is still valid.
        assertTrue(TorrServeProfiles.isValid(profile("Home", "http://127.0.0.1:8090/")))
        assertTrue(TorrServeProfiles.isValid(profile("Remote", "https://ts.example.com")))

        assertFalse(TorrServeProfiles.isValid(profile("", "http://127.0.0.1:8090")))
        assertFalse(TorrServeProfiles.isValid(profile("   ", "http://127.0.0.1:8090")))

        assertFalse(TorrServeProfiles.isValid(profile("Home", "")))
        assertFalse(TorrServeProfiles.isValid(profile("Home", "127.0.0.1:8090")))
        assertFalse(TorrServeProfiles.isValid(profile("Home", "http://")))

        assertFalse(TorrServeProfiles.isValid(profile("", "")))
    }

    @Test
    fun `validate mirrors isValid`() {
        val valid = profile("Home", "http://127.0.0.1:8090/")
        val blankName = profile(" ", "http://127.0.0.1:8090")
        val badUrl = profile("Home", "nope")
        assertEquals(TorrServeProfiles.isValid(valid), TorrServeProfiles.validate(valid))
        assertEquals(TorrServeProfiles.isValid(blankName), TorrServeProfiles.validate(blankName))
        assertEquals(TorrServeProfiles.isValid(badUrl), TorrServeProfiles.validate(badUrl))
        assertTrue(TorrServeProfiles.validate(valid))
        assertFalse(TorrServeProfiles.validate(blankName))
        assertFalse(TorrServeProfiles.validate(badUrl))
    }

    @Test
    fun `create stores normalized url and rejects invalid input`() {
        assertEquals(
            profile("Home", "http://127.0.0.1:8090"),
            TorrServeProfiles.create("Home", " HTTP://127.0.0.1:8090/// "),
        )
        assertNull(TorrServeProfiles.create("", "http://127.0.0.1:8090"))
        assertNull(TorrServeProfiles.create("Home", "127.0.0.1:8090"))
        assertNull(TorrServeProfiles.create("Home", null))
    }

    // ------------------------------------------------------------------ probe urls

    @Test
    fun `probe and settings urls append path without doubling slashes`() {
        assertEquals("/torrents", TorrServeProfiles.TORRENTS_PATH)
        assertEquals("/settings", TorrServeProfiles.SETTINGS_PATH)

        assertEquals(
            "http://127.0.0.1:8090/torrents",
            TorrServeProfiles.addProbeUrl("http://127.0.0.1:8090"),
        )
        assertEquals(
            "http://127.0.0.1:8090/torrents",
            TorrServeProfiles.addProbeUrl("http://127.0.0.1:8090///"),
        )
        assertEquals(
            "http://Example.COM/torrents",
            TorrServeProfiles.addProbeUrl("HTTP://Example.COM/"),
        )

        assertEquals(
            "http://127.0.0.1:8090/settings",
            TorrServeProfiles.settingsUrl("http://127.0.0.1:8090"),
        )
        assertEquals(
            "http://127.0.0.1:8090/settings",
            TorrServeProfiles.settingsUrl("http://127.0.0.1:8090///"),
        )
        assertEquals(
            "https://ts.example.com/settings",
            TorrServeProfiles.settingsUrl("https://ts.example.com/"),
        )
    }

    // ------------------------------------------------------------------ health

    @Test
    fun `classifyHealth maps 2xx to UP and 4xx-5xx to HTTP_ERROR`() {
        assertEquals(TorrServeHealth.UP, TorrServeProfiles.classifyHealth(200, null))
        assertEquals(TorrServeHealth.UP, TorrServeProfiles.classifyHealth(204, null))
        assertEquals(TorrServeHealth.UP, TorrServeProfiles.classifyHealth(299, null))
        // A present code wins over any exception message.
        assertEquals(TorrServeHealth.UP, TorrServeProfiles.classifyHealth(200, "boom"))

        assertEquals(TorrServeHealth.HTTP_ERROR, TorrServeProfiles.classifyHealth(400, null))
        assertEquals(TorrServeHealth.HTTP_ERROR, TorrServeProfiles.classifyHealth(404, null))
        assertEquals(TorrServeHealth.HTTP_ERROR, TorrServeProfiles.classifyHealth(499, null))
        assertEquals(TorrServeHealth.HTTP_ERROR, TorrServeProfiles.classifyHealth(500, null))
        assertEquals(TorrServeHealth.HTTP_ERROR, TorrServeProfiles.classifyHealth(503, "down"))
    }

    @Test
    fun `classifyHealth maps null code by exception message and odd codes to UNKNOWN`() {
        assertEquals(TorrServeHealth.DOWN, TorrServeProfiles.classifyHealth(null, "connect failed"))
        assertEquals(TorrServeHealth.DOWN, TorrServeProfiles.classifyHealth(null, "  timeout  "))
        assertEquals(TorrServeHealth.UNKNOWN, TorrServeProfiles.classifyHealth(null, null))
        assertEquals(TorrServeHealth.UNKNOWN, TorrServeProfiles.classifyHealth(null, ""))
        assertEquals(TorrServeHealth.UNKNOWN, TorrServeProfiles.classifyHealth(null, "   "))

        // Documented: 1xx/3xx/other codes are outside the UP/HTTP_ERROR ranges.
        assertEquals(TorrServeHealth.UNKNOWN, TorrServeProfiles.classifyHealth(100, null))
        assertEquals(TorrServeHealth.UNKNOWN, TorrServeProfiles.classifyHealth(301, null))
        assertEquals(TorrServeHealth.UNKNOWN, TorrServeProfiles.classifyHealth(0, null))
    }

    @Test
    fun `parseSettingsResponse accepts only JSON objects`() {
        assertTrue(TorrServeProfiles.parseSettingsResponse("""{"port":8090}"""))
        assertTrue(TorrServeProfiles.parseSettingsResponse("{}"))
        assertTrue(TorrServeProfiles.parseSettingsResponse("""  {"a":1,"b":[1,2]}  """))

        assertFalse(TorrServeProfiles.parseSettingsResponse("[]"))
        assertFalse(TorrServeProfiles.parseSettingsResponse("""[{"a":1}]"""))
        assertFalse(TorrServeProfiles.parseSettingsResponse("42"))
        assertFalse(TorrServeProfiles.parseSettingsResponse("not json"))
        assertFalse(TorrServeProfiles.parseSettingsResponse("{bad"))
        assertFalse(TorrServeProfiles.parseSettingsResponse(""))
        assertFalse(TorrServeProfiles.parseSettingsResponse("   "))
        assertFalse(TorrServeProfiles.parseSettingsResponse(null))
    }

    // ------------------------------------------------------------------ fastest

    @Test
    fun `pickFastest chooses minimum latency ignoring null and negative`() {
        val home = profile("Home", "http://127.0.0.1:8090")
        val lan = profile("LAN", "http://192.168.1.10:8090")
        val remote = profile("Remote", "https://ts.example.com")

        assertEquals(
            lan,
            TorrServeProfiles.pickFastest(listOf(home to 120L, lan to 8L, remote to 240L)),
        )
        // Nulls are ignored, not treated as fastest.
        assertEquals(
            remote,
            TorrServeProfiles.pickFastest(listOf(home to null, lan to null, remote to 45L)),
        )
        // Negative latency is unusable even though it is numerically smallest.
        assertEquals(
            home,
            TorrServeProfiles.pickFastest(listOf(lan to -5L, home to 10L)),
        )
        // Zero is a valid, unbeatable latency.
        assertEquals(
            lan,
            TorrServeProfiles.pickFastest(listOf(home to 1L, lan to 0L)),
        )
    }

    @Test
    fun `pickFastest keeps first on tie and returns null when nothing measured`() {
        val first = profile("First", "http://127.0.0.1:8090")
        val second = profile("Second", "http://192.168.1.10:8090")

        assertEquals(
            first,
            TorrServeProfiles.pickFastest(listOf(first to 10L, second to 10L)),
        )
        assertNull(TorrServeProfiles.pickFastest(listOf(first to null, second to null)))
        assertNull(TorrServeProfiles.pickFastest(listOf(first to -1L)))
        assertNull(TorrServeProfiles.pickFastest(emptyList()))
    }

    // ------------------------------------------------------------------ dedupe

    @Test
    fun `dedupe normalizes drops invalid and keeps first occurrence`() {
        val result = TorrServeProfiles.dedupe(
            listOf(
                profile("Home", "http://127.0.0.1:8090/"),
                // Same normalized URL (scheme case folds, slash stripped): first name wins.
                profile("Home again", "HTTP://127.0.0.1:8090"),
                profile("", "http://192.168.1.10:8090"),
                profile("Bad", "192.168.1.10:8090"),
                profile("Bad scheme", "ftp://example.com"),
                profile("LAN", "https://lan.example///"),
            ),
        )
        assertEquals(
            listOf(
                profile("Home", "http://127.0.0.1:8090"),
                profile("LAN", "https://lan.example"),
            ),
            result,
        )
        assertTrue(TorrServeProfiles.dedupe(emptyList()).isEmpty())
        assertEquals(
            emptyList<TorrServeProfile>(),
            TorrServeProfiles.dedupe(listOf(profile("", "http://"))),
        )
    }

    // ------------------------------------------------------------------ storage

    @Test
    fun `serialize and deserialize round-trip to canonical deduped list`() {
        val input = listOf(
            profile("Home", "http://127.0.0.1:8090/"),
            profile("LAN", "http://192.168.1.10:8090"),
            profile("Home dup", "http://127.0.0.1:8090"),
            profile("", "http://blank-name.example"),
            profile("Bad", "not-a-url"),
        )
        val serialized = TorrServeProfiles.serialize(input)
        assertTrue(serialized.contains("\"name\":\"Home\""))
        assertTrue(serialized.contains("\"url\":\"http://127.0.0.1:8090\""))

        assertEquals(
            listOf(
                profile("Home", "http://127.0.0.1:8090"),
                profile("LAN", "http://192.168.1.10:8090"),
            ),
            TorrServeProfiles.deserialize(serialized),
        )

        assertEquals("[]", TorrServeProfiles.serialize(emptyList()))
        assertTrue(TorrServeProfiles.deserialize("[]").isEmpty())
    }

    @Test
    fun `deserialize is tolerant of junk rows and malformed input`() {
        assertTrue(TorrServeProfiles.deserialize(null).isEmpty())
        assertTrue(TorrServeProfiles.deserialize("").isEmpty())
        assertTrue(TorrServeProfiles.deserialize("   ").isEmpty())
        assertTrue(TorrServeProfiles.deserialize("not json").isEmpty())
        assertTrue(TorrServeProfiles.deserialize("{bad").isEmpty())
        // A top-level object is not the stored array shape.
        assertTrue(TorrServeProfiles.deserialize("""{"name":"Home","url":"http://127.0.0.1:8090"}""").isEmpty())

        val json = """[
            {"name":"Home","url":"http://127.0.0.1:8090/"},
            "junk string",
            42,
            null,
            ["nested"],
            {"name":"NoUrl"},
            {"url":"http://noname.example"},
            {"name":"Bad","url":"127.0.0.1:8090"},
            {"name":"NumericUrl","url":42},
            {"name":"Home again","url":"HTTP://127.0.0.1:8090"},
            {"name":"LAN","baseUrl":"https://lan.example///"}
        ]"""
        assertEquals(
            listOf(
                profile("Home", "http://127.0.0.1:8090"),
                profile("LAN", "https://lan.example"),
            ),
            TorrServeProfiles.deserialize(json),
        )
    }
}
