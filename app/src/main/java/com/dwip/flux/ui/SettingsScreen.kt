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

enum class SettingsDestination {
    HUB,
    PROFILES,
    ADDONS,
    PLUGINS,
    TRAKT,
    DOWNLOADS,
    DEBRID,
    PLAYBACK,
    SUBTITLES,
    MIRRORS,
}

/**
 * Auth-status color heuristic (V9/UB3 leftover fix): the VM exposes only
 * `String?` messages (no isError flag), so a message is styled as an error
 * when it contains fail/error/invalid/expired/rejected (case-insensitive)
 * and as success (green) otherwise. "rejected" additionally covers the
 * Debrid VM's "$label key rejected (HTTP …)" wording. Trade-off: guidance /
 * progress copy ("Paste … first.", "Checking …", "Disconnected …") also
 * renders green until the VM exposes a typed status.
 */
private fun authStatusColor(message: String): Color =
    if (listOf("fail", "error", "invalid", "expired", "rejected")
            .any { message.contains(it, ignoreCase = true) }
    ) {
        Color(0xFFFF7A7A)
    } else {
        Color(0xFF6EE7B7)
    }

@Composable
fun SettingsScreen(
    addons: List<StremioAddonConfig>,
    nuvioPlugins: List<NuvioPluginConfig>,
    nuvioPluginsEnabled: Boolean,
    nuvioGroupByRepo: Boolean,
    cloudStreamPlugins: List<CloudStreamPluginConfig>,
    cloudStreamEnabled: Boolean,
    addonInstallState: AddonInstallState,
    torrServeUrl: String,
    realDebridKey: String,
    torBoxKey: String,
    allDebridKey: String,
    premiumizeKey: String = "",
    subdlApiKey: String = "",
    hdhubOverride: String,
    fourKOverride: String,
    ytsOverride: String = "",
    knabenOverride: String = "",
    autoPlayBest: Boolean,
    engineMode: PlaybackEngineMode,
    subtitleStyle: SubtitleStyleConfig,
    preferredSubtitleLanguage: String = "en",
    streamIncludeText: String = "",
    streamExcludeText: String = "",
    safeModeEnabled: Boolean = false,
    preferredSourceLabels: List<String> = emptyList(),
    enabledAddonNames: List<String> = emptyList(),
    downloadConfig: DownloadConfig,
    traktClientId: String,
    traktClientSecret: String,
    traktUsername: String,
    traktConnected: Boolean,
    traktDeviceCode: TraktDeviceCode?,
    traktSyncBusy: Boolean,
    traktStatusMessage: String?,
    simklClientId: String = "",
    simklConnected: Boolean = false,
    simklPinCode: SimklPinCode? = null,
    simklSyncBusy: Boolean = false,
    simklStatusMessage: String? = null,
    customLists: List<CustomListConfig> = emptyList(),
    profiles: List<HouseholdProfile> = emptyList(),
    activeProfile: HouseholdProfile = HouseholdProfile(id = "main", name = "Main"),
    history: List<HistoryEntry> = emptyList(),
    watchlist: List<MediaItem> = emptyList(),
    watchedRecords: List<WatchedMediaRecord> = emptyList(),
    watchedIds: Set<String> = emptySet(),
    watchedEpisodes: Map<String, Set<String>> = emptyMap(),
    tmdbApiKey: String = "",
    auddApiToken: String = "",
    diagnosticState: DiagnosticState,
    backdrop: Backdrop,
    requestedDestination: SettingsDestination? = null,
    onDestinationConsumed: () -> Unit = {},
    onOpenWhosWatching: () -> Unit = {},
    onJumpLibraryTab: (Int) -> Unit = {},
    onInstallAddon: (String) -> Unit,
    onToggleAddon: (String, Boolean) -> Unit,
    onRefreshAddon: (String) -> Unit,
    onMoveAddonDown: (String) -> Unit,
    onRemoveAddon: (String) -> Unit,
    onToggleNuvioPlugin: (String, Boolean) -> Unit,
    onRefreshNuvioRepo: (String) -> Unit,
    onRemoveNuvioRepo: (String) -> Unit,
    onNuvioGlobalEnabledChange: (Boolean) -> Unit,
    onNuvioGroupByRepoChange: (Boolean) -> Unit,
    onToggleCloudStreamPlugin: (String, Boolean) -> Unit,
    onRemoveCloudStreamRepo: (String) -> Unit,
    onCloudStreamEnabledChange: (Boolean) -> Unit,
    onUpdateDownloadConfig: (DownloadConfig) -> Unit,
    onStartTraktAuth: (String, String) -> Unit,
    onConnectTraktToken: (String, String, String) -> Unit,
    onConnectTraktOneTap: () -> Unit = {},
    onPrepareTraktBrowserAuth: (String, String) -> String? = { _, _ -> null },
    onConnectTraktSmart: () -> Unit = {},
    appUpdateMessage: String? = null,
    appUpdateChecking: Boolean = false,
    onCheckForAppUpdate: () -> Unit = {},
    appUpdateVersion: String? = null,
    onShowUpdatePopup: () -> Unit = {},
    onSyncTraktNow: () -> Unit,
    onDisconnectTrakt: () -> Unit,
    onStartSimklAuth: (String) -> Unit = {},
    onConnectSimklToken: (String, String) -> Unit = { _, _ -> },
    onSyncSimklNow: () -> Unit = {},
    onDisconnectSimkl: () -> Unit = {},
    onAddCustomList: (String, CustomListProvider, String) -> Unit = { _, _, _ -> },
    onRemoveCustomList: (String) -> Unit = {},
    onRefreshCustomLists: () -> Unit = {},
    onSwitchProfile: (String) -> Unit = {},
    onCreateProfile: (String, Boolean) -> Unit = { _, _ -> },
    onUpdateProfile: (HouseholdProfile) -> Unit = {},
    onDeleteProfile: (String) -> Unit = {},
    onSaveTmdbAndAuddKeys: (String, String) -> Unit = { _, _ -> },
    onStartStremioLinkLogin: () -> Unit = {},
    onCancelStremioLinkLogin: () -> Unit = {},
    stremioLinkBusy: Boolean = false,
    stremioLinkCode: String? = null,
    stremioCoreConnected: Boolean = false,
    stremioCoreEmail: String = "",
    onDisconnectStremioCore: () -> Unit = {},
    onVerifyServiceKey: (String, String) -> Unit = { _, _ -> },
    onLoginAniListToken: (String) -> Unit = {},
    stremioCoreMessage: String? = null,
    anilistMessage: String? = null,
    debridVerifyMessage: String? = null,
    debridVerifyBusy: Boolean = false,
    sourceToggles: Map<String, Boolean> = emptyMap(),
    onToggleSource: (String, Boolean) -> Unit = { _, _ -> },
    genericSites: List<Pair<String, String>> = emptyList(),
    onAddGenericSite: (String, String) -> Unit = { _, _ -> },
    onRemoveGenericSite: (String) -> Unit = {},
    onSaveDebridConfig: (String, String, String, String) -> Unit,
    onSavePremiumizeKey: (String) -> Unit = {},
    onSaveSubdlApiKey: (String) -> Unit = {},
    onResetAddons: () -> Unit,
    onSaveUrls: (String, String, String, String) -> Unit,
    onResetUrls: () -> Unit,
    onAutoPlayChange: (Boolean) -> Unit,
    onEngineChange: (PlaybackEngineMode) -> Unit,
    onUpdateSubtitleStyle: (SubtitleStyleConfig) -> Unit,
    onResetSubtitleStyle: () -> Unit,
    onPreferredSubtitleLanguageChange: (String) -> Unit = {},
    onStreamFilterChange: (String, String) -> Unit = { _, _ -> },
    onSafeModeChange: (Boolean) -> Unit = {},
    hasActiveProfilePin: Boolean = false,
    lockSettingsWithPin: Boolean = false,
    requirePinOnLaunch: Boolean = false,
    autoPlayNextEpisode: Boolean = false,
    onSetProfilePin: (String) -> Unit = {},
    onClearProfilePin: () -> Unit = {},
    onUpdateRequirePinOnLaunch: (Boolean) -> Unit = {},
    onUpdateLockSettingsWithPin: (Boolean) -> Unit = {},
    onLockActiveProfileNow: () -> Unit = {},
    onAutoPlayNextEpisodeChange: (Boolean) -> Unit = {},
    onToggleSourcePreferred: (String, Boolean) -> Unit = { _, _ -> },
    onRunDiagnostics: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var activePanel by rememberSaveable { mutableStateOf(SettingsDestination.HUB) }

    androidx.compose.runtime.LaunchedEffect(requestedDestination) {
        if (requestedDestination != null) {
            activePanel = requestedDestination
            onDestinationConsumed()
        }
    }

    BackHandler(enabled = activePanel != SettingsDestination.HUB) {
        activePanel = SettingsDestination.HUB
    }

    AnimatedContent(
        targetState = activePanel,
        transitionSpec = {
            if (targetState != SettingsDestination.HUB && initialState == SettingsDestination.HUB) {
                (slideInHorizontally(tween(240)) { it / 5 } + fadeIn(tween(200))) togetherWith
                    (slideOutHorizontally(tween(200)) { -it / 8 } + fadeOut(tween(160)))
            } else {
                (slideInHorizontally(tween(240)) { -it / 6 } + fadeIn(tween(200))) togetherWith
                    (slideOutHorizontally(tween(200)) { it / 5 } + fadeOut(tween(160)))
            }
        },
        label = "settingsPanel",
        modifier = modifier.fillMaxSize(),
    ) { panel ->
        when (panel) {
            SettingsDestination.HUB -> SettingsHubPanel(
                addons = addons,
                nuvioPlugins = nuvioPlugins,
                nuvioPluginsEnabled = nuvioPluginsEnabled,
                cloudStreamPlugins = cloudStreamPlugins,
                cloudStreamEnabled = cloudStreamEnabled,
                torrServeUrl = torrServeUrl,
                realDebridKey = realDebridKey,
                torBoxKey = torBoxKey,
                allDebridKey = allDebridKey,
                engineMode = engineMode,
                subtitleStyle = subtitleStyle,
                downloadConfig = downloadConfig,
                traktConnected = traktConnected,
                traktUsername = traktUsername,
                simklConnected = simklConnected,
                customLists = customLists,
                activeProfile = activeProfile,
                profileCount = profiles.size,
                backdrop = backdrop,
                onOpen = { activePanel = it },
            )

            SettingsDestination.PROFILES -> ProfileScreen(
                activeProfile = activeProfile,
                profiles = profiles,
                addons = addons,
                history = history,
                watchlist = watchlist,
                watchedRecords = watchedRecords,
                watchedIds = watchedIds,
                watchedEpisodes = watchedEpisodes,
                traktConnected = traktConnected,
                traktUsername = traktUsername,
                traktClientId = traktClientId,
                traktClientSecret = traktClientSecret,
                traktDeviceCode = traktDeviceCode,
                traktBusy = traktSyncBusy,
                traktStatusMessage = traktStatusMessage,
                simklConnected = simklConnected,
                simklClientId = simklClientId,
                simklPinCode = simklPinCode,
                simklBusy = simklSyncBusy,
                simklStatusMessage = simklStatusMessage,
                backdrop = backdrop,
                onOpenWhosWatching = onOpenWhosWatching,
                onEditProfile = onUpdateProfile,
                onConnectTraktOneTap = onConnectTraktOneTap,
                onConnectTraktSmart = onConnectTraktSmart,
                onStartTraktDeviceAuth = onStartTraktAuth,
                onConnectTraktToken = onConnectTraktToken,
                onSyncTraktNow = onSyncTraktNow,
                onDisconnectTrakt = onDisconnectTrakt,
                onStartSimklAuth = onStartSimklAuth,
                onConnectSimklToken = onConnectSimklToken,
                onSyncSimklNow = onSyncSimklNow,
                onDisconnectSimkl = onDisconnectSimkl,
                onJumpLibraryTab = onJumpLibraryTab,
                onBack = { activePanel = SettingsDestination.HUB },
                hasActiveProfilePin = hasActiveProfilePin,
                lockSettingsWithPin = lockSettingsWithPin,
                requirePinOnLaunch = requirePinOnLaunch,
                onSetProfilePin = onSetProfilePin,
                onClearProfilePin = onClearProfilePin,
                onUpdateRequirePinOnLaunch = onUpdateRequirePinOnLaunch,
                onUpdateLockSettingsWithPin = onUpdateLockSettingsWithPin,
                onLockActiveProfileNow = onLockActiveProfileNow,
            )

            SettingsDestination.ADDONS -> AddonsPanel(
                addons = addons,
                addonInstallState = addonInstallState,
                backdrop = backdrop,
                onBack = { activePanel = SettingsDestination.HUB },
                onInstallAddon = onInstallAddon,
                onToggleAddon = onToggleAddon,
                onRefreshAddon = onRefreshAddon,
                onMoveAddonDown = onMoveAddonDown,
                onRemoveAddon = onRemoveAddon,
                onResetAddons = onResetAddons,
            )

            SettingsDestination.PLUGINS -> PluginsPanel(
                nuvioPlugins = nuvioPlugins,
                nuvioPluginsEnabled = nuvioPluginsEnabled,
                nuvioGroupByRepo = nuvioGroupByRepo,
                cloudStreamPlugins = cloudStreamPlugins,
                cloudStreamEnabled = cloudStreamEnabled,
                addonInstallState = addonInstallState,
                backdrop = backdrop,
                onBack = { activePanel = SettingsDestination.HUB },
                onInstallRepo = onInstallAddon,
                onGlobalEnabledChange = onNuvioGlobalEnabledChange,
                onGroupByRepoChange = onNuvioGroupByRepoChange,
                onRefreshRepo = onRefreshNuvioRepo,
                onRemoveRepo = onRemoveNuvioRepo,
                onTogglePlugin = onToggleNuvioPlugin,
                onCloudStreamEnabledChange = onCloudStreamEnabledChange,
                onToggleCloudStreamPlugin = onToggleCloudStreamPlugin,
                onRemoveCloudStreamRepo = onRemoveCloudStreamRepo,
            )

            SettingsDestination.TRAKT -> TraktPanel(
                clientId = traktClientId,
                clientSecret = traktClientSecret,
                username = traktUsername,
                connected = traktConnected,
                deviceCode = traktDeviceCode,
                busy = traktSyncBusy,
                statusMessage = traktStatusMessage,
                simklClientId = simklClientId,
                simklConnected = simklConnected,
                simklPinCode = simklPinCode,
                simklBusy = simklSyncBusy,
                simklStatusMessage = simklStatusMessage,
                customLists = customLists,
                tmdbApiKey = tmdbApiKey,
                auddApiToken = auddApiToken,
                activeProfileId = activeProfile.id,
                backdrop = backdrop,
                onBack = { activePanel = SettingsDestination.HUB },
                onStartAuth = onStartTraktAuth,
                onConnectToken = onConnectTraktToken,
                onConnectOneTap = onConnectTraktOneTap,
                onPrepareTraktBrowserAuth = onPrepareTraktBrowserAuth,
                onSyncNow = onSyncTraktNow,
                onDisconnect = onDisconnectTrakt,
                onStartSimklAuth = onStartSimklAuth,
                onConnectSimklToken = onConnectSimklToken,
                onSyncSimklNow = onSyncSimklNow,
                onDisconnectSimkl = onDisconnectSimkl,
                onAddCustomList = onAddCustomList,
                onRemoveCustomList = onRemoveCustomList,
                onRefreshCustomLists = onRefreshCustomLists,
                onSaveTmdbAndAuddKeys = onSaveTmdbAndAuddKeys,
                onStartStremioLinkLogin = onStartStremioLinkLogin,
                onCancelStremioLinkLogin = onCancelStremioLinkLogin,
                stremioLinkBusy = stremioLinkBusy,
                stremioLinkCode = stremioLinkCode,
                stremioCoreConnected = stremioCoreConnected,
                stremioCoreEmail = stremioCoreEmail,
                onDisconnectStremioCore = onDisconnectStremioCore,
                appUpdateMessage = appUpdateMessage,
                appUpdateChecking = appUpdateChecking,
                onCheckForAppUpdate = onCheckForAppUpdate,
                appUpdateVersion = appUpdateVersion,
                onShowUpdatePopup = onShowUpdatePopup,
                onLoginAniListToken = onLoginAniListToken,
                stremioCoreMessage = stremioCoreMessage,
                anilistMessage = anilistMessage,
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
                genericSites = genericSites,
                onAddGenericSite = onAddGenericSite,
                onRemoveGenericSite = onRemoveGenericSite,
            )

            SettingsDestination.DOWNLOADS -> DownloadsSettingsPanel(
                config = downloadConfig,
                backdrop = backdrop,
                onBack = { activePanel = SettingsDestination.HUB },
                onUpdate = onUpdateDownloadConfig,
            )

            SettingsDestination.DEBRID -> DebridPanel(
                torrServeUrl = torrServeUrl,
                realDebridKey = realDebridKey,
                torBoxKey = torBoxKey,
                allDebridKey = allDebridKey,
                premiumizeKey = premiumizeKey,
                onSavePremiumizeKey = onSavePremiumizeKey,
                backdrop = backdrop,
                onBack = { activePanel = SettingsDestination.HUB },
                onSave = onSaveDebridConfig,
                onVerifyServiceKey = onVerifyServiceKey,
                debridVerifyMessage = debridVerifyMessage,
                debridVerifyBusy = debridVerifyBusy,
            )

            SettingsDestination.PLAYBACK -> PlaybackPanel(
                autoPlayBest = autoPlayBest,
                autoPlayNextEpisode = autoPlayNextEpisode,
                engineMode = engineMode,
                backdrop = backdrop,
                onBack = { activePanel = SettingsDestination.HUB },
                onAutoPlayChange = onAutoPlayChange,
                onAutoPlayNextEpisodeChange = onAutoPlayNextEpisodeChange,
                onEngineChange = onEngineChange,
            )

            SettingsDestination.SUBTITLES -> SubtitlesPanel(
                style = subtitleStyle,
                preferredSubtitleLanguage = preferredSubtitleLanguage,
                subdlApiKey = subdlApiKey,
                backdrop = backdrop,
                onBack = { activePanel = SettingsDestination.HUB },
                onUpdate = onUpdateSubtitleStyle,
                onReset = onResetSubtitleStyle,
                onPreferredLanguageChange = onPreferredSubtitleLanguageChange,
                onSaveSubdlApiKey = onSaveSubdlApiKey,
            )

            SettingsDestination.MIRRORS -> MirrorsPanel(
                hdhubOverride = hdhubOverride,
                fourKOverride = fourKOverride,
                ytsOverride = ytsOverride,
                knabenOverride = knabenOverride,
                diagnosticState = diagnosticState,
                backdrop = backdrop,
                onBack = { activePanel = SettingsDestination.HUB },
                onSaveUrls = onSaveUrls,
                onResetUrls = onResetUrls,
                onRunDiagnostics = onRunDiagnostics,
            )
        }
    }
}

@Composable
private fun SettingsHubPanel(
    addons: List<StremioAddonConfig>,
    nuvioPlugins: List<NuvioPluginConfig>,
    nuvioPluginsEnabled: Boolean,
    cloudStreamPlugins: List<CloudStreamPluginConfig>,
    cloudStreamEnabled: Boolean,
    torrServeUrl: String,
    realDebridKey: String,
    torBoxKey: String,
    allDebridKey: String,
    engineMode: PlaybackEngineMode,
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
    val activeDebridLabel = remember(torrServeUrl, realDebridKey, torBoxKey, allDebridKey) {
        buildList {
            if (torrServeUrl.isNotBlank()) add("TorrServe")
            if (realDebridKey.isNotBlank()) add("RD")
            if (torBoxKey.isNotBlank()) add("TorBox")
            if (allDebridKey.isNotBlank()) add("AllDebrid")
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
                        traktConnected && simklConnected -> "Trakt (@${traktUsername.ifBlank { "user" }}) + Simkl + ${customLists.size} lists"
                        traktConnected -> "Trakt synced · add Simkl or Letterboxd lists"
                        simklConnected -> "Simkl synced · add Trakt or Letterboxd lists"
                        else -> "Optional Trakt/Simkl sync & Home custom lists (${customLists.size})"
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
            BackupRestoreSection(backdrop = backdrop)
        }
    }
}

/**
 * Backup & Restore hub section. Self-contained: reads [LocalContext] and owns
 * its status/confirmation state. Restore is two-step: picking a valid backup
 * file arms [confirmRestore]; only a second tap on the restore button imports
 * it (overwriting all prefs) and restarts.
 */
@Composable
private fun BackupRestoreSection(backdrop: Backdrop) {
    val context = LocalContext.current
    val palette = LocalFluxPalette.current

    var statusText by remember { mutableStateOf<String?>(null) }
    var statusIsError by remember { mutableStateOf(false) }
    var confirmRestore by remember { mutableStateOf(false) }
    var pendingRestore by remember { mutableStateOf<BackupRestore.BackupData?>(null) }
    val backupScope = rememberCoroutineScope()

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        if (uri != null) {
            // A new export pick supersedes any armed restore confirmation.
            confirmRestore = false
            pendingRestore = null
            backupScope.launch {
                val result = runCatching {
                    withContext(Dispatchers.IO) {
                        val entries = Prefs(context).exportAllEntries()
                        val stream = context.contentResolver.openOutputStream(uri)
                            ?: throw IllegalStateException("Could not open the selected file for writing")
                        stream.use { out ->
                            val written = BackupRestore.writeBackupJsonTo(
                                entries,
                                out.bufferedWriter(Charsets.UTF_8),
                                System.currentTimeMillis(),
                            )
                            if (written < 0) throw IllegalStateException("Could not write backup file")
                            written
                        }
                    }
                }
                result.fold(
                    onSuccess = { count ->
                        statusText = "Backup saved ($count entries)"
                        statusIsError = false
                    },
                    onFailure = { e ->
                        statusText = "Backup failed: ${e.message ?: "unknown error"}"
                        statusIsError = true
                    },
                )
            }
        }
    }

    val restoreLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) {
            confirmRestore = false
            pendingRestore = null
            statusText = null
            statusIsError = false
        } else {
            backupScope.launch {
                val data = withContext(Dispatchers.IO) {
                    val text = runCatching {
                        context.contentResolver.openInputStream(uri)?.use { ins ->
                            val cap = BackupRestore.MAX_BACKUP_JSON_CHARS + 1
                            val out = java.io.ByteArrayOutputStream()
                            val buf = ByteArray(8192)
                            var total = 0
                            while (total < cap) {
                                val n = ins.read(buf, 0, minOf(buf.size, cap - total))
                                if (n < 0) break
                                out.write(buf, 0, n)
                                total += n
                            }
                            if (total > BackupRestore.MAX_BACKUP_JSON_CHARS) null
                            else String(out.toByteArray(), Charsets.UTF_8)
                        }
                    }.getOrNull()
                    BackupRestore.parseBackupJson(text)
                }
            if (data == null) {
                confirmRestore = false
                pendingRestore = null
                statusText = "Not a valid Flux backup file."
                statusIsError = true
            } else {
                pendingRestore = data
                confirmRestore = true
                statusIsError = false
                statusText = "Tap Restore again to overwrite ALL current settings " +
                    "(${BackupRestore.entryCount(data)} entries, ${BackupRestore.sensitiveKeys(data).size} sensitive keys). " +
                    "This cannot be undone."
                }
            }
        }
    }

    SettingsGroupSection(title = "Backup & Restore", backdrop = backdrop) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = "Exports ALL settings, accounts, add-ons, plugins, watchlist & history to one JSON file. Contains tokens — keep it private.",
                style = MaterialTheme.typography.bodySmall,
                color = palette.textMuted,
            )
            LiquidGlassButton(
                onClick = {
                    val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
                    exportLauncher.launch("flux-backup-$stamp.json")
                },
                backdrop = backdrop,
                primaryWhite = true,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = "Export backup",
                    color = Color.Black,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            LiquidGlassButton(
                onClick = {
                    val pending = pendingRestore
                    if (confirmRestore && pending != null) {
                        backupScope.launch {
                        val importResult = runCatching {
                            withContext(Dispatchers.IO) { Prefs(context).importAllEntries(pending.entries) }
                        }
                        importResult.fold(
                            onSuccess = {
                                confirmRestore = false
                                pendingRestore = null
                                statusIsError = false
                                statusText = "Restored — restarting…"
                                runCatching {
                                    val intent = context.packageManager
                                        .getLaunchIntentForPackage(context.packageName)
                                        ?.apply {
                                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                                        }
                                    if (intent != null) {
                                        context.startActivity(intent)
                                        Runtime.getRuntime().exit(0)
                                    }
                                }
                                // Reached only when the restart above did not terminate the process.
                                statusText = "Restored — please restart Flux manually."
                            },
                            onFailure = { e ->
                                confirmRestore = false
                                pendingRestore = null
                                statusIsError = true
                                statusText = "Restore failed: ${e.message ?: "unknown error"}"
                            },
                        )
                        }
                    } else {
                        confirmRestore = false
                        pendingRestore = null
                        restoreLauncher.launch(arrayOf("*/*"))
                    }
                },
                backdrop = backdrop,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = if (confirmRestore) "Tap again to overwrite & restore" else "Restore from backup",
                    color = Color.White,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            statusText?.let { msg ->
                Text(
                    text = msg,
                    style = MaterialTheme.typography.bodySmall,
                    color = when {
                        confirmRestore -> Color(0xFFFFB86C)
                        statusIsError -> Color(0xFFFF7A7A)
                        else -> Color(0xFF6EE7B7)
                    },
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AddonsPanel(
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
                        label = "Defaults",
                        selected = false,
                        onClick = onResetAddons,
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
                        onSubmit = {
                            if (addonUrlText.isNotBlank() && !addonInstallState.busy) {
                                onInstallAddon(addonUrlText)
                                addonUrlText = ""
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    LiquidGlassButton(
                        onClick = {
                            if (addonUrlText.isNotBlank() && !addonInstallState.busy) {
                                onInstallAddon(addonUrlText)
                                addonUrlText = ""
                            }
                        },
                        backdrop = backdrop,
                        primaryWhite = addonUrlText.isNotBlank(),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        if (addonInstallState.busy) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = if (addonUrlText.isNotBlank()) Color.Black else Color.White,
                            )
                        }
                        Text(
                            text = "Install Addon",
                            color = if (addonUrlText.isNotBlank()) Color.Black else Color.White.copy(alpha = 0.72f),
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
private fun InstalledAddonCard(
    addon: StremioAddonConfig,
    backdrop: Backdrop,
    onToggle: (Boolean) -> Unit,
    onMoveDown: () -> Unit,
    onRefresh: () -> Unit,
    onRemove: () -> Unit,
) {
    val palette = LocalFluxPalette.current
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
                    IconButton(onClick = onRemove, modifier = Modifier.size(34.dp)) {
                        Icon(Icons.Rounded.DeleteOutline, contentDescription = "Delete", tint = Color(0xFFFF6B81), modifier = Modifier.size(18.dp))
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

@Composable
private fun PluginsPanel(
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
                        onSubmit = {
                            if (repoUrlText.isNotBlank() && !addonInstallState.busy) {
                                onInstallRepo(repoUrlText)
                                repoUrlText = ""
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    LiquidGlassButton(
                        onClick = {
                            if (repoUrlText.isNotBlank() && !addonInstallState.busy) {
                                onInstallRepo(repoUrlText)
                                repoUrlText = ""
                            }
                        },
                        backdrop = backdrop,
                        primaryWhite = repoUrlText.isNotBlank(),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        if (addonInstallState.busy) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = if (repoUrlText.isNotBlank()) Color.Black else Color.White,
                            )
                        }
                        Text(
                            text = "Install Plugin Repository",
                            color = if (repoUrlText.isNotBlank()) Color.Black else Color.White.copy(alpha = 0.72f),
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
                                IconButton(onClick = { onRemoveCloudStreamRepo(repoUrl) }) {
                                    Icon(Icons.Rounded.DeleteOutline, contentDescription = "Remove", tint = Color(0xFFFF6B81))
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

/**
 * Opens the Trakt authorize URL in Chrome when present, else the
 * system browser (plain ACTION_VIEW, mirroring Nuvio's
 * LocalUriHandler approach). The OAuth redirect returns to the app
 * via the `flux://trakt-auth` deep link.
 */
private fun launchTraktAuthInBrowser(context: android.content.Context, url: String) {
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
private fun TraktPanel(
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
            LiquidGlassCard(
                backdrop = backdrop,
                cornerRadius = 22.dp,
                lightweight = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(22.dp))
                    .clickable { traktCardOpen = !traktCardOpen },
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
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
                                OutlinedTextField(value = idText, onValueChange = { idText = it }, label = { Text("Trakt Client ID") }, singleLine = true, colors = fieldColors, modifier = Modifier.fillMaxWidth())
                                OutlinedTextField(value = secretText, onValueChange = { secretText = it }, label = { Text("Trakt Client Secret") }, singleLine = true, colors = fieldColors, modifier = Modifier.fillMaxWidth())
                                LiquidGlassButton(
                                    onClick = {
                                        val cid = idText.trim()
                                        val sec = secretText.trim()
                                        if (cid.isBlank()) {
                                            traktBrowserError = "Enter your Trakt Client ID first (the Secret is optional)."
                                        } else {
                                            val url = onPrepareTraktBrowserAuth(cid, sec)
                                            if (url.isNullOrBlank()) {
                                                traktBrowserError = "Could not start Trakt sign-in. Check your Client ID."
                                            } else {
                                                traktBrowserError = null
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
                                TextButton(onClick = { traktManualOpen = !traktManualOpen }) {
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
                                        OutlinedTextField(value = tokenText, onValueChange = { tokenText = it }, label = { Text("Or Access Token") }, singleLine = true, colors = fieldColors, modifier = Modifier.fillMaxWidth())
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

        // Card 2: Simkl Two-Way Sync (folded by default)
        item {
            LiquidGlassCard(
                backdrop = backdrop,
                cornerRadius = 22.dp,
                lightweight = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(22.dp))
                    .clickable { simklCardOpen = !simklCardOpen },
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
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
                                OutlinedTextField(value = simklIdText, onValueChange = { simklIdText = it }, label = { Text("Simkl Client ID") }, singleLine = true, colors = fieldColors, modifier = Modifier.fillMaxWidth())
                                LiquidGlassButton(onClick = {
                                    if (simklIdText.isNotBlank()) {
                                        simklWebAuthError = null
                                        simklWebAuthOpen = true
                                    } else {
                                        simklWebAuthError = "Enter your Simkl Client ID first."
                                    }
                                }, backdrop = backdrop, primaryWhite = true, modifier = Modifier.fillMaxWidth()) {
                                    if (simklBusy) CircularProgressIndicator(color = Color.Black, strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
                                    Text("Sign in with Simkl", color = Color.Black, fontWeight = FontWeight.Bold)
                                }
                                simklWebAuthError?.let { err ->
                                    Text(err, style = MaterialTheme.typography.bodySmall, color = Color(0xFFFF7A7A))
                                }
                                TextButton(onClick = { simklManualOpen = !simklManualOpen }) {
                                    Text(if (simklManualOpen) "Advanced (manual) ▴" else "Advanced (manual) ▾", color = Color.White)
                                }
                                AnimatedVisibility(visible = simklManualOpen) {
                                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                        OutlinedTextField(value = simklSecretText, onValueChange = { simklSecretText = it }, label = { Text("Simkl Client Secret (optional)") }, singleLine = true, colors = fieldColors, modifier = Modifier.fillMaxWidth())
                                        LiquidGlassButton(onClick = { if (simklIdText.isNotBlank()) onStartSimklAuth(simklIdText) }, backdrop = backdrop, modifier = Modifier.fillMaxWidth()) {
                                            Text(if (simklPinCode != null) "Enter ${simklPinCode.userCode} at simkl.com/pin" else "Pair via simkl.com/pin", color = Color.White, fontWeight = FontWeight.SemiBold)
                                        }
                                        OutlinedTextField(value = simklTokenText, onValueChange = { simklTokenText = it }, label = { Text("Or Simkl Access Token") }, singleLine = true, colors = fieldColors, modifier = Modifier.fillMaxWidth())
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
                    OutlinedTextField(value = anilistTokenText, onValueChange = { anilistTokenText = it }, label = { Text("AniList Access Token") }, singleLine = true, colors = fieldColors, modifier = Modifier.fillMaxWidth())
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
                    .clip(RoundedCornerShape(22.dp))
                    .clickable { listsCardOpen = !listsCardOpen },
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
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
                                    IconButton(onClick = { onRemoveCustomList(cl.id) }) {
                                        Icon(Icons.Rounded.DeleteOutline, contentDescription = "Delete list", tint = palette.textMuted)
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
                    .clip(RoundedCornerShape(22.dp))
                    .clickable { keysCardOpen = !keysCardOpen },
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("TMDB & AudD Keys (Optional)", style = MaterialTheme.typography.titleMedium, color = Color.White, fontWeight = FontWeight.Bold)
                            Text("Optional advanced cast credits & audio recognition keys", style = MaterialTheme.typography.labelSmall, color = palette.textMuted)
                        }
                        Icon(if (keysCardOpen) Icons.Rounded.KeyboardArrowUp else Icons.Rounded.KeyboardArrowDown, contentDescription = null, tint = Color.White)
                    }
                    AnimatedVisibility(visible = keysCardOpen) {
                        val fieldColors = OutlinedTextFieldDefaults.colors(focusedBorderColor = Color.White, unfocusedBorderColor = palette.border, focusedTextColor = Color.White, unfocusedTextColor = Color.White)
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            OutlinedTextField(value = tmdbKeyText, onValueChange = { tmdbKeyText = it; metaSavedHint = false }, label = { Text("TMDB API Key (optional)") }, singleLine = true, colors = fieldColors, modifier = Modifier.fillMaxWidth())
                            OutlinedTextField(value = auddTokenText, onValueChange = { auddTokenText = it; metaSavedHint = false }, label = { Text("AudD Song API Token (optional)") }, singleLine = true, colors = fieldColors, modifier = Modifier.fillMaxWidth())
                            LiquidGlassButton(onClick = { onSaveTmdbAndAuddKeys(tmdbKeyText, auddTokenText); metaSavedHint = true }, backdrop = backdrop, primaryWhite = true, modifier = Modifier.fillMaxWidth()) {
                                Text(if (metaSavedHint) "Keys Saved ✓" else "Save API Keys", color = Color.Black, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SourcesSection(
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
    // Stream-filter drafts, seeded from the persisted rules; saved explicitly.
    var includeText by remember(streamIncludeText) { mutableStateOf(streamIncludeText) }
    var excludeText by remember(streamExcludeText) { mutableStateOf(streamExcludeText) }
    val preferredSourceOptions = remember(enabledAddonNames) {
        (listOf("HDHub4u", "4KHDHub", "YTS", "Knaben", "Streambert", "Cinextma", "CinePro", "VidSrc · MoonGetter") + enabledAddonNames)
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
                Text("Preferred sources", style = MaterialTheme.typography.titleMedium, color = Color.White)
                Text(
                    "Streams from preferred sources are shown first.",
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.textMuted,
                )
                if (preferredSourceOptions.isEmpty()) {
                    Text("No sources available.", style = MaterialTheme.typography.bodySmall, color = palette.textMuted)
                } else {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        preferredSourceOptions.forEach { label ->
                            val selected = preferredSourceLabels.any { it.equals(label, ignoreCase = true) }
                            LiquidGlassChip(
                                label = label,
                                selected = selected,
                                onClick = { onToggleSourcePreferred(label, !selected) },
                                backdrop = backdrop,
                            )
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
                    checked = sourceToggles["app_beta"] ?: false,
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
                    IconButton(onClick = { onRemoveGenericSite(siteBase) }, modifier = Modifier.size(34.dp)) {
                        Icon(Icons.Rounded.DeleteOutline, contentDescription = "Remove site", tint = palette.textMuted, modifier = Modifier.size(18.dp))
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DownloadsSettingsPanel(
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
private fun InstalledRepoCard(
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
                IconButton(onClick = onRemove, modifier = Modifier.size(34.dp)) {
                    Icon(Icons.Rounded.DeleteOutline, contentDescription = "Delete repo", tint = Color(0xFFFF6B81), modifier = Modifier.size(18.dp))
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

@Composable
private fun DebridPanel(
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
                        onValueChange = { tsText = it; savedMsg = false },
                        label = { Text("TorrServe URL") },
                        placeholder = { Text("http://127.0.0.1:8090") },
                        singleLine = true,
                        colors = fieldColors,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = rdText,
                            onValueChange = { rdText = it; savedMsg = false },
                            label = { Text("Real-Debrid API Token") },
                            placeholder = { Text("Bearer token") },
                            singleLine = true,
                            colors = fieldColors,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = { onVerifyServiceKey("realdebrid", rdText) }, enabled = !debridVerifyBusy) {
                            Text(if (debridVerifyBusy) "Verifying…" else "Verify")
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = tbText,
                            onValueChange = { tbText = it; savedMsg = false },
                            label = { Text("TorBox API Key") },
                            placeholder = { Text("Optional API key") },
                            singleLine = true,
                            colors = fieldColors,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = { onVerifyServiceKey("torbox", tbText) }, enabled = !debridVerifyBusy) {
                            Text(if (debridVerifyBusy) "Verifying…" else "Verify")
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = adText,
                            onValueChange = { adText = it; savedMsg = false },
                            label = { Text("AllDebrid API Key") },
                            placeholder = { Text("Optional API key") },
                            singleLine = true,
                            colors = fieldColors,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = { onVerifyServiceKey("alldebrid", adText) }, enabled = !debridVerifyBusy) {
                            Text(if (debridVerifyBusy) "Verifying…" else "Verify")
                        }
                    }
                    OutlinedTextField(
                        value = pmText,
                        onValueChange = { pmText = it; savedMsg = false },
                        label = { Text("Premiumize API Key") },
                        placeholder = { Text("Optional API key") },
                        singleLine = true,
                        colors = fieldColors,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    debridVerifyMessage?.let { msg ->
                        Text(msg, style = MaterialTheme.typography.bodySmall, color = authStatusColor(msg))
                    }
                    if (savedMsg) {
                        Text("Saved Debrid & TorrServe settings.", style = MaterialTheme.typography.bodySmall, color = Color(0xFF6EE7B7))
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        LiquidGlassButton(
                            onClick = {
                                onSave(tsText, rdText, tbText, adText)
                                onSavePremiumizeKey(pmText)
                                savedMsg = true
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
                                onSave("", "", "", "")
                                savedMsg = true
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PlaybackPanel(
    autoPlayBest: Boolean,
    autoPlayNextEpisode: Boolean = false,
    engineMode: PlaybackEngineMode,
    backdrop: Backdrop,
    onBack: () -> Unit,
    onAutoPlayChange: (Boolean) -> Unit,
    onAutoPlayNextEpisodeChange: (Boolean) -> Unit = {},
    onEngineChange: (PlaybackEngineMode) -> Unit,
) {
    val palette = LocalFluxPalette.current
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .verticalEdgeFade(topFade = 10.dp, bottomFade = 14.dp),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 118.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            SettingsSubHeader(title = "Playback Engine", backdrop = backdrop, onBack = onBack)
        }
        item {
            LiquidGlassCard(backdrop = backdrop, cornerRadius = 22.dp, lightweight = true) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Text("Decoder Mode", style = MaterialTheme.typography.titleMedium, color = Color.White)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        PlaybackEngineMode.entries.forEach { mode ->
                            LiquidGlassChip(
                                label = mode.label,
                                selected = mode == engineMode,
                                onClick = { onEngineChange(mode) },
                                backdrop = backdrop,
                            )
                        }
                    }
                    Text(
                        text = "Hardware Probe: ${DeviceCapabilities.current.summary()}",
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.textMuted,
                    )
                    SettingsHairline()
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Auto-Play Best Stream", style = MaterialTheme.typography.titleMedium, color = Color.White)
                            Text(
                                "Ranks compatible releases first and launches playback immediately.",
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.textMuted,
                            )
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        LiquidGlassToggle(
                            checked = autoPlayBest,
                            onCheckedChange = onAutoPlayChange,
                            backdrop = backdrop,
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Auto-Play Next Episode", style = MaterialTheme.typography.titleMedium, color = Color.White)
                            Text(
                                "When on, the next episode starts automatically with the best pre-fetched stream. When off, Next opens manual stream selection.",
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.textMuted,
                            )
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        LiquidGlassToggle(
                            checked = autoPlayNextEpisode,
                            onCheckedChange = onAutoPlayNextEpisodeChange,
                            backdrop = backdrop,
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SubtitlesPanel(
    style: SubtitleStyleConfig,
    preferredSubtitleLanguage: String = "en",
    subdlApiKey: String = "",
    backdrop: Backdrop,
    onBack: () -> Unit,
    onUpdate: (SubtitleStyleConfig) -> Unit,
    onReset: () -> Unit,
    onPreferredLanguageChange: (String) -> Unit = {},
    onSaveSubdlApiKey: (String) -> Unit = {},
) {
    var subdlText by remember(subdlApiKey) { mutableStateOf(subdlApiKey) }
    var subdlSaved by remember { mutableStateOf(false) }
    val palette = LocalFluxPalette.current
    val swatches = listOf(
        "White" to 0xFFFFFFFFL,
        "Yellow" to 0xFFFFE066L,
        "Cyan" to 0xFF7CE7FFL,
        "Green" to 0xFF6EE7B7L,
    )
    // ISO 639-1 codes understood by SubtitleLanguagePreference.canonical().
    val preferredSubtitleLanguages = listOf(
        "en" to "English", "es" to "Spanish", "fr" to "French", "de" to "German",
        "hi" to "Hindi", "ar" to "Arabic", "pt" to "Portuguese", "ja" to "Japanese",
        "ko" to "Korean", "ru" to "Russian", "it" to "Italian", "zh" to "Chinese",
        "bn" to "Bengali", "bg" to "Bulgarian", "tr" to "Turkish", "nl" to "Dutch",
        "pl" to "Polish", "sv" to "Swedish", "da" to "Danish", "fi" to "Finnish",
        "no" to "Norwegian", "cs" to "Czech", "hu" to "Hungarian", "el" to "Greek",
        "he" to "Hebrew", "id" to "Indonesian", "ms" to "Malay", "ml" to "Malayalam",
        "th" to "Thai", "vi" to "Vietnamese", "uk" to "Ukrainian", "fa" to "Persian",
        "ur" to "Urdu", "ta" to "Tamil", "te" to "Telugu", "mr" to "Marathi",
        "pa" to "Punjabi",
    )
    // A stored language outside the list above still gets its own chip.
    val currentLanguageCode = SubtitleLanguagePreference.canonical(preferredSubtitleLanguage)
    val subtitleLanguageOptions = if (
        currentLanguageCode.isNotBlank() &&
        preferredSubtitleLanguages.none { SubtitleLanguagePreference.canonical(it.first) == currentLanguageCode }
    ) {
        preferredSubtitleLanguages + (currentLanguageCode to currentLanguageCode.uppercase())
    } else {
        preferredSubtitleLanguages
    }

    // Slider drag state: labels/preview read these live, but persist (onUpdate -> prefs)
    // only once in onValueChangeFinished instead of on every drag tick.
    var fontSizeDragValue by remember { mutableStateOf<Float?>(null) }
    var backgroundOpacityDragValue by remember { mutableStateOf<Float?>(null) }
    var bottomPaddingDragValue by remember { mutableStateOf<Float?>(null) }
    val displayedFontSizeSp = fontSizeDragValue ?: style.fontSizeSp
    val displayedBackgroundOpacity = backgroundOpacityDragValue ?: style.backgroundOpacity
    val displayedBottomPaddingDp = bottomPaddingDragValue ?: style.bottomPaddingDp

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .verticalEdgeFade(topFade = 10.dp, bottomFade = 14.dp),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 118.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            SettingsSubHeader(title = "Subtitles", backdrop = backdrop, onBack = onBack)
        }

        // Interactive live preview stage
        item {
            LiquidGlassCard(backdrop = backdrop, cornerRadius = 22.dp, lightweight = true) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(176.dp)
                        .background(Color(0xFF0A0D16)),
                ) {
                    Text(
                        text = "PREVIEW",
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.textMuted,
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(14.dp),
                    )
                    val bottomPad = (displayedBottomPaddingDp * 0.45f).dp.coerceIn(6.dp, 36.dp)
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(horizontal = 16.dp, vertical = bottomPad)
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color.Black.copy(alpha = displayedBackgroundOpacity))
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                    ) {
                        Text(
                            text = "This is how your subtitles will appear\nduring playback.",
                            color = Color(style.textColorHex.toInt()),
                            fontSize = (displayedFontSizeSp * 0.86f).sp,
                            fontWeight = if (style.bold || style.fontStyle == SubtitleFontStyle.SANS_BOLD) FontWeight.Bold else FontWeight.Medium,
                            fontFamily = when (style.fontStyle) {
                                SubtitleFontStyle.SERIF -> androidx.compose.ui.text.font.FontFamily.Serif
                                SubtitleFontStyle.MONOSPACE -> androidx.compose.ui.text.font.FontFamily.Monospace
                                else -> androidx.compose.ui.text.font.FontFamily.SansSerif
                            },
                            textAlign = TextAlign.Center,
                            style = MaterialTheme.typography.bodyLarge.copy(
                                shadow = if (style.edgeStyle != SubtitleEdgeStyle.NONE) {
                                    Shadow(
                                        color = Color.Black.copy(alpha = 0.9f),
                                        blurRadius = if (style.edgeStyle == SubtitleEdgeStyle.OUTLINE) 4f else 8f,
                                    )
                                } else null,
                            ),
                        )
                    }
                }
            }
        }

        item {
            LiquidGlassCard(backdrop = backdrop, cornerRadius = 22.dp, lightweight = true) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Preferred Language", style = MaterialTheme.typography.titleMedium, color = Color.White)
                        Text(
                            "Subtitles in this language are ordered first when picking a track.",
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.textMuted,
                        )
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            subtitleLanguageOptions.forEach { (code, name) ->
                                LiquidGlassChip(
                                    label = name,
                                    selected = SubtitleLanguagePreference.canonical(code) ==
                                        SubtitleLanguagePreference.canonical(preferredSubtitleLanguage),
                                    onClick = { onPreferredLanguageChange(code) },
                                    backdrop = backdrop,
                                )
                            }
                        }
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Subdl API Key", style = MaterialTheme.typography.titleMedium, color = Color.White)
                        Text(
                            "Optional free key from subdl.com/panel/api — adds Subdl as another subtitle source alongside OpenSubtitles.",
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.textMuted,
                        )
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            OutlinedTextField(
                                value = subdlText,
                                onValueChange = { subdlText = it; subdlSaved = false },
                                label = { Text("Subdl API Key") },
                                placeholder = { Text("Optional") },
                                singleLine = true,
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = Color.White,
                                    unfocusedBorderColor = palette.border,
                                    focusedTextColor = Color.White,
                                    unfocusedTextColor = Color.White,
                                ),
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(onClick = {
                                onSaveSubdlApiKey(subdlText)
                                subdlSaved = true
                            }) {
                                Text(if (subdlSaved) "Saved" else "Save")
                            }
                        }
                    }

                    SettingsHairline()

                    Column {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Font Size", style = MaterialTheme.typography.titleMedium, color = Color.White)
                            Text("${displayedFontSizeSp.toInt()} sp", style = MaterialTheme.typography.labelLarge, color = palette.accent)
                        }
                        Slider(
                            value = displayedFontSizeSp,
                            onValueChange = { fontSizeDragValue = it },
                            onValueChangeFinished = {
                                fontSizeDragValue?.let { onUpdate(style.copy(fontSizeSp = it)) }
                                fontSizeDragValue = null
                            },
                            valueRange = 14f..34f,
                            colors = SliderDefaults.colors(
                                thumbColor = Color.White,
                                activeTrackColor = Color.White,
                                inactiveTrackColor = Color.White.copy(alpha = 0.2f),
                            ),
                        )
                    }

                    SettingsHairline()

                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Font", style = MaterialTheme.typography.titleMedium, color = Color.White)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            SubtitleFontStyle.entries.forEach { font ->
                                LiquidGlassChip(
                                    label = font.label,
                                    selected = style.fontStyle == font,
                                    onClick = { onUpdate(style.copy(fontStyle = font)) },
                                    backdrop = backdrop,
                                )
                            }
                        }
                    }

                    SettingsHairline()

                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Text Color", style = MaterialTheme.typography.titleMedium, color = Color.White)
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            swatches.forEach { (name, hex) ->
                                val selected = style.textColorHex == hex
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(100.dp))
                                        .background(if (selected) Color.White.copy(alpha = 0.16f) else Color.White.copy(alpha = 0.06f))
                                        .border(
                                            width = if (selected) 1.2.dp else 0.7.dp,
                                            color = if (selected) Color.White else Color.White.copy(alpha = 0.16f),
                                            shape = RoundedCornerShape(100.dp),
                                        )
                                        .clickable { onUpdate(style.copy(textColorHex = hex)) }
                                        .padding(horizontal = 10.dp, vertical = 6.dp),
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(12.dp)
                                            .clip(RoundedCornerShape(100.dp))
                                            .background(Color(hex.toInt())),
                                    )
                                    Text(name, style = MaterialTheme.typography.labelMedium, color = Color.White)
                                }
                            }
                        }
                    }

                    SettingsHairline()

                    Column {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Background Opacity", style = MaterialTheme.typography.titleMedium, color = Color.White)
                            Text("${(displayedBackgroundOpacity * 100).toInt()}%", style = MaterialTheme.typography.labelLarge, color = palette.accent)
                        }
                        Slider(
                            value = displayedBackgroundOpacity,
                            onValueChange = { backgroundOpacityDragValue = it },
                            onValueChangeFinished = {
                                backgroundOpacityDragValue?.let { onUpdate(style.copy(backgroundOpacity = it)) }
                                backgroundOpacityDragValue = null
                            },
                            valueRange = 0f..0.85f,
                            colors = SliderDefaults.colors(
                                thumbColor = Color.White,
                                activeTrackColor = Color.White,
                                inactiveTrackColor = Color.White.copy(alpha = 0.2f),
                            ),
                        )
                    }

                    SettingsHairline()

                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Edge Style", style = MaterialTheme.typography.titleMedium, color = Color.White)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            SubtitleEdgeStyle.entries.forEach { edge ->
                                LiquidGlassChip(
                                    label = edge.label,
                                    selected = style.edgeStyle == edge,
                                    onClick = { onUpdate(style.copy(edgeStyle = edge)) },
                                    backdrop = backdrop,
                                )
                            }
                        }
                    }

                    SettingsHairline()

                    Column {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Bottom Position", style = MaterialTheme.typography.titleMedium, color = Color.White)
                            Text("${displayedBottomPaddingDp.toInt()} dp", style = MaterialTheme.typography.labelLarge, color = palette.accent)
                        }
                        Slider(
                            value = displayedBottomPaddingDp,
                            onValueChange = { bottomPaddingDragValue = it },
                            onValueChangeFinished = {
                                bottomPaddingDragValue?.let { onUpdate(style.copy(bottomPaddingDp = it)) }
                                bottomPaddingDragValue = null
                            },
                            valueRange = 12f..76f,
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
                            Text("Bold Text", style = MaterialTheme.typography.titleMedium, color = Color.White)
                            Text(
                                "Improves readability on bright HDR scenes.",
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.textMuted,
                            )
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        LiquidGlassToggle(
                            checked = style.bold,
                            onCheckedChange = { onUpdate(style.copy(bold = it)) },
                            backdrop = backdrop,
                        )
                    }

                    LiquidGlassButton(
                        onClick = onReset,
                        backdrop = backdrop,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("Reset Subtitle Defaults", color = Color.White, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}

@Composable
private fun MirrorsPanel(
    hdhubOverride: String,
    fourKOverride: String,
    ytsOverride: String = "",
    knabenOverride: String = "",
    diagnosticState: DiagnosticState,
    backdrop: Backdrop,
    onBack: () -> Unit,
    onSaveUrls: (String, String, String, String) -> Unit,
    onResetUrls: () -> Unit,
    onRunDiagnostics: () -> Unit,
) {
    val palette = LocalFluxPalette.current
    var hdhubText by remember(hdhubOverride) { mutableStateOf(hdhubOverride) }
    var fourkText by remember(fourKOverride) { mutableStateOf(fourKOverride) }
    var ytsText by remember(ytsOverride) { mutableStateOf(ytsOverride) }
    var knabenText by remember(knabenOverride) { mutableStateOf(knabenOverride) }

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
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        LiquidGlassButton(
                            onClick = { onSaveUrls(hdhubText, fourkText, ytsText, knabenText) },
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

@Composable
private fun SettingsSubHeader(
    title: String,
    backdrop: Backdrop,
    onBack: () -> Unit,
    trailing: (@Composable () -> Unit)? = null,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LiquidGlassOrb(onClick = onBack, backdrop = backdrop, size = 40.dp) {
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                contentDescription = "Back",
                tint = Color.White,
                modifier = Modifier.size(20.dp),
            )
        }
        Spacer(modifier = Modifier.width(12.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.headlineMedium,
            color = Color.White,
            modifier = Modifier.weight(1f),
        )
        trailing?.invoke()
    }
}

@Composable
private fun SettingsSectionLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelLarge,
        color = LocalFluxPalette.current.textMuted,
        modifier = Modifier.padding(horizontal = 4.dp),
    )
}

@Composable
private fun SettingsGroupSection(
    title: String,
    backdrop: Backdrop,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SettingsSectionLabel(title)
        LiquidGlassCard(backdrop = backdrop, cornerRadius = 22.dp, lightweight = true) {
            Column(modifier = Modifier.fillMaxWidth(), content = content)
        }
    }
}

@Composable
private fun SettingsHubTile(
    icon: ImageVector,
    iconTint: Color,
    title: String,
    subtitle: String,
    badge: String,
    onClick: () -> Unit,
) {
    val palette = LocalFluxPalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(iconTint.copy(alpha = 0.14f))
                .border(0.7.dp, iconTint.copy(alpha = 0.28f), RoundedCornerShape(12.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = null, tint = iconTint, modifier = Modifier.size(20.dp))
        }
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = Color.White)
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = palette.textMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(modifier = Modifier.width(8.dp))
        SmallBadge(badge, Color.White.copy(alpha = 0.10f), Color.White.copy(alpha = 0.88f))
        Spacer(modifier = Modifier.width(4.dp))
        Icon(
            imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
            contentDescription = null,
            tint = palette.textMuted,
            modifier = Modifier.size(20.dp),
        )
    }
}

@Composable
private fun OverviewStat(
    value: String,
    label: String,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = value,
            style = MaterialTheme.typography.headlineMedium,
            color = Color.White,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center,
        )
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = LocalFluxPalette.current.textMuted,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun VerticalStatDivider() {
    Box(
        modifier = Modifier
            .width(0.8.dp)
            .height(34.dp)
            .background(Color.White.copy(alpha = 0.12f)),
    )
}

@Composable
private fun SettingsHairline() {
    HorizontalDivider(
        thickness = 0.6.dp,
        color = Color.White.copy(alpha = 0.10f),
    )
}
