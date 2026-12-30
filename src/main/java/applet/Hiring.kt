package applet

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import org.json.JSONObject

// The monthly hiring threads, read as a list of posts instead of one long discussion.

/** The account that posts the threads. Its submissions are the list of months. */
internal const val HIRING = "/submitted?id=whoishiring"
private const val JOBS = "Who is hiring?"

private val hiringTitle = Regex("""^Ask HN:\s*(Who is hiring\?|Who wants to be hired\?|Freelancer\? Seeking freelancer\?)\s*(?:\((.+)\))?""",
    RegexOption.IGNORE_CASE)

private fun hiringName(story: JSONObject?): Pair<String, String>? {
    val title = hiringTitle.find(story?.text("title").orEmpty()) ?: return null
    return title.groupValues[1] to title.groupValues[2]
}

internal val Reader.isHiring get() = threadStory?.let { it.text("submitter") == "whoishiring" && hiringName(it) != null } == true

/** The thread shows as a list of posts. */
internal val Reader.onBoard get() = threadFilter.jobs && isHiring

/** Goes to this month's thread as soon as the list of months is there. */
internal fun Reader.openHiring() {
    open(HIRING)
    seekingHiring = true
}

/** The page while the latest thread is looked up. */
@Composable
internal fun HiringSearch(reader: Reader) {
    LaunchedEffect(reader.rows, reader.failure) {
        val latest = reader.rows?.let { rows -> rows.filter { hiringName(it) != null }.also { reader.hiringThreads = it.map(::publicRow) } }
            ?.firstOrNull { hiringName(it)?.first.equals(JOBS, ignoreCase = true) }
        if (latest != null) reader.replace("/item?id=" + latest.text("id"))
        // Without one the list itself, or what went wrong with it, is the answer.
        else if (reader.rows != null || reader.failure.isNotEmpty()) reader.seekingHiring = false
    }
    JobBones()
}

@Composable
internal fun JobBones() = Loading {
    repeat(7) {
        Column(Modifier.padding(horizontal = Gutter, vertical = 13.dp)) {
            Bone(.4f + it % 3 * .08f, size = 16)
            Bone(.62f, size = 13)
            Spacer(Modifier.height(4.dp))
            Bone(1f, size = 14)
            Bone(.7f, size = 14)
        }
        Divider()
    }
}

// ---- The posts ------------------------------------------------------------

private val webAddress = Regex("""\(?\s*https?://\S+""")

/** What a post says about itself. People write the first line as "Company | Role | Place", or as "Location: …". */
private class JobPost(row: JSONObject) {
    val title: String
    val facts: String
    val body: String
    val structured: Boolean

    init {
        val text = row.commentText().trim()
        val first = text.substringBefore('\n').replace(webAddress, "").trim()
        val parts = first.split('|').map { it.trim(' ', '-', '–', '—', '•') }.filter { it.isNotEmpty() }
        val place = location.find(text)?.groupValues?.get(1)?.trim().orEmpty()
        structured = parts.size > 1 && parts[0].length <= 80
        title = if (structured) parts[0] else row.text("author")
        facts = if (structured) parts.drop(1).joinToString(" · ") else place.take(80)
        body = (if (structured) text.substringAfter('\n', "") else text).replace(Regex("""\s+"""), " ").trim()
    }

    /** The part of the post around the first word that was looked for. */
    fun excerpt(term: String): String {
        val word = term.trim().split(' ').firstOrNull { it.isNotEmpty() } ?: return body
        val found = body.indexOf(word, ignoreCase = true)
        if (found < 80) return body
        val start = body.lastIndexOf(". ", found).let { if (it < 0 || found - it > 80) body.indexOf(' ', found - 40) else it + 1 }
        return "…" + body.substring(start.coerceIn(0, found)).trimStart()
    }

    private companion object {
        val location = Regex("""(?i)^\W*location:\s*(.+?)\s*(?:\n|remote:|willing to)""")
    }
}

@Composable
internal fun JobRow(row: JSONObject, reader: Reader) {
    val post = remember(row) { JobPost(row) }
    val term = reader.threadFilter.term
    Column(Modifier.fillMaxWidth().clickable(role = Role.Button) { reader.item(row.text("id")) }.padding(horizontal = Gutter, vertical = 11.dp)) {
        Label(post.title, 16f, weight = FontWeight.Medium, lines = 2)
        if (post.facts.isNotEmpty()) Label(post.facts, 13.5f, color = muted, lines = 2)
        val excerpt = remember(post, term) { post.excerpt(term) }
        if (excerpt.isNotEmpty()) SearchMatch(excerpt, term, Modifier.padding(top = 4.dp), excerpt = true, tint = ink)
    }
    Divider()
}

/** The head of one post's own page. Its replies follow as in any thread. */
@Composable
internal fun JobHead(comment: JSONObject, reader: Reader) {
    val text = remember(comment) { comment.commentText().trim() }
    val post = remember(comment) { JobPost(comment) }
    // The first line is the heading, so the text starts after it.
    val split = post.structured
    Column(Modifier.fillMaxWidth().padding(Gutter)) {
        if (split) Label(text.substringBefore('\n').replace(webAddress, "").trim(' ', '|'), 18f, Modifier.semantics { heading() }, weight = FontWeight.Bold, height = 1.35f)
        val age = compactAge(comment.text("age")).let { if (it.isEmpty() || it == "now") it else "$it ago" }
        Box(Modifier.heightIn(min = 44.dp).clickable(role = Role.Button, onClickLabel = "Open the person") { reader.user(comment.text("author")) },
            Alignment.CenterStart) {
            Label(listOf(comment.text("author"), age).filter { it.isNotEmpty() }.joinToString(" · "), 13.5f, color = muted)
        }
        val parts = remember(comment) { if (split) afterFirstLine(comment.optJSONArray("parts")) else comment.optJSONArray("parts") }
        // An address in the heading would not open, so it stands under it.
        if (split) remember(comment) { firstLink(comment.optJSONArray("parts")) }?.let { url ->
            Action(url.substringAfter("://").removePrefix("www.").trimEnd('/').take(60), Modifier.offset(x = (-10).dp), Tone.PLAIN, symbol = "Link", small = true) { reader.link(url) }
        }
        Rich(parts, reader, Modifier.fillMaxWidth(), 16f, 1.55f)
        val whole = comment.optJSONObject("onStory")?.text("id").orEmpty()
        if (whole.isNotEmpty()) Action("Open in the thread", Modifier.padding(top = 20.dp).fillMaxWidth()) {
            reader.wholeThread(whole, comment.text("id"))
        }
    }
    val replies = reader.rows.orEmpty().size
    if (replies > 0) Heading(if (replies == 1) "1 reply" else "${grouped(replies)} replies")
}

private fun firstLink(parts: org.json.JSONArray?): String? {
    for (i in 0 until (parts?.length() ?: 0)) {
        val part = parts!!.getJSONObject(i)
        if (part.text("href").isNotEmpty()) return part.text("href")
        if ('\n' in part.text("text")) return null
    }
    return null
}

private fun afterFirstLine(parts: org.json.JSONArray?): org.json.JSONArray {
    val rest = org.json.JSONArray()
    var past = false
    for (i in 0 until (parts?.length() ?: 0)) {
        val part = parts!!.getJSONObject(i)
        val text = part.text("text")
        if (past) rest.put(part)
        else if ('\n' in text) {
            past = true
            val left = text.substringAfter('\n').trimStart('\n')
            if (left.isNotEmpty()) rest.put(JSONObject(part.toString()).put("text", left))
        }
    }
    return rest
}

/** The comment is a post in a hiring thread, not an answer to one. */
internal fun isJobPost(comment: JSONObject?): Boolean {
    val story = comment?.optJSONObject("onStory") ?: return false
    val parent = comment.text("parent")
    return hiringName(story) != null && (parent.isEmpty() || parent == story.text("id"))
}
internal fun jobTitle(comment: JSONObject) = JobPost(comment).title

/** A post kept on the phone goes by its first line. */
internal fun jobAsStory(comment: JSONObject): JSONObject = JSONObject().put("id", comment.text("id"))
    .put("title", comment.commentText().trim().substringBefore('\n').take(200)).put("submitter", comment.text("author"))
    .put("age", comment.text("age")).put("publishedAt", comment.optLong("publishedAt"))

// ---- The bar and the filters ----------------------------------------------

/** All posts are here. Until then a count says so. */
private val Reader.allPosts get() = detail?.let { partsLoaded >= it.optInt("parts", 1).coerceIn(1, 12) && it.optJSONObject("rest") == null } == true &&
    more.isEmpty()

@Composable
internal fun HiringBar(reader: Reader, back: () -> Unit) {
    val filter = reader.threadFilter
    val rows = reader.rows.orEmpty()
    val (name, month) = hiringName(reader.threadStory) ?: return
    val total = remember(rows) { rows.count(DiscussionFilter::isPost) }
    val shown = remember(rows, filter.term, filter.kind, filter.kinds) { reader.displayedRows(rows).size }
    val filters = remember { Opened(false) }
    var narrowing by filters
    val months = remember { Opened(false) }
    var choosing by months
    // A filter over half the posts would hide the other half, so all of them are read at once.
    LaunchedEffect(reader.partsLoaded, reader.parts, reader.previewAge) { reader.loadNextPart() }
    val soFar = if (reader.allPosts) "" else " so far"
    val count = when {
        reader.rows == null -> ""
        filter.narrowed -> "${grouped(shown)} of ${grouped(total)} posts$soFar"
        else -> plural(total, "post") + soFar
    }
    Bar(name, detail = listOf(if (filter.narrowed) "" else month, count).filter { it.isNotEmpty() }.joinToString(" · "), back = back) {
        IconAction("Calendar", "Other months") { if (reader.hiringThreads.isEmpty()) reader.open(HIRING) else choosing = true }
        IconAction("Search", "Search posts") { narrowing = true }
    }
    Chips {
        Chip("Filter", filter.narrowed, symbol = "Filter", role = Role.Button) { narrowing = true }
        if (!filter.narrowed) for (choice in listOf("Remote", "On site", "Contract")) Chip(choice, role = Role.Button) {
            if (choice == "Contract") filter.kinds = setOf(choice) else filter.kind = choice
        } else {
            if (filter.term.isNotBlank()) Chip(filter.term.trim(), true, role = Role.Button, remove = true, description = "Remove ${filter.term.trim()}") { filter.term = "" }
            if (filter.kind != ANY) Chip(filter.kind, true, role = Role.Button, remove = true, description = "Remove ${filter.kind}") { filter.kind = ANY }
            for (kind in filter.kinds) Chip(kind, true, role = Role.Button, remove = true, description = "Remove $kind") { filter.kinds -= kind }
        }
    }
    Divider()
    Sheet(filter.takeIf { narrowing }, { narrowing = false }, filters::tap) { NarrowJobs(it, shown, soFar) { narrowing = false } }
    Sheet(reader.hiringThreads.takeIf { choosing }, { choosing = false }, months::tap) { threads ->
        SheetTitle("Choose a thread")
        for (thread in threads.take(18)) {
            val (kind, date) = hiringName(thread) ?: continue
            Entry("$kind $date".trim(), chosen = thread.text("id") == reader.threadStory?.text("id")) {
                choosing = false
                if (thread.text("id") != reader.threadStory?.text("id")) reader.replace("/item?id=" + thread.text("id"))
            }
        }
    }
}

@Composable
internal fun ColumnScope.NarrowJobs(filter: DiscussionFilter, shown: Int, soFar: String, done: () -> Unit) {
    SheetTitle("Narrow the list")
    Column(Modifier.padding(horizontal = Gutter)) {
        Field("Words to look for", Modifier.padding(top = 12.dp), help = "Looks through the whole post") { Input(filter.term, "", symbol = "Search", submit = done) { filter.term = it } }
        Label("Work place", 13.5f, Modifier.padding(top = 12.dp), weight = FontWeight.Bold)
    }
    Chips { for (place in listOf(ANY, "Remote", "On site", "Mixed")) Chip(if (place == ANY) "Any" else place, filter.kind == place) { filter.kind = place } }
    Label("Kind", 13.5f, Modifier.padding(start = Gutter, end = Gutter, top = 8.dp), weight = FontWeight.Bold)
    Chips {
        for (kind in listOf("Full time", "Contract", "Intern", VISA)) Chip(kind, kind in filter.kinds, role = Role.Checkbox) {
            filter.kinds = if (kind in filter.kinds) filter.kinds - kind else filter.kinds + kind
        }
    }
    Action(if (shown == 0) "No posts match" else "Show ${plural(shown, "post")}$soFar", Modifier.fillMaxWidth().padding(Gutter), Tone.MAIN, action = done)
}

@Composable
internal fun NoJobs(reader: Reader) {
    val filter = reader.threadFilter
    val total = reader.rows.orEmpty().count(DiscussionFilter::isPost)
    if (total == 0) return Empty(Art.STILL, "No posts yet", "The thread has just opened. Posts arrive through the day.")
    val words = filter.term.trim().let { if (it.isEmpty()) "" else " mention “$it”" }
    val rest = (listOf(filter.kind).filter { it != ANY }.map { if (it == "Mixed") "mixed work" else it.lowercase() + " work" } +
        filter.kinds.map { it.lowercase() }).joinToString(" and ")
    Empty(Art.STILL, "No posts match", "None of the ${plural(total, "post")}${if (reader.allPosts) "" else " read so far"}" +
        (if (words.isEmpty()) " offer $rest" else words + if (rest.isEmpty()) "" else " with $rest") + ".") {
        Action("Clear filters") { filter.everyJob() }
    }
}

@Composable
internal fun HiringEnd(reader: Reader) = Column {
    // Nothing matched. The way out of the filters stands above.
    if (reader.displayedRows(reader.rows.orEmpty()).isEmpty()) return@Column
    reader.detail?.optJSONObject("rest")?.let { rest ->
        Action("Read ${rest.optInt("count")} more on Hacker News", Modifier.fillMaxWidth().padding(start = Gutter, end = Gutter, top = Gutter), symbol = "Website") {
            reader.showRest(rest.text("after"))
        }
    }
    Action("Open the whole thread", Modifier.fillMaxWidth().padding(Gutter)) {
        reader.threadFilter.everyJob()
        reader.threadFilter.jobs = false
        reader.scroll.requestScrollToItem(0)
    }
}
