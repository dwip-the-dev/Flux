package com.dwip.flux

import com.dwip.flux.data.FileLink
import com.dwip.flux.data.HistoryEntry
import com.dwip.flux.data.MediaItem
import com.dwip.flux.data.MediaKind
import com.dwip.flux.data.SourceId
import com.dwip.flux.data.WatchedMediaRecord
import com.dwip.flux.ui.CatalogRow
import com.dwip.flux.ui.ExternalEmbedPolicy
import com.dwip.flux.ui.LibraryWritePolicy
import com.dwip.flux.ui.SimilarPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FluxViewModelRacePolicyTest {

    private fun item(
        id: String,
        title: String = id,
        kind: MediaKind = MediaKind.MOVIE,
        genres: List<String> = emptyList(),
        imdbId: String? = null,
    ): MediaItem = MediaItem(
        id = id,
        title = title,
        poster = null,
        source = SourceId.CINEMETA,
        kind = kind,
        genres = genres,
        imdbId = imdbId,
    )

    // -- LibraryWritePolicy.shouldPersist ---------------------------------

    @Test
    fun `persist guard rejects stale profile generation`() {
        assertFalse(
            LibraryWritePolicy.shouldPersist(
                capturedGen = 1, currentGen = 2, capturedSeq = 5, lastPersistedSeq = 0,
            ),
        )
    }

    @Test
    fun `persist guard rejects seq older than last persisted but accepts equal and newer`() {
        assertFalse(
            LibraryWritePolicy.shouldPersist(
                capturedGen = 2, currentGen = 2, capturedSeq = 3, lastPersistedSeq = 4,
            ),
        )
        assertTrue(
            LibraryWritePolicy.shouldPersist(
                capturedGen = 2, currentGen = 2, capturedSeq = 4, lastPersistedSeq = 4,
            ),
        )
        assertTrue(
            LibraryWritePolicy.shouldPersist(
                capturedGen = 2, currentGen = 2, capturedSeq = 9, lastPersistedSeq = 4,
            ),
        )
    }

    // -- LibraryWritePolicy candidates (mirror the Prefs RMW semantics) ----

    @Test
    fun `watchlist toggle adds at front then removes by id`() {
        val a = item("a")
        val b = item("b")
        val added = LibraryWritePolicy.watchlistToggled(listOf(b), a)
        assertEquals(listOf("a", "b"), added.map { it.id })

        val removed = LibraryWritePolicy.watchlistToggled(added, a)
        assertEquals(listOf("b"), removed.map { it.id })
        // Double toggle returns to the start (rapid double-tap parity).
        assertEquals(
            listOf("b"),
            LibraryWritePolicy.watchlistToggled(
                LibraryWritePolicy.watchlistToggled(listOf(b), a),
                a,
            ).map { it.id },
        )
    }

    @Test
    fun `watchlist toggle caps at 100`() {
        val full = (1..100).map { item("id$it") }
        val toggled = LibraryWritePolicy.watchlistToggled(full, item("new"))
        assertEquals(100, toggled.size)
        assertEquals("new", toggled.first().id)
        assertEquals("id99", toggled.last().id)
    }

    @Test
    fun `ratings update clamps and removes at zero without mutating input`() {
        val start = mapOf("tt1" to 4)
        assertEquals(mapOf("tt1" to 4, "tt2" to 10), LibraryWritePolicy.ratingsUpdated(start, "tt2", 99))
        assertEquals(emptyMap<String, Int>(), LibraryWritePolicy.ratingsUpdated(start, "tt1", 0))
        assertEquals(mapOf("tt1" to 4), start)
    }

    @Test
    fun `episode watched update drops emptied series and copies sets`() {
        val start = mapOf("tt1" to setOf("S01E01"))
        val added = LibraryWritePolicy.episodeWatchedUpdated(start, "tt1", "S01E02", true)
        assertEquals(setOf("S01E01", "S01E02"), added["tt1"])
        assertEquals(setOf("S01E01"), start["tt1"])

        val removed = LibraryWritePolicy.episodeWatchedUpdated(added, "tt1", "S01E01", false)
        assertEquals(setOf("S01E02"), removed["tt1"])
        assertTrue(LibraryWritePolicy.episodeWatchedUpdated(removed, "tt1", "S01E02", false).isEmpty())
    }

    @Test
    fun `watched id update mirrors setWatchedId`() {
        assertEquals(setOf("a"), LibraryWritePolicy.watchedIdUpdated(emptySet(), "a", true))
        assertEquals(emptySet<String>(), LibraryWritePolicy.watchedIdUpdated(setOf("a"), "a", false))
    }

    private fun historyEntry(id: String): HistoryEntry =
        HistoryEntry(item = item(id), positionMs = 1L, durationMs = 100L, updatedAt = 1L)

    @Test
    fun `history saved replaces same item at front and caps at 50`() {
        val start = listOf(historyEntry("a"), historyEntry("b"))
        val saved = LibraryWritePolicy.historySaved(start, historyEntry("b"))
        assertEquals(listOf("b", "a"), saved.map { it.item.id })

        val full = (1..50).map { historyEntry("id$it") }
        val capped = LibraryWritePolicy.historySaved(full, historyEntry("new"))
        assertEquals(50, capped.size)
        assertEquals("new", capped.first().item.id)
        assertEquals("id49", capped.last().item.id)
    }

    private fun record(id: String, imdbId: String? = null, atMs: Long): WatchedMediaRecord =
        WatchedMediaRecord(item = item(id, imdbId = imdbId), lastWatchedAtMs = atMs)

    @Test
    fun `records upsert dedupes by imdb key and sorts newest first`() {
        val start = listOf(record("old", imdbId = "tt1", atMs = 100L))
        val upserted = LibraryWritePolicy.recordsUpserted(
            start,
            record("renamed", imdbId = "tt1", atMs = 300L),
        )
        assertEquals(listOf("renamed"), upserted.map { it.item.id })

        val sorted = LibraryWritePolicy.recordsUpserted(
            listOf(record("a", atMs = 100L), record("c", atMs = 300L)),
            record("b", atMs = 200L),
        )
        assertEquals(listOf("c", "b", "a"), sorted.map { it.item.id })
    }

    @Test
    fun `records removed matches by id or imdbId`() {
        val start = listOf(record("a", imdbId = "tt1", atMs = 1L), record("b", atMs = 2L))
        assertEquals(listOf("b"), LibraryWritePolicy.recordsRemoved(start, "tt1").map { it.item.id })
        assertEquals(listOf("b"), LibraryWritePolicy.recordsRemoved(start, "a").map { it.item.id })
        assertEquals(2, LibraryWritePolicy.recordsRemoved(start, "missing").size)
    }

    @Test
    fun `records upsert caps at 500`() {
        val many = (1..500).map { record("id$it", atMs = it.toLong()) }
        val upserted = LibraryWritePolicy.recordsUpserted(many, record("new", atMs = 999L))
        assertEquals(500, upserted.size)
        assertEquals("new", upserted.first().item.id)
    }

    // -- ExternalEmbedPolicy -----------------------------------------------

    @Test
    fun `https embed link is openable external and displayable`() {
        val embed = FileLink(
            label = "VidSrc",
            url = "https://player.example/embed/movie/123",
            host = "player.example",
            sourceLabel = "Cinextma",
            externalUrl = "https://player.example/embed/movie/123",
        )
        assertTrue(embed.isExternalOnly)
        assertTrue(ExternalEmbedPolicy.isOpenableExternal(embed))
        assertEquals(
            "https://player.example/embed/movie/123",
            ExternalEmbedPolicy.openableExternalUrl(embed),
        )
        assertTrue(ExternalEmbedPolicy.shouldDisplay(embed))
    }

    @Test
    fun `non-http external target is not openable and not displayable`() {
        val weird = FileLink(
            label = "Weird",
            url = "ftp://example.invalid/x",
            externalUrl = "ftp://example.invalid/x",
        )
        assertTrue(weird.isExternalOnly)
        assertFalse(ExternalEmbedPolicy.isOpenableExternal(weird))
        assertNull(ExternalEmbedPolicy.openableExternalUrl(weird))
        assertFalse(ExternalEmbedPolicy.shouldDisplay(weird))
    }

    @Test
    fun `direct playable file is displayable but not external`() {
        val mp4 = FileLink(label = "f", url = "https://cdn.example/movie.mp4")
        assertFalse(ExternalEmbedPolicy.isOpenableExternal(mp4))
        assertTrue(ExternalEmbedPolicy.shouldDisplay(mp4))
    }

    @Test
    fun `torrent with externalUrl set is not external-only`() {
        val torrent = FileLink(
            label = "t",
            url = "magnet:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567",
            infoHash = "0123456789abcdef0123456789abcdef01234567",
            externalUrl = "https://example.invalid/page",
        )
        assertFalse(torrent.isExternalOnly)
        assertFalse(ExternalEmbedPolicy.isOpenableExternal(torrent))
        assertTrue(ExternalEmbedPolicy.shouldDisplay(torrent))
    }

    // -- SimilarPolicy ------------------------------------------------------

    @Test
    fun `similar ranking prefers same kind and genre overlap, excludes self`() {
        val current = item(
            "tt-current",
            title = "Current",
            kind = MediaKind.MOVIE,
            genres = listOf("Drama", "Action"),
            imdbId = "tt-current",
        )
        val rows = listOf(
            CatalogRow(
                id = "r1",
                title = "R1",
                subtitle = "",
                items = listOf(
                    item("same-title", title = "current", kind = MediaKind.MOVIE, genres = listOf("Drama")),
                    item("tt-current", title = "Other", kind = MediaKind.MOVIE),
                    item("drama2", title = "Drama Two", kind = MediaKind.MOVIE, genres = listOf("Drama", "Action")),
                    item("comedy", title = "Comedy", kind = MediaKind.MOVIE, genres = listOf("Comedy")),
                    item("show-drama", title = "Show Drama", kind = MediaKind.SERIES, genres = listOf("Drama", "Action")),
                ),
            ),
        )
        val ranked = SimilarPolicy.rank(rows, current)
        assertEquals(listOf("drama2", "comedy"), ranked.map { it.id })
    }

    @Test
    fun `similar ranking dedupes by imdbId and genre-less current returns same kind only`() {
        val current = item("cur", title = "Cur", kind = MediaKind.SERIES)
        val rows = listOf(
            CatalogRow(
                id = "r1",
                title = "R1",
                subtitle = "",
                items = listOf(
                    item("x1", title = "X", kind = MediaKind.SERIES, imdbId = "tt9"),
                    item("x2", title = "X Again", kind = MediaKind.SERIES, imdbId = "tt9"),
                    item("y1", title = "Y", kind = MediaKind.MOVIE),
                ),
            ),
        )
        val ranked = SimilarPolicy.rank(rows, current)
        // No genres on current: same-kind items only (deduped by imdbId).
        assertEquals(listOf("x1"), ranked.map { it.id })
    }
}
