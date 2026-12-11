package com.dwip.flux

import com.dwip.flux.data.TorrentStallPolicy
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
}
