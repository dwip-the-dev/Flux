package com.dwip.flux.ui

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.view.LayoutInflater
import android.view.ViewGroup
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.layout.LazyLayoutCacheWindow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.EmojiEvents
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.NotificationsNone
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.SmartDisplay
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarBorder
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.media3.common.MediaItem as Media3Item
import androidx.media3.common.MimeTypes
import androidx.media3.common.Player
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import coil.compose.AsyncImagePainter
import com.dwip.flux.R
import com.dwip.flux.data.ArtworkTintRoles
import com.dwip.flux.data.CastMember
import com.dwip.flux.data.DeviceCapabilities
import com.dwip.flux.data.DownloadConfig
import com.dwip.flux.data.EpisodeItem
import com.dwip.flux.data.FileLink
import com.dwip.flux.data.Http
import com.dwip.flux.data.MediaItem
import com.dwip.flux.data.MediaKind
import com.dwip.flux.data.ReleaseCalendar
import com.dwip.flux.data.StreamOption
import com.dwip.flux.data.TrailerItem
import com.dwip.flux.data.TraktClient
import com.dwip.flux.data.Util
import com.dwip.flux.ui.glass.LiquidGlassButton
import com.dwip.flux.ui.glass.LiquidGlassCard
import com.dwip.flux.ui.glass.LiquidGlassChip
import com.dwip.flux.ui.glass.LiquidGlassOrb
import com.kashif_e.backdrop.Backdrop
import com.kashif_e.backdrop.backdrops.layerBackdrop
import com.kashif_e.backdrop.backdrops.rememberLayerBackdrop
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

internal enum class StreamSortOrder(val label: String) {
    BEST_MATCH("Best match"),
    FASTEST_SEEDS("Fastest (Seeds ↓)"),
    QUALITY("Quality ↓"),
    INSTANT_FIRST("Instant first"),
    SIZE("Largest size"),
}

/**
 * Sticky top bar for [DetailScreen]. [alphaState] is read in this leaf's
 * composition only (fade timing/visibility) and in draw phase inside the
 * graphicsLayer blocks, so DetailScreen itself no longer recomposes per
 * animation frame. The gradient keeps its full-strength stops and is faded
 * by the layer alpha, which is exactly the previous per-stop alpha scaling.
 */
@Composable
internal fun StickyDetailHeader(
    alphaState: State<Float>,
    title: String,
    inWatchlist: Boolean,
    backdrop: Backdrop,
    onBack: () -> Unit,
    onToggleWatchlist: () -> Unit,
) {
    val alpha = alphaState.value
    val gradientBrush = remember {
        Brush.verticalGradient(
            listOf(
                Color.Black.copy(alpha = 0.85f),
                Color.Black.copy(alpha = 0.45f),
                Color.Transparent,
            ),
        )
    }
    Box(modifier = Modifier.fillMaxWidth()) {
        // matchParentSize (not fillMaxSize): this Box wraps the content Box's
        // height, and fillMaxSize here would stretch the gradient (and its
        // stops) over the full incoming screen height.
        Box(
            modifier = Modifier
                .matchParentSize()
                .graphicsLayer { this.alpha = alphaState.value }
                .background(gradientBrush),
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 16.dp, vertical = 10.dp),
        ) {
            LiquidGlassOrb(
                onClick = onBack,
                backdrop = backdrop,
                modifier = Modifier.align(Alignment.CenterStart),
            ) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back", tint = Color.White)
            }

            if (alpha > 0.05f) {
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .graphicsLayer { this.alpha = alphaState.value },
                ) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleLarge,
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .align(Alignment.Center)
                            .padding(horizontal = 60.dp),
                    )
                    LiquidGlassOrb(
                        onClick = onToggleWatchlist,
                        backdrop = backdrop,
                        active = inWatchlist,
                        modifier = Modifier.align(Alignment.CenterEnd),
                    ) {
                        Icon(
                            imageVector = if (inWatchlist) Icons.Rounded.Check else Icons.Rounded.Add,
                            contentDescription = "Watchlist",
                            tint = Color.White,
                        )
                    }
                }
            }
        }
    }
}

internal val SIZE_MB_REGEX = Regex("([0-9]+(?:\\.[0-9]+)?)")

internal fun parseSizeMb(size: String?): Double {
    if (size.isNullOrBlank()) return 0.0
    // Hoisted pattern: this ran inside the download sort comparator
    // (per comparison) and per row, compiling a fresh Regex every call.
    val num = SIZE_MB_REGEX.find(size)?.groupValues?.get(1)?.toDoubleOrNull() ?: return 0.0
    return if (size.contains("GB", ignoreCase = true)) num * 1024.0 else num
}

@Composable
internal fun MetaCreditRow(label: String, value: String) {
    val palette = LocalFluxPalette.current
    Row {
        Text(
            text = "$label:  ",
            style = MaterialTheme.typography.bodySmall,
            color = palette.textMuted,
            fontWeight = FontWeight.SemiBold,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall,
            color = Color.White,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
internal fun CastPortraitItem(
    member: CastMember,
    onClick: () -> Unit = {},
) {
    val palette = LocalFluxPalette.current
    val context = LocalContext.current
    val photoModel = remember(context, member.photo) { posterRequest(context, member.photo) }
    val initials = remember(member.name) {
        val parts = member.name.trim().split(" ").filter { it.isNotBlank() }
        when {
            parts.size >= 2 -> "${parts.first().first().uppercaseChar()}${parts.last().first().uppercaseChar()}"
            parts.size == 1 -> parts.first().take(2).uppercase()
            else -> "?"
        }
    }

    Column(
        modifier = Modifier
            .width(86.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClickLabel = "View ${member.name} profile", onClick = onClick)
            .padding(vertical = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            modifier = Modifier
                .size(76.dp)
                .clip(CircleShape)
                .background(Color.White.copy(alpha = 0.08f))
                .border(0.8.dp, Color.White.copy(alpha = 0.22f), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            if (!member.photo.isNullOrBlank()) {
                AsyncImage(
                    model = photoModel,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Text(
                    text = initials,
                    style = MaterialTheme.typography.titleMedium,
                    color = Color.White.copy(alpha = 0.85f),
                    fontWeight = FontWeight.Bold,
                )
            }
        }
        Text(
            text = member.name,
            style = MaterialTheme.typography.bodySmall,
            color = Color.White,
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth(),
        )
        member.role?.let { role ->
            Text(
                text = role,
                style = MaterialTheme.typography.labelSmall,
                color = palette.textMuted,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
internal fun TrailerGlassCard(
    trailer: TrailerItem,
    year: String?,
    onClick: () -> Unit,
) {
    val palette = LocalFluxPalette.current
    val context = LocalContext.current
    val thumbModel = remember(context, trailer.thumbnailUrl) { backdropRequest(context, trailer.thumbnailUrl) }
    Column(
        modifier = Modifier
            .width(226.dp)
            .clickable(onClickLabel = "Play trailer ${trailer.title}", onClick = onClick),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(128.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(palette.surfaceCard)
                .border(0.8.dp, Color.White.copy(alpha = 0.18f), RoundedCornerShape(16.dp)),
            contentAlignment = Alignment.Center,
        ) {
            AsyncImage(
                model = thumbModel,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.24f)),
            )
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.56f))
                    .border(0.8.dp, Color.White.copy(alpha = 0.45f), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Rounded.PlayArrow, contentDescription = "Play Trailer", tint = Color.White, modifier = Modifier.size(22.dp))
            }
        }
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = trailer.title,
            style = MaterialTheme.typography.titleMedium,
            color = Color.White,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        year?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = palette.textMuted)
        }
    }
}

internal val EPISODE_AIR_DATE_FORMATTER: DateTimeFormatter =
    DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.US)

// EpisodeItem.released is a date string (Cinemeta truncates to yyyy-MM-dd).
// A future date means the episode has not aired: flag it unaired so the row
// can show a countdown chip and dim the artwork. Past/today/unparseable
// dates keep the existing plain released-date subline.
internal fun episodeAirCountdown(released: String?): Pair<Boolean, String?> {
    val raw = released?.trim()?.takeIf { it.isNotEmpty() } ?: return false to null
    val zone = ZoneId.systemDefault()
    val airDate = runCatching { LocalDate.parse(raw.take(10)) }.getOrNull()
        ?: runCatching { OffsetDateTime.parse(raw).atZoneSameInstant(zone).toLocalDate() }.getOrNull()
        ?: runCatching { Instant.parse(raw).atZone(zone).toLocalDate() }.getOrNull()
        ?: return false to null
    val days = ReleaseCalendar.daysUntil(
        airDate.atStartOfDay(zone).toInstant().toEpochMilli(),
        System.currentTimeMillis(),
        zone,
    )
    if (days <= 0L) return false to null
    val whenText = if (days == 1L) "Upcoming tomorrow" else "Upcoming in ${days}d"
    val dateText = airDate.format(EPISODE_AIR_DATE_FORMATTER)
    return true to "$whenText · $dateText"
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun EpisodeGlassRow(
    episode: EpisodeItem,
    backdrop: Backdrop,
    orbBackdrop: Backdrop,
    isWatched: Boolean = false,
    isCurrentTarget: Boolean = false,
    resumeProgress: Float = 0f,
    onToggleWatched: () -> Unit = {},
    onPlay: () -> Unit,
    onDownload: () -> Unit = {},
    onLongPressStreams: () -> Unit,
) {
    val palette = LocalFluxPalette.current
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val thumbModel = remember(context, episode.thumbnail) { thumbRequest(context, episode.thumbnail) }
    val (isUnaired, countdownLabel) = remember(episode.released) { episodeAirCountdown(episode.released) }
    val rowShape = RoundedCornerShape(18.dp)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 5.dp)
            .clip(rowShape)
            .background(if (isCurrentTarget) Color(0xFF1D202A) else Color(0xFF13141A))
            .border(
                width = if (isCurrentTarget) 1.1.dp else 0.75.dp,
                color = if (isCurrentTarget) Color.White.copy(alpha = 0.55f) else Color.White.copy(alpha = 0.12f),
                shape = rowShape,
            )
            .combinedClickable(
                enabled = !isUnaired,
                onClick = onPlay,
                onLongClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    onLongPressStreams()
                },
            ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .width(126.dp)
                    .height(74.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(palette.surfaceCard),
                contentAlignment = Alignment.Center,
            ) {
                if (!episode.thumbnail.isNullOrBlank()) {
                    AsyncImage(
                        model = thumbModel,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxSize()
                            .alpha(if (isUnaired) 0.45f else 1f),
                    )
                } else {
                    Icon(Icons.Rounded.Movie, contentDescription = null, tint = palette.textMuted)
                }
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.56f))
                        .border(0.8.dp, Color.White.copy(alpha = 0.40f), CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Rounded.PlayArrow, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                }
                if (resumeProgress > 0.02f) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .fillMaxWidth()
                            .height(3.5.dp)
                            .background(Color.White.copy(alpha = 0.25f)),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(resumeProgress.coerceIn(0.04f, 0.98f))
                                .height(3.5.dp)
                                .background(Color.White),
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "${episode.episode}. ${episode.title}",
                    style = MaterialTheme.typography.titleMedium,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val subLine = when {
                    isCurrentTarget && resumeProgress > 0.02f -> "Continue · ${(resumeProgress * 100).toInt()}%"
                    isCurrentTarget -> "Up Next"
                    isUnaired -> null
                    else -> episode.released
                }
                subLine?.let {
                    Text(
                        text = it,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (isCurrentTarget) palette.accentVariant else palette.textMuted,
                    )
                }
                countdownLabel?.let { label ->
                    Spacer(modifier = Modifier.height(5.dp))
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(palette.accent.copy(alpha = 0.20f))
                            .padding(horizontal = 8.dp, vertical = 3.dp),
                    ) {
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.accentVariant,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
                episode.overview?.let { ov ->
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = ov,
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.textMuted,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            Spacer(modifier = Modifier.width(4.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                LiquidGlassOrb(onClick = onPlay, backdrop = orbBackdrop, size = 34.dp, lightweight = true, enabled = !isUnaired, enforceMinTouchTarget = false) {
                    Icon(Icons.Rounded.PlayArrow, contentDescription = "Play episode", tint = if (isUnaired) Color.White.copy(alpha = 0.35f) else Color.White, modifier = Modifier.size(17.dp))
                }
                LiquidGlassOrb(onClick = onDownload, backdrop = orbBackdrop, size = 34.dp, lightweight = true, enabled = !isUnaired, enforceMinTouchTarget = false) {
                    Icon(Icons.Rounded.Download, contentDescription = "Download episode", tint = if (isUnaired) Color.White.copy(alpha = 0.35f) else Color.White, modifier = Modifier.size(16.dp))
                }
                LiquidGlassOrb(
                    onClick = onToggleWatched,
                    backdrop = orbBackdrop,
                    size = 34.dp,
                    active = isWatched,
                    lightweight = true,
                    enforceMinTouchTarget = false,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Visibility,
                        contentDescription = if (isWatched) "Watched" else "Mark Watched",
                        tint = if (isWatched) Color(0xFF6EE7B7) else Color.White,
                        modifier = Modifier.size(15.dp),
                    )
                }
            }
        }
    }
}

// Placeholder mirroring FileReleaseGlassCard's shell (bg/border/radius/
// padding/play circle) while stream results are still loading.
@Composable
internal fun StreamSkeletonCard(modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(18.dp)
    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(Color(0xFF14151B))
            .border(0.75.dp, Color.White.copy(alpha = 0.13f), shape),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.14f)),
                )
                Spacer(modifier = Modifier.width(10.dp))
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(0.45f)
                            .height(14.dp)
                            .clip(RoundedCornerShape(7.dp))
                            .background(Color.White.copy(alpha = 0.16f)),
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(0.8f)
                            .height(11.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(Color.White.copy(alpha = 0.10f)),
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Box(
                    modifier = Modifier
                        .width(52.dp)
                        .height(18.dp)
                        .clip(RoundedCornerShape(9.dp))
                        .background(Color.White.copy(alpha = 0.12f)),
                )
                Box(
                    modifier = Modifier
                        .width(38.dp)
                        .height(18.dp)
                        .clip(RoundedCornerShape(9.dp))
                        .background(Color.White.copy(alpha = 0.12f)),
                )
                Box(
                    modifier = Modifier
                        .width(64.dp)
                        .height(18.dp)
                        .clip(RoundedCornerShape(9.dp))
                        .background(Color.White.copy(alpha = 0.12f)),
                )
            }
        }
    }
}

@Suppress("UNUSED_PARAMETER")
@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
internal fun FileReleaseGlassCard(
    file: FileLink,
    backdrop: Backdrop,
    isFastest: Boolean = false,
    onPlay: () -> Unit,
    onLongPressDownload: () -> Unit = {},
) {
    val palette = LocalFluxPalette.current
    val haptics = LocalHapticFeedback.current
    val compat = remember(file.label, file.quality) {
        DeviceCapabilities.checkStreamCompatibility(file.label, file.quality)
    }
    val needsMpvHint = remember(file.likelyHevc10Bit) {
        DeviceCapabilities.prefersMpvFor(file.label + " " + file.url, file.likelyHevc10Bit)
    }
    val mediaFlags = remember(file.label, file.quality) {
        MediaFlags.parse(file.label, file.quality)
    }
    val flagBadges = remember(mediaFlags, file.quality) {
        mediaFlags.badgesExcluding(file.quality)
    }
    val shape = RoundedCornerShape(18.dp)

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(Color(0xFF14151B))
            .border(0.75.dp, Color.White.copy(alpha = 0.13f), shape)
            .combinedClickable(
                onClick = onPlay,
                onLongClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    onLongPressDownload()
                },
            ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.14f))
                        .border(0.7.dp, Color.White.copy(alpha = 0.25f), CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Rounded.PlayArrow, contentDescription = null, tint = Color.White, modifier = Modifier.size(19.dp))
                }
                Spacer(modifier = Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = file.sourceLabel.ifBlank { file.host },
                            style = MaterialTheme.typography.titleMedium,
                            color = Color.White,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        file.trackerSource?.let { tr ->
                            SmallBadge(tr, Color.White.copy(alpha = 0.10f), palette.textMuted)
                        }
                    }
                    Text(
                        text = file.label,
                        style = MaterialTheme.typography.bodySmall,
                        color = Color.White.copy(alpha = 0.85f),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            // FlowRow: badge sets (fastest+quality+seeds+P2P+size+warning) exceed
            // card width on narrow screens; a single Row silently clipped them.
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (isFastest) {
                    SmallBadge("⚡ Fastest", Color(0xFF0E4429), Color(0xFF6EE7B7))
                }
                file.quality?.let {
                    SmallBadge(it, Color.White.copy(alpha = 0.92f), Color.Black)
                }
                // Parsed release flags; resolution dedupes against the quality
                // badge above, leaving codec/HDR/audio/source tags.
                flagBadges.forEach { flag ->
                    MediaFlagBadge(flag)
                }
                file.seeders?.let { seeds ->
                    val (bg, fg) = when {
                        seeds >= 20 -> Color(0xFF1F4D36) to Color(0xFF6EE7B7)
                        seeds >= 5 -> Color(0xFF452E10) to Color(0xFFFCD34D)
                        else -> Color(0xFF4A1822) to Color(0xFFFF8FA3)
                    }
                    val peerPart = file.leechers?.let { " · $it L" }.orEmpty()
                    SmallBadge("$seeds S$peerPart", bg, fg)
                }
                if (file.isTorrent && file.directUrl == null) {
                    SmallBadge("P2P", Color(0xFF2B2048).copy(alpha = 0.88f), Color(0xFFD6BCFA))
                } else if (file.directUrl != null) {
                    SmallBadge("Instant", Color(0xFF1F4D36).copy(alpha = 0.88f), Color(0xFF6EE7B7))
                }
                file.size?.let {
                    SmallBadge(it, Color.White.copy(alpha = 0.12f), Color.White)
                }
                compat.warningBadge?.let { warn ->
                    SmallBadge(
                        text = warn,
                        background = if (compat.compatible) Color(0xFF452414).copy(alpha = 0.85f) else Color(0xFF5A151B).copy(alpha = 0.90f),
                        contentColor = if (compat.compatible) Color(0xFFFFB86C) else Color(0xFFFF9B9B),
                    )
                } ?: if (needsMpvHint) {
                    SmallBadge("libmpv", Color(0xFF452414).copy(alpha = 0.85f), Color(0xFFFFB86C))
                } else {
                    Unit
                }
            }
        }
    }
}

@Composable
internal fun MiniPreviewVideoBox(
    option: StreamOption,
    backdrop: Backdrop,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val dataSourceFactory = remember {
        OkHttpDataSource.Factory(Http.playerClient).setUserAgent(Http.UA)
    }
    val player = remember(option) {
        ExoPlayer.Builder(context)
            .setMediaSourceFactory(DefaultMediaSourceFactory(dataSourceFactory))
            .build()
    }
    var playing by remember(player) { mutableStateOf(true) }

    LaunchedEffect(option) {
        dataSourceFactory.setDefaultRequestProperties(
            buildMap {
                put("User-Agent", Http.UA)
                putAll(option.headers)
            },
        )
        val b = Media3Item.Builder().setUri(option.url)
        if (option.isHls) b.setMimeType(MimeTypes.APPLICATION_M3U8)
        player.setMediaItem(b.build())
        player.prepare()
        player.playWhenReady = true
    }

    DisposableEffect(player) {
        val l = object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                playing = isPlaying
            }
        }
        player.addListener(l)
        onDispose {
            player.removeListener(l)
            player.release()
        }
    }

    Box(modifier = modifier) {
        AndroidView(
            factory = { ctx ->
                (LayoutInflater.from(ctx).inflate(R.layout.flux_texture_player_view, null, false) as PlayerView).apply {
                    useController = false
                    layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                    this.player = player
                }
            },
            // Rebind on option change: the factory captures the first
            // player, so without update the view keeps playing (a player
            // DisposableEffect has already released) the previous source.
            update = { view -> view.player = player },
            onRelease = { view -> view.player = null },
            modifier = Modifier.fillMaxSize(),
        )
        LiquidGlassOrb(
            onClick = {
                if (player.isPlaying) player.pause() else player.play()
            },
            backdrop = backdrop,
            size = 34.dp,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(8.dp),
        ) {
            Icon(
                imageVector = if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                contentDescription = "Play/Pause preview",
                tint = Color.White,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}
