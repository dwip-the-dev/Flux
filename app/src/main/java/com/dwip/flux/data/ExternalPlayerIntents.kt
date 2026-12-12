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
 *   (Callers that putExtra it as a number should convert it back to Long.)
 * - `"subtitles_location"`: VLC only. The preferred-language subtitle
 *   location (URL or path), only when a subtitle URL was provided. Verified
 *   in VLC-Android source (`PLAY_EXTRA_SUBTITLES_LOCATION`, read via
 *   `extras.getString(...)` and handed to `addSubtitleTrack(path, true)`).
 * - `"android.intent.extra.title"` (the Intent.EXTRA_TITLE convention key):
 *   chooser title, only in [chooserSpec] and only when non-blank.
 *
 * Subtitle / skip-segment forwarding for MX Player and mpv-android:
 * their documented keys are `"subs"` / `"subs.enable"` **Uri-array** extras
 * (mpv-android intent docs: `subs (ParcelableArray of Uri)`, with the note
 * that the API was inspired by the MX Player counterpart). A
 * `Map<String, String>` spec cannot encode an array extra faithfully, and a
 * String extra under `"subs"` is silently ignored by those players — so
 * [mxSpec]/[mpvSpec] carry the preferred subtitle and intro/outro segments
 * as pure [Spec] fields ([Spec.subtitleUrl], [Spec.introStartMs], …) for the
 * caller to turn into typed array/segment extras when building the intent.
 * Neither VLC, MX, nor mpv documents a string extra for intro/outro skip
 * segments, so those are fields-only on every spec. VLC's
 * `"subtitles_location"` is a genuine String extra, so [vlcSpec] also puts
 * it in [Spec.extras] when a subtitle URL is provided.
 */
object ExternalPlayerIntents {

    const val VLC_PACKAGE = "org.videolan.vlc"
    const val MX_PACKAGE = "com.mxtech.videoplayer.ad"
    const val MX_PRO_PACKAGE = "com.mxtech.videoplayer.pro"
    const val MPV_PACKAGE = "is.xyz.mpv"

    /** Intent.EXTRA_TITLE convention key, used for the chooser title. */
    private const val EXTRA_TITLE_KEY = "android.intent.extra.title"

    /** VLC String extra carrying the subtitle location to load. */
    const val VLC_SUBTITLES_LOCATION_KEY = "subtitles_location"

    const val MAX_TITLE_CHARS = 256
    const val MAX_SUBTITLE_URL_CHARS = 4096
    const val MAX_SUBTITLE_LANGUAGE_CHARS = 64

    /**
     * A pure intent specification: the package to target (null for the
     * system chooser) and the string extras to `putExtra` on the intent.
     *
     * [subtitleUrl] is the caller's preferred-language subtitle URL (trimmed,
     * null when none/blank). [introStartMs]/[introEndMs] and
     * [outroStartMs]/[outroEndMs] are a validated skip segment (both null
     * unless start >= 0 and end > start). These fields exist so callers can
     * build player-typed extras (e.g. MX/mpv `"subs"` Uri arrays) that this
     * string-only layer cannot express; see the file doc.
     */
    data class Spec(
        val packageName: String?,
        val extras: Map<String, String>,
        val subtitleUrl: String? = null,
        val subtitleLanguage: String? = null,
        val introStartMs: Long? = null,
        val introEndMs: Long? = null,
        val outroStartMs: Long? = null,
        val outroEndMs: Long? = null,
    )

    /**
     * VLC-first explicit spec: targets [VLC_PACKAGE]. When [subtitleUrl] is
     * non-blank it is also forwarded as the verified String extra
     * `"subtitles_location"`.
     */
    fun vlcSpec(
        title: String?,
        startMs: Long,
        subtitleUrl: String? = null,
        subtitleLanguage: String? = null,
        introStartMs: Long? = null,
        introEndMs: Long? = null,
        outroStartMs: Long? = null,
        outroEndMs: Long? = null,
    ): Spec {
        val sub = usableSubtitleUrl(subtitleUrl)
        val extras = playbackExtras(title, startMs).toMutableMap().apply {
            if (sub != null) put(VLC_SUBTITLES_LOCATION_KEY, sub)
        }
        return forwardingSpec(
            packageName = VLC_PACKAGE,
            extras = extras,
            subtitleUrl = sub,
            subtitleLanguage = subtitleLanguage,
            introStartMs = introStartMs,
            introEndMs = introEndMs,
            outroStartMs = outroStartMs,
            outroEndMs = outroEndMs,
        )
    }

    /**
     * MX Player (free/ad) explicit spec: targets [MX_PACKAGE]. The subtitle
     * URL and skip segments are carried as [Spec] fields only (MX reads
     * them from Uri-array extras this string layer cannot encode).
     */
    fun mxSpec(
        title: String?,
        startMs: Long,
        subtitleUrl: String? = null,
        subtitleLanguage: String? = null,
        introStartMs: Long? = null,
        introEndMs: Long? = null,
        outroStartMs: Long? = null,
        outroEndMs: Long? = null,
    ): Spec = forwardingSpec(
        packageName = MX_PACKAGE,
        extras = playbackExtras(title, startMs),
        subtitleUrl = subtitleUrl,
        subtitleLanguage = subtitleLanguage,
        introStartMs = introStartMs,
        introEndMs = introEndMs,
        outroStartMs = outroStartMs,
        outroEndMs = outroEndMs,
    )

    /**
     * mpv-android explicit spec: targets [MPV_PACKAGE]. Same field-only
     * subtitle/skip forwarding as [mxSpec] (mpv-android's `"subs"` /
     * `"subs.enable"` extras are Uri arrays).
     */
    fun mpvSpec(
        title: String?,
        startMs: Long,
        subtitleUrl: String? = null,
        subtitleLanguage: String? = null,
        introStartMs: Long? = null,
        introEndMs: Long? = null,
        outroStartMs: Long? = null,
        outroEndMs: Long? = null,
    ): Spec = forwardingSpec(
        packageName = MPV_PACKAGE,
        extras = playbackExtras(title, startMs),
        subtitleUrl = subtitleUrl,
        subtitleLanguage = subtitleLanguage,
        introStartMs = introStartMs,
        introEndMs = introEndMs,
        outroStartMs = outroStartMs,
        outroEndMs = outroEndMs,
    )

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

    private fun forwardingSpec(
        packageName: String,
        extras: Map<String, String>,
        subtitleUrl: String?,
        subtitleLanguage: String?,
        introStartMs: Long?,
        introEndMs: Long?,
        outroStartMs: Long?,
        outroEndMs: Long?,
    ): Spec {
        val intro = validSegmentMs(introStartMs, introEndMs)
        val outro = validSegmentMs(outroStartMs, outroEndMs)
        return Spec(
            packageName = packageName,
            extras = extras,
            subtitleUrl = usableSubtitleUrl(subtitleUrl),
            subtitleLanguage = trimmedOrNull(subtitleLanguage)?.take(MAX_SUBTITLE_LANGUAGE_CHARS),
            introStartMs = intro?.first,
            introEndMs = intro?.second,
            outroStartMs = outro?.first,
            outroEndMs = outro?.second,
        )
    }

    /** A segment is usable only when both bounds exist and end > start >= 0. */
    private fun validSegmentMs(startMs: Long?, endMs: Long?): Pair<Long, Long>? {
        val start = startMs?.coerceAtLeast(0L) ?: return null
        val end = endMs ?: return null
        return if (end > start) start to end else null
    }

    /**
     * A subtitle location is forwarded (as VLC's `subtitles_location` String
     * extra or an MX/mpv Uri-array extra) for a *different* app to open, and
     * its value originates from addon/source metadata. Only remote http(s)
     * URLs are forwarded: a file:, content:, intent:, javascript: or other
     * scheme would make the external player open a device-local or
     * handler-dispatched target the user never picked. Oversized values are
     * dropped rather than risking binder limits. Pure string checks only.
     */
    private fun usableSubtitleUrl(value: String?): String? {
        val trimmed = value?.trim()?.takeIf { it.isNotEmpty() && it.length <= MAX_SUBTITLE_URL_CHARS }
            ?: return null
        return trimmed.takeIf {
            it.startsWith("http://", ignoreCase = true) || it.startsWith("https://", ignoreCase = true)
        }
    }

    private fun trimmedOrNull(value: String?): String? =
        value?.trim()?.takeIf { it.isNotEmpty() }

    // Titles/languages here come from media metadata (potentially
    // addon-supplied). Cap them so a hostile multi-megabyte string cannot
    // blow the Intent binder transaction limit when the caller puts them in
    // extras.
    private fun trimmedTitleOrNull(title: String?): String? =
        title?.trim()?.takeIf { it.isNotEmpty() }?.take(MAX_TITLE_CHARS)

    private fun playbackExtras(title: String?, startMs: Long): Map<String, String> {
        val trimmed = trimmedTitleOrNull(title)
        val position = if (startMs > 0) startMs.coerceAtLeast(0L).toString() else null
        return buildMap {
            if (trimmed != null) put("title", trimmed)
            if (position != null) put("position", position)
        }
    }
}
