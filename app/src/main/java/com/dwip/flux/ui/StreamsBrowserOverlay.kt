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

@Composable
internal fun StreamsBrowserOverlay(
    state: DetailUiState,
    item: MediaItem,
    backdrop: Backdrop,
    onRefresh: () -> Unit,
    onPlayFile: (FileLink, Boolean) -> Unit,
    onLongPressDownload: (FileLink) -> Unit,
    onSelectOption: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    val palette = LocalFluxPalette.current
    val context = LocalContext.current
    var selectedProvider by remember(item.id, state.activeEpisodeLabel) { mutableStateOf("All") }
    var sortOrder by remember(item.id, state.activeEpisodeLabel) { mutableStateOf(StreamSortOrder.BEST_MATCH) }
    var instantOnly by remember(item.id, state.activeEpisodeLabel) { mutableStateOf(false) }

    val providers = remember(state.matchedFiles) {
        val names = state.matchedFiles.map { it.sourceLabel.ifBlank { it.host }.ifBlank { "Source" } }.distinct()
        listOf("All") + names
    }

    LaunchedEffect(providers) {
        if (selectedProvider !in providers) selectedProvider = "All"
    }
    // Synchronous fallback so a mid-filter provider-list change never renders an
    // empty "no match" frame (or an unselected chip row) before the effect above runs.
    val effectiveProvider = if (selectedProvider in providers) selectedProvider else "All"

    val filteredFiles = remember(state.matchedFiles, effectiveProvider, sortOrder, instantOnly) {
        val base = state.matchedFiles.filter { f ->
            val pName = f.sourceLabel.ifBlank { f.host }.ifBlank { "Source" }
            val matchesProvider = effectiveProvider == "All" || pName == effectiveProvider
            val matchesInstant = !instantOnly || f.directUrl != null || !f.isTorrent
            matchesProvider && matchesInstant
        }
        // Decorate-sort: QUALITY/SIZE keys are parsed once per file (O(n))
        // instead of per comparison (O(n log n) lowercase/regex parses).
        when (sortOrder) {
            StreamSortOrder.BEST_MATCH -> base
            StreamSortOrder.FASTEST_SEEDS -> base.sortedByDescending { it.seeders ?: -1 }
            StreamSortOrder.QUALITY -> {
                val ranks = HashMap<FileLink, Int>(base.size)
                base.forEach { ranks[it] = Util.qualityRank(it.quality, decodes4kMain10 = true) }
                base.sortedBy { ranks[it] ?: 5 }
            }
            StreamSortOrder.INSTANT_FIRST -> base.sortedBy { if (it.directUrl != null) 0 else if (!it.isTorrent) 1 else 2 }
            StreamSortOrder.SIZE -> {
                val sizes = HashMap<FileLink, Long>(base.size)
                base.forEach { sizes[it] = Util.sizeToBytes(it.size) ?: -1L }
                base.sortedByDescending { sizes[it] ?: -1L }
            }
        }
    }

    val maxSeeders = remember(filteredFiles) {
        filteredFiles.mapNotNull { it.seeders }.maxOrNull() ?: 0
    }

    // Stable LazyColumn keys: identity-based (infohash/url) with an
    // occurrence suffix only for true duplicates. Index-based keys
    // churn on every streamed batch insert, forcing full remeasures.
    val itemKeys = remember(filteredFiles) {
        val counts = mutableMapOf<String, Int>()
        filteredFiles.map { f ->
            val base = f.infoHash?.takeIf { it.isNotBlank() }
                ?.let { "ih:${it.lowercase()}:${f.fileIdx ?: -1}" }
                ?: "url:${f.url}|${f.sourceLabel}"
            val n = counts.getOrDefault(base, 0)
            counts[base] = n + 1
            if (n == 0) base else "$base#$n"
        }
    }

    val headerBackdrop = rememberLayerBackdrop()

    // Skeleton loading replaces the spinner row while the first results are
    // still in flight and no files have arrived yet. One shared alpha pulse
    // keeps it cheap; a 0 animator duration scale (reduced motion) freezes
    // it to a static alpha instead of pulsing.
    //
    // The pulse is only created while a skeleton is actually showing, and
    // its value is read inside the items' graphicsLayer (draw phase) below.
    // Previously the infinite transition ran for the overlay's whole
    // lifetime and its alpha was read during composition, recomposing the
    // entire streams browser at 60fps even after results had loaded.
    val skeletonLoading = state.loadingStreams && state.matchedFiles.isEmpty() && state.resolvingFile == null
    val animationsDisabled = remember(context) {
        runCatching {
            Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE) == 0f
        }.getOrDefault(false)
    }
    val skeletonAlphaState: State<Float> = if (skeletonLoading && !animationsDisabled) {
        val skeletonPulse = rememberInfiniteTransition(label = "streamSkeletonPulse")
        skeletonPulse.animateFloat(
            initialValue = 0.45f,
            targetValue = 0.85f,
            animationSpec = infiniteRepeatable(tween(850), RepeatMode.Reverse),
            label = "streamSkeletonAlpha",
        )
    } else {
        remember { mutableFloatStateOf(0.6f) }
    }

    // Same ambient treatment as DownloadSourcesOverlay (audit Q5): the
    // item's own artwork wash behind the list instead of an off-palette
    // navy gradient. The wallpaper feeds headerBackdrop, so the header
    // glass refracts the ambient art just like the download overlay's.
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.background),
    ) {
        AmbientAuroraWallpaper(
            artworkUrl = item.backdrop ?: item.poster,
            modifier = Modifier.layerBackdrop(headerBackdrop),
        )

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 36.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Header: Back Orb + Centered Title / Episode Subtitle
            item(key = "streams_header") {
                Box(modifier = Modifier.fillMaxWidth()) {
                    LiquidGlassOrb(
                        onClick = onDismiss,
                        backdrop = headerBackdrop,
                        size = 42.dp,
                        modifier = Modifier.align(Alignment.CenterStart),
                    ) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back", tint = Color.White)
                    }
                    Column(
                        modifier = Modifier
                            .align(Alignment.Center)
                            .padding(horizontal = 56.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            text = item.title,
                            style = MaterialTheme.typography.titleLarge,
                            color = Color.White,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = state.activeEpisodeLabel?.let { "$it · Hold source to download" } ?: "Tap to play · Hold source to download",
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.textMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            // Provider Filter Chips Row (matches Screenshot 5: Refresh + All + providers)
            item(key = "streams_providers") {
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    item {
                        LiquidGlassOrb(onClick = onRefresh, backdrop = headerBackdrop, size = 38.dp) {
                            Icon(Icons.Rounded.Refresh, contentDescription = "Refresh streams", tint = Color.White, modifier = Modifier.size(18.dp))
                        }
                    }
                    items(providers) { p ->
                        LiquidGlassChip(
                            label = p,
                            selected = effectiveProvider == p,
                            onClick = { selectedProvider = p },
                            backdrop = headerBackdrop,
                        )
                    }
                }
            }

            // Sort + Instant Filter Chips Row (matches Screenshot 5)
            item(key = "streams_filters") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    LiquidGlassChip(
                        label = "↕ ${sortOrder.label}",
                        selected = sortOrder != StreamSortOrder.BEST_MATCH,
                        onClick = {
                            val entries = StreamSortOrder.entries
                            sortOrder = entries[(sortOrder.ordinal + 1) % entries.size]
                        },
                        backdrop = headerBackdrop,
                    )
                    LiquidGlassChip(
                        label = if (instantOnly) "Instant only ×" else "Instant only",
                        selected = instantOnly,
                        onClick = { instantOnly = !instantOnly },
                        backdrop = headerBackdrop,
                    )
                    Spacer(modifier = Modifier.weight(1f))
                    if (effectiveProvider != "All" || sortOrder != StreamSortOrder.BEST_MATCH || instantOnly) {
                        Text(
                            text = "Clear all",
                            style = MaterialTheme.typography.labelMedium,
                            color = palette.textMuted,
                            modifier = Modifier
                                .clip(CircleShape)
                                .clickable(onClickLabel = "Clear all filters") {
                                    selectedProvider = "All"
                                    sortOrder = StreamSortOrder.BEST_MATCH
                                    instantOnly = false
                                }
                                .padding(horizontal = 6.dp, vertical = 4.dp),
                        )
                    }
                }
            }

            // Live 3-stage / Debrid Resolution & Server Picker Card (when resolving a selected link)
            if (state.resolvingFile != null || state.resolvedOptions.isNotEmpty() || state.resolveLogs.isNotEmpty() || state.resolveError != null) {
                item(key = "streams_resolution") {
                    LiquidGlassCard(backdrop = backdrop, cornerRadius = 20.dp, lightweight = true) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            if (!skeletonLoading && (state.loadingStreams || (state.resolvingFile != null && state.resolvedOptions.isEmpty() && state.resolveError == null))) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = Color.White)
                                    Spacer(modifier = Modifier.width(10.dp))
                                    Text(
                                        text = when {
                                            state.loadingStreams && state.matchedFiles.isEmpty() -> "Querying addons, plugins & indexers…"
                                            state.loadingStreams -> "Finding more sources… (${state.matchedFiles.size} ready)"
                                            else -> "Unlocking CDN stream…"
                                        },
                                        style = MaterialTheme.typography.titleSmall,
                                        color = Color.White,
                                    )
                                }
                            }
                            if (state.resolveLogs.isNotEmpty()) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(Color.Black.copy(alpha = 0.45f))
                                        .padding(10.dp),
                                    verticalArrangement = Arrangement.spacedBy(2.dp),
                                ) {
                                    state.resolveLogs.takeLast(5).forEach { line ->
                                        Text(
                                            text = "› $line",
                                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                                            color = Color(0xFFD0D4E0),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }
                            state.resolveError?.let { err ->
                                Text(err, style = MaterialTheme.typography.bodySmall, color = Color(0xFFFF7A7A))
                                val pendingFile = state.resolvingFile
                                if (pendingFile != null && (pendingFile.isTorrent || !pendingFile.externalUrl.isNullOrBlank())) {
                                    val actionUrl = pendingFile.externalUrl ?: pendingFile.url
                                    val buttonText = if (pendingFile.isTorrent) "Open Magnet in Torrent App" else "Open External Link"
                                    LiquidGlassButton(
                                        onClick = {
                                            runCatching {
                                                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(actionUrl)))
                                            }
                                        },
                                        backdrop = headerBackdrop,
                                        primaryWhite = true,
                                        modifier = Modifier.fillMaxWidth(),
                                    ) {
                                        Text(buttonText, color = Color.Black, fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                            if (state.resolvedOptions.isNotEmpty()) {
                                Text("CDN Servers Ready", style = MaterialTheme.typography.labelLarge, color = Color(0xFF6EE7B7))
                                state.resolvedOptions.forEachIndexed { idx, opt ->
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(14.dp))
                                            .background(Color.White.copy(alpha = 0.12f))
                                            .border(0.8.dp, Color.White.copy(alpha = 0.25f), RoundedCornerShape(14.dp))
                                            .clickable(onClickLabel = "Play ${opt.label}") { onSelectOption(idx) }
                                            .padding(12.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Icon(Icons.Rounded.PlayArrow, contentDescription = null, tint = Color.White)
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(opt.label, style = MaterialTheme.typography.titleMedium, color = Color.White)
                                            Text(
                                                text = if (opt.prefersMpv) "libmpv recommended · ${opt.url}" else opt.url,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = palette.textMuted,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            if (filteredFiles.isEmpty() && !state.loadingStreams) {
                item {
                    Text(
                        text = if (state.matchedFiles.isEmpty()) {
                            "No streams from your sources yet. Tap Refresh, or check your addons in Settings."
                        } else {
                            "No streams match the active filter."
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = palette.textMuted,
                        modifier = Modifier.padding(vertical = 24.dp, horizontal = 8.dp),
                    )
                }
            } else if (filteredFiles.isEmpty() && skeletonLoading) {
                itemsIndexed(
                    items = listOf(0, 1, 2),
                    key = { idx, _ -> "stream_skeleton_$idx" },
                    contentType = { _, _ -> "stream_skeleton" },
                ) { idx, _ ->
                    StreamSkeletonCard(
                        modifier = Modifier
                            .graphicsLayer { alpha = skeletonAlphaState.value }
                            .then(
                                if (idx == 0) {
                                    Modifier.semantics { contentDescription = "Loading streams" }
                                } else {
                                    Modifier.clearAndSetSemantics {}
                                },
                            ),
                    )
                }
            } else {
                itemsIndexed(
                    items = filteredFiles,
                    key = { idx, _ -> itemKeys.getOrNull(idx) ?: "stream_$idx" },
                    contentType = { _, _ -> "stream_card" },
                ) { _, file ->
                    val isFastest = maxSeeders >= 10 && file.seeders == maxSeeders
                    FileReleaseGlassCard(
                        file = file,
                        backdrop = backdrop,
                        isFastest = isFastest,
                        onPlay = { onPlayFile(file, false) },
                        onLongPressDownload = { onLongPressDownload(file) },
                    )
                }
            }
        }
    }
}

@Composable
internal fun DownloadSourcesOverlay(
    state: DetailUiState,
    item: MediaItem,
    config: DownloadConfig,
    backdrop: Backdrop,
    onRefresh: () -> Unit,
    onPreviewFile: (FileLink) -> Unit,
    onDismissPreview: () -> Unit,
    onStartDownload: (FileLink) -> Unit,
    onDismiss: () -> Unit,
) {
    val palette = LocalFluxPalette.current
    val overlayBackdrop = rememberLayerBackdrop()
    var previewedFile by remember(item.id) { mutableStateOf<FileLink?>(null) }

    val matchingFiles = remember(state.matchedFiles, config) {
        // Decorate-sort: this remember re-runs on EVERY streamed batch while
        // sources load, and the old comparator re-ran the resolution contains()
        // checks plus the parseSizeMb regex per comparison (2 keys x O(n log n)).
        // Keys are now extracted once per file and the decorated list sorted.
        val maxMb = if (config.maxSizeGb > 0f) config.maxSizeGb * 1024.0 else Double.MAX_VALUE
        state.matchedFiles
            .map { file ->
                val matchesRes = config.preferredResolution == "Auto" ||
                    file.quality.orEmpty().contains(config.preferredResolution, ignoreCase = true) ||
                    (config.preferredResolution == "2160p" && file.quality.equals("4K", ignoreCase = true))
                val resRank = if (matchesRes) 0 else 1
                val sizeRank = if (parseSizeMb(file.size) <= maxMb) 0 else 1
                Triple(resRank, sizeRank, file)
            }
            .sortedWith(compareBy<Triple<Int, Int, FileLink>>({ it.first }, { it.second }))
            .map { it.third }
    }
    val keyedMatchingFiles = remember(matchingFiles) {
        occurrenceKeyed(matchingFiles) { "${it.sourceLabel}_${it.url}" }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black),
    ) {
        AmbientAuroraWallpaper(
            artworkUrl = item.backdrop ?: item.poster,
            modifier = Modifier.layerBackdrop(overlayBackdrop),
        )

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 36.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    LiquidGlassOrb(onClick = onDismiss, backdrop = overlayBackdrop, size = 40.dp) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back", tint = Color.White, modifier = Modifier.size(19.dp))
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Download Source", style = MaterialTheme.typography.titleLarge, color = Color.White, fontWeight = FontWeight.Bold)
                        val prefTxt = buildString {
                            append(config.directoryLabel.ifBlank { "Downloads" })
                            append(" · ")
                            append(config.preferredResolution)
                            if (config.maxSizeGb > 0f) append(" · ≤${config.maxSizeGb.toInt()}GB")
                        }
                        Text(prefTxt, style = MaterialTheme.typography.labelSmall, color = Color(0xFF6EE7B7), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    LiquidGlassOrb(onClick = onRefresh, backdrop = overlayBackdrop, size = 38.dp) {
                        Icon(Icons.Rounded.Refresh, contentDescription = "Refresh", tint = Color.White, modifier = Modifier.size(18.dp))
                    }
                }
            }

            if (state.loadingStreams) {
                item {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        CircularProgressIndicator(color = Color.White, strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
                        Text(
                            text = if (matchingFiles.isEmpty()) "Discovering download sources…" else "Loading more sources… (${matchingFiles.size} ready)",
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.textMuted,
                        )
                    }
                }
            }

            if (matchingFiles.isEmpty() && !state.loadingStreams) {
                item {
                    Text(
                        text = "No downloadable streams from your sources yet. Tap Refresh, or check your addons in Settings.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = palette.textMuted,
                        modifier = Modifier.padding(vertical = 24.dp),
                    )
                }
            } else {
                items(keyedMatchingFiles, key = { it.first }) { (_, file) ->
                    // parseSizeMb runs a regex find over the size string; row
                    // recompositions (batch arrivals above) re-ran it per row.
                    val sizeMb = remember(file.size) { parseSizeMb(file.size) }
                    val overLimit = remember(sizeMb, config.maxSizeGb) {
                        config.maxSizeGb > 0f && sizeMb > config.maxSizeGb * 1024.0
                    }
                    val resMatch = remember(file.quality, config.preferredResolution) {
                        config.preferredResolution == "Auto" ||
                            file.quality.orEmpty().contains(config.preferredResolution, ignoreCase = true) ||
                            (config.preferredResolution == "2160p" && file.quality.equals("4K", ignoreCase = true))
                    }
                    // Hoisted out of the FlowRow below: a remember wedged
                    // between conditional FlowRow children attaches to
                    // subcomposition slots that shift with sibling presence.
                    val downloadFlags = remember(file.label, file.quality) {
                        MediaFlags.parse(file.label, file.quality)
                    }
                    val downloadBadges = remember(downloadFlags, file.quality) {
                        downloadFlags.badgesExcluding(file.quality)
                    }

                    LiquidGlassCard(backdrop = overlayBackdrop, cornerRadius = 18.dp, lightweight = true) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = file.label,
                                style = MaterialTheme.typography.titleSmall,
                                color = Color.White,
                                fontWeight = FontWeight.Bold,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                SmallBadge(file.sourceLabel.ifBlank { file.host }, Color.White.copy(alpha = 0.12f), Color.White)
                                file.quality?.let { q ->
                                    SmallBadge(q, if (resMatch) Color.White else Color.White.copy(alpha = 0.16f), if (resMatch) Color.Black else Color.White)
                                }
                                downloadBadges.forEach { flag ->
                                    MediaFlagBadge(flag)
                                }
                                file.size?.let { sz ->
                                    SmallBadge(
                                        text = if (overLimit) "$sz (> limit)" else sz,
                                        background = if (overLimit) Color(0xFF4A1822) else Color.White.copy(alpha = 0.12f),
                                        contentColor = if (overLimit) Color(0xFFFF8FA3) else Color.White,
                                    )
                                }
                                file.seeders?.let { s ->
                                    SmallBadge("${s}S / ${file.leechers ?: 0}L", Color(0xFF1F4D36), Color(0xFF6EE7B7))
                                }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                                LiquidGlassButton(
                                    onClick = {
                                        previewedFile = file
                                        onPreviewFile(file)
                                    },
                                    backdrop = overlayBackdrop,
                                    height = 40.dp,
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Icon(Icons.Rounded.PlayArrow, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                                    Text("Test / Play", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, textAlign = TextAlign.Center)
                                }
                                LiquidGlassButton(
                                    onClick = { onStartDownload(file) },
                                    backdrop = overlayBackdrop,
                                    primaryWhite = true,
                                    height = 40.dp,
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Icon(Icons.Rounded.Download, contentDescription = null, tint = Color.Black, modifier = Modifier.size(18.dp))
                                    Text("Download", color = Color.Black, fontWeight = FontWeight.Bold, fontSize = 13.sp, textAlign = TextAlign.Center)
                                }
                            }
                        }
                    }
                }
            }
        }

        // Floating Mini Video Preview Player over Download list so user can test source before downloading
        AnimatedVisibility(
            visible = state.previewBusy || state.previewOption != null || state.previewError != null,
            enter = fadeIn() + slideInVertically { it / 4 },
            exit = fadeOut() + slideOutVertically { it / 4 },
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 14.dp),
        ) {
            LiquidGlassCard(
                backdrop = overlayBackdrop,
                cornerRadius = 22.dp,
                frosted = true,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Color.Black.copy(alpha = 0.72f))
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                        Text(
                            text = "Preview Test · ${previewedFile?.sourceLabel ?: item.title}",
                            style = MaterialTheme.typography.titleSmall,
                            color = Color.White,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        LiquidGlassOrb(
                            onClick = {
                                previewedFile = null
                                onDismissPreview()
                            },
                            backdrop = overlayBackdrop,
                            size = 32.dp,
                        ) {
                            Icon(Icons.Rounded.Close, contentDescription = "Close preview", tint = Color.White, modifier = Modifier.size(16.dp))
                        }
                    }

                    when {
                        state.previewBusy -> {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .aspectRatio(16f / 9f)
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(Color.Black),
                                contentAlignment = Alignment.Center,
                            ) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    CircularProgressIndicator(color = Color.White, strokeWidth = 2.dp, modifier = Modifier.size(26.dp))
                                    Text("Buffering video preview…", style = MaterialTheme.typography.labelMedium, color = palette.textMuted)
                                }
                            }
                        }
                        state.previewError != null -> {
                            Text(state.previewError, style = MaterialTheme.typography.bodySmall, color = Color(0xFFFF7A7A))
                        }
                        state.previewOption != null -> {
                            MiniPreviewVideoBox(
                                option = state.previewOption,
                                backdrop = overlayBackdrop,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .aspectRatio(16f / 9f)
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(Color.Black),
                            )
                            previewedFile?.let { pf ->
                                LiquidGlassButton(
                                    onClick = { onStartDownload(pf) },
                                    backdrop = overlayBackdrop,
                                    primaryWhite = true,
                                    height = 42.dp,
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Icon(Icons.Rounded.Download, contentDescription = null, tint = Color.Black, modifier = Modifier.size(18.dp))
                                    Text("Preview Looks Good · Download", color = Color.Black, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
