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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.MutableState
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
import com.dwip.flux.data.FluxLanServer
import com.dwip.flux.data.Http
import com.dwip.flux.data.IdentifiedSong
import com.dwip.flux.data.IntroSkipKind
import com.dwip.flux.data.IntroSkipSegment
import com.dwip.flux.data.LanStream
import com.dwip.flux.data.MediaItem
import com.dwip.flux.data.StreamOption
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

@Composable
internal fun TrackPickerSheet(
    showTrackPickerState: MutableState<Boolean>,
    controlsInteractionTickState: MutableState<Int>,
    tracksState: MutableState<List<PlayerTrackInfo>>,
    activeExternalSubState: MutableState<SubtitleTrack?>,
    preferredSubHintState: MutableState<PreferredSubtitleHint?>,
    preferredAudioHintState: MutableState<String?>,
    subsOffState: MutableState<Boolean>,
    subPickedManuallyThisEpisodeState: MutableState<Boolean>,
    vadSyncBusyState: MutableState<Boolean>,
    vadSyncMessageState: MutableState<String?>,
    aiHintDismissedState: MutableState<Boolean>,
    activeEngineState: MutableState<ActiveEngine>,
    showControlsState: MutableState<Boolean>,
    syncByEarOpenState: MutableState<Boolean>,
    subDelaySecState: MutableState<Double>,
    selectTrackFnState: MutableState<(PlayerTrackInfo?, Boolean) -> Unit>,
    selectExternalSubFnState: MutableState<(SubtitleTrack) -> Unit>,
    allSubtitles: List<SubtitleTrack>,
    currentOption: StreamOption,
    durationMs: Long = 0L,
    playerAudioConfig: PlayerAudioConfig,
    subtitleStyle: SubtitleStyleConfig,
    preferredSubtitleLanguage: String = "en",
    playerDefaults: PlayerDefaults? = null,
    aiSubtitleHintSeen: Boolean = true,
    onAiSubtitleHintSeen: () -> Unit = {},
    onPlayerAudioConfigChange: (PlayerAudioConfig) -> Unit = {},
    onSetPlayerDefaults: (String?, String?, Double, Int) -> Unit = { _, _, _, _ -> },
    onSwitchOption: (Int) -> Unit = {},
    onSwitchSourceFile: (FileLink, Long) -> Unit = { _, _ -> },
    onRefreshSources: () -> Unit = {},
    onClose: () -> Unit = { showTrackPickerState.value = false },
) {
    var showTrackPicker by showTrackPickerState
    var controlsInteractionTick by controlsInteractionTickState
    var tracks by tracksState
    var activeExternalSub by activeExternalSubState
    var preferredSubHint by preferredSubHintState
    var preferredAudioHint by preferredAudioHintState
    var subsOff by subsOffState
    var subPickedManuallyThisEpisode by subPickedManuallyThisEpisodeState
    var vadSyncBusy by vadSyncBusyState
    var vadSyncMessage by vadSyncMessageState
    var aiHintDismissed by aiHintDismissedState
    var activeEngine by activeEngineState
    var showControls by showControlsState
    var syncByEarOpen by syncByEarOpenState
    var subDelaySec by subDelaySecState
    var selectTrackFn by selectTrackFnState
    var selectExternalSubFn by selectExternalSubFnState

    val playerScope = rememberCoroutineScope()
    val context = LocalContext.current
    val palette = LocalFluxPalette.current
    val glassBackdrop = rememberLayerBackdrop()
    val latestCurrentOption by rememberUpdatedState(currentOption)

        AnimatedVisibility(
            visible = showTrackPicker,
            enter = playerOverlayEnter,
            exit = playerOverlayExit,
            modifier = Modifier.fillMaxSize(),
        ) {
            var pickerTab by remember { mutableStateOf(0) } // 0 = Subtitles, 1 = Audio
            var defaultsSaved by remember { mutableStateOf(false) }
            val audioTracks = tracks.filter { it.isAudio }
            val containerSubs = tracks.filter { !it.isAudio }
            val mergedSubEntries = remember(containerSubs, allSubtitles) {
                val builtIn = containerSubs.map { trk ->
                    val rawLang = trk.langHint ?: "und"
                    PlayerSubOption(
                        id = "trk_${trk.id}",
                        langKey = languageDisplayName(rawLang),
                        title = trk.label,
                        source = trk.source,
                        selected = trk.selected,
                        track = trk,
                        external = null,
                    )
                }
                val external = allSubtitles.filter { ext ->
                    containerSubs.none { it.externalSub?.url == ext.url || (it.langHint != null && ext.lang.equals(it.langHint, true) && ext.source == "Built-in") }
                }.mapIndexed { i, ext ->
                    PlayerSubOption(
                        id = "ext_${i}_${ext.url}",
                        langKey = languageDisplayName(ext.lang),
                        title = "${languageDisplayName(ext.lang)} (${ext.source})",
                        source = ext.source,
                        selected = activeExternalSub?.url == ext.url && containerSubs.none { it.selected },
                        track = null,
                        external = ext,
                    )
                }
                builtIn + external
            }
            val langGroups = remember(mergedSubEntries) {
                mergedSubEntries.groupBy { it.langKey }
            }
            var selectedLangTouched by remember { mutableStateOf(false) }
            var selectedLang by remember {
                mutableStateOf(
                    mergedSubEntries.firstOrNull { it.selected }?.langKey
                        ?: langGroups.keys.firstOrNull()
                        ?: "None",
                )
            }
            LaunchedEffect(langGroups) {
                if (!selectedLangTouched) {
                    selectedLang = mergedSubEntries.firstOrNull { it.selected }?.langKey
                        ?: langGroups.keys.firstOrNull()
                        ?: "None"
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.45f))
                    .clickable { showTrackPicker = false },
                contentAlignment = Alignment.Center,
            ) {
                LiquidGlassCard(
                    backdrop = glassBackdrop,
                    cornerRadius = 26.dp,
                    frosted = true,
                    modifier = Modifier
                        .fillMaxWidth(0.90f)
                        .fillMaxHeight(0.84f)
                        .clickable(enabled = false) {},
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        // Top Header: Title + Subtitles/Audio Switcher + Close
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = if (pickerTab == 0) "Subtitles" else "Audio",
                                style = MaterialTheme.typography.headlineSmall,
                                color = Color.White,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.weight(1f),
                            )
                            Row(
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(Color.White.copy(alpha = 0.10f))
                                    .border(0.7.dp, Color.White.copy(alpha = 0.22f), CircleShape)
                                    .padding(3.dp),
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                listOf("Subtitles", "Audio").forEachIndexed { idx, tabTitle ->
                                    val activeTab = pickerTab == idx
                                    Box(
                                        modifier = Modifier
                                            .clip(CircleShape)
                                            .background(if (activeTab) Color.White else Color.Transparent)
                                            .clickable { pickerTab = idx }
                                            .padding(horizontal = 14.dp, vertical = 6.dp),
                                    ) {
                                        Text(
                                            text = tabTitle,
                                            style = MaterialTheme.typography.labelLarge,
                                            color = if (activeTab) Color.Black else Color.White,
                                            fontWeight = FontWeight.SemiBold,
                                        )
                                    }
                                }
                            }
                            Spacer(modifier = Modifier.width(10.dp))
                            LiquidGlassOrb(onClick = { showTrackPicker = false }, backdrop = glassBackdrop, size = 34.dp) {
                                Icon(Icons.Rounded.Close, contentDescription = "Close", tint = Color.White, modifier = Modifier.size(16.dp))
                            }
                        }

                        if (pickerTab == 0) {
                            // 3-Column Subtitles Layout matching Screenshot 2
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(1f),
                                horizontalArrangement = Arrangement.spacedBy(16.dp),
                            ) {
                                // Column 1: Languages
                                Column(
                                    modifier = Modifier
                                        .weight(0.26f)
                                        .fillMaxHeight(),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Text("Languages", style = MaterialTheme.typography.labelLarge, color = palette.textMuted)
                                    LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        item {
                                            val noneSel = selectedLang == "None"
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .clip(RoundedCornerShape(14.dp))
                                                    .background(if (noneSel) Color.White else Color.Transparent)
                                                    .clickable {
                                                        selectedLangTouched = true
                                                        selectedLang = "None"
                                                        activeExternalSub = null
                                                        // Persist subs-off so a fresh engine re-applies it.
                                                        subsOff = true
                                                        subPickedManuallyThisEpisode = true
                                                        preferredSubHint = null
                                                        selectTrackFn(null, false)
                                                    }
                                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                            ) {
                                                Text(
                                                    "None",
                                                    style = MaterialTheme.typography.titleSmall,
                                                    color = if (noneSel) Color.Black else Color.White,
                                                    fontWeight = if (noneSel) FontWeight.Bold else FontWeight.Medium,
                                                )
                                            }
                                        }
                                        items(langGroups.keys.toList(), key = { it }) { langName ->
                                            val count = langGroups[langName]?.size ?: 0
                                            val sel = selectedLang == langName
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .clip(RoundedCornerShape(14.dp))
                                                    .background(if (sel) Color.White else Color.Transparent)
                                                    .clickable {
                                                        selectedLangTouched = true
                                                        selectedLang = langName
                                                    }
                                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                            ) {
                                                Text(
                                                    text = langName,
                                                    style = MaterialTheme.typography.titleSmall,
                                                    color = if (sel) Color.Black else Color.White,
                                                    fontWeight = if (sel) FontWeight.Bold else FontWeight.Medium,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                    modifier = Modifier.weight(1f),
                                                )
                                                Box(
                                                    modifier = Modifier
                                                        .clip(CircleShape)
                                                        .background(if (sel) Color.Black.copy(alpha = 0.12f) else Color.White)
                                                        .padding(horizontal = 8.dp, vertical = 2.dp),
                                                ) {
                                                    Text(
                                                        text = count.toString(),
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = Color.Black,
                                                        fontWeight = FontWeight.Bold,
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }

                                // Column 2: Subtitles for Chosen Language
                                Column(
                                    modifier = Modifier
                                        .weight(0.44f)
                                        .fillMaxHeight(),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Text("Subtitles", style = MaterialTheme.typography.labelLarge, color = palette.textMuted)
                                    val subList = langGroups[selectedLang].orEmpty()
                                    if (subList.isEmpty()) {
                                        Text(
                                            text = if (selectedLang == "None") "Subtitles turned off" else "No subtitle tracks for $selectedLang",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = palette.textMuted,
                                            modifier = Modifier.padding(top = 12.dp),
                                        )
                                    } else {
                                        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                            items(subList.withIndex().toList(), key = { "${it.index}_${it.value.id}" }) { (_, opt) ->
                                                val sel = opt.selected
                                                Row(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .clip(RoundedCornerShape(16.dp))
                                                        .background(if (sel) Color.White else Color.White.copy(alpha = 0.08f))
                                                        .border(
                                                            width = 0.8.dp,
                                                            color = Color.White.copy(alpha = if (sel) 0.9f else 0.16f),
                                                            shape = RoundedCornerShape(16.dp),
                                                        )
                                                        .clickable {
                                                            val pickedTrack = opt.track
                                                            val pickedExternal = opt.external
                                                            if (pickedTrack != null && tracks.any { it.id == pickedTrack.id && it.isAudio == pickedTrack.isAudio }) {
                                                                activeExternalSub = null
                                                                // Persist the built-in choice (id/label/lang) so a
                                                                // fresh engine auto-selects the matching track.
                                                                preferredSubHint = PreferredSubtitleHint(
                                                                    trackId = pickedTrack.id,
                                                                    label = pickedTrack.label,
                                                                    langHint = pickedTrack.langHint,
                                                                )
                                                                subsOff = false
                                                                subPickedManuallyThisEpisode = true
                                                                selectTrackFn(pickedTrack, false)
                                                            } else if (pickedExternal != null && allSubtitles.any { it.url == pickedExternal.url }) {
                                                                activeExternalSub = pickedExternal
                                                                // External subs are carried by activeExternalSub
                                                                // (re-applied per engine); clear the built-in hint.
                                                                preferredSubHint = null
                                                                subsOff = false
                                                                subPickedManuallyThisEpisode = true
                                                                selectExternalSubFn(pickedExternal)
                                                            }
                                                            showTrackPicker = false
                                                        }
                                                        .padding(horizontal = 14.dp, vertical = 11.dp),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.SpaceBetween,
                                                ) {
                                                    Column(
                                                        modifier = Modifier.weight(1f),
                                                        verticalArrangement = Arrangement.spacedBy(4.dp),
                                                    ) {
                                                        Box(
                                                            modifier = Modifier
                                                                .clip(CircleShape)
                                                                .background(if (sel) Color.Black.copy(alpha = 0.10f) else Color.White.copy(alpha = 0.14f))
                                                                .padding(horizontal = 8.dp, vertical = 2.dp),
                                                        ) {
                                                            Text(
                                                                text = opt.source,
                                                                style = MaterialTheme.typography.labelSmall,
                                                                color = if (sel) Color.Black else Color.White,
                                                                fontWeight = FontWeight.SemiBold,
                                                            )
                                                        }
                                                        Text(
                                                            text = opt.title,
                                                            style = MaterialTheme.typography.bodyMedium,
                                                            color = if (sel) Color.Black else Color.White,
                                                            fontWeight = FontWeight.Medium,
                                                            maxLines = 2,
                                                            overflow = TextOverflow.Ellipsis,
                                                        )
                                                    }
                                                    if (sel) {
                                                        Icon(Icons.Rounded.Check, contentDescription = null, tint = Color.Black, modifier = Modifier.size(18.dp))
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }

                                // Column 3: Classic -/+ Delay + Reset + Sync by ear + Font Summary.
                                // Scrollable so the AI sync row below Sync by ear stays
                                // reachable on short screens (it was below the fold).
                                Column(
                                    modifier = Modifier
                                        .weight(0.30f)
                                        .fillMaxHeight()
                                        .verticalScroll(rememberScrollState()),
                                    verticalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Text("Style", style = MaterialTheme.typography.labelLarge, color = palette.textMuted)
                                    Text("Subtitle Delay", style = MaterialTheme.typography.titleSmall, color = Color.White, fontWeight = FontWeight.SemiBold)

                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        DelayStepButton("-") {
                                            val updated = (subDelaySec - 0.25).coerceIn(-60.0, 60.0)
                                            subDelaySec = updated
                                            controlsInteractionTick++
                                        }
                                        Box(
                                            modifier = Modifier
                                                .weight(1f)
                                                .clip(RoundedCornerShape(12.dp))
                                                .background(Color.White.copy(alpha = 0.10f))
                                                .border(0.7.dp, Color.White.copy(alpha = 0.18f), RoundedCornerShape(12.dp))
                                                .padding(vertical = 8.dp),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Text(
                                                text = String.format(Locale.US, "%+.3fs", subDelaySec),
                                                style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                                                color = Color.White,
                                            )
                                        }
                                        DelayStepButton("+") {
                                            val updated = (subDelaySec + 0.25).coerceIn(-60.0, 60.0)
                                            subDelaySec = updated
                                            controlsInteractionTick++
                                        }
                                    }

                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(12.dp))
                                            .background(Color.White.copy(alpha = 0.10f))
                                            .border(0.7.dp, Color.White.copy(alpha = 0.18f), RoundedCornerShape(12.dp))
                                            .clickable {
                                                subDelaySec = 0.0
                                                controlsInteractionTick++
                                            }
                                            .padding(horizontal = 16.dp, vertical = 8.dp),
                                    ) {
                                        Text("Reset", style = MaterialTheme.typography.labelLarge, color = Color.White, fontWeight = FontWeight.SemiBold)
                                    }

                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(14.dp))
                                            .background(Color.White.copy(alpha = 0.12f))
                                            .border(0.85.dp, Color.White.copy(alpha = 0.28f), RoundedCornerShape(14.dp))
                                            .clickable {
                                                showTrackPicker = false
                                                syncByEarOpen = true
                                            }
                                            .padding(horizontal = 12.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        Icon(Icons.Rounded.Hearing, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                                        Text("Sync by ear", style = MaterialTheme.typography.labelLarge, color = Color.White, fontWeight = FontWeight.SemiBold)
                                    }

                                    // Multi-Chunk Binary VAD Auto Subtitle Sync
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(14.dp))
                                            .background(Color.White.copy(alpha = if (vadSyncBusy) 0.22f else 0.14f))
                                            .border(0.85.dp, Color.White.copy(alpha = 0.34f), RoundedCornerShape(14.dp))
                                            .clickable(enabled = !vadSyncBusy) {
                                                onAiSubtitleHintSeen()
                                                val candidates = AiSyncSubtitlePolicy.orderedCandidates(
                                                    activeExternal = activeExternalSub,
                                                    all = allSubtitles,
                                                    preferredLanguage = preferredSubtitleLanguage,
                                                )
                                                if (candidates.isEmpty()) {
                                                    vadSyncMessage = "Select an online subtitle track first for Auto-Sync."
                                                    return@clickable
                                                }
                                                vadSyncBusy = true
                                                vadSyncMessage = "Starting multi-chunk VAD sync…"
                                                val syncSourceUrl = currentOption.url
                                                playerScope.launch {
                                                    // Layered download (raw bytes via the player
                                                    // client first — zip-aware, charset-aware —
                                                    // then the Http.request text path): subtitle
                                                    // files arrive as attachments/octet-stream or
                                                    // ZIP packs, which simpler text fetches
                                                    // discard or garble. Candidates are tried in
                                                    // order until one yields real subtitle text
                                                    // (a dead first URL must not sink the sync),
                                                    // and the last failure reason is surfaced.
                                                    fun looksLikeSubtitles(body: String): Boolean {
                                                        val t = body.trimStart().removePrefix("\uFEFF")
                                                        return t.startsWith("WEBVTT") ||
                                                            body.contains("-->") ||
                                                            body.contains("Dialogue:") ||
                                                            t.contains("<tt xmlns") ||
                                                            (t.startsWith("<?xml") && body.contains("</tt>"))
                                                    }
                                                    var chosenSub = candidates.first()
                                                    var subBody = ""
                                                    var fallbackBody = ""
                                                    var fallbackSub: com.dwip.flux.data.SubtitleTrack? = null
                                                    var lastSubError: String? = null
                                                    val subReferer = currentOption.headers.entries
                                                        .firstOrNull { it.key.equals("Referer", true) }?.value
                                                    for (candidate in candidates) {
                                                        val (body, err) =
                                                            AutoSubSyncEngine.downloadSubtitleTextDiag(
                                                                url = candidate.url,
                                                                referer = subReferer,
                                                            )
                                                        if (!err.isNullOrBlank()) lastSubError = err
                                                        if (!body.isNullOrBlank() && looksLikeSubtitles(body)) {
                                                            chosenSub = candidate
                                                            subBody = body
                                                            break
                                                        }
                                                        // Keep the first non-blank body as a
                                                        // last resort: the cue parser accepts
                                                        // formats the shape gate does not (e.g.
                                                        // MicroDVD), so a mismatch must not
                                                        // discard a usable download.
                                                        if (fallbackBody.isBlank() && !body.isNullOrBlank()) {
                                                            fallbackBody = body
                                                            fallbackSub = candidate
                                                        }
                                                    }
                                                    if (subBody.isBlank() && fallbackBody.isNotBlank()) {
                                                        subBody = fallbackBody
                                                        fallbackSub?.let { chosenSub = it }
                                                    }
                                                    if (subBody.isBlank()) {
                                                        vadSyncBusy = false
                                                        vadSyncMessage = "Could not download subtitle text for AI sync" +
                                                            (lastSubError?.let { " ($it)" } ?: "") +
                                                            ". Try another subtitle track."
                                                        return@launch
                                                    }
                                                    val res = AutoSubSyncEngine.autoSyncFromMedia(
                                                        context = context,
                                                        mediaUrl = currentOption.url,
                                                        headers = currentOption.headers,
                                                        subtitleText = subBody,
                                                        durationHintMs = durationMs.takeIf { it > 0L } ?: 2_400_000L,
                                                        audioHint = preferredAudioHint,
                                                        isHlsHint = currentOption.isHls,
                                                        onProgress = { msg -> vadSyncMessage = msg },
                                                    )
                                                    // The stream may have been switched while the
                                                    // (multi-second) analysis ran: never apply a
                                                    // result computed for the previous source.
                                                    if (!AiSyncCompletionPolicy.shouldApply(syncSourceUrl, latestCurrentOption.url)) {
                                                        vadSyncBusy = false
                                                        vadSyncMessage = "Source changed — sync not applied."
                                                        return@launch
                                                    }
                                                    vadSyncBusy = false
                                                    res.onSuccess { sync ->
                                                        // Always apply by rewriting cue timings into a cached file and
                                                        // selecting that track. The old offset-only path set
                                                        // subDelaySec, which forced an MPV engine flip, recreated
                                                        // playback and often landed on a different stream.
                                                        val safeRatio = sync.speedRatio.takeIf { it.isFinite() && it > 0.0 } ?: 1.0
                                                        val safeOffset = sync.offsetSec.takeIf { it.isFinite() }
                                                            ?.coerceIn(-60.0, 60.0) ?: 0.0
                                                     // Reject obviously spurious results: a huge offset with
                                                     // weak confidence is almost always a music/intro
                                                     // false positive and would shift subs by minutes.
                                                     if (!AiSyncApplyPolicy.shouldApplyOffset(safeOffset, sync.confidence)) {
                                                         vadSyncBusy = false
                                                         vadSyncMessage = "Sync result looked unreliable (${String.format(java.util.Locale.US, "%+.1fs", safeOffset)}, conf ${sync.confidence}) - original track kept."
                                                         return@onSuccess
                                                     }
                                                        val rewritten = AutoSubSyncEngine.rewriteSrtWithTransform(
                                                            rawSrt = subBody,
                                                            offsetSec = safeOffset,
                                                            speedRatio = safeRatio,
                                                        )
                                                        // Stable name per source+track: repeated syncs overwrite
                                                        // instead of leaving a file per run in cacheDir.
                                                        // Timestamp in the name so re-syncs get a fresh URL and
                                                        // force the player to reload the (changed) subtitle file
                                                        // instead of serving a stale cached copy.
                                                        val fileTag = "${currentOption.url.hashCode()}_${chosenSub.url.hashCode()}_${System.currentTimeMillis()}"
                                                        val tmpFile = File(
                                                            context.cacheDir,
                                                            "vad_synced_$fileTag." +
                                                                AutoSubSyncEngine.subtitleFileExtension(subBody),
                                                        )
                                                        val writeOk = runCatching {
                                                            withContext(Dispatchers.IO) { tmpFile.writeText(rewritten) }
                                                        }.isSuccess && tmpFile.exists() && tmpFile.length() > 0L
                                                        if (!writeOk) {
                                                            vadSyncMessage = "Could not save synced subtitles — original track kept."
                                                            return@onSuccess
                                                        }
                                                        val syncedTrack = chosenSub.copy(
                                                            url = "file://${tmpFile.absolutePath}",
                                                            source = "${chosenSub.source} · VAD Synced",
                                                        )
                                                        subDelaySec = 0.0
                                                        activeExternalSub = syncedTrack
                                                        selectExternalSubFn(syncedTrack)
                                                        vadSyncMessage = sync.message
                                                    }.onFailure { err ->
                                                        vadSyncMessage = err.message ?: "VAD sync failed; use Sync by ear."
                                                    }
                                                }
                                            }
                                            .padding(horizontal = 12.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        if (vadSyncBusy) {
                                            CircularProgressIndicator(color = Color.White, strokeWidth = 2.dp, modifier = Modifier.size(16.dp))
                                        } else {
                                            Icon(Icons.Rounded.AutoFixHigh, contentDescription = null, tint = Color(0xFF7CE7FF), modifier = Modifier.size(18.dp))
                                        }
                                        Column(
                                            modifier = Modifier.weight(1f),
                                            verticalArrangement = Arrangement.spacedBy(1.dp),
                                        ) {
                                            Text(
                                                text = if (vadSyncBusy) "AI Syncing…" else "AI Auto-Sync",
                                                style = MaterialTheme.typography.labelLarge,
                                                color = Color.White,
                                                fontWeight = FontWeight.Bold,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                            if (!vadSyncBusy) {
                                                Text(
                                                    text = "20s speech analysis",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = palette.textMuted,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                            }
                                        }
                                    }

                                    // Small first-time hint for the AI row above; gone
                                    // for good once tapped or once AI sync is used.
                                    if (!aiSubtitleHintSeen && !aiHintDismissed) {
                                        Text(
                                            text = "New: AI analyzes 20s of audio and syncs subtitles automatically.",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = Color(0xFF7CE7FF),
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier
                                                .clickable {
                                                    aiHintDismissed = true
                                                    onAiSubtitleHintSeen()
                                                }
                                                .padding(vertical = 2.dp),
                                        )
                                    }

                                    // Subtitle delay is saved but only libmpv renders it.
                                    // Offer the switch explicitly — no automatic engine /
                                    // stream change behind the user's back.
                                    if (SubtitleDelayEnginePolicy.requiresMpv(subDelaySec) &&
                                        activeEngine != ActiveEngine.MPV
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clip(RoundedCornerShape(12.dp))
                                                .background(Color(0xFF7CE7FF).copy(alpha = 0.16f))
                                                .border(0.8.dp, Color(0xFF7CE7FF).copy(alpha = 0.4f), RoundedCornerShape(12.dp))
                                                .clickable {
                                                    activeEngine = ActiveEngine.MPV
                                                    showControls = true
                                                    controlsInteractionTick++
                                                }
                                                .padding(horizontal = 12.dp, vertical = 8.dp),
                                        ) {
                                            Text(
                                                text = "Delay ${String.format(Locale.US, "%+.2f", subDelaySec)}s saved · tap to use libmpv",
                                                color = Color(0xFF7CE7FF),
                                                style = MaterialTheme.typography.labelMedium,
                                            )
                                        }
                                    }

                                    // AI-sync status as a small pill button at the bottom
                                    // of the sync buttons (same chip language as
                                    // Reset); tap it to dismiss.
                                    vadSyncMessage?.let { msg ->
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clip(RoundedCornerShape(12.dp))
                                                .background(Color.White.copy(alpha = 0.10f))
                                                .border(0.7.dp, Color.White.copy(alpha = 0.22f), RoundedCornerShape(12.dp))
                                                .clickable { vadSyncMessage = null }
                                                .padding(horizontal = 12.dp, vertical = 8.dp),
                                        ) {
                                            Text(
                                                text = msg,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = Color(0xFF6EE7B7),
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                    }

                                    Spacer(modifier = Modifier.weight(1f))
                                    Text(
                                        text = "Font: ${subtitleStyle.fontSizeSp.toInt()}sp · ${subtitleStyle.edgeStyle.label}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = palette.textMuted,
                                    )
                                }
                            }
                        } else {
                            // Audio Track list tab + audio delay / night mode controls
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Text("Audio Delay", style = MaterialTheme.typography.titleSmall, color = Color.White, fontWeight = FontWeight.SemiBold)
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    DelayStepButton("-") {
                                        val updated = playerAudioConfig.copy(
                                            delayMs = (playerAudioConfig.delayMs - 100).coerceIn(-2000, 2000)
                                        )
                                        onPlayerAudioConfigChange(updated)
                                        controlsInteractionTick++
                                    }
                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .clip(RoundedCornerShape(12.dp))
                                            .background(Color.White.copy(alpha = 0.10f))
                                            .border(0.7.dp, Color.White.copy(alpha = 0.18f), RoundedCornerShape(12.dp))
                                            .padding(vertical = 8.dp),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text(
                                            text = String.format(Locale.US, "%+dms", playerAudioConfig.clampedDelayMs()),
                                            style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                                            color = Color.White,
                                        )
                                    }
                                    DelayStepButton("+") {
                                        val updated = playerAudioConfig.copy(
                                            delayMs = (playerAudioConfig.delayMs + 100).coerceIn(-2000, 2000)
                                        )
                                        onPlayerAudioConfigChange(updated)
                                        controlsInteractionTick++
                                    }
                                }
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(Color.White.copy(alpha = if (playerAudioConfig.nightMode) 0.22f else 0.12f))
                                        .border(0.85.dp, Color.White.copy(alpha = 0.28f), RoundedCornerShape(14.dp))
                                        .clickable {
                                            val updated = playerAudioConfig.copy(nightMode = !playerAudioConfig.nightMode)
                                            onPlayerAudioConfigChange(updated)
                                            if (activeEngine != ActiveEngine.MPV && updated.nightMode) {
                                                activeEngine = ActiveEngine.MPV
                                            }
                                            controlsInteractionTick++
                                        }
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Icon(Icons.Rounded.Hearing, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                                    Text("Night mode audio", style = MaterialTheme.typography.labelLarge, color = Color.White, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                                    Text(
                                        text = if (playerAudioConfig.nightMode) "On" else "Off",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = if (playerAudioConfig.nightMode) Color(0xFF6EE7B7) else palette.textMuted,
                                    )
                                }
                                LazyColumn(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    if (audioTracks.isEmpty()) {
                                        item {
                                            Text("Only 1 default audio stream available.", style = MaterialTheme.typography.bodyMedium, color = palette.textMuted)
                                        }
                                    } else {
                                        items(audioTracks.withIndex().toList(), key = { "a_${it.index}_${it.value.id}" }) { (_, trk) ->
                                            TrackRowItem(
                                                label = if (trk.supported) trk.label else "${trk.label} · Auto libmpv",
                                                selected = trk.selected,
                                                onClick = {
                                                    if (tracks.any { it.id == trk.id && it.isAudio == trk.isAudio }) {
                                                        // Record like the subtitle hint: libmpv applies
                                                        // preferredAudioHint on load, so the audio choice
                                                        // survives an engine switch (previously only the
                                                        // ExoPlayer unsupported-codec path recorded it).
                                                        preferredAudioHint = trk.langHint ?: trk.label
                                                        selectTrackFn(trk, true)
                                                    }
                                                    showTrackPicker = false
                                                },
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        // "Set as default for all" (Kodi OSD): persist the
                        // currently selected audio/subtitle languages and
                        // both delays as the defaults applied at load (see
                        // PlayerDefaults precedence). Persistence is owned
                        // by the integrator via onSetPlayerDefaults; when
                        // subtitles are off, no subtitle default is saved so
                        // future episodes are not forced into subs.
                        val defaultAudioHintForSave = audioTracks.firstOrNull { it.selected }
                            ?.let { it.langHint ?: it.label }
                            ?: preferredAudioHint
                            ?: playerDefaults?.audioLangHint
                        val defaultSubHintForSave: String? = when {
                            subsOff -> null
                            activeExternalSub != null -> activeExternalSub?.lang
                            containerSubs.firstOrNull { it.selected } != null ->
                                containerSubs.first { it.selected }.langHint
                                    ?: containerSubs.first { it.selected }.label
                            preferredSubHint != null ->
                                preferredSubHint?.langHint ?: preferredSubHint?.label
                            else -> playerDefaults?.subLangHint
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(Color.White.copy(alpha = if (defaultsSaved) 0.20f else 0.12f))
                                .border(0.85.dp, Color.White.copy(alpha = 0.28f), RoundedCornerShape(14.dp))
                                .clickable {
                                    onSetPlayerDefaults(
                                        defaultAudioHintForSave,
                                        defaultSubHintForSave,
                                        PlayerDefaultsPolicy.clampedSubDelaySec(subDelaySec),
                                        playerAudioConfig.clampedDelayMs(),
                                    )
                                    defaultsSaved = true
                                    controlsInteractionTick++
                                }
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                if (defaultsSaved) Icons.Rounded.Check else Icons.Rounded.Star,
                                contentDescription = null,
                                tint = if (defaultsSaved) Color(0xFF6EE7B7) else Color.White,
                                modifier = Modifier.size(18.dp),
                            )
                            Text(
                                text = "Set as default for all",
                                style = MaterialTheme.typography.labelLarge,
                                color = Color.White,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.weight(1f),
                            )
                            if (defaultsSaved) {
                                Text(
                                    text = "Saved",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = Color(0xFF6EE7B7),
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                        }
                    }
                }
            }
        }

}
