package com.dwip.flux.data

import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.Locale

object CinemetaSource {
    private const val CATALOG_BASE = "https://cinemeta-catalogs.strem.io"
    private const val META_BASE = "https://v3-cinemeta.strem.io"

    // Hoisted: compiling this per catalog entry dominated parse time on
    // large catalogs. The length guard keeps a megabyte-long id string
    // out of the matcher entirely (real tt-ids are far shorter).
    private val TT_ID_REGEX = Regex("^tt\\d+$")
    private const val MAX_CATALOG_ITEMS = 1000
    private const val MAX_LIST_ITEMS = 1000
    private const val MAX_EPISODES = 10_000

    suspend fun trendingMovies(): List<MediaItem> =
        fetchCatalog("$CATALOG_BASE/top/catalog/movie/top.json", MediaKind.MOVIE)

    suspend fun trendingSeries(): List<MediaItem> =
        fetchCatalog("$CATALOG_BASE/top/catalog/series/top.json", MediaKind.SERIES)

    suspend fun topRatedMovies(): List<MediaItem> =
        fetchCatalog("$CATALOG_BASE/imdbRating/catalog/movie/imdbRating.json", MediaKind.MOVIE)

    suspend fun topRatedSeries(): List<MediaItem> =
        fetchCatalog("$CATALOG_BASE/imdbRating/catalog/series/imdbRating.json", MediaKind.SERIES)

    suspend fun search(query: String): List<MediaItem> {
        // A blank query would fetch `search=.json`, which catalog servers may
        // answer with the full top catalog masquerading as search results.
        if (query.isBlank()) return emptyList()
        // URLEncoder is form-encoding (space='+'); this is a path segment, so use %20.
        val q = URLEncoder.encode(query.trim(), "UTF-8").replace("+", "%20")
        val movies = runCatching {
            fetchCatalog("$META_BASE/catalog/movie/top/search=$q.json", MediaKind.MOVIE)
        }.getOrDefault(emptyList())
        val series = runCatching {
            fetchCatalog("$META_BASE/catalog/series/top/search=$q.json", MediaKind.SERIES)
        }.getOrDefault(emptyList())
        return interleave(movies, series)
            .distinctBy { "${it.id}|${it.kind.name}|${it.title}" }
    }

    /** Meta endpoint type: kind wins, then a series-ish rawType (persisted
     *  items may carry kind=UNKNOWN with rawType="series"/"tv"/"anime"). */
    internal fun metaTypeFor(item: MediaItem): String {
        val raw = item.rawType?.trim()?.lowercase(Locale.US)
        return if (item.kind == MediaKind.SERIES || raw == "series" || raw == "tv" || raw == "anime") {
            "series"
        } else {
            "movie"
        }
    }

    suspend fun detail(item: MediaItem): MediaDetail {
        val imdbId = item.imdbId?.takeIf { it.isNotBlank() } ?: item.id
        val type = metaTypeFor(item)
        val encodedId = URLEncoder.encode(imdbId, "UTF-8").replace("+", "%20")
        // Transport failures fall back like non-2xx/blank bodies do, instead
        // of throwing out of a metadata lookup callers expect to degrade.
        val page = runCatching { Http.get("$META_BASE/meta/$type/$encodedId.json", acceptJson = true) }.getOrNull()
        if (page == null || page.code !in 200..299 || page.body.isBlank()) {
            return MediaDetail(item = item, synopsis = item.overview, backdrop = item.backdrop ?: item.poster, files = emptyList())
        }
        return parseMetaJson(page.body, item)
    }

    private suspend fun fetchCatalog(url: String, defaultKind: MediaKind): List<MediaItem> {
        val page = runCatching { Http.get(url, acceptJson = true) }.getOrNull() ?: return emptyList()
        if (page.code !in 200..299 || page.body.isBlank()) return emptyList()
        return parseCatalogJson(page.body, defaultKind)
    }

    /** Absolute http(s) URL only; "httpfoo.jpg" is not one. */
    private fun httpUrlOrNull(raw: String?): String? =
        raw?.trim()?.takeIf {
            (it.startsWith("https://") || it.startsWith("http://")) &&
                it.none { c -> c.isWhitespace() || c.isISOControl() }
        }

    private fun catalogYear(releaseInfo: String?): String? {
        val clean = releaseInfo?.trim()?.takeIf { it.isNotBlank() && it != "null" } ?: return null
        val year = Util.yearOf(clean)
            ?: clean.take(4).takeIf { it.length == 4 && it.all(Char::isDigit) }
        return year?.takeIf { it.toIntOrNull()?.let { value -> value in 1888..2100 } == true }
    }

    internal fun parseCatalogJson(rawJson: String, defaultKind: MediaKind): List<MediaItem> {
        val out = mutableListOf<MediaItem>()
        // Exact-row dedupe (id+kind+name): repeated pages/rows collapse,
        // while distinct entries sharing an id are preserved.
        val seen = HashSet<String>()
        runCatching {
            val metas = JSONObject(rawJson).optJSONArray("metas") ?: return@runCatching
            for (i in 0 until minOf(metas.length(), MAX_CATALOG_ITEMS)) {
                val m = metas.optJSONObject(i) ?: continue
                val imdb = m.optString("imdb_id").takeIf { it.isNotBlank() && it != "null" }
                    ?: m.optString("id").takeIf { it.isNotBlank() && it != "null" } ?: continue
                val name = m.optString("name").takeIf { it.isNotBlank() && it != "null" } ?: continue
                val typeStr = m.optString("type").takeIf { it != "null" } ?: ""
                val kind = when {
                    typeStr.equals("series", true) -> MediaKind.SERIES
                    typeStr.equals("movie", true) -> MediaKind.MOVIE
                    else -> defaultKind
                }
                if (!seen.add("$imdb|${kind.name}|$name")) continue
                val releaseInfo = m.optString("releaseInfo").takeIf { it.isNotBlank() && it != "null" }
                val year = catalogYear(releaseInfo)
                val isTtId = imdb.length <= 12 && TT_ID_REGEX.matches(imdb)
                val poster = httpUrlOrNull(m.optString("poster"))
                    ?: if (isTtId) "https://images.metahub.space/poster/medium/$imdb/img" else null
                val backdrop = httpUrlOrNull(m.optString("background"))
                    ?: if (isTtId) "https://images.metahub.space/background/medium/$imdb/img" else null
                val logo = httpUrlOrNull(m.optString("logo"))
                    ?: if (isTtId) "https://images.metahub.space/logo/medium/$imdb/img" else null
                val rating = m.optString("imdbRating").takeIf { it.isNotBlank() && it != "null" }
                val genres = m.optJSONArray("genres")?.toStringList()
                    ?: m.optJSONArray("genre")?.toStringList()
                    ?: emptyList()
                val overview = m.optString("description").takeIf { it.isNotBlank() && it != "null" }

                out += MediaItem(
                    id = imdb,
                    title = name,
                    poster = poster,
                    source = SourceId.CINEMETA,
                    year = year,
                    kind = kind,
                    backdrop = backdrop,
                    logo = logo,
                    rating = rating,
                    genres = genres,
                    overview = overview,
                    // Only genuine tt-ids are imdbIds; "tmdb:27205"/kitsu ids stay in id only.
                    imdbId = imdb.takeIf { isTtId },
                )
            }
        }
        return out
    }

    internal fun parseMetaJson(rawJson: String, fallback: MediaItem): MediaDetail {
        // A 200 captive-portal/truncated body must fall back, not throw JSONException.
        val root = runCatching { JSONObject(rawJson) }.getOrNull() ?: return MediaDetail(
            item = fallback,
            synopsis = fallback.overview,
            backdrop = fallback.backdrop ?: fallback.poster,
            files = emptyList(),
        )
        val m = root.optJSONObject("meta") ?: return MediaDetail(
            item = fallback,
            synopsis = fallback.overview,
            backdrop = fallback.backdrop ?: fallback.poster,
            files = emptyList(),
        )

        val rawId = m.optString("id").takeIf { it.isNotBlank() && it != "null" } ?: fallback.id
        val imdb = m.optString("imdb_id").takeIf { it.startsWith("tt") }
            ?: rawId.takeIf { it.startsWith("tt") }
            ?: fallback.imdbId
        val name = m.optString("name").takeIf { it.isNotBlank() && it != "null" } ?: fallback.title
        val rawType = m.optString("type").takeIf { it.isNotBlank() && it != "null" } ?: fallback.rawType ?: "movie"
        val kind = if (rawType.equals("series", true) || rawType.equals("anime", true) || rawType.equals("tv", true)) {
            MediaKind.SERIES
        } else {
            MediaKind.MOVIE
        }
        val releaseInfo = m.optString("releaseInfo").takeIf { it.isNotBlank() && it != "null" }
        val year = Util.yearOf(releaseInfo.orEmpty()) ?: fallback.year
        val poster = httpUrlOrNull(m.optString("poster")) ?: fallback.poster
        val backdrop = httpUrlOrNull(m.optString("background"))
            ?: imdb?.let { "https://images.metahub.space/background/medium/$it/img" }
            ?: fallback.backdrop
        val logo = httpUrlOrNull(m.optString("logo"))
            ?: imdb?.let { "https://images.metahub.space/logo/medium/$it/img" }
            ?: fallback.logo
        val rating = m.optString("imdbRating").takeIf { it.isNotBlank() && it != "null" } ?: fallback.rating
        val runtime = m.optString("runtime").takeIf { it.isNotBlank() && it != "null" }
        val genres = m.optJSONArray("genres")?.toStringList()?.takeIf { it.isNotEmpty() }
            ?: m.optJSONArray("genre")?.toStringList()?.takeIf { it.isNotEmpty() }
            ?: fallback.genres
        val cast = m.optJSONArray("cast")?.toStringList() ?: emptyList()
        val extraCast = m.optJSONObject("app_extras")?.optJSONArray("cast")?.let { arr ->
            (0 until minOf(arr.length(), MAX_LIST_ITEMS)).mapNotNull { idx ->
                val obj = arr.optJSONObject(idx) ?: return@mapNotNull null
                val cName = obj.optString("name").takeIf { it.isNotBlank() && it != "null" } ?: return@mapNotNull null
                val role = obj.optString("character").takeIf { it.isNotBlank() && it != "null" }
                val photo = httpUrlOrNull(obj.optString("photo"))
                CastMember(name = cName, role = role, photo = photo)
            }
        } ?: cast.map { CastMember(name = it) }
        val directors = m.optJSONArray("director")?.toStringList() ?: emptyList()
        val writers = m.optJSONArray("writer")?.toStringList() ?: emptyList()
        val ageRating = m.optString("ageRating").takeIf { it.isNotBlank() && it != "null" }
        val awards = m.optString("awards").takeIf { it.isNotBlank() && it != "null" }
        val country = m.optString("country").takeIf { it.isNotBlank() && it != "null" }
        val status = m.optString("status").takeIf { it.isNotBlank() && it != "null" }
        val language = m.optString("language").takeIf { it.isNotBlank() && it != "null" }
        val moviedbId = m.optString("moviedb_id").takeIf { it.isNotBlank() && it != "null" && it != "0" }
            ?: rawId.removePrefix("tmdb:").takeIf { rawId.startsWith("tmdb:") }
        val synopsis = m.optString("description").takeIf { it.isNotBlank() && it != "null" } ?: fallback.overview

        val trailerList = buildList {
            // HashSet dedupe: `none {}` inside the loop made this O(n^2)
            // on a meta payload carrying a huge trailers array.
            val seenYtIds = HashSet<String>()
            val tStreams = m.optJSONArray("trailerStreams")
            if (tStreams != null) {
                for (i in 0 until minOf(tStreams.length(), MAX_LIST_ITEMS)) {
                    val obj = tStreams.optJSONObject(i) ?: continue
                    val yt = obj.optString("ytId").takeIf { it.isNotBlank() && it != "null" } ?: continue
                    if (!seenYtIds.add(yt)) continue
                    val tTitle = obj.optString("title").takeIf { it.isNotBlank() && it != "null" } ?: "Trailer"
                    add(TrailerItem(ytId = yt, title = tTitle))
                }
            }
            val rawTrailers = m.optJSONArray("trailers")
            if (rawTrailers != null) {
                for (i in 0 until minOf(rawTrailers.length(), MAX_LIST_ITEMS)) {
                    val obj = rawTrailers.optJSONObject(i) ?: continue
                    val yt = obj.optString("source").takeIf { it.isNotBlank() && it != "null" } ?: continue
                    if (seenYtIds.add(yt)) {
                        val tTitle = obj.optString("type").takeIf { it.isNotBlank() && it != "null" } ?: "Official Trailer"
                        add(TrailerItem(ytId = yt, title = tTitle))
                    }
                }
            }
        }
        val trailer = trailerList.firstOrNull()?.ytId ?: fallback.trailerYtId

        val episodes = mutableListOf<EpisodeItem>()
        val seenEpisodes = HashSet<Pair<Int, Int>>()
        val videos = m.optJSONArray("videos")
        if (videos != null) {
            for (i in 0 until minOf(videos.length(), MAX_EPISODES)) {
                val v = videos.optJSONObject(i) ?: continue
                val season = v.optTolerantInt("season", 1)
                // `episode` missing/zero falls back to `number` (live
                // Cinemeta carries both; addons often carry only one).
                val episodePrimary = v.optTolerantInt("episode", -1)
                val episode = if (episodePrimary > 0) episodePrimary else v.optTolerantInt("number", -1)
                // Season 0 specials are kept; implausible numbering drops.
                if (season !in 0..999 || episode !in 1..100_000) continue
                if (!seenEpisodes.add(season to episode)) continue
                val epId = v.optString("id").takeIf { it.isNotBlank() && it != "null" }
                    ?: "${imdb ?: rawId}:$season:$episode"
                val epTitle = v.optString("title").takeIf { it.isNotBlank() && it != "null" }
                    ?: v.optString("name").takeIf { it.isNotBlank() && it != "null" }
                    ?: "Episode $episode"
                val epOverview = v.optString("overview").takeIf { it.isNotBlank() && it != "null" }
                    ?: v.optString("description").takeIf { it.isNotBlank() && it != "null" }
                val epThumb = httpUrlOrNull(v.optString("thumbnail"))
                // Valid calendar dates only; take(10) alone emitted garbage
                // like "2010-13-45" / bare years into the episode subline.
                val released = TmdbSource.validIsoDateOrNull(
                    v.optString("released").takeIf { it.isNotBlank() && it != "null" },
                )
                episodes += EpisodeItem(
                    id = epId,
                    season = season,
                    episode = episode,
                    title = epTitle,
                    overview = epOverview,
                    thumbnail = epThumb,
                    released = released,
                )
            }
        }

        val enrichedItem = fallback.copy(
            id = rawId,
            title = name,
            poster = poster,
            year = year,
            kind = kind,
            backdrop = backdrop,
            logo = logo,
            rating = rating,
            genres = genres,
            overview = synopsis,
            imdbId = imdb,
            rawType = rawType,
            trailerYtId = trailer,
        )

        return MediaDetail(
            item = enrichedItem,
            synopsis = synopsis,
            backdrop = backdrop,
            files = emptyList(),
            runtime = runtime,
            cast = (if (cast.isNotEmpty()) cast else extraCast.map { it.name })
                .distinctBy { it.lowercase(Locale.US) },
            castMembers = extraCast,
            directors = directors,
            writers = writers,
            ageRating = ageRating,
            awards = awards,
            country = country,
            moviedbId = moviedbId,
            status = status,
            language = language,
            releaseInfo = releaseInfo,
            trailers = trailerList,
            episodes = episodes.sortedWith(compareBy<EpisodeItem> { it.season }.thenBy { it.episode }),
        )
    }

    // String elements only: optString() on a JSONObject element returns its
    // JSON text, which used to surface as garbage genre/cast/director names
    // ("{\"name\":\"Action\"}") from addons that object-encode these lists.
    private fun JSONArray.toStringList(): List<String> =
        (0 until minOf(length(), MAX_LIST_ITEMS)).mapNotNull { i ->
            (opt(i) as? String)?.takeIf { s -> s.isNotBlank() && s != "null" }
        }.distinctBy { it.lowercase(Locale.US) }

    /**
     * Tolerant numeric read (Android org.json optInt does not coerce numeric
     * strings), so a string-typed season/episode groups correctly instead of
     * collapsing to the defaults on-device.
     */
    private fun JSONObject.optTolerantInt(key: String, defaultValue: Int = 0): Int {
        val raw = opt(key) ?: return defaultValue
        if (raw === JSONObject.NULL) return defaultValue
        val text = raw.toString().trim()
        text.toIntOrNull()?.let { return it }
        // Integral doubles coerce ("2.0"); fractions must not truncate to a
        // wrong season/episode and huge values must not saturate to MAX.
        val value = text.toDoubleOrNull() ?: return defaultValue
        return if (value.isFinite() && value % 1.0 == 0.0 &&
            value >= Int.MIN_VALUE.toDouble() && value <= Int.MAX_VALUE.toDouble()
        ) {
            value.toInt()
        } else {
            defaultValue
        }
    }

    private fun interleave(a: List<MediaItem>, b: List<MediaItem>): List<MediaItem> {
        val out = mutableListOf<MediaItem>()
        val max = maxOf(a.size, b.size)
        for (i in 0 until max) {
            if (i < a.size) out += a[i]
            if (i < b.size) out += b[i]
        }
        return out
    }
}
