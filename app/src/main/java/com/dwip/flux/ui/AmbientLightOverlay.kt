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
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.coroutines.resume

/**
 * Edge-glow ambient light ("Ambilight") synced to the video on screen.
 *
 * Design goals (v2 — the first version looked blocky and jumped):
 *  - No hard black corners: the glow is drawn as a smooth full-width ring
 *    that is strongest just outside the video frame and fades to nothing at
 *    the screen edges, so the glow reads as light spilling from the picture
 *    instead of four rectangles pasted on the frame.
 *  - No frame overlap: the video's visible bounds are computed (honouring
 *    the player's resize mode) and the glow is kept outside them, with only
 *    a soft feather at the very edge.
 *  - No color jumps: every channel is low-pass filtered with a refresh-rate
 *    independent exponential smoother (fast attack / slow-ish release) and
 *    sampled frequently (frame budget ~90 ms), so hues crossfade instead of
 *    snapping.
 *  - Non-interactive, lifecycle-aware, silent no-op when capture is
 *    unavailable (secure surfaces, old APIs).
 */
@Composable
internal fun AmbientLightOverlay(
    enabled: Boolean,
    modifier: Modifier = Modifier,
    resizeMode: Int = RESIZE_FIT,
) {
    val view = LocalView.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val window = remember(view) { view.context.findActivityWindow() }
    val canSample = window != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
    var sizePx by remember { mutableStateOf(IntArray(2)) }

    // Smoothed, ready-to-draw edge colors (ARGB ints) + a master alpha that
    // fades the whole ring in/out with the toggle instead of popping.
    var leftArgb by remember { mutableIntStateOf(Color.Transparent.toArgbCompat()) }
    var rightArgb by remember { mutableIntStateOf(Color.Transparent.toArgbCompat()) }
    var topArgb by remember { mutableIntStateOf(Color.Transparent.toArgbCompat()) }
    var bottomArgb by remember { mutableIntStateOf(Color.Transparent.toArgbCompat()) }
    val masterAlpha by animateFloatAsState(
        targetValue = if (enabled) 1f else 0f,
        animationSpec = tween(durationMillis = 320, easing = LinearEasing),
        label = "ambientMasterAlpha",
    )

    LaunchedEffect(enabled, canSample, sizePx[0], sizePx[1], resizeMode) {
        if (!enabled || !canSample) return@LaunchedEffect
        val w = sizePx[0]
        val h = sizePx[1]
        if (w <= 0 || h <= 0) return@LaunchedEffect

        // Smoothed edge state (alpha + linear-ish RGB) that chases the sampled
        // targets; reset to bare black on start so re-enabling fades in.
        var eLeft = 0f to FloatArray3()
        var eRight = 0f to FloatArray3()
        var eTop = 0f to FloatArray3()
        var eBottom = 0f to FloatArray3()

        var lastTickMs = 0L
        while (isActive) {
            if (lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                val targetWindow = view.context.findActivityWindow()
                if (targetWindow != null) {
                    val video = videoBounds(w, h, resizeMode)
                    val rects = sampleRects(video)
                    val sampled = withContext(Dispatchers.Main) {
                        rects.map { rect -> sampleRect(targetWindow, rect) }
                    }
                    val now = System.currentTimeMillis()
                    val dt = if (lastTickMs == 0L) 90f else (now - lastTickMs).toFloat().coerceIn(16f, 400f)
                    lastTickMs = now
                    // Exponential smoothing: ~60% of the way to target every
                    // 90 ms, with a slightly slower release than attack so
                    // brief flashes don't strobe and hue changes crossfade.
                    val step = (dt / 90f).coerceAtLeast(0.2f)
                    // Per-90ms attack 0.55, release 0.30 — scaled by elapsed
                    // time so a stalled frame loop doesn't cause a jump.
                    val attack = 1f - (0.45f.pow(step))
                    val release = 1f - (0.70f.pow(step))
                    sampled.getOrNull(0)?.let { c ->
                        eLeft = smoothEdge(eLeft.first, eLeft.second, c, attack, release)
                        leftArgb = toArgb(eLeft)
                    }
                    sampled.getOrNull(1)?.let { c ->
                        eRight = smoothEdge(eRight.first, eRight.second, c, attack, release)
                        rightArgb = toArgb(eRight)
                    }
                    sampled.getOrNull(2)?.let { c ->
                        eTop = smoothEdge(eTop.first, eTop.second, c, attack, release)
                        topArgb = toArgb(eTop)
                    }
                    sampled.getOrNull(3)?.let { c ->
                        eBottom = smoothEdge(eBottom.first, eBottom.second, c, attack, release)
                        bottomArgb = toArgb(eBottom)
                    }
                }
            }
            delay(90L)
        }
    }

    val lCol = Color(leftArgb)
    val rCol = Color(rightArgb)
    val tCol = Color(topArgb)
    val bCol = Color(bottomArgb)

    Box(
        modifier = modifier
            .fillMaxSize()
            .onGloballyPositioned { coords ->
                if (coords.size.width != sizePx[0] || coords.size.height != sizePx[1]) {
                    sizePx = intArrayOf(coords.size.width, coords.size.height)
                }
            }
            .drawBehind {
                if (!enabled && masterAlpha <= 0.001f) return@drawBehind
                val w = size.width
                val h = size.height
                if (w <= 0f || h <= 0f) return@drawBehind
                val v = videoBoundsPx(w, h, resizeMode)
                // Feather keeps the glow outside the picture: only the outer
                // ~12% of the bleed band touches the video's own edge so the
                // picture is never washed out.
                drawEdgeRing(v, lCol, rCol, tCol, bCol, masterAlpha)
            },
    )
}

private data class FloatArray3(val r: Float = 0f, val g: Float = 0f, val b: Float = 0f)

private fun smoothEdge(
    prevAlpha: Float,
    prev: FloatArray3,
    next: Color,
    attack: Float,
    release: Float,
): Pair<Float, FloatArray3> {
    // Mid-toned target with a gentle saturation lift so a dim scene still
    // casts visible (but subtle) light, then fade out near-black entirely.
    val luma = 0.2126f * next.red + 0.7152f * next.green + 0.0722f * next.blue
    val targetAlpha = ((luma - 0.04f) / 0.42f).coerceIn(0f, 1f)
    val boost = 1f + 0.20f * targetAlpha
    val tgt = FloatArray3(
        ((next.red - luma) * boost + luma).coerceIn(0f, 1f),
        ((next.green - luma) * boost + luma).coerceIn(0f, 1f),
        ((next.blue - luma) * boost + luma).coerceIn(0f, 1f),
    )
    val f = if (targetAlpha >= prevAlpha) attack else release
    return Pair(
        prevAlpha + (targetAlpha - prevAlpha) * f,
        FloatArray3(
            prev.r + (tgt.r - prev.r) * f,
            prev.g + (tgt.g - prev.g) * f,
            prev.b + (tgt.b - prev.b) * f,
        ),
    )
}

private fun toArgb(edge: Pair<Float, FloatArray3>): Int {
    val (a, c) = edge
    return Color(
        red = c.r.coerceIn(0f, 1f),
        green = c.g.coerceIn(0f, 1f),
        blue = c.b.coerceIn(0f, 1f),
        alpha = a.coerceIn(0f, 1f),
    ).toArgbCompat()
}

private fun Color.toArgbCompat(): Int = android.graphics.Color.argb(
    (alpha * 255f + 0.5f).toInt().coerceIn(0, 255),
    (red * 255f + 0.5f).toInt().coerceIn(0, 255),
    (green * 255f + 0.5f).toInt().coerceIn(0, 255),
    (blue * 255f + 0.5f).toInt().coerceIn(0, 255),
)

/**
 * Visible video rectangle inside a [w]x[h] player box for the given resize
 * mode, inset slightly so the glow never lands on the picture.
 * Mirrors ExoPlayer's resize values: FIT=0 (actually 1), FILL=2, ZOOM=4.
 */
private fun videoBounds(w: Int, h: Int, resizeMode: Int): Rect {
    val margin = (min(w, h) * 0.02f).toInt().coerceAtLeast(4)
    // ZOOM/FILL fill the whole box (picture is cropped to the edges): keep the
    // full box, only the feather at the very edge makes contact.
    val full = resizeMode == RESIZE_FILL || resizeMode == RESIZE_ZOOM
    return if (full) {
        Rect(0, 0, w, h)
    } else {
        // Frame/letterboxed content: the glow halo should hug ~16:9 video
        // inside a taller/wider box, minus a small margin.
        val aspect = 16f / 9f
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
        val x0 = (w - vw) / 2 + margin
        val y0 = (h - vh) / 2 + margin
        val x1 = (w + vw) / 2 - margin
        val y1 = (h + vh) / 2 - margin
        Rect(x0, y0, x1.coerceAtLeast(x0 + 1), y1.coerceAtLeast(y0 + 1))
    }
}

private fun videoBoundsPx(w: Float, h: Float, resizeMode: Int): Rect = videoBounds(
    w.toInt().coerceAtLeast(1),
    h.toInt().coerceAtLeast(1),
    resizeMode,
)

/**
 * Draws the four edge glows as overlapping soft gradients that extend from
 * just outside the video bounds to the screen edge, fading smoothly to
 * transparent — no hard rectangles, no black corner seams.
 */
private fun DrawScope.drawEdgeRing(
    v: Rect,
    left: Color,
    right: Color,
    top: Color,
    bottom: Color,
    masterAlpha: Float,
) {
    val w = size.width
    val h = size.height
    // The gradient stays outside the video bounds and peaks about halfway
    // out, so the picture itself is never washed out.
    val vx0 = v.left.toFloat().coerceIn(0f, w)
    val vx1 = v.right.toFloat().coerceIn(0f, w)
    val vy0 = v.top.toFloat().coerceIn(0f, h)
    val vy1 = v.bottom.toFloat().coerceIn(0f, h)

    fun tint(c: Color, a: Float): Color = c.copy(alpha = (c.alpha * a * masterAlpha).coerceIn(0f, 1f))

    if (vx0 > 4f) {
        drawRect(
            brush = Brush.horizontalGradient(
                colorStops = arrayOf(
                    0f to tint(left, 0.30f),
                    0.55f to tint(left, 0.85f),
                    1f to tint(left, 0f),
                ),
                startX = 0f,
                endX = vx0,
            ),
            topLeft = Offset(0f, 0f),
            size = Size(vx0, h),
        )
    }
    if (vx1 < w - 4f) {
        drawRect(
            brush = Brush.horizontalGradient(
                colorStops = arrayOf(
                    0f to tint(right, 0f),
                    0.45f to tint(right, 0.85f),
                    1f to tint(right, 0.30f),
                ),
                startX = vx1,
                endX = w,
            ),
            topLeft = Offset(vx1, 0f),
            size = Size(w - vx1, h),
        )
    }
    if (vy0 > 4f) {
        drawRect(
            brush = Brush.verticalGradient(
                colorStops = arrayOf(
                    0f to tint(top, 0.25f),
                    0.55f to tint(top, 0.85f),
                    1f to tint(top, 0f),
                ),
                startY = 0f,
                endY = vy0,
            ),
            topLeft = Offset(0f, 0f),
            size = Size(w, vy0),
        )
    }
    if (vy1 < h - 4f) {
        drawRect(
            brush = Brush.verticalGradient(
                colorStops = arrayOf(
                    0f to tint(bottom, 0f),
                    0.45f to tint(bottom, 0.85f),
                    1f to tint(bottom, 0.25f),
                ),
                startY = vy1,
                endY = h,
            ),
            topLeft = Offset(0f, vy1),
            size = Size(w, h - vy1),
        )
    }
}

private fun sampleRects(video: Rect): List<Rect> {
    val strip = max(8, (min(video.width(), video.height()) * 0.04f).toInt())
    val inset = (min(video.width(), video.height()) * 0.10f).toInt()
    val midX = video.centerX()
    val midY = video.centerY()
    val halfSpanY = max(1, ((video.height() - 2 * inset) * 0.35f).toInt())
    val halfSpanX = max(1, ((video.width() - 2 * inset) * 0.35f).toInt())
    return listOf(
        Rect(video.left + inset, midY - halfSpanY, video.left + inset + strip, midY + halfSpanY),
        Rect(video.right - inset - strip, midY - halfSpanY, video.right - inset, midY + halfSpanY),
        Rect(midX - halfSpanX, video.top + inset, midX + halfSpanX, video.top + inset + strip),
        Rect(midX - halfSpanX, video.bottom - inset - strip, midX + halfSpanX, video.bottom - inset),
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

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

private fun Context.findActivityWindow(): Window? = findActivity()?.window

// ExoPlayer resize constants (PlayerView.RESIZE_MODE_*).
private const val RESIZE_FIT = 1
private const val RESIZE_FILL = 2
private const val RESIZE_ZOOM = 4
