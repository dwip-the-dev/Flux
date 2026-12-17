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
 * One-way, one-time QR transfer from the Flux Android app to a local
 * FluxWeb Node server on the user's LAN (`flux://web-setup?id=...&url=...`).
 */
object WebSetupTransfer {

    private val ID_REGEX = Regex("^[a-f0-9]{16,64}$")
    private val IPV4_REGEX = Regex("^(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})$")
    private const val MAX_HISTORY_ITEMS = 250
    private const val MAX_LIBRARY_ITEMS = 500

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
        val traktUsername: String = "",
        val traktAccessToken: String = "",
        val traktRefreshToken: String = "",
        val traktClientId: String = "",
        val traktClientSecret: String = "",
        val simklClientId: String = "",
        val simklAccessToken: String = "",
        val anilistAccessToken: String = "",
    )

    data class SettingsSnapshot(
        val subtitleLang: String = "en",
        val subtitleFontSizePx: Int = 22,
        val autoplay: Boolean = true,
        val streamIncludeText: String = "",
        val streamExcludeText: String = "",
        val defaultLanguage: String = "en",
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

    fun buildPayloadJson(
        addons: List<StremioAddonConfig>,
        nuvioPlugins: List<NuvioPluginConfig>,
        cloudStreamPlugins: List<CloudStreamPluginConfig>,
        accounts: AccountsSnapshot,
        settings: SettingsSnapshot,
        watchlist: List<MediaItem>,
        history: List<HistoryEntry>,
        sentAtMs: Long = System.currentTimeMillis(),
    ): String {
        val root = JSONObject().apply {
            put("v", 1)
            put("sentAt", sentAtMs)
        }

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
                    put("supportsMeta", a.supportsMeta)
                    put("supportsStreams", a.supportsStreams)
                    put("supportsSubtitles", a.supportsSubtitles)
                    put("catalogs", JSONArray().apply { a.catalogs.forEach { put(it.toJson()) } })
                }
            )
        }
        root.put("addons", addonsArr)

        val pluginsArr = JSONArray()
        for (p in nuvioPlugins) {
            pluginsArr.put(
                JSONObject().apply {
                    put("id", p.id)
                    put("name", p.name)
                    put("kind", "nuvio")
                    put("repoName", p.repoName)
                    put("url", p.scriptUrl)
                    put("enabled", p.enabled)
                    put("description", p.description)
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
                    put("url", p.pluginUrl)
                    put("enabled", p.enabled)
                    put("description", "")
                }
            )
        }
        root.put("plugins", pluginsArr)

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
                if (accounts.traktUsername.isNotBlank()) put("traktUsername", accounts.traktUsername)
                if (accounts.traktAccessToken.isNotBlank()) put("traktAccessToken", accounts.traktAccessToken)
                if (accounts.traktRefreshToken.isNotBlank()) put("traktRefreshToken", accounts.traktRefreshToken)
                if (accounts.traktClientId.isNotBlank()) put("traktClientId", accounts.traktClientId)
                if (accounts.traktClientSecret.isNotBlank()) put("traktClientSecret", accounts.traktClientSecret)
                if (accounts.simklClientId.isNotBlank()) put("simklClientId", accounts.simklClientId)
                if (accounts.simklAccessToken.isNotBlank()) put("simklAccessToken", accounts.simklAccessToken)
                if (accounts.anilistAccessToken.isNotBlank()) put("anilistAccessToken", accounts.anilistAccessToken)
            }
        )

        root.put(
            "settings",
            JSONObject().apply {
                put("subtitleLang", settings.subtitleLang)
                put("subtitleFontSizePx", settings.subtitleFontSizePx)
                put("autoplay", settings.autoplay)
                put("streamIncludeText", settings.streamIncludeText)
                put("streamExcludeText", settings.streamExcludeText)
                put("defaultLanguage", settings.defaultLanguage)
            }
        )

        val watchArr = JSONArray()
        for (item in watchlist.take(MAX_LIBRARY_ITEMS)) {
            val type = if (item.kind == MediaKind.SERIES || item.rawType.equals("series", true)) "series" else "movie"
            watchArr.put(
                JSONObject().apply {
                    put("id", item.imdbId?.takeIf { it.isNotBlank() } ?: item.id)
                    put("type", type)
                    put("title", item.title)
                    put("poster", item.poster ?: JSONObject.NULL)
                    put("backdrop", item.backdrop ?: JSONObject.NULL)
                    put("year", item.year ?: JSONObject.NULL)
                    put("rating", item.rating ?: JSONObject.NULL)
                    put("addedAt", sentAtMs)
                }
            )
        }
        root.put("library", watchArr)

        val histArr = JSONArray()
        for (h in history.take(MAX_HISTORY_ITEMS)) {
            val type = if (h.item.kind == MediaKind.SERIES || h.item.rawType.equals("series", true)) "series" else "movie"
            histArr.put(
                JSONObject().apply {
                    put("id", h.item.imdbId?.takeIf { it.isNotBlank() } ?: h.item.id)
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
