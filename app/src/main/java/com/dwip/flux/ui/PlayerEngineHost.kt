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
import com.lapcevichme.ambientlight.compose.AmbientLightContainer
import com.lapcevichme.ambientlight.compose.rememberAmbientLightState
import androidx.compose.ui.graphics.Color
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
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.MutableLongState
import androidx.compose.runtime.MutableFloatState

@Composable
internal fun PlayerEngineHost(
    glassCaptureActive: Boolean,
    glassBackdrop: com.kashif_e.backdrop.backdrops.LayerBackdrop,
    activeEngineState: MutableState<ActiveEngine>,
    currentOption: StreamOption,
    allSubtitles: List<SubtitleTrack>,
    subtitleStyle: SubtitleStyleConfig,
    subDelaySecState: MutableState<Double>,
    playerAudioConfig: PlayerAudioConfig,
    ambientLightEnabled: Boolean,
    resizeModeState: MutableIntState,
    speedState: MutableFloatState,
    playIntentState: MutableState<Boolean>,
    playIntentChangedAtMsState: MutableLongState,
    lanCastUi: LanCastUiState,
    positionMsState: MutableLongState,
    preferredAudioHintState: MutableState<String?>,
    isPlayingState: MutableState<Boolean>,
    isBufferingState: MutableState<Boolean>,
    lastReportedPosMsState: MutableState<Long?>,
    lastProgressAtMsState: MutableLongState,
    firedStallKeyState: MutableState<String?>,
    firedStallPosMsState: MutableLongState,
    firedStallAtMsState: MutableLongState,
    bufferedMsState: MutableLongState,
    durationMsState: MutableLongState,
    lastSavedProgressPosMsState: MutableState<Long?>,
    tracksState: MutableState<List<PlayerTrackInfo>>,
    chaptersState: MutableState<List<PlayerChapter>>,
    selectedVideoFormatState: MutableState<SelectedVideoFormat?>,
    playerErrorState: MutableState<String?>,
    togglePlayPauseState: MutableState<() -> Unit>,
    seekToFnState: MutableState<(Long) -> Unit>,
    setSpeedFnState: MutableState<(Float) -> Unit>,
    selectTrackFnState: MutableState<(PlayerTrackInfo?, Boolean) -> Unit>,
    selectExternalSubFnState: MutableState<(SubtitleTrack) -> Unit>,
    setPausedFnState: MutableState<(Boolean) -> Unit>,
    activeExternalSubState: MutableState<SubtitleTrack?>,
    acceptReportedPosition: (Long, Boolean) -> Boolean,
    resetStallWatchdog: () -> Unit,
    handleEngineFatalError: (String) -> Unit,
    session: PlayerSession,
    onSaveProgress: (MediaItem, Long, Long, String?) -> Unit,
    onDecoderUnsupportedAudioHint: (String?) -> Unit = {},
) {
    var activeEngine by activeEngineState
    var isPlaying by isPlayingState
    var playIntent by playIntentState
    var playIntentChangedAtMs by playIntentChangedAtMsState
    var isBuffering by isBufferingState
    var positionMs by positionMsState
    var preferredAudioHint by preferredAudioHintState
    var lastReportedPosMs by lastReportedPosMsState
    var lastProgressAtMs by lastProgressAtMsState
    var firedStallKey by firedStallKeyState
    var firedStallPosMs by firedStallPosMsState
    var firedStallAtMs by firedStallAtMsState
    var bufferedMs by bufferedMsState
    var durationMs by durationMsState
    var lastSavedProgressPosMs by lastSavedProgressPosMsState
    var tracks by tracksState
    var chapters by chaptersState
    var selectedVideoFormat by selectedVideoFormatState
    // Stable display aspect for PlayerView sizing: updated ONLY by onVideoSizeChanged
    // (display aspect incl. pixelWidthHeightRatio), never by onVideoFormatChanged
    // (coded track size). Mixing the two made the player jump between 16:9 and
    // 2.39:1 whenever an adaptive format event fired.
    var displayAspect by remember { mutableFloatStateOf(16f / 9f) }
    fun commitDisplayAspect(w: Int, h: Int) {
        if (w <= 0 || h <= 0) return
        val next = w.toFloat() / h.toFloat()
        if (next in 0.3f..4f && kotlin.math.abs(next - displayAspect) > 0.05f) {
            displayAspect = next
        }
    }
    var playerError by playerErrorState
    var togglePlayPause by togglePlayPauseState
    var seekToFn by seekToFnState
    var setSpeedFn by setSpeedFnState
    var selectTrackFn by selectTrackFnState
    var selectExternalSubFn by selectExternalSubFnState
    var setPausedFn by setPausedFnState
    var activeExternalSub by activeExternalSubState
    var subDelaySec by subDelaySecState
    var resizeMode by resizeModeState
    var speed by speedState

    val appearance = LocalAppearance.current
    val ambientState = rememberAmbientLightState(
        initialEnabled = true,
        initialDetectLetterbox = true,
        initialDetectPillarbox = true,
        initialSpreadLimit = 0.65f,
        initialBlur = 38f,
        initialVibrance = 0.35f,
        initialFlickerReduction = 35,
        initialIsOledMode = false,
        initialDirectionalBlur = true,
    )
    LaunchedEffect(ambientLightEnabled, lanCastUi.running, lanCastUi.pcConnected, lanCastUi.pcPlaying,
        appearance.ambientBrightness, appearance.ambientSensitivity) {
        ambientState.isEnabled = ambientLightEnabled &&
            !(lanCastUi.running && lanCastUi.pcConnected && lanCastUi.pcPlaying)
        ambientState.brightness = 0.35f + (appearance.ambientBrightness.coerceIn(0f, 100f) / 100f) * 1.35f
        // Higher sensitivity = snappier reaction (less temporal smoothing).
        ambientState.flickerReduction = ((1f - appearance.ambientSensitivity.coerceIn(0f, 100f) / 100f) * 70f).toInt()
    }

    AmbientLightContainer(
        state = ambientState,
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .then(if (glassCaptureActive) Modifier.layerBackdrop(glassBackdrop) else Modifier),
    ) { backdropView ->
            if (activeEngine == ActiveEngine.EXO) {
                ExoEngineView(
                    ambientBackdrop = backdropView,
                    videoAspect = displayAspect,
                    url = currentOption.url,
                    isHls = currentOption.isHls,
                    headers = currentOption.headers,
                    subtitles = allSubtitles,
                    subtitleStyle = subtitleStyle,
                    resumePositionMs = positionMs,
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
                    onVideoSizeChanged = { w, h ->
                        commitDisplayAspect(w, h)
                    },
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
                    ambientBackdrop = backdropView,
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
                    onVideoSizeChanged = { w, h ->
                        commitDisplayAspect(w, h)
                    },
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
}
