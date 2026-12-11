package com.dwip.flux

import com.dwip.flux.data.DebridResolver
import com.dwip.flux.data.FileLink
import com.dwip.flux.data.TorrentHttpRange
import com.dwip.flux.data.TorrentSessionTuning
import com.dwip.flux.data.TorrentStallPolicy
import com.dwip.flux.data.Util
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TorrentStabilityTest {

    @Test
    fun `metadataTimeoutSec follows the retry ladder`() {
        assertEquals(20, TorrentStallPolicy.metadataTimeoutSec(0))
        assertEquals(30, TorrentStallPolicy.metadataTimeoutSec(1))
        assertEquals(45, TorrentStallPolicy.metadataTimeoutSec(2))
        assertEquals(45, TorrentStallPolicy.metadataTimeoutSec(5))
    }

    @Test
    fun `pieceWaitTimeoutMs is 45 seconds`() {
        assertEquals(45_000L, TorrentStallPolicy.pieceWaitTimeoutMs())
    }

    @Test
    fun `pieceWaitExpired is false at exactly the timeout and true just past it`() {
        val waitStartMs = 1_000_000L
        assertFalse(TorrentStallPolicy.pieceWaitExpired(waitStartMs, waitStartMs))
        assertFalse(TorrentStallPolicy.pieceWaitExpired(waitStartMs + 44_999L, waitStartMs))
        assertFalse(TorrentStallPolicy.pieceWaitExpired(waitStartMs + 45_000L, waitStartMs))
        assertTrue(TorrentStallPolicy.pieceWaitExpired(waitStartMs + 45_001L, waitStartMs))
    }

    @Test
    fun `pieceWaitExpired honours a custom timeout`() {
        val waitStartMs = 500_000L
        assertFalse(TorrentStallPolicy.pieceWaitExpired(waitStartMs + 10_000L, waitStartMs, 10_000L))
        assertTrue(TorrentStallPolicy.pieceWaitExpired(waitStartMs + 10_001L, waitStartMs, 10_000L))
        assertFalse(TorrentStallPolicy.pieceWaitExpired(waitStartMs + 45_001L, waitStartMs, 60_000L))
        assertTrue(TorrentStallPolicy.pieceWaitExpired(waitStartMs + 60_001L, waitStartMs, 60_000L))
    }

    @Test
    fun `shouldExtendFirstPieceWait is false with no peers even when progressing`() {
        val nowMs = 100_000L
        assertFalse(
            TorrentStallPolicy.shouldExtendFirstPieceWait(
                elapsedMs = 35_000L,
                peers = 0,
                progress = 0.25f,
                lastProgressChangeMs = nowMs,
                nowMs = nowMs,
            )
        )
    }

    @Test
    fun `shouldExtendFirstPieceWait is true under the cap when progress is positive`() {
        val nowMs = 100_000L
        // Progress > 0 alone is enough, even if the last change is long ago.
        assertTrue(
            TorrentStallPolicy.shouldExtendFirstPieceWait(
                elapsedMs = 35_000L,
                peers = 3,
                progress = 0.01f,
                lastProgressChangeMs = nowMs - 60_000L,
                nowMs = nowMs,
            )
        )
        assertTrue(
            TorrentStallPolicy.shouldExtendFirstPieceWait(
                elapsedMs = 89_999L,
                peers = 1,
                progress = 0.5f,
                lastProgressChangeMs = nowMs - 60_000L,
                nowMs = nowMs,
            )
        )
    }

    @Test
    fun `shouldExtendFirstPieceWait is true on a recent progress change with no progress yet`() {
        val nowMs = 100_000L
        assertTrue(
            TorrentStallPolicy.shouldExtendFirstPieceWait(
                elapsedMs = 35_000L,
                peers = 2,
                progress = 0f,
                lastProgressChangeMs = nowMs - 9_999L,
                nowMs = nowMs,
            )
        )
    }

    @Test
    fun `shouldExtendFirstPieceWait is false when progress is stale and none has been made`() {
        val nowMs = 100_000L
        assertFalse(
            TorrentStallPolicy.shouldExtendFirstPieceWait(
                elapsedMs = 35_000L,
                peers = 2,
                progress = 0f,
                lastProgressChangeMs = nowMs - 10_000L,
                nowMs = nowMs,
            )
        )
        assertFalse(
            TorrentStallPolicy.shouldExtendFirstPieceWait(
                elapsedMs = 35_000L,
                peers = 2,
                progress = 0f,
                lastProgressChangeMs = nowMs - 60_000L,
                nowMs = nowMs,
            )
        )
    }

    @Test
    fun `shouldExtendFirstPieceWait is false at and after the 90 second hard cap`() {
        val nowMs = 200_000L
        assertFalse(
            TorrentStallPolicy.shouldExtendFirstPieceWait(
                elapsedMs = 90_000L,
                peers = 5,
                progress = 0.5f,
                lastProgressChangeMs = nowMs,
                nowMs = nowMs,
            )
        )
        assertFalse(
            TorrentStallPolicy.shouldExtendFirstPieceWait(
                elapsedMs = 120_000L,
                peers = 5,
                progress = 0.5f,
                lastProgressChangeMs = nowMs,
                nowMs = nowMs,
            )
        )
    }

    @Test
    fun `session tuning stays within sane bounds of libtorrent defaults`() {
        // libtorrent defaults: peer_timeout=120s, inactivity_timeout=600s,
        // request_timeout=60s (a ceiling), connection_speed=30/s,
        // torrent_connect_boost=30, connections_limit=200,
        // max_out_request_queue=500, unchoke_slots_limit=8.
        // Much smaller timeouts make the client snub/disconnect most of the
        // swarm after the initial burst: peers and speed decay to failure.
        assertTrue(TorrentSessionTuning.PEER_TIMEOUT_SEC >= 30)
        assertTrue(TorrentSessionTuning.INACTIVITY_TIMEOUT_SEC >= 120)
        assertTrue(TorrentSessionTuning.REQUEST_TIMEOUT_SEC >= 10)
        assertTrue(TorrentSessionTuning.CONNECTION_SPEED_PER_SEC in 1..80)
        assertTrue(TorrentSessionTuning.TORRENT_CONNECT_BOOST in 1..80)
        assertTrue(TorrentSessionTuning.CONNECTIONS_LIMIT in 1..400)
        assertTrue(TorrentSessionTuning.MAX_OUT_REQUEST_QUEUE in 1..1000)
        assertTrue(TorrentSessionTuning.UNCHOKE_SLOTS in 1..16)
    }

    @Test
    fun `sortStreams matches fileComparator ordering exactly`() {
        val links = listOf(
            FileLink(label = "Movie 2024 2160p WEB-DL", url = "http://a/1", quality = "2160p", size = "8 GB", seeders = 5),
            FileLink(label = "Movie 2024 1080p BluRay x264", url = "http://a/2", quality = "1080p", size = "2 GB", seeders = 500),
            FileLink(label = "Movie 2024 1080p DV P7 REMUX TrueHD", url = "http://a/3", quality = "1080p", size = "20 GB", seeders = 900),
            FileLink(label = "Movie 2024 720p HDR10", url = "magnet:?xt=urn:btih:abc", quality = "720p", size = "900 MB", seeders = 50, infoHash = "abc123"),
            FileLink(label = "⚡ Movie 2024 1080p", url = "magnet:?xt=urn:btih:def", quality = "1080p", size = "1.5 GB", seeders = 10, infoHash = "def456"),
            FileLink(label = "Movie 2024 1080p DIRECT", url = "http://cdn/x.mkv", quality = "1080p", size = "3 GB", seeders = null, directUrl = "http://cdn/x.mkv"),
        )
        for (decodes4k in listOf(true, false)) {
            val expected = links.sortedWith(Util.fileComparator(decodes4k))
            val actual = Util.sortStreams(links, decodes4k)
            assertEquals(expected, actual)
        }
    }

    @Test
    fun `piece wait gives up only after 45s without any download progress`() {
        val waitStart = 100_000L
        // Progress 10s ago, waiting 100s for this piece: other pieces are
        // still arriving, so keep waiting.
        assertFalse(
            TorrentStallPolicy.pieceWaitShouldGiveUp(
                nowMs = waitStart + 100_000L,
                pieceWaitStartMs = waitStart,
                lastProgressChangeMs = waitStart + 90_000L,
            )
        )
        // No progress for over 45s (exactly 45_000 is still waiting).
        assertFalse(
            TorrentStallPolicy.pieceWaitShouldGiveUp(
                nowMs = waitStart + 45_000L,
                pieceWaitStartMs = waitStart,
                lastProgressChangeMs = waitStart,
            )
        )
        assertTrue(
            TorrentStallPolicy.pieceWaitShouldGiveUp(
                nowMs = waitStart + 45_001L,
                pieceWaitStartMs = waitStart,
                lastProgressChangeMs = waitStart,
            )
        )
    }

    @Test
    fun `streamExtFor uses only the file name extension`() {
        assertEquals("mkv", TorrentHttpRange.streamExtFor("Movie.2024.1080p.mkv"))
        assertEquals("mp4", TorrentHttpRange.streamExtFor("Season.01/Episode.Name.MP4"))
        assertEquals("webm", TorrentHttpRange.streamExtFor("clip.webm"))
        // Extensionless file in a dotted directory: the old substringAfterLast('.')
        // on the whole path leaked "01/Episode" into the URL, which then failed
        // the handler's token regex and 404'd every connection.
        assertEquals("mkv", TorrentHttpRange.streamExtFor("Season.01/EpisodeName"))
        assertEquals("mkv", TorrentHttpRange.streamExtFor("EpisodeName"))
        assertEquals("mkv", TorrentHttpRange.streamExtFor("dir.with.dots\\Movie"))
    }

    @Test
    fun `mimeFor maps containers correctly instead of defaulting everything to matroska`() {
        assertEquals("video/mp4", TorrentHttpRange.mimeFor("Movie.MP4"))
        assertEquals("video/mp4", TorrentHttpRange.mimeFor("Show.m4v"))
        assertEquals("video/webm", TorrentHttpRange.mimeFor("clip.webm"))
        assertEquals("video/x-msvideo", TorrentHttpRange.mimeFor("old.avi"))
        assertEquals("video/quicktime", TorrentHttpRange.mimeFor("old.mov"))
        assertEquals("video/mp2t", TorrentHttpRange.mimeFor("capture.ts"))
        assertEquals("video/x-matroska", TorrentHttpRange.mimeFor("Movie.mkv"))
        assertEquals("video/x-matroska", TorrentHttpRange.mimeFor("Movie"))
    }

    @Test
    fun `parseRangeHeader handles boundary and multi-range edges`() {
        // Single-byte range at both ends of the file.
        val first = TorrentHttpRange.parseRangeHeader("bytes=0-0", 1000L)
        assertEquals(0L, first?.start)
        assertEquals(0L, first?.end)
        assertTrue(first!!.partial)
        val last = TorrentHttpRange.parseRangeHeader("bytes=999-999", 1000L)
        assertEquals(999L, last?.start)
        assertEquals(999L, last?.end)
        // Start exactly at EOF is unsatisfiable (416), like start past it.
        assertNull(TorrentHttpRange.parseRangeHeader("bytes=1000-", 1000L))
        // Suffix longer than the file serves the whole file as one 206 range.
        val suffix = TorrentHttpRange.parseRangeHeader("bytes=-2000", 1000L)
        assertEquals(0L, suffix?.start)
        assertEquals(999L, suffix?.end)
        assertTrue(suffix!!.partial)
        // Multiple ranges: the first range-set member is served.
        val multi = TorrentHttpRange.parseRangeHeader("bytes=100-199,400-499", 1000L)
        assertEquals(100L, multi?.start)
        assertEquals(199L, multi?.end)
        // Whitespace around the dash is tolerated.
        val spaced = TorrentHttpRange.parseRangeHeader("bytes= 100 - 199", 1000L)
        assertEquals(100L, spaced?.start)
        assertEquals(199L, spaced?.end)
    }

    @Test
    fun `pickRdFileId honours desired index and tolerates string numerics`() {
        val files = JSONArray(
            """[{"id":"5","path":"sample.mkv","bytes":"100"},{"id":7,"path":"Movie.mkv","bytes":999999}]"""
        )
        assertEquals("7", DebridResolver.pickRdFileId(files, 1))
        assertEquals("5", DebridResolver.pickRdFileId(files, 0))
        // Out-of-range / missing desired index falls back to the largest video file
        // (string sizes must parse, or every size collapses to 0 on Android org.json).
        assertEquals("7", DebridResolver.pickRdFileId(files, 9))
        assertEquals("7", DebridResolver.pickRdFileId(files, null))
        // No files at all: the API-level "all" selector, as before.
        assertEquals("all", DebridResolver.pickRdFileId(JSONArray("[]"), 0))
        assertEquals("all", DebridResolver.pickRdFileId(JSONArray("[]"), null))
    }

    @Test
    fun `pickRdFileId falls back to largest file when no video candidate exists`() {
        val files = JSONArray(
            """[{"id":3,"path":"readme.nfo","bytes":10},{"id":4,"path":"subs.rar","bytes":5000}]"""
        )
        assertEquals("4", DebridResolver.pickRdFileId(files, null))
        assertEquals("4", DebridResolver.pickRdFileId(files, 99))
    }

    @Test
    fun `piece wait has a 180s absolute cap even while progress continues`() {
        val waitStart = 100_000L
        assertFalse(
            TorrentStallPolicy.pieceWaitShouldGiveUp(
                nowMs = waitStart + 180_000L,
                pieceWaitStartMs = waitStart,
                lastProgressChangeMs = waitStart + 180_000L,
            )
        )
        assertTrue(
            TorrentStallPolicy.pieceWaitShouldGiveUp(
                nowMs = waitStart + 180_001L,
                pieceWaitStartMs = waitStart,
                lastProgressChangeMs = waitStart + 180_001L,
            )
        )
    }
}
