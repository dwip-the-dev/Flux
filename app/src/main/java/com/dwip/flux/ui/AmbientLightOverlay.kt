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
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.asAndroidBitmap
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
 * Ambient light — fills the WHOLE player background with a blurred, graded
 * glow from the video on all four edges (top, bottom, left, right).
 *
 * Why the top/bottom bars were previously black: many streams bake the
 * letterbox into the video frame, so the engine's coded display aspect (16:9)
 * does not describe the visible 2.39:1 picture. Sampling by that aspect read
 * the baked-in black bars as "picture" — and masked them out of the glow.
 *
 * Fix: capture a tiny proxy of the whole player (96×54), detect the ACTUAL
 * visible picture bounds from its rows/columns (longest contiguous run of
 * majority-lit rows/cols), and only commit a new rect after it stays stable
 * for 8 consecutive frames (so controls / seek bar never cause flicker).
 * The proxy is cropped to that rect, HDR-graded via [AmbientLightEngine], and
 * stretched across the ENTIRE overlay — including the top/bottom letterbox —
 * with the detected picture rect masked out (feathered rim, 6% overfill,
 * 80px Clamp blur).
 */
@Composable
internal fun AmbientLightOverlay(
    enabled: Boolean,
    modifier: Modifier = Modifier,
    resizeMode: Int = RESIZE_FIT,
    videoAspect: Float = 16f / 9f,
) {
    val appearance = LocalAppearance.current
    val sensitivity = appearance.ambientSensitivity
    val brightness = appearance.ambientBrightness
    val view = LocalView.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val window = remember(view) { view.context.findActivityWindow() }
    val canSample = window != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
    var sizePx by remember { mutableStateOf(IntArray(2)) }
    var frame by remember { mutableStateOf<ImageBitmap?>(null) }
    // Normalized detected picture rect (fractions of the proxy/window).
    var normRect by remember { mutableStateOf(floatArrayOf(0f, 0f, 1f, 1f)) }

    val masterAlpha by animateFloatAsState(
        targetValue = if (enabled) 1f else 0f,
        animationSpec = tween(durationMillis = 320, easing = LinearEasing),
        label = "ambientMasterAlpha",
    )
    val bright = brightness.coerceIn(0f, 100f) / 100f
    val sensitive = sensitivity.coerceIn(0f, 100f) / 100f

    LaunchedEffect(enabled, videoAspect) {
        // New source/aspect: start detection from scratch.
        normRect = floatArrayOf(0f, 0f, 1f, 1f)
    }

    LaunchedEffect(enabled, canSample, sizePx[0], sizePx[1]) {
        if (!enabled || !canSample) {
            frame = null
            return@LaunchedEffect
        }
        val w = sizePx[0]
        val h = sizePx[1]
        if (w <= 0 || h <= 0) return@LaunchedEffect

        val pw = 96
        val ph = 54
        var currentRect = floatArrayOf(0f, 0f, 1f, 1f)
        var candidate = currentRect
        var candidateFrames = 0
        val boost = if (sensitive > 0.01f) 1.45f + sensitive * 0.25f else 1.55f

        while (isActive) {
            if (lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                val targetWindow = view.context.findActivityWindow()
                if (targetWindow != null) {
                    val pixels = withContext(Dispatchers.Main) {
                        sampleProxy(targetWindow, pw, ph)
                    }
                    if (pixels != null) {
                        val detected = detectPictureRect(pixels, pw, ph)
                        if (rectClose(detected, candidate)) {
                            candidateFrames++
                        } else {
                            candidate = detected
                            candidateFrames = 1
                        }
                        // Commit only after 8 stable frames (~260 ms) — no flicker.
                        if (candidateFrames >= 8 && !rectClose(candidate, currentRect)) {
                            currentRect = candidate
                            normRect = currentRect.copyOf()
                        }
                        // Crop the proxy to the committed picture rect, grade it,
                        // and stretch that single image across the full screen.
                        val graded = cropAndGrade(pixels, pw, ph, currentRect, boost)
                        frame = graded
                    }
                    // pixels == null (paused/secure frame): keep last frame.
                }
            }
            delay(33L)
        }
    }

    val currentFrame = frame

    val blurEffect = remember(sizePx[0], sizePx[1]) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            BlurEffect(80f, 80f, TileMode.Clamp)
        } else null
    }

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
        if ((!enabled && masterAlpha <= 0.001f) || currentFrame == null) return@Canvas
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
        drawFullScreenGlow(currentFrame, picture, masterAlpha, bright)
    }
}

// ------------------------------------------------------------ detection

/**
 * Finds the ACTUAL visible picture rect in a proxy of the whole player,
 * ignoring black letterbox bars. Uses the longest contiguous run of
 * "majority-lit" rows/columns, which also ignores scattered UI controls.
 */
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
            // Non-black: excludes pure letterbox black (0..16) but keeps dark scenes.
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

/** Returns [start, endInclusive, length] of the longest run >= threshold. */
private fun longestRun(counts: IntArray, threshold: Int): IntArray {
    var bestStart = 0
    var bestLen = 0
    var i = 0
    while (i < counts.size) {
        if (counts[i] >= threshold) {
            val s0 = i
            while (i < counts.size && counts[i] >= threshold) i++
            if (i - s0 > bestLen) {
                bestLen = i - s0
                bestStart = s0
            }
        } else i++
    }
    return intArrayOf(bestStart, bestStart + bestLen - 1, bestLen)
}

private fun rectClose(a: FloatArray, b: FloatArray): Boolean =
    kotlin.math.abs(a[0] - b[0]) < 0.02f && kotlin.math.abs(a[1] - b[1]) < 0.02f &&
        kotlin.math.abs(a[2] - b[2]) < 0.02f && kotlin.math.abs(a[3] - b[3]) < 0.02f

// -------------------------------------------------------------- cropping

/** Crops the proxy to the picture rect and HDR-grades every pixel. */
private fun cropAndGrade(
    pixels: IntArray,
    w: Int,
    h: Int,
    norm: FloatArray,
    boost: Float,
): ImageBitmap {
    val x0 = (norm[0] * w).toInt().coerceIn(0, w - 1)
    val y0 = (norm[1] * h).toInt().coerceIn(0, h - 1)
    val x1 = (norm[2] * w).toInt().coerceIn(x0 + 1, w)
    val y1 = (norm[3] * h).toInt().coerceIn(y0 + 1, h)
    val cw = x1 - x0
    val ch = y1 - y0
    val out = IntArray(cw * ch)
    for (y in 0 until ch) {
        val srcRow = (y0 + y) * w + x0
        val dstRow = y * cw
        for (x in 0 until cw) {
            out[dstRow + x] = AmbientLightEngine.gradeColor(pixels[srcRow + x], boost)
        }
    }
    val bmp = Bitmap.createBitmap(cw, ch, Bitmap.Config.ARGB_8888)
    bmp.setPixels(out, 0, cw, 0, 0, cw, ch)
    return bmp.asImageBitmap()
}

// --------------------------------------------------------------- drawing

/**
 * Stretches the graded picture crop across the ENTIRE overlay — including
 * top/bottom/left/right letterbox bars — with the detected picture rect
 * masked out (feathered at the rim).
 */
private fun DrawScope.drawFullScreenGlow(
    frame: ImageBitmap,
    video: Rect,
    masterAlpha: Float,
    bright: Float,
) {
    val vx = video.left.toFloat()
    val vy = video.top.toFloat()
    val vw = video.width().toFloat()
    val vh = video.height().toFloat()
    if (vw <= 0f || vh <= 0f) return

    val over = 1.06f
    val drawW = size.width * over
    val drawH = size.height * over
    val dx = -(drawW - size.width) / 2f
    val dy = -(drawH - size.height) / 2f

    val inset = minOf(vw, vh) * 0.03f
    drawIntoCanvas { canvas ->
        val native = canvas.nativeCanvas
        val path = android.graphics.Path().apply {
            fillType = android.graphics.Path.FillType.EVEN_ODD
            addRect(0f, 0f, size.width, size.height, android.graphics.Path.Direction.CW)
            addRect(vx + inset, vy + inset, vx + vw - inset, vy + vh - inset, android.graphics.Path.Direction.CW)
        }
        val save = native.save()
        native.clipPath(path)
        drawImage(
            image = frame,
            srcOffset = IntOffset.Zero,
            srcSize = IntSize(frame.width, frame.height),
            dstOffset = IntOffset(dx.roundToInt(), dy.roundToInt()),
            dstSize = IntSize(
                drawW.roundToInt().coerceAtLeast(1),
                drawH.roundToInt().coerceAtLeast(1),
            ),
            alpha = (masterAlpha * (0.45f + bright * 0.65f)).coerceIn(0f, 1f),
            filterQuality = FilterQuality.Low,
        )
        native.restoreToCount(save)
    }
}

private suspend fun sampleProxy(window: Window, pw: Int, ph: Int): IntArray? {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return null
    return try {
        val bmp = Bitmap.createBitmap(pw, ph, Bitmap.Config.ARGB_8888)
        val code = withTimeoutOrNull(350L) {
            suspendCancellableCoroutine<Int> { cont ->
                val handler = Handler(Looper.getMainLooper())
                cont.invokeOnCancellation { runCatching { bmp.recycle() } }
                try {
                    PixelCopy.request(window, Rect(0, 0, window.decorView.width.coerceAtLeast(1), window.decorView.height.coerceAtLeast(1)), bmp, { result ->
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
