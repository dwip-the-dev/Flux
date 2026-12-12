package com.dwip.flux.data

import android.content.Context
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OnnxValue
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import java.nio.FloatBuffer
import java.nio.LongBuffer
import kotlin.math.min

/**
 * Defensive ONNX Runtime wrapper around the Silero VAD model
 * (`assets/models/silero_vad.onnx`, snakers4/silero-vad).
 *
 * ML-grade speech probabilities for 16kHz mono PCM, one per 512-sample window
 * (32ms). Following upstream Silero's ONNX wrapper, each window fed to the model is
 * the previous window's last [CONTEXT_SIZE] samples prepended to the new
 * [WINDOW_SIZE] samples (a [1, 576] tensor), the recurrent state tensor
 * [2, 1, 128] is threaded across windows, and `sr` is the scalar 16000.
 *
 * Every entry point is fully defensive: session loading is lazy and done inside
 * runCatching, and any failure at any stage (missing asset, missing native lib,
 * bad tensor, inference error, unexpected output shape) returns null so the caller
 * (AutoSubSyncEngine) falls back to its DSP VAD bins unchanged. [reset] must be
 * called between independent clips; state otherwise carries across calls.
 */
class SileroVadEngine(context: Context) {

    private val appContext: Context = context.applicationContext

    @Volatile
    private var session: OrtSession? = null

    @Volatile
    private var sessionOptions: OrtSession.SessionOptions? = null

    private var loadAttempted = false

    private val stateLock = Any()

    /** Recurrent state [2, 1, 128], carried across windows within a clip. */
    private var state = FloatArray(STATE_SIZE)

    /** Last [CONTEXT_SIZE] samples of the previous window, prepended to the next. */
    private var contextTail = FloatArray(CONTEXT_SIZE)

    /** Zeroes recurrent state and context so the next clip starts clean. Never throws. */
    fun reset() {
        synchronized(stateLock) {
            state = FloatArray(STATE_SIZE)
            contextTail = FloatArray(CONTEXT_SIZE)
        }
    }

    /** Releases the native session/options if loaded. The engine may be reused afterwards. */
    fun close() {
        synchronized(this) {
            runCatching { session?.close() }
            runCatching { sessionOptions?.close() }
            session = null
            sessionOptions = null
            loadAttempted = false
        }
    }

    /**
     * Per-window speech probabilities for [samples16kMono] (16kHz mono, nominally
     * in [-1, 1]), one value in [0, 1] per 512-sample window; a trailing partial
     * window is zero-padded. Returns null on any failure (caller falls back to DSP).
     */
    fun speechProbabilities(samples16kMono: FloatArray): FloatArray? =
        runClip(samples16kMono, resetFirst = false)

    /**
     * Like [speechProbabilities] but resets recurrent state first, atomically
     * under the same lock that runs inference. Safe to share one engine
     * across concurrent/subsequent clips: a separate [reset] call cannot
     * interleave with another thread's inference and corrupt its state.
     */
    fun processClip(samples16kMono: FloatArray): FloatArray? =
        runClip(samples16kMono, resetFirst = true)

    private fun runClip(samples16kMono: FloatArray, resetFirst: Boolean): FloatArray? {
        if (samples16kMono.isEmpty() || samples16kMono.size > MAX_SAMPLES) return null
        val sess = ensureSession() ?: return null
        return try {
            val env = OrtEnvironment.getEnvironment()
            synchronized(stateLock) {
                if (resetFirst) {
                    state = FloatArray(STATE_SIZE)
                    contextTail = FloatArray(CONTEXT_SIZE)
                }
                val numWindows = (samples16kMono.size + WINDOW_SIZE - 1) / WINDOW_SIZE
                val probabilities = FloatArray(numWindows)
                for (window in 0 until numWindows) {
                    probabilities[window] = runWindow(sess, env, samples16kMono, window)
                }
                probabilities
            }
        } catch (_: Throwable) {
            // Throwable, not just Exception: a missing native library surfaces as
            // UnsatisfiedLinkError (an Error) and must also degrade to DSP bins.
            null
        }
    }

    /** Runs one window; updates [state]/[contextTail]. Throws on any unexpected output. */
    private fun runWindow(
        sess: OrtSession,
        env: OrtEnvironment,
        samples16kMono: FloatArray,
        windowIndex: Int,
    ): Float {
        val start = windowIndex * WINDOW_SIZE
        val input = FloatArray(CONTEXT_SIZE + WINDOW_SIZE)
        System.arraycopy(contextTail, 0, input, 0, CONTEXT_SIZE)
        val available = min(WINDOW_SIZE, samples16kMono.size - start)
        if (available > 0) {
            System.arraycopy(samples16kMono, start, input, CONTEXT_SIZE, available)
        }

        // Tensors are created inside the try so a failure creating a later
        // tensor still closes the earlier ones (previously leaked).
        var inputTensor: OnnxTensor? = null
        var stateTensor: OnnxTensor? = null
        var srTensor: OnnxTensor? = null
        try {
            inputTensor = OnnxTensor.createTensor(
                env,
                FloatBuffer.wrap(input),
                longArrayOf(1L, (CONTEXT_SIZE + WINDOW_SIZE).toLong()),
            )
            stateTensor = OnnxTensor.createTensor(
                env,
                FloatBuffer.wrap(state),
                longArrayOf(2L, 1L, 128L),
            )
            srTensor = OnnxTensor.createTensor(
                env,
                LongBuffer.wrap(longArrayOf(SAMPLE_RATE.toLong())),
                longArrayOf(),
            )
            var probability = 0f
            var nextState: FloatArray? = null
            sess.run(
                mapOf(
                    INPUT_NAME to inputTensor!!,
                    STATE_NAME to stateTensor!!,
                    SR_NAME to srTensor!!,
                ),
            ).use { results ->
                val output = extractFloats(outputValue(results, OUTPUT_NAME))
                    ?: throw IllegalStateException("Silero output missing/unexpected")
                val returnedState = extractFloats(outputValue(results, STATE_OUT_NAME))
                    ?: throw IllegalStateException("Silero stateN missing/unexpected")
                if (output.isEmpty() || returnedState.size != STATE_SIZE) {
                    throw IllegalStateException("Silero output shape unexpected")
                }
                probability = output[0]
                nextState = returnedState
            }
            state = nextState ?: throw IllegalStateException("Silero state not captured")
            // Tail of the combined buffer becomes the next window's context.
            System.arraycopy(input, WINDOW_SIZE, contextTail, 0, CONTEXT_SIZE)
            return probability.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0f
        } finally {
            runCatching { inputTensor?.close() }
            runCatching { stateTensor?.close() }
            runCatching { srTensor?.close() }
        }
    }

    /** Named output of a session Result, or null if the name is absent. */
    private fun outputValue(results: OrtSession.Result, name: String): OnnxValue? {
        val optional = results.get(name)
        return if (optional.isPresent) optional.get() else null
    }

    /**
     * Copies a float tensor's values out before its owning Result is closed.
     * Prefers [OnnxTensor.getFloatBuffer]; falls back to flattening [OnnxValue.getValue].
     */
    private fun extractFloats(value: OnnxValue?): FloatArray? {
        if (value == null) return null
        val tensor = value as? OnnxTensor
        val buffer = runCatching { tensor?.floatBuffer }.getOrNull()
        if (buffer != null && buffer.remaining() > 0) {
            val copy = FloatArray(buffer.remaining())
            buffer.get(copy)
            return copy
        }
        val raw = runCatching { value.value }.getOrNull() ?: return null
        val flattened = mutableListOf<Float>()
        fun flatten(node: Any?) {
            when (node) {
                is Number -> flattened += node.toFloat()
                is Array<*> -> node.forEach { flatten(it) }
                is FloatArray -> node.forEach { flattened += it }
                is DoubleArray -> node.forEach { flattened += it.toFloat() }
                is IntArray -> node.forEach { flattened += it.toFloat() }
                is LongArray -> node.forEach { flattened += it.toFloat() }
            }
        }
        flatten(raw)
        if (flattened.isEmpty()) return null
        return FloatArray(flattened.size) { flattened[it] }
    }

    /**
     * Lazily loads the model from assets once. Returns null (and never retries after a
     * failed attempt, until [close]) if the asset/native runtime is unavailable.
     */
    private fun ensureSession(): OrtSession? {
        session?.let { return it }
        synchronized(this) {
            if (session == null && !loadAttempted) {
                loadAttempted = true
                runCatching {
                    val env = OrtEnvironment.getEnvironment()
                    val options = OrtSession.SessionOptions().apply {
                        setIntraOpNumThreads(1)
                        setInterOpNumThreads(1)
                    }
                    try {
                        // onnxruntime-android 1.20.0 has no createSession(InputStream, ...)
                        // overload; the verified byte[] overload is used instead.
                        val modelBytes = appContext.assets.open(MODEL_ASSET).use { it.readBytes() }
                        require(modelBytes.isNotEmpty()) { "Empty Silero model asset" }
                        val created = env.createSession(modelBytes, options)
                        sessionOptions = options
                        session = created
                        created
                    } catch (t: Throwable) {
                        // SessionOptions owns native memory; close it on any
                        // failure before it is handed to a session.
                        runCatching { options.close() }
                        throw t
                    }
                }.getOrNull()
            }
        }
        return session
    }

    companion object {
        const val MODEL_ASSET = "models/silero_vad.onnx"
        const val SAMPLE_RATE = 16_000
        const val WINDOW_SIZE = 512
        const val CONTEXT_SIZE = 64
        const val STATE_SIZE = 2 * 1 * 128

        /** Reject absurd clips (callers pass ~12-16s chunks) instead of allocating/running unbounded windows. */
        const val MAX_SAMPLES = 16_000 * 180

        private const val INPUT_NAME = "input"
        private const val STATE_NAME = "state"
        private const val SR_NAME = "sr"
        private const val OUTPUT_NAME = "output"
        private const val STATE_OUT_NAME = "stateN"
    }
}
