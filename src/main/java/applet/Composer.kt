package applet

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.PersistableBundle
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.json.JSONObject

// Writing a reply or a comment. The applet fills in the site's form and the person posts it there.

// Account names cannot contain "!". A guest draft never becomes a signed-in draft.
internal const val GUEST_AUTHOR = "!guest"

/** Hands a finished reply to the site's own form. The site alone sends it. */
internal class Replying(private val reader: Reader) {
    /** From the tap until the site covers the page. */
    var handing by mutableStateOf(false)
        private set
    var failed by mutableStateOf(false)
        private set

    fun hand(editor: Draft, parent: String) {
        val scope = reader.foreground() ?: return
        val owner = reader.account
        if (handing || owner.isEmpty()) return
        val here = "@reply:$parent"
        val actions = reader.actions
        handing = true
        failed = false
        scope.launch {
            var opened = false
            try {
                if (editor.value.optBoolean("reviewed")) editor.resumeEditing()
                editor.finishWrite()
                if (editor.pending || editor.conflict) return@launch
                val text = editor.value.text("text")
                if (!actions.matchesReply("reply:$parent", text)) {
                    actions.settle()
                    if (actions.failedReply.isNotEmpty() || actions.prepared.isNotEmpty()) {
                        // The form still holds an earlier copy. A fresh page has an empty one.
                        reader.open(here, false)
                        withTimeoutOrNull(12000) { snapshotFlow { reader.account }.first { it == owner } } ?: return@launch
                    }
                    if (actions.carry("prepareReply", "reply:$parent", JSONObject().put("parent", parent).put("text", text)) != Fate.DONE) return@launch
                }
                if (!editor.markReviewed() || reader.account != owner || reader.path != here) return@launch
                opened = true
                reader.showCommentForm()
                delay(6000)
            } finally {
                failed = !opened
                handing = false
            }
        }
    }

    fun returned() { handing = false }
    fun leave() { failed = false }
}

@Composable
internal fun ColumnScope.ReplyPage(reader: Reader, end: Dp) {
    val parent = reader.path.substringAfter(':')
    val owner = reader.account
    val head = reader.detail?.optJSONObject("head")
    val comment = head?.optJSONObject("comment")?.takeIf { it.text("id") == parent }
    val onStory = head?.optJSONObject("story")?.text("id") == parent
    val title = if (onStory) "Comment" else "Reply"
    val send = if (onStory) "Post" else "Reply"
    if (owner.isEmpty()) {
        Bar(title, back = { reader.back() }, close = true)
        Status(reader)
        return when {
            reader.failure.isNotEmpty() -> Alone { Empty(Art.PEAK, "Couldn’t open the form", "Hacker News didn’t answer. What you wrote is kept.") {
                Action("Try again", tone = Tone.MAIN, symbol = "Refresh") { reader.open(reader.path, false) }
            } }
            reader.signedOut || reader.accountUnavailable -> SignInFirst(reader, "/login?goto=" + android.net.Uri.encode("item?id=$parent"))
            else -> WritingBones(false)
        }
    }
    Writing(reader, owner, "reply:$parent") { editor, forget ->
        val answers = reader.answers
        val text = editor.value.text("text")
        val replies = reader.publishedReplies
        val looking = editor.value.optBoolean("reviewed") && !answers.handing
        val match = if (looking) remember(owner, replies, text) { replyCandidate(replies.orEmpty(), owner, text) } else null
        LaunchedEffect(match) {
            if (match == null) return@LaunchedEffect
            val story = if (onStory) parent else comment?.optJSONObject("onStory")?.text("id").orEmpty().ifEmpty { parent }
            forget()
            reader.answered(story, match)
        }
        LaunchedEffect(comment != null) { if (comment != null) editor.address(comment.text("author")) }
        KeepDraft(reader, text.isNotBlank(), "Keep this reply?", "You can finish it later from You › Drafts.", forget)
        val current = rememberTyped(text)
        fun type(next: TextFieldValue) {
            val limited = limitPaste(current.value, next)
            current.value = limited
            if (limited.text != text) editor.edit("text", limited.text)
        }
        val focus = remember { FocusRequester() }
        // Someone who chose to reply came to write. The keyboard waits for the page to settle.
        LaunchedEffect(Unit) { if (text.isEmpty()) { delay(350); runCatching { focus.requestFocus() } } }
        var whole by remember { mutableStateOf<JSONObject?>(null) }
        var looks by remember { mutableStateOf(false) }
        Bar(title, back = { reader.back() }, close = true) {
            Action(if (answers.handing) "Opening…" else send, Modifier.padding(end = 12.dp), Tone.MAIN,
                enabled = text.isNotBlank() && !answers.handing && !(looking && replies == null), small = true) { answers.hand(editor, parent) }
        }
        val context = LocalContext.current
        Notice(answers.failed, "Not sent. Your reply is safe here.", "Warning") {
            Action("Try again", tone = Tone.PLAIN, small = true) { answers.hand(editor, parent) }
        }
        Notice(looking && match == null, if (replies == null) "Looking for it in the thread…" else "It isn’t in the thread. Your reply is safe here.",
            if (replies == null) "Clock" else "Info") {
            if (replies != null) Action("My comments", tone = Tone.PLAIN, small = true) { reader.open("/threads?id=$owner") }
        }
        Notice(reader.notice.isNotEmpty(), reader.notice) { Action("Dismiss", tone = Tone.PLAIN, small = true) { reader.notice = "" } }
        LazyColumn(Modifier.weight(1f).fillMaxWidth().background(page)) {
            item("parent") { Reveal(comment != null) { if (comment != null) Quoted(comment) { whole = comment } } }
            item("text") {
                Area(current.value, "Say something you’d say to them in person.",
                    Modifier.padding(start = Gutter, end = Gutter, top = if (onStory) 20.dp else 18.dp).fillMaxWidth().focusRequester(focus),
                    least = if (onStory) 320.dp else 240.dp) { type(it) }
            }
            item("last") {
                Reveal(answers.failed) {
                    Action("Copy it and open Hacker News", Modifier.padding(start = 6.dp, top = 6.dp), Tone.PLAIN, "Copy", small = true) {
                        context.copyPrivately(text)
                        reader.site()
                    }
                }
                Label("Hacker News takes the last tap on its own page. Your words are filled in there.", 13f,
                    Modifier.padding(start = Gutter, end = Gutter, top = 10.dp, bottom = 24.dp), muted, height = 1.45f)
            }
        }
        FormatBar(end, { looks = true }) { before, after -> type(formatDraft(current.value, before, after)); runCatching { focus.requestFocus() } }
        Sheet(whole, { whole = null }) { said ->
            SheetTitle(listOf(said.text("author"), said.text("age")).filter { it.isNotEmpty() }.joinToString(", "))
            Column(Modifier.padding(horizontal = Gutter, vertical = 14.dp), Arrangement.spacedBy(14.dp)) {
                Rich(said.optJSONArray("parts"), reader, Modifier.fillMaxWidth(), 16.5f, 1.55f)
                Action("Back to your reply", Modifier.fillMaxWidth()) { whole = null }
            }
        }
        TextLooks(if (looks) text else null, reader) { looks = false }
    }
}

/** The words being answered, short enough to leave room for the answer. */
@Composable
private fun Quoted(comment: JSONObject, open: () -> Unit) =
    Column(Modifier.padding(start = Gutter, end = Gutter, top = 12.dp).fillMaxWidth().clip(Corner).background(palettes.current.tint)
        .border(1.dp, edge, Corner).clickable(role = Role.Button, onClickLabel = "Read all of it", onClick = open)
        .padding(horizontal = 14.dp, vertical = 12.dp), Arrangement.spacedBy(3.dp)) {
        Label(comment.text("author"), 13.5f, weight = FontWeight.Bold, lines = 1)
        Label(comment.commentText().trim(), 14.5f, lines = 3, height = 1.5f)
    }

@Composable
private fun FormatBar(end: Dp, help: () -> Unit, put: (String, String) -> Unit) = Column(Modifier.fillMaxWidth().background(surface)) {
    Divider()
    Row(Modifier.fillMaxWidth().padding(start = 8.dp, end = 8.dp, top = 4.dp, bottom = 4.dp + end), Arrangement.spacedBy(2.dp), Alignment.CenterVertically) {
        IconAction("Italic", "Italic") { put("*", "*") }
        IconAction("Code", "Code") { put("\n\n  ", "") }
        IconAction("Link", "Link") { put("https://", "") }
        Spacer(Modifier.weight(1f))
        Action("How text looks", tone = Tone.PLAIN, small = true, action = help)
    }
}

/** What the site does with plain text, and the person's own words the way they will come out. */
@Composable
private fun TextLooks(text: String?, reader: Reader, close: () -> Unit) = Sheet(text, close) { written ->
    SheetTitle("How text looks")
    Entry("*italic*", "Shows as italic")
    Entry("Two spaces at the start of a line", "Shows as code")
    Entry("An empty line", "Starts a new paragraph")
    Entry("A full link", "Becomes tappable")
    if (written.isNotBlank()) Group("Yours") {
        Rich(remember(written) { previewDraft(written) }, reader, Modifier.fillMaxWidth().padding(horizontal = Gutter, vertical = 12.dp))
    }
}

// ---- What both kinds of writing share --------------------------------------

/** Loads the draft of [target] and keeps the list of drafts true. [page] is shown once the draft is here. */
@Composable
internal fun ColumnScope.Writing(reader: Reader, owner: String, target: String,
                                 page: @Composable ColumnScope.(Draft, () -> Unit) -> Unit) =
    key(owner, target) { Loaded(reader, owner, target, page) }

@Composable
private fun ColumnScope.Loaded(reader: Reader, owner: String, target: String,
                               page: @Composable ColumnScope.(Draft, () -> Unit) -> Unit) {
    val context = LocalContext.current
    val address = reader.actions.draftKey(owner, target)
    val editor = remember(address) { reader.draft(address) }
    val index = remember(owner) { DraftIndex(context, reader.actions.draftKey(owner, "index")) }
    val filled = listOf("title", "url", "text").any { editor.value.text(it).isNotBlank() }
    LaunchedEffect(editor) { editor.load() }
    LaunchedEffect(editor.saved, filled) { if (editor.ready && editor.saved.isNotEmpty()) index.update(target, filled) }
    val name = if (target == "post") "Submit" else "Reply"
    if (!editor.ready) {
        Bar(name, back = { reader.back() }, close = true)
        if (editor.failure.isEmpty()) WritingBones(target == "post")
        else Empty(Art.PEAK, "Couldn’t read your draft", "It is still on this phone.") {
            val scope = rememberCoroutineScope()
            Action("Try again", tone = Tone.MAIN, symbol = "Refresh") { scope.launch { editor.load() } }
        }
        return
    }
    if (editor.conflict) {
        Bar(name, back = { reader.back() }, close = true)
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            Note("This draft was changed in two places. Choose the one to keep.")
            for ((label, draft) in listOf("On this page" to editor.value, "Kept earlier" to editor.alternative)) Group(label) {
                Label(listOf("title", "url", "text").mapNotNull { draft?.text(it) }.filter(String::isNotBlank).joinToString("\n").ifEmpty { "Empty" },
                    15f, Modifier.padding(horizontal = Gutter, vertical = 8.dp), height = 1.5f)
            }
            FlowRow(Modifier.padding(Gutter), Arrangement.spacedBy(10.dp), Arrangement.spacedBy(8.dp)) {
                Action("Keep this page", tone = Tone.MAIN) { editor.resolve(false) }
                Action("Use the earlier one") { editor.resolve(true) }
            }
        }
        return
    }
    page(editor) { editor.discard(); index.update(target, false) }
    if (editor.failure.isNotEmpty()) Note(editor.failure, symbol = "Warning") {
        Action("Try again", tone = Tone.PLAIN, small = true) { editor.save() }
    }
}

/** Closing the page with words on it asks what should become of them. They are kept unless the answer is no. */
@Composable
internal fun KeepDraft(reader: Reader, written: Boolean, title: String, text: String, forget: () -> Unit) {
    SideEffect {
        fun leave() { reader.unsaved = null; reader.back() }
        reader.unsaved = if (!written) null else Question(title, text, "Keep draft", "", other = "Throw away", loses = true,
            otherwise = { forget(); leave() }) { leave(); reader.say("Draft kept", "View") { reader.open("@drafts") } }
    }
    DisposableEffect(Unit) { onDispose { reader.unsaved = null } }
}

/** A text field's cursor beside words that are kept elsewhere. */
@Composable
internal fun rememberTyped(text: String): MutableState<TextFieldValue> {
    val state = remember { mutableStateOf(TextFieldValue(text, TextRange(text.length))) }
    if (state.value.text != text) state.value = TextFieldValue(text, TextRange(text.length))
    return state
}

@Composable
internal fun ColumnScope.SignInFirst(reader: Reader, target: String) = Alone {
    Empty(Art.ORBIT, "Sign in to write", "Writing on Hacker News needs an account. Anything you started is kept on this phone.") {
        Action("Sign in", tone = Tone.MAIN) { reader.site(target) }
    }
}

@Composable
internal fun WritingBones(post: Boolean) = Loading {
    Column(Modifier.fillMaxWidth().padding(Gutter), Arrangement.spacedBy(16.dp)) {
        repeat(if (post) 2 else 1) { Spacer(Modifier.fillMaxWidth().height(if (post) 46.dp else 92.dp).background(line, Corner)) }
        Spacer(Modifier.fillMaxWidth().height(if (post) 130.dp else 240.dp).background(line, Corner))
    }
}

/** Marked as sensitive, so the system does not show the words when they are copied. */
internal fun Context.copyPrivately(text: String) {
    val clip = ClipData.newPlainText("Draft", text)
    clip.description.extras = PersistableBundle().apply { putBoolean("android.content.extra.IS_SENSITIVE", true) }
    getSystemService(ClipboardManager::class.java)?.setPrimaryClip(clip)
}

internal fun formatDraft(value: TextFieldValue, prefix: String, suffix: String = ""): TextFieldValue {
    val start = value.selection.min
    val end = value.selection.max
    if (value.text.length + prefix.length + suffix.length > 10000) return value
    val next = value.text.substring(0, start) + prefix + value.text.substring(start, end) +
        suffix + value.text.substring(end)
    return TextFieldValue(next, TextRange(start + prefix.length, end + prefix.length))
}

internal fun limitPaste(current: TextFieldValue, next: TextFieldValue): TextFieldValue {
    if (next.text.length <= 10000) return next
    val before = current.text.take(current.selection.min)
    val after = current.text.drop(current.selection.max)
    if (!next.text.startsWith(before) || !next.text.endsWith(after)) return current
    val end = 10000 - after.length
    if (end <= before.length) return current
    val boundary = if (next.text[end - 1].isHighSurrogate()) end - 1 else end
    if (boundary <= before.length) return current
    return TextFieldValue(next.text.take(boundary) + after, TextRange(boundary))
}
