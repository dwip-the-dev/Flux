package com.dwip.flux.data

import android.content.Context
import android.content.SharedPreferences

class Prefs(context: Context) {
    private val prefs: SharedPreferences =
        context.getSharedPreferences("flux_prefs", Context.MODE_PRIVATE)

    var hdhubBaseUrl: String
        get() = prefs.getString(KEY_HDHUB_BASE, "").orEmpty()
        set(value) {
            prefs.edit().putString(KEY_HDHUB_BASE, normalizeBase(value)).apply()
            Hdhub4uSource.setOverrideBase(normalizeBase(value))
        }

    var fourKBaseUrl: String
        get() = prefs.getString(KEY_FOURK_BASE, "").orEmpty()
        set(value) {
            prefs.edit().putString(KEY_FOURK_BASE, normalizeBase(value)).apply()
            FourKhdhubSource.setOverrideBase(normalizeBase(value))
        }

    var ytsBaseUrl: String
        get() = prefs.getString(KEY_YTS_BASE, "").orEmpty()
        set(value) {
            prefs.edit().putString(KEY_YTS_BASE, normalizeBase(value)).apply()
            YtsSource.setOverrideBase(normalizeBase(value))
        }

    var knabenBaseUrl: String
        get() = prefs.getString(KEY_KNABEN_BASE, "").orEmpty()
        set(value) {
            prefs.edit().putString(KEY_KNABEN_BASE, normalizeBase(value)).apply()
            KnabenSource.setOverrideBase(normalizeBase(value))
        }

    var autoPlayBest: Boolean
        get() = prefs.getBoolean(KEY_AUTO_PLAY, true)
        set(value) = prefs.edit().putBoolean(KEY_AUTO_PLAY, value).apply()

    /**
     * Source labels (e.g. "HDHub4u", an addon/plugin name) whose streams are
     * boosted ahead of the sorted order. Empty (the default) means no boost.
     * Labels are stored trimmed with blanks dropped; matching elsewhere is
     * case-insensitive and per "·"-separated segment of a merged label.
     */
    var preferredSourceLabels: Set<String>
        get() = prefs.getStringSet(KEY_PREFERRED_SOURCE_LABELS, emptySet())
            ?.map { it.trim() }
            ?.filter { it.isNotBlank() }
            ?.toSet() ?: emptySet()
        set(value) = prefs.edit()
            .putStringSet(
                KEY_PREFERRED_SOURCE_LABELS,
                value.map { it.trim() }.filter { it.isNotBlank() }.toSet(),
            )
            .apply()

    /** Preferred subtitle language code (default "en"); blank resets to "en". */
    var preferredSubtitleLanguage: String
        get() = prefs.getString(KEY_PREFERRED_SUBTITLE_LANG, "en").orEmpty()
            .trim().lowercase().ifBlank { "en" }
        set(value) = prefs.edit()
            .putString(KEY_PREFERRED_SUBTITLE_LANG, value.trim().lowercase().ifBlank { "en" })
            .apply()

    /**
     * Stremio-style stream filter rules: comma-separated substrings, matched
     * case-insensitively against a stream's label+quality+sourceLabel. A
     * stream must contain at least one include term (when non-blank) and no
     * exclude term. Stored verbatim apart from outer trimming.
     */
    var streamIncludeText: String
        get() = prefs.getString(KEY_STREAM_INCLUDE_TEXT, "").orEmpty()
        set(value) = prefs.edit().putString(KEY_STREAM_INCLUDE_TEXT, value.trim()).apply()

    var streamExcludeText: String
        get() = prefs.getString(KEY_STREAM_EXCLUDE_TEXT, "").orEmpty()
        set(value) = prefs.edit().putString(KEY_STREAM_EXCLUDE_TEXT, value.trim()).apply()

    /**
     * Safe Mode (default off): skip the crash-prone Nuvio/CloudStream plugin
     * jobs during stream fetches; addons, indexers and direct sources still run.
     */
    var safeModeEnabled: Boolean
        get() = prefs.getBoolean(KEY_SAFE_MODE_ENABLED, false)
        set(value) = prefs.edit().putBoolean(KEY_SAFE_MODE_ENABLED, value).apply()

    var appUpdateEnabled: Boolean
        get() = prefs.getBoolean(KEY_APP_UPDATE_ENABLED, true)
        set(value) = prefs.edit().putBoolean(KEY_APP_UPDATE_ENABLED, value).apply()

    var appUpdateChannel: String
        get() = prefs.getString(KEY_APP_UPDATE_CHANNEL, "stable").orEmpty().trim().lowercase()
            .takeIf { it == "beta" } ?: "stable"
        set(value) {
            val normalized = value.trim().lowercase().takeIf { it == "beta" } ?: "stable"
            prefs.edit().putString(KEY_APP_UPDATE_CHANNEL, normalized).apply()
        }

    var appUpdateDismissedVersion: String
        get() = prefs.getString(KEY_APP_UPDATE_DISMISSED_VERSION, "").orEmpty()
        set(value) = prefs.edit().putString(KEY_APP_UPDATE_DISMISSED_VERSION, value.trim()).apply()

    var appUpdateLastCheckAtMs: Long
        get() = prefs.getLong(KEY_APP_UPDATE_LAST_CHECK_AT, 0L)
        set(value) = prefs.edit().putLong(KEY_APP_UPDATE_LAST_CHECK_AT, value).apply()

    var episodeReleaseNotificationsEnabled: Boolean
        get() = prefs.getBoolean(KEY_EPISODE_RELEASE_NOTIFICATIONS_ENABLED, true)
        set(value) = prefs.edit().putBoolean(KEY_EPISODE_RELEASE_NOTIFICATIONS_ENABLED, value).apply()

    var episodeNotifiedKeys: MutableSet<String>
        get() = prefs.getStringSet(KEY_EPISODE_NOTIFIED_KEYS, emptySet())?.toMutableSet() ?: mutableSetOf()
        set(value) = prefs.edit().putStringSet(KEY_EPISODE_NOTIFIED_KEYS, value.toMutableSet()).apply()

    var episodeLastCheckAtMs: Long
        get() = prefs.getLong(KEY_EPISODE_LAST_CHECK_AT, 0L)
        set(value) = prefs.edit().putLong(KEY_EPISODE_LAST_CHECK_AT, value).apply()

    var engineMode: PlaybackEngineMode
        get() = PlaybackEngineMode.from(prefs.getString(KEY_ENGINE_MODE, null))
        set(value) = prefs.edit().putString(KEY_ENGINE_MODE, value.key).apply()

    var themePreset: FluxThemePreset
        get() = FluxThemePreset.from(prefs.getString(KEY_THEME_PRESET, null))
        set(value) = prefs.edit().putString(KEY_THEME_PRESET, value.key).apply()

    var subtitleStyle: SubtitleStyleConfig
        get() = SubtitleStyleConfig(
            fontSizeSp = prefs.getFloat(KEY_SUB_FONT_SIZE, 20f).coerceIn(14f, 34f),
            textColorHex = prefs.getLong(KEY_SUB_COLOR, 0xFFFFFFFFL),
            backgroundOpacity = prefs.getFloat(KEY_SUB_BG_ALPHA, 0.45f).coerceIn(0f, 0.85f),
            edgeStyle = SubtitleEdgeStyle.from(prefs.getString(KEY_SUB_EDGE, null)),
            fontStyle = SubtitleFontStyle.from(prefs.getString(KEY_SUB_FONT, null)),
            bottomPaddingDp = prefs.getFloat(KEY_SUB_BOTTOM_PAD, 32f).coerceIn(12f, 76f),
            bold = prefs.getBoolean(KEY_SUB_BOLD, false),
        )
        set(value) = prefs.edit()
            .putFloat(KEY_SUB_FONT_SIZE, value.fontSizeSp.coerceIn(14f, 34f))
            .putLong(KEY_SUB_COLOR, value.textColorHex)
            .putFloat(KEY_SUB_BG_ALPHA, value.backgroundOpacity.coerceIn(0f, 0.85f))
            .putString(KEY_SUB_EDGE, value.edgeStyle.key)
            .putFloat(KEY_SUB_BOTTOM_PAD, value.bottomPaddingDp.coerceIn(12f, 76f))
            .putBoolean(KEY_SUB_BOLD, value.bold)
            .putString(KEY_SUB_FONT, value.fontStyle.key)
            .apply()

    var playerAudioConfig: PlayerAudioConfig
        get() = PlayerAudioConfig(
            delayMs = prefs.getInt(KEY_PLAYER_AUDIO_DELAY_MS, 0),
            nightMode = prefs.getBoolean(KEY_PLAYER_AUDIO_NIGHT_MODE, false),
        )
        set(value) = prefs.edit()
            .putInt(KEY_PLAYER_AUDIO_DELAY_MS, value.delayMs)
            .putBoolean(KEY_PLAYER_AUDIO_NIGHT_MODE, value.nightMode)
            .apply()

    private fun pKey(base: String): String =
        if (activeProfileId == "main" || activeProfileId.isBlank()) base else "p_${activeProfileId}_$base"

    var activeProfileId: String
        get() = prefs.getString(KEY_ACTIVE_PROFILE, "main").orEmpty().ifBlank { "main" }
        set(value) = prefs.edit().putString(KEY_ACTIVE_PROFILE, value.trim().ifBlank { "main" }).apply()

    fun getProfiles(): List<HouseholdProfile> =
        HouseholdProfile.listFromJson(prefs.getString(KEY_PROFILES, null))

    fun saveProfiles(list: List<HouseholdProfile>) {
        val nonEmpty = list.ifEmpty { HouseholdProfile.defaultProfiles() }
        prefs.edit().putString(KEY_PROFILES, HouseholdProfile.listToJson(nonEmpty)).apply()
    }

    val activeProfile: HouseholdProfile
        get() = getProfiles().firstOrNull { it.id == activeProfileId } ?: getProfiles().first()

    fun switchProfile(targetProfileId: String): HouseholdProfile {
        val currentList = getProfiles().toMutableList()
        val oldIdx = currentList.indexOfFirst { it.id == activeProfileId }
        if (oldIdx >= 0) {
            currentList[oldIdx] = currentList[oldIdx].copy(
                traktClientId = traktClientId,
                traktClientSecret = traktClientSecret,
                traktAccessToken = traktAccessToken,
                traktRefreshToken = traktRefreshToken,
                traktUsername = traktUsername,
                simklClientId = simklClientId,
                simklAccessToken = simklAccessToken,
            )
            saveProfiles(currentList)
        }
        val target = currentList.firstOrNull { it.id == targetProfileId } ?: currentList.first()
        activeProfileId = target.id
        return target
    }

    var hasCompletedOnboarding: Boolean
        get() = prefs.getBoolean(KEY_ONBOARDED, false)
        set(value) = prefs.edit().putBoolean(KEY_ONBOARDED, value).apply()

    fun getWatchedRecords(): List<WatchedMediaRecord> =
        WatchedMediaRecord.listFromJson(prefs.getString(pKey(KEY_WATCHED_RECORDS), null))
            .sortedByDescending { it.lastWatchedAtMs }

    fun saveWatchedRecords(records: List<WatchedMediaRecord>): List<WatchedMediaRecord> {
        val sorted = records.distinctBy { it.item.imdbId ?: it.item.id }
            .sortedByDescending { it.lastWatchedAtMs }
            .take(500)
        prefs.edit().putString(pKey(KEY_WATCHED_RECORDS), WatchedMediaRecord.listToJson(sorted)).apply()
        return sorted
    }

    fun upsertWatchedRecord(record: WatchedMediaRecord): List<WatchedMediaRecord> {
        val key = record.item.imdbId ?: record.item.id
        val current = getWatchedRecords().filterNot { (it.item.imdbId ?: it.item.id) == key }.toMutableList()
        current.add(0, record)
        return saveWatchedRecords(current)
    }

    fun removeWatchedRecord(id: String): List<WatchedMediaRecord> {
        val updated = getWatchedRecords().filterNot { it.item.id == id || it.item.imdbId == id }
        return saveWatchedRecords(updated)
    }

    var tmdbApiKey: String
        get() = prefs.getString(KEY_TMDB_API_KEY, "").orEmpty()
        set(value) = prefs.edit().putString(KEY_TMDB_API_KEY, value.trim()).apply()

    var archiveSourceEnabled: Boolean
        get() = prefs.getBoolean(KEY_ARCHIVE_SOURCE_ENABLED, true)
        set(value) = prefs.edit().putBoolean(KEY_ARCHIVE_SOURCE_ENABLED, value).apply()

    var tmdbSourceEnabled: Boolean
        get() = prefs.getBoolean(KEY_TMDB_SOURCE_ENABLED, false)
        set(value) = prefs.edit().putBoolean(KEY_TMDB_SOURCE_ENABLED, value).apply()

    var ytsSourceEnabled: Boolean
        get() = prefs.getBoolean(KEY_YTS_SOURCE_ENABLED, false)
        set(value) = prefs.edit().putBoolean(KEY_YTS_SOURCE_ENABLED, value).apply()

    var knabenSourceEnabled: Boolean
        get() = prefs.getBoolean(KEY_KNABEN_SOURCE_ENABLED, false)
        set(value) = prefs.edit().putBoolean(KEY_KNABEN_SOURCE_ENABLED, value).apply()

    var genericSitesJson: String
        get() = prefs.getString(KEY_GENERIC_SITES_JSON, "").orEmpty()
        set(value) = prefs.edit().putString(KEY_GENERIC_SITES_JSON, value).apply()

    var auddApiToken: String
        get() = prefs.getString(KEY_AUDD_API_TOKEN, "").orEmpty()
        set(value) = prefs.edit().putString(KEY_AUDD_API_TOKEN, value.trim()).apply()

    fun syncSources() {
        Hdhub4uSource.setOverrideBase(hdhubBaseUrl)
        FourKhdhubSource.setOverrideBase(fourKBaseUrl)
        YtsSource.setOverrideBase(ytsBaseUrl)
        KnabenSource.setOverrideBase(knabenBaseUrl)
    }

    fun getWatchlist(): List<MediaItem> =
        MediaItem.listFromJson(prefs.getString(pKey(KEY_WATCHLIST), null))

    fun toggleWatchlist(item: MediaItem): List<MediaItem> {
        val current = getWatchlist().toMutableList()
        val existingIdx = current.indexOfFirst { it.id == item.id }
        if (existingIdx >= 0) {
            current.removeAt(existingIdx)
        } else {
            current.add(0, item)
        }
        val trimmed = current.take(100)
        prefs.edit().putString(pKey(KEY_WATCHLIST), MediaItem.listToJson(trimmed)).apply()
        return trimmed
    }

    fun replaceWatchlist(items: List<MediaItem>): List<MediaItem> {
        val trimmed = items.take(150)
        prefs.edit().putString(pKey(KEY_WATCHLIST), MediaItem.listToJson(trimmed)).apply()
        return trimmed
    }

    /**
     * Subscribed series keys (`imdbId ?: id` of the subscribed item), distinct
     * from the watchlist: subscriptions only drive new-episode notifications
     * (see EpisodeReleaseNotifier). Profile-scoped like watchlist/history.
     */
    var subscribedSeriesKeys: Set<String>
        get() = prefs.getStringSet(pKey(KEY_SUBSCRIBED_SERIES), emptySet())
            ?.map { it.trim() }
            ?.filter { it.isNotBlank() }
            ?.toSet() ?: emptySet()
        set(value) = prefs.edit()
            .putStringSet(
                pKey(KEY_SUBSCRIBED_SERIES),
                value.map { it.trim() }.filter { it.isNotBlank() }.toSet(),
            )
            .apply()

    fun getWatchedIds(): Set<String> =
        prefs.getStringSet(pKey(KEY_WATCHED_IDS), emptySet())?.toSet() ?: emptySet()

    fun setWatchedId(id: String, watched: Boolean): Set<String> {
        val next = getWatchedIds().toMutableSet()
        if (watched) next.add(id) else next.remove(id)
        prefs.edit().putStringSet(pKey(KEY_WATCHED_IDS), next).apply()
        return next
    }

    fun replaceWatchedIds(ids: Set<String>): Set<String> {
        prefs.edit().putStringSet(pKey(KEY_WATCHED_IDS), ids).apply()
        return ids
    }

    fun getWatchedEpisodes(): Map<String, Set<String>> {
        val raw = prefs.getString(pKey(KEY_WATCHED_EPISODES), null) ?: return emptyMap()
        return runCatching {
            val obj = org.json.JSONObject(raw)
            buildMap {
                obj.keys().forEachRemaining { seriesId ->
                    val arr = obj.optJSONArray(seriesId) ?: return@forEachRemaining
                    val set = (0 until arr.length()).mapNotNull { arr.optString(it).takeIf { s -> s.isNotBlank() } }.toSet()
                    if (set.isNotEmpty()) put(seriesId, set)
                }
            }
        }.getOrDefault(emptyMap())
    }

    fun setEpisodeWatched(seriesId: String, epKey: String, watched: Boolean): Map<String, Set<String>> {
        val next = getWatchedEpisodes().mapValues { it.value.toMutableSet() }.toMutableMap()
        val set = next.getOrPut(seriesId) { mutableSetOf() }
        if (watched) set.add(epKey) else set.remove(epKey)
        if (set.isEmpty()) next.remove(seriesId)
        val out = next.mapValues { it.value.toSet() }
        saveWatchedEpisodes(out)
        return out
    }

    fun saveWatchedEpisodes(map: Map<String, Set<String>>) {
        val root = org.json.JSONObject()
        map.forEach { (k, v) -> root.put(k, org.json.JSONArray(v.toList())) }
        prefs.edit().putString(pKey(KEY_WATCHED_EPISODES), root.toString()).apply()
    }

    fun getUserRatings(): Map<String, Int> {
        val raw = prefs.getString(pKey(KEY_USER_RATINGS), null) ?: return emptyMap()
        return runCatching {
            val obj = org.json.JSONObject(raw)
            buildMap {
                obj.keys().forEachRemaining { k ->
                    val v = obj.optInt(k, 0)
                    if (v in 1..10) put(k, v)
                }
            }
        }.getOrDefault(emptyMap())
    }

    fun setUserRating(id: String, rating10: Int): Map<String, Int> {
        val next = getUserRatings().toMutableMap()
        if (rating10 <= 0) next.remove(id) else next[id] = rating10.coerceIn(1, 10)
        saveUserRatings(next)
        return next
    }

    fun saveUserRatings(map: Map<String, Int>) {
        val obj = org.json.JSONObject()
        map.forEach { (k, v) -> obj.put(k, v) }
        prefs.edit().putString(pKey(KEY_USER_RATINGS), obj.toString()).apply()
    }

    fun getHistory(): List<HistoryEntry> =
        HistoryEntry.listFromJson(prefs.getString(pKey(KEY_HISTORY), null))
            .sortedByDescending { it.updatedAt }

    fun saveHistoryEntry(entry: HistoryEntry): List<HistoryEntry> {
        val current = getHistory().toMutableList()
        current.removeAll { it.item.id == entry.item.id }
        current.add(0, entry)
        val trimmed = current.take(50)
        prefs.edit().putString(pKey(KEY_HISTORY), HistoryEntry.listToJson(trimmed)).apply()
        return trimmed
    }

    fun replaceHistory(items: List<HistoryEntry>): List<HistoryEntry> {
        val trimmed = items.sortedByDescending { it.updatedAt }.take(50)
        prefs.edit().putString(pKey(KEY_HISTORY), HistoryEntry.listToJson(trimmed)).apply()
        return trimmed
    }

    fun saveHistory(
        item: MediaItem,
        positionMs: Long,
        durationMs: Long,
        episodeLabel: String? = null,
    ): List<HistoryEntry> {
        if (positionMs < 5_000L && durationMs <= 0L) return getHistory()
        val current = getHistory().toMutableList()
        current.removeAll { it.item.id == item.id }
        current.add(
            0,
            HistoryEntry(
                item = item,
                positionMs = positionMs.coerceAtLeast(0L),
                durationMs = durationMs.coerceAtLeast(0L),
                updatedAt = System.currentTimeMillis(),
                episodeLabel = episodeLabel,
            ),
        )
        val trimmed = current.take(50)
        prefs.edit().putString(pKey(KEY_HISTORY), HistoryEntry.listToJson(trimmed)).apply()
        return trimmed
    }

    fun removeHistory(itemId: String): List<HistoryEntry> {
        val updated = getHistory().filterNot { it.item.id == itemId }
        prefs.edit().putString(pKey(KEY_HISTORY), HistoryEntry.listToJson(updated)).apply()
        return updated
    }

    fun clearHistory(): List<HistoryEntry> {
        prefs.edit().remove(pKey(KEY_HISTORY)).apply()
        return emptyList()
    }

    fun clearWatchlist(): List<MediaItem> {
        prefs.edit().remove(pKey(KEY_WATCHLIST)).apply()
        return emptyList()
    }

    data class CachedHome(
        val hero: List<MediaItem>,
        val rows: List<CachedRow>,
    )

    data class CachedRow(
        val id: String,
        val title: String,
        val subtitle: String,
        val category: String,
        val items: List<MediaItem>,
    )

    fun saveHomeCache(hero: List<MediaItem>, rows: List<CachedRow>) {
        runCatching {
            val root = org.json.JSONObject().apply {
                put("savedAt", System.currentTimeMillis())
                put("hero", org.json.JSONArray().apply { hero.forEach { put(it.toJson()) } })
                put(
                    "rows",
                    org.json.JSONArray().apply {
                        rows.forEach { r ->
                            put(
                                org.json.JSONObject().apply {
                                    put("id", r.id)
                                    put("title", r.title)
                                    put("subtitle", r.subtitle)
                                    put("category", r.category)
                                    put("items", org.json.JSONArray().apply { r.items.forEach { put(it.toJson()) } })
                                },
                            )
                        }
                    },
                )
            }
            prefs.edit().putString(KEY_HOME_CACHE, root.toString()).apply()
        }
    }

    fun getHomeCache(): CachedHome? {
        val raw = prefs.getString(KEY_HOME_CACHE, null) ?: return null
        return runCatching {
            val root = org.json.JSONObject(raw)
            val heroArr = root.optJSONArray("hero") ?: org.json.JSONArray()
            val hero = (0 until heroArr.length()).mapNotNull {
                heroArr.optJSONObject(it)?.let(MediaItem::fromJson)
            }
            val rowsArr = root.optJSONArray("rows") ?: org.json.JSONArray()
            val rows = (0 until rowsArr.length()).mapNotNull { i ->
                val o = rowsArr.optJSONObject(i) ?: return@mapNotNull null
                val itemsArr = o.optJSONArray("items") ?: org.json.JSONArray()
                val items = (0 until itemsArr.length()).mapNotNull { j ->
                    itemsArr.optJSONObject(j)?.let(MediaItem::fromJson)
                }
                if (items.isEmpty()) null
                else CachedRow(
                    id = o.optString("id"),
                    title = o.optString("title"),
                    subtitle = o.optString("subtitle"),
                    category = o.optString("category", "ALL"),
                    items = items,
                )
            }
            if (rows.isEmpty()) null else CachedHome(hero = hero, rows = rows)
        }.getOrNull()
    }

    fun getAddons(): List<StremioAddonConfig> {
        val rawV3 = prefs.getString(KEY_ADDONS, null)
        val parsedV3 = StremioAddonConfig.listFromJson(rawV3)
        if (parsedV3.isNotEmpty()) return parsedV3

        // Migrate any user addons from v2 and ensure Torrentio default is present
        val oldV2 = StremioAddonConfig.listFromJson(prefs.getString(KEY_ADDONS_V2, null))
        val defaults = StremioAddonClient.defaultAddons()
        val merged = if (oldV2.isNotEmpty()) {
            val existingIds = oldV2.map { it.id }.toSet()
            defaults.filter { it.id !in existingIds } + oldV2
        } else {
            defaults
        }
        saveAddons(merged)
        return merged
    }

    fun saveAddons(addons: List<StremioAddonConfig>) {
        prefs.edit().putString(KEY_ADDONS, StremioAddonConfig.listToJson(addons)).apply()
    }

    fun getNuvioPlugins(): List<NuvioPluginConfig> =
        NuvioPluginConfig.listFromJson(prefs.getString(KEY_NUVIO_PLUGINS, null))

    fun saveNuvioPlugins(plugins: List<NuvioPluginConfig>) {
        prefs.edit().putString(KEY_NUVIO_PLUGINS, NuvioPluginConfig.listToJson(plugins)).apply()
    }

    var nuvioPluginsEnabled: Boolean
        get() = prefs.getBoolean(KEY_NUVIO_ENABLED, true)
        set(value) = prefs.edit().putBoolean(KEY_NUVIO_ENABLED, value).apply()

    var nuvioGroupByRepo: Boolean
        get() = prefs.getBoolean(KEY_NUVIO_GROUP_BY_REPO, false)
        set(value) = prefs.edit().putBoolean(KEY_NUVIO_GROUP_BY_REPO, value).apply()

    var torrServeUrl: String
        get() = prefs.getString(KEY_TORRSERVE_URL, "").orEmpty()
        set(value) = prefs.edit().putString(KEY_TORRSERVE_URL, normalizeBase(value)).apply()

    var realDebridKey: String
        get() = prefs.getString(KEY_RD_KEY, "").orEmpty()
        set(value) = prefs.edit().putString(KEY_RD_KEY, value.trim()).apply()

    var torBoxKey: String
        get() = prefs.getString(KEY_TORBOX_KEY, "").orEmpty()
        set(value) = prefs.edit().putString(KEY_TORBOX_KEY, value.trim()).apply()

    var allDebridKey: String
        get() = prefs.getString(KEY_AD_KEY, "").orEmpty()
        set(value) = prefs.edit().putString(KEY_AD_KEY, value.trim()).apply()

    var premiumizeKey: String
        get() = prefs.getString(KEY_PREMIUMIZE_KEY, "").orEmpty()
        set(value) = prefs.edit().putString(KEY_PREMIUMIZE_KEY, value.trim()).apply()

    var subdlApiKey: String
        get() = prefs.getString(KEY_SUBDL_API_KEY, "").orEmpty()
        set(value) = prefs.edit().putString(KEY_SUBDL_API_KEY, value.trim()).apply()

    var traktClientId: String
        get() = prefs.getString(pKey(KEY_TRAKT_CLIENT_ID), "").orEmpty()
        set(value) = prefs.edit().putString(pKey(KEY_TRAKT_CLIENT_ID), value.trim()).apply()

    var traktClientSecret: String
        get() = prefs.getString(pKey(KEY_TRAKT_CLIENT_SECRET), "").orEmpty()
        set(value) = prefs.edit().putString(pKey(KEY_TRAKT_CLIENT_SECRET), value.trim()).apply()

    var traktAccessToken: String
        get() = prefs.getString(pKey(KEY_TRAKT_ACCESS_TOKEN), "").orEmpty()
        set(value) = prefs.edit().putString(pKey(KEY_TRAKT_ACCESS_TOKEN), value.trim()).apply()

    var traktRefreshToken: String
        get() = prefs.getString(pKey(KEY_TRAKT_REFRESH_TOKEN), "").orEmpty()
        set(value) = prefs.edit().putString(pKey(KEY_TRAKT_REFRESH_TOKEN), value.trim()).apply()

    var traktUsername: String
        get() = prefs.getString(pKey(KEY_TRAKT_USERNAME), "").orEmpty()
        set(value) = prefs.edit().putString(pKey(KEY_TRAKT_USERNAME), value.trim()).apply()

    var traktOAuthState: String
        get() = prefs.getString(KEY_TRAKT_OAUTH_STATE, "").orEmpty()
        set(value) = prefs.edit().putString(KEY_TRAKT_OAUTH_STATE, value.trim()).apply()

    var traktCodeVerifier: String
        get() = prefs.getString(KEY_TRAKT_CODE_VERIFIER, "").orEmpty()
        set(value) = prefs.edit().putString(KEY_TRAKT_CODE_VERIFIER, value.trim()).apply()

    var traktLastActivitiesSig: String
        get() = prefs.getString(pKey(KEY_TRAKT_LAST_SIG), "").orEmpty()
        set(value) = prefs.edit().putString(pKey(KEY_TRAKT_LAST_SIG), value.trim()).apply()

    val isTraktConnected: Boolean
        get() = traktAccessToken.isNotBlank() && traktClientId.isNotBlank()

    var simklClientId: String
        get() = prefs.getString(pKey(KEY_SIMKL_CLIENT_ID), "").orEmpty()
        set(value) = prefs.edit().putString(pKey(KEY_SIMKL_CLIENT_ID), value.trim()).apply()

    var simklAccessToken: String
        get() = prefs.getString(pKey(KEY_SIMKL_ACCESS_TOKEN), "").orEmpty()
        set(value) = prefs.edit().putString(pKey(KEY_SIMKL_ACCESS_TOKEN), value.trim()).apply()

    val isSimklConnected: Boolean
        get() = simklAccessToken.isNotBlank() && simklClientId.isNotBlank()

    var stremioCoreAuthKey: String
        get() = prefs.getString(KEY_STREMIO_CORE_AUTH_KEY, "").orEmpty()
        set(value) = prefs.edit().putString(KEY_STREMIO_CORE_AUTH_KEY, value.trim()).apply()

    var stremioCoreEmail: String
        get() = prefs.getString(KEY_STREMIO_CORE_EMAIL, "").orEmpty()
        set(value) = prefs.edit().putString(KEY_STREMIO_CORE_EMAIL, value.trim()).apply()

    var anilistAccessToken: String
        get() = prefs.getString(KEY_ANILIST_ACCESS_TOKEN, "").orEmpty()
        set(value) = prefs.edit().putString(KEY_ANILIST_ACCESS_TOKEN, value.trim()).apply()

    val isStremioCoreConnected: Boolean
        get() = stremioCoreAuthKey.isNotBlank()

    val isAniListConnected: Boolean
        get() = anilistAccessToken.isNotBlank()

    fun getCustomLists(): List<CustomListConfig> =
        CustomListConfig.listFromJson(prefs.getString(pKey(KEY_CUSTOM_LISTS), null))

    fun saveCustomLists(list: List<CustomListConfig>) {
        prefs.edit().putString(pKey(KEY_CUSTOM_LISTS), CustomListConfig.listToJson(list)).apply()
    }

    var downloadConfig: DownloadConfig
        get() = DownloadConfig(
            downloadTreeUri = prefs.getString(KEY_DL_TREE_URI, "").orEmpty(),
            directoryLabel = prefs.getString(KEY_DL_DIR_LABEL, "").orEmpty(),
            preferredResolution = prefs.getString(KEY_DL_RES, "Auto").orEmpty().ifBlank { "Auto" },
            maxSizeGb = prefs.getFloat(KEY_DL_MAX_GB, 0f),
            wifiOnly = prefs.getBoolean(KEY_DL_WIFI_ONLY, false),
        )
        set(value) = prefs.edit()
            .putString(KEY_DL_TREE_URI, value.downloadTreeUri)
            .putString(KEY_DL_DIR_LABEL, value.directoryLabel)
            .putString(KEY_DL_RES, value.preferredResolution)
            .putFloat(KEY_DL_MAX_GB, value.maxSizeGb)
            .putBoolean(KEY_DL_WIFI_ONLY, value.wifiOnly)
            .apply()

    // Persisted order is authoritative: DownloadService prepends new tasks
    // and saves the flow in queue order, so re-sorting by addedAt here would
    // silently discard an explicit reorder (moveDownloadTask) on restart.
    fun getDownloads(): List<DownloadTask> =
        DownloadTask.listFromJson(prefs.getString(KEY_DOWNLOADS, null))

    fun saveDownloads(list: List<DownloadTask>) {
        prefs.edit().putString(KEY_DOWNLOADS, DownloadTask.listToJson(list)).apply()
    }

    /**
     * Returns a snapshot copy of every entry in `flux_prefs` for backup export.
     *
     * Values come straight from [SharedPreferences.getAll], so they are one of
     * `String`, `Boolean`, `Int`, `Long`, `Float`, or `Set<String>` (or `null`
     * in principle). The returned [HashMap] is a copy: mutating it does not
     * affect stored preferences, and later preference writes do not affect it.
     * Never returns `null`; an empty preferences file yields an empty map.
     *
     * Profile-scoped keys produced by [pKey] (e.g. `p_<profileId>_watchlist_json`)
     * are plain preference keys like any other, so they are included as-is
     * under their stored names and import as-is (see [importAllEntries]); no
     * profile expansion or remapping is performed here.
     */
    fun exportAllEntries(): Map<String, Any?> = HashMap(prefs.all)

    /**
     * Replaces **all** entries in `flux_prefs` with [entries] (backup restore).
     *
     * The editor is cleared first, so keys absent from [entries] — and keys
     * whose values are skipped below — are removed. Profile-scoped keys
     * produced by [pKey] are plain preference keys and are restored as-is
     * under their stored names.
     *
     * Each remaining entry is written with its typed `put*` call: `String`
     * via `putString`, `Boolean` via `putBoolean`, `Int` via `putInt`,
     * `Long` via `putLong`, `Float` via `putFloat`, and `Set<*>` via
     * `putStringSet` with non-`String` elements filtered out. `null` values
     * and any other types are skipped (not written).
     *
     * Writes are persisted synchronously with [SharedPreferences.Editor.commit],
     * so a restore survives an immediate process restart. No exception
     * handling is done here; failures propagate to the caller.
     *
     * @return number of entries actually put on the editor (attempted
     * writes). The `commit()` result is deliberately not surfaced: if
     * `commit()` returns `false`, this count is still returned, so callers
     * needing persistence confirmation should verify storage afterwards
     * (e.g. via [exportAllEntries]) rather than trusting this count alone.
     */
    fun importAllEntries(entries: Map<String, Any?>): Int {
        val editor = prefs.edit()
        editor.clear()
        var written = 0
        for ((key, value) in entries) {
            when (value) {
                is String -> editor.putString(key, value)
                is Boolean -> editor.putBoolean(key, value)
                is Int -> editor.putInt(key, value)
                is Long -> editor.putLong(key, value)
                is Float -> editor.putFloat(key, value)
                is Set<*> -> editor.putStringSet(key, value.filterIsInstance<String>().toSet())
                else -> continue
            }
            written++
        }
        editor.commit()
        return written
    }

    /**
     * Removes every entry from `flux_prefs`.
     *
     * Persisted synchronously via [SharedPreferences.Editor.commit].
     *
     * @return the `commit()` result (`true` if the removal was persisted).
     */
    fun clearAllEntries(): Boolean = prefs.edit().clear().commit()

    fun getCloudStreamPlugins(): List<CloudStreamPluginConfig> =
        CloudStreamPluginConfig.listFromJson(prefs.getString(KEY_CLOUDSTREAM_PLUGINS, null))

    fun saveCloudStreamPlugins(list: List<CloudStreamPluginConfig>) {
        prefs.edit().putString(KEY_CLOUDSTREAM_PLUGINS, CloudStreamPluginConfig.listToJson(list)).apply()
    }

    var cloudStreamEnabled: Boolean
        get() = prefs.getBoolean(KEY_CLOUDSTREAM_ENABLED, true)
        set(value) = prefs.edit().putBoolean(KEY_CLOUDSTREAM_ENABLED, value).apply()

    fun debridConfig(): DebridResolver.Config = DebridResolver.Config(
        torrServeUrl = torrServeUrl,
        realDebridKey = realDebridKey,
        torBoxKey = torBoxKey,
        allDebridKey = allDebridKey,
        premiumizeKey = premiumizeKey,
    )

    private fun normalizeBase(raw: String): String {
        val trimmed = raw.trim().trimEnd('/')
        if (trimmed.isBlank()) return ""
        return if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) {
            trimmed
        } else {
            "https://$trimmed"
        }
    }

    companion object {
        private const val KEY_HDHUB_BASE = "hdhub_base_url"
        private const val KEY_FOURK_BASE = "fourk_base_url"
        private const val KEY_YTS_BASE = "yts_base_url"
        private const val KEY_KNABEN_BASE = "knaben_base_url"
        private const val KEY_AUTO_PLAY = "auto_play_best"
        private const val KEY_PREFERRED_SOURCE_LABELS = "preferred_source_labels_v1"
        private const val KEY_PREFERRED_SUBTITLE_LANG = "preferred_subtitle_lang_v1"
        private const val KEY_STREAM_INCLUDE_TEXT = "stream_include_text_v1"
        private const val KEY_STREAM_EXCLUDE_TEXT = "stream_exclude_text_v1"
        private const val KEY_SAFE_MODE_ENABLED = "safe_mode_enabled_v1"
        private const val KEY_SUBSCRIBED_SERIES = "subscribed_series_keys_v1"
        private const val KEY_APP_UPDATE_ENABLED = "app_update_enabled"
        private const val KEY_APP_UPDATE_CHANNEL = "app_update_channel"
        private const val KEY_APP_UPDATE_DISMISSED_VERSION = "app_update_dismissed_version"
        private const val KEY_APP_UPDATE_LAST_CHECK_AT = "app_update_last_check_at"
        private const val KEY_ENGINE_MODE = "engine_mode"
        private const val KEY_THEME_PRESET = "theme_preset"
        private const val KEY_WATCHLIST = "watchlist_json"
        private const val KEY_HISTORY = "history_json"
        private const val KEY_ADDONS_V2 = "stremio_addons_v2"
        private const val KEY_ADDONS = "stremio_addons_v3"
        private const val KEY_NUVIO_PLUGINS = "nuvio_plugins_v1"
        private const val KEY_NUVIO_ENABLED = "nuvio_plugins_enabled"
        private const val KEY_NUVIO_GROUP_BY_REPO = "nuvio_group_by_repo"
        private const val KEY_TORRSERVE_URL = "torrserve_url"
        private const val KEY_RD_KEY = "rd_api_key"
        private const val KEY_TORBOX_KEY = "torbox_api_key"
        private const val KEY_AD_KEY = "alldebrid_api_key"
        private const val KEY_PREMIUMIZE_KEY = "premiumize_api_key"
        private const val KEY_SUBDL_API_KEY = "subdl_api_key"
        private const val KEY_HOME_CACHE = "home_cache_v1"
        private const val KEY_SUB_FONT_SIZE = "sub_font_size_sp"
        private const val KEY_SUB_COLOR = "sub_text_color_hex"
        private const val KEY_SUB_BG_ALPHA = "sub_bg_alpha"
        private const val KEY_SUB_EDGE = "sub_edge_style"
        private const val KEY_SUB_BOTTOM_PAD = "sub_bottom_pad_dp"
        private const val KEY_SUB_BOLD = "sub_bold"
        private const val KEY_SUB_FONT = "sub_font_family"
        private const val KEY_PLAYER_AUDIO_DELAY_MS = "player_audio_delay_ms"
        private const val KEY_PLAYER_AUDIO_NIGHT_MODE = "player_audio_night_mode"
        private const val KEY_WATCHED_IDS = "watched_ids_v1"
        private const val KEY_WATCHED_EPISODES = "watched_episodes_v1"
        private const val KEY_USER_RATINGS = "user_ratings_v1"
        private const val KEY_TRAKT_CLIENT_ID = "trakt_client_id"
        private const val KEY_TRAKT_CLIENT_SECRET = "trakt_client_secret"
        private const val KEY_TRAKT_ACCESS_TOKEN = "trakt_access_token"
        private const val KEY_TRAKT_REFRESH_TOKEN = "trakt_refresh_token"
        private const val KEY_TRAKT_USERNAME = "trakt_username"
        private const val KEY_TRAKT_OAUTH_STATE = "trakt_oauth_state"
        private const val KEY_TRAKT_CODE_VERIFIER = "trakt_code_verifier"
        private const val KEY_TRAKT_LAST_SIG = "trakt_last_activities_sig"
        private const val KEY_DL_TREE_URI = "dl_tree_uri"
        private const val KEY_DL_DIR_LABEL = "dl_dir_label"
        private const val KEY_DL_RES = "dl_preferred_res"
        private const val KEY_DL_MAX_GB = "dl_max_gb"
        private const val KEY_DL_WIFI_ONLY = "dl_wifi_only"
        private const val KEY_DOWNLOADS = "downloads_v1"
        private const val KEY_CLOUDSTREAM_PLUGINS = "cloudstream_plugins_v1"
        private const val KEY_CLOUDSTREAM_ENABLED = "cloudstream_enabled"
        private const val KEY_SIMKL_CLIENT_ID = "simkl_client_id"
        private const val KEY_SIMKL_ACCESS_TOKEN = "simkl_access_token"
        private const val KEY_STREMIO_CORE_AUTH_KEY = "stremio_core_auth_key"
        private const val KEY_STREMIO_CORE_EMAIL = "stremio_core_email"
        private const val KEY_ANILIST_ACCESS_TOKEN = "anilist_access_token"
        private const val KEY_CUSTOM_LISTS = "custom_lists_v1"
        private const val KEY_ACTIVE_PROFILE = "active_profile_id_v1"
        private const val KEY_PROFILES = "household_profiles_v1"
        private const val KEY_ONBOARDED = "has_completed_onboarding_v1"
        private const val KEY_WATCHED_RECORDS = "watched_records_v1"
        private const val KEY_TMDB_API_KEY = "tmdb_api_key_v1"
        private const val KEY_ARCHIVE_SOURCE_ENABLED = "archive_source_enabled"
        private const val KEY_TMDB_SOURCE_ENABLED = "tmdb_source_enabled"
        private const val KEY_YTS_SOURCE_ENABLED = "yts_source_enabled"
        private const val KEY_KNABEN_SOURCE_ENABLED = "knaben_source_enabled"
        private const val KEY_GENERIC_SITES_JSON = "generic_sites_json"
        private const val KEY_AUDD_API_TOKEN = "audd_api_token_v1"
        private const val KEY_EPISODE_RELEASE_NOTIFICATIONS_ENABLED = "episode_release_notifications_enabled"
        private const val KEY_EPISODE_NOTIFIED_KEYS = "episode_notified_keys"
        private const val KEY_EPISODE_LAST_CHECK_AT = "episode_last_check_at_ms"
    }
}
