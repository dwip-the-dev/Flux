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

private enum class StreamSortOrder(val label: String) {
    BEST_MATCH("Best match"),
    FASTEST_SEEDS("Fastest (Seeds ↓)"),
    QUALITY("Quality ↓"),
    INSTANT_FIRST("Instant first"),
    SIZE("Largest size"),
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
fun DetailScreen(
    state: DetailUiState,
    inWatchlist: Boolean,
    inHistory: Boolean,
    isWatched: Boolean = false,
    watchedEpisodes: Set<String> = emptySet(),
    userRating10: Int = 0,
    downloadConfig: DownloadConfig = DownloadConfig(),
    onBack: () -> Unit,
    onRetry: () -> Unit,
    onToggleWatchlist: (MediaItem) -> Unit,
    isSubscribed: Boolean = false,
    onToggleSubscribe: (MediaItem) -> Unit = {},
    onToggleWatched: (MediaItem) -> Unit = {},
    onToggleEpisodeWatched: (MediaItem, EpisodeItem) -> Unit = { _, _ -> },
    onSubmitRating: (MediaItem, Int) -> Unit = { _, _ -> },
    onSelectSeason: (Int) -> Unit,
    onPlayPrimary: (EpisodeItem?, Boolean) -> Unit,
    // Integrator wires this to play the primary CTA with resume position 0
    // (the VM's playPrimaryOrEpisode ignores resume state). Default no-op
    // keeps existing call sites compiling; the chip still renders on resume.
    onPlayFromBeginning: () -> Unit = {},
    onOpenStreams: () -> Unit,
    onRefreshStreams: () -> Unit,
    onDownloadClick: () -> Unit = {},
    onDownloadEpisode: (EpisodeItem) -> Unit = {},
    onDismissDownloadSheet: () -> Unit = {},
    onPreviewDownloadFile: (FileLink) -> Unit = {},
    onDismissDownloadPreview: () -> Unit = {},
    onStartDownloadFile: (FileLink) -> Unit = {},
    onPlayFile: (FileLink, Boolean) -> Unit,
    onLongPressDownloadFile: (FileLink) -> Unit = onStartDownloadFile,
    onSelectOption: (MediaItem, List<StreamOption>, Int) -> Unit,
    onCastClick: (CastMember) -> Unit = {},
    onOpenSimilarItem: (MediaItem) -> Unit,
    onDismissSheet: () -> Unit,
    ambientTint: ArtworkTintRoles? = null,
    modifier: Modifier = Modifier,
) {
    val palette = LocalFluxPalette.current
    val context = LocalContext.current
    val item = state.detail?.item ?: state.item ?: return

    BackHandler(enabled = state.previewOption != null || state.previewBusy || state.downloadSheetOpen || state.streamSheetOpen) {
        when {
            state.previewOption != null || state.previewBusy -> onDismissDownloadPreview()
            state.downloadSheetOpen -> onDismissDownloadSheet()
            state.streamSheetOpen -> onDismissSheet()
        }
    }
    val detail = state.detail
    val logoFailedState = remember(item.id, item.logo) { mutableStateOf(false) }
    var logoFailed by logoFailedState
    // Coil keys its painter (and reload) on the error callback instance, so a
    // fresh lambda per recomposition restarted the hero logo load.
    val onLogoError = remember(item.logo) { { _: AsyncImagePainter.State.Error -> logoFailedState.value = true } }
    var synopsisExpanded by remember(item.id) { mutableStateOf(false) }
    var trailerDialog by remember(item.id) { mutableStateOf<TrailerItem?>(null) }

    val listState = rememberLazyListState()
    val cardAmbientBackdrop = rememberLayerBackdrop()

    // Hoist season coercion so the CTA, season chips and VM state agree. A stale
    // VM selectedSeason (episodes shrank after a refresh) is coerced to an existing
    // season here; sync it back so VM paths keyed on selectedSeason stay correct.
    val allEpisodes = detail?.episodes.orEmpty()
    val seasonList = remember(allEpisodes) {
        allEpisodes.map { it.season }.filter { it > 0 }.distinct().sorted()
    }
    val effectiveSeason = if (seasonList.isEmpty() || state.selectedSeason in seasonList) {
        state.selectedSeason
    } else {
        seasonList.first()
    }
    val visibleEpisodes = remember(allEpisodes, effectiveSeason) {
        allEpisodes.filter { it.season == effectiveSeason || (seasonList.isEmpty() && it.season >= 0) }
    }
    val keyedVisibleEpisodes = remember(visibleEpisodes) {
        occurrenceKeyed(visibleEpisodes) { it.id }
    }
    // CTA target derivation used to filter/min-scan all episodes inside the
    // actions LazyColumn item on every recomposition (stream-state batches
    // recompose this screen constantly while sources load).
    val ctaEpisode = remember(allEpisodes, effectiveSeason, state.recommendedSeason, state.recommendedEpisode, item.kind) {
        if (item.kind == MediaKind.SERIES) {
            val inSeason = allEpisodes.filter { it.season == effectiveSeason }
            val recommendedInSeason = if (effectiveSeason == state.recommendedSeason && state.recommendedEpisode != null) {
                allEpisodes.firstOrNull {
                    it.season == state.recommendedSeason && it.episode == state.recommendedEpisode
                }
            } else {
                null
            }
            recommendedInSeason
                ?: inSeason.minByOrNull { it.episode }
                ?: allEpisodes.minWithOrNull(compareBy<EpisodeItem>({ it.season }, { it.episode }))
        } else {
            null
        }
    }
    val detailRows = remember(detail, item.year) {
        detail?.let { d ->
            buildList {
                d.status?.let { add("Status" to it) }
                (d.releaseInfo ?: item.year)?.let { add("Release Info" to it) }
                d.runtime?.let { add("Runtime" to it) }
                d.ageRating?.let { add("Certification" to it) }
                d.country?.let { add("Origin Country" to it) }
                d.language?.let { add("Original Language" to it) }
                d.awards?.let { add("Awards" to it) }
            }
        } ?: emptyList()
    }
    // Joined label strings hoisted out of the hero/meta lazy items: those items
    // recompose on every stream-state batch for this screen, and the joins
    // (list copy + string build) re-ran each time for stable inputs.
    val genresLine = remember(item.genres) { item.genres.take(3).joinToString("  •  ") }
    val directorsText = remember(detail?.directors) {
        detail?.directors?.takeIf { it.isNotEmpty() }?.joinToString(", ")
    }
    val writersText = remember(detail?.writers) {
        detail?.writers?.take(3)?.takeIf { it.isNotEmpty() }?.joinToString(", ")
    }
    val castMembers = detail?.castMembers.orEmpty()
    val keyedCastMembers = remember(castMembers) {
        occurrenceKeyed(castMembers.take(18)) { "${it.name}#${it.role.orEmpty()}" }
    }
    val trailers = detail?.trailers.orEmpty()
    val keyedTrailers = remember(trailers) {
        occurrenceKeyed(trailers.take(8)) { it.ytId }
    }
    val heroArtworkUrl = detail?.backdrop ?: item.backdrop ?: item.poster
    val heroModel = remember(context, heroArtworkUrl) { backdropRequest(context, heroArtworkUrl) }
    LaunchedEffect(effectiveSeason) {
        if (effectiveSeason != state.selectedSeason) onSelectSeason(effectiveSeason)
    }
    // DetailScreen stays in the same composition slot when a similar title is
    // tapped, so reset scroll instead of landing mid-page on the new title.
    LaunchedEffect(item.id) {
        listState.requestScrollToItem(0)
    }

    val showStickyHeader by remember {
        derivedStateOf {
            listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 300
        }
    }
    // Held as a State and read only inside StickyDetailHeader (extracted leaf
    // below): reading the delegate here recomposed this whole screen — LazyColumn
    // DSL included — on every frame of the 220ms fade.
    val stickyHeaderAlphaState = animateFloatAsState(
        targetValue = if (showStickyHeader) 1f else 0f,
        animationSpec = tween(220),
        label = "stickyDetailBar",
    )

    Box(modifier = modifier.fillMaxSize()) {
        AmbientAuroraWallpaper(
            artworkUrl = heroArtworkUrl,
            modifier = Modifier.layerBackdrop(cardAmbientBackdrop),
            ambientTint = ambientTint,
        )

        LazyColumn(
            state = listState,
            cacheWindow = LazyLayoutCacheWindow(aheadFraction = 1.0f, behindFraction = 0.2f),
            contentPadding = PaddingValues(bottom = 52.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            // 1. Cinematic Parallax Hero + Centered Logo + Genres (matches Nuvio hero composition)
            item(key = "detail_hero") {
                val heroScrimBrush = remember(palette.background) { HeroScrimBrush(palette.background) }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(500.dp)
                        .clipToBounds(),
                ) {
                    AsyncImage(
                        model = heroModel,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                val off = if (listState.firstVisibleItemIndex == 0) listState.firstVisibleItemScrollOffset.toFloat() else 1100f
                                translationY = off * 0.36f
                                scaleX = 1.07f
                                scaleY = 1.07f
                            },
                    )

                    // Artwork-tint wash over the hero image, under the scrim.
                    HeroTintGlow(roles = ambientTint, modifier = Modifier.fillMaxSize())

                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(heroScrimBrush),
                    )

                    Column(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .padding(horizontal = 24.dp, vertical = 14.dp)
                            .graphicsLayer {
                                val off = if (listState.firstVisibleItemIndex == 0) listState.firstVisibleItemScrollOffset.toFloat() else 1100f
                                translationY = off * 0.10f
                            },
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        if (!item.logo.isNullOrBlank() && !logoFailed) {
                            AsyncImage(
                                model = item.logo,
                                contentDescription = item.title,
                                contentScale = ContentScale.Fit,
                                modifier = Modifier
                                    .fillMaxWidth(0.76f)
                                    .height(86.dp),
                                onError = onLogoError,
                            )
                        } else {
                            Text(
                                text = item.title,
                                style = MaterialTheme.typography.displaySmall,
                                color = Color.White,
                                textAlign = TextAlign.Center,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }

                        if (item.genres.isNotEmpty()) {
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                text = genresLine,
                                style = MaterialTheme.typography.bodyMedium,
                                color = palette.textMuted,
                                textAlign = TextAlign.Center,
                            )
                        }
                    }
                }
            }

            // 2. Full-Width Play CTA (Tap = Auto-Play Best · Hold = Choose Any Stream) + Circular Orbs
            item(key = "detail_actions") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    // CTA follows the season actually shown in the grid: the recommended
                    // episode when browsing its season, else that season's first episode.
                    // Passing the episode explicitly keeps label and VM target in sync
                    // (the VM would otherwise prefer recommendedSeason over selectedSeason).
                    // ctaEpisode is hoisted/remembered above this item.
                    val resumeCta = state.isResumeMidEpisode && effectiveSeason == state.recommendedSeason
                    val primaryLabel = when {
                        item.kind == MediaKind.SERIES -> {
                            val sNum = ctaEpisode?.season ?: state.recommendedSeason ?: effectiveSeason
                            val eNum = ctaEpisode?.episode ?: state.recommendedEpisode ?: 1
                            val tag = "S${sNum.toString().padStart(2, '0')}E${eNum.toString().padStart(2, '0')}"
                            if (resumeCta) "Continue $tag" else "Play $tag"
                        }
                        state.loadingStreams -> "Finding Best Stream…"
                        state.isResumeMidEpisode -> "Continue"
                        inHistory -> "Watch Again"
                        state.matchedFiles.isNotEmpty() -> "Play"
                        else -> "Find & Play"
                    }

                    LiquidGlassButton(
                        onClick = { onPlayPrimary(ctaEpisode, false) },
                        onLongClick = { onPlayPrimary(ctaEpisode, true) },
                        backdrop = cardAmbientBackdrop,
                        primaryWhite = true,
                        height = 54.dp,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(Icons.Rounded.PlayArrow, contentDescription = null, tint = Color.Black, modifier = Modifier.size(22.dp))
                        Text(primaryLabel, color = Color.Black, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                    }

                    // Long-press Play already opens the streams sheet, so restart
                    // gets its own chip; only shown while the CTA target is a
                    // mid-episode resume (series: resumeCta pins the CTA season).
                    val showPlayFromBeginning = (if (item.kind == MediaKind.SERIES) resumeCta else state.isResumeMidEpisode) &&
                        state.resumeProgressPct > 0.02f
                    if (showPlayFromBeginning) {
                        LiquidGlassChip(
                            label = "Play from beginning",
                            selected = false,
                            onClick = onPlayFromBeginning,
                            backdrop = cardAmbientBackdrop,
                        )
                    }

                    // 4 Circular Liquid Glass Action Orbs matching Screenshot 3 (Download · Sources · Watched Eye · Watchlist)
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterHorizontally),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        LiquidGlassOrb(
                            onClick = onDownloadClick,
                            backdrop = cardAmbientBackdrop,
                            size = 50.dp,
                        ) {
                            Icon(Icons.Rounded.Download, contentDescription = "Download", tint = Color.White, modifier = Modifier.size(21.dp))
                        }

                        LiquidGlassOrb(
                            onClick = onOpenStreams,
                            backdrop = cardAmbientBackdrop,
                            size = 50.dp,
                        ) {
                            Icon(Icons.Rounded.Tune, contentDescription = "Streams", tint = Color.White, modifier = Modifier.size(21.dp))
                        }

                        if (isWatched) {
                            LiquidGlassOrb(
                                onClick = { onToggleWatched(item) },
                                backdrop = cardAmbientBackdrop,
                                size = 50.dp,
                                active = true,
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Visibility,
                                    contentDescription = "Watched",
                                    tint = Color.White,
                                    modifier = Modifier.size(21.dp),
                                )
                            }
                        } else {
                            LiquidGlassOrb(
                                onClick = { onToggleWatched(item) },
                                backdrop = cardAmbientBackdrop,
                                size = 50.dp,
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Visibility,
                                    contentDescription = "Mark Watched",
                                    tint = Color.White,
                                    modifier = Modifier.size(21.dp),
                                )
                            }
                        }

                        LiquidGlassOrb(
                            onClick = { onToggleWatchlist(item) },
                            backdrop = cardAmbientBackdrop,
                            size = 50.dp,
                            active = inWatchlist,
                        ) {
                            Icon(
                                imageVector = if (inWatchlist) Icons.Rounded.Check else Icons.Rounded.Add,
                                contentDescription = "Watchlist",
                                tint = Color.White,
                                modifier = Modifier.size(22.dp),
                            )
                        }

                        if (item.kind == MediaKind.SERIES) {
                            LiquidGlassOrb(
                                onClick = { onToggleSubscribe(item) },
                                backdrop = cardAmbientBackdrop,
                                size = 50.dp,
                                active = isSubscribed,
                            ) {
                                Icon(
                                    imageVector = if (isSubscribed) Icons.Rounded.Notifications else Icons.Rounded.NotificationsNone,
                                    contentDescription = if (isSubscribed) {
                                        "Subscribed — tap to unsubscribe from new episode alerts"
                                    } else {
                                        "Subscribe for new episode alerts"
                                    },
                                    tint = Color.White,
                                    modifier = Modifier.size(22.dp),
                                )
                            }
                        }
                    }

                    // 5-Star Rating Strip matching Screenshot 3 (syncs locally & Trakt)
                    val activeStars = (userRating10 + 1) / 2
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        (1..5).forEach { star ->
                            val filled = star <= activeStars
                            Icon(
                                imageVector = if (filled) Icons.Rounded.Star else Icons.Rounded.StarBorder,
                                contentDescription = if (star == 1) "Rate 1 star" else "Rate $star stars",
                                tint = if (filled) palette.starGold else Color.White.copy(alpha = 0.42f),
                                modifier = Modifier
                                    .size(28.dp)
                                    .clip(CircleShape)
                                    .clickable {
                                        onSubmitRating(item, if (activeStars == star) 0 else star)
                                    },
                            )
                        }
                    }

                    val sourceStatus = if (state.matchedFiles.isNotEmpty()) {
                        "Tap Play for best stream · Hold Play to pick (${state.matchedFiles.size} sources)"
                    } else {
                        "Tap Play for best stream · Hold Play for all sources"
                    }
                    Text(
                        text = sourceStatus,
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.textMuted,
                        textAlign = TextAlign.Center,
                    )
                }
            }

            // 3. Year · Runtime · Certification · IMDb + Director/Writer + Synopsis (matches Screenshot 1 & 2)
            item(key = "detail_meta_synopsis") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp, vertical = 18.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        itemVerticalAlignment = Alignment.CenterVertically,
                    ) {
                        item.year?.let {
                            Text(it, style = MaterialTheme.typography.titleMedium, color = Color.White, fontWeight = FontWeight.Bold)
                        }
                        detail?.runtime?.let {
                            Text(it, style = MaterialTheme.typography.titleMedium, color = Color.White, fontWeight = FontWeight.Bold)
                        }
                        detail?.ageRating?.let { age ->
                            Box(
                                modifier = Modifier
                                    .border(1.dp, Color.White.copy(alpha = 0.42f), RoundedCornerShape(6.dp))
                                    .padding(horizontal = 8.dp, vertical = 2.dp),
                            ) {
                                Text(age, style = MaterialTheme.typography.labelSmall, color = Color.White)
                            }
                        }
                        item.rating?.let { r ->
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(Color(0xFFF5C518).copy(alpha = 0.16f))
                                    .border(0.7.dp, Color(0xFFF5C518).copy(alpha = 0.45f), RoundedCornerShape(6.dp))
                                    .padding(horizontal = 8.dp, vertical = 3.dp),
                            ) {
                                Text("IMDb", style = MaterialTheme.typography.labelSmall, color = Color(0xFFF5C518), fontWeight = FontWeight.ExtraBold)
                                Text(r, style = MaterialTheme.typography.labelLarge, color = Color(0xFFF5C518), fontWeight = FontWeight.Bold)
                            }
                        }
                    }

                    // Best-stream flags for the header; resolution is deduped against
                    // the item quality badge so the poster badge and strip never repeat it.
                    val bestFile = state.matchedFiles.firstOrNull() ?: detail?.files?.firstOrNull()
                    val headerFlags = remember(bestFile?.label, bestFile?.quality) {
                        MediaFlags.parse(bestFile?.label, bestFile?.quality)
                    }
                    if (!headerFlags.isEmpty) {
                        MediaFlagsStrip(flags = headerFlags, existingBadgeText = item.quality)
                    }

                    detail?.let { d ->
                        directorsText?.let { MetaCreditRow("Director", it) }
                        writersText?.let { MetaCreditRow("Writer", it) }
                        d.synopsis?.takeIf { it.isNotBlank() }?.let { syn ->
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .animateContentSize(spring(dampingRatio = 0.8f, stiffness = 360f))
                                    .clickable(onClickLabel = if (synopsisExpanded) "Show less" else "Show more") { synopsisExpanded = !synopsisExpanded }
                                    .padding(top = 4.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text(
                                    text = syn,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = Color.White.copy(alpha = 0.90f),
                                    maxLines = if (synopsisExpanded) Int.MAX_VALUE else 3,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = if (synopsisExpanded) "Show Less ▴" else "Show More ▾",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = palette.textMuted,
                                )
                            }
                        }
                    }
                }
            }

            if (state.loading) {
                item {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(24.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator(color = Color.White)
                    }
                }
            } else if (state.error != null && detail == null) {
                item {
                    ErrorStateBox(message = state.error, backdrop = cardAmbientBackdrop, onRetry = onRetry)
                }
            }

            // 4. Seasons & Episodes (Tap = Auto-Play · Hold = Open Streams Picker)
            if (allEpisodes.isNotEmpty()) {
                item(key = "detail_episodes_header") {
                    SectionHeader(title = "Episodes", subtitle = "${visibleEpisodes.size} in S$effectiveSeason")
                    if (seasonList.size > 1) {
                        Spacer(modifier = Modifier.height(10.dp))
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 16.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            items(seasonList, key = { it }) { s ->
                                LiquidGlassChip(
                                    label = "Season $s",
                                    selected = s == effectiveSeason,
                                    onClick = { onSelectSeason(s) },
                                    backdrop = cardAmbientBackdrop,
                                )
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                }

                items(keyedVisibleEpisodes, key = { it.first }, contentType = { "episode_row" }) { (_, ep) ->
                    val epKey = remember(ep.season, ep.episode) {
                        TraktClient.formatEpisodeKey(ep.season, ep.episode)
                    }
                    val epWatched = watchedEpisodes.contains(epKey)
                    val isCurrentTarget = ep.season == state.recommendedSeason && ep.episode == state.recommendedEpisode
                    EpisodeGlassRow(
                        episode = ep,
                        backdrop = cardAmbientBackdrop,
                        orbBackdrop = cardAmbientBackdrop,
                        isWatched = epWatched,
                        isCurrentTarget = isCurrentTarget,
                        resumeProgress = if (isCurrentTarget && state.isResumeMidEpisode) state.resumeProgressPct else 0f,
                        onToggleWatched = { onToggleEpisodeWatched(item, ep) },
                        onPlay = { onPlayPrimary(ep, false) },
                        onDownload = { onDownloadEpisode(ep) },
                        onLongPressStreams = { onPlayPrimary(ep, true) },
                    )
                }
            }

            // 5. Cast Portrait Carousel (matches Screenshot 2)
            if (castMembers.isNotEmpty()) {
                item(key = "detail_cast") {
                    Spacer(modifier = Modifier.height(14.dp))
                    SectionHeader(title = "Cast")
                    Spacer(modifier = Modifier.height(12.dp))
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        items(keyedCastMembers, key = { it.first }) { (_, member) ->
                            CastPortraitItem(
                                member = member,
                                onClick = { onCastClick(member) },
                            )
                        }
                    }
                }
            }

            // 6. Trailers Horizontal Carousel (matches Screenshot 3)
            if (trailers.isNotEmpty()) {
                item(key = "detail_trailers") {
                    Spacer(modifier = Modifier.height(22.dp))
                    SectionHeader(title = "Trailers", subtitle = "${trailers.size}")
                    Spacer(modifier = Modifier.height(10.dp))
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        items(keyedTrailers, key = { it.first }) { (_, tr) ->
                            TrailerGlassCard(
                                trailer = tr,
                                year = item.year,
                                onClick = { trailerDialog = tr },
                            )
                        }
                    }
                }
            }

            // 7. Movie / Series Details Table (matches Screenshot 3 & 4)
            if (detail != null) {
                if (detailRows.isNotEmpty()) {
                    item(key = "detail_info_table") {
                        Spacer(modifier = Modifier.height(24.dp))
                        SectionHeader(title = if (item.kind == MediaKind.SERIES) "Series Details" else "Movie Details")
                        Spacer(modifier = Modifier.height(10.dp))
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 18.dp),
                        ) {
                            detailRows.forEachIndexed { idx, (label, value) ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 13.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(label, style = MaterialTheme.typography.bodyMedium, color = palette.textMuted)
                                    Spacer(modifier = Modifier.width(16.dp))
                                    Text(
                                        text = value,
                                        style = MaterialTheme.typography.titleMedium,
                                        color = Color.White,
                                        textAlign = TextAlign.End,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f, fill = false),
                                    )
                                }
                                if (idx < detailRows.lastIndex) {
                                    HorizontalDivider(thickness = 0.6.dp, color = Color.White.copy(alpha = 0.10f))
                                }
                            }
                        }
                    }
                }
            }

            // 8. More Like This Carousel (matches Screenshot 4)
            val similar = detail?.similar.orEmpty()
            if (similar.isNotEmpty()) {
                item(key = "detail_similar") {
                    Spacer(modifier = Modifier.height(22.dp))
                    PosterCarouselRow(
                        title = "More Like This",
                        subtitle = "${similar.size} titles",
                        items = similar,
                        onItemClick = onOpenSimilarItem,
                    )
                }
            }
        }

        // Edge fades over the main scroll (audit Q4), under the sticky header.
        VerticalEdgeFades()

        // Top Floating Header: Always has crisp Back Orb, fades in sticky Title + Add Orb when scrolled.
        // Extracted leaf: the animated alpha is read in ITS composition only, so the
        // 220ms fade recomposes this small header, not the whole screen above.
        StickyDetailHeader(
            alphaState = stickyHeaderAlphaState,
            title = item.title,
            inWatchlist = inWatchlist,
            backdrop = cardAmbientBackdrop,
            onBack = onBack,
            onToggleWatchlist = { onToggleWatchlist(item) },
        )

        // 9. Full-Screen Nuvio-Style Streams Browser Overlay (opened on Hold Play / Sources / Episode Hold)
        AnimatedVisibility(
            visible = state.streamSheetOpen,
            enter = fadeIn(tween(220)) + slideInVertically(spring(dampingRatio = 0.88f, stiffness = 360f)) { it / 6 },
            exit = fadeOut(tween(180)) + slideOutVertically { it / 6 },
            modifier = Modifier.fillMaxSize(),
        ) {
            StreamsBrowserOverlay(
                state = state,
                item = item,
                backdrop = cardAmbientBackdrop,
                onRefresh = onRefreshStreams,
                onPlayFile = onPlayFile,
                onLongPressDownload = onLongPressDownloadFile,
                onSelectOption = { idx -> onSelectOption(item, state.resolvedOptions, idx) },
                onDismiss = onDismissSheet,
            )
        }

        // 10. Download Source Chooser + Floating Mini Video Preview Player
        AnimatedVisibility(
            visible = state.downloadSheetOpen,
            enter = fadeIn(tween(220)) + slideInVertically(spring(dampingRatio = 0.88f, stiffness = 360f)) { it / 6 },
            exit = fadeOut(tween(180)) + slideOutVertically { it / 6 },
            modifier = Modifier.fillMaxSize(),
        ) {
            DownloadSourcesOverlay(
                state = state,
                item = item,
                config = downloadConfig,
                backdrop = cardAmbientBackdrop,
                onRefresh = onRefreshStreams,
                onPreviewFile = onPreviewDownloadFile,
                onDismissPreview = onDismissDownloadPreview,
                onStartDownload = onStartDownloadFile,
                onDismiss = onDismissDownloadSheet,
            )
        }

        // In-app trailer playback (embedded YouTube), launched from TrailerGlassCard tap.
        val currentTrailer = trailerDialog
        if (currentTrailer != null) {
            val tr = currentTrailer
            val webViewHolder = remember(tr.ytId) { mutableStateOf<WebView?>(null) }
            val allowedHosts = setOf(
                "youtube.com",
                "www.youtube.com",
                "youtube-nocookies.com",
                "m.youtube.com",
            )
            Dialog(onDismissRequest = { trailerDialog = null }) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(Color(0xFF14151B))
                        .border(0.8.dp, Color.White.copy(alpha = 0.18f), RoundedCornerShape(16.dp))
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = tr.title.ifBlank { "Trailer" },
                        style = MaterialTheme.typography.titleMedium,
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .aspectRatio(16f / 9f)
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color.Black),
                        contentAlignment = Alignment.Center,
                    ) {
                        key(tr.ytId) {
                            AndroidView(
                                factory = { ctx ->
                                    WebView(ctx).also { webView ->
                                        webViewHolder.value = webView
                                        webView.settings.javaScriptEnabled = true
                                        webView.settings.domStorageEnabled = true
                                        webView.settings.mediaPlaybackRequiresUserGesture = false
                                        webView.webViewClient = object : WebViewClient() {
                                            override fun shouldOverrideUrlLoading(
                                                view: WebView,
                                                request: WebResourceRequest,
                                            ): Boolean {
                                                val uri = request.url ?: return true
                                                if (uri.scheme == "about") return false
                                                return uri.host?.lowercase() !in allowedHosts
                                            }

                                            @Suppress("DEPRECATION")
                                            @Deprecated("Legacy WebViewClient overload kept for API < 24 compatibility")
                                            override fun shouldOverrideUrlLoading(
                                                view: WebView,
                                                url: String,
                                            ): Boolean {
                                                if (url.startsWith("about:")) return false
                                                return Uri.parse(url).host?.lowercase() !in allowedHosts
                                            }
                                        }
                                        webView.loadUrl(
                                            "https://www.youtube.com/embed/${Uri.encode(tr.ytId)}?autoplay=1&rel=0",
                                        )
                                    }
                                },
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                    }
                    DisposableEffect(tr.ytId) {
                        onDispose {
                            val webView = webViewHolder.value
                            if (webView != null) {
                                runCatching { webView.stopLoading() }
                                runCatching { webView.removeJavascriptInterface("fluxTrailer") }
                                runCatching { webView.loadUrl("about:blank") }
                                runCatching { (webView.parent as? ViewGroup)?.removeView(webView) }
                                runCatching { webView.destroy() }
                            }
                            webViewHolder.value = null
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TextButton(
                            onClick = {
                                runCatching {
                                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(tr.watchUrl)))
                                }
                            },
                        ) {
                            Text("Open in YouTube")
                        }
                        Spacer(modifier = Modifier.weight(1f))
                        TextButton(onClick = { trailerDialog = null }) {
                            Text("Close")
                        }
                    }
                }
            }
        }
    }
}

/**
 * Sticky top bar for [DetailScreen]. [alphaState] is read in this leaf's
 * composition only (fade timing/visibility) and in draw phase inside the
 * graphicsLayer blocks, so DetailScreen itself no longer recomposes per
 * animation frame. The gradient keeps its full-strength stops and is faded
 * by the layer alpha, which is exactly the previous per-stop alpha scaling.
 */
@Composable
private fun StickyDetailHeader(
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

@Composable
private fun StreamsBrowserOverlay(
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

private val SIZE_MB_REGEX = Regex("([0-9]+(?:\\.[0-9]+)?)")

private fun parseSizeMb(size: String?): Double {
    if (size.isNullOrBlank()) return 0.0
    // Hoisted pattern: this ran inside the download sort comparator
    // (per comparison) and per row, compiling a fresh Regex every call.
    val num = SIZE_MB_REGEX.find(size)?.groupValues?.get(1)?.toDoubleOrNull() ?: return 0.0
    return if (size.contains("GB", ignoreCase = true)) num * 1024.0 else num
}

@Composable
private fun MetaCreditRow(label: String, value: String) {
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
private fun CastPortraitItem(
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
private fun TrailerGlassCard(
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

private val EPISODE_AIR_DATE_FORMATTER: DateTimeFormatter =
    DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.US)

// EpisodeItem.released is a date string (Cinemeta truncates to yyyy-MM-dd).
// A future date means the episode has not aired: flag it unaired so the row
// can show a countdown chip and dim the artwork. Past/today/unparseable
// dates keep the existing plain released-date subline.
private fun episodeAirCountdown(released: String?): Pair<Boolean, String?> {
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
private fun EpisodeGlassRow(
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
                LiquidGlassOrb(onClick = onPlay, backdrop = orbBackdrop, size = 34.dp, lightweight = true) {
                    Icon(Icons.Rounded.PlayArrow, contentDescription = "Play episode", tint = Color.White, modifier = Modifier.size(17.dp))
                }
                LiquidGlassOrb(onClick = onDownload, backdrop = orbBackdrop, size = 34.dp, lightweight = true) {
                    Icon(Icons.Rounded.Download, contentDescription = "Download episode", tint = Color.White, modifier = Modifier.size(16.dp))
                }
                LiquidGlassOrb(
                    onClick = onToggleWatched,
                    backdrop = orbBackdrop,
                    size = 34.dp,
                    active = isWatched,
                    lightweight = true,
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
private fun StreamSkeletonCard(modifier: Modifier = Modifier) {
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
private fun FileReleaseGlassCard(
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
        file.likelyHevc10Bit && !DeviceCapabilities.current.decodes4kHevcMain10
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
private fun DownloadSourcesOverlay(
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

@Composable
private fun MiniPreviewVideoBox(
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
