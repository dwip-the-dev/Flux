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
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val posterModel = remember(context, item.poster) { posterRequest(context, item.poster) }
    val posterFailedState = remember(item.poster) { mutableStateOf(item.poster.isNullOrBlank()) }
    var posterFailed by posterFailedState
    // Stable Coil callbacks: Coil 2.x keys its painter (and reload) on the
    // onSuccess/onError instances, so fresh lambdas per recomposition (e.g.
    // every frame of the press-scale animation) restarted the load and
    // thrashed posterFailed. Remembered lambdas over the state holder keep
    // the painter's keys constant for a given poster URL.
    val onPosterError = remember(item.poster) { { _: AsyncImagePainter.State.Error -> posterFailedState.value = true } }
    val onPosterSuccess = remember(item.poster) { { _: AsyncImagePainter.State.Success -> posterFailedState.value = false } }
    val borderBrush = remember {
        Brush.verticalGradient(
            listOf(
                Color.White.copy(alpha = 0.26f),
                Color.White.copy(alpha = 0.05f),
            ),
        )
    }
    val sub = remember(item.year, item.addonName) {
        listOfNotNull(item.year, item.addonName?.takeIf { item.year == null }).joinToString(" · ")
    }
    // One remembered placeholder painter for both slots: a fresh ColorPainter per
    // recomposition (press animations recompose cards) churned Coil's painter key.
    val posterPlaceholder = remember(palette.surfaceElevated) { ColorPainter(palette.surfaceElevated) }
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.94f else 1f,
        animationSpec = FluxMotion.pressSpec,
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
                    brush = borderBrush,
                    shape = shape,
                ),
        ) {
            AsyncImage(
                model = posterModel,
                contentDescription = item.title,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
                placeholder = posterPlaceholder,
                error = posterPlaceholder,
                onError = onPosterError,
                onSuccess = onPosterSuccess,
            )
            if (posterFailed) {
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
            }

            // No bottom gradient (audit Q3): the title sits below the image,
            // so a startY-anchored wash only muddied the poster art.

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

/**
 * Identity keys with an occurrence suffix only for true duplicates (the
 * StreamsBrowserOverlay pattern): stable across reorders/insertions, unlike
 * index-suffixed keys, without risking duplicate-key crashes.
 */
internal fun <T> occurrenceKeyed(items: List<T>, baseKey: (T) -> String): List<Pair<String, T>> {
    val counts = mutableMapOf<String, Int>()
    return items.map { item ->
        val base = baseKey(item)
        val n = counts.getOrDefault(base, 0)
        counts[base] = n + 1
        (if (n == 0) base else "$base#$n") to item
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
    modifier: Modifier = Modifier,
    rightEdgeFade: Boolean = false,
) {
    val keyedItems = remember(items) {
        occurrenceKeyed(items) { "${it.source.key}:${it.id}" }
    }
    Column(modifier = modifier) {
        SectionHeader(title = title, subtitle = subtitle)
        Spacer(modifier = Modifier.height(10.dp))
        Box {
            LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(keyedItems, key = { it.first }, contentType = { "poster_card" }) { (_, item) ->
                    val watched = watchedIds.contains(item.id) || (item.imdbId != null && watchedIds.contains(item.imdbId))
                    NuvioPosterCard(
                        item = item,
                        onClick = { onItemClick(item) },
                        onLongClick = if (onItemLongClick != null) { { onItemLongClick(item) } } else null,
                        isWatched = watched,
                        modifier = Modifier
                            .animateItem(
                                placementSpec = spring(stiffness = 600f, dampingRatio = 0.9f),
                                fadeInSpec = tween(220),
                            )
                            .width(126.dp),
                    )
                }
            }
            if (rightEdgeFade) {
                RightEdgeFade(modifier = Modifier.align(Alignment.CenterEnd))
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
    rightEdgeFade: Boolean = false,
) {
    if (entries.isEmpty()) return

    val keyedEntries = remember(entries) {
        occurrenceKeyed(entries) {
            "${it.item.source.key}:${it.item.id}:${it.isNextUp}:${it.season ?: 0}:${it.episode ?: 0}"
        }
    }
    Column {
        SectionHeader(title = "Continue Watching", subtitle = "${entries.size} active")
        Spacer(modifier = Modifier.height(10.dp))
        Box {
            LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(keyedEntries, key = { it.first }, contentType = { "continue_card" }) { (_, entry) ->
                    ContinueCard(
                        entry = entry,
                        onClick = { onEntryClick(entry) },
                        onLongClick = if (onEntryLongClick != null) { { onEntryLongClick(entry) } } else null,
                        modifier = Modifier.animateItem(
                            placementSpec = spring(stiffness = 600f, dampingRatio = 0.9f),
                            fadeInSpec = tween(220),
                        ),
                    )
                }
            }
            if (rightEdgeFade) {
                RightEdgeFade(modifier = Modifier.align(Alignment.CenterEnd))
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ContinueCard(
    entry: HistoryEntry,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val palette = LocalFluxPalette.current
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val thumbUrl = entry.episodeThumb ?: entry.item.backdrop ?: entry.item.poster
    val thumbModel = remember(context, thumbUrl) { backdropRequest(context, thumbUrl) }
    // Static brushes: ContinueCards recompose on press-scale and row insertions;
    // both gradients are pure constants and were rebuilt per composition.
    val cardBorderBrush = remember {
        Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.28f), Color.White.copy(alpha = 0.06f)))
    }
    val cardScrimBrush = remember {
        Brush.verticalGradient(
            colorStops = arrayOf(
                0.0f to Color.Transparent,
                0.42f to Color.Black.copy(alpha = 0.22f),
                1.0f to Color.Black.copy(alpha = 0.88f),
            ),
        )
    }
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier = modifier
            .pressScale(interaction)
            .width(236.dp)
            .aspectRatio(16f / 9f)
            .clip(RoundedCornerShape(16.dp))
            .background(palette.surfaceCard)
            .border(
                width = 0.8.dp,
                brush = cardBorderBrush,
                shape = RoundedCornerShape(16.dp),
            )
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
        AsyncImage(
            model = thumbModel,
            contentDescription = entry.item.title,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
        )
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(cardScrimBrush),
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
