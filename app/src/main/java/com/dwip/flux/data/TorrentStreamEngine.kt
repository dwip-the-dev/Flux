package com.dwip.flux.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.libtorrent4j.AlertListener
import org.libtorrent4j.Priority
import org.libtorrent4j.SessionManager
import org.libtorrent4j.SettingsPack
import org.libtorrent4j.TorrentFlags
import org.libtorrent4j.TorrentHandle
import org.libtorrent4j.TorrentInfo
import org.libtorrent4j.alerts.Alert
import org.libtorrent4j.alerts.AlertType
import org.libtorrent4j.swig.settings_pack
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.BufferedReader
import java.io.File
import java.io.RandomAccessFile
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.Locale
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ThreadFactory
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

data class TorrentStats(
    val phase: String,
    val title: String,
    val seeds: Int = 0,
    val peers: Int = 0,
    val downloadBps: Int = 0,
    val progress: Float = 0f,
    val bufferPercent: Int = 0,
) {
    fun compactBadge(): String {
        val mbps = downloadBps / (1024f * 1024f)
        val spd = if (mbps >= 1f) String.format(Locale.US, "%.1f MB/s", mbps) else "${(downloadBps / 1024).coerceAtLeast(0)} KB/s"
        val leech = (peers - seeds).coerceAtLeast(0)
        return "P2P · $seeds S / $leech L · $spd"
    }
}

internal data class ByteRange(val start: Long, val end: Long, val partial: Boolean)

internal object TorrentHttpRange {
    fun parseRangeHeader(rangeHeader: String?, totalLength: Long): ByteRange? {
        if (totalLength <= 0L) return null
        if (rangeHeader.isNullOrBlank()) {
            return ByteRange(0L, totalLength - 1L, partial = false)
        }
        val raw = rangeHeader.trim()
        // Unit is case-insensitive ("Bytes=0-99"); a non-bytes unit means "ignore Range".
        val clean = if (raw.startsWith("bytes=", ignoreCase = true)) {
            raw.substring(6).substringBefore(",").trim()
        } else {
            return ByteRange(0L, totalLength - 1L, partial = false)
        }
        val full = ByteRange(0L, totalLength - 1L, partial = false)
        val dash = clean.indexOf('-')
        if (dash < 0) return full // syntactically invalid Range: ignore it (RFC 9110 §14.2)

        val startPart = clean.substring(0, dash).trim()
        val endPart = clean.substring(dash + 1).trim()
        val start: Long
        val end: Long
        if (startPart.isEmpty()) {
            val suffixLen = endPart.toLongOrNull() ?: return full
            if (suffixLen <= 0L) return full // "bytes=-0" is invalid syntax: ignore Range
            start = (totalLength - suffixLen).coerceAtLeast(0L)
            end = totalLength - 1L
        } else {
            start = startPart.toLongOrNull() ?: return full
            end = if (endPart.isEmpty()) {
                totalLength - 1L // open-ended "bytes=256-"
            } else {
                (endPart.toLongOrNull() ?: return full).coerceAtMost(totalLength - 1L)
            }
        }
        if (start < 0L || start >= totalLength) return null // valid but unsatisfiable: caller serves 416
        if (start > end) return full // invalid range-set: ignore Range, serve 200
        return ByteRange(start, end, partial = true)
    }

    fun pickBestVideoFile(namesAndSizes: List<Pair<String, Long>>, requestedIdx: Int?): Int {
        if (namesAndSizes.isEmpty()) return 0
        if (requestedIdx != null && requestedIdx in namesAndSizes.indices) {
            val (name, size) = namesAndSizes[requestedIdx]
            // size > 0: a zero-byte "video" publishes a stream the HTTP layer
            // can only 404 (fileSize 0), so fall through to a playable file.
            if (size > 0L && (isVideoName(name) || size > 5L * 1024L * 1024L)) return requestedIdx
        }
        val videoIndices = namesAndSizes.indices.filter {
            isVideoName(namesAndSizes[it].first) && namesAndSizes[it].second > 0L
        }
        return if (videoIndices.isNotEmpty()) {
            videoIndices.maxByOrNull { namesAndSizes[it].second } ?: 0
        } else {
            namesAndSizes.indices.maxByOrNull { namesAndSizes[it].second } ?: 0
        }
    }

    sealed interface BoundedLine {
        data class Line(val text: String) : BoundedLine
        object Eof : BoundedLine
        object Aborted : BoundedLine
    }

    /**
     * Line reader with a total deadline + length cap, checked per char.
     * BufferedReader.readLine() has neither: a peer trickling one char per
     * ~14s resets the socket's per-read soTimeout forever and only returns
     * at newline/EOF, so post-line deadline checks never ran. EOF after
     * accumulated chars returns those chars as a Line (readLine parity);
     * EOF with nothing accumulated is Eof.
     */
    fun readBoundedLine(reader: BufferedReader, deadlineMs: Long, maxChars: Int = 8192): BoundedLine {
        val sb = StringBuilder()
        while (true) {
            if (System.currentTimeMillis() > deadlineMs) return BoundedLine.Aborted
            val c = reader.read()
            if (c < 0) {
                return if (sb.isEmpty()) BoundedLine.Eof else BoundedLine.Line(stripTrailingCr(sb))
            }
            if (c == '\n'.code) return BoundedLine.Line(stripTrailingCr(sb))
            sb.append(c.toChar())
            if (sb.length > maxChars) return BoundedLine.Aborted
        }
    }

    private fun stripTrailingCr(sb: StringBuilder): String =
        if (sb.isNotEmpty() && sb[sb.lastIndex] == '\r') sb.substring(0, sb.lastIndex) else sb.toString()

    /** Extension for the local stream URL, taken from the file name only (a dotted
     *  directory + extensionless file must not leak '/' into the token-validated path). */
    fun streamExtFor(selectedPath: String): String {
        val fileName = selectedPath.replace('\\', '/').substringAfterLast('/')
        return fileName.substringAfterLast('.', "mkv").lowercase(Locale.US)
            .filter { it.isLetterOrDigit() }.take(10).ifBlank { "mkv" }
    }

    fun mimeFor(selectedPath: String): String {
        val low = selectedPath.lowercase(Locale.US)
        return when {
            low.endsWith(".mp4") || low.endsWith(".m4v") -> "video/mp4"
            low.endsWith(".webm") -> "video/webm"
            low.endsWith(".avi") -> "video/x-msvideo"
            low.endsWith(".mov") -> "video/quicktime"
            low.endsWith(".ts") -> "video/mp2t"
            else -> "video/x-matroska"
        }
    }

    private fun isVideoName(name: String): Boolean {
        val low = name.lowercase(Locale.US)
        return low.endsWith(".mkv") ||
            low.endsWith(".mp4") ||
            low.endsWith(".webm") ||
            low.endsWith(".avi") ||
            low.endsWith(".mov") ||
            low.endsWith(".m4v") ||
            low.endsWith(".ts")
    }
}

object TorrentStallPolicy {
    fun metadataTimeoutSec(attempt: Int): Int = when (attempt) {
        0 -> 20
        1 -> 30
        else -> 45
    }

    fun pieceWaitTimeoutMs(): Long = 45_000L

    fun pieceWaitExpired(nowMs: Long, waitStartMs: Long, timeoutMs: Long = 45_000L): Boolean =
        nowMs - waitStartMs > timeoutMs

    /** Absolute cap for waiting on one piece, even if other pieces keep arriving. */
    const val MAX_PIECE_WAIT_MS = 180_000L

    /**
     * Give up on the piece the player is waiting for only when the download
     * has made no progress anywhere for [pieceWaitTimeoutMs], or after the
     * absolute cap. Previously a fixed 45s per-piece wait aborted the HTTP
     * response mid-stream even while the swarm was actively downloading.
     */
    fun pieceWaitShouldGiveUp(
        nowMs: Long,
        pieceWaitStartMs: Long,
        lastProgressChangeMs: Long,
    ): Boolean =
        nowMs - lastProgressChangeMs > pieceWaitTimeoutMs() ||
            nowMs - pieceWaitStartMs > MAX_PIECE_WAIT_MS

    fun shouldExtendFirstPieceWait(
        elapsedMs: Long,
        peers: Int,
        progress: Float,
        lastProgressChangeMs: Long,
        nowMs: Long,
    ): Boolean = elapsedMs < 90_000L && peers > 0 &&
        (progress > 0f || nowMs - lastProgressChangeMs < 10_000L)

    /** Pieces prioritized ahead of the playhead in streamRange. */
    const val LOOKAHEAD_PIECES = 16

    /**
     * Pieces of the previous lookahead window [prevFirst, prevLast] that fall
     * outside the new window [newFirst, newLast]. Those pieces carry
     * TOP_PRIORITY plus deadlines that are now in the past; libtorrent
     * prioritizes pieces with the earliest deadlines (torrent_handle docs),
     * so an undemoted stale window keeps winning the picker over the piece
     * the player is actually waiting for after a seek.
     */
    fun staleWindowPieces(prevFirst: Int, prevLast: Int, newFirst: Int, newLast: Int): List<Int> {
        if (prevFirst < 0 || prevLast < prevFirst) return emptyList()
        val out = ArrayList<Int>()
        for (p in prevFirst..prevLast) {
            if (p < newFirst || p > newLast) out.add(p)
        }
        return out
    }

    /** Max time a stream may stay blocked writing to a non-reading peer. */
    const val WRITE_STALL_CLOSE_MS = 120_000L

    /**
     * True when a connection has been stuck in the writing phase (not the
     * legitimate piece-wait phase) past [thresholdMs]: the peer stopped
     * reading (frozen/paused player) and the socket should be closed to
     * free its pool thread. Java sockets have no send timeout, so this is
     * the only way to reclaim a write-blocked connection.
     */
    fun writeStallShouldClose(
        writing: Boolean,
        nowMs: Long,
        lastWriteMs: Long,
        thresholdMs: Long = WRITE_STALL_CLOSE_MS,
    ): Boolean = writing && nowMs - lastWriteMs > thresholdMs
}

/**
 * Session tuning for the streaming libtorrent session.
 *
 * Values stay near libtorrent's own defaults (peer_timeout 120s,
 * inactivity_timeout 600s, request_timeout 60s, connection_speed 30/s,
 * torrent_connect_boost 30, connections_limit 200, max_out_request_queue
 * 500, unchoke_slots_limit 8) with modest boosts for fast start. The
 * previous "aggressive" values (peer 5s, inactivity 10s, request 3s,
 * connection_speed 120/s, 500 connections, 1500-deep request queue)
 * made libtorrent snub and disconnect most peers once the initial burst
 * ended: peer count and speed decayed steadily until playback failed.
 * Note request_timeout is a ceiling: the effective snub timeout is
 * min(measured peer latency, this setting), so 3s snubbed every peer
 * slower than 3s.
 */
object TorrentSessionTuning {
    const val CONNECTIONS_LIMIT = 300
    const val CONNECTION_SPEED_PER_SEC = 60
    const val TORRENT_CONNECT_BOOST = 50
    const val UNCHOKE_SLOTS = 12
    const val MAX_OUT_REQUEST_QUEUE = 700
    const val REQUEST_TIMEOUT_SEC = 30
    const val PEER_TIMEOUT_SEC = 60
    const val INACTIVITY_TIMEOUT_SEC = 300
}

/**
 * Aggressive, low-latency on-device P2P torrent streamer backed by `libtorrent4j` + an event-driven
 * localhost HTTP/1.1 `206 Partial Content` range server with 16-piece lookahead.
 */
object TorrentStreamEngine {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    // Bounded (was an unbounded cached pool): every HTTP connection pins a
    // thread for the whole range stream (up to the 180s piece-wait cap, or a
    // write-blocked dead player), so a seek/reconnect storm could mint
    // unbounded threads+sockets (EMFILE/OOM) faster than they retire. 32
    // workers + a small queue covers mpv/ExoPlayer probing with headroom;
    // excess connections are rejected and the socket closed in acceptLoop,
    // which the player simply retries.
    private val clientPool = ThreadPoolExecutor(
        32, 32, 0L, TimeUnit.MILLISECONDS,
        ArrayBlockingQueue(64),
        ThreadFactory { r -> Thread(r, "flux-torrent-http").apply { isDaemon = true } },
        ThreadPoolExecutor.AbortPolicy(),
    )
    private val sessionSeq = AtomicInteger(0)
    private val pieceLock = java.util.concurrent.locks.ReentrantLock()
    private val pieceCondition = pieceLock.newCondition()

    // Serializes fetchMagnet calls per infohash (striped): libtorrent4j's
    // fetchMagnet removes the torrent it added when it returns, so a second
    // concurrent fetch for the same hash (a cancelled caller still blocked
    // in fetchMagnet while the user retries the same title) can lose its
    // torrent mid-wait and burn a full attempt timeout before retrying —
    // or worse, have download() find the dying UPLOAD_MODE fetch torrent.
    // Different hashes only collide on a stripe (1/16), keeping title
    // switches during a dead swarm's metadata wait prompt.
    private val fetchMagnetStripes = Array(16) { java.util.concurrent.locks.ReentrantLock() }

    // Per-connection write-stall tracking for the watchdog below.
    private class WriteGuard(val socket: Socket) {
        /** true while blocked writing; false while legitimately waiting for pieces. */
        @Volatile var writing: Boolean = true
        @Volatile var lastWriteMs: Long = System.currentTimeMillis()
        fun noteWrite(nowMs: Long = System.currentTimeMillis()) {
            lastWriteMs = nowMs
        }
    }

    private val activeWriteGuards = ConcurrentHashMap<Socket, WriteGuard>()
    private val writeWatchdogStarted = AtomicBoolean(false)

    /**
     * Java sockets expose no send timeout, so a player that stops reading
     * but keeps its socket open (frozen/backgrounded) blocks the writing
     * thread forever — and the fixed-size pool's core threads never retire,
     * so enough such connections permanently exhaust HTTP serving. The
     * watchdog closes a socket whose write phase has made no progress for
     * [TorrentStallPolicy.WRITE_STALL_CLOSE_MS]; the blocked write then
     * throws and frees the thread, and players reopen with a Range request.
     */
    private fun startWriteWatchdogOnce() {
        if (!writeWatchdogStarted.compareAndSet(false, true)) return
        scope.launch {
            while (isActive) {
                delay(5_000L)
                val nowMs = System.currentTimeMillis()
                for ((sock, guard) in activeWriteGuards) {
                    if (sock.isClosed) {
                        activeWriteGuards.remove(sock, guard)
                    } else if (TorrentStallPolicy.writeStallShouldClose(guard.writing, nowMs, guard.lastWriteMs)) {
                        runCatching { sock.close() }
                    }
                }
            }
        }
    }

    // Hoisted: this was recompiled on every HTTP connection (seek storms make
    // dozens per second).
    private val streamPathRegex = Regex("^/stream/([A-Za-z0-9-]+)\\.[A-Za-z0-9]+$")

    /** havePiece on a handle a concurrent stop()/remove just invalidated must
     *  read as "not ready" (loop then exits on the handle/token checks), never
     *  throw out of streamRange mid-response. */
    private fun safeHavePiece(handle: TorrentHandle, piece: Int): Boolean =
        runCatching { handle.havePiece(piece) }.getOrDefault(false)

    private fun safePrioritizePiece(handle: TorrentHandle, piece: Int, deadlineMs: Int) {
        runCatching {
            if (!handle.havePiece(piece)) {
                handle.piecePriority(piece, Priority.TOP_PRIORITY)
                handle.setPieceDeadline(piece, deadlineMs)
            }
        }
    }

    private fun signalPiecesChanged() {
        pieceLock.lock()
        try {
            pieceCondition.signalAll()
        } finally {
            pieceLock.unlock()
        }
    }

    private fun awaitPieceChange(timeoutMs: Long) {
        pieceLock.lock()
        try {
            pieceCondition.await(timeoutMs, java.util.concurrent.TimeUnit.MILLISECONDS)
        } finally {
            pieceLock.unlock()
        }
    }

    @Volatile private var cacheRoot: File? = null
    @Volatile private var ltSession: SessionManager? = null
    private var serverSocket: ServerSocket? = null
    private var serverPort: Int = 0
    @Volatile private var statsJob: Job? = null

    /**
     * Immutable snapshot of everything HTTP serving needs for one stream, replaced
     * atomically on session switch. Reading the old separate @Volatile fields one by
     * one let a connection snapshot one session's handle/file with the next session's
     * piece geometry/MIME and serve bytes from the wrong piece boundaries.
     * [token] is the random per-session URL token: the handler validates it, so
     * stale/forged local URLs get 404.
     */
    private data class ActiveStream(
        val handle: TorrentHandle,
        val file: File,
        val fileSize: Long,
        val fileOffset: Long,
        val pieceLen: Int,
        val firstPiece: Int,
        val lastPiece: Int,
        val mime: String,
        val token: String,
    )

    @Volatile private var activeStream: ActiveStream? = null
    @Volatile private var activeDir: File? = null

    private val _statsFlow = MutableStateFlow<TorrentStats?>(null)
    val statsFlow: StateFlow<TorrentStats?> = _statsFlow.asStateFlow()

    fun init(rootCacheDir: File) {
        val root = File(rootCacheDir, "torrent_stream").apply { mkdirs() }
        cacheRoot = root
        // A previous process may have been killed mid-stream (stop() never
        // ran): its stream_* dirs are orphans no live torrent can point at
        // after a fresh start. Sweep them now instead of leaving GBs
        // behind until the next torrent stream happens to start.
        launchStaleDirSweep(root)
    }

    /** Async orphan sweep; re-reads activeDir/sessionSeq at execution time. */
    private fun launchStaleDirSweep(root: File) {
        scope.launch {
            runCatching {
                root.listFiles()?.forEach { f ->
                    if (f.isDirectory && f.name.startsWith("stream_") &&
                        f != activeDir && f.name != "stream_${sessionSeq.get()}"
                    ) {
                        runCatching { f.deleteRecursively() }
                    }
                }
            }
        }
    }

    @Synchronized
    private fun ensureSessionAndServer(): Pair<SessionManager, Int> {
        val session = ltSession ?: SessionManager().also { sm ->
            sm.start()
            // Publish before applying settings: if a setter ever threw, the next call
            // must reuse this started session instead of leaking a second native one.
            ltSession = sm
            val settings = SettingsPack().apply {
                downloadRateLimit(0)
                uploadRateLimit(0)
                activeDownloads(6)
                connectionsLimit(TorrentSessionTuning.CONNECTIONS_LIMIT)
                setEnableDht(true)
                setEnableLsd(true)
                setMaxMetadataSize(8 * 1024 * 1024)
                setInteger(settings_pack.int_types.connection_speed.swigValue(), TorrentSessionTuning.CONNECTION_SPEED_PER_SEC)
                setInteger(settings_pack.int_types.torrent_connect_boost.swigValue(), TorrentSessionTuning.TORRENT_CONNECT_BOOST)
                setInteger(settings_pack.int_types.unchoke_slots_limit.swigValue(), TorrentSessionTuning.UNCHOKE_SLOTS)
                setInteger(settings_pack.int_types.max_out_request_queue.swigValue(), TorrentSessionTuning.MAX_OUT_REQUEST_QUEUE)
                setInteger(settings_pack.int_types.max_allowed_in_request_queue.swigValue(), 2000)
                setInteger(settings_pack.int_types.aio_threads.swigValue(), 8)
                setInteger(settings_pack.int_types.request_timeout.swigValue(), TorrentSessionTuning.REQUEST_TIMEOUT_SEC)
                setInteger(settings_pack.int_types.peer_timeout.swigValue(), TorrentSessionTuning.PEER_TIMEOUT_SEC)
                setInteger(settings_pack.int_types.inactivity_timeout.swigValue(), TorrentSessionTuning.INACTIVITY_TIMEOUT_SEC)
                setBoolean(settings_pack.bool_types.allow_multiple_connections_per_ip.swigValue(), true)
                setBoolean(settings_pack.bool_types.prioritize_partial_pieces.swigValue(), true)
                setBoolean(settings_pack.bool_types.strict_end_game_mode.swigValue(), true)
                setBoolean(settings_pack.bool_types.piece_extent_affinity.swigValue(), true)
            }
            sm.applySettings(settings)
            if (!sm.isDhtRunning) sm.startDht()
            sm.addListener(object : AlertListener {
                override fun types(): IntArray = intArrayOf(AlertType.PIECE_FINISHED.swig())
                override fun alert(alert: Alert<*>?) {
                    signalPiecesChanged()
                }
            })
            ltSession = sm
        }
        if (serverSocket == null || serverSocket?.isClosed == true) {
            val srv = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
            serverPort = srv.localPort
            serverSocket = srv
            scope.launch { acceptLoop(srv) }
        }
        startWriteWatchdogOnce()
        return session to serverPort
    }

    suspend fun startStream(
        magnetUri: String,
        title: String,
        desiredFileIdx: Int? = null,
        hintPrefersMpv: Boolean = false,
        onLog: (String) -> Unit = {},
    ): ResolveResult = withContext(Dispatchers.IO) {
        val token = sessionSeq.incrementAndGet()
        // Capture the outgoing torrent's hash before stopActiveOnly clears
        // it: libtorrent processes remove_torrent on its network thread, so
        // the dying torrent can still be findable below (see removal poll).
        val prevHash = runCatching { activeStream?.handle?.infoHash() }.getOrNull()
        stopActiveOnly()

        val root = cacheRoot ?: File(System.getProperty("java.io.tmpdir"), "flux_torrent_stream").apply { mkdirs() }
        val (session, port) = ensureSessionAndServer()
        if (session.isPaused) session.resume()
        if (!session.isDhtRunning) session.startDht()

        val torrentDir = File(root, "stream_$token").apply { mkdirs() }
        activeDir = torrentDir

        _statsFlow.value = TorrentStats("Searching peers…", title)
        onLog("p2p · aggressive swarm connect (500 peers · DHT/LSD/trackers)…")

        // Wait (bounded) for the previous torrent's removal to land in the
        // session. Until then fetchMagnet can find the dying torrent and
        // save-resume off it, and download() takes its found-branch —
        // adjusting priorities on the OLD handle whose save path is the
        // just-deleted previous dir, never moving storage to torrentDir.
        // The new stream would then poll for a file libtorrent writes
        // elsewhere and fail after the full first-piece wait.
        if (prevHash != null) {
            var waitedMs = 0L
            while (waitedMs < 2_000L && token == sessionSeq.get() && isActive &&
                runCatching { session.find(prevHash) != null }.getOrDefault(false)
            ) {
                Thread.sleep(50L)
                waitedMs += 50L
            }
            if (token != sessionSeq.get()) {
                cleanupOwned(token, null, torrentDir, null)
                return@withContext ResolveResult.Failure("Torrent cancelled.", emptyList())
            }
            if (!isActive) {
                cleanupOwned(token, null, torrentDir, null)
                throw CancellationException("Torrent stream cancelled.")
            }
        }

        var metaBytes: ByteArray? = null
        val fetchKey = DebridResolver.normalizeTorrentHash(null, magnetUri) ?: magnetUri
        val magnetLock = fetchMagnetStripes[fetchKey.hashCode().mod(fetchMagnetStripes.size)]
        magnetLock.lock()
        try {
        // A caller cancelled while queued on the lock must not burn a
        // blocking fetchMagnet attempt before noticing.
        if (token != sessionSeq.get()) {
            cleanupOwned(token, null, torrentDir, null)
            return@withContext ResolveResult.Failure("Torrent cancelled.", emptyList())
        }
        if (!isActive) {
            cleanupOwned(token, null, torrentDir, null)
            throw CancellationException("Torrent stream cancelled.")
        }
        for (attempt in 0..2) {
            onLog("p2p · metadata attempt ${attempt + 1}…")
            metaBytes = runCatching {
                session.fetchMagnet(magnetUri, TorrentStallPolicy.metadataTimeoutSec(attempt), torrentDir)
            }.getOrNull()
            if (metaBytes != null && metaBytes.isNotEmpty()) break
            if (token != sessionSeq.get()) {
                cleanupOwned(token, null, torrentDir, null)
                return@withContext ResolveResult.Failure("Torrent cancelled.", emptyList())
            }
            // Caller cancellation does not move sessionSeq, and fetchMagnet is a
            // blocking call cancellation cannot interrupt: without this check a
            // cancelled caller still burned the remaining attempts (up to ~75s
            // more) before the post-loop isActive check finally fired.
            if (!isActive) {
                cleanupOwned(token, null, torrentDir, null)
                throw CancellationException("Torrent stream cancelled.")
            }
            if (attempt < 2) {
                if (session.isPaused) session.resume()
                if (!session.isDhtRunning) session.startDht()
            }
        }
        } finally {
            magnetLock.unlock()
        }

        if (token != sessionSeq.get()) {
            cleanupOwned(token, null, torrentDir, null)
            return@withContext ResolveResult.Failure("Torrent cancelled.", emptyList())
        }
        if (metaBytes == null || metaBytes.isEmpty()) {
            cleanupOwned(token, null, torrentDir, null)
            return@withContext ResolveResult.Failure(
                "Timed out fetching torrent metadata (0 responsive peers for this release). Pick a higher-seeder release.",
                listOf("p2p · metadata timeout"),
            )
        }

        val info = runCatching { TorrentInfo.bdecode(metaBytes) }.getOrNull()
        if (info == null) {
            cleanupOwned(token, null, torrentDir, null)
            return@withContext ResolveResult.Failure("Corrupt torrent metadata.", listOf("p2p · bdecode failed"))
        }

        val storage = info.files()
        val filesList = (0 until storage.numFiles()).map { idx ->
            storage.filePath(idx) to storage.fileSize(idx)
        }
        // Empty/zero-byte torrents: filePath/piece lookups below assumed at
        // least one real file and threw out of startStream (or published a
        // stream the HTTP layer can only 404 with fileSize 0). Fail cleanly.
        if (filesList.isEmpty() || filesList.all { it.second <= 0L }) {
            cleanupOwned(token, null, torrentDir, null)
            return@withContext ResolveResult.Failure(
                "Torrent contains no playable files.",
                listOf("p2p · empty torrent"),
            )
        }
        val selectedIdx = TorrentHttpRange.pickBestVideoFile(filesList, desiredFileIdx)
        val selectedPath = storage.filePath(selectedIdx)
        val fileSize = storage.fileSize(selectedIdx)
        val fileOffset = storage.fileOffset(selectedIdx)
        val pieceLen = info.pieceLength().coerceAtLeast(1)
        val firstPiece = storage.pieceIndexAtFile(selectedIdx).coerceIn(0, (info.numPieces() - 1).coerceAtLeast(0))
        val lastPiece = storage.lastPieceIndexAtFile(selectedIdx).coerceIn(firstPiece, (info.numPieces() - 1).coerceAtLeast(firstPiece))

        val priorities = Array(storage.numFiles()) { idx ->
            if (idx == selectedIdx) Priority.DEFAULT else Priority.IGNORE
        }

        val handle = runCatching {
            session.download(info, torrentDir, null, priorities, null, TorrentFlags.SEQUENTIAL_DOWNLOAD)
            session.find(info.infoHash())
        }.getOrNull()
        if (handle == null) {
            // download() may have added the torrent before throwing/failing to attach:
            // remove it by hash so it cannot keep downloading into torrentDir unseen
            // (no handle was ever stored for stopActiveOnly to find later).
            if (token == sessionSeq.get()) {
                runCatching { session.find(info.infoHash()) }.getOrNull()?.let { orphan ->
                    runCatching { session.remove(orphan) }
                }
            }
            cleanupOwned(token, null, torrentDir, null)
            return@withContext ResolveResult.Failure("Failed to attach torrent handle.", listOf("p2p · handle missing"))
        }

        // A concurrent stop()/session switch can remove this handle between
        // find() and these native calls; guard them so a throw here cannot
        // escape startStream with the torrent/dir unowned (the token/isActive
        // rechecks below then run the owner-local cleanup as intended).
        runCatching {
            handle.setFlags(TorrentFlags.SEQUENTIAL_DOWNLOAD)
            handle.resume()

            // Immediately prioritize first 12 pieces sequentially + last 2 pieces (MOOV / MKV Cues)
            val headCount = 12.coerceAtMost(lastPiece - firstPiece + 1)
            for (i in 0 until headCount) {
                handle.piecePriority(firstPiece + i, Priority.TOP_PRIORITY)
                handle.setPieceDeadline(firstPiece + i, i * 35)
            }
            val tailCount = 4.coerceAtMost(lastPiece - firstPiece + 1)
            for (i in 0 until tailCount) {
                handle.piecePriority(lastPiece - i, Priority.TOP_PRIORITY)
                handle.setPieceDeadline(lastPiece - i, 120)
            }
        }

        val videoFile = File(torrentDir, selectedPath)
        // Re-check ownership before publishing shared state: stop()/a newer stream may
        // have claimed the engine while metadata was in flight. cleanupOwned only
        // touches this invocation's own handle/dir, never the newer session's.
        if (token != sessionSeq.get()) {
            cleanupOwned(token, handle, torrentDir, null)
            return@withContext ResolveResult.Failure("Torrent cancelled.", emptyList())
        }
        // Caller cancellation (not stop()) does not move sessionSeq: without
        // this check a coroutine cancelled during the blocking metadata fetch
        // could still publish activeStream + stats job below and leak a
        // downloading torrent with no owner, because the polling loop's
        // delay() is the first suspension point that would notice.
        if (!isActive) {
            cleanupOwned(token, handle, torrentDir, null)
            throw CancellationException("Torrent stream cancelled.")
        }
        val streamToken = java.util.UUID.randomUUID().toString()
        activeStream = ActiveStream(
            handle = handle,
            file = videoFile,
            fileSize = fileSize,
            fileOffset = fileOffset,
            pieceLen = pieceLen,
            firstPiece = firstPiece,
            lastPiece = lastPiece,
            mime = TorrentHttpRange.mimeFor(selectedPath),
            token = streamToken,
        )

        val attachedStatsJob = startStatsLoop(token, title, handle)

        onLog("p2p · fast-start ${selectedPath.substringAfterLast('/')} (${Util.formatBytes(fileSize).orEmpty()})")

        // Start playback as soon as piece #0 is verified (while pieces 1..12 continue streaming at top priority)
        val waitStartMs = System.currentTimeMillis()
        val startDeadlineMs = waitStartMs + 30_000L
        val hardDeadlineMs = waitStartMs + 90_000L
        var lastProgressValue = 0f
        var lastProgressChangeMs = waitStartMs
        var extendedLogged = false
        var lastLogSec = -1
        try {
        while (token == sessionSeq.get() && System.currentTimeMillis() < hardDeadlineMs) {
            val nowMs = System.currentTimeMillis()
            // A concurrent stop() can invalidate the handle between the token
            // check and this native call; treat a throw as "not ready" so the
            // loop exits via the token check instead of escaping with the
            // just-published activeStream/stats job still attached.
            val hasFirst = runCatching { handle.havePiece(firstPiece) }.getOrDefault(false)
            val st = runCatching { handle.status() }.getOrNull()
            val pollProgress = st?.progress() ?: lastProgressValue
            if (pollProgress != lastProgressValue) {
                lastProgressValue = pollProgress
                lastProgressChangeMs = nowMs
            }
            if (st != null) {
                val pct = if (hasFirst) 100 else (st.progress() * 1000).toInt().coerceIn(5, 95)
                _statsFlow.value = TorrentStats(
                    phase = if (hasFirst) "Ready" else "Connecting $pct%",
                    title = title,
                    seeds = st.numSeeds(),
                    peers = st.numPeers(),
                    downloadBps = st.downloadPayloadRate(),
                    progress = st.progress(),
                    bufferPercent = pct,
                )
                val elapsedSec = ((30_000L - (startDeadlineMs - System.currentTimeMillis())) / 2500L).toInt()
                if (elapsedSec != lastLogSec) {
                    lastLogSec = elapsedSec
                    val kb = st.downloadPayloadRate() / 1024
                    onLog("p2p · ${st.numSeeds()} seeds · ${st.numPeers()} peers · $kb KB/s")
                }
            }
            if (hasFirst && videoFile.exists()) {
                break
            }
            if (nowMs >= startDeadlineMs) {
                val peers = st?.numPeers() ?: 0
                val elapsedMs = nowMs - waitStartMs
                if (!TorrentStallPolicy.shouldExtendFirstPieceWait(
                        elapsedMs, peers, pollProgress, lastProgressChangeMs, nowMs
                    )
                ) {
                    break
                }
                if (!extendedLogged) {
                    extendedLogged = true
                    onLog("p2p · waiting for first piece (peers alive, extending wait)…")
                }
            }
            delay(100L)
        }
        } catch (e: CancellationException) {
            // Caller cancelled (e.g. preview dismissed): delay() bypasses the token
            // checks below, so without this the attached torrent kept downloading
            // into torrentDir forever with no owner to stop it.
            cleanupOwned(token, handle, torrentDir, attachedStatsJob)
            throw e
        }

        if (token != sessionSeq.get()) {
            cleanupOwned(token, handle, torrentDir, attachedStatsJob)
            return@withContext ResolveResult.Failure("Torrent cancelled.", emptyList())
        }
        if (!isActive) {
            cleanupOwned(token, handle, torrentDir, attachedStatsJob)
            throw CancellationException("Torrent stream cancelled.")
        }
        if (!runCatching { handle.havePiece(firstPiece) }.getOrDefault(false)) {
            // Owner-local cleanup only: the global stopActiveOnly() here could race a
            // newer stream that claimed the engine between the token check above and
            // this call, and delete the newer session's in-flight directory.
            cleanupOwned(token, handle, torrentDir, attachedStatsJob)
            return@withContext ResolveResult.Failure(
                "No seeders responded quickly enough for this release. Pick one with more seeders.",
                listOf("p2p · initial piece timeout"),
            )
        }
        if (activeStream?.handle !== handle) {
            cleanupOwned(token, handle, torrentDir, attachedStatsJob)
            return@withContext ResolveResult.Failure("Torrent cancelled.", emptyList())
        }

        val ext = TorrentHttpRange.streamExtFor(selectedPath)
        val localUrl = "http://127.0.0.1:$port/stream/$streamToken.$ext"
        onLog("p2p · streaming -> $localUrl")

        ResolveResult.Success(
            options = listOf(
                StreamOption(
                    label = "P2P Fast Stream · $title",
                    url = localUrl,
                    isHls = false,
                    prefersMpv = hintPrefersMpv && !DeviceCapabilities.current.decodes4kHevcMain10,
                ),
            ),
            log = listOf("p2p · streaming -> $localUrl"),
        )
    }

    private fun startStatsLoop(token: Int, title: String, handle: TorrentHandle): Job? {
        // A stale invocation must not cancel the current session's stats loop and
        // replace it with a stillborn one (its loop exits on the token check).
        if (token != sessionSeq.get()) return null
        statsJob?.cancel()
        val job = scope.launch {
            var lastProgress = 0f
            var lastProgressChangeAt = System.currentTimeMillis()
            while (isActive && token == sessionSeq.get() &&
                runCatching { handle.isValid }.getOrDefault(false)
            ) {
                val st = runCatching { handle.status() }.getOrNull()
                if (st != null) {
                    val nowMs = System.currentTimeMillis()
                    val progress = st.progress()
                    if (progress != lastProgress) {
                        lastProgress = progress
                        lastProgressChangeAt = nowMs
                    }
                    val phase = when {
                        progress >= 1f -> "Streaming"
                        nowMs - lastProgressChangeAt > 20_000L -> "Stalled"
                        else -> "Streaming"
                    }
                    _statsFlow.value = TorrentStats(
                        phase = phase,
                        title = title,
                        seeds = st.numSeeds(),
                        peers = st.numPeers(),
                        downloadBps = st.downloadPayloadRate(),
                        progress = st.progress(),
                        bufferPercent = (st.progress() * 100).toInt().coerceIn(0, 100),
                    )
                }
                delay(1_000L)
            }
        }
        statsJob = job
        return job
    }

    fun stop() {
        sessionSeq.incrementAndGet()
        signalPiecesChanged()
        stopActiveOnly()
    }

    /**
     * Tear down exactly what one startStream invocation created (its handle, its
     * token-named dir, its stats job). Shared fields are cleared only while they
     * still point at this invocation, so a stale invocation finishing late can
     * never clear — or schedule deletion of — a newer session's state.
     */
    private fun cleanupOwned(token: Int, handle: TorrentHandle?, dir: File, ownedStatsJob: Job?) {
        ownedStatsJob?.cancel()
        if (ownedStatsJob != null && statsJob === ownedStatsJob) statsJob = null
        // Only delete the dir once its torrent is actually out of the session.
        // When removal is skipped below (newer same-hash session owns the
        // holder), our handle stays live and keeps writing into this dir:
        // deleting it anyway raced libtorrent's writers and let it recreate
        // an orphan dir no later sweep necessarily revisited.
        var handleRemoved = handle == null
        if (handle != null) {
            val ownsHolder = activeStream?.handle === handle
            if (ownsHolder) activeStream = null
            // If a newer session now owns the holder with a different handle, removing
            // ours from the session could still pull the torrent out from under it
            // (same-hash re-stream): leak ours rather than kill live playback.
            // A *different*-hash torrent shares nothing with the live holder,
            // though: remove ours, or the leaked handle keeps downloading
            // into a dir we refuse to delete (unbounded disk fill) and holds
            // an activeDownloads slot. The same-hash leak self-heals when the
            // newer session stops: its remove() takes the shared torrent out.
            val sameTorrentAsActive = !ownsHolder && activeStream != null &&
                runCatching { handle.infoHash() == activeStream?.handle?.infoHash() }.getOrDefault(false)
            if (activeStream == null || ownsHolder || !sameTorrentAsActive) {
                handleRemoved = runCatching {
                    if (handle.isValid) ltSession?.remove(handle)
                    true
                }.getOrDefault(false)
            }
        }
        if (activeDir == dir) activeDir = null
        if (token == sessionSeq.get()) {
            // Still the current session: clear the shared UI state it owns.
            _statsFlow.value = null
        }
        signalPiecesChanged()
        if (handleRemoved) {
            scope.launch { runCatching { dir.deleteRecursively() } }
        }
    }

    private fun stopActiveOnly() {
        statsJob?.cancel()
        statsJob = null
        _statsFlow.value = null
        val snap = activeStream
        activeStream = null
        signalPiecesChanged()
        if (snap != null) {
            runCatching {
                if (snap.handle.isValid) ltSession?.remove(snap.handle)
            }
        }
        val oldDir = activeDir
        activeDir = null
        if (oldDir != null) {
            scope.launch { runCatching { oldDir.deleteRecursively() } }
        }
        // Orphan sweep runs async and re-checks at execution time: never delete the
        // directory a now-current session is using (or is about to claim by token),
        // which the old synchronous snapshot could capture mid-start.
        cacheRoot?.let { launchStaleDirSweep(it) }
    }

    private fun acceptLoop(srv: ServerSocket) {
        while (!srv.isClosed) {
            // A transient accept() failure (e.g. EMFILE under a seek storm) must not
            // kill the only accept loop: the socket stays open, ensureSession never
            // recreates it, and every later stream would hang on a dead listener.
            val sock = runCatching { srv.accept() }.getOrNull()
            if (sock == null) {
                if (srv.isClosed) break
                runCatching { Thread.sleep(100L) }
                continue
            }
            runCatching { clientPool.execute { handleHttpClient(sock) } }
                .onFailure { runCatching { sock.close() } }
        }
    }

    private fun handleHttpClient(socket: Socket) {
        socket.use { s ->
            runCatching {
                s.tcpNoDelay = true
                s.sendBufferSize = 256 * 1024
                // Bound the header phase only: a peer that connects and never sends
                // (or trickles) would otherwise pin a pool thread + socket forever.
                // Cleared before streaming, which never reads from the socket.
                s.soTimeout = 15_000
                // soTimeout bounds each individual read, not the header phase:
                // a peer trickling one line per ~14s reset it forever (100+
                // lines pinned a worker for tens of minutes). Enforce a total
                // header deadline, checked after every line read.
                val headerDeadlineMs = System.currentTimeMillis() + 15_000L
                val reader = BufferedInputStream(s.getInputStream()).bufferedReader(Charsets.US_ASCII)
                // Bounded reads (deadline + length cap, checked per char):
                // readLine() only returns at newline/EOF, so a peer trickling
                // one char per ~14s reset soTimeout forever and the checks
                // below never ran — including for the request line itself.
                val reqLine = when (val r = TorrentHttpRange.readBoundedLine(reader, headerDeadlineMs)) {
                    is TorrentHttpRange.BoundedLine.Line -> r.text
                    else -> return // Eof (no request) or Aborted (deadline/length)
                }
                val parts = reqLine.split(' ')
                if (parts.size < 2) return
                val method = parts[0].uppercase(Locale.US)
                // Validate the per-session token in the path; wrong/stale tokens get 404 below.
                val requestPath = parts[1].substringBefore('?')
                val pathToken = streamPathRegex
                    .matchEntire(requestPath)?.groupValues?.get(1)

                var rangeHeader: String? = null
                var headerLines = 0
                while (true) {
                    val line = when (val r = TorrentHttpRange.readBoundedLine(reader, headerDeadlineMs)) {
                        is TorrentHttpRange.BoundedLine.Line -> r.text
                        TorrentHttpRange.BoundedLine.Aborted -> return
                        TorrentHttpRange.BoundedLine.Eof -> break
                    }
                    if (line.isBlank()) break
                    if (++headerLines > 100) return
                    val colon = line.indexOf(':')
                    if (colon > 0 && line.substring(0, colon).trim().equals("Range", true)) {
                        rangeHeader = line.substring(colon + 1).trim()
                    }
                }

                // Single atomic snapshot: every field below (incl. MIME and piece
                // geometry in streamRange) comes from this one session generation.
                val snap = activeStream
                val totalLen = snap?.fileSize ?: 0L
                if (snap == null || totalLen <= 0L ||
                    pathToken == null || pathToken != snap.token) {
                    val out = BufferedOutputStream(s.getOutputStream(), 256 * 1024)
                    out.write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                    out.flush()
                    return
                }

                val byteRange = TorrentHttpRange.parseRangeHeader(rangeHeader, totalLen)
                val out = BufferedOutputStream(s.getOutputStream(), 256 * 1024)
                if (byteRange == null) {
                    out.write("HTTP/1.1 416 Range Not Satisfiable\r\nContent-Range: bytes */$totalLen\r\nConnection: close\r\n\r\n".toByteArray())
                    out.flush()
                    return
                }

                val contentLen = byteRange.end - byteRange.start + 1L
                val headers = buildString {
                    if (byteRange.partial) {
                        append("HTTP/1.1 206 Partial Content\r\n")
                        append("Content-Range: bytes ${byteRange.start}-${byteRange.end}/$totalLen\r\n")
                    } else {
                        append("HTTP/1.1 200 OK\r\n")
                    }
                    append("Content-Type: ${snap.mime}\r\n")
                    append("Accept-Ranges: bytes\r\n")
                    append("Content-Length: $contentLen\r\n")
                    append("Connection: close\r\n\r\n")
                }
                out.write(headers.toByteArray(Charsets.US_ASCII))
                out.flush()
                if (method == "HEAD") return

                s.soTimeout = 0
                val guard = WriteGuard(s)
                activeWriteGuards[s] = guard
                try {
                    streamRange(snap, byteRange.start, byteRange.end, out, guard)
                } finally {
                    activeWriteGuards.remove(s)
                }
            }
        }
    }

    private fun streamRange(
        stream: ActiveStream,
        start: Long,
        end: Long,
        out: BufferedOutputStream,
        guard: WriteGuard,
    ) {
        val handle = stream.handle
        val file = stream.file
        val pieceLen = stream.pieceLen.toLong().coerceAtLeast(1L)
        val fileOffset = stream.fileOffset
        val firstPiece = stream.firstPiece
        val lastPiece = stream.lastPiece
        val buf = ByteArray(128 * 1024)
        var cursor = start
        var windowFirst = -1
        var windowLast = -1
        var emptyReads = 0

        guard.writing = false
        var waitCreate = 0
        while (!file.exists() && activeStream === stream && waitCreate < 200) {
            Thread.sleep(25L)
            waitCreate++
        }
        if (!file.exists()) return

        RandomAccessFile(file, "r").use { raf ->
            while (cursor <= end && activeStream === stream && handle.isValid) {
                val absPos = fileOffset + cursor
                val pieceIdx = (absPos / pieceLen).toInt().coerceIn(firstPiece, lastPiece)

                val newWindowLast = minOf(pieceIdx + TorrentStallPolicy.LOOKAHEAD_PIECES - 1, lastPiece)
                if (pieceIdx != windowFirst) {
                    // Demote the previous window's leftovers: their
                    // TOP_PRIORITY + now-past deadlines would keep winning
                    // the picker over the piece being waited on (and keep
                    // torrent progress ticking, delaying the no-progress
                    // give-up below). Finished pieces are skipped.
                    for (p in TorrentStallPolicy.staleWindowPieces(windowFirst, windowLast, pieceIdx, newWindowLast)) {
                        if (!safeHavePiece(handle, p)) {
                            runCatching {
                                handle.piecePriority(p, Priority.DEFAULT)
                                handle.resetPieceDeadline(p)
                            }
                        }
                    }
                    windowFirst = pieceIdx
                    windowLast = newWindowLast
                    for (ahead in 0 until TorrentStallPolicy.LOOKAHEAD_PIECES) {
                        val p = pieceIdx + ahead
                        if (p > lastPiece) break
                        safePrioritizePiece(handle, p, ahead * 40)
                    }
                    // Align the sequential picker with the playhead instead
                    // of always restarting from the file's first piece.
                    runCatching { handle.setSequentialRange(pieceIdx) }
                }

                guard.writing = false
                val waitStartMs = System.currentTimeMillis()
                var lastRefreshMs = waitStartMs
                var lastProgress = runCatching { handle.status().progress() }.getOrDefault(0f)
                var lastProgressChangeMs = waitStartMs
                var pieceWaitTimedOut = false
                while (!safeHavePiece(handle, pieceIdx) && activeStream === stream && handle.isValid) {
                    awaitPieceChange(120L)
                    val waitNowMs = System.currentTimeMillis()
                    if (waitNowMs - lastRefreshMs >= 5_000L) {
                        lastRefreshMs = waitNowMs
                        val prog = runCatching { handle.status().progress() }.getOrNull()
                        if (prog != null && prog != lastProgress) {
                            lastProgress = prog
                            lastProgressChangeMs = waitNowMs
                        }
                        for (ahead in 0 until TorrentStallPolicy.LOOKAHEAD_PIECES) {
                            val p = pieceIdx + ahead
                            if (p > lastPiece) break
                            safePrioritizePiece(handle, p, ahead * 40)
                        }
                    }
                    if (TorrentStallPolicy.pieceWaitShouldGiveUp(
                            waitNowMs, waitStartMs, lastProgressChangeMs
                        )
                    ) {
                        pieceWaitTimedOut = true
                        break
                    }
                }
                if (pieceWaitTimedOut) break
                if (activeStream !== stream || !handle.isValid) break

                // From here the watchdog may reclaim this socket if the
                // peer stops reading (see WriteGuard).
                guard.writing = true
                val pieceEndInFile = ((pieceIdx + 1).toLong() * pieceLen) - fileOffset
                val maxReadable = (pieceEndInFile - cursor).coerceAtMost(end - cursor + 1L)
                // Never invent a 1-byte read past this piece's end: that byte would
                // come from a piece whose havePiece() was never verified.
                if (maxReadable <= 0L) break
                val chunkLen = maxReadable.coerceAtMost(buf.size.toLong()).toInt()

                raf.seek(cursor)
                val read = raf.read(buf, 0, chunkLen)
                if (read <= 0) {
                    // Piece verified but file reads EOF (truncated/replaced under us):
                    // give up after ~10s so the player reconnects instead of hanging
                    // on this thread forever.
                    if (++emptyReads > 250) break
                    awaitPieceChange(40L)
                    continue
                }
                emptyReads = 0
                val writeResult = runCatching { out.write(buf, 0, read) }
                if (writeResult.isFailure) break
                guard.noteWrite()
                cursor += read
                if (cursor > end || read < buf.size) {
                    out.flush()
                    guard.noteWrite()
                }
            }
            out.flush()
            guard.noteWrite()
        }
    }
}
