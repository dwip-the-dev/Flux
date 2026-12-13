package com.dwip.flux

import com.dwip.flux.data.HistoryEntry
import com.dwip.flux.data.MediaItem
import com.dwip.flux.data.MediaKind
import com.dwip.flux.data.PersistedStreamRef
import com.dwip.flux.data.SourceId
import com.dwip.flux.data.WatchedMediaRecord
import com.dwip.flux.ui.LibraryMergePolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Guards Trakt/Simkl sync merging: a remote snapshot must never wholesale
 * replace local state — newer local entries win, local-only entries survive,
 * the persisted last-played stream is carried over, and sets union.
 */
class LibraryMergePolicyTest {

    private fun item(id: String, imdbId: String? = null, kind: MediaKind = MediaKind.MOVIE) = MediaItem(
        id = id, title = "T$id", poster = null, source = SourceId.TMDB, imdbId = imdbId, kind = kind,
    )

    private fun entry(
        item: MediaItem,
        updatedAt: Long,
        positionMs: Long = 0L,
        season: Int? = null,
        episode: Int? = null,
        lastStream: PersistedStreamRef? = null,
    ) = HistoryEntry(
        item = item, positionMs = positionMs, durationMs = 3_600_000L, updatedAt = updatedAt,
        season = season, episode = episode, lastStream = lastStream,
    )

    private val ref = PersistedStreamRef(url = "https://cdn.test/last.m3u8")

    @Test
    fun `newer local entry wins and keeps its stream`() {
        val local = entry(item("1"), updatedAt = 200L, positionMs = 500L, lastStream = ref)
        val remote = entry(item("1"), updatedAt = 100L, positionMs = 900L)
        val merged = LibraryMergePolicy.mergeHistory(listOf(local), listOf(remote))
        assertEquals(1, merged.size)
        assertEquals(500L, merged[0].positionMs)
        assertEquals(ref, merged[0].lastStream)
    }

    @Test
    fun `newer remote entry wins position but inherits local stream`() {
        val local = entry(item("1"), updatedAt = 100L, positionMs = 500L, lastStream = ref)
        val remote = entry(item("1"), updatedAt = 200L, positionMs = 900L)
        val merged = LibraryMergePolicy.mergeHistory(listOf(local), listOf(remote))
        assertEquals(900L, merged[0].positionMs)
        assertEquals(ref, merged[0].lastStream)
    }

    @Test
    fun `local-only and remote-only entries both survive`() {
        val local = entry(item("1"), updatedAt = 100L)
        val remote = entry(item("2"), updatedAt = 100L)
        val merged = LibraryMergePolicy.mergeHistory(listOf(local), listOf(remote))
        assertEquals(setOf("1", "2"), merged.map { it.item.id }.toSet())
    }

    @Test
    fun `episodes are keyed separately`() {
        val local = entry(item("1", kind = MediaKind.SERIES), updatedAt = 100L, season = 1, episode = 2, lastStream = ref)
        val remote = entry(item("1", kind = MediaKind.SERIES), updatedAt = 200L, season = 1, episode = 3)
        val merged = LibraryMergePolicy.mergeHistory(listOf(local), listOf(remote))
        assertEquals(2, merged.size)
    }

    @Test
    fun `watched sets union and ratings prefer local`() {
        assertEquals(setOf("a", "b", "c"), LibraryMergePolicy.unionIds(setOf("a", "b"), setOf("b", "c")))
        val eps = LibraryMergePolicy.unionEpisodes(
            mapOf("s1" to setOf("1:1")),
            mapOf("s1" to setOf("1:2"), "s2" to setOf("2:1")),
        )
        assertEquals(setOf("1:1", "1:2"), eps["s1"])
        assertEquals(setOf("2:1"), eps["s2"])
        assertEquals(
            mapOf("a" to 5, "b" to 3),
            LibraryMergePolicy.mergeRatings(mapOf("a" to 5), mapOf("a" to 1, "b" to 3)),
        )
    }

    @Test
    fun `records merge by item keeping the newer`() {
        fun rec(id: String, at: Long) = WatchedMediaRecord(item = item(id), lastWatchedAtMs = at)
        val merged = LibraryMergePolicy.mergeRecords(
            listOf(rec("1", 100L), rec("2", 50L)),
            listOf(rec("1", 200L), rec("3", 10L)),
        )
        assertEquals(3, merged.size)
        assertEquals(200L, merged.first { it.item.id == "1" }.lastWatchedAtMs)
        assertTrue(merged.any { it.item.id == "2" })
    }
}
