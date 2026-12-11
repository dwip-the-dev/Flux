package com.dwip.flux.data

import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import java.net.URLEncoder

/**
 * UIndex (uindex.org) — torrent listings via the site's public HTML.
 *
 * Listing pages (home category tables and `/search.php` results)
 * render one row per torrent in `table.uk-table` tables: a magnet
 * icon anchor plus the title anchor (`a.uk-link` → details page) in
 * `td.c-name`, with size / age / seeders / leechers in
 * `td.c-size` / `td.c-age` / `td.c-seed` / `td.c-leech`. That shape
 * is expressed once as the [CONFIG] selector set and parsed with
 * the shared [TorrentSiteParser]; magnets are inline in every row,
 * so the catalog id is the magnet itself and [detail] needs no
 * extra fetch. (The search endpoint sits behind a
 * Cloudflare check on some networks — challenged pages simply
 * degrade to an empty list. The homepage tables are served
 * directly and back the home row.)
 *
 * Home uses only the first homepage table ("Trending in Movies")
 * so the other category tables — including the adult one further
 * down the page — never reach the catalog.
 *
 * Only use results for content you have the right to access.
 */
object UIndexSource : Source {
    override val id = SourceId.UINDEX

    internal val CONFIG = TorrentSiteConfig(
        rowSelector = "table.uk-table tbody tr",
        titleLinkSelector = "a.uk-link",
        seedersSelector = "td.c-seed",
        leechersSelector = "td.c-leech",
        sizeSelector = "td.c-size",
        searchPath = "/search.php?search={query}",
    )

    private const val DEFAULT_BASE = "https://uindex.org"

    private val seasonEpisodeRegex = Regex("(?i)\\bS\\d{1,2}E\\d{1,2}\\b")
    private val sizeRegex = Regex("(?i)\\d+(?:\\.\\d+)?\\s*(?:TB|GB|MB|KB)(?![A-Za-z])")

    @Volatile
    private var overrideBase: String = ""

    fun setOverrideBase(url: String) {
        overrideBase = url.trim().trimEnd('/')
    }

    fun base(): String = overrideBase.ifBlank { DEFAULT_BASE }

    override suspend fun home(): List<MediaItem> {
        val doc = fetchDocument(base()) ?: return emptyList()
        return parseHomeListing(doc, base())
    }

    override suspend fun search(query: String): List<MediaItem> {
        val q = query.trim()
        if (q.isBlank()) return emptyList()
        val url = buildSearchUrl(base(), q)
        val doc = fetchDocument(url) ?: return emptyList()
        return parseListing(doc, doc.baseUri().ifBlank { url })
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

        val doc = fetchDocument(detailUrl) ?: return fallbackDetail(item)
        val magnet = parseDetailMagnet(doc)
        val synopsis = parseDetailDescription(doc) ?: item.overview
        if (magnet.isNullOrBlank()) {
            return fallbackDetail(item, synopsis)
        }
        return detailWithMagnet(item, magnet, synopsis)
    }

    private suspend fun fetchDocument(url: String): Document? {
        val page = runCatching {
            Http.get(url, referer = "${base()}/")
        }.getOrNull() ?: return null
        if (page.code !in 200..299 || page.body.isBlank() || isChallenge(page.body)) {
            return null
        }
        return Jsoup.parse(page.body, page.url.ifBlank { url })
    }

    internal fun parseListing(doc: Document, baseUrl: String): List<MediaItem> {
        val hits = TorrentSiteParser.parseSearchResults(doc, baseUrl, CONFIG)
        return hits.map { hit ->
            MediaItem(
                // Magnets are inline on every row; preferring the
                // magnet over the details URL lets detail() work
                // even where details.php is bot-checked.
                id = hit.magnetUri ?: hit.detailUrl ?: hit.title,
                title = hit.title,
                poster = null,
                source = SourceId.UINDEX,
                year = Util.yearOf(hit.title),
                quality = Util.qualityOf(hit.title),
                kind = kindOf(hit.title),
                overview = overviewOf(hit),
                rawType = "torrent",
            )
        }
    }

    /**
     * Home listing: only the first homepage table (Trending in
     * Movies). The full homepage also carries TV/anime/games/music/
     * apps/adult/other tables which must not leak into the catalog.
     */
    internal fun parseHomeListing(doc: Document, baseUrl: String): List<MediaItem> {
        val firstTable = doc.selectFirst("table.uk-table")
            ?: return parseListing(doc, baseUrl)
        val subset = Jsoup.parse("<html><body></body></html>", baseUrl)
        subset.body()?.appendChild(firstTable.clone())
        return parseListing(subset, baseUrl)
    }

    internal fun parseDetailMagnet(doc: Document): String? =
        TorrentSiteParser.parseDetailMagnet(doc, CONFIG)

    internal fun parseDetailDescription(doc: Document): String? {
        val selectors = listOf(
            "#description",
            ".description",
            ".uk-desc",
            ".details-description",
        )
        for (selector in selectors) {
            val text = runCatching { doc.selectFirst(selector)?.text() }.getOrNull()
                ?.trim().orEmpty()
            if (text.isNotBlank()) return text.take(2000)
        }
        return null
    }

    internal fun buildSearchUrl(base: String, query: String): String =
        "${normalizedBase(base)}/search.php?search=${encode(query.trim())}"

    internal fun normalizedBase(raw: String): String = raw.trim().trimEnd('/')

    internal fun isChallenge(body: String): Boolean {
        if (body.isBlank()) return false
        val lower = body.lowercase()
        return "<title>just a moment" in lower ||
            "attention required! | cloudflare" in lower
    }

    private fun detailWithMagnet(item: MediaItem, magnet: String, synopsis: String?): MediaDetail {
        val enriched = item.copy(
            source = SourceId.UINDEX,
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
            files = listOfNotNull(hit.toFileLink("UIndex")),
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

    private fun encode(value: String): String =
        URLEncoder.encode(value, "UTF-8").replace("+", "%20")
}
