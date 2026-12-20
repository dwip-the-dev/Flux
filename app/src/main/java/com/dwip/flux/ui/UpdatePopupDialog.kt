package com.dwip.flux.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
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
import com.dwip.flux.data.AppRelease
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
    // Keep unused parameter for call-site compatibility without breaking callers.
    @Suppress("UNUSED_VARIABLE")
    val unusedBackdrop = backdrop
    // Back dismisses the popup instead of falling through to the root
    // predictive-back callback (which would pop the layer underneath).
    BackHandler { onDismiss() }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.72f))
            .statusBarsPadding()
            .navigationBarsPadding()
            .clickable(enabled = false) {},
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            color = Color(0xFF131622),
            shape = RoundedCornerShape(24.dp),
            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.16f)),
            shadowElevation = 24.dp,
            modifier = Modifier
                .fillMaxWidth(0.88f)
                .clickable(enabled = false) {},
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
                    color = Color(0xFF9AD1FF),
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp),
                )
                val cleanNotes = release.body
                    .replace("**", "")
                    .replace("`", "")
                    .trim()
                if (cleanNotes.isNotBlank()) {
                    Text(
                        text = cleanNotes.take(360),
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFFB4B9C9),
                        maxLines = 5,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(bottom = 14.dp),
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
                            .background(Color.White.copy(alpha = 0.14f)),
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
                        modifier = Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 14.dp),
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (downloadProgress != null && downloadProgress >= 1f) {
                        Button(
                            onClick = onInstall,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Color.White,
                                contentColor = Color(0xFF07070A),
                            ),
                            shape = RoundedCornerShape(100.dp),
                            modifier = Modifier.weight(1f),
                        ) {
                            Text("Install now", fontWeight = FontWeight.Bold, maxLines = 1)
                        }
                    } else if (downloadProgress == null) {
                        Button(
                            onClick = onDownload,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Color.White,
                                contentColor = Color(0xFF07070A),
                            ),
                            shape = RoundedCornerShape(100.dp),
                            modifier = Modifier.weight(1f),
                        ) {
                            Text(
                                text = if (release.apkUrl.isNullOrBlank()) "View release" else "Update now",
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                            )
                        }
                    }
                    OutlinedButton(
                        onClick = onDismiss,
                        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.25f)),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White),
                        shape = RoundedCornerShape(100.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        Text("Later", fontWeight = FontWeight.SemiBold, maxLines = 1)
                    }
                }
                if (release.htmlUrl.isNotBlank()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 12.dp)
                            .clickable(onClick = onViewRelease),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "View release page",
                            style = MaterialTheme.typography.labelMedium,
                            color = Color.White.copy(alpha = 0.78f),
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            }
        }
    }
}
