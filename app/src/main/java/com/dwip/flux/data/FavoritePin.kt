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
