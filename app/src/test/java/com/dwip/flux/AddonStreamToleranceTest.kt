package com.dwip.flux

import com.dwip.flux.data.StremioAddonClient
import org.junit.Assert.assertEquals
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
    fun `parseStreamsJson skips malformed entries and garbage hashes`() {
        val links = StremioAddonClient.parseStreamsJson(
            """{"streams":[
                null,
                42,
                {"infoHash":"zzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzz"},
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
}
