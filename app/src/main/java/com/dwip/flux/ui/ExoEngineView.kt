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
import android.view.SurfaceView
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
import androidx.compose.foundation.layout.aspectRatio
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
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.TransferListener
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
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
import com.lapcevichme.ambientlight.ambient.AmbientBackdropView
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
 * Process-wide disk segment cache for ExoPlayer. SimpleCache allows only
 * one instance per directory, so it is created lazily once and shared by
 * every engine instance. Recently downloaded segments stay on disk (LRU
 * eviction at [PlayerBufferPolicy.CACHE_SIZE_BYTES]), which is what makes
 * ±20–30s seeks replay from cache instead of re-fetching over the network.
 */
@OptIn(UnstableApi::class)
private object ExoStreamCacheHolder {
    @Volatile
    private var cache: SimpleCache? = null

    fun get(context: Context): SimpleCache =
        cache ?: synchronized(this) {
            cache ?: SimpleCache(
                File(context.applicationContext.cacheDir, "exo_stream_cache"),
                LeastRecentlyUsedCacheEvictor(PlayerBufferPolicy.CACHE_SIZE_BYTES),
                StandaloneDatabaseProvider(context.applicationContext),
            ).also { cache = it }
        }
}

/**
 * Routes each open() by scheme/host: `file://`/`content://` (AI-synced
 * subtitle files) go to the platform datasource — the OkHttp upstream
 * throws "Malformed URL" for them and the subtitle silently never loads;
 * loopback streams (the local torrent engine on 127.0.0.1) bypass the
 * cache — their bytes already live on disk and re-caching them would churn
 * the eviction budget; everything else goes through [CacheDataSource].
 */
@OptIn(UnstableApi::class)
private class LoopbackBypassDataSourceFactory(
    private val cacheFactory: DataSource.Factory,
    private val upstreamFactory: DataSource.Factory,
    private val fileFactory: DataSource.Factory,
) : DataSource.Factory {
    override fun createDataSource(): DataSource =
        RoutingDataSource(
            cacheFactory.createDataSource(),
            upstreamFactory.createDataSource(),
            fileFactory.createDataSource(),
        )
}

private class RoutingDataSource(
    private val cached: DataSource,
    private val upstream: DataSource,
    private val fileSource: DataSource,
) : DataSource {
    private var delegate: DataSource? = null

    override fun open(dataSpec: DataSpec): Long {
        val scheme = dataSpec.uri.scheme?.lowercase()
        val target = when {
            scheme == "file" || scheme == "content" -> fileSource
            PlayerBufferPolicy.isLoopbackHost(dataSpec.uri.host) -> upstream
            else -> cached
        }
        delegate = target
        return target.open(dataSpec)
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
        (delegate ?: throw java.io.IOException("RoutingDataSource.read called before open"))
            .read(buffer, offset, length)

    override fun close() {
        delegate?.close()
    }

    override fun getUri(): Uri? = delegate?.uri

    override fun addTransferListener(transferListener: TransferListener) {
        cached.addTransferListener(transferListener)
        upstream.addTransferListener(transferListener)
        fileSource.addTransferListener(transferListener)
    }

    override fun getResponseHeaders(): Map<String, List<String>> = delegate?.responseHeaders ?: emptyMap()
}

@OptIn(UnstableApi::class)
@Composable
internal fun ExoEngineView(
    ambientBackdrop: AmbientBackdropView? = null,
    url: String,
    isHls: Boolean,
    headers: Map<String, String>,
    subtitles: List<SubtitleTrack>,
    subtitleStyle: SubtitleStyleConfig,
    resumePositionMs: Long,
    resizeMode: Int,
    speed: Float,
    startPaused: Boolean,
    // LAN-cast mirror mode: video track disabled (phone screen black, VLC-style)
    // while the PC mirrors playback; muted silences the phone in PC-audio routing.
    audioOnly: Boolean = false,
    muted: Boolean = false,
    onStateUpdate: (playing: Boolean, buffering: Boolean, posMs: Long, bufMs: Long, durMs: Long) -> Unit,
    onTracksChanged: (List<PlayerTrackInfo>) -> Unit,
    // Selected video track's TrackFormat (width/height/fps/bitrate) for the
    // stream-info panel; kept off PlayerTrackInfo so video never leaks into
    // the audio/subtitle picker lists (which treat !isAudio as subtitle).
    onVideoFormatChanged: (SelectedVideoFormat?) -> Unit = {},
    onVideoSizeChanged: (Int, Int) -> Unit = { _, _ -> },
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
    val httpDataSourceFactory = remember {
        OkHttpDataSource.Factory(Http.playerClient).setUserAgent(Http.UA)
    }
    val dataSourceFactory = remember {
        LoopbackBypassDataSourceFactory(
            cacheFactory = CacheDataSource.Factory()
                .setCache(ExoStreamCacheHolder.get(context))
                .setUpstreamDataSourceFactory(httpDataSourceFactory),
            upstreamFactory = httpDataSourceFactory,
            fileFactory = DefaultDataSource.Factory(context.applicationContext),
        )
    }
    val extractorsFactory = remember {
        DefaultExtractorsFactory()
            .setConstantBitrateSeekingEnabled(true)
            .setConstantBitrateSeekingAlwaysEnabled(true)
    }
    val player = remember {
        ExoPlayer.Builder(context)
            .setLoadControl(
                DefaultLoadControl.Builder()
                    .setBufferDurationsMs(
                        PlayerBufferPolicy.MIN_BUFFER_MS,
                        PlayerBufferPolicy.MAX_BUFFER_MS,
                        PlayerBufferPolicy.PLAYBACK_BUFFER_MS,
                        PlayerBufferPolicy.REBUFFER_BUFFER_MS,
                    )
                    .build()
            )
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
    var playerViewRef by remember { mutableStateOf<PlayerView?>(null) }

    // Silent-black detection state (see ExoSilentBlackPolicy): a decoder can
    // accept a HEVC10/DV/AV1 track and render nothing while the audio clock
    // advances — no error, STATE_READY, watchdog blind. loadStart is per-url
    // so the first-frame window restarts on every source/episode switch.
    var firstFrameAtMs by remember(player) { mutableLongStateOf(0L) }
    var silentBlackLoadStartMs by remember(player) { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    var silentBlackHandedOff by remember(player) { mutableStateOf(false) }

    // Last position this engine actually reached (polls + explicit seeks +
    // the initial resume target). The subtitle-rebuild fallback resumes from
    // currentPosition, which reads 0 while a fresh item is still buffering —
    // without this memory a sub pick during buffering restarted playback
    // from the beginning.
    var lastKnownPositionMs by remember { mutableLongStateOf(0L) }

    // Updated-state delegates so long-lived player listeners/closures never capture stale params.
    val latestOnStateUpdate by rememberUpdatedState(onStateUpdate)
    val latestOnTracksChanged by rememberUpdatedState(onTracksChanged)
    val latestOnVideoFormatChanged by rememberUpdatedState(onVideoFormatChanged)
    val latestOnVideoSizeChanged by rememberUpdatedState(onVideoSizeChanged)
    val latestOnChaptersChanged by rememberUpdatedState(onChaptersChanged)
    val latestOnDecoderUnsupported by rememberUpdatedState(onDecoderUnsupported)
    val latestAudioOnly by rememberUpdatedState(audioOnly)
    val latestOnFatalError by rememberUpdatedState(onFatalError)
    val latestOnBindControls by rememberUpdatedState(onBindControls)
    val latestUrl by rememberUpdatedState(url)
    val latestIsHls by rememberUpdatedState(isHls)
    val latestSpeed by rememberUpdatedState(speed)
    val latestStartPaused by rememberUpdatedState(startPaused)
    val latestSubtitles by rememberUpdatedState(subtitles)

    LaunchedEffect(player) {
        latestOnBindControls(
            {
                if (!playerReleased) runCatching {
                    if (player.isPlaying || (player.playWhenReady && player.playbackState == Player.STATE_BUFFERING)) player.pause() else player.play()
                }
            },
            { pos ->
                if (!playerReleased) runCatching {
                    player.seekTo(EnginePlaybackPolicy.clampSeekMs(pos, player.duration))
                    lastKnownPositionMs = EnginePlaybackPolicy.clampSeekMs(pos, 0L)
                }
            },
            { spd ->
                if (!playerReleased) EnginePlaybackPolicy.sanitizeSpeed(spd)?.let { safe ->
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
                // Instant path: every subtitle from the initial item is already
                // loaded as a text track (configuration id = its URL), so
                // selection is a track override — same mechanism the built-in
                // track picker uses — with no setMediaItem/prepare and hence
                // no rebuffer. Only a subtitle the item cannot contain yet
                // (e.g. the file:// track AI sync rewrites after load) falls
                // through to the rebuild below.
                val instantMatch = runCatching {
                    val groups = player.currentTracks.groups
                    val candidates = groups.flatMapIndexed { gIdx, grp ->
                        if (grp.type != C.TRACK_TYPE_TEXT) {
                            emptyList()
                        } else {
                            (0 until grp.length).map { tIdx ->
                                val fmt = grp.getTrackFormat(tIdx)
                                EnginePlaybackPolicy.ExoTextTrackCandidate(
                                    groupIndex = gIdx,
                                    trackIndex = tIdx,
                                    formatId = fmt.id,
                                    language = fmt.language,
                                    label = fmt.label,
                                )
                            }
                        }
                    }
                    val match = EnginePlaybackPolicy.matchExternalSubtitleTrack(candidates, extSub)
                    val grp = match?.let { groups.getOrNull(it.groupIndex) }
                    if (match != null && grp != null && match.trackIndex in 0 until grp.length) {
                        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                            .clearOverridesOfType(C.TRACK_TYPE_TEXT)
                            .addOverride(TrackSelectionOverride(grp.mediaTrackGroup, listOf(match.trackIndex)))
                            .build()
                        true
                    } else {
                        false
                    }
                }.getOrDefault(false)
                if (!instantMatch) {
                // Rebuild with every known subtitle (latest list, plus the
                // pick when it is not in it — e.g. an AI-synced file://
                // track created after load) so later picks instant-match.
                // Clear TEXT overrides: a stale built-in override from an
                // earlier selection otherwise outranks this item's
                // DEFAULT-flagged external track and the pick silently
                // never shows (the timing-adjust engine flip used to mask
                // it by reloading under MPV).
                val curPos = runCatching { EnginePlaybackPolicy.clampReportedMs(player.currentPosition) }.getOrDefault(0L)
                val resumeAt = if (curPos > 0L) curPos else lastKnownPositionMs
                val itemBuilder = Media3Item.Builder().setUri(latestUrl)
                if (latestIsHls) itemBuilder.setMimeType(MimeTypes.APPLICATION_M3U8)
                val subsForItem = if (latestSubtitles.any { it.url == extSub.url }) {
                    latestSubtitles
                } else {
                    latestSubtitles + extSub
                }
                itemBuilder.setSubtitleConfigurations(
                    // Cap side-loaded subs: Exo fetches every configuration at
                    // prepare, so thousands of hostile entries = fetch storm.
                    // The selected track is kept first even when the list is long.
                    EnginePlaybackPolicy.limitSubtitles(subsForItem, selectedUrl = extSub.url, max = 32).map { sub ->
                        Media3Item.SubtitleConfiguration.Builder(Uri.parse(sub.url))
                            .setId(sub.url)
                            .setMimeType(EnginePlaybackPolicy.subtitleMimeType(sub.url, formatHint = sub.format))
                            .setLanguage(sub.lang)
                            .setLabel("${sub.lang.uppercase()} · ${sub.source}")
                            .apply {
                                if (sub.url == extSub.url) setSelectionFlags(C.SELECTION_FLAG_DEFAULT)
                            }
                            .build()
                    },
                )
                runCatching {
                    player.setMediaItem(itemBuilder.build(), resumeAt)
                    lastKnownPositionMs = resumeAt
                    player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                        .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                        .clearOverridesOfType(C.TRACK_TYPE_TEXT)
                        .setPreferredTextLanguage(extSub.lang)
                        .build()
                    player.prepare()
                }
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

    LaunchedEffect(player, audioOnly) {
        if (playerReleased) return@LaunchedEffect
        runCatching {
            player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, audioOnly)
                .build()
        }
    }

    LaunchedEffect(player, muted) {
        if (playerReleased) return@LaunchedEffect
        runCatching { player.volume = if (muted) 0f else 1f }
    }

    LaunchedEffect(url) {
        if (playerReleased) return@LaunchedEffect
        firstFrameAtMs = 0L
        silentBlackLoadStartMs = SystemClock.elapsedRealtime()
        silentBlackHandedOff = false
        // Exactly one User-Agent on the wire: the datasource factory's own
        // (addon-supplied UA wins case-insensitively, else the app UA);
        // default request properties must not carry a second competing
        // entry (Media3 appends its UA after applying properties).
        val addonUserAgent = headers.entries
            .firstOrNull { it.key.equals("User-Agent", ignoreCase = true) }?.value
            ?.takeIf { it.isNotBlank() }
        httpDataSourceFactory.setUserAgent(addonUserAgent ?: Http.UA)
        val reqHeaders = headers.filterKeys { !it.equals("User-Agent", ignoreCase = true) }
        httpDataSourceFactory.setDefaultRequestProperties(reqHeaders)
        val builder = Media3Item.Builder().setUri(url)
        if (isHls) builder.setMimeType(MimeTypes.APPLICATION_M3U8)
        if (subtitles.isNotEmpty()) {
            val subConfigs = EnginePlaybackPolicy.limitSubtitles(subtitles, max = 32).map { sub ->
                val mime = EnginePlaybackPolicy.subtitleMimeType(sub.url, formatHint = sub.format)
                Media3Item.SubtitleConfiguration.Builder(Uri.parse(sub.url))
                    // URL as configuration id + source-qualified label: this is
                    // what lets selectExternalSub match an already-loaded track
                    // and switch instantly (track override) instead of
                    // rebuilding the whole media item (rebuffer).
                    .setId(sub.url)
                    .setMimeType(mime)
                    .setLanguage(sub.lang)
                    .setLabel("${sub.lang.uppercase()} · ${sub.source}")
                    .build()
            }
            builder.setSubtitleConfigurations(subConfigs)
        }
        // Start position goes through setMediaItem's startPositionMs (the
        // canonical resume-seek API) instead of seekTo-before-prepare.
        val startMs = if (resumePositionMs > 5_000L) {
            EnginePlaybackPolicy.clampSeekMs(resumePositionMs, 0L)
        } else {
            0L
        }
        lastKnownPositionMs = startMs
        runCatching {
            player.setMediaItem(builder.build(), startMs)
            player.prepare()
            player.playWhenReady = !latestStartPaused
        }
    }

    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onRenderedFirstFrame() {
                if (firstFrameAtMs == 0L) {
                    firstFrameAtMs = SystemClock.elapsedRealtime()
                }
            }

            // Real displayed video size (display aspect, e.g. 1920x804 for a
            // 2.39:1 file) — the ambient glow uses it for its picture rect so
            // letterboxed content gets the glow around the actual picture.
            override fun onVideoSizeChanged(videoSize: androidx.media3.common.VideoSize) {
                if (playerReleased) return
                if (videoSize.width > 0 && videoSize.height > 0) {
                    val sar = if (videoSize.pixelWidthHeightRatio > 0f) videoSize.pixelWidthHeightRatio else 1f
                    val dw = (videoSize.width * sar).toInt().coerceAtLeast(1)
                    val dh = videoSize.height.coerceAtLeast(1)
                    latestOnVideoSizeChanged(dw, dh)
                }
            }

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
                    if (list.size >= 128) return@forEachIndexed
                    if (grp.type == C.TRACK_TYPE_AUDIO || grp.type == C.TRACK_TYPE_TEXT) {
                        val isAudio = grp.type == C.TRACK_TYPE_AUDIO
                        for (tIdx in 0 until grp.length) {
                            if (list.size >= 128) break
                            val fmt = grp.getTrackFormat(tIdx)
                            val supported = grp.isTrackSupported(tIdx)
                            val label = listOfNotNull(
                                fmt.label?.takeIf { it.isNotBlank() }?.take(128),
                                fmt.language?.takeIf { it.isNotBlank() && it != "und" }?.uppercase()?.take(32),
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
                // Every video track beyond this device's decoders: Exo will
                // play the audio over a black surface with no error — hand
                // off to libmpv (software decode) instead of staying black.
                if (!silentBlackHandedOff) {
                    val videoGroups = tracks.groups.filter { it.type == C.TRACK_TYPE_VIDEO }
                    val anySupported = videoGroups.any { grp ->
                        (0 until grp.length).any { grp.isTrackSupported(it) }
                    }
                    if (
                        ExoSilentBlackPolicy.shouldHandoffUnsupportedVideo(
                            hasVideoTrack = videoGroups.isNotEmpty(),
                            anyVideoTrackSupported = anySupported,
                            audioOnly = latestAudioOnly,
                        )
                    ) {
                        silentBlackHandedOff = true
                        latestOnDecoderUnsupported(lastRequestedAudioHint)
                    }
                }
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
            // Detach TextureView/SubtitleView from the dying player before
            // release, and offload or pause immediately so UI teardown stays
            // responsive on slow codecs.
            runCatching { playerViewRef?.player = null }
            playerViewRef = null
            runCatching { player.pause() }
            runCatching { player.release() }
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
                val pos = EnginePlaybackPolicy.clampReportedMs(player.currentPosition)
                if (pos > 0L) lastKnownPositionMs = pos
                // Silent-black watchdog: playing, advancing, READY — but no
                // frame has ever rendered (decoder accepted the track and
                // outputs nothing). Hand off to libmpv once per url.
                if (
                    !silentBlackHandedOff &&
                    latestTracks.groups.any { it.type == C.TRACK_TYPE_VIDEO } &&
                    ExoSilentBlackPolicy.shouldHandoffNoFirstFrame(
                        audioOnly = latestAudioOnly,
                        firstFrameRendered = firstFrameAtMs > 0L,
                        elapsedSinceLoadMs = SystemClock.elapsedRealtime() - silentBlackLoadStartMs,
                        positionMs = pos,
                        isPlaying = player.isPlaying,
                        playbackReady = player.playbackState == Player.STATE_READY,
                    )
                ) {
                    silentBlackHandedOff = true
                    latestOnDecoderUnsupported(lastRequestedAudioHint)
                }
                latestOnStateUpdate(
                    intendedPlaying,
                    player.playbackState == Player.STATE_BUFFERING,
                    pos,
                    EnginePlaybackPolicy.clampReportedMs(player.bufferedPosition),
                    EnginePlaybackPolicy.clampReportedMs(player.duration),
                )
            }
            delay(500L)
        }
    }

    var lastAppliedSubtitleStyle by remember { androidx.compose.runtime.mutableStateOf<SubtitleStyleConfig?>(null) }
    AndroidView(
        factory = { ctx ->
            ((LayoutInflater.from(ctx).inflate(R.layout.flux_texture_player_view, null, false) as? PlayerView) ?: PlayerView(ctx)).apply {
                useController = false
                // Transparent letterbox: the behind-engine AmbientLightOverlay
                // shows through as the player's real background.
                setBackgroundColor(android.graphics.Color.TRANSPARENT)
                isClickable = false
                isFocusable = false
                layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                this.player = player
                playerViewRef = this
            }
        },
        update = { pv ->
            // Only touch resizeMode / subtitle style when they actually change.
            // Setting resizeMode unconditionally on every recomposition calls
            // requestLayout() on the video frame — during a volume/brightness
            // drag (controlsInteractionTick recomposes on every event) that
            // made the picture briefly shrink and snap back.
            if (pv.resizeMode != resizeMode) pv.resizeMode = resizeMode
            if (lastAppliedSubtitleStyle == subtitleStyle) return@AndroidView
            lastAppliedSubtitleStyle = subtitleStyle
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
        // Keep the video view full-size and stable (no aspect-driven resizing
        // during gestures).
        modifier = Modifier.fillMaxSize(),
    )
    androidx.compose.runtime.DisposableEffect(playerViewRef, ambientBackdrop) {
        val sv = playerViewRef?.videoSurfaceView as? SurfaceView
        if (ambientBackdrop != null && sv != null) {
            ambientBackdrop.attachSurfaceView(sv)
        }
        onDispose {
            if (sv != null) ambientBackdrop?.detachSurfaceView(sv)
        }
    }
}
