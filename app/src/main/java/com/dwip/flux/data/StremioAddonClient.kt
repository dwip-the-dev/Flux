package com.dwip.flux.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup
import java.net.URLEncoder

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
            val type = o.optString("type").takeIf { it.isNotBlank() } ?: return null
            val id = o.optString("id").takeIf { it.isNotBlank() } ?: return null
            val name = o.optString("name").ifBlank { id }
            return StremioCatalogRef(type, id, name, o.optBoolean("supportsSearch", false))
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
        val suffix = querySuffix?.takeIf { it.isNotBlank() }?.let { if (it.startsWith("?")) it else "?$it" }.orEmpty()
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
            val id = o.optString("id").takeIf { it.isNotBlank() } ?: return null
            val base = o.optString("baseUrl").takeIf { it.startsWith("http") } ?: return null
            val catsArr = o.optJSONArray("catalogs") ?: JSONArray()
            val cats = (0 until catsArr.length()).mapNotNull {
                catsArr.optJSONObject(it)?.let(StremioCatalogRef::fromJson)
            }
            val sTypes = o.optJSONArray("streamTypes")?.let { arr ->
                (0 until arr.length()).mapNotNull { arr.optString(it).takeIf { s -> s.isNotBlank() } }
            }.orEmpty()
            val sPrefixes = o.optJSONArray("streamIdPrefixes")?.let { arr ->
                (0 until arr.length()).mapNotNull { arr.optString(it).takeIf { s -> s.isNotBlank() } }
            }.orEmpty()
            return StremioAddonConfig(
                id = id,
                name = o.optString("name", id),
                baseUrl = base.trimEnd('/'),
                description = o.optString("description", ""),
                logo = o.optString("logo").takeIf { it.startsWith("http") },
                enabled = o.optBoolean("enabled", true),
                builtIn = o.optBoolean("builtIn", false),
                supportsMeta = o.optBoolean("supportsMeta", true),
                supportsStreams = o.optBoolean("supportsStreams", false),
                supportsSubtitles = o.optBoolean("supportsSubtitles", false),
                querySuffix = o.optString("querySuffix").takeIf { it.isNotBlank() && it != "null" },
                streamTypes = sTypes,
                streamIdPrefixes = sPrefixes,
                catalogs = cats,
            )
        }

        fun listFromJson(raw: String?): List<StremioAddonConfig> {
            if (raw.isNullOrBlank()) return emptyList()
            return runCatching {
                val arr = JSONArray(raw)
                (0 until arr.length()).mapNotNull { arr.optJSONObject(it)?.let(::fromJson) }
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
        if (s.startsWith("stremio://", ignoreCase = true)) {
            s = "https://" + s.substring("stremio://".length)
        } else if (!s.startsWith("http://", ignoreCase = true) && !s.startsWith("https://", ignoreCase = true)) {
            s = "https://$s"
        }
        val queryIdx = s.indexOf('?')
        val pathPart = (if (queryIdx >= 0) s.substring(0, queryIdx) else s).trimEnd('/')
        val queryPart = if (queryIdx >= 0) s.substring(queryIdx) else null
        val base = if (pathPart.endsWith("/manifest.json", ignoreCase = true)) {
            pathPart.dropLast("/manifest.json".length)
        } else {
            pathPart
        }
        if (!base.startsWith("http")) return null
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
                            return normalizeAddonUrl(decoded)?.fullManifestUrl ?: decoded
                        }
                    }
                }
            }
            val afterScheme = trimmed.substringAfter("://").trimStart('/')
            if (afterScheme.startsWith("http://", true) || afterScheme.startsWith("https://", true)) {
                return normalizeAddonUrl(afterScheme)?.fullManifestUrl ?: afterScheme
            }
            if (afterScheme.isNotBlank() && !afterScheme.startsWith("install", true) && !afterScheme.startsWith("addon", true)) {
                val asHttps = "https://$afterScheme"
                return normalizeAddonUrl(asHttps)?.fullManifestUrl ?: asHttps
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
            trimmedRaw.let {
                when {
                    it.startsWith("stremio://", true) -> "https://" + it.substring("stremio://".length)
                    !it.startsWith("http", true) -> "https://$it"
                    else -> it
                }
            }
        } else {
            norm.fullManifestUrl
        }

        val page = Http.get(targetManifest, acceptJson = true)
        if (page.code !in 200..299 || page.body.isBlank()) {
            error("HTTP ${page.code} loading manifest.json")
        }
        val body = page.body.trim()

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
        val id = obj.optString("id").takeIf { it.isNotBlank() } ?: error("Manifest missing addon id")
        val name = obj.optString("name").ifBlank { id }
        val desc = obj.optString("description", "")
        val logo = obj.optString("logo").takeIf { it.startsWith("http") }

        val topTypes = obj.optJSONArray("types")?.toStringList().orEmpty()
        val topPrefixes = obj.optJSONArray("idPrefixes")?.toStringList().orEmpty()

        val resources = obj.optJSONArray("resources")
        var supportsMeta = false
        var supportsStreams = false
        var supportsSubtitles = false
        val streamTypes = mutableListOf<String>()
        val streamPrefixes = mutableListOf<String>()

        if (resources != null) {
            for (i in 0 until resources.length()) {
                when (val r = resources.opt(i)) {
                    is String -> {
                        if (r.equals("meta", true)) supportsMeta = true
                        if (r.equals("subtitles", true)) supportsSubtitles = true
                        if (r.equals("stream", true)) {
                            supportsStreams = true
                            streamTypes += topTypes
                            streamPrefixes += topPrefixes
                        }
                    }
                    is JSONObject -> {
                        val rName = r.optString("name")
                        if (rName.equals("meta", true)) supportsMeta = true
                        if (rName.equals("subtitles", true)) supportsSubtitles = true
                        if (rName.equals("stream", true)) {
                            supportsStreams = true
                            val rTypes = r.optJSONArray("types")?.toStringList().orEmpty()
                            val rPrefixes = r.optJSONArray("idPrefixes")?.toStringList().orEmpty()
                            streamTypes += rTypes.ifEmpty { topTypes }
                            streamPrefixes += rPrefixes.ifEmpty { topPrefixes }
                        }
                    }
                }
            }
        }

        val catArr = obj.optJSONArray("catalogs") ?: JSONArray()
        val cats = mutableListOf<StremioCatalogRef>()
        for (i in 0 until catArr.length()) {
            val c = catArr.optJSONObject(i) ?: continue
            val cType = c.optString("type").takeIf { it.isNotBlank() } ?: continue
            val cId = c.optString("id").takeIf { it.isNotBlank() } ?: continue
            val cName = c.optString("name").ifBlank { "$name · ${cType.replaceFirstChar(Char::uppercase)}" }
            val extraArr = c.optJSONArray("extra")
            var hasSearch = false
            var requiresExtra = false
            if (extraArr != null) {
                for (j in 0 until extraArr.length()) {
                    val ex = extraArr.optJSONObject(j) ?: continue
                    if (ex.optString("name").equals("search", true)) hasSearch = true
                    if (ex.optBoolean("isRequired", false)) requiresExtra = true
                }
            }
            if (!requiresExtra || hasSearch) {
                cats += StremioCatalogRef(type = cType, id = cId, name = cName, supportsSearch = hasSearch)
            }
        }

        return StremioAddonConfig(
            id = id,
            name = name,
            baseUrl = baseUrl.trimEnd('/'),
            description = desc,
            logo = logo,
            enabled = true,
            builtIn = false,
            supportsMeta = supportsMeta,
            supportsStreams = supportsStreams,
            supportsSubtitles = supportsSubtitles,
            querySuffix = querySuffix,
            streamTypes = streamTypes.distinct(),
            streamIdPrefixes = streamPrefixes.distinct(),
            catalogs = cats,
        )
    }

    // Stremio addon protocol parity helpers, reimplemented from the public
    // manifest/catalog/meta JSON formats.

    fun parseCatalogInfos(manifestJson: JSONObject): List<StremioCatalogInfo> = runCatching {
        val catArr = manifestJson.optJSONArray("catalogs") ?: return@runCatching emptyList()
        val out = mutableListOf<StremioCatalogInfo>()
        for (i in 0 until catArr.length()) {
            val c = catArr.optJSONObject(i) ?: continue
            val id = c.optString("id").takeIf { it.isNotBlank() } ?: continue
            val type = c.optString("type").takeIf { it.isNotBlank() } ?: continue
            val name = c.optString("name").takeIf { it.isNotBlank() && it != "null" }
            val extras = mutableListOf<CatalogExtra>()
            c.optJSONArray("extra")?.let { extraArr ->
                for (j in 0 until extraArr.length()) {
                    val e = extraArr.optJSONObject(j) ?: continue
                    val eName = e.optString("name").takeIf { it.isNotBlank() } ?: continue
                    extras += CatalogExtra(
                        name = eName,
                        isRequired = e.optBoolean("isRequired", false),
                        options = e.optJSONArray("options")?.toStringList().orEmpty(),
                    )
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
        val cleanBase = baseUrl.trimEnd('/')
        val segments = mutableListOf(
            encodeCatalogSegment(catalogType),
            encodeCatalogSegment(catalogId),
        )
        extra.forEach { (key, value) ->
            val k = key.trim()
            val v = value.trim()
            if (k.isBlank() || v.isBlank() || v.equals("null", true)) return@forEach
            // "=" is the literal key/value joiner; key and value are encoded separately.
            segments += "${encodeCatalogSegment(k)}=${encodeCatalogSegment(v)}"
        }
        val suffix = querySuffix.takeIf { it.isNotBlank() }
            ?.let { if (it.startsWith("?")) it else "?$it" }.orEmpty()
        return "$cleanBase/catalog/${segments.joinToString("/")}.json$suffix"
    }

    private fun encodeCatalogSegment(raw: String): String =
        URLEncoder.encode(raw, "UTF-8").replace("+", "%20")

    fun parseMetaLinks(metaJson: JSONObject): List<MetaLink> = runCatching {
        // Accept a meta response ({ "meta": { "links": [...] } }) or the meta object directly.
        val meta = metaJson.optJSONObject("meta") ?: metaJson
        val arr = meta.optJSONArray("links") ?: return@runCatching emptyList()
        (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            fun field(key: String): String? =
                o.optString(key).takeIf { it.isNotBlank() && it != "null" }
            val link = MetaLink(
                name = field("name"),
                type = field("type"),
                category = field("category"),
                url = field("url"),
                id = field("id"),
            )
            link.takeIf {
                it.name != null || it.type != null || it.category != null ||
                    it.url != null || it.id != null
            }
        }
    }.getOrDefault(emptyList())

    fun parseConfigurable(manifestJson: JSONObject): Boolean = runCatching {
        manifestJson.optJSONObject("behaviorHints")?.optBoolean("configurable", false) ?: false
    }.getOrDefault(false)

    /** Addon landing/config convention: `<baseUrl>/configure`. */
    fun configUrlFor(baseUrl: String): String = baseUrl.trimEnd('/') + "/configure"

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
        val encType = encodeCatalogSegment(catalog.type)
        val encId = encodeCatalogSegment(catalog.id)
        val url = when {
            !searchQuery.isNullOrBlank() && skip > 0 -> {
                val enc = URLEncoder.encode(searchQuery.trim(), "UTF-8").replace("+", "%20")
                addon.buildEndpointUrl("/catalog/$encType/$encId/search=$enc&skip=$skip.json")
            }
            !searchQuery.isNullOrBlank() -> {
                val enc = URLEncoder.encode(searchQuery.trim(), "UTF-8").replace("+", "%20")
                addon.buildEndpointUrl("/catalog/$encType/$encId/search=$enc.json")
            }
            skip > 0 -> {
                addon.buildEndpointUrl("/catalog/$encType/$encId/skip=$skip.json")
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
        runCatching {
            val metas = JSONObject(rawJson).optJSONArray("metas") ?: return@runCatching
            for (i in 0 until metas.length()) {
                val m = metas.optJSONObject(i) ?: continue
                // optString() renders an explicit JSON null as the string "null",
                // which passed isNotBlank before and surfaced items literally
                // titled/id'd "null" from sloppy addons.
                val rawId = m.optString("id").takeIf { it.isNotBlank() && it != "null" } ?: continue
                val imdb = m.optString("imdb_id").takeIf { it.startsWith("tt") }
                    ?: rawId.takeIf { it.startsWith("tt") }
                val name = m.optString("name").takeIf { it.isNotBlank() && it != "null" } ?: continue
                val typeStr = m.optString("type").ifBlank { defaultType }
                val kind = when {
                    typeStr.equals("series", true) -> MediaKind.SERIES
                    typeStr.equals("anime", true) -> MediaKind.SERIES
                    typeStr.equals("movie", true) -> MediaKind.MOVIE
                    else -> if (defaultType.equals("movie", true)) MediaKind.MOVIE else MediaKind.SERIES
                }
                val releaseInfo = m.optString("releaseInfo").takeIf { it.isNotBlank() && it != "null" }
                val year = Util.yearOf(releaseInfo.orEmpty())
                    ?: releaseInfo?.take(4)?.takeIf { it.length == 4 && it.all(Char::isDigit) }
                val poster = m.optString("poster").takeIf { it.startsWith("http") }
                    ?: imdb?.let { "https://images.metahub.space/poster/medium/$it/img" }
                val backdrop = m.optString("background").takeIf { it.startsWith("http") }
                    ?: imdb?.let { "https://images.metahub.space/background/medium/$it/img" }
                    ?: poster
                val logo = m.optString("logo").takeIf { it.startsWith("http") }
                    ?: imdb?.let { "https://images.metahub.space/logo/medium/$it/img" }
                val rating = m.optString("imdbRating").takeIf { it.isNotBlank() && it != "null" }
                val genres = m.optJSONArray("genres")?.toStringList()
                    ?: m.optJSONArray("genre")?.toStringList()
                    ?: emptyList()
                val overview = m.optString("description").takeIf { it.isNotBlank() && it != "null" }
                val trailer = m.optJSONArray("trailers")?.optJSONObject(0)?.optString("source")
                    ?.takeIf { it.isNotBlank() && it != "null" }
                val runtimeStr = m.optString("runtime").takeIf { it.isNotBlank() && it != "null" }
                val cert = m.optString("certification").ifBlank { m.optString("ageRating") }
                    .takeIf { it.isNotBlank() && it != "null" }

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
        val rawType = item.rawType ?: if (item.kind == MediaKind.SERIES) "series" else "movie"
        val base = item.addonBaseUrl?.takeIf { it.startsWith("http") } ?: CINEMETA_META
        val primary = runCatching {
            val page = Http.get("$base/meta/$rawType/${item.id}.json", acceptJson = true)
            if (page.code in 200..299 && page.body.isNotBlank()) {
                CinemetaSource.parseMetaJson(page.body, item)
            } else {
                null
            }
        }.getOrNull()

        val imdb = primary?.item?.imdbId ?: item.imdbId
        val cmType = if (item.kind == MediaKind.MOVIE) "movie" else "series"

        // Merge Cinemeta when primary addon lacks episodes/awards/logo/moviedbId (e.g. TMDB or Kitsu)
        val withCinemeta = if (base != CINEMETA_META && imdb != null && (primary == null || primary.episodes.isEmpty() || primary.cast.isEmpty() || primary.awards == null || primary.moviedbId == null)) {
            val cm = runCatching {
                val p = Http.get("$CINEMETA_META/meta/$cmType/$imdb.json", acceptJson = true)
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
                effectiveImdb?.takeIf { it.startsWith("tt") }?.let { id ->
                    withTimeoutOrNull(8_000L) { fetchContentAdvisories(id) }.orEmpty()
                }.orEmpty()
            }

            // Enrich cast headshots & ageRating from TMDB Addon when moviedbId is known
            val tmdbId = resolved.moviedbId
            val tmdbEnriched = if (!tmdbId.isNullOrBlank() && resolved.castMembers.none { it.photo != null }) {
                val tmdbType = if (resolved.item.kind == MediaKind.MOVIE) "movie" else "series"
                val tmdbMeta = runCatching {
                    val tp = Http.get("$TMDB_ADDON/meta/$tmdbType/tmdb:$tmdbId.json", acceptJson = true)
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
            allowedTypes.isEmpty() -> if (rawKindType == "anime" && item.imdbId != null) "series" else rawKindType
            allowedTypes.any { it.equals(rawKindType, true) } -> allowedTypes.first { it.equals(rawKindType, true) }
            rawKindType == "anime" && allowedTypes.any { it.equals("series", true) } -> "series"
            rawKindType == "series" && allowedTypes.any { it.equals("anime", true) } -> "anime"
            else -> return null
        }

        val candidates = buildList {
            item.imdbId?.takeIf { it.isNotBlank() }?.let { add(it) }
            if (item.id.isNotBlank() && !contains(item.id)) add(item.id)
            moviedbId?.takeIf { it.isNotBlank() }?.let { tmdb ->
                val tag = "tmdb:$tmdb"
                if (!contains(tag)) add(tag)
            }
        }
        val prefixes = addon.streamIdPrefixes
        val chosenBaseId = if (prefixes.isEmpty()) {
            candidates.firstOrNull { it.startsWith("tt") } ?: candidates.firstOrNull()
        } else {
            candidates.firstOrNull { cid -> prefixes.any { p -> cid.startsWith(p, ignoreCase = true) } }
        } ?: return null

        val fullId = if (season != null && episode != null) "$chosenBaseId:$season:$episode" else chosenBaseId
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
                val encId = target.second.replace(":", "%3A")
                val urlPrimary = addon.buildEndpointUrl("/stream/${target.first}/${target.second}.json")
                val urlEncoded = addon.buildEndpointUrl("/stream/${target.first}/$encId.json")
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
        val imdb = item.imdbId?.takeIf { it.startsWith("tt") } ?: item.id.takeIf { it.startsWith("tt") }
        val stType = if (item.kind == MediaKind.MOVIE && season == null) "movie" else "series"
        val subId = if (imdb != null && season != null && episode != null) "$imdb:$season:$episode" else imdb

        val targets = if (imdb != null) {
            (
                addons.filter { it.enabled && it.supportsSubtitles }.map { it.name to it.baseUrl.trimEnd('/') } +
                    listOf("OpenSubtitles v3" to "https://opensubtitles-v3.strem.io")
                ).distinctBy { it.second }
        } else {
            emptyList()
        }

        val addonDeferreds = targets.map { (srcName, baseUrl) ->
            async {
                withTimeoutOrNull(7_000L) {
                    val res = runCatching { Http.get("$baseUrl/subtitles/$stType/$subId.json", acceptJson = true) }.getOrNull()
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
            withTimeoutOrNull(7_000L) {
                SubdlSubsSource.fetchSubtitles(item, season, episode, subdlApiKey)
            }.orEmpty()
        }
        (addonDeferreds + subdlDeferred).awaitAll().flatten().distinctBy { it.url }
    }

    internal fun parseSubtitlesJson(rawJson: String, sourceLabel: String): List<SubtitleTrack> {
        val out = mutableListOf<SubtitleTrack>()
        runCatching {
            val arr = JSONObject(rawJson).optJSONArray("subtitles") ?: return@runCatching
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val url = o.optString("url").takeIf { it.startsWith("http") } ?: continue
                val lang = o.optString("lang").takeIf { it.isNotBlank() && it != "null" } ?: "eng"
                val id = o.optString("id").takeIf { it.isNotBlank() }
                out += SubtitleTrack(url = url, lang = lang, id = id, source = sourceLabel)
            }
        }
        return out
    }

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
        runCatching {
            val arr = JSONObject(rawJson).optJSONArray("streams") ?: return@runCatching
            for (i in 0 until arr.length()) {
                val s = arr.optJSONObject(i) ?: continue
                val direct = s.optString("url").takeIf {
                    it.startsWith("http://", true) || it.startsWith("https://", true)
                }
                // Accept only real infoHashes: 40-char hex or 32-char base32 (length>=32 alone
                // admitted garbage like \"zzzz…\"), normalized lowercase for dedup/resolvers.
                val infoHash = s.optString("infoHash").trim().takeIf {
                    it.matches(Regex("^[a-fA-F0-9]{40}$")) || it.matches(Regex("^[a-zA-Z2-7]{32}$"))
                }?.lowercase()
                // Tolerant read: Android org.json optInt does not coerce numeric
                // strings, so a string-typed "2" collapsed to 0 (wrong file)
                // on-device while desktop tests passed. Junk now yields null
                // (provider picks its default file) instead of file 0.
                val fileIdx = if (s.has("fileIdx") && !s.isNull("fileIdx")) {
                    s.optTolerantInt("fileIdx", -1).takeIf { it >= 0 }
                } else null
                if (direct == null && infoHash == null) continue

                val behavior = s.optJSONObject("behaviorHints")
                val fileName = behavior?.optString("filename")?.takeIf { it.isNotBlank() && it != "null" }
                val videoBytes = (behavior?.optTolerantLong("videoSize", 0L) ?: 0L).coerceAtLeast(0L)

                val namePart = s.optString("name").replace("\n", " ").trim()
                val descPart = s.optString("description").ifBlank { s.optString("title") }.trim()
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
                behavior?.optJSONObject("proxyHeaders")?.optJSONObject("request")?.let { reqH ->
                    reqH.keys().forEachRemaining { k ->
                        val v = reqH.optString(k)
                        if (v.isNotBlank()) headers[k] = v
                    }
                }
                s.optJSONObject("headers")?.let { topH ->
                    topH.keys().forEachRemaining { k ->
                        val v = topH.optString(k)
                        if (v.isNotBlank()) headers[k] = v
                    }
                }

                val trackers = s.optJSONArray("sources")?.let { srcArr ->
                    (0 until srcArr.length()).mapNotNull { idx ->
                        srcArr.optString(idx).takeIf { it.isNotBlank() }
                    }
                }.orEmpty()

                val subs = s.optJSONArray("subtitles")?.let { subArr ->
                    (0 until subArr.length()).mapNotNull { idx ->
                        val sub = subArr.optJSONObject(idx) ?: return@mapNotNull null
                        val subUrl = sub.optString("url").takeIf { it.startsWith("http") } ?: return@mapNotNull null
                        val subLang = sub.optString("lang").takeIf { it.isNotBlank() && it != "null" } ?: "eng"
                        val subId = sub.optString("id").takeIf { it.isNotBlank() }
                        SubtitleTrack(url = subUrl, lang = subLang, id = subId)
                    }
                }.orEmpty()

                val resolvedMagnet = infoHash?.let {
                    Util.buildMagnetUri(it, fileName ?: titleFirstLine, trackers)
                }
                val uniqueUrl = direct ?: resolvedMagnet ?: continue
                val sizeStr = Util.sizeOf(combinedMeta) ?: Util.formatBytes(videoBytes)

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
                    directIsHls = direct?.contains(".m3u8", ignoreCase = true) == true,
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

    private fun JSONArray.toStringList(): List<String> =
        (0 until length()).mapNotNull { optString(it).takeIf { s -> s.isNotBlank() && s != "null" } }

    /**
     * Tolerant numeric reads for addon stream payloads (same rationale as
     * DebridResolver's helpers): Android org.json `optInt`/`optLong` do not
     * coerce numeric strings, so string-typed sizes/indices silently became
     * 0 on-device. Reads via `opt()` -> `toString()` -> parse instead.
     */
    private fun JSONObject.optTolerantLong(key: String, defaultValue: Long = 0L): Long {
        val raw = opt(key) ?: return defaultValue
        if (raw === JSONObject.NULL) return defaultValue
        val text = raw.toString().trim()
        return text.toLongOrNull() ?: text.toDoubleOrNull()?.toLong() ?: defaultValue
    }

    private fun JSONObject.optTolerantInt(key: String, defaultValue: Int = 0): Int =
        optTolerantLong(key, defaultValue.toLong())
            .coerceIn(Int.MIN_VALUE.toLong(), Int.MAX_VALUE.toLong()).toInt()
}
