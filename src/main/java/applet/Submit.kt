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
    if (posting.stage == Posting.Stage.HANDOVER && posting.mayFinish) return LastStep(reader)
    val guest = reader.signedOut && reader.account.isEmpty()
    val owner = if (guest) GUEST_AUTHOR else reader.account
    if (owner.isEmpty()) {
        Bar("Submit", back = { reader.back() }, close = true)
        Status(reader)
        return when {
            posting.busy || posting.coming -> Working(true, rail = false)
            posting.stage == Posting.Stage.RETURNED -> Alone {
                Empty(Art.PEAK, "Hacker News sent the form back", "Your post is safe here. Their page says what was wrong.") {
                    Action("See why", tone = Tone.MAIN) { posting.reopen() }
                    Action("Back to your post") { posting.write() }
                }
            }
            posting.unsettled -> Alone {
                val looked = posting.stage == Posting.Stage.UNLISTED
                Empty(Art.ARCH, "Did you send it?", (if (looked) "It isn’t among your submissions. If someone posted the link before you, Hacker News may have counted yours as an upvote."
                    else "We couldn’t tell from your submissions.") + " Your draft is safe here.") {
                    Action("Check again", tone = Tone.MAIN) { posting.look() }
                    Action("Back to Hacker News") { posting.reopen() }
                    Action("It wasn’t posted") { posting.absent() }
                    Action("Back to your post") { posting.write() }
                }
            }
            posting.stage == Posting.Stage.HANDOVER -> Alone {
                Empty(Art.ARCH, "Nothing was sent yet", "We need to check your account again first. Your draft is safe here.") {
                    Action("Back to your post", tone = Tone.MAIN) { posting.write() }
                }
            }
            reader.accountUnavailable -> SignInFirst(reader, "/login?goto=submit")
            reader.failure.isNotEmpty() -> Alone { Empty(Art.PEAK, "Couldn’t reach Hacker News", "What you wrote is kept.") {
                Action("Try again", tone = Tone.MAIN, symbol = "Refresh") { reader.retryAccount(); reader.open("@post", false) }
            } }
            else -> WritingBones(true)
        }
    }
    Writing(reader, owner, "post") { editor, forget, tidy -> PostForm(reader, editor, guest, owner, end, forget, tidy) }
}

@Composable
private fun ColumnScope.PostForm(reader: Reader, editor: Draft, guest: Boolean, owner: String, end: Dp, forget: () -> Unit, tidy: () -> Unit) {
    val posting = reader.posting
    val title = editor.value.text("title")
    val url = editor.value.text("url")
    val text = editor.value.text("text")
    val broken = url.isNotBlank() && articleUri(url.trim()) == null
    val over = title.trim().length - TITLE_LIMIT
    val ready = title.isNotBlank() && over <= 0 && !broken && (guest || posting.open)
    val offered = title.isNotEmpty() && remember { editor.shared } == title
    val context = LocalContext.current
    fun send(anyway: Boolean = false) {
        if (guest) reader.needs = "submit" else posting.submit(editor, anyway, context::copyPrivately, tidy)
    }
    LaunchedEffect(editor, posting.stage, editor.sent != null) { if (!guest) posting.resume(editor, context::copyPrivately, tidy) }
    if (!guest) LaunchedEffect(owner) { posting.learn(owner) }
    val there = !guest && posting.unnamed == true
    KeepDraft(reader, listOf(title, url, text).any { it.isNotBlank() } && !posting.busy, "Keep this for later?", "It goes in You › Drafts.", forget)
    Bar("Submit", back = { reader.back() }, close = true) {
        Action(when (posting.stage) {
            Posting.Stage.CHECKING, Posting.Stage.LOOKING -> "Checking…"
            Posting.Stage.SENDING -> "Sending…"
            Posting.Stage.OPENING -> "Opening…"
            // The full name of the site leaves no room for the title in large text. The line under the form has it.
            else -> if (!there) "Submit" else if (LocalDensity.current.fontScale > 1.3f) "Finish on site" else "Finish on Hacker News"
        }, Modifier.padding(end = 12.dp), Tone.MAIN, enabled = ready, small = true) { send() }
    }
    // What a post came to has its own words here. Everything else is said the usual way.
    if (posting.stage == Posting.Stage.WRITING || reader.actions.review != null && !posting.busy && !posting.asks) Status(reader)
    Notice(posting.stage == Posting.Stage.FAILED, "Not sent. Your post is safe here. Try again.", "Warning")
    Notice(posting.stage == Posting.Stage.RETURNED, "Hacker News sent the form back. Your post is safe here.", "Warning") {
        Action("See why", tone = Tone.PLAIN, small = true) { posting.reopen() }
    }
    Notice(posting.stage == Posting.Stage.UNSURE, "It may have been sent, and we couldn’t tell from your submissions. Look before you send it again.", "Warning") {
        Action("Check again", tone = Tone.PLAIN, small = true) { posting.look() }
        Action("Your submissions", tone = Tone.PLAIN, small = true) { reader.site("/submitted?id=$owner") }
        Action("It wasn’t posted", tone = Tone.PLAIN, small = true) { posting.absent() }
    }
    Notice(posting.stage == Posting.Stage.UNLISTED,
        "It isn’t among your submissions. If someone posted the link before you, Hacker News may have counted yours as an upvote.") {
        Action("Check again", tone = Tone.PLAIN, small = true) { posting.look() }
        Action("Your submissions", tone = Tone.PLAIN, small = true) { reader.site("/submitted?id=$owner") }
        Action("It wasn’t posted", tone = Tone.PLAIN, small = true) { posting.absent() }
    }
    LaunchedEffect(posting.fresh) {
        if (posting.fresh && posting.stage == Posting.Stage.UNSURE) reader.asking = Question("Did that send?",
            "The connection dropped while sending. We’ll look at your submissions before trying again, so it can’t post twice.",
            "Check your submissions", "", owner = owner) { posting.look() }
        posting.fresh = false
    }
    LazyColumn(Modifier.weight(1f).fillMaxWidth().background(page), contentPadding = PaddingValues(Gutter, 14.dp, Gutter, 24.dp + end)) {
        item("link") {
            Field("Link", help = if (url.isEmpty()) "Leave empty to ask a question" else "", error = if (broken) "Use a full link that starts with https://" else "") {
                Input(url, "https://", Modifier.fillMaxWidth(), error = broken,
                    keyboard = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next, autoCorrectEnabled = false)) {
                    editor.edit("url", it.take(2048))
                }
            }
        }
        item("title") {
            val words = if (title.isBlank() && !broken) remember(url) { suggestTitle(url) } else null
            Field("Title", Modifier.padding(top = 14.dp), count = if (title.isEmpty()) "" else "${title.trim().length}/$TITLE_LIMIT",
                help = if (offered) "Filled in from the page. Change it if it shouts." else "",
                error = if (over > 0) "$TITLE_LIMIT characters at most. Cut $over." else "", over = over > 0) {
                Input(title, "", Modifier.fillMaxWidth(), error = over > 0) { editor.edit("title", it.replace('\n', ' ').take(500)) }
            }
            Reveal(words != null) {
                if (words != null) Action("Use “$words”", tone = Tone.PLAIN, small = true) { editor.edit("title", words) }
            }
        }
        item("text") {
            Field("Text", Modifier.padding(top = 14.dp)) {
                Area(text, "Optional", Modifier.fillMaxWidth(), least = 130.dp) { editor.edit("text", it.take(10000)) }
            }
            Reveal(there) {
                Label("You send it on Hacker News’s own page. The link and title are filled in there" +
                    (if (text.isBlank()) "." else ", and your text is copied so you can paste it."), 13f,
                    Modifier.padding(top = 10.dp), muted, height = 1.45f)
            }
        }
        item("rules") {
            Action("What belongs here", Modifier.padding(top = 24.dp).offset(x = (-10).dp), Tone.PLAIN, "Info", small = true) {
                reader.open("/newsguidelines.html")
            }
        }
    }
    Sheet(posting.twin, { posting.twin = null }) { story ->
        SheetTitle("Someone posted this already")
        Column(Modifier.padding(horizontal = Gutter, vertical = 14.dp), Arrangement.spacedBy(8.dp)) {
            val comments = count(story.text("comments")).toIntOrNull() ?: 0
            Label("This link went up " + ageOf(story.optLong("publishedAt")) + " ago and has " + plural(comments, "comment") +
                ". Submitting it now may only count as an upvote for that post.", 15.5f, Modifier.padding(bottom = 6.dp), height = 1.5f)
            Action("Open that thread", Modifier.fillMaxWidth(), Tone.MAIN) { posting.twin = null; reader.item(story.text("id")) }
            Action("Submit anyway", Modifier.fillMaxWidth()) { send(true) }
        }
    }
}

/** The site's form does not say who is signed in, so the applet does not press its button. */
@Composable
private fun ColumnScope.LastStep(reader: Reader) {
    val posting = reader.posting
    Bar("Submit", back = { reader.posting.write() }, close = true)
    Status(reader)
    Alone {
        Empty(Art.ARCH, "One last tap on Hacker News", "Their page doesn’t tell this applet which account is signed in, so you send it yourself. " +
            "The link and title are filled in there" + if (posting.hasText) ", and your text is copied so you can paste it." else ".") {
            Action("Finish on Hacker News", tone = Tone.MAIN) { posting.finishThere() }
            Action("Back to your post") { posting.write() }
        }
    }
}

// ---- Shared from another app ------------------------------------------------

/** Asks what to do with a shared link. Nothing is written or saved before the answer. */
@Composable
internal fun SharedSheet(reader: Reader) = Sheet(reader.sharedPost, { reader.sharedPost = null }) { shared ->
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
            reader.beginPost(shared, owner, DraftIndex(context, reader.actions.draftKey(owner, "index")))
        }
        Action("See if it’s been posted", Modifier.fillMaxWidth()) { reader.sharedPost = null; reader.findStories(shared.url) }
        Action("Just save it", Modifier.fillMaxWidth(), Tone.PLAIN) { reader.sharedPost = null; reader.posting.saveShared(shared.url) }
    }
}

/** Puts a shared link in the post draft. Words that are already there are only replaced after a question. */
private fun Reader.beginPost(shared: SharedPost, owner: String, index: DraftIndex) {
    posting.with { fillPost(shared, owner, index) }
}

private suspend fun Reader.fillPost(shared: SharedPost, owner: String, index: DraftIndex) {
    // A guest has a draft of their own, and so has everyone who signs in.
    fun here() = (if (signedOut && account.isEmpty()) GUEST_AUTHOR else account) == owner
    val editor = draft(actions.draftKey(owner, "post"))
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
        index.update("post", true)
        if (path != "@post") open("@post")
    }
    val written = listOf("title", "url", "text").filter { old.text(it).isNotBlank() }
    when {
        !here() -> Unit
        !editor.ready || editor.conflict -> if (editor.conflict) open("@post") else say("Couldn’t open your draft. Try again.")
        written.isEmpty() || exactLink(old.text("url"), shared.url) -> fill(old)
        else -> asking = Question("Replace your draft?", "You already started a post: " + old.text(written.first()).trim().take(80),
            "Replace it", "Cancel", harmful = true, other = "Open my draft", owner = owner.takeIf { it != GUEST_AUTHOR }.orEmpty(),
            otherwise = { if (here() && path != "@post") open("@post") }) { fill(JSONObject()) }
    }
}

@Composable
internal fun RepliesSheet(reader: Reader) = Sheet(if (reader.offerReplies) reader.activityChecks else null, { reader.offerReplies = false }) { checks ->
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
