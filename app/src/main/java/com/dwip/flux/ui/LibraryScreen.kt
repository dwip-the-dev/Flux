package com.dwip.flux.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.SubcomposeAsyncImage
import com.dwip.flux.data.DebridCloudFile
import com.dwip.flux.data.DownloadStatus
import com.dwip.flux.data.DownloadTask
import com.dwip.flux.data.HistoryEntry
import com.dwip.flux.data.LocalTorrentEntry
import com.dwip.flux.data.MediaItem
import com.dwip.flux.data.Util
import com.dwip.flux.data.WatchedMediaRecord
import com.dwip.flux.ui.glass.LiquidGlassCard
import com.dwip.flux.ui.glass.LiquidGlassChip
import com.dwip.flux.ui.glass.LiquidGlassOrb
import com.kashif_e.backdrop.Backdrop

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
    onRemoveHistory: (String) -> Unit,
    onClearHistory: () -> Unit,
    onClearWatchlist: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalFluxPalette.current
    var tab by remember { mutableIntStateOf(0) }
    val ongoingRecords = remember(watchedRecords) {
        watchedRecords.filter { it.item.kind == com.dwip.flux.data.MediaKind.SERIES && !it.isCompleted }
    }
    val completedRecords = remember(watchedRecords) {
        watchedRecords.filter { it.item.kind != com.dwip.flux.data.MediaKind.SERIES || it.isCompleted }
    }

    LaunchedEffect(requestedTab) {
        if (requestedTab != null) {
            tab = requestedTab.coerceIn(0, if (hasDebridCloud) 5 else 4)
            onTabConsumed()
        }
    }

    LaunchedEffect(hasDebridCloud, tab) {
        // Tabs shrink from 6 to 5 when Debrid Cloud goes away; don't leave the
        // stale index 5 selected (no chip would match it).
        if (!hasDebridCloud && tab > 4) {
            tab = 4
        }
    }

    LaunchedEffect(tab, hasDebridCloud) {
        if (tab == 5 && hasDebridCloud && debridCloudFiles.isEmpty() && !debridCloudLoading) {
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
                tab == 5 && hasDebridCloud -> {
                    LiquidGlassChip(
                        label = if (debridCloudLoading) "Loading…" else "Refresh",
                        selected = false,
                        onClick = onRefreshDebridCloud,
                        backdrop = backdrop,
                    )
                }
                (tab == 0 && watchlist.isNotEmpty()) || (tab == 3 && history.isNotEmpty()) -> {
                    LiquidGlassChip(
                        label = "Clear",
                        selected = false,
                        onClick = { if (tab == 0) onClearWatchlist() else onClearHistory() },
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
            val tabLabels = buildList {
                add("Watchlist (${watchlist.size})")
                add("Ongoing (${ongoingRecords.size})")
                add("Watched (${completedRecords.size})")
                add("History (${history.size})")
                add("Downloads (${downloads.size})")
                if (hasDebridCloud) add("Debrid Cloud (${debridCloudFiles.size})")
            }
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
                if (watchlist.isEmpty()) {
                    Box(modifier = Modifier.fillMaxSize().padding(horizontal = 24.dp), contentAlignment = Alignment.Center) {
                        Text("Bookmark movies or series to build your glass shelf.", color = palette.textMuted, textAlign = TextAlign.Center)
                    }
                } else {
                    val keyedWatchlist = remember(watchlist) {
                        watchlist.mapIndexed { index, item -> "${item.id}_$index" to item }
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
                        ongoingRecords.mapIndexed { index, rec -> "${rec.item.imdbId ?: rec.item.id}_$index" to rec }
                    }
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(3),
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 16.dp, bottom = 116.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        gridItems(keyedOngoing, key = { it.first }, contentType = { "ongoing_poster" }) { (_, rec) ->
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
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
                        completedRecords.mapIndexed { index, rec -> "${rec.item.imdbId ?: rec.item.id}_$index" to rec }
                    }
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(3),
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 16.dp, bottom = 116.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        gridItems(keyedCompleted, key = { it.first }, contentType = { "watched_poster" }) { (_, rec) ->
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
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
                        history.mapIndexed { index, entry ->
                            "${entry.item.id}_${entry.season ?: 0}_${entry.episode ?: 0}_$index" to entry
                        }
                    }
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 116.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        items(keyedHistory, key = { it.first }, contentType = { "history_row" }) { (_, entry) ->
                            // No Role.Button on the container: it always contains the
                            // delete LiquidGlassOrb button, so the orb is the row's button.
                            LiquidGlassCard(
                                backdrop = backdrop,
                                cornerRadius = 18.dp,
                                lightweight = true,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(18.dp))
                                    .clickable { onHistoryClick(entry) },
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    SubcomposeAsyncImage(
                                        model = entry.episodeThumb ?: entry.item.backdrop ?: entry.item.poster,
                                        contentDescription = entry.item.title,
                                        contentScale = ContentScale.Crop,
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
                                                        .background(Brush.horizontalGradient(palette.accentGradient)),
                                                )
                                            }
                                            Spacer(modifier = Modifier.height(4.dp))
                                            Text(
                                                text = "${formatMs(entry.positionMs)} / ${formatMs(entry.durationMs)}",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = palette.textMuted,
                                            )
                                        }
                                    }
                                    Spacer(modifier = Modifier.width(8.dp))
                                    LiquidGlassOrb(
                                        onClick = { onRemoveHistory(entry.item.id) },
                                        backdrop = backdrop,
                                        size = 36.dp,
                                    ) {
                                        Icon(
                                            Icons.Rounded.DeleteOutline,
                                            contentDescription = "Remove",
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
                    localTorrents.mapIndexed { index, entry -> "${entry.infoHash}_$index" to entry }
                }
                val keyedDownloads = remember(downloads) {
                    downloads.mapIndexed { index, dl -> "${dl.id}_$index" to dl }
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
                            LiquidGlassCard(
                                backdrop = backdrop,
                                cornerRadius = 18.dp,
                                lightweight = true,
                                modifier = Modifier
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
                                            text = entry.displayName?.takeIf { it.isNotBlank() }
                                                ?: entry.infoHash.takeIf { it.isNotBlank() }
                                                ?: entry.magnetUri,
                                            style = MaterialTheme.typography.titleMedium,
                                            color = Color.White,
                                            fontWeight = FontWeight.Bold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Text(
                                            text = listOfNotNull(
                                                Util.formatBytes(entry.sizeBytes ?: 0L),
                                                entry.infoHash.take(12).takeIf { it.isNotBlank() },
                                                formatLocalTorrentDate(entry.addedAtMs).takeIf { it.isNotBlank() },
                                            ).joinToString(" · "),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = palette.textMuted,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    Spacer(modifier = Modifier.width(6.dp))
                                    LiquidGlassOrb(onClick = { onPlayLocalTorrent(entry) }, backdrop = backdrop, size = 36.dp, active = true) {
                                        Icon(Icons.Rounded.PlayArrow, contentDescription = "Play torrent", tint = Color.White, modifier = Modifier.size(18.dp))
                                    }
                                    Spacer(modifier = Modifier.width(6.dp))
                                    LiquidGlassOrb(onClick = { onRemoveLocalTorrent(entry.infoHash) }, backdrop = backdrop, size = 36.dp) {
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
                        items(keyedDownloads, key = { it.first }) { (_, dl) ->
                            // No Role.Button on the container: every row contains
                            // play/pause/resume + delete LiquidGlassOrb buttons.
                            LiquidGlassCard(
                                backdrop = backdrop,
                                cornerRadius = 18.dp,
                                lightweight = true,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(18.dp))
                                    .clickable(enabled = dl.status == DownloadStatus.COMPLETED) {
                                        if (dl.status == DownloadStatus.COMPLETED) onPlayDownload(dl)
                                    },
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    SubcomposeAsyncImage(
                                        model = dl.item.backdrop ?: dl.item.poster,
                                        contentDescription = dl.item.title,
                                        contentScale = ContentScale.Crop,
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
                                            text = listOfNotNull(dl.quality, dl.sourceLabel.takeIf { it.isNotBlank() }).joinToString(" · "),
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
                                                        .background(Brush.horizontalGradient(palette.accentGradient)),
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
                                    when (dl.status) {
                                        DownloadStatus.COMPLETED -> {
                                            LiquidGlassOrb(onClick = { onPlayDownload(dl) }, backdrop = backdrop, size = 36.dp, active = true) {
                                                Icon(Icons.Rounded.PlayArrow, contentDescription = "Play offline", tint = Color.White, modifier = Modifier.size(18.dp))
                                            }
                                        }
                                        DownloadStatus.DOWNLOADING -> {
                                            LiquidGlassOrb(onClick = { onPauseDownload(dl.id) }, backdrop = backdrop, size = 36.dp) {
                                                Icon(Icons.Rounded.Pause, contentDescription = "Pause", tint = Color.White, modifier = Modifier.size(18.dp))
                                            }
                                        }
                                        else -> {
                                            LiquidGlassOrb(onClick = { onResumeDownload(dl.id) }, backdrop = backdrop, size = 36.dp) {
                                                Icon(Icons.Rounded.PlayArrow, contentDescription = "Resume", tint = Color.White, modifier = Modifier.size(18.dp))
                                            }
                                        }
                                    }
                                    Spacer(modifier = Modifier.width(6.dp))
                                    LiquidGlassOrb(onClick = { onRemoveDownload(dl.id) }, backdrop = backdrop, size = 36.dp) {
                                        Icon(Icons.Rounded.DeleteOutline, contentDescription = "Remove", tint = palette.textMuted, modifier = Modifier.size(18.dp))
                                    }
                                }
                            }
                        }
                    }
                }
            }
            5 -> {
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
                            debridCloudFiles.mapIndexed { index, cf ->
                                "${cf.provider.key}_${cf.kind.name}_${cf.id}_$index" to cf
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
                            items(keyedDebridCloud, key = { it.first }) { (_, cf) ->
                                LiquidGlassCard(
                                    backdrop = backdrop,
                                    cornerRadius = 18.dp,
                                    modifier = Modifier.fillMaxWidth(),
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
                                        LiquidGlassOrb(onClick = { onStreamDebridFile(cf) }, backdrop = backdrop, size = 38.dp, active = true) {
                                            Icon(Icons.Rounded.PlayArrow, contentDescription = "Stream", tint = Color.White, modifier = Modifier.size(19.dp))
                                        }
                                        Spacer(modifier = Modifier.width(6.dp))
                                        LiquidGlassOrb(onClick = { onDeleteDebridFile(cf) }, backdrop = backdrop, size = 38.dp) {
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
}

private fun formatLocalTorrentDate(ms: Long): String {
    if (ms <= 0L) return ""
    return runCatching {
        java.text.SimpleDateFormat("MMM d, yyyy", java.util.Locale.US).format(java.util.Date(ms))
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
