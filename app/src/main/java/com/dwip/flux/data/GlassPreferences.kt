package com.dwip.flux.data

import android.app.ActivityManager
import android.content.Context
import android.os.Build

/**
 * How the app's liquid-glass controls are rendered.
 *
 *  - [LIQUID_GLASS]: full backdrop refraction + lens (Android 13+, 6 GB RAM+).
 *  - [BLUR]: frosted blur only, no refraction (default for Android <13 or <6 GB).
 *  - [OPAQUE]: solid, no glass at all (fastest / accessibility).
 */
enum class GlassStyle(val key: String, val label: String, val description: String) {
    LIQUID_GLASS("liquid", "Liquid Glass", "Full refraction, lens & tint — the signature look"),
    BLUR("blur", "Blur", "Frosted blur without refraction — lighter on the GPU"),
    OPAQUE("opaque", "Opaque", "Solid surfaces — no blur, no transparency");

    companion object {
        fun from(key: String?): GlassStyle =
            entries.firstOrNull { it.key == key?.trim()?.lowercase() } ?: LIQUID_GLASS
    }
}

/**
 * Persisted appearance settings for the liquid-glass system (Settings →
 * Appearance). Defaults depend on the device (see [GlassPreferences.defaults]).
 */
data class AppearanceConfig(
    val glassEnabled: Boolean = true,
    val glassStyle: GlassStyle = GlassStyle.LIQUID_GLASS,
    /** Blur radius (0..100 scale) used in [GlassStyle.BLUR] mode. */
    val blurStrength: Float = 50f,
    /** Liquid-glass refraction amount (0..100) — full freedom when glass is liquid. */
    val refraction: Float = 60f,
    /** Liquid-glass tint opacity (0..100). */
    val tintOpacity: Float = 50f,
    /** Liquid-glass lens depth / edge thickness (0..100). */
    val lensDepth: Float = 50f,
    /** Chromatic aberration on the lens edge (0..100). */
    val chromaticAberration: Float = 30f,
    /** Keep the FLUX F-zoom enter animation on launch. */
    val enterAnimation: Boolean = true,
    /** Ambient light glow brightness (0..100). */
    val ambientBrightness: Float = 60f,
    /** Ambient light glow sensitivity — how strongly it reacts to scene changes (0..100). */
    val ambientSensitivity: Float = 60f,
    /** Ambient preset: false = Subtle (soft blur), true = Cinema (HDR punch + cones + audio). */
    val ambientCinema: Boolean = false,
) {
    fun clamped(): AppearanceConfig = copy(
        blurStrength = blurStrength.coerceIn(0f, 100f),
        refraction = refraction.coerceIn(0f, 100f),
        tintOpacity = tintOpacity.coerceIn(0f, 100f),
        lensDepth = lensDepth.coerceIn(0f, 100f),
        chromaticAberration = chromaticAberration.coerceIn(0f, 100f),
        ambientBrightness = ambientBrightness.coerceIn(0f, 100f),
        ambientSensitivity = ambientSensitivity.coerceIn(0f, 100f),
    )
}

/** Device-derived defaults + capability fallbacks for the glass system. */
object GlassPreferences {
    /**
     * True when the device can render the full liquid-glass pipeline:
     * Android 13+ is the hard requirement (liquid glass does not work below
     * it). Phones with under 6 GB RAM can still opt in (with a warning) —
     * they just default to blur.
     */
    fun supportsLiquidGlass(context: Context): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU

    /** True when the device is in the low-RAM tier (under ~6 GB) — warning shown. */
    fun isLowRamForLiquidGlass(context: Context): Boolean {
        // totalMem reports ~5.5 GB on a 6 GB phone (kernel reservation) and
        // ~3.5-3.8 on a 4 GB phone, so 4.5 GB separates the two classes.
        return totalRamGb(context) < 4.5f
    }

    /** True when at least blur glass is viable (Android 12+; below that use opaque). */
    fun supportsBlur(context: Context): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

    fun totalRamGb(context: Context): Float = runCatching {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return 0f
        val info = ActivityManager.MemoryInfo()
        am.getMemoryInfo(info)
        info.totalMem / (1024f * 1024f * 1024f)
    }.getOrDefault(0f)

    /**
     * Default appearance for this device: liquid glass on Android 13+ with
     * 6 GB+ RAM; blur on Android 13+ with less RAM; opaque below Android 12.
     */
    fun defaults(context: Context): AppearanceConfig {
        val style = when {
            !supportsLiquidGlass(context) -> if (supportsBlur(context)) GlassStyle.BLUR else GlassStyle.OPAQUE
            isLowRamForLiquidGlass(context) -> GlassStyle.BLUR
            else -> GlassStyle.LIQUID_GLASS
        }
        return AppearanceConfig(glassStyle = style)
    }

    /**
     * Effective style after device capability fallbacks: if the saved style
     * can't be rendered on this device, fall back down the chain.
     */
    fun effectiveStyle(config: AppearanceConfig, context: Context): GlassStyle {
        if (!config.glassEnabled) return GlassStyle.OPAQUE
        return when (config.glassStyle) {
            GlassStyle.LIQUID_GLASS ->
                if (supportsLiquidGlass(context)) GlassStyle.LIQUID_GLASS
                else if (supportsBlur(context)) GlassStyle.BLUR
                else GlassStyle.OPAQUE
            GlassStyle.BLUR ->
                if (supportsBlur(context)) GlassStyle.BLUR else GlassStyle.OPAQUE
            GlassStyle.OPAQUE -> GlassStyle.OPAQUE
        }
    }
}
