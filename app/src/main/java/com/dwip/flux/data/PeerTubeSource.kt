package com.dwip.flux.data

import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder

/**
 * PeerTube — federated video platform, via a single instance's public APIs
 * (no key required on public instances):
 *  - list/search: GET {instance}/api/v1/search/videos?search=<q>&start=0&count=20&sort=-views
 *  - detail:      GET {instance}/api/v1/videos/{uuid}
 *
 * Federation caveat: there is no single global index. An instance's
 * /search/videos searches that instance's local index — its local videos plus
 * remote videos it knows about through federation — so results (and which
 * instances are reachable at all) depend entirely on [instanceBaseUrl].
 * [DEFAULT_INSTANCE] (peertube.tv) is just the default instance. File and
 * playlist URLs for federated videos point at the origin instance; absolute
 * URLs are preserved as returned, only relative ones are absolutized against
 * the queried instance.
 *
 * Parsers never throw: malformed bodies yield an empty list / fallback detail.
 */
object PeerTubeSource : Source {
    override val id = SourceId.PEERTUBE

    const val DEFAULT_INSTANCE = "https://peertube.tv"

    private val DIGITS_REGEX = Regex("""\d+""")
    private const val MAX_LIST_ITEMS = 1000

    @Volatile
    var instanceBaseUrl: String = DEFAULT_INSTANCE
        set(value) {
            field = normalizeBase(value)
        }

    override suspend fun home(): List<MediaItem> =
        searchVideos("", sort = "-views", count = 20)

    override suspend fun search(query: String): List<MediaItem> {
        if (query.isBlank()) return emptyList()
        return searchVideos(query.trim(), sort = "-views", count = 20)
    }

    override suspend fun detail(item: MediaItem): MediaDetail {
        val uuid = item.id.trim()
        if (uuid.isBlank()) return fallbackDetail(item)
        val base = normalizeBase(instanceBaseUrl)
        val page = runCatching { Http.get(videoUrl(base, uuid), acceptJson = true) }.getOrNull()
            ?: return fallbackDetail(item)
        if (page.code !in 200..299 || page.body.isBlank()) return fallbackDetail(item)
        return parseVideoDetailJson(page.body, item, base)
    }

    internal suspend fun searchVideos(
        query: String,
        start: Int = 0,
        count: Int = 20,
        sort: String = "-views",
    ): List<MediaItem> =
        fetchList(searchUrl(normalizeBase(instanceBaseUrl), query, start, count, sort))

    internal suspend fun fetchList(url: String): List<MediaItem> {
        val page = runCatching { Http.get(url, acceptJson = true) }.getOrNull()
            ?: return emptyList()
        if (page.code !in 200..299 || page.body.isBlank()) return emptyList()
        return parseVideoListJson(page.body, normalizeBase(instanceBaseUrl))
    }

    internal fun searchUrl(
        base: String,
        query: String,
        start: Int = 0,
        count: Int = 20,
        sort: String = "-views",
    ): String {
        val params = mutableListOf<String>()
        if (query.isNotBlank()) params += "search=${encode(query.trim())}"
        params += "start=${start.coerceAtLeast(0)}"
        params += "count=${count.coerceIn(1, 100)}"
        if (sort.isNotBlank()) params += "sort=${encode(sort.trim())}"
        return "${normalizeBase(base)}/api/v1/search/videos?${params.joinToString("&")}"
    }

    internal fun videoUrl(base: String, uuid: String): String =
        "${normalizeBase(base)}/api/v1/videos/${encode(uuid.trim())}"

    internal fun parseVideoListJson(json: String, instanceBase: String): List<MediaItem> {
        if (json.isBlank()) return emptyList()
        val base = normalizeBase(instanceBase)
        val out = mutableListOf<MediaItem>()
        runCatching {
            val arr = runCatching { JSONObject(json).optJSONArray("data") }.getOrNull()
                ?: runCatching { JSONArray(json) }.getOrNull()
                ?: return@runCatching
            for (i in 0 until minOf(arr.length(), MAX_LIST_ITEMS)) {
                val v = arr.optJSONObject(i) ?: continue
                val id = optTrimmed(v, "uuid")
                    ?: optTrimmed(v, "id")?.takeIf { it != "0" }
                    ?: continue
                val name = optTrimmed(v, "name") ?: continue
                out += MediaItem(
                    id = id,
                    title = name,
                    poster = absolutize(optTrimmed(v, "thumbnailUrl") ?: optTrimmed(v, "previewUrl"), base),
                    source = SourceId.PEERTUBE,
                    year = yearFromPublishedAt(optTrimmed(v, "publishedAt")),
                    kind = MediaKind.UNKNOWN,
                    overview = optTrimmed(v, "description"),
                    runtime = formatDurationSeconds(v.optInt("duration", 0)),
                )
            }
        }
        return out
    }

    internal fun parseVideoDetailJson(
        json: String,
        fallback: MediaItem,
        instanceBase: String,
    ): MediaDetail {
        val base = normalizeBase(instanceBase)
        val rawRoot = runCatching { JSONObject(json) }.getOrNull() ?: return fallbackDetail(fallback)
        // Real detail responses are the video object itself; tolerate a wrapper.
        val root = rawRoot.optJSONObject("data") ?: rawRoot
        val hasVideo = optTrimmed(root, "uuid") != null ||
            optTrimmed(root, "id") != null ||
            optTrimmed(root, "name") != null ||
            root.has("files") ||
            root.has("streamingPlaylists")
        if (!hasVideo) return fallbackDetail(fallback)

        val uuid = optTrimmed(root, "uuid")
            ?: optTrimmed(root, "id")?.takeIf { it != "0" }
            ?: fallback.id
        val poster = absolutize(optTrimmed(root, "thumbnailUrl") ?: optTrimmed(root, "previewUrl"), base)
            ?: fallback.poster
        val synopsis = optTrimmed(root, "description") ?: fallback.overview
        val enriched = fallback.copy(
            id = uuid,
            title = optTrimmed(root, "name") ?: fallback.title,
            poster = poster,
            source = SourceId.PEERTUBE,
            year = yearFromPublishedAt(optTrimmed(root, "publishedAt")) ?: fallback.year,
            kind = MediaKind.UNKNOWN,
            overview = synopsis,
            runtime = formatDurationSeconds(root.optInt("duration", 0)) ?: fallback.runtime,
        )
        return MediaDetail(
            item = enriched,
            synopsis = synopsis,
            backdrop = enriched.poster ?: fallback.backdrop ?: fallback.poster,
            files = parseFiles(root, base),
        )
    }

    /**
     * Maps a PeerTube resolution label ("1080p", "720p") or bare id ("1080",
     * 1080) to a quality label ("1080p"). Blank/unknown/zero yields null.
     */
    internal fun resolutionLabelToQuality(labelOrId: String?): String? {
        val raw = labelOrId?.trim()?.lowercase() ?: return null
        if (raw.isBlank() || raw == "null") return null
        // Prefix, not equality: a frame-rate suffix ("4K60") would otherwise
        // fall through to the digit scan below and misread as "4p".
        if (raw.startsWith("4k")) return "2160p"
        // Scan a bounded prefix: an unbounded digit run would be copied
        // out of the matcher whole before failing to parse as an Int.
        val digits = DIGITS_REGEX.find(raw.take(64))?.value ?: return null
        val n = digits.toIntOrNull() ?: return null
        return if (n > 0) "${n}p" else null
    }

    internal fun resolutionLabelToQuality(id: Int): String? =
        if (id > 0) "${id}p" else null

    private fun parseFiles(root: JSONObject, base: String): List<FileLink> {
        val out = mutableListOf<FileLink>()
        val seen = mutableSetOf<String>()

        // HLS playlists first: each playlistUrl is an adaptive master playlist.
        val playlists = root.optJSONArray("streamingPlaylists")
        if (playlists != null) {
            for (i in 0 until minOf(playlists.length(), MAX_LIST_ITEMS)) {
                val playlist = playlists.optJSONObject(i) ?: continue
                val url = absolutize(optTrimmed(playlist, "playlistUrl"), base) ?: continue
                if (!seen.add(url)) continue
                var maxHeight: Int? = null
                var totalSize = 0L
                val pFiles = playlist.optJSONArray("files")
                if (pFiles != null) {
                    for (j in 0 until minOf(pFiles.length(), MAX_LIST_ITEMS)) {
                        val pf = pFiles.optJSONObject(j) ?: continue
                        val h = resolutionHeightOf(pf)
                        if (h != null && (maxHeight == null || h > maxHeight)) maxHeight = h
                        val s = pf.optLong("size", 0L)
                        // Saturating add: wrapped-negative totals would
                        // otherwise format as an unknown size anyway.
                        if (s > 0) {
                            totalSize = if (totalSize > Long.MAX_VALUE - s) Long.MAX_VALUE else totalSize + s
                        }
                    }
                }
                val quality = maxHeight?.let { resolutionLabelToQuality(it) }
                out += FileLink(
                    label = quality?.let { "HLS $it" } ?: "HLS",
                    url = url,
                    size = Util.formatBytes(totalSize),
                    quality = quality,
                    host = Util.hostOf(url),
                    sourceLabel = "PeerTube",
                    directUrl = url,
                    directIsHls = true,
                )
            }
        }

        // Direct files next, highest resolution first (unknown resolutions last).
        val direct = mutableListOf<Pair<Int, FileLink>>()
        val files = root.optJSONArray("files")
        if (files != null) {
            for (i in 0 until minOf(files.length(), MAX_LIST_ITEMS)) {
                val file = files.optJSONObject(i) ?: continue
                val url = absolutize(optTrimmed(file, "fileUrl"), base) ?: continue
                if (!seen.add(url)) continue
                val height = resolutionHeightOf(file)
                val quality = resolutionLabelToQuality(resolutionLabelOf(file))
                    ?: height?.let { resolutionLabelToQuality(it) }
                direct += (height ?: -1) to FileLink(
                    label = quality ?: "MP4",
                    url = url,
                    size = Util.formatBytes(file.optLong("size", 0L)),
                    quality = quality,
                    host = Util.hostOf(url),
                    sourceLabel = "PeerTube",
                    directUrl = url,
                    directIsHls = url.contains(".m3u8", ignoreCase = true),
                )
            }
        }
        out += direct.sortedByDescending { it.first }.map { it.second }
        return out
    }

    private fun fallbackDetail(item: MediaItem): MediaDetail = MediaDetail(
        item = item,
        synopsis = item.overview,
        backdrop = item.backdrop ?: item.poster,
        files = emptyList(),
    )

    private fun normalizeBase(base: String): String {
        val trimmed = base.trim().trimEnd('/')
        if (trimmed.isBlank()) return DEFAULT_INSTANCE
        return if (trimmed.contains("://")) trimmed else "https://$trimmed"
    }

    private fun absolutize(url: String?, base: String): String? {
        val u = url?.trim()?.takeIf { it.isNotBlank() && it != "null" } ?: return null
        return when {
            u.startsWith("https://", ignoreCase = true) ||
                u.startsWith("http://", ignoreCase = true) -> u
            u.startsWith("//") -> "https:$u"
            u.startsWith("/") -> base + u
            else -> "$base/$u"
        }
    }

    private fun yearFromPublishedAt(publishedAt: String?): String? {
        val s = publishedAt?.trim() ?: return null
        if (s.length < 4) return null
        val year = s.substring(0, 4)
        return year.takeIf { it.all(Char::isDigit) }
    }

    private fun formatDurationSeconds(seconds: Int): String? {
        if (seconds <= 0) return null
        val h = seconds / 3600
        val m = (seconds % 3600) / 60
        val s = seconds % 60
        val parts = buildList {
            if (h > 0) add("${h}h")
            if (m > 0) add("${m}m")
            if (s > 0) add("${s}s")
        }
        return parts.joinToString(" ").takeIf { it.isNotBlank() }
    }

    private fun resolutionHeightOf(file: JSONObject): Int? {
        val res = file.opt("resolution") ?: file.opt("resolutionId") ?: return null
        return when (res) {
            is JSONObject -> {
                val id = res.optInt("id", 0)
                if (id > 0) id else digitsOf(res.optString("label"))
            }
            is Number -> res.toInt().takeIf { it > 0 }
            else -> digitsOf(res.toString())
        }
    }

    private fun resolutionLabelOf(file: JSONObject): String? {
        val res = file.opt("resolution") ?: return null
        return when (res) {
            is JSONObject -> optTrimmed(res, "label")
                ?: res.optInt("id", 0).takeIf { it > 0 }?.toString()
            else -> res.toString().trim().takeIf { it.isNotBlank() && it != "null" }
        }
    }

    private fun digitsOf(s: String?): Int? =
        DIGITS_REGEX.find(s.orEmpty().take(64))?.value?.toIntOrNull()?.takeIf { it > 0 }

    private fun optTrimmed(obj: JSONObject, key: String): String? =
        obj.optString(key).trim().takeIf { it.isNotBlank() && it != "null" }

    // URLEncoder is form-encoding (space='+'); query/path values here use %20.
    // It also encodes '/' and '&', so a value cannot smuggle extra segments.
    private fun encode(value: String): String =
        URLEncoder.encode(value, "UTF-8").replace("+", "%20")
}
