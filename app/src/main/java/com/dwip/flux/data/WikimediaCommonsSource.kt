package com.dwip.flux.data

import org.json.JSONObject
import java.net.URLDecoder
import java.net.URLEncoder

/**
 * Wikimedia Commons — public-domain / CC educational videos via the Commons
 * MediaWiki API (https://commons.wikimedia.org/w/api.php).
 *
 * Search uses `generator=search` in the File namespace (6) with
 * `gsrsearch=<terms> filetype:video`; `home()` is the bare `filetype:video`
 * search (Commons relevance order, no extra sort). Detail fetches a single
 * file by its page title (`titles=File:...`, stored raw in [MediaItem.id])
 * and plays the best transcoded derivative as a direct link.
 *
 * Requests go through [Http.get], which already sends the shared browser
 * `User-Agent` ([Http.UA]); `Http.get` offers no per-request header override,
 * so a descriptive Commons-specific UA cannot be supplied from here.
 */
object WikimediaCommonsSource : Source {
    override val id = SourceId.WIKIMEDIA

    private const val API_BASE = "https://commons.wikimedia.org/w/api.php"
    private const val HOME_LIMIT = 20
    private const val SEARCH_LIMIT = 20
    private const val MAX_LIMIT = 50
    private const val THUMB_WIDTH = 640
    private const val MAX_DERIVATIVE_WIDTH = 1920
    private const val FILE_PREFIX = "File:"
    private val WHITESPACE_REGEX = Regex("\\s+")
    private const val MAX_PAGES = 1000
    private const val MAX_INFOS = 1000

    override suspend fun home(): List<MediaItem> = fetchSearch(homeQuery(), HOME_LIMIT)

    override suspend fun search(query: String): List<MediaItem> {
        val q = query.trim()
        if (q.isBlank()) return emptyList()
        return fetchSearch(searchQueryFor(q), SEARCH_LIMIT)
    }

    override suspend fun detail(item: MediaItem): MediaDetail {
        val rawTitle = item.id.trim()
        if (rawTitle.isBlank()) return fallbackDetail(item)
        // MediaItem.id is the raw File: title from search; tolerate a bare
        // filename by prefixing File: before the titles= lookup.
        val title = if (rawTitle.startsWith(FILE_PREFIX, ignoreCase = true)) {
            rawTitle
        } else {
            "$FILE_PREFIX$rawTitle"
        }
        val page = runCatching { Http.get(buildDetailUrl(title), acceptJson = true) }.getOrNull()
            ?: return fallbackDetail(item)
        if (page.code !in 200..299 || page.body.isBlank()) return fallbackDetail(item)
        return parseDetailJson(page.body, item, item)
    }

    private suspend fun fetchSearch(gsrsearch: String, limit: Int): List<MediaItem> {
        if (gsrsearch.isBlank()) return emptyList()
        val page = runCatching { Http.get(buildSearchUrl(gsrsearch, limit), acceptJson = true) }.getOrNull()
            ?: return emptyList()
        if (page.code !in 200..299 || page.body.isBlank()) return emptyList()
        return parseSearchJson(page.body)
    }

    internal fun homeQuery(): String = "filetype:video"

    internal fun searchQueryFor(query: String): String {
        val q = query.trim()
        if (q.isBlank()) return homeQuery()
        return if (q.contains("filetype:video", ignoreCase = true)) q else "$q filetype:video"
    }

    /**
     * [query] is the complete `gsrsearch` expression (see [homeQuery] /
     * [searchQueryFor]); it is encoded as ONE parameter value so spaces or
     * `&` in user terms can never split into extra parameters.
     */
    internal fun buildSearchUrl(query: String, limit: Int = SEARCH_LIMIT): String {
        val safeLimit = limit.coerceIn(1, MAX_LIMIT)
        return "$API_BASE?action=query" +
            "&generator=search" +
            "&gsrsearch=${encode(query.trim())}" +
            "&gsrnamespace=6" +
            "&gsrlimit=$safeLimit" +
            "&prop=imageinfo" +
            "&iiprop=${encode("url|size|mime|thumburl|extmetadata")}" +
            "&iiextmetadatafilter=ImageDescription" +
            "&iiurlwidth=$THUMB_WIDTH" +
            "&format=json"
    }

    internal fun buildDetailUrl(title: String): String =
        "$API_BASE?action=query" +
            "&prop=imageinfo" +
            "&iiprop=${encode("url|size|mime|thumburl|derivatives|extmetadata")}" +
            "&titles=${encode(title.trim())}" +
            "&format=json"

    internal fun parseSearchJson(json: String): List<MediaItem> {
        val out = mutableListOf<MediaItem>()
        runCatching {
            val pages = JSONObject(json).optJSONObject("query")?.optJSONObject("pages")
                ?: return@runCatching
            // `pages` is an object keyed by pageid. Generator search stamps
            // each page with its relevance `index`; sort by it (stable, so
            // pages without an index keep wire order).
            val entries = mutableListOf<Pair<Int, JSONObject>>()
            val keys = pages.keys()
            while (keys.hasNext()) {
                val page = pages.optJSONObject(keys.next()) ?: continue
                entries += (page.optTolerantInt("index", Int.MAX_VALUE) to page)
                if (entries.size >= MAX_PAGES) break
            }
            for ((_, page) in entries.sortedBy { it.first }) {
                if (page.optBoolean("missing", false)) continue
                val rawTitle = page.optString("title").trim()
                if (rawTitle.isBlank()) continue
                val infos = page.optJSONArray("imageinfo") ?: continue
                var chosenInfo: JSONObject? = null
                var chosenUrl: String? = null
                for (i in 0 until minOf(infos.length(), MAX_INFOS)) {
                    val info = infos.optJSONObject(i) ?: continue
                    val url = info.optString("url").trim()
                        .takeIf { it.startsWith("http", ignoreCase = true) } ?: continue
                    val mime = info.optString("mime").trim()
                    if (mime.isNotBlank() && !mime.startsWith("video/", ignoreCase = true)) continue
                    chosenInfo = info
                    chosenUrl = url
                    break
                }
                val info = chosenInfo ?: continue
                val url = chosenUrl ?: continue
                // For videos the imageinfo thumb is a poster frame.
                val poster = info.optString("thumburl").trim()
                    .takeIf { it.startsWith("http", ignoreCase = true) } ?: url
                out += MediaItem(
                    id = rawTitle,
                    title = displayTitleFor(rawTitle),
                    poster = poster,
                    source = SourceId.WIKIMEDIA,
                    year = null,
                    kind = MediaKind.UNKNOWN,
                    overview = descriptionOf(info),
                )
            }
        }
        return out
    }

    internal data class DerivativePick(
        val url: String,
        val width: Int,
        val height: Int,
        val sizeBytes: Long,
        val isMp4: Boolean,
    )

    /**
     * Derivative rule (mp4-first, then largest <= [MAX_DERIVATIVE_WIDTH]):
     * 1. the largest-width mp4 derivative at most 1920w wide;
     * 2. else the largest-width webm derivative at most 1920w wide;
     * 3. else the original file (`imageinfo.url`).
     *
     * [DerivativePick.sizeBytes] is the derivative's own `size` when the API
     * supplies one (real Commons derivatives usually omit it, yielding 0 =
     * unknown, so callers must not misattribute the original's size); the
     * original-file fallback uses `imageinfo.size`.
     */
    internal fun selectBestDerivative(imageinfo: JSONObject): DerivativePick? {
        val candidates = mutableListOf<DerivativePick>()
        val derivatives = imageinfo.optJSONArray("derivatives")
        if (derivatives != null) {
            for (i in 0 until minOf(derivatives.length(), MAX_INFOS)) {
                val d = derivatives.optJSONObject(i) ?: continue
                var src = d.optString("src").trim()
                if (src.isBlank()) src = d.optString("url").trim()
                if (!src.startsWith("http", ignoreCase = true)) continue
                val width = d.optTolerantInt("width", 0)
                if (width > MAX_DERIVATIVE_WIDTH) continue
                val path = src.substringBefore('?').substringBefore('#').lowercase()
                val type = d.optString("type").trim().lowercase()
                val isMp4 = path.endsWith(".mp4") || type.contains("mp4")
                val isWebm = path.endsWith(".webm") || type.contains("webm")
                if (!isMp4 && !isWebm) continue
                candidates += DerivativePick(
                    url = src,
                    width = width,
                    height = d.optTolerantInt("height", 0),
                    sizeBytes = d.optTolerantLong("size", 0L),
                    isMp4 = isMp4,
                )
            }
        }
        val byWidthThenHeight = compareBy<DerivativePick> { it.width }.thenBy { it.height }
        candidates.filter { it.isMp4 }.maxWithOrNull(byWidthThenHeight)?.let { return it }
        candidates.filter { !it.isMp4 }.maxWithOrNull(byWidthThenHeight)?.let { return it }

        val originalUrl = imageinfo.optString("url").trim()
            .takeIf { it.startsWith("http", ignoreCase = true) } ?: return null
        val originalPath = originalUrl.substringBefore('?').substringBefore('#').lowercase()
        return DerivativePick(
            url = originalUrl,
            width = imageinfo.optTolerantInt("width", 0),
            height = imageinfo.optTolerantInt("height", 0),
            sizeBytes = imageinfo.optTolerantLong("size", 0L),
            isMp4 = originalPath.endsWith(".mp4"),
        )
    }

    /** Best playable URL and its size in bytes (0 when unknown); see [selectBestDerivative]. */
    internal fun pickBestDerivative(imageinfo: JSONObject): Pair<String, Long>? =
        selectBestDerivative(imageinfo)?.let { it.url to it.sizeBytes }

    internal fun parseDetailJson(json: String, fallback: MediaItem): MediaDetail =
        parseDetailJson(json, fallback, fallback)

    internal fun parseDetailJson(json: String, fallback: MediaItem, itemForTitle: MediaItem): MediaDetail {
        val root = runCatching { JSONObject(json) }.getOrNull() ?: return fallbackDetail(fallback)
        val pages = root.optJSONObject("query")?.optJSONObject("pages") ?: return fallbackDetail(fallback)

        var page: JSONObject? = null
        val keys = pages.keys()
        var scanned = 0
        while (keys.hasNext()) {
            val candidate = pages.optJSONObject(keys.next()) ?: continue
            if (++scanned > MAX_PAGES) break
            if (candidate.optBoolean("missing", false)) continue
            if (page == null) page = candidate
            if (candidate.optJSONArray("imageinfo") != null) {
                page = candidate
                break
            }
        }
        val pageObj = page ?: return fallbackDetail(fallback)
        val info = pageObj.optJSONArray("imageinfo")?.optJSONObject(0) ?: return fallbackDetail(fallback)
        val mime = info.optString("mime").trim()
        if (mime.isNotBlank() && !mime.startsWith("video/", ignoreCase = true)) {
            return fallbackDetail(fallback)
        }

        val pageTitle = pageObj.optString("title").trim()
        val rawTitle = when {
            pageTitle.isNotBlank() -> pageTitle
            itemForTitle.id.isNotBlank() -> itemForTitle.id.trim()
            else -> fallback.id
        }
        val displayTitle = when {
            pageTitle.isNotBlank() -> displayTitleFor(pageTitle)
            itemForTitle.title.isNotBlank() -> itemForTitle.title
            else -> displayTitleFor(rawTitle)
        }
        val originalUrl = info.optString("url").trim()
            .takeIf { it.startsWith("http", ignoreCase = true) }
        val poster = info.optString("thumburl").trim()
            .takeIf { it.startsWith("http", ignoreCase = true) } ?: originalUrl ?: fallback.poster
        val synopsis = descriptionOf(info) ?: fallback.overview

        val enriched = fallback.copy(
            id = rawTitle.takeIf { it.isNotBlank() } ?: fallback.id,
            title = displayTitle.takeIf { it.isNotBlank() } ?: fallback.title,
            poster = poster,
            source = SourceId.WIKIMEDIA,
            kind = MediaKind.UNKNOWN,
            overview = synopsis,
            backdrop = fallback.backdrop ?: poster,
        )

        val files = selectBestDerivative(info)?.let { pick ->
            val filename = filenameOf(pick.url).takeIf { it.isNotBlank() } ?: enriched.title
            listOf(
                FileLink(
                    label = filename,
                    url = pick.url,
                    size = Util.formatBytes(pick.sizeBytes),
                    quality = qualityForHeight(pick.height, filename),
                    host = Util.hostOf(pick.url).takeIf { it.isNotBlank() } ?: "commons.wikimedia.org",
                    sourceLabel = "Wikimedia Commons",
                    directUrl = pick.url,
                )
            )
        } ?: emptyList()

        return MediaDetail(
            item = enriched,
            synopsis = synopsis,
            backdrop = poster ?: fallback.backdrop ?: fallback.poster,
            files = files,
        )
    }

    internal fun qualityForHeight(height: Int, filename: String): String? = when {
        height >= 1080 -> "1080p"
        height >= 720 -> "720p"
        height >= 480 -> "480p"
        height >= 360 -> "360p"
        else -> Util.qualityOf(filename)
    }

    internal fun stripHtmlToPlainText(html: String?): String? {
        if (html.isNullOrBlank()) return null
        // Strip tags first (to spaces) so escaped &lt;...&gt; stays text, then
        // unescape the basic entities; &amp; goes last to avoid double-unescaping.
        val unescaped = stripHtmlTags(html)
            .replace("&nbsp;", " ")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&#x27;", "'")
            .replace("&apos;", "'")
            .replace("&amp;", "&")
        val cleaned = WHITESPACE_REGEX.replace(unescaped, " ").trim()
        return cleaned.takeIf { it.isNotBlank() }
    }

    /**
     * Linear tag strip with the same semantics as the old
     * `<[^>]+>` regex (a tag is `<`, at least one non-`>` char, then
     * `>`; replaced by one space), without the regex backtracking: on
     * repeated unclosed `<` segments the regex rescans to end-of-text
     * per `<`, which is quadratic on adversarial descriptions.
     */
    private fun stripHtmlTags(html: String): String {
        val out = StringBuilder()
        var i = 0
        while (i < html.length) {
            val c = html[i]
            if (c == '<') {
                val end = html.indexOf('>', i + 1)
                if (end > i + 1) {
                    out.append(' ')
                    i = end + 1
                    continue
                }
                // "<>" (empty) or unclosed "<": not a tag match; keep literal.
            }
            out.append(c)
            i++
        }
        return out.toString()
    }

    internal fun filenameOf(url: String): String {
        val segment = url.substringBefore('#').substringBefore('?').substringAfterLast('/').trim()
        if (segment.isBlank()) return url.trim()
        // '+' is a literal in a path segment, not a space: protect it before decoding.
        val decoded = runCatching { URLDecoder.decode(segment.replace("+", "%2B"), "UTF-8") }
            .getOrDefault(segment)
        return decoded.trim().takeIf { it.isNotBlank() } ?: segment
    }

    private fun displayTitleFor(rawTitle: String): String {
        val withoutPrefix = if (rawTitle.startsWith(FILE_PREFIX, ignoreCase = true)) {
            rawTitle.substring(FILE_PREFIX.length)
        } else {
            rawTitle
        }
        val cleaned = withoutPrefix.replace('_', ' ').trim()
        return cleaned.takeIf { it.isNotBlank() } ?: rawTitle.trim()
    }

    private fun descriptionOf(info: JSONObject): String? {
        val value = info.optJSONObject("extmetadata")
            ?.optJSONObject("ImageDescription")
            ?.optString("value") ?: return null
        return stripHtmlToPlainText(value)
    }

    private fun fallbackDetail(item: MediaItem): MediaDetail = MediaDetail(
        item = item,
        synopsis = item.overview,
        backdrop = item.backdrop ?: item.poster,
        files = emptyList(),
    )

    // URLEncoder is form-encoding (space='+'); query values here need %20.
    private fun encode(value: String): String =
        URLEncoder.encode(value, "UTF-8").replace("+", "%20")
}
