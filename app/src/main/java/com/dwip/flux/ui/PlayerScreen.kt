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
    onAmbientLightChange: ((Boolean) -> Unit)? = null,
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
    val vadSyncBusyState = remember(currentOption.url) { mutableStateOf(false) }
    var vadSyncBusy by vadSyncBusyState
    val vadSyncMessageState = remember(currentOption.url) { mutableStateOf<String?>(null) }
    var vadSyncMessage by vadSyncMessageState
    val aiHintDismissedState = remember { mutableStateOf(false) }
    var aiHintDismissed by aiHintDismissedState
    val songIdBusyState = remember(currentOption.url) { mutableStateOf(false) }
    var songIdBusy by songIdBusyState
    val songIdStatusState = remember(currentOption.url) { mutableStateOf<String?>(null) }
    var songIdStatus by songIdStatusState
    val identifiedSongState = remember(currentOption.url) { mutableStateOf<IdentifiedSong?>(null) }
    var identifiedSong by identifiedSongState

    val initialEngine = remember(session.engineMode, currentOption.url) {
        when (session.engineMode) {
            PlaybackEngineMode.LIBMPV -> ActiveEngine.MPV
            PlaybackEngineMode.VLC -> ActiveEngine.VLC
            PlaybackEngineMode.EXOPLAYER -> ActiveEngine.EXO
            PlaybackEngineMode.AUTO -> if (currentOption.prefersMpv) ActiveEngine.MPV else ActiveEngine.EXO
        }
    }

    val activeEngineState = remember(currentOption.url, session.activeIndex, session.engineMode) {
        mutableStateOf(initialEngine)
    }
    var activeEngine by activeEngineState
    val showControlsState = remember(session.item.id, session.episodeLabel) { mutableStateOf(true) }
    var showControls by showControlsState
    val controlsInteractionTickState = remember { mutableIntStateOf(0) }
    var controlsInteractionTick by controlsInteractionTickState
    val showServerPickerState = remember { mutableStateOf(false) }
    var showServerPicker by showServerPickerState
    val showTrackPickerState = remember { mutableStateOf(false) }
    var showTrackPicker by showTrackPickerState
    val showChaptersState = remember { mutableStateOf(false) }
    var showChapters by showChaptersState
    val showStreamInfoState = remember { mutableStateOf(false) }
    var showStreamInfo by showStreamInfoState
    val showSleepTimerPickerState = remember { mutableStateOf(false) }
    var showSleepTimerPicker by showSleepTimerPickerState
    val syncByEarOpenState = remember { mutableStateOf(false) }
    var syncByEarOpen by syncByEarOpenState
    // Player lock (Nuvio-style): while true, the transport overlay is hidden,
    // a tap-anywhere blocker (near the end of the root Box) absorbs touches,
    // and every gesture handler below checks this flag first. The small
    // "Locked · double-tap to unlock" chip rendered with that blocker is the
    // only visible affordance besides double-tapping anywhere.
    val controlsLockedState = remember { mutableStateOf(false) }
    var controlsLocked by controlsLockedState
    // Double-tap-to-unlock timing (local only): timestamp of the first tap
    // on the lock blocker/chip; a second tap within 500ms unlocks.
    var lastLockTapAtMs by remember { mutableLongStateOf(0L) }
    // Seekbar time label mode (tap the time text to cycle) and the ticking
    // wall clock shown in the top bar while controls are visible.
    val seekbarTimeModeState = remember { mutableStateOf(SeekbarTimeMode.ELAPSED) }
    var seekbarTimeMode by seekbarTimeModeState
    val wallClockMsState = remember { mutableLongStateOf(System.currentTimeMillis()) }
    var wallClockMs by wallClockMsState
    // Press-and-hold speed state held in explicit state objects so the
    // long-lived gesture detectors (pointerInput(Unit)) always see the
    // current value instead of a stale captured Boolean.
    val holdSpeedActiveState = remember { mutableStateOf(false) }
    // Exo-only selected video format for the stream-info panel; keyed so an
    // engine/source switch clears the previous engine's stale values.
    val selectedVideoFormatState = remember(currentOption.url, activeEngine) {
        mutableStateOf<SelectedVideoFormat?>(null)
    }
    var selectedVideoFormat by selectedVideoFormatState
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
    val isBufferingState = remember(currentOption.url, activeEngine) { mutableStateOf(true) }
    var isBuffering by isBufferingState
    val isPlayingState = remember { mutableStateOf(false) }
    var isPlaying by isPlayingState
    // Intended playback across engine/source switches; defaults to autoplay
    // (isPlaying starts false, so it cannot serve as the initial intent).
    val playIntentState = remember { mutableStateOf(true) }
    var playIntent by playIntentState
    // Elapsed-realtime time of the last intent change; engine reports that
    // disagree with the intent inside the confirm window are stale polls
    // of the pre-change state and must not revert it (see
    // PlaybackIntentPolicy.reconciledIntent).
    val playIntentChangedAtMsState = remember { mutableLongStateOf(0L) }
    var playIntentChangedAtMs by playIntentChangedAtMsState
    val playerErrorState = remember(currentOption.url) { mutableStateOf<String?>(null) }
    var playerError by playerErrorState
    val positionMsState = remember(session.item.id, session.episodeLabel) { mutableLongStateOf(session.resumePositionMs) }
    var positionMs by positionMsState
    val bufferedMsState = remember { mutableLongStateOf(0L) }
    var bufferedMs by bufferedMsState
    val durationMsState = remember { mutableLongStateOf(0L) }
    var durationMs by durationMsState
    val isScrubbingState = remember(currentOption.url) { mutableStateOf(false) }
    var isScrubbing by isScrubbingState
    val scrubFractionState = remember(currentOption.url) { mutableFloatStateOf(0f) }
    var scrubFraction by scrubFractionState
    // Timestamp of the last user-initiated seek (skip orbs, seekbar, chapter,
    // segment). The resume guard below lets a genuine seek to the start win
    // over the anti-restart hold for a short grace window.
    val lastExplicitSeekAtMsState = remember { mutableLongStateOf(0L) }
    var lastExplicitSeekAtMs by lastExplicitSeekAtMsState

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
    val preferredAudioHintState = remember(session.item.id, session.episodeLabel) {
        mutableStateOf(
            PlayerDefaultsPolicy.resolveAudioHint(
                defaultLanguage.takeIf { it.isNotBlank() } ?: playerDefaults?.audioLangHint,
                null,
            ),
        )
    }
    var preferredAudioHint by preferredAudioHintState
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
    val preferredSubHintState = remember(session.item.id, session.episodeLabel) {
        mutableStateOf(
            PlayerDefaultsPolicy.subHintFromLangHint(
                defaultLanguage.takeIf { it.isNotBlank() } ?: playerDefaults?.subLangHint,
            ),
        )
    }
    var preferredSubHint by preferredSubHintState
    val subsOffState = remember(session.item.id, session.episodeLabel) { mutableStateOf(false) }
    var subsOff by subsOffState
    val subPickedManuallyThisEpisodeState = remember(session.item.id, session.episodeLabel) { mutableStateOf(false) }
    var subPickedManuallyThisEpisode by subPickedManuallyThisEpisodeState
    // Handle of the last (engine,url,hint) combination already auto-applied,
    // so later track reports (e.g. from the user's own manual pick) don't
    // fight a fresh selection. Keyed per episode like the hint itself.
    var subPrefHandledKey by remember(session.item.id, session.episodeLabel) { mutableStateOf<String?>(null) }
    // Subtitle delay resets per source (as before), now seeded from the
    // saved player default instead of always 0.
    val subDelaySecState = remember(currentOption.url) {
        mutableStateOf(PlayerDefaultsPolicy.clampedSubDelaySec(playerDefaults?.subDelaySec ?: 0.0))
    }
    var subDelaySec by subDelaySecState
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
    val stillWatchingAccumMsState = remember(session.item.id, session.episodeLabel) { mutableLongStateOf(0L) }
    var stillWatchingAccumMs by stillWatchingAccumMsState
    val stillWatchingPromptedState = remember(session.item.id, session.episodeLabel) { mutableStateOf(false) }
    var stillWatchingPrompted by stillWatchingPromptedState
    val showStillWatchingState = remember(session.item.id, session.episodeLabel) { mutableStateOf(false) }
    var showStillWatching by showStillWatchingState
    // Keyed per episode (like preferredSubHint above) so failover to another
    // source of the same episode keeps the chosen external subtitle instead of
    // silently dropping captions. AI-synced files are cleared on source change.
    val activeExternalSubState = remember(session.item.id, session.episodeLabel) { mutableStateOf<SubtitleTrack?>(null) }
    var activeExternalSub by activeExternalSubState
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
    val speedState = remember { mutableFloatStateOf(1.0f) }
    var speed by speedState
    val resizeModeState = remember { mutableIntStateOf(AspectRatioFrameLayout.RESIZE_MODE_FIT) }
    var resizeMode by resizeModeState
    val landscapeState = remember { mutableStateOf(true) }
    var landscape by landscapeState
    val tracksState = remember(currentOption.url, activeEngine) { mutableStateOf<List<PlayerTrackInfo>>(emptyList()) }
    var tracks by tracksState
    val chaptersState = remember(currentOption.url, activeEngine) { mutableStateOf<List<PlayerChapter>>(emptyList()) }
    var chapters by chaptersState
    var seekPulseLabel by remember { mutableStateOf<String?>(null) }
    // Bumped on every skip so back-to-back identical pulses (e.g. capped
    // 180s taps) restart the pulse timeout instead of expiring mid-streak.
    var seekPulseTick by remember { mutableIntStateOf(0) }
    // Sleep timer (Kodi-style): counts playing time only (see
    // SleepTimerPolicy); survives engine/source switches within this
    // player session, dies with the screen. Manual pause/seek does not
    // cancel it — the countdown simply suspends while not playing.
    val sleepTimerMinutesState = remember { mutableIntStateOf(0) }
    var sleepTimerMinutes by sleepTimerMinutesState
    val sleepTimerAccumMsState = remember { mutableLongStateOf(0L) }
    var sleepTimerAccumMs by sleepTimerAccumMsState
    val showSleepEndedChipState = remember { mutableStateOf(false) }
    var showSleepEndedChip by showSleepEndedChipState
    // Shared by the double-tap seek zones and the +/-10s transport orbs so a
    // streak can continue across either surface.
    val escalatingSkipTracker = remember { EscalatingSkipTracker() }
    val lastProgressAtMsState = remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    var lastProgressAtMs by lastProgressAtMsState
    val firedStallKeyState = remember { mutableStateOf<String?>(null) }
    var firedStallKey by firedStallKeyState
    val firedStallPosMsState = remember { mutableLongStateOf(-1L) }
    var firedStallPosMs by firedStallPosMsState
    val firedStallAtMsState = remember { mutableLongStateOf(0L) }
    var firedStallAtMs by firedStallAtMsState
    // Consecutive reported positions (not the displayed positionMs, which
    // is deliberately held at the resume target/scrub position while the
    // engine catches up) drive stall-progress detection.
    val lastReportedPosMsState = remember(currentOption.url, activeEngine) { mutableStateOf<Long?>(null) }
    var lastReportedPosMs by lastReportedPosMsState
    // Last position actually persisted by the throttled progress save.
    val lastSavedProgressPosMsState = remember(session.item.id, session.episodeLabel) { mutableStateOf<Long?>(null) }
    var lastSavedProgressPosMs by lastSavedProgressPosMsState
    // Last automatic-failover signature/time, debouncing error flapping.
    var lastFailoverKey by remember { mutableStateOf<String?>(null) }
    var lastFailoverAtMs by remember { mutableLongStateOf(0L) }
    var lastEngineSwitchAtMs by remember { mutableLongStateOf(0L) }

    val audioManager = remember(context) { context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager } ?: return
    val maxVolume = remember(audioManager) { audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1) }
    val gestureHudIsBrightnessState = remember { mutableStateOf(false) }
    var gestureHudIsBrightness by gestureHudIsBrightnessState
    val gestureHudVisibleState = remember { mutableStateOf(false) }
    var gestureHudVisible by gestureHudVisibleState
    val gestureHudValueState = remember { mutableFloatStateOf(0.5f) }
    var gestureHudValue by gestureHudValueState
    val brightnessLevelState = remember {
        mutableFloatStateOf(
            activity?.window?.attributes?.screenBrightness?.takeIf { it >= 0f } ?: 0.5f,
        )
    }
    var brightnessLevel by brightnessLevelState
    val volumeLevelState = remember {
        mutableFloatStateOf(audioManager.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / maxVolume.toFloat())
    }
    var volumeLevel by volumeLevelState

    val togglePlayPauseState = remember { mutableStateOf<() -> Unit>({}) }
    var togglePlayPause by togglePlayPauseState
    val seekToFnState = remember { mutableStateOf<(Long) -> Unit>({}) }
    var seekToFn by seekToFnState
    val setSpeedFnState = remember { mutableStateOf<(Float) -> Unit>({}) }
    var setSpeedFn by setSpeedFnState
    val selectTrackFnState = remember { mutableStateOf<(PlayerTrackInfo?, Boolean) -> Unit>({ _, _ -> }) }
    var selectTrackFn by selectTrackFnState
    val selectExternalSubFnState = remember { mutableStateOf<(SubtitleTrack) -> Unit>({}) }
    var selectExternalSubFn by selectExternalSubFnState
    val setPausedFnState = remember { mutableStateOf<(Boolean) -> Unit>({}) }
    var setPausedFn by setPausedFnState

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
        } else if (!session.switchingSource) {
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

    PlayerTimers(
        currentOption = currentOption,
        positionMsState = positionMsState,
        isPlayingState = isPlayingState,
        isBufferingState = isBufferingState,
        playIntentState = playIntentState,
        playerErrorState = playerErrorState,
        controlsLockedState = controlsLockedState,
        showStillWatchingState = showStillWatchingState,
        stillWatchingAccumMsState = stillWatchingAccumMsState,
        stillWatchingPromptedState = stillWatchingPromptedState,
        sleepTimerMinutesState = sleepTimerMinutesState,
        sleepTimerAccumMsState = sleepTimerAccumMsState,
        showSleepTimerPickerState = showSleepTimerPickerState,
        showTrackPickerState = showTrackPickerState,
        showSleepEndedChipState = showSleepEndedChipState,
        showControlsState = showControlsState,
        controlsInteractionTickState = controlsInteractionTickState,
        lastProgressAtMsState = lastProgressAtMsState,
        firedStallKeyState = firedStallKeyState,
        firedStallPosMsState = firedStallPosMsState,
        firedStallAtMsState = firedStallAtMsState,
        session = session,
        handleEngineFatalError = handleEngineFatalError,
        applyPausedIntent = ::applyPausedIntent,
    )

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
        PlayerEngineHost(
            glassCaptureActive = glassCaptureActive,
            glassBackdrop = glassBackdrop,
            activeEngineState = activeEngineState,
            currentOption = currentOption,
            allSubtitles = allSubtitles,
            subtitleStyle = subtitleStyle,
            subDelaySecState = subDelaySecState,
            playerAudioConfig = playerAudioConfig,
            ambientLightEnabled = playerAudioConfig.ambientLight,
            resizeModeState = resizeModeState,
            speedState = speedState,
            playIntentState = playIntentState,
            playIntentChangedAtMsState = playIntentChangedAtMsState,
            lanCastUi = lanCastUi,
            positionMsState = positionMsState,
            preferredAudioHintState = preferredAudioHintState,
            isPlayingState = isPlayingState,
            isBufferingState = isBufferingState,
            lastReportedPosMsState = lastReportedPosMsState,
            lastProgressAtMsState = lastProgressAtMsState,
            firedStallKeyState = firedStallKeyState,
            firedStallPosMsState = firedStallPosMsState,
            firedStallAtMsState = firedStallAtMsState,
            bufferedMsState = bufferedMsState,
            durationMsState = durationMsState,
            lastSavedProgressPosMsState = lastSavedProgressPosMsState,
            tracksState = tracksState,
            chaptersState = chaptersState,
            selectedVideoFormatState = selectedVideoFormatState,
            playerErrorState = playerErrorState,
            togglePlayPauseState = togglePlayPauseState,
            seekToFnState = seekToFnState,
            setSpeedFnState = setSpeedFnState,
            selectTrackFnState = selectTrackFnState,
            selectExternalSubFnState = selectExternalSubFnState,
            setPausedFnState = setPausedFnState,
            activeExternalSubState = activeExternalSubState,
            acceptReportedPosition = ::acceptReportedPosition,
            resetStallWatchdog = ::resetStallWatchdog,
            handleEngineFatalError = handleEngineFatalError,
            session = session,
            onSaveProgress = onSaveProgress,
        )

        // LAN-cast mirror: while the PC page is connected the phone screen
        // stays black (VLC-style) — engines also disable their video track in
        // audioOnly mode. In phone-audio routing a small glass A/V sync
        // stepper sits on the black screen: −/+ trims the browser picture
        // against this phone's sound by 100ms steps (tap the value to
        // re-zero). The rest of the black surface stays non-clickable, so
        // taps still reach the gesture layer.
        LanCastBlackMirror(lanCastUi = lanCastUi)

        // Gesture layer (Tap = show/hide HUD · Double-tap L/R = escalating
        // -10s..-180s / +10s..+180s · Press-and-hold = temporary 2x ·
        // Swipe L/R = Brightness / Volume).
        // While locked every handler is inert except tap-to-unlock: onTap and
        // onDoubleTap unlock (a double-tap never seeks), long-press and drag
        // do nothing. The full-screen unlock blocker near the end of this Box
        // normally intercepts locked touches first; these checks are the
        // handler-level gate for anything that still reaches this layer.
        PlayerGestureLayer(
            maxVolume = maxVolume,
            controlsLockedState = controlsLockedState,
            showServerPickerState = showServerPickerState,
            showTrackPickerState = showTrackPickerState,
            showChaptersState = showChaptersState,
            showStreamInfoState = showStreamInfoState,
            showSleepTimerPickerState = showSleepTimerPickerState,
            showStillWatchingState = showStillWatchingState,
            playerErrorState = playerErrorState,
            showControlsState = showControlsState,
            brightnessLevelState = brightnessLevelState,
            volumeLevelState = volumeLevelState,
            gestureHudIsBrightnessState = gestureHudIsBrightnessState,
            gestureHudVisibleState = gestureHudVisibleState,
            gestureHudValueState = gestureHudValueState,
            startHoldSpeed = ::startHoldSpeed,
            stopHoldSpeed = ::stopHoldSpeed,
            setControlsLocked = ::setControlsLocked,
            performEscalatingSkip = ::performEscalatingSkip,
            maybeAutoEnableSubtitles = ::maybeAutoEnableSubtitles,
            activity = activity,
            audioManager = audioManager,
            controlsInteractionTickState = controlsInteractionTickState,
        )

        // A/V sync stepper: composed AFTER the gesture layer so its taps
        // win hit-testing (the black overlay itself stays above).
        LanCastAvSyncStepper(
            lanCastUi = lanCastUi,
            glassBackdrop = glassBackdrop,
            controlsInteractionTickState = controlsInteractionTickState,
            onLanManualSyncAdjust = onLanManualSyncAdjust,
        )

        // Black cast-screen status pill (same active condition as the black
        // overlay + A/V stepper above). pcBufferingNow() is read during
        // composition; position polls recompose this ~1/sec anyway.
        LanCastStatusPill(
            lanCastUi = lanCastUi,
            lanServer = lanServer,
            glassBackdrop = glassBackdrop,
            showControlsState = showControlsState,
            controlsInteractionTickState = controlsInteractionTickState,
        )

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
        PlayerControlsOverlay(
            activeEngineState = activeEngineState,
            activeExternalSubState = activeExternalSubState,
            allSubtitles = allSubtitles,
            auddApiToken = auddApiToken,
            bufferedMsState = bufferedMsState,
            chaptersState = chaptersState,
            controlsInteractionTickState = controlsInteractionTickState,
            controlsLockedState = controlsLockedState,
            currentOption = currentOption,
            cycleEngine = ::cycleEngine,
            durationMsState = durationMsState,
            holdSpeedActiveState = holdSpeedActiveState,
            identifiedSongState = identifiedSongState,
            isBufferingState = isBufferingState,
            isPlayingState = isPlayingState,
            isScrubbingState = isScrubbingState,
            landscapeState = landscapeState,
            lastExplicitSeekAtMsState = lastExplicitSeekAtMsState,
            maybeAutoEnableSubtitles = ::maybeAutoEnableSubtitles,
            onBack = onBack,
            onDockPip = onDockPip,
            onSwitchOption = onSwitchOption,
            performEscalatingSkip = ::performEscalatingSkip,
            playIntentState = playIntentState,
            playerErrorState = playerErrorState,
            positionMsState = positionMsState,
            preferredSubtitleLanguage = preferredSubtitleLanguage,
            resizeModeState = resizeModeState,
            scrubFractionState = scrubFractionState,
            seekToFnState = seekToFnState,
            seekbarTimeModeState = seekbarTimeModeState,
            session = session,
            setControlsLocked = ::setControlsLocked,
            setSpeedFnState = setSpeedFnState,
            showChaptersState = showChaptersState,
            showControlsState = showControlsState,
            showServerPickerState = showServerPickerState,
            showSleepTimerPickerState = showSleepTimerPickerState,
            showStreamInfoState = showStreamInfoState,
            showTrackPickerState = showTrackPickerState,
            sleepTimerAccumMsState = sleepTimerAccumMsState,
            sleepTimerMinutesState = sleepTimerMinutesState,
            songIdBusyState = songIdBusyState,
            songIdStatusState = songIdStatusState,
            speedState = speedState,
            togglePlayPauseIntent = ::togglePlayPauseIntent,
            torrentStats = torrentStats,
            tracksState = tracksState,
            wallClockMsState = wallClockMsState,
        )

        ServerPickerDrawer(
            showServerPickerState = showServerPickerState,
            session = session,
            currentOption = currentOption,
            positionMs = positionMs,
            onResetStallWatchdog = { resetStallWatchdog() },
            onSwitchSourceFile = onSwitchSourceFile,
            onSwitchOption = onSwitchOption,
            onRefreshSources = onRefreshSources,
        )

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

        TrackPickerSheet(
            showTrackPickerState = showTrackPickerState,
            controlsInteractionTickState = controlsInteractionTickState,
            tracksState = tracksState,
            activeExternalSubState = activeExternalSubState,
            preferredSubHintState = preferredSubHintState,
            preferredAudioHintState = preferredAudioHintState,
            subsOffState = subsOffState,
            subPickedManuallyThisEpisodeState = subPickedManuallyThisEpisodeState,
            vadSyncBusyState = vadSyncBusyState,
            vadSyncMessageState = vadSyncMessageState,
            aiHintDismissedState = aiHintDismissedState,
            activeEngineState = activeEngineState,
            showControlsState = showControlsState,
            syncByEarOpenState = syncByEarOpenState,
            subDelaySecState = subDelaySecState,
            selectTrackFnState = selectTrackFnState,
            selectExternalSubFnState = selectExternalSubFnState,
            allSubtitles = allSubtitles,
            currentOption = currentOption,
            durationMs = durationMs,
            playerAudioConfig = playerAudioConfig,
            subtitleStyle = subtitleStyle,
            preferredSubtitleLanguage = preferredSubtitleLanguage,
            playerDefaults = playerDefaults,
            aiSubtitleHintSeen = aiSubtitleHintSeen,
            onAiSubtitleHintSeen = onAiSubtitleHintSeen,
            onPlayerAudioConfigChange = onPlayerAudioConfigChange,
            onAmbientLightChange = onAmbientLightChange,
            onSetPlayerDefaults = onSetPlayerDefaults,
            onSwitchOption = onSwitchOption,
            onSwitchSourceFile = onSwitchSourceFile,
            onRefreshSources = onRefreshSources,
        )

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
