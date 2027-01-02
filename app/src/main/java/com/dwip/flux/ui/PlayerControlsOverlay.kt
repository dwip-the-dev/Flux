@file:Suppress("DEPRECATION")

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
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.MutableLongState
import androidx.compose.runtime.MutableFloatState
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
import com.dwip.flux.data.TorrentStats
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
internal fun PlayerControlsOverlay(
    activeEngineState: MutableState<ActiveEngine>,
    activeExternalSubState: MutableState<SubtitleTrack?>,
    allSubtitles: List<SubtitleTrack>,
    auddApiToken: String,
    bufferedMsState: MutableLongState,
    chaptersState: MutableState<List<PlayerChapter>>,
    controlsInteractionTickState: MutableIntState,
    controlsLockedState: MutableState<Boolean>,
    currentOption: StreamOption,
    cycleEngine: (fromErrorOverlay: Boolean) -> Unit,
    durationMsState: MutableLongState,
    holdSpeedActiveState: MutableState<Boolean>,
    identifiedSongState: MutableState<IdentifiedSong?>,
    isBufferingState: MutableState<Boolean>,
    isPlayingState: MutableState<Boolean>,
    isScrubbingState: MutableState<Boolean>,
    landscapeState: MutableState<Boolean>,
    lastExplicitSeekAtMsState: MutableLongState,
    maybeAutoEnableSubtitles: (backSeekDeltaMs: Long, mutedTrigger: Boolean) -> Unit,
    onBack: () -> Unit,
    onDockPip: (Long) -> Unit,
    onSwitchOption: (Int) -> Unit,
    performEscalatingSkip: (Int) -> Unit,
    playIntentState: MutableState<Boolean>,
    playerErrorState: MutableState<String?>,
    positionMsState: MutableLongState,
    preferredSubtitleLanguage: String,
    resizeModeState: MutableIntState,
    scrubFractionState: MutableFloatState,
    seekToFnState: MutableState<(Long) -> Unit>,
    seekbarTimeModeState: MutableState<SeekbarTimeMode>,
    session: PlayerSession,
    setControlsLocked: (Boolean) -> Unit,
    setSpeedFnState: MutableState<(Float) -> Unit>,
    showChaptersState: MutableState<Boolean>,
    showControlsState: MutableState<Boolean>,
    showServerPickerState: MutableState<Boolean>,
    showSleepTimerPickerState: MutableState<Boolean>,
    showStreamInfoState: MutableState<Boolean>,
    showTrackPickerState: MutableState<Boolean>,
    sleepTimerAccumMsState: MutableLongState,
    sleepTimerMinutesState: MutableIntState,
    songIdBusyState: MutableState<Boolean>,
    songIdStatusState: MutableState<String?>,
    speedState: MutableFloatState,
    togglePlayPauseIntent: () -> Unit,
    torrentStats: TorrentStats?,
    tracksState: MutableState<List<PlayerTrackInfo>>,
    wallClockMsState: MutableLongState,
) {
    var activeEngine by activeEngineState
    var activeExternalSub by activeExternalSubState
    var bufferedMs by bufferedMsState
    var chapters by chaptersState
    var controlsInteractionTick by controlsInteractionTickState
    var controlsLocked by controlsLockedState
    var durationMs by durationMsState
    var identifiedSong by identifiedSongState
    var isBuffering by isBufferingState
    var isPlaying by isPlayingState
    var isScrubbing by isScrubbingState
    var landscape by landscapeState
    var lastExplicitSeekAtMs by lastExplicitSeekAtMsState
    var playIntent by playIntentState
    var playerError by playerErrorState
    var positionMs by positionMsState
    var resizeMode by resizeModeState
    var scrubFraction by scrubFractionState
    var seekToFn by seekToFnState
    var seekbarTimeMode by seekbarTimeModeState
    var setSpeedFn by setSpeedFnState
    var showChapters by showChaptersState
    var showControls by showControlsState
    var showServerPicker by showServerPickerState
    var showSleepTimerPicker by showSleepTimerPickerState
    var showStreamInfo by showStreamInfoState
    var showTrackPicker by showTrackPickerState
    var sleepTimerAccumMs by sleepTimerAccumMsState
    var sleepTimerMinutes by sleepTimerMinutesState
    var songIdBusy by songIdBusyState
    var songIdStatus by songIdStatusState
    var speed by speedState
    var tracks by tracksState
    var wallClockMs by wallClockMsState

    val playerScope = rememberCoroutineScope()
    val context = LocalContext.current
    val palette = LocalFluxPalette.current
    val glassBackdrop = rememberLayerBackdrop()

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
                        onClick = { cycleEngine(false) },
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
                                    onClick = { cycleEngine(true) },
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
                                    maybeAutoEnableSubtitles(0L, true)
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
                                    Icon(Icons.Rounded.Bedtime, contentDescription = "Sleep timer", tint = Color.White, modifier = Modifier.size(16.dp))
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

}
