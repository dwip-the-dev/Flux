package com.dwip.flux.data

import android.content.Context
import android.content.SharedPreferences
import java.security.MessageDigest
import java.security.SecureRandom

/**
 * Salted SHA-256 hashing for per-profile PINs. Only the salt and the digest
 * are ever persisted (see Prefs.saveProfilePinHash) — never the plaintext
 * PIN. Pure JVM (java.security only) so the policy is unit-testable.
 */
object ProfilePinHashing {
    const val MIN_PIN_LENGTH = 4
    const val MAX_PIN_LENGTH = 8
    private const val SALT_BYTES = 16

    /** New PINs must be 4–8 digits (after trimming surrounding whitespace). */
    fun isValidPinFormat(pin: String?): Boolean {
        val clean = pin?.trim().orEmpty()
        return clean.length in MIN_PIN_LENGTH..MAX_PIN_LENGTH && clean.all { it.isDigit() }
    }

    fun newSaltHex(): String {
        val bytes = ByteArray(SALT_BYTES)
        SecureRandom().nextBytes(bytes)
        return toHex(bytes)
    }

    /** SHA-256 over `saltBytes ++ utf8(pin)` (pin trimmed), lower-case hex. */
    fun hashPinHex(pin: String, saltHex: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
        digest.update(hexToBytes(saltHex))
        digest.update(pin.trim().toByteArray(Charsets.UTF_8))
        return toHex(digest.digest())
    }

    /** Constant-time comparison of the candidate digest with [expectedHashHex]. */
    fun verifyPin(pin: String, saltHex: String, expectedHashHex: String): Boolean {
        val expected = expectedHashHex.trim().lowercase()
        if (expected.isBlank()) return false
        val actual = hashPinHex(pin, saltHex)
        return runCatching {
            MessageDigest.isEqual(hexToBytes(actual), hexToBytes(expected))
        }.getOrDefault(false)
    }

    private fun toHex(bytes: ByteArray): String =
        bytes.joinToString("") { "%02x".format(it) }

    private fun hexToBytes(hex: String): ByteArray {
        val clean = hex.trim().lowercase()
        if (clean.isEmpty() || clean.length % 2 != 0) return ByteArray(0)
        return runCatching {
            ByteArray(clean.length / 2) { i ->
                clean.substring(i * 2, i * 2 + 2).toInt(16).toByte()
            }
        }.getOrDefault(ByteArray(0))
    }
}

/** Stored per-profile PIN verifier: random salt + SHA-256 digest (hex). */
data class ProfilePinRecord(
    val saltHex: String,
    val hashHex: String,
)

/**
 * Pure key derivation for profile-scoped prefs. The main profile keeps the
 * bare legacy key (so existing installs migrate in place); every other
 * profile lives under `p_<id>_<base>`. PIN keys sanitize the id, so ids
 * that differ only by a sanitized-away character (`a/b` vs `a_b`) would
 * collide on one verifier — those get a short hash suffix of the raw id;
 * ids already in the safe alphabet (every VM-generated id, `main`, `kids`)
 * keep their historical key unchanged.
 */
object ProfileKeyPolicy {

    fun scopedKey(profileId: String?, base: String): String {
        if (profileId.isNullOrBlank() || profileId == "main") return base
        val clean = profileId.trim()
        val safe = clean.replace(Regex("[^A-Za-z0-9_.-]"), "_")
        val idPart = if (safe == clean) safe else {
            val digest = MessageDigest.getInstance("SHA-256")
                .digest(clean.toByteArray(Charsets.UTF_8))
            safe + "_" + digest.take(4).joinToString("") { "%02x".format(it) }
        }
        return "p_${idPart}_$base"
    }

    fun pinKey(profileId: String, prefix: String): String? {
        val clean = profileId.trim()
        if (clean.isBlank()) return null
        val safe = clean.replace(Regex("[^A-Za-z0-9_.-]"), "_")
        if (safe == clean) return prefix + safe
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(clean.toByteArray(Charsets.UTF_8))
        val suffix = digest.take(4).joinToString("") { "%02x".format(it) }
        return "$prefix${safe}_$suffix"
    }

    /** Every preference key owned by [profileId]: scoped bases plus its PIN verifier. */
    fun keysForProfile(
        profileId: String,
        scopedBases: Collection<String>,
        pinPrefix: String,
    ): List<String> =
        scopedBases.map { scopedKey(profileId, it) } + listOfNotNull(pinKey(profileId, pinPrefix))
}
