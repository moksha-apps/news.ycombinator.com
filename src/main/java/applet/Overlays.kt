package applet

import android.animation.ValueAnimator
import android.os.Build
import android.view.accessibility.AccessibilityManager
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.nestedscroll.*
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToDown
import androidx.compose.ui.input.pointer.changedToDownIgnoreConsumed
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

// What floats over a page: a passing message, a sheet of choices, and a question.

/** Says what just happened, with one step such as Undo, and leaves by itself. */
@Composable
fun <T : Any> Passing(value: T?, text: String, close: () -> Unit, offer: String, modifier: Modifier = Modifier, act: (T) -> Unit) {
    val proof = LocalProof.current
    var words by remember(proof) { mutableStateOf(text to offer) }
    if (value != null) words = text to offer
    val context = LocalContext.current
    val leave by rememberUpdatedState(close)
    LaunchedEffect(value) {
        if (value == null) return@LaunchedEffect
        // A step to take needs longer than words to read.
        val time = if (offer.isEmpty()) 5000 else 8000
        val manager = context.getSystemService(AccessibilityManager::class.java)
        delay(if (Build.VERSION.SDK_INT >= 29) manager.getRecommendedTimeoutMillis(time,
            AccessibilityManager.FLAG_CONTENT_TEXT or AccessibilityManager.FLAG_CONTENT_CONTROLS).toLong() else time.toLong())
        leave()
    }
    key(proof) { AnimatedVisibility(value != null, modifier, slideInVertically(Motion.quick()) { it / 2 } + fadeIn(Motion.quick()),
        slideOutVertically(Motion.quickOut()) { it / 2 } + fadeOut(Motion.quickOut())) {
        val colors = palettes.current
        Row(Modifier.padding(horizontal = 12.dp).widthIn(max = 560.dp).fillMaxWidth().heightIn(min = 48.dp).clip(Corner).background(colors.message)
            .semantics { liveRegion = LiveRegionMode.Polite }.padding(start = 16.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Label(words.first, 14.5f, Modifier.weight(1f).padding(top = 12.dp, bottom = 12.dp, end = 10.dp), colors.onMessage)
            if (words.second.isNotEmpty()) Box(Modifier.heightIn(min = 44.dp).clip(Corner)
                .opener().clickable(enabled = value != null, role = Role.Button) { value?.let(act) }.padding(horizontal = 10.dp), Alignment.Center) {
                Label(words.second, 14.5f, color = colors.messageAction, weight = FontWeight.Bold)
            }
        }
    } }
}

/**
 * The window under a sheet or a question. It keeps the last value on screen until [open] has run back to zero, unless
 * the account is no longer verified. Then it is gone at once. What it holds takes no answer before it is [ready]. The
 * shade and Back close it at any time. Only the second half of a double tap does nothing, and [by] says which press
 * opened it. [content] puts the modifier it is given on whatever can be pressed.
 */
@Composable
private fun <T : Any> Over(value: T?, open: Animatable<Float, AnimationVector1D>, enter: AnimationSpec<Float>, close: () -> Unit, by: () -> Tap?,
                           speed: () -> Float = { 0f }, shifts: () -> Int = { 0 }, ready: () -> Boolean, content: @Composable BoxScope.(T, Modifier) -> Unit) {
    var last by remember(LocalProof.current) { mutableStateOf(value) }
    LaunchedEffect(value) {
        if (value != null) {
            last = value
            // One that is up already stays there, and takes no time to say so.
            if (open.value != 1f || open.isRunning) open.animateTo(1f, enter)
        } else if (last != null) {
            val fling = speed()
            if (fling < 0f) open.animateTo(0f, Motion.settle(), fling) else open.animateTo(0f, Motion.sheetOut())
            last = null
        } else open.snapTo(0f)
    }
    val shown = value ?: last ?: return
    // A sheet on its way out is closed already. Whatever closes it a second time could close what comes next.
    val dismiss by rememberUpdatedState(if (value == null) ({}) else close)
    Dialog({ dismiss() }, DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        val window = (LocalView.current.parent as? DialogWindowProvider)?.window
        SideEffect {
            window?.setDimAmount(0f)
            window?.setWindowAnimations(0)
        }
        val leaving by rememberUpdatedState(value == null)
        val opener by rememberUpdatedState(by)
        val early by remember { derivedStateOf { !ready() } }
        val here = remember { arrayOfNulls<LayoutCoordinates>(1) }
        // While it closes, a second tap, a key or a screen reader must not repeat the choice.
        Box(Modifier.fillMaxSize().onPreviewKeyEvent { (leaving || early) && it.key != Key.Back && it.key != Key.Escape }.onPlaced { here[0] = it }.pointerInput(Unit) {
            awaitPointerEventScope {
                var second = false
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    if (event.changes.all { it.changedToDownIgnoreConsumed() }) {
                        val opened = opener()
                        second = opened != null && event.changes.all { change ->
                            here[0]?.takeIf { it.isAttached }?.let { opened.again(it.localToScreen(change.position), change.uptimeMillis, viewConfiguration.doubleTapTimeoutMillis) } == true
                        }
                    }
                    if (event.changes.any { it.changedToDownIgnoreConsumed() }) landed()
                    if (leaving || second) event.changes.forEach { it.consume() }
                }
            }
        }.then(if (value == null) Modifier.clearAndSetSemantics { } else Modifier)) {
            Spacer(Modifier.fillMaxSize().drawBehind { drawRect(scrim, alpha = open.value.coerceIn(0f, 1f)) }
                .pointerInput(Unit) { detectTapGestures { dismiss() } }.clearAndSetSemantics { })
            content(shown, Modifier.answersWhen(shifts) { !early }.then(if (early) Modifier.clearAndSetSemantics { } else Modifier))
        }
    }
}
private val scrim = Color(0x7a22100c)

/**
 * A touch that lands before it is [ready] does nothing here, also when it is lifted after that. Neither does one under
 * which something moved, which [shifts] counts.
 */
private fun Modifier.answersWhen(shifts: () -> Int, ready: () -> Boolean) = pointerInput(Unit) {
    awaitPointerEventScope {
        var dead = false
        var place = 0
        while (true) {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            if (event.changes.all { it.changedToDownIgnoreConsumed() }) { dead = false; place = shifts() }
            if (!ready() || place != shifts()) dead = true
            if (dead) event.changes.forEach { it.consume() }
        }
    }
}

/**
 * Nothing in here can be pressed while something still moves, not by a finger, a key or a screen reader. A finger can
 * take hold of the sheet and drag it, and Back and Escape still close it.
 */
@Composable
private fun Modifier.pressedAt(rest: () -> Boolean): Modifier {
    val moving by remember { derivedStateOf { !rest() } }
    return onPreviewKeyEvent { !rest() && it.key != Key.Back && it.key != Key.Escape }.pointerInput(Unit) {
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                if (!rest()) event.changes.forEach { if (it.changedToDown()) it.consume() }
            }
        }
    }.then(if (moving) Modifier.clearAndSetSemantics { } else Modifier)
}

/**
 * How many rows of a sheet have their words by now. Those of a whole menu take several frames to set, and the sheet
 * already slides in, so each row first holds its place empty.
 */
internal class Fill(/** A row came, went or changed its words. */ val moved: () -> Unit) {
    var open by mutableIntStateOf(0)
    /** Where the rows are laid out, whatever the sheet around them does. */
    var rows: LayoutCoordinates? = null
    private var asked = 0
    fun turn() = asked++
}
internal val LocalFill = staticCompositionLocalOf<Fill?> { null }
/** Whether what is around has come to rest. A field that takes the keyboard by itself waits for that. */
internal val LocalSteady = staticCompositionLocalOf { { true } }
/** Part of a sheet that says [what]. Should it say something else or go, a finger that is down on the sheet presses nothing. */
@Composable
internal fun Lasting(what: Any?) {
    val fill = LocalFill.current ?: return
    DisposableEffect(what) { fill.moved(); onDispose { fill.moved() } }
}
/** More rows than a sheet shows without scrolling. */
private const val SHEET_ROWS = 16

/**
 * A bottom sheet for menus and choices. It follows the finger, also when its own list is already at the top. [by] says
 * which press opened it, if one did.
 */
@Composable
internal fun <T : Any> Sheet(value: T?, close: () -> Unit, by: () -> Tap?,
                             header: (@Composable (T) -> Unit)? = null, footer: (@Composable (T) -> Unit)? = null,
                             content: @Composable ColumnScope.(T) -> Unit) {
    val open = remember { Animatable(0f) }
    var speed by remember { mutableFloatStateOf(0f) }
    val current by rememberUpdatedState(value)
    val waits = rememberCoroutineScope()
    // It was told to close. The owner may keep it, for example while work is running.
    var closing by remember { mutableStateOf(false) }
    val dismiss by rememberUpdatedState {
        closing = true
        close()
        waits.launch { repeat(3) { withFrameNanos { } }; closing = false }
        Unit
    }
    // The rows take their final places while the sheet comes in. Until then a finger could meet another one than it saw.
    var steady by remember { mutableStateOf(false) }
    // A drag and the way back from it move all rows, which keep their places on the sheet.
    val rest = remember { { open.value == 1f && !open.isRunning } }
    // Counts how often the rows may have changed places. Only a touch asks, so nothing is drawn again for it.
    val shifts = remember { intArrayOf(0) }
    Over(value, open, Motion.sheet(), { dismiss() }, by, { speed.also { speed = 0f } }, { shifts[0] }, { steady }) { shown, panel ->
        val scope = rememberCoroutineScope()
        var height by remember { mutableIntStateOf(0) }
        val drag = remember {
            object : NestedScrollConnection {
                /** A finger is on the sheet. */
                var touched = false
                /** The last touch was taken away and not lifted. */
                var taken = false
                fun move(delta: Float) {
                    if (height > 0 && current != null) scope.launch { open.snapTo((open.value - delta / height).coerceIn(0f, 1f)) }
                }
                /** [velocity] is in pixels a second, down the screen. */
                fun drop(velocity: Float) {
                    if (current == null) return
                    val rate = if (height > 0) -velocity / height else 0f
                    if (velocity > 900f || open.value < .6f && velocity > -300f) {
                        speed = rate.coerceAtMost(-.01f)
                        dismiss()
                        // The owner may keep the sheet, for example while work is running.
                        scope.launch { withFrameNanos { }; withFrameNanos { }; if (current != null) open.animateTo(1f, Motion.settle()) }
                    } else scope.launch { open.animateTo(1f, Motion.settle(), rate) }
                }
                /** Something else took the touch, so nobody let go of the sheet. */
                fun cancel() { if (current != null) scope.launch { open.animateTo(1f, Motion.settle()) } }
                override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                    if (source != NestedScrollSource.UserInput || available.y >= 0 || open.value >= 1f || height == 0) return Offset.Zero
                    val used = maxOf(available.y, -(1f - open.value) * height)
                    move(used)
                    return Offset(0f, used)
                }
                override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                    if (source != NestedScrollSource.UserInput || available.y <= 0) return Offset.Zero
                    move(available.y)
                    return Offset(0f, available.y)
                }
                override suspend fun onPreFling(available: Velocity): Velocity {
                    if (open.value >= 1f) return Velocity.Zero
                    if (touched || taken) cancel() else drop(available.y)
                    return available
                }
            }
        }
        val shape = RoundedCornerShape(topStart = 8.dp, topEnd = 8.dp)
        Column(Modifier.align(Alignment.BottomCenter).statusBarsPadding().padding(top = 24.dp).widthIn(max = 560.dp).fillMaxWidth()
            .onSizeChanged { if (height != it.height) shifts[0]++; height = it.height }
            .graphicsLayer { translationY = (1f - open.value) * size.height }
            // A lighter top edge keeps the sheet visible on a dark page.
            .clip(shape).background(edge).padding(top = 1.dp).clip(shape).background(card)
            .then(panel).pointerInput(Unit) { detectTapGestures { } }
            .pointerInput(Unit) {
                // A list inside the sheet reports a fling of zero both when the finger lifts and when it loses the touch.
                awaitEachGesture {
                    // One that came too early never held the sheet. Its end must not disturb the way in.
                    if (awaitFirstDown(false, PointerEventPass.Initial).isConsumed) return@awaitEachGesture
                    drag.touched = true
                    drag.taken = false
                    var lifted = false
                    try {
                        do {
                            // A touch that the system ends arrives here as used up already.
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            lifted = event.changes.all { it.changedToUp() }
                        } while (event.changes.any { it.pressed })
                    } finally {
                        drag.touched = false
                        if (!lifted) { drag.taken = true; drag.cancel() }
                    }
                }
            }
            .pointerInput(Unit) {
                val pace = VelocityTracker()
                var distance = 0f
                detectVerticalDragGestures(onDragStart = { distance = 0f; pace.resetTracking() },
                    onDragEnd = { drag.drop(pace.calculateVelocity().y) }, onDragCancel = { drag.cancel() }) { change, delta ->
                    change.consume()
                    distance += delta
                    // The sheet moves under the finger, so the way travelled counts and not the place on the sheet.
                    pace.addPosition(change.uptimeMillis, Offset(0f, distance))
                    drag.move(delta)
                }
            }
            .nestedScroll(drag).navigationBarsPadding().imePadding().semantics { paneTitle = "Options" }) {
            Box(Modifier.align(Alignment.CenterHorizontally).padding(top = 9.dp, bottom = 5.dp).size(36.dp, 4.dp)
                .background(if (palettes.current.dark) edge else Color(0xffcdbfb3), RoundedCornerShape(2.dp)))
            // The first frame has the window, the shade and the edge of the sheet. The words come in the ones after it.
            // Where nothing on the phone moves, all of it is there at once.
            val moves = remember { ValueAnimator.areAnimatorsEnabled() }
            val fill = remember { Fill { shifts[0]++ }.also { if (!moves) it.open = Int.MAX_VALUE } }
            var begun by remember { mutableStateOf(!moves) }
            DisposableEffect(Unit) { onDispose { steady = false } }
            // What takes the place of something else in a sheet that is up already has to be laid out first too.
            DisposableEffect(shown) { shifts[0]++; steady = false; closing = false; onDispose { } }
            LaunchedEffect(shown) {
                snapshotFlow { fill.open == Int.MAX_VALUE && rest() }.first { it }
                // The last rows are measured before they can be pressed.
                withFrameNanos { }
                steady = true
            }
            if (moves) LaunchedEffect(fill) {
                withFrameNanos { }
                begun = true
                while (fill.open < SHEET_ROWS) { withFrameNanos { }; fill.open += 2 }
                fill.open = Int.MAX_VALUE
            }
            if (begun) CompositionLocalProvider(LocalFill provides fill, LocalSteady provides remember { { steady && !closing && current != null && rest() } }) {
                header?.invoke(shown)
                Column(Modifier.weight(1f, false).pressedAt(rest).verticalScroll(rememberScrollState()).onPlaced { fill.rows = it }.onSizeChanged { shifts[0]++ }.padding(bottom = 18.dp)) { content(shown) }
                footer?.invoke(shown)
            }
        }
    }
}

@Composable
fun SheetTitle(title: String, detail: String = "") {
    Column(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(start = Gutter, end = Gutter, top = 5.dp, bottom = 12.dp)) {
            Label(title, 17f, Modifier.semantics { heading() }, weight = FontWeight.Bold, height = 1.3f)
            if (detail.isNotEmpty()) Label(detail, 13f, Modifier.padding(top = 2.dp), muted)
        }
        Divider()
    }
}

/**
 * A question that needs an answer before anything else. [other] is a second way out. It is marked as a loss when it
 * [loses] something. An empty [no] leaves only those two. One that belongs to an [owner] closes when that account is
 * no longer verified.
 */
class Question(val title: String, val text: String, val yes: String, val no: String = "Cancel", val harmful: Boolean = false,
               val other: String = "", val loses: Boolean = false, val owner: String = "",
               val otherwise: () -> Unit = {}, val act: () -> Unit)

@Composable
internal fun Asking(value: Question?, by: () -> Tap?, close: () -> Unit) {
    val open = remember { Animatable(0f) }
    Over(value, open, Motion.quick(), close, by, ready = { open.value >= .5f }) { question, panel ->
        Column(Modifier.align(Alignment.Center).systemBarsPadding().padding(24.dp).widthIn(max = 420.dp).fillMaxWidth()
            .graphicsLayer {
                alpha = open.value
                scaleX = .95f + .05f * open.value
                scaleY = scaleX
            }.clip(RoundedCornerShape(4.dp)).background(card).border(1.dp, edge, RoundedCornerShape(4.dp))
            .then(panel).pointerInput(Unit) { detectTapGestures { } }.verticalScroll(rememberScrollState())
            .padding(start = 20.dp, end = 20.dp, top = 22.dp, bottom = 18.dp).semantics { paneTitle = question.title }) {
            Label(question.title, 19f, Modifier.semantics { heading() }, weight = FontWeight.Bold, height = 1.3f)
            if (question.text.isNotEmpty()) Label(question.text, 14.5f, Modifier.padding(top = 8.dp), height = 1.45f)
            FlowRow(Modifier.align(Alignment.End).padding(top = 20.dp), horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End),
                verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (question.no.isNotEmpty()) Action(question.no, tone = Tone.PLAIN, small = true, action = close)
                if (question.other.isNotEmpty()) Action(question.other, tone = if (question.loses) Tone.DANGER else Tone.SOFT, small = true) { close(); question.otherwise() }
                Action(question.yes, tone = if (question.harmful) Tone.DANGER else Tone.MAIN, small = true) { close(); question.act() }
            }
        }
    }
}
