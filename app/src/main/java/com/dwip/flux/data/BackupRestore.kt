package com.dwip.flux.data

import org.json.JSONArray
import org.json.JSONObject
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
 */
object BackupRestore {

    const val APP_ID = "flux-backup"
    const val CURRENT_VERSION = 1

    data class BackupData(
        val version: Int,
        val exportedAtMs: Long,
        val entries: Map<String, Any?>,
    )

    private val SENSITIVE_NEEDLES = listOf(
        "token", "secret", "password", "passwd", "api_key", "apikey", "auth",
    )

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
                val value = entries[key] ?: continue
                val obj = JSONObject()
                obj.put("k", key)
                var skip = false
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
                        if (value.isFinite()) {
                            obj.put("t", "f")
                            obj.put("v", value.toDouble())
                        } else {
                            skip = true
                        }
                    }
                    is Set<*> -> {
                        if (value.any { it !is String }) {
                            skip = true
                        } else {
                            obj.put("t", "set")
                            obj.put("v", JSONArray(value.filterIsInstance<String>().sorted()))
                        }
                    }
                    else -> skip = true
                }
                if (skip) continue
                array.put(obj)
            }
            root.put("entries", array)
            root.toString()
        } catch (e: Exception) {
            fallbackJson(version, exportedAtMs)
        }
    }

    /**
     * Parse and validate a backup document, preserving entry types
     * ("i" stays Int, "l" stays Long, "f" becomes Float, "set" becomes
     * a Set<String>).
     *
     * Returns null for null/blank/malformed input, a wrong or missing
     * "app", or a "version" outside 1..[CURRENT_VERSION]. Junk entries
     * (blank/missing key, unknown tag, missing "v", unparseable numeric)
     * are skipped individually; duplicate keys resolve last-wins. A valid
     * document with no usable entries still returns a [BackupData] with an
     * empty entries map. Never throws.
     */
    fun parseBackupJson(json: String?): BackupData? {
        if (json.isNullOrBlank()) return null
        return try {
            val root = JSONObject(json)
            if (root.optString("app") != APP_ID) return null
            val version = root.optInt("version", -1)
            if (version < 1 || version > CURRENT_VERSION) return null
            val exportedAtMs = parseExportedAtMs(root)
            val entries = LinkedHashMap<String, Any?>()
            val array = root.optJSONArray("entries")
            if (array != null) {
                for (i in 0 until array.length()) {
                    val obj = array.optJSONObject(i) ?: continue
                    val key = obj.optString("k")
                    if (key.isBlank()) continue
                    if (!obj.has("v")) continue
                    val raw = obj.opt("v")
                    val parsed: Any? = when (obj.optString("t")) {
                        "s" -> obj.optString("v")
                        "b" -> obj.optBoolean("v", false)
                        "i" -> tolerantInt(raw)
                        "l" -> tolerantLong(raw)
                        "f" -> tolerantFloat(raw)
                        "set" -> parseStringSet(obj.optJSONArray("v"))
                        else -> null
                    }
                    if (parsed == null) continue
                    entries[key] = parsed
                }
            }
            BackupData(version = version, exportedAtMs = exportedAtMs, entries = entries)
        } catch (e: Exception) {
            null
        }
    }

    /**
     * Keys (sorted) whose lowercase form contains any sensitive marker:
     * token, secret, password, passwd, api_key, apikey, auth.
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

    private fun tolerantInt(raw: Any?): Int? = when (raw) {
        is Number -> raw.toInt()
        is String -> raw.trim().toIntOrNull()
        else -> null
    }

    private fun tolerantLong(raw: Any?): Long? = when (raw) {
        is Number -> raw.toLong()
        is String -> raw.trim().toLongOrNull()
        else -> null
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
        for (i in 0 until array.length()) {
            val element = array.opt(i)
            if (element is String) out.add(element)
        }
        return out
    }
}
