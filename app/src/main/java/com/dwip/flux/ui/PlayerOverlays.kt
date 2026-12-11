package com.dwip.flux.ui

import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.dwip.flux.data.ChapterList
import com.dwip.flux.data.PlayerChapter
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
            .background(Color.Black.copy(alpha = 0.55f))
            .clickable(enabled = false) {},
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
            .background(Color.Black.copy(alpha = 0.36f))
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
                modifier = Modifier.background(Color.Black.copy(alpha = 0.34f)).padding(20.dp),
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
            .background(Color.Black.copy(alpha = 0.36f))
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
                modifier = Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.34f)).padding(20.dp),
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
                        items(chapters, key = { "ch_${it.startMs}" }) { ch ->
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
                                    style = MaterialTheme.typography.labelMedium,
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
