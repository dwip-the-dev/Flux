package com.dwip.flux.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup
import java.net.URLEncoder

// ---------------------------------------------------------------------------
// Tolerant field reads for untrusted addon/server JSON.
//
// org.json's optString() coerces numbers, booleans, objects and arrays to
// strings ("123", "true", "{}", "[]") and renders JSON null as the literal
// "null" on Android, so a sloppy addon could put an object where a title
// belongs and the app happily displayed "{}". These helpers accept only
// real strings (plus numbers where a numeric value is a legitimate variant,
// e.g. ratings/ids), trim them, and map blank / "null"-literal to null.
// ---------------------------------------------------------------------------

internal fun jsonNumberText(value: Number): String = when (value) {
    is Double, is Float -> {
        val d = value.toDouble()
        // Long.MAX_VALUE.toDouble() rounds UP to 2^63, so an upper bound of
        // `Long.MAX_VALUE.toDouble()` still lets 2^63 through and saturates
        // toLong() to Long.MAX_VALUE. Use the exclusive exact bound instead.
        if (d.isFinite() && d % 1.0 == 0.0 &&
            d >= -9223372036854775808.0 && d < 9223372036854775808.0
        ) {
            d.toLong().toString()
        } else value.toString()
    }
    else -> value.toString()
}

/** String field (numbers stringified when [allowNumber]); object/array/
 *  boolean/null-literal/blank values yield null instead of "{}"/"null". */
internal fun JSONObject.optJsonText(key: String, allowNumber: Boolean = true): String? {
    if (!has(key) || isNull(key)) return null
    val text = when (val v = opt(key)) {
        is String -> v
        is Number -> if (allowNumber) jsonNumberText(v) else return null
        else -> return null
    }.trim()
    return text.takeIf { it.isNotBlank() && !it.equals("null", ignoreCase = true) }
}

internal fun JSONObject.optJsonBool(key: String, fallback: Boolean): Boolean {
    if (!has(key) || isNull(key)) return fallback
    return when (val v = opt(key)) {
        is Boolean -> v
        is String -> when (v.trim().lowercase()) {
            "true" -> true
            "false" -> false
            else -> fallback
        }
        is Number -> v.toDouble() != 0.0
        else -> fallback
    }
}

/** String/number elements only (object/array/boolean elements dropped),
 *  trimmed, blank/"null" filtered, bounded length. */
internal fun JSONArray.optJsonTextList(maxItems: Int = 1_000): List<String> =
    (0 until minOf(length(), maxItems)).mapNotNull { i ->
        val text = when (val v = opt(i)) {
            is String -> v.trim()
            is Number -> jsonNumberText(v)
            else -> return@mapNotNull null
        }
        text.takeIf { it.isNotBlank() && !it.equals("null", ignoreCase = true) }
    }

/** List field that may be an array, a bare single string/number, or an
 *  array-like single value in the wild (`"types": "movie"`). */
internal fun JSONObject.optJsonTextListField(key: String): List<String> {
    if (!has(key) || isNull(key)) return emptyList()
    return when (val v = opt(key)) {
        is JSONArray -> v.optJsonTextList()
        is String -> v.trim().takeIf { it.isNotBlank() && !it.equals("null", ignoreCase = true) }?.let { listOf(it) } ?: emptyList()
        is Number -> listOf(jsonNumberText(v))
        else -> emptyList()
    }
}

/** Entries of a field that may be an array or a single wrapped value. */
internal fun JSONObject.jsonEntries(key: String, maxItems: Int = 1_000): List<Any> {
    if (!has(key) || isNull(key)) return emptyList()
    return when (val v = opt(key)) {
        is JSONArray -> (0 until minOf(v.length(), maxItems)).mapNotNull { v.opt(it) }
        is String, is JSONObject -> listOf(v)
        else -> emptyList()
    }
}

/** Trimmed http(s) URL text with no control characters, or null. Unlike
 *  `startsWith("http")`, this rejects "httpevil" and accepts "HTTPS://". */
internal fun httpUrlTextOrNull(raw: String?): String? {
    val t = raw?.trim() ?: return null
    if (!(t.startsWith("http://", ignoreCase = true) || t.startsWith("https://", ignoreCase = true))) return null
    if (t.any { it.isISOControl() }) return null
    return t
}

/** Lowercases the scheme (`HTTPS://` -> `https://`), rest untouched. */
internal fun canonicalHttpScheme(raw: String): String {
    val sep = raw.indexOf("://")
    if (sep <= 0) return raw
    val scheme = raw.substring(0, sep).lowercase()
    return if (scheme == "http" || scheme == "https") scheme + raw.substring(sep) else raw
}

/** True for loopback / private-LAN / single-label hosts, where plaintext
 *  http is the only option and no credential crosses a public network. */
internal fun isLocalOrPrivateAddonHost(host: String): Boolean {
    val h = host.trim().lowercase().trim('[', ']')
    if (h == "localhost" || h.endsWith(".localhost") || h.endsWith(".local") ||
        h == "::1" || h == "0.0.0.0"
    ) return true
    if (!h.contains('.') && !h.contains(':')) return true
    val parts = h.split('.')
    if (parts.size == 4 && parts.all { it.toIntOrNull() != null }) {
        val nums = parts.map { it.toInt() }
        return nums[0] == 10 || nums[0] == 127 || nums[0] == 0 ||
            (nums[0] == 192 && nums[1] == 168) ||
            (nums[0] == 172 && nums[1] in 16..31)
    }
    return false
}

/** Upgrades a public http:// addon URL to https://. A pasted
 *  `http://public-host/manifest.json?apiKey=...` otherwise sent the token
 *  in plaintext and let any on-path attacker substitute the manifest.
 *  Loopback/LAN hosts keep http (they cannot terminate TLS here). */
internal fun upgradePublicHttpScheme(raw: String): String {
    val canon = canonicalHttpScheme(raw)
    if (!canon.startsWith("http://")) return canon
    val host = hostOfAddonUrl(canon) ?: return canon
    if (isLocalOrPrivateAddonHost(host)) return canon
    val afterScheme = canon.substring("http://".length)
    // An explicit :80 is the http default port: carrying it over would aim
    // TLS at port 80 (https://host:80/...). Drop it so https uses 443.
    val authorityEnd = afterScheme.indexOfFirst { it == '/' || it == '?' || it == '#' }
        .let { if (it < 0) afterScheme.length else it }
    val authority = afterScheme.substring(0, authorityEnd)
    val cleanAuthority = if (authority.endsWith(":80")) authority.dropLast(3) else authority
    return "https://" + cleanAuthority + afterScheme.substring(authorityEnd)
}

/** Normalizes a persisted/fetched query suffix: null for blank, "?" alone
 *  and the literal "null"; otherwise exactly one leading '?'. */
internal fun normalizePersistedQuerySuffix(raw: String?): String? {
    val t = raw?.trim().orEmpty()
    if (t.isBlank() || t == "?" || t.equals("?null", ignoreCase = true) ||
        t.equals("null", ignoreCase = true)
    ) return null
    return if (t.startsWith("?")) t else "?$t"
}
