@file:Suppress("DEPRECATION")

package com.dwip.flux.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.dwip.flux.data.AppearanceConfig
import com.dwip.flux.data.GlassStyle
import com.dwip.flux.ui.glass.LiquidGlassCard
import com.dwip.flux.ui.glass.LiquidGlassChip
import com.dwip.flux.ui.glass.LiquidGlassToggle
import com.kashif_e.backdrop.Backdrop

/**
 * Appearance settings (Settings → Appearance): the global liquid-glass
 * styling for every glass surface in the app, plus the launch enter
 * animation.
 *
 *  - Glass on/off (master switch).
 *  - Three styles: Liquid Glass (full refraction/lens), Blur (frosted, 1
 *    slider), Opaque (solid, no options).
 *  - Liquid Glass exposes full freedom: refraction, tint, lens depth,
 *    chromatic aberration.
 *  - Options appear/disappear with the selected style.
 *  - Device defaults (GlassPreferences): liquid glass on Android 13+ with
 *    6 GB+ RAM, blur below 6 GB, opaque on old Android. Unsupported styles
 *    fall back automatically.
 *  - Enter animation toggle for the FLUX F-zoom intro.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AppearancePanel(
    config: AppearanceConfig,
    supportsLiquidGlass: Boolean,
    lowRamForLiquidGlass: Boolean,
    supportsBlur: Boolean,
    ambientLightEnabled: Boolean,
    ambientCinema: Boolean = false,
    onAmbientLightChange: (Boolean) -> Unit,
    backdrop: Backdrop,
    onUpdate: (AppearanceConfig) -> Unit,
    onBack: () -> Unit,
) {
    val palette = LocalFluxPalette.current
    val style = config.glassStyle

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .verticalEdgeFade(topFade = 10.dp, bottomFade = 14.dp),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 118.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            SettingsSubHeader(title = "Appearance", backdrop = backdrop, onBack = onBack)
        }

        item {
            LiquidGlassCard(backdrop = backdrop, cornerRadius = 22.dp, lightweight = true) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Liquid glass", style = MaterialTheme.typography.titleMedium, color = Color.White)
                            Text(
                                "Glass surfaces across the whole app: cards, buttons, chips, orbs and toggles.",
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.textMuted,
                            )
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        LiquidGlassToggle(
                            checked = config.glassEnabled,
                            onCheckedChange = { onUpdate(config.copy(glassEnabled = it)) },
                            backdrop = backdrop,
                        )
                    }
                }
            }
        }

        if (config.glassEnabled) {
            item {
                LiquidGlassCard(backdrop = backdrop, cornerRadius = 22.dp, lightweight = true) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text("Glass style", style = MaterialTheme.typography.titleMedium, color = Color.White)
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            GlassStyle.entries.forEach { option ->
                                val supported = when (option) {
                                    GlassStyle.LIQUID_GLASS -> supportsLiquidGlass
                                    GlassStyle.BLUR -> supportsBlur
                                    GlassStyle.OPAQUE -> true
                                }
                                LiquidGlassChip(
                                    label = if (supported) option.label else "${option.label} (Android 13+)",
                                    selected = option == style,
                                    onClick = {
                                        if (supported) onUpdate(config.copy(glassStyle = option))
                                    },
                                    backdrop = backdrop,
                                )
                            }
                        }
                        Text(
                            text = style.description,
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.textMuted,
                        )
                        if (!supportsLiquidGlass) {
                            Text(
                                "Liquid Glass needs Android 13 or newer. This device uses the next best style automatically.",
                                style = MaterialTheme.typography.bodySmall,
                                color = Color(0xFFFFC66D),
                            )
                        } else if (lowRamForLiquidGlass) {
                            Text(
                                "This phone has under 6 GB RAM. Liquid Glass may feel heavy — Blur is recommended, but you can enable Liquid Glass anyway.",
                                style = MaterialTheme.typography.bodySmall,
                                color = Color(0xFFFFC66D),
                            )
                        }
                    }
                }
            }

            // Blur style: one slider.
            if (style == GlassStyle.BLUR) {
                item {
                    LiquidGlassCard(backdrop = backdrop, cornerRadius = 22.dp, lightweight = true) {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            GlassSliderRow(
                                title = "Blur strength",
                                value = config.blurStrength,
                                onChange = { onUpdate(config.copy(blurStrength = it)) },
                            )
                        }
                    }
                }
            }

            // Liquid Glass style: full control.
            if (style == GlassStyle.LIQUID_GLASS) {
                item {
                    LiquidGlassCard(backdrop = backdrop, cornerRadius = 22.dp, lightweight = true) {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text("Liquid glass tuning", style = MaterialTheme.typography.titleMedium, color = Color.White)
                            Text(
                                "Full control over the glass look.",
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.textMuted,
                            )
                            GlassSliderRow(
                                title = "Refraction",
                                value = config.refraction,
                                onChange = { onUpdate(config.copy(refraction = it)) },
                            )
                            GlassSliderRow(
                                title = "Tint opacity",
                                value = config.tintOpacity,
                                onChange = { onUpdate(config.copy(tintOpacity = it)) },
                            )
                            GlassSliderRow(
                                title = "Lens depth",
                                value = config.lensDepth,
                                onChange = { onUpdate(config.copy(lensDepth = it)) },
                            )
                            GlassSliderRow(
                                title = "Edge shimmer (chromatic aberration)",
                                value = config.chromaticAberration,
                                onChange = { onUpdate(config.copy(chromaticAberration = it)) },
                            )
                        }
                    }
                }
            }
            // Opaque style: no options.

            item {
                LiquidGlassCard(backdrop = backdrop, cornerRadius = 22.dp, lightweight = true) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        GlassSliderRow(
                            title = "Glass tint",
                            value = config.tintOpacity,
                            onChange = { onUpdate(config.copy(tintOpacity = it)) },
                            visible = style != GlassStyle.LIQUID_GLASS,
                        )
                    }
                }
            }
        }

        item {
            LiquidGlassCard(backdrop = backdrop, cornerRadius = 22.dp, lightweight = true) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Ambient light", style = MaterialTheme.typography.titleMedium, color = Color.White)
                            Text(
                                "Edge glow around the video in the player.",
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.textMuted,
                            )
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        LiquidGlassToggle(
                            checked = ambientLightEnabled,
                            onCheckedChange = onAmbientLightChange,
                            backdrop = backdrop,
                        )
                    }
                    if (ambientLightEnabled) {
                        SettingsHairline()
                        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Cinema mode", style = MaterialTheme.typography.titleMedium, color = Color.White)
                                Text(
                                    "HDR-punch edge cones, motion bleed, scene-cut blends and audio-coupled bloom.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = palette.textMuted,
                                )
                            }
                            Spacer(modifier = Modifier.width(12.dp))
                            LiquidGlassToggle(
                                checked = config.ambientCinema,
                                onCheckedChange = { onUpdate(config.copy(ambientCinema = it)) },
                                backdrop = backdrop,
                            )
                        }
                        GlassSliderRow(
                            title = "Glow brightness",
                            value = config.ambientBrightness,
                            onChange = { onUpdate(config.copy(ambientBrightness = it)) },
                        )
                        GlassSliderRow(
                            title = "Glow sensitivity",
                            value = config.ambientSensitivity,
                            onChange = { onUpdate(config.copy(ambientSensitivity = it)) },
                        )
                    }
                }
            }
        }

        item {
            LiquidGlassCard(backdrop = backdrop, cornerRadius = 22.dp, lightweight = true) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Enter animation", style = MaterialTheme.typography.titleMedium, color = Color.White)
                            Text(
                                "Play the FLUX F-zoom animation when the app launches.",
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.textMuted,
                            )
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        LiquidGlassToggle(
                            checked = config.enterAnimation,
                            onCheckedChange = { onUpdate(config.copy(enterAnimation = it)) },
                            backdrop = backdrop,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun GlassSliderRow(
    title: String,
    value: Float,
    onChange: (Float) -> Unit,
    visible: Boolean = true,
) {
    if (!visible) return
    val palette = LocalFluxPalette.current
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                color = Color.White,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = "${value.toInt()}%",
                style = MaterialTheme.typography.labelMedium,
                color = palette.textMuted,
            )
        }
        Slider(
            value = value,
            onValueChange = { onChange(it.coerceIn(0f, 100f)) },
            valueRange = 0f..100f,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}
