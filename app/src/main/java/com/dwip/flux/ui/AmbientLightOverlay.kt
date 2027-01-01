package com.dwip.flux.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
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
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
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
 *  2. That low-res copy is drawn slightly larger than the picture (1.15x),
 *     saturation 3x, opacity 0.5, and blurred (80 px) so it bleeds outward
 *     around the video's own bounds as a soft halo.
 *  3. The picture rect is computed from the real video aspect ratio: in Fit
 *     mode the glow hugs the picture (letterbox/pillarbox aware), so the
 *     halo follows the video's aspect and never paints over the picture.
 *  4. The overlay sits above the opaque engine view but masks out the
 *     picture rect, leaving only the blurred spill visible around the video.
 */
@Composable
internal fun AmbientLightOverlay(
    enabled: Boolean,
    modifier: Modifier = Modifier,
    resizeMode: Int = RESIZE_FIT,
    videoAspect: Float = 16f / 9f,
) {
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
                    if (sampled != null) frame = sampled
                }
            }
            delay(33L)
        }
    }

    val currentFrame = frame

    Canvas(
        modifier = modifier
            .fillMaxSize()
            .onGloballyPositioned { coords ->
                if (coords.size.width != sizePx[0] || coords.size.height != sizePx[1]) {
                    sizePx = intArrayOf(coords.size.width, coords.size.height)
                }
            },
    ) {
        if ((!enabled && masterAlpha <= 0.001f) || currentFrame == null) return@Canvas
        val w = size.width
        val h = size.height
        if (w <= 0f || h <= 0f) return@Canvas
        val video = videoBoundsPx(w, h, resizeMode, videoAspect)
        drawVideoGlow(currentFrame, video, masterAlpha)
    }
}

/**
 * Visible picture rectangle inside a [w]x[h] player box for the given resize
 * mode, computed from the picture aspect ratio.
 *
 *  - FILL (2) / ZOOM (4): picture fills the whole box (cropped) → full box.
 *  - FIT (1): letterbox or pillarbox bars; the glow follows the picture's
 *    own aspect ratio, never the screen's.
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
 * Draws the glow layer with videoglow defaults:
 * scale 1.15 around the picture rect, blur 80 px, opacity 0.5, saturation 3x.
 *
 * The glow is drawn on a full-size offscreen layer (so the blur spill is
 * unrestricted), then composited with the picture rect punched out of the
 * mask — so the picture itself is never covered, only the halo around it.
 */
private fun DrawScope.drawVideoGlow(
    frame: ImageBitmap,
    video: Rect,
    masterAlpha: Float,
) {
    val vx = video.left.toFloat()
    val vy = video.top.toFloat()
    val vw = video.width().toFloat()
    val vh = video.height().toFloat()
    if (vw <= 0f || vh <= 0f) return

    val scale = 1.15f
    val drawW = vw * scale
    val drawH = vh * scale
    val dx = vx - (drawW - vw) / 2f
    val dy = vy - (drawH - vh) / 2f

    // Draw the glow with a saveLayer so the blur applies to the whole glow,
    // and exclude the picture rect via an even-odd clip so the glow never
    // covers the video.
    val paint = Paint().apply {
        asFrameworkPaint().apply {
            isAntiAlias = true
            alpha = (masterAlpha * 0.5f * 255f).roundToInt().coerceIn(0, 255)
            colorFilter = ColorMatrixColorFilter(
                ColorMatrix().apply { setSaturation(3f) },
            )
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                setRenderEffect(
                    android.graphics.RenderEffect.createBlurEffect(
                        80f,
                        80f,
                        android.graphics.Shader.TileMode.DECAL,
                    ),
                )
            }
        }
    }
    drawIntoCanvas { canvas ->
        val native = canvas.nativeCanvas
        val save = native.saveLayer(0f, 0f, size.width, size.height, null)
        val path = android.graphics.Path().apply {
            fillType = android.graphics.Path.FillType.EVEN_ODD
            addRect(0f, 0f, size.width, size.height, android.graphics.Path.Direction.CW)
            addRect(vx, vy, vx + vw, vy + vh, android.graphics.Path.Direction.CW)
        }
        native.clipPath(path)
        canvas.drawImage(
            image = frame,
            srcOffset = IntOffset.Zero,
            srcSize = IntSize(frame.width, frame.height),
            dstOffset = IntOffset(dx.roundToInt(), dy.roundToInt()),
            dstSize = IntSize(
                drawW.roundToInt().coerceAtLeast(1),
                drawH.roundToInt().coerceAtLeast(1),
            ),
            paint = paint,
        )
        native.restoreToCount(save)
    }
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
