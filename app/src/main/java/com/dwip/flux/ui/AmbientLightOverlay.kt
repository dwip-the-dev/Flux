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
 * Ambilight-style glow around the video, ported from the "videoglow" /
 * video-ambilight approach (github.com/brunos3d/video-ambilight):
 *
 *  1. The video frame is captured at a small resolution (long edge ~160 px)
 *     every ~33 ms while playing.
 *  2. That low-res copy is drawn BEHIND the picture, scaled well past the
 *     picture rect (1.25x) so the blurred spill reaches every screen edge —
 *     left, right, top and bottom — not just the letterbox bars.
 *  3. Only the centre (the picture itself) is masked out, so the video is
 *     never covered while the glow bleeds onto all four sides.
 *  4. Brightness & sensitivity come from Appearance → Ambient light.
 */
@Composable
internal fun AmbientLightOverlay(
    enabled: Boolean,
    modifier: Modifier = Modifier,
    resizeMode: Int = RESIZE_FIT,
    videoAspect: Float = 16f / 9f,
) {
    // Brightness & sensitivity live in Appearance → Ambient light.
    val appearance = LocalAppearance.current
    val brightness = appearance.ambientBrightness
    val sensitivity = appearance.ambientSensitivity
    val view = LocalView.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val window = remember(view) { view.context.findActivityWindow() }
    val canSample = window != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
    var sizePx by remember { mutableStateOf(IntArray(2)) }
    var frame by remember { mutableStateOf<ImageBitmap?>(null) }

    // Soft fade in/out when the toggle flips.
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
            return@LaunchedEffect
        }
        val w = sizePx[0]
        val h = sizePx[1]
        if (w <= 0 || h <= 0) return@LaunchedEffect

        while (isActive) {
            if (lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                val targetWindow = view.context.findActivityWindow()
                if (targetWindow != null) {
                    val video = videoBounds(w, h, resizeMode, videoAspect)
                    val sampled = withContext(Dispatchers.Main) {
                        sampleVideoFrame(targetWindow, video)
                    }
                    if (sampled != null) {
                        // Sensitivity boosts the frame's contrast before the
                        // glow is drawn: higher sensitivity = dim scenes still
                        // cast a visible glow (gamma < 1 lifts shadows).
                        frame = if (sensitive > 0.01f) brightenFrame(sampled, sensitive) else sampled
                    }
                }
            }
            delay(33L)
        }
    }

    val currentFrame = frame

    // Clamp (not Decal): the blurred glow extends right to the screen edges
    // instead of fading out to transparent near the borders — that fade was
    // the dark "black fade" seam around the picture.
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
            .graphicsLayer {
                renderEffect = blurEffect
            },
    ) {
        if ((!enabled && masterAlpha <= 0.001f) || currentFrame == null) return@Canvas
        val w = size.width
        val h = size.height
        if (w <= 0f || h <= 0f) return@Canvas
        val video = videoBoundsPx(w, h, resizeMode, videoAspect)
        drawVideoGlow(currentFrame, video, masterAlpha, bright)
    }
}

/**
 * Visible picture rectangle inside a [w]x[h] player box for the given resize
 * mode, computed from the picture aspect ratio.
 */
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

/**
 * Draws the glow with videoglow-style defaults (scale, opacity, blur via the
 * Canvas layer). The glow is drawn around the picture rect and only the
 * picture itself is masked out — the spill reaches all four screen edges
 * (left, right, top, bottom) since the frame is scaled to cover them.
 */
private fun DrawScope.drawVideoGlow(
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

    // Scale the glow so it always overfills the screen: the glow layer is
    // drawn past every edge (1.25x the cover scale) so the blur's edge falloff
    // happens off-screen and the glow flows seamlessly into the bars/edges.
    val scaleX = maxOf(1.25f, (size.width / vw) * 1.25f)
    val scaleY = maxOf(1.25f, (size.height / vh) * 1.25f)
    val drawW = vw * scaleX
    val drawH = vh * scaleY
    val dx = vx - (drawW - vw) / 2f
    val dy = vy - (drawH - vh) / 2f

    // Exclude the picture rect (even-odd clip) but inset it slightly so the
    // blurred glow feathers onto the outer rim of the picture — the glow then
    // flows continuously from the picture into the bars with no hard black seam.
    val inset = minOf(vw, vh) * 0.03f
    val ix0 = vx + inset
    val iy0 = vy + inset
    val ix1 = vx + vw - inset
    val iy1 = vy + vh - inset
    drawIntoCanvas { canvas ->
        val native = canvas.nativeCanvas
        val path = android.graphics.Path().apply {
            fillType = android.graphics.Path.FillType.EVEN_ODD
            addRect(0f, 0f, size.width, size.height, android.graphics.Path.Direction.CW)
            addRect(ix0, iy0, ix1, iy1, android.graphics.Path.Direction.CW)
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
            alpha = (masterAlpha * (0.35f + bright * 0.75f)).coerceIn(0f, 1f),
            filterQuality = FilterQuality.Low,
        )
        native.restoreToCount(save)
    }
}

/**
 * Sensitivity: lifts the frame's shadows (gamma curve) so dim scenes still
 * produce a visible glow. Done on the small 160px frame, cheap.
 */
private fun brightenFrame(src: ImageBitmap, sensitivity: Float): ImageBitmap {
    return runCatching {
        val w = src.width
        val h = src.height
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(bmp)
        val paint = android.graphics.Paint().apply {
            // sensitivity 0..1 → gamma 1.0..0.45 (lower gamma = brighter shadows)
            val gamma = 1f - 0.55f * sensitivity
            val table = IntArray(256) { i ->
                val v = (i / 255f)
                val lifted = Math.pow(v.toDouble(), gamma.toDouble()).toFloat()
                (lifted * 255f).roundToInt().coerceIn(0, 255)
            }
            colorFilter = android.graphics.ColorMatrixColorFilter(
                android.graphics.ColorMatrix(
                    floatArrayOf(
                        table[128] / 128f, 0f, 0f, 0f, 0f,
                        0f, table[128] / 128f, 0f, 0f, 0f,
                        0f, 0f, table[128] / 128f, 0f, 0f,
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
 * Captures the picture rectangle of the window at a small resolution (long
 * edge 160 px) and returns it as an [ImageBitmap] for the glow.
 */
private suspend fun sampleVideoFrame(window: Window, video: Rect): ImageBitmap? {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return null
    if (video.width() <= 0 || video.height() <= 0) return null
    val longEdge = 160f
    val scale = longEdge / maxOf(video.width(), video.height()).coerceAtLeast(1)
    val bw = (video.width() * scale).roundToInt().coerceAtLeast(2)
    val bh = (video.height() * scale).roundToInt().coerceAtLeast(2)
    return try {
        val bmp = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888)
        val code = withTimeoutOrNull(350L) {
            suspendCancellableCoroutine<Int> { cont ->
                val handler = Handler(Looper.getMainLooper())
                cont.invokeOnCancellation { runCatching { bmp.recycle() } }
                try {
                    // The bitmap overload scales the source rect into bw x bh.
                    PixelCopy.request(window, video, bmp, { result ->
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
        bmp.asImageBitmap()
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
