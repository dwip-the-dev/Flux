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
internal fun DownloadsSettingsPanel(
    config: DownloadConfig,
    backdrop: Backdrop,
    onBack: () -> Unit,
    onUpdate: (DownloadConfig) -> Unit,
) {
    val context = LocalContext.current
    val palette = LocalFluxPalette.current

    val treeLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                )
            }
            val label = uri.lastPathSegment?.substringAfter(':') ?: "Selected Folder"
            onUpdate(config.copy(downloadTreeUri = uri.toString(), directoryLabel = label))
        }
    }

    var notifGranted by remember {
        mutableStateOf(
            Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED,
        )
    }
    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        notifGranted = granted
    }

    val powerMgr = remember(context) { context.getSystemService(PowerManager::class.java) }
    var ignoringBattery by remember {
        mutableStateOf(
            Build.VERSION.SDK_INT < Build.VERSION_CODES.M ||
                powerMgr?.isIgnoringBatteryOptimizations(context.packageName) == true,
        )
    }

    // Slider drag state: only persist once via onValueChangeFinished (see Max File Size Limit).
    var maxSizeDragValue by remember { mutableStateOf<Float?>(null) }
    val displayedMaxSizeGb = maxSizeDragValue?.let { if (it < 1f) 0f else it } ?: config.maxSizeGb

    // The battery-optimization dialog is a separate activity: refresh on return (ON_RESUME),
    // as the read right after startActivity above always ran before the user answered.
    // No lifecycle-runtime-compose in deps (only lifecycle-runtime-ktx/viewmodel-compose);
    // same DisposableEffect pattern PlayerScreen uses for its LifecycleOwner.
    val lifecycleOwner = context as? LifecycleOwner
    DisposableEffect(lifecycleOwner, powerMgr) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                ignoringBattery = Build.VERSION.SDK_INT < Build.VERSION_CODES.M ||
                    powerMgr?.isIgnoringBatteryOptimizations(context.packageName) == true
                notifGranted = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                    ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
            }
        }
        lifecycleOwner?.lifecycle?.addObserver(observer)
        onDispose { lifecycleOwner?.lifecycle?.removeObserver(observer) }
    }

    val resolutions = listOf("Auto", "2160p", "1080p", "720p", "480p")

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .verticalEdgeFade(topFade = 10.dp, bottomFade = 14.dp),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 118.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            SettingsSubHeader(title = "Downloads", backdrop = backdrop, onBack = onBack)
        }

        item {
            LiquidGlassCard(backdrop = backdrop, cornerRadius = 22.dp, lightweight = true) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Download Directory", style = MaterialTheme.typography.titleMedium, color = Color.White)
                        Text(
                            text = if (config.isConfigured) "Saved to: ${config.directoryLabel}" else "Required before downloading movies or episodes.",
                            style = MaterialTheme.typography.bodySmall,
                            color = if (config.isConfigured) Color(0xFF6EE7B7) else Color(0xFFFFB86C),
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            LiquidGlassButton(
                                onClick = { treeLauncher.launch(null) },
                                backdrop = backdrop,
                                primaryWhite = true,
                                modifier = Modifier.weight(1f),
                            ) {
                                Icon(Icons.Rounded.FolderOpen, contentDescription = null, tint = Color.Black, modifier = Modifier.size(18.dp))
                                Text("Choose Folder", color = Color.Black, fontWeight = FontWeight.Bold)
                            }
                            LiquidGlassButton(
                                onClick = { onUpdate(config.copy(downloadTreeUri = "app_external", directoryLabel = "Android/Downloads/Flux")) },
                                backdrop = backdrop,
                                modifier = Modifier.weight(1f),
                            ) {
                                Text("App Downloads", color = Color.White, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }

                    SettingsHairline()

                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Preferred Resolution", style = MaterialTheme.typography.titleMedium, color = Color.White)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            resolutions.forEach { res ->
                                LiquidGlassChip(
                                    label = res,
                                    selected = config.preferredResolution == res,
                                    onClick = { onUpdate(config.copy(preferredResolution = res)) },
                                    backdrop = backdrop,
                                )
                            }
                        }
                    }

                    SettingsHairline()

                    Column {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Max File Size Limit", style = MaterialTheme.typography.titleMedium, color = Color.White)
                            Text(
                                text = if (displayedMaxSizeGb <= 0.5f) "Unlimited" else "${displayedMaxSizeGb.toInt()} GB",
                                style = MaterialTheme.typography.labelLarge,
                                color = palette.accent,
                            )
                        }
                        Slider(
                            value = maxSizeDragValue ?: config.maxSizeGb,
                            onValueChange = { maxSizeDragValue = it },
                            onValueChangeFinished = {
                                maxSizeDragValue?.let {
                                    onUpdate(config.copy(maxSizeGb = if (it < 1f) 0f else it))
                                }
                                maxSizeDragValue = null
                            },
                            valueRange = 0f..50f,
                            colors = SliderDefaults.colors(
                                thumbColor = Color.White,
                                activeTrackColor = Color.White,
                                inactiveTrackColor = Color.White.copy(alpha = 0.2f),
                            ),
                        )
                    }

                    SettingsHairline()

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Wi-Fi Only Downloads", style = MaterialTheme.typography.titleMedium, color = Color.White)
                            Text("Pause mobile data transfers automatically.", style = MaterialTheme.typography.bodySmall, color = palette.textMuted)
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        LiquidGlassToggle(
                            checked = config.wifiOnly,
                            onCheckedChange = { onUpdate(config.copy(wifiOnly = it)) },
                            backdrop = backdrop,
                        )
                    }

                    SettingsHairline()

                    Text("Background & Notifications Permissions", style = MaterialTheme.typography.titleMedium, color = Color.White)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        LiquidGlassButton(
                            onClick = {
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                    notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                }
                            },
                            backdrop = backdrop,
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(Icons.Rounded.NotificationsActive, contentDescription = null, tint = Color.White, modifier = Modifier.size(16.dp))
                            Text(if (notifGranted) "Notifications On" else "Allow Notifs", color = Color.White)
                        }
                        LiquidGlassButton(
                            onClick = {
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                                    runCatching {
                                        context.startActivity(
                                            Intent(
                                                Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                                                Uri.parse("package:${context.packageName}"),
                                            ),
                                        )
                                    }
                                    ignoringBattery = powerMgr?.isIgnoringBatteryOptimizations(context.packageName) == true
                                }
                            },
                            backdrop = backdrop,
                            modifier = Modifier.weight(1f),
                        ) {
                            Text(if (ignoringBattery) "Bg Allowed" else "Allow Background", color = Color.White)
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun InstalledRepoCard(
    repoName: String,
    repoUrl: String,
    plugins: List<NuvioPluginConfig>,
    backdrop: Backdrop,
    onRefresh: () -> Unit,
    onRemove: () -> Unit,
    onTogglePlugin: (String, Boolean) -> Unit,
) {
    val palette = LocalFluxPalette.current
    var expanded by rememberSaveable(repoUrl) { mutableStateOf(false) }
    var confirmRemove by remember(repoUrl) { mutableStateOf(false) }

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
                Text(
                    text = repoName,
                    style = MaterialTheme.typography.titleLarge,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = onRefresh, modifier = Modifier.size(34.dp)) {
                    Icon(Icons.Rounded.Refresh, contentDescription = "Refresh repo", tint = Color.White.copy(alpha = 0.85f), modifier = Modifier.size(18.dp))
                }
                Spacer(modifier = Modifier.width(4.dp))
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
                        contentDescription = if (confirmRemove) "Tap again to confirm delete repo" else "Delete repo",
                        tint = Color(0xFFFF6B81),
                        modifier = Modifier.size(18.dp),
                    )
                }
            }

            Text(
                text = repoUrl,
                style = MaterialTheme.typography.bodySmall,
                color = palette.textMuted,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    SmallBadge("${plugins.size} providers", Color.White.copy(alpha = 0.12f), Color.White)
                    SmallBadge("${plugins.count { it.enabled }} active", Color(0xFF1F4D36), Color(0xFF6EE7B7))
                }
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(100.dp))
                        .background(Color.White.copy(alpha = 0.08f))
                        .clickable { expanded = !expanded }
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = if (expanded) "Hide" else "Providers",
                        style = MaterialTheme.typography.labelMedium,
                        color = Color.White,
                    )
                    Spacer(modifier = Modifier.width(3.dp))
                    Icon(
                        imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }

            AnimatedVisibility(visible = expanded) {
                Column(
                    modifier = Modifier.padding(top = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    SettingsHairline()
                    plugins.forEach { plugin ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(plugin.name, style = MaterialTheme.typography.titleMedium, color = Color.White)
                                Text(
                                    text = plugin.supportedTypes.joinToString(" / "),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = palette.textMuted,
                                )
                            }
                            LiquidGlassToggle(
                                checked = plugin.enabled,
                                onCheckedChange = { onTogglePlugin(plugin.id, it) },
                                backdrop = backdrop,
                            )
                        }
                    }
                }
            }
        }
    }
}
