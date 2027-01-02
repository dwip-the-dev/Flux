package com.dwip.flux.ui

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Pure, JVM-testable core of the cinematic ambient-light pipeline:
 *  32 edge-zone sampling, dark gating, circular neighbor blur,
 *  asymmetric attack/peak-hold/decay envelope, HDR grade,
 *  additive Reinhard tonemapping, and OLED dithering.
 */
internal object AmbientLightEngine {

    const val ZONES_PER_SIDE = 8
    const val ZONE_COUNT = ZONES_PER_SIDE * 4
    const val DARK_GATE = 0.18f
    const val PEAK_LUMA = 0.90f

    /** HSV helpers (hue 0..360, sat/val 0..1). */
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
        val (r1, g1, b1) = when {
            hh < 60f -> Triple(c, x, 0f)
            hh < 120f -> Triple(x, c, 0f)
            hh < 180f -> Triple(0f, c, x)
            hh < 240f -> Triple(0f, x, c)
            hh < 300f -> Triple(x, 0f, c)
            else -> Triple(c, 0f, x)
        }
        val r = ((r1 + m) * 255f).roundToInt().coerceIn(0, 255)
        val g = ((g1 + m) * 255f).roundToInt().coerceIn(0, 255)
        val b = ((b1 + m) * 255f).roundToInt().coerceIn(0, 255)
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }

    /** Warm low-saturation skin (H 10–35°, S 0.20–0.65) is damped ~50%. */
    fun isSkinTone(hue: Float, sat: Float): Boolean =
        hue in 10f..35f && sat in 0.20f..0.65f

    fun smoothstep(e0: Float, e1: Float, x: Float): Float {
        val t = ((x - e0) / (e1 - e0)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    /**
     * Zone energy: blackbody-weighted luma + saturation, dark-gated at 0.18.
     * `luma^2.2 * sat` alone is < 0.18 for nearly every real frame (even a
     * bright room), so it gated ALL ambient light off; the blended signal
     * keeps dark scenes at zero while letting normal scenes emit a soft glow
     * and bright saturated highlights spike to full bloom.
     */
    fun zoneEnergy(luma: Float, sat: Float): Float {
        val l = luma.coerceIn(0f, 1f)
        val s = sat.coerceIn(0f, 1f)
        val signal = (0.62f * l + 0.38f * s) * (0.55f + 0.45f * l.pow(1.5f))
        return smoothstep(DARK_GATE, PEAK_LUMA, signal)
    }

    /** HDR grade: saturation boost, skin damping, steep dark floor. */
    fun gradeColor(argb: Int, boost: Float = 1.55f): Int {
        val r = (argb shr 16) and 0xFF
        val g = (argb shr 8) and 0xFF
        val b = argb and 0xFF
        val hsv = rgbToHsv(r, g, b)
        val skin = isSkinTone(hsv[0], hsv[1])
        // Skin tones never get neon: damp their saturation boost by ~50% and
        // cap at the original saturation, while cyans/reds/greens/golds rip.
        val effective = if (skin) 1f + (boost - 1f) * 0.5f else boost
        val s = if (skin) minOf(hsv[1] * effective, hsv[1] * 0.95f).coerceIn(0f, 1f)
                else (hsv[1] * effective).coerceIn(0f, 1f)
        val v = smoothstep(0.06f, 0.85f, hsv[2])
        return hsvToRgb(hsv[0], s, v)
    }

    /** Luma 0..1 of an ARGB int. */
    fun luma(argb: Int): Float {
        val r = (argb shr 16) and 0xFF
        val g = (argb shr 8) and 0xFF
        val b = argb and 0xFF
        return (0.2126f * r + 0.7152f * g + 0.0722f * b) / 255f
    }

    /** Peak-weighted average color of a zone rect in [pixels] (row-major ARGB). */
    fun sampleZone(pixels: IntArray, stride: Int, x: Int, y: Int, w: Int, h: Int): Int {
        var sr = 0.0; var sg = 0.0; var sb = 0.0; var sw = 0.0
        val x0 = x.coerceAtLeast(0); val x1 = (x + w).coerceAtMost(stride)
        val y0 = y.coerceAtLeast(0); val y1 = (y + h).coerceAtLeast(y0)
        for (py in y0 until y1) {
            val row = py * stride
            for (px in x0 until x1) {
                val p = pixels[row + px]
                val r = (p shr 16) and 0xFF
                val g = (p shr 8) and 0xFF
                val b = p and 0xFF
                val maxC = maxOf(r, g, b) / 255.0
                val minC = minOf(r, g, b) / 255.0
                val sat = if (maxC > 0.0) (maxC - minC) / maxC else 0.0
                val l = (0.2126 * r + 0.7152 * g + 0.0722 * b) / 255.0
                val wt = sat * l.pow(2.2)
                sr += r * wt; sg += g * wt; sb += b * wt; sw += wt
            }
        }
        if (sw <= 1e-9) return 0
        val r = (sr / sw).coerceIn(0.0, 255.0).toInt()
        val g = (sg / sw).coerceIn(0.0, 255.0).toInt()
        val b = (sb / sw).coerceIn(0.0, 255.0).toInt()
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }

    /** Circular 3-tap neighbor blur [0.2, 0.6, 0.2] per side (eliminates scallops). */
    fun neighborBlur(energies: FloatArray): FloatArray {
        val n = energies.size
        val out = FloatArray(n)
        val perSide = n / 4
        for (side in 0 until 4) {
            val base = side * perSide
            for (i in 0 until perSide) {
                val l = energies[base + (i - 1 + perSide) % perSide]
                val c = energies[base + i]
                val r = energies[base + (i + 1) % perSide]
                out[base + i] = 0.2f * l + 0.6f * c + 0.2f * r
            }
        }
        return out
    }

    /**
     * Asymmetric envelope: ~20 ms attack (1 frame at 50 fps),
     * 45 ms peak hold, ~180 ms exponential decay.
     */
    class ZoneEnvelope(
        private val attack: Float = 0.55f,
        private val holdFrames: Int = 2,
        private val decay: Float = 0.16f,
    ) {
        private var value = 0f
        private var hold = 0

        fun step(target: Float): Float {
            if (target >= value) {
                // ~20 ms attack: snap up immediately on a flash/explosion.
                value += (target - value) * attack
                hold = holdFrames
            } else if (hold > 0) {
                // ~45 ms peak hold: explosions illuminate dust/smoke briefly.
                hold--
            } else {
                // ~180 ms exponential decay toward the new (lower) target.
                value += (target - value) * decay
            }
            return value.coerceIn(0f, 1f)
        }

        fun reset() { value = 0f; hold = 0 }
    }

    /** Soft Reinhard tonemap for additive light accumulation: c / (1 + c). */
    fun reinhard(c: Float): Float = (c / (1f + c.coerceAtLeast(0f))).coerceIn(0f, 1f)

    /**
     * Blackbody/HDR temperature shift: nearest the bezel (t=0) the hot core
     * desaturates toward warm white-gold, while the outer falloff (t=1)
     * shifts toward a hyper-saturated vivid hue.
     */
    fun temperatureShift(r: Int, g: Int, b: Int, t: Float): Int {
        val hsv = rgbToHsv(r, g, b)
        val coreS = (hsv[1] * (1f - 0.35f * (1f - t))).coerceIn(0f, 1f)
        val coreV = (hsv[2] + (1f - hsv[2]) * 0.22f * (1f - t)).coerceIn(0f, 1f)
        val outerS = (hsv[1] * (1f + 0.30f * t)).coerceIn(0f, 1f)
        val s = coreS * (1f - t) + outerS * t
        val v = coreV * (1f - t) + hsv[2] * t
        return hsvToRgb(hsv[0], s, v)
    }

    /** Pass-1 tight perimeter core falloff: exp(-d * 3.5). */
    fun rimFalloff(distancePx: Float): Float = exp((-3.5f * distancePx).toDouble()).toFloat()

    /** Triangular dither (~±1/255 LSB) to kill OLED banding. */
    fun dither(x: Int, y: Int, frame: Int): Int {
        val a = ((x * 13 + y * 7 + frame * 11) and 0xFF) / 255f
        val b = ((x * 7 + y * 17 + frame * 3) and 0xFF) / 255f
        return (((a - b) * 255f).roundToInt()).coerceIn(-1, 1)
    }

    /** Detects the active picture rect in a proxy excluding baked-in letterbox. */
    fun detectPictureRect(pixels: IntArray, w: Int, h: Int, threshold: Int = 18): FloatArray {
        if (pixels.size < w * h || w < 8 || h < 8) return floatArrayOf(0f, 0f, 1f, 1f)
        val rowLit = IntArray(h); val colLit = IntArray(w)
        for (y in 0 until h) {
            var lit = 0
            val row = y * w
            for (x in 0 until w) {
                val p = pixels[row + x]
                if (maxOf((p shr 16) and 0xFF, (p shr 8) and 0xFF, p and 0xFF) > threshold) {
                    lit++; colLit[x]++
                }
            }
            rowLit[y] = lit
        }
        val rows = longestRun(rowLit, (w / 3).coerceAtLeast(2))
        val cols = longestRun(colLit, (h / 3).coerceAtLeast(2))
        if (rows[2] < 3 || cols[2] < 3) return floatArrayOf(0f, 0f, 1f, 1f)
        return floatArrayOf(
            (cols[0].toFloat() / w).coerceIn(0f, 0.95f),
            (rows[0].toFloat() / h).coerceIn(0f, 0.95f),
            ((cols[1] + 1).toFloat() / w).coerceIn(0.05f, 1f),
            ((rows[1] + 1).toFloat() / h).coerceIn(0.05f, 1f),
        )
    }

    private fun longestRun(counts: IntArray, threshold: Int): IntArray {
        var bestStart = 0; var bestLen = 0; var i = 0
        while (i < counts.size) {
            if (counts[i] >= threshold) {
                val s0 = i
                while (i < counts.size && counts[i] >= threshold) i++
                if (i - s0 > bestLen) { bestLen = i - s0; bestStart = s0 }
            } else i++
        }
        return intArrayOf(bestStart, bestStart + bestLen - 1, bestLen)
    }

    fun rectClose(a: FloatArray, b: FloatArray, tol: Float = 0.02f): Boolean =
        abs(a[0] - b[0]) < tol && abs(a[1] - b[1]) < tol &&
            abs(a[2] - b[2]) < tol && abs(a[3] - b[3]) < tol

    /** 32 zone rectangles (8 per side, thin perimeter band) in picture coords. */
    fun zoneRects(w: Int, h: Int): List<IntArray> {
        // x, y, w, h, side (0=top 1=right 2=bottom 3=left)
        val out = ArrayList<IntArray>(ZONE_COUNT)
        if (w < 8 || h < 8) return out
        val band = maxOf(2, minOf(w, h) / 10)
        val zw = maxOf(1, w / ZONES_PER_SIDE)
        val zh = maxOf(1, h / ZONES_PER_SIDE)
        for (i in 0 until ZONES_PER_SIDE) {
            val tx = i * zw; val tw = if (i == ZONES_PER_SIDE - 1) w - tx else zw
            val ly = i * zh; val lh = if (i == ZONES_PER_SIDE - 1) h - ly else zh
            out += intArrayOf(tx, 0, tw, band, 0)
            out += intArrayOf(tx, h - band, tw, band, 2)
            out += intArrayOf(0, ly, band, lh, 3)
            out += intArrayOf(w - band, ly, band, lh, 1)
        }
        return out
    }

    /** Unused helper retained for potential distance-based falloff tuning. */
    fun distance(ax: Float, ay: Float, bx: Float, by: Float): Float {
        val dx = ax - bx; val dy = ay - by
        return sqrt(dx * dx + dy * dy)
    }
}
