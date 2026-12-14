package com.dwip.flux.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.dwip.flux.ui.glass.LiquidGlassCard
import com.dwip.flux.ui.glass.LiquidGlassChip
import com.kashif_e.backdrop.Backdrop

/**
 * FluxStream (Play on PC) settings: default audio routing, and what happens
 * when the current stream is one a PC browser cannot decode (10-bit HEVC,
 * MKV …). The per-session controls live in the player Cast dialog; these
 * are the persisted defaults it starts from.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FluxStreamPanel(
    audioToPhone: Boolean,
    qualityMode: LanCastQualityMode,
    backdrop: Backdrop,
    onBack: () -> Unit,
    onAudioPhoneChange: (Boolean) -> Unit,
    onQualityModeChange: (LanCastQualityMode) -> Unit,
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
            SettingsSubHeader(title = "FluxStream", backdrop = backdrop, onBack = onBack)
        }
        item {
            LiquidGlassCard(backdrop = backdrop, cornerRadius = 22.dp, lightweight = true) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Text("Audio routing", style = MaterialTheme.typography.titleMedium, color = Color.White)
                    Text(
                        text = "Where the sound plays when Play on PC starts. You can still flip it per session in the player dialog.",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.textMuted,
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        LiquidGlassChip(
                            label = "Phone speaker",
                            selected = audioToPhone,
                            onClick = { onAudioPhoneChange(true) },
                            backdrop = backdrop,
                        )
                        LiquidGlassChip(
                            label = "PC speaker",
                            selected = !audioToPhone,
                            onClick = { onAudioPhoneChange(false) },
                            backdrop = backdrop,
                        )
                    }
                }
            }
        }
        item {
            LiquidGlassCard(backdrop = backdrop, cornerRadius = 22.dp, lightweight = true) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Text(
                        "High-quality / 10-bit streams",
                        style = MaterialTheme.typography.titleMedium,
                        color = Color.White,
                    )
                    Text(
                        text = "PC browsers can't decode 10-bit HEVC or MKV. Choose what Play on PC does with those streams:",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.textMuted,
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        LanCastQualityMode.entries.forEach { mode ->
                            LiquidGlassChip(
                                label = mode.label,
                                selected = mode == qualityMode,
                                onClick = { onQualityModeChange(mode) },
                                backdrop = backdrop,
                            )
                        }
                    }
                    Text(
                        text = when (qualityMode) {
                            LanCastQualityMode.COMPATIBLE_ONLY ->
                                "Play on PC is blocked with a message for 10-bit/MKV streams. Phone playback is unaffected."
                            LanCastQualityMode.AUTO_SWITCH ->
                                "Starting a cast on an unsupported stream switches the phone to another source the browser can play, when one exists."
                            LanCastQualityMode.TRANSCODE ->
                                "FluxStream transcodes the stream on this phone (H.264) so the PC browser can play it. Uses battery; startup can take a few seconds."
                            LanCastQualityMode.TRY_ANYWAY ->
                                "Serves the stream as-is. Works for mislabelled files browsers can actually decode; true 10-bit/MKV will stay black on the PC."
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.textMuted,
                    )
                }
            }
        }
        item {
            LiquidGlassCard(backdrop = backdrop, cornerRadius = 22.dp, lightweight = true) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text("How it works", style = MaterialTheme.typography.titleMedium, color = Color.White)
                    Text(
                        text = "In the player, tap the Cast button and Start server. Open the link on your PC browser (same WiFi) to play on the PC screen. Stop the server from the same dialog, or close the player.",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.textMuted,
                    )
                }
            }
        }
    }
}
