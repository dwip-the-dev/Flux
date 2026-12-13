package com.dwip.flux

import com.dwip.flux.ui.FailoverBannerPolicy
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Guards failover-banner lifetime: success banners ("Playing backup: …",
 * "Auto-failover: …") must auto-clear once playback resumes — they were
 * previously set on failover success and never removed, sticking on screen
 * for the whole session. Error banners (all sources failed / raw failure
 * reasons) stay until the user acts.
 */
class FailoverBannerPolicyTest {

    @Test
    fun `playing-backup banner auto-clears`() {
        assertTrue(FailoverBannerPolicy.shouldAutoClear("Playing backup: HDHub4u · 1080p"))
    }

    @Test
    fun `auto-failover banner auto-clears`() {
        assertTrue(FailoverBannerPolicy.shouldAutoClear("Auto-failover: 720p"))
    }

    @Test
    fun `error banners stay until manual action`() {
        assertFalse(FailoverBannerPolicy.shouldAutoClear("All backup sources failed (PlaybackException)"))
        assertFalse(FailoverBannerPolicy.shouldAutoClear("Source failed · trying backup 1/6 (HDHub4u)…"))
        assertFalse(FailoverBannerPolicy.shouldAutoClear("PlaybackException: ERROR_CODE_IO_BAD_HTTP_STATUS"))
    }

    @Test
    fun `absent banner never auto-clears`() {
        assertFalse(FailoverBannerPolicy.shouldAutoClear(null))
        assertFalse(FailoverBannerPolicy.shouldAutoClear(""))
        assertFalse(FailoverBannerPolicy.shouldAutoClear("   "))
    }

    @Test
    fun `manual switch clears even a sticky error or progress banner`() {
        // Error/progress banners intentionally do NOT auto-clear; the user's
        // manual source pick is the trigger that must remove them. Both
        // switchPlayerOption and switchPlayerSourceFile use this policy.
        assertNull(FailoverBannerPolicy.bannerAfterManualSwitch())
        assertFalse(FailoverBannerPolicy.shouldAutoClear(FailoverBannerPolicy.bannerAfterManualSwitch()))
    }
}
