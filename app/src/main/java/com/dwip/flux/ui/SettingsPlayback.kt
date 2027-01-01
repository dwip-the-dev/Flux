// DEPRECATION suppressions in this file: legacy Slider(value,...) overload and
// PasswordVisualTransformation. Their replacements (SliderState-based Slider,
// BasicSecureTextField) change drag/masking behavior and need a dedicated
// migration + device pass; the deprecated APIs remain functional in this BOM.
@file:Suppress("DEPRECATION")

package com.dwip.flux.ui

import androidx.compose.material3.Slider
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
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
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.dwip.flux.data.DeviceCapabilities
import com.dwip.flux.data.PlaybackEngineMode
import com.dwip.flux.ui.glass.LiquidGlassCard
import com.dwip.flux.ui.glass.LiquidGlassChip
import com.dwip.flux.ui.glass.LiquidGlassToggle
import com.kashif_e.backdrop.Backdrop

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PlaybackPanel(
    autoPlayBest: Boolean,
    autoPlayNextEpisode: Boolean = false,
    engineMode: PlaybackEngineMode,
    backdrop: Backdrop,
    onBack: () -> Unit,
    onAutoPlayChange: (Boolean) -> Unit,
    onAutoPlayNextEpisodeChange: (Boolean) -> Unit = {},
    ambientLightEnabled: Boolean = false,
    onAmbientLightChange: (Boolean) -> Unit = {},
    onEngineChange: (PlaybackEngineMode) -> Unit,
) {
    val palette = LocalFluxPalette.current
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .verticalEdgeFade(topFade = 10.dp, bottomFade = 14.dp),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 118.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            SettingsSubHeader(title = "Playback Engine", backdrop = backdrop, onBack = onBack)
        }
        item {
            LiquidGlassCard(backdrop = backdrop, cornerRadius = 22.dp, lightweight = true) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Text("Decoder Mode", style = MaterialTheme.typography.titleMedium, color = Color.White)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        PlaybackEngineMode.entries.forEach { mode ->
                            LiquidGlassChip(
                                label = mode.label,
                                selected = mode == engineMode,
                                onClick = { onEngineChange(mode) },
                                backdrop = backdrop,
                            )
                        }
                    }
                    Text(
                        text = "Hardware Probe: ${DeviceCapabilities.current.summary()}",
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.textMuted,
                    )
                    SettingsHairline()
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Auto-Play Best Stream", style = MaterialTheme.typography.titleMedium, color = Color.White)
                            Text(
                                "Ranks compatible releases first and launches playback immediately.",
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.textMuted,
                            )
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        LiquidGlassToggle(
                            checked = autoPlayBest,
                            onCheckedChange = onAutoPlayChange,
                            backdrop = backdrop,
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Auto-Play Next Episode", style = MaterialTheme.typography.titleMedium, color = Color.White)
                            Text(
                                "When on, the next episode starts automatically with the best pre-fetched stream. When off, Next opens manual stream selection.",
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.textMuted,
                            )
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        LiquidGlassToggle(
                            checked = autoPlayNextEpisode,
                            onCheckedChange = onAutoPlayNextEpisodeChange,
                            backdrop = backdrop,
                        )
                    }
                    SettingsHairline()
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Ambient light", style = MaterialTheme.typography.titleMedium, color = Color.White)
                            Text(
                                "Edge glow that follows the video while playing. Turn off for a plain picture.",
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
                }
            }
        }
    }
}
