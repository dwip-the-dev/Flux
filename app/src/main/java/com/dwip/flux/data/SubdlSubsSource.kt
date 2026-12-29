package com.dwip.flux.data

import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONObject
import java.net.URLEncoder

/**
 * SubDL subtitles via the documented v1 Search & Download API
 * (https://subdl.com/api-doc):
 *
 *   GET https://api.subdl.com/api/v1/subtitles?api_key=<key>&imdb_id=<id>
 *       &type=movie|tv&season_number=<n>&episode_number=<n>&unpack=1
 *
 * A *free* API key is mandatory (`api_key` is a required parameter; the
 * endpoint answers 403 without one) — keys are issued from the SubDL
 * account panel (https://subdl.com/panel/api) with 2,000 searches/day on
 * the free tier. The key is therefore a parameter here: callers pass the
 * user-supplied key (Prefs-backed, wired by the integrator); a blank key
 * degrades to an empty list without any network call.
 *
 * Response shape (documented): `{status, results[], subtitles[]}` where a
 * subtitle's `url` is a path relative to `https://dl.subdl.com` (usually a
 * `.zip` pack) and — with `unpack=1` — `unpack_files[]` lists the raw
 * files inside packs, each with `file_n_id`, `name`, `season`, `episode`,
 * `language`, `format` and a downloadable `url`
 * (`/subtitle/{n_id}/{file_n_id}`, serving the raw subtitle file).
 *
 * Flux players load [SubtitleTrack.url] directly, so only raw subtitle
 * files are emitted: unpacked files (filtered to the requested
 * season/episode) or a non-zip parent URL. Zip pack URLs are skipped —
 * same exclusion as StreamResolver's subtitle handling — because no
 * player here can unzip a remote subtitle pack.
 *
 * Mirrors StremioAddonClient's subtitle fan-out conventions: non-2xx,
 * `status:false`, malformed JSON and transport errors all degrade to an
 * empty list instead of throwing.
 */
object SubdlSubsSource {

    const val SOURCE_LABEL = "Subdl"

    private const val API_BASE = "https://api.subdl.com/api/v1/subtitles"
    private const val DOWNLOAD_BASE = "https://dl.subdl.com"

    // Same order of magnitude as the per-target budget in
    // StremioAddonClient.fetchAddonSubtitles (7s); the fan-out wraps this
    // call in its own timeout, this bound only protects standalone callers.
    private const val FETCH_TIMEOUT_MS = 10_000L

    private val YEAR_REGEX = Regex("""\d{4}""")
    private const val MAX_SUBTITLES = 1000
    private const val MAX_UNPACK_FILES = 1000

    /**
     * Fetches SubDL subtitles for [item] (IMDb id preferred, title+year
     * fallback per the documented `film_name`/`year` parameters), scoped
     * to [season]/[episode] when non-null. Returns an empty list — never
     * throws — on a blank/invalid key, missing identifiers, non-2xx,
     * API error payloads, or timeouts.
     */
    suspend fun fetchSubtitles(
        item: MediaItem,
        season: Int? = null,
        episode: Int? = null,
        apiKey: String,
    ): List<SubtitleTrack> {
        val key = apiKey.trim()
        if (key.isBlank()) return emptyList()
        val url = buildSearchUrl(item, season, episode, key) ?: return emptyList()
        val parsed = withTimeoutOrNull(FETCH_TIMEOUT_MS) {
            val res = runCatching {
                Http.request(url, headers = mapOf("Accept" to "application/json"))
            }.getOrNull()
            if (res == null || res.code !in 200..299 || res.body.isBlank()) {
                emptyList()
            } else {
                runCatching { parseSubtitlesJson(res.body, season, episode) }
                    .getOrDefault(emptyList())
            }
        }
        return parsed ?: emptyList()
    }

    /**
     * Builds the documented v1 search URL, or null when neither an IMDb
     * id nor a title is available (v1 requires `api_key` plus at least one
     * of `film_name`, `file_name`, `sd_id`, `imdb_id` or `tmdb_id`).
     * [apiKey] must already be trimmed/non-blank (enforced by caller).
     */
    internal fun buildSearchUrl(
        item: MediaItem,
        season: Int? = null,
        episode: Int? = null,
        apiKey: String,
    ): String? {
        val key = apiKey.trim()
        if (key.isBlank()) return null
        val imdb = item.imdbId?.takeIf { it.startsWith("tt") }
            ?: item.id.takeIf { it.startsWith("tt") }
        val isTv = season != null || episode != null || item.kind == MediaKind.SERIES
        val params = mutableListOf(
            "api_key=${encode(key)}",
            "type=${if (isTv) "tv" else "movie"}",
            // Raw per-episode files inside packs (see class doc); without
            // this, packs only surface as unplayable .zip URLs.
            "unpack=1",
            "subs_per_page=30",
            "client=custom_integration",
        )
        when {
            imdb != null -> params += "imdb_id=${encode(imdb)}"
            item.title.isNotBlank() -> {
                params += "film_name=${encode(item.title.trim())}"
                yearOf(item.year)?.let { params += "year=$it" }
            }
            else -> return null
        }
        if (season != null && season > 0) params += "season_number=$season"
        if (episode != null && episode > 0) params += "episode_number=$episode"
        return "$API_BASE?" + params.joinToString("&")
    }

    /**
     * Pure parser for the documented v1 response. [season]/[episode]
     * (when non-null) filter `unpack_files` entries that carry their own
     * season/episode fields; files without those fields cannot be
     * verified against the request and are kept. Zip parent URLs with no
     * usable unpacked files are skipped (see class doc).
     */
    internal fun parseSubtitlesJson(
        rawJson: String,
        season: Int? = null,
        episode: Int? = null,
    ): List<SubtitleTrack> {
        val out = mutableListOf<SubtitleTrack>()
        if (hasExcessiveJsonDepth(rawJson)) return out
        runCatching {
            val root = JSONObject(rawJson)
            // Documented error shape: {"status":false,"error":"..."}.
            if (root.has("status") && !root.optBoolean("status", true)) return@runCatching
            val arr = root.optJSONArray("subtitles") ?: return@runCatching
            for (i in 0 until minOf(arr.length(), MAX_SUBTITLES)) {
                val sub = arr.optJSONObject(i) ?: continue
                val parentLang = normalizeLang(firstString(sub, "language", "lang"))
                val parentId = firstString(sub, "n_id", "id")

                val unpack = sub.optJSONArray("unpack_files")
                var emittedFromPack = false
                if (unpack != null) {
                    for (j in 0 until minOf(unpack.length(), MAX_UNPACK_FILES)) {
                        // Cap TOTAL emitted tracks across all parents, not just
                        // per-array: 1000 parents × many files could emit
                        // hundreds of thousands before distinctBy.
                        if (out.size >= MAX_SUBTITLES) break
                        val file = unpack.optJSONObject(j) ?: continue
                        if (!episodeMatches(file, season, episode)) continue
                        val resolved = resolveDownloadUrl(firstString(file, "url"))
                            ?: continue
                        if (isZipUrl(resolved)) continue
                        val lang = normalizeLang(firstString(file, "language", "lang"))
                            ?: parentLang ?: "eng"
                        val id = firstString(file, "file_n_id") ?: parentId
                        out += SubtitleTrack(
                            url = resolved,
                            lang = lang,
                            id = id,
                            source = SOURCE_LABEL,
                            format = normalizeFormat(firstString(file, "format")),
                        )
                        emittedFromPack = true
                    }
                }
                if (emittedFromPack) continue
                if (out.size >= MAX_SUBTITLES) break

                // No usable unpacked file: only a directly playable
                // (non-zip) parent URL becomes a track.
                val resolved = resolveDownloadUrl(firstString(sub, "url")) ?: continue
                if (isZipUrl(resolved)) continue
                out += SubtitleTrack(
                    url = resolved,
                    lang = parentLang ?: "eng",
                    id = parentId,
                    source = SOURCE_LABEL,
                    format = normalizeFormat(firstString(sub, "format")),
                )
            }
        }
        return out.distinctBy { it.url }
    }

    private fun episodeMatches(
        file: JSONObject,
        season: Int?,
        episode: Int?,
    ): Boolean {
        // optInt does not coerce numeric strings and returns 0 for JSON null
        // on Android: parse tolerantly and treat null/garbage as "unknown"
        // (keep, per SubDL's docs) instead of silently dropping the track.
        fun intField(key: String): Int? {
            if (!file.has(key) || file.isNull(key)) return null
            return when (val v = file.opt(key)) {
                is Number -> v.toInt()
                is String -> v.trim().toIntOrNull()
                else -> null
            }
        }
        if (season != null && intField("season")?.let { it != season } == true) return false
        if (episode != null && intField("episode")?.let { it != episode } == true) return false
        return true
    }

    /** Resolves a documented relative download path against dl.subdl.com. */
    internal fun resolveDownloadUrl(raw: String?): String? {
        val t = raw?.trim()?.takeIf { it.isNotBlank() && it != "null" } ?: return null
        if (t.length > 4096) return null
        return when {
            t.startsWith("http://", ignoreCase = true) ||
                t.startsWith("https://", ignoreCase = true) -> {
                // The API documents relative paths on dl.subdl.com, but some
                // responses carry absolute CDN URLs. Keep only http(s) hosts
                // that are public-reachable, never loopback/LAN/metadata
                // (blind SSRF when a track is fetched).
                val host = runCatching { t.toHttpUrlOrNull()?.host }.getOrNull()
                if (host != null && Http.isAcceptableContentUrl(t)) t else null
            }
            t.startsWith("/") -> DOWNLOAD_BASE + t
            else -> "$DOWNLOAD_BASE/$t"
        }
    }

    internal fun isZipUrl(url: String): Boolean {
        val path = url.substringBefore('?').substringBefore('#')
        return path.endsWith(".zip", ignoreCase = true)
    }

    /**
     * Lowercases a documented language value (`EN` in unpack files, full
     * names in v2 payloads). Synonym unification (en == eng == English)
     * is left to SubtitleLanguagePreference.canonical in the ViewModel,
     * same as the addon subtitle path.
     */
    internal fun normalizeLang(raw: String?): String? =
        raw?.trim()?.lowercase()?.takeIf { it.isNotBlank() && it != "null" }

    /** Normalizes an upstream subtitle format token to the player MIME hint vocabulary. */
    internal fun normalizeFormat(raw: String?): String? =
        raw?.trim()?.lowercase()?.takeIf {
            it in setOf("srt", "vtt", "ass", "ssa", "ttml", "dfxp", "sub")
        }

    private fun firstString(obj: JSONObject, vararg keys: String): String? {
        for (key in keys) {
            val v = obj.optString(key).trim()
            if (v.isNotBlank() && v != "null") return v
        }
        return null
    }

    private fun yearOf(raw: String?): Int? =
        raw?.let { YEAR_REGEX.find(it)?.value?.toIntOrNull() }

    // URLEncoder is form-encoding (space='+'); query values here join a
    // query string built by hand, so keep spaces as %20 (mirrors YtsSource).
    private fun encode(value: String): String =
        URLEncoder.encode(value, "UTF-8").replace("+", "%20")
}
