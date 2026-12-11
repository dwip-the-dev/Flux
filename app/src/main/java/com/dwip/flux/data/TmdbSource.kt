package com.dwip.flux.data

import org.json.JSONObject
import java.net.URLEncoder
import java.util.Locale

/**
 * TMDB (themoviedb.org API v3) as a metadata-only [Source], reimplemented from
 * the public TMDB API formats.
 *
 * TMDB exposes discovery / trending / search / details metadata but no playable
 * streams, so [detail] always returns `files = emptyList()` — exactly like the
 * Cinemeta metadata source. Callers that need streams must resolve playback
 * through a stream source for the enriched item (e.g. via its IMDb id).
 *
 * Auth: two credential shapes are supported, detected by shape (see [isJwtShaped]):
 *  - v3 API key (no dots): sent as the `api_key=` query parameter ([authQuery]).
 *  - v4 read-access token (a JWT: three dot-separated base64url segments):
 *    sent as `Authorization: Bearer <token>` header ([authHeaders]), never in
 *    the URL, so the token does not leak into logs/history via the query string.
 * [apiKeyProvider] is wired by main/VM from prefs later; while it returns a
 * blank key, [home]/[search] return empty lists and [detail] falls back.
 *
 * HTTP adaptation: `Http.get` has no headers parameter (only
 * referer/origin/cookie/acceptJson), so JWT (v4) calls — whose Bearer
 * token must travel as a header — go through
 * `Http.request(url, headers = ...)` (custom-header transport),
 * which is what lets the token actually reach the API. v3-key calls
 * need no custom header (the key rides the query string), so those go
 * through `Http.get` on the bounded client (60s callTimeout) instead;
 * see [canUseBoundedGet]. Both paths cap the body size.
 *
 * Details use `append_to_response=credits,videos,external_ids`: videos and
 * external_ids are parsed (trailer + IMDb id); credits are requested for
 * future cast enrichment but intentionally not parsed yet (cast stays empty).
 * `release_dates` / `content_ratings` are deliberately omitted to keep the
 * details payload and parsing simple.
 */
object TmdbSource : Source {
    override val id = SourceId.TMDB

    private const val API_BASE = "https://api.themoviedb.org/3"
    private const val IMG_BASE = "https://image.tmdb.org/t/p"

    @Volatile
    var apiKeyProvider: () -> String = { "" }

    // ------------------------------------------------------------------ auth

    /**
     * A TMDB v4 read-access token is a JWT: exactly three non-blank
     * base64url segments joined by dots. A v3 key never contains dots, so
     * this shape test cleanly distinguishes the two credential kinds.
     */
    internal fun isJwtShaped(key: String): Boolean {
        val trimmed = key.trim()
        if (trimmed.isBlank()) return false
        val parts = trimmed.split('.')
        return parts.size == 3 && parts.all { part ->
            part.isNotBlank() && part.all { c -> c.isLetterOrDigit() || c == '-' || c == '_' }
        }
    }

    /** `api_key=...` for non-JWT keys only; "" for JWT-shaped or blank keys. */
    internal fun authQuery(key: String): String {
        val trimmed = key.trim()
        if (trimmed.isBlank() || isJwtShaped(trimmed)) return ""
        return "api_key=${URLEncoder.encode(trimmed, "UTF-8")}"
    }

    /** Bearer header for JWT-shaped keys only; empty map otherwise. */
    internal fun authHeaders(key: String): Map<String, String> {
        val trimmed = key.trim()
        return if (trimmed.isNotBlank() && isJwtShaped(trimmed)) {
            mapOf("Authorization" to "Bearer $trimmed")
        } else {
            emptyMap()
        }
    }

    private fun withAuth(url: String, key: String): String {
        val query = authQuery(key)
        return if (query.isBlank()) url else "$url&$query"
    }

    // ------------------------------------------------------------ URL builders

    private fun kindSegment(kind: String): String = when (kind.trim().lowercase(Locale.US)) {
        "tv", "series", "show" -> "tv"
        else -> "movie"
    }

    private fun windowSegment(window: String): String =
        if (window.trim().equals("week", ignoreCase = true)) "week" else "day"

    internal fun discoverUrl(kind: String, page: Int, key: String): String =
        withAuth(
            "$API_BASE/discover/${kindSegment(kind)}?sort_by=popularity.desc&page=${page.coerceAtLeast(1)}",
            key,
        )

    internal fun trendingUrl(kind: String, window: String, page: Int, key: String): String =
        withAuth(
            "$API_BASE/trending/${kindSegment(kind)}/${windowSegment(window)}?page=${page.coerceAtLeast(1)}",
            key,
        )

    internal fun searchUrl(query: String, page: Int, key: String): String {
        val encoded = URLEncoder.encode(query.trim(), "UTF-8")
        return withAuth(
            "$API_BASE/search/multi?query=$encoded&include_adult=false&page=${page.coerceAtLeast(1)}",
            key,
        )
    }

    internal fun detailsUrl(tmdbId: String, kind: String, key: String): String {
        val numericId = tmdbId.trim().removePrefix("tmdb:").substringBefore(":").trim()
        return withAuth(
            "$API_BASE/${kindSegment(kind)}/$numericId?append_to_response=credits,videos,external_ids",
            key,
        )
    }

    internal fun detailsUrl(tmdbId: Int, kind: String, key: String): String =
        detailsUrl(tmdbId.toString(), kind, key)

    // ------------------------------------------------------------- Source API

    override suspend fun home(): List<MediaItem> {
        val key = apiKeyProvider().trim()
        if (key.isBlank()) return emptyList()
        // Trending today, movie + tv merged/interleaved like CinemetaSource.
        val movies = fetchPage(trendingUrl("movie", "day", 1, key), key)
            ?.let { parseDiscoverJson(it, MediaKind.MOVIE) } ?: emptyList()
        val series = fetchPage(trendingUrl("tv", "day", 1, key), key)
            ?.let { parseDiscoverJson(it, MediaKind.SERIES) } ?: emptyList()
        return interleave(movies, series)
    }

    /**
     * Trending movies + TV for one window/page, interleaved exactly like
     * [home] (which pins day/page 1). Suitable for a ranked Top-N row via
     * `trending(window, page).take(10)`; per-kind order is preserved, kinds
     * alternate. Blank key returns empty, mirroring [home]/[search].
     */
    suspend fun trending(window: String = "day", page: Int = 1): List<MediaItem> {
        val key = apiKeyProvider().trim()
        if (key.isBlank()) return emptyList()
        val movies = fetchPage(trendingUrl("movie", window, page, key), key)
            ?.let { parseDiscoverJson(it, MediaKind.MOVIE) } ?: emptyList()
        val series = fetchPage(trendingUrl("tv", window, page, key), key)
            ?.let { parseDiscoverJson(it, MediaKind.SERIES) } ?: emptyList()
        return interleave(movies, series)
    }

    override suspend fun search(query: String): List<MediaItem> {
        val key = apiKeyProvider().trim()
        if (key.isBlank() || query.isBlank()) return emptyList()
        return fetchPage(searchUrl(query, 1, key), key)
            ?.let { parseSearchJson(it) } ?: emptyList()
    }

    override suspend fun detail(item: MediaItem): MediaDetail {
        val key = apiKeyProvider().trim()
        if (key.isBlank()) return fallbackDetail(item)
        val tmdbId = extractTmdbId(item) ?: return fallbackDetail(item)
        val kindSegment = if (isSeries(item)) "tv" else "movie"
        val body = fetchPage(detailsUrl(tmdbId, kindSegment, key), key)
            ?: return fallbackDetail(item)
        return parseDetailsJson(body, item)
    }

    /**
     * True when no custom header is needed (v3 key or blank), so the call
     * can use bounded [Http.get] (callTimeout client) instead of
     * [Http.request]. JWT-shaped keys are the only ones that must use
     * [Http.request] for their Bearer header.
     */
    internal fun canUseBoundedGet(key: String): Boolean = authHeaders(key).isEmpty()

    /**
     * GET the TMDB API. v3-key calls (no custom header needed) use
     * [Http.get] on the bounded client; JWT-shaped keys must travel as
     * `Authorization: Bearer ...`, which [Http.get] cannot send, so those
     * use [Http.request]. Returns the body on 2xx, null on any failure —
     * callers degrade to empty/fallback.
     */
    private suspend fun fetchPage(url: String, key: String): String? {
        if (canUseBoundedGet(key)) {
            val page = runCatching { Http.get(url, acceptJson = true) }.getOrNull() ?: return null
            if (page.code !in 200..299 || page.body.isBlank()) return null
            return page.body
        }
        val headers = authHeaders(key) + mapOf("Accept" to "application/json")
        val res = runCatching { Http.request(url, headers = headers) }.getOrNull() ?: return null
        if (res.code !in 200..299 || res.body.isBlank()) return null
        return res.body
    }

    private fun fallbackDetail(item: MediaItem): MediaDetail = MediaDetail(
        item = item,
        synopsis = item.overview,
        backdrop = item.backdrop ?: item.poster,
        files = emptyList(),
    )

    private fun isSeries(item: MediaItem): Boolean {
        if (item.kind == MediaKind.SERIES) return true
        val raw = item.rawType?.trim()?.lowercase(Locale.US)
        return raw == "series" || raw == "tv" || raw == "anime"
    }

    private fun extractTmdbId(item: MediaItem): Int? =
        item.id.trim().removePrefix("tmdb:").substringBefore(":").trim().toIntOrNull()
            ?.takeIf { it > 0 }

    private fun interleave(a: List<MediaItem>, b: List<MediaItem>): List<MediaItem> {
        val out = mutableListOf<MediaItem>()
        val max = maxOf(a.size, b.size)
        for (i in 0 until max) {
            if (i < a.size) out += a[i]
            if (i < b.size) out += b[i]
        }
        return out
    }

    // ---------------------------------------------------------------- parsers

    /**
     * Parses a discover (or trending) payload: `results[]` with a numeric
     * `id`, `title` (movie) / `name` (tv), `release_date` / `first_air_date`,
     * `poster_path` / `backdrop_path` image paths and `vote_average`.
     * `genre_ids` are intentionally ignored (numeric ids, no names available).
     * The [defaultKind] is the endpoint kind; an explicit `media_type` in a
     * result (trending payloads carry one) wins over it.
     */
    internal fun parseDiscoverJson(rawJson: String, defaultKind: MediaKind): List<MediaItem> {
        val out = mutableListOf<MediaItem>()
        runCatching {
            val results = JSONObject(rawJson).optJSONArray("results") ?: return@runCatching
            for (i in 0 until results.length()) {
                val obj = results.optJSONObject(i) ?: continue
                parseResultObject(obj, defaultKind)?.let { out += it }
            }
        }
        return out
    }

    /**
     * Parses a `/search/multi` payload. Only `movie` and `tv` results become
     * [MediaItem]s — `person` (and any other media type) is skipped, so a
     * person search hit never surfaces as unplayable content.
     */
    internal fun parseSearchJson(rawJson: String): List<MediaItem> {
        val out = mutableListOf<MediaItem>()
        runCatching {
            val results = JSONObject(rawJson).optJSONArray("results") ?: return@runCatching
            for (i in 0 until results.length()) {
                val obj = results.optJSONObject(i) ?: continue
                val kind = when (obj.optCleanString("media_type")?.lowercase(Locale.US)) {
                    "movie" -> MediaKind.MOVIE
                    "tv" -> MediaKind.SERIES
                    else -> continue
                }
                parseResultObject(obj, kind)?.let { out += it }
            }
        }
        return out
    }

    /**
     * Parses a details payload into a [MediaDetail] with `files = emptyList()`
     * (TMDB has no streams). Every field falls back to [fallback] when the
     * payload does not carry it, and a malformed payload returns the fallback
     * detail unchanged — this parser never throws.
     */
    internal fun parseDetailsJson(rawJson: String, fallback: MediaItem): MediaDetail {
        val obj = runCatching { JSONObject(rawJson) }.getOrNull() ?: return fallbackDetail(fallback)

        val idInt = obj.optTolerantInt("id", -1).takeIf { it > 0 }
        val kind = effectiveDetailsKind(obj, fallback)
        val date = detailsDate(obj)
        val poster = imageUrl(obj.optCleanString("poster_path"), "w500") ?: fallback.poster
        val backdrop = imageUrl(obj.optCleanString("backdrop_path"), "w1280") ?: fallback.backdrop
        val synopsis = obj.optCleanString("overview") ?: fallback.overview
        val genres = genreNames(obj).takeIf { it.isNotEmpty() } ?: fallback.genres
        val runtime = runtimeString(obj, kind) ?: fallback.runtime
        val trailers = trailerItems(obj)
        val trailerYtId = trailers.firstOrNull()?.ytId ?: fallback.trailerYtId
        val imdbId = imdbIdOf(obj) ?: fallback.imdbId

        val enrichedItem = fallback.copy(
            id = idInt?.let { "tmdb:$it" } ?: fallback.id,
            title = obj.optCleanString("title") ?: obj.optCleanString("name") ?: fallback.title,
            poster = poster,
            source = SourceId.TMDB,
            year = yearFrom(date) ?: fallback.year,
            kind = kind,
            backdrop = backdrop,
            rating = ratingString(obj) ?: fallback.rating,
            genres = genres,
            overview = synopsis,
            imdbId = imdbId,
            rawType = if (kind == MediaKind.SERIES) "series" else "movie",
            trailerYtId = trailerYtId,
            runtime = runtime,
        )

        return MediaDetail(
            item = enrichedItem,
            synopsis = synopsis,
            backdrop = enrichedItem.backdrop ?: enrichedItem.poster,
            files = emptyList(),
            runtime = runtime,
            moviedbId = idInt?.toString() ?: extractTmdbId(fallback)?.toString(),
            status = obj.optCleanString("status"),
            language = obj.optCleanString("original_language"),
            releaseInfo = date,
            trailers = trailers,
        )
    }

    // ------------------------------------------------------------ parse helpers

    private fun parseResultObject(obj: JSONObject, defaultKind: MediaKind): MediaItem? {
        val idInt = obj.optTolerantInt("id", -1).takeIf { it > 0 } ?: return null
        val title = obj.optCleanString("title") ?: obj.optCleanString("name") ?: return null
        val kind = when (obj.optCleanString("media_type")?.lowercase(Locale.US)) {
            "movie" -> MediaKind.MOVIE
            "tv" -> MediaKind.SERIES
            else -> if (defaultKind != MediaKind.UNKNOWN) defaultKind else inferKind(obj)
        }
        val date = obj.optCleanString("release_date") ?: obj.optCleanString("first_air_date")
        return MediaItem(
            id = "tmdb:$idInt",
            title = title,
            poster = imageUrl(obj.optCleanString("poster_path"), "w500"),
            source = SourceId.TMDB,
            year = yearFrom(date),
            kind = kind,
            backdrop = imageUrl(obj.optCleanString("backdrop_path"), "w1280"),
            rating = ratingString(obj),
            genres = emptyList(),
            overview = obj.optCleanString("overview"),
            rawType = if (kind == MediaKind.SERIES) "series" else "movie",
        )
    }

    private fun inferKind(obj: JSONObject): MediaKind = when {
        obj.optCleanString("first_air_date") != null || obj.has("episode_run_time") -> MediaKind.SERIES
        obj.optCleanString("title") == null && obj.optCleanString("name") != null -> MediaKind.SERIES
        else -> MediaKind.MOVIE
    }

    private fun effectiveDetailsKind(obj: JSONObject, fallback: MediaItem): MediaKind {
        if (fallback.kind != MediaKind.UNKNOWN) return fallback.kind
        if (isSeries(fallback)) return MediaKind.SERIES
        val raw = fallback.rawType?.trim()?.lowercase(Locale.US)
        if (raw == "movie") return MediaKind.MOVIE
        return inferKind(obj)
    }

    private fun detailsDate(obj: JSONObject): String? {
        obj.optCleanString("release_date")?.let { return it }
        obj.optCleanString("first_air_date")?.let { return it }
        // Defensive only: release_dates is not requested via append_to_response.
        val dates = obj.optJSONObject("release_dates")?.optJSONArray("dates") ?: return null
        for (i in 0 until dates.length()) {
            dates.optJSONObject(i)?.optCleanString("release_date")?.let { return it }
        }
        return null
    }

    private fun genreNames(obj: JSONObject): List<String> {
        val arr = obj.optJSONArray("genres") ?: return emptyList()
        val out = mutableListOf<String>()
        for (i in 0 until arr.length()) {
            val name = arr.optJSONObject(i)?.optCleanString("name") ?: continue
            out += name
        }
        return out
    }

    /**
     * Movie: top-level `runtime` minutes. TV: first positive
     * `episode_run_time` entry (per-episode minutes), falling back to
     * `runtime` when present. Formatted via [Util.formatRuntimeMinutes].
     */
    private fun runtimeString(obj: JSONObject, kind: MediaKind): String? {
        val movieRuntime = obj.optTolerantInt("runtime", 0).takeIf { it > 0 }
        var episodeRuntime: Int? = null
        val episodeArr = obj.optJSONArray("episode_run_time")
        if (episodeArr != null) {
            for (i in 0 until episodeArr.length()) {
                val minutes = episodeArr.optTolerantInt(i, 0)
                if (minutes > 0) {
                    episodeRuntime = minutes
                    break
                }
            }
        }
        val minutes = if (kind == MediaKind.SERIES) {
            episodeRuntime ?: movieRuntime
        } else {
            movieRuntime ?: episodeRuntime
        }
        return minutes?.let { Util.formatRuntimeMinutes(it) }
    }

    /**
     * YouTube videos of type `Trailer` only, in payload order — teasers and
     * non-YouTube videos never qualify, so the first qualifying entry is the
     * official trailer. No qualifying entry means no trailer (never throws).
     */
    private fun trailerItems(obj: JSONObject): List<TrailerItem> {
        val results = obj.optJSONObject("videos")?.optJSONArray("results") ?: return emptyList()
        val out = mutableListOf<TrailerItem>()
        for (i in 0 until results.length()) {
            val video = results.optJSONObject(i) ?: continue
            if (!video.optString("type").equals("Trailer", ignoreCase = true)) continue
            if (!video.optString("site").equals("YouTube", ignoreCase = true)) continue
            val ytId = video.optCleanString("key") ?: continue
            if (out.any { it.ytId == ytId }) continue
            out += TrailerItem(ytId = ytId, title = video.optCleanString("name") ?: "Trailer")
        }
        return out
    }

    /** IMDb id from `external_ids.imdb_id`, or the top-level movie `imdb_id`. */
    private fun imdbIdOf(obj: JSONObject): String? {
        val external = obj.optJSONObject("external_ids")?.optCleanString("imdb_id")
            ?.takeIf { it.startsWith("tt") }
        if (external != null) return external
        return obj.optCleanString("imdb_id")?.takeIf { it.startsWith("tt") }
    }

    private fun imageUrl(path: String?, size: String): String? {
        val clean = path?.trim()?.takeIf { it.isNotBlank() && it != "null" } ?: return null
        return when {
            clean.startsWith("http") -> clean
            clean.startsWith("/") -> "$IMG_BASE/$size$clean"
            else -> "$IMG_BASE/$size/$clean"
        }
    }

    private fun ratingString(obj: JSONObject): String? {
        if (!obj.has("vote_average") || obj.isNull("vote_average")) return null
        val vote = obj.optTolerantDouble("vote_average", 0.0)
        return if (vote > 0.0) String.format(Locale.US, "%.1f", vote) else null
    }

    private fun yearFrom(date: String?): String? {
        val clean = date?.trim()?.takeIf { it.isNotBlank() && it != "null" } ?: return null
        return Util.yearOf(clean) ?: clean.take(4).takeIf { it.length == 4 && it.all(Char::isDigit) }
    }

    private fun JSONObject.optCleanString(name: String): String? =
        optString(name).takeIf { it.isNotBlank() && it != "null" }

    /**
     * Tolerant numeric reads (same rationale as DebridResolver/StremioAddonClient):
     * Android's org.json `optInt`/`optDouble` do not coerce numeric strings, so a
     * string-typed id/rating/runtime collapsed to the default (item dropped,
     * rating lost) on-device while desktop tests passed. Read via `opt()` ->
     * `toString()` -> parse; junk degrades to the default.
     */
    private fun JSONObject.optTolerantInt(key: String, defaultValue: Int = 0): Int {
        val raw = opt(key) ?: return defaultValue
        if (raw === JSONObject.NULL) return defaultValue
        val text = raw.toString().trim()
        return text.toIntOrNull() ?: text.toDoubleOrNull()?.toInt() ?: defaultValue
    }

    private fun JSONObject.optTolerantDouble(key: String, defaultValue: Double = 0.0): Double {
        val raw = opt(key) ?: return defaultValue
        if (raw === JSONObject.NULL) return defaultValue
        return raw.toString().trim().toDoubleOrNull() ?: defaultValue
    }

    private fun org.json.JSONArray.optTolerantInt(index: Int, defaultValue: Int = 0): Int {
        val raw = opt(index) ?: return defaultValue
        if (raw === JSONObject.NULL) return defaultValue
        val text = raw.toString().trim()
        return text.toIntOrNull() ?: text.toDoubleOrNull()?.toInt() ?: defaultValue
    }
}
