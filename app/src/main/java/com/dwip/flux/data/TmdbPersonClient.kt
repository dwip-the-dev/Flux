package com.dwip.flux.data

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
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

    suspend fun fetchEpisodeOrMovieCast(
        moviedbId: String?,
        kind: MediaKind,
        season: Int?,
        episode: Int?,
        tmdbApiKey: String,
    ): List<CastMember> {
        val id = moviedbId?.trim()?.takeIf { it.isNotBlank() } ?: return emptyList()
        val key = tmdbApiKey.trim()
        if (key.isBlank()) return emptyList()
        val url = when {
            kind == MediaKind.SERIES && season != null && episode != null ->
                "$TMDB_API/tv/$id/season/$season/episode/$episode/credits?api_key=${URLEncoder.encode(key, "UTF-8")}"
            kind == MediaKind.SERIES ->
                "$TMDB_API/tv/$id/aggregate_credits?api_key=${URLEncoder.encode(key, "UTF-8")}"
            else ->
                "$TMDB_API/movie/$id/credits?api_key=${URLEncoder.encode(key, "UTF-8")}"
        }
        val res = Http.request(url)
        if (res.code !in 200..299 || res.body.isBlank()) return emptyList()
        return parseTmdbCreditsCast(res.body)
    }

    internal fun parseTmdbCreditsCast(rawJson: String): List<CastMember> {
        val obj = runCatching { JSONObject(rawJson) }.getOrNull() ?: return emptyList()
        val arr = obj.optJSONArray("cast") ?: JSONArray()
        val out = mutableListOf<CastMember>()
        for (i in 0 until arr.length()) {
            val c = arr.optJSONObject(i) ?: continue
            val name = c.optString("name").takeIf { it.isNotBlank() } ?: continue
            val role = c.optString("character").takeIf { it.isNotBlank() }
                ?: c.optJSONArray("roles")?.optJSONObject(0)?.optString("character")?.takeIf { it.isNotBlank() }
            val profilePath = c.optString("profile_path").takeIf { it.startsWith("/") }
            out += CastMember(
                name = name,
                role = role,
                photo = profilePath?.let { "$TMDB_IMG_PROFILE$it" },
            )
        }
        if (out.size < 12) {
            val crew = obj.optJSONArray("crew")
            if (crew != null) {
                for (i in 0 until crew.length()) {
                    val cr = crew.optJSONObject(i) ?: continue
                    val job = cr.optString("job")
                    if (!job.equals("Director", true) && !job.equals("Writer", true) && !job.equals("Creator", true)) continue
                    val name = cr.optString("name").takeIf { it.isNotBlank() } ?: continue
                    if (out.any { it.name.equals(name, true) }) continue
                    val profilePath = cr.optString("profile_path").takeIf { it.startsWith("/") }
                    out += CastMember(
                        name = name,
                        role = job,
                        photo = profilePath?.let { "$TMDB_IMG_PROFILE$it" },
                    )
                }
            }
        }
        return out.distinctBy { it.name.lowercase() }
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
            val tmdbRes = runCatching { fetchFromTmdbApi(cleanName, key) }.getOrNull()
            if (tmdbRes != null) {
                val crossMatched = enrichAcrossAddons(cleanName, tmdbRes, addons)
                return@coroutineScope crossMatched
            }
        }

        // 2. Zero-key parallel enrichment: Wikipedia summary + TVMaze person/credits + Addon/Cinemeta search
        val wikiJob = async { runCatching { fetchWikipediaSummary(cleanName) }.getOrNull() }
        val tvMazeJob = async { runCatching { fetchTvMazePerson(cleanName) }.getOrNull() }
        val addonSearchJob = async { runCatching { searchMediaAcrossAddons(cleanName, addons) }.getOrDefault(emptyList()) }

        val wiki = wikiJob.await()
        val tvm = tvMazeJob.await()
        val addonItems = addonSearchJob.await()

        val combinedCredits = buildList {
            if (tvm != null) addAll(tvm.credits)
            addonItems.forEach { mi ->
                if (none { it.mediaItem.id == mi.id || it.mediaItem.title.equals(mi.title, true) }) {
                    val yr = mi.year ?: ""
                    add(PersonCreditItem(mediaItem = mi, releaseDate = yr, popularity = if (mi.rating != null) 50.0 else 10.0))
                }
            }
        }

        val popular = combinedCredits.sortedByDescending { it.popularity }.take(20)
        val latest = combinedCredits.sortedByDescending { it.releaseDate ?: it.mediaItem.year.orEmpty() }.take(20)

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
            allCreditsCount = combinedCredits.size,
        )
    }

    private suspend fun fetchFromTmdbApi(name: String, apiKey: String): PersonDetail? {
        val encodedName = URLEncoder.encode(name, "UTF-8")
        val encodedKey = URLEncoder.encode(apiKey, "UTF-8")
        val searchRes = Http.request("$TMDB_API/search/person?api_key=$encodedKey&query=$encodedName")
        if (searchRes.code !in 200..299) return null
        val firstId = JSONObject(searchRes.body).optJSONArray("results")?.optJSONObject(0)?.optInt("id", -1)?.takeIf { it > 0 }
            ?: return null

        val personRes = Http.request("$TMDB_API/person/$firstId?api_key=$encodedKey&append_to_response=combined_credits,external_ids")
        if (personRes.code !in 200..299) return null
        return parseTmdbPersonJson(personRes.body)
    }

    internal fun parseTmdbPersonJson(rawJson: String): PersonDetail? {
        val o = runCatching { JSONObject(rawJson) }.getOrNull() ?: return null
        val name = o.optString("name").takeIf { it.isNotBlank() } ?: return null
        val birthday = o.optString("birthday").takeIf { it.isNotBlank() && it != "null" }
        val deathday = o.optString("deathday").takeIf { it.isNotBlank() && it != "null" }
        val birthdayLine = formatTmdbBirthday(birthday, deathday)
        val birthPlace = o.optString("place_of_birth").takeIf { it.isNotBlank() && it != "null" }
        val dept = o.optString("known_for_department").takeIf { it.isNotBlank() && it != "null" }
        val bio = o.optString("biography").takeIf { it.isNotBlank() && it != "null" }
        val profilePath = o.optString("profile_path").takeIf { it.startsWith("/") }

        val cc = o.optJSONObject("combined_credits")
        val castArr = cc?.optJSONArray("cast") ?: JSONArray()
        val crewArr = cc?.optJSONArray("crew") ?: JSONArray()
        val allCredits = mutableListOf<PersonCreditItem>()

        fun addCreditsFrom(arr: JSONArray, isCrew: Boolean) {
            for (i in 0 until arr.length()) {
                val c = arr.optJSONObject(i) ?: continue
                val tmdbMediaId = c.optInt("id", -1).takeIf { it > 0 } ?: continue
                val mediaType = c.optString("media_type", "movie")
                val isTv = mediaType == "tv"
                val title = (if (isTv) c.optString("name") else c.optString("title")).takeIf { it.isNotBlank() } ?: continue
                val date = (if (isTv) c.optString("first_air_date") else c.optString("release_date")).takeIf { it.isNotBlank() && it != "null" }
                val year = date?.take(4)
                val poster = c.optString("poster_path").takeIf { it.startsWith("/") }?.let { "$TMDB_IMG_POSTER$it" }
                val backdrop = c.optString("backdrop_path").takeIf { it.startsWith("/") }?.let { "https://image.tmdb.org/t/p/w780$it" }
                val pop = c.optDouble("popularity", 0.0)
                val role = if (isCrew) c.optString("job").takeIf { it.isNotBlank() } else c.optString("character").takeIf { it.isNotBlank() }
                val vote = c.optDouble("vote_average", 0.0).takeIf { it > 0.0 }?.let { String.format(Locale.US, "%.1f", it) }

                val mi = MediaItem(
                    id = "tmdb:$tmdbMediaId",
                    title = title,
                    poster = poster,
                    source = SourceId.ADDON,
                    year = year,
                    kind = if (isTv) MediaKind.SERIES else MediaKind.MOVIE,
                    backdrop = backdrop ?: poster,
                    rating = vote,
                    overview = c.optString("overview").takeIf { it.isNotBlank() && it != "null" },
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
        val deduped = allCredits.distinctBy { "${it.mediaItem.kind}_${it.mediaItem.title.lowercase()}_${it.mediaItem.year}" }
        val popular = deduped.sortedByDescending { it.popularity }.take(24)
        val latest = deduped.sortedByDescending { it.releaseDate ?: "0000-00-00" }.take(24)

        return PersonDetail(
            tmdbId = o.optInt("id", -1).takeIf { it > 0 },
            name = name,
            photo = profilePath?.let { "$TMDB_IMG_PROFILE$it" },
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
        if (birthday.isNullOrBlank()) return null
        return runCatching {
            val bDate = LocalDate.parse(birthday.take(10))
            val endDate = if (!deathday.isNullOrBlank()) LocalDate.parse(deathday.take(10)) else LocalDate.now()
            val age = Period.between(bDate, endDate).years.coerceAtLeast(0)
            val formatted = bDate.format(DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.US))
            if (!deathday.isNullOrBlank()) {
                "Born $formatted (died age $age)"
            } else {
                "Born $formatted (age $age)"
            }
        }.getOrNull() ?: "Born $birthday"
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
        (addonTasks.awaitAll().flatten() + cmJob.await()).distinctBy { it.title.lowercase() to it.year }
    }

    private data class WikiSummary(val extract: String?, val photo: String?, val description: String?, val shortSubtitle: String?)

    private suspend fun fetchWikipediaSummary(name: String): WikiSummary? {
        val slug = URLEncoder.encode(name.replace(' ', '_'), "UTF-8").replace("+", "%20")
        val res = Http.request("https://en.wikipedia.org/api/rest_v1/page/summary/$slug")
        if (res.code !in 200..299 || res.body.isBlank()) return null
        val o = JSONObject(res.body)
        if (o.optString("type").equals("disambiguation", true)) return null
        return WikiSummary(
            extract = o.optString("extract").takeIf { it.isNotBlank() },
            photo = o.optJSONObject("thumbnail")?.optString("source")?.takeIf { it.startsWith("http") },
            description = o.optString("description").takeIf { it.isNotBlank() },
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
        val arr = JSONArray(search.body)
        if (arr.length() == 0) return null
        val person = arr.optJSONObject(0)?.optJSONObject("person") ?: return null
        val pid = person.optInt("id", -1).takeIf { it > 0 } ?: return null
        val photo = person.optJSONObject("image")?.optString("original")?.takeIf { it.startsWith("http") }
            ?: person.optJSONObject("image")?.optString("medium")?.takeIf { it.startsWith("http") }
        val bday = person.optString("birthday").takeIf { it.isNotBlank() && it != "null" }
        val country = person.optJSONObject("country")?.optString("name")?.takeIf { it.isNotBlank() }

        val creditsRes = Http.request("https://api.tvmaze.com/people/$pid/castcredits?embed=show")
        val credits = mutableListOf<PersonCreditItem>()
        if (creditsRes.code in 200..299 && creditsRes.body.isNotBlank()) {
            val cArr = JSONArray(creditsRes.body)
            for (i in 0 until cArr.length()) {
                val show = cArr.optJSONObject(i)?.optJSONObject("_embedded")?.optJSONObject("show") ?: continue
                val sName = show.optString("name").takeIf { it.isNotBlank() } ?: continue
                val imdb = show.optJSONObject("externals")?.optString("imdb")?.takeIf { it.startsWith("tt") } ?: continue
                val premiered = show.optString("premiered").takeIf { it.isNotBlank() && it != "null" }
                val img = show.optJSONObject("image")?.optString("medium")?.takeIf { it.startsWith("http") }
                    ?: "https://images.metahub.space/poster/medium/$imdb/img"
                val rating = show.optJSONObject("rating")?.optDouble("average", 0.0) ?: 0.0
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
            birthdayLine = formatTmdbBirthday(bday, person.optString("deathday").takeIf { it != "null" }),
            country = country,
            credits = credits,
        )
    }
}
