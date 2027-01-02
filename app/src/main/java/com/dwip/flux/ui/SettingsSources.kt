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
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CloudQueue
import androidx.compose.material.icons.rounded.Close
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
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SourcesSection(
    sourceToggles: Map<String, Boolean>,
    onToggleSource: (String, Boolean) -> Unit,
    streamIncludeText: String = "",
    streamExcludeText: String = "",
    safeModeEnabled: Boolean = false,
    preferredSourceLabels: List<String> = emptyList(),
    enabledAddonNames: List<String> = emptyList(),
    onStreamFilterChange: (String, String) -> Unit = { _, _ -> },
    onSafeModeChange: (Boolean) -> Unit = {},
    onToggleSourcePreferred: (String, Boolean) -> Unit = { _, _ -> },
    appUpdateMessage: String? = null,
    appUpdateChecking: Boolean = false,
    onCheckForAppUpdate: () -> Unit = {},
    appUpdateVersion: String? = null,
    onShowUpdatePopup: () -> Unit = {},
    genericSites: List<Pair<String, String>>,
    onAddGenericSite: (String, String) -> Unit,
    onRemoveGenericSite: (String) -> Unit,
    backdrop: Backdrop,
) {
    val palette = LocalFluxPalette.current
    var siteNameText by rememberSaveable { mutableStateOf("") }
    var siteBaseUrlText by rememberSaveable { mutableStateOf("") }
    var siteUrlError by rememberSaveable { mutableStateOf<String?>(null) }
    var confirmRemoveSiteBase by remember { mutableStateOf<String?>(null) }
    // Stream-filter drafts, seeded from the persisted rules; saved explicitly.
    var includeText by remember(streamIncludeText) { mutableStateOf(streamIncludeText) }
    var excludeText by remember(streamExcludeText) { mutableStateOf(streamExcludeText) }
    val preferredSourceOptions = remember(enabledAddonNames) {
        (listOf("HDHub4u", "4KHDHub", "YTS", "Knaben", "Streambert", "Cinextma", "CinePro", "frameXTV", "VidSrc · MoonGetter") + enabledAddonNames)
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .distinctBy { it.lowercase() }
    }
    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedBorderColor = Color.White,
        unfocusedBorderColor = palette.border,
        focusedTextColor = Color.White,
        unfocusedTextColor = Color.White,
    )

    LiquidGlassCard(backdrop = backdrop, cornerRadius = 22.dp, lightweight = true) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text("Sources", style = MaterialTheme.typography.titleMedium, color = Color.White, fontWeight = FontWeight.Bold)

            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Internet Archive", style = MaterialTheme.typography.titleMedium, color = Color.White)
                    Text("Public-domain & community films", style = MaterialTheme.typography.bodySmall, color = palette.textMuted)
                }
                Spacer(modifier = Modifier.width(10.dp))
                LiquidGlassToggle(
                    checked = sourceToggles["archive"] ?: true,
                    onCheckedChange = { onToggleSource("archive", it) },
                    backdrop = backdrop,
                )
            }

            SettingsHairline()

            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("TMDB", style = MaterialTheme.typography.titleMedium, color = Color.White)
                    Text("Trending/discover metadata (needs TMDB API key)", style = MaterialTheme.typography.bodySmall, color = palette.textMuted)
                }
                Spacer(modifier = Modifier.width(10.dp))
                LiquidGlassToggle(
                    checked = sourceToggles["tmdb"] ?: false,
                    onCheckedChange = { onToggleSource("tmdb", it) },
                    backdrop = backdrop,
                )
            }

            SettingsHairline()

            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("YTS", style = MaterialTheme.typography.titleMedium, color = Color.White)
                    Text("Movie torrents via the YTS API (off by default)", style = MaterialTheme.typography.bodySmall, color = palette.textMuted)
                }
                Spacer(modifier = Modifier.width(10.dp))
                LiquidGlassToggle(
                    checked = sourceToggles["yts"] ?: false,
                    onCheckedChange = { onToggleSource("yts", it) },
                    backdrop = backdrop,
                )
            }

            SettingsHairline()

            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Knaben", style = MaterialTheme.typography.titleMedium, color = Color.White)
                    Text("Meta torrent search API — many trackers in one (off by default)", style = MaterialTheme.typography.bodySmall, color = palette.textMuted)
                }
                Spacer(modifier = Modifier.width(10.dp))
                LiquidGlassToggle(
                    checked = sourceToggles["knaben"] ?: false,
                    onCheckedChange = { onToggleSource("knaben", it) },
                    backdrop = backdrop,
                )
            }

            SettingsHairline()

            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Streambert", style = MaterialTheme.typography.titleMedium, color = Color.White)
                    Text("Embed providers via TMDB/IMDb ids, with static HLS extraction where exposed (off by default)", style = MaterialTheme.typography.bodySmall, color = palette.textMuted)
                }
                Spacer(modifier = Modifier.width(10.dp))
                LiquidGlassToggle(
                    checked = sourceToggles["streambert"] ?: false,
                    onCheckedChange = { onToggleSource("streambert", it) },
                    backdrop = backdrop,
                )
            }

            SettingsHairline()

            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Cinextma", style = MaterialTheme.typography.titleMedium, color = Color.White)
                    Text("16 embed providers keyed by TMDB id (off by default)", style = MaterialTheme.typography.bodySmall, color = palette.textMuted)
                }
                Spacer(modifier = Modifier.width(10.dp))
                LiquidGlassToggle(
                    checked = sourceToggles["cinextma"] ?: false,
                    onCheckedChange = { onToggleSource("cinextma", it) },
                    backdrop = backdrop,
                )
            }

            SettingsHairline()

            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("CinePro", style = MaterialTheme.typography.titleMedium, color = Color.White)
                    Text("VidSrc/VidRock direct streams keyed by TMDB id (off by default)", style = MaterialTheme.typography.bodySmall, color = palette.textMuted)
                }
                Spacer(modifier = Modifier.width(10.dp))
                LiquidGlassToggle(
                    checked = sourceToggles["cinepro"] ?: false,
                    onCheckedChange = { onToggleSource("cinepro", it) },
                    backdrop = backdrop,
                )
            }

            SettingsHairline()

            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("frameXTV", style = MaterialTheme.typography.titleMedium, color = Color.White)
                    Text("HLS streams via the frameXTV API keyed by TMDB id (off by default)", style = MaterialTheme.typography.bodySmall, color = palette.textMuted)
                }
                Spacer(modifier = Modifier.width(10.dp))
                LiquidGlassToggle(
                    checked = sourceToggles["framextv"] ?: false,
                    onCheckedChange = { onToggleSource("framextv", it) },
                    backdrop = backdrop,
                )
            }

            SettingsHairline()

            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Cinejoy", style = MaterialTheme.typography.titleMedium, color = Color.White)
                    Text("Cinejoy.pk HLS streams keyed by TMDB id (on by default)", style = MaterialTheme.typography.bodySmall, color = palette.textMuted)
                }
                Spacer(modifier = Modifier.width(10.dp))
                LiquidGlassToggle(
                    checked = sourceToggles["cinejoy"] ?: false,
                    onCheckedChange = { onToggleSource("cinejoy", it) },
                    backdrop = backdrop,
                )
            }

            SettingsHairline()

            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("VidSrc (MoonGetter)", style = MaterialTheme.typography.titleMedium, color = Color.White)
                    Text("VidSrc embeds keyed by TMDB id, resolved to direct streams via MoonGetter host extractors (off by default)", style = MaterialTheme.typography.bodySmall, color = palette.textMuted)
                }
                Spacer(modifier = Modifier.width(10.dp))
                LiquidGlassToggle(
                    checked = sourceToggles["vidsrc"] ?: false,
                    onCheckedChange = { onToggleSource("vidsrc", it) },
                    backdrop = backdrop,
                )
            }

            SettingsHairline()

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                var preferredMenuOpen by remember { mutableStateOf(false) }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text("Preferred sources", style = MaterialTheme.typography.titleMedium, color = Color.White)
                    if (preferredSourceLabels.isNotEmpty()) {
                        TextButton(
                            onClick = {
                                preferredSourceLabels.toList().forEach { onToggleSourcePreferred(it, false) }
                            },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                        ) {
                            Text("Clear (${preferredSourceLabels.size})", color = Color(0xFFFF8FA3), fontSize = 12.sp)
                        }
                    }
                }
                Text(
                    "Streams from selected sources are prioritized first.",
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.textMuted,
                )
                if (preferredSourceOptions.isEmpty()) {
                    Text("No sources available.", style = MaterialTheme.typography.bodySmall, color = palette.textMuted)
                } else {
                    val selectedOrdered = remember(preferredSourceOptions, preferredSourceLabels) {
                        preferredSourceOptions.filter { opt ->
                            preferredSourceLabels.any { it.equals(opt, ignoreCase = true) }
                        }
                    }
                    // Ranked chips: the order IS the priority (PreferredSources
                    // boosts in list order), so number them and make each chip
                    // tappable to drop it. The dropdown below only adds.
                    if (selectedOrdered.isNotEmpty()) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            selectedOrdered.forEachIndexed { idx, label ->
                                Row(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(100))
                                        .background(palette.accentVariant.copy(alpha = 0.22f))
                                        .border(0.75.dp, palette.accentVariant.copy(alpha = 0.55f), RoundedCornerShape(100))
                                        .clickable { onToggleSourcePreferred(label, false) }
                                        .padding(start = 10.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = "${idx + 1}. $label",
                                        color = Color.White,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Icon(
                                        imageVector = Icons.Rounded.Close,
                                        contentDescription = "Remove $label",
                                        tint = Color.White.copy(alpha = 0.75f),
                                        modifier = Modifier.size(13.dp),
                                    )
                                }
                            }
                        }
                    }
                    val summaryLabel = when {
                        selectedOrdered.isEmpty() -> "Add preferred sources…"
                        selectedOrdered.size <= 2 -> selectedOrdered.joinToString(", ")
                        else -> "${selectedOrdered.size} selected · ${selectedOrdered.take(2).joinToString(", ")}…"
                    }
                    Box(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(Color.White.copy(alpha = 0.08f))
                                .border(0.75.dp, Color.White.copy(alpha = 0.16f), RoundedCornerShape(14.dp))
                                .clickable { preferredMenuOpen = true }
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = summaryLabel,
                                color = if (selectedOrdered.isEmpty()) palette.textMuted else Color.White,
                                style = MaterialTheme.typography.bodyMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Icon(
                                imageVector = if (preferredMenuOpen) Icons.Rounded.KeyboardArrowUp else Icons.Rounded.KeyboardArrowDown,
                                contentDescription = "Toggle preferred sources menu",
                                tint = Color.White,
                            )
                        }
                        DropdownMenu(
                            expanded = preferredMenuOpen,
                            onDismissRequest = { preferredMenuOpen = false },
                            // Opaque surface: a translucent container made
                            // the menu see-through and unreadable over the
                            // settings list.
                            shape = RoundedCornerShape(18.dp),
                            containerColor = Color(0xFF141724),
                            tonalElevation = 8.dp,
                            shadowElevation = 18.dp,
                            modifier = Modifier.fillMaxWidth(0.78f),
                        ) {
                            // Polished menu: title + count, grouped sources,
                            // ranked selection states, and a footer action row.
                            Column(modifier = Modifier.padding(horizontal = 4.dp, vertical = 6.dp)) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 14.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Text(
                                        "Preferred sources",
                                        color = Color.White,
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold,
                                    )
                                    Text(
                                        "${selectedOrdered.size}/${preferredSourceOptions.size}",
                                        color = palette.accentVariant,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold,
                                    )
                                }
                                val builtIns = preferredSourceOptions.take(9)
                                val addons = preferredSourceOptions.drop(9)
                                @Composable
                                fun SourceGroup(title: String, labels: List<String>) {
                                    if (labels.isEmpty()) return
                                    Text(
                                        title.uppercase(),
                                        color = palette.textMuted,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold,
                                        style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 1.2.sp),
                                        modifier = Modifier.padding(start = 14.dp, end = 14.dp, top = 10.dp, bottom = 4.dp),
                                    )
                                    labels.forEach { label ->
                                        val selected = preferredSourceLabels.any { it.equals(label, ignoreCase = true) }
                                        val rank = selectedOrdered.indexOfFirst { it.equals(label, ignoreCase = true) }
                                        DropdownMenuItem(
                                            text = {
                                                Row(
                                                    modifier = Modifier.fillMaxWidth(),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.SpaceBetween,
                                                ) {
                                                    Text(
                                                        text = label,
                                                        color = if (selected) Color.White else Color.White.copy(alpha = 0.78f),
                                                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                                        style = MaterialTheme.typography.bodyMedium,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis,
                                                        modifier = Modifier.weight(1f),
                                                    )
                                                    if (selected) {
                                                        Spacer(modifier = Modifier.width(8.dp))
                                                        Row(
                                                            modifier = Modifier
                                                                .clip(RoundedCornerShape(50))
                                                                .background(palette.accentVariant.copy(alpha = 0.18f))
                                                                .padding(horizontal = 8.dp, vertical = 3.dp),
                                                            verticalAlignment = Alignment.CenterVertically,
                                                        ) {
                                                            Text(
                                                                text = "#${rank + 1}",
                                                                color = palette.accentVariant,
                                                                fontSize = 11.sp,
                                                                fontWeight = FontWeight.Bold,
                                                            )
                                                            Spacer(modifier = Modifier.width(4.dp))
                                                            Icon(
                                                                Icons.Rounded.Check,
                                                                contentDescription = "Selected",
                                                                tint = palette.accentVariant,
                                                                modifier = Modifier.size(14.dp),
                                                            )
                                                        }
                                                    }
                                                }
                                            },
                                            onClick = { onToggleSourcePreferred(label, !selected) },
                                        )
                                    }
                                }
                                SourceGroup("Built-in sources", builtIns)
                                SourceGroup("Add-ons", addons)
                                HorizontalDivider(
                                    color = Color.White.copy(alpha = 0.1f),
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp),
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    TextButton(onClick = {
                                        preferredSourceLabels.toList().forEach { onToggleSourcePreferred(it, false) }
                                        preferredMenuOpen = false
                                    }, modifier = Modifier.weight(1f)) {
                                        Text("Clear all", color = Color(0xFFFF8FA3), fontSize = 12.sp)
                                    }
                                    TextButton(onClick = { preferredMenuOpen = false }, modifier = Modifier.weight(1f)) {
                                        Text("Done", color = palette.accentVariant, fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                                    }
                                }
                            }
                        }
                    }
                }
            }

            SettingsHairline()

            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Safe Mode", style = MaterialTheme.typography.titleMedium, color = Color.White)
                    Text(
                        "Skip plugin/activity extensions that can crash — addons and indexers still work",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.textMuted,
                    )
                }
                Spacer(modifier = Modifier.width(10.dp))
                LiquidGlassToggle(
                    checked = safeModeEnabled,
                    onCheckedChange = onSafeModeChange,
                    backdrop = backdrop,
                )
            }

            SettingsHairline()

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Stream filters", style = MaterialTheme.typography.titleMedium, color = Color.White)
                Text(
                    "Comma-separated keywords matched against release names, quality and source. " +
                        "Include keeps only matching streams; exclude hides matching ones. Blank shows everything.",
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.textMuted,
                )
                OutlinedTextField(
                    value = includeText,
                    onValueChange = { includeText = it },
                    label = { Text("Include keywords") },
                    placeholder = { Text("e.g. 2160p, hevc") },
                    singleLine = true,
                    colors = fieldColors,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = excludeText,
                    onValueChange = { excludeText = it },
                    label = { Text("Exclude keywords") },
                    placeholder = { Text("e.g. cam, telecine") },
                    singleLine = true,
                    colors = fieldColors,
                    modifier = Modifier.fillMaxWidth(),
                )
                LiquidGlassButton(
                    onClick = { onStreamFilterChange(includeText, excludeText) },
                    backdrop = backdrop,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Save stream filters", color = Color.White, fontWeight = FontWeight.SemiBold)
                }
            }

            SettingsHairline()

            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("New episode alerts", style = MaterialTheme.typography.titleMedium, color = Color.White)
                    Text("Notify when episodes of watchlist/history series are released", style = MaterialTheme.typography.bodySmall, color = palette.textMuted)
                }
                Spacer(modifier = Modifier.width(10.dp))
                LiquidGlassToggle(
                    checked = sourceToggles["episode_notifs"] ?: true,
                    onCheckedChange = { onToggleSource("episode_notifs", it) },
                    backdrop = backdrop,
                )
            }

            SettingsHairline()

            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("App updates", style = MaterialTheme.typography.titleMedium, color = Color.White)
                    Text("Check GitHub releases for new Flux versions", style = MaterialTheme.typography.bodySmall, color = palette.textMuted)
                }
                Spacer(modifier = Modifier.width(10.dp))
                LiquidGlassToggle(
                    checked = sourceToggles["app_updates"] ?: true,
                    onCheckedChange = { onToggleSource("app_updates", it) },
                    backdrop = backdrop,
                )
            }

            SettingsHairline()

            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Beta updates", style = MaterialTheme.typography.titleMedium, color = Color.White)
                    Text("Include prerelease builds in update checks", style = MaterialTheme.typography.bodySmall, color = palette.textMuted)
                }
                Spacer(modifier = Modifier.width(10.dp))
                LiquidGlassToggle(
                    checked = sourceToggles["app_beta"] ?: true,
                    onCheckedChange = { onToggleSource("app_beta", it) },
                    backdrop = backdrop,
                )
            }

            LiquidGlassButton(
                onClick = onCheckForAppUpdate,
                backdrop = backdrop,
                primaryWhite = false,
                modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
            ) {
                if (appUpdateChecking) {
                    CircularProgressIndicator(color = Color.White, strokeWidth = 2.dp, modifier = Modifier.size(16.dp))
                }
                Text("Check for updates now", color = Color.White, fontWeight = FontWeight.SemiBold)
            }
            appUpdateMessage?.let { msg ->
                Text(
                    text = msg,
                    style = MaterialTheme.typography.bodySmall,
                    color = authStatusColor(msg),
                    modifier = Modifier.padding(top = 6.dp),
                )
            }
            if (appUpdateVersion != null) {
                LiquidGlassButton(
                    onClick = onShowUpdatePopup,
                    backdrop = backdrop,
                    primaryWhite = false,
                    modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
                ) {
                    Text("Download update v$appUpdateVersion", color = Color.White, fontWeight = FontWeight.Bold)
                }
            }

            SettingsHairline()

            Text(
                text = "Custom sites (WordPress): add any movie site URL with default layout detection.",
                style = MaterialTheme.typography.bodySmall,
                color = palette.textMuted,
            )

            genericSites.forEach { (siteName, siteBase) ->
                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(siteName, style = MaterialTheme.typography.bodyMedium, color = Color.White, fontWeight = FontWeight.SemiBold)
                        Text(siteBase, style = MaterialTheme.typography.labelSmall, color = palette.textMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    if (confirmRemoveSiteBase == siteBase) {
                        Text(
                            text = "Tap again to confirm",
                            style = MaterialTheme.typography.labelSmall,
                            color = Color(0xFFFF6B81),
                        )
                    }
                    IconButton(
                        onClick = {
                            if (confirmRemoveSiteBase == siteBase) {
                                confirmRemoveSiteBase = null
                                onRemoveGenericSite(siteBase)
                            } else {
                                confirmRemoveSiteBase = siteBase
                            }
                        },
                        modifier = Modifier.size(34.dp),
                    ) {
                        Icon(
                            Icons.Rounded.DeleteOutline,
                            contentDescription = if (confirmRemoveSiteBase == siteBase) "Tap again to confirm remove site" else "Remove site",
                            tint = palette.textMuted,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }

            OutlinedTextField(
                value = siteNameText,
                onValueChange = { siteNameText = it },
                label = { Text("Site name") },
                singleLine = true,
                colors = fieldColors,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = siteBaseUrlText,
                onValueChange = { siteBaseUrlText = it; siteUrlError = null },
                label = { Text("Base URL") },
                placeholder = { Text("https://example.com") },
                singleLine = true,
                colors = fieldColors,
                modifier = Modifier.fillMaxWidth(),
            )
            siteUrlError?.let { err ->
                Text(err, style = MaterialTheme.typography.bodySmall, color = Color(0xFFFF7A7A))
            }
            LiquidGlassButton(
                onClick = {
                    val base = siteBaseUrlText.trim()
                    if (!base.startsWith("http://", ignoreCase = true) && !base.startsWith("https://", ignoreCase = true)) {
                        siteUrlError = "Enter a base URL starting with http:// or https://"
                    } else {
                        siteUrlError = null
                        onAddGenericSite(siteNameText.trim().ifBlank { "Custom Site" }, base)
                        siteNameText = ""
                        siteBaseUrlText = ""
                    }
                },
                backdrop = backdrop,
                primaryWhite = true,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("Add site", color = Color.Black, fontWeight = FontWeight.Bold)
            }
        }
    }
}
