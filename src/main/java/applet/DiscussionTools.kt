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
    /** Branches with something new come first. */
    var freshFirst by mutableStateOf(false)
    /** The match the arrows stand on. */
    var at by mutableIntStateOf(0)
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

    /** Everything back to the thread as the site orders it. What was new stays known. */
    fun clear() {
        closeSearch()
        jobs = false
        location = ""
        kind = "All"
        newest = false
        freshFirst = false
        freshOnly = false
    }

    fun closeSearch() {
        open = false
        term = ""
        at = 0
    }

    fun apply(rows: List<JSONObject>, collapsed: Map<String, Boolean>): List<JSONObject> {
        if (!freshOnly && !jobs && term.isBlank() && !newest && !freshFirst) return visibleThread(rows, collapsed)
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
        val sorted = if (newest) groups.sortedByDescending { it.first().optLong("id") } else groups.sortedByDescending { it.any(::fresh) }
        return visibleThread(sorted.flatten(), collapsed)
    }
}

internal fun Reader.loadNextPart() {
    val total = detail?.optInt("parts")?.coerceIn(1, 12) ?: return
    if (route == "/item" && previewAge == null && rows != null &&
        partsLoaded == parts && parts < total) parts++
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
