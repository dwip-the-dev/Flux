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
    // While the full detail is still loading (only the summary item is
    // known), Play and the action orbs must not fire against partial state.
    val actionsDisabled = state.loading && detail == null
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
                    // The CTA always reads as Play / Continue (or Watch Again
                    // once finished) — never "Finding Best Stream…", which made
                    // the button look broken while sources resolved in the bg.
                    val primaryLabel = when {
                        item.kind == MediaKind.SERIES -> {
                            val sNum = ctaEpisode?.season ?: state.recommendedSeason ?: effectiveSeason
                            val eNum = ctaEpisode?.episode ?: state.recommendedEpisode ?: 1
                            val tag = "S${sNum.toString().padStart(2, '0')}E${eNum.toString().padStart(2, '0')}"
                            if (resumeCta) "Continue $tag" else "Play $tag"
                        }
                        state.isResumeMidEpisode -> "Continue"
                        inHistory -> "Watch Again"
                        else -> "Play"
                    }

                    LiquidGlassButton(
                        onClick = { onPlayPrimary(ctaEpisode, false) },
                        onLongClick = { onPlayPrimary(ctaEpisode, true) },
                        backdrop = cardAmbientBackdrop,
                        primaryWhite = true,
                        enabled = !actionsDisabled,
                        height = 54.dp,
                        modifier = Modifier.fillMaxWidth().alpha(if (actionsDisabled) 0.45f else 1f),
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
                            enabled = !actionsDisabled,
                        ) {
                            Icon(Icons.Rounded.Download, contentDescription = "Download", tint = Color.White, modifier = Modifier.size(21.dp))
                        }

                        LiquidGlassOrb(
                            onClick = onOpenStreams,
                            backdrop = cardAmbientBackdrop,
                            size = 50.dp,
                            enabled = !actionsDisabled,
                        ) {
                            Icon(Icons.Rounded.Tune, contentDescription = "Streams", tint = Color.White, modifier = Modifier.size(21.dp))
                        }

                        if (isWatched) {
                            LiquidGlassOrb(
                                onClick = { onToggleWatched(item) },
                                backdrop = cardAmbientBackdrop,
                                size = 50.dp,
                                active = true,
                                enabled = !actionsDisabled,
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
                                enabled = !actionsDisabled,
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
                            enabled = !actionsDisabled,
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
                                enabled = !actionsDisabled,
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

                    val sourceStatus = when {
                        state.loadingStreams -> "Finding the best stream… · Hold Play to pick"
                        state.matchedFiles.isNotEmpty() ->
                            "Tap Play for best stream · Hold Play to pick (${state.matchedFiles.size} sources)"
                        else -> "Tap Play for best stream · Hold Play for all sources"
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
