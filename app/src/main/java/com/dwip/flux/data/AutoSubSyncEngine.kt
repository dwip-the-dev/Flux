package com.dwip.flux.data

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaDataSource
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.Request
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.charset.Charset
import java.util.zip.GZIPInputStream
import java.util.zip.ZipInputStream
import java.nio.ByteOrder
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToLong
import kotlin.math.sin
import kotlin.math.sqrt

data class SubtitleCueInterval(
    val startMs: Long,
    val endMs: Long,
)

data class VadAudioChunk(
    val startMs: Long,
    val binDurationMs: Long = 100L,
    /** Normalized speech probability / activity [0f..1f] per bin. */
    val bins: FloatArray,
)

/**
 * Multi-chunk Voice Activity Detector (VAD) subtitle-audio auto-synchronizer.
 *
 * Instead of sampling a single 10s linear clip (which fails on silence/music or >10s intro
 * offsets), samples 7 spaced 20-second audio windows spread across the whole runtime
 * (see [chunkTargets]) via HTTP Range requests (or local file seeking), extracts
 * speech-band (300-3400 Hz) + ZCR + adaptive-floor voice activity into
 * 100ms binary/weighted frames, and cross-correlates against subtitle cue intervals across
 * +/-60s and common FPS ratios (1.0, 25/23.976, 23.976/25, 24/23.976, 23.976/24).
 *
 * Upgrades on top of that DSP baseline, each fully defensive (any failure silently
 * keeps the previous behaviour): decoded mono PCM is also fed to the Silero ONNX VAD
 * ([SileroVadEngine]) whose per-32ms probabilities are max-pooled into the same 100ms
 * bins when available, and the pooled correlation is refined near a robust
 * per-window offset consensus ([SubtitleSpeechAligner]) instead of only around the
 * global coarse optimum.
 */
object AutoSubSyncEngine {

    private const val BIN_MS = 100L
    internal const val CHUNK_DURATION_MS = 20_000L

    // Defensive bounds for untrusted subtitle bodies / public API inputs.
    // Legitimate tracks have at most a few thousand cues and the extractor
    // produces 7 chunks of 120 bins; these caps keep parsing, correlation
    // (steps x observations) and rewriting linear-ish on adversarial input.
    private const val MAX_SUBTITLE_CUES = 20_000
    private const val MAX_AUDIO_CHUNKS = 16
    private const val MAX_BINS_PER_CHUNK = 1_200
    private const val MAX_OFFSET_SEC = 300.0
    private const val MAX_TIMESTAMP_MS = 24L * 3_600_000L
    private const val AUTO_SYNC_TIMEOUT_MS = 180_000L
    private const val HLS_AUTO_SYNC_TIMEOUT_MS = 60_000L

    // Absolute correlation floor: below this, the best (offset, speed) over the
    // whole search grid is noise-level (maximizing over ~600 offsets x 5 speeds
    // inflates weak correlations past the confidence gate on music/sparse
    // dialogue), so confidence is capped under the caller's 0.12 apply-gate.
    private const val MIN_CORRELATION_FLOOR = 0.15
    private const val CHUNK_DECODE_TIMEOUT_MS = 20_000L

    // Accepts both HH:MM:SS.mmm and hour-less MM:SS.mmm WebVTT timestamps.
    private val srtVttRegex = Regex(
        """(?:(?:(\d{1,2}):)?(\d{1,2}):)?(\d{1,2})[.,](\d{2,3})\s*-->\s*(?:(?:(\d{1,2}):)?(\d{1,2}):)?(\d{1,2})[.,](\d{2,3})""",
    )
    private val assDialogueRegex = Regex("""Dialogue:\s*\d+,(\d+):(\d{2}):(\d{2})[.](\d{2}),(\d+):(\d{2}):(\d{2})[.](\d{2}),""")
    private val ttmlBeginEndRegex = Regex(
        """\bbegin\s*=\s*["'](?:(\d{1,2}):)?(\d{1,2}):(\d{2})(?:[.,](\d{1,3}))?["'][^>]*\bend\s*=\s*["'](?:(\d{1,2}):)?(\d{1,2}):(\d{2})(?:[.,](\d{1,3}))?["']""",
        RegexOption.IGNORE_CASE,
    )

    // One process-wide Silero engine/session reused across syncs instead of
    // creating (asset read + native session) and closing it on every sync.
    // processClip() makes reset+inference atomic, so sharing is safe.
    @Volatile
    private var sharedSileroEngineRef: SileroVadEngine? = null

    private fun sharedSileroEngine(context: Context): SileroVadEngine? {
        sharedSileroEngineRef?.let { return it }
        synchronized(this) {
            sharedSileroEngineRef?.let { return it }
            val created = runCatching { SileroVadEngine(context.applicationContext) }.getOrNull()
            sharedSileroEngineRef = created
            return created
        }
    }

    /**
     * Parses SRT, WebVTT, or ASS cue intervals into sorted milliseconds intervals.
     */
    fun parseSubtitleCues(rawText: String): List<SubtitleCueInterval> {
        if (rawText.isBlank()) return emptyList()
        val out = mutableListOf<SubtitleCueInterval>()

        for (m in srtVttRegex.findAll(rawText)) {
            val sMs = toMillis(m.groupValues[1], m.groupValues[2], m.groupValues[3], m.groupValues[4])
            val eMs = toMillis(m.groupValues[5], m.groupValues[6], m.groupValues[7], m.groupValues[8])
            if (eMs > sMs) out += SubtitleCueInterval(sMs, eMs)
            if (out.size >= MAX_SUBTITLE_CUES) break
        }

        if (out.isEmpty()) {
            for (m in assDialogueRegex.findAll(rawText)) {
                val sMs = toMillis(m.groupValues[1], m.groupValues[2], m.groupValues[3], m.groupValues[4] + "0")
                val eMs = toMillis(m.groupValues[5], m.groupValues[6], m.groupValues[7], m.groupValues[8] + "0")
                if (eMs > sMs) out += SubtitleCueInterval(sMs, eMs)
                if (out.size >= MAX_SUBTITLE_CUES) break
            }
        }

        if (out.isEmpty()) {
            for (m in ttmlBeginEndRegex.findAll(rawText)) {
                val sMs = toMillis(m.groupValues[1], m.groupValues[2], m.groupValues[3], m.groupValues[4].ifEmpty { "0" })
                val eMs = toMillis(m.groupValues[5], m.groupValues[6], m.groupValues[7], m.groupValues[8].ifEmpty { "0" })
                if (eMs > sMs) out += SubtitleCueInterval(sMs, eMs)
                if (out.size >= MAX_SUBTITLE_CUES) break
            }
        }
        return out.sortedBy { it.startMs }
    }

    /**
     * Where the 20-second analysis windows start for a stream of
     * [durationMs]: four windows spread across the usable timeline
     * (skipping the opening 45s and the last 45s of credits). Seven windows
     * gave a slightly better drift baseline but meant 7 network fetches and
     * ~20s before any result; four still span most of the film while roughly
     * halving sync time. Pure and deterministic for unit tests.
     * Degenerate durations collapse to fewer (or zero) windows: a stream
     * no longer than one window yields a single window at 0, and a
     * non-positive duration yields none (caller fails closed).
     */
    internal fun chunkTargets(
        durationMs: Long,
        chunkDurationMs: Long = CHUNK_DURATION_MS,
    ): List<Long> {
        if (durationMs <= 0L) return emptyList()
        val chunk = chunkDurationMs.coerceAtLeast(1L)
        if (durationMs <= chunk) return listOf(0L)
        val start = minOf(45_000L, durationMs - chunk)
        val latestStart = maxOf(start, durationMs - 45_000L - chunk)
        val span = latestStart - start
        if (span <= 0L) return listOf(start)
        val fractions = listOf(0.0, 0.35, 0.7, 1.0)
        return fractions.map { fraction -> start + (span * fraction).toLong() }.distinct()
    }

    private fun toMillis(hStr: String, mStr: String, sStr: String, msStr: String): Long {
        // Saturate components: ASS hour fields are \d+ (unbounded), and
        // h * 3_600_000 would overflow Long on adversarial timestamps.
        val h = (hStr.toLongOrNull() ?: 0L).coerceIn(0L, 10_000L)
        val m = (mStr.toLongOrNull() ?: 0L).coerceIn(0L, 10_000L)
        val s = (sStr.toLongOrNull() ?: 0L).coerceIn(0L, 100_000L)
        val ms = when (msStr.length) {
            1 -> (msStr.toLongOrNull() ?: 0L) * 100L
            2 -> (msStr.toLongOrNull() ?: 0L) * 10L
            else -> msStr.take(3).toLongOrNull() ?: 0L
        }
        return h * 3_600_000L + m * 60_000L + s * 1_000L + ms
    }

    /**
     * Downloads subtitle TEXT for AI sync with layered fallbacks, returning
     * (text, errorNote). Single-strategy fetching is what kept failing in
     * the field: CDNs answer attachment/octet-stream (discarded by the
     * text-scrape client), some hosts serve ZIP packs (dl.opensubtitles.org,
     * SubDL packs), and per-host quirks (403 on one client path) sink every
     * candidate with one generic message. Order:
     *  1. raw byte fetch via the player client (auto-redirects, zip-aware,
     *     charset-aware) — handles zip packs and attachment bodies;
     *  2. [Http.request] text path (manual redirects) as fallback.
     * A local `file://` path (AI-rewritten tracks) is read directly.
     */
    suspend fun downloadSubtitleTextDiag(
        url: String,
        referer: String? = null,
    ): Pair<String?, String?> = withContext(Dispatchers.IO) {
        val clean = url.trim()
        if (clean.isBlank()) return@withContext null to "empty subtitle URL"
        if (clean.startsWith("file://", ignoreCase = true) || clean.startsWith("/")) {
            val text = runCatching { File(clean.removePrefix("file://")).readText() }.getOrNull()
            return@withContext text?.takeIf { it.isNotBlank() } to
                if (text.isNullOrBlank()) "subtitle file not readable" else null
        }
        var lastError: String? = null
        val (bytes, charset, byteError) = fetchSubtitleBytes(clean, referer)
        if (bytes != null) {
            val text = extractSubtitleText(bytes, charset)
            if (text.isNotBlank()) return@withContext text to null
            lastError = "unreadable subtitle body (${bytes.size} bytes)"
        } else {
            lastError = byteError
        }
        val res = runCatching {
            Http.request(clean, headers = referer?.let { mapOf("Referer" to it) }.orEmpty())
        }.getOrNull()
        if (res != null && res.code in 200..299 && res.body.isNotBlank()) {
            return@withContext res.body to null
        }
        if (res != null && res.code != 0) lastError = "HTTP ${res.code}"
        null to (lastError ?: "subtitle download failed")
    }

    /** Convenience wrapper: just the text (or null). */
    suspend fun downloadSubtitleText(url: String, referer: String? = null): String? =
        downloadSubtitleTextDiag(url, referer).first

    private data class SubtitleBytes(
        val bytes: ByteArray?,
        val charset: Charset?,
        val error: String?,
    )

    private fun fetchSubtitleBytes(url: String, referer: String?): SubtitleBytes {
        val builder = Request.Builder().url(url).header("User-Agent", Http.UA)
        if (!referer.isNullOrBlank() && Http.isValidHeaderValue(referer)) {
            builder.header("Referer", referer)
        }
        return runCatching {
            Http.playerClient.newCall(builder.build()).execute().use { res ->
                if (res.code !in 200..299) {
                    return@use SubtitleBytes(null, null, "HTTP ${res.code}")
                }
                val charset = res.body?.contentType()?.charset() ?: Charsets.UTF_8
                val source = res.body?.source()
                    ?: return@use SubtitleBytes(null, null, "empty response body")
                val sink = okio.Buffer()
                var remaining = 8L * 1024 * 1024
                while (remaining > 0L) {
                    val read = source.read(sink, minOf(8192L, remaining))
                    if (read == -1L) break
                    remaining -= read
                }
                SubtitleBytes(sink.readByteArray(), charset, null)
            }
        }.getOrDefault(SubtitleBytes(null, null, "subtitle download failed"))
    }

    /**
     * Bytes -> subtitle text: ZIP packs (PK signature) are unpacked to their
     * first .srt/.vtt/.ass entry; a UTF-8 BOM is stripped; decoding uses the
     * response charset (single-byte charsets keep the ASCII timing markers
     * intact even when prose mojibakes).
     */
    internal fun extractSubtitleText(bytes: ByteArray, charset: Charset? = null): String {
        if (bytes.size >= 4 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte() &&
            bytes[2] == 3.toByte() && bytes[3] == 4.toByte()
        ) {
            unzipFirstSubtitle(bytes)?.let { return it }
        }
        val decodedBytes = if (bytes.size >= 2 && bytes[0] == 0x1F.toByte() && bytes[1] == 0x8B.toByte()) {
            gunzipBounded(bytes) ?: bytes
        } else {
            bytes
        }
        val body = decodedBytes.copyOfRange(
            if (decodedBytes.size >= 3 && decodedBytes[0] == 0xEF.toByte() && decodedBytes[1] == 0xBB.toByte() &&
                decodedBytes[2] == 0xBF.toByte()
            ) 3 else 0,
            decodedBytes.size,
        )
        return runCatching { String(body, charset ?: Charsets.UTF_8) }.getOrDefault("")
    }

    private fun gunzipBounded(bytes: ByteArray): ByteArray? = runCatching {
        GZIPInputStream(ByteArrayInputStream(bytes)).use { gis ->
            val out = ByteArrayOutputStream()
            val buf = ByteArray(8192)
            var total = 0
            while (total < 8 * 1024 * 1024) {
                val n = gis.read(buf)
                if (n <= 0) break
                out.write(buf, 0, n)
                total += n
            }
            out.toByteArray()
        }
    }.getOrNull()

    private fun unzipFirstSubtitle(bytes: ByteArray): String? = runCatching {
        ZipInputStream(ByteArrayInputStream(bytes)).use { zis ->
            var entry = zis.nextEntry
            var fallbackText: String? = null
            while (entry != null) {
                val name = entry.name.lowercase(Locale.US)
                if (name.endsWith(".srt") || name.endsWith(".vtt") ||
                    name.endsWith(".ass") || name.endsWith(".ssa")
                ) {
                    val out = ByteArrayOutputStream()
                    val buf = ByteArray(8192)
                    var total = 0
                    while (total < 8 * 1024 * 1024) {
                        val n = zis.read(buf)
                        if (n <= 0) break
                        out.write(buf, 0, n)
                        total += n
                    }
                    return@use String(out.toByteArray(), Charsets.UTF_8)
                        .removePrefix("\uFEFF").takeIf { it.isNotBlank() }
                }
                if (fallbackText == null && !entry.isDirectory && entry.name.length < 256) {
                    // Keep scanning for a subtitle entry; a text entry is last resort.
                    val out = ByteArrayOutputStream()
                    val buf = ByteArray(8192)
                    var total = 0
                    while (total < 1_000_000) {
                        val n = zis.read(buf)
                        if (n <= 0) break
                        out.write(buf, 0, n)
                        total += n
                    }
                    fallbackText = String(out.toByteArray(), Charsets.UTF_8)
                        .removePrefix("\uFEFF").takeIf { it.isNotBlank() }
                }
                entry = zis.nextEntry
            }
            fallbackText
        }
    }.getOrNull()

    /**
     * Multi-chunk cross-correlation across [audioChunks] against [cues].
     * Pure Kotlin & deterministic so it can be unit-tested offline.
     */
    fun findBestAlignment(
        audioChunks: List<VadAudioChunk>,
        cues: List<SubtitleCueInterval>,
        maxOffsetSec: Double = 60.0,
    ): VadSyncResult {
        val boundedChunks = audioChunks.take(MAX_AUDIO_CHUNKS)
        val boundedCues = cues.take(MAX_SUBTITLE_CUES)
        if (boundedChunks.isEmpty() || boundedCues.isEmpty()) {
            return VadSyncResult(0.0, 1.0, 0f, boundedChunks.size, "Not enough speech chunks or subtitle cues.")
        }
        val safeMaxOffsetSec = if (maxOffsetSec.isFinite()) {
            maxOffsetSec.coerceIn(0.0, MAX_OFFSET_SEC)
        } else {
            0.0
        }

        val maxCueEndMs = boundedCues.maxOf { it.endMs }.coerceIn(0L, 6L * 3_600_000L)
        val maxEndMs = (maxCueEndMs + (safeMaxOffsetSec * 1000.0).toLong() + 60_000L)
            .coerceAtMost(6L * 3_600_000L)
        val totalBins = ((maxEndMs / BIN_MS) + 2).toInt().coerceAtLeast(100)
        // Difference array: O(cues + bins). The previous per-bin fill loop was
        // O(cues x bins) when many cues span the whole grid (adversarial
        // start/end timestamps clamped onto the same grid).
        val diff = IntArray(totalBins + 1)
        for (cue in boundedCues) {
            val sIdx = (cue.startMs / BIN_MS).toInt().coerceIn(0, totalBins - 1)
            val eIdx = (cue.endMs / BIN_MS).toInt().coerceIn(sIdx, totalBins - 1)
            diff[sIdx]++
            diff[eIdx + 1]--
        }
        val cueGrid = BooleanArray(totalBins)
        var runningCues = 0
        var activeBins = 0
        for (idx in 0 until totalBins) {
            runningCues += diff[idx]
            cueGrid[idx] = runningCues > 0
            if (runningCues > 0) activeBins++
        }
        val cueMean = activeBins.toDouble() / totalBins.toDouble().coerceAtLeast(1.0)

        // Precompute non-silent chunk bin pairs to evaluate correlation fast.
        // Observations are kept grouped per chunk so each window can also be scored
        // independently for the consensus step below; the pooled list preserves the
        // original global-correlation behaviour exactly.
        data class ChunkObs(val audioSec: Double, val centeredAudio: Double)
        val perChunkObservations = mutableListOf<List<ChunkObs>>()
        val observations = mutableListOf<ChunkObs>()
        for (chunk in boundedChunks) {
            val binCount = min(chunk.bins.size, MAX_BINS_PER_CHUNK)
            // Sanitize bins to the documented [0,1] activity range: a NaN or
            // huge finite bin would poison every correlation score (NaN
            // confidence also slips past the caller's `< 0.12` weak check).
            val cleanBins = DoubleArray(binCount) { i ->
                val v = chunk.bins[i].toDouble()
                if (v.isFinite()) v.coerceIn(0.0, 1.0) else 0.0
            }
            val chunkMean = if (binCount > 0) cleanBins.average() else 0.0
            val chunkObs = (0 until binCount).map { i ->
                ChunkObs((chunk.startMs + i * chunk.binDurationMs.coerceAtLeast(1L)) / 1000.0, cleanBins[i] - chunkMean)
            }
            perChunkObservations += chunkObs
            observations += chunkObs
        }
        if (observations.isEmpty()) {
            return VadSyncResult(0.0, 1.0, 0f, boundedChunks.size, "No audio speech frames detected.")
        }

        // Pearson-style correlation of [obs] (audio energy precomputed as [audioNorm])
        // against the cue grid at one (offset, speed) candidate, with the original
        // gentle penalty for non-1.0 FPS ratios. Shared by the global search, the
        // per-window estimates, and the fine refinement so scoring never drifts.
        fun correlationScore(obs: List<ChunkObs>, audioNorm: Double, offsetSec: Double, speed: Double): Double {
            var dot = 0.0
            var subSq = 0.0
            for (o in obs) {
                // t_audio = t_sub * speed + offsetSec => t_sub = (t_audio - offsetSec) / speed
                val subTimeMs = ((o.audioSec - offsetSec) / speed) * 1000.0
                val binIdx = (subTimeMs / BIN_MS).toInt()
                val cueActive = if (binIdx in 0 until totalBins) cueGrid[binIdx] else false
                val centeredSub = (if (cueActive) 1.0 else 0.0) - cueMean
                dot += o.centeredAudio * centeredSub
                subSq += centeredSub * centeredSub
            }
            val denom = audioNorm * sqrt(subSq).coerceAtLeast(1e-5)
            // Prefer speed=1.0 gently unless drift clearly improves correlation.
            // Any non-1.0 candidate takes the penalty (telecine diff is only
            // ~0.001, below the old 0.002 threshold, and must not win for free).
            val penalty = if (speed != 1.0) 0.015 else 0.0
            return (dot / denom) - penalty
        }

        val speedCandidates = listOf(
            1.0,
            25.0 / 23.976, // PAL 25fps subtitle playing on 23.976fps stream
            23.976 / 25.0, // 23.976fps subtitle playing on 25fps stream
            24.0 / 23.976, // 24fps (theatrical) subtitle playing on 23.976fps stream
            23.976 / 24.0, // 23.976fps subtitle playing on a 24fps stream
        )
        val maxSteps = ((safeMaxOffsetSec * 10.0) / 2.0).toInt() // 0.2s coarse step
        var bestScore = Double.NEGATIVE_INFINITY
        var bestOffsetSec = 0.0
        var bestSpeed = 1.0
        var secondBestScore = Double.NEGATIVE_INFINITY

        val audioEnergyNorm = sqrt(observations.sumOf { it.centeredAudio * it.centeredAudio }).coerceAtLeast(1e-5)

        for (speed in speedCandidates) {
            for (step in -maxSteps..maxSteps) {
                val offsetSec = step * 0.2
                val score = correlationScore(observations, audioEnergyNorm, offsetSec, speed)
                if (score > bestScore) {
                    secondBestScore = bestScore
                    bestScore = score
                    bestOffsetSec = offsetSec
                    bestSpeed = speed
                } else if (score > secondBestScore) {
                    secondBestScore = score
                }
            }
        }

        // Per-window consensus: score each chunk independently at the globally best
        // FPS ratio (so genuine drift doesn't make windows legitimately disagree),
        // keep windows whose own best correlation is meaningful, and reduce their
        // best offsets to a robust consensus. Any failure here (no agreeing windows,
        // flat/silent chunks) simply leaves consensus null and the original fine
        // refinement below runs unchanged.
        val windowOffsets = mutableListOf<Double>()
        for (chunkObs in perChunkObservations) {
            if (chunkObs.isEmpty()) continue
            val chunkNorm = sqrt(chunkObs.sumOf { it.centeredAudio * it.centeredAudio })
            if (chunkNorm < 1e-4) continue // silent/flat window carries no timing signal
            var chunkBestScore = Double.NEGATIVE_INFINITY
            var chunkBestOffsetSec = 0.0
            for (step in -maxSteps..maxSteps) {
                val offsetSec = step * 0.2
                val score = correlationScore(chunkObs, chunkNorm, offsetSec, bestSpeed)
                if (score > chunkBestScore) {
                    chunkBestScore = score
                    chunkBestOffsetSec = offsetSec
                }
            }
            if (chunkBestScore > 0.10) windowOffsets += chunkBestOffsetSec
        }
        val consensusOffsetSec = runCatching {
            SubtitleSpeechAligner.consensusOffset(windowOffsets)
        }.getOrNull()

        if (consensusOffsetSec != null) {
            // Final correlation restricted to +/-1.5s around the consensus at 0.05s
            // steps. Seeded with the global coarse best, so the result can never be
            // worse than the pre-consensus estimate if the consensus was misleading.
            for (deltaIdx in -30..30) {
                val offsetSec = consensusOffsetSec + deltaIdx * 0.05
                val score = correlationScore(observations, audioEnergyNorm, offsetSec, bestSpeed)
                if (score > bestScore) {
                    bestScore = score
                    bestOffsetSec = offsetSec
                }
            }
        } else {
            // Fine refinement +/-0.30s at 0.05s step around bestOffsetSec (original path)
            val center = bestOffsetSec
            for (deltaIdx in -6..6) {
                val offsetSec = center + deltaIdx * 0.05
                val score = correlationScore(observations, audioEnergyNorm, offsetSec, bestSpeed)
                if (score > bestScore) {
                    bestScore = score
                    bestOffsetSec = offsetSec
                }
            }
        }

        val rawConfidence = ((bestScore * 2.5) + ((bestScore - secondBestScore) * 3.0)).toFloat()
        val coercedConfidence = if (rawConfidence.isFinite()) rawConfidence.coerceIn(0f, 1f) else 0f
        val confidence = if (bestScore < MIN_CORRELATION_FLOOR) {
            minOf(coercedConfidence, 0.05f)
        } else {
            coercedConfidence
        }
        val roundedOffset = (bestOffsetSec * 20.0).roundToLong() / 20.0
        val fpsLabel = if (bestSpeed != 1.0) {
            String.format(Locale.US, " · FPS %.4fx", bestSpeed)
        } else {
            ""
        }
        return VadSyncResult(
            offsetSec = roundedOffset,
            speedRatio = bestSpeed,
            confidence = confidence,
            sampledChunks = boundedChunks.size,
            message = if (confidence >= 0.12f) {
                String.format(
                    Locale.US,
                    "VAD synced %d chunks: %+.2fs%s",
                    boundedChunks.size,
                    roundedOffset,
                    fpsLabel,
                )
            } else {
                "Weak speech correlation (${boundedChunks.size} chunks); kept best estimate ${String.format(Locale.US, "%+.2fs", roundedOffset)}"
            },
        )
    }

    /**
     * True when a sync result must be applied by rewriting the subtitle file
     * (any detected FPS-ratio drift, telecine included) instead of a constant
     * delay. Candidate speeds are discrete, so exact inequality is correct —
     * the old `> 0.002` epsilon silently swallowed every 24↔23.976 result.
     */
    internal fun shouldRewriteWithTransform(speedRatio: Double): Boolean = speedRatio != 1.0

    /**
     * Picks which audio track (by index into [languages]) to analyze for VAD:
     * the first whose canonical language matches [hint], else the first track.
     * Containers often lead with commentary/descriptive audio whose activity
     * correlates with nothing.
     */
    internal fun pickAudioTrackIndex(languages: List<String?>, hint: String?): Int {
        val wanted = SubtitlePreferencePolicy.canonicalLanguage(hint)
        if (wanted.isNotEmpty()) {
            val idx = languages.indexOfFirst { SubtitlePreferencePolicy.canonicalLanguage(it) == wanted }
            if (idx >= 0) return idx
        }
        return 0
    }

    /**
     * Candidate audio track order for MediaCodec extraction:
     * preferred-language tracks first, standard Android-decodable MIME types
     * (AAC/MP3/Opus/Vorbis/FLAC/PCM) ahead of surround formats (AC3/EAC3/DTS/TrueHD)
     * that frequently lack platform MediaCodec decoders on mobile devices.
     */
    internal fun orderedAudioTrackIndices(
        languages: List<String?>,
        mimes: List<String>,
        hint: String?,
    ): List<Int> {
        val wanted = SubtitlePreferencePolicy.canonicalLanguage(hint)
        fun isWidelySupported(mime: String): Boolean {
            val m = mime.lowercase(Locale.US)
            return m.contains("mp4a") || m.contains("aac") || m.contains("mpeg") ||
                m.contains("opus") || m.contains("vorbis") || m.contains("flac") ||
                m.contains("raw")
        }
        return languages.indices.sortedWith(
            compareByDescending<Int> { idx ->
                val langMatch = wanted.isNotEmpty() && SubtitlePreferencePolicy.canonicalLanguage(languages[idx]) == wanted
                val mimeOk = isWidelySupported(mimes.getOrElse(idx) { "" })
                (if (langMatch) 10 else 0) + (if (mimeOk) 2 else 0)
            }.thenBy { it },
        )
    }

    /**
     * Total size from a Range probe, or null when the response does not prove
     * Range support. A Content-Range header (any 2xx) proves it; a bare 206
     * Content-Length is trusted; a Range-ignoring 200 Content-Length is NOT
     * (committing to the range source then fails every block).
     */
    internal fun probeTotalLength(code: Int, contentRange: String?, contentLength: String?): Long? {
        if (code !in 200..299) return null
        // On a 200 (non-partial) response, prefer Content-Length; only trust
        // Content-Range when it is a genuine partial response (206).
        if (code == 206) {
            val totalFromRange = contentRange?.substringAfter('/')?.trim()?.toLongOrNull()
            if (totalFromRange != null && totalFromRange > 1024L) return totalFromRange
            return contentLength?.toLongOrNull()?.takeIf { it > 1024L }
        }
        return contentLength?.toLongOrNull()?.takeIf { it > 1024L }
    }

    /** File extension matching the subtitle format actually present in [body]. */
    fun subtitleFileExtension(body: String): String = when {
        isAssSubtitle(body) -> "ass"
        isTtmlSubtitle(body) -> "ttml"
        isVttSubtitle(body) -> "vtt"
        else -> "srt"
    }

    fun isAssSubtitle(body: String): Boolean =
        body.contains("[Script Info]", ignoreCase = true) ||
            body.lineSequence().any { it.trimStart().startsWith("Dialogue:") }

    fun isVttSubtitle(body: String): Boolean = body.trimStart().startsWith("WEBVTT")

    fun isTtmlSubtitle(body: String): Boolean {
        val trimmed = body.trimStart()
        return trimmed.contains("<tt", ignoreCase = true) &&
            (trimmed.contains("</tt>", ignoreCase = true) || trimmed.contains("<tt xmlns", ignoreCase = true))
    }

    /**
     * Rewrites cue timestamps when an FPS drift speed ratio (!= 1.0) or fixed
     * offset is needed universally across both ExoPlayer and libmpv. Format
     * aware: SRT/VTT timing lines keep their own syntax, and ASS Dialogue
     * start/end fields are rewritten in place (the SRT regex previously
     * corrupted ASS lines into `start --> end` text and broke VTT separators).
     */
    fun rewriteSrtWithTransform(rawSrt: String, offsetSec: Double, speedRatio: Double): String {
        // Non-finite/degenerate transforms would saturate roundToLong() and
        // corrupt every cue; leave the track untouched instead.
        if (!offsetSec.isFinite() || !speedRatio.isFinite() || speedRatio <= 0.0) return rawSrt
        return when {
            isAssSubtitle(rawSrt) -> rewriteAssTimestamps(rawSrt, offsetSec, speedRatio)
            isTtmlSubtitle(rawSrt) -> rewriteTtmlTimestamps(rawSrt, offsetSec, speedRatio)
            isVttSubtitle(rawSrt) -> rewriteTimingLines(rawSrt, offsetSec, speedRatio, vtt = true)
            else -> rewriteTimingLines(rawSrt, offsetSec, speedRatio, vtt = false)
        }
    }

    private fun shiftMs(ms: Long, offsetSec: Double, speedRatio: Double): Long {
        val v = ms * speedRatio + offsetSec * 1000.0
        if (v.isNaN()) return 0L
        return v.roundToLong().coerceIn(0L, MAX_TIMESTAMP_MS)
    }

    private fun rewriteTimingLines(raw: String, offsetSec: Double, speedRatio: Double, vtt: Boolean): String {
        return srtVttRegex.replace(raw) { m ->
            val s0 = toMillis(m.groupValues[1], m.groupValues[2], m.groupValues[3], m.groupValues[4])
            val e0 = toMillis(m.groupValues[5], m.groupValues[6], m.groupValues[7], m.groupValues[8])
            val s1 = shiftMs(s0, offsetSec, speedRatio)
            val e1 = shiftMs(e0, offsetSec, speedRatio)
                .coerceAtLeast(minOf(s1 + 200L, MAX_TIMESTAMP_MS))
            if (vtt) "${formatVttMs(s1)} --> ${formatVttMs(e1)}" else "${formatSrtMs(s1)} --> ${formatSrtMs(e1)}"
        }
    }

    private val ttmlBeginClockRegex = Regex("""(\bbegin\s*=\s*["'])([^"']+)(["'])""", RegexOption.IGNORE_CASE)
    private val ttmlEndClockRegex = Regex("""(\bend\s*=\s*["'])([^"']+)(["'])""", RegexOption.IGNORE_CASE)
    private val ttmlClockValueRegex = Regex("""^(?:(\d{1,2}):)?(\d{1,2}):(\d{2})(?:[.,](\d{1,3}))?$""")

    private fun parseTtmlClockMs(raw: String): Long? {
        val m = ttmlClockValueRegex.matchEntire(raw.trim()) ?: return null
        return toMillis(
            m.groupValues[1],
            m.groupValues[2],
            m.groupValues[3],
            m.groupValues[4].ifEmpty { "0" },
        )
    }

    /** Rewrites TTML `begin`/`end` clock attributes in place, preserving all other markup. */
    private fun rewriteTtmlTimestamps(body: String, offsetSec: Double, speedRatio: Double): String {
        fun rewriteAttr(input: String, regex: Regex): String = regex.replace(input) { m ->
            val ms = parseTtmlClockMs(m.groupValues[2])
            if (ms == null) {
                m.value
            } else {
                m.groupValues[1] + formatVttMs(shiftMs(ms, offsetSec, speedRatio)) + m.groupValues[3]
            }
        }
        return rewriteAttr(rewriteAttr(body, ttmlBeginClockRegex), ttmlEndClockRegex)
    }

    private val assTimeRegex = Regex("""^(\d+):(\d{2}):(\d{2})\.(\d{2})$""")

    private fun rewriteAssTimestamps(body: String, offsetSec: Double, speedRatio: Double): String =
        body.lineSequence().joinToString("\n") { line ->
            val trimmed = line.trimStart()
            if (!trimmed.startsWith("Dialogue:")) {
                line
            } else {
                val prefix = line.substring(0, line.indexOf("Dialogue:") + "Dialogue:".length)
                val parts = trimmed.substring("Dialogue:".length).split(",", limit = 4)
                val startMs = parts.getOrNull(1)?.trim()?.let { parseAssMs(it) }
                val endMs = parts.getOrNull(2)?.trim()?.let { parseAssMs(it) }
                if (parts.size < 3 || startMs == null || endMs == null) {
                    line
                } else {
                    val s1 = shiftMs(startMs, offsetSec, speedRatio)
                    val e1 = shiftMs(endMs, offsetSec, speedRatio)
                        .coerceAtLeast(minOf(s1 + 20L, MAX_TIMESTAMP_MS))
                    buildString {
                        append(prefix)
                        append(parts[0])
                        append(',')
                        append(formatAssMs(s1))
                        append(',')
                        append(formatAssMs(e1))
                        if (parts.size > 3) {
                            append(',')
                            append(parts[3])
                        }
                    }
                }
            }
        }

    private fun parseAssMs(text: String): Long? {
        val m = assTimeRegex.matchEntire(text) ?: return null
        // Saturate components like toMillis(): ASS hours are \d+ unbounded,
        // and h * 3_600_000 would overflow Long on adversarial timestamps.
        val h = (m.groupValues[1].toLongOrNull() ?: return null).coerceIn(0L, 10_000L)
        val min = (m.groupValues[2].toLongOrNull() ?: return null).coerceIn(0L, 10_000L)
        val s = (m.groupValues[3].toLongOrNull() ?: return null).coerceIn(0L, 100_000L)
        val cs = (m.groupValues[4].toLongOrNull() ?: return null).coerceIn(0L, 100L)
        return h * 3_600_000L + min * 60_000L + s * 1_000L + cs * 10L
    }

    private fun formatAssMs(ms: Long): String {
        val clamped = ms.coerceAtLeast(0L)
        val h = clamped / 3_600_000L
        val m = (clamped / 60_000L) % 60L
        val s = (clamped / 1_000L) % 60L
        val cs = (clamped % 1_000L) / 10L
        return String.format(Locale.US, "%d:%02d:%02d.%02d", h, m, s, cs)
    }

    private fun formatVttMs(ms: Long): String {
        val clamped = ms.coerceAtLeast(0L)
        val h = clamped / 3_600_000L
        val m = (clamped / 60_000L) % 60L
        val s = (clamped / 1_000L) % 60L
        val milli = clamped % 1_000L
        return String.format(Locale.US, "%02d:%02d:%02d.%03d", h, m, s, milli)
    }

    private fun formatSrtMs(ms: Long): String {
        val clamped = ms.coerceAtLeast(0L)
        val h = clamped / 3_600_000L
        val m = (clamped / 60_000L) % 60L
        val s = (clamped / 1_000L) % 60L
        val milli = clamped % 1_000L
        return String.format(Locale.US, "%02d:%02d:%02d,%03d", h, m, s, milli)
    }

    private data class AudioExtractionResult(
        val chunks: List<VadAudioChunk>,
        val errorReason: String? = null,
    )

    private data class StreamProbeInfo(
        val finalUrl: String,
        val contentLength: Long,
        val isHls: Boolean,
        val httpError: String? = null,
    )

    /**
     * Runs the full multi-chunk VAD extraction & alignment on Android for a stream URL or local URI,
     * paired with the text body of a subtitle track (SRT/VTT/ASS/TTML).
     */
    suspend fun autoSyncFromMedia(
        context: Context,
        mediaUrl: String,
        headers: Map<String, String>,
        subtitleText: String,
        durationHintMs: Long,
        audioHint: String? = null,
        isHlsHint: Boolean? = null,
        onProgress: (String) -> Unit = {},
    ): Result<VadSyncResult> = withContext(Dispatchers.IO) {
        runCatching {
            // HLS window materialization fetches playlist + several segments
            // per window; 12s was too tight for real CDNs (most syncs timed out
            // before four windows finished). 60s keeps it bounded while letting
            // a normal 4-window HLS analysis complete.
            withTimeout(if (isHlsHint == true) HLS_AUTO_SYNC_TIMEOUT_MS else AUTO_SYNC_TIMEOUT_MS) {
                val cues = parseSubtitleCues(subtitleText)
                if (cues.size < 6) {
                    error("Subtitle track has too few dialogue cues (${cues.size}) for VAD matching.")
                }

                onProgress("Probing audio stream headers…")
                val extracted = extractAudioChunksActivity(
                    context = context,
                    mediaUrl = mediaUrl,
                    headers = headers,
                    durationHintMs = durationHintMs,
                    audioHint = audioHint,
                    isHlsHint = isHlsHint,
                    onProgress = onProgress,
                )
                val chunks = extracted.chunks
                if (chunks.isEmpty()) {
                    error(
                        extracted.errorReason
                            ?: "Could not decode audio chunks from this stream host (use Sync by Ear).",
                    )
                }

                onProgress("Matching ${chunks.size} speech windows against ${cues.size} cues…")
                val sync = findBestAlignment(chunks, cues)
                // Don't apply noise-level estimates: below the engine's own weak threshold
                // (0.12) the "best" offset/FPS ratio is likely spurious and can shift subs
                // by minutes. Fail so the caller keeps the original track.
                if (sync.confidence < 0.12f) {
                    error("Weak speech correlation (${chunks.size} chunks, confidence ${sync.confidence}) — sync not applied. Use Sync by Ear.")
                }
                sync
            }
        }.recoverCatching { t ->
            if (t is kotlinx.coroutines.TimeoutCancellationException) {
                throw IllegalStateException(
                    "Subtitle sync timed out while reading this stream's audio. Try another source or Sync by Ear.",
                )
            }
            throw t
        }
    }

    private fun extractAudioChunksActivity(
        context: Context,
        mediaUrl: String,
        headers: Map<String, String>,
        durationHintMs: Long,
        audioHint: String? = null,
        isHlsHint: Boolean? = null,
        onProgress: (String) -> Unit,
    ): AudioExtractionResult {
        val isHttp = mediaUrl.startsWith("http://", ignoreCase = true) ||
            mediaUrl.startsWith("https://", ignoreCase = true)
        var effectiveUrl = mediaUrl
        var probedLength = -1L
        var hlsDetected = isHlsHint == true || isStrictHlsUrl(mediaUrl)

        if (isHttp) {
            val probe = probeStreamInfo(mediaUrl, headers)
            effectiveUrl = probe.finalUrl
            probedLength = probe.contentLength
            if (probe.isHls) hlsDetected = true
            if (hlsDetected) {
                return extractHlsAudioChunks(context, effectiveUrl, headers, durationHintMs, audioHint, onProgress)
            }
            if (probe.httpError != null && probedLength <= 0L) {
                return AudioExtractionResult(emptyList(), "${probe.httpError} (use Sync by Ear).")
            }
        } else if (hlsDetected) {
            return extractHlsAudioChunks(context, effectiveUrl, headers, durationHintMs, audioHint, onProgress)
        }

        val extractor = MediaExtractor()
        var rangeSource: HttpRangeMediaDataSource? = null
        try {
            if (isHttp) {
                if (probedLength > 0L) {
                    rangeSource = HttpRangeMediaDataSource(effectiveUrl, headers, probedLength)
                    extractor.setDataSource(rangeSource)
                } else {
                    val safeHeaders = headers.filter { (k, v) -> Http.isValidHeader(k, v) }
                    extractor.setDataSource(context, Uri.parse(effectiveUrl), safeHeaders)
                }
            } else if (effectiveUrl.startsWith("content://", ignoreCase = true) || effectiveUrl.startsWith("file://", ignoreCase = true)) {
                extractor.setDataSource(context, Uri.parse(effectiveUrl), null)
            } else {
                extractor.setDataSource(effectiveUrl)
            }

            val audioIndices = mutableListOf<Int>()
            val audioFormats = mutableListOf<MediaFormat>()
            val audioLanguages = mutableListOf<String?>()
            val audioMimes = mutableListOf<String>()
            for (i in 0 until extractor.trackCount) {
                val fmt = extractor.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("audio/")) {
                    audioIndices += i
                    audioFormats += fmt
                    audioLanguages += fmt.getString(MediaFormat.KEY_LANGUAGE)
                    audioMimes += mime
                }
            }
            if (audioIndices.isEmpty()) {
                return AudioExtractionResult(emptyList(), "No decodable audio track found in stream (use Sync by Ear).")
            }

            val candidateOrder = orderedAudioTrackIndices(audioLanguages, audioMimes, audioHint)
            var activeTrackIndex = -1
            var activeFormat: MediaFormat? = null
            var activeCodec: MediaCodec? = null
            val failedMimes = mutableListOf<String>()

            for (pos in candidateOrder) {
                val fmt = audioFormats[pos]
                val mime = audioMimes[pos]
                var candidateCodec: MediaCodec? = null
                try {
                    candidateCodec = MediaCodec.createDecoderByType(mime)
                    candidateCodec.configure(fmt, null, null, 0)
                    candidateCodec.start()
                    activeTrackIndex = audioIndices[pos]
                    activeFormat = fmt
                    activeCodec = candidateCodec
                    break
                } catch (_: Throwable) {
                    failedMimes += mime
                    runCatching { candidateCodec?.release() }
                }
            }

            val codec = activeCodec
            val audioFormat = activeFormat
            if (codec == null || audioFormat == null || activeTrackIndex < 0) {
                val mimeNote = failedMimes.distinct().joinToString(", ").ifBlank { "unknown" }
                return AudioExtractionResult(
                    emptyList(),
                    "Audio codec ($mimeNote) unsupported by MediaCodec on this device (use Sync by Ear).",
                )
            }

            extractor.selectTrack(activeTrackIndex)

            val hasDeclaredDuration = audioFormat.containsKey(MediaFormat.KEY_DURATION) &&
                audioFormat.getLong(MediaFormat.KEY_DURATION) > 0L
            val formatDurationMs = if (hasDeclaredDuration) {
                audioFormat.getLong(MediaFormat.KEY_DURATION) / 1000L
            } else {
                durationHintMs
            }.coerceAtLeast(300_000L)

            val targets = chunkTargets(formatDurationMs)
            if (targets.isEmpty()) {
                runCatching { codec.stop() }
                runCatching { codec.release() }
                return AudioExtractionResult(emptyList(), "Stream duration too short for VAD sampling.")
            }

            val sampleRate = if (audioFormat.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                audioFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE).coerceIn(8_000, 192_000)
            } else 44100
            val channels = if (audioFormat.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                audioFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceIn(1, 8)
            } else 2

            val chunks = mutableListOf<VadAudioChunk>()
            val sileroEngine = sharedSileroEngine(context)
            try {
                var outSampleRate = sampleRate
                var outChannels = channels

                fun sampleTargets(targetList: List<Long>) {
                    targetList.forEachIndexed { idx, chunkStartMs ->
                        onProgress("Decoding VAD sample ${idx + 1}/${targetList.size}…")
                        runCatching {
                            codec.flush()
                            extractor.seekTo(chunkStartMs * 1000L, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                            val decoded = decodeChunkBins(
                                extractor = extractor,
                                codec = codec,
                                targetStartMs = chunkStartMs,
                                durationMs = CHUNK_DURATION_MS,
                                initialSampleRate = outSampleRate,
                                initialChannels = outChannels,
                                onFormatChanged = { sr, ch ->
                                    outSampleRate = sr
                                    outChannels = ch
                                },
                                sileroEngine = sileroEngine,
                                stopRelativeToFirstSample = false,
                            )
                            if (decoded != null) chunks += decoded
                        }
                    }
                }

                sampleTargets(targets)
                // If duration came from a guessed hint (not the container) and initial
                // targets overshot EOF or hit silence, probe early in-bounds windows.
                if (chunks.isEmpty() && !hasDeclaredDuration) {
                    sampleTargets(listOf(45_000L, 120_000L, 240_000L))
                }
            } finally {
                runCatching { codec.stop() }
                runCatching { codec.release() }
            }
            return if (chunks.isNotEmpty()) {
                AudioExtractionResult(chunks)
            } else {
                AudioExtractionResult(
                    emptyList(),
                    "No speech/PCM frames decoded from audio stream (use Sync by Ear).",
                )
            }
        } catch (t: Throwable) {
            val detail = t.message?.takeIf { it.isNotBlank() }?.take(100)
            return AudioExtractionResult(
                emptyList(),
                if (detail != null) "Audio extraction failed: $detail (use Sync by Ear)." else null,
            )
        } finally {
            runCatching { extractor.release() }
            runCatching { rangeSource?.close() }
        }
    }

    private fun isStrictHlsUrl(url: String): Boolean {
        val path = url.substringBefore('?').substringBefore('#').lowercase(Locale.US)
        return path.endsWith(".m3u8") || path.contains(".m3u8") || path.contains("/hls/")
    }

    /**
     * HLS variant of [extractAudioChunksActivity]: resolves the media
     * playlist (following master -> audio rendition or muxed variant), then
     * for each VAD window writes init + covering segments (AES-128 decrypted)
     * to a temp file and decodes it with a fresh extractor/codec.
     */
    private fun extractHlsAudioChunks(
        context: Context,
        playlistUrl: String,
        headers: Map<String, String>,
        durationHintMs: Long,
        audioHint: String?,
        onProgress: (String) -> Unit,
    ): AudioExtractionResult {
        fun fetchBytes(url: String, cap: Long = 8L * 1024 * 1024): Pair<ByteArray?, String?> {
            val req = Request.Builder().url(url).apply {
                applyStreamHeaders(this, headers)
            }.build()
            return try {
                Http.playerClient.newCall(req).execute().use { res ->
                    if (res.code !in 200..299) return@use null to "HTTP ${res.code}"
                    val source = res.body?.source() ?: return@use null to "empty response"
                    val sink = okio.Buffer()
                    var remaining = cap
                    while (remaining > 0L) {
                        val n = source.read(sink, minOf(8192L, remaining))
                        if (n == -1L) break
                        remaining -= n
                    }
                    sink.readByteArray() to null
                }
            } catch (t: Throwable) {
                null to (t.message ?: "network error")
            }
        }

        val (rootBytes, rootErr) = fetchBytes(playlistUrl)
        if (rootBytes == null) {
            return AudioExtractionResult(emptyList(), "HLS playlist fetch failed (${rootErr ?: "network error"}). Use Sync by Ear.")
        }
        var playlistText = rootBytes.toString(Charsets.UTF_8)
        if (!HlsAudioWindow.looksLikePlaylist(playlistText)) {
            return AudioExtractionResult(emptyList(), "Stream host returned non-HLS payload instead of M3U8 playlist.")
        }
        var playlist = HlsAudioWindow.parse(playlistText, playlistUrl)
        var hops = 0
        while (playlist.isMaster && hops < 2) {
            hops++
            val nextUri = playlist.preferredMediaPlaylistUri
                ?: return AudioExtractionResult(emptyList(), "HLS master playlist has no playable stream variants.")
            val (nextBytes, nextErr) = fetchBytes(nextUri)
            if (nextBytes == null) {
                return AudioExtractionResult(emptyList(), "HLS variant fetch failed (${nextErr ?: "error"}). Use Sync by Ear.")
            }
            playlistText = nextBytes.toString(Charsets.UTF_8)
            playlist = HlsAudioWindow.parse(playlistText, nextUri)
        }
        if (playlist.segments.isEmpty()) {
            return AudioExtractionResult(emptyList(), "HLS playlist contained no decodable segments (DRM/unsupported).")
        }

        val approxDurationMs = playlist.segments.sumOf { it.durationMs }.takeIf { it > 0L }
            ?: durationHintMs
        val targets = chunkTargets(approxDurationMs.coerceAtLeast(300_000L))
        if (targets.isEmpty()) return AudioExtractionResult(emptyList(), "HLS stream too short for VAD sampling.")

        val keyCache = HashMap<String, ByteArray?>()
        val chunks = mutableListOf<VadAudioChunk>()
        val sileroEngine = sharedSileroEngine(context)
        val unsupportedKeyMethods = mutableSetOf<String>()
        val failedMimes = mutableSetOf<String>()

        targets.forEachIndexed { idx, chunkStartMs ->
            onProgress("Decoding VAD sample ${idx + 1}/${targets.size}…")
            val segIndices = HlsAudioWindow.windowIndices(playlist.segments, chunkStartMs, CHUNK_DURATION_MS)
            if (segIndices.isEmpty()) return@forEachIndexed
            val first = playlist.segments[segIndices.first()]
            val ext = if (first.mapUri != null) "mp4" else "ts"
            val tmpFile = File(context.cacheDir, "hls_vad_${System.nanoTime()}_$idx.$ext")
            try {
                val out = ByteArrayOutputStream()
                first.mapUri?.let { mapUri ->
                    val initBytes = fetchBytes(mapUri).first
                    if (initBytes == null) return@forEachIndexed
                    out.write(initBytes)
                }
                for (i in segIndices) {
                    if (out.size() > HlsAudioWindow.MAX_WINDOW_BYTES) break
                    val seg = playlist.segments[i]
                    val raw = fetchBytes(seg.uri).first ?: continue
                    val data = when {
                        seg.key == null -> raw
                        seg.key.method.equals("AES-128", true) -> {
                            val key = keyCache[seg.key.uri] ?: fetchBytes(seg.key.uri, cap = 1024).first.also { fetched ->
                                if (fetched != null) keyCache[seg.key.uri] = fetched
                            }
                            if (key == null) null
                            else HlsAudioWindow.decryptAes128(raw, key, seg.key.ivHex, seg.sequence)
                        }
                        else -> {
                            unsupportedKeyMethods += seg.key.method
                            null
                        }
                    } ?: continue
                    out.write(data)
                }
                val bytes = out.toByteArray()
                if (bytes.isEmpty()) return@forEachIndexed
                tmpFile.writeBytes(bytes)

                val extractor = MediaExtractor()
                var codec: MediaCodec? = null
                try {
                    extractor.setDataSource(tmpFile.absolutePath)
                    val trackIndices = mutableListOf<Int>()
                    val formats = mutableListOf<MediaFormat>()
                    val langs = mutableListOf<String?>()
                    val mimes = mutableListOf<String>()
                    for (t in 0 until extractor.trackCount) {
                        val fmt = extractor.getTrackFormat(t)
                        val mime = fmt.getString(MediaFormat.KEY_MIME).orEmpty()
                        if (mime.startsWith("audio/")) {
                            trackIndices += t
                            formats += fmt
                            langs += fmt.getString(MediaFormat.KEY_LANGUAGE)
                            mimes += mime
                        }
                    }
                    if (trackIndices.isEmpty()) return@forEachIndexed
                    val order = orderedAudioTrackIndices(langs, mimes, audioHint)
                    var selectedFormat: MediaFormat? = null
                    var selectedTrack = -1
                    for (pos in order) {
                        val fmt = formats[pos]
                        val mime = mimes[pos]
                        val c = runCatching {
                            MediaCodec.createDecoderByType(mime).apply {
                                configure(fmt, null, null, 0)
                                start()
                            }
                        }.getOrNull()
                        if (c != null) {
                            codec = c
                            selectedFormat = fmt
                            selectedTrack = trackIndices[pos]
                            break
                        } else {
                            failedMimes += mime
                        }
                    }
                    val activeCodec = codec ?: return@forEachIndexed
                    val audioFormat = selectedFormat ?: return@forEachIndexed
                    extractor.selectTrack(selectedTrack)
                    val sr = if (audioFormat.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                        audioFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE).coerceIn(8_000, 192_000)
                    } else 44100
                    val ch = if (audioFormat.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                        audioFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceIn(1, 8)
                    } else 2
                    val decoded = decodeChunkBins(
                        extractor = extractor,
                        codec = activeCodec,
                        targetStartMs = first.startMs,
                        durationMs = CHUNK_DURATION_MS,
                        initialSampleRate = sr,
                        initialChannels = ch,
                        onFormatChanged = { _, _ -> },
                        sileroEngine = sileroEngine,
                        stopRelativeToFirstSample = true,
                    )
                    if (decoded != null) {
                        // Many HLS packagers reset segment PTS to 0 instead of stream time;
                        // restore timeline position from the playlist segment startMs.
                        val normalized = if (first.startMs > 0L && decoded.startMs + 5_000L < first.startMs) {
                            decoded.copy(startMs = first.startMs)
                        } else {
                            decoded
                        }
                        chunks += normalized
                    }
                } finally {
                    runCatching { codec?.stop() }
                    runCatching { codec?.release() }
                    runCatching { extractor.release() }
                }
            } catch (_: Throwable) {
                // Keep trying remaining chunks.
            } finally {
                runCatching { tmpFile.delete() }
            }
        }
        return if (chunks.isNotEmpty()) {
            AudioExtractionResult(chunks)
        } else {
            val reason = when {
                unsupportedKeyMethods.isNotEmpty() ->
                    "HLS uses encrypted segments (${unsupportedKeyMethods.joinToString()}) unsupported for offline VAD."
                failedMimes.isNotEmpty() ->
                    "HLS audio codec (${failedMimes.joinToString()}) unsupported by MediaCodec (use Sync by Ear)."
                else ->
                    "Could not extract speech frames from HLS audio segments (use Sync by Ear)."
            }
            AudioExtractionResult(emptyList(), reason)
        }
    }

    private fun decodeChunkBins(
        extractor: MediaExtractor,
        codec: MediaCodec,
        targetStartMs: Long,
        durationMs: Long,
        initialSampleRate: Int,
        initialChannels: Int,
        onFormatChanged: (Int, Int) -> Unit,
        sileroEngine: SileroVadEngine? = null,
        stopRelativeToFirstSample: Boolean = false,
    ): VadAudioChunk? {
        var sr = initialSampleRate.coerceIn(8_000, 192_000)
        var ch = initialChannels.coerceIn(1, 8)
        var pcmEncoding = AudioFormat.ENCODING_PCM_16BIT
        val numBins = (durationMs / BIN_MS).toInt().coerceAtLeast(20)
        val binEnergies = DoubleArray(numBins)
        val binSpeechRatios = DoubleArray(numBins)
        val binCounts = IntArray(numBins)

        // Lightweight biquad bandpass 300-3400Hz coefficients updated per sample rate
        var b0 = 0.0; var b1 = 0.0; var b2 = 0.0; var a1 = 0.0; var a2 = 0.0
        fun updateFilter(rate: Int) {
            val f0 = 1200.0
            val q = 0.75
            val w0 = 2.0 * PI * f0 / rate.toDouble().coerceAtLeast(8000.0)
            val alpha = sin(w0) / (2.0 * q)
            val cosW0 = cos(w0)
            val a0 = 1.0 + alpha
            b0 = (alpha) / a0
            b1 = 0.0
            b2 = (-alpha) / a0
            a1 = (-2.0 * cosW0) / a0
            a2 = (1.0 - alpha) / a0
        }
        updateFilter(sr)
        var x1 = 0.0; var x2 = 0.0; var y1 = 0.0; var y2 = 0.0

        var pcmCapture: FloatArray? = FloatArray(16_384)
        var pcmCount = 0
        var pcmRate = -1
        var pcmValid = true
        fun appendMono(mono: Float) {
            val buf = pcmCapture ?: return
            if (pcmRate < 0) {
                pcmRate = sr
            } else if (pcmRate != sr) {
                pcmValid = false
                pcmCapture = null
                return
            }
            val maxSamples = (((durationMs + 4_000L) * sr.coerceAtLeast(1)) / 1000L)
                .coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
            if (pcmCount >= maxSamples) {
                pcmValid = false
                pcmCapture = null
                return
            }
            if (pcmCount >= buf.size) {
                val grown = buf.copyOf(min(buf.size * 2, maxSamples.coerceAtLeast(1)))
                pcmCapture = grown
                grown[pcmCount++] = mono
            } else {
                buf[pcmCount++] = mono
            }
        }

        val info = MediaCodec.BufferInfo()
        var firstInputPtsMs = -1L
        var inputDone = false
        var actualStartMs = -1L
        var loops = 0
        val decodeDeadlineNanos = System.nanoTime() + CHUNK_DECODE_TIMEOUT_MS * 1_000_000L

        while (loops++ < 12_000) {
            if (System.nanoTime() >= decodeDeadlineNanos) break
            if (!inputDone) {
                val inIdx = codec.dequeueInputBuffer(1_000L)
                if (inIdx >= 0) {
                    val buf = codec.getInputBuffer(inIdx)
                    val read = if (buf != null) extractor.readSampleData(buf, 0) else -1
                    val ptsUs = extractor.sampleTime
                    val ptsMsPacket = ptsUs / 1000L
                    if (read >= 0 && ptsUs >= 0L && firstInputPtsMs < 0L) {
                        firstInputPtsMs = ptsMsPacket
                    }
                    val cutoffMs = when {
                        firstInputPtsMs < 0L -> Long.MAX_VALUE
                        stopRelativeToFirstSample -> firstInputPtsMs + durationMs + 1_500L
                        else -> max(targetStartMs, firstInputPtsMs) + durationMs + 1_500L
                    }
                    if (read < 0 || ptsUs < 0L || ptsMsPacket > cutoffMs) {
                        codec.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        inputDone = true
                    } else {
                        codec.queueInputBuffer(inIdx, 0, read, ptsUs, 0)
                        extractor.advance()
                    }
                }
            }

            val outIdx = codec.dequeueOutputBuffer(info, 1_000L)
            if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                val outFmt = codec.outputFormat
                if (outFmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                    sr = outFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE).coerceIn(8_000, 192_000)
                }
                if (outFmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                    ch = outFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceIn(1, 8)
                }
                if (outFmt.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
                    pcmEncoding = outFmt.getInteger(MediaFormat.KEY_PCM_ENCODING)
                }
                onFormatChanged(sr, ch)
                updateFilter(sr)
            } else if (outIdx >= 0) {
                val outBuf = codec.getOutputBuffer(outIdx)
                if (outBuf != null && info.size > 0) {
                    val ptsMs = info.presentationTimeUs / 1000L
                    if (actualStartMs < 0L) actualStartMs = ptsMs
                    outBuf.position(info.offset)
                    outBuf.limit(info.offset + info.size)
                    val leBuf = outBuf.order(ByteOrder.LITTLE_ENDIAN)
                    val isFloat = pcmEncoding == AudioFormat.ENCODING_PCM_FLOAT
                    val fBuf = if (isFloat) leBuf.asFloatBuffer() else null
                    val sBuf = if (!isFloat) leBuf.asShortBuffer() else null
                    val totalSamples = fBuf?.remaining() ?: sBuf?.remaining() ?: 0
                    val frames = totalSamples / ch
                    val samplesPerBin = max(1, (sr * BIN_MS / 1000L).toInt())

                    var pos = 0
                    while (pos < frames) {
                        val binTimeMs = ptsMs + (pos * 1000L) / sr
                        val binIdx = ((binTimeMs - actualStartMs) / BIN_MS).toInt()
                        val block = min(samplesPerBin, frames - pos)
                        if (binIdx in 0 until numBins) {
                            var fullSq = 0.0
                            var bpSq = 0.0
                            var zcr = 0
                            var prevSign = 0
                            for (k in 0 until block) {
                                var mono = 0.0
                                val base = (pos + k) * ch
                                if (fBuf != null) {
                                    for (c in 0 until ch) mono += fBuf.get(base + c).toDouble()
                                } else if (sBuf != null) {
                                    for (c in 0 until ch) mono += sBuf.get(base + c) / 32768.0
                                }
                                mono /= ch
                                if (!mono.isFinite()) mono = 0.0
                                if (pcmValid) appendMono(mono.toFloat().coerceIn(-1f, 1f))
                                val bp = b0 * mono + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2
                                x2 = x1; x1 = mono; y2 = y1; y1 = bp
                                fullSq += mono * mono
                                bpSq += bp * bp
                                val sign = if (mono >= 0.0) 1 else -1
                                if (prevSign != 0 && sign != prevSign) zcr++
                                prevSign = sign
                            }
                            val rms = sqrt(fullSq / block)
                            val bpRms = sqrt(bpSq / block)
                            val zcrRate = zcr.toDouble() / block
                            val speechWeight = if (rms > 1e-4) {
                                val bandRatio = (bpRms / rms).coerceIn(0.0, 1.5)
                                val zcrOk = if (zcrRate in 0.015..0.32) 1.0 else 0.45
                                rms * bandRatio * zcrOk
                            } else 0.0
                            binEnergies[binIdx] += rms
                            binSpeechRatios[binIdx] += speechWeight
                            binCounts[binIdx]++
                        }
                        pos += block
                    }
                }
                codec.releaseOutputBuffer(outIdx, false)
                if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break
            }
        }

        if (actualStartMs < 0L || binCounts.count { it > 0 } < 15) return null
        val scores = DoubleArray(numBins) { i ->
            if (binCounts[i] > 0) binSpeechRatios[i] / binCounts[i] else 0.0
        }
        val positive = scores.filter { it > 0.0 }.sorted()
        if (positive.isEmpty()) return null
        val floor = positive[(positive.size * 0.25).toInt().coerceIn(0, positive.lastIndex)].coerceAtLeast(1e-5)
        val ceil = positive[(positive.size * 0.85).toInt().coerceIn(0, positive.lastIndex)].coerceAtLeast(floor * 2.5)
        val bins = FloatArray(numBins) { i ->
            val snr = ln(1.0 + (scores[i] / floor)) / ln(1.0 + (ceil / floor))
            if (scores[i] > floor * 1.45) snr.toFloat().coerceIn(0f, 1f) else 0f
        }

        // Optional ML upgrade: Silero probabilities max-pooled to the same 100ms
        // bins. EVERY failure mode (no engine, abandoned capture, resample or
        // inference failure, empty output) leaves the DSP [bins] untouched.
        val sileroBins = sileroEngine?.let { engine ->
            runCatching {
                val nativePcm = if (pcmValid && pcmRate > 0 && pcmCount >= 1600 * 15) {
                    pcmCapture?.copyOf(pcmCount)
                } else {
                    null
                }
                val pcm16k = nativePcm?.let { resampleLinearTo16k(it, pcmRate) }
                if (pcm16k == null || pcm16k.size < 1600 * 15) {
                    null
                } else {
                    val probabilities = engine.processClip(pcm16k)
                    if (probabilities == null || probabilities.isEmpty()) null else maxPoolSileroProbs(probabilities, numBins)
                }
            }.getOrNull()
        }
        return VadAudioChunk(startMs = actualStartMs, binDurationMs = BIN_MS, bins = sileroBins ?: bins)
    }

    /** Linear-interpolation resample of mono PCM to 16kHz for Silero; null on bad input. */
    private fun resampleLinearTo16k(samples: FloatArray, inRate: Int): FloatArray? {
        if (samples.isEmpty() || inRate <= 0) return null
        if (inRate == 16_000) return samples.copyOf()
        val outCount = ((samples.size.toLong() * 16_000L) / inRate.toLong()).toInt().coerceAtLeast(1)
        val out = FloatArray(outCount)
        val step = inRate / 16_000.0
        for (i in 0 until outCount) {
            val pos = i * step
            val idx = pos.toInt()
            val frac = (pos - idx).toFloat()
            val a = samples[idx]
            val b = if (idx + 1 < samples.size) samples[idx + 1] else a
            out[i] = a + (b - a) * frac
        }
        return out
    }

    /**
     * Max-pools Silero's per-512-sample probabilities into 100ms bins: each window
     * contributes to every 1600-sample bin it overlaps, keeping the maximum.
     * Non-finite probabilities are ignored; null if no window was usable.
     */
    private fun maxPoolSileroProbs(probabilities: FloatArray, numBins: Int): FloatArray? {
        if (probabilities.isEmpty() || numBins <= 0) return null
        val out = FloatArray(numBins)
        var anyUsable = false
        for (w in probabilities.indices) {
            val p = probabilities[w]
            if (!p.isFinite()) continue
            val clamped = p.coerceIn(0f, 1f)
            val startSample = w * 512L
            val firstBin = (startSample / 1600L).toInt()
            val lastBin = ((startSample + 512L - 1L) / 1600L).toInt()
            for (b in firstBin..lastBin) {
                if (b in 0 until numBins && clamped > out[b]) out[b] = clamped
            }
            anyUsable = true
        }
        return if (anyUsable) out else null
    }

    private fun applyStreamHeaders(
        builder: Request.Builder,
        headers: Map<String, String>,
        rangeHeader: String? = null,
    ) {
        val customUa = headers.entries
            .firstOrNull { it.key.equals("User-Agent", ignoreCase = true) && Http.isValidHeader(it.key, it.value) }
            ?.value
        builder.header("User-Agent", customUa ?: Http.UA)
        headers.forEach { (k, v) ->
            if (!k.equals("User-Agent", ignoreCase = true) &&
                !k.equals("Range", ignoreCase = true) &&
                Http.isValidHeader(k, v)
            ) {
                builder.header(k, v)
            }
        }
        if (rangeHeader != null) builder.header("Range", rangeHeader)
    }

    private fun probeStreamInfo(url: String, headers: Map<String, String>): StreamProbeInfo {
        val req = Request.Builder()
            .url(url)
            .apply { applyStreamHeaders(this, headers, rangeHeader = "bytes=0-1023") }
            .get()
            .build()
        return try {
            Http.playerClient.newCall(req).execute().use { res ->
                val finalUrl = res.request.url.toString()
                val contentType = res.header("Content-Type").orEmpty().lowercase(Locale.US)
                val isMpegUrlType = contentType.contains("mpegurl") || contentType.contains("m3u")
                val prefixBytes = runCatching {
                    val src = res.body?.source() ?: return@runCatching ByteArray(0)
                    val buf = okio.Buffer()
                    src.read(buf, 512L)
                    buf.readByteArray()
                }.getOrDefault(ByteArray(0))
                val prefixText = String(prefixBytes, Charsets.UTF_8)
                val isPlaylistBody = HlsAudioWindow.looksLikePlaylist(prefixText)
                val totalLen = probeTotalLength(
                    res.code,
                    res.header("Content-Range"),
                    res.header("Content-Length"),
                ) ?: -1L
                val httpErr = if (res.code !in 200..299) "Stream probe HTTP ${res.code}" else null
                StreamProbeInfo(
                    finalUrl = finalUrl,
                    contentLength = totalLen,
                    isHls = isMpegUrlType || isPlaylistBody || isStrictHlsUrl(finalUrl),
                    httpError = httpErr,
                )
            }
        } catch (t: Throwable) {
            StreamProbeInfo(
                finalUrl = url,
                contentLength = -1L,
                isHls = isStrictHlsUrl(url),
                httpError = t.message?.takeIf { it.isNotBlank() }?.let { "Stream probe failed: $it" },
            )
        }
    }

    /**
     * Bounded LRU HTTP Range DataSource so MediaExtractor reads only MKV/MP4 header metadata and
     * 6-8 targeted audio seek windows without streaming the entire file.
     */
    private class HttpRangeMediaDataSource(
        private val url: String,
        private val headers: Map<String, String>,
        private val totalSize: Long,
    ) : MediaDataSource() {

        private val blockSize = 256 * 1024 // 256 KiB per block
        private val cache = object : LinkedHashMap<Long, ByteArray>(24, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, ByteArray>): Boolean = size > 18
        }

        override fun getSize(): Long = totalSize

        @Synchronized
        override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
            if (position >= totalSize || size <= 0) return -1
            val toRead = min(size.toLong(), totalSize - position).toInt()
            var copied = 0
            while (copied < toRead) {
                val curPos = position + copied
                val blockIdx = curPos / blockSize
                val inBlockOffset = (curPos % blockSize).toInt()
                val block = fetchBlock(blockIdx) ?: return if (copied > 0) copied else -1
                if (inBlockOffset >= block.size) break
                val take = min(toRead - copied, block.size - inBlockOffset)
                System.arraycopy(block, inBlockOffset, buffer, offset + copied, take)
                copied += take
            }
            return if (copied == 0) -1 else copied
        }

        private fun fetchBlock(blockIdx: Long): ByteArray? {
            cache[blockIdx]?.let { return it }
            val start = blockIdx * blockSize
            val end = min(totalSize - 1, start + blockSize - 1)
            val req = Request.Builder()
                .url(url)
                .apply { applyStreamHeaders(this, headers, rangeHeader = "bytes=$start-$end") }
                .get()
                .build()
            val bytes = runCatching {
                Http.playerClient.newCall(req).execute().use { res ->
                    if (res.code != 206) {
                        null
                    } else {
                        val expected = (end - start + 1).toInt()
                        val bodyBytes = res.body?.byteStream()?.use { input ->
                            val out = ByteArrayOutputStream(expected)
                            val tmp = ByteArray(8192)
                            var total = 0
                            while (total < expected) {
                                val read = input.read(tmp)
                                if (read <= 0) break
                                val take = minOf(read, expected - total)
                                out.write(tmp, 0, take)
                                total += take
                                if (read > take) break
                            }
                            if (total == expected) out.toByteArray() else null
                        }
                        val contentRange = res.header("Content-Range")
                        if (bodyBytes != null &&
                            (contentRange == null || contentRange.startsWith("bytes $start-", ignoreCase = true))
                        ) {
                            bodyBytes
                        } else {
                            null
                        }
                    }
                }
            }.getOrNull() ?: return null
            cache[blockIdx] = bytes
            return bytes
        }

        override fun close() {
            synchronized(this) { cache.clear() }
        }
    }
}
