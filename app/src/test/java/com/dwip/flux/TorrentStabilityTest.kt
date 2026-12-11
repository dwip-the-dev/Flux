package com.dwip.flux

import com.dwip.flux.data.FileLink
import com.dwip.flux.data.TorrentSessionTuning
import com.dwip.flux.data.TorrentStallPolicy
import com.dwip.flux.data.Util
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
