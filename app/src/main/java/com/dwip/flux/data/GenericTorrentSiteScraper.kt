package com.dwip.flux.data

import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.net.URI
import java.net.URLEncoder

/**
 * Selector configuration for one user-supplied torrent-index site.
 *
 * No site domain and no site-specific selector is baked into this file:
 * the caller supplies the base URL plus whichever of these generic
 * patterns the target site needs. Every nullable selector falls back to
 * a documented generic heuristic (see [TorrentSiteParser]).
 *
 * - [rowSelector]: one element per result on a search page. The default
 *   covers the two shapes index pages commonly share — table bodies and
 *   class-named result rows.
 * - [titleLinkSelector]: anchor inside a row carrying the result title
 *   and detail link, relative to the row. Null means "first non-magnet
 *   `a[href]` in the row".
 * - [magnetLinkSelector]: anchor on the DETAIL page carrying the magnet.
 *   Null means "first `a[href^=magnet:]` on the detail page".
 * - [seedersSelector] / [leechersSelector]: element inside a row whose
 *   text parses to an integer count. Null means keyword heuristics.
 * - [sizeSelector]: element inside a row whose text holds the size.
 *   Null means "first size token in the row text".
 * - [searchPath]: search route appended to the trimmed base URL. The
 *   `{query}` placeholder is replaced with the URL-encoded query.
 */
data class TorrentSiteConfig(
    val rowSelector: String = "table tbody tr, .torrent-row, .result-row",
    val titleLinkSelector: String? = null,
    val magnetLinkSelector: String? = null,
    val seedersSelector: String? = null,
    val leechersSelector: String? = null,
    val sizeSelector: String? = null,
    val searchPath: String = "/search/{query}/1/",
)

/**
 * One parsed search result row.
 *
 * [detailUrl] is the absolute detail-page link when the row carries one
 * (null for magnet-only rows). [sizeBytes] is the numeric companion of
 * [sizeLabel], parsed by [TorrentSiteParser.parseSizeBytes] for sorting;
 * it is null whenever [sizeLabel] has no TB/GB/MB/KB token.
 */
data class TorrentSearchHit(
    val title: String,
    val detailUrl: String?,
    val magnetUri: String?,
    val infoHash: String?,
    val seeders: Int?,
    val leechers: Int?,
    val sizeBytes: Long?,
    val sizeLabel: String?,
) {
    /**
     * Maps this hit onto a playable torrent [FileLink], or null when the
     * hit carries neither a magnet URI nor an info hash (nothing the
     * torrent/debrid pipeline could resolve).
     *
     * - label is exactly [title]; seeder/leecher counts ride in their own
     *   fields instead of being baked into the label text.
     * - url is the raw magnet when present, else a magnet built from the
     *   info hash via [Util.buildMagnetUri] (title as display name).
     * - infoHash is extracted from the magnet when the field is missing.
     * - host carries [sourceLabel] verbatim (documented: a torrent
     *   FileLink is identified by its info hash, not by a URL host, and
     *   the resolver ignores the host for magnet links); the
     *   [FileLink.sourceLabel] field is set to the same value for
     *   display/grouping.
     * - directUrl stays null: a magnet/info-hash link must go through
     *   the torrent/debrid resolver, never direct playback.
     */
    fun toFileLink(sourceLabel: String): FileLink? {
        val magnet = magnetUri?.trim()
            ?.takeIf { it.startsWith("magnet:", ignoreCase = true) }
        val hash = (magnet?.let { Util.extractInfoHash(it) }
            ?: infoHash?.trim()?.takeIf { it.isNotBlank() }?.lowercase())
        if (magnet.isNullOrBlank() && hash.isNullOrBlank()) return null
        val url = magnet ?: Util.buildMagnetUri(hash.orEmpty(), title)
        return FileLink(
            label = title,
            url = url,
            size = sizeLabel,
            quality = Util.qualityOf(title),
            host = sourceLabel,
            sourceLabel = sourceLabel,
            likelyHevc10Bit = Util.isLikelyHevc10Bit(title),
            directUrl = null,
            infoHash = hash,
            seeders = seeders,
            leechers = leechers,
        )
    }
}

/**
 * Pure Jsoup parsers for [TorrentSiteConfig]-driven index pages.
 *
 * These functions take an already-parsed [Document] and perform no
 * network or Android work, so they are unit-testable on the JVM.
 * [GenericTorrentSiteScraper] is the thin network shell around them.
 *
 * Row parsing rules ([parseSearchResults]), per element matching
 * [TorrentSiteConfig.rowSelector]:
 * 1. Magnet: the first descendant anchor whose raw href starts with
 *    `magnet:` (case-insensitive) is the inline magnet; its info hash
 *    comes from [Util.extractInfoHash]. The row itself counts when the
 *    row element is an anchor.
 * 2. Title anchor: [TorrentSiteConfig.titleLinkSelector] when set
 *    (the element itself when it is an anchor, else its first
 *    non-magnet descendant anchor), else the first anchor whose href
 *    is a usable page link (non-blank, not a magnet, not a
 *    fragment/`javascript:`/`mailto:`/`tel:`/`data:` href). If only a
 *    magnet anchor exists it is used as the anchor so its text remains
 *    available as a title fallback.
 * 3. Title: the anchor's text, then the configured title element's
 *    text, then the first row heading (`h1`-`h6`) text, then the
 *    anchor image's `alt`. When the chosen anchor is itself the magnet
 *    anchor, the heading is preferred over its (usually generic icon)
 *    text. Whitespace is collapsed via [Util.cleanTitle].
 * 4. Detail URL: the anchor href resolved to an absolute http(s) URL
 *    against the document base / [baseUrl]; fragment and non-http
 *    hrefs yield null.
 * 5. Rows are skipped when no title can be resolved, when the row has
 *    neither an anchor nor an inline magnet, or when it ends up with
 *    neither a detail URL nor a magnet (nothing playable).
 *
 * Seed/leecher counts ([parseCount] rules):
 * 1. Configured selector: the first integer token in that element's
 *    text (commas stripped, so `1,234` parses to 1234; `0` is a valid
 *    count). A configured selector that matches nothing, or whose text
 *    has no integer, falls through to the heuristics below.
 * 2. Class/id heuristic: the first descendant (document order) whose
 *    class or id contains `seed` (resp. `leech`, case-insensitive —
 *    covering `seed`, `seeds`, `seeders`, `leechers`, …) contributes
 *    its first integer token.
 * 3. Keyword heuristic: descendants whose text contains the keyword,
 *    most specific (shortest text) first, then the whole row text.
 *    The integer adjacent to the keyword wins — forward first
 *    (`seeders: 42`), then backward (`42 seeders`) — with at most 15
 *    non-digit characters between keyword and number. Anchoring the
 *    number to the keyword (instead of taking the row's first integer)
 *    keeps years/qualities/sizes earlier in the row out of the count.
 * Counts are plain integers; compact forms such as `1.2K` are not
 * expanded. Rows whose counts sit in bare unlabeled columns need
 * explicit selectors — there is no safe way to tell seed from leecher
 * columns by position alone across arbitrary themes.
 */
object TorrentSiteParser {

    private val sizeRegex = Regex("(?i)(\\d+(?:\\.\\d+)?)\\s*(TB|GB|MB|KB)(?![A-Za-z])")
    private val intRegex = Regex("\\d[\\d,]*")
    private val whitespaceRegex = Regex("\\s+")

    fun parseSearchResults(
        doc: Document,
        baseUrl: String,
        config: TorrentSiteConfig,
    ): List<TorrentSearchHit> {
        if (config.rowSelector.isBlank()) return emptyList()
        val rows = runCatching { doc.select(config.rowSelector) }.getOrNull() ?: return emptyList()
        val hits = mutableListOf<TorrentSearchHit>()

        for (row in rows) {
            val magnetUri = anchorsOf(row).firstNotNullOfOrNull { validMagnet(it.attr("href")) }

            val configuredEl = config.titleLinkSelector
                ?.takeIf { it.isNotBlank() }
                ?.let { selectFirstInclusive(row, it) }
            val anchor = anchoredElement(configuredEl)
                ?: firstDetailAnchor(row)
                ?: anchorsOf(row).firstOrNull()

            val headingText = row.selectFirst("h1, h2, h3, h4, h5, h6")?.text()
                ?.let { Util.cleanTitle(it) }?.takeIf { it.isNotBlank() }
            val anchorText = anchor?.text()
                ?.let { Util.cleanTitle(it) }?.takeIf { it.isNotBlank() }
            val configuredText = if (configuredEl != null && configuredEl !== anchor) {
                configuredEl.text().let { Util.cleanTitle(it) }.takeIf { it.isNotBlank() }
            } else {
                null
            }
            val imgAlt = anchor?.selectFirst("img")?.attr("alt")
                ?.let { Util.cleanTitle(it) }?.takeIf { it.isNotBlank() }
            val anchorIsMagnet = anchor?.attr("href")?.trim()
                ?.startsWith("magnet:", ignoreCase = true) == true
            val title = if (anchorIsMagnet) {
                headingText ?: configuredText ?: anchorText ?: imgAlt
            } else {
                anchorText ?: configuredText ?: headingText ?: imgAlt
            } ?: continue

            val detailUrl = anchor?.let { resolveDetailUrl(it, baseUrl) }

            // Junk rows: no anchor and no magnet, or nothing playable.
            if (anchor == null && magnetUri.isNullOrBlank()) continue
            if (detailUrl.isNullOrBlank() && magnetUri.isNullOrBlank()) continue

            val sizeLabel = resolveSizeLabel(row, config)
            hits += TorrentSearchHit(
                title = title,
                detailUrl = detailUrl,
                magnetUri = magnetUri,
                infoHash = magnetUri?.let { Util.extractInfoHash(it) },
                seeders = parseCount(row, config.seedersSelector, seeders = true),
                leechers = parseCount(row, config.leechersSelector, seeders = false),
                sizeBytes = parseSizeBytes(sizeLabel),
                sizeLabel = sizeLabel,
            )
        }

        return hits
    }

    /**
     * The magnet href on a detail page, taken from the raw `href`
     * attribute (never absUrl-resolved, so `magnet:` URIs stay intact).
     *
     * When [TorrentSiteConfig.magnetLinkSelector] is configured, only
     * that element is consulted: the element itself when it is an
     * anchor, else the first magnet anchor inside it. A configured
     * element whose href is not a magnet yields null rather than
     * falling back to some unrelated magnet elsewhere on the page.
     * Unconfigured, the first `a[href^=magnet:]` in the document wins
     * (matched case-insensitively, a superset of the CSS form).
     * Anything not starting with `magnet:` is rejected.
     */
    fun parseDetailMagnet(doc: Document, config: TorrentSiteConfig): String? {
        val selector = config.magnetLinkSelector?.trim()?.takeIf { it.isNotEmpty() }
        if (selector != null) {
            val el = runCatching { doc.selectFirst(selector) }.getOrNull() ?: return null
            if (el.tagName().equals("a", ignoreCase = true)) {
                return validMagnet(el.attr("href"))
            }
            return el.select("a[href]").firstNotNullOfOrNull { validMagnet(it.attr("href")) }
        }
        return doc.select("a[href]").firstNotNullOfOrNull { validMagnet(it.attr("href")) }
    }

    /**
     * Parses a display size (`1.4 GB`, `700 MB`, `2 TB`, `512 KB`,
     * also `1.4GB` / `700 mb` / embedded in surrounding text) to bytes,
     * 1024-based. Returns null for null/blank input and for text with
     * no number+TB/GB/MB/KB token. Truncates fractional bytes, matching
     * [Util.sizeToBytes].
     */
    internal fun parseSizeBytes(text: String?): Long? {
        if (text.isNullOrBlank()) return null
        val m = sizeRegex.find(text) ?: return null
        val value = m.groupValues[1].toDoubleOrNull() ?: return null
        val multiplier = when (m.groupValues[2].uppercase()) {
            "TB" -> 1024.0 * 1024 * 1024 * 1024
            "GB" -> 1024.0 * 1024 * 1024
            "MB" -> 1024.0 * 1024
            else -> 1024.0
        }
        return (value * multiplier).toLong()
    }

    // -- counts ------------------------------------------------------------

    private fun parseCount(row: Element, selector: String?, seeders: Boolean): Int? {
        val keyword = if (seeders) "seed" else "leech"

        val configured = selector?.takeIf { it.isNotBlank() }?.let { selectFirstInclusive(row, it) }
        if (configured != null) {
            parseFirstInt(configured.text())?.let { return it }
        }

        // Class/id heuristic: the element carrying the count usually
        // names its role in a class such as "seeders" or an id. Most
        // specific (shortest-text) element first, like the keyword
        // heuristic below: document order visits ancestors before their
        // children, so a wrapper naming both roles (class "seed-leech"
        // around separate seed/leech spans) would otherwise hand the
        // seeders' first integer to the leechers count too.
        val classCandidates = row.getAllElements()
            .filter { it !== row && keyword in (it.className() + " " + it.id()).lowercase() }
            .sortedBy { it.text().length }
        for (el in classCandidates) {
            parseFirstInt(el.text())?.let { return it }
        }

        // Keyword-adjacent heuristic, most specific element first so a
        // leaf cell beats an ancestor that merely contains its text.
        val candidates = row.getAllElements()
            .filter { it !== row && keyword in it.text().lowercase() }
            .sortedBy { it.text().length }
        for (el in candidates) {
            keywordAdjacentInt(el.text(), keyword)?.let { return it }
        }
        return keywordAdjacentInt(row.text(), keyword)
    }

    private fun parseFirstInt(text: String?): Int? {
        if (text.isNullOrBlank()) return null
        return intRegex.find(text)?.value?.replace(",", "")?.toIntOrNull()
    }

    private fun keywordAdjacentInt(text: String, keyword: String): Int? {
        val forward = Regex("(?i)$keyword\\w*[^0-9]{0,15}([0-9][0-9,]*)").find(text)
        forward?.groupValues?.get(1)?.replace(",", "")?.toIntOrNull()?.let { return it }
        val backward = Regex("(?i)([0-9][0-9,]*)[^0-9]{0,15}$keyword\\w*").find(text)
        return backward?.groupValues?.get(1)?.replace(",", "")?.toIntOrNull()
    }

    // -- size --------------------------------------------------------------

    private fun resolveSizeLabel(row: Element, config: TorrentSiteConfig): String? {
        val configured = config.sizeSelector
            ?.takeIf { it.isNotBlank() }
            ?.let { selectFirstInclusive(row, it) }
        if (configured != null) {
            val text = configured.text().trim()
            if (text.isNotBlank()) {
                return findSizeLabel(text) ?: text.replace(whitespaceRegex, " ")
            }
        }
        for (el in row.select("td, span, div, li, p")) {
            findSizeLabel(el.text())?.let { return it }
        }
        return findSizeLabel(row.text())
    }

    private fun findSizeLabel(text: String): String? =
        sizeRegex.find(text)?.value?.replace(whitespaceRegex, " ")?.trim()

    // -- anchors / urls ----------------------------------------------------

    /** All anchors under [root] in document order, including [root] itself when it is an anchor. */
    private fun anchorsOf(root: Element): List<Element> {
        val descendants = runCatching { root.select("a[href]").toList() }.getOrDefault(emptyList())
        val self = if (root.tagName().equals("a", ignoreCase = true) && root.hasAttr("href")) {
            listOf(root)
        } else {
            emptyList()
        }
        return self + descendants
    }

    private fun anchoredElement(el: Element?): Element? {
        if (el == null) return null
        if (el.tagName().equals("a", ignoreCase = true) && el.hasAttr("href")) return el
        val anchors = anchorsOf(el)
        return anchors.firstOrNull { isUsableDetailHref(it.attr("href")) }
            ?: anchors.firstOrNull()
    }

    private fun firstDetailAnchor(row: Element): Element? =
        anchorsOf(row).firstOrNull { isUsableDetailHref(it.attr("href")) }

    private fun isUsableDetailHref(rawHref: String?): Boolean {
        val href = rawHref?.trim().orEmpty()
        if (href.isBlank()) return false
        if (href.startsWith("magnet:", ignoreCase = true)) return false
        return !isNonPageHref(href)
    }

    private fun isNonPageHref(rawHref: String): Boolean {
        val lower = rawHref.trim().lowercase()
        return lower.startsWith("#") ||
            lower.startsWith("javascript:") ||
            lower.startsWith("mailto:") ||
            lower.startsWith("tel:") ||
            lower.startsWith("data:")
    }

    private fun validMagnet(rawHref: String?): String? =
        rawHref?.trim()?.takeIf { it.startsWith("magnet:", ignoreCase = true) }

    /** First element matching [selector] under (or including) [root]; null for invalid selectors. */
    private fun selectFirstInclusive(root: Element, selector: String): Element? {
        val selfMatches = runCatching { root.`is`(selector) }.getOrDefault(false)
        if (selfMatches) return root
        return runCatching { root.selectFirst(selector) }.getOrNull()
    }

    /**
     * Absolute http(s) URL for an anchor's href: the document-resolved
     * URL when the document has a base, else the raw absolute value,
     * else the raw value resolved against [baseUrl]. Blank,
     * fragment-only, non-page and magnet hrefs yield null. A blank
     * attribute never resolves to the base URL itself.
     */
    private fun resolveDetailUrl(anchor: Element, baseUrl: String): String? {
        val raw = anchor.attr("href").trim()
        if (!isUsableDetailHref(raw)) return null
        val abs = runCatching { anchor.absUrl("href").trim() }.getOrDefault("")
        if (abs.startsWith("http://", ignoreCase = true) || abs.startsWith("https://", ignoreCase = true)) {
            return abs
        }
        if (raw.startsWith("http://", ignoreCase = true) || raw.startsWith("https://", ignoreCase = true)) {
            return raw
        }
        val base = baseUrl.trim().ifBlank { runCatching { anchor.baseUri().trim() }.getOrDefault("") }
        if (base.isNotBlank()) {
            runCatching { URI(base).resolve(raw).toString() }.getOrNull()?.let { resolved ->
                if (resolved.startsWith("http://", ignoreCase = true) ||
                    resolved.startsWith("https://", ignoreCase = true)
                ) {
                    return resolved
                }
            }
        }
        return abs.takeIf {
            it.startsWith("http://", ignoreCase = true) || it.startsWith("https://", ignoreCase = true)
        }
    }
}

/**
 * A torrent-index site bound to one user-supplied base URL plus a
 * [TorrentSiteConfig]. This is a class, not an object, so each
 * configured site gets its own instance; registration of instances
 * (e.g. in a settings-driven source list) is left to the caller.
 * Constructor parameters stay public for that wiring.
 *
 * [search] runs the search page through [TorrentSiteParser], enriches
 * magnet-less hits by fetching their detail pages (capped — see
 * [MAX_DETAIL_FETCHES]), maps survivors to torrent [FileLink]s via
 * [TorrentSearchHit.toFileLink], and sorts seeders-descending, then
 * size-descending. A failed detail fetch only drops that hit's magnet;
 * a failed search fetch yields an empty list. The returned FileLinks
 * carry magnet/info-hash links with `directUrl == null`, ready for the
 * existing torrent/debrid resolver pipeline.
 */
class GenericTorrentSiteScraper(
    val baseUrl: String,
    val config: TorrentSiteConfig = TorrentSiteConfig(),
    val sourceLabel: String,
) {
    suspend fun search(query: String): List<FileLink> {
        val url = buildSearchUrl(query)
        val page = runCatching { Http.get(url, referer = "${normalizedBase()}/") }.getOrNull()
            ?: return emptyList()
        // Only a real search page parses as results: an error/challenge body
        // (404/403/503) would otherwise be mined for rows that are not hits.
        if (page.code !in 200..299 || page.body.isBlank()) return emptyList()

        val effectiveBase = page.url.ifBlank { url }
        val doc = Jsoup.parse(page.body, effectiveBase)
        val hits = TorrentSiteParser.parseSearchResults(doc, effectiveBase, config)

        // Spend the detail-fetch budget on the best-seeded hits first, not on
        // document order: the cap is small, and a magnet-less row past the cap
        // is dropped by toFileLink below.
        val hitOrdering = compareByDescending<TorrentSearchHit> { it.seeders ?: -1 }
            .thenByDescending { it.sizeBytes ?: -1L }
        val enriched = mutableListOf<TorrentSearchHit>()
        var detailFetches = 0
        for (hit in hits.sortedWith(hitOrdering)) {
            val needsDetail = hit.magnetUri.isNullOrBlank() && hit.infoHash.isNullOrBlank()
            val detailUrl = hit.detailUrl?.takeIf { it.isNotBlank() }
            if (needsDetail && detailUrl != null && detailFetches < MAX_DETAIL_FETCHES) {
                detailFetches++
                val magnet = runCatching {
                    val detailPage = Http.get(detailUrl, referer = "${normalizedBase()}/")
                    // A non-2xx detail body (404/error page listing other
                    // torrents) must not donate its first magnet to this hit.
                    if (detailPage.code !in 200..299 || detailPage.body.isBlank()) {
                        null
                    } else {
                        val detailDoc = Jsoup.parse(
                            detailPage.body,
                            detailPage.url.ifBlank { detailUrl },
                        )
                        TorrentSiteParser.parseDetailMagnet(detailDoc, config)
                    }
                }.getOrNull()
                enriched += if (magnet.isNullOrBlank()) {
                    hit
                } else {
                    hit.copy(
                        magnetUri = magnet,
                        infoHash = Util.extractInfoHash(magnet) ?: hit.infoHash,
                    )
                }
            } else {
                enriched += hit
            }
        }

        val sorted = enriched.sortedWith(hitOrdering)
        return sorted.mapNotNull { it.toFileLink(sourceLabel) }
    }

    /**
     * Search URL for [query]: the base trimmed of whitespace and any
     * trailing slash, plus [TorrentSiteConfig.searchPath] with its
     * `{query}` placeholder replaced by the query encoded with
     * [URLEncoder] (spaces as `%20` rather than `+`, so the value is
     * safe inside a path segment; `/`, `?`, `&`, … are percent-encoded
     * and cannot reshape the route).
     */
    fun buildSearchUrl(query: String): String {
        val encoded = URLEncoder.encode(query, "UTF-8").replace("+", "%20")
        return normalizedBase() + config.searchPath.replace("{query}", encoded)
    }

    private fun normalizedBase(): String = baseUrl.trim().trimEnd('/')

    companion object {
        /** Cap on detail-page fetches per search, keeping latency bounded. */
        const val MAX_DETAIL_FETCHES = 10
    }
}
