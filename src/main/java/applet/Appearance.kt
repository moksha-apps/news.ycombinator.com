package applet

import android.app.Activity
import android.content.SharedPreferences
import androidx.compose.ui.platform.LocalContext
import computer.nirvana.moksha.runtime.MokshaSettings
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*

// Moksha's own cream-and-wine reading theme: the warm orange is reserved for the upvote alone.
private val moksha = Palette(false, 0xffffffff, 0xfffbf7ef, 0xfff1e8da, 0xff1e1419, 0xff65585e, 0x1f3c1828, 0xff5e1a14, 0xffb4491f,
    placeholder = 0xffe9e1d1, warning = 0xffa0322f, eyebrow = 0xffa0322f, mark = 0xffecc6a0, sheet = 0xffffffff)
// Classic Light reads like Hacker News on paper: warm off-white, near-black text, one burnt orange
// standing in for the site's own, used for both the main action and the vote.
private val light = Palette(false, 0xfff6f6ef, 0xffffffff, 0xffeceae1, 0xff1b1a17, 0xff6b6760, 0x14000000, 0xffc2410c)
// Classic Dark keeps that single orange on a neutral near-black, lifted bars over darker content.
private val black = Palette(true, 0xff1b1b1d, 0xff121214, 0xff2a2a2e, 0xfff3f3f1, 0xff9b968d, 0x1fffffff, 0xfffb8b3c)
private val themes = linkedMapOf("Moksha theme" to moksha, "Classic Light" to light, "Classic Dark" to black)
internal val readingScale = staticCompositionLocalOf { 1f }
class Appearance(private val prefs: SharedPreferences) {
    var theme by mutableStateOf(when (val saved = prefs.getString("theme", null)) {
        "Light" -> "Classic Light"
        "Lights out", "Dimmed" -> "Classic Dark"
        else -> saved?.takeIf { it in themes } ?: "Moksha theme"
    })
    var openingList by mutableStateOf(prefs.getString("openingList", "/")?.takeIf { path -> feeds.any { it.path == path } } ?: "/")
    var size by mutableStateOf(prefs.getString("size", "Default") ?: "Default")
    fun persist() {
        prefs.edit().putString("theme", theme).putString("openingList", openingList).putString("size", size).apply()
    }
    internal val palette get() = themes.getValue(theme)
}

@Composable
internal fun ComponentActivity.ThemedNews(reader: Reader, settings: Appearance) {
    val palette = settings.palette
    val scale = when (settings.size) { "Large" -> 1.2f; "Small" -> 0.9f; else -> 1f }
    LaunchedEffect(palette) {
        val bars = if (palette.dark) SystemBarStyle.dark(0) else SystemBarStyle.light(0, 0)
        enableEdgeToEdge(bars, bars)
    }
    SideEffect { reader.look = palette }
    Themed(palette) { CompositionLocalProvider(readingScale provides scale) { News(reader, settings) } }
}

/** A small picture of the theme, so the choice needs no trial. */
@Composable
private fun Swatch(name: String, preview: Palette, chosen: Boolean, modifier: Modifier, choose: () -> Unit) {
    val edge by animateColorAsState(if (chosen) accent else line, Motion.quick())
    val shape = RoundedCornerShape(16.dp)
    Column(modifier.clip(shape).background(preview.card).border(if (chosen) 2.dp else 1.dp, edge, shape)
        .selectable(chosen, role = Role.RadioButton, onClick = choose).padding(14.dp), Arrangement.spacedBy(7.dp)) {
        Spacer(Modifier.size(46.dp, 6.dp).background(preview.muted, CircleShape))
        Spacer(Modifier.fillMaxWidth(.9f).height(8.dp).background(preview.ink, CircleShape))
        Spacer(Modifier.fillMaxWidth(.6f).height(8.dp).background(preview.ink, CircleShape))
        Row(Modifier.padding(top = 6.dp).heightIn(min = 22.dp), verticalAlignment = Alignment.CenterVertically) {
            Label(name, Modifier.weight(1f), 14, preview.ink, FontWeight.Medium, 1)
            if (chosen) Symbol("Check", preview.accent, 18)
            else Spacer(Modifier.size(10.dp).background(preview.accent, CircleShape))
        }
    }
}

@Composable
fun Personal(reader: Reader, settings: Appearance, end: Dp) {
    Column(Modifier.fillMaxSize().verticalScroll(if (reader.path == "@me") reader.personalScroll else rememberScrollState())
        .padding(start = Gutter, end = Gutter, top = 12.dp, bottom = 24.dp + end), Arrangement.spacedBy(24.dp)) {
        if (reader.path == "@settings") Settings(reader, settings) else Account(reader)
    }
}

@Composable
private fun Settings(reader: Reader, settings: Appearance) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Heading("Theme")
        for ((name, preview) in themes) {
            Swatch(name, preview, name == settings.theme, Modifier.fillMaxWidth()) {
                settings.theme = name
                settings.persist()
            }
        }
    }
    SitePreferences(reader)
    reader.preferences?.let { ReadingPreferences(it, reader.library) }
    ReaderChecks(reader, true)
    Group("Opening list") {
        for (feed in feeds) Entry(feed.title, chosen = feed.path == settings.openingList) {
            settings.openingList = feed.path
            settings.persist()
        }
    }
    val activity = LocalContext.current as? Activity
    if (activity != null) {
        Group("Browser and diagnostics") {
            Entry("Moksha Settings", symbol = "Settings", arrow = true) {
                MokshaSettings.show(activity)
            }
        }
    }
    AppletStorage(reader)
    About(reader)
    Column {
        Heading("Reading size")
        Segments(listOf("Small", "Default", "Large"), settings.size) { settings.size = it; settings.persist() }
        val scale = readingScale.current
        Box(Modifier.padding(top = 12.dp).fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(card)
            .border(1.dp, line, RoundedCornerShape(16.dp)).padding(16.dp).animateContentSize(Motion.quick())) {
            BasicText("Comments and posts use this size. Titles and menus stay the same.",
                style = TextStyle(color = ink, fontSize = (16 * scale).sp, lineHeight = (24 * scale).sp, fontFamily = Rounded))
        }
    }
}

@Composable
private fun Account(reader: Reader) {
    val name = reader.account
    when {
        name.isNotBlank() -> Group {
            Row(Modifier.fillMaxWidth().clickable(role = Role.Button, onClickLabel = "Profile") { reader.user(name) }.padding(Gutter),
                verticalAlignment = Alignment.CenterVertically) {
                Portrait(name)
                Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
                    Label(name, size = 20, weight = FontWeight.Bold, lines = 1)
                    Label("View your profile", size = 14, color = muted)
                }
                Symbol("Next", muted, 16)
            }
        }
        reader.signedOut || reader.accountUnavailable -> Group {
            Column(Modifier.padding(Gutter)) {
                Label(if (reader.signedOut) "Not signed in" else "Account not checked", size = 19, weight = FontWeight.Bold)
                Label("Sign in with Hacker News to vote, comment, post and see your lists.", Modifier.padding(top = 4.dp, bottom = 16.dp), color = muted)
                Action("Sign in", Modifier.fillMaxWidth(), Tone.MAIN, "Enter") { reader.site("/login?goto=news") }
            }
        }
        else -> Group {
            Loading(Modifier.padding(Gutter)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    BoneShape(56.dp, 56.dp, shape = CircleShape)
                    Column(Modifier.padding(start = 14.dp)) { Bone(.5f, size = 20); Bone(.7f, size = 14) }
                }
            }
        }
    }
    if (name.isNotBlank()) Group("On Hacker News") {
        Entry("Edit profile or change password", "On Hacker News", arrow = true) { reader.site("/user?id=$name") }
        for ((label, symbol, route) in listOf(Triple("My submissions", "Post", "submitted"), Triple("My comments", "Discussion", "threads"),
            Triple("HN favorites", "Favorite", "favorites"), Triple("Upvoted", "Vote", "upvoted"), Triple("Hidden", "Hide", "hidden")))
            Entry(label, symbol = symbol, arrow = true) { reader.open("/$route?id=$name") }
    }
    ReaderChecks(reader, false)
    Group("On this device") {
        if (name.isNotBlank()) DraftList(reader, name)
        Entry("Saved stories", symbol = "Saved", arrow = true) { reader.tab("@saved") }
        Entry("Settings", "Theme and reading size", "Settings", arrow = true) { reader.open("@settings") }
    }
    About(reader)
    if (name.isNotBlank()) Group {
        Entry("Sign out", symbol = "Exit", tint = accent) { reader.actions.ask("Sign out", "signOut", "session") }
    }
}
