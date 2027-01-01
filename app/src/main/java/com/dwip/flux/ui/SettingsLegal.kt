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
import androidx.compose.material.icons.rounded.Policy
import androidx.compose.material.icons.rounded.PrivacyTip
import androidx.compose.material.icons.rounded.Shield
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
import com.dwip.flux.ui.glass.LiquidGlassToggle
import com.kashif_e.backdrop.Backdrop

private const val REPO_URL = "https://github.com/dwip-the-dev/Flux"
private const val LEGAL_URL = "$REPO_URL/blob/main/DISCLAIMER.md"
private const val SECURITY_URL = "$REPO_URL/blob/main/SECURITY.md"
private const val LICENSE_URL = "$REPO_URL/blob/main/LICENSE"
private const val PRIVACY_URL = "$REPO_URL/blob/main/docs/PRIVACY.md"

/**
 * Legal & Privacy panel (Settings → Legal & Privacy).
 *
 * Tells the user what Flux stores on the device, what (little) leaves it,
 * links to the legal documents on GitHub (disclaimer, privacy, security,
 * licence), and offers the switch that turns anonymous usage analytics off.
 */
@Composable
internal fun LegalPanel(
    backdrop: Backdrop,
    anonymousAnalyticsEnabled: Boolean,
    onAnonymousAnalyticsChange: (Boolean) -> Unit,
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
            SettingsSubHeader(title = "Legal & Privacy", backdrop = backdrop, onBack = onBack)
        }

        item {
            LiquidGlassCard(backdrop = backdrop, cornerRadius = 22.dp, lightweight = true) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.PrivacyTip, contentDescription = null, tint = Color(0xFF6EE7B7), modifier = Modifier.size(20.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("What Flux stores on your device", style = MaterialTheme.typography.titleMedium, color = Color.White)
                    }
                    Text(
                        "All of your data stays in the app's private storage on this phone " +
                            "(app-private SharedPreferences and files; other apps cannot read them). " +
                            "Nothing is uploaded to a Flux server — there is no Flux account server.",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.textMuted,
                    )
                    LegalBullet("Profiles, watchlist, history, watched episodes, ratings and playback progress")
                    LegalBullet("Addons, plugins, custom lists, stream filters and source/mirror overrides")
                    LegalBullet("API keys and sign-in tokens you enter (TMDB, Trakt, Simkl, AniList, debrid, TorrServe)")
                    LegalBullet("Playback, subtitle, download and ambient-light preferences")
                    LegalBullet("Downloaded media files (in the folder you chose) and the update APK cache")
                    LegalBullet("A crash log (cacheDir/crash.log) used only for diagnostics; never uploaded")
                }
            }
        }

        item {
            LiquidGlassCard(backdrop = backdrop, cornerRadius = 22.dp, lightweight = true) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.Shield, contentDescription = null, tint = Color(0xFF7CE7FF), modifier = Modifier.size(20.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("What leaves your device", style = MaterialTheme.typography.titleMedium, color = Color.White)
                    }
                    Text(
                        "Flux only contacts third-party services you use: the sources, addons, " +
                            "metadata providers and debrid/Trakt/Simkl accounts you configure, plus " +
                            "GitHub for app updates and the announcement feed.",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.textMuted,
                    )
                    SettingsHairline()
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Anonymous usage analytics", style = MaterialTheme.typography.titleMedium, color = Color.White)
                            Text(
                                "Sends a cookieless app-open / heartbeat ping and a one-time download count " +
                                    "to the project's own Datalytics endpoint (no device ID, no personal data). " +
                                    "Turn off to stop all telemetry from this device.",
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.textMuted,
                            )
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        LiquidGlassToggle(
                            checked = anonymousAnalyticsEnabled,
                            onCheckedChange = onAnonymousAnalyticsChange,
                            backdrop = backdrop,
                        )
                    }
                }
            }
        }

        item {
            LiquidGlassCard(backdrop = backdrop, cornerRadius = 22.dp, lightweight = true) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text("Legal documents", style = MaterialTheme.typography.titleMedium, color = Color.White)
                    LegalLink(
                        icon = Icons.Rounded.Description,
                        title = "Disclaimer & Legal Notes",
                        subtitle = "What Flux is and is not; responsibilities",
                        onClick = { openUrl(LEGAL_URL) },
                    )
                    SettingsHairline()
                    LegalLink(
                        icon = Icons.Rounded.Policy,
                        title = "Privacy Policy",
                        subtitle = "What is stored, where, and what is sent",
                        onClick = { openUrl(PRIVACY_URL) },
                    )
                    SettingsHairline()
                    LegalLink(
                        icon = Icons.Rounded.Shield,
                        title = "Security Policy",
                        subtitle = "How to report a vulnerability",
                        onClick = { openUrl(SECURITY_URL) },
                    )
                    SettingsHairline()
                    LegalLink(
                        icon = Icons.Rounded.Description,
                        title = "Licence",
                        subtitle = "Flux is open source — view the licence on GitHub",
                        onClick = { openUrl(LICENSE_URL) },
                    )
                }
            }
        }

        item {
            Text(
                "Flux does not host, store or distribute any media. It is a client for " +
                    "publicly available sources and addons you choose to use. You are " +
                    "responsible for how you use it.",
                style = MaterialTheme.typography.bodySmall,
                color = palette.textMuted,
            )
        }
    }
}

@Composable
private fun LegalBullet(text: String) {
    val palette = LocalFluxPalette.current
    Row(verticalAlignment = Alignment.Top) {
        Text("•", color = palette.textMuted, modifier = Modifier.padding(end = 6.dp))
        Text(text, style = MaterialTheme.typography.bodySmall, color = palette.textMuted)
    }
}

@Composable
private fun LegalLink(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
) {
    val palette = LocalFluxPalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(20.dp))
        Spacer(modifier = Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, color = Color.White, fontWeight = FontWeight.SemiBold)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = palette.textMuted)
        }
        Icon(
            Icons.AutoMirrored.Rounded.KeyboardArrowRight,
            contentDescription = "Open",
            tint = palette.textMuted,
            modifier = Modifier.size(20.dp),
        )
    }
}
