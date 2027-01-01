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
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.math.max
import kotlin.coroutines.resume

/**
 * Ambilight-style edge glow synced to the video currently on screen.
 * Samples thin strips near the inner edges of the player via PixelCopy and
 * draws blurred gradient glow along all four edges. Non-interactive overlay;
 * silently does nothing when capture is unavailable (e.g. secure surfaces).
 */
@Composable
internal fun AmbientLightOverlay(
    enabled: Boolean,
    modifier: Modifier = Modifier,
) {
    val view = LocalView.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val window = remember(view) { view.context.findActivityWindow() }
    val canSample = window != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
    var sizePx by remember { mutableStateOf(IntArray(2)) }
    var left by remember { mutableStateOf(Color.Transparent) }
    var right by remember { mutableStateOf(Color.Transparent) }
    var top by remember { mutableStateOf(Color.Transparent) }
    var bottom by remember { mutableStateOf(Color.Transparent) }

    LaunchedEffect(enabled, canSample, sizePx[0], sizePx[1]) {
        if (!enabled || !canSample) return@LaunchedEffect
        val w = sizePx[0]
        val h = sizePx[1]
        if (w <= 0 || h <= 0) return@LaunchedEffect
        while (true) {
            if (lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                val targetWindow = view.context.findActivityWindow()
                if (targetWindow != null) {
                    val rects = sampleRects(w, h)
                    val sampled = withContext(Dispatchers.Main) {
                        rects.map { rect -> sampleRect(targetWindow, rect) }
                    }
                    sampled.getOrNull(0)?.let { left = lerpColor(left, it, 0.35f) }
                    sampled.getOrNull(1)?.let { right = lerpColor(right, it, 0.35f) }
                    sampled.getOrNull(2)?.let { top = lerpColor(top, it, 0.35f) }
                    sampled.getOrNull(3)?.let { bottom = lerpColor(bottom, it, 0.35f) }
                }
            }
            delay(220L)
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .onGloballyPositioned { coords ->
                if (coords.size.width != sizePx[0] || coords.size.height != sizePx[1]) {
                    sizePx = intArrayOf(coords.size.width, coords.size.height)
                }
            },
    ) {
        if (!enabled) return@Box
        Box(
            modifier = Modifier
                .align(Alignment.CenterStart)
                .fillMaxHeight(0.86f)
                .width(96.dp)
                .blur(28.dp)
                .background(
                    Brush.horizontalGradient(
                        listOf(left.copy(alpha = 0.85f), left.copy(alpha = 0.0f)),
                    ),
                ),
        )
        Box(
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .fillMaxHeight(0.86f)
                .width(96.dp)
                .blur(28.dp)
                .background(
                    Brush.horizontalGradient(
                        listOf(right.copy(alpha = 0.0f), right.copy(alpha = 0.85f)),
                    ),
                ),
        )
        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth(0.86f)
                .height(88.dp)
                .blur(28.dp)
                .background(
                    Brush.verticalGradient(
                        listOf(top.copy(alpha = 0.8f), top.copy(alpha = 0.0f)),
                    ),
                ),
        )
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth(0.86f)
                .height(88.dp)
                .blur(28.dp)
                .background(
                    Brush.verticalGradient(
                        listOf(bottom.copy(alpha = 0.0f), bottom.copy(alpha = 0.8f)),
                    ),
                ),
        )
    }
}

private fun sampleRects(w: Int, h: Int): List<Rect> {
    val strip = max(8, (minOf(w, h) * 0.035f).toInt())
    val insetX = (w * 0.13f).toInt().coerceIn(0, max(0, w - strip))
    val insetY = (h * 0.13f).toInt().coerceIn(0, max(0, h - strip))
    return listOf(
        Rect(insetX, (h * 0.30f).toInt(), insetX + strip, (h * 0.70f).toInt()),
        Rect(w - insetX - strip, (h * 0.30f).toInt(), w - insetX, (h * 0.70f).toInt()),
        Rect((w * 0.30f).toInt(), insetY, (w * 0.70f).toInt(), insetY + strip),
        Rect((w * 0.30f).toInt(), h - insetY - strip, (w * 0.70f).toInt(), h - insetY),
    )
}

private suspend fun sampleRect(window: Window, rect: Rect): Color? {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return null
    val w = rect.width()
    val h = rect.height()
    if (w <= 0 || h <= 0) return null
    var bmp: Bitmap? = null
    return try {
        bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val target = bmp
        val code = withTimeoutOrNull(350L) {
            suspendCancellableCoroutine<Int> { cont ->
                val handler = Handler(Looper.getMainLooper())
                cont.invokeOnCancellation { runCatching { target.recycle() } }
                try {
                    PixelCopy.request(window, rect, target, { result ->
                        if (cont.isActive) cont.resume(result)
                    }, handler)
                } catch (_: Throwable) {
                    if (cont.isActive) cont.resume(PixelCopy.ERROR_SOURCE_INVALID)
                }
            }
        } ?: PixelCopy.ERROR_SOURCE_INVALID
        if (code != PixelCopy.SUCCESS) {
            return null
        }
        val pixels = IntArray(w * h)
        target.getPixels(pixels, 0, w, 0, 0, w, h)
        var r = 0f
        var g = 0f
        var b = 0f
        var n = 0
        val step = max(1, pixels.size / 96)
        var i = 0
        while (i < pixels.size) {
            val p = pixels[i]
            val a = ((p ushr 24) and 0xFF) / 255f
            r += ((p ushr 16) and 0xFF) * a
            g += ((p ushr 8) and 0xFF) * a
            b += (p and 0xFF) * a
            n++
            i += step
        }
        if (n == 0) {
            null
        } else {
            Color(
                red = (r / n / 255f).coerceIn(0f, 1f),
                green = (g / n / 255f).coerceIn(0f, 1f),
                blue = (b / n / 255f).coerceIn(0f, 1f),
                alpha = 1f,
            )
        }
    } catch (_: Throwable) {
        null
    } finally {
        runCatching { if (bmp != null && !bmp!!.isRecycled) bmp!!.recycle() }
    }
}

private fun lerpColor(a: Color, b: Color, f: Float): Color = Color(
    red = a.red + (b.red - a.red) * f,
    green = a.green + (b.green - a.green) * f,
    blue = a.blue + (b.blue - a.blue) * f,
    alpha = 1f,
)

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

private fun Context.findActivityWindow(): Window? = findActivity()?.window
