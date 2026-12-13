package com.dwip.flux

import com.dwip.flux.data.FileLink
import com.dwip.flux.data.Util
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Guards [Util.deduplicateStreams] header handling: when same-hash entries
 * merge, the surviving link must keep its OWN playback headers (or none) —
 * borrowing another copy's Referer/Cookie headers (minted for a different
 * CDN URL) 403s the surviving URL.
 */
class DedupeHeadersTest {

    private val hash = "0123456789abcdef0123456789abcdef01234567"

    private fun link(url: String, headers: Map<String, String>, seeders: Int) = FileLink(
        label = "Movie 1080p",
        url = url,
        quality = "1080p",
        host = "Torrent P2P",
        sourceLabel = "Indexer",
        directUrl = url,
        directHeaders = headers,
        infoHash = hash,
        seeders = seeders,
    )

    @Test
    fun `merged link never borrows headers from a different direct url`() {
        val winner = link(
            url = "https://cdn-a.test/movie.mp4",
            headers = emptyMap(),
            seeders = 50,
        )
        val donor = link(
            url = "https://cdn-b.test/movie.mp4",
            headers = mapOf("Referer" to "https://host-b.test/e/1"),
            seeders = 10,
        )
        val merged = Util.deduplicateStreams(listOf(donor, winner))
        assertEquals(1, merged.size)
        assertEquals("https://cdn-a.test/movie.mp4", merged[0].directUrl)
        assertTrue(
            "foreign Referer leaked into merged link: ${merged[0].directHeaders}",
            !merged[0].directHeaders.containsKey("Referer"),
        )
    }

    @Test
    fun `same-url copies keep their shared headers`() {
        val a = link("https://cdn.test/movie.mp4", mapOf("Referer" to "https://h.test/"), seeders = 5)
        val b = link("https://cdn.test/movie.mp4", mapOf("Referer" to "https://h.test/"), seeders = 9)
        val merged = Util.deduplicateStreams(listOf(a, b))
        assertEquals(1, merged.size)
        assertEquals("https://h.test/", merged[0].directHeaders["Referer"])
    }
}
