package com.dwip.flux.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.dwip.flux.data.FluxThemePreset

@Immutable
data class FluxPalette(
    val accent: Color = Color.White,
    val accentVariant: Color = Color(0xFFE5E5EA),
    val accentGradient: List<Color> = listOf(Color.White, Color(0xFFB8BCC8)),
    val onAccent: Color = Color(0xFF050507),
    val background: Color = Color(0xFF000000),
    val surface: Color = Color(0xFF0A0A0D),
    val surfaceElevated: Color = Color(0xFF141418),
    val surfaceCard: Color = Color(0xFF1C1C22),
    val glassFill: Color = Color(0x14FFFFFF),
    val glassFillStrong: Color = Color(0x22FFFFFF),
    val textPrimary: Color = Color(0xFFFFFFFF),
    val textMuted: Color = Color(0xFFA2A5B1),
    val border: Color = Color(0x2EFFFFFF),
    val starGold: Color = Color(0xFFF5C518),
)

object FluxPalettes {
    val LiquidObsidian = FluxPalette()

    fun forPreset(@Suppress("UNUSED_PARAMETER") preset: FluxThemePreset): FluxPalette = LiquidObsidian
}

val LocalFluxPalette = staticCompositionLocalOf { FluxPalettes.LiquidObsidian }

private val FluxTypography = Typography(
    displaySmall = TextStyle(fontSize = 31.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.7).sp),
    headlineMedium = TextStyle(fontSize = 25.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.5).sp),
    headlineSmall = TextStyle(fontSize = 21.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.3).sp),
    titleLarge = TextStyle(fontSize = 18.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.25).sp),
    titleMedium = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.15).sp),
    bodyLarge = TextStyle(fontSize = 15.sp, lineHeight = 22.sp),
    bodyMedium = TextStyle(fontSize = 13.5.sp, lineHeight = 20.sp),
    bodySmall = TextStyle(fontSize = 12.sp, lineHeight = 16.sp),
    labelLarge = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.sp),
    labelSmall = TextStyle(fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.2.sp),
)

@Composable
fun FluxTheme(
    preset: FluxThemePreset = FluxThemePreset.ARCTIC_BLUE,
    content: @Composable () -> Unit,
) {
    val palette = FluxPalettes.forPreset(preset)
    val scheme = darkColorScheme(
        primary = palette.accent,
        onPrimary = palette.onAccent,
        secondary = palette.accentVariant,
        background = palette.background,
        onBackground = palette.textPrimary,
        surface = palette.surface,
        onSurface = palette.textPrimary,
        surfaceVariant = palette.surfaceElevated,
        onSurfaceVariant = palette.textMuted,
        outline = palette.border,
    )
    CompositionLocalProvider(LocalFluxPalette provides palette) {
        MaterialTheme(
            colorScheme = scheme,
            typography = FluxTypography,
            content = content,
        )
    }
}
