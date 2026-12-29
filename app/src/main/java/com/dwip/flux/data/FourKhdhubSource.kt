package com.dwip.flux.data

import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.net.URLEncoder
import java.util.regex.Pattern

object FourKhdhubSource : Source {
    override val id = SourceId.FOURKHDHUB

    private const val PRIMARY = "https://4khdhub.link/"

    private val fallbacks = listOf(
        "https://4khdhub.one/",
        "https://4khdhub.dad/",
        "https://4khdhub.click/",
        "https://4khdhub.ink/",
        "https://4khdhub.to/",
        "https://4khdhub.cc/",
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

    // Hoisted: recompiling these per call/element dominated parse time.
    private val NON_ALNUM_REGEX = Regex("[^A-Za-z0-9\\s]")
    private val WHITESPACE_REGEX = Regex("\\s+")
    private val SEASON_WORD_REGEX = Regex("(?i)season\\s*0*(\\d{1,2})(?![0-9])")
    private val STANDALONE_S_REGEX = Regex("(?i)(?<![A-Za-z0-9])s0*(\\d{1,2})(?![0-9])")
    private const val MAX_CARDS_SCANNED = 2000
    private const val MAX_DETAIL_CONTAINERS = 1000
    private const val MAX_SCAN_CHARS = 4096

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
        for (candidate in listOf(PRIMARY) + fallbacks) {
            val page = runCatching { Http.get(candidate) }.getOrNull() ?: continue
            // Only cache auto-discovered bases whose final (post-redirect) host is still a
            // 4khdhub host: a parked/compromised redirect must not poison the trusted base.
            // A Cloudflare-challenged mirror (served 200 with an interstitial) must not be
            // cached either: every later call would keep hitting the challenged mirror
            // instead of falling through to a healthy fallback.
            val finalHostOk = Util.hostOf(page.url).contains("4khdhub", ignoreCase = true)
            if (page.code in 200..399 && page.body.isNotBlank() && finalHostOk && !isCloudflareChallenge(page.body)) {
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

    override suspend fun home(): List<MediaItem> {
        val base = base()
        val page = Http.get(base, referer = "$base/")
        val doc = Jsoup.parse(page.body, page.url)
        return parseCards(doc).take(80)
    }

    override suspend fun search(query: String): List<MediaItem> {
        val base = base()
        val encoded = URLEncoder.encode(query, "UTF-8")
        val page = Http.get("$base/?s=$encoded", referer = "$base/")
        val doc = Jsoup.parse(page.body, page.url)
        return parseCards(doc)
    }

    suspend fun findForMeta(
        title: String,
        year: String?,
        isSeries: Boolean,
        season: Int? = null,
        episode: Int? = null,
    ): List<FileLink> {
        val cleanQuery = title.replace(NON_ALNUM_REGEX, " ").replace(WHITESPACE_REGEX, " ").trim()
        val results = runCatching { search(cleanQuery) }.getOrDefault(emptyList())
        if (results.isEmpty()) return emptyList()

        val targetKind = if (isSeries) MediaKind.SERIES else MediaKind.MOVIE
        val targetYear = year?.toIntOrNull()
        val matched = results.firstOrNull { item ->
            val kindOk = item.kind == targetKind
            val yearOk = targetYear == null || item.year?.toIntOrNull()?.let { kotlin.math.abs(it - targetYear) <= 1 } ?: true
            val titleOk = titleMatchesQuery(item.title, title, cleanQuery)
            kindOk && yearOk && titleOk
        } ?: return emptyList() // fail closed: never stream a loosely-related wrong title

        val detail = runCatching { detail(matched) }.getOrNull() ?: return emptyList()
        if (!isSeries || episode == null) return detail.files
        val requiredEpisode: Int = episode

        // Fail closed: no matching episode-labelled file means no streams, not every file.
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
     * Whether a detail [label] is the requested episode. The episode marker
     * allows whitespace/dash separators ("Episode 5", "EP 05", "E05") — the old
     * pattern had none, so spaced markers never matched. An explicit season in
     * the label ("Season 1 …", "S02E05") must match [season]; a label with no
     * season marker keeps the episode-only rule. Fail closed on no marker.
     */
    internal fun episodeFileMatches(label: String, season: Int?, episode: Int): Boolean {
        // Single-class separator run: the old `\s*-?\s*` pair backtracks
        // quadratically on a long whitespace run with no episode digit
        // after it (measured ~7s for 20k spaces). `[\s-]*` is linear and
        // accepts the same "EP 05" / "ep-5" / "ep - 5" shapes.
        val epRegex = Regex("(?i)(?:ep(?:isode)?[\\s-]*0?$episode(?![0-9])|(?<![A-Za-z0-9])e0?$episode(?![0-9]))")
        if (!epRegex.containsMatchIn(label.take(8192))) return false
        if (season == null) return true
        val explicitSeason = explicitSeasonOf(label) ?: return true
        return explicitSeason == season
    }

    /** Season number spelled out in [label] ("Season 2", "S02E05", standalone "S02"), or null when unmarked. */
    internal fun explicitSeasonOf(label: String): Int? {
        val scan = label.take(8192)
        SEASON_WORD_REGEX.find(scan)
            ?.groupValues?.get(1)?.toIntOrNull()?.let { return it }
        return STANDALONE_S_REGEX.find(scan)
            ?.groupValues?.get(1)?.toIntOrNull()
    }

    internal fun isCloudflareChallenge(html: String): Boolean {
        // Case-insensitive contains avoids lowercasing (copying) an
        // up-to-8MB probe body per mirror candidate.
        return html.contains("attention required! | cloudflare", ignoreCase = true) ||
            html.contains("just a moment...", ignoreCase = true) ||
            html.contains("cf-turnstile", ignoreCase = true)
    }

    override suspend fun detail(item: MediaItem): MediaDetail {
        val base = base()
        val targetUrl = if (item.id.contains("4khdhub", ignoreCase = true)) {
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

        val poster = doc.selectFirst("meta[property=og:image]")?.attr("content")
            ?.takeIf { it.startsWith("http") }
            ?: item.poster

        val synopsis = doc.select("p")
            .map { it.text().trim() }
            .firstOrNull { it.length > 120 }
            ?: doc.selectFirst("meta[name=description]")?.attr("content")?.takeIf { it.length > 40 }

        val files = mutableListOf<FileLink>()
        val seen = HashSet<String>()

        for (container in doc.select(".download-item, .episode-download-item").take(MAX_DETAIL_CONTAINERS)) {
            val containerText = container.text()
            val fileTitle = container.selectFirst(".file-title, .episode-file-title")
                ?.text()
                ?.let { Util.cleanLabel(it) }
                .orEmpty()

            val parentEpisodeItem = container.parents().firstOrNull { it.hasClass("episode-item") }
            val episodeBadge = container.selectFirst(".badge-psa")?.text()?.trim()
            val parentFallback = parentEpisodeItem
                ?.selectFirst(".episode-title")?.text()?.trim()
            val episode = episodeBadge ?: parentFallback
            // Season context: individual-episode badges ("Episode-01") carry no
            // season, so prefix the ancestor season item's "S05" label —
            // without it findForMeta's episode-only fallback accepts the same
            // episode number from every season (S01E01 for an S05E01 request).
            val parentSeason = parentEpisodeItem
                ?.selectFirst(".episode-number")?.text()?.trim()
                ?.let { explicitSeasonOf(it) }
            val prefix = buildString {
                if (parentSeason != null && (episode.isNullOrBlank() || explicitSeasonOf(episode) == null)) {
                    append("S%02d".format(parentSeason))
                    if (!episode.isNullOrBlank()) append(" · ")
                }
                if (!episode.isNullOrBlank()) append(episode)
            }.takeIf { it.isNotBlank() }

            // Container-level signals computed once per container (was
            // re-derived, incl. three regex scans of the full container
            // text, for every anchor in the container). Scans are capped:
            // quality/size/10-bit tokens live in the first chunk of any
            // real download block.
            val scanText = containerText.take(MAX_SCAN_CHARS)
            val quality = Util.qualityOf(fileTitle)
                ?: Util.qualityOf(scanText)
                ?: "File"
            val size = container.selectFirst(".badge-size")?.text()?.trim()?.take(32)
                ?: Util.sizeOf(scanText)?.take(32)
            // A bare 4K tag is not a 10-bit signal.
            val hevc10 = Util.isLikelyHevc10Bit("$fileTitle $scanText")

            val anchors = container.select("a[href]")
                .mapNotNull { anchor ->
                    val href = anchor.absUrl("href").ifBlank { anchor.attr("href") }
                    if (href.isBlank() || !Util.isFileHost(href)) return@mapNotNull null
                    href to Util.cleanLabel(anchor.text())
                }
                .distinctBy { it.first }
                .sortedBy { (_, text) ->
                    when {
                        text.contains("HubCloud", ignoreCase = true) -> 0
                        text.contains("HubDrive", ignoreCase = true) -> 1
                        text.contains("GDFlix", ignoreCase = true) -> 2
                        else -> 3
                    }
                }

            for ((href, anchorText) in anchors) {
                if (!seen.add(href)) continue

                val prefixStr = if (!prefix.isNullOrBlank()) "$prefix · " else ""
                val hostLabel = anchorText.replace("Download", "", ignoreCase = true).trim()
                val label = buildString {
                    append(prefixStr)
                    append(quality)
                    if (!size.isNullOrBlank()) append(" · ").append(size)
                    if (hostLabel.isNotBlank()) append(" · ").append(hostLabel)
                }
                files += FileLink(
                    label = label,
                    url = href,
                    size = size,
                    quality = quality,
                    host = Util.hostOf(href),
                    sourceLabel = "4KHDHub",
                    likelyHevc10Bit = hevc10,
                )
            }
        }

        // Precomputed sort keys (once per link) instead of a comparator
        // that re-runs compatibility/size regexes on every comparison.
        val sorted = Util.sortStreams(files, DeviceCapabilities.current.decodes4kHevcMain10)

        return MediaDetail(
            item = item.copy(
                title = title,
                poster = poster,
                year = item.year ?: Util.yearOf(title),
                quality = item.quality ?: Util.qualityOf(title),
                kind = if (item.id.contains("-series-") || Util.looksLikeSeries(title)) {
                    MediaKind.SERIES
                } else {
                    item.kind
                },
            ),
            synopsis = synopsis,
            backdrop = poster,
            files = sorted,
        )
    }

    private fun posterFromImg(img: Element?): String? {
        if (img == null) return null
        val badTokens = listOf("placeholder", "blank.gif", "loader")
        fun usable(value: String): Boolean {
            val lower = value.lowercase()
            return value.isNotBlank() && !lower.startsWith("data:") && badTokens.none { lower.contains(it) }
        }
        for (attr in listOf("src", "data-src", "data-lazy-src")) {
            // Check the raw attribute first so an empty src="" cannot resolve to the base URL.
            val raw = img.attr(attr).trim()
            if (!usable(raw)) continue
            val resolved = img.absUrl(attr).trim()
            if (usable(resolved) &&
                (resolved.lowercase().startsWith("http://") || resolved.lowercase().startsWith("https://"))
            ) return resolved
            if (raw.lowercase().startsWith("http://") || raw.lowercase().startsWith("https://")) return raw
        }
        return null
    }

    internal fun parseCards(doc: Document): List<MediaItem> {
        val seen = HashSet<String>()
        val items = mutableListOf<MediaItem>()

        doc.select("a.movie-card").take(MAX_CARDS_SCANNED).forEach { card ->
            val href = card.absUrl("href").ifBlank { card.attr("href") }
            if (href.isBlank() || !href.startsWith("http")) return@forEach

            val title = Util.cleanTitle(
                card.selectFirst(".movie-card-title")?.text()
                    ?: card.selectFirst("img")?.attr("alt")
                    ?: return@forEach,
            )
            if (title.isBlank()) return@forEach
            // Dedup only after the title check: a title-less first card for a
            // href must not poison the seen-set against a later titled card
            // for the same href (mirrors Hdhub4uSource.parseCards).
            if (!seen.add(href)) return@forEach

            val poster = posterFromImg(card.selectFirst("img"))
            val year = Util.yearOf(card.selectFirst(".movie-card-meta")?.text().orEmpty())
                ?: Util.yearOf(title)
            val quality = Util.qualityOf(card.select(".quality-badge").joinToString(" ") { it.text() })
                ?: Util.qualityOf(card.text())

            items += MediaItem(
                id = href,
                title = title,
                poster = poster,
                source = id,
                year = year,
                quality = quality,
                kind = if (href.contains("-series-") || Util.looksLikeSeries(title)) {
                    MediaKind.SERIES
                } else {
                    MediaKind.MOVIE
                },
            )
        }

        return items
    }
}
