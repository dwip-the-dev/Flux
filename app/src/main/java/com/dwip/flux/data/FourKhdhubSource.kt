package com.dwip.flux.data

import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.net.URLEncoder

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
        for (candidate in listOf(PRIMARY) + fallbacks) {
            val page = runCatching { Http.get(candidate) }.getOrNull() ?: continue
            // Only cache auto-discovered bases whose final (post-redirect) host is still a
            // 4khdhub host: a parked/compromised redirect must not poison the trusted base.
            val finalHostOk = Util.hostOf(page.url).contains("4khdhub", ignoreCase = true)
            if (page.code in 200..399 && page.body.isNotBlank() && finalHostOk) {
                val base = page.url.trimEnd('/')
                cachedBase = base
                return base
            }
        }
        cachedBase = PRIMARY.trimEnd('/')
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
        val cleanQuery = title.replace(Regex("[^A-Za-z0-9\\s]"), " ").replace(Regex("\\s+"), " ").trim()
        val results = runCatching { search(cleanQuery) }.getOrDefault(emptyList())
        if (results.isEmpty()) return emptyList()

        val targetKind = if (isSeries) MediaKind.SERIES else MediaKind.MOVIE
        val targetYear = year?.toIntOrNull()
        val matched = results.firstOrNull { item ->
            val kindOk = item.kind == targetKind
            val yearOk = targetYear == null || item.year?.toIntOrNull()?.let { kotlin.math.abs(it - targetYear) <= 1 } ?: true
            val titleOk = item.title.contains(title, ignoreCase = true) ||
                cleanQuery.split(" ").filter { it.length > 2 }.all { w -> item.title.contains(w, ignoreCase = true) }
            kindOk && yearOk && titleOk
        } ?: return emptyList() // fail closed: never stream a loosely-related wrong title

        val detail = runCatching { detail(matched) }.getOrNull() ?: return emptyList()
        if (!isSeries || episode == null) return detail.files

        val epPad = episode.toString().padStart(2, '0')
        val sPad = season?.toString()?.padStart(2, '0')
        // (?![0-9]) instead of \b after the number: in "S02E05" there is no word boundary
        // between the season digit and 'E', so \b made the season pattern never match.
        val epRegex = Regex("(?i)(?:episode-?0?$episode(?![0-9])|ep-?0?$episode(?![0-9])|e0?$episode(?![0-9]))")
        val sRegex = if (sPad != null) Regex("(?i)(?:s0?$season(?![0-9])|s$sPad(?![0-9])|season\\s*0?$season(?![0-9]))") else null

        val scoped = detail.files.filter { file ->
            val epMatch = epRegex.containsMatchIn(file.label)
            val sMatch = sRegex == null || sRegex.containsMatchIn(file.label) || !file.label.contains(Regex("(?i)s\\d{1,2}"))
            epMatch && sMatch
        }
        // Fail closed: no matching episode-labelled file means no streams, not every file.
        return scoped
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

        for (container in doc.select(".download-item, .episode-download-item")) {
            val containerText = container.text()
            val fileTitle = container.selectFirst(".file-title, .episode-file-title")
                ?.text()
                ?.let { Util.cleanLabel(it) }
                .orEmpty()

            val episode = container.selectFirst(".badge-psa")?.text()?.trim()
                ?: container.parents().firstOrNull { it.hasClass("episode-item") }
                    ?.selectFirst(".episode-number, .episode-title")?.text()?.trim()

            val quality = Util.qualityOf(fileTitle)
                ?: Util.qualityOf(containerText)
                ?: "File"
            val size = container.selectFirst(".badge-size")?.text()?.trim()
                ?: Util.sizeOf(containerText)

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

                val prefix = if (!episode.isNullOrBlank()) "$episode · " else ""
                val hostLabel = anchorText.replace("Download", "", ignoreCase = true).trim()
                val label = buildString {
                    append(prefix)
                    append(quality)
                    if (!size.isNullOrBlank()) append(" · ").append(size)
                    if (hostLabel.isNotBlank()) append(" · ").append(hostLabel)
                }
                // A bare 4K tag is not a 10-bit signal.
                val hevc10 = Util.isLikelyHevc10Bit("$fileTitle $containerText")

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

        val sorted = files.sortedWith(Util.fileComparator(DeviceCapabilities.current.decodes4kHevcMain10))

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

        doc.select("a.movie-card").forEach { card ->
            val href = card.absUrl("href").ifBlank { card.attr("href") }
            if (href.isBlank() || !href.startsWith("http")) return@forEach
            if (!seen.add(href)) return@forEach

            val title = Util.cleanTitle(
                card.selectFirst(".movie-card-title")?.text()
                    ?: card.selectFirst("img")?.attr("alt")
                    ?: return@forEach,
            )
            if (title.isBlank()) return@forEach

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
