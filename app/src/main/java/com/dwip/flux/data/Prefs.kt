package com.dwip.flux.data

import android.content.Context
import android.content.SharedPreferences
import java.security.MessageDigest
import java.security.SecureRandom

/**
 * Mixed-type favourite pin (Kodi-style favourites), distinct from the
 * watchlist: entries are ordered (most recently pinned first) and keyed by a
 * [type] plus a free-form [value] string:
 *  - ITEM: a media item key (`imdbId ?: id`, see [FavoritePinPolicy.itemPin])
 *  - PERSON: a person/cast name
 *  - QUERY: a saved search query
 */
enum class FavoritePinType { ITEM, PERSON, QUERY }

data class FavoritePin(
    val type: FavoritePinType,
    val value: String,
) {
    /** Stable identity for dedupe/toggle: `"TYPE:value"`. */
    val key: String get() = "${type.name}:$value"

    fun toJson(): org.json.JSONObject = org.json.JSONObject().apply {
        put("type", type.name)
        put("value", value)
    }

    companion object {
        fun fromJson(o: org.json.JSONObject): FavoritePin? {
            val value = o.optString("value").trim().takeIf { it.isNotBlank() } ?: return null
            val type = runCatching { FavoritePinType.valueOf(o.optString("type", "")) }
                .getOrNull() ?: return null
            return FavoritePin(type = type, value = value)
        }

        fun listFromJson(raw: String?): List<FavoritePin> {
            if (raw.isNullOrBlank()) return emptyList()
            return runCatching {
                val arr = org.json.JSONArray(raw)
                (0 until arr.length()).mapNotNull { idx ->
                    arr.optJSONObject(idx)?.let { obj -> runCatching { fromJson(obj) }.getOrNull() }
                }
            }.getOrDefault(emptyList())
        }

        fun listToJson(pins: List<FavoritePin>): String =
            org.json.JSONArray().apply { pins.forEach { put(it.toJson()) } }.toString()
    }
}

/** Pure favourite-pin policy: normalization, toggle-with-front-insert, caps. */
object FavoritePinPolicy {
    const val MAX_PINS = 200

    /** Trims [pin]; blank values normalize to null (never stored). */
    fun normalize(pin: FavoritePin): FavoritePin? {
        val clean = pin.value.trim()
        return if (clean.isBlank()) null else pin.copy(value = clean)
    }

    fun contains(pins: List<FavoritePin>, pin: FavoritePin): Boolean {
        val clean = normalize(pin) ?: return false
        return pins.any { it.key == clean.key }
    }

    /**
     * Adds [pin] at the front when absent, removes it when present. Blank
     * pins are a no-op returning [pins] unchanged (callers can skip writes).
     */
    fun toggled(pins: List<FavoritePin>, pin: FavoritePin): List<FavoritePin> {
        val clean = normalize(pin) ?: return pins
        return if (pins.any { it.key == clean.key }) {
            pins.filterNot { it.key == clean.key }
        } else {
            (listOf(clean) + pins.filterNot { it.key == clean.key }).take(MAX_PINS)
        }
    }

    fun itemPin(item: MediaItem): FavoritePin? {
        val value = item.imdbId?.trim()?.takeIf { it.isNotBlank() } ?: item.id.trim()
        return if (value.isBlank()) null else FavoritePin(FavoritePinType.ITEM, value)
    }

    fun personPin(name: String): FavoritePin? =
        name.trim().takeIf { it.isNotBlank() }?.let { FavoritePin(FavoritePinType.PERSON, it) }

    fun queryPin(query: String): FavoritePin? =
        query.trim().takeIf { it.isNotBlank() }?.let { FavoritePin(FavoritePinType.QUERY, it) }
}

/**
 * Salted SHA-256 hashing for per-profile PINs. Only the salt and the digest
 * are ever persisted (see Prefs.saveProfilePinHash) — never the plaintext
 * PIN. Pure JVM (java.security only) so the policy is unit-testable.
 */
object ProfilePinHashing {
    const val MIN_PIN_LENGTH = 4
    const val MAX_PIN_LENGTH = 8
    private const val SALT_BYTES = 16

    /** New PINs must be 4–8 digits (after trimming surrounding whitespace). */
    fun isValidPinFormat(pin: String?): Boolean {
        val clean = pin?.trim().orEmpty()
        return clean.length in MIN_PIN_LENGTH..MAX_PIN_LENGTH && clean.all { it.isDigit() }
    }

    fun newSaltHex(): String {
        val bytes = ByteArray(SALT_BYTES)
        SecureRandom().nextBytes(bytes)
        return toHex(bytes)
    }

    /** SHA-256 over `saltBytes ++ utf8(pin)` (pin trimmed), lower-case hex. */
    fun hashPinHex(pin: String, saltHex: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
        digest.update(hexToBytes(saltHex))
        digest.update(pin.trim().toByteArray(Charsets.UTF_8))
        return toHex(digest.digest())
    }

    /** Constant-time comparison of the candidate digest with [expectedHashHex]. */
    fun verifyPin(pin: String, saltHex: String, expectedHashHex: String): Boolean {
        val expected = expectedHashHex.trim().lowercase()
        if (expected.isBlank()) return false
        val actual = hashPinHex(pin, saltHex)
        return runCatching {
            MessageDigest.isEqual(hexToBytes(actual), hexToBytes(expected))
        }.getOrDefault(false)
    }

    private fun toHex(bytes: ByteArray): String =
        bytes.joinToString("") { "%02x".format(it) }

    private fun hexToBytes(hex: String): ByteArray {
        val clean = hex.trim().lowercase()
        if (clean.isEmpty() || clean.length % 2 != 0) return ByteArray(0)
        return runCatching {
            ByteArray(clean.length / 2) { i ->
                clean.substring(i * 2, i * 2 + 2).toInt(16).toByte()
            }
        }.getOrDefault(ByteArray(0))
    }
}

/** Stored per-profile PIN verifier: random salt + SHA-256 digest (hex). */
data class ProfilePinRecord(
    val saltHex: String,
    val hashHex: String,
)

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
     * Autoplay the next episode (default OFF — the user explicitly wants
     * manual stream selection by default). When enabled, the next-episode
     * handler launches a ready binge-prefetched stream directly; when there
     * is no resolved option yet it still falls back to manual selection.
     */
    var autoPlayNextEpisode: Boolean
        get() = prefs.getBoolean(KEY_AUTO_PLAY_NEXT_EPISODE, false)
        set(value) = prefs.edit().putBoolean(KEY_AUTO_PLAY_NEXT_EPISODE, value).apply()

    /** Ask for the active profile's PIN on app launch (default off). */
    var requirePinOnLaunch: Boolean
        get() = prefs.getBoolean(KEY_REQUIRE_PIN_ON_LAUNCH, false)
        set(value) = prefs.edit().putBoolean(KEY_REQUIRE_PIN_ON_LAUNCH, value).apply()

    /**
     * Reuse the active profile's PIN to also gate Settings (default off;
     * only meaningful while the active profile has a PIN set).
     */
    var lockSettingsWithPin: Boolean
        get() = prefs.getBoolean(KEY_LOCK_SETTINGS_WITH_PIN, false)
        set(value) = prefs.edit().putBoolean(KEY_LOCK_SETTINGS_WITH_PIN, value).apply()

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

    /** App version the last update check ran for; a version change bypasses the 24h throttle. */
    var appUpdateLastCheckedVersion: String
        get() = prefs.getString(KEY_APP_UPDATE_LAST_CHECKED_VERSION, "").orEmpty()
        set(value) = prefs.edit().putString(KEY_APP_UPDATE_LAST_CHECKED_VERSION, value).apply()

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
        val json = HouseholdProfile.listToJson(nonEmpty)
        // Only-if-changed: profile switches re-save the list with refreshed
        // credentials even when nothing actually changed.
        if (prefs.getString(KEY_PROFILES, null) == json) return
        prefs.edit().putString(KEY_PROFILES, json).apply()
    }

    val activeProfile: HouseholdProfile
        get() = getProfiles().firstOrNull { it.id == activeProfileId } ?: getProfiles().first()

    /**
     * Per-profile PIN verifier storage (salt + SHA-256 digest, never the
     * plaintext PIN — see [ProfilePinHashing]). Deliberately NOT profile
     * scoped via [pKey]: the verifier for an inactive profile must be
     * readable before switching to it. The key prefix contains "password"
     * on purpose so BackupRestore.sensitiveKeys() flags these entries.
     * Stored value is `"<saltHex>:<hashHex>"`.
     */
    private fun profilePinKey(profileId: String): String? {
        val clean = profileId.trim()
        if (clean.isBlank()) return null
        val safe = clean.replace(Regex("[^A-Za-z0-9_.-]"), "_")
        return KEY_PROFILE_PIN_PREFIX + safe
    }

    /** Hashes [pin] (trimmed, no format check — callers validate) with a fresh salt and stores it for [profileId]. */
    fun saveProfilePinHash(profileId: String, pin: String): Boolean {
        val key = profilePinKey(profileId) ?: return false
        val cleanPin = pin.trim()
        if (cleanPin.isBlank()) return false
        val saltHex = ProfilePinHashing.newSaltHex()
        val record = ProfilePinRecord(saltHex = saltHex, hashHex = ProfilePinHashing.hashPinHex(cleanPin, saltHex))
        prefs.edit().putString(key, "${record.saltHex}:${record.hashHex}").apply()
        return true
    }

    fun getProfilePinRecord(profileId: String): ProfilePinRecord? {
        val key = profilePinKey(profileId) ?: return null
        val raw = prefs.getString(key, null)?.trim().orEmpty()
        if (raw.isBlank()) return null
        val parts = raw.split(":", limit = 2)
        if (parts.size != 2) return null
        val saltHex = parts[0].trim().lowercase()
        val hashHex = parts[1].trim().lowercase()
        // 16-byte salt (32 hex chars) + SHA-256 digest (64 hex chars).
        val hex = Regex("^[0-9a-f]+$")
        if (saltHex.length != 32 || hashHex.length != 64 || !hex.matches(saltHex) || !hex.matches(hashHex)) {
            return null
        }
        return ProfilePinRecord(saltHex = saltHex, hashHex = hashHex)
    }

    fun hasProfilePin(profileId: String): Boolean = getProfilePinRecord(profileId) != null

    /** @return true when a stored verifier existed and was removed. */
    fun clearProfilePinHash(profileId: String): Boolean {
        val key = profilePinKey(profileId) ?: return false
        val had = prefs.contains(key)
        if (had) prefs.edit().remove(key).apply()
        return had
    }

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

    /**
     * Whether the cinematic intro overlay has been shown to completion at
     * least once. Starts false (first launch shows the intro); the VM marks
     * it seen via `markIntroSeen()` when the overlay finishes, after which
     * MainActivity can skip the intro on subsequent launches.
     */
    var seenIntro: Boolean
        get() = prefs.getBoolean(KEY_SEEN_INTRO, false)
        set(value) = prefs.edit().putBoolean(KEY_SEEN_INTRO, value).apply()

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

    /** Mixed-type favourites (ITEM/PERSON/QUERY pins), profile-scoped like the watchlist. */
    fun getFavoritePins(): List<FavoritePin> =
        FavoritePin.listFromJson(prefs.getString(pKey(KEY_FAVORITE_PINS), null))

    fun saveFavoritePins(pins: List<FavoritePin>): List<FavoritePin> {
        val trimmed = pins.mapNotNull { FavoritePinPolicy.normalize(it) }
            .distinctBy { it.key }
            .take(FavoritePinPolicy.MAX_PINS)
        prefs.edit().putString(pKey(KEY_FAVORITE_PINS), FavoritePin.listToJson(trimmed)).apply()
        return trimmed
    }

    fun toggleFavoritePin(pin: FavoritePin): List<FavoritePin> {
        val next = FavoritePinPolicy.toggled(getFavoritePins(), pin)
        prefs.edit().putString(pKey(KEY_FAVORITE_PINS), FavoritePin.listToJson(next)).apply()
        return next
    }

    fun clearFavoritePins(): List<FavoritePin> {
        prefs.edit().remove(pKey(KEY_FAVORITE_PINS)).apply()
        return emptyList()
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

    /** User-defined smart playlists (Kodi-style rule groups), profile-scoped like the watchlist. */
    fun getSmartPlaylists(): List<SmartPlaylist> =
        SmartPlaylist.listFromJson(prefs.getString(pKey(KEY_SMART_PLAYLISTS), null))

    fun saveSmartPlaylists(list: List<SmartPlaylist>): List<SmartPlaylist> {
        prefs.edit().putString(pKey(KEY_SMART_PLAYLISTS), SmartPlaylist.listToJson(list)).apply()
        return list
    }

    /**
     * Per-series shuffle-play flags (stable series keys, see
     * CollectionsAndShuffle), stored as a JSON string array and
     * profile-scoped like watchlist/history. Mirrors the
     * [subscribedSeriesKeys] property shape (trimmed, blanks dropped);
     * JSON storage keeps the value a plain ordered string in
     * prefs/backup exports rather than a StringSet.
     */
    var shuffleSeriesKeys: Set<String>
        get() {
            val raw = prefs.getString(pKey(KEY_SHUFFLE_SERIES), null) ?: return emptySet()
            return runCatching {
                val arr = org.json.JSONArray(raw)
                (0 until arr.length())
                    .map { arr.optString(it).trim() }
                    .filter { it.isNotBlank() }
                    .toSet()
            }.getOrDefault(emptySet())
        }
        set(value) {
            val clean = value.map { it.trim() }.filter { it.isNotBlank() }.distinct().sorted()
            val arr = org.json.JSONArray()
            clean.forEach { arr.put(it) }
            prefs.edit().putString(pKey(KEY_SHUFFLE_SERIES), arr.toString()).apply()
        }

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

    /**
     * Removes every history entry whose item id OR `imdbId ?: id` key is in
     * [keys]. Used by hide-history so an item stored under a different id
     * shape still gets removed.
     */
    fun removeHistoryForKeys(keys: Set<String>): List<HistoryEntry> {
        val clean = keys.map { it.trim() }.filter { it.isNotBlank() }.toSet()
        if (clean.isEmpty()) return getHistory()
        val updated = getHistory().filterNot { entry ->
            val entryKey = entry.item.imdbId?.trim()?.takeIf { it.isNotBlank() } ?: entry.item.id
            entry.item.id in clean || entryKey in clean
        }
        prefs.edit().putString(pKey(KEY_HISTORY), HistoryEntry.listToJson(updated)).apply()
        return updated
    }

    /**
     * Items the user removed from Continue Watching (profile-scoped item
     * keys, `imdbId ?: id`). The history entries themselves stay intact;
     * only the Continue Watching derivation filters these keys out.
     */
    var dismissedContinueWatchingKeys: Set<String>
        get() = prefs.getStringSet(pKey(KEY_DISMISSED_CONTINUE_WATCHING), emptySet())
            ?.map { it.trim() }
            ?.filter { it.isNotBlank() }
            ?.toSet() ?: emptySet()
        set(value) = prefs.edit()
            .putStringSet(
                pKey(KEY_DISMISSED_CONTINUE_WATCHING),
                value.map { it.trim() }.filter { it.isNotBlank() }.toSet(),
            )
            .apply()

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

    // Player "set as default for all videos" (PlayerDefaultsKeys in PlayerExtras).
    var playerDefaultAudioLangHint: String?
        get() = prefs.getString(PlayerDefaultsKeys.KEY_AUDIO_LANG_HINT, "").orEmpty().takeIf { it.isNotBlank() }
        set(value) = prefs.edit().putString(PlayerDefaultsKeys.KEY_AUDIO_LANG_HINT, value.orEmpty()).apply()

    var playerDefaultSubLangHint: String?
        get() = prefs.getString(PlayerDefaultsKeys.KEY_SUB_LANG_HINT, "").orEmpty().takeIf { it.isNotBlank() }
        set(value) = prefs.edit().putString(PlayerDefaultsKeys.KEY_SUB_LANG_HINT, value.orEmpty()).apply()

    var playerDefaultSubDelaySec: Double
        get() = prefs.getFloat(PlayerDefaultsKeys.KEY_SUB_DELAY_SEC, 0f).toDouble()
        set(value) = prefs.edit().putFloat(PlayerDefaultsKeys.KEY_SUB_DELAY_SEC, value.toFloat()).apply()

    var playerDefaultAudioDelayMs: Int
        get() = prefs.getInt(PlayerDefaultsKeys.KEY_AUDIO_DELAY_MS, 0)
        set(value) = prefs.edit().putInt(PlayerDefaultsKeys.KEY_AUDIO_DELAY_MS, value).apply()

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
        private const val KEY_SMART_PLAYLISTS = "smart_playlists_v1"
        private const val KEY_SHUFFLE_SERIES = "shuffle_series_keys_v1"
        private const val KEY_APP_UPDATE_ENABLED = "app_update_enabled"
        private const val KEY_APP_UPDATE_CHANNEL = "app_update_channel"
        private const val KEY_APP_UPDATE_DISMISSED_VERSION = "app_update_dismissed_version"
        private const val KEY_APP_UPDATE_LAST_CHECK_AT = "app_update_last_check_at"
        private const val KEY_APP_UPDATE_LAST_CHECKED_VERSION = "app_update_last_checked_version"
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
        private const val KEY_SEEN_INTRO = "seen_intro_v1"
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
        private const val KEY_AUTO_PLAY_NEXT_EPISODE = "auto_play_next_episode_v1"
        private const val KEY_REQUIRE_PIN_ON_LAUNCH = "require_pin_on_launch_v1"
        private const val KEY_LOCK_SETTINGS_WITH_PIN = "lock_settings_with_pin_v1"
        private const val KEY_PROFILE_PIN_PREFIX = "profile_password_pin_v1_"
        private const val KEY_FAVORITE_PINS = "favorite_pins_v1"
        private const val KEY_DISMISSED_CONTINUE_WATCHING = "dismissed_continue_watching_v1"
    }
}
