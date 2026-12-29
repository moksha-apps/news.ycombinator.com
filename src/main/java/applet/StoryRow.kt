package applet

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.BasicText
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import java.text.NumberFormat
import java.util.Locale
import org.json.JSONObject

// One story, the same way in every list.

private val duration = Regex("""^(\d+) (minute|hour|day|week|month|year)s? ago$""")
fun compactAge(age: String): String {
    val match = duration.matchEntire(age) ?: return age
    val (number, period) = match.destructured
    return when (period) {
        "minute" -> "$number min"
        "hour" -> "${number}h"
        else -> "$number $period" + if (number == "1") "" else "s"
    }
}

/** The number a site text starts with, as digits. */
internal fun count(text: String) = text.substringBefore(' ').substringBefore('\u00a0').replace(",", "").toIntOrNull()?.toString() ?: ""
/** Most counts are short, and making a formatter is slow. */
internal fun grouped(number: Int): String = if (number in 0..999) number.toString() else NumberFormat.getIntegerInstance(Locale.US).format(number)
internal fun facts(story: JSONObject): String {
    val comments = story.text("comments").replace('\u00a0', ' ')
    return listOf(story.text("score"), comments.takeIf { it.firstOrNull()?.isDigit() == true }.orEmpty())
        .filter { it.isNotBlank() }.joinToString(" · ").ifEmpty { "Hacker News" }
}
internal fun plural(number: Int, word: String) = grouped(number) + " " + word + if (number == 1) "" else "s"

/** What a saved story adds to its row. A long press on it starts choosing several. */
internal class SavedLook(val categories: List<String>, val note: String, val menu: () -> Unit, val choose: () -> Unit, val hold: () -> Unit)

/** The title opens the discussion, the icon beside it opens the link, and the line below acts on the story. */
@Composable
internal fun Story(row: JSONObject, reader: Reader, kept: SavedLook? = null) {
    val id = row.text("id")
    val linked = row.text("articleUrl").isNotBlank()
    if (reader.pointed == id) LaunchedEffect(id) {
        kotlinx.coroutines.delay(2400)
        if (reader.pointed == id) reader.pointed = ""
    }
    val glow = animateFloatAsState(if (reader.pointed == id) 1f else 0f, Motion.page(), label = "pointed")
    val marked = palettes.current.marked
    val inert = LocalInert.current
    Column(Modifier.fillMaxWidth().background(page).drawBehind { if (glow.value > 0f) drawRect(marked, alpha = glow.value) }.held(if (kept == null) "Story options" else "Select") {
        if (kept == null) reader.storyMenu = row else kept.hold()
    }) {
        Column(Modifier.padding(start = Gutter, end = 4.dp)) {
            Row {
                Column(Modifier.weight(1f).clickable(role = Role.Button) { if (!inert()) reader.item(id) }.padding(top = 13.dp, bottom = 2.dp)) {
                    Title(row, reader)
                    if (reader.searching && row.text("excerpt").isNotBlank())
                        SearchMatch(row.text("excerpt"), reader.search.query, Modifier.padding(top = 4.dp), excerpt = true)
                    if (kept != null && kept.categories.isNotEmpty()) Row(Modifier.padding(top = 5.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
                        Symbol("Folder", accent, 14)
                        Label(kept.categories.joinToString(", "), 13f, color = accent, weight = FontWeight.Bold, lines = 1)
                    }
                }
                // The icon is taller than a title of one line. It takes no height, so the line below stands as near as in any row.
                if (linked) Box(Modifier.layout { icon, room ->
                    val placed = icon.measure(room.copy(minHeight = 0))
                    layout(placed.width, 0) { placed.place(0, 0) }
                }) { IconAction("Website", "Open link", accent) { if (!inert()) reader.article(row) } }
                else Spacer(Modifier.width(44.dp))
            }
            if (kept != null && kept.note.isNotEmpty()) SavedNote(kept.note, Modifier.padding(top = 6.dp, bottom = 2.dp, end = Gutter - 4.dp))
            Marks(row, reader, kept)
        }
        Divider()
    }
}

/** Someone's own words about a story. */
@Composable
internal fun SavedNote(text: String, modifier: Modifier = Modifier) =
    Label(text, 14f, modifier.fillMaxWidth().background(palettes.current.tint, Corner).border(1.dp, line, Corner).padding(horizontal = 12.dp, vertical = 9.dp), height = 1.4f, lines = 6)

/** The most that [text] can take in a line, in heights of a letter. */
private fun breadth(text: String): Float {
    var sum = 0f
    for (letter in text) sum += if (letter in 'a'..'z' && letter != 'm' && letter != 'w' || letter in '0'..'9' || letter in " .,-/·") .68f else if (letter < '\u0250') 1.05f else 1.4f
    return sum
}

/**
 * "example.com · 5h" in one piece, which moves to the next line as a whole. A name too long for a line of [room] pixels
 * is cut, never the age. Without a [room] nothing came near the edge, so nothing is measured.
 */
@Composable
private fun whole(name: String, age: String, room: Int?): String {
    val letter = with(LocalDensity.current) { 13.sp.toPx() }
    val measurer = rememberTextMeasurer(0)
    val short = if (room == null) name else remember(name, age, letter, room) {
        fun width(text: String) = measurer.measure(text, TextStyle(fontSize = 13.sp, fontFamily = Rounded), softWrap = false, maxLines = 1).size.width
        val left = room - width(" · $age")
        if (width(name) <= left) name else {
            var size = (name.length * left / width(name)).coerceIn(1, name.length)
            while (size > 1 && width(name.take(size) + "…") > left) size--
            name.take(size) + "…"
        }
    }
    return listOf(short, age).filter { it.isNotBlank() }.joinToString(" · ").map {
        // Lines also break after these, unless a word joiner follows.
        when (it) { ' ' -> "\u00a0"; '-', '/', '?', '…' -> "$it\u2060"; else -> "$it" }
    }.joinToString("")
}

/** The width of a row is known only while it is laid out, and that costs time, so only a long name asks for it. */
@Composable
private fun Title(row: JSONObject, reader: Reader) {
    val letter = with(LocalDensity.current) { 13.sp.toPx() }
    val name = if (reader.searching) row.text("submitter")
        else row.text("domain").ifBlank { row.text("submitter").let { if (it.isBlank()) "" else "by $it" } }
    val age = if (reader.searching) row.text("age").removeSuffix(" ago") else compactAge(row.text("age"))
    // Two thirds of the window is less than any row gets.
    if ((breadth(name) + breadth(" · $age")) * letter < LocalWindowInfo.current.containerSize.width * 2 / 3) Title(row, reader, name, age, null)
    else BoxWithConstraints { Title(row, reader, name, age, constraints.maxWidth) }
}

@Composable
private fun Title(row: JSONObject, reader: Reader, name: String, age: String, room: Int?) {
    val rules = reader.preferences
    val seen by remember(row, rules) { derivedStateOf { rules != null && rules.dim && rules.seen(row.text("id")) } }
    val read = !reader.searching && seen
    val whole = whole(name, age, room)
    val facts = if (reader.searching) listOf(row.text("domain"), whole).filter { it.isNotBlank() }.joinToString("\u00a0· ") else whole
    val quiet = muted
    val found = palettes.current.found
    val text = buildAnnotatedString {
        append(row.text("title"))
        if (reader.searching) highlightMatches(reader.search.query, found)
        if (facts.isNotEmpty()) withStyle(SpanStyle(quiet, 13.sp, FontWeight.Normal)) { append("  "); append(facts) }
    }
    BasicText(text, style = TextStyle(if (read) quiet else ink, 16.sp, FontWeight.Bold, fontFamily = Rounded, lineHeight = 21.8.sp))
}

/** Upvote, comments, save, share and the rest. The columns keep their places in every row. */
@Composable
private fun Marks(row: JSONObject, reader: Reader, kept: SavedLook?) {
    val id = row.text("id")
    val vote = reader.actions.voteOf(row)
    val score = vote.score
    val comments = row.text("comments")
    val job = row.jobRow
    // Another list may have come to the front since the finger landed.
    val inert = LocalInert.current
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(7.dp), Alignment.CenterVertically) {
        if (job) Row(Modifier.weight(2.2f), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
            Symbol("Job", muted, 17)
            Label("Job", 13.5f, color = muted, weight = FontWeight.Medium)
        } else {
            val points = score?.let { plural(it, "point") }
            // A bookmark made without a score has nothing to vote on.
            if (score != null || vote.act != null) Mark("Vote", score?.let(::grouped) ?: "",
                vote.spoken + if (points == null) "" else ", $points",
                Modifier.weight(1f), vote.on, up, score, enabled = vote.act != null, sure = vote.known) { if (!inert()) vote.act?.invoke() }
            else Spacer(Modifier.weight(1f))
            val rules = reader.preferences
            val fresh by remember(row, rules) { derivedStateOf { rules?.newCount(row) ?: 0 } }
            val total = count(comments).toIntOrNull() ?: 0
            Discussion(total.takeIf { comments.isNotBlank() }, fresh, Modifier.weight(1.2f)) { if (!inert()) reader.item(id) }
        }
        // Saving another story leaves this row as it is.
        val saved = kept != null || remember(id, reader) { derivedStateOf { reader.library.has(id) } }.value
        Mark("Saved", "", if (saved) "Saved, change categories" else "Save",
            Modifier.weight(.8f).held("Choose categories") { kept?.choose?.invoke() ?: reader.save(row) }, saved) { if (!inert()) kept?.choose?.invoke() ?: reader.keep(row) }
        Mark("Share", "", "Share", Modifier.weight(.8f)) { if (!inert()) reader.sharing = row }
        IconAction("More", "Story options", muted) { if (inert()) Unit else if (kept == null) reader.storyMenu = row else kept.menu() }
    }
}

@Composable
private fun Discussion(total: Int?, fresh: Int, modifier: Modifier, open: () -> Unit) {
    Row(modifier.heightIn(min = 44.dp).clickable(null, RoundPress, role = Role.Button, onClick = open)
        .clearAndSetSemantics {
            contentDescription = (if (total == null) "Comments" else plural(total, "comment")) + if (fresh > 0) ", $fresh new" else ""
            role = Role.Button
            onClick { open(); true }
        }, Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
        Symbol("Discussion", muted, 19)
        if (total != null) Label(grouped(total), 13.5f, color = muted, weight = FontWeight.Medium, lines = 1)
        if (fresh > 0) Label("+$fresh", 13f, color = accent, weight = FontWeight.Bold, lines = 1)
    }
}

/** The shape of a [Story] before it has loaded. */
@Composable
internal fun StoryBones(index: Int) {
    val shade = fog
    val rail = line
    // As tall as a story with a title of two lines.
    val text = with(LocalDensity.current) { 21.8.sp.toDp() }
    // One drawing for each row. As a dozen boxes they took as long to lay out as the stories they stand for.
    Spacer(Modifier.fillMaxWidth().height(13.dp + text * 2 + 2.dp + 44.dp + 1.dp).drawBehind {
        val soft = CornerRadius(2.dp.toPx())
        val left = Gutter.toPx()
        val wide = size.width - left * 2
        fun bone(x: Float, y: Float, width: Float, height: Float) =
            drawRoundRect(shade, Offset(if (layoutDirection == LayoutDirection.Rtl) size.width - x - width else x, y), Size(width, height), soft)
        val top = 13.dp.toPx()
        val long = wide - 40.dp.toPx()
        val each = text.toPx()
        bone(left, top + each * .2f, long * floatArrayOf(.88f, .76f, .82f)[index % 3], each * .6f)
        bone(left, top + each * 1.2f, long * floatArrayOf(.46f, .58f, .34f)[index % 3], each * .6f)
        bone(left + wide - 18.dp.toPx(), top, 18.dp.toPx(), 18.dp.toPx())
        val marks = intArrayOf(44, 44, 18, 18, 18)
        val gap = (wide - marks.sum().dp.toPx()) / (marks.size - 1)
        var x = left
        for (width in marks) { bone(x, size.height - 30.dp.toPx(), width.dp.toPx(), 14.dp.toPx()); x += width.dp.toPx() + gap }
        drawRect(rail, Offset(0f, size.height - 1f), Size(size.width, 1f))
    })
}

// The discussion page still arranges its own line of facts.
@Composable
internal fun Quiet(text: String, modifier: Modifier = Modifier, color: Color = muted, weight: FontWeight = FontWeight.Normal,
                   size: Int = 13, above: Dp = 0.dp, action: (() -> Unit)? = null) {
    Label(text, modifier.clip(Corner)
        .then(if (action == null) Modifier else Modifier.clickable(role = Role.Button, onClick = action)).padding(top = above), size, color, weight, 1)
}
