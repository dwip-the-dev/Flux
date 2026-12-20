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
    FLUX_STREAM,
    SUBTITLES,
    MIRRORS,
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
    framextvOverride: String = "",
    providerUrls: ProviderUrlOverrides = ProviderUrlOverrides(),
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
    stremioCoreBusy: Boolean = false,
    onSyncStremioNow: () -> Unit = {},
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
    onSaveUrls: (String, String, String, String, String) -> Unit,
    onSaveProviderUrls: (String, String, String, String, String, String) -> Unit = { _, _, _, _, _, _ -> },
    onResetUrls: () -> Unit,
    onAutoPlayChange: (Boolean) -> Unit,
    onEngineChange: (PlaybackEngineMode) -> Unit,
    lanCastAudioPhone: Boolean = true,
    onLanCastAudioPhoneChange: (Boolean) -> Unit = {},
    lanCastServerRunning: Boolean = false,
    lanCastServerUrl: String? = null,
    lanCastAutoOnPlay: Boolean = false,
    onLanCastStartServer: () -> Unit = {},
    onLanCastStopServer: () -> Unit = {},
    onLanCastAutoOnPlayChange: (Boolean) -> Unit = {},
    onOpenQrScanner: () -> Unit = {},
    defaultLanguage: String = "",
    onDefaultLanguageChange: (String) -> Unit = {},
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
                premiumizeKey = premiumizeKey,
                engineMode = engineMode,
                lanCastAudioPhone = lanCastAudioPhone,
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
                stremioCoreBusy = stremioCoreBusy,
                onSyncStremioNow = onSyncStremioNow,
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
                onOpenQrScanner = onOpenQrScanner,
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

            SettingsDestination.FLUX_STREAM -> FluxStreamPanel(
                audioToPhone = lanCastAudioPhone,
                backdrop = backdrop,
                onBack = { activePanel = SettingsDestination.HUB },
                onAudioPhoneChange = onLanCastAudioPhoneChange,
                serverRunning = lanCastServerRunning,
                serverUrl = lanCastServerUrl,
                onStartServer = onLanCastStartServer,
                onStopServer = onLanCastStopServer,
                autoCastOnPlay = lanCastAutoOnPlay,
                onAutoCastOnPlayChange = onLanCastAutoOnPlayChange,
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
                defaultLanguage = defaultLanguage,
                onDefaultLanguageChange = onDefaultLanguageChange,
                onSaveSubdlApiKey = onSaveSubdlApiKey,
            )

            SettingsDestination.MIRRORS -> MirrorsPanel(
                hdhubOverride = hdhubOverride,
                fourKOverride = fourKOverride,
                ytsOverride = ytsOverride,
                knabenOverride = knabenOverride,
                framextvOverride = framextvOverride,
                providerUrls = providerUrls,
                diagnosticState = diagnosticState,
                backdrop = backdrop,
                onBack = { activePanel = SettingsDestination.HUB },
                onSaveUrls = onSaveUrls,
                onSaveProviderUrls = onSaveProviderUrls,
                onResetUrls = onResetUrls,
                onRunDiagnostics = onRunDiagnostics,
            )
        }
    }
}
