package applet

import android.net.Uri
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.*
import org.json.JSONObject

// Submitting a link or a question, and what happens to a link shared from another app.

private const val TITLE_LIMIT = 80

@Composable
internal fun ColumnScope.SubmitPage(reader: Reader, end: Dp) {
    val posting = reader.posting
    val guest = reader.signedOut && reader.account.isEmpty()
    val owner = if (guest) GUEST_AUTHOR else reader.account
    if (owner.isEmpty()) {
        Bar("Submit", back = { reader.back() }, close = true)
        Status(reader)
        return when {
            posting.busy || posting.coming -> Working(true, rail = false)
            // What happened to a post is said only to the one who wrote it.
            posting.waiting -> Alone {
                Empty(Art.ARCH, "Who is signed in?", "This page of Hacker News doesn’t say. What you wrote is kept on this phone.") {
                    Action("Check the account", tone = Tone.MAIN) { posting.write() }
                    Action("Open Hacker News") { posting.reopen() }
                }
            }
            reader.accountUnavailable -> SignInFirst(reader, "/login?goto=submit")
            reader.failure.isNotEmpty() -> Alone { Empty(Art.PEAK, "Couldn’t reach Hacker News", "What you wrote is kept.") {
                Action("Try again", tone = Tone.MAIN, symbol = "Refresh") { reader.retryAccount(); reader.open("@post", false) }
            } }
            else -> WritingBones(true)
        }
    }
    Writing(reader, owner, "post") { editor, _ -> PostForm(reader, editor, guest, owner, end) }
}

@Composable
private fun ColumnScope.PostForm(reader: Reader, editor: Draft, guest: Boolean, owner: String, end: Dp) {
    val posting = reader.posting
    val title = editor.shown.text("title")
    val url = editor.shown.text("url")
    val text = editor.shown.text("text")
    // From the tap that throws the words away until storage has answered, nothing here can be written or sent.
    val open = editor.leaving == null
    val broken = url.isNotBlank() && articleUri(url.trim()) == null
    val over = title.trim().length - TITLE_LIMIT
    val ready = open && title.isNotBlank() && over <= 0 && !broken && (guest || posting.open)
    val offered = title.isNotEmpty() && remember { editor.shared } == title
    val context = LocalContext.current
    fun send(anyway: Boolean = false) {
        if (guest) reader.needs = "submit" else posting.submit(editor, anyway, context::copyPrivately)
    }
    LaunchedEffect(editor, posting.stage, editor.sent != null) { if (!guest) posting.resume(editor, context::copyPrivately) }
    KeepDraft(reader, editor, "post", open && listOf(title, url, text).any { it.isNotBlank() } && !posting.busy, "Keep this for later?", "Submit")
    Bar("Submit", back = { reader.back() }, close = true) {
        Action(when (posting.stage) {
            Posting.Stage.CHECKING, Posting.Stage.LOOKING -> "Checking…"
            Posting.Stage.OPENING -> "Opening…"
            // The full name of the site leaves no room for the title in large text. The line under the form has it.
            else -> if (guest) "Submit" else if (LocalDensity.current.fontScale > 1.3f) "Finish on site" else "Finish on Hacker News"
        }, Modifier.padding(end = 12.dp), Tone.MAIN, enabled = ready, small = true) { send() }
    }
    // What a post came to has its own words here. Everything else is said the usual way.
    if (posting.stage == Posting.Stage.WRITING || reader.actions.blocked && !posting.busy && !posting.asks) Status(reader)
    Notice(posting.stage == Posting.Stage.FAILED, "Hacker News was not opened, and nothing was sent as $owner. Your post is safe here. Try again.", "Warning")
    Notice(posting.stage == Posting.Stage.UNSURE, "It may have been sent as $owner, and we couldn’t tell from your submissions. Look before you send it again.", "Warning") {
        Action("Check again", tone = Tone.PLAIN, small = true) { posting.look() }
        Action("Your submissions", tone = Tone.PLAIN, small = true, enabled = posting.mayFinish) { reader.reviewContributions(owner) }
        Action("It was posted", tone = Tone.PLAIN, small = true) { posting.answer(true) }
        Action("It wasn’t posted", tone = Tone.PLAIN, small = true) { posting.answer(false) }
    }
    Notice(posting.stage == Posting.Stage.UNLISTED,
        "It isn’t among the submissions of $owner. If someone posted the link before you, Hacker News may have counted yours as an upvote.") {
        Action("Check again", tone = Tone.PLAIN, small = true) { posting.look() }
        Action("Your submissions", tone = Tone.PLAIN, small = true, enabled = posting.mayFinish) { reader.reviewContributions(owner) }
        Action("It was posted", tone = Tone.PLAIN, small = true) { posting.answer(true) }
        Action("It wasn’t posted", tone = Tone.PLAIN, small = true) { posting.answer(false) }
    }
    LazyColumn(Modifier.weight(1f).fillMaxWidth().background(page), contentPadding = PaddingValues(Gutter, 14.dp, Gutter, 24.dp + end)) {
        item("link") {
            Field("Link", help = if (url.isEmpty()) "Leave empty to ask a question" else "", error = if (broken) "Use a full link that starts with https://" else "") {
                Input(url, "https://", Modifier.fillMaxWidth(), error = broken, enabled = open,
                    keyboard = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next, autoCorrectEnabled = false)) {
                    editor.edit("url", fitting(url, it, 2048))
                }
            }
        }
        item("title") {
            val words = if (open && title.isBlank() && !broken) remember(url) { suggestTitle(url) } else null
            Field("Title", Modifier.padding(top = 14.dp), count = if (title.isEmpty()) "" else "${title.trim().length}/$TITLE_LIMIT",
                help = if (offered) "Filled in from the page. Change it if it shouts." else "",
                error = if (over > 0) "$TITLE_LIMIT characters at most. Cut $over." else "", over = over > 0) {
                Input(title, "", Modifier.fillMaxWidth(), error = over > 0, enabled = open) { editor.edit("title", fitting(title, it.replace('\n', ' '), 500)) }
            }
            Reveal(words != null) {
                if (words != null) Action("Use “$words”", tone = Tone.PLAIN, small = true) { editor.edit("title", words) }
            }
        }
        item("text") {
            Field("Text", Modifier.padding(top = 14.dp)) {
                Area(text, "Optional", Modifier.fillMaxWidth(), least = 130.dp, enabled = open) { editor.edit("text", fitting(text, it, 10000)) }
            }
            Reveal(!guest) {
                Label("You send it on Hacker News’s own page. The link and title are filled in there" +
                    (if (text.isBlank()) "." else ", and your text is copied so you can paste it."), 13f,
                    Modifier.padding(top = 10.dp), muted, height = 1.45f)
            }
        }
        item("rules") {
            Action("What belongs here", Modifier.padding(top = 24.dp).offset(x = (-10).dp), Tone.PLAIN, "Info", small = true) {
                reader.guide("/newsguidelines.html")
            }
        }
    }
    Sheet(posting.twin.takeIf { open }, { posting.twin = null }, posting.twins::tap) { story ->
        SheetTitle("Someone posted this already")
        Column(Modifier.padding(horizontal = Gutter, vertical = 14.dp), Arrangement.spacedBy(8.dp)) {
            val comments = count(story.text("comments")).toIntOrNull() ?: 0
            Label("This link went up " + ageOf(story.optLong("publishedAt")) + " ago and has " + plural(comments, "comment") +
                ". Submitting it now may only count as an upvote for that post.", 15.5f, Modifier.padding(bottom = 6.dp), height = 1.5f)
            Action("Open that thread", Modifier.fillMaxWidth(), Tone.MAIN) { posting.twin = null; reader.item(story.text("id")) }
            Action("Go on anyway", Modifier.fillMaxWidth()) { send(true) }
        }
    }
}

// ---- Shared from another app ------------------------------------------------

/** Asks what to do with a shared link. Nothing is written or saved before the answer. */
@Composable
internal fun SharedSheet(reader: Reader) = Sheet(reader.sharedPost, { reader.sharedPost = null }, reader.sharedPosts::tap) { shared ->
    val name = shared.title.ifEmpty { suggestTitle(shared.url) ?: shared.url }
    SheetTitle("Submit to Hacker News")
    Row(Modifier.fillMaxWidth().padding(horizontal = Gutter, vertical = 12.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Picture(Art.STRATA, shared.url, Modifier.size(56.dp).clip(Corner))
        Column(Modifier.weight(1f)) {
            Label(name, 15.5f, weight = FontWeight.Medium, lines = 2)
            Label(Uri.parse(shared.url).host.orEmpty().removePrefix("www."), 13.5f, color = muted, lines = 1)
        }
    }
    Divider()
    val context = LocalContext.current
    val owner = if (reader.signedOut && reader.account.isEmpty()) GUEST_AUTHOR else reader.account
    Column(Modifier.padding(horizontal = Gutter, vertical = 8.dp), Arrangement.spacedBy(8.dp)) {
        Action("Submit this link", Modifier.fillMaxWidth(), Tone.MAIN, enabled = owner.isNotEmpty()) {
            reader.sharedPost = null
            reader.beginPost(shared, owner, reader.draftList(context, owner))
        }
        Action("See if it’s been posted", Modifier.fillMaxWidth()) { reader.sharedPost = null; reader.findStories(shared.url) }
        Action("Just save it", Modifier.fillMaxWidth(), Tone.PLAIN) { reader.sharedPost = null; reader.posting.saveShared(shared.url) }
    }
}

/** Puts a shared link in the post draft. Words that are already there are only replaced after a question. */
private fun Reader.beginPost(shared: SharedPost, owner: String, index: DraftIndex) {
    val by = pressed()
    posting.with { fillPost(shared, owner, index, by) }
}

private suspend fun Reader.fillPost(shared: SharedPost, owner: String, index: DraftIndex, by: Tap?) {
    // A guest has a draft of their own, and so has everyone who signs in.
    fun here() = (if (signedOut && account.isEmpty()) GUEST_AUTHOR else account) == owner
    val editor = draft(owner, "post", index)
    editor.load()
    val old = editor.value
    val then = editor.edits
    fun fill(from: JSONObject) {
        if (!here()) return
        if (editor.edits != then) return beginPost(shared, owner, index)
        val titled = from.text("title").isBlank() && shared.title.isNotEmpty()
        editor.restore(JSONObject(from.toString()).apply {
            if (text("url").isBlank()) put("url", shared.url)
            if (titled) put("title", shared.title)
        })
        if (titled) editor.shared = shared.title
        if (path != "@post") open("@post")
    }
    val written = listOf("title", "url", "text").filter { old.text(it).isNotBlank() }
    when {
        !here() -> Unit
        !editor.ready || editor.conflict -> if (editor.conflict) open("@post") else say("Couldn’t open your draft. Try again.")
        written.isEmpty() || exactLink(old.text("url"), shared.url) -> fill(old)
        else -> questions.open(Question("Replace your draft?", "You already started a post: " + old.text(written.first()).trim().take(80),
            "Replace it", "Cancel", harmful = true, other = "Open my draft", owner = owner.takeIf { it != GUEST_AUTHOR }.orEmpty(),
            otherwise = { if (here() && path != "@post") open("@post") }) { fill(JSONObject()) }, by)
    }
}

@Composable
internal fun RepliesSheet(reader: Reader) = Sheet(if (reader.offerReplies) reader.activityChecks else null, { reader.offerReplies = false }, { null }) { checks ->
    SheetTitle("Hear about replies?")
    Column(Modifier.padding(horizontal = Gutter, vertical = 14.dp), Arrangement.spacedBy(8.dp)) {
        Label("Hacker News never tells you when someone answers. This applet can check once an hour while it is open.", 15.5f,
            Modifier.padding(bottom = 8.dp), height = 1.5f)
        Action("Turn on", Modifier.fillMaxWidth(), Tone.MAIN) {
            checks.configure(reader.account, "threads", true)
            reader.offerReplies = false
            reader.say("You’ll hear about replies")
        }
        Action("Not now", Modifier.fillMaxWidth(), Tone.PLAIN) { reader.offerReplies = false }
    }
}
