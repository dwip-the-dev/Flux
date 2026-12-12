package com.dwip.flux

import com.dwip.flux.data.ProfileKeyPolicy
import com.dwip.flux.data.SearchHistoryLogic
import com.dwip.flux.data.SearchHistoryStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchHistoryStoreTest {

    @Test
    fun `updated prepends new query MRU order`() {
        var current = SearchHistoryLogic.updated(emptyList(), "Dune")
        current = SearchHistoryLogic.updated(current, "Inception")
        current = SearchHistoryLogic.updated(current, "Interstellar")
        assertEquals(listOf("Interstellar", "Inception", "Dune"), current)
    }

    @Test
    fun `updated dedupes case-insensitively keeping newest casing at front`() {
        val current = listOf("Inception", "Dune", "inception")
        val result = SearchHistoryLogic.updated(current, "INCEPTION")
        assertEquals(listOf("INCEPTION", "Dune"), result)
    }

    @Test
    fun `updated moves existing entry to front on re-search`() {
        val current = listOf("A", "B", "C")
        val result = SearchHistoryLogic.updated(current, "C")
        assertEquals(listOf("C", "A", "B"), result)
    }

    @Test
    fun `updated caps at 20`() {
        var current = emptyList<String>()
        for (i in 1..25) {
            current = SearchHistoryLogic.updated(current, "query$i")
        }
        assertEquals(20, current.size)
        assertEquals("query25", current.first())
        assertEquals("query6", current.last())
    }

    @Test
    fun `updated trims query`() {
        val result = SearchHistoryLogic.updated(emptyList(), "  Dune  ")
        assertEquals(listOf("Dune"), result)
    }

    @Test
    fun `updated ignores blank and whitespace queries`() {
        val current = listOf("Dune", "Inception")
        assertEquals(current, SearchHistoryLogic.updated(current, ""))
        assertEquals(current, SearchHistoryLogic.updated(current, "   "))
        assertEquals(current, SearchHistoryLogic.updated(current, "\t\n"))
    }

    @Test
    fun `serialize deserialize round-trip`() {
        val list = listOf("Dune", "Inception", "Solo Leveling")
        assertEquals(list, SearchHistoryLogic.deserialize(SearchHistoryLogic.serialize(list)))
        assertEquals(emptyList<String>(), SearchHistoryLogic.deserialize(SearchHistoryLogic.serialize(emptyList())))
    }

    @Test
    fun `deserialize malformed and blank returns empty`() {
        assertEquals(emptyList<String>(), SearchHistoryLogic.deserialize(null))
        assertEquals(emptyList<String>(), SearchHistoryLogic.deserialize(""))
        assertEquals(emptyList<String>(), SearchHistoryLogic.deserialize("   "))
        assertEquals(emptyList<String>(), SearchHistoryLogic.deserialize("not json"))
        assertEquals(emptyList<String>(), SearchHistoryLogic.deserialize("""{"a":1}"""))
        assertEquals(emptyList<String>(), SearchHistoryLogic.deserialize("[unclosed"))
    }

    @Test
    fun `deserialize skips blank entries`() {
        val raw = """["Dune", "   ", "", "Inception", "  "]"""
        assertEquals(listOf("Dune", "Inception"), SearchHistoryLogic.deserialize(raw))
    }

    @Test
    fun `deserialize trims entries`() {
        val raw = """["  Dune  ", " Inception"]"""
        assertEquals(listOf("Dune", "Inception"), SearchHistoryLogic.deserialize(raw))
    }

    @Test
    fun `history key is profile-scoped with legacy main key preserved`() {
        assertEquals(
            SearchHistoryStore.KEY,
            ProfileKeyPolicy.scopedKey("main", SearchHistoryStore.KEY),
        )
        assertEquals(
            SearchHistoryStore.KEY,
            ProfileKeyPolicy.scopedKey(null, SearchHistoryStore.KEY),
        )
        assertEquals(
            "p_kids_${SearchHistoryStore.KEY}",
            ProfileKeyPolicy.scopedKey("kids", SearchHistoryStore.KEY),
        )
    }

    @Test
    fun `updated with custom maxSize`() {
        val current = listOf("A", "B", "C")
        assertEquals(listOf("D", "A", "B"), SearchHistoryLogic.updated(current, "D", maxSize = 3))
        assertTrue(SearchHistoryLogic.updated(current, "D", maxSize = 0).isEmpty())
    }
}
