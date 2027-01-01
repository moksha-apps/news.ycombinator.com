package applet

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import kotlinx.coroutines.launch
import org.json.JSONObject

// The person's own place: who they are, who answered them, their lists and their drafts.

internal val Reader.personal get() = path == "@me" || path == "@replies" || path == "@drafts" || path.startsWith("@settings")

@Composable
internal fun ColumnScope.PersonalPages(reader: Reader, settings: Appearance, end: Dp) {
    val body = Modifier.weight(1f).fillMaxWidth()
    when (reader.path) {
        "@me" -> You(reader, body, end)
        "@replies" -> Replies(reader, body, end)
        "@drafts" -> Drafts(reader, body, end)
        else -> SettingsPages(reader, settings, body, end)
    }
}

@Composable
private fun ColumnScope.You(reader: Reader, body: Modifier, end: Dp) {
    val owner = reader.account
    val people = reader.people
    val checks = reader.activityChecks
    val context = LocalContext.current
    LaunchedEffect(owner) { people.read() }
    Bar(owner.ifEmpty { "You" }, big = true) { IconAction("Settings", "Settings") { reader.open("@settings") } }
    Status(reader)
    val drafts = remember(reader.path, owner, DraftIndex.changes) { reader.draftList(context, owner.ifEmpty { GUEST_AUTHOR }).entries().size }
    val known = owner.isNotEmpty()
    // Whoever is signed out, or not proven yet, has no lists of their own to open.
    LazyColumn(body.background(page), reader.scroll, PaddingValues(bottom = end + 24.dp)) {
        if (known) {
            item("who") {
                val mine = people.mine
                when {
                    mine != null -> Figures(mine, reader)
                    people.failed -> Note("Couldn’t read your profile.", symbol = "Offline") { Action("Try again", tone = Tone.PLAIN) { people.read(true) } }
                    else -> Loading { FigureBones() }
                }
                Action("Edit on Hacker News", Modifier.padding(start = Gutter, top = 10.dp, bottom = 10.dp), symbol = "Edit") { reader.site("/user?id=" + reader.account, "Change it here, then save it") }
            }
            item("conversation") {
                Heading("Conversation")
                val unseen = reader.newReplies
                Entry("Replies to you", if (unseen == 0) "" else "$unseen new since ${sinceDay(checks?.seen ?: 0)}", "Reply", accent, trail = {
                    if (unseen > 0) Label(grouped(unseen), 15f, Modifier.padding(end = Gutter), up, FontWeight.Bold)
                    else Box(Modifier.padding(end = 12.dp)) { Symbol("Next", muted, 18) }
                }) { reader.open("@replies") }
            }
            items(checks?.notices.orEmpty(), key = { "notice:" + it.row }) {
                Box(Modifier.animateItem(Motion.quick(), Motion.page(), Motion.quickOut())) { Entry(it.name, it.detail, it.symbol, arrow = true, action = it.open) }
            }
            if (!checks?.notices.isNullOrEmpty()) item("dismiss") {
                Action("Clear these", Modifier.padding(horizontal = 4.dp), Tone.PLAIN, small = true) { checks.clear() }
            }
            item("lists") {
                Column {
                    Entry("Submissions", symbol = "Stories", arrow = true) { reader.open("/submitted?id=$owner") }
                    Entry("Comments", symbol = "Discussion", arrow = true) { reader.open("/threads?id=$owner") }
                    Entry("Favorites", symbol = "Favorite", value = "Public", arrow = true) { reader.open("/favorites?id=$owner") }
                    Entry("Upvoted", symbol = "Vote", value = "Only you", arrow = true) { reader.open("/upvoted?id=$owner") }
                    Entry("Hidden stories", symbol = "Hide", arrow = true) { reader.open("/hidden?id=$owner") }
                }
            }
        } else if (reader.signedOut || reader.accountUnavailable) item("out") {
            Empty(Art.DUNES, if (reader.lapsed) "Hacker News signed you out" else "Reading without an account",
                "Sign in to vote, comment, submit and see your replies.") {
                Action("Sign in on news.ycombinator.com", tone = Tone.MAIN) { reader.signIn() }
            }
        } else item("waiting") { Loading { FigureBones(); repeat(5) { Bone(.4f, Modifier.padding(horizontal = Gutter, vertical = 17.dp), 16) } } }
        if (known || reader.signedOut && drafts > 0) item("drafts") {
            Entry("Drafts", symbol = "Guide", value = if (drafts > 0) "$drafts" else "", arrow = true) { reader.open("@drafts") }
        }
    }
}

/** Points, the year they joined, and what they say about themselves. */
@Composable
internal fun Figures(user: JSONObject, reader: Reader) = Column(Modifier.fillMaxWidth().padding(horizontal = Gutter).padding(top = 14.dp)) {
    val points = count(user.text("karma")).toIntOrNull()
    val year = Regex("(19|20)\\d\\d").find(user.text("created"))?.value
    Row(horizontalArrangement = Arrangement.spacedBy(28.dp)) {
        if (points != null) Figure(grouped(points), if (points == 1) "point" else "points")
        if (year != null) Figure(year, "joined")
    }
    val about = user.optJSONArray("about")
    if (about != null && about.length() > 0) Rich(about, reader, Modifier.fillMaxWidth().padding(top = 10.dp), 15.5f)
}

@Composable
private fun Figure(value: String, name: String) = Column {
    Label(value, 26f, weight = FontWeight.Bold, lines = 1, height = 1.2f)
    Label(name, 13.5f, color = muted, lines = 1)
}

@Composable
internal fun FigureBones() = Column(Modifier.padding(horizontal = Gutter).padding(top = 18.dp)) {
    Row(horizontalArrangement = Arrangement.spacedBy(28.dp)) { repeat(2) { BoneShape(62.dp, 40.dp) } }
    Spacer(Modifier.height(16.dp))
    Bone(1f, size = 16)
    Bone(.5f, size = 16)
}

private enum class Answers(val label: String) { ALL("All"), NEW("New"), OWN("Your comments") }

@Composable
private fun ColumnScope.Replies(reader: Reader, body: Modifier, end: Dp) {
    val owner = reader.account
    val checks = reader.activityChecks
    val answers = checks?.answers
    var show by remember { mutableStateOf(Answers.ALL) }
    // Rows stay marked as new for as long as this page is open, though they count as seen from now on.
    var mark by remember { mutableLongStateOf(Long.MAX_VALUE) }
    LaunchedEffect(owner) { checks?.readAnswers() }
    LaunchedEffect(answers) { if (answers != null) { val before = checks.look(owner); mark = minOf(mark, before) } }
    val fresh = answers.orEmpty().filter { it.second.optLong("publishedAt") > mark }
    Bar("Replies", detail = if (fresh.isEmpty()) "" else "${fresh.size} new", back = { reader.back() })
    Status(reader)
    val rows = when (show) { Answers.ALL -> answers; Answers.NEW -> answers?.let { fresh }; Answers.OWN -> answers?.let { checks.comments.map { it to it } } }
    val nobody = answers != null && answers.isEmpty() && checks.comments.isEmpty()
    if (!nobody && answers != null) Column(Modifier.background(page)) {
        Chips(Modifier.padding(vertical = 8.dp)) { for (part in Answers.entries) Chip(part.label, part == show) { show = part } }
        Divider()
    }
    Pull(checks?.busy == true && answers != null, body.background(page), { checks?.readAnswers(true) }) {
        LazyColumn(Modifier.fillMaxSize(), reader.scroll, PaddingValues(bottom = end + 24.dp)) {
            when {
                owner.isEmpty() -> item("account") { Middle {
                    Empty(Art.STILL, "Your replies need your account", "Sign in to see who answered you.") {
                        if (reader.signedOut) Action("Sign in", tone = Tone.MAIN) { reader.signIn() }
                    }
                } }
                rows == null -> if (checks?.failed == true) item("failed") { Middle {
                    Empty(Art.PEAK, "Hacker News didn’t answer", "Your replies are read from your own comments page there.") {
                        Action("Try again", tone = Tone.MAIN, symbol = "Refresh") { checks.readAnswers(true) }
                    }
                } } else item("loading") { Loading { repeat(5) { CommentBones(0) } } }
                rows.isEmpty() -> item("none") { Middle {
                    if (show == Answers.NEW) Empty(Art.STILL, "Nothing new", "You have seen every answer on your latest comments.")
                    else if (show == Answers.OWN) Empty(Art.STILL, "No comments yet", "What you write on Hacker News shows up here.")
                    else Empty(Art.STILL, "No replies yet", "When someone answers you, it shows up here.")
                } }
                else -> items(rows, key = { it.second.text("id") }) { (parent, reply) ->
                    Answer(parent.takeIf { it !== reply }, reply, reply.optLong("publishedAt") > mark && parent !== reply, reader,
                        Modifier.animateItem(Motion.quick(), Motion.page(), Motion.quickOut()))
                }
            }
            if (owner.isNotEmpty() && checks != null && !checks.enabled(owner, "threads") && rows != null) item("hear") {
                Note("Hear about replies while the applet is open?", symbol = "Alerts") {
                    Action("Choose", tone = Tone.PLAIN) { reader.open("@settings/replies") }
                }
            } else if (!rows.isNullOrEmpty()) item("reach") {
                Label("Hacker News lists your latest comments only, so older answers don’t show here.", 13.5f,
                    Modifier.padding(horizontal = Gutter, vertical = 14.dp), muted, height = 1.45f)
            }
        }
    }
}

/** An answer with the line it answers above it. Tapping goes to its place in the thread. */
@Composable
private fun Answer(parent: JSONObject?, reply: JSONObject, fresh: Boolean, reader: Reader, modifier: Modifier) {
    val id = reply.text("id")
    val story = reply.text("storyId")
    val open = { if (story.isEmpty()) reader.item(id) else reader.wholeThread(story, id) }
    Column(modifier.fillMaxWidth().background(if (fresh) palettes.current.tint else page).clickable(role = Role.Button, onClick = open)) {
        Row(Modifier.fillMaxWidth().padding(start = Gutter, end = 4.dp), Arrangement.spacedBy(7.dp), Alignment.CenterVertically) {
            Row(Modifier.weight(1f), Arrangement.spacedBy(7.dp), Alignment.CenterVertically) {
                Label(reply.text("author"), 14f, Modifier.weight(1f, false), weight = FontWeight.Bold, lines = 1)
                Label(ageOf(reply.optLong("publishedAt")), 13f, color = muted, lines = 1)
            }
            IconAction("More", "Comment options", muted) { reader.commentMenu = JSONObject(reply.toString()).put("canReply", parent != null) }
        }
        Column(Modifier.padding(start = Gutter, end = Gutter, bottom = 12.dp)) {
            if (parent != null) Label("You: " + parent.text("excerpt"), 14f, color = muted, lines = 1)
            Label(reply.text("excerpt"), 15.5f, Modifier.padding(top = 4.dp), lines = 5, height = 1.5f)
            val title = reply.text("title").ifEmpty { parent?.text("title").orEmpty() }
            if (title.isNotEmpty()) OnStory(title, Modifier.padding(top = 6.dp))
        }
        Divider()
    }
}

@Composable
internal fun OnStory(title: String, modifier: Modifier = Modifier) =
    Row(modifier.fillMaxWidth(), Arrangement.spacedBy(7.dp), Alignment.CenterVertically) {
        Symbol("Discussion", accent, 14)
        Label("on $title", 13f, Modifier.weight(1f), accent, FontWeight.Bold, 1)
    }

internal fun ageOf(seconds: Long): String {
    if (seconds <= 0) return ""
    val minutes = (System.currentTimeMillis() / 1000 - seconds).coerceAtLeast(0) / 60
    fun many(count: Long, name: String) = "$count $name" + if (count == 1L) "" else "s"
    return when {
        minutes < 60 -> "$minutes min"
        minutes < 24 * 60 -> "${minutes / 60}h"
        minutes < 30 * 24 * 60 -> many(minutes / (24 * 60), "day")
        minutes < 365 * 24 * 60 -> many(minutes / (30 * 24 * 60), "month")
        else -> many(minutes / (365 * 24 * 60), "year")
    }
}

@Composable
private fun ColumnScope.Drafts(reader: Reader, body: Modifier, end: Dp) {
    val context = LocalContext.current
    val owner = if (reader.signedOut && reader.account.isEmpty()) GUEST_AUTHOR else reader.account
    val account = reader.account
    val index = remember(owner) { reader.draftList(context, owner) }
    val names = remember(owner, DraftIndex.changes) { if (owner.isEmpty()) emptyList() else index.entries().sortedDescending() }
    val care = rememberCare(reader, index.takeIf { owner.isNotEmpty() })
    LaunchedEffect(care, care.state) {
        // An earlier version could store a post without its name. There is one per person, so it can be looked up here.
        if (care.state == DraftIndex.Mended.YES && "post" !in index.entries()) reader.draft(owner, "post", index).load()
    }
    Bar("Drafts", detail = if (names.isEmpty()) "" else "Kept on this phone", back = { reader.back() })
    Status(reader)
    LazyColumn(body.background(page), reader.scroll, PaddingValues(bottom = end + 24.dp)) {
        // It is always there, so the list keeps its top when the storage answers after the first rows are shown.
        item("incomplete") {
            Box(Modifier.fillMaxWidth().heightIn(min = 1.dp)) {
                Damage(care, "The list of your drafts is damaged, so some may be missing here. Their words are still on this phone. Repairing it keeps a copy of the damaged list.",
                    "The list of your drafts can’t be read, so some may be missing here. Their words are still on this phone.",
                    "The list of your drafts is damaged, and there is no room to keep a copy of it. So it wasn’t repaired, and some drafts may be missing here. Their words are still on this phone.")
            }
        }
        items(names, key = { it }) { name ->
            val draft = remember(owner, name) { reader.draft(owner, name, index) }
            LaunchedEffect(draft) { draft.load() }
            val value = draft.value
            // The name of an empty draft goes once the list can be written again.
            if (care.wrong && draft.ready && !draft.kept && draft.leaving == null) return@items
            // Without words the row stands for an attempt that may have reached the site. Only its page can close it.
            val leaving = draft.leaving
            val shown = leaving ?: if (draft.words) value else draft.sent ?: value
            val words = listOf("title", "text", "url").map { shown.text(it).trim() }.filter { it.isNotEmpty() }
            Column(Modifier.animateItem(Motion.quick(), Motion.page(), Motion.quickOut())) {
                val post = name == "post"
                val title = when {
                    post -> if (draft.words || leaving != null) "Unfinished post" else "Your last post"
                    draft.replyTarget == ReplyTarget.COMMENT && draft.whom.isNotEmpty() -> "Reply to ${draft.whom}"
                    else -> draft.replyTarget.title
                }
                Row(Modifier.fillMaxWidth().clickable(role = Role.Button, onClickLabel = "Go on writing") { reader.open("@$name") }
                    .padding(start = Gutter, end = 4.dp, top = 12.dp, bottom = 12.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                    Symbol(if (post) "Guide" else "Reply", muted, 20)
                    Column(Modifier.weight(1f)) {
                        Label(title, 15.5f, weight = FontWeight.Medium, lines = 1)
                        if (leaving != null && draft.overdue) Leaving(draft)
                        else if (leaving == null && draft.failure.isNotEmpty()) Label(draft.failure, 14f, color = danger)
                        else if (!draft.ready) Bone(.7f, size = 14)
                        else {
                            Label(words.joinToString(" "), 14f, color = muted, lines = 2, height = 1.45f)
                            if (draft.sent != null || draft.unknown) Label("May have been sent. Open it to check.", 13.5f, Modifier.padding(top = 2.dp), color = accent, height = 1.45f)
                        }
                    }
                    if (draft.words && leaving == null) IconAction("Delete", "Delete this draft", muted, enabled = draft.ready && !draft.conflict) {
                        val before = draft.value
                        reader.foreground()?.launch {
                            val done = draft.discarded { if (reader.account == account) reader.say("This phone is slow to answer. We’ll say when it is gone.") }
                            val same = reader.account == account
                            if (!done) return@launch if (same) reader.say("Couldn’t delete it, so it is still here.") else Unit
                            if (same) reader.thrownAway(owner, name, index, before)
                        }
                    }
                }
                Divider()
            }
        }
        if (names.isEmpty() && care.state == DraftIndex.Mended.YES) item("none") {
            Middle {
                // What was damaged once may have lost a name, and then nothing here can tell.
                if (care.repaired) Empty(Art.STILL, "No drafts listed", "Your list of drafts was damaged before, so a reply may be missing here. To look for one, open Reply on the same comment.")
                else Empty(Art.STILL, "No drafts", "Anything you start and leave is kept here.")
            }
        }
    }
}
