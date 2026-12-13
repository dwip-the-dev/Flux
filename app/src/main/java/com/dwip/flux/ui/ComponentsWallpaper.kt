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

/**
 * Lightweight pure OLED obsidian canvas with ultra-soft artwork tint (zero full-screen blur pass -> 60fps).
 */
@Composable
fun AmbientAuroraWallpaper(
    artworkUrl: String?,
    modifier: Modifier = Modifier,
    ambientTint: ArtworkTintRoles? = null,
) {
    val context = LocalContext.current
    val wallpaperBrush = remember {
        Brush.verticalGradient(
            colorStops = arrayOf(
                0.0f to Color.Black.copy(alpha = 0.42f),
                0.45f to Color.Black.copy(alpha = 0.68f),
                0.80f to Color.Black.copy(alpha = 0.88f),
                1.0f to Color.Black.copy(alpha = 0.94f),
            ),
        )
    }
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black),
    ) {
        Crossfade(
            targetState = artworkUrl,
            // 820ms heroSpec matches the Home pager auto-scroll tween, so the
            // ambient wash settles with the hero page instead of lagging it.
            animationSpec = FluxMotion.heroSpec,
            label = "ambientArtwork",
            modifier = Modifier.fillMaxSize(),
        ) { url ->
            if (!url.isNullOrBlank()) {
                val backdropModel = remember(context, url) { backdropRequest(context, url) }
                AsyncImage(
                    model = backdropModel,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            alpha = 0.30f
                            scaleX = 1.15f
                            scaleY = 1.15f
                        },
                )
            }
        }

        // Artwork-tint wash over the ambient art (under the darkening
        // gradient), animated when the integrator wires [ambientTint].
        HeroTintGlow(roles = ambientTint, modifier = Modifier.fillMaxSize())

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(wallpaperBrush),
        )
    }
}

/**
 * Unified hero scrim (audit Q6), shared by the Home pager hero and the Detail
 * hero so both blend artwork into [background] identically. The top stop
 * keeps status-bar legibility, the 0.18 dip opens the middle so art stays
 * vivid, and the tail rises monotonically to the opaque page token — no
 * halo dip and no pure-black literal (end colour is the caller's
 * `palette.background`).
 */
fun HeroScrimBrush(background: Color): Brush = Brush.verticalGradient(
    colorStops = arrayOf(
        0.00f to background.copy(alpha = 0.38f),
        0.18f to Color.Transparent,
        0.38f to background.copy(alpha = 0.08f),
        0.55f to background.copy(alpha = 0.32f),
        0.72f to background.copy(alpha = 0.62f),
        0.88f to background.copy(alpha = 0.90f),
        1.00f to background,
    ),
)

/**
 * Radial artwork-tint glow (audit item 8): a soft `heroGlow` wash
 * (alpha 0.5 -> 0) that crossfades to the new roles over 600ms when the
 * hero artwork changes. Renders nothing while [roles] is null (the
 * integrator wires VM tint values; until then heroes look unchanged).
 * Callers place it over the hero image and under [HeroScrimBrush] so the
 * scrim still guarantees text legibility.
 */
@Composable
fun HeroTintGlow(
    roles: ArtworkTintRoles?,
    modifier: Modifier = Modifier,
) {
    val target = roles?.let { Color(it.heroGlow).copy(alpha = 0.5f) } ?: Color.Transparent
    val glow by animateColorAsState(
        targetValue = target,
        animationSpec = tween(durationMillis = 600),
        label = "heroTintGlow",
    )
    // Remembered by colour: at rest the glow colour is constant, so hero
    // recompositions reuse one brush instead of allocating a gradient each time.
    // (During the 600ms tint animation the colour changes per frame either way.)
    val glowBrush = remember(glow) {
        Brush.radialGradient(colors = listOf(glow, glow.copy(alpha = 0f)))
    }
    if (roles != null) {
        Box(modifier = modifier.background(glowBrush))
    }
}

/**
 * Shared press feedback (audit Q9): springy scale-down to [pressedScale]
 * driven by the caller's [interactionSource] (the same source the clickable
 * uses), via [FluxMotion.pressSpec]. Used by poster-ish cards/rows so every
 * card presses with the NuvioPosterCard feel; pass the clickable's own
 * interaction source and `indication = null` on the clickable.
 */
@Composable
fun Modifier.pressScale(
    interactionSource: MutableInteractionSource,
    pressedScale: Float = 0.94f,
): Modifier {
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) pressedScale else 1f,
        animationSpec = FluxMotion.pressSpec,
        label = "pressScale",
    )
    return graphicsLayer {
        scaleX = scale
        scaleY = scale
    }
}

/**
 * Top/bottom edge-fade overlays (audit Q4): two plain gradient Boxes drawn
 * over the parent content (top [topFade], bottom [bottomFade],
 * `fadeColor` -> transparent). The Boxes carry no clickable/pointer input,
 * so touches and scroll gestures pass straight through to the lazy
 * container underneath, and no offscreen layer is forced on that container
 * (unlike a drawWithContent pass over it). Must be called inside a Box
 * parent; fills it by default. [fadeColor] defaults to the palette
 * background token, the colour scrolling content fades into.
 */
@Composable
fun VerticalEdgeFades(
    modifier: Modifier = Modifier.fillMaxSize(),
    topFade: Dp = 20.dp,
    bottomFade: Dp = 14.dp,
    fadeColor: Color? = null,
) {
    val palette = LocalFluxPalette.current
    val fade = fadeColor ?: palette.background
    val topBrush = remember(fade) { Brush.verticalGradient(listOf(fade, Color.Transparent)) }
    val bottomBrush = remember(fade) { Brush.verticalGradient(listOf(Color.Transparent, fade)) }
    Box(modifier = modifier) {
        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .height(topFade)
                .background(topBrush),
        )
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(bottomFade)
                .background(bottomBrush),
        )
    }
}

/**
 * Box wrapper applying [VerticalEdgeFades] over [content] (e.g. a lazy
 * grid/column). The overlays are siblings drawn after [content], so they
 * sit above the scrolling items without intercepting input.
 */
@Composable
fun VerticalEdgeFadeBox(
    modifier: Modifier = Modifier,
    topFade: Dp = 20.dp,
    bottomFade: Dp = 14.dp,
    fadeColor: Color? = null,
    content: @Composable () -> Unit,
) {
    Box(modifier = modifier) {
        content()
        VerticalEdgeFades(topFade = topFade, bottomFade = bottomFade, fadeColor = fadeColor)
    }
}

/**
 * 24dp right-edge fade overlay for horizontal poster rows (audit Q4):
 * transparent -> palette background so posters dissolve into the page at
 * the row end instead of clipping hard. Non-interactive (plain Box), call
 * inside a Box wrapping the LazyRow with `Modifier.align(CenterEnd)`.
 */
@Composable
fun RightEdgeFade(
    modifier: Modifier = Modifier,
    width: Dp = 24.dp,
    fadeColor: Color? = null,
) {
    val palette = LocalFluxPalette.current
    val fade = fadeColor ?: palette.background
    val fadeBrush = remember(fade) { Brush.horizontalGradient(listOf(Color.Transparent, fade)) }
    Box(
        modifier = modifier
            .width(width)
            .fillMaxHeight()
            .background(fadeBrush),
    )
}

/**
 * Lightweight edge-fade modifier for simple containers (kept for existing
 * call sites outside the audited screens). Draws the same top/bottom
 * gradients in a single cheap `drawBehind` pass — no offscreen layer over
 * the scrolling content. Audited lazy containers use [VerticalEdgeFades] /
 * [VerticalEdgeFadeBox] instead, which draw the gradients *over* content.
 * [fadeColor] defaults to the palette background token value (#07070A).
 */
fun Modifier.verticalEdgeFade(
    topFade: Dp = 20.dp,
    bottomFade: Dp = 14.dp,
    fadeColor: Color = Color(0xFF07070A),
): Modifier = drawBehind {
    if (topFade > 0.dp) {
        val topPx = topFade.toPx()
        drawRect(
            brush = Brush.verticalGradient(
                colors = listOf(fadeColor, Color.Transparent),
                startY = 0f,
                endY = topPx,
            ),
            topLeft = Offset(0f, 0f),
            size = Size(size.width, topPx),
        )
    }
    if (bottomFade > 0.dp) {
        val bottomPx = bottomFade.toPx()
        drawRect(
            brush = Brush.verticalGradient(
                colors = listOf(Color.Transparent, fadeColor),
                startY = size.height - bottomPx,
                endY = size.height,
            ),
            topLeft = Offset(0f, size.height - bottomPx),
            size = Size(size.width, bottomPx),
        )
    }
}
