package applet

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.triStateToggleable
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.*
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import org.json.JSONObject

// The sheets about saved stories. One is open at a time, and one step leads into the next in the same sheet.

@Composable
internal fun SavedSheets(reader: Reader) {
    Sheet(reader.shelf.sheet, reader.shelf::close) { ShelfPage(reader, it) }
}

@Composable
internal fun ShelfPage(reader: Reader, sheet: ShelfSheet) {
    val shelf = reader.shelf
    when (sheet) {
        is ShelfSheet.Save -> SaveSheet(reader, sheet)
        is ShelfSheet.Sorting -> SortingSheet(reader, sheet)
        is ShelfSheet.Saved -> SavedMenu(reader, sheet.record)
        is ShelfSheet.Category -> CategoryMenu(reader, sheet.folder)
        is ShelfSheet.Naming -> NamingSheet(reader, sheet)
        is ShelfSheet.Moving -> MovingSheet(reader, sheet.folder)
        is ShelfSheet.Noting -> NoteSheet(reader, sheet)
        is ShelfSheet.Copying -> CopySheet(reader, sheet.folder)
        is ShelfSheet.Listed -> {
            SheetTitle(sheet.title)
            val place = reader.path.substringAfter('/', "")
            if (place == "all") Entry("Sort", symbol = "Sort", value = shelf.here.order.label) { shelf.show(ShelfSheet.Order) }
            if (reader.library.count(place) > 0) Entry("Select", symbol = "Check") { shelf.show(null); shelf.ticked = emptyMap() }
            Entry("Save a copy as a file", symbol = "Export") { shelf.show(ShelfSheet.Copying(null)) }
            Entry("Saved settings", symbol = "Settings") { shelf.show(null); reader.open("@saved-settings") }
        }
        ShelfSheet.Order -> {
            SheetTitle("Sort by")
            for (order in LibraryOrder.entries) Entry(order.label, chosen = shelf.here.order == order) { shelf.asked = shelf.here.copy(order = order); shelf.show(null) }
        }
        ShelfSheet.Kind -> {
            SheetTitle("Show")
            for (kind in SavedKind.entries) Entry(kind.label, chosen = shelf.here.kind == kind) { shelf.asked = shelf.here.copy(kind = kind); shelf.show(null) }
        }
        ShelfSheet.Usual -> UsualSheet(reader)
    }
}

/** Why the last change did not happen. */
@Composable
private fun Problem(shelf: Shelf) = Reveal(shelf.problem.isNotEmpty(), Modifier.padding(horizontal = Gutter)) { Wrong(shelf.problem) }

/** A category with a box to tick. */
@Composable
private fun TickRow(folder: JSONObject, detail: String, on: Boolean?, flip: () -> Unit) {
    Column {
        Row(Modifier.fillMaxWidth().triStateToggleable(when (on) { true -> ToggleableState.On; false -> ToggleableState.Off; null -> ToggleableState.Indeterminate },
            role = Role.Checkbox, onClick = flip).padding(start = Gutter, end = 30.dp, top = 11.dp, bottom = 11.dp),
            Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Tile(folder, 38)
            Column(Modifier.weight(1f)) {
                Label(folder.text("name"), 15f, weight = FontWeight.Medium)
                Label(detail, 13f, Modifier.padding(top = 1.dp), muted)
            }
            Tick(on)
        }
        Divider()
    }
}

@Composable
private fun SaveSheet(reader: Reader, form: ShelfSheet.Save) {
    val shelf = reader.shelf
    val library = reader.library
    val words = form.words.trim()
    SheetTitle("Save to categories")
    Input(form.words, "Find or make a category", Modifier.padding(start = Gutter, end = Gutter, top = 12.dp, bottom = 4.dp).fillMaxWidth(), "Search") { form.words = fitting(form.words, it, 80) }
    for (folder in library.folders.filter { it.text("name").contains(words, true) }) {
        val id = folder.text("id")
        val on = id in form.chosen
        TickRow(folder, "${grouped(library.count(id) + if (on) 1 else 0)} saved", on) { form.chosen = if (on) form.chosen - id else form.chosen + id }
    }
    fun make() = shelf.show(ShelfSheet.Naming(null, words, form) { form.words = ""; form.chosen += it })
    if (words.isEmpty()) Entry("New category", symbol = "Add", action = ::make)
    else if (library.folders.none { it.text("name").equals(words, true) }) Entry("Make “$words”", symbol = "Add", action = ::make)
    Entry(if (form.note.isEmpty()) "Add a note" else "Note", if (form.note.isEmpty()) "" else form.note.take(120), symbol = "Edit",
        value = if (form.note.isEmpty()) "Optional" else "") {
        shelf.show(ShelfSheet.Noting(form.note, form))
    }
    Row(Modifier.padding(horizontal = Gutter, vertical = 12.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Symbol("Device", muted, 16)
        Label("Saved on this phone, in the Hacker News applet’s own library.", 13f, color = muted, height = 1.4f)
    }
    Problem(shelf)
    Action(when (form.chosen.size) { 0 -> "Save without a category"; 1 -> "Save to 1 category"; else -> "Save to ${form.chosen.size} categories" },
        Modifier.padding(horizontal = Gutter).fillMaxWidth(), Tone.MAIN, enabled = !shelf.busy) { shelf.save(form) }
}

@Composable
private fun SortingSheet(reader: Reader, form: ShelfSheet.Sorting) {
    val shelf = reader.shelf
    val library = reader.library
    val size = form.records.size
    SheetTitle(if (size == 1) "Categories" else "Add $size to")
    for (folder in library.folders) {
        val id = folder.text("id")
        val inside = form.inside(id)
        TickRow(folder, when {
            size > 1 && inside == size -> "All already here"
            size > 1 && inside > 0 -> "$inside of $size already here"
            else -> "${grouped(library.count(id))} saved"
        }, form.state(id)) { form.flip(id) }
    }
    Entry("New category", symbol = "Add") { shelf.show(ShelfSheet.Naming(null, back = form) { form.add += it }) }
    Spacer(Modifier.height(14.dp))
    Problem(shelf)
    Action("Done", Modifier.padding(horizontal = Gutter).fillMaxWidth(), Tone.MAIN, enabled = !shelf.busy) { shelf.sort(form) }
}

@Composable
private fun SavedMenu(reader: Reader, record: JSONObject) {
    val shelf = reader.shelf
    val context = LocalContext.current
    val id = record.text("itemId")
    val link = "https://news.ycombinator.com/item?id=$id"
    val places = record.folderIds().size
    val folder = reader.library.folders.find { it.text("id") == reader.path.substringAfter('/', "") && it.text("id") in record.folderIds() }
    SheetTitle("Saved story", record.getJSONObject("snapshot").text("title"))
    Entry("Change categories", symbol = "Folder", value = if (places == 0) "None" else "$places") { shelf.show(ShelfSheet.Sorting(listOf(record))) }
    Entry(if (record.savedNote().isEmpty()) "Add a note" else "Edit note", symbol = "Edit") { shelf.note(record) }
    Entry("Open the story", symbol = "Website") { shelf.show(null); reader.item(id) }
    Entry("Copy link", symbol = "Link") { shelf.show(null); context.copy(link); reader.say("Link copied") }
    Entry("Share", symbol = "Share") { shelf.show(null); reader.sharing = record.story() }
    if (reader.path.startsWith("@saved/")) Entry("Select more", symbol = "Check") { shelf.show(null); shelf.tick(record) }
    if (folder != null) Entry("Take out of ${folder.text("name")}", symbol = "Remove") { shelf.takeOut(record, folder) }
    Entry("Remove from saved", symbol = "Delete", tint = danger) { shelf.remove(record) { if (reader.path.startsWith("@saved-copy")) reader.back() } }
}

@Composable
private fun CategoryMenu(reader: Reader, folder: JSONObject) {
    val shelf = reader.shelf
    val library = reader.library
    val id = folder.text("id")
    val count = library.count(id)
    val open = reader.path == "@saved/$id"
    SheetTitle(folder.text("name"), stories(count))
    if (open && count > 0) Entry("Select stories", symbol = "Check") { shelf.show(null); shelf.ticked = emptyMap() }
    Entry("Rename", symbol = "Edit") { shelf.show(ShelfSheet.Naming(folder)) }
    Entry("Change colour", symbol = "Palette") { shelf.show(ShelfSheet.Naming(folder)) }
    if (library.folders.size > 1) Entry("Reorder categories", symbol = "Drag") { shelf.show(null); reader.open("@saved-order") }
    if (library.folders.size > 1 && count > 0) Entry("Move everything to another category", symbol = "Merge") { shelf.show(ShelfSheet.Moving(folder)) }
    if (count > 0) Entry("Save a copy as a file", symbol = "Export") { shelf.show(ShelfSheet.Copying(folder)) }
    Entry("Delete category", symbol = "Delete", tint = danger) { shelf.discard(folder) }
}

@Composable
private fun NamingSheet(reader: Reader, form: ShelfSheet.Naming) {
    val shelf = reader.shelf
    val mine = form.folder?.text("id")
    val clean = form.name.trim().replace(Regex("\\s+"), " ")
    // A category this form has already made is its own, even when saving went on to ask for another try.
    val own = form.base?.text("id") ?: mine
    val taken = reader.library.folders.any { it.text("id") != own && it.text("name").equals(clean, true) }
    val other = form.other
    if (other != null) {
        val renamed = !other.text("name").equals(clean)
        SheetTitle("This category changed")
        Column(Modifier.padding(horizontal = Gutter, vertical = 14.dp), Arrangement.spacedBy(10.dp)) {
            Label("It got another ${if (renamed) "name" else "colour"} while you were editing. Which should it keep?", 15f, Modifier.padding(bottom = 6.dp), height = 1.45f)
            Problem(shelf)
            Action(if (renamed) other.text("name") else "The new colour", Modifier.fillMaxWidth()) { shelf.close() }
            Action(if (renamed) clean else form.hue.name, Modifier.fillMaxWidth(), enabled = !shelf.busy) { shelf.name(form) }
        }
        return
    }
    SheetTitle(if (mine == null) "New category" else "Edit category")
    val field = remember { FocusRequester() }
    LaunchedEffect(form) { if (mine == null) runCatching { field.requestFocus() } }
    Column(Modifier.padding(horizontal = Gutter)) {
        Field("Name", Modifier.padding(top = 12.dp), error = if (taken) "You already have “$clean”. Pick another name." else shelf.problem) {
            Input(form.name, "For example, Weekend reading", Modifier.fillMaxWidth().focusRequester(field), error = taken) { form.name = fitting(form.name, it, 80); shelf.problem = "" }
        }
        Field("Colour", Modifier.padding(top = 18.dp, bottom = 18.dp)) { Swatches(form.hue) { form.hue = it } }
        Action(if (mine == null) "Make category" else "Save", Modifier.fillMaxWidth(), Tone.MAIN, enabled = clean.isNotEmpty() && !taken && !shelf.busy) { shelf.name(form) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Swatches(chosen: Hue, choose: (Hue) -> Unit) {
    FlowRow(Modifier.selectableGroup(), Arrangement.spacedBy(8.dp), Arrangement.spacedBy(8.dp)) {
        for (hue in hues) {
            val on = hue == chosen
            Box(Modifier.size(48.dp).clip(Corner).background(card).border(if (on) 2.dp else 1.dp, if (on) ink else edge, Corner)
                .selectable(on, role = Role.RadioButton) { choose(hue) }.semantics { contentDescription = hue.name }.padding(6.dp)
                .background(Color(hue.argb), Corner), Alignment.Center) {
                if (on) Symbol("Check", if (hue.name == "Gold") Color(0xff22100c) else Color(0xfffbf7ef), 18)
            }
        }
    }
}

/** A category to pick one of. */
@Composable
private fun PickRow(folder: JSONObject, detail: String, on: Boolean, pick: () -> Unit) =
    Entry(folder.text("name"), detail, chosen = on, lead = { Tile(folder, 38) }, action = pick)

@Composable
private fun MovingSheet(reader: Reader, from: JSONObject) {
    val shelf = reader.shelf
    val library = reader.library
    var to by remember(from) { mutableStateOf<JSONObject?>(null) }
    SheetTitle("Move all to")
    for (folder in library.folders.filter { it.text("id") != from.text("id") })
        PickRow(folder, "${grouped(library.count(folder.text("id")))} saved", folder.text("id") == to?.text("id")) { to = folder }
    Spacer(Modifier.height(14.dp))
    Problem(shelf)
    Action(to?.let { "Move ${stories(library.count(from.text("id")))} to ${it.text("name")}" } ?: "Choose a category",
        Modifier.padding(horizontal = Gutter).fillMaxWidth(), Tone.MAIN, enabled = to != null && !shelf.busy) { to?.let { shelf.move(from, it) } }
}

@Composable
private fun NoteSheet(reader: Reader, form: ShelfSheet.Noting) {
    val shelf = reader.shelf
    val clean = form.text.trim()
    val length = clean.codePointCount(0, clean.length)
    val over = length > NOTE_LIMIT
    val field = remember { FocusRequester() }
    LaunchedEffect(form) { runCatching { field.requestFocus() } }
    SheetTitle("Note")
    Column(Modifier.padding(horizontal = Gutter)) {
        Field("Kept on this phone", Modifier.padding(top = 12.dp, bottom = 18.dp), "${grouped(length)}/${grouped(NOTE_LIMIT)}",
            error = if (over) "Cut ${grouped(length - NOTE_LIMIT)} to save this note." else shelf.problem) {
            Area(form.text, "Write a note", Modifier.fillMaxWidth().focusRequester(field), error = over) { form.text = fitting(form.text, it, NOTE_LIMIT * 4) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (form.had) Action("Delete note", Modifier.weight(1f), Tone.DANGER, enabled = !shelf.busy) { shelf.write(form, "") }
            Action(if (form.had) "Save" else "Save note", Modifier.weight(1f), Tone.MAIN, enabled = !over && !shelf.busy && (form.had || clean.isNotEmpty())) { shelf.write(form, clean) }
        }
    }
}

@Composable
private fun CopySheet(reader: Reader, folder: JSONObject?) {
    val files = (LocalContext.current as? MainActivity)?.files
    var format by remember { mutableStateOf(ExportFormat.PAGE) }
    var notes by remember { mutableStateOf(false) }
    SheetTitle("Save a copy as a file", folder?.text("name").orEmpty())
    for ((kind, title, detail) in listOf(Triple(ExportFormat.PAGE, "Web page", "Readable in any browser"),
        Triple(ExportFormat.TABLE, "Spreadsheet (CSV)", "One row for each story"), Triple(ExportFormat.BACKUP, "Full backup", "Can be brought back into this applet")))
        Entry(title, detail, chosen = format == kind) { format = kind }
    Entry("Include notes", picked = notes) { notes = !notes }
    Spacer(Modifier.height(14.dp))
    Action("Choose where to save", Modifier.padding(horizontal = Gutter).fillMaxWidth(), Tone.MAIN) {
        reader.shelf.show(null)
        files?.export(format, notes, folder?.text("id"))
    }
}

@Composable
private fun UsualSheet(reader: Reader) {
    val rules = reader.preferences ?: return
    val folders = reader.library.folders
    val current = folders.find { it.text("id") == rules.defaultFolder }?.text("id").orEmpty()
    fun choose(id: String) { rules.defaultFolder = id; rules.persist(); reader.shelf.show(null) }
    SheetTitle("Usual category", "Where a story goes when you tap Save")
    Entry("None", chosen = current.isEmpty()) { choose("") }
    for (folder in folders) PickRow(folder, "", folder.text("id") == current) { choose(folder.text("id")) }
}
