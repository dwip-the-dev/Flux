package com.dwip.flux.data

import android.os.SystemClock
import com.dwip.flux.ui.HlsPlaylistRewriter
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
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
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.security.SecureRandom
import java.util.Collections
import java.util.LinkedHashMap
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.CRC32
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
    /** Artwork of the playing title (proxied by /api/now for the hub "Streaming now" card). */
    val poster: String? = null,
    val backdrop: String? = null,
)

/**
 * A "Request this show/movie" submission from the browser hub page
 * (`POST /api/request`): the phone-side integrator polls with
 * [FluxLanServer.consumeShowRequest] and starts playback/resolution for
 * this title (series requests may target one episode via [episodeLabel],
 * e.g. "S2 E5"). [year] is the display-year string from the catalogue,
 * kept verbatim (or null when unknown).
 */
data class LanCastShowRequest(
    val id: String,
    val type: String,
    val title: String,
    val year: String? = null,
    val episodeLabel: String? = null,
)



/**
 * Phone-hosted LAN server for Play-on-PC: serves the browse hub page at
 * `/` (public catalogue APIs under `/api/…` + image proxy at `/img`), the
 * minimal stream page at `/watch`, range-proxies the current direct media
 * at `/stream`, rewrites and proxies HLS playlists/segments (under
 * `/hls/` and `/seg/`), serves subtitle text at `/subtitle`, and publishes
 * the phone playback state at `/state` so the PC page mirrors the phone
 * timeline (phone is master; the page applies seek/rate corrections itself).
 *
 * Raw sockets on purpose: no new dependency, full control over Range
 * passthrough (browser `<video>` seeking depends on 206 relaying), and
 * `Connection: close` framing keeps every response trivially correct.
 * Streaming/control routes require the per-start token (`?t=…`, embedded
 * in the link the user opens); the public hub/browse routes listed in
 * [isPublicHubPath] do not. Threads are daemons and client sockets are
 * tracked so [stop] tears everything down immediately.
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

    /**
     * Last few raw delay samples. The published estimate is their median:
     * converges within a handful of samples (unlike the old 20% EMA, which
     * lagged real drift by seconds after seeks/speed changes) while a single
     * outlier sample cannot move it at all.
     */
    private val audioDelaySamples = ArrayDeque<Long>()

    /** Median window: enough samples to reject outliers, short enough to track drift. */
    private val AUDIO_DELAY_WINDOW = 9

    private fun pushAudioDelaySample(rawMs: Long): Double {
        synchronized(audioDelaySamples) {
            audioDelaySamples.addLast(rawMs)
            while (audioDelaySamples.size > AUDIO_DELAY_WINDOW) audioDelaySamples.removeFirst()
            val sorted = audioDelaySamples.sorted()
            val n = sorted.size
            return if (n % 2 == 1) sorted[n / 2].toDouble()
            else (sorted[n / 2 - 1] + sorted[n / 2]) / 2.0
        }
    }

    private fun resetAudioDelaySamples() {
        synchronized(audioDelaySamples) { audioDelaySamples.clear() }
        audioDelayMsValue = -1.0
    }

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

    /** Subtitle cache as one immutable (url, text, etag) triple — never torn reads. */
    @Volatile
    private var subtitleCache: Triple<String, String, String>? = null

    /** Bounded access-ordered LRU cache for /img proxy responses (avoids re-fetching artwork). */
    private data class CachedImage(val bytes: ByteArray, val contentType: String, val etag: String)
    private val imageCache = LinkedHashMap<String, CachedImage>(64, 0.75f, true)
    private var imageCacheBytes: Long = 0L
    private val imageCacheMaxBytes: Long = 24L * 1024L * 1024L
    private val imageCacheMaxEntries: Int = 256

    /** Bounded TTL cache for /api/title, /api/search, /api/person JSON responses. */
    private data class CachedJson(val json: String, val atMs: Long)
    private val apiCache = LinkedHashMap<String, CachedJson>(32, 0.75f, true)
    private val apiCacheTtlMs: Long = 5 * 60 * 1000L
    private val apiCacheMaxEntries: Int = 96

    /** Per-request keep-alive state for the HTTP/1.1 connection loop in [handle]. */
    private val keepAliveFlag = ThreadLocal<Boolean>()
    private val maxKeepAliveRequests = 200
    private val keepAliveIdleTimeoutMs = 15_000

    @Volatile
    private var onPcConnected: (() -> Unit)? = null

    @Volatile
    private var transcoder: LanCastTranscoder? = null



    private val running = AtomicBoolean(false)
    private val connectedFired = AtomicBoolean(false)
    private val clients: MutableSet<Socket> = Collections.synchronizedSet(mutableSetOf())
    private val activeCalls: MutableSet<okhttp3.Call> = Collections.synchronizedSet(mutableSetOf())

    // Upstream fetches follow redirects manually (see
    // executeFollowingRedirects): derived from the media client so the
    // cookie jar/timeouts match, with auto-follow off so the
    // public->non-public, https-downgrade, and credential-forwarding
    // policy is applied to every hop instead of OkHttp's defaults.
    private val noFollowClient: OkHttpClient = Http.playerClient.newBuilder()
        .followRedirects(false)
        .followSslRedirects(false)
        .build()
    private val upstreamRedirectCodes = intArrayOf(301, 302, 303, 307, 308)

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

    // Hub "Request this show/movie" submissions (POST /api/request): a new
    // request overwrites any unconsumed one; the phone-side integrator
    // polls consumeShowRequest() (e.g. from the ViewModel) to act on it.
    @Volatile
    private var pendingShowRequest: LanCastShowRequest? = null

    /** The latest unconsumed hub show request, without clearing it. */
    fun peekShowRequest(): LanCastShowRequest? = pendingShowRequest

    /** Returns and clears the latest hub show request, if any. */
    fun consumeShowRequest(): LanCastShowRequest? {
        val request = pendingShowRequest
        pendingShowRequest = null
        return request
    }

    // /api/home catalogue cache: the four Cinemeta lists are fetched at
    // most once per TTL window (double-checked under homeCacheLock so a
    // burst of hub loads coalesces onto a single fetch round).
    @Volatile
    private var homeCacheJson: String? = null

    @Volatile
    private var homeCacheAtMs: Long = 0L

    private val homeCacheLock = Any()

    private val hubTtIdRegex = Regex("^tt\\d{7,8}$")
    private val hubTmdbIdRegex = Regex("^tmdb:\\d+$")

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
                resetAudioDelaySamples()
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
                runCatching { executor?.shutdownNow() }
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
                resetAudioDelaySamples()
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
            runCatching { executor.shutdownNow() }
            runCatching { serverSocket?.close() }
            serverSocket = null
            boundIp = null
            port = -1
            synchronized(clients) { clients.toList() }.forEach { runCatching { it.close() } }
            synchronized(activeCalls) { activeCalls.toList() }.forEach { runCatching { it.cancel() } }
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
            if (!running.get() || serverSocket !== listen) {
                runCatching { client.close() }
                break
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
                socket.receiveBufferSize = 64 * 1024
                socket.sendBufferSize = 128 * 1024
                val input = socket.getInputStream().buffered(8192)
                val out = socket.getOutputStream()
                var served = 0
                while (running.get() && served < maxKeepAliveRequests) {
                    // First request gets the 10s slow-loris bound; subsequent
                    // idle keep-alive requests wait up to 15s and exit cleanly
                    // on timeout/EOF.
                    val idleMs = if (served == 0) 10_000 else keepAliveIdleTimeoutMs
                    socket.soTimeout = idleMs
                    val deadlineNs = System.nanoTime() + idleMs * 1_000_000L
                    val head = try {
                        readRequestHead(input, deadlineNs)
                    } catch (e: java.net.SocketTimeoutException) {
                        return
                    } ?: return
                    val parts = head.first.split(" ").filter { it.isNotEmpty() }
                    if (parts.size < 2) return
                    val method = parts[0].uppercase(Locale.US)
                    val target = parts[1]
                    val httpVersion = parts.getOrNull(2)?.uppercase(Locale.US) ?: "HTTP/1.0"
                    val headers = head.second
                    val connHeader = headers["connection"]?.lowercase(Locale.US)
                    val clientKeepAlive = when {
                        connHeader != null && connHeader.contains("close") -> false
                        httpVersion == "HTTP/1.1" -> true
                        connHeader != null && connHeader.contains("keep-alive") -> true
                        else -> false
                    } && served + 1 < maxKeepAliveRequests
                    keepAliveFlag.set(clientKeepAlive)
                    // Authenticate from the request line BEFORE consuming the
                    // body: a token mismatch on a non-public route gets an
                    // immediate 403 without reading (or waiting for) a
                    // potentially stalled body. Public hub/browse paths (see
                    // isPublicHubPath) skip the check; route() re-checks the
                    // token as a backstop.
                    val requestPath = target.substringBefore('?')
                    if (!isPublicHubPath(requestPath) &&
                        parseQuery(target.substringAfter('?', ""))["t"] != token
                    ) {
                        keepAliveFlag.set(false)
                        writeText(out, 403, "text/plain", "Forbidden")
                        return
                    }
                    // Bound the body read by the time actually remaining.
                    val bodyDeadlineNs = System.nanoTime() + 10_000_000_000L
                    val remainingMs = ((bodyDeadlineNs - System.nanoTime()) / 1_000_000L)
                        .coerceIn(1L, 10_000L)
                    socket.soTimeout = remainingMs.toInt()
                    val body = readBody(
                        input,
                        headers["content-length"]?.toIntOrNull() ?: 0,
                        bodyDeadlineNs,
                    ) ?: return
                    // Clear read timeout while writing/proxying long responses.
                    socket.soTimeout = 30_000
                    route(out, method, target, headers, body)
                    served += 1
                    if (keepAliveFlag.get() != true) return
                }
            }
        } catch (e: Exception) {
            // Client went away mid-response, or we were stopped: nothing to do.
        } finally {
            keepAliveFlag.remove()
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
        val authed = query["t"] == token
        if (!authed && !isPublicHubPath(path)) {
            writeText(out, 403, "text/plain", "Forbidden")
            return
        }
        val snap = stream
        when {
            path == "/" || path == "/index.html" -> {
                // Browse hub: public, and it works before any stream is
                // selected. Only an authenticated caller gets the token
                // embedded (the page stores it and strips ?t= from the URL).
                // A downloaded auto-update (cacheDir/fluxStream/index.html,
                // see HubUpdater) replaces the bundled page when present.
                val effectiveToken = if (authed) token else ""
                val updatedIndex = File(cacheDir, "fluxStream/index.html")
                val html = if (updatedIndex.isFile && updatedIndex.length() in 1..2_000_000L) {
                    runCatching {
                        updatedIndex.readText(Charsets.UTF_8)
                            .replace("__TOKEN__", escapeHubToken(effectiveToken))
                    }.getOrDefault(LanCastHubPage.html(effectiveToken))
                } else {
                    LanCastHubPage.html(effectiveToken)
                }
                writeText(out, 200, "text/html; charset=utf-8", html, cacheControl = "no-cache")
            }
            path.startsWith("/fluxStream/") -> {
                serveFluxStreamFile(out, path.removePrefix("/fluxStream/"), if (authed) token else "")
            }
            path == "/api/home" -> serveHome(out)
            path == "/api/title" -> serveTitle(out, query)
            path == "/api/search" -> serveSearch(out, query)
            path == "/api/person" -> servePerson(out, query)
            path == "/api/now" -> serveNow(out, snap)
            path == "/img" -> serveImage(out, query, headers["if-none-match"])
            path == "/api/request" && method == "POST" -> serveShowRequest(out, body)
            path == "/watch" -> {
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
                proxy(out, url, snap?.headers.orEmpty(), headers["range"], cacheControl = "private, max-age=60")
            }
            path == "/subtitle" -> serveSubtitle(out, snap, headers["if-none-match"])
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
                            resetAudioDelaySamples()
                        } else if (json.optBoolean("sampled", false) && !phonePausedValue) {
                            // Delay sample: where the PC picture actually is
                            // (source timeline) vs the extrapolated phone
                            // position (what the phone speaker is playing).
                            val pcVideoPosMs = json.optLong("posMs", -1L)
                            if (pcVideoPosMs >= 0L) {
                                val rawDelayMs = extrapolatedPhonePosMs(nowWall) - pcVideoPosMs
                                if (rawDelayMs in -500L..15_000L) {
                                    audioDelayMsValue = pushAudioDelaySample(rawDelayMs.coerceAtLeast(0L))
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
                val nowWall = SystemClock.elapsedRealtime()
                lastPcPollMs = nowWall
                markConnected()
                val json = JSONObject()
                    .put("audioToPhone", audioToPhone)
                    .put("streamSeq", streamSeq)
                    .put("title", snap?.title.orEmpty())
                    .put("phonePosMs", extrapolatedPhonePosMs(nowWall))
                    .put("phonePaused", phonePausedValue)
                    .put("phoneDurationMs", phoneDurationMsValue)
                    .put("phoneSpeed", phoneSpeedValue.toDouble())
                    .put("phoneStateSeq", phoneStateSeq.get())
                    .put("serverNowMs", System.currentTimeMillis())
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

    // ------------------------------------------------------------ hub APIs

    /**
     * Paths reachable without the token: the hub page itself plus its
     * read-only catalogue/search/now APIs and the artwork proxy. Every
     * other route (stream page, media, HLS, subtitles, control, state,
     * and POST /api/request) requires `?t=` == token.
     */
    private fun isPublicHubPath(path: String): Boolean = path == "/" ||
        path == "/index.html" ||
        path == "/api/home" ||
        path == "/api/title" ||
        path == "/api/search" ||
        path == "/api/person" ||
        path == "/api/now" ||
        path == "/img" ||
        path.startsWith("/fluxStream/")

    /** Percent-decoded query value (parseQuery keeps raw pairs; the hub encodes q/u/id). */
    private fun decodedQuery(query: Map<String, String>, key: String): String {
        val raw = query[key] ?: return ""
        return runCatching { URLDecoder.decode(raw, "UTF-8") }.getOrDefault(raw)
    }

    private fun isValidHubMediaId(id: String): Boolean =
        hubTtIdRegex.matches(id) || hubTmdbIdRegex.matches(id)

    private fun hubTypeOf(item: MediaItem): String = when (item.kind) {
        MediaKind.SERIES -> "series"
        MediaKind.MOVIE -> "movie"
        MediaKind.UNKNOWN -> {
            val raw = item.rawType?.trim()?.lowercase()
            if (raw == "series" || raw == "tv" || raw == "anime") "series" else "movie"
        }
    }

    /** Rewrites a remote artwork URL to the local proxy, or null when absent. */
    private fun imageProxyUrl(url: String?): String? {
        val trimmed = url?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return "/img?u=" + URLEncoder.encode(trimmed, "UTF-8")
    }

    private fun putNullableString(json: JSONObject, key: String, value: String?) {
        json.put(key, value ?: JSONObject.NULL)
    }

    /** Hub item shape shared by /api/home rows and /api/search results. */
    private fun hubItemJson(item: MediaItem): JSONObject {
        val genres = JSONArray()
        item.genres.forEach { genres.put(it) }
        return JSONObject()
            .put("id", item.id)
            .put("type", hubTypeOf(item))
            .put("title", item.title)
            .apply {
                putNullableString(this, "year", item.year)
                putNullableString(this, "rating", item.rating)
                putNullableString(this, "poster", imageProxyUrl(item.poster))
                putNullableString(this, "backdrop", imageProxyUrl(item.backdrop))
                putNullableString(this, "logo", imageProxyUrl(item.logo))
                putNullableString(this, "overview", item.overview)
                put("genres", genres)
            }
    }

    private fun writeJsonError(out: OutputStream, code: Int, message: String) {
        writeText(out, code, "application/json", JSONObject().put("error", message).toString())
    }

    private fun getCachedApiJson(key: String): String? = synchronized(apiCache) {
        val entry = apiCache[key] ?: return null
        if (SystemClock.elapsedRealtime() - entry.atMs >= apiCacheTtlMs) {
            apiCache.remove(key)
            return null
        }
        entry.json
    }

    private fun putCachedApiJson(key: String, json: String) = synchronized(apiCache) {
        apiCache[key] = CachedJson(json, SystemClock.elapsedRealtime())
        while (apiCache.size > apiCacheMaxEntries) {
            val eldest = apiCache.entries.iterator().next().key
            apiCache.remove(eldest)
        }
    }

    private fun etagForBytes(prefix: String, bytes: ByteArray): String {
        val crc = CRC32()
        crc.update(bytes)
        return "\"$prefix-${bytes.size}-${crc.value.toString(16)}\""
    }

    private fun etagMatches(headerValue: String?, etag: String): Boolean {
        val raw = headerValue?.trim() ?: return false
        if (raw == "*") return true
        return raw.split(',').any { it.trim() == etag }
    }

    /**
     * GET /api/home: the four Cinemeta lists as hub rows, cached for five
     * minutes (double-checked under [homeCacheLock]). Each list degrades
     * to empty on failure; items are capped at 30 per row and artwork is
     * rewritten through /img (poster stays null when a title has none -
     * the hub renders a gradient placeholder).
     */
    private fun serveHome(out: OutputStream) {
        val fresh = homeCacheJson
        if (fresh != null &&
            SystemClock.elapsedRealtime() - homeCacheAtMs < 5 * 60 * 1000L
        ) {
            writeText(out, 200, "application/json", fresh)
            return
        }
        var jsonToServe: String? = null
        synchronized(homeCacheLock) {
            val cached = homeCacheJson
            if (cached != null &&
                SystemClock.elapsedRealtime() - homeCacheAtMs < 5 * 60 * 1000L
            ) {
                jsonToServe = cached
            } else {
                val built = buildHomeJson()
                homeCacheJson = built
                homeCacheAtMs = SystemClock.elapsedRealtime()
                jsonToServe = built
            }
        }
        writeText(out, 200, "application/json", jsonToServe ?: """{"rows":[]}""")
    }

    private fun buildHomeJson(): String {
        // Handler threads block anyway and CinemetaSource hops to IO
        // internally; fetch the four lists concurrently so a slow
        // catalogue does not serialise the hub's first paint.
        val rowsData: List<Pair<String, List<MediaItem>>> = runBlocking {
            val trendingMovies = async {
                runCatching { CinemetaSource.trendingMovies() }.getOrDefault(emptyList())
            }
            val trendingSeries = async {
                runCatching { CinemetaSource.trendingSeries() }.getOrDefault(emptyList())
            }
            val topRatedMovies = async {
                runCatching { CinemetaSource.topRatedMovies() }.getOrDefault(emptyList())
            }
            val topRatedSeries = async {
                runCatching { CinemetaSource.topRatedSeries() }.getOrDefault(emptyList())
            }
            listOf(
                "Trending Movies" to trendingMovies.await(),
                "Trending Series" to trendingSeries.await(),
                "Top Rated Movies" to topRatedMovies.await(),
                "Top Rated Series" to topRatedSeries.await(),
            )
        }
        val rows = JSONArray()
        for ((title, items) in rowsData) {
            val arr = JSONArray()
            items.take(30).forEach { arr.put(hubItemJson(it)) }
            rows.put(JSONObject().put("title", title).put("items", arr))
        }
        return JSONObject().put("rows", rows).toString()
    }

    /**
     * GET /api/title?id=&type=movie|series: full detail for one title.
     * Only tt\d{7,8} / tmdb:\d+ ids are accepted (400 otherwise); the
     * detail lookup uses a bare probe item and CinemetaSource fills in
     * everything else.
     */
    private fun serveTitle(out: OutputStream, query: Map<String, String>) {
        val id = decodedQuery(query, "id").trim()
        val type = decodedQuery(query, "type").trim().lowercase()
        if (!isValidHubMediaId(id)) {
            writeJsonError(out, 400, "invalid id")
            return
        }
        if (type != "movie" && type != "series") {
            writeJsonError(out, 400, "invalid type")
            return
        }
        val cacheKey = "t:$type:$id"
        getCachedApiJson(cacheKey)?.let { cached ->
            writeText(out, 200, "application/json", cached, cacheControl = "private, max-age=120")
            return
        }
        val probe = MediaItem(
            id = id,
            title = "",
            poster = null,
            source = SourceId.CINEMETA,
            kind = if (type == "series") MediaKind.SERIES else MediaKind.MOVIE,
            imdbId = id.takeIf { it.startsWith("tt") },
        )
        val detail = runCatching { runBlocking { CinemetaSource.detail(probe) } }.getOrNull()
        if (detail == null) {
            writeJsonError(out, 502, "detail fetch failed")
            return
        }
        val item = detail.item
        val genres = JSONArray()
        item.genres.forEach { genres.put(it) }
        val cast = JSONArray()
        val members = detail.castMembers.ifEmpty { detail.cast.map { CastMember(name = it) } }
        for (member in members) {
            cast.put(JSONObject()
                .put("name", member.name)
                .apply {
                    putNullableString(this, "role", member.role)
                    putNullableString(this, "photo", imageProxyUrl(member.photo))
                })
        }
        val directors = JSONArray()
        detail.directors.forEach { directors.put(it) }
        val writers = JSONArray()
        detail.writers.forEach { writers.put(it) }
        val episodes = JSONArray()
        for (episode in detail.episodes) {
            episodes.put(JSONObject()
                .put("season", episode.season)
                .put("episode", episode.episode)
                .put("title", episode.title)
                .apply {
                    putNullableString(this, "overview", episode.overview)
                    putNullableString(this, "thumbnail", imageProxyUrl(episode.thumbnail))
                    putNullableString(this, "released", episode.released)
                })
        }
        val json = JSONObject()
            .put("id", item.id.ifBlank { id })
            .put("type", hubTypeOf(item))
            .put("title", item.title)
            .put("genres", genres)
            .put("cast", cast)
            .put("directors", directors)
            .put("writers", writers)
            .put("episodes", episodes)
            .apply {
                putNullableString(this, "year", item.year)
                putNullableString(this, "rating", item.rating)
                putNullableString(this, "runtime", detail.runtime ?: item.runtime)
                putNullableString(this, "ageRating", detail.ageRating)
                putNullableString(this, "overview", detail.synopsis ?: item.overview)
                putNullableString(this, "backdrop", imageProxyUrl(detail.backdrop ?: item.backdrop))
                putNullableString(this, "poster", imageProxyUrl(item.poster))
                putNullableString(this, "logo", imageProxyUrl(item.logo))
            }
        val payload = json.toString()
        putCachedApiJson(cacheKey, payload)
        writeText(out, 200, "application/json", payload, cacheControl = "private, max-age=120")
    }

    /** GET /api/search?q=: Cinemeta search capped at 40 items (blank q -> empty). */
    private fun serveSearch(out: OutputStream, query: Map<String, String>) {
        val q = decodedQuery(query, "q").trim()
        if (q.isEmpty()) {
            writeText(out, 200, "application/json", JSONObject().put("items", JSONArray()).toString())
            return
        }
        val cacheKey = "s:${q.lowercase(Locale.US)}"
        getCachedApiJson(cacheKey)?.let { cached ->
            writeText(out, 200, "application/json", cached, cacheControl = "private, max-age=60")
            return
        }
        val items = runCatching { runBlocking { CinemetaSource.search(q) } }
            .getOrDefault(emptyList())
        val arr = JSONArray()
        items.take(40).forEach { arr.put(hubItemJson(it)) }
        val payload = JSONObject().put("items", arr).toString()
        if (items.isNotEmpty()) putCachedApiJson(cacheKey, payload)
        writeText(out, 200, "application/json", payload, cacheControl = "private, max-age=60")
    }

    /**
     * GET /api/person?name=: actor profile + filmography for the hub person
     * page. Uses the same TmdbPersonClient as the app (TMDB key when set,
     * otherwise the zero-key Wikipedia/TVMaze fallback). Artwork is proxied
     * through /img so the PC never mixes content or leaks the viewer IP.
     */
    private fun servePerson(out: OutputStream, query: Map<String, String>) {
        val name = decodedQuery(query, "name").trim()
        if (name.isBlank() || name.length > 200) {
            writeJsonError(out, 400, "invalid name")
            return
        }
        val cacheKey = "p:${name.lowercase(Locale.US)}"
        getCachedApiJson(cacheKey)?.let { cached ->
            writeText(out, 200, "application/json", cached, cacheControl = "private, max-age=180")
            return
        }
        val detail = runCatching {
            runBlocking {
                TmdbPersonClient.fetchPersonDetail(
                    name = name,
                    tmdbApiKey = "",
                    addons = emptyList(),
                )
            }
        }.getOrNull()
        if (detail == null) {
            writeJsonError(out, 502, "person fetch failed")
            return
        }
        fun creditsArray(credits: List<PersonCreditItem>): JSONArray {
            val arr = JSONArray()
            credits.take(24).forEach { c ->
                val obj = hubItemJson(c.mediaItem)
                putNullableString(obj, "character", c.characterOrJob)
                arr.put(obj)
            }
            return arr
        }
        val json = JSONObject()
            .put("name", detail.name)
            .apply {
                putNullableString(this, "photo", detail.photo?.let { imageProxyUrl(it) })
                putNullableString(this, "birthdayLine", detail.birthdayLine)
                putNullableString(this, "birthPlace", detail.birthPlace)
                putNullableString(this, "knownFor", detail.knownFor)
                putNullableString(this, "biography", detail.biography)
                put("allCreditsCount", detail.allCreditsCount)
                put("popularCredits", creditsArray(detail.popularCredits))
                put("latestCredits", creditsArray(detail.latestCredits))
            }
        val payload = json.toString()
        putCachedApiJson(cacheKey, payload)
        writeText(out, 200, "application/json", payload, cacheControl = "private, max-age=180")
    }

    /**
     * GET /api/now: what the phone is playing right now (hub "Streaming
     * now" card). playing = a stream is selected and the phone has
     * started (position > 0) or is not paused. Artwork fields are null
     * today - LanStream carries no poster/backdrop; the hub falls back
     * to a gradient card and will use them if they are ever populated.
     */
    private fun serveNow(out: OutputStream, snap: LanStream?) {
        val posMs = phonePosMsValue
        val durationMs = phoneDurationMsValue
        val playing = snap != null && (posMs > 0L || !phonePausedValue)
        val progress = if (durationMs > 0L) {
            (posMs.toDouble() / durationMs.toDouble()).coerceIn(0.0, 1.0)
        } else {
            0.0
        }
        val json = JSONObject()
            .put("playing", playing)
            .put("title", snap?.title.orEmpty())
            .put("progress", progress)
            .put("positionMs", posMs)
            .put("durationMs", durationMs)
            .apply {
                putNullableString(this, "backdrop", imageProxyUrl(snap?.backdrop))
                putNullableString(this, "poster", imageProxyUrl(snap?.poster))
            }
        writeText(out, 200, "application/json", json.toString())
    }

    /**
     * GET /img?u=: artwork proxy. Only public http(s) hosts are fetched
     * (non-public literal hosts - loopback/RFC1918/link-local/metadata -
     * are refused up front, and executeFollowingRedirects applies the
     * same block plus the https-downgrade ban to every redirect hop).
     * Bodies are capped at 5 MB and served publicly cacheable for a day.
     */
    private fun serveImage(out: OutputStream, query: Map<String, String>, ifNoneMatch: String?) {
        val rawUrl = decodedQuery(query, "u").trim()
        val targetUrl = rawUrl.toHttpUrlOrNull()
        if (targetUrl == null || (targetUrl.scheme != "http" && targetUrl.scheme != "https")) {
            writeJsonError(out, 400, "invalid url")
            return
        }
        if (Http.isNonPublicHost(targetUrl.host)) {
            writeJsonError(out, 403, "forbidden host")
            return
        }
        val cached = synchronized(imageCache) { imageCache[rawUrl] }
        if (cached != null) {
            if (etagMatches(ifNoneMatch, cached.etag)) {
                writeHead(
                    out,
                    code = 304,
                    contentType = null,
                    contentLength = null,
                    contentRange = null,
                    acceptRanges = null,
                    cacheControl = "public, max-age=86400, immutable",
                    etag = cached.etag,
                )
                return
            }
            writeHead(
                out,
                code = 200,
                contentType = cached.contentType,
                contentLength = cached.bytes.size.toString(),
                contentRange = null,
                acceptRanges = null,
                cacheControl = "public, max-age=86400, immutable",
                etag = cached.etag,
            )
            out.write(cached.bytes)
            out.flush()
            return
        }
        var imageBytes: ByteArray? = null
        var imageContentType = "image/jpeg"
        try {
            val (response, call) = executeFollowingRedirects(targetUrl, emptyMap())
            try {
                response.use { resp ->
                    if (resp.isSuccessful) {
                        val upstreamType = resp.header("Content-Type")
                            ?.substringBefore(';')?.trim()?.lowercase()
                        imageContentType = upstreamType?.takeIf { it.startsWith("image/") }
                            ?: "image/jpeg"
                        val input = resp.body?.byteStream()
                        if (input != null) {
                            input.use { streamIn ->
                                val acc = ByteArrayOutputStream()
                                val buffer = ByteArray(16384)
                                var total = 0
                                var overCap = false
                                while (true) {
                                    val n = streamIn.read(buffer)
                                    if (n == -1) break
                                    total += n
                                    if (total > 5_000_000) {
                                        overCap = true
                                        break
                                    }
                                    acc.write(buffer, 0, n)
                                }
                                if (!overCap) imageBytes = acc.toByteArray()
                            }
                        }
                    }
                }
            } finally {
                activeCalls.remove(call)
            }
        } catch (e: Exception) {
            imageBytes = null
        }
        val bytes = imageBytes
        if (bytes == null) {
            writeText(out, 502, "text/plain", "Image fetch failed")
            return
        }
        val etag = etagForBytes("img", bytes)
        synchronized(imageCache) {
            val prev = imageCache.put(rawUrl, CachedImage(bytes, imageContentType, etag))
            if (prev != null) imageCacheBytes -= prev.bytes.size
            imageCacheBytes += bytes.size
            while (imageCache.size > imageCacheMaxEntries || imageCacheBytes > imageCacheMaxBytes) {
                val it = imageCache.entries.iterator()
                if (!it.hasNext()) break
                val evicted = it.next().value
                it.remove()
                imageCacheBytes -= evicted.bytes.size
            }
        }
        if (etagMatches(ifNoneMatch, etag)) {
            writeHead(
                out,
                code = 304,
                contentType = null,
                contentLength = null,
                contentRange = null,
                acceptRanges = null,
                cacheControl = "public, max-age=86400, immutable",
                etag = etag,
            )
            return
        }
        writeHead(
            out,
            code = 200,
            contentType = imageContentType,
            contentLength = bytes.size.toString(),
            contentRange = null,
            acceptRanges = null,
            cacheControl = "public, max-age=86400, immutable",
            etag = etag,
        )
        out.write(bytes)
        out.flush()
    }

    /**
     * POST /api/request (authenticated): stores the hub's "Request this
     * show" submission for the phone-side integrator to consume via
     * [consumeShowRequest]. Validates the id pattern and field lengths;
     * a new request overwrites any unconsumed one.
     */
    private fun serveShowRequest(out: OutputStream, body: ByteArray) {
        val json = runCatching { JSONObject(body.toString(Charsets.UTF_8)) }.getOrNull()
        if (json == null) {
            writeJsonError(out, 400, "invalid json")
            return
        }
        val id = json.optString("id").trim()
        val type = json.optString("type").trim().lowercase()
        val title = json.optString("title").trim()
        val year = if (json.has("year") && !json.isNull("year")) {
            json.optString("year").trim().takeIf { it.isNotBlank() && it != "null" }
        } else {
            null
        }
        val episodeLabel = if (json.has("episodeLabel") && !json.isNull("episodeLabel")) {
            json.optString("episodeLabel").trim().takeIf { it.isNotBlank() && it != "null" }
        } else {
            null
        }
        if (!isValidHubMediaId(id) || (type != "movie" && type != "series") ||
            title.isEmpty() || title.length > 200 ||
            (episodeLabel?.length ?: 0) > 200 || (year?.length ?: 0) > 32
        ) {
            writeJsonError(out, 400, "invalid request")
            return
        }
        pendingShowRequest = LanCastShowRequest(
            id = id,
            type = type,
            title = title,
            year = year,
            episodeLabel = episodeLabel,
        )
        writeText(out, 200, "application/json", JSONObject().put("ok", true).toString())
    }

    // ------------------------------------------------------------- upstream

    /**
     * True when [targetHost] is the current stream URL's host, a subdomain
     * of it, or its parent domain. Sibling subdomains do NOT count: they
     * share a registrable domain but are a different origin, and stream
     * credentials (Cookie/Authorization/…) must not leak to them.
     */
    private fun hostMatchesStreamHost(targetHost: String): Boolean {
        val streamHost = stream?.url?.let {
            runCatching { it.toHttpUrlOrNull() }.getOrNull()?.host
        } ?: return false
        val target = targetHost.lowercase().removeSuffix(".")
        val expected = streamHost.lowercase().removeSuffix(".")
        if (target.isEmpty() || expected.isEmpty()) return false
        if (target == expected) return true
        if (Http.isIpLiteral(target) || Http.isIpLiteral(expected)) return false
        return target.endsWith(".$expected") || expected.endsWith(".$target")
    }

    /** Reduces any Referer header to its origin; drops an unparseable one. */
    private fun reduceRefererToOrigin(headers: Map<String, String>): Map<String, String> {
        val key = headers.keys.firstOrNull { it.equals("Referer", ignoreCase = true) }
            ?: return headers
        val parsed = headers[key]?.let { runCatching { it.toHttpUrlOrNull() }.getOrNull() }
        val out = headers.toMutableMap()
        if (parsed != null) out[key] = Http.originOf(parsed) else out.remove(key)
        return out
    }

    /**
     * Headers for the FIRST upstream request. Stream headers carry the
     * credentials the extractor got for the stream host itself, so on any
     * other host (CDN segment/key/subtitle/playlist hosts) sensitive
     * headers are stripped up front and Referer is reduced to its origin.
     * Uses [Http.isSensitiveHeader] (Authorization/Cookie and
     * token/secret/api-key style names) rather than a local copy.
     */
    private fun initialUpstreamHeaders(
        headers: Map<String, String>,
        target: HttpUrl,
    ): Map<String, String> {
        if (hostMatchesStreamHost(target.host)) return headers
        return reduceRefererToOrigin(headers.filterKeys { !Http.isSensitiveHeader(it) })
    }

    /**
     * Executes a GET on [noFollowClient], following redirects manually
     * (max 10 hops). Per hop:
     *  - https→http downgrades abort the fetch;
     *  - a public origin redirecting to a non-public literal host
     *    (loopback/RFC1918/link-local/ULA/metadata — see
     *    [Http.isPublicToNonPublicRedirect]) aborts the fetch;
     *  - cross-origin hops permanently drop sensitive headers and reduce
     *    Referer to its origin. Same-origin hops keep headers as-is.
     *
     * On success the final call stays registered in [activeCalls] (the
     * caller removes it once the body is consumed/closed, preserving the
     * stop()-cancels-stalled-body behaviour). Intermediate hop calls are
     * unregistered here; any failure unregisters its call before throwing.
     */
    private fun executeFollowingRedirects(
        startUrl: HttpUrl,
        headers: Map<String, String>,
    ): Pair<okhttp3.Response, okhttp3.Call> {
        var currentUrl = startUrl
        var carried: Map<String, String> = headers
        val maxHops = 10
        for (hop in 0..maxHops) {
            val builder = Request.Builder().url(currentUrl)
            val ua = carried.entries
                .firstOrNull { it.key.equals("User-Agent", ignoreCase = true) }?.value
                ?: Http.UA
            builder.header("User-Agent", ua)
            for ((name, value) in carried) {
                if (!name.equals("User-Agent", ignoreCase = true)) {
                    runCatching { builder.addHeader(name, value) }
                }
            }
            val call = noFollowClient.newCall(builder.build())
            activeCalls.add(call)
            val response = try {
                call.execute()
            } catch (e: Exception) {
                activeCalls.remove(call)
                throw e
            }
            val location = response.header("Location")
            if (response.code !in upstreamRedirectCodes || location.isNullOrBlank()) {
                return response to call
            }
            val nextUrl = currentUrl.resolve(location)
            if (nextUrl == null || hop == maxHops) {
                response.close()
                activeCalls.remove(call)
                throw IOException("upstream redirect rejected")
            }
            if ((currentUrl.scheme == "https" && nextUrl.scheme == "http") ||
                Http.isPublicToNonPublicRedirect(currentUrl, nextUrl)
            ) {
                response.close()
                activeCalls.remove(call)
                throw IOException("upstream redirect blocked")
            }
            if (!Http.sameOrigin(currentUrl, nextUrl)) {
                carried = reduceRefererToOrigin(
                    carried.filterKeys { !Http.isSensitiveHeader(it) },
                )
            }
            response.close()
            activeCalls.remove(call)
            currentUrl = nextUrl
        }
        throw IOException("upstream redirect rejected")
    }

    private fun proxy(
        out: OutputStream,
        url: String,
        headers: Map<String, String>,
        range: String?,
        cacheControl: String = "no-store",
    ) {
        var headersSent = false
        try {
            val targetUrl = url.toHttpUrlOrNull() ?: throw IOException("bad upstream url")
            val carried = initialUpstreamHeaders(headers, targetUrl).toMutableMap()
            // Media must never be gzip-transformed: it would corrupt byte
            // ranges and add latency for zero benefit on a LAN.
            carried.keys.filter { it.equals("Accept-Encoding", ignoreCase = true) }
                .toList().forEach { carried.remove(it) }
            carried["Accept-Encoding"] = "identity"
            range?.let {
                carried.keys.filter { it.equals("Range", ignoreCase = true) }
                    .toList().forEach { name -> carried.remove(name) }
                carried["Range"] = it
            }
            // Stay registered until the body has fully streamed (not just
            // until headers arrive): stop() cancels activeCalls, which is
            // the only way to abort a body read stalled on a trickling
            // upstream after the LAN socket is closed.
            // executeFollowingRedirects registers the final call itself.
            val (response, upstreamCall) = executeFollowingRedirects(targetUrl, carried)
            try {
            response.use { resp ->
                val bodyStream = resp.body?.byteStream()
                if (bodyStream == null) {
                    writeText(out, 502, "text/plain", "Upstream empty response")
                    return
                }
                val expectedLen = resp.header("Content-Length")?.toLongOrNull()
                if (expectedLen == null || expectedLen < 0L) {
                    keepAliveFlag.set(false)
                }
                bodyStream.use { input ->
                    writeHead(
                        out,
                        code = resp.code,
                        contentType = resp.header("Content-Type"),
                        contentLength = resp.header("Content-Length"),
                        contentRange = resp.header("Content-Range"),
                        acceptRanges = resp.header("Accept-Ranges"),
                        cacheControl = cacheControl,
                    )
                    headersSent = true
                    val buffer = ByteArray(128 * 1024)
                    var sent = 0L
                    while (true) {
                        val n = input.read(buffer)
                        if (n == -1) break
                        out.write(buffer, 0, n)
                        sent += n
                    }
                    out.flush()
                    if (expectedLen != null && sent != expectedLen) {
                        keepAliveFlag.set(false)
                    }
                }
            }
            } finally {
                activeCalls.remove(upstreamCall)
            }
        } catch (e: Exception) {
            keepAliveFlag.set(false)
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
        // Include the still-open segment once it holds >=0.5s of media: with
        // long-GOP sources the first rotation can be many seconds away, and
        // listing the growing file (always packet-aligned and flushed on
        // keyframes/128KB/250ms) starts playback quickly.
        val openDur = snapshot?.openDurationSec ?: 0.0
        if (openDur >= 0.5) durations += openDur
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
        val closed = tc.isSegmentClosed(name)
        serveFileRange(
            out,
            file,
            rangeHeader,
            cacheControl = if (closed) "private, max-age=300, immutable" else "no-store",
        )
    }

    private fun serveFileRange(
        out: OutputStream,
        file: File,
        rangeHeader: String?,
        cacheControl: String = "no-store",
    ) {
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
            if (length <= 0L) {
                writeHead(out, 416, "text/plain", null, "bytes */0", null)
                return
            }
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
                        if (e.isNotEmpty()) end = (e.toLongOrNull() ?: end).coerceAtMost(length - 1)
                    }
                    if (start < 0L || start > end || start >= length) {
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
                cacheControl = cacheControl,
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

    private fun serveSubtitle(out: OutputStream, snap: LanStream?, ifNoneMatch: String?) {
        val subUrl = snap?.subtitleUrl
        if (subUrl.isNullOrBlank()) {
            // Embedded text track extracted by the transcoder (MKV subs etc.).
            val cues = transcoder?.extractedCuesSnapshot().orEmpty()
            if (cues.isEmpty()) {
                writeText(out, 404, "text/plain", "No subtitle")
                return
            }
            val srt = cuesToSrt(cues)
            val bytes = srt.toByteArray(Charsets.UTF_8)
            val etag = etagForBytes("sub", bytes)
            if (etagMatches(ifNoneMatch, etag)) {
                writeHead(out, 304, null, null, null, null, cacheControl = "private, no-cache", etag = etag)
                return
            }
            writeHead(out, 200, "text/plain; charset=utf-8", bytes.size.toString(), null, null, cacheControl = "private, no-cache", etag = etag)
            out.write(bytes)
            out.flush()
            return
        }
        val cached = subtitleCache
        if (cached != null && cached.first == subUrl && cached.second.isNotEmpty()) {
            val etag = cached.third
            if (etagMatches(ifNoneMatch, etag)) {
                writeHead(out, 304, null, null, null, null, cacheControl = "private, no-cache", etag = etag)
                return
            }
            val bytes = cached.second.toByteArray(Charsets.UTF_8)
            writeHead(out, 200, "text/plain; charset=utf-8", bytes.size.toString(), null, null, cacheControl = "private, no-cache", etag = etag)
            out.write(bytes)
            out.flush()
            return
        }
        val text = fetchBytesCapped(subUrl, snap?.headers.orEmpty(), 4_000_000)
            ?.let { SubtitleTextDecoder.decode(it) }
        if (text.isNullOrBlank()) {
            writeText(out, 502, "text/plain", "Subtitle fetch failed")
            return
        }
        val bytes = text.toByteArray(Charsets.UTF_8)
        val etag = etagForBytes("sub", bytes)
        subtitleCache = Triple(subUrl, text, etag)
        writeHead(out, 200, "text/plain; charset=utf-8", bytes.size.toString(), null, null, cacheControl = "private, no-cache", etag = etag)
        out.write(bytes)
        out.flush()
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
            val targetUrl = url.toHttpUrlOrNull() ?: return null
            val carried = initialUpstreamHeaders(headers, targetUrl)
            val (response, call) = executeFollowingRedirects(targetUrl, carried)
            try {
                response.use { resp ->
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
        // 64 threads, not 16: ExoPlayer/the PC page open 6+ parallel range
        // requests per media (video, audio rendition, subtitles, segments),
        // so a 16-thread pool starved and stalled streams mid-playback
        // ("it just stops"). Idle threads beyond the core time out.
        8,
        64,
        60L,
        java.util.concurrent.TimeUnit.SECONDS,
        // Bounded queue: a burst of stalled clients gets backpressure
        // instead of pinning unbounded handler threads forever.
        java.util.concurrent.ArrayBlockingQueue(256),
        java.util.concurrent.ThreadFactory { r ->
            Thread(r, "FluxLan").apply { isDaemon = true }
        },
        // AbortPolicy ensures executor saturation/shutdown throws cleanly so
        // acceptLoop closes the socket instead of stalling or dropping FDs.
        java.util.concurrent.ThreadPoolExecutor.AbortPolicy(),
    )

    private fun randomToken(): String {
        val alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnpqrstuvwxyz23456789"
        val rnd = SecureRandom()
        return (1..10).map { alphabet[rnd.nextInt(alphabet.length)] }.joinToString("")
    }

    // Bind allowlist: only ever advertise/bind a private LAN address.
    // VPN/tunnel/cellular interfaces (tun/ppp/rmnet/wg*) and public
    // addresses are excluded so the listener can never end up exposed
    // on a routed or metered interface just because it enumerated first.
    private fun isExcludedBindInterface(name: String): Boolean {
        val n = name.lowercase()
        return n.startsWith("tun") || n.startsWith("ppp") ||
            n.startsWith("rmnet") || n.startsWith("wg")
    }

    private fun isPreferredBindInterface(name: String): Boolean {
        if (isExcludedBindInterface(name)) return false
        val n = name.lowercase()
        return n.startsWith("wlan") || n.startsWith("eth")
    }

    /** Preferred interfaces plus AP-like ones (soft-AP / hotspot naming). */
    private fun isFallbackBindInterface(name: String): Boolean {
        if (isExcludedBindInterface(name)) return false
        val n = name.lowercase()
        return n.startsWith("wlan") || n.startsWith("eth") ||
            n.startsWith("ap") || n.startsWith("swlan")
    }

    /** RFC1918 (10/8, 172.16/12, 192.168/16) or link-local (169.254/16) only. */
    private fun isLanBindableIpv4(address: Inet4Address): Boolean {
        val b = address.address
        if (b.size != 4) return false
        val a = b[0].toInt() and 0xFF
        val second = b[1].toInt() and 0xFF
        return a == 10 ||
            (a == 172 && second in 16..31) ||
            (a == 192 && second == 168) ||
            (a == 169 && second == 254)
    }

    private fun lanIpv4(): String? = runCatching {
        val ifaces = NetworkInterface.getNetworkInterfaces().toList()
            .filter { it.isUp && !it.isLoopback && !isExcludedBindInterface(it.name) }
        fun firstLan(candidates: List<NetworkInterface>) = candidates
            .flatMap { it.inetAddresses.toList() }
            .firstOrNull {
                it is Inet4Address && !it.isLoopbackAddress && isLanBindableIpv4(it)
            }
        // Preferred wlan/eth tier first (unchanged), then the wider
        // AP-like fallback — both restricted to LAN addresses above.
        // No match in either tier fails closed (null): callers must not
        // fall back to an arbitrary interface's public address.
        val preferred = firstLan(ifaces.filter { isPreferredBindInterface(it.name) })
        val fallback = firstLan(ifaces.filter { isFallbackBindInterface(it.name) })
        (preferred ?: fallback)?.hostAddress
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
    private fun readRequestHead(
        input: InputStream,
        deadlineNs: Long,
    ): Pair<String, Map<String, String>>? {
        val headers = mutableMapOf<String, String>()
        var requestLine: String? = null
        var total = 0
        while (true) {
            if (deadlineNs - System.nanoTime() <= 0L) return null
            val lineBytes = readLineBytes(input, 8192, deadlineNs) ?: break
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
        // A deadline expiry mid-head (often via the readLineBytes break
        // above) must not be mistaken for a complete head.
        if (deadlineNs - System.nanoTime() <= 0L) return null
        val first = requestLine ?: return null
        return first to headers
    }

    /** Reads one LF-terminated line (returned without the LF), capped. */
    private fun readLineBytes(input: InputStream, cap: Int, deadlineNs: Long): ByteArray? {
        val acc = ByteArrayOutputStream()
        while (true) {
            if (deadlineNs - System.nanoTime() <= 0L) return null
            val b = input.read()
            if (b == -1) return if (acc.size() > 0) acc.toByteArray() else null
            if (b == 10) break
            acc.write(b)
            if (acc.size() > cap) break
        }
        return acc.toByteArray()
    }

    /** Null when the absolute deadline expires before the body arrives. */
    private fun readBody(input: InputStream, contentLength: Int, deadlineNs: Long): ByteArray? {
        if (contentLength <= 0) return ByteArray(0)
        val capped = minOf(contentLength, 64 * 1024)
        val buffer = ByteArray(capped)
        var read = 0
        while (read < capped) {
            if (deadlineNs - System.nanoTime() <= 0L) return null
            val n = input.read(buffer, read, capped - read)
            if (n == -1) break
            read += n
        }
        return if (read == capped) buffer else buffer.copyOf(read)
    }

    private fun writeText(
        out: OutputStream,
        code: Int,
        contentType: String,
        body: String,
        cacheControl: String = "no-store",
    ) {
        val bytes = body.toByteArray(Charsets.UTF_8)
        writeHead(out, code, contentType, bytes.size.toString(), null, null, cacheControl = cacheControl)
        out.write(bytes)
        out.flush()
    }

    /** Minimal JS-string escaping for the hub token placeholder (same rules as LanCastHubPage). */
    private fun escapeHubToken(text: String): String = buildString(text.length) {
        for (c in text) {
            when (c) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                '<' -> append("\\u003c")
                '>' -> append("\\u003e")
                '\u2028' -> append("\\u2028")
                '\u2029' -> append("\\u2029")
                else -> if (c.code < 0x20) {
                    append("\\u")
                    append(c.code.toString(16).padStart(4, '0'))
                } else {
                    append(c)
                }
            }
        }
    }

    /**
     * Serves auto-updatable hub assets from cacheDir/fluxStream/ (written by
     * HubUpdater). Only simple filenames, no traversal; index/app/style fall
     * back to 404 here because the bundled single-file hub needs none of them.
     */
    private fun serveFluxStreamFile(out: OutputStream, name: String, effectiveToken: String) {
        if (!Regex("^[A-Za-z0-9._-]+$").matches(name) || name.contains("..")) {
            writeText(out, 404, "text/plain", "Not found")
            return
        }
        val file = File(cacheDir, "fluxStream/$name")
        if (!file.isFile || file.length() !in 1..2_000_000L) {
            // Bundled fallback for the entry page only.
            if (name == "index.html") {
                writeText(out, 200, "text/html; charset=utf-8", LanCastHubPage.html(effectiveToken), cacheControl = "no-cache")
            } else {
                writeText(out, 404, "text/plain", "Not found")
            }
            return
        }
        val contentType = when (name.substringAfterLast('.', "").lowercase(Locale.US)) {
            "html" -> "text/html; charset=utf-8"
            "css" -> "text/css; charset=utf-8"
            "js" -> "application/javascript; charset=utf-8"
            "json" -> "application/json; charset=utf-8"
            else -> "application/octet-stream"
        }
        val text = runCatching { file.readText(Charsets.UTF_8) }.getOrElse {
            writeText(out, 404, "text/plain", "Not found")
            return
        }
        val served = if (name.endsWith(".html") || name.endsWith(".js")) {
            text.replace("__TOKEN__", escapeHubToken(effectiveToken))
        } else {
            text
        }
        // Token substitution happens above for html/js, so these responses
        // must never be publicly cacheable (matches the root route's no-cache).
        writeText(out, 200, contentType, served, cacheControl = "private, no-cache")
    }

    private fun writeHead(
        out: OutputStream,
        code: Int,
        contentType: String?,
        contentLength: String?,
        contentRange: String?,
        acceptRanges: String?,
        cacheControl: String = "no-store",
        etag: String? = null,
    ) {
        val reason = when (code) {
            200 -> "OK"
            206 -> "Partial Content"
            304 -> "Not Modified"
            400 -> "Bad Request"
            403 -> "Forbidden"
            404 -> "Not Found"
            416 -> "Range Not Satisfiable"
            500 -> "Internal Server Error"
            502 -> "Bad Gateway"
            else -> ""
        }
        // Only keep the socket open when framing is unambiguous (known
        // Content-Length or bodiless 304).
        val allowKeepAlive = keepAliveFlag.get() == true && (contentLength != null || code == 304)
        if (!allowKeepAlive) keepAliveFlag.set(false)
        val sb = StringBuilder("HTTP/1.1 $code $reason\r\n")
        contentType?.let { sb.append("Content-Type: ").append(it).append("\r\n") }
        contentLength?.let { sb.append("Content-Length: ").append(it).append("\r\n") }
        contentRange?.let { sb.append("Content-Range: ").append(it).append("\r\n") }
        acceptRanges?.let { sb.append("Accept-Ranges: ").append(it).append("\r\n") }
        etag?.let { sb.append("ETag: ").append(it).append("\r\n") }
        sb.append("Cache-Control: ").append(cacheControl).append("\r\n")
        sb.append("X-Content-Type-Options: nosniff\r\n")
        sb.append("Referrer-Policy: no-referrer\r\n")
        if (allowKeepAlive) {
            sb.append("Connection: keep-alive\r\n")
            sb.append("Keep-Alive: timeout=15, max=").append(maxKeepAliveRequests).append("\r\n")
        } else {
            sb.append("Connection: close\r\n")
        }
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
