package applet

import android.text.format.Formatter
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import kotlinx.coroutines.CancellationException

@Composable
internal fun SavedSettings(reader: Reader, body: Modifier, end: Dp) {
    val library = reader.library
    val shelf = reader.shelf
    val rules = reader.preferences
    val context = LocalContext.current
    val files = (context as? MainActivity)?.files
    loadedLibrary(reader)
    var size by remember { mutableStateOf("") }
    LaunchedEffect(library.changes) {
        size = try { Formatter.formatShortFileSize(context, library.bytes()) } catch (stopped: CancellationException) { throw stopped } catch (_: Exception) { "" }
    }
    val total = library.count("all")
    Bar("Saved settings", back = { reader.back() })
    FileWork(reader)
    LazyColumn(body.background(page), reader.scroll, PaddingValues(bottom = end + 24.dp)) {
        if (rules != null) item("saving") {
            Group("When you save") {
                Entry("Ask for a category every time", "Otherwise Save is one tap", on = rules.prompt) { rules.prompt = !rules.prompt; rules.persist() }
                Entry("Usual category", value = library.names(setOf(rules.defaultFolder)).firstOrNull() ?: "None", arrow = true) { shelf.show(ShelfSheet.Usual) }
            }
        }
        item("library") {
            Group("Your library") {
                Entry("Favorites and upvoted", arrow = true) { reader.open("@saved-import") }
                Entry("Save a copy as a file", arrow = true, enabled = total > 0) { shelf.show(ShelfSheet.Copying(null)) }
                Entry("Bring in a file", "A full backup from this applet", arrow = true) { files?.restore() }
                Entry("Space used", value = size)
            }
        }
        if (total > 0 || library.folders.isNotEmpty()) item("delete") {
            Group("Delete") {
                Entry("Delete everything saved", symbol = "Delete", tint = danger) {
                    val folders = library.folders.size
                    reader.asking = Question("Delete everything saved?", stories(total) + when (folders) { 0 -> ""; 1 -> ", 1 category"; else -> ", $folders categories" } +
                        " and all notes go from this phone. This can’t be undone.", "Delete all", harmful = true) {
                        shelf.act { library.clearLibrary(); reader.say("Everything saved is deleted") }
                    }
                }
            }
        }
        item("where") {
            Label("Saved on this phone, in the Hacker News applet’s own library. Uninstalling the applet deletes it, so save a copy first.", 13.5f,
                Modifier.padding(horizontal = Gutter, vertical = 14.dp), muted, height = 1.45f)
        }
    }
}

private val sources = listOf("favorites", "upvoted")
private fun notSaved(count: Int) = if (count == 1) "1 story couldn’t be saved." else "${grouped(count)} stories couldn’t be saved."

/** Copies favorites and upvoted stories from the site into the saved list. It never changes them there. */
@Composable
internal fun BringOver(reader: Reader, body: Modifier, end: Dp) {
    val lists = reader.siteLists
    val owner = reader.account
    val progress = lists?.progress
    var revision by remember { mutableIntStateOf(0) }
    val place = remember(owner, revision) { if (lists == null || owner.isBlank()) "" else lists.destination(owner, "favorites") }
    val watch = remember(owner, revision) { lists != null && owner.isNotBlank() && lists.automatic(owner, "favorites") }
    fun set(folder: String, auto: Boolean) {
        if (owner.isBlank()) { reader.needs = "bring over your lists"; return }
        sources.forEach { lists?.options(owner, it, folder, auto) }
        revision++
    }
    fun start() { if (owner.isBlank()) reader.needs = "bring over your lists" else lists?.start(owner, sources) }
    val stage = progress?.stage
    // The message that follows says how many came, so this page has nothing left to say.
    LaunchedEffect(stage) { if (stage == Bringing.Stage.DONE) { lists.forget(); if (reader.path == "@saved-import") reader.back() } }
    Bar("Favorites and upvoted", back = { reader.back() }, close = true)
    when (stage) {
        Bringing.Stage.RUNNING -> {
            val count = progress.added + progress.here
            Column(body.background(page).padding(horizontal = 24.dp).semantics { liveRegion = LiveRegionMode.Polite }, Arrangement.Center) {
                Label("${grouped(count)} so far", 24f, weight = FontWeight.Bold)
                Working(true, Modifier.padding(vertical = 14.dp))
                if (progress.failed > 0) Label(notSaved(progress.failed), 15f, Modifier.padding(bottom = 10.dp), danger)
                Label("You can leave this screen. It carries on while the applet is open and picks up where it stopped.", 15f, color = muted, height = 1.45f)
            }
            Foot(Modifier.padding(bottom = end)) { Action("Stop", Modifier.fillMaxWidth()) { lists.stop() } }
        }
        Bringing.Stage.FAILED, Bringing.Stage.STOPPED, Bringing.Stage.PARTLY -> LazyColumn(body.background(page)) {
            item {
                val count = progress.added + progress.here
                val saved = if (count == 1) "1 is saved." else "${grouped(count)} are saved."
                val rest = when {
                    stage == Bringing.Stage.PARTLY -> "Try again and only those are added."
                    count == 0 -> "Nothing was brought over yet. Try again in a minute."
                    else -> "The rest can wait: try again and it carries on from there."
                }
                Empty(Art.PEAK, when (stage) {
                    Bringing.Stage.FAILED -> "Hacker News stopped answering"
                    Bringing.Stage.PARTLY -> "Some are missing"
                    else -> "Stopped"
                }, listOf(if (count == 0) "" else saved, if (progress.failed == 0) "" else notSaved(progress.failed), rest).filter { it.isNotEmpty() }.joinToString(" ")) {
                    Action("Carry on", tone = Tone.MAIN, symbol = "Refresh", action = ::start)
                    Action("Leave it") { lists.forget(); reader.back() }
                }
            }
        }
        else -> {
            val missing = if (lists == null || owner.isBlank()) 0 else lists.unsaved(owner, sources)
            LazyColumn(body.background(page)) {
                if (missing > 0) item("missing") { Note(notSaved(missing) + " Carry on to try again.", symbol = "Warning") }
                item {
                    Group("Put them in") {
                        Entry("No category", chosen = place.isEmpty()) { set("", watch) }
                        Entry("A new category", "Named “From Hacker News”", chosen = place.isNotEmpty()) { set(ARRIVALS, watch) }
                    }
                    Group("And after that") {
                        Entry("Check for new ones when the applet opens", on = watch) { set(place, !watch) }
                    }
                    Label("The copies stay on this phone, also after you sign out. Nothing changes on Hacker News.", 13.5f,
                        Modifier.padding(horizontal = Gutter, vertical = 14.dp), muted, height = 1.45f)
                }
            }
            Foot(Modifier.padding(bottom = end)) {
                Action(if (owner.isNotBlank() && lists != null && (missing > 0 || sources.any { lists.resume(owner, it) })) "Carry on" else "Start", Modifier.fillMaxWidth(), Tone.MAIN, action = ::start)
            }
        }
    }
}
