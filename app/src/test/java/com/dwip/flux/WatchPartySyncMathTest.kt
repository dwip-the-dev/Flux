package com.dwip.flux

import com.dwip.flux.data.PartySyncPayload
import com.dwip.flux.data.WatchPartySession
import com.dwip.flux.data.WatchPartySync
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Pure-math audit tests for [WatchPartySync]: drift sign/clock guards,
 * rate sanitisation, and the [WatchPartySession] path-segment encoding
 * for room codes.
 */
class WatchPartySyncMathTest {

    private fun payload(
        positionMs: Long = 0L,
        playing: Boolean = true,
        rate: Float = 1f,
        hostEpochMs: Long = 1_000L,
    ) = PartySyncPayload(
        partyCode = "ABC234",
        mediaKey = "tt1:1:1",
        positionMs = positionMs,
        playing = playing,
        rate = rate,
        hostEpochMs = hostEpochMs,
    )

    // ---- driftMs: sign and advance math ----

    @Test
    fun `drift is positive when guest is behind and advances at host rate while playing`() {
        // Expected at receive: 60_000 + (3000-1000)*1.5 = 63_000; guest at 60_000 -> +3_000.
        val drift = WatchPartySync.driftMs(
            localPositionMs = 60_000L,
            payload = payload(positionMs = 60_000L, rate = 1.5f),
            localReceiveEpochMs = 3_000L,
        )
        assertEquals(3_000L, drift)
    }

    @Test
    fun `drift is negative when guest is ahead`() {
        val drift = WatchPartySync.driftMs(
            localPositionMs = 65_000L,
            payload = payload(positionMs = 60_000L, rate = 1.5f),
            localReceiveEpochMs = 3_000L,
        )
        assertEquals(-2_000L, drift)
    }

    @Test
    fun `paused payload never advances`() {
        val drift = WatchPartySync.driftMs(
            localPositionMs = 60_000L,
            payload = payload(positionMs = 60_000L, playing = false),
            localReceiveEpochMs = 999_999L,
        )
        assertEquals(0L, drift)
    }

    // ---- driftMs: clock guards ----

    @Test
    fun `missing host epoch does not advance from the epoch`() {
        // hostEpochMs = 0 is decode's "absent" default; without the guard the
        // advance would be ~54 years of milliseconds.
        val drift = WatchPartySync.driftMs(
            localPositionMs = 10_000L,
            payload = payload(positionMs = 10_000L, hostEpochMs = 0L),
            localReceiveEpochMs = 1_700_000_000_000L,
        )
        assertEquals(0L, drift)
    }

    @Test
    fun `host epoch in the future clamps elapsed to zero`() {
        // Host clock 5s ahead of the guest clock: expected stays at positionMs.
        val drift = WatchPartySync.driftMs(
            localPositionMs = 10_000L,
            payload = payload(positionMs = 10_000L, hostEpochMs = 8_000L),
            localReceiveEpochMs = 3_000L,
        )
        assertEquals(0L, drift)
    }

    @Test
    fun `non-positive or non-finite rate falls back to 1 in drift math`() {
        val negative = WatchPartySync.driftMs(0L, payload(rate = -2f), 3_000L)
        assertEquals(2_000L, negative) // elapsed 2000ms at sanitised rate 1

        val nan = WatchPartySync.driftMs(0L, payload(rate = Float.NaN), 3_000L)
        assertEquals(2_000L, nan)
    }

    @Test
    fun `negative host position clamps to zero in drift math`() {
        val drift = WatchPartySync.driftMs(
            localPositionMs = 0L,
            payload = payload(positionMs = -5_000L, playing = false),
            localReceiveEpochMs = 3_000L,
        )
        assertEquals(0L, drift)
    }

    // ---- decode / encode sanitisation ----

    @Test
    fun `decode clamps negative position and non-positive rate`() {
        val decoded = WatchPartySync.decode(
            """{"partyCode":"ABC234","mediaKey":"tt1:1:1","positionMs":-5000,"playing":true,"rate":-2,"hostEpochMs":1000}""",
        )
        assertEquals(0L, decoded!!.positionMs)
        assertEquals(1f, decoded.rate, 0.0001f)
    }

    @Test
    fun `decode defaults non-finite rate to 1`() {
        val decoded = WatchPartySync.decode(
            """{"partyCode":"ABC234","mediaKey":"tt1:1:1","positionMs":10,"playing":true,"rate":"NaN","hostEpochMs":1000}""",
        )
        assertEquals(1f, decoded!!.rate, 0.0001f)
    }

    @Test
    fun `encode survives a non-finite rate instead of throwing`() {
        // org.json rejects NaN/Infinity doubles; encode writes 1.0 instead.
        val encoded = WatchPartySync.encode(payload(rate = Float.NaN))
        assertEquals(1f, WatchPartySync.decode(encoded)!!.rate, 0.0001f)

        val infinite = WatchPartySync.encode(payload(rate = Float.POSITIVE_INFINITY))
        assertEquals(1f, WatchPartySync.decode(infinite)!!.rate, 0.0001f)
    }

    // ---- decideDrift boundaries ----

    @Test
    fun `decideDrift deadband and rate-adjust band boundaries`() {
        assertEquals(WatchPartySync.DriftAction.NONE, WatchPartySync.decideDrift(1_500L, playing = true))
        assertEquals(WatchPartySync.DriftAction.NONE, WatchPartySync.decideDrift(-1_500L, playing = false))
        assertEquals(WatchPartySync.DriftAction.RATE_ADJUST, WatchPartySync.decideDrift(1_501L, playing = true))
        assertEquals(WatchPartySync.DriftAction.RATE_ADJUST, WatchPartySync.decideDrift(10_000L, playing = true))
        assertEquals(WatchPartySync.DriftAction.RATE_ADJUST, WatchPartySync.decideDrift(-10_000L, playing = true))
        assertEquals(WatchPartySync.DriftAction.SEEK, WatchPartySync.decideDrift(10_001L, playing = true))
        assertEquals(WatchPartySync.DriftAction.SEEK, WatchPartySync.decideDrift(-10_001L, playing = true))
        // Paused: rate nudges are useless, anything past the deadband seeks.
        assertEquals(WatchPartySync.DriftAction.SEEK, WatchPartySync.decideDrift(5_000L, playing = false))
    }

    // ---- suggestedRate sign and sanitisation ----

    @Test
    fun `suggestedRate speeds up when behind and slows down when ahead`() {
        assertEquals(1.08f, WatchPartySync.suggestedRate(10_000L, 1f), 0.0001f)
        assertEquals(0.92f, WatchPartySync.suggestedRate(-10_000L, 1f), 0.0001f)
        assertEquals(1f, WatchPartySync.suggestedRate(0L, 1f), 0.0001f)
        // Adjustment saturates at +/-0.08 however large the drift.
        assertEquals(1.08f, WatchPartySync.suggestedRate(10_000_000L, 1f), 0.0001f)
        assertEquals(0.92f, WatchPartySync.suggestedRate(-10_000_000L, 1f), 0.0001f)
    }

    @Test
    fun `suggestedRate sanitises a non-finite or non-positive base rate`() {
        assertEquals(1f, WatchPartySync.suggestedRate(0L, Float.NaN), 0.0001f)
        assertEquals(1f, WatchPartySync.suggestedRate(0L, Float.POSITIVE_INFINITY), 0.0001f)
        assertEquals(1f, WatchPartySync.suggestedRate(0L, 0f), 0.0001f)
        assertEquals(1f, WatchPartySync.suggestedRate(0L, -3f), 0.0001f)
    }

    // ---- WatchPartySession code path segment ----

    @Test
    fun `room urls percent-encode the code as a single path segment`() {
        assertEquals(
            "https://example.test/rooms/ABC234/join",
            WatchPartySession.joinRoomUrl("https://example.test", "ABC234"),
        )
        // A slash/space/question mark can no longer reshape the path.
        assertEquals(
            "https://example.test/rooms/a%2Fb/join",
            WatchPartySession.joinRoomUrl("https://example.test", "a/b"),
        )
        assertEquals(
            "https://example.test/rooms/AB%20CD",
            WatchPartySession.roomPollUrl("https://example.test", "AB CD"),
        )
        assertEquals(
            "https://example.test/rooms/%2E%2E/heartbeat",
            WatchPartySession.heartbeatUrl("https://example.test", ".."),
        )
        assertEquals(
            "https://example.test/rooms/x%3Fy%23z/leave",
            WatchPartySession.leaveRoomUrl("https://example.test", "x?y#z"),
        )
    }

    @Test
    fun `decode still returns null for blank identifiers`() {
        assertNull(WatchPartySync.decode("""{"partyCode":"","mediaKey":"tt1:1:1"}"""))
        assertNull(WatchPartySync.decode("""{"partyCode":"ABC234","mediaKey":"  "}"""))
    }
}
