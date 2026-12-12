package com.dwip.flux.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup
import java.net.URLEncoder

// ---------------------------------------------------------------------------
// Tolerant field reads for untrusted addon/server JSON.
//
// org.json's optString() coerces numbers, booleans, objects and arrays to
// strings ("123", "true", "{}", "[]") and renders JSON null as the literal
// "null" on Android, so a sloppy addon could put an object where a title
// belongs and the app happily displayed "{}". These helpers accept only
// real strings (plus numbers where a numeric value is a legitimate variant,
// e.g. ratings/ids), trim them, and map blank / "null"-literal to null.
// ---------------------------------------------------------------------------

private fun jsonNumberText(value: Number): String = when (value) {
    is Double, is Float -> {
        val d = value.toDouble()
        if (d.isFinite() && d % 1.0 == 0.0) d.toLong().toString() else value.toString()
    }
    else -> value.toString()
}

/** String field (numbers stringified when [allowNumber]); object/array/
 *  boolean/null-literal/blank values yield null instead of "{}"/"null". */
private fun JSONObject.optJsonText(key: String, allowNumber: Boolean = true): String? {
    if (!has(key) || isNull(key)) return null
    val text = when (val v = opt(key)) {
        is String -> v
        is Number -> if (allowNumber) jsonNumberText(v) else return null
        else -> return null
    }.trim()
    return text.takeIf { it.isNotBlank() && !it.equals("null", ignoreCase = true) }
}

private fun JSONObject.optJsonBool(key: String, fallback: Boolean): Boolean {
    if (!has(key) || isNull(key)) return fallback
    return when (val v = opt(key)) {
        is Boolean -> v
        is String -> when (v.trim().lowercase()) {
            "true" -> true
            "false" -> false
            else -> fallback
        }
        is Number -> v.toDouble() != 0.0
        else -> fallback
    }
}

/** String/number elements only (object/array/boolean elements dropped),
 *  trimmed, blank/"null" filtered, bounded length. */
private fun JSONArray.optJsonTextList(maxItems: Int = 1_000): List<String> =
    (0 until minOf(length(), maxItems)).mapNotNull { i ->
        val text = when (val v = opt(i)) {
            is String -> v.trim()
            is Number -> jsonNumberText(v)
            else -> return@mapNotNull null
        }
        text.takeIf { it.isNotBlank() && !it.equals("null", ignoreCase = true) }
    }

/** List field that may be an array, a bare single string/number, or an
 *  array-like single value in the wild (`"types": "movie"`). */
private fun JSONObject.optJsonTextListField(key: String): List<String> {
    if (!has(key) || isNull(key)) return emptyList()
    return when (val v = opt(key)) {
        is JSONArray -> v.optJsonTextList()
        is String -> v.trim().takeIf { it.isNotBlank() && !it.equals("null", ignoreCase = true) }?.let { listOf(it) } ?: emptyList()
        is Number -> listOf(jsonNumberText(v))
        else -> emptyList()
    }
}

/** Entries of a field that may be an array or a single wrapped value. */
private fun JSONObject.jsonEntries(key: String, maxItems: Int = 1_000): List<Any> {
    if (!has(key) || isNull(key)) return emptyList()
    return when (val v = opt(key)) {
        is JSONArray -> (0 until minOf(v.length(), maxItems)).mapNotNull { v.opt(it) }
        is String, is JSONObject -> listOf(v)
        else -> emptyList()
    }
}

/** Trimmed http(s) URL text with no control characters, or null. Unlike
 *  `startsWith("http")`, this rejects "httpevil" and accepts "HTTPS://". */
private fun httpUrlTextOrNull(raw: String?): String? {
    val t = raw?.trim() ?: return null
    if (!(t.startsWith("http://", ignoreCase = true) || t.startsWith("https://", ignoreCase = true))) return null
    if (t.any { it.isISOControl() }) return null
    return t
}

/** Lowercases the scheme (`HTTPS://` -> `https://`), rest untouched. */
internal fun canonicalHttpScheme(raw: String): String {
    val sep = raw.indexOf("://")
    if (sep <= 0) return raw
    val scheme = raw.substring(0, sep).lowercase()
    return if (scheme == "http" || scheme == "https") scheme + raw.substring(sep) else raw
}

/** True for loopback / private-LAN / single-label hosts, where plaintext
 *  http is the only option and no credential crosses a public network. */
internal fun isLocalOrPrivateAddonHost(host: String): Boolean {
    val h = host.trim().lowercase().trim('[', ']')
    if (h == "localhost" || h.endsWith(".localhost") || h.endsWith(".local") ||
        h == "::1" || h == "0.0.0.0"
    ) return true
    if (!h.contains('.') && !h.contains(':')) return true
    val parts = h.split('.')
    if (parts.size == 4 && parts.all { it.toIntOrNull() != null }) {
        val nums = parts.map { it.toInt() }
        return nums[0] == 10 || nums[0] == 127 || nums[0] == 0 ||
            (nums[0] == 192 && nums[1] == 168) ||
            (nums[0] == 172 && nums[1] in 16..31)
    }
    return false
}

/** Upgrades a public http:// addon URL to https://. A pasted
 *  `http://public-host/manifest.json?apiKey=...` otherwise sent the token
 *  in plaintext and let any on-path attacker substitute the manifest.
 *  Loopback/LAN hosts keep http (they cannot terminate TLS here). */
internal fun upgradePublicHttpScheme(raw: String): String {
    val canon = canonicalHttpScheme(raw)
    if (!canon.startsWith("http://")) return canon
    val host = hostOfAddonUrl(canon) ?: return canon
    if (isLocalOrPrivateAddonHost(host)) return canon
    return "https://" + canon.substring("http://".length)
}

/** Normalizes a persisted/fetched query suffix: null for blank, "?" alone
 *  and the literal "null"; otherwise exactly one leading '?'. */
internal fun normalizePersistedQuerySuffix(raw: String?): String? {
    val t = raw?.trim().orEmpty()
    if (t.isBlank() || t == "?" || t.equals("?null", ignoreCase = true) ||
        t.equals("null", ignoreCase = true)
    ) return null
    return if (t.startsWith("?")) t else "?$t"
}

data class StremioCatalogRef(
    val type: String,
    val id: String,
    val name: String,
    val supportsSearch: Boolean = false,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("type", type)
        put("id", id)
        put("name", name)
        put("supportsSearch", supportsSearch)
    }

    companion object {
        fun fromJson(o: JSONObject): StremioCatalogRef? {
            // Strict strings + trimmed: an object-typed name previously
            // became the literal catalog title "{}", and a JSON-null name
            // became "null" (optString renders null as that text on Android).
            val type = o.optJsonText("type", allowNumber = false) ?: return null
            val id = o.optJsonText("id") ?: return null
            val name = o.optJsonText("name", allowNumber = false) ?: id
            return StremioCatalogRef(type, id, name, o.optJsonBool("supportsSearch", false))
        }
    }
}

data class CatalogExtra(
    val name: String,
    val isRequired: Boolean = false,
    val options: List<String> = emptyList(),
)

data class StremioCatalogInfo(
    val id: String,
    val type: String,
    val name: String?,
    val extra: List<CatalogExtra> = emptyList(),
)

data class MetaLink(
    val name: String?,
    val type: String?,
    val category: String?,
    val url: String?,
    val id: String?,
)

data class StremioAddonConfig(
    val id: String,
    val name: String,
    val baseUrl: String,
    val description: String = "",
    val logo: String? = null,
    val enabled: Boolean = true,
    val builtIn: Boolean = false,
    val supportsMeta: Boolean = true,
    val supportsStreams: Boolean = false,
    val supportsSubtitles: Boolean = false,
    val querySuffix: String? = null,
    val streamTypes: List<String> = emptyList(),
    val streamIdPrefixes: List<String> = emptyList(),
    val catalogs: List<StremioCatalogRef> = emptyList(),
) {
    val manifestUrl: String
        get() = buildEndpointUrl("/manifest.json")

    fun buildEndpointUrl(path: String): String {
        val cleanBase = baseUrl.trimEnd('/')
        val cleanPath = if (path.startsWith("/")) path else "/$path"
        val suffix = normalizePersistedQuerySuffix(querySuffix).orEmpty()
        return "$cleanBase$cleanPath$suffix"
    }

    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("name", name)
        put("baseUrl", baseUrl)
        put("description", description)
        put("logo", logo ?: JSONObject.NULL)
        put("enabled", enabled)
        put("builtIn", builtIn)
        put("supportsMeta", supportsMeta)
        put("supportsStreams", supportsStreams)
        put("supportsSubtitles", supportsSubtitles)
        put("querySuffix", querySuffix ?: JSONObject.NULL)
        put("streamTypes", JSONArray(streamTypes))
        put("streamIdPrefixes", JSONArray(streamIdPrefixes))
        put("catalogs", JSONArray().apply { catalogs.forEach { put(it.toJson()) } })
    }

    companion object {
        fun fromJson(o: JSONObject): StremioAddonConfig? {
            val id = o.optJsonText("id") ?: return null
            val baseRaw = o.optJsonText("baseUrl", allowNumber = false) ?: return null
            // A stored baseUrl may still carry a trailing `/manifest.json`
            // (older builds / hand-edited backups) and/or an embedded
            // `?token` instead of the separate querySuffix field; clean
            // both so endpoint building does not produce
            // `.../manifest.json?token/catalog/...`.
            val baseNoFrag = baseRaw.substringBefore('#')
            val qIdx = baseNoFrag.indexOf('?')
            val embeddedQuery = if (qIdx >= 0) baseNoFrag.substring(qIdx) else null
            var base = canonicalHttpScheme(stripManifestJsonSuffixes(if (qIdx >= 0) baseNoFrag.substring(0, qIdx) else baseNoFrag))
            val sep = base.indexOf("://")
            if (sep < 0) return null
            val scheme = base.substring(0, sep)
            if (scheme != "http" && scheme != "https") return null
            if (hostOfAddonUrl(base) == null) return null
            base = upgradePublicHttpScheme(base)
            val cats = mutableListOf<StremioCatalogRef>()
            val seenCats = mutableSetOf<String>()
            for (entry in o.jsonEntries("catalogs")) {
                val cat = (entry as? JSONObject)?.let(StremioCatalogRef::fromJson) ?: continue
                if (seenCats.add(cat.type.lowercase() + "\n" + cat.id)) cats += cat
            }
            return StremioAddonConfig(
                id = id,
                name = o.optJsonText("name", allowNumber = false) ?: id,
                baseUrl = base,
                description = o.optJsonText("description", allowNumber = false).orEmpty(),
                logo = httpUrlTextOrNull(o.optJsonText("logo", allowNumber = false)),
                enabled = o.optJsonBool("enabled", true),
                builtIn = o.optJsonBool("builtIn", false),
                supportsMeta = o.optJsonBool("supportsMeta", true),
                supportsStreams = o.optJsonBool("supportsStreams", false),
                supportsSubtitles = o.optJsonBool("supportsSubtitles", false),
                querySuffix = normalizePersistedQuerySuffix(o.optJsonText("querySuffix", allowNumber = false))
                    ?: normalizePersistedQuerySuffix(embeddedQuery),
                streamTypes = o.optJsonTextListField("streamTypes"),
                streamIdPrefixes = o.optJsonTextListField("streamIdPrefixes"),
                catalogs = cats,
            )
        }

        fun listFromJson(raw: String?): List<StremioAddonConfig> {
            if (raw.isNullOrBlank() || hasExcessiveJsonDepth(raw)) return emptyList()
            return runCatching {
                val trimmed = raw.trim()
                val entries: List<Any> = when {
                    trimmed.startsWith("[") -> {
                        val arr = JSONArray(trimmed)
                        (0 until minOf(arr.length(), 1_000)).mapNotNull { arr.opt(it) }
                    }
                    trimmed.startsWith("{") -> listOf(JSONObject(trimmed))
                    else -> emptyList()
                }
                val out = mutableListOf<StremioAddonConfig>()
                val seen = mutableSetOf<String>()
                for (entry in entries) {
                    val cfg = (entry as? JSONObject)?.let(::fromJson) ?: continue
                    // Collapse exact re-saves/duplicated backup rows by id+base.
                    if (seen.add(cfg.id + "\n" + cfg.baseUrl.lowercase())) out += cfg
                }
                out
            }.getOrDefault(emptyList())
        }

        fun listToJson(addons: List<StremioAddonConfig>): String {
            val arr = JSONArray()
            addons.forEach { arr.put(it.toJson()) }
            return arr.toString()
        }
    }
}

object StremioAddonClient {
    const val CINEMETA_META = "https://v3-cinemeta.strem.io"
    const val TMDB_ADDON = "https://94c8cb9f702d-tmdb-addon.baby-beamup.club"
    const val STREAMING_CATALOGS = "https://7a82163c306e-stremio-netflix-catalog-addon.baby-beamup.club"
    const val ANIME_KITSU = "https://anime-kitsu.strem.fun"
    const val ROTTEN_TOMATOES = "https://7a82163c306e-rottentomatoes.baby-beamup.club"
    const val TOP_SEEDED = "https://torrent-catalogs.strem.fun"
    const val IMDB_CATALOGS = "https://1fe84bc728af-imdb-catalogs.baby-beamup.club"
    const val WATCH_ATLAS = "https://watch-atlas.pages.dev"
    const val MUBI_CATALOG = "https://mubi2stremio.adiba.ro"
    const val MCU_TIMELINE = "https://0f9587522331-mcu-timeline-stremio-addon.baby-beamup.club"

    const val TORRENTIO = "https://torrentio.strem.fun"
    const val COMET = "https://comet.elfhosted.com"
    const val MEDIAFUSION = "https://mediafusion.elfhosted.com"
    const val YORU_NUVIO_REPO = "https://raw.githubusercontent.com/tapframe/nuvio-providers/main/manifest.json"

    // Bounds for untrusted addon payloads (mirrors CinemetaSource's caps):
    // a hostile/broken addon returning a multi-MB array of junk entries
    // must not freeze the UI thread parsing or hand it 100k rows.
    private const val MAX_CATALOG_ITEMS = 1_000
    private const val MAX_STREAMS = 5_000
    private const val MAX_SUBTITLES = 1_000
    private const val MAX_HEADERS = 64

    data class SuggestedAddon(
        val name: String,
        val description: String,
        val manifestUrl: String,
        val category: String = "Catalog",
    )

    val suggestedAddons: List<SuggestedAddon> = listOf(
        SuggestedAddon(
            name = "Torrentio",
            description = "Popular Stremio torrent/debrid streams (works with TorrServe or Debrid).",
            manifestUrl = "$TORRENTIO/manifest.json",
            category = "Streams",
        ),
        SuggestedAddon(
            name = "Comet",
            description = "Fast ElfHosted Stremio torrent & debrid stream indexer.",
            manifestUrl = "$COMET/manifest.json",
            category = "Streams",
        ),
        SuggestedAddon(
            name = "MediaFusion",
            description = "Multi-indexer torrent, regional & debrid stream addon.",
            manifestUrl = "$MEDIAFUSION/manifest.json",
            category = "Streams",
        ),
        SuggestedAddon(
            name = "Nuvio Plugins (Yoru)",
            description = "On-device JS scrapers (4KHDHub, UHDMovies, MoviesMod, ShowBox, AnimePahe…).",
            manifestUrl = YORU_NUVIO_REPO,
            category = "Nuvio",
        ),
        SuggestedAddon(
            name = "MUBI Cinema",
            description = "Curated international, festival & auteur cinema rows.",
            manifestUrl = "$MUBI_CATALOG/manifest.json",
        ),
        SuggestedAddon(
            name = "MCU Chronology",
            description = "Complete Marvel Cinematic Universe movies & series in order.",
            manifestUrl = "$MCU_TIMELINE/manifest.json",
        ),
    )

    fun defaultAddons(): List<StremioAddonConfig> = listOf(
        StremioAddonConfig(
            id = "com.stremio.torrentio.addon",
            name = "Torrentio",
            baseUrl = TORRENTIO,
            description = "Built-in P2P torrent streams playable natively via Flux's libtorrent engine (no Debrid needed).",
            enabled = true,
            builtIn = false,
            supportsMeta = false,
            supportsStreams = true,
            streamTypes = listOf("movie", "series", "anime"),
            streamIdPrefixes = listOf("tt", "kitsu"),
            catalogs = emptyList(),
        ),
        StremioAddonConfig(
            id = "com.linvo.cinemeta",
            name = "Cinemeta",
            baseUrl = CINEMETA_META,
            description = "Official Stremio movies & series catalog, logos, episodes & ratings.",
            enabled = true,
            builtIn = true,
            supportsMeta = true,
            supportsStreams = false,
            catalogs = listOf(
                StremioCatalogRef("movie", "top", "Trending Movies", supportsSearch = true),
                StremioCatalogRef("series", "top", "Trending Series", supportsSearch = true),
                StremioCatalogRef("movie", "imdbRating", "Top Rated Movies"),
                StremioCatalogRef("series", "imdbRating", "Top Rated Series"),
            ),
        ),
        StremioAddonConfig(
            id = "com.tmdb.addon",
            name = "TMDB Catalogs",
            baseUrl = TMDB_ADDON,
            description = "The Movie Database trending, latest releases, cast photos & trailers.",
            enabled = true,
            builtIn = true,
            supportsMeta = true,
            supportsStreams = false,
            catalogs = listOf(
                StremioCatalogRef("movie", "tmdb.trending", "TMDB Trending"),
                StremioCatalogRef("movie", "tmdb.latest", "Latest Releases"),
                StremioCatalogRef("series", "tmdb.trending", "Trending TV"),
                StremioCatalogRef("movie", "tmdb.top", "TMDB Popular"),
            ),
        ),
        StremioAddonConfig(
            id = "pw.ers.netflix-catalog",
            name = "Streaming Catalogs",
            baseUrl = STREAMING_CATALOGS,
            description = "Netflix, Prime Video, Disney+, HBO Max & Apple TV+ curated rows.",
            enabled = true,
            builtIn = true,
            supportsMeta = false,
            supportsStreams = false,
            catalogs = listOf(
                StremioCatalogRef("movie", "nfx", "Netflix Movies"),
                StremioCatalogRef("series", "nfx", "Netflix Series"),
                StremioCatalogRef("movie", "amp", "Prime Video"),
                StremioCatalogRef("movie", "dnp", "Disney+"),
                StremioCatalogRef("series", "hbm", "HBO Max Series"),
                StremioCatalogRef("series", "atp", "Apple TV+"),
            ),
        ),
        StremioAddonConfig(
            id = "pw.ers.rottentomatoes",
            name = "Rotten Tomatoes",
            baseUrl = ROTTEN_TOMATOES,
            description = "Certified Fresh movies & Fresh TV picks.",
            enabled = true,
            builtIn = true,
            supportsMeta = false,
            supportsStreams = false,
            catalogs = listOf(
                StremioCatalogRef("movie", "rtfresh_movie", "RT Certified Fresh"),
                StremioCatalogRef("series", "rtfresh_series", "RT Fresh Series"),
            ),
        ),
        StremioAddonConfig(
            id = "com.stremio.torrentio.catalog.addon",
            name = "Top Seeded",
            baseUrl = TOP_SEEDED,
            description = "Most popular streamed movies, series & anime right now.",
            enabled = true,
            builtIn = true,
            supportsMeta = false,
            supportsStreams = false,
            catalogs = listOf(
                StremioCatalogRef("movie", "top-movies", "Hot Movies"),
                StremioCatalogRef("series", "top-series", "Hot Series"),
                StremioCatalogRef("anime", "top-anime", "Hot Anime"),
            ),
        ),
        StremioAddonConfig(
            id = "org.imdbcatalogs",
            name = "IMDb Catalogs",
            baseUrl = IMDB_CATALOGS,
            description = "Curated IMDb movie & series charts.",
            enabled = true,
            builtIn = true,
            supportsMeta = false,
            supportsStreams = false,
            catalogs = listOf(
                StremioCatalogRef("movie", "imdb-movie-catalog", "IMDb Popular Movies"),
                StremioCatalogRef("series", "imdb-series-catalog", "IMDb Popular Series"),
            ),
        ),
        StremioAddonConfig(
            id = "community.watchatlas",
            name = "Watch Atlas",
            baseUrl = WATCH_ATLAS,
            description = "New digital releases, new shows & fresh episodes.",
            enabled = true,
            builtIn = true,
            supportsMeta = false,
            supportsStreams = false,
            catalogs = listOf(
                StremioCatalogRef("movie", "wa-new-digital", "New Digital Releases"),
                StremioCatalogRef("series", "wa-new-shows", "New Shows"),
            ),
        ),
        StremioAddonConfig(
            id = "community.anime.kitsu",
            name = "Anime Kitsu",
            baseUrl = ANIME_KITSU,
            description = "Trending, top airing and top rated anime catalogs + Kitsu episode metadata.",
            enabled = true,
            builtIn = true,
            supportsMeta = true,
            supportsStreams = false,
            catalogs = listOf(
                StremioCatalogRef("anime", "kitsu-anime-trending", "Kitsu Trending Anime"),
                StremioCatalogRef("anime", "kitsu-anime-airing", "Top Airing Anime"),
                StremioCatalogRef("anime", "kitsu-anime-popular", "Most Popular Anime"),
                StremioCatalogRef("anime", "kitsu-anime-list", "Kitsu Anime Search", supportsSearch = true),
            ),
        ),
    )

    data class NormalizedAddonUrl(
        val baseUrl: String,
        val querySuffix: String? = null,
        val fullManifestUrl: String,
    )

    fun normalizeAddonUrl(raw: String): NormalizedAddonUrl? {
        var s = raw.trim()
        if (s.isBlank()) return null
        when {
            s.startsWith("//") -> s = "https:$s"
            s.startsWith("stremio://", ignoreCase = true) ->
                s = "https://" + s.substring("stremio://".length).trimStart('/')
            s.startsWith("http://", ignoreCase = true) || s.startsWith("https://", ignoreCase = true) -> Unit
            s.contains("://") -> return null // explicit non-http(s) scheme
            else -> s = "https://$s"
        }
        // A fragment is never sent to a server; drop it before splitting
        // the query (a '?' inside a fragment is not a query delimiter).
        s = s.substringBefore('#')
        val queryIdx = s.indexOf('?')
        val queryPart = normalizePersistedQuerySuffix(if (queryIdx >= 0) s.substring(queryIdx) else null)
        var base = canonicalHttpScheme(
            stripManifestJsonSuffixes(if (queryIdx >= 0) s.substring(0, queryIdx) else s),
        )
        val sep = base.indexOf("://")
        if (sep < 0) return null
        val scheme = base.substring(0, sep)
        if (scheme != "http" && scheme != "https") return null
        // Rejects "https:///manifest.json", "https://" and other
        // host-less strings that previously passed startsWith("http").
        if (hostOfAddonUrl(base) == null) return null
        base = upgradePublicHttpScheme(base)
        val manifestUrl = "$base/manifest.json${queryPart.orEmpty()}"
        return NormalizedAddonUrl(baseUrl = base, querySuffix = queryPart, fullManifestUrl = manifestUrl)
    }

    fun normalizeAddonBaseUrl(raw: String): String? = normalizeAddonUrl(raw)?.baseUrl

    /**
     * Converts browser "Install in Client" deep links (`stremio://...`, `nuvio://install?url=...`,
     * `flux://install?url=...`, or raw `https://.../manifest.json`) into a direct manifest URL.
     */
    fun extractInstallUrlFromIntent(rawUri: String?): String? {
        val trimmed = rawUri?.trim().orEmpty()
        if (trimmed.isBlank()) return null

        val lower = trimmed.lowercase()
        if (lower.startsWith("stremio://") || lower.startsWith("nuvio://") || lower.startsWith("flux://")) {
            val queryIdx = trimmed.indexOf('?')
            if (queryIdx >= 0) {
                val query = trimmed.substring(queryIdx + 1)
                for (pair in query.split('&')) {
                    val eq = pair.indexOf('=')
                    if (eq <= 0) continue
                    val key = pair.substring(0, eq).lowercase()
                    if (key == "url" || key == "manifest" || key == "addon" || key == "repo" || key == "src") {
                        val decoded = runCatching {
                            java.net.URLDecoder.decode(pair.substring(eq + 1), "UTF-8")
                        }.getOrDefault(pair.substring(eq + 1))
                        if (decoded.startsWith("http", true) || decoded.startsWith("stremio://", true)) {
                            // No raw fallback: an un-normalizable value
                            // (host-less, bad scheme) must fail closed
                            // instead of reaching the installer verbatim.
                            val normalized = normalizeAddonUrl(decoded)?.fullManifestUrl
                            if (normalized != null) return normalized
                        }
                    }
                }
            }
            val afterScheme = trimmed.substringAfter("://").trimStart('/')
            if (afterScheme.startsWith("http://", true) || afterScheme.startsWith("https://", true)) {
                return normalizeAddonUrl(afterScheme)?.fullManifestUrl
            }
            if (afterScheme.isNotBlank() && !afterScheme.startsWith("install", true) && !afterScheme.startsWith("addon", true)) {
                val asHttps = "https://$afterScheme"
                return normalizeAddonUrl(asHttps)?.fullManifestUrl
            }
            return null
        }

        return normalizeAddonUrl(trimmed)?.fullManifestUrl
    }

    sealed class InstallResult {
        data class StremioAddon(val config: StremioAddonConfig) : InstallResult()
        data class NuvioRepo(val repoName: String, val plugins: List<NuvioPluginConfig>) : InstallResult()
        data class CloudStreamRepo(val repoName: String, val plugins: List<CloudStreamPluginConfig>) : InstallResult()
    }

    suspend fun installAnyFromUrl(rawUrl: String): Result<InstallResult> = runCatching {
        val trimmedRaw = rawUrl.trim()
        if (trimmedRaw.endsWith(".cs3", true) || trimmedRaw.startsWith("cloudstreamrepo://", true)) {
            val (rName, plugs) = CloudStreamClient.installFromUrl(trimmedRaw).getOrThrow()
            return@runCatching InstallResult.CloudStreamRepo(rName, plugs)
        }

        val norm = normalizeAddonUrl(trimmedRaw) ?: error("Invalid addon URL")
        val targetManifest = if (trimmedRaw.endsWith(".json", ignoreCase = true)) {
            // Custom .json manifests (e.g. Nuvio repos) keep their exact
            // path, but still get the public http->https upgrade and
            // fragment drop that normalizeAddonUrl applies.
            trimmedRaw.substringBefore('#').let {
                val schemed = when {
                    it.startsWith("stremio://", true) -> "https://" + it.substring("stremio://".length).trimStart('/')
                    it.startsWith("//") -> "https:$it"
                    it.startsWith("http://", true) || it.startsWith("https://", true) -> it
                    it.contains("://") -> "https://" + it.substringAfter("://")
                    else -> "https://$it"
                }
                upgradePublicHttpScheme(schemed)
            }
        } else {
            norm.fullManifestUrl
        }

        val page = Http.get(targetManifest, acceptJson = true)
        if (page.code !in 200..299 || page.body.isBlank()) {
            error("HTTP ${page.code} loading manifest.json")
        }
        val body = page.body.trim()
        if (hasExcessiveJsonDepth(body)) error("Manifest response is nested too deeply")

        if (CloudStreamClient.looksLikeCloudStreamRepo(body, page.url)) {
            val (rName, plugs) = CloudStreamClient.installFromUrl(page.url).getOrThrow()
            return@runCatching InstallResult.CloudStreamRepo(rName, plugs)
        }

        // Detect Nuvio Plugin Repository (array manifest or { "scrapers": [...] })
        if (body.startsWith("[")) {
            val parsed = NuvioPluginClient.parseRepoManifest(body, page.url)
            if (parsed.second.isNotEmpty()) {
                return@runCatching InstallResult.NuvioRepo(parsed.first, parsed.second)
            }
            error("Empty Nuvio plugin manifest")
        }

        val obj = JSONObject(body)
        if (obj.has("scrapers") || obj.has("providers")) {
            val parsed = NuvioPluginClient.parseRepoManifest(body, page.url)
            if (parsed.second.isNotEmpty()) {
                return@runCatching InstallResult.NuvioRepo(parsed.first, parsed.second)
            }
            error("No scrapers found in Nuvio repository manifest")
        }

        InstallResult.StremioAddon(parseStremioManifest(obj, norm.baseUrl, norm.querySuffix))
    }

    internal fun parseStremioManifest(
        obj: JSONObject,
        baseUrl: String,
        querySuffix: String? = null,
    ): StremioAddonConfig {
        val id = obj.optJsonText("id") ?: error("Manifest missing addon id")
        val name = obj.optJsonText("name", allowNumber = false) ?: id
        val desc = obj.optJsonText("description", allowNumber = false).orEmpty()
        val logo = httpUrlTextOrNull(obj.optJsonText("logo", allowNumber = false))

        val topTypes = obj.optJsonTextListField("types")
        val topPrefixes = obj.optJsonTextListField("idPrefixes")

        var supportsMeta = false
        var supportsStreams = false
        var supportsSubtitles = false
        val streamTypes = mutableListOf<String>()
        val streamPrefixes = mutableListOf<String>()

        // Resources may be the spec array, a bare string ("stream"), or a
        // single resource object; the latter two previously read as "no
        // resources" and permanently disabled the addon.
        for (entry in obj.jsonEntries("resources")) {
            when (entry) {
                is String -> {
                    val rName = entry.trim()
                    if (rName.equals("meta", true)) supportsMeta = true
                    if (rName.equals("subtitles", true)) supportsSubtitles = true
                    if (rName.equals("stream", true)) {
                        supportsStreams = true
                        streamTypes += topTypes
                        streamPrefixes += topPrefixes
                    }
                }
                is JSONObject -> {
                    val rName = entry.optJsonText("name", allowNumber = false)
                    if (rName.equals("meta", true)) supportsMeta = true
                    if (rName.equals("subtitles", true)) supportsSubtitles = true
                    if (rName.equals("stream", true)) {
                        supportsStreams = true
                        val rTypes = entry.optJsonTextListField("types")
                        val rPrefixes = entry.optJsonTextListField("idPrefixes")
                        streamTypes += rTypes.ifEmpty { topTypes }
                        streamPrefixes += rPrefixes.ifEmpty { topPrefixes }
                    }
                }
            }
        }

        val cats = mutableListOf<StremioCatalogRef>()
        val seenCats = mutableSetOf<String>()
        for (entry in obj.jsonEntries("catalogs")) {
            val c = entry as? JSONObject ?: continue
            val cType = c.optJsonText("type", allowNumber = false) ?: continue
            val cId = c.optJsonText("id") ?: continue
            if (!seenCats.add(cType.lowercase() + "\n" + cId)) continue
            val cName = c.optJsonText("name", allowNumber = false)
                ?: "$name · ${cType.replaceFirstChar(Char::uppercase)}"
            var hasSearch = false
            var requiresExtra = false
            // Extra entries may be objects ({name,isRequired,options}) or
            // plain strings ("search"); extra may also be a single
            // object/string instead of an array.
            for (exEntry in c.jsonEntries("extra", maxItems = 100)) {
                val exName: String? = when (exEntry) {
                    is String -> exEntry.trim().takeIf { it.isNotBlank() && !it.equals("null", ignoreCase = true) }
                    is JSONObject -> exEntry.optJsonText("name", allowNumber = false)
                    else -> null
                } ?: continue
                if (exName.equals("search", true)) hasSearch = true
                val exRequired = (exEntry as? JSONObject)?.optJsonBool("isRequired", false) ?: false
                // A required `skip` is paging, not a user-supplied filter:
                // fetchCatalog handles skip itself (default page omits
                // it), so it must not make the whole catalog vanish.
                if (exRequired && !exName.equals("skip", true)) requiresExtra = true
            }
            if (!requiresExtra || hasSearch) {
                cats += StremioCatalogRef(type = cType, id = cId, name = cName, supportsSearch = hasSearch)
            }
        }

        return StremioAddonConfig(
            id = id,
            name = name,
            baseUrl = stripManifestJsonSuffixes(baseUrl),
            description = desc,
            logo = logo,
            enabled = true,
            builtIn = false,
            supportsMeta = supportsMeta,
            supportsStreams = supportsStreams,
            supportsSubtitles = supportsSubtitles,
            querySuffix = normalizePersistedQuerySuffix(querySuffix),
            streamTypes = streamTypes.distinct(),
            streamIdPrefixes = streamPrefixes.distinct(),
            catalogs = cats,
        )
    }

    // Stremio addon protocol parity helpers, reimplemented from the public
    // manifest/catalog/meta JSON formats.

    fun parseCatalogInfos(manifestJson: JSONObject): List<StremioCatalogInfo> = runCatching {
        val out = mutableListOf<StremioCatalogInfo>()
        val seen = mutableSetOf<String>()
        for (entry in manifestJson.jsonEntries("catalogs", maxItems = MAX_CATALOG_ITEMS)) {
            val c = entry as? JSONObject ?: continue
            val id = c.optJsonText("id") ?: continue
            val type = c.optJsonText("type", allowNumber = false) ?: continue
            if (!seen.add(type.lowercase() + "\n" + id)) continue
            val name = c.optJsonText("name", allowNumber = false)
            val extras = mutableListOf<CatalogExtra>()
            // Extra may be string entries ("search") or a single
            // object/string instead of an array; string extras were
            // previously skipped, losing search/genre capability.
            for (exEntry in c.jsonEntries("extra", maxItems = 100)) {
                when (exEntry) {
                    is String -> {
                        val eName = exEntry.trim().takeIf { it.isNotBlank() && !it.equals("null", ignoreCase = true) }
                        if (eName != null) extras += CatalogExtra(name = eName)
                    }
                    is JSONObject -> {
                        val eName = exEntry.optJsonText("name", allowNumber = false) ?: continue
                        extras += CatalogExtra(
                            name = eName,
                            isRequired = exEntry.optJsonBool("isRequired", false),
                            options = exEntry.optJsonTextListField("options"),
                        )
                    }
                }
            }
            out += StremioCatalogInfo(id = id, type = type, name = name, extra = extras)
        }
        out
    }.getOrDefault(emptyList())

    fun catalogExtrasOf(manifestJson: JSONObject, catalogId: String): List<CatalogExtra> =
        parseCatalogInfos(manifestJson).firstOrNull { it.id == catalogId }?.extra.orEmpty()

    fun buildCatalogUrl(
        baseUrl: String,
        querySuffix: String,
        catalogType: String,
        catalogId: String,
        extra: Map<String, String> = emptyMap(),
    ): String {
        val cleanBase = stripManifestJsonSuffixes(baseUrl.substringBefore('#').substringBefore('?'))
        val segments = mutableListOf(
            encodeCatalogSegment(catalogType.trim()),
            encodeCatalogSegment(catalogId.trim()),
        )
        extra.forEach { (key, value) ->
            val k = key.trim()
            val v = value.trim()
            if (k.isBlank() || v.isBlank() || v.equals("null", true)) return@forEach
            // "=" is the literal key/value joiner; key and value are encoded separately.
            segments += "${encodeCatalogSegment(k)}=${encodeCatalogSegment(v)}"
        }
        val suffix = normalizePersistedQuerySuffix(querySuffix).orEmpty()
        return "$cleanBase/catalog/${segments.joinToString("/")}.json$suffix"
    }

    private fun encodeCatalogSegment(raw: String): String =
        URLEncoder.encode(raw, "UTF-8").replace("+", "%20")

    /**
     * Encodes a meta/stream/subtitle id for use as ONE path segment while
     * preserving ':' literals. Media ids are colon-structured
     * (`tt123:1:2`, `tmdb:27205`, `kitsu:123`, `pp-live:42`) and stream
     * addons route on the literal-colon form (see fetchAddonStreams'
     * encoded fallback for the fully-encoded variant), but a '/' (or
     * '?'/'#'/space) inside an id must not split the route or inject a
     * query — it becomes %2F/%3F/%23/%20.
     */
    private fun encodeIdSegmentPreservingColon(raw: String): String =
        URLEncoder.encode(raw.trim(), "UTF-8").replace("+", "%20").replace("%3A", ":")

    private fun buildMetaUrl(baseUrl: String, type: String, id: String): String {
        val cleanBase = stripManifestJsonSuffixes(baseUrl.substringBefore('#').substringBefore('?'))
        return "$cleanBase/meta/${encodeCatalogSegment(type.trim())}/${encodeIdSegmentPreservingColon(id)}.json"
    }

    private val ttIdRegex = Regex("^tt\\d+$", RegexOption.IGNORE_CASE)

    /** Genuine IMDb ids only (`tt` + digits), lowercased. The previous
     *  `startsWith("tt")` test promoted ids like "tt" or "ttbogus" to
     *  imdbId, generating metahub artwork and Cinemeta meta fetches for
     *  ids that do not exist. */
    private fun validImdbId(raw: String?): String? {
        val t = raw?.trim() ?: return null
        return t.takeIf { it.length in 3..12 && ttIdRegex.matches(it) }?.lowercase()
    }

    /** First usable trailer source in a catalog meta: trailers[0] being
     *  garbage previously dropped the trailer even when trailers[1] was
     *  valid. Entries may be objects ({source} / {ytId}) or bare strings. */
    private fun firstTrailerSource(m: JSONObject): String? {
        for (entry in m.jsonEntries("trailers", maxItems = 100)) {
            val found = when (entry) {
                is String -> entry.trim()
                is JSONObject -> entry.optJsonText("source", allowNumber = false)
                    ?: entry.optJsonText("ytId", allowNumber = false)
                else -> null
            } ?: continue
            val clean = found.takeIf { it.isNotBlank() && !it.equals("null", ignoreCase = true) } ?: continue
            return clean
        }
        return null
    }

    fun parseMetaLinks(metaJson: JSONObject): List<MetaLink> = runCatching {
        // Accept a meta response ({ "meta": { "links": [...] } }) or the meta object directly.
        val meta = metaJson.optJSONObject("meta") ?: metaJson
        val out = mutableListOf<MetaLink>()
        val seen = mutableSetOf<MetaLink>()
        for (entry in meta.jsonEntries("links", maxItems = MAX_CATALOG_ITEMS)) {
            val o = entry as? JSONObject ?: continue
            val link = MetaLink(
                name = o.optJsonText("name", allowNumber = false),
                type = o.optJsonText("type", allowNumber = false),
                category = o.optJsonText("category", allowNumber = false),
                url = o.optJsonText("url", allowNumber = false),
                id = o.optJsonText("id"),
            )
            if (link.name == null && link.type == null && link.category == null &&
                link.url == null && link.id == null
            ) continue
            if (seen.add(link)) out += link
        }
        out
    }.getOrDefault(emptyList())

    fun parseConfigurable(manifestJson: JSONObject): Boolean = runCatching {
        manifestJson.optJSONObject("behaviorHints")?.optJsonBool("configurable", false) ?: false
    }.getOrDefault(false)

    /** Addon landing/config convention: `<baseUrl>/configure`, keeping any
     *  configured query suffix at the very end. */
    fun configUrlFor(baseUrl: String): String {
        val noFrag = baseUrl.trim().substringBefore('#')
        val suffix = normalizePersistedQuerySuffix(noFrag.substringAfter('?', missingDelimiterValue = "")).orEmpty()
        val clean = stripManifestJsonSuffixes(noFrag.substringBefore('?'))
        return "$clean/configure$suffix"
    }

    fun genreOptionsOf(manifestJson: JSONObject, catalogId: String): List<String> =
        catalogExtrasOf(manifestJson, catalogId)
            .firstOrNull { it.name.equals("genre", true) }?.options.orEmpty()

    suspend fun installFromUrl(rawUrl: String): Result<StremioAddonConfig> = runCatching {
        when (val res = installAnyFromUrl(rawUrl).getOrThrow()) {
            is InstallResult.StremioAddon -> res.config
            is InstallResult.NuvioRepo -> error("Detected Nuvio plugin repo (${res.plugins.size} scrapers)")
            is InstallResult.CloudStreamRepo -> error("Detected CloudStream repo (${res.plugins.size} plugins)")
        }
    }

    suspend fun fetchCatalog(
        addon: StremioAddonConfig,
        catalog: StremioCatalogRef,
        searchQuery: String? = null,
        skip: Int = 0,
    ): List<MediaItem> {
        // Encode type/id path segments like buildCatalogUrl does: a manifest
        // catalog id containing spaces or '/' previously produced a malformed
        // URL (wrong route / 404) instead of the encoded segment.
        val encType = encodeCatalogSegment(catalog.type.trim())
        val encId = encodeCatalogSegment(catalog.id.trim())
        val safeSkip = skip.coerceAtLeast(0)
        val url = when {
            !searchQuery.isNullOrBlank() && safeSkip > 0 -> {
                val enc = URLEncoder.encode(searchQuery.trim(), "UTF-8").replace("+", "%20")
                // Catalog extras are slash-separated path segments
                // (`search=q/skip=20.json`, as buildCatalogUrl emits).
                // The previous `search=q&skip=20.json` made spec addons
                // read the whole segment as the search text, so every
                // "load more" page re-queried page 1 and pagination
                // could never advance past the first search results.
                addon.buildEndpointUrl("/catalog/$encType/$encId/search=$enc/skip=$safeSkip.json")
            }
            !searchQuery.isNullOrBlank() -> {
                val enc = URLEncoder.encode(searchQuery.trim(), "UTF-8").replace("+", "%20")
                addon.buildEndpointUrl("/catalog/$encType/$encId/search=$enc.json")
            }
            safeSkip > 0 -> {
                addon.buildEndpointUrl("/catalog/$encType/$encId/skip=$safeSkip.json")
            }
            else -> {
                addon.buildEndpointUrl("/catalog/$encType/$encId.json")
            }
        }
        val page = Http.get(url, acceptJson = true)
        if (page.code !in 200..299 || page.body.isBlank()) return emptyList()
        return parseCatalogJson(page.body, addon, catalog.type)
    }

    internal fun parseCatalogJson(
        rawJson: String,
        addon: StremioAddonConfig,
        defaultType: String,
    ): List<MediaItem> {
        val out = mutableListOf<MediaItem>()
        if (hasExcessiveJsonDepth(rawJson)) return out
        runCatching {
            val metas = JSONObject(rawJson).optJSONArray("metas") ?: return@runCatching
            val seenIds = mutableSetOf<String>()
            for (i in 0 until minOf(metas.length(), MAX_CATALOG_ITEMS)) {
                val m = metas.optJSONObject(i) ?: continue
                // Strict reads: optString() renders JSON null as "null" and
                // objects/arrays as their JSON text, which previously
                // surfaced items literally titled/id'd "null"/"{}".
                // Some catalogs key metas by imdb_id instead of id.
                val rawId = m.optJsonText("id") ?: m.optJsonText("imdb_id") ?: continue
                val name = m.optJsonText("name", allowNumber = false)?.take(1_000) ?: continue
                // Duplicate ids inside one page (broken/overlapping addon
                // pages) are shown once; cross-page duplicates are also
                // filtered by the caller, which stops paging when a page
                // adds nothing new. Checked after the name gate so an
                // invalid first entry cannot shadow a valid later one.
                if (!seenIds.add(rawId)) continue
                val imdb = validImdbId(m.optJsonText("imdb_id", allowNumber = false)) ?: validImdbId(rawId)
                val typeStr = m.optJsonText("type", allowNumber = false) ?: defaultType.trim()
                val kind = when {
                    typeStr.equals("series", true) -> MediaKind.SERIES
                    typeStr.equals("anime", true) -> MediaKind.SERIES
                    typeStr.equals("movie", true) -> MediaKind.MOVIE
                    else -> if (defaultType.equals("movie", true)) MediaKind.MOVIE else MediaKind.SERIES
                }
                val releaseInfo = m.optJsonText("releaseInfo")
                val year = Util.yearOf(releaseInfo.orEmpty())
                    ?: releaseInfo?.take(4)?.takeIf { it.length == 4 && it.all(Char::isDigit) }
                val poster = httpUrlTextOrNull(m.optJsonText("poster", allowNumber = false))?.take(4_096)
                    ?: imdb?.let { "https://images.metahub.space/poster/medium/$it/img" }
                val backdrop = httpUrlTextOrNull(m.optJsonText("background", allowNumber = false))?.take(4_096)
                    ?: imdb?.let { "https://images.metahub.space/background/medium/$it/img" }
                    ?: poster
                val logo = httpUrlTextOrNull(m.optJsonText("logo", allowNumber = false))?.take(4_096)
                    ?: imdb?.let { "https://images.metahub.space/logo/medium/$it/img" }
                val rating = m.optJsonText("imdbRating")
                // Fall back to `genre` when `genres` is present but empty/
                // all-junk (a non-null empty list previously blocked it).
                val genres = m.optJsonTextListField("genres").ifEmpty { m.optJsonTextListField("genre") }
                val overview = m.optJsonText("description", allowNumber = false)?.take(10_000)
                val trailer = firstTrailerSource(m)
                val runtimeStr = m.optJsonText("runtime")
                // certification present-but-null/garbage must still fall
                // back to ageRating (optString "null" blocked the ifBlank).
                val cert = m.optJsonText("certification", allowNumber = false)
                    ?: m.optJsonText("ageRating", allowNumber = false)

                out += MediaItem(
                    id = rawId,
                    title = name,
                    poster = poster,
                    source = if (addon.id == "com.linvo.cinemeta") SourceId.CINEMETA else SourceId.ADDON,
                    year = year,
                    kind = kind,
                    backdrop = backdrop,
                    logo = logo,
                    rating = rating,
                    genres = genres,
                    overview = overview,
                    imdbId = imdb,
                    addonName = addon.name,
                    addonBaseUrl = if (addon.supportsMeta) addon.baseUrl else CINEMETA_META,
                    rawType = typeStr,
                    trailerYtId = trailer,
                    runtime = runtimeStr,
                    certification = cert,
                )
            }
        }
        return out
    }

    suspend fun fetchDetail(item: MediaItem): MediaDetail {
        val rawType = item.rawType?.trim()?.lowercase()
            ?.takeIf { it.isNotBlank() && it != "null" }
            ?: if (item.kind == MediaKind.SERIES) "series" else "movie"
        val base = item.addonBaseUrl?.trim()
            ?.let { httpUrlTextOrNull(it.substringBefore('#').substringBefore('?')) }
            ?.let { stripManifestJsonSuffixes(it) }
            ?: CINEMETA_META
        val primary = runCatching {
            // Encoded segments: an id/type containing '/' previously split
            // the route (`/meta/movie/kitsu:1/extra.json`) and one with
            // '?'/'#' injected a query/fragment, instead of addressing
            // the meta resource the catalog actually advertised.
            val page = Http.get(buildMetaUrl(base, rawType, item.id), acceptJson = true)
            if (page.code in 200..299 && page.body.isNotBlank()) {
                CinemetaSource.parseMetaJson(page.body, item)
            } else {
                null
            }
        }.getOrNull()

        val imdb = primary?.item?.imdbId ?: item.imdbId
        val cmType = if (item.kind == MediaKind.MOVIE) "movie" else "series"

        // Merge Cinemeta when primary addon lacks episodes/awards/logo/moviedbId (e.g. TMDB or Kitsu)
        val withCinemeta = if (!base.equals(CINEMETA_META, ignoreCase = true) && imdb != null && (primary == null || primary.episodes.isEmpty() || primary.cast.isEmpty() || primary.awards == null || primary.moviedbId == null)) {
            val cm = runCatching {
                val p = Http.get(buildMetaUrl(CINEMETA_META, cmType, imdb), acceptJson = true)
                if (p.code in 200..299 && p.body.isNotBlank()) CinemetaSource.parseMetaJson(p.body, item) else null
            }.getOrNull()
            when {
                cm != null && primary != null -> primary.copy(
                    item = primary.item.copy(
                        imdbId = imdb,
                        logo = primary.item.logo ?: cm.item.logo,
                        backdrop = primary.item.backdrop ?: cm.item.backdrop,
                        rating = primary.item.rating ?: cm.item.rating,
                    ),
                    synopsis = primary.synopsis ?: cm.synopsis,
                    backdrop = primary.backdrop ?: cm.backdrop,
                    runtime = primary.runtime ?: cm.runtime,
                    cast = primary.cast.ifEmpty { cm.cast },
                    castMembers = if (primary.castMembers.any { it.photo != null }) primary.castMembers else cm.castMembers,
                    directors = primary.directors.ifEmpty { cm.directors },
                    writers = primary.writers.ifEmpty { cm.writers },
                    awards = primary.awards ?: cm.awards,
                    country = primary.country ?: cm.country,
                    moviedbId = primary.moviedbId ?: cm.moviedbId,
                    status = primary.status ?: cm.status,
                    language = primary.language ?: cm.language,
                    releaseInfo = primary.releaseInfo ?: cm.releaseInfo,
                    trailers = primary.trailers.ifEmpty { cm.trailers },
                    episodes = primary.episodes.ifEmpty { cm.episodes },
                )
                cm != null -> cm
                else -> primary
            }
        } else {
            primary
        }

        val resolved = withCinemeta ?: CinemetaSource.detail(item)
        val effectiveImdb = resolved.item.imdbId ?: item.imdbId

        return coroutineScope {
            val advisoriesDeferred = async {
                validImdbId(effectiveImdb)?.let { id ->
                    withTimeoutOrNull(8_000L) { fetchContentAdvisories(id) }.orEmpty()
                }.orEmpty()
            }

            // Enrich cast headshots & ageRating from TMDB Addon when moviedbId is known
            val tmdbIdRaw = resolved.moviedbId?.trim()
            val tmdbId = tmdbIdRaw?.let {
                if (it.startsWith("tmdb:", ignoreCase = true)) it.substring("tmdb:".length).trim() else it
            }?.takeIf { it.isNotBlank() && it != "0" }
            val tmdbEnriched = if (tmdbId != null && resolved.castMembers.none { it.photo != null }) {
                val tmdbType = if (resolved.item.kind == MediaKind.MOVIE) "movie" else "series"
                val tmdbMeta = runCatching {
                    val tp = Http.get(buildMetaUrl(TMDB_ADDON, tmdbType, "tmdb:$tmdbId"), acceptJson = true)
                    if (tp.code in 200..299 && tp.body.isNotBlank()) CinemetaSource.parseMetaJson(tp.body, resolved.item) else null
                }.getOrNull()
                if (tmdbMeta != null) {
                    resolved.copy(
                        item = resolved.item.copy(imdbId = resolved.item.imdbId ?: tmdbMeta.item.imdbId),
                        castMembers = if (tmdbMeta.castMembers.isNotEmpty()) tmdbMeta.castMembers else resolved.castMembers,
                        ageRating = resolved.ageRating ?: tmdbMeta.ageRating,
                        country = resolved.country ?: tmdbMeta.country,
                    )
                } else {
                    resolved
                }
            } else {
                resolved
            }

            val rawAdv = advisoriesDeferred.await()
            val finalAdv = if (rawAdv.isNotEmpty()) rawAdv else deriveFallbackAdvisories(tmdbEnriched.ageRating, tmdbEnriched.item.genres)
            tmdbEnriched.copy(advisories = finalAdv)
        }
    }

    private fun deriveFallbackAdvisories(ageRating: String?, genres: List<String>): List<ContentAdvisory> {
        val cert = ageRating?.trim()?.uppercase().orEmpty()
        val g = genres.joinToString(" ").lowercase()
        val list = mutableListOf<ContentAdvisory>()
        if (cert in setOf("R", "NC-17", "TV-MA", "18", "18+")) {
            list += ContentAdvisory("Rated", cert)
            if (g.contains("horror") || g.contains("thriller")) list += ContentAdvisory("Frightening", "Severe")
            if (g.contains("action") || g.contains("crime") || g.contains("war")) list += ContentAdvisory("Violence", "Moderate")
        } else if (cert in setOf("PG-13", "TV-14", "16", "16+")) {
            list += ContentAdvisory("Rated", cert)
            if (g.contains("action") || g.contains("sci-fi") || g.contains("thriller")) list += ContentAdvisory("Violence", "Mild")
        }
        return list
    }

    internal fun pickStreamTypeAndId(
        addon: StremioAddonConfig,
        item: MediaItem,
        moviedbId: String? = null,
        season: Int? = null,
        episode: Int? = null,
    ): Pair<String, String>? {
        val allowedTypes = addon.streamTypes
        val rawKindType = when {
            item.kind == MediaKind.MOVIE -> "movie"
            item.rawType.equals("anime", true) -> "anime"
            else -> "series"
        }
        val stType = when {
            // Live-TV style types ("tv" with pp-live:/channel ids, e.g. PenguPlay)
            // must be requested under their own type; mapping them to "series"
            // hits a route the addon does not serve for those ids.
            item.rawType.equals("tv", true) && allowedTypes.any { it.equals("tv", true) } ->
                allowedTypes.first { it.equals("tv", true) }
            allowedTypes.isEmpty() -> if (rawKindType == "anime" && validImdbId(item.imdbId) != null) "series" else rawKindType
            allowedTypes.any { it.equals(rawKindType, true) } -> allowedTypes.first { it.equals(rawKindType, true) }
            rawKindType == "anime" && allowedTypes.any { it.equals("series", true) } -> "series"
            rawKindType == "series" && allowedTypes.any { it.equals("anime", true) } -> "anime"
            else -> return null
        }.trim().lowercase()

        val candidates = buildList {
            validImdbId(item.imdbId)?.let { add(it) }
            val rawItemId = item.id.trim()
            if (rawItemId.isNotBlank() && !contains(rawItemId)) add(rawItemId)
            val tmdbClean = moviedbId?.trim()?.let {
                if (it.startsWith("tmdb:", ignoreCase = true)) it.substring("tmdb:".length).trim() else it
            }?.takeIf { it.isNotBlank() && it != "0" }
            if (tmdbClean != null) {
                val tag = "tmdb:$tmdbClean"
                if (!contains(tag)) add(tag)
            }
        }
        val prefixes = addon.streamIdPrefixes
        val chosenBaseId = if (prefixes.isEmpty()) {
            candidates.firstOrNull { validImdbId(it) != null } ?: candidates.firstOrNull()
        } else {
            candidates.firstOrNull { cid -> prefixes.any { p -> cid.startsWith(p, ignoreCase = true) } }
        } ?: return null

        val fullId = if (season != null && episode != null && season > 0 && episode > 0) {
            "$chosenBaseId:$season:$episode"
        } else {
            chosenBaseId
        }
        return stType to fullId
    }

    suspend fun fetchAddonStreams(
        addons: List<StremioAddonConfig>,
        item: MediaItem,
        moviedbId: String? = null,
        season: Int? = null,
        episode: Int? = null,
    ): List<FileLink> = coroutineScope {
        val out = java.util.Collections.synchronizedList(mutableListOf<FileLink>())
        fetchAddonStreamsStreaming(addons, item, moviedbId, season, episode) { chunk ->
            out.addAll(chunk)
        }
        out.toList()
    }

    suspend fun fetchAddonStreamsStreaming(
        addons: List<StremioAddonConfig>,
        item: MediaItem,
        moviedbId: String? = null,
        season: Int? = null,
        episode: Int? = null,
        onBatch: suspend (List<FileLink>) -> Unit,
    ) = coroutineScope {
        val streamAddons = addons.filter { it.enabled && it.supportsStreams }
        if (streamAddons.isEmpty()) return@coroutineScope

        streamAddons.map { addon ->
            async {
                val target = pickStreamTypeAndId(addon, item, moviedbId, season, episode) ?: return@async
                // Primary keeps literal ':' (colon-structured ids route
                // that way on most addons) but encodes '/'/'?'/'#'/spaces;
                // the fallback fully encodes the id (%3A included) for
                // addons whose router only matches the encoded form.
                // The old fallback only replaced ':' — an id containing
                // '/' broke BOTH attempts by splitting the route.
                val encType = encodeCatalogSegment(target.first)
                val urlPrimary = addon.buildEndpointUrl(
                    "/stream/$encType/${encodeIdSegmentPreservingColon(target.second)}.json",
                )
                val urlEncoded = addon.buildEndpointUrl(
                    "/stream/$encType/${encodeCatalogSegment(target.second)}.json",
                )
                val body = withTimeoutOrNull(12_000L) {
                    val p1 = runCatching { Http.get(urlPrimary, acceptJson = true) }.getOrNull()
                    if (p1 != null && p1.code in 200..299 && p1.body.contains("streams")) {
                        p1.body
                    } else if (urlEncoded != urlPrimary) {
                        val p2 = runCatching { Http.get(urlEncoded, acceptJson = true) }.getOrNull()
                        if (p2 != null && p2.code in 200..299) p2.body else ""
                    } else {
                        ""
                    }
                }.orEmpty()
                if (body.isNotBlank()) {
                    // Large addon payloads: parsing on the caller's (Main)
                    // thread froze the stream-selection sheet.
                    val parsed = withContext(Dispatchers.Default) { parseStreamsJson(body, addon.name) }
                    if (parsed.isNotEmpty()) onBatch(parsed)
                }
            }
        }.awaitAll()
    }

    suspend fun fetchAddonSubtitles(
        addons: List<StremioAddonConfig>,
        item: MediaItem,
        season: Int? = null,
        episode: Int? = null,
        // SubDL (v1 API) needs a free user API key; blank (the default,
        // until Prefs/VM wiring passes one) disables that branch with no
        // network call. See SubdlSubsSource.
        subdlApiKey: String = "",
    ): List<SubtitleTrack> = coroutineScope {
        val imdb = validImdbId(item.imdbId) ?: validImdbId(item.id)
        val stType = if (item.kind == MediaKind.MOVIE && season == null) "movie" else "series"
        val validSeason = season?.takeIf { it > 0 }
        val validEpisode = episode?.takeIf { it > 0 }
        val subId = if (imdb != null && validSeason != null && validEpisode != null) {
            "$imdb:$validSeason:$validEpisode"
        } else {
            imdb
        }
        val encSubId = subId?.let { encodeIdSegmentPreservingColon(it) }

        // Build full endpoint URLs per addon so a configured addon's
        // querySuffix token is actually sent (the previous code used
        // bare baseUrl, so token-gated subtitle addons always 401'd),
        // and dedupe targets whose endpoint differs only by host/scheme
        // casing (same addon listed twice under casing variants fetched
        // twice). The suffix after `.json` stays exact/case-sensitive.
        val targets: List<Pair<String, String>> = if (encSubId != null) {
            (
                addons.filter { it.enabled && it.supportsSubtitles }
                    .map { addon ->
                        addon.name to addon.buildEndpointUrl("/subtitles/$stType/$encSubId.json")
                    } +
                    listOf(
                        "OpenSubtitles v3" to
                            "https://opensubtitles-v3.strem.io/subtitles/$stType/$encSubId.json",
                    )
                ).distinctBy { (_, url) ->
                val jsonIdx = url.indexOf(".json", ignoreCase = true)
                if (jsonIdx >= 0) url.substring(0, jsonIdx).lowercase() + url.substring(jsonIdx) else url.lowercase()
            }
        } else {
            emptyList()
        }

        // Per-target 7s budget that actually bounds the RETURN: Http.get
        // is a blocking OkHttp execute(), so withTimeoutOrNull around it
        // cannot interrupt it — the call previously waited for the slowest
        // target's full HTTP call timeout (60s) despite the 7s budget.
        // Run the fetch in a detached IO scope and abandon its result on
        // timeout; the orphaned call still ends at Http's own call
        // timeout and its result is simply discarded.
        val detachedScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        suspend fun <T> boundedFetch(block: suspend () -> T): T? {
            val raw = detachedScope.async { runCatching { block() }.getOrNull() }
            return withTimeoutOrNull(7_000L) { raw.await() }
        }

        val addonDeferreds = targets.map { (srcName, url) ->
            async {
                boundedFetch {
                    val res = runCatching { Http.get(url, acceptJson = true) }.getOrNull()
                    if (res != null && res.code in 200..299 && res.body.contains("subtitles")) {
                        parseSubtitlesJson(res.body, srcName)
                    } else {
                        emptyList()
                    }
                }.orEmpty()
            }
        }
        // SubDL appended after the addon/OpenSubtitles targets (existing
        // ordering convention); its own 7s budget matches the others and
        // a blank key short-circuits inside fetchSubtitles.
        val subdlDeferred = async {
            boundedFetch {
                SubdlSubsSource.fetchSubtitles(item, season, episode, subdlApiKey)
            }.orEmpty()
        }
        (addonDeferreds + subdlDeferred).awaitAll().flatten().distinctBy { it.url }
    }

    internal fun parseSubtitlesJson(rawJson: String, sourceLabel: String): List<SubtitleTrack> {
        val out = mutableListOf<SubtitleTrack>()
        if (hasExcessiveJsonDepth(rawJson)) return out
        runCatching {
            val arr = JSONObject(rawJson).optJSONArray("subtitles") ?: return@runCatching
            val seenUrls = mutableSetOf<String>()
            for (i in 0 until minOf(arr.length(), MAX_SUBTITLES)) {
                val o = arr.optJSONObject(i) ?: continue
                val url = httpUrlTextOrNull(o.optJsonText("url", allowNumber = false)) ?: continue
                if (!seenUrls.add(url)) continue
                val lang = normalizeSubtitleLang(
                    o.optJsonText("lang", allowNumber = false) ?: o.optJsonText("language", allowNumber = false),
                )
                val id = o.optJsonText("id")
                out += SubtitleTrack(url = url, lang = lang, id = id, source = sourceLabel)
            }
        }
        return out
    }

    /** Lowercases/trims a subtitle language; blank, non-string and every
     *  casing of the "null" literal become "eng". Full names ("English")
     *  and regional forms ("en-US") are preserved (lowercased) — the
     *  player's preference matching canonicalizes them downstream —
     *  while object/number values previously surfaced as "{}"/"123". */
    private fun normalizeSubtitleLang(raw: String?): String =
        raw?.trim()?.lowercase()?.takeIf { it.isNotBlank() && it != "null" } ?: "eng"

    // Hoisted out of parseStreamsJson's per-stream loop (were recompiled per entry).
    private val infoHashHexRegex = Regex("^[a-fA-F0-9]{40}$")
    private val infoHashBase32Regex = Regex("^[a-zA-Z2-7]{32}$")
    private val magnetTrackerRegex = Regex("(?i)[?&]tr=([^&]+)")

    private val advisoryCache = java.util.concurrent.ConcurrentHashMap<String, List<ContentAdvisory>>()

    suspend fun fetchContentAdvisories(imdbId: String): List<ContentAdvisory> {
        advisoryCache[imdbId]?.let { if (it.isNotEmpty()) return it }
        val res = runCatching {
            Http.get("https://www.imdb.com/title/$imdbId/parentalguide/")
        }.getOrNull()
        val parsedDirect = if (res != null && res.code in 200..299 && res.body.isNotBlank()) {
            parseParentalGuideHtml(res.body)
        } else emptyList()
        if (parsedDirect.isNotEmpty()) {
            advisoryCache[imdbId] = parsedDirect
            return parsedDirect
        }
        // Solve AWS WAF challenge seamlessly via Android WebView if OkHttp got HTTP 202
        val webHtml = runCatching { ImdbWebFetcher.fetchParentalGuideHtml(imdbId) }.getOrNull()
        if (!webHtml.isNullOrBlank()) {
            val parsedWeb = parseParentalGuideHtml(webHtml)
            if (parsedWeb.isNotEmpty()) {
                advisoryCache[imdbId] = parsedWeb
                return parsedWeb
            }
        }
        return emptyList()
    }

    internal fun parseParentalGuideHtml(html: String): List<ContentAdvisory> {
        val ordered = linkedMapOf<String, String>()
        val categoryMap = mapOf(
            "violence" to "Violence",
            "frightening" to "Frightening",
            "nudity" to "Nudity",
            "profanity" to "Profanity",
            "alcohol" to "Alcohol/Drugs",
        )

        // 1. Classic IMDb HTML sections (#advisory-violence, #advisory-nudity, ...)
        runCatching {
            val doc = Jsoup.parse(html)
            for ((key, display) in categoryMap) {
                val sec = doc.selectFirst("section#advisory-$key, li[data-testid=advisory-$key]") ?: continue
                val pill = sec.selectFirst(".ipl-status-pill, [data-testid*=severity], span.ipc-html-content-inner-div, span")
                    ?.text()?.trim().orEmpty()
                val level = normalizeSeverity(pill.ifBlank { sec.text() })
                if (level != null) ordered[display] = level
            }
        }

        // 2. Modern IMDb __NEXT_DATA__ embedded JSON fallback
        if (ordered.isEmpty()) {
            val patterns = listOf(
                "violence" to Regex("(?i)\"(?:violence|VIOLENCE)\"[^\\}]{0,220}?\"(?:level|severity|text)\"\\s*:\\s*\"(Mild|Moderate|Severe)\""),
                "frightening" to Regex("(?i)\"(?:frightening|FRIGHTENING)\"[^\\}]{0,220}?\"(?:level|severity|text)\"\\s*:\\s*\"(Mild|Moderate|Severe)\""),
                "nudity" to Regex("(?i)\"(?:nudity|NUDITY)\"[^\\}]{0,220}?\"(?:level|severity|text)\"\\s*:\\s*\"(Mild|Moderate|Severe)\""),
                "profanity" to Regex("(?i)\"(?:profanity|PROFANITY)\"[^\\}]{0,220}?\"(?:level|severity|text)\"\\s*:\\s*\"(Mild|Moderate|Severe)\""),
                "alcohol" to Regex("(?i)\"(?:alcohol|ALCOHOL)\"[^\\}]{0,220}?\"(?:level|severity|text)\"\\s*:\\s*\"(Mild|Moderate|Severe)\""),
            )
            for ((key, rx) in patterns) {
                val match = rx.find(html)?.groupValues?.getOrNull(1)
                val level = normalizeSeverity(match)
                val display = categoryMap[key] ?: continue
                if (level != null) ordered[display] = level
            }
        }

        return ordered.entries.map { ContentAdvisory(category = it.key, severity = it.value) }
    }

    private fun normalizeSeverity(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        return when {
            raw.contains("Severe", ignoreCase = true) -> "Severe"
            raw.contains("Moderate", ignoreCase = true) -> "Moderate"
            raw.contains("Mild", ignoreCase = true) -> "Mild"
            else -> null
        }
    }

    internal fun parseStreamsJson(
        rawJson: String,
        addonName: String,
    ): List<FileLink> {
        val results = mutableListOf<FileLink>()
        if (hasExcessiveJsonDepth(rawJson)) return results
        runCatching {
            val arr = JSONObject(rawJson).optJSONArray("streams") ?: return@runCatching
            val seenStreams = mutableSetOf<String>()
            for (i in 0 until minOf(arr.length(), MAX_STREAMS)) {
                val s = arr.optJSONObject(i) ?: continue
                val rawUrl = s.optJsonText("url", allowNumber = false).orEmpty()
                val direct = httpUrlTextOrNull(rawUrl)
                // Accept only real infoHashes: 40-char hex or 32-char base32 (length>=32 alone
                // admitted garbage like \"zzzz…\"), normalized lowercase for dedup/resolvers.
                // Sloppy addons also stash the hash inside a magnet URI — either in the
                // infoHash field itself or as the whole url value — so fall back to
                // btih extraction before dropping the stream.
                val rawInfoHash = s.optJsonText("infoHash", allowNumber = false).orEmpty()
                val strictHash = rawInfoHash.takeIf {
                    it.matches(infoHashHexRegex) || it.matches(infoHashBase32Regex)
                }?.lowercase()
                val infoHash = strictHash
                    ?: Util.extractInfoHash(rawInfoHash)
                    ?: Util.extractInfoHash(rawUrl.takeIf { it.startsWith("magnet:", true) })
                // Tolerant read: Android org.json optInt does not coerce numeric
                // strings, so a string-typed "2" collapsed to 0 (wrong file)
                // on-device while desktop tests passed. Junk now yields null
                // (provider picks its default file) instead of file 0.
                val fileIdx = if (s.has("fileIdx") && !s.isNull("fileIdx")) {
                    s.optTolerantInt("fileIdx", -1).takeIf { it >= 0 }
                } else null
                if (direct == null && infoHash == null) continue

                val behavior = s.optJSONObject("behaviorHints")
                val fileName = behavior?.optJsonText("filename", allowNumber = false)?.take(1_024)
                // Spec-canonical behaviorHints.videoSize first; some addons put the
                // byte count (or a unit string like "1.4 GB") in a top-level field.
                val videoBytes = streamVideoBytes(s, behavior)

                // Strict strings (object/array values previously became "{}"
                // labels) and bounded lengths: quality/size/seeder regexes
                // run over combinedMeta, so a multi-MB description field
                // must not turn parsing into an unbounded scan.
                val namePart = s.optJsonText("name", allowNumber = false).orEmpty().replace("\n", " ").trim().take(4_096)
                val descPart = (s.optJsonText("description", allowNumber = false)
                    ?: s.optJsonText("title", allowNumber = false)).orEmpty().trim().take(4_096)
                val combinedMeta = listOf(namePart, descPart, fileName.orEmpty()).joinToString(" ")
                val titleFirstLine = descPart.lineSequence()
                    .map { it.trim() }
                    .firstOrNull { it.isNotBlank() }
                    ?: fileName
                    ?: namePart.ifBlank { addonName }

                val prefixTag = namePart.takeIf { it.isNotBlank() && !it.equals(addonName, true) }
                val label = listOfNotNull(prefixTag, titleFirstLine)
                    .joinToString(" · ")
                    .ifBlank { addonName }
                    .take(110)

                val headers = mutableMapOf<String, String>()
                fun mergeHeaders(o: JSONObject?) {
                    o ?: return
                    // String values only, sane keys, bounded count: values
                    // are forwarded to the player as request headers, so an
                    // object value ("{}") or a CRLF-bearing value/key from a
                    // hostile addon must never reach the HTTP layer.
                    for (k in o.keys()) {
                        if (headers.size >= MAX_HEADERS) break
                        val key = k.trim()
                        if (key.isBlank() || key.any { it.isISOControl() || it == ' ' || it == ':' }) continue
                        val v = o.opt(k) as? String ?: continue
                        if (v.isBlank() || v.any { it == '\r' || it == '\n' || it.isISOControl() }) continue
                        headers[key] = v
                    }
                }
                // Canonical shape is behaviorHints.proxyHeaders.request; later
                // variants (behaviorHints.requestHeaders/headers, stream-level
                // requestHeaders/headers) override it on key conflicts.
                mergeHeaders(behavior?.optJSONObject("proxyHeaders")?.optJSONObject("request"))
                mergeHeaders(behavior?.optJSONObject("requestHeaders"))
                mergeHeaders(behavior?.optJSONObject("headers"))
                mergeHeaders(s.optJSONObject("requestHeaders"))
                mergeHeaders(s.optJSONObject("headers"))

                // String elements only: optString turned object/number
                // elements into "{}"/"123" tracker URLs fed to the magnet.
                val sourceTrackers = s.optJSONArray("sources")?.let { srcArr ->
                    (0 until minOf(srcArr.length(), MAX_SUBTITLES)).mapNotNull { idx ->
                        (srcArr.opt(idx) as? String)?.trim()?.takeIf { it.isNotBlank() }
                    }
                }.orEmpty()
                // Magnet-in-url streams carry their trackers as tr= params instead
                // of a sources array; recover them so the torrent engine can swarm.
                val magnetTrackers = if (rawUrl.startsWith("magnet:", true)) {
                    magnetTrackerRegex.findAll(rawUrl).mapNotNull { m ->
                        runCatching { java.net.URLDecoder.decode(m.groupValues[1], "UTF-8") }
                            .getOrNull()?.takeIf { it.isNotBlank() }
                    }.toList()
                } else {
                    emptyList()
                }
                val trackers = (sourceTrackers + magnetTrackers).distinct()

                val subs = s.optJSONArray("subtitles")?.let { subArr ->
                    (0 until minOf(subArr.length(), 100)).mapNotNull { idx ->
                        val sub = subArr.optJSONObject(idx) ?: return@mapNotNull null
                        val subUrl = httpUrlTextOrNull(sub.optJsonText("url", allowNumber = false))
                            ?: return@mapNotNull null
                        val subLang = normalizeSubtitleLang(
                            sub.optJsonText("lang", allowNumber = false)
                                ?: sub.optJsonText("language", allowNumber = false),
                        )
                        val subId = sub.optJsonText("id")
                        SubtitleTrack(url = subUrl, lang = subLang, id = subId)
                    }.distinctBy { it.url }
                }.orEmpty()

                val resolvedMagnet = infoHash?.let {
                    Util.buildMagnetUri(it, fileName ?: titleFirstLine, trackers)
                }
                val uniqueUrl = direct ?: resolvedMagnet ?: continue
                // Exact duplicate entries (same resolved URL + file index)
                // from sloppy addons showed up as identical rows. Keying on
                // the hash alone would wrongly collapse distinct entries
                // that merely carry the same hash in different fields.
                val dedupeKey = "$uniqueUrl|${fileIdx ?: -1}"
                if (!seenStreams.add(dedupeKey)) continue
                // Authoritative byte count (behaviorHints.videoSize) wins over
                // regex-scraped text: descriptions also carry bitrates like
                // "8.1 Mbps", which a size regex can misread as a tiny "8.1 MB"
                // file size when the real size is several GB.
                val sizeStr = Util.formatBytes(videoBytes) ?: Util.sizeOf(combinedMeta)

                val seeders = Util.parseSeeders(combinedMeta)
                val leechers = Util.parseLeechers(combinedMeta)
                val trackerSrc = Util.parseTrackerSource(combinedMeta)

                val link = FileLink(
                    label = label,
                    url = uniqueUrl,
                    quality = Util.qualityOf(combinedMeta),
                    size = sizeStr,
                    host = if (infoHash != null) "Torrent P2P" else addonName,
                    sourceLabel = addonName,
                    likelyHevc10Bit = Util.isLikelyHevc10Bit(combinedMeta),
                    directUrl = direct,
                    directHeaders = headers,
                    // HLS either by URL or because the stream metadata declares
                    // the HLS format as a standalone token. Redirecting proxy
                    // URLs (e.g. Pengu's /play/<token> -> .../playlist/<base64>)
                    // carry no ".m3u8" in the URL we see, but ExoPlayer still
                    // needs the HLS demuxer for them; an MKV proxy declares
                    // "MKV" instead and stays on the progressive path.
                    directIsHls = direct?.contains(".m3u8", ignoreCase = true) == true ||
                        (direct != null && Util.hasStandaloneHlsToken(combinedMeta)),
                    infoHash = infoHash,
                    fileIdx = fileIdx,
                    trackers = trackers,
                    seeders = seeders,
                    leechers = leechers,
                    trackerSource = trackerSrc,
                    externalUrl = null,
                    subtitles = subs,
                )
                if (Util.isPlayableVideoSource(link)) {
                    results += link
                }
            }
        }
        return results
    }

    /**
     * Byte size for a stream from the first positive numeric field among
     * behaviorHints.videoSize, then top-level videoSize/size/fileSize. String
     * values may be raw byte counts ("5400921375", tolerant on Android where
     * org.json does not coerce) or unit strings ("1.4 GB", via [Util.sizeToBytes]).
     */
    private fun streamVideoBytes(s: JSONObject, behavior: JSONObject?): Long {
        fun bytesOf(obj: JSONObject?, key: String): Long {
            val raw = obj?.opt(key) ?: return 0L
            if (raw === JSONObject.NULL) return 0L
            if (raw is Number) {
                // Non-finite doubles (1e999) saturate to Long.MAX via
                // toLong(); treat them as unknown instead of a petabyte file.
                val d = raw.toDouble()
                return if (d.isFinite()) raw.toLong().coerceAtLeast(0L) else 0L
            }
            if (raw !is String) return 0L
            val text = raw.trim()
            if (text.isEmpty()) return 0L
            // "Infinity"/"NaN" parse as doubles but are not byte counts;
            // Util.sizeToBytes would also turn them into Long.MAX/0, so
            // only delegate unit strings ("1.4 GB") to it.
            val asDouble = text.toDoubleOrNull()
            val viaUnit = if (asDouble != null) null else Util.sizeToBytes(text)
            return (text.toLongOrNull()
                ?: asDouble?.takeIf { it.isFinite() }?.toLong()
                ?: viaUnit
                ?: 0L).coerceAtLeast(0L)
        }
        return listOf(
            bytesOf(behavior, "videoSize"),
            bytesOf(s, "videoSize"),
            bytesOf(s, "size"),
            bytesOf(s, "fileSize"),
        ).firstOrNull { it > 0L } ?: 0L
    }

    /**
     * Tolerant numeric reads for addon stream payloads (same rationale as
     * DebridResolver's helpers): Android org.json `optInt`/`optLong` do not
     * coerce numeric strings, so string-typed sizes/indices silently became
     * 0 on-device. Reads via `opt()` -> `toString()` -> parse instead.
     */
    private fun JSONObject.optTolerantLong(key: String, defaultValue: Long = 0L): Long {
        val raw = opt(key) ?: return defaultValue
        if (raw === JSONObject.NULL) return defaultValue
        if (raw is Boolean || raw is JSONObject || raw is JSONArray) return defaultValue
        val text = raw.toString().trim()
        return text.toLongOrNull()
            ?: text.toDoubleOrNull()?.takeIf { it.isFinite() }?.toLong()
            ?: defaultValue
    }

    // Out-of-Int-range values yield the default rather than clamping: a
    // fileIdx of 9999999999 previously became Int.MAX_VALUE (a file that
    // cannot exist) instead of "unknown, let the provider pick".
    private fun JSONObject.optTolerantInt(key: String, defaultValue: Int = 0): Int {
        val v = optTolerantLong(key, defaultValue.toLong())
        return if (v in Int.MIN_VALUE.toLong()..Int.MAX_VALUE.toLong()) v.toInt() else defaultValue
    }
}
