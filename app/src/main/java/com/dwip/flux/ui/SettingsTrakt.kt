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

/**
 * Opens the Trakt authorize URL in Chrome when present, else the
 * system browser (plain ACTION_VIEW, mirroring Nuvio's
 * LocalUriHandler approach). The OAuth redirect returns to the app
 * via the `flux://trakt-auth` deep link.
 */
internal fun launchTraktAuthInBrowser(context: android.content.Context, url: String) {
    val uri = Uri.parse(url)
    val chromeLaunched = runCatching {
        context.startActivity(
            Intent(Intent.ACTION_VIEW, uri).apply { setPackage("com.android.chrome") }
        )
        true
    }.getOrDefault(false)
    if (!chromeLaunched) {
        runCatching {
            context.startActivity(Intent(Intent.ACTION_VIEW, uri))
        }
    }
}

@Composable
internal fun TraktPanel(
    clientId: String,
    clientSecret: String,
    username: String,
    connected: Boolean,
    deviceCode: TraktDeviceCode?,
    busy: Boolean,
    statusMessage: String?,
    simklClientId: String,
    simklConnected: Boolean,
    simklPinCode: SimklPinCode?,
    simklBusy: Boolean,
    simklStatusMessage: String?,
    customLists: List<CustomListConfig>,
    tmdbApiKey: String,
    auddApiToken: String,
    activeProfileId: String,
    backdrop: Backdrop,
    onBack: () -> Unit,
    onStartAuth: (String, String) -> Unit,
    onConnectToken: (String, String, String) -> Unit,
    onConnectOneTap: () -> Unit,
    onPrepareTraktBrowserAuth: (String, String) -> String? = { _, _ -> null },
    onSyncNow: () -> Unit,
    onDisconnect: () -> Unit,
    onStartSimklAuth: (String) -> Unit,
    onConnectSimklToken: (String, String) -> Unit,
    onSyncSimklNow: () -> Unit,
    onDisconnectSimkl: () -> Unit,
    onAddCustomList: (String, CustomListProvider, String) -> Unit,
    onRemoveCustomList: (String) -> Unit,
    onRefreshCustomLists: () -> Unit,
    onSaveTmdbAndAuddKeys: (String, String) -> Unit,
    onStartStremioLinkLogin: () -> Unit = {},
    onCancelStremioLinkLogin: () -> Unit = {},
    stremioLinkBusy: Boolean = false,
    stremioLinkCode: String? = null,
    stremioCoreConnected: Boolean = false,
    stremioCoreEmail: String = "",
    stremioCoreBusy: Boolean = false,
    onSyncStremioNow: () -> Unit = {},
    onDisconnectStremioCore: () -> Unit = {},
    appUpdateMessage: String? = null,
    appUpdateChecking: Boolean = false,
    onCheckForAppUpdate: () -> Unit = {},
    appUpdateVersion: String? = null,
    onShowUpdatePopup: () -> Unit = {},
    onLoginAniListToken: (String) -> Unit = {},
    stremioCoreMessage: String? = null,
    anilistMessage: String? = null,
    sourceToggles: Map<String, Boolean> = emptyMap(),
    onToggleSource: (String, Boolean) -> Unit = { _, _ -> },
    streamIncludeText: String = "",
    streamExcludeText: String = "",
    safeModeEnabled: Boolean = false,
    preferredSourceLabels: List<String> = emptyList(),
    enabledAddonNames: List<String> = emptyList(),
    onStreamFilterChange: (String, String) -> Unit = { _, _ -> },
    onSafeModeChange: (Boolean) -> Unit = {},
    onToggleSourcePreferred: (String, Boolean) -> Unit = { _, _ -> },
    genericSites: List<Pair<String, String>> = emptyList(),
    onAddGenericSite: (String, String) -> Unit = { _, _ -> },
    onRemoveGenericSite: (String) -> Unit = {},
    onOpenQrScanner: () -> Unit = {},
) {
    val context = LocalContext.current
    val palette = LocalFluxPalette.current
    var idText by remember(clientId) { mutableStateOf(clientId) }
    var secretText by remember(clientSecret) { mutableStateOf(clientSecret) }
    var tokenText by remember(activeProfileId) { mutableStateOf("") }
    var simklIdText by remember(simklClientId) { mutableStateOf(simklClientId) }
    var simklTokenText by remember(activeProfileId) { mutableStateOf("") }
    var newListProvider by remember { mutableStateOf(CustomListProvider.LETTERBOXD) }
    var newListTitle by remember { mutableStateOf("") }
    var newListUrl by remember { mutableStateOf("") }
    var tmdbKeyText by remember(tmdbApiKey) { mutableStateOf(tmdbApiKey) }
    var auddTokenText by remember(auddApiToken) { mutableStateOf(auddApiToken) }
    var metaSavedHint by remember { mutableStateOf(false) }
    var traktCardOpen by remember { mutableStateOf(false) }
    var traktManualOpen by remember { mutableStateOf(false) }
    var simklCardOpen by remember { mutableStateOf(false) }
    var simklManualOpen by remember { mutableStateOf(false) }
    var simklSecretText by remember(activeProfileId) { mutableStateOf("") }
    var simklWebAuthOpen by remember { mutableStateOf(false) }
    var simklWebAuthError by remember(activeProfileId) { mutableStateOf<String?>(null) }
    var traktBrowserError by remember(activeProfileId) { mutableStateOf<String?>(null) }
    var anilistTokenText by remember(activeProfileId) { mutableStateOf("") }
    var traktSecretVisible by remember { mutableStateOf(false) }
    var traktTokenVisible by remember { mutableStateOf(false) }
    var simklSecretVisible by remember { mutableStateOf(false) }
    var simklTokenVisible by remember { mutableStateOf(false) }
    var tmdbKeyVisible by remember { mutableStateOf(false) }
    var auddTokenVisible by remember { mutableStateOf(false) }
    var anilistTokenVisible by remember { mutableStateOf(false) }
    var confirmRemoveListId by remember { mutableStateOf<String?>(null) }
    var listsCardOpen by remember { mutableStateOf(false) }
    var keysCardOpen by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    if (simklWebAuthOpen) {
        SimklWebAuthDialog(
            clientId = simklIdText,
            onCodeCaptured = { code ->
                simklWebAuthOpen = false
                simklWebAuthError = null
                scope.launch {
                    runCatching {
                        val res = Http.request(
                            url = SimklAndListsClient.TOKEN_ENDPOINT,
                            method = "POST",
                            body = SimklAndListsClient.exchangeCodePayload(simklIdText, simklSecretText, code),
                            contentType = "application/json",
                        )
                        val token = SimklAndListsClient.parseTokenResponse(res.body)
                        if (token.isNullOrBlank()) error("Simkl sign-in failed (HTTP ${res.code}). Please try again.")
                        token
                    }.onSuccess { token ->
                        onConnectSimklToken(simklIdText, token)
                    }.onFailure { err ->
                        simklWebAuthError = err.message ?: "Simkl sign-in failed. Please try again."
                    }
                }
            },
            onDismiss = { simklWebAuthOpen = false },
        )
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
            SettingsSubHeader(title = "Trakt, Simkl & Lists", backdrop = backdrop, onBack = onBack)
        }

        // Card 1: Trakt (folded by default)
        item {
            TraktCardSection(
                connected = connected,
                username = username,
                busy = busy,
                statusMessage = statusMessage,
                deviceCode = deviceCode,
                backdrop = backdrop,
                palette = palette,
                context = context,
                traktCardOpen = traktCardOpen,
                onTraktCardOpenChange = { traktCardOpen = it },
                traktManualOpen = traktManualOpen,
                onTraktManualOpenChange = { traktManualOpen = it },
                idText = idText,
                onIdTextChange = { idText = it },
                secretText = secretText,
                onSecretTextChange = { secretText = it },
                tokenText = tokenText,
                onTokenTextChange = { tokenText = it },
                traktSecretVisible = traktSecretVisible,
                onTraktSecretVisibleChange = { traktSecretVisible = it },
                traktTokenVisible = traktTokenVisible,
                onTraktTokenVisibleChange = { traktTokenVisible = it },
                traktBrowserError = traktBrowserError,
                onTraktBrowserErrorChange = { traktBrowserError = it },
                onPrepareTraktBrowserAuth = onPrepareTraktBrowserAuth,
                onStartAuth = onStartAuth,
                onConnectToken = onConnectToken,
                onConnectOneTap = onConnectOneTap,
                onSyncNow = onSyncNow,
                onDisconnect = onDisconnect,
            )
        }

        // Card 2: Simkl Two-Way Sync (folded by default)
        item {
            SimklCardSection(
                simklConnected = simklConnected,
                simklBusy = simklBusy,
                simklStatusMessage = simklStatusMessage,
                simklPinCode = simklPinCode,
                backdrop = backdrop,
                palette = palette,
                simklCardOpen = simklCardOpen,
                onSimklCardOpenChange = { simklCardOpen = it },
                simklManualOpen = simklManualOpen,
                onSimklManualOpenChange = { simklManualOpen = it },
                simklIdText = simklIdText,
                onSimklIdTextChange = { simklIdText = it },
                simklSecretText = simklSecretText,
                onSimklSecretTextChange = { simklSecretText = it },
                simklTokenText = simklTokenText,
                onSimklTokenTextChange = { simklTokenText = it },
                simklSecretVisible = simklSecretVisible,
                onSimklSecretVisibleChange = { simklSecretVisible = it },
                simklTokenVisible = simklTokenVisible,
                onSimklTokenVisibleChange = { simklTokenVisible = it },
                simklWebAuthError = simklWebAuthError,
                onSimklWebAuthErrorChange = { simklWebAuthError = it },
                onSimklWebAuthOpenChange = { simklWebAuthOpen = it },
                onStartSimklAuth = onStartSimklAuth,
                onConnectSimklToken = onConnectSimklToken,
                onSyncSimklNow = onSyncSimklNow,
                onDisconnectSimkl = onDisconnectSimkl,
            )
        }

        // Card 2b: Stremio Account (optional core sync)
        item {
            LiquidGlassCard(backdrop = backdrop, cornerRadius = 22.dp, lightweight = true) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text("Stremio Account", style = MaterialTheme.typography.titleMedium, color = Color.White, fontWeight = FontWeight.Bold)
                    Text("Syncs watchlist/progress (optional)", style = MaterialTheme.typography.labelSmall, color = palette.textMuted)
                    if (stremioCoreConnected) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = if (stremioCoreEmail.isNotBlank()) "Connected as ${stremioCoreEmail}" else "Connected to Stremio",
                                style = MaterialTheme.typography.bodyMedium,
                                color = Color(0xFF6EE7B7),
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(onClick = onDisconnectStremioCore) {
                                Text("Disconnect", color = Color(0xFFFF8FA3))
                            }
                        }
                        LiquidGlassButton(
                            onClick = { if (!stremioCoreBusy) onSyncStremioNow() },
                            backdrop = backdrop,
                            primaryWhite = true,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = if (stremioCoreBusy) "Syncing Stremio…" else "Sync Now (2-Way)",
                                color = Color.Black,
                                fontWeight = FontWeight.Bold,
                                textAlign = TextAlign.Center,
                            )
                        }
                    }
                    if (!stremioCoreConnected) {
                        if (stremioLinkBusy) {
                            LiquidGlassButton(onClick = {}, backdrop = backdrop, primaryWhite = false, modifier = Modifier.fillMaxWidth()) {
                                Text(
                                    text = "Waiting for Stremio sign-in…",
                                    color = Color.White,
                                    fontWeight = FontWeight.SemiBold,
                                    textAlign = TextAlign.Center,
                                )
                            }
                            Text(
                                text = "Finish logging in at stremio.com in your browser" +
                                    (stremioLinkCode?.let { " (code $it)" } ?: "") +
                                    ", then return here — this screen updates automatically.",
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.textMuted,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            TextButton(onClick = onCancelStremioLinkLogin, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                                Text("Cancel sign-in", color = Color(0xFFFF8FA3))
                            }
                        } else {
                            LiquidGlassButton(onClick = onStartStremioLinkLogin, backdrop = backdrop, primaryWhite = true, modifier = Modifier.fillMaxWidth()) {
                                Text("Sign in with Stremio", color = Color.Black, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
                            }
                            Text(
                                "Opens stremio.com in your browser — no password needed in Flux.",
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.textMuted,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                    stremioCoreMessage?.let { msg ->
                        Text(msg, style = MaterialTheme.typography.bodySmall, color = authStatusColor(msg))
                    }
                }
            }
        }

        // Card 2c: AniList token (optional)
        item {
            LiquidGlassCard(backdrop = backdrop, cornerRadius = 22.dp, lightweight = true) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text("AniList", style = MaterialTheme.typography.titleMedium, color = Color.White, fontWeight = FontWeight.Bold)
                    Text("Get your token at anilist.co/settings/apps (create an API token for personal use).", style = MaterialTheme.typography.labelSmall, color = palette.textMuted)
                    val fieldColors = OutlinedTextFieldDefaults.colors(focusedBorderColor = Color.White, unfocusedBorderColor = palette.border, focusedTextColor = Color.White, unfocusedTextColor = Color.White)
                    OutlinedTextField(
                        value = anilistTokenText,
                        onValueChange = { anilistTokenText = it },
                        label = { Text("AniList Access Token") },
                        singleLine = true,
                        colors = fieldColors,
                        visualTransformation = if (anilistTokenVisible) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(onClick = { anilistTokenVisible = !anilistTokenVisible }) {
                                Icon(
                                    imageVector = if (anilistTokenVisible) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                    contentDescription = if (anilistTokenVisible) "Hide AniList Access Token" else "Show AniList Access Token",
                                    tint = palette.textMuted,
                                )
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    LiquidGlassButton(onClick = { onLoginAniListToken(anilistTokenText) }, backdrop = backdrop, modifier = Modifier.fillMaxWidth()) {
                        Text("Save AniList token", color = Color.White, fontWeight = FontWeight.SemiBold)
                    }
                    anilistMessage?.let { msg ->
                        Text(msg, style = MaterialTheme.typography.bodySmall, color = authStatusColor(msg))
                    }
                }
            }
        }

        // Card 2d: Sources
        item {
            SourcesSection(
                sourceToggles = sourceToggles,
                onToggleSource = onToggleSource,
                streamIncludeText = streamIncludeText,
                streamExcludeText = streamExcludeText,
                safeModeEnabled = safeModeEnabled,
                preferredSourceLabels = preferredSourceLabels,
                enabledAddonNames = enabledAddonNames,
                onStreamFilterChange = onStreamFilterChange,
                onSafeModeChange = onSafeModeChange,
                onToggleSourcePreferred = onToggleSourcePreferred,
                appUpdateMessage = appUpdateMessage,
                appUpdateChecking = appUpdateChecking,
                onCheckForAppUpdate = onCheckForAppUpdate,
                appUpdateVersion = appUpdateVersion,
                onShowUpdatePopup = onShowUpdatePopup,
                genericSites = genericSites,
                onAddGenericSite = onAddGenericSite,
                onRemoveGenericSite = onRemoveGenericSite,
                backdrop = backdrop,
            )
        }

        // Card 3: Custom Lists -> Home Screen Rows (folded by default)
        item {
            LiquidGlassCard(
                backdrop = backdrop,
                cornerRadius = 22.dp,
                lightweight = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(22.dp)),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { listsCardOpen = !listsCardOpen },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Custom Lists on Home (${customLists.size})", style = MaterialTheme.typography.titleMedium, color = Color.White, fontWeight = FontWeight.Bold)
                            Text("Trakt, Simkl & Letterboxd custom carousels", style = MaterialTheme.typography.labelSmall, color = palette.textMuted)
                        }
                        Icon(if (listsCardOpen) Icons.Rounded.KeyboardArrowUp else Icons.Rounded.KeyboardArrowDown, contentDescription = null, tint = Color.White)
                    }

                    AnimatedVisibility(visible = listsCardOpen) {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            if (customLists.isNotEmpty()) {
                                LiquidGlassChip(label = "Refresh Home Lists", selected = false, onClick = onRefreshCustomLists, backdrop = backdrop)
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                CustomListProvider.entries.forEach { p ->
                                    LiquidGlassChip(label = p.label, selected = newListProvider == p, onClick = { newListProvider = p }, backdrop = backdrop)
                                }
                            }
                            val fieldColors = OutlinedTextFieldDefaults.colors(focusedBorderColor = Color.White, unfocusedBorderColor = palette.border, focusedTextColor = Color.White, unfocusedTextColor = Color.White)
                            OutlinedTextField(value = newListTitle, onValueChange = { newListTitle = it }, label = { Text("Home Row Title") }, singleLine = true, colors = fieldColors, modifier = Modifier.fillMaxWidth())
                            OutlinedTextField(value = newListUrl, onValueChange = { newListUrl = it }, label = { Text("List URL or slug") }, singleLine = true, colors = fieldColors, modifier = Modifier.fillMaxWidth())
                            LiquidGlassButton(
                                onClick = {
                                    if (newListUrl.isNotBlank()) {
                                        onAddCustomList(newListTitle, newListProvider, newListUrl)
                                        newListTitle = ""
                                        newListUrl = ""
                                    }
                                },
                                backdrop = backdrop,
                                primaryWhite = true,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text("Import List to Home", color = Color.Black, fontWeight = FontWeight.Bold)
                            }
                            customLists.forEach { cl ->
                                SettingsHairline()
                                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(cl.title, style = MaterialTheme.typography.bodyMedium, color = Color.White, fontWeight = FontWeight.SemiBold)
                                        Text("${cl.provider.label} · ${cl.urlOrSlug}", style = MaterialTheme.typography.labelSmall, color = palette.textMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                    if (confirmRemoveListId == cl.id) {
                                        Text(
                                            text = "Tap again to confirm",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = Color(0xFFFF6B81),
                                        )
                                    }
                                    IconButton(
                                        onClick = {
                                            if (confirmRemoveListId == cl.id) {
                                                confirmRemoveListId = null
                                                onRemoveCustomList(cl.id)
                                            } else {
                                                confirmRemoveListId = cl.id
                                            }
                                        },
                                    ) {
                                        Icon(
                                            Icons.Rounded.DeleteOutline,
                                            contentDescription = if (confirmRemoveListId == cl.id) "Tap again to confirm delete list" else "Delete list",
                                            tint = palette.textMuted,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // Card 4: Optional TMDB API & Song Fingerprint Keys (folded by default)
        item {
            LiquidGlassCard(
                backdrop = backdrop,
                cornerRadius = 22.dp,
                lightweight = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(22.dp)),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { keysCardOpen = !keysCardOpen },
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("TMDB & AudD Keys (Optional)", style = MaterialTheme.typography.titleMedium, color = Color.White, fontWeight = FontWeight.Bold)
                            Text("Optional advanced cast credits & audio recognition keys", style = MaterialTheme.typography.labelSmall, color = palette.textMuted)
                        }
                        Icon(if (keysCardOpen) Icons.Rounded.KeyboardArrowUp else Icons.Rounded.KeyboardArrowDown, contentDescription = null, tint = Color.White)
                    }
                    AnimatedVisibility(visible = keysCardOpen) {
                        val fieldColors = OutlinedTextFieldDefaults.colors(focusedBorderColor = Color.White, unfocusedBorderColor = palette.border, focusedTextColor = Color.White, unfocusedTextColor = Color.White)
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            OutlinedTextField(
                                value = tmdbKeyText,
                                onValueChange = { tmdbKeyText = it; metaSavedHint = false },
                                label = { Text("TMDB API Key (optional)") },
                                singleLine = true,
                                colors = fieldColors,
                                visualTransformation = if (tmdbKeyVisible) VisualTransformation.None else PasswordVisualTransformation(),
                                trailingIcon = {
                                    IconButton(onClick = { tmdbKeyVisible = !tmdbKeyVisible }) {
                                        Icon(
                                            imageVector = if (tmdbKeyVisible) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                            contentDescription = if (tmdbKeyVisible) "Hide TMDB API Key" else "Show TMDB API Key",
                                            tint = palette.textMuted,
                                        )
                                    }
                                },
                                modifier = Modifier.fillMaxWidth(),
                            )
                            OutlinedTextField(
                                value = auddTokenText,
                                onValueChange = { auddTokenText = it; metaSavedHint = false },
                                label = { Text("AudD Song API Token (optional)") },
                                singleLine = true,
                                colors = fieldColors,
                                visualTransformation = if (auddTokenVisible) VisualTransformation.None else PasswordVisualTransformation(),
                                trailingIcon = {
                                    IconButton(onClick = { auddTokenVisible = !auddTokenVisible }) {
                                        Icon(
                                            imageVector = if (auddTokenVisible) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                            contentDescription = if (auddTokenVisible) "Hide AudD Song API Token" else "Show AudD Song API Token",
                                            tint = palette.textMuted,
                                        )
                                    }
                                },
                                modifier = Modifier.fillMaxWidth(),
                            )
                            LiquidGlassButton(onClick = { onSaveTmdbAndAuddKeys(tmdbKeyText, auddTokenText); metaSavedHint = true }, backdrop = backdrop, primaryWhite = true, modifier = Modifier.fillMaxWidth()) {
                                Text(if (metaSavedHint) "Keys Saved ✓" else "Save API Keys", color = Color.Black, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }
        }

        // Card 5: FluxWeb (PC) QR Sync Scanner
        item {
            LiquidGlassCard(
                backdrop = backdrop,
                cornerRadius = 22.dp,
                lightweight = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(22.dp)),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        "FluxWeb (PC) QR Sync",
                        style = MaterialTheme.typography.titleMedium,
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        "Scan the QR code in FluxWeb to send a one-time full sync of everything: addons, Nuvio & CloudStream plugins, Trakt, Simkl, AniList, Stremio Core, Debrid & API keys, provider URLs, watchlist, watched history, ratings, playlists, and settings.",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.textMuted,
                    )
                    LiquidGlassButton(
                        onClick = onOpenQrScanner,
                        backdrop = backdrop,
                        primaryWhite = true,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            "Scan FluxWeb QR",
                            color = Color(0xFF07070A),
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
            }
        }
    }
}


@Composable
private fun TraktCardSection(
    connected: Boolean,
    username: String,
    busy: Boolean,
    statusMessage: String?,
    deviceCode: TraktDeviceCode?,
    backdrop: Backdrop,
    palette: FluxPalette,
    context: android.content.Context,
    traktCardOpen: Boolean,
    onTraktCardOpenChange: (Boolean) -> Unit,
    traktManualOpen: Boolean,
    onTraktManualOpenChange: (Boolean) -> Unit,
    idText: String,
    onIdTextChange: (String) -> Unit,
    secretText: String,
    onSecretTextChange: (String) -> Unit,
    tokenText: String,
    onTokenTextChange: (String) -> Unit,
    traktSecretVisible: Boolean,
    onTraktSecretVisibleChange: (Boolean) -> Unit,
    traktTokenVisible: Boolean,
    onTraktTokenVisibleChange: (Boolean) -> Unit,
    traktBrowserError: String?,
    onTraktBrowserErrorChange: (String?) -> Unit,
    onPrepareTraktBrowserAuth: (String, String) -> String?,
    onStartAuth: (String, String) -> Unit,
    onConnectToken: (String, String, String) -> Unit,
    onConnectOneTap: () -> Unit,
    onSyncNow: () -> Unit,
    onDisconnect: () -> Unit,
) {
    LiquidGlassCard(
        backdrop = backdrop,
        cornerRadius = 22.dp,
        lightweight = true,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp)),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onTraktCardOpenChange(!traktCardOpen) },
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (connected) "Trakt · Connected (@${username.ifBlank { "user" }})" else "Trakt.tv Sync",
                        style = MaterialTheme.typography.titleMedium,
                        color = if (connected) Color(0xFF6EE7B7) else Color.White,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = if (connected) "Tap to sync or manage account" else "Tap to sign in cleanly (no API key needed)",
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.textMuted,
                    )
                }
                Icon(if (traktCardOpen) Icons.Rounded.KeyboardArrowUp else Icons.Rounded.KeyboardArrowDown, contentDescription = null, tint = Color.White)
            }

            AnimatedVisibility(visible = traktCardOpen) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (connected) {
                        LiquidGlassButton(
                            onClick = onSyncNow,
                            backdrop = backdrop,
                            primaryWhite = true,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text("Sync & Replace Local from Trakt", color = Color.Black, fontWeight = FontWeight.Bold)
                        }
                        LiquidGlassButton(
                            onClick = onDisconnect,
                            backdrop = backdrop,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text("Disconnect Trakt", color = Color(0xFFFF7A7A), fontWeight = FontWeight.SemiBold)
                        }
                    } else {
                        val fieldColors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = Color.White,
                            unfocusedBorderColor = palette.border,
                            focusedTextColor = Color.White,
                            unfocusedTextColor = Color.White,
                        )
                        Text(
                            text = "Create a Trakt app at trakt.tv/oauth/applications with redirect URI ${TraktClient.REDIRECT_URI}, then paste its Client ID (Secret is optional — without it, sign-in uses PKCE):",
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.textMuted,
                        )
                        OutlinedTextField(value = idText, onValueChange = { onIdTextChange(it) }, label = { Text("Trakt Client ID") }, singleLine = true, colors = fieldColors, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(
                            value = secretText,
                            onValueChange = { onSecretTextChange(it) },
                            label = { Text("Trakt Client Secret") },
                            singleLine = true,
                            colors = fieldColors,
                            visualTransformation = if (traktSecretVisible) VisualTransformation.None else PasswordVisualTransformation(),
                            trailingIcon = {
                                IconButton(onClick = { onTraktSecretVisibleChange(!traktSecretVisible) }) {
                                    Icon(
                                        imageVector = if (traktSecretVisible) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                        contentDescription = if (traktSecretVisible) "Hide Trakt Client Secret" else "Show Trakt Client Secret",
                                        tint = palette.textMuted,
                                    )
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                        )
                        LiquidGlassButton(
                            onClick = {
                                val cid = idText.trim()
                                val sec = secretText.trim()
                                if (cid.isBlank()) {
                                    onTraktBrowserErrorChange("Enter your Trakt Client ID first (the Secret is optional).")
                                } else {
                                    val url = onPrepareTraktBrowserAuth(cid, sec)
                                    if (url.isNullOrBlank()) {
                                        onTraktBrowserErrorChange("Could not start Trakt sign-in. Check your Client ID.")
                                    } else {
                                        onTraktBrowserErrorChange(null)
                                        launchTraktAuthInBrowser(context, url)
                                    }
                                }
                            },
                            backdrop = backdrop,
                            primaryWhite = true,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            if (busy) CircularProgressIndicator(color = Color.Black, strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
                            Text("Sign in with Trakt in browser", color = Color.Black, fontWeight = FontWeight.Bold)
                        }
                        traktBrowserError?.let { err ->
                            Text(err, style = MaterialTheme.typography.bodySmall, color = Color(0xFFFF7A7A))
                        }
                        LiquidGlassButton(
                            onClick = onConnectOneTap,
                            backdrop = backdrop,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text("1-tap in-app sign-in (no API key needed)", color = Color.White, fontWeight = FontWeight.SemiBold)
                        }
                        TextButton(onClick = { onTraktManualOpenChange(!traktManualOpen) }) {
                            Text(if (traktManualOpen) "Advanced (manual) ▴" else "Advanced (manual) ▾", color = Color.White)
                        }
                        AnimatedVisibility(visible = traktManualOpen) {
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                LiquidGlassButton(onClick = { if (idText.isNotBlank() && secretText.isNotBlank()) onStartAuth(idText, secretText) }, backdrop = backdrop, modifier = Modifier.fillMaxWidth()) {
                                    if (busy) CircularProgressIndicator(color = Color.White, strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
                                    Text("Pair via trakt.tv/activate", color = Color.White, fontWeight = FontWeight.SemiBold)
                                }
                                if (deviceCode != null) {
                                    Text("Code: ${deviceCode.userCode} (${deviceCode.verificationUrl})", style = MaterialTheme.typography.labelLarge, color = Color.White)
                                }
                                OutlinedTextField(
                                    value = tokenText,
                                    onValueChange = { onTokenTextChange(it) },
                                    label = { Text("Or Access Token") },
                                    singleLine = true,
                                    colors = fieldColors,
                                    visualTransformation = if (traktTokenVisible) VisualTransformation.None else PasswordVisualTransformation(),
                                    trailingIcon = {
                                        IconButton(onClick = { onTraktTokenVisibleChange(!traktTokenVisible) }) {
                                            Icon(
                                                imageVector = if (traktTokenVisible) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                                contentDescription = if (traktTokenVisible) "Hide Trakt Access Token" else "Show Trakt Access Token",
                                                tint = palette.textMuted,
                                            )
                                        }
                                    },
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                LiquidGlassButton(onClick = { if (idText.isNotBlank() && tokenText.isNotBlank()) onConnectToken(idText, secretText, tokenText) }, backdrop = backdrop, modifier = Modifier.fillMaxWidth()) {
                                    Text("Connect with Token", color = Color.White, fontWeight = FontWeight.SemiBold)
                                }
                            }
                        }
                    }

                    statusMessage?.let { msg ->
                        Text(msg, style = MaterialTheme.typography.bodySmall, color = authStatusColor(msg))
                    }
                }
            }
        }
    }
}


@Composable
private fun SimklCardSection(
    simklConnected: Boolean,
    simklBusy: Boolean,
    simklStatusMessage: String?,
    simklPinCode: SimklPinCode?,
    backdrop: Backdrop,
    palette: FluxPalette,
    simklCardOpen: Boolean,
    onSimklCardOpenChange: (Boolean) -> Unit,
    simklManualOpen: Boolean,
    onSimklManualOpenChange: (Boolean) -> Unit,
    simklIdText: String,
    onSimklIdTextChange: (String) -> Unit,
    simklSecretText: String,
    onSimklSecretTextChange: (String) -> Unit,
    simklTokenText: String,
    onSimklTokenTextChange: (String) -> Unit,
    simklSecretVisible: Boolean,
    onSimklSecretVisibleChange: (Boolean) -> Unit,
    simklTokenVisible: Boolean,
    onSimklTokenVisibleChange: (Boolean) -> Unit,
    simklWebAuthError: String?,
    onSimklWebAuthErrorChange: (String?) -> Unit,
    onSimklWebAuthOpenChange: (Boolean) -> Unit,
    onStartSimklAuth: (String) -> Unit,
    onConnectSimklToken: (String, String) -> Unit,
    onSyncSimklNow: () -> Unit,
    onDisconnectSimkl: () -> Unit,
) {
    LiquidGlassCard(
        backdrop = backdrop,
        cornerRadius = 22.dp,
        lightweight = true,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp)),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onSimklCardOpenChange(!simklCardOpen) },
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (simklConnected) "Simkl Two-Way Sync Connected" else "Simkl Sync",
                        style = MaterialTheme.typography.titleMedium,
                        color = if (simklConnected) Color(0xFF6EE7B7) else Color.White,
                        fontWeight = FontWeight.Bold,
                    )
                    Text("Tap to pair or manage Simkl", style = MaterialTheme.typography.labelSmall, color = palette.textMuted)
                }
                Icon(if (simklCardOpen) Icons.Rounded.KeyboardArrowUp else Icons.Rounded.KeyboardArrowDown, contentDescription = null, tint = Color.White)
            }

            AnimatedVisibility(visible = simklCardOpen) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (simklConnected) {
                        LiquidGlassButton(onClick = onSyncSimklNow, backdrop = backdrop, primaryWhite = true, modifier = Modifier.fillMaxWidth()) {
                            Text("Sync Library with Simkl", color = Color.Black, fontWeight = FontWeight.Bold)
                        }
                        LiquidGlassButton(onClick = onDisconnectSimkl, backdrop = backdrop, modifier = Modifier.fillMaxWidth()) {
                            Text("Disconnect Simkl", color = Color(0xFFFF7A7A), fontWeight = FontWeight.SemiBold)
                        }
                    } else {
                        val fieldColors = OutlinedTextFieldDefaults.colors(focusedBorderColor = Color.White, unfocusedBorderColor = palette.border, focusedTextColor = Color.White, unfocusedTextColor = Color.White)
                        OutlinedTextField(value = simklIdText, onValueChange = { onSimklIdTextChange(it) }, label = { Text("Simkl Client ID") }, singleLine = true, colors = fieldColors, modifier = Modifier.fillMaxWidth())
                        LiquidGlassButton(onClick = {
                            if (simklIdText.isNotBlank()) {
                                onSimklWebAuthErrorChange(null)
                                onSimklWebAuthOpenChange(true)
                            } else {
                                onSimklWebAuthErrorChange("Enter your Simkl Client ID first.")
                            }
                        }, backdrop = backdrop, primaryWhite = true, modifier = Modifier.fillMaxWidth()) {
                            if (simklBusy) CircularProgressIndicator(color = Color.Black, strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
                            Text("Sign in with Simkl", color = Color.Black, fontWeight = FontWeight.Bold)
                        }
                        simklWebAuthError?.let { err ->
                            Text(err, style = MaterialTheme.typography.bodySmall, color = Color(0xFFFF7A7A))
                        }
                        TextButton(onClick = { onSimklManualOpenChange(!simklManualOpen) }) {
                            Text(if (simklManualOpen) "Advanced (manual) ▴" else "Advanced (manual) ▾", color = Color.White)
                        }
                        AnimatedVisibility(visible = simklManualOpen) {
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                OutlinedTextField(
                                    value = simklSecretText,
                                    onValueChange = { onSimklSecretTextChange(it) },
                                    label = { Text("Simkl Client Secret (optional)") },
                                    singleLine = true,
                                    colors = fieldColors,
                                    visualTransformation = if (simklSecretVisible) VisualTransformation.None else PasswordVisualTransformation(),
                                    trailingIcon = {
                                        IconButton(onClick = { onSimklSecretVisibleChange(!simklSecretVisible) }) {
                                            Icon(
                                                imageVector = if (simklSecretVisible) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                                contentDescription = if (simklSecretVisible) "Hide Simkl Client Secret" else "Show Simkl Client Secret",
                                                tint = palette.textMuted,
                                            )
                                        }
                                    },
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                LiquidGlassButton(onClick = { if (simklIdText.isNotBlank()) onStartSimklAuth(simklIdText) }, backdrop = backdrop, modifier = Modifier.fillMaxWidth()) {
                                    Text(if (simklPinCode != null) "Enter ${simklPinCode.userCode} at simkl.com/pin" else "Pair via simkl.com/pin", color = Color.White, fontWeight = FontWeight.SemiBold)
                                }
                                OutlinedTextField(
                                    value = simklTokenText,
                                    onValueChange = { onSimklTokenTextChange(it) },
                                    label = { Text("Or Simkl Access Token") },
                                    singleLine = true,
                                    colors = fieldColors,
                                    visualTransformation = if (simklTokenVisible) VisualTransformation.None else PasswordVisualTransformation(),
                                    trailingIcon = {
                                        IconButton(onClick = { onSimklTokenVisibleChange(!simklTokenVisible) }) {
                                            Icon(
                                                imageVector = if (simklTokenVisible) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                                contentDescription = if (simklTokenVisible) "Hide Simkl Access Token" else "Show Simkl Access Token",
                                                tint = palette.textMuted,
                                            )
                                        }
                                    },
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                LiquidGlassButton(onClick = { if (simklIdText.isNotBlank() && simklTokenText.isNotBlank()) onConnectSimklToken(simklIdText, simklTokenText) }, backdrop = backdrop, modifier = Modifier.fillMaxWidth()) {
                                    Text("Connect Simkl Token", color = Color.White, fontWeight = FontWeight.SemiBold)
                                }
                            }
                        }
                    }
                    simklStatusMessage?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = authStatusColor(it)) }
                }
            }
        }
    }
}
