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
    internal const val MAX_SUBTITLE_CUES = 20_000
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
    internal const val CHUNK_DECODE_TIMEOUT_MS = 20_000L


    // One process-wide Silero engine/session reused across syncs instead of
    // creating (asset read + native session) and closing it on every sync.
    // processClip() makes reset+inference atomic, so sharing is safe.
    /**
     * Parses SRT, WebVTT, or ASS cue intervals into sorted milliseconds intervals.
     */
    fun parseSubtitleCues(rawText: String): List<SubtitleCueInterval> =
        AutoSubSyncParsers.parseSubtitleCues(rawText)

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
            if (!clean.startsWith("file://", ignoreCase = true)) {
                return@withContext null to "unsupported local subtitle path"
            }
            val path = clean.removePrefix("file://")
            val ext = path.substringAfterLast('.', "").lowercase(Locale.US)
            if (ext !in setOf("srt", "vtt", "ass", "ssa", "sub", "ttml")) {
                return@withContext null to "unsupported local subtitle type"
            }
            val text = runCatching { File(path).readText() }.getOrNull()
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
    internal fun extractSubtitleText(bytes: ByteArray, charset: Charset? = null): String =
        AutoSubSyncParsers.extractSubtitleText(bytes, charset)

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
    internal fun pickAudioTrackIndex(languages: List<String?>, hint: String?): Int =
        AutoSubSyncAudioExtraction.pickAudioTrackIndex(languages, hint)

    internal fun orderedAudioTrackIndices(
        languages: List<String?>,
        mimes: List<String>,
        hint: String?,
    ): List<Int> = AutoSubSyncAudioExtraction.orderedAudioTrackIndices(languages, mimes, hint)

    internal fun probeTotalLength(code: Int, contentRange: String?, contentLength: String?): Long? =
        AutoSubSyncAudioExtraction.probeTotalLength(code, contentRange, contentLength)

    /** File extension matching the subtitle format actually present in [body]. */
    fun subtitleFileExtension(body: String): String = AutoSubSyncParsers.subtitleFileExtension(body)

    fun isAssSubtitle(body: String): Boolean = AutoSubSyncParsers.isAssSubtitle(body)

    fun isVttSubtitle(body: String): Boolean = AutoSubSyncParsers.isVttSubtitle(body)

    fun isTtmlSubtitle(body: String): Boolean = AutoSubSyncParsers.isTtmlSubtitle(body)

    /**
     * Rewrites cue timestamps when an FPS drift speed ratio (!= 1.0) or fixed
     * offset is needed universally across both ExoPlayer and libmpv. Format
     * aware: SRT/VTT timing lines keep their own syntax, and ASS Dialogue
     * start/end fields are rewritten in place (the SRT regex previously
     * corrupted ASS lines into `start --> end` text and broke VTT separators).
     */
    fun rewriteSrtWithTransform(rawSrt: String, offsetSec: Double, speedRatio: Double): String =
        AutoSubSyncParsers.rewriteSrtWithTransform(rawSrt, offsetSec, speedRatio)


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
                val extracted = AutoSubSyncAudioExtraction.extractAudioChunksActivity(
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

    /**
     * HLS variant of [extractAudioChunksActivity]: resolves the media
     * playlist (following master -> audio rendition or muxed variant), then
     * for each VAD window writes init + covering segments (AES-128 decrypted)
     * to a temp file and decodes it with a fresh extractor/codec.
     */
}
