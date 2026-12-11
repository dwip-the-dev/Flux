package com.dwip.flux.data

import android.content.Context
import org.json.JSONArray

object SearchHistoryLogic {
    const val MAX_SIZE = 20

    fun updated(current: List<String>, query: String, maxSize: Int = MAX_SIZE): List<String> {
        val trimmed = query.trim()
        if (trimmed.isBlank()) return current
        val cap = maxSize.coerceAtLeast(0)
        if (cap == 0) return emptyList()
        val deduped = current.filterNot { it.equals(trimmed, ignoreCase = true) }
        return (listOf(trimmed) + deduped).take(cap)
    }

    fun serialize(list: List<String>): String = JSONArray(list).toString()

    fun deserialize(raw: String?): List<String> {
        if (raw.isNullOrBlank()) return emptyList()
        return try {
            val arr = JSONArray(raw)
            (0 until arr.length())
                .mapNotNull { arr.optString(it).trim().takeIf { s -> s.isNotBlank() } }
        } catch (e: Exception) {
            emptyList()
        }
    }
}

class SearchHistoryStore(context: Context) {
    private val prefs = context.getSharedPreferences("flux_prefs", Context.MODE_PRIVATE)

    fun history(): List<String> =
        SearchHistoryLogic.deserialize(prefs.getString(KEY, null))

    fun record(query: String) {
        if (query.isBlank()) return
        val updated = SearchHistoryLogic.updated(history(), query)
        prefs.edit().putString(KEY, SearchHistoryLogic.serialize(updated)).apply()
    }

    fun clear() {
        prefs.edit().remove(KEY).apply()
    }

    companion object {
        const val KEY = "search_history_v1"
    }
}
