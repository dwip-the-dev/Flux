package com.dwip.flux

import com.dwip.flux.ui.ResumePositionGuard
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Guards against "stream restarts from the beginning": a freshly loaded
 * engine (engine switch, failover, subtitle-rebuild) reports position ~0
 * until its resume seek lands. The player must not let those near-zero
 * reports clobber a real held position mid-episode — while a genuine
 * user seek to the start (scrubbar, chapter, skip) must still win.
 */
class ResumePositionGuardTest {

    private val held = 38L * 60L * 1000L

    @Test
    fun `near-zero report while holding a real position is held`() {
        assertTrue(ResumePositionGuard.shouldHoldPosition(held, 0L, scrubbing = false, nowMs = 10_000L, lastExplicitSeekAtMs = 0L))
        assertTrue(ResumePositionGuard.shouldHoldPosition(held, 2_000L, scrubbing = false, nowMs = 60_000L, lastExplicitSeekAtMs = 0L))
    }

    @Test
    fun `normal progression and small holds are never held`() {
        assertFalse(ResumePositionGuard.shouldHoldPosition(held, held - 10_000L, scrubbing = false, nowMs = 60_000L, lastExplicitSeekAtMs = 0L))
        assertFalse(ResumePositionGuard.shouldHoldPosition(held, 6_000L, scrubbing = false, nowMs = 60_000L, lastExplicitSeekAtMs = 0L))
        assertFalse(ResumePositionGuard.shouldHoldPosition(4_000L, 0L, scrubbing = false, nowMs = 60_000L, lastExplicitSeekAtMs = 0L))
        assertFalse(ResumePositionGuard.shouldHoldPosition(0L, 0L, scrubbing = false, nowMs = 60_000L, lastExplicitSeekAtMs = 0L))
    }

    @Test
    fun `scrubbing always wins`() {
        assertFalse(ResumePositionGuard.shouldHoldPosition(held, 0L, scrubbing = true, nowMs = 60_000L, lastExplicitSeekAtMs = 0L))
    }

    @Test
    fun `a recent explicit seek wins, an old one does not hold forever`() {
        val now = 100_000L
        // User just seeked (e.g. chapter 1 at 0, skip-back): accept the report.
        assertFalse(ResumePositionGuard.shouldHoldPosition(held, 0L, scrubbing = false, nowMs = now, lastExplicitSeekAtMs = now - 500L))
        // Long after any seek, a fresh engine reporting 0 is the restart bug: hold.
        assertTrue(ResumePositionGuard.shouldHoldPosition(held, 0L, scrubbing = false, nowMs = now, lastExplicitSeekAtMs = now - 60_000L))
    }
}
