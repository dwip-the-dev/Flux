package com.dwip.flux.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.URI
import java.net.URLDecoder
import java.util.Locale

/**
 * One-way, one-time full-state QR transfer from the Flux Android app to a local
 * FluxWeb Node server on the user's LAN (`flux://web-setup?id=...&url=...`).
 */
object WebSetupTransfer {

    private val ID_REGEX = Regex("^[a-f0-9]{16,64}$")
    private val IPV4_REGEX = Regex("^(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})$")
    private const val MAX_HISTORY_ITEMS = 500
    private const val MAX_LIBRARY_ITEMS = 500
    private const val MAX_WATCHED_RECORDS = 500
    private const val MAX_WATCHED_IDS = 2000

    data class ParsedSetupLink(
        val id: String,
        val targetUrl: String,
        val hostDisplay: String,
    )

    data class AccountsSnapshot(
        val realDebridKey: String = "",
        val torBoxKey: String = "",
        val allDebridKey: String = "",
        val premiumizeKey: String = "",
        val torrServeUrl: String = "",
        val tmdbApiKey: String = "",
        val subdlApiKey: String = "",
        val auddApiToken: String = "",
        val traktUsername: String = "",
        val traktAccessToken: String = "",
        val traktRefreshToken: String = "",
        val traktClientId: String = "",
        val traktClientSecret: String = "",
        val simklClientId: String = "",
        val simklAccessToken: String = "",
        val anilistAccessToken: String = "",
        val stremioCoreAuthKey: String = "",
        val stremioCoreEmail: String = "",
    ) {
        fun connectedCount(): Int = listOf(
            realDebridKey,
            torBoxKey,
            allDebridKey,
            premiumizeKey,
            torrServeUrl,
            tmdbApiKey,
            subdlApiKey,
            auddApiToken,
            traktAccessToken,
            simklAccessToken,
            anilistAccessToken,
            stremioCoreAuthKey,
        ).count { it.isNotBlank() }
    }

    data class SettingsSnapshot(
        val subtitleLang: String = "en",
        val subtitleFontSizePx: Int = 22,
        val autoplay: Boolean = true,
        val autoPlayNextEpisode: Boolean = false,
        val streamIncludeText: String = "",
        val streamExcludeText: String = "",
        val defaultLanguage: String = "en",
        val engineMode: String = "AUTO",
        val themePreset: String = "",
        val safeModeEnabled: Boolean = false,
        val nuvioPluginsEnabled: Boolean = true,
        val nuvioGroupByRepo: Boolean = false,
        val cloudStreamEnabled: Boolean = false,
        val playerDefaultAudioLangHint: String? = null,
        val playerDefaultSubLangHint: String? = null,
        val playerDefaultSubDelaySec: Double = 0.0,
        val playerDefaultAudioDelayMs: Int = 0,
        val preferredSourceLabels: Set<String> = emptySet(),
        val sourceToggles: Map<String, Boolean> = emptyMap(),
        val subtitleStyle: SubtitleStyleConfig? = null,
        val playerAudioConfig: PlayerAudioConfig? = null,
    )

    data class ProviderUrlsSnapshot(
        val hdhub: String = "",
        val fourK: String = "",
        val yts: String = "",
        val knaben: String = "",
        val framextv: String = "",
        val cinejoy: String = "",
        val moviebox: String = "",
        val castle: String = "",
        val anifam: String = "",
        val pikashow: String = "",
        val mxplayer: String = "",
        val embedServers: String = "",
    )

    /**
     * Parses and validates a `flux://web-setup?id=<hex>&url=<lan-http-url>` deep link.
     * Enforces that the target URL points to a LAN/local address so an untrusted
     * external web link cannot redirect account tokens to a public internet server.
     */
    fun parseSetupLink(rawUri: String?): ParsedSetupLink? {
        if (rawUri.isNullOrBlank()) return null
        val uri = runCatching { URI(rawUri.trim()) }.getOrNull() ?: return null
        if (!uri.scheme.equals("flux", ignoreCase = true)) return null
        if (!uri.host.equals("web-setup", ignoreCase = true)) return null

        val params = parseQuery(uri.rawQuery.orEmpty())
        val id = params["id"]?.trim()?.lowercase(Locale.US) ?: return null
        if (!ID_REGEX.matches(id)) return null

        val rawTarget = params["url"]?.trim() ?: return null
        val target = runCatching { URI(rawTarget) }.getOrNull() ?: return null
        val scheme = target.scheme?.lowercase(Locale.US) ?: return null
        if (scheme != "http" && scheme != "https") return null

        val host = target.host?.trim()?.lowercase(Locale.US)?.takeIf { it.isNotBlank() } ?: return null
        if (!isLanOrLocalHost(host)) return null

        val path = target.path.orEmpty()
        if (path != "/api/transfer/$id") return null

        val portPart = if (target.port > 0) ":${target.port}" else ""
        return ParsedSetupLink(
            id = id,
            targetUrl = target.toString(),
            hostDisplay = "$host$portPart",
        )
    }

    internal fun isLanOrLocalHost(rawHost: String): Boolean {
        val host = rawHost.trim().removePrefix("[").removeSuffix("]").lowercase(Locale.US)
        if (host.isBlank()) return false
        if (host == "localhost" || host.endsWith(".local")) return true

        val v4 = IPV4_REGEX.matchEntire(host)
        if (v4 != null) {
            val a = v4.groupValues[1].toIntOrNull() ?: return false
            val b = v4.groupValues[2].toIntOrNull() ?: return false
            val c = v4.groupValues[3].toIntOrNull() ?: return false
            val d = v4.groupValues[4].toIntOrNull() ?: return false
            if (a > 255 || b > 255 || c > 255 || d > 255) return false
            return a == 10 ||
                a == 127 ||
                (a == 169 && b == 254) ||
                (a == 172 && b in 16..31) ||
                (a == 192 && b == 168) ||
                (a == 100 && b in 64..127)
        }

        if (host.contains(":")) {
            val addr = runCatching { InetAddress.getByName(host) }.getOrNull()
            if (addr is Inet6Address) {
                if (addr.isLoopbackAddress || addr.isLinkLocalAddress || addr.isSiteLocalAddress) return true
                val firstByte = addr.address.firstOrNull()?.toInt()?.and(0xFF) ?: return false
                // fc00::/7 Unique Local Addresses
                if ((firstByte and 0xFE) == 0xFC) return true
            }
            if (addr is Inet4Address) {
                return addr.isLoopbackAddress || addr.isSiteLocalAddress || addr.isLinkLocalAddress
            }
        }
        return false
    }

    private fun parseQuery(rawQuery: String): Map<String, String> {
        if (rawQuery.isBlank()) return emptyMap()
        val out = LinkedHashMap<String, String>()
        for (pair in rawQuery.split('&')) {
            val idx = pair.indexOf('=')
            if (idx <= 0) continue
            val k = runCatching { URLDecoder.decode(pair.substring(0, idx), "UTF-8") }.getOrNull() ?: continue
            val v = runCatching { URLDecoder.decode(pair.substring(idx + 1), "UTF-8") }.getOrNull() ?: continue
            out[k] = v
        }
        return out
    }

    private fun mediaSummaryToJson(item: MediaItem, addedAtMs: Long? = null): JSONObject {
        val type = when {
            item.rawType.equals("anime", true) -> "anime"
            item.kind == MediaKind.SERIES || item.rawType.equals("series", true) -> "series"
            else -> "movie"
        }
        return JSONObject().apply {
            put("id", item.imdbId?.takeIf { it.isNotBlank() } ?: item.id)
            item.imdbId?.takeIf { it.isNotBlank() }?.let { put("imdbId", it) }
            put("type", type)
            put("title", item.title)
            put("poster", item.poster ?: JSONObject.NULL)
            put("backdrop", item.backdrop ?: JSONObject.NULL)
            put("logo", item.logo ?: JSONObject.NULL)
            put("year", item.year ?: JSONObject.NULL)
            put("rating", item.rating ?: JSONObject.NULL)
            item.overview?.takeIf { it.isNotBlank() }?.let { put("overview", it) }
            if (item.genres.isNotEmpty()) put("genres", JSONArray(item.genres))
            if (addedAtMs != null) put("addedAt", addedAtMs)
        }
    }

    fun buildPayloadJson(
        addons: List<StremioAddonConfig>,
        nuvioPlugins: List<NuvioPluginConfig>,
        cloudStreamPlugins: List<CloudStreamPluginConfig>,
        accounts: AccountsSnapshot,
        settings: SettingsSnapshot,
        watchlist: List<MediaItem>,
        history: List<HistoryEntry>,
        providerUrls: ProviderUrlsSnapshot = ProviderUrlsSnapshot(),
        genericSites: List<Pair<String, String>> = emptyList(),
        customLists: List<CustomListConfig> = emptyList(),
        smartPlaylists: List<SmartPlaylist> = emptyList(),
        favoritePins: List<FavoritePin> = emptyList(),
        subscribedSeriesKeys: Set<String> = emptySet(),
        shuffleSeriesKeys: Set<String> = emptySet(),
        dismissedContinueWatchingKeys: Set<String> = emptySet(),
        watchedIds: Set<String> = emptySet(),
        watchedEpisodes: Map<String, Set<String>> = emptyMap(),
        watchedRecords: List<WatchedMediaRecord> = emptyList(),
        userRatings: Map<String, Int> = emptyMap(),
        sentAtMs: Long = System.currentTimeMillis(),
    ): String {
        val root = JSONObject().apply {
            put("v", 2)
            put("sentAt", sentAtMs)
        }

        // Stremio addons (full manifest metadata including querySuffix, stream types, catalogs)
        val addonsArr = JSONArray()
        for (a in addons) {
            addonsArr.put(
                JSONObject().apply {
                    put("id", a.id)
                    put("name", a.name)
                    put("baseUrl", a.baseUrl)
                    put("manifestUrl", a.manifestUrl)
                    put("description", a.description)
                    put("logo", a.logo ?: JSONObject.NULL)
                    put("enabled", a.enabled)
                    put("builtIn", a.builtIn)
                    put("supportsMeta", a.supportsMeta)
                    put("supportsStreams", a.supportsStreams)
                    put("supportsSubtitles", a.supportsSubtitles)
                    a.querySuffix?.takeIf { it.isNotBlank() }?.let { put("querySuffix", it) }
                    if (a.streamTypes.isNotEmpty()) put("streamTypes", JSONArray(a.streamTypes))
                    if (a.streamIdPrefixes.isNotEmpty()) put("streamIdPrefixes", JSONArray(a.streamIdPrefixes))
                    put("catalogs", JSONArray().apply { a.catalogs.forEach { put(it.toJson()) } })
                }
            )
        }
        root.put("addons", addonsArr)

        // Plugins: Nuvio + CloudStream with full repo/metadata fields
        val pluginsArr = JSONArray()
        for (p in nuvioPlugins) {
            pluginsArr.put(
                JSONObject().apply {
                    put("id", p.id)
                    put("name", p.name)
                    put("kind", "nuvio")
                    put("repoName", p.repoName)
                    put("repoUrl", p.repoUrl)
                    put("url", p.scriptUrl)
                    put("enabled", p.enabled)
                    put("description", p.description)
                    if (p.supportedTypes.isNotEmpty()) put("supportedTypes", JSONArray(p.supportedTypes))
                    p.logo?.takeIf { it.isNotBlank() }?.let { put("logo", it) }
                }
            )
        }
        for (p in cloudStreamPlugins) {
            pluginsArr.put(
                JSONObject().apply {
                    put("id", p.id)
                    put("name", p.name)
                    put("kind", "cloudstream")
                    put("repoName", p.repoName)
                    put("repoUrl", p.repoUrl)
                    put("url", p.pluginUrl)
                    put("internalName", p.internalName)
                    put("language", p.language)
                    put("version", p.version)
                    put("enabled", p.enabled)
                    put("description", "")
                    if (p.tvTypes.isNotEmpty()) put("supportedTypes", JSONArray(p.tvTypes))
                    p.iconUrl?.takeIf { it.isNotBlank() }?.let { put("logo", it) }
                }
            )
        }
        root.put("plugins", pluginsArr)

        // Accounts / Integrations (Trakt, Simkl, AniList, Stremio Core, Debrid, TorrServe, TMDB, SubDL, AudD)
        root.put(
            "accounts",
            JSONObject().apply {
                if (accounts.realDebridKey.isNotBlank()) put("realDebridKey", accounts.realDebridKey)
                if (accounts.torBoxKey.isNotBlank()) put("torBoxKey", accounts.torBoxKey)
                if (accounts.allDebridKey.isNotBlank()) put("allDebridKey", accounts.allDebridKey)
                if (accounts.premiumizeKey.isNotBlank()) put("premiumizeKey", accounts.premiumizeKey)
                if (accounts.torrServeUrl.isNotBlank()) put("torrServeUrl", accounts.torrServeUrl)
                if (accounts.tmdbApiKey.isNotBlank()) put("tmdbApiKey", accounts.tmdbApiKey)
                if (accounts.subdlApiKey.isNotBlank()) put("subdlApiKey", accounts.subdlApiKey)
                if (accounts.auddApiToken.isNotBlank()) put("auddApiToken", accounts.auddApiToken)
                if (accounts.traktUsername.isNotBlank()) put("traktUsername", accounts.traktUsername)
                if (accounts.traktAccessToken.isNotBlank()) put("traktAccessToken", accounts.traktAccessToken)
                if (accounts.traktRefreshToken.isNotBlank()) put("traktRefreshToken", accounts.traktRefreshToken)
                if (accounts.traktClientId.isNotBlank()) put("traktClientId", accounts.traktClientId)
                if (accounts.traktClientSecret.isNotBlank()) put("traktClientSecret", accounts.traktClientSecret)
                if (accounts.simklClientId.isNotBlank()) put("simklClientId", accounts.simklClientId)
                if (accounts.simklAccessToken.isNotBlank()) put("simklAccessToken", accounts.simklAccessToken)
                if (accounts.anilistAccessToken.isNotBlank()) put("anilistAccessToken", accounts.anilistAccessToken)
                if (accounts.stremioCoreAuthKey.isNotBlank()) put("stremioCoreAuthKey", accounts.stremioCoreAuthKey)
                if (accounts.stremioCoreEmail.isNotBlank()) put("stremioCoreEmail", accounts.stremioCoreEmail)
            }
        )

        // Settings & preferences
        root.put(
            "settings",
            JSONObject().apply {
                put("subtitleLang", settings.subtitleLang)
                put("subtitleFontSizePx", settings.subtitleFontSizePx)
                put("autoplay", settings.autoplay)
                put("autoPlayNextEpisode", settings.autoPlayNextEpisode)
                put("streamIncludeText", settings.streamIncludeText)
                put("streamExcludeText", settings.streamExcludeText)
                put("defaultLanguage", settings.defaultLanguage)
                put("engineMode", settings.engineMode)
                if (settings.themePreset.isNotBlank()) put("themePreset", settings.themePreset)
                put("safeModeEnabled", settings.safeModeEnabled)
                put("nuvioPluginsEnabled", settings.nuvioPluginsEnabled)
                put("nuvioGroupByRepo", settings.nuvioGroupByRepo)
                put("cloudStreamEnabled", settings.cloudStreamEnabled)
                settings.playerDefaultAudioLangHint?.takeIf { it.isNotBlank() }?.let {
                    put("playerDefaultAudioLangHint", it)
                }
                settings.playerDefaultSubLangHint?.takeIf { it.isNotBlank() }?.let {
                    put("playerDefaultSubLangHint", it)
                }
                put("playerDefaultSubDelaySec", settings.playerDefaultSubDelaySec)
                put("playerDefaultAudioDelayMs", settings.playerDefaultAudioDelayMs)
                if (settings.preferredSourceLabels.isNotEmpty()) {
                    put("preferredSourceLabels", JSONArray(settings.preferredSourceLabels.sorted()))
                }
                if (settings.sourceToggles.isNotEmpty()) {
                    put("sourceToggles", JSONObject().apply {
                        settings.sourceToggles.forEach { (k, v) -> put(k, v) }
                    })
                }
                settings.subtitleStyle?.let { st ->
                    put(
                        "subtitleStyle",
                        JSONObject().apply {
                            put("fontSizeSp", st.fontSizeSp.toDouble())
                            put("textColorHex", st.textColorHex)
                            put("backgroundOpacity", st.backgroundOpacity.toDouble())
                            put("edgeStyle", st.edgeStyle.name)
                            put("fontStyle", st.fontStyle.name)
                            put("bottomPaddingDp", st.bottomPaddingDp.toDouble())
                            put("bold", st.bold)
                        }
                    )
                }
                settings.playerAudioConfig?.let { ac ->
                    put(
                        "playerAudioConfig",
                        JSONObject().apply {
                            put("delayMs", ac.clampedDelayMs())
                            put("nightMode", ac.nightMode)
                        }
                    )
                }
            }
        )

        // Provider URL overrides (indexers + new direct providers)
        root.put(
            "providerUrls",
            JSONObject().apply {
                if (providerUrls.hdhub.isNotBlank()) put("hdhub", providerUrls.hdhub)
                if (providerUrls.fourK.isNotBlank()) put("fourK", providerUrls.fourK)
                if (providerUrls.yts.isNotBlank()) put("yts", providerUrls.yts)
                if (providerUrls.knaben.isNotBlank()) put("knaben", providerUrls.knaben)
                if (providerUrls.framextv.isNotBlank()) put("framextv", providerUrls.framextv)
                if (providerUrls.cinejoy.isNotBlank()) put("cinejoy", providerUrls.cinejoy)
                if (providerUrls.moviebox.isNotBlank()) put("moviebox", providerUrls.moviebox)
                if (providerUrls.castle.isNotBlank()) put("castle", providerUrls.castle)
                if (providerUrls.anifam.isNotBlank()) put("anifam", providerUrls.anifam)
                if (providerUrls.pikashow.isNotBlank()) put("pikashow", providerUrls.pikashow)
                if (providerUrls.mxplayer.isNotBlank()) put("mxplayer", providerUrls.mxplayer)
                if (providerUrls.embedServers.isNotBlank()) put("embedServers", providerUrls.embedServers)
            }
        )

        // Custom generic WordPress / scraper sites
        if (genericSites.isNotEmpty()) {
            root.put(
                "genericSites",
                JSONArray().apply {
                    for ((name, url) in genericSites) {
                        if (url.isNotBlank()) {
                            put(JSONObject().apply {
                                put("name", name)
                                put("url", url)
                            })
                        }
                    }
                }
            )
        }

        // Custom lists (Trakt / MDBList / etc.) & smart playlists
        if (customLists.isNotEmpty()) {
            root.put("customLists", JSONArray().apply { customLists.forEach { put(it.toJson()) } })
        }
        if (smartPlaylists.isNotEmpty()) {
            root.put("smartPlaylists", JSONArray().apply { smartPlaylists.forEach { put(it.toJson()) } })
        }

        // Watchlist + Library (populate both so both FluxWeb tabs match the phone)
        val libArr = JSONArray()
        val watchArr = JSONArray()
        for (item in watchlist.take(MAX_LIBRARY_ITEMS)) {
            libArr.put(mediaSummaryToJson(item, addedAtMs = sentAtMs))
            watchArr.put(mediaSummaryToJson(item))
        }
        root.put("library", libArr)
        root.put("watchlist", watchArr)

        // Favorite pins, subscriptions, shuffle, dismissed continue-watching
        if (favoritePins.isNotEmpty()) {
            root.put("favoritePins", JSONArray().apply { favoritePins.forEach { put(it.toJson()) } })
        }
        if (subscribedSeriesKeys.isNotEmpty()) {
            root.put("subscribedSeriesKeys", JSONArray(subscribedSeriesKeys.sorted()))
        }
        if (shuffleSeriesKeys.isNotEmpty()) {
            root.put("shuffleSeriesKeys", JSONArray(shuffleSeriesKeys.sorted()))
        }
        if (dismissedContinueWatchingKeys.isNotEmpty()) {
            root.put("dismissedContinueWatchingKeys", JSONArray(dismissedContinueWatchingKeys.sorted()))
        }

        // Watched IDs, watched episodes, watched records, and user ratings
        if (watchedIds.isNotEmpty()) {
            root.put("watchedIds", JSONArray(watchedIds.sorted().take(MAX_WATCHED_IDS)))
        }
        if (watchedEpisodes.isNotEmpty()) {
            root.put(
                "watchedEpisodes",
                JSONObject().apply {
                    watchedEpisodes.forEach { (seriesId, eps) ->
                        if (eps.isNotEmpty()) put(seriesId, JSONArray(eps.sorted()))
                    }
                }
            )
        }
        if (watchedRecords.isNotEmpty()) {
            root.put(
                "watchedRecords",
                JSONArray().apply {
                    watchedRecords.take(MAX_WATCHED_RECORDS).forEach { rec ->
                        put(
                            JSONObject().apply {
                                put("item", mediaSummaryToJson(rec.item))
                                put("plays", rec.plays)
                                put("watchedEpisodesCount", rec.watchedEpisodesCount)
                                put("totalEpisodesCount", rec.totalEpisodesCount)
                                put("runtimeMinutes", rec.runtimeMinutes)
                                put("lastWatchedAtMs", rec.lastWatchedAtMs)
                            }
                        )
                    }
                }
            )
        }
        if (userRatings.isNotEmpty()) {
            root.put(
                "userRatings",
                JSONObject().apply {
                    userRatings.forEach { (k, v) -> put(k, v) }
                }
            )
        }

        // Continue Watching / History
        val histArr = JSONArray()
        for (h in history.take(MAX_HISTORY_ITEMS)) {
            val type = when {
                h.item.rawType.equals("anime", true) -> "anime"
                h.item.kind == MediaKind.SERIES || h.item.rawType.equals("series", true) -> "series"
                else -> "movie"
            }
            histArr.put(
                JSONObject().apply {
                    put("id", h.item.imdbId?.takeIf { it.isNotBlank() } ?: h.item.id)
                    h.item.imdbId?.takeIf { it.isNotBlank() }?.let { put("imdbId", it) }
                    put("type", type)
                    put("title", h.item.title)
                    put("poster", h.item.poster ?: JSONObject.NULL)
                    put("backdrop", h.item.backdrop ?: JSONObject.NULL)
                    put("episodeLabel", h.episodeLabel ?: JSONObject.NULL)
                    put("positionSec", (h.positionMs / 1000L).coerceAtLeast(0L))
                    put("durationSec", (h.durationMs / 1000L).coerceAtLeast(0L))
                    put("updatedAt", h.updatedAt)
                }
            )
        }
        root.put("history", histArr)

        return root.toString()
    }

    suspend fun postPayload(targetUrl: String, payloadJson: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                val req = Request.Builder()
                    .url(targetUrl)
                    .post(payloadJson.toRequestBody("application/json; charset=utf-8".toMediaType()))
                    .build()
                Http.client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        val body = resp.body?.string().orEmpty().take(200)
                        error("FluxWeb rejected transfer (${resp.code}): $body")
                    }
                }
            }
        }
}
