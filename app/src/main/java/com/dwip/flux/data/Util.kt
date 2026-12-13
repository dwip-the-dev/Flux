package com.dwip.flux.data

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONObject

/**
 * Tolerant numeric reads for server JSON: Android org.json's optInt/optLong/optDouble do NOT
 * coerce numeric strings (desktop test json does, masking on-device bugs), so a field sent
 * as `"148"` silently fell back to the default on-device. These accept Number and
 * numeric-string values alike; missing/NULL/garbage yield [default].
 */
fun JSONObject.optTolerantLong(key: String, default: Long = 0L): Long = when (val value = opt(key)) {
    null, JSONObject.NULL -> default
    is Number -> value.toLong()
    is String -> value.trim().toLongOrNull() ?: value.trim().toDoubleOrNull()?.toLong() ?: default
    else -> default
}

fun JSONObject.optTolerantInt(key: String, default: Int = 0): Int =
    optTolerantLong(key, default.toLong())
        .coerceIn(Int.MIN_VALUE.toLong(), Int.MAX_VALUE.toLong()).toInt()

fun JSONObject.optTolerantDouble(key: String, default: Double = 0.0): Double = when (val value = opt(key)) {
    null, JSONObject.NULL -> default
    is Number -> value.toDouble()
    is String -> value.trim().toDoubleOrNull() ?: default
    else -> default
}

object Util {

    /**
     * True when the active network is metered (cellular / metered Wi-Fi):
     * no NET_CAPABILITY_NOT_METERED capability. Used to tighten stream-fetch
     * timeouts and skip background prefetching on mobile data.
     */
    fun isMeteredConnection(context: Context): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return false
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
    }
    private val qualityRegex = Regex("(?i)(?<![a-z0-9])((?:2160|1080|720|480|360)p|4k)(?:\\d{2,3}(?:fps?)?)?(?![a-z0-9])")
    private val yearRegex = Regex("(?<![0-9])((?:19|20)\\d{2})(?![0-9])")
    // Negative lookahead: a bitrate like "8.1 Mbps" (or "8.1 Mb/s") must not be
    // read as an "8.1 MB" file size — the B is followed by another letter (or '/').
    // Thousands separators ("1,234 MB" must not degrade to "234 MB"), T/K units
    // and GiB/MiB spellings are accepted alongside the plain GB/MB forms.
    private val sizeRegex = Regex("(?i)((?:\\d{1,3}(?:,\\d{3})+|\\d+)(?:\\.\\d+)?\\s*[tgkm]i?b)(?![A-Za-z/])")
    // Standalone HLS format token ("1080p • HLS • H.264", "Movie.1080p.HLS.x264"):
    // bounded by non-alphanumerics on both sides so "HLS" buried inside another
    // word does not fire. The second pattern covers squashed Pengu-style
    // filenames ("1080pHLSH.2648.1Mbps..."), where the format tag is glued
    // between the quality and the codec; the MKV equivalent ("1080pMKVH.264...")
    // never matches either pattern.
    private val hlsTokenRegex = Regex("(?i)(?<![A-Za-z0-9])HLS(?![A-Za-z0-9])")
    private val hlsGluedToQualityRegex = Regex("(?i)(?:2160p|1080p|720p|480p|360p)HLS(?:H\\.?26[45]|HEVC|X26[45])")
    private val seriesRegex = Regex("(?i)(season\\s*\\d+|\\bs\\d{1,2}\\b|all episodes|complete series|web series|full series)")
    // Word-bounded: bare "dv" matched "Adventure"/"DVDRip", and bare hevc/x265 is not necessarily 10-bit.
    private val hevc10BitRegex = Regex("(?i)(\\b10-?bit\\b|\\bdv\\b|dolby[-\\s]*vision|hdr10\\+?|dovi)")
    // Hoisted: these ran per stream item during parsing/sorting (compiling a
    // fresh Regex per call is a major part of stream-selection jank).
    private val whitespaceRegex = Regex("\\s+")
    private val privateUseRegex = Regex("[\\uE000-\\uF8FF]")
    private val hexInfoHashRegex = Regex("^[a-fA-F0-9]{40}$")
    private val base32InfoHashRegex = Regex("^[a-zA-Z2-7]{32}$")
    private val kidsBlockedRegex = Regex("\\b(xxx|hentai|18\\+|nsfw|porn)\\b")

    fun qualityOf(text: String): String? {
        // Return the highest quality mentioned (multi-quality packs list low first), not the first match.
        val normalized = qualityRegex.findAll(text).map { m ->
            val core = m.groupValues[1]
            if (core.equals("4k", true) || core.equals("2160p", true)) "4K" else core.lowercase()
        }.toList()
        return normalized.minByOrNull { qualityRank(it) }
    }

    fun isLikelyHevc10Bit(text: String): Boolean = hevc10BitRegex.containsMatchIn(text)

    fun qualityRank(quality: String?, decodes4kMain10: Boolean = true): Int = when (quality?.lowercase()) {
        "4k", "2160p" -> if (decodes4kMain10) 0 else 2
        "1080p" -> if (decodes4kMain10) 1 else 0
        "720p" -> if (decodes4kMain10) 2 else 1
        "480p" -> 3
        "360p" -> 4
        else -> 5
    }

    private val seederRegex = Regex("(?i)(?:👤|👥|seeds?|seeders?)\\s*[:=]?\\s*(\\d+)")
    private val leecherRegex = Regex("(?i)(?:👥\\s*\\d+\\s*/\\s*(\\d+)|(?:leech(?:ers)?|peers?)\\s*[:=]?\\s*(\\d+))")
    private val indexerRegex = Regex("(?:⚙️|🌐)\\s*([^\\s|·]+)")

    fun parseSeeders(text: String): Int? =
        seederRegex.find(text)?.groupValues?.get(1)?.toIntOrNull()

    fun parseLeechers(text: String): Int? {
        val m = leecherRegex.find(text) ?: return null
        return (m.groupValues[1].ifBlank { m.groupValues[2] }).toIntOrNull()
    }

    fun parseTrackerSource(text: String): String? =
        indexerRegex.find(text)?.groupValues?.get(1)?.trim()?.takeIf { it.isNotBlank() }

    fun fileComparator(decodes4kMain10: Boolean): Comparator<FileLink> =
        compareBy<FileLink> {
            // Auto-deprioritize streams with hardware codec/HDR incompatibilities (e.g., DV P7 or missing HW AV1)
            val compat = DeviceCapabilities.checkStreamCompatibility(it.label, it.quality)
            if (compat.compatible) 0 else 1
        }
            .thenBy {
                // Instant / direct / cached links ahead of raw P2P torrent links unless cached/debrid
                if (it.isTorrent && it.directUrl == null && !it.label.contains("⚡") && !it.label.contains("[RD+]") && !it.label.contains("[TB+]") && !it.label.contains("[AD+]")) 1 else 0
            }
            .thenBy { qualityRank(it.quality, decodes4kMain10) }
            .thenBy {
                // On devices without 4K Main10 HW support, prefer x264 / non-10bit first when quality ties
                if (!decodes4kMain10 && it.likelyHevc10Bit) 1 else 0
            }
            .thenByDescending { it.seeders ?: 0 }
            .thenBy { if (it.label.contains("⚡")) 0 else 1 }
            .thenByDescending { sizeToBytes(it.size) ?: -1L }

    /**
     * Sort key with the exact [fileComparator] ordering, but computed once
     * per link. The comparator re-runs compatibility checks (and historically
     * recompiled regexes) on every comparison — O(n log n) times per batch —
     * which made large stream sheets stutter while sorting.
     */
    private data class StreamSortKey(
        val incompatible: Int,
        val rawTorrent: Int,
        val quality: Int,
        val hevcDeprioritized: Int,
        val seedersDesc: Int,
        val noBolt: Int,
        val sizeDesc: Long,
    ) : Comparable<StreamSortKey> {
        override fun compareTo(other: StreamSortKey): Int = when (val c = incompatible.compareTo(other.incompatible)) {
            0 -> when (val c2 = rawTorrent.compareTo(other.rawTorrent)) {
                0 -> when (val c3 = quality.compareTo(other.quality)) {
                    0 -> when (val c4 = hevcDeprioritized.compareTo(other.hevcDeprioritized)) {
                        0 -> when (val c5 = seedersDesc.compareTo(other.seedersDesc)) {
                            0 -> when (val c6 = noBolt.compareTo(other.noBolt)) {
                                0 -> sizeDesc.compareTo(other.sizeDesc)
                                else -> c6
                            }
                            else -> c5
                        }
                        else -> c4
                    }
                    else -> c3
                }
                else -> c2
            }
            else -> c
        }
    }

    private fun streamSortKey(link: FileLink, decodes4kMain10: Boolean): StreamSortKey {
        val compat = DeviceCapabilities.checkStreamCompatibility(link.label, link.quality)
        return StreamSortKey(
            incompatible = if (compat.compatible) 0 else 1,
            rawTorrent = if (link.isTorrent && link.directUrl == null && !link.label.contains("⚡") && !link.label.contains("[RD+]") && !link.label.contains("[TB+]") && !link.label.contains("[AD+]")) 1 else 0,
            quality = qualityRank(link.quality, decodes4kMain10),
            hevcDeprioritized = if (!decodes4kMain10 && link.likelyHevc10Bit) 1 else 0,
            seedersDesc = -(link.seeders ?: 0),
            noBolt = if (link.label.contains("⚡")) 0 else 1,
            sizeDesc = -(sizeToBytes(link.size) ?: -1L),
        )
    }

    /** [fileComparator] ordering with keys precomputed once per link. */
    fun sortStreams(links: List<FileLink>, decodes4kMain10: Boolean): List<FileLink> =
        links.map { it to streamSortKey(it, decodes4kMain10) }
            .sortedBy { it.second }
            .map { it.first }

    private fun certRank(cert: String?): Int {
        val c = cert?.trim()?.uppercase().orEmpty()
        return when {
            c.isBlank() -> -1
            c in setOf("G", "TV-Y", "TV-G", "U", "ALL") -> 0
            c in setOf("PG", "TV-Y7", "TV-Y7-FV", "TV-PG", "7+", "10+") -> 1
            c in setOf("PG-13", "TV-14", "12", "12+", "13+", "14+") -> 2
            c in setOf("R", "TV-MA", "NC-17", "16", "16+", "18", "18+", "X", "NR", "UNRATED") -> 3
            else -> 2
        }
    }

    /**
     * Enforces household profile parental & content restrictions across Home catalogs, Search,
     * and Detail playback.
     */
    fun isAllowedForProfile(
        item: MediaItem,
        profile: HouseholdProfile,
        blockedAddonNamesOrUrls: Set<String> = emptySet(),
    ): Boolean {
        val srcUrl = item.addonBaseUrl?.trim()?.removeSuffix("/")
        val srcName = item.addonName?.trim()
        if (srcUrl != null && blockedAddonNamesOrUrls.any { srcUrl.contains(it, ignoreCase = true) || it.contains(srcUrl, ignoreCase = true) }) {
            return false
        }
        if (srcName != null && blockedAddonNamesOrUrls.any { srcName.equals(it, ignoreCase = true) }) {
            return false
        }
        if (!profile.isKids && !profile.blockUnrated && profile.maxCertification.isBlank()) return true

        val itemRank = certRank(item.certification)
        val maxRank = if (profile.maxCertification.isNotBlank()) certRank(profile.maxCertification).coerceAtLeast(0)
        else if (profile.isKids) 1 else 3

        if (itemRank < 0) {
            if (profile.blockUnrated) return false
        } else if (itemRank > maxRank) {
            return false
        }

        if (profile.isKids) {
            val gText = item.genres.joinToString(" ").lowercase()
            if (gText.contains("horror") || gText.contains("erotic") || gText.contains("adult")) return false
            val text = "${item.title} ${item.overview.orEmpty()}".lowercase()
            if (kidsBlockedRegex.containsMatchIn(text)) return false
        }
        return true
    }

    private val btihRegex = Regex("(?i)(?:btih:|/)([a-f0-9]{40}|[a-z2-7]{32})(?=[^a-z0-9]|$)")

    fun extractInfoHash(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val trimmed = raw.trim()
        if (trimmed.matches(hexInfoHashRegex) || trimmed.matches(base32InfoHashRegex)) {
            return trimmed.lowercase()
        }
        return btihRegex.find(trimmed)?.groupValues?.get(1)?.lowercase()
    }

    /**
     * Groups duplicate results returned by multiple Stremio/Nuvio/CloudStream addons when they share
     * the same torrent infoHash (or identical normalized stream URL) into a single merged FileLink.
     */
    fun deduplicateStreams(links: List<FileLink>): List<FileLink> {
        if (links.size <= 1) return links
        val grouped = LinkedHashMap<String, MutableList<FileLink>>(links.size)
        for (link in links) {
            val hash = (link.infoHash ?: extractInfoHash(link.url))?.lowercase()
            val key = when {
                !hash.isNullOrBlank() -> "ih:$hash:${link.fileIdx ?: -1}"
                !link.directUrl.isNullOrBlank() -> "du:${link.directUrl.trim().substringBefore('#')}"
                link.url.startsWith("http", ignoreCase = true) -> "u:${link.url.trim().substringBefore('#')}"
                else -> "raw:${link.label.lowercase().trim()}|${link.quality.orEmpty()}|${link.size.orEmpty()}"
            }
            grouped.getOrPut(key) { mutableListOf() }.add(link)
        }
        return grouped.values.map { group ->
            if (group.size == 1) return@map group[0]
            val best = group.sortedWith(
                compareBy<FileLink> { if (it.directUrl != null) 0 else 1 }
                    .thenByDescending { it.seeders ?: -1 }
                    .thenBy { if (it.size != null) 0 else 1 }
                    .thenByDescending { it.label.length },
            ).first()
            val mergedSourceLabel = group.map { it.sourceLabel.trim() }
                .filter { it.isNotBlank() }
                .flatMap { it.split("·").map(String::trim) }
                .filter { it.isNotBlank() }
                .distinct()
                .joinToString(" · ")
                .ifBlank { best.sourceLabel }
            val mergedTrackers = group.flatMap { it.trackers }.filter { it.isNotBlank() }.distinct()
            val mergedSubs = group.flatMap { it.subtitles }.distinctBy { it.url }
            val maxSeeders = group.mapNotNull { it.seeders }.maxOrNull()
            val maxLeechers = group.mapNotNull { it.leechers }.maxOrNull()
            val mergedHash = best.infoHash ?: group.firstNotNullOfOrNull { it.infoHash ?: extractInfoHash(it.url) }
            val adoptedDirectUrl = best.directUrl ?: group.firstNotNullOfOrNull { it.directUrl }
            best.copy(
                sourceLabel = mergedSourceLabel,
                infoHash = mergedHash,
                size = best.size ?: group.firstNotNullOfOrNull { it.size },
                quality = best.quality ?: group.firstNotNullOfOrNull { it.quality },
                directUrl = adoptedDirectUrl,
                // Headers belong to the URL they were minted for: only borrow
                // from a group member whose directUrl is the adopted one —
                // a foreign Referer/Cookie 403s the surviving URL.
                directHeaders = if (best.directHeaders.isNotEmpty()) {
                    best.directHeaders
                } else {
                    group.firstOrNull { it.directUrl == adoptedDirectUrl }?.directHeaders.orEmpty()
                },
                trackers = mergedTrackers,
                seeders = maxSeeders,
                leechers = maxLeechers,
                trackerSource = best.trackerSource ?: group.firstNotNullOfOrNull { it.trackerSource },
                likelyHevc10Bit = group.any { it.likelyHevc10Bit },
                subtitles = mergedSubs,
            )
        }
    }

    private val NON_VIDEO_HOST_HINTS = listOf(
        "youtube.com",
        "youtu.be",
        "t.me/",
        "telegram.me/",
        "discord.gg",
        "discord.com",
        "patreon.com",
        "ko-fi.com",
        "trakt.tv",
        "imdb.com",
        "themoviedb.org",
    )

    private val NON_VIDEO_EXTENSIONS = listOf(
        ".jpg", ".jpeg", ".png", ".webp", ".gif", ".svg", ".ico",
        ".srt", ".vtt", ".ass", ".ssa", ".sub", ".txt", ".nfo",
        ".pdf", ".zip", ".rar", ".7z", ".html", ".htm", ".php", ".json",
    )

    private val VIDEO_EXTENSIONS = listOf(
        ".mp4", ".mkv", ".webm", ".mov", ".m4v", ".avi", ".ts", ".m2ts", ".m3u8", ".mpd", ".flv", ".wmv",
    )

    private val DUMMY_STATUS_REGEX = Regex(
        "(?i)\\b(no\\s+streams?|no\\s+links?|configure\\s+addon|invalid\\s+api|subscription\\s+expired|buy\\s+(?:debrid|premium)|please\\s+configure|not\\s+configured|upgrade\\s+to\\s+premium|patreon\\.com|unauthorized)\\b",
    )

    /**
     * Returns false for external browser links, YouTube trailers, images, text files,
     * info/config error cards, and entries that cannot resolve to an actual playable video.
     */
    fun isPlayableVideoSource(file: FileLink): Boolean {
        if (file.isExternalOnly) return false
        val target = (file.directUrl ?: file.url).trim()
        if (target.isBlank()) return false

        val hasTorrent = file.isTorrent || !file.infoHash.isNullOrBlank() || target.startsWith("magnet:", ignoreCase = true)
        if (hasTorrent) {
            val hash = file.infoHash ?: extractInfoHash(target)
            if (hash.isNullOrBlank() || hash.length < 32) return false
        } else {
            if (!target.startsWith("http://", ignoreCase = true) && !target.startsWith("https://", ignoreCase = true)) {
                return false
            }
            val lowerPath = target.lowercase().substringBefore('?').substringBefore('#')
            if (NON_VIDEO_HOST_HINTS.any { lowerPath.contains(it) }) return false
            if (NON_VIDEO_EXTENSIONS.any { lowerPath.endsWith(it) }) return false

            val hasVideoExt = VIDEO_EXTENSIONS.any { lowerPath.contains(it) }
            if (!hasVideoExt && DUMMY_STATUS_REGEX.containsMatchIn("${file.label} ${file.sourceLabel}")) {
                return false
            }
        }
        if (DUMMY_STATUS_REGEX.containsMatchIn(file.label) && !hasTorrent && file.size == null) {
            val lower = target.lowercase().substringBefore('?')
            if (VIDEO_EXTENSIONS.none { lower.contains(it) }) return false
        }
        return true
    }

    fun formatRuntimeMinutes(minutes: Int): String? {
        if (minutes <= 0) return null
        val h = minutes / 60
        val m = minutes % 60
        return if (h > 0) "${h}h ${m}m" else "${m}m"
    }

    fun formatBytes(bytes: Long): String? {
        if (bytes <= 0L) return null
        val gb = 1024.0 * 1024.0 * 1024.0
        val mb = 1024.0 * 1024.0
        return if (bytes >= gb) {
            String.format(java.util.Locale.US, "%.2f GB", bytes / gb)
        } else {
            String.format(java.util.Locale.US, "%.0f MB", (bytes / mb).coerceAtLeast(1.0))
        }
    }

    fun buildMagnetUri(
        infoHash: String,
        displayName: String? = null,
        trackers: List<String> = emptyList(),
    ): String {
        val hash = infoHash.trim().lowercase()
        val sb = StringBuilder("magnet:?xt=urn:btih:").append(hash)
        if (!displayName.isNullOrBlank()) {
            val enc = java.net.URLEncoder.encode(displayName.trim(), "UTF-8")
            sb.append("&dn=").append(enc)
        }
        val mergedTrackers = (trackers + DEFAULT_TRACKERS).distinct().take(20)
        for (tr in mergedTrackers) {
            val clean = tr.removePrefix("tracker:").trim()
            if (clean.startsWith("udp://") || clean.startsWith("http://") || clean.startsWith("https://") || clean.startsWith("wss://")) {
                sb.append("&tr=").append(java.net.URLEncoder.encode(clean, "UTF-8"))
            }
        }
        return sb.toString()
    }

    private val DEFAULT_TRACKERS = listOf(
        "udp://tracker.opentrackr.org:1337/announce",
        "udp://open.stealth.si:80/announce",
        "udp://tracker.torrent.eu.org:451/announce",
        "udp://exodus.desync.com:6969/announce",
        "udp://tracker.openbittorrent.com:6969/announce",
        "udp://open.demonii.com:1337/announce",
        "udp://tracker.moeking.me:6969/announce",
        "udp://explodie.org:6969/announce",
        "udp://tracker1.bt.moack.co.kr:80/announce",
        "udp://tracker.theoks.net:6969/announce",
        "udp://tracker-udp.gbitt.info:80/announce",
        "udp://uploads.android.com:6969/announce",
        "https://tracker.tamersunion.org:443/announce",
        "https://tracker.nanoha.org:443/announce",
        "wss://tracker.openwebtorrent.com",
    )

    fun yearOf(text: String): String? = yearRegex.find(text)?.groupValues?.get(1)

    fun sizeOf(text: String): String? = sizeRegex.find(text)?.groupValues?.get(1)
        ?.replace(",", "")?.replace(whitespaceRegex, " ")

    /**
     * True when [text] carries HLS as a standalone format token (delimited by
     * non-alphanumerics), or in the squashed quality+format+codec form used by
     * some addon filenames ("1080pHLSH.264..."). A bare substring search would
     * also fire on unrelated words containing "HLS"; the bounded patterns do not.
     */
    fun hasStandaloneHlsToken(text: String): Boolean =
        hlsTokenRegex.containsMatchIn(text) || hlsGluedToQualityRegex.containsMatchIn(text)

    // Same bitrate guard as sizeRegex: "8.1 Mbps" is throughput, not a file size.
    private val sizeBytesRegex = Regex("(?i)(\\d{1,3}(?:,\\d{3})+(?:\\.\\d+)?|\\d+(?:\\.\\d+)?)\\s*([tgmk])i?b(?![A-Za-z/])")

    /** Parses a display size ("12 GB", "850 MB", "1.4 TB") to bytes for numeric comparison. */
    fun sizeToBytes(size: String?): Long? {
        if (size.isNullOrBlank()) return null
        val trimmed = size.trim()
        val m = sizeBytesRegex.find(trimmed)
        if (m == null) {
            // Bare byte counts ("2147483648") from sloppy addons carry no unit;
            // treat a pure number as bytes rather than no size at all.
            return trimmed.replace(",", "").toDoubleOrNull()?.toLong()
        }
        val value = m.groupValues[1].replace(",", "").toDoubleOrNull() ?: return null
        val multiplier = when (m.groupValues[2].uppercase()) {
            "T" -> 1024.0 * 1024 * 1024 * 1024
            "G" -> 1024.0 * 1024 * 1024
            "M" -> 1024.0 * 1024
            else -> 1024.0
        }
        return (value * multiplier).toLong()
    }

    fun looksLikeSeries(text: String): Boolean = seriesRegex.containsMatchIn(text)

    fun cleanTitle(raw: String): String = raw
        .replace(privateUseRegex, "")
        .replace(whitespaceRegex, " ")
        .trim()

    fun cleanLabel(raw: String): String = raw
        .replace(whitespaceRegex, " ")
        .trim()
        .trim('|', '-', '·')

    fun hostOf(url: String): String = url.toHttpUrlOrNull()?.host.orEmpty()

    fun rewriteHost(url: String, activeBase: String): String {
        val parsed = url.toHttpUrlOrNull() ?: return url
        val target = activeBase.toHttpUrlOrNull() ?: return url
        return parsed.newBuilder()
            .scheme(target.scheme)
            .host(target.host)
            .port(target.port)
            .build()
            .toString()
    }

    fun isHubHost(url: String): Boolean {
        val host = hostOf(url).lowercase()
        return host.contains("hubcloud") ||
            host.contains("hubdrive") ||
            host.contains("hubcdn") ||
            host.contains("hblinks")
    }

    fun isRedirectorHost(url: String): Boolean {
        val host = hostOf(url).lowercase()
        return host.contains("greenmotors") ||
            host.contains("gadgetsweb") ||
            host.contains("taazabull") ||
            host.contains("bloggingvector") ||
            host.contains("cryptonewz")
    }

    fun isFileHost(url: String): Boolean {
        val host = hostOf(url).lowercase()
        return isHubHost(url) ||
            isRedirectorHost(url) ||
            host.contains("filepress") ||
            host.contains("gdflix") ||
            host.contains("pixeldrain") ||
            host.contains("workers.dev") ||
            host.contains("googleusercontent") ||
            host.contains("r2.cloudflarestorage.com") ||
            host.endsWith(".r2.dev") ||
            host == "r2.dev" ||
            host.contains("drive.google")
    }

    fun isDirectMedia(url: String): Boolean {
        // Extension must be on the final path segment only: "page?next=film.mp4" and "film.mp4.html" are not direct media.
        val parsed = url.toHttpUrlOrNull()
        val lastSegment = (parsed?.pathSegments?.lastOrNull()
            ?: url.substringBefore('?').substringBefore('#').substringAfterLast('/')).lowercase()
        if (lastSegment.endsWith(".m3u8") || lastSegment.endsWith(".mp4") ||
            lastSegment.endsWith(".mkv") || lastSegment.endsWith(".webm")) return true
        val host = hostOf(url).lowercase()
        if (host.endsWith("r2.cloudflarestorage.com")) return true
        if (host.endsWith(".r2.dev")) return true
        if (host.contains("googleusercontent.com")) return true
        if ((host == "pixeldrain.com" || host == "pixeldrain.dev") &&
            (parsed?.encodedPath?.contains("/api/file/") == true)) return true
        return false
    }
}
