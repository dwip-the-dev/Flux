package com.dwip.flux

import com.dwip.flux.data.HistoryEntry
import com.dwip.flux.data.MediaItem
import com.dwip.flux.data.MediaKind
import com.dwip.flux.data.PersistedStreamRef
import com.dwip.flux.data.SourceId
import com.dwip.flux.data.StreamOption
import com.dwip.flux.ui.ContinueWatchingPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Guards the "Continue Watching replays the last stream I selected" flow:
 * the actually-played [StreamOption] is persisted into [HistoryEntry]
 * (surviving app restarts via Prefs JSON), legacy history without the
 * field still parses, and the resume policy only hands back the persisted
 * stream for the exact item+episode it was played on.
 */
class ContinueWatchingResumeTest {

    private fun item(id: String, imdbId: String? = null, kind: MediaKind = MediaKind.MOVIE) = MediaItem(
        id = id, title = "Title $id", poster = null, source = SourceId.TMDB, kind = kind, imdbId = imdbId,
    )

    @Test
    fun `persisted stream ref round-trips through json`() {
        val ref = PersistedStreamRef(
            url = "https://cdn.test/movie.mp4?tok=1",
            label = "1080p · SourceX",
            isHls = false,
            headers = mapOf("Referer" to "https://host.test/e/1", "User-Agent" to "FluxTest"),
        )
        val restored = PersistedStreamRef.fromJson(ref.toJson())
        assertEquals(ref, restored)
    }

    @Test
    fun `history entry round-trips the last played stream`() {
        val entry = HistoryEntry(
            item = item("550"),
            positionMs = 3_600_000L,
            durationMs = 7_200_000L,
            updatedAt = 123L,
            lastStream = PersistedStreamRef(
                url = "https://cdn.test/master.m3u8",
                label = "HLS 1080p",
                isHls = true,
                headers = mapOf("Cookie" to "abc"),
            ),
        )
        val restored = HistoryEntry.fromJson(entry.toJson())!!
        assertEquals("https://cdn.test/master.m3u8", restored.lastStream?.url)
        assertEquals(true, restored.lastStream?.isHls)
        assertEquals("abc", restored.lastStream?.headers?.get("Cookie"))
    }

    @Test
    fun `legacy history json without last-stream parses with null ref`() {
        val legacy = HistoryEntry(item = item("550"), positionMs = 10L, durationMs = 100L, updatedAt = 1L)
        val json = legacy.toJson()
        json.remove("lastStream")
        val restored = HistoryEntry.fromJson(json)!!
        assertNull(restored.lastStream)
    }

    @Test
    fun `fromStreamOption sanitizes headers`() {
        val ref = PersistedStreamRef.fromStreamOption(
            StreamOption(
                label = "1080p",
                url = "https://cdn.test/a.m3u8",
                headers = mapOf(
                    "Referer" to "https://host.test/e/1",
                    "Bad Header" to "x",
                    "X-Injected" to "ok\r\nforged: yes",
                    "Cookie" to "session=abc",
                ),
            )
        )!!
        assertEquals("https://host.test/e/1", ref.headers["Referer"])
        assertEquals("session=abc", ref.headers["Cookie"])
        assertTrue(!ref.headers.containsKey("Bad Header"))
        assertTrue(!ref.headers.containsKey("X-Injected"))
        assertTrue(ref.isHls)
    }

    private fun entryWithRef(
        item: MediaItem,
        season: Int? = null,
        episode: Int? = null,
        isNextUp: Boolean = false,
    ) = HistoryEntry(
        item = item,
        positionMs = 60_000L,
        durationMs = 3_600_000L,
        updatedAt = 1L,
        isNextUp = isNextUp,
        season = season,
        episode = episode,
        lastStream = PersistedStreamRef(url = "https://cdn.test/last.m3u8", label = "Last", isHls = true),
    )

    @Test
    fun `policy returns the ref for the matching movie`() {
        val entry = entryWithRef(item("550"))
        val ref = ContinueWatchingPolicy.persistedStreamFor(entry, item("550"), season = null, episode = null)
        assertEquals("https://cdn.test/last.m3u8", ref?.url)
    }

    @Test
    fun `policy matches cross-format ids via imdb key`() {
        val entry = entryWithRef(item("999", imdbId = "tt0137523"))
        val ref = ContinueWatchingPolicy.persistedStreamFor(
            entry, item("550", imdbId = "tt0137523"), season = null, episode = null,
        )
        assertEquals("https://cdn.test/last.m3u8", ref?.url)
    }

    @Test
    fun `policy refuses a different episode or a different title`() {
        val entry = entryWithRef(item("1399", kind = MediaKind.SERIES), season = 1, episode = 2)
        assertNull(
            ContinueWatchingPolicy.persistedStreamFor(
                entry, item("1399", kind = MediaKind.SERIES), season = 1, episode = 3,
            )
        )
        assertNull(
            ContinueWatchingPolicy.persistedStreamFor(
                entry, item("9999", kind = MediaKind.SERIES), season = 1, episode = 2,
            )
        )
        assertEquals(
            "https://cdn.test/last.m3u8",
            ContinueWatchingPolicy.persistedStreamFor(
                entry, item("1399", kind = MediaKind.SERIES), season = 1, episode = 2,
            )?.url,
        )
    }

    @Test
    fun `loopback torrent urls are never persisted`() {
        // Torrent-engine options point at an ephemeral 127.0.0.1 server that
        // dies with the process; persisting one poisons Continue Watching
        // with a permanently dead resume URL.
        assertNull(
            PersistedStreamRef.fromStreamOption(
                StreamOption(label = "Torrent", url = "http://127.0.0.1:54321/stream/token.mkv")
            )
        )
        val planted = PersistedStreamRef(url = "http://127.0.0.1:9999/stream/x.mkv")
        assertNull(PersistedStreamRef.fromJson(planted.toJson()))
    }

    @Test
    fun `ref preserves prefersMpv and embedded subtitles`() {
        val ref = PersistedStreamRef.fromStreamOption(
            StreamOption(
                label = "1080p HEVC",
                url = "https://cdn.test/hevc.mkv",
                prefersMpv = true,
                subtitles = listOf(
                    com.dwip.flux.data.SubtitleTrack(url = "https://cdn.test/en.srt", lang = "en", source = "Addon"),
                ),
            )
        )!!
        assertTrue(ref.prefersMpv)
        assertEquals(1, ref.subtitles.size)
        val restored = PersistedStreamRef.fromJson(ref.toJson())!!
        assertTrue(restored.prefersMpv)
        assertEquals("https://cdn.test/en.srt", restored.subtitles[0].url)
        assertEquals("en", restored.subtitles[0].lang)
    }

    @Test
    fun `household profile json never carries tokens`() {
        val profile = com.dwip.flux.data.HouseholdProfile(
            id = "main", name = "Main",
            traktClientSecret = "s", traktAccessToken = "a", traktRefreshToken = "r",
            simklAccessToken = "sa",
        )
        val json = profile.toJson()
        assertTrue(!json.has("traktClientSecret"))
        assertTrue(!json.has("traktAccessToken"))
        assertTrue(!json.has("traktRefreshToken"))
        assertTrue(!json.has("simklAccessToken"))
        assertTrue(!json.has("simklClientId"))
    }

    @Test
    fun `pending resume is only consumed by a play-intent fetch`() {
        val pending = PersistedStreamRef(url = "https://cdn.test/last.m3u8")
        // Background detail fetch (autoPlay=false, no sheet) must not consume
        // it — the later Play press is where the persisted stream applies.
        assertNull(
            ContinueWatchingPolicy.consumePendingForFetch(
                pending = pending, pendingItemKey = "550", pendingSeason = null, pendingEpisode = null,
                item = item("550"), capturedSeason = null, capturedEpisode = null, playIntent = false,
            )
        )
        assertEquals(
            pending,
            ContinueWatchingPolicy.consumePendingForFetch(
                pending = pending, pendingItemKey = "550", pendingSeason = null, pendingEpisode = null,
                item = item("550"), capturedSeason = null, capturedEpisode = null, playIntent = true,
            ),
        )
    }

    @Test
    fun `pending resume does not leak into a different episode fetch`() {
        val pending = PersistedStreamRef(url = "https://cdn.test/last.m3u8")
        assertNull(
            ContinueWatchingPolicy.consumePendingForFetch(
                pending = pending, pendingItemKey = "1399", pendingSeason = 1, pendingEpisode = 2,
                item = item("1399", kind = MediaKind.SERIES),
                capturedSeason = 1, capturedEpisode = 3, playIntent = true,
            )
        )
    }

    @Test
    fun `entries without a played stream yield null`() {
        val plain = HistoryEntry(item = item("550"), positionMs = 1L, durationMs = 2L, updatedAt = 1L)
        assertNull(ContinueWatchingPolicy.persistedStreamFor(plain, item("550"), season = null, episode = null))
        val nextUp = entryWithRef(item("1399", kind = MediaKind.SERIES), season = 2, episode = 1, isNextUp = true)
            .copy(lastStream = null)
        assertNull(
            ContinueWatchingPolicy.persistedStreamFor(
                nextUp, item("1399", kind = MediaKind.SERIES), season = 2, episode = 1,
            )
        )
    }
}
