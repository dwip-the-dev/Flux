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
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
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
 * Ambilight-style glow around the video.
 *
 * Two presets (Settings → Appearance → Ambient light):
 *  - Subtle (default): the classic full-window blur glow stretched across the
 *    whole overlay (all four sides, no aspect guesswork).
 *  - Cinema ("insane" mode, [cinema] = true): a HDR-punch pipeline —
 *    perimeter ring sampled from the ACTIVE PICTURE RECT (never the black
 *    letterbox bars), peak-weighted zone colors, saturation boost + skin-tone
 *    damping + dark-floor, directional anisotropic radial light cones with
 *    tight bezel cores and exponential atmospheric wash, anamorphic stretch,
 *    sub-pixel motion drift (momentum bleed), scene-cut 150 ms crossfade,
 *    fast-attack/medium-decay smoothing, audio-coupled sub-bass bloom and
 *    high-frequency shimmer, inner contact-shadow vignette, and dithering.
 *
 * Brightness & sensitivity come from Appearance → Ambient light.
 */
@Composable
internal fun AmbientLightOverlay(
    enabled: Boolean,
    modifier: Modifier = Modifier,
    resizeMode: Int = RESIZE_FIT,
    videoAspect: Float = 16f / 9f,
    cinema: Boolean = false,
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

    // Subtle (classic) state: one full-window blurred image.
    var frame by remember { mutableStateOf<ImageBitmap?>(null) }

    // Cinema state: 16 perimeter zone colors (0..15) + audio energies.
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

    // Audio tap only while cinema + enabled + resumed.
    LaunchedEffect(cinema, enabled) {
        if (cinema && enabled) AmbientAudioTap.start() else AmbientAudioTap.stop()
    }

    LaunchedEffect(enabled, cinema, canSample, sizePx[0], sizePx[1], resizeMode, videoAspect) {
        if (!enabled || !canSample) {
            frame = null
            return@LaunchedEffect
        }
        val w = sizePx[0]
        val h = sizePx[1]
        if (w <= 0 || h <= 0) return@LaunchedEffect

        if (!cinema) {
            // ----- Subtle: full-window sample stretched across the overlay
            val fullFrame = Rect(0, 0, w, h)
            while (isActive) {
                if (lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                    val targetWindow = view.context.findActivityWindow()
                    if (targetWindow != null) {
                        val sampled = withContext(Dispatchers.Main) {
                            samplePicture(targetWindow, fullFrame)
                        }
                        if (sampled != null) {
                            frame = if (sensitive > 0.01f) brightenFrame(sampled, sensitive) else sampled
                        }
                    }
                }
                delay(33L)
            }
        } else {
            // ----- Cinema: sample the ACTIVE PICTURE RECT only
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
                        // Downsample the picture rect to a 64×36 proxy buffer.
                        val proxyW = 64
                        val proxyH = 36
                        val pixels = withContext(Dispatchers.Main) {
                            sampleProxy(targetWindow, video, proxyW, proxyH)
                        }
                        if (pixels != null) {
                            // Sample the 16 perimeter zones from the proxy.
                            val ring = AmbientLightEngine.ringZones(0, 0, proxyW, proxyH)
                            val samples = IntArray(ring.size)
                            for (i in ring.indices) {
                                samples[i] = AmbientLightEngine.sampleZone(pixels, proxyW, ring[i])
                            }
                            // Scene-cut detection first: a hard cut switches the
                            // smoother to a 150 ms linear crossfade.
                            val luma = AmbientLightEngine.meanLuma(pixels)
                            val isCut = cutDetector.update(luma)
                            // Grade + temporal smoothing per zone.
                            var anyChange = false
                            for (i in 0 until minOf(zones.size, samples.size)) {
                                val t = AmbientLightEngine.gradeColor(samples[i], if (sensitive > 0.01f) 1.45f + sensitive * 0.25f else 1.55f)
                                val next = smoothers[i].step(t, cut = isCut)
                                if (next != zones[i]) { zones[i] = next; anyChange = true }
                            }
                            if (anyChange) zoneTick++
                            // Motion (momentum bleed): mean luma grid 16×9.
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
            .then(
                if (!cinema) Modifier.graphicsLayer { renderEffect = blurEffect } else Modifier,
            ),
    ) {
        if ((!enabled && masterAlpha <= 0.001f)) return@Canvas
        val w = size.width
        val h = size.height
        if (w <= 0f || h <= 0f) return@Canvas
        val picture = videoBoundsPx(w, h, resizeMode, videoAspect)
        if (!cinema) {
            if (currentFrame != null) drawFullScreenGlow(currentFrame, picture, masterAlpha, bright)
        } else {
            // force recomposition-dependent redraws on zone changes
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
}

// --------------------------------------------------------------- cinema glow

/**
 * Draws the Cinema preset: 16 perimeter zone light cones (annotated per side)
 * as anisotropic radial gradients extending outward from the active video
 * rect across the whole viewport, plus a contact-shadow vignette around the
 * picture edge.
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

    // Zone side order from AmbientLightEngine.ringZones: for each i 0..3:
    // [top, bottom, left, right] -> zones[0..3]=top, [4..7]=bottom,
    // [8..11]=left, [12..15]=right.
    fun zoneColor(idx: Int): Color {
        val c = zones[idx.coerceIn(0, zones.size - 1)]
        return Color(c)
    }

    // HUD/subtitle auto-fade: dim the bottom edge ~40% when controls or
    // subtitles are visible.
    val bottomDim = if (controlsVisible || subtitlesVisible) 0.6f else 1f

    // Anamorphic: horizontal cones are 1.5× wider than vertical.
    val hStretch = AmbientLightEngine.HORIZONTAL_STRETCH
    val vTuck = AmbientLightEngine.VERTICAL_TUCK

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

        // Each side gets 4 cones from its 4 zones. Radial gradient from the
        // zone center on the picture edge outward: tight bright core + wide
        // exponential wash via a multi-stop radial gradient.
        val stopCount = 5
        fun cone(zoneIdx: Int, cx: Float, cy: Float, spread: Float, reachX: Float, reachY: Float, alphaScale: Float) {
            val c = zoneColor(zoneIdx)
            val alpha = (masterBase * alphaScale * (1f + shimmer)).coerceIn(0f, 1f)
            if (alpha <= 0.002f) return
            val colors = IntArray(stopCount) { i ->
                val t = i / (stopCount - 1f)
                // smooth falloff: bright core near the edge, long tail
                val a = kotlin.math.exp((-3.2f * t).toDouble()).toFloat()
                val col = android.graphics.Color.argb(
                    (a * alpha * 255f).roundToInt().coerceIn(0, 255),
                    (c.red * 255f).roundToInt().coerceIn(0, 255),
                    (c.green * 255f).roundToInt().coerceIn(0, 255),
                    (c.blue * 255f).roundToInt().coerceIn(0, 255),
                )
                col
            }
            val positions = FloatArray(stopCount) { i -> i / (stopCount - 1f) }
            val shader = android.graphics.RadialGradient(cx, cy, reachX, colors, positions, android.graphics.Shader.TileMode.CLAMP)
            val paint = android.graphics.Paint().apply {
                this.shader = shader
                isAntiAlias = true
                isDither = true
                this.alpha = 255
            }
            native.drawRect(cx - reachX, cy - reachY, cx + reachX, cy + reachY, paint)
        }

        // --- top edge cones (zones 0..3)
        val topConeAlpha = 0.95f
        for (i in 0 until 4) {
            val cx = vx + vw * (i + 0.5f) / 4f + motionX * vw * 0.02f
            val cy = vy
            val reach = (vy + h * 0.35f) * bassR
            cone(i, cx, cy, vw / 4f, reach * hStretch, reach * 0.9f, topConeAlpha)
        }
        // --- bottom edge cones (zones 4..7)
        for (i in 0 until 4) {
            val cx = vx + vw * (i + 0.5f) / 4f - motionX * vw * 0.02f
            val cy = vy + vh
            val reach = ((h - (vy + vh)) + h * 0.35f) * bassR
            cone(4 + i, cx, cy, vw / 4f, reach * hStretch, reach * 0.9f, bottomDim)
        }
        // --- left edge cones (zones 8..11)
        for (i in 0 until 4) {
            val cx = vx
            val cy = vy + vh * (i + 0.5f) / 4f + motionY * vh * 0.02f
            val reach = vw * 0.45f * bassR
            cone(8 + i, cx, cy, vh / 4f, reach, reach * vTuck, 0.95f)
        }
        // --- right edge cones (zones 12..15)
        for (i in 0 until 4) {
            val cx = vx + vw
            val cy = vy + vh * (i + 0.5f) / 4f - motionY * vh * 0.02f
            val reach = (w - (vx + vw) + vw * 0.45f) * bassR
            cone(12 + i, cx, cy, vh / 4f, reach, reach * vTuck, 0.95f)
        }

        // --- 2.5D depth: soft contact shadow hugging the picture edge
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

/** Luma grid (cols×rows) of a proxy pixel buffer — used for motion vectors. */
private fun lumaGrid(pixels: IntArray, cols: Int, rows: Int): FloatArray {
    val out = FloatArray(cols * rows)
    val pw = 64
    for (y in 0 until rows) {
        for (x in 0 until cols) {
            val px = x * pw / cols
            val py = y * 36 / rows
            val idx = (py * pw + px).coerceIn(0, pixels.size - 1)
            out[y * cols + x] = AmbientLightEngine.luma(pixels[idx])
        }
    }
    return out
}

// ------------------------------------------------ Subtle (classic) glow draw

/**
 * Subtle preset: the sampled whole-window frame stretched across the entire
 * overlay at 6% overfill, blurred (80f, Clamp) by the graphicsLayer, with the
 * picture rect masked out. One scale for all edges.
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
 * Captures the whole window at a small resolution (long edge ~160 px).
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

/**
 * Captures the active picture rect into a [pw]×[ph] proxy ARGB buffer.
 * Returns null while the frame is not available (paused/secure).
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
