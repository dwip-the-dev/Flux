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
 * v3 layout model — the glow lives ONLY in the black bars around the
 * picture, never on the frame itself:
 *
 *  - The video's visible rectangle is computed from the container size and
 *    the picture aspect ratio (Fit/letterbox), or is the full container for
 *    Fill/Zoom (where the picture is cropped to the edges, so there are no
 *    bars and no glow is drawn).
 *  - In Fit mode, the glow is painted strictly inside the pillarbox (left /
 *    right bars) or letterbox (top / bottom bars). Nothing is drawn over the
 *    picture, so the frame can no longer be washed out or fogged.
 *  - Each bar gets a single soft linear gradient that peaks next to the
 *    picture edge and falls to zero at the screen edge; the bars are drawn
 *    after an underlay of the same color with a low alpha so the transition
 *    at the bar corners is continuous, never a hard rectangle seam.
 *  - Colors are sampled every ~90 ms from the picture edges (a few strips
 *    just inside the picture) and smoothed with a frame-rate independent
 *    exponential filter (fast attack / slow release) so changes crossfade.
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

    // Smoothed, ready-to-draw edge colors (ARGB ints) + a master alpha that
    // fades the whole effect in/out with the toggle instead of popping.
    var leftArgb by remember { mutableIntStateOf(Color.Transparent.toArgbCompat()) }
    var rightArgb by remember { mutableIntStateOf(Color.Transparent.toArgbCompat()) }
    var topArgb by remember { mutableIntStateOf(Color.Transparent.toArgbCompat()) }
    var bottomArgb by remember { mutableIntStateOf(Color.Transparent.toArgbCompat()) }
    val masterAlpha by animateFloatAsState(
        targetValue = if (enabled) 1f else 0f,
        animationSpec = tween(durationMillis = 320, easing = LinearEasing),
        label = "ambientMasterAlpha",
    )

    LaunchedEffect(enabled, canSample, sizePx[0], sizePx[1], resizeMode, videoAspect) {
        if (!enabled || !canSample) return@LaunchedEffect
        val w = sizePx[0]
        val h = sizePx[1]
        if (w <= 0 || h <= 0) return@LaunchedEffect

        var eLeft = 0f to FloatArray3()
        var eRight = 0f to FloatArray3()
        var eTop = 0f to FloatArray3()
        var eBottom = 0f to FloatArray3()

        var lastTickMs = 0L
        while (isActive) {
            if (lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                val targetWindow = view.context.findActivityWindow()
                if (targetWindow != null) {
                    val video = videoBounds(w, h, resizeMode, videoAspect)
                    val rects = sampleRects(video)
                    val sampled = withContext(Dispatchers.Main) {
                        rects.map { rect -> sampleRect(targetWindow, rect) }
                    }
                    val now = System.currentTimeMillis()
                    val dt = if (lastTickMs == 0L) 90f else (now - lastTickMs).toFloat().coerceIn(16f, 400f)
                    lastTickMs = now
                    val step = (dt / 90f).coerceAtLeast(0.2f)
                    // Per-90ms: attack 0.55, release 0.30 — time-scaled so a
                    // stalled frame loop can't make the colors jump.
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
                val v = videoBoundsPx(w, h, resizeMode, videoAspect)
                drawBarsGlow(v, lCol, rCol, tCol, bCol, masterAlpha)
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
    // casts visible (but subtle) light; near-black scenes fade to nothing.
    val luma = 0.2126f * next.red + 0.7152f * next.green + 0.0722f * next.blue
    val targetAlpha = ((luma - 0.04f) / 0.40f).coerceIn(0f, 1f)
    val boost = 1f + 0.25f * targetAlpha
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
    return android.graphics.Color.argb(
        (a.coerceIn(0f, 1f) * 255f + 0.5f).toInt().coerceIn(0, 255),
        (c.r.coerceIn(0f, 1f) * 255f + 0.5f).toInt().coerceIn(0, 255),
        (c.g.coerceIn(0f, 1f) * 255f + 0.5f).toInt().coerceIn(0, 255),
        (c.b.coerceIn(0f, 1f) * 255f + 0.5f).toInt().coerceIn(0, 255),
    )
}

private fun Color.toArgbCompat(): Int = android.graphics.Color.argb(
    (alpha * 255f + 0.5f).toInt().coerceIn(0, 255),
    (red * 255f + 0.5f).toInt().coerceIn(0, 255),
    (green * 255f + 0.5f).toInt().coerceIn(0, 255),
    (blue * 255f + 0.5f).toInt().coerceIn(0, 255),
)

/**
 * Visible picture rectangle inside a [w]x[h] player box for the given resize
 * mode, computed from the picture aspect ratio.
 *
 *  - RESIZE_MODE_FILL / RESIZE_MODE_ZOOM: the picture fills the whole box
 *    (cropped), so the rect is the full box → no bars → no glow drawn.
 *  - RESIZE_MODE_FIT (default): letterbox or pillarbox bars surround the
 *    picture; the returned rect is the picture, inset by a few px so the
 *    glow starts just outside it.
 */
private fun videoBounds(w: Int, h: Int, resizeMode: Int, videoAspect: Float): Rect {
    val aspect = videoAspect.takeIf { it > 0.1f && it < 10f } ?: (16f / 9f)
    val boxAspect = w.toFloat() / h.toFloat()
    // Resize modes: FIT=1 (bars), FILL=2 and ZOOM=4 (full box).
    val fillsBox = resizeMode == 2 || resizeMode == 4
    if (fillsBox) return Rect(0, 0, w, h)
    val vw: Int
    val vh: Int
    if (boxAspect > aspect) {
        // Wider box than picture → pillarbox (bars left/right).
        vh = h
        vw = (h * aspect).toInt()
    } else {
        // Taller box than picture → letterbox (bars top/bottom).
        vw = w
        vh = (w / aspect).toInt()
    }
    val x0 = (w - vw) / 2
    val y0 = (h - vh) / 2
    // 1-2% gap both sides keeps the glow off the picture edge entirely.
    val gap = (min(vw, vh) * 0.01f).toInt().coerceAtLeast(2)
    val l = (x0 + gap).coerceAtLeast(0)
    val t = (y0 + gap).coerceAtLeast(0)
    val r = (x0 + vw - gap).coerceAtMost(w)
    val b = (y0 + vh - gap).coerceAtMost(h)
    return Rect(l, t, r.coerceAtLeast(l + 1), b.coerceAtLeast(t + 1))
}

private fun videoBoundsPx(w: Float, h: Float, resizeMode: Int, videoAspect: Float): Rect = videoBounds(
    w.toInt().coerceAtLeast(1),
    h.toInt().coerceAtLeast(1),
    resizeMode,
    videoAspect,
)

/**
 * Paints the glow inside the pillarbox / letterbox bars only.
 *
 * Each bar is one linear gradient that is bright next to the picture edge and
 * fades to transparent at the screen edge. The bars tile edge-to-edge with
 * no overlap over the picture, and because both adjacent bars fade to
 * transparent toward the screen corner the corner naturally blends (no hard
 * rectangle seams, no black corner blocks).
 */
private fun DrawScope.drawBarsGlow(
    v: Rect,
    left: Color,
    right: Color,
    top: Color,
    bottom: Color,
    masterAlpha: Float,
) {
    val w = size.width
    val h = size.height
    val vx0 = v.left.toFloat().coerceIn(0f, w)
    val vx1 = v.right.toFloat().coerceIn(0f, w)
    val vy0 = v.top.toFloat().coerceIn(0f, h)
    val vy1 = v.bottom.toFloat().coerceIn(0f, h)

    fun tint(c: Color, a: Float): Color = c.copy(alpha = (c.alpha * a * masterAlpha).coerceIn(0f, 1f))

    // Left pillarbox bar: transparent at screen edge → strongest at picture edge.
    if (vx0 > 1f) {
        drawRect(
            brush = Brush.horizontalGradient(
                colorStops = arrayOf(
                    0f to tint(left, 0f),
                    0.65f to tint(left, 0.80f),
                    1f to tint(left, 0.95f),
                ),
                startX = 0f,
                endX = vx0,
            ),
            topLeft = Offset(0f, 0f),
            size = Size(vx0, h),
        )
    }
    // Right pillarbox bar: strongest at picture edge → transparent at screen edge.
    if (vx1 < w - 1f) {
        drawRect(
            brush = Brush.horizontalGradient(
                colorStops = arrayOf(
                    0f to tint(right, 0.95f),
                    0.35f to tint(right, 0.80f),
                    1f to tint(right, 0f),
                ),
                startX = vx1,
                endX = w,
            ),
            topLeft = Offset(vx1, 0f),
            size = Size(w - vx1, h),
        )
    }
    // Top letterbox bar: transparent at screen edge → strongest at picture edge.
    if (vy0 > 1f) {
        drawRect(
            brush = Brush.verticalGradient(
                colorStops = arrayOf(
                    0f to tint(top, 0f),
                    0.65f to tint(top, 0.80f),
                    1f to tint(top, 0.95f),
                ),
                startY = 0f,
                endY = vy0,
            ),
            topLeft = Offset(0f, 0f),
            size = Size(w, vy0),
        )
    }
    // Bottom letterbox bar: strongest at picture edge → transparent at screen edge.
    if (vy1 < h - 1f) {
        drawRect(
            brush = Brush.verticalGradient(
                colorStops = arrayOf(
                    0f to tint(bottom, 0.95f),
                    0.35f to tint(bottom, 0.80f),
                    1f to tint(bottom, 0f),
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
    val strip = max(8, (min(video.width(), video.height()) * 0.035f).toInt())
    val inset = (min(video.width(), video.height()) * 0.06f).toInt()
    val midX = video.centerX()
    val midY = video.centerY()
    val halfSpanY = max(1, ((video.height() - 2 * inset) * 0.38f).toInt())
    val halfSpanX = max(1, ((video.width() - 2 * inset) * 0.38f).toInt())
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
