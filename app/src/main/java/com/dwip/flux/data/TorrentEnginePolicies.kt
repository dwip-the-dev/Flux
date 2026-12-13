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
