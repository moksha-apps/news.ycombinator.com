package applet

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import java.time.ZoneId

private val qualifier = Regex("""(?i)^(author:|story:|site:|points>|comments>)(\S+)$""")

internal class ArchiveFilters(query: String) {
    private val tokens = query.trim().split(Regex("""\s+"""))
    private val terms = tokens.mapNotNull { qualifier.matchEntire(it) }.associate {
        it.groupValues[1].lowercase() to it.groupValues[2]
    }
    val keywords = tokens.filterNot { qualifier.matches(it) }.joinToString(" ")
    var name by mutableStateOf(terms["author:"].orEmpty())
    var site by mutableStateOf(terms["site:"].orEmpty())
    var story by mutableStateOf(terms["story:"].orEmpty())
    var points by mutableStateOf(minimum("points>"))
    var comments by mutableStateOf(minimum("comments>"))
    private fun minimum(token: String) = terms[token]?.toIntOrNull()?.let { (it + 1).toString() }.orEmpty()

    fun build(): String? {
        val id = story.trim().removePrefix("https://news.ycombinator.com/item?id=").substringBefore('#')
        val host = site.lowercase().trim().removePrefix("https://").removePrefix("http://").trimEnd('/')
        if (story.isNotBlank() && !id.matches(Regex("[1-9][0-9]{0,19}"))) return null
        if (name.isNotBlank() && !validUser(name.trim())) return null
        if (site.isNotBlank() && !host.matches(Regex("""[a-z0-9][a-z0-9.-]*\.[a-z0-9-]+"""))) return null
        val terms = mutableListOf<String>()
        if (keywords.isNotEmpty()) terms.add(keywords)
        for ((key, text) in listOf("points" to points, "comments" to comments)) {
            if (text.isBlank()) continue
            val value = text.toIntOrNull()?.takeIf { it in 0..999999999 } ?: return null
            if (value > 0) terms.add("$key>" + (value - 1))
        }
        if (name.isNotBlank()) terms.add("author:" + name.trim())
        if (host.isNotBlank()) terms.add("site:$host")
        if (id.isNotBlank()) terms.add("story:$id")
        return terms.joinToString(" ").takeIf { it.length <= 200 }
    }
}

@Composable
internal fun RefineArchive(request: Search, apply: (Search) -> Unit) {
    val fields = remember(request.query) { ArchiveFilters(request.query) }
    Column(Modifier.fillMaxWidth().padding(horizontal = Gutter), Arrangement.spacedBy(8.dp)) {
        Input(fields.points, "Points at least", Modifier.fillMaxWidth()) { fields.points = it.take(9) }
        Input(fields.comments, "Comments at least", Modifier.fillMaxWidth()) { fields.comments = it.take(9) }
        Input(fields.name, "By this person", Modifier.fillMaxWidth()) { fields.name = it.take(64) }
        Input(fields.site, "From this site", Modifier.fillMaxWidth()) { fields.site = it.take(200) }
        Input(fields.story, "Story number or link", Modifier.fillMaxWidth()) { fields.story = it.take(128) }
        val query = fields.build()
        if (query == null) Label("Check the filters and keep the whole query within 200 characters.", color = accent)
        Action("Show results", Modifier.fillMaxWidth(), Tone.MAIN, enabled = query != null) {
            if (query != null) apply(request.copy(query = query, type = if (fields.story.isBlank()) request.type else "comment"))
        }
        Action("Clear", Modifier.fillMaxWidth()) { apply(request.copy(query = fields.keywords)) }
    }
}

@Composable
internal fun LookBack(request: Search, apply: (Search) -> Unit) {
    val top = request.copy(query = "", type = "story", sort = "byPopularity", page = 0, prefix = false, start = 0, end = 0)
    Entry("Top stories in the past 24 hours") { apply(top.copy(period = "last24h")) }
    Entry("Top stories in the past week") { apply(top.copy(period = "pastWeek")) }
    val today = LocalDate.now()
    val zone = ZoneId.systemDefault()
    for (year in today.year - 1 downTo 2006) {
        val day = today.withYear(year)
        Entry("This week in $year") {
            apply(top.copy(period = "custom", start = day.minusDays(6).atStartOfDay(zone).toEpochSecond(),
                end = day.plusDays(1).atStartOfDay(zone).toEpochSecond()))
        }
    }
}
