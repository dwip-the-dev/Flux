package com.dwip.flux

import com.dwip.flux.data.BackupRestore
import com.dwip.flux.data.BackupRestore.BackupData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupRestoreTest {

    private fun roundTrip(entries: Map<String, Any?>, exportedAtMs: Long = 1_700_000_000_000L): BackupData {
        val json = BackupRestore.buildBackupJson(entries, exportedAtMs)
        val parsed = BackupRestore.parseBackupJson(json)
        assertNotNull("parse failed for: $json", parsed)
        return parsed!!
    }

    @Test
    fun `restore drops profile selection to prevent PIN gate bypass`() {
        assertNull(BackupRestore.sanitizeRestoredEntry("active_profile_id_v1", "attacker"))
        assertNull(BackupRestore.sanitizeRestoredEntry("household_profiles_v1", "[{\"id\":\"attacker\"}]"))
        assertNull(BackupRestore.sanitizeRestoredEntry("require_pin_on_launch_v1", "false"))
    }

    @Test
    fun `round-trip preserves all types`() {
        val entries: Map<String, Any?> = mapOf(
            "str" to "héllo — \"quoted\" \n newline \t tab emoji 🎬🍿 ünïcödé",
            "boolTrue" to true,
            "boolFalse" to false,
            "intNeg" to -5,
            "longLarge" to 9_999_999_999L,
            "floatHalf" to 0.5f,
            "floatQuarter" to 3.25f,
            "set" to setOf("beta", "alpha", "gamma"),
            "setEmpty" to emptySet<String>(),
            "strEmpty" to "",
        )

        val parsed = roundTrip(entries)

        assertEquals(BackupRestore.CURRENT_VERSION, parsed.version)
        assertEquals(1_700_000_000_000L, parsed.exportedAtMs)
        assertEquals(entries.size, BackupRestore.entryCount(parsed))
        assertEquals(entries, parsed.entries)
        // Spot-check exact float values (0.5 and 3.25 are exact binary fractions).
        assertEquals(0.5f, parsed.entries["floatHalf"])
        assertEquals(3.25f, parsed.entries["floatQuarter"])
        assertEquals(true, parsed.entries["boolTrue"])
        assertEquals(false, parsed.entries["boolFalse"])
        assertEquals(setOf("alpha", "beta", "gamma"), parsed.entries["set"])
        assertEquals(emptySet<String>(), parsed.entries["setEmpty"])
    }

    @Test
    fun `int and long distinction preserved`() {
        val parsed = roundTrip(mapOf<String, Any?>("i" to 42, "l" to 42L, "bigL" to 9_999_999_999L))

        assertTrue("i should be Int but was ${parsed.entries["i"]?.javaClass}",
            parsed.entries["i"] is Int)
        assertTrue("l should be Long but was ${parsed.entries["l"]?.javaClass}",
            parsed.entries["l"] is Long)
        assertTrue("bigL should be Long but was ${parsed.entries["bigL"]?.javaClass}",
            parsed.entries["bigL"] is Long)
        assertEquals(42, parsed.entries["i"])
        assertEquals(42L, parsed.entries["l"])
        assertEquals(9_999_999_999L, parsed.entries["bigL"])
    }

    @Test
    fun `build skips null and unsupported types`() {
        val parsed = roundTrip(
            mapOf<String, Any?>(
                "keepStr" to "ok",
                "keepInt" to 7,
                "nullVal" to null,
                "doubleVal" to 1.5,
                "listVal" to listOf("a", "b"),
                "customVal" to Any(),
                "mapVal" to mapOf("x" to 1),
            )
        )

        assertEquals(setOf("keepStr", "keepInt"), parsed.entries.keys)
        assertEquals("ok", parsed.entries["keepStr"])
        assertEquals(7, parsed.entries["keepInt"])
        assertEquals(2, BackupRestore.entryCount(parsed))
    }

    @Test
    fun `build writes keys sorted alphabetically`() {
        val json = BackupRestore.buildBackupJson(
            mapOf("zebra" to 1, "apple" to 2, "mango" to 3, "banana" to 4),
            123L,
        )

        val idxApple = json.indexOf("\"k\":\"apple\"")
        val idxBanana = json.indexOf("\"k\":\"banana\"")
        val idxMango = json.indexOf("\"k\":\"mango\"")
        val idxZebra = json.indexOf("\"k\":\"zebra\"")

        assertTrue("apple missing in: $json", idxApple >= 0)
        assertTrue("banana missing in: $json", idxBanana >= 0)
        assertTrue("mango missing in: $json", idxMango >= 0)
        assertTrue("zebra missing in: $json", idxZebra >= 0)
        assertTrue(idxApple < idxBanana && idxBanana < idxMango && idxMango < idxZebra)
    }

    @Test
    fun `build emits documented envelope`() {
        val json = BackupRestore.buildBackupJson(mapOf("a" to "b"), 999L)

        assertTrue(json.contains("\"app\":\"flux-backup\""))
        assertTrue(json.contains("\"version\":1"))
        assertTrue(json.contains("\"exportedAt\":999"))
        assertTrue(json.contains("\"entries\":["))
        assertTrue(json.contains("\"k\":\"a\""))
        assertTrue(json.contains("\"t\":\"s\""))
        assertTrue(json.contains("\"v\":\"b\""))
        assertEquals("flux-backup", BackupRestore.APP_ID)
        assertEquals(1, BackupRestore.CURRENT_VERSION)
    }

    @Test
    fun `parse accepts explicit version parameter`() {
        val json = BackupRestore.buildBackupJson(mapOf("a" to 1), 5L, version = 1)
        val parsed = BackupRestore.parseBackupJson(json)

        assertNotNull(parsed)
        assertEquals(1, parsed!!.version)
        assertEquals(5L, parsed.exportedAtMs)
        assertEquals(1, parsed.entries["a"])
    }

    @Test
    fun `parse rejects wrong or missing app`() {
        assertNull(BackupRestore.parseBackupJson("""{"app":"other-app","version":1,"entries":[]}"""))
        assertNull(BackupRestore.parseBackupJson("""{"version":1,"entries":[]}"""))
        assertNull(BackupRestore.parseBackupJson("""{"app":"","version":1,"entries":[]}"""))
    }

    @Test
    fun `parse rejects out-of-range versions`() {
        assertNull(BackupRestore.parseBackupJson("""{"app":"flux-backup","version":0,"entries":[]}"""))
        assertNull(BackupRestore.parseBackupJson("""{"app":"flux-backup","version":-1,"entries":[]}"""))
        assertNull(BackupRestore.parseBackupJson("""{"app":"flux-backup","version":2,"entries":[]}"""))
        assertNull(BackupRestore.parseBackupJson("""{"app":"flux-backup","entries":[]}"""))
    }

    @Test
    fun `parse rejects non-json null and blank`() {
        assertNull(BackupRestore.parseBackupJson(null))
        assertNull(BackupRestore.parseBackupJson(""))
        assertNull(BackupRestore.parseBackupJson("   \n  "))
        assertNull(BackupRestore.parseBackupJson("not json at all"))
        assertNull(BackupRestore.parseBackupJson("""{"app":"flux-backup","version":1,"""))
        assertNull(BackupRestore.parseBackupJson("""[1,2,3]"""))
    }

    @Test
    fun `junk entries skipped while valid kept`() {
        val json = """{"app":"flux-backup","version":1,"exportedAt":42,"entries":[
            {"t":"s","v":"missing-key"},
            {"k":"   ","t":"s","v":"blank-key"},
            {"k":"badtag","t":"x","v":"zzz"},
            {"k":"novalue","t":"s"},
            {"k":"novalueF","t":"f"},
            {"k":"novalueSet","t":"set"},
            "not-an-object",
            17,
            {"k":"good","t":"s","v":"yes"},
            {"k":"num","t":"i","v":7}
        ]}"""

        val parsed = BackupRestore.parseBackupJson(json)

        assertNotNull(parsed)
        assertEquals(42L, parsed!!.exportedAtMs)
        assertEquals(mapOf<String, Any?>("good" to "yes", "num" to 7), parsed.entries)
    }

    @Test
    fun `duplicate keys last wins`() {
        val json = """{"app":"flux-backup","version":1,"exportedAt":1,"entries":[
            {"k":"dup","t":"s","v":"first"},
            {"k":"other","t":"b","v":true},
            {"k":"dup","t":"s","v":"second"},
            {"k":"dup","t":"i","v":99}
        ]}"""

        val parsed = BackupRestore.parseBackupJson(json)

        assertNotNull(parsed)
        assertEquals(2, parsed!!.entries.size)
        assertEquals(99, parsed.entries["dup"])
        assertTrue(parsed.entries["dup"] is Int)
        assertEquals(true, parsed.entries["other"])
    }

    @Test
    fun `parse tolerates numeric strings for int long and exportedAt`() {
        val json = """{"app":"flux-backup","version":1,"exportedAt":"1234567","entries":[
            {"k":"i","t":"i","v":"-5"},
            {"k":"l","t":"l","v":"9999999999"},
            {"k":"f","t":"f","v":0.5},
            {"k":"badint","t":"i","v":"abc"}
        ]}"""

        val parsed = BackupRestore.parseBackupJson(json)

        assertNotNull(parsed)
        assertEquals(1_234_567L, parsed!!.exportedAtMs)
        assertEquals(-5, parsed.entries["i"])
        assertTrue(parsed.entries["i"] is Int)
        assertEquals(9_999_999_999L, parsed.entries["l"])
        assertTrue(parsed.entries["l"] is Long)
        assertEquals(0.5f, parsed.entries["f"])
        assertFalse(parsed.entries.containsKey("badint"))
        assertEquals(3, parsed.entries.size)
    }

    @Test
    fun `parse set skips non-string elements`() {
        val json = """{"app":"flux-backup","version":1,"exportedAt":0,"entries":[
            {"k":"s","t":"set","v":["a",1,true,"b",null,"c"]},
            {"k":"empty","t":"set","v":[]},
            {"k":"notarray","t":"set","v":"nope"}
        ]}"""

        val parsed = BackupRestore.parseBackupJson(json)

        assertNotNull(parsed)
        assertEquals(setOf("a", "b", "c"), parsed!!.entries["s"])
        assertEquals(emptySet<String>(), parsed.entries["empty"])
        assertFalse(parsed.entries.containsKey("notarray"))
    }

    @Test
    fun `sensitiveKeys detects markers case-insensitively sorted`() {
        val data = BackupData(
            version = 1,
            exportedAtMs = 0L,
            entries = mapOf<String, Any?>(
                "ACCESS_TOKEN" to "x",
                "auth_data" to "x",
                "client_secret" to "x",
                "myApiKey" to "x",
                "my_api_key" to "x",
                "passwd" to "x",
                "user_password" to "x",
                "theme" to "dark",
                "username" to "bob",
                "volume" to 3,
            ),
        )

        assertEquals(
            listOf(
                "ACCESS_TOKEN",
                "auth_data",
                "client_secret",
                "myApiKey",
                "my_api_key",
                "passwd",
                "user_password",
            ),
            BackupRestore.sensitiveKeys(data),
        )
        assertEquals(10, BackupRestore.entryCount(data))
    }

    @Test
    fun `sensitiveKeys flags history entries carrying stream cookies`() {
        val data = BackupData(
            version = 1,
            exportedAtMs = 0L,
            entries = mapOf<String, Any?>(
                "history_json" to "[]",
                "p_main_history_json" to "[]",
                "theme" to "dark",
            ),
        )
        assertEquals(listOf("history_json", "p_main_history_json"), BackupRestore.sensitiveKeys(data))
    }

    @Test
    fun `sensitiveKeys empty when nothing matches`() {
        val data = roundTrip(mapOf("theme" to "dark", "volume" to 5))
        assertEquals(emptyList<String>(), BackupRestore.sensitiveKeys(data))
    }

    @Test
    fun `empty entries round-trip`() {
        val parsed = roundTrip(emptyMap())

        assertEquals(1, parsed.version)
        assertEquals(1_700_000_000_000L, parsed.exportedAtMs)
        assertTrue(parsed.entries.isEmpty())
        assertEquals(0, BackupRestore.entryCount(parsed))
        assertEquals(emptyList<String>(), BackupRestore.sensitiveKeys(parsed))
    }

    @Test
    fun `valid header with no entries array parses as empty backup`() {
        val parsed = BackupRestore.parseBackupJson(
            """{"app":"flux-backup","version":1,"exportedAt":7}"""
        )

        assertNotNull(parsed)
        assertEquals(7L, parsed!!.exportedAtMs)
        assertTrue(parsed.entries.isEmpty())
    }

    @Test
    fun `entryCount matches entries size`() {
        val data = BackupData(1, 0L, mapOf<String, Any?>("a" to 1, "b" to "x", "c" to true))
        assertEquals(3, BackupRestore.entryCount(data))
        assertEquals(0, BackupRestore.entryCount(BackupData(1, 0L, emptyMap())))
    }
}
