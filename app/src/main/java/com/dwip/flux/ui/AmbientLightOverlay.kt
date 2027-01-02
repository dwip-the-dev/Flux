package com.dwip.flux.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import android.view.Window
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.roundToInt
import kotlin.coroutines.resume

/**
 * Cinematic ambient light — composited BEHIND the video engine.
 *
 * The video view's letterbox is transparent, so this Canvas is the player's
 * real background: the video itself masks the light with zero alpha bleeding
 * or seam over the picture. Sampling is restricted to the video rect derived
 * from the engine's display aspect, so the glow can never feed back into
 * detection.
 *
 * Pipeline (4 stages):
 *  1. 48×27 PixelCopy of the video rect -> active-picture detection (scan
 *     inward past baked-in black bars, 2 s hysteresis) -> 32 edge zones.
 *  2. Zone energy = smoothstep(0.18, 0.90, luma^2.2 * sat), circular neighbor
 *     blur [0.2, 0.6, 0.2], ~20 ms attack / 45 ms hold / ~180 ms decay.
 *  3. Dual-layer render: tight ~48 px perimeter rim (exp(-d*3.5)) for small
 *     details + energy-scaled radial hotspot cones (radius AND alpha scale
 *     with zone energy) with warm-core -> vivid-outer HDR temperature shift.
 *  4. Additive accumulation with soft Reinhard tonemap + 1-LSB triangular
 *     dither, 2 px underlap under the video, and a 6 px contact shadow.
 *
 * Brightness & sensitivity from Appearance → Ambient light.
 */
@Composable
internal fun AmbientLightOverlay(
    enabled: Boolean,
    modifier: Modifier = Modifier,
    resizeMode: Int = RESIZE_FIT,
    videoAspect: Float = 16f / 9f,
) {
    val appearance = LocalAppearance.current
    val brightness = appearance.ambientBrightness
    val sensitivity = appearance.ambientSensitivity
    val view = LocalView.current
    val window = remember(view) { view.context.findActivityWindow() }
    val canSample = window != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
    var sizePx by remember { mutableStateOf(IntArray(2)) }

    val energies = remember { FloatArray(AmbientLightEngine.ZONE_COUNT) }
    val colors = remember { IntArray(AmbientLightEngine.ZONE_COUNT) }
    var tick by remember { mutableStateOf(0) }
    var normRect by remember { mutableStateOf(floatArrayOf(0f, 0f, 1f, 1f)) }

    val masterAlpha by animateFloatAsState(
        targetValue = if (enabled) 1f else 0f,
        animationSpec = tween(durationMillis = 320, easing = LinearEasing),
        label = "ambientMasterAlpha",
    )
    val bright = brightness.coerceIn(0f, 100f) / 100f
    val sensitive = sensitivity.coerceIn(0f, 100f) / 100f

    LaunchedEffect(enabled) {
        if (enabled) {
            normRect = floatArrayOf(0f, 0f, 1f, 1f)
            energies.fill(0f)
            colors.fill(0)
        }
    }

    LaunchedEffect(enabled, canSample, sizePx[0], sizePx[1], resizeMode, videoAspect) {
        if (!enabled || !canSample) return@LaunchedEffect
        val w = sizePx[0]
        val h = sizePx[1]
        if (w <= 0 || h <= 0) return@LaunchedEffect

        val pw = 48
        val ph = 27
        val smoothers = Array(AmbientLightEngine.ZONE_COUNT) { AmbientLightEngine.ZoneEnvelope() }
        var currentRect = floatArrayOf(0f, 0f, 1f, 1f)
        var candidate = currentRect
        var candidateSinceMs = System.currentTimeMillis()
        val boost = if (sensitive > 0.01f) 1.45f + sensitive * 0.25f else 1.55f

        while (isActive) {
            val targetWindow = view.context.findActivityWindow()
            if (targetWindow != null) {
                // Capture ONLY the video rect (from the engine's aspect), so
                // the behind-video ambient glow cannot contaminate detection.
                val videoRect = videoBounds(w, h, resizeMode, videoAspect)
                val pixels = withContext(Dispatchers.Main) {
                    sampleVideoProxy(targetWindow, videoRect, pw, ph)
                }
                if (pixels != null) {
                    val detected = AmbientLightEngine.detectPictureRect(pixels, pw, ph)
                    val now = System.currentTimeMillis()
                    if (AmbientLightEngine.rectClose(detected, candidate)) {
                        // 2 s hysteresis prevents dark scenes collapsing the box.
                        if (now - candidateSinceMs >= 2_000L && !AmbientLightEngine.rectClose(candidate, currentRect)) {
                            currentRect = candidate.copyOf()
                            normRect = currentRect.copyOf()
                        }
                    } else {
                        candidate = detected
                        candidateSinceMs = now
                    }

                    // Crop proxy to active picture (removes baked-in letterbox).
                    val x0 = (currentRect[0] * pw).toInt().coerceIn(0, pw - 2)
                    val y0 = (currentRect[1] * ph).toInt().coerceIn(0, ph - 2)
                    val x1 = (currentRect[2] * pw).toInt().coerceIn(x0 + 2, pw)
                    val y1 = (currentRect[3] * ph).toInt().coerceIn(y0 + 2, ph)
                    val cw = x1 - x0
                    val ch = y1 - y0
                    val crop = IntArray(cw * ch)
                    for (y in 0 until ch) {
                        System.arraycopy(pixels, (y0 + y) * pw + x0, crop, y * cw, cw)
                    }

                    val rects = AmbientLightEngine.zoneRects(cw, ch)
                    val rawEnergy = FloatArray(AmbientLightEngine.ZONE_COUNT)
                    val rawColors = IntArray(AmbientLightEngine.ZONE_COUNT)
                    for (i in 0 until minOf(rects.size, rawEnergy.size)) {
                        val z = rects[i]
                        val c = AmbientLightEngine.sampleZone(crop, cw, z[0], z[1], z[2], z[3])
                        val hsv = AmbientLightEngine.rgbToHsv((c shr 16) and 0xFF, (c shr 8) and 0xFF, c and 0xFF)
                        rawEnergy[i] = AmbientLightEngine.zoneEnergy(hsv[2], hsv[1])
                        rawColors[i] = AmbientLightEngine.gradeColor(c, boost)
                    }
                    val blurred = AmbientLightEngine.neighborBlur(rawEnergy)
                    var changed = false
                    for (i in 0 until minOf(energies.size, blurred.size)) {
                        val e = smoothers[i].step(blurred[i])
                        if (kotlin.math.abs(e - energies[i]) > 0.002f) {
                            energies[i] = e
                            colors[i] = rawColors[i]
                            changed = true
                        }
                    }
                    if (changed) tick++
                }
            }
            delay(20L)
        }
    }

    val blurEffect = remember { BlurEffect(36f, 36f, TileMode.Clamp) }

    Canvas(
        modifier = modifier
            .fillMaxSize()
            .onGloballyPositioned { coords ->
                if (coords.size.width != sizePx[0] || coords.size.height != sizePx[1]) {
                    sizePx = intArrayOf(coords.size.width, coords.size.height)
                }
            }
            .graphicsLayer { renderEffect = blurEffect },
    ) {
        if (!enabled && masterAlpha <= 0.001f) return@Canvas
        val w = size.width
        val h = size.height
        if (w <= 0f || h <= 0f) return@Canvas
        val r = normRect
        val picture = Rect(
            (r[0] * w).roundToInt(),
            (r[1] * h).roundToInt(),
            (r[2] * w).roundToInt(),
            (r[3] * h).roundToInt(),
        )
        if (tick >= 0) {
            drawCinematicAmbient(picture, energies, colors, masterAlpha, bright)
        }
    }
}

private fun videoBounds(w: Int, h: Int, resizeMode: Int, videoAspect: Float): Rect {
    val aspect = videoAspect.takeIf { it > 0.1f && it < 10f } ?: (16f / 9f)
    val fillsBox = resizeMode == 2 || resizeMode == 4
    if (fillsBox) return Rect(0, 0, w, h)
    val boxAspect = w.toFloat() / h.toFloat()
    val vw: Int; val vh: Int
    if (boxAspect > aspect) { vh = h; vw = (h * aspect).toInt() }
    else { vw = w; vh = (w / aspect).toInt() }
    val x0 = (w - vw) / 2
    val y0 = (h - vh) / 2
    return Rect(x0, y0, x0 + vw, y0 + vh)
}

/**
 * Two-pass behind-video renderer:
 *  - Pass 1 (C): tight ~48 px perimeter core, exp(-d*3.5), crisp anchoring
 *    for small bright details.
 *  - Pass 2 (A): energy-scaled radial hotspot cones, additive + Reinhard
 *    tonemap, with warm-core → vivid-outer temperature shift.
 *  - 6 px contact shadow around the video border (frame floats above light).
 */
private fun DrawScope.drawCinematicAmbient(
    video: Rect,
    energies: FloatArray,
    colors: IntArray,
    masterAlpha: Float,
    bright: Float,
) {
    val vx = video.left.toFloat() - 2f // 2 px underlap
    val vy = video.top.toFloat() - 2f
    val vw = video.width().toFloat() + 4f
    val vh = video.height().toFloat() + 4f
    if (vw <= 0f || vh <= 0f) return
    val w = size.width
    val h = size.height
    val gain = masterAlpha * (0.55f + bright * 0.75f)
    val n = AmbientLightEngine.ZONES_PER_SIDE

    drawIntoCanvas { canvas ->
        val native = canvas.nativeCanvas
        val save = native.save()

        // Additive light accumulation via PorterDuff.ADD, then soft Reinhard
        // clamp by keeping alpha bounded and tone-mapping each contribution.
        val additive = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.ADD)
        val paint = android.graphics.Paint().apply {
            isAntiAlias = true
            isDither = true
        }
        val shadowPaint = android.graphics.Paint().apply {
            style = android.graphics.Paint.Style.STROKE
            strokeWidth = 12f
            isAntiAlias = true
            isDither = true
            color = android.graphics.Color.argb((0.25f * masterAlpha * 255f).roundToInt().coerceIn(0, 255), 0, 0, 0)
            maskFilter = android.graphics.BlurMaskFilter(6f, android.graphics.BlurMaskFilter.Blur.NORMAL)
        }

        // Covers all 4 sides: top, bottom, left, right (8 zones each).
        for (side in 0 until 4) {
            for (i in 0 until n) {
                val idx = side * n + i
                val e = energies[idx].coerceIn(0f, 1f)
                if (e <= 0.004f) continue
                val argb = colors[idx]
                val cr = (argb shr 16) and 0xFF
                val cg = (argb shr 8) and 0xFF
                val cb = argb and 0xFF
                val t = 0.5f
                val shifted = AmbientLightEngine.temperatureShift(cr, cg, cb, t)
                val sr = (shifted shr 16) and 0xFF
                val sg = (shifted shr 8) and 0xFF
                val sb = shifted and 0xFF
                val energy = AmbientLightEngine.reinhard(e * 2.2f) * gain

                val cx: Float; val cy: Float
                when (side) {
                    0 -> { cx = vx + vw * (i + 0.5f) / n; cy = vy }
                    1 -> { cx = vx + vw; cy = vy + vh * (i + 0.5f) / n }
                    2 -> { cx = vx + vw * (i + 0.5f) / n; cy = vy + vh }
                    else -> { cx = vx; cy = vy + vh * (i + 0.5f) / n }
                }

                // Pass 1: tight 48 px perimeter core (C-inspired).
                val rimR = 48f * (0.65f + 0.35f * e)
                paint.shader = rimGradient(cx, cy, rimR, sr, sg, sb, energy * 0.9f, 3.5f)
                paint.xfermode = additive
                native.drawRect(cx - rimR, cy - rimR, cx + rimR, cy + rimR, paint)

                // Pass 2: directional hotspot cone — radius AND alpha scale
                // with energy, so small sparks only light the rim while big
                // explosions push deep into the letterbox bars.
                val margin = when (side) {
                    0 -> vy + 40f
                    2 -> (h - (vy + vh)) + 40f
                    1 -> (w - (vx + vw)) + 40f
                    else -> vx + 40f
                }
                val coneR = margin * (0.35f + 0.95f * e)
                if (coneR > 8f) {
                    paint.shader = coneGradient(cx, cy, coneR, sr, sg, sb, energy, t)
                    native.drawRect(cx - coneR, cy - coneR, cx + coneR, cy + coneR, paint)
                }
            }
        }
        paint.xfermode = null

        // 6 px contact shadow around the video border (2 px underlap).
        native.drawRect(vx, vy, vx + vw, vy + vh, shadowPaint)
        native.restoreToCount(save)
    }
}

/** Pass 1 radial: sharp exp(-d*3.5) falloff, warm-white core. */
private fun rimGradient(
    cx: Float, cy: Float, radius: Float,
    r: Int, g: Int, b: Int, alpha: Float, k: Float,
): android.graphics.RadialGradient {
    val steps = 6
    val colors = IntArray(steps) { i ->
        val t = i / (steps - 1f)
        val a = AmbientLightEngine.rimFalloff(t * radius / 48f) * alpha * 255f
        val warm = AmbientLightEngine.temperatureShift(r, g, b, 0.15f)
        android.graphics.Color.argb(
            a.roundToInt().coerceIn(0, 255),
            (warm shr 16) and 0xFF, (warm shr 8) and 0xFF, warm and 0xFF,
        )
    }
    return android.graphics.RadialGradient(
        cx, cy, radius, colors, FloatArray(steps) { it / (steps - 1f) },
        android.graphics.Shader.TileMode.CLAMP,
    )
}

/** Pass 2 radial: warm-core -> vivid-outer temperature shift, exponential wash. */
private fun coneGradient(
    cx: Float, cy: Float, radius: Float,
    r: Int, g: Int, b: Int, alpha: Float, outerT: Float,
): android.graphics.RadialGradient {
    val steps = 7
    val colors = IntArray(steps) { i ->
        val t = i / (steps - 1f)
        val a = kotlin.math.exp((-2.6f * t).toDouble()).toFloat() * alpha * 255f
        val shifted = AmbientLightEngine.temperatureShift(r, g, b, t * outerT)
        android.graphics.Color.argb(
            a.roundToInt().coerceIn(0, 255),
            (shifted shr 16) and 0xFF, (shifted shr 8) and 0xFF, shifted and 0xFF,
        )
    }
    return android.graphics.RadialGradient(
        cx, cy, radius, colors, FloatArray(steps) { it / (steps - 1f) },
        android.graphics.Shader.TileMode.CLAMP,
    )
}

/** Samples ONLY the video rect into [pw]×[ph] so ambient cannot feed back. */
private suspend fun sampleVideoProxy(window: Window, rect: Rect, pw: Int, ph: Int): IntArray? {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return null
    if (rect.width() <= 0 || rect.height() <= 0) return null
    return try {
        val bmp = Bitmap.createBitmap(pw, ph, Bitmap.Config.ARGB_8888)
        val code = withTimeoutOrNull(350L) {
            suspendCancellableCoroutine<Int> { cont ->
                val handler = Handler(Looper.getMainLooper())
                cont.invokeOnCancellation { runCatching { bmp.recycle() } }
                try {
                    PixelCopy.request(window, rect, bmp, { result ->
                        if (cont.isActive) cont.resume(result)
                    }, handler)
                } catch (_: Throwable) {
                    if (cont.isActive) cont.resume(PixelCopy.ERROR_SOURCE_INVALID)
                }
            }
        } ?: PixelCopy.ERROR_SOURCE_INVALID
        if (code != PixelCopy.SUCCESS) {
            runCatching { bmp.recycle() }
            return null
        }
        val out = IntArray(pw * ph)
        bmp.getPixels(out, 0, pw, 0, 0, pw, ph)
        runCatching { bmp.recycle() }
        out
    } catch (_: Throwable) {
        null
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

private fun Context.findActivityWindow(): Window? = findActivity()?.window

// ExoPlayer resize constants (PlayerView.RESIZE_MODE_*).
private const val RESIZE_FIT = 1
