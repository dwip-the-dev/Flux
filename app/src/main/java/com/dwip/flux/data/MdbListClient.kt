package com.dwip.flux.data

import org.json.JSONArray
import org.json.JSONObject

/**
 * One entry from an MDBList-style curated list (or a TMDB list/search result).
 *
 * This is intentionally its own model rather than [MediaItem]: list entries may
 * only carry a TMDB id, only an IMDb id, or neither, and there is no suitable
 * [SourceId] for curated-list provenance.
 *
 * @property mediatype `"movie"` or `"tv"` (`"series"` on the wire is normalised to `"tv"`).
 * @property tmdbId TMDB id, accepted on the wire as an Int or a numeric String.
 */
data class MdbListEntry(
    val title: String,
    val mediatype: String /* movie|tv */,
    val year: Int?,
    val imdbId: String?,
    val tmdbId: Int?,
    val posterUrl: String?,
    val rating: Float?,
    val rank: Int?,
)

/**
 * MDBList curated-lists client: pure-JVM (org.json only) tolerant parsers plus
 * string URL builders. Reimplemented from the public MDBList/TMDB list formats;
 * no network I/O happens here.
 *
 * Endpoint caveats: the exact public MDBList API surface varies by plan/version.
 * [mdblistListJsonUrl] follows the documented `GET /lists/{id}` shape and needs
 * an `X-API-Key` header (see [mdblistAuthHeaders] — the key is a caller-supplied
 * parameter, never embedded in a URL or hardcoded here). [mdblistTrendingUrl] is a
 * simple best-effort builder for a trending list path; treat the parsers in this
 * file as the deliverable and verify the trending path against live responses
 * before relying on it.
 */
object MdbListClient {

    private const val MDBLIST_API = "https://api.mdblist.com"
    private const val MDBLIST_WEB = "https://mdblist.com"
    private const val TMDB_IMAGE_BASE = "https://image.tmdb.org/t/p/w500"

    private val IMDB_ID_REGEX = Regex("^tt\\d+$")
    private val YEAR_REGEX = Regex("""(?<!\d)\d{4}(?!\d)""")

    // ------------------------------------------------------------------ URLs

    /**
     * JSON endpoint for one MDBList list, e.g. `mdblistListJsonUrl("12345")` ->
     * `https://api.mdblist.com/lists/12345`. The caller must add the
     * `X-API-Key` header from [mdblistAuthHeaders]; no key is embedded here.
     */
    fun mdblistListJsonUrl(listId: String): String =
        "$MDBLIST_API/lists/${listId.trim().trimStart('/')}"

    /** Header map carrying the caller-supplied API key for MDBList requests. */
    fun mdblistAuthHeaders(apiKey: String): Map<String, String> =
        mapOf("X-API-Key" to apiKey.trim())

    /**
     * Best-effort trending-list builder:
     * `https://api.mdblist.com/lists/trending/{mediaType}?limit={limit}`.
     * See the class-level caveat about public endpoint shapes.
     */
    fun mdblistTrendingUrl(mediaType: String, limit: Int = 20): String =
        "$MDBLIST_API/lists/trending/${mediaType.trim().lowercase()}?limit=$limit"

    /** Human-facing MDBList web page for a list slug path, e.g. `user/top-250`. */
    fun mdblistWebUrl(slugPath: String): String =
        "$MDBLIST_WEB/lists/${slugPath.trim().trimStart('/')}"

    // --------------------------------------------------------------- Parsers

    /**
     * Tolerant MDBList parser. Accepts a top-level JSONArray or an object wrapper
     * under `items`, `results`, or `list`. Per entry, field variants are accepted
     * for title, media type, year, IMDb/TMDB ids, poster, rating, and rank (see
     * [parseMdbEntry]). Entries with a blank title are skipped. Malformed input
     * yields an empty list; this function never throws.
     */
    fun parseMdbListJson(json: String): List<MdbListEntry> {
        val arr = extractArray(json, listOf("items", "results", "list")) ?: return emptyList()
        val out = mutableListOf<MdbListEntry>()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            runCatching { parseMdbEntry(obj) }.getOrNull()?.let(out::add)
        }
        return out
    }

    /**
     * TMDB list/search parser for `{"results":[{id,title|name,release_date|
     * first_air_date,poster_path,vote_average,media_type?}]}`. `id` maps to
     * [MdbListEntry.tmdbId]. When `media_type` is absent the type is inferred:
     * a non-blank `name` together with `first_air_date` means TV, otherwise
     * movie. A top-level JSONArray is also accepted. Malformed input yields an
     * empty list; this function never throws.
     */
    fun parseTmdbListJson(json: String): List<MdbListEntry> {
        val arr = extractArray(json, listOf("results")) ?: return emptyList()
        val out = mutableListOf<MdbListEntry>()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            runCatching { parseTmdbEntry(obj) }.getOrNull()?.let(out::add)
        }
        return out
    }

    /**
     * Distinct by IMDb id when present, else TMDB id, else lower-cased title.
     * Keys are namespaced (`tmdb:`/`title:`) so an IMDb id can never collide
     * with a TMDB id or a title. First occurrence wins, order preserved.
     */
    fun dedupeEntries(entries: List<MdbListEntry>): List<MdbListEntry> =
        entries.distinctBy { entry ->
            entry.imdbId?.takeIf { it.isNotBlank() }
                ?: entry.tmdbId?.let { "tmdb:$it" }
                ?: "title:${entry.title.trim().lowercase()}"
        }

    // -------------------------------------------------------- Entry parsing

    private fun parseMdbEntry(obj: JSONObject): MdbListEntry? {
        val title = firstNonBlankString(obj, "title", "name") ?: return null
        return MdbListEntry(
            title = title,
            mediatype = normalizeMediaType(
                firstNonBlankString(obj, "mediatype", "media_type", "type"),
            ),
            year = extractYear(obj, "release_year", "year", "releaseDate", "first_air_date", "release_date"),
            imdbId = firstNonBlankString(obj, "imdbid", "imdb_id", "imdbId")
                ?.takeIf { IMDB_ID_REGEX.matches(it) },
            tmdbId = parseTmdbId(obj, "tmdb_id", "tmdbId", "tmdb"),
            posterUrl = expandPoster(
                firstNonBlankString(obj, "poster", "posterUrl", "poster_path", "image"),
            ),
            rating = parseFloat(obj, "rating", "vote_average", "communityRating"),
            rank = parseIntField(obj, "rank"),
        )
    }

    private fun parseTmdbEntry(obj: JSONObject): MdbListEntry? {
        val title = firstNonBlankString(obj, "title", "name") ?: return null
        // TMDB `id` is canonical; fall back to explicit tmdb id fields if present.
        val tmdbId = parseTmdbId(obj, "id", "tmdb_id", "tmdbId", "tmdb")
        val mediaTypeRaw = firstNonBlankString(obj, "media_type", "mediatype", "type")
        val mediatype = if (mediaTypeRaw != null) {
            normalizeMediaType(mediaTypeRaw)
        } else if (
            firstNonBlankString(obj, "name") != null &&
            firstNonBlankString(obj, "first_air_date") != null
        ) {
            "tv"
        } else {
            "movie"
        }
        return MdbListEntry(
            title = title,
            mediatype = mediatype,
            year = extractYear(obj, "release_date", "first_air_date"),
            // TMDB list/search payloads carry no IMDb id.
            imdbId = null,
            tmdbId = tmdbId,
            posterUrl = expandPoster(
                firstNonBlankString(obj, "poster_path", "poster", "posterUrl", "image"),
            ),
            rating = parseFloat(obj, "vote_average", "rating", "communityRating"),
            rank = parseIntField(obj, "rank"),
        )
    }

    // ------------------------------------------------------------- Helpers

    /** Top-level array, or the first wrapper key that holds a JSONArray. */
    private fun extractArray(json: String, wrapperKeys: List<String>): JSONArray? {
        val trimmed = json.trim()
        if (trimmed.isEmpty()) return null
        return runCatching {
            when (trimmed.first()) {
                '[' -> JSONArray(trimmed)
                '{' -> {
                    val obj = JSONObject(trimmed)
                    wrapperKeys.firstNotNullOfOrNull { key -> obj.optJSONArray(key) }
                }

                else -> null
            }
        }.getOrNull()
    }

    private fun normalizeMediaType(raw: String?): String =
        when (raw?.trim()?.lowercase()) {
            "tv", "series" -> "tv"
            else -> "movie"
        }

    /** First non-blank string among [keys]; numeric values are stringified (e.g. a numeric year). */
    private fun firstNonBlankString(obj: JSONObject, vararg keys: String): String? {
        for (key in keys) {
            if (!obj.has(key) || obj.isNull(key)) continue
            val value = obj.optString(key, "").trim()
            if (value.isNotBlank() && value != "null") return value
        }
        return null
    }

    /** First 4-digit year found in any of [keys] (Int, `"2010"`, `"2010-07-15"`, `"2008-2013"`). */
    private fun extractYear(obj: JSONObject, vararg keys: String): Int? {
        for (key in keys) {
            if (!obj.has(key) || obj.isNull(key)) continue
            val value = obj.opt(key) ?: continue
            val text = when (value) {
                is Number -> value.toString()
                is String -> value
                else -> continue
            }
            val match = YEAR_REGEX.find(text) ?: continue
            match.value.toIntOrNull()?.let { return it }
        }
        return null
    }

    /** Int or numeric-String id; also tolerates a `"tmdb:27205"` prefixed string. */
    private fun parseTmdbId(obj: JSONObject, vararg keys: String): Int? {
        for (key in keys) {
            if (!obj.has(key) || obj.isNull(key)) continue
            when (val value = obj.opt(key)) {
                is Number -> {
                    val parsed = value.toInt()
                    if (parsed > 0) return parsed
                }

                is String -> {
                    val numeric = value.trim().removePrefix("tmdb:").trim()
                    val parsed = numeric.toIntOrNull() ?: numeric.toDoubleOrNull()?.toInt()
                    if (parsed != null && parsed > 0) return parsed
                }

                else -> continue
            }
        }
        return null
    }

    private fun parseIntField(obj: JSONObject, vararg keys: String): Int? {
        for (key in keys) {
            if (!obj.has(key) || obj.isNull(key)) continue
            when (val value = obj.opt(key)) {
                is Number -> return value.toInt()
                is String -> {
                    val parsed = value.trim().toIntOrNull() ?: value.trim().toDoubleOrNull()?.toInt()
                    if (parsed != null) return parsed
                }

                else -> continue
            }
        }
        return null
    }

    private fun parseFloat(obj: JSONObject, vararg keys: String): Float? {
        for (key in keys) {
            if (!obj.has(key) || obj.isNull(key)) continue
            when (val value = obj.opt(key)) {
                is Number -> return value.toFloat()
                is String -> value.trim().toFloatOrNull()?.let { return it }
                else -> continue
            }
        }
        return null
    }

    /** TMDB-relative poster paths (`/abc.jpg`) are expanded; absolute URLs pass through. */
    private fun expandPoster(poster: String?): String? {
        val cleaned = poster?.trim()?.takeIf { it.isNotBlank() } ?: return null
        return if (cleaned.startsWith("/")) "$TMDB_IMAGE_BASE$cleaned" else cleaned
    }
}

// Top-level delegates so callers in this package can use the plain function
// names from the spec without qualifying through the object.

fun parseMdbListJson(json: String): List<MdbListEntry> = MdbListClient.parseMdbListJson(json)

fun parseTmdbListJson(json: String): List<MdbListEntry> = MdbListClient.parseTmdbListJson(json)

fun mdblistListJsonUrl(listId: String): String = MdbListClient.mdblistListJsonUrl(listId)

fun mdblistAuthHeaders(apiKey: String): Map<String, String> = MdbListClient.mdblistAuthHeaders(apiKey)

fun mdblistTrendingUrl(mediaType: String, limit: Int = 20): String =
    MdbListClient.mdblistTrendingUrl(mediaType, limit)

fun mdblistWebUrl(slugPath: String): String = MdbListClient.mdblistWebUrl(slugPath)

fun dedupeEntries(entries: List<MdbListEntry>): List<MdbListEntry> = MdbListClient.dedupeEntries(entries)
