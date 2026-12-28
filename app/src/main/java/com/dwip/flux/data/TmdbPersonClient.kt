package com.dwip.flux.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.TimeoutCancellationException
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.time.LocalDate
import java.time.Period
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Queries TMDB person details & filmography (and episode/movie credits when [tmdbApiKey] is set),
 * with an out-of-the-box zero-key fallback combining Wikipedia summary, TVMaze people/credits, and
 * installed Stremio addon search so tapping any cast portrait always opens a rich Actor page.
 */
object TmdbPersonClient {

    private const val TMDB_API = "https://api.themoviedb.org/3"
    private const val TMDB_IMG_PROFILE = "https://image.tmdb.org/t/p/w500"
    private const val TMDB_IMG_POSTER = "https://image.tmdb.org/t/p/w500"
    private const val MAX_LIST_ITEMS = 1000

    // Same credential shapes as TmdbSource: a v4 JWT read token must travel
    // as a Bearer header and never in the URL (this client used to send any
    // key as `api_key=...`, which both leaked JWTs into request URLs and
    // made every call here fail for JWT-configured installs).
    internal fun creditsUrl(
        moviedbId: String,
        kind: MediaKind,
        season: Int?,
        episode: Int?,
        key: String,
    ): String {
        val base = when {
            kind == MediaKind.SERIES && season != null && season >= 0 && episode != null && episode > 0 ->
                "$TMDB_API/tv/$moviedbId/season/$season/episode/$episode/credits"
            kind == MediaKind.SERIES ->
                "$TMDB_API/tv/$moviedbId/aggregate_credits"
            else ->
                "$TMDB_API/movie/$moviedbId/credits"
        }
        return withTmdbKey(base, key)
    }

    internal fun personSearchUrl(name: String, key: String): String =
        withTmdbKey("$TMDB_API/search/person?query=${URLEncoder.encode(name, "UTF-8")}", key)

    internal fun personDetailUrl(personId: Int, key: String): String =
        withTmdbKey("$TMDB_API/person/$personId?append_to_response=combined_credits,external_ids", key)

    private fun withTmdbKey(url: String, key: String): String {
        val query = TmdbSource.authQuery(key)
        if (query.isBlank()) return url
        return if (url.contains('?')) "$url&$query" else "$url?$query"
    }

    /** One TMDB GET; honours a sane Retry-After on 429 with a single retry. */
    private suspend fun tmdbRequest(url: String, key: String): Http.ApiResponse? {
        var retried = false
        while (true) {
            val res = try {
                Http.request(url, headers = TmdbSource.authHeaders(key))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                return null
            }
            if (res.code == 429 && !retried) {
                val waitSeconds = TmdbSource.parseRetryAfterSeconds(res.headers)
                if (waitSeconds != null) {
                    retried = true
                    if (waitSeconds > 0) delay(waitSeconds * 1000L)
                    continue
                }
            }
            return res
        }
    }

    private fun JSONObject.optCleanString(name: String): String? =
        optString(name).trim().takeIf { it.isNotBlank() && it != "null" }

    private fun JSONObject.optTolerantInt(key: String, defaultValue: Int = 0): Int {
        val raw = opt(key) ?: return defaultValue
        if (raw === JSONObject.NULL) return defaultValue
        val text = raw.toString().trim()
        text.toIntOrNull()?.let { return it }
        val value = text.toDoubleOrNull() ?: return defaultValue
        return if (value.isFinite() && value % 1.0 == 0.0 &&
            value >= Int.MIN_VALUE.toDouble() && value <= Int.MAX_VALUE.toDouble()
        ) {
            value.toInt()
        } else {
            defaultValue
        }
    }

    private fun JSONObject.optTolerantDouble(key: String, defaultValue: Double = 0.0): Double {
        val raw = opt(key) ?: return defaultValue
        if (raw === JSONObject.NULL) return defaultValue
        return raw.toString().trim().toDoubleOrNull()?.takeIf { it.isFinite() } ?: defaultValue
    }

    /** TMDB image path (`/...`) expanded against [base]; anything else is not. */
    private fun tmdbImage(path: String?, base: String): String? {
        val clean = path?.trim()?.takeIf { it.isNotBlank() && it != "null" } ?: return null
        if (clean.length > 8192) return null
        if (clean.any { it.isWhitespace() || it.isISOControl() || it == '\\' || it == '?' || it == '#' }) return null
        if (!clean.startsWith("/") || clean.startsWith("//")) return null
        if (clean.contains("/../") || clean.endsWith("/..")) return null
        return "$base$clean"
    }

    /** Real calendar date in a plausible birth-year window, else null. */
    private fun validBirthDateOrNull(raw: String?): String? {
        val clean = raw?.trim()?.take(10) ?: return null
        val parts = clean.split("-")
        if (parts.size != 3 || parts.any { it.isEmpty() || !it.all(Char::isDigit) }) return null
        if (parts[0].length != 4 || parts[1].length != 2 || parts[2].length != 2) return null
        val year = parts[0].toIntOrNull()?.takeIf { it in 1800..2100 } ?: return null
        val month = parts[1].toIntOrNull() ?: return null
        val day = parts[2].toIntOrNull() ?: return null
        return runCatching {
            LocalDate.of(year, month, day)
            clean
        }.getOrNull()
    }

    /** Absolute http(s) URL only; "httpfoo.jpg" is not one. */
    private fun httpUrlOrNull(raw: String?): String? =
        raw?.trim()?.takeIf {
            (it.startsWith("https://") || it.startsWith("http://")) &&
                it.none { c -> c.isWhitespace() || c.isISOControl() }
        }

    suspend fun fetchEpisodeOrMovieCast(
        moviedbId: String?,
        kind: MediaKind,
        season: Int?,
        episode: Int?,
        tmdbApiKey: String,
    ): List<CastMember> {
        // TMDB ids are numeric; refuse anything else instead of splicing an
        // arbitrary addon-supplied string into the request path.
        val id = moviedbId?.trim()?.removePrefix("tmdb:")?.substringBefore(":")?.trim()
            ?.takeIf { it.isNotEmpty() && it.all(Char::isDigit) } ?: return emptyList()
        val key = tmdbApiKey.trim()
        if (key.isBlank()) return emptyList()
        val url = creditsUrl(id, kind, season, episode, key)
        // Cast enrichment must never fail the whole detail load: transport
        // errors degrade to empty (tmdbRequest already swallows throws).
        val res = tmdbRequest(url, key) ?: return emptyList()
        if (res.code !in 200..299 || res.body.isBlank()) return emptyList()
        return parseTmdbCreditsCast(res.body)
    }

    internal fun parseTmdbCreditsCast(rawJson: String): List<CastMember> {
        val obj = runCatching { JSONObject(rawJson) }.getOrNull() ?: return emptyList()
        val arr = obj.optJSONArray("cast") ?: JSONArray()
        val out = mutableListOf<CastMember>()
        for (i in 0 until minOf(arr.length(), MAX_LIST_ITEMS)) {
            val c = arr.optJSONObject(i) ?: continue
            // optString alone let the literal "null" through as a cast name.
            val name = c.optCleanString("name") ?: continue
            val role = c.optCleanString("character")
                ?: c.optJSONArray("roles")?.optJSONObject(0)?.optCleanString("character")
            out += CastMember(
                name = name,
                role = role,
                photo = tmdbImage(c.optCleanString("profile_path"), TMDB_IMG_PROFILE),
            )
        }
        if (out.size < 12) {
            val crew = obj.optJSONArray("crew")
            if (crew != null) {
                for (i in 0 until minOf(crew.length(), MAX_LIST_ITEMS)) {
                    val cr = crew.optJSONObject(i) ?: continue
                    val job = cr.optCleanString("job") ?: continue
                    if (!job.equals("Director", true) && !job.equals("Writer", true) && !job.equals("Creator", true)) continue
                    val name = cr.optCleanString("name") ?: continue
                    if (out.any { it.name.equals(name, ignoreCase = true) }) continue
                    out += CastMember(
                        name = name,
                        role = job,
                        photo = tmdbImage(cr.optCleanString("profile_path"), TMDB_IMG_PROFILE),
                    )
                }
            }
        }
        return out.distinctBy { it.name.lowercase(Locale.US) }
    }

    /**
     * Bounds a blocking OkHttp-backed suspend call. [Http.request] executes
     * blocking OkHttp calls inside Dispatchers.IO, so a plain withTimeout
     * around it cannot cancel until the socket finishes; running it in a
     * detached job and abandoning the result on timeout keeps the actor page
     * responsive (and prevents one slow source from discarding credits that
     * already loaded from another).
     */
    private suspend fun <T> boundedFetch(timeoutMs: Long, block: suspend () -> T): T? {
        val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        val job = scope.async {
            try { block() } catch (e: CancellationException) { throw e }
        }
        return try {
            withTimeout(timeoutMs) { job.await() }
        } catch (e: TimeoutCancellationException) {
            job.cancel()
            scope.cancel()
            null
        } catch (e: CancellationException) {
            job.cancel()
            scope.cancel()
            throw e
        }
    }

    suspend fun fetchPersonDetail(
        name: String,
        fallbackPhoto: String? = null,
        knownForHint: String? = null,
        tmdbApiKey: String = "",
        addons: List<StremioAddonConfig> = emptyList(),
    ): PersonDetail = coroutineScope {
        val cleanName = name.trim()
        val key = tmdbApiKey.trim()

        // 1. Official TMDB API v3 if key configured
        if (key.isNotBlank()) {
            val tmdbRes = boundedFetch(8_000L) { fetchFromTmdbApi(cleanName, key) }
            if (tmdbRes != null) {
                // Preserve the tapped cast portrait when TMDB has no profile
                // photo so the enriched page never loses the image the
                // instant page already showed.
                val withPhoto = if (tmdbRes.photo.isNullOrBlank()) {
                    tmdbRes.copy(photo = fallbackPhoto)
                } else tmdbRes
                // Cross-addon search used to await EVERY addon here, which
                // kept the person page on a spinner for 10-15s. The actor
                // bio/photo/filmography from TMDB is already complete; cap
                // the optional addon cross-match so the page appears fast.
                val crossMatched = boundedFetch(3_000L) {
                    enrichAcrossAddons(cleanName, withPhoto, addons)
                } ?: withPhoto
                return@coroutineScope crossMatched
            }
        }

        // 2. Zero-key parallel enrichment: Wikipedia summary + TVMaze person/credits + Addon/Cinemeta search
        // Every source is capped: Http.request has a 120s total timeout, so a
        // slow Wikipedia/TVMaze response alone kept the page spinning for tens
        // of seconds. Missing sources degrade to the tapped cast member's data.
        val wikiJob = async {
            boundedFetch(4_000L) { fetchWikipediaSummary(cleanName) }
        }
        val tvMazeJob = async {
            boundedFetch(4_000L) { fetchTvMazePerson(cleanName) }
        }
        val wikidataJob = async {
            boundedFetch(6_000L) { fetchWikidataPerson(cleanName) }
        }
        val addonSearchJob = async {
            boundedFetch(4_000L) { searchMediaAcrossAddons(cleanName, addons) } ?: emptyList()
        }

        val wiki = wikiJob.await()
        val tvm = tvMazeJob.await()
        val wikidataCredits = wikidataJob.await().orEmpty()
        val addonItems = addonSearchJob.await()

        val combinedCredits = buildList {
            if (tvm != null) addAll(tvm.credits)
            addAll(wikidataCredits)
            addonItems.forEach { mi ->
                if (none { it.mediaItem.id == mi.id || it.mediaItem.title.equals(mi.title, true) }) {
                    val yr = mi.year ?: ""
                    add(PersonCreditItem(mediaItem = mi, releaseDate = yr, popularity = if (mi.rating != null) 50.0 else 10.0))
                }
            }
        }

        val dedupedCredits = combinedCredits.distinctBy {
            val mi = it.mediaItem
            (mi.imdbId ?: mi.id).lowercase(Locale.US) + "|" + mi.kind.name
        }
        val popular = dedupedCredits.sortedByDescending { it.popularity }.take(24)
        val latest = dedupedCredits.sortedByDescending { it.releaseDate ?: it.mediaItem.year.orEmpty() }.take(24)

        PersonDetail(
            name = cleanName,
            photo = fallbackPhoto ?: wiki?.photo ?: tvm?.photo,
            birthdayLine = tvm?.birthdayLine ?: wiki?.shortSubtitle,
            birthPlace = tvm?.country ?: wiki?.description,
            knownFor = knownForHint?.let { if (it.startsWith("Known for", true)) it else "Known for: Acting ($it)" }
                ?: "Known for: Acting / Filmography",
            biography = wiki?.extract,
            popularCredits = popular,
            latestCredits = latest,
            allCreditsCount = dedupedCredits.size,
        )
    }

    private suspend fun fetchFromTmdbApi(name: String, apiKey: String): PersonDetail? {
        val searchRes = tmdbRequest(personSearchUrl(name, apiKey), apiKey) ?: return null
        if (searchRes.code !in 200..299) return null
        val personId = pickTmdbPersonId(searchRes.body, name) ?: return null

        val personRes = tmdbRequest(personDetailUrl(personId, apiKey), apiKey) ?: return null
        if (personRes.code !in 200..299) return null
        return parseTmdbPersonJson(personRes.body)
    }

    /**
     * Id of the search hit whose name exactly matches [requestedName]
     * (case-insensitive), else the first hit's id. Taking results[0]
     * blindly attributes a same-named popular person's bio/filmography to
     * the tapped cast member whenever relevance ranks them first.
     */
    internal fun pickTmdbPersonId(rawJson: String, requestedName: String): Int? {
        val obj = runCatching { JSONObject(rawJson) }.getOrNull() ?: return null
        val results = obj.optJSONArray("results") ?: return null
        var firstId: Int? = null
        for (i in 0 until minOf(results.length(), MAX_LIST_ITEMS)) {
            val r = results.optJSONObject(i) ?: continue
            val id = r.optTolerantInt("id", -1).takeIf { it > 0 } ?: continue
            if (firstId == null) firstId = id
            val candidate = r.optCleanString("name") ?: continue
            if (candidate.equals(requestedName.trim(), ignoreCase = true)) return id
        }
        return firstId
    }

    internal fun parseTmdbPersonJson(rawJson: String): PersonDetail? {
        val o = runCatching { JSONObject(rawJson) }.getOrNull() ?: return null
        // A JSON-null name used to survive as the literal person "null".
        val name = o.optCleanString("name") ?: return null
        val birthday = o.optCleanString("birthday")
        val deathday = o.optCleanString("deathday")
        val birthdayLine = formatTmdbBirthday(birthday, deathday)
        val birthPlace = o.optCleanString("place_of_birth")
        val dept = o.optCleanString("known_for_department")
        val bio = o.optCleanString("biography")
        val photo = tmdbImage(o.optCleanString("profile_path"), TMDB_IMG_PROFILE)

        val cc = o.optJSONObject("combined_credits")
        val castArr = cc?.optJSONArray("cast") ?: JSONArray()
        val crewArr = cc?.optJSONArray("crew") ?: JSONArray()
        val allCredits = mutableListOf<PersonCreditItem>()

        fun addCreditsFrom(arr: JSONArray, isCrew: Boolean) {
            for (i in 0 until minOf(arr.length(), MAX_LIST_ITEMS)) {
                val c = arr.optJSONObject(i) ?: continue
                val tmdbMediaId = c.optTolerantInt("id", -1).takeIf { it > 0 } ?: continue
                val titleField = c.optCleanString("title")
                val nameField = c.optCleanString("name")
                val firstAir = c.optCleanString("first_air_date")
                val release = c.optCleanString("release_date")
                val isTv = when (c.optCleanString("media_type")?.lowercase(Locale.US)) {
                    "tv" -> true
                    "movie" -> false
                    // media_type absent: infer from kind-specific fields.
                    else -> firstAir != null || (titleField == null && nameField != null)
                }
                val title = (if (isTv) nameField ?: titleField else titleField ?: nameField) ?: continue
                // Validated dates only: take(4) on an arbitrary string used
                // to emit garbage years ("15-0", "garb") into the UI.
                val date = TmdbSource.validIsoDateOrNull(if (isTv) firstAir else release)
                    ?: TmdbSource.validIsoDateOrNull(if (isTv) release else firstAir)
                val year = date?.take(4)
                val poster = tmdbImage(c.optCleanString("poster_path"), TMDB_IMG_POSTER)
                val backdrop = tmdbImage(c.optCleanString("backdrop_path"), "https://image.tmdb.org/t/p/w780")
                val pop = c.optTolerantDouble("popularity", 0.0)
                val role = if (isCrew) c.optCleanString("job") else c.optCleanString("character")
                val vote = c.optTolerantDouble("vote_average", 0.0)
                    .takeIf { it.isFinite() && it > 0.0 && it <= 10.0 }
                    ?.let { String.format(Locale.US, "%.1f", it) }

                val mi = MediaItem(
                    id = "tmdb:$tmdbMediaId",
                    title = title,
                    poster = poster,
                    source = SourceId.ADDON,
                    year = year,
                    kind = if (isTv) MediaKind.SERIES else MediaKind.MOVIE,
                    backdrop = backdrop ?: poster,
                    rating = vote,
                    overview = c.optCleanString("overview"),
                    addonName = "TMDB Credits",
                    addonBaseUrl = StremioAddonClient.TMDB_ADDON,
                    rawType = if (isTv) "series" else "movie",
                )
                allCredits += PersonCreditItem(
                    mediaItem = mi,
                    characterOrJob = role,
                    popularity = pop,
                    releaseDate = date,
                )
            }
        }

        addCreditsFrom(castArr, isCrew = false)
        addCreditsFrom(crewArr, isCrew = true)
        // Dedupe by (kind, TMDB id): the old title+year key kept the same
        // film twice when one entry lacked a date, and merged distinct
        // same-title/same-year films into one.
        val deduped = allCredits.distinctBy { "${it.mediaItem.kind.name}:${it.mediaItem.id}" }
        val popular = deduped.sortedByDescending { it.popularity }.take(24)
        val latest = deduped.sortedByDescending { it.releaseDate ?: "0000-00-00" }.take(24)

        return PersonDetail(
            tmdbId = o.optTolerantInt("id", -1).takeIf { it > 0 },
            name = name,
            photo = photo,
            birthdayLine = birthdayLine,
            birthPlace = birthPlace,
            knownFor = dept?.let { "Known for: $it" },
            biography = bio,
            popularCredits = popular,
            latestCredits = latest,
            allCreditsCount = deduped.size,
        )
    }

    internal fun formatTmdbBirthday(birthday: String?, deathday: String?): String? {
        val rawBirthday = birthday?.trim()?.takeIf { it.isNotBlank() && it != "null" } ?: return null
        val validBirthday = validBirthDateOrNull(rawBirthday)
        if (validBirthday == null) {
            // Year-only birthdays ("1970") still display; other garbage
            // ("1970-13-40", "abc") must not surface as a Born line.
            val yearOnly = rawBirthday.takeIf {
                it.length == 4 && it.all(Char::isDigit) &&
                    (it.toIntOrNull()?.let { value -> value in 1800..2100 } == true)
            }
            return yearOnly?.let { "Born $it" }
        }
        val bDate = LocalDate.parse(validBirthday)
        val formatted = bDate.format(DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.US))
        // An invalid deathday used to throw away the whole formatted line;
        // ignore it (and impossible death-before-birth data) instead.
        val validDeath = validBirthDateOrNull(deathday?.trim()?.takeIf { it.isNotBlank() && it != "null" })
        if (!deathday.isNullOrBlank()) {
            if (validDeath == null) return "Born $formatted"
            val endDate = LocalDate.parse(validDeath)
            if (endDate.isBefore(bDate)) return "Born $formatted"
            return "Born $formatted (died age ${Period.between(bDate, endDate).years})"
        }
        val now = LocalDate.now()
        if (bDate.isAfter(now)) return "Born $formatted"
        return "Born $formatted (age ${Period.between(bDate, now).years})"
    }

    private suspend fun enrichAcrossAddons(
        personName: String,
        person: PersonDetail,
        addons: List<StremioAddonConfig>,
    ): PersonDetail {
        val extras = runCatching { searchMediaAcrossAddons(personName, addons) }.getOrDefault(emptyList())
        if (extras.isEmpty()) return person
        val mergedPop = (person.popularCredits + extras.map { PersonCreditItem(it, popularity = 5.0, releaseDate = it.year) })
            .distinctBy { it.mediaItem.title.lowercase() to it.mediaItem.year }
        return person.copy(popularCredits = mergedPop.take(24))
    }

    private suspend fun searchMediaAcrossAddons(
        query: String,
        addons: List<StremioAddonConfig>,
    ): List<MediaItem> = coroutineScope {
        val cmJob = async { runCatching { CinemetaSource.search(query) }.getOrDefault(emptyList()) }
        val addonTasks = addons
            .filter { it.enabled && it.id != "com.linvo.cinemeta" }
            .flatMap { addon ->
                addon.catalogs.filter { it.supportsSearch }.take(1).map { cat ->
                    async {
                        runCatching { StremioAddonClient.fetchCatalog(addon, cat, searchQuery = query) }
                            .getOrDefault(emptyList())
                    }
                }
            }
        (addonTasks.awaitAll().flatten() + cmJob.await()).distinctBy { it.title.lowercase(Locale.US) to it.year }
    }

    private data class WikiSummary(val extract: String?, val photo: String?, val description: String?, val shortSubtitle: String?)

    private suspend fun fetchWikipediaSummary(name: String): WikiSummary? {
        val slug = URLEncoder.encode(name.replace(' ', '_'), "UTF-8").replace("+", "%20")
        val res = Http.request("https://en.wikipedia.org/api/rest_v1/page/summary/$slug")
        if (res.code !in 200..299 || res.body.isBlank()) return null
        val o = JSONObject(res.body)
        if (o.optString("type").equals("disambiguation", true)) return null
        return WikiSummary(
            extract = o.optCleanString("extract"),
            photo = httpUrlOrNull(o.optJSONObject("thumbnail")?.optString("source")),
            description = o.optCleanString("description"),
            shortSubtitle = null,
        )
    }

    private data class TvMazePersonResult(
        val photo: String?,
        val birthdayLine: String?,
        val country: String?,
        val credits: List<PersonCreditItem>,
    )

    private suspend fun fetchTvMazePerson(name: String): TvMazePersonResult? {
        val search = Http.request("https://api.tvmaze.com/search/people?q=${URLEncoder.encode(name, "UTF-8")}")
        if (search.code !in 200..299 || search.body.isBlank()) return null
        val arr = runCatching { JSONArray(search.body) }.getOrNull() ?: return null
        if (arr.length() == 0) return null
        // Prefer an exact (case-insensitive) name match over TVMaze's first hit,
        // which may be a different person with a similar name.
        var person: JSONObject? = null
        for (i in 0 until minOf(arr.length(), 10)) {
            val cand = arr.optJSONObject(i)?.optJSONObject("person") ?: continue
            if (cand.optCleanString("name")?.equals(name.trim(), ignoreCase = true) == true) { person = cand; break }
        }
        if (person == null) person = arr.optJSONObject(0)?.optJSONObject("person")
        if (person == null) return null
        val pid = person.optTolerantInt("id", -1).takeIf { it > 0 } ?: return null
        val photo = httpUrlOrNull(person.optJSONObject("image")?.optString("original"))
            ?: httpUrlOrNull(person.optJSONObject("image")?.optString("medium"))
        val bday = person.optCleanString("birthday")
        val country = person.optJSONObject("country")?.optCleanString("name")

        val creditsRes = Http.request("https://api.tvmaze.com/people/$pid/castcredits?embed=show")
        val credits = mutableListOf<PersonCreditItem>()
        if (creditsRes.code in 200..299 && creditsRes.body.isNotBlank()) {
            val cArr = runCatching { JSONArray(creditsRes.body) }.getOrNull() ?: JSONArray()
            for (i in 0 until cArr.length()) {
                val show = cArr.optJSONObject(i)?.optJSONObject("_embedded")?.optJSONObject("show") ?: continue
                val sName = show.optCleanString("name") ?: continue
                val imdb = show.optJSONObject("externals")?.optCleanString("imdb")?.takeIf { it.startsWith("tt") } ?: continue
                val premiered = TmdbSource.validIsoDateOrNull(show.optCleanString("premiered"))
                val img = httpUrlOrNull(show.optJSONObject("image")?.optString("medium"))
                    ?: "https://images.metahub.space/poster/medium/$imdb/img"
                val rating = show.optJSONObject("rating")?.optTolerantDouble("average", 0.0) ?: 0.0
                val mi = MediaItem(
                    id = imdb,
                    title = sName,
                    poster = img,
                    source = SourceId.CINEMETA,
                    year = premiered?.take(4),
                    kind = MediaKind.SERIES,
                    backdrop = "https://images.metahub.space/background/medium/$imdb/img",
                    rating = if (rating > 0.0) String.format(Locale.US, "%.1f", rating) else null,
                    imdbId = imdb,
                )
                credits += PersonCreditItem(
                    mediaItem = mi,
                    popularity = if (rating > 0.0) rating * 10.0 else 20.0,
                    releaseDate = premiered,
                )
            }
        }
        return TvMazePersonResult(
            photo = photo,
            birthdayLine = formatTmdbBirthday(bday, person.optCleanString("deathday")),
            country = country,
            credits = credits,
        )
    }

    /**
     * Keyless full filmography from Wikidata (movies + TV + streaming films):
     * resolves the actor's Q-id, then pulls every work where they appear as
     * cast/director/writer with an IMDb id, title, date and type. This is what
     * makes the actor page show movies even when no TMDB API key is set
     * (TVMaze alone only returns TV series and drops shows without an IMDb id).
     */
    private const val WIKIDATA_UA =
        "Flux/1.0 (https://github.com/dwip-the-dev/Flux; contact: dwip-the-dev@users.noreply.github.com)"

    private suspend fun fetchWikidataPerson(name: String): List<PersonCreditItem> {
        val searchUrl = "https://www.wikidata.org/w/api.php?action=wbsearchentities" +
            "&search=${URLEncoder.encode(name, "UTF-8")}&language=en&format=json&limit=8"
        val wdHeaders = mapOf("Accept" to "application/json", "User-Agent" to WIKIDATA_UA)
        var searchRes = Http.request(searchUrl, headers = wdHeaders)
        if (searchRes.code == 429) {
            kotlinx.coroutines.delay(1_500L)
            searchRes = Http.request(searchUrl, headers = wdHeaders)
        }
        if (searchRes.code !in 200..299 || searchRes.body.isBlank()) return emptyList()
        val searchObj = runCatching { JSONObject(searchRes.body) }.getOrNull() ?: return emptyList()
        val hits = searchObj.optJSONArray("search") ?: return emptyList()
        var qid: String? = null
        var firstQid: String? = null
        for (i in 0 until minOf(hits.length(), 8)) {
            val hit = hits.optJSONObject(i) ?: continue
            val id = hit.optCleanString("id")?.takeIf { it.startsWith("Q") } ?: continue
            if (firstQid == null) firstQid = id
            if (hit.optCleanString("label")?.equals(name.trim(), ignoreCase = true) == true) {
                qid = id
                break
            }
        }
        val personQid = qid ?: firstQid ?: return emptyList()
        val sparql = """
            SELECT ?work ?workLabel ?imdb ?date ?type WHERE {
              VALUES ?person { wd:$personQid }
              { ?work wdt:P161 ?person . } UNION { ?work wdt:P57 ?person . } UNION { ?work wdt:P58 ?person . }
              OPTIONAL { ?work wdt:P345 ?imdb . }
              OPTIONAL { ?work wdt:P577 ?date . }
              OPTIONAL { ?work wdt:P31 ?type . }
              SERVICE wikibase:label { bd:serviceParam wikibase:language "en,mul". }
            } LIMIT 600
        """.trimIndent()
        val queryUrl = "https://query.wikidata.org/sparql?format=json&query=${URLEncoder.encode(sparql, "UTF-8")}"
        val res = Http.request(
            queryUrl,
            headers = mapOf("Accept" to "application/sparql-results+json", "User-Agent" to WIKIDATA_UA),
        )
        if (res.code == 429) {
            kotlinx.coroutines.delay(1_500L)
            val retry = Http.request(
                queryUrl,
                headers = mapOf("Accept" to "application/sparql-results+json", "User-Agent" to WIKIDATA_UA),
            )
            if (retry.code !in 200..299 || retry.body.isBlank()) return emptyList()
            return parseWikidataCredits(retry.body)
        }
        if (res.code !in 200..299 || res.body.isBlank()) return emptyList()
        return parseWikidataCredits(res.body)
    }

    internal fun parseWikidataCredits(rawJson: String): List<PersonCreditItem> {
        val root = runCatching { JSONObject(rawJson) }.getOrNull() ?: return emptyList()
        val bindings = root.optJSONObject("results")?.optJSONArray("bindings") ?: return emptyList()
        data class Entry(
            val qid: String,
            val imdb: String?,
            val title: String,
            val date: String?,
            val typeQids: MutableSet<String>,
        )
        val byKey = LinkedHashMap<String, Entry>()
        for (i in 0 until minOf(bindings.length(), 2000)) {
            val row = bindings.optJSONObject(i) ?: continue
            fun value(field: String): String? = row.optJSONObject(field)?.optString("value")
                ?.trim()?.takeIf { it.isNotBlank() }
            val workUri = value("work") ?: continue
            val workQid = workUri.substringAfterLast('/').takeIf { it.startsWith("Q") } ?: continue
            val imdb = value("imdb")?.takeIf { it.startsWith("tt") && it.length <= 20 }
            val title = value("workLabel")?.takeIf { !it.startsWith("Q", ignoreCase = true) }
                ?: imdb ?: continue
            val date = TmdbSource.validIsoDateOrNull(value("date")?.take(10))
            val typeQid = value("type")?.substringAfterLast('/')
            val key = imdb ?: "wd:$workQid"
            val existing = byKey[key]
            if (existing == null) {
                byKey[key] = Entry(
                    qid = workQid,
                    imdb = imdb,
                    title = title,
                    date = date,
                    typeQids = mutableSetOf<String>().also { if (typeQid != null) it += typeQid },
                )
            } else {
                if (typeQid != null) existing.typeQids += typeQid
            }
        }
        val tvTypes = setOf("Q5398426", "Q1259759", "Q15416", "Q581714", "Q117467246")
        return byKey.values.mapNotNull { e ->
            val isTv = e.typeQids.any { it in tvTypes }
            val id = e.imdb ?: e.qid
            val poster = e.imdb?.let { "https://images.metahub.space/poster/medium/$it/img" }
            val backdrop = e.imdb?.let { "https://images.metahub.space/background/medium/$it/img" }
            val mi = MediaItem(
                id = id,
                title = e.title,
                poster = poster,
                source = SourceId.CINEMETA,
                year = e.date?.take(4),
                kind = if (isTv) MediaKind.SERIES else MediaKind.MOVIE,
                backdrop = backdrop,
                imdbId = e.imdb,
                addonName = "Wikidata Credits",
            )
            PersonCreditItem(
                mediaItem = mi,
                releaseDate = e.date,
                popularity = if (e.date != null) 35.0 else 20.0,
            )
        }
    }
}
