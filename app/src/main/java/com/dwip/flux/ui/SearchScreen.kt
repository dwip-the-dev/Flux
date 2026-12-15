package com.dwip.flux.ui

import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Clear
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Link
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.dwip.flux.data.MediaItem
import com.dwip.flux.data.SearchHistoryStore
import com.dwip.flux.ui.glass.LiquidGlassCard
import com.dwip.flux.ui.glass.LiquidGlassChip
import com.dwip.flux.ui.glass.LiquidGlassSearchField
import com.kashif_e.backdrop.Backdrop
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import java.util.Locale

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
    onOpenPastedUrl: (String) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val clipboard = LocalClipboard.current
    val clipboardScope = rememberCoroutineScope()
    val palette = LocalFluxPalette.current
    val keyboard = LocalSoftwareKeyboardController.current
    val context = LocalContext.current
    val store = remember(context) { SearchHistoryStore(context) }
    var history by remember { mutableStateOf(store.history()) }
    val gridState = rememberSaveable(saver = LazyGridState.Saver) { LazyGridState() }
    var searchListOptions by remember { mutableStateOf(ListOptions()) }
    var listOptionsSheetOpen by remember { mutableStateOf(false) }
    // Default options keep addon order; the sheet re-sorts/filters client-side.
    // No history is available here, so watched state is watched/unwatched only.
    val optionedItems = remember(state.items, searchListOptions, watchedIds) {
        // Decorate-sort at the call site: ListOptionsLogic's comparator re-runs
        // its selectors per comparison, so the year/rating regex parses and the
        // title lowercase are precomputed once per item (O(n)) into lookup maps
        // and the selectors become O(1) map reads per comparison.
        val titles = HashMap<MediaItem, String>(state.items.size)
        val years = HashMap<MediaItem, Int?>(state.items.size)
        val ratings = HashMap<MediaItem, Float?>(state.items.size)
        val watchedStates = HashMap<MediaItem, ListWatchedState>(state.items.size)
        state.items.forEach { item ->
            titles[item] = item.title.lowercase(Locale.ROOT)
            years[item] = parseMediaYear(item.year)
            ratings[item] = parseMediaRating(item.rating)
            val watched = watchedIds.contains(item.id) ||
                (item.imdbId != null && watchedIds.contains(item.imdbId))
            watchedStates[item] = if (watched) ListWatchedState.WATCHED else ListWatchedState.UNWATCHED
        }
        ListOptionsLogic.apply(
            items = state.items,
            options = searchListOptions,
            title = { titles[it].orEmpty() },
            year = { years[it] },
            rating = { ratings[it] },
            watchedState = { watchedStates[it] ?: ListWatchedState.UNWATCHED },
        )
    }
    // Remembered take(): an unremembered take() allocated a fresh list on every
    // recomposition, which invalidated the keyedVisibleItems remember below on
    // every frame (e.g. each keystroke) and rebuilt all grid keys.
    val visibleItems = remember(optionedItems, state.visibleLimit) {
        optionedItems.take(state.visibleLimit.coerceAtLeast(0))
    }
    // Occurrence-suffixed keys: source+id alone can repeat when several
    // catalogs return the same meta, and a duplicate LazyGrid key throws.
    val keyedVisibleItems = remember(visibleItems) {
        occurrenceKeyed(visibleItems) { "${it.source.key}_${it.id}" }
    }

    // Live suggestions while typing. The VM already debounces catalog
    // searches (360ms, >=2 chars) into state.items, so catalog suggestions
    // reuse that submit path verbatim; history matches are instantaneous.
    // dismissedSuggestionsFor hides the dropdown for the exact query text
    // that was submitted/selected; any further typing shows it again.
    var dismissedSuggestionsFor by remember { mutableStateOf<String?>(null) }

    fun submitSuggestion(query: String) {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return
        dismissedSuggestionsFor = trimmed
        keyboard?.hide()
        store.record(trimmed)
        history = store.history()
        onSearch(trimmed)
    }

    val trimmedQuery = state.query.trim()
    val historyMatches = remember(history, trimmedQuery) {
        if (trimmedQuery.length < 2) {
            emptyList()
        } else {
            history.filter {
                it.contains(trimmedQuery, ignoreCase = true) &&
                    !it.equals(trimmedQuery, ignoreCase = true)
            }.take(4)
        }
    }
    val catalogMatches = remember(state.items, state.searched, state.loading) {
        if (state.searched && !state.loading) state.items.take(5) else emptyList()
    }
    val visibleHistory = remember(history) { history.take(8) }
    // Compare against the trimmed query: after submitting "dune " the raw
    // query still differs from the stored trimmed dismissal and the dropdown
    // would immediately reopen.
    val showSuggestions = dismissedSuggestionsFor != trimmedQuery &&
        trimmedQuery.length >= 2 &&
        (historyMatches.isNotEmpty() || catalogMatches.isNotEmpty() || state.loading)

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

    // snapshotFlow collects with the effect's captured state; without
    // rememberUpdatedState the loading/limit reads go stale between relaunches.
    val currentSearchState by rememberUpdatedState(state)
    val currentOnLoadMore by rememberUpdatedState(onLoadMore)
    // loadingMore is deliberately not an effect key: flipping it relaunched
    // the collector, whose initial snapshotFlow emission re-entered
    // onLoadMore while a fetch was already in flight (the VM dedupes, but
    // the guard below keeps that contract local). items/visibleLimit/
    // canLoadMore still change on completion, re-arming the trigger.
    LaunchedEffect(gridState, state.items.size, state.visibleLimit, state.canLoadMore) {
        snapshotFlow {
            val lastIdx = gridState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            val total = gridState.layoutInfo.totalItemsCount
            total > 0 && lastIdx >= (total - 6).coerceAtLeast(0)
        }
            .distinctUntilChanged()
            .collect { nearBottom ->
                val s = currentSearchState
                if (nearBottom && !s.loading && !s.loadingMore && (s.visibleLimit < s.items.size || s.canLoadMore)) {
                    currentOnLoadMore()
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
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (state.query.isNotEmpty()) {
                        IconButton(onClick = { onQueryChange("") }) {
                            Icon(Icons.Rounded.Clear, contentDescription = "Clear", tint = palette.textMuted)
                        }
                    }
                    IconButton(onClick = {
                        clipboardScope.launch {
                            val pasted = runCatching {
                                clipboard.getClipEntry()?.clipData?.getItemAt(0)?.text?.toString()?.trim()
                            }.getOrNull().orEmpty()
                            if (pasted.isNotBlank()) {
                                keyboard?.hide()
                                onOpenPastedUrl(pasted)
                            }
                        }
                    }) {
                        Icon(Icons.Rounded.Link, contentDescription = "Play pasted link", tint = palette.textMuted)
                    }
                }
            },
            onSubmit = {
                dismissedSuggestionsFor = state.query.trim()
                store.record(state.query)
                history = store.history()
                keyboard?.hide()
                onSearch(null)
            },
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
        )

        if (showSuggestions) {
            LiquidGlassCard(
                backdrop = backdrop,
                cornerRadius = 18.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 16.dp, top = 8.dp),
            ) {
                Column(
                    modifier = Modifier
                        .heightIn(max = 300.dp)
                        .verticalScroll(rememberScrollState())
                        .padding(8.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    if (historyMatches.isNotEmpty()) {
                        Text(
                            text = "RECENT",
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.textMuted,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        )
                        historyMatches.forEach { tag ->
                            SearchSuggestionRow(title = tag, subtitle = null, historyIcon = true) {
                                submitSuggestion(tag)
                            }
                        }
                    }
                    if (catalogMatches.isNotEmpty()) {
                        Text(
                            text = "TITLES",
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.textMuted,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        )
                        catalogMatches.forEach { item ->
                            SearchSuggestionRow(
                                title = item.title,
                                subtitle = item.year?.takeIf { it.isNotBlank() },
                                historyIcon = false,
                            ) {
                                // Catalog suggestions carry a real MediaItem and
                                // onItemClick is already wired to openDetail, so
                                // tapping a title opens it directly instead of
                                // re-searching its title text.
                                dismissedSuggestionsFor = item.title.trim()
                                keyboard?.hide()
                                store.record(item.title)
                                history = store.history()
                                onItemClick(item)
                            }
                        }
                    }
                    if (state.loading && catalogMatches.isEmpty()) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            CircularProgressIndicator(
                                color = palette.accentVariant,
                                strokeWidth = 2.dp,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "Searching…",
                                style = MaterialTheme.typography.labelMedium,
                                color = palette.textMuted,
                            )
                        }
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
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
            Spacer(modifier = Modifier.weight(1f))
            if (state.items.isNotEmpty()) {
                LiquidGlassChip(
                    label = "Options",
                    selected = !searchListOptions.isDefault,
                    onClick = { listOptionsSheetOpen = true },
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
                    Column(
                        modifier = Modifier.padding(horizontal = 24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(
                            text = when {
                                state.items.isNotEmpty() -> "No titles match the selected list filter."
                                state.query.isBlank() -> "No results in ${state.mode.label}"
                                else -> "No results for \"${state.query}\" in ${state.mode.label}"
                            },
                            style = MaterialTheme.typography.bodyLarge,
                            color = palette.textMuted,
                            textAlign = TextAlign.Center,
                        )
                        if (state.query.isNotBlank()) {
                            // onQueryChange("") is the in-file clear path (same
                            // as the search field's trailing clear icon).
                            LiquidGlassChip(
                                label = "Clear search",
                                selected = false,
                                onClick = { onQueryChange("") },
                                backdrop = backdrop,
                            )
                        }
                    }
                }
            }

            else -> {
                VerticalEdgeFadeBox(modifier = Modifier.fillMaxSize()) {
                    LazyVerticalGrid(
                        state = gridState,
                        columns = GridCells.Fixed(3),
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 16.dp, bottom = 116.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        items(keyedVisibleItems, key = { it.first }, contentType = { "poster" }) { (_, item) ->
                            val isW = watchedIds.contains(item.id) || (item.imdbId != null && watchedIds.contains(item.imdbId))
                            NuvioPosterCard(
                                item = item,
                                onClick = { onItemClick(item) },
                                onLongClick = if (onItemLongClick != null) { { onItemLongClick(item) } } else null,
                                compact = true,
                                isWatched = isW,
                                modifier = Modifier.animateItem(
                                    placementSpec = spring(stiffness = 600f, dampingRatio = 0.9f),
                                    fadeInSpec = tween(220),
                                ),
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

        if (listOptionsSheetOpen) {
            ListOptionsSheet(
                options = searchListOptions,
                onOptionsChange = { searchListOptions = it },
                onDismiss = { listOptionsSheetOpen = false },
                availableSortFields = setOf(
                    ListSortField.ORIGINAL_ORDER,
                    ListSortField.TITLE,
                    ListSortField.YEAR,
                    ListSortField.RATING,
                ),
            )
        }
    }
}

@Composable
private fun SearchSuggestionRow(
    title: String,
    subtitle: String?,
    historyIcon: Boolean,
    onClick: () -> Unit,
) {
    val palette = LocalFluxPalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClickLabel = "Search $title", onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = if (historyIcon) Icons.Rounded.History else Icons.Rounded.Search,
            contentDescription = null,
            tint = palette.textMuted,
            modifier = Modifier.size(18.dp),
        )
        Spacer(modifier = Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            subtitle?.let {
                Text(
                    text = it,
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.textMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
