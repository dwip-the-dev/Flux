package com.dwip.flux.data

import android.content.Context
import org.json.JSONArray
import java.util.Locale

object SearchHistoryLogic {
    const val MAX_SIZE = 20

    /**
     * MRU update: [query] (trimmed) first, then the surviving entries of
     * [current] in order, capped at [maxSize]. The current list is
     * normalised the same way [deserialize] normalises stored data
     * (trimmed, blanks and case-insensitive duplicates dropped, first
     * occurrence kept), so a corrupt/duplicated input list cannot
     * perpetuate itself into the persisted value.
     */
    fun updated(current: List<String>, query: String, maxSize: Int = MAX_SIZE): List<String> {
        val trimmed = query.trim()
        if (trimmed.isBlank()) return current
        val cap = maxSize.coerceAtLeast(0)
        if (cap == 0) return emptyList()
        val cleaned = current
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .distinctBy { it.lowercase(Locale.ROOT) }
        val deduped = cleaned.filterNot { it.equals(trimmed, ignoreCase = true) }
        return (listOf(trimmed) + deduped).take(cap)
    }

    fun serialize(list: List<String>): String = JSONArray(list).toString()

    /**
     * Tolerant inverse of [serialize] that re-establishes the store
     * invariants on possibly-corrupt persisted data: entries are trimmed,
     * blanks and the literal `"null"` (what org.json yields for a JSON
     * null element via `optString`) are dropped, case-insensitive
     * duplicates keep only their first (most-recent) occurrence, and the
     * result is capped at [MAX_SIZE]. Malformed input yields an empty list.
     */
    fun deserialize(raw: String?): List<String> {
        if (raw.isNullOrBlank()) return emptyList()
        return try {
            val arr = JSONArray(raw)
            val seen = HashSet<String>()
            val out = mutableListOf<String>()
            for (i in 0 until arr.length()) {
                if (out.size >= MAX_SIZE) break
                val entry = arr.optString(i).trim()
                if (entry.isBlank() || entry == "null") continue
                if (!seen.add(entry.lowercase(Locale.ROOT))) continue
                out += entry
            }
            out.toList()
        } catch (e: Exception) {
            emptyList()
        }
    }
}

class SearchHistoryStore(context: Context) {
    private val prefs = context.getSharedPreferences("flux_prefs", Context.MODE_PRIVATE)

    fun history(): List<String> = synchronized(LOCK) {
        SearchHistoryLogic.deserialize(safeGetString(scopedKeyLocked()))
    }

    fun record(query: String) {
        if (query.isBlank()) return
        // Shared lock (not per-instance): several store instances can
        // exist (one per composition), and record() is a read-modify-write
        // that would otherwise lose concurrent updates between them.
        synchronized(LOCK) {
            // Capture the scoped key once: a profile switch landing between
            // the read and the write must not persist this profile's
            // history under the new profile's key.
            val key = scopedKeyLocked()
            val updated = SearchHistoryLogic.updated(
                SearchHistoryLogic.deserialize(safeGetString(key)),
                query,
            )
            prefs.edit().putString(key, SearchHistoryLogic.serialize(updated)).apply()
        }
    }

    fun clear() {
        synchronized(LOCK) {
            prefs.edit().remove(scopedKeyLocked()).apply()
        }
    }

    // Caller must already hold LOCK.
    private fun scopedKeyLocked(): String =
        ProfileKeyPolicy.scopedKey(activeProfileIdLocked(), KEY)

    // A backup-restored wrong-typed value (e.g. an Int under this key)
    // makes getString throw ClassCastException; heal by dropping the
    // entry instead of crashing every Search open.
    private fun safeGetString(key: String): String? = try {
        prefs.getString(key, null)
    } catch (e: Exception) {
        runCatching { prefs.edit().remove(key).apply() }
        null
    }

    private fun activeProfileIdLocked(): String = try {
        prefs.getString(KEY_ACTIVE_PROFILE, "main").orEmpty().ifBlank { "main" }
    } catch (e: Exception) {
        "main"
    }

    companion object {
        const val KEY = "search_history_v1"
        private const val KEY_ACTIVE_PROFILE = "active_profile_id_v1"
        private val LOCK = Any()
    }
}
