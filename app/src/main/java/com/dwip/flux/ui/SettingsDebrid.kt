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
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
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
internal fun DebridPanel(
    torrServeUrl: String,
    realDebridKey: String,
    torBoxKey: String,
    allDebridKey: String,
    premiumizeKey: String = "",
    onSavePremiumizeKey: (String) -> Unit = {},
    backdrop: Backdrop,
    onBack: () -> Unit,
    onSave: (String, String, String, String) -> Unit,
    onVerifyServiceKey: (String, String) -> Unit = { _, _ -> },
    debridVerifyMessage: String? = null,
    debridVerifyBusy: Boolean = false,
) {
    val palette = LocalFluxPalette.current
    var tsText by remember(torrServeUrl) { mutableStateOf(torrServeUrl) }
    var rdText by remember(realDebridKey) { mutableStateOf(realDebridKey) }
    var tbText by remember(torBoxKey) { mutableStateOf(torBoxKey) }
    var adText by remember(allDebridKey) { mutableStateOf(allDebridKey) }
    var pmText by remember(premiumizeKey) { mutableStateOf(premiumizeKey) }
    var savedMsg by remember { mutableStateOf(false) }
    var clearedMsg by remember { mutableStateOf(false) }
    var rdVisible by remember { mutableStateOf(false) }
    var tbVisible by remember { mutableStateOf(false) }
    var adVisible by remember { mutableStateOf(false) }
    var pmVisible by remember { mutableStateOf(false) }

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
            SettingsSubHeader(title = "Debrid & TorrServe", backdrop = backdrop, onBack = onBack)
        }
        item {
            LiquidGlassCard(backdrop = backdrop, cornerRadius = 22.dp, lightweight = true) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        "Configured Torrentio+Debrid links work without keys here. Add a TorrServe server URL or Debrid token to play raw P2P infoHash streams natively inside Flux.",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.textMuted,
                    )
                    OutlinedTextField(
                        value = tsText,
                        onValueChange = { tsText = it; savedMsg = false; clearedMsg = false },
                        label = { Text("TorrServe URL") },
                        placeholder = { Text("http://127.0.0.1:8090") },
                        singleLine = true,
                        colors = fieldColors,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = rdText,
                            onValueChange = { rdText = it; savedMsg = false; clearedMsg = false },
                            label = { Text("Real-Debrid API Token") },
                            placeholder = { Text("Bearer token") },
                            singleLine = true,
                            colors = fieldColors,
                            visualTransformation = if (rdVisible) VisualTransformation.None else PasswordVisualTransformation(),
                            trailingIcon = {
                                IconButton(onClick = { rdVisible = !rdVisible }) {
                                    Icon(
                                        imageVector = if (rdVisible) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                        contentDescription = if (rdVisible) "Hide Real-Debrid token" else "Show Real-Debrid token",
                                        tint = palette.textMuted,
                                    )
                                }
                            },
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = { onVerifyServiceKey("realdebrid", rdText) }, enabled = !debridVerifyBusy) {
                            Text(if (debridVerifyBusy) "Verifying…" else "Verify")
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = tbText,
                            onValueChange = { tbText = it; savedMsg = false; clearedMsg = false },
                            label = { Text("TorBox API Key") },
                            placeholder = { Text("Optional API key") },
                            singleLine = true,
                            colors = fieldColors,
                            visualTransformation = if (tbVisible) VisualTransformation.None else PasswordVisualTransformation(),
                            trailingIcon = {
                                IconButton(onClick = { tbVisible = !tbVisible }) {
                                    Icon(
                                        imageVector = if (tbVisible) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                        contentDescription = if (tbVisible) "Hide TorBox API key" else "Show TorBox API key",
                                        tint = palette.textMuted,
                                    )
                                }
                            },
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = { onVerifyServiceKey("torbox", tbText) }, enabled = !debridVerifyBusy) {
                            Text(if (debridVerifyBusy) "Verifying…" else "Verify")
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = adText,
                            onValueChange = { adText = it; savedMsg = false; clearedMsg = false },
                            label = { Text("AllDebrid API Key") },
                            placeholder = { Text("Optional API key") },
                            singleLine = true,
                            colors = fieldColors,
                            visualTransformation = if (adVisible) VisualTransformation.None else PasswordVisualTransformation(),
                            trailingIcon = {
                                IconButton(onClick = { adVisible = !adVisible }) {
                                    Icon(
                                        imageVector = if (adVisible) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                        contentDescription = if (adVisible) "Hide AllDebrid API key" else "Show AllDebrid API key",
                                        tint = palette.textMuted,
                                    )
                                }
                            },
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = { onVerifyServiceKey("alldebrid", adText) }, enabled = !debridVerifyBusy) {
                            Text(if (debridVerifyBusy) "Verifying…" else "Verify")
                        }
                    }
                    OutlinedTextField(
                        value = pmText,
                        onValueChange = { pmText = it; savedMsg = false; clearedMsg = false },
                        label = { Text("Premiumize API Key") },
                        placeholder = { Text("Optional API key") },
                        singleLine = true,
                        colors = fieldColors,
                        visualTransformation = if (pmVisible) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(onClick = { pmVisible = !pmVisible }) {
                                Icon(
                                    imageVector = if (pmVisible) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                    contentDescription = if (pmVisible) "Hide Premiumize API key" else "Show Premiumize API key",
                                    tint = palette.textMuted,
                                )
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    debridVerifyMessage?.let { msg ->
                        Text(msg, style = MaterialTheme.typography.bodySmall, color = authStatusColor(msg))
                    }
                    if (savedMsg) {
                        Text("Saved Debrid & TorrServe settings.", style = MaterialTheme.typography.bodySmall, color = Color(0xFF6EE7B7))
                    }
                    if (clearedMsg) {
                        Text(
                            "Cleared all Debrid & TorrServe settings, including the Premiumize key.",
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.textMuted,
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        LiquidGlassButton(
                            onClick = {
                                onSave(tsText, rdText, tbText, adText)
                                onSavePremiumizeKey(pmText)
                                savedMsg = true
                                clearedMsg = false
                            },
                            backdrop = backdrop,
                            primaryWhite = true,
                            modifier = Modifier.weight(1f),
                        ) {
                            Text("Save Settings", color = Color.Black, fontWeight = FontWeight.Bold)
                        }
                        LiquidGlassButton(
                            onClick = {
                                tsText = ""
                                rdText = ""
                                tbText = ""
                                adText = ""
                                pmText = ""
                                onSave("", "", "", "")
                                onSavePremiumizeKey("")
                                savedMsg = false
                                clearedMsg = true
                            },
                            backdrop = backdrop,
                        ) {
                            Text("Clear", color = Color.White)
                        }
                    }
                }
            }
        }
    }
}
