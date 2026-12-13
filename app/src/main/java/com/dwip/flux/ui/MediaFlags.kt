package com.dwip.flux.ui

import android.content.Context
import android.os.Build
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.EaseInExpo
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.painter.ColorPainter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.compose.AsyncImagePainter
import coil.request.ImageRequest
import com.dwip.flux.data.ArtworkTintRoles
import com.dwip.flux.data.HistoryEntry
import com.dwip.flux.data.MediaItem
import com.dwip.flux.data.MediaKind
import com.dwip.flux.ui.glass.LiquidBottomTab
import com.dwip.flux.ui.glass.LiquidBottomTabs
import com.dwip.flux.ui.glass.LiquidGlassButton
import com.dwip.flux.ui.glass.LiquidGlassCard
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.kashif_e.backdrop.Backdrop
import java.util.Locale

/** Display group of a [MediaFlag]; drives the badge tint in [MediaFlagBadge]. */
enum class MediaFlagGroup { RESOLUTION, VIDEO, HDR, AUDIO, SOURCE }

/** One parsed release tag (e.g. "1080p", "HEVC", "TrueHD", "WEB") with its group. */
data class MediaFlag(val label: String, val group: MediaFlagGroup)

/**
 * Release tags parsed from a stream/file label (+ optional quality string):
 * resolution (480p/720p/1080p/4K), video codec (HEVC/H.264/AV1), HDR flavour
 * (DV/HDR10+/HDR10/HLG, bare HDR only when nothing more specific matched),
 * audio (TrueHD/DTS/AC3/EAC3/AAC/Atmos) and source (BluRay/WEB/HDTV/CAM/TS).
 *
 * Pure (no Android types) so it is unit-testable on the JVM; patterns are
 * hoisted companions because stream cards parse per row.
 */
data class MediaFlags(
    val resolution: String? = null,
    val videoCodecs: List<String> = emptyList(),
    val hdrFormats: List<String> = emptyList(),
    val audio: List<String> = emptyList(),
    val source: String? = null,
) {
    val allFlags: List<MediaFlag>
        get() = buildList {
            resolution?.let { add(MediaFlag(it, MediaFlagGroup.RESOLUTION)) }
            videoCodecs.forEach { add(MediaFlag(it, MediaFlagGroup.VIDEO)) }
            hdrFormats.forEach { add(MediaFlag(it, MediaFlagGroup.HDR)) }
            audio.forEach { add(MediaFlag(it, MediaFlagGroup.AUDIO)) }
            source?.let { add(MediaFlag(it, MediaFlagGroup.SOURCE)) }
        }

    val isEmpty: Boolean get() = allFlags.isEmpty()

    /**
     * Flags to render next to an existing quality badge: any flag the badge
     * already states (by parsed label or verbatim text, e.g. a "1080p" quality
     * badge) is dropped so cards never show the same tag twice.
     */
    fun badgesExcluding(existingBadgeText: String?): List<MediaFlag> {
        val flags = allFlags
        if (flags.isEmpty() || existingBadgeText.isNullOrBlank()) return flags
        val existingLabels = parse(existingBadgeText).allFlags.mapTo(mutableSetOf()) { it.label.uppercase(Locale.ROOT) }
        val rawUpper = existingBadgeText.trim().uppercase(Locale.ROOT)
        return flags.filterNot {
            it.label.uppercase(Locale.ROOT) in existingLabels || it.label.equals(rawUpper, ignoreCase = true)
        }
    }

    companion object {
        private val SEPARATORS = Regex("[._\\-/|\\[\\](),;:]+")
        private val RESOLUTION_REGEX = Regex("(?<![A-Z0-9])((?:2160|1080|720|480)P|4K)(?:\\d{2,3})?(?![A-Z0-9])")
        private val HEVC_REGEX = Regex("(?<![A-Z0-9])(?:X265|HEVC|H265)(?![A-Z0-9])")
        private val H264_REGEX = Regex("(?<![A-Z0-9])(?:X264|H264|AVC)(?![A-Z0-9])")
        private val AV1_REGEX = Regex("(?<![A-Z0-9])AV1(?![A-Z0-9])")
        private val DV_REGEX = Regex("(?<![A-Z0-9])(?:DV|DOVI)(?![A-Z0-9])")
        private val DOLBY_VISION_REGEX = Regex("DOLBY VISION")
        private val HDR10_PLUS_REGEX = Regex("(?<![A-Z0-9])HDR10\\+(?![A-Z0-9])")
        private val HDR10_REGEX = Regex("(?<![A-Z0-9])HDR10(?!\\+)(?![A-Z0-9])")
        private val HLG_REGEX = Regex("(?<![A-Z0-9])HLG(?![A-Z0-9])")
        private val HDR_REGEX = Regex("(?<![A-Z0-9])HDR(?![A-Z0-9])")
        private val TRUEHD_REGEX = Regex("(?<![A-Z0-9])TRUEHD(?![A-Z0-9])|(?<![A-Z0-9])TRUE HD(?![A-Z0-9])")
        private val DTS_REGEX = Regex("(?<![A-Z0-9])(?:DTSHD|DTS)(?![A-Z0-9])")
        private val AC3_REGEX = Regex("(?<![A-Z0-9])AC3(?![A-Z0-9])")
        private val EAC3_REGEX = Regex("(?<![A-Z0-9])(?:EAC3|EC3|DDP\\d?)(?![A-Z0-9])|(?<![A-Z0-9])DD\\+")
        private val AAC_REGEX = Regex("(?<![A-Z0-9])AAC(?![A-Z0-9])")
        private val ATMOS_REGEX = Regex("(?<![A-Z0-9])ATMOS(?![A-Z0-9])")
        private val BLURAY_REGEX = Regex("(?<![A-Z0-9])(?:BLURAY|BDRIP|BRRIP)(?![A-Z0-9])|(?<![A-Z0-9])BLU RAY(?![A-Z0-9])")
        private val WEB_REGEX = Regex("(?<![A-Z0-9])(?:WEBDL|WEBRIP|WEB)(?![A-Z0-9])")
        private val HDTV_REGEX = Regex("(?<![A-Z0-9])HDTV(?![A-Z0-9])")
        private val CAM_REGEX = Regex("(?<![A-Z0-9])(?:CAMRIP|CAM)(?![A-Z0-9])")
        private val TS_REGEX = Regex("(?<![A-Z0-9])TELESYNC(?![A-Z0-9])|(?<![A-Z0-9])TS(?![A-Z0-9])")

        fun parse(label: String?, quality: String? = null): MediaFlags {
            val spaced = listOfNotNull(
                label?.takeIf { it.isNotBlank() },
                quality?.takeIf { it.isNotBlank() },
            ).joinToString(" ").uppercase(Locale.ROOT).replace(SEPARATORS, " ")
            if (spaced.isBlank()) return MediaFlags()

            val resTokens = RESOLUTION_REGEX.findAll(spaced).map { it.groupValues[1] }.toSet()
            val resolution = when {
                resTokens.any { it == "2160P" || it == "4K" } -> "4K"
                "1080P" in resTokens -> "1080p"
                "720P" in resTokens -> "720p"
                "480P" in resTokens -> "480p"
                else -> null
            }
            val video = buildList {
                if (HEVC_REGEX.containsMatchIn(spaced)) add("HEVC")
                if (H264_REGEX.containsMatchIn(spaced)) add("H.264")
                if (AV1_REGEX.containsMatchIn(spaced)) add("AV1")
            }
            val hdr = buildList {
                if (DV_REGEX.containsMatchIn(spaced) || DOLBY_VISION_REGEX.containsMatchIn(spaced)) add("DV")
                if (HDR10_PLUS_REGEX.containsMatchIn(spaced)) add("HDR10+")
                if (HDR10_REGEX.containsMatchIn(spaced)) add("HDR10")
                if (HLG_REGEX.containsMatchIn(spaced)) add("HLG")
                if (isEmpty() && HDR_REGEX.containsMatchIn(spaced)) add("HDR")
            }
            val audio = buildList {
                if (TRUEHD_REGEX.containsMatchIn(spaced)) add("TrueHD")
                if (DTS_REGEX.containsMatchIn(spaced)) add("DTS")
                if (AC3_REGEX.containsMatchIn(spaced)) add("AC3")
                if (EAC3_REGEX.containsMatchIn(spaced)) add("EAC3")
                if (AAC_REGEX.containsMatchIn(spaced)) add("AAC")
                if (ATMOS_REGEX.containsMatchIn(spaced)) add("Atmos")
            }
            val source = when {
                BLURAY_REGEX.containsMatchIn(spaced) -> "BluRay"
                WEB_REGEX.containsMatchIn(spaced) -> "WEB"
                HDTV_REGEX.containsMatchIn(spaced) -> "HDTV"
                CAM_REGEX.containsMatchIn(spaced) -> "CAM"
                TS_REGEX.containsMatchIn(spaced) -> "TS"
                else -> null
            }
            return MediaFlags(resolution = resolution, videoCodecs = video, hdrFormats = hdr, audio = audio, source = source)
        }
    }
}

/** Tint per flag group: resolution mirrors the white quality badge; the rest get muted group tints. */
@Composable
fun MediaFlagBadge(flag: MediaFlag) {
    val (bg, fg) = when (flag.group) {
        MediaFlagGroup.RESOLUTION -> Color.White.copy(alpha = 0.92f) to Color.Black
        MediaFlagGroup.VIDEO -> Color(0xFF2B2048).copy(alpha = 0.90f) to Color(0xFFD6BCFA)
        MediaFlagGroup.HDR -> Color(0xFF452E10) to Color(0xFFFCD34D)
        MediaFlagGroup.AUDIO -> Color(0xFF0F3D3E) to Color(0xFF7DE8E0)
        MediaFlagGroup.SOURCE -> Color.White.copy(alpha = 0.12f) to Color.White
    }
    SmallBadge(flag.label, bg, fg)
}

/** Grouped flags strip; renders nothing when no flag survives [MediaFlags.badgesExcluding]. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MediaFlagsStrip(
    flags: MediaFlags,
    existingBadgeText: String? = null,
    modifier: Modifier = Modifier,
) {
    // badgesExcluding re-parses existingBadgeText (~20 regexes); without
    // this it re-ran on every recomposition of every visible stream card.
    val badges = remember(flags, existingBadgeText) { flags.badgesExcluding(existingBadgeText) }
    if (badges.isEmpty()) return
    FlowRow(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        badges.forEach { MediaFlagBadge(it) }
    }
}
