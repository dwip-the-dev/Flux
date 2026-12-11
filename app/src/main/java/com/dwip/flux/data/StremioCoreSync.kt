package com.dwip.flux.data

import org.json.JSONArray
import org.json.JSONObject

/**
 * Session returned by the Stremio auth endpoints.
 *
 * [authKey] is the opaque key returned as `authKey`; [userId] and [email]
 * are best-effort fields taken from the nested `user` object.
 */
data class CoreSession(
    val authKey: String,
    val userId: String? = null,
    val email: String? = null,
)

/**
 * Own minimal model for a Stremio Core `libraryItem`.
 *
 * Only the fields Flux needs for sync are kept. On the wire a library item
 * is understood to look like:
 * `{_id, name, type, poster, posterShape, year, imdbRating, genres,
 * releaseInfo, director, cast, behaviorHints,
 * state:{lastWatched, timeWatched, timeOffset, duration, video_id,
 * overallTimeWatched, timesWatched, episode, ...}, removed, temp}`
 * and this model maps: `_id`/`id` -> [id], `state.timeOffset` ->
 * [progressMs], `state.duration` -> [durationMs], `state.lastWatched`
 * (epoch seconds, see below) -> [lastWatchedMs], `state.video_id` ->
 * [videoId]. All other wire fields are ignored.
 */
data class CoreLibraryItem(
    val id: String,
    val removed: Boolean = false,
    val name: String? = null,
    val type: String? = null,
    val poster: String? = null,
    val year: String? = null,
    val lastWatchedMs: Long? = null,
    val progressMs: Long? = null,
    val durationMs: Long? = null,
    val videoId: String? = null,
)

/**
 * Pure payload builders / response parsers for Stremio Core auth + the
 * library datastore. No network code lives here: the caller performs the
 * HTTP requests using these strings and [authHeaders].
 *
 * Reimplemented from the public Stremio Core API shapes; no Stremio source
 * code was copied. Assumptions (verify against a live account before
 * shipping real sync, as these endpoints are not officially documented for
 * third-party clients):
 *
 * - Auth: `POST {AUTH_BASE}/login` and `POST {AUTH_BASE}/register`, both
 *   with body `{"email","password"}` (register is assumed to accept the
 *   same two fields; no extra fields are sent), responding with
 *   `{"authKey": "...", "user": {"id", "email", "fbid", ...}}`.
 * - Datastore: `POST {CORE_BASE}/datastore` with a JSON-RPC style envelope
 *   `{"id": <requestId>, "method": "datastore",
 *   "params": {"collection": "libraryItem", "command": "get"|"put",
 *   "keys": [...] | "changes": [...]}}`, responding with
 *   `{"result": [...]}` for get and `{"result": {"success": true}}` for
 *   put. The auth key is sent as an `Authorization: Bearer <authKey>`
 *   header via [authHeaders]; if a deployment instead expects the key
 *   inside the payload, the caller must adapt at the transport layer.
 * - `state.lastWatched` is epoch **seconds** on the wire. Parsing converts
 *   it to milliseconds with this heuristic: a value `< 100_000_000_000`
 *   (1e11) is treated as seconds and multiplied by 1000; a value at or
 *   above that threshold is treated as already-milliseconds. Writing
 *   divides milliseconds by 1000 (truncating any sub-second remainder).
 *   `state.timeOffset` and `state.duration` are assumed to already be in
 *   milliseconds on the wire and are passed through unchanged.
 * - Parsers never throw: malformed JSON, missing fields and junk array
 *   entries yield `null` / empty / `false` or are skipped per-item.
 */
object StremioCoreSync {
    const val AUTH_BASE = "https://www.strem.io/api/auth"
    const val CORE_BASE = "https://www.strem.io/sync/stremio-core/api"

    /** Datastore collection holding library items. */
    const val LIBRARY_COLLECTION = "libraryItem"

    /** Values below this are treated as epoch seconds, not milliseconds. */
    private const val EPOCH_SECONDS_THRESHOLD = 100_000_000_000L

    // ------------------------------------------------------------------
    // Auth payloads / parsing
    // ------------------------------------------------------------------

    /**
     * Body for `POST {AUTH_BASE}/login`: `{"email","password"}`.
     * The email is trimmed; the password is sent exactly as given.
     */
    fun loginPayload(email: String, password: String): String = authPayload(email, password)

    /**
     * Body for `POST {AUTH_BASE}/register`. Assumed to be the same
     * `{"email","password"}` shape as login; no extra fields are sent.
     */
    fun registerPayload(email: String, password: String): String = authPayload(email, password)

    private fun authPayload(email: String, password: String): String = JSONObject().apply {
        put("email", email.trim())
        put("password", password)
    }.toString()

    /**
     * Parses an auth response (`{"authKey": "...", "user": {...}}`; a
     * wrapping `{"result": {...}}` object is also accepted). Returns null
     * when the auth key is missing/blank or the JSON is malformed.
     * `user.id` (falling back to `user._id`) and `user.email` are taken
     * tolerantly and stay null when absent.
     */
    fun parseAuthResponse(json: String): CoreSession? = try {
        if (json.isBlank()) {
            null
        } else {
            val root = JSONObject(json)
            val holder = root.optJSONObject("result") ?: root
            val authKey = flexibleString(holder, "authKey")
                ?: flexibleString(holder, "auth_key")
                ?: return null
            val user = holder.optJSONObject("user") ?: root.optJSONObject("user")
            val userId = user?.let {
                flexibleString(it, "id") ?: flexibleString(it, "_id") ?: flexibleString(it, "uid")
            }
            val email = user?.let { flexibleString(it, "email") } ?: flexibleString(holder, "email")
            CoreSession(authKey = authKey, userId = userId, email = email)
        }
    } catch (_: Exception) {
        null
    }

    /**
     * `{"Authorization": "Bearer <authKey>"}` for a non-blank key
     * (surrounding whitespace on the key is trimmed), or an empty map for
     * a blank key so callers can simply addAll the result.
     */
    fun authHeaders(authKey: String): Map<String, String> =
        if (authKey.isBlank()) {
            emptyMap()
        } else {
            mapOf("Authorization" to "Bearer ${authKey.trim()}")
        }

    // ------------------------------------------------------------------
    // Datastore payloads
    // ------------------------------------------------------------------

    /**
     * Envelope for a datastore `get`:
     * `{"id": requestId, "method": "datastore",
     * "params": {"collection", "command": "get", "keys": [...]}}`.
     * Blank keys are dropped; a blank [collection] falls back to
     * [LIBRARY_COLLECTION].
     */
    fun datastoreGetPayload(requestId: Long, collection: String, keys: List<String>): String {
        val params = JSONObject().apply {
            put("collection", collection.trim().ifBlank { LIBRARY_COLLECTION })
            put("command", "get")
            put("keys", JSONArray().apply {
                keys.forEach { key -> if (key.isNotBlank()) put(key) }
            })
        }
        return envelope(requestId, params).toString()
    }

    /**
     * Envelope for a datastore `put`. Each change is serialized minimally
     * as `{_id, removed, state:{timeOffset, duration, lastWatched}}`:
     * null state fields are omitted, the `state` object itself is omitted
     * when every state field is null, `lastWatched` is written in epoch
     * seconds, and items with a blank id are skipped. Other model fields
     * (name, poster, videoId, ...) are intentionally not sent.
     */
    fun datastorePutPayload(
        requestId: Long,
        collection: String,
        changes: List<CoreLibraryItem>,
    ): String {
        val changesArr = JSONArray()
        changes.forEach { item ->
            val id = item.id.trim()
            if (id.isBlank()) return@forEach
            val change = JSONObject().apply {
                put("_id", id)
                put("removed", item.removed)
                val state = JSONObject().apply {
                    item.progressMs?.takeIf { it >= 0L }?.let { put("timeOffset", it) }
                    item.durationMs?.takeIf { it >= 0L }?.let { put("duration", it) }
                    item.lastWatchedMs?.takeIf { it > 0L }?.let { put("lastWatched", it / 1000L) }
                }
                if (state.length() > 0) put("state", state)
            }
            changesArr.put(change)
        }
        val params = JSONObject().apply {
            put("collection", collection.trim().ifBlank { LIBRARY_COLLECTION })
            put("command", "put")
            put("changes", changesArr)
        }
        return envelope(requestId, params).toString()
    }

    private fun envelope(requestId: Long, params: JSONObject): JSONObject = JSONObject().apply {
        put("id", requestId)
        put("method", "datastore")
        put("params", params)
    }

    // ------------------------------------------------------------------
    // Datastore parsing
    // ------------------------------------------------------------------

    /**
     * Parses library items from a datastore `get` response: the `result`
     * array of `{"result": [...]}` or a top-level JSON array. Entries
     * with a blank `_id`/`id` and non-object junk are skipped; every
     * other field is mapped tolerantly (see [CoreLibraryItem]) and a bad
     * field degrades to null/false instead of dropping the item.
     * Malformed input yields an empty list.
     */
    fun parseDatastoreItems(json: String): List<CoreLibraryItem> = try {
        val trimmed = json.trim()
        if (trimmed.isEmpty()) {
            emptyList()
        } else {
            val arr: JSONArray? = if (trimmed.startsWith("[")) {
                JSONArray(trimmed)
            } else {
                val result = JSONObject(trimmed).opt("result")
                result as? JSONArray
            }
            if (arr == null) {
                emptyList()
            } else {
                (0 until arr.length()).mapNotNull { i ->
                    arr.optJSONObject(i)?.let(::parseLibraryItem)
                }
            }
        }
    } catch (_: Exception) {
        emptyList()
    }

    /**
     * True when a datastore `put` response reports success, i.e.
     * `{"result": {"success": true}}`, `{"result": true}`, or a top-level
     * `{"success": true}`. Anything else (including malformed input) is
     * false.
     */
    fun parseDatastorePutResult(json: String): Boolean = try {
        val trimmed = json.trim()
        when {
            trimmed.isEmpty() -> false
            trimmed.equals("true", ignoreCase = true) -> true
            else -> {
                val root = JSONObject(trimmed)
                when (val result = root.opt("result")) {
                    is Boolean -> result
                    is JSONObject -> optBooleanFlexible(result, "success", fallback = false)
                    is String -> result.equals("true", ignoreCase = true)
                    else -> optBooleanFlexible(root, "success", fallback = false)
                }
            }
        }
    } catch (_: Exception) {
        false
    }

    // ------------------------------------------------------------------
    // Tolerant field extraction helpers (never throw)
    // ------------------------------------------------------------------

    private fun parseLibraryItem(obj: JSONObject): CoreLibraryItem? {
        val id = flexibleString(obj, "_id") ?: flexibleString(obj, "id") ?: return null
        val state = obj.optJSONObject("state")
        val lastWatchedRaw = optLongFlexible(state, "lastWatched")
            ?: optLongFlexible(obj, "lastWatched")
        return CoreLibraryItem(
            id = id,
            removed = optBooleanFlexible(obj, "removed", fallback = false),
            name = flexibleString(obj, "name"),
            type = flexibleString(obj, "type"),
            poster = flexibleString(obj, "poster"),
            year = flexibleYear(obj),
            lastWatchedMs = epochToMs(lastWatchedRaw),
            progressMs = optLongFlexible(state, "timeOffset")
                ?: optLongFlexible(obj, "timeOffset"),
            durationMs = optLongFlexible(state, "duration")
                ?: optLongFlexible(obj, "duration"),
            videoId = flexibleString(state, "video_id")
                ?: flexibleString(state, "videoId")
                ?: flexibleString(obj, "video_id")
                ?: flexibleString(obj, "videoId"),
        )
    }

    /** Epoch seconds -> ms below the threshold; at/above it, already ms. */
    private fun epochToMs(raw: Long?): Long? {
        if (raw == null || raw <= 0L) return null
        return if (raw < EPOCH_SECONDS_THRESHOLD) raw * 1000L else raw
    }

    /** `year` as a string (numbers are stringified), else the first
     *  4-digit year found in `releaseInfo`, else null. */
    private fun flexibleYear(obj: JSONObject): String? {
        flexibleString(obj, "year")?.let { return it }
        val releaseInfo = flexibleString(obj, "releaseInfo") ?: return null
        return Regex("""\d{4}""").find(releaseInfo)?.value
    }

    private fun flexibleString(obj: JSONObject?, key: String): String? {
        if (obj == null || !obj.has(key) || obj.isNull(key)) return null
        return when (val value = obj.opt(key)) {
            is String -> value.trim().takeIf { it.isNotBlank() && !it.equals("null", ignoreCase = true) }
            is Number -> numberToString(value)
            else -> null
        }
    }

    private fun numberToString(value: Number): String = when (value) {
        is Double, is Float -> {
            val d = value.toDouble()
            if (d.isFinite() && d % 1.0 == 0.0) d.toLong().toString() else value.toString()
        }
        else -> value.toString()
    }

    private fun optLongFlexible(obj: JSONObject?, key: String): Long? {
        if (obj == null || !obj.has(key) || obj.isNull(key)) return null
        return when (val value = obj.opt(key)) {
            is Number -> value.toLong()
            is String -> {
                val cleaned = value.trim()
                cleaned.toLongOrNull() ?: cleaned.toDoubleOrNull()?.toLong()
            }
            else -> null
        }
    }

    private fun optBooleanFlexible(obj: JSONObject?, key: String, fallback: Boolean): Boolean {
        if (obj == null || !obj.has(key) || obj.isNull(key)) return fallback
        return when (val value = obj.opt(key)) {
            is Boolean -> value
            is String -> when (value.trim().lowercase()) {
                "true" -> true
                "false" -> false
                else -> fallback
            }
            is Number -> value.toDouble() != 0.0
            else -> fallback
        }
    }
}
