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
 * HTTP requests using these strings.
 *
 * Reconstructed from the wire format used by the official
 * stremio-api-client (as shipped in the Stremio web app); no Stremio
 * source code was copied. These endpoints are not officially
 * documented for third-party clients, so re-verify if the server
 * contract changes:
 *
 * - Transport (verified against the official stremio-api-client):
 *   every call is `POST {API_BASE}/<method>` with a JSON body that
 *   merges `authKey` into the payload itself (never a Bearer header),
 *   and responses are `{"result": ...}` on success or
 *   `{"error": ...}` on failure.
 * - Auth: `login` / `register` with body `{"email","password"}`
 *   (register additionally carries a `gdpr_consent` object in the
 *   official client; Flux does not register accounts, so
 *   [registerPayload] stays email/password only), responding
 *   `{"result": {"authKey": "...", "user": {...}}}`.
 * - Datastore: `datastoreGet` with `{"collection","ids":[..."]}`,
 *   `datastorePut` with `{"collection","changes":[...]}` and
 *   `datastoreMeta` with `{"collection","from"}`. Responses unwrap
 *   the same `result` envelope (see [parseDatastoreItems] /
 *   [parseDatastorePutResult]).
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
    const val API_BASE = "https://api.strem.io/api"
    const val AUTH_BASE = API_BASE
    const val CORE_BASE = API_BASE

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
    /**
     * Body for `POST {AUTH_BASE}/login`. Mirrors the official JS client
     * (`stremio-api-client`): `{"email","password","facebook":false}`.
     * Verified live against api.strem.io (HTTP 200).
     */
    fun loginPayload(email: String, password: String): String = JSONObject().apply {
        put("email", email.trim())
        put("password", password)
        put("facebook", false)
    }.toString()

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
     * Server error message from a failure envelope
     * (`{"error": {...}}` / `{"error": "..."}`), or null when the
     * response carries no recognizable error. The official transport
     * surfaces `error` verbatim to the user, so login failures show
     * the server's reason instead of a bare HTTP code.
     */
    fun parseAuthError(json: String): String? = try {
        if (json.isBlank()) {
            null
        } else {
            val root = JSONObject(json)
            val err = root.opt("error")
                ?: root.optJSONObject("result")?.opt("error")
                ?: return null
            when (err) {
                is String -> err.trim()
                    .takeIf { it.isNotBlank() && !it.equals("null", ignoreCase = true) }
                is JSONObject -> flexibleString(err, "message")
                    ?: flexibleString(err, "msg")
                    ?: flexibleString(err, "error")
                    ?: flexibleString(err, "code")
                else -> null
            }
        }
    } catch (_: Exception) {
        null
    }

    /**
     * Parses the `user` object the Stremio web app stores in localStorage
     * after its own login (`{authKey, email, _id, ...}`), for the in-app
     * WebView sign-in fallback. Tolerates a wrapped `{"user": {...}}`.
     */
    fun parseStoredUserJson(json: String?): CoreSession? = try {
        if (json.isNullOrBlank()) {
            null
        } else {
            val root = JSONObject(json)
            val holder = root.optJSONObject("user") ?: root
            // Current stremio-web stores `profile.auth.key` (not a flat
            // authKey field) — accept that shape too.
            val authObj = holder.optJSONObject("auth") ?: root.optJSONObject("auth")
            val authKey = flexibleString(holder, "authKey") ?: flexibleString(holder, "auth_key")
                ?: authObj?.let { flexibleString(it, "key") }
                ?: return null
            val userHolder = authObj?.optJSONObject("user") ?: holder
            CoreSession(
                authKey = authKey,
                userId = flexibleString(userHolder, "_id") ?: flexibleString(userHolder, "id"),
                email = flexibleString(userHolder, "email"),
            )
        }
    } catch (_: Exception) {
        null
    }

    /**
     * Parses the raw `authKey` localStorage value (JSON-stringified, so
     * usually quoted) captured by the in-app WebView sign-in fallback.
     */
    fun parseStoredAuthKeyRaw(raw: String?): String? {
        var cleaned = raw?.trim() ?: return null
        while (cleaned.length >= 2 && cleaned.first() == '"' && cleaned.last() == '"') {
            cleaned = cleaned.substring(1, cleaned.length - 1).trim()
        }
        // A raw authKey is a single opaque token: reject blanks, the JSON null
        // literal, partial quotes, and anything JSON-shaped (storage values
        // under auth-ish keys hold whole blobs, which must never be mistaken
        // for the key itself).
        return cleaned.takeIf {
            it.isNotBlank() &&
                !it.equals("null", ignoreCase = true) &&
                it.none { ch -> ch.isWhitespace() || ch == '"' || ch == '{' || ch == '}' || ch == '[' || ch == ']' }
        }
    }

    private val authKeyInTextRegex = Regex("\"auth_?key\"\\s*:\\s*\"([^\"]+)\"")
    private val profileAuthKeyInTextRegex = Regex("\"auth\"\\s*:\\s*\\{[^}]*?\"key\"\\s*:\\s*\"([^\"]+)\"")
    private val emailInTextRegex = Regex("\"email\"\\s*:\\s*\"([^\"]+@[^\"]+)\"")

    /**
     * Extracts a session from an arbitrary stored JSON blob. Current
     * stremio-core web builds persist the whole profile (including auth)
     * as one nested localStorage value rather than flat `user`/`authKey`
     * keys, so this walks nested objects/arrays looking for the first
     * `authKey` string (email/_id are taken from the object holding it).
     * Falls back to scanning the raw text for truncated/non-JSON values.
     */
    fun extractSessionFromStoredText(text: String?): CoreSession? {
        val trimmed = text?.trim().orEmpty()
        if (trimmed.isBlank()) return null
        val parsed = try {
            when {
                trimmed.startsWith("{") -> searchSession(JSONObject(trimmed))
                trimmed.startsWith("[") -> searchSession(JSONArray(trimmed))
                else -> null
            }
        } catch (_: Exception) {
            null
        }
        if (parsed != null) return parsed
        val authKey = authKeyInTextRegex.find(trimmed)?.groupValues?.get(1)
            ?.takeIf { it.isNotBlank() }
            ?: profileAuthKeyInTextRegex.find(trimmed)?.groupValues?.get(1)
                ?.takeIf { it.isNotBlank() }
            ?: return null
        return CoreSession(
            authKey = authKey,
            email = emailInTextRegex.find(trimmed)?.groupValues?.get(1),
        )
    }

    /**
     * Extracts a session from a full localStorage dump (`{key: value}`
     * JSON) produced by the WebView sign-in fallback. Each stored value is
     * tried as a nested session blob first, then auth-looking keys are
     * tried as raw authKey values. Returns null when nothing in the dump
     * looks like a signed-in session (e.g. guest mode).
     */
    fun parseStoredLocalStorageDump(dumpJson: String?): CoreSession? {
        val root = try {
            if (dumpJson.isNullOrBlank()) null else JSONObject(dumpJson)
        } catch (_: Exception) {
            null
        } ?: return extractSessionFromStoredText(dumpJson)
        val entries = mutableListOf<Pair<String, String>>()
        for (key in root.keys()) {
            val value = root.optString(key)
            if (value.isNotBlank() && value != "null") entries += key to value
        }
        for ((_, value) in entries) {
            extractSessionFromStoredText(value)?.let { return it }
        }
        for ((key, value) in entries) {
            if (key.contains("auth", ignoreCase = true)) {
                parseStoredAuthKeyRaw(value)?.let { return CoreSession(authKey = it) }
            }
        }
        return null
    }

    private fun searchSession(node: Any?): CoreSession? {
        return when (node) {
            is JSONObject -> {
                // stremio-web profile shape: {"auth": {"key": "...", "user": {...}}}
                val authObj = node.optJSONObject("auth")
                val profileKey = authObj?.let { flexibleString(it, "key") }?.takeIf { it.isNotBlank() }
                    ?: flexibleString(node, "key")?.takeIf { node.has("user") && it.isNotBlank() }
                if (profileKey != null) {
                    val user = authObj?.optJSONObject("user") ?: node.optJSONObject("user")
                    return CoreSession(
                        authKey = profileKey,
                        userId = user?.let { flexibleString(it, "_id") ?: flexibleString(it, "id") },
                        email = user?.let { flexibleString(it, "email") },
                    )
                }
                val authKey = flexibleString(node, "authKey") ?: flexibleString(node, "auth_key")
                if (!authKey.isNullOrBlank()) {
                    return CoreSession(
                        authKey = authKey,
                        userId = flexibleString(node, "_id") ?: flexibleString(node, "id"),
                        email = flexibleString(node, "email"),
                    )
                }
                for (name in node.keys()) {
                    searchSession(node.opt(name))?.let { return it }
                }
                null
            }
            is JSONArray -> {
                for (i in 0 until node.length()) {
                    searchSession(node.opt(i))?.let { return it }
                }
                null
            }
            else -> null
        }
    }

    // ------------------------------------------------------------------
    // Device-link login (link.stremio.com, stremio-core Link model)
    // ------------------------------------------------------------------
    // Verified live against the official flow: GET /api/v2/create?type=Create
    // returns {result:{code,link,qrcode}}; the user logs in at `link`
    // (redirects to stremio.com/login?code=...); GET /api/v2/read?type=Read&code=...
    // returns error code 101 while pending, then {result:{authKey, success:true}}.

    const val LINK_API_BASE = "https://link.stremio.com"

    fun createLinkUrl(): String = "$LINK_API_BASE/api/v2/create?type=Create"

    fun readLinkUrl(code: String): String =
        "$LINK_API_BASE/api/v2/read?type=Read&code=${java.net.URLEncoder.encode(code, "UTF-8")}"

    data class LinkCode(val code: String, val link: String, val qrcode: String? = null)

    sealed interface LinkReadResult {
        data class Success(val authKey: String) : LinkReadResult
        data object Pending : LinkReadResult
        data class Failed(val message: String) : LinkReadResult
    }

    fun parseLinkCodeResponse(json: String?): LinkCode? = try {
        if (json.isNullOrBlank()) {
            null
        } else {
            val root = JSONObject(json)
            val holder = root.optJSONObject("result") ?: root
            val code = flexibleString(holder, "code") ?: return null
            val link = flexibleString(holder, "link") ?: return null
            LinkCode(code = code, link = link, qrcode = flexibleString(holder, "qrcode"))
        }
    } catch (_: Exception) {
        null
    }

    fun parseLinkReadResponse(json: String?): LinkReadResult {
        if (json.isNullOrBlank()) return LinkReadResult.Pending
        return try {
            val root = JSONObject(json)
            val result = root.optJSONObject("result")
            val authKey = result?.let { flexibleString(it, "authKey") ?: flexibleString(it, "auth_key") }
            if (!authKey.isNullOrBlank()) {
                LinkReadResult.Success(authKey)
            } else {
                val error = root.optJSONObject("error")
                val code = error?.optInt("code", -1) ?: -1
                if (code == 101) {
                    LinkReadResult.Pending
                } else {
                    LinkReadResult.Failed(
                        error?.let { flexibleString(it, "message") }
                            ?: parseAuthError(json)
                            ?: "Unexpected response from Stremio link service"
                    )
                }
            }
        } catch (_: Exception) {
            LinkReadResult.Pending
        }
    }

    // ------------------------------------------------------------------
    // Account addon collection (addonCollectionGet)
    // ------------------------------------------------------------------

    /** Body for `POST {API_BASE}/addonCollectionGet` (official transport). */
    fun addonCollectionGetPayload(authKey: String): String = JSONObject().apply {
        put("authKey", authKey.trim())
    }.toString()

    /**
     * Parses an `addonCollectionGet` response
     * (`{"result": {"addons": [{transportUrl, transportName, manifest, flags}], "lastModified": ...}}`)
     * into Flux [StremioAddonConfig]s: baseUrl is the transport URL minus a
     * trailing `/manifest.json`, capabilities come from `manifest.resources`
     * (string entries or `{name, types, idPrefixes}` objects), catalogs from
     * `manifest.catalogs`. Junk entries are skipped; never throws.
     */
    fun parseAddonCollection(json: String?): List<StremioAddonConfig> = try {
        if (json.isNullOrBlank()) {
            emptyList()
        } else {
            val root = JSONObject(json)
            val addons = (root.optJSONObject("result") ?: root).optJSONArray("addons") ?: return emptyList()
            val out = mutableListOf<StremioAddonConfig>()
            for (i in 0 until addons.length()) {
                val obj = addons.optJSONObject(i) ?: continue
                val transportUrl = flexibleString(obj, "transportUrl")?.trim()?.takeIf { it.isNotBlank() } ?: continue
                val manifest = obj.optJSONObject("manifest")
                val baseUrl = transportUrl.removeSuffix("/manifest.json").trimEnd('/')
                if (baseUrl.isBlank()) continue
                val id = flexibleString(manifest, "id")?.takeIf { it.isNotBlank() }
                    ?: flexibleString(obj, "transportName")?.takeIf { it.isNotBlank() }
                    ?: baseUrl
                val name = flexibleString(manifest, "name")?.takeIf { it.isNotBlank() }
                    ?: flexibleString(obj, "transportName")?.takeIf { it.isNotBlank() }
                    ?: id
                val resourceNames = mutableSetOf<String>()
                var streamTypes: List<String> = emptyList()
                var streamIdPrefixes: List<String> = emptyList()
                val resources = manifest?.optJSONArray("resources")
                if (resources != null) {
                    for (j in 0 until resources.length()) {
                        val entry = resources.opt(j)
                        when (entry) {
                            is String -> resourceNames += entry
                            is JSONObject -> {
                                val resName = flexibleString(entry, "name") ?: continue
                                resourceNames += resName
                                if (resName == "stream") {
                                    streamTypes = stringList(entry.optJSONArray("types"))
                                    streamIdPrefixes = stringList(entry.optJSONArray("idPrefixes"))
                                }
                            }
                        }
                    }
                }
                val catalogs = mutableListOf<StremioCatalogRef>()
                val catalogArr = manifest?.optJSONArray("catalogs")
                if (catalogArr != null) {
                    for (j in 0 until catalogArr.length()) {
                        val cat = catalogArr.optJSONObject(j) ?: continue
                        val type = flexibleString(cat, "type") ?: continue
                        val catId = flexibleString(cat, "id") ?: continue
                        val extraNames = stringList(cat.optJSONArray("extra").let { arr ->
                            // extra entries are objects like {"name":"search",...} or plain strings.
                            if (arr == null) null else JSONArray().apply {
                                for (k in 0 until arr.length()) {
                                    val e = arr.opt(k)
                                    when (e) {
                                        is String -> put(e)
                                        is JSONObject -> flexibleString(e, "name")?.let { put(it) }
                                    }
                                }
                            }
                        })
                        catalogs += StremioCatalogRef(
                            type = type,
                            id = catId,
                            name = flexibleString(cat, "name") ?: catId,
                            supportsSearch = extraNames.any { it.equals("search", ignoreCase = true) },
                        )
                    }
                }
                out += StremioAddonConfig(
                    id = id,
                    name = name,
                    baseUrl = baseUrl,
                    description = flexibleString(manifest, "description").orEmpty(),
                    logo = flexibleString(manifest, "logo"),
                    enabled = true,
                    builtIn = false,
                    supportsMeta = "meta" in resourceNames,
                    supportsStreams = "stream" in resourceNames,
                    supportsSubtitles = "subtitles" in resourceNames,
                    streamTypes = streamTypes,
                    streamIdPrefixes = streamIdPrefixes,
                    catalogs = catalogs,
                )
            }
            out
        }
    } catch (_: Exception) {
        emptyList()
    }

    private fun stringList(arr: JSONArray?): List<String> {
        if (arr == null) return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            (arr.opt(i) as? String)?.trim()?.takeIf { it.isNotBlank() }
        }
    }

    // ------------------------------------------------------------------
    // Datastore payloads
    // ------------------------------------------------------------------

    /**
     * Body for `datastoreGet` (`POST {API_BASE}/datastoreGet`):
     * `{authKey?, collection, ids}`. The authKey is merged into the
     * body (official transport), omitted when blank. Blank ids are
     * dropped; a blank [collection] falls back to
     * [LIBRARY_COLLECTION].
     */
    fun datastoreGetPayload(authKey: String, collection: String, keys: List<String>): String =
        JSONObject().apply {
            authKey.trim().takeIf { it.isNotBlank() }?.let { put("authKey", it) }
            put("collection", collection.trim().ifBlank { LIBRARY_COLLECTION })
            put("ids", JSONArray().apply {
                keys.forEach { key -> if (key.isNotBlank()) put(key) }
            })
        }.toString()

    /**
     * Body for a datastore `put` (`datastorePut`). Each change is serialized minimally
     * as `{_id, removed, state:{timeOffset, duration, lastWatched}}`:
     * null state fields are omitted, the `state` object itself is omitted
     * when every state field is null, `lastWatched` is written in epoch
     * seconds, and items with a blank id are skipped. Other model fields
     * (name, poster, videoId, ...) are intentionally not sent.
     */
    fun datastorePutPayload(
        authKey: String,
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
        return JSONObject().apply {
            authKey.trim().takeIf { it.isNotBlank() }?.let { put("authKey", it) }
            put("collection", collection.trim().ifBlank { LIBRARY_COLLECTION })
            put("changes", changesArr)
        }.toString()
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
     * `{"result": {"success": true}}`, `{"result": true}`, a `result`
     * array, or a top-level `{"success": true}` — and no `error`
     * envelope is present. Anything else (including malformed input)
     * is false.
     */
    fun parseDatastorePutResult(json: String): Boolean = try {
        val trimmed = json.trim()
        when {
            trimmed.isEmpty() -> false
            trimmed.equals("true", ignoreCase = true) -> true
            else -> {
                val root = JSONObject(trimmed)
                if (root.has("error") && !root.isNull("error")) {
                    false
                } else {
                    when (val result = root.opt("result")) {
                        is Boolean -> result
                        is JSONArray -> true
                        is JSONObject -> optBooleanFlexible(result, "success", fallback = false)
                        is String -> result.equals("true", ignoreCase = true)
                        else -> optBooleanFlexible(root, "success", fallback = false)
                    }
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
