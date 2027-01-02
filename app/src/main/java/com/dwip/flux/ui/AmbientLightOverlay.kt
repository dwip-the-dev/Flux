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
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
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
 * Ambient light — fills the whole player background with a blurred, graded
 * glow from the video, on ALL four sides (top, bottom, left, right).
 *
 * The sample is cropped to the ACTIVE PICTURE RECT (from the engine's real
 * display aspect), so the black letterbox bars baked into the PlayerView are
 * never sampled — sampling the whole window previously made the top/bottom
 * glow black even though left/right lit up.
 *
 * That one graded picture sample is then stretched across the ENTIRE overlay
 * (with the picture itself masked out) at a slight overfill, blurred with
 * `Clamp` so the falloff lands off-screen: no black edge fade, no seam, no
 * per-frame geometry changes.
 *
 * Grading (HDR saturation boost, skin-tone damping, dark floor) comes from
 * [AmbientLightEngine]. Brightness & sensitivity come from
 * Appearance → Ambient light.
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

        val picture = videoBounds(w, h, resizeMode, videoAspect)
        while (isActive) {
            if (lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                val targetWindow = view.context.findActivityWindow()
                if (targetWindow != null && picture.width() > 0 && picture.height() > 0) {
                    // Sample ONLY the active video rect — no letterbox bars.
                    val sampled = withContext(Dispatchers.Main) {
                        samplePicture(targetWindow, picture)
                    }
                    if (sampled != null) {
                        // Grade for HDR punch (vibrancy + skin damping + dark floor),
                        // then stretch the whole graded picture across the screen.
                        val boost = if (sensitive > 0.01f) 1.45f + sensitive * 0.25f else 1.55f
                        frame = gradeFrame(sampled, boost)
                    }
                    // sampled == null (paused/secure frame): keep the previous
                    // frame so the glow stays visible.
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
        val picture = videoBoundsPx(w, h, resizeMode, videoAspect)
        drawFullScreenGlow(currentFrame, picture, masterAlpha, bright)
    }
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

/**
 * Stretches the graded picture sample across the ENTIRE overlay — including
 * the top/bottom/left/right letterbox bars — with the picture rect masked
 * out (feathered at the rim) so the glow fills the full player background.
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

/** HDR grading pass on the tiny proxy: vibrancy, skin damping, dark floor. */
private fun gradeFrame(src: ImageBitmap, boost: Float): ImageBitmap = runCatching {
    val w = src.width
    val h = src.height
    val px = IntArray(w * h)
    src.asAndroidBitmap().getPixels(px, 0, w, 0, 0, w, h)
    for (i in px.indices) {
        px[i] = AmbientLightEngine.gradeColor(px[i], boost)
    }
    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    bmp.setPixels(px, 0, w, 0, 0, w, h)
    bmp.asImageBitmap()
}.getOrDefault(src)

/**
 * Captures ONLY the active picture rect at a small resolution (long edge ~160 px).
 */
private suspend fun samplePicture(window: Window, picture: Rect): ImageBitmap? {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return null
    if (picture.width() <= 0 || picture.height() <= 0) return null
    val longEdge = 160f
    val scale = longEdge / maxOf(picture.width(), picture.height()).coerceAtLeast(1)
    val bw = (picture.width() * scale).roundToInt().coerceAtLeast(2)
    val bh = (picture.height() * scale).roundToInt().coerceAtLeast(2)
    return try {
        val bmp = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888)
        val code = withTimeoutOrNull(350L) {
            suspendCancellableCoroutine<Int> { cont ->
                val handler = Handler(Looper.getMainLooper())
                cont.invokeOnCancellation { runCatching { bmp.recycle() } }
                try {
                    PixelCopy.request(window, picture, bmp, { result ->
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
