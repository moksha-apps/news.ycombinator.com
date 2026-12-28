package applet

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import kotlinx.coroutines.CancellationException
import org.json.JSONArray
import org.json.JSONObject

// One list of saved stories, choosing several of them, and the copy that stays when the site lost the story.

/** Reads [ask] now and again after every change. Gives whether that failed, and a way to try again. */
@Composable
internal fun reading(library: Library, ask: Ask): Pair<Boolean, () -> Unit> {
    var failed by remember(ask) { mutableStateOf(false) }
    var attempt by remember { mutableIntStateOf(0) }
    LaunchedEffect(ask, library.changes, attempt) {
        failed = false
        try { library.list(ask) } catch (stopped: CancellationException) { throw stopped } catch (_: Exception) { failed = true }
    }
    return failed to { attempt++ }
}

/** Saved rows, then more of them as the end comes near. */
internal fun LazyListScope.savedRows(reader: Reader, ask: Ask, failed: Boolean, again: () -> Unit, categories: Boolean) {
    val library = reader.library
    val shelf = reader.shelf
    val rows = library.entries.orEmpty()
    items(rows, { it.text("itemId") }) { record ->
        Box(Modifier.animateItem(Motion.quick(), Motion.page(), Motion.quickOut())) {
            val ticked = shelf.ticked
            if (ticked != null) Tickable(record, record.text("itemId") in ticked) { shelf.tick(record) }
            else Story(remember(record) { record.story() }, reader, SavedLook(if (categories) library.names(record.folderIds()) else emptyList(), record.savedNote(),
                { shelf.show(ShelfSheet.Saved(record)) }, { shelf.show(ShelfSheet.Sorting(listOf(record))) }, { shelf.tick(record) }))
        }
    }
    if (library.after.isNotEmpty()) item("more") {
        var trouble by remember { mutableStateOf(false) }
        var attempt by remember { mutableIntStateOf(0) }
        LaunchedEffect(library.after, attempt) {
            trouble = false
            try { library.list(ask, append = true) } catch (stopped: CancellationException) { throw stopped } catch (_: Exception) { trouble = true }
        }
        if (trouble) Note("Couldn’t read the rest.") { Action("Try again", tone = Tone.PLAIN) { attempt++ } } else StoryBones(rows.size)
    } else if (failed && rows.isNotEmpty()) item("trouble") { Note("Couldn’t read this list again.") { Action("Try again", tone = Tone.PLAIN, action = again) } }
}

@Composable
internal fun SavedList(reader: Reader, place: String, body: Modifier) {
    val library = reader.library
    val shelf = reader.shelf
    val folder = library.folders.find { it.text("id") == place }
    val title = when (place) { "all" -> "All saved"; "unfiled" -> "No category"; else -> folder?.text("name").orEmpty() }
    val narrow = shelf.askOf(place)
    val (failed, retry) = reading(library, narrow)
    val total = library.count(place)
    val ticked = shelf.ticked
    val empty = library.known && total == 0
    // A category that was deleted has no page any more.
    LaunchedEffect(folder == null, library.known) {
        if (library.known && place != "all" && place != "unfiled" && folder == null && reader.path == "@saved/$place") reader.back()
    }
    if (ticked == null) Bar(title, detail = if (library.known) stories(total) else "", back = { reader.back() }) {
        if (!empty) IconAction("Search", "Search $title") { reader.open("@saved-search" + if (folder != null) "/$place" else "") }
        IconAction("More", "Options for this list") { shelf.show(if (folder != null) ShelfSheet.Category(folder) else ShelfSheet.Listed(title)) }
    } else {
        val context = LocalContext.current
        val some = ticked.isNotEmpty() && !shelf.busy
        Bar("${ticked.size} selected", back = { shelf.ticked = null }, close = true) {
            IconAction("Folder", "Choose categories", if (some) ink else muted, enabled = some) { shelf.show(ShelfSheet.Sorting(ticked.values.toList())) }
            IconAction("Share", "Share", if (some) ink else muted, enabled = some) {
                share(context, ticked.values.joinToString("\n\n") { it.getJSONObject("snapshot").text("title") + "\nhttps://news.ycombinator.com/item?id=" + it.text("itemId") })
            }
            IconAction("Delete", "Remove from saved", if (some) danger else muted, enabled = some) { shelf.removeTicked() }
        }
    }
    Status(reader)
    FileWork(reader)
    val chips = place != "unfiled" && !empty
    if (chips) {
        Chips {
            Chip(narrow.order.label, narrow.order != LibraryOrder.SAVED, true, Role.DropdownList, "Sort") { shelf.show(ShelfSheet.Order) }
            if (place == "all") Chip(narrow.kind.label, narrow.kind != SavedKind.ANY, true, Role.DropdownList) { shelf.show(ShelfSheet.Kind) }
            Chip("With notes", narrow.notes, role = Role.Checkbox) { shelf.asked = narrow.copy(notes = !narrow.notes) }
        }
        Divider()
    }
    LazyColumn(body.background(page), reader.scroll, PaddingValues(bottom = 24.dp)) {
        val rows = library.entries.takeIf { library.ask == narrow }
        if (place == "unfiled" && !empty && ticked == null) item("sort") {
            Note("Sort these when you have a minute.", symbol = "Inbox") { Action("Select", tone = Tone.PLAIN) { shelf.ticked = emptyMap() } }
        }
        when {
            empty -> item("empty") {
                Middle { when (place) {
                    "all" -> Empty(Art.STILL, "Nothing saved yet", "Tap the bookmark on any story. Or bring over what you already keep on Hacker News.") {
                        Action("Bring them over", tone = Tone.MAIN) { reader.open("@saved-import") }
                    }
                    "unfiled" -> Empty(Art.STILL, "Everything has a place", "Stories you save without a category wait here.")
                    else -> Empty(Art.ARCH, "Nothing in here yet", "Choose this category when you save, or move something in.") {
                        if (library.count("all") > 0) Action("Choose from saved", tone = Tone.MAIN) { reader.open("@saved/all"); shelf.ticked = emptyMap() }
                    }
                } }
            }
            rows == null -> if (failed) item("failed") { LibraryTrouble(retry) } else items(6, { "bone$it" }) { Loading { StoryBones(it) } }
            rows.isEmpty() -> item("none") {
                Middle(.66f) { Empty(Art.ORBIT, "Nothing matches", "No story in $title fits what you chose.") {
                    Action("Show everything", tone = Tone.MAIN) { shelf.asked = narrow.copy(kind = SavedKind.ANY, notes = false) }
                } }
            }
            else -> savedRows(reader, narrow, failed, retry, categories = place == "all")
        }
    }
}

/** A saved story as something to tick. */
@Composable
private fun Tickable(record: JSONObject, on: Boolean, flip: () -> Unit) {
    val story = remember(record) { record.story() }
    val fill by animateColorAsState(if (on) palettes.current.tint else page, Motion.quick(), label = "picked")
    Column(Modifier.fillMaxWidth().background(fill)) {
        Row(Modifier.fillMaxWidth().toggleable(on, role = Role.Checkbox) { flip() }.heightIn(min = 72.dp).padding(horizontal = Gutter, vertical = 14.dp),
            Arrangement.spacedBy(14.dp)) {
            Tick(on)
            Column(Modifier.weight(1f)) {
                Label(story.text("title"), 15f, weight = FontWeight.Bold, lines = 1)
                Label(listOf(story.text("domain"), story.text("submitter")).filter { it.isNotBlank() }.joinToString(" · "), 13f, Modifier.padding(top = 2.dp), muted, lines = 1)
            }
        }
        Divider()
    }
}

/** What this phone kept of a story that Hacker News no longer has. */
@Composable
internal fun SavedCopy(reader: Reader, id: String, body: Modifier, end: Dp) {
    val library = reader.library
    var record by remember(id) { mutableStateOf<JSONObject?>(null) }
    var state by remember(id) { mutableStateOf("") }
    var attempt by remember { mutableIntStateOf(0) }
    LaunchedEffect(id, library.changes, attempt) {
        try {
            record = library.find(id)
            state = if (record == null) "gone" else ""
        } catch (stopped: CancellationException) { throw stopped } catch (_: Exception) { state = "failed" }
    }
    Bar("Saved copy", back = { reader.back() })
    LazyColumn(body.background(page), reader.scroll, PaddingValues(bottom = end + 24.dp)) {
        val found = record
        if (found == null) item {
            when (state) {
                "gone" -> Empty(Art.STILL, "Not in your saved list", "This story was removed from saved.")
                "failed" -> LibraryTrouble { attempt++ }
                else -> Loading { StoryBones(0) }
            }
        } else {
            val story = found.story()
            val text = story.optJSONArray("text") ?: JSONArray()
            item("why") {
                Note("The original is gone from Hacker News. " + if (text.length() > 0) "This is the text you saved." else "This is what you saved about it.")
            }
            item("story") {
                Story(story, reader, SavedLook(library.names(found.folderIds()), found.savedNote(), { reader.shelf.show(ShelfSheet.Saved(found)) },
                    { reader.shelf.show(ShelfSheet.Sorting(listOf(found))) }, { reader.shelf.show(ShelfSheet.Saved(found)) }))
            }
            if (text.length() > 0) item("text") {
                Column(Modifier.padding(horizontal = Gutter, vertical = 16.dp)) { Rich(text, reader) }
                Divider()
            }
            item("what") {
                Column(Modifier.padding(horizontal = Gutter, vertical = 18.dp), Arrangement.spacedBy(10.dp)) {
                    Action("Keep the copy", Modifier.fillMaxWidth()) { reader.back() }
                    Action("Remove", Modifier.fillMaxWidth(), Tone.DANGER) { reader.shelf.remove(found) { reader.back() } }
                }
            }
        }
    }
}
