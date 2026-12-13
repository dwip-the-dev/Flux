package com.dwip.flux.data

import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/**
 * Field a [SmartRule] tests. [key] is the stable JSON representation.
 */
enum class SmartRuleField(val key: String) {
    TITLE_CONTAINS("titleContains"),
    GENRE("genre"),
    YEAR("year"),
    RATING_MIN("ratingMin"),
    WATCHED("watched"),
    KIND("kind"),
    ADDED_WITHIN_DAYS("addedWithinDays"),
    RUNTIME_MAX_MIN("runtimeMaxMin"),
    HAS_RESUME("hasResume");

    companion object {
        /** Tolerant lookup by [key] or enum name, case-insensitive; null if unknown. */
        fun from(key: String?): SmartRuleField? {
            val clean = key?.trim()?.takeIf { it.isNotBlank() } ?: return null
            return entries.firstOrNull {
                it.key.equals(clean, ignoreCase = true) || it.name.equals(clean, ignoreCase = true)
            }
        }
    }
}

/**
 * Comparison a [SmartRule] applies. [key] is the stable JSON representation.
 * Not every operator is meaningful for every field; unsupported combinations
 * evaluate to false (never throw). See [SmartPlaylists] for the matrix.
 */
enum class SmartRuleOperator(val key: String) {
    CONTAINS("contains"),
    EQUALS("equals"),
    GTE("gte"),
    LTE("lte"),
    WITHIN_DAYS("withinDays"),
    IS_TRUE("isTrue"),
    IS_FALSE("isFalse");

    companion object {
        /** Tolerant lookup by [key] or enum name, case-insensitive; null if unknown. */
        fun from(key: String?): SmartRuleOperator? {
            val clean = key?.trim()?.takeIf { it.isNotBlank() } ?: return null
            return entries.firstOrNull {
                it.key.equals(clean, ignoreCase = true) || it.name.equals(clean, ignoreCase = true)
            }
        }
    }
}

/**
 * Derived watch state of an item inside a merged library snapshot.
 * Precedence: [WATCHED] > [IN_PROGRESS] > [UNWATCHED]; see [SmartPlaylists].
 */
enum class SmartWatchState { WATCHED, UNWATCHED, IN_PROGRESS }

/**
 * One rule of a smart playlist: `{ field, operator, value }`.
 *
 * [value] is always a string (numbers/days/booleans are encoded textually,
 * e.g. `"2020"`, `"8"`, `"30"`, `"watched"`, `"true"`), which keeps JSON
 * round-trips lossless and tolerant. A blank value matches nothing for the
 * string fields ([SmartRuleField.TITLE_CONTAINS], [SmartRuleField.GENRE]).
 */
data class SmartRule(
    val field: SmartRuleField,
    val operator: SmartRuleOperator,
    val value: String = "",
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("field", field.key)
        put("operator", operator.key)
        put("value", value)
    }

    companion object {
        /**
         * Tolerant parse: returns null for unknown field/operator keys so the
         * caller can skip the rule silently. A numeric/boolean `value` in
         * hand-written JSON is coerced to its string form; a missing or
         * non-scalar value becomes `""`. Never throws.
         */
        fun fromJson(o: JSONObject?): SmartRule? {
            if (o == null) return null
            return runCatching {
                val field = SmartRuleField.from(o.optString("field")) ?: return null
                val operator = SmartRuleOperator.from(o.optString("operator")) ?: return null
                val rawValue = o.opt("value")
                val value = when (rawValue) {
                    null, JSONObject.NULL -> ""
                    is String -> rawValue.trim()
                    is Number, is Boolean -> rawValue.toString()
                    else -> o.optString("value").trim()
                }
                SmartRule(field = field, operator = operator, value = value)
            }.getOrNull()
        }
    }
}

/**
 * A user-defined filtered view over the local library (Kodi smart playlists).
 *
 * Matching semantics (Kodi): rules inside one group are ANDed; groups are
 * ORed — an item matches when at least one non-empty group matches fully.
 * A playlist with no groups, or only empty groups, matches nothing.
 *
 * JSON shape: `{"name": ..., "groups": [[rule, ...], ...]}` where a rule is
 * `{"field": ..., "operator": ..., "value": ...}`.
 */
data class SmartPlaylist(
    val name: String,
    val groups: List<List<SmartRule>> = emptyList(),
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("name", name)
        val groupsArray = JSONArray()
        groups.forEach { group ->
            val groupArray = JSONArray()
            group.forEach { rule -> groupArray.put(rule.toJson()) }
            groupsArray.put(groupArray)
        }
        put("groups", groupsArray)
    }

    companion object {
        /**
         * Tolerant parse, mirroring the `Models.kt` list patterns: never throws.
         * - Missing/blank `name` falls back to `"Untitled Smart Playlist"`.
         * - Groups beyond [SmartPlaylists.MAX_GROUPS] and rules beyond
         *   [SmartPlaylists.MAX_RULES_PER_GROUP] in a group are silently dropped.
         * - Rules with unknown field/operator keys are skipped; groups left
         *   empty by skipping are dropped.
         * - A bare rule object inside `groups` is treated as a one-rule group,
         *   and a flat top-level `"rules"` array (when `"groups"` is absent)
         *   is treated as one group, so hand-written presets parse too.
         */
        fun fromJson(o: JSONObject?): SmartPlaylist {
            if (o == null) return SmartPlaylist(name = "Untitled Smart Playlist")
            return runCatching {
                val name = o.optString("name").trim().takeIf { it.isNotBlank() }
                    ?: "Untitled Smart Playlist"
                val groups = mutableListOf<List<SmartRule>>()
                fun addGroup(rules: List<SmartRule>) {
                    if (groups.size >= SmartPlaylists.MAX_GROUPS) return
                    val kept = rules.take(SmartPlaylists.MAX_RULES_PER_GROUP)
                    if (kept.isEmpty()) return
                    groups.add(kept)
                }
                fun parseRuleArray(arr: JSONArray): List<SmartRule> =
                    (0 until arr.length()).mapNotNull { SmartRule.fromJson(arr.optJSONObject(it)) }

                val groupsArray = o.optJSONArray("groups")
                if (groupsArray != null) {
                    var index = 0
                    while (index < groupsArray.length() && groups.size < SmartPlaylists.MAX_GROUPS) {
                        val groupArray = groupsArray.optJSONArray(index)
                        val single = groupsArray.optJSONObject(index)
                        when {
                            groupArray != null -> addGroup(parseRuleArray(groupArray))
                            single != null -> SmartRule.fromJson(single)?.let { addGroup(listOf(it)) }
                        }
                        index++
                    }
                } else {
                    o.optJSONArray("rules")?.let { addGroup(parseRuleArray(it)) }
                }
                SmartPlaylist(name = name, groups = groups)
            }.getOrDefault(SmartPlaylist(name = "Untitled Smart Playlist"))
        }

        /** Tolerant list parse: blank/malformed input yields an empty list. */
        fun listFromJson(raw: String?): List<SmartPlaylist> {
            if (raw.isNullOrBlank()) return emptyList()
            return runCatching {
                val arr = JSONArray(raw)
                (0 until arr.length()).mapNotNull { idx ->
                    // Skip non-object garbage and empty objects instead of
                    // fabricating "Untitled" playlists that then persist.
                    val obj = arr.optJSONObject(idx) ?: return@mapNotNull null
                    fromJson(obj).takeIf { it.groups.isNotEmpty() || it.name != "Untitled Smart Playlist" }
                }
            }.getOrDefault(emptyList())
        }

        fun listToJson(list: List<SmartPlaylist>): String =
            JSONArray().apply { list.forEach { put(it.toJson()) } }.toString()
    }
}

/**
 * Merged library snapshot a [SmartPlaylist] is evaluated against.
 *
 * The candidate pool is the union (see [SmartPlaylists.mergedLibrary]) of
 * [items], [watchlist], the items of [history] entries, and the items of
 * [watchedRecords], deduplicated by id/imdbId intersection, first-seen first.
 *
 * [userRatings] is the `Prefs.getUserRatings()` map (keys are
 * `imdbId ?: id`, values 1–10). [watchedIds] is the optional
 * `Prefs.getWatchedIds()` set — passing it makes explicit user "watched"
 * marks count even without a record/history signal. [nowMs] <= 0 means
 * "use the current time when evaluating" (tests pass a fixed value).
 */
data class SmartPlaylistInputs(
    val items: List<MediaItem> = emptyList(),
    val watchlist: List<MediaItem> = emptyList(),
    val history: List<HistoryEntry> = emptyList(),
    val watchedRecords: List<WatchedMediaRecord> = emptyList(),
    val userRatings: Map<String, Int> = emptyMap(),
    val watchedIds: Set<String> = emptySet(),
    val nowMs: Long = 0L,
)

/**
 * Pure rule engine for [SmartPlaylist]s over a [SmartPlaylistInputs] snapshot.
 * No Android types; parsers never throw.
 *
 * Field semantics (unsupported operator/field combinations are false):
 * - `titleContains`: [CONTAINS] case-insensitive substring on the title;
 *   [EQUALS] case-insensitive exact title. Blank value matches nothing.
 * - `genre`: [CONTAINS] any genre contains the value (ignore case);
 *   [EQUALS] any genre equals the value (ignore case).
 * - `year`: item year via [Util.yearOf] (first `19xx`/`20xx` in
 *   [MediaItem.year]). [GTE]/[LTE] bounds — a range is two rules in one
 *   group. [EQUALS] accepts a single year or a range `"1990-1999"`
 *   (`-`, `..`, `~`, `to` separators, ends order-tolerant).
 * - `ratingMin`: effective rating = parsed [MediaItem.rating] (`"8.7"`,
 *   `"8.7/10"` tolerated; valid range `(0, 10]`), falling back to the user's
 *   own rating from [SmartPlaylistInputs.userRatings] when the item has no
 *   usable rating. [GTE] is the intended operator; [LTE]/[EQUALS] compare
 *   the same effective value.
 * - `watched`: value `"watched"` / `"unwatched"` / `"inProgress"`
 *   (also `in_progress`, `in progress`) with [EQUALS]; [IS_TRUE] means
 *   watched, [IS_FALSE] means not watched. State derivation:
 *   watched = explicit [SmartPlaylistInputs.watchedIds] mark, a completed
 *   record (`isCompleted`; any record for non-series), or a non-series
 *   history entry at >= [HISTORY_COMPLETED_PROGRESS]; inProgress = a partial
 *   series record or a resumable/next-up history entry; else unwatched.
 * - `kind`: [EQUALS] `"movie"`/`"series"`/`"unknown"` (aliases `film`,
 *   `tv`, `show` tolerated) against [MediaItem.kind].
 * - `addedWithinDays`: [WITHIN_DAYS] with the value in days. Timestamp is
 *   `max(history.updatedAt, record.lastWatchedAtMs)`; passes when
 *   `now - timestamp <= days` (future timestamps from clock skew pass).
 *   Items with no timestamp fail.
 * - `runtimeMaxMin`: [LTE] intended; [GTE]/[EQUALS] likewise. Runtime =
 *   record `runtimeMinutes` (> 0) if present, else parsed
 *   [MediaItem.runtime] (`"148"`, `"148 min"`, `"2h 28m"`, `"45m"`).
 *   Unknown runtime fails every operator.
 * - `hasResume`: [IS_TRUE]/[IS_FALSE] (and [EQUALS] `"true"`/`"false"`).
 *   Resumable mirrors the app's Continue Watching convention:
 *   `!isNextUp && positionMs > RESUME_MIN_POSITION_MS && progress < 0.88`.
 *
 * Caps ([MAX_GROUPS], [MAX_RULES_PER_GROUP]) are enforced at JSON parse time;
 * programmatically built playlists are evaluated as-is.
 */
object SmartPlaylists {

    const val MAX_GROUPS = 12
    const val MAX_RULES_PER_GROUP = 24

    const val RESUME_MIN_POSITION_MS = 5_000L
    const val HISTORY_COMPLETED_PROGRESS = 0.88f
    const val DAY_MS = 86_400_000L

    private val yearRangeRegex = Regex("""^\s*(\d{4})\s*(?:-|\.\.|~|\bto\b)\s*(\d{4})\s*$""", RegexOption.IGNORE_CASE)
    private val runtimeHoursRegex = Regex("""(\d+)\s*h\b""", RegexOption.IGNORE_CASE)
    private val runtimeMinutesRegex = Regex("""(\d+)\s*(?:minutes?|mins?|m)\b""", RegexOption.IGNORE_CASE)
    private val runtimePlainRegex = Regex("""^\s*(\d+(?:\.\d+)?)\s*(?:minutes?|mins?|min)?\s*$""", RegexOption.IGNORE_CASE)

    /**
     * The deduplicated candidate pool: [SmartPlaylistInputs.items], then
     * watchlist, then history items, then watched-record items, each in
     * input order. Duplicates are detected by id/imdbId key intersection
     * (so the same title stored under an id in one list and an imdbId in
     * another still collapses); the first-seen instance wins.
     */
    fun mergedLibrary(inputs: SmartPlaylistInputs): List<MediaItem> {
        val result = mutableListOf<MediaItem>()
        val seenKeySets = mutableListOf<Set<String>>()
        fun offer(item: MediaItem) {
            val keys = itemKeys(item)
            if (keys.isEmpty()) return
            if (seenKeySets.any { it.intersect(keys).isNotEmpty() }) return
            seenKeySets.add(keys)
            result.add(item)
        }
        inputs.items.forEach(::offer)
        inputs.watchlist.forEach(::offer)
        inputs.history.forEach { offer(it.item) }
        inputs.watchedRecords.forEach { offer(it.item) }
        return result
    }

    /**
     * Filters [mergedLibrary] by [playlist], preserving pool order, or —
     * when [sortByRecentlyUpdated] — by last activity (`max` of history
     * `updatedAt` / record `lastWatchedAtMs`) descending, ties keeping pool
     * order, items without activity last.
     */
    fun evaluate(
        playlist: SmartPlaylist,
        inputs: SmartPlaylistInputs,
        sortByRecentlyUpdated: Boolean = false,
    ): List<MediaItem> {
        val index = ItemIndex(inputs)
        val pool = mergedLibrary(inputs)
        val contexts = pool.map { item -> item to index.contextFor(item) }
            .filter { (_, ctx) -> matchesInGroups(playlist, ctx, index.now()) }
        if (!sortByRecentlyUpdated) return contexts.map { it.first }
        // sortedByDescending is stable, so activity ties keep pool order.
        return contexts.sortedByDescending { it.second.lastActivityMs }.map { it.first }
    }

    /** Whether a single [item] (which need not be in the pool) matches [playlist]. */
    fun matches(playlist: SmartPlaylist, item: MediaItem, inputs: SmartPlaylistInputs): Boolean {
        val index = ItemIndex(inputs)
        return matchesInGroups(playlist, index.contextFor(item), index.now())
    }

    // -- internals ----------------------------------------------------------

    private data class ItemContext(
        val item: MediaItem,
        val record: WatchedMediaRecord?,
        val watchState: SmartWatchState,
        val hasResume: Boolean,
        val effectiveRating: Double?,
        val runtimeMinutes: Int?,
        val yearInt: Int?,
        val lastActivityMs: Long,
    )

    private class ItemIndex(inputs: SmartPlaylistInputs) {
        private val history = inputs.history
        private val records = inputs.watchedRecords
        private val ratings = inputs.userRatings
        private val watchedIds = inputs.watchedIds
        private val nowMs = inputs.nowMs.takeIf { it > 0L } ?: System.currentTimeMillis()

        fun contextFor(item: MediaItem): ItemContext {
            val itemKeySet = itemKeys(item)
            // Latest matching history entry / record by key intersection.
            val hist = history.filter { itemKeys(it.item).intersect(itemKeySet).isNotEmpty() }
                .maxByOrNull { it.updatedAt }
            val rec = records.filter { itemKeys(it.item).intersect(itemKeySet).isNotEmpty() }
                .maxByOrNull { it.lastWatchedAtMs }
            val resume = hist != null && hasResume(hist)
            // Explicit watched marks may be stored under the record/history
            // item's keys even when the candidate id shape differs.
            val allKeys = itemKeySet +
                (hist?.item?.let(::itemKeys) ?: emptySet()) +
                (rec?.item?.let(::itemKeys) ?: emptySet())
            val explicitWatched = allKeys.any { it in watchedIds }
            return ItemContext(
                item = item,
                record = rec,
                watchState = deriveWatchState(item, hist, rec, explicitWatched),
                hasResume = resume,
                effectiveRating = parseItemRating(item.rating) ?: userRatingOf(item),
                runtimeMinutes = rec?.runtimeMinutes?.takeIf { it > 0 }
                    ?: parseRuntimeMinutes(item.runtime)
                    ?: rec?.item?.let { parseRuntimeMinutes(it.runtime) },
                yearInt = Util.yearOf(item.year.orEmpty())?.toIntOrNull()
                    ?: rec?.item?.let { Util.yearOf(it.year.orEmpty())?.toIntOrNull() },
                lastActivityMs = maxOf(hist?.updatedAt ?: 0L, rec?.lastWatchedAtMs ?: 0L),
            )
        }

        fun now(): Long = nowMs

        private fun userRatingOf(item: MediaItem): Double? {
            // Mirrors FluxViewModel.getUserRating key order (Prefs only ever
            // stores 1..10, so out-of-range entries are ignored defensively).
            val value = (ratings[item.imdbId ?: item.id] ?: ratings[item.id])
                ?.takeIf { it in 1..10 }
            return value?.toDouble()
        }
    }

    private fun matchesInGroups(
        playlist: SmartPlaylist,
        ctx: ItemContext,
        nowMs: Long,
    ): Boolean = playlist.groups.any { group ->
        group.isNotEmpty() && group.all { ruleMatches(it, ctx, nowMs) }
    }

    private fun ruleMatches(rule: SmartRule, ctx: ItemContext, nowMs: Long): Boolean {
        val value = rule.value.trim()
        return when (rule.field) {
            SmartRuleField.TITLE_CONTAINS -> {
                if (value.isEmpty()) false else when (rule.operator) {
                    SmartRuleOperator.CONTAINS -> ctx.item.title.contains(value, ignoreCase = true)
                    SmartRuleOperator.EQUALS -> ctx.item.title.trim().equals(value, ignoreCase = true)
                    else -> false
                }
            }
            SmartRuleField.GENRE -> {
                if (value.isEmpty()) false else when (rule.operator) {
                    SmartRuleOperator.CONTAINS -> ctx.item.genres.any { it.contains(value, ignoreCase = true) }
                    SmartRuleOperator.EQUALS -> ctx.item.genres.any { it.trim().equals(value, ignoreCase = true) }
                    else -> false
                }
            }
            SmartRuleField.YEAR -> {
                val year = ctx.yearInt ?: return false
                when (rule.operator) {
                    SmartRuleOperator.GTE -> value.toDoubleOrNull()?.let { year >= it } ?: false
                    SmartRuleOperator.LTE -> value.toDoubleOrNull()?.let { year <= it } ?: false
                    SmartRuleOperator.EQUALS -> {
                        val range = yearRangeRegex.matchEntire(value)
                        if (range != null) {
                            val a = range.groupValues[1].toIntOrNull()
                            val b = range.groupValues[2].toIntOrNull()
                            a != null && b != null && year in minOf(a, b)..maxOf(a, b)
                        } else {
                            value.toDoubleOrNull()?.let { year.toDouble() == it } ?: false
                        }
                    }
                    else -> false
                }
            }
            SmartRuleField.RATING_MIN -> {
                val rating = ctx.effectiveRating ?: return false
                val target = value.toDoubleOrNull() ?: return false
                when (rule.operator) {
                    SmartRuleOperator.GTE -> rating >= target
                    SmartRuleOperator.LTE -> rating <= target
                    SmartRuleOperator.EQUALS -> rating == target
                    else -> false
                }
            }
            SmartRuleField.WATCHED -> when (rule.operator) {
                SmartRuleOperator.EQUALS -> when (normalizeWatchValue(value)) {
                    "watched" -> ctx.watchState == SmartWatchState.WATCHED
                    "unwatched" -> ctx.watchState == SmartWatchState.UNWATCHED
                    "inprogress" -> ctx.watchState == SmartWatchState.IN_PROGRESS
                    else -> false
                }
                SmartRuleOperator.IS_TRUE -> ctx.watchState == SmartWatchState.WATCHED
                SmartRuleOperator.IS_FALSE -> ctx.watchState != SmartWatchState.WATCHED
                else -> false
            }
            SmartRuleField.KIND -> {
                if (rule.operator != SmartRuleOperator.EQUALS) return false
                val wanted = kindOfValue(value) ?: return false
                ctx.item.kind == wanted
            }
            SmartRuleField.ADDED_WITHIN_DAYS -> {
                if (rule.operator != SmartRuleOperator.WITHIN_DAYS) return false
                val days = value.toDoubleOrNull() ?: return false
                if (days < 0.0 || ctx.lastActivityMs <= 0L) return false
                nowMs - ctx.lastActivityMs <= days * DAY_MS
            }
            SmartRuleField.RUNTIME_MAX_MIN -> {
                val runtime = ctx.runtimeMinutes ?: return false
                val target = value.toDoubleOrNull() ?: return false
                when (rule.operator) {
                    SmartRuleOperator.LTE -> runtime <= target
                    SmartRuleOperator.GTE -> runtime >= target
                    SmartRuleOperator.EQUALS -> runtime.toDouble() == target
                    else -> false
                }
            }
            SmartRuleField.HAS_RESUME -> when (rule.operator) {
                SmartRuleOperator.IS_TRUE -> ctx.hasResume
                SmartRuleOperator.IS_FALSE -> !ctx.hasResume
                SmartRuleOperator.EQUALS -> when (value.lowercase(Locale.ROOT)) {
                    "true", "1", "yes" -> ctx.hasResume
                    "false", "0", "no" -> !ctx.hasResume
                    else -> false
                }
                else -> false
            }
        }
    }

    private fun itemKeys(item: MediaItem): Set<String> = buildSet {
        item.id.trim().takeIf { it.isNotBlank() }?.let { add(it) }
        item.imdbId?.trim()?.takeIf { it.isNotBlank() }?.let { add(it) }
    }

    private fun hasResume(entry: HistoryEntry): Boolean =
        !entry.isNextUp &&
            entry.positionMs > RESUME_MIN_POSITION_MS &&
            entry.progress < HISTORY_COMPLETED_PROGRESS

    private fun deriveWatchState(
        item: MediaItem,
        history: HistoryEntry?,
        record: WatchedMediaRecord?,
        explicitWatched: Boolean,
    ): SmartWatchState {
        if (explicitWatched) return SmartWatchState.WATCHED
        if (record != null) {
            if (item.kind == MediaKind.SERIES) {
                if (record.isCompleted) return SmartWatchState.WATCHED
                if (record.watchedEpisodesCount > 0) return SmartWatchState.IN_PROGRESS
            } else {
                // Non-series records are only created for plays (isCompleted
                // is unconditionally true for them in Models.kt).
                return SmartWatchState.WATCHED
            }
        }
        if (history != null) {
            if (item.kind != MediaKind.SERIES && history.progress >= HISTORY_COMPLETED_PROGRESS) {
                return SmartWatchState.WATCHED
            }
            if (hasResume(history) || history.isNextUp) return SmartWatchState.IN_PROGRESS
        }
        return SmartWatchState.UNWATCHED
    }

    private fun parseItemRating(raw: String?): Double? {
        val candidate = raw?.trim()?.substringBefore('/')?.trim() ?: return null
        val value = candidate.toDoubleOrNull() ?: return null
        return value.takeIf { it > 0.0 && it <= 10.0 }
    }

    private fun parseRuntimeMinutes(raw: String?): Int? {
        val text = raw?.trim()?.takeIf { it.isNotBlank() } ?: return null
        val hours = runtimeHoursRegex.find(text)?.groupValues?.get(1)?.toIntOrNull()
        val minutes = runtimeMinutesRegex.find(text)?.groupValues?.get(1)?.toIntOrNull()
        if (hours != null || minutes != null) {
            return (hours ?: 0) * 60 + (minutes ?: 0)
        }
        val plain = runtimePlainRegex.matchEntire(text)?.groupValues?.get(1)?.toDoubleOrNull()
            ?: return null
        return plain.toInt().takeIf { it > 0 }
    }

    private fun normalizeWatchValue(value: String): String =
        value.trim().lowercase(Locale.ROOT).replace("_", "").replace("-", "").replace(" ", "")

    private fun kindOfValue(value: String): MediaKind? =
        when (value.trim().lowercase(Locale.ROOT)) {
            "movie", "movies", "film" -> MediaKind.MOVIE
            "series", "tv", "show", "shows" -> MediaKind.SERIES
            "unknown" -> MediaKind.UNKNOWN
            else -> runCatching {
                MediaKind.valueOf(value.trim().uppercase(Locale.ROOT))
            }.getOrNull()
        }
}
