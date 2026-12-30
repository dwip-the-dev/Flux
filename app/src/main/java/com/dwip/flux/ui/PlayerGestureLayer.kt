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
internal fun PlayerGestureLayer(
    maxVolume: Int,
    controlsLockedState: MutableState<Boolean>,
    showServerPickerState: MutableState<Boolean>,
    showTrackPickerState: MutableState<Boolean>,
    showChaptersState: MutableState<Boolean>,
    showStreamInfoState: MutableState<Boolean>,
    showSleepTimerPickerState: MutableState<Boolean>,
    showStillWatchingState: MutableState<Boolean>,
    playerErrorState: MutableState<String?>,
    showControlsState: MutableState<Boolean>,
    brightnessLevelState: MutableFloatState,
    volumeLevelState: MutableFloatState,
    gestureHudIsBrightnessState: MutableState<Boolean>,
    gestureHudVisibleState: MutableState<Boolean>,
    gestureHudValueState: MutableFloatState,
    startHoldSpeed: () -> Unit,
    stopHoldSpeed: () -> Unit,
    performEscalatingSkip: (Int) -> Unit,
    maybeAutoEnableSubtitles: (Long, Boolean) -> Unit,
    activity: Activity?,
    audioManager: AudioManager,
    controlsInteractionTickState: MutableIntState,
) {
    var controlsLocked by controlsLockedState
    var showServerPicker by showServerPickerState
    var showTrackPicker by showTrackPickerState
    var showChapters by showChaptersState
    var showStreamInfo by showStreamInfoState
    var showSleepTimerPicker by showSleepTimerPickerState
    var showStillWatching by showStillWatchingState
    var playerError by playerErrorState
    var showControls by showControlsState
    var brightnessLevel by brightnessLevelState
    var volumeLevel by volumeLevelState
    var gestureHudIsBrightness by gestureHudIsBrightnessState
    var gestureHudVisible by gestureHudVisibleState
    var gestureHudValue by gestureHudValueState
    var controlsInteractionTick by controlsInteractionTickState

    val latestMaxVolume by rememberUpdatedState(maxVolume)
    val latestControlsLocked by rememberUpdatedState(controlsLocked)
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

}
