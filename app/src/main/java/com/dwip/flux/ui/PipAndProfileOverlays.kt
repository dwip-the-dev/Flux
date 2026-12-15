package com.dwip.flux.ui

import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ChildCare
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.OpenInFull
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem as Media3Item
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.dwip.flux.data.HouseholdProfile
import com.dwip.flux.data.Http
import com.dwip.flux.ui.glass.LiquidGlassButton
import com.dwip.flux.ui.glass.LiquidGlassCard
import com.dwip.flux.ui.glass.LiquidGlassChip
import com.kashif_e.backdrop.Backdrop
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

/**
 * Floating draggable Picture-in-Picture mini-player for Live TV / M3U / Sports & movies
 * that stays docked while the user browses Home, Search, Library, or Episode guides.
 */
@OptIn(UnstableApi::class)
@Composable
fun InAppPipMiniPlayer(
    session: PlayerSession,
    onExpand: (Long) -> Unit,
    onClose: (Long) -> Unit,
    modifier: Modifier = Modifier,
    // False while the outgoing fullscreen PLAYER layer is still exiting
    // (M2 double-playback gate): compose the container, defer the ExoPlayer.
    playbackReady: Boolean = true,
) {
    val context = LocalContext.current
    val lifecycleOwner = context as? LifecycleOwner
    val option = session.options.getOrNull(session.activeIndex) ?: return
    var offsetX by remember { mutableFloatStateOf(0f) }
    var offsetY by remember { mutableFloatStateOf(0f) }
    var isPlaying by remember { mutableStateOf(true) }
    // Manual pause (HUD button) vs lifecycle pause (app backgrounded): only
    // the latter auto-resumes, so a user pause survives backgrounding.
    var userPaused by remember { mutableStateOf(false) }
    var pausedByLifecycle by remember { mutableStateOf(false) }
    var showHud by remember { mutableStateOf(true) }
    var currentPosMs by remember(option.url) { mutableLongStateOf(session.resumePositionMs) }
    var playerError by remember(option.url, option.headers) { mutableStateOf<PlaybackException?>(null) }

    // MPV-preferred streams (e.g. HEVC 10-bit / DV) would render black in ExoPlayer, so don't create one.
    // playbackReady=false likewise yields null here, but the UI branch below
    // distinguishes "deferred" (blank placeholder) from the MPV-unavailable state.
    val exo = remember(option.url, option.headers, option.prefersMpv, playbackReady) {
        if (!playbackReady || option.prefersMpv) {
            null
        } else {
            val dsFactory = OkHttpDataSource.Factory(Http.playerClient)
                .setUserAgent(option.headers["User-Agent"] ?: Http.UA)
                .apply {
                    if (option.headers.isNotEmpty()) setDefaultRequestProperties(option.headers)
                }
            ExoPlayer.Builder(context)
                .setMediaSourceFactory(DefaultMediaSourceFactory(dsFactory))
                .build()
                .apply {
                    val m3 = Media3Item.Builder()
                        .setUri(option.url)
                        .apply {
                            if (option.isHls || option.url.contains(".m3u8", true)) {
                                setMimeType(MimeTypes.APPLICATION_M3U8)
                            }
                        }
                        .build()
                    setMediaItem(m3)
                    if (session.resumePositionMs > 2_000L) seekTo(session.resumePositionMs)
                    playWhenReady = true
                    prepare()
                }
        }
    }

    // With no ExoPlayer behind the mini (MPV-refused, or playbackReady deferred
    // while the fullscreen layer exits), currentPosMs is what expand resumes
    // from, so keep it on the LIVE session instead of the value captured by
    // remember(option.url) at first composition (resume tracking can advance
    // session.resumePositionMs after that, e.g. the exiting fullscreen player's
    // dispose-save). With an ExoPlayer the poll below owns it.
    SideEffect {
        if (exo == null && currentPosMs != session.resumePositionMs) {
            currentPosMs = session.resumePositionMs
        }
    }

    DisposableEffect(exo) {
        val player = exo
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
            }

            override fun onPlayerError(error: PlaybackException) {
                playerError = error
            }
        }
        player?.addListener(listener)
        onDispose {
            player?.let { p ->
                currentPosMs = p.currentPosition
                p.removeListener(listener)
                p.release()
            }
        }
    }

    // Pause on backgrounding (same idiom as PlayerScreen's observer): the
    // mini player previously kept decoding/networking in the background —
    // including audio — while the app was stopped. The observer is removed
    // on dispose. A manual HUD pause (userPaused) is never auto-resumed.
    DisposableEffect(exo, lifecycleOwner) {
        val player = exo
        val observer = LifecycleEventObserver { _, event ->
            val p = player ?: return@LifecycleEventObserver
            when (event) {
                Lifecycle.Event.ON_PAUSE -> {
                    if (p.playWhenReady && !userPaused) {
                        pausedByLifecycle = true
                        p.pause()
                    } else {
                        pausedByLifecycle = false
                    }
                }
                Lifecycle.Event.ON_RESUME -> {
                    if (pausedByLifecycle && !userPaused) p.play()
                    pausedByLifecycle = false
                }
                else -> Unit
            }
        }
        lifecycleOwner?.lifecycle?.addObserver(observer)
        onDispose { lifecycleOwner?.lifecycle?.removeObserver(observer) }
    }

    LaunchedEffect(exo, lifecycleOwner) {
        val player = exo ?: return@LaunchedEffect
        while (true) {
            // While backgrounded the poll wakes every 500ms for nothing;
            // skip the position read (playback is lifecycle-paused above).
            val state = lifecycleOwner?.lifecycle?.currentState
            if (state == null || state.isAtLeast(Lifecycle.State.STARTED)) {
                currentPosMs = player.currentPosition
            }
            delay(500L)
        }
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .navigationBarsPadding()
            .padding(end = 14.dp, bottom = 92.dp),
        contentAlignment = Alignment.BottomEnd,
    ) {
        // Drag bounds: keep at least 48dp of the mini player on-screen on any
        // edge. The offsets previously accumulated unbounded (offsetX += drag.x
        // with no clamp), so one fling could park the player fully off-screen
        // — still playing, with its expand/close controls unreachable.
        val density = LocalDensity.current
        val minVisiblePx = with(density) { 48.dp.toPx() }
        val miniWidthPx = with(density) { 216.dp.toPx() }
        val miniHeightPx = with(density) { 122.dp.toPx() }
        val containerWidthPx = with(density) { maxWidth.toPx() }
        val containerHeightPx = with(density) { maxHeight.toPx() }
        val minOffsetX = -(containerWidthPx - minVisiblePx).coerceAtLeast(0f)
        val maxOffsetX = (miniWidthPx - minVisiblePx).coerceAtLeast(0f)
        val minOffsetY = -(containerHeightPx - minVisiblePx).coerceAtLeast(0f)
        val maxOffsetY = (miniHeightPx - minVisiblePx).coerceAtLeast(0f)
        // Re-clamp after rotation/resize shrinks the container under an
        // already-dragged offset.
        SideEffect {
            val clampedX = offsetX.coerceIn(minOffsetX, maxOffsetX)
            if (clampedX != offsetX) offsetX = clampedX
            val clampedY = offsetY.coerceIn(minOffsetY, maxOffsetY)
            if (clampedY != offsetY) offsetY = clampedY
        }
        Box(
            modifier = Modifier
                .offset { IntOffset(offsetX.roundToInt(), offsetY.roundToInt()) }
                .size(width = 216.dp, height = 122.dp)
                .shadow(18.dp, RoundedCornerShape(18.dp))
                .clip(RoundedCornerShape(18.dp))
                .background(Color.Black)
                .border(1.dp, Color.White.copy(alpha = 0.28f), RoundedCornerShape(18.dp))
                // Keyed on the bounds so a rotation/resize restarts the
                // detector with fresh clamps instead of the stale captured
                // values a Unit key would keep forever.
                .pointerInput(minOffsetX, maxOffsetX, minOffsetY, maxOffsetY) {
                    detectDragGestures { change, drag ->
                        change.consume()
                        offsetX = (offsetX + drag.x).coerceIn(minOffsetX, maxOffsetX)
                        offsetY = (offsetY + drag.y).coerceIn(minOffsetY, maxOffsetY)
                    }
                }
                .clickable { showHud = !showHud },
        ) {
            if (!playbackReady) {
                // Deferred until the fullscreen PLAYER layer has fully exited:
                // render nothing extra — the card above (black, rounded,
                // shadowed/bordered) is the placeholder, so the dock appears
                // instantly with no layout jump and no second player.
            } else if (exo == null) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.85f))
                        .clickable { onExpand(currentPosMs) },
                    contentAlignment = Alignment.Center,
                ) {
                    // Close orb (same dark-disc pattern as the HUD close
                    // button below); this child clickable wins over the
                    // card's expand-on-tap handler.
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(4.dp)
                            .size(32.dp)
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.55f))
                            .clickable { onClose(currentPosMs) },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Rounded.Close, contentDescription = "Close", tint = Color.White, modifier = Modifier.size(16.dp))
                    }
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(12.dp),
                    ) {
                        Icon(
                            Icons.Rounded.OpenInFull,
                            contentDescription = "Expand",
                            tint = Color.White,
                            modifier = Modifier.size(28.dp),
                        )
                        Text(
                            text = "Mini player isn't available for libmpv streams",
                            style = MaterialTheme.typography.labelMedium,
                            color = Color.White,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = session.episodeLabel ?: session.item.title,
                            style = MaterialTheme.typography.labelSmall,
                            color = Color.White.copy(alpha = 0.7f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            } else {
                val player = exo

                AndroidView(
                    factory = { ctx ->
                        PlayerView(ctx).apply {
                            useController = false
                            resizeMode = AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                            this.player = player
                        }
                    },
                    update = { pv -> if (pv.player !== player) pv.player = player },
                    // Detach the surface when the view leaves composition so
                    // the PlayerView cannot hold a surface/player that the
                    // DisposableEffect above is concurrently releasing.
                    onRelease = { pv -> if (pv.player === player) pv.player = null },
                    modifier = Modifier.fillMaxSize(),
                )

                AnimatedVisibility(
                    visible = showHud,
                    enter = fadeIn(),
                    exit = fadeOut(),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(
                                Brush.verticalGradient(
                                    listOf(
                                        Color.Black.copy(alpha = 0.65f),
                                        Color.Transparent,
                                        Color.Black.copy(alpha = 0.72f),
                                    ),
                                ),
                            )
                            .padding(8.dp),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .align(Alignment.TopCenter),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Box(
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(Color(0xFFE50914))
                                    .padding(horizontal = 6.dp, vertical = 2.dp),
                            ) {
                                Text(
                                    text = if (option.isHls) "LIVE PiP" else "PiP",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color.White,
                                    fontWeight = FontWeight.Bold,
                                )
                            }

                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                // 48dp touch target around the 26dp visual button.
                                Box(
                                    modifier = Modifier
                                        .size(48.dp)
                                        .clip(CircleShape)
                                        .clickable { onExpand(player.currentPosition) },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(26.dp)
                                            .clip(CircleShape)
                                            .background(Color.Black.copy(alpha = 0.55f)),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(Icons.Rounded.OpenInFull, contentDescription = "Expand", tint = Color.White, modifier = Modifier.size(14.dp))
                                    }
                                }
                                Box(
                                    modifier = Modifier
                                        .size(48.dp)
                                        .clip(CircleShape)
                                        .clickable { onClose(player.currentPosition) },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(26.dp)
                                            .clip(CircleShape)
                                            .background(Color.Black.copy(alpha = 0.55f)),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(Icons.Rounded.Close, contentDescription = "Close", tint = Color.White, modifier = Modifier.size(14.dp))
                                    }
                                }
                            }
                        }

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .align(Alignment.BottomStart),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = session.episodeLabel ?: session.item.title,
                                style = MaterialTheme.typography.labelSmall,
                                color = Color.White,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            // 48dp touch target around the 30dp visual button.
                            Box(
                                modifier = Modifier
                                    .size(48.dp)
                                    .clip(CircleShape)
                                    .clickable {
                                        if (player.isPlaying) {
                                            userPaused = true
                                            player.pause()
                                        } else {
                                            userPaused = false
                                            player.play()
                                        }
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(30.dp)
                                        .clip(CircleShape)
                                        .background(Color.White.copy(alpha = 0.90f)),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                        contentDescription = "Toggle Play",
                                        tint = Color.Black,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            }
                        }
                    }
                }

                if (playerError != null) {
                    // maxOf: after a fatal error ExoPlayer can report a reset (0)
                    // position; currentPosMs still holds the last polled position.
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color.Black.copy(alpha = 0.72f))
                            .clickable { onExpand(maxOf(player.currentPosition, currentPosMs)) },
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(4.dp)
                                .size(32.dp)
                                .clip(CircleShape)
                                .background(Color.Black.copy(alpha = 0.55f))
                                .clickable { onClose(maxOf(player.currentPosition, currentPosMs)) },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(Icons.Rounded.Close, contentDescription = "Close", tint = Color.White, modifier = Modifier.size(16.dp))
                        }
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.padding(12.dp),
                        ) {
                            Icon(
                                Icons.Rounded.Warning,
                                contentDescription = "Playback error",
                                tint = Color.White,
                                modifier = Modifier.size(28.dp),
                            )
                            Text(
                                text = "Couldn't play in mini player — tap to expand",
                                style = MaterialTheme.typography.labelMedium,
                                color = Color.White,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Netflix-style "Who's Watching Flux?" Household Profile switcher & quick creator modal.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ProfileSwitcherOverlay(
    profiles: List<HouseholdProfile>,
    activeProfileId: String,
    backdrop: Backdrop,
    onSelectProfile: (String) -> Unit,
    onCreateProfile: (name: String, isKids: Boolean) -> Unit,
    onManageProfiles: () -> Unit,
    onDismiss: () -> Unit,
) {
    val palette = LocalFluxPalette.current
    var showCreate by remember { mutableStateOf(false) }
    var newName by remember { mutableStateOf("") }
    var newIsKids by remember { mutableStateOf(false) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.78f))
            .clickable(onClick = onDismiss),
        contentAlignment = Alignment.Center,
    ) {
        LiquidGlassCard(
            backdrop = backdrop,
            cornerRadius = 26.dp,
            frosted = true,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp)
                .clickable(enabled = false) {},
        ) {
            Column(
                modifier = Modifier.padding(22.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        "Who's Watching?",
                        style = MaterialTheme.typography.titleLarge,
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                    )
                    Icon(
                        Icons.Rounded.Close,
                        contentDescription = "Close",
                        tint = palette.textMuted,
                        modifier = Modifier
                            .size(22.dp)
                            .clickable(onClick = onDismiss),
                    )
                }

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterHorizontally),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    profiles.forEach { p ->
                        val active = p.id == activeProfileId
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier
                                .clip(RoundedCornerShape(14.dp))
                                .clickable { onSelectProfile(p.id) }
                                .padding(6.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(64.dp)
                                    .clip(CircleShape)
                                    .background(Color(p.avatarColorHex))
                                    .border(
                                        width = if (active) 2.5.dp else 1.dp,
                                        color = if (active) Color.White else Color.White.copy(alpha = 0.28f),
                                        shape = CircleShape,
                                    ),
                                contentAlignment = Alignment.Center,
                            ) {
                                if (p.isKids) {
                                    Icon(Icons.Rounded.ChildCare, contentDescription = null, tint = Color.White, modifier = Modifier.size(30.dp))
                                } else {
                                    Text(
                                        text = p.name.firstOrNull()?.uppercase() ?: "F",
                                        style = MaterialTheme.typography.headlineSmall,
                                        color = Color.White,
                                        fontWeight = FontWeight.ExtraBold,
                                    )
                                }
                            }
                            Text(
                                text = p.name,
                                style = MaterialTheme.typography.bodyMedium,
                                color = if (active) Color.White else palette.textMuted,
                                fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                            )
                            if (p.isKids) {
                                SmallBadge("Kids · ${p.maxCertification.ifBlank { "PG" }}", Color(0xFF0E4429), Color(0xFF6EE7B7))
                            }
                        }
                    }

                    // + Add Profile button
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier
                            .clip(RoundedCornerShape(14.dp))
                            .clickable { showCreate = !showCreate }
                            .padding(6.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(64.dp)
                                .clip(CircleShape)
                                .background(Color.White.copy(alpha = 0.12f))
                                .border(1.dp, Color.White.copy(alpha = 0.25f), CircleShape),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(Icons.Rounded.Add, contentDescription = "Add profile", tint = Color.White, modifier = Modifier.size(28.dp))
                        }
                        Text("Add Profile", style = MaterialTheme.typography.bodyMedium, color = palette.textMuted)
                    }
                }

                if (showCreate) {
                    val fieldColors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = Color.White,
                        unfocusedBorderColor = palette.border,
                        focusedTextColor = Color.White,
                        unfocusedTextColor = Color.White,
                    )
                    OutlinedTextField(
                        value = newName,
                        onValueChange = { newName = it.take(64) },
                        label = { Text("Profile Name (e.g. Partner)") },
                        singleLine = true,
                        colors = fieldColors,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        LiquidGlassChip(
                            label = "Standard",
                            selected = !newIsKids,
                            onClick = { newIsKids = false },
                            backdrop = backdrop,
                        )
                        LiquidGlassChip(
                            label = "Kids Guard",
                            selected = newIsKids,
                            onClick = { newIsKids = true },
                            backdrop = backdrop,
                        )
                    }
                    LiquidGlassButton(
                        onClick = {
                            if (newName.isNotBlank()) {
                                onCreateProfile(newName.trim(), newIsKids)
                                newName = ""
                                showCreate = false
                            }
                        },
                        backdrop = backdrop,
                        primaryWhite = true,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("Create Profile", color = Color.Black, fontWeight = FontWeight.Bold)
                    }
                }

                LiquidGlassChip(
                    label = "Manage Profiles & Parental Filters",
                    selected = false,
                    onClick = onManageProfiles,
                    backdrop = backdrop,
                )
            }
        }
    }
}
