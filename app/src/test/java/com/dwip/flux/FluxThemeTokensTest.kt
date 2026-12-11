package com.dwip.flux

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.dwip.flux.ui.FluxPalette
import com.dwip.flux.ui.FluxPalettes
import com.dwip.flux.ui.FluxTextStyles
import com.dwip.flux.ui.FluxTypography
import kotlin.math.pow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Guards the eye-candy token retune in ui/Theme.kt: neutral ramp values,
 * semantic tokens (and their canonical-vs-computed success split), the
 * previously-missing Material3 typography slots, and the tabular-nums
 * timer label. Existing typography styles are spot-checked unchanged.
 */
class FluxThemeTokensTest {

    private val palette = FluxPalettes.LiquidObsidian

    @Test
    fun neutralRampUsesPlaybookValues() {
        assertEquals(Color(0xFF07070A), palette.background)
        assertEquals(Color(0xFF0B0B10), palette.surface)
        assertEquals(Color(0xFF13131A), palette.surfaceElevated)
        assertEquals(Color(0xFF1B1B24), palette.surfaceCard)
        assertEquals(Color(0xFFF4F4F6), palette.textPrimary)
        // Unchanged by the retune.
        assertEquals(Color(0xFFA2A5B1), palette.textMuted)
        assertEquals(Color(0xFFF5C518), palette.starGold)
        assertEquals(Color(0x14FFFFFF), palette.glassFill)
        assertEquals(Color(0x22FFFFFF), palette.glassFillStrong)
        assertEquals(Color(0x2EFFFFFF), palette.border)
    }

    @Test
    fun neutralRampStepsStayOrderedAndReadable() {
        val bg = luminance(palette.background)
        val surface = luminance(palette.surface)
        val elevated = luminance(palette.surfaceElevated)
        val card = luminance(palette.surfaceCard)
        assertTrue(bg < surface && surface < elevated && elevated < card)
        // Body text on the lightest step must stay comfortably readable.
        assertTrue(contrast(palette.textPrimary, palette.surfaceCard) > 15.0)
        assertTrue(contrast(palette.textMuted, palette.surfaceCard) > 4.5)
    }

    @Test
    fun semanticTokensMatchCanonicalChoices() {
        // Canonical success keeps the existing mint literal (zero-churn sweep);
        // the computed deeper green is preserved as successDeep.
        assertEquals(Color(0xFF6EE7B7), palette.success)
        assertEquals(Color(0xFF1F4D36), palette.successContainer)
        assertEquals(Color(0xFF53BE70), palette.successDeep)
        assertEquals(Color(0xFF12351F), palette.successDeepContainer)

        assertEquals(Color(0xFFE7B643), palette.warning)
        assertEquals(Color(0xFF3A2E10), palette.warningContainer)

        assertEquals(Color(0xFFFA6863), palette.error)
        assertEquals(Color(0xFF3D1714), palette.errorContainer)
        assertEquals(palette.error, palette.danger)
        assertEquals(palette.errorContainer, palette.dangerContainer)

        assertEquals(Color(0xFF7CE7FF), palette.info)
    }

    @Test
    fun semanticForegroundsReadOnTheirContainers() {
        assertTrue(contrast(palette.success, palette.successContainer) > 4.5)
        assertTrue(contrast(palette.successDeep, palette.successDeepContainer) > 4.5)
        assertTrue(contrast(palette.warning, palette.warningContainer) > 4.5)
        assertTrue(contrast(palette.error, palette.errorContainer) > 4.5)
        assertTrue(contrast(palette.info, palette.background) > 4.5)
    }

    @Test
    fun defaultConstructionStillWorksAfterAddingFields() {
        // FluxPalettes.LiquidObsidian is the only FluxPalette() construction
        // site; new fields must keep a no-arg default.
        assertEquals(FluxPalette(), FluxPalettes.forPreset(com.dwip.flux.data.FluxThemePreset.ARCTIC_BLUE))
        assertEquals(palette.warning, palette.copy().warning)
    }

    @Test
    fun previouslyMissingTypographySlotsAreDefined() {
        val titleSmall = FluxTypography.titleSmall
        assertEquals(13.5.sp, titleSmall.fontSize)
        assertEquals(18.sp, titleSmall.lineHeight)
        assertEquals(FontWeight.SemiBold, titleSmall.fontWeight)
        assertEquals((-0.1).sp, titleSmall.letterSpacing)

        val labelMedium = FluxTypography.labelMedium
        assertEquals(11.5.sp, labelMedium.fontSize)
        assertEquals(FontWeight.SemiBold, labelMedium.fontWeight)
        assertEquals(0.15.sp, labelMedium.letterSpacing)

        val headlineLarge = FluxTypography.headlineLarge
        assertEquals(30.sp, headlineLarge.fontSize)
        assertEquals(FontWeight.Bold, headlineLarge.fontWeight)
        assertEquals((-0.5).sp, headlineLarge.letterSpacing)
    }

    @Test
    fun existingTypographyStylesAreUnchanged() {
        assertEquals(31.sp, FluxTypography.displaySmall.fontSize)
        assertEquals(FontWeight.Bold, FluxTypography.displaySmall.fontWeight)
        assertEquals((-0.7).sp, FluxTypography.displaySmall.letterSpacing)
        assertEquals(25.sp, FluxTypography.headlineMedium.fontSize)
        assertEquals(15.sp, FluxTypography.titleMedium.fontSize)
        assertEquals(13.5.sp, FluxTypography.bodyMedium.fontSize)
        assertEquals(20.sp, FluxTypography.bodyMedium.lineHeight)
        assertEquals(13.sp, FluxTypography.labelLarge.fontSize)
        assertEquals(10.5.sp, FluxTypography.labelSmall.fontSize)
        assertEquals(0.2.sp, FluxTypography.labelSmall.letterSpacing)
    }

    @Test
    fun labelTimerUsesTabularNumsWithoutTracking() {
        val style = FluxTextStyles.labelTimer
        assertEquals("tnum", style.fontFeatureSettings)
        assertEquals(0.sp, style.letterSpacing)
        // Mirrors labelMedium metrics so timer sites swap with no size jump.
        assertEquals(FluxTypography.labelMedium.fontSize, style.fontSize)
        assertEquals(FluxTypography.labelMedium.fontWeight, style.fontWeight)
    }

    private fun luminance(color: Color): Double {
        fun channel(c: Float): Double =
            if (c <= 0.04045f) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
        return 0.2126 * channel(color.red) + 0.7152 * channel(color.green) + 0.0722 * channel(color.blue)
    }

    private fun contrast(a: Color, b: Color): Double {
        val la = luminance(a)
        val lb = luminance(b)
        val hi = maxOf(la, lb)
        val lo = minOf(la, lb)
        return (hi + 0.05) / (lo + 0.05)
    }
}
