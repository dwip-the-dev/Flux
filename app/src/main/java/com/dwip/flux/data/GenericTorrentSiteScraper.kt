package com.dwip.flux.data

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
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
        // Same gate as the parsers: a magnet only reaches FileLink.url (the
        // ACTION_VIEW torrent-app sink in DetailScreen) when it is bounded,
        // control-free and carries an extractable btih hash the debrid /
        // torrent pipeline can actually resolve. A bare infoHash field is
        // likewise reduced to its extracted hash form, never used raw.
        val magnet = magnetUri?.let { TorrentSiteParser.validMagnet(it) }
        val hash = (magnet?.let { Util.extractInfoHash(it) }
            ?: infoHash?.let { Util.extractInfoHash(it) })
        if (magnet.isNullOrBlank() && hash.isNullOrBlank()) return null
        val url = magnet ?: Util.buildMagnetUri(hash.orEmpty(), title)
        return FileLink(
            label = title.take(TorrentSiteParser.MAX_TITLE_CHARS),
            url = url,
            size = sizeLabel?.take(TorrentSiteParser.MAX_SIZE_LABEL_CHARS),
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
 *    against the document base / [baseUrl], then validated to the
 *    [baseUrl] site host (www/subdomain variants allowed, credential
 *    authorities, backslash/control tricks and literal non-public hosts
 *    rejected); fragment and other non-http(s) hrefs yield null. A row
 *    with an inline magnet survives a rejected detail URL via the magnet.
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

    // Digit runs are capped AND boundary-checked: real sizes/counts fit
    // easily, and an unbounded run forces a huge substring copy plus a
    // parseDouble / parseInt over megabytes of digits before it can fail.
    // The lookarounds reject a run longer than the cap outright instead
    // of silently parsing its first/last 19 digits (or 12-digit size).
    private val sizeRegex =
        Regex("(?i)(?<![0-9.])(\\d{1,12}(?:\\.\\d{1,9})?)(?![0-9])(?!\\.\\d)\\s*(TB|GB|MB|KB)(?![A-Za-z])")
    private val intRegex = Regex("(?<![0-9,])\\d[\\d,]{0,18}(?![0-9,])")
    private val whitespaceRegex = Regex("\\s+")
    // Precompiled once: these were rebuilt for every candidate element
    // (twice each) in parseCount.
    // Forward captures use a digit-only lookbehind: the [^0-9] separator
    // cannot skip over a number's first digit, so a comma lookbehind
    // would only break the legit `seeders,42` shape. Backward/first-int
    // matches can start mid-run, so they keep the comma guard.
    private val seedForwardRegex = Regex("(?i)seed\\w*[^0-9]{0,15}(?<![0-9])([0-9][0-9,]{0,18})(?![0-9,])")
    private val seedBackwardRegex = Regex("(?i)(?<![0-9,])([0-9][0-9,]{0,18})(?![0-9,])[^0-9]{0,15}seed\\w*")
    private val leechForwardRegex = Regex("(?i)leech\\w*[^0-9]{0,15}(?<![0-9])([0-9][0-9,]{0,18})(?![0-9,])")
    private val leechBackwardRegex = Regex("(?i)(?<![0-9,])([0-9][0-9,]{0,18})(?![0-9,])[^0-9]{0,15}leech\\w*")
    private val schemeRegex = Regex("[A-Za-z][A-Za-z0-9+.-]*")

    private const val MAX_SEARCH_ROWS = 1000
    private const val MAX_ROW_ELEMENTS = 512
    private const val MAX_SIZE_SCAN_ELEMENTS = 256
    const val MAX_SCAN_CHARS = 8192
    const val MAX_TITLE_CHARS = 1024
    const val MAX_URL_CHARS = 8192
    const val MAX_MAGNET_CHARS = 8192
    const val MAX_SIZE_LABEL_CHARS = 128

    fun parseSearchResults(
        doc: Document,
        baseUrl: String,
        config: TorrentSiteConfig,
    ): List<TorrentSearchHit> {
        if (config.rowSelector.isBlank()) return emptyList()
        val rows = runCatching { doc.select(config.rowSelector) }.getOrNull()
            ?.take(MAX_SEARCH_ROWS) ?: return emptyList()
        val hits = mutableListOf<TorrentSearchHit>()

        for (row in rows) {
            // One anchor scan per row (was three separate select() walks).
            val rowAnchors = anchorsOf(row)
            val magnetUri = rowAnchors.firstNotNullOfOrNull { validMagnet(it.attr("href")) }

            val configuredEl = config.titleLinkSelector
                ?.takeIf { it.isNotBlank() }
                ?.let { selectFirstInclusive(row, it) }
            val anchor = anchoredElement(configuredEl)
                ?: rowAnchors.firstOrNull { isUsableDetailHref(it.attr("href")) }
                ?: rowAnchors.firstOrNull { validMagnet(it.attr("href")) != null }
                ?: rowAnchors.firstOrNull()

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
            val anchorIsMagnet = anchor?.let { validMagnet(it.attr("href")) != null } == true
            val title = (if (anchorIsMagnet) {
                headingText ?: configuredText ?: anchorText ?: imgAlt
            } else {
                anchorText ?: configuredText ?: headingText ?: imgAlt
            } ?: continue).take(MAX_TITLE_CHARS)

            val detailUrl = anchor?.let { resolveDetailUrl(it, baseUrl) }

            // Junk rows: no anchor and no magnet, or nothing playable.
            if (anchor == null && magnetUri.isNullOrBlank()) continue
            if (detailUrl.isNullOrBlank() && magnetUri.isNullOrBlank()) continue

            val sizeLabel = resolveSizeLabel(row, config)
            // Element texts computed once and shared by both count
            // lookups (parseCount previously rebuilt text() for every
            // descendant three times per lookup).
            // Snapshot texts are truncated: a deeply nested row otherwise
            // retains one full copy of a huge leaf text per ancestor.
            val elementTexts = row.getAllElements().take(MAX_ROW_ELEMENTS)
                .map { it to it.text().take(MAX_SCAN_CHARS) }
            hits += TorrentSearchHit(
                title = title,
                detailUrl = detailUrl,
                magnetUri = magnetUri,
                infoHash = magnetUri?.let { Util.extractInfoHash(it) },
                seeders = parseCount(row, config.seedersSelector, seeders = true, elementTexts),
                leechers = parseCount(row, config.leechersSelector, seeders = false, elementTexts),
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
     * Anything that is not a bounded, control-free `magnet:` URI carrying
     * an extractable btih hash is rejected (see [validMagnet]), so a bogus
     * or oversized magnet anchor never reaches FileLink.url; magnet text
     * in scripts or paragraphs is never consulted.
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
        val m = sizeRegex.find(text.take(MAX_SCAN_CHARS)) ?: return null
        val value = m.groupValues[1].toDoubleOrNull() ?: return null
        val multiplier = when (m.groupValues[2].uppercase()) {
            "TB" -> 1024.0 * 1024 * 1024 * 1024
            "GB" -> 1024.0 * 1024 * 1024
            "MB" -> 1024.0 * 1024
            else -> 1024.0
        }
        val bytes = value * multiplier
        // 12 digits × TB still overflows Long: report "unknown" instead of
        // silently saturating to Long.MAX_VALUE and winning every sort.
        if (!bytes.isFinite() || bytes > Long.MAX_VALUE.toDouble()) return null
        return bytes.toLong()
    }

    // -- counts ------------------------------------------------------------

    private fun parseCount(
        row: Element,
        selector: String?,
        seeders: Boolean,
        elementTexts: List<Pair<Element, String>>,
    ): Int? {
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
        // seeders' first integer to the leechers count too. Texts come
        // from the caller's precomputed snapshot (one text() per
        // element); ignoreCase contains avoids a lowercase copy per el.
        val classCandidates = elementTexts
            .filter { (el, _) ->
                el !== row && (el.className().contains(keyword, ignoreCase = true) ||
                    el.id().contains(keyword, ignoreCase = true))
            }
            .sortedBy { it.second.length }
        for ((_, text) in classCandidates) {
            parseFirstInt(text)?.let { return it }
        }

        // Keyword-adjacent heuristic, most specific element first so a
        // leaf cell beats an ancestor that merely contains its text.
        val candidates = elementTexts
            .filter { (el, text) -> el !== row && text.contains(keyword, ignoreCase = true) }
            .sortedBy { it.second.length }
        for ((_, text) in candidates) {
            keywordAdjacentInt(text, keyword)?.let { return it }
        }
        return keywordAdjacentInt(row.text(), keyword)
    }

    private fun parseFirstInt(text: String?): Int? {
        if (text.isNullOrBlank()) return null
        return intRegex.find(text.take(MAX_SCAN_CHARS))?.value?.replace(",", "")?.toIntOrNull()
    }

    private fun keywordAdjacentInt(rawText: String, keyword: String): Int? {
        val text = rawText.take(MAX_SCAN_CHARS)
        val forwardRegex = if (keyword == "seed") seedForwardRegex else leechForwardRegex
        val backwardRegex = if (keyword == "seed") seedBackwardRegex else leechBackwardRegex
        val forward = forwardRegex.find(text)
        forward?.groupValues?.get(1)?.replace(",", "")?.toIntOrNull()?.let { return it }
        val backward = backwardRegex.find(text)
        return backward?.groupValues?.get(1)?.replace(",", "")?.toIntOrNull()
    }

    // -- size --------------------------------------------------------------

    private fun resolveSizeLabel(row: Element, config: TorrentSiteConfig): String? {
        val configured = config.sizeSelector
            ?.takeIf { it.isNotBlank() }
            ?.let { selectFirstInclusive(row, it) }
        if (configured != null) {
            val text = configured.text().take(MAX_SCAN_CHARS).trim()
            if (text.isNotBlank()) {
                // Fallback label is capped too: an adversarial configured
                // element must not retain megabytes as FileLink.size.
                return findSizeLabel(text)
                    ?: text.replace(whitespaceRegex, " ").take(MAX_SIZE_LABEL_CHARS)
            }
        }
        for (el in row.select("td, span, div, li, p").take(MAX_SIZE_SCAN_ELEMENTS)) {
            findSizeLabel(el.text())?.let { return it }
        }
        return findSizeLabel(row.text())
    }

    private fun findSizeLabel(text: String): String? =
        sizeRegex.find(text.take(MAX_SCAN_CHARS))?.value?.replace(whitespaceRegex, " ")?.trim()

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

    /**
     * A raw href that could be a detail page: relative (incl.
     * protocol-relative) or absolute http(s) with `//`, never a fragment,
     * magnet, other scheme (`javascript:`, `data:`, `file:`, `intent:`, …),
     * credential-bearing authority, or a value carrying control chars /
     * backslashes. The control/backslash ban matters because downstream
     * (OkHttp / WebView / Intent) URL parsers strip tabs/newlines and
     * treat `\` as `/`, so `java\tscript:` or `https:\\host\…` must not
     * sail past a prefix check here and change meaning later.
     */
    private fun isUsableDetailHref(rawHref: String?): Boolean {
        val href = rawHref?.trim().orEmpty()
        if (href.isBlank() || href.length > MAX_URL_CHARS) return false
        if (containsForbiddenUrlChars(href)) return false
        if (href.startsWith("#")) return false
        if (href.startsWith("magnet:", ignoreCase = true)) return false
        if (rawAuthorityHasUserInfo(href)) return false
        val colon = href.indexOf(':')
        val firstDelim = href.indexOfFirst { it == '/' || it == '?' || it == '#' }
        if (colon > 0 && (firstDelim == -1 || colon < firstDelim)) {
            val scheme = href.substring(0, colon)
            if (!schemeRegex.matches(scheme)) return false
            if (!scheme.equals("http", ignoreCase = true) &&
                !scheme.equals("https", ignoreCase = true)
            ) {
                return false
            }
            return href.substring(colon + 1).startsWith("//")
        }
        return true
    }

    /**
     * Bounded, control/backslash-free magnet URI carrying an extractable
     * btih hash. The raw (trimmed) href is returned unchanged otherwise,
     * so tracker/display params survive intact.
     */
    internal fun validMagnet(rawHref: String?): String? {
        val trimmed = rawHref?.trim().orEmpty()
        if (trimmed.length > MAX_MAGNET_CHARS || containsForbiddenUrlChars(trimmed)) return null
        if (!trimmed.startsWith("magnet:", ignoreCase = true)) return null
        return trimmed.takeIf { Util.extractInfoHash(it) != null }
    }

    private fun containsForbiddenUrlChars(value: String): Boolean =
        value.any { it < ' ' || it == '\u007F' || it == '\\' }

    /** True when an absolute/protocol-relative raw href embeds `user@`/`user:pass@` authority. */
    private fun rawAuthorityHasUserInfo(raw: String): Boolean {
        val start = when {
            raw.startsWith("//") -> 2
            else -> {
                val schemeEnd = raw.indexOf("://")
                if (schemeEnd >= 0) schemeEnd + 3 else return false
            }
        }
        val authority = raw.substring(start).takeWhile { it != '/' && it != '?' && it != '#' }
        return authority.contains('@')
    }

    private fun canonicalHost(host: String): String =
        host.lowercase().trim().trimEnd('.').trimStart('[').trimEnd(']').removePrefix("www.")

    private fun isIpLiteralHost(host: String): Boolean =
        host.contains(':') || host.split('.').size == 4 && host.all { it.isDigit() || it == '.' }

    /** www-insensitive equal-host or parent/subdomain relationship (IPs: exact only). */
    private fun sameSiteHosts(a: String, b: String): Boolean {
        val ca = canonicalHost(a)
        val cb = canonicalHost(b)
        if (ca.isBlank() || cb.isBlank()) return false
        if (ca == cb) return true
        if (isIpLiteralHost(ca) || isIpLiteralHost(cb)) return false
        return ca.endsWith(".$cb") || cb.endsWith(".$ca")
    }

    /** True when two URL strings share a site host (see [sameSiteHosts]); blank/invalid hosts never match. */
    internal fun isSameSiteUrl(url: String, base: String): Boolean {
        val a = url.toHttpUrlOrNull()?.host.orEmpty()
        val b = base.toHttpUrlOrNull()?.host.orEmpty()
        return sameSiteHosts(a, b)
    }

    /**
     * Literal non-public host (OkHttp-canonical: decimal/octal/hex/short
     * IPv4 forms already folded to dotted quad, unicode folded to
     * punycode). DNS names are not resolved here — name-based rebinding
     * is the fetch layer's problem, and resolving in a parser would add
     * network I/O to a pure function.
     */
    private fun isNonPublicHost(rawHost: String): Boolean {
        val host = rawHost.lowercase().trim().trimEnd('.').trimStart('[').trimEnd(']')
        if (host == "localhost" || host.endsWith(".localhost")) return true
        if (host.contains(':')) {
            if (host == "::1" || host == "::") return true
            if (host.startsWith("::ffff:")) {
                val rest = host.removePrefix("::ffff:")
                if (isNonPublicIpv4(rest)) return true
                val parts = rest.split(':')
                if (parts.size == 2) {
                    val hi = parts[0].toIntOrNull(16)
                    val lo = parts[1].toIntOrNull(16)
                    if (hi != null && lo != null) {
                        val mapped = "${hi shr 8}.${hi and 0xFF}.${lo shr 8}.${lo and 0xFF}"
                        if (isNonPublicIpv4(mapped)) return true
                    }
                }
                return false
            }
            val first = host.substringBefore(':').toIntOrNull(16)
            return first != null && (first in 0xFE80..0xFEBF || first in 0xFC00..0xFDFF)
        }
        inetAtonDotted(host)?.let { return isNonPublicIpv4(it) }
        return isNonPublicIpv4(host)
    }

    /** inet_aton short forms ("2130706433", "127.1", "0x7f000001") folded to dotted quad; null when not such a form. */
    private fun inetAtonDotted(host: String): String? {
        fun part(p: String): Long? = when {
            p.isEmpty() -> null
            p.startsWith("0x", ignoreCase = true) -> p.substring(2).toLongOrNull(16)
            p.length > 1 && p[0] == '0' && p.all { it in '0'..'7' } -> p.toLongOrNull(8)
            p.all { it.isDigit() } -> p.toLongOrNull()
            else -> null
        }
        fun quad(v: Long) = "${(v shr 24) and 0xFF}.${(v shr 16) and 0xFF}.${(v shr 8) and 0xFF}.${v and 0xFF}"
        val parts = host.split('.')
        return when (parts.size) {
            1 -> part(parts[0])?.takeIf { it in 0..0xFFFF_FFFFL }?.let { quad(it) }
            2 -> {
                val a = part(parts[0])?.takeIf { it in 0..255L } ?: return null
                val b = part(parts[1])?.takeIf { it in 0..0xFF_FFFFL } ?: return null
                quad((a shl 24) or b)
            }
            3 -> {
                val a = part(parts[0])?.takeIf { it in 0..255L } ?: return null
                val b = part(parts[1])?.takeIf { it in 0..255L } ?: return null
                val c = part(parts[2])?.takeIf { it in 0..0xFFFFL } ?: return null
                quad((a shl 24) or (b shl 16) or c)
            }
            else -> null
        }
    }

    private fun isNonPublicIpv4(host: String): Boolean {
        val parts = host.split('.')
        if (parts.size != 4) return false
        val n = parts.map { it.toIntOrNull() ?: return false }
        if (n.any { it !in 0..255 }) return false
        val (a, b, c) = Triple(n[0], n[1], n[2])
        return a == 0 || a == 10 || a == 127 || a >= 224 ||
            (a == 172 && b in 16..31) || (a == 192 && b == 168) ||
            (a == 169 && b == 254) || (a == 100 && b in 64..127) ||
            (a == 192 && b == 0 && c == 0) || (a == 198 && (b == 18 || b == 19))
    }

    /**
     * Final gate for a resolved detail URL: strict http(s), bounded,
     * control/backslash-free, OkHttp-parseable, no credential authority
     * (userinfo inherited from a relative resolution against the trusted
     * base is kept only on that same site), same site as [trustedBase]
     * when the base has a host, and never a literal non-public host
     * unless it is that trusted base host itself (user-configured LAN
     * index). OkHttp host canonicalisation folds decimal/hex IPv4,
     * unicode-IDNA and `@` userinfo tricks to the real host first.
     */
    private fun validateDetailUrl(candidate: String, trustedBase: String, raw: String): String? {
        if (candidate.isBlank() || candidate.length > MAX_URL_CHARS) return null
        if (containsForbiddenUrlChars(candidate)) return null
        if (!candidate.startsWith("http://", ignoreCase = true) &&
            !candidate.startsWith("https://", ignoreCase = true)
        ) {
            return null
        }
        val parsed = candidate.toHttpUrlOrNull() ?: return null
        val host = parsed.host
        if (host.isBlank()) return null
        val baseHost = trustedBase.toHttpUrlOrNull()?.host.orEmpty()
        if (parsed.username.isNotEmpty() &&
            (rawAuthorityHasUserInfo(raw) || !sameSiteHosts(host, baseHost))
        ) {
            return null
        }
        if (baseHost.isNotBlank()) {
            if (!sameSiteHosts(host, baseHost)) return null
        } else if (isNonPublicHost(host)) {
            return null
        }
        return candidate
    }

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
     * attribute never resolves to the base URL itself. The chosen
     * candidate must still pass [validateDetailUrl] against the
     * caller-supplied [baseUrl] (not merely the document `<base>`, which
     * a hostile page could point at another host): detail pages are only
     * followed on the configured/listing site host.
     */
    private fun resolveDetailUrl(anchor: Element, baseUrl: String): String? {
        val raw = anchor.attr("href").trim()
        if (!isUsableDetailHref(raw)) return null
        val trustedBase = baseUrl.trim()
            .ifBlank { runCatching { anchor.baseUri().trim() }.getOrDefault("") }
        val abs = runCatching { anchor.absUrl("href").trim() }.getOrDefault("")
        val candidate = when {
            abs.startsWith("http://", ignoreCase = true) ||
                abs.startsWith("https://", ignoreCase = true) -> abs
            raw.startsWith("http://", ignoreCase = true) ||
                raw.startsWith("https://", ignoreCase = true) -> raw
            trustedBase.isNotBlank() -> {
                runCatching { URI(trustedBase).resolve(raw).toString() }.getOrNull()
                    ?.takeIf {
                        it.startsWith("http://", ignoreCase = true) ||
                            it.startsWith("https://", ignoreCase = true)
                    } ?: abs
            }
            else -> abs
        }
        return validateDetailUrl(candidate, trustedBase, raw)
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
    // Same loopback/link-local rejection as GenericWordPressSource: a supplied
    // custom base must not probe LAN/loopback/metadata services on search.
    // RFC1918 LAN indexers remain allowed by design.
    init {
        val host = baseUrl.trim().trimEnd('/').toHttpUrlOrNull()?.host
        if (host != null) {
            val h = host.lowercase()
            val bad = h == "localhost" || h.endsWith(".localhost") ||
                h == "::1" || h == "::" || h.startsWith("fe80:") ||
                h.startsWith("fc") || h.startsWith("fd") ||
                parseIpv4Literal(host)?.let { b ->
                    b[0] == 127 || b[0] == 0 || (b[0] == 169 && b[1] == 254)
                } == true
            require(!bad) { "Refusing loopback/link-local base $host" }
        }
    }

    private fun parseIpv4Literal(host: String): IntArray? {
        val parts = host.split('.')
        if (parts.size == 4) {
            val arr = intArrayOf(
                parts[0].toIntOrNull() ?: return null,
                parts[1].toIntOrNull() ?: return null,
                parts[2].toIntOrNull() ?: return null,
                parts[3].toIntOrNull() ?: return null,
            )
            return arr.takeIf { arr.all { it in 0..255 } }
        }
        // inet_aton short forms ("2130706433", "0x7f000001") folded to a quad.
        if (parts.size == 1) {
            val p = parts[0]
            val value = when {
                p.startsWith("0x", ignoreCase = true) -> p.substring(2).toLongOrNull(16)
                p.length > 1 && p[0] == '0' && p.all { it in '0'..'7' } -> p.toLongOrNull(8)
                p.all { it.isDigit() } -> p.toLongOrNull()
                else -> null
            } ?: return null
            if (value !in 0..0xFFFF_FFFFL) return null
            return intArrayOf(
                ((value shr 24) and 0xFF).toInt(), ((value shr 16) and 0xFF).toInt(),
                ((value shr 8) and 0xFF).toInt(), (value and 0xFF).toInt(),
            )
        }
        return null
    }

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
                    // torrents) must not donate its first magnet to this hit,
                    // and neither may a body Http.get reached only by
                    // redirecting off the listing site's host (wrong mirror).
                    if (detailPage.code !in 200..299 || detailPage.body.isBlank() ||
                        !TorrentSiteParser.isSameSiteUrl(detailPage.url.ifBlank { detailUrl }, effectiveBase)
                    ) {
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
