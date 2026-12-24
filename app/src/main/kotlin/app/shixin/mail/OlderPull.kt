package app.shixin.mail

import android.view.MotionEvent
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlin.math.abs

// Runtime holder for the pure OlderPullState machine in MailTabs.kt.
// Raw drag and reveal are separate snapshot states so per-frame changes only
// invalidate layout/draw reads (Modifier.graphicsLayer), never list composition.
internal class OlderPullController(
    val scopeSlot: Int,
    val filter: MailTab,
    val spec: OlderPullSpec
) {
    private var state = OlderPullState()

    var raw by mutableFloatStateOf(0f)
        private set
    var phase by mutableStateOf(OlderPullPhase.Idle)
        private set
    var message by mutableStateOf<OlderPullMessage?>(null)
        private set
    var epoch by mutableIntStateOf(0)
        private set
    var displayReveal by mutableFloatStateOf(0f)
        private set

    // Real pointer down state observed by the Final-pass pointer watcher. It
    // prevents wheel/keyboard UserInput or a delayed post-UP scroll from
    // starting or extending a pull gesture.
    private var pressed by mutableStateOf(false)
    val pointerDown: Boolean get() = pressed

    fun setPointerDown(down: Boolean) {
        pressed = down
    }

    private fun apply(next: OlderPullState) {
        val previous = state
        if (next == previous) return
        state = next
        if (next.raw != previous.raw) raw = next.raw
        if (next.phase != previous.phase) phase = next.phase
        if (next.message != previous.message) message = next.message
        if (next.epoch != previous.epoch) epoch = next.epoch
    }

    fun updateDisplayReveal(value: Float) {
        displayReveal = value.coerceIn(0f, spec.maxReveal)
    }

    fun matches(scope: LocalOlderScope): Boolean = olderPullScopeMatches(scope, scopeSlot, filter)

    // Returns the upward drag magnitude consumed into the pull. Already-dragging
    // at max distance keeps consuming so overscroll never leaks to another layer.
    fun onUpDrag(dy: Float, gate: Boolean): Float {
        if (dy <= 0f) return 0f
        val next = state.dragUp(dy, gate, spec)
        if (next == state) {
            return if (state.phase == OlderPullPhase.Dragging && gate) dy else 0f
        }
        apply(next)
        displayReveal = olderPullReveal(next.raw, spec)
        return dy
    }

    // Positive reverse drag first cancels the pull distance; the remainder is
    // returned as unconsumed so the list or pull-to-refresh can use it.
    fun onDownDrag(dy: Float): Float {
        if (dy <= 0f) return 0f
        val result = state.dragDown(dy, spec)
        if (result.consumed <= 0f) return 0f
        apply(result.state)
        displayReveal = if (result.state.phase == OlderPullPhase.Dragging) {
            olderPullReveal(result.state.raw, spec)
        } else {
            0f
        }
        return result.consumed
    }

    fun release(gate: Boolean, more: Boolean, start: () -> Boolean): Boolean {
        if (state.phase != OlderPullPhase.Dragging) return false
        val result = state.release(gate, more, spec)
        apply(result.state)
        if (!result.load) return false
        val accepted = start()
        if (!accepted) {
            apply(state.copy(raw = 0f, phase = OlderPullPhase.Idle, message = null, epoch = epoch + 1))
            return false
        }
        return true
    }

    fun requestAccessibilityLoad(gate: Boolean, more: Boolean, start: () -> Boolean): Boolean {
        val result = state.requestLoad(gate, more)
        if (result.state == state) return false
        apply(result.state)
        if (!result.load) return true
        val accepted = start()
        if (!accepted) {
            apply(state.copy(raw = 0f, phase = OlderPullPhase.Idle, message = null, epoch = epoch + 1))
            return false
        }
        return true
    }

    fun cancelGesture() {
        if (state.phase != OlderPullPhase.Dragging) return
        apply(state.cancelGesture())
    }

    fun finish(outcome: OlderPullOutcome) {
        if (state.phase != OlderPullPhase.Loading) return
        apply(state.finish(outcome))
    }

    fun dismiss(epoch: Int) {
        apply(state.dismiss(epoch))
    }
}

@Composable
internal fun OlderPullEffects(controller: OlderPullController) {
    // The row has permanent space. Release the stretch even while waiting for I/O.
    LaunchedEffect(controller, controller.phase, controller.epoch) {
        val phase = controller.phase
        val epoch = controller.epoch
        if (phase != OlderPullPhase.Dragging && controller.displayReveal > 0f) {
            animate(
                initialValue = controller.displayReveal,
                targetValue = 0f,
                animationSpec = spring(dampingRatio = 0.9f, stiffness = 380f)
            ) { value, _ ->
                if (controller.phase == phase && controller.epoch == epoch) {
                    controller.updateDisplayReveal(value)
                }
            }
            // A spring stops at its visibility threshold instead of exactly 0f.
            // Snap to exact 0f so the footer stretch finishes without residual offset.
            if (controller.phase == phase && controller.epoch == epoch) {
                controller.updateDisplayReveal(0f)
            }
        }
    }
    LaunchedEffect(controller, controller.epoch) {
        val currentEpoch = controller.epoch
        if (controller.message != null) {
            delay(OLDER_PULL_MESSAGE_MS)
            controller.dismiss(currentEpoch)
        }
    }
}

private class OlderPullConnection(
    private val controller: OlderPullController,
    private val gate: State<() -> Boolean>,
    private val more: State<() -> Boolean>,
    private val start: State<() -> Boolean>,
    private val shortList: State<() -> Boolean>,
    private val topPulled: State<() -> Boolean>,
    private val blockingPull: () -> Boolean = { false }
) : NestedScrollConnection {
    override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
        if (source != NestedScrollSource.UserInput) return Offset.Zero
        if (abs(available.y) <= abs(available.x)) return Offset.Zero
        if (!controller.pointerDown) return Offset.Zero
        if (available.y > 0f) {
            val wasDragging = controller.phase == OlderPullPhase.Dragging
            val consumed = controller.onDownDrag(available.y)
            if (consumed <= 0f) return Offset.Zero
            // Reversing an active up-pull consumes the whole frame delta so
            // the same downward drag cannot also open pull-to-refresh.
            return Offset(0f, if (wasDragging) available.y else consumed)
        }
        if (available.y < 0f && shortList.value() && !topPulled.value()) {
            val gateNow = gate.value()
            if (!gateNow) return Offset.Zero
            val consumed = controller.onUpDrag(-available.y, gateNow)
            if (consumed > 0f) return Offset(0f, -consumed)
        }
        return Offset.Zero
    }

    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
        if (source != NestedScrollSource.UserInput) return Offset.Zero
        if (available.y >= 0f) return Offset.Zero
        if (abs(available.y) <= abs(available.x)) return Offset.Zero
        val blocked=blockingOverscroll(available,source,blockingPull())
        if (blocked.y<0f) return blocked
        if (!controller.pointerDown) return Offset.Zero
        val gateNow = gate.value()
        val accepted = olderPullCanAccept(
            availableY = available.y,
            userInput = true,
            verticalDominant = true,
            gate = gateNow
        )
        if (!accepted) return Offset.Zero
        val consumed = controller.onUpDrag(-available.y, gateNow)
        return if (consumed > 0f) Offset(0f, -consumed) else Offset.Zero
    }

    override suspend fun onPreFling(available: Velocity): Velocity = Velocity.Zero
}

private fun blockingOverscroll(
    available: Offset,
    source: NestedScrollSource,
    blocking: Boolean
): Offset {
    val consumed=olderPullBlockingConsume(
        availableY=available.y,
        userInput=source==NestedScrollSource.UserInput,
        verticalDominant=abs(available.y)>abs(available.x),
        blockingPull=blocking
    )
    return if (consumed<0f) Offset(0f,consumed) else Offset.Zero
}

@Composable
internal fun rememberOlderPullConnection(
    controller: OlderPullController,
    canPull: () -> Boolean,
    canLoad: () -> Boolean,
    startLoad: () -> Boolean,
    shortList: () -> Boolean,
    topPulled: () -> Boolean,
    blockingPull: () -> Boolean = { false }
): NestedScrollConnection {
    val gate = rememberUpdatedState(canPull)
    val more = rememberUpdatedState(canLoad)
    val start = rememberUpdatedState(startLoad)
    val short = rememberUpdatedState(shortList)
    val pulled = rememberUpdatedState(topPulled)
    val blocking = rememberUpdatedState(blockingPull)
    return remember(controller) {
        OlderPullConnection(controller, gate, more, start, short, pulled) { blocking.value() }
    }
}

// Selectable lists without a pull-up controller (such as the subject thread)
// use the same guard while multi-selection is active.
@Composable
internal fun rememberSelectionOverscrollConnection(
    blocking: () -> Boolean
): NestedScrollConnection {
    val current = rememberUpdatedState(blocking)
    return remember {
        object : NestedScrollConnection {
            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset =
                blockingOverscroll(available,source,current.value())
        }
    }
}

// Observes the pointer stream without consuming it. Only a real ACTION_UP with
// a tracked pressed pointer releases once; ACTION_CANCEL, a synthetic release
// without motionEvent, or the next ACTION_DOWN cancels the unfinished drag.
@Composable
internal fun Modifier.olderPullPointerInput(
    controller: OlderPullController,
    canPull: () -> Boolean,
    canLoad: () -> Boolean,
    startLoad: () -> Boolean
): Modifier {
    val gate = rememberUpdatedState(canPull)
    val more = rememberUpdatedState(canLoad)
    val start = rememberUpdatedState(startLoad)
    return pointerInput(controller) {
        try {
            awaitPointerEventScope {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Final)
                    val motion = event.motionEvent
                    val anyPressed = event.changes.any { it.pressed }
                    when (motion?.actionMasked) {
                        MotionEvent.ACTION_DOWN -> {
                            controller.cancelGesture()
                            controller.setPointerDown(true)
                        }
                        MotionEvent.ACTION_CANCEL -> {
                            controller.cancelGesture()
                            controller.setPointerDown(false)
                        }
                        MotionEvent.ACTION_UP -> {
                            val tracked = controller.pointerDown
                            controller.setPointerDown(false)
                            if (tracked && event.changes.isNotEmpty() && !anyPressed) {
                                controller.release(gate.value(), more.value(), start.value)
                            } else {
                                controller.cancelGesture()
                            }
                        }
                        else -> {
                            if (!anyPressed) {
                                controller.cancelGesture()
                                controller.setPointerDown(false)
                            } else if (!controller.pointerDown) {
                                controller.setPointerDown(true)
                            }
                        }
                    }
                }
            }
        } catch (e: CancellationException) {
            controller.cancelGesture()
            controller.setPointerDown(false)
            throw e
        }
    }
}

internal fun Modifier.olderPullAccessibility(
    accessible: Boolean,
    controller: OlderPullController,
    canPull: () -> Boolean,
    canLoad: () -> Boolean,
    startLoad: () -> Boolean
): Modifier = semantics {
    if (accessible) {
        customActions = listOf(CustomAccessibilityAction("加载更早邮件") {
            val allowed = canPull()
            if (allowed) controller.requestAccessibilityLoad(allowed, canLoad(), startLoad) else false
        })
    }
}

private val olderPullArrowIcon by lazy {
    ImageVector.Builder("OlderPullArrow", 24.dp, 24.dp, 24f, 24f).addPath(
        pathData = PathParser().parsePathString("M12 19V5 M5 12L12 5L19 12").toNodes(),
        stroke = SolidColor(Color.Black),
        strokeLineWidth = 1.9f,
        strokeLineCap = StrokeCap.Round,
        strokeLineJoin = StrokeJoin.Round
    ).build()
}

internal fun mailRowSurface(index: Int, count: Int, footerFollows: Boolean): Modifier =
    when (mailCardEdge(index, count, footerFollows)) {
        MailCardEdge.Single -> Modifier.clip(InboxSingle)
        MailCardEdge.First -> Modifier.clip(InboxFirst)
        MailCardEdge.Last -> Modifier.clip(InboxLast)
        MailCardEdge.Middle -> Modifier
    }

internal fun Density.footerStretchPx(controller: OlderPullController, gap: Dp): Float =
    olderFooterStretch(controller.displayReveal, controller.spec.maxReveal, gap.roundToPx())

@Composable
internal fun OlderPullFooter(
    controller: OlderPullController,
    more: Boolean,
    paging: Boolean,
    joined: Boolean,
    gap: Dp,
    modifier: Modifier = Modifier
) {
    val armed by remember(controller) { derivedStateOf { controller.raw >= controller.spec.threshold } }
    val status = olderFooterStatus(more, paging, controller.phase, armed)
    val tint = colors.onSurfaceVariant
    val card = colors.card
    val shape = if (joined) InboxLast else InboxSingle
    // Reserve the current end gap *inside* this item. The card can extend down
    // into this gap without changing scroll range or painting above the row.
    Box(
        modifier = modifier.fillMaxWidth().drawBehind {
            val bounds = Size(size.width, size.height - gap.roundToPx() + footerStretchPx(controller, gap))
            drawOutline(shape.createOutline(bounds, layoutDirection, this), card)
        }.padding(bottom = gap).heightIn(min = 48.dp).padding(horizontal = 12.dp, vertical = 4.dp),
        contentAlignment = Alignment.Center
    ) {
        Row(
            modifier = Modifier.graphicsLayer { translationY = footerStretchPx(controller, gap) / 2f }
                .semantics(mergeDescendants = true) {
                    if (status == OlderFooter.Loading) {
                        contentDescription = status.label
                        progressBarRangeInfo = ProgressBarRangeInfo.Indeterminate
                    }
                    if (status == OlderFooter.Loading || status == OlderFooter.Failed || status == OlderFooter.Done) {
                        liveRegion = LiveRegionMode.Polite
                    }
                },
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (status == OlderFooter.Loading) {
                CouiLoadOlderIndicator(modifier = Modifier.size(18.dp), color = tint)
                Spacer(Modifier.width(8.dp))
            } else if (status == OlderFooter.Pull || status == OlderFooter.Release) {
                val rotation = animateFloatAsState(
                    targetValue = if (status == OlderFooter.Release) 180f else 0f,
                    animationSpec = spring(dampingRatio = 0.78f, stiffness = 420f),
                    label = "OlderPullArrow"
                )
                com.itos.coui.icon.Icon(
                    modifier = Modifier.size(18.dp).graphicsLayer { rotationZ = rotation.value },
                    imageVector = olderPullArrowIcon,
                    contentDescription = null,
                    tint = tint
                )
                Spacer(Modifier.width(8.dp))
            }
            T(status.label, 14, c = tint)
        }
    }
}
