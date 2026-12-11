package com.dwip.flux

import com.dwip.flux.data.FileLink
import com.dwip.flux.data.LocalTorrentEntry
import com.dwip.flux.data.TorrentAggregatorConfig
import com.dwip.flux.data.TorrentSearchAggregator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure-logic tests for [TorrentSearchAggregator]: ranking, dedupe (via
 * `Util.deduplicateStreams`), merge capping, and the local-entry -> [FileLink] conversion.
 *
 * `searchAll` is intentionally NOT exercised here: [com.dwip.flux.data.GenericTorrentSiteScraper]
 * is a concrete network-hitting class (no interface / open `search` seam is assumed), so faking
 * a site would either perform real network I/O or depend on non-contract implementation details.
 * Every pure part of `searchAll` (local conversion, merge, rank, dedupe, cap) is covered below;
 * the `searchAll` signature itself is verified by compilation at integration time.
 */
class TorrentSearchAggregatorTest {

    private fun hash(n: Int): String = n.toString(16).padStart(40, '0')

    private fun magnet(h: String): String = "magnet:?xt=urn:btih:$h"

    private fun torrent(
        label: String,
        h: String,
        quality: String?,
        seeders: Int?,
        size: String?,
        sourceLabel: String = "",
        fileIdx: Int? = null,
    ): FileLink = FileLink(
        label = label,
        url = magnet(h),
        size = size,
        quality = quality,
        sourceLabel = sourceLabel,
        infoHash = h,
        fileIdx = fileIdx,
        seeders = seeders,
    )

    // ---- rankResults: quality is primary, and is device-aware ----

    @Test
    fun `rankResults 1080p beats 4K when device cannot decode 4K Main10`() {
        val hd = torrent("hd-1080", hash(1), quality = "1080p", seeders = 900, size = "8 GB")
        val uhd = torrent("uhd-4k", hash(2), quality = "4K", seeders = 5, size = "20 GB")

        // Util.qualityRank with decodes4kMain10=false: 1080p=0, 720p=1, 4K=2.
        val ranked = TorrentSearchAggregator.rankResults(listOf(uhd, hd), decodes4kMain10 = false)

        assertEquals(listOf("hd-1080", "uhd-4k"), ranked.map { it.label })
    }

    @Test
    fun `rankResults 4K beats 1080p when device can decode 4K Main10 despite fewer seeders`() {
        val hd = torrent("hd-1080", hash(1), quality = "1080p", seeders = 900, size = "8 GB")
        val uhd = torrent("uhd-4k", hash(2), quality = "4K", seeders = 5, size = "20 GB")

        // decodes4kMain10=true (default): 4K=0, 1080p=1 — quality outranks the 900 vs 5 seed gap.
        val ranked = TorrentSearchAggregator.rankResults(listOf(hd, uhd))

        assertEquals(listOf("uhd-4k", "hd-1080"), ranked.map { it.label })
    }

    @Test
    fun `rankResults unknown quality ranks last even with seeders`() {
        // Quality comes from FileLink.quality only; null is rank 5 in Util.qualityRank and
        // loses to any recognized quality regardless of seeders or size. (The label is not
        // parsed: Util.qualityOf's regex requires an "fp" suffix, so plain "1080p" labels
        // would not be detected anyway.)
        val unknown = torrent("Movie WEB-DL", hash(3), quality = null, seeders = 99_999, size = "99 GB")
        val sd = torrent("Movie 720p WEB-DL", hash(4), quality = "720p", seeders = 1, size = "1 GB")

        val ranked = TorrentSearchAggregator.rankResults(listOf(unknown, sd))

        assertEquals(listOf("Movie 720p WEB-DL", "Movie WEB-DL"), ranked.map { it.label })
    }

    // ---- rankResults: seeders tiebreak, then size tiebreak ----

    @Test
    fun `rankResults seeders break quality ties and null seeders sort last`() {
        val s500 = torrent("s500", hash(41), "1080p", seeders = 500, size = "1 GB")
        val s50 = torrent("s50", hash(42), "1080p", seeders = 50, size = "99 GB")
        val s0 = torrent("s0", hash(43), "1080p", seeders = 0, size = "99 GB")
        val sNull = torrent("sNull", hash(44), "1080p", seeders = null, size = "99 GB")

        val ranked = TorrentSearchAggregator.rankResults(listOf(sNull, s0, s50, s500))

        // Seeders (null -> -1) are compared before size, so the huge-but-unknown entries stay last,
        // and an explicit 0 still beats unknown.
        assertEquals(listOf("s500", "s50", "s0", "sNull"), ranked.map { it.label })
    }

    @Test
    fun `rankResults size breaks quality and seeders ties`() {
        val big = torrent("big-12gb", hash(45), "1080p", seeders = 100, size = "12 GB")
        val mid = torrent("mid-9gb", hash(46), "1080p", seeders = 100, size = "9 GB")
        val noSize = torrent("nosize", hash(47), "1080p", seeders = 100, size = null)

        val ranked = TorrentSearchAggregator.rankResults(listOf(noSize, mid, big))

        assertEquals(listOf("big-12gb", "mid-9gb", "nosize"), ranked.map { it.label })
    }

    // ---- rankResults: dedupe by infoHash ----

    @Test
    fun `rankResults dedupes same infoHash regardless of case keeping max seeders`() {
        val upper = torrent(
            "Movie.2024.1080p", "A".repeat(40),
            quality = "1080p", seeders = 10, size = "8 GB", sourceLabel = "SiteA",
        )
        val lower = torrent(
            "Movie.2024.1080p.REPACK", "a".repeat(40),
            quality = "1080p", seeders = 250, size = "8 GB", sourceLabel = "SiteB",
        )

        val ranked = TorrentSearchAggregator.rankResults(listOf(upper, lower))

        assertEquals(1, ranked.size)
        // Util.deduplicateStreams folds the group's max seeders into the merged entry.
        assertEquals(250, ranked.single().seeders)
        assertEquals("a".repeat(40), ranked.single().infoHash)
        // Both source labels survive the merge (joined with " · " by deduplicateStreams).
        assertTrue(ranked.single().sourceLabel.contains("SiteA"))
        assertTrue(ranked.single().sourceLabel.contains("SiteB"))
    }

    @Test
    fun `rankResults keeps different fileIdx of same torrent as separate entries`() {
        // Util.deduplicateStreams keys on infoHash + fileIdx, so distinct files in one pack
        // are intentionally not collapsed.
        val file0 = torrent("pack file0", "c".repeat(40), "1080p", seeders = 10, size = "2 GB", fileIdx = 0)
        val file1 = torrent("pack file1", "c".repeat(40), "1080p", seeders = 20, size = "3 GB", fileIdx = 1)

        val ranked = TorrentSearchAggregator.rankResults(listOf(file0, file1))

        assertEquals(2, ranked.size)
        assertEquals(listOf("pack file1", "pack file0"), ranked.map { it.label })
    }

    @Test
    fun `rankResults and friends handle empty input`() {
        assertEquals(emptyList<FileLink>(), TorrentSearchAggregator.rankResults(emptyList()))
        assertEquals(
            emptyList<FileLink>(),
            TorrentSearchAggregator.merge(emptyList(), listOf(emptyList(), emptyList()), TorrentAggregatorConfig()),
        )
        assertEquals(emptyList<FileLink>(), TorrentSearchAggregator.localToFileLinks(emptyList()))
    }

    // ---- merge ----

    @Test
    fun `merge flattens batches ranks and caps at maxResults`() {
        val local = listOf(torrent("local-720", hash(21), "720p", seeders = 100, size = "4 GB"))
        val remote = listOf(
            listOf(
                torrent("remote-1080-low", hash(22), "1080p", seeders = 10, size = "8 GB"),
                torrent("remote-1080-high", hash(23), "1080p", seeders = 30, size = "8 GB"),
            ),
            listOf(torrent("remote-1080-mid", hash(24), "1080p", seeders = 20, size = "8 GB")),
        )

        val merged = TorrentSearchAggregator.merge(
            local = local,
            remoteBatches = remote,
            config = TorrentAggregatorConfig(maxResults = 3),
        )

        // 1080p outranks the seeded 720p local hit; the cap drops it entirely.
        assertEquals(
            listOf("remote-1080-high", "remote-1080-mid", "remote-1080-low"),
            merged.map { it.label },
        )
    }

    @Test
    fun `merge dedupes a local hit against a remote copy of the same torrent`() {
        val local = listOf(
            torrent("Local copy", "a".repeat(40), "1080p", seeders = null, size = "8 GB", sourceLabel = "Local"),
        )
        val remote = listOf(
            listOf(
                torrent("Remote copy", "A".repeat(40), "1080p", seeders = 77, size = "8 GB", sourceLabel = "SiteX"),
            ),
        )

        val merged = TorrentSearchAggregator.merge(local, remote, TorrentAggregatorConfig())

        assertEquals(1, merged.size)
        assertEquals(77, merged.single().seeders)
    }

    @Test
    fun `config defaults match spec`() {
        val config = TorrentAggregatorConfig()
        assertEquals(4, config.maxParallelSites)
        assertEquals(12_000L, config.perSiteTimeoutMs)
        assertEquals(100, config.maxResults)
    }

    // ---- localToFileLinks ----

    @Test
    fun `localToFileLinks maps entry fields`() {
        val h = hash(9)
        val entry = LocalTorrentEntry(
            infoHash = h,
            magnetUri = magnet(h),
            displayName = "Local Movie 2024 1080p",
            sizeBytes = 2L * 1024 * 1024 * 1024,
            addedAtMs = 1_700_000_000_000L,
            source = "manual",
        )

        val links = TorrentSearchAggregator.localToFileLinks(listOf(entry))

        assertEquals(1, links.size)
        val link = links.single()
        assertEquals("Local Movie 2024 1080p", link.label)
        assertEquals(magnet(h), link.url)
        assertEquals(h, link.infoHash)
        // Util.formatBytes(2 GiB) == "2.00 GB"
        assertEquals("2.00 GB", link.size)
        assertEquals("Local", link.sourceLabel)
        assertNull(link.seeders)
        assertNull(link.quality)
        assertTrue(link.isTorrent)
    }

    @Test
    fun `localToFileLinks falls back to infoHash for missing displayName and null size for zero bytes`() {
        val h1 = hash(51)
        val h2 = hash(52)
        val links = TorrentSearchAggregator.localToFileLinks(
            listOf(
                LocalTorrentEntry(
                    infoHash = h1,
                    magnetUri = magnet(h1),
                    displayName = null,
                    sizeBytes = 0L,
                    addedAtMs = 1_700_000_000_000L,
                    source = "manual",
                ),
                LocalTorrentEntry(
                    infoHash = h2,
                    magnetUri = magnet(h2),
                    displayName = "   ",
                    sizeBytes = 500L * 1024 * 1024,
                    addedAtMs = 1_700_000_000_000L,
                    source = "manual",
                ),
            ),
        )

        assertEquals(2, links.size)
        assertEquals(h1, links[0].label)
        // Util.formatBytes(<= 0) is null.
        assertNull(links[0].size)
        assertEquals(h2, links[1].label)
        // Util.formatBytes(500 MiB) == "500 MB"
        assertEquals("500 MB", links[1].size)
    }
}
