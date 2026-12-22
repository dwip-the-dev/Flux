package com.dwip.flux

import com.dwip.flux.data.FavoritePin
import com.dwip.flux.data.FavoritePinPolicy
import com.dwip.flux.data.FavoritePinType
import com.dwip.flux.data.HistoryEntry
import com.dwip.flux.data.MediaItem
import com.dwip.flux.data.MediaKind
import com.dwip.flux.data.ProfilePinHashing
import com.dwip.flux.data.SourceId
import com.dwip.flux.ui.AutoplayNextEpisodePolicy
import com.dwip.flux.ui.ContinueWatchingPolicy
import com.dwip.flux.ui.PinAttemptState
import com.dwip.flux.ui.ProfilePinLockoutPolicy
import com.dwip.flux.ui.Top10Policy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProfilePinLockoutPolicyTest {

    private fun failTimes(state: PinAttemptState, times: Int, startMs: Long): PinAttemptState {
        var current = state
        repeat(times) { i -> current = ProfilePinLockoutPolicy.recordFailure(current, startMs + i) }
        return current
    }

    @Test
    fun `four failures do not lock and leave one attempt`() {
        val state = failTimes(PinAttemptState(), 4, 10_000L)
        assertFalse(ProfilePinLockoutPolicy.isLocked(state, 20_000L))
        assertEquals(1, ProfilePinLockoutPolicy.attemptsLeft(state))
        assertEquals(0L, ProfilePinLockoutPolicy.remainingMs(state, 20_000L))
    }

    @Test
    fun `fifth failure locks for 30 seconds`() {
        val lockAt = 10_000L
        val state = failTimes(PinAttemptState(), 5, lockAt - 4)
        assertTrue(ProfilePinLockoutPolicy.isLocked(state, lockAt))
        assertTrue(ProfilePinLockoutPolicy.isLocked(state, lockAt + 29_999L))
        assertEquals(30_000L, ProfilePinLockoutPolicy.remainingMs(state, lockAt))
        assertEquals(1L, ProfilePinLockoutPolicy.remainingMs(state, lockAt + 29_999L))
    }

    @Test
    fun `lockout expires exactly at lockedUntil and counter has reset`() {
        val lockAt = 10_000L
        val state = failTimes(PinAttemptState(), 5, lockAt - 4)
        val expiry = lockAt + ProfilePinLockoutPolicy.LOCKOUT_MS
        assertFalse(ProfilePinLockoutPolicy.isLocked(state, expiry))
        assertEquals(0L, ProfilePinLockoutPolicy.remainingMs(state, expiry))
        assertEquals(ProfilePinLockoutPolicy.MAX_FAILURES, ProfilePinLockoutPolicy.attemptsLeft(state))
    }

    @Test
    fun `failures while locked do not extend the lockout`() {
        val lockAt = 10_000L
        val locked = failTimes(PinAttemptState(), 5, lockAt - 4)
        val duringLock = ProfilePinLockoutPolicy.recordFailure(locked, lockAt + 10_000L)
        assertEquals(locked, duringLock)
        assertEquals(20_000L, ProfilePinLockoutPolicy.remainingMs(duringLock, lockAt + 10_000L))
    }

    @Test
    fun `success clears failures and lockout`() {
        val locked = failTimes(PinAttemptState(), 5, 10_000L)
        val cleared = ProfilePinLockoutPolicy.recordSuccess()
        assertFalse(ProfilePinLockoutPolicy.isLocked(cleared, 11_000L))
        assertEquals(ProfilePinLockoutPolicy.MAX_FAILURES, ProfilePinLockoutPolicy.attemptsLeft(cleared))
        assertNotEquals(cleared, locked)
    }
}

class ProfilePinHashingTest {

    @Test
    fun `valid pin format is four to eight digits trimmed`() {
        assertTrue(ProfilePinHashing.isValidPinFormat("1234"))
        assertTrue(ProfilePinHashing.isValidPinFormat("12345678"))
        assertTrue(ProfilePinHashing.isValidPinFormat(" 1234 "))
        assertFalse(ProfilePinHashing.isValidPinFormat("123"))
        assertFalse(ProfilePinHashing.isValidPinFormat("123456789"))
        assertFalse(ProfilePinHashing.isValidPinFormat("12a4"))
        assertFalse(ProfilePinHashing.isValidPinFormat("12 34"))
        assertFalse(ProfilePinHashing.isValidPinFormat(""))
        assertFalse(ProfilePinHashing.isValidPinFormat(null))
    }

    @Test
    fun `hash is deterministic per salt and differs across salts`() {
        val saltA = "00".repeat(16)
        val saltB = "11".repeat(16)
        val hashA = ProfilePinHashing.hashPinHex("1234", saltA)
        assertEquals(hashA, ProfilePinHashing.hashPinHex("1234", saltA))
        assertEquals(64, hashA.length)
        assertNotEquals(hashA, ProfilePinHashing.hashPinHex("1234", saltB))
        assertNotEquals(hashA, ProfilePinHashing.hashPinHex("1235", saltA))
        // Trimming is consistent: surrounding whitespace does not change the verifier.
        assertEquals(hashA, ProfilePinHashing.hashPinHex(" 1234 ", saltA))
    }

    @Test
    fun `verify accepts only the correct pin`() {
        val salt = ProfilePinHashing.newSaltHex()
        val expected = ProfilePinHashing.hashPinHex("9876", salt)
        assertTrue(ProfilePinHashing.verifyPin("9876", salt, expected))
        assertTrue(ProfilePinHashing.verifyPin(" 9876 ", salt, expected.uppercase()))
        assertFalse(ProfilePinHashing.verifyPin("9875", salt, expected))
        assertFalse(ProfilePinHashing.verifyPin("", salt, expected))
        assertFalse(ProfilePinHashing.verifyPin("9876", salt, ""))
        assertFalse(ProfilePinHashing.verifyPin("9876", salt, "not-hex"))
    }

    @Test
    fun `new salts are 16-byte hex and unique in practice`() {
        val first = ProfilePinHashing.newSaltHex()
        val second = ProfilePinHashing.newSaltHex()
        assertEquals(32, first.length)
        assertTrue(first.all { it in '0'..'9' || it in 'a'..'f' })
        assertNotEquals(first, second)
    }
}

class FavoritePinPolicyTest {

    private val itemPin = FavoritePin(FavoritePinType.ITEM, "tt123")
    private val personPin = FavoritePin(FavoritePinType.PERSON, "Bram")
    private val queryPin = FavoritePin(FavoritePinType.QUERY, "dune")

    @Test
    fun `toggle adds newest first and removes when present`() {
        val afterFirst = FavoritePinPolicy.toggled(emptyList(), itemPin)
        assertEquals(listOf(itemPin), afterFirst)

        val afterSecond = FavoritePinPolicy.toggled(afterFirst, personPin)
        assertEquals(listOf(personPin, itemPin), afterSecond)

        val afterRemove = FavoritePinPolicy.toggled(afterSecond, itemPin)
        assertEquals(listOf(personPin), afterRemove)
    }

    @Test
    fun `toggle normalizes whitespace and blank pins are a no-op`() {
        val padded = FavoritePin(FavoritePinType.ITEM, "  tt123  ")
        assertEquals(listOf(itemPin), FavoritePinPolicy.toggled(emptyList(), padded))

        val pins = listOf(itemPin)
        assertEquals(pins, FavoritePinPolicy.toggled(pins, FavoritePin(FavoritePinType.ITEM, "   ")))
        assertFalse(FavoritePinPolicy.contains(pins, FavoritePin(FavoritePinType.ITEM, "  ")))
        assertTrue(FavoritePinPolicy.contains(pins, padded))
        assertFalse(FavoritePinPolicy.contains(pins, queryPin))
    }

    @Test
    fun `toggle caps at MAX_PINS keeping newest`() {
        val full = (0 until FavoritePinPolicy.MAX_PINS).map {
            FavoritePin(FavoritePinType.ITEM, "tt$it")
        }
        val next = FavoritePinPolicy.toggled(full, FavoritePin(FavoritePinType.QUERY, "new"))
        assertEquals(FavoritePinPolicy.MAX_PINS, next.size)
        assertEquals(FavoritePin(FavoritePinType.QUERY, "new"), next.first())
    }

    @Test
    fun `pin factories pick keys and reject blanks`() {
        val item = MediaItem(
            id = "tmdb:42",
            title = "Film",
            poster = null,
            source = SourceId.TMDB,
            imdbId = "tt999",
        )
        assertEquals(FavoritePin(FavoritePinType.ITEM, "tt999"), FavoritePinPolicy.itemPin(item))
        val noImdb = item.copy(imdbId = null)
        assertEquals(FavoritePin(FavoritePinType.ITEM, "tmdb:42"), FavoritePinPolicy.itemPin(noImdb))
        assertNull(FavoritePinPolicy.personPin("  "))
        assertEquals(personPin, FavoritePinPolicy.personPin(" Bram "))
        assertEquals(queryPin, FavoritePinPolicy.queryPin(" dune "))
    }

    @Test
    fun `favorite pins survive a JSON round trip`() {
        val pins = listOf(queryPin, personPin, itemPin)
        assertEquals(pins, FavoritePin.listFromJson(FavoritePin.listToJson(pins)))
        assertEquals(emptyList<FavoritePin>(), FavoritePin.listFromJson(null))
        assertEquals(emptyList<FavoritePin>(), FavoritePin.listFromJson("not json"))
        assertEquals(emptyList<FavoritePin>(), FavoritePin.listFromJson("""[{"type":"NOPE","value":"x"}]"""))
    }
}

class AutoplayNextEpisodePolicyTest {

    @Test
    fun `autoplay off always falls back to manual selection even when prefetched`() {
        assertEquals(
            AutoplayNextEpisodePolicy.Action.OPEN_MANUAL_SELECTION,
            AutoplayNextEpisodePolicy.decide(autoPlayEnabled = false, hasPrefetchedOptions = true),
        )
        assertEquals(
            AutoplayNextEpisodePolicy.Action.OPEN_MANUAL_SELECTION,
            AutoplayNextEpisodePolicy.decide(autoPlayEnabled = false, hasPrefetchedOptions = false),
        )
    }

    @Test
    fun `autoplay on launches directly only with prefetched options`() {
        assertEquals(
            AutoplayNextEpisodePolicy.Action.PLAY_PREFETCHED,
            AutoplayNextEpisodePolicy.decide(autoPlayEnabled = true, hasPrefetchedOptions = true),
        )
        assertEquals(
            AutoplayNextEpisodePolicy.Action.OPEN_MANUAL_SELECTION,
            AutoplayNextEpisodePolicy.decide(autoPlayEnabled = true, hasPrefetchedOptions = false),
        )
    }
}

class Top10PolicyTest {

    private fun item(id: String, kind: MediaKind, imdbId: String? = null) = MediaItem(
        id = id,
        title = id,
        poster = null,
        source = SourceId.TMDB,
        kind = kind,
        imdbId = imdbId,
    )

    @Test
    fun `movies and shows split by kind, unknown excluded, order preserved`() {
        val items = listOf(
            item("s1", MediaKind.SERIES),
            item("m1", MediaKind.MOVIE),
            item("u1", MediaKind.UNKNOWN),
            item("m2", MediaKind.MOVIE),
            item("s2", MediaKind.SERIES),
        )
        assertEquals(listOf("m1", "m2"), Top10Policy.movies(items).map { it.id })
        assertEquals(listOf("s1", "s2"), Top10Policy.shows(items).map { it.id })
    }

    @Test
    fun `lists are capped at ten and deduped by imdb key`() {
        val movies = (0..11).map { item("m$it", MediaKind.MOVIE) }
        assertEquals(10, Top10Policy.movies(movies).size)
        assertEquals("m0", Top10Policy.movies(movies).first().id)
        assertEquals("m9", Top10Policy.movies(movies).last().id)

        val dupes = listOf(
            item("a", MediaKind.MOVIE, imdbId = "tt1"),
            item("b", MediaKind.MOVIE, imdbId = "tt1"),
            item("c", MediaKind.MOVIE, imdbId = "tt2"),
        )
        assertEquals(listOf("a", "c"), Top10Policy.movies(dupes).map { it.id })
        assertEquals(emptyList<MediaItem>(), Top10Policy.movies(dupes, limit = 0))
    }
}

class ContinueWatchingPolicyTest {

    private fun entry(id: String, imdbId: String? = null) = HistoryEntry(
        item = MediaItem(
            id = id,
            title = id,
            poster = null,
            source = SourceId.ADDON,
            imdbId = imdbId,
        ),
        positionMs = 60_000L,
        durationMs = 600_000L,
        updatedAt = 1L,
    )

    @Test
    fun `visible drops dismissed keys by imdb and keeps order`() {
        val entries = listOf(entry("a", "tt1"), entry("b", "tt2"), entry("c", "tt3"))
        val visible = ContinueWatchingPolicy.visible(entries, setOf("tt2"))
        assertEquals(listOf("a", "c"), visible.map { it.item.id })
    }

    @Test
    fun `dismissed matches every id shape of the same item`() {
        val item = MediaItem(
            id = "tmdb:603", title = "The Matrix", poster = null,
            source = SourceId.ADDON, imdbId = "tt0133093",
        )
        assertTrue(ContinueWatchingPolicy.isDismissed(item, setOf("tt0133093")))
        assertTrue(ContinueWatchingPolicy.isDismissed(item, setOf("tmdb:603")))
        assertFalse(ContinueWatchingPolicy.isDismissed(item, setOf("603")))
        assertFalse(ContinueWatchingPolicy.isDismissed(item, setOf("tt9999999")))
    }

    @Test
    fun `key falls back to id when imdb is blank and blank dismissals are ignored`() {
        val entries = listOf(entry("a", "  "), entry("b", "tt2"))
        assertEquals("a", ContinueWatchingPolicy.keyFor(entries[0]))
        assertEquals("tt2", ContinueWatchingPolicy.keyFor(entries[1]))
        assertEquals(entries, ContinueWatchingPolicy.visible(entries, setOf("", "   ")))
        assertEquals(
            listOf("b"),
            ContinueWatchingPolicy.visible(entries, setOf(" a ")).map { it.item.id },
        )
    }
}
