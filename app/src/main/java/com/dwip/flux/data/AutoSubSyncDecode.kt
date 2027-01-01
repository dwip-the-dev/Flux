package com.dwip.flux.data

import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToLong
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Decode helpers extracted from [AutoSubSyncEngine].
 */
internal object AutoSubSyncDecode {

    private const val BIN_MS = 100L

    fun decodeChunkBins(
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
        val decodeDeadlineNanos = System.nanoTime() + AutoSubSyncEngine.CHUNK_DECODE_TIMEOUT_MS * 1_000_000L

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

    fun resampleLinearTo16k(samples: FloatArray, inRate: Int): FloatArray? {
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

    fun maxPoolSileroProbs(probabilities: FloatArray, numBins: Int): FloatArray? {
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
                if (b in 0 until numBins && clamped > out[b]) {
                    out[b] = clamped
                    if (clamped > 0f) anyUsable = true
                }
            }
        }
        return if (anyUsable) out else null
    }
}