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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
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
 * Ambilight-style glow around the video (videoglow / video-ambilight style):
 * the current frame is sampled at a tiny resolution, drawn scaled around the
 * picture and blurred, only the picture itself is masked out so the glow
 * flows seamlessly into the black bars on all four sides.
 *
 * The picture rect is DETECTED from the captured frame (the black letterbox
 * bars are ignored), so 2.39:1 content inside a 16:9 stream gets the glow
 * exactly around the visible picture. If detection fails, the aspect-computed
 * rect is used.
 *
 * The glow stays visible while paused (the frozen frame is still sampled).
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
    val lifecycleOwner = LocalLifecycleOwner.current
    val window = remember(view) { view.context.findActivityWindow() }
    val canSample = window != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
    var sizePx by remember { mutableStateOf(IntArray(2)) }
    var frame by remember { mutableStateOf<ImageBitmap?>(null) }
    // Picture rect in overlay pixel space (detected from the captured frame).
    var pictureRect by remember { mutableStateOf<Rect?>(null) }

    val masterAlpha by animateFloatAsState(
        targetValue = if (enabled) 1f else 0f,
        animationSpec = tween(durationMillis = 320, easing = LinearEasing),
        label = "ambientMasterAlpha",
    )
    val bright = brightness.coerceIn(0f, 100f) / 100f
    val sensitive = sensitivity.coerceIn(0f, 100f) / 100f

    LaunchedEffect(enabled, canSample, sizePx[0], sizePx[1], resizeMode, videoAspect) {
        if (!enabled || !canSample) {
            frame = null
            pictureRect = null
            return@LaunchedEffect
        }
        val w = sizePx[0]
        val h = sizePx[1]
        if (w <= 0 || h <= 0) return@LaunchedEffect

        while (isActive) {
            if (lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                val targetWindow = view.context.findActivityWindow()
                if (targetWindow != null) {
                    val sampled = withContext(Dispatchers.Main) {
                        sampleFullFrame(targetWindow, w, h)
                    }
                    if (sampled != null) {
                        val bmp = sampled.bitmap
                        // Find the visible picture inside the black bars.
                        val detected = detectPictureBounds(bmp)
                        if (detected != null) {
                            val sx = w.toFloat() / bmp.width
                            val sy = h.toFloat() / bmp.height
                            pictureRect = Rect(
                                (detected.left * sx).roundToInt(),
                                (detected.top * sy).roundToInt(),
                                (detected.right * sx).roundToInt(),
                                (detected.bottom * sy).roundToInt(),
                            )
                        }
                        frame = if (sensitive > 0.01f) brightenFrame(sampled.image, sensitive) else sampled.image
                    }
                    // sampled == null: keep the previous frame so the glow
                    // stays visible (paused / secure surfaces).
                }
            }
            delay(33L)
        }
    }

    val currentFrame = frame

    val blurEffect = remember(sizePx[0], sizePx[1]) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            // Clamp: glow runs right into the screen edges, no edge fade-out.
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
        val video = pictureRect ?: videoBoundsPx(w, h, resizeMode, videoAspect)
        val srcFrac = if (pictureRect != null && sizePx[0] > 0 && sizePx[1] > 0) {
            // crop the captured full-screen frame to the picture rect
            Rect(
                (video.left * currentFrame.width / sizePx[0]),
                (video.top * currentFrame.height / sizePx[1]),
                (video.right * currentFrame.width / sizePx[0]),
                (video.bottom * currentFrame.height / sizePx[1]),
            )
        } else {
            Rect(0, 0, currentFrame.width, currentFrame.height)
        }
        drawVideoGlow(currentFrame, video, srcFrac, masterAlpha, bright)
    }
}

private data class SampledFrame(
    val bitmap: Bitmap,
    val image: ImageBitmap,
)

/**
 * Detects the visible picture rect inside a captured frame: rows/columns that
 * are mostly non-black. Controls/chrome (a few small bright icons) cover only
 * a small fraction of a row, so a majority threshold ignores them; the black
 * letterbox bars are excluded. Returns null when nothing looks like a picture.
 */
private fun detectPictureBounds(bmp: Bitmap): Rect? {
    return runCatching {
        val w = bmp.width
        val h = bmp.height
        if (w < 8 || h < 8) return null
        val pixels = IntArray(w * h)
        bmp.getPixels(pixels, 0, w, 0, 0, w, h)
        fun lit(p: Int): Boolean {
            val r = (p ushr 16) and 0xFF
            val g = (p ushr 8) and 0xFF
            val b = p and 0xFF
            return r > 24 || g > 24 || b > 24
        }
        // Row counts: picture rows are mostly non-black; icon rows are sparse.
        val rowLit = IntArray(h)
        val colLit = IntArray(w)
        for (y in 0 until h) {
            for (x in 0 until w) {
                if (lit(pixels[y * w + x])) {
                    rowLit[y]++
                    colLit[x]++
                }
            }
        }
        val rowThreshold = w / 3
        val colThreshold = h / 3
        // Longest contiguous run of "majority-lit" rows/cols: the picture,
        // not the scattered chrome rows (icons/seek bar) in the letterbox.
        fun longestRun(counts: IntArray, threshold: Int): IntArray {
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
        val rows = longestRun(rowLit, rowThreshold)
        val cols = longestRun(colLit, colThreshold)
        if (rows[2] < 4 || cols[2] < 4) return null
        val top = rows[0]
        val bottom = rows[1]
        val left = cols[0]
        val right = cols[1]
        Rect(left, top, right, bottom)
    }.getOrNull()
}

private fun videoBounds(w: Int, h: Int, resizeMode: Int, videoAspect: Float): Rect {
    val aspect = videoAspect.takeIf { it > 0.1f && it < 10f } ?: (16f / 9f)
    val fillsBox = resizeMode == 2 || resizeMode == 4
    if (fillsBox) return Rect(0, 0, w, h)
    val boxAspect = w.toFloat() / h.toFloat()
    val vw: Int
    val vh: Int
    if (boxAspect > aspect) {
        vh = h
        vw = (h * aspect).toInt()
    } else {
        vw = w
        vh = (w / aspect).toInt()
    }
    val x0 = (w - vw) / 2
    val y0 = (h - vh) / 2
    return Rect(x0, y0, x0 + vw, y0 + vh)
}

private fun videoBoundsPx(w: Float, h: Float, resizeMode: Int, videoAspect: Float): Rect = videoBounds(
    w.toInt().coerceAtLeast(1),
    h.toInt().coerceAtLeast(1),
    resizeMode,
    videoAspect,
)

private fun DrawScope.drawVideoGlow(
    frame: ImageBitmap,
    video: Rect,
    srcCrop: Rect,
    masterAlpha: Float,
    bright: Float,
) {
    val vx = video.left.toFloat()
    val vy = video.top.toFloat()
    val vw = video.width().toFloat()
    val vh = video.height().toFloat()
    if (vw <= 0f || vh <= 0f) return

    // Overfill the screen so the blur's falloff happens off-screen and the
    // glow flows seamlessly into the bars (no black fade at the edges).
    val scaleX = maxOf(1.25f, (size.width / vw) * 1.25f)
    val scaleY = maxOf(1.25f, (size.height / vh) * 1.25f)
    val drawW = vw * scaleX
    val drawH = vh * scaleY
    val dx = vx - (drawW - vw) / 2f
    val dy = vy - (drawH - vh) / 2f

    // Feather the mask 3% inside the picture so the glow melts into the
    // picture's rim instead of cutting a hard black seam.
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
            srcOffset = IntOffset(srcCrop.left.coerceIn(0, frame.width - 1), srcCrop.top.coerceIn(0, frame.height - 1)),
            srcSize = IntSize(
                srcCrop.width().coerceIn(1, frame.width),
                srcCrop.height().coerceIn(1, frame.height),
            ),
            dstOffset = IntOffset(dx.roundToInt(), dy.roundToInt()),
            dstSize = IntSize(
                drawW.roundToInt().coerceAtLeast(1),
                drawH.roundToInt().coerceAtLeast(1),
            ),
            alpha = (masterAlpha * (0.35f + bright * 0.75f)).coerceIn(0f, 1f),
            filterQuality = FilterQuality.Low,
        )
        native.restoreToCount(save)
    }
}

/** Sensitivity: lifts shadows (gamma) so dim scenes still produce a glow. */
private fun brightenFrame(src: ImageBitmap, sensitivity: Float): ImageBitmap {
    return runCatching {
        val w = src.width
        val h = src.height
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(bmp)
        val paint = android.graphics.Paint().apply {
            val gamma = 1f - 0.55f * sensitivity
            val gain = Math.pow(0.5, gamma.toDouble()).toFloat() / 0.5f
            colorFilter = android.graphics.ColorMatrixColorFilter(
                android.graphics.ColorMatrix(
                    floatArrayOf(
                        gain, 0f, 0f, 0f, 0f,
                        0f, gain, 0f, 0f, 0f,
                        0f, 0f, gain, 0f, 0f,
                        0f, 0f, 0f, 1f, 0f,
                    ),
                ),
            )
            isFilterBitmap = true
        }
        canvas.drawBitmap(src.asAndroidBitmap(), 0f, 0f, paint)
        bmp.asImageBitmap()
    }.getOrDefault(src)
}

/**
 * Captures the whole player area at a small resolution (long edge ~200 px) —
 * wide enough to detect the letterbox bars, small enough to be cheap.
 */
private suspend fun sampleFullFrame(window: Window, w: Int, h: Int): SampledFrame? {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return null
    if (w <= 0 || h <= 0) return null
    val longEdge = 200f
    val scale = longEdge / maxOf(w, h).coerceAtLeast(1)
    val bw = (w * scale).roundToInt().coerceAtLeast(4)
    val bh = (h * scale).roundToInt().coerceAtLeast(4)
    return try {
        val bmp = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888)
        val code = withTimeoutOrNull(350L) {
            suspendCancellableCoroutine<Int> { cont ->
                val handler = Handler(Looper.getMainLooper())
                cont.invokeOnCancellation { runCatching { bmp.recycle() } }
                try {
                    // The bitmap overload scales the source rect into bw x bh.
                    PixelCopy.request(window, Rect(0, 0, w, h), bmp, { result ->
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
        SampledFrame(bmp, bmp.asImageBitmap())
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
