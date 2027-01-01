package com.dwip.flux.data

import okio.ByteString.Companion.decodeBase64
import org.json.JSONObject
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.net.URLEncoder
import java.util.Calendar
import java.util.regex.Pattern

object Hdhub4uSource : Source {
    override val id = SourceId.HDHUB4U

    private const val PRIMARY = "https://new17.hdhub4u.cl/"
    private const val CDN_HOST_API = "https://cdn.hdhub4u.glass/host/"
    private val SEARCH_APIS = listOf(
        "https://search.pingora.fyi/collections/post/documents/search",
        "https://search.hdhub4u.glass/collections/post/documents/search",
    )

    private val fallbacks = listOf(
        "https://new17.hdhub4u.cl/",
        "https://new1.hdhub4u.limo/",
        "https://new8.hdhub4u.cl/",
        "https://new1.hdhub4u.fo/",
        "https://new2.hdhub4u.fo/",
        "https://new2.hdhub4u.free/",
    )

    @Volatile
    private var overrideBase: String = ""

    @Volatile
    private var cachedBase: String? = null

    // When the cached base is the all-probes-failed PRIMARY fallback (not a
    // probed success), it is only trusted for FAILURE_RETRY_MS before
    // re-probing, so a transient outage cannot pin the dead mirror forever.
    @Volatile
    private var cachedBaseFailedAtMs: Long = 0L

    private const val FAILURE_RETRY_MS = 10 * 60 * 1000L

    // Hoisted: these were recompiled per call, per file, or per anchor.
    private val UTM_REGEX = Regex("[?&]utm=[^&]*")
    private val NON_ALNUM_REGEX = Regex("[^A-Za-z0-9\\s]")
    private val WHITESPACE_REGEX = Regex("\\s+")
    private val SEASON_WORD_REGEX = Regex("(?i)season\\s*0*(\\d{1,2})(?![0-9])")
    private val STANDALONE_S_REGEX = Regex("(?i)(?<![A-Za-z0-9])s0*(\\d{1,2})(?![0-9])")
    private val SEASON_EPISODE_REGEX = Regex("(?i)\\bs(\\d{1,2})e(\\d{1,3})(?![0-9])")
    private val HEADING_EPISODE_REGEX = Regex("(?i)(ep|episode|season|e\\d{1,2})")
    private val TOKEN_SPLIT_REGEX = Regex("[^\\p{L}\\p{N}]+")
    private const val MAX_SEARCH_HITS = 1000
    private const val MAX_CARDS_SCANNED = 2000

    fun setOverrideBase(url: String) {
        overrideBase = url.trim().trimEnd('/')
        cachedBase = null
        cachedBaseFailedAtMs = 0L
    }

    fun clearCache() {
        cachedBase = null
        cachedBaseFailedAtMs = 0L
    }

    /**
     * Whether a failure-cached base must be re-probed: only failure caches
     * expire (success caches have `failedAtMs == 0` and never do), after
     * [FAILURE_RETRY_MS]; a backwards-moving clock never expires it.
     */
    internal fun failureCacheExpired(failedAtMs: Long, nowMs: Long): Boolean =
        failedAtMs > 0L && nowMs - failedAtMs >= FAILURE_RETRY_MS

    suspend fun base(): String {
        if (overrideBase.isNotBlank()) return overrideBase
        cachedBase?.let { cached ->
            if (!failureCacheExpired(cachedBaseFailedAtMs, System.currentTimeMillis())) return cached
            cachedBase = null
            cachedBaseFailedAtMs = 0L
        }

        discoverFromCdn()?.let { discovered ->
            val probe = runCatching { Http.get(discovered) }.getOrNull()
            val hostOk = Util.hostOf(discovered).contains("hdhub4u", ignoreCase = true) &&
                Util.hostOf(probe?.url.orEmpty()).contains("hdhub4u", ignoreCase = true)
            if (probe != null && hostOk && probe.code in 200..399 && probe.body.isNotBlank() && !isCloudflareChallenge(probe.body)) {
                val base = probe.url.trimEnd('/')
                cachedBase = base
                cachedBaseFailedAtMs = 0L
                return base
            }
        }

        val candidates = (listOf(PRIMARY) + fallbacks).distinct()
        for (candidate in candidates) {
            val page = runCatching { Http.get(candidate) }.getOrNull() ?: continue
            val hostOk = Util.hostOf(page.url).contains("hdhub4u", ignoreCase = true)
            if (page.code in 200..399 && page.body.isNotBlank() && hostOk && !isCloudflareChallenge(page.body)) {
                val base = page.url.trimEnd('/')
                cachedBase = base
                cachedBaseFailedAtMs = 0L
                return base
            }
        }

        cachedBase = PRIMARY.trimEnd('/')
        cachedBaseFailedAtMs = System.currentTimeMillis()
        return cachedBase!!
    }

    private suspend fun discoverFromCdn(): String? {
        val cal = Calendar.getInstance()
        val seed = (cal.get(Calendar.YEAR) * 1_000_000L) +
            ((cal.get(Calendar.MONTH) + 1) * 10_000L) +
            (cal.get(Calendar.DAY_OF_MONTH) * 100L) +
            cal.get(Calendar.HOUR_OF_DAY) + 1L

        val page = runCatching {
            Http.get("$CDN_HOST_API?v=$seed", acceptJson = true)
        }.getOrNull() ?: return null
        if (page.code !in 200..299 || page.body.isBlank()) return null

        return runCatching {
            val encoded = JSONObject(page.body).optString("c").trimEnd('/')
            // A CDN base URL is short; refusing a huge "c" value bounds
            // the base64 decode + regex replace below to a few KB.
            if (encoded.isBlank() || encoded.length > 4096) return@runCatching null
            val decoded = encoded.decodeBase64()?.utf8()?.trim() ?: return@runCatching null
            decoded.replace(UTM_REGEX, "").trimEnd('/')
                .takeIf {
                    it.startsWith("https://", ignoreCase = true) &&
                        Util.hostOf(it).contains("hdhub4u", ignoreCase = true)
                }
        }.getOrNull()
    }

    override suspend fun home(): List<MediaItem> {
        val base = base()
        val page = Http.get(base, referer = "$base/")
        val doc = Jsoup.parse(page.body, page.url)
        return parseCards(doc, base).take(80)
    }

    override suspend fun search(query: String): List<MediaItem> {
        val base = base()
        val q = URLEncoder.encode(query, "UTF-8")

        for (api in SEARCH_APIS) {
            val url = buildSearchUrl(api, query)

            val page = runCatching {
                Http.get(url, referer = "$base/", origin = base, acceptJson = true)
            }.getOrNull()

            if (page != null && page.code in 200..299 && page.body.trimStart().startsWith("{")) {
                val items = parseSearchJson(page.body, base)
                if (items.isNotEmpty()) return items
            }
        }

        val htmlPage = runCatching {
            Http.get("$base/?s=$q", referer = "$base/")
        }.getOrNull()
        // The home listing was fetched twice on this path (once for the
        // redirect check, once for the title filter) — each fetch is a
        // full page load behind the mirror probe cache. Fetch once and
        // reuse; the cached Result preserves the original throw-on-
        // failure behavior of the final filter call.
        var homeResult: Result<List<MediaItem>>? = null
        suspend fun homeOnce(): List<MediaItem> {
            val r = homeResult ?: runCatching { home() }.also { homeResult = it }
            return r.getOrElse { emptyList() }
        }
        if (htmlPage != null && htmlPage.code in 200..299 && !isCloudflareChallenge(htmlPage.body)) {
            val doc = Jsoup.parse(htmlPage.body, htmlPage.url)
            val parsed = parseCards(doc, base)
            if (parsed.isNotEmpty()) {
                val homeIds = runCatching { homeOnce().map { it.id }.toSet() }.getOrDefault(emptySet())
                if (!isHomeRedirect(parsed, homeIds, query)) {
                    return parsed
                }
            }
        }

        val needle = query.trim().lowercase()
        if (needle.length < 2) return emptyList()
        return homeOnce().filter { it.title.lowercase().contains(needle) }
    }

    suspend fun findForMeta(
        imdbId: String?,
        title: String,
        year: String?,
        season: Int? = null,
        episode: Int? = null,
    ): List<FileLink> {
        val candidates = mutableListOf<MediaItem>()
        if (!imdbId.isNullOrBlank()) {
            val byImdb = runCatching { search(imdbId) }.getOrDefault(emptyList())
            candidates += byImdb
        }
        if (candidates.isEmpty()) {
            val cleanQuery = title.replace(NON_ALNUM_REGEX, " ").replace(WHITESPACE_REGEX, " ").trim()
            val byTitle = runCatching { search(cleanQuery) }.getOrDefault(emptyList())
            candidates += byTitle.filter { item ->
                val matchTitle = titleMatchesQuery(item.title, title, cleanQuery)
                val matchYear = year == null || item.year == null || kotlin.math.abs((item.year.toIntOrNull() ?: 0) - (year.toIntOrNull() ?: 0)) <= 1
                matchTitle && matchYear
            }
        }

        val filtered = if (season != null) {
            val sPad = season.toString().padStart(2, '0')
            // Boundary-safe season match: substring "Season 1" also matched "Season 12".
            val seasonTitleRegex = Regex("(?i)(?:season\\s*0?$season(?![0-9])|\\bs0?$season(?![0-9])|\\bs$sPad(?![0-9]))")
            candidates.filter { seasonTitleRegex.containsMatchIn(it.title) }
                .ifEmpty { candidates }
        } else {
            candidates
        }

        val post = filtered.firstOrNull() ?: return emptyList()
        val detail = runCatching { detail(post) }.getOrNull() ?: return emptyList()

        if (episode == null) return detail.files
        val requiredEpisode: Int = episode

        // Fail closed: a label carrying SxxExx must match both numbers; a label with an
        // explicit episode marker must match it; unmarked files no longer pass for every
        // episode, and a no-match yields empty instead of the full unfiltered list.
        return detail.files.filter { episodeFileMatches(it.label, season, requiredEpisode) }
    }

    /**
     * Whether [itemTitle] matches the wanted [title] (searched as [cleanQuery]).
     * Titles whose words are all short ("Up", "It") have no >2-char query words:
     * `all {}` on that empty list is vacuously true and would accept the first
     * search hit whatever it is, so short titles require a whole-phrase match.
     */
    internal fun titleMatchesQuery(itemTitle: String, title: String, cleanQuery: String): Boolean {
        val longWords = cleanQuery.split(" ").filter { it.length > 2 }
        if (longWords.isNotEmpty()) {
            return itemTitle.contains(title, ignoreCase = true) ||
                longWords.all { w -> itemTitle.contains(w, ignoreCase = true) }
        }
        val phrase = title.trim().take(512)
        if (phrase.isEmpty()) return false
        return Regex("(?i)(?<![A-Za-z0-9])${Pattern.quote(phrase)}(?![A-Za-z0-9])")
            .containsMatchIn(itemTitle.take(8192))
    }

    /**
     * Whether a detail [label] is the requested episode. Fail-closed rules:
     * an SxxExx label must match both numbers; an explicit "Season N"/standalone
     * season token (e.g. the heading prefix [parseDetail] adds, as in
     * "Season 1 · Episode 5") must match [season]; otherwise the episode marker
     * alone decides, and a label with no episode marker never matches.
     */
    internal fun episodeFileMatches(label: String, season: Int?, episode: Int): Boolean {
        val scan = label.take(8192)
        val se = SEASON_EPISODE_REGEX.find(scan)
        if (se != null) {
            val fileSeason = se.groupValues[1].toIntOrNull()
            val fileEpisode = se.groupValues[2].toIntOrNull()
            return fileEpisode == episode && (season == null || fileSeason == season)
        }
        // Single-class separator run: the old `\s*-?\s*` pair backtracks
        // quadratically on a long whitespace run with no episode digit
        // after it (measured ~7s for 20k spaces). `[\s-]*` is linear.
        val epRegex = Regex("(?i)(?:ep(?:isode)?[\\s-]*0?$episode(?![0-9])|(?<![A-Za-z])e0?$episode(?![0-9]))")
        if (!epRegex.containsMatchIn(scan)) return false
        if (season == null) return true
        val explicitSeason = explicitSeasonOf(scan) ?: return true
        return explicitSeason == season
    }

    /** Season number spelled out in [label] ("Season 2", standalone "S02"), or null when unmarked. */
    internal fun explicitSeasonOf(label: String): Int? {
        val scan = label.take(8192)
        SEASON_WORD_REGEX.find(scan)
            ?.groupValues?.get(1)?.toIntOrNull()?.let { return it }
        return STANDALONE_S_REGEX.find(scan)
            ?.groupValues?.get(1)?.toIntOrNull()
    }

    /**
     * Home-redirect heuristic for the HTML search fallback (`/?s=...`), which
     * may ignore the query and serve the homepage listing instead.
     *
     * Rules:
     * - Empty [results] -> `true` (treat as redirect / no usable results).
     * - Let overlap = results whose id is in [homeIds]. If
     *   `overlap < max(2, results.size / 2)` -> `false` (not a redirect);
     *   this replaces the old first-item-only check, so a list that merely
     *   shares its first (or a single) item with home is accepted.
     * - If overlap reaches that threshold -> `true`, UNLESS every result
     *   title contains at least one query token longer than 2 chars
     *   (tokens are letter/digit runs from [query], matched
     *   case-insensitively as substrings), in which case the overlap is
     *   explained by the query itself -> `false`. If [query] yields no
     *   token longer than 2 chars, this exception cannot apply.
     */
    internal fun isHomeRedirect(results: List<MediaItem>, homeIds: Set<String>, query: String): Boolean {
        if (results.isEmpty()) return true
        val overlap = results.count { it.id in homeIds }
        if (overlap < maxOf(2, results.size / 2)) return false
        val tokens = query.lowercase().split(TOKEN_SPLIT_REGEX).filter { it.length > 2 }
        if (tokens.isEmpty()) return true
        val everyTitleMatchesQuery = results.all { item ->
            val title = item.title.lowercase()
            tokens.any { token -> token in title }
        }
        return !everyTitleMatchesQuery
    }

    /**
     * Typesense search URL for [query]. The query is form-encoded with
     * [URLEncoder], which percent-encodes `\` and `"` (as `%5C`/`%22`) as
     * well as `&`/`=`, so a hostile title cannot break out of the `q`
     * parameter or inject extra parameters. [Http] only exposes GET, so
     * this URL query (not a JSON body) is the production transport.
     */
    internal fun buildSearchUrl(api: String, query: String): String {
        val encodedQuery = URLEncoder.encode(query, "UTF-8")
        return buildString {
            append(api)
            append("?q=").append(encodedQuery)
            append("&query_by=post_title,category,stars,director,imdb_id")
            append("&query_by_weights=4,2,2,2,4")
            append("&sort_by=sort_by_date:desc")
            append("&limit=40&highlight_fields=none&use_cache=true&page=1")
        }
    }

    /** Escapes `\` and `"` for embedding inside a JSON string literal (backslash first). */
    internal fun escapeJsonString(value: String): String =
        value.replace("\\", "\\\\").replace("\"", "\\\"")

    /**
     * JSON-body equivalent of the search query, built with
     * [JSONObject.put] so `\`/`"` (and control chars) in [query] are
     * escaped by the JSON writer rather than by string concatenation.
     * Pinned by tests; the live transport remains [buildSearchUrl].
     */
    internal fun buildSearchJsonBody(query: String): String =
        JSONObject().put("q", query).toString()

    internal fun parseSearchJson(rawJson: String, activeBase: String): List<MediaItem> {
        val items = mutableListOf<MediaItem>()
        runCatching {
            val hits = JSONObject(rawJson).optJSONArray("hits") ?: return@runCatching
            for (i in 0 until minOf(hits.length(), MAX_SEARCH_HITS)) {
                // optJSONObject, not getJSONObject: one non-object hit must skip
                // itself, not abort the whole loop (the surrounding runCatching
                // would silently truncate every later result).
                val doc = hits.optJSONObject(i)?.optJSONObject("document") ?: continue
                val rawPermalink = doc.optString("permalink")
                if (rawPermalink.isBlank()) continue
                val permalink = Util.rewriteHost(rawPermalink, activeBase)
                val title = Util.cleanTitle(doc.optString("post_title"))
                if (title.isBlank()) continue
                items += MediaItem(
                    id = permalink,
                    title = title,
                    poster = usablePosterOrNull(doc.optString("post_thumbnail")),
                    source = id,
                    year = Util.yearOf(title),
                    quality = Util.qualityOf(title),
                    kind = if (Util.looksLikeSeries(title)) MediaKind.SERIES else MediaKind.MOVIE,
                    imdbId = doc.optString("imdb_id").takeIf { it.startsWith("tt") },
                )
            }
        }
        return items
    }

    private val posterAttrs = listOf("src", "data-src", "data-lazy-src", "data-original")
    private val posterBadTokens = listOf("placeholder", "blank.gif", "loader", "spinner")

    private fun isUsablePosterCandidate(url: String): Boolean {
        if (url.isBlank()) return false
        val lower = url.lowercase()
        if (lower.startsWith("data:")) return false
        return posterBadTokens.none { lower.contains(it) }
    }

    /**
     * First usable poster for [img], trying `src`, `data-src`, `data-lazy-src`,
     * then `data-original`. Each candidate is checked on both its raw
     * attribute and its [Element.absUrl] resolution (against the document
     * base, so protocol-relative and root-relative values become absolute);
     * blank, `data:` and placeholder/blank.gif/loader/spinner candidates
     * (case-insensitive) are skipped. Returns an absolute http(s) URL or null.
     */
    internal fun extractPosterUrl(img: Element): String? {
        for (attr in posterAttrs) {
            val raw = img.attr(attr).trim()
            if (!isUsablePosterCandidate(raw)) continue
            val resolved = img.absUrl(attr).trim()
            if (isUsablePosterCandidate(resolved) && resolved.startsWith("http", ignoreCase = true)) {
                return resolved
            }
            if (raw.startsWith("http", ignoreCase = true)) return raw
        }
        return null
    }

    /** [raw] as a poster URL if it is absolute http(s) and not a placeholder/data URI, else null. */
    internal fun usablePosterOrNull(raw: String?): String? =
        raw?.trim()?.takeIf {
            it.startsWith("http", ignoreCase = true) && isUsablePosterCandidate(it)
        }

    internal fun parseCards(doc: Document, activeBase: String): List<MediaItem> {
        val seen = HashSet<String>()
        val items = mutableListOf<MediaItem>()

        doc.select("figure a[href], article a[href]").take(MAX_CARDS_SCANNED).forEach { anchor ->
            val img = anchor.selectFirst("img.nx-poster")
                ?: anchor.selectFirst("img")
                ?: return@forEach
            val rawHref = anchor.absUrl("href").ifBlank { anchor.attr("href") }
            if (rawHref.isBlank() || !rawHref.startsWith("http")) return@forEach
            if (rawHref.contains("/category/") || rawHref.contains("/tag/") || rawHref.contains("/page/")) return@forEach

            val title = Util.cleanTitle(
                img.attr("alt").ifBlank { img.attr("title") }.ifBlank { anchor.text() },
            )
            if (title.length < 3) return@forEach
            if (title.contains("logo", ignoreCase = true) || title.contains("telegram", ignoreCase = true)) return@forEach

            val poster = extractPosterUrl(img)

            val href = Util.rewriteHost(rawHref, activeBase)
            if (!seen.add(href)) return@forEach
            items += MediaItem(
                id = href,
                title = title,
                poster = poster,
                source = id,
                year = Util.yearOf(title),
                quality = Util.qualityOf(title),
                kind = if (Util.looksLikeSeries(title)) MediaKind.SERIES else MediaKind.MOVIE,
            )
        }

        return items
    }

    override suspend fun detail(item: MediaItem): MediaDetail {
        val base = base()
        val targetUrl = if (item.id.contains("hdhub", ignoreCase = true)) {
            Util.rewriteHost(item.id, base)
        } else {
            item.id
        }

        val page = Http.get(targetUrl, referer = "$base/")
        val doc = Jsoup.parse(page.body, page.url)
        return parseDetail(doc, item.copy(id = targetUrl))
    }

    internal fun parseDetail(doc: Document, item: MediaItem): MediaDetail {
        val title = Util.cleanTitle(
            doc.selectFirst("h1")?.text()
                ?: doc.selectFirst("meta[property=og:title]")?.attr("content")
                ?: item.title,
        )

        val ogImageEl = doc.selectFirst("meta[property=og:image]")
        val ogImage = ogImageEl?.absUrl("content")?.takeIf { it.isNotBlank() }
            ?: ogImageEl?.attr("content")
        val poster = usablePosterOrNull(ogImage) ?: item.poster

        val synopsis = doc.select(".ipc-list-card__content")
            .map { it.text().trim() }
            .filter { it.length > 80 }
            .maxByOrNull { it.length }
            ?: doc.selectFirst("meta[name=description]")?.attr("content")?.takeIf { it.length > 40 }

        val files = mutableListOf<FileLink>()
        val seen = HashSet<String>()
        var heading = ""

        for (element in doc.getAllElements()) {
            when (element.tagName()) {
                "h2", "h3", "h4", "h5" -> heading = Util.cleanLabel(element.text().take(1000)).take(90)
            }
            if (element.tagName() != "a") continue

            val href = element.absUrl("href").ifBlank { element.attr("href") }
            val label = Util.cleanLabel(element.text())
            if (href.isBlank() || label.isBlank()) continue
            if (label.contains("telegram", ignoreCase = true) || label.contains("whatsapp", ignoreCase = true)) continue
            if (!Util.isFileHost(href)) continue

            val quality = Util.qualityOf(label) ?: Util.qualityOf(heading)
            val size = (Util.sizeOf(label) ?: Util.sizeOf(heading))?.take(32)
            val episodePrefix = if (HEADING_EPISODE_REGEX.containsMatchIn(heading)) "$heading · " else ""
            val cleanText = label.ifBlank { quality ?: "Stream" }
            val fullLabel = "$episodePrefix$cleanText"
            // Label/heading only: the movie title ("Adventure…") and a bare 4K tag are not 10-bit signals.
            val hevc10 = Util.isLikelyHevc10Bit("$fullLabel $heading")

            if (!seen.add(href)) continue
            files += FileLink(
                label = fullLabel,
                url = href,
                size = size,
                quality = quality,
                host = Util.hostOf(href),
                sourceLabel = "HDHub4u",
                likelyHevc10Bit = hevc10,
            )
        }

        val sorted = Util.sortStreams(files, DeviceCapabilities.current.decodes4kHevcMain10)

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

    private fun isCloudflareChallenge(html: String): Boolean {
        // Case-insensitive contains: no lowercase copy of an 8MB body
        // per mirror probe.
        return html.contains("attention required! | cloudflare", ignoreCase = true) ||
            html.contains("just a moment...", ignoreCase = true) ||
            html.contains("cf-turnstile", ignoreCase = true)
    }
}
