package com.dwip.flux.ui.glass

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.spring
import androidx.compose.foundation.MutatorMutex
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.FocusInteraction
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.util.fastFirstOrNull
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs

suspend fun PointerInputScope.inspectDragGestures(
    onDragStart: (down: PointerInputChange) -> Unit = {},
    onDragEnd: (change: PointerInputChange) -> Unit = {},
    onDragCancel: () -> Unit = {},
    onDrag: (change: PointerInputChange, dragAmount: Offset) -> Unit,
) {
    awaitEachGesture {
        val initialDown = awaitFirstDown(false, PointerEventPass.Initial)
        val down = awaitFirstDown(false)
        val drag = initialDown

        onDragStart(down)
        onDrag(drag, Offset.Zero)
        val upEvent = drag(
            pointerId = drag.id,
            onDrag = { onDrag(it, it.positionChange()) },
        )
        if (upEvent == null) onDragCancel() else onDragEnd(upEvent)
    }
}

private suspend inline fun AwaitPointerEventScope.drag(
    pointerId: PointerId,
    onDrag: (PointerInputChange) -> Unit,
): PointerInputChange? {
    val isPointerUp = currentEvent.changes.fastFirstOrNull { it.id == pointerId }?.pressed != true
    if (isPointerUp) return null
    var pointer = pointerId
    while (true) {
        val change = awaitDragOrUp(pointer) ?: return null
        if (change.isConsumed) return null
        if (change.changedToUpIgnoreConsumed()) return change
        onDrag(change)
        pointer = change.id
    }
}

private suspend inline fun AwaitPointerEventScope.awaitDragOrUp(
    pointerId: PointerId,
): PointerInputChange? {
    var pointer = pointerId
    while (true) {
        val event = awaitPointerEvent()
        val dragEvent = event.changes.fastFirstOrNull { it.id == pointer } ?: return null
        if (dragEvent.changedToUpIgnoreConsumed()) {
            val otherDown = event.changes.fastFirstOrNull { it.pressed }
            if (otherDown == null) return dragEvent else pointer = otherDown.id
        } else if (dragEvent.previousPosition != dragEvent.position) {
            return dragEvent
        }
    }
}

class InteractiveHighlight(
    val animationScope: CoroutineScope,
    val position: (size: Size, offset: Offset) -> Offset = { _, offset -> offset },
) {
    private val pressProgressSpec = spring<Float>(0.55f, 320f, 0.001f)
    private val positionSpec = spring(0.55f, 320f, Offset.VisibilityThreshold)

    private val pressProgressAnimation = Animatable(0f, 0.001f)
    private val positionAnimation =
        Animatable(Offset.Zero, Offset.VectorConverter, Offset.VisibilityThreshold)

    private var startPosition = Offset.Zero

    // The single in-flight drag-position snap (coalesced; see gestureModifier).
    private var dragPositionJob: Job? = null
    // Tracked press/position animations: each new phase cancels the previous
    // job instead of launching an untracked nested launch that races it on
    // the same Animatable (rapid press/release/re-press could otherwise leave
    // a stale animateTo writing after the newer one started).
    private var pressProgressJob: Job? = null
    private var positionJob: Job? = null

    // Shared with the clickable(s) that use this highlight (LiquidGlassButton/
    // Orb/Chip pass it as their interactionSource): focus/press interactions
    // emitted on it are collected in init below, so this highlight mirrors
    // the press glow for keyboard/DPad focus too — the clickables pass
    // indication = null, so without this focus would be invisible. Callers
    // may ALSO collectIsFocusedAsState() on this source to draw their own
    // focus border (Orb/Chip/Button do); this class only drives alpha/scale
    // via [focusProgress]/[effectiveProgress].
    val interactionSource = MutableInteractionSource()

    private val focusProgressAnimation = Animatable(0f, 0.001f)
    private var focusProgressJob: Job? = null

    val focusProgress: Float get() = focusProgressAnimation.value

    /** Press progress, or focus lifted to 65% of press — read by scale/alpha consumers. */
    val effectiveProgress: Float
        get() {
            val focused = focusProgressAnimation.value * 0.65f
            val pressed = pressProgressAnimation.value
            return if (focused > pressed) focused else pressed
        }

    fun setFocused(focused: Boolean) {
        focusProgressJob?.cancel()
        focusProgressJob = animationScope.launch {
            focusProgressAnimation.animateTo(if (focused) 1f else 0f, pressProgressSpec)
        }
    }

    init {
        animationScope.launch {
            interactionSource.interactions.collect { interaction ->
                when (interaction) {
                    is FocusInteraction.Focus -> setFocused(true)
                    is FocusInteraction.Unfocus -> setFocused(false)
                    else -> Unit
                }
            }
        }
    }

    private fun animatePressProgressTo(target: Float) {
        pressProgressJob?.cancel()
        pressProgressJob = animationScope.launch { pressProgressAnimation.animateTo(target, pressProgressSpec) }
    }

    private fun animatePositionToStart() {
        // A still-queued drag snap must not run after this and cancel the
        // spring back, which would freeze the highlight offset at the final
        // drag position (translation is read regardless of press progress).
        dragPositionJob?.cancel()
        positionJob?.cancel()
        positionJob = animationScope.launch { positionAnimation.animateTo(startPosition, positionSpec) }
    }

    val pressProgress: Float get() = pressProgressAnimation.value
    val offset: Offset get() = positionAnimation.value - startPosition

    val modifier: Modifier = Modifier.drawWithContent {
        // Effective progress: a focused (but not pressed) control glows at
        // 65% strength, mirroring the press highlight for keyboard focus.
        val focused = focusProgressAnimation.value * 0.65f
        val pressed = pressProgressAnimation.value
        val progress = if (focused > pressed) focused else pressed
        if (progress > 0f) {
            drawRect(Color.White.copy(alpha = 0.22f * progress), blendMode = BlendMode.Plus)
        }
        drawContent()
    }

    // Keyed on this instance, not the scope: if a caller recreates the
    // highlight while the composition scope survives, pointerInput restarts
    // and stops capturing the stale instance (whose jobs would launch into
    // the old scope and could leave pressProgress frozen above zero).
    val gestureModifier: Modifier = Modifier.pointerInput(this@InteractiveHighlight) {
        inspectDragGestures(
            onDragStart = { down ->
                val start = down.position
                startPosition = start
                animatePressProgressTo(1f)
                positionJob?.cancel()
                dragPositionJob?.cancel()
                dragPositionJob = animationScope.launch { positionAnimation.snapTo(start) }
            },
            onDragEnd = {
                animatePressProgressTo(0f)
                animatePositionToStart()
            },
            onDragCancel = {
                animatePressProgressTo(0f)
                animatePositionToStart()
            },
        ) { change, _ ->
            // Coalesced snap: cancel any not-yet-run snap so a main-thread
            // backlog (120Hz drag events) queues at most one pending snap —
            // the latest position — instead of one coroutine per pointer
            // event. Intermediate snaps between frames are never drawn, so
            // the visible tracking (and the end-of-gesture animate-back
            // above) is unchanged.
            dragPositionJob?.cancel()
            dragPositionJob = animationScope.launch { positionAnimation.snapTo(change.position) }
        }
    }
}

class DampedDragAnimation(
    private val animationScope: CoroutineScope,
    val initialValue: Float,
    val valueRange: ClosedRange<Float>,
    val visibilityThreshold: Float,
    val initialScale: Float,
    val pressedScale: Float,
    val onDragStarted: DampedDragAnimation.(position: Offset) -> Unit,
    val onDragStopped: DampedDragAnimation.() -> Unit,
    val onDrag: DampedDragAnimation.(size: IntSize, dragAmount: Offset) -> Unit,
    // Interrupted gestures (system takeover, parent scroll-steal) must not commit
    // the pending change the way a completed drag does; null falls back to onDragStopped.
    // NB the parentheses + `?`: the FUNCTION type is nullable (default null =
    // absent). Writing `... -> Unit?` would instead make the return type
    // nullable Unit on a non-null function type — an illegal null default, and
    // lambdas ending in a Job launch then fail the (non-coercible) Unit? return.
    val onDragCancelled: (DampedDragAnimation.() -> Unit)? = null,
    // True when the system animator duration scale is 0 (see
    // FluxMotion.rememberReducedMotion): press() then keeps scale at
    // [initialScale] (scale-to-1 fallback), leaving value/velocity motion — and
    // alpha/highlight fades driven off pressProgress — as the only feedback.
    val reducedMotion: Boolean = false,
) {
    private val valueSpec = spring<Float>(1f, 1000f, visibilityThreshold)
    private val velocitySpec = spring<Float>(0.5f, 300f, visibilityThreshold * 10f)
    private val pressProgressSpec = spring<Float>(1f, 1000f, 0.001f)
    private val scaleXSpec = spring<Float>(0.6f, 250f, 0.001f)
    private val scaleYSpec = spring<Float>(0.7f, 250f, 0.001f)

    private val valueAnimation = Animatable(initialValue, visibilityThreshold)
    // Threshold aligned with velocitySpec (visibilityThreshold * 10): with the
    // old hard-coded 5f the velocity spring snapped to zero as soon as the
    // squish velocity fell under 5 units/s, truncating the scale tail.
    private val velocityAnimation = Animatable(0f, visibilityThreshold * 10f)
    private val pressProgressAnimation = Animatable(0f, 0.001f)
    private val scaleXAnimation = Animatable(initialScale, 0.001f)
    private val scaleYAnimation = Animatable(initialScale, 0.001f)

    private val mutatorMutex = MutatorMutex()
    private val velocityTracker = VelocityTracker()

    // In-flight value/velocity animations, cancelled-and-replaced by the
    // next drag update (coalesced; see updateValue/updateVelocity) rather
    // than queueing one animateTo coroutine per pointer event.
    private var valueJob: Job? = null
    private var velocityJob: Job? = null
    // Tracked press/release/programmatic-animate jobs. Previously these were
    // anonymous launches: a release() suspended in its settle wait (below)
    // could only be discarded by the generation check *after* the wait
    // returned, and rapid animateToValue calls left orphan springs racing
    // each other on the same Animatables.
    private var pressJob: Job? = null
    private var releaseJob: Job? = null
    private var animateJob: Job? = null

    val value: Float get() = valueAnimation.value
    val progress: Float
        get() = ((value - valueRange.start) /
            (valueRange.endInclusive - valueRange.start).coerceAtLeast(0.001f)).coerceIn(0f, 1f)
    val targetValue: Float get() = valueAnimation.targetValue
    val pressProgress: Float get() = pressProgressAnimation.value
    val scaleX: Float get() = scaleXAnimation.value
    val scaleY: Float get() = scaleYAnimation.value
    val velocity: Float get() = velocityAnimation.value

    // Keyed on this instance: pointerInput only restarts when its keys
    // change, so the old Unit key kept the gesture coroutine capturing the
    // FIRST DampedDragAnimation forever. Callers that rebuild the drag
    // (LiquidBottomTabs remembers it per tabsCount) then dragged an orphan
    // instance — the visible droplet never followed the finger and the
    // stale instance reported indices against its captured old range.
    val modifier: Modifier = Modifier.pointerInput(this@DampedDragAnimation) {
        inspectDragGestures(
            onDragStart = { down -> onDragStarted(down.position); press() },
            onDragEnd = { onDragStopped(); release() },
            onDragCancel = {
                val cb = onDragCancelled
                if (cb != null) cb(this@DampedDragAnimation) else onDragStopped()
                release()
            },
        ) { _, dragAmount -> onDrag(size, dragAmount) }
    }

    // Bumped on every press so a release() still waiting out its settle delay
    // from an earlier interaction cannot un-press (shrink) the control while a
    // newer press/drag is holding it.
    private val pressGeneration = AtomicInteger(0)

    fun press() {
        pressGeneration.incrementAndGet()
        // Kill any release still waiting out its settle delay (and its
        // not-yet-launched scale-down children) so it cannot un-press this
        // newer interaction; the generation check in release() remains as a
        // second guard for the interval before cancellation lands.
        releaseJob?.cancel()
        releaseJob = null
        velocityTracker.resetTracking()
        pressJob?.cancel()
        pressJob = animationScope.launch {
            val targetScale = if (reducedMotion) initialScale else pressedScale
            launch { pressProgressAnimation.animateTo(1f, pressProgressSpec) }
            launch { scaleXAnimation.animateTo(targetScale, scaleXSpec) }
            launch { scaleYAnimation.animateTo(targetScale, scaleYSpec) }
        }
    }

    fun release() {
        val generation = pressGeneration.get()
        releaseJob?.cancel()
        releaseJob = animationScope.launch {
            // One frame-clock tick instead of a hardcoded 16ms: ~16.7ms on a
            // 60Hz panel (unchanged feel), ~8.3ms on 120Hz. animationScope
            // already drives Animatable springs via the same frame clock, so
            // withFrameNanos is available here exactly where animateTo is.
            withFrameNanos { }
            if (generation != pressGeneration.get()) return@launch
            if (value != targetValue) {
                val threshold = (valueRange.endInclusive - valueRange.start) * 0.025f
                // Bounded wait: if the value spring was cancelled mid-flight
                // (rapid re-targeting) and never emits again, an unbounded
                // first() would strand this coroutine — and the pressed
                // scale — forever. Normal settles arrive in ~300ms, well
                // inside the timeout, so the feel is unchanged; a later
                // press() also cancels this job immediately.
                withTimeoutOrNull(1_000L) {
                    snapshotFlow { valueAnimation.value }
                        .filter { abs(it - valueAnimation.targetValue) < threshold }
                        .first()
                }
            }
            if (generation != pressGeneration.get()) return@launch
            pressJob?.cancel()
            launch { pressProgressAnimation.animateTo(0f, pressProgressSpec) }
            launch { scaleXAnimation.animateTo(initialScale, scaleXSpec) }
            launch { scaleYAnimation.animateTo(initialScale, scaleYSpec) }
        }
    }

    fun updateValue(value: Float) {
        val target = value.coerceIn(valueRange)
        // Direct manipulation while dragging: snap to the finger (one frame
        // of latency) instead of spring-chasing every intermediate target.
        // Springing to each pointer event (cancel + restart per event at
        // 120Hz) made the droplet trail behind and move in sticky jumps;
        // the settle spring runs on release via animateToValue().
        valueJob?.cancel()
        valueJob = animationScope.launch {
            valueAnimation.snapTo(target)
            updateVelocity()
        }
    }

    fun animateToValue(value: Float) {
        // Cancel-and-replace: rapid programmatic re-targets (tab sync +
        // drag-stop both calling this) previously stacked anonymous mutate
        // coroutines whose spring children raced on the same Animatables.
        animateJob?.cancel()
        animateJob = animationScope.launch {
            mutatorMutex.mutate {
                press()
                val target = value.coerceIn(valueRange)
                launch { valueAnimation.animateTo(target, valueSpec) }
                if (velocity != 0f) {
                    launch { velocityAnimation.animateTo(0f, velocitySpec) }
                }
                release()
            }
        }
    }

    private fun updateVelocity() {
        velocityTracker.addPosition(System.currentTimeMillis(), Offset(value, 0f))
        val span = (valueRange.endInclusive - valueRange.start).coerceAtLeast(0.001f)
        val targetVelocity = velocityTracker.calculateVelocity().x / span
        // Same coalescing as updateValue: updateVelocity runs on every
        // animation frame of a drag, so keep at most one in-flight velocity
        // spring (animateTo interruption semantics are unchanged).
        velocityJob?.cancel()
        velocityJob = animationScope.launch { velocityAnimation.animateTo(targetVelocity, velocitySpec) }
    }
}
