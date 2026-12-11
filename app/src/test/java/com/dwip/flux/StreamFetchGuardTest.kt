package com.dwip.flux

import com.dwip.flux.data.DownloadTask
import com.dwip.flux.data.EpisodeReleaseNotifier
import com.dwip.flux.data.FileLink
import com.dwip.flux.data.MediaItem
import com.dwip.flux.data.MediaKind
import com.dwip.flux.data.SourceId
import com.dwip.flux.data.SubtitleTrack
import com.dwip.flux.ui.DownloadQueueReorder
import com.dwip.flux.ui.PastedStream
import com.dwip.flux.ui.PreferredSources
import com.dwip.flux.ui.SeriesSubscriptions
import com.dwip.flux.ui.StreamFetchGuard
import com.dwip.flux.ui.StreamFilterRules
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
        val single = listOf(file("only", "HDHub4u"))
        assertEquals(single, PreferredSources.boost(single, listOf("HDHub4u")))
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

    // ---- stream filter rules (Stremio-style include/exclude) ----

    private fun streamFile(
        label: String,
        quality: String? = null,
        sourceLabel: String = "",
        host: String = "",
    ): FileLink = FileLink(
        label = label,
        url = "https://example.com/$label",
        quality = quality,
        sourceLabel = sourceLabel,
        host = host,
    )

    @Test
    fun `parseTerms splits on commas, trims, lowercases and drops blanks`() {
        assertEquals(
            listOf("1080p", "web-dl", "hevc"),
            StreamFilterRules.parseTerms(" 1080p, WEB-DL,, hevc ,"),
        )
        assertEquals(listOf("1080p", "hdr"), StreamFilterRules.parseTerms("1080p;HDR"))
        assertEquals(listOf("1080p"), StreamFilterRules.parseTerms("1080p,1080p"))
        assertEquals(emptyList<String>(), StreamFilterRules.parseTerms(null))
        assertEquals(emptyList<String>(), StreamFilterRules.parseTerms(""))
        assertEquals(emptyList<String>(), StreamFilterRules.parseTerms(" , ; "))
    }

    @Test
    fun `matches requires an include term in label quality or source label`() {
        val file = streamFile("Movie.2024.1080p.WEB-DL", quality = "1080p", sourceLabel = "Torrentio")
        assertTrue(StreamFilterRules.matches(file, listOf("web-dl"), emptyList()))
        assertTrue(StreamFilterRules.matches(file, listOf("1080P"), emptyList()))
        assertTrue(StreamFilterRules.matches(file, listOf("TORRENTIO"), emptyList()))
        assertTrue(StreamFilterRules.matches(file, listOf("720p", "web-dl"), emptyList()))
        assertFalse(StreamFilterRules.matches(file, listOf("720p"), emptyList()))
        // Blank lists pass everything; host is not part of the haystack.
        assertTrue(StreamFilterRules.matches(file, emptyList(), emptyList()))
        assertFalse(
            StreamFilterRules.matches(streamFile("a", host = "1080p-host"), listOf("1080p-host"), emptyList()),
        )
    }

    @Test
    fun `matches blocks any exclude term even when include matches`() {
        val file = streamFile("Movie.2024.1080p.WEB-DL", quality = "1080p", sourceLabel = "Torrentio")
        assertFalse(StreamFilterRules.matches(file, listOf("1080p"), listOf("web-dl")))
        assertFalse(StreamFilterRules.matches(file, emptyList(), listOf("TORRENTIO")))
        assertFalse(
            StreamFilterRules.matches(streamFile("x", quality = "CAM"), emptyList(), listOf("cam")),
        )
        assertTrue(StreamFilterRules.matches(file, listOf("1080p"), listOf("720p", "cam")))
        // keep() is the same predicate under filter-call-site wording.
        assertEquals(
            StreamFilterRules.matches(file, listOf("1080p"), listOf("cam")),
            StreamFilterRules.keep(file, listOf("1080p"), listOf("cam")),
        )
    }

    @Test
    fun `filter applies include and exclude together`() {
        val files = listOf(
            streamFile("a.1080p", quality = "1080p"),
            streamFile("b.720p", quality = "720p"),
            streamFile("c.1080p.CAM", quality = "1080p"),
        )
        assertEquals(listOf("a.1080p"), StreamFilterRules.filter(files, "1080p", "cam").map { it.label })
        assertSame(files, StreamFilterRules.filter(files, "", ""))
        assertSame(files, StreamFilterRules.filter(files, null, null))
    }

    // ---- series subscriptions ----

    private fun seriesItem(
        id: String,
        title: String,
        imdbId: String? = null,
        kind: MediaKind = MediaKind.SERIES,
    ): MediaItem = MediaItem(id = id, title = title, poster = null, source = SourceId.CINEMETA, kind = kind, imdbId = imdbId)

    @Test
    fun `subscription key prefers non-blank imdbId and falls back to id`() {
        assertEquals("tt123", SeriesSubscriptions.keyFor(seriesItem("x", "S", imdbId = "tt123")))
        assertEquals("x", SeriesSubscriptions.keyFor(seriesItem("x", "S", imdbId = "")))
        assertEquals("x", SeriesSubscriptions.keyFor(seriesItem("x", "S", imdbId = null)))
    }

    @Test
    fun `subscription toggle adds removes and ignores blank keys`() {
        assertEquals(setOf("tt1"), SeriesSubscriptions.toggled(emptySet(), "tt1"))
        assertEquals(emptySet<String>(), SeriesSubscriptions.toggled(setOf("tt1"), "tt1"))
        val keys = setOf("tt1")
        assertSame(keys, SeriesSubscriptions.toggled(keys, "  "))
    }

    @Test
    fun `subscription items materialize from cache sorted and skip unknown keys`() {
        val cache = mapOf(
            "tt2" to seriesItem("tt2", "Beta Show", imdbId = "tt2"),
            "tt1" to seriesItem("tt1", "Alpha Show", imdbId = "tt1"),
        )
        val items = SeriesSubscriptions.itemsFor(setOf("tt2", "tt1", "tt-missing"), cache)
        assertEquals(listOf("Alpha Show", "Beta Show"), items.map { it.title })
    }

    // ---- notifier subscribed candidates ----

    @Test
    fun `subscribed stub is a cinemeta series keyed by the subscription key`() {
        val stub = EpisodeReleaseNotifier.subscribedStub("tt1234567")
        assertEquals("tt1234567", stub.id)
        assertEquals("tt1234567", stub.title)
        assertEquals("tt1234567", stub.imdbId)
        assertEquals(MediaKind.SERIES, stub.kind)
        assertEquals(SourceId.CINEMETA, stub.source)
        val bare = EpisodeReleaseNotifier.subscribedStub("custom:1")
        assertEquals(null, bare.imdbId)
        assertEquals(null, bare.poster)
    }

    @Test
    fun `seriesCandidates puts subscribed first reusing known items over stubs`() {
        val known = seriesItem("whatever", "Real Show", imdbId = "tt111")
        val candidates = EpisodeReleaseNotifier.seriesCandidates(
            baseItems = listOf(known),
            subscribedKeys = setOf("tt111", "tt222"),
        )
        assertEquals(2, candidates.size)
        // Known key reuses the real item (no stub duplicate); unknown key gets a stub.
        assertEquals(setOf("tt222", "whatever"), candidates.map { it.id }.toSet())
        assertEquals(listOf("Real Show", "tt222"), candidates.map { it.title }.sorted())
    }

    @Test
    fun `seriesCandidates excludes subscribed movies blanks and respects the cap`() {
        val movie = seriesItem("tt999", "Some Movie", imdbId = "tt999", kind = MediaKind.MOVIE)
        assertTrue(
            EpisodeReleaseNotifier.seriesCandidates(listOf(movie), setOf("tt999")).isEmpty(),
        )
        assertTrue(
            EpisodeReleaseNotifier.seriesCandidates(emptyList(), setOf(" ", "")).isEmpty(),
        )
        val base = (1..30).map { seriesItem("tt$it", "Show $it", imdbId = "tt$it") }
        val capped = EpisodeReleaseNotifier.seriesCandidates(base, setOf("tt-sub"))
        assertEquals(25, capped.size)
        assertEquals("tt-sub", capped.first().id)
    }

    // ---- pasted stream URLs ----

    @Test
    fun `pasted stream classifies magnets and http urls`() {
        assertTrue(PastedStream.isMagnet(" magnet:?xt=urn:btih:abc"))
        assertTrue(PastedStream.isHttp("https://example.com/x"))
        assertTrue(PastedStream.isHttp("HTTP://example.com/x"))
        assertFalse(PastedStream.isHttp("magnet:?xt=urn:btih:abc"))
        assertFalse(PastedStream.isMagnet("https://example.com/x"))
        assertFalse(PastedStream.isHttp("ftp://example.com/x"))
    }

    @Test
    fun `pasted stream host strips port userinfo path and query`() {
        assertEquals("cdn.example.com", PastedStream.hostFor("https://user@cdn.example.com:8443/a/b.mkv?x=1"))
        assertEquals("example.com", PastedStream.hostFor("https://example.com"))
        assertEquals("", PastedStream.hostFor("https://"))
        assertEquals("", PastedStream.hostFor("magnet:?xt=urn:btih:abc"))
    }

    @Test
    fun `pasted stream title uses magnet name then url tail then host`() {
        val hash = "0123456789abcdef0123456789abcdef01234567"
        assertEquals(
            "My Movie",
            PastedStream.titleFor("magnet:?xt=urn:btih:$hash&dn=My%20Movie"),
        )
        assertEquals("Pasted magnet", PastedStream.titleFor("magnet:?xt=urn:btih:$hash"))
        assertEquals(
            "My Movie 2024.1080p.WEB DL",
            PastedStream.titleFor("https://cdn.example.com/movies/My_Movie-2024.1080p.WEB-DL.mkv?token=abc"),
        )
        assertEquals("example.com", PastedStream.titleFor("https://example.com/"))
        assertEquals("example.com", PastedStream.titleFor("https://example.com"))
    }

    @Test
    fun `pasted stream hevc hint matches codec markers only`() {
        assertTrue(PastedStream.looksHevc10Bit("https://x.example/Movie.X265.10bit.mkv"))
        assertFalse(PastedStream.looksHevc10Bit("https://x.example/Movie.x264.1080p.mkv"))
    }
}
