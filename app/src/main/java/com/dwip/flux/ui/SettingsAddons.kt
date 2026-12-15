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
import androidx.compose.material.icons.rounded.CloudQueue
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.People
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PlayCircleOutline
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
import androidx.compose.runtime.LaunchedEffect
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AddonsPanel(
    addons: List<StremioAddonConfig>,
    addonInstallState: AddonInstallState,
    backdrop: Backdrop,
    onBack: () -> Unit,
    onInstallAddon: (String) -> Unit,
    onToggleAddon: (String, Boolean) -> Unit,
    onRefreshAddon: (String) -> Unit,
    onMoveAddonDown: (String) -> Unit,
    onRemoveAddon: (String) -> Unit,
    onResetAddons: () -> Unit,
) {
    val palette = LocalFluxPalette.current
    var addonUrlText by remember { mutableStateOf("") }
    // URL submitted for install; only cleared once the install state
    // reports success, so a failed install keeps the text for retry/edit.
    var pendingInstallUrl by remember { mutableStateOf<String?>(null) }
    var confirmResetAddons by remember { mutableStateOf(false) }
    LaunchedEffect(addonInstallState.busy, addonInstallState.message, addonInstallState.isError) {
        val pending = pendingInstallUrl ?: return@LaunchedEffect
        if (!addonInstallState.busy) {
            if (!addonInstallState.isError && addonInstallState.message != null && addonUrlText == pending) {
                addonUrlText = ""
            }
            pendingInstallUrl = null
        }
    }
    val canInstallAddon = addonUrlText.isNotBlank() && !addonInstallState.busy
    val activeCount = remember(addons) { addons.count { it.enabled } }
    val catalogCount = remember(addons) { addons.sumOf { it.catalogs.size } }
    val quickStremio = remember(addons) {
        StremioAddonClient.suggestedAddons.filter { sug ->
            sug.category != "Nuvio" &&
                addons.none { it.manifestUrl.equals(sug.manifestUrl, ignoreCase = true) }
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
            SettingsSubHeader(
                title = "Addons",
                backdrop = backdrop,
                onBack = onBack,
                trailing = {
                    LiquidGlassChip(
                        label = if (confirmResetAddons) "Tap again to confirm reset" else "Reset to defaults",
                        selected = confirmResetAddons,
                        onClick = {
                            if (confirmResetAddons) {
                                confirmResetAddons = false
                                onResetAddons()
                            } else {
                                confirmResetAddons = true
                            }
                        },
                        backdrop = backdrop,
                    )
                },
            )
        }

        item {
            SettingsSectionLabel("Overview")
            Spacer(modifier = Modifier.height(8.dp))
            LiquidGlassCard(backdrop = backdrop, cornerRadius = 22.dp, lightweight = true) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 18.dp, horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OverviewStat("${addons.size}", "Addons", Modifier.weight(1f))
                    VerticalStatDivider()
                    OverviewStat("$activeCount", "Active", Modifier.weight(1f))
                    VerticalStatDivider()
                    OverviewStat("$catalogCount", "Catalogs", Modifier.weight(1f))
                }
            }
        }

        item {
            SettingsSectionLabel("Add Addon")
            Spacer(modifier = Modifier.height(8.dp))
            LiquidGlassCard(backdrop = backdrop, cornerRadius = 22.dp, lightweight = true) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    LiquidGlassSearchField(
                        value = addonUrlText,
                        onValueChange = { addonUrlText = it },
                        backdrop = backdrop,
                        placeholder = "Addon URL (manifest.json or stremio://)",
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Uri,
                            autoCorrectEnabled = false,
                            imeAction = androidx.compose.ui.text.input.ImeAction.Search,
                        ),
                        onSubmit = {
                            if (addonUrlText.isNotBlank() && !addonInstallState.busy) {
                                pendingInstallUrl = addonUrlText
                                onInstallAddon(addonUrlText)
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    LiquidGlassButton(
                        onClick = {
                            if (addonUrlText.isNotBlank() && !addonInstallState.busy) {
                                pendingInstallUrl = addonUrlText
                                onInstallAddon(addonUrlText)
                            }
                        },
                        backdrop = backdrop,
                        primaryWhite = canInstallAddon,
                        enabled = canInstallAddon,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        if (addonInstallState.busy) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = if (canInstallAddon) Color.Black else Color.White,
                            )
                        }
                        Text(
                            text = "Install Addon",
                            color = if (canInstallAddon) Color.Black else Color.White.copy(alpha = 0.72f),
                            fontWeight = FontWeight.SemiBold,
                        )
                    }

                    if (quickStremio.isNotEmpty()) {
                        Text("Quick Add Stream & Catalog Addons", style = MaterialTheme.typography.labelMedium, color = palette.textMuted)
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            quickStremio.forEach { sug ->
                                LiquidGlassChip(
                                    label = "+ ${sug.name}",
                                    selected = false,
                                    onClick = { onInstallAddon(sug.manifestUrl) },
                                    backdrop = backdrop,
                                )
                            }
                        }
                    }

                    addonInstallState.message?.let { msg ->
                        Text(
                            text = msg,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (addonInstallState.isError) Color(0xFFFF7A7A) else Color(0xFF6EE7B7),
                        )
                    }
                }
            }
        }

        item {
            SettingsSectionLabel("Installed Addons")
        }

        if (addons.isEmpty()) {
            item {
                LiquidGlassCard(backdrop = backdrop, cornerRadius = 20.dp, lightweight = true) {
                    Text(
                        text = "No addons installed yet. Paste a manifest URL above to add your first addon.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = palette.textMuted,
                        modifier = Modifier.padding(16.dp),
                    )
                }
            }
        }

        items(addons, key = { it.id }) { addon ->
            InstalledAddonCard(
                addon = addon,
                backdrop = backdrop,
                onToggle = { onToggleAddon(addon.id, it) },
                onMoveDown = { onMoveAddonDown(addon.id) },
                onRefresh = { onRefreshAddon(addon.id) },
                onRemove = { onRemoveAddon(addon.id) },
            )
        }
    }
}

@Composable
internal fun InstalledAddonCard(
    addon: StremioAddonConfig,
    backdrop: Backdrop,
    onToggle: (Boolean) -> Unit,
    onMoveDown: () -> Unit,
    onRefresh: () -> Unit,
    onRemove: () -> Unit,
) {
    val palette = LocalFluxPalette.current
    var confirmRemove by remember(addon.id) { mutableStateOf(false) }
    val resourcesList = remember(addon) {
        buildList {
            if (addon.catalogs.isNotEmpty()) add("catalog")
            if (addon.supportsMeta) add("meta")
            if (addon.supportsStreams) add("stream")
        }
    }
    val typesSummary = remember(addon) {
        val t = (addon.streamTypes + addon.catalogs.map { it.type })
            .map { it.replaceFirstChar(Char::uppercase) }
            .distinct()
            .joinToString(" / ")
        val parts = buildList {
            if (t.isNotBlank()) add(t)
            if (resourcesList.isNotEmpty()) add(resourcesList.joinToString(", "))
            if (addon.streamIdPrefixes.isNotEmpty()) add(addon.streamIdPrefixes.joinToString(", "))
        }
        parts.joinToString(" • ")
    }

    LiquidGlassCard(backdrop = backdrop, cornerRadius = 22.dp, lightweight = true) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(Color.White.copy(alpha = 0.08f))
                        .border(0.7.dp, Color.White.copy(alpha = 0.16f), RoundedCornerShape(14.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    if (!addon.logo.isNullOrBlank()) {
                        AsyncImage(
                            model = addon.logo,
                            contentDescription = addon.name,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.Extension,
                            contentDescription = null,
                            tint = Color(0xFF6BC2FF),
                            modifier = Modifier.size(24.dp),
                        )
                    }
                }
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = addon.name,
                        style = MaterialTheme.typography.titleLarge,
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = addon.baseUrl.removePrefix("https://").removePrefix("http://").substringBefore("/"),
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.textMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                LiquidGlassToggle(
                    checked = addon.enabled,
                    onCheckedChange = onToggle,
                    backdrop = backdrop,
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onMoveDown, modifier = Modifier.size(34.dp)) {
                    Icon(Icons.Rounded.ArrowDownward, contentDescription = "Move down", tint = Color.White.copy(alpha = 0.85f), modifier = Modifier.size(18.dp))
                }
                Spacer(modifier = Modifier.width(6.dp))
                IconButton(onClick = onRefresh, modifier = Modifier.size(34.dp)) {
                    Icon(Icons.Rounded.Refresh, contentDescription = "Refresh", tint = Color.White.copy(alpha = 0.85f), modifier = Modifier.size(18.dp))
                }
                if (!addon.builtIn) {
                    Spacer(modifier = Modifier.width(6.dp))
                    if (confirmRemove) {
                        Text(
                            text = "Tap again to confirm",
                            style = MaterialTheme.typography.labelSmall,
                            color = Color(0xFFFF6B81),
                        )
                    }
                    IconButton(
                        onClick = {
                            if (confirmRemove) onRemove() else confirmRemove = true
                        },
                        modifier = Modifier.size(34.dp),
                    ) {
                        Icon(
                            Icons.Rounded.DeleteOutline,
                            contentDescription = if (confirmRemove) "Tap again to confirm delete" else "Delete",
                            tint = Color(0xFFFF6B81),
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }

            SettingsHairline()

            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                SmallBadge(
                    text = if (addon.enabled) "Active" else "Paused",
                    background = if (addon.enabled) Color.White.copy(alpha = 0.14f) else Color.White.copy(alpha = 0.06f),
                    contentColor = Color.White,
                )
                SmallBadge(
                    text = "${resourcesList.size.coerceAtLeast(1)} resources",
                    background = Color.White.copy(alpha = 0.10f),
                    contentColor = palette.textMuted,
                )
                SmallBadge(
                    text = "${addon.catalogs.size} catalogs",
                    background = Color.White.copy(alpha = 0.10f),
                    contentColor = palette.textMuted,
                )
                if (addon.supportsStreams) {
                    SmallBadge("Streams", Color(0xFF1F4D36), Color(0xFF6EE7B7))
                }
            }

            if (addon.description.isNotBlank()) {
                Text(
                    text = addon.description,
                    style = MaterialTheme.typography.bodyMedium,
                    color = Color.White.copy(alpha = 0.78f),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (typesSummary.isNotBlank()) {
                Text(
                    text = typesSummary,
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.textMuted,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
