@file:Suppress("DEPRECATION")

package com.dwip.flux.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.AlternateEmail
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Send
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import android.os.Build
import com.dwip.flux.ui.glass.LiquidGlassButton
import com.dwip.flux.ui.glass.LiquidGlassCard
import com.kashif_e.backdrop.Backdrop

private const val GITHUB_PROFILE = "https://github.com/dwip-the-dev"
private const val GITHUB_AVATAR = "https://avatars.githubusercontent.com/u/212593294?v=4"
private const val CONTACT_EMAIL = "dwipbiswas@yahoo.com"
private const val TELEGRAM_URL = "https://t.me/dwip_thedev"
private const val PORTFOLIO_URL = "https://dwip.is-a.dev"

/**
 * Developer page (Settings → Developer).
 *
 * Shows the developer's GitHub avatar in a circle, name, handle, and the
 * contact links: email, Telegram, GitHub profile and portfolio site.
 */
@Composable
internal fun DeveloperPanel(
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

    fun openEmail() {
        runCatching {
            context.startActivity(
                Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:$CONTACT_EMAIL"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }
    }

    // Auto-fill what we can so the reporter doesn't have to look it up.
    val deviceLabel = runCatching { "${Build.MANUFACTURER} ${Build.MODEL}".trim() }.getOrDefault("")
    val androidLabel = "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})"
    val versionLabel = runCatching {
        val pm = context.packageManager
        val info = pm.getPackageInfo(context.packageName, 0)
        info.versionName.orEmpty()
    }.getOrDefault("")

    fun openBugReport() {
        val url = BugReportLinks.newBugReportUrl(
            version = versionLabel,
            device = deviceLabel,
            android = androidLabel,
        )
        openUrl(url)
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
            SettingsSubHeader(title = "Developer", backdrop = backdrop, onBack = onBack)
        }

        item {
            LiquidGlassCard(backdrop = backdrop, cornerRadius = 26.dp, lightweight = true) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 26.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    // Circular GitHub avatar (actor-style centre logo).
                    Box(
                        modifier = Modifier
                            .size(112.dp)
                            .clip(CircleShape)
                            .border(2.dp, Color.White.copy(alpha = 0.25f), CircleShape)
                            .clickable { openUrl(GITHUB_PROFILE) },
                        contentAlignment = Alignment.Center,
                    ) {
                        AsyncImage(
                            model = GITHUB_AVATAR,
                            contentDescription = "Dwip Biswas on GitHub",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.size(112.dp).clip(CircleShape),
                        )
                    }
                    Spacer(modifier = Modifier.size(8.dp))
                    Text(
                        text = "Dwip Biswas",
                        style = MaterialTheme.typography.headlineSmall,
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center,
                    )
                    Text(
                        text = "dwip-the-dev",
                        style = MaterialTheme.typography.titleMedium,
                        color = palette.textMuted,
                        textAlign = TextAlign.Center,
                    )
                    Spacer(modifier = Modifier.size(6.dp))
                    Text(
                        text = "Developer of Flux",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.textMuted,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }

        item {
            LiquidGlassCard(backdrop = backdrop, cornerRadius = 22.dp, lightweight = true) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text("Contact", style = MaterialTheme.typography.titleMedium, color = Color.White)
                    DeveloperLink(
                        icon = Icons.Rounded.AlternateEmail,
                        title = "Email",
                        subtitle = CONTACT_EMAIL,
                        onClick = ::openEmail,
                    )
                    SettingsHairline()
                    DeveloperLink(
                        icon = Icons.Rounded.Send,
                        title = "Telegram",
                        subtitle = "t.me/dwip_thedev",
                        onClick = { openUrl(TELEGRAM_URL) },
                    )
                    SettingsHairline()
                    DeveloperLink(
                        icon = Icons.Rounded.Code,
                        title = "GitHub",
                        subtitle = "github.com/dwip-the-dev",
                        onClick = { openUrl(GITHUB_PROFILE) },
                    )
                    SettingsHairline()
                    DeveloperLink(
                        icon = Icons.Rounded.Language,
                        title = "Portfolio",
                        subtitle = "dwip.is-a.dev",
                        onClick = { openUrl(PORTFOLIO_URL) },
                    )
                }
            }
        }

        item {
            LiquidGlassCard(backdrop = backdrop, cornerRadius = 22.dp, lightweight = true) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text("Found a bug?", style = MaterialTheme.typography.titleMedium, color = Color.White)
                    Text(
                        "Open a GitHub issue with a pre-filled form asking what happened, how to reproduce, screenshots and your device info.",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.textMuted,
                    )
                    LiquidGlassButton(
                        onClick = ::openBugReport,
                        backdrop = backdrop,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(
                            Icons.Rounded.BugReport,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Report a bug on GitHub", color = Color.White, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}

@Composable
private fun DeveloperLink(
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
