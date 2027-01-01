package applet

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.text.format.Formatter
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.*
import computer.nirvana.moksha.runtime.MokshaSettings
import kotlinx.coroutines.CancellationException

// What the site keeps for the person, and what this phone keeps for the applet.

internal const val releases = "https://github.com/moksha-apps/news.ycombinator.com/releases"

internal enum class Choice { START, SIZE, LINKS, THEME }

@Composable
internal fun ColumnScope.SettingsPages(reader: Reader, settings: Appearance, body: Modifier, end: Dp) {
    when (reader.path.substringAfter('/', "")) {
        "muted" -> Muted(reader, body, end)
        "replies" -> Telling(reader, body, end)
        "space" -> Space(reader, body, end)
        "about" -> About(reader, body, end)
        else -> Settings(reader, settings, body, end)
    }
}

/** A page of rows under a plain header. */
@Composable
private fun ColumnScope.Rows(title: String, reader: Reader, body: Modifier, end: Dp, content: LazyListScope.() -> Unit) {
    Bar(title, back = { reader.back() })
    Status(reader)
    LazyColumn(body.background(page), reader.scroll, PaddingValues(bottom = end + 24.dp), content = content)
}

@Composable
private fun savedSize(reader: Reader): String {
    val context = LocalContext.current
    var size by remember { mutableStateOf("") }
    LaunchedEffect(reader.library.changes) {
        size = try { Formatter.formatShortFileSize(context, reader.library.bytes()) }
        catch (stopped: CancellationException) { throw stopped } catch (_: Exception) { "" }
    }
    return size
}

@Composable
private fun ColumnScope.Settings(reader: Reader, settings: Appearance, body: Modifier, end: Dp) {
    val people = reader.people
    val rules = reader.preferences
    val checks = reader.activityChecks
    val owner = reader.account
    val activity = LocalContext.current as? Activity
    val choices = remember(owner) { Opened<Choice?>(null) }
    var choice by choices
    LaunchedEffect(owner) { people.read() }
    val size = savedSize(reader)
    Rows("Settings", reader, body, end) {
        item("site") {
            Group("Kept on Hacker News") {
                if (owner.isEmpty()) Entry("Sign in to change these", "Profile, time limit and comment delay", arrow = true, enabled = reader.signedOut) { reader.signIn() }
                else {
                    // The applet shows what the site has stored. The site's own form changes it.
                    val there = "Finish on Hacker News"
                    fun form() = reader.site("/user?id=$owner", "Change it here, then save it")
                    Entry("Edit profile", there, arrow = true) { form() }
                    val limiting = people.setting("noprocrast")
                    val visit = people.setting("maxvisit")?.toIntOrNull()
                    val away = people.setting("minaway")?.toIntOrNull()
                    val times = if (limiting == "yes" && visit != null && away != null) "$visit min per visit, $away min away. " else ""
                    Entry("Time limit", times + there, arrow = true, value = when (limiting) { null -> ""; "yes" -> "On"; else -> "Off" }) { form() }
                    val delay = people.setting("delay")
                    Entry("Wait before my comments show", there, arrow = true, value = delay?.let { "${it.ifEmpty { "0" }} min" }.orEmpty()) { form() }
                    val hidden = people.setting("showdead")
                    Entry("Show hidden posts", "Posts removed by readers or the site. $there", arrow = true,
                        value = when (hidden) { null -> ""; "yes" -> "On"; else -> "Off" }) { form() }
                    // A password is only ever typed on the site's own page.
                    Entry("Change password", there, arrow = true) { reader.site("/changepw") }
                    if (people.failed) Note("Couldn’t read these from Hacker News.", symbol = "Offline") { Action("Try again", tone = Tone.PLAIN) { people.read(true) } }
                }
            }
        }
        item("reading") {
            Group("Reading") {
                Entry("Start on", value = startName(settings.openingList), arrow = true) { choice = Choice.START }
                Entry("Text size", value = sizeName(settings.size), arrow = true) { choice = Choice.SIZE }
                Entry("Theme", value = themeName(settings.theme), arrow = true) { choice = Choice.THEME }
                val limit = settings.limit
                Entry("Time limit on this phone", if (limit.enabled) "${limit.visit} min per visit, ${limit.away} min away" else "Only in this applet",
                    value = if (limit.enabled) "On" else "Off", arrow = true) { limit.editing = true }
                if (rules != null) {
                    Entry("Open links", value = if (rules.external) "In your browser" else "In the applet", arrow = true) { choice = Choice.LINKS }
                    Entry("Dim stories I’ve read", on = rules.dim) { rules.dim = !rules.dim; rules.persist() }
                    Entry("Show how many comments are new", on = rules.showReplies) { rules.showReplies = !rules.showReplies; rules.persist() }
                    Entry("Muted people and sites", value = Mute.entries.sumOf { rules.muted(it).size }.takeIf { it > 0 }?.toString().orEmpty(), arrow = true) { reader.open("@settings/muted") }
                }
            }
        }
        if (checks != null) item("replies") {
            Group("Replies") {
                Entry("Tell me about replies", if (checks.unsure(owner)) "You haven’t chosen how often yet" else "", arrow = true, enabled = owner.isNotEmpty(), value = when {
                    owner.isEmpty() || !checks.watching(owner) -> "Off"
                    else -> often(checks.minutes(owner))
                }) { reader.open("@settings/replies") }
            }
        }
        item("applet") {
            Group("This applet") {
                Entry("Search settings", arrow = true) { reader.open("@search-settings") }
                Entry("Saved and categories", arrow = true) { reader.open("@saved-settings") }
                // Only what is saved has a size on this phone. The other pages are in memory, and they are counted.
                Entry("Space used", "Threads and lists: " + pages(reader.previewCount()), value = if (size.isEmpty()) "" else "Saved $size", arrow = true) { reader.open("@settings/space") }
                if (activity != null) Entry("Browser and Moksha settings", arrow = true) { MokshaSettings.show(activity) }
                Entry("About", arrow = true) { reader.open("@settings/about") }
            }
            if (owner.isNotEmpty()) Handoff(reader.actions, Effect.SIGN_OUT, "", "Sign out", "Exit", danger,
                "On Hacker News’s own page. Saved stories, categories and drafts stay on this phone.") { reader.signOut() }
        }
    }
    Sheet(choice, { choice = null }, choices::tap) { ChoicePage(it, reader, settings) { choice = null } }
}

private fun startName(path: String) = if (path == "@saved") "Saved" else feeds.firstOrNull { it.path == path }?.label ?: "Top"
private fun sizeName(size: String) = if (size == "Default") "Medium" else size
private fun themeName(name: String) = name.removeSuffix(" theme")
private fun often(minutes: Int) = when (minutes) { 0 -> "When I open it"; 60 -> "Every hour"; else -> "Every ${minutes / 60} hours" }

@Composable
internal fun ColumnScope.ChoicePage(shown: Choice, reader: Reader, settings: Appearance, close: () -> Unit) {
    val rules = reader.preferences
    when (shown) {
        Choice.START -> {
            SheetTitle("Start on")
            for (path in feeds.map { it.path }.take(5) + "@saved" + feeds.map { it.path }.drop(5).filter { it == settings.openingList })
                Entry(startName(path), chosen = path == settings.openingList) {
                    settings.openingList = path
                    settings.persist()
                    close()
                }
        }
        Choice.SIZE -> SizeChoice(settings)
        Choice.LINKS -> if (rules != null) {
            SheetTitle("Open links")
            Entry("In the applet", chosen = !rules.external) { rules.external = false; rules.persist() }
            Entry("In your browser", chosen = rules.external) { rules.external = true; rules.persist() }
            Heading("While a page is open")
            Entry("Keep the story on the page", "Show its actions and pull up the comments", on = rules.showSource, enabled = !rules.external) { rules.showSource = !rules.showSource; rules.persist() }
            Entry("Open articles in reader view", "When the page has readable article text", on = rules.articleReader, enabled = !rules.external) {
                rules.articleReader = !rules.articleReader
                rules.persist()
            }
            Heading("Text posts")
            Entry("Open in reader view first", "Ask HN and other posts without a link", on = rules.readerFirst) { rules.readerFirst = !rules.readerFirst; rules.persist() }
        }
        Choice.THEME -> {
            SheetTitle("Theme")
            for ((name, look) in themes) Entry(themeName(name), chosen = name == settings.theme, lead = {
                Row(Modifier.size(42.dp, 28.dp).background(look.card, Corner).border(1.dp, line, Corner), Arrangement.Center, Alignment.CenterVertically) {
                    for (color in listOf(look.ink, look.accent)) Spacer(Modifier.padding(horizontal = 2.5.dp).size(9.dp).background(color, CircleShape))
                }
            }) { settings.theme = name; settings.persist() }
        }
    }
}

/** Also offered while something long is read, so it lives apart from the settings page. */
@Composable
internal fun ColumnScope.SizeChoice(settings: Appearance) {
    SheetTitle("Text size")
    for (name in listOf("Small", "Default", "Large")) Entry(sizeName(name), chosen = name == settings.size) { settings.size = name; settings.persist() }
    Entry("Use everywhere in the applet", "Otherwise only for posts and comments", on = settings.everywhere) { settings.everywhere = !settings.everywhere; settings.persist() }
}

// ---- What this phone keeps ------------------------------------------------

@Composable
private fun ColumnScope.Muted(reader: Reader, body: Modifier, end: Dp) {
    val rules = reader.preferences ?: return
    val forms = remember { Opened<Mute?>(null) }
    var adding by forms
    val parts = listOf(Triple(Mute.AUTHOR, "People", "Comments are folded"), Triple(Mute.DOMAIN, "Sites", "Stories are hidden"), Triple(Mute.TITLE, "Words in titles", "Stories are hidden"))
    Rows("Muted on this phone", reader, body, end) {
        for ((kind, title, effect) in parts) {
            item("head:$kind") { Heading(title) }
            items(rules.muted(kind).sorted(), key = { "$kind:$it" }) { value ->
                Box(Modifier.animateItem(Motion.quick(), Motion.page(), Motion.quickOut())) {
                    Entry(value, effect, trail = {
                        Action("Unmute", Modifier.padding(end = 12.dp), small = true, description = "Unmute $value") {
                            rules.mute(kind, value, true)
                            reader.say("$value isn’t muted any more", "Undo") { rules.mute(kind, value) }
                        }
                    })
                }
            }
            item("add:$kind") {
                Entry(when (kind) { Mute.AUTHOR -> "Add a person"; Mute.DOMAIN -> "Add a site"; else -> "Add a word" }, symbol = "Add") { adding = kind }
            }
        }
    }
    Sheet(adding, { adding = null }, forms::tap) { kind ->
        var text by remember { mutableStateOf("") }
        val (title, name) = when (kind) {
            Mute.AUTHOR -> "Mute a person" to "User name"
            Mute.DOMAIN -> "Mute a site" to "Address, such as example.com"
            Mute.TITLE -> "Mute a word in titles" to "Word or phrase"
        }
        fun add() { if (text.isNotBlank()) { rules.mute(kind, text); adding = null } }
        SheetTitle(title)
        Column(Modifier.padding(horizontal = Gutter, vertical = 12.dp), Arrangement.spacedBy(12.dp)) {
            Field(name) { Input(text, name, Modifier.fillMaxWidth(), submit = ::add) { text = fitting(text, it, 253) } }
            Action("Mute", Modifier.fillMaxWidth(), Tone.MAIN, enabled = text.isNotBlank(), action = ::add)
        }
    }
}

@Composable
private fun ColumnScope.Telling(reader: Reader, body: Modifier, end: Dp) {
    val checks = reader.activityChecks ?: return
    val owner = reader.account
    Rows("Tell me about replies", reader, body, end) {
        item("kinds") {
            Column {
                for ((kind, title) in ActivityChecks.kinds.zip(listOf("Replies to me", "Comments on my stories", "Saved searches"))) {
                    val on = checks.enabled(owner, kind)
                    Entry(title, on = on, enabled = owner.isNotEmpty()) { checks.configure(owner, kind, !on) }
                }
                Heading("Check")
                if (checks.unsure(owner)) Label("No interval is stored for these checks. They run ${often(checks.minutes(owner)).lowercase()} until you pick one.", 14f,
                    Modifier.padding(start = Gutter, end = Gutter, bottom = 8.dp), height = 1.45f)
                val watching = checks.watching(owner)
                val chosen = checks.minutes(owner)
                // A time that an earlier version offered stays in the list while it is the one in use.
                for (minutes in (setOf(60, 240) + chosen - 0).sorted() + 0)
                    Entry(if (minutes == 0) "Only when I open the applet" else often(minutes), chosen = chosen == minutes, enabled = watching) { checks.frequency(owner, minutes) }
                Label("Checking runs on this phone while the applet is open. Nothing goes to a server of ours.", 13.5f,
                    Modifier.padding(horizontal = Gutter, vertical = 14.dp), muted, height = 1.45f)
            }
        }
    }
}

private fun pages(count: Int) = if (count == 1) "1 page" else "$count pages"

@Composable
private fun ColumnScope.Space(reader: Reader, body: Modifier, end: Dp) {
    val size = savedSize(reader)
    var pages by remember { mutableIntStateOf(reader.previewCount()) }
    Rows("Space used", reader, body, end) {
        item("space") {
            Column {
                Entry("Threads and lists", value = pages(pages))
                Entry("Saved stories and notes", value = size, arrow = true) { reader.open("@saved-settings") }
                Action(if (pages == 0) "Nothing to clear" else "Clear threads and lists", Modifier.fillMaxWidth().padding(start = Gutter, end = Gutter, top = 14.dp), enabled = pages > 0) {
                    val before = pages
                    reader.clearPreviews()
                    pages = reader.previewCount()
                    reader.say(pages(before) + " cleared")
                }
                Label("Saved stories, notes and drafts stay.", 13.5f, Modifier.padding(horizontal = Gutter, vertical = 10.dp), muted)
                val rules = reader.preferences
                if (rules != null) {
                    Heading("What you read")
                    Entry("Clear reading history", "Read marks, new-comment counts and folded comments. They are only on this phone.", "Clock") {
                        reader.asking = Question("Clear reading history?", "Every story looks unread again. This can’t be undone.", "Clear", harmful = true) {
                            rules.clearHistory()
                            reader.say("Reading history cleared")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ColumnScope.About(reader: Reader, body: Modifier, end: Dp) {
    val context = LocalContext.current
    val version = remember(context) { context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty() }
    Rows("About", reader, body, end) {
        item("about") {
            Column {
                Entry("Version", value = version)
                Entry("Check for update", symbol = "Refresh") { reader.browse(releases) }
                Entry("Hacker News FAQ", symbol = "Info") { reader.guide("/newsfaq.html") }
                Entry("Guidelines", symbol = "Info") { reader.guide("/newsguidelines.html") }
                Entry("Contact Hacker News", "Opens your email app", "Mail") {
                    try { context.startActivity(Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:hn@ycombinator.com"))) }
                    catch (_: ActivityNotFoundException) { reader.say("No email app on this phone") }
                }
                Entry("Original page", symbol = "Website") { reader.site("/") }
            }
        }
    }
}
