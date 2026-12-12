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

// Watchlist MediaItems carry no added-at timestamp, so Date added is not
// offered there; Original order preserves the prefs order by default.
private val WATCHLIST_SORT_FIELDS = setOf(
    ListSortField.ORIGINAL_ORDER,
    ListSortField.TITLE,
    ListSortField.YEAR,
    ListSortField.RATING,
)

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun LibraryScreen(
    watchlist: List<MediaItem>,
    history: List<HistoryEntry>,
    watchedRecords: List<WatchedMediaRecord> = emptyList(),
    downloads: List<DownloadTask> = emptyList(),
    watchedIds: Set<String> = emptySet(),
    requestedTab: Int? = null,
    onTabConsumed: () -> Unit = {},
    hasDebridCloud: Boolean = false,
    debridCloudFiles: List<DebridCloudFile> = emptyList(),
    debridCloudLoading: Boolean = false,
    debridCloudError: String? = null,
    onRefreshDebridCloud: () -> Unit = {},
    onStreamDebridFile: (DebridCloudFile) -> Unit = {},
    onDeleteDebridFile: (DebridCloudFile) -> Unit = {},
    // Local torrent index (Downloads tab section). No existing callback fits:
    // onPlayDownload takes a DownloadTask and onStreamDebridFile a
    // DebridCloudFile, neither a magnet/LocalTorrentEntry. Defaults keep
    // existing call sites compiling; MainActivity wiring lands at integration.
    localTorrents: List<LocalTorrentEntry> = emptyList(),
    onPlayLocalTorrent: (LocalTorrentEntry) -> Unit = {},
    onRemoveLocalTorrent: (String) -> Unit = {},
    backdrop: Backdrop,
    onItemClick: (MediaItem) -> Unit,
    onHistoryClick: (HistoryEntry) -> Unit = { onItemClick(it.item) },
    onPlayDownload: (DownloadTask) -> Unit = {},
    onPauseDownload: (String) -> Unit = {},
    onResumeDownload: (String) -> Unit = {},
    onRemoveDownload: (String) -> Unit = {},
    // Queue affordances. MainActivity wiring lands at integration:
    // onMoveDownload -> vm.moveDownloadTask (exists). Pause/resume-all have
    // no VM function yet, so they stay null (chips hidden) until one exists.
    onMoveDownload: (String, Int) -> Unit = { _, _ -> },
    onPauseAllDownloads: (() -> Unit)? = null,
    onResumeAllDownloads: (() -> Unit)? = null,
    // Calendar agenda (tab 5). calendarRefs are AiringRefs built by the
    // integrator from followed series (see data/ReleaseCalendar);
    // calendarItems maps the series key embedded in AiringRef.key
    // (imdbId ?: id, before ":S..E..") to its MediaItem so a row can open
    // DetailScreen via onItemClick. Unresolved rows render non-clickable.
    calendarRefs: List<AiringRef> = emptyList(),
    calendarItems: Map<String, MediaItem> = emptyMap(),
    onRemoveHistory: (String) -> Unit,
    onClearHistory: () -> Unit,
    onClearWatchlist: () -> Unit,
    // History-row actions (integrator wires VM side): removing from Continue
    // Watching must keep the history entry; hiding deletes it. Defaults are
    // no-ops until wired — Hide additionally falls back to onRemoveHistory.
    onRemoveFromContinueWatching: (MediaItem) -> Unit = {},
    onHideHistoryItem: (MediaItem) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val palette = LocalFluxPalette.current
    val context = LocalContext.current
    var tab by remember { mutableIntStateOf(0) }
    var watchlistOptions by remember { mutableStateOf(ListOptions()) }
    var listOptionsSheetOpen by remember { mutableStateOf(false) }
    var historyActionEntry by remember { mutableStateOf<HistoryEntry?>(null) }
    val ongoingRecords = remember(watchedRecords) {
        watchedRecords.filter { it.item.kind == com.dwip.flux.data.MediaKind.SERIES && !it.isCompleted }
    }
    val completedRecords = remember(watchedRecords) {
        watchedRecords.filter { it.item.kind != com.dwip.flux.data.MediaKind.SERIES || it.isCompleted }
    }
    val hasFollowedSeries = remember(watchlist, history, watchedRecords) {
        // Short-circuiting any{} scans: the old version materialized three
        // concatenated/mapped lists just to test for one series row.
        watchlist.any { it.kind == MediaKind.SERIES } ||
            history.any { it.item.kind == MediaKind.SERIES } ||
            watchedRecords.any { it.item.kind == MediaKind.SERIES }
    }
    val tabLabels = remember(
        watchlist.size, ongoingRecords.size, completedRecords.size,
        history.size, downloads.size, hasDebridCloud, debridCloudFiles.size,
    ) {
        buildList {
            add("Watchlist (${watchlist.size})")
            add("Ongoing (${ongoingRecords.size})")
            add("Watched (${completedRecords.size})")
            add("History (${history.size})")
            add("Downloads (${downloads.size})")
            add("Calendar")
            if (hasDebridCloud) add("Debrid Cloud (${debridCloudFiles.size})")
        }
    }

    LaunchedEffect(requestedTab) {
        if (requestedTab != null) {
            tab = requestedTab.coerceIn(0, if (hasDebridCloud) 6 else 5)
            onTabConsumed()
        }
    }

    LaunchedEffect(hasDebridCloud, tab) {
        // Tabs: 0 Watchlist, 1 Ongoing, 2 Watched, 3 History, 4 Downloads,
        // 5 Calendar, 6 Debrid Cloud (only when hasDebridCloud). When Debrid
        // goes away index 6 matches no chip, so fall back to Downloads (4).
        if (!hasDebridCloud && tab > 5) {
            tab = 4
        }
    }

    LaunchedEffect(tab, hasDebridCloud) {
        if (tab == 6 && hasDebridCloud && debridCloudFiles.isEmpty() && !debridCloudLoading) {
            onRefreshDebridCloud()
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .statusBarsPadding()
            .padding(top = 12.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Library", style = MaterialTheme.typography.headlineMedium, color = Color.White)
            Spacer(modifier = Modifier.weight(1f))
            when {
                tab == 6 && hasDebridCloud -> {
                    LiquidGlassChip(
                        label = if (debridCloudLoading) "Loading…" else "Refresh",
                        selected = false,
                        onClick = onRefreshDebridCloud,
                        backdrop = backdrop,
                    )
                }
                tab == 0 && watchlist.isNotEmpty() -> {
                    LiquidGlassChip(
                        label = "Options",
                        selected = !watchlistOptions.isDefault,
                        onClick = { listOptionsSheetOpen = true },
                        backdrop = backdrop,
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    LiquidGlassChip(
                        label = "Clear",
                        selected = false,
                        onClick = onClearWatchlist,
                        backdrop = backdrop,
                    )
                }
                tab == 3 && history.isNotEmpty() -> {
                    LiquidGlassChip(
                        label = "Clear",
                        selected = false,
                        onClick = onClearHistory,
                        backdrop = backdrop,
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        Row(
            modifier = Modifier
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            tabLabels.forEachIndexed { idx, label ->
                LiquidGlassChip(
                    label = label,
                    selected = tab == idx,
                    onClick = { tab = idx },
                    backdrop = backdrop,
                )
            }
        }

        Spacer(modifier = Modifier.height(4.dp))

        when (tab) {
            0 -> {
                // Options-sheet sorting/filtering over the watchlist. Watched
                // comes from watchedIds; in-progress from resumable history rows.
                val visibleWatchlist = remember(watchlist, watchlistOptions, watchedIds, history) {
                    // Decorate-sort at the call site: ListOptionsLogic's comparator
                    // re-runs its selectors per comparison, so year/rating regex
                    // parses and title lowercase are precomputed once per item (O(n))
                    // into lookup maps. The watchedState selector previously also ran
                    // a history.any{} scan per item (O(n*h)); in-progress history ids
                    // (item id + imdbId, matching the old cross-id conditions) are now
                    // one set built once, and the selector is O(1) set/map reads.
                    val inProgressIds = HashSet<String>()
                    history.forEach { h ->
                        if (!h.isNextUp && h.progress > 0.02f && h.progress < 0.88f) {
                            inProgressIds.add(h.item.id)
                            h.item.imdbId?.let { inProgressIds.add(it) }
                        }
                    }
                    val titles = HashMap<MediaItem, String>(watchlist.size)
                    val years = HashMap<MediaItem, Int?>(watchlist.size)
                    val ratings = HashMap<MediaItem, Float?>(watchlist.size)
                    val watchedStates = HashMap<MediaItem, ListWatchedState>(watchlist.size)
                    watchlist.forEach { item ->
                        titles[item] = item.title.lowercase(Locale.ROOT)
                        years[item] = parseMediaYear(item.year)
                        ratings[item] = parseMediaRating(item.rating)
                        val inWatched = watchedIds.contains(item.id) ||
                            (item.imdbId != null && watchedIds.contains(item.imdbId))
                        val inProgress = !inWatched &&
                            (item.id in inProgressIds || (item.imdbId != null && item.imdbId in inProgressIds))
                        watchedStates[item] = when {
                            inWatched -> ListWatchedState.WATCHED
                            inProgress -> ListWatchedState.IN_PROGRESS
                            else -> ListWatchedState.UNWATCHED
                        }
                    }
                    ListOptionsLogic.apply(
                        items = watchlist,
                        options = watchlistOptions,
                        title = { titles[it].orEmpty() },
                        year = { years[it] },
                        rating = { ratings[it] },
                        watchedState = { watchedStates[it] ?: ListWatchedState.UNWATCHED },
                    )
                }
                if (watchlist.isEmpty()) {
                    Box(modifier = Modifier.fillMaxSize().padding(horizontal = 24.dp), contentAlignment = Alignment.Center) {
                        Text("Bookmark movies or series to build your glass shelf.", color = palette.textMuted, textAlign = TextAlign.Center)
                    }
                } else if (visibleWatchlist.isEmpty()) {
                    Box(modifier = Modifier.fillMaxSize().padding(horizontal = 24.dp), contentAlignment = Alignment.Center) {
                        Text("No titles match the selected filter.", color = palette.textMuted, textAlign = TextAlign.Center)
                    }
                } else {
                    val keyedWatchlist = remember(visibleWatchlist) {
                        occurrenceKeyed(visibleWatchlist) { it.id }
                    }
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(3),
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 16.dp, bottom = 116.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        gridItems(keyedWatchlist, key = { it.first }, contentType = { "poster" }) { (_, item) ->
                            val isW = watchedIds.contains(item.id) || (item.imdbId != null && watchedIds.contains(item.imdbId))
                            NuvioPosterCard(
                                item = item,
                                onClick = { onItemClick(item) },
                                compact = true,
                                isWatched = isW,
                                modifier = Modifier.animateItem(
                                    placementSpec = spring(stiffness = 600f, dampingRatio = 0.9f),
                                    fadeInSpec = tween(220),
                                ),
                            )
                        }
                    }
                }
            }

            1 -> {
                if (ongoingRecords.isEmpty()) {
                    Box(modifier = Modifier.fillMaxSize().padding(horizontal = 24.dp), contentAlignment = Alignment.Center) {
                        Text("Series you are currently watching appear here.", color = palette.textMuted, textAlign = TextAlign.Center)
                    }
                } else {
                    val keyedOngoing = remember(ongoingRecords) {
                        occurrenceKeyed(ongoingRecords) { it.item.imdbId ?: it.item.id }
                    }
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(3),
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 16.dp, bottom = 116.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        gridItems(keyedOngoing, key = { it.first }, contentType = { "ongoing_poster" }) { (_, rec) ->
                            Column(
                                modifier = Modifier.animateItem(
                                    placementSpec = spring(stiffness = 600f, dampingRatio = 0.9f),
                                    fadeInSpec = tween(220),
                                ),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                NuvioPosterCard(
                                    item = rec.item,
                                    onClick = { onItemClick(rec.item) },
                                    compact = true,
                                    isWatched = false,
                                )
                                Text(
                                    text = if (rec.totalEpisodesCount > 0) {
                                        "${rec.watchedEpisodesCount}/${rec.totalEpisodesCount} eps"
                                    } else {
                                        "${rec.watchedEpisodesCount} eps"
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = palette.accentVariant,
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                }
            }

            2 -> {
                if (completedRecords.isEmpty()) {
                    Box(modifier = Modifier.fillMaxSize().padding(horizontal = 24.dp), contentAlignment = Alignment.Center) {
                        Text("Completed movies & series appear here.", color = palette.textMuted, textAlign = TextAlign.Center)
                    }
                } else {
                    val keyedCompleted = remember(completedRecords) {
                        occurrenceKeyed(completedRecords) { it.item.imdbId ?: it.item.id }
                    }
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(3),
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 16.dp, bottom = 116.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        gridItems(keyedCompleted, key = { it.first }, contentType = { "watched_poster" }) { (_, rec) ->
                            Column(
                                modifier = Modifier.animateItem(
                                    placementSpec = spring(stiffness = 600f, dampingRatio = 0.9f),
                                    fadeInSpec = tween(220),
                                ),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                NuvioPosterCard(
                                    item = rec.item,
                                    onClick = { onItemClick(rec.item) },
                                    compact = true,
                                    isWatched = true,
                                )
                                Text(
                                    text = if (rec.item.kind == com.dwip.flux.data.MediaKind.SERIES) {
                                        "Completed · ${rec.watchedEpisodesCount} eps"
                                    } else {
                                        rec.item.year ?: "Watched"
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color(0xFF6EE7B7),
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                }
            }

            3 -> {
                if (history.isEmpty()) {
                    Box(modifier = Modifier.fillMaxSize().padding(horizontal = 24.dp), contentAlignment = Alignment.Center) {
                        Text("Recently watched items appear here with resume progress.", color = palette.textMuted, textAlign = TextAlign.Center)
                    }
                } else {
                    val keyedHistory = remember(history) {
                        occurrenceKeyed(history) {
                            "${it.item.id}_${it.season ?: 0}_${it.episode ?: 0}"
                        }
                    }
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 116.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        items(keyedHistory, key = { it.first }, contentType = { "history_row" }) { (_, entry) ->
                            // No Role.Button on the container: it always contains the
                            // MoreVert LiquidGlassOrb button, so the orb is the row's button.
                            // Long-press mirrors the orb: both open the action dialog.
                            val thumbUrl = entry.episodeThumb ?: entry.item.backdrop ?: entry.item.poster
                            val thumbModel = remember(context, thumbUrl) { thumbRequest(context, thumbUrl) }
                            // Placeholder painter + progress brush + time label are
                            // stable per entry; allocating them per recomposition made
                            // every parent-driven row recompose pay painter/brush/string churn.
                            val thumbPlaceholder = remember(palette.surfaceCard) { ColorPainter(palette.surfaceCard) }
                            val progressBrush = remember(palette.accentGradient) { Brush.horizontalGradient(palette.accentGradient) }
                            val timeText = remember(entry.positionMs, entry.durationMs) {
                                "${formatMs(entry.positionMs)} / ${formatMs(entry.durationMs)}"
                            }
                            val rowInteraction = remember { MutableInteractionSource() }
                            LiquidGlassCard(
                                backdrop = backdrop,
                                cornerRadius = 18.dp,
                                lightweight = true,
                                modifier = Modifier
                                    .animateItem(
                                        placementSpec = spring(stiffness = 600f, dampingRatio = 0.9f),
                                        fadeInSpec = tween(220),
                                    )
                                    .pressScale(rowInteraction)
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(18.dp))
                                    .combinedClickable(
                                        interactionSource = rowInteraction,
                                        indication = null,
                                        onClick = { onHistoryClick(entry) },
                                        onLongClick = { historyActionEntry = entry },
                                    ),
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    AsyncImage(
                                        model = thumbModel,
                                        contentDescription = entry.item.title,
                                        contentScale = ContentScale.Crop,
                                        placeholder = thumbPlaceholder,
                                        modifier = Modifier
                                            .width(114.dp)
                                            .height(66.dp)
                                            .clip(RoundedCornerShape(12.dp))
                                            .background(palette.surfaceCard),
                                    )
                                    Spacer(modifier = Modifier.width(12.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = entry.item.title,
                                            style = MaterialTheme.typography.titleMedium,
                                            color = Color.White,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        entry.episodeLabel?.let {
                                            Text(
                                                text = if (entry.isNextUp) "Next Up · $it" else it,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = palette.accentVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                        if (!entry.isNextUp) {
                                            Spacer(modifier = Modifier.height(6.dp))
                                            Box(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .height(4.dp)
                                                    .clip(CircleShape)
                                                    .background(Color.White.copy(alpha = 0.16f)),
                                            ) {
                                                Box(
                                                    modifier = Modifier
                                                        .fillMaxWidth(entry.progress.coerceAtLeast(0.05f))
                                                        .height(4.dp)
                                                        .clip(CircleShape)
                                                        .background(progressBrush),
                                                )
                                            }
                                            Spacer(modifier = Modifier.height(4.dp))
                                            Text(
                                                text = timeText,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = palette.textMuted,
                                            )
                                        }
                                    }
                                    Spacer(modifier = Modifier.width(8.dp))
                                    LiquidGlassOrb(
                                        onClick = { historyActionEntry = entry },
                                        backdrop = backdrop,
                                        size = 36.dp,
                                        lightweight = true,
                                    ) {
                                        Icon(
                                            Icons.Rounded.MoreVert,
                                            contentDescription = "More actions for ${entry.item.title}",
                                            tint = palette.textMuted,
                                            modifier = Modifier.size(18.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            4 -> {
                // Downloads tab: local-torrent section on top, then downloads.
                // (Own tab would shift the conditional Debrid Cloud index 5.)
                val keyedLocalTorrents = remember(localTorrents) {
                    occurrenceKeyed(localTorrents) { it.infoHash }
                }
                // Stable identity keys (no index suffix): index keys churned
                // on every insert/reorder/sort, disposing and recomposing
                // every shifted row (and replaying its animateItem fade).
                val keyedDownloads = remember(downloads) {
                    occurrenceKeyed(downloads) { it.id }
                }
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 116.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    item(key = "local_torrents_header") {
                        Text(
                            text = "Local Torrents (${localTorrents.size})",
                            style = MaterialTheme.typography.titleMedium,
                            color = Color.White,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                    if (localTorrents.isEmpty()) {
                        item(key = "local_torrents_empty") {
                            Text(
                                text = "No local torrents yet",
                                style = MaterialTheme.typography.bodyMedium,
                                color = palette.textMuted,
                            )
                        }
                    } else {
                        items(keyedLocalTorrents, key = { it.first }, contentType = { "local_torrent_row" }) { (_, entry) ->
                            // Date formatting (DateTimeFormatter.format) + list join ran
                            // unremembered on every row recomposition for stable fields.
                            val torrentTitle = remember(entry.displayName, entry.infoHash, entry.magnetUri) {
                                entry.displayName?.takeIf { it.isNotBlank() }
                                    ?: entry.infoHash.takeIf { it.isNotBlank() }
                                    ?: entry.magnetUri
                            }
                            val torrentSubtitle = remember(entry.sizeBytes, entry.infoHash, entry.addedAtMs) {
                                listOfNotNull(
                                    Util.formatBytes(entry.sizeBytes ?: 0L),
                                    entry.infoHash.take(12).takeIf { it.isNotBlank() },
                                    formatLocalTorrentDate(entry.addedAtMs).takeIf { it.isNotBlank() },
                                ).joinToString(" · ")
                            }
                            LiquidGlassCard(
                                backdrop = backdrop,
                                cornerRadius = 18.dp,
                                lightweight = true,
                                modifier = Modifier
                                    .animateItem(
                                        placementSpec = spring(stiffness = 600f, dampingRatio = 0.9f),
                                        fadeInSpec = tween(220),
                                    )
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(18.dp))
                                    .clickable { onPlayLocalTorrent(entry) },
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(48.dp)
                                            .clip(RoundedCornerShape(12.dp))
                                            .background(palette.surfaceCard),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(Icons.Rounded.PlayArrow, contentDescription = null, tint = palette.textMuted, modifier = Modifier.size(22.dp))
                                    }
                                    Spacer(modifier = Modifier.width(12.dp))
                                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Text(
                                            text = torrentTitle,
                                            style = MaterialTheme.typography.titleMedium,
                                            color = Color.White,
                                            fontWeight = FontWeight.Bold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Text(
                                            text = torrentSubtitle,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = palette.textMuted,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    Spacer(modifier = Modifier.width(6.dp))
                                    LiquidGlassOrb(onClick = { onPlayLocalTorrent(entry) }, backdrop = backdrop, size = 36.dp, active = true, lightweight = true) {
                                        Icon(Icons.Rounded.PlayArrow, contentDescription = "Play torrent", tint = Color.White, modifier = Modifier.size(18.dp))
                                    }
                                    Spacer(modifier = Modifier.width(6.dp))
                                    LiquidGlassOrb(onClick = { onRemoveLocalTorrent(entry.infoHash) }, backdrop = backdrop, size = 36.dp, lightweight = true) {
                                        Icon(Icons.Rounded.DeleteOutline, contentDescription = "Remove local torrent", tint = palette.textMuted, modifier = Modifier.size(18.dp))
                                    }
                                }
                            }
                        }
                    }
                    if (downloads.isEmpty()) {
                        item(key = "downloads_empty") {
                            Box(
                                modifier = Modifier.fillMaxWidth().padding(vertical = 28.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text("Downloaded movies & episodes appear here for offline playback.", color = palette.textMuted)
                            }
                        }
                    } else {
                        item(key = "downloads_header") {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = "Downloads (${downloads.size})",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = Color.White,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.weight(1f),
                                )
                                if (onPauseAllDownloads != null) {
                                    LiquidGlassChip(label = "Pause all", selected = false, onClick = onPauseAllDownloads, backdrop = backdrop)
                                    Spacer(modifier = Modifier.width(8.dp))
                                }
                                if (onResumeAllDownloads != null) {
                                    LiquidGlassChip(label = "Resume all", selected = false, onClick = onResumeAllDownloads, backdrop = backdrop)
                                }
                            }
                        }
                        itemsIndexed(
                            keyedDownloads,
                            key = { _, pair -> pair.first },
                            contentType = { _, _ -> "download_row" },
                        ) { index, (_, dl) ->
                            // No Role.Button on the container: every row contains
                            // play/pause/resume + delete LiquidGlassOrb buttons.
                            val thumbUrl = dl.item.backdrop ?: dl.item.poster
                            val thumbModel = remember(context, thumbUrl) { thumbRequest(context, thumbUrl) }
                            // Stable per-row painter/brush: download rows recompose on
                            // every progress tick, and these allocated per recomposition.
                            val thumbPlaceholder = remember(palette.surfaceCard) { ColorPainter(palette.surfaceCard) }
                            val progressBrush = remember(palette.accentGradient) { Brush.horizontalGradient(palette.accentGradient) }
                            val downloadMeta = remember(dl.quality, dl.sourceLabel) {
                                listOfNotNull(dl.quality, dl.sourceLabel.takeIf { it.isNotBlank() }).joinToString(" · ")
                            }
                            val rowInteraction = remember { MutableInteractionSource() }
                            LiquidGlassCard(
                                backdrop = backdrop,
                                cornerRadius = 18.dp,
                                lightweight = true,
                                modifier = Modifier
                                    .animateItem(
                                        placementSpec = spring(stiffness = 600f, dampingRatio = 0.9f),
                                        fadeInSpec = tween(220),
                                    )
                                    .pressScale(rowInteraction)
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(18.dp))
                                    .clickable(
                                        interactionSource = rowInteraction,
                                        indication = null,
                                        enabled = dl.status == DownloadStatus.COMPLETED,
                                    ) {
                                        if (dl.status == DownloadStatus.COMPLETED) onPlayDownload(dl)
                                    },
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    AsyncImage(
                                        model = thumbModel,
                                        contentDescription = dl.item.title,
                                        contentScale = ContentScale.Crop,
                                        placeholder = thumbPlaceholder,
                                        modifier = Modifier
                                            .width(104.dp)
                                            .height(64.dp)
                                            .clip(RoundedCornerShape(12.dp))
                                            .background(palette.surfaceCard),
                                    )
                                    Spacer(modifier = Modifier.width(12.dp))
                                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Text(
                                            text = dl.item.title,
                                            style = MaterialTheme.typography.titleMedium,
                                            color = Color.White,
                                            fontWeight = FontWeight.Bold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Text(
                                            text = downloadMeta,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = palette.textMuted,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        if (dl.status != DownloadStatus.COMPLETED) {
                                            Box(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .height(4.dp)
                                                    .clip(CircleShape)
                                                    .background(Color.White.copy(alpha = 0.16f)),
                                            ) {
                                                Box(
                                                    modifier = Modifier
                                                        .fillMaxWidth(dl.progress.coerceAtLeast(0.04f))
                                                        .height(4.dp)
                                                        .clip(CircleShape)
                                                        .background(progressBrush),
                                                )
                                            }
                                        }
                                        val statusTxt = when (dl.status) {
                                            DownloadStatus.COMPLETED -> "Offline Ready · ${Util.formatBytes(dl.bytesDownloaded) ?: dl.sizeLabel.orEmpty()}"
                                            DownloadStatus.DOWNLOADING -> {
                                                val spd = Util.formatBytes(dl.speedBps)?.let { "$it/s" } ?: ""
                                                val pct = if (dl.totalBytes > 0) "${(dl.progress * 100).toInt()}%" else Util.formatBytes(dl.bytesDownloaded).orEmpty()
                                                "Downloading $pct $spd".trim()
                                            }
                                            DownloadStatus.QUEUED -> "Queued…"
                                            DownloadStatus.PAUSED -> dl.errorMessage ?: "Paused (${Util.formatBytes(dl.bytesDownloaded).orEmpty()})"
                                            DownloadStatus.FAILED -> dl.errorMessage ?: "Failed"
                                        }
                                        Text(
                                            text = statusTxt,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = if (dl.status == DownloadStatus.COMPLETED) Color(0xFF6EE7B7) else if (dl.status == DownloadStatus.FAILED) Color(0xFFFF7A7A) else palette.textMuted,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        IconButton(
                                            onClick = { onMoveDownload(dl.id, index - 1) },
                                            enabled = index > 0,
                                            modifier = Modifier.size(28.dp),
                                        ) {
                                            Icon(
                                                Icons.Rounded.KeyboardArrowUp,
                                                contentDescription = "Move download up",
                                                tint = if (index > 0) Color.White else palette.textMuted.copy(alpha = 0.35f),
                                                modifier = Modifier.size(18.dp),
                                            )
                                        }
                                        IconButton(
                                            onClick = { onMoveDownload(dl.id, index + 1) },
                                            enabled = index < keyedDownloads.lastIndex,
                                            modifier = Modifier.size(28.dp),
                                        ) {
                                            Icon(
                                                Icons.Rounded.KeyboardArrowDown,
                                                contentDescription = "Move download down",
                                                tint = if (index < keyedDownloads.lastIndex) Color.White else palette.textMuted.copy(alpha = 0.35f),
                                                modifier = Modifier.size(18.dp),
                                            )
                                        }
                                    }
                                    Spacer(modifier = Modifier.width(6.dp))
                                    when (dl.status) {
                                        DownloadStatus.COMPLETED -> {
                                            LiquidGlassOrb(onClick = { onPlayDownload(dl) }, backdrop = backdrop, size = 36.dp, active = true, lightweight = true) {
                                                Icon(Icons.Rounded.PlayArrow, contentDescription = "Play offline", tint = Color.White, modifier = Modifier.size(18.dp))
                                            }
                                        }
                                        DownloadStatus.DOWNLOADING -> {
                                            LiquidGlassOrb(onClick = { onPauseDownload(dl.id) }, backdrop = backdrop, size = 36.dp, lightweight = true) {
                                                Icon(Icons.Rounded.Pause, contentDescription = "Pause", tint = Color.White, modifier = Modifier.size(18.dp))
                                            }
                                        }
                                        else -> {
                                            LiquidGlassOrb(onClick = { onResumeDownload(dl.id) }, backdrop = backdrop, size = 36.dp, lightweight = true) {
                                                Icon(Icons.Rounded.PlayArrow, contentDescription = "Resume", tint = Color.White, modifier = Modifier.size(18.dp))
                                            }
                                        }
                                    }
                                    Spacer(modifier = Modifier.width(6.dp))
                                    LiquidGlassOrb(onClick = { onRemoveDownload(dl.id) }, backdrop = backdrop, size = 36.dp, lightweight = true) {
                                        Icon(Icons.Rounded.DeleteOutline, contentDescription = "Remove", tint = palette.textMuted, modifier = Modifier.size(18.dp))
                                    }
                                }
                            }
                        }
                    }
                }
            }
            5 -> {
                CalendarAgendaTab(
                    refs = calendarRefs,
                    itemsByKey = calendarItems,
                    hasFollowedSeries = hasFollowedSeries,
                    backdrop = backdrop,
                    onOpenWatchlist = { tab = 0 },
                    onItemClick = onItemClick,
                )
            }

            6 -> {
                when {
                    debridCloudLoading && debridCloudFiles.isEmpty() -> {
                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(color = Color.White, strokeWidth = 2.dp, modifier = Modifier.size(28.dp))
                        }
                    }
                    debridCloudFiles.isEmpty() -> {
                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Column(
                                modifier = Modifier.padding(horizontal = 24.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    debridCloudError ?: "Your Debrid cloud is empty.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = palette.textMuted,
                                    textAlign = TextAlign.Center,
                                )
                                LiquidGlassChip(
                                    label = "Reload Cloud",
                                    selected = true,
                                    onClick = onRefreshDebridCloud,
                                    backdrop = backdrop,
                                )
                            }
                        }
                    }
                    else -> {
                        val keyedDebridCloud = remember(debridCloudFiles) {
                            occurrenceKeyed(debridCloudFiles) {
                                "${it.provider.key}_${it.kind.name}_${it.id}"
                            }
                        }
                        LazyColumn(
                            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 104.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            if (debridCloudError != null) {
                                item(key = "cloud_err") {
                                    Text(
                                        debridCloudError,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = Color(0xFFFF9B9B),
                                        modifier = Modifier.padding(bottom = 4.dp),
                                    )
                                }
                            }
                            items(keyedDebridCloud, key = { it.first }, contentType = { "debrid_row" }) { (_, cf) ->
                                LiquidGlassCard(
                                    backdrop = backdrop,
                                    cornerRadius = 18.dp,
                                    modifier = Modifier
                                        .animateItem(
                                            placementSpec = spring(stiffness = 600f, dampingRatio = 0.9f),
                                            fadeInSpec = tween(220),
                                        )
                                        .fillMaxWidth(),
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 14.dp, vertical = 12.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                            Row(
                                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                            ) {
                                                Box(
                                                    modifier = Modifier
                                                        .clip(RoundedCornerShape(6.dp))
                                                        .background(palette.accent.copy(alpha = 0.25f))
                                                        .padding(horizontal = 6.dp, vertical = 2.dp),
                                                ) {
                                                    Text(
                                                        cf.provider.label,
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = Color.White,
                                                        fontWeight = FontWeight.Bold,
                                                    )
                                                }
                                                Text(
                                                    "${cf.sizeLabel} · ${cf.status}",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = Color(0xFF6EE7B7),
                                                    maxLines = 1,
                                                )
                                            }
                                            Text(
                                                text = cf.name,
                                                style = MaterialTheme.typography.bodyMedium,
                                                color = Color.White,
                                                fontWeight = FontWeight.SemiBold,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                        Spacer(modifier = Modifier.width(8.dp))
                                        LiquidGlassOrb(onClick = { onStreamDebridFile(cf) }, backdrop = backdrop, size = 38.dp, active = true, lightweight = true) {
                                            Icon(Icons.Rounded.PlayArrow, contentDescription = "Stream", tint = Color.White, modifier = Modifier.size(19.dp))
                                        }
                                        Spacer(modifier = Modifier.width(6.dp))
                                        LiquidGlassOrb(onClick = { onDeleteDebridFile(cf) }, backdrop = backdrop, size = 38.dp, lightweight = true) {
                                            Icon(Icons.Rounded.DeleteOutline, contentDescription = "Delete from cloud", tint = palette.textMuted, modifier = Modifier.size(18.dp))
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (listOptionsSheetOpen) {
        ListOptionsSheet(
            options = watchlistOptions,
            onOptionsChange = { watchlistOptions = it },
            onDismiss = { listOptionsSheetOpen = false },
            availableSortFields = WATCHLIST_SORT_FIELDS,
        )
    }

    historyActionEntry?.let { entry ->
        Dialog(onDismissRequest = { historyActionEntry = null }) {
            LiquidGlassCard(
                backdrop = backdrop,
                cornerRadius = 20.dp,
                lightweight = true,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = entry.item.title,
                        style = MaterialTheme.typography.titleMedium,
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "Remove from Continue Watching keeps your history and watched episodes; Hide from history deletes the entry.",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.textMuted,
                    )
                    HistoryActionRow(
                        title = "Remove from Continue Watching",
                        subtitle = "History and watched episodes stay untouched.",
                        onClick = {
                            onRemoveFromContinueWatching(entry.item)
                            historyActionEntry = null
                        },
                    )
                    HistoryActionRow(
                        title = "Hide from history",
                        subtitle = "Deletes this entry from History.",
                        onClick = {
                            // Both delete the entry; calling both is idempotent
                            // and keeps Hide working via onRemoveHistory until
                            // the integrator wires onHideHistoryItem in the VM.
                            onHideHistoryItem(entry.item)
                            onRemoveHistory(entry.item.id)
                            historyActionEntry = null
                        },
                    )
                    TextButton(onClick = { historyActionEntry = null }) {
                        Text("Cancel", color = palette.textMuted)
                    }
                }
            }
        }
    }
}

@Composable
private fun HistoryActionRow(
    title: String,
    subtitle: String,
    onClick: () -> Unit,
) {
    val palette = LocalFluxPalette.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClickLabel = title, onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(text = title, style = MaterialTheme.typography.titleSmall, color = Color.White, fontWeight = FontWeight.SemiBold)
        Text(text = subtitle, style = MaterialTheme.typography.bodySmall, color = palette.textMuted)
    }
}

// Agenda-only calendar: followed-series airings grouped by day. A month
// grid is omitted for now — followed-series refs are sparse, so a grid
// would mostly render empty cells; revisit if refs gain denser data.
@Composable
private fun CalendarAgendaTab(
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
private fun CalendarAiringRow(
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

private fun calendarDayLabel(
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

private val LOCAL_TORRENT_DATE_FORMATTER: DateTimeFormatter =
    DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.US)

private fun formatLocalTorrentDate(ms: Long): String {
    if (ms <= 0L) return ""
    return runCatching {
        Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).format(LOCAL_TORRENT_DATE_FORMATTER)
    }.getOrDefault("")
}

private fun formatMs(ms: Long): String {
    if (ms <= 0L) return "0:00"
    val totalSec = ms / 1000L
    val h = totalSec / 3600L
    val m = (totalSec % 3600L) / 60L
    val s = totalSec % 60L
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}
