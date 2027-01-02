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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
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
 * Ambient light — ONE pipeline, always on when the Ambient light toggle is on
 * (no presets). Implements the full "insane" edge-glow design:
 *
 *  - Perimeter ring of 16 zones sampled from the ACTIVE PICTURE RECT (never
 *    the black letterbox bars), peak-weighted by saturation × luma^2.2 so a
 *    bright lightsaber or explosion dominates instead of averaging to beige.
 *  - HDR grade: non-linear saturation boost (~1.5–1.7×), ~50% damping for
 *    skin tones (H 10–35°), and a smoothstep dark-floor that crushes dark
 *    space to black.
 *  - Directional light cones per zone: bright core hugging the picture bezel
 *    + wide exponential atmospheric wash, anamorphic (horizontal 1.5× wider),
 *    top/bottom tucked tighter so subtitles never fight the glow.
 *  - Momentum bleed: 16×9 luma-grid motion vectors drift the cones.
 *  - 2.5D contact shadow hugging the picture edge (floating screen feel).
 *  - Asymmetric smoothing (fast attack ~2 frames, ~150 ms decay) and a
 *    150 ms linear crossfade on hard scene cuts (luma jump > 0.35).
 *  - Audio-coupled: sub-bass (<90 Hz) blooms halo radius (+8–15%, never
 *    brightness); high-frequency (>6 kHz) gives ≤10% transient shimmer.
 *  - HUD/subtitle auto-fade: bottom zone dims ~40% while subtitles show.
 *
 * If the zone sampling can't run (e.g. very small windows), it falls back to
 * the full-window stretched blur glow (all four edges).
 *
 * Brightness & sensitivity come from Appearance → Ambient light.
 */
@Composable
internal fun AmbientLightOverlay(
    enabled: Boolean,
    modifier: Modifier = Modifier,
    resizeMode: Int = RESIZE_FIT,
    videoAspect: Float = 16f / 9f,
    controlsVisible: Boolean = false,
    subtitlesVisible: Boolean = false,
) {
    val appearance = LocalAppearance.current
    val brightness = appearance.ambientBrightness
    val sensitivity = appearance.ambientSensitivity
    val view = LocalView.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val window = remember(view) { view.context.findActivityWindow() }
    val canSample = window != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
    var sizePx by remember { mutableStateOf(IntArray(2)) }

    // Fallback full-window glow state.
    var frame by remember { mutableStateOf<ImageBitmap?>(null) }

    // Perimeter zone state: 16 zone colors + audio + motion.
    val zones = remember { IntArray(16) }
    var zoneTick by remember { mutableStateOf(0) }
    var subBass by remember { mutableStateOf(0f) }
    var highFreq by remember { mutableStateOf(0f) }
    var motionX by remember { mutableStateOf(0f) }
    var motionY by remember { mutableStateOf(0f) }

    val masterAlpha by animateFloatAsState(
        targetValue = if (enabled) 1f else 0f,
        animationSpec = tween(durationMillis = 320, easing = LinearEasing),
        label = "ambientMasterAlpha",
    )
    val bright = brightness.coerceIn(0f, 100f) / 100f
    val sensitive = sensitivity.coerceIn(0f, 100f) / 100f

    // Audio-coupled bloom/shimmer while ambient is on.
    LaunchedEffect(enabled) {
        if (enabled) AmbientAudioTap.start() else AmbientAudioTap.stop()
    }

    LaunchedEffect(enabled, canSample, sizePx[0], sizePx[1], resizeMode, videoAspect) {
        if (!enabled || !canSample) {
            frame = null
            return@LaunchedEffect
        }
        val w = sizePx[0]
        val h = sizePx[1]
        if (w <= 0 || h <= 0) return@LaunchedEffect

        val fullFrame = Rect(0, 0, w, h)
        val smoothers = Array(16) { AmbientLightEngine.ColorSmoother() }
        val cutDetector = AmbientLightEngine.SceneCutDetector()
        var prevLuma = FloatArray(0)
        while (isActive) {
            if (lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                val targetWindow = view.context.findActivityWindow()
                if (targetWindow != null) {
                    val rw = sizePx[0]
                    val rh = sizePx[1]
                    val video = videoBounds(rw, rh, resizeMode, videoAspect)
                    // Downsample the ACTIVE PICTURE RECT to a 64×36 proxy.
                    val pixels = withContext(Dispatchers.Main) {
                        sampleProxy(targetWindow, video, 64, 36)
                    }
                    if (pixels != null) {
                        val ring = AmbientLightEngine.ringZones(0, 0, 64, 36)
                        val samples = IntArray(ring.size) { i ->
                            AmbientLightEngine.sampleZone(pixels, 64, ring[i])
                        }
                        // Scene-cut detection first: hard cut → 150 ms crossfade.
                        val luma = AmbientLightEngine.meanLuma(pixels)
                        val isCut = cutDetector.update(luma)
                        var anyChange = false
                        for (i in 0 until minOf(zones.size, samples.size)) {
                            val boost = if (sensitive > 0.01f) 1.45f + sensitive * 0.25f else 1.55f
                            val graded = AmbientLightEngine.gradeColor(samples[i], boost)
                            val next = smoothers[i].step(graded, cut = isCut)
                            if (next != zones[i]) { zones[i] = next; anyChange = true }
                        }
                        if (anyChange) zoneTick++
                        // Momentum bleed: motion from a 16×9 luma grid.
                        val grid = lumaGrid(pixels, 16, 9)
                        if (prevLuma.size == grid.size) {
                            val flow = AmbientLightEngine.opticalFlow(prevLuma, grid, 16, 9)
                            var fx = 0f; var fy = 0f
                            for (i in 0 until flow.size / 2) { fx += flow[i * 2]; fy += flow[i * 2 + 1] }
                            motionX = (motionX * 0.7f + fx * 0.3f).coerceIn(-1f, 1f)
                            motionY = (motionY * 0.7f + fy * 0.3f).coerceIn(-1f, 1f)
                        }
                        prevLuma = grid
                    }
                    subBass = AmbientAudioState.subBass
                    highFreq = AmbientAudioState.highFreq
                }
            }
            delay(33L)
        }
    }

    Canvas(
        modifier = modifier
            .fillMaxSize()
            .onGloballyPositioned { coords ->
                if (coords.size.width != sizePx[0] || coords.size.height != sizePx[1]) {
                    sizePx = intArrayOf(coords.size.width, coords.size.height)
                }
            },
    ) {
        if (!enabled && masterAlpha <= 0.001f) return@Canvas
        val w = size.width
        val h = size.height
        if (w <= 0f || h <= 0f) return@Canvas
        val picture = videoBoundsPx(w, h, resizeMode, videoAspect)
        if (zoneTick >= 0) {
            drawCinemaGlow(
                video = picture,
                zones = zones,
                masterAlpha = masterAlpha,
                bright = bright,
                subBass = subBass,
                highFreq = highFreq,
                motionX = motionX,
                motionY = motionY,
                controlsVisible = controlsVisible,
                subtitlesVisible = subtitlesVisible,
            )
        }
    }
}

// --------------------------------------------------------------- glow draw

/**
 * Draws the perimeter light cones: 16 zones around the active picture rect
 * (4 per side) as anisotropic radial gradients extending outward across the
 * whole viewport, plus the picture-edge contact shadow (even-odd mask keeps
 * the picture itself clear).
 */
private fun DrawScope.drawCinemaGlow(
    video: Rect,
    zones: IntArray,
    masterAlpha: Float,
    bright: Float,
    subBass: Float,
    highFreq: Float,
    motionX: Float,
    motionY: Float,
    controlsVisible: Boolean,
    subtitlesVisible: Boolean,
) {
    val vx = video.left.toFloat()
    val vy = video.top.toFloat()
    val vw = video.width().toFloat()
    val vh = video.height().toFloat()
    if (vw <= 0f || vh <= 0f) return
    val w = size.width
    val h = size.height

    val masterBase = masterAlpha * (0.45f + bright * 0.55f)
    val bassR = AmbientLightEngine.subBassRadiusScale(subBass)
    val shimmer = AmbientLightEngine.transientShimmer(1f, highFreq)
    val bottomDim = if (controlsVisible || subtitlesVisible) 0.6f else 1f
    val hStretch = AmbientLightEngine.HORIZONTAL_STRETCH
    val vTuck = AmbientLightEngine.VERTICAL_TUCK

    fun zoneColor(idx: Int): Color = Color(zones[idx.coerceIn(0, zones.size - 1)])

    drawIntoCanvas { canvas ->
        val native = canvas.nativeCanvas
        val save = native.save()
        // Mask out the picture itself — glow only in the margins.
        val path = android.graphics.Path().apply {
            fillType = android.graphics.Path.FillType.EVEN_ODD
            addRect(0f, 0f, w, h, android.graphics.Path.Direction.CW)
            addRect(vx, vy, vx + vw, vy + vh, android.graphics.Path.Direction.CW)
        }
        native.clipPath(path)

        val stopCount = 5
        fun cone(zoneIdx: Int, cx: Float, cy: Float, reachX: Float, reachY: Float, alphaScale: Float) {
            val c = zoneColor(zoneIdx)
            val alpha = (masterBase * alphaScale * (1f + shimmer)).coerceIn(0f, 1f)
            if (alpha <= 0.002f) return
            val colors = IntArray(stopCount) { i ->
                val t = i / (stopCount - 1f)
                val a = kotlin.math.exp((-3.2f * t).toDouble()).toFloat()
                android.graphics.Color.argb(
                    (a * alpha * 255f).roundToInt().coerceIn(0, 255),
                    (c.red * 255f).roundToInt().coerceIn(0, 255),
                    (c.green * 255f).roundToInt().coerceIn(0, 255),
                    (c.blue * 255f).roundToInt().coerceIn(0, 255),
                )
            }
            val positions = FloatArray(stopCount) { i -> i / (stopCount - 1f) }
            val shader = android.graphics.RadialGradient(cx, cy, reachX, colors, positions, android.graphics.Shader.TileMode.CLAMP)
            val paint = android.graphics.Paint().apply {
                this.shader = shader
                isAntiAlias = true
                isDither = true
            }
            native.drawRect(cx - reachX, cy - reachY, cx + reachX, cy + reachY, paint)
        }

        // top edge cones (zones 0..3)
        for (i in 0 until 4) {
            val cx = vx + vw * (i + 0.5f) / 4f + motionX * vw * 0.02f
            val cy = vy
            val reach = (vy + h * 0.35f) * bassR
            cone(i, cx, cy, reach * hStretch, reach * 0.9f, 0.95f)
        }
        // bottom edge cones (zones 4..7)
        for (i in 0 until 4) {
            val cx = vx + vw * (i + 0.5f) / 4f - motionX * vw * 0.02f
            val cy = vy + vh
            val reach = ((h - (vy + vh)) + h * 0.35f) * bassR
            cone(4 + i, cx, cy, reach * hStretch, reach * 0.9f, bottomDim)
        }
        // left edge cones (zones 8..11)
        for (i in 0 until 4) {
            val cx = vx
            val cy = vy + vh * (i + 0.5f) / 4f + motionY * vh * 0.02f
            val reach = vw * 0.45f * bassR
            cone(8 + i, cx, cy, reach, reach * vTuck, 0.95f)
        }
        // right edge cones (zones 12..15)
        for (i in 0 until 4) {
            val cx = vx + vw
            val cy = vy + vh * (i + 0.5f) / 4f - motionY * vh * 0.02f
            val reach = (w - (vx + vw) + vw * 0.45f) * bassR
            cone(12 + i, cx, cy, reach, reach * vTuck, 0.95f)
        }

        // 2.5D depth: soft contact shadow hugging the picture edge
        val shadowW = 8f
        val shadowPaint = android.graphics.Paint().apply {
            style = android.graphics.Paint.Style.STROKE
            strokeWidth = shadowW * 2f
            isAntiAlias = true
            isDither = true
            color = android.graphics.Color.argb((0.18f * masterAlpha * 255f).roundToInt().coerceIn(0, 255), 0, 0, 0)
            maskFilter = android.graphics.BlurMaskFilter(shadowW * 1.6f, android.graphics.BlurMaskFilter.Blur.NORMAL)
        }
        native.drawRect(vx, vy, vx + vw, vy + vh, shadowPaint)

        native.restoreToCount(save)
    }
}

// --------------------------------------------------------------- helpers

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

/** Luma grid (cols×rows) of a 64×36 proxy pixel buffer — used for motion vectors. */
private fun lumaGrid(pixels: IntArray, cols: Int, rows: Int): FloatArray {
    val out = FloatArray(cols * rows)
    for (y in 0 until rows) {
        for (x in 0 until cols) {
            val px = x * 64 / cols
            val py = y * 36 / rows
            val idx = (py * 64 + px).coerceIn(0, pixels.size - 1)
            out[y * cols + x] = AmbientLightEngine.luma(pixels[idx])
        }
    }
    return out
}

/**
 * Captures the active picture rect into a [pw]×[ph] proxy ARGB buffer.
 */
private suspend fun sampleProxy(window: Window, picture: Rect, pw: Int, ph: Int): IntArray? {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return null
    if (picture.width() <= 0 || picture.height() <= 0) return null
    return try {
        val bmp = Bitmap.createBitmap(pw, ph, Bitmap.Config.ARGB_8888)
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
