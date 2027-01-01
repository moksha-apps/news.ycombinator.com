package applet

import androidx.compose.animation.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import org.json.JSONArray
import org.json.JSONObject

private const val TWO_WEEKS = 14 * 86_400

private val Reader.head get() = detail?.optJSONObject("head")
/** The story this thread is about, as soon as anything of it is known. */
internal val Reader.threadStory get() = head?.optJSONObject("story") ?: openingStory.takeIf { detail == null }
internal val Reader.onComment get() = head?.optJSONObject("comment") != null
/** The page has the site's own form for a comment. A closed thread has none. */
internal val Reader.takesReplies get() = head?.optBoolean("canComment") == true
/** The site said that it takes no more comments. Before the account is checked it has said nothing yet. */
internal val Reader.closedThread get() = head?.opt("canComment") == false
private val JSONObject.isJob get() = text("submitter").isEmpty() && text("score").isEmpty() && text("comments").isEmpty()

/** Opens the writing page, or says first that an account is needed. */
internal fun Reader.answer(id: String) { if (signedOut) needs = "comment" else open("@reply:$id") }

// ---- The bar --------------------------------------------------------------

@Composable
internal fun ThreadBar(reader: Reader) {
    val filter = reader.threadFilter
    val back: () -> Unit = { if (!reader.back()) reader.tab(reader.home) }
    if (reader.onBoard) return HiringBar(reader, back)
    AnimatedContent(filter.open && !filter.jobs, transitionSpec = {
        fadeIn(Motion.quick()) togetherWith fadeOut(Motion.quickOut())
    }, label = "thread bar") { finding ->
        if (finding) return@AnimatedContent Finder(reader)
        val story = reader.threadStory
        val comment = reader.head?.optJSONObject("comment")
        val title = when {
            isJobPost(comment) -> jobTitle(comment!!)
            comment != null -> "Comment"
            reader.head != null && story == null -> "Item"
            story == null -> if (reader.failure.isEmpty()) "Comments" else "Discussion"
            story.isJob -> "Job"
            else -> plural(count(story.text("comments")).toIntOrNull() ?: 0, "comment")
        }
        Bar(title, detail = comment?.optJSONObject("onStory")?.text("title").orEmpty(), back = back) {
            if (story?.isJob == true) IconAction("Share", "Share") { reader.sharing = story }
            else if (comment != null && isJobPost(comment)) {
                val post = jobAsStory(comment)
                val saved = reader.library.has(post.text("id"))
                IconAction("Share", "Share") { reader.sharing = post }
                IconAction("Saved", if (saved) "Saved, change categories" else "Save", if (saved) accent else ink, filled = saved) { reader.keep(post) }
                IconAction("More", "Comment options") { reader.commentMenu = comment }
            }
            else {
                if (reader.rows.orEmpty().isNotEmpty()) IconAction("Search", "Search this thread") { filter.open = true }
                if (reader.isHiring) IconAction("Job", "Show the posts as a list") { filter.closeSearch(); filter.jobs = true; reader.scroll.requestScrollToItem(0) }
                if (story != null) IconAction("More", "Story options") { reader.storyMenu = story }
                else if (comment != null) IconAction("More", "Comment options") { reader.commentMenu = comment }
            }
        }
    }
}

/** Search inside the thread. The whole thread is read while someone types, so nothing is missed quietly. */
@Composable
private fun Finder(reader: Reader) {
    val filter = reader.threadFilter
    val caret = rememberCaret()
    LaunchedEffect(Unit) { caret.take() }
    val asking = filter.term.isNotBlank()
    if (asking) LaunchedEffect(reader.partsLoaded, reader.parts) { reader.loadNextPart() }
    val matches by remember(reader) { derivedStateOf {
        if (reader.threadFilter.term.isBlank()) emptyList() else reader.rows?.let(reader::displayedRows).orEmpty()
    } }
    fun step(by: Int) {
        if (matches.isEmpty()) return
        filter.at = Math.floorMod(filter.at + by, matches.size)
        reader.pointAt(matches[filter.at].text("id"))
    }
    LaunchedEffect(filter.term) {
        filter.at = 0
        reader.pointed = matches.firstOrNull()?.text("id").orEmpty()
    }
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(start = 4.dp, end = Gutter), verticalAlignment = Alignment.CenterVertically) {
            IconAction("Back", "Close search") { filter.closeSearch(); reader.pointed = "" }
            Input(filter.term, "Search this thread", Modifier.weight(1f).padding(start = 4.dp).caret(caret), "Search",
                submit = { step(1) }) { filter.term = fitting(filter.term, it, 150) }
        }
        Divider()
        Reveal(asking && matches.isNotEmpty()) {
            Column {
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(start = Gutter, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Label("${filter.at + 1} of ${matches.size.coerceAtLeast(1)}", 13.5f,
                        Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite }, muted, FontWeight.Medium)
                    IconAction("Up", "Match before") { step(-1) }
                    IconAction("Down", "Next match") { step(1) }
                }
                Divider()
            }
        }
        val detail = reader.detail
        val read = reader.rows.orEmpty().size
        val rest = detail?.optJSONObject("rest")?.optInt("count") ?: 0
        val part = when {
            reader.previewAge != null -> "Looking through the copy kept on this phone."
            detail != null && reader.partsLoaded < detail.optInt("parts").coerceIn(1, 12) ->
                "Looked through $read of ${detail.optInt("total").coerceAtLeast(read)} comments so far."
            rest > 0 -> "$rest more comments are only on Hacker News."
            else -> ""
        }
        Reveal(asking && part.isNotEmpty()) { Note(part) }
    }
}

// ---- Above the comments ---------------------------------------------------

@Composable
fun Detail(value: JSONObject, reader: Reader) {
    val head = value.optJSONObject("head")
    if (head == null) {
        val parts = value.optJSONArray("parts") ?: return
        val page = reader.route
        if (parts.length() == 0) return Empty(Art.STILL, "This page couldn’t be read here", "Hacker News still has it.") {
            Action("Open the original page", tone = Tone.MAIN) { reader.site(page) }
        }
        return Rich(parts, reader, Modifier.fillMaxWidth().padding(Gutter))
    }
    val story = head.optJSONObject("story")
    val comment = head.optJSONObject("comment")
    Column(Modifier.fillMaxWidth()) {
        if (story != null) {
            Head(story, head, reader)
            if (!story.isJob) CountRow(story, reader)
        } else if (isJobPost(comment)) JobHead(comment!!, reader)
        else if (comment != null) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp)) {
                val parent = comment.text("parent")
                val whole = comment.optJSONObject("onStory")?.text("id").orEmpty()
                if (parent.isNotEmpty() || whole.isNotEmpty())
                    Action("Parent", tone = Tone.PLAIN, symbol = "Up", small = true) { reader.item(parent.ifEmpty { whole }) }
                if (whole.isNotEmpty()) Action("Whole thread", tone = Tone.PLAIN, symbol = "Stories", small = true) {
                    reader.wholeThread(whole, comment.text("id"))
                }
            }
            Divider()
            Comment(comment, reader, head = true)
        }
    }
}

/** The story at the top of its discussion. [head] is null while only its row in the list is known. */
@Composable
fun Head(story: JSONObject, head: JSONObject?, reader: Reader) {
    if (story.isJob && head != null) return Job(story, head, reader)
    val killed = story.text("killed").isNotEmpty()
    val closed = head?.opt("canComment") == false
    Column(Modifier.fillMaxWidth().background(card).padding(top = 4.dp)) {
        Column(Modifier.padding(horizontal = Gutter)) {
            Label(story.text("title"), 21f, Modifier.semantics { heading() }, weight = FontWeight.Bold, height = 1.25f)
            val site = story.text("domain")
            if (story.text("articleUrl").isNotEmpty()) Row(Modifier.fillMaxWidth().heightIn(min = 44.dp).clip(Corner)
                .clickable(role = Role.Button, onClickLabel = "Open the page") { reader.article(story) },
                Arrangement.spacedBy(7.dp), Alignment.CenterVertically) {
                Symbol("Link", accent, 16)
                Label(site.ifEmpty { "Open the page" }, 14f, color = accent, weight = FontWeight.Medium, lines = 1)
            }
            val text = head?.optJSONArray("text")
            if (text != null && text.length() > 0) Rich(text, reader, Modifier.fillMaxWidth().padding(top = 6.dp), 15.5f, 1.55f)
            Writer(story, reader)
            head?.optJSONArray("poll")?.let { Poll(it, reader) }
        }
        FlowRow(Modifier.fillMaxWidth().padding(start = Gutter, end = 6.dp, bottom = 12.dp), Arrangement.spacedBy(8.dp), Arrangement.spacedBy(4.dp),
            itemVerticalAlignment = Alignment.CenterVertically) {
            val vote = reader.actions.voteOf(story)
            val points = vote.score?.let(::grouped).orEmpty()
            Personal(vote.on || vote.act == null, plain = { Action(points.ifEmpty { "Vote" }, symbol = "Vote", small = true, enabled = !killed) {} }) {
                Action(points.ifEmpty { "Vote" }, tone = if (vote.on) Tone.MAIN else Tone.SOFT, symbol = "Vote", small = true, sure = vote.known,
                    enabled = vote.act != null && !killed,
                    description = vote.spoken + if (points.isEmpty()) "" else ", " + plural(vote.score!!, "point")) { vote.act?.invoke() }
            }
            val saved = reader.library.has(story.text("id"))
            Action(if (saved) "Saved" else "Save", tone = if (saved) Tone.MAIN else Tone.SOFT, symbol = "Saved", small = true) { reader.keep(story) }
            Action("Reply", symbol = "Reply", small = true, enabled = head != null && !closed) { reader.answer(story.text("id")) }
            IconAction("Share") { reader.sharing = story }
        }
        Spacer(Modifier.fillMaxWidth().height(1.dp).background(edge))
    }
    // The reply status arrives after the story. Keep it below the controls a reader can already tap.
    if (closed) Note(when {
        killed -> "Readers flagged this story. New votes and replies are off."
        System.currentTimeMillis() / 1000 - story.optLong("publishedAt", Long.MAX_VALUE) > TWO_WEEKS ->
            "This thread is older than two weeks, so replies are closed."
        else -> "Replies are closed on this thread."
    }, symbol = if (killed) "Flag" else "Lock")
}

@Composable
private fun Writer(story: JSONObject, reader: Reader) {
    val author = story.text("submitter")
    val line = buildAnnotatedString {
        if (author.isNotEmpty()) { append("by "); withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(author) } }
        val age = ageInSentence(story.text("age"))
        if (age.isNotEmpty()) append((if (author.isEmpty()) "" else " · ") + age)
    }
    if (line.isEmpty()) return Spacer(Modifier.height(10.dp))
    Row(Modifier.heightIn(min = 44.dp).clip(Corner).clickable(author.isNotEmpty(), "Open $author", Role.Button) { reader.user(author) },
        verticalAlignment = Alignment.CenterVertically) {
        BasicTextLine(line)
    }
}

@Composable
private fun BasicTextLine(text: AnnotatedString) = androidx.compose.foundation.text.BasicText(text,
    style = TextStyle(muted, androidx.compose.ui.unit.TextUnit(13.5f, androidx.compose.ui.unit.TextUnitType.Sp), fontFamily = Rounded))

@Composable
private fun Poll(choices: JSONArray, reader: Reader) {
    val poll = reader.threadStory?.text("id").orEmpty()
    Column(Modifier.fillMaxWidth().padding(bottom = 12.dp), Arrangement.spacedBy(8.dp)) {
        for (index in 0 until choices.length()) {
            val option = choices.getJSONObject(index)
            val on = option.optBoolean("voted")
            Personal(on, plain = { Choice(option, false, false) {} }) {
                Choice(option, on, poll.isNotEmpty(), reader.actions.words(Effect.CHOOSE, poll, "Vote on Hacker News", sure = reader.threadStory?.let(reader.actions::proven) == true).first) { reader.actions.choose(poll) }
            }
        }
        Label("Voting opens this poll on Hacker News.", 13f, color = muted)
    }
}

@Composable
private fun Choice(option: JSONObject, on: Boolean, enabled: Boolean, label: String = "", choose: () -> Unit) {
    val sure = option.has("voted")
    val tint = shade(if (on) up else muted, sure)
    val rim = shade(if (on) up else edge, sure)
    val fill = if (palettes.current.dark) card else androidx.compose.ui.graphics.Color.White
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(Corner).background(fill).border(1.dp, rim, Corner)
        .opener().clickable(enabled, role = Role.Button, onClickLabel = label, onClick = choose)
        .semantics { if (sure) selected = on }.padding(horizontal = 14.dp, vertical = 8.dp),
        Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Symbol("Vote", tint, 18)
        Label(option.text("text"), 15f, Modifier.weight(1f), weight = FontWeight.Medium)
        count(option.text("score")).toIntOrNull()?.let { Rolling(it, plural(it, "point"), 13.5f, tint, FontWeight.Normal) }
    }
}

@Composable
private fun Job(story: JSONObject, head: JSONObject, reader: Reader) {
    Column(Modifier.fillMaxWidth().padding(horizontal = Gutter).padding(top = 10.dp, bottom = 24.dp)) {
        Label(story.text("title"), 22f, Modifier.semantics { heading() }, weight = FontWeight.Bold, height = 1.25f)
        Label(listOf(story.text("domain"), ageInSentence(story.text("age"))).filter { it.isNotEmpty() }.joinToString(" · "), 13.5f, Modifier.padding(top = 6.dp), muted)
        Rich(head.optJSONArray("text"), reader, Modifier.fillMaxWidth().padding(top = 14.dp), 16f, 1.55f)
        Spacer(Modifier.height(14.dp))
        if (story.text("articleUrl").isNotEmpty())
            Action("Open the job page", Modifier.fillMaxWidth().padding(bottom = 8.dp), Tone.MAIN, "Website") { reader.article(story) }
        val saved = reader.library.has(story.text("id"))
        Action(if (saved) "Saved" else "Save", Modifier.fillMaxWidth(), symbol = "Saved") { reader.keep(story) }
        Label("Job posts don’t take votes or comments.", 13.5f, Modifier.padding(top = 14.dp), muted)
    }
}

/** The address of any page of a thread but its first. */
private val later = Regex("[?&]p=0*([2-9]|1\\d)")

@Composable
private fun CountRow(story: JSONObject, reader: Reader) {
    val rows = reader.rows.orEmpty()
    if (rows.isEmpty()) return
    val tops = remember(rows) { rows.filter { it.optInt("depth") == 0 } }
    val folded = tops.isNotEmpty() && tops.all(reader::folded)
    val fresh = rows.count(reader.threadFilter::fresh)
    // The folded ones are only part of them until the whole thread is here. How many it has is known only when it fits on one page.
    val ends = reader.detail?.let { it.isNull("rest") && it.isNull("more") && it.optInt("tops") > 0 } == true
    val whole = if (ends) reader.detail?.optInt("tops") ?: 0 else 0
    val loaded = reader.detail?.let { reader.partsLoaded >= it.optInt("parts") } == true
    val folds = plural(tops.size, "top comment").let {
        when {
            !ends -> "$it so far"
            // The last page says nothing about the ones before it.
            later.containsMatchIn(reader.path) -> if (loaded) "$it on this page" else "$it so far"
            loaded -> it
            whole > tops.size -> "${tops.size} of " + plural(whole, "top comment")
            else -> "$it so far"
        }
    }
    val total = maxOf(count(story.text("comments")).toIntOrNull() ?: 0, rows.size)
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(start = Gutter, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Label(if (folded) folds else plural(total, "comment") + if (fresh > 0) " · $fresh new" else "",
            13.5f, Modifier.weight(1f), muted, FontWeight.Medium)
        Action(if (folded) "Unfold all" else "Fold all", tone = Tone.PLAIN, small = true) {
            for (row in if (folded) rows.filter(reader::folded) else tops) reader.fold(row.text("id"), !folded)
        }
    }
}

/** Folded comments stay folded the next time the thread is opened on this phone. */
@Composable
internal fun Folds(reader: Reader) = LaunchedEffect(reader) {
    var last = ""
    snapshotFlow { (if (reader.route == "/item" && reader.rows != null) reader.path.substringAfter("id=").substringBefore('&') else "") to
        reader.collapsed.keys.toSet() }.collect { (thread, folded) ->
        val rules = reader.preferences
        if (thread.isEmpty() || rules == null) { last = ""; return@collect }
        if (thread == last) rules.fold(thread, folded)
        else {
            last = thread
            if (folded.isEmpty()) for (id in rules.folds(thread)) reader.collapsed[id] = true
        }
    }
}

// ---- After the comments ---------------------------------------------------

@Composable
fun ThreadFooter(reader: Reader) {
    val detail = reader.detail ?: return
    if (reader.rows == null) return
    val total = detail.optInt("parts").coerceIn(1, 12)
    val wide = Modifier.fillMaxWidth().padding(Gutter)
    if (reader.onBoard && reader.partsLoaded >= total) return HiringEnd(reader)
    if (reader.partsLoaded < minOf(total, reader.parts)) {
        if (reader.failure.isNotEmpty()) Action("Try again", wide) { reader.refresh() }
        else if (reader.previewAge == null) Column { CommentBones(0); CommentBones(1) }
    } else if (reader.parts < total) {
        Action("Show more comments", wide) { reader.loadNextPart() }
        Label("${grouped(reader.rows.orEmpty().size)} of ${grouped(detail.optInt("total"))} shown", 13f,
            Modifier.fillMaxWidth().padding(bottom = 8.dp), muted, align = androidx.compose.ui.text.style.TextAlign.Center)
    } else detail.optJSONObject("rest")?.let { rest ->
        Action("Read " + rest.optInt("count") + " more on Hacker News", wide, symbol = "Website") { reader.showRest(rest.text("after")) }
    }
}

/** Nothing under the head: no comments yet, no match, or no such item. */
@Composable
internal fun NothingSaid(reader: Reader) {
    val filter = reader.threadFilter
    val head = reader.detail?.optJSONObject("head")
    when {
        reader.rows.orEmpty().isNotEmpty() && filter.term.isNotBlank() -> Empty(Art.STILL, "Not in this thread",
            "Nobody here has said “${filter.term.trim()}”.") {
            Action("Search all of Hacker News") { reader.findStories(filter.term.trim()) }
        }
        reader.rows.orEmpty().isNotEmpty() -> Empty(Art.STILL, "Nothing to show here", "People you muted wrote every comment on this page.") {
            Action("Look at the mute list") { reader.open("@settings/muted") }
        }
        head?.optJSONObject("story") == null && head?.optJSONObject("comment") == null ->
            Empty(Art.STILL, "There’s nothing here", "This item was deleted, or the link has a wrong number.") {
                val id = reader.path.substringAfter("id=").substringBefore('&')
                if (reader.library.has(id)) Action("Read your saved copy") { reader.open("@saved-copy/$id") }
                Action("Back to stories", tone = Tone.MAIN) { reader.tab(reader.home) }
            }
        head.optJSONObject("story")?.isJob == true -> Unit
        reader.onComment -> Label("Nobody has replied yet.", 14f, Modifier.padding(Gutter), muted)
        reader.closedThread -> Label("No comments.", 14f, Modifier.padding(Gutter), muted)
        else -> Empty(Art.STILL, "Nobody has said anything yet", "Read it first, then be the one who starts well.", tone = 2) {
            Action("Add a comment", tone = Tone.MAIN) { reader.answer(reader.path.substringAfter("id=").substringBefore('&')) }
        }
    }
}

// ---- Order ----------------------------------------------------------------

@Composable
internal fun OrderSheet(reader: Reader) = Sheet(if (reader.ordering) reader.threadFilter else null, { reader.ordering = false }, reader.orders::tap) { filter ->
    fun choose(newest: Boolean, fresh: Boolean) {
        filter.newest = newest
        filter.freshFirst = fresh
        reader.ordering = false
        reader.scroll.requestScrollToItem(0)
    }
    SheetTitle("Order of comments")
    Entry("As on Hacker News", chosen = !filter.newest && !filter.freshFirst) { choose(false, false) }
    Entry("Newest first", chosen = filter.newest) { choose(true, false) }
    val before = (filter.since ?: 0) > 0
    Entry("New since my last visit", if (before) "" else "This is your first visit", chosen = filter.freshFirst, enabled = before) { choose(false, true) }
}
