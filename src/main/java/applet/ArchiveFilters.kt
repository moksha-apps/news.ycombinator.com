package applet

import androidx.compose.runtime.*

private val qualifier = Regex("""(?i)^(author:|by:|story:|site:|points>|comments>)(\S+)$""")

internal class ArchiveFilters(query: String) {
    private val tokens = query.trim().split(Regex("""\s+"""))
    private val terms = tokens.mapNotNull { qualifier.matchEntire(it) }.associate {
        it.groupValues[1].lowercase().replace("by:", "author:") to it.groupValues[2]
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
