@file:Suppress("DEPRECATION")

package com.dwip.flux.data

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import com.dwip.flux.ui.LanCastPolicy
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.util.Arrays
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/**
 * Phone-side transcode/remux worker for Play-on-PC streams a PC browser
 * cannot decode directly (MKV, HEVC/10-bit, AVI…).
 *
 * Strategy per source video codec:
 *  - **H.264 source → remux**: samples are stream-copied (AVCC→Annex-B for
 *    video, ADTS framing for AAC) into MPEG-TS segments. Lossless and fast;
 *    most MKV catalogue files take this path.
 *  - **Anything else → transcode**: MediaCodec byte-buffer decode → H.264
 *    encode at source resolution (bitrate scaled by height, 6s keyframes),
 *    AAC/MP3 audio copied on a side extractor when possible.
 *
 * Output is 6-second MPEG-TS segment files in [segmentDir]; the LAN server
 * lists finished segments in a generated HLS media playlist (hls.js
 * transmuxes TS in the browser). Runs on daemon threads; [stop] releases
 * extractors/codecs from any thread (reads then fail and unwind quietly).
 */
class LanCastTranscoder(
    private val stream: LanStream,
    val segmentDir: File,
) {
    private val running = AtomicBoolean(false)

    @Volatile
    var failure: String? = null
        private set

    /** Non-fatal audio limitation (e.g. a codec this device cannot decode); shown on the PC page. */
    @Volatile
    var audioNote: String? = null
        private set

    @Volatile
    private var workerStartWallMs: Long = 0L

    @Volatile
    private var lastSeenVideoPts: Long = -1L

    @Volatile
    private var lastAdvanceWallMs: Long = 0L

    @Volatile
    private var writer: TsSegmentWriter? = null

    @Volatile
    private var videoDone = false

    @Volatile
    private var extractor: MediaExtractor? = null

    @Volatile
    private var audioExtractor: MediaExtractor? = null

    @Volatile
    private var subtitleExtractor: MediaExtractor? = null

    @Volatile
    private var decoder: MediaCodec? = null

    @Volatile
    private var encoder: MediaCodec? = null

    private var thread: Thread? = null
    private var watchdogThread: Thread? = null

    @Volatile
    private var audioThread: Thread? = null

    @Volatile
    private var subtitleThread: Thread? = null

    fun start() {
        if (!running.compareAndSet(false, true)) return
        workerStartWallMs = System.currentTimeMillis()
        lastSeenVideoPts = -1L
        lastAdvanceWallMs = workerStartWallMs
        segmentDir.mkdirs()
        thread = thread(name = "FluxLanTranscode", isDaemon = true) { runWorker() }
        // Independent watchdog: extractor reads can block indefinitely inside
        // setDataSource/readSampleData, so the stall check must not depend on
        // the worker thread reaching its next loop iteration.
        watchdogThread = thread(name = "FluxLanWatchdog", isDaemon = true) {
            while (running.get()) {
                try { Thread.sleep(5_000L) } catch (_: InterruptedException) { break }
                if (!running.get()) break
                checkStalled()
            }
        }
    }

    fun stop() {
        running.set(false)
        val exToRelease = extractor
        val audioToRelease = audioExtractor
        val subToRelease = subtitleExtractor
        val decToRelease = decoder
        val encToRelease = encoder
        // Release off-thread: release() can block while a read is in flight
        // on the worker; never stall the caller (UI) on it.
        thread(name = "FluxLanTranscodeStop", isDaemon = true) {
            runCatching { decToRelease?.stop() }
            runCatching { decToRelease?.release() }
            runCatching { encToRelease?.stop() }
            runCatching { encToRelease?.release() }
            runCatching { subToRelease?.release() }
            runCatching { audioToRelease?.release() }
            runCatching { exToRelease?.release() }
        }
        runCatching { thread?.interrupt() }
        runCatching { watchdogThread?.interrupt() }
    }

    fun isRunning(): Boolean = running.get()

    /** Waits (bounded) for the worker to unwind after [stop]; used by async dir cleanup. */
    fun awaitStopped(timeoutMs: Long) {
        runCatching { thread?.join(timeoutMs) }
    }

    private fun decoderExists(mime: String): Boolean {
        val dec = try {
            MediaCodec.createDecoderByType(mime)
        } catch (e: Exception) {
            return false
        }
        runCatching { dec.release() }
        return true
    }

    fun isFinished(): Boolean = writer?.isFinished() == true

    // Embedded text-subtitle extraction (source-timeline cues for /subtitle).
    private val cueLock = Any()
    private val cues = mutableListOf<LanCue>()
    private var pendingCueStartUs = -1L
    private var pendingCueEndUs = -1L
    private var pendingCueText: String? = null

    private fun addSubtitleSample(bytes: ByteArray, ptsUs: Long) {
        val text = subtitleSampleToText(bytes)
        synchronized(cueLock) {
            if (text.isEmpty()) {
                // Empty samples are the track's "clear screen" signal:
                // close the pending cue now instead of leaving it up
                // until some later sample feels like ending it.
                val prevText = pendingCueText
                if (prevText != null && pendingCueStartUs >= 0) {
                    val end = when {
                        pendingCueEndUs >= pendingCueStartUs -> pendingCueEndUs
                        ptsUs > pendingCueStartUs -> ptsUs
                        else -> pendingCueStartUs + 1L
                    }
                    cues += LanCue(pendingCueStartUs, end, prevText)
                    pendingCueText = null
                    pendingCueStartUs = -1L
                    pendingCueEndUs = -1L
                }
                return
            }
            val prevText = pendingCueText
            if (prevText != null && pendingCueStartUs >= 0) {
                val prevEnd = if (pendingCueEndUs >= pendingCueStartUs) {
                    pendingCueEndUs
                } else {
                    ptsUs.coerceAtLeast(pendingCueStartUs + 1)
                }
                cues += LanCue(pendingCueStartUs, prevEnd, prevText)
            }
            // Prefer the sample's own declared timings (ASS Dialogue
            // start/end, SRT/VTT arrow line) over the next sample's start,
            // which would leave a 3s cue on screen for 30s.
            val timing = subtitleSampleTimingUs(bytes)
            pendingCueStartUs = timing?.first ?: ptsUs
            pendingCueEndUs = timing?.second ?: -1L
            pendingCueText = text
        }
    }

    private fun flushPendingCue(endUs: Long) {
        synchronized(cueLock) {
            val text = pendingCueText
            if (text != null && pendingCueStartUs >= 0) {
                val end = if (pendingCueEndUs >= pendingCueStartUs) {
                    pendingCueEndUs
                } else {
                    maxOf(endUs, pendingCueStartUs + 1)
                }
                cues += LanCue(pendingCueStartUs, end, text)
                pendingCueText = null
                pendingCueStartUs = -1L
                pendingCueEndUs = -1L
            }
        }
    }

    fun extractedCuesSnapshot(): List<LanCue> = synchronized(cueLock) {
        val base = cues.toList()
        val text = pendingCueText
        if (text != null && pendingCueStartUs >= 0) {
            val end = if (pendingCueEndUs >= pendingCueStartUs) {
                pendingCueEndUs
            } else {
                pendingCueStartUs + 3_000_000L
            }
            base + LanCue(pendingCueStartUs, end, text)
        } else {
            base
        }
    }

    fun segmentDurations(): List<Double> = writer?.segmentDurations() ?: emptyList()

    fun pruneBeforeUs(thresholdUs: Long) {
        writer?.pruneBefore(thresholdUs)
    }

    /** Atomic prune + snapshot for one generated-playlist response. */
    fun generatedSnapshot(thresholdUs: Long): PlaylistSnapshot? =
        writer?.pruneAndSnapshot(thresholdUs)

    fun segmentBaseIndex(): Int = writer?.baseIndex() ?: 0

    /** Source-timeline position (ms) the generated TS timeline starts at. */
    fun timelineBaseMs(): Long = writer?.baseTimelineMs() ?: 0L

    fun openSegmentDurationSec(): Double = writer?.openSegmentDurationSec() ?: 0.0

    /** True once [name] (e.g. `seg_00001.ts`) has been finalized and will never grow again. */
    fun isSegmentClosed(name: String): Boolean = writer?.isSegmentClosed(name) == true

    private fun fail(message: String) {
        failure = message
    }

    /** Records forward video progress (called at every video sample write). */
    private fun noteVideoProgress(ptsUs: Long) {
        lastSeenVideoPts = ptsUs
        lastAdvanceWallMs = System.currentTimeMillis()
    }

    /**
     * Stall watchdog (own thread): no video sample at all within 90s of
     * start, or no forward video progress for 45s afterwards, surfaces a
     * failure instead of buffering forever on the PC. Runs independently of
     * extractor reads, which can block indefinitely on a stalled source.
     */
    private fun checkStalled() {
        if (failure != null) return
        if (lastSeenVideoPts >= 0 && System.currentTimeMillis() - lastAdvanceWallMs <= 45_000L) return
        if (lastSeenVideoPts < 0 && System.currentTimeMillis() - workerStartWallMs <= 90_000L) return
        fail(
            if (lastSeenVideoPts < 0) "Transcode stalled: no video data from the source yet"
            else "Transcode stalled mid-stream"
        )
        stop()
    }

    private fun runWorker() {
        try {
            val ex = MediaExtractor()
            extractor = ex
            ex.setDataSource(stream.url, stream.headers)
            var videoTrack = -1
            var subtitleTrack = -1
            val audioTracks = mutableListOf<Pair<Int, String?>>()
            for (i in 0 until ex.trackCount) {
                val fmt = ex.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME) ?: continue
                if (videoTrack < 0 && mime.startsWith("video/")) videoTrack = i
                if (mime.startsWith("audio/")) {
                    val lang = if (fmt.containsKey(MediaFormat.KEY_LANGUAGE)) {
                        fmt.getString(MediaFormat.KEY_LANGUAGE)
                    } else {
                        null
                    }
                    audioTracks += i to lang
                }
                if (subtitleTrack < 0 && mime.startsWith("text/")) subtitleTrack = i
            }
            val audioTrack = LanCastPolicy.pickAudioIndex(
                audioTracks.map { it.second },
                stream.audioLangHint,
            ).takeIf { it >= 0 }?.let { audioTracks[it].first } ?: -1
            if (videoTrack < 0) {
                fail("no video track")
                return
            }
            val vFormat = ex.getTrackFormat(videoTrack)
            val vMime = vFormat.getString(MediaFormat.KEY_MIME) ?: run {
                fail("bad video format")
                return
            }
            val aFormat = if (audioTrack >= 0) ex.getTrackFormat(audioTrack) else null
            val aMime = aFormat?.getString(MediaFormat.KEY_MIME)
            val aacObjectType = aFormat?.takeIf { it.containsKey(MediaFormat.KEY_PROFILE) }
                ?.getInteger(MediaFormat.KEY_PROFILE) ?: 2
            // Only plain LC AAC (or MP3) can be stream-copied with honest
            // ADTS headers; HE-AAC/LTP payloads mislabelled as LC decode
            // wrong in the browser, so they take the decode->LC path in
            // transcode mode and are dropped (with a note) in remux mode.
            val audioCopyable = aMime == MediaFormat.MIMETYPE_AUDIO_MPEG ||
                (aMime == MediaFormat.MIMETYPE_AUDIO_AAC && aacObjectType == 2)
            val audioRate = aFormat?.takeIf { it.containsKey(MediaFormat.KEY_SAMPLE_RATE) }
                ?.getInteger(MediaFormat.KEY_SAMPLE_RATE) ?: 44100
            val audioChannels = aFormat?.takeIf { it.containsKey(MediaFormat.KEY_CHANNEL_COUNT) }
                ?.getInteger(MediaFormat.KEY_CHANNEL_COUNT) ?: 2
            val isRemux = vMime == MediaFormat.MIMETYPE_VIDEO_AVC
            // The PMT must never advertise an audio PID that receives no
            // packets: in remux mode only copyable audio is selected, and
            // in transcode mode only audio this device can decode/copy.
            val willWriteAudio = audioTrack >= 0 && aMime != null && (
                audioCopyable || (!isRemux && decoderExists(aMime))
                )
            val audioTranscodedToLc = !isRemux && audioTrack >= 0 && aMime != null && !audioCopyable
            val aacProfileField = if (audioTranscodedToLc) {
                // Our encoder is LC (object type 2 -> ADTS profile field 1),
                // whatever the source profile was.
                1
            } else {
                // MediaFormat AAC profile is the AAC object type (LC=2) and
                // ADTS carries objectType-1, clamped to the 2-bit field.
                (aacObjectType - 1).coerceIn(0, 3)
            }
            val w = TsSegmentWriter(
                segmentDir = segmentDir,
                hasAudio = willWriteAudio,
                audioStreamType = when {
                    audioCopyable && aMime == MediaFormat.MIMETYPE_AUDIO_MPEG -> 0x03
                    else -> 0x0F
                },
                aacSampleRateIndex = sampleRateIndex(audioRate),
                aacChannels = audioChannels,
                aacProfile = aacProfileField,
            )
            writer = w
            if (audioTrack >= 0 && aMime != null && !willWriteAudio) {
                audioNote =
                    "This stream's audio can't be converted for browser playback — use Phone audio"
            }
            val startUs = stream.resumeMs.coerceAtLeast(0L) * 1000L
            if (isRemux) {
                ex.selectTrack(videoTrack)
                if (audioCopyable && audioTrack >= 0) ex.selectTrack(audioTrack)
                if (subtitleTrack >= 0) ex.selectTrack(subtitleTrack)
                ex.seekTo(startUs, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
                remuxLoop(ex, vFormat, videoTrack, if (audioCopyable) audioTrack else -1, aMime, w, subtitleTrack)
            } else {
                if (audioTrack >= 0 && willWriteAudio) {
                    startAudioThread(startUs, w, aMime, audioTrack, audioCopyable)
                }
                if (subtitleTrack >= 0) startSubtitleThread(startUs, subtitleTrack)
                try {
                    transcodeLoop(ex, videoTrack, vFormat, w)
                } finally {
                    videoDone = true
                }
                // Drain the audio side thread before closing the writer so
                // its last gated frames land in the final segment instead
                // of racing finish() (the writer is terminal afterwards).
                runCatching { audioThread?.join(3_000L) }
            }
            w.finish()
        } catch (e: Exception) {
            if (running.get()) {
                fail(e.message ?: e.javaClass.simpleName)
            }
        } finally {
            // Terminal even on failure: a live-looking playlist with no
            // ENDLIST would buffer forever; finish lists what exists.
            runCatching { writer?.finish() }
            runCatching { decoder?.stop() }
            runCatching { decoder?.release() }
            decoder = null
            runCatching { encoder?.stop() }
            runCatching { encoder?.release() }
            encoder = null
            runCatching { extractor?.release() }
            extractor = null
            running.set(false)
        }
    }

    // ------------------------------------------------------------- remux path

    private fun remuxLoop(
        ex: MediaExtractor,
        vFormat: MediaFormat,
        videoTrack: Int,
        audioTrack: Int,
        aMime: String?,
        writer: TsSegmentWriter,
        subtitleTrack: Int = -1,
    ) {
        val sps = vFormat.getByteBuffer("csd-0")?.let { bufferCopy(it) }
        val pps = vFormat.getByteBuffer("csd-1")?.let { bufferCopy(it) }
        var scratch = ByteArray(4 * 1024 * 1024)
        var lastSubPtsUs = -1L
        while (running.get()) {
            val needed = ex.getSampleSize()
            if (needed > scratch.size) scratch = ByteArray(needed.toInt())
            val size = ex.readSampleData(ByteBuffer.wrap(scratch), 0)
            if (size < 0) break
            val track = ex.sampleTrackIndex
            val pts = ex.sampleTime
            // Bit 0 of sampleFlags is SAMPLE_FLAG_SYNC_FRAME.
            val isKey = (ex.sampleFlags and 1) != 0
            if (track == videoTrack) {
                writer.writeVideoSample(avccToAnnexB(scratch, size, sps, pps, isKey), pts, isKey)
                noteVideoProgress(pts)
            } else if (track == subtitleTrack && subtitleTrack >= 0) {
                lastSubPtsUs = pts
                addSubtitleSample(scratch.copyOf(size), pts)
            } else if (track == audioTrack) {
                val data = scratch.copyOf(size)
                if (aMime == MediaFormat.MIMETYPE_AUDIO_AAC) {
                    writer.writeAudioSampleAac(data, pts)
                } else {
                    writer.writeAudioSampleRaw(data, pts)
                }
            }
            ex.advance()
        }
        flushPendingCue(lastSubPtsUs + 3_000_000L)
    }

    // ---------------------------------------------------------- transcode path

    private fun startAudioThread(
        startUs: Long,
        writer: TsSegmentWriter,
        aMime: String?,
        audioTrackIndex: Int,
        audioCopyable: Boolean,
    ) {
        audioThread = thread(name = "FluxLanTranscodeAudio", isDaemon = true) {
            try {
                val ex2 = MediaExtractor()
                audioExtractor = ex2
                ex2.setDataSource(stream.url, stream.headers)
                // Same file, same track indices as the main extractor pass.
                if (audioTrackIndex < 0 || audioTrackIndex >= ex2.trackCount) return@thread
                val audioTrack = audioTrackIndex
                ex2.selectTrack(audioTrack)
                ex2.seekTo(startUs, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
                // Interleave gate: never let audio run ahead of the encoded
                // video (segment rotation is video-driven, so ungated audio
                // lands in the wrong segments).
                fun writeGated(pts: Long, write: () -> Unit) {
                    while (running.get() && !videoDone && pts > writer.lastVideoPtsUs() + 500_000L) {
                        Thread.sleep(10)
                    }
                    if (running.get()) write()
                }
                val copyable = audioCopyable
                if (copyable) {
                    val scratch = ByteArray(1024 * 1024)
                    while (running.get()) {
                        val size = ex2.readSampleData(ByteBuffer.wrap(scratch), 0)
                        if (size < 0) break
                        val pts = ex2.sampleTime
                        val data = scratch.copyOf(size)
                        ex2.advance()
                        writeGated(pts) {
                            if (aMime == MediaFormat.MIMETYPE_AUDIO_AAC) {
                                writer.writeAudioSampleAac(data, pts)
                            } else {
                                writer.writeAudioSampleRaw(data, pts)
                            }
                        }
                    }
                } else {
                    try {
                        runAudioTranscodeLoop(ex2, audioTrack, aMime ?: "", writer)
                    } catch (e: Exception) {
                        if (running.get()) {
                            audioNote =
                                "This stream's audio can't be converted for browser playback — use Phone audio"
                        }
                    }
                }
            } catch (e: Exception) {
                // Audio is best-effort in transcode mode (phone-audio routing
                // carries sound in that case); video continues regardless.
            } finally {
                runCatching { audioExtractor?.release() }
            }
        }
    }

    /**
     * Decode non-copyable audio (AC-3/E-AC-3/DTS/Opus…) to PCM and re-encode
     * as AAC for the TS stream. Throws when the device has no decoder for
     * the source codec; the caller turns that into a visible audio note.
     */
    private fun runAudioTranscodeLoop(
        ex2: MediaExtractor,
        audioTrack: Int,
        aMime: String,
        writer: TsSegmentWriter,
    ) {
        val fmt = ex2.getTrackFormat(audioTrack)
        val channels = if (fmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
            fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        } else {
            2
        }
        val rate = if (fmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
            fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        } else {
            44100
        }
        val dec = MediaCodec.createDecoderByType(aMime)
        val enc = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
        fun writeEncodedAac(frame: ByteArray, pts: Long) {
            while (running.get() && !videoDone && pts > writer.lastVideoPtsUs() + 500_000L) {
                Thread.sleep(10)
            }
            if (running.get()) writer.writeAudioSampleAac(frame, pts)
        }
        try {
            dec.configure(fmt, null, null, 0)
            dec.start()
            val encFmt = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, rate, channels).apply {
                setInteger(MediaFormat.KEY_BIT_RATE, 128_000)
                setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 131_072)
            }
            enc.configure(encFmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            enc.start()
            val info = MediaCodec.BufferInfo()
            var inputEos = false
            var decoderEos = false
            var encoderEosQueued = false
            while (running.get()) {
                if (!inputEos) {
                    val inIdx = dec.dequeueInputBuffer(5_000)
                    if (inIdx >= 0) {
                        val inBuf = dec.getInputBuffer(inIdx)!!
                        val size = ex2.readSampleData(inBuf, 0)
                        if (size < 0) {
                            dec.queueInputBuffer(inIdx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputEos = true
                        } else {
                            dec.queueInputBuffer(inIdx, 0, size, ex2.sampleTime, 0)
                            ex2.advance()
                        }
                    }
                }
                var decIdx = dec.dequeueOutputBuffer(info, 5_000)
                while (decIdx >= 0) {
                    val flags = info.flags
                    if (flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0 && info.size > 0) {
                        val outBuf = dec.getOutputBuffer(decIdx)!!
                        outBuf.position(info.offset)
                        outBuf.limit(info.offset + info.size)
                        var encInIdx = enc.dequeueInputBuffer(5_000)
                        var attempts = 0
                        while (encInIdx < 0 && attempts < 20 && running.get()) {
                            // Brief retry under backpressure instead of
                            // dropping the whole PCM frame outright.
                            Thread.sleep(10)
                            encInIdx = enc.dequeueInputBuffer(0)
                            attempts += 1
                        }
                        if (encInIdx >= 0) {
                            val encIn = enc.getInputBuffer(encInIdx)!!
                            encIn.clear()
                            val n = minOf(outBuf.remaining(), encIn.remaining())
                            val chunk = ByteArray(n)
                            outBuf.get(chunk)
                            encIn.put(chunk)
                            enc.queueInputBuffer(encInIdx, 0, n, info.presentationTimeUs, 0)
                        }
                    }
                    dec.releaseOutputBuffer(decIdx, false)
                    if (flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) decoderEos = true
                    decIdx = dec.dequeueOutputBuffer(info, 0)
                }
                if (decoderEos && !encoderEosQueued) {
                    val encInIdx = enc.dequeueInputBuffer(5_000)
                    if (encInIdx >= 0) {
                        enc.queueInputBuffer(encInIdx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        encoderEosQueued = true
                    }
                }
                var encIdx = enc.dequeueOutputBuffer(info, if (encoderEosQueued) 5_000 else 0)
                while (encIdx >= 0) {
                    val flags = info.flags
                    if (flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0 && info.size > 0) {
                        val outBuf = enc.getOutputBuffer(encIdx)!!
                        outBuf.position(info.offset)
                        outBuf.limit(info.offset + info.size)
                        val copy = ByteArray(info.size)
                        outBuf.get(copy)
                        writeEncodedAac(copy, info.presentationTimeUs)
                    }
                    enc.releaseOutputBuffer(encIdx, false)
                    if (flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
                    encIdx = enc.dequeueOutputBuffer(info, 0)
                }
            }
        } finally {
            runCatching { dec.stop() }
            runCatching { dec.release() }
            runCatching { enc.stop() }
            runCatching { enc.release() }
        }
    }

    /** Embedded text-subtitle extraction thread (transcode path; remux interleaves instead). */
    private fun startSubtitleThread(startUs: Long, subtitleTrackIndex: Int) {
        subtitleThread = thread(name = "FluxLanTranscodeSub", isDaemon = true) {
            var lastPts = -1L
            var ex3: MediaExtractor? = null
            try {
                ex3 = MediaExtractor().also { subtitleExtractor = it }
                ex3.setDataSource(stream.url, stream.headers)
                if (subtitleTrackIndex < 0 || subtitleTrackIndex >= ex3.trackCount) return@thread
                ex3.selectTrack(subtitleTrackIndex)
                ex3.seekTo(startUs, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
                val scratch = ByteArray(256 * 1024)
                while (running.get()) {
                    val size = ex3.readSampleData(ByteBuffer.wrap(scratch), 0)
                    if (size < 0) break
                    lastPts = ex3.sampleTime
                    addSubtitleSample(scratch.copyOf(size), lastPts)
                    ex3.advance()
                }
            } catch (e: Exception) {
                // Embedded captions are best-effort; external subs still serve.
            } finally {
                subtitleExtractor = null
                runCatching { ex3?.release() }
                flushPendingCue(lastPts + 3_000_000L)
            }
        }
    }

    private fun transcodeLoop(
        ex: MediaExtractor,
        videoTrack: Int,
        vFormat: MediaFormat,
        writer: TsSegmentWriter,
    ) {
        ex.selectTrack(videoTrack)
        val startUs = stream.resumeMs.coerceAtLeast(0L) * 1000L
        ex.seekTo(startUs, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
        val decMime = vFormat.getString(MediaFormat.KEY_MIME)
            ?: throw IllegalStateException("bad video mime")
        val dec = createDecoderFor(vFormat, decMime)
        decoder = dec
        dec.start()
        val enc = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        encoder = enc
        val srcBitrate = if (vFormat.containsKey(MediaFormat.KEY_BIT_RATE)) {
            vFormat.getInteger(MediaFormat.KEY_BIT_RATE)
        } else {
            0
        }
        val encCaps = runCatching {
            enc.codecInfo.getCapabilitiesForType(MediaFormat.MIMETYPE_VIDEO_AVC)
        }.getOrNull()

        var encoderReady = false
        var inputEos = false
        var decoderEos = false
        var encoderEosQueued = false
        var encoderHeaders: ByteArray? = null
        // Decoded frames awaiting encoder input, in decode order. The drain
        // below pauses while this is full (backpressure) instead of dropping.
        val pendingFrames = ArrayDeque<Pair<ByteArray, Long>>()
        var lastProgressWallMs = System.currentTimeMillis()
        val info = MediaCodec.BufferInfo()

        while (running.get()) {
            var progressed = false
            if (!inputEos && pendingFrames.size < 6) {
                val inIdx = dec.dequeueInputBuffer(if (pendingFrames.isEmpty()) 2_000 else 0)
                if (inIdx >= 0) {
                    val inBuf = dec.getInputBuffer(inIdx)!!
                    val size = ex.readSampleData(inBuf, 0)
                    if (size < 0) {
                        dec.queueInputBuffer(inIdx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        inputEos = true
                    } else {
                        dec.queueInputBuffer(inIdx, 0, size, ex.sampleTime, 0)
                        ex.advance()
                    }
                    progressed = true
                }
            }

            if (pendingFrames.size < 6) {
                var decIdx = dec.dequeueOutputBuffer(info, if (pendingFrames.isEmpty()) 2_000 else 0)
                while (decIdx >= 0) {
                    progressed = true
                    val flags = info.flags
                    if (flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0 && info.size > 0) {
                        val outBuf = dec.getOutputBuffer(decIdx)!!
                        outBuf.position(info.offset)
                        outBuf.limit(info.offset + info.size)
                        val copy = ByteArray(info.size)
                        outBuf.get(copy)
                        pendingFrames.addLast(copy to info.presentationTimeUs)
                    }
                    dec.releaseOutputBuffer(decIdx, false)
                    if (flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) decoderEos = true
                    if (pendingFrames.size >= 6) break
                    decIdx = dec.dequeueOutputBuffer(info, 0)
                }
                if (decIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED && !encoderReady) {
                    configureEncoder(enc, dec.outputFormat, encCaps, srcBitrate)
                    encoderReady = true
                    progressed = true
                }
            }

            val head = pendingFrames.firstOrNull()
            if (encoderReady && head != null) {
                val encInIdx = enc.dequeueInputBuffer(0)
                if (encInIdx >= 0) {
                    val encIn = enc.getInputBuffer(encInIdx)!!
                    encIn.clear()
                    val frameBytes = head.first
                    if (frameBytes.size > encIn.remaining()) {
                        throw IllegalStateException("encoder input buffer too small for a decoded frame")
                    }
                    encIn.put(frameBytes)
                    enc.queueInputBuffer(encInIdx, 0, frameBytes.size, head.second, 0)
                    pendingFrames.removeFirst()
                    lastProgressWallMs = System.currentTimeMillis()
                    progressed = true
                }
            }

            if (!decoderEos && inputEos && pendingFrames.isEmpty() &&
                System.currentTimeMillis() - lastProgressWallMs > 10_000L
            ) {
                if (!encoderReady) {
                    // Input ended but the decoder never produced frames:
                    // fail promptly instead of spinning until the watchdog.
                    throw IllegalStateException("decoder produced no video frames")
                }
                // Some decoders never flag output EOS; unblock encoder finish.
                decoderEos = true
            }

            if (decoderEos && !encoderEosQueued && encoderReady && pendingFrames.isEmpty()) {
                val encInIdx = enc.dequeueInputBuffer(2_000)
                if (encInIdx >= 0) {
                    enc.queueInputBuffer(encInIdx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                    encoderEosQueued = true
                    progressed = true
                }
            }

            if (encoderReady) {
                var encIdx = enc.dequeueOutputBuffer(info, if (progressed) 0 else 2_000)
                if (encIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED && encoderHeaders == null) {
                    // Fallback header source: some encoders only expose
                    // SPS/PPS via the output format's csd buffers.
                    runCatching {
                        val fmt = enc.outputFormat
                        val sps = fmt.getByteBuffer("csd-0")?.let { bufferCopy(it) }
                        val pps = fmt.getByteBuffer("csd-1")?.let { bufferCopy(it) }
                        if (sps != null && pps != null) encoderHeaders = annexBHeaders(sps, pps)
                    }
                }
                while (encIdx >= 0) {
                    progressed = true
                    val flags = info.flags
                    if (info.size > 0) {
                        val outBuf = enc.getOutputBuffer(encIdx)!!
                        outBuf.position(info.offset)
                        outBuf.limit(info.offset + info.size)
                        val copy = ByteArray(info.size)
                        outBuf.get(copy)
                        if (flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) {
                            // SPS/PPS live here on most encoders; keep them and
                            // prepend to every keyframe below (TS has no
                            // separate parameter-set carriage like MP4).
                            if (encoderHeaders == null) encoderHeaders = copy
                        } else {
                            val isKey = (flags and MediaCodec.BUFFER_FLAG_KEY_FRAME) != 0
                            val headers = encoderHeaders
                            val payload = if (isKey && headers != null && headers.isNotEmpty()) {
                                headers + copy
                            } else {
                                copy
                            }
                            writer.writeVideoSample(payload, info.presentationTimeUs, isKey)
                            lastProgressWallMs = System.currentTimeMillis()
                            noteVideoProgress(info.presentationTimeUs)
                        }
                    }
                    enc.releaseOutputBuffer(encIdx, false)
                    if (flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
                    encIdx = enc.dequeueOutputBuffer(info, 0)
                }
            }

            if (!progressed && !inputEos && pendingFrames.isNotEmpty()) {
                Thread.sleep(1)
            }
        }
    }

    /**
     * Decoder for [vFormat], requesting a scaled-down output (max 1920 wide)
     * for oversized sources so byte-buffer transcoding stays
     * realtime-capable on phone hardware. Falls back to the source format
     * when the scaled configure is rejected; the encoder then follows the
     * actual output format either way.
     */
    private fun createDecoderFor(vFormat: MediaFormat, decMime: String): MediaCodec {
        val srcW = if (vFormat.containsKey(MediaFormat.KEY_WIDTH)) vFormat.getInteger(MediaFormat.KEY_WIDTH) else 0
        val srcH = if (vFormat.containsKey(MediaFormat.KEY_HEIGHT)) vFormat.getInteger(MediaFormat.KEY_HEIGHT) else 0
        if (srcW > 1920 && srcH > 0) {
            val scaledH = ((srcH * 1920 / srcW) / 2 * 2).coerceAtLeast(2)
            val scaledDec = runCatching {
                val scaled = MediaFormat()
                scaled.setString(MediaFormat.KEY_MIME, decMime)
                scaled.setInteger(MediaFormat.KEY_WIDTH, 1920)
                scaled.setInteger(MediaFormat.KEY_HEIGHT, scaledH)
                for (key in listOf("csd-0", "csd-1")) {
                    if (vFormat.containsKey(key)) {
                        vFormat.getByteBuffer(key)?.let { scaled.setByteBuffer(key, it) }
                    }
                }
                for (key in listOf(MediaFormat.KEY_PROFILE, MediaFormat.KEY_LEVEL, MediaFormat.KEY_COLOR_FORMAT)) {
                    if (vFormat.containsKey(key)) {
                        scaled.setInteger(key, vFormat.getInteger(key))
                    }
                }
                val dec = MediaCodec.createDecoderByType(decMime)
                dec.configure(scaled, null, null, 0)
                dec
            }.getOrNull()
            if (scaledDec != null) return scaledDec
        }
        val dec = MediaCodec.createDecoderByType(decMime)
        dec.configure(vFormat, null, null, 0)
        return dec
    }

    private fun configureEncoder(
        enc: MediaCodec,
        decOutFormat: MediaFormat,
        caps: MediaCodecInfo.CodecCapabilities?,
        srcBitrate: Int = 0,
    ) {
        val w = decOutFmtInt(decOutFormat, MediaFormat.KEY_WIDTH)
        val h = decOutFmtInt(decOutFormat, MediaFormat.KEY_HEIGHT)
        val decColor = if (decOutFormat.containsKey(MediaFormat.KEY_COLOR_FORMAT)) {
            decOutFormat.getInteger(MediaFormat.KEY_COLOR_FORMAT)
        } else {
            -1
        }
        val supported: List<Int> = caps?.colorFormats?.toList() ?: emptyList()
        val chosen = when {
            decColor >= 0 && supported.contains(decColor) -> decColor
            supported.contains(MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420SemiPlanar) ->
                MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420SemiPlanar
            supported.contains(MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Planar) ->
                MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Planar
            else -> throw IllegalStateException("no shared YUV format (decoder=$decColor, encoder=$supported)")
        }
        val fmt = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, w, h).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, chosen)
            setInteger(MediaFormat.KEY_BIT_RATE, when {
                srcBitrate > 0 -> srcBitrate.coerceIn(3_000_000, 14_000_000)
                h > 1000 -> 10_000_000
                h > 700 -> 6_000_000
                else -> 3_500_000
            })
            setInteger(MediaFormat.KEY_FRAME_RATE, 30)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2)
            val stride = decOutFmtInt(decOutFormat, "stride").coerceAtLeast(w)
            val sliceHeight = decOutFmtInt(decOutFormat, "slice-height").coerceAtLeast(h)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, maxOf(w * h * 3 / 2, stride * sliceHeight * 3 / 2))
            if (decOutFormat.containsKey("stride")) {
                setInteger("stride", decOutFormat.getInteger("stride"))
            }
            if (decOutFormat.containsKey("slice-height")) {
                setInteger("slice-height", decOutFormat.getInteger("slice-height"))
            }
        }
        enc.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        enc.start()
    }

    private fun decOutFmtInt(format: MediaFormat, key: String): Int =
        if (format.containsKey(key)) format.getInteger(key) else 0

    private fun sampleRateIndex(rate: Int): Int = when (rate) {
        96000 -> 0
        88200 -> 1
        64000 -> 2
        48000 -> 3
        44100 -> 4
        32000 -> 5
        24000 -> 6
        22050 -> 7
        16000 -> 8
        12000 -> 9
        11025 -> 10
        8000 -> 11
        7350 -> 12
        else -> 4
    }

    private fun bufferCopy(buffer: ByteBuffer): ByteArray {
        val dup = buffer.duplicate()
        val out = ByteArray(dup.remaining())
        dup.get(out)
        return out
    }

    private fun annexBHeaders(sps: ByteArray, pps: ByteArray): ByteArray {
        val out = ByteArrayOutputStream(8 + sps.size + pps.size)
        out.write(byteArrayOf(0, 0, 0, 1))
        out.write(sps)
        out.write(byteArrayOf(0, 0, 0, 1))
        out.write(pps)
        return out.toByteArray()
    }
}

/** One extracted text-subtitle cue in source-timeline microseconds. */
data class LanCue(
    val startUs: Long,
    val endUs: Long,
    val text: String,
)

/**
 * Converts one embedded subtitle sample to plain display text: ASS/SSA
 * dialogue lines keep only their text field (styling tags stripped, `\N`
 * line breaks flattened); SRT/VTT samples pass through with tags stripped.
 */
internal fun subtitleSampleToText(bytes: ByteArray): String {
    val raw = bytes.toString(Charsets.UTF_8).trim()
    if (raw.isEmpty()) return ""
    val text = if (raw.startsWith("Dialogue:", ignoreCase = true)) {
        raw.substringAfter("Dialogue:").split(",", limit = 10).lastOrNull() ?: raw
    } else {
        raw
    }
    return text.replace(Regex("\\{[^}]*\\}"), "")
        .replace("\\N", " ")
        .replace("\\n", " ")
        .trim()
}

/**
 * Declared cue timings inside one subtitle sample, when the sample carries
 * them (ASS `Dialogue:` start/end fields, or an SRT/VTT `-->` line):
 * start/end in microseconds, null when the sample is bare text.
 */
internal fun subtitleSampleTimingUs(bytes: ByteArray): Pair<Long, Long>? {
    val raw = bytes.toString(Charsets.UTF_8).trim()
    if (raw.isEmpty()) return null
    fun parseStamp(stamp: String): Long? {
        val parts = stamp.trim().replace(',', '.').split(":")
        val secs = parts.lastOrNull()?.toDoubleOrNull() ?: return null
        var total = secs
        if (parts.size >= 2) total += (parts[parts.size - 2].toDoubleOrNull() ?: return null) * 60.0
        if (parts.size >= 3) total += (parts[parts.size - 3].toDoubleOrNull() ?: return null) * 3600.0
        return (total * 1_000_000.0).toLong()
    }
    if (raw.startsWith("Dialogue:", ignoreCase = true)) {
        val fields = raw.substringAfter("Dialogue:").split(",", limit = 10)
        if (fields.size >= 3) {
            val start = parseStamp(fields[1]) ?: return null
            val end = parseStamp(fields[2]) ?: return null
            return start to end
        }
        return null
    }
    val arrow = raw.lineSequence().firstOrNull { it.contains("-->") } ?: return null
    val bounds = arrow.split("-->", limit = 2)
    if (bounds.size != 2) return null
    val start = parseStamp(bounds[0]) ?: return null
    val endToken = bounds[1].trim().split(Regex("\\s+")).firstOrNull() ?: return null
    val end = parseStamp(endToken) ?: return null
    return start to end
}

/** Converts AVCC (length-prefixed) H.264 samples to Annex-B for TS carriage. */
private fun avccToAnnexB(
    data: ByteArray,
    length: Int,
    sps: ByteArray?,
    pps: ByteArray?,
    insertHeaders: Boolean,
): ByteArray {
    val out = java.io.ByteArrayOutputStream(length + 64)
    fun startCode() {
        out.write(0)
        out.write(0)
        out.write(0)
        out.write(1)
    }
    if (insertHeaders && sps != null && pps != null) {
        startCode()
        out.write(sps)
        startCode()
        out.write(pps)
    }
    // Samples from TS-family sources are already Annex-B: pass them
    // through untouched instead of misreading start codes as AVCC lengths.
    val alreadyAnnexB = (length >= 4 && data[0] == 0.toByte() && data[1] == 0.toByte() &&
        data[2] == 0.toByte() && data[3] == 1.toByte()) ||
        (length >= 3 && data[0] == 0.toByte() && data[1] == 0.toByte() && data[2] == 1.toByte())
    if (alreadyAnnexB) {
        out.write(data, 0, length)
        return out.toByteArray()
    }
    var offset = 0
    while (offset + 4 <= length) {
        val len = ((data[offset].toInt() and 0xFF) shl 24) or
            ((data[offset + 1].toInt() and 0xFF) shl 16) or
            ((data[offset + 2].toInt() and 0xFF) shl 8) or
            (data[offset + 3].toInt() and 0xFF)
        offset += 4
        if (len <= 0 || offset + len > length) break
        startCode()
        out.write(data, offset, len)
        offset += len
    }
    return out.toByteArray()
}

/** Atomic playlist snapshot from [TsSegmentWriter]. */
data class PlaylistSnapshot(
    val baseIndex: Int,
    val durations: List<Double>,
    val openDurationSec: Double,
)

/**
 * Minimal MPEG-TS segment writer: PAT/PMT, PES with PTS+DTS, PCR on video,
 * 188-byte packetization with stuffing, ~6s segment rotation on video
 * keyframes. Audio frames arrive already framed (ADTS-wrapped AAC or raw
 * MP3) from the caller.
 */
internal class TsSegmentWriter(
    private val segmentDir: File,
    private val hasAudio: Boolean,
    private val audioStreamType: Int,
    private val aacSampleRateIndex: Int = 4,
    private val aacChannels: Int = 2,
    private val aacProfile: Int = 1,
    private val initialBaseUs: Long = -1L,
) {
    private companion object {
        const val VIDEO_PID = 0x101
        const val AUDIO_PID = 0x102
        const val PMT_PID = 0x100
        const val SEGMENT_SECONDS_US = 2_000_000L
        const val REORDER_WINDOW = 8
        const val OUTPUT_BUFFER_BYTES = 64 * 1024
        const val FLUSH_BYTE_THRESHOLD = 128 * 1024
        const val FLUSH_INTERVAL_NS = 250_000_000L
    }

    private class PendingVideo(val data: ByteArray, val ptsUs: Long, val isKey: Boolean)

    private class PendingAudio(val data: ByteArray, val ptsUs: Long, val isAac: Boolean)

    // Decode-order samples awaiting DTS assignment (see emitOldestLocked).
    private val reorderBuffer = ArrayDeque<PendingVideo>()
    private val pendingPtsSorted = mutableListOf<Long>()

    // Audio arriving before the video timeline is primed (baseUs unset
    // until the reorder window emits) is buffered here and flushed once
    // the base exists, instead of being silently dropped — the separate
    // audio extractor thread normally wins that race at stream start.
    private val pendingAudio = ArrayDeque<PendingAudio>()

    private var out: BufferedOutputStream? = null
    private var bytesSinceFlush = 0
    private var lastFlushNs = 0L
    private val packetBuf = ByteArray(188)
    private val pesHeaderBuf = ByteArray(19)
    private val pcrBuf = ByteArray(6)
    private var segmentIndex = 0
    private var baseUs: Long = initialBaseUs
    private val baseSeeded: Boolean = initialBaseUs >= 0L
    // Presentation shift for B-frame reorder: DTS-from-sorted-PTS can
    // exceed a frame's own PTS (decode 0,3,1,2 -> DTS 0,1,2,3 leaves
    // B1 with PTS<DTS, which decoders drop). Shifting every PTS by the
    // measured reorder delay restores PTS>=DTS; the reported timeline
    // base shifts by the same amount so page sync math stays exact.
    private var ptsDelayUs: Long = 0L
    private var delayComputed: Boolean = false
    private var segmentStartUs = -1L
    private var segmentMaxPtsUs = -1L
    private var segmentSampleCount = 0
    private var lastPtsUs = -1L
    private var lastTablesUs = -1L
    private var videoCc = 0
    private var audioCc = 0
    private var patCc = 0
    private var pmtCc = 0
    private val durations = mutableListOf<Double>()
    private val segmentStartsUs = mutableListOf<Long>()

    /** Absolute index of the first retained segment (advances as old segments are pruned). */
    @Volatile
    private var baseIndexValue = 0

    @Volatile
    private var finishedFlag = false

    fun isFinished(): Boolean = finishedFlag

    @Synchronized
    fun isSegmentClosed(name: String): Boolean {
        if (!name.startsWith("seg_") || !name.endsWith(".ts")) return false
        val idx = name.removePrefix("seg_").removeSuffix(".ts").toIntOrNull() ?: return false
        return idx >= baseIndexValue && idx < segmentIndex
    }

    @Synchronized
    fun segmentDurations(): List<Double> = durations.toList()

    /** Duration of the still-open segment so far (0 until it has >0s of media). */
    @Synchronized
    fun openSegmentDurationSec(): Double = openDurationLocked()

    private fun openDurationLocked(): Double {
        if (out == null || segmentStartUs < 0 || segmentMaxPtsUs <= segmentStartUs) return 0.0
        return (segmentMaxPtsUs - segmentStartUs) / 1_000_000.0
    }

    @Volatile
    private var lastVideoPtsUsValue = -1L

    /** PTS of the most recent video sample written (audio gating reads this). */
    fun lastVideoPtsUs(): Long = lastVideoPtsUsValue

    @Synchronized
    fun writeVideoSample(data: ByteArray, ptsUs: Long, isKeyFrame: Boolean) {
        if (finishedFlag) return
        if (baseSeeded && ptsUs < baseUs) return
        reorderBuffer.addLast(PendingVideo(data, ptsUs, isKeyFrame))
        val insertAt = pendingPtsSorted.binarySearch(ptsUs).let { if (it < 0) -it - 1 else it }
        pendingPtsSorted.add(insertAt, ptsUs)
        while (reorderBuffer.size >= REORDER_WINDOW) emitOldestLocked()
    }

    /**
     * Emits the oldest decode-order sample with DTS = smallest PTS still in
     * the reorder window. Samples arrive in decode order but carry
     * presentation timestamps (B-frames reorder), so DTS = PTS would emit
     * backwards timestamps that MSE pipelines drop; the window guarantees
     * the true DTS (the k-th smallest PTS for the k-th decoded frame) once
     * it exceeds the source's reorder depth.
     */
    private fun emitOldestLocked() {
        if (!delayComputed) {
            delayComputed = true
            var delay = 0L
            val sorted = pendingPtsSorted
            reorderBuffer.forEachIndexed { i, pending ->
                if (i < sorted.size) delay = maxOf(delay, pending.ptsUs - sorted[i])
            }
            ptsDelayUs = delay
        }
        val sample = reorderBuffer.removeFirst()
        val dtsUs = pendingPtsSorted.removeAt(0)
        if (baseUs < 0) baseUs = dtsUs
        if (out == null) openSegmentLocked(baseUs)
        if (sample.isKey) maybeRotate(sample.ptsUs)
        if (needsTables(sample.ptsUs)) writeTables(sample.ptsUs)
        writePes(VIDEO_PID, true, sample.data, sample.ptsUs + ptsDelayUs, dtsUs)
        if (sample.isKey) flushOutputLocked(force = true) else flushOutputLocked(force = false)
        segmentMaxPtsUs = maxOf(segmentMaxPtsUs, sample.ptsUs)
        segmentSampleCount += 1
        lastPtsUs = sample.ptsUs
        lastVideoPtsUsValue = sample.ptsUs
        flushBufferedAudioLocked()
    }

    private fun flushBufferedAudioLocked() {
        if (baseUs < 0) return
        while (pendingAudio.isNotEmpty()) {
            val audio = pendingAudio.removeFirst()
            if (audio.ptsUs < baseUs) continue
            if (needsTables(audio.ptsUs)) writeTables(audio.ptsUs)
            val payload = if (audio.isAac) adtsFrame(audio.data) else audio.data
            // Same presentation shift as video (ptsDelayUs) so A/V sync
            // is preserved in the generated timeline.
            writePes(AUDIO_PID, false, payload, audio.ptsUs + ptsDelayUs)
            lastPtsUs = audio.ptsUs
        }
    }

    private fun flushReorderLocked() {
        while (reorderBuffer.isNotEmpty()) emitOldestLocked()
    }

    @Synchronized
    fun writeAudioSampleAac(rawFrame: ByteArray, ptsUs: Long) {
        if (finishedFlag) return
        if (rawFrame.size > 8184) return
        if (baseUs < 0) {
            if (pendingAudio.size < 512) pendingAudio.addLast(PendingAudio(rawFrame, ptsUs, isAac = true))
            return
        }
        if (ptsUs < baseUs) return
        ensureStarted(ptsUs)
        if (needsTables(ptsUs)) writeTables(ptsUs)
        writePes(AUDIO_PID, false, adtsFrame(rawFrame), ptsUs + ptsDelayUs)
        lastPtsUs = ptsUs
    }

    @Synchronized
    fun writeAudioSampleRaw(data: ByteArray, ptsUs: Long) {
        if (finishedFlag) return
        if (baseUs < 0) {
            if (pendingAudio.size < 512) pendingAudio.addLast(PendingAudio(data, ptsUs, isAac = false))
            return
        }
        if (ptsUs < baseUs) return
        ensureStarted(ptsUs)
        if (needsTables(ptsUs)) writeTables(ptsUs)
        writePes(AUDIO_PID, false, data, ptsUs + ptsDelayUs)
        lastPtsUs = ptsUs
    }

    fun baseIndex(): Int = baseIndexValue

    /**
     * Source-timeline start (ms) of the generated timeline: first sample
     * PTS minus the B-frame presentation shift (see ptsDelayUs), so
     * phonePosMs - baseTimelineMs equals the player's presentation time.
     */
    @Synchronized
    fun baseTimelineMs(): Long =
        if (baseUs < 0) 0L else (baseUs - ptsDelayUs) / 1000L

    /**
     * Drops completed segments ending at or before [thresholdUs] (files
     * deleted; the retained window starts at [baseIndex]). Keeps the last
     * ~20s behind the playhead re-playable while bounding disk use.
     */
    @Synchronized
    fun pruneBefore(thresholdUs: Long) = pruneLocked(thresholdUs)

    /** Atomic prune + playlist snapshot (sequence, durations, open duration) in one lock hold. */
    @Synchronized
    fun pruneAndSnapshot(thresholdUs: Long): PlaylistSnapshot {
        pruneLocked(thresholdUs)
        return PlaylistSnapshot(baseIndexValue, durations.toList(), openDurationLocked())
    }

    private fun pruneLocked(thresholdUs: Long) {
        while (durations.isNotEmpty()) {
            val segEndUs = segmentStartsUs[0] + (durations[0] * 1_000_000).toLong()
            if (segEndUs > thresholdUs) break
            durations.removeAt(0)
            segmentStartsUs.removeAt(0)
            val name = "seg_${baseIndexValue.toString().padStart(5, '0')}.ts"
            baseIndexValue += 1
            runCatching { File(segmentDir, name).delete() }
        }
    }

    @Synchronized
    fun finish() {
        if (finishedFlag) return
        finishedFlag = true
        flushReorderLocked()
        flushBufferedAudioLocked()
        val o = out ?: return
        if (segmentStartUs >= 0 && segmentSampleCount > 0) {
            durations += maxOf(0.1, (segmentMaxPtsUs - segmentStartUs) / 1_000_000.0)
            segmentStartsUs += segmentStartUs
        }
        runCatching { o.flush() }
        runCatching { o.close() }
        out = null
        bytesSinceFlush = 0
    }

    private fun ensureStarted(ptsUs: Long) {
        if (baseUs < 0) baseUs = ptsUs
        if (out == null) openSegmentLocked(ptsUs)
    }

    private fun openSegmentLocked(ptsUs: Long) {
        segmentDir.mkdirs()
        val file = File(segmentDir, "seg_${segmentIndex.toString().padStart(5, '0')}.ts")
        out = BufferedOutputStream(FileOutputStream(file), OUTPUT_BUFFER_BYTES)
        bytesSinceFlush = 0
        lastFlushNs = System.nanoTime()
        segmentStartUs = ptsUs
        segmentMaxPtsUs = -1L
        segmentSampleCount = 0
        lastTablesUs = -1L
    }

    private fun flushOutputLocked(force: Boolean) {
        val streamOut = out ?: return
        val nowNs = System.nanoTime()
        if (force || bytesSinceFlush >= FLUSH_BYTE_THRESHOLD || nowNs - lastFlushNs >= FLUSH_INTERVAL_NS) {
            streamOut.flush()
            bytesSinceFlush = 0
            lastFlushNs = nowNs
        }
    }

    private fun maybeRotate(ptsUs: Long) {
        val o = out ?: return
        if (segmentStartUs < 0) return
        // Never rotate an empty segment: that would skip a file index
        // without recording a duration, corrupting playlist numbering.
        if (segmentSampleCount == 0) return
        if (ptsUs - segmentStartUs < SEGMENT_SECONDS_US) return
        if (segmentSampleCount > 0) {
            // The incoming keyframe starts the next segment, so the
            // closing segment extends to its PTS when that is ahead of
            // every PTS already emitted into it.
            val boundaryUs = maxOf(segmentMaxPtsUs, ptsUs)
            durations += maxOf(0.1, (boundaryUs - segmentStartUs) / 1_000_000.0)
            segmentStartsUs += segmentStartUs
        }
        runCatching { o.flush() }
        runCatching { o.close() }
        out = null
        bytesSinceFlush = 0
        segmentIndex += 1
        openSegmentLocked(ptsUs)
    }

    private fun needsTables(ptsUs: Long): Boolean =
        lastTablesUs < 0 || ptsUs - lastTablesUs >= 1_000_000L

    private fun writeTables(ptsUs: Long) {
        writePsiPacket(0, patSection)
        writePsiPacket(PMT_PID, pmtSection)
        lastTablesUs = ptsUs
    }

    private val patSection: ByteArray by lazy {
        val body = mutableListOf<Byte>(
            0x00, 0xB0.toByte(), 0x0D, 0x00, 0x01, 0xC1.toByte(), 0x00, 0x00,
            0x00, 0x01, 0xE1.toByte(), (PMT_PID and 0xFF).toByte(),
        )
        withCrc(body.toByteArray())
    }

    private val pmtSection: ByteArray by lazy {
        val streamCount = if (hasAudio) 2 else 1
        val sectionLength = 9 + 5 * streamCount + 4
        val body = mutableListOf<Byte>(
            0x02, (0xB0 or (sectionLength shr 8)).toByte(), (sectionLength and 0xFF).toByte(),
            0x00, 0x01, 0xC1.toByte(), 0x00, 0x00,
            (0xE0 or ((VIDEO_PID shr 8) and 0x1F)).toByte(), (VIDEO_PID and 0xFF).toByte(),
            0xF0.toByte(), 0x00,
            0x1B, (0xE0 or ((VIDEO_PID shr 8) and 0x1F)).toByte(), (VIDEO_PID and 0xFF).toByte(),
            0xF0.toByte(), 0x00,
        )
        if (hasAudio) {
            body += listOf<Byte>(
                audioStreamType.toByte(),
                (0xE0 or ((AUDIO_PID shr 8) and 0x1F)).toByte(),
                (AUDIO_PID and 0xFF).toByte(),
                0xF0.toByte(), 0x00,
            )
        }
        withCrc(body.toByteArray())
    }

    private fun withCrc(sectionWithoutCrc: ByteArray): ByteArray {
        val crc = crc32Mpeg(sectionWithoutCrc, 0, sectionWithoutCrc.size)
        return sectionWithoutCrc + byteArrayOf(
            (crc shr 24).toByte(), (crc shr 16).toByte(), (crc shr 8).toByte(), crc.toByte(),
        )
    }

    private fun crc32Mpeg(data: ByteArray, offset: Int, length: Int): Int {
        var crc = 0xFFFFFFFF.toInt()
        for (i in offset until offset + length) {
            crc = crc xor ((data[i].toInt() and 0xFF) shl 24)
            repeat(8) {
                crc = if (crc and Int.MIN_VALUE != 0) (crc shl 1) xor 0x04C11DB7 else crc shl 1
            }
        }
        return crc
    }

    private fun writePsiPacket(pid: Int, section: ByteArray) {
        val payload = ByteArray(1 + section.size)
        payload[0] = 0x00
        section.copyInto(payload, 1)
        packetize(pid, payload, pts90 = 0L, withPcr = false)
    }

    private fun writePes(
        pid: Int,
        isVideo: Boolean,
        payload: ByteArray,
        ptsUs: Long,
        dtsUs: Long = ptsUs,
    ) {
        val base = if (baseUs >= 0) baseUs else 0L
        val pts90 = (((ptsUs - base).coerceAtLeast(0L)) * 9 / 100)
        val dts90 = (((dtsUs - base).coerceAtLeast(0L)) * 9 / 100)
        val pesLength = if (isVideo) 0 else (3 + 10 + payload.size).coerceAtMost(0xFFFF)
        pesHeaderBuf[0] = 0
        pesHeaderBuf[1] = 0
        pesHeaderBuf[2] = 1
        pesHeaderBuf[3] = (if (isVideo) 0xE0 else 0xC0).toByte()
        pesHeaderBuf[4] = ((pesLength shr 8) and 0xFF).toByte()
        pesHeaderBuf[5] = (pesLength and 0xFF).toByte()
        pesHeaderBuf[6] = 0x80.toByte()
        pesHeaderBuf[7] = 0xC0.toByte()
        pesHeaderBuf[8] = 10
        encodePtsInto(pesHeaderBuf, 9, 0x3, pts90)
        encodePtsInto(pesHeaderBuf, 14, 0x1, dts90)
        packetizeTwo(pid, pesHeaderBuf, pesHeaderBuf.size, payload, dts90, withPcr = isVideo)
    }

    private fun encodePtsInto(dst: ByteArray, offset: Int, prefix: Int, pts: Long) {
        dst[offset] = (((prefix and 0xF) shl 4) or ((((pts shr 30) and 0x7).toInt()) shl 1) or 1).toByte()
        dst[offset + 1] = ((pts shr 22) and 0xFF).toByte()
        dst[offset + 2] = ((((pts shr 15) and 0x7F).toInt() shl 1) or 1).toByte()
        dst[offset + 3] = ((pts shr 7) and 0xFF).toByte()
        dst[offset + 4] = (((pts and 0x7F).toInt() shl 1) or 1).toByte()
    }

    private fun encodePcrInto(dst: ByteArray, pts90: Long) {
        dst[0] = ((pts90 shr 25) and 0xFF).toByte()
        dst[1] = ((pts90 shr 17) and 0xFF).toByte()
        dst[2] = ((pts90 shr 9) and 0xFF).toByte()
        dst[3] = ((pts90 shr 1) and 0xFF).toByte()
        dst[4] = ((((pts90 and 0x1).toInt()) shl 7) or 0x7E).toByte()
        dst[5] = 0
    }

    private fun nextCc(pid: Int): Int {
        val value = when (pid) {
            VIDEO_PID -> videoCc
            AUDIO_PID -> audioCc
            PMT_PID -> pmtCc
            else -> patCc
        }
        val next = (value + 1) and 0x0F
        when (pid) {
            VIDEO_PID -> videoCc = next
            AUDIO_PID -> audioCc = next
            PMT_PID -> pmtCc = next
            else -> patCc = next
        }
        return value
    }

    private fun packetize(pid: Int, payload: ByteArray, pts90: Long, withPcr: Boolean) {
        packetizeTwo(pid, payload, payload.size, null, pts90, withPcr)
    }

    private fun packetizeTwo(
        pid: Int,
        head: ByteArray,
        headLen: Int,
        tail: ByteArray?,
        pts90: Long,
        withPcr: Boolean,
    ) {
        val streamOut = out ?: return
        val totalLen = headLen + (tail?.size ?: 0)
        var offset = 0
        var first = true
        val packet = packetBuf
        while (offset < totalLen) {
            val remaining = totalLen - offset
            val hasPcr = first && withPcr
            val adaptationControl: Int
            val adaptationLength: Int
            val payloadCap: Int
            if (hasPcr) {
                encodePcrInto(pcrBuf, pts90)
                adaptationControl = 3
                adaptationLength = maxOf(7, 183 - remaining)
                payloadCap = minOf(176, remaining)
            } else if (remaining >= 184) {
                adaptationControl = 1
                adaptationLength = 0
                payloadCap = 184
            } else {
                adaptationControl = 3
                adaptationLength = 183 - remaining
                payloadCap = remaining
            }
            packet[0] = 0x47
            packet[1] = (((if (first) 0x40 else 0x00) or ((pid shr 8) and 0x1F))).toByte()
            packet[2] = (pid and 0xFF).toByte()
            packet[3] = (((adaptationControl shl 4) or nextCc(pid))).toByte()
            var pos = 4
            if (adaptationControl == 3) {
                packet[pos] = adaptationLength.toByte()
                pos += 1
                val stuffEnd = 4 + 1 + adaptationLength
                if (adaptationLength > 0) {
                    packet[pos] = if (hasPcr) 0x10 else 0x00
                    pos += 1
                    if (hasPcr) {
                        System.arraycopy(pcrBuf, 0, packet, pos, 6)
                        pos += 6
                    }
                    if (pos < stuffEnd) Arrays.fill(packet, pos, stuffEnd, 0xFF.toByte())
                }
                pos = stuffEnd
            }
            val n = minOf(payloadCap, remaining)
            var copied = 0
            if (offset < headLen) {
                val takeHead = minOf(n, headLen - offset)
                System.arraycopy(head, offset, packet, pos, takeHead)
                copied += takeHead
            }
            if (copied < n && tail != null) {
                val tailOffset = maxOf(0, offset - headLen)
                System.arraycopy(tail, tailOffset, packet, pos + copied, n - copied)
            }
            streamOut.write(packet, 0, 188)
            bytesSinceFlush += 188
            offset += n
            first = false
        }
        flushOutputLocked(force = false)
    }

    private fun adtsFrame(raw: ByteArray): ByteArray {
        val frameLength = 7 + raw.size
        val header = byteArrayOf(
            0xFF.toByte(),
            0xF1.toByte(),
            (((aacProfile and 0x3) shl 6) or ((aacSampleRateIndex and 0xF) shl 2) or
                ((aacChannels shr 2) and 0x1)).toByte(),
            ((((aacChannels and 0x3) shl 6)) or ((frameLength shr 11) and 0x3)).toByte(),
            ((frameLength shr 3) and 0xFF).toByte(),
            ((((frameLength and 0x7) shl 5)) or 0x1F).toByte(),
            0xFC.toByte(),
        )
        return header + raw
    }
}
