package applet

import android.content.Context
import android.view.ViewGroup
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import computer.nirvana.moksha.runtime.ExpandableLinkPanel
import kotlinx.coroutines.CancellationException
import org.json.JSONObject

/** Navigation waits for the exact outside page to leave. Save and Share can stay over it. */
internal fun interface LeaveArticle { fun open(action: () -> Unit) }

/** A public story can open before the first account check. Never reassign an existing visit. */
internal class ArticleReader(initial: String?) {
    var owner by mutableStateOf(initial)
        private set

    fun confirm(proven: String) {
        if (owner == null) owner = proven
    }
}

private enum class ArticleSize { LINE, STORY, DISCUSSION }

/** One source per visit. Following a link in the publisher's page cannot change the target of a button. */
internal class ArticlePanel(
    context: Context, private val reader: Reader, settings: Appearance,
    private val story: JSONObject, private val identity: ArticleReader, private val leave: LeaveArticle
) : ExpandableLinkPanel {
    private val owner get() = identity.owner
    private val id = story.text("id")
    private val scroll = LazyListState()
    private var mode by mutableStateOf(ArticleSize.STORY)
    private var preview by mutableStateOf<Preview?>(null)
    private class Preview(val rows: List<JSONObject>, val form: Boolean)

    override val view = ComposeView(context).apply {
        layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindow)
        setContent {
            NewsStyle(settings) {
                when (reader.searcher) {
                    null -> Label(if (reader.accountUnavailable) "Return to Hacker News to check your account."
                        else "Checking your account…", Modifier.padding(Gutter))
                    owner -> CompositionLocalProvider(LocalProof provides owner) { StoryPanel() }
                    else -> Label("Your account changed. Return to Hacker News to reopen the story.", Modifier.padding(Gutter))
                }
            }
        }
    }

    override fun compact(short: Boolean) {
        if (mode != ArticleSize.DISCUSSION) mode = if (short) ArticleSize.LINE else ArticleSize.STORY
    }

    override fun back(): Boolean {
        if (!isExpanded()) return false
        mode = ArticleSize.STORY
        return true
    }

    override fun expand() {
        if (owner != null && reader.searcher == owner) mode = ArticleSize.DISCUSSION
    }

    override fun isExpanded() = owner != null && reader.searcher == owner && mode == ArticleSize.DISCUSSION

    private fun tapTitle() {
        if (mode == ArticleSize.STORY) expand() else mode = ArticleSize.STORY
    }

    private fun full() = leave.open {
        if (reader.route != "/item" || reader.threadStory?.text("id") != id) reader.item(id)
    }

    @Composable
    private fun StoryPanel() {
        val tucked = mode == ArticleSize.LINE
        val expanded = isExpanded()
        Column(Modifier.fillMaxWidth().background(card)) {
            Row(Modifier.fillMaxWidth().pointerInput(Unit) {
                var dy = 0f
                val threshold = 24.dp.toPx()
                detectVerticalDragGestures(
                    onDragStart = { dy = 0f },
                    onDragEnd = {
                        if (dy < -threshold) expand()
                        if (dy > threshold) mode = if (mode == ArticleSize.DISCUSSION) ArticleSize.STORY else ArticleSize.LINE
                    }
                ) { change, distance ->
                    change.consume()
                    dy += distance
                }
            }.clickable(role = Role.Button, onClickLabel = when {
                tucked -> "Show story actions"
                expanded -> "Collapse discussion"
                else -> "Show discussion"
            }) { tapTitle() }.heightIn(min = 44.dp).padding(horizontal = Gutter, vertical = 5.dp),
                Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                if (tucked) Symbol("Discussion", muted, 18)
                Column(Modifier.weight(1f)) {
                    Label(story.text("title"), 16f, weight = FontWeight.Bold, lines = if (tucked) 1 else 2, height = 1.3f)
                    if (!tucked) {
                        val detail = listOf(story.text("domain"), compactAge(story.text("age")))
                            .filter(String::isNotBlank).joinToString(" · ")
                        if (detail.isNotEmpty()) Label(detail, 13f, color = muted, lines = 1)
                    }
                }
                Symbol(if (expanded) "Down" else "Up", muted, 20)
            }
            if (!tucked) Box(Modifier.fillMaxWidth().padding(start = Gutter, end = 4.dp)) {
                Marks(story, reader, null, leave, ::expand)
            }
            SaveReceipt()
            if (!expanded) return@Column
            Divider()
            Row(Modifier.fillMaxWidth().padding(start = Gutter, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Label(story.text("comments").ifBlank { if (story.jobRow) "Job" else "Discussion" }, 15f,
                    Modifier.weight(1f), weight = FontWeight.Bold, lines = 1)
                IconAction("Full", "Open full discussion") { full() }
            }
            Divider()
            if (story.jobRow) {
                Action("Open job details", Modifier.fillMaxWidth().padding(Gutter)) { full() }
                return@Column
            }
            var failed by remember { mutableStateOf(false) }
            var retry by remember { mutableIntStateOf(0) }
            val foreground = reader.foreground()
            LaunchedEffect(retry, foreground) {
                if (foreground == null) return@LaunchedEffect
                if (preview != null) return@LaunchedEffect
                failed = false
                fun current() = isExpanded() && reader.foreground() === foreground
                try {
                    val result = reader.sidePages.load("thread", id, ::current) { rows ->
                        val info = rows.first()
                        require(info.text("id") == id && info.getInt("count") == rows.size - 1)
                        Preview(rows.drop(1), info.optBoolean("form"))
                    }
                    if (current()) preview = result
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) { if (current()) failed = true }
            }
            val page = preview
            val rows = page?.rows?.filter { reader.preferences?.accepts(it) != false }
            val options = remember { Opened<JSONObject?>(null) }
            var selected by options
            Sheet(selected, { selected = null }, options::tap) { row ->
                val author = row.text("author")
                val target = row.text("id")
                fun close() { selected = null }
                SheetTitle(if (author.isNotEmpty() && author == reader.account) "Your comment" else author.ifBlank { "Comment" })
                CommentTools(reader, row, leave, ::close)
                Entry("Open in full discussion", symbol = "Discussion") { close(); leave.open { reader.wholeThread(id, target) } }
                val parent = row.text("parent")
                if (parent.isNotBlank()) Entry("Go to parent", symbol = "Parent") { close(); leave.open { reader.wholeThread(id, parent) } }
                if (author.isNotBlank()) Entry("View $author", symbol = "Me") { close(); leave.open { reader.user(author) } }
            }
            LazyColumn(Modifier.fillMaxWidth().weight(1f), state = scroll) {
                when {
                    failed -> item {
                        Column(Modifier.fillMaxWidth().padding(Gutter)) {
                            Label("Couldn’t load a preview of the discussion.", size = 16)
                            Action("Try again", Modifier.fillMaxWidth()) { retry++ }
                        }
                    }
                    rows == null -> item { Loading { repeat(4) { CommentBones(it % 2) } } }
                    rows.isEmpty() -> item {
                        Label(if (page.rows.isEmpty()) "No comments yet." else "No comments to show here.",
                            Modifier.padding(Gutter), color = muted)
                    }
                    else -> items(rows, key = { it.text("id") }) { row -> CommentPreview(row, page.form) { selected = row } }
                }
                item { Action("Open full discussion", Modifier.fillMaxWidth().padding(Gutter), Tone.PLAIN, "Full") { full() } }
            }
            if (page?.form == true) Foot {
                Action("Add a comment", Modifier.fillMaxWidth(), symbol = "Reply") { leave.open { reader.answer(id) } }
            }
        }
    }

    /** The applet's usual message is covered by the publisher. Never surface an unrelated action here. */
    @Composable
    private fun SaveReceipt() {
        val result = reader.said?.takeIf { message ->
            val saved = message.savedId
            saved != null && (saved == id || preview?.rows?.any { it.text("id") == saved } == true)
        }
        Passing(result, result?.text.orEmpty(), { if (reader.said === result) reader.said = null },
            result?.offer.orEmpty(), Modifier.padding(bottom = if (result == null) 0.dp else 8.dp)) {
            if (reader.said === it && reader.searcher == owner) {
                reader.said = null
                it.act()
            }
        }
    }

    @Composable
    private fun CommentPreview(row: JSONObject, open: Boolean, options: () -> Unit) {
        val target = row.text("id")
        val author = row.text("author")
        val depth = row.optInt("depth").coerceIn(0, 4)
        val rail = edge
        Column(Modifier.fillMaxWidth().drawBehind {
            repeat(depth) { index ->
                val x = (17 + index * 13).dp.toPx()
                drawLine(rail, Offset(x, 0f), Offset(x, size.height), 1.dp.toPx())
            }
        }.padding(start = Gutter + (depth * 13).dp, end = 4.dp)) {
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
                Label(author.ifEmpty { "Comment" }, 14f, Modifier.weight(1f, false), weight = FontWeight.Bold, lines = 1)
                if (author.isNotEmpty() && author == story.text("submitter")) Label("Author", size = 13, color = accent)
                Label(compactAge(row.text("age")), size = 13, color = muted, lines = 1)
                Spacer(Modifier.weight(1f))
                IconAction("More", "Comment options", action = options)
            }
            Rich(row.optJSONArray("parts"), reader, Modifier.padding(end = Gutter - 4.dp), 15.5f, onLink = { url ->
                leave.open { reader.link(url) }
            })
            if (row.optBoolean("tooLong")) Action("Read the whole comment", tone = Tone.PLAIN) {
                leave.open { reader.fullComment(target) }
            }
            Row(Modifier.offset(x = (-10).dp)) {
                val vote = reader.actions.voteOf(row)
                if (vote.act != null) Small("Upvote", "Vote", vote.on, description = vote.spoken, sure = vote.known) {
                    leave.open { reader.actions.voteOf(row).takeIf { Vote.looks.equivalent(it, vote) }?.act?.invoke() }
                }
                if (open && row.optBoolean("replyLink")) Small("Reply", "Reply") { leave.open { reader.answer(target) } }
            }
        }
    }
}
