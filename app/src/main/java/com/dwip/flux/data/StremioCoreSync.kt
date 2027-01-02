package com.dwip.flux.data

import com.dwip.flux.ui.LibraryMergePolicy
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

    /** Latest plausible `lastWatched` epoch-ms (9999-12-31T23:59:59.999Z). */
    private const val MAX_EPOCH_MS = 253_402_300_799_999L

    /** Generous cap (~100 years of ms) for progress/duration state fields. */
    private const val MAX_STATE_TIME_MS = 3_155_760_000_000L

    internal const val MAX_COLLECTION_ADDONS = 10_000
    internal const val MAX_LIBRARY_ITEMS = 10_000
    internal const val MAX_NESTED_ENTRIES = 1_000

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
        if (json.isBlank() || hasExcessiveJsonDepth(json)) {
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
        if (json.isBlank() || hasExcessiveJsonDepth(json)) {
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
        if (json.isNullOrBlank() || hasExcessiveJsonDepth(json)) {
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

    // Case-insensitive: stored blobs use "authKey", which a lowercase-only
    // pattern misses — the regex is the only path that survives deep
    // nesting the JSON parser cannot walk.
    private val authKeyInTextRegex = Regex("\"auth_?key\"\\s*:\\s*\"([^\"]+)\"", RegexOption.IGNORE_CASE)
    private val profileAuthKeyInTextRegex = Regex("\"auth\"\\s*:\\s*\\{[^}]*?\"key\"\\s*:\\s*\"([^\"]+)\"")
    private val emailInTextRegex = Regex("\"email\"\\s*:\\s*\"([^\"]+@[^\"]+)\"")

    /**
     * Hard cap on stored-text/blob size accepted by the session extractors.
     * These inputs originate from WebView localStorage dumps; unbounded blobs
     * (multi-MB dumps, deeply nested junk) must not turn a login capture into
     * an unbounded parse/search on the caller's thread. Real profile blobs
     * are a few KB.
     */
    internal const val MAX_STORED_TEXT_CHARS = 1_000_000

    /** Max nesting depth walked by [searchSession] (real profile blobs are <10 deep). */
    internal const val MAX_SESSION_SEARCH_DEPTH = 32

    /** Max nodes visited by one [searchSession] walk. */
    internal const val MAX_SESSION_SEARCH_NODES = 10_000

    /**
     * Extracts a session from an arbitrary stored JSON blob. Current
     * stremio-core web builds persist the whole profile (including auth)
     * as one nested localStorage value rather than flat `user`/`authKey`
     * keys, so this walks nested objects/arrays looking for the first
     * `authKey` string (email/_id are taken from the object holding it).
     * Falls back to scanning the raw text for truncated/non-JSON values.
     */
    fun extractSessionFromStoredText(text: String?): CoreSession? {
        if (text != null && text.length > MAX_STORED_TEXT_CHARS) return null
        val trimmed = text?.trim().orEmpty()
        if (trimmed.isBlank()) return null
        val parsed = try {
            when {
                // Skip the recursive JSON parser on absurd nesting; the
                // raw-text regex fallback below still runs (deep authKey case).
                hasExcessiveJsonDepth(trimmed) -> null
                trimmed.startsWith("{") -> searchSession(JSONObject(trimmed))
                trimmed.startsWith("[") -> searchSession(JSONArray(trimmed))
                else -> null
            }
        } catch (_: Exception) {
            null
        } catch (_: StackOverflowError) {
            // JSONObject's own recursive parser can overflow on adversarial
            // nesting before searchSession's depth cap ever runs; the regex
            // fallback below still gets its chance on the raw text.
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
        if (dumpJson != null && dumpJson.length > MAX_STORED_TEXT_CHARS) return null
        val root = try {
            if (dumpJson.isNullOrBlank() || hasExcessiveJsonDepth(dumpJson)) null else JSONObject(dumpJson)
        } catch (_: StackOverflowError) {
            null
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

    private fun searchSession(root: Any?): CoreSession? =
        searchSession(root, depth = 0, budget = intArrayOf(MAX_SESSION_SEARCH_NODES))

    /**
     * Depth- and budget-bounded walk: stored blobs are attacker/page-shaped
     * data, so a deeply nested or simply huge dump must terminate quickly
     * instead of overflowing the stack (StackOverflowError is an Error the
     * callers' Exception catches never saw) or scanning unbounded nodes.
     */
    private fun searchSession(node: Any?, depth: Int, budget: IntArray): CoreSession? {
        if (depth > MAX_SESSION_SEARCH_DEPTH || budget[0]-- <= 0) return null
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
                    searchSession(node.opt(name), depth + 1, budget)?.let { return it }
                }
                null
            }
            is JSONArray -> {
                for (i in 0 until node.length()) {
                    searchSession(node.opt(i), depth + 1, budget)?.let { return it }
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
        if (json.isNullOrBlank() || hasExcessiveJsonDepth(json)) {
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
        if (json.isNullOrBlank() || hasExcessiveJsonDepth(json)) return LinkReadResult.Pending
        return try {
            val root = JSONObject(json)
            val result = root.optJSONObject("result")
            val authKey = result?.let { flexibleString(it, "authKey") ?: flexibleString(it, "auth_key") }
            if (!authKey.isNullOrBlank()) {
                LinkReadResult.Success(authKey)
            } else {
                val error = root.optJSONObject("error")
                // optInt does not coerce numeric strings on Android; a string
                // "101" pending code must not fall through to Failed.
                val code = error?.let { optLongFlexible(it, "code") }?.toInt() ?: -1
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

    /** Body for `POST {API_BASE}/addonCollectionSet`. */
    fun addonCollectionSetPayload(authKey: String, addonsArray: JSONArray): String = JSONObject().apply {
        put("authKey", authKey.trim())
        put("addons", addonsArray)
    }.toString()

    /**
     * Merges Stremio's raw `addonCollectionGet` array with any newly added local
     * non-builtIn addons not yet present in Stremio (matched by normalized base URL).
     * Returns the resulting JSONArray plus how many local addons were added for push.
     */
    fun mergeAddonCollectionForPush(
        rawCollectionJson: String?,
        localAddons: List<StremioAddonConfig>,
        fetchedManifestsByKey: Map<String, JSONObject> = emptyMap(),
    ): Pair<JSONArray, Int> {
        fun normKey(rawUrl: String): String {
            val norm = StremioAddonClient.normalizeAddonUrl(rawUrl)?.baseUrl
                ?: stripManifestJsonSuffixes(rawUrl.substringBefore('#').substringBefore('?'))
            return norm.trimEnd('/').lowercase()
        }

        val merged = JSONArray()
        val existingKeys = mutableSetOf<String>()
        if (!rawCollectionJson.isNullOrBlank() && !hasExcessiveJsonDepth(rawCollectionJson)) {
            runCatching {
                val root = JSONObject(rawCollectionJson)
                val rawArr = (root.optJSONObject("result") ?: root).optJSONArray("addons")
                if (rawArr != null) {
                    for (i in 0 until minOf(rawArr.length(), MAX_COLLECTION_ADDONS)) {
                        val obj = rawArr.optJSONObject(i) ?: continue
                        val url = flexibleString(obj, "transportUrl") ?: continue
                        val key = normKey(url)
                        if (key.isNotBlank() && existingKeys.add(key)) {
                            merged.put(obj)
                        }
                    }
                }
            }
        }

        var pushed = 0
        for (addon in localAddons) {
            if (addon.builtIn || !addon.enabled) continue
            val manifestUrl = addon.manifestUrl
            val key = normKey(manifestUrl)
            if (key.isBlank() || !existingKeys.add(key)) continue
            val manifestObj = fetchedManifestsByKey[key] ?: buildManifestFallback(addon)
            merged.put(
                JSONObject().apply {
                    put("transportUrl", manifestUrl)
                    put("transportName", "")
                    put("manifest", manifestObj)
                },
            )
            pushed++
        }
        return merged to pushed
    }

    private fun buildManifestFallback(addon: StremioAddonConfig): JSONObject {
        val types = addon.streamTypes.ifEmpty {
            addon.catalogs.map { it.type }.distinct()
        }.ifEmpty { listOf("movie", "series") }
        val resources = JSONArray().apply {
            if (addon.supportsMeta) put("meta")
            if (addon.supportsStreams) {
                put(
                    JSONObject().apply {
                        put("name", "stream")
                        put("types", JSONArray(types))
                        if (addon.streamIdPrefixes.isNotEmpty()) {
                            put("idPrefixes", JSONArray(addon.streamIdPrefixes))
                        }
                    },
                )
            }
            if (addon.supportsSubtitles) put("subtitles")
            if (addon.catalogs.isNotEmpty()) put("catalog")
        }
        val catalogs = JSONArray().apply {
            addon.catalogs.forEach { cat ->
                put(
                    JSONObject().apply {
                        put("type", cat.type)
                        put("id", cat.id)
                        put("name", cat.name)
                        if (cat.supportsSearch) {
                            put(
                                "extra",
                                JSONArray().put(
                                    JSONObject().apply {
                                        put("name", "search")
                                        put("isRequired", false)
                                    },
                                ),
                            )
                        }
                    },
                )
            }
        }
        return JSONObject().apply {
            put("id", addon.id)
            put("version", "1.0.0")
            put("name", addon.name)
            put("description", addon.description)
            addon.logo?.let { put("logo", it) }
            put("resources", resources)
            put("types", JSONArray(types))
            if (addon.streamIdPrefixes.isNotEmpty()) {
                put("idPrefixes", JSONArray(addon.streamIdPrefixes))
            }
            put("catalogs", catalogs)
        }
    }

    /**
     * Parses an `addonCollectionGet` response
     * (`{"result": {"addons": [{transportUrl, transportName, manifest, flags}], "lastModified": ...}}`)
     * into Flux [StremioAddonConfig]s: baseUrl is the transport URL minus a
     * trailing `/manifest.json`, capabilities come from `manifest.resources`
     * (string entries or `{name, types, idPrefixes}` objects), catalogs from
     * `manifest.catalogs`. Junk entries are skipped; never throws.
     */
    fun parseAddonCollection(json: String?): List<StremioAddonConfig> = try {
        if (json.isNullOrBlank() || hasExcessiveJsonDepth(json)) {
            emptyList()
        } else {
            val root = JSONObject(json)
            val addons = (root.optJSONObject("result") ?: root).optJSONArray("addons") ?: return emptyList()
            val out = mutableListOf<StremioAddonConfig>()
            for (i in 0 until minOf(addons.length(), MAX_COLLECTION_ADDONS)) {
                val obj = addons.optJSONObject(i) ?: continue
                val transportUrl = flexibleString(obj, "transportUrl")?.trim()?.takeIf { it.isNotBlank() } ?: continue
                val manifest = obj.optJSONObject("manifest")
                // Normalize exactly like a manual install: strip a trailing
                // `/manifest.json` (any case, repeated, trailing slashes),
                // drop any fragment, and split a `?token=...` suffix into
                // querySuffix instead of leaving it glue-bound inside
                // baseUrl (which produced `.../manifest.json?token/catalog/...`
                // endpoint URLs that 404 for configured addons). Public
                // http:// transport URLs are upgraded to https (see
                // StremioAddonClient.normalizeAddonUrl).
                val norm = StremioAddonClient.normalizeAddonUrl(transportUrl)
                val baseUrl = norm?.baseUrl
                    ?: stripManifestJsonSuffixes(transportUrl.substringBefore('#').substringBefore('?'))
                if (baseUrl.isBlank() || hostOfAddonUrl(baseUrl) == null) continue
                val querySuffix = norm?.querySuffix
                val id = flexibleString(manifest, "id")?.takeIf { it.isNotBlank() }
                    ?: flexibleString(obj, "transportName")?.takeIf { it.isNotBlank() }
                    ?: baseUrl
                val name = flexibleString(manifest, "name")?.takeIf { it.isNotBlank() }
                    ?: flexibleString(obj, "transportName")?.takeIf { it.isNotBlank() }
                    ?: id
                val resourceNames = mutableSetOf<String>()
                val streamTypesAcc = linkedSetOf<String>()
                val streamPrefixesAcc = linkedSetOf<String>()
                val topTypes = stringListOrSingle(manifest, "types")
                val topPrefixes = stringListOrSingle(manifest, "idPrefixes")
                // Resources arrive as an array in the spec, but sloppy
                // addons send a bare string or a single resource object;
                // both were read as "no resources" (addon permanently
                // disabled for streams/meta). Multiple stream resources
                // must UNION: overwriting per entry kept only the last
                // one's types/prefixes, so e.g. a movie-only first entry
                // followed by a series-only second made movie streams
                // unreachable (pickStreamTypeAndId returned null).
                val resourceEntries: List<Any> = when (val r = manifest?.opt("resources")) {
                    is JSONArray -> (0 until minOf(r.length(), MAX_NESTED_ENTRIES)).mapNotNull { r.opt(it) }
                    is String, is JSONObject -> listOf(r)
                    else -> emptyList()
                }
                for (entry in resourceEntries) {
                    when (entry) {
                        is String -> {
                            val resName = entry.trim().lowercase().takeIf { it.isNotBlank() }
                            if (resName != null) {
                                resourceNames += resName
                                if (resName == "stream") {
                                    streamTypesAcc += topTypes
                                    streamPrefixesAcc += topPrefixes
                                }
                            }
                        }
                        is JSONObject -> {
                            val resName = flexibleString(entry, "name")?.trim()?.lowercase() ?: continue
                            resourceNames += resName
                            if (resName == "stream") {
                                streamTypesAcc += stringListOrSingle(entry, "types").ifEmpty { topTypes }
                                streamPrefixesAcc += stringListOrSingle(entry, "idPrefixes").ifEmpty { topPrefixes }
                            }
                        }
                    }
                }
                val catalogs = mutableListOf<StremioCatalogRef>()
                val seenCatalogs = mutableSetOf<String>()
                val catalogEntries: List<Any> = when (val c = manifest?.opt("catalogs")) {
                    is JSONArray -> (0 until minOf(c.length(), MAX_NESTED_ENTRIES)).mapNotNull { c.opt(it) }
                    is JSONObject -> listOf(c)
                    else -> emptyList()
                }
                for (entry in catalogEntries) {
                    val cat = entry as? JSONObject ?: continue
                    val type = flexibleString(cat, "type") ?: continue
                    val catId = flexibleString(cat, "id") ?: continue
                    if (!seenCatalogs.add(type.lowercase() + "\n" + catId)) continue
                    // extra entries are objects like {"name":"search",...}
                    // or plain strings; extra itself may be a single
                    // object/string instead of an array.
                    val extraEntries: List<Any> = when (val e = cat.opt("extra")) {
                        is JSONArray -> (0 until minOf(e.length(), MAX_NESTED_ENTRIES)).mapNotNull { e.opt(it) }
                        is String, is JSONObject -> listOf(e)
                        else -> emptyList()
                    }
                    val extraNames = extraEntries.mapNotNull { e ->
                        when (e) {
                            is String -> e.trim().takeIf { it.isNotBlank() }
                            is JSONObject -> flexibleString(e, "name")
                            else -> null
                        }
                    }
                    catalogs += StremioCatalogRef(
                        type = type,
                        id = catId,
                        name = flexibleString(cat, "name") ?: catId,
                        supportsSearch = extraNames.any { it.equals("search", ignoreCase = true) },
                    )
                }
                val config = StremioAddonConfig(
                    id = id,
                    name = name,
                    baseUrl = baseUrl,
                    description = flexibleString(manifest, "description").orEmpty(),
                    logo = flexibleString(manifest, "logo")?.takeIf { it.startsWith("http", ignoreCase = true) },
                    enabled = true,
                    builtIn = false,
                    supportsMeta = "meta" in resourceNames,
                    supportsStreams = "stream" in resourceNames,
                    supportsSubtitles = "subtitles" in resourceNames,
                    querySuffix = querySuffix,
                    streamTypes = streamTypesAcc.toList(),
                    streamIdPrefixes = streamPrefixesAcc.toList(),
                    catalogs = catalogs,
                )
                // The account collection can repeat one addon under
                // transportUrl variants (host casing, trailing slash,
                // `/manifest.json?token` vs bare). The sync merge keys
                // addons by lowercase baseUrl, but duplicates inside
                // `synced` itself survived the merge filter (it only
                // checked pre-existing keys) and were persisted twice.
                // Collapse here, preferring a variant that carries a
                // query suffix or actual capabilities/catalogs.
                val dupKey = baseUrl.lowercase()
                val dupIdx = out.indexOfFirst { it.baseUrl.lowercase() == dupKey }
                if (dupIdx < 0) {
                    out += config
                } else {
                    val existing = out[dupIdx]
                    fun useful(c: StremioAddonConfig) =
                        c.supportsMeta || c.supportsStreams || c.supportsSubtitles || c.catalogs.isNotEmpty()
                    val preferNew = (!config.querySuffix.isNullOrBlank() && existing.querySuffix.isNullOrBlank()) ||
                        (!useful(existing) && useful(config))
                    if (preferNew) out[dupIdx] = config
                }
            }
            out
        }
    } catch (_: Exception) {
        emptyList()
    }

    private fun stringList(arr: JSONArray?): List<String> {
        if (arr == null) return emptyList()
        return (0 until minOf(arr.length(), MAX_NESTED_ENTRIES)).mapNotNull { i ->
            (arr.opt(i) as? String)?.trim()?.takeIf { it.isNotBlank() }
        }
    }

    /** Array form, or a bare-string single value (`"types": "movie"`). */
    private fun stringListOrSingle(obj: JSONObject?, key: String): List<String> {
        if (obj == null || !obj.has(key) || obj.isNull(key)) return emptyList()
        return when (val v = obj.opt(key)) {
            is JSONArray -> stringList(v)
            is String -> v.trim().takeIf { it.isNotBlank() && !it.equals("null", ignoreCase = true) }?.let { listOf(it) } ?: emptyList()
            else -> emptyList()
        }
    }

    // ------------------------------------------------------------------
    // Datastore payloads
    // ------------------------------------------------------------------

    fun datastoreMetaPayload(
        authKey: String,
        collection: String = LIBRARY_COLLECTION,
    ): String = JSONObject().apply {
        authKey.trim().takeIf { it.isNotBlank() }?.let { put("authKey", it) }
        put("collection", collection.trim().ifBlank { LIBRARY_COLLECTION })
    }.toString()

    /**
     * Parses `datastoreMeta` response (`{"result": [["tt0111161", 1700000000], ...]}`)
     * into distinct non-blank item IDs.
     */
    fun parseDatastoreMetaIds(json: String?): List<String> = try {
        val trimmed = json?.trim().orEmpty()
        if (trimmed.isEmpty() || hasExcessiveJsonDepth(trimmed)) {
            emptyList()
        } else {
            val arr: JSONArray? = if (trimmed.startsWith("[")) {
                JSONArray(trimmed)
            } else {
                JSONObject(trimmed).opt("result") as? JSONArray
            }
            if (arr == null) {
                emptyList()
            } else {
                val out = linkedSetOf<String>()
                for (i in 0 until minOf(arr.length(), MAX_LIBRARY_ITEMS)) {
                    val entry = arr.opt(i)
                    val id = when (entry) {
                        is JSONArray -> (entry.opt(0) as? String)?.trim()
                        is JSONObject -> flexibleString(entry, "_id") ?: flexibleString(entry, "id")
                        is String -> entry.trim()
                        else -> null
                    }
                    if (!id.isNullOrBlank() && !id.equals("null", ignoreCase = true)) {
                        out += id
                    }
                }
                out.toList()
            }
        }
    } catch (_: Exception) {
        emptyList()
    }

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
                // Trim + dedupe: an untrimmed " tt0111161 " id silently
                // missed on the server, and duplicate ids only repeated work.
                keys.map { it.trim() }.filter { it.isNotBlank() }.distinct().forEach { put(it) }
            })
        }.toString()

    /**
     * Body for a datastore `put` (`datastorePut`). By default writes minimal
     * `{_id, removed, state:{timeOffset, duration, lastWatched}}`; pass
     * [includeMetadata] = true when pushing Flux items to Stremio so titles,
     * posters, years and episode `video_id` render cleanly on Stremio clients.
     */
    fun datastorePutPayload(
        authKey: String,
        collection: String,
        changes: List<CoreLibraryItem>,
        includeMetadata: Boolean = false,
    ): String {
        val changesArr = JSONArray()
        // Collapse duplicate ids (last change wins) so one put cannot
        // carry contradictory states for the same item. Implausible
        // magnitudes (Long.MAX from a saturated junk parse, far-future
        // epochs) are dropped instead of being written back to the
        // server, where they would poison the item on every device.
        val byId = LinkedHashMap<String, CoreLibraryItem>()
        changes.forEach { item ->
            val id = item.id.trim()
            if (id.isNotBlank()) byId[id] = item
        }
        byId.values.forEach { item ->
            val id = item.id.trim()
            val change = JSONObject().apply {
                put("_id", id)
                put("removed", item.removed)
                if (includeMetadata) {
                    item.name?.trim()?.takeIf { it.isNotBlank() }?.let { put("name", it) }
                    item.type?.trim()?.takeIf { it.isNotBlank() }?.let { put("type", it) }
                    item.poster?.trim()?.takeIf { it.isNotBlank() }?.let { put("poster", it) }
                    item.year?.trim()?.takeIf { it.isNotBlank() }?.let { put("year", it) }
                }
                val state = JSONObject().apply {
                    item.progressMs?.takeIf { it in 0L..MAX_STATE_TIME_MS }?.let { put("timeOffset", it) }
                    item.durationMs?.takeIf { it in 0L..MAX_STATE_TIME_MS }?.let { put("duration", it) }
                    item.lastWatchedMs?.takeIf { it in 1L..MAX_EPOCH_MS }?.let { put("lastWatched", it / 1000L) }
                    if (includeMetadata) {
                        item.videoId?.trim()?.takeIf { it.isNotBlank() }?.let { put("video_id", it) }
                    }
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

    data class TwoWayLibrarySyncPlan(
        val mergedWatchlist: List<MediaItem>,
        val mergedHistory: List<HistoryEntry>,
        val mergedWatchedIds: Set<String>,
        val mergedWatchedEpisodes: Map<String, Set<String>>,
        val pulledCount: Int,
        val toPush: List<CoreLibraryItem>,
    )

    internal fun parseVideoIdSeasonEpisode(videoId: String?, baseId: String): Pair<Int, Int>? {
        val raw = videoId?.trim()?.takeIf { it.isNotBlank() } ?: return null
        val match = Regex("""^(.+?):(\d+):(\d+)$""").find(raw) ?: return null
        val season = match.groupValues[2].toIntOrNull()?.takeIf { it >= 0 } ?: return null
        val episode = match.groupValues[3].toIntOrNull()?.takeIf { it >= 1 } ?: return null
        // Verify prefix matches item or is numeric/id-based (e.g. tt123:1:2 or kitsu:123:5)
        if (match.groupValues[1].isBlank() && baseId.isBlank()) return null
        return season to episode
    }

    /**
     * Plans a 2-way merge between local Flux library state and remote Stremio
     * `libraryItem` datastore entries:
     * - Pulls new non-removed Stremio items into Flux's watchlist / history /
     *   watched markers.
     * - Pushes new or newer local items back to Stremio's datastore.
     */
    fun planTwoWayLibrarySync(
        localWatchlist: List<MediaItem>,
        localHistory: List<HistoryEntry>,
        localWatchedIds: Set<String>,
        localWatchedEpisodes: Map<String, Set<String>>,
        remoteItems: List<CoreLibraryItem>,
        nowMs: Long = System.currentTimeMillis(),
    ): TwoWayLibrarySyncPlan {
        fun keyOf(item: MediaItem): String = (item.imdbId ?: item.id).trim()

        val remoteByKey = LinkedHashMap<String, CoreLibraryItem>()
        remoteItems.forEach { r ->
            val k = r.id.trim()
            if (k.isNotBlank()) remoteByKey[k] = r
        }

        val localItemByKey = LinkedHashMap<String, MediaItem>()
        localWatchlist.forEach { localItemByKey.putIfAbsent(keyOf(it), it) }
        localHistory.forEach { localItemByKey.putIfAbsent(keyOf(it.item), it.item) }

        val pulledWatchlistItems = mutableListOf<MediaItem>()
        val pulledHistoryEntries = mutableListOf<HistoryEntry>()
        val pulledWatchedIds = mutableSetOf<String>()
        val pulledWatchedEpisodes = linkedMapOf<String, MutableSet<String>>()
        var pulledCount = 0

        val localWatchlistKeys = localWatchlist.mapTo(HashSet()) { keyOf(it) }
        val localHistByKey = localHistory.groupBy { keyOf(it.item) }

        for (remote in remoteByKey.values) {
            if (remote.removed) continue
            val isSeries = remote.type.equals("series", ignoreCase = true) ||
                remote.type.equals("anime", ignoreCase = true) ||
                parseVideoIdSeasonEpisode(remote.videoId, remote.id) != null
            val se = parseVideoIdSeasonEpisode(remote.videoId, remote.id)
            val existingMedia = localItemByKey[remote.id]
            val media = existingMedia ?: MediaItem(
                id = remote.id,
                imdbId = remote.id.takeIf { it.startsWith("tt") },
                title = remote.name ?: remote.id,
                kind = if (isSeries) MediaKind.SERIES else MediaKind.MOVIE,
                poster = remote.poster,
                year = remote.year,
                source = SourceId.ADDON,
            )

            if (remote.id !in localWatchlistKeys && remote.name != null) {
                pulledWatchlistItems += media
                pulledCount++
            }

            val dur = remote.durationMs ?: 0L
            val pos = remote.progressMs ?: 0L
            val ratio = if (dur > 0L) pos.toFloat() / dur.toFloat() else 0f
            val remoteTs = remote.lastWatchedMs ?: 0L

            if (dur > 60_000L && ratio >= 0.88f) {
                if (se != null) {
                    val epKey = TraktClient.formatEpisodeKey(se.first, se.second)
                    if (localWatchedEpisodes[remote.id]?.contains(epKey) != true) {
                        pulledWatchedEpisodes.getOrPut(remote.id) { linkedSetOf() }.add(epKey)
                        pulledCount++
                    }
                } else if (remote.id !in localWatchedIds) {
                    pulledWatchedIds += remote.id
                    pulledCount++
                }
            } else if (pos > 5_000L || se != null) {
                val existingLocalMaxTs = localHistByKey[remote.id].orEmpty().maxOfOrNull { it.updatedAt } ?: 0L
                if (localHistByKey[remote.id].isNullOrEmpty() || remoteTs > existingLocalMaxTs + 1_000L) {
                    pulledHistoryEntries += HistoryEntry(
                        item = media,
                        positionMs = pos,
                        durationMs = dur,
                        updatedAt = remoteTs.takeIf { it > 0L } ?: nowMs,
                        episodeLabel = se?.let { "S${it.first} E${it.second}" },
                        isNextUp = false,
                        season = se?.first,
                        episode = se?.second,
                    )
                    if (localHistByKey[remote.id].isNullOrEmpty()) pulledCount++
                }
            }
        }

        val mergedWatchlist = if (pulledWatchlistItems.isEmpty()) {
            localWatchlist
        } else {
            LibraryMergePolicy.mergeWatchlist(localWatchlist, pulledWatchlistItems)
        }
        val mergedHistory = if (pulledHistoryEntries.isEmpty()) {
            localHistory
        } else {
            LibraryMergePolicy.mergeHistory(localHistory, pulledHistoryEntries)
        }
        val mergedWatchedIds = if (pulledWatchedIds.isEmpty()) {
            localWatchedIds
        } else {
            LibraryMergePolicy.unionIds(localWatchedIds, pulledWatchedIds)
        }
        val mergedWatchedEpisodes = if (pulledWatchedEpisodes.isEmpty()) {
            localWatchedEpisodes
        } else {
            LibraryMergePolicy.unionEpisodes(localWatchedEpisodes, pulledWatchedEpisodes)
        }

        // Compute items to push to Stremio (present locally but missing or older remotely)
        val toPush = mutableListOf<CoreLibraryItem>()
        val candidatePushKeys = linkedSetOf<String>().apply {
            localWatchlist.forEach { add(keyOf(it)) }
            localHistory.filterNot { it.isNextUp }.forEach { add(keyOf(it.item)) }
        }
        for (key in candidatePushKeys) {
            if (key.isBlank()) continue
            val item = localItemByKey[key] ?: continue
            val latestHist = localHistByKey[key].orEmpty()
                .filterNot { it.isNextUp }
                .maxByOrNull { it.updatedAt }
            val isWatched = key in localWatchedIds
            val remote = remoteByKey[key]
            val remoteActive = remote != null && !remote.removed
            val remoteTs = remote?.lastWatchedMs ?: 0L
            val localTs = latestHist?.updatedAt ?: 0L

            val needsPush = !remoteActive ||
                (localTs > remoteTs + 1_000L && (latestHist?.positionMs ?: 0L) > 5_000L) ||
                (isWatched && remoteActive && ((remote?.durationMs ?: 0L) <= 0L || ((remote?.progressMs ?: 0L).toFloat() / (remote?.durationMs ?: 1L).coerceAtLeast(1L).toFloat()) < 0.85f))

            if (needsPush) {
                val dur = when {
                    latestHist != null && latestHist.durationMs > 0L -> latestHist.durationMs
                    isWatched -> 5_400_000L
                    else -> remote?.durationMs
                }
                val pos = when {
                    latestHist != null -> latestHist.positionMs.coerceAtLeast(0L)
                    isWatched -> dur
                    else -> remote?.progressMs
                }
                val ts = when {
                    localTs > 0L -> localTs
                    isWatched -> nowMs
                    else -> remote?.lastWatchedMs
                }
                val vid = if (latestHist?.season != null && latestHist.episode != null) {
                    "$key:${latestHist.season}:${latestHist.episode}"
                } else {
                    remote?.videoId ?: key
                }
                toPush += CoreLibraryItem(
                    id = key,
                    removed = false,
                    name = item.title,
                    type = if (item.kind == MediaKind.SERIES) "series" else "movie",
                    poster = item.poster,
                    year = item.year,
                    lastWatchedMs = ts,
                    progressMs = pos,
                    durationMs = dur,
                    videoId = vid,
                )
            }
        }

        return TwoWayLibrarySyncPlan(
            mergedWatchlist = mergedWatchlist,
            mergedHistory = mergedHistory,
            mergedWatchedIds = mergedWatchedIds,
            mergedWatchedEpisodes = mergedWatchedEpisodes,
            pulledCount = pulledCount,
            toPush = toPush,
        )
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
        if (trimmed.isEmpty() || hasExcessiveJsonDepth(trimmed)) {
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
                // Bounded + deduped by id (last entry wins): a hostile or
                // duplicated page must not hand the caller the same item
                // twice with contradictory removed/progress state.
                val byId = LinkedHashMap<String, CoreLibraryItem>()
                for (i in 0 until minOf(arr.length(), MAX_LIBRARY_ITEMS)) {
                    val item = arr.optJSONObject(i)?.let(::parseLibraryItem) ?: continue
                    byId[item.id] = item
                }
                byId.values.toList()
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
            trimmed.isEmpty() || hasExcessiveJsonDepth(trimmed) -> false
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
            progressMs = optLongSane(state, "timeOffset")
                ?: optLongSane(obj, "timeOffset"),
            durationMs = optLongSane(state, "duration")
                ?: optLongSane(obj, "duration"),
            videoId = flexibleString(state, "video_id")
                ?: flexibleString(state, "videoId")
                ?: flexibleString(obj, "video_id")
                ?: flexibleString(obj, "videoId"),
        )
    }

    /** Epoch seconds -> ms below the threshold; at/above it, already ms.
     *  Non-positive and absurd values (saturated junk strings such as
     *  "99999999999999999999" became Long.MAX via toDouble) yield null
     *  instead of a far-future timestamp that would round-trip back to
     *  the server and poison the item everywhere. */
    private fun epochToMs(raw: Long?): Long? {
        if (raw == null || raw <= 0L) return null
        val ms = if (raw < EPOCH_SECONDS_THRESHOLD) raw * 1000L else raw
        return ms.takeIf { it in 1L..MAX_EPOCH_MS }
    }

    /** Non-negative, plausibly-sized state time; negative/huge junk -> null
     *  (so a valid top-level fallback field can still win over a junk
     *  nested one). */
    private fun optLongSane(obj: JSONObject?, key: String): Long? =
        optLongFlexible(obj, key)?.takeIf { it in 0L..MAX_STATE_TIME_MS }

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
            // d.toLong() saturates to Long.MAX_VALUE outside the exact Long
            // range, so only take it when d is provably representable:
            // [Long.MIN, 2^63) (Long.MAX.toDouble() rounds up to 2^63).
            if (d.isFinite() && d % 1.0 == 0.0 &&
                d >= -9223372036854775808.0 && d < 9223372036854775808.0
            ) {
                d.toLong().toString()
            } else {
                value.toString()
            }
        }
        else -> value.toString()
    }

    private fun optLongFlexible(obj: JSONObject?, key: String): Long? {
        if (obj == null || !obj.has(key) || obj.isNull(key)) return null
        return when (val value = obj.opt(key)) {
            is Number -> when (value) {
                is Double -> if (value.isFinite()) value.toLong() else null
                is Float -> if (value.isFinite()) value.toLong() else null
                else -> value.toLong()
            }
            is String -> {
                val cleaned = value.trim()
                // toDoubleOrNull() accepts "NaN"/"Infinity", whose toLong()
                // saturates to 0/Long.MAX; reject non-finite text.
                cleaned.toLongOrNull()
                    ?: cleaned.toDoubleOrNull()?.takeIf { it.isFinite() }?.toLong()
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

/**
 * True when [text] nests objects/arrays deeper than any real Stremio
 * payload (profile blobs, manifests, datastore items are <20 deep).
 * The recursive-descent org.json parser can throw StackOverflowError
 * (an Error most `catch (Exception)` blocks never see) on adversarial
 * nesting before any app-level depth cap runs; scanning the raw text
 * first (string/escape-aware) lets callers degrade deterministically.
 */
internal fun hasExcessiveJsonDepth(text: CharSequence?, maxDepth: Int = 100): Boolean {
    if (text.isNullOrEmpty()) return false
    var depth = 0
    var inString = false
    var escaped = false
    for (ch in text) {
        if (inString) {
            when {
                escaped -> escaped = false
                ch == '\\' -> escaped = true
                ch == '"' -> inString = false
            }
            continue
        }
        when (ch) {
            '"' -> inString = true
            '{', '[' -> {
                depth++
                if (depth > maxDepth) return true
            }
            '}', ']' -> if (depth > 0) depth--
        }
    }
    return false
}

/** Strips trailing slashes and repeated trailing `/manifest.json`
 *  segments (any case) from an addon base URL. */
internal fun stripManifestJsonSuffixes(raw: String): String {
    var b = raw.trim().trimEnd('/')
    while (b.endsWith("/manifest.json", ignoreCase = true)) {
        b = b.dropLast("/manifest.json".length).trimEnd('/')
    }
    return b
}

/** Host portion of an absolute URL (userinfo/port/brackets handled), or
 *  null when there is no `scheme://authority` with a non-blank host. */
internal fun hostOfAddonUrl(raw: String): String? {
    val sep = raw.indexOf("://")
    if (sep < 0) return null
    val authority = raw.substring(sep + 3).takeWhile { it != '/' && it != '?' && it != '#' }
    val hostPort = authority.substringAfterLast('@')
    val host = when {
        hostPort.startsWith("[") -> hostPort.substringBefore(']').removePrefix("[")
        else -> hostPort.substringBefore(':')
    }
    return host.trim().takeIf { it.isNotBlank() && it.none { ch -> ch.isWhitespace() || ch == '/' } }
}
