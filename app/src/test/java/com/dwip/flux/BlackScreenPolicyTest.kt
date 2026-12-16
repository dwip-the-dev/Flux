package com.dwip.flux

import com.dwip.flux.data.DeviceCapabilities
import com.dwip.flux.data.DeviceVideoCapabilities
import com.dwip.flux.ui.ExoSilentBlackPolicy
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BlackScreenPolicyTest {

    private fun caps(
        decodes4kHevcMain10: Boolean = true,
        hasHardwareAv1: Boolean = true,
        decodes4kAv1: Boolean = true,
        hasDolbyVision: Boolean = true,
        hasDolbyVisionProfile7: Boolean = true,
    ) = DeviceVideoCapabilities(
        hasHardwareHevc = true,
        hasHevcMain10 = true,
        decodes4kHevcMain10 = decodes4kHevcMain10,
        hasHardwareAv1 = hasHardwareAv1,
        decodes4kAv1 = decodes4kAv1,
        hasDolbyVision = hasDolbyVision,
        hasDolbyVisionProfile7 = hasDolbyVisionProfile7,
    )

    // ------------------------------------------------------------ prefersMpvFor

    @Test
    fun hevc10Without4kMain10PrefersMpv() {
        assertTrue(
            DeviceCapabilities.prefersMpvFor(
                "Movie 2026 2160p WEB-DL HEVC 10bit",
                likelyHevc10Bit = true,
                caps = caps(decodes4kHevcMain10 = false),
            ),
        )
        assertFalse(
            DeviceCapabilities.prefersMpvFor(
                "Movie 2026 2160p WEB-DL HEVC 10bit",
                likelyHevc10Bit = true,
                caps = caps(decodes4kHevcMain10 = true),
            ),
        )
    }

    @Test
    fun dolbyVisionWithoutHwPrefersMpvEvenWith4kMain10() {
        // The hole in the old formula: 4K Main10 capable, but no DV decoder.
        assertTrue(
            DeviceCapabilities.prefersMpvFor(
                "Movie 2026 2160p DV HDR",
                likelyHevc10Bit = true,
                caps = caps(hasDolbyVision = false, hasDolbyVisionProfile7 = false),
            ),
        )
        assertFalse(
            DeviceCapabilities.prefersMpvFor(
                "Movie 2026 2160p DV HDR",
                likelyHevc10Bit = true,
                caps = caps(hasDolbyVision = true),
            ),
        )
    }

    @Test
    fun av1BeyondHardwareCapabilityPrefersMpv() {
        assertTrue(
            DeviceCapabilities.prefersMpvFor(
                "Show S01E01 2160p AV1",
                likelyHevc10Bit = false,
                caps = caps(hasHardwareAv1 = true, decodes4kAv1 = false),
            ),
        )
        assertTrue(
            DeviceCapabilities.prefersMpvFor(
                "Show S01E01 1080p AV1",
                likelyHevc10Bit = false,
                caps = caps(hasHardwareAv1 = false),
            ),
        )
        assertFalse(
            DeviceCapabilities.prefersMpvFor(
                "Show S01E01 2160p AV1",
                likelyHevc10Bit = false,
                caps = caps(hasHardwareAv1 = true, decodes4kAv1 = true),
            ),
        )
    }

    @Test
    fun plainH264StreamsStayOnExoPath() {
        assertFalse(
            DeviceCapabilities.prefersMpvFor(
                "Movie 2026 1080p BluRay x264 AAC",
                likelyHevc10Bit = false,
                caps = caps(decodes4kHevcMain10 = false, hasHardwareAv1 = false),
            ),
        )
    }

    // ------------------------------------------------------------ silent black

    @Test
    fun unsupportedVideoEveryTrackHandsOff() {
        assertTrue(
            ExoSilentBlackPolicy.shouldHandoffUnsupportedVideo(
                hasVideoTrack = true,
                anyVideoTrackSupported = false,
                audioOnly = false,
            ),
        )
        assertFalse(
            ExoSilentBlackPolicy.shouldHandoffUnsupportedVideo(
                hasVideoTrack = true,
                anyVideoTrackSupported = true,
                audioOnly = false,
            ),
        )
        // Audio-only files have no video track: never a handoff.
        assertFalse(
            ExoSilentBlackPolicy.shouldHandoffUnsupportedVideo(
                hasVideoTrack = false,
                anyVideoTrackSupported = false,
                audioOnly = false,
            ),
        )
        // LAN-cast mirror intentionally blacks the phone.
        assertFalse(
            ExoSilentBlackPolicy.shouldHandoffUnsupportedVideo(
                hasVideoTrack = true,
                anyVideoTrackSupported = false,
                audioOnly = true,
            ),
        )
    }

    @Test
    fun noFirstFrameHandsOffOnlyWhenPlayingReadyAndAdvanced() {
        val handoff = { elapsed: Long, pos: Long, playing: Boolean, ready: Boolean, frame: Boolean ->
            ExoSilentBlackPolicy.shouldHandoffNoFirstFrame(
                audioOnly = false,
                firstFrameRendered = frame,
                elapsedSinceLoadMs = elapsed,
                positionMs = pos,
                isPlaying = playing,
                playbackReady = ready,
            )
        }
        assertTrue(handoff(10_000L, 5_000L, playing = true, ready = true, frame = false))
        // Still inside the grace window.
        assertFalse(handoff(3_000L, 900L, playing = true, ready = true, frame = false))
        // Paused or buffering: the watchdog must not fire.
        assertFalse(handoff(30_000L, 5_000L, playing = false, ready = true, frame = false))
        assertFalse(handoff(30_000L, 5_000L, playing = true, ready = false, frame = false))
        // A frame rendered at any point: definitely fine.
        assertFalse(handoff(30_000L, 5_000L, playing = true, ready = true, frame = true))
    }
}
