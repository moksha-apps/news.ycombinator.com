package applet

import androidx.compose.runtime.*
import org.json.JSONObject

internal fun JSONObject.commentText(): String {
    val parts = optJSONArray("parts") ?: return ""
    return buildString {
        for (i in 0 until parts.length()) append(parts.optJSONObject(i)?.text("text").orEmpty())
    }
}

private class Match(val row: JSONObject, body: String, heading: String) {
    val heading = heading.lowercase()
    val search = (row.text("author") + " " + body).lowercase()
}

/** Any work place. */
internal const val ANY = "All"
internal const val VISA = "Visa help"

/** What people write for each choice. A post says more than one of them often enough. */
private val jobWords = mapOf(
    "Remote" to Regex("""\bremote\b"""),
    "On site" to Regex("""\b(?:on[- ]?site|in[- ]office|hybrid)\b"""),
    "Full time" to Regex("""\bfull[- ]?time\b"""),
    "Contract" to Regex("""\b(?:contract(?:or|ing)?s?|freelance)\b"""),
    "Intern" to Regex("""\bintern(?:s|ships?)?\b"""),
    VISA to Regex("""\bvisas?\b"""),
)
private val refused = Regex("""\b(?:no|not|non)[- ]remote\b""")

private fun offers(place: String, match: Match): Boolean {
    if (place == ANY) return true
    // The first line is where people say it. The rest of the post only counts when that line is silent.
    fun says(text: String, word: String) = jobWords.getValue(word).containsMatchIn(if (word == "Remote") text.replace(refused, "") else text)
    val text = match.heading.takeIf { says(it, "Remote") || says(it, "On site") } ?: match.search
    return when (place) {
        "Mixed" -> says(text, "Remote") && says(text, "On site") || "hybrid" in text
        "On-site" -> says(text, "On site")
        "Contract" -> says(match.heading, place)
        else -> says(text, place)
    }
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
    /** Only the posts of a hiring thread, without the replies. Off again to read it as a thread. */
    var jobs by mutableStateOf(false)
    /** The list or the thread has been chosen, so a refresh does not choose again. */
    var settled = false
    var location by mutableStateOf("")
    /** The work place. */
    var kind by mutableStateOf(ANY)
    var kinds by mutableStateOf(emptySet<String>())
    val narrowed get() = term.isNotBlank() || kind != ANY || kinds.isNotEmpty()

    fun everyJob() {
        term = ""
        kind = ANY
        kinds = emptySet()
    }
    private var source: List<JSONObject>? = null
    private var index = emptyList<Match>()

    /** Everything back to the thread as the site orders it. What was new stays known. */
    fun clear() {
        closeSearch()
        everyJob()
        location = ""
        newest = false
        freshFirst = false
        freshOnly = false
    }

    fun closeSearch() {
        open = false
        term = ""
        at = 0
    }

    /** Any of the chosen kinds of contract, and help with a visa when that is asked for too. */
    private fun wanted(match: Match): Boolean {
        val contracts = kinds - VISA
        return (contracts.isEmpty() || contracts.any { jobWords.getValue(it).containsMatchIn(match.search) }) &&
            (VISA !in kinds || jobWords.getValue(VISA).containsMatchIn(match.search))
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
        if (freshOnly || jobs || query.isNotEmpty()) {
            val matches = index.asSequence().filter {
                (!freshOnly || fresh(it.row)) && (!jobs || isPost(it.row) &&
                    it.heading.contains(location.trim(), ignoreCase = true) && offers(kind, it) && wanted(it)) && it.search.contains(query)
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

    companion object {
        /** A deleted post has no author. */
        fun isPost(row: JSONObject) = row.optInt("depth") == 0 && row.text("author").isNotEmpty()
    }
}

internal fun Reader.loadNextPart() {
    val total = detail?.optInt("parts")?.coerceIn(1, 12) ?: return
    if (route == "/item" && previewAge == null && rows != null &&
        partsLoaded == parts && parts < total) parts++
}
