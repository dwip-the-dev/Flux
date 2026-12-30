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
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.MutableLongState
import androidx.compose.runtime.MutableFloatState

@Composable
internal fun PlayerTimers(
    currentOption: StreamOption,
    positionMsState: MutableLongState,
    isPlayingState: MutableState<Boolean>,
    isBufferingState: MutableState<Boolean>,
    playIntentState: MutableState<Boolean>,
    playerErrorState: MutableState<String?>,
    controlsLockedState: MutableState<Boolean>,
    showStillWatchingState: MutableState<Boolean>,
    stillWatchingAccumMsState: MutableLongState,
    stillWatchingPromptedState: MutableState<Boolean>,
    sleepTimerMinutesState: MutableIntState,
    sleepTimerAccumMsState: MutableLongState,
    showSleepTimerPickerState: MutableState<Boolean>,
    showTrackPickerState: MutableState<Boolean>,
    showSleepEndedChipState: MutableState<Boolean>,
    showControlsState: MutableState<Boolean>,
    controlsInteractionTickState: MutableIntState,
    lastProgressAtMsState: MutableLongState,
    firedStallKeyState: MutableState<String?>,
    firedStallPosMsState: MutableLongState,
    firedStallAtMsState: MutableLongState,
    session: PlayerSession,
    handleEngineFatalError: (String) -> Unit,
    applyPausedIntent: (Boolean) -> Unit,
) {
    var positionMs by positionMsState
    var isPlaying by isPlayingState
    var isBuffering by isBufferingState
    var playIntent by playIntentState
    var playerError by playerErrorState
    var controlsLocked by controlsLockedState
    var showStillWatching by showStillWatchingState
    var stillWatchingAccumMs by stillWatchingAccumMsState
    var stillWatchingPrompted by stillWatchingPromptedState
    var sleepTimerMinutes by sleepTimerMinutesState
    var sleepTimerAccumMs by sleepTimerAccumMsState
    var showSleepTimerPicker by showSleepTimerPickerState
    var showTrackPicker by showTrackPickerState
    var showSleepEndedChip by showSleepEndedChipState
    var showControls by showControlsState
    var controlsInteractionTick by controlsInteractionTickState
    var lastProgressAtMs by lastProgressAtMsState
    var firedStallKey by firedStallKeyState
    var firedStallPosMs by firedStallPosMsState
    var firedStallAtMs by firedStallAtMsState

    val latestSession by rememberUpdatedState(session)
    val latestHandleEngineFatalError by rememberUpdatedState(handleEngineFatalError)
    val latestApplyPausedIntent by rememberUpdatedState(applyPausedIntent)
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

}
