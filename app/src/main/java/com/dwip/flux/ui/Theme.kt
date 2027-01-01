package com.dwip.flux.ui

import com.dwip.flux.data.AppearanceConfig
import com.dwip.flux.data.GlassStyle
import android.provider.Settings
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.sp
import com.dwip.flux.data.FluxThemePreset

/**
 * LiquidObsidian palette tokens.
 *
 * Neutral ramp (eye-candy retune, values from the research playbook): lifted
 * off pure black with a faint cool hue (OKLCH ~285, same family as before) —
 * background #07070A -> surface #0B0B10 -> surfaceElevated #13131A ->
 * surfaceCard #1B1B24, monotonically increasing in luminance so the steps
 * stay ordered on OLED-style near-black (the border/glass tokens, unchanged,
 * carry the finer separation). textPrimary softens #FFFFFF -> #F4F4F6;
 * textMuted, starGold, glassFill/glassFillStrong and border are unchanged.
 *
 * Semantic tokens (canonical choices for the integrator's call-site sweep —
 * new fields only, no existing site is rewired by this change):
 *  - [success] is canonical and deliberately keeps the brighter mint
 *    #6EE7B7 already used as a literal across the app (container #1F4D36,
 *    the badge container those sites pair it with), so sweeping those sites
 *    to the token is zero-churn. [successDeep] preserves the playbook's
 *    computed deeper green #53BE70 (container #12351F) for new wiring where
 *    the mint is too bright.
 *  - [warning] #E7B643 / [warningContainer] #3A2E10, [error] #FA6863 /
 *    [errorContainer] #3D1714 and [info] #7CE7FF are new tokens for new
 *    wiring only; [info] sites today use it as a tint on background/card,
 *    so it has no container token yet. [danger]/[dangerContainer] alias
 *    [error]/[errorContainer].
 */
@Immutable
data class FluxPalette(
    val accent: Color = Color.White,
    val accentVariant: Color = Color(0xFFE5E5EA),
    val accentGradient: List<Color> = listOf(Color.White, Color(0xFFB8BCC8)),
    val onAccent: Color = Color(0xFF050507),
    val background: Color = Color(0xFF07070A),
    val surface: Color = Color(0xFF0B0B10),
    val surfaceElevated: Color = Color(0xFF13131A),
    val surfaceCard: Color = Color(0xFF1B1B24),
    val glassFill: Color = Color(0x14FFFFFF),
    val glassFillStrong: Color = Color(0x22FFFFFF),
    val textPrimary: Color = Color(0xFFF4F4F6),
    val textMuted: Color = Color(0xFFA2A5B1),
    val border: Color = Color(0x2EFFFFFF),
    val starGold: Color = Color(0xFFF5C518),
    val success: Color = Color(0xFF6EE7B7),
    val successContainer: Color = Color(0xFF1F4D36),
    val successDeep: Color = Color(0xFF53BE70),
    val successDeepContainer: Color = Color(0xFF12351F),
    val warning: Color = Color(0xFFE7B643),
    val warningContainer: Color = Color(0xFF3A2E10),
    val error: Color = Color(0xFFFA6863),
    val errorContainer: Color = Color(0xFF3D1714),
    val info: Color = Color(0xFF7CE7FF),
) {
    /** Alias of [error] for call sites that read better as "danger". */
    val danger: Color get() = error

    /** Alias of [errorContainer] for call sites that read better as "danger". */
    val dangerContainer: Color get() = errorContainer
}

object FluxPalettes {
    val LiquidObsidian = FluxPalette()

    fun forPreset(@Suppress("UNUSED_PARAMETER") preset: FluxThemePreset): FluxPalette = LiquidObsidian
}

val LocalFluxPalette = staticCompositionLocalOf { FluxPalettes.LiquidObsidian }

internal val FluxTypography = Typography(
    displaySmall = TextStyle(fontSize = 31.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.7).sp),
    headlineLarge = TextStyle(fontSize = 30.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.5).sp),
    headlineMedium = TextStyle(fontSize = 25.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.5).sp),
    headlineSmall = TextStyle(fontSize = 21.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.3).sp),
    titleLarge = TextStyle(fontSize = 18.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.25).sp),
    titleMedium = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.15).sp),
    titleSmall = TextStyle(fontSize = 13.5.sp, lineHeight = 18.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.1).sp),
    bodyLarge = TextStyle(fontSize = 15.sp, lineHeight = 22.sp),
    bodyMedium = TextStyle(fontSize = 13.5.sp, lineHeight = 20.sp),
    bodySmall = TextStyle(fontSize = 12.sp, lineHeight = 16.sp),
    labelLarge = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.sp),
    labelMedium = TextStyle(fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.15.sp),
    labelSmall = TextStyle(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.2.sp),
)

/**
 * Extra text styles with no Material3 [Typography] slot, exposed separately
 * for call sites to adopt directly. [labelTimer] mirrors labelMedium's
 * 12.5sp SemiBold metrics (so player-timer sites can swap it in with no
 * size/weight jump) and adds tabular numbers + zero tracking so mm:ss
 * readouts don't jitter as digits change width.
 */
object FluxTextStyles {
    /** Tabular-nums label for player timers / counters. */
    val labelTimer = TextStyle(
        fontSize = 12.5.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = 0.sp,
        fontFeatureSettings = "tnum",
    )
}

/**
 * Central motion tokens. Values preserve the pre-token feel where a literal
 * already existed: [pageSpec] is exactly the spring MainActivity's root
 * AnimatedContent used (dampingRatio 0.86 / stiffness 360), [pressSpec] is
 * the card-press spring in Components.kt (0.65 / 480), and [heroSpec] is
 * HomeScreen's hero crossfade tween (820 ms). Adopted so far: MainActivity
 * root layer + tab crossfade. Other screens still carry literals (sheets in
 * DetailScreen, player overlays, glass physics springs) — they adopt these
 * tokens in a follow-up; physics-specific springs stay local by design.
 */
object FluxMotion {
    /** Root page transitions (emphasized easing). */
    const val PAGE_MS = 320

    /** Bottom-sheet enter/exit. */
    const val SHEET_MS = 280

    /** Canonical short fade-in (root layers, tab crossfade). */
    const val FADE_IN_MS = 180

    /** Canonical short fade-out (slightly longer tail than fade-in). */
    const val FADE_OUT_MS = 220

    /** Hero artwork crossfade. */
    const val HERO_MS = 820

    /** Material emphasized deceleration (fast start, long settle). */
    val emphasizedEasing: Easing = CubicBezierEasing(0.2f, 0f, 0f, 1f)

    /** Root layer slide spring — preserves the pre-token 0.86/360 feel. */
    val pageSpec: FiniteAnimationSpec<IntOffset> =
        spring<IntOffset>(dampingRatio = 0.86f, stiffness = 360f)

    /** Emphasized page tween for non-spring page motion. */
    val pageTweenSpec: FiniteAnimationSpec<Float> =
        tween(durationMillis = PAGE_MS, easing = emphasizedEasing)

    /** Sheet enter/exit tween. */
    val sheetSpec: FiniteAnimationSpec<Float> =
        tween(durationMillis = SHEET_MS, easing = FastOutSlowInEasing)

    /** Canonical short fade-in. */
    val fadeInSpec: FiniteAnimationSpec<Float> =
        tween(durationMillis = FADE_IN_MS, easing = FastOutSlowInEasing)

    /** Canonical short fade-out. */
    val fadeOutSpec: FiniteAnimationSpec<Float> =
        tween(durationMillis = FADE_OUT_MS, easing = FastOutSlowInEasing)

    /** Hero crossfade tween — preserves HomeScreen's 820 ms literal. */
    val heroSpec: FiniteAnimationSpec<Float> =
        tween(durationMillis = HERO_MS, easing = FastOutSlowInEasing)

    /** Press scale spring — preserves Components' card-press 0.65/480. */
    val pressSpec: FiniteAnimationSpec<Float> =
        spring<Float>(dampingRatio = 0.65f, stiffness = 480f)

    /**
     * True when the system animator duration scale is 0 (developer-options /
     * accessibility "remove animations"): press/scale motion should fall back
     * to alpha-only with the scale target fixed at 1f. Read once per context
     * (remembered), so toggling the setting while the app is alive takes
     * effect on activity recreation — matching platform behaviour elsewhere.
     * The [pageSpec]/[pressSpec] vals above stay context-free (existing call
     * sites outside ui/glass consume them directly); consumers with their own
     * scale reads gate those reads on this instead.
     */
    @Composable
    fun rememberReducedMotion(): Boolean {
        val context = LocalContext.current
        return remember(context) {
            try {
                Settings.Global.getFloat(
                    context.contentResolver,
                    Settings.Global.ANIMATOR_DURATION_SCALE,
                    1f,
                ) == 0f
            } catch (e: Settings.SettingNotFoundException) {
                false
            }
        }
    }
}

/** Effective appearance (glass style + parameters) available to every composable. */
val LocalAppearance = staticCompositionLocalOf { AppearanceConfig() }

/**
 * Effective glass style after device capability fallbacks (see
 * GlassPreferences.effectiveStyle) — what the UI should actually render.
 */
val LocalEffectiveGlassStyle = staticCompositionLocalOf { GlassStyle.LIQUID_GLASS }

@Composable
fun FluxTheme(
    preset: FluxThemePreset = FluxThemePreset.ARCTIC_BLUE,
    appearance: AppearanceConfig = AppearanceConfig(),
    effectiveGlassStyle: GlassStyle = GlassStyle.LIQUID_GLASS,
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
    CompositionLocalProvider(
        LocalFluxPalette provides palette,
        LocalAppearance provides appearance,
        LocalEffectiveGlassStyle provides effectiveGlassStyle,
    ) {
        MaterialTheme(
            colorScheme = scheme,
            typography = FluxTypography,
            content = content,
        )
    }
}
