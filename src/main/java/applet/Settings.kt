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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.*
import computer.nirvana.moksha.runtime.MokshaSettings
import kotlinx.coroutines.CancellationException

// What the site keeps for the person, and what this phone keeps for the applet.

internal const val releases = "https://github.com/moksha-apps/news.ycombinator.com/releases"

internal enum class Choice { DELAY, START, SIZE, LINKS, THEME }

@Composable
internal fun ColumnScope.SettingsPages(reader: Reader, settings: Appearance, body: Modifier, end: Dp) {
    when (reader.path.substringAfter('/', "")) {
        "profile" -> EditProfile(reader, body, end)
        "limit" -> TimeLimit(reader, body, end)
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
    var choice by remember(owner) { mutableStateOf<Choice?>(null) }
    LaunchedEffect(owner) { people.read() }
    val size = savedSize(reader)
    Rows("Settings", reader, body, end) {
        item("site") {
            Group("Kept on Hacker News") {
                if (owner.isEmpty()) Entry("Sign in to change these", "Profile, time limit and comment delay", arrow = true, enabled = reader.signedOut) { reader.signIn() }
                else {
                    Entry("Edit profile", arrow = true) { reader.open("@settings/profile") }
                    Entry("Time limit", arrow = true, value = when (people.setting("noprocrast")) { null -> ""; "yes" -> "On"; else -> "Off" }) { reader.open("@settings/limit") }
                    val delay = people.setting("delay")
                    Entry("Wait before my comments show", arrow = true, enabled = delay != null, value = delay?.let { "${it.ifEmpty { "0" }} min" }.orEmpty()) { choice = Choice.DELAY }
                    val hidden = people.setting("showdead")
                    Entry("Show hidden posts", "Posts removed by readers or the site", on = hidden == "yes", enabled = hidden != null && !people.saving) {
                        people.save(mapOf("showdead" to if (hidden == "yes") "no" else "yes"))
                    }
                    if (people.failed) Note("Couldn’t read these from Hacker News.", symbol = "Offline") { Action("Try again", tone = Tone.PLAIN) { people.read(true) } }
                    else if (people.mine != null && (delay == null || hidden == null)) Note("The site’s own form looks different now.") {
                        Action("Open it", tone = Tone.PLAIN) { reader.site("/user?id=$owner") }
                    }
                }
            }
        }
        item("reading") {
            Group("Reading") {
                Entry("Start on", value = startName(settings.openingList), arrow = true) { choice = Choice.START }
                Entry("Text size", value = sizeName(settings.size), arrow = true) { choice = Choice.SIZE }
                Entry("Theme", value = themeName(settings.theme), arrow = true) { choice = Choice.THEME }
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
                Entry("Tell me about replies", arrow = true, enabled = owner.isNotEmpty(), value = when {
                    owner.isEmpty() || !checks.watching(owner) -> "Off"
                    else -> often(checks.minutes(owner))
                }) { reader.open("@settings/replies") }
            }
        }
        item("applet") {
            Group("This applet") {
                Entry("Search settings", arrow = true) { reader.open("@search-settings") }
                Entry("Saved and categories", arrow = true) { reader.open("@saved-settings") }
                Entry("Space used", value = size, arrow = true) { reader.open("@settings/space") }
                if (activity != null) Entry("Browser and Moksha settings", arrow = true) { MokshaSettings.show(activity) }
                Entry("About", arrow = true) { reader.open("@settings/about") }
            }
            if (owner.isNotEmpty()) Entry("Sign out", symbol = "Exit", tint = danger) {
                reader.asking = Question("Sign out of $owner?", "Saved stories, categories and drafts stay on this phone.", "Sign out", harmful = true, owner = owner) {
                    val choice = Decision("Sign out", "signOut", "session", org.json.JSONObject(), owner)
                    if (reader.actions.busy || reader.actions.review != null) reader.say("Check the last action first.")
                    else { reader.actions.decision = choice; reader.actions.confirm(choice) }
                }
            }
        }
    }
    Sheet(choice, { choice = null }) { ChoicePage(it, reader, settings) { choice = null } }
}

private fun startName(path: String) = if (path == "@saved") "Saved" else feeds.firstOrNull { it.path == path }?.label ?: "Top"
private fun sizeName(size: String) = if (size == "Default") "Medium" else size
private fun themeName(name: String) = name.removeSuffix(" theme")
private fun often(minutes: Int) = when (minutes) { 0 -> "When I open it"; 240 -> "Every 4 hours"; else -> "Every hour" }

@Composable
internal fun ColumnScope.ChoicePage(shown: Choice, reader: Reader, settings: Appearance, close: () -> Unit) {
    val rules = reader.preferences
    when (shown) {
        Choice.DELAY -> {
            var minutes by remember { mutableStateOf(reader.people.setting("delay").orEmpty().ifEmpty { "0" }) }
            val right = minutes.toIntOrNull() in 0..10
            SheetTitle("Wait before my comments show")
            Column(Modifier.padding(horizontal = Gutter, vertical = 12.dp), Arrangement.spacedBy(12.dp)) {
                Label("Gives you a moment to fix a typo. 0 to 10 minutes.", 14.5f, color = muted)
                Field("Minutes", error = if (right || minutes.isEmpty()) "" else "Choose 0 to 10.") { Numbers(minutes, "Minutes", !right && minutes.isNotEmpty()) { minutes = it.take(2) } }
                Action("Save", Modifier.fillMaxWidth(), Tone.MAIN, enabled = right) {
                    close()
                    val value = minutes.toInt().toString()
                    if (value != reader.people.setting("delay")) reader.people.save(mapOf("delay" to value))
                }
            }
        }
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
            Entry("Keep the story’s name on top", on = rules.showSource, enabled = !rules.external) { rules.showSource = !rules.showSource; rules.persist() }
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

@Composable
private fun Numbers(value: String, name: String, error: Boolean = false, change: (String) -> Unit) =
    Input(value, name, Modifier.fillMaxWidth(), error = error, keyboard = KeyboardOptions(keyboardType = KeyboardType.Number)) { typed -> change(typed.filter { it in '0'..'9' }) }

// ---- What the site keeps --------------------------------------------------

/** A form over the site's own profile. It fills in once the profile is here and asks before unsaved changes are lost. */
@Composable
private fun ColumnScope.ProfileForm(title: String, names: List<String>, reader: Reader, body: Modifier, end: Dp, right: (Map<String, String>) -> Boolean = { true },
                                    form: @Composable ColumnScope.(Map<String, String>, (String, String) -> Unit) -> Unit) {
    val people = reader.people
    val owner = reader.account
    LaunchedEffect(owner) { people.read() }
    val typed = remember(owner) { mutableStateMapOf<String, String>() }
    val kept = names.associateWith { people.setting(it) }
    val now = names.associateWith { typed[it] ?: kept[it].orEmpty() }
    val changes = now.filter { (name, value) -> kept[name] != null && value != kept[name] }
    val whole = kept.values.none { it == null }
    val changed = changes.isNotEmpty() && !people.saving
    SideEffect {
        reader.unsaved = if (!changed) null else Question("Leave without saving?", "What you changed here isn’t on Hacker News yet.", "Leave", "Stay", true) {
            reader.unsaved = null
            reader.back()
        }
    }
    DisposableEffect(Unit) { onDispose { reader.unsaved = null } }
    Bar(title, back = { reader.back() }, close = true) {
        Action(if (people.saving) "Saving…" else "Save", Modifier.padding(end = 8.dp), Tone.MAIN, enabled = whole && changed && right(now), small = true) {
            val here = reader.path
            people.save(changes) { if (reader.path == here) { reader.unsaved = null; reader.back() } }
        }
    }
    Status(reader)
    LazyColumn(body.background(page), reader.scroll, PaddingValues(bottom = end + 24.dp)) {
        item("form") {
            when {
                owner.isEmpty() -> Middle { Empty(Art.STILL, "This needs your account", "Your profile is kept on Hacker News.") {
                    if (reader.signedOut) Action("Sign in", tone = Tone.MAIN) { reader.signIn() }
                } }
                people.mine == null && people.failed -> Middle { Empty(Art.PEAK, "Couldn’t read your profile", "Hacker News didn’t answer.") {
                    Action("Try again", tone = Tone.MAIN, symbol = "Refresh") { people.read(true) }
                } }
                people.mine == null -> Loading { Column(Modifier.padding(Gutter)) {
                    BoneShape(300.dp, 110.dp); Spacer(Modifier.height(18.dp)); BoneShape(300.dp, 44.dp)
                } }
                !whole -> Middle { Empty(Art.ORBIT, "This form changed", "Hacker News shows it differently now, so change this on their page.") {
                    Action("Open original page", tone = Tone.MAIN) { reader.site("/user?id=$owner") }
                } }
                else -> Column { form(now) { name, value -> typed[name] = value } }
            }
        }
    }
}

@Composable
private fun ColumnScope.EditProfile(reader: Reader, body: Modifier, end: Dp) =
    ProfileForm("Edit profile", listOf("about", "email"), reader, body, end) { now, change ->
        Column(Modifier.padding(horizontal = Gutter, vertical = 14.dp), Arrangement.spacedBy(16.dp)) {
            Field("About") { Area(now.getValue("about"), "About", Modifier.fillMaxWidth(), 110.dp) { change("about", it) } }
            Field("Email", help = "Only the site’s staff can see it. Needed to reset a password.") {
                Input(now.getValue("email"), "Email", Modifier.fillMaxWidth(), keyboard = KeyboardOptions(keyboardType = KeyboardType.Email)) { change("email", it) }
            }
        }
        Heading("Password")
        // A password is only ever typed on the site's own page.
        Entry("Change password", "Opens the original page", "Key", arrow = true) { reader.site("/changepw") }
    }

@Composable
private fun ColumnScope.TimeLimit(reader: Reader, body: Modifier, end: Dp) =
    ProfileForm("Time limit", listOf("noprocrast", "maxvisit", "minaway"), reader, body, end,
        { now -> now.getValue("noprocrast") != "yes" || listOf("maxvisit", "minaway").all { (now.getValue(it).toIntOrNull() ?: 0) > 0 } }) { now, change ->
        val on = now.getValue("noprocrast") == "yes"
        Label("Hacker News can shut you out after a while. It’s their own feature, and it’s strict.", 14.5f,
            Modifier.padding(horizontal = Gutter, vertical = 12.dp), muted, height = 1.45f)
        Entry("Limit my time", on = on) { change("noprocrast", if (on) "no" else "yes") }
        Reveal(on) {
            Column(Modifier.padding(horizontal = Gutter, vertical = 14.dp), Arrangement.spacedBy(16.dp)) {
                for ((name, label) in listOf("maxvisit" to "Minutes per visit", "minaway" to "Minutes away before the next visit")) {
                    val wrong = (now.getValue(name).toIntOrNull() ?: 0) < 1
                    Field(label, error = if (wrong) "At least 1 minute." else "") { Numbers(now.getValue(name), label, wrong) { change(name, it.take(5)) } }
                }
            }
        }
    }

// ---- What this phone keeps ------------------------------------------------

@Composable
private fun ColumnScope.Muted(reader: Reader, body: Modifier, end: Dp) {
    val rules = reader.preferences ?: return
    var adding by remember { mutableStateOf<Mute?>(null) }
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
    Sheet(adding, { adding = null }) { kind ->
        var text by remember { mutableStateOf("") }
        val (title, name) = when (kind) {
            Mute.AUTHOR -> "Mute a person" to "User name"
            Mute.DOMAIN -> "Mute a site" to "Address, such as example.com"
            Mute.TITLE -> "Mute a word in titles" to "Word or phrase"
        }
        fun add() { if (text.isNotBlank()) { rules.mute(kind, text); adding = null } }
        SheetTitle(title)
        Column(Modifier.padding(horizontal = Gutter, vertical = 12.dp), Arrangement.spacedBy(12.dp)) {
            Field(name) { Input(text, name, Modifier.fillMaxWidth(), submit = ::add) { text = it.take(253) } }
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
                val watching = checks.watching(owner)
                for ((minutes, title) in listOf(60 to "Every hour", 240 to "Every 4 hours", 0 to "Only when I open the applet"))
                    Entry(title, chosen = checks.minutes(owner) == minutes, enabled = watching) { checks.frequency(owner, minutes) }
                Label("Checking runs on this phone while the applet is open. Nothing goes to a server of ours.", 13.5f,
                    Modifier.padding(horizontal = Gutter, vertical = 14.dp), muted, height = 1.45f)
            }
        }
    }
}

@Composable
private fun ColumnScope.Space(reader: Reader, body: Modifier, end: Dp) {
    val size = savedSize(reader)
    var pages by remember { mutableIntStateOf(reader.previewCount()) }
    Rows("Space used", reader, body, end) {
        item("space") {
            Column {
                Entry("Threads and lists", value = if (pages == 1) "1 page" else "$pages pages")
                Entry("Saved stories and notes", value = size, arrow = true) { reader.open("@saved-settings") }
                Action(if (pages == 0) "Nothing to clear" else "Clear threads and lists", Modifier.fillMaxWidth().padding(start = Gutter, end = Gutter, top = 14.dp), enabled = pages > 0) {
                    val before = pages
                    reader.clearPreviews()
                    pages = reader.previewCount()
                    reader.say(if (before == 1) "1 page cleared" else "$before pages cleared")
                }
                Label("Saved stories, notes and drafts stay.", 13.5f, Modifier.padding(horizontal = Gutter, vertical = 10.dp), muted)
                val rules = reader.preferences
                if (rules != null) {
                    Heading("What you read")
                    Entry("Clear reading history", "Read marks, new-comment counts and folded comments", "Clock") {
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
                Entry("Hacker News FAQ", symbol = "Info") { reader.open("/newsfaq.html") }
                Entry("Guidelines", symbol = "Info") { reader.open("/newsguidelines.html") }
                Entry("Contact Hacker News", "Opens your email app", "Mail") {
                    try { context.startActivity(Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:hn@ycombinator.com"))) }
                    catch (_: ActivityNotFoundException) { reader.say("No email app on this phone") }
                }
                Entry("Original page", symbol = "Website") { reader.site("/") }
            }
        }
    }
}
