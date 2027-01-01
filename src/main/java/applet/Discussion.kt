package applet

import android.net.Uri
import androidx.compose.animation.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.*
import androidx.compose.ui.unit.*
import org.json.JSONArray
import org.json.JSONObject

fun Reader.screenTitle() = chosen?.title ?: when {
    path == "/submit" || path == "@post" -> "Post"
    path.startsWith("@reply:") -> answering(path.substringAfter(':'))
    path == "@me" -> "You"
    path.startsWith("@earlier:") -> "Earlier discussions"
    path == "@lists" -> "More lists"
    path == "@search-settings" -> "Search settings"
    path == "@search-help" -> "Ways to search better"
    path == "@search-years" -> "This week in another year"
    path in extraLists -> extraLists.getValue(path)
    route in extraLists -> extraLists.getValue(route)
    personal -> "Settings"
    path.startsWith("@saved") -> "Saved"
    searching -> "Search"
    route == "/user" -> "User"
    listOwner.isNotEmpty() -> listName().first
    route == "/item" -> "Discussion"
    route == "/from" -> path.substringAfter("site=")
    else -> detail?.text("title") ?: "Hacker News"
}

internal fun nativeList(url: java.net.URI): String? {
    if (url.scheme != "https" || url.rawAuthority != "news.ycombinator.com") return null
    val path = url.rawPath
    val query = url.rawQuery
    if (path == "/news" && query == "account=1") return "@me"
    if (path == "/news" && query == null) return "/"
    if (path in listOf("/submitted", "/threads", "/favorites")) {
        return if (query?.matches(Regex("id=[A-Za-z0-9_-]{1,64}(&comments=t)?")) == true) "$path?$query" else null
    }
    if (path == "/from") return if (query?.matches(Regex("site=[A-Za-z0-9.-]{1,253}")) == true) "$path?$query" else null
    if (feeds.none { it.path == path } && path !in extraLists && path != "/news") return null
    if (query == null) return path
    if (!query.split('&').all { it.matches(Regex("(p|next|n)=[0-9]{1,20}|day=[0-9]{4}-[0-9]{2}-[0-9]{2}")) }) return null
    return "$path?$query"
}

/** Fixed texts of the site that the applet reads itself. They have no top bar, so they never say who is signed in. */
internal val barePages = listOf("/newsguidelines.html", "/newsfaq.html", "/formatdoc")
/** Other public texts that can open in the reader without changing the main document. */
internal val staticPages = listOf("/newswelcome.html", "/showhn.html", "/security.html", "/bookmarklet.html")

/** What a fixed text of the site is called, and a line about it, for the sheet that shows the site's own page. */
internal fun Reader.siteText(path: String): Pair<String, String>? = when (path) {
    "/showhn.html" -> "Show HN rules" to if (account.isEmpty()) "" else "Your sign-in carries over"
    "/newsguidelines.html" -> "Guidelines" to "The site’s own rules page"
    "/newsfaq.html" -> "Questions and answers" to ""
    "/formatdoc" -> "Formatting help" to ""
    "/newswelcome.html" -> "Welcome" to ""
    "/security.html" -> "Security" to ""
    "/bookmarklet.html" -> "Bookmarklet" to ""
    else -> null
}

/** Opens a link from a text. On Hacker News itself only pages known to be for reading open. */
internal fun Reader.link(value: String, title: String = "", detail: String = "", story: JSONObject? = null) {
    val address = articleUri(value) ?: return say("This link can’t be opened.")
    archiveSearch(address)?.let { findStories(it); return }
    if (address.host.equals("news.ycombinator.com", ignoreCase = true)) {
        if (address.port != -1 && address.port != (if (address.scheme == "https") 443 else 80))
            return say("This link isn’t a Hacker News reading page.")
        // Old comments contain plain HTTP links. Only rebuild approved read routes, always over HTTPS.
        val url = java.net.URI("https://news.ycombinator.com" + address.rawPath.ifEmpty { "/" } +
            (address.rawQuery?.let { "?$it" } ?: ""))
        nativeList(url)?.let { open(it); return }
        val input = Uri.parse(value)
        val id = input.getQueryParameters("id").singleOrNull().orEmpty()
        val isItem = url.rawPath == "/item" && id.matches(Regex("[1-9][0-9]{0,19}"))
        val comment = address.rawFragment?.takeIf { it != id && it.matches(Regex("[1-9][0-9]{0,19}")) }
        val page = input.getQueryParameters("p").singleOrNull()?.takeIf { it.matches(Regex("[1-9][0-9]{0,4}")) }
        when {
            isItem && (comment != null || page != null && page != "1") -> wholeThread(id, comment.orEmpty(), page)
            isItem -> if (!revealComment(id)) item(id)
            url.rawPath == "/user" && validUser(id) -> user(id)
            url.rawPath in listOf("/lists", "/leaders", "/topcolors") -> open(url.rawPath)
            (url.rawPath in staticPages || url.rawPath in barePages) && url.rawQuery == null -> guide(url.rawPath)
            // Any other address can change something with the person's session, so a tap in a text never opens it.
            else -> notice = "This link isn’t a page to read, so it was not opened."
        }
    } else visit(value, title, detail, story)
}

internal fun Reader.article(story: JSONObject) {
    val url = story.text("articleUrl")
    if (url.isNotEmpty()) {
        preferences?.mark(story)
        val label = listOfNotNull(pdfContext(url), facts(story)).joinToString(" · ")
        link(url, story.text("title"), label, story)
    }
    else if (route != "/item") item(story.text("id"))
}

internal fun AnnotatedString.Builder.highlightMatches(query: String, color: Color) {
    if (query.isBlank()) return
    val terms = query.split(Regex("[\\s\"“”]+")).filter { it.isNotBlank() }.distinctBy { it.lowercase() }
    val source = toAnnotatedString().text
    for (term in terms) {
        var offset = 0
        while (offset < source.length) {
            val index = source.indexOf(term, offset, ignoreCase = true)
            if (index < 0) break
            offset = index + term.length
            addStyle(SpanStyle(background = color), index, offset)
        }
    }
}

@Composable
internal fun SearchMatch(text: String, query: String, modifier: Modifier, excerpt: Boolean = false, tint: Color = muted) {
    val color = palettes.current.found
    val value = remember(text, query, color) {
        buildAnnotatedString { append(text); highlightMatches(query, color) }
    }
    BasicText(value, modifier, maxLines = if (excerpt) 2 else Int.MAX_VALUE,
        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
        style = if (excerpt) TextStyle(color = tint, fontSize = 14.sp, lineHeight = 18.sp, fontFamily = Rounded)
        else TextStyle(color = ink, fontSize = 16.sp, lineHeight = 21.6.sp, fontWeight = FontWeight.Medium, fontFamily = Rounded))
}

@Composable
internal fun Rich(parts: JSONArray?, reader: Reader, modifier: Modifier = Modifier, size: Float = 16f, height: Float = 1.5f,
                  color: Color = ink, onLink: ((String) -> Unit)? = null) {
    if (parts == null || parts.length() == 0) return
    val foreground = color
    val found = palettes.current.found
    val link = accent
    val scale = readingScale.current
    val query = if (reader.searching) reader.search.query else reader.threadFilter.term
    val open by rememberUpdatedState(onLink)
    val content = remember(parts, foreground, link, found, query) {
        buildAnnotatedString {
            for (i in 0 until parts.length()) {
                val part = parts.getJSONObject(i)
                val url = part.text("href")
                if (url.isNotEmpty()) pushLink(LinkAnnotation.Clickable(url) { open?.invoke(url) ?: reader.link(url) })
                withStyle(SpanStyle(
                    color = if (url.isEmpty()) foreground else link,
                    fontFamily = if (part.optBoolean("code")) Mono else Rounded,
                    fontWeight = if (part.optBoolean("strong")) FontWeight.Bold else FontWeight.Normal,
                    fontStyle = if (part.optBoolean("em")) FontStyle.Italic else FontStyle.Normal
                )) { append(part.text("text")) }
                if (url.isNotEmpty()) pop()
            }
            highlightMatches(query, found)
        }
    }
    SelectionContainer {
        BasicText(content, modifier, style = TextStyle(fontSize = (size * scale).sp, lineHeight = (size * height * scale).sp, fontFamily = Rounded))
    }
}

internal fun visibleThread(rows: List<JSONObject>, collapsed: Map<String, Boolean>): List<JSONObject> {
    if (collapsed.isEmpty()) return rows
    var skipBelow = Int.MAX_VALUE
    return rows.filter { row ->
        val depth = row.optInt("depth")
        if (depth > skipBelow) false else {
            skipBelow = if (collapsed.containsKey(row.text("id"))) depth else Int.MAX_VALUE
            true
        }
    }
}

@Composable
fun PostReader(reader: Reader, settings: Appearance, end: Dp) {
    val context = LocalContext.current
    val head = reader.detail?.optJSONObject("head")
    val story = head?.optJSONObject("story")
    val text = head?.optJSONArray("text")
    if (story == null || text == null || text.length() == 0) {
        if (reader.failure.isEmpty() && head == null && reader.rows == null) Loading(Modifier.background(card).padding(20.dp)) {
            Bone(1f, size = 24)
            Bone(.6f, size = 24)
            Bone(.4f, Modifier.padding(vertical = 12.dp), 14)
            repeat(9) { Bone(if (it % 4 == 3) .7f else 1f, size = 18) }
        } else Empty(Art.STRATA, reader.failure.ifEmpty { "Post text unavailable" }, "Return to the discussion and refresh the post.") {
            Action("Back to discussion", tone = Tone.MAIN) { reader.closeArticle() }
        }
        return
    }
    val id = story.text("id")
    val saved = reader.library.has(id)
    Column(Modifier.fillMaxSize().background(card)) {
        Column(Modifier.weight(1f).verticalScroll(reader.articleScroll).padding(20.dp)) {
            // The source reads as a small uppercase eyebrow above the headline, as in print.
            val source = story.text("domain")
            if (source.isNotBlank()) Label(source.uppercase(), Modifier.padding(bottom = 6.dp), 12, accent,
                FontWeight.Medium, 1, mono = true)
            Label(story.text("title"), Modifier.semantics { heading() }, 24, weight = FontWeight.Bold)
            Row(Modifier.padding(top = 8.dp, bottom = 16.dp), Arrangement.spacedBy(10.dp)) {
                val author = story.text("submitter")
                if (author.isNotEmpty()) Quiet(author, color = accent, weight = FontWeight.Medium, size = 14) { reader.user(author) }
                Label(story.text("age"), size = 14, color = muted)
            }
            Rich(text, reader)
        }
        Divider()
        Row(Modifier.fillMaxWidth().background(card).padding(start = 8.dp, end = 8.dp, top = 6.dp, bottom = 6.dp + end),
            Arrangement.SpaceBetween, Alignment.CenterVertically) {
            Action(count(story.text("comments")).ifEmpty { "0" }, tone = Tone.PLAIN, symbol = "Discussion",
                description = story.text("comments").ifBlank { "Comments" }) { reader.closeArticle() }
            val vote = reader.actions.voteOf(story)
            vote.act?.let {
                Box(Modifier.unpictured()) { IconAction("Vote", vote.spoken, if (vote.on) up else if (vote.known) ink else muted, vote.on, action = it) }
            }
            IconAction("Text", "Text size, ${settings.size}") {
                settings.size = when (settings.size) { "Small" -> "Default"; "Default" -> "Large"; else -> "Small" }
                settings.persist()
            }
            IconAction("Saved", if (saved) "Edit bookmark" else "Save", if (saved) accent else ink, saved) { reader.keep(story) }
            IconAction("Share") { share(context, "https://news.ycombinator.com/item?id=$id") }
            IconAction("Website", "View on Hacker News") { reader.site() }
        }
    }
}
