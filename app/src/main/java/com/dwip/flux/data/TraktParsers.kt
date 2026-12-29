package com.dwip.flux.data

import com.dwip.flux.data.MediaItem
import com.dwip.flux.data.MediaKind

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.util.Locale

internal fun TraktClient.extractPrimaryId(ids: JSONObject?): String? {
    if (ids == null) return null
    val imdb = ids.optString("imdb").takeIf { it.isNotBlank() && it != "null" }
    if (imdb != null) return imdb
    val tmdb = ids.optTolerantInt("tmdb", 0).takeIf { it > 0 }
    if (tmdb != null) return "tmdb:$tmdb"
    val trakt = ids.optTolerantInt("trakt", 0).takeIf { it > 0 }
    if (trakt != null) return "trakt:$trakt"
    return null
}


internal fun TraktClient.parseHiddenShowsJson(raw: String): Set<String> {
    val set = mutableSetOf<String>()
    runCatching {
        val arr = JSONArray(raw)
        for (i in 0 until arr.length()) {
            val ids = arr.optJSONObject(i)?.optJSONObject("show")?.optJSONObject("ids")
            extractPrimaryId(ids)?.let { set += it }
        }
    }
    return set
}

internal fun TraktClient.parseWatchedMoviesJson(raw: String): Set<String> {
    val set = mutableSetOf<String>()
    runCatching {
        val arr = JSONArray(raw)
        for (i in 0 until arr.length()) {
            val id = extractPrimaryId(arr.optJSONObject(i)?.optJSONObject("movie")?.optJSONObject("ids"))
            if (!id.isNullOrBlank()) set += id
        }
    }
    return set
}

internal fun TraktClient.parseWatchedShowsJson(raw: String): Map<String, Set<String>> {
    val map = mutableMapOf<String, MutableSet<String>>()
    runCatching {
        val arr = JSONArray(raw)
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val showKey = extractPrimaryId(obj.optJSONObject("show")?.optJSONObject("ids")) ?: continue
            val seasonsArr = obj.optJSONArray("seasons") ?: continue
            val eps = map.getOrPut(showKey) { mutableSetOf() }
            for (sIdx in 0 until seasonsArr.length()) {
                val sObj = seasonsArr.optJSONObject(sIdx) ?: continue
                val sNum = sObj.optTolerantInt("number", -1)
                if (sNum <= 0) continue
                val eArr = sObj.optJSONArray("episodes") ?: continue
                for (eIdx in 0 until eArr.length()) {
                    val eNum = eArr.optJSONObject(eIdx)?.optTolerantInt("number", -1) ?: -1
                    if (eNum > 0) {
                        eps += formatEpisodeKey(sNum, eNum)
                    }
                }
            }
        }
    }
    return map.mapValues { it.value.toSet() }
}

internal fun TraktClient.parseWatchedMovieRecords(raw: String): List<WatchedMediaRecord> {
    val out = mutableListOf<WatchedMediaRecord>()
    runCatching {
        val arr = JSONArray(raw)
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val mObj = obj.optJSONObject("movie") ?: continue
            val item = traktMediaToItem(mObj, MediaKind.MOVIE) ?: continue
            val runtime = mObj.optTolerantInt("runtime", 105).coerceAtLeast(1)
            val plays = obj.optTolerantInt("plays", 1).coerceAtLeast(1)
            val ts = parseIsoMs(obj.optString("last_watched_at"))
            out += WatchedMediaRecord(
                item = item,
                plays = plays,
                watchedEpisodesCount = 1,
                totalEpisodesCount = 1,
                runtimeMinutes = runtime,
                lastWatchedAtMs = ts,
            )
        }
    }
    return out
}

internal fun TraktClient.parseWatchedShowRecords(raw: String): List<WatchedMediaRecord> {
    val out = mutableListOf<WatchedMediaRecord>()
    runCatching {
        val arr = JSONArray(raw)
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val sObj = obj.optJSONObject("show") ?: continue
            val item = traktMediaToItem(sObj, MediaKind.SERIES) ?: continue
            val epRuntime = sObj.optTolerantInt("runtime", 42).coerceAtLeast(1)
            val aired = sObj.optTolerantInt("aired_episodes", 0)
            val seasonsArr = obj.optJSONArray("seasons")
            var watchedEps = 0
            if (seasonsArr != null) {
                for (sIdx in 0 until seasonsArr.length()) {
                    watchedEps += seasonsArr.optJSONObject(sIdx)?.optJSONArray("episodes")?.length() ?: 0
                }
            }
            val ts = parseIsoMs(obj.optString("last_watched_at"))
            out += WatchedMediaRecord(
                item = item,
                plays = obj.optTolerantInt("plays", watchedEps).coerceAtLeast(watchedEps),
                watchedEpisodesCount = watchedEps,
                totalEpisodesCount = aired,
                runtimeMinutes = epRuntime * watchedEps.coerceAtLeast(1),
                lastWatchedAtMs = ts,
            )
        }
    }
    return out
}

/**
 * NuvioTV-style Ongoing Continue Watching seed generator: for any show with >=1 watched episode
 * and < aired_episodes (and not hidden), synthesizes a Next-Up Continue Watching card after
 * the highest watched (season, episode) so ongoing series always appear on the Home screen.
 */
internal fun TraktClient.parseOngoingShowSeeds(
    rawShowsJson: String,
    hiddenShowIds: Set<String> = emptySet(),
): List<HistoryEntry> {
    val out = mutableListOf<HistoryEntry>()
    runCatching {
        val arr = JSONArray(rawShowsJson)
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val sObj = obj.optJSONObject("show") ?: continue
            val item = traktMediaToItem(sObj, MediaKind.SERIES) ?: continue
            if (item.id in hiddenShowIds || item.imdbId in hiddenShowIds) continue

            val aired = sObj.optTolerantInt("aired_episodes", 0)
            val seasonsArr = obj.optJSONArray("seasons") ?: continue
            var watchedEps = 0
            var maxSeason = 0
            var maxEp = 0
            var maxEpTs = 0L
            for (sIdx in 0 until seasonsArr.length()) {
                val sItem = seasonsArr.optJSONObject(sIdx) ?: continue
                val sNum = sItem.optTolerantInt("number", 0)
                if (sNum <= 0) continue
                val eArr = sItem.optJSONArray("episodes") ?: continue
                for (eIdx in 0 until eArr.length()) {
                    val eItem = eArr.optJSONObject(eIdx) ?: continue
                    val eNum = eItem.optTolerantInt("number", 0)
                    if (eNum > 0) {
                        watchedEps++
                        if (sNum > maxSeason || (sNum == maxSeason && eNum > maxEp)) {
                            maxSeason = sNum
                            maxEp = eNum
                        }
                        val ts = parseIsoMs(eItem.optString("last_watched_at"))
                        if (ts > maxEpTs) maxEpTs = ts
                    }
                }
            }
            if (watchedEps <= 0 || (aired > 0 && watchedEps >= aired) || maxSeason <= 0) continue
            val nextEp = maxEp + 1
            val lastTs = maxOf(maxEpTs, parseIsoMs(obj.optString("last_watched_at")))
            out += HistoryEntry(
                item = item,
                positionMs = 0L,
                durationMs = 0L,
                updatedAt = lastTs,
                episodeLabel = "S$maxSeason E$nextEp",
                isNextUp = true,
                season = maxSeason,
                episode = nextEp,
            )
        }
    }
    return out.sortedByDescending { it.updatedAt }
}

internal fun TraktClient.mergePlaybackAndOngoingSeeds(
    playback: List<HistoryEntry>,
    ongoingSeeds: List<HistoryEntry>,
): List<HistoryEntry> {
    val byKey = LinkedHashMap<String, HistoryEntry>()
    for (p in playback.sortedByDescending { it.updatedAt }) {
        val key = p.item.imdbId ?: p.item.id
        byKey.putIfAbsent(key, p)
    }
    for (seed in ongoingSeeds.sortedByDescending { it.updatedAt }) {
        val key = seed.item.imdbId ?: seed.item.id
        byKey.putIfAbsent(key, seed)
    }
    return byKey.values.sortedByDescending { it.updatedAt }
}

internal fun TraktClient.parseIsoMs(iso: String?): Long {
    if (iso.isNullOrBlank()) return System.currentTimeMillis()
    return runCatching { java.time.Instant.parse(iso).toEpochMilli() }.getOrElse { System.currentTimeMillis() }
}

internal fun TraktClient.parseWatchlistJson(raw: String): List<MediaItem> {
    val out = mutableListOf<MediaItem>()
    runCatching {
        val arr = JSONArray(raw)
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val type = obj.optString("type")
            val mediaObj = obj.optJSONObject(if (type == "show") "show" else "movie") ?: continue
            val item = traktMediaToItem(mediaObj, if (type == "show") MediaKind.SERIES else MediaKind.MOVIE) ?: continue
            out += item
        }
    }
    return out
}

internal fun TraktClient.parseRatingsJson(raw: String): Map<String, Int> {
    val map = mutableMapOf<String, Int>()
    runCatching {
        val arr = JSONArray(raw)
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val rating = obj.optTolerantInt("rating", 0)
            if (rating !in 1..10) continue
            val type = obj.optString("type")
            val idKey = extractPrimaryId(obj.optJSONObject(if (type == "show") "show" else "movie")?.optJSONObject("ids")) ?: continue
            map[idKey] = rating
        }
    }
    return map
}

internal fun TraktClient.parsePlaybackJson(raw: String): List<HistoryEntry> {
    val out = mutableListOf<HistoryEntry>()
    runCatching {
        val arr = JSONArray(raw)
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val progressPct = obj.optTolerantDouble("progress", 0.0).toFloat()
            if (progressPct < 1f || progressPct >= 95f) continue
            val type = obj.optString("type")
            val isEp = type == "episode"
            val parent = if (isEp) obj.optJSONObject("show") else obj.optJSONObject("movie")
            val item = parent?.let { traktMediaToItem(it, if (isEp) MediaKind.SERIES else MediaKind.MOVIE) } ?: continue
            val epObj = if (isEp) obj.optJSONObject("episode") else null
            val sNum = epObj?.optTolerantInt("season", 0)?.takeIf { it > 0 }
            val eNum = epObj?.optTolerantInt("number", 0)?.takeIf { it > 0 }
            val epTitle = epObj?.optString("title")?.takeIf { it.isNotBlank() && it != "null" }
            val epLabel = if (sNum != null && eNum != null) "S${sNum} E${eNum}" else null
            val durMs = (obj.optJSONObject(if (isEp) "episode" else "movie")?.optTolerantInt("runtime", 0) ?: 0).let {
                if (it > 0) it * 60_000L else if (isEp) 45 * 60_000L else 110 * 60_000L
            }
            val posMs = ((progressPct / 100f) * durMs).toLong().coerceAtLeast(10_000L)
            val pausedMs = parseIsoMs(obj.optString("paused_at"))
            out += HistoryEntry(
                item = item,
                positionMs = posMs,
                durationMs = durMs,
                updatedAt = pausedMs - i,
                episodeLabel = epLabel,
                isNextUp = false,
                season = sNum,
                episode = eNum,
                episodeTitle = epTitle,
            )
        }
    }
    return out.sortedByDescending { it.updatedAt }
}

internal fun TraktClient.traktMediaToItem(obj: JSONObject, kind: MediaKind): MediaItem? {
    val ids = obj.optJSONObject("ids") ?: return null
    val primaryId = extractPrimaryId(ids) ?: return null
    val imdb = ids.optString("imdb").takeIf { it.startsWith("tt") }
    val title = obj.optString("title").takeIf { it.isNotBlank() } ?: return null
    val year = obj.optTolerantInt("year", 0).takeIf { it > 1900 }?.toString()
    val rating = obj.optTolerantDouble("rating", 0.0).takeIf { it > 0.0 }?.let { String.format(java.util.Locale.US, "%.1f", it) }
    val overview = obj.optString("overview").takeIf { it.isNotBlank() && it != "null" }
    val runtime = obj.optTolerantInt("runtime", 0).takeIf { it > 0 }?.let { Util.formatRuntimeMinutes(it) }
    val cert = obj.optString("certification").takeIf { it.isNotBlank() && it != "null" }
    val genresArr = obj.optJSONArray("genres")
    val genres = if (genresArr != null) {
        (0 until genresArr.length()).mapNotNull { genresArr.optString(it).takeIf { g -> g.isNotBlank() }?.replaceFirstChar(Char::uppercase) }
    } else emptyList()

    return MediaItem(
        id = primaryId,
        title = title,
        poster = imdb?.let { "https://images.metahub.space/poster/medium/$it/img" },
        source = SourceId.CINEMETA,
        year = year,
        kind = kind,
        backdrop = imdb?.let { "https://images.metahub.space/background/medium/$it/img" },
        logo = imdb?.let { "https://images.metahub.space/logo/medium/$it/img" },
        rating = rating,
        genres = genres,
        overview = overview,
        imdbId = imdb,
        runtime = runtime,
        certification = cert,
    )
}

fun TraktClient.formatEpisodeKey(season: Int, episode: Int): String =
    "S${season.toString().padStart(2, '0')}E${episode.toString().padStart(2, '0')}"


internal fun TraktClient.buildMediaPayload(kind: MediaKind, idsObj: JSONObject, season: Int?, episode: Int?): JSONObject {
    val root = JSONObject()
    if (kind == MediaKind.SERIES && season != null && episode != null) {
        val epObj = JSONObject().put("number", episode)
        val seaObj = JSONObject().put("number", season).put("episodes", JSONArray().put(epObj))
        val showObj = JSONObject().put("ids", idsObj).put("seasons", JSONArray().put(seaObj))
        root.put("shows", JSONArray().put(showObj))
    } else {
        val key = if (kind == MediaKind.SERIES) "shows" else "movies"
        root.put(key, JSONArray().put(JSONObject().put("ids", idsObj)))
    }
    return root
}
