@file:Suppress("DEPRECATION")

package com.dwip.flux.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.dwip.flux.ui.glass.LiquidGlassCard
import com.kashif_e.backdrop.Backdrop

private const val REPO_URL = "https://github.com/dwip-the-dev/Flux"
private const val LICENSE_URL = "$REPO_URL/blob/main/LICENSE"

/** One third-party library shown on the Credits & Licences page. */
private data class LibraryCredit(
    val name: String,
    val by: String,
    val license: String,
    val url: String,
)

/** Every open-source library Flux uses (Android + web + models). */
private val LIBRARY_CREDITS: List<LibraryCredit> = listOf(
    LibraryCredit("AndroidX / Jetpack Compose", "Google · Android Open Source Project", "Apache-2.0", "https://developer.android.com/jetpack/androidx"),
    LibraryCredit("Material Components for Compose", "Google", "Apache-2.0", "https://github.com/material-components/material-components-android"),
    LibraryCredit("AndroidX Media3 (ExoPlayer)", "Google", "Apache-2.0", "https://github.com/androidx/media"),
    LibraryCredit("Kotlin & Kotlin Coroutines", "JetBrains", "Apache-2.0", "https://github.com/JetBrains/kotlin"),
    LibraryCredit("Kotlinx Serialization", "JetBrains", "Apache-2.0", "https://github.com/Kotlin/kotlinx.serialization"),
    LibraryCredit("OkHttp & Okio", "Square", "Apache-2.0", "https://github.com/square/okhttp"),
    LibraryCredit("Coil", "Coil contributors", "Apache-2.0", "https://github.com/coil-kt/coil"),
    LibraryCredit("Jsoup", "Jonathan Hedley", "MIT", "https://github.com/jhy/jsoup"),
    LibraryCredit("QuickJS-KT", "dokar3", "MIT", "https://github.com/dokar3/quickjs-kt"),
    LibraryCredit("ONNX Runtime", "Microsoft", "MIT", "https://github.com/microsoft/onnxruntime"),
    LibraryCredit("Silero VAD", "Silero Team", "MIT", "https://github.com/snakers4/silero-vad"),
    LibraryCredit("mpv-android-lib", "abdallahmehiz", "GPL-2.0 / LGPL-2.1", "https://github.com/abdallahmehiz/mpv-android-lib"),
    LibraryCredit("libmpv / mpv", "mpv contributors", "GPL-2.0 / LGPL-2.1", "https://github.com/mpv-player/mpv"),
    LibraryCredit("libVLC (VLC for Android)", "VideoLAN", "GPL-2.0 / LGPL-2.1", "https://code.videolan.org/videolan/vlc-android"),
    LibraryCredit("libtorrent4j", "aldenml", "BSD-3-Clause", "https://github.com/aldenml/libtorrent4j"),
    LibraryCredit("libtorrent", "arvidn", "BSD-3-Clause", "https://github.com/arvidn/libtorrent"),
    LibraryCredit("Moongetter", "darkryh", "Apache-2.0", "https://github.com/darkryh/MoonGetter"),
    LibraryCredit("CameraX", "Google", "Apache-2.0", "https://developer.android.com/media/camera/camera2"),
    LibraryCredit("ML Kit Barcode Scanning", "Google", "Google APIs Terms", "https://developers.google.com/ml-kit/vision/barcode-scanning"),
    LibraryCredit("AndroidX Palette", "Google", "Apache-2.0", "https://developer.android.com/jetpack/androidx/releases/palette"),
    LibraryCredit("AndroidX WebKit", "Google", "Apache-2.0", "https://developer.android.com/jetpack/androidx/releases/webkit"),
    LibraryCredit("Backdrop (kashif-mehmood-km)", "kashif-mehmood-km", "MIT", "https://github.com/kashif-mehmood-km/backdrop"),
    LibraryCredit("React", "Meta Open Source", "MIT", "https://github.com/facebook/react"),
    LibraryCredit("React DOM", "Meta Open Source", "MIT", "https://github.com/facebook/react"),
    LibraryCredit("Framer Motion", "Framer", "MIT", "https://github.com/motiondivision/motion"),
    LibraryCredit("HLS.js", "video-dev", "Apache-2.0", "https://github.com/video-dev/hls.js"),
    LibraryCredit("Lucide Icons", "Lucide contributors", "ISC", "https://github.com/lucide-icons/lucide"),
    LibraryCredit("QRCode.js / qrcode", "soldair", "MIT", "https://github.com/soldair/node-qrcode"),
    LibraryCredit("Vite", "VoidZero · Evan You", "MIT", "https://github.com/vitejs/vite"),
    LibraryCredit("TypeScript", "Microsoft", "Apache-2.0", "https://github.com/microsoft/TypeScript"),
)

/**
 * Credits & Licences page (Settings → Legal & Privacy → Credits & Licences):
 * the full list of open-source libraries Flux is built on, each with its
 * author, licence and project link.
 */
@Composable
internal fun CreditsPanel(
    backdrop: Backdrop,
    onBack: () -> Unit,
) {
    val palette = LocalFluxPalette.current
    val context = LocalContext.current

    fun openUrl(url: String) {
        runCatching {
            context.startActivity(
                Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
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
            SettingsSubHeader(title = "Credits & Licences", backdrop = backdrop, onBack = onBack)
        }

        item {
            LiquidGlassCard(backdrop = backdrop, cornerRadius = 22.dp, lightweight = true) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text("Open-source libraries", style = MaterialTheme.typography.titleMedium, color = Color.White)
                    Text(
                        "Flux is built with these open-source projects. Each entry shows the author, " +
                            "licence and link to its project page. Tap to open it.",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.textMuted,
                    )
                    SettingsHairline()
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { openUrl(LICENSE_URL) }
                            .padding(vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Rounded.Description, contentDescription = null, tint = Color.White, modifier = Modifier.size(20.dp))
                        Spacer(modifier = Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Flux's own licence", style = MaterialTheme.typography.bodyMedium, color = Color.White, fontWeight = FontWeight.SemiBold)
                            Text("MIT • Copyright (c) 2026 Dwip Biswas", style = MaterialTheme.typography.bodySmall, color = palette.textMuted)
                        }
                        Icon(
                            Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                            contentDescription = "Open",
                            tint = palette.textMuted,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            }
        }

        items(LIBRARY_CREDITS.size) { index ->
            val lib = LIBRARY_CREDITS[index]
            LiquidGlassCard(backdrop = backdrop, cornerRadius = 18.dp, lightweight = true) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { openUrl(lib.url) }
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(lib.name, style = MaterialTheme.typography.bodyMedium, color = Color.White, fontWeight = FontWeight.SemiBold)
                        Text(lib.by, style = MaterialTheme.typography.bodySmall, color = palette.textMuted)
                    }
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(
                        text = lib.license,
                        style = MaterialTheme.typography.labelSmall,
                        color = Color(0xFF9AD1FF),
                    )
                    Icon(
                        Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                        contentDescription = "Open",
                        tint = palette.textMuted,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }

        item {
            Text(
                "Licences are reproduced here as a summary; the full licence texts are available at each project's link. " +
                    "If a project's licence differs from what is listed, the upstream project page is authoritative.",
                style = MaterialTheme.typography.bodySmall,
                color = palette.textMuted,
            )
        }
    }
}
