package com.dwip.flux.ui

import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder

/**
 * Lightweight audio analysis for the ambient-light "insane" mode:
 *  - sub-bass RMS (< 90 Hz) -> halo radius bloom (never brightness)
 *  - high-frequency RMS (> 6 kHz) -> transient shimmer (capped at 10%)
 *
 * Runs [AudioRecord] on its own thread at 30 Hz, publishing into the shared
 * [AmbientAudioState] that the overlay reads. Best-effort: on devices where
 * Mic permission is denied or the recorder cannot start, it silently no-ops
 * and the overlay simply has no audio coupling.
 *
 * NOTE: uses the microphone source; the audio is never recorded or stored —
 * only band energies are computed and discarded.
 */
internal object AmbientAudioTap {
    @Volatile
    private var running = false
    private var record: AudioRecord? = null
    private var thread: Thread? = null

    /** Start the tap (idempotent). No-op if it cannot open the mic. */
    fun start() {
        if (running) return
        running = true
        val t = Thread { loop() }.apply { isDaemon = true; name = "flux-ambient-audio" }
        thread = t
        t.start()
    }

    fun stop() {
        running = false
        runCatching { record?.stop() }
        runCatching { record?.release() }
        record = null
        thread = null
        AmbientAudioState.reset()
    }

    private fun loop() {
        val sampleRate = 44_100
        val minBuf = AudioRecord.getMinBufferSize(
            sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
        )
        if (minBuf <= 0) { running = false; return }
        val bufSize = maxOf(minBuf, 4096)
        val rec = try {
            AudioRecord(
                MediaRecorder.AudioSource.MIC,
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                bufSize,
            )
        } catch (_: Throwable) { running = false; return }
        if (rec.state != AudioRecord.STATE_INITIALIZED) {
            runCatching { rec.release() }
            running = false
            return
        }
        record = rec
        val buf = ShortArray(bufSize / 2)
        try {
            rec.startRecording()
            while (running) {
                val n = rec.read(buf, 0, buf.size)
                if (n > 0) {
                    val (sub, high) = AmbientLightEngine.bandEnergies(buf, n, sampleRate)
                    AmbientAudioState.publish(sub, high)
                }
                Thread.sleep(16)
            }
        } catch (_: Throwable) {
            // ignore: audio coupling degrades silently
        } finally {
            runCatching { rec.stop() }
            runCatching { rec.release() }
        }
    }
}

/** Shared band-energy state read by the overlay. 0..1 each. */
internal object AmbientAudioState {
    @Volatile var subBass: Float = 0f
        private set
    @Volatile var highFreq: Float = 0f
        private set

    fun publish(sub: Float, high: Float) {
        // smooth: fast attack, slower decay to avoid jitter
        subBass = subBass + (sub - subBass) * 0.35f
        highFreq = highFreq + (high - highFreq) * 0.45f
    }

    fun reset() { subBass = 0f; highFreq = 0f }
}
