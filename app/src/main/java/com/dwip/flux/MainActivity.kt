package com.dwip.flux

import android.app.Activity
import android.app.PictureInPictureParams
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.util.Rational
import android.widget.Toast
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.ui.platform.LocalContext
import com.dwip.flux.data.TorrentSearchAggregator
import androidx.activity.BackEventCompat
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.SideEffect
import com.dwip.flux.ui.NetflixFluxIntroOverlay
import com.dwip.flux.ui.ProviderUrlOverrides
import com.dwip.flux.ui.QrScannerScreen
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import com.dwip.flux.data.DeviceCapabilities
import com.dwip.flux.ui.AmbientAuroraWallpaper
import com.dwip.flux.ui.DetailScreen
import com.dwip.flux.ui.EmbedPlayerScreen
import com.dwip.flux.ui.FirstLaunchOnboardingScreen
import com.dwip.flux.ui.FloatingGlassNavBar
import com.dwip.flux.ui.FluxMotion
import com.dwip.flux.ui.FluxTheme
import com.dwip.flux.ui.FluxViewModel
import com.dwip.flux.ui.HomeScreen
import com.dwip.flux.ui.InAppPipMiniPlayer
import com.dwip.flux.ui.LibraryScreen
import com.dwip.flux.ui.PersonDetailScreen
import com.dwip.flux.ui.PlayerScreen
import com.dwip.flux.ui.ProfilePinEntryScreen
import com.dwip.flux.ui.ProfileScreen
import com.dwip.flux.ui.SearchScreen
import com.dwip.flux.ui.SettingsDestination
import com.dwip.flux.ui.SettingsScreen
import com.dwip.flux.ui.AdminAnnouncementDialog
import com.dwip.flux.ui.UpdatePopupDialog
import com.dwip.flux.ui.TraktWebAuthDialog
import com.dwip.flux.data.FluxTelemetry
import com.dwip.flux.ui.WhosWatchingFullScreen
import com.dwip.flux.ui.glass.LiquidGlassButton
import com.dwip.flux.ui.glass.LiquidGlassCard
import com.kashif_e.backdrop.backdrops.layerBackdrop
import com.kashif_e.backdrop.backdrops.rememberLayerBackdrop

class MainActivity : ComponentActivity() {
    private var incomingDeepLink by mutableStateOf<String?>(null)
    private var activeFullscreenPlayer = false
    private val heartbeatHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val heartbeatRunnable = object : Runnable {
        override fun run() {
            FluxTelemetry.heartbeat(this@MainActivity)
            heartbeatHandler.postDelayed(this, 120_000L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        FluxTelemetry.onAppOpen(this)
        incomingDeepLink = intent?.dataString
        setContent {
            FluxRoot(
                incomingDeepLink = incomingDeepLink,
                // Clear the retained Intent too: otherwise activity recreation re-reads
                // intent.dataString and re-delivers (re-installs) the consumed deep link.
                onDeepLinkConsumed = {
                    incomingDeepLink = null
                    setIntent(Intent())
                },
                onFullscreenPlayerChanged = { activeFullscreenPlayer = it },
            )
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        intent.dataString?.let { uri ->
            incomingDeepLink = uri
        }
    }

    override fun onResume() {
        super.onResume()
        heartbeatHandler.removeCallbacks(heartbeatRunnable)
        heartbeatRunnable.run()
    }

    override fun onPause() {
        heartbeatHandler.removeCallbacks(heartbeatRunnable)
        super.onPause()
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (activeFullscreenPlayer && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            runCatching {
                val builder = PictureInPictureParams.Builder()
                    .setAspectRatio(Rational(16, 9))
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    builder.setAutoEnterEnabled(true)
                        .setSeamlessResizeEnabled(true)
                }
                enterPictureInPictureMode(builder.build())
            }
        }
    }
}

private val TABS = listOf(
    "Home" to Icons.Rounded.Home,
    "Search" to Icons.Rounded.Search,
    "Library" to Icons.Rounded.Bookmark,
    "Settings" to Icons.Rounded.Settings,
)

private enum class RootLayer { TABS, DETAIL, PERSON, PLAYER, EMBED }

@Composable
private fun FluxRoot(
    incomingDeepLink: String? = null,
    onDeepLinkConsumed: () -> Unit = {},
    onFullscreenPlayerChanged: (Boolean) -> Unit = {},
    vm: FluxViewModel = viewModel(),
) {
    FluxTheme(
        preset = vm.themePreset,
        appearance = vm.appearanceConfig,
        effectiveGlassStyle = vm.effectiveGlassStyle,
    ) {
        // Saveable so recreation (rotation/process restore) keeps the tab
        // the user was on instead of always landing back on Home.
        var activeTab by rememberSaveable { mutableIntStateOf(0) }
        var heroArtworkUrl by remember { mutableStateOf<String?>(null) }

        // Settled-hero tint producer: HomeScreen reports the settled page's
        // artwork via onHeroArtworkChanged -> heroArtworkUrl; extraction is
        // seq-guarded + LRU-cached in the VM/extractor.
        LaunchedEffect(heroArtworkUrl) {
            vm.refreshHeroTint(heroArtworkUrl)
        }

        // Deep links arriving while a PIN-locked profile is locked are
        // deferred (not dispatched, not dropped): an attacker link must
        // never reach the install/OAuth handlers before authentication.
        var deferredDeepLink by rememberSaveable { mutableStateOf<String?>(null) }
        LaunchedEffect(incomingDeepLink) {
            val link = incomingDeepLink
            if (!link.isNullOrBlank()) {
                if (vm.lockedProfileKey != null) {
                    deferredDeepLink = link
                } else if (!vm.handleTraktRedirectIfPresent(link)) {
                    vm.handleInstallDeepLink(link)
                }
            }
            // Consume blank links too: leaving "" in state/Intent would re-deliver a
            // no-op blank on every recreation and never clear the retained Intent.
            if (link != null) {
                onDeepLinkConsumed()
            }
        }
        LaunchedEffect(vm.lockedProfileKey) {
            if (vm.lockedProfileKey == null) {
                val link = deferredDeepLink
                if (!link.isNullOrBlank()) {
                    deferredDeepLink = null
                    if (!vm.handleTraktRedirectIfPresent(link)) {
                        vm.handleInstallDeepLink(link)
                    }
                }
            }
        }

        LaunchedEffect(Unit) {
            // Every app open re-checks immediately (throttle bypassed; a
            // dismissed version still stays dismissed); the 6h loop after
            // that keeps the normal 24h throttle.
            var firstCheck = true
            while (true) {
                vm.checkForAppUpdate(bypassThrottle = firstCheck)
                firstCheck = false
                delay(6L * 60L * 60L * 1000L)
            }
        }

        LaunchedEffect(Unit) {
            // Admin notices arrive within ~5 minutes while the app is open
            // (including during playback — this loop is independent of the
            // UI/player state and never requires a restart).
            while (isActive) {
                vm.checkAdminAnnouncement()
                delay(5L * 60L * 1000L)
            }
        }

        LaunchedEffect(vm.requestSwitchToSettings) {
            if (vm.requestSwitchToSettings) {
                // Never kill a docked mini-player on the way to Settings (e.g. the
                // download-config paths fire from DETAIL while a mini is docked over
                // it): the deep-link guard in the VM already avoids switching when
                // any session exists, and the download paths close DETAIL themselves.
                // Re-check at effect time: playback may have started between
                // the deep link being handled and this effect running, and a
                // just-started fullscreen player must not be yanked away.
                val session = vm.playerSession
                if (session == null || session.isPipDocked) {
                    if (session?.isPipDocked != true) {
                        vm.closePlayer()
                    }
                    vm.closeDetail()
                    activeTab = 3
                }
                vm.consumeDeepLinkNavigation()
            }
        }

        // Ambient wallpaper backdrop (for cards inside scrollable containers)
        val ambientBackdrop = rememberLayerBackdrop()
        // Live content backdrop capturing the actual rendered tab screen (for floating nav dock refraction)
        val liveContentBackdrop = rememberLayerBackdrop()

        val playerSession = vm.playerSession
        val detailState = vm.detailState
        val personState = vm.personState
        val embedSession = vm.embedSession
        val activeLayer = when {
            playerSession != null && !playerSession.isPipDocked -> RootLayer.PLAYER
            embedSession != null -> RootLayer.EMBED
            personState.queryName.isNotBlank() -> RootLayer.PERSON
            detailState.item != null -> RootLayer.DETAIL
            else -> RootLayer.TABS
        }

        // Synchronous (SideEffect, applied with the composition) rather than a
        // LaunchedEffect: onUserLeaveHint right after the first PLAYER frame must
        // already see activeFullscreenPlayer == true for system PiP to engage.
        SideEffect {
            onFullscreenPlayerChanged(activeLayer == RootLayer.PLAYER)
        }

        // Entering fullscreen playback dismisses the detail sheets that launched it
        // (same item only). launchPlayer doesn't reset streamSheetOpen /
        // downloadSheetOpen, so otherwise the flags survive underneath PLAYER: the
        // outgoing DETAIL layer's sheet BackHandler outranks PLAYER's during the
        // exit transition, and closing/docking the player resurrects the stale
        // sheet over DETAIL instead of landing on the clean detail page.
        LaunchedEffect(activeLayer, playerSession?.item?.id) {
            val session = vm.playerSession ?: return@LaunchedEffect
            if (activeLayer == RootLayer.PLAYER && vm.detailState.item?.id == session.item.id) {
                if (vm.detailState.streamSheetOpen) vm.dismissStreamSheet()
                if (vm.detailState.downloadSheetOpen || vm.detailState.previewOption != null || vm.detailState.previewBusy) {
                    vm.dismissDownloadSheet()
                }
            }
        }

        // M2 (PiP double-playback): AnimatedContent keeps the outgoing PLAYER
        // layer composed until its exit animation finishes, so the docked mini
        // player must not create its ExoPlayer until that layer is disposed
        // (which also releases the fullscreen player). The PLAYER branch below
        // maintains playerLayerComposed via SideEffect/DisposableEffect, so
        // playback resumes on the real exit completion, not a guessed delay.
        // previousActiveLayer covers the first frame after leaving PLAYER,
        // before those effects have refreshed for the new layer.
        var playerLayerComposed by remember { mutableStateOf(false) }
        var previousActiveLayer by remember { mutableStateOf(activeLayer) }
        val playerExitSettled = !playerLayerComposed &&
            !(previousActiveLayer == RootLayer.PLAYER && activeLayer != RootLayer.PLAYER)
        SideEffect { previousActiveLayer = activeLayer }

        // Recomposition hygiene: these derivations used to run inline on every
        // FluxRoot recomposition (map/filter over the full lists). Remember
        // them keyed on their source lists so they only recompute when the
        // watchlist/addons actually change.
        val watchlistIds = remember(vm.watchlist) { vm.watchlist.map { it.id }.toSet() }
        val enabledAddonNames = remember(vm.addons) { vm.addons.filter { it.enabled }.map { it.name } }

        // Calendar refs are built on demand when the Library tab opens
        // (throttled inside the VM), not at every cold start.
        LaunchedEffect(activeTab, activeLayer) {
            if (activeTab == 2 && activeLayer == RootLayer.TABS) vm.refreshCalendarRefs()
        }

        val context = LocalContext.current
        var lastBackPressAt by remember { mutableLongStateOf(0L) }
        // Netflix-style "F" zoom plays on every cold start (the app's launch
        // animation). rememberSaveable still survives rotation without
        // replaying (showIntro=false persists once finished); a fresh
        // process starts true again. seenIntro is still written on finish
        // for compatibility but no longer gates the animation.
        // Enter animation respects the Appearance setting (off = no F zoom).
        var showIntro by rememberSaveable { mutableStateOf(vm.appearanceConfig.enterAnimation) }
        var qrScannerOpen by remember { mutableStateOf(false) }
        // First-launch notification permission prompt (Android 13+): ask once
        // after the intro/onboarding has been passed so the runtime dialog
        // doesn't land on top of the FLUX animation. Notifications power the
        // announcement feed and episode-release alerts. Never re-prompts —
        // Settings → Downloads has a manual button.
        val notificationPermissionLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
            androidx.activity.result.contract.ActivityResultContracts.RequestPermission(),
        ) { _ ->
            vm.markNotificationPermissionAsked()
        }

        // PIN-launch hold: until the VM's async startup snapshot publishes,
        // do not compose the intro/onboarding on top of the (early-locked)
        // PIN gate — the intro block sits after the PIN gate in this Box,
        // so ungated it would cover the gate, and the tabs behind it are
        // still in their loading state. Released by startupSnapshotReady.
        val startupPinHold = vm.requirePinOnLaunch && !vm.startupSnapshotReady

        // First-launch notification permission prompt (Android 13+): ask once
        // after the intro/onboarding has been passed so the runtime dialog
        // doesn't land on top of the FLUX animation.
        LaunchedEffect(showIntro, vm.hasCompletedOnboarding, startupPinHold, vm.lockedProfileKey) {
            if (showIntro || !vm.hasCompletedOnboarding || startupPinHold || vm.lockedProfileKey != null) return@LaunchedEffect
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                !vm.notificationPermissionAsked &&
                androidx.core.content.ContextCompat.checkSelfPermission(
                    context,
                    android.Manifest.permission.POST_NOTIFICATIONS,
                ) != android.content.pm.PackageManager.PERMISSION_GRANTED
            ) {
                runCatching {
                    notificationPermissionLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                }
                vm.markNotificationPermissionAsked()
            }
        }

        // Predictive back: as the back gesture starts, the whole app
        // surface follows/zooms slightly (see the root Box graphicsLayer),
        // then the same layer logic as before runs when the gesture
        // commits. Nested screen BackHandlers (sheets, player overlays)
        // register later and still outrank this callback while enabled.
        var predictiveProgress by remember { mutableFloatStateOf(0f) }
        var predictiveEdge by remember { mutableIntStateOf(BackEventCompat.EDGE_LEFT) }
        val latestActiveLayer by rememberUpdatedState(activeLayer)
        val predictiveBackCallback = remember {
            object : OnBackPressedCallback(true) {
                override fun handleOnBackStarted(backEvent: BackEventCompat) {
                    predictiveEdge = backEvent.swipeEdge
                    predictiveProgress = backEvent.progress.coerceIn(0f, 1f)
                }

                override fun handleOnBackProgressed(backEvent: BackEventCompat) {
                    predictiveEdge = backEvent.swipeEdge
                    predictiveProgress = backEvent.progress.coerceIn(0f, 1f)
                }

                override fun handleOnBackCancelled() {
                    predictiveProgress = 0f
                }

                override fun handleOnBackPressed() {
                    predictiveProgress = 0f
                    when (latestActiveLayer) {
                        RootLayer.PLAYER -> vm.closePlayer()
                        RootLayer.EMBED -> vm.closeEmbedPlayer()
                        RootLayer.PERSON -> vm.closePersonDetail()
                        RootLayer.DETAIL -> {
                            val ds = vm.detailState
                            when {
                                ds.previewOption != null || ds.previewBusy -> vm.dismissDownloadPreview()
                                ds.downloadSheetOpen -> vm.dismissDownloadSheet()
                                ds.streamSheetOpen -> vm.dismissStreamSheet()
                                else -> vm.closeDetail()
                            }
                        }
                        RootLayer.TABS -> activeTab = 0
                    }
                }
            }
        }
        DisposableEffect(context) {
            val activity = context as? ComponentActivity
            activity?.onBackPressedDispatcher?.addCallback(activity, predictiveBackCallback)
            onDispose { predictiveBackCallback.remove() }
        }
        // Completing an install deferred for the unknown-sources grant:
        // when the user returns from system settings, retry the installer.
        DisposableEffect(context) {
            val activity = context as? ComponentActivity
            val observer = LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_RESUME) vm.retryPendingInstallIfPermitted()
            }
            activity?.lifecycle?.addObserver(observer)
            onDispose { activity?.lifecycle?.removeObserver(observer) }
        }
        SideEffect {
            // Disabled only on the Home tab, where the double-press
            // BackHandler below owns back instead.
            predictiveBackCallback.isEnabled =
                activeLayer != RootLayer.TABS || activeTab != 0
        }

        // Refresh-rate governor (API 30+): outside the PLAYER layer, prefer
        // the display's highest advertised mode (<= 120 Hz, see
        // DeviceCapabilities.maxSupportedRefreshRate) so Compose scrolling
        // and animations can use 90/120 Hz panels. During PLAYER the
        // preference is 0f (unset) — the video surface owns pacing and a
        // window hint must never fight content frame rate. SideEffect
        // applies it synchronously with the composition (same rationale as
        // the onFullscreenPlayerChanged SideEffect above); the lifecycle
        // observer clears it on ON_PAUSE/dispose so a backgrounded activity
        // never holds a high-refresh request, and re-applies it on ON_RESUME
        // in case no recomposition happens after returning.
        val maxRefreshRate = remember(context) {
            DeviceCapabilities.maxSupportedRefreshRate(context)
        }
        fun applyPreferredRefreshRate(rate: Float) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val activityWindow = (context as? Activity)?.window ?: return
                val attrs = activityWindow.attributes
                if (attrs.preferredRefreshRate != rate) {
                    attrs.preferredRefreshRate = rate
                    activityWindow.attributes = attrs
                }
            }
        }
        SideEffect {
            applyPreferredRefreshRate(
                if (activeLayer == RootLayer.PLAYER) 0f else maxRefreshRate,
            )
        }
        val refreshGovernorLifecycleOwner = context as? ComponentActivity
        DisposableEffect(refreshGovernorLifecycleOwner, maxRefreshRate) {
            val observer = LifecycleEventObserver { _, event ->
                when (event) {
                    Lifecycle.Event.ON_PAUSE -> applyPreferredRefreshRate(0f)
                    Lifecycle.Event.ON_RESUME -> applyPreferredRefreshRate(
                        if (latestActiveLayer == RootLayer.PLAYER) 0f else maxRefreshRate,
                    )
                    else -> Unit
                }
            }
            refreshGovernorLifecycleOwner?.lifecycle?.addObserver(observer)
            onDispose {
                refreshGovernorLifecycleOwner?.lifecycle?.removeObserver(observer)
                applyPreferredRefreshRate(0f)
            }
        }

        // On Home, double-press Back is required so single Back never closes Flux accidentally.
        BackHandler(enabled = activeLayer == RootLayer.TABS && activeTab == 0) {
            if (vm.homeState.filter != com.dwip.flux.ui.HomeFilter.ALL) {
                vm.setHomeFilter(com.dwip.flux.ui.HomeFilter.ALL)
            } else {
                val now = System.currentTimeMillis()
                if (now - lastBackPressAt < 2000L) {
                    (context as? Activity)?.moveTaskToBack(true)
                } else {
                    lastBackPressAt = now
                    Toast.makeText(context, "Press back again to exit Flux", Toast.LENGTH_SHORT).show()
                }
            }
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    val p = predictiveProgress
                    if (p > 0f) {
                        translationX = when (predictiveEdge) {
                            BackEventCompat.EDGE_RIGHT -> -p * size.width * 0.10f
                            else -> p * size.width * 0.10f
                        }
                        val s = 1f - 0.05f * p
                        scaleX = s
                        scaleY = s
                        alpha = 1f - 0.25f * p
                    }
                }
                .background(Color.Black),
        ) {
            AmbientAuroraWallpaper(
                artworkUrl = if (activeLayer == RootLayer.TABS && activeTab == 0) heroArtworkUrl else null,
                modifier = Modifier.layerBackdrop(ambientBackdrop),
            )

            AnimatedContent(
                targetState = activeLayer,
                transitionSpec = {
                    // FluxMotion.pageSpec preserves the pre-token 0.86/360 spring.
                    if (targetState.ordinal > initialState.ordinal) {
                        (slideInVertically(FluxMotion.pageSpec) { it / 8 } + scaleIn(initialScale = 0.96f) + fadeIn(FluxMotion.fadeInSpec)) togetherWith
                            (scaleOut(targetScale = 0.96f) + fadeOut(FluxMotion.fadeOutSpec))
                    } else {
                        (scaleIn(initialScale = 0.96f) + fadeIn(FluxMotion.fadeInSpec)) togetherWith
                            (slideOutVertically(FluxMotion.pageSpec) { it / 8 } + scaleOut(targetScale = 0.96f) + fadeOut(FluxMotion.fadeOutSpec))
                    }
                },
                label = "rootLayer",
            ) { layer ->
                when (layer) {
                    RootLayer.PLAYER -> {
                        val session = playerSession
                        if (session != null) {
                            SideEffect { playerLayerComposed = true }
                            DisposableEffect(Unit) {
                                onDispose { playerLayerComposed = false }
                            }
                            PlayerScreen(
                                session = session,
                                subtitleStyle = vm.subtitleStyle,
                                playerAudioConfig = vm.playerAudioConfig,
                                onAmbientLightChange = vm::setAmbientLightEnabled,
                                auddApiToken = vm.auddApiToken,
                                preferredSubtitleLanguage = vm.preferredSubtitleLanguage,
                                defaultLanguage = vm.defaultLanguage,
                                aiSubtitleHintSeen = vm.aiSubtitleHintSeen,
                                onAiSubtitleHintSeen = vm::markAiSubtitleHintSeen,
                                playerDefaults = vm.playerDefaults,
                                onSetPlayerDefaults = vm::savePlayerDefaults,
                                onSwitchOption = vm::switchPlayerOption,
                                onSwitchSourceFile = vm::switchPlayerSourceFile,
                                onTryAutoFailover = vm::tryAutoFailover,
                                onNextEpisodeClick = vm::openNextEpisodeStreamSelection,
                                onEpisodeCompleted = vm::markCurrentEpisodeComplete,
                                onDockPip = vm::dockPlayerInPip,
                                onRefreshSources = vm::refreshPlayerSources,
                                onSaveProgress = vm::savePlaybackProgress,
                                lanCastUi = vm.lanCastUi,
                                lanServer = vm.lanServer,
                                onStartLanCast = vm::startLanCast,
                                onStopLanCast = vm::stopLanCast,
                                onSetLanAudioToPhone = vm::setLanAudioSession,
                                autoCastOnPlay = vm.lanCastAutoOnPlay,
                                onLanManualSyncAdjust = vm::adjustLanManualSync,
                                onBack = vm::closePlayer,
                            )
                        }
                    }

                    RootLayer.EMBED -> {
                        val embed = embedSession
                        if (embed != null) {
                            // Keyed on the embed URL: advancing to the next
                            // provider recreates the whole screen (and its
                            // WebView) instead of keeping the stale page
                            // while the capture state resets.
                            androidx.compose.runtime.key(embed.embedUrl) {
                                EmbedPlayerScreen(
                                    session = embed,
                                    backdrop = ambientBackdrop,
                                    onClose = vm::closeEmbedPlayer,
                                    onMediaFound = vm::onEmbedMediaFound,
                                    onNextProvider =
                                        if (embed.fallbackEmbeds.isNotEmpty()) vm::advanceEmbedProvider else null,
                                    onEmbedFailed = vm::onEmbedLoadFailed,
                                )
                            }
                        }
                    }

                    RootLayer.PERSON -> {
                        PersonDetailScreen(
                            state = personState,
                            watchedIds = vm.watchedIds,
                            backdrop = ambientBackdrop,
                            onRetry = {
                                vm.openPersonDetail(
                                    com.dwip.flux.data.CastMember(
                                        name = personState.queryName,
                                        photo = personState.fallbackPhoto,
                                    ),
                                )
                            },
                            onBack = vm::closePersonDetail,
                            onOpenItem = { item ->
                                vm.closePersonDetail()
                                vm.openDetail(item)
                            },
                        )
                    }

                    RootLayer.DETAIL -> {
                        val activeDetailItem = detailState.item
                        val dSeriesKey = activeDetailItem?.let { it.imdbId ?: it.id }.orEmpty()
                        DetailScreen(
                            state = detailState,
                            inWatchlist = activeDetailItem?.let { vm.isInWatchlist(it.id) } ?: false,
                            inHistory = activeDetailItem?.let { item -> vm.history.any { it.item.id == item.id } } ?: false,
                            isWatched = activeDetailItem?.let { vm.isItemWatched(it) } ?: false,
                            watchedEpisodes = vm.watchedEpisodes[dSeriesKey].orEmpty(),
                            userRating10 = activeDetailItem?.let { vm.getUserRating(it) } ?: 0,
                            ambientTint = vm.detailTint,
                            downloadConfig = vm.downloadConfig,
                            onBack = vm::closeDetail,
                            onRetry = { detailState.item?.let(vm::openDetail) },
                            onToggleWatchlist = vm::toggleWatchlist,
                            isSubscribed = activeDetailItem?.let { vm.isSubscribed(it) } ?: false,
                            onToggleSubscribe = vm::toggleSubscribe,
                            onToggleWatched = vm::toggleWatched,
                            onToggleEpisodeWatched = vm::toggleEpisodeWatched,
                            onSubmitRating = vm::submitUserRating,
                            onSelectSeason = vm::selectSeason,
                            onPlayPrimary = vm::playPrimaryOrEpisode,
                            onPlayFromBeginning = vm::playPrimaryFromBeginning,
                            onOpenStreams = vm::openStreamSheet,
                            onRefreshStreams = vm::refreshStreamsForCurrent,
                            onDownloadClick = { vm.onDownloadClicked() },
                            onDownloadEpisode = vm::downloadEpisode,
                            onDismissDownloadSheet = vm::dismissDownloadSheet,
                            onPreviewDownloadFile = vm::previewFileForDownload,
                            onDismissDownloadPreview = vm::dismissDownloadPreview,
                            onStartDownloadFile = vm::enqueueDownload,
                            onPlayFile = { file, force -> vm.resolveAndPlay(file, force) },
                            onLongPressDownloadFile = vm::downloadSourceDirect,
                            onSelectOption = { item, opts, idx -> vm.launchPlayer(item, opts, idx) },
                            onCastClick = vm::openPersonDetail,
                            onOpenSimilarItem = vm::openDetail,
                            onDismissSheet = vm::dismissStreamSheet,
                        )
                    }

                    RootLayer.TABS -> {
                        // Lifecycle-gated collection: plain collectAsState
                        // keeps collecting (and recomposing) while the
                        // activity is STOPPED, so every download-progress
                        // tick wakes the UI thread in the background.
                        // Manual STARTED/STOPPED gate (same pattern as the
                        // other lifecycle observers in this file) rather
                        // than repeatOnLifecycle, whose artifact is not a
                        // declared dependency here.
                        var downloads by remember { mutableStateOf(vm.downloadsFlow.value) }
                        val downloadsScope = rememberCoroutineScope()
                        val collectJob = remember { mutableStateOf<Job?>(null) }
                        DisposableEffect(context, vm.downloadsFlow) {
                            val lifecycle = (context as? ComponentActivity)?.lifecycle
                            fun startCollecting() {
                                collectJob.value?.cancel()
                                collectJob.value = downloadsScope.launch {
                                    vm.downloadsFlow.collect { downloads = it }
                                }
                            }
                            val observer = LifecycleEventObserver { _, event ->
                                when (event) {
                                    Lifecycle.Event.ON_START -> startCollecting()
                                    Lifecycle.Event.ON_STOP -> {
                                        collectJob.value?.cancel()
                                        collectJob.value = null
                                    }
                                    else -> Unit
                                }
                            }
                            if (lifecycle == null) {
                                startCollecting()
                            } else {
                                lifecycle.addObserver(observer)
                                if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                                    startCollecting()
                                }
                            }
                            onDispose {
                                lifecycle?.removeObserver(observer)
                                collectJob.value?.cancel()
                                collectJob.value = null
                            }
                        }
                        Box(modifier = Modifier.fillMaxSize()) {
                            // Record rendered tab screens into liveContentBackdrop so FloatingGlassNavBar
                            // genuinely refracts the posters & UI scrolling directly underneath it!
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .layerBackdrop(liveContentBackdrop),
                            ) {
                                AnimatedContent(
                                    targetState = activeTab,
                                    transitionSpec = {
                                        (fadeIn(FluxMotion.fadeInSpec) + scaleIn(initialScale = 0.985f)) togetherWith
                                            (fadeOut(FluxMotion.fadeOutSpec) + scaleOut(targetScale = 0.985f))
                                    },
                                    label = "tabCrossfade",
                                ) { tab ->
                                    when (tab) {
                                        0 -> HomeScreen(
                                            state = vm.homeState,
                                            history = vm.continueWatching,
                                            watchlistIds = watchlistIds,
                                            watchedIds = vm.watchedIds,
                                            customListRows = vm.customListRows,
                                            activeProfile = vm.activeProfile,
                                            onOpenProfiles = { vm.openProfileSwitcher(true) },
                                            ambientBackdrop = ambientBackdrop,
                                            ambientTint = vm.heroTint,
                                            onHeroArtworkChanged = { heroArtworkUrl = it },
                                            onSelectFilter = vm::setHomeFilter,
                                            onRefresh = vm::hardRefreshHome,
                                            onOpenSearch = { activeTab = 1 },
                                            onOpenAddons = { activeTab = 3 },
                                            onItemClick = vm::openDetail,
                                            onItemLongClick = { vm.openManualStreamsDirect(it) },
                                            onHistoryClick = vm::openHistoryOrNextUp,
                                            onHistoryLongClick = { entry ->
                                                vm.openManualStreamsDirect(
                                                    item = entry.item,
                                                    season = entry.season,
                                                    episode = entry.episode,
                                                    episodeLabel = entry.episodeLabel,
                                                )
                                            },
                                            onToggleWatchlist = vm::toggleWatchlist,
                                        )

                                        1 -> SearchScreen(
                                            state = vm.searchState,
                                            backdrop = ambientBackdrop,
                                            watchedIds = vm.watchedIds,
                                            onQueryChange = vm::updateSearchQuery,
                                            onModeChange = vm::setSearchMode,
                                            onSearch = vm::runSearch,
                                            onLoadMore = vm::loadMoreSearchResults,
                                            onItemClick = vm::openDetail,
                                            onItemLongClick = { vm.openManualStreamsDirect(it) },
                                            onOpenPastedUrl = vm::openPastedStreamUrl,
                                        )

                                        2 -> LibraryScreen(
                                            watchlist = vm.watchlist,
                                            history = vm.history,
                                            watchedRecords = vm.watchedRecords,
                                            downloads = downloads,
                                            watchedIds = vm.watchedIds,
                                            requestedTab = vm.requestedLibraryTab,
                                            onTabConsumed = vm::consumeLibraryTab,
                                            hasDebridCloud = vm.hasDebridCloudBrowser,
                                            debridCloudFiles = vm.debridCloudFiles,
                                            debridCloudLoading = vm.debridCloudLoading,
                                            debridCloudError = vm.debridCloudError,
                                            onRefreshDebridCloud = vm::refreshDebridCloud,
                                            onStreamDebridFile = vm::streamDebridCloudFile,
                                            onDeleteDebridFile = vm::deleteDebridCloudFile,
                                            backdrop = ambientBackdrop,
                                            onItemClick = vm::openDetail,
                                            onHistoryClick = vm::openHistoryOrNextUp,
                                            localTorrents = vm.localTorrents,
                                            onPlayLocalTorrent = { entry ->
                                                TorrentSearchAggregator.localToFileLinks(listOf(entry)).firstOrNull()
                                                    ?.let { vm.resolveAndPlay(it) }
                                            },
                                            onRemoveLocalTorrent = vm::removeLocalTorrent,
                                            onPlayDownload = vm::playOfflineDownload,
                                            onPauseDownload = vm::pauseDownload,
                                            onResumeDownload = vm::resumeDownload,
                                            onRemoveDownload = vm::removeDownload,
                                            onMoveDownload = vm::moveDownloadTask,
                                            onPauseAllDownloads = vm::pauseAllDownloads,
                                            onResumeAllDownloads = vm::resumeAllDownloads,
                                            calendarRefs = vm.calendarRefs,
                                            calendarItems = vm.calendarItems,
                                            onRemoveHistory = vm::removeHistoryItem,
                                            onRemoveFromContinueWatching = vm::removeFromContinueWatching,
                                            onHideHistoryItem = vm::hideHistoryItem,
                                            onClearHistory = vm::clearHistory,
                                            onClearWatchlist = vm::clearWatchlist,
                                        )

                                        3 -> if (vm.settingsPinLocked) {
                                            ProfilePinEntryScreen(
                                                profile = vm.activeProfile,
                                                backdrop = ambientBackdrop,
                                                onVerifyPin = vm::verifySettingsPin,
                                                errorMessage = vm.profilePinMessage,
                                            )
                                        } else SettingsScreen(
                                            addons = vm.addons,
                                            nuvioPlugins = vm.nuvioPlugins,
                                            nuvioPluginsEnabled = vm.nuvioPluginsEnabled,
                                            nuvioGroupByRepo = vm.nuvioGroupByRepo,
                                            cloudStreamPlugins = vm.cloudStreamPlugins,
                                            cloudStreamEnabled = vm.cloudStreamEnabled,
                                            sourceToggles = vm.sourceToggles,
                                            genericSites = vm.genericSites,
                                            addonInstallState = vm.addonInstallState,
                                            torrServeUrl = vm.torrServeUrl,
                                            realDebridKey = vm.realDebridKey,
                                            torBoxKey = vm.torBoxKey,
                                            allDebridKey = vm.allDebridKey,
                                            premiumizeKey = vm.premiumizeKey,
                                            subdlApiKey = vm.subdlApiKey,
                                            hdhubOverride = vm.hdhubOverride,
                                            fourKOverride = vm.fourKOverride,
                                            ytsOverride = vm.ytsOverride,
                                            knabenOverride = vm.knabenOverride,
                                            framextvOverride = vm.framextvOverride,
                                            cinejoyOverride = vm.cinejoyOverride,
                                            providerUrls = vm.providerUrls,
                                            autoPlayBest = vm.autoPlayBest,
                                            engineMode = vm.engineMode,
                                            lanCastAudioPhone = vm.lanCastAudioPhone,
                                            defaultLanguage = vm.defaultLanguage,
                                            subtitleStyle = vm.subtitleStyle,
                                            preferredSubtitleLanguage = vm.preferredSubtitleLanguage,
                                            streamIncludeText = vm.streamIncludeText,
                                            streamExcludeText = vm.streamExcludeText,
                                            safeModeEnabled = vm.safeModeEnabled,
                                            preferredSourceLabels = vm.preferredSourceLabels,
                                            enabledAddonNames = enabledAddonNames,
                                            downloadConfig = vm.downloadConfig,
                                            traktClientId = vm.traktClientId,
                                            traktClientSecret = vm.traktClientSecret,
                                            traktUsername = vm.traktUsername,
                                            traktConnected = vm.traktConnected,
                                            traktDeviceCode = vm.traktDeviceCode,
                                            traktSyncBusy = vm.traktSyncBusy,
                                            traktStatusMessage = vm.traktStatusMessage,
                                            simklClientId = vm.simklClientId,
                                            simklConnected = vm.simklConnected,
                                            simklPinCode = vm.simklPinCode,
                                            simklSyncBusy = vm.simklSyncBusy,
                                            simklStatusMessage = vm.simklStatusMessage,
                                            stremioCoreMessage = vm.stremioCoreMessage,
                                            anilistMessage = vm.anilistMessage,
                                            debridVerifyMessage = vm.debridVerifyMessage,
                                            debridVerifyBusy = vm.debridVerifyBusy,
                                            customLists = vm.customLists,
                                            profiles = vm.profiles,
                                            activeProfile = vm.activeProfile,
                                            history = vm.history,
                                            watchlist = vm.watchlist,
                                            watchedRecords = vm.watchedRecords,
                                            watchedIds = vm.watchedIds,
                                            watchedEpisodes = vm.watchedEpisodes,
                                            tmdbApiKey = vm.tmdbApiKey,
                                            auddApiToken = vm.auddApiToken,
                                            diagnosticState = vm.diagnosticState,
                                            backdrop = ambientBackdrop,
                                            requestedDestination = vm.requestedSettingsDest,
                                            onDestinationConsumed = vm::consumeSettingsDestination,
                                            onOpenWhosWatching = { vm.openProfileSwitcher(true) },
                                            onJumpLibraryTab = { tabIdx ->
                                                vm.requestLibraryTab(tabIdx)
                                                activeTab = 2
                                            },
                                            onInstallAddon = vm::installAddon,
                                            onToggleAddon = vm::toggleAddon,
                                            onRefreshAddon = vm::refreshAddon,
                                            onMoveAddonDown = vm::moveAddonDown,
                                            onRemoveAddon = vm::removeAddon,
                                            onToggleNuvioPlugin = vm::toggleNuvioPlugin,
                                            onRefreshNuvioRepo = vm::refreshNuvioRepo,
                                            onRemoveNuvioRepo = vm::removeNuvioRepo,
                                            onNuvioGlobalEnabledChange = vm::updateNuvioPluginsEnabled,
                                            onNuvioGroupByRepoChange = vm::updateNuvioGroupByRepo,
                                            onToggleCloudStreamPlugin = vm::toggleCloudStreamPlugin,
                                            onRemoveCloudStreamRepo = vm::removeCloudStreamRepo,
                                            onCloudStreamEnabledChange = vm::updateCloudStreamEnabled,
                                            onToggleSource = vm::toggleSourceEnabled,
                                            onAddGenericSite = vm::addGenericSite,
                                            onRemoveGenericSite = vm::removeGenericSite,
                                            onUpdateDownloadConfig = vm::updateDownloadConfig,
                                            onStartTraktAuth = vm::startTraktDeviceAuth,
                                            onConnectTraktToken = vm::connectTraktWithToken,
                                            onConnectTraktOneTap = vm::openTraktWebAuth,
                                            onPrepareTraktBrowserAuth = vm::prepareTraktBrowserAuth,
                                            onConnectTraktSmart = vm::openTraktConnectSmart,
                                            onSyncTraktNow = { vm.syncTraktFull(silent = false) },
                                            onDisconnectTrakt = vm::disconnectTrakt,
                                            onStartSimklAuth = vm::startSimklDeviceAuth,
                                            onConnectSimklToken = vm::connectSimklToken,
                                            onSyncSimklNow = { vm.syncSimklFull(silent = false) },
                                            onDisconnectSimkl = vm::disconnectSimkl,
                                            onAddCustomList = vm::addCustomList,
                                            onRemoveCustomList = vm::removeCustomList,
                                            onRefreshCustomLists = vm::refreshCustomLists,
                                            onSwitchProfile = vm::switchProfile,
                                            onCreateProfile = vm::createProfile,
                                            onUpdateProfile = vm::updateProfile,
                                            onDeleteProfile = vm::deleteProfile,
                                            onSaveTmdbAndAuddKeys = vm::saveTmdbAndAuddKeys,
                                            onStartStremioLinkLogin = vm::startStremioLinkLogin,
                                            onCancelStremioLinkLogin = vm::cancelStremioLinkLogin,
                                            stremioLinkBusy = vm.stremioLinkBusy,
                                            stremioLinkCode = vm.stremioLinkCode,
                                            stremioCoreConnected = vm.stremioCoreConnected,
                                            stremioCoreEmail = vm.stremioCoreEmail,
                                            stremioCoreBusy = vm.stremioCoreBusy,
                                            onSyncStremioNow = { vm.syncStremioFull(silent = false) },
                                            onDisconnectStremioCore = vm::disconnectStremioCore,
                                            appUpdateMessage = vm.appUpdateMessage,
                                            appUpdateChecking = vm.appUpdateChecking,
                                            onCheckForAppUpdate = vm::checkForAppUpdateNow,
                                            appUpdateVersion = vm.appUpdateAvailable?.versionName,
                                            onShowUpdatePopup = vm::showUpdatePopup,
                                            onVerifyServiceKey = vm::verifyServiceKey,
                                            onLoginAniListToken = vm::loginAniListWithToken,
                                            onSaveDebridConfig = vm::saveDebridConfig,
                                            onSavePremiumizeKey = vm::savePremiumizeKey,
                                            onSaveSubdlApiKey = vm::saveSubdlApiKey,
                                            onResetAddons = vm::resetAddons,
                                            onSaveUrls = vm::saveBaseUrls,
                                            onSaveProviderUrls = vm::saveProviderUrls,
                                            onResetUrls = vm::resetBaseUrls,
                                            onAutoPlayChange = vm::setAutoPlay,
                                            hasActiveProfilePin = vm.activeProfile.id in vm.pinProtectedProfileIds,
                                            lockSettingsWithPin = vm.lockSettingsWithPin,
                                            requirePinOnLaunch = vm.requirePinOnLaunch,
                                            autoPlayNextEpisode = vm.autoPlayNextEpisode,
                                            onSetProfilePin = { pin -> vm.setProfilePin(vm.activeProfile.id, pin) },
                                            onClearProfilePin = { vm.clearProfilePin(vm.activeProfile.id) },
                                            onUpdateRequirePinOnLaunch = vm::updateRequirePinOnLaunch,
                                            onUpdateLockSettingsWithPin = vm::updateLockSettingsWithPin,
                                            onLockActiveProfileNow = vm::lockActiveProfileForSession,
                                            onAutoPlayNextEpisodeChange = vm::updateAutoPlayNextEpisode,
                                            ambientLightEnabled = vm.playerAudioConfig.ambientLight,
                                            onAmbientLightChange = vm::setAmbientLightEnabled,
                                            anonymousAnalyticsEnabled = vm.anonymousAnalyticsEnabled,
                                            onAnonymousAnalyticsChange = vm::updateAnonymousAnalytics,
                                            appearanceConfig = vm.appearanceConfig,
                                            onUpdateAppearance = vm::updateAppearance,
                                            supportsLiquidGlass = vm.supportsLiquidGlass,
                                            supportsBlurGlass = vm.supportsBlurGlass,
                                            lowRamForLiquidGlass = vm.lowRamForLiquidGlass,
                                            onEngineChange = vm::setEngine,
                                            onLanCastAudioPhoneChange = vm::setLanAudioToPhone,
                                            lanCastServerRunning = vm.lanCastUi.running,
                                            lanCastServerUrl = vm.lanCastUi.url,
                                            lanCastAutoOnPlay = vm.lanCastAutoOnPlay,
                                            onLanCastStartServer = vm::startLanCastServerOnly,
                                            onLanCastStopServer = vm::stopLanCast,
                                            onLanCastAutoOnPlayChange = vm::updateLanCastAutoOnPlay,
                                            onOpenQrScanner = { qrScannerOpen = true },
                                            onDefaultLanguageChange = vm::updateDefaultLanguage,
                                            onUpdateSubtitleStyle = vm::updateSubtitleStyle,
                                            onResetSubtitleStyle = vm::resetSubtitleStyle,
                                            onPreferredSubtitleLanguageChange = { language ->
                                                vm.updatePreferredSubtitleLanguage(language)
                                            },
                                            onStreamFilterChange = vm::updateStreamFilterRules,
                                            onSafeModeChange = vm::updateSafeMode,
                                            onToggleSourcePreferred = { label, preferred ->
                                                vm.setSourcePreferred(label, preferred)
                                            },
                                            onRunDiagnostics = vm::runDiagnostics,
                                        )
                                    }
                                }
                            }

                            FloatingGlassNavBar(
                                tabs = TABS,
                                selectedIndex = activeTab,
                                backdrop = liveContentBackdrop,
                                onSelect = { activeTab = it },
                                modifier = Modifier.align(Alignment.BottomCenter),
                            )
                        }
                    }
                }
            }

            AnimatedVisibility(
                visible = vm.deepLinkBanner != null,
                enter = fadeIn() + slideInVertically { -it },
                exit = fadeOut() + slideOutVertically { -it },
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
            ) {
                LiquidGlassCard(
                    backdrop = ambientBackdrop,
                    cornerRadius = 18.dp,
                    frosted = true,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Rounded.Extension, contentDescription = null, tint = Color(0xFF6EE7B7))
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            text = vm.deepLinkBanner.orEmpty(),
                            style = MaterialTheme.typography.bodyMedium,
                            color = Color.White,
                            modifier = Modifier.weight(1f),
                        )
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Dismiss",
                            tint = Color.White.copy(alpha = 0.7f),
                            modifier = Modifier.clickable { vm.dismissDeepLinkBanner() },
                        )
                    }
                }
            }

            AnimatedVisibility(
                visible = vm.appUpdateEnabled && vm.appUpdateAvailable != null && !vm.appUpdateDismissed && !vm.showUpdatePopup,
                enter = fadeIn() + slideInVertically { -it },
                exit = fadeOut() + slideOutVertically { -it },
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 10.dp)
                    .padding(top = 54.dp),
            ) {
                val rel = vm.appUpdateAvailable
                val bannerContext = LocalContext.current
                if (rel != null) {
                    LiquidGlassCard(
                        backdrop = ambientBackdrop,
                        cornerRadius = 18.dp,
                        frosted = true,
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.Rounded.Extension, contentDescription = null, tint = Color(0xFF7CE7FF))
                            Spacer(modifier = Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Update available: v${rel.versionName}",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = Color.White,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = rel.name.ifBlank { rel.tagName } +
                                        if (rel.isPrerelease) " · Beta" else "",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = Color.White.copy(alpha = 0.72f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Box(
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(Color.White)
                                    .clickable { vm.showUpdatePopup() }
                                    .padding(horizontal = 14.dp, vertical = 7.dp),
                            ) {
                                Text("Update", style = MaterialTheme.typography.labelLarge, color = Color.Black)
                            }
                            Spacer(modifier = Modifier.width(6.dp))
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "Dismiss update",
                                tint = Color.White.copy(alpha = 0.7f),
                                modifier = Modifier.clickable { vm.dismissAppUpdate() },
                            )
                        }
                    }
                }
            }

            if (vm.appUpdateEnabled && vm.showUpdatePopup) {
                vm.appUpdateAvailable?.let { rel ->
                    UpdatePopupDialog(
                        release = rel,
                        downloadProgress = vm.updateDownloadProgress,
                        downloadError = vm.updateDownloadError,
                        onDownload = vm::downloadAppUpdate,
                        onInstall = vm::installDownloadedUpdate,
                        onDismiss = vm::dismissAppUpdate,
                        onViewRelease = vm::openUpdateReleasePage,
                        backdrop = ambientBackdrop,
                    )
                }
            }

            // Admin broadcast: shown as a normal Android notification (posted
            // from the 6h poll) and as this in-app dialog. Forced notices
            // (minimumVersion > current) cannot be dismissed.
            val adminAnnouncement = vm.adminAnnouncement
            if (adminAnnouncement != null) {
                val appContext = LocalContext.current.applicationContext
                LaunchedEffect(adminAnnouncement.id) {
                    com.dwip.flux.data.AdminAnnouncementNotifier.cancel(appContext)
                }
                AdminAnnouncementDialog(
                    announcement = adminAnnouncement,
                    forced = vm.adminAnnouncementForced,
                    onDismiss = vm::dismissAdminAnnouncement,
                    onAction = vm::openAdminAnnouncementAction,
                )
            }

            if (playerSession != null && playerSession.isPipDocked) {
                // Container composes instantly; only ExoPlayer creation inside
                // is deferred until the fullscreen PLAYER layer has exited.
                InAppPipMiniPlayer(
                    session = playerSession,
                    playbackReady = playerExitSettled,
                    onExpand = vm::expandPipToFull,
                    onClose = vm::closePip,
                )
            }
            if (vm.profileSwitcherOpen) {
                WhosWatchingFullScreen(
                    profiles = vm.profiles,
                    activeProfileId = vm.activeProfile.id,
                    backdrop = ambientBackdrop,
                    onSelectProfile = vm::switchProfile,
                    onManageProfiles = {
                        vm.openProfileSwitcher(false)
                        activeTab = 3
                        vm.openSettingsSection(SettingsDestination.PROFILES)
                    },
                    onDismiss = { vm.openProfileSwitcher(false) },
                    pinProtectedProfileIds = vm.pinProtectedProfileIds,
                )
            }
            // Browser-hub show request: "Request this show" from the web
            // page lands here; Open jumps to the title so it can be played
            // (playback then mirrors to the browser automatically).
            // Auto-dismisses after 5s back to the normal UI.
            LaunchedEffect(vm.lanCastRequest) {
                if (vm.lanCastRequest != null) {
                    delay(5_000L)
                    vm.dismissLanCastRequest()
                }
            }
            vm.lanCastRequest?.let { request ->
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .padding(top = 10.dp, start = 16.dp, end = 16.dp),
                    contentAlignment = Alignment.TopCenter,
                ) {
                    LiquidGlassCard(
                        backdrop = ambientBackdrop,
                        cornerRadius = 100.dp,
                        frosted = true,
                        modifier = Modifier.fillMaxWidth().clickable(enabled = false) {},
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Text(
                                text = "Requested in browser: ${request.title}" +
                                    (request.episodeLabel?.takeIf { it.isNotBlank() }?.let { " · $it" } ?: ""),
                                style = MaterialTheme.typography.bodyMedium,
                                color = Color.White,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            LiquidGlassButton(
                                onClick = { vm.openLanCastRequest() },
                                backdrop = ambientBackdrop,
                                primaryWhite = false,
                                height = 36.dp,
                            ) {
                                Text("Open", color = Color.White, fontWeight = FontWeight.SemiBold)
                            }
                            LiquidGlassButton(
                                onClick = { vm.dismissLanCastRequest() },
                                backdrop = ambientBackdrop,
                                primaryWhite = false,
                                height = 36.dp,
                            ) {
                                Text("Dismiss", color = Color.White.copy(alpha = 0.8f))
                            }
                        }
                    }
                }
            }
            // PIN gate: overlays everything while a PIN-locked profile is locked.
            vm.lockedProfileKey?.let { lockedKey ->
                val lockedProfile = vm.profiles.firstOrNull { it.id == lockedKey } ?: vm.activeProfile
                ProfilePinEntryScreen(
                    profile = lockedProfile,
                    backdrop = ambientBackdrop,
                    onVerifyPin = { pin -> vm.verifyProfilePin(lockedKey, pin) },
                    errorMessage = vm.profilePinMessage,
                    onCancel = null,
                )
            }
            if (!showIntro && !vm.hasCompletedOnboarding && !startupPinHold && vm.lockedProfileKey == null) {
                BackHandler {}
                FirstLaunchOnboardingScreen(
                    backdrop = ambientBackdrop,
                    onConnectTraktOneTap = vm::openTraktConnectSmart,
                    traktConnected = vm.traktConnected,
                    traktUsername = vm.traktUsername,
                    traktStatusMessage = vm.traktStatusMessage,
                    onComplete = vm::completeFirstLaunchOnboarding,
                )
            }
            if (vm.traktWebAuthOpen) {
                BackHandler { vm.closeTraktWebAuth() }
                TraktWebAuthDialog(
                    onSuccess = vm::connectTraktFromWeb,
                    onDismiss = vm::closeTraktWebAuth,
                )
            }
            // Deep-link install confirmation gate: browsable links stage
            // here and install only on explicit confirm (host + type shown).
            vm.pendingDeepLinkInstall?.takeIf { vm.lockedProfileKey == null }?.let { pending ->
                BackHandler { vm.dismissPendingDeepLinkInstall() }
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.55f))
                        .statusBarsPadding()
                        .navigationBarsPadding()
                        .clickable(enabled = false) {},
                    contentAlignment = Alignment.Center,
                ) {
                    LiquidGlassCard(
                        backdrop = ambientBackdrop,
                        cornerRadius = 26.dp,
                        frosted = true,
                        modifier = Modifier.fillMaxWidth(0.86f).clickable(enabled = false) {},
                    ) {
                        Column(modifier = Modifier.padding(20.dp)) {
                            Text(
                                text = "Install from link?",
                                style = MaterialTheme.typography.headlineSmall,
                                color = Color.White,
                                fontWeight = FontWeight.Bold,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                            )
                            Text(
                                text = if (pending.likelyPluginRepo) {
                                    "This link points to a plugin repository at ${pending.host}. Plugins run code inside Flux when you browse streams — only install if you trust this source."
                                } else {
                                    "This link wants to install an add-on from ${pending.host}. Only continue if you trust this source."
                                },
                                style = MaterialTheme.typography.bodyMedium,
                                color = Color(0xFFB0B3BE),
                                modifier = Modifier.padding(bottom = 10.dp),
                            )
                            Text(
                                text = pending.url,
                                style = MaterialTheme.typography.bodySmall,
                                color = Color.White.copy(alpha = 0.75f),
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(bottom = 16.dp),
                            )
                            Row(modifier = Modifier.fillMaxWidth()) {
                                LiquidGlassButton(
                                    onClick = { vm.dismissPendingDeepLinkInstall() },
                                    backdrop = ambientBackdrop,
                                    primaryWhite = false,
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Text(
                                        "Cancel",
                                        color = Color.White,
                                        fontWeight = FontWeight.SemiBold,
                                        textAlign = TextAlign.Center,
                                    )
                                }
                                Box(modifier = Modifier.padding(horizontal = 5.dp))
                                LiquidGlassButton(
                                    onClick = { vm.confirmPendingDeepLinkInstall() },
                                    backdrop = ambientBackdrop,
                                    primaryWhite = false,
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Text(
                                        "Install",
                                        color = Color.White,
                                        fontWeight = FontWeight.Bold,
                                        textAlign = TextAlign.Center,
                                    )
                                }
                            }
                        }
                    }
                }
            }
            // One-way, one-time QR setup transfer confirmation gate.
            vm.pendingWebSetupTransfer?.takeIf { vm.lockedProfileKey == null }?.let { pending ->
                BackHandler { vm.dismissPendingWebSetupTransfer() }
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.55f))
                        .statusBarsPadding()
                        .navigationBarsPadding()
                        .clickable(enabled = false) {},
                    contentAlignment = Alignment.Center,
                ) {
                    LiquidGlassCard(
                        backdrop = ambientBackdrop,
                        cornerRadius = 26.dp,
                        frosted = true,
                        modifier = Modifier.fillMaxWidth(0.86f).clickable(enabled = false) {},
                    ) {
                        Column(modifier = Modifier.padding(20.dp)) {
                            Text(
                                text = "Send setup to FluxWeb?",
                                style = MaterialTheme.typography.headlineSmall,
                                color = Color.White,
                                fontWeight = FontWeight.Bold,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                            )
                            Text(
                                text = "This will perform a one-time transfer to your local FluxWeb server at ${pending.hostDisplay}:",
                                style = MaterialTheme.typography.bodyMedium,
                                color = Color(0xFFB0B3BE),
                                modifier = Modifier.padding(bottom = 8.dp),
                            )
                            Text(
                                text = "• ${pending.addonCount} Stremio add-on(s) & ${pending.pluginCount} plugin(s)\n• Trakt, Simkl, AniList, Stremio Core, Debrid & API keys\n• Provider URLs, source toggles, ${pending.customListCount} list(s) & settings\n• ${pending.watchlistCount} watchlist, ${pending.watchedCount} watched, ${pending.historyCount} history",
                                style = MaterialTheme.typography.bodySmall,
                                color = Color.White.copy(alpha = 0.85f),
                                modifier = Modifier.padding(bottom = 16.dp),
                            )
                            Row(modifier = Modifier.fillMaxWidth()) {
                                LiquidGlassButton(
                                    onClick = { vm.dismissPendingWebSetupTransfer() },
                                    backdrop = ambientBackdrop,
                                    primaryWhite = false,
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Text(
                                        "Cancel",
                                        color = Color.White,
                                        fontWeight = FontWeight.SemiBold,
                                        textAlign = TextAlign.Center,
                                    )
                                }
                                Box(modifier = Modifier.padding(horizontal = 5.dp))
                                LiquidGlassButton(
                                    onClick = { vm.confirmPendingWebSetupTransfer() },
                                    backdrop = ambientBackdrop,
                                    primaryWhite = true,
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Text(
                                        "Send once",
                                        color = Color(0xFF07070A),
                                        fontWeight = FontWeight.Bold,
                                        textAlign = TextAlign.Center,
                                    )
                                }
                            }
                        }
                    }
                }
            }
            if (qrScannerOpen && vm.lockedProfileKey == null) {
                BackHandler { qrScannerOpen = false }
                QrScannerScreen(
                    onResult = { scanned ->
                        qrScannerOpen = false
                        vm.handleInstallDeepLink(scanned)
                    },
                    onClose = { qrScannerOpen = false },
                )
            }
            if (showIntro && !startupPinHold && vm.lockedProfileKey == null) {
                BackHandler {}
                NetflixFluxIntroOverlay(
                    onFinished = {
                        showIntro = false
                        vm.markIntroSeen()
                    },
                )
            }
        }
    }
}
