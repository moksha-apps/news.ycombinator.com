package applet

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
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
internal fun grouped(number: Int): String = NumberFormat.getIntegerInstance(Locale.US).format(number)
internal fun facts(story: JSONObject): String {
    val comments = story.text("comments").replace('\u00a0', ' ')
    return listOf(story.text("score"), comments.takeIf { it.firstOrNull()?.isDigit() == true }.orEmpty())
        .filter { it.isNotBlank() }.joinToString(" · ").ifEmpty { "Hacker News" }
}
internal fun plural(number: Int, word: String) = grouped(number) + " " + word + if (number == 1) "" else "s"

/** The title opens the discussion, the icon beside it opens the link, and the line below acts on the story. */
@Composable
internal fun Story(row: JSONObject, reader: Reader, note: String = "", remove: (() -> Unit)? = null) {
    val id = row.text("id")
    val linked = row.text("articleUrl").isNotBlank()
    Column(Modifier.fillMaxWidth().background(page).held("Story options") { reader.storyMenu = row }) {
        Column(Modifier.padding(start = Gutter, end = 4.dp, top = 4.dp)) {
            Row {
                Column(Modifier.weight(1f).clickable(role = Role.Button) { reader.item(id) }.padding(top = 9.dp, bottom = 2.dp)) {
                    Title(row, reader)
                    if (reader.searching && row.text("excerpt").isNotBlank())
                        SearchMatch(row.text("excerpt"), reader.search.query, Modifier.padding(top = 4.dp), excerpt = true)
                    if (note.isNotEmpty()) Label(note, 14f, Modifier.padding(top = 4.dp), muted, lines = 3)
                }
                if (linked) IconAction("Website", "Open link", accent) { reader.article(row) }
                else Spacer(Modifier.width(44.dp))
            }
            Marks(row, reader, remove)
        }
        Divider()
    }
}

@Composable
private fun Title(row: JSONObject, reader: Reader) {
    val rules = reader.preferences
    val read = !reader.searching && rules != null && rules.dim && rules.seen(row.text("id"))
    val site = row.text("domain")
    val age = row.text("age")
    // The facts stay together, so a site never parts from its age at the end of a line.
    val facts = if (reader.searching) listOf(site, row.text("submitter").let { if (it.isBlank()) "" else it }, age.removeSuffix(" ago"))
        .filter { it.isNotBlank() }.joinToString(" · ").replace(' ', '\u00a0')
    else listOf(site.ifBlank { row.text("submitter").let { if (it.isBlank()) "" else "by $it" } }, compactAge(age))
        .filter { it.isNotBlank() }.joinToString(" · ").replace(' ', '\u00a0')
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
private fun Marks(row: JSONObject, reader: Reader, remove: (() -> Unit)?) {
    val id = row.text("id")
    val vote = reader.actions.voteOf(row)
    val score = vote.score
    val comments = row.text("comments")
    val job = score == null && comments.isBlank() && remove == null
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(7.dp), Alignment.CenterVertically) {
        if (job) Row(Modifier.weight(2.2f), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
            Symbol("Job", muted, 17)
            Label("Job", 13.5f, color = muted, weight = FontWeight.Medium)
        } else {
            val points = score?.let { plural(it, "point") }
            // A bookmark made without a score has nothing to vote on.
            if (score != null || vote.act != null) Mark("Vote", score?.let(::grouped) ?: "",
                (if (vote.on) "Upvoted" else "Upvote") + if (points == null) "" else ", $points",
                Modifier.weight(1f), vote.on, up, score, enabled = vote.act != null) { vote.act?.invoke() }
            else Spacer(Modifier.weight(1f))
            val fresh = reader.preferences?.newCount(row) ?: 0
            val total = count(comments).toIntOrNull() ?: 0
            Discussion(total.takeIf { comments.isNotBlank() }, fresh, Modifier.weight(1.2f)) { reader.item(id) }
        }
        val saved = remove != null || id in reader.library.ids
        Mark("Saved", "", if (saved) "Saved, change categories" else "Save",
            Modifier.weight(.8f).held("Choose categories") { reader.save(row) }, saved) { reader.keep(row) }
        Mark("Share", "", "Share", Modifier.weight(.8f)) { reader.sharing = row }
        IconAction("More", "Story options", muted) { reader.storyMenu = row }
    }
}

@Composable
private fun Discussion(total: Int?, fresh: Int, modifier: Modifier, open: () -> Unit) {
    Row(modifier.heightIn(min = 44.dp).clip(Corner).clickable(role = Role.Button, onClick = open)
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
    Column(Modifier.fillMaxWidth().padding(start = Gutter, end = Gutter, top = 16.dp, bottom = 14.dp)) {
        Row(Modifier.fillMaxWidth()) {
            Column(Modifier.weight(1f)) {
                Bone(floatArrayOf(.88f, .76f, .82f)[index % 3], size = 16)
                Bone(floatArrayOf(.46f, .58f, .34f)[index % 3], Modifier.padding(top = 5.dp), 14)
            }
            BoneShape(18.dp, 18.dp)
        }
        Row(Modifier.fillMaxWidth().padding(top = 18.dp), Arrangement.SpaceBetween) {
            for (width in intArrayOf(44, 44, 18, 18, 18)) BoneShape(width.dp, 14.dp)
        }
    }
    Divider()
}

// The discussion page still arranges its own line of facts.
@Composable
internal fun Quiet(text: String, modifier: Modifier = Modifier, color: Color = muted, weight: FontWeight = FontWeight.Normal,
                   size: Int = 13, above: Dp = 0.dp, action: (() -> Unit)? = null) {
    Label(text, modifier.clip(Corner)
        .then(if (action == null) Modifier else Modifier.clickable(role = Role.Button, onClick = action)).padding(top = above), size, color, weight, 1)
}
