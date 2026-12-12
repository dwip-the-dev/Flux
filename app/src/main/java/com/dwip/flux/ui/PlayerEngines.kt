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
import com.dwip.flux.data.PreferredSubtitleHint
import com.dwip.flux.data.SelectedVideoFormat
import com.dwip.flux.data.StillWatchingPolicy
import com.dwip.flux.data.SubtitleFontStyle
import com.dwip.flux.data.SubtitlePreferencePolicy
import com.dwip.flux.data.SubtitleStyleConfig
import com.dwip.flux.data.SubtitleTrack
import com.dwip.flux.data.SubtitleTrackCandidate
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

/**
 * Engine-boundary numeric policy shared by the Exo/MPV/VLC views.
 *
 * Engine clocks are untrusted input here: a crafted container (torrent
 * files are untrusted) can advertise a duration of hours-to-effectively-
 * forever, and Double seconds * 1000 saturates to [Long.MAX_VALUE] in
 * Kotlin. Left unclamped, that value flows into the seekbar (fraction *
 * MAX), skip targets, persisted progress, and finally engine seek calls
 * (libVLC converts ms to microsecond ticks, which wraps; libmpv seeks
 * past EOF on the local torrent server and errors). Every position,
 * duration, buffered, resume, seek, and speed value crossing an engine
 * boundary in these files goes through here so corrupt clocks degrade
 * to a large-but-sane value instead of wrapping or persisting.
 */
object EnginePlaybackPolicy {

    /** 10 years in ms: above any plausible media duration, below every engine's tick-overflow threshold. */
    const val MAX_POSITION_MS: Long = 315_576_000_000L

    /** Above any UI speed (button max 2x, press-and-hold 2x); stops absurd rates reaching audio resamplers. */
    const val MAX_SPEED: Float = 32f

    /** Clamps a reported engine clock (TIME_UNSET/sentinel negatives and MAX saturation) into range. */
    fun clampReportedMs(valueMs: Long): Long = valueMs.coerceIn(0L, MAX_POSITION_MS)

    /**
     * Clamps a seek/resume target. Negative targets go to 0 (preserving
     * the engines' previous coerce-at-least-0 behavior); a known
     * positive duration caps the target at the end; an unknown
     * duration (0 or a negative sentinel such as TIME_UNSET) caps at
     * [MAX_POSITION_MS] so Long.MAX can never wrap a seek.
     */
    fun clampSeekMs(requestedMs: Long, durationMs: Long): Long {
        val upper = if (durationMs > 0L) minOf(durationMs, MAX_POSITION_MS) else MAX_POSITION_MS
        return requestedMs.coerceIn(0L, upper)
    }

    /** Returns null for NaN/infinite/non-positive speeds (ignored by callers), else the capped rate. */
    fun sanitizeSpeed(speed: Float): Float? =
        if (speed.isFinite() && speed > 0f) speed.coerceAtMost(MAX_SPEED) else null

    fun sanitizeSpeed(speed: Double): Double? =
        if (speed.isFinite() && speed > 0.0) speed.coerceAtMost(MAX_SPEED.toDouble()) else null

    /**
     * Classifies an MPV_EVENT_END_FILE payload. libmpv's mpv_event_to_node
     * encodes END_FILE as a map with reason as a *string*
     * ("eof"/"stop"/"quit"/"error"/"redirect") plus a "file_error" string
     * that is present only on error; the numeric reason enum
     * (ERROR = 4) and a negative "error" code are accepted too so the
     * classification stays correct under either encoding instead of
     * depending on dead branches.
     */
    fun mpvEndFileIsError(
        reasonText: String?,
        reasonCode: Int?,
        errorCode: Int?,
        fileError: String?,
    ): Boolean =
        !fileError.isNullOrBlank() ||
            (errorCode != null && errorCode < 0) ||
            reasonCode == 4 ||
            reasonText.equals("error", ignoreCase = true)
}

@OptIn(UnstableApi::class)
@Composable
internal fun ExoEngineView(
    url: String,
    isHls: Boolean,
    headers: Map<String, String>,
    subtitles: List<SubtitleTrack>,
    subtitleStyle: SubtitleStyleConfig,
    resumePositionMs: Long,
    resizeMode: Int,
    speed: Float,
    startPaused: Boolean,
    onStateUpdate: (playing: Boolean, buffering: Boolean, posMs: Long, bufMs: Long, durMs: Long) -> Unit,
    onTracksChanged: (List<PlayerTrackInfo>) -> Unit,
    // Selected video track's TrackFormat (width/height/fps/bitrate) for the
    // stream-info panel; kept off PlayerTrackInfo so video never leaks into
    // the audio/subtitle picker lists (which treat !isAudio as subtitle).
    onVideoFormatChanged: (SelectedVideoFormat?) -> Unit = {},
    onChaptersChanged: (List<PlayerChapter>) -> Unit,
    onDecoderUnsupported: (String?) -> Unit,
    onFatalError: (String) -> Unit,
    onBindControls: (
        togglePlay: () -> Unit,
        seekTo: (Long) -> Unit,
        setSpeed: (Float) -> Unit,
        selectTrack: (PlayerTrackInfo?, Boolean) -> Unit,
        selectExternalSub: (SubtitleTrack) -> Unit,
        setPaused: (Boolean) -> Unit,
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
    // Set before removeListener/release on dispose. Parent-held control
    // bindings and already-queued listener events can still fire after
    // release; every entry point below checks this first so a released
    // player is never touched (Media3 throws IllegalStateException).
    var playerReleased by remember { mutableStateOf(false) }

    // Updated-state delegates so long-lived player listeners/closures never capture stale params.
    val latestOnStateUpdate by rememberUpdatedState(onStateUpdate)
    val latestOnTracksChanged by rememberUpdatedState(onTracksChanged)
    val latestOnVideoFormatChanged by rememberUpdatedState(onVideoFormatChanged)
    val latestOnChaptersChanged by rememberUpdatedState(onChaptersChanged)
    val latestOnDecoderUnsupported by rememberUpdatedState(onDecoderUnsupported)
    val latestOnFatalError by rememberUpdatedState(onFatalError)
    val latestOnBindControls by rememberUpdatedState(onBindControls)
    val latestUrl by rememberUpdatedState(url)
    val latestIsHls by rememberUpdatedState(isHls)
    val latestSpeed by rememberUpdatedState(speed)
    val latestStartPaused by rememberUpdatedState(startPaused)

    LaunchedEffect(player) {
        latestOnBindControls(
            {
                runCatching {
                    if (player.isPlaying || (player.playWhenReady && player.playbackState == Player.STATE_BUFFERING)) player.pause() else player.play()
                }
            },
            { pos ->
                if (!playerReleased) runCatching {
                    player.seekTo(EnginePlaybackPolicy.clampSeekMs(pos, player.duration))
                }
            },
            { spd ->
                EnginePlaybackPolicy.sanitizeSpeed(spd)?.let { safe ->
                    runCatching { player.setPlaybackSpeed(safe) }
                }
            },
            { track, isAudio ->
                if (!playerReleased) runCatching {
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
                                val cur = EnginePlaybackPolicy.clampReportedMs(player.currentPosition)
                                if (cur > 0L) player.seekTo(cur)
                            }
                        }
                    }
                }
            },
            { extSub ->
                if (playerReleased) {
                    // Released player: parent-held binding fired late; no-op.
                } else {
                val resumeAt = runCatching { EnginePlaybackPolicy.clampReportedMs(player.currentPosition) }.getOrDefault(0L)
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
                runCatching {
                    player.setMediaItem(itemBuilder.build(), resumeAt)
                    player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                        .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                        .setPreferredTextLanguage(extSub.lang)
                        .build()
                    player.prepare()
                }
                }
            },
            { paused ->
                // Idempotent intent setter (playWhenReady), unlike toggle:
                // safe to call when the desired state is already current.
                runCatching { if (paused) player.pause() else player.play() }
            },
        )
    }

    // Keyed on speed too (was player-only): a base-speed change must reach
    // the engine even if the direct setSpeedFn binding lagged; re-applying
    // the same value the speed button already set is idempotent. This does
    // not fight press-and-hold 2x, which never changes the speed state.
    LaunchedEffect(player, speed) {
        if (playerReleased) return@LaunchedEffect
        // Same finite/positive gate as the direct setSpeed binding above:
        // setPlaybackSpeed(NaN) throws in Media3 and Inf passes its
        // speed > 0 check, so the effect must sanitize on its own.
        EnginePlaybackPolicy.sanitizeSpeed(latestSpeed)?.let { safe ->
            runCatching { player.setPlaybackSpeed(safe) }
        }
    }

    LaunchedEffect(url) {
        if (playerReleased) return@LaunchedEffect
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
        runCatching {
            player.setMediaItem(builder.build())
            if (resumePositionMs > 5_000L) {
                player.seekTo(EnginePlaybackPolicy.clampSeekMs(resumePositionMs, 0L))
            }
            player.prepare()
            player.playWhenReady = !latestStartPaused
        }
    }

    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playerReleased) return
                val intendedPlaying = player.isPlaying ||
                    (player.playWhenReady && playbackState == Player.STATE_BUFFERING)
                latestOnStateUpdate(
                    intendedPlaying,
                    playbackState == Player.STATE_BUFFERING,
                    EnginePlaybackPolicy.clampReportedMs(player.currentPosition),
                    EnginePlaybackPolicy.clampReportedMs(player.bufferedPosition),
                    EnginePlaybackPolicy.clampReportedMs(player.duration),
                )
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (playerReleased) return
                val intendedPlaying = player.isPlaying ||
                    (player.playWhenReady && player.playbackState == Player.STATE_BUFFERING)
                latestOnStateUpdate(
                    intendedPlaying,
                    player.playbackState == Player.STATE_BUFFERING,
                    EnginePlaybackPolicy.clampReportedMs(player.currentPosition),
                    EnginePlaybackPolicy.clampReportedMs(player.bufferedPosition),
                    EnginePlaybackPolicy.clampReportedMs(player.duration),
                )
            }

            override fun onTracksChanged(tracks: Tracks) {
                if (playerReleased) return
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
                val selectedVideoFormat = tracks.groups
                    .firstOrNull { it.type == C.TRACK_TYPE_VIDEO }
                    ?.let { grp ->
                        (0 until grp.length)
                            .firstOrNull { grp.isTrackSelected(it) }
                            ?.let { grp.getTrackFormat(it) }
                    }
                latestOnVideoFormatChanged(
                    selectedVideoFormat?.let { fmt ->
                        SelectedVideoFormat(
                            width = fmt.width,
                            height = fmt.height,
                            frameRate = fmt.frameRate,
                            bitrateBps = fmt.bitrate,
                        )
                    },
                )
            }

            override fun onPlayerError(error: PlaybackException) {
                if (playerReleased) return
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
            playerReleased = true
            player.removeListener(listener)
            player.release()
        }
    }

    LaunchedEffect(player) {
        while (true) {
            // Player may be released concurrently on dispose; a poll tick must never crash.
            if (playerReleased) {
                delay(500L)
                continue
            }
            runCatching {
                val intendedPlaying = player.isPlaying ||
                    (player.playWhenReady && player.playbackState == Player.STATE_BUFFERING)
                latestOnStateUpdate(
                    intendedPlaying,
                    player.playbackState == Player.STATE_BUFFERING,
                    EnginePlaybackPolicy.clampReportedMs(player.currentPosition),
                    EnginePlaybackPolicy.clampReportedMs(player.bufferedPosition),
                    EnginePlaybackPolicy.clampReportedMs(player.duration),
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
internal fun MpvEngineView(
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
    startPaused: Boolean,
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
        setPaused: (Boolean) -> Unit,
    ) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val hostView = remember { FluxMpvHostView(context) }
    val pendingResumeSec = remember(url) {
        val clampedResumeMs = EnginePlaybackPolicy.clampSeekMs(resumePositionMs, 0L)
        if (clampedResumeMs > 5_000L) clampedResumeMs / 1000.0 else 0.0
    }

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
    val latestStartPaused by rememberUpdatedState(startPaused)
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
        // A seek issued before FILE_LOADED (scrub during buffering) must not
        // be overwritten by the initial resume seek when the file loads.
        var userSeekedBeforeLoad = false

        val observer = object : MPV.EventObserver {
            override fun eventProperty(property: String) {}
            override fun eventProperty(property: String, value: Long) {}
            override fun eventProperty(property: String, value: String) {}
            override fun eventProperty(property: String, value: MPVNode) {}

            override fun eventProperty(property: String, value: Boolean) {
                if (hostView.isReleased()) return
                when (property) {
                    "pause" -> paused = value
                    "paused-for-cache" -> buffering = value
                }
                scope.launch(Dispatchers.Main) {
                    latestOnStateUpdate(!paused, buffering, posMs, durMs)
                }
            }

            override fun eventProperty(property: String, value: Double) {
                if (hostView.isReleased()) return
                when (property) {
                    "time-pos" -> posMs = if (value.isFinite()) EnginePlaybackPolicy.clampReportedMs((value * 1000.0).toLong()) else posMs
                    "duration" -> durMs = if (value.isFinite()) EnginePlaybackPolicy.clampReportedMs((value * 1000.0).toLong()) else durMs
                }
                scope.launch(Dispatchers.Main) {
                    latestOnStateUpdate(!paused, buffering, posMs, durMs)
                }
            }

            override fun event(eventId: Int, data: MPVNode) {
                if (hostView.isReleased()) return
                when (eventId) {
                    MPV.mpvEvent.MPV_EVENT_FILE_LOADED -> {
                        buffering = false
                        if (!paused) requestAudioFocus()
                        val skipResumeSeek = userSeekedBeforeLoad
                        userSeekedBeforeLoad = false
                        if (latestPendingResumeSec > 5.0 && !seekedInitial) {
                            seekedInitial = true
                            if (!skipResumeSeek) {
                                hostView.seekSec(latestPendingResumeSec)
                            }
                        }
                        if (latestSpeed > 0f) {
                            hostView.setSpeed(latestSpeed.toDouble())
                        }
                        val audioHint = latestPreferredAudioHint
                        if (!audioHint.isNullOrBlank()) {
                            // Score-based match (same engine-neutral policy as
                            // subtitles) instead of substring contains(), which
                            // false-matched e.g. hint "en" inside "French".
                            val allTracksNow = hostView.readTracks()
                            val audioCandidates = allTracksNow.filter { it.isAudio }
                                .map { SubtitleTrackCandidate(id = it.id, label = it.label, langHint = it.langHint) }
                            val matchId = SubtitlePreferencePolicy.findMatch(
                                PreferredSubtitleHint(label = audioHint, langHint = audioHint),
                                audioCandidates,
                            )?.id
                            val matchingAudio = allTracksNow.firstOrNull { it.isAudio && it.id == matchId }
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
                            .let { EnginePlaybackPolicy.clampReportedMs(it.toLong()) }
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
                        // This load attempt is over: a pre-load scrub flag
                        // must not leak into the next file's resume seek
                        // on failover (FILE_LOADED is the only other
                        // consumer, and a failed load never reaches it).
                        userSeekedBeforeLoad = false
                        // libmpv's event node carries reason as a string
                        // plus "file_error" (error string, only present on
                        // error) — there is no numeric "error" key, so the
                        // old errCode lookup was always null and the
                        // generic message always won. Accept the numeric
                        // encodings too via the shared policy.
                        val reasonText = runCatching { data.get("reason")?.asString() }.getOrNull()
                        val reasonCode = runCatching { data.get("reason")?.asInt()?.toInt() }.getOrNull()
                        val errCode = runCatching { data.get("error")?.asInt()?.toInt() }.getOrNull()
                        val fileError = runCatching { data.get("file_error")?.asString() }.getOrNull()
                        val isError = EnginePlaybackPolicy.mpvEndFileIsError(reasonText, reasonCode, errCode, fileError)
                        if (isError) {
                            val detail = fileError?.takeIf { it.isNotBlank() }
                                ?: errCode?.let { runCatching { hostView.mpv.errorString(it) }.getOrNull() }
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
            { targetMs ->
                if (!seekedInitial) userSeekedBeforeLoad = true
                hostView.seekSec(EnginePlaybackPolicy.clampSeekMs(targetMs, 0L) / 1000.0)
            },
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
            { paused -> hostView.setPaused(paused) },
        )

        onDispose {
            abandonAudioFocus()
            runCatching { hostView.mpv.removeObserver(observer) }
            hostView.releaseMpv()
        }
    }

    LaunchedEffect(hostView, url) {
        hostView.loadUrl(url, headers, subtitles, latestStartPaused)
        // Fallback poll so durationMs & positionMs stay populated on streams where initial property events race setup
        while (true) {
            delay(500L)
            val snap = hostView.readTimingSnapshotSerialized()
            if (snap != null) {
                latestOnStateUpdate(!snap.paused, snap.buffering, snap.posMs, snap.durMs)
            }
        }
    }

    // Mirror the VLC engine's speed sync: previously mpv only got speed via
    // the speed button's direct setSpeedFn call and FILE_LOADED, so a state
    // change without that call (e.g. a lagging binding) never landed.
    LaunchedEffect(speed) {
        if (speed > 0f) hostView.setSpeed(speed.toDouble())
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

internal data class MpvTimingSnapshot(
    val paused: Boolean,
    val buffering: Boolean,
    val posMs: Long,
    val durMs: Long,
)

internal class FluxMpvHostView(context: Context) : FrameLayout(context) {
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
                    val surf = runCatching { Surface(st) }.getOrNull()
                    if (surf == null) {
                        surfaceReady.complete(Unit)
                        return
                    }
                    attachedSurface = surf
                    exec {
                        try {
                            mpv.attachSurface(surf)
                            mpv.setOptionString("force-window", "yes")
                            mpv.setPropertyString("vo", "gpu")
                            mpv.setPropertyString("android-surface-size", "${width}x$height")
                        } finally {
                            surfaceReady.complete(Unit)
                        }
                    }
                }

                override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, width: Int, height: Int) {
                    exec { mpv.setPropertyString("android-surface-size", "${width}x$height") }
                }

                override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                    val surf = attachedSurface
                    attachedSurface = null
                    // Returning false transfers SurfaceTexture ownership to us: release it
                    // (and the wrapping Surface) only after the queued detach has run.
                    // The detach+release must be ordered by the dispatcher queue itself,
                    // not by a timed delay: with the old postDelayed(150ms) the Surface
                    // could be released while a busy queue (loadfile/readTracks) still
                    // had mpv attached to it. Bypass the released gate via a direct
                    // scope launch so the detach still precedes the release (and the
                    // close() enqueued by releaseMpv); only if the dispatcher is already
                    // closed (close has run and detached) fall back to the timed release.
                    val releaseTextures: () -> Unit = {
                        runCatching { surf?.release() }
                        runCatching { st.release() }
                        Unit
                    }
                    try {
                        scope.launch {
                            try {
                                runCatching {
                                    mpv.setPropertyString("vo", "null")
                                    mpv.setPropertyString("force-window", "no")
                                    mpv.detachSurface()
                                }
                            } finally {
                                Handler(Looper.getMainLooper()).post { releaseTextures() }
                            }
                        }
                    } catch (dispatchFailure: Exception) {
                        Handler(Looper.getMainLooper()).postDelayed({ releaseTextures() }, 150L)
                    }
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
            val posSec = mpv.getPropertyDouble("time-pos") ?: return null
            val durSec = mpv.getPropertyDouble("duration") ?: 0.0
            val pos = EnginePlaybackPolicy.clampReportedMs((if (posSec.isFinite()) posSec * 1000.0 else 0.0).toLong())
            val dur = EnginePlaybackPolicy.clampReportedMs((if (durSec.isFinite()) durSec * 1000.0 else 0.0).toLong())
            val paused = mpv.getPropertyBoolean("pause") == true
            val cache = mpv.getPropertyBoolean("paused-for-cache") == true
            MpvTimingSnapshot(paused = paused, buffering = cache, posMs = pos, durMs = dur)
        }.getOrNull()
    }

    /**
     * Snapshot read serialized on the MPV dispatcher thread, so it can
     * never run concurrently with an exec{} command or with the
     * detach/close sequence enqueued by releaseMpv(). Reading properties
     * straight from the polling (main) coroutine raced close() on the
     * dispatcher thread. A closed dispatcher (post-release) yields null.
     */
    suspend fun readTimingSnapshotSerialized(): MpvTimingSnapshot? = try {
        withContext(dispatcher) { readTimingSnapshot() }
    } catch (cancelled: kotlinx.coroutines.CancellationException) {
        throw cancelled
    } catch (failure: Exception) {
        null
    }

    fun isReleased(): Boolean = released.get()

    suspend fun loadUrl(
        url: String,
        headers: Map<String, String>,
        subtitles: List<SubtitleTrack> = emptyList(),
        startPaused: Boolean = false,
    ) {
        surfaceReady.await()
        exec {
            val ua = headers.entries.firstOrNull { it.key.equals("User-Agent", true) }?.value ?: Http.UA
            mpv.setPropertyString("user-agent", ua)
            val others = headers.filterKeys { !it.equals("User-Agent", true) }
                .map { (k, v) -> "$k: ${v.replace(",", "\\,")}" }
                .joinToString(",")
            mpv.setPropertyString("http-header-fields", others)
            mpv.setPropertyBoolean("pause", startPaused)
            pausedState = startPaused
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

    fun setSubtitleDelay(delaySec: Double) {
        if (!delaySec.isFinite()) return
        exec { mpv.setPropertyDouble("sub-delay", delaySec) }
    }

    fun applyAudioConfig(config: PlayerAudioConfig) = exec {
        mpv.setPropertyDouble("audio-delay", if (config.delaySec.isFinite()) config.delaySec else 0.0)
        mpv.setPropertyString(
            "af",
            if (config.nightMode) "dynaudnorm=f=250:g=15:p=0.95:m=30:s=1" else ""
        )
    }

    fun readChapters(durationMs: Long): List<PlayerChapter> {
        if (released.get()) return emptyList()
        val raw = mutableListOf<PlayerChapter>()
        runCatching {
            // Cap the claimed count: a malformed container advertising a
            // huge chapter count would otherwise spin this loop (on the
            // FILE_LOADED event thread) calling a property per phantom
            // chapter and hang all later MPV events.
            val claimedCount = (mpv.getPropertyInt("chapter-list/count") ?: 0)
                .takeIf { it > 0 }
                ?: (mpv.getPropertyInt("chapters") ?: 0)
            val count = ChapterList.clampedChapterCount(claimedCount)
            for (i in 0 until count) {
                val startSec = mpv.getPropertyDouble("chapter-list/$i/time") ?: continue
                if (!startSec.isFinite()) continue
                val title = mpv.getPropertyString("chapter-list/$i/title").orEmpty()
                raw += PlayerChapter(
                    title = title,
                    startMs = EnginePlaybackPolicy.clampReportedMs((startSec * 1000.0).toLong()),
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
                .let { EnginePlaybackPolicy.clampReportedMs(it.toLong()) }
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
        exec {
            val next = !(runCatching { mpv.getPropertyBoolean("pause") }.getOrNull() ?: pausedState)
            pausedState = next
            mpv.setPropertyBoolean("pause", next)
        }
    }

    /** Idempotent intent setter, unlike [togglePause]: safe when already in the target state. */
    fun setPaused(paused: Boolean) {
        exec {
            pausedState = paused
            mpv.setPropertyBoolean("pause", paused)
        }
    }

    fun seekSec(sec: Double) {
        if (!sec.isFinite()) return
        val clampedSec = sec.coerceIn(0.0, EnginePlaybackPolicy.MAX_POSITION_MS / 1000.0)
        exec { mpv.command("seek", clampedSec.toString(), "absolute") }
    }

    fun setSpeed(speed: Double) {
        val safeSpeed = EnginePlaybackPolicy.sanitizeSpeed(speed) ?: return
        exec { mpv.setPropertyDouble("speed", safeSpeed) }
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

