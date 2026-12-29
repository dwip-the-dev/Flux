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
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import com.dwip.flux.data.Http
import com.dwip.flux.data.PlayerChapter
import com.dwip.flux.data.SubtitleTrack
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import org.videolan.libvlc.LibVLC
import org.videolan.libvlc.Media
import org.videolan.libvlc.MediaPlayer
import org.videolan.libvlc.interfaces.IMedia

private val vlcTeardownExecutor = Executors.newSingleThreadExecutor { r ->
    Thread(r, "FluxVlcTeardown").apply { isDaemon = true }
}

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
 * load-time ":sub-file" media option; post-load picks use `addSlave`
 * (verified, with a libmpv flip fallback when it doesn't stick)), no chapter
 * metadata, and no resize/aspect control (the libVLC 3.7 surface sizing
 * API is unverified here, so the player's resize mode is ignored under
 * VLC). Audio focus is requested on Playing and abandoned on dispose,
 * mirroring the libmpv engine. Buffering is reported from playback *intent*
 * (play() called and not since paused/ended), mapped to
 * playing=intended / buffering=intended && !isPlaying like the other
 * engines, so the stall watchdog and pause curtain behave identically.
 */
private fun buildVlcMedia(
    libVlc: LibVLC,
    url: String,
    headers: Map<String, String>,
    subtitleUrl: String?,
    audioOnly: Boolean,
): Media {
    val m = Media(libVlc, Uri.parse(url))
    m.addOption(":network-caching=1500")
    // Header keys arrive verbatim from addon/resolver JSON and are not
    // case-normalized (the MPV engine already looks its User-Agent up
    // case-insensitively); an exact-case lookup here silently dropped e.g.
    // "user-agent" and left libVLC's default UA to be 403'd. Fall back to
    // Http.UA like Exo/MPV do.
    fun headerValue(name: String): String? =
        headers.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value
            ?.replace(Regex("[\\r\\n\\x00-\\x1F\\x7F]"), " ")
    m.addOption(":http-user-agent=${headerValue("User-Agent") ?: Http.UA}")
    headerValue("Referer")?.let { m.addOption(":http-referrer=$it") }
    headerValue("Cookie")?.let { m.addOption(":http-cookie=$it") }
    // External subs cannot be switched after load in v1 (libVLC 3.7's slave
    // API is unusable here); pass the active/first external sub as a
    // load-time media option instead.
    subtitleUrl?.takeIf { it.isNotBlank() }?.let { m.addOption(":sub-file=$it") }
    if (audioOnly) m.addOption(":no-video")
    return m
}

@Composable
internal fun VlcEngineView(
    url: String,
    headers: Map<String, String>,
    subtitles: List<SubtitleTrack>,
    resumePositionMs: Long,
    speed: Float,
    startPaused: Boolean = false,
    audioOnly: Boolean = false,
    muted: Boolean = false,
    activeExternalSub: SubtitleTrack? = null,
    onStateUpdate: (playing: Boolean, buffering: Boolean, posMs: Long, durMs: Long) -> Unit,
    onTracksChanged: (List<PlayerTrackInfo>) -> Unit,
    onChaptersChanged: (List<PlayerChapter>) -> Unit = {},
    onFatalError: (String) -> Unit,
    onExternalSubUnsupported: () -> Unit = {},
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
        runCatching {
            LibVLC(
                context.applicationContext,
                arrayListOf(
                    "--network-caching=1500",
                    "--http-reconnect",
                    "--no-video-title-show",
                    "--no-osd",
                ),
            )
        }.getOrNull()
    }
    val mediaPlayer = remember(libVlc) {
        libVlc?.let { runCatching { MediaPlayer(it) }.getOrNull() }
    }
    val latestOnFatalErrorInit by rememberUpdatedState(onFatalError)
    if (libVlc == null || mediaPlayer == null) {
        LaunchedEffect(Unit) {
            runCatching { mediaPlayer?.release() }
            runCatching { libVlc?.release() }
            latestOnFatalErrorInit("libVLC unavailable")
        }
        return
    }
    var seekedInitial by remember(url) { mutableStateOf(false) }
    // Keyed by URL: an unkeyed pending seek from the previous media (e.g.
    // armed by a cast-toggle reload) must never fire into the next
    // episode/source that happens to load before a Playing event.
    var pendingSeekMs by remember(url) { mutableLongStateOf(-1L) }
    // User track picks survive a cast-toggle reload (same URL, new
    // Media): the engine resets to defaults on reload, so re-apply
    // these instead of silently reverting the listener's choices.
    var preservedAudioTrackId by remember { mutableStateOf<Int?>(null) }
    var preservedSpuTrackId by remember { mutableStateOf<Int?>(null) }
    var audioOnlyReloadArmed by remember { mutableStateOf(false) }
    // A seek issued before the Playing event (scrub during buffering) must
    // not be overwritten by the initial resume seek on Playing.
    var userSeekedBeforePlay by remember(url) { mutableStateOf(false) }
    var tracksSent by remember(url) { mutableStateOf(false) }
    // Signature (id/audio/selected per track) of the last list sent to the
    // parent, so the poll can re-report when late ES tracks appear or a
    // selection settles, instead of the one-shot latch losing them.
    var trackSignature by remember(url) { mutableStateOf("") }
    // Playback intent mirror: true from play() until an explicit pause or
    // end-of-stream. expectingPlay ignores the stale Stopped event of the
    // previous media while a new load is in flight.
    var playIntent by remember { mutableStateOf(true) }
    var ended by remember { mutableStateOf(false) }
    var expectingPlay by remember { mutableStateOf(false) }
    var currentMedia by remember { mutableStateOf<Media?>(null) }
    // Set first thing on dispose (both effects below). libVLC delivers
    // events on its own event thread, so a callback already in flight can
    // overlap the main-thread release sequence; every entry point checks
    // this before touching mediaPlayer so nothing runs against a
    // released native player (parent-held control bindings included).
    val vlcDisposed = remember { AtomicBoolean(false) }
    val vlcScope = rememberCoroutineScope()
    // Subtitle URLs already hot-added via addSlave for THIS media, so
    // re-picks don't stack duplicate SPU tracks. Keyed on the media URL:
    // subtitles are per-media, and a set scoped only to the composition
    // leaked across episodes/source switches (a re-picked subtitle was
    // wrongly treated as already added and silently never rendered).
    var addedSubUrls by remember(VlcSubtitleDedupePolicy.key(url)) {
        mutableStateOf<Set<String>>(emptySet())
    }

    val latestOnStateUpdate by rememberUpdatedState(onStateUpdate)
    val latestOnTracksChanged by rememberUpdatedState(onTracksChanged)
    val latestOnChaptersChanged by rememberUpdatedState(onChaptersChanged)
    val latestOnFatalError by rememberUpdatedState(onFatalError)
    val latestOnExternalSubUnsupported by rememberUpdatedState(onExternalSubUnsupported)
    val latestOnBindControls by rememberUpdatedState(onBindControls)
    val latestResumePositionMs by rememberUpdatedState(resumePositionMs)
    val latestSpeed by rememberUpdatedState(speed)
    val latestStartPaused by rememberUpdatedState(startPaused)
    val latestAudioOnly by rememberUpdatedState(audioOnly)
    val latestActiveExternalSub by rememberUpdatedState(activeExternalSub)

    // LAN-cast mirror mode: mute silences the phone in PC-audio routing
    // (video-off applies at media load via :no-video; the black overlay
    // covers the transition for mid-stream toggles).
    LaunchedEffect(muted) {
        if (!vlcDisposed.get()) runCatching { mediaPlayer.volume = if (muted) 0 else 100 }
    }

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
        if (vlcDisposed.get()) return
        // Called from libVLC's event thread: a dispose can slip between the
        // flag check and the native getters, so wrap them rather than crash.
        val pos = runCatching { posOverride ?: mediaPlayer.time }.getOrDefault(0L)
        val length = runCatching { mediaPlayer.length }.getOrDefault(0L)
        if (vlcDisposed.get()) return
        val intended = playIntent && !ended
        latestOnStateUpdate(
            intended,
            intended && actualBuffering,
            EnginePlaybackPolicy.clampReportedMs(pos),
            EnginePlaybackPolicy.clampReportedMs(length),
        )
    }

    fun readTracks(): List<PlayerTrackInfo> = runCatching {
        val list = mutableListOf<PlayerTrackInfo>()
        if (vlcDisposed.get()) return@runCatching list
        // TrackDescription in libVLC 3.7 exposes id/name only (no language).
        // Caps: crafted containers can advertise thousands of tracks and
        // multi-KB names re-read on every poll.
        mediaPlayer.audioTracks?.take(128)?.forEach { tr ->
            val label = tr.name?.takeIf { it.isNotBlank() }?.take(128) ?: "Audio ${tr.id}"
            list += PlayerTrackInfo(
                id = tr.id.toString(),
                label = label,
                selected = tr.id == mediaPlayer.audioTrack,
                isAudio = true,
                langHint = tr.name?.take(128),
            )
        }
        mediaPlayer.spuTracks?.take(128)?.forEach { tr ->
            val label = tr.name?.takeIf { it.isNotBlank() }?.take(128) ?: "Subtitle ${tr.id}"
            list += PlayerTrackInfo(
                id = tr.id.toString(),
                label = label,
                selected = tr.id == mediaPlayer.spuTrack,
                isAudio = false,
                langHint = tr.name?.take(128),
            )
        }
        list
    }.getOrDefault(emptyList())

    // Sends [list] to the parent only when it actually changed since the
    // last send: libVLC populates ES tracks asynchronously (an audio-only
    // first report is possible while a subtitle slave is still being
    // added), and the old one-shot latch lost every later track for the
    // whole session. The signature also covers selection settling after
    // setAudioTrack/setSpuTrack, which the immediate post-pick read can
    // miss. Empty lists never latch (see the original poll comment).
    fun reportTracks(list: List<PlayerTrackInfo>) {
        if (list.isEmpty()) return
        val signature = list.joinToString(",") { "${it.id}:${it.isAudio}:${it.selected}" }
        if (signature == trackSignature) return
        trackSignature = signature
        if (!tracksSent) {
            tracksSent = true
            latestOnChaptersChanged(emptyList())
        }
        latestOnTracksChanged(list)
    }

    // Attach the surface before any playback starts (effect order matters),
    // and release everything on dispose.
    DisposableEffect(surfaceView) {
        runCatching {
            mediaPlayer.vlcVout.setVideoView(surfaceView)
            mediaPlayer.vlcVout.attachViews()
        }
        onDispose {
            vlcDisposed.set(true)
            abandonAudioFocus()
            runCatching { mediaPlayer.setEventListener(null) }
            runCatching { mediaPlayer.vlcVout.detachViews() }
            val mediaToRelease = currentMedia
            currentMedia = null
            // Offload native stop()/release() off the main UI thread: libVLC's
            // libvlc_media_player_stop() calls vlc_join() and blocks while
            // tearing down an active HTTP/demuxer input, which previously froze
            // input and triggered ANRs when cycling away from VLC.
            runCatching {
                vlcTeardownExecutor.execute {
                    runCatching { mediaPlayer.stop() }
                    runCatching { mediaPlayer.release() }
                    // Media belongs to the LibVLC instance: release it before
                    // the instance itself.
                    runCatching { mediaToRelease?.release() }
                    runCatching { libVlc.release() }
                }
            }
        }
    }

    DisposableEffect(mediaPlayer) {
        val listener = object : MediaPlayer.EventListener {
            override fun onEvent(event: MediaPlayer.Event) {
                if (vlcDisposed.get()) return
                val eventType = event.type
                vlcScope.launch(Dispatchers.Main) {
                    if (vlcDisposed.get()) return@launch
                    when (eventType) {
                        MediaPlayer.Event.Playing -> {
                            val pauseRequestedBeforePlay = !playIntent && !expectingPlay
                            expectingPlay = false
                            ended = false
                            if (pauseRequestedBeforePlay) {
                                runCatching { mediaPlayer.pause() }
                            } else {
                                playIntent = true
                                requestAudioFocus()
                            }
                            if (pendingSeekMs >= 0L) {
                                val targetMs = pendingSeekMs
                                pendingSeekMs = -1L
                                seekedInitial = true
                                runCatching {
                                    val durMs = runCatching { mediaPlayer.length }.getOrDefault(0L)
                                    mediaPlayer.setTime(EnginePlaybackPolicy.clampSeekMs(targetMs, durMs))
                                }
                            } else if (!seekedInitial && latestResumePositionMs > 5_000L) {
                                seekedInitial = true
                                if (!userSeekedBeforePlay) {
                                    runCatching {
                                        val durMs = runCatching { mediaPlayer.length }.getOrDefault(0L)
                                        mediaPlayer.setTime(EnginePlaybackPolicy.clampSeekMs(latestResumePositionMs, durMs))
                                    }
                                }
                            }
                            EnginePlaybackPolicy.sanitizeSpeed(latestSpeed)?.let { safeSpeed ->
                                runCatching { mediaPlayer.setRate(safeSpeed) }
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
        }
        runCatching { mediaPlayer.setEventListener(listener) }
        onDispose {
            vlcDisposed.set(true)
            runCatching { mediaPlayer.setEventListener(null) }
        }
    }

    LaunchedEffect(url) {
        if (vlcDisposed.get()) return@LaunchedEffect
        seekedInitial = false
        pendingSeekMs = -1L
        preservedAudioTrackId = null
        preservedSpuTrackId = null
        tracksSent = false
        playIntent = !latestStartPaused
        ended = false
        expectingPlay = !latestStartPaused
        val previousMedia = currentMedia
        val media = runCatching {
            val subFile = latestActiveExternalSub?.url ?: subtitles.firstOrNull()?.url
            val m = buildVlcMedia(libVlc, url, headers, subFile, latestAudioOnly)
            if (vlcDisposed.get()) {
                runCatching { m.release() }
                return@LaunchedEffect
            }
            mediaPlayer.media = m
            m
        }.getOrNull()
        if (media != null && !vlcDisposed.get()) {
            currentMedia = media
            runCatching { previousMedia?.release() }
        }
        if (vlcDisposed.get()) return@LaunchedEffect
        // play() is void in this libVLC binding: a throw is the only
        // synchronous failure signal (there is no Boolean result to
        // check); async start failures still surface via the event
        // listener / stall watchdog.
        val playThrew = if (latestStartPaused) {
            false
        } else {
            try {
                mediaPlayer.play()
                false
            } catch (_: Exception) {
                true
            }
        }
        val playStarted = latestStartPaused || !playThrew
        if (media == null || !playStarted) {
            latestOnFatalError("libVLC playback error")
        }
    }

    // LAN-cast mirror toggles reload the media so :no-video applies (and
    // undoes) immediately instead of waiting for the next load, preserving
    // the current position via pendingSeekMs.
    LaunchedEffect(audioOnly) {
        if (!audioOnlyReloadArmed) {
            audioOnlyReloadArmed = true
            return@LaunchedEffect
        }
        if (vlcDisposed.get()) return@LaunchedEffect
        val posMs = runCatching { mediaPlayer.time }.getOrDefault(0L).coerceAtLeast(0L)
        // Toggling while still buffering reads time=0; arming a 0 seek
        // would clobber the resume position when Playing lands. Fall
        // back to the resume target, or to no pending seek at all.
        val resumeFallback = if (!seekedInitial && latestResumePositionMs > 5_000L) {
            latestResumePositionMs
        } else {
            -1L
        }
        pendingSeekMs = if (posMs > 0L) posMs else resumeFallback
        userSeekedBeforePlay = posMs > 0L
        val previousMedia = currentMedia
        val media = runCatching {
            val subFile = latestActiveExternalSub?.url ?: subtitles.firstOrNull()?.url
            val m = buildVlcMedia(libVlc, url, headers, subFile, audioOnly)
            mediaPlayer.media = m
            m
        }.getOrNull()
        if (media != null) {
            currentMedia = media
            addedSubUrls = emptySet()
            expectingPlay = playIntent
            runCatching { previousMedia?.release() }
            if (playIntent) runCatching { mediaPlayer.play() }
        }
    }

    LaunchedEffect(mediaPlayer) {
        while (true) {
            delay(500L)
            if (vlcDisposed.get()) continue
            runCatching {
                val dur = EnginePlaybackPolicy.clampReportedMs(mediaPlayer.length)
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
                // ...but only once actually stopped: at a live edge (or
                // the final frame before EndReached is processed) time can
                // momentarily reach dur while isPlaying is still true, and
                // latching ended there is sticky (only a Playing event
                // clears it), stranding the HUD in "not playing" while
                // playback continues.
                if (playIntent && !ended && !expectingPlay && !mediaPlayer.isPlaying && dur > 0L && mediaPlayer.time >= dur) {
                    ended = true
                }
                reportVlcState(!mediaPlayer.isPlaying, posOverride)
                // Tracks are populated once playback starts even when the
                // container reports no duration (length stays 0), so don't
                // gate the track report on dur alone. reportTracks only
                // sends once tracks are actually populated and only again
                // when the track signature changes, so late ES tracks and
                // settled selections still reach the picker without
                // spamming the parent every poll.
                if (dur > 0L || mediaPlayer.isPlaying) {
                    val trackList = readTracks()
                    // A cast-toggle reload recreated the Media with
                    // default selections; put the user's picks back
                    // before reporting, so the parent picker never
                    // shows (or keeps) the wrong track as selected.
                    preservedAudioTrackId?.let { pid ->
                        if (trackList.any { it.isAudio && it.id.toIntOrNull() == pid } &&
                            mediaPlayer.audioTrack != pid
                        ) {
                            runCatching { mediaPlayer.setAudioTrack(pid) }
                        }
                    }
                    preservedSpuTrackId?.let { pid ->
                        if (pid == -1 || trackList.any { !it.isAudio && it.id.toIntOrNull() == pid }) {
                            if (mediaPlayer.spuTrack != pid) {
                                runCatching { mediaPlayer.setSpuTrack(pid) }
                            }
                        }
                    }
                    reportTracks(readTracks())
                }
            }
        }
    }

    LaunchedEffect(speed) {
        if (!vlcDisposed.get()) {
            EnginePlaybackPolicy.sanitizeSpeed(speed)?.let { safeSpeed ->
                runCatching { mediaPlayer.setRate(safeSpeed) }
            }
        }
    }

    LaunchedEffect(mediaPlayer) {
        latestOnBindControls(
            {
                if (vlcDisposed.get()) Unit else if (playIntent && !ended) {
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
                if (!vlcDisposed.get()) {
                    if (!seekedInitial) userSeekedBeforePlay = true
                    val durMs = runCatching { mediaPlayer.length }.getOrDefault(0L)
                    runCatching {
                        mediaPlayer.setTime(EnginePlaybackPolicy.clampSeekMs(pos, durMs))
                    }
                }
            },
            { spd ->
                if (!vlcDisposed.get()) {
                    EnginePlaybackPolicy.sanitizeSpeed(spd)?.let { safeSpeed ->
                        runCatching { mediaPlayer.setRate(safeSpeed) }
                    }
                }
            },
            { track, isAudio ->
                if (!vlcDisposed.get()) {
                    if (track == null) {
                        if (!isAudio) {
                            preservedSpuTrackId = -1
                            runCatching { mediaPlayer.setSpuTrack(-1) }
                        }
                    } else {
                        val tid = track.id.toIntOrNull()
                        if (tid != null) {
                            if (isAudio) {
                                preservedAudioTrackId = tid
                            } else {
                                preservedSpuTrackId = tid
                            }
                            runCatching {
                                if (isAudio) mediaPlayer.setAudioTrack(tid) else mediaPlayer.setSpuTrack(tid)
                            }
                        }
                    }
                    reportTracks(readTracks())
                }
            },
            { extSub ->
                // Instant path: libVLC hot-adds slaves without restarting the
                // media. Track discovery is asynchronous on libVLC's input
                // thread, so verify by polling for SPU growth (~1.5s) before
                // declaring failure; anything else flips to libmpv via the
                // callback (the previous behaviour), so a slave that silently
                // no-ops can never strand the user subtitle-less in VLC.
                if (!vlcDisposed.get()) {
                    if (extSub.url in addedSubUrls) {
                        reportTracks(readTracks())
                    } else {
                        vlcScope.launch {
                            val verified = runCatching {
                                if (vlcDisposed.get()) return@runCatching false
                                val before = mediaPlayer.spuTracks?.size ?: 0
                                val ok = mediaPlayer.addSlave(
                                    IMedia.Slave.Type.Subtitle,
                                    Uri.parse(extSub.url),
                                    true,
                                )
                                if (!ok) {
                                    false
                                } else {
                                    var grew = false
                                    repeat(10) {
                                        if (vlcDisposed.get()) return@runCatching grew
                                        if ((mediaPlayer.spuTracks?.size ?: 0) > before) {
                                            grew = true
                                            return@repeat
                                        }
                                        delay(150L)
                                    }
                                    grew
                                }
                            }.getOrDefault(false)
                            if (vlcDisposed.get()) return@launch
                            if (verified) {
                                addedSubUrls = addedSubUrls + extSub.url
                                reportTracks(readTracks())
                            } else if (latestActiveExternalSub?.url == extSub.url) {
                                latestOnExternalSubUnsupported()
                            }
                        }
                    }
                }
            },
            { paused ->
                // Idempotent intent setter, unlike the toggle above: only
                // pause when intended-playing, only play when intended-paused
                // or ended (replay), so a late automatic pause can never
                // resume playback the user just paused (and vice versa).
                if (!vlcDisposed.get()) {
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
                }
            },
        )
    }

    AndroidView(factory = { surfaceView }, modifier = Modifier.fillMaxSize())
}
