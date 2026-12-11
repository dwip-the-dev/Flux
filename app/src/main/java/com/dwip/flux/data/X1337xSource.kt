package com.dwip.flux.data

import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import java.net.URLEncoder

/**
 * 1337x — torrent index listings via the site's public HTML pages.
 *
 * Search and category pages render one table row per torrent
 * (`table.table-list tbody tr`, cells `coll-name` / `coll-2.seeds` /
 * `coll-3.leeches` / `coll-4.size`), and a torrent page carries the
 * magnet in its first magnet anchor. That shape is expressed once as
 * the [CONFIG] selector set and parsed with the shared, unit-tested
 * [TorrentSiteParser]; this object is only the network shell plus the
 * mapping onto [MediaItem] / [MediaDetail]. Magnet results are
 * returned as torrent [FileLink]s (`directUrl == null`) so they flow
 * through the existing torrent/debrid resolver pipeline.
 *
 * The site is reached through whichever mirror answers first (see
 * [MIRRORS]); a user-supplied override (Settings / prefs) always wins.
 * If a mirror answers with a bot-check page, the listing is treated
 * as empty rather than trying to circumvent the check.
 *
 * Only use results for content you have the right to access.
 */
object X1337xSource : Source {
    override val id = SourceId.X1337X

    internal val CONFIG = TorrentSiteConfig(
        rowSelector = "table.table-list tbody tr",
        titleLinkSelector = "td.coll-name a",
        seedersSelector = "td.coll-2.seeds",
        leechersSelector = "td.coll-3.leeches",
        sizeSelector = "td.coll-4.size",
        searchPath = "/search/{query}/1/",
    )

    // NOTE: 1337x.mx is a parked domain (JS placeholder, 404s on real
    // paths) — do not add it back. looksLikeSite() guards the cache
    // against any other dead/parked mirror answering 200.
    // x1337x.ws/.eu/.cc behave identically to .to/.st (same backend
    // behind Cloudflare); they are tried only if earlier mirrors are
    // challenged/unreachable on the device's network. x1337x.se does
    // not resolve and is intentionally not listed.
    private val MIRRORS = listOf(
        "https://1337x.to",
        "https://1337x.st",
        "https://x1337x.ws",
        "https://x1337x.eu",
        "https://x1337x.cc",
    )

    private val seasonEpisodeRegex = Regex("(?i)\\bS\\d{1,2}E\\d{1,2}\\b")
    private val sizeRegex = Regex("(?i)\\d+(?:\\.\\d+)?\\s*(?:TB|GB|MB|KB)(?![A-Za-z])")

    @Volatile
    private var overrideBase: String = ""

    @Volatile
    private var cachedBase: String? = null

    fun setOverrideBase(url: String) {
        overrideBase = url.trim().trimEnd('/')
        cachedBase = null
    }

    fun clearCache() {
        cachedBase = null
    }

    suspend fun base(): String {
        if (overrideBase.isNotBlank()) return overrideBase
        cachedBase?.let { return it }

        for (candidate in MIRRORS) {
            val page = runCatching { Http.get(candidate) }.getOrNull() ?: continue
            if (page.code in 200..399 && page.body.isNotBlank() && !isChallenge(page.body) && looksLikeSite(page.body)) {
                val resolved = page.url.trimEnd('/').ifBlank { candidate }
                cachedBase = resolved
                return resolved
            }
        }

        cachedBase = MIRRORS.first()
        return cachedBase!!
    }

    /** The shared generic scraper bound to the currently resolved 1337x mirror. */
    suspend fun torrentScraper(): GenericTorrentSiteScraper =
        GenericTorrentSiteScraper(base(), CONFIG, "1337x")

    /**
     * Magnet [FileLink]s for [query] straight from the generic torrent
     * pipeline (list rows enriched with detail-page magnets by
     * [GenericTorrentSiteScraper]), for callers that want streams
     * rather than catalog items.
     */
    suspend fun searchTorrentFiles(query: String): List<FileLink> {
        if (query.isBlank()) return emptyList()
        return torrentScraper().search(query)
    }

    override suspend fun home(): List<MediaItem> =
        fetchListing(buildCategoryUrl(base(), "Movies", 1))

    override suspend fun search(query: String): List<MediaItem> {
        val q = query.trim()
        if (q.isBlank()) return emptyList()
        return fetchListing(buildSearchUrl(base(), q, 1))
    }

    override suspend fun detail(item: MediaItem): MediaDetail {
        val magnetFromId = item.id.trim()
            .takeIf { it.startsWith("magnet:", ignoreCase = true) }
        if (magnetFromId != null) {
            return detailWithMagnet(item, magnetFromId, item.overview)
        }

        val detailUrl = item.id.trim().takeIf {
            it.startsWith("http://", ignoreCase = true) ||
                it.startsWith("https://", ignoreCase = true)
        } ?: return fallbackDetail(item)

        val page = runCatching { Http.get(detailUrl, referer = "${base()}/") }.getOrNull()
            ?: return fallbackDetail(item)
        if (page.code !in 200..299 || page.body.isBlank() || isChallenge(page.body)) {
            return fallbackDetail(item)
        }

        val doc = Jsoup.parse(page.body, page.url.ifBlank { detailUrl })
        val magnet = parseDetailMagnet(doc)
        val synopsis = parseDetailDescription(doc) ?: item.overview
        if (magnet.isNullOrBlank()) {
            return fallbackDetail(item, synopsis)
        }
        return detailWithMagnet(item, magnet, synopsis)
    }

    private suspend fun fetchListing(url: String): List<MediaItem> {
        val page = runCatching { Http.get(url, referer = "${base()}/") }.getOrNull()
            ?: return emptyList()
        if (page.code !in 200..299 || page.body.isBlank() || isChallenge(page.body)) {
            return emptyList()
        }
        val effective = page.url.ifBlank { url }
        val doc = Jsoup.parse(page.body, effective)
        return parseListing(doc, effective)
    }

    internal fun parseListing(doc: Document, baseUrl: String): List<MediaItem> {
        val hits = TorrentSiteParser.parseSearchResults(doc, baseUrl, CONFIG)
        return hits.map { hit ->
            MediaItem(
                id = hit.detailUrl ?: hit.magnetUri ?: hit.title,
                title = hit.title,
                poster = null,
                source = SourceId.X1337X,
                year = Util.yearOf(hit.title),
                quality = Util.qualityOf(hit.title),
                kind = kindOf(hit.title),
                overview = overviewOf(hit),
                rawType = "torrent",
            )
        }
    }

    internal fun parseDetailMagnet(doc: Document): String? =
        TorrentSiteParser.parseDetailMagnet(doc, CONFIG)

    internal fun parseDetailDescription(doc: Document): String? {
        val selectors = listOf(
            "#description",
            ".box-info .description",
            ".description",
        )
        for (selector in selectors) {
            val text = runCatching { doc.selectFirst(selector)?.text() }.getOrNull()
                ?.trim().orEmpty()
            if (text.isNotBlank()) return text.take(2000)
        }
        val info = runCatching { doc.select(".box-info li").eachText() }
            .getOrDefault(emptyList())
            .map { it.trim() }
            .filter { it.isNotBlank() }
        return info.joinToString(" · ").takeIf { it.isNotBlank() }?.take(2000)
    }

    internal fun buildSearchUrl(base: String, query: String, page: Int = 1): String =
        "${normalizedBase(base)}/search/${encode(query.trim())}/${page.coerceAtLeast(1)}/"

    internal fun buildCategoryUrl(base: String, category: String, page: Int = 1): String =
        "${normalizedBase(base)}/cat/${encode(category.trim())}/${page.coerceAtLeast(1)}/"

    internal fun normalizedBase(raw: String): String = raw.trim().trimEnd('/')

    // Narrow on purpose (mirrors Hdhub4uSource.isCloudflareChallenge):
    // legitimate Cloudflare-fronted pages embed challenge-platform /
    // Turnstile scripts, so substring-matching those false-positives.
    // A real interstitial is identified by its <title>.
    internal fun isChallenge(body: String): Boolean {
        if (body.isBlank()) return false
        val lower = body.lowercase()
        return "<title>just a moment" in lower ||
            "attention required! | cloudflare" in lower
    }

    internal fun looksLikeSite(body: String): Boolean {
        if (body.isBlank()) return false
        val lower = body.lowercase()
        return "/torrent/" in lower || "table-list" in lower
    }

    private fun detailWithMagnet(item: MediaItem, magnet: String, synopsis: String?): MediaDetail {
        val enriched = item.copy(
            source = SourceId.X1337X,
            year = item.year ?: Util.yearOf(item.title),
            quality = item.quality ?: Util.qualityOf(item.title),
            overview = synopsis ?: item.overview,
        )
        val hit = TorrentSearchHit(
            title = item.title,
            detailUrl = item.id.trim().takeIf {
                it.startsWith("http://", ignoreCase = true) ||
                    it.startsWith("https://", ignoreCase = true)
            },
            magnetUri = magnet,
            infoHash = Util.extractInfoHash(magnet),
            seeders = countFromOverview(item.overview, "seeds"),
            leechers = countFromOverview(item.overview, "leeches"),
            sizeBytes = TorrentSiteParser.parseSizeBytes(item.overview),
            sizeLabel = sizeLabelFromOverview(item.overview),
        )
        return MediaDetail(
            item = enriched,
            synopsis = synopsis ?: item.overview,
            backdrop = enriched.backdrop ?: enriched.poster,
            files = listOfNotNull(hit.toFileLink("1337x")),
        )
    }

    private fun fallbackDetail(item: MediaItem, synopsis: String? = item.overview): MediaDetail =
        MediaDetail(
            item = item,
            synopsis = synopsis,
            backdrop = item.backdrop ?: item.poster,
            files = emptyList(),
        )

    private fun overviewOf(hit: TorrentSearchHit): String? = buildList {
        hit.sizeLabel?.takeIf { it.isNotBlank() }?.let { add(it) }
        hit.seeders?.let { add("$it seeds") }
        hit.leechers?.let { add("$it leechers") }
    }.joinToString(" · ").takeIf { it.isNotBlank() }

    private fun countFromOverview(overview: String?, label: String): Int? {
        if (overview.isNullOrBlank()) return null
        val match = Regex("(?i)([0-9][0-9,]*)\\s*$label").find(overview) ?: return null
        return match.groupValues[1].replace(",", "").toIntOrNull()
    }

    private fun sizeLabelFromOverview(overview: String?): String? {
        if (overview.isNullOrBlank()) return null
        return sizeRegex.find(overview)?.value?.replace(Regex("\\s+"), " ")?.trim()
    }

    private fun kindOf(title: String): MediaKind =
        if (seasonEpisodeRegex.containsMatchIn(title)) MediaKind.SERIES else MediaKind.UNKNOWN

    // URLEncoder is form-encoding (space='+'); path segments need %20. It
    // also encodes '/', so a query can never smuggle extra path segments.
    private fun encode(value: String): String =
        URLEncoder.encode(value, "UTF-8").replace("+", "%20")
}
