package com.dwip.flux.data

/**
 * Pure (no Android framework types) specifications for handing playback to
 * external players. This layer only decides the target package and the
 * string extras; it never builds an Intent itself, so it is fully
 * JVM-testable.
 *
 * Callers build the real intent from a [Spec], e.g.:
 * `Intent(ACTION_VIEW).setDataAndType(uri, videoMimeType).setPackage(spec.packageName)`
 * and then `putExtra(key, value)` for each entry of [Spec.extras].
 *
 * VLC ([vlcSpec]) and MX Player ([mxSpec]) are tried explicitly first by
 * callers (via their package names); if neither is installed/available, the
 * caller falls back to a system chooser built from [chooserSpec] (whose
 * package is null) with `Intent.createChooser(...)`.
 *
 * Extra conventions encoded here:
 * - `"title"`: the trimmed media title, only when non-blank.
 * - `"position"`: playback start position in milliseconds as a decimal
 *   string, only when the requested start is > 0 (never negative).
 * - `"android.intent.extra.title"` (the Intent.EXTRA_TITLE convention key):
 *   chooser title, only in [chooserSpec] and only when non-blank.
 */
object ExternalPlayerIntents {

    const val VLC_PACKAGE = "org.videolan.vlc"
    const val MX_PACKAGE = "com.mxtech.videoplayer.ad"
    const val MX_PRO_PACKAGE = "com.mxtech.videoplayer.pro"
    const val MPV_PACKAGE = "is.xyz.mpv"

    /** Intent.EXTRA_TITLE convention key, used for the chooser title. */
    private const val EXTRA_TITLE_KEY = "android.intent.extra.title"

    /**
     * A pure intent specification: the package to target (null for the
     * system chooser) and the string extras to `putExtra` on the intent.
     */
    data class Spec(
        val packageName: String?,
        val extras: Map<String, String>,
    )

    /** VLC-first explicit spec: targets [VLC_PACKAGE]. */
    fun vlcSpec(title: String?, startMs: Long): Spec =
        Spec(packageName = VLC_PACKAGE, extras = playbackExtras(title, startMs))

    /** MX Player (free/ad) explicit spec: targets [MX_PACKAGE]. */
    fun mxSpec(title: String?, startMs: Long): Spec =
        Spec(packageName = MX_PACKAGE, extras = playbackExtras(title, startMs))

    /** mpv-android explicit spec: targets [MPV_PACKAGE]. */
    fun mpvSpec(title: String?, startMs: Long): Spec =
        Spec(packageName = MPV_PACKAGE, extras = playbackExtras(title, startMs))

    /**
     * System-chooser fallback spec: no target package (null). Carries the
     * trimmed title under both `"title"` and
     * `"android.intent.extra.title"` when the title is non-blank.
     */
    fun chooserSpec(title: String?): Spec {
        val trimmed = trimmedTitleOrNull(title)
        val extras = if (trimmed == null) {
            emptyMap()
        } else {
            mapOf(
                "title" to trimmed,
                EXTRA_TITLE_KEY to trimmed,
            )
        }
        return Spec(packageName = null, extras = extras)
    }

    /** Known external player packages, VLC first, then MX free, then MX Pro. */
    val knownPlayerPackages: List<String> = listOf(VLC_PACKAGE, MX_PACKAGE, MX_PRO_PACKAGE, MPV_PACKAGE)

    /** True only for an exact match against [knownPlayerPackages] (null-safe). */
    fun isKnownPlayer(packageName: String?): Boolean =
        packageName != null && packageName in knownPlayerPackages

    private fun trimmedTitleOrNull(title: String?): String? =
        title?.trim()?.takeIf { it.isNotEmpty() }

    private fun playbackExtras(title: String?, startMs: Long): Map<String, String> {
        val trimmed = trimmedTitleOrNull(title)
        val position = if (startMs > 0) startMs.coerceAtLeast(0L).toString() else null
        return buildMap {
            if (trimmed != null) put("title", trimmed)
            if (position != null) put("position", position)
        }
    }
}
