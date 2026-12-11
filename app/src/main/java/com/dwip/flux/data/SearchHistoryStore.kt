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
        SearchHistoryLogic.deserialize(prefs.getString(KEY, null))
    }

    fun record(query: String) {
        if (query.isBlank()) return
        // Shared lock (not per-instance): several store instances can
        // exist (one per composition), and record() is a read-modify-write
        // that would otherwise lose concurrent updates between them.
        synchronized(LOCK) {
            val updated = SearchHistoryLogic.updated(historyLocked(), query)
            prefs.edit().putString(KEY, SearchHistoryLogic.serialize(updated)).apply()
        }
    }

    fun clear() {
        synchronized(LOCK) {
            prefs.edit().remove(KEY).apply()
        }
    }

    // Caller must already hold LOCK; reads prefs directly instead of
    // re-entering through history().
    private fun historyLocked(): List<String> =
        SearchHistoryLogic.deserialize(prefs.getString(KEY, null))

    companion object {
        const val KEY = "search_history_v1"
        private val LOCK = Any()
    }
}
