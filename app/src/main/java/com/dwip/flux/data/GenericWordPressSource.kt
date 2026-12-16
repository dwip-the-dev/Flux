package com.dwip.flux.data

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.net.URI
import java.net.URLEncoder

/**
 * Selector configuration for one WordPress movie-listing theme.
 *
 * The defaults target the common WP card/download markup shared by the
 * built-in WP-derived sites (`.movie-card` cards and `.download-item`
 * download blocks), without naming any specific site: a caller supplies
 * only the site's base URL plus overrides for whichever selector differs.
 *
 * - [cardSelector]: one element per listing entry on home/search pages.
 * - [titleSelector]: optional element inside a card holding the title.
 *   Null means "infer" (see [WpSiteParser.parseCards]); set it when a
 *   theme's card anchor wraps extra meta text around the title.
 * - [posterAttrs]: image attributes tried in order. `data-src` comes
 *   first because lazy-loading WP themes commonly leave a placeholder
 *   in `src` and the real poster in `data-src`.
 * - [detailLinkContains]: host/path substrings a download anchor's href
 *   must contain. Empty means "accept known file hosts / direct media"
 *   via [Util.isFileHost] / [Util.isDirectMedia]; non-empty replaces
 *   that rule (it is not OR-ed with it), for sites whose download links
 *   live on unrecognised hosts.
 * - [fileItemSelector]: one element per downloadable file on a detail
 *   page; may itself be the anchor.
 * - [searchPath]: WP's default search route is `/?s=<query>`.
 */
data class WpSiteConfig(
    val cardSelector: String = ".movie-card, .poster, article",
    val titleSelector: String? = null,
    val posterAttrs: List<String> = listOf("data-src", "src", "data-lazy-src"),
    val detailLinkContains: List<String> = emptyList(),
    val fileItemSelector: String = ".download-item, .dload, .download-link",
    val searchPath: String = "/?s=",
)

/**
 * Pure Jsoup parsers for [WpSiteConfig]-driven WordPress pages.
 *
 * These functions take an already-parsed [Document] and perform no
 * network or Android work, so they are directly unit-testable on the JVM.
 * [GenericWordPressSource] is the thin network shell around them.
 */
object WpSiteParser {

    private val posterBadTokens = listOf("placeholder", "blank.gif", "loader")

    private const val MAX_CARDS_SCANNED = 2000
    private const val MAX_DETAIL_CONTAINERS = 1000
    private const val MAX_SCAN_CHARS = 8192
    private const val MAX_LABEL_CHARS = 1024
    private const val MAX_TITLE_CHARS = 1024
    private const val MAX_URL_CHARS = 8192
    private const val MAX_SYNOPSIS_CHARS = 8192
    private val schemeRegex = Regex("[A-Za-z][A-Za-z0-9+.-]*")

    /**
     * Parses listing cards from a home/search [doc].
     *
     * For each element matching [WpSiteConfig.cardSelector], the item link
     * is the first descendant `a[href]`, or the element itself when it is
     * an anchor. Title resolution, in order:
     * 1. [WpSiteConfig.titleSelector] text inside the card, if configured
     *    and non-blank;
     * 2. the first heading (`h1`-`h4`) inside the card — WP card anchors
     *    often wrap year/quality meta around the title, so raw anchor
     *    text would absorb that meta;
     * 3. anchor text, unless the poster `alt`/`title` is a prefix of it
     *    (trailing meta stripped), in which case the cleaner alt/title;
     * 4. poster `alt`/`title`, then the whole card text.
     *
     * The poster is the first usable value among [WpSiteConfig.posterAttrs]
     * (blank, `data:` and placeholder/blank.gif/loader values skipped),
     * resolved to an absolute URL against [baseUrl]/the document base.
     * Year/quality/kind come from the whole card text (falling back to the
     * resolved title, which may only exist as image alt text).
     * Cards with a blank href or title are skipped; hrefs are de-duplicated,
     * keeping the first card seen for a given href. Only strict http(s)
     * hrefs on the [baseUrl] site host become items (see parseCards body).
     */
    fun parseCards(doc: Document, baseUrl: String, config: WpSiteConfig, source: SourceId): List<MediaItem> {
        // Bound work on a huge page (the default selector includes bare
        // `article`, and a hostile/templated page can carry thousands).
        val elements = runCatching { doc.select(config.cardSelector).take(MAX_CARDS_SCANNED) }.getOrNull()
            ?: return emptyList()
        val seen = HashSet<String>()
        val items = mutableListOf<MediaItem>()

        for (element in elements) {
            val anchor = element.selectFirst("a[href]")
                ?: element.takeIf { it.tagName().equals("a", ignoreCase = true) && it.hasAttr("href") }
                ?: continue

            val rawHref = anchor.attr("href").trim()
            if (rawHref.isBlank() || !isUsablePageHref(rawHref)) continue
            val href = resolveUrl(anchor, "href", baseUrl)
            if (href.isBlank() || !isStrictHttpUrl(href)) continue
            // A card whose first anchor is a magnet/data link resolves to a
            // non-http href: it is not a detail page Http.get could fetch, so
            // it must not become a MediaItem (mirrors Hdhub4uSource.parseCards).
            // Cards are also pinned to the listing site host (www/subdomain
            // variants): a cross-host card would make detail() fetch a page
            // the user never configured, from a document `<base>` or a
            // credential/backslash trick included.
            if (baseUrl.toHttpUrlOrNull()?.host.isNullOrBlank().not() &&
                !isSameSiteUrl(href, baseUrl)
            ) {
                continue
            }

            val img = element.selectFirst("img") ?: anchor.selectFirst("img")
            val title = resolveTitle(element, anchor, img, config)
            if (title.isBlank()) continue
            if (!seen.add(href)) continue

            val cardText = element.text().take(MAX_SCAN_CHARS)
            items += MediaItem(
                id = href,
                title = title,
                poster = posterFromImg(img, baseUrl, config),
                source = source,
                year = Util.yearOf(cardText) ?: Util.yearOf(title),
                quality = Util.qualityOf(cardText) ?: Util.qualityOf(title),
                kind = if (Util.looksLikeSeries(cardText) || Util.looksLikeSeries(title)) {
                    MediaKind.SERIES
                } else {
                    MediaKind.MOVIE
                },
            )
        }

        return items
    }

    /**
     * Parses a detail page into a [MediaDetail] for [item].
     *
     * Synopsis is the first paragraph longer than 40 chars, else the
     * `og:description`/meta description, else the first non-blank paragraph.
     *
     * Files come from containers matching [WpSiteConfig.fileItemSelector]
     * (a container may itself be the anchor). An anchor is accepted when
     * [WpSiteConfig.detailLinkContains] is empty and [Util.isFileHost] or
     * [Util.isDirectMedia] matches, or — when needles are configured —
     * when the href contains any needle (case-insensitive). Telegram /
     * WhatsApp anchors (by href or link text) are always skipped, mirroring
     * the built-in parsers. The file label is the container text (anchor
     * text as fallback); quality/size are read from the label + container
     * text via [Util]. De-duplicated by href.
     *
     * Sorting intentionally fixes `decodes4kMain10 = true` instead of
     * reading `DeviceCapabilities.current`: that probe is Android
     * MediaCodec work, and keeping it out of this pure parser keeps
     * parsing deterministic and JVM-testable. Callers that want
     * device-aware ordering can re-sort with the device capability.
     */
    fun parseDetail(doc: Document, item: MediaItem, baseUrl: String, config: WpSiteConfig): MediaDetail {
        val title = Util.cleanTitle(
            doc.selectFirst("h1")?.text()?.takeIf { it.isNotBlank() }
                ?: doc.selectFirst("meta[property=og:title]")?.attr("content")?.takeIf { it.isNotBlank() }
                ?: item.title,
        ).take(MAX_TITLE_CHARS).ifBlank { item.title.take(MAX_TITLE_CHARS) }

        val baseHost = baseUrl.trim().toHttpUrlOrNull()?.host.orEmpty()
        val ogImage = doc.selectFirst("meta[property=og:image]")?.let { meta ->
            resolveUrl(meta, "content", baseUrl)
                .takeIf { isStrictHttpUrl(it) && isUsablePoster(it) && !isBlockedNonPublicHost(it, baseHost) }
        }
        val poster = ogImage ?: item.poster

        val paragraphs = doc.select("p").take(1000)
            .map { it.text().trim().take(MAX_SCAN_CHARS) }
        val synopsis = (paragraphs.firstOrNull { it.length > 40 }
            ?: doc.selectFirst("meta[property=og:description]")?.attr("content")?.trim()?.takeIf { it.isNotBlank() }
            ?: doc.selectFirst("meta[name=description]")?.attr("content")?.trim()?.takeIf { it.isNotBlank() }
            ?: paragraphs.firstOrNull { it.isNotBlank() })?.take(MAX_SYNOPSIS_CHARS)

        val needles = config.detailLinkContains.map { it.trim() }.filter { it.isNotEmpty() }
        val seen = HashSet<String>()
        val files = mutableListOf<FileLink>()

        val containers = runCatching { doc.select(config.fileItemSelector).take(MAX_DETAIL_CONTAINERS) }
            .getOrNull().orEmpty()
        for (container in containers) {
            val containerText = container.text().take(MAX_SCAN_CHARS)
            // Computed once per container (was re-cleaned and re-scanned
            // for every anchor in the container).
            val containerLabel = Util.cleanLabel(containerText)
            val anchors = mutableListOf<Element>()
            if (container.tagName().equals("a", ignoreCase = true) && container.hasAttr("href")) {
                anchors += container
            }
            anchors += container.select("a[href]")

            for (anchor in anchors) {
                val rawHref = anchor.attr("href").trim()
                if (rawHref.isBlank() || !isUsablePageHref(rawHref)) continue
                val href = resolveUrl(anchor, "href", baseUrl)
                if (href.isBlank() || !isStrictHttpUrl(href)) continue
                // Public cross-host file hosts are fine, but a scraped
                // detail page must not hand the player/downloader a
                // loopback/LAN literal (SSRF-to-router class) unless that
                // host IS the configured site itself.
                if (isBlockedNonPublicHost(href, baseHost)) continue

                val anchorText = Util.cleanLabel(anchor.text().take(MAX_SCAN_CHARS))
                if (isSocialAnchor(href, anchorText)) continue

                val accepted = if (needles.isEmpty()) {
                    Util.isFileHost(href) || Util.isDirectMedia(href)
                } else {
                    needles.any { href.contains(it, ignoreCase = true) }
                }
                if (!accepted) continue
                if (!seen.add(href)) continue

                val labelText = containerLabel.ifBlank { anchorText }.take(MAX_LABEL_CHARS)
                // Capped scan text: building/scanning the full container
                // text per anchor is quadratic on a container holding
                // many anchors under a huge subtree.
                val combinedText = "$labelText ${containerText.take(MAX_SCAN_CHARS)} $anchorText"
                val quality = Util.qualityOf(combinedText)
                val label = labelText.ifBlank { quality ?: Util.hostOf(href).ifBlank { "File" } }

                files += FileLink(
                    label = label,
                    url = href,
                    size = Util.sizeOf(combinedText)?.take(32),
                    quality = quality,
                    host = Util.hostOf(href),
                    sourceLabel = item.source.label.ifBlank { "Custom Site" },
                    likelyHevc10Bit = Util.isLikelyHevc10Bit(combinedText),
                )
            }
        }

        val sorted = Util.sortStreams(files, decodes4kMain10 = true)

        return MediaDetail(
            item = item.copy(
                title = title,
                poster = poster,
                year = item.year ?: Util.yearOf(title),
                quality = item.quality ?: Util.qualityOf(title),
                kind = if (Util.looksLikeSeries(title)) MediaKind.SERIES else item.kind,
            ),
            synopsis = synopsis,
            backdrop = poster,
            files = sorted,
        )
    }

    /**
     * Builds the WP search URL: trimmed base + [WpSiteConfig.searchPath] +
     * form-encoded query. [URLEncoder] form encoding (`+` for spaces,
     * `%26` for `&`, ...) is acceptable here because WP reads `?s=` as a
     * standard query-string value and decodes it the same way.
     */
    fun buildSearchUrl(baseUrl: String, config: WpSiteConfig, query: String): String =
        baseUrl.trim().trimEnd('/') + config.searchPath + URLEncoder.encode(query, "UTF-8")

    // Narrow on purpose (mirrors YtsSource.isChallenge): legitimate pages may
    // embed challenge scripts, so only a real interstitial <title> counts.
    internal fun isChallengePage(body: String): Boolean {
        if (body.isBlank()) return false
        // Case-insensitive contains: no lowercase copy of an 8MB body.
        return body.contains("<title>just a moment", ignoreCase = true) ||
            body.contains("attention required! | cloudflare", ignoreCase = true)
    }

    private fun resolveTitle(
        element: Element,
        anchor: Element,
        img: Element?,
        config: WpSiteConfig,
    ): String {
        val selectorTitle = config.titleSelector
            ?.takeIf { it.isNotBlank() }
            ?.let { selector ->
                runCatching {
                    element.selectFirst(selector)?.text()
                        ?: anchor.selectFirst(selector)?.text()
                }.getOrNull()
            }
            ?.takeIf { it.isNotBlank() }

        val headingTitle = runCatching {
            element.selectFirst("h1, h2, h3, h4")?.text()
                ?: anchor.selectFirst("h1, h2, h3, h4")?.text()
        }.getOrNull()?.takeIf { it.isNotBlank() }

        val imgTitle = img
            ?.let { it.attr("alt").ifBlank { it.attr("title") } }
            ?.takeIf { it.isNotBlank() }
        val anchorTitle = anchor.text().takeIf { it.isNotBlank() }
        val elementTitle = element.text().takeIf { it.isNotBlank() }

        val rawTitle = selectorTitle
            ?: headingTitle
            ?: anchorTitle?.let { anchorText ->
                // Anchor wraps the poster plus meta ("Title 2024 1080p") but
                // the alt text is exactly the title: prefer the clean alt.
                if (imgTitle != null && anchorText.startsWith(imgTitle, ignoreCase = true)) {
                    imgTitle
                } else {
                    anchorText
                }
            }
            ?: imgTitle
            ?: elementTitle

        return Util.cleanTitle(rawTitle.orEmpty()).take(MAX_TITLE_CHARS)
    }

    private fun posterFromImg(img: Element?, baseUrl: String, config: WpSiteConfig): String? {
        if (img == null) return null
        for (attr in config.posterAttrs) {
            if (attr.isBlank()) continue
            // Check the raw attribute first so an empty src="" cannot
            // resolve to the base URL itself. Only the validated resolved
            // form is returned: a raw `startsWith("http")` fallback would
            // resurrect backslash/credential/odd-scheme values that
            // resolveUrl just rejected and that OkHttp-based loaders
            // downstream would reinterpret differently.
            val raw = img.attr(attr).trim()
            if (!isUsablePoster(raw)) continue
            val resolved = resolveUrl(img, attr, baseUrl)
            if (isUsablePoster(resolved) && isStrictHttpUrl(resolved)) return resolved
        }
        return null
    }

    private fun isUsablePoster(value: String): Boolean {
        if (value.isBlank() || value.length > MAX_URL_CHARS) return false
        if (containsForbiddenUrlChars(value)) return false
        val lower = value.lowercase()
        if (lower.startsWith("data:")) return false
        return posterBadTokens.none { lower.contains(it) }
    }

    /**
     * A raw href that could be a page/file link: relative (incl.
     * protocol-relative) or absolute http(s) with `//`, never a fragment,
     * magnet, other scheme (`javascript:`, `data:`, `file:`, `intent:`, …),
     * credential-bearing authority, or a value carrying control chars /
     * backslashes (downstream OkHttp/WebView/Intent parsers strip
     * tabs/newlines and treat `\` as `/`, changing the meaning of values
     * that pass a naive prefix check here).
     */
    private fun isUsablePageHref(rawHref: String): Boolean {
        val href = rawHref.trim()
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

    private fun isStrictHttpUrl(value: String): Boolean =
        value.startsWith("http://", ignoreCase = true) ||
            value.startsWith("https://", ignoreCase = true)

    private fun containsForbiddenUrlChars(value: String): Boolean =
        value.any { it < ' ' || it == '\u007F' || it == '\\' }

    /** True when an absolute/protocol-relative raw value embeds `user@`/`user:pass@` authority. */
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
     * punycode). DNS names are not resolved in a pure parser.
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
     * Final gate for a resolved URL: strict http(s), bounded,
     * control/backslash-free, OkHttp-parseable, no credential authority
     * in the raw value (userinfo inherited from resolving a relative
     * value against the trusted base is kept only on that same site),
     * and never a literal non-public host unless it is the trusted base
     * host itself. Cross-host public hosts remain allowed here — file
     * and poster hosts are cross-host by design; cards/detail add their
     * own same-site requirement on top.
     */
    private fun validateHttpUrl(candidate: String, trustedBase: String, raw: String): String? {
        if (candidate.isBlank() || candidate.length > MAX_URL_CHARS) return null
        if (containsForbiddenUrlChars(candidate)) return null
        if (!isStrictHttpUrl(candidate)) return null
        val parsed = candidate.toHttpUrlOrNull() ?: return null
        val host = parsed.host
        if (host.isBlank()) return null
        val baseHost = trustedBase.toHttpUrlOrNull()?.host.orEmpty()
        if (parsed.username.isNotEmpty() &&
            (rawAuthorityHasUserInfo(raw) || !sameSiteHosts(host, baseHost))
        ) {
            return null
        }
        if (isNonPublicHost(host) && !sameSiteHosts(host, baseHost)) return null
        return candidate
    }

    /** Telegram/WhatsApp anchors are community links, never playable files. */
    private fun isSocialAnchor(href: String, anchorText: String): Boolean {
        val lowerHref = href.lowercase()
        if (lowerHref.contains("t.me/") ||
            lowerHref.contains("telegram.me/") ||
            lowerHref.contains("telegram.org") ||
            lowerHref.contains("wa.me/") ||
            lowerHref.contains("whatsapp.com") ||
            lowerHref.contains("api.whatsapp.com")
        ) {
            return true
        }
        val lowerText = anchorText.lowercase()
        return lowerText.contains("telegram") || lowerText.contains("whatsapp")
    }

    /**
     * Absolute URL for [attr] on [element]: the document-resolved URL when
     * the document has a base, else the raw absolute value, else [raw]
     * resolved against [baseUrl]. Blank attributes stay blank (they must
     * never resolve to the base URL itself). The chosen candidate must
     * pass [validateHttpUrl]; values with control chars, backslashes or a
     * credential-bearing raw authority, and non-http(s) schemes, yield "".
     * (The previous loose `startsWith("http")` fallback let odd schemes
     * such as `httpx:`/`http-evil:` through to FileLink.url/MediaItem.id,
     * where OkHttp-based sinks parse them differently.)
     */
    private fun resolveUrl(element: Element, attr: String, baseUrl: String): String {
        val raw = element.attr(attr).trim()
        if (raw.isBlank() || raw.length > MAX_URL_CHARS) return ""
        if (containsForbiddenUrlChars(raw) || rawAuthorityHasUserInfo(raw)) return ""
        val trustedBase = baseUrl.trim()
            .ifBlank { runCatching { element.baseUri().trim() }.getOrDefault("") }
        val abs = runCatching { element.absUrl(attr).trim() }.getOrDefault("")
        val candidate = when {
            isStrictHttpUrl(abs) -> abs
            isStrictHttpUrl(raw) -> raw
            trustedBase.isNotBlank() -> {
                runCatching { URI(trustedBase).resolve(raw).toString() }.getOrNull()
                    ?.takeIf { isStrictHttpUrl(it) } ?: abs.ifBlank { raw }
            }
            else -> abs.ifBlank { raw }
        }
        return validateHttpUrl(candidate, trustedBase, raw).orEmpty()
    }

    /**
     * Whether [url] may be fetched as a detail page for a source bound to
     * [baseUrl]: strict http(s), bounded, control/backslash-free, no
     * credential authority, OkHttp-parseable site host (www/subdomain
     * variants of the base host accepted). A blank base host allows any
     * public host (literal non-public hosts still rejected).
     */
    /** True when [url]'s OkHttp-canonical host is a non-public literal that is not the configured site's own host. */
    private fun isBlockedNonPublicHost(url: String, baseHost: String): Boolean {
        val host = url.toHttpUrlOrNull()?.host.orEmpty()
        if (host.isBlank() || !isNonPublicHost(host)) return false
        return !(baseHost.isNotBlank() && sameSiteHosts(host, baseHost))
    }

    internal fun isSafeDetailUrl(url: String, baseUrl: String): Boolean {
        val value = url.trim()
        if (value.isBlank() || value.length > MAX_URL_CHARS) return false
        if (containsForbiddenUrlChars(value) || !isStrictHttpUrl(value)) return false
        if (rawAuthorityHasUserInfo(value)) return false
        val parsed = value.toHttpUrlOrNull() ?: return false
        if (parsed.host.isBlank() || parsed.username.isNotEmpty()) return false
        val baseHost = baseUrl.trim().toHttpUrlOrNull()?.host.orEmpty()
        return if (baseHost.isNotBlank()) {
            sameSiteHosts(parsed.host, baseHost)
        } else {
            !isNonPublicHost(parsed.host)
        }
    }
}

/**
 * A [Source] bound to one user/library-supplied WordPress site: a base URL
 * plus a [WpSiteConfig]. This is a class, not an object, so each configured
 * site gets its own instance; registration of instances (e.g. in `Sources`)
 * is left to the caller. The base URL is normalized once (trimmed, no
 * trailing slash) so home/search/detail joins are consistent.
 */
class GenericWordPressSource(
    baseUrl: String,
    val config: WpSiteConfig = WpSiteConfig(),
    override val id: SourceId = SourceId.GENERIC_WP,
) : Source {

    // Normalized once (trimmed, no trailing slash) so home/search/detail joins are consistent.
    // Loopback/link-local/metadata bases are rejected up front: a malicious or
    // misconfigured custom base must not let the scraper probe LAN/loopback
    // services on home/search. RFC1918 LAN servers remain allowed by design.
    val baseUrl: String = baseUrl.trim().trimEnd('/').let { cleaned ->
        val host = cleaned.toHttpUrlOrNull()?.host
        if (host != null) {
            require(!isLoopbackOrLinkLocal(host)) { "Refusing loopback/link-local base $host" }
        }
        cleaned
    }

    private fun isLoopbackOrLinkLocal(host: String): Boolean {
        val h = host.lowercase()
        if (h == "localhost" || h.endsWith(".localhost")) return true
        if (h.contains(':')) {
            // IPv6: loopback, unspecified, link-local and ULA literals.
            return h == "::1" || h == "::" || h.startsWith("fe80:") ||
                h.startsWith("fc") || h.startsWith("fd") ||
                h.startsWith("[::1]") || h.startsWith("[fe80:")
        }
        val b = parseIpv4ShortForm(host) ?: return false
        return b[0] == 127 || b[0] == 0 || (b[0] == 169 && b[1] == 254)
    }

    private fun parseIpv4ShortForm(host: String): IntArray? {
        // Same folding as Http.parseIpv4Literal's short forms (bare decimal /
        // hex / octal) so `http://2130706433/` can't slip through as an int.
        return host.split('.').let { parts ->
            if (parts.size == 1) {
                // bare decimal / hex / octal integer -> treat as inet_aton short form
                parseAtonPart(parts[0])?.let { v ->
                    intArrayOf(
                        ((v shr 24) and 0xFF).toInt(), ((v shr 16) and 0xFF).toInt(),
                        ((v shr 8) and 0xFF).toInt(), (v and 0xFF).toInt(),
                    )
                }
            } else if (parts.size == 4) {
                IntArray(4) { parts[it].toIntOrNull() ?: -1 }.takeIf { it.all { it in 0..255 } }
            } else null
        }
    }

    private fun parseAtonPart(p: String): Long? = when {
        p.isEmpty() -> null
        p.startsWith("0x", ignoreCase = true) -> p.substring(2).toLongOrNull(16)
        p.length > 1 && p[0] == '0' && p.all { it in '0'..'7' } -> p.toLongOrNull(8)
        p.all { it.isDigit() } -> p.toLongOrNull()
        else -> null
    }

    override suspend fun home(): List<MediaItem> {
        // Degrade like the other sources: a failed/non-2xx/challenged page is
        // an empty listing, not an exception or cards mined from an error page
        // (the default card selector includes bare `article`, which WP 404
        // templates are full of).
        val page = runCatching { Http.get(baseUrl, referer = "$baseUrl/") }.getOrNull()
            ?: return emptyList()
        if (page.code !in 200..299 || page.body.isBlank() || WpSiteParser.isChallengePage(page.body)) {
            return emptyList()
        }
        val effectiveBase = page.url.ifBlank { baseUrl }
        val doc = Jsoup.parse(page.body, effectiveBase)
        return WpSiteParser.parseCards(doc, effectiveBase, config, id)
    }

    override suspend fun search(query: String): List<MediaItem> {
        val url = WpSiteParser.buildSearchUrl(baseUrl, config, query)
        val page = runCatching { Http.get(url, referer = "$baseUrl/") }.getOrNull()
            ?: return emptyList()
        if (page.code !in 200..299 || page.body.isBlank() || WpSiteParser.isChallengePage(page.body)) {
            return emptyList()
        }
        val effectiveBase = page.url.ifBlank { url }
        val doc = Jsoup.parse(page.body, effectiveBase)
        return WpSiteParser.parseCards(doc, effectiveBase, config, id)
    }

    override suspend fun detail(item: MediaItem): MediaDetail {
        // Never fetch an item URL that is not a strict http(s) page on this
        // site's host: MediaItem.id can arrive from routing that string-
        // matches the base (`https://example.com@evil…` prefix), from a
        // document `<base>`, or from an externally built item.
        if (!WpSiteParser.isSafeDetailUrl(item.id, baseUrl)) return fallbackDetail(item)
        val page = runCatching { Http.get(item.id, referer = "$baseUrl/") }.getOrNull()
            ?: return fallbackDetail(item)
        if (page.code !in 200..299 || page.body.isBlank() || WpSiteParser.isChallengePage(page.body)) {
            return fallbackDetail(item)
        }
        val effectiveBase = page.url.ifBlank { item.id }
        // A redirect off this site's host (wrong mirror) must not supply
        // the detail's files/poster under this source's identity.
        if (baseUrl.toHttpUrlOrNull()?.host.isNullOrBlank().not() &&
            !WpSiteParser.isSameSiteUrl(effectiveBase, baseUrl)
        ) {
            return fallbackDetail(item)
        }
        val doc = Jsoup.parse(page.body, effectiveBase)
        return WpSiteParser.parseDetail(doc, item, effectiveBase, config)
    }

    private fun fallbackDetail(item: MediaItem): MediaDetail = MediaDetail(
        item = item,
        synopsis = item.overview,
        backdrop = item.backdrop ?: item.poster,
        files = emptyList(),
    )
}

/** Named presets. Deliberately domain-free: sites are supplied by users/libraries. */
object GenericWordPressPresets {
    val WORDPRESS_DEFAULT: WpSiteConfig = WpSiteConfig()
}
