package com.dwip.flux.data

import android.content.Context
import android.hardware.display.DisplayManager
import android.media.MediaCodecInfo
import android.media.MediaCodecInfo.CodecProfileLevel
import android.media.MediaCodecList
import android.os.Build
import android.view.Display

data class DeviceVideoCapabilities(
    val hasHardwareHevc: Boolean,
    val hasHevcMain10: Boolean,
    val decodes4kHevcMain10: Boolean,
    val hasHardwareAv1: Boolean,
    val decodes4kAv1: Boolean = false,
    val hasDolbyVision: Boolean = false,
    val hasDolbyVisionProfile7: Boolean = false,
    val hasHardwareTrueHd: Boolean = false,
    val hasHardwareDts: Boolean = false,
) {
    fun summary(): String = buildString {
        append("HW HEVC: ").append(if (hasHardwareHevc) "Yes" else "No")
        append(" · Main10 4K: ").append(if (decodes4kHevcMain10) "Yes" else "libmpv")
        append(" · AV1: ").append(if (hasHardwareAv1) (if (decodes4kAv1) "4K HW" else "1080p HW") else "No")
        append(" · DV P7: ").append(if (hasDolbyVisionProfile7) "Yes" else "No")
        append(" · TrueHD/DTS: ").append(if (hasHardwareTrueHd || hasHardwareDts) "HW" else "SW/libmpv")
    }
}

object DeviceCapabilities {
    private const val MIME_HEVC = "video/hevc"
    private const val MIME_AV1 = "video/av01"
    private const val MIME_DV = "video/dolby-vision"
    private const val MIME_TRUEHD = "audio/true-hd"
    private const val MIME_DTS = "audio/vnd.dts"
    private const val MIME_DTS_HD = "audio/vnd.dts.hd"

    /** Upper bound for the refresh-rate governor (see [maxSupportedRefreshRate]). */
    private const val MAX_GOVERNED_REFRESH_RATE = 120f

    val current: DeviceVideoCapabilities by lazy { detect() }

    /**
     * Highest refresh rate advertised by the default display's modes,
     * clamped to [MAX_GOVERNED_REFRESH_RATE] (120 Hz — higher gaming modes
     * such as 144/165 Hz are deliberately not requested). Returns 0f when
     * unknown (pre-API 30, no default display, or no modes), which callers
     * treat as "leave the window's preferred refresh rate unset".
     *
     * Display modes / preferred-refresh-rate governance need API 30
     * (Android 11, [Build.VERSION_CODES.R]); the SDK guard keeps this
     * callable on minSdk 24 builds. Stateless — the built-in display's
     * modes do not change at runtime, and callers are expected to
     * remember() the result.
     */
    fun maxSupportedRefreshRate(context: Context): Float {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return 0f
        val displayManager = context.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager
        val display = displayManager?.getDisplay(Display.DEFAULT_DISPLAY) ?: return 0f
        val maxModeRate = display.supportedModes.maxOfOrNull { it.refreshRate } ?: return 0f
        return if (maxModeRate > 0f) maxModeRate.coerceAtMost(MAX_GOVERNED_REFRESH_RATE) else 0f
    }

    // Hoisted: checkStreamCompatibility runs per stream card and per sort
    // comparison; compiling these patterns on every call caused visible
    // scroll/sort stutter in the stream sheet.
    private val dvP7Regex = Regex("(?i)(?:dv\\s*p(?:rofile)?\\s*7|p7\\b|dolby\\s*vision.*profile\\s*7|uhd\\.bluray.*\\bdv\\b|\\bdv\\b.*remux)")
    private val anyDvRegex = Regex("(?i)(?:\\bdv\\b|dolby\\s*vision|dovi)")
    private val av1Regex = Regex("(?i)\\bav1\\b")
    private val trueHdRegex = Regex("(?i)(?:truehd|true-hd|dts-hd|dts:x|dtsx)")

    private fun detect(): DeviceVideoCapabilities = runCatching {
        val allDecoders = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.filter { !it.isEncoder }
        val decoders = allDecoders.filter { it.isHardwareDecoder() }

        val hevcDecoders = decoders.filter { it.supportsMime(MIME_HEVC) }
        val av1Decoders = decoders.filter { it.supportsMime(MIME_AV1) }
        val dvDecoders = decoders.filter { it.supportsMime(MIME_DV) }

        val hasMain10 = hevcDecoders.any { it.supportsProfile(MIME_HEVC, CodecProfileLevel.HEVCProfileMain10) }
        val decodes4kMain10 = hevcDecoders.any { it.decodes4kMain10(MIME_HEVC, CodecProfileLevel.HEVCProfileMain10) }
        val decodes4kAv1 = av1Decoders.any { info ->
            runCatching {
                val vc = info.getCapabilitiesForType(info.supportedTypes.first { it.equals(MIME_AV1, true) }).videoCapabilities
                vc?.isSizeSupported(3840, 2160) == true
            }.getOrDefault(false)
        }
        // Dolby Vision Profile 7 constant is 0x40 (64 = DolbyVisionProfileDvheStn) on API 24+; Profile 8 = 0x100
        val hasDvP7 = dvDecoders.any { info ->
            runCatching {
                val type = info.supportedTypes.first { it.equals(MIME_DV, true) }
                info.getCapabilitiesForType(type).profileLevels.any {
                    it.profile == CodecProfileLevel.DolbyVisionProfileDvheStn || it.profile == 0x40
                }
            }.getOrDefault(false)
        }
        val hasTrueHd = allDecoders.any { it.supportsMime(MIME_TRUEHD) && it.isHardwareDecoder() }
        val hasDts = allDecoders.any { (it.supportsMime(MIME_DTS) || it.supportsMime(MIME_DTS_HD)) && it.isHardwareDecoder() }

        DeviceVideoCapabilities(
            hasHardwareHevc = hevcDecoders.isNotEmpty(),
            hasHevcMain10 = hasMain10,
            decodes4kHevcMain10 = decodes4kMain10,
            hasHardwareAv1 = av1Decoders.isNotEmpty(),
            decodes4kAv1 = decodes4kAv1,
            hasDolbyVision = dvDecoders.isNotEmpty(),
            hasDolbyVisionProfile7 = hasDvP7,
            hasHardwareTrueHd = hasTrueHd,
            hasHardwareDts = hasDts,
        )
    }.getOrElse {
        DeviceVideoCapabilities(
            hasHardwareHevc = true,
            hasHevcMain10 = false,
            decodes4kHevcMain10 = false,
            hasHardwareAv1 = false,
        )
    }

    /**
     * Inspects release tags against device hardware decoders so incompatible HDR/audio releases
     * (e.g., Dolby Vision Profile 7 without fallback, AV1 without HW AV1, TrueHD Atmos) get a clear badge
     * and can be auto-deprioritized under compatible streams.
     */
    fun checkStreamCompatibility(
        label: String,
        quality: String? = null,
        caps: DeviceVideoCapabilities = current,
    ): StreamCompatibility {
        val text = "$label ${quality.orEmpty()}".lowercase()
        val isDvP7 = dvP7Regex.containsMatchIn(text) &&
            !text.contains("hdr10") && !text.contains("p8")
        val isAnyDv = anyDvRegex.containsMatchIn(text) &&
            !text.contains("hdr")
        val isAv1 = av1Regex.containsMatchIn(text)
        val isTrueHd = trueHdRegex.containsMatchIn(text)
        val is4k10 = (quality?.contains("4K", true) == true || text.contains("2160p")) &&
            Util.isLikelyHevc10Bit(text)

        return when {
            isDvP7 && !caps.hasDolbyVisionProfile7 ->
                StreamCompatibility(compatible = false, warningBadge = "⚠ No HW DV P7", usesSoftwareFallback = true)
            isAnyDv && !caps.hasDolbyVision ->
                StreamCompatibility(compatible = false, warningBadge = "⚠ No HW DV -> SDR/SW", usesSoftwareFallback = true)
            isAv1 && !caps.hasHardwareAv1 ->
                StreamCompatibility(compatible = false, warningBadge = "⚠ No HW AV1", usesSoftwareFallback = true)
            is4k10 && !caps.decodes4kHevcMain10 && isTrueHd && !caps.hasHardwareTrueHd ->
                StreamCompatibility(compatible = false, warningBadge = "⚠ 4K10+TrueHD -> libmpv", usesSoftwareFallback = true)
            isTrueHd && !caps.hasHardwareTrueHd && !caps.hasHardwareDts ->
                StreamCompatibility(compatible = true, warningBadge = "SW Audio (TrueHD/DTS)", usesSoftwareFallback = true)
            else -> StreamCompatibility(compatible = true)
        }
    }

    /**
     * Single source of truth for "should this stream prefer libmpv over
     * ExoPlayer" based on probed hardware decoders. Replaces the scattered
     * `likelyHevc10Bit && !decodes4kHevcMain10` formula, which missed:
     * Dolby Vision (P7 especially) on 4K-Main10-capable devices without DV,
     * and AV1 at resolutions the device can only software-decode — both of
     * which ExoPlayer can render as silent black video with advancing audio.
     * Conditions mirror [checkStreamCompatibility] so badges and engine
     * choice agree.
     */
    fun prefersMpvFor(
        text: String,
        likelyHevc10Bit: Boolean,
        caps: DeviceVideoCapabilities = current,
    ): Boolean {
        val t = text.lowercase()
        val isDvP7 = dvP7Regex.containsMatchIn(t) &&
            !t.contains("hdr10") && !t.contains("p8")
        val isAnyDv = anyDvRegex.containsMatchIn(t) && !t.contains("hdr")
        val isAv1 = av1Regex.containsMatchIn(t)
        val is4k = t.contains("2160p") || t.contains("4k")
        return (likelyHevc10Bit && !caps.decodes4kHevcMain10) ||
            (isDvP7 && !caps.hasDolbyVisionProfile7) ||
            (isAnyDv && !caps.hasDolbyVision) ||
            (isAv1 && !(caps.hasHardwareAv1 && (!is4k || caps.decodes4kAv1)))
    }

    private fun MediaCodecInfo.isHardwareDecoder(): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            isHardwareAccelerated
        } else {
            val lower = name.lowercase()
            !lower.startsWith("omx.google.") && !lower.startsWith("c2.android.") && !lower.contains(".sw.")
        }

    private fun MediaCodecInfo.supportsMime(mime: String): Boolean =
        supportedTypes.any { it.equals(mime, ignoreCase = true) }

    private fun MediaCodecInfo.supportsProfile(mime: String, profile: Int): Boolean = runCatching {
        val type = supportedTypes.first { it.equals(mime, ignoreCase = true) }
        getCapabilitiesForType(type).profileLevels.any { it.profile == profile }
    }.getOrDefault(false)

    private fun MediaCodecInfo.decodes4kMain10(mime: String, main10Profile: Int): Boolean = runCatching {
        val type = supportedTypes.first { it.equals(mime, ignoreCase = true) }
        val caps = getCapabilitiesForType(type)
        val video = caps.videoCapabilities ?: return@runCatching false
        val sizeOk = video.isSizeSupported(3840, 2160) || video.isSizeSupported(3840, 1600)
        val rateOk = video.areSizeAndRateSupported(3840, 2160, 23.976) ||
            video.areSizeAndRateSupported(3840, 1600, 23.976)
        val main10 = caps.profileLevels.any { it.profile == main10Profile }
        sizeOk && rateOk && main10
    }.getOrDefault(false)
}
