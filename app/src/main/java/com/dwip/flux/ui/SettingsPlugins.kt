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

@Composable
internal fun PluginsPanel(
    nuvioPlugins: List<NuvioPluginConfig>,
    nuvioPluginsEnabled: Boolean,
    nuvioGroupByRepo: Boolean,
    cloudStreamPlugins: List<CloudStreamPluginConfig>,
    cloudStreamEnabled: Boolean,
    addonInstallState: AddonInstallState,
    backdrop: Backdrop,
    onBack: () -> Unit,
    onInstallRepo: (String) -> Unit,
    onGlobalEnabledChange: (Boolean) -> Unit,
    onGroupByRepoChange: (Boolean) -> Unit,
    onRefreshRepo: (String) -> Unit,
    onRemoveRepo: (String) -> Unit,
    onTogglePlugin: (String, Boolean) -> Unit,
    onCloudStreamEnabledChange: (Boolean) -> Unit,
    onToggleCloudStreamPlugin: (String, Boolean) -> Unit,
    onRemoveCloudStreamRepo: (String) -> Unit,
) {
    val palette = LocalFluxPalette.current
    var repoUrlText by remember { mutableStateOf("") }
    // URL submitted for install; only cleared once the install state
    // reports success, so a failed install keeps the text for retry/edit.
    var pendingInstallUrl by remember { mutableStateOf<String?>(null) }
    var confirmRemoveCsRepoUrl by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(addonInstallState.busy, addonInstallState.message, addonInstallState.isError) {
        val pending = pendingInstallUrl ?: return@LaunchedEffect
        if (!addonInstallState.busy) {
            if (!addonInstallState.isError && addonInstallState.message != null && repoUrlText == pending) {
                repoUrlText = ""
            }
            pendingInstallUrl = null
        }
    }
    val canInstallRepo = repoUrlText.isNotBlank() && !addonInstallState.busy
    val groupedRepos = remember(nuvioPlugins) {
        nuvioPlugins.groupBy { it.repoUrl }.entries.toList()
    }
    val groupedCsRepos = remember(cloudStreamPlugins) {
        cloudStreamPlugins.groupBy { it.repoUrl }.entries.toList()
    }
    val hasYoruRepo = remember(nuvioPlugins) {
        nuvioPlugins.any { it.repoUrl.equals(StremioAddonClient.YORU_NUVIO_REPO, ignoreCase = true) }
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
                title = "Plugins",
                backdrop = backdrop,
                onBack = onBack,
            )
        }

        // Top Global Settings card matching Nuvio Plugins screenshot + CloudStream toggle
        item {
            LiquidGlassCard(backdrop = backdrop, cornerRadius = 22.dp, lightweight = true) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SmallBadge("${groupedRepos.size + groupedCsRepos.size} repos", Color.White.copy(alpha = 0.12f), Color.White)
                        SmallBadge("${nuvioPlugins.size} Nuvio", Color.White.copy(alpha = 0.12f), Color.White)
                        SmallBadge("${cloudStreamPlugins.size} CS3", Color(0xFF1F4D36), Color(0xFF6EE7B7))
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Enable plugin providers globally", style = MaterialTheme.typography.titleMedium, color = Color.White)
                            Text(
                                "Use local JS plugin providers during stream discovery.",
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.textMuted,
                            )
                        }
                        Spacer(modifier = Modifier.width(10.dp))
                        LiquidGlassToggle(
                            checked = nuvioPluginsEnabled,
                            onCheckedChange = onGlobalEnabledChange,
                            backdrop = backdrop,
                        )
                    }

                    SettingsHairline()

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Enable CloudStream (.cs3)", style = MaterialTheme.typography.titleMedium, color = Color.White)
                            Text(
                                "Execute installed CloudStream 3 extension repositories.",
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.textMuted,
                            )
                        }
                        Spacer(modifier = Modifier.width(10.dp))
                        LiquidGlassToggle(
                            checked = cloudStreamEnabled,
                            onCheckedChange = onCloudStreamEnabledChange,
                            backdrop = backdrop,
                        )
                    }

                    SettingsHairline()

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Group plugin providers by repository", style = MaterialTheme.typography.titleMedium, color = Color.White)
                            Text(
                                "In Streams, keep one top stream per provider source.",
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.textMuted,
                            )
                        }
                        Spacer(modifier = Modifier.width(10.dp))
                        LiquidGlassToggle(
                            checked = nuvioGroupByRepo,
                            onCheckedChange = onGroupByRepoChange,
                            backdrop = backdrop,
                        )
                    }
                }
            }
        }

        item {
            SettingsSectionLabel("Add Repository")
            Spacer(modifier = Modifier.height(8.dp))
            LiquidGlassCard(backdrop = backdrop, cornerRadius = 22.dp, lightweight = true) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    LiquidGlassSearchField(
                        value = repoUrlText,
                        onValueChange = { repoUrlText = it },
                        backdrop = backdrop,
                        placeholder = "Plugin manifest URL",
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Uri,
                            autoCorrectEnabled = false,
                            imeAction = androidx.compose.ui.text.input.ImeAction.Search,
                        ),
                        onSubmit = {
                            if (repoUrlText.isNotBlank() && !addonInstallState.busy) {
                                pendingInstallUrl = repoUrlText
                                onInstallRepo(repoUrlText)
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    LiquidGlassButton(
                        onClick = {
                            if (repoUrlText.isNotBlank() && !addonInstallState.busy) {
                                pendingInstallUrl = repoUrlText
                                onInstallRepo(repoUrlText)
                            }
                        },
                        backdrop = backdrop,
                        primaryWhite = canInstallRepo,
                        enabled = canInstallRepo,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        if (addonInstallState.busy) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = if (canInstallRepo) Color.Black else Color.White,
                            )
                        }
                        Text(
                            text = "Install Plugin Repository",
                            color = if (canInstallRepo) Color.Black else Color.White.copy(alpha = 0.72f),
                            fontWeight = FontWeight.SemiBold,
                        )
                    }

                    if (!hasYoruRepo) {
                        LiquidGlassChip(
                            label = "+ Install Yoru Nuvio Plugins",
                            selected = false,
                            onClick = { onInstallRepo(StremioAddonClient.YORU_NUVIO_REPO) },
                            backdrop = backdrop,
                        )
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
            SettingsSectionLabel("Installed Repositories")
        }

        if (groupedRepos.isEmpty() && groupedCsRepos.isEmpty()) {
            item {
                LiquidGlassCard(backdrop = backdrop, cornerRadius = 20.dp, lightweight = true) {
                    Text(
                        text = "No Nuvio or CloudStream repositories installed yet. Paste a manifest.json, repo.json, or .cs3 URL above.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = palette.textMuted,
                        modifier = Modifier.padding(16.dp),
                    )
                }
            }
        } else {
            items(groupedRepos, key = { it.key }) { (repoUrl, plugins) ->
                InstalledRepoCard(
                    repoName = plugins.firstOrNull()?.repoName ?: "Nuvio Repository",
                    repoUrl = repoUrl,
                    plugins = plugins,
                    backdrop = backdrop,
                    onRefresh = { onRefreshRepo(repoUrl) },
                    onRemove = { onRemoveRepo(repoUrl) },
                    onTogglePlugin = onTogglePlugin,
                )
            }
            if (groupedCsRepos.isNotEmpty()) {
                item {
                    SettingsSectionLabel("CloudStream (.cs3) Repositories")
                }
                items(groupedCsRepos, key = { "cs_${it.key}" }) { (repoUrl, plugins) ->
                    LiquidGlassCard(backdrop = backdrop, cornerRadius = 22.dp, lightweight = true) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = plugins.firstOrNull()?.repoName ?: "CloudStream Repo",
                                        style = MaterialTheme.typography.titleMedium,
                                        color = Color.White,
                                    )
                                    Text(
                                        text = "${plugins.size} plugins · $repoUrl",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = palette.textMuted,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                if (confirmRemoveCsRepoUrl == repoUrl) {
                                    Text(
                                        text = "Tap again to confirm",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = Color(0xFFFF6B81),
                                    )
                                }
                                IconButton(
                                    onClick = {
                                        if (confirmRemoveCsRepoUrl == repoUrl) {
                                            confirmRemoveCsRepoUrl = null
                                            onRemoveCloudStreamRepo(repoUrl)
                                        } else {
                                            confirmRemoveCsRepoUrl = repoUrl
                                        }
                                    },
                                ) {
                                    Icon(
                                        Icons.Rounded.DeleteOutline,
                                        contentDescription = if (confirmRemoveCsRepoUrl == repoUrl) "Tap again to confirm remove" else "Remove",
                                        tint = Color(0xFFFF6B81),
                                    )
                                }
                            }
                            plugins.forEach { cs ->
                                SettingsHairline()
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(cs.name, style = MaterialTheme.typography.titleSmall, color = Color.White)
                                        Text(
                                            text = "${cs.language.uppercase()} · ${cs.tvTypes.joinToString(", ")}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = palette.textMuted,
                                        )
                                    }
                                    LiquidGlassToggle(
                                        checked = cs.enabled,
                                        onCheckedChange = { onToggleCloudStreamPlugin(cs.id, it) },
                                        backdrop = backdrop,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
