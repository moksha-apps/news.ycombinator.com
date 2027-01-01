package applet

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.PersistableBundle
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.*
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.json.JSONObject

// Writing a reply or a comment. The applet copies the words, and the person pastes and posts them on the site's form.

// Account names cannot contain "!". A guest draft never becomes a signed-in draft.
internal const val GUEST_AUTHOR = "!guest"

/**
 * Copies a finished reply and opens the site's own form, where the person pastes it. The site alone sends it. The exact words, and the newest comment the
 * person had by then, are kept beside the draft before the site opens. Only a newer comment of theirs, under the same
 * parent and with the same words, settles it. Everything else is the person's to say.
 */
internal class Replying(private val reader: Reader) {
    /** What looking for the reply came to. */
    enum class Sight { LOOKING, ABSENT, UNKNOWN }

    /** From the tap until the site covers the page. */
    var handing by mutableStateOf(false)
        private set
    var failed by mutableStateOf(false)
        private set
    var sight by mutableStateOf(Sight.LOOKING)
        private set
    private var job: Job? = null
    private var search: Job? = null

    /** [copy] puts the words where the person can paste them. The site's form is left alone. */
    fun hand(editor: Draft, parent: String, copy: (String) -> Unit) {
        val scope = reader.foreground() ?: return
        val owner = reader.account
        val here = "@reply:$parent"
        val actions = reader.actions
        if (handing || editor.leaving != null || owner.isEmpty() || actions.stops("reply:$parent") || reader.path != here) return
        // The last attempt has no known end. Its question comes first.
        if (editor.sent != null) return editor.remind()
        if (editor.unknown) return
        val text = editor.value.text("text")
        val edits = editor.edits
        fun mine() = reader.account == owner && reader.path == here
        handing = true
        failed = false
        val next = scope.launch(start = CoroutineStart.LAZY) {
            // Set once the page itself says what comes next.
            var told = false
            fun same(): Boolean {
                if (editor.edits == edits && !editor.conflict) return true
                told = true
                reader.say("You changed your words while the form was being opened. Tap again.")
                return false
            }
            try {
                actions.idle()
                if (actions.stops("reply:$parent")) { told = true; return@launch }
                editor.finishWrite()
                if (editor.pending || editor.conflict || !same()) return@launch
                val newest = reader.siteLists?.proof(owner, "threads", 5000)?.newest
                if (!same() || !mine()) return@launch
                val attempt = JSONObject().put("id", UUID.randomUUID().toString()).put("text", text).put("after", newest.orEmpty())
                if (!editor.record(attempt)) return@launch
                if (!same() || !mine()) {
                    // Nothing was opened. If that can't be stored, the question stays with the reply.
                    if (!editor.settle(attempt.text("id"), false)) told = true
                    return@launch
                }
                told = true
                sight = Sight.LOOKING
                copy(text)
                reader.showCommentForm(Effect.REPLY.there)
                delay(6000)
            } finally {
                if (job === coroutineContext.job) {
                    failed = !told
                    handing = false
                }
            }
        }
        // Stored before it starts, so that even one that ends at once clears what it set.
        job = next
        next.start()
    }

    /** Looks for the open attempt among the person's comments. It opens no page, and it ends within a limit. */
    fun look(editor: Draft, parent: String) {
        val scope = reader.foreground() ?: return
        val owner = reader.account
        val attempt = editor.sent ?: return
        if (owner.isEmpty() || handing) return
        search?.cancel()
        sight = Sight.LOOKING
        val next = scope.launch(start = CoroutineStart.LAZY) {
            var end = Sight.UNKNOWN
            try {
                val found = withTimeoutOrNull(15000) {
                    val first = seek(owner, parent, attempt)
                    // The site can take a moment to list a comment.
                    if (first.second || first.first.isNotEmpty()) first else { delay(1500); seek(owner, parent, attempt) }
                }
                val match = found?.first?.singleOrNull()?.takeIf { !found.second }
                if (match == null) { if (found != null && found.first.isEmpty() && !found.second) end = Sight.ABSENT }
                else if (reader.account == owner) {
                    // One write closes the attempt and clears the words that were sent. Anything written since stays.
                    if (!editor.settle(attempt.text("id"), true)) {
                        reader.say("Couldn’t save that on this phone, so the question about it stays open.")
                        return@launch
                    }
                    if (reader.path == "@reply:$parent") reader.answered(match.text("storyId").ifEmpty { parent }, match.text("id"), editor.words)
                }
            } finally { if (search === coroutineContext.job) sight = end }
        }
        search = next
        next.start()
    }

    /** The comments that are this reply, and whether something could not be read. */
    private suspend fun seek(owner: String, parent: String, attempt: JSONObject): Pair<List<JSONObject>, Boolean> {
        val nothing = emptyList<JSONObject>() to true
        val before = attempt.text("after").toBigIntegerOrNull() ?: return nothing
        val list = reader.siteLists?.proof(owner, "threads") ?: return nothing
        val later = list.items.filter { it.text("author") == owner && (it.text("id").toBigIntegerOrNull() ?: before) > before }
        // A row that does not name what it answers could be this one.
        var unclear = !list.covers(before) || later.any { it.text("parent").isEmpty() }
        val under = later.filter { it.text("parent") == parent }
        if (under.size > 5) unclear = true
        val matches = under.take(5).filter { row ->
            val comment = reader.people.item(owner, row.text("id"))?.optJSONObject("comment")
            if (comment == null || comment.optBoolean("tooLong")) unclear = true
            comment != null && comment.text("parent").let { it.isEmpty() || it == parent } &&
                replyCandidate(listOf(JSONObject(comment.toString()).put("depth", 0)), owner, attempt.text("text")) == row.text("id")
        }
        // The site may show the words another way. A new answer to the same comment leaves the question open.
        if (matches.isEmpty() && under.isNotEmpty()) unclear = true
        return matches to unclear
    }

    /** The person says that it did not arrive. Only this attempt is closed, and the words stay. */
    fun absent(editor: Draft) {
        if (reader.account.isEmpty()) return
        val id = editor.sent?.text("id") ?: return editor.resumeEditing()
        search?.cancel()
        reader.foreground()?.launch {
            if (!editor.settle(id, false)) reader.say("Couldn’t save that on this phone, so the question about it stays open.")
        }
    }

    /** The person says that it arrived. The words that were sent go with the attempt, and later ones stay. */
    fun posted(editor: Draft) {
        val owner = reader.account.ifEmpty { return }
        val id = editor.sent?.text("id") ?: return
        val here = reader.path
        search?.cancel()
        reader.foreground()?.launch {
            if (!editor.settle(id, true)) return@launch reader.say("Couldn’t save that on this phone, so the question about it stays open.")
            if (reader.account != owner || reader.path != here) return@launch
            if (editor.words) reader.say(STILL_HERE) else reader.back()
        }
    }

    private fun stop() {
        job?.cancel()
        job = null
        search?.cancel()
        search = null
        handing = false
        failed = false
        sight = Sight.LOOKING
    }
    fun returned() = stop()
    fun leave() = stop()
    /** Someone else is signed in, or nobody. The draft stays with the one who wrote it. */
    fun forget() = stop()
}

/** What is written under [parent]: a comment on a story or a reply to someone. The list of [draft]s says the same. */
private fun Reader.targetOf(parent: String): ReplyTarget {
    val head = detail?.optJSONObject("head")
    return when {
        head?.optJSONObject("story")?.text("id") == parent -> ReplyTarget.STORY
        head?.optJSONObject("comment")?.text("id") == parent -> ReplyTarget.COMMENT
        else -> ReplyTarget.UNKNOWN
    }
}

internal fun Reader.answering(parent: String, draft: Draft? = null) =
    targetOf(parent).takeUnless { it == ReplyTarget.UNKNOWN }?.title ?: draft?.replyTarget?.title ?: ReplyTarget.UNKNOWN.title

@Composable
internal fun ColumnScope.ReplyPage(reader: Reader, end: Dp) {
    val parent = reader.path.substringAfter(':')
    val owner = reader.account
    val head = reader.detail?.optJSONObject("head")
    val comment = head?.optJSONObject("comment")?.takeIf { it.text("id") == parent }
    val target = reader.targetOf(parent)
    val onStory = target == ReplyTarget.STORY
    if (owner.isEmpty()) {
        val title = reader.answering(parent)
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
    Writing(reader, owner, "reply:$parent") { editor, care ->
        val answers = reader.answers
        val known = target.takeUnless { it == ReplyTarget.UNKNOWN } ?: editor.replyTarget
        val title = known.title
        val kind = title.lowercase()
        val text = editor.shown.text("text")
        // From the tap that throws the words away until storage has answered, nothing here can be written or sent.
        val open = editor.leaving == null
        val sent = editor.sent
        val asks = open && sent != null && editor.value.optBoolean("reviewed") && !answers.handing
        val unknown = open && editor.unknown
        LaunchedEffect(sent?.text("id"), answers.handing) { if (sent != null && !answers.handing) answers.look(editor, parent) }
        LaunchedEffect(comment, target, editor.words) {
            if (target != ReplyTarget.UNKNOWN) editor.parent = target
            if (comment != null) editor.address(comment.text("author"))
        }
        val place = known.place
        KeepDraft(reader, editor, "reply:$parent", open && text.isNotBlank(), "Keep this $kind?", place)
        val current = rememberTyped(text)
        fun type(next: TextFieldValue) {
            if (editor.leaving != null) return
            val limited = limitPaste(current.value, next)
            current.value = limited
            if (limited.text != text) editor.edit("text", limited.text)
        }
        val caret = rememberCaret()
        // Someone who chose to reply came to write.
        LaunchedEffect(Unit) { if (text.isEmpty()) caret.take { editor.leaving == null } }
        val quote = remember { Opened<JSONObject?>(null) }
        var whole by quote
        val help = remember { Opened(false) }
        var looks by help
        val context = LocalContext.current
        Bar(title, back = { reader.back() }, close = true) {
            Action(if (answers.handing) "Opening…" else "Copy and open", Modifier.padding(end = 12.dp), Tone.MAIN,
                enabled = open && text.isNotBlank() && !answers.handing && !reader.actions.stops("reply:$parent") && !asks && !unknown, small = true) { answers.hand(editor, parent, context::copyPrivately) }
        }
        Notice(open && answers.failed, "Not sent. Your $kind is safe here.", "Warning") {
            Action("Try again", tone = Tone.PLAIN, small = true) { answers.hand(editor, parent, context::copyPrivately) }
        }
        Notice(unknown, "This $kind was opened on Hacker News earlier. We can’t tell if it was posted as $owner. Look at your comments first.", "Info") {
            Action("My comments", tone = Tone.PLAIN, small = true) { reader.reviewContributions(owner, comments = true) }
            Action("It was posted", tone = Tone.PLAIN, small = true) {
                if (reader.account == owner) {
                    // Nothing says which words were posted then, so what stands here now is never thrown away.
                    editor.resumeEditing()
                    reader.say(STILL_HERE)
                }
            }
            Action("It wasn’t posted", tone = Tone.PLAIN, small = true) { answers.absent(editor) }
        }
        Notice(asks, when (answers.sight) {
            Replying.Sight.LOOKING -> "Looking for it among your comments…"
            Replying.Sight.UNKNOWN -> "Did that send? We can’t tell if it was posted as $owner. Look at your comments before you send it again."
            Replying.Sight.ABSENT -> "It isn’t among the comments of $owner. Your $kind is safe here."
        }, if (answers.sight == Replying.Sight.LOOKING) "Clock" else "Info") {
            if (answers.sight != Replying.Sight.LOOKING) {
                Action("Check again", tone = Tone.PLAIN, small = true) { answers.look(editor, parent) }
                Action("My comments", tone = Tone.PLAIN, small = true) { reader.reviewContributions(owner, comments = true) }
                Action("It was posted", tone = Tone.PLAIN, small = true) { answers.posted(editor) }
                Action("It wasn’t posted", tone = Tone.PLAIN, small = true) { answers.absent(editor) }
            }
            Action("Keep editing", tone = Tone.PLAIN, small = true) { editor.resumeEditing() }
        }
        Status(reader)
        val list = rememberLazyListState()
        LaunchedEffect(editor.strands) { if (editor.stranded) list.requestScrollToItem(0) }
        @Composable
        fun Tools() {
            FormatBar(end, open, { looks = true }, {
                val link = context.copied()
                val now = current.value
                val from = now.selection.min
                when {
                    link.isEmpty() -> reader.say("Copy a link first, then paste it here.")
                    // It goes in whole or not at all, and what is written and selected stays as it is.
                    !fullLink(link) -> reader.say("What you copied is not a full web address, so nothing was pasted.")
                    now.text.length - (now.selection.max - from) + link.length > 10000 ->
                        reader.say("This link doesn’t fit. A $kind can have 10,000 characters.")
                    else -> {
                        type(TextFieldValue(now.text.replaceRange(from, now.selection.max, link), TextRange(from + link.length)))
                        caret.ask()
                    }
                }
            }) { before, after -> type(formatDraft(current.value, before, after)); caret.ask() }
        }

        val density = LocalDensity.current
        val lineHeight = with(density) { 22.sp.toDp() }
        var hint by remember { mutableIntStateOf(0) }
        @Composable
        fun Where(modifier: Modifier = Modifier) = Label("You post it on Hacker News’s own page. We copy your words, so you only paste them there.", 13f,
            modifier.onSizeChanged { hint = it.height }.padding(start = Gutter, end = Gutter, top = 10.dp - UNDER, bottom = 24.dp), muted, height = 1.45f)
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().background(page)) {
            // A landscape keyboard can leave less than one line between two fixed bars.
            // Keep the text field at the same key. The tools can scroll below it when necessary.
            val inlineTools = maxHeight < lineHeight * 2 + 90.dp + end
            Column(Modifier.fillMaxSize()) {
                BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                    var card by remember { mutableIntStateOf(0) }
                    val available = maxHeight
                    val tight = inlineTools || available - with(density) { hint.toDp() } < lineHeight * 6
                    val sight = if (tight) available else available - with(density) { hint.toDp() }
                    val short = sight < lineHeight * 3 + 48.dp
                    val compact = sight < lineHeight * 7 + 100.dp
                    val below = sight < lineHeight + 100.dp
                    val top = if (short) 4.dp else if (onStory) 20.dp else 18.dp
                    val quoteHeight = if (below || comment == null) 0.dp else with(density) { card.toDp() }
                    val availableText = (sight - top - UNDER - quoteHeight).coerceAtLeast(0.dp)
                    val least = if (tight) availableText else minOf(availableText, if (onStory) 320.dp else 240.dp)
                    Column(Modifier.fillMaxSize()) {
                        LazyColumn(Modifier.weight(1f, false).fillMaxWidth(), list) {
                            // It scrolls with the words, so that large text and the keyboard leave every answer in reach.
                            item("kept") {
                                Notice(open && editor.stranded, "This $kind is stored on this phone, but " + when (care.state) {
                                    DraftIndex.Mended.FULL -> "your list of drafts is damaged, and there is no room to repair it"
                                    DraftIndex.Mended.NO -> "your list of drafts can’t be read or repaired right now"
                                    else -> "your list of drafts is damaged and can’t show it"
                                } + ". $place is the only way back to it, and that button can disappear.", "Warning") {
                                    Action("Copy", tone = Tone.PLAIN, small = true) { context.copyPrivately(editor.value.text("text")) }
                                    // Without room another try would change nothing.
                                    if (care.state != DraftIndex.Mended.FULL)
                                        Action(if (care.state == DraftIndex.Mended.NO) "Try again" else "Repair", tone = Tone.PLAIN, small = true) { care.presses++ }
                                    Action("Leave anyway", tone = Tone.PLAIN, small = true) { reader.leaveKept(editor, place, context, true) }
                                }
                            }
                            item("parent") {
                                if (!below && comment != null) Box(Modifier.onSizeChanged { card = it.height }) {
                                    Quoted(comment, compact) { whole = comment }
                                }
                            }
                            item("text") {
                                Area(current.value, if (short) "Your words" else "Say something you’d say to them in person.",
                                    Modifier.padding(start = Gutter, end = Gutter, top = top, bottom = UNDER).fillMaxWidth().caret(caret),
                                    least = least, enabled = open, compact = short) { type(it) }
                            }
                            if (below && comment != null) item("context") { Quoted(comment, true) { whole = comment } }
                            if (inlineTools) item("tools") { Tools() }
                            if (tight) item("last") { Where() }
                        }
                        if (!tight) Where(Modifier.scrollable(list, Orientation.Vertical, reverseDirection = true))
                    }
                }
                if (!inlineTools) Tools()
            }
        }
        Sheet(whole, { whole = null }, quote::tap) { said ->
            SheetTitle(listOf(said.text("author"), said.text("age")).filter { it.isNotEmpty() }.joinToString(", "))
            Column(Modifier.padding(horizontal = Gutter, vertical = 14.dp), Arrangement.spacedBy(14.dp)) {
                Rich(said.optJSONArray("parts"), reader, Modifier.fillMaxWidth(), 16.5f, 1.55f)
                Action("Back to your reply", Modifier.fillMaxWidth()) { whole = null }
            }
        }
        TextLooks(if (looks) text else null, reader, help::tap) { looks = false }
    }
}

/** What stays free under the box, so that its edge is seen whole. */
private val UNDER = 4.dp

/** The words being answered, short enough to leave room for the answer. */
@Composable
private fun Quoted(comment: JSONObject, compact: Boolean, open: () -> Unit) {
    if (compact) {
        Row(Modifier.padding(horizontal = Gutter).fillMaxWidth().opener()
            .clickable(role = Role.Button, onClickLabel = "Read the parent comment", onClick = open)
            .heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) {
            val author = comment.text("author")
            Label(if (author.isEmpty()) "Read parent comment" else "Replying to $author",
                14f, Modifier.weight(1f), color = accent, weight = FontWeight.Medium, lines = 1)
            Symbol("Down", accent, 18)
        }
        return
    }
    Column(Modifier.padding(start = Gutter, end = Gutter, top = 12.dp).fillMaxWidth().clip(Corner).background(palettes.current.tint)
        .border(1.dp, edge, Corner).opener().clickable(role = Role.Button, onClickLabel = "Read all of it", onClick = open)
        .padding(horizontal = 14.dp, vertical = 12.dp), Arrangement.spacedBy(3.dp)) {
        Label(comment.text("author"), 13.5f, weight = FontWeight.Bold, lines = 1)
        Label(comment.commentText().trim(), 14.5f, lines = 3, height = 1.5f)
    }
}

@Composable
private fun FormatBar(end: Dp, open: Boolean, help: () -> Unit, paste: () -> Unit, put: (String, String) -> Unit) = Column(Modifier.fillMaxWidth().background(surface)) {
    Divider()
    Row(Modifier.fillMaxWidth().padding(start = 8.dp, end = 8.dp, top = 4.dp, bottom = 4.dp + end), Arrangement.spacedBy(2.dp), Alignment.CenterVertically) {
        IconAction("Italic", "Italic", enabled = open) { put("*", "*") }
        IconAction("Code", "Code block", enabled = open) { put("\n\n  ", "") }
        IconAction("Link", "Paste link", enabled = open, action = paste)
        Spacer(Modifier.weight(1f))
        Action("How text looks", tone = Tone.PLAIN, small = true, action = help)
    }
}

/** What the site does with plain text, and the person's own words the way they will come out. */
@Composable
private fun TextLooks(text: String?, reader: Reader, by: () -> Tap?, close: () -> Unit) = Sheet(text, close, by) { written ->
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

/**
 * Loads the draft of [target]. [page] is shown once it is here, and learns how the list of drafts stands.
 */
@Composable
internal fun ColumnScope.Writing(reader: Reader, owner: String, target: String,
                                 page: @Composable ColumnScope.(Draft, Care) -> Unit) =
    key(owner, target) { Loaded(reader, owner, target, page) }

@Composable
private fun ColumnScope.Loaded(reader: Reader, owner: String, target: String,
                               page: @Composable ColumnScope.(Draft, Care) -> Unit) {
    val context = LocalContext.current
    val index = remember(owner) { reader.draftList(context, owner) }
    val care = rememberCare(reader, index)
    val editor = remember(owner, target) { reader.draft(owner, target, index) }
    LaunchedEffect(editor) { editor.load() }
    val name = if (target == "post") "Submit" else reader.answering(target.substringAfter(':'), editor)
    if (!editor.ready) {
        Bar(name, back = { reader.back() }, close = true)
        if (editor.failure.isEmpty()) WritingBones(target == "post")
        else Empty(Art.PEAK, "Couldn’t read your draft", "It is still on this phone, and nothing is written over it.") {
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
    val leaving = editor.leaving
    if (leaving != null && editor.overdue) {
        Bar(name, back = { reader.back() }, close = true)
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            Leaving(editor)
            Group("Your words") {
                Label(listOf("title", "url", "text").map { leaving.text(it) }.filter(String::isNotBlank).joinToString("\n"),
                    15f, Modifier.padding(horizontal = Gutter, vertical = 8.dp), height = 1.5f)
            }
        }
        return
    }
    page(editor, care)
    // Storage is quick as a rule. Only a wait someone would notice is worth a line.
    var slow by remember(editor) { mutableStateOf(false) }
    LaunchedEffect(editor.writing) { slow = false; if (editor.writing) { delay(700); slow = true } }
    if (slow && editor.writing && leaving == null) Note("Saving on this phone. The last words are not stored yet.", symbol = "Clock")
    // A reply that was kept beside the damage has a notice of its own.
    if (care.wrong && !editor.stranded) Damage(care, "The list of your drafts is damaged, so this one may be missing there. Repairing it keeps a copy of the damaged list.",
        "The list of your drafts can’t be read, so this one may be missing there.",
        "The list of your drafts is damaged, and there is no room to keep a copy of it. This draft may be missing there.")
    if (editor.failure.isNotEmpty()) Note(editor.failure, symbol = "Warning") {
        Action("Try again", tone = Tone.PLAIN, small = true) { editor.save() }
    }
}

/** How a list of drafts stands. It is only looked at until the person asks for its repair. */
@Stable
internal class Care {
    var state by mutableStateOf<DraftIndex.Mended?>(null)
    var presses by mutableIntStateOf(0)
    /** A list was damaged on this phone before, so a whole one may still lack a name. */
    var repaired by mutableStateOf(false)
    val wrong get() = state != null && state != DraftIndex.Mended.YES
}

@Composable
internal fun rememberCare(reader: Reader, index: DraftIndex?): Care {
    val care = remember(index) { Care() }
    LaunchedEffect(care, care.presses) {
        if (index == null) return@LaunchedEffect
        val state = if (care.presses == 0) index.look() else index.mend()
        care.repaired = index.repaired()
        care.state = state
        // Whoever pressed Repair may have left before it ended, so every look at a whole list does this.
        if (state == DraftIndex.Mended.YES) reader.relistDrafts(index)
    }
    return care
}

/** Says what is wrong with the list of drafts. When there is no room, another try would change nothing. */
@Composable
internal fun Damage(care: Care, damaged: String, unread: String, full: String) = when (care.state) {
    DraftIndex.Mended.DAMAGED -> Note(damaged, symbol = "Warning") { Action("Repair", tone = Tone.PLAIN) { care.presses++ } }
    DraftIndex.Mended.NO -> Note(unread, symbol = "Warning") { Action("Try again", tone = Tone.PLAIN) { care.presses++ } }
    DraftIndex.Mended.FULL -> Note(full, symbol = "Warning")
    else -> Unit
}

/** Said while storage has not answered, because until then nobody knows whether the words are gone. */
@Composable
internal fun Leaving(editor: Draft) =
    Note(if (editor.writing) "Throwing it away. This phone hasn’t answered yet." else "This phone didn’t answer, so we can’t tell if it is gone.",
        symbol = if (editor.writing) "Clock" else "Warning") {
        if (!editor.writing) Action("Try again", tone = Tone.PLAIN, small = true) { editor.save() }
    }

/** The names of what [owner] has started here. */
internal fun Reader.draftList(context: Context, owner: String) =
    DraftIndex(context.applicationContext, actions.draftKey(owner, "index")) { holdsDraft(owner, it) }

/** Says that the words [before] are gone, with a way back. [who] is the account they belong to, empty for a guest. */
internal fun Reader.thrownAway(owner: String, target: String, index: DraftIndex, before: JSONObject) {
    val who = account
    fun again() {
        foreground()?.launch {
            val draft = draft(owner, target, index)
            draft.load()
            if (account != who) return@launch
            when {
                !draft.ready || draft.leaving != null -> return@launch say("Couldn’t bring it back.", "Try again", ::again)
                // Words written since then are not swept away.
                draft.words || draft.conflict -> return@launch say("You have started a new one, so the old one stays away.")
            }
            draft.restore(before, true)
            val done = draft.confirmed()
            if (account != who) return@launch
            if (done) say("Draft brought back", "View") { open("@$target") }
            else say("It is back, but this phone hasn’t stored it yet.", "View") { open("@$target") }
        }
    }
    say("Draft thrown away", "Undo", ::again)
}

internal const val STILL_HERE = "Your words are still here. Throw them away if you don’t need them."

/**
 * Closes the page once the phone has stored these words, and says where they are. A reply that no list can name stays
 * open until the person leaves [anyway], because the button that leads back to it can go. There is always a way back to
 * a post.
 */
private fun Reader.leaveKept(editor: Draft, place: String, context: Context, anyway: Boolean) {
    val owner = account
    val here = path
    foreground()?.launch {
        fun current() = account == owner && path == here
        // The list may have been repaired since it was asked.
        if (editor.unlisted) editor.relist()
        val done = editor.confirmed()
        if (!current()) return@launch
        if (!done) return@launch say("This phone hasn’t stored the draft. Copy it before you leave.")
        if (editor.unlisted && !anyway && here != "@post") return@launch editor.strand()
        leaveForm {
            // The form on the site may have asked its own question first.
            if (editor.pending) return@leaveForm say("This phone hasn’t stored the draft. Copy it before you leave.")
            editor.agree()
            val words = listOf("title", "url", "text").map { editor.value.text(it) }.filter { it.isNotBlank() }.joinToString("\n")
            val lost = editor.unlisted
            unsaved = null
            back()
            if (lost) say("Saved on this phone. Open $place to find it.", "Copy") { context.copyPrivately(words) }
            else say("Draft kept", "View") { open("@drafts") }
        }
    }
}

/**
 * Closing the page with new words on it asks what should become of them. They are kept unless the answer is no. When a
 * damaged list of drafts can't lead to them afterwards, [place] says what does.
 */
@Composable
internal fun KeepDraft(reader: Reader, editor: Draft, target: String, written: Boolean, title: String, place: String) {
    val context = LocalContext.current
    // Words that were kept before and are still the same leave without a question.
    val asks = written && editor.undecided
    // The newest words may not be stored yet and the list of drafts can change while this is open, so the question only
    // says what keeping them will do. What follows says where they are.
    val text = "If you keep it, this phone stores it and you can finish it later."
    SideEffect {
        val owner = reader.account
        val here = reader.path
        fun current() = reader.account == owner && reader.path == here
        fun leave() { reader.unsaved = null; reader.back() }
        // The page stays until the phone has stored what was chosen, and a form left open on the site has its say too.
        reader.unsaved = if (!asks) null else Question(title, text, "Keep draft", "", other = "Throw away", loses = true,
            owner = owner,
            otherwise = { reader.leaveForm { reader.foreground()?.launch {
                if (!current()) return@launch
                val before = editor.value
                val done = editor.discarded { if (current()) reader.say("This phone is slow to answer. We’ll say when it is gone.") }
                if (reader.account != owner) return@launch
                if (!done) return@launch reader.say("Couldn’t throw it away, so it is still on this phone.")
                if (current()) leave()
                val who = owner.ifEmpty { GUEST_AUTHOR }
                reader.thrownAway(who, target, reader.draftList(context, who), before)
            } } }) { reader.leaveKept(editor, place, context, false) }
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

/** What was copied last, read only when someone asks to paste it. */
private fun Context.copied(): String {
    val clip = getSystemService(ClipboardManager::class.java)?.primaryClip?.takeIf { it.itemCount > 0 } ?: return ""
    return clip.getItemAt(0).let { it.text?.toString() ?: it.uri?.toString() }.orEmpty().trim()
}

/** One whole web address with a host that can exist. Letters outside ASCII may stand in it, as browsers copy them. */
internal fun fullLink(text: String): Boolean {
    if (text.any { it.isWhitespace() || it.isISOControl() || it in "<>\"" }) return false
    val split = Regex("(https?)://([^/?#]+)(.*)", RegexOption.IGNORE_CASE).matchEntire(text) ?: return false
    val (scheme, authority, rest) = split.destructured
    if ('@' in authority) return false
    val port = authority.substringAfterLast(':', "").takeIf { ':' in authority.substringAfterLast(']') }
    if (port != null && port.toIntOrNull() !in 1..65535) return false
    val name = if (port == null) authority else authority.dropLast(port.length + 1)
    val host = if (name.startsWith('[')) name else runCatching { java.net.IDN.toASCII(name) }.getOrDefault("")
    // Browsers take these too. They only stand aside for the check, and the link stays as it was copied.
    val tail = rest.map { if (it.code > 127 || it in "|{}[]^`") 'x' else it }.joinToString("")
    return articleUri(scheme.lowercase() + "://" + host.replace('_', 'x') + tail) != null
}

internal fun formatDraft(value: TextFieldValue, prefix: String, suffix: String = ""): TextFieldValue {
    val start = value.selection.min
    val end = value.selection.max
    if (value.text.length + prefix.length + suffix.length > 10000) return value
    val next = value.text.substring(0, start) + prefix + value.text.substring(start, end) +
        suffix + value.text.substring(end)
    return TextFieldValue(next, TextRange(start + prefix.length, end + prefix.length))
}

/** [after] within [limit]. Only what was put in is cut, so the words that stood behind it in [before] stay. */
internal fun fitting(before: String, after: String, limit: Int): String {
    if (after.length <= limit || after.length <= before.length) return after
    val head = before.commonPrefixWith(after)
    val tail = before.drop(head.length).commonSuffixWith(after.drop(head.length))
    var end = limit - tail.length
    if (end > 0 && after[end - 1].isHighSurrogate()) end--
    return if (end <= head.length) before else after.take(end) + tail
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
