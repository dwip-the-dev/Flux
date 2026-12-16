package com.dwip.flux.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Tuning for [TorrentSearchAggregator.searchAll].
 *
 * @param maxParallelSites maximum number of remote torrent sites queried by one
 *   [TorrentSearchAggregator.searchAll] call. Sites are taken in caller order (no site
 *   priority field is assumed on [GenericTorrentSiteScraper]); values <= 0 disable remote search.
 * @param perSiteTimeoutMs per-site deadline applied with `withTimeoutOrNull`. A timed-out
 *   site contributes no results instead of failing the whole search. Values <= 0 mean
 *   "no deadline" (the site call is still failure-isolated).
 * @param maxResults cap applied by [TorrentSearchAggregator.merge] after dedupe + ranking.
 *   Values <= 0 yield an empty result.
 */
data class TorrentAggregatorConfig(
    val maxParallelSites: Int = 4,
    val perSiteTimeoutMs: Long = 12_000L,
    val maxResults: Int = 100,
)

/**
 * Fast torrent search aggregator: merges the local torrent index with results from multiple
 * configured torrent sites ([GenericTorrentSiteScraper]), dedupes by infoHash, and ranks the
 * survivors.
 *
 * Assumed sibling APIs (created in parallel, verified at integration):
 * - `GenericTorrentSiteScraper(baseUrl, config, sourceLabel)` with
 *   `suspend fun search(query: String): List<FileLink>`.
 * - `LocalTorrentEntry(infoHash, magnetUri, displayName, sizeBytes, addedAtMs, source)`
 *   (top-level in this package) and `LocalTorrentIndex.search(entries, query)`
 *   returning the matching entries.
 *
 * Ranking rules (see [rankResults]): device-decodable quality first, then seeders, then size.
 * Seeders alone are deliberately NOT primary: a healthy 1080p/x264 stream is a better default
 * pick on a device without 4K Main10 hardware decoding than a barely-seeded 4K/10-bit one, and
 * [Util.qualityRank] already encodes that preference via its `decodes4kMain10` flag.
 */
object TorrentSearchAggregator {

    /**
     * Composite comparator, best-first:
     * 1. [Util.qualityRank] of [FileLink.quality] ascending — already device-aware: with
     *    `decodes4kMain10 = false`, 1080p (0) beats 720p (1) beats 4K (2); with `true`,
     *    4K (0) beats 1080p (1) beats 720p (2). A null/unrecognized quality is 5 (last);
     *    the label is deliberately not parsed for quality here.
     * 2. Seeders descending, `null` treated as `-1` (unknown peers rank behind any known
     *    peer count, including an explicit 0).
     * 3. Size descending via [Util.sizeToBytes] (`null`/unparsable treated as `-1L`, so it
     *    sorts last). At equal quality and seeders, a larger file is usually the fuller /
     *    higher-bitrate release.
     */
    private fun compositeComparator(decodes4kMain10: Boolean): Comparator<FileLink> =
        compareBy<FileLink> { Util.qualityRank(it.quality, decodes4kMain10) }
            .thenByDescending { it.seeders ?: -1 }
            .thenByDescending { Util.sizeToBytes(it.size) ?: -1L }

    /**
     * Pure ranking + dedupe. No I/O, no coroutines, never throws on well-formed [FileLink]s.
     *
     * Order of operations matters:
     * 1. Sort with the composite comparator so the best representative of each torrent is first.
     * 2. [Util.deduplicateStreams] groups by infoHash (case-insensitive; see its key, which also
     *    includes `fileIdx`, so different files inside the same pack stay separate) and merges
     *    each group using ITS OWN preference (direct URL present, then seeders, then size
     *    present, then longer label), folding in the group's max seeders/leechers, union of
     *    trackers/subtitles, and the distinct source labels joined with " · ".
     * 3. RE-SORT with the composite comparator. Step 2 can change a group's effective
     *    seeders/size/quality (max seeders, inherited size/quality), which may move it in the
     *    ordering; without the re-sort the output would be grouped by first-appearance rather
     *    than by the composite rank.
     */
    fun rankResults(files: List<FileLink>, decodes4kMain10: Boolean = true): List<FileLink> {
        if (files.isEmpty()) return emptyList()
        val comparator = compositeComparator(decodes4kMain10)
        val ranked = files.sortedWith(comparator)
        val deduped = Util.deduplicateStreams(ranked)
        return deduped.sortedWith(comparator)
    }

    /**
     * Merges [local] hits with every remote batch in [remoteBatches], dedupes and ranks via
     * [rankResults], then caps the result at [TorrentAggregatorConfig.maxResults]
     * (values <= 0 yield an empty list instead of throwing from `take`).
     */
    fun merge(
        local: List<FileLink>,
        remoteBatches: List<List<FileLink>>,
        config: TorrentAggregatorConfig,
        decodes4kMain10: Boolean = true,
    ): List<FileLink> =
        rankResults(local + remoteBatches.flatten(), decodes4kMain10)
            .take(config.maxResults.coerceAtLeast(0))

    /**
     * Converts local-index entries (already filtered by the caller, e.g. via
     * `LocalTorrentIndex.search`) into [FileLink]s:
     * - `label` = non-blank `displayName`, else the normalised infoHash, else the magnet URI.
     * - `url` = `magnetUri`; `infoHash` = [MagnetParser.normalizeInfoHash] of the
     *   entry hash when it is a valid hash (40-hex kept lowercase, 32-char
     *   base32 converted to hex), else of the magnet URI, else null.
     * - `size` = [Util.formatBytes] of `sizeBytes` (null for null/non-positive sizes).
     * - `sourceLabel` = `"Local"`; `seeders` stays null (the index tracks no peer counts, and
     *   ranking treats null as -1, behind any known peer count at equal quality).
     * - `quality` is left null (the entry carries no structured quality), so converted local
     *   hits rank as unknown quality (5) in [rankResults] unless a remote copy of the same
     *   torrent merges a quality into them via `Util.deduplicateStreams`.
     *
     * The sibling entry declares `sizeBytes` as `Long?`; `?: 0L` maps unknown size to
     * [Util.formatBytes]' own null result for non-positive input.
     *
     * Hash normalisation matters for dedupe correctness: two distinct
     * torrents whose stored `infoHash` is the same invalid placeholder
     * (e.g. `"unknown"` from a tolerant deserialiser) would previously
     * share a dedupe key and be merged into one entry, while the same
     * torrent stored as base32 locally and hex remotely would never
     * merge. Normalising through [MagnetParser.normalizeInfoHash]
     * (invalid -> null -> magnet extraction -> null) avoids both: an
     * unusable hash falls back to the URL/label dedupe keys instead of
     * colliding with other unusable hashes.
     */
    fun localToFileLinks(entries: List<LocalTorrentEntry>): List<FileLink> = entries.map { entry ->
        val normalizedHash = MagnetParser.normalizeInfoHash(entry.infoHash)
            ?: MagnetParser.normalizeInfoHash(entry.magnetUri)
        // Gate the stored magnet like the remote path: a persisted/
        // deserialized entry may carry a crafted magnetUri (intent:, control
        // chars, oversize). Keep it only when it is a real btih magnet;
        // otherwise rebuild from the validated hash, never passing raw junk.
        val safeMagnet = TorrentSiteParser.validMagnet(entry.magnetUri)
            ?: normalizedHash
                ?.let { MagnetParser.buildMagnet(it, entry.displayName, emptyList()) }
                ?.takeIf { it.isNotBlank() }
        FileLink(
            label = entry.displayName?.take(1024)?.takeIf { it.isNotBlank() }
                ?: normalizedHash
                ?: safeMagnet.orEmpty(),
            url = safeMagnet.orEmpty(),
            size = Util.formatBytes(entry.sizeBytes ?: 0L),
            sourceLabel = "Local",
            infoHash = normalizedHash,
            seeders = null,
        )
    }.filter { it.url.isNotBlank() }

    /**
     * One site's contribution: applies the per-site deadline and converts ANY failure
     * (throwing scraper, timeout) into an empty batch so one bad site never sinks the search.
     * [CancellationException] is always rethrown so structured cancellation of the caller
     * still works (`runCatching` would otherwise swallow it).
     */
    private suspend fun searchSiteOrEmpty(
        site: GenericTorrentSiteScraper,
        query: String,
        perSiteTimeoutMs: Long,
    ): List<FileLink> = try {
        if (perSiteTimeoutMs > 0L) {
            withTimeoutOrNull(perSiteTimeoutMs) { site.search(query) } ?: emptyList()
        } else {
            site.search(query)
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        emptyList()
    }

    /**
     * Aggregated torrent search. Never throws for site/local failures — every failure degrades
     * to that source contributing nothing (outer coroutine cancellation still propagates as
     * [CancellationException], per structured-concurrency convention).
     *
     * - Local: `LocalTorrentIndex.search(localEntries, query)` converted via [localToFileLinks];
     *   a local-index failure yields no local hits rather than failing the search.
     * - Remote: at most [TorrentAggregatorConfig.maxParallelSites] sites (caller order, since no
     *   priority is assumed) queried concurrently via `async`, each bounded by
     *   [TorrentAggregatorConfig.perSiteTimeoutMs] and failure-isolated by [searchSiteOrEmpty].
     * - Combined through [merge] (dedupe by infoHash via [rankResults], composite rank, cap).
     * - A blank [query] short-circuits to an empty list: `LocalTorrentIndex.search`
     *   returns every entry for a blank query (its documented contract for
     *   library listing), which would flood search results with unrelated
     *   local torrents, and remote sites would be queried with an empty string.
     */
    suspend fun searchAll(
        query: String,
        sites: List<GenericTorrentSiteScraper>,
        localEntries: List<LocalTorrentEntry>,
        config: TorrentAggregatorConfig = TorrentAggregatorConfig(),
        decodes4kMain10: Boolean = true,
    ): List<FileLink> {
        if (query.isBlank()) return emptyList()
        val localLinks: List<FileLink> = try {
            localToFileLinks(LocalTorrentIndex.search(localEntries, query))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            emptyList()
        }

        val remoteBatches: List<List<FileLink>> = coroutineScope {
            sites.take(config.maxParallelSites.coerceAtLeast(0))
                .map { site -> async { searchSiteOrEmpty(site, query, config.perSiteTimeoutMs) } }
                .awaitAll()
        }

        return merge(localLinks, remoteBatches, config, decodes4kMain10)
    }
}
