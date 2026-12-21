package com.dwip.flux.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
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
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.layout.LazyLayoutCacheWindow
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.BookmarkBorder
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import coil.compose.AsyncImage
import coil.compose.AsyncImagePainter
import com.dwip.flux.data.ArtworkTintRoles
import com.dwip.flux.data.HistoryEntry
import com.dwip.flux.data.MediaItem
import com.dwip.flux.ui.glass.LiquidGlassCard
import com.dwip.flux.ui.glass.LiquidGlassChip
import com.dwip.flux.ui.glass.LiquidGlassOrb
import com.kashif_e.backdrop.Backdrop
import com.kashif_e.backdrop.backdrops.layerBackdrop
import com.kashif_e.backdrop.backdrops.rememberLayerBackdrop
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.absoluteValue

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun HomeScreen(
    state: HomeUiState,
    history: List<HistoryEntry>,
    watchlistIds: Set<String>,
    watchedIds: Set<String> = emptySet(),
    customListRows: List<com.dwip.flux.data.CustomListRow> = emptyList(),
    activeProfile: com.dwip.flux.data.HouseholdProfile? = null,
    onOpenProfiles: () -> Unit = {},
    ambientBackdrop: Backdrop,
    onHeroArtworkChanged: (String?) -> Unit,
    onSelectFilter: (HomeFilter) -> Unit,
    onRefresh: () -> Unit,
    onOpenSearch: () -> Unit,
    onOpenAddons: () -> Unit,
    onItemClick: (MediaItem) -> Unit,
    onItemLongClick: (MediaItem) -> Unit = onItemClick,
    onHistoryClick: (HistoryEntry) -> Unit = { onItemClick(it.item) },
    onHistoryLongClick: (HistoryEntry) -> Unit = { onItemLongClick(it.item) },
    onToggleWatchlist: (MediaItem) -> Unit,
    ambientTint: ArtworkTintRoles? = null,
    modifier: Modifier = Modifier,
) {
    // Saveable across config change / process recreation (tab switches in
    // MainActivity dispose this composition, so plain remember lost scroll).
    val listState = rememberSaveable(saver = LazyListState.Saver) { LazyListState() }
    // Static gradient hoisted: HomeScreen recomposes on every VM state batch
    // (watched sets, rows), and a fresh Brush per recomposition is pure waste.
    val topGradientBrush = remember {
        Brush.verticalGradient(
            colorStops = arrayOf(
                0.0f to Color.Black.copy(alpha = 0.54f),
                0.5f to Color.Black.copy(alpha = 0.18f),
                1.0f to Color.Transparent,
            ),
        )
    }

    // No opaque background here (audit Q1): MainActivity's root black
    // fallback + AmbientAuroraWallpaper show through, so the ambient hero
    // art (and the glass refracting it via ambientBackdrop) stays visible
    // behind the rows instead of being painted over.
    Box(
        modifier = modifier
            .fillMaxSize(),
    ) {
        when {
            state.loading && state.rows.isEmpty() -> {
                val spinTransition = rememberInfiniteTransition(label = "initSpin")
                val angle by spinTransition.animateFloat(
                    initialValue = 0f,
                    targetValue = 360f,
                    animationSpec = infiniteRepeatable(tween(950, easing = LinearEasing), RepeatMode.Restart),
                    label = "angle",
                )
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    LiquidGlassCard(backdrop = ambientBackdrop, frosted = true) {
                        Column(
                            modifier = Modifier.padding(horizontal = 32.dp, vertical = 26.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Icon(
                                Icons.Rounded.Refresh,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier
                                    .size(30.dp)
                                    .graphicsLayer { rotationZ = angle },
                            )
                            Spacer(modifier = Modifier.height(12.dp))
                            Text(
                                "Loading Stremio & Nuvio catalogs…",
                                style = MaterialTheme.typography.titleMedium,
                                color = Color.White,
                            )
                        }
                    }
                }
            }

            state.error != null && state.rows.isEmpty() -> {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    ErrorStateBox(message = state.error, backdrop = ambientBackdrop, onRetry = onRefresh)
                }
            }

            else -> {
                val visibleRows = state.visibleRows
                // Occurrence-suffixed keys: row ids are "${addon.id}:${type}:${cat.id}"
                // built in the VM, and a duplicate addon/catalog pair (duplicate
                // install, misconfigured addon, stale cached rows) would hand the
                // LazyColumn duplicate keys and crash. Suffix only true duplicates.
                val keyedVisibleRows = remember(visibleRows) {
                    occurrenceKeyed(visibleRows) { it.id }
                }
                val keyedCustomListRows = remember(customListRows) {
                    occurrenceKeyed(customListRows) { "clist_${it.config.id}" }
                }
                // Rows render only when they hold items (and Continue/custom
                // rows are ALL-filter only), so a filter with no loaded
                // titles would otherwise leave chips over a blank page.
                val hasRowContent = remember(visibleRows, history, customListRows, state.filter) {
                    visibleRows.any { it.items.isNotEmpty() } ||
                        (state.filter == HomeFilter.ALL && (history.isNotEmpty() || customListRows.any { it.items.isNotEmpty() }))
                }
                LazyColumn(
                    state = listState,
                    cacheWindow = LazyLayoutCacheWindow(aheadFraction = 1.0f, behindFraction = 0.2f),
                    contentPadding = PaddingValues(bottom = 114.dp),
                    verticalArrangement = Arrangement.spacedBy(0.dp),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    // Hero is ALL-filter only; other filters open straight on rows.
                    if (state.heroItems.isNotEmpty() && state.filter == HomeFilter.ALL) {
                        item(key = "hero") {
                            GlassHeroSection(
                                items = state.heroItems,
                                listState = listState,
                                ambientTint = ambientTint,
                                onHeroArtworkChanged = onHeroArtworkChanged,
                                onOpenItem = onItemClick,
                                onLongPressItem = onItemLongClick,
                            )
                        }
                    } else {
                        item(key = "heroSpacer") { Spacer(modifier = Modifier.statusBarsPadding().height(68.dp)) }
                    }

                    // Filter chips attached seamlessly to the bottom of Hero with zero gap
                    item(key = "filters") {
                        LazyRow(
                            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 14.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            items(HomeFilter.entries, key = { it.name }) { filter ->
                                LiquidGlassChip(
                                    label = filter.label,
                                    selected = state.filter == filter,
                                    onClick = { onSelectFilter(filter) },
                                )
                            }
                        }
                    }

                    if (history.isNotEmpty() && state.filter == HomeFilter.ALL) {
                        item(key = "continue") {
                            ContinueWatchingRow(
                                entries = history,
                                onItemClick = onItemClick,
                                onEntryClick = onHistoryClick,
                                onEntryLongClick = onHistoryLongClick,
                                rightEdgeFade = true,
                            )
                        }
                    }

                    items(keyedVisibleRows, key = { it.first }, contentType = { "poster_row" }) { (_, row) ->
                        if (row.items.isNotEmpty()) {
                            Spacer(modifier = Modifier.height(22.dp))
                            PosterCarouselRow(
                                title = row.title,
                                subtitle = row.subtitle,
                                items = row.items,
                                watchedIds = watchedIds,
                                onItemClick = onItemClick,
                                onItemLongClick = onItemLongClick,
                                rightEdgeFade = true,
                                modifier = Modifier.animateItem(
                                    placementSpec = spring(stiffness = 600f, dampingRatio = 0.9f),
                                    fadeInSpec = tween(220),
                                ),
                            )
                        }
                    }

                    if (state.filter == HomeFilter.ALL && customListRows.isNotEmpty()) {
                        items(keyedCustomListRows, key = { it.first }, contentType = { "poster_row" }) { (_, clRow) ->
                            if (clRow.items.isNotEmpty()) {
                                Spacer(modifier = Modifier.height(22.dp))
                                PosterCarouselRow(
                                    title = clRow.config.title,
                                    subtitle = "${clRow.config.provider.label} List",
                                    items = clRow.items,
                                    watchedIds = watchedIds,
                                    onItemClick = onItemClick,
                                    onItemLongClick = onItemLongClick,
                                    rightEdgeFade = true,
                                    modifier = Modifier.animateItem(
                                        placementSpec = spring(stiffness = 600f, dampingRatio = 0.9f),
                                        fadeInSpec = tween(220),
                                    ),
                                )
                            }
                        }
                    }

                    if (!hasRowContent) {
                        item(key = "home_empty") {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 24.dp, vertical = 32.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Text(
                                    text = if (state.filter == HomeFilter.ALL) {
                                        "No catalogs loaded yet. Install addons in Settings, then refresh."
                                    } else {
                                        "No ${state.filter.label} titles loaded. Try another filter or refresh."
                                    },
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = Color.White.copy(alpha = 0.72f),
                                    textAlign = TextAlign.Center,
                                )
                                LiquidGlassChip(label = "Refresh", selected = false, onClick = onRefresh)
                            }
                        }
                    }
                }
            }
        }

        // Edge fades over the main list (audit Q4): non-interactive overlay
        // Boxes (top 20dp / bottom 14dp) over the fillMaxSize LazyColumn.
        VerticalEdgeFades()

        // Smooth top status-bar gradient (no shader cost)
        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .height(104.dp)
                .background(topGradientBrush),
        )

        // Floating top crystal bending Liquid Glass chrome over live feedBackdrop
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LiquidGlassCard(
                backdrop = ambientBackdrop,
                cornerRadius = 100.dp,
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Flux",
                        style = MaterialTheme.typography.titleLarge,
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }

            Spacer(modifier = Modifier.weight(1f))

            // No pull-to-refresh in the app yet; refresh orb is the explicit
            // hard-refresh affordance. It spins ONLY for a user-initiated
            // refresh that is still running: background/silent loads never
            // animate it, and the spin stops as soon as loading completes.
            // The transition is composed only while spinning so no animation
            // runs (and no frame work happens) in the idle state.
            var refreshRequested by remember { mutableStateOf(false) }
            LaunchedEffect(state.loading) {
                if (!state.loading) refreshRequested = false
            }
            val spinning = refreshRequested && state.loading
            val orbSpinAngle = if (spinning) {
                val spinTransition = rememberInfiniteTransition(label = "homeRefreshSpin")
                val angle by spinTransition.animateFloat(
                    initialValue = 0f,
                    targetValue = 360f,
                    animationSpec = infiniteRepeatable(tween(900, easing = LinearEasing), RepeatMode.Restart),
                    label = "homeRefreshAngle",
                )
                angle
            } else {
                0f
            }
            LiquidGlassOrb(
                onClick = {
                    if (!spinning) {
                        refreshRequested = true
                        onRefresh()
                    }
                },
                backdrop = ambientBackdrop,
            ) {
                Icon(
                    Icons.Rounded.Refresh,
                    contentDescription = "Refresh",
                    tint = Color.White,
                    modifier = Modifier
                        .size(20.dp)
                        .graphicsLayer { rotationZ = orbSpinAngle },
                )
            }
            Spacer(modifier = Modifier.width(8.dp))

            LiquidGlassOrb(onClick = onOpenSearch, backdrop = ambientBackdrop) {
                Icon(Icons.Rounded.Search, contentDescription = "Search", tint = Color.White, modifier = Modifier.size(20.dp))
            }
        }
    }
}

@Composable
private fun GlassHeroSection(
    items: List<MediaItem>,
    listState: LazyListState,
    onHeroArtworkChanged: (String?) -> Unit,
    onOpenItem: (MediaItem) -> Unit,
    onLongPressItem: (MediaItem) -> Unit,
    ambientTint: ArtworkTintRoles? = null,
) {
    val palette = LocalFluxPalette.current
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    // Saveable hero page: seeds rememberPagerState on first composition and
    // is kept in sync from the settled-page effect below.
    var savedHeroPage by rememberSaveable { mutableIntStateOf(0) }
    val pagerState = rememberPagerState(
        initialPage = savedHeroPage.coerceIn(0, (items.size - 1).coerceAtLeast(0)),
        pageCount = { items.size },
    )
    val heroScope = rememberCoroutineScope()
    // One scrim brush shared by every pager page: building it per page
    // composition allocated a 7-stop gradient for each composed page.
    val heroScrimBrush = remember(palette.background) { HeroScrimBrush(palette.background) }
    var autoScrolling by remember { mutableStateOf(false) }
    var lastPagerSettledAt by remember { mutableLongStateOf(0L) }

    // Fire the ambient artwork callback on the *settled* page (audit D5),
    // not mid-swipe: currentPage flips as soon as a swipe passes halfway,
    // which crossfaded the ambient wash to the incoming page while the
    // hero was still showing the outgoing one.
    LaunchedEffect(pagerState, items) {
        snapshotFlow { pagerState.settledPage }.collect { settled ->
            savedHeroPage = settled
            val current = items.getOrNull(settled)
            onHeroArtworkChanged(current?.backdrop ?: current?.poster)
        }
    }

    LaunchedEffect(pagerState.isScrollInProgress) {
        if (!pagerState.isScrollInProgress) {
            lastPagerSettledAt = System.currentTimeMillis()
        }
    }

    // Read the hero list through updated state inside the loop: this
    // effect captures the list from its launch composition, so if a
    // refresh shrinks the heroes between recomposition and effect
    // restart, the stale size could target a page the pager no longer
    // has (animateScrollToPage out of bounds).
    val currentHeroItems by rememberUpdatedState(items)
    LaunchedEffect(items.size) {
        while (true) {
            delay(6500L)
            val currentItems = currentHeroItems
            if (currentItems.size <= 1) break
            if (!pagerState.isScrollInProgress && listState.firstVisibleItemIndex == 0 &&
                pagerState.currentPage in 0 until currentItems.size
            ) {
                val next = (pagerState.currentPage + 1) % currentItems.size
                autoScrolling = true
                try {
                    pagerState.animateScrollToPage(
                        next,
                        animationSpec = FluxMotion.heroSpec,
                    )
                } finally {
                    autoScrolling = false
                    lastPagerSettledAt = System.currentTimeMillis()
                }
            }
        }
    }

    val activeIndex by remember(items.size) {
        derivedStateOf { pagerState.currentPage.coerceIn(0, (items.size - 1).coerceAtLeast(0)) }
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(540.dp)
            .background(palette.background),
    ) {
        // Rehauled Hero Carousel: intentional tap -> Details, hold -> Manual Stream Selection
        HorizontalPager(
            state = pagerState,
            modifier = Modifier.fillMaxSize(),
        ) { page ->
            val item = items.getOrNull(page) ?: return@HorizontalPager
            val heroUrl = item.backdrop ?: item.poster
            val heroModel = remember(context, heroUrl) { backdropRequest(context, heroUrl) }
            // Per-page derived flag: reading pagerState.currentPage directly in
            // each page's composition subscribed EVERY composed page (current
            // +/- beyondViewport) to page flips, recomposing all of them per
            // swipe. A derivedStateOf only notifies a page when its own
            // current/not-current status actually flips (2 pages per swipe).
            val isCurrentPage by remember(page, pagerState) {
                derivedStateOf { pagerState.currentPage == page }
            }
            val logoFailedState = remember(item.id, item.logo) { mutableStateOf(false) }
            var logoFailed by logoFailedState
            // Coil keys its painter (and reload) on the error callback instance,
            // so a fresh lambda per recomposition restarted the logo load.
            val onLogoError = remember(item.logo) { { _: AsyncImagePainter.State.Error -> logoFailedState.value = true } }

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clipToBounds()
                    .graphicsLayer {
                        val pageOffset = ((pagerState.currentPage - page) + pagerState.currentPageOffsetFraction).absoluteValue.coerceIn(0f, 1f)
                        val s = lerp(0.94f, 1f, 1f - pageOffset)
                        scaleX = s
                        scaleY = s
                        alpha = lerp(0.45f, 1f, 1f - pageOffset)
                    }
                    // Only the current pager page exposes the merged "Open details"
                    // action to TalkBack; adjacent partially off-screen pages are
                    // cleared from the semantics tree so they can't be focused.
                    .then(
                        if (isCurrentPage) {
                            Modifier.semantics(mergeDescendants = true) {
                                onClick(label = "Open details") {
                                    // Guard against activation racing a page change
                                    // after this semantics node was composed.
                                    if (page == pagerState.currentPage) {
                                        onOpenItem(item)
                                        true
                                    } else {
                                        false
                                    }
                                }
                            }
                        } else {
                            Modifier.clearAndSetSemantics {}
                        },
                    )
                    .pointerInput(item.id, page) {
                        detectTapGestures(
                            onTap = { offset ->
                                val now = System.currentTimeMillis()
                                val inSafeZone = offset.y > 76.dp.toPx()
                                if (inSafeZone && !pagerState.isScrollInProgress && !autoScrolling && pagerState.currentPage == page && (now - lastPagerSettledAt) > 260L) {
                                    onOpenItem(item)
                                }
                            },
                            onLongPress = { offset ->
                                val now = System.currentTimeMillis()
                                val inSafeZone = offset.y > 76.dp.toPx()
                                if (inSafeZone && !pagerState.isScrollInProgress && !autoScrolling && pagerState.currentPage == page && (now - lastPagerSettledAt) > 260L) {
                                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                    onLongPressItem(item)
                                }
                            },
                        )
                    },
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .clipToBounds(),
                ) {
                    AsyncImage(
                        model = heroModel,
                        contentDescription = item.title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                val off = if (listState.firstVisibleItemIndex == 0) listState.firstVisibleItemScrollOffset.toFloat() else 1100f
                                translationY = off * 0.36f
                                scaleX = 1.06f
                                scaleY = 1.06f
                            },
                    )
                }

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
                        .padding(horizontal = 22.dp)
                        .padding(bottom = 36.dp)
                        .graphicsLayer {
                            val off = if (listState.firstVisibleItemIndex == 0) listState.firstVisibleItemScrollOffset.toFloat() else 1100f
                            // Fade the text out with the page swipe (audit D5)
                            // while the page Box keeps the image as a ghost.
                            val pageOff = ((pagerState.currentPage - page) + pagerState.currentPageOffsetFraction).absoluteValue.coerceIn(0f, 1f)
                            translationY = off * 0.12f
                            alpha = (1f - (off / 900f)).coerceIn(0f, 1f) * (1f - pageOff)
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
                                .height(82.dp),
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

                    Spacer(modifier = Modifier.height(10.dp))

                    val metaLine = remember(item.kind, item.genres, item.runtime, item.year) {
                        buildList {
                            add(if (item.kind == com.dwip.flux.data.MediaKind.SERIES) "Series" else "Movie")
                            item.genres.firstOrNull()?.let { add(it) }
                            item.runtime?.let { add(it) }
                            item.year?.let { add(it) }
                        }.joinToString("  •  ")
                    }
                    if (metaLine.isNotBlank()) {
                        Text(
                            text = metaLine,
                            style = MaterialTheme.typography.bodyMedium,
                            color = Color.White.copy(alpha = 0.90f),
                            fontWeight = FontWeight.Medium,
                            textAlign = TextAlign.Center,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        val certLabel = remember(item.certification) {
                            item.certification?.let { "$it | RELEASED" } ?: "RELEASED"
                        }
                        Box(
                            modifier = Modifier
                                .clip(androidx.compose.foundation.shape.RoundedCornerShape(8.dp))
                                .border(0.9.dp, Color.White.copy(alpha = 0.42f), androidx.compose.foundation.shape.RoundedCornerShape(8.dp))
                                .padding(horizontal = 10.dp, vertical = 3.dp),
                        ) {
                            Text(certLabel, style = MaterialTheme.typography.labelMedium, color = Color.White, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        item.rating?.let { rating ->
                            Box(
                                modifier = Modifier
                                    .clip(androidx.compose.foundation.shape.RoundedCornerShape(6.dp))
                                    .background(Color(0xFFF5C518))
                                    .padding(horizontal = 6.dp, vertical = 2.dp),
                            ) {
                                Text("IMDb", style = MaterialTheme.typography.labelSmall, color = Color.Black, fontWeight = FontWeight.ExtraBold)
                            }
                            Text(rating, style = MaterialTheme.typography.labelLarge, color = Color.White, fontWeight = FontWeight.Bold)
                        }
                        Text(
                            text = "•  ${item.addonName ?: "EN"}",
                            style = MaterialTheme.typography.labelMedium,
                            color = Color.White.copy(alpha = 0.85f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }

                    item.overview?.takeIf { it.isNotBlank() }?.let { ov ->
                        Spacer(modifier = Modifier.height(10.dp))
                        Text(
                            text = ov,
                            style = MaterialTheme.typography.bodySmall,
                            color = Color.White.copy(alpha = 0.72f),
                            textAlign = TextAlign.Center,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }

                    // Visible actions (tap anywhere already opened Details, but
                    // that was undiscoverable). Play mirrors the hero long-press
                    // (manual stream selection); Details mirrors the tap.
                    Spacer(modifier = Modifier.height(12.dp))
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        LiquidGlassChip(
                            label = "Play",
                            selected = true,
                            onClick = {
                                if (page == pagerState.currentPage) onLongPressItem(item)
                            },
                        )
                        LiquidGlassChip(
                            label = "Details",
                            selected = false,
                            onClick = {
                                if (page == pagerState.currentPage) onOpenItem(item)
                            },
                        )
                    }
                }
            }
        }

        if (items.size > 1) {
            Row(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 12.dp)
                    .graphicsLayer {
                        val off = if (listState.firstVisibleItemIndex == 0) listState.firstVisibleItemScrollOffset.toFloat() else 1100f
                        translationY = off * 0.12f
                        alpha = (1f - (off / 900f)).coerceIn(0f, 1f)
                    },
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                repeat(items.size) { i ->
                    val active = i == activeIndex
                    val w by animateDpAsState(if (active) 24.dp else 6.dp, spring(stiffness = 450f), label = "dotW")
                    val c by animateColorAsState(
                        if (active) Color.White else Color.White.copy(alpha = 0.34f),
                        label = "dotC",
                    )
                    Box(
                        modifier = Modifier
                            .padding(horizontal = 3.dp)
                            .height(6.dp)
                            .width(w)
                            .clip(CircleShape)
                            .background(c)
                            .clickable(onClickLabel = "Go to hero ${i + 1}") {
                                heroScope.launch { pagerState.animateScrollToPage(i) }
                            },
                    )
                }
            }
        }
    }
}
