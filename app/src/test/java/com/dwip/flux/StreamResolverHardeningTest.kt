package com.dwip.flux

import com.dwip.flux.data.StreamResolver
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class StreamResolverHardeningTest {

    private val resolver = StreamResolver()

    private fun b64(s: String): String =
        Base64.getEncoder().encodeToString(s.toByteArray(Charsets.UTF_8))

    private fun b64Url(s: String): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString(s.toByteArray(Charsets.UTF_8))

    private fun rot13(s: String): String = buildString {
        for (c in s) {
            append(
                when (c) {
                    in 'a'..'z' -> 'a' + (c - 'a' + 13) % 26
                    in 'A'..'Z' -> 'A' + (c - 'A' + 13) % 26
                    else -> c
                },
            )
        }
    }

    @Test
    fun `decoy long base64 after real payload does not shadow it`() = runTest {
        val target = "https://hubcloud.mov/drive/toop81ltwldsot0"
        val json = """{"w":10,"l":"https://greenmotors.cc/x/","o":"${b64(target)}"}"""
        val payload = b64(b64(rot13(b64(json))))
        val junk = "A".repeat(200)
        val html = """<script>s('o','$payload',180000);</script><script>var analytics='$junk';</script>"""

        assertEquals(target, resolver.resolveRedirectorHtml(html, "https://greenmotors.cc/?id=1"))
    }

    @Test
    fun `base64url unpadded double payload still decodes to o target`() = runTest {
        val target = "https://hubcloud.one/drive/abc123"
        // The ignored pad field forces '+' and '/' into the standard inner
        // encoding, so the URL-safe conversion of that layer is non-vacuous:
        // atob must map '-'/'_' back and re-pad at both decode layers.
        val json = """{"pad":">>>???~~~","o":"${b64(target)}"}"""
        val innerUrlSafe = b64Url(json)
        val payload = b64Url(innerUrlSafe)
        assertTrue(innerUrlSafe.contains('-') || innerUrlSafe.contains('_'))
        assertTrue(!payload.contains('='))

        val decoded = resolver.decodeChain(payload)
        assertNotNull(decoded)
        assertEquals(b64(target), decoded!!.optString("o"))

        val html = """<script>s('o','$payload',180000);</script>"""
        assertEquals(target, resolver.resolveRedirectorHtml(html, "https://gadgetsweb.xyz/?id=urlsafe"))
    }

    @Test
    fun `decodeHubCdn resolves relative vd href against base only when base given`() {
        val html = """<a id="vd" href="/dl/x.mp4">Download</a>"""

        assertEquals("https://h/dl/x.mp4", resolver.decodeHubCdn(html, "https://h/page"))
        // Single-arg overload delegates with a null base and preserves the raw relative href.
        assertEquals("/dl/x.mp4", resolver.decodeHubCdn(html))
    }

    @Test
    fun `extractEncryptedCandidates orders pattern match before junk long runs`() {
        val target = "https://hubcloud.mov/drive/toop81ltwldsot0"
        val json = """{"w":10,"l":"https://greenmotors.cc/x/","o":"${b64(target)}"}"""
        val payload = b64(b64(rot13(b64(json))))
        val junk = "A".repeat(200)
        val html = """<script>s('o','$payload',180000);</script><script>var analytics='$junk';</script>"""

        val candidates = resolver.extractEncryptedCandidates(html)
        assertEquals(payload, candidates.first())
        assertTrue(candidates.contains(junk))
        assertTrue(candidates.indexOf(payload) < candidates.indexOf(junk))
    }
}
