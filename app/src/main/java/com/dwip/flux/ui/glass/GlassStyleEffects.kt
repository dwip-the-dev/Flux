package com.dwip.flux.ui.glass

import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.kashif_e.backdrop.BackdropEffectScope
import com.kashif_e.backdrop.effects.blur
import com.kashif_e.backdrop.effects.lens
import com.kashif_e.backdrop.effects.vibrancy
import com.dwip.flux.data.GlassStyle
import com.dwip.flux.ui.LocalAppearance
import com.dwip.flux.ui.LocalEffectiveGlassStyle

/**
 * Resolved styling values for the current [GlassStyle] + user sliders.
 * Every value is derived from AppearanceConfig (0..100 sliders) so the
 * glass components stay simple and the slider mapping lives in one place.
 */
data class GlassStyleSpec(
    val style: GlassStyle,
    /** Blur radius in dp for BLUR mode (0..24dp). */
    val blurRadius: Dp,
    /** Liquid refraction height in dp. */
    val refractionHeight: Dp,
    /** Liquid refraction amount (lens displacement) in dp. */
    val refractionAmount: Dp,
    /** Tint opacity (0..1) applied over the backdrop. */
    val surfaceTintAlpha: Float,
    /** Edge depth effect on/off (liquid). */
    val depthEffect: Boolean,
    /** Chromatic aberration strength 0..1 (liquid). */
    val chromaticAberrationStrength: Float,
)

/** Resolves the current [GlassStyleSpec] from [LocalAppearance]/[LocalEffectiveGlassStyle]. */
@Composable
@ReadOnlyComposable
fun rememberGlassStyleSpec(): GlassStyleSpec {
    val cfg = LocalAppearance.current
    val style = LocalEffectiveGlassStyle.current
    val blur = (cfg.blurStrength.coerceIn(0f, 100f) / 100f) * 24f
    val refractHeight = 6f + (cfg.refraction.coerceIn(0f, 100f) / 100f) * 22f   // 6..28dp
    val refractAmount = 8f + (cfg.refraction.coerceIn(0f, 100f) / 100f) * 40f   // 8..48dp
    val lensDepth = cfg.lensDepth.coerceIn(0f, 100f) / 100f
    val chroma = cfg.chromaticAberration.coerceIn(0f, 100f) / 100f
    val tint = 0.04f + (cfg.tintOpacity.coerceIn(0f, 100f) / 100f) * 0.22f
    return GlassStyleSpec(
        style = style,
        blurRadius = blur.dp,
        refractionHeight = refractHeight.dp,
        refractionAmount = refractAmount.dp,
        surfaceTintAlpha = tint,
        depthEffect = lensDepth >= 0.5f,
        chromaticAberrationStrength = chroma,
    )
}

/** True when the glass surfaces should do any backdrop work at all. */
@Composable
@ReadOnlyComposable
fun glassBackdropEnabled(): Boolean = LocalEffectiveGlassStyle.current != GlassStyle.OPAQUE

/** True when the current style is the full liquid refraction look. */
@Composable
@ReadOnlyComposable
fun isLiquidGlassStyle(): Boolean = LocalEffectiveGlassStyle.current == GlassStyle.LIQUID_GLASS

/**
 * Applies the current glass style's backdrop effects (inside a
 * `drawBackdrop { effects = { ... } }` block):
 *  - LIQUID_GLASS: vibrancy + lens (refraction/lens depth/chromatic from sliders)
 *  - BLUR: blur(radius from slider) — no refraction
 *  - OPAQUE: nothing (callers skip the backdrop entirely)
 */
fun BackdropEffectScope.applyGlassEffects(
    spec: GlassStyleSpec,
    frosted: Boolean = false,
    lensScale: Float = 1f,
) {
    when (spec.style) {
        GlassStyle.LIQUID_GLASS -> {
            vibrancy()
            lens(
                refractionHeight = spec.refractionHeight.toPx() * lensScale,
                refractionAmount = spec.refractionAmount.toPx() * lensScale,
                depthEffect = frosted || spec.depthEffect,
                chromaticAberration = spec.chromaticAberrationStrength >= 0.5f,
            )
        }
        GlassStyle.BLUR -> {
            vibrancy()
            blur(spec.blurRadius.toPx())
        }
        GlassStyle.OPAQUE -> Unit
    }
}
