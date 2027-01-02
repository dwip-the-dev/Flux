package com.dwip.flux.data

import org.json.JSONArray
import org.json.JSONObject

enum class SourceId(val key: String, val label: String) {
    CINEMETA("cinemeta", "Cinemeta"),
    ADDON("addon", "Stremio Addon"),
    HDHUB4U("hdhub4u", "HDHub4u"),
    FOURKHDHUB("4khdhub", "4KHDHub"),
    YTS("yts", "YTS"),
    KNABEN("knaben", "Knaben"),
    ARCHIVE_ORG("archive", "Internet Archive"),
    TMDB("tmdb", "TMDB"),
    CINEXTMA("cinextma", "Cinextma"),
    FRAMEXTV("framextv", "frameXTV"),
    CINEJOY("cinejoy", "Cinejoy"),
    GENERIC_WP("generic_wp", "Custom Site"),
    PEERTUBE("peertube", "PeerTube"),
    WIKIMEDIA("wikimedia", "Wikimedia Commons"),
    PDREVIEW("pdreview", "Public Domain Review"),
    STREAMBERT("streambert", "Streambert");

    companion object {
        fun from(key: String?): SourceId = entries.firstOrNull { it.key == key } ?: CINEMETA
    }
}

enum class MediaKind { MOVIE, SERIES, UNKNOWN }

enum class PlaybackEngineMode(val key: String, val label: String) {
    AUTO("auto", "Auto (Smart Fallback)"),
    EXOPLAYER("exo", "ExoPlayer"),
    LIBMPV("mpv", "libmpv (FFmpeg SW/HW)"),
    VLC("vlc", "VLC (libVLC)");

    companion object {
        fun from(key: String?): PlaybackEngineMode =
            entries.firstOrNull { it.key == key } ?: AUTO
    }
}

enum class FluxThemePreset(val key: String, val label: String) {
    ARCTIC_BLUE("arctic_blue", "Arctic Blue"),
    CRIMSON("crimson", "Crimson"),
    GOLD("gold", "Gold"),
    JADE("jade", "Jade"),
    ROSE_GOLD("rose_gold", "Rose Gold"),
    GRAPHITE("graphite", "Graphite"),
    WHITE("white", "Pure White");

    companion object {
        fun from(key: String?): FluxThemePreset =
            entries.firstOrNull { it.key == key } ?: ARCTIC_BLUE
    }
}

enum class SubtitleEdgeStyle(val key: String, val label: String) {
    DROP_SHADOW("shadow", "Drop Shadow"),
    OUTLINE("outline", "Outline"),
    NONE("none", "None");

    companion object {
        fun from(key: String?): SubtitleEdgeStyle = entries.firstOrNull { it.key == key } ?: DROP_SHADOW
    }
}

enum class SubtitleFontStyle(val key: String, val label: String) {
    SANS("sans", "Sans"),
    SERIF("serif", "Serif"),
    MONOSPACE("monospace", "Monospace"),
    SANS_BOLD("sans_bold", "Sans Bold");

    companion object {
        fun from(key: String?): SubtitleFontStyle = entries.firstOrNull { it.key == key } ?: SANS
    }
}

data class SubtitleStyleConfig(
    val fontSizeSp: Float = 20f,
    val textColorHex: Long = 0xFFFFFFFFL,
    val backgroundOpacity: Float = 0.45f,
    val edgeStyle: SubtitleEdgeStyle = SubtitleEdgeStyle.DROP_SHADOW,
    val fontStyle: SubtitleFontStyle = SubtitleFontStyle.SANS,
    val bottomPaddingDp: Float = 32f,
    val bold: Boolean = false,
)

data class ContentAdvisory(
    val category: String,
    val severity: String,
)

data class MediaItem(
    val id: String,
    val title: String,
    val poster: String?,
    val source: SourceId,
    val year: String? = null,
    val quality: String? = null,
    val kind: MediaKind = MediaKind.UNKNOWN,
    val backdrop: String? = null,
    val logo: String? = null,
    val rating: String? = null,
    val genres: List<String> = emptyList(),
    val overview: String? = null,
    val imdbId: String? = null,
    val addonName: String? = null,
    val addonBaseUrl: String? = null,
    val rawType: String? = null,
    val trailerYtId: String? = null,
    val runtime: String? = null,
    val certification: String? = null,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("title", title)
        put("poster", poster ?: JSONObject.NULL)
        put("source", source.key)
        put("year", year ?: JSONObject.NULL)
        put("quality", quality ?: JSONObject.NULL)
        put("kind", kind.name)
        put("backdrop", backdrop ?: JSONObject.NULL)
        put("logo", logo ?: JSONObject.NULL)
        put("rating", rating ?: JSONObject.NULL)
        put("genres", JSONArray(genres))
        put("overview", overview ?: JSONObject.NULL)
        put("imdbId", imdbId ?: JSONObject.NULL)
        put("addonName", addonName ?: JSONObject.NULL)
        put("addonBaseUrl", addonBaseUrl ?: JSONObject.NULL)
        put("rawType", rawType ?: JSONObject.NULL)
        put("trailerYtId", trailerYtId ?: JSONObject.NULL)
        put("runtime", runtime ?: JSONObject.NULL)
        put("certification", certification ?: JSONObject.NULL)
    }

    companion object {
        fun fromJson(o: JSONObject): MediaItem? {
            val id = o.optString("id").takeIf { it.isNotBlank() } ?: return null
            val gArr = o.optJSONArray("genres")
            val genres = if (gArr != null) {
                (0 until gArr.length()).mapNotNull { gArr.optString(it).takeIf { s -> s.isNotBlank() } }
            } else {
                emptyList()
            }
            return MediaItem(
                id = id,
                title = o.optString("title", "Untitled"),
                poster = o.optString("poster").takeIf { it.isNotBlank() && it != "null" },
                source = SourceId.from(o.optString("source")),
                year = o.optString("year").takeIf { it.isNotBlank() && it != "null" },
                quality = o.optString("quality").takeIf { it.isNotBlank() && it != "null" },
                kind = runCatching { MediaKind.valueOf(o.optString("kind", "UNKNOWN")) }.getOrDefault(MediaKind.UNKNOWN),
                backdrop = o.optString("backdrop").takeIf { it.isNotBlank() && it != "null" },
                logo = o.optString("logo").takeIf { it.isNotBlank() && it != "null" },
                rating = o.optString("rating").takeIf { it.isNotBlank() && it != "null" },
                genres = genres,
                overview = o.optString("overview").takeIf { it.isNotBlank() && it != "null" },
                imdbId = o.optString("imdbId").takeIf { it.isNotBlank() && it != "null" },
                addonName = o.optString("addonName").takeIf { it.isNotBlank() && it != "null" },
                addonBaseUrl = o.optString("addonBaseUrl").takeIf { it.isNotBlank() && it != "null" },
                rawType = o.optString("rawType").takeIf { it.isNotBlank() && it != "null" },
                trailerYtId = o.optString("trailerYtId").takeIf { it.isNotBlank() && it != "null" },
                runtime = o.optString("runtime").takeIf { it.isNotBlank() && it != "null" },
                certification = o.optString("certification").takeIf { it.isNotBlank() && it != "null" },
            )
        }

        fun listFromJson(raw: String?): List<MediaItem> {
            if (raw.isNullOrBlank()) return emptyList()
            return runCatching {
                val arr = JSONArray(raw)
                (0 until arr.length()).mapNotNull { idx -> arr.optJSONObject(idx)?.let { obj -> runCatching { fromJson(obj) }.getOrNull() } }
            }.getOrDefault(emptyList())
        }

        fun listToJson(items: List<MediaItem>): String {
            val arr = JSONArray()
            items.forEach { arr.put(it.toJson()) }
            return arr.toString()
        }
    }
}

data class CastMember(
    val name: String,
    val role: String? = null,
    val photo: String? = null,
)

data class TrailerItem(
    val ytId: String,
    val title: String = "Trailer",
) {
    val thumbnailUrl: String get() = "https://img.youtube.com/vi/$ytId/hqdefault.jpg"
    val watchUrl: String get() = "https://www.youtube.com/watch?v=$ytId"
}

data class EpisodeItem(
    val id: String,
    val season: Int,
    val episode: Int,
    val title: String,
    val overview: String? = null,
    val thumbnail: String? = null,
    val released: String? = null,
)

data class SubtitleTrack(
    val url: String,
    val lang: String = "eng",
    val id: String? = null,
    val source: String = "Built-in",
    /** Upstream-declared subtitle format ("srt", "vtt", "ass", "ttml") when the URL has no extension. */
    val format: String? = null,
)

data class FileLink(
    val label: String,
    val url: String,
    val size: String? = null,
    val quality: String? = null,
    val host: String = "",
    val sourceLabel: String = "",
    val likelyHevc10Bit: Boolean = false,
    val directUrl: String? = null,
    val directHeaders: Map<String, String> = emptyMap(),
    val directIsHls: Boolean = false,
    val infoHash: String? = null,
    val fileIdx: Int? = null,
    val trackers: List<String> = emptyList(),
    val seeders: Int? = null,
    val leechers: Int? = null,
    val trackerSource: String? = null,
    val externalUrl: String? = null,
    val subtitles: List<SubtitleTrack> = emptyList(),
) {
    val isTorrent: Boolean get() = !infoHash.isNullOrBlank()
    val isExternalOnly: Boolean get() = directUrl == null && !isTorrent && !externalUrl.isNullOrBlank()
}

data class MediaDetail(
    val item: MediaItem,
    val synopsis: String?,
    val backdrop: String?,
    val files: List<FileLink>,
    val runtime: String? = null,
    val cast: List<String> = emptyList(),
    val castMembers: List<CastMember> = emptyList(),
    val directors: List<String> = emptyList(),
    val writers: List<String> = emptyList(),
    val ageRating: String? = null,
    val awards: String? = null,
    val country: String? = null,
    val moviedbId: String? = null,
    val status: String? = null,
    val language: String? = null,
    val releaseInfo: String? = null,
    val trailers: List<TrailerItem> = emptyList(),
    val similar: List<MediaItem> = emptyList(),
    val episodes: List<EpisodeItem> = emptyList(),
    val advisories: List<ContentAdvisory> = emptyList(),
)

data class StreamOption(
    val label: String,
    val url: String,
    val isHls: Boolean = url.contains(".m3u8", ignoreCase = true),
    val headers: Map<String, String> = emptyMap(),
    val prefersMpv: Boolean = false,
    val subtitles: List<SubtitleTrack> = emptyList(),
)

sealed class ResolveResult {
    data class Success(val options: List<StreamOption>, val log: List<String>) : ResolveResult()
    data class Failure(val message: String, val log: List<String>) : ResolveResult()
}

/**
 * The stream the user actually played last for a history entry (the resolved
 * [StreamOption] behind the manual pick), persisted so Continue Watching
 * resumes on that exact stream after an app restart instead of re-searching
 * and landing on whatever ranks first today. Headers are playback headers
 * (Referer/Cookie/UA) captured at play time; they live in the same private
 * prefs file as the rest of history and are excluded from backups.
 */
data class PersistedStreamRef(
    val url: String,
    val label: String? = null,
    val isHls: Boolean = false,
    val headers: Map<String, String> = emptyMap(),
    val prefersMpv: Boolean = false,
    val subtitles: List<SubtitleTrack> = emptyList(),
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("url", url)
        put("label", label ?: JSONObject.NULL)
        put("isHls", isHls)
        put("prefersMpv", prefersMpv)
        put("headers", JSONObject(headers))
        put("subtitles", org.json.JSONArray().apply {
            subtitles.forEach { sub ->
                put(JSONObject().apply {
                    put("url", sub.url)
                    put("lang", sub.lang)
                    put("id", sub.id ?: JSONObject.NULL)
                    put("source", sub.source)
                    sub.format?.takeIf { it.isNotBlank() }?.let { put("format", it) }
                })
            }
        })
    }

    companion object {
        /**
         * True when [url]'s host must never be persisted/replayed: ephemeral
         * loopback (torrent engine) and other non-public hosts (metadata,
         * link-local) die with the process or were planted by a restored
         * backup. Public http(s) hosts only.
         */
        private fun isPersistableUrl(url: String): Boolean {
            val trimmed = url.trim()
            if (!trimmed.startsWith("http://", ignoreCase = true) &&
                !trimmed.startsWith("https://", ignoreCase = true)
            ) {
                return false
            }
            val host = runCatching { java.net.URI(trimmed).host }.getOrNull().orEmpty()
            return host.isNotBlank() && !Http.isNonPublicHost(host)
        }

        fun fromJson(o: JSONObject?): PersistedStreamRef? {
            if (o == null) return null
            val url = o.optString("url").trim()
            if (!isPersistableUrl(url)) return null
            val headers = mutableMapOf<String, String>()
            o.optJSONObject("headers")?.let { h ->
                for (key in h.keys()) {
                    val value = h.optString(key)
                    if (key.isNotBlank() && value.isNotBlank()) headers[key] = value
                }
            }
            val subs = mutableListOf<SubtitleTrack>()
            o.optJSONArray("subtitles")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val so = arr.optJSONObject(i) ?: continue
                    val subUrl = so.optString("url").trim()
                    if (!subUrl.startsWith("http://", ignoreCase = true) &&
                        !subUrl.startsWith("https://", ignoreCase = true) &&
                        !subUrl.startsWith("file://", ignoreCase = true)
                    ) {
                        continue
                    }
                    subs += SubtitleTrack(
                        url = subUrl,
                        lang = so.optString("lang").takeIf { it.isNotBlank() } ?: "und",
                        id = so.optString("id").takeIf { it.isNotBlank() && it != "null" },
                        source = so.optString("source").takeIf { it.isNotBlank() } ?: "Built-in",
                        format = so.optString("format").takeIf { it.isNotBlank() && it != "null" },
                    )
                }
            }
            return PersistedStreamRef(
                url = url,
                label = o.optString("label").takeIf { it.isNotBlank() && it != "null" },
                isHls = o.optBoolean("isHls", false),
                headers = headers,
                prefersMpv = o.optBoolean("prefersMpv", false),
                subtitles = subs,
            )
        }

        /**
         * Captures [option] for persistence, or null when its URL must not
         * be persisted (loopback torrent-engine URLs, non-public hosts).
         * Headers are sanitized (valid token names, no CR/LF in values — a
         * poisoned header must never be replayed), capped in count/length.
         */
        fun fromStreamOption(option: StreamOption): PersistedStreamRef? {
            val url = option.url.trim()
            if (!isPersistableUrl(url)) return null
            val headers = LinkedHashMap<String, String>()
            for ((name, value) in option.headers) {
                if (headers.size >= 16) break
                val cleanName = name.trim()
                val cleanValue = value.trim()
                if (cleanName.isEmpty() || cleanName.any { it.isWhitespace() || it == ':' || it.code < 0x20 }) continue
                if (cleanValue.any { it == '\r' || it == '\n' }) continue
                headers[cleanName] = cleanValue.take(2048)
            }
            return PersistedStreamRef(
                url = url,
                label = option.label.trim().takeIf { it.isNotBlank() }?.take(200),
                isHls = option.isHls,
                headers = headers,
                prefersMpv = option.prefersMpv,
                subtitles = option.subtitles,
            )
        }
    }
}

data class HistoryEntry(
    val item: MediaItem,
    val positionMs: Long,
    val durationMs: Long,
    val updatedAt: Long,
    val episodeLabel: String? = null,
    val isNextUp: Boolean = false,
    val season: Int? = null,
    val episode: Int? = null,
    val episodeTitle: String? = null,
    val episodeThumb: String? = null,
    val lastStream: PersistedStreamRef? = null,
) {
    val progress: Float
        get() = if (durationMs <= 0L) 0f else (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)

    fun toJson(): JSONObject = JSONObject().apply {
        put("item", item.toJson())
        put("position", positionMs)
        put("duration", durationMs)
        put("updated", updatedAt)
        put("episodeLabel", episodeLabel ?: JSONObject.NULL)
        put("isNextUp", isNextUp)
        put("season", season ?: JSONObject.NULL)
        put("episode", episode ?: JSONObject.NULL)
        put("episodeTitle", episodeTitle ?: JSONObject.NULL)
        put("episodeThumb", episodeThumb ?: JSONObject.NULL)
        put("lastStream", lastStream?.toJson() ?: JSONObject.NULL)
    }

    companion object {
        fun fromJson(o: JSONObject): HistoryEntry? {
            val item = MediaItem.fromJson(o.optJSONObject("item") ?: return null) ?: return null
            return HistoryEntry(
                item = item,
                positionMs = o.optLong("position"),
                durationMs = o.optLong("duration"),
                updatedAt = o.optLong("updated"),
                episodeLabel = o.optString("episodeLabel").takeIf { it.isNotBlank() && it != "null" },
                isNextUp = o.optBoolean("isNextUp", false),
                season = if (o.has("season") && !o.isNull("season")) o.optInt("season") else null,
                episode = if (o.has("episode") && !o.isNull("episode")) o.optInt("episode") else null,
                episodeTitle = o.optString("episodeTitle").takeIf { it.isNotBlank() && it != "null" },
                episodeThumb = o.optString("episodeThumb").takeIf { it.isNotBlank() && it != "null" },
                lastStream = PersistedStreamRef.fromJson(o.optJSONObject("lastStream")),
            )
        }

        fun listFromJson(raw: String?): List<HistoryEntry> {
            if (raw.isNullOrBlank()) return emptyList()
            return runCatching {
                val arr = JSONArray(raw)
                (0 until arr.length()).mapNotNull { idx -> arr.optJSONObject(idx)?.let { obj -> runCatching { fromJson(obj) }.getOrNull() } }
            }.getOrDefault(emptyList())
        }

        fun listToJson(items: List<HistoryEntry>): String {
            val arr = JSONArray()
            items.forEach { arr.put(it.toJson()) }
            return arr.toString()
        }
    }
}

enum class DownloadStatus {
    QUEUED,
    DOWNLOADING,
    PAUSED,
    COMPLETED,
    FAILED,
}

data class DownloadConfig(
    val downloadTreeUri: String = "",
    val directoryLabel: String = "",
    val preferredResolution: String = "Auto",
    val maxSizeGb: Float = 0f,
    val wifiOnly: Boolean = false,
) {
    val isConfigured: Boolean get() = downloadTreeUri.isNotBlank()
}

data class DownloadTask(
    val id: String,
    val item: MediaItem,
    val fileLabel: String,
    val sourceLabel: String,
    val quality: String? = null,
    val sizeLabel: String? = null,
    val url: String,
    val isTorrent: Boolean = false,
    /** Torrent file index chosen in the download sheet (episode-exact resolve). */
    val fileIdx: Int? = null,
    val headers: Map<String, String> = emptyMap(),
    val localUri: String? = null,
    val bytesDownloaded: Long = 0L,
    val totalBytes: Long = 0L,
    val speedBps: Long = 0L,
    val status: DownloadStatus = DownloadStatus.QUEUED,
    val errorMessage: String? = null,
    val addedAt: Long = System.currentTimeMillis(),
) {
    val progress: Float
        get() = if (totalBytes <= 0L) 0f else (bytesDownloaded.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)

    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("item", item.toJson())
        put("fileLabel", fileLabel)
        put("sourceLabel", sourceLabel)
        put("quality", quality ?: JSONObject.NULL)
        put("sizeLabel", sizeLabel ?: JSONObject.NULL)
        put("url", url)
        put("isTorrent", isTorrent)
        if (fileIdx != null) put("fileIdx", fileIdx)
        put("headers", JSONObject().apply { headers.forEach { (k, v) -> put(k, v) } })
        put("localUri", localUri ?: JSONObject.NULL)
        put("bytesDownloaded", bytesDownloaded)
        put("totalBytes", totalBytes)
        put("status", status.name)
        put("errorMessage", errorMessage ?: JSONObject.NULL)
        put("addedAt", addedAt)
    }

    companion object {
        fun fromJson(o: JSONObject): DownloadTask? {
            val id = o.optString("id").takeIf { it.isNotBlank() } ?: return null
            val item = MediaItem.fromJson(o.optJSONObject("item") ?: return null) ?: return null
            val hdrObj = o.optJSONObject("headers")
            val hdrs = buildMap {
                hdrObj?.keys()?.forEachRemaining { k ->
                    val v = hdrObj.optString(k)
                    if (v.isNotBlank()) put(k, v)
                }
            }
            return DownloadTask(
                id = id,
                item = item,
                fileLabel = o.optString("fileLabel", item.title),
                sourceLabel = o.optString("sourceLabel", ""),
                quality = o.optString("quality").takeIf { it.isNotBlank() && it != "null" },
                sizeLabel = o.optString("sizeLabel").takeIf { it.isNotBlank() && it != "null" },
                url = o.optString("url"),
                isTorrent = o.optBoolean("isTorrent", false),
                fileIdx = if (o.has("fileIdx") && !o.isNull("fileIdx")) o.optInt("fileIdx", -1).takeIf { it >= 0 } else null,
                headers = hdrs,
                localUri = o.optString("localUri").takeIf { it.isNotBlank() && it != "null" },
                bytesDownloaded = o.optLong("bytesDownloaded", 0L),
                totalBytes = o.optLong("totalBytes", 0L),
                status = runCatching { DownloadStatus.valueOf(o.optString("status", "QUEUED")) }.getOrDefault(DownloadStatus.QUEUED),
                errorMessage = o.optString("errorMessage").takeIf { it.isNotBlank() && it != "null" },
                addedAt = o.optLong("addedAt", System.currentTimeMillis()),
            )
        }

        fun listFromJson(raw: String?): List<DownloadTask> {
            if (raw.isNullOrBlank()) return emptyList()
            return runCatching {
                val arr = JSONArray(raw)
                (0 until arr.length()).mapNotNull { idx -> arr.optJSONObject(idx)?.let { obj -> runCatching { fromJson(obj) }.getOrNull() } }
            }.getOrDefault(emptyList())
        }

        fun listToJson(list: List<DownloadTask>): String =
            JSONArray().apply { list.forEach { put(it.toJson()) } }.toString()
    }
}

data class TraktDeviceCode(
    val deviceCode: String,
    val userCode: String,
    val verificationUrl: String,
    val expiresInSec: Int,
    val intervalSec: Int,
)

data class CloudStreamPluginConfig(
    val id: String,
    val name: String,
    val repoName: String,
    val repoUrl: String,
    val pluginUrl: String,
    val internalName: String = "",
    val language: String = "en",
    val tvTypes: List<String> = listOf("Movie", "TvSeries"),
    val iconUrl: String? = null,
    val version: Int = 1,
    val enabled: Boolean = false,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("name", name)
        put("repoName", repoName)
        put("repoUrl", repoUrl)
        put("pluginUrl", pluginUrl)
        put("internalName", internalName)
        put("language", language)
        put("tvTypes", JSONArray(tvTypes))
        put("iconUrl", iconUrl ?: JSONObject.NULL)
        put("version", version)
        put("enabled", enabled)
    }

    companion object {
        fun fromJson(o: JSONObject): CloudStreamPluginConfig? {
            val id = o.optString("id").takeIf { it.isNotBlank() } ?: return null
            // Strict http(s) + public-host https upgrade at persistence
            // time too (the download sink re-checks regardless).
            val url = httpUrlTextOrNull(o.optString("pluginUrl"))
                ?.let { upgradePublicHttpScheme(it) } ?: return null
            val typesArr = o.optJSONArray("tvTypes")
            val types = if (typesArr != null) {
                (0 until typesArr.length()).mapNotNull { typesArr.optString(it).takeIf { s -> s.isNotBlank() } }
            } else listOf("Movie", "TvSeries")
            return CloudStreamPluginConfig(
                id = id,
                name = o.optString("name", id),
                repoName = o.optString("repoName", "CloudStream Repo"),
                repoUrl = httpUrlTextOrNull(o.optString("repoUrl"))?.let { upgradePublicHttpScheme(it) } ?: url,
                pluginUrl = url,
                internalName = o.optString("internalName", ""),
                language = o.optString("language", "en"),
                tvTypes = types,
                iconUrl = httpUrlTextOrNull(o.optString("iconUrl"))?.let { upgradePublicHttpScheme(it) },
                version = o.optInt("version", 1),
                // Preserve an explicitly stored user enable; default off.
                enabled = if (o.has("enabled")) o.optBoolean("enabled", false) else false,
            )
        }

        fun listFromJson(raw: String?): List<CloudStreamPluginConfig> {
            if (raw.isNullOrBlank()) return emptyList()
            return runCatching {
                val arr = JSONArray(raw)
                (0 until arr.length()).mapNotNull { idx -> arr.optJSONObject(idx)?.let { obj -> runCatching { fromJson(obj) }.getOrNull() } }
            }.getOrDefault(emptyList())
        }

        fun listToJson(list: List<CloudStreamPluginConfig>): String =
            JSONArray().apply { list.forEach { put(it.toJson()) } }.toString()
    }
}

enum class DebridProvider(val key: String, val label: String) {
    REAL_DEBRID("realdebrid", "Real-Debrid"),
    TORBOX("torbox", "TorBox"),
    ALLDEBRID("alldebrid", "AllDebrid"),
}

enum class DebridItemKind { TORRENT, DOWNLOAD }

data class DebridCloudFile(
    val id: String,
    val provider: DebridProvider,
    val kind: DebridItemKind,
    val name: String,
    val bytes: Long,
    val status: String,
    val addedIso: String? = null,
    val directUrl: String? = null,
    val lockedLink: String? = null,
    val infoHash: String? = null,
    val fileId: Int = 0,
) {
    val sizeLabel: String get() = Util.formatBytes(bytes) ?: "Unknown size"
}

enum class IntroSkipKind { INTRO, RECAP, OUTRO, POST_CREDITS }

data class IntroSkipSegment(
    val kind: IntroSkipKind,
    val startMs: Long,
    val endMs: Long,
    val label: String,
    val source: String = "IntroDB",
)

data class IntroSkipData(
    val intro: IntroSkipSegment? = null,
    val recap: IntroSkipSegment? = null,
    val outro: IntroSkipSegment? = null,
    val postCredits: IntroSkipSegment? = null,
) {
    val all: List<IntroSkipSegment> get() = listOfNotNull(intro, recap, outro, postCredits)
}

enum class CustomListProvider(val key: String, val label: String) {
    TRAKT("trakt", "Trakt"),
    SIMKL("simkl", "Simkl"),
    LETTERBOXD("letterboxd", "Letterboxd");

    companion object {
        fun from(key: String?): CustomListProvider = entries.firstOrNull { it.key == key } ?: TRAKT
    }
}

data class CustomListConfig(
    val id: String,
    val title: String,
    val urlOrSlug: String,
    val provider: CustomListProvider,
    val enabled: Boolean = true,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("title", title)
        put("urlOrSlug", urlOrSlug)
        put("provider", provider.key)
        put("enabled", enabled)
    }

    companion object {
        fun fromJson(o: JSONObject): CustomListConfig? {
            val id = o.optString("id").takeIf { it.isNotBlank() } ?: return null
            val urlOrSlug = o.optString("urlOrSlug").takeIf { it.isNotBlank() } ?: return null
            return CustomListConfig(
                id = id,
                title = o.optString("title", "Custom List"),
                urlOrSlug = urlOrSlug,
                provider = CustomListProvider.from(o.optString("provider")),
                enabled = o.optBoolean("enabled", true),
            )
        }

        fun listFromJson(raw: String?): List<CustomListConfig> {
            if (raw.isNullOrBlank()) return emptyList()
            return runCatching {
                val arr = JSONArray(raw)
                (0 until arr.length()).mapNotNull { idx -> arr.optJSONObject(idx)?.let { obj -> runCatching { fromJson(obj) }.getOrNull() } }
            }.getOrDefault(emptyList())
        }

        fun listToJson(list: List<CustomListConfig>): String =
            JSONArray().apply { list.forEach { put(it.toJson()) } }.toString()
    }
}

data class CustomListRow(
    val config: CustomListConfig,
    val items: List<MediaItem> = emptyList(),
    val loading: Boolean = false,
    val error: String? = null,
)

data class VadSyncResult(
    val offsetSec: Double,
    val speedRatio: Double = 1.0,
    val confidence: Float,
    val sampledChunks: Int,
    val message: String,
)

data class HouseholdProfile(
    val id: String,
    val name: String,
    val avatarColorHex: Long = 0xFFE50914L,
    val avatarId: String = "bram",
    val customAvatarUrl: String = "",
    val pinCode: String = "",
    val biometricEnabled: Boolean = false,
    val usePrimaryAddons: Boolean = true,
    val isKids: Boolean = false,
    val maxCertification: String = "",
    val blockUnrated: Boolean = false,
    val blockedAddonIds: List<String> = emptyList(),
    val traktClientId: String = "",
    val traktClientSecret: String = "",
    val traktAccessToken: String = "",
    val traktRefreshToken: String = "",
    val traktUsername: String = "",
    val simklClientId: String = "",
    val simklAccessToken: String = "",
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("name", name)
        put("avatarColorHex", avatarColorHex)
        put("avatarId", avatarId)
        put("customAvatarUrl", customAvatarUrl)
        put("biometricEnabled", biometricEnabled)
        put("usePrimaryAddons", usePrimaryAddons)
        put("isKids", isKids)
        put("maxCertification", maxCertification)
        put("blockUnrated", blockUnrated)
        put("blockedAddonIds", JSONArray(blockedAddonIds))
        // Token fields are deliberately NOT serialized: they live only in
        // the profile-scoped prefs keys (Prefs getters read those), and
        // duplicating secrets into the profiles JSON made them survive
        // disconnect and leak into every backup export.
    }

    companion object {
        fun defaultProfiles(): List<HouseholdProfile> = listOf(
            HouseholdProfile(
                id = "main",
                name = "Main",
                avatarColorHex = 0xFFE86A8DL,
                avatarId = "bram",
                isKids = false,
            ),
            HouseholdProfile(
                id = "kids",
                name = "Kids",
                avatarColorHex = 0xFF10B981L,
                avatarId = "owl",
                isKids = true,
                maxCertification = "PG",
                blockUnrated = true,
            ),
        )

        fun fromJson(o: JSONObject): HouseholdProfile? {
            val id = o.optString("id").takeIf { it.isNotBlank() } ?: return null
            val bArr = o.optJSONArray("blockedAddonIds")
            val blocked = if (bArr != null) {
                (0 until bArr.length()).mapNotNull { bArr.optString(it).takeIf { s -> s.isNotBlank() } }
            } else emptyList()
            return HouseholdProfile(
                id = id,
                name = o.optString("name", id),
                avatarColorHex = o.optLong("avatarColorHex", 0xFFE50914L),
                avatarId = o.optString("avatarId", "bram"),
                customAvatarUrl = o.optString("customAvatarUrl", ""),
                pinCode = o.optString("pinCode", ""),
                biometricEnabled = o.optBoolean("biometricEnabled", false),
                usePrimaryAddons = o.optBoolean("usePrimaryAddons", true),
                isKids = o.optBoolean("isKids", false),
                maxCertification = o.optString("maxCertification", ""),
                blockUnrated = o.optBoolean("blockUnrated", false),
                blockedAddonIds = blocked,
                traktClientId = o.optString("traktClientId", ""),
                traktClientSecret = o.optString("traktClientSecret", ""),
                traktAccessToken = o.optString("traktAccessToken", ""),
                traktRefreshToken = o.optString("traktRefreshToken", ""),
                traktUsername = o.optString("traktUsername", ""),
                simklClientId = o.optString("simklClientId", ""),
                simklAccessToken = o.optString("simklAccessToken", ""),
            )
        }

        fun listFromJson(raw: String?): List<HouseholdProfile> {
            if (raw.isNullOrBlank()) return defaultProfiles()
            val parsed = runCatching {
                val arr = JSONArray(raw)
                (0 until arr.length()).mapNotNull { idx -> arr.optJSONObject(idx)?.let { obj -> runCatching { fromJson(obj) }.getOrNull() } }
            }.getOrDefault(emptyList())
            return parsed.ifEmpty { defaultProfiles() }
        }

        fun listToJson(list: List<HouseholdProfile>): String =
            JSONArray().apply { list.forEach { put(it.toJson()) } }.toString()
    }
}

data class StreamCompatibility(
    val compatible: Boolean = true,
    val warningBadge: String? = null,
    val usesSoftwareFallback: Boolean = false,
)

data class PersonCreditItem(
    val mediaItem: MediaItem,
    val characterOrJob: String? = null,
    val popularity: Double = 0.0,
    val releaseDate: String? = null,
)

data class PersonDetail(
    val tmdbId: Int? = null,
    val name: String,
    val photo: String? = null,
    val birthdayLine: String? = null,
    val birthPlace: String? = null,
    val knownFor: String? = null,
    val biography: String? = null,
    val popularCredits: List<PersonCreditItem> = emptyList(),
    val latestCredits: List<PersonCreditItem> = emptyList(),
    val allCreditsCount: Int = 0,
)

data class IdentifiedSong(
    val title: String,
    val artist: String,
    val album: String? = null,
    val releaseDate: String? = null,
    val coverUrl: String? = null,
    val appleMusicUrl: String? = null,
    val spotifyUrl: String? = null,
    val sourceLabel: String = "Audio Fingerprint",
)

data class WatchedMediaRecord(
    val item: MediaItem,
    val plays: Int = 1,
    val watchedEpisodesCount: Int = 0,
    val totalEpisodesCount: Int = 0,
    val runtimeMinutes: Int = 0,
    val lastWatchedAtMs: Long = 0L,
) {
    val isCompleted: Boolean
        get() = if (item.kind == MediaKind.SERIES) {
            totalEpisodesCount > 0 && watchedEpisodesCount >= totalEpisodesCount
        } else {
            true
        }

    fun toJson(): JSONObject = JSONObject().apply {
        put("item", item.toJson())
        put("plays", plays)
        put("watchedEpisodesCount", watchedEpisodesCount)
        put("totalEpisodesCount", totalEpisodesCount)
        put("runtimeMinutes", runtimeMinutes)
        put("lastWatchedAtMs", lastWatchedAtMs)
    }

    companion object {
        fun fromJson(o: JSONObject): WatchedMediaRecord? {
            val itemObj = o.optJSONObject("item") ?: return null
            val item = MediaItem.fromJson(itemObj) ?: return null
            return WatchedMediaRecord(
                item = item,
                plays = o.optInt("plays", 1).coerceAtLeast(1),
                watchedEpisodesCount = o.optInt("watchedEpisodesCount", 0),
                totalEpisodesCount = o.optInt("totalEpisodesCount", 0),
                runtimeMinutes = o.optInt("runtimeMinutes", 0),
                lastWatchedAtMs = o.optLong("lastWatchedAtMs", 0L),
            )
        }

        fun listFromJson(raw: String?): List<WatchedMediaRecord> {
            if (raw.isNullOrBlank()) return emptyList()
            return runCatching {
                val arr = JSONArray(raw)
                (0 until arr.length()).mapNotNull { idx -> arr.optJSONObject(idx)?.let { obj -> runCatching { fromJson(obj) }.getOrNull() } }
            }.getOrDefault(emptyList())
        }

        fun listToJson(list: List<WatchedMediaRecord>): String =
            JSONArray().apply { list.forEach { put(it.toJson()) } }.toString()
    }
}
