package applet

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.*
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.WindowInfo
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import kotlin.math.floor
import kotlinx.coroutines.flow.first

// The applet's shared controls. Screens arrange these. They do not draw their own buttons, rows or bars.
// Sheets and messages are in Overlays.kt. Placeholders and gestures are in Gestures.kt.

// ---- Text -----------------------------------------------------------------

@Composable
fun Label(text: String, modifier: Modifier = Modifier, size: Int = 15, color: Color = ink,
          weight: FontWeight = FontWeight.Normal, lines: Int = Int.MAX_VALUE, align: TextAlign = TextAlign.Unspecified,
          mono: Boolean = false) = Label(text, size.toFloat(), modifier, color, weight, lines, align, mono)

@Composable
fun Label(text: String, size: Float, modifier: Modifier = Modifier, color: Color = ink,
          weight: FontWeight = FontWeight.Normal, lines: Int = Int.MAX_VALUE, align: TextAlign = TextAlign.Unspecified,
          mono: Boolean = false, height: Float = 1.4f) {
    BasicText(text, modifier, maxLines = lines, overflow = TextOverflow.Ellipsis, style = TextStyle(color = color,
        fontSize = size.sp, lineHeight = (size * height).sp, fontWeight = weight, textAlign = align,
        letterSpacing = if (size >= 18) (-.015).em else TextUnit.Unspecified, fontFamily = if (mono) Mono else Rounded))
}

/** The small capitals above a group of rows. */
@Composable
fun Eyebrow(text: String, modifier: Modifier = Modifier, color: Color = palettes.current.eyebrow) =
    BasicText(text.uppercase(), modifier, style = TextStyle(color = color, fontSize = 11.sp, lineHeight = 15.sp,
        letterSpacing = .08.em, fontFamily = Mono))

private class Counted(var first: Pair<Int, String>, var sure: Boolean, var moved: Boolean = false)

/** A number that rolls up when it grows and down when it shrinks. */
@Composable
fun Rolling(value: Int, text: String, size: Float, color: Color, weight: FontWeight = FontWeight.Medium, sure: Boolean = true) {
    val target = value to text
    val count = remember { Counted(target, sure) }
    // It starts anew where its proof goes or comes back, so no digit of the other count rolls past. The same text stays
    // in place for that: new ones in every row would slow each later movement of the list.
    if (count.sure != sure) { count.first = target; count.moved = false; count.sure = sure }
    else if (target != count.first) count.moved = true
    // Every row has a count and hardly any of them changes, so nothing is set up to move until one does.
    if (!count.moved) return Label(text, size, color = color, weight = weight, lines = 1)
    val state = remember { MutableTransitionState(count.first) }
    state.targetState = target
    rememberTransition(state, "count").AnimatedContent(transitionSpec = {
        val way = if (targetState.first >= initialState.first) 1 else -1
        (slideInVertically(Motion.quick()) { it * way / 2 } + fadeIn(Motion.quick())) togetherWith
            (slideOutVertically(Motion.quickOut()) { -it * way / 2 } + fadeOut(Motion.quickOut())) using SizeTransform(false)
    }) { (_, words) -> Label(words, size, color = color, weight = weight, lines = 1) }
}

// ---- What is about the person ---------------------------------------------

/**
 * True while a page is written down for the back gesture. That picture outlives the proof of who is reading, so it shows
 * what anyone may see. It is set and unset within one call and only read while drawing, so nothing is composed again.
 */
internal var picturing = false

/** Something about the person that no kept picture shows. */
internal fun Modifier.unpictured() = drawWithContent { if (!picturing) drawContent() }

/** While it is [own], a kept picture shows [plain] in the place of [content], which gives it its size. */
@Composable
internal fun Personal(own: Boolean, modifier: Modifier = Modifier, plain: @Composable () -> Unit, content: @Composable () -> Unit) {
    // Once made it stays, as it holds nothing about the person. Made again for many rows, it would slow the list as a new count would.
    val made = remember { booleanArrayOf(false) }
    if (own) made[0] = true
    Box(modifier, propagateMinConstraints = true) {
        // It lies beneath, so no finger and no screen reader finds it.
        if (made[0]) Box(Modifier.matchParentSize().clearAndSetSemantics {}.focusProperties { canFocus = false }
            .drawWithContent { if (own && picturing) drawContent() }, propagateMinConstraints = true) { plain() }
        Box(Modifier.drawWithContent { if (!own || !picturing) drawContent() }, propagateMinConstraints = true) { content() }
    }
}

/** A mark fades when someone sets it. Where its proof goes, or comes back, it is there or gone at once. */
private class Certain(var before: Boolean)
@Composable
private fun atOnce(sure: Boolean): Boolean {
    val last = remember { Certain(sure) }
    val now = !sure || !last.before
    SideEffect { last.before = sure }
    return now
}

/** The colour of something that says what the person did. */
@Composable
internal fun shade(color: Color, sure: Boolean): Color {
    val moving by animateColorAsState(color, if (atOnce(sure)) snap() else Motion.quick(), label = "shade")
    return if (sure) moving else color
}

// ---- Buttons --------------------------------------------------------------

enum class Tone { MAIN, SOFT, PLAIN, DANGER }

/** One button for every action with words. MAIN is the one next step on a screen. */
@Composable
fun Action(text: String, modifier: Modifier = Modifier, tone: Tone = Tone.SOFT, symbol: String? = null,
           enabled: Boolean = true, description: String = text, small: Boolean = false, sure: Boolean = true, action: () -> Unit) {
    val fill = shade(when {
        !enabled && tone != Tone.PLAIN -> fog
        tone == Tone.MAIN -> accent
        else -> Color.Transparent
    }, sure)
    val tint = when {
        !enabled -> muted
        tone == Tone.MAIN -> onAccent
        tone == Tone.PLAIN -> accent
        tone == Tone.DANGER -> danger
        else -> ink
    }
    val border = when {
        !enabled || tone == Tone.PLAIN || tone == Tone.MAIN -> Color.Transparent
        tone == Tone.DANGER -> danger
        else -> ink.copy(alpha = .55f)
    }
    Lasting(text)
    Row(modifier.defaultMinSize(minWidth = 48.dp, minHeight = if (small) 44.dp else 46.dp).clip(Corner).background(fill)
        .border(1.dp, border, Corner)
        .opener().clickable(enabled = enabled, role = Role.Button, onClick = action)
        .semantics { if (description != text) contentDescription = description }
        .padding(horizontal = if (tone == Tone.PLAIN) 10.dp else if (small || LocalDensity.current.fontScale > 1.5f) 14.dp else 20.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically) {
        if (symbol != null) Symbol(symbol, if (sure) tint else tint.copy(alpha = UNSURE), 18)
        Label(text, if (small) 14f else 15f, color = tint, weight = FontWeight.Bold, align = TextAlign.Center)
    }
}

@Composable
fun IconAction(symbol: String, description: String = symbol, color: Color = ink, filled: Boolean = false,
               enabled: Boolean = true, action: () -> Unit) {
    Box(Modifier.size(44.dp).opener().clickable(null, RoundPress, enabled, role = Role.Button, onClick = action)
        .semantics { contentDescription = description }, contentAlignment = Alignment.Center) {
        Symbol(symbol, if (enabled) color else color.copy(alpha = .4f), 22, filled)
    }
}

/** How faint the icon of a mark is while nothing proves whether it is on. */
private const val UNSURE = .4f

/** An icon with a word or a count under a story or comment. It turns solid when it is on. */
@Composable
fun Mark(symbol: String, text: String, description: String, modifier: Modifier = Modifier, on: Boolean = false,
         tint: Color = accent, count: Int? = null, size: Int = 19, enabled: Boolean = true, sure: Boolean = true, action: () -> Unit) {
    val first = remember { on }
    val moved = remember { booleanArrayOf(false) }
    if (on != first) moved[0] = true
    val rest = if (on) tint else muted
    // Every row has three of these and hardly any of them changes, so nothing is set up to move until one does.
    var color = rest
    var lift: Animatable<Float, *>? = null
    val calm = atOnce(sure)
    if (moved[0]) {
        val before = if (first) tint else muted
        val shade = remember { Animatable(before) }
        val size = remember { Animatable(1f) }
        LaunchedEffect(rest) { if (calm) shade.snapTo(rest) else shade.animateTo(rest, Motion.quick()) }
        LaunchedEffect(on) { if (on && !calm) { size.snapTo(.72f); size.animateTo(1f, Motion.pop()) } else size.snapTo(1f) }
        if (!calm) color = shade.value
        lift = size
    }
    Row(modifier.heightIn(min = 44.dp)
        .opener().clickable(null, RoundPress, enabled, role = Role.Button, onClick = action)
        .semantics(mergeDescendants = true) { contentDescription = description; if (on) selected = true },
        horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        val faint = if (enabled) color else color.copy(alpha = .45f)
        Box(lift?.let { Modifier.graphicsLayer { scaleX = it.value; scaleY = it.value } } ?: Modifier) { Symbol(symbol, if (sure) faint else faint.copy(alpha = UNSURE), size, on) }
        val weight = if (on) FontWeight.Bold else FontWeight.Medium
        if (count != null) Rolling(count, text, 13.5f, faint, weight, sure)
        else if (text.isNotEmpty()) Label(text, 13.5f, color = faint, weight = weight, lines = 1)
    }
}

@Composable
fun Chip(text: String, chosen: Boolean = false, menu: Boolean = false, role: Role = Role.Tab, symbol: String? = null,
         remove: Boolean = false, description: String = text, action: () -> Unit) {
    val fill by animateColorAsState(if (chosen) accent else card, Motion.quick(), label = "fill")
    val border by animateColorAsState(if (chosen) accent else edge, Motion.quick(), label = "edge")
    val tint by animateColorAsState(if (chosen) onAccent else ink, Motion.quick(), label = "tint")
    Lasting(text)
    // The visible chip is 36 dp. The touch target around it is 44 dp.
    val source = remember { MutableInteractionSource() }
    Box(Modifier.heightIn(min = 44.dp).opener().selectable(chosen, source, null, role = role, onClick = action)
        .semantics { if (description != text) contentDescription = description }, contentAlignment = Alignment.Center) {
        Row(Modifier.heightIn(min = 36.dp).clip(Corner).background(fill).border(1.dp, border, Corner)
            .indication(source, LocalIndication.current).padding(start = 13.dp, end = if (menu || remove) 9.dp else 13.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (symbol != null) Symbol(symbol, tint, 16)
            Label(text, 14f, color = tint, weight = if (chosen) FontWeight.Bold else FontWeight.Medium, lines = 1)
            if (menu) Symbol("Down", tint, 15)
            if (remove) Symbol("Close", tint, 14)
        }
    }
}

/** A line of chips that scrolls sideways past both edges. */
@Composable
fun Chips(modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit) =
    Row(modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = Gutter, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp), content = content)

/** A few exclusive choices of equal weight. The thumb slides to the chosen one. */
@Composable
fun Segments(labels: List<String>, current: String, modifier: Modifier = Modifier, choose: (String) -> Unit) {
    val place = animateFloatAsState(labels.indexOf(current).coerceAtLeast(0).toFloat(), Motion.quick(), label = "thumb")
    // The raised part is lighter than its track in every theme.
    val thumb = if (palettes.current.dark) ink.copy(alpha = .16f) else Color.White
    val rim = edge
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    Row(modifier.fillMaxWidth().clip(Corner).background(surface).drawBehind {
        val inset = 3.dp.toPx()
        val width = size.width / labels.size
        val x = if (rtl) size.width - width * (place.value + 1) else width * place.value
        val corner = CornerRadius(2.dp.toPx())
        val at = Offset(x + inset, inset)
        val area = Size(width - inset * 2, size.height - inset * 2)
        drawRoundRect(thumb, at, area, corner)
        drawRoundRect(rim, at, area, corner, Stroke(1.dp.toPx()))
    }) {
        for (label in labels) Box(Modifier.weight(1f).heightIn(min = 44.dp)
            .selectable(label == current, role = Role.RadioButton) { choose(label) }.padding(horizontal = 4.dp),
            contentAlignment = Alignment.Center) {
            Label(label, 14f, color = if (label == current) accent else ink,
                weight = if (label == current) FontWeight.Bold else FontWeight.Medium, align = TextAlign.Center)
        }
    }
}

/** Underlined tabs. The line follows [place], which a pager can drive with the finger. */
@Composable
fun Tabs(labels: List<String>, current: Int, modifier: Modifier = Modifier, fit: Boolean = false,
         place: (() -> Float)? = null, choose: (Int) -> Unit) {
    val glide = animateFloatAsState(current.toFloat(), Motion.quick(), label = "tab")
    val edges = remember(labels.size) { mutableStateListOf<Rect2>().apply { repeat(labels.size) { add(Rect2(0f, 0f)) } } }
    val scroll = rememberScrollState()
    val mark = accent
    val gutter = with(LocalDensity.current) { 48.dp.toPx() }
    LaunchedEffect(current, edges.getOrNull(current)?.width) {
        if (!fit) edges.getOrNull(current)?.takeIf { it.width > 0 }?.let { tab ->
            val from = scroll.value
            val left = tab.x - gutter
            val right = tab.x + tab.width + gutter - scroll.viewportSize
            if (left < from) scroll.animateScrollTo(left.toInt().coerceAtLeast(0), Motion.quick())
            else if (right > from) scroll.animateScrollTo(right.toInt(), Motion.quick())
        }
    }
    Column(modifier.fillMaxWidth()) {
        Row((if (fit) Modifier.fillMaxWidth() else Modifier.fillMaxWidth().horizontalScroll(scroll).padding(horizontal = 6.dp))
            .drawBehind {
                val at = (place?.invoke() ?: glide.value).coerceIn(0f, (labels.size - 1).coerceAtLeast(0).toFloat())
                val a = edges.getOrNull(floor(at).toInt()) ?: return@drawBehind
                val b = edges.getOrNull(floor(at).toInt() + 1) ?: a
                val part = at - floor(at)
                val thick = 2.dp.toPx()
                drawRect(mark, Offset(a.x + (b.x - a.x) * part, size.height - thick), Size(a.width + (b.width - a.width) * part, thick))
            }) {
            labels.forEachIndexed { index, label ->
                val on = index == current
                val tint by animateColorAsState(if (on) accent else muted, Motion.quick(), label = "tab")
                Box((if (fit) Modifier.weight(1f) else Modifier).heightIn(min = 44.dp)
                    .selectable(on, role = Role.Tab) { choose(index) }, contentAlignment = Alignment.Center) {
                    Box(Modifier.padding(horizontal = 10.dp).onGloballyPositioned {
                        // The line sits under the words, or under the whole tab when tabs share the width.
                        val parent = it.parentLayoutCoordinates ?: return@onGloballyPositioned
                        val outer = parent.positionInParent().x
                        val next = if (fit) Rect2(outer, parent.size.width.toFloat()) else Rect2(outer + it.positionInParent().x, it.size.width.toFloat())
                        if (index < edges.size && edges[index] != next) edges[index] = next
                    }) {
                        // The bold width is always reserved, so choosing a tab never moves its neighbours.
                        Label(label, 14.5f, Modifier.alpha(0f).clearAndSetSemantics { }, weight = FontWeight.Bold, lines = 1)
                        Label(label, 14.5f, Modifier.align(Alignment.Center), tint, if (on) FontWeight.Bold else FontWeight.Medium, 1)
                    }
                }
            }
        }
        Divider()
    }
}
internal data class Rect2(val x: Float, val width: Float)

// ---- Fields ---------------------------------------------------------------

/** How often any field got the keyboard. */
private var fieldGains = 0

/**
 * A field that takes the keyboard by itself when its page opens. A request made before the field is on the page does
 * nothing, so it is asked with each frame until the field has had the keyboard once, however short that was. What
 * happens to the keyboard after that is the person's doing. In a sheet it begins once that is [steady], so no keyboard
 * comes while the sheet does. It also ends when another window comes in front, when another field gets the keyboard,
 * and when [take] is told that nobody wants it any more.
 */
internal class Caret(private val window: WindowInfo, private val steady: () -> Boolean) {
    val requester = FocusRequester()
    var on = false
    private var gains = 0
    fun changed(now: Boolean) { if (now && !on) gains++; on = now }
    /** For a tap that changed the text and leads back to it. */
    fun ask() { runCatching { requester.requestFocus() } }
    suspend fun take(wanted: () -> Boolean = { true }) {
        snapshotFlow { steady() }.first { it }
        val others = fieldGains - gains
        val before = gains
        var front = false
        repeat(90) {
            if (on || gains != before || !wanted() || fieldGains - gains != others || front && !window.isWindowFocused) return
            // The sheet may have been closed or dragged since.
            if (window.isWindowFocused && steady()) { front = true; ask() }
            withFrameNanos { }
        }
    }
}
@Composable internal fun rememberCaret(): Caret { val window = LocalWindowInfo.current; val steady = LocalSteady.current; return remember(window, steady) { Caret(window, steady) } }
internal fun Modifier.caret(caret: Caret) = focusRequester(caret.requester).onFocusChanged { caret.changed(it.isFocused) }

/** One line of text entry. A [label] above makes it a form field. A [symbol] makes it a search box. */
@Composable
fun Input(value: String, hint: String, modifier: Modifier = Modifier, symbol: String? = null, error: Boolean = false, enabled: Boolean = true,
          submit: (() -> Unit)? = null, keyboard: KeyboardOptions? = null, clear: (() -> Unit)? = null, change: (String) -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val rim by animateColorAsState(if (error || focused) danger else edge, Motion.quick(), label = "rim")
    val halo by animateFloatAsState(if (focused) .12f else 0f, Motion.quick(), label = "halo")
    val fill = if (symbol != null || palettes.current.dark) card else Color.White
    BasicTextField(value, change, modifier.onFocusChanged { if (it.isFocused && !focused) fieldGains++; focused = it.isFocused }.semantics { contentDescription = hint }, enabled,
        singleLine = true, textStyle = TextStyle(color = ink, fontSize = 15.sp, fontFamily = Rounded), cursorBrush = SolidColor(accent),
        keyboardOptions = keyboard ?: KeyboardOptions(capitalization = if (symbol == null) KeyboardCapitalization.Sentences else KeyboardCapitalization.None,
            imeAction = if (submit == null) ImeAction.Done else ImeAction.Search),
        keyboardActions = if (submit == null) KeyboardActions.Default else KeyboardActions(onSearch = { submit() }, onDone = { submit() }),
        decorationBox = { edit ->
            Row(Modifier.halo(halo).background(fill, Corner).border(1.dp, rim, Corner)
                .heightIn(min = if (symbol != null) 44.dp else 46.dp).padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                if (symbol != null) {
                    Symbol(symbol, muted, 19)
                    Spacer(Modifier.width(9.dp))
                }
                Box(Modifier.weight(1f)) {
                    if (value.isEmpty()) Label(hint, 15f, color = muted, lines = 1)
                    edit()
                }
                if (enabled && value.isNotEmpty() && (focused || symbol != null)) IconAction("Close", "Clear $hint", muted) { if (clear != null) clear() else change("") }
                else Spacer(Modifier.width(12.dp))
            }
        })
}

/** Text of any length. It grows with what is typed. */
@Composable
fun Area(value: String, hint: String, modifier: Modifier = Modifier, least: Dp = 112.dp, error: Boolean = false, enabled: Boolean = true, change: (String) -> Unit) {
    var typed by remember { mutableStateOf(TextFieldValue(value)) }
    val current = if (typed.text == value) typed else TextFieldValue(value, TextRange(value.length))
    Area(current, hint, modifier, least, error, enabled) { typed = it; if (it.text != value) change(it.text) }
}

/** The same, for a page that also moves the cursor. */
@Composable
fun Area(value: TextFieldValue, hint: String, modifier: Modifier = Modifier, least: Dp = 112.dp, error: Boolean = false, enabled: Boolean = true,
         compact: Boolean = false, change: (TextFieldValue) -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val rim by animateColorAsState(if (error || focused) danger else edge, Motion.quick(), label = "rim")
    val halo by animateFloatAsState(if (focused) .12f else 0f, Motion.quick(), label = "halo")
    val fill = if (palettes.current.dark) card else Color.White
    BasicTextField(value, change, modifier.onFocusChanged { if (it.isFocused && !focused) fieldGains++; focused = it.isFocused }.semantics { contentDescription = hint }, enabled,
        textStyle = TextStyle(color = ink, fontSize = 15.sp, fontFamily = Rounded, lineHeight = 22.sp), cursorBrush = SolidColor(accent),
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
        decorationBox = { edit ->
            Box(Modifier.fillMaxWidth().halo(halo).background(fill, Corner).border(1.dp, rim, Corner)
                .heightIn(min = least).padding(horizontal = 14.dp, vertical = if (compact) 4.dp else 12.dp)) {
                if (value.text.isEmpty()) Label(hint, 15f, color = muted, lines = if (compact) 1 else Int.MAX_VALUE, height = 1.45f)
                edit()
            }
        })
}

/** The soft ring around a field while it has the keyboard. */
@Composable
internal fun Modifier.halo(level: Float): Modifier {
    val color = danger
    return drawBehind {
        if (level > 0f) {
            val out = 2.dp.toPx()
            drawRoundRect(color, Offset(-out, -out), Size(size.width + out * 2, size.height + out * 2), CornerRadius(5.dp.toPx()), alpha = level)
        }
    }
}

/** A label, the field, and what is wrong with it or how to fill it. */
@Composable
fun Field(label: String, modifier: Modifier = Modifier, count: String = "", help: String = "", error: String = "",
          over: Boolean = error.isNotEmpty(), field: @Composable () -> Unit) {
    Column(modifier.fillMaxWidth()) {
        Row(Modifier.padding(bottom = 6.dp)) {
            Label(label, 13f, Modifier.weight(1f), weight = FontWeight.Bold)
            if (count.isNotEmpty()) Label(count, 13f, color = if (over) danger else muted)
        }
        field()
        Reveal(error.isNotEmpty()) { Wrong(error) }
        if (help.isNotEmpty() && error.isEmpty()) Label(help, 13f, Modifier.padding(top = 6.dp), muted)
    }
}

@Composable
fun Wrong(text: String, modifier: Modifier = Modifier) {
    var last by remember { mutableStateOf(text) }
    if (text.isNotEmpty()) last = text
    Row(modifier.padding(top = 6.dp).semantics { liveRegion = LiveRegionMode.Polite }, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(Modifier.padding(top = 1.dp)) { Symbol("Warning", danger, 16) }
        Label(last, 13f, Modifier.weight(1f), danger)
    }
}

/** Opens and closes in place, so what is below slides instead of jumping. */
@Composable
fun Reveal(shown: Boolean, modifier: Modifier = Modifier, content: @Composable () -> Unit) =
    AnimatedVisibility(shown, modifier, expandVertically(Motion.quick()) + fadeIn(Motion.quick()),
        shrinkVertically(Motion.quick()) + fadeOut(Motion.quickOut())) { Leaving(shown, content) }

// ---- Groups and rows ------------------------------------------------------

@Composable
internal fun Divider(modifier: Modifier = Modifier) =
    Spacer(modifier.fillMaxWidth().height(with(LocalDensity.current) { 1.toDp() }).background(line))

/** The line above a group of rows, with an optional action at its end. */
@Composable
fun Heading(text: String, modifier: Modifier = Modifier, action: String = "", act: () -> Unit = {}) =
    Row(modifier.fillMaxWidth().heightIn(min = 44.dp).padding(start = Gutter, end = if (action.isEmpty()) Gutter else 6.dp, top = 8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Eyebrow(text, Modifier.weight(1f).semantics { heading() })
        if (action.isNotEmpty()) Action(action, tone = Tone.PLAIN, small = true, action = act)
    }

/** Related rows under one heading. */
@Composable
fun Group(title: String? = null, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier.fillMaxWidth()) {
        if (title != null) Heading(title)
        content()
    }
}

/** One row: icon, words, then a value, a choice, a switch or an arrow. All rows share the same insets, so text lines up. */
@Composable
fun Entry(title: String, detail: String = "", symbol: String? = null, tint: Color = ink, chosen: Boolean? = null,
          arrow: Boolean = false, value: String = "", on: Boolean? = null, picked: Boolean? = null, enabled: Boolean = true,
          lead: (@Composable () -> Unit)? = null, trail: (@Composable () -> Unit)? = null, action: (() -> Unit)? = null) {
    val touch = when {
        action == null -> Modifier
        on != null -> Modifier.opener().toggleable(on, enabled, Role.Switch) { action() }
        picked != null -> Modifier.opener().toggleable(picked, enabled, Role.Checkbox) { action() }
        chosen != null -> Modifier.opener().selectable(chosen, enabled, Role.RadioButton, onClick = action)
        else -> Modifier.opener().clickable(enabled, role = Role.Button, onClick = action)
    }
    val tall = if (trail == null) 12.dp else if (lead != null) 10.dp else 2.dp
    // In a sheet that is still opening the rows get their words one after the other.
    val fill = LocalFill.current
    Lasting(title)
    if (fill != null) {
        val turn = remember { fill.turn() }
        val waits by remember { derivedStateOf { fill.open <= turn } }
        if (waits) {
            val words = with(LocalDensity.current) { (15.sp * 1.4f).toDp() + if (detail.isEmpty()) 0.dp else (13.sp * 1.4f).toDp() + 1.dp }
            return Spacer(Modifier.fillMaxWidth().height(maxOf(52.dp, words + tall * 2 + if (trail != null) 12.dp else 0.dp) + 1.dp))
        }
    }
    Column(Modifier.fillMaxWidth()) {
        Row(touch.fillMaxWidth().heightIn(min = 52.dp).padding(start = Gutter, end = if (trail != null) 4.dp else Gutter, top = tall, bottom = tall),
            horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
            if (lead != null) lead()
            if (symbol != null) Symbol(symbol, if (!enabled) muted else if (tint == ink) palettes.current.muted else tint, 21)
            Column(Modifier.weight(1f).padding(vertical = if (trail != null) 6.dp else 0.dp)) {
                Label(title, 15f, color = if (!enabled) muted else if (tint == accent) ink else tint, weight = FontWeight.Medium)
                if (detail.isNotEmpty()) Label(detail, 13f, Modifier.padding(top = 1.dp), muted)
            }
            if (value.isNotEmpty()) Label(value, 13.5f, Modifier.widthIn(max = 150.dp), muted, lines = 1)
            if (chosen != null) Radio(chosen)
            if (picked != null) Tick(picked)
            if (on != null) Switch(on)
            if (arrow) Symbol("Next", muted, 18)
            trail?.invoke()
        }
        Divider()
    }
}

@Composable
fun Switch(on: Boolean) {
    val place = animateFloatAsState(if (on) 1f else 0f, Motion.quick(), label = "switch")
    val fill by animateColorAsState(if (on) accent else fog, Motion.quick(), label = "switch")
    val rim = if (on) accent else edge
    val knob = if (on) onAccent else if (palettes.current.dark) ink else Color.White
    val outline = edge
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    Canvas(Modifier.size(46.dp, 26.dp)) {
        val unit = 1.dp.toPx()
        drawRoundRect(fill, cornerRadius = CornerRadius(4 * unit))
        drawRoundRect(rim, Offset(unit / 2, unit / 2), Size(size.width - unit, size.height - unit), CornerRadius(4 * unit), Stroke(unit))
        val travel = 20 * unit * if (rtl) 1 - place.value else place.value
        val at = Offset(3 * unit + travel, 3 * unit)
        drawRoundRect(knob, at, Size(20 * unit, 20 * unit), CornerRadius(3 * unit))
        drawRoundRect(outline, at, Size(20 * unit, 20 * unit), CornerRadius(3 * unit), Stroke(unit))
    }
}

private val idle: Color @Composable get() = if (palettes.current.dark) muted else Color(0xffa47f70)

@Composable
fun Radio(on: Boolean) {
    val fill = animateFloatAsState(if (on) 1f else 0f, Motion.quick(), label = "radio")
    val rim = idle
    val mark = accent
    Canvas(Modifier.size(22.dp)) {
        val thin = 1.5.dp.toPx()
        drawCircle(rim, (size.width - thin) / 2, style = Stroke(thin), alpha = 1 - fill.value)
        val width = 7.dp.toPx() * fill.value
        if (width > 0) drawCircle(mark, (size.width - width) / 2, style = Stroke(width))
    }
}

/** A ticked box. Null is a line: some of the things behind it are in, some are not. */
@Composable
fun Tick(on: Boolean?) {
    val fill by animateColorAsState(if (on == true) accent else Color.Transparent, Motion.quick(), label = "tick")
    Box(Modifier.size(22.dp).background(fill, Corner).border(1.5.dp, if (on != false) accent else idle, Corner), contentAlignment = Alignment.Center) {
        AnimatedVisibility(on == true, enter = scaleIn(Motion.quick(), .6f) + fadeIn(Motion.quick()), exit = fadeOut(Motion.quickOut())) {
            Symbol("Check", onAccent, 16)
        }
        AnimatedVisibility(on == null, enter = fadeIn(Motion.quick()), exit = fadeOut(Motion.quickOut())) {
            Spacer(Modifier.size(10.dp, 2.dp).background(accent))
        }
    }
}

/** A short word in a box beside a name or a title. */
@Composable
fun Badge(text: String, color: Color = accent) =
    Box(Modifier.background(surface, RoundedCornerShape(2.dp)).padding(horizontal = 6.dp, vertical = 2.dp)) {
        Label(text, 11.5f, color = color, weight = FontWeight.Bold, lines = 1)
    }

@Composable
fun Dot(color: Color = up, size: Int = 7) = Spacer(Modifier.size(size.dp).background(color, CircleShape))

// ---- Bars -----------------------------------------------------------------

/** The top of every page: a way back, what this is, and what can be done with it. */
@Composable
fun Bar(title: String, modifier: Modifier = Modifier, detail: String = "", back: (() -> Unit)? = null, close: Boolean = false,
        big: Boolean = false, divided: Boolean = true, actions: @Composable RowScope.() -> Unit = {}) {
    Column(modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(start = if (back == null) Gutter else 4.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically) {
            if (back != null) {
                IconAction(if (close) "Close" else "Back", if (close) "Close" else "Back", action = back)
                Spacer(Modifier.width(2.dp))
            }
            Column(Modifier.weight(1f).padding(vertical = 4.dp)) {
                Label(title, if (big) 24f else 18f, Modifier.semantics { heading() }, weight = FontWeight.Bold, lines = 2, height = 1.25f)
                if (detail.isNotEmpty()) Label(detail, 12.5f, color = muted, lines = 1)
            }
            actions()
        }
        if (divided) Divider()
    }
}

/** The main action at the foot of a form. */
@Composable
fun Foot(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) = Column(modifier.fillMaxWidth().background(card)) {
    Divider()
    Column(Modifier.fillMaxWidth().padding(horizontal = Gutter, vertical = 12.dp), content = content)
}

// ---- Messages in the page -------------------------------------------------

/** What a screen says when it has nothing to list, with the next step when there is one. */
@Composable
fun Empty(art: Art, title: String, detail: String = "", modifier: Modifier = Modifier, tone: Int = 0,
          actions: (@Composable FlowRowScope.() -> Unit)? = null) {
    Column(modifier.fillMaxWidth().padding(start = 28.dp, end = 28.dp, top = 44.dp, bottom = 60.dp)
        .semantics { liveRegion = LiveRegionMode.Polite }, verticalArrangement = Arrangement.Center) {
        Picture(art, title, Modifier.size(120.dp).clip(Corner), tone)
        Label(title, 23f, Modifier.padding(top = 22.dp).semantics { heading() }, weight = FontWeight.Bold, height = 1.2f)
        if (detail.isNotEmpty()) Label(detail, 15f, Modifier.padding(top = 10.dp), muted, height = 1.45f)
        if (actions != null) FlowRow(Modifier.padding(top = 20.dp), horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp), content = actions)
    }
}

/** Holds an empty page in the middle of a list, and grows with large text. */
@Composable
fun Middle(part: Float = .72f, content: @Composable () -> Unit) {
    val window = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() }
    Box(Modifier.fillMaxWidth().heightIn(min = window * part), Alignment.CenterStart) { content() }
}

/** An empty page outside a list. It scrolls when large text needs more room. */
@Composable
fun ColumnScope.Alone(content: @Composable () -> Unit) =
    Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())) { Middle(content = content) }

/** A message across the page with its next steps, which move below a long message. */
@Composable
fun Note(text: String, modifier: Modifier = Modifier, symbol: String = "Info", actions: (@Composable FlowRowScope.() -> Unit)? = null) {
    Column(modifier.fillMaxWidth().background(palettes.current.tint)) {
        FlowRow(Modifier.fillMaxWidth().padding(start = Gutter, end = 6.dp, top = 4.dp, bottom = 4.dp), itemVerticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.End) {
            Row(Modifier.weight(1f).widthIn(min = 200.dp).padding(top = 11.dp, bottom = 11.dp, end = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(11.dp)) {
                Symbol(symbol, danger, 19)
                Label(text, 13.5f, Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite })
            }
            actions?.invoke(this)
        }
        Divider()
    }
}

/** A [Note] that opens and closes in place and keeps its words while it leaves. */
@Composable
fun Notice(shown: Boolean, text: String, symbol: String = "Info", modifier: Modifier = Modifier, actions: (@Composable FlowRowScope.() -> Unit)? = null) {
    var last by remember(LocalProof.current) { mutableStateOf(text) }
    if (shown) last = text
    Reveal(shown) { Box(modifier) { Note(last, symbol = symbol, actions = actions) } }
}
