package com.dwip.flux.ui

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.graphics.SurfaceTexture
import android.graphics.Typeface
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.util.TypedValue
import android.view.LayoutInflater
import android.view.Surface
import android.view.TextureView
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.automirrored.rounded.VolumeDown
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.BrightnessHigh
import androidx.compose.material.icons.rounded.BrightnessLow
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CropFree
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.FitScreen
import androidx.compose.material.icons.rounded.Forward10
import androidx.compose.material.icons.rounded.Hearing
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.FastForward
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PictureInPictureAlt
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Replay10
import androidx.compose.material.icons.rounded.ScreenRotation
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.ZoomOutMap
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem as Media3Item
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.mediacodec.MediaCodecRenderer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.PlayerView
import coil.compose.SubcomposeAsyncImage
import com.dwip.flux.R
import com.dwip.flux.data.AutoSubSyncEngine
import com.dwip.flux.data.ExternalPlayerIntents
import com.dwip.flux.data.FileLink
import com.dwip.flux.data.Http
import com.dwip.flux.data.IdentifiedSong
import com.dwip.flux.data.IntroSkipKind
import com.dwip.flux.data.IntroSkipSegment
import com.dwip.flux.data.MediaItem
import com.dwip.flux.data.PlaybackEngineMode
import com.dwip.flux.data.SongIdClient
import com.dwip.flux.data.SubtitleEdgeStyle
import com.dwip.flux.data.ChapterList
import com.dwip.flux.data.PlayerAudioConfig
import com.dwip.flux.data.PlayerChapter
import com.dwip.flux.data.PreferredSubtitleHint
import com.dwip.flux.data.SelectedVideoFormat
import com.dwip.flux.data.StillWatchingPolicy
import com.dwip.flux.data.SubtitleFontStyle
import com.dwip.flux.data.SubtitlePreferencePolicy
import com.dwip.flux.data.SubtitleStyleConfig
import com.dwip.flux.data.SubtitleTrack
import com.dwip.flux.data.SubtitleTrackCandidate
import com.dwip.flux.data.TorrentStreamEngine
import com.dwip.flux.ui.glass.LiquidGlassButton
import com.dwip.flux.ui.glass.LiquidGlassCard
import com.dwip.flux.ui.glass.LiquidGlassOrb
import com.kashif_e.backdrop.backdrops.layerBackdrop
import com.kashif_e.backdrop.backdrops.rememberLayerBackdrop
import `is`.xyz.mpv.MPV
import `is`.xyz.mpv.MPVNode
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Engine-boundary numeric policy shared by the Exo/MPV/VLC views.
 *
 * Engine clocks are untrusted input here: a crafted container (torrent
 * files are untrusted) can advertise a duration of hours-to-effectively-
 * forever, and Double seconds * 1000 saturates to [Long.MAX_VALUE] in
 * Kotlin. Left unclamped, that value flows into the seekbar (fraction *
 * MAX), skip targets, persisted progress, and finally engine seek calls
 * (libVLC converts ms to microsecond ticks, which wraps; libmpv seeks
 * past EOF on the local torrent server and errors). Every position,
 * duration, buffered, resume, seek, and speed value crossing an engine
 * boundary in these files goes through here so corrupt clocks degrade
 * to a large-but-sane value instead of wrapping or persisting.
 */
/**
 * Buffer/cache tuning shared by the engines so short seeks (±20–30s) replay
 * from cache instead of rebuffering: ExoPlayer gets a disk segment cache
 * (recently played bytes stay seekable) plus a deeper load-control buffer,
 * libmpv gets forward + backward demuxer cache. Loopback streams (the local
 * torrent engine) bypass the disk cache — their bytes already live on disk,
 * and re-caching them would only churn the eviction budget.
 */
object PlayerBufferPolicy {
    const val MIN_BUFFER_MS = 15_000
    const val MAX_BUFFER_MS = 60_000
    const val PLAYBACK_BUFFER_MS = 2_500
    const val REBUFFER_BUFFER_MS = 5_000
    const val CACHE_SIZE_BYTES = 512L * 1024 * 1024
    const val MPV_CACHE_SECS = "60"
    const val MPV_MAX_BYTES = "268435456"

    fun isLoopbackHost(host: String?): Boolean {
        val h = host?.trim()?.lowercase()?.trim('[', ']') ?: return false
        if (h.isEmpty()) return false
        if (h == "localhost" || h == "::1") return true
        // 127.0.0.0/8 numeric quads only ("127.example.com" is a DNS name).
        val parts = h.split('.')
        return parts.size == 4 && parts[0] == "127" && parts.all { p -> p.toIntOrNull() != null }
    }
}

/**
 * Scope key for libVLC's "already hot-added via addSlave" dedupe set.
 *
 * Subtitle SPU tracks belong to one media, not to the composable: keying the
 * set on the composition alone leaked a previous episode's URLs into the
 * next one, so re-picking the same subtitle after Next episode (or a source
 * switch) was treated as already added and `addSlave` was skipped — the menu
 * showed a selected track while nothing rendered. The key must change with
 * the media URL so a fresh set starts empty for every new stream.
 */
object VlcSubtitleDedupePolicy {
    fun key(mediaUrl: String): String = mediaUrl
}

/**
 * Silent-black video detection for ExoPlayer. Some decoders accept a track
 * (HEVC Main10 / Dolby Vision / AV1 on unsuitable hardware) and then render
 * nothing: position advances on the audio clock, state stays READY, no
 * exception fires — the stall watchdog can never see it. These pure checks
 * decide when to hand off to libmpv instead. [audioOnly] is the LAN-cast
 * mirror mode, where a black phone screen is intentional.
 */
object ExoSilentBlackPolicy {
    const val FIRST_FRAME_TIMEOUT_MS = 9_000L
    const val MIN_POSITION_MS = 1_500L

    /** Every video track is beyond this device's decoder capabilities. */
    fun shouldHandoffUnsupportedVideo(
        hasVideoTrack: Boolean,
        anyVideoTrackSupported: Boolean,
        audioOnly: Boolean,
    ): Boolean = hasVideoTrack && !anyVideoTrackSupported && !audioOnly

    /** Playing with an advancing position but no frame ever rendered. */
    fun shouldHandoffNoFirstFrame(
        audioOnly: Boolean,
        firstFrameRendered: Boolean,
        elapsedSinceLoadMs: Long,
        positionMs: Long,
        isPlaying: Boolean,
        playbackReady: Boolean,
    ): Boolean =
        !audioOnly && !firstFrameRendered && isPlaying && playbackReady &&
            positionMs >= MIN_POSITION_MS && elapsedSinceLoadMs >= FIRST_FRAME_TIMEOUT_MS
}

object EnginePlaybackPolicy {

    /** 10 years in ms: above any plausible media duration, below every engine's tick-overflow threshold. */
    const val MAX_POSITION_MS: Long = 315_576_000_000L

    /** Above any UI speed (button max 2x, press-and-hold 2x); stops absurd rates reaching audio resamplers. */
    const val MAX_SPEED: Float = 32f

    /** Clamps a reported engine clock (TIME_UNSET/sentinel negatives and MAX saturation) into range. */
    fun clampReportedMs(valueMs: Long): Long = valueMs.coerceIn(0L, MAX_POSITION_MS)

    /**
     * Clamps a seek/resume target. Negative targets go to 0 (preserving
     * the engines' previous coerce-at-least-0 behavior); a known
     * positive duration caps the target at the end; an unknown
     * duration (0 or a negative sentinel such as TIME_UNSET) caps at
     * [MAX_POSITION_MS] so Long.MAX can never wrap a seek.
     */
    fun clampSeekMs(requestedMs: Long, durationMs: Long): Long {
        val upper = if (durationMs > 0L) minOf(durationMs, MAX_POSITION_MS) else MAX_POSITION_MS
        return requestedMs.coerceIn(0L, upper)
    }

    /** Returns null for NaN/infinite/non-positive speeds (ignored by callers), else the capped rate. */
    fun sanitizeSpeed(speed: Float): Float? =
        if (speed.isFinite() && speed > 0f) speed.coerceAtMost(MAX_SPEED) else null

    fun sanitizeSpeed(speed: Double): Double? =
        if (speed.isFinite() && speed > 0.0) speed.coerceAtMost(MAX_SPEED.toDouble()) else null

    /**
     * Classifies an MPV_EVENT_END_FILE payload. libmpv's mpv_event_to_node
     * encodes END_FILE as a map with reason as a *string*
     * ("eof"/"stop"/"quit"/"error"/"redirect") plus a "file_error" string
     * that is present only on error; the numeric reason enum
     * (ERROR = 4) and a negative "error" code are accepted too so the
     * classification stays correct under either encoding instead of
     * depending on dead branches.
     */
    fun mpvEndFileIsError(
        reasonText: String?,
        reasonCode: Int?,
        errorCode: Int?,
        fileError: String?,
    ): Boolean =
        !fileError.isNullOrBlank() ||
            (errorCode != null && errorCode < 0) ||
            reasonCode == 4 ||
            reasonText.equals("error", ignoreCase = true)

    /**
     * Subtitle MIME type for [url]: decided by the URI *path* extension
     * (query strings on signed CDN URLs routinely contain misleading
     * substrings), falling back to body sniffing when a [bodyHint] is
     * available and the path is extensionless. Unknown shapes default to
     * SubRip, matching ExoPlayer's most common subtitle format.
     */
    fun subtitleMimeType(
        url: String,
        bodyHint: String? = null,
        formatHint: String? = null,
    ): String {
        val path = url.substringBefore('?').substringBefore('#').lowercase()
        val format = formatHint?.trim()?.lowercase()
        return when {
            path.endsWith(".vtt") -> MimeTypes.TEXT_VTT
            path.endsWith(".ass") || path.endsWith(".ssa") -> MimeTypes.TEXT_SSA
            path.endsWith(".ttml") || path.endsWith(".dfxp") || path.endsWith(".xml") -> MimeTypes.APPLICATION_TTML
            format == "vtt" || format == "webvtt" -> MimeTypes.TEXT_VTT
            format == "ass" || format == "ssa" -> MimeTypes.TEXT_SSA
            format == "ttml" || format == "dfxp" || format == "xml" -> MimeTypes.APPLICATION_TTML
            format == "srt" || format == "sub" -> MimeTypes.APPLICATION_SUBRIP
            bodyHint != null -> when {
                bodyHint.trimStart().startsWith("WEBVTT") -> MimeTypes.TEXT_VTT
                bodyHint.contains("[Script Info]") || bodyHint.contains("Dialogue:") -> MimeTypes.TEXT_SSA
                bodyHint.contains("<tt", ignoreCase = true) ||
                    bodyHint.contains("<subtitle", ignoreCase = true) -> MimeTypes.APPLICATION_TTML
                else -> MimeTypes.APPLICATION_SUBRIP
            }
            else -> MimeTypes.APPLICATION_SUBRIP
        }
    }

    /**
     * Caps the side-loaded subtitle list (Exo fetches every configuration at
     * prepare, MPV sub-adds each one) while guaranteeing the currently
     * selected external/AI-synced track is never trimmed: it is moved to the
     * front before the cap. Without this, an AI-rewritten track appended to a
     * long subtitle list was dropped by `take(32)` and never displayed.
     */
    fun limitSubtitles(
        subtitles: List<SubtitleTrack>,
        selectedUrl: String? = null,
        max: Int = 32,
    ): List<SubtitleTrack> {
        if (max <= 0) return emptyList()
        val distinct = subtitles.filter { it.url.isNotBlank() }.distinctBy { it.url }
        val selected = selectedUrl?.takeIf { it.isNotBlank() }
            ?.let { url -> distinct.firstOrNull { it.url == url } }
        return if (selected == null) {
            distinct.take(max)
        } else {
            (listOf(selected) + distinct.filterNot { it.url == selected.url }).take(max)
        }
    }

    // ------------------------------------------------- instant external subs (Exo)

    /** One text track of the currently loaded ExoPlayer media item, for matching. */
    data class ExoTextTrackCandidate(
        val groupIndex: Int,
        val trackIndex: Int,
        val formatId: String?,
        val language: String?,
        val label: String?,
    )

    /**
     * Picks the already-loaded Exo text track that a chosen external
     * subtitle refers to, so selection can be a track override (instant,
     * no media-item reload/rebuffer) instead of rebuilding the item.
     * Ranking: exact format id (the subtitle URL, set as the Media3
     * configuration id at load) > exact "LANG · source" label >
     * source-in-label + language > language-code equivalence
     * ("en" == "eng" == "English"). Ties resolve to the first candidate
     * (deterministic). Returns null when nothing matches — the caller
     * then falls back to rebuilding the media item (e.g. a file:// track
     * created after load by AI sync, which the item cannot contain yet).
     */
    fun matchExternalSubtitleTrack(
        candidates: List<ExoTextTrackCandidate>,
        sub: SubtitleTrack,
    ): ExoTextTrackCandidate? {
        if (candidates.isEmpty()) return null
        val exactLabel = "${sub.lang.uppercase()} · ${sub.source}"
        fun score(c: ExoTextTrackCandidate): Int {
            var s = 0
            if (!c.formatId.isNullOrBlank() && c.formatId == sub.url) s += 100
            val label = c.label.orEmpty()
            if (label.equals(exactLabel, ignoreCase = true)) s += 80
            val langMatches = languageCode(c.language) != null &&
                languageCode(c.language) == languageCode(sub.lang)
            if (langMatches) {
                s += 40
                if (sub.source.isNotBlank() && label.contains(sub.source, ignoreCase = true)) s += 20
            }
            return s
        }
        var best: ExoTextTrackCandidate? = null
        var bestScore = 0
        for (candidate in candidates) {
            val s = score(candidate)
            if (s > bestScore) {
                bestScore = s
                best = candidate
            }
        }
        // Only exact-identity matches (format id = URL, or exact
        // "LANG · source" label) may take the instant path. A language-only
        // match could be a built-in track that merely shares the language —
        // selecting it would silently hijack the external/AI-synced sub the
        // user actually picked, so those fall through to the rebuild path.
        return if (bestScore >= 80) best else null
    }

    private val LANGUAGE_CODE_ALIASES = mapOf(
        "english" to "en", "eng" to "en",
        "spanish" to "es", "esp" to "es",
        "french" to "fr", "fra" to "fr", "fre" to "fr",
        "german" to "de", "deu" to "de", "ger" to "de",
        "italian" to "it", "ita" to "it",
        "portuguese" to "pt", "por" to "pt",
        "hindi" to "hi", "hin" to "hi",
        "japanese" to "ja", "jpn" to "ja",
        "korean" to "ko", "kor" to "ko",
        "chinese" to "zh", "zho" to "zh", "chi" to "zh",
        "russian" to "ru", "rus" to "ru",
        "arabic" to "ar", "ara" to "ar",
        "dutch" to "nl", "nld" to "nl", "dut" to "nl",
        "swedish" to "sv", "swe" to "sv",
        "norwegian" to "no", "nor" to "no",
        "danish" to "da", "dan" to "da",
        "finnish" to "fi", "fin" to "fi",
        "polish" to "pl", "pol" to "pl",
        "turkish" to "tr", "tur" to "tr",
        "indonesian" to "id", "ind" to "id",
        "ukrainian" to "uk", "ukr" to "uk",
        "greek" to "el", "ell" to "el", "gre" to "el",
        "hebrew" to "he", "heb" to "he",
        "thai" to "th", "tha" to "th",
        "vietnamese" to "vi", "vie" to "vi",
    )

    /** ISO-639-1-ish code for a language tag/name, or null for blank/und. */
    internal fun languageCode(raw: String?): String? {
        val token = raw?.trim()?.lowercase()?.split('-', '_', ' ', '/')?.firstOrNull()
            ?.filter { it.isLetter() } ?: return null
        if (token.isEmpty() || token == "und") return null
        LANGUAGE_CODE_ALIASES[token]?.let { return it }
        return if (token.length == 2) token else null
    }
}
