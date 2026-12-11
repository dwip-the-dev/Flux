package com.dwip.flux.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import androidx.palette.graphics.Palette
import coil.ImageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import coil.size.Precision
import coil.size.Size
import com.dwip.flux.FluxApp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sign
import kotlin.math.sin

/**
 * Artwork-derived tint roles (research P0-3/D1), as opaque ARGB [Int]s in
 * `android.graphics.Color` / Compose `Color(argb)` format.
 *
 * Intended use (wired by the integrator, not here): [heroGlow] is a large
 * soft glow behind hero artwork, [ambientSurface] a very dark page-surface
 * wash, [accentOnDark] a foreground accent (text/icon) on dark surfaces,
 * and [accentFill] a filled control background at the same lightness as
 * [heroGlow] (pair it with white content).
 *
 * Grey / near-grey artwork yields [FALLBACK] (neutral indigo) values
 * computed through the same OKLCH pipeline; see [ArtworkTint].
 */
data class ArtworkTintRoles(
    val heroGlow: Int,
    val ambientSurface: Int,
    val accentOnDark: Int,
    val accentFill: Int,
) {
    companion object {
        /** Neutral-indigo fallback for low-chroma artwork. See [ArtworkTint.FALLBACK_ROLES]. */
        val FALLBACK: ArtworkTintRoles
            get() = ArtworkTint.FALLBACK_ROLES
    }
}

/** A colour in OKLCH space. [hueDegrees] is normalized to `0..<360` by consumers. */
data class OklchColor(
    val lightness: Double,
    val chroma: Double,
    val hueDegrees: Double,
) {
    /** Oklab `a` component (`C * cos(H)`). */
    val a: Double
        get() = chroma * cos(hueDegrees * PI / 180.0)

    /** Oklab `b` component (`C * sin(H)`). */
    val b: Double
        get() = chroma * sin(hueDegrees * PI / 180.0)
}

/** Unclamped linear-sRGB channels (nominally `0..1` only inside the sRGB gamut). */
data class LinearSrgbColor(
    val r: Double,
    val g: Double,
    val b: Double,
)

/**
 * Pure OKLCH math (Bjorn Ottosson matrices), no Android types, `Double`
 * throughout for test-friendly precision.
 *
 * Encoding a colour to an ARGB int is gamut-safe: chroma is reduced
 * iteratively (bisection on C, hue and lightness untouched) until every
 * linear channel lies in `[0,1]`, so out-of-gamut requests degrade to the
 * nearest in-gamut colour on the same hue ray instead of clipping channels
 * independently (which would shift hue).
 */
object OklchMath {

    /** Gamut tolerance kept tiny so boundary greys do not loop on float error. */
    private const val GAMUT_EPSILON = 1e-7

    /** Bisection rounds on chroma; 32 halvings pin C far below 8-bit resolution. */
    private const val CHROMA_BISECTION_ROUNDS = 32

    /** sRGB ARGB int -> OKLCH (alpha ignored). */
    fun srgbArgbToOklch(argb: Int): OklchColor {
        val r = srgbToLinear(((argb shr 16) and 0xFF) / 255.0)
        val g = srgbToLinear(((argb shr 8) and 0xFF) / 255.0)
        val b = srgbToLinear((argb and 0xFF) / 255.0)

        val lmsL = cubeRoot(0.4122214708 * r + 0.5363325363 * g + 0.0514459929 * b)
        val lmsM = cubeRoot(0.2119034982 * r + 0.6806995451 * g + 0.1073969566 * b)
        val lmsS = cubeRoot(0.0883024619 * r + 0.2817188376 * g + 0.6299787005 * b)

        val lightness = 0.2104542553 * lmsL + 0.7936177850 * lmsM - 0.0040720468 * lmsS
        val a = 1.9779984951 * lmsL - 2.4285922050 * lmsM + 0.4505937099 * lmsS
        val bOklab = 0.0259040371 * lmsL + 0.7827717662 * lmsM - 0.8086757660 * lmsS

        val chroma = hypot(a, bOklab)
        val hue = normalizeHue(atan2(bOklab, a) * 180.0 / PI)
        return OklchColor(lightness, chroma, hue)
    }

    /** OKLCH -> opaque sRGB ARGB int, with gamut-safe chroma reduction applied first. */
    fun oklchToSrgbArgb(color: OklchColor): Int =
        oklchToSrgbArgb(color.lightness, color.chroma, color.hueDegrees)

    /** OKLCH -> opaque sRGB ARGB int, with gamut-safe chroma reduction applied first. */
    fun oklchToSrgbArgb(lightness: Double, chroma: Double, hueDegrees: Double): Int {
        val mapped = reduceChromaToGamut(lightness, chroma, hueDegrees)
        val linear = linearSrgbFromOklch(mapped)
        val r = encodeChannel(linear.r)
        val g = encodeChannel(linear.g)
        val b = encodeChannel(linear.b)
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }

    /** OKLCH -> unclamped linear sRGB (channels may leave `0..1` when out of gamut). */
    fun linearSrgbFromOklch(color: OklchColor): LinearSrgbColor =
        linearSrgbFromOklch(color.lightness, color.chroma, color.hueDegrees)

    /** OKLCH -> unclamped linear sRGB (channels may leave `0..1` when out of gamut). */
    fun linearSrgbFromOklch(lightness: Double, chroma: Double, hueDegrees: Double): LinearSrgbColor {
        val safeChroma = chroma.takeIf { it.isFinite() }?.coerceAtLeast(0.0) ?: 0.0
        val hueRad = normalizeHue(hueDegrees.takeIf { it.isFinite() } ?: 0.0) * PI / 180.0
        val a = safeChroma * cos(hueRad)
        val b = safeChroma * sin(hueRad)
        val lightnessSafe = lightness.takeIf { it.isFinite() }?.coerceIn(0.0, 1.0) ?: 0.0

        val lmsL = lightnessSafe + 0.3963377774 * a + 0.2158037573 * b
        val lmsM = lightnessSafe - 0.1055613458 * a - 0.0638541728 * b
        val lmsS = lightnessSafe - 0.0894841775 * a - 1.2914855480 * b
        val l = lmsL.pow(3.0)
        val m = lmsM.pow(3.0)
        val s = lmsS.pow(3.0)

        return LinearSrgbColor(
            r = 4.0767416621 * l - 3.3077115913 * m + 0.2309699292 * s,
            g = -1.2684380046 * l + 2.6097574011 * m - 0.3413193965 * s,
            b = -0.0041960863 * l - 0.7034186147 * m + 1.7076147010 * s,
        )
    }

    /** [color] with chroma reduced (lightness/hue preserved) until it fits sRGB. */
    fun reduceChromaToGamut(color: OklchColor): OklchColor =
        reduceChromaToGamut(color.lightness, color.chroma, color.hueDegrees)

    /**
     * Colour with chroma reduced (lightness/hue preserved) until it fits sRGB.
     * Bisection between the in-gamut grey (`C = 0`) and the requested chroma,
     * so boundary colours (e.g. pure green) keep essentially all their chroma
     * instead of taking one coarse reduction step past the gamut edge.
     */
    fun reduceChromaToGamut(lightness: Double, chroma: Double, hueDegrees: Double): OklchColor {
        val safeLightness = lightness.takeIf { it.isFinite() }?.coerceIn(0.0, 1.0) ?: 0.0
        val safeHue = normalizeHue(hueDegrees.takeIf { it.isFinite() } ?: 0.0)
        val safeChroma = chroma.takeIf { it.isFinite() }?.coerceAtLeast(0.0) ?: 0.0

        if (linearSrgbFromOklch(safeLightness, safeChroma, safeHue).inGamut()) {
            return OklchColor(safeLightness, safeChroma, safeHue)
        }
        var low = 0.0
        var high = safeChroma
        repeat(CHROMA_BISECTION_ROUNDS) {
            val mid = (low + high) / 2.0
            if (linearSrgbFromOklch(safeLightness, mid, safeHue).inGamut()) {
                low = mid
            } else {
                high = mid
            }
        }
        return OklchColor(safeLightness, low, safeHue)
    }

    private fun LinearSrgbColor.inGamut(): Boolean =
        r in -GAMUT_EPSILON..1.0 + GAMUT_EPSILON &&
            g in -GAMUT_EPSILON..1.0 + GAMUT_EPSILON &&
            b in -GAMUT_EPSILON..1.0 + GAMUT_EPSILON

    private fun encodeChannel(linear: Double): Int {
        val clamped = linear.coerceIn(0.0, 1.0)
        val encoded = if (clamped <= 0.0031308) {
            clamped * 12.92
        } else {
            1.055 * clamped.pow(1.0 / 2.4) - 0.055
        }
        return (encoded * 255.0).roundToInt().coerceIn(0, 255)
    }

    private fun srgbToLinear(channel: Double): Double =
        if (channel <= 0.04045) {
            channel / 12.92
        } else {
            ((channel + 0.055) / 1.055).pow(2.4)
        }

    private fun cubeRoot(value: Double): Double = sign(value) * abs(value).pow(1.0 / 3.0)

    private fun normalizeHue(hueDegrees: Double): Double {
        val remainder = hueDegrees % 360.0
        return if (remainder < 0.0) remainder + 360.0 else remainder
    }
}

/**
 * Re-roling: turns a dominant artwork colour into tint roles by keeping its
 * hue, fixing role lightnesses, and capping chroma per role (see
 * [ArtworkTintRoles]). Out-of-gamut results are handled by [OklchMath].
 *
 * Low-chroma sources (`C < `[LOW_CHROMA_THRESHOLD]) carry no usable hue, so
 * they yield the neutral-indigo [FALLBACK_ROLES] instead: computed through
 * the same pipeline from H285 / C0.05, with hero glow at L0.30 (the research
 * fallback constants), ambient at L0.14 with half the fallback chroma, and
 * the accent roles at their usual lightnesses.
 */
object ArtworkTint {

    const val LOW_CHROMA_THRESHOLD = 0.03

    const val FALLBACK_HUE_DEGREES = 285.0
    const val FALLBACK_CHROMA = 0.05
    const val FALLBACK_HERO_LIGHTNESS = 0.30

    /** Neutral-indigo roles for grey/low-chroma artwork (or no usable swatch). */
    val FALLBACK_ROLES: ArtworkTintRoles = ArtworkTintRoles(
        heroGlow = OklchMath.oklchToSrgbArgb(
            FALLBACK_HERO_LIGHTNESS, FALLBACK_CHROMA, FALLBACK_HUE_DEGREES,
        ),
        ambientSurface = OklchMath.oklchToSrgbArgb(
            0.14, FALLBACK_CHROMA * 0.5, FALLBACK_HUE_DEGREES,
        ),
        accentOnDark = OklchMath.oklchToSrgbArgb(
            0.72, FALLBACK_CHROMA, FALLBACK_HUE_DEGREES,
        ),
        accentFill = OklchMath.oklchToSrgbArgb(
            0.32, FALLBACK_CHROMA, FALLBACK_HUE_DEGREES,
        ),
    )

    /** Roles for a dominant swatch ARGB int (alpha ignored). */
    fun rolesForArgb(argb: Int): ArtworkTintRoles =
        rolesForOklch(OklchMath.srgbArgbToOklch(argb))

    /** Roles for a dominant colour already in OKLCH. */
    fun rolesForOklch(source: OklchColor): ArtworkTintRoles {
        if (!source.chroma.isFinite() ||
            !source.hueDegrees.isFinite() ||
            source.chroma < LOW_CHROMA_THRESHOLD
        ) {
            return FALLBACK_ROLES
        }
        val chroma = source.chroma
        val hue = source.hueDegrees
        return ArtworkTintRoles(
            // Large soft glow: mid-dark, chroma-capped so it stays a wash.
            heroGlow = OklchMath.oklchToSrgbArgb(0.32, minOf(chroma, 0.16), hue),
            // Page surface wash: near-black, half the source chroma, capped at 0.05.
            ambientSurface = OklchMath.oklchToSrgbArgb(0.14, minOf(chroma * 0.5, 0.05), hue),
            // Foreground accent on dark surfaces.
            accentOnDark = OklchMath.oklchToSrgbArgb(0.72, minOf(chroma, 0.12), hue),
            // Small filled controls: hero lightness, higher chroma cap so fills stay vivid.
            accentFill = OklchMath.oklchToSrgbArgb(0.32, minOf(chroma, 0.20), hue),
        )
    }

    /**
     * Pure candidate test behind the Palette filter: rejects near-black
     * (`L < 0.08`), near-white (`L > 0.92`) and grey (`C < 0.03`) swatches so
     * letterbox bars / white backgrounds / greyscale art cannot win over a
     * usable hue. Unused by the pure re-roling above (which falls back).
     */
    fun isPaletteCandidateArgb(argb: Int): Boolean {
        val oklch = OklchMath.srgbArgbToOklch(argb)
        return oklch.lightness in 0.08..0.92 && oklch.chroma >= LOW_CHROMA_THRESHOLD
    }
}

/**
 * Tiny access-order LRU for tint results, keyed by `"<sizePx>:<url>"`.
 * Synchronized; safe to call from any thread. Kept free of Coil/Android
 * types so eviction behaviour is unit-testable.
 */
class ArtworkTintCache(
    private val maxEntries: Int = DEFAULT_MAX_ENTRIES,
) {
    init {
        require(maxEntries > 0) { "maxEntries must be positive" }
    }

    private val lock = Any()
    private val entries = LinkedHashMap<String, ArtworkTintRoles>(16, 0.75f, true)

    /** Returns the cached roles (promoting the entry), or null on a miss. */
    fun get(key: String): ArtworkTintRoles? = synchronized(lock) { entries[key] }

    /** Stores [value] under [key], evicting least-recently-used entries past the cap. */
    fun put(key: String, value: ArtworkTintRoles) {
        synchronized(lock) {
            entries[key] = value
            while (entries.size > maxEntries) {
                val eldest = entries.keys.first()
                entries.remove(eldest)
            }
        }
    }

    /** Membership test that does not affect eviction order. */
    fun containsKey(key: String): Boolean = synchronized(lock) { entries.containsKey(key) }

    val size: Int
        get() = synchronized(lock) { entries.size }

    fun clear() {
        synchronized(lock) { entries.clear() }
    }

    companion object {
        const val DEFAULT_MAX_ENTRIES = 24
    }
}

private object ArtworkTintPaletteFilter : Palette.Filter {
    // Palette.Filter's abstract method in palette 1.0.0 is isAllowed(rgb, hsl).
    override fun isAllowed(rgb: Int, hsl: FloatArray): Boolean =
        ArtworkTint.isPaletteCandidateArgb(rgb)
}

/**
 * Loads hero/detail artwork at thumbnail size via Coil, extracts a dominant
 * hue with AndroidX Palette, and converts it to [ArtworkTintRoles].
 *
 * Integrator contract:
 * - Call **only** for hero/detail artwork (one URL at a time while it is
 *   on screen), never per poster row: a call decodes up to 64x64 px and
 *   runs Palette. Results are memoised in a 24-entry LRU keyed by URL.
 * - Preferred call: `ArtworkTintExtractor.tintFor(context, imageLoader, url)`
 *   (Coil 2.x `ImageLoader` exposes no `Context` and `ImageRequest.Builder`
 *   requires one). The two-argument overload below, using the application
 *   context, exists for call sites that only hold an `ImageLoader`.
 * - Safe to call from any dispatcher; Palette generation always runs on
 *   [Dispatchers.Default] and never blocks the caller thread.
 * - Returns `null` when the image cannot be loaded (integrator keeps the
 *   default theme); grey artwork whose swatches are all filtered out
 *   returns [ArtworkTintRoles.FALLBACK] instead of null.
 * - Never throws for load/extract failures (cancellation still propagates).
 */
object ArtworkTintExtractor {

    /** Longest-edge sample size in px; also the cache-key size bucket. */
    const val SAMPLE_SIZE_PX = 64

    private const val MAX_PALETTE_COLORS = 16
    private const val MAX_PALETTE_PIXELS = 4096

    private val cache = ArtworkTintCache()

    internal fun cacheKey(url: String, sizePx: Int = SAMPLE_SIZE_PX): String = "$sizePx:$url"

    fun clearCache() {
        cache.clear()
    }

    /**
     * Tint roles for [url], or null if the artwork cannot be loaded/extracted.
     * [context] is only used to build the Coil request (any context works;
     * the application context is fine).
     */
    suspend fun tintFor(
        context: Context,
        imageLoader: ImageLoader,
        url: String,
    ): ArtworkTintRoles? {
        if (url.isBlank()) return null
        val key = cacheKey(url)
        cache.get(key)?.let { return it }
        return withContext(Dispatchers.Default) {
            try {
                cache.get(key)?.let { return@withContext it }
                val roles = extractRoles(context, imageLoader, url)
                    ?: return@withContext null
                cache.put(key, roles)
                roles
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
        }
    }

    /** Tint roles for [url], or null if the artwork cannot be loaded/extracted. */
    suspend fun tintFor(imageLoader: ImageLoader, url: String): ArtworkTintRoles? {
        val context = runCatching { FluxApp.instance.applicationContext }.getOrNull()
            ?: return null
        return tintFor(context, imageLoader, url)
    }

    private suspend fun extractRoles(
        context: Context,
        imageLoader: ImageLoader,
        url: String,
    ): ArtworkTintRoles? {
        val request = ImageRequest.Builder(context)
            .data(url)
            .size(Size(SAMPLE_SIZE_PX, SAMPLE_SIZE_PX))
            .precision(Precision.INEXACT)
            // Palette reads pixels, so a hardware bitmap is unusable here.
            .allowHardware(false)
            // Distinct decode from poster/backdrop buckets for the same URL.
            .memoryCacheKey("artwork-tint:$SAMPLE_SIZE_PX:$url")
            .build()
        val result = imageLoader.execute(request)
        val drawable = (result as? SuccessResult)?.drawable ?: return null
        val bitmap = drawable.toSampleBitmap() ?: return null

        val palette = Palette.Builder(bitmap)
            .maximumColorCount(MAX_PALETTE_COLORS)
            .resizeBitmapArea(MAX_PALETTE_PIXELS)
            .addFilter(ArtworkTintPaletteFilter)
            .generate()

        val swatch = palette.dominantSwatch
            ?: palette.darkMutedSwatch
            ?: palette.darkVibrantSwatch
            ?: palette.vibrantSwatch
            ?: palette.swatches.maxByOrNull { it.population }
            // Loaded fine but every swatch was filtered (grey/black/white art).
            ?: return ArtworkTint.FALLBACK_ROLES
        return ArtworkTint.rolesForArgb(swatch.rgb)
    }

    private fun Drawable.toSampleBitmap(): Bitmap? {
        if (this is BitmapDrawable) return bitmap
        val width = intrinsicWidth
        val height = intrinsicHeight
        if (width <= 0 || height <= 0) return null
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        setBounds(0, 0, width, height)
        draw(canvas)
        return bitmap
    }
}
