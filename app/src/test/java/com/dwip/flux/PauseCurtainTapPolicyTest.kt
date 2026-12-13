package com.dwip.flux

import com.dwip.flux.ui.PauseCurtainTapPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Guards the 5-second pause-curtain tap contract: tapping the curtain must
 * only bring the player controls back (playback stays paused until the
 * user presses play in the controls) — it must never auto-resume. While
 * controls are locked the tap is inert.
 */
class PauseCurtainTapPolicyTest {

    @Test
    fun `unlocked curtain tap shows controls only`() {
        assertEquals(
            PauseCurtainTapPolicy.Action.SHOW_CONTROLS,
            PauseCurtainTapPolicy.decide(controlsLocked = false),
        )
    }

    @Test
    fun `locked curtain tap does nothing`() {
        assertNull(PauseCurtainTapPolicy.decide(controlsLocked = true))
    }
}
