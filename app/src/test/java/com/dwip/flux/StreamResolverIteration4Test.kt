package com.dwip.flux

import com.dwip.flux.data.StreamResolver
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

/**
 * Iteration-4 hardening for [StreamResolver]: dead-host suffix matching,
 * path-segment `.zip` detection, and the resolve deadline inside
 * `resolveRedirectorHtml`'s network legs.
 */
class StreamResolverIteration4Test {

    private val resolver = StreamResolver()

    private fun b64(s: String): String =
        Base64.getEncoder().encodeToString(s.toByteArray(Charsets.UTF_8))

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

    // ---- isDeadHubCloudHost ----

    @Test
    fun `dead hubcloud hosts match apex and subdomains but not look-alikes`() {
        assertTrue(resolver.isDeadHubCloudHost("hubcloud.ink"))
        assertTrue(resolver.isDeadHubCloudHost("www.hubcloud.ink"))
        assertTrue(resolver.isDeadHubCloudHost("deep.sub.hubcloud.co"))
        assertTrue(resolver.isDeadHubCloudHost("HUBCLOUD.XYZ"))
        assertTrue(resolver.isDeadHubCloudHost("  HubCloud.Me "))

        assertFalse(resolver.isDeadHubCloudHost("hubcloud.ink.evil.com"))
        assertFalse(resolver.isDeadHubCloudHost("fakehubcloud.ink"))
        assertFalse(resolver.isDeadHubCloudHost("hubcloud.mov"))
        assertFalse(resolver.isDeadHubCloudHost(""))
    }

    // ---- isZipUrl ----

    @Test
    fun `zip detection looks at the final path segment only`() {
        assertTrue(resolver.isZipUrl("https://cdn.example.com/archive.zip"))
        assertTrue(resolver.isZipUrl("https://cdn.example.com/archive.ZIP?token=1"))
        assertTrue(resolver.isZipUrl("https://cdn.example.com/path/file.zip/"))

        // ".zip" inside a signed query must not reject a playable stream.
        assertFalse(resolver.isZipUrl("https://cdn.example.com/movie.mkv?next=file.zip"))
        assertFalse(resolver.isZipUrl("https://cdn.example.com/movie.mkv?sig=a.zipb"))
        assertFalse(resolver.isZipUrl("https://cdn.example.com/zipper/movie.mkv"))
        assertFalse(resolver.isZipUrl("https://cdn.example.com/movie.mp4"))
    }

    // ---- resolveRedirectorHtml deadline ----

    @Test
    fun `expired deadline skips the wp_http1 wait and retries`() = runTest {
        val json = """{"wp_http1":"https://example.test/wp","data":"tok","total_time":"0"}"""
        val payload = b64(b64(rot13(b64(json))))
        val html = """<script>s('o','$payload',180000);</script>"""

        // deadlineMs = 0 is long past: the timer/retry leg must not run
        // (no network, no result), rather than sleeping and retrying
        // past the caller's overall resolve deadline.
        val resolved = resolver.resolveRedirectorHtml(
            html,
            "https://example.test/page",
            deadlineMs = 0L,
        )
        assertNull(resolved)
    }

    @Test
    fun `pure o payload still resolves with no deadline given`() = runTest {
        val target = "https://hubcloud.mov/drive/abc123"
        val json = """{"o":"${b64(target)}"}"""
        val payload = b64(b64(rot13(b64(json))))
        val html = """<script>s('o','$payload',180000);</script>"""

        assertEquals(
            target,
            resolver.resolveRedirectorHtml(html, "https://example.test/page"),
        )
    }
}
