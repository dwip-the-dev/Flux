package com.dwip.flux.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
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
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.dwip.flux.ui.glass.LiquidGlassButton
import com.dwip.flux.ui.glass.LiquidGlassCard
import com.dwip.flux.ui.glass.LiquidGlassChip
import com.dwip.flux.ui.glass.LiquidGlassToggle
import com.kashif_e.backdrop.Backdrop
import kotlinx.coroutines.delay

/**
 * FluxStream (play in a browser on another device) settings. There is
 * deliberately no quality-mode choice anymore: browser-playable streams
 * are served as-is and everything else (10-bit HEVC, MKV, torrents…) is
 * transcoded on the phone automatically. The browser server can be
 * started/stopped here (playback retargets onto it later); the persisted
 * defaults here are audio routing and auto-start on play. The global
 * default language lives in Subtitles (its preferred tab), above the
 * subtitle-track preference there.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FluxStreamPanel(
    audioToPhone: Boolean,
    backdrop: Backdrop,
    onBack: () -> Unit,
    onAudioPhoneChange: (Boolean) -> Unit,
    serverRunning: Boolean = false,
    serverUrl: String? = null,
    onStartServer: () -> Unit = {},
    onStopServer: () -> Unit = {},
    autoCastOnPlay: Boolean = false,
    onAutoCastOnPlayChange: (Boolean) -> Unit = {},
) {
    val palette = LocalFluxPalette.current
    val context = LocalContext.current
    var copied by remember { mutableStateOf(false) }
    LaunchedEffect(copied) {
        if (copied) {
            delay(2_000)
            copied = false
        }
    }
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .verticalEdgeFade(topFade = 10.dp, bottomFade = 14.dp),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 118.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            SettingsSubHeader(title = "Play in Browser", backdrop = backdrop, onBack = onBack)
        }
        item {
            LiquidGlassCard(backdrop = backdrop, cornerRadius = 22.dp, lightweight = true) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text("Browser server", style = MaterialTheme.typography.titleMedium, color = Color.White)
                    if (serverRunning) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = if (serverUrl != null) "Running — " else "Running",
                                style = MaterialTheme.typography.bodyMedium,
                                color = palette.accent,
                            )
                            serverUrl?.let { link ->
                                SelectionContainer(modifier = Modifier.weight(1f)) {
                                    Text(link, style = MaterialTheme.typography.bodySmall, color = Color(0xFF9AD1FF))
                                }
                            }
                        }
                        serverUrl?.let { link ->
                            Text(
                                text = "Open this address in a browser on the same WiFi. Play anything here and it appears under Streaming now on the hub.",
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.textMuted,
                            )
                            LiquidGlassButton(
                                onClick = {
                                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                    clipboard?.setPrimaryClip(ClipData.newPlainText("Flux browser link", link))
                                    copied = true
                                },
                                backdrop = backdrop,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(
                                    if (copied) "Copied" else "Copy link",
                                    color = Color.White,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                        }
                        LiquidGlassButton(
                            onClick = onStopServer,
                            backdrop = backdrop,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text("Stop server", color = Color.White, fontWeight = FontWeight.SemiBold)
                        }
                    } else {
                        Text(
                            text = "Not running",
                            style = MaterialTheme.typography.bodyMedium,
                            color = palette.textMuted,
                        )
                        LiquidGlassButton(
                            onClick = onStartServer,
                            backdrop = backdrop,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text("Start server", color = Color.White, fontWeight = FontWeight.SemiBold)
                        }
                    }

                    SettingsHairline()

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Auto-start when playing", style = MaterialTheme.typography.titleMedium, color = Color.White)
                            Text(
                                "When playback starts in the player, start the browser server automatically.",
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.textMuted,
                            )
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        LiquidGlassToggle(
                            checked = autoCastOnPlay,
                            onCheckedChange = onAutoCastOnPlayChange,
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
                    Text("Audio routing", style = MaterialTheme.typography.titleMedium, color = Color.White)
                    Text(
                        text = "Applies when browser playback starts: where the sound plays. Change it here any time before you press play in the browser.",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.textMuted,
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        LiquidGlassChip(
                            label = "This phone",
                            selected = audioToPhone,
                            onClick = { onAudioPhoneChange(true) },
                            backdrop = backdrop,
                        )
                        LiquidGlassChip(
                            label = "Browser device",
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
                        text = "Start the server here (or leave Auto-start on), then open the address in a browser on any device on the same WiFi (laptop, tablet, TV browser…). Browse the hub there, tap Request on any title, and play it here — it appears under Streaming now on the hub. Streams the browser can't play directly (10-bit, MKV, torrents) are transcoded on this phone automatically.",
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
