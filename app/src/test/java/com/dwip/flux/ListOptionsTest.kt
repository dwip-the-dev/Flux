package com.dwip.flux

import com.dwip.flux.ui.ListOptions
import com.dwip.flux.ui.ListOptionsLogic
import com.dwip.flux.ui.ListSortField
import com.dwip.flux.ui.ListSortOrder
import com.dwip.flux.ui.ListWatchedFilter
import com.dwip.flux.ui.ListWatchedState
import com.dwip.flux.ui.parseMediaRating
import com.dwip.flux.ui.parseMediaYear
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ListOptionsTest {

    private data class Item(
        val title: String,
        val year: Int? = null,
        val rating: Float? = null,
        val added: Long? = null,
        val state: ListWatchedState = ListWatchedState.UNWATCHED,
    )

    private val items = listOf(
        Item("beta", year = 2001, rating = 7.0f, added = 30L, state = ListWatchedState.WATCHED),
        Item("Alpha", year = 1999, rating = 9.0f, added = 10L, state = ListWatchedState.IN_PROGRESS),
        Item("gamma", year = null, rating = null, added = null, state = ListWatchedState.UNWATCHED),
        Item("Delta", year = 2010, rating = 8.5f, added = 20L, state = ListWatchedState.WATCHED),
    )

    private fun apply(
        options: ListOptions,
        list: List<Item> = items,
    ): List<String> = ListOptionsLogic.apply(
        items = list,
        options = options,
        title = { it.title },
        year = { it.year },
        rating = { it.rating },
        dateAdded = { it.added },
        watchedState = { it.state },
    ).map { it.title }

    @Test
    fun `default options preserve caller order`() {
        assertEquals(listOf("beta", "Alpha", "gamma", "Delta"), apply(ListOptions()))
        // Order toggle is meaningless for original order.
        assertEquals(
            listOf("beta", "Alpha", "gamma", "Delta"),
            apply(ListOptions(sortOrder = ListSortOrder.DESCENDING)),
        )
    }

    @Test
    fun `title sort is case-insensitive and honours order`() {
        assertEquals(
            listOf("Alpha", "beta", "Delta", "gamma"),
            apply(ListOptions(sortField = ListSortField.TITLE)),
        )
        assertEquals(
            listOf("gamma", "Delta", "beta", "Alpha"),
            apply(ListOptions(sortField = ListSortField.TITLE, sortOrder = ListSortOrder.DESCENDING)),
        )
    }

    @Test
    fun `year rating and date sorts keep missing values last in both orders`() {
        assertEquals(
            listOf("Alpha", "beta", "Delta", "gamma"),
            apply(ListOptions(sortField = ListSortField.YEAR)),
        )
        assertEquals(
            listOf("Delta", "beta", "Alpha", "gamma"),
            apply(ListOptions(sortField = ListSortField.YEAR, sortOrder = ListSortOrder.DESCENDING)),
        )
        assertEquals(
            listOf("beta", "Delta", "Alpha", "gamma"),
            apply(ListOptions(sortField = ListSortField.RATING)),
        )
        assertEquals(
            listOf("Alpha", "Delta", "beta", "gamma"),
            apply(ListOptions(sortField = ListSortField.RATING, sortOrder = ListSortOrder.DESCENDING)),
        )
        assertEquals(
            listOf("Alpha", "Delta", "beta", "gamma"),
            apply(ListOptions(sortField = ListSortField.DATE_ADDED)),
        )
        assertEquals(
            listOf("beta", "Delta", "Alpha", "gamma"),
            apply(ListOptions(sortField = ListSortField.DATE_ADDED, sortOrder = ListSortOrder.DESCENDING)),
        )
    }

    @Test
    fun `watched filters select exactly their state`() {
        assertEquals(
            listOf("beta", "Delta"),
            apply(ListOptions(watchedFilter = ListWatchedFilter.WATCHED)),
        )
        assertEquals(
            listOf("gamma"),
            apply(ListOptions(watchedFilter = ListWatchedFilter.UNWATCHED)),
        )
        assertEquals(
            listOf("Alpha"),
            apply(ListOptions(watchedFilter = ListWatchedFilter.IN_PROGRESS)),
        )
    }

    @Test
    fun `filter and sort compose`() {
        assertEquals(
            listOf("Delta", "beta"),
            apply(
                ListOptions(
                    sortField = ListSortField.YEAR,
                    sortOrder = ListSortOrder.DESCENDING,
                    watchedFilter = ListWatchedFilter.WATCHED,
                ),
            ),
        )
    }

    @Test
    fun `null selector disables its sort field`() {
        val result = ListOptionsLogic.apply(
            items = items,
            options = ListOptions(sortField = ListSortField.YEAR, sortOrder = ListSortOrder.DESCENDING),
            title = { it.title },
            watchedState = { it.state },
        ).map { it.title }
        assertEquals(listOf("beta", "Alpha", "gamma", "Delta"), result)
    }

    @Test
    fun `defaultFor picks original order when available else first available field`() {
        assertEquals(
            ListSortField.ORIGINAL_ORDER,
            ListOptions.defaultFor(setOf(ListSortField.TITLE, ListSortField.ORIGINAL_ORDER)).sortField,
        )
        assertEquals(
            ListSortField.TITLE,
            ListOptions.defaultFor(setOf(ListSortField.YEAR, ListSortField.TITLE)).sortField,
        )
        assertEquals(ListSortField.ORIGINAL_ORDER, ListOptions.defaultFor(emptySet()).sortField)
    }

    @Test
    fun `parseMediaYear extracts the first plausible year`() {
        assertEquals(2024, parseMediaYear("2024"))
        assertEquals(2024, parseMediaYear("2024-2025"))
        assertEquals(1999, parseMediaYear("Released 1999 (US)"))
        assertNull(parseMediaYear("n/a"))
        assertNull(parseMediaYear(null))
        assertNull(parseMediaYear("12345"))
    }

    @Test
    fun `parseMediaRating reads plain fractions and percentages on a 0-10 scale`() {
        assertEquals(8.5f, parseMediaRating("8.5")!!, 0.001f)
        assertEquals(8.5f, parseMediaRating("8.5/10")!!, 0.001f)
        assertEquals(8.5f, parseMediaRating("85%")!!, 0.001f)
        assertEquals(7f, parseMediaRating("7")!!, 0.001f)
        assertNull(parseMediaRating("N/A"))
        assertNull(parseMediaRating("  "))
        assertNull(parseMediaRating(null))
    }
}
