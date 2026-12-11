package com.dwip.flux.ui

import android.content.Context
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.view.SurfaceView
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import com.dwip.flux.data.PlayerChapter
import com.dwip.flux.data.SubtitleTrack
import kotlinx.coroutines.delay
import org.videolan.libvlc.LibVLC
import org.videolan.libvlc.Media
import org.videolan.libvlc.MediaPlayer

/**
 * libVLC engine view (third engine alongside ExoPlayer and libmpv).
 *
 * Contract mirrors the MPV engine: state polls every 500ms, tracks are
 * reported once media is loaded, and all control bindings are best-effort
 * `runCatching` calls so a codec/container libVLC can't handle surfaces as
 * a normal playback error (existing failover then takes over).
 *
 * v1 limitations vs the other engines: no subtitle styling, no external
 * subtitle switching after load (the active external sub is passed as a
 * load-time ":sub-file" media option; the player screen flips to libmpv
 * when the user picks an external sub while VLC is active), no chapter
 * metadata, and no resize/aspect control (the libVLC 3.7 surface sizing
 * API is unverified here, so the player's resize mode is ignored under
 * VLC). Audio focus is requested on Playing and abandoned on dispose,
 * mirroring the libmpv engine. Buffering is reported from playback *intent*
 * (play() called and not since paused/ended), mapped to
 * playing=intended / buffering=intended && !isPlaying like the other
 * engines, so the stall watchdog and pause curtain behave identically.
 */
@Composable
internal fun VlcEngineView(
    url: String,
    headers: Map<String, String>,
    subtitles: List<SubtitleTrack>,
    resumePositionMs: Long,
    speed: Float,
    startPaused: Boolean = false,
    activeExternalSub: SubtitleTrack? = null,
    onStateUpdate: (playing: Boolean, buffering: Boolean, posMs: Long, durMs: Long) -> Unit,
    onTracksChanged: (List<PlayerTrackInfo>) -> Unit,
    onChaptersChanged: (List<PlayerChapter>) -> Unit = {},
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
    val surfaceView = remember { SurfaceView(context) }
    val libVlc = remember {
        LibVLC(
            context,
            arrayListOf(
                "--network-caching=1500",
                "--http-reconnect",
                "--no-video-title-show",
                "--no-osd",
            ),
        )
    }
    val mediaPlayer = remember { MediaPlayer(libVlc) }
    var seekedInitial by remember(url) { mutableStateOf(false) }
    // A seek issued before the Playing event (scrub during buffering) must
    // not be overwritten by the initial resume seek on Playing.
    var userSeekedBeforePlay by remember(url) { mutableStateOf(false) }
    var tracksSent by remember(url) { mutableStateOf(false) }
    // Playback intent mirror: true from play() until an explicit pause or
    // end-of-stream. expectingPlay ignores the stale Stopped event of the
    // previous media while a new load is in flight.
    var playIntent by remember { mutableStateOf(true) }
    var ended by remember { mutableStateOf(false) }
    var expectingPlay by remember { mutableStateOf(false) }
    var currentMedia by remember { mutableStateOf<Media?>(null) }

    val latestOnStateUpdate by rememberUpdatedState(onStateUpdate)
    val latestOnTracksChanged by rememberUpdatedState(onTracksChanged)
    val latestOnChaptersChanged by rememberUpdatedState(onChaptersChanged)
    val latestOnFatalError by rememberUpdatedState(onFatalError)
    val latestOnBindControls by rememberUpdatedState(onBindControls)
    val latestResumePositionMs by rememberUpdatedState(resumePositionMs)
    val latestSpeed by rememberUpdatedState(speed)
    val latestStartPaused by rememberUpdatedState(startPaused)
    val latestActiveExternalSub by rememberUpdatedState(activeExternalSub)

    // Audio focus, mirroring the libmpv engine: request (empty listener) when
    // playback actually starts so the system can duck/pause us correctly when
    // another app takes focus, abandon on dispose. Without this libVLC keeps
    // playing at full volume over other apps after backgrounding.
    val vlcAudioManager = remember(context) { context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager }
    val legacyFocusListener = remember { AudioManager.OnAudioFocusChangeListener { } }
    var audioFocusRequest by remember { mutableStateOf<AudioFocusRequest?>(null) }

    @Suppress("DEPRECATION")
    fun requestAudioFocus() {
        val mgr = vlcAudioManager ?: return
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
                mgr.requestAudioFocus(request)
            } else {
                mgr.requestAudioFocus(legacyFocusListener, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN)
            }
        }
    }

    @Suppress("DEPRECATION")
    fun abandonAudioFocus() {
        val mgr = vlcAudioManager ?: return
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                audioFocusRequest?.let { mgr.abandonAudioFocusRequest(it) }
            } else {
                mgr.abandonAudioFocus(legacyFocusListener)
            }
        }
    }

    fun reportVlcState(actualBuffering: Boolean, posOverride: Long? = null) {
        val intended = playIntent && !ended
        latestOnStateUpdate(
            intended,
            intended && actualBuffering,
            (posOverride ?: mediaPlayer.time).coerceAtLeast(0L),
            mediaPlayer.length.coerceAtLeast(0L),
        )
    }

    fun readTracks(): List<PlayerTrackInfo> = runCatching {
        val list = mutableListOf<PlayerTrackInfo>()
        // TrackDescription in libVLC 3.7 exposes id/name only (no language).
        mediaPlayer.audioTracks?.forEach { tr ->
            val label = tr.name?.takeIf { it.isNotBlank() } ?: "Audio ${tr.id}"
            list += PlayerTrackInfo(
                id = tr.id.toString(),
                label = label,
                selected = tr.id == mediaPlayer.audioTrack,
                isAudio = true,
                langHint = tr.name,
            )
        }
        mediaPlayer.spuTracks?.forEach { tr ->
            val label = tr.name?.takeIf { it.isNotBlank() } ?: "Subtitle ${tr.id}"
            list += PlayerTrackInfo(
                id = tr.id.toString(),
                label = label,
                selected = tr.id == mediaPlayer.spuTrack,
                isAudio = false,
                langHint = tr.name,
            )
        }
        list
    }.getOrDefault(emptyList())

    // Attach the surface before any playback starts (effect order matters),
    // and release everything on dispose.
    DisposableEffect(surfaceView) {
        runCatching {
            mediaPlayer.vlcVout.setVideoView(surfaceView)
            mediaPlayer.vlcVout.attachViews()
        }
        onDispose {
            abandonAudioFocus()
            runCatching { mediaPlayer.vlcVout.detachViews() }
            runCatching { mediaPlayer.stop() }
            runCatching { mediaPlayer.release() }
            runCatching { libVlc.release() }
            runCatching { currentMedia?.release() }
        }
    }

    DisposableEffect(mediaPlayer) {
        val listener = object : MediaPlayer.EventListener {
            override fun onEvent(event: MediaPlayer.Event) {
                when (event.type) {
                    MediaPlayer.Event.Playing -> {
                        // The user may have paused while the media was still
                        // opening (toggle/setPaused clear playIntent and
                        // expectingPlay synchronously). Respect that instead
                        // of unconditionally forcing playIntent=true, which
                        // would report "playing" and resume behind the pause.
                        val pauseRequestedBeforePlay = !playIntent && !expectingPlay
                        expectingPlay = false
                        ended = false
                        if (pauseRequestedBeforePlay) {
                            runCatching { mediaPlayer.pause() }
                        } else {
                            playIntent = true
                            requestAudioFocus()
                        }
                        if (!seekedInitial && latestResumePositionMs > 5_000L) {
                            seekedInitial = true
                            if (!userSeekedBeforePlay) {
                                runCatching { mediaPlayer.setTime(latestResumePositionMs) }
                            }
                        }
                        if (latestSpeed > 0f) {
                            runCatching { mediaPlayer.setRate(latestSpeed) }
                        }
                        reportVlcState(false)
                    }
                    MediaPlayer.Event.Paused -> {
                        if (!expectingPlay) playIntent = false
                        reportVlcState(false)
                    }
                    MediaPlayer.Event.Stopped -> {
                        if (!expectingPlay) ended = true
                        reportVlcState(false)
                    }
                    MediaPlayer.Event.TimeChanged -> {
                        reportVlcState(!mediaPlayer.isPlaying)
                    }
                    MediaPlayer.Event.EncounteredError -> {
                        latestOnFatalError("libVLC playback error")
                    }
                    else -> Unit
                }
            }
        }
        runCatching { mediaPlayer.setEventListener(listener) }
        onDispose { runCatching { mediaPlayer.setEventListener(null) } }
    }

    LaunchedEffect(url) {
        seekedInitial = false
        tracksSent = false
        playIntent = !latestStartPaused
        ended = false
        expectingPlay = !latestStartPaused
        val previousMedia = currentMedia
        val media = runCatching {
            val m = Media(libVlc, Uri.parse(url))
            m.addOption(":network-caching=1500")
            headers["User-Agent"]?.let { m.addOption(":http-user-agent=$it") }
            headers["Referer"]?.let { m.addOption(":http-referrer=$it") }
            headers["Cookie"]?.let { m.addOption(":http-cookie=$it") }
            // External subs cannot be switched after load in v1 (libVLC
            // 3.7's slave API is unusable here); pass the active/first
            // external sub as a load-time media option instead.
            val subFile = latestActiveExternalSub?.url ?: subtitles.firstOrNull()?.url
            subFile?.takeIf { it.isNotBlank() }?.let { m.addOption(":sub-file=$it") }
            mediaPlayer.media = m
            m
        }.getOrNull()
        if (media != null) {
            currentMedia = media
            runCatching { previousMedia?.release() }
        }
        if (media == null || (!latestStartPaused && !runCatching { mediaPlayer.play() }.isSuccess)) {
            latestOnFatalError("libVLC playback error")
        }
    }

    LaunchedEffect(mediaPlayer) {
        while (true) {
            delay(500L)
            runCatching {
                val dur = mediaPlayer.length.coerceAtLeast(0L)
                // Before the initial resume seek lands, time reads 0; report
                // the resume target instead of regressing the position to 0.
                // Once the user has scrubbed pre-play, their target wins.
                val posOverride = if (!seekedInitial && !userSeekedBeforePlay && latestResumePositionMs > 5_000L) {
                    latestResumePositionMs
                } else {
                    null
                }
                // End-of-stream: libVLC signals EOF with an event this file
                // does not rely on (and whose constant is unverified here),
                // after which isPlaying stays false while playIntent is
                // still true. Without detecting it the poll below reports
                // intended-playing + buffering forever at EOF — spinner stuck
                // until the stall watchdog fails over at the end of the
                // movie. Detect EOF from the position/length the poll
                // already reads (only when a play was actually requested).
                if (playIntent && !ended && !expectingPlay && dur > 0L && mediaPlayer.time >= dur) {
                    ended = true
                }
                reportVlcState(!mediaPlayer.isPlaying, posOverride)
                // Tracks are populated once playback starts even when the
                // container reports no duration (length stays 0), so don't
                // gate the one-shot track report on dur alone.
                if (!tracksSent && (dur > 0L || mediaPlayer.isPlaying)) {
                    // Only latch once tracks are actually populated: a
                    // one-shot empty report at load would leave the picker
                    // empty for the whole session (tracksSent never reset).
                    val reportedTracks = readTracks()
                    if (reportedTracks.isNotEmpty()) {
                        tracksSent = true
                        latestOnTracksChanged(reportedTracks)
                        latestOnChaptersChanged(emptyList())
                    }
                }
            }
        }
    }

    LaunchedEffect(speed) {
        if (speed > 0f) runCatching { mediaPlayer.setRate(speed) }
    }

    LaunchedEffect(mediaPlayer) {
        latestOnBindControls(
            {
                if (playIntent && !ended) {
                    playIntent = false
                    expectingPlay = false
                    runCatching { mediaPlayer.pause() }
                } else {
                    playIntent = true
                    ended = false
                    expectingPlay = true
                    runCatching { mediaPlayer.play() }
                }
            },
            { pos ->
                if (!seekedInitial) userSeekedBeforePlay = true
                runCatching { mediaPlayer.setTime(pos.coerceAtLeast(0L)) }
            },
            { spd -> if (spd > 0f) runCatching { mediaPlayer.setRate(spd) } },
            { track, isAudio ->
                if (track == null) {
                    if (!isAudio) runCatching { mediaPlayer.setSpuTrack(-1) }
                } else {
                    val tid = track.id.toIntOrNull()
                    if (tid != null) {
                        runCatching {
                            if (isAudio) mediaPlayer.setAudioTrack(tid) else mediaPlayer.setSpuTrack(tid)
                        }
                    }
                }
                latestOnTracksChanged(readTracks())
            },
            { _ ->
                // External subs are a load-time ":sub-file" option in v1;
                // the player screen flips to libmpv on pick. No-op here.
            },
            { paused ->
                // Idempotent intent setter, unlike the toggle above: only
                // pause when intended-playing, only play when intended-paused
                // or ended (replay), so a late automatic pause can never
                // resume playback the user just paused (and vice versa).
                if (paused) {
                    if (playIntent && !ended) {
                        playIntent = false
                        expectingPlay = false
                        runCatching { mediaPlayer.pause() }
                    }
                } else {
                    if (!playIntent || ended) {
                        playIntent = true
                        ended = false
                        expectingPlay = true
                        runCatching { mediaPlayer.play() }
                    }
                }
            },
        )
    }

    AndroidView(factory = { surfaceView }, modifier = Modifier.fillMaxSize())
}
