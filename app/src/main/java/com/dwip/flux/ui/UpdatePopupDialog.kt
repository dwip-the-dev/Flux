package com.dwip.flux.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.activity.compose.BackHandler
import com.dwip.flux.data.AppRelease
import com.dwip.flux.ui.glass.LiquidGlassButton
import com.dwip.flux.ui.glass.LiquidGlassCard
import com.kashif_e.backdrop.Backdrop

/**
 * In-app update popup: shown when [com.dwip.flux.data.AppUpdater] finds a
 * newer release. Primary action downloads the APK in-app (with progress),
 * then installs it via the system installer; "Later" dismisses this
 * version (recorded in prefs so it won't nag again for the same release).
 */
@Composable
fun UpdatePopupDialog(
    release: AppRelease,
    downloadProgress: Float?,
    downloadError: String?,
    onDownload: () -> Unit,
    onInstall: () -> Unit,
    onDismiss: () -> Unit,
    onViewRelease: () -> Unit,
    backdrop: Backdrop,
) {
    // Back dismisses the popup instead of falling through to the root
    // predictive-back callback (which would pop the layer underneath).
    BackHandler { onDismiss() }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.55f))
            .statusBarsPadding()
            .navigationBarsPadding()
            .clickable(enabled = false) {},
        contentAlignment = Alignment.Center,
    ) {
        LiquidGlassCard(
            backdrop = backdrop,
            cornerRadius = 26.dp,
            frosted = true,
            modifier = Modifier.fillMaxWidth(0.86f).clickable(enabled = false) {},
        ) {
            Column(modifier = Modifier.padding(20.dp)) {
                Text(
                    text = "Update available",
                    style = MaterialTheme.typography.headlineSmall,
                    color = Color.White,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp),
                )
                Text(
                    text = "Flux v${release.versionName}" +
                        if (release.isPrerelease) " (Beta)" else "",
                    style = MaterialTheme.typography.titleMedium,
                    color = Color.White,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                )
                if (release.body.isNotBlank()) {
                    Text(
                        text = release.body.take(500).replace("**", "").replace("`", ""),
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFFB0B3BE),
                        maxLines = 8,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(bottom = 12.dp),
                    )
                }
                downloadError?.let { err ->
                    Text(
                        text = err,
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFFFF8FA3),
                        modifier = Modifier.padding(bottom = 10.dp),
                    )
                }
                if (downloadProgress != null && downloadProgress < 1f) {
                    val palette = LocalFluxPalette.current
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(8.dp)
                            .clip(RoundedCornerShape(100.dp))
                            .background(Color.White.copy(alpha = 0.12f)),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(downloadProgress.coerceIn(0f, 1f))
                                .height(8.dp)
                                .clip(RoundedCornerShape(100.dp))
                                .background(Brush.horizontalGradient(palette.accentGradient)),
                        )
                    }
                    Text(
                        text = "Downloading update… ${(downloadProgress * 100).toInt()}%",
                        style = MaterialTheme.typography.labelMedium,
                        color = Color(0xFFB0B3BE),
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 12.dp),
                    )
                }
                Row(modifier = Modifier.fillMaxWidth()) {
                    if (downloadProgress != null && downloadProgress >= 1f) {
                        LiquidGlassButton(
                            onClick = onInstall,
                            backdrop = backdrop,
                            primaryWhite = false,
                            modifier = Modifier.weight(1f),
                        ) {
                            Text("Install update", color = Color.White, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
                        }
                    } else if (downloadProgress == null) {
                        LiquidGlassButton(
                            onClick = onDownload,
                            backdrop = backdrop,
                            primaryWhite = false,
                            modifier = Modifier.weight(1f),
                        ) {
                            Text(
                                text = if (release.apkUrl.isNullOrBlank()) "View release" else "Download update",
                                color = Color.White,
                                fontWeight = FontWeight.Bold,
                                textAlign = TextAlign.Center,
                            )
                        }
                    }
                    Box(modifier = Modifier.padding(horizontal = 5.dp))
                    LiquidGlassButton(
                        onClick = onDismiss,
                        backdrop = backdrop,
                        primaryWhite = false,
                        modifier = Modifier.weight(1f),
                    ) {
                        Text("Later", color = Color.White, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
                    }
                }
                if (release.htmlUrl.isNotBlank()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 10.dp)
                            .clickable(onClick = onViewRelease),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "View release page",
                            style = MaterialTheme.typography.labelMedium,
                            color = Color.White.copy(alpha = 0.75f),
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            }
        }
    }
}
