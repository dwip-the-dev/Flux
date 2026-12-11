package com.dwip.flux

import com.dwip.flux.data.DownloadTask
import com.dwip.flux.data.FileLink
import com.dwip.flux.data.MediaItem
import com.dwip.flux.data.SourceId
import com.dwip.flux.data.SubtitleTrack
import com.dwip.flux.ui.DownloadQueueReorder
import com.dwip.flux.ui.PreferredSources
import com.dwip.flux.ui.StreamFetchGuard
import com.dwip.flux.ui.SubtitleLanguagePreference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamFetchGuardTest {

    @Test
    fun `matching seq and id is current`() {
        assertTrue(
            StreamFetchGuard.isCurrent(
                capturedSeq = 3,
                currentSeq = 3,
                capturedItemId = "tt1234567",
                currentItemId = "tt1234567",
            ),
        )
        assertTrue(
            StreamFetchGuard.isCurrent(
                capturedSeq = 0,
                currentSeq = 0,
                capturedItemId = "cinemeta:movie/1",
                currentItemId = "cinemeta:movie/1",
            ),
        )
    }

    @Test
    fun `seq mismatch is not current`() {
        // Newer fetch started (currentSeq advanced past the captured one).
        assertFalse(
            StreamFetchGuard.isCurrent(
                capturedSeq = 3,
                currentSeq = 4,
                capturedItemId = "tt1234567",
                currentItemId = "tt1234567",
            ),
        )
        // Older captured seq against a smaller current seq (e.g. after reset) also differs.
        assertFalse(
            StreamFetchGuard.isCurrent(
                capturedSeq = 4,
                currentSeq = 3,
                capturedItemId = "tt1234567",
                currentItemId = "tt1234567",
            ),
        )
    }

    @Test
    fun `id mismatch is not current`() {
        // Slow fetch for A completing after the user opened B.
        assertFalse(
            StreamFetchGuard.isCurrent(
                capturedSeq = 3,
                currentSeq = 3,
                capturedItemId = "tt1111111",
                currentItemId = "tt2222222",
            ),
        )
    }

    @Test
    fun `null or blank captured id is never current`() {
        assertFalse(
            StreamFetchGuard.isCurrent(
                capturedSeq = 3,
                currentSeq = 3,
                capturedItemId = null,
                currentItemId = "tt1234567",
            ),
        )
        assertFalse(
            StreamFetchGuard.isCurrent(
                capturedSeq = 3,
                currentSeq = 3,
                capturedItemId = "",
                currentItemId = "",
            ),
        )
        assertFalse(
            StreamFetchGuard.isCurrent(
                capturedSeq = 3,
                currentSeq = 3,
                capturedItemId = "   ",
                currentItemId = "   ",
            ),
        )
        // Even when both are null, a blank captured id must not match.
        assertFalse(
            StreamFetchGuard.isCurrent(
                capturedSeq = 3,
                currentSeq = 3,
                capturedItemId = null,
                currentItemId = null,
            ),
        )
    }

    @Test
    fun `null current id is not current`() {
        // Detail was closed / nothing on screen while the fetch was in flight.
        assertFalse(
            StreamFetchGuard.isCurrent(
                capturedSeq = 3,
                currentSeq = 3,
                capturedItemId = "tt1234567",
                currentItemId = null,
            ),
        )
        assertFalse(
            StreamFetchGuard.isCurrent(
                capturedSeq = 3,
                currentSeq = 3,
                capturedItemId = "tt1234567",
                currentItemId = "",
            ),
        )
    }

    // ---- episode identity (same series, different episode) ----

    @Test
    fun `parseEpisodeKey parses padded, spaced and titled labels`() {
        assertEquals(2 to 3, StreamFetchGuard.parseEpisodeKey("S02E03 · The Episode"))
        assertEquals(2 to 3, StreamFetchGuard.parseEpisodeKey("S2 E3"))
        assertEquals(10 to 12, StreamFetchGuard.parseEpisodeKey("s10e12"))
        assertNull(StreamFetchGuard.parseEpisodeKey(null))
        assertNull(StreamFetchGuard.parseEpisodeKey(""))
        assertNull(StreamFetchGuard.parseEpisodeKey("   "))
        assertNull(StreamFetchGuard.parseEpisodeKey("The Episode"))
        assertNull(StreamFetchGuard.parseEpisodeKey("S2"))
    }

    @Test
    fun `episodeMatches blocks a fetch for the previous episode`() {
        // Same series, next episode now current: the old fetch is stale
        // even though item id and seq-based checks alone would pass.
        assertFalse(
            StreamFetchGuard.episodeMatches(
                capturedSeason = 1,
                capturedEpisode = 2,
                currentLabel = "S1 E3",
            ),
        )
        // Same episode number in a different season is still a mismatch.
        assertFalse(
            StreamFetchGuard.episodeMatches(
                capturedSeason = 1,
                capturedEpisode = 2,
                currentLabel = "S02E02 · Finale",
            ),
        )
        assertTrue(
            StreamFetchGuard.episodeMatches(
                capturedSeason = 2,
                capturedEpisode = 3,
                currentLabel = "S02E03 · The Episode",
            ),
        )
        assertTrue(
            StreamFetchGuard.episodeMatches(
                capturedSeason = 2,
                capturedEpisode = 3,
                currentLabel = "S2 E3",
            ),
        )
    }

    @Test
    fun `episodeMatches ignores unspecified captures and blank current labels`() {
        // Movies / unspecified targets: nothing to mismatch against.
        assertTrue(StreamFetchGuard.episodeMatches(null, null, "S1 E9"))
        assertTrue(StreamFetchGuard.episodeMatches(1, null, "S1 E9"))
        assertTrue(StreamFetchGuard.episodeMatches(null, 2, "S1 E9"))
        // No episode switch recorded yet (blank current label).
        assertTrue(StreamFetchGuard.episodeMatches(1, 2, null))
        assertTrue(StreamFetchGuard.episodeMatches(1, 2, ""))
        assertTrue(StreamFetchGuard.episodeMatches(1, 2, "   "))
    }

    @Test
    fun `episodeLabelsMatch compares parsed pairs across formats`() {
        assertTrue(StreamFetchGuard.episodeLabelsMatch("S01E02 · Pilot", "S1 E2"))
        assertTrue(StreamFetchGuard.episodeLabelsMatch(null, null))
        assertFalse(StreamFetchGuard.episodeLabelsMatch("S01E02 · Pilot", "S1 E3"))
        assertFalse(StreamFetchGuard.episodeLabelsMatch("S1E2", "S2E2"))
        assertFalse(StreamFetchGuard.episodeLabelsMatch("S1E2", null))
        assertFalse(StreamFetchGuard.episodeLabelsMatch(null, "S1E2"))
        // Unparseable labels fall back to exact equality.
        assertTrue(StreamFetchGuard.episodeLabelsMatch("Special", "Special"))
        assertFalse(StreamFetchGuard.episodeLabelsMatch("Special", "Other"))
        // The two writer formats used in the app must agree (resume lookup):
        // next-episode paths write "S2 E3", detail paths "S02E03 · Title".
        assertTrue(StreamFetchGuard.episodeLabelsMatch("S2 E3", "S02E03 · The Episode"))
    }

    // ---- preferred-source boost ----

    private fun file(label: String, sourceLabel: String = "", host: String = ""): FileLink =
        FileLink(label = label, url = "https://example.com/$label", sourceLabel = sourceLabel, host = host)

    @Test
    fun `boost with no preferred sources leaves order untouched`() {
        val files = listOf(file("a", "Torrentio"), file("b", "HDHub4u"))
        assertSame(files, PreferredSources.boost(files, emptyList()))
        assertSame(files, PreferredSources.boost(files, listOf("  ", "")))
        assertEquals(files, PreferredSources.boost(files, listOf("NoSuchSource")))
        assertEquals(files, PreferredSources.boost(listOf(file("only", "HDHub4u")), listOf("HDHub4u")))
    }

    @Test
    fun `boost stable-partitions preferred sources first preserving sorted order`() {
        val files = listOf(
            file("a", "Torrentio"),
            file("b", "HDHub4u"),
            file("c", "4KHDHub"),
            file("d", "HDHub4u"),
            file("e", "Knaben"),
        )
        val boosted = PreferredSources.boost(files, listOf("HDHub4u"))
        assertEquals(listOf("b", "d", "a", "c", "e"), boosted.map { it.label })
    }

    @Test
    fun `boost matches merged labels per segment case-insensitively without substring bleed`() {
        val merged = file("m", "HDHub4u · Torrentio")
        val fourK = file("k", "4KHDHub")
        val files = listOf(fourK, merged)
        // Segment match: a deduped file carrying HDHub4u among several labels boosts...
        assertEquals(listOf("m", "k"), PreferredSources.boost(files, listOf("hdhub4u")).map { it.label })
        assertEquals(listOf("m", "k"), PreferredSources.boost(files, listOf("TORRENTIO")).map { it.label })
        // ...but exact matching only: preferring HDHub4u must not boost 4KHDHub.
        assertFalse(PreferredSources.isPreferred(fourK, PreferredSources.normalize(listOf("HDHub4u"))))
        assertTrue(PreferredSources.isPreferred(merged, PreferredSources.normalize(listOf("Torrentio"))))
        // Host is the fallback label carrier when sourceLabel is blank.
        val hostOnly = file("h", sourceLabel = "", host = "HDHub4u")
        assertTrue(PreferredSources.isPreferred(hostOnly, PreferredSources.normalize(listOf("hdhub4u"))))
    }

    // ---- preferred subtitle language ----

    private fun sub(lang: String, n: Int): SubtitleTrack =
        SubtitleTrack(url = "https://subs.example.com/$n", lang = lang)

    @Test
    fun `subtitle canonicalization unifies 639-1, 639-2, regional and full names`() {
        assertEquals("en", SubtitleLanguagePreference.canonical("en"))
        assertEquals("en", SubtitleLanguagePreference.canonical("ENG"))
        assertEquals("en", SubtitleLanguagePreference.canonical("en-US"))
        assertEquals("en", SubtitleLanguagePreference.canonical("English"))
        assertEquals("pt", SubtitleLanguagePreference.canonical("pt-BR"))
        assertEquals("fr", SubtitleLanguagePreference.canonical("fre"))
        assertEquals("de", SubtitleLanguagePreference.canonical("ger"))
        assertTrue(SubtitleLanguagePreference.matches("eng", "en"))
        assertTrue(SubtitleLanguagePreference.matches("en", "eng"))
        assertFalse(SubtitleLanguagePreference.matches("es", "en"))
        assertFalse(SubtitleLanguagePreference.matches("", "en"))
        assertFalse(SubtitleLanguagePreference.matches("en", ""))
        assertFalse(SubtitleLanguagePreference.matches("en", null))
    }

    @Test
    fun `orderByPreferred stable-partitions matching languages first`() {
        val subs = listOf(sub("spa", 1), sub("eng", 2), sub("fra", 3), sub("en-US", 4), sub("hin", 5))
        val ordered = SubtitleLanguagePreference.orderByPreferred(subs, "en")
        assertEquals(listOf(2, 4, 1, 3, 5), ordered.map { it.url.substringAfterLast('/').toInt() })
        // No match at all: order untouched.
        assertEquals(subs, SubtitleLanguagePreference.orderByPreferred(subs, "ja"))
        // Blank preferred: order untouched.
        assertEquals(subs, SubtitleLanguagePreference.orderByPreferred(subs, ""))
        // Single-element input returned as-is.
        val single = listOf(sub("spa", 9))
        assertSame(single, SubtitleLanguagePreference.orderByPreferred(single, "en"))
    }

    // ---- download queue reorder ----

    private fun task(id: String): DownloadTask = DownloadTask(
        id = id,
        item = MediaItem(id = "tt-$id", title = "Title $id", poster = null, source = SourceId.CINEMETA),
        fileLabel = "file-$id",
        sourceLabel = "HDHub4u",
        url = "https://example.com/$id",
    )

    @Test
    fun `reorder moves a task down and up`() {
        val tasks = listOf(task("a"), task("b"), task("c"), task("d"))
        assertEquals(listOf("b", "c", "a", "d"), DownloadQueueReorder.reorder(tasks, "a", 2).map { it.id })
        assertEquals(listOf("a", "d", "b", "c"), DownloadQueueReorder.reorder(tasks, "d", 1).map { it.id })
        assertEquals(listOf("d", "a", "b", "c"), DownloadQueueReorder.reorder(tasks, "d", 0).map { it.id })
    }

    @Test
    fun `reorder clamps the target index and ignores unknown or same-index moves`() {
        val tasks = listOf(task("a"), task("b"), task("c"))
        assertEquals(listOf("b", "c", "a"), DownloadQueueReorder.reorder(tasks, "a", 99).map { it.id })
        assertEquals(listOf("c", "a", "b"), DownloadQueueReorder.reorder(tasks, "c", -5).map { it.id })
        assertSame(tasks, DownloadQueueReorder.reorder(tasks, "b", 1))
        assertSame(tasks, DownloadQueueReorder.reorder(tasks, "missing", 0))
        val single = listOf(task("only"))
        assertSame(single, DownloadQueueReorder.reorder(single, "only", 0))
    }
}
