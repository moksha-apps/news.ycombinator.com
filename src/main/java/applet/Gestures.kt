package applet

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.draw.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.focus.*
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.nestedscroll.*
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.node.CompositionLocalConsumerModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.PointerInputModifierNode
import androidx.compose.ui.node.currentValueOf
import androidx.compose.ui.node.requireLayoutCoordinates
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.*
import kotlin.reflect.KProperty
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

// ---- Loading --------------------------------------------------------------

/** Placeholders belong in the app's first frame, and stay until its first content replaces them. */
internal var startingUp = true

/**
 * Placeholders fade in after a moment, so a fast answer never flashes them, then breathe slowly. Until then they are not
 * even laid out, unless they have to keep their place from the start, [now].
 */
@Composable
fun Loading(modifier: Modifier = Modifier, now: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
    val shown = remember { Animatable(if (startingUp) 1f else 0f) }
    var there by remember { mutableStateOf(now || startingUp) }
    val pulse = remember { mutableFloatStateOf(1f) }
    LaunchedEffect(Unit) {
        delay(120)
        there = true
        shown.animateTo(1f, Motion.quick())
        // A slow breath needs few steps. Asking for every frame would keep the whole screen drawing.
        if (coroutineContext[MotionDurationScale]?.scaleFactor == 0f) return@LaunchedEffect
        var time = 0
        while (true) {
            delay(BREATH_STEP.toLong())
            time = (time + BREATH_STEP) % Motion.BREATH
            pulse.floatValue = .75f + .25f * kotlin.math.cos(time * 2 * Math.PI / Motion.BREATH).toFloat()
        }
    }
    Column(modifier.fillMaxWidth().clearAndSetSemantics { contentDescription = "Loading" }
        .graphicsLayer {
            alpha = shown.value * pulse.floatValue
            compositingStrategy = CompositingStrategy.ModulateAlpha
        }) { if (there) content() }
}
private const val BREATH_STEP = 40

/** A dimmed bar as tall as one line of text of [size], so content replaces it without moving anything. */
@Composable
fun Bone(width: Float, modifier: Modifier = Modifier, size: Int = 15) {
    val height = with(LocalDensity.current) { (size * 1.4f).sp.toDp() }
    Box(modifier.fillMaxWidth(width).height(height), contentAlignment = Alignment.CenterStart) {
        Spacer(Modifier.fillMaxWidth().height(height * .6f).background(fog, RoundedCornerShape(2.dp)))
    }
}

@Composable
fun BoneShape(width: Dp, height: Dp, modifier: Modifier = Modifier, shape: Shape = RoundedCornerShape(2.dp)) =
    Spacer(modifier.size(width, height).background(fog, shape))

/** A thin line for work that leaves the content in place. It always takes the same space. */
@Composable
fun Working(active: Boolean, modifier: Modifier = Modifier, rail: Boolean = true) {
    val shown = remember { Animatable(0f) }
    LaunchedEffect(active) {
        if (active) { delay(250); shown.animateTo(1f, Motion.quick()) } else shown.animateTo(0f, Motion.quickOut())
    }
    val color = accent
    val edge = if (rail) line else Color.Transparent
    Box(modifier.fillMaxWidth().height(2.dp).drawBehind { drawRect(edge, Offset(0f, size.height - 1f), Size(size.width, 1f)) }) {
        if (active || shown.value > 0f) {
            val x = rememberInfiniteTransition(label = "working")
                .animateFloat(-.4f, 1f, Motion.loop(), label = "working")
            Box(Modifier.fillMaxSize().clipToBounds().semantics { if (active) contentDescription = "Refreshing" }) {
                // Drawn once, then only moved.
                Spacer(Modifier.fillMaxSize().graphicsLayer {
                    translationX = size.width * x.value
                    alpha = shown.value
                }.drawBehind { drawRect(color, size = Size(size.width * .4f, size.height)) })
            }
        }
    }
}

/** Pull down past the threshold and let go to reload. The mark follows the finger, then turns until the reload ends. */
@Composable
fun Pull(refreshing: Boolean, modifier: Modifier = Modifier, reload: () -> Unit, content: @Composable () -> Unit) {
    val density = LocalDensity.current
    val threshold = with(density) { 84.dp.toPx() }
    val rest = with(density) { 56.dp.toPx() }
    val latest by rememberUpdatedState(reload)
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val place = remember { Animatable(0f) }
    var distance by remember { mutableFloatStateOf(0f) }
    var held by remember { mutableStateOf(false) }
    val connection = remember(threshold) {
        object : NestedScrollConnection {
            fun move(next: Float) {
                if (next >= threshold && distance < threshold) haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                distance = next
                scope.launch { place.snapTo((next * .6f).coerceAtMost(rest * 1.6f)) }
            }
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (source != NestedScrollSource.UserInput || available.y >= 0 || distance <= 0f) return Offset.Zero
                val used = maxOf(available.y, -distance)
                move(distance + used)
                return Offset(0f, used)
            }
            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (source != NestedScrollSource.UserInput || available.y <= 0) return Offset.Zero
                move(distance + available.y)
                return Offset(0f, available.y)
            }
            override suspend fun onPreFling(available: Velocity): Velocity {
                if (distance <= 0f) return Velocity.Zero
                val trigger = distance >= threshold
                distance = 0f
                if (trigger) { held = true; latest() } else scope.launch { place.animateTo(0f, Motion.settle()) }
                return available
            }
        }
    }
    LaunchedEffect(held, refreshing) {
        if (!held) return@LaunchedEffect
        place.animateTo(rest, Motion.settle())
        if (!refreshing) delay(450)
        if (!refreshing) {
            // Letting go of held restarts this effect, so the mark leaves in the outer scope.
            scope.launch { place.animateTo(0f, Motion.settle()) }
            held = false
        }
    }
    Box(modifier.nestedScroll(connection).clipToBounds()) {
        content()
        val showing by remember { derivedStateOf { place.value > 0f } }
        if (showing || held) {
            val turn = if (held) rememberInfiniteTransition(label = "pull")
                .animateFloat(0f, 360f, Motion.loop(), label = "pull") else null
            val mark = accent
            val edge = line
            Box(Modifier.align(Alignment.TopCenter).graphicsLayer {
                translationY = place.value - 40.dp.toPx()
                alpha = (place.value / rest).coerceIn(0f, 1f)
            }.size(36.dp).background(card, CircleShape).border(1.dp, edge, CircleShape).clearAndSetSemantics { }.drawBehind {
                val sweep = if (held) 250f else 300f * (distance / threshold).coerceIn(0f, 1f)
                val inset = 9.dp.toPx()
                drawArc(mark, (turn?.value ?: 0f) - 90f, sweep, false, Offset(inset, inset), Size(size.width - inset * 2, size.height - inset * 2),
                    style = Stroke(2.2.dp.toPx(), cap = StrokeCap.Round))
            })
        }
    }
}

/**
 * Whether a part of the page is only a picture right now. It is asked when a finger lands and again when it lifts, so a
 * change draws nothing again. [turns] counts how often it became one, for a press that outlasts a short change.
 */
class Inert(private val now: () -> Boolean) {
    var turns = 0
        internal set
    operator fun invoke() = now()
}
val LocalInert = staticCompositionLocalOf { Inert { false } }

/**
 * What is on its way in or out, or only stands beside the page. While it is [inert] it takes no focus, no key and no
 * new touch. A touch that began before does nothing when it lifts, even if the page came back in the meantime. Only a
 * finger that really dragged something keeps its end, so the page it turned can settle.
 */
@Composable
private fun Modifier.still(inert: Inert): Modifier {
    val focus = LocalFocusManager.current
    val holds = remember { booleanArrayOf(false) }
    // The fingers that landed while it was in front, and whether it has been anything else since.
    val fingers = remember(inert) { HashMap<PointerId, Boolean>() }
    LaunchedEffect(inert) {
        snapshotFlow { inert() }.collect {
            if (!it) return@collect
            inert.turns++
            for (finger in fingers.keys) fingers[finger] = true
            if (holds[0]) focus.clearFocus()
        }
    }
    return onFocusChanged { holds[0] = it.hasFocus }.focusProperties { onEnter = { if (inert()) cancelFocusChange() } }.focusGroup()
        .onPreviewKeyEvent { inert() }.pointerInput(inert) {
            awaitPointerEventScope {
                val dragging = HashSet<PointerId>()
                while (true) {
                    awaitPointerEvent(PointerEventPass.Initial).changes.forEach {
                        if (it.changedToDown()) { if (inert()) it.consume() else fingers[it.id] = false }
                        else if (it.pressed) { if (inert() && it.id in fingers) fingers[it.id] = true }
                        else {
                            val lost = fingers.remove(it.id)
                            if (!dragging.remove(it.id) && lost != null && (lost || inert())) it.consume()
                        }
                    }
                    // Whoever took the movement has the finger, and a press under it is over.
                    awaitPointerEvent(PointerEventPass.Final).changes.forEach {
                        if (it.pressed && it.previousPressed && it.isConsumed && it.positionChangedIgnoreConsumed()) dragging.add(it.id)
                    }
                }
            }
        }
}

/** What is inside, which is only a picture for a finger, a key and a screen reader while [inert] says so. */
@Composable
internal fun Resting(inert: () -> Boolean, content: @Composable () -> Unit) {
    val around = LocalInert.current
    val asked by rememberUpdatedState(inert)
    val here = remember(around) { Inert { around() || asked() } }
    val off by remember(here) { derivedStateOf { here() } }
    Box(Modifier.still(here).then(if (off) Modifier.clearAndSetSemantics { } else Modifier), propagateMinConstraints = true) {
        CompositionLocalProvider(LocalInert provides here, content = content)
    }
}

/** What is inside while [shown] says so. On its way out it is only a picture. */
@Composable
internal fun Leaving(shown: Boolean, content: @Composable () -> Unit) = Resting({ !shown }, content)

/** Who has the finger that landed last. A press reaches the row before the control inside it, so the innermost one is left here. */
private var holder: Any? = null

/**
 * One long press for a whole row, wherever the finger lands. A control inside the row does not also act when it lifts,
 * and one with a long press of its own has the finger to itself.
 */
@Composable
fun Modifier.held(label: String, action: () -> Unit): Modifier {
    val inert = LocalInert.current
    val haptic = LocalHapticFeedback.current
    val act by rememberUpdatedState(action)
    return semantics { onLongClick(label) { if (inert()) false else { act(); true } } }.pointerInput(inert) {
        awaitEachGesture {
            val down = awaitFirstDown(false, PointerEventPass.Initial)
            // A finger that landed on a picture, or stopped a moving list, holds nothing.
            if (down.isConsumed || inert()) return@awaitEachGesture
            val turn = inert.turns
            val me = Any()
            holder = me
            val ended = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                do {
                    val event = awaitPointerEvent(PointerEventPass.Final)
                } while (event.changes.size == 1 && event.changes[0].let {
                    it.pressed && !(it.previousPressed && it.isConsumed) && (it.position - down.position).getDistance() < viewConfiguration.touchSlop })
            }
            // The page may have moved on during the press.
            if (ended == null && holder === me && !inert() && inert.turns == turn) {
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                act()
                do {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    event.changes.forEach { it.consume() }
                } while (event.changes.any { it.pressed })
            }
        }
    }
}

private var downs = 0

/** A finger came down somewhere in the applet. The page and whatever is open over it have windows of their own. */
internal fun landed() { downs++ }

/** A finger's press of a control: where that control was on the screen, and when the finger went up. */
internal class Tap(private val bounds: Rect, private val up: Long) {
    private val seen = downs
    /**
     * Another finger at [place] on the screen at [time] is the second half of a double tap on the same control. That can
     * only be the first one to come down since, wherever the others landed.
     */
    fun again(place: Offset, time: Long, limit: Long) = seen == downs && time - up in 0..limit && bounds.contains(place)
}
private var pressing: Tap? = null

/**
 * The press that is running its click right now. Whatever that click opens later has to take it along. There is none
 * for a long press, a key, a screen reader or an answer that arrives by itself.
 */
internal fun pressed() = pressing

/** What a sheet or a question shows, with the press that asked for it. That press goes with whatever is opened next. */
@Stable
internal class Opened<T>(first: T) {
    private var shown by mutableStateOf(first)
    var tap: Tap? = null
        private set
    operator fun getValue(at: Any?, property: KProperty<*>) = shown
    operator fun setValue(at: Any?, property: KProperty<*>, next: T) = open(next)
    /** [by] is the press that asked for it when the answer took a while. */
    fun open(next: T, by: Tap? = pressed()) { shown = next; tap = by }
}

/**
 * Goes before the click of a control that can open a sheet or a question, so that a double tap on it does not close or
 * press what the first tap opened. On a sheet it also gives up a press when the control has moved to another place
 * among the rows.
 */
internal fun Modifier.opener() = this then Opener
private data object Opener : ModifierNodeElement<OpenerNode>() {
    override fun create() = OpenerNode()
    override fun update(node: OpenerNode) {}
}
private class OpenerNode : Modifier.Node(), PointerInputModifierNode, CompositionLocalConsumerModifierNode {
    private var from: Offset? = null
    private var moved = false
    private fun place() = requireLayoutCoordinates().let { own ->
        currentValueOf(LocalFill)?.rows?.takeIf { it.isAttached }?.localPositionOf(own, own.size.center.toOffset())
    }
    private var lifts = false
    private var around: Tap? = null
    override fun onPointerEvent(pointerEvent: PointerEvent, pass: PointerEventPass, bounds: IntSize) {
        if (pass == PointerEventPass.Initial) {
            val now = place()
            if (pointerEvent.changes.all { it.changedToDownIgnoreConsumed() }) { from = now; moved = false }
            else if (from?.let { now == null || (it - now).getDistance() > 1f } == true) moved = true
            if (moved) pointerEvent.changes.forEach { it.consume() }
        }
        val change = pointerEvent.changes.singleOrNull()
        // The click is inside and runs between these two, before what is around it hears of the lift.
        if (pass == PointerEventPass.Initial && change?.changedToUp() == true) {
            val place = requireLayoutCoordinates()
            around = pressing
            lifts = true
            pressing = Tap(Rect(place.localToScreen(Offset.Zero), place.size.toSize()), change.uptimeMillis)
        } else if (pass == PointerEventPass.Main) finish(around)
    }
    private fun finish(next: Tap?) {
        if (lifts) pressing = next
        lifts = false
        around = null
    }
    override fun onCancelPointerInput() = finish(null)
    override fun onDetach() = finish(null)
}

/** A sideways action on a row. The row follows the finger and the icon behind it lights up when letting go will act. */
class Swipe(val symbol: String, val action: () -> Unit)

@Composable
fun Swipeable(modifier: Modifier = Modifier, right: Swipe? = null, left: Swipe? = null, content: @Composable () -> Unit) {
    if (left == null && right == null) {
        content()
        return
    }
    val inert = LocalInert.current
    val threshold = with(LocalDensity.current) { 72.dp.toPx() }
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val place = remember { Animatable(0f) }
    val toRight by rememberUpdatedState(right)
    val toLeft by rememberUpdatedState(left)
    val armed by remember { derivedStateOf { kotlin.math.abs(place.value) >= threshold } }
    Box(modifier.pointerInput(threshold, inert) {
        var distance = 0f
        var turn = 0
        val pace = VelocityTracker()
        fun settle(act: Boolean) {
            val side = if (distance > 0) toRight else toLeft
            if (act && !inert() && inert.turns == turn && kotlin.math.abs(distance) >= threshold) side?.action?.invoke()
            distance = 0f
            scope.launch { place.animateTo(0f, Motion.settle(), pace.calculateVelocity().x) }
        }
        fun drag(change: PointerInputChange, delta: Float) {
            // The row lost its place in front. It goes back and does nothing.
            if (inert()) { distance = 0f; return }
            change.consume()
            pace.addPosition(change.uptimeMillis, change.position)
            val before = kotlin.math.abs(distance)
            distance = (distance + delta).coerceIn(if (toLeft == null) 0f else -threshold * 1.5f, if (toRight == null) 0f else threshold * 1.5f)
            if (before < threshold && kotlin.math.abs(distance) >= threshold) haptic.performHapticFeedback(HapticFeedbackType.LongPress)
            scope.launch { place.snapTo(distance) }
        }
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            // On a list that is only passing by, the drag belongs to the page.
            if (inert()) return@awaitEachGesture
            turn = inert.turns
            var over = 0f
            val start = awaitHorizontalTouchSlopOrCancellation(down.id) { change, slop -> change.consume(); over = slop } ?: return@awaitEachGesture
            distance = 0f
            pace.resetTracking()
            drag(start, over)
            settle(horizontalDrag(start.id) { drag(it, it.positionChange().x) })
        }
    }) {
        val moving by remember { derivedStateOf { place.value != 0f } }
        if (moving) {
            val fill by animateColorAsState(if (armed) accent else surface, Motion.quick())
            val tint by animateColorAsState(if (armed) onAccent else muted, Motion.quick())
            val side = if (place.value > 0) right else left
            Box(Modifier.matchParentSize().background(fill).padding(horizontal = 26.dp),
                contentAlignment = if (place.value > 0) AbsoluteAlignment.CenterLeft else AbsoluteAlignment.CenterRight) {
                side?.let { Symbol(it.symbol, tint, 22) }
            }
        }
        Box(Modifier.graphicsLayer { translationX = place.value }) { content() }
    }
}
