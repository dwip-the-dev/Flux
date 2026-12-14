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
 * FluxStream (Play on PC) settings. There is deliberately no quality-mode
 * choice anymore: browser-playable streams are served as-is and everything
 * else (10-bit HEVC, MKV, torrents…) is transcoded on the phone
 * automatically. The only persisted default here is audio routing.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FluxStreamPanel(
    audioToPhone: Boolean,
    backdrop: Backdrop,
    onBack: () -> Unit,
    onAudioPhoneChange: (Boolean) -> Unit,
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
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text("How it works", style = MaterialTheme.typography.titleMedium, color = Color.White)
                    Text(
                        text = "In the player, tap the Cast button and Start server. Open the link on your PC browser (same WiFi) to play on the PC screen. Streams the browser can't play directly (10-bit, MKV, torrents) are transcoded on this phone automatically.",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.textMuted,
                    )
                    Text(
                        text = "Note: transcoding uses battery and can make the phone warm during long or high-quality sessions.",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFFFFB86C),
                    )
                }
            }
        }
    }
}
