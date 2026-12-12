package com.dwip.flux.data

import org.json.JSONObject
import java.net.URLEncoder

/**
 * YTS — movie torrents via the public YTS JSON API (`/api/v2/`).
 *
 * `list_movies.json` backs home/search and `movie_details.json`
 * backs detail; each torrent in a movie payload carries its info
 * hash, quality, size and seed/peer counts, so detail files are
 * plain torrent [FileLink]s (`directUrl == null`) for the existing
 * torrent/debrid resolver pipeline — no HTML scraping or resolver
 * hop is needed.
 *
 * Mirrors are probed in order and cached (see [MIRRORS]); a
 * user-supplied override base (prefs) always wins. API failures and
 * bot-check pages degrade to an empty list / fallback detail.
 *
 * Only use results for content you have the right to access.
 */
object YtsSource : Source {
    override val id = SourceId.YTS

    // yts.mx no longer resolves everywhere; yts.ag redirects to
    // yts.pw, which is the current home (API verified live there).
    // The API itself announces a move to movies-api.accel.li, so it
    // is listed as a fallback base (root returns a tiny JSON hello).
    private val MIRRORS = listOf(
        "https://yts.pw",
        "https://movies-api.accel.li",
        "https://yts.mx",
        "https://yts.ag",
    )

    private const val HOME_LIMIT = 20
    private const val SEARCH_LIMIT = 40
    private const val MAX_ITEMS = 1000

    @Volatile
    private var overrideBase: String = ""

    @Volatile
    private var cachedBase: String? = null

    // When the cached base is the all-probes-failed fallback (not a probed
    // success), it is only trusted for FAILURE_RETRY_MS before re-probing.
    @Volatile
    private var cachedBaseFailedAtMs: Long = 0L

    private const val FAILURE_RETRY_MS = 10 * 60 * 1000L

    fun setOverrideBase(url: String) {
        overrideBase = url.trim().trimEnd('/')
        cachedBase = null
        cachedBaseFailedAtMs = 0L
    }

    fun clearCache() {
        cachedBase = null
        cachedBaseFailedAtMs = 0L
    }

    /**
     * Whether a failure-cached base must be re-probed: only failure caches
     * expire (success caches have `failedAtMs == 0` and never do), after
     * [FAILURE_RETRY_MS]; a backwards-moving clock never expires it.
     */
    internal fun failureCacheExpired(failedAtMs: Long, nowMs: Long): Boolean =
        failedAtMs > 0L && nowMs - failedAtMs >= FAILURE_RETRY_MS

    suspend fun base(): String {
        if (overrideBase.isNotBlank()) return overrideBase
        cachedBase?.let { cached ->
            if (!failureCacheExpired(cachedBaseFailedAtMs, System.currentTimeMillis())) return cached
            cachedBase = null
            cachedBaseFailedAtMs = 0L
        }

        for (candidate in MIRRORS) {
            val page = runCatching { Http.get(candidate) }.getOrNull() ?: continue
            if (page.code in 200..399 && page.body.isNotBlank() && !isChallenge(page.body) &&
                acceptsMirrorRedirect(candidate, page.url)) {
                val resolved = page.url.trimEnd('/').ifBlank { candidate }
                cachedBase = resolved
                cachedBaseFailedAtMs = 0L
                return resolved
            }
        }

        cachedBase = MIRRORS.first()
        cachedBaseFailedAtMs = System.currentTimeMillis()
        return cachedBase!!
    }

    override suspend fun home(): List<MediaItem> =
        fetchList(buildListUrl(base(), queryTerm = null, page = 1, limit = HOME_LIMIT, sortBy = "date_added"))

    override suspend fun search(query: String): List<MediaItem> {
        val q = query.trim()
        if (q.isBlank()) return emptyList()
        return fetchList(buildListUrl(base(), queryTerm = q, page = 1, limit = SEARCH_LIMIT, sortBy = "download_count"))
    }

    override suspend fun detail(item: MediaItem): MediaDetail {
        val movieRef = item.id.trim()
        if (movieRef.isBlank() || movieRef.startsWith("magnet:", ignoreCase = true)) {
            return fallbackDetail(item)
        }
        val page = runCatching {
            Http.get(buildDetailsUrl(base(), movieRef), acceptJson = true)
        }.getOrNull() ?: return fallbackDetail(item)
        if (page.code !in 200..299 || page.body.isBlank() || isChallenge(page.body)) {
            return fallbackDetail(item)
        }
        return parseDetailJson(page.body, item)
    }

    private suspend fun fetchList(url: String): List<MediaItem> {
        val page = runCatching { Http.get(url, acceptJson = true) }.getOrNull()
            ?: return emptyList()
        if (page.code !in 200..299 || page.body.isBlank() || isChallenge(page.body)) {
            return emptyList()
        }
        return parseListJson(page.body)
    }

    internal fun buildListUrl(
        base: String,
        queryTerm: String?,
        page: Int = 1,
        limit: Int = SEARCH_LIMIT,
        sortBy: String = "date_added",
    ): String {
        val params = mutableListOf(
            "limit=${limit.coerceIn(1, 50)}",
            "page=${page.coerceAtLeast(1)}",
            "sort_by=${encode(sortBy.trim().ifBlank { "date_added" })}",
        )
        val term = queryTerm?.trim().orEmpty()
        if (term.isNotBlank()) {
            params += "query_term=${encode(term)}"
        }
        return "${normalizedBase(base)}/api/v2/list_movies.json?" + params.joinToString("&")
    }

    internal fun buildDetailsUrl(base: String, movieRef: String): String {
        val ref = movieRef.trim()
        val param = when {
            ref.all { it.isDigit() } -> "movie_id=${encode(ref)}"
            ref.startsWith("tt", ignoreCase = true) -> "imdb_id=${encode(ref)}"
            else -> "movie_id=${encode(ref)}"
        }
        return "${normalizedBase(base)}/api/v2/movie_details.json?$param&with_cast=true"
    }

    internal fun normalizedBase(raw: String): String = raw.trim().trimEnd('/')

    /**
     * Whether the final (post-redirect) URL of a mirror probe may be cached
     * as the base: same host as the candidate, or a YTS/accel.li host (the
     * known redirect targets, e.g. yts.ag -> yts.pw). A parked/compromised
     * redirect to an unrelated host must not poison the cached base — every
     * later API call would go there. Mirrors the host guard in
     * Hdhub4uSource.base()/FourKhdhubSource.base().
     */
    internal fun acceptsMirrorRedirect(candidate: String, resolvedUrl: String): Boolean {
        val host = Util.hostOf(resolvedUrl.trim())
        if (host.isBlank()) return false
        return host.equals(Util.hostOf(candidate), ignoreCase = true) ||
            host.contains("yts", ignoreCase = true) ||
            host.contains("accel.li", ignoreCase = true)
    }

    // Narrow on purpose (mirrors Hdhub4uSource.isCloudflareChallenge):
    // legitimate Cloudflare-fronted YTS pages embed challenge scripts,
    // so substring-matching those false-positives. A real
    // interstitial is identified by its <title>.
    internal fun isChallenge(body: String): Boolean {
        if (body.isBlank()) return false
        // Case-insensitive contains: no lowercase copy of an 8MB body.
        return body.contains("<title>just a moment", ignoreCase = true) ||
            body.contains("attention required! | cloudflare", ignoreCase = true)
    }

    internal fun parseListJson(json: String): List<MediaItem> {
        val movies = movieArray(json) ?: return emptyList()
        val out = mutableListOf<MediaItem>()
        for (i in 0 until minOf(movies.length(), MAX_ITEMS)) {
            val movie = movies.optJSONObject(i) ?: continue
            val ref = movieRefOf(movie) ?: continue
            out += toMediaItem(movie, ref)
        }
        return out
    }

    internal fun parseDetailJson(json: String, fallback: MediaItem): MediaDetail {
        val movie = detailMovie(json) ?: return fallbackDetail(fallback)
        val ref = movieRefOf(movie) ?: return fallbackDetail(fallback)

        val enriched = toMediaItem(movie, ref).let { parsed ->
            fallback.copy(
                title = parsed.title,
                poster = parsed.poster ?: fallback.poster,
                source = SourceId.YTS,
                year = parsed.year ?: fallback.year,
                quality = parsed.quality ?: fallback.quality,
                kind = MediaKind.MOVIE,
                backdrop = parsed.backdrop ?: fallback.backdrop,
                rating = parsed.rating ?: fallback.rating,
                genres = parsed.genres.ifEmpty { fallback.genres },
                overview = parsed.overview ?: fallback.overview,
                imdbId = parsed.imdbId ?: fallback.imdbId,
                rawType = parsed.rawType,
            )
        }

        val synopsis = enriched.overview ?: fallback.overview
        return MediaDetail(
            item = enriched.copy(overview = synopsis),
            synopsis = synopsis,
            backdrop = enriched.backdrop ?: enriched.poster,
            files = parseTorrents(movie, enriched),
        )
    }

    private fun toMediaItem(movie: JSONObject, ref: String): MediaItem {
        val yearRaw = scalarField(movie, "year")
        val genres = stringArrayField(movie, "genres")
        return MediaItem(
            id = ref,
            title = scalarField(movie, "title") ?: scalarField(movie, "title_long") ?: ref,
            poster = scalarField(movie, "medium_cover_image")
                ?: scalarField(movie, "large_cover_image"),
            source = SourceId.YTS,
            year = yearRaw?.let { Util.yearOf(it) ?: it },
            kind = MediaKind.MOVIE,
            backdrop = scalarField(movie, "background_image")
                ?: scalarField(movie, "large_cover_image")
                ?: scalarField(movie, "medium_cover_image"),
            rating = scalarField(movie, "rating"),
            genres = genres,
            overview = scalarField(movie, "description_full")
                ?: scalarField(movie, "summary"),
            imdbId = scalarField(movie, "imdb_code"),
            rawType = "torrent",
        )
    }

    private fun parseTorrents(movie: JSONObject, item: MediaItem): List<FileLink> {
        val torrents = movie.optJSONArray("torrents") ?: return emptyList()
        val baseLabel = scalarField(movie, "title_long")
            ?: scalarField(movie, "title")
            ?: item.title
        return buildList {
            for (i in 0 until minOf(torrents.length(), MAX_ITEMS)) {
                val torrent = torrents.optJSONObject(i) ?: continue
                val hash = scalarField(torrent, "hash")
                    ?.trim()?.takeIf { it.isNotBlank() }?.lowercase()
                if (hash.isNullOrBlank()) continue
                val quality = scalarField(torrent, "quality").orEmpty()
                val type = scalarField(torrent, "type").orEmpty()
                val label = listOf(baseLabel, quality, type)
                    .map { it.trim() }
                    .filter { it.isNotBlank() }
                    .joinToString(" ")
                val sizeBytes = torrent.optTolerantLong("size_bytes", 0L).takeIf { it > 0L }
                val hit = TorrentSearchHit(
                    title = label,
                    detailUrl = null,
                    magnetUri = null,
                    infoHash = hash,
                    seeders = torrent.optTolerantInt("seeds", -1).takeIf { it >= 0 },
                    leechers = torrent.optTolerantInt("peers", -1).takeIf { it >= 0 },
                    sizeBytes = sizeBytes,
                    sizeLabel = scalarField(torrent, "size")
                        ?: sizeBytes?.let { Util.formatBytes(it) },
                )
                hit.toFileLink("YTS")?.let { add(it) }
            }
        }
    }

    private fun fallbackDetail(item: MediaItem): MediaDetail = MediaDetail(
        item = item,
        synopsis = item.overview,
        backdrop = item.backdrop ?: item.poster,
        files = emptyList(),
    )

    private fun movieRefOf(movie: JSONObject): String? {
        val numericId = movie.optTolerantInt("id", 0)
        if (numericId > 0) return numericId.toString()
        // movie_details.json only accepts movie_id/imdb_id (see buildDetailsUrl):
        // an imdb_code still resolves there, but a slug sent as movie_id does
        // not, so prefer the IMDb code and keep the slug only as a last resort.
        return scalarField(movie, "imdb_code")
            ?: scalarField(movie, "slug")
    }

    private fun movieArray(json: String): org.json.JSONArray? = runCatching {
        val root = JSONObject(json)
        root.optJSONObject("data")?.optJSONArray("movies")
    }.getOrNull()

    private fun detailMovie(json: String): JSONObject? = runCatching {
        JSONObject(json).optJSONObject("data")?.optJSONObject("movie")
    }.getOrNull()

    private fun scalarField(obj: JSONObject, key: String): String? =
        obj.optString(key).takeIf { it.isNotBlank() && it != "null" }

    private fun stringArrayField(obj: JSONObject, key: String): List<String> {
        val arr = obj.optJSONArray(key) ?: return emptyList()
        return (0 until minOf(arr.length(), MAX_ITEMS)).mapNotNull { i ->
            arr.optString(i).takeIf { it.isNotBlank() && it != "null" }
        }
    }

    // URLEncoder is form-encoding (space='+'); query values here join a
    // query string built by hand, so keep spaces as %20 for consistency
    // with the other sources.
    private fun encode(value: String): String =
        URLEncoder.encode(value, "UTF-8").replace("+", "%20")
}
