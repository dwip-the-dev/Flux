package com.dwip.flux

import com.dwip.flux.data.StremioAddonClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Round-3 hardening for the addon stream/subtitle parsers: tolerant numeric
 * reads (string-typed fileIdx/videoSize from real addons — Android org.json
 * optInt/optLong return the default for numeric strings, unlike the desktop
 * json used here, so string-fileIdx==2 is asserted to lock the contract and
 * junk-fileIdx==null is the JVM-visible regression) and malformed-payload
 * tolerance (parsers must degrade to empty/null, never throw).
 */
class AddonStreamToleranceTest {

    private val validHash = "0123456789abcdef0123456789abcdef01234567"

    @Test
    fun `parseStreamsJson honours string-typed fileIdx and videoSize`() {
        val links = StremioAddonClient.parseStreamsJson(
            """{"streams":[{
                "infoHash":"$validHash",
                "fileIdx":"2",
                "name":"Addon",
                "description":"Movie 2024 1080p WEB-DL 117 MB",
                "behaviorHints":{"filename":"Movie.2024.mkv","videoSize":"123456789"}
            }]}""",
            "TestAddon",
        )
        assertEquals(1, links.size)
        assertEquals(2, links[0].fileIdx)
        assertEquals(validHash, links[0].infoHash)
    }

    @Test
    fun `parseStreamsJson maps junk or negative fileIdx to null not file zero`() {
        val junk = StremioAddonClient.parseStreamsJson(
            """{"streams":[{"infoHash":"$validHash","fileIdx":"abc","name":"A","description":"Movie 1080p"}]}""",
            "TestAddon",
        )
        assertEquals(1, junk.size)
        assertNull(junk[0].fileIdx)

        val negative = StremioAddonClient.parseStreamsJson(
            """{"streams":[{"infoHash":"$validHash","fileIdx":-1,"name":"A","description":"Movie 1080p"}]}""",
            "TestAddon",
        )
        assertEquals(1, negative.size)
        assertNull(negative[0].fileIdx)
    }

    @Test
    fun `externalUrl-only streams are kept as external-only links`() {
        // Spec shape: no url/infoHash, only externalUrl (must open externally).
        // Dropping these made whole addons invisible in stream selection.
        val links = StremioAddonClient.parseStreamsJson(
            """{"streams":[{
                "externalUrl":"https://addon.example.test/watch/abc",
                "name":"Addon",
                "description":"Movie 2024 1080p WEB-DL"
            }]}""",
            "TestAddon",
        )
        assertEquals(1, links.size)
        assertEquals("https://addon.example.test/watch/abc", links[0].externalUrl)
        assertEquals(null, links[0].directUrl)
        assertTrue(links[0].isExternalOnly)
        assertEquals("TestAddon", links[0].sourceLabel)
    }

    @Test
    fun `external and direct streams coexist in one payload`() {
        val links = StremioAddonClient.parseStreamsJson(
            """{"streams":[
                {"externalUrl":"https://addon.example.test/watch/abc","name":"Ext","description":"Movie 720p"},
                {"url":"https://cdn.example.test/movie.mp4","name":"Direct","description":"Movie 1080p"}
            ]}""",
            "TestAddon",
        )
        assertEquals(2, links.size)
        assertTrue(links.any { it.isExternalOnly })
        assertTrue(links.any { it.directUrl == "https://cdn.example.test/movie.mp4" })
    }

    @Test
    fun `non-http externalUrl is dropped`() {
        val links = StremioAddonClient.parseStreamsJson(
            """{"streams":[{"externalUrl":"plugin://player/abc","name":"X","description":"Movie 2024"}]}""",
            "TestAddon",
        )
        assertEquals(0, links.size)
    }

    @Test
    fun `parseStreamsJson skips malformed entries and garbage hashes`() {
        val links = StremioAddonClient.parseStreamsJson(
            """{"streams":[
                null,
                42,
                {"infoHash":"not-a-valid-hash!!"},
                {"name":"no url no hash","description":"nothing playable"},
                {"infoHash":"$validHash","name":"A","description":"Movie 2024 1080p"}
            ]}""",
            "TestAddon",
        )
        assertEquals(1, links.size)
        assertEquals(validHash, links[0].infoHash)
    }

    @Test
    fun `parseStreamsJson tolerates wholly malformed payloads`() {
        assertTrue(StremioAddonClient.parseStreamsJson("not json", "A").isEmpty())
        assertTrue(StremioAddonClient.parseStreamsJson("""{"streams":{}}""", "A").isEmpty())
        assertTrue(StremioAddonClient.parseStreamsJson("""{}""", "A").isEmpty())
        assertTrue(StremioAddonClient.parseStreamsJson("", "A").isEmpty())
    }

    @Test
    fun `parseStreamsJson falls back to eng for null-literal subtitle langs`() {
        val links = StremioAddonClient.parseStreamsJson(
            """{"streams":[{
                "infoHash":"$validHash","name":"A","description":"Movie 1080p",
                "subtitles":[
                    {"id":"1","url":"https://subs.example/a.srt","lang":"null"},
                    {"id":"2","url":"https://subs.example/b.srt"},
                    {"id":"3","url":"https://subs.example/c.srt","lang":"fra"},
                    {"id":"4","url":"magnet:not-http","lang":"eng"}
                ]
            }]}""",
            "TestAddon",
        )
        assertEquals(1, links.size)
        val subs = links[0].subtitles
        assertEquals(3, subs.size)
        assertEquals("eng", subs.first { it.id == "1" }.lang)
        assertEquals("eng", subs.first { it.id == "2" }.lang)
        assertEquals("fra", subs.first { it.id == "3" }.lang)
    }

    @Test
    fun `parseSubtitlesJson falls back to eng and skips malformed entries`() {
        val subs = StremioAddonClient.parseSubtitlesJson(
            """{"subtitles":[
                {"id":"1","url":"https://subs.example/a.srt","lang":"null"},
                {"id":"2","url":"https://subs.example/b.srt"},
                {"id":"3","url":"https://subs.example/c.srt","lang":"spa"},
                {"url":"https://subs.example/d.srt"},
                {"id":"5","url":"magnet:not-http","lang":"eng"},
                null
            ]}""",
            "OpenSubtitles v3",
        )
        assertEquals(4, subs.size)
        assertEquals("eng", subs[0].lang)
        assertEquals("eng", subs[1].lang)
        assertEquals("spa", subs[2].lang)
        assertEquals("eng", subs[3].lang)
        assertEquals("OpenSubtitles v3", subs[0].source)
    }

    @Test
    fun `parseSubtitlesJson tolerates wholly malformed payloads`() {
        assertTrue(StremioAddonClient.parseSubtitlesJson("not json", "S").isEmpty())
        assertTrue(StremioAddonClient.parseSubtitlesJson("""{"subtitles":42}""", "S").isEmpty())
        assertTrue(StremioAddonClient.parseSubtitlesJson("", "S").isEmpty())
    }

    // ------------------------------------------------------------------
    // Round 2 (deep): mixed-type coercion traps, caps, dedupe
    // ------------------------------------------------------------------

    @Test
    fun `parseStreamsJson maps overflowing and non-finite fileIdx to null`() {
        fun one(fileIdxJson: String) = StremioAddonClient.parseStreamsJson(
            """{"streams":[{"infoHash":"$validHash","fileIdx":$fileIdxJson,"name":"A","description":"Movie 1080p"}]}""",
            "TestAddon",
        )
        assertNull(one("9999999999")[0].fileIdx)
        assertNull(one("\"NaN\"")[0].fileIdx)
        assertNull(one("\"Infinity\"")[0].fileIdx)
        assertNull(one("true")[0].fileIdx)
        assertNull(one("{\"idx\":2}")[0].fileIdx)
        assertEquals(2, one("2.9")[0].fileIdx)
    }

    @Test
    fun `parseStreamsJson drops object-typed text fields instead of labelling streams with braces`() {
        val links = StremioAddonClient.parseStreamsJson(
            """{"streams":[{
                "url":"https://cdn.example/movie.mp4",
                "name":{"label":"Garbage"},
                "description":["not","text"],
                "title":"Real Title 2024 1080p",
                "behaviorHints":{"filename":{"f":"x.mkv"},"videoSize":"Infinity"}
            }]}""",
            "TestAddon",
        )
        assertEquals(1, links.size)
        assertFalse(links[0].label.contains("{"))
        assertTrue(links[0].label.contains("Real Title"))
        // "Infinity" bytes must not format as a petabyte-sized file.
        assertNull(links[0].size)
        assertNull(links[0].directHeaders["filename"])
    }

    @Test
    fun `parseStreamsJson sanitizes headers and trackers from hostile values`() {
        val links = StremioAddonClient.parseStreamsJson(
            """{"streams":[{
                "infoHash":"$validHash","name":"A","description":"Movie 1080p",
                "sources":[{"t":"udp://bad.example"},123,"udp://tracker.example:1337/announce"],
                "behaviorHints":{"headers":{
                    "X-Ok":"1",
                    "Bad Key":"v",
                    "X-Num":123,
                    "X-Obj":{"a":1},
                    "X-Crlf":"a\r\nInjected: 1"
                }},
                "subtitles":[
                    {"id":{"x":1},"url":"https://subs.example/a.srt","lang":{"code":"eng"}},
                    {"id":"2","url":"https://subs.example/a.srt","lang":"ENGLISH"},
                    {"id":"3","url":"https://subs.example/b.srt","lang":"NULL"},
                    {"id":"4","url":"https://subs.example/c.srt","language":"Spanish"}
                ]
            }]}""",
            "TestAddon",
        )
        assertEquals(1, links.size)
        assertEquals(mapOf("X-Ok" to "1"), links[0].directHeaders)
        assertEquals(listOf("udp://tracker.example:1337/announce"), links[0].trackers)

        val subs = links[0].subtitles
        assertEquals(3, subs.size)
        assertEquals("eng", subs.first { it.url.endsWith("a.srt") }.lang)
        assertNull(subs.first { it.url.endsWith("a.srt") }.id)
        assertEquals("eng", subs.first { it.url.endsWith("b.srt") }.lang)
        assertEquals("spanish", subs.first { it.url.endsWith("c.srt") }.lang)
    }

    @Test
    fun `parseStreamsJson dedupes exact duplicates but keeps distinct files`() {
        val entry = """{"infoHash":"$validHash","name":"A","description":"Movie 1080p"}"""
        val links = StremioAddonClient.parseStreamsJson(
            """{"streams":[$entry,$entry,{"infoHash":"$validHash","fileIdx":1,"name":"A","description":"Movie 1080p"}]}""",
            "TestAddon",
        )
        assertEquals(2, links.size)
        assertEquals(1, links[1].fileIdx)
    }

    @Test
    fun `parseStreamsJson caps huge arrays and survives deep nesting`() {
        val huge = buildString {
            append("{\"streams\":[")
            repeat(6_000) { i ->
                if (i > 0) append(',')
                append("{\"infoHash\":\"")
                append("%040x".format(i))
                append("\",\"name\":\"A\",\"description\":\"Movie 1080p\"}")
            }
            append("]}")
        }
        assertEquals(5_000, StremioAddonClient.parseStreamsJson(huge, "A").size)

        val deep = "{\"streams\":[" + "{\"deep\":".repeat(300) + "1" + "}".repeat(300) + "]}"
        assertTrue(StremioAddonClient.parseStreamsJson(deep, "A").isEmpty())
        assertTrue(StremioAddonClient.parseSubtitlesJson(deep.replace("streams", "subtitles"), "S").isEmpty())
    }

    @Test
    fun `parseSubtitlesJson normalizes lang variants and dedupes urls`() {
        val subs = StremioAddonClient.parseSubtitlesJson(
            """{"subtitles":[
                {"id":"1","url":"https://subs.example/a.srt","lang":"ENGLISH"},
                {"id":"2","url":"https://subs.example/b.srt","lang":"en-US"},
                {"id":"3","url":"https://subs.example/c.srt","lang":"NULL"},
                {"id":"4","url":"https://subs.example/d.srt","lang":{"code":"spa"}},
                {"id":"5","url":"https://subs.example/e.srt","lang":123},
                {"id":"6","url":"https://subs.example/f.srt","language":"Spanish"},
                {"id":"7","url":"https://subs.example/a.srt","lang":"fra"},
                {"id":"8","url":"httpevil.example/g.srt","lang":"eng"},
                {"id":"9","url":{"u":"https://subs.example/h.srt"},"lang":"eng"}
            ]}""",
            "S",
        )
        assertEquals(6, subs.size)
        assertEquals("english", subs[0].lang)
        assertEquals("en-us", subs[1].lang)
        assertEquals("eng", subs[2].lang)
        assertEquals("eng", subs[3].lang)
        assertEquals("eng", subs[4].lang)
        assertEquals("spanish", subs[5].lang)
    }

    @Test
    fun `parseSubtitlesJson caps huge arrays`() {
        val huge = buildString {
            append("{\"subtitles\":[")
            repeat(1_500) { i ->
                if (i > 0) append(',')
                append("{\"id\":\"").append(i).append("\",\"url\":\"https://subs.example/")
                    .append(i).append(".srt\",\"lang\":\"eng\"}")
            }
            append("]}")
        }
        assertEquals(1_000, StremioAddonClient.parseSubtitlesJson(huge, "S").size)
    }
}
