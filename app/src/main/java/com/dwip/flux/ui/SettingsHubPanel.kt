// DEPRECATION suppressions in this file: legacy Slider(value,...) overload and
// PasswordVisualTransformation. Their replacements (SliderState-based Slider,
// BasicSecureTextField) change drag/masking behavior and need a dedicated
// migration + device pass; the deprecated APIs remain functional in this BOM.
@file:Suppress("DEPRECATION")

package com.dwip.flux.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.CloudQueue
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.People
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PlayCircleOutline
import androidx.compose.material.icons.rounded.PrivacyTip
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.dwip.flux.data.BackupRestore
import com.dwip.flux.data.CloudStreamPluginConfig
import com.dwip.flux.data.CustomListConfig
import com.dwip.flux.data.CustomListProvider
import com.dwip.flux.data.DeviceCapabilities
import com.dwip.flux.data.DownloadConfig
import com.dwip.flux.data.HistoryEntry
import com.dwip.flux.data.HouseholdProfile
import com.dwip.flux.data.Http
import com.dwip.flux.data.MediaItem
import com.dwip.flux.data.NuvioPluginConfig
import com.dwip.flux.data.PlaybackEngineMode
import com.dwip.flux.data.Prefs
import com.dwip.flux.data.SimklAndListsClient
import com.dwip.flux.data.SimklPinCode
import com.dwip.flux.data.StremioAddonClient
import com.dwip.flux.data.StremioAddonConfig
import com.dwip.flux.data.SubtitleEdgeStyle
import com.dwip.flux.data.SubtitleFontStyle
import com.dwip.flux.data.SubtitleStyleConfig
import com.dwip.flux.data.TraktClient
import com.dwip.flux.data.TraktDeviceCode
import com.dwip.flux.data.WatchedMediaRecord
import com.dwip.flux.ui.glass.LiquidGlassButton
import com.dwip.flux.ui.glass.LiquidGlassCard
import com.dwip.flux.ui.glass.LiquidGlassChip
import com.dwip.flux.ui.glass.LiquidGlassOrb
import com.dwip.flux.ui.glass.LiquidGlassSearchField
import com.dwip.flux.ui.glass.LiquidGlassToggle
import com.kashif_e.backdrop.Backdrop
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun SettingsHubPanel(
    addons: List<StremioAddonConfig>,
    nuvioPlugins: List<NuvioPluginConfig>,
    nuvioPluginsEnabled: Boolean,
    cloudStreamPlugins: List<CloudStreamPluginConfig>,
    cloudStreamEnabled: Boolean,
    torrServeUrl: String,
    realDebridKey: String,
    torBoxKey: String,
    allDebridKey: String,
    premiumizeKey: String = "",
    engineMode: PlaybackEngineMode,
    lanCastAudioPhone: Boolean = true,
    subtitleStyle: SubtitleStyleConfig,
    downloadConfig: DownloadConfig,
    traktConnected: Boolean,
    traktUsername: String,
    simklConnected: Boolean,
    customLists: List<CustomListConfig>,
    activeProfile: HouseholdProfile,
    profileCount: Int,
    backdrop: Backdrop,
    onOpen: (SettingsDestination) -> Unit,
) {
    val totalPlugins = nuvioPlugins.size + cloudStreamPlugins.size
    val activePlugins = (if (nuvioPluginsEnabled) nuvioPlugins.count { it.enabled } else 0) +
        (if (cloudStreamEnabled) cloudStreamPlugins.count { it.enabled } else 0)
    val repoCount = remember(nuvioPlugins, cloudStreamPlugins) {
        (nuvioPlugins.map { it.repoUrl } + cloudStreamPlugins.map { it.repoUrl }).distinct().size
    }
    val activeDebridLabel = remember(torrServeUrl, realDebridKey, torBoxKey, allDebridKey, premiumizeKey) {
        buildList {
            if (torrServeUrl.isNotBlank()) add("TorrServe")
            if (realDebridKey.isNotBlank()) add("RD")
            if (torBoxKey.isNotBlank()) add("TorBox")
            if (allDebridKey.isNotBlank()) add("AllDebrid")
            if (premiumizeKey.isNotBlank()) add("Premiumize")
        }.joinToString(" · ").ifBlank { "Optional" }
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .verticalEdgeFade(topFade = 10.dp, bottomFade = 14.dp),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 118.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        item {
            Text("Settings", style = MaterialTheme.typography.headlineMedium, color = Color.White)
        }

        item {
            SettingsGroupSection(title = "Sync & Extensions", backdrop = backdrop) {
                SettingsHubTile(
                    icon = Icons.Rounded.Person,
                    iconTint = Color(activeProfile.avatarColorHex),
                    title = "Profile",
                    subtitle = "${activeProfile.name} · Watch stats, Taste DNA, Switch & Edit",
                    badge = activeProfile.name,
                    onClick = { onOpen(SettingsDestination.PROFILES) },
                )
                SettingsHairline()
                SettingsHubTile(
                    icon = Icons.Rounded.Sync,
                    iconTint = Color(0xFFFF4F6D),
                    title = "Trakt, Simkl & Lists",
                    subtitle = when {
                        traktConnected && simklConnected -> "Trakt (@${traktUsername.ifBlank { "user" }}) + Simkl + FluxWeb QR"
                        traktConnected -> "Trakt synced · Simkl, lists & FluxWeb QR"
                        simklConnected -> "Simkl synced · Trakt, lists & FluxWeb QR"
                        else -> "Trakt/Simkl sync, custom lists (${customLists.size}) & FluxWeb QR"
                    },
                    badge = if (traktConnected || simklConnected) "Synced" else "${customLists.size} Lists",
                    onClick = { onOpen(SettingsDestination.TRAKT) },
                )
                SettingsHairline()
                SettingsHubTile(
                    icon = Icons.Rounded.Extension,
                    iconTint = Color(0xFF6BC2FF),
                    title = "Addons",
                    subtitle = "Stremio catalogs, metadata & stream addons",
                    badge = "${addons.count { it.enabled }} active",
                    onClick = { onOpen(SettingsDestination.ADDONS) },
                )
                SettingsHairline()
                SettingsHubTile(
                    icon = Icons.Rounded.Code,
                    iconTint = Color(0xFF6EE7B7),
                    title = "Plugins",
                    subtitle = if (repoCount > 0) "$repoCount repos · $totalPlugins Nuvio & CloudStream plugins" else "Nuvio JS & CloudStream (.cs3) repositories",
                    badge = if (totalPlugins == 0) "0" else "$activePlugins active",
                    onClick = { onOpen(SettingsDestination.PLUGINS) },
                )
            }
        }

        item {
            SettingsGroupSection(title = "Appearance", backdrop = backdrop) {
                SettingsHubTile(
                    icon = Icons.Rounded.Palette,
                    iconTint = Color(0xFFF0ABFC),
                    title = "Appearance",
                    subtitle = "Liquid glass style, blur, opacity & enter animation",
                    badge = "Theme",
                    onClick = { onOpen(SettingsDestination.APPEARANCE) },
                )
            }
        }

        item {
            SettingsGroupSection(title = "Streaming & Playback", backdrop = backdrop) {
                SettingsHubTile(
                    icon = Icons.Rounded.Download,
                    iconTint = Color(0xFF6EE7B7),
                    title = "Downloads",
                    subtitle = if (downloadConfig.isConfigured) downloadConfig.directoryLabel else "Set folder, resolution & size limit",
                    badge = if (downloadConfig.isConfigured) downloadConfig.preferredResolution else "Setup",
                    onClick = { onOpen(SettingsDestination.DOWNLOADS) },
                )
                SettingsHairline()
                SettingsHubTile(
                    icon = Icons.Rounded.CloudQueue,
                    iconTint = Color(0xFFC4B5FD),
                    title = "Debrid & TorrServe",
                    subtitle = "Unlock raw P2P infoHash addons inside Flux",
                    badge = activeDebridLabel,
                    onClick = { onOpen(SettingsDestination.DEBRID) },
                )
                SettingsHairline()
                SettingsHubTile(
                    icon = Icons.Rounded.PlayCircleOutline,
                    iconTint = Color(0xFFFFB86C),
                    title = "Playback Engine",
                    subtitle = "Auto fallback between ExoPlayer & libmpv",
                    badge = when (engineMode) {
                        PlaybackEngineMode.AUTO -> "Auto"
                        PlaybackEngineMode.EXOPLAYER -> "ExoPlayer"
                        PlaybackEngineMode.LIBMPV -> "libmpv"
                        PlaybackEngineMode.VLC -> "VLC"
                    },
                    onClick = { onOpen(SettingsDestination.PLAYBACK) },
                )
                SettingsHairline()
                SettingsHubTile(
                    icon = Icons.Rounded.Cast,
                    iconTint = Color(0xFF93C5FD),
                    title = "Play in Browser",
                    subtitle = if (lanCastAudioPhone) {
                        "Watch on any device over local WiFi · phone-speaker audio"
                    } else {
                        "Watch on any device over local WiFi · device-speaker audio"
                    },
                    badge = if (lanCastAudioPhone) "Phone audio" else "Device audio",
                    onClick = { onOpen(SettingsDestination.FLUX_STREAM) },
                )
                SettingsHairline()
                SettingsHubTile(
                    icon = Icons.Rounded.Subtitles,
                    iconTint = Color(0xFF7CE7FF),
                    title = "Subtitles",
                    subtitle = "Font size, text color, background box & position",
                    badge = "${subtitleStyle.fontSizeSp.toInt()}sp",
                    onClick = { onOpen(SettingsDestination.SUBTITLES) },
                )
            }
        }

        item {
            SettingsGroupSection(title = "Scrapers & Diagnostics", backdrop = backdrop) {
                SettingsHubTile(
                    icon = Icons.Rounded.Dns,
                    iconTint = Color.White,
                    title = "Indexers & Self-Test",
                    subtitle = "HDHub4u, 4KHDHub overrides & live addon probe",
                    badge = "Inspect",
                    onClick = { onOpen(SettingsDestination.MIRRORS) },
                )
            }
        }

        item {
            SettingsGroupSection(title = "Legal & Privacy", backdrop = backdrop) {
                SettingsHubTile(
                    icon = Icons.Rounded.PrivacyTip,
                    iconTint = Color(0xFF6EE7B7),
                    title = "Legal & Privacy",
                    subtitle = "What is stored, what is sent & analytics opt-out",
                    badge = "Details",
                    onClick = { onOpen(SettingsDestination.LEGAL) },
                )
                SettingsHairline()
                SettingsHubTile(
                    icon = Icons.Rounded.Code,
                    iconTint = Color(0xFFC4B5FD),
                    title = "Developer",
                    subtitle = "Dwip Biswas · GitHub, Telegram, email & portfolio",
                    badge = "dwip-the-dev",
                    onClick = { onOpen(SettingsDestination.DEVELOPER) },
                )
                SettingsHairline()
                SettingsHubTile(
                    icon = Icons.Rounded.Description,
                    iconTint = Color(0xFF93C5FD),
                    title = "Credits & Licences",
                    subtitle = "Open-source libraries Flux is built on",
                    badge = "Credits",
                    onClick = { onOpen(SettingsDestination.CREDITS) },
                )
            }
        }

        item {
            BackupRestoreSection(backdrop = backdrop)
        }
    }
}
