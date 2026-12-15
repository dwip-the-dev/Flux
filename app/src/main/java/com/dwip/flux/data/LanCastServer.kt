package com.dwip.flux.data

import android.os.SystemClock
import com.dwip.flux.ui.HlsPlaylistRewriter
import okhttp3.Request
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.security.SecureRandom
import java.util.Collections
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/** Snapshot of the stream the LAN server currently serves to the PC page. */
data class LanStream(
    val url: String,
    val headers: Map<String, String> = emptyMap(),
    val isHls: Boolean = false,
    val title: String = "",
    val resumeMs: Long = 0L,
    val subtitleUrl: String? = null,
    /** True when the phone must transcode/remux this stream for the PC browser (10-bit/MKV/etc.). */
    val transcode: Boolean = false,
    /** Preferred audio language (from the player's audio hint) for track selection. */
    val audioLangHint: String? = null,
)



/**
 * Phone-hosted LAN server for Play-on-PC: serves a minimal stream page at
 * `/`, range-proxies the current direct media at `/stream`, rewrites and
 * proxies HLS playlists/segments (under `/hls/` and `/seg/`), serves
 * subtitle text at `/subtitle`, and publishes the phone playback state at
 * `/state` so the PC page mirrors the phone timeline (phone is master;
 * the page applies seek/rate corrections itself).
 *
 * Raw sockets on purpose: no new dependency, full control over Range
 * passthrough (browser `<video>` seeking depends on 206 relaying), and
 * `Connection: close` framing keeps every response trivially correct.
 * Every route requires the per-start token (`?t=…`, embedded in the link
 * the user opens); threads are daemons and client sockets are tracked so
 * [stop] tears everything down immediately.
 */
class FluxLanServer(
    private val cacheDir: File,
    savedToken: String = "",
) {

    /** Audio routing: true = sound plays on the phone speaker (PC muted). */
    @Volatile
    var audioToPhone: Boolean = true

    // PC-page subtitle styling mirrored from the phone's subtitle settings.
    @Volatile
    private var subtitleFontSizeSpValue: Float = 20f

    @Volatile
    private var subtitleBgOpacityValue: Float = 0.55f

    @Volatile
    private var subtitleTextColorValue: Long = 0xFFFFFFFFL

    fun updateSubtitleStyle(fontSizeSp: Float, backgroundOpacity: Float, textColorHex: Long) {
        subtitleFontSizeSpValue = fontSizeSp
        subtitleBgOpacityValue = backgroundOpacity
        subtitleTextColorValue = textColorHex
    }

    @Volatile
    private var stream: LanStream? = null

    // Phone-master mirror state, pushed by PlayerScreen at 2x/sec; the PC
    // page polls /state and follows this timeline (seek/rate corrections).
    @Volatile
    private var phonePosMsValue: Long = 0L

    @Volatile
    private var phonePausedValue: Boolean = true

    @Volatile
    private var phoneDurationMsValue: Long = 0L

    @Volatile
    private var phoneSpeedValue: Float = 1f

    @Volatile
    private var phoneStateWallMs: Long = 0L

    private val phoneStateSeq = java.util.concurrent.atomic.AtomicInteger(0)

    /**
     * User-trimmed A/V sync offset (ms, -3000..3000): added to the mirror
     * target on the browser page. Positive = show a later frame (picture
     * was behind the phone sound). Adjusted from the black-screen
     * sync stepper while casting; reset on new cast/core stream change.
     */
    @Volatile
    private var manualSyncMsValue: Int = 0

    fun manualSyncMs(): Int = manualSyncMsValue

    fun setManualSyncMs(valueMs: Int) {
        manualSyncMsValue = valueMs.coerceIn(-3_000, 3_000)
    }

    /**
     * Smoothed phone-audio lead over the PC video (ms, -1 = unknown),
     * measured from PC health samples: how far the picture on the
     * browser device lags the sound coming from this phone. The page
     * shifts its mirror target back by this much so lip sync lands.
     */
    @Volatile
    private var audioDelayMsValue: Double = -1.0

    /** Whether the PC page last reported itself buffering (freshness-checked via [pcBufferingNow]). */
    @Volatile
    private var pcBufferingValue: Boolean = false

    fun pcBufferingNow(): Boolean =
        pcBufferingValue && SystemClock.elapsedRealtime() - lastPcPollMs < 3_000L

    /** Phone position extrapolated to now (the page does the same client-side for its seeks). */
    private fun extrapolatedPhonePosMs(nowMs: Long): Long {
        val pos = phonePosMsValue
        if (phonePausedValue || phoneStateWallMs <= 0L) return pos
        return pos + ((nowMs - phoneStateWallMs).coerceAtLeast(0L) * phoneSpeedValue).toLong()
    }

    @Volatile
    private var audioLangValue: String? = null

    @Volatile
    private var subtitleLangValue: String? = null

    /** Whether the PC page reports itself playing (heartbeat via /control pcState + /state polls). */
    @Volatile
    private var pcPlayingValue: Boolean = false

    @Volatile
    private var lastPcPollMs: Long = 0L

    /** True only while the PC page is polling AND reports playing — drives the phone's black-screen mode. */
    fun pcPlayingNow(): Boolean =
        pcPlayingValue && SystemClock.elapsedRealtime() - lastPcPollMs < 3_000L

    /** True while the PC page has connected and polled recently (freshness-checked, unlike the one-shot callback). */
    fun pcConnectedNow(): Boolean =
        connectedFired.get() && SystemClock.elapsedRealtime() - lastPcPollMs < 3_000L

    @Volatile
    private var streamSeq: Int = 0

    @Volatile
    private var serverSocket: ServerSocket? = null

    @Volatile
    private var port: Int = -1

    @Volatile
    private var boundIp: String? = null

    @Volatile
    private var token: String = savedToken.ifBlank { randomToken() }

    /**
     * Immutable snapshot of every playlist index space, published as one
     * assignment: concurrent variant fetches can never lose each other's
     * entries or leave key URIs pointing into a variant's segment list,
     * and stale fetches (started before a stream switch) are discarded
     * via [playlistGeneration] instead of committing over the new stream.
     * Master-level keys live in their own space (`/segkey/…`, per-slot
     * `/segk/{slot}/…` for nested masters), never under a variant's
     * segment prefix.
     */
    private data class PlaylistState(
        val variantUrls: List<String> = emptyList(),
        val segmentsByVariant: Map<Int, List<String>> = emptyMap(),
        val masterKeyUrls: List<String> = emptyList(),
        val masterKeyUrlsByVariant: Map<Int, List<String>> = emptyMap(),
    )

    @Volatile
    private var playlistState = PlaylistState()

    @Volatile
    private var playlistGeneration: Int = 0

    private val playlistLock = Any()
    private val lifecycleLock = Any()

    /** Subtitle cache as one immutable (url, text) pair — never torn reads. */
    @Volatile
    private var subtitleCache: Pair<String, String>? = null

    @Volatile
    private var onPcConnected: (() -> Unit)? = null

    @Volatile
    private var transcoder: LanCastTranscoder? = null



    private val running = AtomicBoolean(false)
    private val connectedFired = AtomicBoolean(false)
    private val clients: MutableSet<Socket> = Collections.synchronizedSet(mutableSetOf())
    private val activeCalls: MutableSet<okhttp3.Call> = Collections.synchronizedSet(mutableSetOf())

    @Volatile
    private var executor = newExecutor()

    val isRunning: Boolean get() = running.get()

    fun updatePhoneState(
        posMs: Long,
        paused: Boolean,
        durationMs: Long,
        speed: Float,
        audioLangHint: String? = null,
        subtitleLangHint: String? = null,
    ) {
        phonePosMsValue = posMs.coerceAtLeast(0L)
        phonePausedValue = paused
        phoneDurationMsValue = durationMs.coerceAtLeast(0L)
        phoneSpeedValue = if (speed.isFinite() && speed > 0f) speed else 1f
        phoneStateWallMs = SystemClock.elapsedRealtime()
        phoneStateSeq.incrementAndGet()
        audioLangValue = audioLangHint
        subtitleLangValue = subtitleLangHint
    }

    @Volatile
    private var pendingControlAction: String? = null

    @Volatile
    private var pendingControlPosMs: Long = -1L

    /** Returns and clears the latest PC-issued control command, if any. */
    fun consumeControl(): Pair<String, Long>? {
        val action = pendingControlAction ?: return null
        val pos = pendingControlPosMs
        pendingControlAction = null
        pendingControlPosMs = -1L
        return action to pos
    }

    fun transcodeFailure(): String? = transcoder?.failure

    /**
     * Binds the first free port in 8765..8775 and starts accepting.
     * Returns the shareable LAN URL (with token). Throws [IOException]
     * when no port/address is available. Must be called off the main thread.
     */
    fun start(stream: LanStream, onPcConnected: () -> Unit): String {
        // Serialized with stop()/updateStream(): concurrent starts can
        // never double-bind and leak a listener, and a stop landing
        // mid-bind cannot leave a half-started server behind.
        synchronized(lifecycleLock) {
            check(running.compareAndSet(false, true)) { "LAN server already running" }
            try {
                this.stream = stream
                this.onPcConnected = onPcConnected
                connectedFired.set(false)
                streamSeq = 0
                audioDelayMsValue = -1.0
                manualSyncMsValue = 0
                pcBufferingValue = false
                synchronized(playlistLock) {
                    playlistGeneration += 1
                    playlistState = PlaylistState()
                }
                subtitleCache = null
                // Token is stable across restarts (persisted by the caller) so the
                // bookmarked PC link never changes between sessions.
                executor = newExecutor()
                val ip = lanIpv4() ?: throw IOException("no LAN address")
                var bound: ServerSocket? = null
                var lastError: Exception? = null
                var chosenPort = -1
                for (candidate in 8765..8775) {
                    try {
                        bound = ServerSocket().apply {
                            reuseAddress = true
                            // Bind only the advertised LAN interface, not
                            // every routed interface (VPN/hotspot) on the
                            // phone.
                            bind(InetSocketAddress(ip, candidate))
                        }
                        chosenPort = candidate
                        break
                    } catch (e: Exception) {
                        lastError = e
                    }
                }
                val socket = bound
                    ?: throw (lastError as? IOException ?: IOException("no free LAN port"))
                serverSocket = socket
                boundIp = ip
                port = chosenPort
                thread(name = "FluxLanAccept", isDaemon = true) { acceptLoop(socket) }
                if (stream.transcode) startTranscoder(stream)
                return "http://$ip:$chosenPort/?t=$token"
            } catch (e: Exception) {
                running.set(false)
                runCatching { serverSocket?.close() }
                serverSocket = null
                boundIp = null
                port = -1
                throw e
            }
        }
    }

    /** Points the server at a new stream (source/episode switch); the open PC page reloads itself via `/state`. */
    fun updateStream(stream: LanStream) {
        synchronized(lifecycleLock) {
            val old = this.stream
            if (old == stream) return
            this.stream = stream
            subtitleCache = null
            // Hint-only changes (subtitle/audio preference picked on the
            // phone mid-cast) must not churn the playlist index spaces:
            // the page already receives the hints via /state every 500ms
            // and reloads subtitles on its own cadence. Only a core
            // change (source/title/rendering mode) republishes everything
            // (a transcode restart below additionally reloads the page).
            val coreChanged = old == null || old.url != stream.url ||
                old.transcode != stream.transcode || old.isHls != stream.isHls ||
                old.title != stream.title
            if (coreChanged) {
                streamSeq += 1
                audioDelayMsValue = -1.0
                manualSyncMsValue = 0
                synchronized(playlistLock) {
                    playlistGeneration += 1
                    playlistState = PlaylistState()
                }
            }
            if (!running.get()) return
            if (stream.transcode) {
                // The transcoder picks its source audio track once from
                // the hint: a mid-cast audio-language change needs a
                // restart. A restart resets the generated timeline
                // (new directory, media sequence 0), so the PC page must
                // reload onto it — bump the sequence without churning
                // playlist index spaces (generated routes don't use them).
                if (old == null || old.url != stream.url || old.transcode != stream.transcode ||
                    old.audioLangHint != stream.audioLangHint
                ) {
                    startTranscoder(stream)
                    if (!coreChanged) streamSeq += 1
                }
            } else {
                stopTranscoder()
            }
        }
    }

    fun stop() {
        synchronized(lifecycleLock) {
            stopTranscoder()
            running.set(false)
            synchronized(playlistLock) {
                playlistGeneration += 1
                playlistState = PlaylistState()
            }
            runCatching { serverSocket?.close() }
            serverSocket = null
            boundIp = null
            port = -1
            synchronized(clients) { clients.toList() }.forEach { runCatching { it.close() } }
            synchronized(activeCalls) { activeCalls.toList() }.forEach { runCatching { it.cancel() } }
            runCatching { executor.shutdownNow() }
        }
    }

    private fun startTranscoder(forStream: LanStream) {
        stopTranscoder()
        val dir = File(cacheDir, "lancast_${System.currentTimeMillis()}")
        val tc = LanCastTranscoder(forStream, dir)
        transcoder = tc
        tc.start()
    }

    private fun stopTranscoder() {
        val tc = transcoder ?: return
        transcoder = null
        runCatching { tc.stop() }
        runCatching { tc.segmentDir.deleteRecursively() }
        // The worker may still rotate once before unwinding and recreate
        // the directory; sweep again once it has actually stopped.
        thread(name = "FluxLanCleanup", isDaemon = true) {
            tc.awaitStopped(5_000L)
            runCatching { tc.segmentDir.deleteRecursively() }
        }
    }

    fun lanUrl(): String? {
        if (!running.get() || port <= 0) return null
        // Advertise the address the listener is actually bound to; after
        // a failed rebind the current LAN address may differ, and a link
        // the server cannot accept on is worse than the stale bound one.
        val ip = boundIp ?: lanIpv4() ?: return null
        return "http://$ip:$port/?t=$token"
    }

    /**
     * If the preferred LAN address changed since bind (WiFi roam), rebind
     * the same port on the new address so the advertised link actually
     * accepts connections. The old accept loop exits via its generation
     * check once its socket is closed.
     */
    fun refreshBindingIfNeeded() {
        synchronized(lifecycleLock) {
            if (!running.get() || port <= 0) return
            val ip = lanIpv4() ?: return
            if (ip == boundIp) return
            val currentPort = port
            val replacement = try {
                ServerSocket().apply {
                    reuseAddress = true
                    bind(InetSocketAddress(ip, currentPort))
                }
            } catch (e: Exception) {
                return
            }
            val previous = serverSocket
            serverSocket = replacement
            boundIp = ip
            runCatching { previous?.close() }
            thread(name = "FluxLanAccept", isDaemon = true) { acceptLoop(replacement) }
        }
    }

    // ------------------------------------------------------------ HTTP core

    private fun acceptLoop(listen: ServerSocket) {
        // Bound to this exact socket generation: after a rapid
        // stop->start the old loop must exit instead of spinning on its
        // closed listener or stealing the new server's clients.
        while (running.get() && serverSocket === listen) {
            val client = try {
                listen.accept()
            } catch (e: Exception) {
                if (!running.get() || serverSocket !== listen) break else continue
            }
            clients.add(client)
            try {
                executor.execute { handle(client) }
            } catch (e: Exception) {
                clients.remove(client)
                runCatching { client.close() }
            }
        }
    }

    private fun handle(client: Socket) {
        try {
            client.use { socket ->
                socket.tcpNoDelay = true
                socket.soTimeout = 30_000
                val input = socket.getInputStream().buffered()
                socket.soTimeout = 10_000
                val head = readRequestHead(input) ?: return
                socket.soTimeout = 30_000
                val parts = head.first.split(" ").filter { it.isNotEmpty() }
                if (parts.size < 2) return
                val method = parts[0].uppercase()
                val target = parts[1]
                val headers = head.second
                val body = readBody(input, headers["content-length"]?.toIntOrNull() ?: 0)
                route(socket.getOutputStream(), method, target, headers, body)
            }
        } catch (e: Exception) {
            // Client went away mid-response, or we were stopped: nothing to do.
        } finally {
            clients.remove(client)
        }
    }

    private fun route(
        out: OutputStream,
        method: String,
        target: String,
        headers: Map<String, String>,
        body: ByteArray,
    ) {
        val path = target.substringBefore('?')
        val query = parseQuery(target.substringAfter('?', ""))
        if (query["t"] != token) {
            writeText(out, 403, "text/plain", "Forbidden")
            return
        }
        val snap = stream
        when {
            path == "/" || path == "/index.html" -> {
                if (snap == null) {
                    writeText(out, 404, "text/plain", "No stream selected")
                    return
                }
                markConnected()
                val transcoding = transcoder != null
                val pageStream = if (transcoding) snap.copy(isHls = true, resumeMs = 0L) else snap
                val html = LanCastPage.html(
                    token,
                    pageStream,
                    audioToPhone,
                    streamSeq,
                    subtitleOffsetMs = if (transcoding) {
                        transcoder?.timelineBaseMs()?.takeIf { it != 0L } ?: snap.resumeMs
                    } else {
                        0L
                    },
                    fontSizePx = (subtitleFontSizeSpValue * 1.3f).toInt().coerceIn(14, 44),
                    bgAlpha = subtitleBgOpacityValue.coerceIn(0f, 1f),
                    textColorCss = "#" + (subtitleTextColorValue and 0xFFFFFFL)
                        .toString(16).uppercase().padStart(6, '0'),
                )
                writeText(out, 200, "text/html; charset=utf-8", html)
            }
            path == "/stream" -> {
                if (snap == null) { writeText(out, 404, "text/plain", "No stream"); return }
                proxy(out, snap.url, snap.headers, headers["range"])
            }
            path == "/hls/master.m3u8" -> {
                if (snap == null) { writeText(out, 404, "text/plain", "No stream"); return }
                if (transcoder != null) {
                    serveGeneratedMaster(out)
                } else {
                    servePlaylist(out, snap.url, isMaster = true, generationAtFetch = playlistGeneration)
                }
            }
            path == "/hls/gen.m3u8" -> serveGeneratedMedia(out)
            path.startsWith("/genseg/") -> serveGeneratedSegment(out, path.removePrefix("/genseg/"), headers["range"])
            path.startsWith("/hls/v") -> {
                // "/hls/v/{idx}" (current) and legacy "/hls/v{idx}.m3u8".
                val idx = path.removePrefix("/hls/v/").removePrefix("/hls/v").removeSuffix(".m3u8").toIntOrNull()
                val generationAtRoute = playlistGeneration
                val stateAtRoute = playlistState
                val url = idx?.let { stateAtRoute.variantUrls.getOrNull(it) }
                if (url == null) { writeText(out, 404, "text/plain", "Unknown variant"); return }
                servePlaylist(out, url, isMaster = false, variantIndex = idx, generationAtFetch = generationAtRoute)
            }
            path.startsWith("/segkey/") -> {
                // Top-level master session keys/init segments: own space,
                // never variant 0's segments.
                val idx = path.removePrefix("/segkey/").toIntOrNull()
                val url = idx?.let { playlistState.masterKeyUrls.getOrNull(it) }
                if (url == null) { writeText(out, 404, "text/plain", "Unknown key"); return }
                proxy(out, url, snap?.headers.orEmpty(), headers["range"])
            }
            path.startsWith("/segk/") -> {
                // Nested-master session keys, scoped by the variant slot
                // whose fetch produced the master.
                val parts = path.removePrefix("/segk/").split("/")
                val list = if (parts.size == 2) {
                    parts[0].toIntOrNull()?.let { playlistState.masterKeyUrlsByVariant[it] }
                } else {
                    null
                }
                val idx = parts.last().toIntOrNull()
                val url = idx?.let { list?.getOrNull(it) }
                if (url == null) { writeText(out, 404, "text/plain", "Unknown key"); return }
                proxy(out, url, snap?.headers.orEmpty(), headers["range"])
            }
            path.startsWith("/seg/") -> {
                val parts = path.removePrefix("/seg/").split("/")
                val list = if (parts.size == 2) {
                    parts[0].toIntOrNull()?.let { playlistState.segmentsByVariant[it] }
                } else {
                    null
                }
                val idx = parts.last().toIntOrNull()
                val url = idx?.let { list?.getOrNull(it) }
                if (url == null) { writeText(out, 404, "text/plain", "Unknown segment"); return }
                proxy(out, url, snap?.headers.orEmpty(), headers["range"])
            }
            path == "/subtitle" -> serveSubtitle(out, snap)
            path == "/control" && method == "POST" -> {
                val json = runCatching { JSONObject(body.toString(Charsets.UTF_8)) }.getOrNull()
                if (json != null) {
                    val action = json.optString("action", "")
                    if (action == "pcState") {
                        pcPlayingValue = json.optBoolean("playing", false)
                        val nowWall = SystemClock.elapsedRealtime()
                        lastPcPollMs = nowWall
                        if (json.has("buffering")) {
                            pcBufferingValue = json.optBoolean("buffering", false)
                        }
                        if (!audioToPhone) {
                            audioDelayMsValue = -1.0
                        } else if (json.optBoolean("sampled", false) && !phonePausedValue) {
                            // Delay sample: where the PC picture actually is
                            // (source timeline) vs the extrapolated phone
                            // position (what the phone speaker is playing).
                            val pcVideoPosMs = json.optLong("posMs", -1L)
                            if (pcVideoPosMs >= 0L) {
                                val rawDelayMs = extrapolatedPhonePosMs(nowWall) - pcVideoPosMs
                                if (rawDelayMs in -500L..15_000L) {
                                    val target = rawDelayMs.coerceAtLeast(0L).toDouble()
                                    val prev = audioDelayMsValue
                                    audioDelayMsValue = if (prev < 0.0) target else prev * 0.8 + target * 0.2
                                }
                            }
                        }
                        markConnected()
                    } else if (action == "play" || action == "pause" || action == "seek") {
                        pendingControlAction = action
                        pendingControlPosMs = json.optLong("posMs", -1L)
                        markConnected()
                    }
                }
                writeText(out, 200, "application/json", "{}")
            }
            path == "/state" -> {
                lastPcPollMs = SystemClock.elapsedRealtime()
                markConnected()
                val json = JSONObject()
                    .put("audioToPhone", audioToPhone)
                    .put("streamSeq", streamSeq)
                    .put("title", snap?.title.orEmpty())
                    .put("phonePosMs", phonePosMsValue)
                    .put("phonePaused", phonePausedValue)
                    .put("phoneDurationMs", phoneDurationMsValue)
                    .put("phoneSpeed", phoneSpeedValue.toDouble())
                    .put("phoneStateSeq", phoneStateSeq.get())
                    .put("audioLangHint", audioLangValue ?: "")
                    .put("subtitleLangHint", subtitleLangValue ?: "")
                    .put("subtitleOverlay", snap?.subtitleUrl != null)
                    .put("audioDelayMs", if (audioToPhone && audioDelayMsValue > 0.0) audioDelayMsValue.toLong() else 0L)
                    .put("manualSyncMs", manualSyncMsValue)
                    .put("subOffsetMs", transcoder?.timelineBaseMs() ?: 0L)
                    .put("transcoding", transcoder != null)
                    .put("transcodeError", transcoder?.failure ?: "")
                    .put("transcodeAudioNote", transcoder?.audioNote ?: "")
                writeText(out, 200, "application/json", json.toString())
            }
            else -> writeText(out, 404, "text/plain", "Not found")
        }
    }

    // ------------------------------------------------------------- upstream

    private fun proxy(out: OutputStream, url: String, headers: Map<String, String>, range: String?) {
        var headersSent = false
        try {
            val builder = Request.Builder().url(url)
            val ua = headers.entries.firstOrNull { it.key.equals("User-Agent", ignoreCase = true) }?.value ?: Http.UA
            builder.header("User-Agent", ua)
            for ((name, value) in headers) {
                if (!name.equals("User-Agent", ignoreCase = true)) {
                    runCatching { builder.addHeader(name, value) }
                }
            }
            // Media must never be gzip-transformed: it would corrupt byte
            // ranges and add latency for zero benefit on a LAN.
            builder.header("Accept-Encoding", "identity")
            range?.let { runCatching { builder.header("Range", it) } }
            val call = Http.playerClient.newCall(builder.build())
            activeCalls.add(call)
            // Stay registered until the body has fully streamed (not just
            // until headers arrive): stop() cancels activeCalls, which is
            // the only way to abort a body read stalled on a trickling
            // upstream after the LAN socket is closed.
            val response = call.execute()
            try {
            response.use { resp ->
                val bodyStream = resp.body?.byteStream()
                if (bodyStream == null) {
                    writeText(out, 502, "text/plain", "Upstream empty response")
                    return
                }
                bodyStream.use { input ->
                    writeHead(
                        out,
                        code = resp.code,
                        contentType = resp.header("Content-Type"),
                        contentLength = resp.header("Content-Length"),
                        contentRange = resp.header("Content-Range"),
                        acceptRanges = resp.header("Accept-Ranges"),
                    )
                    headersSent = true
                    val buffer = ByteArray(256 * 1024)
                    while (true) {
                        val n = input.read(buffer)
                        if (n == -1) break
                        out.write(buffer, 0, n)
                    }
                    out.flush()
                }
            }
            } finally {
                activeCalls.remove(call)
            }
        } catch (e: Exception) {
            // Once upstream headers are relayed, a 502 status page would
            // corrupt the media body; just truncate the connection.
            if (!headersSent) {
                runCatching { writeText(out, 502, "text/plain", "Upstream fetch failed") }
            }
        }
    }

    private fun serveGeneratedMaster(out: OutputStream) {
        val text = "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=2500000\n/hls/gen.m3u8?t=$token\n"
        writeText(out, 200, "application/vnd.apple.mpegurl", text)
    }

    private fun serveGeneratedMedia(out: OutputStream) {
        val tc = transcoder
        if (tc == null) {
            writeText(out, 404, "text/plain", "No transcode session")
            return
        }
        // Retention window: keep the last 20s behind the playhead on disk
        // (backward seeks stay playable) while everything generated ahead
        // of the playhead remains listed as the forward buffer. Segment
        // starts are absolute source PTS, so the threshold is absolute
        // too — a relative threshold never prunes resumed streams.
        val thresholdUs = phonePosMsValue.coerceAtLeast(0L) * 1000L - 20_000_000L
        val snapshot = tc.generatedSnapshot(thresholdUs)
        val seqBase = snapshot?.baseIndex ?: 0
        val durations = snapshot?.durations?.toMutableList() ?: mutableListOf()
        // Include the still-open segment once it holds >=1s of media: with
        // long-GOP sources the first rotation can be many seconds away, and
        // listing the growing file (always packet-aligned) starts playback
        // almost immediately instead of after the first full segment.
        val openDur = snapshot?.openDurationSec ?: 0.0
        if (openDur >= 1.0) durations += openDur
        val target = maxOf(1, kotlin.math.ceil(durations.maxOrNull() ?: 2.0).toInt())
        val sb = StringBuilder()
        sb.append("#EXTM3U\n#EXT-X-VERSION:3\n#EXT-X-TARGETDURATION:").append(target).append('\n')
        sb.append("#EXT-X-MEDIA-SEQUENCE:").append(seqBase).append('\n')
        durations.forEachIndexed { i, d ->
            sb.append("#EXTINF:").append(String.format(Locale.US, "%.3f", d)).append(",\n")
            sb.append("/genseg/seg_").append((seqBase + i).toString().padStart(5, '0'))
                .append(".ts?t=").append(token).append('\n')
        }
        if (tc.isFinished() || tc.failure != null) sb.append("#EXT-X-ENDLIST\n")
        writeText(out, 200, "application/vnd.apple.mpegurl", sb.toString())
    }

    private fun serveGeneratedSegment(out: OutputStream, name: String, rangeHeader: String?) {
        val tc = transcoder
        if (tc == null || !name.startsWith("seg_") || !name.endsWith(".ts") || name.contains('/')) {
            writeText(out, 404, "text/plain", "Unknown segment")
            return
        }
        val file = File(tc.segmentDir, name)
        if (!file.exists()) {
            writeText(out, 404, "text/plain", "Unknown segment")
            return
        }
        serveFileRange(out, file, rangeHeader)
    }

    private fun serveFileRange(out: OutputStream, file: File, rangeHeader: String?) {
        // Open before writing headers: pruning may delete the file between
        // the exists() check and here, and promising a Content-Length for
        // a file we cannot open corrupts the response.
        val raf = try {
            RandomAccessFile(file, "r")
        } catch (e: Exception) {
            writeText(out, 404, "text/plain", "Unknown segment")
            return
        }
        raf.use {
            val length = it.length()
            var start = 0L
            var end = length - 1
            var code = 200
            val range = rangeHeader?.trim()
            if (!range.isNullOrEmpty() && range.startsWith("bytes=")) {
                val spec = range.removePrefix("bytes=").substringBefore(',').trim()
                val dash = spec.indexOf('-')
                if (dash >= 0) {
                    val s = spec.substring(0, dash)
                    val e = spec.substring(dash + 1)
                    if (s.isEmpty() && e.isNotEmpty()) {
                        val suffix = e.toLongOrNull() ?: 0L
                        start = (length - suffix).coerceAtLeast(0L)
                    } else {
                        start = s.toLongOrNull() ?: 0L
                        if (e.isNotEmpty()) end = e.toLongOrNull() ?: end
                    }
                    if (start > end || start >= length) {
                        writeHead(out, 416, "text/plain", null, "bytes */$length", null)
                        return
                    }
                    code = 206
                }
            }
            writeHead(
                out,
                code,
                "video/mp2t",
                (end - start + 1).toString(),
                if (code == 206) "bytes $start-$end/$length" else null,
                "bytes",
            )
            it.seek(start)
            var remaining = end - start + 1
            val buffer = ByteArray(256 * 1024)
            while (remaining > 0) {
                val n = it.read(buffer, 0, minOf(buffer.size.toLong(), remaining).toInt())
                if (n == -1) break
                out.write(buffer, 0, n)
                remaining -= n
            }
            out.flush()
        }
    }

    /**
     * Drops renditions the PC page does not need: separate audio when sound
     * is routed to the phone (the phone engine plays that rendition itself;
     * relaying it too doubles segment traffic and invites A/V drift), and
     * subtitle renditions when our own overlay already has cues (external
     * track or transcoder-extracted). Variant indices are unaffected (the
     * rewrite already assigned them); AUDIO/SUBTITLES pointers are
     * removed with their renditions so variants become standalone.
     */
    private fun filterMasterRenditions(masterText: String, snap: LanStream?): String {
        val stripAudio = audioToPhone
        val stripSubs = snap?.subtitleUrl != null || transcoder != null
        if (!stripAudio && !stripSubs) return masterText
        return masterText.lineSequence()
            .filter { line ->
                val t = line.trim()
                !(stripAudio && t.startsWith("#EXT-X-MEDIA:") && t.contains("TYPE=AUDIO")) &&
                    !(stripSubs && t.startsWith("#EXT-X-MEDIA:") && t.contains("TYPE=SUBTITLES"))
            }
            .map { line ->
                if (!line.trim().startsWith("#EXT-X-STREAM-INF")) {
                    line
                } else {
                    // Attribute order is not fixed: the group attribute
                    // may be first (after the colon), middle, or last.
                    // Remove AUDIO/SUBTITLES in every position when their
                    // renditions were stripped above, or the variant
                    // keeps referencing a deleted group and can fail.
                    var out = line
                    if (stripAudio) {
                        out = out.replace(Regex(":AUDIO=\"[^\"]*\","), ":")
                            .replace(Regex(",AUDIO=\"[^\"]*\""), "")
                            .replace(Regex(":AUDIO=\"[^\"]*\""), ":")
                    }
                    if (stripSubs) {
                        out = out.replace(Regex(":SUBTITLES=\"[^\"]*\","), ":")
                            .replace(Regex(",SUBTITLES=\"[^\"]*\""), "")
                            .replace(Regex(":SUBTITLES=\"[^\"]*\""), ":")
                    }
                    out
                }
            }
            .joinToString("\n")
    }

    private fun servePlaylist(
        out: OutputStream,
        playlistUrl: String,
        isMaster: Boolean,
        variantIndex: Int = -1,
        generationAtFetch: Int? = null,
    ) {
        // Generation captured BEFORE the stream snapshot (route callers
        // pass the generation from when they resolved the URL): a
        // source switch landing after capture fails the stale check at
        // commit instead of publishing old URLs into the new state,
        // while concurrent same-generation fetches (audio+video
        // renditions) still merge into the current snapshot at commit.
        val fetchGeneration = generationAtFetch ?: playlistGeneration
        val snap = stream
        val fetched = fetchTextWithFinalUrl(playlistUrl, snap?.headers.orEmpty(), 1_000_000)
        if (fetched == null) {
            writeText(out, 502, "text/plain", "Playlist fetch failed")
            return
        }
        val text = fetched.first
        // Relative URIs resolve against the URL OkHttp ended at after
        // redirects, not the pre-redirect request URL.
        val effectiveUrl = fetched.second.ifBlank { playlistUrl }
        // Detect the actual playlist kind: many "master" URLs are really
        // single-level media playlists. Masters reference nested media
        // playlists (route them via /hls/v so their segment lines are
        // rewritten too); media playlists reference segments, scoped under
        // their variant (0 when served directly as the master response).
        // A variant fetch that returns another master is rewritten as a
        // master too (its entries append to the variant index space,
        // its keys get their own per-slot space).
        val actualMaster = text.contains("#EXT-X-STREAM-INF")
        val uriPrefix = when {
            actualMaster -> "/hls/v"
            isMaster -> "/seg/0"
            else -> "/seg/$variantIndex"
        }
        val segmentPrefix = when {
            actualMaster && isMaster -> "/segkey"
            actualMaster -> "/segk/$variantIndex"
            isMaster -> "/seg/0"
            else -> "/seg/$variantIndex"
        }
        var rewritten: String = ""
        synchronized(playlistLock) {
            val stale = fetchGeneration != playlistGeneration
            val offset = if (actualMaster && !isMaster && !stale) {
                playlistState.variantUrls.size
            } else {
                0
            }
            val result = HlsPlaylistRewriter.rewrite(
                text,
                effectiveUrl,
                token,
                uriPrefix,
                segmentPrefix,
                bareLinesArePlaylists = actualMaster,
                playlistIndexOffset = offset,
            )
            rewritten = result.text
            if (!stale) {
                val cur = playlistState
                playlistState = when {
                    actualMaster && isMaster -> cur.copy(
                        variantUrls = result.playlistUrls,
                        masterKeyUrls = result.segmentUrls,
                    )
                    actualMaster -> cur.copy(
                        variantUrls = cur.variantUrls + result.playlistUrls,
                        masterKeyUrlsByVariant =
                            cur.masterKeyUrlsByVariant + (variantIndex to result.segmentUrls),
                    )
                    isMaster -> cur.copy(
                        segmentsByVariant = cur.segmentsByVariant + (0 to result.segmentUrls),
                    )
                    else -> cur.copy(
                        segmentsByVariant =
                            cur.segmentsByVariant + (variantIndex to result.segmentUrls),
                    )
                }
            }
        }
        val served = if (actualMaster) filterMasterRenditions(rewritten, snap) else rewritten
        writeText(out, 200, "application/vnd.apple.mpegurl", served)
    }

    private fun srtTimestamp(ptsUs: Long): String {
        val totalMs = ptsUs.coerceAtLeast(0L) / 1000L
        val hours = totalMs / 3_600_000L
        val minutes = (totalMs % 3_600_000L) / 60_000L
        val seconds = (totalMs % 60_000L) / 1000L
        val millis = totalMs % 1000L
        return String.format(Locale.US, "%02d:%02d:%02d,%03d", hours, minutes, seconds, millis)
    }

    private fun cuesToSrt(cues: List<LanCue>): String =
        cues.mapIndexed { i, cue ->
            "${i + 1}\n${srtTimestamp(cue.startUs)} --> ${srtTimestamp(cue.endUs)}\n${cue.text}\n"
        }.joinToString("\n")

    private fun serveSubtitle(out: OutputStream, snap: LanStream?) {
        val subUrl = snap?.subtitleUrl
        if (subUrl.isNullOrBlank()) {
            // Embedded text track extracted by the transcoder (MKV subs etc.).
            val cues = transcoder?.extractedCuesSnapshot().orEmpty()
            if (cues.isEmpty()) {
                writeText(out, 404, "text/plain", "No subtitle")
                return
            }
            writeText(out, 200, "text/plain; charset=utf-8", cuesToSrt(cues))
            return
        }
        val cached = subtitleCache
        if (cached != null && cached.first == subUrl && cached.second.isNotEmpty()) {
            writeText(out, 200, "text/plain; charset=utf-8", cached.second)
            return
        }
        val text = fetchBytesCapped(subUrl, snap?.headers.orEmpty(), 4_000_000)
            ?.let { SubtitleTextDecoder.decode(it) }
        if (text.isNullOrBlank()) {
            writeText(out, 502, "text/plain", "Subtitle fetch failed")
            return
        }
        subtitleCache = subUrl to text
        writeText(out, 200, "text/plain; charset=utf-8", text)
    }

    /** Blocking upstream GET with a hard size cap; null on any failure. */
    private fun fetchBytesCapped(url: String, headers: Map<String, String>, capBytes: Int): ByteArray? =
        fetchBytesWithFinalUrl(url, headers, capBytes)?.first

    /** Like [fetchBytesCapped] but also returns the post-redirect URL for relative resolution. */
    private fun fetchBytesWithFinalUrl(
        url: String,
        headers: Map<String, String>,
        capBytes: Int,
    ): Pair<ByteArray, String>? {
        return try {
            val builder = Request.Builder().url(url)
            val ua = headers.entries.firstOrNull { it.key.equals("User-Agent", ignoreCase = true) }?.value ?: Http.UA
            builder.header("User-Agent", ua)
            for ((name, value) in headers) {
                if (!name.equals("User-Agent", ignoreCase = true)) {
                    runCatching { builder.addHeader(name, value) }
                }
            }
            val call = Http.playerClient.newCall(builder.build())
            activeCalls.add(call)
            try {
                call.execute().use { resp ->
                    if (!resp.isSuccessful) return null
                    val finalUrl = resp.request.url.toString()
                    val input = resp.body?.byteStream() ?: return null
                    input.use { streamIn ->
                        val acc = ByteArrayOutputStream()
                        val buffer = ByteArray(8192)
                        var total = 0
                        while (true) {
                            val n = streamIn.read(buffer)
                            if (n == -1) break
                            total += n
                            if (total > capBytes) return null
                            acc.write(buffer, 0, n)
                        }
                        acc.toByteArray() to finalUrl
                    }
                }
            } finally {
                activeCalls.remove(call)
            }
        } catch (e: Exception) {
            null
        }
    }

    private fun fetchTextWithFinalUrl(
        url: String,
        headers: Map<String, String>,
        capBytes: Int,
    ): Pair<String, String>? =
        fetchBytesWithFinalUrl(url, headers, capBytes)
            ?.let { (bytes, finalUrl) -> bytes.toString(Charsets.UTF_8) to finalUrl }

    // --------------------------------------------------------------- helpers

    private fun markConnected() {
        if (connectedFired.compareAndSet(false, true)) {
            runCatching { onPcConnected?.invoke() }
        }
    }

    private fun newExecutor() = java.util.concurrent.ThreadPoolExecutor(
        16,
        16,
        0L,
        java.util.concurrent.TimeUnit.MILLISECONDS,
        // Bounded queue: a burst of stalled clients gets fast rejections
        // instead of pinning unbounded handler threads forever.
        java.util.concurrent.ArrayBlockingQueue(64),
        java.util.concurrent.ThreadFactory { r ->
            Thread(r, "FluxLan").apply { isDaemon = true }
        },
        java.util.concurrent.ThreadPoolExecutor.AbortPolicy(),
    )

    private fun randomToken(): String {
        val alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnpqrstuvwxyz23456789"
        val rnd = SecureRandom()
        return (1..10).map { alphabet[rnd.nextInt(alphabet.length)] }.joinToString("")
    }

    private fun lanIpv4(): String? = runCatching {
        val ifaces = NetworkInterface.getNetworkInterfaces().toList()
            .filter { it.isUp && !it.isLoopback }
        val preferred = ifaces
            .filter { it.name.startsWith("wlan") || it.name.startsWith("eth") }
            .flatMap { it.inetAddresses.toList() }
            .firstOrNull { it is Inet4Address && !it.isLoopbackAddress }
        val any = ifaces
            .flatMap { it.inetAddresses.toList() }
            .firstOrNull { it is Inet4Address && !it.isLoopbackAddress }
        (preferred ?: any)?.hostAddress
    }.getOrNull()

    private fun parseQuery(query: String): Map<String, String> {
        if (query.isBlank()) return emptyMap()
        val out = mutableMapOf<String, String>()
        for (pair in query.split("&")) {
            val eq = pair.indexOf('=')
            if (eq > 0) {
                out[pair.substring(0, eq)] = pair.substring(eq + 1)
            }
        }
        return out
    }

    /**
     * Reads the request head line-by-line until the blank line (16 KB cap).
     * Line-based parsing cannot lose sync on header values that merely
     * contain CR bytes, unlike a terminator-scan over raw bytes.
     */
    private fun readRequestHead(input: InputStream): Pair<String, Map<String, String>>? {
        val headers = mutableMapOf<String, String>()
        var requestLine: String? = null
        var total = 0
        while (true) {
            val lineBytes = readLineBytes(input, 8192) ?: break
            total += lineBytes.size
            if (total > 16_384) break
            val line = lineBytes.toString(Charsets.ISO_8859_1).trimEnd('\r')
            if (line.isEmpty()) break
            if (requestLine == null) {
                requestLine = line
            } else {
                val colon = line.indexOf(':')
                if (colon > 0) {
                    headers[line.substring(0, colon).trim().lowercase()] =
                        line.substring(colon + 1).trim()
                }
            }
        }
        val first = requestLine ?: return null
        return first to headers
    }

    /** Reads one LF-terminated line (returned without the LF), capped. */
    private fun readLineBytes(input: InputStream, cap: Int): ByteArray? {
        val acc = ByteArrayOutputStream()
        while (true) {
            val b = input.read()
            if (b == -1) return if (acc.size() > 0) acc.toByteArray() else null
            if (b == 10) break
            acc.write(b)
            if (acc.size() > cap) break
        }
        return acc.toByteArray()
    }

    private fun readBody(input: InputStream, contentLength: Int): ByteArray {
        if (contentLength <= 0) return ByteArray(0)
        val capped = minOf(contentLength, 64 * 1024)
        val buffer = ByteArray(capped)
        var read = 0
        while (read < capped) {
            val n = input.read(buffer, read, capped - read)
            if (n == -1) break
            read += n
        }
        return if (read == capped) buffer else buffer.copyOf(read)
    }

    private fun writeText(out: OutputStream, code: Int, contentType: String, body: String) {
        val bytes = body.toByteArray(Charsets.UTF_8)
        writeHead(out, code, contentType, bytes.size.toString(), null, null)
        out.write(bytes)
        out.flush()
    }

    private fun writeHead(
        out: OutputStream,
        code: Int,
        contentType: String?,
        contentLength: String?,
        contentRange: String?,
        acceptRanges: String?,
    ) {
        val reason = when (code) {
            200 -> "OK"
            206 -> "Partial Content"
            403 -> "Forbidden"
            404 -> "Not Found"
            416 -> "Range Not Satisfiable"
            500 -> "Internal Server Error"
            502 -> "Bad Gateway"
            else -> ""
        }
        val sb = StringBuilder("HTTP/1.1 $code $reason\r\n")
        contentType?.let { sb.append("Content-Type: ").append(it).append("\r\n") }
        contentLength?.let { sb.append("Content-Length: ").append(it).append("\r\n") }
        contentRange?.let { sb.append("Content-Range: ").append(it).append("\r\n") }
        acceptRanges?.let { sb.append("Accept-Ranges: ").append(it).append("\r\n") }
        sb.append("Cache-Control: no-store\r\n")
        sb.append("Connection: close\r\n")
        sb.append("\r\n")
        out.write(sb.toString().toByteArray(Charsets.ISO_8859_1))
        out.flush()
    }
}

/**
 * Subtitle bytes to text: strict UTF-8 first (most modern sources), falling
 * back to windows-1252 for the large share of catalogue subtitles encoded
 * in Latin-1 — those previously rendered as replacement-character garbage
 * in the PC overlay.
 */
internal object SubtitleTextDecoder {
    fun decode(bytes: ByteArray): String {
        val strictUtf8 = runCatching {
            Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes))
                .toString()
        }.getOrNull()
        if (!strictUtf8.isNullOrBlank()) return strictUtf8
        val win1252 = runCatching { java.nio.charset.Charset.forName("windows-1252") }.getOrNull()
        return if (win1252 != null) bytes.toString(win1252) else bytes.toString(Charsets.ISO_8859_1)
    }
}
