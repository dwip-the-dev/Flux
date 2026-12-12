package com.dwip.flux

import com.dwip.flux.data.DebridResolver
import com.dwip.flux.data.DownloadService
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
import java.io.BufferedReader
import java.io.StringReader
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

    @Test
    fun `normalizeTorrentHash accepts hex and base32 and rejects garbage`() {
        val hex = "0123456789abcdef0123456789abcdef01234567"
        assertEquals(hex, DebridResolver.normalizeTorrentHash(hex.uppercase(), null))
        assertEquals(hex, DebridResolver.normalizeTorrentHash("  $hex  ", null))
        val base32 = "abcdefghijklmnopqrstuvwxyz234567"
        assertEquals(base32, DebridResolver.normalizeTorrentHash(base32.uppercase(), null))
        // Blank/garbage/short hashes must fail fast instead of becoming a magnet
        // with an invalid btih that burns every resolver + the P2P timeout ladder.
        assertNull(DebridResolver.normalizeTorrentHash("", null))
        assertNull(DebridResolver.normalizeTorrentHash("   ", null))
        assertNull(DebridResolver.normalizeTorrentHash(null, null))
        assertNull(DebridResolver.normalizeTorrentHash("abc123", null))
        assertNull(DebridResolver.normalizeTorrentHash("g123456789abcdef0123456789abcdef01234567", null))
        assertNull(DebridResolver.normalizeTorrentHash("not a hash at all!!!", "https://example.com/movie.mkv"))
    }

    @Test
    fun `normalizeTorrentHash falls back to the hash embedded in the URL`() {
        val hex = "0123456789abcdef0123456789abcdef01234567"
        val magnet = "magnet:?xt=urn:btih:$hex&dn=Movie"
        assertEquals(hex, DebridResolver.normalizeTorrentHash(null, magnet))
        // An invalid field does not shadow a valid embedded hash.
        assertEquals(hex, DebridResolver.normalizeTorrentHash("garbage", magnet))
        // A valid field wins over a different embedded hash.
        val other = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
        assertEquals(other, DebridResolver.normalizeTorrentHash(other, magnet))
    }

    @Test
    fun `parseContentRangeStart tolerates unit case and spacing`() {
        assertEquals(500L, DownloadService.parseContentRangeStart("bytes 500-999/2000"))
        assertEquals(500L, DownloadService.parseContentRangeStart("Bytes=500-999/2000"))
        assertEquals(0L, DownloadService.parseContentRangeStart("bytes 0-999/2000"))
        assertNull(DownloadService.parseContentRangeStart("bytes */2000"))
        assertNull(DownloadService.parseContentRangeStart(null))
        assertNull(DownloadService.parseContentRangeStart(""))
        assertNull(DownloadService.parseContentRangeStart("garbage"))
    }

    @Test
    fun `parseContentRangeTotal reads star and ranged totals`() {
        assertEquals(2000L, DownloadService.parseContentRangeTotal("bytes */2000"))
        assertEquals(2000L, DownloadService.parseContentRangeTotal("bytes 500-999/2000"))
        assertNull(DownloadService.parseContentRangeTotal("bytes 500-999/*"))
        assertNull(DownloadService.parseContentRangeTotal(null))
        assertNull(DownloadService.parseContentRangeTotal("bytes 500-999"))
    }

    @Test
    fun `totalForDownload accounts for resume offset and sliced responses`() {
        // Normal resume: 500 bytes on disk + 1500 remaining.
        assertEquals(2000L, DownloadService.totalForDownload(true, 500L, 1500L, 2000L))
        assertEquals(2000L, DownloadService.totalForDownload(true, 500L, 1500L, null))
        // Sliced 206 (only bytes 500-999 of 2000): total stays 2000 so slice
        // EOF is treated as truncated, not COMPLETED.
        assertEquals(2000L, DownloadService.totalForDownload(true, 500L, 500L, 2000L))
        assertEquals(2000L, DownloadService.totalForDownload(false, 0L, 500L, 2000L))
        // Fresh download / unknown length.
        assertEquals(1500L, DownloadService.totalForDownload(false, 0L, 1500L, null))
        assertEquals(0L, DownloadService.totalForDownload(true, 500L, -1L, null))
        assertEquals(2000L, DownloadService.totalForDownload(true, 500L, -1L, 2000L))
    }

    @Test
    fun `pickBestVideoFile never selects a zero-byte file when a playable one exists`() {
        // A zero-byte "video" would publish a stream the HTTP layer can only
        // 404 (fileSize 0): the requested index must fall through to the
        // largest positive video file, not the requested zero-byte one and
        // not a non-video file.
        val files = listOf("movie.mkv" to 0L, "real.mkv" to 100L, "notes.txt" to 9999L)
        assertEquals(1, TorrentHttpRange.pickBestVideoFile(files, 0))
        // With no positive video at all, fall back to the largest positive file.
        val noVideo = listOf("movie.mkv" to 0L, "notes.txt" to 50L)
        assertEquals(1, TorrentHttpRange.pickBestVideoFile(noVideo, 0))
        // A positive requested video still wins over a larger one.
        assertEquals(0, TorrentHttpRange.pickBestVideoFile(listOf("a.mkv" to 10L, "b.mkv" to 9999L), 0))
    }

    @Test
    fun `staleWindowPieces returns only the previous window pieces outside the new window`() {
        // No previous window yet.
        assertEquals(emptyList<Int>(), TorrentStallPolicy.staleWindowPieces(-1, -1, 10, 25))
        // Normal playback slide by one piece: only the oldest piece leaves.
        assertEquals(listOf(10), TorrentStallPolicy.staleWindowPieces(10, 25, 11, 26))
        // Forward seek past the whole window: everything is stale.
        assertEquals((10..25).toList(), TorrentStallPolicy.staleWindowPieces(10, 25, 40, 55))
        // Backward seek: the old (ahead) window is stale.
        assertEquals((40..55).toList(), TorrentStallPolicy.staleWindowPieces(40, 55, 10, 25))
        // Partial overlap keeps the shared pieces.
        assertEquals((10..19).toList(), TorrentStallPolicy.staleWindowPieces(10, 25, 20, 35))
        // Identical window (refresh path): nothing stale.
        assertEquals(emptyList<Int>(), TorrentStallPolicy.staleWindowPieces(10, 25, 10, 25))
    }

    @Test
    fun `writeStallShouldClose fires only for a stale write phase`() {
        val now = 1_000_000L
        // Writing phase, no progress well past the threshold: close.
        assertTrue(TorrentStallPolicy.writeStallShouldClose(true, now, now - 120_001L))
        // Exactly at the threshold: still waiting.
        assertFalse(TorrentStallPolicy.writeStallShouldClose(true, now, now - 120_000L))
        assertFalse(TorrentStallPolicy.writeStallShouldClose(true, now, now - 5_000L))
        // Piece-wait phase never closes, however long the wait.
        assertFalse(TorrentStallPolicy.writeStallShouldClose(false, now, now - 999_999L))
        // Custom threshold honoured.
        assertTrue(TorrentStallPolicy.writeStallShouldClose(true, now, now - 31_000L, 30_000L))
    }

    @Test
    fun `readBoundedLine parses CRLF and LF terminated lines`() {
        val far = System.currentTimeMillis() + 60_000L
        assertEquals(
            TorrentHttpRange.BoundedLine.Line("GET /stream/x.mkv HTTP/1.1"),
            TorrentHttpRange.readBoundedLine(BufferedReader(StringReader("GET /stream/x.mkv HTTP/1.1\r\n")), far),
        )
        assertEquals(
            TorrentHttpRange.BoundedLine.Line("Range: bytes=0-"),
            TorrentHttpRange.readBoundedLine(BufferedReader(StringReader("Range: bytes=0-\n")), far),
        )
    }

    @Test
    fun `readBoundedLine distinguishes EOF, partial EOF and abort`() {
        val far = System.currentTimeMillis() + 60_000L
        // Clean EOF with nothing read.
        assertEquals(
            TorrentHttpRange.BoundedLine.Eof,
            TorrentHttpRange.readBoundedLine(BufferedReader(StringReader("")), far),
        )
        // EOF after accumulated chars returns them (readLine parity).
        assertEquals(
            TorrentHttpRange.BoundedLine.Line("partial"),
            TorrentHttpRange.readBoundedLine(BufferedReader(StringReader("partial")), far),
        )
        // Deadline already past aborts even mid-line.
        assertEquals(
            TorrentHttpRange.BoundedLine.Aborted,
            TorrentHttpRange.readBoundedLine(BufferedReader(StringReader("abcdef\n")), deadlineMs = 0L),
        )
        // Length cap aborts (a trickled never-terminating line cannot pin a thread).
        assertEquals(
            TorrentHttpRange.BoundedLine.Aborted,
            TorrentHttpRange.readBoundedLine(BufferedReader(StringReader("abcdefghij\n")), far, maxChars = 4),
        )
    }

    @Test
    fun `parseRangeHeader serves the suffix and open-ended probes real players send`() {
        // VLC/MPV suffix probe for tail data; MPV/Exo open-ended streaming.
        val suffix1 = TorrentHttpRange.parseRangeHeader("bytes=-1", 1000L)
        assertEquals(999L, suffix1?.start)
        assertEquals(999L, suffix1?.end)
        assertTrue(suffix1!!.partial)
        val openFrom0 = TorrentHttpRange.parseRangeHeader("bytes=0-", 1000L)
        assertEquals(0L, openFrom0?.start)
        assertEquals(999L, openFrom0?.end)
        assertTrue(openFrom0!!.partial)
        val openMid = TorrentHttpRange.parseRangeHeader("bytes=500-", 1000L)
        assertEquals(500L, openMid?.start)
        assertEquals(999L, openMid?.end)
    }
}
