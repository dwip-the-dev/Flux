package com.dwip.flux.ui.glass

import android.os.Build
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.EaseOut
import androidx.compose.animation.core.spring
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.isSpecified
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.fastCoerceAtMost
import androidx.compose.ui.util.fastCoerceIn
import androidx.compose.ui.util.fastRoundToInt
import androidx.compose.ui.util.lerp
import com.dwip.flux.data.GlassStyle
import com.dwip.flux.ui.FluxMotion
import com.dwip.flux.ui.LocalFluxPalette
import com.kashif_e.backdrop.Backdrop
import com.kashif_e.backdrop.backdrops.layerBackdrop
import com.kashif_e.backdrop.backdrops.rememberBackdrop
import com.kashif_e.backdrop.backdrops.rememberCombinedBackdrop
import com.kashif_e.backdrop.backdrops.rememberLayerBackdrop
import com.kashif_e.backdrop.drawBackdrop
import com.kashif_e.backdrop.effects.blur
import com.kashif_e.backdrop.effects.lens
import com.kashif_e.backdrop.effects.vibrancy
import com.kashif_e.backdrop.highlight.Highlight
import com.kashif_e.backdrop.shadow.InnerShadow
import com.kashif_e.backdrop.shadow.Shadow
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sign
import kotlin.math.sin
import kotlin.math.tanh

// Rim-light recipe (eye-candy P0-4/D3): a 1dp gradient border whose white
// alpha runs top -> sides -> bottom, tint-only over the existing glass
// surface (no extra backdrop pass). The lightweight card's top sheen trades
// its flat fill for the same kind of cheap gradient rect.
private const val RIM_TOP_ALPHA = 0.40f
private const val RIM_ACTIVE_TOP_ALPHA = 0.58f
private const val RIM_SIDE_ALPHA = 0.12f
private const val RIM_BOTTOM_ALPHA = 0.04f
private val RIM_BORDER_WIDTH = 1.dp
private const val LIGHTWEIGHT_SHEEN_TOP_ALPHA = 0.10f
private const val LIGHTWEIGHT_SHEEN_FRACTION = 0.45f

/** Shared rim-light gradient: bright top edge, faint bottom edge. */
private fun rimLightBrush(
    topAlpha: Float = RIM_TOP_ALPHA,
    sideAlpha: Float = RIM_SIDE_ALPHA,
    bottomAlpha: Float = RIM_BOTTOM_ALPHA,
): Brush = Brush.verticalGradient(
    colorStops = arrayOf(
        0f to Color.White.copy(alpha = topAlpha),
        0.5f to Color.White.copy(alpha = sideAlpha),
        1f to Color.White.copy(alpha = bottomAlpha),
    ),
)

/**
 * Crystal-clear, optically bending Apple Liquid Glass pill button (no cloudy frost wash).
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun LiquidGlassButton(
    onClick: () -> Unit,
    backdrop: Backdrop,
    modifier: Modifier = Modifier,
    height: Dp = 48.dp,
    primaryWhite: Boolean = false,
    tint: Color = Color.Unspecified,
    isInteractive: Boolean = true,
    enabled: Boolean = true,
    onLongClick: (() -> Unit)? = null,
    content: @Composable RowScope.() -> Unit,
) {
    val animationScope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    val interactiveHighlight = remember(animationScope) {
        InteractiveHighlight(animationScope = animationScope)
    }
    // Focus drives both the highlight's alpha/scale lift (via the shared
    // interactionSource, collected inside InteractiveHighlight) and the
    // stronger rim border below, since combinedClickable runs with
    // indication = null when interactive.
    val isFocused by interactiveHighlight.interactionSource.collectIsFocusedAsState()
    val reducedMotion = FluxMotion.rememberReducedMotion()
    val glassSpec = rememberGlassStyleSpec()

    Row(
        modifier
            .then(
                if (glassSpec.style == GlassStyle.OPAQUE) {
                    Modifier
                        .clip(RoundedCornerShape(100.dp))
                        .background(
                            when {
                                primaryWhite -> Color.White.copy(alpha = 0.94f)
                                tint.isSpecified -> tint.copy(alpha = 0.85f)
                                else -> Color(0xFF20222A)
                            },
                        )
                        .border(RIM_BORDER_WIDTH, rimLightBrush(), RoundedCornerShape(100.dp))
                } else {
                    Modifier.drawBackdrop(
                        backdrop = backdrop,
                        shape = { RoundedCornerShape(100.dp) },
                        effects = {
                            if (!primaryWhite) {
                                applyGlassEffects(glassSpec)
                            }
                        },
                        highlight = { Highlight.Default },
                        shadow = { Shadow(radius = 12.dp, color = Color.Black.copy(alpha = 0.25f)) },
                        layerBlock = if (isInteractive) {
                            {
                                val width = size.width
                                val heightPx = size.height
                                val progress = interactiveHighlight.effectiveProgress
                                val pressedGrow = if (reducedMotion) 0f else 4f.dp.toPx() / heightPx.coerceAtLeast(1f)
                                val scaleVal = lerp(1f, 1f + pressedGrow, progress)

                                val maxOffset = size.minDimension.coerceAtLeast(1f)
                                val offset = interactiveHighlight.offset
                                translationX = maxOffset * tanh(0.05f * offset.x / maxOffset)
                                translationY = maxOffset * tanh(0.05f * offset.y / maxOffset)

                                val maxDragScale = if (reducedMotion) 0f else 4f.dp.toPx() / heightPx.coerceAtLeast(1f)
                                val angle = atan2(offset.y, offset.x)
                                scaleX = scaleVal +
                                    maxDragScale * abs(cos(angle) * offset.x / size.maxDimension.coerceAtLeast(1f)) *
                                    (width / heightPx.coerceAtLeast(1f)).fastCoerceAtMost(1f)
                                scaleY = scaleVal +
                                    maxDragScale * abs(sin(angle) * offset.y / size.maxDimension.coerceAtLeast(1f)) *
                                    (heightPx / width.coerceAtLeast(1f)).fastCoerceAtMost(1f)
                            }
                        } else null,
                        onDrawSurface = {
                            when {
                                primaryWhite -> drawRect(Color.White.copy(alpha = 0.94f))
                                tint.isSpecified -> drawRect(tint.copy(alpha = 0.14f))
                                else -> drawRect(Color.White.copy(alpha = glassSpec.surfaceTintAlpha))
                            }
                        },
                    )
                }
            )
            .combinedClickable(
                interactionSource = interactiveHighlight.interactionSource,
                indication = if (isInteractive) null else LocalIndication.current,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
                onLongClick = onLongClick?.let { cb ->
                    {
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        cb()
                    }
                },
            )
            // Clip after the backdrop layer so the press-glow rect (drawn by
            // InteractiveHighlight below) cannot paint square corners outside the pill.
            .clip(RoundedCornerShape(100.dp))
            .then(
                if (isInteractive && enabled) {
                    Modifier
                        .then(interactiveHighlight.modifier)
                        .then(interactiveHighlight.gestureModifier)
                } else Modifier,
            )
            .border(
                width = if (isFocused) 2.dp else RIM_BORDER_WIDTH,
                brush = rimLightBrush(topAlpha = if (isFocused) RIM_ACTIVE_TOP_ALPHA else RIM_TOP_ALPHA),
                shape = RoundedCornerShape(100.dp),
            )
            .height(height)
            .padding(horizontal = 18.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}

/**
 * Pure transparent optical droplet orb that bends pixels behind it without heavy blur lag.
 *
 * [lightweight] swaps the per-item backdrop lens for a flat translucent disc:
 * required wherever orbs repeat inside Lazy lists (row play/delete actions),
 * where N simultaneous backdrop draws stall scrolling. Static hero/player orbs
 * keep the default optical path.
 */
@Composable
fun LiquidGlassOrb(
    onClick: () -> Unit,
    backdrop: Backdrop,
    modifier: Modifier = Modifier,
    size: Dp = 44.dp,
    active: Boolean = false,
    enabled: Boolean = true,
    lightweight: Boolean = false,
    // Dense LazyList rows (episode/download actions) pass false: the 48dp
    // floor around three side-by-side orbs would starve the row's text
    // column on phone widths. The drawn disc keeps [size] either way.
    enforceMinTouchTarget: Boolean = true,
    content: @Composable BoxScope.() -> Unit,
) {
    val animationScope = rememberCoroutineScope()
    val highlight = remember(animationScope) { InteractiveHighlight(animationScope) }
    val isFocused by highlight.interactionSource.collectIsFocusedAsState()
    val reducedMotion = FluxMotion.rememberReducedMotion()
    val glassSpec = rememberGlassStyleSpec()

    val surface = if (lightweight || glassSpec.style == GlassStyle.OPAQUE) {
        Modifier
            .clip(CircleShape)
            .graphicsLayer {
                val s = lerp(1f, if (reducedMotion) 1f else 1.10f, highlight.effectiveProgress)
                scaleX = s
                scaleY = s
            }
            .drawBehind {
                drawRect(Color.White.copy(alpha = if (active) 0.24f else 0.10f))
            }
    } else {
        Modifier.drawBackdrop(
            backdrop = backdrop,
            shape = { CircleShape },
            effects = {
                applyGlassEffects(glassSpec, lensScale = 0.85f)
            },
            highlight = { Highlight.Default },
            shadow = { Shadow(radius = 10.dp, color = Color.Black.copy(alpha = 0.24f)) },
            layerBlock = {
                val s = lerp(1f, if (reducedMotion) 1f else 1.10f, highlight.effectiveProgress)
                scaleX = s
                scaleY = s
            },
            onDrawSurface = {
                drawRect(Color.White.copy(alpha = if (active) 0.24f else 0.10f))
            },
        )
    }

    // Outer box is the 48dp touch/semantics target (defaultMinSize, so a
    // 34-44dp orb's layout bound grows to 48dp but the drawn orb below keeps
    // its [size]); the clickable + press gesture live here so taps in the
    // expanded ring still press, while the highlight's drawn glow stays
    // clipped to the visual orb. Parent layouts therefore reserve 48dp for
    // sub-48dp orbs even though the disc itself is unchanged.
    Box(
        modifier = modifier
            .then(
                if (enforceMinTouchTarget) Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                else Modifier
            )
            .clickable(
                interactionSource = highlight.interactionSource,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            )
            .then(if (enabled) highlight.gestureModifier else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .then(surface)
                .size(size)
                .clip(CircleShape)
                .border(
                    width = if (isFocused) 2.dp else RIM_BORDER_WIDTH,
                    brush = rimLightBrush(
                        topAlpha = if (active || isFocused) RIM_ACTIVE_TOP_ALPHA else RIM_TOP_ALPHA,
                    ),
                    shape = CircleShape,
                )
                .then(if (enabled) highlight.modifier else Modifier),
            contentAlignment = Alignment.Center,
            content = content,
        )
    }
}

/**
 * High-performance transparent glass container. Uses backdrop optical lens only when [frosted] (dialogs/sheets)
 * or top-level cards; lightweight specular glass rim inside LazyLists to guarantee 60fps scrolling.
 */
@Composable
fun LiquidGlassCard(
    backdrop: Backdrop,
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 24.dp,
    frosted: Boolean = false,
    lightweight: Boolean = false,
    content: @Composable BoxScope.() -> Unit,
) {
    val glassSpec = rememberGlassStyleSpec()
    // Opaque style: solid surface, no backdrop/blur/refraction at all.
    if (glassSpec.style == GlassStyle.OPAQUE) {
        Box(
            modifier = modifier
                .clip(RoundedCornerShape(cornerRadius))
                .background(Color(0xFF15161C))
                .border(
                    width = RIM_BORDER_WIDTH,
                    brush = rimLightBrush(),
                    shape = RoundedCornerShape(cornerRadius),
                ),
            content = content,
        )
        return
    }
    if (lightweight) {
        Box(
            modifier = modifier
                .clip(RoundedCornerShape(cornerRadius))
                .drawBehind {
                    drawRect(
                        brush = Brush.verticalGradient(
                            colors = listOf(
                                Color.White.copy(alpha = LIGHTWEIGHT_SHEEN_TOP_ALPHA),
                                Color.Transparent,
                            ),
                            startY = 0f,
                            endY = size.height * LIGHTWEIGHT_SHEEN_FRACTION,
                        ),
                    )
                }
                .border(
                    width = RIM_BORDER_WIDTH,
                    brush = rimLightBrush(),
                    shape = RoundedCornerShape(cornerRadius),
                ),
            content = content,
        )
        return
    }

    Box(
        modifier = modifier
            .drawBackdrop(
                backdrop = backdrop,
                shape = { RoundedCornerShape(cornerRadius) },
                effects = {
                    applyGlassEffects(glassSpec, frosted = frosted)
                },
                highlight = { Highlight.Default },
                shadow = { Shadow(radius = 16.dp, color = Color.Black.copy(alpha = 0.24f)) },
                onDrawSurface = {
                    val alpha = if (glassSpec.style == GlassStyle.BLUR) {
                        maxOf(if (frosted) 0.16f else 0.10f, glassSpec.surfaceTintAlpha)
                    } else {
                        if (frosted) 0.10f else glassSpec.surfaceTintAlpha.coerceAtMost(0.10f)
                    }
                    drawRect(Color.White.copy(alpha = alpha))
                },
            )
            .border(
                width = RIM_BORDER_WIDTH,
                brush = rimLightBrush(),
                shape = RoundedCornerShape(cornerRadius),
            ),
        content = content,
    )
}

@Composable
fun LiquidGlassChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    backdrop: Backdrop? = null,
    modifier: Modifier = Modifier,
) {
    val palette = LocalFluxPalette.current
    val animationScope = rememberCoroutineScope()
    val highlight = remember(animationScope) { InteractiveHighlight(animationScope) }
    val isFocused by highlight.interactionSource.collectIsFocusedAsState()
    val reducedMotion = FluxMotion.rememberReducedMotion()
    val glassSpec = rememberGlassStyleSpec()
    val shape = RoundedCornerShape(100.dp)

    // heightIn(min = 48dp) is outer than the clickable/backdrop below, so the
    // pill's layout + touch height floor at 48dp (text stays centred by the
    // Box); FlowRow parents reserve the taller row height.
    Box(
        modifier = modifier
            .heightIn(min = 48.dp)
            .graphicsLayer {
                val s = lerp(1f, if (reducedMotion) 1f else 0.94f, highlight.effectiveProgress)
                scaleX = s
                scaleY = s
            }
            .clip(shape)
            .then(
                if (backdrop != null && selected && glassSpec.style != GlassStyle.OPAQUE) {
                    Modifier.drawBackdrop(
                        backdrop = backdrop,
                        shape = { shape },
                        effects = { applyGlassEffects(glassSpec, lensScale = 0.7f) },
                        highlight = { Highlight.Default },
                        onDrawSurface = { drawRect(Color.White.copy(alpha = 0.90f)) },
                    )
                } else {
                    Modifier
                        .drawBehind {
                            drawRect(Color.White.copy(alpha = if (selected) 0.92f else 0.06f))
                        }
                        .border(
                            width = 0.8.dp,
                            brush = Brush.verticalGradient(
                                listOf(
                                    Color.White.copy(alpha = if (selected) 0.7f else 0.24f),
                                    Color.White.copy(alpha = 0.06f),
                                ),
                            ),
                            shape = shape,
                        )
                },
            )
            .then(
                if (isFocused) {
                    Modifier.border(
                        width = 2.dp,
                        brush = rimLightBrush(topAlpha = RIM_ACTIVE_TOP_ALPHA),
                        shape = shape,
                    )
                } else {
                    Modifier
                },
            )
            .clickable(interactionSource = highlight.interactionSource, indication = null, role = Role.Tab, onClick = onClick)
            .semantics { this.selected = selected }
            .then(highlight.modifier)
            .then(highlight.gestureModifier)
            .padding(horizontal = 15.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = if (selected) Color.Black else palette.textPrimary.copy(alpha = 0.90f),
            fontSize = 13.sp,
            style = androidx.compose.material3.MaterialTheme.typography.labelLarge,
        )
    }
}

@Composable
fun LiquidGlassToggle(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    backdrop: Backdrop,
    modifier: Modifier = Modifier,
    label: String? = null,
) {
    val accentColor = Color(0xFF30D158)
    val trackColor = Color.White.copy(alpha = 0.20f)

    val density = LocalDensity.current
    val isLtr = LocalLayoutDirection.current == LayoutDirection.Ltr
    val dragWidth = with(density) { 22f.dp.toPx() }
    val animationScope = rememberCoroutineScope()
    var didDrag by remember { mutableStateOf(false) }
    var fraction by remember { mutableFloatStateOf(if (checked) 1f else 0f) }
    // The remembered drag animation outlives recompositions: read latest values via
    // updated-state delegates instead of capturing the first composition's `checked`.
    val currentChecked by rememberUpdatedState(checked)
    val currentOnCheckedChange by rememberUpdatedState(onCheckedChange)
    // Read via updated-state so a later label change reaches the semantics
    // node (the semantics lambda below would otherwise keep the first value).
    val currentLabel by rememberUpdatedState(label)
    val reducedMotion = FluxMotion.rememberReducedMotion()
    val glassSpec = rememberGlassStyleSpec()
    // The drag callbacks below are created once (remember) and would otherwise
    // capture the first composition's layout direction / drag width forever
    // (rotation or locale change flipped drag direction incorrectly).
    val currentIsLtr by rememberUpdatedState(isLtr)
    val currentDragWidth by rememberUpdatedState(dragWidth)

    val drag = remember(animationScope, reducedMotion) {
        DampedDragAnimation(
            animationScope = animationScope,
            initialValue = fraction,
            valueRange = 0f..1f,
            visibilityThreshold = 0.001f,
            initialScale = 1f,
            pressedScale = 1.35f,
            reducedMotion = reducedMotion,
            onDragStarted = {},
            // Drag callbacks drive the thumb directly via updateValue()
            // (receiver scope): the previous snapshotFlow{fraction} collector
            // added a snapshot round-trip of latency to every pointer event
            // and, worse, its snapTo cancelled the spring started by the
            // checked-change effect below, so external toggles teleported
            // and spiked the velocity tracker instead of springing.
            onDragStopped = {
                if (didDrag) {
                    fraction = if (targetValue >= 0.5f) 1f else 0f
                    updateValue(fraction)
                    currentOnCheckedChange(fraction == 1f)
                    didDrag = false
                } else {
                    fraction = if (currentChecked) 0f else 1f
                    updateValue(fraction)
                    currentOnCheckedChange(fraction == 1f)
                }
            },
            onDrag = { _, dragAmount ->
                if (!didDrag) didDrag = dragAmount.x != 0f
                val delta = dragAmount.x / currentDragWidth.coerceAtLeast(1f)
                fraction = if (currentIsLtr) (fraction + delta).fastCoerceIn(0f, 1f) else (fraction - delta).fastCoerceIn(0f, 1f)
                updateValue(fraction)
            },
            // Interrupted drag: settle back to the pre-drag state WITHOUT
            // committing a toggle the user never completed.
            onDragCancelled = {
                fraction = if (currentChecked) 1f else 0f
                updateValue(fraction)
                didDrag = false
            },
        )
    }

    // External checked changes (parent/VM state, not a user drag — drags set
    // fraction and the thumb value directly above, then report through
    // onCheckedChange, which lands here with target == fraction and no-ops):
    // sync the drag base fraction and spring the thumb to the new state.
    LaunchedEffect(checked, drag) {
        val target = if (checked) 1f else 0f
        if (target != fraction) {
            fraction = target
            drag.animateToValue(target)
        }
    }

    val trackBackdrop = rememberLayerBackdrop()

    // Semantics + drag live on the OUTER box so the whole track is the
    // switch touch/activation target — previously only the 34dp thumb (whose
    // layout bounds sit at the start edge) responded to taps and drags.
    // heightIn(min = 48dp) floors the outer touch/semantics height at 48dp
    // while the drawn track stays 60x30dp, centred vertically by
    // CenterStart (9dp of invisible hit padding top/bottom); parent rows
    // therefore reserve at least 48dp for the toggle.
    Box(
        modifier
            .heightIn(min = 48.dp)
            .semantics {
                role = Role.Switch
                stateDescription = if (currentChecked) "On" else "Off"
                currentLabel?.let { contentDescription = it }
                onClick {
                    fraction = if (currentChecked) 0f else 1f
                    drag.updateValue(fraction)
                    currentOnCheckedChange(fraction == 1f)
                    true
                }
            }
            .then(drag.modifier),
        contentAlignment = Alignment.CenterStart,
    ) {
        Box(
            Modifier
                .layerBackdrop(trackBackdrop)
                .clip(RoundedCornerShape(100.dp))
                .drawBehind {
                    val f = drag.value
                    drawRect(lerp(trackColor, accentColor, f))
                }
                .size(60.dp, 30.dp),
        )

        Box(
            Modifier
                .graphicsLayer {
                    val f = drag.value
                    val pad = 3f.dp.toPx()
                    translationX = if (isLtr) lerp(pad, pad + dragWidth, f) else lerp(-pad, -(pad + dragWidth), f)
                }
                .drawBackdrop(
                    backdrop = rememberCombinedBackdrop(
                        backdrop,
                        rememberBackdrop(trackBackdrop) { drawBackdrop ->
                            val p = drag.pressProgress
                            val sx = lerp(0.7f, 0.9f, p)
                            val sy = lerp(0.2f, 0.9f, p)
                            scale(sx, sy) { drawBackdrop() }
                        },
                    ),
                    shape = { RoundedCornerShape(100.dp) },
                    effects = {
                        val p = drag.pressProgress
                        if (glassSpec.style == GlassStyle.BLUR) {
                            blur(glassSpec.blurRadius.toPx())
                        } else if (glassSpec.style == GlassStyle.LIQUID_GLASS && p > 0.02f) {
                            lens(6f.dp.toPx() * p, 12f.dp.toPx() * p, chromaticAberration = true)
                        }
                    },
                    highlight = { Highlight.Ambient.copy(alpha = drag.pressProgress.coerceAtLeast(0.35f)) },
                    shadow = { Shadow(radius = 4.dp, color = Color.Black.copy(alpha = 0.25f)) },
                    innerShadow = {
                        val p = drag.pressProgress
                        InnerShadow(radius = 4.dp * p, alpha = p)
                    },
                    layerBlock = {
                        scaleX = drag.scaleX
                        scaleY = drag.scaleY
                        val v = drag.velocity / 50f
                        scaleX /= 1f - (v * 0.75f).fastCoerceIn(-0.2f, 0.2f)
                        scaleY *= 1f - (v * 0.25f).fastCoerceIn(-0.2f, 0.2f)
                    },
                    onDrawSurface = {
                        val p = drag.pressProgress
                        drawRect(Color.White.copy(alpha = 1f - p * 0.85f))
                    },
                )
                .size(34.dp, 24.dp),
        )
    }
}

@Composable
@Suppress("DEPRECATION") // legacy BasicTextField flavor; TextFieldState-based migration is a separate rewrite
fun LiquidGlassSearchField(
    value: String,
    onValueChange: (String) -> Unit,
    backdrop: Backdrop,
    modifier: Modifier = Modifier,
    placeholder: String = "Search movies, series, anime…",
    leadingIcon: @Composable (() -> Unit)? = null,
    trailingIcon: @Composable (() -> Unit)? = null,
    onSubmit: () -> Unit = {},
    keyboardOptions: androidx.compose.foundation.text.KeyboardOptions =
        androidx.compose.foundation.text.KeyboardOptions(
            imeAction = androidx.compose.ui.text.input.ImeAction.Search,
        ),
) {
    val palette = LocalFluxPalette.current
    val glassSpec = rememberGlassStyleSpec()
    Row(
        modifier = modifier
            .drawBackdrop(
                backdrop = backdrop,
                shape = { RoundedCornerShape(100.dp) },
                effects = {
                    applyGlassEffects(glassSpec)
                },
                highlight = { Highlight.Default },
                shadow = { Shadow(radius = 12.dp, color = Color.Black.copy(alpha = 0.22f)) },
                onDrawSurface = {
                    drawRect(Color.White.copy(alpha = glassSpec.surfaceTintAlpha))
                },
            )
            .border(
                width = RIM_BORDER_WIDTH,
                brush = rimLightBrush(),
                shape = RoundedCornerShape(100.dp),
            )
            .height(50.dp)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (leadingIcon != null) leadingIcon()
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            // The placeholder is drawn as a sibling Text, invisible to the
            // editable node's semantics; expose it while the field is empty so
            // screen readers announce what the field accepts.
            modifier = Modifier
                .weight(1f)
                .then(
                    if (value.isEmpty()) {
                        Modifier.semantics { contentDescription = placeholder }
                    } else {
                        Modifier
                    },
                ),
            singleLine = true,
            cursorBrush = SolidColor(Color.White),
            textStyle = TextStyle(color = Color.White, fontSize = 15.sp),
            keyboardOptions = keyboardOptions,
            keyboardActions = androidx.compose.foundation.text.KeyboardActions(
                onSearch = { onSubmit() },
            ),
            decorationBox = { inner ->
                Box(contentAlignment = Alignment.CenterStart) {
                    if (value.isEmpty()) {
                        Text(
                            text = placeholder,
                            color = palette.textMuted,
                            fontSize = 15.sp,
                        )
                    }
                    inner()
                }
            },
        )
        if (trailingIcon != null) trailingIcon()
    }
}

// Scale hook read by LiquidBottomTab: the dock's invisible sample row (Layer 2
// below) provides a press-driven scale so icons magnify inside the droplet's
// refraction; the visible row always composes at this 1f default.
internal val LocalLiquidBottomTabScale = staticCompositionLocalOf { { 1f } }

/**
 * Pure transparent crystal-bending Apple Liquid Glass tab dock.
 * Fixed tab selection sync: tapping ANY tab directly animates the liquid droplet spotlight smoothly to that tab.
 */
@Composable
fun LiquidBottomTabs(
    selectedTabIndex: Int,
    onTabSelected: (index: Int) -> Unit,
    backdrop: Backdrop,
    tabsCount: Int,
    modifier: Modifier = Modifier,
    /** Drawn on top of the active pill in Blur/Opaque modes (the pill is a
     *  solid surface painted after the icon row in Layer 1 — without this the
     *  selected tab's icon was hidden). Liquid Glass refracts the icon row
     *  through its lens, so it must NOT draw this duplicate. */
    activeTabContent: (@Composable (Int) -> Unit)? = null,
    content: @Composable RowScope.() -> Unit,
) {
    val tabsBackdrop = rememberLayerBackdrop()

    BoxWithConstraints(modifier, contentAlignment = Alignment.CenterStart) {
        val density = LocalDensity.current
        // Single guarded count for every index/range use below: the raw
        // `tabsCount - 1` coerces in onDrag/onDragStopped threw
        // IllegalArgumentException (fastCoerceIn(0, -1)) for an empty tab
        // set, and a mid-drag shrink could report an out-of-range index.
        val safeTabsCount = tabsCount.coerceAtLeast(1)
        val tabWidth = with(density) {
            (constraints.maxWidth.toFloat() - 8f.dp.toPx()) / safeTabsCount
        }

        val offsetAnimation = remember { Animatable(0f) }
        // Keyed on maxWidth too: the derived lambda captured the first layout's
        // constraints, so after a resize/rotation the panel tilt kept dividing
        // by the stale width.
        val panelOffset by remember(density, constraints.maxWidth) {
            derivedStateOf {
                val fraction = (offsetAnimation.value / constraints.maxWidth.coerceAtLeast(1)).fastCoerceIn(-1f, 1f)
                with(density) {
                    4f.dp.toPx() * fraction.sign * EaseOut.transform(abs(fraction))
                }
            }
        }

        val isLtr = LocalLayoutDirection.current == LayoutDirection.Ltr
        val animationScope = rememberCoroutineScope()

        // The drag object is remembered across recompositions; read the latest
        // geometry/callbacks through updated-state delegates instead of the
        // values captured at creation (stale tabWidth after rotation/resize
        // made horizontal drags step by the wrong tab fraction).
        val currentTabWidth by rememberUpdatedState(tabWidth)
        val currentIsLtr by rememberUpdatedState(isLtr)
        val currentOnTabSelected by rememberUpdatedState(onTabSelected)
        val currentSelectedTabIndex by rememberUpdatedState(selectedTabIndex)
        val currentPanelOffset by rememberUpdatedState(panelOffset)
        val reducedMotion = FluxMotion.rememberReducedMotion()
        val glassSpec = rememberGlassStyleSpec()

        // Keyed on tabsCount: its valueRange must be rebuilt when the tab set
        // changes size, or animateToValue coerces into the old range.
        val drag = remember(animationScope, tabsCount, reducedMotion) {
            // Single in-flight panel-offset snap, coalesced across drag
            // events (cancel-and-replace): without it every pointer event
            // queued its own snap coroutine. Captured by the drag callbacks
            // below; rebuilt together with `drag` when tabsCount changes.
            var offsetSnapJob: Job? = null
            DampedDragAnimation(
                animationScope = animationScope,
                initialValue = selectedTabIndex.coerceIn(0, safeTabsCount - 1).toFloat(),
                valueRange = 0f..(safeTabsCount - 1).toFloat(),
                visibilityThreshold = 0.001f,
                initialScale = 1f,
                pressedScale = 1.24f,
                reducedMotion = reducedMotion,
                onDragStarted = {},
                onDragStopped = {
                    val targetIndex = targetValue.fastRoundToInt().fastCoerceIn(0, safeTabsCount - 1)
                    currentOnTabSelected(targetIndex)
                    animateToValue(targetIndex.toFloat())
                    animationScope.launch {
                        offsetAnimation.animateTo(0f, spring(1f, 300f, 0.5f))
                    }
                    Unit
                },
                onDrag = { _, dragAmount ->
                    val nextVal = (targetValue + dragAmount.x / currentTabWidth.coerceAtLeast(1f) * if (currentIsLtr) 1f else -1f)
                        .fastCoerceIn(0f, (safeTabsCount - 1).toFloat())
                    updateValue(nextVal)
                    offsetSnapJob?.cancel()
                    offsetSnapJob = animationScope.launch {
                        offsetAnimation.snapTo(offsetAnimation.value + dragAmount.x)
                    }
                },
                // Interrupted drag: snap the droplet back to the selected tab
                // without firing onTabSelected.
                onDragCancelled = {
                    animateToValue(currentSelectedTabIndex.toFloat())
                    animationScope.launch {
                        offsetAnimation.animateTo(0f, spring(1f, 300f, 0.5f))
                    }
                    // Explicit Unit: the launch above returns a Job, which is
                    // not a valid trailing value for this Unit callback.
                    Unit
                },
            )
        }

        // Sync droplet immediately whenever selectedTabIndex changes via direct tap or programmatic navigation!
        // Keyed on drag too: when tabsCount rebuilds the drag instance, the
        // new one's initialValue is already the selected tab, but an
        // out-of-range selectedTabIndex must still be pulled into the new
        // range instead of leaving the droplet parked beyond the last tab.
        LaunchedEffect(selectedTabIndex, drag) {
            val targetIndex = selectedTabIndex.coerceIn(0, safeTabsCount - 1)
            if (drag.targetValue != targetIndex.toFloat()) {
                drag.animateToValue(targetIndex.toFloat())
            }
        }

        val interactiveHighlight = remember(animationScope) {
            InteractiveHighlight(
                animationScope = animationScope,
                position = { size, _ ->
                    Offset(
                        if (currentIsLtr) (drag.value + 0.5f) * currentTabWidth + currentPanelOffset
                        else size.width - (drag.value + 0.5f) * currentTabWidth + currentPanelOffset,
                        size.height / 2f,
                    )
                },
            )
        }

        // Layer 1: pure crystal transparent liquid glass capsule dock (no cloudy frost blur, pure bending refraction)
        Row(
            Modifier
                .graphicsLayer { translationX = panelOffset }
                .then(
                    if (glassSpec.style == GlassStyle.OPAQUE) {
                        Modifier
                            .clip(RoundedCornerShape(100.dp))
                            .background(Color(0xFF15161C))
                    } else {
                        Modifier.drawBackdrop(
                            backdrop = backdrop,
                            shape = { RoundedCornerShape(100.dp) },
                            effects = {
                                applyGlassEffects(glassSpec, lensScale = 1.1f)
                            },
                            highlight = { Highlight.Default },
                            shadow = { Shadow(radius = 20.dp, color = Color.Black.copy(alpha = 0.34f)) },
                            layerBlock = {
                                val p = drag.pressProgress
                                val grow = if (reducedMotion) 0f else 10f.dp.toPx() / size.width.coerceAtLeast(1f)
                                val s = lerp(1f, 1f + grow, p)
                                scaleX = s
                                scaleY = s
                            },
                            onDrawSurface = {
                                drawRect(Color.White.copy(alpha = glassSpec.surfaceTintAlpha))
                            },
                        )
                    },
                )
                // Clip before the press-glow modifier, same reason as the button:
                // otherwise its rect paints square corners outside the pill dock.
                .clip(RoundedCornerShape(100.dp))
                .then(interactiveHighlight.modifier)
                .height(64.dp)
                .fillMaxWidth()
                .padding(4.dp),
            verticalAlignment = Alignment.CenterVertically,
            content = content,
        )

        // Layer 2: invisible crisp white tab row sampled into tabsBackdrop.
        // Restored (user preference over the iteration-5 dedupe): the droplet's
        // magnification of the active icon is the dock's signature feel, worth
        // the double composition cost at this fixed 4-tab size.
        CompositionLocalProvider(
            LocalLiquidBottomTabScale provides {
                if (reducedMotion) 1f else lerp(1f, 1.18f, drag.pressProgress)
            },
        ) {
            Row(
                Modifier
                    .clearAndSetSemantics {}
                    .alpha(0f)
                    .layerBackdrop(tabsBackdrop)
                    .graphicsLayer { translationX = panelOffset }
                    .then(interactiveHighlight.modifier)
                    .height(56.dp)
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp)
                    .graphicsLayer(colorFilter = ColorFilter.tint(Color.White)),
                verticalAlignment = Alignment.CenterVertically,
                content = content,
            )
        }

        // Layer 3: active-tab pill.
        //  - LIQUID_GLASS: backdrop-sampling pill with the lens refraction,
        //    so the pill itself bends the content underneath (and keeps its
        //    liquid feel while dragged).
        //  - BLUR / OPAQUE: a plain Compose frosted pill (no backdrop
        //    sampling — over posters it read as an empty transparent hole).
        val pillModifier = if (glassSpec.style == GlassStyle.LIQUID_GLASS) {
            Modifier
                .padding(horizontal = 4.dp)
                .padding(2.dp)
                .graphicsLayer {
                    translationX = if (isLtr) drag.value * tabWidth + panelOffset
                    else size.width - (drag.value + 1f) * tabWidth + panelOffset
                }
                .then(interactiveHighlight.gestureModifier)
                .then(drag.modifier)
                .drawBackdrop(
                    backdrop = rememberCombinedBackdrop(
                        backdrop,
                        rememberBackdrop(tabsBackdrop) { drawBackdrop ->
                            drawBackdrop()
                        },
                    ),
                    shape = { RoundedCornerShape(100.dp) },
                    effects = {
                        vibrancy()
                        lens(
                            refractionHeight = glassSpec.refractionHeight.toPx() * 0.85f,
                            refractionAmount = glassSpec.refractionAmount.toPx() * 0.85f,
                            depthEffect = glassSpec.depthEffect,
                            chromaticAberration = glassSpec.chromaticAberrationStrength >= 0.5f,
                        )
                    },
                    highlight = {
                        val p = drag.pressProgress
                        Highlight.Ambient.copy(alpha = 0.55f + 0.45f * p)
                    },
                    shadow = {
                        Shadow(radius = 8.dp, color = Color.Black.copy(alpha = 0.22f * (0.4f + 0.6f * drag.pressProgress)))
                    },
                    innerShadow = {
                        val p = drag.pressProgress
                        InnerShadow(radius = 6.dp * p, alpha = p)
                    },
                    layerBlock = {
                        scaleX = drag.scaleX
                        scaleY = drag.scaleY
                        val v = drag.velocity / 10f
                        scaleX /= 1f - (v * 0.75f).fastCoerceIn(-0.2f, 0.2f)
                        scaleY *= 1f - (v * 0.25f).fastCoerceIn(-0.2f, 0.2f)
                    },
                    onDrawSurface = {
                        drawRect(Color.White.copy(alpha = 0.16f))
                    },
                )
                .height(56.dp)
                .fillMaxWidth(1f / safeTabsCount)
        } else {
            Modifier
                .padding(horizontal = 4.dp)
                .graphicsLayer {
                    translationX = if (isLtr) drag.value * tabWidth + panelOffset
                    else size.width - (drag.value + 1f) * tabWidth + panelOffset
                }
                .then(interactiveHighlight.gestureModifier)
                .then(drag.modifier)
                .clip(RoundedCornerShape(100.dp))
                .background(
                    brush = if (glassSpec.style == GlassStyle.OPAQUE) {
                        // Opaque: a subtle solid chip INSIDE the dock only — no
                        // rim, no overhang, no background showing through.
                        Brush.verticalGradient(colors = listOf(Color(0xFF262932), Color(0xFF23262F)))
                    } else {
                        Brush.verticalGradient(
                            colors = listOf(
                                Color.White.copy(alpha = pillTopAlpha(glassSpec.style)),
                                Color.White.copy(alpha = pillBottomAlpha(glassSpec.style)),
                            ),
                        )
                    },
                    shape = RoundedCornerShape(100.dp),
                )
                .then(
                    if (glassSpec.style == GlassStyle.OPAQUE) {
                        Modifier
                    } else {
                        Modifier.border(
                            width = 1.dp,
                            brush = rimLightBrush(topAlpha = 0.55f),
                            shape = RoundedCornerShape(100.dp),
                        )
                    },
                )
                .height(56.dp)
                .fillMaxWidth(1f / safeTabsCount)
        }
        Box(pillModifier) {
            if (glassSpec.style != GlassStyle.LIQUID_GLASS && activeTabContent != null) {
                val activeIdx = selectedTabIndex.coerceIn(0, safeTabsCount - 1)
                Column(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    activeTabContent(activeIdx)
                }
            }
        }
    }
}

@Composable
fun RowScope.LiquidBottomTab(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    val scale = LocalLiquidBottomTabScale.current
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()
    Column(
        modifier
            .clip(RoundedCornerShape(100.dp))
            .then(
                if (isFocused) {
                    Modifier.border(
                        width = 2.dp,
                        brush = rimLightBrush(topAlpha = RIM_ACTIVE_TOP_ALPHA),
                        shape = RoundedCornerShape(100.dp),
                    )
                } else {
                    Modifier
                },
            )
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                role = Role.Tab,
                onClick = onClick,
            )
            .semantics { this.selected = selected }
            .fillMaxHeight()
            .weight(1f)
            .graphicsLayer {
                val s = scale()
                scaleX = s
                scaleY = s
            },
        verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
        content = content,
    )
}

private fun pillTopAlpha(style: GlassStyle): Float = when (style) {
    GlassStyle.LIQUID_GLASS -> 0.20f
    GlassStyle.BLUR -> 0.30f
    GlassStyle.OPAQUE -> 0.62f
}

private fun pillBottomAlpha(style: GlassStyle): Float = when (style) {
    GlassStyle.LIQUID_GLASS -> 0.10f
    GlassStyle.BLUR -> 0.18f
    GlassStyle.OPAQUE -> 0.48f
}
