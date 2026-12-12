package com.dwip.flux

import com.dwip.flux.data.BackupRestore
import com.dwip.flux.data.EpisodeReleaseNotifier
import com.dwip.flux.data.ProfileKeyPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Round-2 profile-scoping audit: pure key derivation ([ProfileKeyPolicy]),
 * BackupRestore strict typing / sensitive-container keys, and the episode
 * notifier's id/marking policies. Android-facing wrappers (SharedPreferences
 * routing, NotificationManager) are exercised on-device only.
 */
class ProfileScopingAndNotifierTest {

    // ---- ProfileKeyPolicy.scopedKey ----

    @Test
    fun `main and blank profiles keep the bare legacy key`() {
        assertEquals("watchlist_json", ProfileKeyPolicy.scopedKey("main", "watchlist_json"))
        assertEquals("watchlist_json", ProfileKeyPolicy.scopedKey("", "watchlist_json"))
        assertEquals("watchlist_json", ProfileKeyPolicy.scopedKey(null, "watchlist_json"))
        assertEquals("watchlist_json", ProfileKeyPolicy.scopedKey("   ", "watchlist_json"))
    }

    @Test
    fun `non-main profiles are prefixed and distinct`() {
        assertEquals("p_kids_watchlist_json", ProfileKeyPolicy.scopedKey("kids", "watchlist_json"))
        assertNotEquals(
            ProfileKeyPolicy.scopedKey("kids", "watchlist_json"),
            ProfileKeyPolicy.scopedKey("kids_2", "watchlist_json"),
        )
        // Case differs from the sentinel: treated as its own profile, as before.
        assertEquals("p_Main_watchlist_json", ProfileKeyPolicy.scopedKey("Main", "watchlist_json"))
    }

    // ---- ProfileKeyPolicy.pinKey ----

    @Test
    fun `pinKey is unchanged for already-safe ids`() {
        val prefix = "profile_password_pin_v1_"
        assertEquals(prefix + "main", ProfileKeyPolicy.pinKey("main", prefix))
        assertEquals(prefix + "kids", ProfileKeyPolicy.pinKey("kids", prefix))
        // VM-generated shape: lowercase alnum + underscores + timestamp.
        assertEquals(
            prefix + "my_kids_1735689600000",
            ProfileKeyPolicy.pinKey("my_kids_1735689600000", prefix),
        )
        // Surrounding whitespace is trimmed before deriving (existing behavior).
        assertEquals(prefix + "kids", ProfileKeyPolicy.pinKey("  kids  ", prefix))
    }

    @Test
    fun `pinKey disambiguates ids that sanitize to the same key`() {
        val prefix = "profile_password_pin_v1_"
        val slash = ProfileKeyPolicy.pinKey("a/b", prefix)
        val underscore = ProfileKeyPolicy.pinKey("a_b", prefix)
        val space = ProfileKeyPolicy.pinKey("a b", prefix)
        assertEquals(prefix + "a_b", underscore)
        assertNotEquals(underscore, slash)
        assertNotEquals(underscore, space)
        assertNotEquals(slash, space)
        // Deterministic: the same raw id always derives the same key.
        assertEquals(slash, ProfileKeyPolicy.pinKey("a/b", prefix))
    }

    @Test
    fun `pinKey is null for blank ids`() {
        assertEquals(null, ProfileKeyPolicy.pinKey("", "p_"))
        assertEquals(null, ProfileKeyPolicy.pinKey("   ", "p_"))
    }

    // ---- ProfileKeyPolicy.keysForProfile (deletion purge set) ----

    @Test
    fun `keysForProfile enumerates exact bases plus pin without prefix bleed`() {
        val bases = listOf("watchlist_json", "history_json")
        assertEquals(
            listOf("p_kids_watchlist_json", "p_kids_history_json", "pin_kids"),
            ProfileKeyPolicy.keysForProfile("kids", bases, "pin_"),
        )
        // The historical sibling-id trap: purging "kids" must not produce
        // any key belonging to "kids_2" (raw-prefix matching would).
        val kidsKeys = ProfileKeyPolicy.keysForProfile("kids", bases, "pin_").toSet()
        val kids2Keys = ProfileKeyPolicy.keysForProfile("kids_2", bases, "pin_").toSet()
        assertTrue(kidsKeys.intersect(kids2Keys).isEmpty())
        // Main: bare bases + its pin verifier.
        assertEquals(
            listOf("watchlist_json", "history_json", "pin_main"),
            ProfileKeyPolicy.keysForProfile("main", bases, "pin_"),
        )
    }

    // ---- BackupRestore strict per-tag typing ----

    private fun parseEntries(entriesJson: String) = BackupRestore.parseBackupJson(
        """{"app":"flux-backup","version":1,"exportedAt":1,"entries":[$entriesJson]}"""
    )!!.entries

    @Test
    fun `parse skips type-mismatched values instead of coercing them`() {
        val entries = parseEntries(
            """
            {"k":"strOk","t":"s","v":"yes"},
            {"k":"strNum","t":"s","v":123},
            {"k":"boolOk","t":"b","v":true},
            {"k":"boolStr","t":"b","v":"false"},
            {"k":"boolJunk","t":"b","v":"banana"},
            {"k":"boolNum","t":"b","v":1},
            {"k":"boolObj","t":"b","v":{}}
            """.trimIndent(),
        )
        assertEquals("yes", entries["strOk"])
        assertFalse(entries.containsKey("strNum"))
        assertEquals(true, entries["boolOk"])
        assertEquals(false, entries["boolStr"])
        assertFalse(entries.containsKey("boolJunk"))
        assertFalse(entries.containsKey("boolNum"))
        assertFalse(entries.containsKey("boolObj"))
        assertEquals(3, entries.size)
    }

    @Test
    fun `parse rejects out-of-range numerics instead of wrapping them`() {
        val entries = parseEntries(
            """
            {"k":"intOk","t":"i","v":2147483647},
            {"k":"intStr","t":"i","v":"-5"},
            {"k":"intOver","t":"i","v":3000000000},
            {"k":"intOverStr","t":"i","v":"3000000000"},
            {"k":"longOk","t":"l","v":9999999999},
            {"k":"longFromDouble","t":"l","v":9e18},
            {"k":"longHuge","t":"l","v":1e30},
            {"k":"floatOk","t":"f","v":0.5},
            {"k":"floatHuge","t":"f","v":"1e400"}
            """.trimIndent(),
        )
        assertEquals(Int.MAX_VALUE, entries["intOk"])
        assertEquals(-5, entries["intStr"])
        assertFalse(entries.containsKey("intOver"))
        assertFalse(entries.containsKey("intOverStr"))
        assertEquals(9_999_999_999L, entries["longOk"])
        assertEquals(9_000_000_000_000_000_000L, entries["longFromDouble"])
        assertFalse(entries.containsKey("longHuge"))
        assertEquals(0.5f, entries["floatOk"])
        assertFalse(entries.containsKey("floatHuge"))
    }

    @Test
    fun `parse rejects a future backup version whole`() {
        assertEquals(
            null,
            BackupRestore.parseBackupJson(
                """{"app":"flux-backup","version":2,"exportedAt":1,"entries":[{"k":"a","t":"s","v":"b"}]}""",
            ),
        )
    }

    // ---- BackupRestore.sensitiveKeys container coverage ----

    @Test
    fun `sensitiveKeys flags credential containers with innocuous names`() {
        val data = BackupRestore.BackupData(
            version = 1,
            exportedAtMs = 0L,
            entries = mapOf<String, Any?>(
                "household_profiles_v1" to "[...traktClientSecret...]",
                "trakt_code_verifier" to "x",
                "trakt_oauth_state" to "x",
                "stremio_addons_v3" to "[...]",
                "p_kids_downloads_v1" to "[...]",
                "theme_preset" to "arctic",
                "home_cache_v1" to "{}",
            ),
        )
        assertEquals(
            listOf(
                "household_profiles_v1",
                "p_kids_downloads_v1",
                "stremio_addons_v3",
                "trakt_code_verifier",
                "trakt_oauth_state",
            ),
            BackupRestore.sensitiveKeys(data),
        )
    }

    // ---- EpisodeReleaseNotifier.notificationIdFor ----

    @Test
    fun `notificationIdFor is deterministic and in range`() {
        val key = "tt1234567:S2E5"
        val id = EpisodeReleaseNotifier.notificationIdFor(key)
        assertEquals(id, EpisodeReleaseNotifier.notificationIdFor(key))
        assertTrue(id in 10_000 until 10_000 + 1_000_000)
    }

    @Test
    fun `notificationIdFor separates keys that collided in the old 10k bucket`() {
        // Both keys hash to the same floorMod-10000 bucket (9585): under the
        // previous scheme both episodes posted to notification id 19585 and
        // the second silently replaced the first in the shade.
        assertNotEquals(
            EpisodeReleaseNotifier.notificationIdFor("tt0000069:S1E1"),
            EpisodeReleaseNotifier.notificationIdFor("tt0000520:S1E1"),
        )
    }

    // ---- EpisodeReleaseNotifier.keysToMarkNotified ----

    @Test
    fun `keysToMarkNotified keeps posted first then already notified`() {
        assertEquals(
            listOf("new1", "new2", "old1"),
            EpisodeReleaseNotifier.keysToMarkNotified(
                postedKeys = listOf("new1", "new2"),
                alreadyNotified = listOf("old1", "new1"),
            ),
        )
    }

    @Test
    fun `keysToMarkNotified never marks unposted overflow and respects the cap`() {
        // Overflow episodes (due but beyond the posting cap) are absent by
        // construction: only posted keys are passed in.
        val marked = EpisodeReleaseNotifier.keysToMarkNotified(
            postedKeys = listOf("p1"),
            alreadyNotified = listOf("o1", "o2", "o3"),
            cap = 3,
        )
        assertEquals(listOf("p1", "o1", "o2"), marked)
        assertEquals(
            emptyList<String>(),
            EpisodeReleaseNotifier.keysToMarkNotified(listOf("p1"), listOf("o1"), cap = 0),
        )
        // A negative cap clamps to zero rather than throwing from take().
        assertEquals(
            emptyList<String>(),
            EpisodeReleaseNotifier.keysToMarkNotified(listOf("p1"), listOf("o1"), cap = -1),
        )
    }
}
