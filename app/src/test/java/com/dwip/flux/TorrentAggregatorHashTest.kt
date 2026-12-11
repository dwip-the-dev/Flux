package com.dwip.flux

import com.dwip.flux.data.FileLink
import com.dwip.flux.data.LocalTorrentEntry
import com.dwip.flux.data.TorrentSearchAggregator
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Hash-normalisation and blank-query hardening for
 * [TorrentSearchAggregator.localToFileLinks] / `searchAll`.
 */
class TorrentAggregatorHashTest {

    private fun hash(n: Int): String = n.toString(16).padStart(40, '0')

    private fun magnet(h: String): String = "magnet:?xt=urn:btih:$h"

    private fun entry(infoHash: String, magnetHash: String, name: String? = "Movie") = LocalTorrentEntry(
        infoHash = infoHash,
        magnetUri = magnet(magnetHash),
        displayName = name,
        sizeBytes = null,
        addedAtMs = 0L,
        source = "manual",
    )

    @Test
    fun `invalid placeholder hashes do not collide distinct torrents`() {
        // Both entries carry the same unusable hash ("unknown"); falling back
        // to the magnet hashes keeps them distinct instead of merging two
        // different torrents under one dedupe key.
        val links = TorrentSearchAggregator.localToFileLinks(
            listOf(entry("unknown", hash(1)), entry("unknown", hash(2))),
        )

        assertEquals(listOf(hash(1), hash(2)), links.map { it.infoHash })
        assertEquals(2, TorrentSearchAggregator.rankResults(links).size)
    }

    @Test
    fun `uppercase hex entry hash is lowercased`() {
        val links = TorrentSearchAggregator.localToFileLinks(listOf(entry("AB".repeat(20), hash(3))))
        assertEquals("ab".repeat(20), links.single().infoHash)
    }

    @Test
    fun `base32 entry hash normalises to the hex remote hash and dedupes`() {
        // RFC4648 base32 for 20 zero bytes is 32 x 'A'; hex form is 20 x "00".
        val zeroHex = "00".repeat(20)
        val links = TorrentSearchAggregator.localToFileLinks(
            listOf(entry("A".repeat(32), zeroHex)),
        )
        assertEquals(zeroHex, links.single().infoHash)

        val remote = FileLink(
            label = "Remote copy",
            url = magnet(zeroHex),
            quality = "1080p",
            infoHash = zeroHex,
            seeders = 77,
        )
        val ranked = TorrentSearchAggregator.rankResults(links + remote)
        assertEquals(1, ranked.size)
        assertEquals(77, ranked.single().seeders)
    }

    @Test
    fun `unusable entry hash and magnet leave infoHash null`() {
        val links = TorrentSearchAggregator.localToFileLinks(
            listOf(
                LocalTorrentEntry(
                    infoHash = "unknown",
                    magnetUri = "magnet:?xt=urn:btih:not-a-hash",
                    displayName = null,
                    sizeBytes = null,
                    addedAtMs = 0L,
                    source = "manual",
                ),
            ),
        )
        assertNull(links.single().infoHash)
    }

    @Test
    fun `searchAll with a blank query returns nothing instead of the whole local library`() = runTest {
        val results = TorrentSearchAggregator.searchAll(
            query = "   ",
            sites = emptyList(),
            localEntries = listOf(entry(hash(1), hash(1))),
        )
        assertTrue(results.isEmpty())

        val emptyQuery = TorrentSearchAggregator.searchAll(
            query = "",
            sites = emptyList(),
            localEntries = listOf(entry(hash(1), hash(1))),
        )
        assertTrue(emptyQuery.isEmpty())
    }
}
