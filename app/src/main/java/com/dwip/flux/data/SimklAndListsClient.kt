package com.dwip.flux.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLDecoder
import java.net.URLEncoder

data class SimklPinCode(
    val userCode: String,
    val verificationUrl: String,
    val expiresInSec: Int,
    val intervalSec: Int,
)

/**
 * Two-way Simkl library sync + unified custom list importer supporting Trakt, Simkl, and Letterboxd
 * lists mapped straight into dynamic Home rows.
 */
object SimklAndListsClient {

    private const val SIMKL_BASE = "https://api.simkl.com"

    /** Custom-scheme redirect registered for the Simkl OAuth (authorization-code) flow. */
    const val SIMKL_REDIRECT_URI = "flux://simkl-auth"

    /** Simkl OAuth token endpoint used to exchange an authorization code for an access token. */
    const val TOKEN_ENDPOINT = "https://api.simkl.com/oauth/token"

    /** Upper bound for an accepted redirect `code` (real Simkl codes are far shorter). */
    internal const val MAX_REDIRECT_CODE_LENGTH = 512

    /**
     * Bounds server-supplied PIN lifetimes. Callers derive their poll deadline
     * and delay directly from these values, so junk (<=0, or Int.MAX_VALUE
     * seconds) must not end the poll instantly or hang it ~forever. Simkl
     * issues ~900s PINs.
     */
    internal fun clampPinExpiresInSec(raw: Int): Int = raw.coerceIn(30, 3_600)

    internal fun clampPollIntervalSec(raw: Int): Int = raw.coerceIn(3, 60)

    private fun encQuery(value: String): String =
        URLEncoder.encode(value, "UTF-8").replace("+", "%20")

    private fun simklHeaders(clientId: String, accessToken: String? = null): Map<String, String> = buildMap {
        put("Content-Type", "application/json")
        put("simkl-api-key", clientId.trim())
        if (!accessToken.isNullOrBlank()) {
            put("Authorization", "Bearer ${accessToken.trim()}")
        }
    }

    suspend fun requestPinCode(clientId: String): Result<SimklPinCode> = runCatching {
        val cid = clientId.trim().takeIf { it.isNotBlank() } ?: error("Enter Simkl Client ID first.")
        val res = Http.request(
            url = "$SIMKL_BASE/oauth/pin?client_id=${URLEncoder.encode(cid, "UTF-8")}",
            headers = simklHeaders(cid),
        )
        if (res.code !in 200..299) error("Simkl PIN error (HTTP ${res.code})")
        val obj = JSONObject(res.body)
        val userCode = obj.optString("user_code").takeIf { it.isNotBlank() } ?: error("Missing Simkl user_code")
        SimklPinCode(
            userCode = userCode,
            verificationUrl = obj.optString("verification_url", "https://simkl.com/pin"),
            expiresInSec = clampPinExpiresInSec(obj.optTolerantInt("expires_in", 900)),
            intervalSec = clampPollIntervalSec(obj.optTolerantInt("interval", 5)),
        )
    }

    suspend fun pollPinToken(clientId: String, userCode: String): String? = runCatching {
        val cid = clientId.trim()
        if (cid.isBlank() || userCode.isBlank()) return null
        val res = Http.request(
            url = "$SIMKL_BASE/oauth/pin/${URLEncoder.encode(userCode, "UTF-8")}?client_id=${URLEncoder.encode(cid, "UTF-8")}",
            headers = simklHeaders(cid),
        )
        if (res.code !in 200..299) return null
        val obj = JSONObject(res.body)
        if (obj.optString("result") == "OK") {
            obj.optString("access_token").takeIf { it.isNotBlank() }
        } else {
            null
        }
    }.getOrElse { err ->
        // Cancellation must propagate: runCatching would otherwise report a
        // cancelled poll as a plain "still pending" null.
        if (err is CancellationException) throw err
        null
    }

    /**
     * Builds the Simkl OAuth authorize URL for the authorization-code flow.
     *
     * The caller opens this URL (custom tab / browser) and intercepts the redirect back to
     * [SIMKL_REDIRECT_URI], then passes the redirect URL to [parseRedirectCode]. Values are
     * form-encoded via [URLEncoder] with `+` rewritten to `%20` (see [encQuery]).
     */
    fun buildAuthorizeUrl(clientId: String): String =
        "https://simkl.com/oauth/authorize/?client_id=${encQuery(clientId.trim())}" +
            "&redirect_uri=${encQuery(SIMKL_REDIRECT_URI)}&response_type=code"

    /**
     * Extracts the `code` query parameter from an OAuth redirect URL, falling back to the
     * fragment (`#code=...`) when the query carries no code. Blank/missing codes yield null.
     * Handles e.g. `flux://simkl-auth?code=ABC`, `https://simkl.com/...?code=ABC&state=x`
     * and `#code=ABC`. Values are URL-decoded (`%20` -> space, `+` -> space).
     */
    fun parseRedirectCode(url: String?): String? {
        val raw = url?.trim().takeIf { !it.isNullOrEmpty() } ?: return null

        fun codeFrom(params: String?): String? {
            if (params.isNullOrEmpty()) return null
            for (part in params.split('&')) {
                val eq = part.indexOf('=')
                if (eq <= 0) continue
                if (part.substring(0, eq) != "code") continue
                val encoded = part.substring(eq + 1)
                val decoded = runCatching { URLDecoder.decode(encoded, "UTF-8") }.getOrElse { encoded }
                val trimmed = decoded.trim()
                // OAuth codes are short opaque strings; reject absurd values
                // (hostile redirect URLs can carry megabytes of "code").
                if (trimmed.isNotEmpty() && trimmed.length <= MAX_REDIRECT_CODE_LENGTH) return trimmed
            }
            return null
        }

        val query = raw.substringAfter('?', missingDelimiterValue = "").substringBefore('#')
        codeFrom(query)?.let { return it }
        val fragment = raw.substringAfter('#', missingDelimiterValue = "")
        codeFrom(fragment)?.let { return it }
        // Tolerate a bare "code=..." param string with neither '?' nor '#'.
        return if ('?' !in raw && '#' !in raw) codeFrom(raw) else null
    }

    /**
     * Builds the JSON body for exchanging an authorization code at [TOKEN_ENDPOINT].
     *
     * Mirrors this file's existing POST style: a `JSONObject` body (see e.g. [markWatched])
     * sent with [simklHeaders], which sets `Content-Type: application/json`. Note [pollPinToken]
     * itself is a GET with no body; the JSON-body convention here follows the file's POST calls.
     * `client_secret` is included only when non-blank (public-client apps may omit it).
     */
    fun exchangeCodePayload(clientId: String, clientSecret: String, code: String): String {
        val obj = JSONObject()
            .put("grant_type", "authorization_code")
            .put("code", code.trim())
            .put("client_id", clientId.trim())
            .put("redirect_uri", SIMKL_REDIRECT_URI)
        clientSecret.trim().takeIf { it.isNotBlank() }?.let { obj.put("client_secret", it) }
        return obj.toString()
    }

    /** Returns the trimmed `access_token` from a Simkl token response, else null (incl. malformed). */
    fun parseTokenResponse(json: String?): String? {
        val raw = json?.trim().takeIf { !it.isNullOrEmpty() } ?: return null
        return runCatching {
            JSONObject(raw).optString("access_token").trim().takeIf { it.isNotBlank() }
        }.getOrNull()
    }

    suspend fun fetchLibrarySnapshot(clientId: String, accessToken: String): Result<TraktSyncSnapshot> = runCatching {
        val cid = clientId.trim()
        val tok = accessToken.trim()
        if (cid.isBlank() || tok.isBlank()) error("Missing Simkl Client ID or Access Token")
        val headers = simklHeaders(cid, tok)

        coroutineScope {
            val moviesCompleted = async {
                Http.request("$SIMKL_BASE/sync/all-items/movies/completed?extended=full", headers = headers)
            }
            val showsAll = async {
                Http.request("$SIMKL_BASE/sync/all-items/shows/?extended=full", headers = headers)
            }
            val watchlistMovies = async {
                Http.request("$SIMKL_BASE/sync/all-items/movies/plantowatch?extended=full", headers = headers)
            }
            val watchlistShows = async {
                Http.request("$SIMKL_BASE/sync/all-items/shows/plantowatch?extended=full", headers = headers)
            }
            val playbackRes = async {
                Http.request("$SIMKL_BASE/sync/playback", headers = headers)
            }

            val mDone = moviesCompleted.await()
            val sAll = showsAll.await()
            val wlM = watchlistMovies.await()
            val wlS = watchlistShows.await()
            val pb = playbackRes.await()

            // A failed (or blank-body 2xx, e.g. Http's over-cap "") watched
            // fetch must fail the snapshot: otherwise the caller replaces its
            // saved library with empties on a transient 401/503. 404 keeps the
            // legacy "empty library" interpretation. Auxiliary watchlist /
            // playback failures use the same guard as Trakt (401/429/5xx/
            // transport/blank-2xx fail; 404/other 4xx parse as empty).
            fun watchedFailure(code: Int, body: String): Boolean =
                (code !in 200..299 && code != 404) || (code == 200 && body.isBlank())
            if (watchedFailure(mDone.code, mDone.body)) {
                error("Simkl watched movies sync failed (HTTP ${mDone.code}). Please try again.")
            }
            if (watchedFailure(sAll.code, sAll.body)) {
                error("Simkl watched shows sync failed (HTTP ${sAll.code}). Please try again.")
            }
            val auxFailure = listOf(wlM, wlS, pb)
                .firstOrNull { TraktClient.isSyncAuxFailure(it.code, it.body.isBlank()) }
            if (auxFailure != null) {
                error("Simkl sync failed (HTTP ${auxFailure.code}). Please try again.")
            }

            val watchedIds = mutableSetOf<String>()
            val ratings = mutableMapOf<String, Int>()
            if (mDone.code in 200..299) {
                watchedIds += parseSimklCompletedMovies(mDone.body)
                ratings += parseSimklRatings(mDone.body, "movies")
            }
            val watchedEpisodes = if (sAll.code in 200..299) {
                ratings += parseSimklRatings(sAll.body, "shows")
                parseSimklWatchedShows(sAll.body)
            } else {
                emptyMap()
            }
            val watchlist = buildList {
                if (wlM.code in 200..299) addAll(parseSimklListItems(wlM.body, "movies", MediaKind.MOVIE))
                if (wlS.code in 200..299) addAll(parseSimklListItems(wlS.body, "shows", MediaKind.SERIES))
            }.distinctBy { it.id }

            val history = if (pb.code in 200..299) parseSimklPlayback(pb.body) else emptyList()

            TraktSyncSnapshot(
                username = null,
                watchedIds = watchedIds,
                watchedEpisodes = watchedEpisodes,
                ratings = ratings,
                watchlist = watchlist,
                history = history,
            )
        }
    }

    suspend fun markWatched(
        clientId: String,
        accessToken: String,
        item: MediaItem,
        season: Int? = null,
        episode: Int? = null,
        watched: Boolean = true,
    ): Boolean = runCatching {
        val cid = clientId.trim()
        val tok = accessToken.trim()
        val imdb = item.imdbId ?: item.id.takeIf { it.startsWith("tt") } ?: return false
        if (cid.isBlank() || tok.isBlank()) return false
        val root = JSONObject()
        if (season != null && episode != null) {
            val epArr = JSONArray().put(JSONObject().put("number", episode))
            val sArr = JSONArray().put(JSONObject().put("number", season).put("episodes", epArr))
            val showObj = JSONObject().put("ids", JSONObject().put("imdb", imdb)).put("seasons", sArr)
            root.put("shows", JSONArray().put(showObj))
        } else {
            val key = if (item.kind == MediaKind.SERIES) "shows" else "movies"
            root.put(key, JSONArray().put(JSONObject().put("ids", JSONObject().put("imdb", imdb))))
        }
        val endpoint = if (watched) "$SIMKL_BASE/sync/history" else "$SIMKL_BASE/sync/history/remove"
        val res = Http.request(endpoint, method = "POST", headers = simklHeaders(cid, tok), body = root.toString())
        res.code in 200..299
    }.getOrElse { err ->
        // Cancellation must propagate, not masquerade as a failed write.
        if (err is CancellationException) throw err
        false
    }

    suspend fun setWatchlist(
        clientId: String,
        accessToken: String,
        item: MediaItem,
        inWatchlist: Boolean,
    ): Boolean = runCatching {
        val cid = clientId.trim()
        val tok = accessToken.trim()
        val imdb = item.imdbId ?: item.id.takeIf { it.startsWith("tt") } ?: return false
        if (cid.isBlank() || tok.isBlank()) return false
        val key = if (item.kind == MediaKind.SERIES) "shows" else "movies"
        val payload = JSONObject().put(
            key,
            JSONArray().put(
                JSONObject()
                    .put("ids", JSONObject().put("imdb", imdb))
                    .apply { if (inWatchlist) put("to", "plantowatch") },
            ),
        ).toString()
        val endpoint = if (inWatchlist) "$SIMKL_BASE/sync/add-to-list" else "$SIMKL_BASE/sync/remove-from-list"
        val res = Http.request(endpoint, method = "POST", headers = simklHeaders(cid, tok), body = payload)
        res.code in 200..299
    }.getOrElse { err ->
        // Cancellation must propagate, not masquerade as a failed write.
        if (err is CancellationException) throw err
        false
    }

    suspend fun rateItem(
        clientId: String,
        accessToken: String,
        item: MediaItem,
        rating1To10: Int,
    ): Boolean = runCatching {
        val cid = clientId.trim()
        val tok = accessToken.trim()
        val imdb = item.imdbId ?: item.id.takeIf { it.startsWith("tt") } ?: return false
        if (cid.isBlank() || tok.isBlank()) return false
        val key = if (item.kind == MediaKind.SERIES) "shows" else "movies"
        val payload = JSONObject().put(
            key,
            JSONArray().put(
                JSONObject()
                    .put("rating", rating1To10.coerceIn(1, 10))
                    .put("ids", JSONObject().put("imdb", imdb)),
            ),
        ).toString()
        val res = Http.request("$SIMKL_BASE/sync/ratings", method = "POST", headers = simklHeaders(cid, tok), body = payload)
        res.code in 200..299
    }.getOrElse { err ->
        // Cancellation must propagate, not masquerade as a failed write.
        if (err is CancellationException) throw err
        false
    }

    suspend fun scrobblePlayback(
        clientId: String,
        accessToken: String,
        item: MediaItem,
        progressPct: Float,
        action: String,
        season: Int? = null,
        episode: Int? = null,
    ): Boolean = runCatching {
        val cid = clientId.trim()
        val tok = accessToken.trim()
        val imdb = item.imdbId ?: item.id.takeIf { it.startsWith("tt") } ?: return false
        if (cid.isBlank() || tok.isBlank()) return false
        val root = JSONObject().put("progress", progressPct.coerceIn(0f, 100f).toDouble())
        if (season != null && episode != null) {
            root.put("show", JSONObject().put("ids", JSONObject().put("imdb", imdb)))
            root.put("episode", JSONObject().put("season", season).put("number", episode))
        } else {
            root.put("movie", JSONObject().put("ids", JSONObject().put("imdb", imdb)))
        }
        val act = action.lowercase().let { if (it in setOf("start", "pause", "stop")) it else "pause" }
        val res = Http.request("$SIMKL_BASE/scrobble/$act", method = "POST", headers = simklHeaders(cid, tok), body = root.toString())
        res.code in 200..299
    }.getOrElse { err ->
        // Cancellation must propagate, not masquerade as a failed write.
        if (err is CancellationException) throw err
        false
    }

    // -------------------------------------------------------------------------
    // Custom Lists Importer -> Home Rows (Trakt / Simkl / Letterboxd)
    // -------------------------------------------------------------------------

    suspend fun fetchCustomListItems(
        config: CustomListConfig,
        traktClientId: String,
        traktToken: String,
        simklClientId: String,
        simklToken: String,
    ): Result<List<MediaItem>> = when (config.provider) {
        CustomListProvider.TRAKT -> fetchTraktCustomList(config.urlOrSlug, traktClientId, traktToken)
        CustomListProvider.SIMKL -> fetchSimklCustomList(config.urlOrSlug, simklClientId, simklToken)
        CustomListProvider.LETTERBOXD -> fetchLetterboxdCustomList(config.urlOrSlug)
    }

    private suspend fun fetchTraktCustomList(
        urlOrSlug: String,
        clientId: String,
        accessToken: String,
    ): Result<List<MediaItem>> = runCatching {
        val cid = clientId.trim().ifBlank { error("Connect Trakt or set Trakt Client ID in Settings first.") }
        val raw = urlOrSlug.trim().removeSuffix("/")
        val clean = raw.substringBefore('#').substringBefore('?')
        val endpoint = when {
            clean.equals("watchlist", true) -> "https://api.trakt.tv/users/me/watchlist"
            clean.contains("trakt.tv/users/", true) -> {
                val idx = clean.indexOf("trakt.tv/", ignoreCase = true)
                val trailer = "trakt.tv/".length
                val path = clean.substring(idx + trailer).trimStart('/')
                "https://api.trakt.tv/$path/items"
            }
            clean.contains("/lists/", true) -> "https://api.trakt.tv/${clean.trimStart('/')}/items"
            clean.startsWith("trending/shows", true) -> "https://api.trakt.tv/shows/trending?limit=25"
            clean.startsWith("trending", true) -> "https://api.trakt.tv/movies/trending?limit=25"
            else -> "https://api.trakt.tv/users/me/lists/${clean.trimStart('/')}/items"
        }
        val headers = buildMap {
            put("trakt-api-version", "2")
            put("trakt-api-key", cid)
            put("Content-Type", "application/json")
            if (accessToken.isNotBlank()) put("Authorization", "Bearer ${accessToken.trim()}")
        }
        val res = Http.request(endpoint, headers = headers)
        if (res.code !in 200..299) error("Trakt list failed (HTTP ${res.code})")
        val parsed = TraktClient.parseWatchlistJson(res.body)
        if (parsed.isNotEmpty()) parsed else parseTraktWrappedMediaList(res.body)
    }

    internal fun parseTraktWrappedMediaList(raw: String): List<MediaItem> {
        val arr = runCatching { JSONArray(raw) }.getOrNull() ?: return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            val obj = arr.optJSONObject(i) ?: return@mapNotNull null
            val isShow = obj.has("show")
            val m = obj.optJSONObject(if (isShow) "show" else "movie") ?: return@mapNotNull null
            val imdb = m.optJSONObject("ids")?.optString("imdb")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val title = m.optString("title").takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val year = m.optTolerantInt("year", 0).takeIf { it > 1900 }?.toString()
            MediaItem(
                id = imdb,
                title = title,
                poster = "https://images.metahub.space/poster/medium/$imdb/img",
                source = SourceId.CINEMETA,
                year = year,
                kind = if (isShow) MediaKind.SERIES else MediaKind.MOVIE,
                backdrop = "https://images.metahub.space/background/medium/$imdb/img",
                logo = "https://images.metahub.space/logo/medium/$imdb/img",
                imdbId = imdb,
            )
        }
    }

    private suspend fun fetchSimklCustomList(
        urlOrSlug: String,
        clientId: String,
        accessToken: String,
    ): Result<List<MediaItem>> = runCatching {
        val cid = clientId.trim().ifBlank { error("Set Simkl Client ID in Settings first.") }
        val tok = accessToken.trim().ifBlank { error("Connect Simkl account in Settings first.") }
        val clean = urlOrSlug.trim().lowercase()
        val headers = simklHeaders(cid, tok)
        val kind = when {
            "show" in clean || "series" in clean || "tv" in clean -> "shows"
            else -> "movies"
        }
        val status = when {
            "watching" in clean -> "watching"
            "completed" in clean || "watched" in clean -> "completed"
            "hold" in clean -> "hold"
            else -> "plantowatch"
        }
        val res = Http.request("$SIMKL_BASE/sync/all-items/$kind/$status?extended=full", headers = headers)
        if (res.code !in 200..299) error("Simkl list failed (HTTP ${res.code})")
        parseSimklListItems(res.body, kind, if (kind == "shows") MediaKind.SERIES else MediaKind.MOVIE)
    }

    private suspend fun fetchLetterboxdCustomList(urlOrSlug: String): Result<List<MediaItem>> = runCatching {
        val raw = urlOrSlug.trim()
        val url = when {
            raw.startsWith("http", ignoreCase = true) -> raw
            raw.contains("/") -> "https://letterboxd.com/${raw.trimStart('/')}"
            else -> "https://letterboxd.com/$raw/rss/"
        }
        var doc = Http.get(url).body
        val looksBlocked = doc.isBlank() || doc.contains("Just a moment...", ignoreCase = true) ||
            doc.contains("cf-browser-verification", ignoreCase = true)
        if (looksBlocked) {
            doc = ImdbWebFetcher.fetchUrlHtml(url).orEmpty()
        }
        val stubs = if (doc.contains("<rss", ignoreCase = true) || doc.contains("<letterboxd:filmTitle>")) {
            parseLetterboxdRss(doc)
        } else {
            parseLetterboxdHtml(doc)
        }.take(24)

        if (stubs.isEmpty()) error("No films found in Letterboxd list (check public URL or RSS).")

        val sem = Semaphore(4)
        coroutineScope {
            stubs.map { stub ->
                async {
                    sem.withPermit {
                        resolveStubViaCinemeta(stub.title, stub.year)
                    }
                }
            }.mapNotNull { it.await() }
        }.distinctBy { it.id }
    }

    private suspend fun resolveStubViaCinemeta(title: String, year: String?): MediaItem? = runCatching {
        val candidates = CinemetaSource.search(title)
        candidates.firstOrNull { c ->
            year == null || c.year == year
        } ?: candidates.firstOrNull()
    }.getOrElse { err ->
        if (err is CancellationException) throw err
        null
    }

    internal data class FilmStub(val title: String, val year: String?)

    internal fun parseLetterboxdRss(rssXml: String): List<FilmStub> {
        val out = mutableListOf<FilmStub>()
        val itemRx = Regex("(?s)<item>(.*?)</item>")
        val titleRx = Regex("(?s)<letterboxd:filmTitle>(.*?)</letterboxd:filmTitle>")
        val yearRx = Regex("(?s)<letterboxd:filmYear>(\\d{4})</letterboxd:filmYear>")
        for (m in itemRx.findAll(rssXml)) {
            val block = m.groupValues[1]
            val title = titleRx.find(block)?.groupValues?.get(1)?.trim() ?: continue
            val year = yearRx.find(block)?.groupValues?.get(1)
            out += FilmStub(decodeXmlEntities(title), year)
        }
        return out.distinctBy { "${it.title}|${it.year}" }
    }

    internal fun parseLetterboxdHtml(html: String): List<FilmStub> {
        val out = mutableListOf<FilmStub>()
        val rx = Regex("""(?:data-film-name|alt)=["']([^"']{2,100})["']""")
        for (m in rx.findAll(html)) {
            val raw = decodeXmlEntities(m.groupValues[1]).trim()
            if (raw.equals("Letterboxd", true) || raw.contains("avatar", true) || raw.contains("Poster", true)) continue
            val yr = Util.yearOf(raw)
            val clean = raw.replace(Regex("\\s*\\((19|20)\\d{2}\\)\\s*$"), "").trim()
            if (clean.isNotBlank()) out += FilmStub(clean, yr)
        }
        return out.distinctBy { "${it.title}|${it.year}" }
    }

    private fun decodeXmlEntities(s: String): String = s
        .replace("&amp;", "&")
        .replace("&apos;", "'")
        .replace("&#039;", "'")
        .replace("&quot;", "\"")
        .replace("&lt;", "<")
        .replace("&gt;", ">")

    // -------------------------------------------------------------------------
    // Simkl JSON parsers (tested in unit tests)
    // -------------------------------------------------------------------------

    internal fun parseSimklCompletedMovies(raw: String): Set<String> {
        val set = mutableSetOf<String>()
        runCatching {
            val arr = JSONObject(raw).optJSONArray("movies") ?: return@runCatching
            for (i in 0 until arr.length()) {
                val imdb = arr.optJSONObject(i)?.optJSONObject("movie")?.optJSONObject("ids")?.optString("imdb")
                if (!imdb.isNullOrBlank()) set += imdb
            }
        }
        return set
    }

    internal fun parseSimklWatchedShows(raw: String): Map<String, Set<String>> {
        val map = mutableMapOf<String, MutableSet<String>>()
        runCatching {
            val arr = JSONObject(raw).optJSONArray("shows") ?: return@runCatching
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val showImdb = obj.optJSONObject("show")?.optJSONObject("ids")?.optString("imdb")?.takeIf { it.isNotBlank() } ?: continue
                val seasons = obj.optJSONArray("seasons") ?: continue
                val eps = map.getOrPut(showImdb) { mutableSetOf() }
                for (sIdx in 0 until seasons.length()) {
                    val sObj = seasons.optJSONObject(sIdx) ?: continue
                    val sNum = sObj.optTolerantInt("number", -1)
                    if (sNum <= 0) continue
                    val eArr = sObj.optJSONArray("episodes") ?: continue
                    for (eIdx in 0 until eArr.length()) {
                        val eNum = eArr.optJSONObject(eIdx)?.optTolerantInt("number", -1) ?: -1
                        if (eNum > 0) eps += TraktClient.formatEpisodeKey(sNum, eNum)
                    }
                }
            }
        }
        return map.mapValues { it.value.toSet() }
    }

    internal fun parseSimklRatings(raw: String, arrayKey: String): Map<String, Int> {
        val map = mutableMapOf<String, Int>()
        val mediaKey = if (arrayKey == "shows") "show" else "movie"
        runCatching {
            val arr = JSONObject(raw).optJSONArray(arrayKey) ?: return@runCatching
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val rating = obj.optTolerantInt("user_rating", 0)
                if (rating !in 1..10) continue
                val imdb = obj.optJSONObject(mediaKey)?.optJSONObject("ids")?.optString("imdb")?.takeIf { it.isNotBlank() } ?: continue
                map[imdb] = rating
            }
        }
        return map
    }

    internal fun parseSimklListItems(raw: String, arrayKey: String, kind: MediaKind): List<MediaItem> {
        val out = mutableListOf<MediaItem>()
        val mediaKey = if (arrayKey == "shows") "show" else "movie"
        runCatching {
            val arr = JSONObject(raw).optJSONArray(arrayKey) ?: return@runCatching
            for (i in 0 until arr.length()) {
                val m = arr.optJSONObject(i)?.optJSONObject(mediaKey) ?: continue
                val imdb = m.optJSONObject("ids")?.optString("imdb")?.takeIf { it.isNotBlank() } ?: continue
                val title = m.optString("title").takeIf { it.isNotBlank() } ?: continue
                val year = m.optTolerantInt("year", 0).takeIf { it > 1900 }?.toString()
                out += MediaItem(
                    id = imdb,
                    title = title,
                    poster = "https://images.metahub.space/poster/medium/$imdb/img",
                    source = SourceId.CINEMETA,
                    year = year,
                    kind = kind,
                    backdrop = "https://images.metahub.space/background/medium/$imdb/img",
                    logo = "https://images.metahub.space/logo/medium/$imdb/img",
                    imdbId = imdb,
                )
            }
        }
        return out
    }

    internal fun parseSimklPlayback(raw: String): List<HistoryEntry> {
        val out = mutableListOf<HistoryEntry>()
        runCatching {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val type = obj.optString("type")
                val progressPct = obj.optTolerantDouble("progress", 0.0).toFloat()
                val isEp = type == "episode"
                val mediaObj = obj.optJSONObject(if (isEp) "show" else "movie") ?: continue
                val imdb = mediaObj.optJSONObject("ids")?.optString("imdb")?.takeIf { it.isNotBlank() } ?: continue
                val title = mediaObj.optString("title").takeIf { it.isNotBlank() } ?: continue
                val year = mediaObj.optTolerantInt("year", 0).takeIf { it > 1900 }?.toString()
                val epObj = if (isEp) obj.optJSONObject("episode") else null
                val sNum = epObj?.optTolerantInt("season", 0)?.takeIf { it > 0 }
                val eNum = epObj?.optTolerantInt("number", 0)?.takeIf { it > 0 }
                val epLabel = if (sNum != null && eNum != null) "S${sNum} E${eNum}" else null
                val durMs = if (isEp) 45 * 60_000L else 110 * 60_000L
                val posMs = ((progressPct / 100f) * durMs).toLong().coerceAtLeast(10_000L)
                out += HistoryEntry(
                    item = MediaItem(
                        id = imdb,
                        title = title,
                        poster = "https://images.metahub.space/poster/medium/$imdb/img",
                        source = SourceId.CINEMETA,
                        year = year,
                        kind = if (isEp) MediaKind.SERIES else MediaKind.MOVIE,
                        backdrop = "https://images.metahub.space/background/medium/$imdb/img",
                        logo = "https://images.metahub.space/logo/medium/$imdb/img",
                        imdbId = imdb,
                    ),
                    positionMs = posMs,
                    durationMs = durMs,
                    updatedAt = System.currentTimeMillis() - i * 1000L,
                    episodeLabel = epLabel,
                    isNextUp = false,
                    season = sNum,
                    episode = eNum,
                )
            }
        }
        return out
    }
}
