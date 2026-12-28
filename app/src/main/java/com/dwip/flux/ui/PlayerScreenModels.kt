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
import androidx.compose.animation.core.spring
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
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.Bedtime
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
import androidx.compose.material.icons.rounded.Star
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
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
import com.dwip.flux.data.AutoSubtitlePolicy
import com.dwip.flux.data.ChapterList
import com.dwip.flux.data.EscalatingSkipPolicy
import com.dwip.flux.data.EscalatingSkipTracker
import com.dwip.flux.data.FailoverDebouncePolicy
import com.dwip.flux.data.HoldSpeedPolicy
import com.dwip.flux.data.PlayerAudioConfig
import com.dwip.flux.data.PlaybackIntentPolicy
import com.dwip.flux.data.ProgressSavePolicy
import com.dwip.flux.data.StallProgressPolicy
import com.dwip.flux.data.PlayerChapter
import com.dwip.flux.data.PlayerDefaults
import com.dwip.flux.data.PlayerDefaultsPolicy
import com.dwip.flux.data.PreferredSubtitleHint
import com.dwip.flux.data.SeekbarTimeMode
import com.dwip.flux.data.SeekbarTimePolicy
import com.dwip.flux.data.SelectedVideoFormat
import com.dwip.flux.data.SleepTimerPolicy
import com.dwip.flux.data.StillWatchingPolicy
import com.dwip.flux.data.StreamInfoPolicy
import com.dwip.flux.data.SubtitlePreferenceAction
import com.dwip.flux.data.SubtitlePreferencePolicy
import com.dwip.flux.data.SubtitleTrackCandidate
import com.dwip.flux.data.SubtitleFontStyle
import com.dwip.flux.data.SubtitleStyleConfig
import com.dwip.flux.data.SubtitleTrack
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

internal enum class ActiveEngine { EXO, MPV, VLC }

/**
 * Single shared player scrim (D2): top black .68 fading to transparent by
 * .22, transparent through the middle, back to .80 at the bottom edge. The
 * transport overlay uses it as-is; the pause curtain layers the same brush
 * under a uniform black .18 wash, so both dim the video edges identically
 * instead of stacking two different gradients.
 */
internal val playerScrim: Brush = Brush.verticalGradient(
    colorStops = arrayOf(
        0.0f to Color.Black.copy(alpha = 0.68f),
        0.22f to Color.Transparent,
        0.5f to Color.Transparent,
        1.0f to Color.Black.copy(alpha = 0.80f),
    ),
)

/**
 * Shared overlay entrance (Q2, DetailScreen sheet pattern): fade + subtle
 * scale-in on a sheet spring, fade + scale-out on exit. Applied to the
 * buffering card and every modal picker/sheet below; the transport overlay
 * and pause curtain keep their plain fades (unified at tween(280)).
 */
internal val playerOverlayEnter =
    fadeIn(tween(220)) + scaleIn(
        initialScale = 0.96f,
        animationSpec = spring(dampingRatio = 0.88f, stiffness = 360f),
    )

internal val playerOverlayExit =
    fadeOut(tween(180)) + scaleOut(
        targetScale = 0.96f,
        animationSpec = tween(180),
    )

/**
 * Pure stall policy for the parent watchdog in [PlayerScreen]: playback is stalled
 * only while the engine reports buffering, the user intends playback, and the
 * position has made no progress for longer than [stallAfterMs].
 */
object PlayerStallWatchdog {
    const val DEFAULT_STALL_AFTER_MS = 20_000L

    /** Localhost torrent server: P2P stalls are transient, give the swarm longer to recover. */
    const val TORRENT_STALL_AFTER_MS = 45_000L

    fun stallAfterMsFor(url: String): Long {
        val afterScheme = url.substringAfter("://", "")
        val host = when {
            afterScheme.startsWith("[") -> afterScheme.substringBefore("]", "").let { "$it]" }
            else -> afterScheme.takeWhile { it != ':' && it != '/' && it != '?' && it != '#' }
        }
        return if (host.equals("127.0.0.1", ignoreCase = true) ||
            host.equals("localhost", ignoreCase = true) ||
            host.equals("[::1]", ignoreCase = true)
        ) {
            TORRENT_STALL_AFTER_MS
        } else {
            DEFAULT_STALL_AFTER_MS
        }
    }

    fun isStalled(
        buffering: Boolean,
        playing: Boolean,
        nowMs: Long,
        lastProgressMs: Long,
        stallAfterMs: Long = DEFAULT_STALL_AFTER_MS,
    ): Boolean = buffering && playing && (nowMs - lastProgressMs) > stallAfterMs
}

/**
 * Tap decision for the 5-second pause curtain ("You're watching"): a tap
 * only brings the player controls back — playback stays paused until the
 * user presses play in the controls. It must never auto-resume. While
 * controls are locked the tap is inert (the unlock blocker owns touches).
 */
/**
 * Which edge gesture a vertical drag starting at [x] of a [width]-px-wide
 * player surface belongs to. The outer thirds are brightness (left) /
 * volume (right); the middle third is deliberately inert so ordinary
 * center-screen drags can never accidentally change volume or brightness.
 * (The previous outer-quarters split left half the screen inert, which made
 * the gestures hard to hit on a phone.) Degenerate widths are inert.
 */
object GestureZonePolicy {
    enum class Zone { BRIGHTNESS, VOLUME, NONE }

    fun zoneFor(x: Float, width: Float): Zone {
        if (width <= 0f) return Zone.NONE
        val fraction = x / width
        return when {
            fraction < 1f / 3f -> Zone.BRIGHTNESS
            fraction > 2f / 3f -> Zone.VOLUME
            else -> Zone.NONE
        }
    }
}

/**
 * A non-zero subtitle delay only renders under libmpv (`sub-delay`); Exo/VLC
 * have no equivalent runtime delay. Whenever a delay is in effect the player
 * must be on MPV — including delays seeded from saved defaults at load and
 * delays retained across a manual engine cycle — instead of silently
 * showing undelayed subtitles under Exo/VLC.
 */
object SubtitleDelayEnginePolicy {
    fun requiresMpv(delaySec: Double): Boolean = delaySec.isFinite() && kotlin.math.abs(delaySec) > 0.001
}

/**
 * An AI auto-sync result may only be applied to the exact stream URL it was
 * started on. The analysis runs for seconds; a source/episode switch in the
 * meantime must not inherit the previous stream's synced file or delay.
 */
object AiSyncCompletionPolicy {
    fun shouldApply(syncUrl: String?, currentUrl: String?): Boolean =
        !syncUrl.isNullOrBlank() && syncUrl == currentUrl
}

/**
 * Guards which AI auto-sync results are safe to apply. A large offset paired
 * with weak confidence is almost always a music/intro false positive and would
 * shift subtitles by minutes; such results are dropped and the original track
 * is kept.
 */
object AiSyncApplyPolicy {
    fun shouldApplyOffset(offsetSec: Double, confidence: Float): Boolean {
        if (!offsetSec.isFinite()) return false
        if (kotlin.math.abs(offsetSec) <= 30.0) return true
        return confidence >= 0.25f
    }
}

/**
 * Download order for AI auto-sync's subtitle text: the currently active
 * external sub first (it is what the user is watching), then preferred-
 * language tracks, then the rest — so when the first URL is dead/403 the
 * caller can fall through to the next candidate instead of failing on the
 * first pick. Blank URLs (built-in placeholders carry none) never qualify:
 * they cannot be downloaded, and offering one used to surface as the
 * misleading "Could not download subtitle text for VAD.".
 */
object AiSyncSubtitlePolicy {
    fun orderedCandidates(
        activeExternal: SubtitleTrack?,
        all: List<SubtitleTrack>,
        preferredLanguage: String?,
    ): List<SubtitleTrack> {
        val usable = all.filter { it.url.isNotBlank() }
        // Never re-sync an already AI-rewritten local file when the original
        // online track is available: the rewritten file already contains the
        // offset, so feeding it back would shift the subtitles twice.
        fun isSynced(track: SubtitleTrack): Boolean =
            track.url.startsWith("file://", ignoreCase = true) ||
                track.source.contains("VAD Synced", ignoreCase = true)
        val originals = usable.filterNot(::isSynced)
        // Never re-sync an already AI-rewritten track: feeding shifted cues
        // back doubles the offset. If no original online track remains,
        // refuse instead of silently re-syncing a shifted file.
        if (originals.isEmpty()) return emptyList()
        val langOrdered = SubtitleLanguagePreference.orderByPreferred(originals, preferredLanguage)
        val head = activeExternal?.takeIf { it.url.isNotBlank() && !isSynced(it) }
        return (listOfNotNull(head) + langOrdered).distinctBy { it.url }
    }
}

object PauseCurtainTapPolicy {
    enum class Action { SHOW_CONTROLS }

    fun decide(controlsLocked: Boolean): Action? =
        if (controlsLocked) null else Action.SHOW_CONTROLS
}

internal data class PlayerTrackInfo(
    val id: String,
    val label: String,
    val selected: Boolean,
    val isAudio: Boolean,
    val supported: Boolean = true,
    val langHint: String? = null,
    val source: String = "Built-in",
    val externalSub: SubtitleTrack? = null,
    val exoGroupIndex: Int = -1,
    val exoTrackIndex: Int = -1,
)
