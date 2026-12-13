package com.dwip.flux

import com.dwip.flux.data.HistoryEntry
import com.dwip.flux.data.MediaItem
import com.dwip.flux.data.MediaKind
import com.dwip.flux.data.SmartPlaylist
import com.dwip.flux.data.SmartPlaylistInputs
import com.dwip.flux.data.SmartPlaylists
import com.dwip.flux.data.SmartRule
import com.dwip.flux.data.SmartRuleField
import com.dwip.flux.data.SmartRuleOperator
import com.dwip.flux.data.SourceId
import com.dwip.flux.data.WatchedMediaRecord
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SmartPlaylistsTest {

    private val now = 1_750_000_000_000L
    private val dayMs = 86_400_000L

    private fun mediaItem(
        id: String,
        title: String,
        year: String? = null,
        kind: MediaKind = MediaKind.MOVIE,
        rating: String? = null,
        genres: List<String> = emptyList(),
        runtime: String? = null,
        imdbId: String? = null,
    ) = MediaItem(
        id = id,
        title = title,
        poster = null,
        source = SourceId.CINEMETA,
        year = year,
        kind = kind,
        rating = rating,
        genres = genres,
        runtime = runtime,
        imdbId = imdbId,
    )

    private fun history(
        item: MediaItem,
        positionMs: Long = 0L,
        durationMs: Long = 100_000L,
        updatedAt: Long = now,
        isNextUp: Boolean = false,
    ) = HistoryEntry(
        item = item,
        positionMs = positionMs,
        durationMs = durationMs,
        updatedAt = updatedAt,
        isNextUp = isNextUp,
    )

    private fun record(
        item: MediaItem,
        plays: Int = 1,
        watchedEpisodes: Int = 0,
        totalEpisodes: Int = 0,
        runtimeMinutes: Int = 0,
        lastWatchedAtMs: Long = 0L,
    ) = WatchedMediaRecord(
        item = item,
        plays = plays,
        watchedEpisodesCount = watchedEpisodes,
        totalEpisodesCount = totalEpisodes,
        runtimeMinutes = runtimeMinutes,
        lastWatchedAtMs = lastWatchedAtMs,
    )

    private fun rule(field: SmartRuleField, operator: SmartRuleOperator, value: String = "") =
        SmartRule(field = field, operator = operator, value = value)

    private fun playlistOf(vararg groups: List<SmartRule>) =
        SmartPlaylist(name = "Test", groups = groups.toList())

    private fun matchesRule(
        rule: SmartRule,
        item: MediaItem,
        inputs: SmartPlaylistInputs,
    ): Boolean = SmartPlaylists.matches(playlistOf(listOf(rule)), item, inputs)

    private fun inputs(
        items: List<MediaItem> = emptyList(),
        watchlist: List<MediaItem> = emptyList(),
        history: List<HistoryEntry> = emptyList(),
        records: List<WatchedMediaRecord> = emptyList(),
        ratings: Map<String, Int> = emptyMap(),
        watchedIds: Set<String> = emptySet(),
    ) = SmartPlaylistInputs(
        items = items,
        watchlist = watchlist,
        history = history,
        watchedRecords = records,
        userRatings = ratings,
        watchedIds = watchedIds,
        nowMs = now,
    )

    @Test
    fun `title contains and equals are case-insensitive, blank matches nothing`() {
        val item = mediaItem("m1", "The Matrix Reloaded", year = "2003")
        val ctx = inputs()
        assertTrue(matchesRule(rule(SmartRuleField.TITLE_CONTAINS, SmartRuleOperator.CONTAINS, "matrix"), item, ctx))
        assertTrue(matchesRule(rule(SmartRuleField.TITLE_CONTAINS, SmartRuleOperator.CONTAINS, "MATRIX RE"), item, ctx))
        assertFalse(matchesRule(rule(SmartRuleField.TITLE_CONTAINS, SmartRuleOperator.CONTAINS, "terminator"), item, ctx))
        assertTrue(matchesRule(rule(SmartRuleField.TITLE_CONTAINS, SmartRuleOperator.EQUALS, "the matrix reloaded"), item, ctx))
        assertFalse(matchesRule(rule(SmartRuleField.TITLE_CONTAINS, SmartRuleOperator.EQUALS, "matrix"), item, ctx))
        assertFalse(matchesRule(rule(SmartRuleField.TITLE_CONTAINS, SmartRuleOperator.CONTAINS, ""), item, ctx))
    }

    @Test
    fun `genre contains matches substrings and equals matches whole genres`() {
        val item = mediaItem("m1", "Arrival", genres = listOf("Science Fiction", "Drama"))
        val ctx = inputs()
        assertTrue(matchesRule(rule(SmartRuleField.GENRE, SmartRuleOperator.CONTAINS, "science"), item, ctx))
        assertTrue(matchesRule(rule(SmartRuleField.GENRE, SmartRuleOperator.EQUALS, "DRAMA"), item, ctx))
        assertFalse(matchesRule(rule(SmartRuleField.GENRE, SmartRuleOperator.EQUALS, "science"), item, ctx))
        assertFalse(matchesRule(rule(SmartRuleField.GENRE, SmartRuleOperator.CONTAINS, "horror"), item, ctx))
        assertFalse(matchesRule(rule(SmartRuleField.GENRE, SmartRuleOperator.CONTAINS, ""), item, ctx))
    }

    @Test
    fun `year supports bounds, single equals and range equals`() {
        val movie = mediaItem("m1", "Nineties Film", year = "1995")
        val undated = mediaItem("m2", "Undated Film")
        val series = mediaItem("s1", "Old Series", year = "2010-2013", kind = MediaKind.SERIES)
        val ctx = inputs()

        val nineties = playlistOf(
            listOf(
                rule(SmartRuleField.YEAR, SmartRuleOperator.GTE, "1990"),
                rule(SmartRuleField.YEAR, SmartRuleOperator.LTE, "1999"),
            ),
        )
        assertTrue(SmartPlaylists.matches(nineties, movie, ctx))
        assertFalse(SmartPlaylists.matches(nineties, series, ctx))
        assertFalse(SmartPlaylists.matches(nineties, undated, ctx))

        assertTrue(matchesRule(rule(SmartRuleField.YEAR, SmartRuleOperator.EQUALS, "1995"), movie, ctx))
        assertTrue(matchesRule(rule(SmartRuleField.YEAR, SmartRuleOperator.EQUALS, "1990..1999"), movie, ctx))
        assertTrue(matchesRule(rule(SmartRuleField.YEAR, SmartRuleOperator.EQUALS, "1999-1990"), movie, ctx))
        assertFalse(matchesRule(rule(SmartRuleField.YEAR, SmartRuleOperator.EQUALS, "1990-1994"), movie, ctx))
        // A series range year starts at its first year.
        assertTrue(matchesRule(rule(SmartRuleField.YEAR, SmartRuleOperator.EQUALS, "2010"), series, ctx))
        // Unsupported operator for the field.
        assertFalse(matchesRule(rule(SmartRuleField.YEAR, SmartRuleOperator.CONTAINS, "199"), movie, ctx))
    }

    @Test
    fun `ratingMin uses item rating first and falls back to the user rating`() {
        val ctx = inputs()
        val rated = mediaItem("m1", "Rated", rating = "8.7")
        assertTrue(matchesRule(rule(SmartRuleField.RATING_MIN, SmartRuleOperator.GTE, "8"), rated, ctx))
        assertFalse(matchesRule(rule(SmartRuleField.RATING_MIN, SmartRuleOperator.GTE, "9"), rated, ctx))
        assertTrue(matchesRule(rule(SmartRuleField.RATING_MIN, SmartRuleOperator.EQUALS, "8.7"), rated, ctx))

        // Item rating wins over the user rating when both exist.
        val both = mediaItem("m2", "Both", rating = "7.0", imdbId = "tt2")
        val bothCtx = inputs(ratings = mapOf("tt2" to 10))
        assertFalse(matchesRule(rule(SmartRuleField.RATING_MIN, SmartRuleOperator.GTE, "9"), both, bothCtx))

        // No (usable) item rating -> user rating, keyed by imdbId then id.
        val unrated = mediaItem("m3", "Unrated", rating = "N/A", imdbId = "tt3")
        assertTrue(
            matchesRule(
                rule(SmartRuleField.RATING_MIN, SmartRuleOperator.GTE, "8"),
                unrated,
                inputs(ratings = mapOf("tt3" to 8)),
            ),
        )
        assertTrue(
            matchesRule(
                rule(SmartRuleField.RATING_MIN, SmartRuleOperator.GTE, "8"),
                unrated,
                inputs(ratings = mapOf("m3" to 9)),
            ),
        )
        assertFalse(matchesRule(rule(SmartRuleField.RATING_MIN, SmartRuleOperator.GTE, "1"), unrated, ctx))
        // Suffix form tolerated.
        val slashed = mediaItem("m4", "Slashed", rating = "9.1/10")
        assertTrue(matchesRule(rule(SmartRuleField.RATING_MIN, SmartRuleOperator.GTE, "9"), slashed, ctx))
    }

    @Test
    fun `kind equals matches movie series and unknown`() {
        val ctx = inputs()
        val movie = mediaItem("m1", "Film")
        val series = mediaItem("s1", "Show", kind = MediaKind.SERIES)
        val unknown = mediaItem("u1", "Mystery", kind = MediaKind.UNKNOWN)
        assertTrue(matchesRule(rule(SmartRuleField.KIND, SmartRuleOperator.EQUALS, "movie"), movie, ctx))
        assertFalse(matchesRule(rule(SmartRuleField.KIND, SmartRuleOperator.EQUALS, "movie"), series, ctx))
        assertTrue(matchesRule(rule(SmartRuleField.KIND, SmartRuleOperator.EQUALS, "series"), series, ctx))
        assertFalse(matchesRule(rule(SmartRuleField.KIND, SmartRuleOperator.EQUALS, "series"), unknown, ctx))
        assertTrue(matchesRule(rule(SmartRuleField.KIND, SmartRuleOperator.EQUALS, "unknown"), unknown, ctx))
        assertFalse(matchesRule(rule(SmartRuleField.KIND, SmartRuleOperator.CONTAINS, "movie"), movie, ctx))
    }

    @Test
    fun `watched state derives from watchedIds records and history`() {
        fun watchedRule(value: String) = rule(SmartRuleField.WATCHED, SmartRuleOperator.EQUALS, value)

        // Explicit mark (stored under the imdb key).
        val marked = mediaItem("m1", "Marked", imdbId = "tt-marked")
        val markedCtx = inputs(watchedIds = setOf("tt-marked"))
        assertTrue(matchesRule(watchedRule("watched"), marked, markedCtx))
        assertFalse(matchesRule(watchedRule("unwatched"), marked, markedCtx))

        // Movie record = played/watched.
        val movie = mediaItem("m2", "Played Movie")
        val movieCtx = inputs(records = listOf(record(movie)))
        assertTrue(matchesRule(watchedRule("watched"), movie, movieCtx))

        // Movie history at/above the completed threshold = watched.
        val finished = mediaItem("m3", "Finished Movie")
        val finishedCtx = inputs(history = listOf(history(finished, positionMs = 95_000L)))
        assertTrue(matchesRule(watchedRule("watched"), finished, finishedCtx))

        // Movie history mid-way = inProgress, not watched.
        val midway = mediaItem("m4", "Midway Movie")
        val midwayCtx = inputs(history = listOf(history(midway, positionMs = 50_000L)))
        assertTrue(matchesRule(watchedRule("inProgress"), midway, midwayCtx))
        assertFalse(matchesRule(watchedRule("watched"), midway, midwayCtx))

        // Completed series record = watched; partial record = inProgress.
        val series = mediaItem("s1", "Some Series", kind = MediaKind.SERIES)
        val completedCtx = inputs(records = listOf(record(series, watchedEpisodes = 8, totalEpisodes = 8)))
        assertTrue(matchesRule(watchedRule("watched"), series, completedCtx))
        val partialCtx = inputs(records = listOf(record(series, watchedEpisodes = 3, totalEpisodes = 8)))
        assertTrue(matchesRule(watchedRule("inProgress"), series, partialCtx))
        assertFalse(matchesRule(watchedRule("watched"), series, partialCtx))
        val unknownTotalCtx = inputs(records = listOf(record(series, watchedEpisodes = 2, totalEpisodes = 0)))
        assertTrue(matchesRule(watchedRule("inProgress"), series, unknownTotalCtx))

        // Next-up history entry marks a series in progress.
        val nextUpCtx = inputs(history = listOf(history(series, positionMs = 0L, isNextUp = true)))
        assertTrue(matchesRule(watchedRule("inProgress"), series, nextUpCtx))

        // No signals at all = unwatched; isTrue/isFalse mirror watched/not-watched.
        val fresh = mediaItem("m5", "Fresh")
        assertTrue(matchesRule(watchedRule("unwatched"), fresh, inputs()))
        assertTrue(matchesRule(rule(SmartRuleField.WATCHED, SmartRuleOperator.IS_TRUE), movie, movieCtx))
        assertFalse(matchesRule(rule(SmartRuleField.WATCHED, SmartRuleOperator.IS_FALSE), movie, movieCtx))
        assertTrue(matchesRule(rule(SmartRuleField.WATCHED, SmartRuleOperator.IS_FALSE), fresh, inputs()))
    }

    @Test
    fun `addedWithinDays uses the latest of history and record timestamps`() {
        fun within(days: String) = rule(SmartRuleField.ADDED_WITHIN_DAYS, SmartRuleOperator.WITHIN_DAYS, days)

        val item = mediaItem("m1", "Recent-ish")
        val recentHistory = inputs(history = listOf(history(item, updatedAt = now - 3 * dayMs)))
        assertTrue(matchesRule(within("7"), item, recentHistory))
        assertFalse(matchesRule(within("2"), item, recentHistory))

        val recordOnly = inputs(records = listOf(record(item, lastWatchedAtMs = now - dayMs)))
        assertTrue(matchesRule(within("7"), item, recordOnly))

        // The newest timestamp wins when both signals exist.
        val both = inputs(
            history = listOf(history(item, updatedAt = now - 30 * dayMs)),
            records = listOf(record(item, lastWatchedAtMs = now - dayMs)),
        )
        assertTrue(matchesRule(within("7"), item, both))

        // No timestamp, wrong operator, and future timestamps (clock skew passes).
        assertFalse(matchesRule(within("7"), item, inputs()))
        assertFalse(
            matchesRule(
                rule(SmartRuleField.ADDED_WITHIN_DAYS, SmartRuleOperator.EQUALS, "7"),
                item,
                recentHistory,
            ),
        )
        val future = inputs(history = listOf(history(item, updatedAt = now + 10 * dayMs)))
        assertTrue(matchesRule(within("7"), item, future))
    }

    @Test
    fun `runtimeMaxMin prefers the record runtime and falls back to item runtime text`() {
        fun atMost(min: String) = rule(SmartRuleField.RUNTIME_MAX_MIN, SmartRuleOperator.LTE, min)

        // Record (90) wins over item text (2h 28m = 148).
        val withRecord = mediaItem("m1", "Short Cut", runtime = "2h 28m")
        val recordCtx = inputs(records = listOf(record(withRecord, runtimeMinutes = 90)))
        assertTrue(matchesRule(atMost("100"), withRecord, recordCtx))
        assertFalse(matchesRule(atMost("85"), withRecord, recordCtx))

        // Fallbacks: "95m", plain minutes, hour-only text.
        val ninetyFive = mediaItem("m2", "Ninety Five", runtime = "95m")
        assertTrue(matchesRule(atMost("100"), ninetyFive, inputs()))
        val plain = mediaItem("m3", "Plain", runtime = "148")
        assertTrue(matchesRule(atMost("150"), plain, inputs()))
        assertFalse(matchesRule(atMost("100"), plain, inputs()))
        val hoursOnly = mediaItem("m4", "Hours", runtime = "2h")
        assertFalse(matchesRule(atMost("100"), hoursOnly, inputs()))

        // Unknown runtime never satisfies the rule.
        val unknown = mediaItem("m5", "Unknown Length")
        assertFalse(matchesRule(atMost("9999"), unknown, inputs()))
    }

    @Test
    fun `hasResume mirrors the continue watching convention`() {
        val item = mediaItem("m1", "Half Watched")
        val isTrue = rule(SmartRuleField.HAS_RESUME, SmartRuleOperator.IS_TRUE)
        val isFalse = rule(SmartRuleField.HAS_RESUME, SmartRuleOperator.IS_FALSE)

        val resumable = inputs(history = listOf(history(item, positionMs = 50_000L)))
        assertTrue(matchesRule(isTrue, item, resumable))
        assertFalse(matchesRule(isFalse, item, resumable))
        assertTrue(
            matchesRule(rule(SmartRuleField.HAS_RESUME, SmartRuleOperator.EQUALS, "true"), item, resumable),
        )

        // Next-up entries, finished entries and barely-started entries are not resumes.
        val nextUp = inputs(history = listOf(history(item, positionMs = 50_000L, isNextUp = true)))
        assertFalse(matchesRule(isTrue, item, nextUp))
        val finished = inputs(history = listOf(history(item, positionMs = 95_000L)))
        assertFalse(matchesRule(isTrue, item, finished))
        val barelyStarted = inputs(history = listOf(history(item, positionMs = 4_000L)))
        assertFalse(matchesRule(isTrue, item, barelyStarted))
        assertTrue(matchesRule(isFalse, item, inputs()))
    }

    @Test
    fun `groups are ORed and rules within a group are ANDed`() {
        val drama2024 = mediaItem("a", "New Drama", year = "2024", genres = listOf("Drama"))
        val drama1990 = mediaItem("b", "Old Drama", year = "1990", genres = listOf("Drama"))
        val matrix1990 = mediaItem("c", "The Matrix", year = "1999", genres = listOf("Action"))
        val comedy2024 = mediaItem("d", "New Comedy", year = "2024", genres = listOf("Comedy"))
        val ctx = inputs(watchlist = listOf(drama2024, drama1990, matrix1990, comedy2024))

        val playlist = playlistOf(
            listOf(
                rule(SmartRuleField.GENRE, SmartRuleOperator.EQUALS, "Drama"),
                rule(SmartRuleField.YEAR, SmartRuleOperator.GTE, "2020"),
            ),
            listOf(rule(SmartRuleField.TITLE_CONTAINS, SmartRuleOperator.CONTAINS, "matrix")),
        )

        assertEquals(
            listOf("a", "c"),
            SmartPlaylists.evaluate(playlist, ctx).map { it.id },
        )

        // Empty playlists and empty groups match nothing.
        assertTrue(SmartPlaylists.evaluate(SmartPlaylist(name = "Empty"), ctx).isEmpty())
        assertTrue(SmartPlaylists.evaluate(playlistOf(emptyList()), ctx).isEmpty())
    }

    @Test
    fun `merged library unions pool sources in order and dedupes by id or imdbId`() {
        val extra = mediaItem("x", "Extra Pool Item")
        val fromWatchlist = mediaItem("a", "A Watchlist", imdbId = "ttA")
        val sameAsWatchlist = mediaItem("a-copy", "A History", imdbId = "ttA")
        val fromWatchlistB = mediaItem("b", "B Watchlist")
        val sameIdB = mediaItem("b", "B Record")
        val fromHistory = mediaItem("c", "C History")
        val fromRecord = mediaItem("d", "D Record")
        // Same title stored under its imdbId as the id in another source.
        val watchlistShape = mediaItem("tmdb:1", "Shaped Watchlist", imdbId = "tt1")
        val historyShape = mediaItem("tt1", "Shaped History")

        val ctx = inputs(
            items = listOf(extra),
            watchlist = listOf(fromWatchlist, fromWatchlistB, watchlistShape),
            history = listOf(HistoryEntry(sameAsWatchlist, 0L, 0L, now), HistoryEntry(fromHistory, 0L, 0L, now), HistoryEntry(historyShape, 0L, 0L, now)),
            records = listOf(record(sameIdB), record(fromRecord)),
        )

        val pool = SmartPlaylists.mergedLibrary(ctx)
        assertEquals(listOf("x", "a", "b", "tmdb:1", "c", "d"), pool.map { it.id })
        // First-seen instance wins.
        assertEquals("A Watchlist", pool[1].title)
        assertEquals("B Watchlist", pool[2].title)
    }

    @Test
    fun `evaluate preserves pool order by default and can sort by recent activity`() {
        fun film(id: String) = mediaItem(id, "Film $id")
        val w1 = film("w1")
        val w2 = film("w2")
        val w5 = film("w5")
        val w3 = film("w3")
        val w4 = film("w4")
        val ctx = inputs(
            watchlist = listOf(w1, w2, w5, w3, w4),
            history = listOf(
                history(w2, updatedAt = now - dayMs),
                history(w5, updatedAt = now - dayMs),
                history(w4, updatedAt = now - 10 * dayMs),
            ),
            records = listOf(record(w3, lastWatchedAtMs = now - 3 * dayMs)),
        )
        val playlist = playlistOf(
            listOf(rule(SmartRuleField.TITLE_CONTAINS, SmartRuleOperator.CONTAINS, "film")),
        )

        assertEquals(
            listOf("w1", "w2", "w5", "w3", "w4"),
            SmartPlaylists.evaluate(playlist, ctx).map { it.id },
        )
        // Activity desc; the w2/w5 tie keeps pool order; no activity last.
        assertEquals(
            listOf("w2", "w5", "w3", "w4", "w1"),
            SmartPlaylists.evaluate(playlist, ctx, sortByRecentlyUpdated = true).map { it.id },
        )
    }

    @Test
    fun `json round trip preserves name groups and rules`() {
        val playlist = SmartPlaylist(
            name = "Late Night",
            groups = listOf(
                listOf(
                    rule(SmartRuleField.TITLE_CONTAINS, SmartRuleOperator.CONTAINS, "dark"),
                    rule(SmartRuleField.RATING_MIN, SmartRuleOperator.GTE, "8"),
                ),
                listOf(
                    rule(SmartRuleField.KIND, SmartRuleOperator.EQUALS, "series"),
                    rule(SmartRuleField.WATCHED, SmartRuleOperator.EQUALS, "inProgress"),
                    rule(SmartRuleField.HAS_RESUME, SmartRuleOperator.IS_TRUE, ""),
                ),
            ),
        )

        val json = playlist.toJson()
        assertTrue(json.toString().contains("\"ratingMin\""))
        assertEquals(playlist, SmartPlaylist.fromJson(json))

        val list = listOf(playlist, SmartPlaylist(name = "Second", groups = emptyList()))
        assertEquals(list, SmartPlaylist.listFromJson(SmartPlaylist.listToJson(list)))
    }

    @Test
    fun `json parsing is tolerant and never throws`() {
        assertTrue(SmartPlaylist.listFromJson(null).isEmpty())
        assertTrue(SmartPlaylist.listFromJson("").isEmpty())
        assertTrue(SmartPlaylist.listFromJson("not json").isEmpty())
        assertTrue(SmartPlaylist.listFromJson("{}").isEmpty())
        assertTrue(SmartPlaylist.listFromJson("[]").isEmpty())

        // Unknown field keys are skipped; a missing name gets a default.
        val unknownField = SmartPlaylist.fromJson(
            JSONObject(
                """{"groups":[[{"field":"nope","operator":"equals","value":"x"},""" +
                    """{"field":"genre","operator":"equals","value":"Drama"}]]}""",
            ),
        )
        assertEquals("Untitled Smart Playlist", unknownField.name)
        assertEquals(1, unknownField.groups.size)
        assertEquals(1, unknownField.groups[0].size)
        assertEquals(SmartRuleField.GENRE, unknownField.groups[0][0].field)

        // Unknown operator keys are skipped too.
        val unknownOperator = SmartPlaylist.fromJson(
            JSONObject("""{"name":"X","groups":[[{"field":"genre","operator":"maybe","value":"Drama"}]]}"""),
        )
        assertTrue(unknownOperator.groups.isEmpty())

        // Numeric JSON values are coerced to their string form.
        val numeric = SmartPlaylist.fromJson(
            JSONObject("""{"name":"N","groups":[[{"field":"year","operator":"gte","value":2020}]]}"""),
        )
        assertEquals("2020", numeric.groups[0][0].value)

        // A flat "rules" array and bare-object groups both parse as groups.
        val flat = SmartPlaylist.fromJson(
            JSONObject("""{"name":"F","rules":[{"field":"kind","operator":"equals","value":"movie"}]}"""),
        )
        assertEquals(1, flat.groups.size)
        assertEquals(1, flat.groups[0].size)
        val bareObject = SmartPlaylist.fromJson(
            JSONObject("""{"name":"S","groups":[{"field":"kind","operator":"equals","value":"movie"}]}"""),
        )
        assertEquals(1, bareObject.groups.size)
        assertEquals(SmartRuleField.KIND, bareObject.groups[0][0].field)
    }

    @Test
    fun `listFromJson skips garbage elements instead of fabricating playlists`() {
        val parsed = SmartPlaylist.listFromJson(
            """[42,"text",null,{}, {"name":"Real","groups":[[{"field":"kind","operator":"equals","value":"movie"}]]}]"""
        )
        assertEquals(1, parsed.size)
        assertEquals("Real", parsed[0].name)
    }

    @Test
    fun `json parsing caps groups and rules per group`() {
        val manyGroups = (1..13).joinToString(",") {
            """[{"field":"genre","operator":"equals","value":"Drama"}]"""
        }
        val parsedGroups = SmartPlaylist.fromJson(JSONObject("""{"name":"Caps","groups":[$manyGroups]}"""))
        assertEquals(SmartPlaylists.MAX_GROUPS, parsedGroups.groups.size)

        val manyRules = (1..30).joinToString(",") {
            """{"field":"genre","operator":"equals","value":"Drama"}"""
        }
        val parsedRules = SmartPlaylist.fromJson(JSONObject("""{"name":"Caps","groups":[[$manyRules]]}"""))
        assertEquals(1, parsedRules.groups.size)
        assertEquals(SmartPlaylists.MAX_RULES_PER_GROUP, parsedRules.groups[0].size)
    }
}
