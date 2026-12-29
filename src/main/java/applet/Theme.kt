package applet

import androidx.compose.animation.core.*
import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.interaction.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.node.*
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import applet.android.R
import kotlinx.coroutines.launch

// The applet's look: type, colours, spacing, motion and press feedback. The kit builds on these.

// Zen Maru Gothic carries every title, row and comment. IBM Plex Mono carries code and the uppercase
// eyebrows. Both are bundled, so the first screen reads offline, and the platform fills in any glyph
// outside the Latin subsets.
internal val Rounded = FontFamily(
    Font(R.font.zen_maru_regular, FontWeight.Normal),
    Font(R.font.zen_maru_medium, FontWeight.Medium),
    Font(R.font.zen_maru_bold, FontWeight.Bold))
internal val Mono = FontFamily(Font(R.font.ibm_plex_mono, FontWeight.Normal))

/** The page is [paper]. Bars and sheets are [card]. Strips and tiles are [surface], placeholders are [fog]. */
class Palette(val dark: Boolean, canvas: Long, background: Long, chip: Long,
              text: Long, meta: Long, border: Long, highlight: Long, vote: Long = highlight,
              placeholder: Long = chip, warning: Long = highlight, eyebrow: Long = meta, mark: Long? = null, sheet: Long = background) {
    /** Under everything that scrolls. */
    val page = Color(sheet)
    val paper = Color(canvas)
    val card = Color(background)
    val surface = Color(chip)
    val ink = Color(text)
    val muted = Color(meta)
    val line = Color(border)
    /** The stronger hairline around a control. */
    val edge = line.copy(alpha = (line.alpha * 2).coerceAtMost(1f))
    val accent = Color(highlight)
    // Hacker News marks an upvote in its own warm orange, kept apart from the screen's main action.
    val up = Color(vote)
    val fog = Color(placeholder)
    val danger = Color(warning)
    val eyebrow = Color(eyebrow)
    val onAccent = if (dark) Color(0xff1b0d04) else Color(0xfffbf7ef)
    /** Behind a word that a search found. */
    val found = mark?.let(::Color) ?: Color(highlight).copy(alpha = .28f)
    // Messages float over the page, so they are always the opposite of it.
    val message = if (dark) Color(0xfff3f3f1) else Color(0xff22100c)
    val onMessage = if (dark) Color(0xff1b1b1d) else Color(0xfff7f1e6)
    val messageAction = if (dark) Color(0xff8f3500) else Color(0xffecc6a0)
    /** A band or a box that asks for a little attention. */
    val tint = surface.copy(alpha = if (dark) 1f else .6f)
    /** Behind the one comment that a link, a jump or a search points at. */
    val marked = surface.copy(alpha = .6f)
    val newcomer = if (dark) Color(0xff8fc98f) else Color(0xff3c7a3c)
}

internal val palettes = staticCompositionLocalOf { Palette(false, 0xffffffff, 0xfffbf7ef, 0xfff7f1e6, 0xff1e1419, 0xff65585e, 0x1f3c1828, 0xff5e1a14) }
internal val page: Color @Composable get() = palettes.current.page
internal val paper: Color @Composable get() = palettes.current.paper
internal val card: Color @Composable get() = palettes.current.card
internal val surface: Color @Composable get() = palettes.current.surface
internal val ink: Color @Composable get() = palettes.current.ink
internal val muted: Color @Composable get() = palettes.current.muted
internal val line: Color @Composable get() = palettes.current.line
internal val edge: Color @Composable get() = palettes.current.edge
internal val accent: Color @Composable get() = palettes.current.accent
internal val up: Color @Composable get() = palettes.current.up
internal val fog: Color @Composable get() = palettes.current.fog
internal val danger: Color @Composable get() = palettes.current.danger
internal val onAccent: Color @Composable get() = palettes.current.onAccent

@Composable
fun Themed(palette: Palette, content: @Composable () -> Unit) =
    CompositionLocalProvider(palettes provides palette, LocalIndication provides Press, content = content)

/** Every screen edge. */
internal val Gutter = 16.dp
/** Every control, tile and field. Sheets use a larger top corner. */
internal val Corner = RoundedCornerShape(3.dp)

/**
 * Every duration, curve and spring in the applet. Compose applies the system animator scale to all of
 * them, so a phone set to remove animations changes state at once.
 */
internal object Motion {
    val ease = CubicBezierEasing(.2f, 0f, 0f, 1f)
    val leave = CubicBezierEasing(.4f, 0f, 1f, 1f)

    // For the views outside Compose, in milliseconds.
    const val QUICK = 180
    const val PAGE = 300
    const val PAGE_OUT = 240

    fun <T> press(): TweenSpec<T> = tween(90, easing = ease)
    fun <T> release(): TweenSpec<T> = tween(180, easing = ease)
    /** A colour, a count, a mark: any small change of state. */
    fun <T> quick(): TweenSpec<T> = tween(QUICK, easing = ease)
    fun <T> quickOut(): TweenSpec<T> = tween(130, easing = leave)
    fun <T> page(): TweenSpec<T> = tween(PAGE, easing = ease)
    fun <T> pageOut(): TweenSpec<T> = tween(PAGE_OUT, easing = ease)
    fun <T> sheet(): TweenSpec<T> = tween(300, easing = ease)
    fun <T> sheetOut(): TweenSpec<T> = tween(200, easing = leave)
    /** Where a finger let go. It keeps the finger's speed and never overshoots. */
    fun <T> settle(): SpringSpec<T> = spring(Spring.DampingRatioNoBouncy, 520f)
    /** The small lift when a vote or save lands. */
    fun <T> pop(): SpringSpec<T> = spring(.5f, 900f)
    fun <T> breathe(): InfiniteRepeatableSpec<T> = infiniteRepeatable(tween(850, easing = FastOutSlowInEasing), RepeatMode.Reverse)
    fun <T> loop(): InfiniteRepeatableSpec<T> = infiniteRepeatable(tween(1000, easing = LinearEasing))
}

/** A tint on touch and an outline on keyboard focus. Clip the target before making it clickable. */
private object Press : IndicationNodeFactory {
    override fun create(interactionSource: InteractionSource): DelegatableNode = PressNode(interactionSource, false)
    override fun equals(other: Any?) = other === this
    override fun hashCode() = 1
}

/** The same with the corners of a control, for one that has nothing else to clip. A list has several in every row. */
internal object RoundPress : IndicationNodeFactory {
    override fun create(interactionSource: InteractionSource): DelegatableNode = PressNode(interactionSource, true)
    override fun equals(other: Any?) = other === this
    override fun hashCode() = 2
}

private class PressNode(private val source: InteractionSource, private val round: Boolean) : Modifier.Node(), DrawModifierNode, CompositionLocalConsumerModifierNode {
    private val level = Animatable(0f)
    private var focused by mutableStateOf(false)
    override fun onAttach() {
        coroutineScope.launch {
            val pressed = mutableSetOf<Interaction>()
            source.interactions.collect { event ->
                when (event) {
                    is PressInteraction.Press -> pressed.add(event)
                    is PressInteraction.Release -> pressed.remove(event.press)
                    is PressInteraction.Cancel -> pressed.remove(event.press)
                    is FocusInteraction.Focus -> focused = true
                    is FocusInteraction.Unfocus -> focused = false
                }
                val target = if (pressed.isEmpty()) 0f else 1f
                if (target != level.targetValue) launch { level.animateTo(target, if (target > 0) Motion.press() else Motion.release()) }
            }
        }
    }
    override fun ContentDrawScope.draw() {
        drawContent()
        if (level.value > 0f) drawRoundRect(currentValueOf(palettes).ink, cornerRadius = if (round) CornerRadius(3.dp.toPx()) else CornerRadius.Zero,
            alpha = .08f * level.value)
        if (focused) {
            val width = 2.dp.toPx()
            drawRoundRect(currentValueOf(palettes).accent, Offset(width / 2, width / 2),
                Size(size.width - width, size.height - width), CornerRadius(3.dp.toPx()), Stroke(width))
        }
    }
}
