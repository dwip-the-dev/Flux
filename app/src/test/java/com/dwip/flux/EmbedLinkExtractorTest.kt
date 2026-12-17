package com.dwip.flux

import com.dwip.flux.data.EmbedLinkExtractor
import com.dwip.flux.ui.decideNavigation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EmbedLinkExtractorTest {

    @Test
    fun extractsStaticPlaylistUrls() {
        val html = """<script>var s = "https://cdn.example.com/hls/master.m3u8?tok=abc";</script>"""
        assertEquals(
            listOf("https://cdn.example.com/hls/master.m3u8?tok=abc"),
            EmbedLinkExtractor.extract(html, "https://player.example.com/embed/1"),
        )
    }

    @Test
    fun extractsProtocolRelativePlaylists() {
        val html = """<source src="//cdn.example.com/x/y.m3u8">"""
        assertEquals(
            listOf("https://cdn.example.com/x/y.m3u8"),
            EmbedLinkExtractor.extract(html, "https://player.example.com/embed/1"),
        )
    }

    @Test
    fun dropsAdHostUrls() {
        val html = """
            <script>var a="https://ads.doubleclick.net/vast/preroll.m3u8";</script>
            <script>var b="https://cdn.example.com/movie.m3u8";</script>
        """.trimIndent()
        assertEquals(
            listOf("https://cdn.example.com/movie.m3u8"),
            EmbedLinkExtractor.extract(html, "https://player.example.com/embed/1"),
        )
    }

    @Test
    fun unpacksDeanEdwardsPackedJs() {
        // Dictionary: 0=var 1=src 2=https 3=cdn.example.com 4=hls
        val packed = """<script>eval(function(p,a,c,k,e,d){return p}('0 1="2://3/4.m3u8";',10,5,'var|src|https|cdn.example.com|hls'.split('|'),0,{}))</script>"""
        val unpacked = EmbedLinkExtractor.unpackPackedJs(packed)
        assertEquals("""var src="https://cdn.example.com/hls.m3u8";""", unpacked)
        assertEquals(
            listOf("https://cdn.example.com/hls.m3u8"),
            EmbedLinkExtractor.extract(packed, "https://player.example.com/embed/1"),
        )
    }

    @Test
    fun unpackReturnsNullWithoutPackedScripts() {
        assertEquals(null, EmbedLinkExtractor.unpackPackedJs("<html><body>plain</body></html>"))
        assertEquals(null, EmbedLinkExtractor.unpackPackedJs(""))
    }

    @Test
    fun malformedPackedScriptsAreIgnored() {
        val broken = """eval(function(p,a,c,k,e,d){}('0 1=unterminated"""
        assertEquals(null, EmbedLinkExtractor.unpackPackedJs(broken))
    }

    @Test
    fun capturePolicyAcceptsPlaylistsAndDirectFiles() {
        assertTrue(EmbedLinkExtractor.shouldCapture("https://cdn.example.com/a/master.m3u8?x=1"))
        assertTrue(EmbedLinkExtractor.shouldCapture("https://cdn.example.com/a/movie.mp4"))
        assertTrue(EmbedLinkExtractor.shouldCapture("https://cdn.example.com/a/manifest.mpd"))
        assertTrue(EmbedLinkExtractor.isPlaylist("https://cdn.example.com/a/master.m3u8?x=1"))
        assertFalse(EmbedLinkExtractor.isPlaylist("https://cdn.example.com/a/movie.mp4"))
    }

    @Test
    fun capturePolicyAcceptsExtensionlessPlaylists() {
        // Real embed CDNs serve playlists at extensionless /hls/ or
        // "playlist" paths (the beta.24 capture missed those entirely).
        assertTrue(EmbedLinkExtractor.isPlaylist("https://cdn.example.com/hls/9f3token/master"))
        assertTrue(EmbedLinkExtractor.shouldCapture("https://cdn.example.com/hls/9f3token/master"))
        assertTrue(EmbedLinkExtractor.isPlaylist("https://cdn.example.com/stream/playlist?id=42"))
        assertTrue(EmbedLinkExtractor.isPlaylist("https://cdn.example.com/a/track.m3u8/child"))
        assertFalse(EmbedLinkExtractor.isPlaylist("https://cdn.example.com/hls/seg0.ts"))
    }

    @Test
    fun capturePolicyRejectsAdsBlobsAndSegments() {
        assertFalse(EmbedLinkExtractor.shouldCapture("https://ads.example.com/preroll.m3u8"))
        assertFalse(EmbedLinkExtractor.shouldCapture("blob:https://player.example.com/1234"))
        assertFalse(EmbedLinkExtractor.shouldCapture("https://cdn.example.com/seg0.ts"))
        assertFalse(EmbedLinkExtractor.shouldCapture("https://cdn.example.com/page.html"))
        assertFalse(EmbedLinkExtractor.shouldCapture(""))
    }

    @Test
    fun playlistRequestDetectedByAcceptHeader() {
        // Extensionless JW/hls.js master playlist: no marker in the path,
        // recognized by the mpegurl Accept header.
        assertTrue(
            EmbedLinkExtractor.isPlaylistRequest(
                "https://cdn.example.com/stream/9f3token",
                "application/vnd.apple.mpegurl",
            ),
        )
        assertTrue(
            EmbedLinkExtractor.isPlaylistRequest(
                "https://cdn.example.com/manifest",
                "application/dash+xml",
            ),
        )
        // Segments never qualify, even with an mpegurl Accept header.
        assertFalse(
            EmbedLinkExtractor.isPlaylistRequest(
                "https://cdn.example.com/hls/seg0.ts",
                "application/vnd.apple.mpegurl",
            ),
        )
        assertFalse(EmbedLinkExtractor.isPlaylistRequest("https://cdn.example.com/movie.mp4", null))
        assertTrue(EmbedLinkExtractor.isPlaylistRequest("https://cdn.example.com/hls/master", null))
    }

    @Test
    fun dedupesByPathIgnoringQueryVariants() {
        val html = """
            <script>var a="https://cdn.example.com/hls/master.m3u8?cdn=e1";</script>
            <script>var b="https://cdn.example.com/hls/master.m3u8?cdn=pl";</script>
        """.trimIndent()
        assertEquals(
            listOf("https://cdn.example.com/hls/master.m3u8?cdn=e1"),
            EmbedLinkExtractor.extract(html, "https://player.example.com/embed/1"),
        )
    }

    // ------------------------------------------------------------ navigation

    @Test
    fun embedNavigationAllowsEmbedHostAndSeenHosts() {
        val seen = setOf("stellarconductornexus.com")
        // blocked == true means "do not load"
        assertFalse(decideNavigation("https://vsembed.su/embed/tv/1/1/1", "vsembed.su", seen))
        assertFalse(decideNavigation("https://cdn.vsembed.su/player", "vsembed.su", seen))
        assertFalse(decideNavigation("https://stellarconductornexus.com/embed/tv/1", "vsembed.su", seen))
        assertFalse(decideNavigation("about:blank", "vsembed.su", seen))
    }

    @Test
    fun embedNavigationBlocksClickThroughsAndForeignSchemes() {
        val seen = emptySet<String>()
        assertTrue(decideNavigation("https://some-advertiser.example/win", "vsembed.su", seen))
        assertTrue(decideNavigation("intent://pay#Intent;scheme=zxing;end", "vsembed.su", seen))
        assertTrue(decideNavigation("market://details?id=x", "vsembed.su", seen))
    }
}
