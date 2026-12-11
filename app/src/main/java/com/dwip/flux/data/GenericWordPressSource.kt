package com.dwip.flux.data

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
     * keeping the first card seen for a given href.
     */
    fun parseCards(doc: Document, baseUrl: String, config: WpSiteConfig, source: SourceId): List<MediaItem> {
        val elements = runCatching { doc.select(config.cardSelector) }.getOrNull() ?: return emptyList()
        val seen = HashSet<String>()
        val items = mutableListOf<MediaItem>()

        for (element in elements) {
            val anchor = element.selectFirst("a[href]")
                ?: element.takeIf { it.tagName().equals("a", ignoreCase = true) && it.hasAttr("href") }
                ?: continue

            val rawHref = anchor.attr("href").trim()
            if (rawHref.isBlank() || isNonPageHref(rawHref)) continue
            val href = resolveUrl(anchor, "href", baseUrl)
            if (href.isBlank()) continue
            // A card whose first anchor is a magnet/data link resolves to a
            // non-http href: it is not a detail page Http.get could fetch, so
            // it must not become a MediaItem (mirrors Hdhub4uSource.parseCards).
            if (!href.startsWith("http", ignoreCase = true)) continue

            val img = element.selectFirst("img") ?: anchor.selectFirst("img")
            val title = resolveTitle(element, anchor, img, config)
            if (title.isBlank()) continue
            if (!seen.add(href)) continue

            val cardText = element.text()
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
        ).ifBlank { item.title }

        val ogImage = doc.selectFirst("meta[property=og:image]")?.let { meta ->
            resolveUrl(meta, "content", baseUrl)
                .takeIf { it.startsWith("http", ignoreCase = true) && isUsablePoster(it) }
        }
        val poster = ogImage ?: item.poster

        val paragraphs = doc.select("p").map { it.text().trim() }
        val synopsis = paragraphs.firstOrNull { it.length > 40 }
            ?: doc.selectFirst("meta[property=og:description]")?.attr("content")?.trim()?.takeIf { it.isNotBlank() }
            ?: doc.selectFirst("meta[name=description]")?.attr("content")?.trim()?.takeIf { it.isNotBlank() }
            ?: paragraphs.firstOrNull { it.isNotBlank() }

        val needles = config.detailLinkContains.map { it.trim() }.filter { it.isNotEmpty() }
        val seen = HashSet<String>()
        val files = mutableListOf<FileLink>()

        val containers = runCatching { doc.select(config.fileItemSelector) }.getOrNull().orEmpty()
        for (container in containers) {
            val containerText = container.text()
            val anchors = mutableListOf<Element>()
            if (container.tagName().equals("a", ignoreCase = true) && container.hasAttr("href")) {
                anchors += container
            }
            anchors += container.select("a[href]")

            for (anchor in anchors) {
                val rawHref = anchor.attr("href").trim()
                if (rawHref.isBlank() || isNonPageHref(rawHref)) continue
                val href = resolveUrl(anchor, "href", baseUrl)
                if (href.isBlank() || !href.startsWith("http", ignoreCase = true)) continue

                val anchorText = Util.cleanLabel(anchor.text())
                if (isSocialAnchor(href, anchorText)) continue

                val accepted = if (needles.isEmpty()) {
                    Util.isFileHost(href) || Util.isDirectMedia(href)
                } else {
                    needles.any { href.contains(it, ignoreCase = true) }
                }
                if (!accepted) continue
                if (!seen.add(href)) continue

                val labelText = Util.cleanLabel(containerText).ifBlank { anchorText }
                val combinedText = "$labelText $containerText $anchorText"
                val quality = Util.qualityOf(combinedText)
                val label = labelText.ifBlank { quality ?: Util.hostOf(href).ifBlank { "File" } }

                files += FileLink(
                    label = label,
                    url = href,
                    size = Util.sizeOf(combinedText),
                    quality = quality,
                    host = Util.hostOf(href),
                    sourceLabel = item.source.label.ifBlank { "Custom Site" },
                    likelyHevc10Bit = Util.isLikelyHevc10Bit(combinedText),
                )
            }
        }

        val sorted = files.sortedWith(Util.fileComparator(decodes4kMain10 = true))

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
        val lower = body.lowercase()
        return "<title>just a moment" in lower ||
            "attention required! | cloudflare" in lower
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

        return Util.cleanTitle(rawTitle.orEmpty())
    }

    private fun posterFromImg(img: Element?, baseUrl: String, config: WpSiteConfig): String? {
        if (img == null) return null
        for (attr in config.posterAttrs) {
            if (attr.isBlank()) continue
            // Check the raw attribute first so an empty src="" cannot
            // resolve to the base URL itself.
            val raw = img.attr(attr).trim()
            if (!isUsablePoster(raw)) continue
            val resolved = resolveUrl(img, attr, baseUrl)
            if (isUsablePoster(resolved) && resolved.startsWith("http", ignoreCase = true)) return resolved
            if (raw.startsWith("http", ignoreCase = true)) return raw
        }
        return null
    }

    private fun isUsablePoster(value: String): Boolean {
        if (value.isBlank()) return false
        val lower = value.lowercase()
        if (lower.startsWith("data:")) return false
        return posterBadTokens.none { lower.contains(it) }
    }

    private fun isNonPageHref(rawHref: String): Boolean {
        val lower = rawHref.trim().lowercase()
        return lower.startsWith("#") ||
            lower.startsWith("javascript:") ||
            lower.startsWith("mailto:") ||
            lower.startsWith("tel:")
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
     * never resolve to the base URL itself).
     */
    private fun resolveUrl(element: Element, attr: String, baseUrl: String): String {
        val raw = element.attr(attr).trim()
        if (raw.isBlank()) return ""
        val abs = runCatching { element.absUrl(attr).trim() }.getOrDefault("")
        if (abs.startsWith("http://", ignoreCase = true) || abs.startsWith("https://", ignoreCase = true)) {
            return abs
        }
        if (raw.startsWith("http://", ignoreCase = true) || raw.startsWith("https://", ignoreCase = true)) {
            return raw
        }
        val base = baseUrl.trim().ifBlank { runCatching { element.baseUri().trim() }.getOrDefault("") }
        if (base.isNotBlank()) {
            runCatching { URI(base).resolve(raw).toString() }.getOrNull()?.let { resolved ->
                if (resolved.startsWith("http", ignoreCase = true)) return resolved
            }
        }
        return abs.ifBlank { raw }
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
    val baseUrl: String = baseUrl.trim().trimEnd('/')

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
        val page = runCatching { Http.get(item.id, referer = "$baseUrl/") }.getOrNull()
            ?: return fallbackDetail(item)
        if (page.code !in 200..299 || page.body.isBlank() || WpSiteParser.isChallengePage(page.body)) {
            return fallbackDetail(item)
        }
        val effectiveBase = page.url.ifBlank { item.id }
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
