package com.dwip.flux

import com.dwip.flux.ui.StreamFetchGuard
import org.junit.Assert.assertFalse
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
}
