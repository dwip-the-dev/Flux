// PasswordVisualTransformation is deprecated in favor of BasicSecureTextField;
// migrating the PIN fields changes masking/UX and needs a device pass — the
// deprecated transformation remains functional in this BOM.
@file:Suppress("DEPRECATION")

package com.dwip.flux.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Event
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.Group
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dwip.flux.data.HistoryEntry
import com.dwip.flux.data.HouseholdProfile
import com.dwip.flux.data.MediaItem
import com.dwip.flux.data.MediaKind
import com.dwip.flux.data.SimklPinCode
import com.dwip.flux.data.StremioAddonConfig
import com.dwip.flux.data.TraktDeviceCode
import com.dwip.flux.data.WatchedMediaRecord
import com.dwip.flux.ui.glass.LiquidGlassButton
import com.dwip.flux.ui.glass.LiquidGlassCard
import com.dwip.flux.ui.glass.LiquidGlassChip
import com.dwip.flux.ui.glass.LiquidGlassOrb
import com.dwip.flux.ui.glass.LiquidGlassToggle
import com.kashif_e.backdrop.Backdrop
import kotlinx.coroutines.delay

/**
 * Debounced avatar URL for live-typing previews: the preview avatar fed the
 * raw text field value straight into the image loader, so every keystroke of
 * a half-typed "https://…" URL fired a fresh network load (and full-size
 * decode) that was immediately superseded. The settled value is passed
 * through after a short pause; [resetKey] re-seeds instantly when the
 * underlying profile changes.
 */
@Composable
internal fun rememberDebouncedAvatarUrl(url: String, resetKey: Any? = null): String {
    var debounced by remember(resetKey) { mutableStateOf(url) }
    LaunchedEffect(url, resetKey) {
        delay(400L)
        debounced = url
    }
    return debounced
}

private val GENRE_PALETTE = listOf(
    Color(0xFFFF4F79),
    Color(0xFFFF9F2E),
    Color(0xFFFFD147),
    Color(0xFF45C4B0),
    Color(0xFF38BDF8),
    Color(0xFF9F7AEA),
    Color(0xFFE879F9),
    Color(0xFF9CA3AF),
)

/**
 * Rich Profile Hub Screen matching Nuvio's stats cards, Watch Time, Taste DNA donut chart,
 * 1-tap Trakt/Simkl account cards, Edit Profile, and "Who's Watching" profile switcher.
 */
@Composable
fun ProfileScreen(
    activeProfile: HouseholdProfile,
    profiles: List<HouseholdProfile>,
    addons: List<StremioAddonConfig>,
    history: List<HistoryEntry>,
    watchlist: List<MediaItem>,
    watchedRecords: List<WatchedMediaRecord>,
    watchedIds: Set<String>,
    watchedEpisodes: Map<String, Set<String>>,
    traktConnected: Boolean,
    traktUsername: String,
    traktClientId: String,
    traktClientSecret: String,
    traktDeviceCode: TraktDeviceCode?,
    traktBusy: Boolean,
    traktStatusMessage: String?,
    simklConnected: Boolean,
    simklClientId: String,
    simklPinCode: SimklPinCode?,
    simklBusy: Boolean,
    simklStatusMessage: String?,
    backdrop: Backdrop,
    onOpenWhosWatching: () -> Unit,
    onEditProfile: (HouseholdProfile) -> Unit,
    onConnectTraktOneTap: () -> Unit,
    onConnectTraktSmart: () -> Unit = {},
    onStartTraktDeviceAuth: (String, String) -> Unit,
    onConnectTraktToken: (String, String, String) -> Unit,
    onSyncTraktNow: () -> Unit,
    onDisconnectTrakt: () -> Unit,
    onStartSimklAuth: (String) -> Unit,
    onConnectSimklToken: (String, String) -> Unit,
    onSyncSimklNow: () -> Unit,
    onDisconnectSimkl: () -> Unit,
    onJumpLibraryTab: (Int) -> Unit,
    onBack: (() -> Unit)? = null,
    // Profile PIN (all optional with no-op defaults so existing callers keep compiling):
    hasActiveProfilePin: Boolean = false,
    lockSettingsWithPin: Boolean = false,
    requirePinOnLaunch: Boolean = false,
    onSetProfilePin: (String) -> Unit = {},
    onClearProfilePin: () -> Unit = {},
    onUpdateRequirePinOnLaunch: (Boolean) -> Unit = {},
    onUpdateLockSettingsWithPin: (Boolean) -> Unit = {},
    onLockActiveProfileNow: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val palette = LocalFluxPalette.current
    var editOpen by remember { mutableStateOf(false) }
    var traktCardExpanded by remember { mutableStateOf(false) }
    var traktAdvancedOpen by remember { mutableStateOf(false) }
    var simklExpanded by remember { mutableStateOf(false) }
    var idTxt by remember(traktClientId) { mutableStateOf(traktClientId) }
    var secTxt by remember(traktClientSecret) { mutableStateOf(traktClientSecret) }
    var tokTxt by remember(activeProfile.id) { mutableStateOf("") }
    var sId by remember(simklClientId) { mutableStateOf(simklClientId) }
    var sTok by remember(activeProfile.id) { mutableStateOf("") }

    // Accurate stats aggregated cleanly across Trakt records + local watched episodes/ids + active history
    val watchingCount = remember(history) { history.count { !it.isNextUp } }
    val savedCount = watchlist.size

    val seriesMap = remember(watchedRecords, watchedEpisodes) {
        watchedRecords.filter { it.item.kind == MediaKind.SERIES }.associateBy { it.item.imdbId ?: it.item.id }
    }
    val allSeriesKeys = remember(seriesMap, watchedEpisodes, history) {
        (seriesMap.keys +
            watchedEpisodes.keys +
            history.filter { it.item.kind == MediaKind.SERIES || it.season != null }.map { it.item.imdbId ?: it.item.id })
            .distinct()
    }
    val moviesWatchedCount = remember(watchedRecords, watchedIds, allSeriesKeys) {
        val movieKeysFromRecs = watchedRecords.filter { it.item.kind == MediaKind.MOVIE }.map { it.item.imdbId ?: it.item.id }
        val localMovieIds = watchedIds.filter { it !in allSeriesKeys }
        (movieKeysFromRecs + localMovieIds).distinct().size
    }
    val completedCount = remember(allSeriesKeys, seriesMap, watchedIds, moviesWatchedCount) {
        val completedShows = allSeriesKeys.count { key ->
            val rec = seriesMap[key]
            (rec != null && rec.isCompleted) || (key in watchedIds)
        }
        moviesWatchedCount + completedShows
    }
    val ongoingCount = remember(allSeriesKeys, seriesMap, watchedEpisodes, watchedIds, history) {
        allSeriesKeys.count { key ->
            val rec = seriesMap[key]
            val isComp = (rec != null && rec.isCompleted) || (key in watchedIds)
            if (isComp) {
                false
            } else {
                val epLen = maxOf(rec?.watchedEpisodesCount ?: 0, watchedEpisodes[key]?.size ?: 0)
                val inHist = history.any { (it.item.imdbId ?: it.item.id) == key }
                epLen > 0 || inHist
            }
        }
    }
    val episodesCount = remember(allSeriesKeys, seriesMap, watchedEpisodes, history) {
        var total = 0
        for (key in allSeriesKeys) {
            val fromRec = seriesMap[key]?.watchedEpisodesCount ?: 0
            val fromMap = watchedEpisodes[key]?.size ?: 0
            val fromHist = if (fromRec == 0 && fromMap == 0 && history.any { (it.item.imdbId ?: it.item.id) == key && !it.isNextUp }) 1 else 0
            total += maxOf(fromRec, fromMap, fromHist)
        }
        total
    }
    val totalWatchedCount = remember(moviesWatchedCount, allSeriesKeys, seriesMap, watchedEpisodes, watchedIds) {
        val showsWithWatchedEps = allSeriesKeys.count { key ->
            val epLen = maxOf(seriesMap[key]?.watchedEpisodesCount ?: 0, watchedEpisodes[key]?.size ?: 0)
            epLen > 0 || (key in watchedIds)
        }
        moviesWatchedCount + showsWithWatchedEps
    }
    val totalWatchMinutes = remember(watchedRecords, moviesWatchedCount, episodesCount, history) {
        val recMinutes = watchedRecords.sumOf { rec ->
            if (rec.item.kind == MediaKind.SERIES) {
                val base = if (rec.runtimeMinutes > 0) rec.runtimeMinutes else rec.watchedEpisodesCount.coerceAtLeast(1) * 42
                val avgEp = (base / rec.watchedEpisodesCount.coerceAtLeast(1)).coerceAtLeast(1)
                if (rec.plays > rec.watchedEpisodesCount && rec.watchedEpisodesCount > 0) avgEp * rec.plays else base
            } else {
                val base = if (rec.runtimeMinutes > 0) rec.runtimeMinutes else 105
                base * rec.plays.coerceAtLeast(1)
            }
        }
        val histMins = history.sumOf { (it.positionMs / 60_000L).toInt() }
        val approxLocal = (moviesWatchedCount * 100) + (episodesCount * 42)
        maxOf(recMinutes, approxLocal) + histMins
    }
    val watchTimeLabel = remember(totalWatchMinutes) {
        val d = totalWatchMinutes / (24 * 60)
        val h = (totalWatchMinutes % (24 * 60)) / 60
        val m = totalWatchMinutes % 60
        when {
            d > 0 -> "~${d}d ${h}h"
            h > 0 -> "~${h}h ${m}m"
            else -> "${m}m"
        }
    }

    // Genre Taste DNA computation (counts each watched/tracked episode as an object for series)
    val tasteStats = remember(watchedRecords, watchedEpisodes, watchlist, history) {
        computeTasteDnaStats(
            watchedRecords = watchedRecords,
            watchedEpisodes = watchedEpisodes,
            watchlist = watchlist,
            history = history,
        )
    }
    val movieSeriesRatio = remember(watchedRecords, moviesWatchedCount, completedCount, ongoingCount) {
        val m = moviesWatchedCount.toFloat()
        // completedCount already includes moviesWatchedCount; series must be
        // completed series + ongoing series or movies-only profiles read 50/50.
        val s = (completedCount - moviesWatchedCount + ongoingCount).coerceAtLeast(0).toFloat()
        val sum = (m + s).coerceAtLeast(1f)
        ((m / sum) * 100).toInt() to ((s / sum) * 100).toInt()
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black),
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding(),
            contentPadding = PaddingValues(top = 12.dp, bottom = 118.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // Top bar: Back (if nested in Settings) / Switch Profile | "Profile" | Edit Profile
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    if (onBack != null) {
                        LiquidGlassOrb(onClick = onBack, backdrop = backdrop, size = 40.dp) {
                            Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back", tint = Color.White, modifier = Modifier.size(19.dp))
                        }
                    } else {
                        LiquidGlassOrb(onClick = onOpenWhosWatching, backdrop = backdrop, size = 40.dp) {
                            Icon(Icons.Rounded.Group, contentDescription = "Switch Profile", tint = Color.White, modifier = Modifier.size(19.dp))
                        }
                    }
                    Text("Profile", style = MaterialTheme.typography.titleMedium, color = Color.White, fontWeight = FontWeight.Bold)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (onBack != null) {
                            LiquidGlassOrb(onClick = onOpenWhosWatching, backdrop = backdrop, size = 40.dp) {
                                Icon(Icons.Rounded.Group, contentDescription = "Switch Profile", tint = Color.White, modifier = Modifier.size(18.dp))
                            }
                        }
                        LiquidGlassOrb(onClick = { editOpen = true }, backdrop = backdrop, size = 40.dp) {
                            Icon(Icons.Rounded.Edit, contentDescription = "Edit Profile", tint = Color.White, modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }

            // Centered Avatar + Name
            item {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    ProfileAvatarView(
                        avatarId = activeProfile.avatarId,
                        customAvatarUrl = activeProfile.customAvatarUrl,
                        fallbackColorHex = activeProfile.avatarColorHex,
                        size = 86.dp,
                    )
                    Text(
                        text = activeProfile.name,
                        style = MaterialTheme.typography.headlineSmall,
                        color = Color.White,
                        fontWeight = FontWeight.ExtraBold,
                    )
                }
            }

            // Horizontal Metric Strip (Watching, Saved, Watched, Completed, Ongoing, Episodes)
            item {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    val cards = listOf(
                        Triple(Icons.Rounded.PlayArrow, "$watchingCount", "Watching") to { onJumpLibraryTab(3) },
                        Triple(Icons.Rounded.Bookmark, "$savedCount", "Saved") to { onJumpLibraryTab(0) },
                        Triple(Icons.Rounded.Movie, "$totalWatchedCount", "Watched") to { onJumpLibraryTab(2) },
                        Triple(Icons.Rounded.Favorite, "$completedCount", "Completed") to { onJumpLibraryTab(2) },
                        Triple(Icons.Rounded.Sync, "$ongoingCount", "Ongoing") to { onJumpLibraryTab(1) },
                        Triple(Icons.Rounded.Tv, "$episodesCount", "Episodes") to { onJumpLibraryTab(1) },
                    )
                    items(cards) { (triple, action) ->
                        val (icon, valStr, lbl) = triple
                        ProfileStatTile(
                            icon = icon,
                            value = valStr,
                            label = lbl,
                            onClick = action,
                        )
                    }
                }
            }

            // Sync Status Line
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = when {
                            traktConnected -> "Synced with Trakt (@${traktUsername.ifBlank { "me" }})"
                            simklConnected -> "Synced with Simkl"
                            else -> "Tracking locally on device"
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = palette.textMuted,
                    )
                    // Only shown when a tracker is connected: with neither
                    // connected there is nothing to refresh, so the previous
                    // always-visible icon was a dead 20.dp tap target.
                    if (traktConnected || simklConnected) {
                        LiquidGlassOrb(
                            onClick = {
                                if (traktConnected) onSyncTraktNow()
                                else if (simklConnected) onSyncSimklNow()
                            },
                            backdrop = backdrop,
                            size = 40.dp,
                        ) {
                            Icon(Icons.Rounded.Refresh, contentDescription = "Refresh sync", tint = Color.White, modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }

            // Watch Time Card (Screenshot 142302 / 142310)
            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp)
                        .clip(RoundedCornerShape(22.dp))
                        .background(Color(0xFF141417))
                        .border(0.75.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(22.dp))
                        .padding(20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text("Watch Time", style = MaterialTheme.typography.titleSmall, color = Color.White.copy(alpha = 0.85f))
                    Text(
                        text = watchTimeLabel,
                        style = MaterialTheme.typography.displaySmall,
                        color = Color.White,
                        fontWeight = FontWeight.Black,
                    )
                    Text(
                        text = "Approximate time tracked from title runtimes",
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.textMuted,
                    )
                }
            }

            // Taste DNA Card with Multi-Segment Donut Chart (Screenshot 142310)
            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp)
                        .clip(RoundedCornerShape(22.dp))
                        .background(Color(0xFF141417))
                        .border(0.75.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(22.dp))
                        .padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        Box(
                            modifier = Modifier
                                .size(48.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(Color.White.copy(alpha = 0.08f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(Icons.Rounded.AutoAwesome, contentDescription = null, tint = Color.White, modifier = Modifier.size(22.dp))
                        }
                        Column {
                            Text("Taste DNA", style = MaterialTheme.typography.labelMedium, color = palette.textMuted)
                            Text(
                                text = tasteStats.firstOrNull()?.first ?: "Watch titles to build",
                                style = MaterialTheme.typography.titleLarge,
                                color = Color.White,
                                fontWeight = FontWeight.Bold,
                            )
                            Text(
                                text = "Based on movies, watched episodes & saved titles",
                                style = MaterialTheme.typography.labelSmall,
                                color = palette.textMuted,
                            )
                        }
                    }

                    if (tasteStats.isNotEmpty()) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(190.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Canvas(modifier = Modifier.size(168.dp)) {
                                var startAngle = -90f
                                val gapDeg = 3.5f
                                tasteStats.forEach { (_, pct, col) ->
                                    val sweep = ((pct / 100f) * 360f - gapDeg).coerceAtLeast(4f)
                                    drawArc(
                                        color = col,
                                        startAngle = startAngle,
                                        sweepAngle = sweep,
                                        useCenter = false,
                                        style = Stroke(width = 34.dp.toPx(), cap = StrokeCap.Butt),
                                    )
                                    startAngle += sweep + gapDeg
                                }
                            }
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(
                                    text = "${tasteStats.first().second.toInt()}%",
                                    style = MaterialTheme.typography.titleLarge,
                                    color = Color.White,
                                    fontWeight = FontWeight.Bold,
                                )
                                Text(
                                    text = tasteStats.first().first,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = palette.textMuted,
                                )
                            }
                        }

                        // 2-column colored legend matching Screenshot 142310
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            tasteStats.chunked(2).forEach { pair ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                                ) {
                                    pair.forEach { (g, pct, col) ->
                                        Row(
                                            modifier = Modifier.weight(1f),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                        ) {
                                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                                Box(modifier = Modifier.size(8.dp).clip(CircleShape).background(col))
                                                Text(g, style = MaterialTheme.typography.bodySmall, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            }
                                            Text("${pct.toInt()}%", style = MaterialTheme.typography.labelMedium, color = palette.textMuted)
                                        }
                                    }
                                    if (pair.size == 1) Spacer(modifier = Modifier.weight(1f))
                                }
                            }
                        }
                    }

                    // Movie & Series Balance Bar
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Movie & series balance", style = MaterialTheme.typography.titleSmall, color = Color.White, fontWeight = FontWeight.SemiBold)
                            Text(
                                text = when {
                                    movieSeriesRatio.first >= 55 -> "Movie leaning"
                                    movieSeriesRatio.second >= 55 -> "Series leaning"
                                    else -> "Balanced"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = palette.textMuted,
                            )
                        }
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(8.dp)
                                .clip(CircleShape)
                                .background(Color.White.copy(alpha = 0.14f)),
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth((movieSeriesRatio.first / 100f).coerceIn(0.05f, 0.95f))
                                    .height(8.dp)
                                    .clip(CircleShape)
                                    .background(Color.White),
                            )
                        }
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Watch time: ${movieSeriesRatio.first}% movies · ${movieSeriesRatio.second}% series", style = MaterialTheme.typography.labelSmall, color = palette.textMuted)
                        }
                    }
                }
            }

            // Tracking Accounts Section (Screenshots 142111 & 142132 — Simple 1-tap Sign-In!)
            item {
                Text(
                    "Tracking Accounts",
                    style = MaterialTheme.typography.titleMedium,
                    color = Color.White,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
            }

            item {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp)
                        .clip(RoundedCornerShape(22.dp))
                        .background(
                            Brush.linearGradient(
                                listOf(Color(0xFFDF1852), Color(0xFFFF3A44)),
                            ),
                        )
                        .clickable { traktCardExpanded = !traktCardExpanded }
                        .padding(18.dp),
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column {
                                Text("trakt", style = MaterialTheme.typography.headlineMedium, color = Color.White, fontWeight = FontWeight.Black)
                                Text(
                                    text = if (traktConnected) "Connected as @${traktUsername.ifBlank { "Trakt" }}" else "Not connected · tap to expand",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = Color.White.copy(alpha = 0.88f),
                                )
                            }
                            Icon(
                                imageVector = if (traktCardExpanded) Icons.Rounded.KeyboardArrowUp else Icons.Rounded.KeyboardArrowDown,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(26.dp),
                            )
                        }

                        AnimatedVisibility(visible = traktCardExpanded) {
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                if (traktConnected) {
                                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                        Box(
                                            modifier = Modifier
                                                .weight(1f)
                                                .clip(CircleShape)
                                                .background(Color.White)
                                                .clickable { onSyncTraktNow() }
                                                .padding(vertical = 11.dp),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Text(if (traktBusy) "Syncing…" else "Sync Now", color = Color.Black, fontWeight = FontWeight.Bold)
                                        }
                                        Box(
                                            modifier = Modifier
                                                .weight(1f)
                                                .clip(CircleShape)
                                                .border(1.dp, Color.White.copy(alpha = 0.65f), CircleShape)
                                                .clickable { onDisconnectTrakt() }
                                                .padding(vertical = 11.dp),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Text("Disconnect", color = Color.White, fontWeight = FontWeight.SemiBold)
                                        }
                                    }
                                } else {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(CircleShape)
                                            .background(Color.White)
                                            .clickable { onConnectTraktSmart() }
                                            .padding(vertical = 13.dp),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text("Sign in with Trakt", color = Color.Black, fontWeight = FontWeight.ExtraBold)
                                    }
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(CircleShape)
                                            .border(1.dp, Color.White.copy(alpha = 0.55f), CircleShape)
                                            .clickable { traktAdvancedOpen = !traktAdvancedOpen }
                                            .padding(vertical = 11.dp),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text("Advanced (manual)", color = Color.White, fontWeight = FontWeight.SemiBold)
                                    }
                                }
                            }
                        }

                        AnimatedVisibility(visible = traktCardExpanded && traktAdvancedOpen && !traktConnected) {
                            val fieldColors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = Color.White,
                                unfocusedBorderColor = Color.White.copy(alpha = 0.5f),
                                focusedTextColor = Color.White,
                                unfocusedTextColor = Color.White,
                            )
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 6.dp)) {
                                OutlinedTextField(value = idTxt, onValueChange = { idTxt = it }, label = { Text("Client ID") }, singleLine = true, colors = fieldColors, modifier = Modifier.fillMaxWidth())
                                OutlinedTextField(value = secTxt, onValueChange = { secTxt = it }, label = { Text("Client Secret") }, singleLine = true, colors = fieldColors, modifier = Modifier.fillMaxWidth())
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(CircleShape)
                                        .background(Color.Black.copy(alpha = 0.35f))
                                        .clickable { if (idTxt.isNotBlank() && secTxt.isNotBlank()) onStartTraktDeviceAuth(idTxt, secTxt) }
                                        .padding(vertical = 10.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(if (traktDeviceCode != null) "Code: ${traktDeviceCode.userCode} (trakt.tv/activate)" else "Get Device Code", color = Color.White, fontWeight = FontWeight.SemiBold)
                                }
                                OutlinedTextField(value = tokTxt, onValueChange = { tokTxt = it }, label = { Text("Or Access Token") }, singleLine = true, colors = fieldColors, modifier = Modifier.fillMaxWidth())
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(CircleShape)
                                        .background(Color.Black.copy(alpha = 0.35f))
                                        .clickable { if (idTxt.isNotBlank() && tokTxt.isNotBlank()) onConnectTraktToken(idTxt, secTxt, tokTxt) }
                                        .padding(vertical = 10.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text("Connect with Token", color = Color.White, fontWeight = FontWeight.SemiBold)
                                }
                            }
                        }

                        traktStatusMessage?.let { msg ->
                            Text(msg, style = MaterialTheme.typography.labelSmall, color = Color.White)
                        }
                    }
                }
            }

            // SIMKL Expandable Card (Screenshot 142132)
            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp)
                        .clip(RoundedCornerShape(22.dp))
                        .background(Color(0xFF141417))
                        .border(0.75.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(22.dp))
                        .clickable { simklExpanded = !simklExpanded }
                        .padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                        Column {
                            Text("SIMKL", style = MaterialTheme.typography.headlineSmall, color = Color.White, fontWeight = FontWeight.Black)
                            Text(if (simklConnected) "Connected" else "Not connected", style = MaterialTheme.typography.labelMedium, color = if (simklConnected) Color(0xFF6EE7B7) else palette.textMuted)
                        }
                        Icon(if (simklExpanded) Icons.Rounded.KeyboardArrowUp else Icons.Rounded.KeyboardArrowDown, contentDescription = null, tint = Color.White)
                    }
                    AnimatedVisibility(visible = simklExpanded) {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text("Connect Simkl to sync lists, watched history, and progress.", style = MaterialTheme.typography.bodySmall, color = palette.textMuted)
                            if (simklConnected) {
                                LiquidGlassButton(onClick = onSyncSimklNow, backdrop = backdrop, primaryWhite = true, modifier = Modifier.fillMaxWidth()) {
                                    Text(if (simklBusy) "Syncing…" else "Sync Simkl Now", color = Color.Black, fontWeight = FontWeight.Bold)
                                }
                                LiquidGlassButton(onClick = onDisconnectSimkl, backdrop = backdrop, modifier = Modifier.fillMaxWidth()) {
                                    Text("Disconnect Simkl", color = Color(0xFFFF7A7A))
                                }
                            } else {
                                val fieldColors = OutlinedTextFieldDefaults.colors(focusedBorderColor = Color.White, unfocusedBorderColor = palette.border, focusedTextColor = Color.White, unfocusedTextColor = Color.White)
                                OutlinedTextField(value = sId, onValueChange = { sId = it }, label = { Text("Simkl Client ID") }, singleLine = true, colors = fieldColors, modifier = Modifier.fillMaxWidth())
                                LiquidGlassButton(onClick = { if (sId.isNotBlank()) onStartSimklAuth(sId) }, backdrop = backdrop, primaryWhite = true, modifier = Modifier.fillMaxWidth()) {
                                    Text(if (simklPinCode != null) "Enter ${simklPinCode.userCode} at simkl.com/pin" else "Connect Simkl (PIN)", color = Color.Black, fontWeight = FontWeight.Bold)
                                }
                                OutlinedTextField(value = sTok, onValueChange = { sTok = it }, label = { Text("Or Simkl Access Token") }, singleLine = true, colors = fieldColors, modifier = Modifier.fillMaxWidth())
                                LiquidGlassButton(onClick = { if (sId.isNotBlank() && sTok.isNotBlank()) onConnectSimklToken(sId, sTok) }, backdrop = backdrop, modifier = Modifier.fillMaxWidth()) {
                                    Text("Connect with Token", color = Color.White)
                                }
                            }
                            simklStatusMessage?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = Color(0xFF6EE7B7)) }
                        }
                    }
                }
            }
        }

        BackHandler(enabled = editOpen) { editOpen = false }
        if (editOpen) {
            EditProfileFullOverlay(
                profile = activeProfile,
                addons = addons,
                backdrop = backdrop,
                hasPin = hasActiveProfilePin,
                lockSettingsWithPin = lockSettingsWithPin,
                requirePinOnLaunch = requirePinOnLaunch,
                onSetPin = onSetProfilePin,
                onClearPin = onClearProfilePin,
                onUpdateRequirePinOnLaunch = onUpdateRequirePinOnLaunch,
                onUpdateLockSettingsWithPin = onUpdateLockSettingsWithPin,
                onLockNow = onLockActiveProfileNow,
                onSave = { updated ->
                    onEditProfile(updated)
                    editOpen = false
                },
                onDismiss = { editOpen = false },
            )
        }
    }
}

internal fun computeTasteDnaStats(
    watchedRecords: List<WatchedMediaRecord>,
    watchedEpisodes: Map<String, Set<String>>,
    watchlist: List<MediaItem>,
    history: List<HistoryEntry>,
): List<Triple<String, Float, Color>> {
    val seriesMap = watchedRecords
        .filter { it.item.kind == MediaKind.SERIES }
        .associateBy { it.item.imdbId ?: it.item.id }
    val histSeriesKeys = history
        .filter { it.item.kind == MediaKind.SERIES || it.season != null || it.episode != null }
        .map { it.item.imdbId ?: it.item.id }
        .toSet()
    val counts = linkedMapOf<String, Int>()
    val sourceItems = (watchedRecords.map { it.item } + watchlist + history.map { it.item })
        .distinctBy { it.imdbId ?: it.id }

    for (mi in sourceItems) {
        if (mi.genres.isEmpty()) continue
        val key = mi.imdbId ?: mi.id
        val isSeries = mi.kind == MediaKind.SERIES ||
            key in seriesMap ||
            key in watchedEpisodes ||
            key in histSeriesKeys
        val weight = if (isSeries) {
            val rec = seriesMap[key]
            val recEps = maxOf(rec?.watchedEpisodesCount ?: 0, rec?.plays ?: 0)
            val combinedEpisodeKeys = linkedSetOf<String>().apply {
                watchedEpisodes[key]?.let(::addAll)
                history
                    .filter { (it.item.imdbId ?: it.item.id) == key && !it.isNextUp }
                    .forEach { h ->
                        val epKey = if (h.season != null && h.episode != null) {
                            com.dwip.flux.data.TraktClient.formatEpisodeKey(h.season, h.episode)
                        } else {
                            h.episodeLabel ?: h.item.id
                        }
                        add(epKey)
                    }
            }
            maxOf(recEps, combinedEpisodeKeys.size, 1)
        } else {
            1
        }
        mi.genres.forEach { rawG ->
            val g = rawG.trim().replaceFirstChar(Char::uppercase)
            if (g.isNotBlank()) counts[g] = (counts[g] ?: 0) + weight
        }
    }
    if (counts.isEmpty()) return emptyList()
    val total = counts.values.sum().coerceAtLeast(1)
    val sorted = counts.entries.sortedByDescending { it.value }
    val top7 = sorted.take(7)
    val othersCount = sorted.drop(7).sumOf { it.value }
    return buildList {
        top7.forEachIndexed { idx, e ->
            add(Triple(e.key, (e.value * 100f / total), GENRE_PALETTE[idx % GENRE_PALETTE.size]))
        }
        if (othersCount > 0) {
            add(Triple("Others", (othersCount * 100f / total), GENRE_PALETTE.last()))
        }
    }
}
