package com.dwip.flux.data

import android.content.Context
import android.content.SharedPreferences
import java.security.MessageDigest
import java.security.SecureRandom

/**
 * Pure coercion policy for type-mismatched `SharedPreferences` values.
 *
 * A stored value whose runtime type differs from what a [Prefs] getter
 * requests (older app version wrote the key with another type, a backup
 * restore carried a different tag for the key, an OS restore raced a
 * downgrade, ...) makes the typed `get*` call throw [ClassCastException]
 * on EVERY read: with startup reads on the first frame that is an
 * unrecoverable crash loop, because Settings is unreachable to fix the
 * key by hand. [Prefs]' safe getters catch that exception, consult this
 * policy on the raw stored value, and heal storage: a safely coercible
 * value (numeric widening/narrowing within range, numeric/boolean
 * strings, a lone string where a string set is expected) is rewritten
 * under the requested type, anything else deletes the key so the
 * caller's default applies from then on. Pure JVM so it is unit-testable
 * without Android stubs.
 */
object PrefsTypeCoercion {

    /** Strings only: a number/boolean under a string key is meaningless as text. */
    fun toStringOrNull(raw: Any?): String? = raw as? String

    /** Booleans, `"true"/"false"` strings, and exact numeric 1/0. */
    fun toBooleanOrNull(raw: Any?): Boolean? = when (raw) {
        is Boolean -> raw
        is String -> when (raw.trim().lowercase()) {
            "true" -> true
            "false" -> false
            else -> null
        }
        is Number -> when (raw.toDouble()) {
            1.0 -> true
            0.0 -> false
            else -> null
        }
        else -> null
    }

    /** In-range numbers (Long/Float/Double are range-checked, never wrapped/truncated to garbage) and numeric strings. */
    fun toIntOrNull(raw: Any?): Int? = when (raw) {
        is Int -> raw
        is Long -> raw.toInt().takeIf { it.toLong() == raw }
        is Float -> if (raw.isFinite()) doubleToInt(raw.toDouble()) else null
        is Double -> doubleToInt(raw)
        is String -> raw.trim().toIntOrNull() ?: raw.trim().toDoubleOrNull()?.let { doubleToInt(it) }
        else -> null
    }

    /** Numbers within Long range and numeric strings. */
    fun toLongOrNull(raw: Any?): Long? = when (raw) {
        is Long -> raw
        is Int -> raw.toLong()
        is Float -> if (raw.isFinite()) doubleToLong(raw.toDouble()) else null
        is Double -> doubleToLong(raw)
        is String -> raw.trim().toLongOrNull() ?: raw.trim().toDoubleOrNull()?.let { doubleToLong(it) }
        else -> null
    }

    /** Finite numbers and numeric strings (NaN/Infinity are rejected). */
    fun toFloatOrNull(raw: Any?): Float? = when (raw) {
        is Float -> raw.takeIf { it.isFinite() }
        is Int -> raw.toFloat()
        is Long -> raw.toFloat().takeIf { it.isFinite() }
        is Double -> raw.toFloat().takeIf { it.isFinite() }
        is String -> raw.trim().toDoubleOrNull()?.toFloat()?.takeIf { it.isFinite() }
        else -> null
    }

    /**
     * Sets/lists of strings (non-string elements filtered out) and a lone
     * string read as a singleton set (blank string reads as the empty set,
     * matching an unset key). Anything else is uncoercible.
     */
    fun toStringSetOrNull(raw: Any?): Set<String>? = when (raw) {
        is Set<*> -> raw.filterIsInstance<String>().toSet()
        is List<*> -> raw.filterIsInstance<String>().toSet()
        is String -> if (raw.isBlank()) emptySet() else setOf(raw)
        else -> null
    }

    private fun doubleToInt(value: Double): Int? =
        if (value.isFinite() && value >= Int.MIN_VALUE.toDouble() && value <= Int.MAX_VALUE.toDouble()) {
            value.toInt()
        } else {
            null
        }

    private fun doubleToLong(value: Double): Long? =
        // Upper bound is exclusive 2^63: Long.MAX_VALUE.toDouble() rounds UP
        // to 2^63, which toLong() would saturate/overflow, so exclude it.
        if (value.isFinite() && value >= Long.MIN_VALUE.toDouble() && value < 9223372036854775808.0) {
            value.toLong()
        } else {
            null
        }
}
