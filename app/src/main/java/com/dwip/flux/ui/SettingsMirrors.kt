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

@Composable
internal fun MirrorsPanel(
    hdhubOverride: String,
    fourKOverride: String,
    ytsOverride: String = "",
    knabenOverride: String = "",
    framextvOverride: String = "",
    providerUrls: ProviderUrlOverrides = ProviderUrlOverrides(),
    diagnosticState: DiagnosticState,
    backdrop: Backdrop,
    onBack: () -> Unit,
    onSaveUrls: (String, String, String, String, String) -> Unit,
    onSaveProviderUrls: (String, String, String, String, String, String) -> Unit = { _, _, _, _, _, _ -> },
    onResetUrls: () -> Unit,
    onRunDiagnostics: () -> Unit,
) {
    val palette = LocalFluxPalette.current
    var hdhubText by remember(hdhubOverride) { mutableStateOf(hdhubOverride) }
    var fourkText by remember(fourKOverride) { mutableStateOf(fourKOverride) }
    var ytsText by remember(ytsOverride) { mutableStateOf(ytsOverride) }
    var knabenText by remember(knabenOverride) { mutableStateOf(knabenOverride) }
    var framextvText by remember(framextvOverride) { mutableStateOf(framextvOverride) }
    var movieboxText by remember(providerUrls.moviebox) { mutableStateOf(providerUrls.moviebox) }
    var castleText by remember(providerUrls.castle) { mutableStateOf(providerUrls.castle) }
    var anifamText by remember(providerUrls.anifam) { mutableStateOf(providerUrls.anifam) }
    var pikaText by remember(providerUrls.pikashow) { mutableStateOf(providerUrls.pikashow) }
    var mxText by remember(providerUrls.mxplayer) { mutableStateOf(providerUrls.mxplayer) }
    var serversText by remember(providerUrls.embedServers) { mutableStateOf(providerUrls.embedServers) }

    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedBorderColor = Color.White,
        unfocusedBorderColor = palette.border,
        focusedTextColor = Color.White,
        unfocusedTextColor = Color.White,
    )

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .verticalEdgeFade(topFade = 10.dp, bottomFade = 14.dp),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 118.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            SettingsSubHeader(title = "Indexers & Self-Test", backdrop = backdrop, onBack = onBack)
        }
        item {
            LiquidGlassCard(backdrop = backdrop, cornerRadius = 22.dp, lightweight = true) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    OutlinedTextField(
                        value = hdhubText,
                        onValueChange = { hdhubText = it },
                        label = { Text("HDHub4u Base URL") },
                        placeholder = { Text("https://new17.hdhub4u.cl") },
                        singleLine = true,
                        colors = fieldColors,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = fourkText,
                        onValueChange = { fourkText = it },
                        label = { Text("4KHDHub Base URL") },
                        placeholder = { Text("https://4khdhub.one") },
                        singleLine = true,
                        colors = fieldColors,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = ytsText,
                        onValueChange = { ytsText = it },
                        label = { Text("YTS Base URL") },
                        placeholder = { Text("https://yts.pw") },
                        singleLine = true,
                        colors = fieldColors,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = knabenText,
                        onValueChange = { knabenText = it },
                        label = { Text("Knaben API URL") },
                        placeholder = { Text("https://api.knaben.org") },
                        singleLine = true,
                        colors = fieldColors,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = framextvText,
                        onValueChange = { framextvText = it },
                        label = { Text("frameXTV API URL") },
                        placeholder = { Text("https://api.framextv.tech") },
                        singleLine = true,
                        colors = fieldColors,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    // New stream providers (blank = built-in host).
                    OutlinedTextField(
                        value = movieboxText,
                        onValueChange = { movieboxText = it },
                        label = { Text("MovieBox Web API") },
                        placeholder = { Text("https://h5-api.aoneroom.com") },
                        singleLine = true,
                        colors = fieldColors,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = castleText,
                        onValueChange = { castleText = it },
                        label = { Text("Castle API Host") },
                        placeholder = { Text("https://api.hwnou.com") },
                        singleLine = true,
                        colors = fieldColors,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = anifamText,
                        onValueChange = { anifamText = it },
                        label = { Text("AniFam Host") },
                        placeholder = { Text("https://anifam.net") },
                        singleLine = true,
                        colors = fieldColors,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = pikaText,
                        onValueChange = { pikaText = it },
                        label = { Text("PikaShow Host") },
                        placeholder = { Text("https://manoda.co") },
                        singleLine = true,
                        colors = fieldColors,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = mxText,
                        onValueChange = { mxText = it },
                        label = { Text("MX Player API Host") },
                        placeholder = { Text("https://api.mxplayer.in") },
                        singleLine = true,
                        colors = fieldColors,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = serversText,
                        onValueChange = { serversText = it },
                        label = { Text("Embed Servers List URL") },
                        placeholder = { Text("https://…/servers/list.json") },
                        singleLine = true,
                        colors = fieldColors,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    LiquidGlassButton(
                        onClick = {
                            onSaveProviderUrls(movieboxText, castleText, anifamText, pikaText, mxText, serversText)
                        },
                        backdrop = backdrop,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("Save Provider URLs", color = Color.White, fontWeight = FontWeight.SemiBold)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        LiquidGlassButton(
                            onClick = { onSaveUrls(hdhubText, fourkText, ytsText, knabenText, framextvText) },
                            backdrop = backdrop,
                            primaryWhite = true,
                            modifier = Modifier.weight(1f),
                        ) {
                            Text("Save & Reload", color = Color.Black, fontWeight = FontWeight.Bold)
                        }
                        LiquidGlassButton(
                            onClick = {
                                hdhubText = ""
                                fourkText = ""
                                ytsText = ""
                                knabenText = ""
                                framextvText = ""
                                onResetUrls()
                            },
                            backdrop = backdrop,
                        ) {
                            Text("Auto-Detect", color = Color.White)
                        }
                    }

                    LiquidGlassButton(
                        onClick = onRunDiagnostics,
                        backdrop = backdrop,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        if (diagnosticState.running) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = Color.White)
                        }
                        Text(
                            if (diagnosticState.running) "Running Live Check…" else "Run Live Addon & Scraper Self-Test",
                            color = Color.White,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }

                    if (diagnosticState.lines.isNotEmpty()) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(Color.Black.copy(alpha = 0.55f))
                                .padding(12.dp),
                        ) {
                            diagnosticState.lines.forEach { line ->
                                Text(
                                    text = line,
                                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                                    color = when {
                                        line.contains("OK") -> Color(0xFF6EE7B7)
                                        line.contains("FAIL") || line.contains("Error") -> Color(0xFFFF7A7A)
                                        else -> palette.textMuted
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
