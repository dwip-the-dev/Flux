package com.dwip.flux.data

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder

enum class ServerKind { PLEX, EMBY, JELLYFIN, MEDIA_BROWSER }

data class ServerSection(
    val key: String,
    val title: String,
    val type: String,
)

data class ServerItem(
    val id: String,
    val title: String,
    val type: String,
    val year: Int? = null,
    val rating: Float? = null,
    val overview: String? = null,
    val posterUrl: String? = null,
    val backdropUrl: String? = null,
    val imdbId: String? = null,
    val tmdbId: String? = null,
    val season: Int? = null,
    val episode: Int? = null,
    val seriesTitle: String? = null,
    val durationMs: Long? = null,
)

/**
 * Result of a successful Emby/Jellyfin/MediaBrowser username+password login.
 * [accessToken] must only ever be sent in auth headers (see
 * [PersonalMediaServerClient.authHeaders]), never in a URL.
 */
data class ServerLoginResult(
    val accessToken: String,
    val userId: String? = null,
    val userName: String? = null,
    val serverId: String? = null,
)

/** A Plex PIN created via `https://plex.tv/api/v2/pins`, awaiting user authorisation. */
data class PlexPin(
    val id: Int,
    val code: String,
    val expiresInSec: Int? = null,
)

/**
 * Personal media server clients (Plex / Emby / Jellyfin / MediaBrowser),
 * reimplemented from the public HTTP/JSON API shapes of those servers.
 *
 * All functions here are pure: parsers take a JSON string and builders take a
 * base URL. Fetching is left to the caller (e.g. `Http.request(url, headers =
 * authHeaders(kind, token))`). Tokens are only ever placed in auth headers,
 * never in a built URL.
 */
object PersonalMediaServerClient {

    // ------------------------------------------------------------------ auth

    fun authHeaders(kind: ServerKind, token: String): Map<String, String> {
        val clean = token.trim()
        if (clean.isBlank()) return emptyMap()
        return when (kind) {
            ServerKind.PLEX -> mapOf("X-Plex-Token" to clean)
            ServerKind.EMBY,
            ServerKind.JELLYFIN,
            ServerKind.MEDIA_BROWSER -> mapOf(
                "X-Emby-Token" to clean,
                "Authorization" to "MediaBrowser Token=\"$clean\"",
            )
        }
    }

    // ------------------------------------------------- Emby/Jellyfin login
    // MEDIA_BROWSER behaves as Emby for login: the same AuthenticateByName
    // endpoint, payload and X-Emby-Authorization header apply to EMBY,
    // JELLYFIN and MEDIA_BROWSER kinds.

    fun embyAuthenticateUrl(baseUrl: String): String =
        "${normalizeBaseUrl(baseUrl)}/Users/AuthenticateByName"

    /**
     * Body for [embyAuthenticateUrl]: `{"Username": ..., "Pw": ...}`.
     * `Username` is trimmed; `Pw` is sent exactly as typed (passwords may
     * legitimately contain leading/trailing spaces, so it is NOT trimmed).
     * Only the `Pw` field is sent — Emby/Jellyfin accept `Pw`; no `Password`
     * alias is included. The password goes in the POST body only, never a URL.
     */
    fun embyLoginPayload(username: String, password: String): String =
        JSONObject()
            .put("Username", username.trim())
            .put("Pw", password)
            .toString()

    /**
     * Pre-login authorisation header (no token yet), following the
     * Emby/Jellyfin `MediaBrowser` auth-header convention:
     * `MediaBrowser Client="...", Device="...", DeviceId="...", Version="..."`.
     */
    fun embyLoginHeaders(deviceId: String = "FluxAndroid"): Map<String, String> {
        val cleanDeviceId = deviceId.trim().ifBlank { "FluxAndroid" }
        return mapOf(
            "X-Emby-Authorization" to
                "MediaBrowser Client=\"Flux\", Device=\"Android\", " +
                "DeviceId=\"$cleanDeviceId\", Version=\"1.0\"",
        )
    }

    /** Parses `{AccessToken, User:{Id, Name}, ServerId}`; blank/missing token or malformed JSON -> null. */
    fun parseEmbyLoginResponse(json: String?): ServerLoginResult? {
        if (json.isNullOrBlank()) return null
        return runCatching {
            val root = JSONObject(json)
            val token = root.optStringOrNull("AccessToken")?.trim()
                ?.takeIf { it.isNotBlank() } ?: return null
            val user = root.optJSONObject("User")
            ServerLoginResult(
                accessToken = token,
                userId = user?.optStringOrNull("Id"),
                userName = user?.optStringOrNull("Name"),
                serverId = root.optStringOrNull("ServerId"),
            )
        }.getOrNull()
    }

    // ------------------------------------------------------------------ Plex PIN auth
    // Standard Plex PIN flow against the public https://plex.tv/api/v2/pin shapes:
    // create a PIN, send the user to [plexPinCodeUrl] to authorise it, then poll
    // [plexPinPollUrl] until an authToken appears. The resulting token is only
    // ever sent in headers (see authHeaders), never placed in a built URL.

    const val PLEX_API_BASE = "https://plex.tv/api/v2"

    fun plexPinCreateUrl(): String = "$PLEX_API_BASE/pins?strong=true"

    fun plexClientHeaders(clientId: String): Map<String, String> = mapOf(
        "X-Plex-Client-Identifier" to clientId.trim(),
        "X-Plex-Product" to "Flux",
        "X-Plex-Platform" to "Android",
        "Accept" to "application/json",
    )

    /**
     * Parses `{id, code, expiresIn}`. `expiresIn` (and `id`) may arrive as a
     * JSON number or a string number, so both shapes are tolerated.
     * Missing/blank code, missing id, or malformed JSON -> null.
     */
    fun parsePlexPin(json: String?): PlexPin? {
        if (json.isNullOrBlank()) return null
        return runCatching {
            val root = JSONObject(json)
            val id = (root.opt("id") as? Number)?.toInt()
                ?: root.optString("id").trim().toIntOrNull()
                ?: return null
            val code = root.optStringOrNull("code")?.trim()
                ?.takeIf { it.isNotBlank() } ?: return null
            val expiresInSec = root.optString("expiresIn").trim().toIntOrNull()
                ?: (root.opt("expiresIn") as? Number)?.toInt()
            PlexPin(id = id, code = code, expiresInSec = expiresInSec)
        }.getOrNull()
    }

    fun plexPinPollUrl(pinId: Int): String = "$PLEX_API_BASE/pins/$pinId"

    /** Extracts `authToken` from a poll response; absent/blank (still pending or error) -> null. */
    fun parsePlexPinPoll(json: String?): String? {
        if (json.isNullOrBlank()) return null
        return runCatching {
            JSONObject(json).optStringOrNull("authToken")?.trim()
                ?.takeIf { it.isNotBlank() }
        }.getOrNull()
    }

    /**
     * URL the user opens to enter [PlexPin.code] on the Plex site — the standard
     * Plex authorisation step. Carries the short-lived PIN code only, never a token.
     */
    fun plexPinCodeUrl(pin: PlexPin): String = "https://www.plex.tv/link?pin=${pin.code}"

    // ------------------------------------------------------------------ Plex URLs

    fun plexSectionsUrl(baseUrl: String): String =
        "${normalizeBaseUrl(baseUrl)}/library/sections"

    fun plexSectionItemsUrl(
        baseUrl: String,
        sectionKey: String,
        start: Int = 0,
        limit: Int = 100,
    ): String {
        val base = normalizeBaseUrl(baseUrl)
        val key = encodeSegment(sectionKey.trim())
        val containerStart = start.coerceAtLeast(0)
        val containerSize = limit.coerceAtLeast(0)
        return "$base/library/sections/$key/all" +
            "?containerStart=$containerStart&containerSize=$containerSize"
    }

    fun plexSearchUrl(baseUrl: String, query: String): String {
        val base = normalizeBaseUrl(baseUrl)
        return "$base/library/sections/all?title=${encodeQuery(query.trim())}"
    }

    // ------------------------------------------------------------------ Plex parsing

    fun parsePlexSections(json: String): List<ServerSection> {
        if (json.isBlank()) return emptyList()
        return runCatching {
            val root = JSONObject(json)
            val container = root.optJSONObject("MediaContainer") ?: root
            val arr = container.optJSONArray("Directory") ?: return emptyList()
            (0 until arr.length()).mapNotNull { idx ->
                arr.optJSONObject(idx)?.let { obj ->
                    runCatching { parsePlexSection(obj) }.getOrNull()
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun parsePlexSection(obj: JSONObject): ServerSection? {
        val key = obj.optStringOrNull("key") ?: return null
        return ServerSection(
            key = key,
            title = obj.optStringOrNull("title") ?: key,
            type = obj.optStringOrNull("type") ?: "",
        )
    }

    fun parsePlexItems(json: String, baseUrl: String): List<ServerItem> {
        if (json.isBlank()) return emptyList()
        return runCatching {
            val root = JSONObject(json)
            val container = root.optJSONObject("MediaContainer") ?: root
            val arr = container.optJSONArray("Metadata") ?: return emptyList()
            (0 until arr.length()).mapNotNull { idx ->
                arr.optJSONObject(idx)?.let { obj ->
                    runCatching { parsePlexItem(obj, baseUrl) }.getOrNull()
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun parsePlexItem(obj: JSONObject, baseUrl: String): ServerItem? {
        val id = obj.optStringOrNull("ratingKey") ?: return null
        val (imdbId, tmdbId) = plexProviderIds(obj)
        return ServerItem(
            id = id,
            title = obj.optStringOrNull("title") ?: "Untitled",
            type = mapPlexType(obj.optStringOrNull("type") ?: ""),
            year = obj.optIntOrNull("year")?.takeIf { it > 0 },
            rating = obj.optDoubleOrNull("rating"),
            overview = obj.optStringOrNull("summary"),
            posterUrl = plexImageUrl(baseUrl, obj.optStringOrNull("thumb")),
            backdropUrl = plexImageUrl(baseUrl, obj.optStringOrNull("art")),
            imdbId = imdbId,
            tmdbId = tmdbId,
            season = obj.optIntOrNull("parentIndex"),
            episode = obj.optIntOrNull("index"),
            seriesTitle = obj.optStringOrNull("grandparentTitle"),
            durationMs = obj.optLongOrNull("duration")?.takeIf { it > 0 },
        )
    }

    private fun mapPlexType(raw: String): String = when (raw.trim().lowercase()) {
        "movie" -> "movie"
        "show" -> "series"
        "episode" -> "episode"
        "clip" -> "video"
        else -> raw.trim().lowercase()
    }

    private fun plexProviderIds(obj: JSONObject): Pair<String?, String?> {
        var imdbId: String? = null
        var tmdbId: String? = null

        fun absorb(raw: String?) {
            if (raw.isNullOrBlank()) return
            if (imdbId == null) {
                imdbId = providerIdAfterMarker(raw, listOf("imdb://", "imdb:"))
            }
            if (tmdbId == null) {
                tmdbId = providerIdAfterMarker(raw, listOf("tmdb://", "themoviedb://", "tmdb:"))
            }
        }

        obj.optJSONArray("Guid")?.let { guids ->
            for (i in 0 until guids.length()) {
                val entry = guids.opt(i)
                val raw = when (entry) {
                    is JSONObject -> entry.optStringOrNull("id")
                    is String -> entry.takeIf { it.isNotBlank() }
                    else -> guids.optJSONObject(i)?.optStringOrNull("id")
                        ?: guids.optString(i).takeIf { it.isNotBlank() }
                }
                absorb(raw)
            }
        }
        // Legacy singular `guid` field, e.g. "imdb://tt1375666".
        absorb(obj.optStringOrNull("guid"))
        return imdbId to tmdbId
    }

    private fun providerIdAfterMarker(raw: String, markers: List<String>): String? {
        val lower = raw.lowercase()
        for (marker in markers) {
            val idx = lower.indexOf(marker)
            if (idx >= 0) {
                return raw.substring(idx + marker.length)
                    .substringBefore("/")
                    .substringBefore("?")
                    .trim()
                    .takeIf { it.isNotBlank() && it != "null" }
            }
        }
        return null
    }

    // ------------------------------------------------------------------ Emby/Jellyfin URLs

    fun embyItemsUrl(
        baseUrl: String,
        parentId: String? = null,
        searchTerm: String? = null,
        startIndex: Int = 0,
        limit: Int = 100,
        includeItemTypes: String? = null,
    ): String {
        val base = normalizeBaseUrl(baseUrl)
        val params = mutableListOf<String>()
        val cleanParent = parentId?.trim()?.takeIf { it.isNotBlank() }
        if (cleanParent != null) {
            params += "ParentId=${encodeQuery(cleanParent)}"
        } else {
            params += "Recursive=true"
        }
        searchTerm?.trim()?.takeIf { it.isNotBlank() }?.let {
            params += "SearchTerm=${encodeQuery(it)}"
        }
        includeItemTypes?.trim()?.takeIf { it.isNotBlank() }?.let { types ->
            val clean = types.split(",")
                .map { it.trim() }
                .filter { it.isNotBlank() }
                .joinToString(",") { encodeQuery(it) }
            if (clean.isNotBlank()) params += "IncludeItemTypes=$clean"
        }
        params += "StartIndex=${startIndex.coerceAtLeast(0)}"
        params += "Limit=${limit.coerceAtLeast(0)}"
        return "$base/Items?${params.joinToString("&")}"
    }

    fun embyImageUrl(
        baseUrl: String,
        itemId: String,
        imageType: String = "Primary",
        tag: String? = null,
    ): String {
        val base = normalizeBaseUrl(baseUrl)
        val id = encodeSegment(itemId.trim())
        val type = encodeSegment(imageType.trim().ifBlank { "Primary" })
        val cleanTag = tag?.trim()?.takeIf { it.isNotBlank() }
        return if (cleanTag == null) {
            "$base/Items/$id/Images/$type"
        } else {
            "$base/Items/$id/Images/$type?tag=${encodeQuery(cleanTag)}"
        }
    }

    fun embyStreamUrl(baseUrl: String, itemId: String): String {
        val base = normalizeBaseUrl(baseUrl)
        val id = encodeSegment(itemId.trim())
        return "$base/Videos/$id/stream?static=true"
    }

    // ------------------------------------------------------------------ Emby/Jellyfin parsing

    fun parseEmbyItems(json: String, baseUrl: String): List<ServerItem> {
        if (json.isBlank()) return emptyList()
        return runCatching {
            val trimmed = json.trim()
            val arr: JSONArray = if (trimmed.startsWith("[")) {
                JSONArray(trimmed)
            } else {
                JSONObject(trimmed).optJSONArray("Items") ?: return emptyList()
            }
            (0 until arr.length()).mapNotNull { idx ->
                arr.optJSONObject(idx)?.let { obj ->
                    runCatching { parseEmbyItem(obj, baseUrl) }.getOrNull()
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun parseEmbyItem(obj: JSONObject, baseUrl: String): ServerItem? {
        val id = obj.optStringOrNull("Id") ?: return null

        val imageTags = obj.optJSONObject("ImageTags")
        val primaryTag = imageTags?.optStringOrNull("Primary")
        val backdropTag = obj.optJSONArray("BackdropImageTags")
            ?.let { arr -> (0 until arr.length()).mapNotNull { arr.optString(it).takeIf { s -> s.isNotBlank() } }.firstOrNull() }

        val providerIds = obj.optJSONObject("ProviderIds")
        val imdbId = listOf("Imdb", "IMDb", "imdb").firstNotNullOfOrNull { providerIds?.optStringOrNull(it) }
        val tmdbId = listOf("Tmdb", "TMDB", "tmdb").firstNotNullOfOrNull { providerIds?.optStringOrNull(it) }

        val productionYear = obj.optIntOrNull("ProductionYear")?.takeIf { it > 0 }
        val year = productionYear ?: obj.optStringOrNull("PremiereDate")?.let { date ->
            if (date.length >= 4) date.substring(0, 4).toIntOrNull()?.takeIf { it > 0 } else null
        }

        val ticks = obj.optLongOrNull("RunTimeTicks")?.takeIf { it > 0 }

        return ServerItem(
            id = id,
            title = obj.optStringOrNull("Name") ?: "Untitled",
            type = mapEmbyType(obj.optStringOrNull("Type") ?: ""),
            year = year,
            rating = obj.optDoubleOrNull("CommunityRating"),
            overview = obj.optStringOrNull("Overview"),
            posterUrl = embyImageUrl(baseUrl, id, "Primary", primaryTag),
            backdropUrl = backdropTag?.let { embyImageUrl(baseUrl, id, "Backdrop", it) },
            imdbId = imdbId,
            tmdbId = tmdbId,
            season = obj.optIntOrNull("ParentIndexNumber"),
            episode = obj.optIntOrNull("IndexNumber"),
            seriesTitle = obj.optStringOrNull("SeriesName"),
            durationMs = ticks?.let { it / 10_000L },
        )
    }

    private fun mapEmbyType(raw: String): String = when (raw.trim().lowercase()) {
        "movie" -> "movie"
        "series" -> "series"
        "episode" -> "episode"
        "video" -> "video"
        else -> raw.trim().lowercase()
    }

    // ------------------------------------------------------------------ helpers

    private fun normalizeBaseUrl(baseUrl: String): String = baseUrl.trim().trimEnd('/')

    private fun plexImageUrl(baseUrl: String, path: String?): String? {
        val clean = path?.trim()?.takeIf { it.isNotBlank() && it != "null" } ?: return null
        val baseHost = normalizeBaseUrl(baseUrl).toHttpUrlOrNull()?.host
        if (clean.startsWith("http://") || clean.startsWith("https://")) {
            // A Plex server may hand back an absolute thumb/art URL: only keep
            // it when it points at the configured server itself, so a hostile
            // server cannot turn an image fetch into SSRF/probe of arbitrary
            // hosts (and never leak a future X-Plex-Token there).
            val parsed = runCatching { clean.toHttpUrlOrNull() }.getOrNull() ?: return null
            if (baseHost != null && parsed.host.equals(baseHost, ignoreCase = true)) return clean
            return null
        }
        val base = normalizeBaseUrl(baseUrl)
        if (base.isBlank()) return clean
        return if (clean.startsWith("/")) "$base$clean" else "$base/$clean"
    }

    private fun encodeQuery(value: String): String =
        URLEncoder.encode(value, "UTF-8").replace("+", "%20")

    private fun encodeSegment(value: String): String = encodeQuery(value)

    private fun JSONObject.optStringOrNull(name: String): String? {
        if (!has(name) || isNull(name)) return null
        return optString(name).takeIf { it.isNotBlank() && it != "null" }
    }

    private fun JSONObject.optIntOrNull(name: String): Int? {
        if (!has(name) || isNull(name)) return null
        return runCatching { optInt(name) }.getOrNull()
    }

    private fun JSONObject.optLongOrNull(name: String): Long? {
        if (!has(name) || isNull(name)) return null
        return runCatching { optLong(name) }.getOrNull()
    }

    private fun JSONObject.optDoubleOrNull(name: String): Float? {
        if (!has(name) || isNull(name)) return null
        return runCatching {
            val value = optDouble(name, Double.NaN)
            if (value.isNaN() || value.isInfinite()) null else value.toFloat()
        }.getOrNull()
    }
}
