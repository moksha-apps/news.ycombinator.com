package applet

import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import kotlinx.coroutines.CancellationException
import org.json.JSONObject

// Someone's page, and the lists that belong to one person, the reader included.

@Composable
internal fun ColumnScope.PersonPage(reader: Reader, end: Dp) {
    val body = Modifier.weight(1f).fillMaxWidth()
    val name = reader.path.substringAfter("id=")
    val user = reader.profile
    val missing = user == null && reader.rows != null
    val menus = remember { Opened(false) }
    var menu by menus
    // Someone else can be shown other comments, so an answer stays with whoever asked for it.
    val asker = reader.searcher
    var latest by remember(name, asker) { mutableStateOf<JSONObject?>(null) }
    var looking by remember(name, asker) { mutableStateOf(true) }
    LaunchedEffect(name, asker, user != null, reader.readAt) {
        if (user == null) return@LaunchedEffect
        try { latest = reader.people.latest(name) } catch (stopped: CancellationException) { throw stopped } catch (_: Exception) { }
        looking = false
    }
    Bar(if (missing) "User" else name, back = { reader.back() }) {
        if (user != null) IconAction("More", "Options for $name") { menu = true }
    }
    Status(reader)
    Pull(reader.refreshing, body.background(page), { reader.refresh() }) {
        LazyColumn(Modifier.fillMaxSize(), reader.scroll, PaddingValues(bottom = end + 24.dp)) {
            when {
                user != null -> {
                    item("who") { Figures(user, reader); Spacer(Modifier.height(10.dp)) }
                    item("lists") {
                        Column {
                            Entry("Submissions", symbol = "Stories", arrow = true) { reader.open("/submitted?id=$name") }
                            Entry("Comments", symbol = "Discussion", arrow = true) { reader.open("/threads?id=$name") }
                            Entry("Favorites", symbol = "Favorite", value = "Public", arrow = true) { reader.open("/favorites?id=$name") }
                        }
                    }
                    val comment = latest
                    if (comment != null) item("latest") { Heading("Latest"); Comment(JSONObject(comment.toString()).put("depth", 0), reader) }
                    else if (looking) item("looking") { Heading("Latest"); Loading { CommentBones(0) } }
                }
                missing -> item("missing") { Middle { Empty(Art.STILL, "No such user", "Nobody has that name. Names are case-sensitive.") } }
                reader.failure.isNotEmpty() -> item("failure") { Middle { Failure(reader) } }
                else -> item("loading") { Loading {
                    FigureBones()
                    repeat(3) { Bone(.4f, Modifier.padding(horizontal = Gutter, vertical = 17.dp), 16) }
                } }
            }
        }
    }
    PersonMenu(name.takeIf { menu }, reader, menus::tap) { menu = false }
}

@Composable
private fun PersonMenu(person: String?, reader: Reader, by: () -> Tap?, close: () -> Unit) = Sheet(person, close, by) { name ->
    val context = LocalContext.current
    val rules = reader.preferences
    val muted = name.lowercase() in rules?.muted(Mute.AUTHOR).orEmpty()
    SheetTitle(name)
    Entry("Search what they wrote", symbol = "Search") { close(); reader.findStories(Search("author:$name", "all", "byDate", prefix = false)) }
    if (rules != null && name != reader.account) {
        if (muted) Entry("Stop muting", symbol = "Alerts") { close(); rules.mute(Mute.AUTHOR, name, true); reader.say("$name isn’t muted any more") }
        else Entry("Mute on this phone", "Folds their comments. They aren’t told.", "Mute") { close(); reader.mutePerson(name) }
    }
    val link = "https://news.ycombinator.com/user?id=" + Uri.encode(name)
    Entry("Copy link", symbol = "Link") { close(); context.copy(link); reader.say("Link copied") }
    Entry("Open original page", symbol = "Website") { close(); reader.site() }
}

internal fun Reader.mutePerson(name: String) {
    val rules = preferences ?: return
    rules.mute(Mute.AUTHOR, name)
    say("$name muted on this phone", "Undo") { rules.mute(Mute.AUTHOR, name, true) }
}

private val lists = mapOf("/submitted" to "Submissions", "/threads" to "Comments", "/favorites" to "Favorites",
    "/upvoted" to "Upvoted", "/hidden" to "Hidden stories")

/** Whose list this is, or empty for lists of everybody. The monthly hiring threads are a list of the site's own. */
internal val Reader.listOwner get() = if (route !in lists || placeOf(path) != null) "" else Uri.parse(path).getQueryParameter("id").orEmpty()
internal val Reader.ownList get() = listOwner.isNotEmpty() && listOwner == account
internal val Reader.listsComments get() = route in commentLists || path.contains("&comments=t")

/** The title and the line under it for a list that belongs to one person. */
internal fun Reader.listName(): Pair<String, String> {
    val list = lists.getValue(route)
    // The site gives no totals. The number is only known once the last page is here.
    fun total() = rows?.let(::displayedRows)?.size?.takeIf { it > 0 && more.isEmpty() && !extending && previewAge == null }
    return when {
        !ownList && route !in listOf("/upvoted", "/hidden") -> listOwner to list
        route == "/favorites" -> list to "Anyone can see this"
        route == "/upvoted" -> list to "Only you can see this"
        route == "/threads" -> list to ""
        else -> list to (total()?.let(::stories) ?: "")
    }
}

/** Favorites and votes hold stories and comments, and the site keeps them on two pages. */
@Composable
internal fun ListKinds(reader: Reader) {
    if (reader.route !in listOf("/favorites", "/upvoted")) return
    val first = reader.route + "?id=" + reader.listOwner
    Tabs(listOf("Stories", "Comments"), if (reader.listsComments) 1 else 0, fit = true) { reader.replace(if (it == 1) "$first&comments=t" else first) }
}

@Composable
internal fun NothingListed(reader: Reader) {
    val name = reader.listOwner
    val own = reader.ownList
    val what = if (reader.listsComments) "comments" else "stories"
    when (reader.route) {
        "/submitted" -> if (own) Empty(Art.STRATA, "Nothing submitted yet", "Stories you submit show up here.")
            else Empty(Art.STRATA, "No submissions", "$name hasn’t submitted anything.")
        "/threads" -> if (own) Empty(Art.DUNES, "No comments yet", "What you write on Hacker News shows up here.")
            else Empty(Art.DUNES, "No comments", "$name hasn’t written anything.")
        "/favorites" -> if (own) Empty(Art.ARCH, "No favorite $what", "Choose Favorite in the menu of anything you want to show others.")
            else Empty(Art.STILL, "No favorites", "$name hasn’t made any public favorites.")
        "/upvoted" -> Empty(Art.PEAK, "No upvoted $what", "What you vote for shows up here. Nobody else sees it.")
        else -> Empty(Art.STILL, "No hidden stories", "Hide a story from its menu and it waits here.")
    }
}

/** A hidden story, with the way back into the lists. */
@Composable
internal fun HiddenStory(row: JSONObject, reader: Reader) = Column(Modifier.fillMaxWidth().background(page)) {
    Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(horizontal = Gutter, vertical = 8.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Label(row.text("title"), 15.5f, weight = FontWeight.Medium, height = 1.4f)
            if (row.text("domain").isNotEmpty()) Label(row.text("domain"), 13.5f, color = muted, lines = 1)
        }
        val (line, _) = reader.actions.words(Effect.UNHIDE, row.text("id"), "Show", sure = reader.actions.proven(row))
        Action(line, symbol = if (Effect.UNHIDE.on) null else "Website",
            description = if (line != "Show") "$line: ${row.text("title")}" else "Show ${row.text("title")} again" + if (Effect.UNHIDE.on) "" else ", on Hacker News") { reader.actions.hide(row, false) }
    }
    Divider()
}
