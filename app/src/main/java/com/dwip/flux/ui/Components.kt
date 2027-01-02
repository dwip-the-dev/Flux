package com.dwip.flux.ui

import android.content.Context
import android.os.Build
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.EaseInExpo
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.painter.ColorPainter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.compose.AsyncImagePainter
import coil.request.ImageRequest
import com.dwip.flux.data.ArtworkTintRoles
import com.dwip.flux.data.HistoryEntry
import com.dwip.flux.data.MediaItem
import com.dwip.flux.data.MediaKind
import com.dwip.flux.ui.glass.LiquidBottomTab
import com.dwip.flux.ui.glass.LiquidBottomTabs
import com.dwip.flux.ui.glass.LiquidGlassButton
import com.dwip.flux.ui.glass.LiquidGlassCard
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.kashif_e.backdrop.Backdrop
import java.util.Locale

@Composable
fun FloatingGlassNavBar(
    tabs: List<Pair<String, ImageVector>>,
    selectedIndex: Int,
    backdrop: Backdrop,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalFluxPalette.current
    Box(
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = if (tabs.size >= 5) 10.dp else 18.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        LiquidBottomTabs(
            selectedTabIndex = selectedIndex,
            onTabSelected = onSelect,
            backdrop = backdrop,
            tabsCount = tabs.size,
            activeTabContent = if (selectedIndex in tabs.indices) {
                { idx ->
                    val (label, icon) = tabs[idx]
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(if (tabs.size >= 5) 19.dp else 21.dp),
                    )
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = if (tabs.size >= 5) 10.sp else 11.sp),
                        color = Color.White,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            } else null,
        ) {
            tabs.forEachIndexed { idx, (label, icon) ->
                val active = idx == selectedIndex
                LiquidBottomTab(onClick = { onSelect(idx) }, selected = active) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = if (active) Color.White else palette.textMuted,
                        modifier = Modifier.size(if (tabs.size >= 5) 19.dp else 21.dp),
                    )
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = if (tabs.size >= 5) 10.sp else 11.sp),
                        color = if (active) Color.White else palette.textMuted,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
        }
    }
}

@Composable
fun ErrorStateBox(
    message: String,
    backdrop: Backdrop,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalFluxPalette.current
    LiquidGlassCard(
        backdrop = backdrop,
        frosted = true,
        modifier = modifier
            .fillMaxWidth()
            .padding(24.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(22.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(text = message, style = MaterialTheme.typography.bodyMedium, color = palette.textMuted)
            Spacer(modifier = Modifier.height(16.dp))
            LiquidGlassButton(
                onClick = onRetry,
                backdrop = backdrop,
                primaryWhite = true,
            ) {
                Icon(Icons.Rounded.Refresh, contentDescription = null, tint = Color.Black, modifier = Modifier.size(18.dp))
                Text("Retry", color = Color.Black, fontWeight = FontWeight.Bold)
            }
        }
    }
}

/**
 * Netflix-style dual-layer "F" zoom home animation: two layered F glyphs
 * (bright front, dark back) start centered, then separate in depth while
 * the camera pushes in — the front surges ahead as the back layer lags —
 * until the F fills the screen and fades straight into Home. Tap anywhere
 * skips. Reduced-motion (animator duration scale 0) degrades to a fade.
 */
@Composable
fun NetflixFluxIntroOverlay(
    onFinished: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val reducedMotion = remember(context) {
        runCatching {
            android.provider.Settings.Global.getFloat(
                context.contentResolver,
                android.provider.Settings.Global.ANIMATOR_DURATION_SCALE,
            ) == 0f
        }.getOrDefault(false)
    }
    val fScale = remember { Animatable(1f) }
    val fScaleBack = remember { Animatable(1f) }
    val fSpread = remember { Animatable(0f) }
    val glowAlpha = remember { Animatable(0f) }
    val overlayAlpha = remember { Animatable(1f) }
    var finished by remember { mutableStateOf(false) }
    val latestOnFinished by rememberUpdatedState(onFinished)
    val finish: () -> Unit = {
        if (!finished) {
            finished = true
            latestOnFinished()
        }
    }

    LaunchedEffect(Unit) {
        if (reducedMotion) {
            overlayAlpha.animateTo(0f, tween(150))
            finish()
            return@LaunchedEffect
        }
        // Settle the dual F layers centered, then the depth zoom.
        delay(140L)
        glowAlpha.animateTo(0.85f, tween(200))

        // Netflix-N depth zoom (~620ms): front F surges ahead, the dark
        // back layer lags behind and separates sideways.
        val backZoom = launch {
            fScaleBack.animateTo(2.55f, tween(620, easing = EaseInExpo))
        }
        fScale.animateTo(3.1f, tween(500, easing = EaseInExpo))
        fSpread.animateTo(16f, tween(560, easing = FastOutSlowInEasing))
        backZoom.join()

        // Fill the screen and fade straight into Home (~450ms).
        val backFill = launch {
            fScaleBack.animateTo(26f, tween(320, easing = EaseInExpo))
        }
        fScale.animateTo(34f, tween(320, easing = EaseInExpo))
        overlayAlpha.animateTo(0f, tween(260, easing = FastOutSlowInEasing))
        backFill.join()
        finish()
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .graphicsLayer { this.alpha = overlayAlpha.value }
            .background(Color.Black)
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { finish() },
        contentAlignment = Alignment.Center,
    ) {
        // Crimson zoom glow behind the F layers.
        Box(
            modifier = Modifier
                .size(220.dp)
                .graphicsLayer {
                    scaleX = (fScale.value * 0.65f).coerceAtLeast(1f)
                    scaleY = (fScale.value * 0.65f).coerceAtLeast(1f)
                    this.alpha = glowAlpha.value * 0.35f * (1f - (fScale.value / 36f)).coerceIn(0f, 1f)
                }
                .background(
                    Brush.radialGradient(
                        listOf(Color(0xFFE50914), Color.Transparent),
                    ),
                ),
        )

        // Dark back "F" layer: lags the zoom and separates left.
        Text(
            text = "F",
            color = Color(0xFF7A0A12),
            fontSize = 60.sp,
            fontWeight = FontWeight.Black,
            modifier = Modifier.graphicsLayer {
                translationX = -fSpread.value.dp.toPx()
                scaleX = fScaleBack.value
                scaleY = fScaleBack.value
            },
        )

        // Front hero "F": separates right and zooms past the screen edges.
        Text(
            text = "F",
            color = Color(0xFFE50914),
            fontSize = 60.sp,
            fontWeight = FontWeight.Black,
            modifier = Modifier.graphicsLayer {
                translationX = fSpread.value.dp.toPx()
                scaleX = fScale.value
                scaleY = fScale.value
            },
        )
    }
}
