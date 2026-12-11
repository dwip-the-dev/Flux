package com.dwip.flux.ui

import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Clear
import androidx.compose.material.icons.rounded.Search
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
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.dwip.flux.data.MediaItem
import com.dwip.flux.data.SearchHistoryStore
import com.dwip.flux.ui.glass.LiquidGlassCard
import com.dwip.flux.ui.glass.LiquidGlassChip
import com.dwip.flux.ui.glass.LiquidGlassSearchField
import com.kashif_e.backdrop.Backdrop
import kotlinx.coroutines.flow.distinctUntilChanged

private val QUICK_SEARCHES = listOf("Inception", "Pushpa", "Solo Leveling", "Dune", "Attack on Titan", "Interstellar", "Breaking Bad")

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SearchScreen(
    state: SearchUiState,
    backdrop: Backdrop,
    watchedIds: Set<String> = emptySet(),
    onQueryChange: (String) -> Unit,
    onModeChange: (SearchMode) -> Unit,
    onSearch: (String?) -> Unit,
    onLoadMore: () -> Unit = {},
    onItemClick: (MediaItem) -> Unit,
    onItemLongClick: ((MediaItem) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val palette = LocalFluxPalette.current
    val keyboard = LocalSoftwareKeyboardController.current
    val context = LocalContext.current
    val store = remember(context) { SearchHistoryStore(context) }
    var history by remember { mutableStateOf(store.history()) }
    val gridState = rememberLazyGridState()
    val visibleItems = state.items.take(state.visibleLimit)

    // A fresh search replaces items but gridState is retained, so without this the
    // new results would open at the old scroll index. Bump an epoch whenever a
    // search starts loading, then request top (safe while the grid is detached
    // during loading; the request is applied when results attach).
    var searchEpoch by remember { mutableIntStateOf(0) }
    LaunchedEffect(state.loading) {
        if (state.loading && state.searched) searchEpoch++
    }
    LaunchedEffect(searchEpoch) {
        if (searchEpoch > 0) gridState.requestScrollToItem(0)
    }

    LaunchedEffect(gridState, state.items.size, state.visibleLimit, state.loadingMore, state.canLoadMore) {
        snapshotFlow {
            val lastIdx = gridState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            val total = gridState.layoutInfo.totalItemsCount
            total > 0 && lastIdx >= (total - 6).coerceAtLeast(0)
        }
            .distinctUntilChanged()
            .collect { nearBottom ->
                if (nearBottom && !state.loading && (state.visibleLimit < state.items.size || state.canLoadMore)) {
                    onLoadMore()
                }
            }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .statusBarsPadding()
            .padding(top = 12.dp),
    ) {
        Text(
            text = "Search",
            style = MaterialTheme.typography.headlineMedium,
            color = Color.White,
            modifier = Modifier.padding(horizontal = 16.dp),
        )

        Spacer(modifier = Modifier.height(12.dp))

        LiquidGlassSearchField(
            value = state.query,
            onValueChange = onQueryChange,
            backdrop = backdrop,
            placeholder = "Movies, series, anime, IMDb ID…",
            leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null, tint = palette.accentVariant) },
            trailingIcon = {
                if (state.query.isNotEmpty()) {
                    IconButton(onClick = { onQueryChange("") }) {
                        Icon(Icons.Rounded.Clear, contentDescription = "Clear", tint = palette.textMuted)
                    }
                }
            },
            onSubmit = {
                store.record(state.query)
                history = store.history()
                keyboard?.hide()
                onSearch(null)
            },
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
        )

        Spacer(modifier = Modifier.height(12.dp))

        Row(
            modifier = Modifier.padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            SearchMode.entries.forEach { mode ->
                LiquidGlassChip(
                    label = mode.label,
                    selected = state.mode == mode,
                    onClick = { onModeChange(mode) },
                    backdrop = backdrop,
                )
            }
        }

        // loadingMore is signalled by the footer spinner in the grid below; a second
        // top indicator here duplicated it and shifted the grid down when it appeared.
        Spacer(modifier = Modifier.height(4.dp))

        when {
            state.loading && visibleItems.isEmpty() -> {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = palette.accentVariant)
                }
            }

            state.error != null && visibleItems.isEmpty() -> {
                ErrorStateBox(message = state.error, backdrop = backdrop, onRetry = { onSearch(null) })
            }

            !state.searched -> {
                Column {
                    if (history.isNotEmpty()) {
                        LiquidGlassCard(
                            backdrop = backdrop,
                            cornerRadius = 22.dp,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 0.dp),
                        ) {
                            Column(modifier = Modifier.padding(18.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        "Recent Searches",
                                        style = MaterialTheme.typography.titleMedium,
                                        color = Color.White,
                                        modifier = Modifier.weight(1f),
                                    )
                                    TextButton(
                                        onClick = {
                                            store.clear()
                                            history = store.history()
                                        },
                                    ) {
                                        Text("Clear", color = palette.textMuted)
                                    }
                                }
                                Spacer(modifier = Modifier.height(12.dp))
                                val visibleHistory = history.take(8)
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    visibleHistory.forEach { tag ->
                                        LiquidGlassChip(
                                            label = tag,
                                            selected = false,
                                            onClick = {
                                                keyboard?.hide()
                                                store.record(tag)
                                                history = store.history()
                                                onSearch(tag)
                                            },
                                            backdrop = backdrop,
                                        )
                                    }
                                    if (history.size > visibleHistory.size) {
                                        Text(
                                            text = "+${history.size - visibleHistory.size} more",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = palette.textMuted,
                                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 6.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }

                    LiquidGlassCard(
                        backdrop = backdrop,
                        cornerRadius = 22.dp,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                    ) {
                        Column(modifier = Modifier.padding(18.dp)) {
                            Text("Trending Lookups", style = MaterialTheme.typography.titleMedium, color = Color.White)
                            Spacer(modifier = Modifier.height(12.dp))
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                QUICK_SEARCHES.forEach { tag ->
                                    LiquidGlassChip(
                                        label = tag,
                                        selected = false,
                                        onClick = {
                                            keyboard?.hide()
                                            store.record(tag)
                                            history = store.history()
                                            onSearch(tag)
                                        },
                                        backdrop = backdrop,
                                    )
                                }
                            }
                        }
                    }
                }
            }

            visibleItems.isEmpty() -> {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        text = if (state.query.isBlank()) {
                            "No results in ${state.mode.label}"
                        } else {
                            "No results for \"${state.query}\" in ${state.mode.label}"
                        },
                        style = MaterialTheme.typography.bodyLarge,
                        color = palette.textMuted,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(horizontal = 24.dp),
                    )
                }
            }

            else -> {
                LazyVerticalGrid(
                    state = gridState,
                    columns = GridCells.Fixed(3),
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalEdgeFade(topFade = 20.dp, bottomFade = 14.dp),
                    contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 16.dp, bottom = 116.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    items(visibleItems, key = { "${it.source.key}_${it.id}" }) { item ->
                        val isW = watchedIds.contains(item.id) || (item.imdbId != null && watchedIds.contains(item.imdbId))
                        NuvioPosterCard(
                            item = item,
                            onClick = { onItemClick(item) },
                            onLongClick = if (onItemLongClick != null) { { onItemLongClick(item) } } else null,
                            compact = true,
                            isWatched = isW,
                        )
                    }

                    if (state.loadingMore || state.visibleLimit < state.items.size) {
                        item(span = { GridItemSpan(3) }) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 12.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                CircularProgressIndicator(
                                    color = palette.accentVariant,
                                    strokeWidth = 2.dp,
                                    modifier = Modifier.size(22.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
