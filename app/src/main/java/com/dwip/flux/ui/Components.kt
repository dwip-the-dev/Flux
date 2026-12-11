package com.dwip.flux.ui

import android.os.Build
import androidx.compose.animation.Crossfade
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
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
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.compose.SubcomposeAsyncImage
import com.dwip.flux.data.HistoryEntry
import com.dwip.flux.data.MediaItem
import com.dwip.flux.data.MediaKind
import com.dwip.flux.ui.glass.LiquidBottomTab
import com.dwip.flux.ui.glass.LiquidBottomTabs
import com.dwip.flux.ui.glass.LiquidGlassButton
import com.dwip.flux.ui.glass.LiquidGlassCard
import kotlinx.coroutines.delay
import com.kashif_e.backdrop.Backdrop
import java.util.Locale

/**
 * Lightweight pure OLED obsidian canvas with ultra-soft artwork tint (zero full-screen blur pass -> 60fps).
 */
@Composable
fun AmbientAuroraWallpaper(
    artworkUrl: String?,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black),
    ) {
        Crossfade(
            targetState = artworkUrl,
            animationSpec = tween(550),
            label = "ambientArtwork",
            modifier = Modifier.fillMaxSize(),
        ) { url ->
            if (!url.isNullOrBlank()) {
                AsyncImage(
                    model = url,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            alpha = 0.30f
                            scaleX = 1.15f
                            scaleY = 1.15f
                        },
                )
            }
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        colorStops = arrayOf(
                            0.0f to Color.Black.copy(alpha = 0.42f),
                            0.45f to Color.Black.copy(alpha = 0.68f),
                            0.80f to Color.Black.copy(alpha = 0.88f),
                            1.0f to Color.Black.copy(alpha = 0.94f),
                        ),
                    ),
                ),
        )
    }
}

/**
 * Lightweight edge-fade modifier (avoids costly Offscreen RGBA FBO compositing passes during rapid scrolling).
 */
@Suppress("UNUSED_PARAMETER")
fun Modifier.verticalEdgeFade(
    topFade: Dp = 20.dp,
    bottomFade: Dp = 14.dp,
): Modifier = this

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun NuvioPosterCard(
    item: MediaItem,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    showRatingBadge: Boolean = true,
    compact: Boolean = false,
    isWatched: Boolean = false,
) {
    val palette = LocalFluxPalette.current
    val haptics = LocalHapticFeedback.current
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.94f else 1f,
        animationSpec = spring(dampingRatio = 0.65f, stiffness = 480f),
        label = "cardBounce",
    )
    val corner = if (compact) 12.dp else 16.dp
    val badgePad = if (compact) 5.dp else 7.dp
    val shape = RoundedCornerShape(corner)

    Column(
        modifier = modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .combinedClickable(
                interactionSource = interaction,
                indication = null,
                role = Role.Button,
                onClick = onClick,
                onLongClick = if (onLongClick != null) {
                    {
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        onLongClick()
                    }
                } else null,
            ),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(2f / 3f)
                .clip(shape)
                .background(palette.surfaceCard)
                .border(
                    width = 0.8.dp,
                    brush = Brush.verticalGradient(
                        listOf(
                            Color.White.copy(alpha = 0.26f),
                            Color.White.copy(alpha = 0.05f),
                        ),
                    ),
                    shape = shape,
                ),
        ) {
            SubcomposeAsyncImage(
                model = item.poster,
                contentDescription = item.title,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
                loading = {
                    Box(modifier = Modifier.fillMaxSize().background(palette.surfaceElevated))
                },
                error = {
                    Box(
                        modifier = Modifier.fillMaxSize().background(palette.surfaceElevated),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Movie,
                            contentDescription = null,
                            tint = palette.textMuted,
                            modifier = Modifier.size(30.dp),
                        )
                    }
                },
            )

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.65f)),
                            startY = 200f,
                        ),
                    ),
            )

            Row(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(badgePad),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                item.quality?.let { q ->
                    SmallBadge(
                        text = q.uppercase(),
                        background = Color.White.copy(alpha = 0.90f),
                        contentColor = Color.Black,
                    )
                }
                if (item.quality == null && item.kind == MediaKind.SERIES) {
                    SmallBadge(
                        text = "SERIES",
                        background = Color.Black.copy(alpha = 0.60f),
                        contentColor = Color.White,
                    )
                }
            }

            if (isWatched) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(badgePad)
                        .size(if (compact) 22.dp else 24.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.94f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Visibility,
                        contentDescription = "Watched",
                        tint = Color(0xFF111318),
                        modifier = Modifier.size(if (compact) 13.dp else 14.dp),
                    )
                }
            } else if (showRatingBadge && !item.rating.isNullOrBlank()) {
                Row(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(badgePad)
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.62f))
                        .border(0.6.dp, Color.White.copy(alpha = 0.24f), CircleShape)
                        .padding(horizontal = if (compact) 5.dp else 6.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Star,
                        contentDescription = null,
                        tint = palette.starGold,
                        modifier = Modifier.size(if (compact) 10.dp else 11.dp),
                    )
                    Text(
                        text = item.rating,
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White,
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(if (compact) 5.dp else 7.dp))
        Text(
            text = item.title,
            style = if (compact) MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium) else MaterialTheme.typography.titleMedium,
            color = palette.textPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        val sub = listOfNotNull(item.year, item.addonName?.takeIf { item.year == null }).joinToString(" · ")
        if (sub.isNotBlank()) {
            Text(
                text = sub,
                style = MaterialTheme.typography.bodySmall,
                color = palette.textMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
fun SectionHeader(
    title: String,
    subtitle: String? = null,
    modifier: Modifier = Modifier,
) {
    val palette = LocalFluxPalette.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleLarge,
            color = Color.White,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (!subtitle.isNullOrBlank()) {
            SmallBadge(
                text = subtitle,
                background = Color.White.copy(alpha = 0.10f),
                contentColor = palette.textMuted,
                modifier = Modifier.border(0.6.dp, Color.White.copy(alpha = 0.16f), CircleShape),
            )
        }
    }
}

@Composable
fun PosterCarouselRow(
    title: String,
    subtitle: String?,
    items: List<MediaItem>,
    onItemClick: (MediaItem) -> Unit,
    onItemLongClick: ((MediaItem) -> Unit)? = null,
    watchedIds: Set<String> = emptySet(),
) {
    Column {
        SectionHeader(title = title, subtitle = subtitle)
        Spacer(modifier = Modifier.height(10.dp))
        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            itemsIndexed(items, key = { index, it -> "${title}_${it.source.key}_${it.id}_$index" }) { _, item ->
                val watched = watchedIds.contains(item.id) || (item.imdbId != null && watchedIds.contains(item.imdbId))
                NuvioPosterCard(
                    item = item,
                    onClick = { onItemClick(item) },
                    onLongClick = if (onItemLongClick != null) { { onItemLongClick(item) } } else null,
                    isWatched = watched,
                    modifier = Modifier.width(126.dp),
                )
            }
        }
    }
}

@Composable
fun ContinueWatchingRow(
    entries: List<HistoryEntry>,
    onItemClick: (MediaItem) -> Unit,
    onEntryClick: (HistoryEntry) -> Unit = { onItemClick(it.item) },
    onEntryLongClick: ((HistoryEntry) -> Unit)? = null,
) {
    if (entries.isEmpty()) return

    Column {
        SectionHeader(title = "Continue Watching", subtitle = "${entries.size} active")
        Spacer(modifier = Modifier.height(10.dp))
        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            itemsIndexed(entries, key = { index, it -> "${it.item.id}_${it.isNextUp}_${it.season ?: 0}_${it.episode ?: 0}_$index" }) { _, entry ->
                ContinueCard(
                    entry = entry,
                    onClick = { onEntryClick(entry) },
                    onLongClick = if (onEntryLongClick != null) { { onEntryLongClick(entry) } } else null,
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ContinueCard(
    entry: HistoryEntry,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
) {
    val palette = LocalFluxPalette.current
    val haptics = LocalHapticFeedback.current
    Box(
        modifier = Modifier
            .width(236.dp)
            .aspectRatio(16f / 9f)
            .clip(RoundedCornerShape(16.dp))
            .background(palette.surfaceCard)
            .border(
                width = 0.8.dp,
                brush = Brush.verticalGradient(listOf(Color.White.copy(0.28f), Color.White.copy(0.06f))),
                shape = RoundedCornerShape(16.dp),
            )
            .combinedClickable(
                role = Role.Button,
                onClick = onClick,
                onLongClick = if (onLongClick != null) {
                    {
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        onLongClick()
                    }
                } else null,
            ),
    ) {
        SubcomposeAsyncImage(
            model = entry.episodeThumb ?: entry.item.backdrop ?: entry.item.poster,
            contentDescription = entry.item.title,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
        )
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        colorStops = arrayOf(
                            0.0f to Color.Transparent,
                            0.42f to Color.Black.copy(alpha = 0.22f),
                            1.0f to Color.Black.copy(alpha = 0.88f),
                        ),
                    ),
                ),
        )

        if (entry.isNextUp) {
            SmallBadge(
                text = "Next Up",
                background = Color.Black.copy(alpha = 0.68f),
                contentColor = Color.White,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(8.dp)
                    .border(0.6.dp, Color.White.copy(alpha = 0.25f), CircleShape),
            )
        } else {
            Box(
                modifier = Modifier
                    .align(Alignment.Center)
                    .size(38.dp)
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.16f))
                    .border(0.9.dp, Color.White.copy(alpha = 0.45f), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.PlayArrow,
                    contentDescription = "Resume",
                    tint = Color.White,
                    modifier = Modifier.size(22.dp),
                )
            }
        }

        Column(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = if (entry.isNextUp) 9.dp else 13.dp),
        ) {
            entry.episodeLabel?.let { ep ->
                Text(
                    text = ep,
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White.copy(alpha = 0.82f),
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                text = entry.item.title,
                style = MaterialTheme.typography.titleSmall,
                color = Color.White,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            entry.episodeTitle?.takeIf { it.isNotBlank() }?.let { epName ->
                Text(
                    text = epName,
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.textMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        if (!entry.isNextUp && entry.durationMs > 0L) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 6.dp)
                    .height(3.5.dp)
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.24f)),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(entry.progress.coerceAtLeast(0.05f))
                        .height(3.5.dp)
                        .clip(CircleShape)
                        .background(Color.White),
                )
            }
        }
    }
}

@Composable
fun SmallBadge(
    text: String,
    background: Color,
    contentColor: Color,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .clip(CircleShape)
            .background(background),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = contentColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
        )
    }
}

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
    val badges = flags.badgesExcluding(existingBadgeText)
    if (badges.isEmpty()) return
    FlowRow(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        badges.forEach { MediaFlagBadge(it) }
    }
}

@Composable
fun FloatingGlassNavBar(
    tabs: List<Pair<String, ImageVector>>,
    selectedIndex: Int,
    backdrop: Backdrop,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalFluxPalette.current
    Box(
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = if (tabs.size >= 5) 10.dp else 18.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        LiquidBottomTabs(
            selectedTabIndex = selectedIndex,
            onTabSelected = onSelect,
            backdrop = backdrop,
            tabsCount = tabs.size,
        ) {
            tabs.forEachIndexed { idx, (label, icon) ->
                val active = idx == selectedIndex
                LiquidBottomTab(onClick = { onSelect(idx) }, selected = active) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = if (active) Color.White else palette.textMuted,
                        modifier = Modifier.size(if (tabs.size >= 5) 19.dp else 21.dp),
                    )
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = if (tabs.size >= 5) 10.sp else 11.sp),
                        color = if (active) Color.White else palette.textMuted,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
        }
    }
}

@Composable
fun ErrorStateBox(
    message: String,
    backdrop: Backdrop,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalFluxPalette.current
    LiquidGlassCard(
        backdrop = backdrop,
        frosted = true,
        modifier = modifier
            .fillMaxWidth()
            .padding(24.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(22.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(text = message, style = MaterialTheme.typography.bodyMedium, color = palette.textMuted)
            Spacer(modifier = Modifier.height(16.dp))
            LiquidGlassButton(
                onClick = onRetry,
                backdrop = backdrop,
                primaryWhite = true,
            ) {
                Icon(Icons.Rounded.Refresh, contentDescription = null, tint = Color.Black, modifier = Modifier.size(18.dp))
                Text("Retry", color = Color.Black, fontWeight = FontWeight.Bold)
            }
        }
    }
}

/**
 * Netflix-style cinematic opening sequence for FLUX:
 * spectral crimson ribbons + "FLUX" reveal -> "LUX" dissolves as "F" centers ->
 * giant "F" zooms to fill the whole screen and fades straight into the app.
 */
@Composable
fun NetflixFluxIntroOverlay(
    onFinished: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val revealAlpha = remember { Animatable(0f) }
    val letterSpacing = remember { Animatable(18f) }
    val ribbonHeight = remember { Animatable(0f) }
    val tailAlpha = remember { Animatable(1f) }
    val tailOffset = remember { Animatable(0f) }
    val fCenterShift = remember { Animatable(-46f) }
    val fScale = remember { Animatable(0.84f) }
    val glowAlpha = remember { Animatable(0f) }
    val overlayAlpha = remember { Animatable(1f) }
    val latestOnFinished by rememberUpdatedState(onFinished)

    LaunchedEffect(Unit) {
        // Crisp ~2.4s Netflix-style intro: FLUX reveal -> LUX fades -> F zooms to fill screen -> fades out
        revealAlpha.animateTo(1f, tween(240, easing = FastOutSlowInEasing))
        ribbonHeight.animateTo(1f, tween(280, easing = FastOutSlowInEasing))
        letterSpacing.animateTo(3.5f, tween(300, easing = FastOutSlowInEasing))
        fScale.animateTo(1.03f, tween(220, easing = FastOutSlowInEasing))
        delay(120L)

        // Slide "F" to exact screen center while "LUX" dissolves
        tailOffset.animateTo(24f, tween(180, easing = FastOutSlowInEasing))
        tailAlpha.animateTo(0f, tween(160, easing = FastOutSlowInEasing))
        fCenterShift.animateTo(0f, tween(200, easing = FastOutSlowInEasing))
        glowAlpha.animateTo(0.85f, tween(120))

        // Enlarge "F" dramatically to fill the entire viewport, then fade into Flux
        fScale.animateTo(34f, tween(420, easing = androidx.compose.animation.core.EaseInExpo))
        overlayAlpha.animateTo(0f, tween(220, easing = FastOutSlowInEasing))
        latestOnFinished()
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .graphicsLayer { this.alpha = overlayAlpha.value }
            .background(Color.Black)
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {},
        contentAlignment = Alignment.Center,
    ) {
        // Cinema spectral vertical ribbons behind FLUX reveal
        Row(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .graphicsLayer {
                    scaleY = ribbonHeight.value
                    scaleX = fScale.value.coerceAtMost(2.5f)
                    this.alpha = 0.30f * tailAlpha.value
                },
        ) {
            listOf(Color(0xFFE50914), Color(0xFFFF4F6D), Color(0xFF4CC9FF), Color(0xFFE50914)).forEach { col ->
                Box(
                    modifier = Modifier
                        .width(14.dp)
                        .height(160.dp)
                        .background(
                            Brush.verticalGradient(
                                listOf(Color.Transparent, col, Color.Transparent),
                            ),
                        ),
                )
            }
        }

        // Crimson zoom glow during giant F expansion
        Box(
            modifier = Modifier
                .size(220.dp)
                .graphicsLayer {
                    scaleX = (fScale.value * 0.65f).coerceAtLeast(1f)
                    scaleY = (fScale.value * 0.65f).coerceAtLeast(1f)
                    this.alpha = glowAlpha.value * 0.35f * (1f - (fScale.value / 36f)).coerceIn(0f, 1f)
                }
                .background(
                    Brush.radialGradient(
                        listOf(Color(0xFFE50914), Color.Transparent),
                    ),
                ),
        )

        // Wordmark phase ("F" + "LUX") where "F" centers and zooms to fill the screen
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
            modifier = Modifier.graphicsLayer { this.alpha = revealAlpha.value },
        ) {
            // Standalone hero "F" that centers and scales past screen edges
            Text(
                text = "F",
                color = Color(0xFFE50914),
                fontSize = 60.sp,
                fontWeight = FontWeight.Black,
                modifier = Modifier.graphicsLayer {
                    translationX = fCenterShift.value.dp.toPx() * (1f - ((fScale.value - 1f) / 3f).coerceIn(0f, 1f))
                    scaleX = fScale.value
                    scaleY = fScale.value
                },
            )
        }

        // Dissolving "LUX" tail positioned just to the right of F during the wordmark hold
        Text(
            text = "LUX",
            color = Color(0xFFE50914),
            fontSize = 60.sp,
            fontWeight = FontWeight.Black,
            letterSpacing = letterSpacing.value.sp,
            modifier = Modifier.graphicsLayer {
                translationX = 28.dp.toPx() + tailOffset.value.dp.toPx()
                this.alpha = revealAlpha.value * tailAlpha.value
                scaleX = fScale.value.coerceAtMost(1.1f)
                scaleY = fScale.value.coerceAtMost(1.1f)
            },
        )
    }
}
