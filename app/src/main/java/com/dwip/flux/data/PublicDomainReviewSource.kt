package com.dwip.flux.data

import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import java.net.URLDecoder
import java.net.URLEncoder

/**
 * Public Domain Review (publicdomainreview.org) — public-domain films via the
 * site's WordPress REST API.
 *
 * Endpoint decision (kept simple and predictable): home/search/detail use the
 * generic WP posts endpoint (`GET /posts`, `GET /posts/{id}`) instead of
 * `GET /search?...&subtype=film` or a guessed custom post type such as
 * `/film`. WP search `subtype` values and any custom post-type registration
 * are site-specific and unknown here; guessing could yield nothing with no way
 * for the caller to tell why.
 *
 * Caveat: if PDR exposes films only under a custom post type that is not
 * `post`, `/posts` returns editorial posts *about* films (whose content may
 * still link/embed the films) and film-only entries would be missed until the
 * endpoint is switched. The parser below is deliberately tolerant of the
 * shapes WP/Yoast/ACF actually return so that switch stays small.
 *
 * IDs: [MediaItem.id] is the numeric WP post id as a string, because
 * `detail()` must rebuild `/posts/{id}`. The canonical post `link` is not
 * stored ([MediaItem] has no link field); it is only used as the Jsoup base
 * URI when resolving relative URLs inside one detail response.
 */
object PublicDomainReviewSource : Source {
    override val id = SourceId.PDREVIEW

    const val BASE = "https://publicdomainreview.org/wp-json/wp/v2"

    /** `_fields` projection sent on list requests. */
    const val FIELDS = "id,title,content,excerpt,link,date,acf,yoast_head_json"

    /** Alias for [FIELDS]. */
    const val POST_FIELDS = FIELDS

    private const val SITE_ROOT = "https://publicdomainreview.org"
    private const val SOURCE_LABEL = "Public Domain Review"
    private const val HOME_PER_PAGE = 20
    private const val SEARCH_PER_PAGE = 20

    private val VIDEO_EXTENSIONS = listOf(
        ".mp4", ".webm", ".mkv", ".mov", ".m4v", ".ogv", ".avi", ".mpg", ".mpeg", ".m3u8",
    )
    private val NON_VIDEO_EXTENSIONS = listOf(
        ".zip", ".rar", ".7z", ".tar", ".gz", ".bz2", ".pdf", ".txt", ".md",
        ".jpg", ".jpeg", ".png", ".gif", ".webp", ".svg", ".srt", ".vtt", ".ass", ".torrent",
    )
    private val ACF_POSTER_KEYS = listOf("poster", "film_poster", "image")
    private val TRAILING_PAREN_YEAR = Regex("""\(((?:18|19|20)\d{2})\)\s*$""")
    // Util.yearOf only recognises 19xx/20xx, but half this catalog predates
    // 1900: an 18xx film year must still beat the WP publish date fallback.
    private val TITLE_YEAR = Regex("""(?<![0-9])((?:18|19|20)\d{2})(?![0-9])""")
    private val POST_ID_IN_URL = Regex("""(?:/posts?/|post=|p=)(\d+)""")
    private val WHITESPACE_REGEX = Regex("\\s+")
    private const val MAX_POSTS = 1000
    // stripHtml feeds titles/excerpts and the 300-char overview fallback;
    // capping the parsed fragment bounds the repeated Jsoup parses of
    // full post content (once here, once for the poster) per post.
    private const val MAX_STRIP_HTML_CHARS = 65_536
    private const val MAX_ACF_DEPTH = 32

    override suspend fun home(): List<MediaItem> = fetchPosts(postsUrl(null, HOME_PER_PAGE))

    override suspend fun search(query: String): List<MediaItem> {
        val q = query.trim()
        if (q.isBlank()) return emptyList()
        return fetchPosts(postsUrl(q, SEARCH_PER_PAGE))
    }

    override suspend fun detail(item: MediaItem): MediaDetail {
        val postId = extractPostId(item.id) ?: return fallbackDetail(item)
        val page = runCatching { Http.get(postUrl(postId), acceptJson = true) }.getOrNull()
            ?: return fallbackDetail(item)
        if (page.code !in 200..299 || page.body.isBlank()) return fallbackDetail(item)
        return parsePostDetailJson(page.body, item)
    }

    private suspend fun fetchPosts(url: String): List<MediaItem> {
        val page = runCatching { Http.get(url, acceptJson = true) }.getOrNull()
            ?: return emptyList()
        if (page.code !in 200..299 || page.body.isBlank()) return emptyList()
        return parsePostsJson(page.body)
    }

    internal fun postsUrl(search: String? = null, perPage: Int = 20): String {
        val q = search?.trim().orEmpty()
        val searchParam = if (q.isBlank()) "" else "search=${encode(q)}&"
        return "$BASE/posts?${searchParam}per_page=${perPage.coerceIn(1, 100)}&_fields=$FIELDS"
    }

    internal fun postUrl(id: String): String = "$BASE/posts/${encode(id.trim())}"

    internal fun postUrl(id: Int): String = postUrl(id.toString())

    internal fun postUrl(id: Long): String = postUrl(id.toString())

    /**
     * Numeric WP post id from an [MediaItem.id], or from a legacy/foreign URL
     * that embeds one (`.../posts/123`, `?post=123`, `?p=123`). Null if none.
     */
    internal fun extractPostId(raw: String?): String? {
        val value = raw?.trim().orEmpty()
        if (value.isBlank()) return null
        if (value.all { it.isDigit() }) {
            return value.toLongOrNull()?.takeIf { it > 0 }?.toString()
        }
        return POST_ID_IN_URL.find(value)?.groupValues?.get(1)
            ?.toLongOrNull()?.takeIf { it > 0 }?.toString()
    }

    internal fun stripHtml(html: String?): String {
        if (html.isNullOrBlank()) return ""
        val text = runCatching {
            Jsoup.parseBodyFragment(html.take(MAX_STRIP_HTML_CHARS)).text()
        }.getOrDefault("")
        return collapseWhitespace(text)
    }

    /**
     * Parses a WP `/posts` JSON array. Posts without a usable numeric id or a
     * non-blank title are skipped; anything malformed yields an empty list.
     */
    internal fun parsePostsJson(json: String): List<MediaItem> {
        val out = mutableListOf<MediaItem>()
        runCatching {
            val arr = JSONArray(json)
            for (i in 0 until minOf(arr.length(), MAX_POSTS)) {
                val obj = arr.optJSONObject(i) ?: continue
                val item = runCatching { parsePostObject(obj) }.getOrNull() ?: continue
                out += item
            }
        }
        return out
    }

    /**
     * Parses a single WP post object (`GET /posts/{id}`) into a [MediaDetail]
     * enriching [fallback]. Files come from `content.rendered`: direct video
     * (`<source>`/`<video src>`, archive.org download links, any anchor ending
     * in a video extension) sorted first, then iframe video embeds as
     * external-only links. Synopsis is the content paragraphs joined with a
     * blank line and truncated to 600 chars, falling back to the parsed
     * excerpt and then to [fallback] overview.
     */
    internal fun parsePostDetailJson(json: String, fallback: MediaItem): MediaDetail {
        val root = runCatching { JSONObject(json) }.getOrNull() ?: return fallbackDetail(fallback)
        if (!root.has("id") && !root.has("title") && !root.has("content") && !root.has("excerpt")) {
            return fallbackDetail(fallback)
        }

        val parsed = runCatching { parsePostObject(root) }.getOrNull()
        val contentHtml = renderedText(root.opt("content")).orEmpty()
        val baseUri = root.optString("link").trim()
            .takeIf { it.startsWith("http") } ?: "$SITE_ROOT/"
        val doc: Document? = if (contentHtml.isBlank()) {
            null
        } else {
            runCatching { Jsoup.parseBodyFragment(contentHtml, baseUri) }.getOrNull()
        }

        val paragraphs = doc?.select("p")
            ?.map { collapseWhitespace(it.text()) }
            ?.filter { it.isNotBlank() }
            .orEmpty()
        val synopsisFromContent = paragraphs.joinToString("\n\n").take(600).takeIf { it.isNotBlank() }
        val synopsis = synopsisFromContent ?: parsed?.overview ?: fallback.overview

        val enriched = fallback.copy(
            id = parsed?.id ?: fallback.id,
            title = parsed?.title ?: fallback.title,
            poster = parsed?.poster ?: fallback.poster,
            source = SourceId.PDREVIEW,
            year = parsed?.year ?: fallback.year,
            kind = MediaKind.MOVIE,
            backdrop = parsed?.poster ?: fallback.backdrop,
            overview = synopsis,
            rawType = parsed?.rawType ?: fallback.rawType,
        )

        return MediaDetail(
            item = enriched,
            synopsis = synopsis,
            backdrop = enriched.poster ?: enriched.backdrop ?: fallback.backdrop ?: fallback.poster,
            files = doc?.let { extractFiles(it) } ?: emptyList(),
        )
    }

    private fun parsePostObject(obj: JSONObject): MediaItem? {
        val postId = postIdOf(obj) ?: return null
        val title = stripHtml(renderedText(obj.opt("title"))).takeIf { it.isNotBlank() } ?: return null
        val contentHtml = renderedText(obj.opt("content")).orEmpty()
        val excerptHtml = renderedText(obj.opt("excerpt")).orEmpty()
        val overview = stripHtml(excerptHtml).take(300).takeIf { it.isNotBlank() }
            ?: stripHtml(contentHtml).take(300).takeIf { it.isNotBlank() }
        val rawType = obj.optString("type").trim()
            .takeIf { it.isNotBlank() && it != "null" } ?: "post"

        return MediaItem(
            id = postId,
            title = title,
            // Poster priority: Yoast og_image, then ACF poster-ish fields,
            // then the first <img> in the content.
            poster = ogImageUrl(obj) ?: acfPosterUrl(obj) ?: contentPosterUrl(contentHtml),
            source = SourceId.PDREVIEW,
            year = postYear(title, obj.optString("date")),
            kind = MediaKind.MOVIE,
            overview = overview,
            rawType = rawType,
        )
    }

    private fun postIdOf(obj: JSONObject): String? = when (val value = obj.opt("id")) {
        is Number -> value.toLong().takeIf { it > 0 }?.toString()
        is String -> extractPostId(value)
        else -> extractPostId(obj.optString("id").takeIf { it.isNotBlank() && it != "null" })
    }

    /** `title`/`content`/`excerpt` are `{rendered: ...}` objects, tolerantly also plain strings. */
    private fun renderedText(value: Any?): String? = when (value) {
        is JSONObject -> value.optString("rendered").takeIf { it.isNotBlank() && it != "null" }
        is String -> value.takeIf { it.isNotBlank() && it != "null" }
        else -> null
    }

    private fun ogImageUrl(obj: JSONObject): String? {
        val yoast = obj.optJSONObject("yoast_head_json") ?: return null
        val images = yoast.optJSONArray("og_image") ?: return null
        for (i in 0 until minOf(images.length(), MAX_POSTS)) {
            val fromObject = images.optJSONObject(i)?.optString("url")?.trim().orEmpty()
            if (fromObject.startsWith("http")) return fromObject
            val fromString = images.optString(i).trim()
            if (fromString.startsWith("http")) return fromString
        }
        return null
    }

    private fun acfPosterUrl(obj: JSONObject): String? {
        // optJSONObject is null when ACF returns `false` for posts with no fields.
        val acf = obj.optJSONObject("acf") ?: return null
        for (key in ACF_POSTER_KEYS) {
            urlFromAcfValue(acf.opt(key))?.let { return it }
        }
        return null
    }

    private fun urlFromAcfValue(value: Any?): String? = urlFromAcfValue(value, 0)

    // Depth-capped: a pathologically nested ACF array would otherwise
    // recurse once per nesting level on attacker-controlled JSON.
    private fun urlFromAcfValue(value: Any?, depth: Int): String? {
        if (depth > MAX_ACF_DEPTH) return null
        return when (value) {
            is String -> value.trim().takeIf { it.startsWith("http") }
            is JSONObject -> value.optString("url").trim().takeIf { it.startsWith("http") }
            is JSONArray -> {
                var found: String? = null
                for (i in 0 until minOf(value.length(), MAX_POSTS)) {
                    found = urlFromAcfValue(value.opt(i), depth + 1)
                    if (found != null) break
                }
                found
            }
            else -> null
        }
    }

    private fun contentPosterUrl(contentHtml: String): String? {
        if (contentHtml.isBlank()) return null
        // First <img> is sought; parsing a bounded prefix suffices.
        val doc = runCatching {
            Jsoup.parseBodyFragment(contentHtml.take(MAX_STRIP_HTML_CHARS), "$SITE_ROOT/")
        }.getOrNull() ?: return null
        for (img in doc.select("img")) {
            for (attr in listOf("src", "data-src", "data-lazy-src")) {
                val abs = img.absUrl(attr).trim()
                if (abs.startsWith("http")) return abs
                val raw = img.attr(attr).trim()
                if (raw.startsWith("http")) return raw
            }
        }
        return null
    }

    /**
     * Year priority: trailing parenthesised year in the title (the film year
     * PDR puts in titles like "Title (1968)"), then any year in the title,
     * then the WP post `date` prefix. Note the date is the *publish* date,
     * so it is only a last-resort fallback.
     */
    private fun postYear(title: String, date: String): String? {
        TRAILING_PAREN_YEAR.find(title)?.groupValues?.get(1)?.let { return it }
        TITLE_YEAR.find(title)?.groupValues?.get(1)?.let { return it }
        Util.yearOf(date.trim().take(4))?.let { return it }
        return Util.yearOf(date)
    }

    private fun extractFiles(doc: Document): List<FileLink> {
        val seen = mutableSetOf<String>()
        val directs = mutableListOf<FileLink>()
        val embeds = mutableListOf<FileLink>()

        fun addDirect(rawUrl: String, labelHint: String?) {
            val url = rawUrl.trim()
            if (url.isBlank() || !seen.add(url)) return
            val label = directLabel(url, labelHint)
            directs += FileLink(
                label = label,
                url = url,
                quality = Util.qualityOf("$label $url"),
                host = Util.hostOf(url),
                sourceLabel = SOURCE_LABEL,
                directUrl = url,
                directIsHls = pathOf(url).lowercase().endsWith(".m3u8"),
            )
        }

        // Direct <video>/<source> files, in document order.
        doc.select("source[src], video[src]").forEach { el ->
            val src = el.absUrl("src").ifBlank { el.attr("src") }.trim()
            if (src.isNotBlank() && isVideoFile(src)) addDirect(src, null)
        }

        // Anchors: archive.org download links (no trailing-slash directory
        // listing, no known non-video extension), or any link ending in a
        // video extension.
        doc.select("a[href]").forEach { anchor ->
            val href = anchor.absUrl("href").ifBlank { anchor.attr("href") }.trim()
            if (href.isBlank()) return@forEach
            val isArchiveDownload = href.contains("archive.org/download/", ignoreCase = true)
            val isArchiveFile = isArchiveDownload &&
                !pathOf(href).endsWith("/") &&
                !hasNonVideoExtension(href)
            if (!isArchiveFile && !isVideoFile(href)) return@forEach
            addDirect(href, anchor.text())
        }

        // Iframe video embeds (Vimeo/YouTube/Dailymotion, archive.org embeds,
        // or any `/embed/` path) become external-only links.
        doc.select("iframe[src]").forEach { frame ->
            val src = frame.absUrl("src").ifBlank { frame.attr("src") }.trim()
            if (src.isBlank() || !isVideoEmbed(src) || !seen.add(src)) return@forEach
            embeds += FileLink(
                label = embedLabel(src),
                url = src,
                host = Util.hostOf(src),
                sourceLabel = SOURCE_LABEL,
                externalUrl = src,
            )
        }

        return directs + embeds
    }

    private fun directLabel(url: String, labelHint: String?): String {
        val hint = labelHint?.let { collapseWhitespace(it) }?.takeIf { it.isNotBlank() }
        if (hint != null) return hint
        return fileNameOf(url) ?: "Direct video"
    }

    private fun fileNameOf(url: String): String? {
        val segment = pathOf(url).substringAfterLast('/').trim()
        if (segment.isBlank()) return null
        // URLDecoder also turns '+' into a space; harmless for display labels.
        return runCatching { URLDecoder.decode(segment, "UTF-8") }.getOrDefault(segment)
            .takeIf { it.isNotBlank() }
    }

    private fun isVideoFile(url: String): Boolean {
        val path = pathOf(url).lowercase()
        return VIDEO_EXTENSIONS.any { path.endsWith(it) }
    }

    private fun hasNonVideoExtension(url: String): Boolean {
        val path = pathOf(url).lowercase()
        return NON_VIDEO_EXTENSIONS.any { path.endsWith(it) }
    }

    private fun pathOf(url: String): String =
        url.substringBefore('#').substringBefore('?')

    private fun isVideoEmbed(url: String): Boolean {
        val host = Util.hostOf(url).lowercase()
        if (host.isBlank()) return false
        val path = pathOf(url).lowercase()
        return host.contains("vimeo") ||
            host.contains("youtube") ||
            host == "youtu.be" ||
            host.endsWith(".youtu.be") ||
            host.contains("dailymotion") ||
            (host.contains("archive.org") && path.contains("/embed")) ||
            path.contains("/embed/")
    }

    private fun embedLabel(url: String): String {
        val host = Util.hostOf(url).lowercase()
        return when {
            host.contains("youtube") || host.contains("youtu.be") -> "YouTube embed"
            host.contains("vimeo") -> "Vimeo embed"
            host.contains("archive.org") -> "Internet Archive embed"
            host.contains("dailymotion") -> "Dailymotion embed"
            else -> "Embedded video"
        }
    }

    private fun fallbackDetail(item: MediaItem): MediaDetail = MediaDetail(
        item = item,
        synopsis = item.overview,
        backdrop = item.backdrop ?: item.poster,
        files = emptyList(),
    )

    private fun collapseWhitespace(text: String): String =
        // &nbsp; decodes to U+00A0, which \s does not match.
        text.replace('\u00A0', ' ').replace(WHITESPACE_REGEX, " ").trim()

    // URLEncoder is form-encoding (space='+'); use %20 so decoded query
    // segments round-trip and match the ArchiveOrgSource convention.
    private fun encode(value: String): String =
        URLEncoder.encode(value, "UTF-8").replace("+", "%20")
}
