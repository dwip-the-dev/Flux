package com.dwip.flux.ui

import android.net.Uri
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
 * subtitle switching after load (external subs are added as slaves at
 * load time), no chapter metadata, and buffering is approximated as
 * "not playing" (the stall watchdog only fires while playing, so this
 * cannot false-trigger it).
 */
@Composable
internal fun VlcEngineView(
    url: String,
    headers: Map<String, String>,
    subtitles: List<SubtitleTrack>,
    resumePositionMs: Long,
    speed: Float,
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
    var tracksSent by remember(url) { mutableStateOf(false) }

    val latestOnStateUpdate by rememberUpdatedState(onStateUpdate)
    val latestOnTracksChanged by rememberUpdatedState(onTracksChanged)
    val latestOnChaptersChanged by rememberUpdatedState(onChaptersChanged)
    val latestOnFatalError by rememberUpdatedState(onFatalError)
    val latestOnBindControls by rememberUpdatedState(onBindControls)
    val latestResumePositionMs by rememberUpdatedState(resumePositionMs)
    val latestSpeed by rememberUpdatedState(speed)

    fun readTracks(): List<PlayerTrackInfo> = runCatching {
        val list = mutableListOf<PlayerTrackInfo>()
        mediaPlayer.audioTracks?.forEach { tr ->
            val label = listOfNotNull(
                tr.name?.takeIf { it.isNotBlank() },
                tr.language?.takeIf { it.isNotBlank() && it != "und" }?.uppercase(),
            ).distinct().joinToString(" · ").ifBlank { "Audio ${tr.id}" }
            list += PlayerTrackInfo(
                id = tr.id.toString(),
                label = label,
                selected = tr.id == mediaPlayer.audioTrack,
                isAudio = true,
                langHint = tr.language?.takeIf { it.isNotBlank() && it != "und" } ?: tr.name,
            )
        }
        mediaPlayer.spuTracks?.forEach { tr ->
            val label = listOfNotNull(
                tr.name?.takeIf { it.isNotBlank() },
                tr.language?.takeIf { it.isNotBlank() && it != "und" }?.uppercase(),
            ).distinct().joinToString(" · ").ifBlank { "Subtitle ${tr.id}" }
            list += PlayerTrackInfo(
                id = tr.id.toString(),
                label = label,
                selected = tr.id == mediaPlayer.spuTrack,
                isAudio = false,
                langHint = tr.language?.takeIf { it.isNotBlank() && it != "und" } ?: tr.name,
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
            runCatching { mediaPlayer.vlcVout.detachViews() }
            runCatching { mediaPlayer.stop() }
            runCatching { mediaPlayer.release() }
            runCatching { libVlc.release() }
        }
    }

    DisposableEffect(mediaPlayer) {
        val listener = object : MediaPlayer.EventListener {
            override fun onEvent(event: MediaPlayer.Event) {
                when (event.type) {
                    MediaPlayer.Event.Playing -> {
                        if (!seekedInitial && latestResumePositionMs > 5_000L) {
                            seekedInitial = true
                            runCatching { mediaPlayer.setTime(latestResumePositionMs) }
                        }
                        if (latestSpeed > 0f) {
                            runCatching { mediaPlayer.setRate(latestSpeed) }
                        }
                        latestOnStateUpdate(
                            true,
                            false,
                            mediaPlayer.time.coerceAtLeast(0L),
                            mediaPlayer.length.coerceAtLeast(0L),
                        )
                    }
                    MediaPlayer.Event.Paused, MediaPlayer.Event.Stopped -> {
                        latestOnStateUpdate(
                            false,
                            false,
                            mediaPlayer.time.coerceAtLeast(0L),
                            mediaPlayer.length.coerceAtLeast(0L),
                        )
                    }
                    MediaPlayer.Event.TimeChanged -> {
                        latestOnStateUpdate(
                            mediaPlayer.isPlaying,
                            false,
                            mediaPlayer.time.coerceAtLeast(0L),
                            mediaPlayer.length.coerceAtLeast(0L),
                        )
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
        val media = runCatching {
            val m = Media(libVlc, Uri.parse(url))
            m.addOption(":network-caching=1500")
            headers["User-Agent"]?.let { m.addOption(":http-user-agent=$it") }
            headers["Referer"]?.let { m.addOption(":http-referrer=$it") }
            subtitles.forEach { sub ->
                runCatching { m.addSlave(Media.Slave.Type.SUBTITLE, sub.url, false) }
            }
            mediaPlayer.media = m
            m
        }.getOrNull()
        if (media == null || !runCatching { mediaPlayer.play() }.isSuccess) {
            latestOnFatalError("libVLC playback error")
        }
    }

    LaunchedEffect(mediaPlayer) {
        while (true) {
            delay(500L)
            runCatching {
                val playing = mediaPlayer.isPlaying
                val pos = mediaPlayer.time.coerceAtLeast(0L)
                val dur = mediaPlayer.length.coerceAtLeast(0L)
                latestOnStateUpdate(playing, !playing, pos, dur)
                if (!tracksSent && dur > 0L) {
                    tracksSent = true
                    latestOnTracksChanged(readTracks())
                    latestOnChaptersChanged(emptyList())
                }
            }
        }
    }

    LaunchedEffect(speed) {
        if (speed > 0f) runCatching { mediaPlayer.setRate(speed) }
    }

    LaunchedEffect(mediaPlayer) {
        latestOnBindControls(
            { runCatching { if (mediaPlayer.isPlaying) mediaPlayer.pause() else mediaPlayer.play() } },
            { pos -> runCatching { mediaPlayer.setTime(pos.coerceAtLeast(0L)) } },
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
                // External subtitles are added as slaves at load time in v1;
                // switching them here is a no-op.
            },
        )
    }

    AndroidView(factory = { surfaceView }, modifier = Modifier.fillMaxSize())
}
