package com.dwip.flux

import com.dwip.flux.data.FrameXtvSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FrameXtvSourceTest {

    @Test
    fun `stream url builds movie and tv shapes`() {
        assertEquals(
            "https://api.framextv.tech/api/stream?id=603&type=movie",
            FrameXtvSource.buildStreamUrl("603", isSeries = false, season = null, episode = null),
        )
        assertEquals(
            "https://api.framextv.tech/api/stream?id=1396&type=tv&season=1&episode=2",
            FrameXtvSource.buildStreamUrl("1396", isSeries = true, season = 1, episode = 2),
        )
        // Series without an episode fails closed.
        assertNull(FrameXtvSource.buildStreamUrl("1396", isSeries = true, season = 1, episode = null))
        // Non-numeric / non-positive ids fail closed.
        assertNull(FrameXtvSource.buildStreamUrl("abc", isSeries = false, season = null, episode = null))
        assertNull(FrameXtvSource.buildStreamUrl("0", isSeries = false, season = null, episode = null))
    }

    @Test
    fun `id normalizer accepts tmdb shapes only`() {
        assertEquals("603", FrameXtvSource.normalizeNumericId("603"))
        assertEquals("603", FrameXtvSource.normalizeNumericId("tmdb:603"))
        assertEquals("603", FrameXtvSource.normalizeNumericId("tmdb:603:tv"))
        assertEquals("603", FrameXtvSource.normalizeNumericId(" 603 "))
        assertNull(FrameXtvSource.normalizeNumericId("tt0133093"))
        assertNull(FrameXtvSource.normalizeNumericId(""))
        assertNull(FrameXtvSource.normalizeNumericId(null))
    }

    @Test
    fun `streams json parses usable sources and drops junk`() {
        val json = """
            {"success":true,"sources":[
              {"url":"https://edge.example/hls/master.m3u8","quality":"1080p","type":"hls","server":"Vega · Alpha"},
              {"url":"https://edge.example/hls/master.m3u8","quality":"720p","type":"hls"},
              {"url":"http://127.0.0.1/internal","quality":"auto"},
              {"url":"javascript:alert(1)"},
              {"url":""},
              "junk"
            ]}
        """.trimIndent()
        val parsed = FrameXtvSource.parseStreamsJson(json)
        assertEquals(1, parsed.size)
        assertEquals("https://edge.example/hls/master.m3u8", parsed[0].second)
        assertEquals("1080p", parsed[0].third)
        assertTrue(parsed[0].first.contains("frameXTV"))
    }

    @Test
    fun `streams json tolerates malformed payloads`() {
        assertEquals(emptyList<Any>(), FrameXtvSource.parseStreamsJson("not json"))
        assertEquals(emptyList<Any>(), FrameXtvSource.parseStreamsJson("{}"))
        assertEquals(emptyList<Any>(), FrameXtvSource.parseStreamsJson("""{"sources":[]}"""))
    }

    @Test
    fun `bumper pre-roll is recognised and never treated as the feature`() {
        assertTrue(com.dwip.flux.data.EmbedLinkExtractor.isBumperUrl("https://edge2.framextv.app/bumper.m3u8"))
        assertTrue(com.dwip.flux.data.EmbedLinkExtractor.isBumperUrl("https://x.example/bumper.ts?v=3"))
        assertFalse(com.dwip.flux.data.EmbedLinkExtractor.isBumperUrl("https://x.example/hls/master.m3u8"))
    }

    @Test
    fun `embed page url shapes per media kind`() {
        assertEquals(
            "https://framextv.app/embed/movie/603",
            FrameXtvSource.embedPageUrl("603", isSeries = false, season = null, episode = null),
        )
        assertEquals(
            "https://framextv.app/embed/tv/1396/1/2",
            FrameXtvSource.embedPageUrl("1396", isSeries = true, season = 1, episode = 2),
        )
        assertNull(FrameXtvSource.embedPageUrl("1396", isSeries = true, season = 1, episode = null))
    }
}
