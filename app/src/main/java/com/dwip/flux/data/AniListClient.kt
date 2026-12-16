package com.dwip.flux.data

import org.json.JSONObject
import java.net.URLDecoder
import java.net.URLEncoder

/** AniList public GraphQL endpoint. Requests are sent here by callers; this file does no I/O. */
const val ENDPOINT = "https://graphql.anilist.co"

/**
 * AniList media-list status (`MediaListStatus` on the wire, e.g. `CURRENT`),
 * with a mapping to Flux's own watch-status vocabulary.
 */
enum class AniListStatus {
    CURRENT,
    PLANNING,
    COMPLETED,
    DROPPED,
    PAUSED,
    REPEATING,
    ;

    /** Flux status string for this AniList status, e.g. `CURRENT -> "watching"`. */
    fun toFluxStatus(): String = when (this) {
        CURRENT -> "watching"
        PLANNING -> "planned"
        COMPLETED -> "completed"
        DROPPED -> "dropped"
        PAUSED -> "paused"
        REPEATING -> "rewatching"
    }

    companion object {
        /**
         * Parses a Flux status (`watching`, `planned`, `completed`, `dropped`,
         * `paused`, `rewatching`) or a raw AniList status name (`CURRENT`,
         * `PLANNING`, ...), case-insensitively and ignoring surrounding
         * whitespace. Returns null for null, blank, or unknown input.
         */
        fun fromFluxStatus(s: String?): AniListStatus? = when (s?.trim()?.lowercase()) {
            "watching", "current" -> CURRENT
            "planned", "planning" -> PLANNING
            "completed" -> COMPLETED
            "dropped" -> DROPPED
            "paused" -> PAUSED
            "rewatching", "repeating" -> REPEATING
            else -> null
        }
    }
}

/**
 * One AniList media record as selected by [AniListClient.searchPayload].
 *
 * [averageScore] is AniList's 0-100 integer score. [format] and [status] are
 * the raw AniList enum names (e.g. `TV`, `RELEASING`). [trailerYtId] is set
 * only when the media trailer is hosted on YouTube.
 */
data class AniListMedia(
    val id: Int,
    val titleNative: String?,
    val titleRomaji: String?,
    val titleEnglish: String?,
    val coverImage: String?,
    val bannerImage: String?,
    val averageScore: Int?,
    val episodes: Int?,
    val seasonYear: Int?,
    val format: String?,
    val trailerYtId: String?,
    val status: String?,
) {
    /** English title if present, else romaji, else native, else `Unknown <id>`. */
    fun displayTitle(): String =
        titleEnglish?.takeIf { it.isNotBlank() }
            ?: titleRomaji?.takeIf { it.isNotBlank() }
            ?: titleNative?.takeIf { it.isNotBlank() }
            ?: "Unknown $id"
}

/** One AniList media-list entry, as returned by the save-entry mutation. */
data class AniListEntry(
    val id: Int,
    val mediaId: Int,
    val status: AniListStatus?,
    val progress: Int?,
    val score: Float?,
)

/**
 * AniList tracking client: pure GraphQL payload builders and JSON parsers
 * over AniList's public GraphQL API. No network I/O happens here; callers
 * POST the payloads to [ENDPOINT] with the header from [authHeaders].
 *
 * Tokens are only ever placed in header maps by [authHeaders] — never in
 * URLs or payload strings. Parsers are tolerant: malformed input yields an
 * empty list / null instead of throwing.
 */
object AniListClient {

    /** Same value as the top-level [ENDPOINT], exposed on the client object. */
    const val ENDPOINT = "https://graphql.anilist.co"

    /** AniList OAuth (implicit grant) authorize URL; open in a browser/WebView. */
    const val OAUTH_AUTHORIZE_URL = "https://anilist.co/api/v2/oauth/authorize"

    /** Default implicit-flow redirect URI registered for the Flux AniList client. */
    const val DEFAULT_REDIRECT_URI = "flux://anilist-auth"

    /**
     * Parsed implicit-flow OAuth result from a redirect. [tokenType] and
     * [expiresInSec] are null when absent or unparseable in the redirect.
     */
    data class AniListOAuthToken(
        val accessToken: String,
        val tokenType: String?,
        val expiresInSec: Int?,
    )

    private val SEARCH_QUERY = """
        query (${'$'}search: String, ${'$'}type: MediaType, ${'$'}page: Int, ${'$'}perPage: Int) {
          Page(page: ${'$'}page, perPage: ${'$'}perPage) {
            media(search: ${'$'}search, type: ${'$'}type) {
              id
              title { romaji native english userPreferred }
              coverImage { large }
              bannerImage
              averageScore
              episodes
              seasonYear
              format
              status
              trailer { id site }
            }
          }
        }
    """

    private val SAVE_ENTRY_MUTATION = """
        mutation SaveMediaListEntry(${'$'}mediaId: Int, ${'$'}status: MediaListStatus, ${'$'}progress: Int, ${'$'}score: Float) {
          SaveMediaListEntry(mediaId: ${'$'}mediaId, status: ${'$'}status, progress: ${'$'}progress, score: ${'$'}score) {
            id
            mediaId
            status
            progress
            score
          }
        }
    """

    private val VIEWER_QUERY = """
        query {
          Viewer {
            id
            name
          }
        }
    """

    // ------------------------------------------------------------- Auth

    /**
     * Authorization header map for the caller-supplied [token]: a single
     * `Authorization: Bearer <token>` entry with the token trimmed. A blank
     * token yields an empty map (i.e. an unauthenticated request).
     */
    fun authHeaders(token: String): Map<String, String> {
        val trimmed = token.trim()
        return if (trimmed.isEmpty()) emptyMap()
        else mapOf("Authorization" to "Bearer $trimmed")
    }

    // ----------------------------------------------------- OAuth (implicit)

    /**
     * Builds the AniList implicit-flow authorize URL for [clientId] (trimmed)
     * and [redirectUri]: `client_id`, `redirect_uri`, `response_type=token`,
     * values URL-encoded (`+` rendered as `%20`).
     */
    fun buildAuthorizeUrl(
        clientId: String,
        redirectUri: String = DEFAULT_REDIRECT_URI,
    ): String {
        fun encode(value: String): String =
            URLEncoder.encode(value, "UTF-8").replace("+", "%20")
        return "$OAUTH_AUTHORIZE_URL" +
            "?client_id=${encode(clientId.trim())}" +
            "&redirect_uri=${encode(redirectUri.trim())}" +
            "&response_type=token"
    }

    /**
     * Access token from an OAuth redirect [url], or null. Fragment params
     * (`#access_token=...`) are checked first, then query params
     * (`?access_token=...`); values are URL-decoded and trimmed, and a
     * blank/missing token yields null. Never throws.
     */
    fun parseAccessTokenFromRedirect(url: String?): String? =
        parseOAuthTokenFromRedirect(url)?.accessToken

    /**
     * Full OAuth result from a redirect [url] (fragment first, then query;
     * see [parseAccessTokenFromRedirect]), or null when no non-blank
     * `access_token` is present. `expires_in` is parsed with `toIntOrNull`
     * (null when absent/unparseable). Never throws.
     */
    fun parseOAuthTokenFromRedirect(url: String?): AniListOAuthToken? {
        val params = oauthParams(url) ?: return null
        val token = params["access_token"]?.trim()?.takeIf { it.isNotBlank() } ?: return null
        return AniListOAuthToken(
            accessToken = token,
            tokenType = params["token_type"]?.trim()?.takeIf { it.isNotBlank() },
            expiresInSec = params["expires_in"]?.trim()?.toIntOrNull(),
        )
    }

    /**
     * True when [url] (trimmed) starts with [redirectUri], compared
     * case-insensitively — for a WebView `shouldOverrideUrlLoading` check.
     * Null/blank urls are false.
     */
    fun isOAuthRedirect(
        url: String?,
        redirectUri: String = DEFAULT_REDIRECT_URI,
    ): Boolean {
        val trimmedUrl = url?.trim()?.takeIf { it.isNotBlank() } ?: return false
        val trimmedRedirect = redirectUri.trim()
        if (trimmedRedirect.isEmpty()) return false
        val lowerUrl = trimmedUrl.lowercase()
        val lowerRedirect = trimmedRedirect.lowercase()
        if (!lowerUrl.startsWith(lowerRedirect)) return false
        // Boundary check: `flux://anilist-auth-evil/...` must not match the
        // `flux://anilist-auth` redirect prefix. The next char must end the
        // URI or be a separator.
        val next = lowerUrl.getOrNull(lowerRedirect.length) ?: return true
        return next == '?' || next == '#' || next == '/' || next == '&'
    }

    /** Fragment params taking precedence over query params; null for null/blank [url]. */
    private fun oauthParams(url: String?): Map<String, String>? {
        val trimmed = url?.trim()?.takeIf { it.isNotBlank() } ?: return null
        val fragment = if ('#' in trimmed) trimmed.substringAfter('#') else ""
        val query = if ('?' in trimmed) {
            trimmed.substringAfter('?').substringBefore('#')
        } else {
            ""
        }
        // Query first, then fragment overwrites: fragment wins on conflicts,
        // except a blank fragment value does not clobber a valid query value.
        val merged = mutableMapOf<String, String>()
        merged.putAll(parseOAuthParams(query))
        for ((key, value) in parseOAuthParams(fragment)) {
            if (value.isNotBlank() || key !in merged) merged[key] = value
        }
        return merged
    }

    /** `k=v&...` section parsed into URL-decoded entries; malformed pairs skipped. */
    private fun parseOAuthParams(section: String): Map<String, String> {
        if (section.isBlank()) return emptyMap()
        val out = mutableMapOf<String, String>()
        for (pair in section.split('&')) {
            val eq = pair.indexOf('=')
            if (eq <= 0) continue
            val key = urlDecode(pair.substring(0, eq)).trim()
            if (key.isEmpty()) continue
            out[key] = urlDecode(pair.substring(eq + 1))
        }
        return out
    }

    private fun urlDecode(value: String): String = try {
        URLDecoder.decode(value, "UTF-8")
    } catch (e: Exception) {
        value
    }

    // -------------------------------------------------------- Payloads

    /**
     * GraphQL POST body searching media by [title]. Variables are
     * `{search, type, page, perPage}`; [type] is a raw AniList `MediaType`
     * name such as `"ANIME"` (the default) or `"MANGA"`.
     */
    fun searchPayload(
        title: String,
        page: Int = 1,
        perPage: Int = 20,
        type: String = "ANIME",
    ): String {
        val variables = JSONObject()
            .put("search", title)
            .put("type", type)
            .put("page", page)
            .put("perPage", perPage)
        return payload(SEARCH_QUERY, variables)
    }

    /**
     * GraphQL POST body for the `SaveMediaListEntry` mutation. Variables are
     * `{mediaId, status}` plus `progress` / `score` only when non-null (nulls
     * are omitted so the entry keeps its current values server-side).
     * [status] is sent as the raw AniList enum name; the caller supplies
     * [score] in the scale of the user's AniList score format.
     */
    fun saveEntryPayload(
        mediaId: Int,
        status: AniListStatus,
        progress: Int?,
        score: Float?,
    ): String {
        val variables = JSONObject()
            .put("mediaId", mediaId)
            .put("status", status.name)
        if (progress != null) variables.put("progress", progress)
        if (score != null) variables.put("score", score.toDouble())
        return payload(SAVE_ENTRY_MUTATION, variables)
    }

    /**
     * GraphQL POST body for the viewer query (`Viewer { id name }`). It takes
     * no variables, so the `variables` key is absent from the payload.
     */
    fun viewerPayload(): String = payload(VIEWER_QUERY, variables = null)

    private fun payload(query: String, variables: JSONObject?): String {
        val root = JSONObject().put("query", query)
        if (variables != null) root.put("variables", variables)
        return root.toString()
    }

    // --------------------------------------------------------- Parsers

    /**
     * Parses a search response from `data.Page.media[]`. [AniListMedia.trailerYtId]
     * is set only when `trailer.site` is exactly `"youtube"`. Entries with a
     * non-positive id are skipped. Malformed input yields an empty list;
     * this never throws.
     */
    fun parseSearchResponse(json: String): List<AniListMedia> {
        val media = try {
            JSONObject(json)
                .optJSONObject("data")
                ?.optJSONObject("Page")
                ?.optJSONArray("media")
        } catch (e: Exception) {
            null
        } ?: return emptyList()

        val out = mutableListOf<AniListMedia>()
        for (i in 0 until media.length()) {
            val obj = media.optJSONObject(i) ?: continue
            runCatching { parseMedia(obj) }.getOrNull()?.let(out::add)
        }
        return out
    }

    /**
     * Parses a save-entry response from `data.SaveMediaListEntry`
     * (`{id, mediaId, status, progress, score}`). The score is read with
     * `optDouble`, so an integer score such as `8` parses as `8f`. Returns
     * null on malformed input; this never throws.
     */
    fun parseEntryResponse(json: String): AniListEntry? {
        val entry = try {
            JSONObject(json)
                .optJSONObject("data")
                ?.optJSONObject("SaveMediaListEntry")
        } catch (e: Exception) {
            null
        } ?: return null

        val id = entry.optInt("id", 0)
        val mediaId = entry.optInt("mediaId", 0)
        if (id <= 0 || mediaId <= 0) return null
        return AniListEntry(
            id = id,
            mediaId = mediaId,
            status = AniListStatus.fromFluxStatus(entry.optNonBlankString("status")),
            progress = entry.optNullableInt("progress"),
            score = entry.optNullableFloat("score"),
        )
    }

    /**
     * Parses a viewer response from `data.Viewer` (`{id, name}`) into an
     * `(id, name)` pair. Returns null on malformed input; this never throws.
     */
    fun parseViewerResponse(json: String): Pair<Int, String?>? {
        val viewer = try {
            JSONObject(json).optJSONObject("data")?.optJSONObject("Viewer")
        } catch (e: Exception) {
            null
        } ?: return null

        val id = viewer.optInt("id", 0)
        if (id <= 0) return null
        return id to viewer.optNonBlankString("name")
    }

    private fun parseMedia(obj: JSONObject): AniListMedia? {
        val id = obj.optInt("id", 0)
        if (id <= 0) return null

        val title = obj.optJSONObject("title")
        val coverImage = obj.optJSONObject("coverImage")
        val trailer = obj.optJSONObject("trailer")
        val trailerYtId = trailer
            ?.takeIf { it.optNonBlankString("site") == "youtube" }
            ?.optNonBlankString("id")

        return AniListMedia(
            id = id,
            titleNative = title?.optNonBlankString("native"),
            titleRomaji = title?.optNonBlankString("romaji"),
            titleEnglish = title?.optNonBlankString("english"),
            coverImage = coverImage?.optNonBlankString("large"),
            bannerImage = obj.optNonBlankString("bannerImage"),
            averageScore = obj.optNullableInt("averageScore"),
            episodes = obj.optNullableInt("episodes"),
            seasonYear = obj.optNullableInt("seasonYear"),
            format = obj.optNonBlankString("format"),
            trailerYtId = trailerYtId,
            status = obj.optNonBlankString("status"),
        )
    }

    /** Non-blank string value for [key], or null when absent, JSON null, or blank. */
    private fun JSONObject.optNonBlankString(key: String): String? {
        if (!has(key) || isNull(key)) return null
        return optString(key).takeIf { it.isNotBlank() }
    }

    /** Int value for [key], or null when absent or JSON null. */
    private fun JSONObject.optNullableInt(key: String): Int? {
        if (!has(key) || isNull(key)) return null
        val value = optDouble(key, Double.NaN)
        return if (value.isNaN()) null else value.toInt()
    }

    /** Float value for [key] via `optDouble`, or null when absent or JSON null. */
    private fun JSONObject.optNullableFloat(key: String): Float? {
        if (!has(key) || isNull(key)) return null
        val value = optDouble(key, Double.NaN)
        return if (value.isNaN()) null else value.toFloat()
    }
}

/** Top-level alias for [AniListClient.AniListOAuthToken]. */
typealias AniListOAuthToken = AniListClient.AniListOAuthToken
