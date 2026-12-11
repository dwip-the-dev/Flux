package com.dwip.flux

import com.dwip.flux.data.SearchHistoryLogic
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Bounds/corruption hardening for [SearchHistoryLogic]: persisted data
 * that violates the MRU invariants (oversized, duplicated, JSON nulls)
 * is normalised on read, and [SearchHistoryLogic.updated] no longer
 * perpetuates a dirty current list.
 */
class SearchHistoryBoundsTest {

    @Test
    fun `deserialize caps at MAX_SIZE keeping the most recent prefix`() {
        val stored = SearchHistoryLogic.serialize((1..25).map { "q$it" })
        val restored = SearchHistoryLogic.deserialize(stored)
        assertEquals(SearchHistoryLogic.MAX_SIZE, restored.size)
        assertEquals("q1", restored.first())
        assertEquals("q20", restored.last())
    }

    @Test
    fun `deserialize dedupes case-insensitively keeping first occurrence`() {
        val restored = SearchHistoryLogic.deserialize("""["Dune","dune","DUNE","Inception","inception"]""")
        assertEquals(listOf("Dune", "Inception"), restored)
    }

    @Test
    fun `deserialize drops JSON null entries`() {
        val restored = SearchHistoryLogic.deserialize("""["Dune",null,"Inception"]""")
        assertEquals(listOf("Dune", "Inception"), restored)
    }

    @Test
    fun `updated cleans blanks and duplicates from the current list`() {
        val result = SearchHistoryLogic.updated(
            listOf("Dune", "", "  ", "dune", "Inception"),
            "Tenet",
        )
        assertEquals(listOf("Tenet", "Dune", "Inception"), result)
    }

    @Test
    fun `updated still caps and returns current untouched for blank query`() {
        val current = listOf("Dune", "dune") // dirty input is preserved verbatim on a blank update
        assertEquals(current, SearchHistoryLogic.updated(current, "   "))

        var many = emptyList<String>()
        repeat(30) { many = SearchHistoryLogic.updated(many, "q$it") }
        assertEquals(20, many.size)
        assertEquals("q29", many.first())
    }
}
