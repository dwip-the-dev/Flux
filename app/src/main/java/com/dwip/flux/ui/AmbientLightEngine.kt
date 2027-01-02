package com.dwip.flux.ui

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Pure, JVM-testable core of the "insane" ambient-light pipeline. Plain
 * arithmetic on RGB ints so every stage is covered by unit tests.
 *
 * Stages:
 *  1. [Grade] — non-linear saturation boost (1.4–1.7× HSV), skin-tone
 *     saturation damping (~50% for H 10–35°), steep dark-floor curve
 *     smoothstep(0.08, 0.85) so dark space stays dead-black.
 *  2. Zone math — a perimeter ring sampled from the ACTIVE VIDEO RECT (never
 *     the black letterbox bars), peak-weighted by `sat * luma^2.2`.
 *  3. [ColorSmoother] — asymmetric temporal smoothing: fast attack (2
 *     frames), medium decay (~150 ms), and a 150 ms linear crossfade when a
 *     hard cut is detected.
 *  4. [SceneCutDetector] — global luma-jump detection (Δ > 0.35) for cuts.
 *  5. Audio-coupled numbers: sub-bass radius bloom (+8..+15%, never
 *     brightness), high-frequency shimmer capped at 10%.
 *  6. [dither] — interleaved gradient noise for the final pass (kills OLED
 *     banding).
 *  7. [upscaleToScreen] — nearest-neighbour upscale of the tiny 64×36 proxy
 *     buffer to the full viewport, replicated in Kotlin so the JVM tests can
 *     verify it without Android.
 */
internal object AmbientLightEngine {

    // --------------------------------------------------------------- grading

    /** HSV helpers. Hue 0..360°, sat 0..1, value 0..1. */
    fun rgbToHsv(r: Int, g: Int, b: Int): FloatArray {
        val rf = r / 255f; val gf = g / 255f; val bf = b / 255f
        val max = maxOf(rf, gf, bf); val min = minOf(rf, gf, bf)
        val d = max - min
        val h = when {
            d == 0f -> 0f
            max == rf -> 60f * (((gf - bf) / d) % 6f)
            max == gf -> 60f * ((bf - rf) / d + 2f)
            else -> 60f * ((rf - gf) / d + 4f)
        }.let { if (it < 0f) it + 360f else it }
        val s = if (max == 0f) 0f else d / max
        return floatArrayOf(h, s, max)
    }

    fun hsvToRgb(h: Float, s: Float, v: Float): Int {
        val hh = ((h % 360f) + 360f) % 360f
        val c = v * s
        val x = c * (1f - abs((hh / 60f) % 2f - 1f))
        val m = v - c
        val r1: Float; val g1: Float; val b1: Float
        when {
            hh < 60f -> { r1 = c; g1 = x; b1 = 0f }
            hh < 120f -> { r1 = x; g1 = c; b1 = 0f }
            hh < 180f -> { r1 = 0f; g1 = c; b1 = x }
            hh < 240f -> { r1 = 0f; g1 = x; b1 = c }
            hh < 300f -> { r1 = x; g1 = 0f; b1 = c }
            else -> { r1 = c; g1 = 0f; b1 = x }
        }
        val r = ((r1 + m) * 255f).roundToInt().coerceIn(0, 255)
        val g = ((g1 + m) * 255f).roundToInt().coerceIn(0, 255)
        val b = ((b1 + m) * 255f).roundToInt().coerceIn(0, 255)
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }

    /** True when the color reads as warm low-saturation skin (H 10–35°, S 0.20–0.65). */
    fun isSkinTone(hue: Float, sat: Float): Boolean =
        hue in 10f..35f && sat in 0.20f..0.65f

    /** Smoothstep curve. */
    fun smoothstep(edge0: Float, edge1: Float, x: Float): Float {
        val t = ((x - edge0) / (edge1 - edge0)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    /** Steep dark-floor curve: dark space (below 0.08) goes black, 0.85+ full. */
    fun darkFloor(v: Float): Float = smoothstep(0.08f, 0.85f, v)

    /** Non-linear saturation boost, damped ~50% for skin tones. */
    fun saturationBoost(sat: Float, hue: Float, boost: Float = 1.55f): Float {
        val effective = if (isSkinTone(hue, sat)) 1f + (boost - 1f) * 0.5f else boost
        return (sat * effective).coerceIn(0f, 1f)
    }

    /**
     * Grades one sampled zone color: saturation boost + dark-floor + skin
     * damping. This is the HDR punch stage.
     */
    fun gradeColor(argb: Int, boost: Float = 1.55f): Int {
        val r = (argb shr 16) and 0xFF
        val g = (argb shr 8) and 0xFF
        val b = argb and 0xFF
        val hsv = rgbToHsv(r, g, b)
        val s2 = saturationBoost(hsv[1], hsv[0], boost)
        val v2 = darkFloor(hsv[2])
        return hsvToRgb(hsv[0], s2, v2)
    }

    /** Luma 0..1 of an ARGB int. */
    fun luma(argb: Int): Float {
        val r = (argb shr 16) and 0xFF
        val g = (argb shr 8) and 0xFF
        val b = argb and 0xFF
        return (0.2126f * r + 0.7152f * g + 0.0722f * b) / 255f
    }

    /** Mean luma (0..1) of a pixel buffer — the cut detector's input. */
    fun meanLuma(pixels: IntArray): Float {
        if (pixels.isEmpty()) return 0f
        var sum = 0f
        for (p in pixels) sum += luma(p)
        return sum / pixels.size
    }

    // ---------------------------------------------------------------- zones

    /** Perimeter zone rect in picture-rect pixel coordinates. side: 0=top 1=right 2=bottom 3=left. */
    data class Zone(val side: Int, val x: Int, val y: Int, val w: Int, val h: Int)

    /**
     * Splits the ACTIVE PICTURE RECT into a ring of 16 zones (4 per side).
     * Nothing outside [left, top, right, bottom] is ever sampled — the black
     * letterbox bars are excluded so top/bottom glow comes from the video
     * edges, not from black.
     */
    fun ringZones(left: Int, top: Int, right: Int, bottom: Int): List<Zone> {
        val w = (right - left).coerceAtLeast(0)
        val h = (bottom - top).coerceAtLeast(0)
        val out = ArrayList<Zone>(16)
        if (w < 8 || h < 8) return out
        val zw = (w / 4).coerceAtLeast(2)
        val zh = (h / 4).coerceAtLeast(2)
        val d = maxOf(2, minOf(zw, zh) / 2)
        for (i in 0 until 4) {
            val tx = left + i * zw
            val tw = if (i == 3) right - tx else zw
            out += Zone(0, tx, top, tw, d)
            out += Zone(2, tx, bottom - d, tw, d)
            val ly = top + i * zh
            val lh = if (i == 3) bottom - ly else zh
            out += Zone(3, left, ly, d, lh)
            out += Zone(1, right - d, ly, d, lh)
        }
        return out
    }

    /**
     * Peak-weighted average of one zone from [pixels] (row-major ARGB,
     * [stride] wide). Weight = sat * luma^2.2, so a bright saturated highlight
     * dominates over dark background (uniform averaging turns a lightsaber
     * into muddy beige).
     */
    fun sampleZone(pixels: IntArray, stride: Int, zone: Zone): Int {
        var sr = 0.0; var sg = 0.0; var sb = 0.0; var sw = 0.0
        val x0 = zone.x.coerceAtLeast(0)
        val x1 = (zone.x + zone.w).coerceAtMost(stride)
        var y = zone.y.coerceAtLeast(0)
        val yEnd = zone.y + zone.h
        while (y < yEnd) {
            val row = y * stride
            var x = x0
            while (x < x1) {
                val p = pixels[row + x]
                val r = (p shr 16) and 0xFF
                val g = (p shr 8) and 0xFF
                val b = p and 0xFF
                val maxC = maxOf(r, g, b) / 255.0
                val minC = minOf(r, g, b) / 255.0
                val sat = if (maxC > 0.0) (maxC - minC) / maxC else 0.0
                val l = (0.2126 * r + 0.7152 * g + 0.0722 * b) / 255.0
                val wt = sat * l.pow(2.2)
                sr += r * wt; sg += g * wt; sb += b * wt; sw += wt
                x++
            }
            y++
        }
        if (sw <= 1e-9) return 0
        val r = (sr / sw).coerceIn(0.0, 255.0).toInt()
        val g = (sg / sw).coerceIn(0.0, 255.0).toInt()
        val b = (sb / sw).coerceIn(0.0, 255.0).toInt()
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }

    // -------------------------------------------------------------- temporal

    /**
     * Asymmetric temporal smoother:
     *  - attack: 2 frames (spike pops in ~16–33 ms)
     *  - decay: ~5 frames (~150 ms at 30 fps)
     *  - [blendCut]: a hard cut starts a ~150 ms linear crossfade instead.
     */
    class ColorSmoother(
        private val attackFrames: Int = 2,
        private val decayFrames: Int = 5,
        private val cutBlendFrames: Int = 5,
    ) {
        private var sr = 0f; private var sg = 0f; private var sb = 0f
        private var initialized = false
        private var cutCounter = 0
        private var fromR = 0f; private var fromG = 0f; private var fromB = 0f
        private var toR = 0f; private var toG = 0f; private var toB = 0f

        fun step(target: Int, cut: Boolean = false): Int {
            val tr = ((target shr 16) and 0xFF).toFloat()
            val tg = ((target shr 8) and 0xFF).toFloat()
            val tb = (target and 0xFF).toFloat()
            if (!initialized) {
                sr = tr; sg = tg; sb = tb; initialized = true
                return target
            }
            if (cut) {
                fromR = sr; fromG = sg; fromB = sb
                toR = tr; toG = tg; toB = tb
                cutCounter = cutBlendFrames
            }
            if (cutCounter > 0) {
                val t = 1f - cutCounter.toFloat() / cutBlendFrames
                sr = fromR + (toR - fromR) * t
                sg = fromG + (toG - fromG) * t
                sb = fromB + (toB - fromB) * t
                cutCounter--
            } else {
                val up = tr > sr || tg > sg || tb > sb
                val k = if (up) 1f / attackFrames else 1f / decayFrames
                sr += (tr - sr) * k
                sg += (tg - sg) * k
                sb += (tb - sb) * k
            }
            val r = sr.roundToInt().coerceIn(0, 255)
            val g = sg.roundToInt().coerceIn(0, 255)
            val b = sb.roundToInt().coerceIn(0, 255)
            return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        }

        fun reset() { initialized = false; cutCounter = 0 }
    }

    /** Hard-cut: a global luma jump beyond the threshold is a cut. */
    fun isSceneCut(prevLuma: Float, curLuma: Float, threshold: Float = 0.35f): Boolean =
        abs(curLuma - prevLuma) > threshold

    /** Hard-cut detector: a global luma jump Δ > 0.35 is a cut. */
    class SceneCutDetector(private val threshold: Float = 0.35f) {
        private var frames = 0
        private var prev = 0f
        fun update(luma: Float): Boolean {
            frames++
            val isCut = frames > 1 && isSceneCut(prev, luma, threshold)
            prev = luma
            return isCut
        }
        fun reset() { frames = 0; prev = 0f }
    }

    /**
     * Optical flow ("momentum bleed"): a 16×9 block grid of luma is compared
     * with the previous frame; each block returns a small drift vector
     * (dx, dy) in -1..1. Edge cones drift along these vectors.
     */
    fun opticalFlow(prev: FloatArray, cur: FloatArray, cols: Int, rows: Int): FloatArray {
        val n = cols * rows
        val out = FloatArray(n * 2)
        for (i in 0 until n) {
            val d = cur[i] - prev[i]
            val dx = (i % cols) / maxOf(1, cols - 1).toFloat() - 0.5f
            val dy = (i / cols) / maxOf(1, rows - 1).toFloat() - 0.5f
            out[i * 2] = dx * d
            out[i * 2 + 1] = dy * d
        }
        return out
    }

    // ---------------------------------------------------------------- audio

    /** Sub-bass bloom (0..1 RMS) -> halo radius scale +8..+15%, never brightness. */
    fun subBassRadiusScale(subBass: Float): Float =
        1f + 0.08f + 0.07f * subBass.coerceIn(0f, 1f)

    /** High-frequency transient shimmer, capped at 10%. Needs edge luma + HF spike. */
    fun transientShimmer(edgeLuma: Float, highFreq: Float): Float =
        ((edgeLuma * highFreq).coerceIn(0f, 1f) * 0.10f).coerceAtMost(0.10f)

    // --------------------------------------------------------------- render

    /** Exponential atmospheric falloff. */
    fun falloff(dist: Float, k: Float): Float = exp((-dist * k).toDouble()).toFloat()

    /** Anamorphic horizontal stretch: horizontal cones are 1.5× wider. */
    const val HORIZONTAL_STRETCH = 1.5f
    /** Top/bottom cones tuck tighter (1.35×) so subtitles never fight the glow. */
    const val VERTICAL_TUCK = 1.35f

    /**
     * Audio band energies (one-pole filters on PCM16 mono):
     *  - lowPass: below ~90 Hz (sub-bass) -> RMS energy 0..1
     *  - highPass: above ~6 kHz -> RMS energy 0..1
     * Pure arithmetic so JVM tests can verify the band separation.
     */
    fun bandEnergies(pcm: ShortArray, n: Int, sampleRate: Int): Pair<Float, Float> {
        if (n <= 0 || sampleRate <= 0) return 0f to 0f
        val lpAlpha = 1f - kotlin.math.exp((-2.0 * Math.PI * 90.0 / sampleRate).toFloat())
        val hpAlpha = 1f - kotlin.math.exp((-2.0 * Math.PI * 6000.0 / sampleRate).toFloat())
        var lp = 0f
        var hpState = 0f
        var subSum = 0f
        var highSum = 0f
        val count = minOf(n, pcm.size)
        for (i in 0 until count) {
            val x = pcm[i] / 32768f
            lp += lpAlpha * (x - lp)                       // sub-bass (one-pole LP)
            hpState += hpAlpha * (x - hpState)             // full-band LP
            val high = x - hpState                         // residual = high-pass
            subSum += lp * lp
            highSum += high * high
        }
        val subRms = kotlin.math.sqrt(subSum / count).coerceIn(0f, 1f)
        val highRms = kotlin.math.sqrt(highSum / count).coerceIn(0f, 1f)
        // scale for perceptual 0..1: typical sub RMS ~0.03–0.2, HF much lower
        return (subRms * 4f).coerceIn(0f, 1f) to (highRms * 8f).coerceIn(0f, 1f)
    }

    /** Interleaved gradient noise for dithering (~±1 LSB). */
    fun dither(x: Int, y: Int, frame: Int): Int {
        val v = (x * 13 + y * 7 + frame * 11) and 0xFF
        return v - 128
    }

    /**
     * Nearest-neighbour upscale of a [sw]×[sh] proxy buffer into a full
     * [dw]×[dh] buffer — the "downsample first" pipeline step, pure Kotlin so
     * JVM tests cover it.
     */
    fun upscaleToScreen(src: IntArray, sw: Int, sh: Int, dw: Int, dh: Int): IntArray {
        val out = IntArray(dw * dh)
        if (sw <= 0 || sh <= 0 || dw <= 0 || dh <= 0) return out
        for (y in 0 until dh) {
            val sy = (y * sh / dh).coerceIn(0, sh - 1)
            val sRow = sy * sw
            val dRow = y * dw
            for (x in 0 until dw) {
                val sx = (x * sw / dw).coerceIn(0, sw - 1)
                out[dRow + x] = src[sRow + sx]
            }
        }
        return out
    }
}
