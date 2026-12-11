package com.dwip.flux.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.dwip.flux.ui.glass.LiquidGlassChip
import java.util.Locale

/** Sortable fields for [ListOptionsSheet]; DATE_ADDED only where the caller has timestamps. */
enum class ListSortField(val label: String) {
    ORIGINAL_ORDER("Original order"),
    TITLE("Title"),
    YEAR("Year"),
    RATING("Rating"),
    DATE_ADDED("Date added"),
}

enum class ListSortOrder(val label: String) {
    ASCENDING("Ascending"),
    DESCENDING("Descending"),
}

enum class ListWatchedFilter(val label: String) {
    ALL("All"),
    WATCHED("Watched"),
    UNWATCHED("Unwatched"),
    IN_PROGRESS("In progress"),
}

/** Caller-supplied watched state per item; keeps the sheet/logic free of any store. */
enum class ListWatchedState { WATCHED, UNWATCHED, IN_PROGRESS }

/**
 * Sort + watched-filter choice for a list. The default (original order, no
 * filter) is a no-op so adopters keep their existing ordering until the user
 * picks something in the sheet.
 */
data class ListOptions(
    val sortField: ListSortField = ListSortField.ORIGINAL_ORDER,
    val sortOrder: ListSortOrder = ListSortOrder.ASCENDING,
    val watchedFilter: ListWatchedFilter = ListWatchedFilter.ALL,
) {
    val isDefault: Boolean
        get() = sortField == ListSortField.ORIGINAL_ORDER && watchedFilter == ListWatchedFilter.ALL

    companion object {
        /** Default options restricted to [available]: original order when offered, else the first field. */
        fun defaultFor(available: Set<ListSortField>): ListOptions {
            val field = when {
                ListSortField.ORIGINAL_ORDER in available -> ListSortField.ORIGINAL_ORDER
                available.isNotEmpty() -> ListSortField.entries.first { it in available }
                else -> ListSortField.ORIGINAL_ORDER
            }
            return ListOptions(sortField = field)
        }
    }
}

/** Pure sort/filter logic behind [ListOptionsSheet]; selectors stay with the caller. */
object ListOptionsLogic {

    /**
     * Filters by [ListOptions.watchedFilter], then sorts. A null selector
     * disables its field (list keeps caller order for that field). Missing
     * year/rating/date values always sort last in both orders; remaining
     * ties fall back to title (ascending) and then input order (stable sort).
     */
    fun <T> apply(
        items: List<T>,
        options: ListOptions,
        title: (T) -> String,
        year: ((T) -> Int?)? = null,
        rating: ((T) -> Float?)? = null,
        dateAdded: ((T) -> Long?)? = null,
        watchedState: (T) -> ListWatchedState,
    ): List<T> {
        val filtered = when (options.watchedFilter) {
            ListWatchedFilter.ALL -> items
            ListWatchedFilter.WATCHED -> items.filter { watchedState(it) == ListWatchedState.WATCHED }
            ListWatchedFilter.UNWATCHED -> items.filter { watchedState(it) == ListWatchedState.UNWATCHED }
            ListWatchedFilter.IN_PROGRESS -> items.filter { watchedState(it) == ListWatchedState.IN_PROGRESS }
        }
        val byTitleAsc = titleComparator(ListSortOrder.ASCENDING, title)
        return when (options.sortField) {
            ListSortField.ORIGINAL_ORDER -> filtered
            ListSortField.TITLE -> filtered.sortedWith(titleComparator(options.sortOrder, title))
            ListSortField.YEAR ->
                if (year == null) filtered else filtered.sortedWith(nullsLastComparator(options.sortOrder, year).thenBy { title(it).lowercase(Locale.ROOT) })
            ListSortField.RATING ->
                if (rating == null) filtered else filtered.sortedWith(nullsLastComparator(options.sortOrder, rating).thenBy { title(it).lowercase(Locale.ROOT) })
            ListSortField.DATE_ADDED ->
                if (dateAdded == null) filtered else filtered.sortedWith(nullsLastComparator(options.sortOrder, dateAdded).thenBy { title(it).lowercase(Locale.ROOT) })
        }
    }

    private fun <T> titleComparator(order: ListSortOrder, title: (T) -> String): Comparator<T> =
        Comparator { a, b ->
            val c = title(a).lowercase(Locale.ROOT).compareTo(title(b).lowercase(Locale.ROOT))
            if (order == ListSortOrder.ASCENDING) c else -c
        }

    private fun <T, K : Comparable<K>> nullsLastComparator(order: ListSortOrder, key: (T) -> K?): Comparator<T> =
        Comparator { a, b ->
            val ka = key(a)
            val kb = key(b)
            when {
                ka == null && kb == null -> 0
                ka == null -> 1
                kb == null -> -1
                else -> if (order == ListSortOrder.ASCENDING) ka.compareTo(kb) else kb.compareTo(ka)
            }
        }
}

private val MEDIA_YEAR_REGEX = Regex("(?<![0-9])((?:19|20)\\d{2})(?![0-9])")
private val MEDIA_RATING_REGEX = Regex("\\d+(?:[.,]\\d+)?")

/** First plausible release year in [text] (e.g. "2024", "2024–2025"), or null. */
fun parseMediaYear(text: String?): Int? =
    text?.let { MEDIA_YEAR_REGEX.find(it)?.groupValues?.get(1)?.toIntOrNull() }

/**
 * First number in [text] read as a 0–10 rating: "8.5", "8.5/10" -> 8.5;
 * percentage-style values in (10, 100] are scaled down ("85%" -> 8.5).
 */
fun parseMediaRating(text: String?): Float? {
    val raw = text?.trim()?.takeIf { it.isNotBlank() } ?: return null
    val value = MEDIA_RATING_REGEX.find(raw)?.value?.replace(',', '.')?.toFloatOrNull() ?: return null
    return if (value > 10f && value <= 100f) value / 10f else value
}

/**
 * Reusable bottom sheet for sort order + watched filter over a generic list.
 * Changes apply immediately via [onOptionsChange]; [availableSortFields]
 * hides fields the caller has no data for.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Suppress("DEPRECATION") // rememberModalBottomSheetState: replacement API needs a behavior-verified migration
@Composable
fun ListOptionsSheet(
    options: ListOptions,
    onOptionsChange: (ListOptions) -> Unit,
    onDismiss: () -> Unit,
    availableSortFields: Set<ListSortField> = ListSortField.entries.toSet(),
    modifier: Modifier = Modifier,
) {
    val palette = LocalFluxPalette.current
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = Color(0xFF14151B),
        contentColor = Color.White,
        modifier = modifier,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text("List options", style = MaterialTheme.typography.titleLarge, color = Color.White, fontWeight = FontWeight.Bold)
                TextButton(onClick = { onOptionsChange(ListOptions.defaultFor(availableSortFields)) }) {
                    Text("Reset", color = palette.textMuted)
                }
            }

            ListOptionsSection("Sort by") {
                ListSortField.entries.filter { it in availableSortFields }.forEach { field ->
                    LiquidGlassChip(
                        label = field.label,
                        selected = options.sortField == field,
                        onClick = { onOptionsChange(options.copy(sortField = field)) },
                    )
                }
            }

            ListOptionsSection("Order") {
                ListSortOrder.entries.forEach { order ->
                    LiquidGlassChip(
                        label = order.label,
                        selected = options.sortOrder == order,
                        onClick = { onOptionsChange(options.copy(sortOrder = order)) },
                    )
                }
            }

            ListOptionsSection("Watched") {
                ListWatchedFilter.entries.forEach { filter ->
                    LiquidGlassChip(
                        label = filter.label,
                        selected = options.watchedFilter == filter,
                        onClick = { onOptionsChange(options.copy(watchedFilter = filter)) },
                    )
                }
            }

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = onDismiss) {
                    Text("Done", color = Color.White, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ListOptionsSection(
    title: String,
    content: @Composable () -> Unit,
) {
    val palette = LocalFluxPalette.current
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, style = MaterialTheme.typography.labelLarge, color = palette.textMuted, fontWeight = FontWeight.SemiBold)
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            content()
        }
    }
}
