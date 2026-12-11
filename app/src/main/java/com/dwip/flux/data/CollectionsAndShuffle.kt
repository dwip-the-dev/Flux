package com.dwip.flux.data

import org.json.JSONObject
import java.util.Locale
import kotlin.random.Random

/**
 * One part of a TMDB collection. [posterPath] holds a resolved image URL
 * (relative TMDB paths are expanded against the w500 image CDN), not a raw path.
 */
data class CollectionPart(
    val tmdbId: Int,
    val title: String,
    val year: String?,
    val posterPath: String?,
    val mediaType: String, // "movie" | "tv"
    val overview: String?,
    val rating: Float?,
)

/**
 * A TMDB collection. [posterPath]/[backdropPath] hold resolved image URLs
 * (see [CollectionPart]); [parts] is sorted by year ascending (nulls last), then title.
 */
data class TmdbCollection(
    val id: Int,
    val name: String,
    val posterPath: String?,
    val backdropPath: String?,
    val parts: List<CollectionPart>,
)

/**
 * Pure-logic core for TMDB collections, franchise grouping, and shuffle picks.
 * No Android/network dependencies; parsers never throw on malformed input.
 */
object CollectionsAndShuffle {

    private const val TMDB_IMAGE_BASE = "https://image.tmdb.org/t/p/w500"

    private val partMarkers = setOf("part", "chapter")
    private val sequelWordNumbers = setOf(
        "one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten",
    )
    private val sequelRomanNumerals = setOf("i", "ii", "iii", "iv", "v", "vi", "vii", "viii", "ix", "x")
    // Bare trailing roman numerals ii-x (not "i": a lone "I" is kept as part of the title).
    private val trailingRomanNumerals = setOf("ii", "iii", "iv", "v", "vi", "vii", "viii", "ix", "x")

    private val collectionPartComparator = compareBy<CollectionPart>(
        { it.year == null },
        { it.year ?: "" },
        { it.title.lowercase(Locale.ROOT) },
        { it.tmdbId },
    )

    private val mediaItemComparator = compareBy<MediaItem>(
        { it.year == null },
        { it.year ?: "" },
        { it.title.lowercase(Locale.ROOT) },
        { it.id },
    )

    /**
     * Parses a TMDB `/collection/{id}` payload. Returns null on malformed input
     * (invalid JSON, missing/non-positive id, or missing name); individual bad
     * parts are skipped. Parts are sorted by year ascending (nulls last), then title.
     */
    fun parseTmdbCollection(json: String): TmdbCollection? {
        if (json.isBlank()) return null
        return try {
            val obj = JSONObject(json)
            val id = obj.optInt("id", -1).takeIf { it > 0 } ?: return null
            val name = optStringOrNull(obj, "name") ?: return null
            val partsArray = obj.optJSONArray("parts")
            val parts = if (partsArray == null) {
                emptyList()
            } else {
                (0 until partsArray.length()).mapNotNull { index ->
                    val partObj = partsArray.optJSONObject(index) ?: return@mapNotNull null
                    parseCollectionPart(partObj)
                }
            }
            TmdbCollection(
                id = id,
                name = name,
                posterPath = tmdbImageUrl(optStringOrNull(obj, "poster_path")),
                backdropPath = tmdbImageUrl(optStringOrNull(obj, "backdrop_path")),
                parts = parts.sortedWith(collectionPartComparator),
            )
        } catch (e: Exception) {
            null
        }
    }

    /**
     * Parses a TMDB `search/collection` payload (`results` array, no parts).
     * API order is preserved; invalid entries are skipped. Malformed input -> empty list.
     */
    fun parseTmdbCollectionSearch(json: String): List<TmdbCollection> {
        if (json.isBlank()) return emptyList()
        return try {
            val obj = JSONObject(json)
            val results = obj.optJSONArray("results") ?: return emptyList()
            (0 until results.length()).mapNotNull { index ->
                val item = results.optJSONObject(index) ?: return@mapNotNull null
                val id = item.optInt("id", -1).takeIf { it > 0 } ?: return@mapNotNull null
                val name = optStringOrNull(item, "name") ?: return@mapNotNull null
                TmdbCollection(
                    id = id,
                    name = name,
                    posterPath = tmdbImageUrl(optStringOrNull(item, "poster_path")),
                    backdropPath = tmdbImageUrl(optStringOrNull(item, "backdrop_path")),
                    parts = emptyList(),
                )
            }
        } catch (e: Exception) {
            emptyList()
        }
    }

    /**
     * Normalizes a title to a franchise key. Rules, applied deterministically:
     * 1. Lowercase (root locale) and trim.
     * 2. Drop apostrophes (`'`/`’`); replace every other non-alphanumeric char with a
     *    space, so punctuation like `:` in "Dune: Part Two" becomes a word boundary.
     * 3. Tokenize on whitespace, then repeatedly strip trailing tokens while more
     *    than one token remains:
     *    - a trailing year `(19|20)\d{2}`;
     *    - a trailing `part`/`chapter` + designator pair, where the designator is an
     *      Arabic number, a roman numeral `i`-`x`, or a number word `one`-`ten`;
     *    - a trailing Arabic number;
     *    - a trailing roman numeral `ii`-`x`.
     * 4. Join remaining tokens with single spaces.
     *
     * Examples: "Dune (2021)" and "Dune: Part Two (2024)" -> "dune";
     * "Toy Story (1995)" and "Toy Story 2 (1999)" -> "toy story";
     * "John Wick: Chapter 3 (2019)" -> "john wick"; "Inception (2010)" -> "inception".
     * The sole remaining token is never stripped, so "2012" -> "2012".
     */
    fun franchiseKey(title: String): String {
        val lowered = title.lowercase(Locale.ROOT)
        val cleaned = buildString(lowered.length) {
            for (ch in lowered) {
                when {
                    ch == '\'' || ch == '’' -> Unit
                    ch.isLetterOrDigit() -> append(ch)
                    else -> append(' ')
                }
            }
        }
        val tokens = cleaned.split(' ').filter { it.isNotEmpty() }.toMutableList()
        while (tokens.size > 1) {
            val last = tokens.last()
            val previous = tokens[tokens.size - 2]
            when {
                isYearToken(last) -> tokens.removeAt(tokens.lastIndex)
                tokens.size > 2 && previous in partMarkers && isSequelDesignator(last) -> {
                    tokens.removeAt(tokens.lastIndex)
                    tokens.removeAt(tokens.lastIndex)
                }
                last.all { it.isDigit() } -> tokens.removeAt(tokens.lastIndex)
                last in trailingRomanNumerals -> tokens.removeAt(tokens.lastIndex)
                else -> break
            }
        }
        return tokens.joinToString(" ")
    }

    /**
     * Groups [items] by [franchiseKey] in first-encounter order (LinkedHashMap).
     * Each group is sorted by year ascending (nulls last), then title.
     */
    fun groupFranchise(items: List<MediaItem>): Map<String, List<MediaItem>> {
        val grouped = LinkedHashMap<String, MutableList<MediaItem>>()
        items.forEach { item ->
            grouped.getOrPut(franchiseKey(item.title)) { mutableListOf() }.add(item)
        }
        val result = LinkedHashMap<String, List<MediaItem>>()
        grouped.forEach { (key, group) -> result[key] = group.sortedWith(mediaItemComparator) }
        return result
    }

    /**
     * Picks a random element of [pool] whose [keyOf] value differs from [excludeKey]
     * (a null [excludeKey] excludes nothing). Returns null if no candidates remain.
     */
    fun <T> pickShuffle(
        pool: List<T>,
        keyOf: (T) -> String,
        excludeKey: String?,
        random: Random,
    ): T? {
        val candidates = pool.filter { keyOf(it) != excludeKey }
        if (candidates.isEmpty()) return null
        return candidates[random.nextInt(candidates.size)]
    }

    /**
     * Picks a random unwatched episode. Pairs are (season, episode).
     * Returns null if [episodes] is empty or every episode is in [watched].
     */
    fun pickShuffleEpisode(
        episodes: List<Pair<Int, Int>>,
        watched: Set<Pair<Int, Int>>,
        random: Random,
    ): Pair<Int, Int>? {
        val candidates = episodes.filterNot { it in watched }
        if (candidates.isEmpty()) return null
        return candidates[random.nextInt(candidates.size)]
    }

    // ---- Persistent per-series shuffle flag (pure state core) ----
    //
    // Kodi/Nuvio parity: a series can be marked "shuffle play" once and
    // the choice sticks, so shuffle picks always come from that series.
    // Only the pure set algebra lives here; persistence is the caller's
    // job (integrator wiring: VM/Prefs serialises the returned set, e.g.
    // as a JSON string array via SearchHistoryLogic-style helpers, loads
    // it back as a Set<String>, and passes a stable per-series key --
    // typically franchiseKey(title) or the series id -- as [seriesKey]).
    // Keys are trimmed; a blank key never enables shuffle and toggling
    // it is a no-op. All functions return new sets and never mutate
    // [enabledSeriesKeys].

    /** Whether shuffle play is enabled for [seriesKey] in [enabledSeriesKeys]. */
    fun isShuffleEnabled(enabledSeriesKeys: Set<String>, seriesKey: String): Boolean {
        val key = seriesKey.trim()
        return key.isNotEmpty() && key in enabledSeriesKeys
    }

    /** Returns a copy of [enabledSeriesKeys] with [seriesKey] enabled/disabled. */
    fun withShuffleEnabled(
        enabledSeriesKeys: Set<String>,
        seriesKey: String,
        enabled: Boolean,
    ): Set<String> {
        val key = seriesKey.trim()
        if (key.isEmpty()) return enabledSeriesKeys
        return if (enabled) enabledSeriesKeys + key else enabledSeriesKeys - key
    }

    /** Returns a copy of [enabledSeriesKeys] with [seriesKey]'s flag flipped. */
    fun toggleShuffle(enabledSeriesKeys: Set<String>, seriesKey: String): Set<String> =
        withShuffleEnabled(enabledSeriesKeys, seriesKey, !isShuffleEnabled(enabledSeriesKeys, seriesKey))

    private fun parseCollectionPart(obj: JSONObject): CollectionPart? {
        val tmdbId = obj.optInt("id", -1).takeIf { it > 0 } ?: return null
        val title = optStringOrNull(obj, "title") ?: optStringOrNull(obj, "name") ?: return null
        val date = optStringOrNull(obj, "release_date") ?: optStringOrNull(obj, "first_air_date")
        val rawMediaType = optStringOrNull(obj, "media_type")?.lowercase(Locale.ROOT)
        return CollectionPart(
            tmdbId = tmdbId,
            title = title,
            year = yearOf(date),
            posterPath = tmdbImageUrl(optStringOrNull(obj, "poster_path")),
            mediaType = if (rawMediaType == "tv") "tv" else "movie",
            overview = optStringOrNull(obj, "overview"),
            rating = ratingOf(obj),
        )
    }

    private fun optStringOrNull(obj: JSONObject, key: String): String? =
        obj.optString(key).trim().takeIf { it.isNotBlank() && it != "null" }

    private fun tmdbImageUrl(raw: String?): String? {
        val path = raw?.trim()?.takeIf { it.isNotBlank() && it != "null" } ?: return null
        return when {
            path.startsWith("http://", ignoreCase = true) ||
                path.startsWith("https://", ignoreCase = true) -> path
            path.startsWith("/") -> "$TMDB_IMAGE_BASE$path"
            else -> "$TMDB_IMAGE_BASE/$path"
        }
    }

    private fun yearOf(date: String?): String? {
        val value = date?.trim()?.takeIf { it.isNotBlank() && it != "null" } ?: return null
        val year = value.take(4)
        return year.takeIf { it.length == 4 && it.all { ch -> ch.isDigit() } }
    }

    private fun ratingOf(obj: JSONObject): Float? {
        if (!obj.has("vote_average") || obj.isNull("vote_average")) return null
        val vote = obj.optDouble("vote_average", Double.NaN)
        // Mirrors TmdbPersonClient: a 0.0 vote is TMDB's unrated sentinel, not a rating.
        return vote.takeIf { !it.isNaN() && !it.isInfinite() && it > 0.0 }?.toFloat()
    }

    private fun isYearToken(token: String): Boolean =
        token.length == 4 && token.all { it.isDigit() } &&
            (token.startsWith("19") || token.startsWith("20"))

    private fun isSequelDesignator(token: String): Boolean =
        token.all { it.isDigit() } || token in sequelRomanNumerals || token in sequelWordNumbers
}
