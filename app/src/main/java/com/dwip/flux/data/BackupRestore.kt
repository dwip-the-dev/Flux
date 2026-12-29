package com.dwip.flux.data

import org.json.JSONArray
import org.json.JSONObject
import java.io.Writer
import java.util.Locale

/**
 * Pure-JVM backup/restore JSON core for every Flux settings/prefs entry.
 *
 * Document format (CURRENT_VERSION = 1):
 * ```
 * {"app":"flux-backup","version":1,"exportedAt":<ms>,"entries":[
 *   {"k":<key>,"t":"s","v":"..."},{"k":<key>,"t":"b","v":true},
 *   {"k":<key>,"t":"i","v":-5},{"k":<key>,"t":"l","v":9999999999},
 *   {"k":<key>,"t":"f","v":0.5},{"k":<key>,"t":"set","v":["a"]}
 * ]}
 * ```
 *
 * Type tags: "s"=String, "b"=Boolean, "i"=Int, "l"=Long,
 * "f"=Float (stored as a JSON Double via [Float.toDouble]),
 * "set"=Set<String> (JSON array of strings, written sorted).
 *
 * All functions are total: they never throw.
 *
 * Size guards: a legitimate backup (every `flux_prefs` entry: watchlist,
 * history, home cache, addons, ...) is well under a megabyte of JSON.
 * [parseBackupJson] therefore rejects documents over
 * [MAX_BACKUP_JSON_CHARS] chars and processes at most
 * [MAX_BACKUP_ENTRIES] entry objects, instead of materialising an
 * arbitrarily large picked file as a String + org.json tree (callers
 * used to `readText()` the whole file on the main thread, then parse it
 * again here: file bytes, decoded string, JSON tree and the parsed
 * entries map all alive at once). Use [writeBackupJsonTo] for export so
 * the serialised document is never held as one giant String either.
 */
object BackupRestore {

    const val APP_ID = "flux-backup"
    const val CURRENT_VERSION = 1

    /** Upper bound on a backup document accepted by [parseBackupJson]. */
    const val MAX_BACKUP_JSON_CHARS = 8_000_000

    /** Upper bound on entry objects examined by [parseBackupJson]. */
    const val MAX_BACKUP_ENTRIES = 10_000

    data class BackupData(
        val version: Int,
        val exportedAtMs: Long,
        val entries: Map<String, Any?>,
    )

    private val SENSITIVE_NEEDLES = listOf(
        "token", "secret", "password", "passwd", "api_key", "apikey", "auth",
        // Container keys whose VALUE embeds credentials under an innocuous
        // name (verified against the producing models): the profiles JSON
        // carries Trakt client secrets/access+refresh tokens inline
        // (HouseholdProfile.toJson), addon base URLs routinely embed API
        // keys in the path (StremioAddonConfig.baseUrl), download tasks
        // carry raw HTTP headers, and the PKCE verifier / OAuth state are
        // single-use secrets with no marker substring.
        "code_verifier", "oauth_state", "household_profiles", "stremio_addons", "downloads_v1",
        // History entries carry persisted stream URLs + playback Cookie
        // headers (PersistedStreamRef.lastStream) — flag them sensitive.
        "history",
    )

    // Preference keys whose String value is used verbatim as a base URL by
    // data-layer sources (the corresponding Prefs setters normalize these to
    // http(s)://, but a restore writes raw values that bypass the setters).
    // Keep in sync with Prefs' KEY_*_BASE / KEY_TORRSERVE_URL constants.
    private val HTTP_URL_KEYS = setOf(
        "hdhub_base_url", "fourk_base_url", "yts_base_url", "knaben_base_url", "framextv_base_url", "torrserve_url",
    )

    /** SAF tree URI key: only blank or a content:// URI is meaningful. */
    private const val DL_TREE_URI_KEY = "dl_tree_uri"

    // Embedded-JSON list keys whose elements carry the URL a later fetch (or,
    // for Nuvio/CloudStream plugins, code download) will use. Keep in sync
    // with Prefs' addon/plugin keys and the URL field each fromJson() reads.
    private val EMBEDDED_URL_FIELD_BY_KEY = mapOf(
        "stremio_addons_v3" to "baseUrl",
        "stremio_addons_v2" to "baseUrl",
        "nuvio_plugins_v1" to "scriptUrl",
        "cloudstream_plugins_v1" to "pluginUrl",
    )

    // Code-plugin lists (unlike Stremio addons): restored entries are
    // always rewritten enabled=false; the user re-enables per plugin.
    private val PLUGIN_KEYS = setOf("nuvio_plugins_v1", "cloudstream_plugins_v1")

    /** Persisted download queue key (see DownloadTask's JSON shape). */
    private const val DOWNLOADS_KEY = "downloads_v1"

    // Legit file:// download outputs live under the app-external Flux
    // folder: <external storage>/Android/data/<applicationId>/files/...
    private const val APP_EXTERNAL_FILE_MARKER = "/Android/data/com.dwip.flux/"

    /**
     * Serialize [entries] to a single backup JSON document.
     *
     * Null values and unsupported types (Double, List, custom objects, ...)
     * are skipped, as are non-finite Floats and sets containing non-strings
     * (org.json refuses NaN/Infinity doubles). Keys are written sorted
     * alphabetically so output is deterministic for a given input map.
     */
    fun buildBackupJson(
        entries: Map<String, Any?>,
        exportedAtMs: Long,
        version: Int = CURRENT_VERSION,
    ): String {
        return try {
            val root = JSONObject()
            root.put("app", APP_ID)
            root.put("version", version)
            root.put("exportedAt", exportedAtMs)
            val array = JSONArray()
            for (key in entries.keys.sorted()) {
                val obj = entryObjectOrNull(key, entries[key]) ?: continue
                array.put(obj)
            }
            root.put("entries", array)
            root.toString()
        } catch (e: Exception) {
            fallbackJson(version, exportedAtMs)
        }
    }

    /**
     * Streaming variant of [buildBackupJson]: writes the same document to
     * [out] one entry at a time (only a single entry's `JSONObject` is
     * alive at a time) instead of building the whole org.json tree and
     * then a whole-document String copy of it. The caller owns [out]:
     * it is flushed when it is a [Writer] but never closed.
     *
     * @return number of entries written, or -1 if writing failed partway
     * (the destination then holds a truncated document and must be
     * discarded by the caller).
     */
    fun writeBackupJsonTo(
        entries: Map<String, Any?>,
        out: Appendable,
        exportedAtMs: Long,
        version: Int = CURRENT_VERSION,
    ): Int {
        var written = 0
        return try {
            out.append("{\"app\":")
            out.append(JSONObject.quote(APP_ID))
            out.append(",\"version\":")
            out.append(version.toString())
            out.append(",\"exportedAt\":")
            out.append(exportedAtMs.toString())
            out.append(",\"entries\":[")
            var first = true
            for (key in entries.keys.sorted()) {
                val obj = entryObjectOrNull(key, entries[key]) ?: continue
                if (!first) out.append(",")
                first = false
                out.append(obj.toString())
                written++
            }
            out.append("]}")
            (out as? Writer)?.flush()
            written
        } catch (e: Exception) {
            -1
        }
    }

    /**
     * One entry object for the backup document, or null when [value] must
     * be skipped (null, unsupported type, non-finite Float, set containing
     * non-strings) — exactly the [buildBackupJson] skip rules.
     */
    private fun entryObjectOrNull(key: String, value: Any?): JSONObject? {
        if (value == null) return null
        val obj = JSONObject()
        obj.put("k", key)
        when (value) {
            is String -> {
                obj.put("t", "s")
                obj.put("v", value)
            }
            is Boolean -> {
                obj.put("t", "b")
                obj.put("v", value)
            }
            is Int -> {
                obj.put("t", "i")
                obj.put("v", value)
            }
            is Long -> {
                obj.put("t", "l")
                obj.put("v", value)
            }
            is Float -> {
                if (!value.isFinite()) return null
                obj.put("t", "f")
                obj.put("v", value.toDouble())
            }
            is Set<*> -> {
                if (value.any { it !is String }) return null
                obj.put("t", "set")
                obj.put("v", JSONArray(value.filterIsInstance<String>().sorted()))
            }
            else -> return null
        }
        return obj
    }

    /**
     * Parse and validate a backup document, preserving entry types
     * ("i" stays Int, "l" stays Long, "f" becomes Float, "set" becomes
     * a Set<String>).
     *
     * Returns null for null/blank/oversized/malformed input, a wrong or
     * missing "app", or a "version" outside 1..[CURRENT_VERSION] (a newer
     * app's backup is rejected whole, never partially applied). Junk entries
     * (blank/missing key, unknown tag, missing "v", a value whose type does
     * not match its tag, an out-of-range numeric) are skipped individually;
     * duplicate keys resolve last-wins. A valid
     * document with no usable entries still returns a [BackupData] with an
     * empty entries map. Never throws.
     */
    fun parseBackupJson(json: String?): BackupData? {
        if (json.isNullOrBlank()) return null
        // Reject oversized documents before org.json materialises a tree
        // (see class doc): a picked junk file must not OOM/hang restore.
        if (json.length > MAX_BACKUP_JSON_CHARS) return null
        return try {
            val root = JSONObject(json)
            if (root.optString("app") != APP_ID) return null
            val version = root.optInt("version", -1)
            if (version < 1 || version > CURRENT_VERSION) return null
            val exportedAtMs = parseExportedAtMs(root)
            val entries = LinkedHashMap<String, Any?>()
            val array = root.optJSONArray("entries")
            if (array != null) {
                // Bound the work: beyond the cap the remaining entry
                // objects are ignored rather than walked one by one.
                val limit = minOf(array.length(), MAX_BACKUP_ENTRIES)
                for (i in 0 until limit) {
                    val obj = array.optJSONObject(i) ?: continue
                    val key = obj.optString("k")
                    if (key.isBlank() || !isUsableKey(key)) continue
                    if (!obj.has("v")) continue
                    val raw = obj.opt("v")
                    val parsed: Any? = when (obj.optString("t")) {
                        // Strict per-tag typing: optString/optBoolean silently
                        // coerce numbers/objects/junk into ""/false, which
                        // would then overwrite a live preference with garbage
                        // instead of skipping a malformed entry.
                        "s" -> raw as? String
                        "b" -> tolerantBoolean(raw)
                        "i" -> tolerantInt(raw)
                        "l" -> tolerantLong(raw)
                        "f" -> tolerantFloat(raw)
                        "set" -> parseStringSet(obj.optJSONArray("v"))
                        else -> null
                    }
                    if (parsed == null) continue
                    // A backup file is an untrusted document: a shared/swapped
                    // file must not smuggle non-http(s) base URLs (which the
                    // Prefs setters would have normalized away), plugin/addon
                    // entries pointing at non-http(s) code/endpoint URLs, or
                    // a download queue whose planted file paths later reach
                    // DownloadService's file delete/truncate sinks. See
                    // [sanitizeRestoredEntry].
                    val sanitized = sanitizeRestoredEntry(key, parsed) ?: continue
                    entries[key] = sanitized
                }
            }
            BackupData(version = version, exportedAtMs = exportedAtMs, entries = entries)
        } catch (e: StackOverflowError) {
            // StackOverflowError is thrown by org.json's recursive tokener on a
            // deeply nested 8M-char payload: catch it explicitly so the
            // restore of a crafted backup cannot crash the whole process.
            null
        } catch (e: OutOfMemoryError) {
            null
        } catch (e: Exception) {
            null
        }
    }

    /**
     * Keys (sorted) whose lowercase form contains any sensitive marker:
     * token, secret, password, passwd, api_key, apikey, auth, code_verifier,
     * oauth_state, household_profiles, stremio_addons, downloads_v1.
     * Note this is a substring match, so e.g. "author" also matches "auth".
     */
    fun sensitiveKeys(data: BackupData): List<String> {
        return try {
            data.entries.keys.filter { key ->
                val lower = key.lowercase(Locale.ROOT)
                SENSITIVE_NEEDLES.any { needle -> lower.contains(needle) }
            }.sorted()
        } catch (e: Exception) {
            emptyList()
        }
    }

    fun entryCount(data: BackupData): Int {
        return try {
            data.entries.size
        } catch (e: Exception) {
            0
        }
    }

    private fun fallbackJson(version: Int, exportedAtMs: Long): String {
        return try {
            val root = JSONObject()
            root.put("app", APP_ID)
            root.put("version", version)
            root.put("exportedAt", exportedAtMs)
            root.put("entries", JSONArray())
            root.toString()
        } catch (e: Exception) {
            "{\"app\":\"$APP_ID\",\"version\":$version,\"exportedAt\":$exportedAtMs,\"entries\":[]}"
        }
    }

    /** exportedAt as a JSON number or a numeric string; 0 when absent/unparsable. */
    private fun parseExportedAtMs(root: JSONObject): Long {
        val fromLong = runCatching { root.optLong("exportedAt", 0L) }.getOrDefault(0L)
        if (fromLong != 0L) return fromLong
        return root.optString("exportedAt").trim().toLongOrNull() ?: 0L
    }

    /** Booleans and `"true"/"false"` strings only; anything else is junk (skipped). */
    private fun tolerantBoolean(raw: Any?): Boolean? = when (raw) {
        is Boolean -> raw
        is String -> when (raw.trim().lowercase(Locale.ROOT)) {
            "true" -> true
            "false" -> false
            else -> null
        }
        else -> null
    }

    /** Range-checked (never wraps): an out-of-Int-range value is junk (skipped). */
    private fun tolerantInt(raw: Any?): Int? = when (raw) {
        is Int -> raw
        is Long -> raw.toInt().takeIf { it.toLong() == raw }
        is Float -> if (raw.isFinite()) doubleToInt(raw.toDouble()) else null
        is Double -> doubleToInt(raw)
        // Desktop org.json may surface exponent numbers as BigDecimal.
        is Number -> doubleToInt(raw.toDouble())
        is String -> raw.trim().toIntOrNull() ?: raw.trim().toDoubleOrNull()?.let { doubleToInt(it) }
        else -> null
    }

    /** Range-checked (never saturates/wraps): an out-of-Long-range value is junk. */
    private fun tolerantLong(raw: Any?): Long? = when (raw) {
        is Long -> raw
        is Int -> raw.toLong()
        is Float -> if (raw.isFinite()) doubleToLong(raw.toDouble()) else null
        is Double -> doubleToLong(raw)
        // Desktop org.json may surface exponent numbers as BigDecimal
        // (e.g. 9e18), which the specific branches above would skip.
        is Number -> doubleToLong(raw.toDouble())
        is String -> raw.trim().toLongOrNull() ?: raw.trim().toDoubleOrNull()?.let { doubleToLong(it) }
        else -> null
    }

    private fun doubleToInt(value: Double): Int? =
        if (value.isFinite() && value >= Int.MIN_VALUE.toDouble() && value <= Int.MAX_VALUE.toDouble()) {
            value.toInt()
        } else {
            null
        }

    private fun doubleToLong(value: Double): Long? =
        // Upper bound exclusive 2^63: Long.MAX_VALUE.toDouble() rounds UP to
        // 2^63, whose toLong() would saturate instead of rejecting.
        if (value.isFinite() && value >= Long.MIN_VALUE.toDouble() && value < 9223372036854775808.0) {
            value.toLong()
        } else {
            null
        }

    private fun tolerantFloat(raw: Any?): Float? = when (raw) {
        is Number -> raw.toFloat().takeIf { it.isFinite() }
        is String -> raw.trim().toDoubleOrNull()?.toFloat()?.takeIf { it.isFinite() }
        else -> null
    }

    /** JSONArray of strings -> Set<String>, skipping non-string elements; null if not an array. */
    private fun parseStringSet(array: JSONArray?): Set<String>? {
        if (array == null) return null
        val out = LinkedHashSet<String>()
        // Cap elements: a tiny-element 8M-char array could otherwise force a
        // multi-million-entry set (heap spike on low-end devices).
        for (i in 0 until minOf(array.length(), MAX_BACKUP_ENTRIES)) {
            val element = array.opt(i)
            if (element is String) out.add(element)
        }
        return out
    }

    // Legitimate preference keys are short plain identifiers. Reject keys
    // with surrounding whitespace, control characters, or absurd length:
    // they can never be read back by a typed getter, and keeping the import
    // surface to plausible keys is free.
    private fun isUsableKey(key: String): Boolean {
        if (key.length > 512 || key != key.trim()) return false
        return key.none { it.isISOControl() }
    }

    private fun isHttpUrl(value: String): Boolean = httpUrlTextOrNull(value) != null

    /**
     * Restored-value gate for the entry types a hostile backup would abuse;
     * everything else passes through unchanged. Returns null to drop the
     * entry. Never throws.
     *
     * - Plain URL keys ([HTTP_URL_KEYS]): blank (unset) or http(s):// only.
     * - [DL_TREE_URI_KEY]: blank or content:// only.
     * - Embedded addon/plugin lists: elements whose URL field is not a
     *   strict http(s):// URL are dropped; a kept public http:// URL is
     *   upgraded to https:// (loopback/private-LAN http kept). Code-plugin
     *   elements (nuvio_plugins_v1 / cloudstream_plugins_v1) are additionally
     *   rewritten enabled=false so a restored backup cannot auto-enable
     *   downloaded code. A value that does not parse as a JSON array is kept
     *   as-is: the typed getters reject it just as they would today.
     * - The download queue: in-flight tasks (QUEUED/DOWNLOADING) are forced
     *   to PAUSED (a restored task must never auto-fetch from a
     *   backup-supplied URL on the next service start), and a `localUri` that is neither
     *   content:// nor a file:// under this app's own external-files folder
     *   is stripped — DownloadService writes/truncates and deletes whatever
     *   path a task's `localUri` names.
     */
    internal fun sanitizeRestoredEntry(key: String, value: Any): Any? {
        if (value !is String) {
            // Non-string values pass through today, but PIN verifier flags and
            // the PIN gate must never be injectable via restore: drop them.
            val k = key.lowercase()
            if (k.contains("password") || k.contains("oauth_state") ||
                k.contains("code_verifier") || k == "lan_cast_token_v1" ||
                k == "require_pin_on_launch_v1" || k == "lock_settings_with_pin_v1" ||
                k == "active_profile_id_v1" || k == "household_profiles_v1"
            ) return null
            return value
        }
        return when {
            key in HTTP_URL_KEYS -> {
                val v = value.trim()
                if (v.isEmpty() || isHttpUrl(v)) v else null
            }
            key == DL_TREE_URI_KEY -> {
                val v = value.trim()
                if (v.isEmpty() || v.startsWith("content://", ignoreCase = true)) v else null
            }
            key in EMBEDDED_URL_FIELD_BY_KEY -> filterEmbeddedUrls(
                value,
                EMBEDDED_URL_FIELD_BY_KEY.getValue(key),
                disablePlugins = key in PLUGIN_KEYS,
            ) ?: value
            key == DOWNLOADS_KEY -> sanitizeRestoredDownloads(value) ?: value
            key.startsWith("profile_password_pin_v1") || key == "require_pin_on_launch_v1" ||
                key == "lock_settings_with_pin_v1" || key == "lan_cast_token_v1" ||
                key == "active_profile_id_v1" || key == "household_profiles_v1" ||
                key.contains("oauth_state", ignoreCase = true) ||
                key.contains("code_verifier", ignoreCase = true) ||
                key.contains("password", ignoreCase = true) -> null
            else -> value
        }
    }

    /**
     * Drops array elements whose [field] is not a strict http(s):// URL and
     * upgrades a kept public http:// URL to https://; null when [json] is
     * not a JSON array. When [disablePlugins], also forces enabled=false
     * and upgrades repo/icon URLs on each kept element.
     */
    private fun filterEmbeddedUrls(json: String, field: String, disablePlugins: Boolean = false): String? = runCatching {
        val arr = JSONArray(json)
        val out = JSONArray()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val cleanedUrl = httpUrlTextOrNull(obj.optString(field))?.let(::upgradePublicHttpScheme) ?: continue
            obj.put(field, cleanedUrl)
            if (disablePlugins) {
                obj.put("enabled", false)
                httpUrlTextOrNull(obj.optString("repoUrl"))?.let {
                    obj.put("repoUrl", upgradePublicHttpScheme(it))
                }
                for (iconField in listOf("iconUrl", "logo")) {
                    httpUrlTextOrNull(obj.optString(iconField))?.let {
                        obj.put(iconField, upgradePublicHttpScheme(it))
                    }
                }
            }
            out.put(obj)
        }
        out.toString()
    }.getOrNull()

    /** See [sanitizeRestoredEntry]; null when [json] is not a JSON array. */
    private fun sanitizeRestoredDownloads(json: String): String? = runCatching {
        val arr = JSONArray(json)
        val out = JSONArray()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            // Resume only on the user's explicit tap in Library: a restored
            // in-flight task must not auto-fetch. Terminal states
            // (COMPLETED/FAILED) and PAUSED keep their meaning; anything
            // missing/unparseable defaults to QUEUED downstream, so force
            // PAUSED unless the status is explicitly recognized.
            val status = obj.optString("status")
            val recognized = listOf("PAUSED", "COMPLETED", "FAILED", "CANCELLED")
            if (recognized.none { it.equals(status, ignoreCase = true) }) {
                obj.put("status", "PAUSED")
            }
            if (obj.has("localUri") && !obj.isNull("localUri")) {
                val localUri = obj.optString("localUri").trim()
                // Canonicalize before the prefix test: a raw substring check
                // let "../../../" escape the marker. Only content:// or a
                // canonical file:// path under this app's external folder may
                // survive (DownloadService truncates/deletes what it names).
                val keep = localUri.isEmpty() ||
                    localUri.startsWith("content://", ignoreCase = true) ||
                    (localUri.startsWith("file://", ignoreCase = true) &&
                        runCatching {
                            // canonicalPath resolves ".." first, so a marker
                            // match on the canonical form cannot be a
                            // traversal escape (…/Android/data/com.dwip.flux/
                            // ../../../evil canonicalizes without the marker).
                            java.io.File(java.net.URI(localUri)).canonicalPath
                                .contains(APP_EXTERNAL_FILE_MARKER)
                        }.getOrDefault(false))
                if (!keep) obj.remove("localUri")
            }
            out.put(obj)
        }
        out.toString()
    }.getOrNull()
}
