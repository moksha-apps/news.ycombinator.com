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
import androidx.compose.ui.draw.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.focus.*
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.nestedscroll.*
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

// ---- Loading --------------------------------------------------------------

/** Placeholders belong in the app's first frame, and stay until its first content replaces them. */
internal var startingUp = true

/** Placeholders fade in after a moment, so a fast answer never flashes them, then breathe slowly. */
@Composable
fun Loading(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val shown = remember { Animatable(if (startingUp) 1f else 0f) }
    LaunchedEffect(Unit) { delay(120); shown.animateTo(1f, Motion.quick()) }
    val pulse = rememberInfiniteTransition(label = "loading")
        .animateFloat(1f, .5f, Motion.breathe(), label = "loading")
    Column(modifier.fillMaxWidth().clearAndSetSemantics { contentDescription = "Loading" }
        .graphicsLayer { alpha = shown.value * pulse.value }, content = content)
}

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
            Spacer(Modifier.fillMaxSize().clipToBounds().semantics { if (active) contentDescription = "Refreshing" }.drawBehind {
                drawRect(color, Offset(size.width * x.value, 0f), Size(size.width * .4f, size.height), alpha = shown.value)
            })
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

/** True for rows that only show where newer ones will be. It is asked when a finger lands, so a change draws nothing again. */
val LocalInert = staticCompositionLocalOf { { false } }

/**
 * What is on its way in or out, or only stands beside the page. While it is [inert] it takes no focus, no key and no
 * new touch, and one that began before does nothing when it lifts. A drag still moves the page around it, and a touch
 * that became one ([moving]) keeps its end. A screen reader is told apart, where the page is drawn.
 */
@Composable
internal fun Modifier.still(moving: () -> Boolean = { false }, inert: () -> Boolean): Modifier {
    val asked by rememberUpdatedState(inert)
    val dragged by rememberUpdatedState(moving)
    val focus = LocalFocusManager.current
    val holds = remember { booleanArrayOf(false) }
    LaunchedEffect(Unit) { snapshotFlow { asked() }.collect { if (it && holds[0]) focus.clearFocus() } }
    return onFocusChanged { holds[0] = it.hasFocus }.focusProperties { onEnter = { if (asked()) cancelFocusChange() } }.focusGroup()
        .onPreviewKeyEvent { asked() }.pointerInput(Unit) {
            awaitPointerEventScope {
                val begun = HashSet<PointerId>()
                while (true) awaitPointerEvent(PointerEventPass.Initial).changes.forEach {
                    if (it.changedToDown()) { if (asked()) it.consume() else begun.add(it.id) }
                    else if (!it.pressed && begun.remove(it.id) && asked() && !dragged()) it.consume()
                }
            }
        }
}

/** What is inside while [shown] says so. On its way out it is only a picture, for a finger, a key and a screen reader. */
@Composable
internal fun Leaving(shown: Boolean, content: @Composable () -> Unit) {
    val on by rememberUpdatedState(shown)
    Box(Modifier.still { !on }.then(if (shown) Modifier else Modifier.clearAndSetSemantics { }), propagateMinConstraints = true) {
        val inert = remember { { !on } }
        CompositionLocalProvider(LocalInert provides inert, content = content)
    }
}

/** One long press for a whole row, wherever the finger lands. A control inside the row does not also act when it lifts. */
@Composable
fun Modifier.held(label: String, action: () -> Unit): Modifier {
    val inert = LocalInert.current
    val haptic = LocalHapticFeedback.current
    val act by rememberUpdatedState(action)
    return semantics { onLongClick(label) { if (inert()) false else { act(); true } } }.pointerInput(inert) {
        awaitEachGesture {
            val down = awaitFirstDown(false, PointerEventPass.Initial)
            if (inert()) return@awaitEachGesture
            val ended = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                do {
                    val event = awaitPointerEvent(PointerEventPass.Final)
                } while (event.changes.size == 1 && event.changes[0].let {
                    it.pressed && !(it.previousPressed && it.isConsumed) && (it.position - down.position).getDistance() < viewConfiguration.touchSlop })
            }
            // The page may have moved on during the press.
            if (ended == null && !inert()) {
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
        val pace = VelocityTracker()
        fun settle(act: Boolean) {
            val side = if (distance > 0) toRight else toLeft
            if (act && !inert() && kotlin.math.abs(distance) >= threshold) side?.action?.invoke()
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
