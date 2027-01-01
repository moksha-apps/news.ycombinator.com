package applet

import androidx.compose.animation.*
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import org.json.JSONObject

/** The steps a reply moves in. Deeper replies stay at the last one, so words keep their room. */
private const val STEP = 13
private const val DEEPEST = 5

private const val DEAD = "This one was hidden by the site."

/** One comment, in its thread or in a list of comments. [head] is the comment its own page is about. */
@Composable
fun Comment(row: JSONObject, reader: Reader, head: Boolean = false) {
    val id = row.text("id")
    val author = row.text("author")
    val thread = reader.route == "/item"
    val alone = thread && reader.onComment
    val finding = reader.threadFilter.open && thread
    val depth = (row.optInt("depth") + if (alone && !head) 1 else 0).coerceIn(0, DEEPEST)
    val inset = Gutter + (depth * STEP).dp
    val foldable = thread && !head && reader.threadFilter.term.isBlank()
    val closed = foldable && reader.folded(row)
    val pointed = head || reader.pointed == id
    if (reader.pointed == id && !finding) LaunchedEffect(id) {
        kotlinx.coroutines.delay(2400)
        if (reader.pointed == id) reader.pointed = ""
    }
    val glow = animateFloatAsState(if (pointed) 1f else 0f, Motion.page(), label = "pointed")
    val marked = palettes.current.marked
    val rail = edge
    Column(Modifier.fillMaxWidth().drawBehind {
        if (glow.value > 0f) drawRect(marked, alpha = glow.value)
        val rtl = layoutDirection == androidx.compose.ui.unit.LayoutDirection.Rtl
        for (level in 0 until depth) {
            val x = (17 + STEP * level).dp.toPx()
            drawRect(rail, Offset(if (rtl) size.width - x else x, 0f), Size(1.dp.toPx(), size.height))
        }
    }.then(if (thread) Modifier else Modifier.clickable { reader.item(id) })) {
        if (depth == 0 && !head) Divider()
        val fold = if (!foldable) Modifier else Modifier.clickable(role = Role.Button,
            onClickLabel = if (closed) "Unfold" else "Fold") { reader.fold(id, !closed) }
        Row(fold.fillMaxWidth().heightIn(min = 44.dp).padding(start = inset, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Name(row, reader, Modifier.weight(1f), if (closed) hidden(reader, id) else 0)
            if (closed) Box(Modifier.size(44.dp), Alignment.Center) { Symbol("Down", muted, 20) }
            else IconAction("More", "Comment options", muted) { reader.commentMenu = row }
        }
        AnimatedVisibility(!closed, enter = expandVertically(Motion.quick()) + fadeIn(Motion.quick()),
            exit = shrinkVertically(Motion.quick()) + fadeOut(Motion.quickOut())) {
            Leaving(!closed) { Column(Modifier.fillMaxWidth().padding(start = inset, end = 14.dp)) {
                val faded = row.optBoolean("faded") || row.text("killed").isNotEmpty()
                val downvoted = reader.actions.has(CommentMark.DOWNVOTE, row)
                val words = shade(if (faded || downvoted) muted else ink, reader.signedOut || reader.stands(row))
                // Why the person gets to see it is said only when their own settings say so.
                if (row.text("killed") == "dead") {
                    val chosen = row.text("author") != reader.account && reader.people.setting("showdead") == "yes"
                    Personal(chosen, Modifier.padding(bottom = 6.dp), { Label(DEAD, 13.5f, color = muted, height = 1.45f) }) {
                        Label(if (chosen) "$DEAD You see it because Show hidden posts is on." else DEAD, 13.5f, color = muted, height = 1.45f)
                    }
                }
                val parts = row.optJSONArray("parts")
                Personal(downvoted && !faded, Modifier.fillMaxWidth(), { Rich(parts, reader, Modifier, 15.5f, color = ink) }) {
                    Rich(parts, reader, Modifier, 15.5f, color = words)
                }
                if (row.optBoolean("tooLong")) Action("Read the whole comment", Modifier.padding(top = 4.dp), Tone.PLAIN,
                    "Discussion", small = true) { reader.fullComment(id) }
                Vouch(row, reader)
                if (thread) Answers(row, reader) else Belongs(row, reader)
            } }
        }
    }
}

@Composable
private fun Name(row: JSONObject, reader: Reader, modifier: Modifier, hidden: Int) {
    val author = row.text("author")
    val writer = author.isNotEmpty() && reader.route == "/item" &&
        author == reader.detail?.optJSONObject("head")?.optJSONObject("story")?.text("submitter")
    val fresh = row.optBoolean("newcomer")
    // Where every comment is by one, the page's own name says it.
    val told = fresh && reader.path == "/noobcomments"
    FlowRow(modifier.padding(vertical = 4.dp), Arrangement.spacedBy(7.dp), itemVerticalAlignment = Alignment.CenterVertically) {
        Label(author.ifEmpty { "Deleted" }, 14f, if (told) Modifier.semantics { contentDescription = "$author, new account" } else Modifier, color = when {
            author.isEmpty() -> muted
            writer -> accent
            fresh -> palettes.current.newcomer
            else -> ink
        }, weight = FontWeight.Bold, lines = 1)
        if (writer) Label("Author", 11f, Modifier.border(1.dp, accent, RoundedCornerShape(2.dp)).padding(horizontal = 6.dp, vertical = 1.dp),
            accent, FontWeight.Bold)
        else if (author.isNotEmpty() && author == reader.account) Label("You", 12f, Modifier.unpictured(), color = accent, weight = FontWeight.Medium)
        if (fresh && !told) Label("New account", 12f, color = palettes.current.newcomer)
        Label(compactAge(row.text("age")), 13f, color = muted, lines = 1)
        if (hidden > 0) Label("$hidden hidden", 13f, color = accent, weight = FontWeight.Bold)
        else if (reader.route == "/item" && reader.threadFilter.fresh(row))
            Box(Modifier.semantics { contentDescription = "New since your last visit" }) { Dot() }
    }
}

/** How many comments a fold puts away, the folded one included. */
@Composable
private fun hidden(reader: Reader, id: String): Int = remember(reader.rows, id) {
    val rows = reader.rows.orEmpty()
    val index = rows.indexOfFirst { it.text("id") == id }
    if (index < 0) return@remember 1
    val depth = rows[index].optInt("depth")
    var next = index + 1
    while (next < rows.size && rows[next].optInt("depth") > depth) next++
    next - index
}

@Composable
private fun Vouch(row: JSONObject, reader: Reader) {
    val vouched = reader.actions.has(CommentMark.VOUCH, row)
    if (!vouched && !row.optBoolean("canVouch")) return
    if (vouched) Label("Vouched", 13f, Modifier.padding(top = 6.dp, bottom = 10.dp).unpictured(), up, FontWeight.Bold)
    else Action(reader.actions.words(Effect.VOUCH, row.text("id"), if (Effect.VOUCH.on) "Vouch for it" else "Vouch on Hacker News", sure = reader.actions.proven(row)).first, Modifier.padding(top = 8.dp, bottom = 10.dp).unpictured(), small = true) { reader.actions.set(CommentMark.VOUCH, row, true) }
}

@Composable
private fun Answers(row: JSONObject, reader: Reader) {
    val id = row.text("id")
    val vote = reader.actions.voteOf(row)
    val offered = vote.on || vote.act != null && (row.optBoolean("canVote") || !vote.known && row.optBoolean("earlier"))
    val answer = reader.signedOut && reader.takesReplies || row.optBoolean("canReply")
    if (!offered && !answer) return Spacer(Modifier.height(10.dp))
    // The words line up with the text above. Their touch targets reach past them.
    Row(Modifier.offset(x = (-10).dp).unpictured()) {
        if (offered) Small(if (!vote.plain) vote.line else if (vote.on) "Upvoted" else "Upvote", "Vote", vote.on, vote.act != null, vote.spoken, vote.known) { vote.act?.invoke() }
        if (answer) Small("Reply", "Reply") { reader.answer(id) }
    }
}

/** A small action under a comment. The touch target is taller than the text. */
@Composable
internal fun Small(text: String, symbol: String, on: Boolean = false, enabled: Boolean = true, description: String = text, sure: Boolean = true, action: () -> Unit) {
    val tint = shade(if (on) up else muted, sure)
    val lift = animateFloatAsState(if (on) 1f else 0f, if (sure) Motion.pop() else snap(), label = "lift")
    Row(Modifier.heightIn(min = 44.dp).clip(Corner).opener().clickable(enabled, role = Role.Button, onClick = action)
        .semantics { if (description != text) contentDescription = description }.padding(horizontal = 10.dp),
        Arrangement.spacedBy(7.dp), Alignment.CenterVertically) {
        Box(Modifier.graphicsLayer { translationY = -2.dp.toPx() * lift.value }) { Symbol(symbol, tint, 17) }
        Label(text, 13.5f, color = tint, weight = FontWeight.Medium)
    }
}

/** The story a comment stands under, where comments of many stories are listed. */
@Composable
private fun Belongs(row: JSONObject, reader: Reader) {
    val story = row.optJSONObject("onStory") ?: return Spacer(Modifier.height(12.dp))
    Row(Modifier.fillMaxWidth().heightIn(min = 44.dp).clip(Corner).clickable(role = Role.Button) { reader.item(story.text("id")) },
        Arrangement.spacedBy(7.dp), Alignment.CenterVertically) {
        Symbol("Discussion", accent, 14)
        Label("on " + story.text("title"), 13f, Modifier.weight(1f), accent, FontWeight.Bold, 1)
    }
}

@Composable
internal fun CommentTools(reader: Reader, row: JSONObject, leave: LeaveArticle? = null, close: () -> Unit) {
    val context = LocalContext.current
    val id = row.text("id")
    val author = row.text("author")
    val link = "https://news.ycombinator.com/item?id=$id"
    val own = author.isNotEmpty() && author == reader.account
    val body = remember(row) { row.commentText().trim() }
    fun copy(text: String, message: String) {
        close()
        context.copy(text)
        if (leave == null) reader.say(message)
        else if (android.os.Build.VERSION.SDK_INT < 33)
            android.widget.Toast.makeText(context, message, android.widget.Toast.LENGTH_SHORT).show()
    }
    if (body.isNotEmpty()) Entry(if (reader.library.has(id)) "Saved, change categories" else "Save", symbol = "Saved") {
        close()
        val comment = JSONObject().put("id", id).put("submitter", author).put("publishedAt", row.optLong("publishedAt"))
            .put("title", body.take(1400)).put("comment", true)
        // The quick-save message would sit behind an article. Offer its category picker directly.
        if (leave == null) reader.keep(comment) else reader.save(comment)
    }
    if (!own) {
        val favorite = reader.actions.favoriteOf(row)
        FavoriteEntry(reader.actions, row, favorite, "Public") {
            close()
            fun go() = reader.actions.favorite(row, !favorite)
            if (leave == null) go() else leave.open(::go)
        }
    }
    if (body.isNotEmpty()) {
        val partial = row.optBoolean("tooLong")
        Entry(if (partial) "Copy visible text" else "Copy text", symbol = "Copy") {
            copy(body, if (partial) "Visible text copied" else "Comment copied")
        }
    }
    Entry("Copy link", symbol = "Link") { copy(link, "Link copied") }
    if (!own) Entry("Share", symbol = "Share") { close(); share(context, link) }
}

@Composable
internal fun CommentMenu(reader: Reader) = Sheet(reader.commentMenu, { reader.commentMenu = null }, reader.commentMenus::tap) { row ->
    val id = row.text("id")
    val author = row.text("author")
    val own = author.isNotEmpty() && author == reader.account
    val actions = reader.actions
    val sure = actions.proven(row)
    val left = 7200 - (System.currentTimeMillis() / 1000 - row.optLong("publishedAt"))
    fun close() { reader.commentMenu = null }
    SheetTitle(if (own) "Your comment" else author.ifBlank { "Comment" })
    if (own) {
        if (!row.optBoolean("canEdit") && !row.optBoolean("canDelete") && row.has("publishedAt") && left < 0)
            Label("Editing and deleting closed after two hours.", 13.5f, Modifier.padding(horizontal = Gutter, vertical = 14.dp), muted)
        // The site keeps the last word: its own page shows the form, and its own button saves or deletes.
        if (row.optBoolean("canEdit")) {
            val (line, note) = actions.words("Check your comment", "Edit", if (left > 0) timeToEdit(left) else "Finish on Hacker News")
            Entry(line, note, symbol = "Edit") { close(); reader.site("/edit?id=$id", actions.caution) }
        }
    } else {
        if (reader.route != "/item") {
            val vote = actions.voteOf(row)
            if (vote.act != null) Entry(vote.line, vote.note, symbol = "Vote") { close(); vote.act.invoke() }
        }
        if (reader.route != "/item" && row.optBoolean("canReply")) Entry("Reply", symbol = "Reply") { close(); reader.answer(id) }
    }
    CommentTools(reader, row, close = ::close)
    val parent = row.text("parent")
    if (parent.isNotBlank()) Entry("Go to parent", symbol = "Parent") { close(); if (!reader.revealComment(parent)) reader.item(parent) }
    if (reader.route == "/item" && reader.path != "/item?id=$id") Entry("Open on its own", symbol = "Discussion") { close(); reader.item(id) }
    if (author.isNotBlank() && !own) {
        Entry("View $author", symbol = "Me") { close(); reader.user(author) }
        val downvoted = actions.has(CommentMark.DOWNVOTE, row)
        if (downvoted || row.optBoolean("canDownvote"))
            Handoff(actions, CommentMark.DOWNVOTE.effect(!downvoted), id, if (downvoted) "Take back your downvote" else "Downvote", "Downvote", sure = sure) { close(); actions.set(CommentMark.DOWNVOTE, row, !downvoted) }
        reader.preferences?.let { rules ->
            Entry("Mute $author", symbol = "Mute") {
                close(); reader.mutePerson(author)
            }
        }
        val flagged = actions.has(CommentMark.FLAG, row)
        if (flagged) Handoff(actions, Effect.UNFLAG_COMMENT, id, "Take back your flag", "Flag", sure = sure) { close(); actions.set(CommentMark.FLAG, row, false) }
        else if (row.optBoolean("canFlagComment") || reader.path != "/item?id=$id") Handoff(actions, Effect.FLAG_COMMENT, id, "Flag", "Flag", danger, sure = sure) {
            close()
            // The site's page is where it is decided then, so there is nothing to ask first.
            if (!Effect.FLAG_COMMENT.on) actions.set(CommentMark.FLAG, row, true) else reader.asking = Question("Flag this comment?", "For comments that break the guidelines.", "Flag", harmful = true) {
                actions.set(CommentMark.FLAG, row, true)
            }
        }
    }
    if (own) {
        if (row.optBoolean("canDelete")) {
            val (line, note) = actions.words("Check if it’s still there", "Delete", "Finish on Hacker News")
            Entry(line, note, symbol = "Delete", tint = danger) { close(); reader.site("/item?id=$id", actions.caution) }
        }
    }
}
