package com.dwip.flux.data

import android.content.Context
import android.content.SharedPreferences
import java.security.MessageDigest
import java.security.SecureRandom

/**
 * One-entry memo for a JSON-backed list in [Prefs]: keeps the last raw
 * stored string and its parsed list, returning a shallow copy on a hit.
 * Keyed on the raw string itself, so writes from any [Prefs] instance
 * (or a backup restore) that change the stored value naturally miss the
 * cache; equal raw content parses to an equal list, so a hit under a
 * different profile key is still correct. The (raw, parsed) pair is
 * published as a single volatile reference so concurrent readers on the
 * main and IO threads can never observe a mismatched pair. Callers get a
 * copy, so mutating the returned list cannot poison the cache.
 */
private class ParsedJsonListCache<T>(private val parse: (String?) -> List<T>) {
    @Volatile
    private var entry: Pair<String?, List<T>>? = null

    fun get(raw: String?): List<T> {
        val hit = entry
        if (hit != null && hit.first == raw) return hit.second.toList()
        val parsed = parse(raw)
        entry = raw to parsed
        return parsed.toList()
    }
}

class Prefs(context: Context) {
    private val appContext: Context = context.applicationContext
    private val prefs: SharedPreferences =
        appContext.getSharedPreferences("flux_prefs", Context.MODE_PRIVATE)
    // Serializes read-modify-write list/map updates (watchlist, history,
    // watched ids/episodes, ratings, pins): sync workers and UI threads
    // otherwise interleave read and write and silently drop updates.
    private val rwLock = Any()

    // Parsed-list memos for the hot read-modify-write paths (watchlist
    // toggles, playback history saves, watched-record upserts): without
    // them every main-thread tap re-parsed and re-allocated the whole
    // stored JSON list. See ParsedJsonListCache for invalidation rules.
    private val watchlistCache = ParsedJsonListCache { raw -> MediaItem.listFromJson(raw) }
    private val historyCache = ParsedJsonListCache { raw -> HistoryEntry.listFromJson(raw) }
    private val watchedRecordsCache = ParsedJsonListCache { raw -> WatchedMediaRecord.listFromJson(raw) }
    private val favoritePinsCache = ParsedJsonListCache { raw -> FavoritePin.listFromJson(raw) }

    // Same raw-keyed memo for the watched-episodes JSON map (parsed on
    // every episode-watched toggle / playback completion before this).
    @Volatile
    private var watchedEpisodesEntry: Pair<String?, Map<String, Set<String>>>? = null

    private fun rawStoredValue(key: String): Any? = runCatching { prefs.all[key] }.getOrNull()

    private fun healRemove(key: String) {
        runCatching { prefs.edit().remove(key).apply() }
    }

    /**
     * Type-safe `getString`: on a type mismatch (see [PrefsTypeCoercion])
     * the typed call throws [ClassCastException]; heal storage (rewrite
     * the coerced value, or remove the key) and return the default
     * instead of crashing every launch on that key.
     */
    private fun safeGetString(key: String, defValue: String?): String? {
        try {
            return prefs.getString(key, defValue)
        } catch (e: ClassCastException) {
            // fall through to coercion/heal below
        }
        val coerced = PrefsTypeCoercion.toStringOrNull(rawStoredValue(key))
        if (coerced != null) {
            runCatching { prefs.edit().putString(key, coerced).apply() }
            return coerced
        }
        healRemove(key)
        return defValue
    }

    private fun safeGetBoolean(key: String, defValue: Boolean): Boolean {
        try {
            return prefs.getBoolean(key, defValue)
        } catch (e: ClassCastException) {
            // fall through to coercion/heal below
        }
        val coerced = PrefsTypeCoercion.toBooleanOrNull(rawStoredValue(key))
        if (coerced != null) {
            runCatching { prefs.edit().putBoolean(key, coerced).apply() }
            return coerced
        }
        healRemove(key)
        return defValue
    }

    private fun safeGetInt(key: String, defValue: Int): Int {
        try {
            return prefs.getInt(key, defValue)
        } catch (e: ClassCastException) {
            // fall through to coercion/heal below
        }
        val coerced = PrefsTypeCoercion.toIntOrNull(rawStoredValue(key))
        if (coerced != null) {
            runCatching { prefs.edit().putInt(key, coerced).apply() }
            return coerced
        }
        healRemove(key)
        return defValue
    }

    private fun safeGetLong(key: String, defValue: Long): Long {
        try {
            return prefs.getLong(key, defValue)
        } catch (e: ClassCastException) {
            // fall through to coercion/heal below
        }
        val coerced = PrefsTypeCoercion.toLongOrNull(rawStoredValue(key))
        if (coerced != null) {
            runCatching { prefs.edit().putLong(key, coerced).apply() }
            return coerced
        }
        healRemove(key)
        return defValue
    }

    private fun safeGetFloat(key: String, defValue: Float): Float {
        try {
            return prefs.getFloat(key, defValue)
        } catch (e: ClassCastException) {
            // fall through to coercion/heal below
        }
        val coerced = PrefsTypeCoercion.toFloatOrNull(rawStoredValue(key))
        if (coerced != null) {
            runCatching { prefs.edit().putFloat(key, coerced).apply() }
            return coerced
        }
        healRemove(key)
        return defValue
    }

    private fun safeGetStringSet(key: String, defValue: Set<String>?): Set<String>? {
        try {
            return prefs.getStringSet(key, defValue)
        } catch (e: ClassCastException) {
            // fall through to coercion/heal below
        }
        val coerced = PrefsTypeCoercion.toStringSetOrNull(rawStoredValue(key))
        if (coerced != null) {
            runCatching { prefs.edit().putStringSet(key, coerced.toMutableSet()).apply() }
            return coerced
        }
        healRemove(key)
        return defValue
    }

    var hdhubBaseUrl: String
        get() = safeGetString(KEY_HDHUB_BASE, "").orEmpty()
        set(value) {
            prefs.edit().putString(KEY_HDHUB_BASE, normalizeBase(value)).apply()
            Hdhub4uSource.setOverrideBase(normalizeBase(value))
        }

    var fourKBaseUrl: String
        get() = safeGetString(KEY_FOURK_BASE, "").orEmpty()
        set(value) {
            prefs.edit().putString(KEY_FOURK_BASE, normalizeBase(value)).apply()
            FourKhdhubSource.setOverrideBase(normalizeBase(value))
        }

    var ytsBaseUrl: String
        get() = safeGetString(KEY_YTS_BASE, "").orEmpty()
        set(value) {
            prefs.edit().putString(KEY_YTS_BASE, normalizeBase(value)).apply()
            YtsSource.setOverrideBase(normalizeBase(value))
        }

    var knabenBaseUrl: String
        get() = safeGetString(KEY_KNABEN_BASE, "").orEmpty()
        set(value) {
            prefs.edit().putString(KEY_KNABEN_BASE, normalizeBase(value)).apply()
            KnabenSource.setOverrideBase(normalizeBase(value))
        }

    var framextvBaseUrl: String
        get() = safeGetString(KEY_FRAMEXTV_BASE, "").orEmpty()
        set(value) {
            prefs.edit().putString(KEY_FRAMEXTV_BASE, normalizeBase(value)).apply()
            FrameXtvSource.setOverrideBase(normalizeBase(value))
        }

    var cinejoyBaseUrl: String
        get() = safeGetString(KEY_CINEJOY_BASE, "").orEmpty()
        set(value) {
            prefs.edit().putString(KEY_CINEJOY_BASE, normalizeBase(value)).apply()
            CinejoySource.setOverrideBase(normalizeBase(value))
        }

    // Overrides for the newly added stream providers (blank = built-in default).
    var movieboxBaseUrl: String
        get() = safeGetString(KEY_MOVIEBOX_BASE, "").orEmpty()
        set(value) = prefs.edit().putString(KEY_MOVIEBOX_BASE, normalizeBase(value)).apply()

    var castleBaseUrl: String
        get() = safeGetString(KEY_CASTLE_BASE, "").orEmpty()
        set(value) = prefs.edit().putString(KEY_CASTLE_BASE, normalizeBase(value)).apply()

    var anifamBaseUrl: String
        get() = safeGetString(KEY_ANIFAM_BASE, "").orEmpty()
        set(value) = prefs.edit().putString(KEY_ANIFAM_BASE, normalizeBase(value)).apply()

    var pikashowBaseUrl: String
        get() = safeGetString(KEY_PIKASHOW_BASE, "").orEmpty()
        set(value) = prefs.edit().putString(KEY_PIKASHOW_BASE, normalizeBase(value)).apply()

    var mxplayerBaseUrl: String
        get() = safeGetString(KEY_MXPLAYER_BASE, "").orEmpty()
        set(value) = prefs.edit().putString(KEY_MXPLAYER_BASE, normalizeBase(value)).apply()

    var embedServersUrl: String
        get() = safeGetString(KEY_EMBED_SERVERS_URL, "").orEmpty()
        set(value) = prefs.edit().putString(KEY_EMBED_SERVERS_URL, value.trim()).apply()

    /** One-time marker: the prebuilt WordPress sites have been seeded. */
    var prebuiltSitesSeeded: Boolean
        get() = safeGetBoolean(KEY_PREBUILT_SITES_SEEDED, false)
        set(value) = prefs.edit().putBoolean(KEY_PREBUILT_SITES_SEEDED, value).apply()

    var autoPlayBest: Boolean
        get() = safeGetBoolean(KEY_AUTO_PLAY, true)
        set(value) = prefs.edit().putBoolean(KEY_AUTO_PLAY, value).apply()

    /**
     * Autoplay the next episode (default OFF — the user explicitly wants
     * manual stream selection by default). When enabled, the next-episode
     * handler launches a ready binge-prefetched stream directly; when there
     * is no resolved option yet it still falls back to manual selection.
     */
    var autoPlayNextEpisode: Boolean
        get() = safeGetBoolean(KEY_AUTO_PLAY_NEXT_EPISODE, false)
        set(value) = prefs.edit().putBoolean(KEY_AUTO_PLAY_NEXT_EPISODE, value).apply()

    /** Ask for the active profile's PIN on app launch (default off). */
    var requirePinOnLaunch: Boolean
        get() = safeGetBoolean(KEY_REQUIRE_PIN_ON_LAUNCH, false)
        set(value) = prefs.edit().putBoolean(KEY_REQUIRE_PIN_ON_LAUNCH, value).apply()

    /**
     * Reuse the active profile's PIN to also gate Settings (default off;
     * only meaningful while the active profile has a PIN set).
     */
    var lockSettingsWithPin: Boolean
        get() = safeGetBoolean(KEY_LOCK_SETTINGS_WITH_PIN, false)
        set(value) = prefs.edit().putBoolean(KEY_LOCK_SETTINGS_WITH_PIN, value).apply()

    /**
     * Source labels (e.g. "HDHub4u", an addon/plugin name) whose streams are
     * boosted ahead of the sorted order. Empty (the default) means no boost.
     * Labels are stored trimmed with blanks dropped; matching elsewhere is
     * case-insensitive and per "·"-separated segment of a merged label.
     */
    var preferredSourceLabels: Set<String>
        get() = safeGetStringSet(KEY_PREFERRED_SOURCE_LABELS, emptySet())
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
        get() = safeGetString(KEY_PREFERRED_SUBTITLE_LANG, "en").orEmpty()
            .trim().lowercase().ifBlank { "en" }
        set(value) = prefs.edit()
            .putString(KEY_PREFERRED_SUBTITLE_LANG, value.trim().lowercase().ifBlank { "en" })
            .apply()

    /**
     * Global default language (ISO code, blank = auto): when set, it wins
     * for BOTH audio and subtitle track choice on the phone and in the
     * browser-cast page, instead of falling back to a stream's own
     * manifest default (often not English).
     */
    var defaultLanguage: String
        get() = safeGetString(KEY_DEFAULT_LANGUAGE, "").orEmpty().trim().lowercase()
        set(value) = prefs.edit()
            .putString(KEY_DEFAULT_LANGUAGE, value.trim().lowercase())
            .apply()

    /**
     * Stremio-style stream filter rules: comma-separated substrings, matched
     * case-insensitively against a stream's label+quality+sourceLabel. A
     * stream must contain at least one include term (when non-blank) and no
     * exclude term. Stored verbatim apart from outer trimming.
     */
    var streamIncludeText: String
        get() = safeGetString(KEY_STREAM_INCLUDE_TEXT, "").orEmpty()
        set(value) = prefs.edit().putString(KEY_STREAM_INCLUDE_TEXT, value.trim()).apply()

    var streamExcludeText: String
        get() = safeGetString(KEY_STREAM_EXCLUDE_TEXT, "").orEmpty()
        set(value) = prefs.edit().putString(KEY_STREAM_EXCLUDE_TEXT, value.trim()).apply()

    /**
     * Safe Mode (default off): skip the crash-prone Nuvio/CloudStream plugin
     * jobs during stream fetches; addons, indexers and direct sources still run.
     */
    var safeModeEnabled: Boolean
        get() = safeGetBoolean(KEY_SAFE_MODE_ENABLED, false)
        set(value) = prefs.edit().putBoolean(KEY_SAFE_MODE_ENABLED, value).apply()

    /**
     * Anonymous usage analytics (download count / app-open / heartbeat to the
     * project's own Datalytics endpoint). On by default; the user can turn it
     * off from Settings → Legal & Privacy, after which no telemetry requests
     * are sent from this device.
     */
    var anonymousAnalyticsEnabled: Boolean
        get() = safeGetBoolean(KEY_ANONYMOUS_ANALYTICS_ENABLED, true)
        set(value) = prefs.edit().putBoolean(KEY_ANONYMOUS_ANALYTICS_ENABLED, value).apply()

    var appUpdateEnabled: Boolean
        get() = safeGetBoolean(KEY_APP_UPDATE_ENABLED, true)
        set(value) = prefs.edit().putBoolean(KEY_APP_UPDATE_ENABLED, value).apply()

    var appUpdateChannel: String
        // Default ON: Flux ships beta builds only right now, and beta
        // updates must be offered unless the user explicitly opts out.
        get() = safeGetString(KEY_APP_UPDATE_CHANNEL, "beta").orEmpty().trim().lowercase()
            .takeIf { it == "beta" } ?: "stable"
        set(value) {
            val normalized = value.trim().lowercase().takeIf { it == "beta" } ?: "stable"
            prefs.edit().putString(KEY_APP_UPDATE_CHANNEL, normalized).apply()
        }

    /** FluxStream (Play on PC) default audio routing: true = phone speaker. */
    var lanCastAudioPhone: Boolean
        get() = safeGetBoolean(KEY_LAN_CAST_AUDIO_PHONE, true)
        set(value) = prefs.edit().putBoolean(KEY_LAN_CAST_AUDIO_PHONE, value).apply()

    /** Start the browser-cast server automatically when playback starts. */
    var lanCastAutoOnPlay: Boolean
        get() = safeGetBoolean(KEY_LAN_CAST_AUTO_ON_PLAY, true)
        set(value) = prefs.edit().putBoolean(KEY_LAN_CAST_AUTO_ON_PLAY, value).apply()

    /**
     * Persistent Play-on-PC link token: generated once and reused across
     * server restarts so the bookmarked PC link never changes. The getter
     * generates + persists on first read.
     */
    var lanCastToken: String
        get() {
            val existing = safeGetString(KEY_LAN_CAST_TOKEN, "").orEmpty().trim()
            if (existing.isNotEmpty()) return existing
            val generated = generateLanCastToken()
            prefs.edit().putString(KEY_LAN_CAST_TOKEN, generated).apply()
            return generated
        }
        set(value) = prefs.edit().putString(KEY_LAN_CAST_TOKEN, value.trim()).apply()

    private fun generateLanCastToken(): String {
        val alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnpqrstuvwxyz23456789"
        val rnd = SecureRandom()
        return (1..10).map { alphabet[rnd.nextInt(alphabet.length)] }.joinToString("")
    }



    var appUpdateDismissedVersion: String
        get() = safeGetString(KEY_APP_UPDATE_DISMISSED_VERSION, "").orEmpty()
        set(value) = prefs.edit().putString(KEY_APP_UPDATE_DISMISSED_VERSION, value.trim()).apply()

    var appUpdateLastCheckAtMs: Long
        get() = safeGetLong(KEY_APP_UPDATE_LAST_CHECK_AT, 0L)
        set(value) = prefs.edit().putLong(KEY_APP_UPDATE_LAST_CHECK_AT, value).apply()

    /** Id of the last admin announcement the user dismissed ("Got it"). */
    var adminAnnouncementDismissedId: String
        get() = safeGetString(KEY_ADMIN_ANNOUNCEMENT_DISMISSED_ID, "").orEmpty()
        set(value) = prefs.edit().putString(KEY_ADMIN_ANNOUNCEMENT_DISMISSED_ID, value.trim()).apply()

    /** App version the last update check ran for; a version change bypasses the 24h throttle. */
    var appUpdateLastCheckedVersion: String
        get() = safeGetString(KEY_APP_UPDATE_LAST_CHECKED_VERSION, "").orEmpty()
        set(value) = prefs.edit().putString(KEY_APP_UPDATE_LAST_CHECKED_VERSION, value).apply()

    var episodeReleaseNotificationsEnabled: Boolean
        get() = safeGetBoolean(KEY_EPISODE_RELEASE_NOTIFICATIONS_ENABLED, true)
        set(value) = prefs.edit().putBoolean(KEY_EPISODE_RELEASE_NOTIFICATIONS_ENABLED, value).apply()

    // Profile-scoped: notified keys and the check throttle derive from the
    // active profile's subscribed/watchlist series, so a global set let one
    // profile suppress (or throttle-stamp) another profile's notifications.
    var episodeNotifiedKeys: MutableSet<String>
        get() = safeGetStringSet(pKey(KEY_EPISODE_NOTIFIED_KEYS), emptySet())?.toMutableSet() ?: mutableSetOf()
        set(value) = prefs.edit().putStringSet(pKey(KEY_EPISODE_NOTIFIED_KEYS), value.toMutableSet()).apply()

    var episodeLastCheckAtMs: Long
        get() = safeGetLong(pKey(KEY_EPISODE_LAST_CHECK_AT), 0L)
        set(value) = prefs.edit().putLong(pKey(KEY_EPISODE_LAST_CHECK_AT), value).apply()

    var engineMode: PlaybackEngineMode
        get() = PlaybackEngineMode.from(safeGetString(KEY_ENGINE_MODE, null))
        set(value) = prefs.edit().putString(KEY_ENGINE_MODE, value.key).apply()

    var themePreset: FluxThemePreset
        get() = FluxThemePreset.from(safeGetString(KEY_THEME_PRESET, null))
        set(value) = prefs.edit().putString(KEY_THEME_PRESET, value.key).apply()

    /**
     * Appearance / liquid-glass settings. Unset keys fall back to the
     * device-derived defaults from [GlassPreferences.defaults] (liquid glass
     * on Android 13+ with 6 GB+, blur below that, opaque on old Android).
     */
    var appearanceConfig: AppearanceConfig
        get() {
            val d = defaultAppearance
            return AppearanceConfig(
                glassEnabled = safeGetBoolean(KEY_GLASS_ENABLED, d.glassEnabled),
                glassStyle = GlassStyle.from(safeGetString(KEY_GLASS_STYLE, null)).let { saved ->
                    // If the user has never chosen a style, use the device default.
                    if (safeGetString(KEY_GLASS_STYLE, null) == null) d.glassStyle else saved
                },
                blurStrength = safeGetFloat(KEY_GLASS_BLUR, d.blurStrength),
                refraction = safeGetFloat(KEY_GLASS_REFRACTION, d.refraction),
                tintOpacity = safeGetFloat(KEY_GLASS_TINT, d.tintOpacity),
                lensDepth = safeGetFloat(KEY_GLASS_LENS_DEPTH, d.lensDepth),
                chromaticAberration = safeGetFloat(KEY_GLASS_CHROMATIC, d.chromaticAberration),
                enterAnimation = safeGetBoolean(KEY_ENTER_ANIMATION, d.enterAnimation),
                ambientBrightness = safeGetFloat(KEY_AMBIENT_BRIGHTNESS, d.ambientBrightness),
                ambientSensitivity = safeGetFloat(KEY_AMBIENT_SENSITIVITY, d.ambientSensitivity),
            ).clamped()
        }
        set(value) = prefs.edit()
            .putBoolean(KEY_GLASS_ENABLED, value.glassEnabled)
            .putString(KEY_GLASS_STYLE, value.glassStyle.key)
            .putFloat(KEY_GLASS_BLUR, value.blurStrength.coerceIn(0f, 100f))
            .putFloat(KEY_GLASS_REFRACTION, value.refraction.coerceIn(0f, 100f))
            .putFloat(KEY_GLASS_TINT, value.tintOpacity.coerceIn(0f, 100f))
            .putFloat(KEY_GLASS_LENS_DEPTH, value.lensDepth.coerceIn(0f, 100f))
            .putFloat(KEY_GLASS_CHROMATIC, value.chromaticAberration.coerceIn(0f, 100f))
            .putBoolean(KEY_ENTER_ANIMATION, value.enterAnimation)
            .putFloat(KEY_AMBIENT_BRIGHTNESS, value.ambientBrightness.coerceIn(0f, 100f))
            .putFloat(KEY_AMBIENT_SENSITIVITY, value.ambientSensitivity.coerceIn(0f, 100f))
            .apply()

    /** Device-default appearance for this install (computed once per prefs instance). */
    val defaultAppearance: AppearanceConfig by lazy { GlassPreferences.defaults(appContext) }

    var subtitleStyle: SubtitleStyleConfig
        get() = SubtitleStyleConfig(
            fontSizeSp = safeGetFloat(KEY_SUB_FONT_SIZE, 20f).coerceIn(14f, 34f),
            textColorHex = safeGetLong(KEY_SUB_COLOR, 0xFFFFFFFFL),
            backgroundOpacity = safeGetFloat(KEY_SUB_BG_ALPHA, 0.45f).coerceIn(0f, 0.85f),
            edgeStyle = SubtitleEdgeStyle.from(safeGetString(KEY_SUB_EDGE, null)),
            fontStyle = SubtitleFontStyle.from(safeGetString(KEY_SUB_FONT, null)),
            bottomPaddingDp = safeGetFloat(KEY_SUB_BOTTOM_PAD, 32f).coerceIn(12f, 76f),
            bold = safeGetBoolean(KEY_SUB_BOLD, false),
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
            delayMs = safeGetInt(KEY_PLAYER_AUDIO_DELAY_MS, 0),
            nightMode = safeGetBoolean(KEY_PLAYER_AUDIO_NIGHT_MODE, false),
            ambientLight = safeGetBoolean(KEY_PLAYER_AUDIO_AMBIENT, false),
        )
        set(value) = prefs.edit()
            .putInt(KEY_PLAYER_AUDIO_DELAY_MS, value.delayMs)
            .putBoolean(KEY_PLAYER_AUDIO_NIGHT_MODE, value.nightMode)
            .putBoolean(KEY_PLAYER_AUDIO_AMBIENT, value.ambientLight)
            .apply()

    private fun pKey(base: String): String = ProfileKeyPolicy.scopedKey(activeProfileId, base)

    var activeProfileId: String
        get() = safeGetString(KEY_ACTIVE_PROFILE, "main").orEmpty().ifBlank { "main" }
        set(value) = prefs.edit().putString(KEY_ACTIVE_PROFILE, value.trim().ifBlank { "main" }).apply()

    fun getProfiles(): List<HouseholdProfile> =
        HouseholdProfile.listFromJson(safeGetString(KEY_PROFILES, null))
            .ifEmpty { HouseholdProfile.defaultProfiles() }

    fun saveProfiles(list: List<HouseholdProfile>) {
        val nonEmpty = list.ifEmpty { HouseholdProfile.defaultProfiles() }
        val json = HouseholdProfile.listToJson(nonEmpty)
        // Only-if-changed: profile switches re-save the list with refreshed
        // credentials even when nothing actually changed.
        val previousRaw = safeGetString(KEY_PROFILES, null)
        if (previousRaw == json) return
        // Deleting a profile must delete its scoped data too: without this,
        // `p_<id>_*` keys (watchlist/history, Trakt/Simkl tokens, PIN hash)
        // orphaned forever and kept leaking into every backup export. The
        // diff is computed against the ALREADY-STORED list only (a blank
        // stored value means defaults were synthesized, never a deletion),
        // and purge keys are built per known scoped base — never by raw
        // prefix, which would match a longer sibling id (`kids` vs `kids_2`).
        val previousProfiles = if (previousRaw.isNullOrBlank()) {
            HouseholdProfile.defaultProfiles()
        } else {
            HouseholdProfile.listFromJson(previousRaw)
        }
        val removedIds = previousProfiles.map { it.id }.toSet() -
            nonEmpty.map { it.id }.toSet()
        val editor = prefs.edit().putString(KEY_PROFILES, json)
        removedIds.forEach { removedId ->
            ProfileKeyPolicy.keysForProfile(removedId, SCOPED_BASE_KEYS, KEY_PROFILE_PIN_PREFIX)
                .forEach { editor.remove(it) }
        }
        editor.apply()
    }

    val activeProfile: HouseholdProfile
        get() {
            // Single parse (this getter used to parse the profiles JSON
            // twice) and no first() crash if a future listFromJson ever
            // returns empty for corrupt input.
            val profiles = getProfiles()
            val matched = profiles.firstOrNull { it.id == activeProfileId }
            if (matched == null && profiles.isNotEmpty()) {
                activeProfileId = profiles.first().id
            }
            return matched ?: profiles.firstOrNull()
                ?: HouseholdProfile.defaultProfiles().first()
        }

    /**
     * Per-profile PIN verifier storage (salt + SHA-256 digest, never the
     * plaintext PIN — see [ProfilePinHashing]). Deliberately NOT profile
     * scoped via [pKey]: the verifier for an inactive profile must be
     * readable before switching to it. The key prefix contains "password"
     * on purpose so BackupRestore.sensitiveKeys() flags these entries.
     * Stored value is `"<saltHex>:<hashHex>"`.
     */
    private fun profilePinKey(profileId: String): String? =
        ProfileKeyPolicy.pinKey(profileId, KEY_PROFILE_PIN_PREFIX)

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
        val raw = safeGetString(key, null)?.trim().orEmpty()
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
        val target = currentList.firstOrNull { it.id == targetProfileId }
            ?: currentList.firstOrNull()
            ?: HouseholdProfile.defaultProfiles().first()
        activeProfileId = target.id
        return target
    }

    var hasCompletedOnboarding: Boolean
        get() = safeGetBoolean(KEY_ONBOARDED, false)
        set(value) = prefs.edit().putBoolean(KEY_ONBOARDED, value).apply()

    /**
     * Whether the cinematic intro overlay has been shown to completion at
     * least once. Starts false (first launch shows the intro); the VM marks
     * it seen via `markIntroSeen()` when the overlay finishes, after which
     * MainActivity can skip the intro on subsequent launches.
     */
    var seenIntro: Boolean
        get() = safeGetBoolean(KEY_SEEN_INTRO, false)
        set(value) = prefs.edit().putBoolean(KEY_SEEN_INTRO, value).apply()

    /**
     * Whether the first-launch notification-permission prompt has been shown.
     * One-shot: once the user answers (allow or deny) it never auto-prompts
     * again — Settings → Downloads has a manual re-request.
     */
    var notificationPermissionAsked: Boolean
        get() = safeGetBoolean(KEY_NOTIFICATION_PERMISSION_ASKED, false)
        set(value) = prefs.edit().putBoolean(KEY_NOTIFICATION_PERMISSION_ASKED, value).apply()

    fun getWatchedRecords(): List<WatchedMediaRecord> =
        getWatchedRecordsForKey(pKey(KEY_WATCHED_RECORDS))

    private fun getWatchedRecordsForKey(key: String): List<WatchedMediaRecord> =
        watchedRecordsCache.get(safeGetString(key, null))
            .sortedByDescending { it.lastWatchedAtMs }

    fun saveWatchedRecords(records: List<WatchedMediaRecord>): List<WatchedMediaRecord> =
        synchronized(rwLock) { saveWatchedRecordsForKey(pKey(KEY_WATCHED_RECORDS), records) }

    private fun saveWatchedRecordsForKey(
        key: String,
        records: List<WatchedMediaRecord>,
    ): List<WatchedMediaRecord> {
        val sorted = records.distinctBy { it.item.imdbId ?: it.item.id }
            .sortedByDescending { it.lastWatchedAtMs }
            .take(500)
        prefs.edit().putString(key, WatchedMediaRecord.listToJson(sorted)).apply()
        return sorted
    }

    // Read-modify-writes below capture the scoped key ONCE: evaluating pKey
    // again at write time let a profile switch landing between the read and
    // the write persist the OLD profile's mutated list under the NEW
    // profile's key (cross-profile corruption). Capturing first makes the
    // pair land entirely in the profile it started under.
    // They also hold rwLock: sync workers (Trakt/Simkl/Stremio) and the UI
    // mutate the same lists concurrently, and an unguarded read-modify-write
    // silently drops one side's update.
    fun upsertWatchedRecord(record: WatchedMediaRecord): List<WatchedMediaRecord> {
        val scopedKey = pKey(KEY_WATCHED_RECORDS)
        synchronized(rwLock) {
            val key = record.item.imdbId ?: record.item.id
            val current = getWatchedRecordsForKey(scopedKey).filterNot { (it.item.imdbId ?: it.item.id) == key }.toMutableList()
            current.add(0, record)
            return saveWatchedRecordsForKey(scopedKey, current)
        }
    }

    fun removeWatchedRecord(id: String): List<WatchedMediaRecord> {
        val scopedKey = pKey(KEY_WATCHED_RECORDS)
        synchronized(rwLock) {
            val updated = getWatchedRecordsForKey(scopedKey).filterNot { it.item.id == id || it.item.imdbId == id }
            return saveWatchedRecordsForKey(scopedKey, updated)
        }
    }

    var tmdbApiKey: String
        get() = safeGetString(KEY_TMDB_API_KEY, "").orEmpty()
        set(value) = prefs.edit().putString(KEY_TMDB_API_KEY, value.trim()).apply()

    var archiveSourceEnabled: Boolean
        get() = safeGetBoolean(KEY_ARCHIVE_SOURCE_ENABLED, true)
        set(value) = prefs.edit().putBoolean(KEY_ARCHIVE_SOURCE_ENABLED, value).apply()

    var tmdbSourceEnabled: Boolean
        get() = safeGetBoolean(KEY_TMDB_SOURCE_ENABLED, false)
        set(value) = prefs.edit().putBoolean(KEY_TMDB_SOURCE_ENABLED, value).apply()

    var ytsSourceEnabled: Boolean
        get() = safeGetBoolean(KEY_YTS_SOURCE_ENABLED, false)
        set(value) = prefs.edit().putBoolean(KEY_YTS_SOURCE_ENABLED, value).apply()

    var knabenSourceEnabled: Boolean
        get() = safeGetBoolean(KEY_KNABEN_SOURCE_ENABLED, false)
        set(value) = prefs.edit().putBoolean(KEY_KNABEN_SOURCE_ENABLED, value).apply()

    var streambertSourceEnabled: Boolean
        get() = safeGetBoolean(KEY_STREAMBERT_SOURCE_ENABLED, false)
        set(value) = prefs.edit().putBoolean(KEY_STREAMBERT_SOURCE_ENABLED, value).apply()

    var cinextmaSourceEnabled: Boolean
        get() = safeGetBoolean(KEY_CINEXTMA_SOURCE_ENABLED, false)
        set(value) = prefs.edit().putBoolean(KEY_CINEXTMA_SOURCE_ENABLED, value).apply()

    var cineproSourceEnabled: Boolean
        get() = safeGetBoolean(KEY_CINEPRO_SOURCE_ENABLED, false)
        set(value) = prefs.edit().putBoolean(KEY_CINEPRO_SOURCE_ENABLED, value).apply()

    var vidsrcMoonGetterEnabled: Boolean
        get() = safeGetBoolean(KEY_VIDSRC_MOONGETTER_SOURCE_ENABLED, false)
        set(value) = prefs.edit().putBoolean(KEY_VIDSRC_MOONGETTER_SOURCE_ENABLED, value).apply()

    var framextvSourceEnabled: Boolean
        get() = safeGetBoolean(KEY_FRAMEXTV_SOURCE_ENABLED, false)
        set(value) = prefs.edit().putBoolean(KEY_FRAMEXTV_SOURCE_ENABLED, value).apply()

    var cinejoySourceEnabled: Boolean
        get() = safeGetBoolean(KEY_CINEJOY_SOURCE_ENABLED, true)
        set(value) = prefs.edit().putBoolean(KEY_CINEJOY_SOURCE_ENABLED, value).apply()

    /** First-time hint next to the AI subtitle auto-sync row in the player menu. */
    var aiSubtitleHintSeen: Boolean
        get() = safeGetBoolean(KEY_AI_SUBTITLE_HINT_SEEN, false)
        set(value) = prefs.edit().putBoolean(KEY_AI_SUBTITLE_HINT_SEEN, value).apply()

    var genericSitesJson: String
        get() = safeGetString(KEY_GENERIC_SITES_JSON, "").orEmpty()
        set(value) = prefs.edit().putString(KEY_GENERIC_SITES_JSON, value).apply()

    var auddApiToken: String
        get() = safeGetString(KEY_AUDD_API_TOKEN, "").orEmpty()
        set(value) = prefs.edit().putString(KEY_AUDD_API_TOKEN, value.trim()).apply()

    fun syncSources() {
        Hdhub4uSource.setOverrideBase(hdhubBaseUrl)
        FourKhdhubSource.setOverrideBase(fourKBaseUrl)
        YtsSource.setOverrideBase(ytsBaseUrl)
        KnabenSource.setOverrideBase(knabenBaseUrl)
        FrameXtvSource.setOverrideBase(framextvBaseUrl)
        CinejoySource.setOverrideBase(cinejoyBaseUrl)
    }

    fun getWatchlist(): List<MediaItem> =
        watchlistCache.get(safeGetString(pKey(KEY_WATCHLIST), null))

    fun toggleWatchlist(item: MediaItem): List<MediaItem> = synchronized(rwLock) {
        val scopedKey = pKey(KEY_WATCHLIST)
        val current = watchlistCache.get(safeGetString(scopedKey, null)).toMutableList()
        val existingIdx = current.indexOfFirst { it.id == item.id }
        if (existingIdx >= 0) {
            current.removeAt(existingIdx)
        } else {
            current.add(0, item)
        }
        val trimmed = current.take(100)
        prefs.edit().putString(scopedKey, MediaItem.listToJson(trimmed)).apply()
        trimmed
    }

    fun replaceWatchlist(items: List<MediaItem>): List<MediaItem> = synchronized(rwLock) {
        val scopedKey = pKey(KEY_WATCHLIST)
        val trimmed = items.take(150)
        prefs.edit().putString(scopedKey, MediaItem.listToJson(trimmed)).apply()
        trimmed
    }

    /** Mixed-type favourites (ITEM/PERSON/QUERY pins), profile-scoped like the watchlist. */
    fun getFavoritePins(): List<FavoritePin> =
        favoritePinsCache.get(safeGetString(pKey(KEY_FAVORITE_PINS), null))

    fun saveFavoritePins(pins: List<FavoritePin>): List<FavoritePin> = synchronized(rwLock) {
        val scopedKey = pKey(KEY_FAVORITE_PINS)
        val trimmed = pins.mapNotNull { FavoritePinPolicy.normalize(it) }
            .distinctBy { it.key }
            .take(FavoritePinPolicy.MAX_PINS)
        prefs.edit().putString(scopedKey, FavoritePin.listToJson(trimmed)).apply()
        trimmed
    }

    fun toggleFavoritePin(pin: FavoritePin): List<FavoritePin> = synchronized(rwLock) {
        val scopedKey = pKey(KEY_FAVORITE_PINS)
        val current = favoritePinsCache.get(safeGetString(scopedKey, null))
        val next = FavoritePinPolicy.toggled(current, pin)
        prefs.edit().putString(scopedKey, FavoritePin.listToJson(next)).apply()
        next
    }

    fun clearFavoritePins(): List<FavoritePin> = synchronized(rwLock) {
        val scopedKey = pKey(KEY_FAVORITE_PINS)
        prefs.edit().remove(scopedKey).apply()
        emptyList()
    }

    /**
     * Subscribed series keys (`imdbId ?: id` of the subscribed item), distinct
     * from the watchlist: subscriptions only drive new-episode notifications
     * (see EpisodeReleaseNotifier). Profile-scoped like watchlist/history.
     */
    var subscribedSeriesKeys: Set<String>
        get() = safeGetStringSet(pKey(KEY_SUBSCRIBED_SERIES), emptySet())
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
        SmartPlaylist.listFromJson(safeGetString(pKey(KEY_SMART_PLAYLISTS), null))

    fun saveSmartPlaylists(list: List<SmartPlaylist>): List<SmartPlaylist> = synchronized(rwLock) {
        val scopedKey = pKey(KEY_SMART_PLAYLISTS)
        prefs.edit().putString(scopedKey, SmartPlaylist.listToJson(list)).apply()
        list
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
            val raw = safeGetString(pKey(KEY_SHUFFLE_SERIES), null) ?: return emptySet()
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

    fun getWatchedIds(): Set<String> = getWatchedIdsForKey(pKey(KEY_WATCHED_IDS))

    private fun getWatchedIdsForKey(key: String): Set<String> =
        safeGetStringSet(key, emptySet())?.toSet() ?: emptySet()

    fun setWatchedId(id: String, watched: Boolean): Set<String> = synchronized(rwLock) {
        val scopedKey = pKey(KEY_WATCHED_IDS)
        val next = getWatchedIdsForKey(scopedKey).toMutableSet()
        if (watched) next.add(id) else next.remove(id)
        prefs.edit().putStringSet(scopedKey, next).apply()
        next
    }

    fun replaceWatchedIds(ids: Set<String>): Set<String> = synchronized(rwLock) {
        val scopedKey = pKey(KEY_WATCHED_IDS)
        prefs.edit().putStringSet(scopedKey, ids).apply()
        ids
    }

    fun getWatchedEpisodes(): Map<String, Set<String>> =
        getWatchedEpisodesForKey(pKey(KEY_WATCHED_EPISODES))

    private fun getWatchedEpisodesForKey(scopedKey: String): Map<String, Set<String>> {
        val raw = safeGetString(scopedKey, null)
        val hit = watchedEpisodesEntry
        val parsed = if (hit != null && hit.first == raw) {
            hit.second
        } else {
            val fresh = parseWatchedEpisodesJson(raw)
            watchedEpisodesEntry = raw to fresh
            fresh
        }
        // Copy (map and sets) so callers cannot mutate the cached parse.
        val out = LinkedHashMap<String, Set<String>>(parsed.size)
        parsed.forEach { (seriesId, episodes) -> out[seriesId] = LinkedHashSet(episodes) }
        return out
    }

    private fun parseWatchedEpisodesJson(raw: String?): Map<String, Set<String>> {
        if (raw.isNullOrBlank()) return emptyMap()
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

    fun setEpisodeWatched(seriesId: String, epKey: String, watched: Boolean): Map<String, Set<String>> = synchronized(rwLock) {
        val scopedKey = pKey(KEY_WATCHED_EPISODES)
        val next = getWatchedEpisodesForKey(scopedKey).mapValues { it.value.toMutableSet() }.toMutableMap()
        val set = next.getOrPut(seriesId) { mutableSetOf() }
        if (watched) set.add(epKey) else set.remove(epKey)
        if (set.isEmpty()) next.remove(seriesId)
        val out = next.mapValues { it.value.toSet() }
        saveWatchedEpisodesForKey(scopedKey, out)
        out
    }

    fun saveWatchedEpisodes(map: Map<String, Set<String>>) = synchronized(rwLock) {
        saveWatchedEpisodesForKey(pKey(KEY_WATCHED_EPISODES), map)
    }

    private fun saveWatchedEpisodesForKey(scopedKey: String, map: Map<String, Set<String>>) {
        val root = org.json.JSONObject()
        map.forEach { (k, v) -> root.put(k, org.json.JSONArray(v.toList())) }
        prefs.edit().putString(scopedKey, root.toString()).apply()
    }

    fun getUserRatings(): Map<String, Int> = getUserRatingsForKey(pKey(KEY_USER_RATINGS))

    private fun getUserRatingsForKey(scopedKey: String): Map<String, Int> {
        val raw = safeGetString(scopedKey, null) ?: return emptyMap()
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

    fun setUserRating(id: String, rating10: Int): Map<String, Int> = synchronized(rwLock) {
        val scopedKey = pKey(KEY_USER_RATINGS)
        val next = getUserRatingsForKey(scopedKey).toMutableMap()
        if (rating10 <= 0) next.remove(id) else next[id] = rating10.coerceIn(1, 10)
        saveUserRatingsForKey(scopedKey, next)
        next
    }

    fun saveUserRatings(map: Map<String, Int>) = synchronized(rwLock) {
        saveUserRatingsForKey(pKey(KEY_USER_RATINGS), map)
    }

    private fun saveUserRatingsForKey(scopedKey: String, map: Map<String, Int>) {
        val obj = org.json.JSONObject()
        map.forEach { (k, v) -> obj.put(k, v) }
        prefs.edit().putString(scopedKey, obj.toString()).apply()
    }

    fun getHistory(): List<HistoryEntry> = getHistoryForKey(pKey(KEY_HISTORY))

    private fun getHistoryForKey(scopedKey: String): List<HistoryEntry> =
        historyCache.get(safeGetString(scopedKey, null))
            .sortedByDescending { it.updatedAt }

    fun saveHistoryEntry(entry: HistoryEntry): List<HistoryEntry> = synchronized(rwLock) {
        val scopedKey = pKey(KEY_HISTORY)
        val current = getHistoryForKey(scopedKey).toMutableList()
        current.removeAll { it.item.id == entry.item.id }
        current.add(0, entry)
        val trimmed = current.take(50)
        prefs.edit().putString(scopedKey, HistoryEntry.listToJson(trimmed)).apply()
        trimmed
    }

    fun replaceHistory(items: List<HistoryEntry>): List<HistoryEntry> = synchronized(rwLock) {
        val scopedKey = pKey(KEY_HISTORY)
        val trimmed = items.sortedByDescending { it.updatedAt }.take(50)
        prefs.edit().putString(scopedKey, HistoryEntry.listToJson(trimmed)).apply()
        trimmed
    }

    fun saveHistory(
        item: MediaItem,
        positionMs: Long,
        durationMs: Long,
        episodeLabel: String? = null,
    ): List<HistoryEntry> = synchronized(rwLock) {
        val scopedKey = pKey(KEY_HISTORY)
        if (positionMs < 5_000L && durationMs <= 0L) return getHistoryForKey(scopedKey)
        val current = getHistoryForKey(scopedKey).toMutableList()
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
        prefs.edit().putString(scopedKey, HistoryEntry.listToJson(trimmed)).apply()
        trimmed
    }

    /**
     * Removes exactly one history row identified by [rowKey]
     * (`ContinueWatchingPolicy.rowKeyFor`). Other episodes of the same show
     * are untouched.
     */
    fun removeHistoryRow(rowKey: String): List<HistoryEntry> = synchronized(rwLock) {
        val scopedKey = pKey(KEY_HISTORY)
        val updated = getHistoryForKey(scopedKey).filterNot { entry ->
            buildList {
                add(entry.item.imdbId?.trim()?.takeIf { it.isNotBlank() } ?: entry.item.id.trim())
                add(entry.season?.toString() ?: "s?")
                add(entry.episode?.toString() ?: "e?")
                add(entry.episodeLabel ?: "")
                add(if (entry.isNextUp) "next" else "played")
            }.joinToString("|") == rowKey
        }
        prefs.edit().putString(scopedKey, HistoryEntry.listToJson(updated)).apply()
        updated
    }

    fun removeHistory(itemId: String): List<HistoryEntry> = synchronized(rwLock) {
        val scopedKey = pKey(KEY_HISTORY)
        val updated = getHistoryForKey(scopedKey).filterNot { it.item.id == itemId }
        prefs.edit().putString(scopedKey, HistoryEntry.listToJson(updated)).apply()
        updated
    }

    /**
     * Removes every history entry whose item id OR `imdbId ?: id` key is in
     * [keys]. Used by hide-history so an item stored under a different id
     * shape still gets removed.
     */
    fun removeHistoryForKeys(keys: Set<String>): List<HistoryEntry> = synchronized(rwLock) {
        val scopedKey = pKey(KEY_HISTORY)
        val clean = keys.map { it.trim() }.filter { it.isNotBlank() }.toSet()
        if (clean.isEmpty()) return getHistoryForKey(scopedKey)
        val updated = getHistoryForKey(scopedKey).filterNot { entry ->
            val entryKey = entry.item.imdbId?.trim()?.takeIf { it.isNotBlank() } ?: entry.item.id
            entry.item.id in clean || entryKey in clean
        }
        prefs.edit().putString(scopedKey, HistoryEntry.listToJson(updated)).apply()
        updated
    }

    /**
     * Items the user removed from Continue Watching (profile-scoped item
     * keys, `imdbId ?: id`). The history entries themselves stay intact;
     * only the Continue Watching derivation filters these keys out.
     */
    var dismissedContinueWatchingKeys: Set<String>
        get() = safeGetStringSet(pKey(KEY_DISMISSED_CONTINUE_WATCHING), emptySet())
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
        synchronized(rwLock) { prefs.edit().remove(pKey(KEY_HISTORY)).apply() }
        return emptyList()
    }

    fun clearWatchlist(): List<MediaItem> {
        synchronized(rwLock) { prefs.edit().remove(pKey(KEY_WATCHLIST)).apply() }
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
            // Per-profile: cached rows were fetched through the profile's
            // blocked-addon/kids filtering, so a global cache flashed the
            // previous profile's (possibly unfiltered) rows after a switch
            // or cold start under a restricted profile.
            prefs.edit().putString(pKey(KEY_HOME_CACHE), root.toString()).apply()
        }
    }

    fun clearHomeCache() {
        runCatching { prefs.edit().remove(pKey(KEY_HOME_CACHE)).apply() }
    }

    fun getHomeCache(): CachedHome? {
        val raw = safeGetString(pKey(KEY_HOME_CACHE), null) ?: return null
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
        val rawV3 = safeGetString(KEY_ADDONS, null)
        val parsedV3 = StremioAddonConfig.listFromJson(rawV3)
        if (parsedV3.isNotEmpty()) return parsedV3

        // Migrate any user addons from v2 and ensure Torrentio default is present
        val oldV2 = StremioAddonConfig.listFromJson(safeGetString(KEY_ADDONS_V2, null))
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
        NuvioPluginConfig.listFromJson(safeGetString(KEY_NUVIO_PLUGINS, null))

    fun saveNuvioPlugins(plugins: List<NuvioPluginConfig>) {
        prefs.edit().putString(KEY_NUVIO_PLUGINS, NuvioPluginConfig.listToJson(plugins)).apply()
    }

    var nuvioPluginsEnabled: Boolean
        get() = safeGetBoolean(KEY_NUVIO_ENABLED, true)
        set(value) = prefs.edit().putBoolean(KEY_NUVIO_ENABLED, value).apply()

    var nuvioGroupByRepo: Boolean
        get() = safeGetBoolean(KEY_NUVIO_GROUP_BY_REPO, false)
        set(value) = prefs.edit().putBoolean(KEY_NUVIO_GROUP_BY_REPO, value).apply()

    var torrServeUrl: String
        get() = safeGetString(KEY_TORRSERVE_URL, "").orEmpty()
        set(value) = prefs.edit().putString(KEY_TORRSERVE_URL, normalizeBase(value)).apply()

    var realDebridKey: String
        get() = safeGetString(KEY_RD_KEY, "").orEmpty()
        set(value) = prefs.edit().putString(KEY_RD_KEY, value.trim()).apply()

    var torBoxKey: String
        get() = safeGetString(KEY_TORBOX_KEY, "").orEmpty()
        set(value) = prefs.edit().putString(KEY_TORBOX_KEY, value.trim()).apply()

    var allDebridKey: String
        get() = safeGetString(KEY_AD_KEY, "").orEmpty()
        set(value) = prefs.edit().putString(KEY_AD_KEY, value.trim()).apply()

    var premiumizeKey: String
        get() = safeGetString(KEY_PREMIUMIZE_KEY, "").orEmpty()
        set(value) = prefs.edit().putString(KEY_PREMIUMIZE_KEY, value.trim()).apply()

    var subdlApiKey: String
        get() = safeGetString(KEY_SUBDL_API_KEY, "").orEmpty()
        set(value) = prefs.edit().putString(KEY_SUBDL_API_KEY, value.trim()).apply()

    // Player "set as default for all videos" (PlayerDefaultsKeys in PlayerExtras).
    var playerDefaultAudioLangHint: String?
        get() = safeGetString(PlayerDefaultsKeys.KEY_AUDIO_LANG_HINT, "").orEmpty().takeIf { it.isNotBlank() }
        set(value) = prefs.edit().putString(PlayerDefaultsKeys.KEY_AUDIO_LANG_HINT, value.orEmpty()).apply()

    var playerDefaultSubLangHint: String?
        get() = safeGetString(PlayerDefaultsKeys.KEY_SUB_LANG_HINT, "").orEmpty().takeIf { it.isNotBlank() }
        set(value) = prefs.edit().putString(PlayerDefaultsKeys.KEY_SUB_LANG_HINT, value.orEmpty()).apply()

    var playerDefaultSubDelaySec: Double
        get() = safeGetFloat(PlayerDefaultsKeys.KEY_SUB_DELAY_SEC, 0f).toDouble()
        set(value) = prefs.edit().putFloat(PlayerDefaultsKeys.KEY_SUB_DELAY_SEC, value.toFloat()).apply()

    var playerDefaultAudioDelayMs: Int
        get() = safeGetInt(PlayerDefaultsKeys.KEY_AUDIO_DELAY_MS, 0)
        set(value) = prefs.edit().putInt(PlayerDefaultsKeys.KEY_AUDIO_DELAY_MS, value).apply()

    var traktClientId: String
        get() = safeGetString(pKey(KEY_TRAKT_CLIENT_ID), "").orEmpty()
        set(value) = prefs.edit().putString(pKey(KEY_TRAKT_CLIENT_ID), value.trim()).apply()

    var traktClientSecret: String
        get() = safeGetString(pKey(KEY_TRAKT_CLIENT_SECRET), "").orEmpty()
        set(value) = prefs.edit().putString(pKey(KEY_TRAKT_CLIENT_SECRET), value.trim()).apply()

    var traktAccessToken: String
        get() = safeGetString(pKey(KEY_TRAKT_ACCESS_TOKEN), "").orEmpty()
        set(value) = prefs.edit().putString(pKey(KEY_TRAKT_ACCESS_TOKEN), value.trim()).apply()

    var traktRefreshToken: String
        get() = safeGetString(pKey(KEY_TRAKT_REFRESH_TOKEN), "").orEmpty()
        set(value) = prefs.edit().putString(pKey(KEY_TRAKT_REFRESH_TOKEN), value.trim()).apply()

    var traktUsername: String
        get() = safeGetString(pKey(KEY_TRAKT_USERNAME), "").orEmpty()
        set(value) = prefs.edit().putString(pKey(KEY_TRAKT_USERNAME), value.trim()).apply()

    var traktOAuthState: String
        // Profile-scoped like the tokens: a state minted for profile A must
        // never be consumable by profile B's redirect handler, and profile
        // switch/deletion clears it with the rest of the flow.
        get() = safeGetString(pKey(KEY_TRAKT_OAUTH_STATE), "").orEmpty()
        set(value) = prefs.edit().putString(pKey(KEY_TRAKT_OAUTH_STATE), value.trim()).apply()

    var traktCodeVerifier: String
        get() = safeGetString(pKey(KEY_TRAKT_CODE_VERIFIER), "").orEmpty()
        set(value) = prefs.edit().putString(pKey(KEY_TRAKT_CODE_VERIFIER), value.trim()).apply()

    var traktLastActivitiesSig: String
        get() = safeGetString(pKey(KEY_TRAKT_LAST_SIG), "").orEmpty()
        set(value) = prefs.edit().putString(pKey(KEY_TRAKT_LAST_SIG), value.trim()).apply()

    val isTraktConnected: Boolean
        get() = traktAccessToken.isNotBlank() && traktClientId.isNotBlank()

    var simklClientId: String
        get() = safeGetString(pKey(KEY_SIMKL_CLIENT_ID), "").orEmpty()
        set(value) = prefs.edit().putString(pKey(KEY_SIMKL_CLIENT_ID), value.trim()).apply()

    var simklAccessToken: String
        get() = safeGetString(pKey(KEY_SIMKL_ACCESS_TOKEN), "").orEmpty()
        set(value) = prefs.edit().putString(pKey(KEY_SIMKL_ACCESS_TOKEN), value.trim()).apply()

    val isSimklConnected: Boolean
        get() = simklAccessToken.isNotBlank() && simklClientId.isNotBlank()

    var stremioCoreAuthKey: String
        // Profile-scoped like every other auth credential: a Stremio connect
        // made under profile A must not light up as connected for profile B.
        get() = safeGetString(pKey(KEY_STREMIO_CORE_AUTH_KEY), "").orEmpty()
        set(value) = prefs.edit().putString(pKey(KEY_STREMIO_CORE_AUTH_KEY), value.trim()).apply()

    var stremioCoreEmail: String
        get() = safeGetString(pKey(KEY_STREMIO_CORE_EMAIL), "").orEmpty()
        set(value) = prefs.edit().putString(pKey(KEY_STREMIO_CORE_EMAIL), value.trim()).apply()

    var anilistAccessToken: String
        get() = safeGetString(pKey(KEY_ANILIST_ACCESS_TOKEN), "").orEmpty()
        set(value) = prefs.edit().putString(pKey(KEY_ANILIST_ACCESS_TOKEN), value.trim()).apply()

    val isStremioCoreConnected: Boolean
        get() = stremioCoreAuthKey.isNotBlank()

    val isAniListConnected: Boolean
        get() = anilistAccessToken.isNotBlank()

    fun getCustomLists(): List<CustomListConfig> =
        CustomListConfig.listFromJson(safeGetString(pKey(KEY_CUSTOM_LISTS), null))

    fun saveCustomLists(list: List<CustomListConfig>) {
        prefs.edit().putString(pKey(KEY_CUSTOM_LISTS), CustomListConfig.listToJson(list)).apply()
    }

    var downloadConfig: DownloadConfig
        get() = DownloadConfig(
            downloadTreeUri = safeGetString(KEY_DL_TREE_URI, "").orEmpty(),
            directoryLabel = safeGetString(KEY_DL_DIR_LABEL, "").orEmpty(),
            preferredResolution = safeGetString(KEY_DL_RES, "Auto").orEmpty().ifBlank { "Auto" },
            maxSizeGb = safeGetFloat(KEY_DL_MAX_GB, 0f),
            wifiOnly = safeGetBoolean(KEY_DL_WIFI_ONLY, false),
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
    // Deliberately NOT profile-scoped: the single DownloadService owns one
    // device-level queue (and one SAF tree); see the audit report — scoping
    // this key without partitioning the service's in-memory flow would
    // persist one profile's queue under another after a mid-download switch.
    fun getDownloads(): List<DownloadTask> =
        DownloadTask.listFromJson(safeGetString(KEY_DOWNLOADS, null))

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
    fun exportAllEntries(): Map<String, Any?> = HashMap(prefs.all).filterKeys { key ->
        // Never export ephemeral/brute-forceable auth material: a PIN
        // verifier is one salted SHA-256 over a low-entropy PIN (instant
        // offline brute force), and OAuth state/verifier have no restore
        // value. Credentials (API keys/tokens) stay exportable behind the
        // existing sensitive-keys warning; these are re-set on restore.
        val k = key.lowercase()
        !k.startsWith("profile_password_pin") &&
            !k.contains("oauth_state") &&
            !k.contains("code_verifier")
    }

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
     * writes), only when [SharedPreferences.Editor.commit] persisted them.
     * @throws java.io.IOException when `commit()` returns `false` (disk
     * full/cancelled): the in-memory map has already been replaced, so
     * without this the caller reports a successful restore, exits, and the
     * restart silently resurrects the pre-restore file.
     */
    fun importAllEntries(entries: Map<String, Any?>): Int {
        // Enforce the restore sanitization at the single choke point, so no
        // caller (present/future) bypasses the pin/token/oauth drops and
        // downloads-queue hardening that sanitizeRestoredEntry applies.
        val safe = mutableMapOf<String, Any?>()
        for ((k, v) in entries) {
            if (v == null) continue
            val result = BackupRestore.sanitizeRestoredEntry(k, v) ?: continue
            if (result is String || result is Boolean || result is Int ||
                result is Long || result is Float || result is Set<*>
            ) {
                safe[k] = result
            }
        }
        // Preserve security-critical keys across restore: a backup must never
        // be able to wipe or overwrite PIN hashes, launch/settings PIN gates,
        // or the active profile pointer (crafted-backup PIN bypass).
        var written = 0
        synchronized(rwLock) {
        val protectedKeys = listOf(
            "require_pin_on_launch_v1", "lock_settings_with_pin_v1",
            "active_profile_id_v1", "household_profiles_v1",
        ) + prefs.all.keys.filter { it.startsWith("profile_password_pin_v1") }
        val preserved = protectedKeys.associateWith { prefs.all[it] }
        val editor = prefs.edit()
        editor.clear()
        for ((k, v) in preserved) {
            when (v) {
                is String -> editor.putString(k, v)
                is Boolean -> editor.putBoolean(k, v)
                is Int -> editor.putInt(k, v)
                is Long -> editor.putLong(k, v)
                is Float -> editor.putFloat(k, v)
                is Set<*> -> editor.putStringSet(k, v.filterIsInstance<String>().toSet())
            }
        }
        for ((key, value) in safe) {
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
        if (!editor.commit()) throw java.io.IOException("Failed to persist restored preferences")
        }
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
        CloudStreamPluginConfig.listFromJson(safeGetString(KEY_CLOUDSTREAM_PLUGINS, null))

    fun saveCloudStreamPlugins(list: List<CloudStreamPluginConfig>) {
        prefs.edit().putString(KEY_CLOUDSTREAM_PLUGINS, CloudStreamPluginConfig.listToJson(list)).apply()
    }

    var cloudStreamEnabled: Boolean
        get() = safeGetBoolean(KEY_CLOUDSTREAM_ENABLED, true)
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
        val schemeEnd = trimmed.indexOf("://")
        if (schemeEnd > 0) {
            val scheme = trimmed.substring(0, schemeEnd).lowercase()
            if (scheme == "http" || scheme == "https") {
                val candidate = scheme + trimmed.substring(schemeEnd)
                return if (Http.isAcceptableContentUrl(candidate)) candidate else ""
            }
        }
        val normalized = "https://$trimmed"
        // Reject override bases pointing at non-public/unsafe hosts; fall
        // back to the built-in default by storing an empty value.
        return if (Http.isAcceptableContentUrl(normalized)) normalized else ""
    }

    companion object {
        private const val KEY_HDHUB_BASE = "hdhub_base_url"
        private const val KEY_FOURK_BASE = "fourk_base_url"
        private const val KEY_YTS_BASE = "yts_base_url"
        private const val KEY_KNABEN_BASE = "knaben_base_url"
        private const val KEY_FRAMEXTV_BASE = "framextv_base_url"
        private const val KEY_CINEJOY_BASE = "cinejoy_base_url"
        private const val KEY_MOVIEBOX_BASE = "moviebox_base_url"
        private const val KEY_CASTLE_BASE = "castle_base_url"
        private const val KEY_ANIFAM_BASE = "anifam_base_url"
        private const val KEY_PIKASHOW_BASE = "pikashow_base_url"
        private const val KEY_MXPLAYER_BASE = "mxplayer_base_url"
        private const val KEY_EMBED_SERVERS_URL = "embed_servers_url"
        private const val KEY_PREBUILT_SITES_SEEDED = "prebuilt_sites_seeded_v1"
        private const val KEY_AUTO_PLAY = "auto_play_best"
        private const val KEY_PREFERRED_SOURCE_LABELS = "preferred_source_labels_v1"
        private const val KEY_PREFERRED_SUBTITLE_LANG = "preferred_subtitle_lang_v1"
        private const val KEY_STREAM_INCLUDE_TEXT = "stream_include_text_v1"
        private const val KEY_STREAM_EXCLUDE_TEXT = "stream_exclude_text_v1"
        private const val KEY_SAFE_MODE_ENABLED = "safe_mode_enabled_v1"
        private const val KEY_ANONYMOUS_ANALYTICS_ENABLED = "anonymous_analytics_enabled_v1"
        private const val KEY_SUBSCRIBED_SERIES = "subscribed_series_keys_v1"
        private const val KEY_SMART_PLAYLISTS = "smart_playlists_v1"
        private const val KEY_SHUFFLE_SERIES = "shuffle_series_keys_v1"
        private const val KEY_APP_UPDATE_ENABLED = "app_update_enabled"
        private const val KEY_APP_UPDATE_CHANNEL = "app_update_channel"
        private const val KEY_LAN_CAST_AUDIO_PHONE = "lan_cast_audio_phone_v1"
        private const val KEY_LAN_CAST_AUTO_ON_PLAY = "lan_cast_auto_on_play_v1"
        private const val KEY_LAN_CAST_TOKEN = "lan_cast_token_v1"
        private const val KEY_DEFAULT_LANGUAGE = "default_language_v1"
        private const val KEY_APP_UPDATE_DISMISSED_VERSION = "app_update_dismissed_version"
        private const val KEY_ADMIN_ANNOUNCEMENT_DISMISSED_ID = "admin_announcement_dismissed_id"
        private const val KEY_APP_UPDATE_LAST_CHECK_AT = "app_update_last_check_at"
        private const val KEY_APP_UPDATE_LAST_CHECKED_VERSION = "app_update_last_checked_version"
        private const val KEY_ENGINE_MODE = "engine_mode"
        private const val KEY_THEME_PRESET = "theme_preset"
        private const val KEY_GLASS_ENABLED = "glass_enabled_v1"
        private const val KEY_GLASS_STYLE = "glass_style_v1"
        private const val KEY_GLASS_BLUR = "glass_blur_strength_v1"
        private const val KEY_GLASS_REFRACTION = "glass_refraction_v1"
        private const val KEY_GLASS_TINT = "glass_tint_opacity_v1"
        private const val KEY_GLASS_LENS_DEPTH = "glass_lens_depth_v1"
        private const val KEY_GLASS_CHROMATIC = "glass_chromatic_v1"
        private const val KEY_ENTER_ANIMATION = "enter_animation_v1"
        private const val KEY_AMBIENT_BRIGHTNESS = "ambient_brightness_v1"
        private const val KEY_AMBIENT_SENSITIVITY = "ambient_sensitivity_v1"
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
        private const val KEY_PLAYER_AUDIO_AMBIENT = "player_audio_ambient_v1"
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
        private const val KEY_NOTIFICATION_PERMISSION_ASKED = "notification_permission_asked_v1"
        private const val KEY_WATCHED_RECORDS = "watched_records_v1"
        private const val KEY_TMDB_API_KEY = "tmdb_api_key_v1"
        private const val KEY_ARCHIVE_SOURCE_ENABLED = "archive_source_enabled"
        private const val KEY_TMDB_SOURCE_ENABLED = "tmdb_source_enabled"
        private const val KEY_YTS_SOURCE_ENABLED = "yts_source_enabled"
        private const val KEY_KNABEN_SOURCE_ENABLED = "knaben_source_enabled"
        private const val KEY_STREAMBERT_SOURCE_ENABLED = "streambert_source_enabled"
        private const val KEY_CINEXTMA_SOURCE_ENABLED = "cinextma_source_enabled"
        private const val KEY_CINEPRO_SOURCE_ENABLED = "cinepro_source_enabled"
        private const val KEY_VIDSRC_MOONGETTER_SOURCE_ENABLED = "vidsrc_moonggetter_source_enabled"
        private const val KEY_FRAMEXTV_SOURCE_ENABLED = "framextv_source_enabled"
        private const val KEY_CINEJOY_SOURCE_ENABLED = "cinejoy_source_enabled"
        private const val KEY_AI_SUBTITLE_HINT_SEEN = "ai_subtitle_hint_seen"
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

        /**
         * Every base key stored through [pKey]. [saveProfiles] purges exactly
         * these (+ the PIN verifier) for a removed profile; adding a new
         * profile-scoped key REQUIRES adding its base here, or deleted
         * profiles will orphan it. Device-level keys (downloads queue,
         * debrid/addon credentials, home-feed device prefs, updater state)
         * are deliberately absent: they are shared by design.
         */
        private val SCOPED_BASE_KEYS = listOf(
            KEY_WATCHED_RECORDS,
            KEY_WATCHLIST,
            KEY_FAVORITE_PINS,
            KEY_SUBSCRIBED_SERIES,
            KEY_SMART_PLAYLISTS,
            KEY_SHUFFLE_SERIES,
            KEY_WATCHED_IDS,
            KEY_WATCHED_EPISODES,
            KEY_USER_RATINGS,
            KEY_HISTORY,
            KEY_DISMISSED_CONTINUE_WATCHING,
            KEY_TRAKT_CLIENT_ID,
            KEY_TRAKT_CLIENT_SECRET,
            KEY_TRAKT_ACCESS_TOKEN,
            KEY_TRAKT_REFRESH_TOKEN,
            KEY_TRAKT_USERNAME,
            KEY_TRAKT_LAST_SIG,
            KEY_TRAKT_OAUTH_STATE,
            KEY_TRAKT_CODE_VERIFIER,
            KEY_SIMKL_CLIENT_ID,
            KEY_SIMKL_ACCESS_TOKEN,
            KEY_STREMIO_CORE_AUTH_KEY,
            KEY_STREMIO_CORE_EMAIL,
            KEY_ANILIST_ACCESS_TOKEN,
            KEY_CUSTOM_LISTS,
            KEY_HOME_CACHE,
            KEY_EPISODE_NOTIFIED_KEYS,
            KEY_EPISODE_LAST_CHECK_AT,
            SearchHistoryStore.KEY,
        )
    }
}
