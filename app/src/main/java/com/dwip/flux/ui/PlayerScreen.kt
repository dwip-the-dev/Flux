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
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.FastForward
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PictureInPictureAlt
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Replay10
import androidx.compose.material.icons.rounded.ScreenRotation
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.ZoomOutMap
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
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
import com.dwip.flux.data.Http
import com.dwip.flux.data.IdentifiedSong
import com.dwip.flux.data.IntroSkipKind
import com.dwip.flux.data.IntroSkipSegment
import com.dwip.flux.data.MediaItem
import com.dwip.flux.data.PlaybackEngineMode
import com.dwip.flux.data.SongIdClient
import com.dwip.flux.data.SubtitleEdgeStyle
import com.dwip.flux.data.ChapterList
import com.dwip.flux.data.PlayerAudioConfig
import com.dwip.flux.data.PlayerChapter
import com.dwip.flux.data.StillWatchingPolicy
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

private enum class ActiveEngine { EXO, MPV }

/**
 * Pure stall policy for the parent watchdog in [PlayerScreen]: playback is stalled
 * only while the engine reports buffering, the user intends playback, and the
 * position has made no progress for longer than [stallAfterMs].
 */
object PlayerStallWatchdog {
    fun isStalled(
        buffering: Boolean,
        playing: Boolean,
        nowMs: Long,
        lastProgressMs: Long,
        stallAfterMs: Long = 20_000L,
    ): Boolean = buffering && playing && (nowMs - lastProgressMs) > stallAfterMs
}

private data class PlayerTrackInfo(
    val id: String,
    val label: String,
    val selected: Boolean,
    val isAudio: Boolean,
    val supported: Boolean = true,
    val langHint: String? = null,
    val source: String = "Built-in",
    val externalSub: SubtitleTrack? = null,
    val exoGroupIndex: Int = -1,
    val exoTrackIndex: Int = -1,
)

@Composable
fun PlayerScreen(
    session: PlayerSession,
    subtitleStyle: SubtitleStyleConfig = SubtitleStyleConfig(),
    playerAudioConfig: PlayerAudioConfig = PlayerAudioConfig.DEFAULT,
    onPlayerAudioConfigChange: (PlayerAudioConfig) -> Unit = {},
    auddApiToken: String = "",
    onSwitchOption: (Int) -> Unit,
    onSwitchSourceFile: (FileLink, Long) -> Unit = { _, _ -> },
    onTryAutoFailover: (String, Long) -> Unit = { _, _ -> },
    onNextEpisodeClick: () -> Unit = {},
    onDockPip: (Long) -> Unit = {},
    onRefreshSources: () -> Unit = {},
    onSaveProgress: (MediaItem, Long, Long, String?) -> Unit,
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
    val torrentStats by TorrentStreamEngine.statsFlow.collectAsState()
    var vadSyncBusy by remember(currentOption.url) { mutableStateOf(false) }
    var vadSyncMessage by remember(currentOption.url) { mutableStateOf<String?>(null) }
    var songIdBusy by remember(currentOption.url) { mutableStateOf(false) }
    var songIdStatus by remember(currentOption.url) { mutableStateOf<String?>(null) }
    var identifiedSong by remember(currentOption.url) { mutableStateOf<IdentifiedSong?>(null) }

    val initialEngine = remember(session.engineMode, currentOption.url) {
        when (session.engineMode) {
            PlaybackEngineMode.LIBMPV -> ActiveEngine.MPV
            PlaybackEngineMode.EXOPLAYER -> ActiveEngine.EXO
            PlaybackEngineMode.AUTO -> if (currentOption.prefersMpv) ActiveEngine.MPV else ActiveEngine.EXO
        }
    }

    var activeEngine by remember(currentOption.url, session.activeIndex, session.engineMode) {
        mutableStateOf(initialEngine)
    }
    var showControls by remember { mutableStateOf(true) }
    var controlsInteractionTick by remember { mutableIntStateOf(0) }
    var showServerPicker by remember { mutableStateOf(false) }
    var showTrackPicker by remember { mutableStateOf(false) }
    var showChapters by remember { mutableStateOf(false) }
    var syncByEarOpen by remember { mutableStateOf(false) }
    // Back closes only the topmost open picker (sync > track > server), playback
    // continues. Disabled when no picker is open, so MainActivity's PLAYER-layer
    // BackHandler still exits the player.
    BackHandler(enabled = syncByEarOpen || showChapters || showTrackPicker || showServerPicker) {
        when {
            syncByEarOpen -> syncByEarOpen = false
            showChapters -> showChapters = false
            showTrackPicker -> showTrackPicker = false
            else -> showServerPicker = false
        }
    }
    var isBuffering by remember { mutableStateOf(true) }
    var isPlaying by remember { mutableStateOf(false) }
    var playerError by remember(currentOption.url) { mutableStateOf<String?>(null) }
    var positionMs by remember(session.item.id, session.episodeLabel) { mutableLongStateOf(session.resumePositionMs) }
    var bufferedMs by remember { mutableLongStateOf(0L) }
    var durationMs by remember { mutableLongStateOf(0L) }
    var isScrubbing by remember(currentOption.url) { mutableStateOf(false) }
    var scrubFraction by remember(currentOption.url) { mutableFloatStateOf(0f) }
    var preferredAudioHint by remember(currentOption.url) { mutableStateOf<String?>(null) }
    var subDelaySec by remember(currentOption.url) { mutableStateOf(0.0) }
    var stillWatchingAccumMs by remember(currentOption.url) { mutableLongStateOf(0L) }
    var stillWatchingPrompted by remember(currentOption.url) { mutableStateOf(false) }
    var showStillWatching by remember(currentOption.url) { mutableStateOf(false) }
    var activeExternalSub by remember(currentOption.url) { mutableStateOf<SubtitleTrack?>(null) }
    var showAdvisoriesBanner by remember(session.item.id) { mutableStateOf(false) }
    var advisoriesShownOnce by remember(session.item.id) { mutableStateOf(false) }
    var showPauseCurtain by remember { mutableStateOf(false) }
    var speed by remember { mutableFloatStateOf(1.0f) }
    var resizeMode by remember { mutableIntStateOf(AspectRatioFrameLayout.RESIZE_MODE_FIT) }
    var landscape by remember { mutableStateOf(true) }
    var tracks by remember(currentOption.url, activeEngine) { mutableStateOf<List<PlayerTrackInfo>>(emptyList()) }
    var chapters by remember(currentOption.url, activeEngine) { mutableStateOf<List<PlayerChapter>>(emptyList()) }
    var seekPulseLabel by remember { mutableStateOf<String?>(null) }
    var lastProgressAtMs by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    var firedStallKey by remember { mutableStateOf<String?>(null) }
    var firedStallPosMs by remember { mutableLongStateOf(-1L) }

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

    // Shared fatal-error path used by both engines and the stall watchdog.
    val handleEngineFatalError: (String) -> Unit = { err ->
        val canFailover = session.activeIndex + 1 < session.options.size || session.sourceFiles.size > 1
        if (canFailover && !session.switchingSource) {
            playerError = null
            isBuffering = true
            onTryAutoFailover(err, positionMs)
        } else {
            playerError = err
            isBuffering = false
        }
    }
    val latestHandleEngineFatalError by rememberUpdatedState(handleEngineFatalError)
    val latestSession by rememberUpdatedState(session)
    val latestOnSaveProgress by rememberUpdatedState(onSaveProgress)
    val latestPositionMsForSave by rememberUpdatedState(positionMs)
    val latestDurationMsForSave by rememberUpdatedState(durationMs)
    val latestIsPlaying by rememberUpdatedState(isPlaying)
    val latestTogglePlayPause by rememberUpdatedState(togglePlayPause)

    val allSubtitles = remember(currentOption.subtitles, session.externalSubtitles) {
        (currentOption.subtitles + session.externalSubtitles).distinctBy { it.url }
    }

    val glassBackdrop = rememberLayerBackdrop()

    DisposableEffect(activity) {
        val window = activity?.window
        activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val controller = window?.let { WindowCompat.getInsetsController(it, it.decorView) }
        controller?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller?.hide(WindowInsetsCompat.Type.systemBars())

        onDispose {
            latestOnSaveProgress(latestSession.item, latestPositionMsForSave, latestDurationMsForSave, latestSession.episodeLabel)
            controller?.show(WindowInsetsCompat.Type.systemBars())
            window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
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
                    } else if (latestIsPlaying) {
                        wasPlayingBeforePause = true
                        latestTogglePlayPause()
                    }
                }
                Lifecycle.Event.ON_RESUME -> {
                    if (wasPlayingBeforePause) {
                        wasPlayingBeforePause = false
                        latestTogglePlayPause()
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

    // Stall watchdog: both engines report buffering+position via onStateUpdate, so a
    // polling parent loop can fail over when intended playback makes no progress.
    // lastProgressAtMs is refreshed on real progress (onStateUpdate) and whenever we
    // are not in buffering+playing, so the 20s window measures continuous intended buffering.
    LaunchedEffect(currentOption.url) {
        firedStallKey = null
        firedStallPosMs = -1L
        lastProgressAtMs = SystemClock.elapsedRealtime()
        while (true) {
            delay(1_000L)
            if (!isPlaying || !isBuffering) {
                lastProgressAtMs = SystemClock.elapsedRealtime()
                continue
            }
            val nowMs = SystemClock.elapsedRealtime()
            if (PlayerStallWatchdog.isStalled(isBuffering, isPlaying, nowMs, lastProgressAtMs)) {
                val stallKey = "${currentOption.url}@${positionMs / 2_000L}"
                if (firedStallKey != stallKey && playerError == null && !latestSession.switchingSource) {
                    firedStallKey = stallKey
                    firedStallPosMs = positionMs
                    latestHandleEngineFatalError("Playback stalled — switching…")
                }
            }
        }
    }

    // Still-watching prompt: accumulate actual playing time (not buffering)
    // and pause once the threshold is crossed until the user confirms.
    LaunchedEffect(currentOption.url) {
        while (true) {
            delay(1_000L)
            if (isPlaying && !isBuffering && !showStillWatching) {
                stillWatchingAccumMs += 1_000L
                if (StillWatchingPolicy.shouldPrompt(stillWatchingAccumMs, stillWatchingPrompted)) {
                    stillWatchingPrompted = true
                    showStillWatching = true
                    latestTogglePlayPause()
                }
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

    LaunchedEffect(showControls, controlsInteractionTick, isPlaying, isScrubbing, showServerPicker, showTrackPicker, showChapters, showStillWatching, syncByEarOpen) {
        if (showControls && isPlaying && !isScrubbing && !showServerPicker && !showTrackPicker && !showChapters && !showStillWatching && !syncByEarOpen) {
            delay(4_500L)
            showControls = false
        }
    }

    // Content Advisory overlay triggers right as initial HUD fades so it gets the full 7.5s window
    LaunchedEffect(isPlaying, isBuffering, showControls, session.advisories) {
        if (isPlaying && !isBuffering && !showControls && !advisoriesShownOnce && session.advisories.isNotEmpty()) {
            advisoriesShownOnce = true
            showAdvisoriesBanner = true
            delay(7_500L)
            showAdvisoriesBanner = false
        }
    }

    // Paused for 5s -> Detail Curtain overlay ("You're watching")
    LaunchedEffect(isPlaying, isBuffering, playerError, showServerPicker, showTrackPicker, showChapters, showStillWatching, syncByEarOpen, isScrubbing) {
        if (!isPlaying && !isBuffering && playerError == null && !showServerPicker && !showTrackPicker && !showChapters && !showStillWatching && !syncByEarOpen && !isScrubbing) {
            delay(5_000L)
            showControls = false
            showPauseCurtain = true
        } else {
            showPauseCurtain = false
        }
    }

    LaunchedEffect(seekPulseLabel) {
        if (seekPulseLabel != null) {
            delay(700L)
            seekPulseLabel = null
        }
    }

    LaunchedEffect(gestureHudVisible, gestureHudValue) {
        if (gestureHudVisible) {
            delay(900L)
            gestureHudVisible = false
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black),
    ) {
        // Live playing TextureView video + ambient fallback inside layerBackdrop so ALL glass overlays & menus refract live video
        Box(
            modifier = Modifier
                .fillMaxSize()
                .layerBackdrop(glassBackdrop),
        ) {
            AmbientAuroraWallpaper(
                artworkUrl = session.item.backdrop ?: session.item.poster,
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
                    onStateUpdate = { playing, buffering, pos, buf, dur ->
                        if (playing && pos != positionMs) {
                            lastProgressAtMs = SystemClock.elapsedRealtime()
                            val firedPos = firedStallPosMs
                            if (firedStallKey != null && firedPos >= 0L && abs(pos - firedPos) > 2_000L) {
                                firedStallKey = null
                                firedStallPosMs = -1L
                            }
                        }
                        isPlaying = playing
                        isBuffering = buffering
                        if (!isScrubbing) positionMs = pos.coerceAtLeast(0L)
                        bufferedMs = buf.coerceAtLeast(0L)
                        if (dur > 0L) durationMs = dur
                        if (playing && pos > 5_000L) {
                            onSaveProgress(session.item, pos.coerceAtLeast(0L), dur.coerceAtLeast(0L), session.episodeLabel)
                        }
                    },
                    onTracksChanged = { tracks = it },
                    onChaptersChanged = { chapters = it },
                    onDecoderUnsupported = { audioHint ->
                        Log.w("FluxPlayer", "ExoPlayer unsupported codec/audio ($audioHint), switching to libmpv automatically")
                        if (!audioHint.isNullOrBlank()) preferredAudioHint = audioHint
                        playerError = null
                        isBuffering = true
                        activeEngine = ActiveEngine.MPV
                    },
                    onFatalError = handleEngineFatalError,
                    onBindControls = { toggle, seek, spd, selectTrk, selectExt ->
                        togglePlayPause = toggle
                        seekToFn = seek
                        setSpeedFn = spd
                        selectTrackFn = selectTrk
                        selectExternalSubFn = selectExt
                    },
                )
            } else {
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
                    onStateUpdate = { playing, buffering, pos, dur ->
                        if (playing && pos != positionMs) {
                            lastProgressAtMs = SystemClock.elapsedRealtime()
                            val firedPos = firedStallPosMs
                            if (firedStallKey != null && firedPos >= 0L && abs(pos - firedPos) > 2_000L) {
                                firedStallKey = null
                                firedStallPosMs = -1L
                            }
                        }
                        isPlaying = playing
                        isBuffering = buffering
                        if (!isScrubbing) positionMs = pos.coerceAtLeast(0L)
                        if (dur > 0L) durationMs = dur
                        if (playing && pos > 5_000L) {
                            onSaveProgress(session.item, pos.coerceAtLeast(0L), dur.coerceAtLeast(0L), session.episodeLabel)
                        }
                    },
                    onTracksChanged = { tracks = it },
                    onChaptersChanged = { chapters = it },
                    onError = handleEngineFatalError,
                    onBindControls = { toggle, seek, spd, selectTrk, selectExt ->
                        togglePlayPause = toggle
                        seekToFn = seek
                        setSpeedFn = spd
                        selectTrackFn = selectTrk
                        selectExternalSubFn = selectExt
                    },
                )
            }
        }

        // Gesture layer (Tap = show/hide HUD · Double-tap L/R = -10s / +10s · Swipe L/R = Brightness / Volume)
        val latestPositionMs by rememberUpdatedState(positionMs)
        val latestDurationMs by rememberUpdatedState(durationMs)
        val latestMaxVolume by rememberUpdatedState(maxVolume)
        var dragLeftSide by remember { mutableStateOf(true) }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    detectTapGestures(
                        onTap = { showControls = !showControls },
                        onDoubleTap = { offset ->
                            val isLeft = offset.x < size.width / 2f
                            val delta = if (isLeft) -10_000L else 10_000L
                            val target = (latestPositionMs + delta).coerceIn(
                                0L,
                                latestDurationMs.takeIf { it > 0L } ?: Long.MAX_VALUE,
                            )
                            seekToFn(target)
                            controlsInteractionTick++
                            seekPulseLabel = if (isLeft) "-10s" else "+10s"
                        },
                    )
                }
                .pointerInput(Unit) {
                    detectVerticalDragGestures(
                        onDragStart = { startOffset ->
                            controlsInteractionTick++
                            dragLeftSide = startOffset.x < size.width / 2f
                            gestureHudIsBrightness = dragLeftSide
                            if (dragLeftSide) {
                                val current = activity?.window?.attributes?.screenBrightness?.takeIf { it >= 0f } ?: brightnessLevel
                                brightnessLevel = current
                                gestureHudValue = current
                            } else {
                                val volFrac = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / latestMaxVolume.toFloat()
                                volumeLevel = volFrac
                                gestureHudValue = volFrac
                            }
                            gestureHudVisible = true
                        },
                        onVerticalDrag = { _, dragAmount ->
                            val delta = -dragAmount / (size.height * 0.62f).coerceAtLeast(1f)
                            if (dragLeftSide) {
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
                            }
                            gestureHudVisible = true
                        },
                    )
                },
        )

        // Top-Middle Liquid Glass Brightness & Volume Value Meter HUD
        val hudTopMargin by animateDpAsState(if (showControls) 66.dp else 18.dp, label = "hudTopMargin")
        AnimatedVisibility(
            visible = gestureHudVisible,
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

        // Buffering + P2P Swarm Progress Indicator (shifts clear of Play/Pause orb when HUD is open)
        val bufOffset by animateDpAsState(if (showControls && playerError == null) 142.dp else 0.dp, label = "bufOffset")
        // isPlaying is intended playback (engines fold playWhenReady/!paused into it),
        // so a user pause during buffering hides the spinner instead of leaving it stuck.
        if (isBuffering && isPlaying && playerError == null) {
            LiquidGlassCard(
                backdrop = glassBackdrop,
                cornerRadius = 22.dp,
                frosted = true,
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(bottom = bufOffset),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 14.dp),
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

        val topStatusToast = when {
            session.switchingSource -> session.failoverBanner ?: "Switching to backup source…"
            songIdBusy || songIdStatus != null -> songIdStatus
            vadSyncMessage != null -> vadSyncMessage
            session.failoverBanner != null -> session.failoverBanner
            else -> null
        }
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

        AnimatedVisibility(
            visible = (activeSkipSegment != null || showNextEpisodePill) && !showTrackPicker && !showServerPicker && !showChapters && !showStillWatching,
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
                            seekToFn((seg.endMs + 250L).coerceAtLeast(0L))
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
                            controlsInteractionTick++
                            onNextEpisodeClick()
                        },
                        backdrop = glassBackdrop,
                        primaryWhite = true,
                    ) {
                        Icon(Icons.Rounded.SkipNext, contentDescription = null, tint = Color.Black, modifier = Modifier.size(18.dp))
                        Text(
                            text = "Next · ${session.nextEpisodeLabel}",
                            color = Color.Black,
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
            visible = syncByEarOpen,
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
                                    if (activeEngine == ActiveEngine.EXO && abs(updated) > 0.001) {
                                        activeEngine = ActiveEngine.MPV
                                    }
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
                                    if (activeEngine == ActiveEngine.EXO && abs(updated) > 0.001) {
                                        activeEngine = ActiveEngine.MPV
                                    }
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

        // 5-Second Pause Detail Curtain ("You're watching" · Tap anywhere restores & resumes playback — Screenshot 5)
        AnimatedVisibility(
            visible = showPauseCurtain,
            enter = fadeIn(tween(450)),
            exit = fadeOut(tween(220)),
            modifier = Modifier.fillMaxSize(),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            colorStops = arrayOf(
                                0.0f to Color.Black.copy(alpha = 0.28f),
                                0.55f to Color.Black.copy(alpha = 0.48f),
                                1.0f to Color.Black.copy(alpha = 0.86f),
                            ),
                        ),
                    )
                    .clickable(interactionSource = null, indication = null) {
                        showPauseCurtain = false
                        togglePlayPause()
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

        // Apple Liquid Glass Transport Controls Overlay
        AnimatedVisibility(
            visible = showControls || playerError != null,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.fillMaxSize(),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            colorStops = arrayOf(
                                0.0f to Color.Black.copy(alpha = 0.68f),
                                0.30f to Color.Black.copy(alpha = 0.22f),
                                0.70f to Color.Black.copy(alpha = 0.22f),
                                1.0f to Color.Black.copy(alpha = 0.76f),
                            ),
                        ),
                    ),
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
                            )
                        }
                    }

                    LiquidGlassOrb(
                        onClick = {
                            playerError = null
                            isBuffering = true
                            activeEngine = if (activeEngine == ActiveEngine.EXO) ActiveEngine.MPV else ActiveEngine.EXO
                            showControls = true
                            controlsInteractionTick++
                        },
                        backdrop = glassBackdrop,
                        size = 40.dp,
                        active = activeEngine == ActiveEngine.MPV,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Memory,
                            contentDescription = if (activeEngine == ActiveEngine.MPV) "libmpv active" else "ExoPlayer active",
                            tint = Color.White,
                            modifier = Modifier.size(18.dp),
                        )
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

                    LiquidGlassOrb(
                        onClick = {
                            controlsInteractionTick++
                            val vlcIntent = Intent(Intent.ACTION_VIEW).apply {
                                setDataAndType(Uri.parse(currentOption.url), "video/*")
                                setPackage(ExternalPlayerIntents.VLC_PACKAGE)
                                ExternalPlayerIntents.vlcSpec(title = session.item.title, startMs = positionMs)
                                    .extras.forEach { (k, v) ->
                                        // VLC/MX expect "position" as a numeric extra; String extras are ignored.
                                        if (k == "position") putExtra(k, v.toLongOrNull() ?: 0L) else putExtra(k, v)
                                    }
                            }
                            val vlcResult = runCatching { context.startActivity(vlcIntent) }
                            if (vlcResult.isFailure) {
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
                                    onClick = {
                                        playerError = null
                                        isBuffering = true
                                        activeEngine = if (activeEngine == ActiveEngine.EXO) ActiveEngine.MPV else ActiveEngine.EXO
                                        showControls = true
                                        controlsInteractionTick++
                                    },
                                    backdrop = glassBackdrop,
                                    primaryWhite = true,
                                ) {
                                    Text(
                                        text = if (activeEngine == ActiveEngine.EXO) "Switch to libmpv" else "Retry ExoPlayer",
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
                                seekToFn((positionMs - 10_000L).coerceAtLeast(0L))
                                controlsInteractionTick++
                            },
                            backdrop = glassBackdrop,
                            size = 54.dp,
                        ) {
                            Icon(Icons.Rounded.Replay10, contentDescription = "-10s", tint = Color.White, modifier = Modifier.size(28.dp))
                        }

                        LiquidGlassOrb(
                            onClick = { togglePlayPause() },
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
                                seekToFn((positionMs + 10_000L).coerceAtLeast(0L))
                                controlsInteractionTick++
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
                                isScrubbing = true
                                scrubFraction = frac.coerceIn(0f, 1f)
                            },
                            onValueChangeFinished = {
                                if (durationMs > 0L) {
                                    val target = (scrubFraction * durationMs).toLong()
                                    positionMs = target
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
                        Text(
                            text = "${formatTime(shownPositionMs)} / ${formatTime(durationMs)}",
                            style = MaterialTheme.typography.labelMedium,
                            color = Color.White.copy(alpha = 0.90f),
                        )
                        Spacer(modifier = Modifier.weight(1f))
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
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
                                Icon(Icons.Rounded.List, contentDescription = "Chapters", tint = Color.White, modifier = Modifier.size(18.dp))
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
        if (showServerPicker) {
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
                    .background(Color.Black.copy(alpha = 0.42f)),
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
                            .background(Color.Black.copy(alpha = 0.34f))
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
        if (showStillWatching) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.55f))
                    .clickable(enabled = false) {},
                contentAlignment = Alignment.Center,
            ) {
                LiquidGlassCard(
                    backdrop = glassBackdrop,
                    cornerRadius = 26.dp,
                    frosted = true,
                    modifier = Modifier.fillMaxWidth(0.72f).clickable(enabled = false) {},
                ) {
                    Column(
                        modifier = Modifier.padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(
                            text = "Still watching?",
                            style = MaterialTheme.typography.headlineSmall,
                            color = Color.White,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            text = "You've been playing for a while. Continue playback?",
                            style = MaterialTheme.typography.bodyMedium,
                            color = palette.textMuted,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            LiquidGlassButton(
                                onClick = {
                                    stillWatchingAccumMs = StillWatchingPolicy.accumulatedAfterPrompt()
                                    stillWatchingPrompted = false
                                    showStillWatching = false
                                    latestTogglePlayPause()
                                },
                                backdrop = glassBackdrop,
                                primaryWhite = true,
                                modifier = Modifier.weight(1f),
                            ) {
                                Text("Continue", color = Color.Black, fontWeight = FontWeight.Bold)
                            }
                            LiquidGlassButton(
                                onClick = {
                                    showStillWatching = false
                                    stillWatchingAccumMs = 0L
                                    stillWatchingPrompted = false
                                    onBack()
                                },
                                backdrop = glassBackdrop,
                                primaryWhite = false,
                                modifier = Modifier.weight(1f),
                            ) {
                                Text("Stop", color = Color.White, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
            }
        }

        if (showChapters) {
            val currentChapter = ChapterList.chapterAt(chapters, positionMs)
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.36f))
                    .clickable { showChapters = false },
                contentAlignment = Alignment.Center,
            ) {
                LiquidGlassCard(
                    backdrop = glassBackdrop,
                    cornerRadius = 26.dp,
                    frosted = true,
                    modifier = Modifier.fillMaxWidth(0.72f).fillMaxHeight(0.72f).clickable(enabled = false) {},
                ) {
                    Column(
                        modifier = Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.34f)).padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "Chapters",
                                style = MaterialTheme.typography.headlineSmall,
                                color = Color.White,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.weight(1f),
                            )
                            LiquidGlassOrb(onClick = { showChapters = false }, backdrop = glassBackdrop, size = 34.dp) {
                                Icon(Icons.Rounded.Close, contentDescription = "Close", tint = Color.White, modifier = Modifier.size(16.dp))
                            }
                        }
                        if (chapters.isEmpty()) {
                            Text(
                                text = "No chapters in this file.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = palette.textMuted,
                            )
                        } else {
                            LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                items(chapters, key = { "ch_${it.startMs}" }) { ch ->
                                    val isCurrent = ch == currentChapter
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(14.dp))
                                            .background(if (isCurrent) Color.White else Color.Transparent)
                                            .clickable {
                                                seekToFn(ch.startMs.coerceAtLeast(0L))
                                                showChapters = false
                                                controlsInteractionTick++
                                            }
                                            .padding(horizontal = 14.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(
                                            text = ch.title,
                                            style = MaterialTheme.typography.labelLarge,
                                            color = if (isCurrent) Color.Black else Color.White,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f),
                                        )
                                        Text(
                                            text = formatTime(ch.startMs),
                                            style = MaterialTheme.typography.labelMedium,
                                            color = if (isCurrent) Color.Black.copy(alpha = 0.7f) else palette.textMuted,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        if (showTrackPicker) {
            var pickerTab by remember { mutableStateOf(0) } // 0 = Subtitles, 1 = Audio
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
                    .background(Color.Black.copy(alpha = 0.36f))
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
                            .background(Color.Black.copy(alpha = 0.34f))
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
                                                            if (pickedTrack != null && tracks.any { it.id == pickedTrack.id }) {
                                                                activeExternalSub = null
                                                                selectTrackFn(pickedTrack, false)
                                                            } else if (pickedExternal != null && allSubtitles.any { it.url == pickedExternal.url }) {
                                                                activeExternalSub = pickedExternal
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

                                // Column 3: Classic -/+ Delay + Reset + Sync by ear + Font Summary
                                Column(
                                    modifier = Modifier
                                        .weight(0.30f)
                                        .fillMaxHeight(),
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
                                            if (activeEngine == ActiveEngine.EXO && abs(updated) > 0.001) {
                                                activeEngine = ActiveEngine.MPV
                                            }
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
                                                style = MaterialTheme.typography.labelLarge,
                                                color = Color.White,
                                            )
                                        }
                                        DelayStepButton("+") {
                                            val updated = (subDelaySec + 0.25).coerceIn(-60.0, 60.0)
                                            subDelaySec = updated
                                            if (activeEngine == ActiveEngine.EXO && abs(updated) > 0.001) {
                                                activeEngine = ActiveEngine.MPV
                                            }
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
                                                val chosenSub = activeExternalSub
                                                    ?: allSubtitles.firstOrNull { it.lang.contains("en", true) }
                                                    ?: allSubtitles.firstOrNull()
                                                if (chosenSub == null) {
                                                    vadSyncMessage = "Select an online subtitle track first for Auto-Sync."
                                                    return@clickable
                                                }
                                                vadSyncBusy = true
                                                vadSyncMessage = "Starting multi-chunk VAD sync…"
                                                playerScope.launch {
                                                    val subBody = withContext(Dispatchers.IO) {
                                                        val u = chosenSub.url
                                                        if (u.startsWith("file://") || u.startsWith("/")) {
                                                            runCatching { File(u.removePrefix("file://")).readText() }.getOrDefault("")
                                                        } else {
                                                            runCatching { Http.get(u).body }.getOrDefault("")
                                                        }
                                                    }
                                                    if (subBody.isBlank()) {
                                                        vadSyncBusy = false
                                                        vadSyncMessage = "Could not download subtitle text for VAD."
                                                        return@launch
                                                    }
                                                    val res = AutoSubSyncEngine.autoSyncFromMedia(
                                                        context = context,
                                                        mediaUrl = currentOption.url,
                                                        headers = currentOption.headers,
                                                        subtitleText = subBody,
                                                        durationHintMs = durationMs.takeIf { it > 0L } ?: 2_400_000L,
                                                        onProgress = { msg -> vadSyncMessage = msg },
                                                    )
                                                    vadSyncBusy = false
                                                    res.onSuccess { sync ->
                                                        if (kotlin.math.abs(sync.speedRatio - 1.0) > 0.002) {
                                                            val rewritten = AutoSubSyncEngine.rewriteSrtWithTransform(
                                                                rawSrt = subBody,
                                                                offsetSec = sync.offsetSec,
                                                                speedRatio = sync.speedRatio,
                                                            )
                                                            val tmpFile = File(context.cacheDir, "vad_synced_${System.currentTimeMillis()}.srt")
                                                            runCatching { withContext(Dispatchers.IO) { tmpFile.writeText(rewritten) } }
                                                            val syncedTrack = chosenSub.copy(
                                                                url = "file://${tmpFile.absolutePath}",
                                                                source = "${chosenSub.source} · VAD Synced",
                                                            )
                                                            subDelaySec = 0.0
                                                            activeExternalSub = syncedTrack
                                                            selectExternalSubFn(syncedTrack)
                                                        } else {
                                                            subDelaySec = sync.offsetSec.takeIf { it.isFinite() }?.coerceIn(-60.0, 60.0) ?: 0.0
                                                            if (activeExternalSub == null) {
                                                                activeExternalSub = chosenSub
                                                                selectExternalSubFn(chosenSub)
                                                            }
                                                            if (activeEngine == ActiveEngine.EXO && kotlin.math.abs(sync.offsetSec) > 0.01) {
                                                                activeEngine = ActiveEngine.MPV
                                                            }
                                                        }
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
                                        Text(
                                            text = if (vadSyncBusy) "Syncing (VAD)…" else "Auto-Sync (AI VAD)",
                                            style = MaterialTheme.typography.labelLarge,
                                            color = Color.White,
                                            fontWeight = FontWeight.Bold,
                                        )
                                    }

                                    vadSyncMessage?.let { msg ->
                                        Text(
                                            text = msg,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = Color(0xFF6EE7B7),
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                        )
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
                                        if (activeEngine == ActiveEngine.EXO && updated.delayMs != 0) {
                                            activeEngine = ActiveEngine.MPV
                                        }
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
                                            style = MaterialTheme.typography.labelLarge,
                                            color = Color.White,
                                        )
                                    }
                                    DelayStepButton("+") {
                                        val updated = playerAudioConfig.copy(
                                            delayMs = (playerAudioConfig.delayMs + 100).coerceIn(-2000, 2000)
                                        )
                                        onPlayerAudioConfigChange(updated)
                                        if (activeEngine == ActiveEngine.EXO && updated.delayMs != 0) {
                                            activeEngine = ActiveEngine.MPV
                                        }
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
                                            if (activeEngine == ActiveEngine.EXO && updated.nightMode) {
                                                activeEngine = ActiveEngine.MPV
                                            }
                                            controlsInteractionTick++
                                        }
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Icon(Icons.Rounded.VolumeUp, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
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
                                                    if (tracks.any { it.id == trk.id }) {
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
                    }
                }
            }
        }
    }
}

private data class PlayerSubOption(
    val id: String,
    val langKey: String,
    val title: String,
    val source: String,
    val selected: Boolean,
    val track: PlayerTrackInfo?,
    val external: SubtitleTrack?,
)

@Composable
private fun DelayStepButton(symbol: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(36.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(Color.White.copy(alpha = 0.12f))
            .border(0.75.dp, Color.White.copy(alpha = 0.22f), RoundedCornerShape(12.dp))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(symbol, style = MaterialTheme.typography.titleMedium, color = Color.White, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun PauseDetailInfoBlock(
    session: PlayerSession,
    currentOption: com.dwip.flux.data.StreamOption,
    modifier: Modifier = Modifier,
) {
    val palette = LocalFluxPalette.current
    var logoFailed by remember(session.item.id) { mutableStateOf(false) }

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = "You're watching",
            style = MaterialTheme.typography.bodyLarge,
            color = Color.White.copy(alpha = 0.78f),
        )
        if (!session.item.logo.isNullOrBlank() && !logoFailed) {
            SubcomposeAsyncImage(
                model = session.item.logo,
                contentDescription = session.item.title,
                contentScale = ContentScale.Fit,
                alignment = Alignment.CenterStart,
                modifier = Modifier
                    .width(210.dp)
                    .height(64.dp),
                error = { LaunchedEffect(Unit) { logoFailed = true } },
            )
        } else {
            Text(
                text = session.item.title,
                style = MaterialTheme.typography.displaySmall,
                color = Color.White,
                fontWeight = FontWeight.Bold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Text(
            text = session.episodeLabel ?: currentOption.label.substringBefore(" · "),
            style = MaterialTheme.typography.titleSmall,
            color = Color.White.copy(alpha = 0.85f),
        )
        session.synopsis?.takeIf { it.isNotBlank() }?.let { syn ->
            Text(
                text = syn,
                style = MaterialTheme.typography.bodyMedium,
                color = palette.textMuted,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

private fun languageDisplayName(rawCode: String?): String {
    val clean = rawCode?.trim().orEmpty().lowercase(Locale.US)
    if (clean.isBlank() || clean == "und") return "Unknown"
    return when (clean) {
        "en", "eng" -> "English"
        "ar", "ara" -> "Arabic"
        "bn", "ben" -> "Bengali"
        "bg", "bul" -> "Bulgarian"
        "hi", "hin" -> "Hindi"
        "es", "spa" -> "Spanish"
        "fr", "fre", "fra" -> "French"
        "de", "ger", "deu" -> "German"
        "ja", "jpn" -> "Japanese"
        "ko", "kor" -> "Korean"
        "pt", "por" -> "Portuguese"
        "ru", "rus" -> "Russian"
        "it", "ita" -> "Italian"
        else -> Locale.forLanguageTag(clean).getDisplayLanguage(Locale.ENGLISH)
            .takeIf { it.isNotBlank() && !it.equals(clean, true) }
            ?.replaceFirstChar(Char::uppercase)
            ?: clean.uppercase(Locale.US)
    }
}

@Composable
private fun TrackRowItem(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(if (selected) Color.White.copy(alpha = 0.16f) else Color.White.copy(alpha = 0.06f))
            .border(0.7.dp, if (selected) Color.White.copy(alpha = 0.42f) else Color.White.copy(alpha = 0.12f), RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = Color.White, modifier = Modifier.weight(1f))
        if (selected) Icon(Icons.Rounded.Check, contentDescription = null, tint = Color(0xFF6EE7B7), modifier = Modifier.size(18.dp))
    }
}

@OptIn(UnstableApi::class)
@Composable
private fun ExoEngineView(
    url: String,
    isHls: Boolean,
    headers: Map<String, String>,
    subtitles: List<SubtitleTrack>,
    subtitleStyle: SubtitleStyleConfig,
    resumePositionMs: Long,
    resizeMode: Int,
    speed: Float,
    onStateUpdate: (playing: Boolean, buffering: Boolean, posMs: Long, bufMs: Long, durMs: Long) -> Unit,
    onTracksChanged: (List<PlayerTrackInfo>) -> Unit,
    onChaptersChanged: (List<PlayerChapter>) -> Unit,
    onDecoderUnsupported: (String?) -> Unit,
    onFatalError: (String) -> Unit,
    onBindControls: (
        togglePlay: () -> Unit,
        seekTo: (Long) -> Unit,
        setSpeed: (Float) -> Unit,
        selectTrack: (PlayerTrackInfo?, Boolean) -> Unit,
        selectExternalSub: (SubtitleTrack) -> Unit,
    ) -> Unit,
) {
    val context = LocalContext.current
    val dataSourceFactory = remember {
        OkHttpDataSource.Factory(Http.playerClient).setUserAgent(Http.UA)
    }
    val extractorsFactory = remember {
        DefaultExtractorsFactory()
            .setConstantBitrateSeekingEnabled(true)
            .setConstantBitrateSeekingAlwaysEnabled(true)
    }
    val player = remember {
        ExoPlayer.Builder(context)
            .setMediaSourceFactory(DefaultMediaSourceFactory(dataSourceFactory, extractorsFactory))
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                    .setUsage(C.USAGE_MEDIA)
                    .build(),
                true,
            )
            .setHandleAudioBecomingNoisy(true)
            .build()
    }
    var latestTracks by remember { mutableStateOf<Tracks>(Tracks.EMPTY) }
    var lastRequestedAudioHint by remember { mutableStateOf<String?>(null) }

    // Updated-state delegates so long-lived player listeners/closures never capture stale params.
    val latestOnStateUpdate by rememberUpdatedState(onStateUpdate)
    val latestOnTracksChanged by rememberUpdatedState(onTracksChanged)
    val latestOnChaptersChanged by rememberUpdatedState(onChaptersChanged)
    val latestOnDecoderUnsupported by rememberUpdatedState(onDecoderUnsupported)
    val latestOnFatalError by rememberUpdatedState(onFatalError)
    val latestOnBindControls by rememberUpdatedState(onBindControls)
    val latestUrl by rememberUpdatedState(url)
    val latestIsHls by rememberUpdatedState(isHls)
    val latestSpeed by rememberUpdatedState(speed)

    LaunchedEffect(player) {
        latestOnBindControls(
            {
                runCatching {
                    if (player.isPlaying || (player.playWhenReady && player.playbackState == Player.STATE_BUFFERING)) player.pause() else player.play()
                }
            },
            { pos ->
                runCatching { player.seekTo(pos.coerceAtLeast(0L)) }
            },
            { spd ->
                if (spd.isFinite() && spd > 0f) {
                    runCatching { player.setPlaybackSpeed(spd) }
                }
            },
            { track, isAudio ->
                val trackType = if (isAudio) C.TRACK_TYPE_AUDIO else C.TRACK_TYPE_TEXT
                if (isAudio && track != null && !track.supported) {
                    // Unsupported audio codec (e.g. AC3/EAC3/DTS) -> hand off seamlessly to libmpv at current timestamp
                    lastRequestedAudioHint = track.langHint ?: track.label
                    latestOnDecoderUnsupported(lastRequestedAudioHint)
                } else if (track == null) {
                    player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                        .setTrackTypeDisabled(trackType, true)
                        .build()
                } else {
                    val grp = latestTracks.groups.getOrNull(track.exoGroupIndex)
                    if (grp != null && track.exoTrackIndex in 0 until grp.length) {
                        if (isAudio) lastRequestedAudioHint = track.langHint ?: track.label
                        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                            .setTrackTypeDisabled(trackType, false)
                            .clearOverridesOfType(trackType)
                            .addOverride(TrackSelectionOverride(grp.mediaTrackGroup, listOf(track.exoTrackIndex)))
                            .build()
                        if (isAudio) {
                            // Nudge seek slightly so demuxer reloads audio sample queue cleanly for the new track
                            val cur = player.currentPosition.coerceAtLeast(0L)
                            if (cur > 0L) player.seekTo(cur)
                        }
                    }
                }
            },
            { extSub ->
                val resumeAt = player.currentPosition.coerceAtLeast(0L)
                val mime = when {
                    extSub.url.contains(".vtt", true) -> MimeTypes.TEXT_VTT
                    extSub.url.contains(".ass", true) || extSub.url.contains(".ssa", true) -> MimeTypes.TEXT_SSA
                    else -> MimeTypes.APPLICATION_SUBRIP
                }
                val itemBuilder = Media3Item.Builder().setUri(latestUrl)
                if (latestIsHls) itemBuilder.setMimeType(MimeTypes.APPLICATION_M3U8)
                itemBuilder.setSubtitleConfigurations(
                    listOf(
                        Media3Item.SubtitleConfiguration.Builder(Uri.parse(extSub.url))
                            .setMimeType(mime)
                            .setLanguage(extSub.lang)
                            .setLabel("${extSub.lang.uppercase()} · ${extSub.source}")
                            .setSelectionFlags(C.SELECTION_FLAG_DEFAULT)
                            .build(),
                    ),
                )
                player.setMediaItem(itemBuilder.build(), resumeAt)
                player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                    .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                    .setPreferredTextLanguage(extSub.lang)
                    .build()
                player.prepare()
            },
        )
    }

    LaunchedEffect(player) {
        runCatching { player.setPlaybackSpeed(latestSpeed) }
    }

    LaunchedEffect(url) {
        val reqHeaders = buildMap {
            put("User-Agent", Http.UA)
            putAll(headers)
        }
        dataSourceFactory.setDefaultRequestProperties(reqHeaders)
        val builder = Media3Item.Builder().setUri(url)
        if (isHls) builder.setMimeType(MimeTypes.APPLICATION_M3U8)
        if (subtitles.isNotEmpty()) {
            val subConfigs = subtitles.map { sub ->
                val mime = when {
                    sub.url.contains(".vtt", true) -> MimeTypes.TEXT_VTT
                    sub.url.contains(".ass", true) || sub.url.contains(".ssa", true) -> MimeTypes.TEXT_SSA
                    else -> MimeTypes.APPLICATION_SUBRIP
                }
                Media3Item.SubtitleConfiguration.Builder(Uri.parse(sub.url))
                    .setMimeType(mime)
                    .setLanguage(sub.lang)
                    .setLabel(sub.lang.uppercase())
                    .build()
            }
            builder.setSubtitleConfigurations(subConfigs)
        }
        player.setMediaItem(builder.build())
        if (resumePositionMs > 5_000L) player.seekTo(resumePositionMs)
        player.prepare()
        player.playWhenReady = true
    }

    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                val intendedPlaying = player.isPlaying ||
                    (player.playWhenReady && playbackState == Player.STATE_BUFFERING)
                latestOnStateUpdate(
                    intendedPlaying,
                    playbackState == Player.STATE_BUFFERING,
                    player.currentPosition.coerceAtLeast(0L),
                    player.bufferedPosition.coerceAtLeast(0L),
                    player.duration.coerceAtLeast(0L),
                )
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                val intendedPlaying = player.isPlaying ||
                    (player.playWhenReady && player.playbackState == Player.STATE_BUFFERING)
                latestOnStateUpdate(
                    intendedPlaying,
                    player.playbackState == Player.STATE_BUFFERING,
                    player.currentPosition.coerceAtLeast(0L),
                    player.bufferedPosition.coerceAtLeast(0L),
                    player.duration.coerceAtLeast(0L),
                )
            }

            override fun onTracksChanged(tracks: Tracks) {
                latestTracks = tracks
                val list = mutableListOf<PlayerTrackInfo>()
                tracks.groups.forEachIndexed { gIdx, grp ->
                    if (grp.type == C.TRACK_TYPE_AUDIO || grp.type == C.TRACK_TYPE_TEXT) {
                        val isAudio = grp.type == C.TRACK_TYPE_AUDIO
                        for (tIdx in 0 until grp.length) {
                            val fmt = grp.getTrackFormat(tIdx)
                            val supported = grp.isTrackSupported(tIdx)
                            val label = listOfNotNull(
                                fmt.label?.takeIf { it.isNotBlank() },
                                fmt.language?.takeIf { it.isNotBlank() && it != "und" }?.uppercase(),
                            ).distinct().joinToString(" · ").ifBlank {
                                if (isAudio) "Audio ${tIdx + 1}" else "Subtitle ${tIdx + 1}"
                            }
                            list += PlayerTrackInfo(
                                id = "$gIdx:$tIdx",
                                label = label,
                                selected = grp.isTrackSelected(tIdx),
                                isAudio = isAudio,
                                supported = supported,
                                langHint = fmt.language?.takeIf { it.isNotBlank() && it != "und" } ?: label,
                                exoGroupIndex = gIdx,
                                exoTrackIndex = tIdx,
                            )
                        }
                    }
                }
                latestOnTracksChanged(list)
                runCatching {
                    val rawChapters = player.currentMediaItem?.mediaMetadata?.chapters.orEmpty().map { ch ->
                        PlayerChapter(
                            title = ch.title?.toString().orEmpty(),
                            startMs = ch.startTimeMs,
                            endMs = ch.endTimeMs,
                        )
                    }
                    latestOnChaptersChanged(
                        ChapterList.normalize(rawChapters, player.duration.coerceAtLeast(0L))
                    )
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                val cause = error.cause
                val msg = error.message.orEmpty()
                val isCodecCapError = cause is MediaCodecRenderer.DecoderInitializationException ||
                    error.errorCode == PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES ||
                    error.errorCode == PlaybackException.ERROR_CODE_DECODER_INIT_FAILED ||
                    error.errorCode == PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED ||
                    error.errorCode == PlaybackException.ERROR_CODE_DECODING_FAILED ||
                    error.errorCode == PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED ||
                    error.errorCode == PlaybackException.ERROR_CODE_AUDIO_TRACK_WRITE_FAILED ||
                    msg.contains("NO_EXCEEDS_CAPABILITIES", ignoreCase = true) ||
                    msg.contains("Decoder init failed", ignoreCase = true)

                if (isCodecCapError) {
                    latestOnDecoderUnsupported(lastRequestedAudioHint)
                } else {
                    latestOnFatalError("${error.errorCodeName}: ${error.message ?: "Playback error"}")
                }
            }
        }
        player.addListener(listener)
        onDispose {
            player.removeListener(listener)
            player.release()
        }
    }

    LaunchedEffect(player) {
        while (true) {
            // Player may be released concurrently on dispose; a poll tick must never crash.
            runCatching {
                val intendedPlaying = player.isPlaying ||
                    (player.playWhenReady && player.playbackState == Player.STATE_BUFFERING)
                latestOnStateUpdate(
                    intendedPlaying,
                    player.playbackState == Player.STATE_BUFFERING,
                    player.currentPosition.coerceAtLeast(0L),
                    player.bufferedPosition.coerceAtLeast(0L),
                    player.duration.coerceAtLeast(0L),
                )
            }
            delay(500L)
        }
    }

    AndroidView(
        factory = { ctx ->
            ((LayoutInflater.from(ctx).inflate(R.layout.flux_texture_player_view, null, false) as? PlayerView) ?: PlayerView(ctx)).apply {
                useController = false
                isClickable = false
                isFocusable = false
                layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                this.player = player
            }
        },
        update = { pv ->
            pv.resizeMode = resizeMode
            pv.subtitleView?.apply {
                setFixedTextSize(TypedValue.COMPLEX_UNIT_SP, subtitleStyle.fontSizeSp)
                setBottomPaddingFraction((subtitleStyle.bottomPaddingDp / 360f).coerceIn(0.03f, 0.25f))
                val bgColor = android.graphics.Color.argb((subtitleStyle.backgroundOpacity * 255).toInt(), 0, 0, 0)
                val edgeType = when (subtitleStyle.edgeStyle) {
                    SubtitleEdgeStyle.DROP_SHADOW -> CaptionStyleCompat.EDGE_TYPE_DROP_SHADOW
                    SubtitleEdgeStyle.OUTLINE -> CaptionStyleCompat.EDGE_TYPE_OUTLINE
                    SubtitleEdgeStyle.NONE -> CaptionStyleCompat.EDGE_TYPE_NONE
                }
                val baseTf = when (subtitleStyle.fontStyle) {
                    SubtitleFontStyle.SERIF -> Typeface.SERIF
                    SubtitleFontStyle.MONOSPACE -> Typeface.MONOSPACE
                    else -> Typeface.DEFAULT
                }
                val tf = if (subtitleStyle.bold || subtitleStyle.fontStyle == SubtitleFontStyle.SANS_BOLD) {
                    Typeface.create(baseTf, Typeface.BOLD)
                } else {
                    baseTf
                }
                setStyle(
                    CaptionStyleCompat(
                        subtitleStyle.textColorHex.toInt(),
                        bgColor,
                        android.graphics.Color.TRANSPARENT,
                        edgeType,
                        android.graphics.Color.BLACK,
                        tf,
                    ),
                )
            }
        },
        modifier = Modifier.fillMaxSize(),
    )
}

@Composable
private fun MpvEngineView(
    url: String,
    headers: Map<String, String>,
    subtitles: List<SubtitleTrack>,
    subtitleStyle: SubtitleStyleConfig,
    subDelaySec: Double,
    playerAudioConfig: PlayerAudioConfig,
    resumePositionMs: Long,
    preferredAudioHint: String?,
    activeExternalSub: SubtitleTrack?,
    resizeMode: Int,
    speed: Float,
    onStateUpdate: (playing: Boolean, buffering: Boolean, posMs: Long, durMs: Long) -> Unit,
    onTracksChanged: (List<PlayerTrackInfo>) -> Unit,
    onChaptersChanged: (List<PlayerChapter>) -> Unit,
    onError: (String) -> Unit,
    onBindControls: (
        togglePlay: () -> Unit,
        seekTo: (Long) -> Unit,
        setSpeed: (Float) -> Unit,
        selectTrack: (PlayerTrackInfo?, Boolean) -> Unit,
        selectExternalSub: (SubtitleTrack) -> Unit,
    ) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val hostView = remember { FluxMpvHostView(context) }
    val pendingResumeSec = remember(url) { if (resumePositionMs > 5_000L) resumePositionMs / 1000.0 else 0.0 }

    // Updated-state delegates so the long-lived MPV observer never captures stale params.
    val latestOnStateUpdate by rememberUpdatedState(onStateUpdate)
    val latestOnTracksChanged by rememberUpdatedState(onTracksChanged)
    val latestOnChaptersChanged by rememberUpdatedState(onChaptersChanged)
    val latestOnError by rememberUpdatedState(onError)
    val latestOnBindControls by rememberUpdatedState(onBindControls)
    val latestPreferredAudioHint by rememberUpdatedState(preferredAudioHint)
    val latestActiveExternalSub by rememberUpdatedState(activeExternalSub)
    val latestPendingResumeSec by rememberUpdatedState(pendingResumeSec)
    val latestSpeed by rememberUpdatedState(speed)
    var seekedInitial by remember { mutableStateOf(false) }

    LaunchedEffect(url) { seekedInitial = false }

    val mpvAudioManager = remember(context) { context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager } ?: return
    val legacyFocusListener = remember { AudioManager.OnAudioFocusChangeListener { } }
    var audioFocusRequest by remember { mutableStateOf<AudioFocusRequest?>(null) }

    @Suppress("DEPRECATION")
    fun requestAudioFocus() {
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val request = audioFocusRequest ?: AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                    .setAudioAttributes(
                        android.media.AudioAttributes.Builder()
                            .setUsage(android.media.AudioAttributes.USAGE_MEDIA)
                            .setContentType(android.media.AudioAttributes.CONTENT_TYPE_MOVIE)
                            .build(),
                    )
                    .setOnAudioFocusChangeListener { }
                    .build()
                    .also { audioFocusRequest = it }
                mpvAudioManager.requestAudioFocus(request)
            } else {
                mpvAudioManager.requestAudioFocus(legacyFocusListener, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN)
            }
        }
    }

    @Suppress("DEPRECATION")
    fun abandonAudioFocus() {
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                audioFocusRequest?.let { mpvAudioManager.abandonAudioFocusRequest(it) }
            } else {
                mpvAudioManager.abandonAudioFocus(legacyFocusListener)
            }
        }
    }

    DisposableEffect(hostView) {
        var paused = false
        var buffering = true
        var posMs = resumePositionMs
        var durMs = 0L

        val observer = object : MPV.EventObserver {
            override fun eventProperty(property: String) {}
            override fun eventProperty(property: String, value: Long) {}
            override fun eventProperty(property: String, value: String) {}
            override fun eventProperty(property: String, value: MPVNode) {}

            override fun eventProperty(property: String, value: Boolean) {
                when (property) {
                    "pause" -> paused = value
                    "paused-for-cache" -> buffering = value
                }
                scope.launch(Dispatchers.Main) {
                    latestOnStateUpdate(!paused, buffering, posMs, durMs)
                }
            }

            override fun eventProperty(property: String, value: Double) {
                when (property) {
                    "time-pos" -> posMs = if (value.isFinite()) (value * 1000.0).toLong().coerceAtLeast(0L) else posMs
                    "duration" -> durMs = if (value.isFinite()) (value * 1000.0).toLong().coerceAtLeast(0L) else durMs
                }
                scope.launch(Dispatchers.Main) {
                    latestOnStateUpdate(!paused, buffering, posMs, durMs)
                }
            }

            override fun event(eventId: Int, data: MPVNode) {
                when (eventId) {
                    MPV.mpvEvent.MPV_EVENT_FILE_LOADED -> {
                        buffering = false
                        requestAudioFocus()
                        if (latestPendingResumeSec > 5.0 && !seekedInitial) {
                            seekedInitial = true
                            hostView.seekSec(latestPendingResumeSec)
                        }
                        if (latestSpeed > 0f) {
                            hostView.setSpeed(latestSpeed.toDouble())
                        }
                        val audioHint = latestPreferredAudioHint
                        if (!audioHint.isNullOrBlank()) {
                            val matchingAudio = hostView.readTracks().firstOrNull { trk ->
                                trk.isAudio && (
                                    trk.label.contains(audioHint, ignoreCase = true) ||
                                        trk.langHint?.contains(audioHint, ignoreCase = true) == true
                                    )
                            }
                            if (matchingAudio != null) {
                                hostView.setAudioTrack(matchingAudio.id) { updated ->
                                    scope.launch(Dispatchers.Main) { latestOnTracksChanged(updated) }
                                }
                            }
                        }
                        val extSub = latestActiveExternalSub
                        if (extSub != null) {
                            hostView.addExternalSubtitle(extSub) { updated ->
                                scope.launch(Dispatchers.Main) { latestOnTracksChanged(updated) }
                            }
                        }
                        val loadedDurMs = runCatching { hostView.mpv.getPropertyDouble("duration") ?: 0.0 }
                            .getOrDefault(0.0)
                            .let { if (it.isFinite()) it * 1000.0 else 0.0 }
                            .toLong().coerceAtLeast(0L)
                        if (loadedDurMs > 0L) durMs = loadedDurMs
                        val extracted = hostView.readTracks()
                        val loadedChapters = hostView.readChapters(durMs)
                        scope.launch(Dispatchers.Main) {
                            latestOnTracksChanged(extracted)
                            latestOnChaptersChanged(loadedChapters)
                            latestOnStateUpdate(!paused, false, posMs, durMs)
                        }
                    }
                    MPV.mpvEvent.MPV_EVENT_END_FILE -> {
                        val reasonInt = runCatching { data.get("reason")?.asInt()?.toInt() }.getOrNull()
                        val reasonStr = runCatching { data.get("reason")?.asString() ?: data.toString() }.getOrDefault("")
                        val errCode = runCatching { data.get("error")?.asInt()?.toInt() }.getOrNull()
                        val isError = reasonInt == 4 || (errCode != null && errCode < 0) || reasonStr.contains("error", ignoreCase = true)
                        if (isError) {
                            val detail = errCode?.let { runCatching { hostView.mpv.errorString(it) }.getOrNull() }
                            val msg = if (!detail.isNullOrBlank()) "libmpv: $detail" else "libmpv could not play this stream"
                            scope.launch(Dispatchers.Main) {
                                latestOnError(msg)
                            }
                        }
                    }
                }
            }
        }

        runCatching { hostView.mpv.addObserver(observer) }
        latestOnBindControls(
            { hostView.togglePause() },
            { targetMs -> hostView.seekSec(targetMs / 1000.0) },
            { spd -> hostView.setSpeed(spd.toDouble()) },
            { track, isAudio ->
                if (isAudio) {
                    if (track != null) {
                        hostView.setAudioTrack(track.id) { updated ->
                            scope.launch(Dispatchers.Main) { latestOnTracksChanged(updated) }
                        }
                    }
                } else {
                    hostView.setSubtitleTrack(track?.id ?: "no") { updated ->
                        scope.launch(Dispatchers.Main) { latestOnTracksChanged(updated) }
                    }
                }
            },
            { extSub ->
                hostView.addExternalSubtitle(extSub) { updated ->
                    scope.launch(Dispatchers.Main) { latestOnTracksChanged(updated) }
                }
            },
        )

        onDispose {
            abandonAudioFocus()
            runCatching { hostView.mpv.removeObserver(observer) }
            hostView.releaseMpv()
        }
    }

    LaunchedEffect(hostView, url) {
        hostView.loadUrl(url, headers, subtitles)
        // Fallback poll so durationMs & positionMs stay populated on streams where initial property events race setup
        while (true) {
            delay(500L)
            val snap = hostView.readTimingSnapshot()
            if (snap != null) {
                latestOnStateUpdate(!snap.paused, snap.buffering, snap.posMs, snap.durMs)
            }
        }
    }

    LaunchedEffect(resizeMode) {
        hostView.applyResizeMode(resizeMode)
    }

    LaunchedEffect(subtitleStyle) {
        hostView.applySubtitleStyle(subtitleStyle)
    }

    LaunchedEffect(playerAudioConfig) {
        hostView.applyAudioConfig(playerAudioConfig)
    }

    LaunchedEffect(subDelaySec) {
        hostView.setSubtitleDelay(subDelaySec)
    }

    AndroidView(
        factory = { hostView },
        modifier = Modifier.fillMaxSize(),
    )
}

private data class MpvTimingSnapshot(
    val paused: Boolean,
    val buffering: Boolean,
    val posMs: Long,
    val durMs: Long,
)

private class FluxMpvHostView(context: Context) : FrameLayout(context) {
    val mpv: MPV = MPV(context)
    private val dispatcher = Executors.newSingleThreadExecutor { r ->
        Thread(r, "FluxMpv").apply { isDaemon = true }
    }.asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val surfaceReady = CompletableDeferred<Unit>()
    private val released = AtomicBoolean(false)
    private var pausedState = false
    private var attachedSurface: Surface? = null

    init {
        runCatching {
            mpv.setConfigDir(context.filesDir.path)
            mpv.setCacheDir(context.cacheDir.path)
            mpv.setOptionString("vo", "gpu")
            mpv.setOptionString("hwdec", "auto-copy")
            mpv.setOptionString("ao", "audiotrack,opensles")
            mpv.setOptionString("audio-channels", "stereo")
            mpv.setOptionString("ytdl", "no")
            mpv.setOptionString("tls-verify", "no")
            mpv.setOptionString("force-window", "no")
            mpv.setOptionString("idle", "once")
            mpv.setPropertyBoolean("keep-open", true)
            mpv.observeProperty("pause", MPV.mpvFormat.MPV_FORMAT_FLAG)
            mpv.observeProperty("paused-for-cache", MPV.mpvFormat.MPV_FORMAT_FLAG)
            mpv.observeProperty("time-pos", MPV.mpvFormat.MPV_FORMAT_DOUBLE)
            mpv.observeProperty("duration", MPV.mpvFormat.MPV_FORMAT_DOUBLE)
        }

        // TextureView renders via GPU into Compose GraphicsLayer so Liquid Glass refracts live video frames
        val textureView = TextureView(context).apply {
            isOpaque = false
            isClickable = false
            isFocusable = false
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
            surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                override fun onSurfaceTextureAvailable(st: SurfaceTexture, width: Int, height: Int) {
                    val surf = runCatching { Surface(st) }.getOrNull() ?: return
                    attachedSurface = surf
                    exec {
                        mpv.attachSurface(surf)
                        mpv.setOptionString("force-window", "yes")
                        mpv.setPropertyString("vo", "gpu")
                        mpv.setPropertyString("android-surface-size", "${width}x$height")
                        surfaceReady.complete(Unit)
                    }
                }

                override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, width: Int, height: Int) {
                    exec { mpv.setPropertyString("android-surface-size", "${width}x$height") }
                }

                override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                    val surf = attachedSurface
                    attachedSurface = null
                    exec {
                        runCatching {
                            mpv.setPropertyString("vo", "null")
                            mpv.setPropertyString("force-window", "no")
                            mpv.detachSurface()
                        }
                    }
                    // Returning false transfers SurfaceTexture ownership to us: release it
                    // (and the wrapping Surface) only after the queued detach has run.
                    Handler(Looper.getMainLooper()).postDelayed({
                        runCatching { surf?.release() }
                        runCatching { st.release() }
                    }, 150L)
                    return false
                }

                override fun onSurfaceTextureUpdated(st: SurfaceTexture) = Unit
            }
        }
        addView(textureView)
    }

    private fun exec(block: () -> Unit) {
        if (released.get()) return
        runCatching {
            scope.launch {
                if (!released.get()) runCatching(block).onFailure { Log.w("FluxMpv", "op failed", it) }
            }
        }.onFailure { Log.w("FluxMpv", "exec dispatch failed", it) }
    }

    fun readTimingSnapshot(): MpvTimingSnapshot? {
        if (released.get()) return null
        return runCatching {
            val posSec = mpv.getPropertyDouble("time-pos") ?: 0.0
            val durSec = mpv.getPropertyDouble("duration") ?: 0.0
            val pos = (if (posSec.isFinite()) posSec * 1000.0 else 0.0).toLong().coerceAtLeast(0L)
            val dur = (if (durSec.isFinite()) durSec * 1000.0 else 0.0).toLong().coerceAtLeast(0L)
            val paused = mpv.getPropertyBoolean("pause") == true
            val cache = mpv.getPropertyBoolean("paused-for-cache") == true
            MpvTimingSnapshot(paused = paused, buffering = cache, posMs = pos, durMs = dur)
        }.getOrNull()
    }

    suspend fun loadUrl(url: String, headers: Map<String, String>, subtitles: List<SubtitleTrack> = emptyList()) {
        surfaceReady.await()
        exec {
            val ua = headers.entries.firstOrNull { it.key.equals("User-Agent", true) }?.value ?: Http.UA
            mpv.setPropertyString("user-agent", ua)
            val others = headers.filterKeys { !it.equals("User-Agent", true) }
                .map { (k, v) -> "$k: ${v.replace(",", "\\,")}" }
                .joinToString(",")
            mpv.setPropertyString("http-header-fields", others)
            mpv.setPropertyBoolean("pause", false)
            pausedState = false
            mpv.command("loadfile", url, "replace")
            subtitles.forEachIndexed { idx, sub ->
                val flag = if (idx == 0) "select" else "auto"
                mpv.command("sub-add", sub.url, flag, sub.lang.uppercase(), sub.lang)
            }
        }
    }

    fun readTracks(): List<PlayerTrackInfo> {
        if (released.get()) return emptyList()
        return runCatching {
            val count = (mpv.getPropertyInt("track-list/count") ?: 0).coerceIn(0, 128)
            buildList {
                for (i in 0 until count) {
                    val type = mpv.getPropertyString("track-list/$i/type").orEmpty()
                    if (type != "audio" && type != "sub") continue
                    val id = mpv.getPropertyInt("track-list/$i/id")?.toString() ?: continue
                    val title = mpv.getPropertyString("track-list/$i/title")?.takeIf { it.isNotBlank() }
                    val lang = mpv.getPropertyString("track-list/$i/lang")?.takeIf { it.isNotBlank() }?.uppercase()
                    val selected = mpv.getPropertyBoolean("track-list/$i/selected") == true
                    val externalFilename = mpv.getPropertyString("track-list/$i/external-filename")?.takeIf { it.isNotBlank() }
                    val label = listOfNotNull(title, lang).distinct().joinToString(" · ")
                        .ifBlank { if (type == "audio") "Audio #$id" else "Subtitle #$id" }
                    add(
                        PlayerTrackInfo(
                            id = id,
                            label = label,
                            selected = selected,
                            isAudio = type == "audio",
                            langHint = lang ?: title,
                            externalSub = externalFilename?.let {
                                SubtitleTrack(url = it, lang = (lang ?: "und").lowercase(Locale.US), source = "External")
                            },
                        ),
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    fun setAudioTrack(id: String, onUpdated: (List<PlayerTrackInfo>) -> Unit = {}) = exec {
        if (readTracks().any { it.isAudio && it.id == id }) {
            val intId = id.toIntOrNull()
            if (intId != null) {
                mpv.setPropertyInt("aid", intId)
            } else {
                mpv.setPropertyString("aid", id)
            }
            runCatching { mpv.command("seek", "0", "relative") }
        }
        onUpdated(readTracks())
    }

    fun setSubtitleTrack(id: String, onUpdated: (List<PlayerTrackInfo>) -> Unit = {}) = exec {
        if (id == "no" || readTracks().any { !it.isAudio && it.id == id }) {
            val intId = id.toIntOrNull()
            if (intId != null) {
                mpv.setPropertyInt("sid", intId)
            } else {
                mpv.setPropertyString("sid", id)
            }
        }
        onUpdated(readTracks())
    }

    fun addExternalSubtitle(sub: SubtitleTrack, onUpdated: (List<PlayerTrackInfo>) -> Unit = {}) = exec {
        if (sub.url.isNotBlank() && readTracks().none { it.externalSub?.url == sub.url }) {
            mpv.command("sub-add", sub.url, "select", "${sub.lang.uppercase()} · ${sub.source}", sub.lang)
        }
        onUpdated(readTracks())
    }

    fun setSubtitleDelay(delaySec: Double) = exec {
        mpv.setPropertyDouble("sub-delay", delaySec)
    }

    fun applyAudioConfig(config: PlayerAudioConfig) = exec {
        mpv.setPropertyDouble("audio-delay", config.delaySec)
        mpv.setPropertyString(
            "af",
            if (config.nightMode) "dynaudnorm=f=250:g=15:p=0.95:m=30:s=1" else ""
        )
    }

    fun readChapters(durationMs: Long): List<PlayerChapter> {
        val raw = mutableListOf<PlayerChapter>()
        runCatching {
            val count = (mpv.getPropertyInt("chapter-list/count") ?: 0)
                .takeIf { it > 0 }
                ?: (mpv.getPropertyInt("chapters") ?: 0)
            for (i in 0 until count) {
                val startSec = mpv.getPropertyDouble("chapter-list/$i/time") ?: continue
                if (!startSec.isFinite()) continue
                val title = mpv.getPropertyString("chapter-list/$i/title").orEmpty()
                raw += PlayerChapter(
                    title = title,
                    startMs = (startSec * 1000.0).toLong().coerceAtLeast(0L),
                    endMs = 0L,
                )
            }
        }
        if (raw.isEmpty()) {
            val text = runCatching { mpv.getPropertyString("chapter-list") }.getOrNull().orEmpty()
            if (text.isNotBlank()) {
                raw += ChapterList.parseMpvChapterListText(text)
            }
        }
        val effectiveDurationMs = if (durationMs > 0L) {
            durationMs
        } else {
            runCatching { (mpv.getPropertyDouble("duration") ?: 0.0) * 1000.0 }
                .getOrDefault(0.0)
                .toLong()
                .coerceAtLeast(0L)
        }
        return ChapterList.normalize(raw, effectiveDurationMs)
    }

    fun applySubtitleStyle(style: SubtitleStyleConfig) = exec {
        mpv.setPropertyDouble("sub-font-size", (style.fontSizeSp * 2.25).coerceIn(24.0, 90.0))
        val rgb = style.textColorHex and 0xFFFFFFL
        mpv.setPropertyString("sub-color", String.format(Locale.US, "#FF%06X", rgb))
        val bgAlpha = (style.backgroundOpacity * 255).toInt().coerceIn(0, 255)
        mpv.setPropertyString("sub-back-color", String.format(Locale.US, "#%02X000000", bgAlpha))
        mpv.setPropertyBoolean("sub-bold", style.bold)
        mpv.setPropertyString("sub-fonts", when (style.fontStyle) {
            SubtitleFontStyle.SERIF -> "serif"
            SubtitleFontStyle.MONOSPACE -> "monospace"
            else -> "sans-serif"
        })
        mpv.setPropertyDouble("sub-border-size", if (style.edgeStyle == SubtitleEdgeStyle.NONE) 0.0 else 2.4)
        mpv.setPropertyDouble("sub-shadow-offset", if (style.edgeStyle == SubtitleEdgeStyle.DROP_SHADOW) 2.2 else 0.0)
        mpv.setPropertyInt("sub-margin-y", style.bottomPaddingDp.toInt().coerceIn(10, 120))
    }

    fun togglePause() {
        pausedState = !pausedState
        exec { mpv.setPropertyBoolean("pause", pausedState) }
    }

    fun seekSec(sec: Double) {
        if (!sec.isFinite()) return
        exec { mpv.command("seek", sec.coerceAtLeast(0.0).toString(), "absolute") }
    }

    fun setSpeed(speed: Double) {
        if (!speed.isFinite() || speed <= 0.0) return
        exec { mpv.setPropertyDouble("speed", speed) }
    }

    fun applyResizeMode(mode: Int) {
        exec {
            when (mode) {
                AspectRatioFrameLayout.RESIZE_MODE_ZOOM -> {
                    mpv.setPropertyDouble("panscan", 1.0)
                    mpv.setPropertyString("keepaspect", "yes")
                }
                AspectRatioFrameLayout.RESIZE_MODE_FILL -> {
                    mpv.setPropertyDouble("panscan", 0.0)
                    mpv.setPropertyString("keepaspect", "no")
                }
                else -> {
                    mpv.setPropertyDouble("panscan", 0.0)
                    mpv.setPropertyString("keepaspect", "yes")
                }
            }
        }
    }

    fun releaseMpv() {
        if (!released.compareAndSet(false, true)) return
        surfaceReady.cancel()
        runCatching {
            scope.launch {
                try {
                    runCatching { mpv.detachSurface() }
                    runCatching { mpv.close() }
                } finally {
                    dispatcher.close()
                }
            }
        }
    }
}

private fun formatTime(ms: Long): String {
    if (ms <= 0L) return "0:00"
    val totalSec = ms / 1000L
    val h = totalSec / 3600L
    val m = (totalSec % 3600L) / 60L
    val s = totalSec % 60L
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}
