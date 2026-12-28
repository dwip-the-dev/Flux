package com.dwip.flux.ui

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.graphics.SurfaceTexture
import android.graphics.Typeface
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.util.TypedValue
import android.view.LayoutInflater
import android.view.Surface
import android.view.TextureView
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.automirrored.rounded.VolumeDown
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.BrightnessHigh
import androidx.compose.material.icons.rounded.BrightnessLow
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CropFree
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.FitScreen
import androidx.compose.material.icons.rounded.Forward10
import androidx.compose.material.icons.rounded.Hearing
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.FastForward
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PictureInPictureAlt
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Replay10
import androidx.compose.material.icons.rounded.ScreenRotation
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.ZoomOutMap
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem as Media3Item
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.mediacodec.MediaCodecRenderer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.PlayerView
import coil.compose.SubcomposeAsyncImage
import com.dwip.flux.R
import com.dwip.flux.data.AutoSubSyncEngine
import com.dwip.flux.data.ExternalPlayerIntents
import com.dwip.flux.data.FileLink
import com.dwip.flux.data.FluxLanServer
import com.dwip.flux.data.Http
import com.dwip.flux.data.IdentifiedSong
import com.dwip.flux.data.IntroSkipKind
import com.dwip.flux.data.IntroSkipSegment
import com.dwip.flux.data.LanStream
import com.dwip.flux.data.MediaItem
import com.dwip.flux.data.StreamOption
import com.dwip.flux.data.PlaybackEngineMode
import com.dwip.flux.data.SongIdClient
import com.dwip.flux.data.SubtitleEdgeStyle
import com.dwip.flux.data.AutoSubtitlePolicy
import com.dwip.flux.data.ChapterList
import com.dwip.flux.data.EscalatingSkipPolicy
import com.dwip.flux.data.EscalatingSkipTracker
import com.dwip.flux.data.FailoverDebouncePolicy
import com.dwip.flux.data.HoldSpeedPolicy
import com.dwip.flux.data.PlayerAudioConfig
import com.dwip.flux.data.PlaybackIntentPolicy
import com.dwip.flux.data.ProgressSavePolicy
import com.dwip.flux.data.StallProgressPolicy
import com.dwip.flux.data.PlayerChapter
import com.dwip.flux.data.PlayerDefaults
import com.dwip.flux.data.PlayerDefaultsPolicy
import com.dwip.flux.data.PreferredSubtitleHint
import com.dwip.flux.data.SeekbarTimeMode
import com.dwip.flux.data.SeekbarTimePolicy
import com.dwip.flux.data.SelectedVideoFormat
import com.dwip.flux.data.SleepTimerPolicy
import com.dwip.flux.data.StillWatchingPolicy
import com.dwip.flux.data.StreamInfoPolicy
import com.dwip.flux.data.SubtitlePreferenceAction
import com.dwip.flux.data.SubtitlePreferencePolicy
import com.dwip.flux.data.SubtitleTrackCandidate
import com.dwip.flux.data.SubtitleFontStyle
import com.dwip.flux.data.SubtitleStyleConfig
import com.dwip.flux.data.SubtitleTrack
import com.dwip.flux.data.TorrentStreamEngine
import com.dwip.flux.ui.glass.LiquidGlassButton
import com.dwip.flux.ui.glass.LiquidGlassCard
import com.dwip.flux.ui.glass.LiquidGlassOrb
import com.kashif_e.backdrop.backdrops.layerBackdrop
import com.kashif_e.backdrop.backdrops.rememberLayerBackdrop
import `is`.xyz.mpv.MPV
import `is`.xyz.mpv.MPVNode
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
@Suppress("DEPRECATION") // seekbar uses legacy Slider overload; SliderState migration needs a device pass
fun PlayerScreen(
    session: PlayerSession,
    subtitleStyle: SubtitleStyleConfig = SubtitleStyleConfig(),
    playerAudioConfig: PlayerAudioConfig = PlayerAudioConfig.DEFAULT,
    onPlayerAudioConfigChange: (PlayerAudioConfig) -> Unit = {},
    auddApiToken: String = "",
    preferredSubtitleLanguage: String = "en",
    // Global default language (blank = auto): top seeding priority for
    // both audio and subtitle hints above the per-type saved defaults.
    defaultLanguage: String = "",
    // First-time hint for the AI subtitle auto-sync row (shown small, once).
    aiSubtitleHintSeen: Boolean = true,
    onAiSubtitleHintSeen: () -> Unit = {},
    // Saved global player defaults ("set as default for all"); null = none
    // saved yet. The integrator loads these from Prefs/VM (keys in
    // PlayerDefaultsKeys) and persists via onSetPlayerDefaults below.
    // Precedence: a manual per-episode pick made this session wins (the
    // seeded hint is overwritten by picking); otherwise the saved default
    // wins over the engine/stream automatic hint at load.
    playerDefaults: PlayerDefaults? = null,
    onSetPlayerDefaults: (audioLangHint: String?, subLangHint: String?, subDelaySec: Double, audioDelayMs: Int) -> Unit = { _, _, _, _ -> },
    onSwitchOption: (Int) -> Unit,
    onSwitchSourceFile: (FileLink, Long) -> Unit = { _, _ -> },
    onTryAutoFailover: (String, Long) -> Unit = { _, _ -> },
    onNextEpisodeClick: () -> Unit = {},
    onEpisodeCompleted: () -> Unit = {},
    onDockPip: (Long) -> Unit = {},
    onRefreshSources: () -> Unit = {},
    onSaveProgress: (MediaItem, Long, Long, String?) -> Unit,
    // Play-on-PC LAN cast: phone-hosted server + PC browser stream page.
    lanCastUi: LanCastUiState = LanCastUiState(),
    lanServer: FluxLanServer? = null,
    onStartLanCast: (LanStream) -> Unit = {},
    onStopLanCast: () -> Unit = {},
    onSetLanAudioToPhone: (Boolean) -> Unit = {},
    onLanManualSyncAdjust: (Int) -> Unit = {},
    autoCastOnPlay: Boolean = false,
    onBack: () -> Unit,
) {
    val palette = LocalFluxPalette.current
    val context = LocalContext.current
    val activity = context as? Activity
    val playerScope = rememberCoroutineScope()
    val currentOptionOrNull = session.options.getOrNull(session.activeIndex)
    if (currentOptionOrNull == null) {
        // No playable option (empty list or stale index): surface an error instead of
        // composing an engine with a fake/blank URL. Happy path below is unchanged.
        Box(
            modifier = Modifier.fillMaxSize().background(Color.Black),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                modifier = Modifier.padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = "No playable source available",
                    style = MaterialTheme.typography.bodyMedium,
                    color = Color(0xFFFF7A7A),
                )
                Text(
                    text = "This source has no playable options. Go back and try another source.",
                    style = MaterialTheme.typography.bodySmall,
                    color = Color.White,
                )
                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.14f))
                        .clickable { onBack() }
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                ) {
                    Text("Back", style = MaterialTheme.typography.labelLarge, color = Color.White)
                }
            }
        }
        return
    }
    val currentOption = currentOptionOrNull
    val latestCurrentOption by rememberUpdatedState(currentOption)
    val torrentStats by TorrentStreamEngine.statsFlow.collectAsState()
    var vadSyncBusy by remember(currentOption.url) { mutableStateOf(false) }
    var vadSyncMessage by remember(currentOption.url) { mutableStateOf<String?>(null) }
    var aiHintDismissed by remember { mutableStateOf(false) }
    var songIdBusy by remember(currentOption.url) { mutableStateOf(false) }
    var songIdStatus by remember(currentOption.url) { mutableStateOf<String?>(null) }
    var identifiedSong by remember(currentOption.url) { mutableStateOf<IdentifiedSong?>(null) }

    val initialEngine = remember(session.engineMode, currentOption.url) {
        when (session.engineMode) {
            PlaybackEngineMode.LIBMPV -> ActiveEngine.MPV
            PlaybackEngineMode.VLC -> ActiveEngine.VLC
            PlaybackEngineMode.EXOPLAYER -> ActiveEngine.EXO
            PlaybackEngineMode.AUTO -> if (currentOption.prefersMpv) ActiveEngine.MPV else ActiveEngine.EXO
        }
    }

    var activeEngine by remember(currentOption.url, session.activeIndex, session.engineMode) {
        mutableStateOf(initialEngine)
    }
    var showControls by remember(session.item.id, session.episodeLabel) { mutableStateOf(true) }
    var controlsInteractionTick by remember { mutableIntStateOf(0) }
    var showServerPicker by remember { mutableStateOf(false) }
    var showTrackPicker by remember { mutableStateOf(false) }
    var showChapters by remember { mutableStateOf(false) }
    var showStreamInfo by remember { mutableStateOf(false) }
    var showSleepTimerPicker by remember { mutableStateOf(false) }
    var syncByEarOpen by remember { mutableStateOf(false) }
    // Player lock (Nuvio-style): while true, the transport overlay is hidden,
    // a tap-anywhere blocker (near the end of the root Box) absorbs touches,
    // and every gesture handler below checks this flag first. The small
    // "Locked · double-tap to unlock" chip rendered with that blocker is the
    // only visible affordance besides double-tapping anywhere.
    var controlsLocked by remember { mutableStateOf(false) }
    // Double-tap-to-unlock timing (local only): timestamp of the first tap
    // on the lock blocker/chip; a second tap within 500ms unlocks.
    var lastLockTapAtMs by remember { mutableLongStateOf(0L) }
    // Seekbar time label mode (tap the time text to cycle) and the ticking
    // wall clock shown in the top bar while controls are visible.
    var seekbarTimeMode by remember { mutableStateOf(SeekbarTimeMode.ELAPSED) }
    var wallClockMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    // Press-and-hold speed state held in explicit state objects so the
    // long-lived gesture detectors (pointerInput(Unit)) always see the
    // current value instead of a stale captured Boolean.
    val holdSpeedActiveState = remember { mutableStateOf(false) }
    // Exo-only selected video format for the stream-info panel; keyed so an
    // engine/source switch clears the previous engine's stale values.
    var selectedVideoFormat by remember(currentOption.url, activeEngine) {
        mutableStateOf<SelectedVideoFormat?>(null)
    }
    // Back closes only the topmost open picker (sync > track > server), playback
    // continues. Disabled when no picker is open, so MainActivity's PLAYER-layer
    // BackHandler still exits the player. Locked exception: the first back
    // press only unlocks; a second back press (now unlocked, handler disabled)
    // exits the player via MainActivity's handler.
    BackHandler(
        enabled = controlsLocked || syncByEarOpen || showStreamInfo || showChapters || showSleepTimerPicker || showTrackPicker || showServerPicker,
    ) {
        when {
            controlsLocked -> {
                controlsLocked = false
                showControls = true
                controlsInteractionTick++
            }
            syncByEarOpen -> syncByEarOpen = false
            showStreamInfo -> showStreamInfo = false
            showChapters -> showChapters = false
            showSleepTimerPicker -> showSleepTimerPicker = false
            showTrackPicker -> showTrackPicker = false
            else -> showServerPicker = false
        }
    }
    // Keyed like tracks/chapters/scrub state: a fresh engine/source is
    // buffering until it first reports otherwise, so the previous engine's
    // flag must not drive the spinner or the playing-time counters
    // (sleep timer / still-watching both gate on !isBuffering) across a switch.
    var isBuffering by remember(currentOption.url, activeEngine) { mutableStateOf(true) }
    var isPlaying by remember { mutableStateOf(false) }
    // Intended playback across engine/source switches; defaults to autoplay
    // (isPlaying starts false, so it cannot serve as the initial intent).
    var playIntent by remember { mutableStateOf(true) }
    // Elapsed-realtime time of the last intent change; engine reports that
    // disagree with the intent inside the confirm window are stale polls
    // of the pre-change state and must not revert it (see
    // PlaybackIntentPolicy.reconciledIntent).
    var playIntentChangedAtMs by remember { mutableLongStateOf(0L) }
    var playerError by remember(currentOption.url) { mutableStateOf<String?>(null) }
    var positionMs by remember(session.item.id, session.episodeLabel) { mutableLongStateOf(session.resumePositionMs) }
    var bufferedMs by remember { mutableLongStateOf(0L) }
    var durationMs by remember { mutableLongStateOf(0L) }
    var isScrubbing by remember(currentOption.url) { mutableStateOf(false) }
    var scrubFraction by remember(currentOption.url) { mutableFloatStateOf(0f) }
    // Timestamp of the last user-initiated seek (skip orbs, seekbar, chapter,
    // segment). The resume guard below lets a genuine seek to the start win
    // over the anti-restart hold for a short grace window.
    var lastExplicitSeekAtMs by remember { mutableLongStateOf(0L) }

    // Accept a reported position unless it is a fresh engine's near-zero
    // pre-resume report about to clobber a real held position (the
    // "stream restarts from the beginning" bug after engine switches,
    // failovers and subtitle rebuilds). See ResumePositionGuard.
    fun acceptReportedPosition(pos: Long, buffering: Boolean): Boolean {
        if (isScrubbing) return false
        if (buffering && pos == 0L && positionMs > 5_000L) return false
        return !ResumePositionGuard.shouldHoldPosition(
            heldMs = positionMs,
            reportedMs = pos,
            scrubbing = isScrubbing,
            nowMs = SystemClock.elapsedRealtime(),
            lastExplicitSeekAtMs = lastExplicitSeekAtMs,
        )
    }
    // Audio hint kept per episode (was per-url, which lost a manual pick on
    // source failover within the same episode) and seeded from the saved
    // player default at episode start; a manual pick overwrites the seed.
    var preferredAudioHint by remember(session.item.id, session.episodeLabel) {
        mutableStateOf(
            PlayerDefaultsPolicy.resolveAudioHint(
                defaultLanguage.takeIf { it.isNotBlank() } ?: playerDefaults?.audioLangHint,
                null,
            ),
        )
    }
    // Handle of the last (engine,url,audioHint) auto-apply, mirroring the
    // subtitle handled-key below so the audio default/manual hint is applied
    // once per fresh engine instead of fighting later track reports.
    var audioPrefHandledKey by remember(session.item.id, session.episodeLabel) { mutableStateOf<String?>(null) }
    // Built-in subtitle choice + subs-off, kept per episode (not per url) so
    // failover to another source of the same episode keeps the choice; the
    // label/lang keys in the hint are portable across files and engines.
    // Seeded from the saved player default (preferred over the engine's
    // automatic hint at load); picking a track or "None" overwrites it and
    // sets subPickedManuallyThisEpisode so a late-arriving default cannot
    // re-seed over the manual choice.
    var preferredSubHint by remember(session.item.id, session.episodeLabel) {
        mutableStateOf(
            PlayerDefaultsPolicy.subHintFromLangHint(
                defaultLanguage.takeIf { it.isNotBlank() } ?: playerDefaults?.subLangHint,
            ),
        )
    }
    var subsOff by remember(session.item.id, session.episodeLabel) { mutableStateOf(false) }
    var subPickedManuallyThisEpisode by remember(session.item.id, session.episodeLabel) { mutableStateOf(false) }
    // Handle of the last (engine,url,hint) combination already auto-applied,
    // so later track reports (e.g. from the user's own manual pick) don't
    // fight a fresh selection. Keyed per episode like the hint itself.
    var subPrefHandledKey by remember(session.item.id, session.episodeLabel) { mutableStateOf<String?>(null) }
    // Subtitle delay resets per source (as before), now seeded from the
    // saved player default instead of always 0.
    var subDelaySec by remember(currentOption.url) {
        mutableStateOf(PlayerDefaultsPolicy.clampedSubDelaySec(playerDefaults?.subDelaySec ?: 0.0))
    }
    // Re-apply the delay whenever the SOURCE changes: the value is
    // re-seeded above, but the engine keeps the previous stream's applied
    // sub-delay, and LaunchedEffect(subDelaySec) does not re-run when the
    // new seed happens to equal the old value. The tick forces it.
    var subDelayApplyTick by remember { mutableStateOf(0) }
    LaunchedEffect(currentOption.url) {
        subDelayApplyTick++
    }
    // Subtitle delay only renders under libmpv. Do NOT auto-switch engines
    // here: flipping to MPV mid-playback recreated the stream and often
    // failed over to a different source. A UI chip offers the switch instead.
    LaunchedEffect(subDelaySec, subDelayApplyTick, activeEngine) {
        // No engine flip; MPV applies subDelaySec when the user is on MPV.
    }
    // Keyed per episode, NOT per source url: a failover mid-episode must not
    // reset the accumulator (flaky sources would otherwise never reach the
    // prompt threshold) or dismiss a showing prompt unanswered.
    var stillWatchingAccumMs by remember(session.item.id, session.episodeLabel) { mutableLongStateOf(0L) }
    var stillWatchingPrompted by remember(session.item.id, session.episodeLabel) { mutableStateOf(false) }
    var showStillWatching by remember(session.item.id, session.episodeLabel) { mutableStateOf(false) }
    // Keyed per episode (like preferredSubHint above) so failover to another
    // source of the same episode keeps the chosen external subtitle instead of
    // silently dropping captions. AI-synced files are cleared on source change.
    var activeExternalSub by remember(session.item.id, session.episodeLabel) { mutableStateOf<SubtitleTrack?>(null) }
    // A VAD-synced file was timed for the previous stream URL; never apply it
    // blindly to a different source after failover.
    LaunchedEffect(currentOption.url) {
        if (activeExternalSub?.source?.contains("VAD Synced", ignoreCase = true) == true) {
            activeExternalSub = null
        }
    }
    var showAdvisoriesBanner by remember(session.item.id) { mutableStateOf(false) }
    var advisoriesShownOnce by remember(session.item.id) { mutableStateOf(false) }
    var showPauseCurtain by remember { mutableStateOf(false) }
    var speed by remember { mutableFloatStateOf(1.0f) }
    var resizeMode by remember { mutableIntStateOf(AspectRatioFrameLayout.RESIZE_MODE_FIT) }
    var landscape by remember { mutableStateOf(true) }
    var tracks by remember(currentOption.url, activeEngine) { mutableStateOf<List<PlayerTrackInfo>>(emptyList()) }
    var chapters by remember(currentOption.url, activeEngine) { mutableStateOf<List<PlayerChapter>>(emptyList()) }
    var seekPulseLabel by remember { mutableStateOf<String?>(null) }
    // Bumped on every skip so back-to-back identical pulses (e.g. capped
    // 180s taps) restart the pulse timeout instead of expiring mid-streak.
    var seekPulseTick by remember { mutableIntStateOf(0) }
    // Sleep timer (Kodi-style): counts playing time only (see
    // SleepTimerPolicy); survives engine/source switches within this
    // player session, dies with the screen. Manual pause/seek does not
    // cancel it — the countdown simply suspends while not playing.
    var sleepTimerMinutes by remember { mutableIntStateOf(0) }
    var sleepTimerAccumMs by remember { mutableLongStateOf(0L) }
    var showSleepEndedChip by remember { mutableStateOf(false) }
    // Shared by the double-tap seek zones and the +/-10s transport orbs so a
    // streak can continue across either surface.
    val escalatingSkipTracker = remember { EscalatingSkipTracker() }
    var lastProgressAtMs by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    var firedStallKey by remember { mutableStateOf<String?>(null) }
    var firedStallPosMs by remember { mutableLongStateOf(-1L) }
    var firedStallAtMs by remember { mutableLongStateOf(0L) }
    // Consecutive reported positions (not the displayed positionMs, which
    // is deliberately held at the resume target/scrub position while the
    // engine catches up) drive stall-progress detection.
    var lastReportedPosMs by remember(currentOption.url, activeEngine) { mutableStateOf<Long?>(null) }
    // Last position actually persisted by the throttled progress save.
    var lastSavedProgressPosMs by remember(session.item.id, session.episodeLabel) { mutableStateOf<Long?>(null) }
    // Last automatic-failover signature/time, debouncing error flapping.
    var lastFailoverKey by remember { mutableStateOf<String?>(null) }
    var lastFailoverAtMs by remember { mutableLongStateOf(0L) }
    var lastEngineSwitchAtMs by remember { mutableLongStateOf(0L) }

    val audioManager = remember(context) { context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager } ?: return
    val maxVolume = remember(audioManager) { audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1) }
    var gestureHudIsBrightness by remember { mutableStateOf(false) }
    var gestureHudVisible by remember { mutableStateOf(false) }
    var gestureHudValue by remember { mutableFloatStateOf(0.5f) }
    var brightnessLevel by remember {
        mutableFloatStateOf(
            activity?.window?.attributes?.screenBrightness?.takeIf { it >= 0f } ?: 0.5f,
        )
    }
    var volumeLevel by remember {
        mutableFloatStateOf(audioManager.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / maxVolume.toFloat())
    }

    var togglePlayPause by remember { mutableStateOf<() -> Unit>({}) }
    var seekToFn by remember { mutableStateOf<(Long) -> Unit>({}) }
    var setSpeedFn by remember { mutableStateOf<(Float) -> Unit>({}) }
    var selectTrackFn by remember { mutableStateOf<(PlayerTrackInfo?, Boolean) -> Unit>({ _, _ -> }) }
    var selectExternalSubFn by remember { mutableStateOf<(SubtitleTrack) -> Unit>({}) }
    var setPausedFn by remember { mutableStateOf<(Boolean) -> Unit>({}) }

    // Intent-first play/pause: record the intent synchronously (engine polls
    // lag up to 500ms and would otherwise resurrect the old intent), then
    // tell the engine only when the intent actually changes state. This is
    // what keeps toggle-based callers (still-watching loop, lifecycle,
    // Continue) from inverting a pause the user just made.
    fun applyPausedIntent(paused: Boolean) {
        val shouldApply = PlaybackIntentPolicy.shouldApplyPaused(playIntent, paused)
        if (playIntent == paused) {
            playIntent = !paused
            playIntentChangedAtMs = SystemClock.elapsedRealtime()
        }
        if (!paused) showSleepEndedChip = false
        if (shouldApply) setPausedFn(paused)
    }

    /** Records an intent-only change (engine switch/retry/replay paths that
     *  re-create the engine with startPaused from the intent). */
    fun markPlayIntent(playing: Boolean) {
        if (playIntent != playing) {
            playIntent = playing
            playIntentChangedAtMs = SystemClock.elapsedRealtime()
        }
    }

    fun togglePlayPauseIntent() = applyPausedIntent(playIntent)

    // Press-and-hold speed: start swaps the engine to 2x through the same
    // setSpeedFn binding the speed button uses; stop restores the *current*
    // base speed (so a speed-button change made with a second finger during
    // the hold is kept instead of being overwritten by the pre-hold value).
    // Updated-state delegates keep these lambdas correct when called from
    // the long-lived gesture detectors captured at first composition.
    val latestSetSpeedFn by rememberUpdatedState(setSpeedFn)
    val latestSpeedForHold by rememberUpdatedState(speed)
    val latestControlsLockedForHold by rememberUpdatedState(controlsLocked)

    fun startHoldSpeed() {
        if (latestControlsLockedForHold || holdSpeedActiveState.value) return
        holdSpeedActiveState.value = true
        latestSetSpeedFn(HoldSpeedPolicy.SPEED)
    }

    fun stopHoldSpeed() {
        if (!holdSpeedActiveState.value) return
        holdSpeedActiveState.value = false
        latestSetSpeedFn(SeekbarTimePolicy.effectiveSpeed(latestSpeedForHold))
    }

    // A hold started during buffering must survive the load completing:
    // libmpv re-applies the base speed on FILE_LOADED (engine side), which
    // would otherwise clobber the 2x while the HUD still shows it and the
    // finger is still down. Re-assert the hold speed once buffering clears
    // (idempotent when the hold simply starts while not buffering).
    LaunchedEffect(isBuffering, holdSpeedActiveState.value) {
        if (holdSpeedActiveState.value && !isBuffering) {
            latestSetSpeedFn(HoldSpeedPolicy.SPEED)
        }
    }

    fun setControlsLocked(locked: Boolean) {
        controlsLocked = locked
        if (locked) {
            lastLockTapAtMs = 0L
            stopHoldSpeed()
            gestureHudVisible = false
            // Close every modal/picker so nothing interactive survives under
            // the tap-anywhere unlock blocker.
            showServerPicker = false
            showTrackPicker = false
            showChapters = false
            showStreamInfo = false
            showSleepTimerPicker = false
            syncByEarOpen = false
            if (showStillWatching) {
                // Locking dismisses the prompt unanswered (playback stays
                // paused by it). Reset its cycle so the prompted latch and
                // the full accumulator do not strand it forever: once the
                // user unlocks and resumes, the next prompt is a full
                // threshold away instead of never (or instantly).
                stillWatchingAccumMs = StillWatchingPolicy.accumulatedAfterPrompt()
                stillWatchingPrompted = false
            }
            showStillWatching = false
            showPauseCurtain = false
        } else {
            lastLockTapAtMs = 0L
            showControls = true
            controlsInteractionTick++
        }
    }

    fun tryUnlockOnDoubleTap() {
        val nowMs = SystemClock.elapsedRealtime()
        if (lastLockTapAtMs > 0L && nowMs - lastLockTapAtMs <= 500L) {
            lastLockTapAtMs = 0L
            setControlsLocked(false)
        } else {
            lastLockTapAtMs = nowMs
        }
    }

    // If the screen leaves composition mid-hold (finger still down), hand the
    // base speed back before the engine bindings are torn down.
    DisposableEffect(Unit) {
        onDispose {
            if (holdSpeedActiveState.value) {
                holdSpeedActiveState.value = false
                runCatching {
                    latestSetSpeedFn(SeekbarTimePolicy.effectiveSpeed(latestSpeedForHold))
                }
            }
        }
    }

    // Shared fatal-error path used by both engines and the stall watchdog.
    val handleEngineFatalError: (String) -> Unit = { err ->
        val canFailover = session.activeIndex + 1 < session.options.size || session.sourceFiles.size > 1
        if (canFailover && !session.switchingSource) {
            val nowMs = SystemClock.elapsedRealtime()
            val key = FailoverDebouncePolicy.failureKey(currentOption.url, positionMs, err)
            // Same failure flapping inside the debounce window (e.g. a
            // repeated VLC EncounteredError) is swallowed instead of
            // storming the source switcher. The stall watchdog's slower
            // re-arm still gets through after the window.
            if (FailoverDebouncePolicy.shouldAllow(lastFailoverKey, lastFailoverAtMs, nowMs, key)) {
                lastFailoverKey = key
                lastFailoverAtMs = nowMs
                playerError = null
                isBuffering = true
                onTryAutoFailover(err, positionMs)
            }
        } else {
            playerError = err
            isBuffering = false
        }
    }
    val latestHandleEngineFatalError by rememberUpdatedState(handleEngineFatalError)

    fun resetStallWatchdog() {
        firedStallKey = null
        firedStallPosMs = -1L
        firedStallAtMs = 0L
        // Manual retry/engine/source switches are explicit user actions:
        // let the next failure fail over immediately, debounce or not.
        lastFailoverKey = null
        lastFailoverAtMs = 0L
        lastProgressAtMs = SystemClock.elapsedRealtime()
    }

    fun cycleEngine(fromErrorOverlay: Boolean) {
        val nowMs = SystemClock.elapsedRealtime()
        if (nowMs - lastEngineSwitchAtMs < 450L) return
        lastEngineSwitchAtMs = nowMs
        if (fromErrorOverlay || playerError != null) markPlayIntent(true)
        if (activeEngine == ActiveEngine.MPV && SubtitleDelayEnginePolicy.requiresMpv(subDelaySec)) {
            if (fromErrorOverlay) {
                // Allow escaping a broken MPV playback from the error card.
                subDelaySec = 0.0
            } else {
                vadSyncMessage = "Reset subtitle delay to 0.0s before leaving libmpv."
                showControls = true
                controlsInteractionTick++
                return
            }
        }
        playerError = null
        isBuffering = true
        resetStallWatchdog()
        activeEngine = when (activeEngine) {
            ActiveEngine.EXO -> ActiveEngine.MPV
            ActiveEngine.MPV -> ActiveEngine.VLC
            ActiveEngine.VLC -> ActiveEngine.EXO
        }
        showControls = true
        controlsInteractionTick++
    }
    val latestSession by rememberUpdatedState(session)
    val latestOnSaveProgress by rememberUpdatedState(onSaveProgress)
    val latestPositionMsForSave by rememberUpdatedState(positionMs)
    val latestDurationMsForSave by rememberUpdatedState(durationMs)
    val latestPlayIntent by rememberUpdatedState(playIntent)
    val latestApplyPausedIntent by rememberUpdatedState({ paused: Boolean -> applyPausedIntent(paused) })

    val allSubtitles = remember(currentOption.subtitles, session.externalSubtitles, activeExternalSub) {
        // Put the active external/AI-synced track first so the 32-track cap in
        // the engines can never trim the subtitle the user is actually using.
        (listOfNotNull(activeExternalSub) + currentOption.subtitles + session.externalSubtitles)
            .filter { it.url.isNotBlank() }
            .distinctBy { it.url }
    }

    // Updated-state holders so helpers captured by the long-lived
    // pointerInput(Unit) gesture detectors never read stale plain values.
    val latestAllSubtitles by rememberUpdatedState(allSubtitles)
    val latestPreferredSubtitleLanguage by rememberUpdatedState(preferredSubtitleLanguage)
    val latestPlayerDefaults by rememberUpdatedState(playerDefaults)

    // If the saved default arrives after first composition (async VM/Prefs
    // load), seed the per-episode hints from it — unless the user already
    // picked subtitles manually this episode or turned them off.
    LaunchedEffect(playerDefaults?.subLangHint, defaultLanguage, session.item.id, session.episodeLabel) {
        if (!subPickedManuallyThisEpisode && !subsOff && activeExternalSub == null && preferredSubHint == null) {
            preferredSubHint = PlayerDefaultsPolicy.subHintFromLangHint(
                defaultLanguage.takeIf { it.isNotBlank() } ?: playerDefaults?.subLangHint,
            )
        }
    }
    LaunchedEffect(playerDefaults?.audioLangHint, defaultLanguage, session.item.id, session.episodeLabel) {
        if (preferredAudioHint == null) {
            preferredAudioHint = PlayerDefaultsPolicy.resolveAudioHint(
                defaultLanguage.takeIf { it.isNotBlank() } ?: playerDefaults?.audioLangHint,
                null,
            )
        }
    }

    // Auto-subtitle triggers (Apple TV-style, conservative): enable subs on
    // a skip-back >=10s, or when the device is muted at volume-gesture /
    // play-resume time. Never against an explicit "None" (subsOff), never
    // when a sub is already showing, never when no sub track exists — the
    // pure gate lives in AutoSubtitlePolicy. Enabling only ever selects a
    // track; it is not auto-disabled afterwards (user picks None to undo).
    fun maybeAutoEnableSubtitles(backSeekDeltaMs: Long, mutedTrigger: Boolean) {
        val builtInSubs = tracks.filter { !it.isAudio }
        val subAlreadySelected = activeExternalSub != null || builtInSubs.any { it.selected }
        val hasSubTrack = builtInSubs.isNotEmpty() || latestAllSubtitles.isNotEmpty()
        val shouldEnable = AutoSubtitlePolicy.shouldAutoEnable(
            backSeekDeltaMs = backSeekDeltaMs,
            streamVolume = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC),
            mutedTrigger = mutedTrigger,
            hasSubTrack = hasSubTrack,
            subsOff = subsOff,
            subAlreadySelected = subAlreadySelected,
        )
        if (!shouldEnable) return
        val candidates = builtInSubs.map { SubtitleTrackCandidate(id = it.id, label = it.label, langHint = it.langHint) }
        val effectiveHint = preferredSubHint
            ?: PlayerDefaultsPolicy.subHintFromLangHint(latestPlayerDefaults?.subLangHint)
        val preferredMatchId = SubtitlePreferencePolicy.findMatch(effectiveHint, candidates)?.id
        val target = builtInSubs.firstOrNull { it.id == preferredMatchId }
            ?: builtInSubs.firstOrNull {
                SubtitleLanguagePreference.matches(it.langHint ?: it.label, latestPreferredSubtitleLanguage)
            }
            ?: builtInSubs.firstOrNull()
        if (target != null) {
            preferredSubHint = PreferredSubtitleHint(
                trackId = target.id,
                label = target.label,
                langHint = target.langHint,
            )
            selectTrackFn(target, false)
            return
        }
        val external = latestAllSubtitles.firstOrNull {
            SubtitleLanguagePreference.matches(it.lang, latestPreferredSubtitleLanguage)
        } ?: latestAllSubtitles.firstOrNull() ?: return
        activeExternalSub = external
        // No engine flip: Exo overrides the loaded track, MPV sub-adds, and
        // VLC addSlaves (each engine falls back/flips only on failure).
        selectExternalSubFn(external)
    }

    // Escalating skip shared by the double-tap zones and the -10s/+10s orbs:
    // rapid same-direction taps escalate 10s -> 30s -> 60s -> 180s, and the
    // pulse label shows the step actually used. A back-skip also feeds the
    // auto-subtitle trigger above.
    fun performEscalatingSkip(direction: Int) {
        val stepMs = escalatingSkipTracker.record(direction, SystemClock.elapsedRealtime())
        val signedStepMs = EscalatingSkipPolicy.signedStepMs(stepMs, direction)
        val target = EscalatingSkipPolicy.clampedSeekTarget(positionMs, signedStepMs, durationMs)
        seekToFn(target)
        lastExplicitSeekAtMs = SystemClock.elapsedRealtime()
        controlsInteractionTick++
        seekPulseLabel = EscalatingSkipPolicy.formatLabel(signedStepMs)
        seekPulseTick++
        if (signedStepMs < 0L) {
            maybeAutoEnableSubtitles(backSeekDeltaMs = signedStepMs, mutedTrigger = false)
        }
    }

    val glassBackdrop = rememberLayerBackdrop()

    DisposableEffect(activity) {
        val window = activity?.window
        activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        val controller = window?.let { WindowCompat.getInsetsController(it, it.decorView) }
        controller?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller?.hide(WindowInsetsCompat.Type.systemBars())

        onDispose {
            // Belt-and-braces stop-audio-on-close: engines release themselves
            // in their own dispose effects, but an explicit pause intent here
            // guarantees no engine can keep decoding after the screen leaves
            // composition (field report: audio continuing in the background
            // after closing the player). Bindings guard released players.
            latestApplyPausedIntent(true)
            latestOnSaveProgress(latestSession.item, latestPositionMsForSave, latestDurationMsForSave, latestSession.episodeLabel)
            controller?.show(WindowInsetsCompat.Type.systemBars())
            window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            window?.let { w ->
                val lp = w.attributes
                if (lp.screenBrightness >= 0f) {
                    lp.screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
                    w.attributes = lp
                }
            }
        }
    }

    // Screen wake is tied to playback intent, not to the composition lifetime:
    // pausing (including the 5s pause curtain) clears FLAG_KEEP_SCREEN_ON so
    // the device sleeps at its normal screen-timeout, and resuming restores it.
    LaunchedEffect(activity, playIntent, showPauseCurtain) {
        val w = activity?.window ?: return@LaunchedEffect
        if (playIntent && !showPauseCurtain) {
            w.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            w.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    // Wall clock for the top bar (15s tick is plenty for an HH:mm readout and
    // costs less than the 500ms engine position polls already driving this).
    LaunchedEffect(Unit) {
        while (true) {
            wallClockMs = System.currentTimeMillis()
            delay(15_000L)
        }
    }

    // Locking re-hides the system bars. Android still transiently reveals them
    // on a swipe (BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE set above); the unlock
    // blocker keeps those touches from reaching player controls meanwhile.
    LaunchedEffect(controlsLocked) {
        if (controlsLocked) {
            val controller = activity?.window?.let { WindowCompat.getInsetsController(it, it.decorView) }
            controller?.hide(WindowInsetsCompat.Type.systemBars())
        }
    }

    // Pause on backgrounding (except PiP); auto-resume only if we paused it ourselves.
    // A manual pause before backgrounding leaves wasPlayingBeforePause=false, so ON_RESUME is a no-op.
    val lifecycleOwner = activity as? LifecycleOwner
    var wasPlayingBeforePause by remember { mutableStateOf(false) }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> {
                    if (activity?.isInPictureInPictureMode == true) {
                        wasPlayingBeforePause = false
                    } else if (PlaybackIntentPolicy.shouldPause(latestPlayIntent)) {
                        // Intent-based, not last-reported isPlaying: a manual
                        // pause <500ms ago (poll lag) must not be toggled back
                        // to playing in the background, and a manual resume
                        // must not be left playing while backgrounded.
                        wasPlayingBeforePause = true
                        latestApplyPausedIntent(true)
                    } else {
                        wasPlayingBeforePause = false
                    }
                }
                Lifecycle.Event.ON_RESUME -> {
                    if (wasPlayingBeforePause) {
                        wasPlayingBeforePause = false
                        latestApplyPausedIntent(false)
                    }
                }
                else -> Unit
            }
        }
        lifecycleOwner?.lifecycle?.addObserver(observer)
        onDispose { lifecycleOwner?.lifecycle?.removeObserver(observer) }
    }

    // Next episode must not inherit the previous episode's position/duration.
    LaunchedEffect(session.item.id, session.episodeLabel) {
        positionMs = session.resumePositionMs
        durationMs = 0L
        bufferedMs = 0L
    }

    // Terminal failover: the VM exhausted every backup candidate. Without
    // this the watchdog re-fires forever (its canFailover math never goes
    // false) and the spinner never resolves into an error.
    LaunchedEffect(session.failoverExhausted) {
        if (session.failoverExhausted) {
            playerError = "All backup sources failed to play. Pick another source or try again later."
            isBuffering = false
        }
    }

    // Stall watchdog: both engines report buffering+position via onStateUpdate, so a
    // polling parent loop can fail over when intended playback makes no progress.
    // lastProgressAtMs is refreshed on real progress (onStateUpdate) and whenever we
    // are not in buffering+playing, so the 20s window measures continuous intended buffering.
    LaunchedEffect(currentOption.url) {
        firedStallKey = null
        firedStallPosMs = -1L
        lastProgressAtMs = SystemClock.elapsedRealtime()
        // The progress clock is refreshed by real position progress (in
        // onStateUpdate), never by merely leaving the buffering+playing
        // state: engines flap the buffering flag around cache/underrun
        // boundaries, and resetting on every 1s sample outside the state
        // would let a permanently stuck position ride those flaps forever
        // without ever reaching the stall threshold. A fresh window is
        // granted only when playback was actually paused (or at start):
        // leaving buffering while still playing keeps the existing clock,
        // which real progress keeps refreshing.
        var wasStallCandidate = false
        var stallWindowResetPending = true
        while (true) {
            delay(1_000L)
            val stallCandidate = isPlaying && isBuffering
            if (stallCandidate && !wasStallCandidate && stallWindowResetPending) {
                lastProgressAtMs = SystemClock.elapsedRealtime()
                stallWindowResetPending = false
            }
            if (!stallCandidate && wasStallCandidate && !isPlaying) {
                stallWindowResetPending = true
            }
            wasStallCandidate = stallCandidate
            if (!stallCandidate) {
                continue
            }
            val nowMs = SystemClock.elapsedRealtime()
            val stallAfterMs = PlayerStallWatchdog.stallAfterMsFor(currentOption.url)
            if (PlayerStallWatchdog.isStalled(
                    isBuffering, isPlaying, nowMs, lastProgressAtMs, stallAfterMs,
                )
            ) {
                val stallKey = "${currentOption.url}@${positionMs / 2_000L}"
                // Re-arm if a previous firing was swallowed (e.g. the VM's
                // failover dedupe guard blocked it): without this, the latch
                // would suppress every later firing at this frozen position
                // and playback would spin forever.
                if (firedStallKey == stallKey && firedStallAtMs > 0L &&
                    nowMs - firedStallAtMs > stallAfterMs
                ) {
                    firedStallKey = null
                    firedStallPosMs = -1L
                    firedStallAtMs = 0L
                }
                if (firedStallKey != stallKey && playerError == null && !latestSession.switchingSource) {
                    firedStallKey = stallKey
                    firedStallPosMs = positionMs
                    firedStallAtMs = nowMs
                    latestHandleEngineFatalError("Playback stalled — switching…")
                }
            }
        }
    }

    // Still-watching prompt: accumulate actual playing time (not buffering)
    // and pause once the threshold is crossed until the user confirms.
    // The pause is intent-based: if the user paused within the last engine
    // poll (<500ms ago, isPlaying still reports playing) a toggle here would
    // RESUME behind the dialog and Continue would then re-pause. Guarding
    // on the optimistic playIntent (and applying via setPaused) makes the
    // prompt a no-op in that window; accumulation also requires intent so
    // the lag tick doesn't count paused time.
    LaunchedEffect(currentOption.url) {
        while (true) {
            delay(1_000L)
            if (isPlaying && playIntent && !isBuffering && !showStillWatching && !controlsLocked) {
                stillWatchingAccumMs += 1_000L
                if (StillWatchingPolicy.shouldPrompt(stillWatchingAccumMs, stillWatchingPrompted) &&
                    PlaybackIntentPolicy.shouldPauseForStillWatching(playIntent, showStillWatching)
                ) {
                    stillWatchingPrompted = true
                    showStillWatching = true
                    latestApplyPausedIntent(true)
                }
            }
        }
    }

    // Sleep timer: counts playing time only (paused/buffering suspends the
    // countdown without cancelling; picking a new timer resets it). On
    // expiry playback pauses intent-first and a dismissible chip shows —
    // the next 5s pause curtain does not cancel the timer interpretation,
    // and resuming playback clears the chip (see applyPausedIntent).
    LaunchedEffect(Unit) {
        while (true) {
            delay(1_000L)
            val minutes = sleepTimerMinutes
            if (minutes > 0 && SleepTimerPolicy.shouldCount(isPlaying, isBuffering, playIntent)) {
                sleepTimerAccumMs = SleepTimerPolicy.advanceAccumulated(
                    sleepTimerAccumMs, 1_000L, counts = true,
                )
                if (SleepTimerPolicy.shouldExpire(
                        SleepTimerPolicy.durationMsForMinutes(minutes), sleepTimerAccumMs,
                    )
                ) {
                    sleepTimerMinutes = 0
                    sleepTimerAccumMs = SleepTimerPolicy.accumulatedAfterPick()
                    showSleepTimerPicker = false
                    showTrackPicker = false
                    showSleepEndedChip = true
                    showControls = true
                    controlsInteractionTick++
                    latestApplyPausedIntent(true)
                }
            }
        }
    }

    // Re-apply the built-in subtitle choice / subs-off when tracks arrive on
    // a fresh engine (or source). External subs take precedence: MPV
    // re-adds them on FILE_LOADED and VLC passes them as a load-time option,
    // while Exo re-selects here (instant track match, rebuild fallback).
    // The handled-key guard makes this run once per
    // (engine,url,hint) combination; a manual pick changes the hint/subsOff
    // key parts, re-running the effect, where the already-selected match
    // (or an already-off track type) makes the re-selection a no-op.
    LaunchedEffect(tracks, activeEngine, currentOption.url, preferredSubHint, subsOff, activeExternalSub) {
        if (tracks.isEmpty()) return@LaunchedEffect
        val handledKey = "${activeEngine.name}|${currentOption.url}|$preferredSubHint|$subsOff|${activeExternalSub?.url}"
        if (subPrefHandledKey == handledKey) return@LaunchedEffect
        val extSub = activeExternalSub
        if (extSub != null) {
            // Always re-apply on Exo: its previous "only when nothing is
            // selected" guard let an auto-selected built-in track silently
            // replace the chosen external (incl. AI-synced file:// tracks,
            // which are never in the load-time item). selectExternalSub now
            // instant-matches loaded tracks, so re-applying is cheap and the
            // handled-key latch above still bounds it to once per combo.
            if (activeEngine == ActiveEngine.EXO) {
                selectExternalSubFn(extSub)
            }
            subPrefHandledKey = handledKey
            return@LaunchedEffect
        }
        val candidates = tracks.filter { !it.isAudio }
            .map { SubtitleTrackCandidate(id = it.id, label = it.label, langHint = it.langHint) }
        when (val action = SubtitlePreferencePolicy.resolve(subsOff, preferredSubHint, candidates)) {
            SubtitlePreferenceAction.TurnOff -> {
                if (candidates.isNotEmpty()) subPrefHandledKey = handledKey
                if (tracks.any { it.selected && !it.isAudio }) selectTrackFn(null, false)
            }
            is SubtitlePreferenceAction.Select -> {
                subPrefHandledKey = handledKey
                val match = tracks.firstOrNull { !it.isAudio && it.id == action.trackId }
                if (match != null && !match.selected) selectTrackFn(match, false)
            }
            SubtitlePreferenceAction.Keep -> {
                if (candidates.isNotEmpty()) subPrefHandledKey = handledKey
            }
        }
    }

    // Apply the audio hint (saved default seed or manual pick) on every
    // engine, not just libmpv's FILE_LOADED path: score-based match via
    // SubtitlePreferencePolicy (same engine-neutral label/lang scoring),
    // once per (engine,url,hint). A manual pick re-keys the effect and the
    // already-selected match makes it a no-op. Unsupported-audio handoffs
    // also flow through here after MPV's own FILE_LOADED application.
    LaunchedEffect(tracks, activeEngine, currentOption.url, preferredAudioHint) {
        val hint = preferredAudioHint?.trim().orEmpty()
        if (hint.isEmpty()) return@LaunchedEffect
        val audioTracksNow = tracks.filter { it.isAudio }
        if (audioTracksNow.isEmpty()) return@LaunchedEffect
        val handledKey = "${activeEngine.name}|${currentOption.url}|$hint"
        if (audioPrefHandledKey == handledKey) return@LaunchedEffect
        audioPrefHandledKey = handledKey
        val candidates = audioTracksNow.map {
            SubtitleTrackCandidate(id = it.id, label = it.label, langHint = it.langHint)
        }
        val matchId = SubtitlePreferencePolicy.findMatch(
            PreferredSubtitleHint(label = hint, langHint = hint), candidates,
        )?.id ?: return@LaunchedEffect
        val match = audioTracksNow.firstOrNull { it.id == matchId }
        if (match != null && !match.selected) selectTrackFn(match, true)
    }

    // Play-on-PC: snapshot of what the LAN server should serve right now.
    fun currentLanStream(option: StreamOption = currentOption): LanStream = LanStream(
        url = option.url,
        headers = option.headers,
        isHls = LanCastPolicy.looksHls(option.url, option.isHls),
        title = listOfNotNull(session.item.title, session.episodeLabel?.takeIf { it.isNotBlank() })
            .joinToString(" · "),
        resumeMs = positionMs,
        // Only an actually-selected external subtitle may drive the PC
        // overlay (and HLS rendition stripping server-side). Falling back
        // to the first listed subtitle would show captions on the PC
        // while the phone has subs off or an embedded track selected.
        subtitleUrl = if (option.url == currentOption.url) activeExternalSub?.url else null,
        transcode = LanCastPolicy.needsTranscode(option.url, option.isHls),
        // Fallback chain so the browser never silently takes a stream's
        // manifest-default language (often not English) when no manual
        // pick exists yet: saved audio default, then the explicit global
        // default language. (Never the subtitle preference: that is a
        // separate axis and must not dictate audio.)
        audioLangHint = preferredAudioHint
            ?: playerDefaults?.audioLangHint?.takeIf { it.isNotBlank() }
            ?: defaultLanguage.takeIf { it.isNotBlank() },
        poster = session.item.poster,
        backdrop = session.item.backdrop,
    )

    // Auto-cast on play (server control lives in Settings now): when the
    // setting is on, start (or retarget, if already running) the LAN cast
    // for each new item/episode/source. Keyed on identity + url only, not
    // on running, so a not-yet-running server still starts; onStartLanCast
    // is idempotent in the VM while running, so this cannot loop.
    LaunchedEffect(autoCastOnPlay, session.item.id, session.episodeLabel, currentOption.url) {
        if (autoCastOnPlay) onStartLanCast(currentLanStream())
    }

    // Retarget the LAN server when the stream changes under it (source
    // switch / failover / next episode). startLanCast is idempotent while
    // running (stream update only, same port and token); the PC page
    // reloads itself when it sees the stream sequence change.
    LaunchedEffect(
        currentOption.url,
        lanCastUi.running,
        activeExternalSub?.url,
        preferredAudioHint,
        preferredSubtitleLanguage,
    ) {
        // Always retarget: unsupported streams are transcoded by the server.
        // Subtitle/audio picks mid-cast re-key this too (hint-only server
        // updates are cheap: no page reload, no transcoder restart).
        if (lanCastUi.running) {
            onStartLanCast(currentLanStream())
        }
    }

    // Mirror subtitle styling to the PC page while casting.
    LaunchedEffect(subtitleStyle, lanCastUi.running) {
        if (lanCastUi.running) {
            lanServer?.updateSubtitleStyle(
                subtitleStyle.fontSizeSp,
                subtitleStyle.backgroundOpacity,
                subtitleStyle.textColorHex,
            )
        }
    }

    // Phone-master mirror push: while casting, the phone timeline is the
    // source of truth and the PC page follows it (see the page's mirror
    // poll). Pushes position/pause at 2x/sec for /state consumers; the PC
    // applies seek/rate corrections itself, so no engine fighting happens here.
    LaunchedEffect(lanCastUi.running) {
        val server = lanServer
        if (server == null || !lanCastUi.running) return@LaunchedEffect
        var lastGoodPosMs = 0L
        var pcBufferHold = false
        try {
        while (true) {
            // PC-issued transport controls (bidirectional mirror).
            server.consumeControl()?.let { (action, posMs) ->
                when (action) {
                    "play" -> applyPausedIntent(false)
                    "pause" -> applyPausedIntent(true)
                    "seek" -> if (posMs >= 0L) {
                        positionMs = posMs
                        lastExplicitSeekAtMs = SystemClock.elapsedRealtime()
                        seekToFn(posMs)
                    }
                }
            }
            // Browser-device buffering hold (phone-audio mode): while the
            // picture stalls there, pause this phone too instead of letting
            // its sound run ahead and stranding the video seconds behind.
            // Resumes when the page reports healthy again (or disconnects).
            val pcBuffering = server.audioToPhone && server.pcBufferingNow() && !isBuffering
            if (pcBuffering && playIntent) {
                // Latched: re-assert the pause even if a Play command
                // (browser or phone) arrived during the hold — the
                // picture is still buffering, so sound must wait.
                pcBufferHold = true
                applyPausedIntent(true)
            } else if (!pcBuffering && pcBufferHold) {
                pcBufferHold = false
                applyPausedIntent(false)
            }
            // Mirror the phone's ACTUAL subtitle selection (external pick,
            // selected embedded track, or explicit none) — not the global
            // language preference, which would re-enable captions the
            // user turned off or switch to a different language.
            val selectedSubtitleHint = activeExternalSub?.lang?.takeIf { it.isNotBlank() }
                ?: tracks.firstOrNull { !it.isAudio && it.selected }
                    ?.let { it.langHint?.takeIf { h -> h.isNotBlank() } ?: it.label }
                ?: ""
            // While this phone buffers (subtitle switches, source
            // hitches), publish a HELD position as paused: the browser
            // page pauses with us instead of playing ahead and then
            // seek-jittering back when buffering clears.
            if (!isBuffering) lastGoodPosMs = positionMs
            val publishPosMs = if (isBuffering) maxOf(positionMs, lastGoodPosMs) else positionMs
            server.updatePhoneState(
                publishPosMs,
                !playIntent || isBuffering,
                durationMs,
                if (holdSpeedActiveState.value) HoldSpeedPolicy.SPEED else speed,
                preferredAudioHint
                    ?: playerDefaults?.audioLangHint?.takeIf { it.isNotBlank() }
                    ?: defaultLanguage.takeIf { it.isNotBlank() },
                selectedSubtitleHint,
            )
            delay(500L)
        }
        } finally {
            // Server stopped (or screen left) mid-hold: release the
            // temporary pause so local playback doesn't stay paused.
            if (pcBufferHold) {
                pcBufferHold = false
                applyPausedIntent(false)
            }
        }
    }

    LaunchedEffect(landscape) {
        activity?.requestedOrientation = if (landscape) {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        } else {
            ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        }
    }

    LaunchedEffect(showControls, controlsInteractionTick, isPlaying, isScrubbing, showServerPicker, showTrackPicker, showChapters, showStreamInfo, showSleepTimerPicker, showStillWatching, syncByEarOpen, controlsLocked) {
        if (showControls && isPlaying && !isScrubbing && !showServerPicker && !showTrackPicker && !showChapters && !showStreamInfo && !showSleepTimerPicker && !showStillWatching && !syncByEarOpen && !controlsLocked) {
            delay(4_500L)
            showControls = false
        }
    }

    // Content Advisory overlay triggers right as initial HUD fades so it gets the full 7.5s window
    LaunchedEffect(isPlaying, isBuffering, showControls, session.advisories) {
        if (isPlaying && !isBuffering && !showControls && !advisoriesShownOnce && session.advisories.isNotEmpty()) {
            advisoriesShownOnce = true
            showAdvisoriesBanner = true
        }
    }

    // The hide timer is keyed only on the banner itself: keying the delay on
    // the gating state above would cancel it whenever controls reappear (or
    // the session emits) mid-banner, and advisoriesShownOnce would then block
    // any re-arm — stranding the banner visible forever after controls hide.
    LaunchedEffect(showAdvisoriesBanner) {
        if (showAdvisoriesBanner) {
            delay(7_500L)
            showAdvisoriesBanner = false
        }
    }

    // Paused for 5s -> Detail Curtain overlay ("You're watching")
    LaunchedEffect(isPlaying, isBuffering, playerError, showServerPicker, showTrackPicker, showChapters, showStreamInfo, showSleepTimerPicker, showStillWatching, syncByEarOpen, isScrubbing, controlsLocked) {
        if (!isPlaying && !isBuffering && playerError == null && !showServerPicker && !showTrackPicker && !showChapters && !showStreamInfo && !showSleepTimerPicker && !showStillWatching && !syncByEarOpen && !isScrubbing && !controlsLocked) {
            delay(5_000L)
            showControls = false
            showPauseCurtain = true
        } else {
            showPauseCurtain = false
        }
    }

    LaunchedEffect(seekPulseLabel, seekPulseTick) {
        if (seekPulseLabel != null) {
            delay(700L)
            seekPulseLabel = null
        }
    }

    LaunchedEffect(showSleepEndedChip) {
        if (showSleepEndedChip) {
            delay(8_000L)
            showSleepEndedChip = false
        }
    }

    LaunchedEffect(gestureHudVisible, gestureHudValue) {
        if (gestureHudVisible) {
            delay(900L)
            gestureHudVisible = false
        }
    }

    // Hoisted above the root Box (previously derived inline at their overlay
    // sites below) so the backdrop-capture gate can read them: the gate must
    // stay on while any of these glass surfaces is actually visible.
    val topStatusToast = when {
        session.switchingSource -> session.failoverBanner ?: "Switching to backup source…"
        songIdBusy || songIdStatus != null -> songIdStatus
        vadSyncMessage != null -> vadSyncMessage
        session.failoverBanner != null -> session.failoverBanner
        else -> null
    }

    // Built-in Intro / Recap / Credits Skip + Binge Next Episode (see the
    // pills' AnimatedVisibility below for the full gating).
    val activeSkipSegment: IntroSkipSegment? = remember(positionMs, session.introSkipData) {
        session.introSkipData.all.firstOrNull { seg: IntroSkipSegment ->
            positionMs in seg.startMs..seg.endMs
        }
    }
    // Next pill: shown while the skip-outro button is up; when no
    // outro segment exists for this episode, fall back to the
    // final minute. Clicking opens manual stream selection for
    // the next episode (no autoplay).
    val showNextEpisodePill = remember(positionMs, durationMs, session.nextEpisodeLabel, session.introSkipData, activeSkipSegment) {
        if (session.nextEpisodeLabel == null) return@remember false
        val outroAvailable = session.introSkipData.outro != null
        val inOutroWindow = activeSkipSegment?.kind == IntroSkipKind.OUTRO
        val lastMinute = durationMs > 60_000L && positionMs >= durationMs - 60_000L
        inOutroWindow || (!outroAvailable && lastMinute)
    }

    // Backdrop-capture gate (iteration 5): while attached, the full-screen
    // layerBackdrop below re-records the live video surface every frame and
    // each visible glass surface (~37 orbs/buttons/cards) shades that texture
    // — the dominant player frame cost. When NO glass surface is on screen
    // (controls hidden and no picker/sheet/chip/pill open) recording is pure
    // waste, so the layer is detached entirely. Every glass-bearing overlay
    // state must be listed here or its glass loses live refraction while
    // visible — note the skip/next pills, buffering card, gesture/hold HUDs,
    // seek pulse, toasts, sleep-ended chip and the lock chip all show with
    // controls hidden. (The pause curtain and advisories banner contain no
    // glass and are deliberately excluded.) The remembered LayerBackdrop
    // keeps its last captured texture, so glass still fading out via
    // AnimatedVisibility when its state flips off samples that last frame
    // (falling back to its surface/highlight/shadow draw if none exists)
    // instead of a live capture — perceptually identical over a ~fade-out.
    val glassCaptureActive = showControls || playerError != null || controlsLocked ||
        showServerPicker || showTrackPicker || showChapters || showStreamInfo ||
        showSleepTimerPicker || showStillWatching || syncByEarOpen ||
        gestureHudVisible || holdSpeedActiveState.value || seekPulseLabel != null ||
        (isBuffering && isPlaying && playerError == null) ||
        identifiedSong != null || showSleepEndedChip || topStatusToast != null ||
        activeSkipSegment != null || showNextEpisodePill ||
        // Black cast screen: status pill + A/V sync stepper carry glass.
        (lanCastUi.running && lanCastUi.pcConnected && lanCastUi.pcPlaying)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black),
    ) {
        // Live playing TextureView video + ambient fallback inside layerBackdrop so ALL glass overlays & menus refract live video.
        // Gated by glassCaptureActive above: no visible glass -> no per-frame capture of the video surface.
        Box(
            modifier = Modifier
                .fillMaxSize()
                .then(if (glassCaptureActive) Modifier.layerBackdrop(glassBackdrop) else Modifier),
        ) {
            // An engine view (Exo/MPV/VLC, all fillMaxSize) is always composed
            // in this Box below, so backdrop/poster artwork under it is never
            // visible — don't decode/draw it (artworkUrl = null). The
            // wallpaper's black gradient still shows through any transparent
            // letterbox, exactly as before.
            AmbientAuroraWallpaper(
                artworkUrl = null,
                modifier = Modifier.fillMaxSize(),
            )

            if (activeEngine == ActiveEngine.EXO) {
                ExoEngineView(
                    url = currentOption.url,
                    isHls = currentOption.isHls,
                    headers = currentOption.headers,
                    subtitles = allSubtitles,
                    subtitleStyle = subtitleStyle,
                    resumePositionMs = if (session.activeIndex == 0 || positionMs > 5_000L) positionMs else 0L,
                    resizeMode = resizeMode,
                    speed = speed,
                    startPaused = !playIntent,
                    audioOnly = lanCastUi.running && lanCastUi.pcConnected && lanCastUi.pcPlaying,
                    muted = lanCastUi.running && lanCastUi.pcConnected && lanCastUi.pcPlaying && !lanCastUi.audioToPhone,
                    onStateUpdate = { playing, buffering, pos, buf, dur ->
                        val progressed = StallProgressPolicy.isProgress(lastReportedPosMs, pos)
                        lastReportedPosMs = pos
                        if (playing && progressed) {
                            lastProgressAtMs = SystemClock.elapsedRealtime()
                            val firedPos = firedStallPosMs
                            if (firedStallKey != null && firedPos >= 0L && abs(pos - firedPos) > 2_000L) {
                                firedStallKey = null
                                firedStallPosMs = -1L
                                firedStallAtMs = 0L
                            }
                        }
                        isPlaying = playing
                        playIntent = PlaybackIntentPolicy.reconciledIntent(
                            playIntent, playing, playIntentChangedAtMs, SystemClock.elapsedRealtime(),
                        )
                        isBuffering = buffering
                        if (acceptReportedPosition(pos, buffering)) {
                            positionMs = pos.coerceAtLeast(0L)
                        }
                        bufferedMs = buf.coerceAtLeast(0L)
                        if (dur > 0L) durationMs = dur
                        if (ProgressSavePolicy.shouldSave(lastSavedProgressPosMs, pos, playing)) {
                            lastSavedProgressPosMs = pos.coerceAtLeast(0L)
                            onSaveProgress(session.item, pos.coerceAtLeast(0L), durationMs.coerceAtLeast(0L), session.episodeLabel)
                        }
                    },
                    onTracksChanged = { tracks = it },
                    onVideoFormatChanged = { selectedVideoFormat = it },
                    onChaptersChanged = { chapters = it },
                    onDecoderUnsupported = { audioHint ->
                        Log.w("FluxPlayer", "ExoPlayer unsupported codec/audio ($audioHint), switching to libmpv automatically")
                        if (!audioHint.isNullOrBlank()) preferredAudioHint = audioHint
                        playerError = null
                        isBuffering = true
                        resetStallWatchdog()
                        activeEngine = ActiveEngine.MPV
                    },
                    onFatalError = handleEngineFatalError,
                    onBindControls = { toggle, seek, spd, selectTrk, selectExt, setPaused ->
                        togglePlayPause = toggle
                        seekToFn = seek
                        setSpeedFn = spd
                        selectTrackFn = selectTrk
                        selectExternalSubFn = selectExt
                        setPausedFn = setPaused
                    },
                )
            } else if (activeEngine == ActiveEngine.MPV) {
                MpvEngineView(
                    url = currentOption.url,
                    headers = currentOption.headers,
                    subtitles = allSubtitles,
                    subtitleStyle = subtitleStyle,
                    subDelaySec = subDelaySec,
                    playerAudioConfig = playerAudioConfig,
                    resumePositionMs = positionMs,
                    preferredAudioHint = preferredAudioHint,
                    activeExternalSub = activeExternalSub,
                    resizeMode = resizeMode,
                    speed = speed,
                    startPaused = !playIntent,
                    audioOnly = lanCastUi.running && lanCastUi.pcConnected && lanCastUi.pcPlaying,
                    muted = lanCastUi.running && lanCastUi.pcConnected && lanCastUi.pcPlaying && !lanCastUi.audioToPhone,
                    onStateUpdate = { playing, buffering, pos, dur ->
                        val progressed = StallProgressPolicy.isProgress(lastReportedPosMs, pos)
                        lastReportedPosMs = pos
                        if (playing && progressed) {
                            lastProgressAtMs = SystemClock.elapsedRealtime()
                            val firedPos = firedStallPosMs
                            if (firedStallKey != null && firedPos >= 0L && abs(pos - firedPos) > 2_000L) {
                                firedStallKey = null
                                firedStallPosMs = -1L
                                firedStallAtMs = 0L
                            }
                        }
                        isPlaying = playing
                        playIntent = PlaybackIntentPolicy.reconciledIntent(
                            playIntent, playing, playIntentChangedAtMs, SystemClock.elapsedRealtime(),
                        )
                        isBuffering = buffering
                        if (acceptReportedPosition(pos, buffering)) {
                            positionMs = pos.coerceAtLeast(0L)
                        }
                        // libmpv reports no cache-ahead position here; mirror the
                        // played position so a previous engine's bufferedMs
                        // (e.g. ExoPlayer near-end) doesn't stay stuck on screen.
                        bufferedMs = pos.coerceAtLeast(0L)
                        if (dur > 0L) durationMs = dur
                        if (ProgressSavePolicy.shouldSave(lastSavedProgressPosMs, pos, playing)) {
                            lastSavedProgressPosMs = pos.coerceAtLeast(0L)
                            onSaveProgress(session.item, pos.coerceAtLeast(0L), durationMs.coerceAtLeast(0L), session.episodeLabel)
                        }
                    },
                    onTracksChanged = { tracks = it },
                    onChaptersChanged = { chapters = it },
                    onError = handleEngineFatalError,
                    onBindControls = { toggle, seek, spd, selectTrk, selectExt, setPaused ->
                        togglePlayPause = toggle
                        seekToFn = seek
                        setSpeedFn = spd
                        selectTrackFn = selectTrk
                        selectExternalSubFn = selectExt
                        setPausedFn = setPaused
                    },
                )
            } else {
                VlcEngineView(
                    url = currentOption.url,
                    headers = currentOption.headers,
                    subtitles = allSubtitles,
                    resumePositionMs = positionMs,
                    speed = speed,
                    startPaused = !playIntent,
                    audioOnly = lanCastUi.running && lanCastUi.pcConnected && lanCastUi.pcPlaying,
                    muted = lanCastUi.running && lanCastUi.pcConnected && lanCastUi.pcPlaying && !lanCastUi.audioToPhone,
                    activeExternalSub = activeExternalSub,
                    onExternalSubUnsupported = {
                        // VLC addSlave didn't stick; libmpv hot-adds instead.
                        if (activeEngine == ActiveEngine.VLC) activeEngine = ActiveEngine.MPV
                    },
                    onStateUpdate = { playing, buffering, pos, dur ->
                        val progressed = StallProgressPolicy.isProgress(lastReportedPosMs, pos)
                        lastReportedPosMs = pos
                        if (playing && progressed) {
                            lastProgressAtMs = SystemClock.elapsedRealtime()
                            val firedPos = firedStallPosMs
                            if (firedStallKey != null && firedPos >= 0L && abs(pos - firedPos) > 2_000L) {
                                firedStallKey = null
                                firedStallPosMs = -1L
                                firedStallAtMs = 0L
                            }
                        }
                        isPlaying = playing
                        playIntent = PlaybackIntentPolicy.reconciledIntent(
                            playIntent, playing, playIntentChangedAtMs, SystemClock.elapsedRealtime(),
                        )
                        isBuffering = buffering
                        if (acceptReportedPosition(pos, buffering)) {
                            positionMs = pos.coerceAtLeast(0L)
                        }
                        // libVLC reports no cache-ahead position here; mirror
                        // the played position (see the libmpv note above).
                        bufferedMs = pos.coerceAtLeast(0L)
                        if (dur > 0L) durationMs = dur
                        if (ProgressSavePolicy.shouldSave(lastSavedProgressPosMs, pos, playing)) {
                            lastSavedProgressPosMs = pos.coerceAtLeast(0L)
                            onSaveProgress(session.item, pos.coerceAtLeast(0L), durationMs.coerceAtLeast(0L), session.episodeLabel)
                        }
                    },
                    onTracksChanged = { tracks = it },
                    onChaptersChanged = { chapters = it },
                    onFatalError = handleEngineFatalError,
                    onBindControls = { toggle, seek, spd, selectTrk, selectExt, setPaused ->
                        togglePlayPause = toggle
                        seekToFn = seek
                        setSpeedFn = spd
                        selectTrackFn = selectTrk
                        selectExternalSubFn = selectExt
                        setPausedFn = setPaused
                    },
                )
            }
        }

        // LAN-cast mirror: while the PC page is connected the phone screen
        // stays black (VLC-style) — engines also disable their video track in
        // audioOnly mode. In phone-audio routing a small glass A/V sync
        // stepper sits on the black screen: −/+ trims the browser picture
        // against this phone's sound by 100ms steps (tap the value to
        // re-zero). The rest of the black surface stays non-clickable, so
        // taps still reach the gesture layer.
        if (lanCastUi.running && lanCastUi.pcConnected && lanCastUi.pcPlaying) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black),
            )
        }

        // Gesture layer (Tap = show/hide HUD · Double-tap L/R = escalating
        // -10s..-180s / +10s..+180s · Press-and-hold = temporary 2x ·
        // Swipe L/R = Brightness / Volume).
        // While locked every handler is inert except tap-to-unlock: onTap and
        // onDoubleTap unlock (a double-tap never seeks), long-press and drag
        // do nothing. The full-screen unlock blocker near the end of this Box
        // normally intercepts locked touches first; these checks are the
        // handler-level gate for anything that still reaches this layer.
        val latestMaxVolume by rememberUpdatedState(maxVolume)
        val latestControlsLocked by rememberUpdatedState(controlsLocked)
        // Full-screen modals own their touches (their own handlers above this
        // layer still fire). Without this gate, taps/drags on areas that do
        // not consume them (sources drawer card, dim backdrop outside a
        // panel) fall through and seek / change volume or brightness behind
        // the modal; the error card gets the same guard. The pause curtain
        // is deliberately excluded: it is the idle paused state (its own
        // tap-to-show-controls still owns taps), not a modal the user opened.
        val latestGesturesBlocked by rememberUpdatedState(
            showServerPicker || showTrackPicker || showChapters || showStreamInfo ||
                showSleepTimerPicker || showStillWatching || playerError != null,
        )
        var dragZone by remember { mutableStateOf(GestureZonePolicy.Zone.NONE) }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    detectTapGestures(
                        // Release of the press restores the pre-hold speed. A
                        // short tap/double-tap releases before any long-press
                        // fired, so stopHoldSpeed() is a no-op there and tap /
                        // double-tap recognition is unaffected; the long-press
                        // timeout (~500ms stationary) is what separates a hold
                        // from the first half of a double-tap.
                        onPress = {
                            // finally guarantees the restore even if the
                            // detector cancels this press scope on up/cancel.
                            try {
                                tryAwaitRelease()
                            } finally {
                                stopHoldSpeed()
                            }
                        },
                        onLongPress = {
                            if (!latestControlsLocked && !latestGesturesBlocked) startHoldSpeed()
                        },
                        onTap = {
                            if (latestControlsLocked) {
                                // Locked: single tap does nothing — the lock
                                // blocker requires a double-tap (see
                                // tryUnlockOnDoubleTap); onDoubleTap below
                                // unlocks if a gesture ever reaches here.
                            } else if (!latestGesturesBlocked) {
                                showControls = !showControls
                            }
                        },
                        onDoubleTap = { offset ->
                            if (latestControlsLocked) {
                                setControlsLocked(false)
                            } else if (!latestGesturesBlocked) {
                                // Escalating steps (10s -> 30s -> 60s -> 180s
                                // on rapid same-side taps) via the shared
                                // tracker; the pulse label shows the step used.
                                performEscalatingSkip(if (offset.x < size.width / 2f) -1 else 1)
                            }
                        },
                    )
                }
                .pointerInput(Unit) {
                    detectVerticalDragGestures(
                        onDragStart = { startOffset ->
                            if (!latestControlsLocked && !latestGesturesBlocked) {
                                // A real drag wins over a hold in progress:
                                // end the 2x boost before brightness/volume.
                                stopHoldSpeed()
                                // Only the outer quarters are brightness/volume
                                // zones (see GestureZonePolicy); a drag starting
                                // in the middle band stays inert — no HUD, no
                                // value change, no accidental wake.
                                val zone = GestureZonePolicy.zoneFor(startOffset.x, size.width.toFloat())
                                dragZone = zone
                                if (zone == GestureZonePolicy.Zone.NONE) return@detectVerticalDragGestures
                                controlsInteractionTick++
                                gestureHudIsBrightness = zone == GestureZonePolicy.Zone.BRIGHTNESS
                                if (zone == GestureZonePolicy.Zone.BRIGHTNESS) {
                                    val current = activity?.window?.attributes?.screenBrightness?.takeIf { it >= 0f } ?: brightnessLevel
                                    brightnessLevel = current
                                    gestureHudValue = current
                                } else {
                                    val volFrac = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / latestMaxVolume.toFloat()
                                    volumeLevel = volFrac
                                    gestureHudValue = volFrac
                                    // Muted at gesture start: auto-enable subs.
                                    if (volFrac <= 0f) {
                                        maybeAutoEnableSubtitles(backSeekDeltaMs = 0L, mutedTrigger = true)
                                    }
                                }
                                gestureHudVisible = true
                            }
                        },
                        onVerticalDrag = { _, dragAmount ->
                            if (dragZone != GestureZonePolicy.Zone.NONE && !latestControlsLocked && !latestGesturesBlocked) {
                                val delta = -dragAmount / (size.height * 0.62f).coerceAtLeast(1f)
                                if (dragZone == GestureZonePolicy.Zone.BRIGHTNESS) {
                                    val next = (brightnessLevel + delta).coerceIn(0.02f, 1f)
                                    brightnessLevel = next
                                    gestureHudValue = next
                                    activity?.window?.let { w ->
                                        val lp = w.attributes
                                        lp.screenBrightness = next
                                        w.attributes = lp
                                    }
                                } else {
                                    val next = (volumeLevel + delta).coerceIn(0f, 1f)
                                    volumeLevel = next
                                    gestureHudValue = next
                                    val targetInt = (next * latestMaxVolume).roundToInt().coerceIn(0, latestMaxVolume)
                                    audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, targetInt, 0)
                                    // Dragged to muted: auto-enable subs (Apple TV-style).
                                    if (targetInt == 0) {
                                        maybeAutoEnableSubtitles(backSeekDeltaMs = 0L, mutedTrigger = true)
                                    }
                                }
                                gestureHudVisible = true
                            }
                        },
                        // Reset the zone when the gesture ends, or the NEXT
                        // drag (e.g. one starting in the middle band) would
                        // inherit this zone and keep changing the value.
                        // Also hide the HUD so it does not linger.
                        onDragEnd = {
                            dragZone = GestureZonePolicy.Zone.NONE
                            gestureHudVisible = false
                        },
                        onDragCancel = {
                            dragZone = GestureZonePolicy.Zone.NONE
                            gestureHudVisible = false
                        },
                    )
                },
        )

        // A/V sync stepper: composed AFTER the gesture layer so its taps
        // win hit-testing (the black overlay itself stays above).
        if (lanCastUi.running && lanCastUi.pcConnected && lanCastUi.pcPlaying && lanCastUi.audioToPhone) {
                    LiquidGlassCard(
                        backdrop = glassBackdrop,
                        cornerRadius = 100.dp,
                        frosted = true,
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(bottom = 108.dp),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            LiquidGlassOrb(
                                onClick = {
                                    onLanManualSyncAdjust(-100)
                                    controlsInteractionTick++
                                },
                                backdrop = glassBackdrop,
                                modifier = Modifier.semantics { contentDescription = "Picture earlier" },
                                size = 36.dp,
                                enabled = lanCastUi.manualSyncMs > -3_000,
                            ) {
                                Text("−", style = MaterialTheme.typography.titleLarge, color = Color.White.copy(alpha = if (lanCastUi.manualSyncMs <= -3_000) 0.35f else 1f))
                            }
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier
                                    .semantics { contentDescription = "Reset A/V sync" }
                                    .clickable {
                                        onLanManualSyncAdjust(-lanCastUi.manualSyncMs)
                                        controlsInteractionTick++
                                    },
                            ) {
                                Text(
                                    text = String.format(Locale.US, "%+dms", lanCastUi.manualSyncMs),
                                    style = MaterialTheme.typography.labelLarge,
                                    color = Color.White,
                                )
                                Text(
                                    text = "A/V sync",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color.White.copy(alpha = 0.65f),
                                )
                            }
                            LiquidGlassOrb(
                                onClick = {
                                    onLanManualSyncAdjust(100)
                                    controlsInteractionTick++
                                },
                                backdrop = glassBackdrop,
                                modifier = Modifier.semantics { contentDescription = "Picture later" },
                                size = 36.dp,
                                enabled = lanCastUi.manualSyncMs < 3_000,
                            ) {
                                Text("+", style = MaterialTheme.typography.titleLarge, color = Color.White.copy(alpha = if (lanCastUi.manualSyncMs >= 3_000) 0.35f else 1f))
                            }
                        }
                    }
        }

        // Black cast-screen status pill (same active condition as the black
        // overlay + A/V stepper above). pcBufferingNow() is read during
        // composition; position polls recompose this ~1/sec anyway.
        if (lanCastUi.running && lanCastUi.pcConnected && lanCastUi.pcPlaying) {
            val pcBuffering = lanServer?.pcBufferingNow() == true
            LiquidGlassCard(
                backdrop = glassBackdrop,
                cornerRadius = 100.dp,
                frosted = true,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .padding(top = 18.dp)
                    .clickable(interactionSource = null, indication = null) {
                        showControls = !showControls
                        controlsInteractionTick++
                    }
                    .semantics {
                        contentDescription = if (pcBuffering) "Browser buffering…" else "Playing in browser. Tap for controls."
                    },
            ) {
                Text(
                    text = if (pcBuffering) "Browser buffering…" else "Playing in browser · tap for controls",
                    style = MaterialTheme.typography.labelLarge,
                    color = Color.White,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp),
                )
            }
        }

        // Top-Middle Liquid Glass Brightness & Volume Value Meter HUD
        val hudTopMargin by animateDpAsState(if (showControls) 66.dp else 18.dp, label = "hudTopMargin")
        AnimatedVisibility(
            visible = gestureHudVisible && !controlsLocked,
            enter = fadeIn() + scaleIn(initialScale = 0.9f),
            exit = fadeOut() + scaleOut(targetScale = 0.9f),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(top = hudTopMargin),
        ) {
            LiquidGlassCard(backdrop = glassBackdrop, cornerRadius = 100.dp) {
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    val icon = when {
                        gestureHudIsBrightness -> if (gestureHudValue < 0.35f) Icons.Rounded.BrightnessLow else Icons.Rounded.BrightnessHigh
                        gestureHudValue <= 0.02f -> Icons.AutoMirrored.Rounded.VolumeOff
                        gestureHudValue < 0.45f -> Icons.AutoMirrored.Rounded.VolumeDown
                        else -> Icons.AutoMirrored.Rounded.VolumeUp
                    }
                    Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                    Box(
                        modifier = Modifier
                            .width(96.dp)
                            .height(5.dp)
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = 0.22f)),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(gestureHudValue.coerceIn(0f, 1f))
                                .height(5.dp)
                                .clip(CircleShape)
                                .background(Color.White),
                        )
                    }
                    Text(
                        text = "${(gestureHudValue * 100).roundToInt()}%",
                        style = MaterialTheme.typography.labelMedium,
                        color = Color.White,
                    )
                }
            }
        }

        // Press-and-hold 2x indicator (visible only while the finger is down)
        AnimatedVisibility(
            visible = holdSpeedActiveState.value && !controlsLocked,
            enter = fadeIn() + scaleIn(initialScale = 0.9f),
            exit = fadeOut() + scaleOut(targetScale = 0.9f),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(top = 72.dp),
        ) {
            LiquidGlassCard(backdrop = glassBackdrop, cornerRadius = 100.dp, frosted = true) {
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(Icons.Rounded.FastForward, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                    Text("2×", style = MaterialTheme.typography.titleMedium, color = Color.White, fontWeight = FontWeight.Bold)
                }
            }
        }

        // Buffering + P2P Swarm Progress Indicator (shifts clear of Play/Pause orb when HUD is open)
        val bufOffset by animateDpAsState(if (showControls && playerError == null) 142.dp else 0.dp, label = "bufOffset")
        // isPlaying is intended playback (engines fold playWhenReady/!paused into it),
        // so a user pause during buffering hides the spinner instead of leaving it stuck.
        AnimatedVisibility(
            visible = isBuffering && isPlaying && playerError == null && !showServerPicker,
            enter = playerOverlayEnter,
            exit = playerOverlayExit,
            modifier = Modifier
                .align(Alignment.Center)
                .padding(bottom = bufOffset),
        ) {
            LiquidGlassCard(
                backdrop = glassBackdrop,
                cornerRadius = 22.dp,
                frosted = true,
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 14.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        CircularProgressIndicator(color = Color.White, modifier = Modifier.size(22.dp), strokeWidth = 2.5.dp)
                        Column {
                            Text("Buffering Stream", style = MaterialTheme.typography.titleSmall, color = Color.White)
                            torrentStats?.let { st ->
                                Text(st.compactBadge(), style = MaterialTheme.typography.labelSmall, color = Color(0xFF6EE7B7))
                            }
                        }
                    }
                    LiquidGlassButton(
                        onClick = {
                            showServerPicker = true
                            controlsInteractionTick++
                        },
                        backdrop = glassBackdrop,
                        height = 36.dp,
                    ) {
                        Text("Switch server", color = Color.White, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }

        // Double-tap seek indicator pill
        AnimatedVisibility(
            visible = seekPulseLabel != null,
            enter = fadeIn() + scaleIn(initialScale = 0.85f),
            exit = fadeOut() + scaleOut(targetScale = 0.85f),
            modifier = Modifier.align(Alignment.Center),
        ) {
            LiquidGlassCard(backdrop = glassBackdrop, cornerRadius = 100.dp, frosted = true) {
                Text(
                    text = seekPulseLabel.orEmpty(),
                    style = MaterialTheme.typography.titleLarge,
                    color = Color.White,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 12.dp),
                )
            }
        }

        // Floating Failover / Switching / VAD Sync Toast Pill
        LaunchedEffect(vadSyncMessage, vadSyncBusy) {
            if (vadSyncMessage != null && !vadSyncBusy) {
                delay(5500L)
                vadSyncMessage = null
            }
        }
        LaunchedEffect(songIdStatus, songIdBusy) {
            if (songIdStatus != null && !songIdBusy) {
                delay(4500L)
                songIdStatus = null
            }
        }
        LaunchedEffect(identifiedSong) {
            if (identifiedSong != null) {
                delay(10_000L)
                identifiedSong = null
            }
        }

        // Identified Background Song Liquid Glass Toast Card
        AnimatedVisibility(
            visible = identifiedSong != null,
            enter = fadeIn() + scaleIn(initialScale = 0.92f),
            exit = fadeOut() + scaleOut(targetScale = 0.92f),
            modifier = Modifier
                .align(Alignment.TopEnd)
                .statusBarsPadding()
                .padding(top = 68.dp, end = 20.dp),
        ) {
            identifiedSong?.let { song ->
                LiquidGlassCard(
                    backdrop = glassBackdrop,
                    cornerRadius = 18.dp,
                    frosted = true,
                    modifier = Modifier.width(290.dp),
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        if (!song.coverUrl.isNullOrBlank()) {
                            SubcomposeAsyncImage(
                                model = song.coverUrl,
                                contentDescription = song.title,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .size(48.dp)
                                    .clip(RoundedCornerShape(10.dp)),
                            )
                        } else {
                            Box(
                                modifier = Modifier
                                    .size(48.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(Color(0xFF282040)),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(Icons.Rounded.MusicNote, contentDescription = null, tint = Color.White)
                            }
                        }
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(song.sourceLabel, style = MaterialTheme.typography.labelSmall, color = Color(0xFF7CE7FF))
                            Text(song.title, style = MaterialTheme.typography.bodyMedium, color = Color.White, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                listOfNotNull(song.artist, song.album).joinToString(" · "),
                                style = MaterialTheme.typography.labelSmall,
                                color = palette.textMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Icon(
                            Icons.Rounded.Close,
                            contentDescription = "Dismiss",
                            tint = palette.textMuted,
                            modifier = Modifier
                                .size(18.dp)
                                .clickable { identifiedSong = null },
                        )
                    }
                }
            }
        }

        // topStatusToast is derived above the root Box (backdrop-capture gate).
        AnimatedVisibility(
            visible = topStatusToast != null && !syncByEarOpen,
            enter = fadeIn() + slideInVertically { -it },
            exit = fadeOut() + slideOutVertically { -it },
            modifier = Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(top = 64.dp),
        ) {
            LiquidGlassCard(backdrop = glassBackdrop, cornerRadius = 100.dp, frosted = true) {
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (session.switchingSource || vadSyncBusy) {
                        CircularProgressIndicator(color = Color.White, strokeWidth = 2.dp, modifier = Modifier.size(14.dp))
                    }
                    Text(
                        text = topStatusToast.orEmpty(),
                        style = MaterialTheme.typography.labelMedium,
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        // Built-in Intro / Recap / Credits Skip + Binge Next Episode Floating Liquid Glass Pills
        // (activeSkipSegment / showNextEpisodePill are derived above the root
        // Box so the backdrop-capture gate can read them.)
        AnimatedVisibility(
            visible = (activeSkipSegment != null || showNextEpisodePill) && !showTrackPicker && !showServerPicker && !showChapters && !showStreamInfo && !showStillWatching && !controlsLocked && !showPauseCurtain,
            enter = fadeIn() + scaleIn(initialScale = 0.92f),
            exit = fadeOut() + scaleOut(targetScale = 0.92f),
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .navigationBarsPadding()
                .padding(end = 24.dp, bottom = if (showControls) 118.dp else 32.dp),
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                activeSkipSegment?.let { seg ->
                    LiquidGlassButton(
                        onClick = {
                            val isOutro = session.introSkipData.outro?.let {
                                seg.startMs >= it.startMs && seg.endMs <= it.endMs + 1_000L
                            } == true
                            if (isOutro) onEpisodeCompleted()
                            val segTarget = EscalatingSkipPolicy.clampedSeekTarget(seg.endMs, 250L, durationMs)
                            positionMs = segTarget
                            lastExplicitSeekAtMs = SystemClock.elapsedRealtime()
                            seekToFn(segTarget)
                            controlsInteractionTick++
                        },
                        backdrop = glassBackdrop,
                        primaryWhite = false,
                    ) {
                        Icon(Icons.Rounded.FastForward, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                        Text(seg.label, color = Color.White, fontWeight = FontWeight.Bold)
                    }
                }
                if (showNextEpisodePill && session.nextEpisodeLabel != null) {
                    LiquidGlassButton(
                        onClick = {
                            markPlayIntent(true)
                            controlsInteractionTick++
                            onNextEpisodeClick()
                        },
                        backdrop = glassBackdrop,
                        primaryWhite = false,
                    ) {
                        Icon(Icons.Rounded.SkipNext, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                        Text(
                            text = "Next · ${session.nextEpisodeLabel}",
                            color = Color.White,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
            }
        }

        // Top-left Content Advisory Banner (Screenshot 1: vertical white bar + Violence / Nudity / Profanity...)
        AnimatedVisibility(
            visible = showAdvisoriesBanner && session.advisories.isNotEmpty() && !showControls && !showPauseCurtain,
            enter = fadeIn(tween(450)),
            exit = fadeOut(tween(550)),
            modifier = Modifier
                .align(Alignment.TopStart)
                .statusBarsPadding()
                .padding(start = 24.dp, top = 20.dp),
        ) {
            Row(
                modifier = Modifier.height(IntrinsicSize.Min),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .width(3.dp)
                        .fillMaxHeight()
                        .clip(CircleShape)
                        .background(Color.White),
                )
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    session.advisories.forEach { adv ->
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                text = adv.category,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                                color = Color.White,
                            )
                            Text(
                                text = "· ${adv.severity}",
                                style = MaterialTheme.typography.labelLarge,
                                color = Color.White.copy(alpha = 0.72f),
                            )
                        }
                    }
                }
            }
        }

        // Floating "Sync by ear" Compact Glass Overlay directly over live video (Screenshot 3)
        AnimatedVisibility(
            visible = syncByEarOpen && !controlsLocked,
            enter = fadeIn() + scaleIn(initialScale = 0.92f),
            exit = fadeOut() + scaleOut(targetScale = 0.92f),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(top = 18.dp),
        ) {
            var heardAtMs by remember(syncByEarOpen) { mutableStateOf<Long?>(null) }
            var sawAtMs by remember(syncByEarOpen) { mutableStateOf<Long?>(null) }

            LiquidGlassCard(
                backdrop = glassBackdrop,
                cornerRadius = 22.dp,
                frosted = true,
                modifier = Modifier.width(356.dp),
            ) {
                Column(
                    modifier = Modifier
                        .background(Color.Black.copy(alpha = 0.36f))
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text("Sync by ear", style = MaterialTheme.typography.titleMedium, color = Color.White, fontWeight = FontWeight.Bold)
                        LiquidGlassOrb(onClick = { syncByEarOpen = false }, backdrop = glassBackdrop, size = 30.dp) {
                            Icon(Icons.Rounded.Close, contentDescription = "Close", tint = Color.White, modifier = Modifier.size(15.dp))
                        }
                    }
                    Text(
                        text = "Tap when you hear a line and when its subtitle shows, in either order.",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.textMuted,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        LiquidGlassButton(
                            onClick = {
                                val now = SystemClock.elapsedRealtime()
                                val existingSaw = sawAtMs
                                if (existingSaw != null) {
                                    val deltaSec = (now - existingSaw) / 1000.0
                                    val updated = (subDelaySec + deltaSec).coerceIn(-60.0, 60.0)
                                    subDelaySec = updated
                                    heardAtMs = null
                                    sawAtMs = null
                                } else {
                                    heardAtMs = now
                                }
                            },
                            backdrop = glassBackdrop,
                            height = 42.dp,
                            primaryWhite = heardAtMs != null,
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(
                                Icons.Rounded.Hearing,
                                contentDescription = null,
                                tint = if (heardAtMs != null) Color.Black else Color.White,
                                modifier = Modifier.size(18.dp),
                            )
                            Text(
                                "Heard",
                                color = if (heardAtMs != null) Color.Black else Color.White,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                        LiquidGlassButton(
                            onClick = {
                                val now = SystemClock.elapsedRealtime()
                                val existingHeard = heardAtMs
                                if (existingHeard != null) {
                                    val deltaSec = (existingHeard - now) / 1000.0
                                    val updated = (subDelaySec + deltaSec).coerceIn(-60.0, 60.0)
                                    subDelaySec = updated
                                    heardAtMs = null
                                    sawAtMs = null
                                } else {
                                    sawAtMs = now
                                }
                            },
                            backdrop = glassBackdrop,
                            height = 42.dp,
                            primaryWhite = sawAtMs != null,
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(
                                Icons.Rounded.Visibility,
                                contentDescription = null,
                                tint = if (sawAtMs != null) Color.Black else Color.White,
                                modifier = Modifier.size(18.dp),
                            )
                            Text(
                                "Saw",
                                color = if (sawAtMs != null) Color.Black else Color.White,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                    val syncStatus = when {
                        heardAtMs != null -> "Waiting for Saw…"
                        sawAtMs != null -> "Waiting for Heard…"
                        abs(subDelaySec) < 0.005 -> "Now: In sync"
                        else -> String.format(Locale.US, "Now: %+.3fs", subDelaySec)
                    }
                    Text(syncStatus, style = MaterialTheme.typography.labelMedium, color = palette.textMuted)
                }
            }
        }

        // 5-Second Pause Detail Curtain ("You're watching" · Tap brings the
        // controls back WITHOUT resuming playback; see PauseCurtainTapPolicy
        // for the locked gate)
        AnimatedVisibility(
            visible = showPauseCurtain && !controlsLocked,
            enter = fadeIn(tween(280)),
            exit = fadeOut(tween(280)),
            modifier = Modifier.fillMaxSize(),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(playerScrim)
                    .background(Color.Black.copy(alpha = 0.18f))
                    .clickable(interactionSource = null, indication = null) {
                        when (PauseCurtainTapPolicy.decide(controlsLocked)) {
                            PauseCurtainTapPolicy.Action.SHOW_CONTROLS -> {
                                // Reveal the transport controls only; do NOT
                                // resume. The curtain is the idle-paused state,
                                // and tapping it must never start playback.
                                showPauseCurtain = false
                                showControls = true
                                controlsInteractionTick++
                            }
                            null -> Unit
                        }
                    },
            ) {
                PauseDetailInfoBlock(
                    session = session,
                    currentOption = currentOption,
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .navigationBarsPadding()
                        .padding(start = 34.dp, end = 120.dp, bottom = 32.dp),
                )
            }
        }

        // Sleep-timer expiry chip: playback already paused by the timer loop;
        // composed after the pause curtain so it stays visible on top of it.
        // Tap dismisses; resuming playback also clears it; times out after 8s.
        AnimatedVisibility(
            visible = showSleepEndedChip && !controlsLocked,
            enter = fadeIn() + scaleIn(initialScale = 0.92f),
            exit = fadeOut() + scaleOut(targetScale = 0.92f),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(top = 64.dp),
        ) {
            LiquidGlassCard(backdrop = glassBackdrop, cornerRadius = 100.dp, frosted = true) {
                Row(
                    modifier = Modifier
                        .clickable { showSleepEndedChip = false }
                        .padding(horizontal = 16.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(Icons.Rounded.Bedtime, contentDescription = null, tint = Color.White, modifier = Modifier.size(16.dp))
                    Text(
                        text = "Sleep timer ended",
                        style = MaterialTheme.typography.labelLarge,
                        color = Color.White,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }

        // Apple Liquid Glass Transport Controls Overlay. While locked it is
        // hidden entirely (the unlock blocker below takes its touches); a
        // player error still reappears as soon as the user unlocks.
        AnimatedVisibility(
            visible = (showControls || playerError != null) && !controlsLocked,
            enter = fadeIn(tween(280)),
            exit = fadeOut(tween(280)),
            modifier = Modifier.fillMaxSize(),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(playerScrim),
            ) {
                // Floating Glass Top Bar
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.TopCenter)
                        .statusBarsPadding()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    LiquidGlassOrb(onClick = onBack, backdrop = glassBackdrop, size = 42.dp) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back", tint = Color.White, modifier = Modifier.size(20.dp))
                    }

                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = session.item.title,
                            style = MaterialTheme.typography.titleMedium,
                            color = Color.White,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                            torrentStats?.let { st ->
                                SmallBadge(st.compactBadge(), Color(0xFF1F4D36), Color(0xFF6EE7B7))
                            }
                            Text(
                                text = session.episodeLabel ?: currentOption.label,
                                style = MaterialTheme.typography.labelSmall,
                                color = palette.textMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            // Wall-clock time while controls are visible
                            // (this whole top bar only composes then).
                            Text(
                                text = SeekbarTimePolicy.formatClockTime(wallClockMs),
                                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                color = Color.White.copy(alpha = 0.72f),
                                maxLines = 1,
                            )
                        }
                    }

                    // Portrait (!landscape): hide secondary orbs (engine cycle,
                    // Song ID, External Player) so PiP + Rotate are never clipped.
                    if (landscape) {
                    LiquidGlassOrb(
                        onClick = { cycleEngine(fromErrorOverlay = false) },
                        backdrop = glassBackdrop,
                        size = 40.dp,
                        active = activeEngine != ActiveEngine.EXO,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Memory,
                            contentDescription = when (activeEngine) {
                                ActiveEngine.MPV -> "libmpv active"
                                ActiveEngine.VLC -> "VLC active"
                                ActiveEngine.EXO -> "ExoPlayer active"
                            },
                            tint = Color.White,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    }

                    LiquidGlassOrb(
                        onClick = { showTrackPicker = true },
                        backdrop = glassBackdrop,
                        size = 40.dp,
                    ) {
                        Icon(Icons.Rounded.Subtitles, contentDescription = "Subtitles & Audio", tint = Color.White, modifier = Modifier.size(19.dp))
                    }

                    LiquidGlassOrb(
                        onClick = { showServerPicker = true },
                        backdrop = glassBackdrop,
                        size = 40.dp,
                    ) {
                        Icon(Icons.Rounded.Dns, contentDescription = "Servers", tint = Color.White, modifier = Modifier.size(19.dp))
                    }

                    if (landscape) {
                    LiquidGlassOrb(
                        onClick = {
                            if (!songIdBusy) {
                                controlsInteractionTick++
                                songIdBusy = true
                                songIdStatus = "Listening to scene audio…"
                                playerScope.launch {
                                    SongIdClient.identifyPlayingSong(
                                        context = context,
                                        mediaUrl = currentOption.url,
                                        headers = currentOption.headers,
                                        positionMs = positionMs,
                                        mediaTitle = session.item.title,
                                        auddApiToken = auddApiToken,
                                        onProgress = { msg -> songIdStatus = msg },
                                    ).onSuccess { song ->
                                        songIdBusy = false
                                        songIdStatus = null
                                        identifiedSong = song
                                    }.onFailure { err ->
                                        songIdBusy = false
                                        songIdStatus = err.message ?: "Song recognition failed"
                                    }
                                }
                            }
                        },
                        backdrop = glassBackdrop,
                        size = 40.dp,
                        active = songIdBusy || identifiedSong != null,
                    ) {
                        if (songIdBusy) {
                            CircularProgressIndicator(color = Color.White, strokeWidth = 2.dp, modifier = Modifier.size(16.dp))
                        } else {
                            Icon(Icons.Rounded.MusicNote, contentDescription = "Identify Song", tint = Color.White, modifier = Modifier.size(18.dp))
                        }
                    }
                    }

                    LiquidGlassOrb(
                        onClick = {
                            controlsInteractionTick++
                            onDockPip(positionMs)
                        },
                        backdrop = glassBackdrop,
                        size = 40.dp,
                    ) {
                        Icon(Icons.Rounded.PictureInPictureAlt, contentDescription = "Mini-Player PiP", tint = Color.White, modifier = Modifier.size(18.dp))
                    }

                    if (landscape) {
                    LiquidGlassOrb(
                        onClick = {
                            controlsInteractionTick++
                            // Forward the currently selected/preferred subtitle and
                            // IntroDB segments so external players keep context.
                            val preferredSub = activeExternalSub
                                ?: allSubtitles.firstOrNull {
                                    SubtitleLanguagePreference.matches(it.lang, preferredSubtitleLanguage)
                                }
                            val introSeg = session.introSkipData.intro
                            val outroSeg = session.introSkipData.outro
                            val playerSpecs = listOf(
                                ExternalPlayerIntents.vlcSpec(
                                    title = session.item.title,
                                    startMs = positionMs,
                                    subtitleUrl = preferredSub?.url,
                                    subtitleLanguage = preferredSub?.lang,
                                    introStartMs = introSeg?.startMs,
                                    introEndMs = introSeg?.endMs,
                                    outroStartMs = outroSeg?.startMs,
                                    outroEndMs = outroSeg?.endMs,
                                ),
                                ExternalPlayerIntents.mxSpec(
                                    title = session.item.title,
                                    startMs = positionMs,
                                    subtitleUrl = preferredSub?.url,
                                    subtitleLanguage = preferredSub?.lang,
                                    introStartMs = introSeg?.startMs,
                                    introEndMs = introSeg?.endMs,
                                    outroStartMs = outroSeg?.startMs,
                                    outroEndMs = outroSeg?.endMs,
                                ),
                                ExternalPlayerIntents.mxSpec(
                                    title = session.item.title,
                                    startMs = positionMs,
                                    subtitleUrl = preferredSub?.url,
                                    subtitleLanguage = preferredSub?.lang,
                                    introStartMs = introSeg?.startMs,
                                    introEndMs = introSeg?.endMs,
                                    outroStartMs = outroSeg?.startMs,
                                    outroEndMs = outroSeg?.endMs,
                                ).copy(packageName = ExternalPlayerIntents.MX_PRO_PACKAGE),
                                ExternalPlayerIntents.mpvSpec(
                                    title = session.item.title,
                                    startMs = positionMs,
                                    subtitleUrl = preferredSub?.url,
                                    subtitleLanguage = preferredSub?.lang,
                                    introStartMs = introSeg?.startMs,
                                    introEndMs = introSeg?.endMs,
                                    outroStartMs = outroSeg?.startMs,
                                    outroEndMs = outroSeg?.endMs,
                                ),
                            )
                            var launched = false
                            for (spec in playerSpecs) {
                                val pkg = spec.packageName ?: continue
                                val intent = Intent(Intent.ACTION_VIEW).apply {
                                    setDataAndType(Uri.parse(currentOption.url), "video/*")
                                    setPackage(pkg)
                                    spec.extras.forEach { (k, v) ->
                                        // VLC/MX expect "position" as a numeric extra; String extras are ignored.
                                        if (k == "position") putExtra(k, v.toLongOrNull() ?: 0L) else putExtra(k, v)
                                    }
                                    // MX/mpv take subtitles as Uri-array extras (the
                                    // string map can't express them; VLC already got
                                    // "subtitles_location" via spec extras above).
                                    if (pkg != ExternalPlayerIntents.VLC_PACKAGE && !spec.subtitleUrl.isNullOrBlank()) {
                                        val subUri = Uri.parse(spec.subtitleUrl)
                                        putExtra("subs", arrayOf(subUri))
                                        putExtra("subs.enable", arrayOf(subUri))
                                    }
                                }
                                if (runCatching { context.startActivity(intent) }.isSuccess) {
                                    launched = true
                                    break
                                }
                            }
                            if (!launched) {
                                val intent = Intent(Intent.ACTION_VIEW).apply {
                                    setDataAndType(Uri.parse(currentOption.url), "video/*")
                                }
                                runCatching { context.startActivity(Intent.createChooser(intent, "Open in player")) }
                            }
                        },
                        backdrop = glassBackdrop,
                        size = 40.dp,
                    ) {
                        Icon(Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = "External Player", tint = Color.White, modifier = Modifier.size(18.dp))
                    }
                    }

                    LiquidGlassOrb(
                        onClick = {
                            landscape = !landscape
                            controlsInteractionTick++
                        },
                        backdrop = glassBackdrop,
                        size = 40.dp,
                    ) {
                        Icon(Icons.Rounded.ScreenRotation, contentDescription = "Rotate", tint = Color.White, modifier = Modifier.size(18.dp))
                    }
                }

                // Center Error Card or Liquid Glass Transport Orbs
                if (playerError != null) {
                    LiquidGlassCard(
                        backdrop = glassBackdrop,
                        cornerRadius = 24.dp,
                        frosted = true,
                        modifier = Modifier
                            .align(Alignment.Center)
                            .padding(24.dp),
                    ) {
                        Column(
                            modifier = Modifier.padding(20.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Text(playerError.orEmpty(), style = MaterialTheme.typography.bodyMedium, color = Color(0xFFFF7A7A))
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                LiquidGlassButton(
                                    onClick = { cycleEngine(fromErrorOverlay = true) },
                                    backdrop = glassBackdrop,
                                    primaryWhite = true,
                                ) {
                                    Text(
                                        text = when (activeEngine) {
                                            ActiveEngine.EXO -> "Switch to libmpv"
                                            ActiveEngine.MPV -> "Switch to VLC"
                                            ActiveEngine.VLC -> "Retry ExoPlayer"
                                        },
                                        color = Color.Black,
                                        fontWeight = FontWeight.Bold,
                                    )
                                }
                                if (session.options.size > 1) {
                                    LiquidGlassButton(
                                        onClick = {
                                            val optionCount = session.options.size
                                            if (optionCount > 0) {
                                                playerError = null
                                                isBuffering = true
                                                showControls = true
                                                controlsInteractionTick++
                                                onSwitchOption((session.activeIndex + 1).coerceAtLeast(0) % optionCount)
                                            }
                                        },
                                        backdrop = glassBackdrop,
                                    ) {
                                        Text("Next Server", color = Color.White)
                                    }
                                }
                            }
                        }
                    }
                } else {
                    Row(
                        modifier = Modifier.align(Alignment.Center),
                        horizontalArrangement = Arrangement.spacedBy(26.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        LiquidGlassOrb(
                            onClick = {
                                // Same escalating ladder as the double-tap zones.
                                performEscalatingSkip(-1)
                            },
                            backdrop = glassBackdrop,
                            size = 54.dp,
                        ) {
                            Icon(Icons.Rounded.Replay10, contentDescription = "-10s", tint = Color.White, modifier = Modifier.size(28.dp))
                        }

                        LiquidGlassOrb(
                            onClick = {
                                // Resuming while muted: auto-enable subs first.
                                if (!playIntent) {
                                    maybeAutoEnableSubtitles(backSeekDeltaMs = 0L, mutedTrigger = true)
                                }
                                togglePlayPauseIntent()
                            },
                            backdrop = glassBackdrop,
                            size = 72.dp,
                            active = true,
                        ) {
                            Icon(
                                imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                contentDescription = "Play/Pause",
                                tint = Color.White,
                                modifier = Modifier.size(40.dp),
                            )
                        }

                        LiquidGlassOrb(
                            onClick = {
                                // Same escalating ladder as the double-tap zones;
                                // performEscalatingSkip clamps to the duration
                                // like the old fixed +10s orb did.
                                performEscalatingSkip(1)
                            },
                            backdrop = glassBackdrop,
                            size = 54.dp,
                        ) {
                            Icon(Icons.Rounded.Forward10, contentDescription = "+10s", tint = Color.White, modifier = Modifier.size(28.dp))
                        }
                    }
                }

                // Bare Clean Timeline + Icon-Only Liquid Glass Buttons (no bulky dock box!)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.BottomCenter)
                        .navigationBarsPadding()
                        .padding(horizontal = 18.dp, vertical = 10.dp),
                ) {
                    val safeDur = durationMs.coerceAtLeast(1L).toFloat()
                    val bufFraction = (bufferedMs.toFloat() / safeDur).coerceIn(0f, 1f)
                    val shownFraction = if (isScrubbing) scrubFraction else if (durationMs > 0L) (positionMs.toFloat() / safeDur).coerceIn(0f, 1f) else 0f
                    val shownPositionMs = if (isScrubbing && durationMs > 0L) (scrubFraction * durationMs).toLong() else positionMs
                    Box(modifier = Modifier.fillMaxWidth()) {
                        if (bufFraction > 0.01f) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.CenterStart)
                                    .fillMaxWidth(bufFraction)
                                    .height(3.dp)
                                    .clip(CircleShape)
                                    .background(Color.White.copy(alpha = 0.28f)),
                            )
                        }
                        Slider(
                            value = shownFraction,
                            onValueChange = { frac ->
                                // Unknown duration: the release seek below is a
                                // no-op, so never enter the scrubbing state
                                // (which freezes the displayed position while
                                // the engine keeps playing) for a futile drag.
                                if (SeekbarTimePolicy.canScrub(durationMs)) {
                                    isScrubbing = true
                                    scrubFraction = frac.coerceIn(0f, 1f)
                                }
                            },
                            onValueChangeFinished = {
                                if (SeekbarTimePolicy.canScrub(durationMs)) {
                                    val target = (scrubFraction * durationMs).toLong()
                                    positionMs = target
                                    lastExplicitSeekAtMs = SystemClock.elapsedRealtime()
                                    seekToFn(target)
                                }
                                isScrubbing = false
                            },
                            colors = SliderDefaults.colors(
                                thumbColor = Color.White,
                                activeTrackColor = Color.White,
                                inactiveTrackColor = Color.White.copy(alpha = 0.16f),
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(42.dp),
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        // Tap cycles elapsed -> remaining -> estimated finish
                        // (speed-aware ends-at uses the hold-to-speed boost
                        // while a press-and-hold is active).
                        Text(
                            text = SeekbarTimePolicy.label(
                                mode = seekbarTimeMode,
                                positionMs = shownPositionMs,
                                durationMs = durationMs,
                                speed = HoldSpeedPolicy.effectiveSpeed(holdSpeedActiveState.value, speed),
                                nowEpochMs = wallClockMs,
                            ),
                            style = FluxTextStyles.labelTimer,
                            color = Color.White.copy(alpha = 0.90f),
                            maxLines = 1,
                            modifier = Modifier
                                .semantics { contentDescription = "Time display. Tap to change time display." }
                                .clickable(interactionSource = null, indication = null) {
                                    if (!controlsLocked) {
                                        seekbarTimeMode = SeekbarTimePolicy.next(seekbarTimeMode)
                                        controlsInteractionTick++
                                    }
                                }
                                .padding(horizontal = 6.dp, vertical = 4.dp),
                        )
                        // Sleep-timer remaining-time indicator (tap reopens the picker).
                        if (sleepTimerMinutes > 0) {
                            Spacer(modifier = Modifier.width(4.dp))
                            Box(
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(Color.White.copy(alpha = 0.14f))
                                    .clickable {
                                        showSleepTimerPicker = true
                                        controlsInteractionTick++
                                    }
                                    .padding(horizontal = 10.dp, vertical = 5.dp),
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Icon(Icons.Rounded.Bedtime, contentDescription = null, tint = Color.White, modifier = Modifier.size(12.dp))
                                    Text(
                                        text = SleepTimerPolicy.formatRemainingLabel(
                                            SleepTimerPolicy.remainingMs(
                                                SleepTimerPolicy.durationMsForMinutes(sleepTimerMinutes),
                                                sleepTimerAccumMs,
                                            ),
                                        ),
                                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                        color = Color.White,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                    )
                                }
                            }
                        }
                        Spacer(modifier = Modifier.weight(1f))
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                            LiquidGlassOrb(
                                onClick = {
                                    setControlsLocked(true)
                                    controlsInteractionTick++
                                },
                                backdrop = glassBackdrop,
                                size = 36.dp,
                            ) {
                                Icon(Icons.Rounded.Lock, contentDescription = "Lock controls", tint = Color.White, modifier = Modifier.size(18.dp))
                            }
                            LiquidGlassOrb(
                                onClick = {
                                    showStreamInfo = true
                                    controlsInteractionTick++
                                },
                                backdrop = glassBackdrop,
                                size = 36.dp,
                                active = showStreamInfo,
                            ) {
                                Icon(Icons.Rounded.Info, contentDescription = "Stream info", tint = Color.White, modifier = Modifier.size(18.dp))
                            }
                            LiquidGlassOrb(
                                onClick = {
                                    showSleepTimerPicker = true
                                    controlsInteractionTick++
                                },
                                backdrop = glassBackdrop,
                                size = 36.dp,
                                active = sleepTimerMinutes > 0,
                            ) {
                                Icon(
                                    Icons.Rounded.Bedtime,
                                    contentDescription = if (sleepTimerMinutes > 0) {
                                        "Sleep timer, ${SleepTimerPolicy.formatRemainingLabel(SleepTimerPolicy.remainingMs(SleepTimerPolicy.durationMsForMinutes(sleepTimerMinutes), sleepTimerAccumMs))} left"
                                    } else {
                                        "Sleep timer"
                                    },
                                    tint = Color.White,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                            LiquidGlassOrb(
                                onClick = {
                                    speed = when (speed) {
                                        1.0f -> 1.25f
                                        1.25f -> 1.5f
                                        1.5f -> 2.0f
                                        else -> 1.0f
                                    }
                                    setSpeedFn(speed)
                                    controlsInteractionTick++
                                },
                                backdrop = glassBackdrop,
                                size = 36.dp,
                                active = speed != 1.0f,
                            ) {
                                Icon(Icons.Rounded.Speed, contentDescription = "Speed ${speed}x", tint = Color.White, modifier = Modifier.size(18.dp))
                            }
                            LiquidGlassOrb(
                                onClick = { showTrackPicker = true },
                                backdrop = glassBackdrop,
                                size = 36.dp,
                                active = tracks.isNotEmpty(),
                            ) {
                                Icon(Icons.Rounded.Subtitles, contentDescription = "Tracks", tint = Color.White, modifier = Modifier.size(18.dp))
                            }
                            LiquidGlassOrb(
                                onClick = { showChapters = true },
                                backdrop = glassBackdrop,
                                size = 36.dp,
                                active = chapters.isNotEmpty(),
                            ) {
                                Icon(Icons.Rounded.Menu, contentDescription = "Chapters", tint = Color.White, modifier = Modifier.size(18.dp))
                            }
                            LiquidGlassOrb(
                                onClick = {
                                    resizeMode = when (resizeMode) {
                                        AspectRatioFrameLayout.RESIZE_MODE_FIT -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                                        AspectRatioFrameLayout.RESIZE_MODE_ZOOM -> AspectRatioFrameLayout.RESIZE_MODE_FILL
                                        else -> AspectRatioFrameLayout.RESIZE_MODE_FIT
                                    }
                                    controlsInteractionTick++
                                },
                                backdrop = glassBackdrop,
                                size = 36.dp,
                                active = resizeMode != AspectRatioFrameLayout.RESIZE_MODE_FIT,
                            ) {
                                val aspectIcon = when (resizeMode) {
                                    AspectRatioFrameLayout.RESIZE_MODE_ZOOM -> Icons.Rounded.ZoomOutMap
                                    AspectRatioFrameLayout.RESIZE_MODE_FILL -> Icons.Rounded.CropFree
                                    else -> Icons.Rounded.FitScreen
                                }
                                Icon(aspectIcon, contentDescription = "Aspect Ratio", tint = Color.White, modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
            }
        }

        // Right-Drawer Liquid Glass Sources Switcher Menu (Screenshot 4)
        AnimatedVisibility(
            visible = showServerPicker,
            enter = playerOverlayEnter,
            exit = playerOverlayExit,
            modifier = Modifier.fillMaxSize(),
        ) {
            var selectedProviderFilter by remember(session.sourceFiles) { mutableStateOf("All") }
            val availableProviders = remember(session.sourceFiles) {
                listOf("All") + session.sourceFiles.map { it.sourceLabel.ifBlank { it.host } }
                    .filter { it.isNotBlank() }
                    .distinct()
            }
            val visibleFiles = remember(session.sourceFiles, selectedProviderFilter) {
                if (selectedProviderFilter == "All") session.sourceFiles
                else session.sourceFiles.filter { (it.sourceLabel.ifBlank { it.host }) == selectedProviderFilter }
            }
            val maxSeeds = remember(session.sourceFiles) { session.sourceFiles.mapNotNull { it.seeders }.maxOrNull() ?: 0 }

            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.45f)),
            ) {
                // Left video/details showcase area (tap to close)
                Box(
                    modifier = Modifier
                        .weight(0.42f)
                        .fillMaxHeight()
                        .clickable(interactionSource = null, indication = null) { showServerPicker = false },
                ) {
                    PauseDetailInfoBlock(
                        session = session,
                        currentOption = currentOption,
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .navigationBarsPadding()
                            .padding(start = 26.dp, end = 16.dp, bottom = 26.dp),
                    )
                }

                // Right floating Liquid Glass Sources drawer refracting live playing video
                LiquidGlassCard(
                    backdrop = glassBackdrop,
                    cornerRadius = 28.dp,
                    frosted = true,
                    modifier = Modifier
                        .weight(0.58f)
                        .fillMaxHeight()
                        .padding(top = 12.dp, bottom = 12.dp, end = 12.dp)
                        .clickable(enabled = false) {},
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 18.dp, vertical = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Sources", style = MaterialTheme.typography.headlineSmall, color = Color.White, fontWeight = FontWeight.Bold)
                                Text(
                                    text = session.episodeLabel ?: session.item.title,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = palette.textMuted,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            if (session.switchingSource) {
                                CircularProgressIndicator(color = Color.White, strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(8.dp))
                            }
                            Box(
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(Color.White.copy(alpha = 0.14f))
                                    .border(0.8.dp, Color.White.copy(alpha = 0.25f), CircleShape)
                                    .clickable { showServerPicker = false }
                                    .padding(horizontal = 16.dp, vertical = 7.dp),
                            ) {
                                Text("Close", style = MaterialTheme.typography.labelLarge, color = Color.White)
                            }
                        }

                        if (availableProviders.size > 1) {
                            LazyRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                item {
                                    LiquidGlassOrb(onClick = onRefreshSources, backdrop = glassBackdrop, size = 34.dp) {
                                        Icon(Icons.Rounded.Refresh, contentDescription = "Refresh Sources", tint = Color.White, modifier = Modifier.size(16.dp))
                                    }
                                }
                                items(availableProviders.withIndex().toList(), key = { "p_${it.index}_${it.value}" }) { (_, prov) ->
                                    val sel = selectedProviderFilter == prov
                                    Box(
                                        modifier = Modifier
                                            .clip(CircleShape)
                                            .background(if (sel) Color.White else Color.White.copy(alpha = 0.10f))
                                            .border(0.7.dp, Color.White.copy(alpha = if (sel) 0.9f else 0.22f), CircleShape)
                                            .clickable { selectedProviderFilter = prov }
                                            .padding(horizontal = 14.dp, vertical = 6.dp),
                                    ) {
                                        Text(
                                            text = prov,
                                            style = MaterialTheme.typography.labelLarge,
                                            color = if (sel) Color.Black else Color.White,
                                            fontWeight = if (sel) FontWeight.Bold else FontWeight.Medium,
                                        )
                                    }
                                }
                            }
                        }

                        LazyColumn(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            if (visibleFiles.isNotEmpty()) {
                                items(visibleFiles.withIndex().toList(), key = { "${it.index}_${it.value.sourceLabel}_${it.value.url}" }) { (_, file) ->
                                    val isCur = currentOption.url == file.directUrl || currentOption.label.contains(file.label.take(18))
                                    val isFast = maxSeeds >= 10 && file.seeders == maxSeeds
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(18.dp))
                                            .background(Color.White.copy(alpha = if (isCur) 0.18f else 0.08f))
                                            .border(
                                                width = if (isCur) 1.1.dp else 0.75.dp,
                                                color = Color.White.copy(alpha = if (isCur) 0.55f else 0.18f),
                                                shape = RoundedCornerShape(18.dp),
                                            )
                                            .clickable {
                                                resetStallWatchdog()
                                                onSwitchSourceFile(file, positionMs)
                                                showServerPicker = false
                                            }
                                            .padding(14.dp),
                                        verticalArrangement = Arrangement.spacedBy(5.dp),
                                    ) {
                                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            Text(
                                                text = file.label,
                                                style = MaterialTheme.typography.titleSmall,
                                                color = Color.White,
                                                fontWeight = FontWeight.Bold,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f),
                                            )
                                            if (isFast) {
                                                SmallBadge("⚡ Fastest", Color(0xFF473308), Color(0xFFFCD34D))
                                            }
                                        }
                                        Text(
                                            text = "Source: ${file.sourceLabel.ifBlank { file.host }}",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = palette.textMuted,
                                        )
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                            file.quality?.let { q -> SmallBadge(q, Color.White.copy(alpha = 0.14f), Color.White) }
                                            file.size?.let { sz -> SmallBadge("SIZE $sz", Color.White.copy(alpha = 0.14f), Color.White) }
                                            file.seeders?.let { s -> SmallBadge("${s}S / ${file.leechers ?: 0}L", Color(0xFF1F4D36), Color(0xFF6EE7B7)) }
                                        }
                                    }
                                }
                            } else {
                                items(session.options.indices.toList(), key = { it }) optionsItem@{ idx ->
                                    val opt = session.options.getOrNull(idx) ?: return@optionsItem
                                    val active = idx == session.activeIndex
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(14.dp))
                                            .background(Color.White.copy(alpha = if (active) 0.16f else 0.07f))
                                            .border(0.8.dp, Color.White.copy(alpha = if (active) 0.45f else 0.16f), RoundedCornerShape(14.dp))
                                            .clickable {
                                                resetStallWatchdog()
                                                onSwitchOption(idx)
                                                showServerPicker = false
                                            }
                                            .padding(14.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                    ) {
                                        Text(opt.label, style = MaterialTheme.typography.titleMedium, color = Color.White, modifier = Modifier.weight(1f))
                                        if (active) Icon(Icons.Rounded.Check, contentDescription = null, tint = Color(0xFF6EE7B7))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // 3-Column Subtitles & Audio Picker Menu (Screenshot 2)
        if (showStillWatching && !controlsLocked) {
            StillWatchingDialog(
                backdrop = glassBackdrop,
                onContinue = {
                    stillWatchingAccumMs = StillWatchingPolicy.accumulatedAfterPrompt()
                    stillWatchingPrompted = false
                    showStillWatching = false
                    // Resume only if still intended-paused: if playback was
                    // already resumed (e.g. the prompt's pause lost the race
                    // above), a toggle here would pause again under the user.
                    if (PlaybackIntentPolicy.shouldResumeAfterStillWatching(playIntent)) {
                        applyPausedIntent(false)
                    }
                },
                onStop = {
                    showStillWatching = false
                    stillWatchingAccumMs = 0L
                    stillWatchingPrompted = false
                    onBack()
                },
            )
        }

        AnimatedVisibility(
            visible = showStreamInfo && !controlsLocked,
            enter = playerOverlayEnter,
            exit = playerOverlayExit,
            modifier = Modifier.fillMaxSize(),
        ) {
            // Minimal stream info: engine, source host and duration always;
            // the Exo-selected video format and torrent stats only when the
            // data actually exists (loopback URL + live torrent stats flow).
            val streamInfoRows = buildList {
                add(
                    "Engine" to when (activeEngine) {
                        ActiveEngine.EXO -> "ExoPlayer"
                        ActiveEngine.MPV -> "libmpv"
                        ActiveEngine.VLC -> "libVLC"
                    },
                )
                add("Source" to StreamInfoPolicy.hostOf(currentOption.url).ifBlank { "—" })
                add("Duration" to if (durationMs > 0L) formatTime(durationMs) else "Unknown")
                if (activeEngine == ActiveEngine.EXO) {
                    StreamInfoPolicy.formatVideoSummary(selectedVideoFormat)?.let { summary ->
                        add("Video" to summary)
                    }
                }
                if (StreamInfoPolicy.isLoopbackUrl(currentOption.url)) {
                    torrentStats?.let { st ->
                        add("Torrent" to "${st.phase} · ${st.compactBadge()}")
                    }
                }
            }
            StreamInfoPanel(
                rows = streamInfoRows,
                backdrop = glassBackdrop,
                onDismiss = { showStreamInfo = false },
            )
        }

        AnimatedVisibility(
            visible = showChapters,
            enter = playerOverlayEnter,
            exit = playerOverlayExit,
            modifier = Modifier.fillMaxSize(),
        ) {
            ChaptersPanel(
                chapters = chapters,
                positionMs = positionMs,
                backdrop = glassBackdrop,
                onDismiss = { showChapters = false },
                onSeek = { target ->
                    // A malformed container can list a chapter starting past
                    // the known duration; seeking there would end playback
                    // instead of landing at the end. Clamp like the skip seek.
                    val chapterTarget = EscalatingSkipPolicy.clampedSeekTarget(target, 0L, durationMs)
                    positionMs = chapterTarget
                    lastExplicitSeekAtMs = SystemClock.elapsedRealtime()
                    seekToFn(chapterTarget)
                    showChapters = false
                    controlsInteractionTick++
                },
            )
        }

        AnimatedVisibility(
            visible = showSleepTimerPicker,
            enter = playerOverlayEnter,
            exit = playerOverlayExit,
            modifier = Modifier.fillMaxSize(),
        ) {
            SleepTimerSheet(
                backdrop = glassBackdrop,
                selectedMinutes = sleepTimerMinutes,
                remainingMs = SleepTimerPolicy.remainingMs(
                    SleepTimerPolicy.durationMsForMinutes(sleepTimerMinutes),
                    sleepTimerAccumMs,
                ),
                onPick = { minutes ->
                    sleepTimerMinutes = SleepTimerPolicy.normalizeMinutes(minutes)
                    sleepTimerAccumMs = SleepTimerPolicy.accumulatedAfterPick()
                    showSleepTimerPicker = false
                    showSleepEndedChip = false
                    controlsInteractionTick++
                },
                onDismiss = { showSleepTimerPicker = false },
            )
        }

        AnimatedVisibility(
            visible = showTrackPicker,
            enter = playerOverlayEnter,
            exit = playerOverlayExit,
            modifier = Modifier.fillMaxSize(),
        ) {
            var pickerTab by remember { mutableStateOf(0) } // 0 = Subtitles, 1 = Audio
            var defaultsSaved by remember { mutableStateOf(false) }
            val audioTracks = tracks.filter { it.isAudio }
            val containerSubs = tracks.filter { !it.isAudio }
            val mergedSubEntries = remember(containerSubs, allSubtitles) {
                val builtIn = containerSubs.map { trk ->
                    val rawLang = trk.langHint ?: "und"
                    PlayerSubOption(
                        id = "trk_${trk.id}",
                        langKey = languageDisplayName(rawLang),
                        title = trk.label,
                        source = trk.source,
                        selected = trk.selected,
                        track = trk,
                        external = null,
                    )
                }
                val external = allSubtitles.filter { ext ->
                    containerSubs.none { it.externalSub?.url == ext.url || (it.langHint != null && ext.lang.equals(it.langHint, true) && ext.source == "Built-in") }
                }.mapIndexed { i, ext ->
                    PlayerSubOption(
                        id = "ext_${i}_${ext.url}",
                        langKey = languageDisplayName(ext.lang),
                        title = "${languageDisplayName(ext.lang)} (${ext.source})",
                        source = ext.source,
                        selected = activeExternalSub?.url == ext.url && containerSubs.none { it.selected },
                        track = null,
                        external = ext,
                    )
                }
                builtIn + external
            }
            val langGroups = remember(mergedSubEntries) {
                mergedSubEntries.groupBy { it.langKey }
            }
            var selectedLangTouched by remember { mutableStateOf(false) }
            var selectedLang by remember {
                mutableStateOf(
                    mergedSubEntries.firstOrNull { it.selected }?.langKey
                        ?: langGroups.keys.firstOrNull()
                        ?: "None",
                )
            }
            LaunchedEffect(langGroups) {
                if (!selectedLangTouched) {
                    selectedLang = mergedSubEntries.firstOrNull { it.selected }?.langKey
                        ?: langGroups.keys.firstOrNull()
                        ?: "None"
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.45f))
                    .clickable { showTrackPicker = false },
                contentAlignment = Alignment.Center,
            ) {
                LiquidGlassCard(
                    backdrop = glassBackdrop,
                    cornerRadius = 26.dp,
                    frosted = true,
                    modifier = Modifier
                        .fillMaxWidth(0.90f)
                        .fillMaxHeight(0.84f)
                        .clickable(enabled = false) {},
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        // Top Header: Title + Subtitles/Audio Switcher + Close
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = if (pickerTab == 0) "Subtitles" else "Audio",
                                style = MaterialTheme.typography.headlineSmall,
                                color = Color.White,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.weight(1f),
                            )
                            Row(
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(Color.White.copy(alpha = 0.10f))
                                    .border(0.7.dp, Color.White.copy(alpha = 0.22f), CircleShape)
                                    .padding(3.dp),
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                listOf("Subtitles", "Audio").forEachIndexed { idx, tabTitle ->
                                    val activeTab = pickerTab == idx
                                    Box(
                                        modifier = Modifier
                                            .clip(CircleShape)
                                            .background(if (activeTab) Color.White else Color.Transparent)
                                            .clickable { pickerTab = idx }
                                            .padding(horizontal = 14.dp, vertical = 6.dp),
                                    ) {
                                        Text(
                                            text = tabTitle,
                                            style = MaterialTheme.typography.labelLarge,
                                            color = if (activeTab) Color.Black else Color.White,
                                            fontWeight = FontWeight.SemiBold,
                                        )
                                    }
                                }
                            }
                            Spacer(modifier = Modifier.width(10.dp))
                            LiquidGlassOrb(onClick = { showTrackPicker = false }, backdrop = glassBackdrop, size = 34.dp) {
                                Icon(Icons.Rounded.Close, contentDescription = "Close", tint = Color.White, modifier = Modifier.size(16.dp))
                            }
                        }

                        if (pickerTab == 0) {
                            // 3-Column Subtitles Layout matching Screenshot 2
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(1f),
                                horizontalArrangement = Arrangement.spacedBy(16.dp),
                            ) {
                                // Column 1: Languages
                                Column(
                                    modifier = Modifier
                                        .weight(0.26f)
                                        .fillMaxHeight(),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Text("Languages", style = MaterialTheme.typography.labelLarge, color = palette.textMuted)
                                    LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        item {
                                            val noneSel = selectedLang == "None"
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .clip(RoundedCornerShape(14.dp))
                                                    .background(if (noneSel) Color.White else Color.Transparent)
                                                    .clickable {
                                                        selectedLangTouched = true
                                                        selectedLang = "None"
                                                        activeExternalSub = null
                                                        // Persist subs-off so a fresh engine re-applies it.
                                                        subsOff = true
                                                        subPickedManuallyThisEpisode = true
                                                        preferredSubHint = null
                                                        selectTrackFn(null, false)
                                                    }
                                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                            ) {
                                                Text(
                                                    "None",
                                                    style = MaterialTheme.typography.titleSmall,
                                                    color = if (noneSel) Color.Black else Color.White,
                                                    fontWeight = if (noneSel) FontWeight.Bold else FontWeight.Medium,
                                                )
                                            }
                                        }
                                        items(langGroups.keys.toList(), key = { it }) { langName ->
                                            val count = langGroups[langName]?.size ?: 0
                                            val sel = selectedLang == langName
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .clip(RoundedCornerShape(14.dp))
                                                    .background(if (sel) Color.White else Color.Transparent)
                                                    .clickable {
                                                        selectedLangTouched = true
                                                        selectedLang = langName
                                                    }
                                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                            ) {
                                                Text(
                                                    text = langName,
                                                    style = MaterialTheme.typography.titleSmall,
                                                    color = if (sel) Color.Black else Color.White,
                                                    fontWeight = if (sel) FontWeight.Bold else FontWeight.Medium,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                    modifier = Modifier.weight(1f),
                                                )
                                                Box(
                                                    modifier = Modifier
                                                        .clip(CircleShape)
                                                        .background(if (sel) Color.Black.copy(alpha = 0.12f) else Color.White)
                                                        .padding(horizontal = 8.dp, vertical = 2.dp),
                                                ) {
                                                    Text(
                                                        text = count.toString(),
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = Color.Black,
                                                        fontWeight = FontWeight.Bold,
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }

                                // Column 2: Subtitles for Chosen Language
                                Column(
                                    modifier = Modifier
                                        .weight(0.44f)
                                        .fillMaxHeight(),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Text("Subtitles", style = MaterialTheme.typography.labelLarge, color = palette.textMuted)
                                    val subList = langGroups[selectedLang].orEmpty()
                                    if (subList.isEmpty()) {
                                        Text(
                                            text = if (selectedLang == "None") "Subtitles turned off" else "No subtitle tracks for $selectedLang",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = palette.textMuted,
                                            modifier = Modifier.padding(top = 12.dp),
                                        )
                                    } else {
                                        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                            items(subList.withIndex().toList(), key = { "${it.index}_${it.value.id}" }) { (_, opt) ->
                                                val sel = opt.selected
                                                Row(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .clip(RoundedCornerShape(16.dp))
                                                        .background(if (sel) Color.White else Color.White.copy(alpha = 0.08f))
                                                        .border(
                                                            width = 0.8.dp,
                                                            color = Color.White.copy(alpha = if (sel) 0.9f else 0.16f),
                                                            shape = RoundedCornerShape(16.dp),
                                                        )
                                                        .clickable {
                                                            val pickedTrack = opt.track
                                                            val pickedExternal = opt.external
                                                            if (pickedTrack != null && tracks.any { it.id == pickedTrack.id && it.isAudio == pickedTrack.isAudio }) {
                                                                activeExternalSub = null
                                                                // Persist the built-in choice (id/label/lang) so a
                                                                // fresh engine auto-selects the matching track.
                                                                preferredSubHint = PreferredSubtitleHint(
                                                                    trackId = pickedTrack.id,
                                                                    label = pickedTrack.label,
                                                                    langHint = pickedTrack.langHint,
                                                                )
                                                                subsOff = false
                                                                subPickedManuallyThisEpisode = true
                                                                selectTrackFn(pickedTrack, false)
                                                            } else if (pickedExternal != null && allSubtitles.any { it.url == pickedExternal.url }) {
                                                                activeExternalSub = pickedExternal
                                                                // External subs are carried by activeExternalSub
                                                                // (re-applied per engine); clear the built-in hint.
                                                                preferredSubHint = null
                                                                subsOff = false
                                                                subPickedManuallyThisEpisode = true
                                                                selectExternalSubFn(pickedExternal)
                                                            }
                                                            showTrackPicker = false
                                                        }
                                                        .padding(horizontal = 14.dp, vertical = 11.dp),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.SpaceBetween,
                                                ) {
                                                    Column(
                                                        modifier = Modifier.weight(1f),
                                                        verticalArrangement = Arrangement.spacedBy(4.dp),
                                                    ) {
                                                        Box(
                                                            modifier = Modifier
                                                                .clip(CircleShape)
                                                                .background(if (sel) Color.Black.copy(alpha = 0.10f) else Color.White.copy(alpha = 0.14f))
                                                                .padding(horizontal = 8.dp, vertical = 2.dp),
                                                        ) {
                                                            Text(
                                                                text = opt.source,
                                                                style = MaterialTheme.typography.labelSmall,
                                                                color = if (sel) Color.Black else Color.White,
                                                                fontWeight = FontWeight.SemiBold,
                                                            )
                                                        }
                                                        Text(
                                                            text = opt.title,
                                                            style = MaterialTheme.typography.bodyMedium,
                                                            color = if (sel) Color.Black else Color.White,
                                                            fontWeight = FontWeight.Medium,
                                                            maxLines = 2,
                                                            overflow = TextOverflow.Ellipsis,
                                                        )
                                                    }
                                                    if (sel) {
                                                        Icon(Icons.Rounded.Check, contentDescription = null, tint = Color.Black, modifier = Modifier.size(18.dp))
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }

                                // Column 3: Classic -/+ Delay + Reset + Sync by ear + Font Summary.
                                // Scrollable so the AI sync row below Sync by ear stays
                                // reachable on short screens (it was below the fold).
                                Column(
                                    modifier = Modifier
                                        .weight(0.30f)
                                        .fillMaxHeight()
                                        .verticalScroll(rememberScrollState()),
                                    verticalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Text("Style", style = MaterialTheme.typography.labelLarge, color = palette.textMuted)
                                    Text("Subtitle Delay", style = MaterialTheme.typography.titleSmall, color = Color.White, fontWeight = FontWeight.SemiBold)

                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        DelayStepButton("-") {
                                            val updated = (subDelaySec - 0.25).coerceIn(-60.0, 60.0)
                                            subDelaySec = updated
                                            controlsInteractionTick++
                                        }
                                        Box(
                                            modifier = Modifier
                                                .weight(1f)
                                                .clip(RoundedCornerShape(12.dp))
                                                .background(Color.White.copy(alpha = 0.10f))
                                                .border(0.7.dp, Color.White.copy(alpha = 0.18f), RoundedCornerShape(12.dp))
                                                .padding(vertical = 8.dp),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Text(
                                                text = String.format(Locale.US, "%+.3fs", subDelaySec),
                                                style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                                                color = Color.White,
                                            )
                                        }
                                        DelayStepButton("+") {
                                            val updated = (subDelaySec + 0.25).coerceIn(-60.0, 60.0)
                                            subDelaySec = updated
                                            controlsInteractionTick++
                                        }
                                    }

                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(12.dp))
                                            .background(Color.White.copy(alpha = 0.10f))
                                            .border(0.7.dp, Color.White.copy(alpha = 0.18f), RoundedCornerShape(12.dp))
                                            .clickable {
                                                subDelaySec = 0.0
                                                controlsInteractionTick++
                                            }
                                            .padding(horizontal = 16.dp, vertical = 8.dp),
                                    ) {
                                        Text("Reset", style = MaterialTheme.typography.labelLarge, color = Color.White, fontWeight = FontWeight.SemiBold)
                                    }

                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(14.dp))
                                            .background(Color.White.copy(alpha = 0.12f))
                                            .border(0.85.dp, Color.White.copy(alpha = 0.28f), RoundedCornerShape(14.dp))
                                            .clickable {
                                                showTrackPicker = false
                                                syncByEarOpen = true
                                            }
                                            .padding(horizontal = 12.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        Icon(Icons.Rounded.Hearing, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                                        Text("Sync by ear", style = MaterialTheme.typography.labelLarge, color = Color.White, fontWeight = FontWeight.SemiBold)
                                    }

                                    // Multi-Chunk Binary VAD Auto Subtitle Sync
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(14.dp))
                                            .background(Color.White.copy(alpha = if (vadSyncBusy) 0.22f else 0.14f))
                                            .border(0.85.dp, Color.White.copy(alpha = 0.34f), RoundedCornerShape(14.dp))
                                            .clickable(enabled = !vadSyncBusy) {
                                                onAiSubtitleHintSeen()
                                                val candidates = AiSyncSubtitlePolicy.orderedCandidates(
                                                    activeExternal = activeExternalSub,
                                                    all = allSubtitles,
                                                    preferredLanguage = preferredSubtitleLanguage,
                                                )
                                                if (candidates.isEmpty()) {
                                                    vadSyncMessage = "Select an online subtitle track first for Auto-Sync."
                                                    return@clickable
                                                }
                                                vadSyncBusy = true
                                                vadSyncMessage = "Starting multi-chunk VAD sync…"
                                                val syncSourceUrl = currentOption.url
                                                playerScope.launch {
                                                    // Layered download (raw bytes via the player
                                                    // client first — zip-aware, charset-aware —
                                                    // then the Http.request text path): subtitle
                                                    // files arrive as attachments/octet-stream or
                                                    // ZIP packs, which simpler text fetches
                                                    // discard or garble. Candidates are tried in
                                                    // order until one yields real subtitle text
                                                    // (a dead first URL must not sink the sync),
                                                    // and the last failure reason is surfaced.
                                                    fun looksLikeSubtitles(body: String): Boolean {
                                                        val t = body.trimStart().removePrefix("\uFEFF")
                                                        return t.startsWith("WEBVTT") ||
                                                            body.contains("-->") ||
                                                            body.contains("Dialogue:") ||
                                                            t.contains("<tt xmlns") ||
                                                            (t.startsWith("<?xml") && body.contains("</tt>"))
                                                    }
                                                    var chosenSub = candidates.first()
                                                    var subBody = ""
                                                    var fallbackBody = ""
                                                    var fallbackSub: com.dwip.flux.data.SubtitleTrack? = null
                                                    var lastSubError: String? = null
                                                    val subReferer = currentOption.headers.entries
                                                        .firstOrNull { it.key.equals("Referer", true) }?.value
                                                    for (candidate in candidates) {
                                                        val (body, err) =
                                                            AutoSubSyncEngine.downloadSubtitleTextDiag(
                                                                url = candidate.url,
                                                                referer = subReferer,
                                                            )
                                                        if (!err.isNullOrBlank()) lastSubError = err
                                                        if (!body.isNullOrBlank() && looksLikeSubtitles(body)) {
                                                            chosenSub = candidate
                                                            subBody = body
                                                            break
                                                        }
                                                        // Keep the first non-blank body as a
                                                        // last resort: the cue parser accepts
                                                        // formats the shape gate does not (e.g.
                                                        // MicroDVD), so a mismatch must not
                                                        // discard a usable download.
                                                        if (fallbackBody.isBlank() && !body.isNullOrBlank()) {
                                                            fallbackBody = body
                                                            fallbackSub = candidate
                                                        }
                                                    }
                                                    if (subBody.isBlank() && fallbackBody.isNotBlank()) {
                                                        subBody = fallbackBody
                                                        fallbackSub?.let { chosenSub = it }
                                                    }
                                                    if (subBody.isBlank()) {
                                                        vadSyncBusy = false
                                                        vadSyncMessage = "Could not download subtitle text for AI sync" +
                                                            (lastSubError?.let { " ($it)" } ?: "") +
                                                            ". Try another subtitle track."
                                                        return@launch
                                                    }
                                                    val res = AutoSubSyncEngine.autoSyncFromMedia(
                                                        context = context,
                                                        mediaUrl = currentOption.url,
                                                        headers = currentOption.headers,
                                                        subtitleText = subBody,
                                                        durationHintMs = durationMs.takeIf { it > 0L } ?: 2_400_000L,
                                                        audioHint = preferredAudioHint,
                                                        isHlsHint = currentOption.isHls,
                                                        onProgress = { msg -> vadSyncMessage = msg },
                                                    )
                                                    // The stream may have been switched while the
                                                    // (multi-second) analysis ran: never apply a
                                                    // result computed for the previous source.
                                                    if (!AiSyncCompletionPolicy.shouldApply(syncSourceUrl, latestCurrentOption.url)) {
                                                        vadSyncBusy = false
                                                        vadSyncMessage = "Source changed — sync not applied."
                                                        return@launch
                                                    }
                                                    vadSyncBusy = false
                                                    res.onSuccess { sync ->
                                                        // Always apply by rewriting cue timings into a cached file and
                                                        // selecting that track. The old offset-only path set
                                                        // subDelaySec, which forced an MPV engine flip, recreated
                                                        // playback and often landed on a different stream.
                                                        val safeRatio = sync.speedRatio.takeIf { it.isFinite() && it > 0.0 } ?: 1.0
                                                        val safeOffset = sync.offsetSec.takeIf { it.isFinite() }
                                                            ?.coerceIn(-60.0, 60.0) ?: 0.0
                                                     // Reject obviously spurious results: a huge offset with
                                                     // weak confidence is almost always a music/intro
                                                     // false positive and would shift subs by minutes.
                                                     if (!AiSyncApplyPolicy.shouldApplyOffset(safeOffset, sync.confidence)) {
                                                         vadSyncBusy = false
                                                         vadSyncMessage = "Sync result looked unreliable (${String.format(java.util.Locale.US, "%+.1fs", safeOffset)}, conf ${sync.confidence}) - original track kept."
                                                         return@onSuccess
                                                     }
                                                        val rewritten = AutoSubSyncEngine.rewriteSrtWithTransform(
                                                            rawSrt = subBody,
                                                            offsetSec = safeOffset,
                                                            speedRatio = safeRatio,
                                                        )
                                                        // Stable name per source+track: repeated syncs overwrite
                                                        // instead of leaving a file per run in cacheDir.
                                                        // Timestamp in the name so re-syncs get a fresh URL and
                                                        // force the player to reload the (changed) subtitle file
                                                        // instead of serving a stale cached copy.
                                                        val fileTag = "${currentOption.url.hashCode()}_${chosenSub.url.hashCode()}_${System.currentTimeMillis()}"
                                                        val tmpFile = File(
                                                            context.cacheDir,
                                                            "vad_synced_$fileTag." +
                                                                AutoSubSyncEngine.subtitleFileExtension(subBody),
                                                        )
                                                        val writeOk = runCatching {
                                                            withContext(Dispatchers.IO) { tmpFile.writeText(rewritten) }
                                                        }.isSuccess && tmpFile.exists() && tmpFile.length() > 0L
                                                        if (!writeOk) {
                                                            vadSyncMessage = "Could not save synced subtitles — original track kept."
                                                            return@onSuccess
                                                        }
                                                        val syncedTrack = chosenSub.copy(
                                                            url = "file://${tmpFile.absolutePath}",
                                                            source = "${chosenSub.source} · VAD Synced",
                                                        )
                                                        subDelaySec = 0.0
                                                        activeExternalSub = syncedTrack
                                                        selectExternalSubFn(syncedTrack)
                                                        vadSyncMessage = sync.message
                                                    }.onFailure { err ->
                                                        vadSyncMessage = err.message ?: "VAD sync failed; use Sync by ear."
                                                    }
                                                }
                                            }
                                            .padding(horizontal = 12.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        if (vadSyncBusy) {
                                            CircularProgressIndicator(color = Color.White, strokeWidth = 2.dp, modifier = Modifier.size(16.dp))
                                        } else {
                                            Icon(Icons.Rounded.AutoFixHigh, contentDescription = null, tint = Color(0xFF7CE7FF), modifier = Modifier.size(18.dp))
                                        }
                                        Column(
                                            modifier = Modifier.weight(1f),
                                            verticalArrangement = Arrangement.spacedBy(1.dp),
                                        ) {
                                            Text(
                                                text = if (vadSyncBusy) "AI Syncing…" else "AI Auto-Sync",
                                                style = MaterialTheme.typography.labelLarge,
                                                color = Color.White,
                                                fontWeight = FontWeight.Bold,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                            if (!vadSyncBusy) {
                                                Text(
                                                    text = "20s speech analysis",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = palette.textMuted,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                            }
                                        }
                                    }

                                    // Small first-time hint for the AI row above; gone
                                    // for good once tapped or once AI sync is used.
                                    if (!aiSubtitleHintSeen && !aiHintDismissed) {
                                        Text(
                                            text = "New: AI analyzes 20s of audio and syncs subtitles automatically.",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = Color(0xFF7CE7FF),
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier
                                                .clickable {
                                                    aiHintDismissed = true
                                                    onAiSubtitleHintSeen()
                                                }
                                                .padding(vertical = 2.dp),
                                        )
                                    }

                                    // Subtitle delay is saved but only libmpv renders it.
                                    // Offer the switch explicitly — no automatic engine /
                                    // stream change behind the user's back.
                                    if (SubtitleDelayEnginePolicy.requiresMpv(subDelaySec) &&
                                        activeEngine != ActiveEngine.MPV
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clip(RoundedCornerShape(12.dp))
                                                .background(Color(0xFF7CE7FF).copy(alpha = 0.16f))
                                                .border(0.8.dp, Color(0xFF7CE7FF).copy(alpha = 0.4f), RoundedCornerShape(12.dp))
                                                .clickable {
                                                    activeEngine = ActiveEngine.MPV
                                                    showControls = true
                                                    controlsInteractionTick++
                                                }
                                                .padding(horizontal = 12.dp, vertical = 8.dp),
                                        ) {
                                            Text(
                                                text = "Delay ${String.format(Locale.US, "%+.2f", subDelaySec)}s saved · tap to use libmpv",
                                                color = Color(0xFF7CE7FF),
                                                style = MaterialTheme.typography.labelMedium,
                                            )
                                        }
                                    }

                                    // AI-sync status as a small pill button at the bottom
                                    // of the sync buttons (same chip language as
                                    // Reset); tap it to dismiss.
                                    vadSyncMessage?.let { msg ->
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clip(RoundedCornerShape(12.dp))
                                                .background(Color.White.copy(alpha = 0.10f))
                                                .border(0.7.dp, Color.White.copy(alpha = 0.22f), RoundedCornerShape(12.dp))
                                                .clickable { vadSyncMessage = null }
                                                .padding(horizontal = 12.dp, vertical = 8.dp),
                                        ) {
                                            Text(
                                                text = msg,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = Color(0xFF6EE7B7),
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                    }

                                    Spacer(modifier = Modifier.weight(1f))
                                    Text(
                                        text = "Font: ${subtitleStyle.fontSizeSp.toInt()}sp · ${subtitleStyle.edgeStyle.label}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = palette.textMuted,
                                    )
                                }
                            }
                        } else {
                            // Audio Track list tab + audio delay / night mode controls
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Text("Audio Delay", style = MaterialTheme.typography.titleSmall, color = Color.White, fontWeight = FontWeight.SemiBold)
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    DelayStepButton("-") {
                                        val updated = playerAudioConfig.copy(
                                            delayMs = (playerAudioConfig.delayMs - 100).coerceIn(-2000, 2000)
                                        )
                                        onPlayerAudioConfigChange(updated)
                                        controlsInteractionTick++
                                    }
                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .clip(RoundedCornerShape(12.dp))
                                            .background(Color.White.copy(alpha = 0.10f))
                                            .border(0.7.dp, Color.White.copy(alpha = 0.18f), RoundedCornerShape(12.dp))
                                            .padding(vertical = 8.dp),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text(
                                            text = String.format(Locale.US, "%+dms", playerAudioConfig.clampedDelayMs()),
                                            style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                                            color = Color.White,
                                        )
                                    }
                                    DelayStepButton("+") {
                                        val updated = playerAudioConfig.copy(
                                            delayMs = (playerAudioConfig.delayMs + 100).coerceIn(-2000, 2000)
                                        )
                                        onPlayerAudioConfigChange(updated)
                                        controlsInteractionTick++
                                    }
                                }
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(Color.White.copy(alpha = if (playerAudioConfig.nightMode) 0.22f else 0.12f))
                                        .border(0.85.dp, Color.White.copy(alpha = 0.28f), RoundedCornerShape(14.dp))
                                        .clickable {
                                            val updated = playerAudioConfig.copy(nightMode = !playerAudioConfig.nightMode)
                                            onPlayerAudioConfigChange(updated)
                                            if (activeEngine != ActiveEngine.MPV && updated.nightMode) {
                                                activeEngine = ActiveEngine.MPV
                                            }
                                            controlsInteractionTick++
                                        }
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Icon(Icons.Rounded.Hearing, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                                    Text("Night mode audio", style = MaterialTheme.typography.labelLarge, color = Color.White, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                                    Text(
                                        text = if (playerAudioConfig.nightMode) "On" else "Off",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = if (playerAudioConfig.nightMode) Color(0xFF6EE7B7) else palette.textMuted,
                                    )
                                }
                                LazyColumn(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    if (audioTracks.isEmpty()) {
                                        item {
                                            Text("Only 1 default audio stream available.", style = MaterialTheme.typography.bodyMedium, color = palette.textMuted)
                                        }
                                    } else {
                                        items(audioTracks.withIndex().toList(), key = { "a_${it.index}_${it.value.id}" }) { (_, trk) ->
                                            TrackRowItem(
                                                label = if (trk.supported) trk.label else "${trk.label} · Auto libmpv",
                                                selected = trk.selected,
                                                onClick = {
                                                    if (tracks.any { it.id == trk.id && it.isAudio == trk.isAudio }) {
                                                        // Record like the subtitle hint: libmpv applies
                                                        // preferredAudioHint on load, so the audio choice
                                                        // survives an engine switch (previously only the
                                                        // ExoPlayer unsupported-codec path recorded it).
                                                        preferredAudioHint = trk.langHint ?: trk.label
                                                        selectTrackFn(trk, true)
                                                    }
                                                    showTrackPicker = false
                                                },
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        // "Set as default for all" (Kodi OSD): persist the
                        // currently selected audio/subtitle languages and
                        // both delays as the defaults applied at load (see
                        // PlayerDefaults precedence). Persistence is owned
                        // by the integrator via onSetPlayerDefaults; when
                        // subtitles are off, no subtitle default is saved so
                        // future episodes are not forced into subs.
                        val defaultAudioHintForSave = audioTracks.firstOrNull { it.selected }
                            ?.let { it.langHint ?: it.label }
                            ?: preferredAudioHint
                            ?: playerDefaults?.audioLangHint
                        val defaultSubHintForSave: String? = when {
                            subsOff -> null
                            activeExternalSub != null -> activeExternalSub?.lang
                            containerSubs.firstOrNull { it.selected } != null ->
                                containerSubs.first { it.selected }.langHint
                                    ?: containerSubs.first { it.selected }.label
                            preferredSubHint != null ->
                                preferredSubHint?.langHint ?: preferredSubHint?.label
                            else -> playerDefaults?.subLangHint
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(Color.White.copy(alpha = if (defaultsSaved) 0.20f else 0.12f))
                                .border(0.85.dp, Color.White.copy(alpha = 0.28f), RoundedCornerShape(14.dp))
                                .clickable {
                                    onSetPlayerDefaults(
                                        defaultAudioHintForSave,
                                        defaultSubHintForSave,
                                        PlayerDefaultsPolicy.clampedSubDelaySec(subDelaySec),
                                        playerAudioConfig.clampedDelayMs(),
                                    )
                                    defaultsSaved = true
                                    controlsInteractionTick++
                                }
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                if (defaultsSaved) Icons.Rounded.Check else Icons.Rounded.Star,
                                contentDescription = null,
                                tint = if (defaultsSaved) Color(0xFF6EE7B7) else Color.White,
                                modifier = Modifier.size(18.dp),
                            )
                            Text(
                                text = "Set as default for all",
                                style = MaterialTheme.typography.labelLarge,
                                color = Color.White,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.weight(1f),
                            )
                            if (defaultsSaved) {
                                Text(
                                    text = "Saved",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = Color(0xFF6EE7B7),
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                        }
                    }
                }
            }
        }

        // Locked double-tap-to-unlock layer, composed last so it sits above
        // every control/picker. It absorbs all touches (buttons, gestures and
        // the pause curtain underneath stay inert); a double-tap (blocker or
        // chip, timed locally via tryUnlockOnDoubleTap) unlocks. The chip
        // is the only visible affordance while locked.
        if (controlsLocked) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clickable(interactionSource = null, indication = null) {
                        tryUnlockOnDoubleTap()
                    },
            ) {
                LiquidGlassCard(
                    backdrop = glassBackdrop,
                    cornerRadius = 100.dp,
                    frosted = true,
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .statusBarsPadding()
                        .padding(top = 18.dp)
                        .clickable(interactionSource = null, indication = null) {
                            tryUnlockOnDoubleTap()
                        },
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(Icons.Rounded.Lock, contentDescription = "Locked", tint = Color.White, modifier = Modifier.size(16.dp))
                        // Non-interactive label (no handler on the text itself;
                        // double-tap is handled by the chip/blocker above).
                        Text(
                            text = if (playerError != null) {
                                "Playback failed — double-tap chip to unlock"
                            } else {
                                "Locked · double-tap to unlock"
                            },
                            style = MaterialTheme.typography.labelLarge,
                            color = Color.White,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }
        }
    }
}
