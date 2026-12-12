package com.dwip.flux.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.dwip.flux.data.ChapterList
import com.dwip.flux.data.PlayerChapter
import com.dwip.flux.data.SleepTimerPolicy
import com.dwip.flux.ui.glass.LiquidGlassButton
import com.dwip.flux.ui.glass.LiquidGlassCard
import com.dwip.flux.ui.glass.LiquidGlassOrb
import com.kashif_e.backdrop.Backdrop

/** Playback-session reminder shown after long continuous playback. */
@Composable
fun StillWatchingDialog(
    backdrop: Backdrop,
    onContinue: () -> Unit,
    onStop: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.45f))
            // Enabled (absorbing) click handler, unlike the dismiss-on-tap
            // panels: a disabled clickable does not consume touches, so
            // taps/double-taps would fall through to the gesture layer
            // beneath the dialog and seek/toggle behind it. Buttons inside
            // the card still receive their clicks first.
            .clickable {},
        contentAlignment = Alignment.Center,
    ) {
        LiquidGlassCard(
            backdrop = backdrop,
            cornerRadius = 26.dp,
            frosted = true,
            modifier = Modifier.fillMaxWidth(0.72f).clickable(enabled = false) {},
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = "Still watching?",
                    style = MaterialTheme.typography.headlineSmall,
                    color = Color.White,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = "You've been playing for a while. Continue playback?",
                    style = MaterialTheme.typography.bodyMedium,
                    color = Color(0xFFB0B3BE),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    LiquidGlassButton(
                        onClick = onContinue,
                        backdrop = backdrop,
                        primaryWhite = true,
                        modifier = Modifier.weight(1f),
                    ) {
                        Text("Continue", color = Color.Black, fontWeight = FontWeight.Bold)
                    }
                    LiquidGlassButton(
                        onClick = onStop,
                        backdrop = backdrop,
                        primaryWhite = false,
                        modifier = Modifier.weight(1f),
                    ) {
                        Text("Stop", color = Color.White, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}

/**
 * Stream info panel (engine / source host / duration / optional video format
 * and torrent stats), styled like [ChaptersPanel]. Rows are pre-rendered
 * label/value pairs so this stays a dumb, reusable overlay.
 */
@Composable
fun StreamInfoPanel(
    rows: List<Pair<String, String>>,
    backdrop: Backdrop,
    onDismiss: () -> Unit,
) {
    val palette = LocalFluxPalette.current
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.45f))
            .clickable { onDismiss() },
        contentAlignment = Alignment.Center,
    ) {
        LiquidGlassCard(
            backdrop = backdrop,
            cornerRadius = 26.dp,
            frosted = true,
            modifier = Modifier.fillMaxWidth(0.72f).clickable(enabled = false) {},
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Stream Info",
                        style = MaterialTheme.typography.headlineSmall,
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f),
                    )
                    LiquidGlassOrb(onClick = onDismiss, backdrop = backdrop, size = 34.dp) {
                        Icon(Icons.Rounded.Close, contentDescription = "Close", tint = Color.White, modifier = Modifier.size(16.dp))
                    }
                }
                rows.forEach { (label, value) ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelLarge,
                            color = palette.textMuted,
                            modifier = Modifier.weight(0.32f),
                        )
                        Text(
                            text = value,
                            style = MaterialTheme.typography.bodyMedium,
                            color = Color.White,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(0.68f),
                        )
                    }
                }
            }
        }
    }
}

/** Chapter list panel; the current chapter is highlighted. */
@Composable
fun ChaptersPanel(
    chapters: List<PlayerChapter>,
    positionMs: Long,
    backdrop: Backdrop,
    onDismiss: () -> Unit,
    onSeek: (Long) -> Unit,
) {
    val palette = LocalFluxPalette.current
    val currentChapter = ChapterList.chapterAt(chapters, positionMs)
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.45f))
            .clickable { onDismiss() },
        contentAlignment = Alignment.Center,
    ) {
        LiquidGlassCard(
            backdrop = backdrop,
            cornerRadius = 26.dp,
            frosted = true,
            modifier = Modifier.fillMaxWidth(0.72f).fillMaxHeight(0.72f).clickable(enabled = false) {},
        ) {
            Column(
                modifier = Modifier.fillMaxSize().padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Chapters",
                        style = MaterialTheme.typography.headlineSmall,
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f),
                    )
                    LiquidGlassOrb(onClick = onDismiss, backdrop = backdrop, size = 34.dp) {
                        Icon(Icons.Rounded.Close, contentDescription = "Close", tint = Color.White, modifier = Modifier.size(16.dp))
                    }
                }
                if (chapters.isEmpty()) {
                    Text(
                        text = "No chapters in this file.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = palette.textMuted,
                    )
                } else {
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        // Index in the key: duplicate startMs values (an
                        // unnormalized list from an engine) would otherwise
                        // produce duplicate LazyColumn keys and crash.
                        items(chapters.withIndex().toList(), key = { "ch_${it.index}_${it.value.startMs}" }) { (_, ch) ->
                            val isCurrent = ch == currentChapter
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(if (isCurrent) Color.White else Color.Transparent)
                                    .clickable { onSeek(ch.startMs.coerceAtLeast(0L)) }
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = ch.title,
                                    style = MaterialTheme.typography.labelLarge,
                                    color = if (isCurrent) Color.Black else Color.White,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                Text(
                                    text = formatTime(ch.startMs),
                                    style = FluxTextStyles.labelTimer,
                                    color = if (isCurrent) Color.Black.copy(alpha = 0.7f) else palette.textMuted,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Sleep-timer picker (Kodi-style): preset chips (Off/15/30/60/90m) plus a
 * custom duration stepped in 5-minute increments, following the chip/button
 * patterns of the track picker. Picking any value calls [onPick] with
 * minutes (0 = Off); the caller owns the countdown and resets it on pick.
 * [remainingMs] is only shown while a timer is active.
 */
@Composable
fun SleepTimerSheet(
    backdrop: Backdrop,
    selectedMinutes: Int,
    remainingMs: Long,
    onPick: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    val palette = LocalFluxPalette.current
    var customMinutes by remember(selectedMinutes) {
        mutableIntStateOf(
            if (selectedMinutes > 0) {
                SleepTimerPolicy.clampCustomMinutes(selectedMinutes)
            } else {
                30
            },
        )
    }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.45f))
            .clickable { onDismiss() },
        contentAlignment = Alignment.Center,
    ) {
        LiquidGlassCard(
            backdrop = backdrop,
            cornerRadius = 26.dp,
            frosted = true,
            modifier = Modifier.fillMaxWidth(0.62f).clickable(enabled = false) {},
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(Icons.Rounded.Bedtime, contentDescription = null, tint = Color.White, modifier = Modifier.size(20.dp))
                    Text(
                        text = "Sleep timer",
                        style = MaterialTheme.typography.headlineSmall,
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f),
                    )
                    LiquidGlassOrb(onClick = onDismiss, backdrop = backdrop, size = 34.dp) {
                        Icon(Icons.Rounded.Close, contentDescription = "Close", tint = Color.White, modifier = Modifier.size(16.dp))
                    }
                }
                Text(
                    text = if (selectedMinutes > 0) {
                        "Pauses in ${SleepTimerPolicy.formatRemainingLabel(remainingMs)} of playback. " +
                            "Counts only while playing; pausing playback pauses the countdown."
                    } else {
                        "Pause playback automatically after a while. " +
                            "Counts only while playing; pausing playback pauses the countdown."
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = palette.textMuted,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    SleepTimerPolicy.PRESET_MINUTES.forEach { minutes ->
                        val selected = minutes == selectedMinutes
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(CircleShape)
                                .background(if (selected) Color.White else Color.White.copy(alpha = 0.10f))
                                .border(
                                    width = 0.7.dp,
                                    color = Color.White.copy(alpha = if (selected) 0.9f else 0.22f),
                                    shape = CircleShape,
                                )
                                .clickable { onPick(minutes) }
                                .padding(horizontal = 8.dp, vertical = 9.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = if (minutes == 0) "Off" else "${minutes}m",
                                style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                                color = if (selected) Color.Black else Color.White,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                            )
                        }
                    }
                }
                Text(
                    text = "Custom",
                    style = MaterialTheme.typography.labelLarge,
                    color = palette.textMuted,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    SleepTimerStepButton("-5m") {
                        customMinutes = SleepTimerPolicy.clampCustomMinutes(customMinutes - 5)
                    }
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color.White.copy(alpha = 0.10f))
                            .border(0.7.dp, Color.White.copy(alpha = 0.18f), RoundedCornerShape(12.dp))
                            .padding(vertical = 9.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "${customMinutes}m",
                            style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                            color = Color.White,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    SleepTimerStepButton("+5m") {
                        customMinutes = SleepTimerPolicy.clampCustomMinutes(customMinutes + 5)
                    }
                    LiquidGlassButton(
                        onClick = { onPick(customMinutes) },
                        backdrop = backdrop,
                        primaryWhite = true,
                    ) {
                        Text("Set", color = Color.Black, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

@Composable
private fun SleepTimerStepButton(label: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(44.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(Color.White.copy(alpha = 0.12f))
            .border(0.75.dp, Color.White.copy(alpha = 0.22f), RoundedCornerShape(12.dp))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, style = MaterialTheme.typography.labelLarge, color = Color.White, fontWeight = FontWeight.Bold)
    }
}
