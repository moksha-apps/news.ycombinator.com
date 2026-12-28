package applet

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.animation.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.semantics.*
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.*
import androidx.compose.ui.unit.*
import org.json.JSONArray
import org.json.JSONObject

fun Reader.screenTitle() = chosen?.title ?: when {
    path == "/submit" || path == "@post" -> "Post"
    path.startsWith("@reply:") -> "Reply"
    path == "@me" -> "You"
    path == "@lists" -> "More lists"
    path == "@search-settings" -> "Search settings"
    path == "@search-help" -> "Ways to search better"
    path == "@search-years" -> "This week in another year"
    path in extraLists -> extraLists.getValue(path)
    route in extraLists -> extraLists.getValue(route)
    path == "@settings" -> "Settings"
    path == "@save" -> "Save story"
    path == "@saved" -> "Saved"
    path == "@folders" -> "Folders"
    searching -> "Search"
    profile != null || route == "/user" -> "Profile"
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
        return if (query?.matches(Regex("id=[A-Za-z0-9_-]{1,64}")) == true) "$path?$query" else null
    }
    if (path == "/from") return if (query?.matches(Regex("site=[A-Za-z0-9.-]{1,253}")) == true) "$path?$query" else null
    if (feeds.none { it.path == path } && path !in extraLists && path != "/news") return null
    if (query == null) return path
    if (!query.split('&').all { it.matches(Regex("(p|next|n)=[0-9]{1,20}|day=[0-9]{4}-[0-9]{2}-[0-9]{2}")) }) return null
    return "$path?$query"
}

internal fun Reader.link(value: String, title: String = "", detail: String = "") {
    if (value.length > 2048) return
    val url = runCatching { java.net.URI(value) }.getOrNull() ?: return
    if (url.scheme !in listOf("https", "http") || url.host == null || url.rawUserInfo != null) return
    if (url.rawAuthority == "news.ycombinator.com" && url.scheme == "https") {
        nativeList(url)?.let { open(it); return }
        val id = Uri.parse(value).getQueryParameter("id").orEmpty()
        when {
            url.rawPath == "/item" && revealComment(url.rawFragment ?: id) -> return
            url.rawPath == "/item" && id.matches(Regex("[1-9][0-9]{0,19}")) -> item(id)
            url.rawPath == "/user" && id.matches(Regex("[A-Za-z0-9_-]{1,64}")) -> user(id)
            url.rawPath in listOf("/newsguidelines.html", "/newsfaq.html", "/formatdoc", "/lists", "/leaders") -> open(url.rawPath)
            url.rawPath in listOf("/vote", "/flag", "/hide", "/fave", "/logout", "/r", "/comment", "/submitlink") ->
                notice = "Use the corresponding Hacker News action instead."
            else -> site(url.rawPath.ifEmpty { "/" } + (url.rawQuery?.let { "?$it" } ?: ""))
        }
    } else visit(value, title, detail)
}

internal fun Reader.article(story: JSONObject) {
    val url = story.text("articleUrl")
    if (url.isNotEmpty()) {
        preferences?.mark(story)
        val label = listOfNotNull(pdfContext(url), facts(story)).joinToString(" · ")
        link(url, story.text("title"), label)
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
internal fun SearchMatch(text: String, query: String, modifier: Modifier, excerpt: Boolean = false) {
    val color = palettes.current.found
    val value = remember(text, query, color) {
        buildAnnotatedString { append(text); highlightMatches(query, color) }
    }
    BasicText(value, modifier, maxLines = if (excerpt) 2 else Int.MAX_VALUE,
        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
        style = if (excerpt) TextStyle(color = muted, fontSize = 14.sp, lineHeight = 18.sp, fontFamily = Rounded)
        else TextStyle(color = ink, fontSize = 16.sp, lineHeight = 21.6.sp, fontWeight = FontWeight.Medium, fontFamily = Rounded))
}

@Composable
internal fun Rich(parts: JSONArray?, reader: Reader, modifier: Modifier = Modifier, size: Float = 16f, height: Float = 1.5f,
                  color: Color = ink) {
    if (parts == null || parts.length() == 0) return
    val foreground = color
    val found = palettes.current.found
    val link = accent
    val scale = readingScale.current
    val query = if (reader.searching) reader.search.query else reader.threadFilter.term
    val content = remember(parts, foreground, link, found, query) {
        buildAnnotatedString {
            for (i in 0 until parts.length()) {
                val part = parts.getJSONObject(i)
                val url = part.text("href")
                if (url.isNotEmpty()) pushLink(LinkAnnotation.Clickable(url) { reader.link(url) })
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
fun Profile(user: JSONObject, reader: Reader) {
    val name = user.text("name")
    val context = LocalContext.current
    Column(Modifier.fillMaxWidth().background(paper).padding(Gutter), Arrangement.spacedBy(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Portrait(name)
            Column(Modifier.weight(1f).padding(start = 14.dp)) {
                Label(name, size = 20, weight = FontWeight.Bold, lines = 1)
                Label(user.text("karma") + " karma · joined " + user.text("created"), size = 14, color = muted)
            }
            IconAction("Share", "Share profile") { share(context, "https://news.ycombinator.com/user?id=" + Uri.encode(name)) }
        }
        Rich(user.optJSONArray("about"), reader)
        val sections = linkedMapOf("Posts" to "/submitted", "Comments" to "/threads", "Favorites" to "/favorites")
        Segments(sections.keys.toList(), sections.entries.firstOrNull { it.value == reader.route }?.key ?: "Posts") {
            if (sections[it] != reader.route) reader.open(sections[it] + "?id=" + name, false)
        }
    }
    Divider()
}

@Composable
internal fun Portrait(name: String) = Box(Modifier.size(56.dp).background(accent.copy(alpha = .16f), CircleShape), Alignment.Center) {
    Label(name.take(1).uppercase(), size = 24, color = accent, weight = FontWeight.Bold)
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
    val saved = id in reader.library.ids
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
            voteOn(story, reader)?.let { vote ->
                val voted = story.optBoolean("voted")
                IconAction("Vote", if (voted) "Unvote" else "Upvote", if (voted) up else ink, voted, action = vote)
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
