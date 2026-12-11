package com.dwip.flux

import com.dwip.flux.data.CollectionsAndShuffle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Persistent per-series shuffle flag core: pure set algebra over the
 * enabled-series key set. Persistence (Prefs) and VM wiring are the
 * integrator's; these tests pin the state-transition contract.
 */
class CollectionsShuffleFlagTest {

    @Test
    fun `shuffle is disabled by default for every series`() {
        assertFalse(CollectionsAndShuffle.isShuffleEnabled(emptySet(), "dune"))
        assertFalse(CollectionsAndShuffle.isShuffleEnabled(setOf("toy story"), "dune"))
    }

    @Test
    fun `toggle enables then disables without touching other series`() {
        val enabled = CollectionsAndShuffle.toggleShuffle(setOf("toy story"), "dune")
        assertEquals(setOf("toy story", "dune"), enabled)
        assertTrue(CollectionsAndShuffle.isShuffleEnabled(enabled, "dune"))
        assertTrue(CollectionsAndShuffle.isShuffleEnabled(enabled, "toy story"))

        val disabled = CollectionsAndShuffle.toggleShuffle(enabled, "dune")
        assertEquals(setOf("toy story"), disabled)
        assertFalse(CollectionsAndShuffle.isShuffleEnabled(disabled, "dune"))
    }

    @Test
    fun `toggle and withShuffleEnabled do not mutate the input set`() {
        val original = setOf("dune")
        val toggled = CollectionsAndShuffle.toggleShuffle(original, "inception")
        assertEquals(setOf("dune"), original)
        assertEquals(setOf("dune", "inception"), toggled)

        val removed = CollectionsAndShuffle.withShuffleEnabled(toggled, "dune", enabled = false)
        assertEquals(setOf("dune", "inception"), toggled)
        assertEquals(setOf("inception"), removed)
    }

    @Test
    fun `withShuffleEnabled is idempotent in both directions`() {
        assertEquals(
            setOf("dune"),
            CollectionsAndShuffle.withShuffleEnabled(setOf("dune"), "dune", enabled = true),
        )
        assertEquals(
            emptySet<String>(),
            CollectionsAndShuffle.withShuffleEnabled(emptySet(), "dune", enabled = false),
        )
        assertEquals(
            setOf("dune"),
            CollectionsAndShuffle.withShuffleEnabled(emptySet(), "dune", enabled = true),
        )
    }

    @Test
    fun `series keys are trimmed and blank keys never enable shuffle`() {
        assertTrue(CollectionsAndShuffle.isShuffleEnabled(setOf("dune"), "  dune\t"))
        assertEquals(
            setOf("dune"),
            CollectionsAndShuffle.toggleShuffle(emptySet(), "  dune  "),
        )
        assertFalse(CollectionsAndShuffle.isShuffleEnabled(setOf(""), ""))
        assertFalse(CollectionsAndShuffle.isShuffleEnabled(setOf("dune"), "   "))
        // Toggling a blank key is a no-op, not an enable.
        assertEquals(setOf("dune"), CollectionsAndShuffle.toggleShuffle(setOf("dune"), "  "))
        assertEquals(
            setOf("dune"),
            CollectionsAndShuffle.withShuffleEnabled(setOf("dune"), "", enabled = true),
        )
    }
}
