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
import com.lapcevichme.ambientlight.ambient.AmbientBackdropView
import com.lapcevichme.ambientlight.player.InterceptingTextureView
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

private const val MAX_EXTERNAL_SUBTITLES = 32

@Composable
internal fun MpvEngineView(
    ambientBackdrop: AmbientBackdropView? = null,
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
    audioOnly: Boolean = false,
    muted: Boolean = false,
    onStateUpdate: (playing: Boolean, buffering: Boolean, posMs: Long, durMs: Long) -> Unit,
    onTracksChanged: (List<PlayerTrackInfo>) -> Unit,
    onChaptersChanged: (List<PlayerChapter>) -> Unit,
    onError: (String) -> Unit,
    onVideoSizeChanged: (width: Int, height: Int) -> Unit = { _, _ -> },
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
    val hostView = remember { runCatching { FluxMpvHostView(context) }.getOrNull() }
    val latestOnErrorInit by rememberUpdatedState(onError)
    if (hostView == null) {
        LaunchedEffect(Unit) { latestOnErrorInit("libmpv unavailable") }
        return
    }
    val pendingResumeSec = remember(url) {
        val clampedResumeMs = EnginePlaybackPolicy.clampSeekMs(resumePositionMs, 0L)
        if (clampedResumeMs > 5_000L) clampedResumeMs / 1000.0 else 0.0
    }

    // Updated-state delegates so the long-lived MPV observer never captures stale params.
    val latestOnStateUpdate by rememberUpdatedState(onStateUpdate)
    val latestOnTracksChanged by rememberUpdatedState(onTracksChanged)
    val latestOnChaptersChanged by rememberUpdatedState(onChaptersChanged)
    val latestOnVideoSizeChanged by rememberUpdatedState(onVideoSizeChanged)
    val latestOnError by rememberUpdatedState(onError)
    val latestOnBindControls by rememberUpdatedState(onBindControls)
    val latestPreferredAudioHint by rememberUpdatedState(preferredAudioHint)
    val latestActiveExternalSub by rememberUpdatedState(activeExternalSub)
    val latestPendingResumeSec by rememberUpdatedState(pendingResumeSec)
    val latestSpeed by rememberUpdatedState(speed)
    val latestStartPaused by rememberUpdatedState(startPaused)
    var seekedInitial by remember(url) { mutableStateOf(false) }

    class MpvSessionVars(
        @Volatile var paused: Boolean = false,
        @Volatile var buffering: Boolean = true,
        @Volatile var posMs: Long = 0L,
        @Volatile var durMs: Long = 0L,
        @Volatile var userSeekedBeforeLoad: Boolean = false,
    )

    val urlVars = remember(url) { MpvSessionVars(posMs = resumePositionMs) }
    val latestUrlVars by rememberUpdatedState(urlVars)

    val mpvAudioManager = remember(context) { context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager }
    if (mpvAudioManager == null) {
        LaunchedEffect(Unit) { latestOnErrorInit("libmpv audio unavailable") }
        return
    }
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
        val observer = object : MPV.EventObserver {
            override fun eventProperty(property: String) {}
            override fun eventProperty(property: String, value: Long) {}
            override fun eventProperty(property: String, value: String) {}
            override fun eventProperty(property: String, value: MPVNode) {}

            override fun eventProperty(property: String, value: Boolean) {
                if (hostView.isReleased()) return
                val vars = latestUrlVars
                when (property) {
                    "pause" -> vars.paused = value
                    "paused-for-cache" -> vars.buffering = value
                }
                scope.launch(Dispatchers.Main) {
                    latestOnStateUpdate(!vars.paused, vars.buffering, vars.posMs, vars.durMs)
                }
            }

            override fun eventProperty(property: String, value: Double) {
                if (hostView.isReleased()) return
                val vars = latestUrlVars
                when (property) {
                    "time-pos" -> vars.posMs = if (value.isFinite()) EnginePlaybackPolicy.clampReportedMs((value * 1000.0).toLong()) else vars.posMs
                    "duration" -> vars.durMs = if (value.isFinite()) EnginePlaybackPolicy.clampReportedMs((value * 1000.0).toLong()) else vars.durMs
                }
                scope.launch(Dispatchers.Main) {
                    latestOnStateUpdate(!vars.paused, vars.buffering, vars.posMs, vars.durMs)
                }
            }

            override fun event(eventId: Int, data: MPVNode) {
                if (hostView.isReleased()) return
                val vars = latestUrlVars
                when (eventId) {
                    MPV.mpvEvent.MPV_EVENT_FILE_LOADED -> {
                        vars.buffering = false
                        if (!vars.paused) requestAudioFocus()
                        val skipResumeSeek = vars.userSeekedBeforeLoad
                        vars.userSeekedBeforeLoad = false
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
                        if (loadedDurMs > 0L) vars.durMs = loadedDurMs
                        val extracted = hostView.readTracks()
                        val loadedChapters = hostView.readChapters(vars.durMs)
                        // Video dimensions for the ambient glow geometry (the
                        // centred picture rect follows the file's own aspect).
                        val dw = runCatching { hostView.mpv.getPropertyInt("dwidth") }.getOrNull() ?: 0
                        val dh = runCatching { hostView.mpv.getPropertyInt("dheight") }.getOrNull() ?: 0
                        scope.launch(Dispatchers.Main) {
                            latestOnTracksChanged(extracted)
                            latestOnChaptersChanged(loadedChapters)
                            if (dw > 0 && dh > 0) latestOnVideoSizeChanged(dw, dh)
                            latestOnStateUpdate(!vars.paused, false, vars.posMs, vars.durMs)
                        }
                    }
                    MPV.mpvEvent.MPV_EVENT_END_FILE -> {
                        // This load attempt is over: a pre-load scrub flag
                        // must not leak into the next file's resume seek
                        // on failover (FILE_LOADED is the only other
                        // consumer, and a failed load never reaches it).
                        vars.userSeekedBeforeLoad = false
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
                if (!seekedInitial) latestUrlVars.userSeekedBeforeLoad = true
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
        hostView.loadUrl(
            url,
            headers,
            subtitles,
            latestStartPaused,
            selectedSubtitleUrl = latestActiveExternalSub?.url,
        )
        // Fallback poll so durationMs & positionMs stay populated on streams where initial property events race setup
        while (true) {
            delay(500L)
            val snap = hostView.readTimingSnapshotSerialized()
            if (snap != null) {
                latestOnStateUpdate(!snap.paused, snap.buffering, snap.posMs, snap.durMs)
            } else if (!latestStartPaused) {
                // Pre-load (time-pos still null): report buffering-intent
                // instead of staying silent. Silence left the parent's
                // isPlaying stale-false, which disabled the stall watchdog
                // entirely for a stuck libmpv load.
                latestOnStateUpdate(true, true, 0L, 0L)
            }
        }
    }

    // External subtitles are fetched asynchronously after playback starts;
    // add newly arriving tracks to the already-loaded stream so they are
    // available in the picker and to preferred-language auto-selection.
    LaunchedEffect(hostView, subtitles) {
        hostView.addMissingExternalSubtitles(subtitles) { updated ->
            scope.launch(Dispatchers.Main) { latestOnTracksChanged(updated) }
        }
    }

    // Mirror the VLC engine's speed sync: previously mpv only got speed via
    // the speed button's direct setSpeedFn call and FILE_LOADED, so a state
    // change without that call (e.g. a lagging binding) never landed.
    LaunchedEffect(speed) {
        if (speed > 0f) hostView.setSpeed(speed.toDouble())
    }

    // LAN-cast mirror mode: video off (phone screen black) while the PC
    // mirrors playback; mute silences the phone in PC-audio routing.
    LaunchedEffect(audioOnly) {
        hostView.setVideoEnabled(!audioOnly)
    }

    LaunchedEffect(muted) {
        hostView.setMuted(muted)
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

    // Keyed on the URL as well: switching source must re-apply the delay
    // even when the seeded value equals the previous one (the engine keeps
    // the old stream's sub-delay otherwise).
    LaunchedEffect(subDelaySec, url) {
        hostView.setSubtitleDelay(subDelaySec)
    }

    AndroidView(
        factory = { hostView },
        modifier = Modifier.fillMaxSize(),
    )
    androidx.compose.runtime.DisposableEffect(hostView, ambientBackdrop) {
        val tv = hostView?.ambientSurface
        if (ambientBackdrop != null && tv != null) {
            ambientBackdrop.attachTextureView(tv)
        }
        onDispose {
            if (tv != null) ambientBackdrop?.detachTextureView(tv)
        }
    }
}

internal data class MpvTimingSnapshot(
    val paused: Boolean,
    val buffering: Boolean,
    val posMs: Long,
    val durMs: Long,
)

internal class FluxMpvHostView(context: Context) : FrameLayout(context) {
    var ambientSurface: InterceptingTextureView? = null
    val mpv: MPV = MPV(context.applicationContext)
    private val executor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "FluxMpv").apply { isDaemon = true }
    }
    private val dispatcher = executor.asCoroutineDispatcher()
    private val surfaceReady = CompletableDeferred<Unit>()
    private val released = AtomicBoolean(false)
    private val closed = AtomicBoolean(false)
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
            // TLS verification stays ON (mpv default): never set tls-verify=no.
            mpv.setOptionString("force-window", "no")
            mpv.setOptionString("idle", "once")
            // Seek cache: keep ~60s ahead buffered and retain already-played
            // bytes (backwards cache) so ±20-30s seeks replay instantly
            // instead of re-fetching from the network.
            mpv.setOptionString("cache-secs", PlayerBufferPolicy.MPV_CACHE_SECS)
            mpv.setOptionString("demuxer-max-bytes", PlayerBufferPolicy.MPV_MAX_BYTES)
            mpv.setOptionString("demuxer-max-back-bytes", PlayerBufferPolicy.MPV_MAX_BYTES)
            mpv.setPropertyBoolean("keep-open", true)
            mpv.observeProperty("pause", MPV.mpvFormat.MPV_FORMAT_FLAG)
            mpv.observeProperty("paused-for-cache", MPV.mpvFormat.MPV_FORMAT_FLAG)
            mpv.observeProperty("time-pos", MPV.mpvFormat.MPV_FORMAT_DOUBLE)
            mpv.observeProperty("duration", MPV.mpvFormat.MPV_FORMAT_DOUBLE)
        }

        // TextureView renders via GPU into Compose GraphicsLayer so Liquid Glass refracts live video frames
        val view = InterceptingTextureView(context)
        ambientSurface = view
        val textureView = view.apply {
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
                    // Submitting directly to the single-thread executor avoids coroutine
                    // fallback onto DefaultExecutor after executor shutdown, and the
                    // closed guard ensures we never call into a freed mpv handle.
                    val releaseTextures: () -> Unit = {
                        runCatching { surf?.release() }
                        runCatching { st.release() }
                    }
                    val queued = runCatching {
                        executor.execute {
                            if (!closed.get()) {
                                runCatching {
                                    mpv.setPropertyString("vo", "null")
                                    mpv.setPropertyString("force-window", "no")
                                    mpv.detachSurface()
                                }
                            }
                            Handler(Looper.getMainLooper()).post { releaseTextures() }
                        }
                    }.isSuccess
                    if (!queued) {
                        Handler(Looper.getMainLooper()).post { releaseTextures() }
                    }
                    return false
                }

                override fun onSurfaceTextureUpdated(st: SurfaceTexture) = Unit
            }
        }
        addView(textureView)
    }

    private fun exec(block: () -> Unit) {
        if (released.get() || closed.get()) return
        runCatching {
            executor.execute {
                if (!released.get() && !closed.get()) {
                    runCatching(block).onFailure { Log.w("FluxMpv", "op failed", it) }
                }
            }
        }.onFailure { Log.w("FluxMpv", "exec dispatch failed", it) }
    }

    fun readTimingSnapshot(): MpvTimingSnapshot? {
        if (released.get() || closed.get()) return null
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

    private fun sanitizeMpvHeaderValue(value: String): String =
        value.replace(Regex("[\\r\\n\\x00-\\x1F\\x7F]"), " ")
            .replace("\\", "\\\\")
            .replace(",", "\\,")

    suspend fun loadUrl(
        url: String,
        headers: Map<String, String>,
        subtitles: List<SubtitleTrack> = emptyList(),
        startPaused: Boolean = false,
        selectedSubtitleUrl: String? = null,
    ) {
        surfaceReady.await()
        exec {
            val ua = headers.entries.firstOrNull { it.key.equals("User-Agent", true) }?.value ?: Http.UA
            mpv.setPropertyString("user-agent", sanitizeMpvHeaderValue(ua))
            val others = headers.filterKeys { !it.equals("User-Agent", true) }
                .map { (k, v) ->
                    // Escape backslash first so an embedded `\,` in a value
                    // cannot smuggle a new header field out of its string.
                    "$k: ${sanitizeMpvHeaderValue(v)}"
                }
                .joinToString(",")
            mpv.setPropertyString("http-header-fields", others)
            mpv.setPropertyBoolean("pause", startPaused)
            pausedState = startPaused
            mpv.command("loadfile", url, "replace")
            // Cap side-loaded subtitles: every entry is a sub-add (and, for
            // Exo, a prepare-time fetch). A hostile addon response with
            // thousands of entries would otherwise trigger a fetch storm.
            // Only the actually chosen external track is selected at load;
            // otherwise mpv forced the first listed subtitle on every stream.
            EnginePlaybackPolicy.limitSubtitles(
                subtitles,
                selectedUrl = selectedSubtitleUrl,
                max = MAX_EXTERNAL_SUBTITLES,
            ).forEach { sub ->
                val flag = if (!selectedSubtitleUrl.isNullOrBlank() && sub.url == selectedSubtitleUrl) {
                    "select"
                } else {
                    "auto"
                }
                mpv.command("sub-add", sub.url, flag, sub.lang.uppercase(), sub.lang)
            }
        }
    }

    /** Adds newly fetched external subtitle tracks to an already-loaded stream. */
    fun addMissingExternalSubtitles(
        subtitles: List<SubtitleTrack>,
        onUpdated: (List<PlayerTrackInfo>) -> Unit = {},
    ) = exec {
        val loaded = readTracks().mapNotNull { it.externalSub?.url }.toSet()
        var added = false
        var count = loaded.size
        for (sub in subtitles) {
            if (count >= MAX_EXTERNAL_SUBTITLES) break
            if (sub.url.isBlank() || sub.url in loaded) continue
            mpv.command("sub-add", sub.url, "auto", sub.lang.uppercase(), sub.lang)
            count++
            added = true
        }
        if (added) onUpdated(readTracks())
    }

    fun readTracks(): List<PlayerTrackInfo> {
        if (released.get() || closed.get()) return emptyList()
        return runCatching {
            val count = (mpv.getPropertyInt("track-list/count") ?: 0).coerceIn(0, 128)
            buildList {
                for (i in 0 until count) {
                    // Re-check per iteration: dispose may release mpv while
                    // this loop runs on the event thread.
                    if (released.get()) break
                    val type = mpv.getPropertyString("track-list/$i/type").orEmpty()
                    if (type != "audio" && type != "sub") continue
                    val id = mpv.getPropertyInt("track-list/$i/id")?.toString() ?: continue
                    val title = mpv.getPropertyString("track-list/$i/title")?.takeIf { it.isNotBlank() }?.take(128)
                    val lang = mpv.getPropertyString("track-list/$i/lang")?.takeIf { it.isNotBlank() }?.uppercase()?.take(32)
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
        val existing = readTracks().firstOrNull { !it.isAudio && it.externalSub?.url == sub.url }
        when {
            // Already added (e.g. at load): switching is not adding — select
            // the existing track, or the first-listed sub stays selected
            // while UI state claims this one.
            existing != null -> setSubtitleTrack(existing.id, onUpdated)
            sub.url.isNotBlank() -> {
                mpv.command("sub-add", sub.url, "select", "${sub.lang.uppercase()} · ${sub.source}", sub.lang)
                onUpdated(readTracks())
            }
            else -> onUpdated(readTracks())
        }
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
        if (released.get() || closed.get()) return emptyList()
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
                // Re-check per iteration: dispose may release mpv while this
                // runs on the event thread.
                if (released.get()) break
                val startSec = mpv.getPropertyDouble("chapter-list/$i/time") ?: continue
                if (!startSec.isFinite()) continue
                val title = mpv.getPropertyString("chapter-list/$i/title").orEmpty().take(256)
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

    fun setVideoEnabled(enabled: Boolean) = exec {
        mpv.setPropertyString("vid", if (enabled) "auto" else "no")
    }

    fun setMuted(muted: Boolean) = exec {
        mpv.setPropertyBoolean("mute", muted)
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
        // Quiet audio on the calling thread only if not closed yet, then run all
        // native stop/detach/close calls serially on the FluxMpv executor so
        // onSurfaceTextureDestroyed can never race into a freed native handle.
        runCatching { if (!closed.get()) mpv.setPropertyBoolean("pause", true) }
        surfaceReady.cancel()
        runCatching {
            executor.execute {
                try {
                    if (closed.compareAndSet(false, true)) {
                        runCatching { mpv.setPropertyString("vo", "null") }
                        runCatching { mpv.command("stop") }
                        runCatching { mpv.detachSurface() }
                        runCatching { mpv.close() }
                    }
                } finally {
                    runCatching { dispatcher.close() }
                    runCatching { executor.shutdown() }
                }
            }
        }
    }
}
