package applet

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.unit.*
import kotlinx.coroutines.delay

/** Looks through titles, people, sites and notes on this phone. [place] is where it starts. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SavedSearch(reader: Reader, place: String, body: Modifier, end: Dp) {
    val library = reader.library
    val shelf = reader.shelf
    var within by remember(place) { mutableStateOf(place) }
    val field = remember { FocusRequester() }
    val focus = LocalFocusManager.current
    LaunchedEffect(Unit) { if (shelf.words.isBlank()) runCatching { field.requestFocus() } }
    // The list follows the typing after a short pause.
    var words by remember { mutableStateOf(shelf.words.trim()) }
    LaunchedEffect(shelf.words) {
        if (shelf.words.isNotBlank()) delay(200)
        words = shelf.words.trim()
    }
    Column {
        Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = Gutter, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            IconAction("Back") { reader.back() }
            Input(shelf.words, "Search text, people and notes", Modifier.weight(1f).padding(start = 4.dp).focusRequester(field), "Search",
                submit = { shelf.looked(); focus.clearFocus() }) { shelf.words = it.take(200) }
        }
        Divider()
    }
    val places = listOf("all" to "Everywhere") + library.folders.map { it.text("id") to it.text("name") }
    if (words.isEmpty()) {
        LazyColumn(body.background(page), reader.scroll, PaddingValues(bottom = end + 24.dp)) {
            if (shelf.recent.isNotEmpty()) {
                item("recent") { Heading("Recent", action = "Clear") { shelf.recent = emptyList() } }
                items(shelf.recent, { "r$it" }) { recent -> Entry(recent, symbol = "Clock") { shelf.words = recent; focus.clearFocus() } }
            }
            if (places.size > 1) item("within") {
                Heading("Look in")
                FlowRow(Modifier.padding(horizontal = Gutter), Arrangement.spacedBy(8.dp)) {
                    for ((id, name) in places) Chip(name, within == id) { within = id }
                }
            }
        }
        return
    }
    val ask = Ask(within, words)
    val (failed, retry) = reading(library, ask)
    if (places.size > 1) {
        Chips { for ((id, name) in places) Chip(name, within == id) { within = id } }
        Divider()
    }
    val rows = library.entries.takeIf { library.ask == ask }
    LazyColumn(body.background(page), reader.scroll, PaddingValues(bottom = end + 24.dp)) {
        when {
            rows == null -> if (failed) item("failed") { LibraryTrouble(retry) } else items(4, { "bone$it" }) { Loading { StoryBones(it) } }
            rows.isEmpty() -> item("none") {
                val name = places.find { it.first == within }?.second
                Middle { Empty(Art.ORBIT, "Nothing found", if (within == "all") "Nothing you saved mentions “$words”." else "Nothing in $name mentions “$words”.") {
                    if (within != "all") Action("Search everywhere", tone = Tone.MAIN) { within = "all" }
                    Action("Search Hacker News", tone = if (within == "all") Tone.MAIN else Tone.SOFT) { shelf.looked(); reader.findStories(words) }
                } }
            }
            else -> {
                item("found") { Heading(if (library.after.isEmpty()) "${grouped(rows.size)} found" else "${grouped(rows.size)}+ found") }
                savedRows(reader, ask, failed, retry, categories = true)
            }
        }
    }
    DisposableEffect(Unit) { onDispose { shelf.looked() } }
}
