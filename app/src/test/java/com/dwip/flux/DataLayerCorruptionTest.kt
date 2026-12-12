package com.dwip.flux

import com.dwip.flux.data.BackupRestore
import com.dwip.flux.data.FluxDbPolicy
import com.dwip.flux.data.PrefsTypeCoercion
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Corruption/healing policies behind Prefs' safe getters, FluxLocalDb's
 * corrupt-file recovery and BackupRestore's size guards. Pure JVM: the
 * Android-facing wrappers (SharedPreferences typed reads, SQLiteOpenHelper)
 * are exercised on-device only.
 */
class DataLayerCorruptionTest {

    // ---- PrefsTypeCoercion: strings ----

    @Test
    fun `toStringOrNull accepts only strings`() {
        assertEquals("abc", PrefsTypeCoercion.toStringOrNull("abc"))
        assertEquals("", PrefsTypeCoercion.toStringOrNull(""))
        assertNull(PrefsTypeCoercion.toStringOrNull(42))
        assertNull(PrefsTypeCoercion.toStringOrNull(42L))
        assertNull(PrefsTypeCoercion.toStringOrNull(true))
        assertNull(PrefsTypeCoercion.toStringOrNull(null))
        assertNull(PrefsTypeCoercion.toStringOrNull(setOf("a")))
    }

    // ---- PrefsTypeCoercion: booleans ----

    @Test
    fun `toBooleanOrNull coerces booleans strings and exact 1-0`() {
        assertEquals(true, PrefsTypeCoercion.toBooleanOrNull(true))
        assertEquals(false, PrefsTypeCoercion.toBooleanOrNull(false))
        assertEquals(true, PrefsTypeCoercion.toBooleanOrNull(" true "))
        assertEquals(false, PrefsTypeCoercion.toBooleanOrNull("FALSE"))
        assertEquals(true, PrefsTypeCoercion.toBooleanOrNull(1))
        assertEquals(true, PrefsTypeCoercion.toBooleanOrNull(1L))
        assertEquals(false, PrefsTypeCoercion.toBooleanOrNull(0.0))
        assertNull(PrefsTypeCoercion.toBooleanOrNull(2))
        assertNull(PrefsTypeCoercion.toBooleanOrNull("yes"))
        assertNull(PrefsTypeCoercion.toBooleanOrNull("1"))
        assertNull(PrefsTypeCoercion.toBooleanOrNull(null))
    }

    // ---- PrefsTypeCoercion: ints ----

    @Test
    fun `toIntOrNull coerces in-range numbers and numeric strings`() {
        assertEquals(7, PrefsTypeCoercion.toIntOrNull(7))
        assertEquals(7, PrefsTypeCoercion.toIntOrNull(7L))
        assertEquals(-3, PrefsTypeCoercion.toIntOrNull(-3.9)) // truncates toward zero, like Number.toInt
        assertEquals(12, PrefsTypeCoercion.toIntOrNull(" 12 "))
        assertEquals(12, PrefsTypeCoercion.toIntOrNull("12.9"))
        assertEquals(Int.MAX_VALUE, PrefsTypeCoercion.toIntOrNull(Int.MAX_VALUE.toLong()))
    }

    @Test
    fun `toIntOrNull rejects overflow and junk instead of wrapping`() {
        assertNull(PrefsTypeCoercion.toIntOrNull(3_000_000_000L))
        assertNull(PrefsTypeCoercion.toIntOrNull(1e30))
        assertNull(PrefsTypeCoercion.toIntOrNull(Float.NaN))
        assertNull(PrefsTypeCoercion.toIntOrNull(Float.POSITIVE_INFINITY))
        assertNull(PrefsTypeCoercion.toIntOrNull("abc"))
        assertNull(PrefsTypeCoercion.toIntOrNull(true))
        assertNull(PrefsTypeCoercion.toIntOrNull(null))
    }

    // ---- PrefsTypeCoercion: longs ----

    @Test
    fun `toLongOrNull coerces numbers and numeric strings`() {
        assertEquals(9_999_999_999L, PrefsTypeCoercion.toLongOrNull(9_999_999_999L))
        assertEquals(42L, PrefsTypeCoercion.toLongOrNull(42))
        assertEquals(-7L, PrefsTypeCoercion.toLongOrNull(-7.5))
        assertEquals(1_700_000_000_000L, PrefsTypeCoercion.toLongOrNull("1700000000000"))
        assertEquals(Long.MIN_VALUE, PrefsTypeCoercion.toLongOrNull(Long.MIN_VALUE.toDouble()))
    }

    @Test
    fun `toLongOrNull rejects overflow junk and non-finite`() {
        // Long.MAX_VALUE.toDouble() == 2^63 exactly: must not saturate to MAX.
        assertNull(PrefsTypeCoercion.toLongOrNull(Long.MAX_VALUE.toDouble()))
        assertNull(PrefsTypeCoercion.toLongOrNull(1e30))
        assertNull(PrefsTypeCoercion.toLongOrNull(Double.NaN))
        assertNull(PrefsTypeCoercion.toLongOrNull("abc"))
        assertNull(PrefsTypeCoercion.toLongOrNull(false))
        assertNull(PrefsTypeCoercion.toLongOrNull(null))
    }

    // ---- PrefsTypeCoercion: floats ----

    @Test
    fun `toFloatOrNull coerces finite numbers and numeric strings`() {
        assertEquals(0.5f, PrefsTypeCoercion.toFloatOrNull(0.5f))
        assertEquals(3.0f, PrefsTypeCoercion.toFloatOrNull(3))
        assertEquals(3.25f, PrefsTypeCoercion.toFloatOrNull(3.25))
        assertEquals(20.0f, PrefsTypeCoercion.toFloatOrNull("20"))
        assertEquals(0.45f, PrefsTypeCoercion.toFloatOrNull("0.45"))
    }

    @Test
    fun `toFloatOrNull rejects non-finite and junk`() {
        assertNull(PrefsTypeCoercion.toFloatOrNull(Float.NaN))
        assertNull(PrefsTypeCoercion.toFloatOrNull(Double.POSITIVE_INFINITY))
        assertNull(PrefsTypeCoercion.toFloatOrNull("Infinity"))
        assertNull(PrefsTypeCoercion.toFloatOrNull("1e400"))
        assertNull(PrefsTypeCoercion.toFloatOrNull("abc"))
        assertNull(PrefsTypeCoercion.toFloatOrNull(null))
    }

    // ---- PrefsTypeCoercion: string sets ----

    @Test
    fun `toStringSetOrNull handles sets lists and lone strings`() {
        assertEquals(setOf("a", "b"), PrefsTypeCoercion.toStringSetOrNull(setOf("a", "b")))
        assertEquals(emptySet<String>(), PrefsTypeCoercion.toStringSetOrNull(emptySet<String>()))
        assertEquals(setOf("a", "b"), PrefsTypeCoercion.toStringSetOrNull(listOf("a", 1, "b", null)))
        assertEquals(setOf("only"), PrefsTypeCoercion.toStringSetOrNull("only"))
        assertEquals(emptySet<String>(), PrefsTypeCoercion.toStringSetOrNull("   "))
        assertNull(PrefsTypeCoercion.toStringSetOrNull(42))
        assertNull(PrefsTypeCoercion.toStringSetOrNull(null))
    }

    // ---- FluxDbPolicy.isCorruptionError ----

    @Test
    fun `isCorruptionError matches corrupt exception class regardless of message`() {
        assertTrue(
            FluxDbPolicy.isCorruptionError(
                "android.database.sqlite.SQLiteDatabaseCorruptException",
                "anything",
            ),
        )
        assertTrue(
            FluxDbPolicy.isCorruptionError(
                "android.database.sqlite.SQLiteDatabaseCorruptException",
                null,
            ),
        )
    }

    @Test
    fun `isCorruptionError matches corrupt malformed and header messages`() {
        val cls = "android.database.sqlite.SQLiteDatabaseException"
        assertTrue(FluxDbPolicy.isCorruptionError(cls, "database disk image is malformed"))
        assertTrue(FluxDbPolicy.isCorruptionError(cls, "file is not a database"))
        assertTrue(FluxDbPolicy.isCorruptionError(cls, "invalid header"))
        assertTrue(FluxDbPolicy.isCorruptionError(cls, "file is encrypted or is not a database"))
        assertTrue(FluxDbPolicy.isCorruptionError(cls, "Corrupt DB"))
    }

    @Test
    fun `isCorruptionError does not match transient or unrelated errors`() {
        val cls = "android.database.sqlite.SQLiteException"
        assertFalse(FluxDbPolicy.isCorruptionError(cls, "database is locked"))
        assertFalse(FluxDbPolicy.isCorruptionError(cls, "database is locked (code 5 SQLITE_BUSY)"))
        assertFalse(FluxDbPolicy.isCorruptionError(cls, "no such table: media_cache"))
        assertFalse(FluxDbPolicy.isCorruptionError(cls, "disk I/O error"))
        assertFalse(FluxDbPolicy.isCorruptionError(null, null))
        assertFalse(FluxDbPolicy.isCorruptionError(cls, ""))
        assertFalse(FluxDbPolicy.isCorruptionError(cls, null))
    }

    // ---- BackupRestore size guards ----

    @Test
    fun `parseBackupJson rejects oversized documents`() {
        val huge = "x".repeat(BackupRestore.MAX_BACKUP_JSON_CHARS + 1)
        assertNull(BackupRestore.parseBackupJson(huge))
    }

    @Test
    fun `parseBackupJson still accepts a normal document at the cap`() {
        val json = BackupRestore.buildBackupJson(mapOf("a" to "b"), 7L)
        val parsed = BackupRestore.parseBackupJson(json)
        assertNotNull(parsed)
        assertEquals("b", parsed!!.entries["a"])
        assertTrue(BackupRestore.MAX_BACKUP_JSON_CHARS > json.length)
    }

    @Test
    fun `parseBackupJson stops after MAX_BACKUP_ENTRIES entry objects`() {
        val sb = StringBuilder()
        sb.append("""{"app":"flux-backup","version":1,"exportedAt":1,"entries":[""")
        val total = BackupRestore.MAX_BACKUP_ENTRIES + 5
        for (i in 0 until total) {
            if (i > 0) sb.append(',')
            sb.append("""{"k":"k$i","t":"s","v":"v$i"}""")
        }
        sb.append("]}")
        val parsed = BackupRestore.parseBackupJson(sb.toString())
        assertNotNull(parsed)
        assertEquals(BackupRestore.MAX_BACKUP_ENTRIES, parsed!!.entries.size)
        assertEquals("v0", parsed.entries["k0"])
        assertEquals(
            "v${BackupRestore.MAX_BACKUP_ENTRIES - 1}",
            parsed.entries["k${BackupRestore.MAX_BACKUP_ENTRIES - 1}"],
        )
        assertFalse(parsed.entries.containsKey("k${BackupRestore.MAX_BACKUP_ENTRIES + 4}"))
    }

    // ---- BackupRestore streaming writer ----

    @Test
    fun `writeBackupJsonTo produces the same document as buildBackupJson`() {
        val entries: Map<String, Any?> = mapOf(
            "str" to "héllo \"quoted\" \n newline",
            "bool" to true,
            "int" to -5,
            "long" to 9_999_999_999L,
            "float" to 0.5f,
            "set" to setOf("beta", "alpha"),
            "skipDouble" to 1.5,
            "skipNull" to null,
        )
        val built = BackupRestore.buildBackupJson(entries, 42L)
        val streamed = StringBuilder()
        val written = BackupRestore.writeBackupJsonTo(entries, streamed, 42L)

        // Same document semantically (root key order is org.json's, so
        // compare through the parser rather than byte-for-byte).
        assertEquals(
            BackupRestore.parseBackupJson(built),
            BackupRestore.parseBackupJson(streamed.toString()),
        )
        assertTrue(streamed.toString().startsWith("{\"app\":\"flux-backup\",\"version\":1,\"exportedAt\":42,\"entries\":["))
        assertTrue(streamed.toString().endsWith("]}"))
        val parsed = BackupRestore.parseBackupJson(streamed.toString())
        assertNotNull(parsed)
        assertEquals(6, written)
        assertEquals(setOf("alpha", "beta"), parsed!!.entries["set"])
        assertEquals("héllo \"quoted\" \n newline", parsed.entries["str"])
    }

    @Test
    fun `writeBackupJsonTo of empty entries writes an empty document`() {
        val streamed = StringBuilder()
        val written = BackupRestore.writeBackupJsonTo(emptyMap(), streamed, 3L)
        assertEquals(0, written)
        assertEquals("""{"app":"flux-backup","version":1,"exportedAt":3,"entries":[]}""", streamed.toString())
    }

    @Test
    fun `writeBackupJsonTo returns minus one when the destination fails`() {
        val failing = object : Appendable {
            override fun append(csq: CharSequence?): Appendable {
                throw java.io.IOException("disk full")
            }

            override fun append(csq: CharSequence?, start: Int, end: Int): Appendable {
                throw java.io.IOException("disk full")
            }

            override fun append(c: Char): Appendable {
                throw java.io.IOException("disk full")
            }
        }
        val written = BackupRestore.writeBackupJsonTo(mapOf("a" to "b"), failing, 1L)
        assertEquals(-1, written)
    }
}
