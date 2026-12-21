package com.dwip.flux

import com.dwip.flux.ui.GestureZonePolicy
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Guards the volume/brightness gesture zones: the outer thirds of the
 * player surface belong to those gestures, so ordinary center-screen drags
 * (and near-center touches) can never accidentally change volume or
 * brightness. The middle third is explicitly inert.
 */
class GestureZonePolicyTest {

    private fun zoneAt(fraction: Float) =
        GestureZonePolicy.zoneFor(fraction * 1000f, 1000f)

    @Test
    fun `outer thirds are brightness (left) and volume (right)`() {
        assertEquals(GestureZonePolicy.Zone.BRIGHTNESS, zoneAt(0f))
        assertEquals(GestureZonePolicy.Zone.BRIGHTNESS, zoneAt(0.32f))
        assertEquals(GestureZonePolicy.Zone.VOLUME, zoneAt(0.67f))
        assertEquals(GestureZonePolicy.Zone.VOLUME, zoneAt(1f))
    }

    @Test
    fun `middle third is inert`() {
        assertEquals(GestureZonePolicy.Zone.NONE, zoneAt(0.34f))
        assertEquals(GestureZonePolicy.Zone.NONE, zoneAt(0.5f))
        assertEquals(GestureZonePolicy.Zone.NONE, zoneAt(0.66f))
    }

    @Test
    fun `degenerate widths are inert`() {
        assertEquals(GestureZonePolicy.Zone.NONE, GestureZonePolicy.zoneFor(10f, 0f))
        assertEquals(GestureZonePolicy.Zone.NONE, GestureZonePolicy.zoneFor(10f, -100f))
    }
}
