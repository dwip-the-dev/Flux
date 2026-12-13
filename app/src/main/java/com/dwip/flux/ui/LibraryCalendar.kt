package com.dwip.flux.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.ColorPainter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import coil.compose.AsyncImage
import com.dwip.flux.data.AiringRef
import com.dwip.flux.data.DebridCloudFile
import com.dwip.flux.data.DownloadStatus
import com.dwip.flux.data.DownloadTask
import com.dwip.flux.data.HistoryEntry
import com.dwip.flux.data.LocalTorrentEntry
import com.dwip.flux.data.MediaItem
import com.dwip.flux.data.MediaKind
import com.dwip.flux.data.ReleaseCalendar
import com.dwip.flux.data.Util
import com.dwip.flux.data.WatchedMediaRecord
import com.dwip.flux.ui.glass.LiquidGlassCard
import com.dwip.flux.ui.glass.LiquidGlassChip
import com.dwip.flux.ui.glass.LiquidGlassOrb
import com.kashif_e.backdrop.Backdrop
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

// Agenda-only calendar: followed-series airings grouped by day. A month
// grid is omitted for now — followed-series refs are sparse, so a grid
// would mostly render empty cells; revisit if refs gain denser data.
@Composable
internal fun CalendarAgendaTab(
    refs: List<AiringRef>,
    itemsByKey: Map<String, MediaItem>,
    hasFollowedSeries: Boolean,
    backdrop: Backdrop,
    onOpenWatchlist: () -> Unit,
    onItemClick: (MediaItem) -> Unit,
) {
    val palette = LocalFluxPalette.current
    val zone = remember { ZoneId.systemDefault() }
    val nowMs = remember(refs) { System.currentTimeMillis() }
    val upcomingByDay = remember(refs, nowMs, zone) {
        ReleaseCalendar.groupByDay(ReleaseCalendar.upcoming(refs, nowMs, horizonDays = 30), zone)
    }
    val recentByDay = remember(refs, nowMs, zone) {
        val weekAgoMs = nowMs - 7L * 24L * 60L * 60L * 1000L
        ReleaseCalendar.groupByDay(
            refs.filter { it.airEpochMs < nowMs && it.airEpochMs >= weekAgoMs },
            zone,
        )
    }
    // Occurrence-keyed calendar rows: raw "${key}_${airEpochMs}" keys crash the
    // LazyColumn if the same episode ref appears twice in one day (duplicate
    // addon airings), and the recent list's entries.reversed() plus per-row
    // substringBefore item resolution re-ran on every DSL composition.
    val upcomingKeyed = remember(upcomingByDay) {
        upcomingByDay.mapValues { (_, dayRefs) ->
            occurrenceKeyed(dayRefs) { "${it.key}_${it.airEpochMs}" }
        }
    }
    val recentKeyedReversed = remember(recentByDay) {
        recentByDay.entries.reversed().map { (day, dayRefs) ->
            day to occurrenceKeyed(dayRefs) { "${it.key}_${it.airEpochMs}" }
        }
    }
    val resolvedItems = remember(upcomingByDay, recentByDay, itemsByKey) {
        val resolved = HashMap<AiringRef, MediaItem?>()
        upcomingByDay.values.forEach { refs ->
            refs.forEach { ref ->
                resolved[ref] = itemsByKey[ref.key] ?: itemsByKey[ref.key.substringBefore(":S")]
            }
        }
        recentByDay.values.forEach { refs ->
            refs.forEach { ref ->
                resolved[ref] = itemsByKey[ref.key] ?: itemsByKey[ref.key.substringBefore(":S")]
            }
        }
        resolved
    }
    val dayFormatter = remember { DateTimeFormatter.ofPattern("EEE, MMM d", Locale.US) }

    if (upcomingByDay.isEmpty() && recentByDay.isEmpty()) {
        Box(
            modifier = Modifier.fillMaxSize().padding(horizontal = 24.dp),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (!hasFollowedSeries) {
                    Text(
                        text = "No series to track yet",
                        style = MaterialTheme.typography.titleMedium,
                        color = Color.White,
                        textAlign = TextAlign.Center,
                    )
                    Text(
                        text = "Calendar shows upcoming and recently aired episodes for series you follow. Bookmark a series in your Watchlist or start watching one, and its episodes will appear here.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = palette.textMuted,
                        textAlign = TextAlign.Center,
                    )
                    LiquidGlassChip(
                        label = "Open Watchlist",
                        selected = false,
                        onClick = onOpenWatchlist,
                        backdrop = backdrop,
                    )
                } else {
                    Text(
                        text = "Nothing scheduled right now",
                        style = MaterialTheme.typography.titleMedium,
                        color = Color.White,
                        textAlign = TextAlign.Center,
                    )
                    Text(
                        text = "No dated episodes found for your followed series in the next 30 days or the past week. New seasons usually appear here once their air dates are published.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = palette.textMuted,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }
        return
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 116.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (upcomingByDay.isNotEmpty()) {
            item(key = "cal_upcoming_header") {
                Text(
                    text = "Coming up",
                    style = MaterialTheme.typography.titleMedium,
                    color = Color.White,
                    fontWeight = FontWeight.Bold,
                )
            }
            upcomingKeyed.forEach { (day, dayRefs) ->
                item(key = "cal_day_$day") {
                    Text(
                        text = calendarDayLabel(day, nowMs, zone, dayFormatter),
                        style = MaterialTheme.typography.titleSmall,
                        color = palette.accentVariant,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                items(dayRefs, key = { it.first }) { (_, ref) ->
                    CalendarAiringRow(
                        ref = ref,
                        item = resolvedItems[ref],
                        nowMs = nowMs,
                        zone = zone,
                        backdrop = backdrop,
                        onItemClick = onItemClick,
                    )
                }
            }
        }
        if (recentByDay.isNotEmpty()) {
            item(key = "cal_recent_header") {
                Text(
                    text = "Recently aired",
                    style = MaterialTheme.typography.titleMedium,
                    color = Color.White,
                    fontWeight = FontWeight.Bold,
                )
            }
            recentKeyedReversed.forEach { (day, dayRefs) ->
                item(key = "cal_recent_day_$day") {
                    Text(
                        text = calendarDayLabel(day, nowMs, zone, dayFormatter),
                        style = MaterialTheme.typography.titleSmall,
                        color = palette.accentVariant,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                items(dayRefs, key = { it.first }) { (_, ref) ->
                    CalendarAiringRow(
                        ref = ref,
                        item = resolvedItems[ref],
                        nowMs = nowMs,
                        zone = zone,
                        backdrop = backdrop,
                        onItemClick = onItemClick,
                    )
                }
            }
        }
    }
}

@Composable
internal fun CalendarAiringRow(
    ref: AiringRef,
    item: MediaItem?,
    nowMs: Long,
    zone: ZoneId,
    backdrop: Backdrop,
    onItemClick: (MediaItem) -> Unit,
) {
    val palette = LocalFluxPalette.current
    val context = LocalContext.current
    val thumbUrl = item?.backdrop ?: item?.poster
    val thumbModel = remember(context, thumbUrl) { thumbRequest(context, thumbUrl) }
    val thumbPlaceholder = remember(palette.surfaceCard) { ColorPainter(palette.surfaceCard) }
    // Date math + label building ran on every row recomposition for stable refs.
    val days = remember(ref.airEpochMs, nowMs, zone) {
        ReleaseCalendar.daysUntil(ref.airEpochMs, nowMs, zone)
    }
    val countdown = remember(days) {
        when {
            days == 0L -> "Today"
            days == 1L -> "Tomorrow"
            days > 1L -> "in ${days}d"
            days == -1L -> "Yesterday"
            else -> "${-days}d ago"
        }
    }
    val episodeLabel = remember(ref.season, ref.episode, ref.episodeTitle) {
        listOfNotNull(
            if (ref.season != null && ref.episode != null) {
                "S${ref.season.toString().padStart(2, '0')}E${ref.episode.toString().padStart(2, '0')}"
            } else {
                null
            },
            ref.episodeTitle?.takeIf { it.isNotBlank() },
        ).joinToString(" · ").ifBlank { "New episode" }
    }

    LiquidGlassCard(
        backdrop = backdrop,
        cornerRadius = 18.dp,
        lightweight = true,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .clickable(enabled = item != null) { item?.let(onItemClick) },
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AsyncImage(
                model = thumbModel,
                contentDescription = ref.title,
                contentScale = ContentScale.Crop,
                placeholder = thumbPlaceholder,
                modifier = Modifier
                    .width(56.dp)
                    .height(72.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(palette.surfaceCard),
            )
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = ref.title,
                    style = MaterialTheme.typography.titleMedium,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = episodeLabel,
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.accentVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(palette.accent.copy(alpha = 0.20f))
                    .padding(horizontal = 8.dp, vertical = 3.dp),
            ) {
                Text(
                    text = countdown,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (days >= 0L) palette.accentVariant else palette.textMuted,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                )
            }
        }
    }
}

internal fun calendarDayLabel(
    day: LocalDate,
    nowMs: Long,
    zone: ZoneId,
    formatter: DateTimeFormatter,
): String {
    val today = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
    val formatted = day.format(formatter)
    return when (day) {
        today -> "Today · $formatted"
        today.plusDays(1) -> "Tomorrow · $formatted"
        today.minusDays(1) -> "Yesterday · $formatted"
        else -> formatted
    }
}

internal val LOCAL_TORRENT_DATE_FORMATTER: DateTimeFormatter =
    DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.US)

internal fun formatLocalTorrentDate(ms: Long): String {
    if (ms <= 0L) return ""
    return runCatching {
        Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).format(LOCAL_TORRENT_DATE_FORMATTER)
    }.getOrDefault("")
}

internal fun formatMs(ms: Long): String {
    if (ms <= 0L) return "0:00"
    val totalSec = ms / 1000L
    val h = totalSec / 3600L
    val m = (totalSec % 3600L) / 60L
    val s = totalSec % 60L
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}
