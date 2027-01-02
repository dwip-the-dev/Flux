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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.roundToInt
import kotlin.coroutines.resume

/**
 * Ambient light — real ambilight, not a blurred copy of the video.
 *
 * Pipeline (all four edges: top, bottom, left, right):
 *  1. Capture a tiny 96×54 proxy of the whole player via PixelCopy.
 *  2. Detect the ACTUAL visible picture bounds (streams bake black letterbox
 *     bars into the frame, so the coded aspect cannot be trusted). A candidate
 *     rect is committed only after 8 stable frames (~260 ms) — no flicker.
 *  3. Sample ONLY a thin perimeter band inside that rect (16 zones, 4 per
 *     side) — never the centre of the picture, so small objects in the frame
 *     cannot be recognized in the glow.
 *  4. HDR-grade each zone color (vibrancy boost, skin-tone damping, dark floor).
 *  5. Smooth temporally with fast attack / ~200 ms decay, plus a 150 ms linear
 *     crossfade on hard scene cuts (luma jump > 0.35) so colors flow smoothly
 *     instead of jumping around.
 *  6. Project each zone as a broad anisotropic radial light cone extending
 *     from the picture edge into the letterbox, blended together under a wide
 *     blur — no shapes, just flowing colored light filling the whole player
 *     background.
 */
@Composable
internal fun AmbientLightOverlay(
    enabled: Boolean,
    modifier: Modifier = Modifier,
) {
    val appearance = LocalAppearance.current
    val sensitivity = appearance.ambientSensitivity
    val brightness = appearance.ambientBrightness
    val view = LocalView.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val window = remember(view) { view.context.findActivityWindow() }
    val canSample = window != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
    var sizePx by remember { mutableStateOf(IntArray(2)) }

    val zones = remember { IntArray(16) }
    var zoneTick by remember { mutableStateOf(0) }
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
            zones.fill(0)
        }
    }

    LaunchedEffect(enabled, canSample, sizePx[0], sizePx[1]) {
        if (!enabled || !canSample) return@LaunchedEffect
        val w = sizePx[0]
        val h = sizePx[1]
        if (w <= 0 || h <= 0) return@LaunchedEffect

        val pw = 96
        val ph = 54
        var currentRect = floatArrayOf(0f, 0f, 1f, 1f)
        var candidate = currentRect
        var candidateFrames = 0
        val smoothers = Array(16) { AmbientLightEngine.ColorSmoother(attackFrames = 3, decayFrames = 7, cutBlendFrames = 5) }
        val cutDetector = AmbientLightEngine.SceneCutDetector(0.35f)

        while (isActive) {
            if (lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                val targetWindow = view.context.findActivityWindow()
                if (targetWindow != null) {
                    val pixels = withContext(Dispatchers.Main) {
                        sampleProxy(targetWindow, pw, ph)
                    }
                    if (pixels != null) {
                        val detected = detectPictureRect(pixels, pw, ph)
                        if (rectClose(detected, candidate)) candidateFrames++
                        else { candidate = detected; candidateFrames = 1 }
                        if (candidateFrames >= 8 && !rectClose(candidate, currentRect)) {
                            currentRect = candidate.copyOf()
                            normRect = currentRect.copyOf()
                        }

                        // Crop proxy to the detected picture, then sample the
                        // thin perimeter edge ring only.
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

                        val ring = AmbientLightEngine.ringZones(0, 0, cw, ch)
                        // Scene-cut detection on the picture's mean luma.
                        val isCut = cutDetector.update(AmbientLightEngine.meanLuma(crop))
                        val boost = if (sensitive > 0.01f) 1.45f + sensitive * 0.25f else 1.55f
                        var changed = false
                        for (i in 0 until minOf(zones.size, ring.size)) {
                            val raw = AmbientLightEngine.sampleZone(crop, cw, ring[i])
                            val graded = AmbientLightEngine.gradeColor(raw, boost)
                            val next = smoothers[i].step(graded, cut = isCut)
                            if (next != zones[i]) { zones[i] = next; changed = true }
                        }
                        if (changed) zoneTick++
                    }
                }
            }
            delay(33L)
        }
    }

    val blurEffect = remember { BlurEffect(48f, 48f, TileMode.Clamp) }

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
        // zoneTick is read to trigger redraw on zone updates
        if (zoneTick >= 0) {
            drawAmbientCones(picture, zones, masterAlpha, bright)
        }
    }
}

/**
 * Broad anisotropic light cones from the 16 perimeter zones, drawn under a
 * wide blur. Only edge colors are projected — small objects in the frame are
 * averaged into broad gradients and cannot be identified.
 */
private fun DrawScope.drawAmbientCones(
    video: Rect,
    zones: IntArray,
    masterAlpha: Float,
    bright: Float,
) {
    val vx = video.left.toFloat()
    val vy = video.top.toFloat()
    val vw = video.width().toFloat()
    val vh = video.height().toFloat()
    if (vw <= 0f || vh <= 0f) return
    val w = size.width
    val h = size.height
    val baseAlpha = masterAlpha * (0.50f + bright * 0.55f)

    fun zoneColor(idx: Int): Color = Color(zones[idx.coerceIn(0, zones.size - 1)])

    drawIntoCanvas { canvas ->
        val native = canvas.nativeCanvas
        val save = native.save()
        val mask = android.graphics.Path().apply {
            fillType = android.graphics.Path.FillType.EVEN_ODD
            addRect(0f, 0f, w, h, android.graphics.Path.Direction.CW)
            // feathered slightly inside the picture rim
            val inset = minOf(vw, vh) * 0.02f
            addRect(vx + inset, vy + inset, vx + vw - inset, vy + vh - inset, android.graphics.Path.Direction.CW)
        }
        native.clipPath(mask)

        val stops = 6
        fun cone(idx: Int, cx: Float, cy: Float, radius: Float, alphaScale: Float) {
            val c = zoneColor(idx)
            val alpha = (baseAlpha * alphaScale).coerceIn(0f, 1f)
            if (alpha <= 0.002f || radius <= 1f) return
            val colors = IntArray(stops) { i ->
                val t = i / (stops - 1f)
                val a = kotlin.math.exp((-2.2f * t).toDouble()).toFloat()
                android.graphics.Color.argb(
                    (a * alpha * 255f).roundToInt().coerceIn(0, 255),
                    (c.red * 255f).roundToInt().coerceIn(0, 255),
                    (c.green * 255f).roundToInt().coerceIn(0, 255),
                    (c.blue * 255f).roundToInt().coerceIn(0, 255),
                )
            }
            val pos = FloatArray(stops) { i -> i / (stops - 1f) }
            val paint = android.graphics.Paint().apply {
                shader = android.graphics.RadialGradient(cx, cy, radius, colors, pos, android.graphics.Shader.TileMode.CLAMP)
                isAntiAlias = true
                isDither = true
            }
            native.drawRect(cx - radius, cy - radius, cx + radius, cy + radius, paint)
        }

        // zones[0,4,8,12]=top, [1,5,9,13]=bottom, [2,6,10,14]=left, [3,7,11,15]=right
        val topReach = (vy + h * 0.30f) * 1.5f
        val bottomReach = (h - (vy + vh) + h * 0.30f) * 1.5f
        val leftReach = (vx + w * 0.30f) * 1.5f
        val rightReach = (w - (vx + vw) + w * 0.30f) * 1.5f
        for (i in 0 until 4) {
            cone(i * 4, vx + vw * (i + 0.5f) / 4f, vy, topReach, 1.0f)
            cone(i * 4 + 1, vx + vw * (i + 0.5f) / 4f, vy + vh, bottomReach, 1.0f)
            cone(i * 4 + 2, vx, vy + vh * (i + 0.5f) / 4f, leftReach, 1.0f)
            cone(i * 4 + 3, vx + vw, vy + vh * (i + 0.5f) / 4f, rightReach, 1.0f)
        }
        native.restoreToCount(save)
    }
}

// ------------------------------------------------------------ detection

private fun detectPictureRect(pixels: IntArray, w: Int, h: Int): FloatArray {
    if (pixels.size < w * h || w < 8 || h < 8) return floatArrayOf(0f, 0f, 1f, 1f)
    val rowLit = IntArray(h)
    val colLit = IntArray(w)
    for (y in 0 until h) {
        var lit = 0
        val row = y * w
        for (x in 0 until w) {
            val p = pixels[row + x]
            val r = (p shr 16) and 0xFF
            val g = (p shr 8) and 0xFF
            val b = p and 0xFF
            if (maxOf(r, g, b) > 18) {
                lit++
                colLit[x]++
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
    var bestStart = 0
    var bestLen = 0
    var i = 0
    while (i < counts.size) {
        if (counts[i] >= threshold) {
            val s0 = i
            while (i < counts.size && counts[i] >= threshold) i++
            if (i - s0 > bestLen) { bestLen = i - s0; bestStart = s0 }
        } else i++
    }
    return intArrayOf(bestStart, bestStart + bestLen - 1, bestLen)
}

private fun rectClose(a: FloatArray, b: FloatArray): Boolean =
    kotlin.math.abs(a[0] - b[0]) < 0.02f && kotlin.math.abs(a[1] - b[1]) < 0.02f &&
        kotlin.math.abs(a[2] - b[2]) < 0.02f && kotlin.math.abs(a[3] - b[3]) < 0.02f

private suspend fun sampleProxy(window: Window, pw: Int, ph: Int): IntArray? {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return null
    return try {
        val bmp = Bitmap.createBitmap(pw, ph, Bitmap.Config.ARGB_8888)
        val code = withTimeoutOrNull(350L) {
            suspendCancellableCoroutine<Int> { cont ->
                val handler = Handler(Looper.getMainLooper())
                cont.invokeOnCancellation { runCatching { bmp.recycle() } }
                try {
                    PixelCopy.request(
                        window,
                        Rect(0, 0, window.decorView.width.coerceAtLeast(1), window.decorView.height.coerceAtLeast(1)),
                        bmp,
                        { result -> if (cont.isActive) cont.resume(result) },
                        handler,
                    )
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
