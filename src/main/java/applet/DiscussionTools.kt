package applet

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import org.json.JSONObject

internal fun JSONObject.commentText(): String {
    val parts = optJSONArray("parts") ?: return ""
    return buildString {
        for (i in 0 until parts.length()) append(parts.optJSONObject(i)?.text("text").orEmpty())
    }
}

private val hiringTitle = Regex("""^Ask HN:\s*Who is hiring\?""", RegexOption.IGNORE_CASE)
internal val Reader.isHiring get() = detail?.optJSONObject("head")?.optJSONObject("story")?.let {
    it.text("submitter") == "whoishiring" && hiringTitle.containsMatchIn(it.text("title"))
} == true

private class Match(val row: JSONObject, body: String, val heading: String) {
    val search = (row.text("author") + " " + body).lowercase()
}

private fun jobKind(kind: String) = when (kind) {
    "Remote" -> Regex("""\bremote\b""")
    "On-site" -> Regex("""\bon[- ]?site\b""")
    "Contract" -> Regex("""\bcontract(?:or|ing)?s?\b""")
    else -> null
}

internal class DiscussionFilter {
    var since by mutableStateOf<Long?>(null)
    var freshOnly by mutableStateOf(false)
    fun fresh(row: JSONObject): Boolean {
        val cutoff = since ?: return false
        return cutoff > 0 && row.optLong("publishedAt") > cutoff
    }
    var open by mutableStateOf(false)
    var term by mutableStateOf("")
    var newest by mutableStateOf(false)
    var jobs by mutableStateOf(false)
    var location by mutableStateOf("")
    var kind by mutableStateOf("All")
    private var source: List<JSONObject>? = null
    private var index = emptyList<Match>()

    fun apply(rows: List<JSONObject>, collapsed: Map<String, Boolean>): List<JSONObject> {
        if (!freshOnly && !jobs && term.isBlank() && !newest) return visibleThread(rows, collapsed)
        if (source !== rows) {
            index = rows.map { row ->
                val text = row.commentText()
                Match(row, text, text.substringBefore('\n').take(500))
            }
            source = rows
        }
        val query = term.trim().lowercase()
        val kindPattern = jobKind(kind)
        if (freshOnly || jobs || query.isNotEmpty()) {
            val matches = index.asSequence().filter {
                (!freshOnly || fresh(it.row)) && (!jobs || it.row.optInt("depth") == 0 &&
                    it.heading.contains(location.trim(), ignoreCase = true) &&
                    kindPattern?.containsMatchIn(it.heading.lowercase()) != false) && it.search.contains(query)
            }.map { it.row }.toList()
            return if (newest) matches.sortedByDescending { it.optLong("id") } else matches
        }
        // Sort entire branches so children cannot slip under an unrelated parent.
        val groups = mutableListOf<MutableList<JSONObject>>()
        for (row in rows) {
            if (groups.isEmpty() || row.optInt("depth") == 0) groups.add(mutableListOf())
            groups.last().add(row)
        }
        return visibleThread(groups.sortedByDescending { it.first().optLong("id") }.flatten(), collapsed)
    }
}

internal fun Reader.loadNextPart() {
    val total = detail?.optInt("parts")?.coerceIn(1, 12) ?: return
    if (route == "/item" && previewAge == null && rows != null &&
        partsLoaded == parts && parts < total) parts++
}

@Composable
private fun SearchCoverage(reader: Reader) {
    val detail = reader.detail ?: return
    val count = reader.rows?.size ?: return
    val total = detail.optInt("parts").coerceIn(1, 12)
    val available = detail.optInt("total").coerceAtLeast(count)
    val extra = detail.optJSONObject("rest")?.optInt("count") ?: 0
    val label = when {
        reader.previewAge != null -> "Searching a preview of $count comments"
        reader.partsLoaded < total -> "Searching $count of $available comments on this page"
        else -> "Searching $count comments on this page"
    }
    Label(label, size = 12, color = muted)
    if (reader.previewAge != null) return
    when {
        reader.partsLoaded < reader.parts && reader.partsLoaded < total ->
            if (reader.failure.isEmpty()) Label("Loading more comments…", size = 12, color = muted)
            else Action("Retry comments", tone = Tone.PLAIN) { reader.refresh() }
        reader.parts < total -> Action("Search more comments", tone = Tone.PLAIN) { reader.loadNextPart() }
        extra > 0 -> Label("$extra more on the website are outside this search.", size = 12, color = muted)
    }
}

@Composable
internal fun DiscussionTools(reader: Reader) {
    val filter = reader.threadFilter
    val hiring = reader.isHiring
    Column(Modifier.fillMaxWidth().padding(horizontal = Gutter, vertical = 6.dp)) {
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (hiring) Chip("Job listings", filter.jobs) {
                filter.jobs = !filter.jobs
                filter.open = filter.jobs
            }
            Chip("Find", filter.open) {
                filter.open = !filter.open
                if (!filter.open) { filter.term = ""; filter.jobs = false }
            }
            if ((filter.since ?: 0) > 0) Chip("New since last visit", filter.freshOnly) {
                filter.freshOnly = !filter.freshOnly
            }
            Chip("Newest first", filter.newest) { filter.newest = !filter.newest }
            if (hiring) Chip("Other months") { reader.open("/submitted?id=whoishiring") }
        }
        if (filter.open) {
            Input(filter.term, if (filter.jobs) "Company, role or keyword" else "Find text or author",
                Modifier.fillMaxWidth(), "Search") { filter.term = it.take(150) }
            SearchCoverage(reader)
            if (filter.jobs) {
                Input(filter.location, "Location", Modifier.fillMaxWidth()) { filter.location = it.take(80) }
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (kind in listOf("All", "Remote", "On-site", "Contract")) {
                        Chip(kind, filter.kind == kind) { filter.kind = kind }
                    }
                }
            }
        }
    }
}

@Composable
internal fun JobSummary(row: JSONObject, reader: Reader) {
    val text = remember(row) { row.commentText().trim() }
    Column(Modifier.fillMaxWidth().clickable { reader.item(row.text("id")) }.padding(Gutter),
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Heading(text.substringBefore('|').substringBefore('\n').take(120).ifBlank { row.text("author") })
        Label(text, lines = 5)
        Label("Original comment  ·  " + row.text("author"), size = 13, color = accent)
    }
    Divider()
}

@Composable
internal fun CommentActions(row: JSONObject, reader: Reader) {
    val context = LocalContext.current
    val id = row.text("id")
    val body = remember(row) { row.commentText() }
    val link = "https://news.ycombinator.com/item?id=$id"
    var visible by remember(id) { mutableStateOf(false) }
    Action("More", tone = Tone.PLAIN) { visible = true }
    if (visible) Sheet(true, { visible = false }) {
        SheetTitle(row.text("author").ifBlank { "Comment" }, row.text("age"))
        ItemActions(reader, row) { visible = false }
        if (body.isNotBlank()) {
            Entry("Copy comment", symbol = "Copy") {
                context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("Comment", body))
                visible = false
            }
            Entry(if (id in reader.library.ids) "Edit bookmark" else "Save comment", symbol = "Saved") {
                visible = false
                reader.keep(JSONObject().put("id", id).put("submitter", row.text("author"))
                    .put("publishedAt", row.optLong("publishedAt")).put("title", body.take(1400)).put("comment", true))
            }
        }
        val author = row.text("author")
        if (author.isNotBlank()) Entry("Mute $author") { reader.preferences?.mute(Mute.AUTHOR, author); visible = false }
        Entry("Share comment link", symbol = "Share") { visible = false; share(context, link) }
        Entry("Open on Hacker News", symbol = "Website") { visible = false; reader.site("/item?id=$id") }
    }
}

@Composable
internal fun ItemActions(reader: Reader, row: JSONObject, close: () -> Unit) {
    if (reader.account.isBlank() || reader.path.startsWith("@") || reader.previewAge != null) return
    val id = row.text("id")
    val remove = row.optBoolean("canUnfavorite")
    if (remove != row.optBoolean("canFavorite")) {
        val label = if (remove) "Remove public favorite" else "Favorite publicly"
        Entry(label, "On Hacker News") {
            close()
            reader.actions.ask(label, "setFavorite", (if (remove) "unfavorite:" else "favorite:") + id,
                JSONObject().put("id", id).put("undo", remove))
        }
    }
    // Leave the final review and submission on the live site. No privileged URLs cross the page boundary.
    val own = row.text("author").ifEmpty { row.text("submitter") } == reader.account
    for ((key, label) in listOf("canEdit" to "Edit", "canDelete" to "Review deletion",
        "canDownvote" to "Downvote", "canFlagComment" to "Flag", "canVouch" to "Vouch")) {
        if (!row.optBoolean(key) || own != (key == "canEdit" || key == "canDelete")) continue
        Entry(label, "Review on Hacker News", arrow = true) { close(); reader.site("/item?id=$id") }
    }
}
