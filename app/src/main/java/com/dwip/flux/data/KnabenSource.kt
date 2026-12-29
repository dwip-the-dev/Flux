package com.dwip.flux.data

import org.json.JSONObject
import java.net.URLEncoder

/**
 * Knaben — meta torrent search via the public Knaben API v2
 * (`https://api.knaben.org/v2/search` and `/v2/browse`).
 *
 * Knaben aggregates many trackers/indexers (The Pirate Bay, 1337x,
 * YTS, Nyaa.si, rutracker, …) into one index; every hit carries its
 * title, size, seed/peer counts, category, origin tracker and a
 * ready magnet URL. Hits map onto catalog [MediaItem]s whose id is
 * the magnet (so [detail] needs no extra fetch), and detail returns
 * a torrent [FileLink] (`directUrl == null`) for the existing
 * torrent/debrid resolver pipeline.
 *
 * API docs: https://knaben.org/api/v2/ — search is ordered by
 * seeders here; browse with category 3000000 backs the home row
 * (latest Movies). Adult/unsafe flags are never sent, so results
 * exclude Knaben's xxx/unsafe tiers by default.
 *
 * Only use results for content you have the right to access.
 */
object KnabenSource : Source {
    override val id = SourceId.KNABEN

    private const val DEFAULT_BASE = "https://api.knaben.org"
    private const val HOME_SIZE = 20
    private const val SEARCH_SIZE = 40
    private const val CATEGORY_MOVIES = 3000000

    private val seasonEpisodeRegex = Regex("(?i)\\bS\\d{1,2}E\\d{1,2}\\b")
    private val btihRegex = Regex("(?i)(xt=urn:btih:)([a-z0-9]{32,40})")
    private val sizeRegex = Regex("(?i)\\d{1,12}(?:\\.\\d{1,9})?\\s*(?:TB|GB|MB|KB)(?![A-Za-z])")
    private val tvCategoryRegex = Regex("(?i)\\btv\\b")
    private val whitespaceRegex = Regex("\\s+")
    // Digit run capped + overview capped at the call site: the old
    // `([0-9][0-9,]*)\s*seeds` is quadratic on a long digit/comma run
    // with no "seeds" after it (measured >8s at 20k digits).
    private val seedsCountRegex = Regex("(?i)([0-9][0-9,]{0,18})\\s*seeds")
    // "leeches" and "leechers" both occur (our own overview writer emits
    // "leechers"); matching only one silently dropped the other form.
    private val leechesCountRegex = Regex("(?i)([0-9][0-9,]{0,18})\\s*leech(?:er)?e?s")
    private const val MAX_HITS = 1000
    private const val MAX_OVERVIEW_SCAN_CHARS = 4096

    @Volatile
    private var overrideBase: String = ""

    fun setOverrideBase(url: String) {
        overrideBase = url.trim().trimEnd('/')
    }

    fun base(): String = overrideBase.ifBlank { DEFAULT_BASE }

    override suspend fun home(): List<MediaItem> =
        fetchHits(buildBrowseUrl(base(), HOME_SIZE, CATEGORY_MOVIES))

    override suspend fun search(query: String): List<MediaItem> {
        val q = query.trim()
        if (q.isBlank()) return emptyList()
        return fetchHits(buildSearchUrl(base(), q, SEARCH_SIZE))
    }

    /** Direct torrent [FileLink]s for [query] (for stream aggregators). */
    suspend fun searchTorrentFiles(query: String): List<FileLink> {
        val q = query.trim()
        if (q.isBlank()) return emptyList()
        val page = runCatching {
            Http.get(buildSearchUrl(base(), q, SEARCH_SIZE), acceptJson = true)
        }.getOrNull() ?: return emptyList()
        if (page.code !in 200..299 || page.body.isBlank() || isChallenge(page.body)) return emptyList()
        return parseTorrentFilesJson(page.body)
    }

    internal fun parseTorrentFilesJson(json: String): List<FileLink> {
        val hits = runCatching { JSONObject(json).optJSONArray("hits") }.getOrNull()
            ?: return emptyList()
        return buildList {
            for (i in 0 until minOf(hits.length(), MAX_HITS)) {
                val hit = hits.optJSONObject(i) ?: continue
                val title = scalarField(hit, "title") ?: continue
                val magnet = scalarField(hit, "magnetUrl")?.let { normalizeMagnet(it) }
                val hash = scalarField(hit, "hash")?.lowercase()
                if (magnet.isNullOrBlank() && hash.isNullOrBlank()) continue
                val sizeBytes = longField(hit, "bytes")
                val fileHit = TorrentSearchHit(
                    title = title,
                    detailUrl = null,
                    magnetUri = magnet,
                    infoHash = hash ?: magnet?.let { Util.extractInfoHash(it) },
                    seeders = intField(hit, "liveSeeders") ?: intField(hit, "seeders"),
                    leechers = intField(hit, "livePeers") ?: intField(hit, "peers"),
                    sizeBytes = sizeBytes,
                    sizeLabel = sizeBytes?.let { Util.formatBytes(it) },
                )
                fileHit.toFileLink("Knaben")?.let { add(it) }
            }
        }
    }

    override suspend fun detail(item: MediaItem): MediaDetail {
        val magnet = magnetForItem(item) ?: return fallbackDetail(item)
        return detailWithMagnet(item, magnet)
    }

    private suspend fun fetchHits(url: String): List<MediaItem> {
        val page = runCatching { Http.get(url, acceptJson = true) }.getOrNull()
            ?: return emptyList()
        if (page.code !in 200..299 || page.body.isBlank() || isChallenge(page.body)) {
            return emptyList()
        }
        return parseHitsJson(page.body)
    }

    internal fun buildSearchUrl(base: String, query: String, size: Int = SEARCH_SIZE, from: Int = 0): String =
        "${normalizedBase(base)}/v2/search?q=${encode(query.trim())}" +
            "&o=seeders&d=desc&s=${size.coerceIn(1, 100)}&f=${from.coerceAtLeast(0)}"

    internal fun buildBrowseUrl(
        base: String,
        size: Int = HOME_SIZE,
        categoryId: Int? = null,
        from: Int = 0,
    ): String {
        val params = mutableListOf(
            "s=${size.coerceIn(1, 100)}",
            "f=${from.coerceAtLeast(0)}",
        )
        categoryId?.let { params += "c=$it" }
        return "${normalizedBase(base)}/v2/browse?" + params.joinToString("&")
    }

    internal fun normalizedBase(raw: String): String = raw.trim().trimEnd('/')

    internal fun isChallenge(body: String): Boolean {
        if (body.isBlank()) return false
        // Case-insensitive contains: no lowercase copy of an 8MB body.
        return body.contains("<title>just a moment", ignoreCase = true) ||
            body.contains("attention required! | cloudflare", ignoreCase = true)
    }

    internal fun parseHitsJson(json: String): List<MediaItem> {
        val hits = runCatching { JSONObject(json).optJSONArray("hits") }.getOrNull()
            ?: return emptyList()
        val out = mutableListOf<MediaItem>()
        for (i in 0 until minOf(hits.length(), MAX_HITS)) {
            val hit = hits.optJSONObject(i) ?: continue
            toMediaItem(hit)?.let { out += it }
        }
        return out
    }

    /**
     * Canonicalizes a magnet's info-hash to lowercase (Knaben serves
     * mixed-case hashes depending on the origin tracker; hex btih is
     * case-insensitive, but one canonical form keeps ids/dedupe stable).
     * Trackers and other parameters are preserved untouched.
     */
    internal fun normalizeMagnet(magnet: String): String =
        btihRegex.replace(magnet) { m -> m.groupValues[1] + m.groupValues[2].lowercase() }

    /**
     * The magnet [detail] would use for [item]: its id when it already
     * is a magnet URI, else a magnet built from a bare info-hash id,
     * else null (nothing playable to offer).
     */
    internal fun magnetForItem(item: MediaItem): String? {
        val ref = item.id.trim()
        if (ref.startsWith("magnet:", ignoreCase = true)) return normalizeMagnet(ref)
        val hash = Util.extractInfoHash(ref) ?: return null
        if (ref.length != hash.length) return null
        return Util.buildMagnetUri(hash, item.title)
    }

    private fun toMediaItem(hit: JSONObject): MediaItem? {
        val title = scalarField(hit, "title") ?: scalarField(hit, "hash")
            ?: scalarField(hit, "id") ?: return null
        val magnet = scalarField(hit, "magnetUrl")?.let { normalizeMagnet(it) }
        val hash = scalarField(hit, "hash")?.lowercase()
        val ref = magnet ?: hash ?: scalarField(hit, "id") ?: return null

        val bytes = longField(hit, "bytes")
        val sizeLabel = bytes?.let { Util.formatBytes(it) }
        val seeds = intField(hit, "liveSeeders") ?: intField(hit, "seeders")
        val leechers = intField(hit, "livePeers") ?: intField(hit, "peers")
        val category = scalarField(hit, "category")
        val tracker = scalarField(hit, "tracker")

        val overview = buildList {
            sizeLabel?.takeIf { it.isNotBlank() }?.let { add(it) }
            seeds?.let { add("$it seeds") }
            leechers?.let { add("$it leechers") }
            tracker?.takeIf { it.isNotBlank() }?.let { add(it) }
        }.joinToString(" · ").takeIf { it.isNotBlank() }

        return MediaItem(
            id = ref,
            title = title,
            poster = null,
            source = SourceId.KNABEN,
            year = Util.yearOf(title) ?: dateYear(hit),
            quality = Util.qualityOf(title),
            kind = kindOf(title, category),
            genres = category?.split("/")?.map { it.trim() }?.filter { it.isNotBlank() }
                ?: emptyList(),
            overview = overview,
            rawType = "torrent",
        )
    }

    private fun detailWithMagnet(item: MediaItem, magnet: String): MediaDetail {
        val enriched = item.copy(
            source = SourceId.KNABEN,
            year = item.year ?: Util.yearOf(item.title),
            quality = item.quality ?: Util.qualityOf(item.title),
        )
        val hit = TorrentSearchHit(
            title = item.title,
            detailUrl = null,
            magnetUri = magnet,
            infoHash = Util.extractInfoHash(magnet),
            seeders = countFromOverview(item.overview, "seeds"),
            leechers = countFromOverview(item.overview, "leeches"),
            sizeBytes = TorrentSiteParser.parseSizeBytes(item.overview?.take(MAX_OVERVIEW_SCAN_CHARS)),
            sizeLabel = sizeLabelFromOverview(item.overview),
        )
        return MediaDetail(
            item = enriched,
            synopsis = item.overview,
            backdrop = enriched.backdrop ?: enriched.poster,
            files = listOfNotNull(hit.toFileLink("Knaben")),
        )
    }

    private fun fallbackDetail(item: MediaItem): MediaDetail = MediaDetail(
        item = item,
        synopsis = item.overview,
        backdrop = item.backdrop ?: item.poster,
        files = emptyList(),
    )

    private fun kindOf(title: String, category: String?): MediaKind = when {
        seasonEpisodeRegex.containsMatchIn(title) -> MediaKind.SERIES
        category != null && tvCategoryRegex.containsMatchIn(category) -> MediaKind.SERIES
        category != null && category.contains("movie", ignoreCase = true) -> MediaKind.MOVIE
        else -> MediaKind.UNKNOWN
    }

    private fun dateYear(hit: JSONObject): String? {
        val date = scalarField(hit, "date") ?: return null
        val year = date.take(4)
        return year.takeIf { it.length == 4 && it.all { c -> c.isDigit() } }
    }

    private fun countFromOverview(overview: String?, label: String): Int? {
        if (overview.isNullOrBlank()) return null
        val regex = if (label == "seeds") seedsCountRegex else leechesCountRegex
        val match = regex.find(overview.take(MAX_OVERVIEW_SCAN_CHARS)) ?: return null
        return match.groupValues[1].replace(",", "").toIntOrNull()
    }

    private fun sizeLabelFromOverview(overview: String?): String? {
        if (overview.isNullOrBlank()) return null
        return sizeRegex.find(overview.take(MAX_OVERVIEW_SCAN_CHARS))
            ?.value?.replace(whitespaceRegex, " ")?.trim()
    }

    private fun scalarField(obj: JSONObject, key: String): String? =
        obj.optString(key).takeIf { it.isNotBlank() && it != "null" }

    // optTolerantLong, not raw optLong: Android org.json does not coerce
    // numeric strings (desktop test json does, masking this on-device), so
    // string-encoded counts/sizes would silently fall back to the default.
    private fun intField(obj: JSONObject, key: String): Int? {
        if (!obj.has(key) || obj.isNull(key)) return null
        val v = obj.optTolerantLong(key, -1L)
        return if (v in 0L..Int.MAX_VALUE.toLong()) v.toInt() else null
    }

    private fun longField(obj: JSONObject, key: String): Long? {
        if (!obj.has(key) || obj.isNull(key)) return null
        val v = obj.optTolerantLong(key, 0L)
        return v.takeIf { it > 0L }
    }

    // URLEncoder is form-encoding (space='+'); keep spaces as %20 for
    // consistency with the other sources.
    private fun encode(value: String): String =
        URLEncoder.encode(value, "UTF-8").replace("+", "%20")
}
