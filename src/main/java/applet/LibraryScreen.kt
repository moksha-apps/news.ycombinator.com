package applet

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.zIndex
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import kotlinx.coroutines.*
import org.json.JSONObject

@Composable
fun StoryMenu(reader: Reader) = Sheet(reader.storyMenu, { reader.storyMenu = null }) { row ->
    val context = LocalContext.current
    val id = row.text("id")
    fun close() { reader.storyMenu = null }
    fun act(label: String, command: String, undo: Boolean) = reader.actions.ask(label, command, label.lowercase() + ":$id",
        JSONObject().put("id", id).put("undo", undo))
    fun copy(kind: String, url: String) {
        context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText(kind, url))
        close()
    }
    val article = row.text("articleUrl").takeIf { articleUri(it) != null }
    val link = "https://news.ycombinator.com/item?id=$id"
    SheetTitle(row.text("title"), listOf(row.text("domain"), facts(row)).filter { it.isNotBlank() }.joinToString(" · "))
    if (article != null) {
        val pdf = pdfContext(article)
        Entry(if (pdf == null) "Read article" else "Open PDF", pdf.orEmpty(), symbol = "Website") { close(); reader.article(row) }
        Entry("Open in browser") { close(); reader.browse(article) }
        archiveLookup(article)?.let { archive ->
            Entry("Find an archived copy", "Look up the public link on the Wayback Machine") {
                close()
                reader.visit(archive, row.text("title"), "Archived copy · " + facts(row))
            }
        }
    }
    if (reader.path != "/item?id=$id") Entry("Discussion", symbol = "Discussion") { close(); reader.item(id) }
    Entry(if (id in reader.library.ids) "Edit bookmark" else "Save story", symbol = "Saved") { reader.keep(row) }
    if (reader.account.isNotEmpty() && !reader.path.startsWith("@")) {
        ItemActions(reader, row, ::close)
        voteOn(row, reader)?.let { Entry(if (row.optBoolean("voted")) "Unvote" else "Upvote", symbol = "Vote", action = it) }
        if (row.optBoolean("canHide")) Entry("Hide", symbol = "Hide") { act("Hide", "setHidden", false) }
        if (row.optBoolean("canUnhide")) Entry("Unhide", symbol = "Hide") { act("Unhide", "setHidden", true) }
        if (row.optBoolean("canFlag")) Entry("Flag", symbol = "Flag") { act("Flag", "setFlagged", false) }
    }
    Divider(Modifier.padding(horizontal = Gutter, vertical = 6.dp))
    if (article != null) {
        Entry("Share article", symbol = "Share") { close(); share(context, article) }
        Entry("Copy article link", symbol = "Copy") { copy("article", article) }
    }
    val domain = row.text("domain")
    if (domain.matches(Regex("[A-Za-z0-9.-]{1,253}"))) Entry("More from $domain") { close(); reader.open("/from?site=$domain") }
    if (article != null) Entry("Previous discussions") { close(); reader.findStories(article) }
    reader.preferences?.let { rules ->
        val author = row.text("submitter")
        if (author.isNotBlank()) Entry("Mute $author") { rules.mute(Mute.AUTHOR, author); close() }
        if (domain.isNotBlank()) Entry("Mute " + domain.substringBefore('/')) { rules.mute(Mute.DOMAIN, domain.substringBefore('/')); close() }
    }
    Entry("Share discussion", symbol = "Share") { close(); share(context, link) }
    Entry("Copy discussion link", symbol = "Copy") { copy("discussion", link) }
}

@Composable
fun LibraryScreen(reader: Reader, end: Dp) = key(reader.path) {
    val library = reader.library
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var listing by remember { mutableStateOf(true) }
    var loaded by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    var retry by remember { mutableIntStateOf(0) }
    var pendingRemoval by remember { mutableStateOf<JSONObject?>(null) }
    var entry by remember { mutableStateOf<JSONObject?>(null) }
    var note by remember { mutableStateOf("") }
    var selected by remember { mutableStateOf(emptySet<String>()) }
    var folderColor by remember { mutableStateOf("") }
    var folder by remember { mutableStateOf<JSONObject?>(null) }
    var name by remember { mutableStateOf("") }
    var selecting by remember(library.filter, library.query) { mutableStateOf(false) }
    var chosen by remember(selecting) { mutableStateOf(emptySet<String>()) }
    var sheet by remember(selecting) { mutableStateOf("") }
    var moving by remember(folder) { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    val editing = reader.path == "@save"
    val saved = reader.path == "@saved"
    val story = reader.editing
    suspend fun runAction(action: suspend () -> Unit) {
        error = ""
        try {
            action()
        } catch (e: CancellationException) {
            throw e
        } catch (e: LibraryError) {
            error = e.message.orEmpty()
        } catch (_: Exception) {
            error = "Couldn’t access bookmarks. Try again."
        }
    }
    fun change(action: suspend () -> Unit) {
        if (busy) return
        busy = true
        scope.launch {
            try { runAction(action) } finally { busy = false }
        }
    }
    fun remove(record: JSONObject, approved: Boolean = false) {
        if (!approved && record.savedNote().isNotBlank()) { pendingRemoval = record; return }
        change {
            library.remove(record)
            pendingRemoval = null
            if (editing) reader.back() else library.list()
        }
    }
    Sheet(pendingRemoval, { pendingRemoval = null }) { record ->
        SheetTitle("Remove bookmark and private note?", record.story().text("title"))
        Entry("Keep bookmark") { pendingRemoval = null }
        Entry("Remove both", tint = accent) { remove(record, approved = true) }
    }
    LaunchedEffect(retry) {
        runAction {
            library.load()
            if (editing) {
                entry = library.find(requireNotNull(story).getString("id"))
                note = entry?.savedNote().orEmpty()
                selected = entry?.folderIds() ?: reader.defaultFolders()
            }
            loaded = true
        }
    }
    LaunchedEffect(loaded, library.query, library.filter, library.order, retry) {
        if (loaded && saved) {
            listing = true
            library.entries = emptyList()
            library.after = ""
            runAction {
                if (library.query.isNotEmpty()) delay(250)
                library.list()
                val anchor = reader.scroll.firstVisibleItemIndex
                while (library.entries.size <= anchor && library.after.isNotEmpty()) {
                    val last = library.after
                    library.list(true)
                    if (library.after == last) break
                }
            }
            listing = false
        }
    }
    Column(Modifier.fillMaxSize()) {
        Working(busy, rail = false)
        Notice(error.isNotEmpty(), error) { Action("Reload", tone = Tone.PLAIN) { retry++ } }
        when {
            editing && story != null -> Column(Modifier.weight(1f).verticalScroll(rememberScrollState())
                .padding(start = Gutter, end = Gutter, top = 12.dp, bottom = 24.dp + end), Arrangement.spacedBy(20.dp)) {
                Group {
                    Column(Modifier.padding(Gutter)) {
                        Label(story.text("domain").ifBlank { "Hacker News" }, size = 13, color = muted)
                        Label(story.text("title"), Modifier.padding(top = 2.dp), 17, weight = FontWeight.Bold)
                    }
                }
                if (!loaded) {
                    if (error.isEmpty()) Loading { BoneShape(400.dp, 48.dp, shape = RoundedCornerShape(14.dp)); repeat(3) { EntryBones() } }
                    return@Column
                }
                Column {
                    val length = note.codePointCount(0, note.length)
                    Heading("Note")
                    Input(note, "Add a note", Modifier.fillMaxWidth(), "Edit") { note = it }
                    Label("$length of $NOTE_LIMIT", color = if (length > NOTE_LIMIT) accent else muted)
                }
                Column {
                    Heading("Folders")
                    if (library.folders.isNotEmpty()) Group(modifier = Modifier.padding(bottom = 12.dp)) {
                        for (f in library.folders) {
                            val id = f.text("id")
                            Row(Modifier.fillMaxWidth().heightIn(min = 54.dp).toggleable(id in selected, role = Role.Checkbox) {
                                selected = if (id in selected) selected - id else selected + id
                            }.padding(horizontal = Gutter), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
                                Symbol("Folder", folderColors[f.text("color")] ?: if (id in selected) accent else muted, 20, id in selected)
                                Label(f.text("name"), Modifier.weight(1f), 16)
                                if (id in selected) Symbol("Check", accent, 20)
                            }
                        }
                    }
                    NewFolder(name, { name = it }) {
                        change {
                            val title = name.trim()
                            selected += library.folder(null, title)
                            name = ""
                        }
                    }
                }
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Action("Save", Modifier.fillMaxWidth(), Tone.MAIN, enabled = !busy && note.codePointCount(0, note.length) <= NOTE_LIMIT) { change { library.save(story, entry, note, selected); reader.back() } }
                    if (entry != null) Action("Remove bookmark", Modifier.fillMaxWidth(), Tone.DANGER) {
                        remove(requireNotNull(entry))
                    }
                }
            }
            saved -> {
                Input(library.query, "Search saved stories", Modifier.fillMaxWidth().padding(start = Gutter, end = Gutter, top = 2.dp), "Search") { library.query = it }
                LazyRow(Modifier.fillMaxWidth().padding(vertical = 4.dp), contentPadding = PaddingValues(horizontal = Gutter),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val choices = listOf("all" to "All", "unfiled" to "Unfiled") +
                        library.folders.map { it.text("id") to it.text("name") }
                    item { Chip(library.order.label, menu = true, role = Role.Button) { sheet = "Sort saved items" } }
                    items(choices) { (id, title) ->
                        val count = library.counts.optInt(id, library.folders.find { it.text("id") == id }?.optInt("count") ?: 0)
                        Chip(if (count > 0) "$title  $count" else title, library.filter == id) { library.filter = id }
                    }
                    item {
                        Chip(if (selecting) "Cancel" else "Select items", selecting, role = Role.Button) {
                            selecting = !selecting
                        }
                    }
                    item { Chip("Folders and files", role = Role.Button) { reader.open("@folders") } }
                }
                if (selecting) Row(Modifier.padding(horizontal = Gutter), verticalAlignment = Alignment.CenterVertically) {
                    Label("${chosen.size} selected", Modifier.weight(1f))
                    Action("Organize", enabled = chosen.isNotEmpty() && !busy) { sheet = "Organize" }
                }
                Sheet(sheet.takeIf { it.isNotBlank() }, { sheet = "" }) { mode ->
                    fun apply(action: suspend () -> Unit) = change {
                        action()
                        sheet = ""
                        selecting = false
                        retry++
                    }
                    SheetTitle(mode)
                    if (mode == "Sort saved items") {
                        for (option in LibraryOrder.entries) Entry(option.label, chosen = library.order == option) {
                            library.order = option
                            reader.scroll.requestScrollToItem(0)
                            sheet = ""
                        }
                        Label("Points and story dates reflect what was available when you saved the item. Missing values appear last.", Modifier.padding(Gutter), color = muted)
                    } else if (mode == "Remove saved items?") {
                        Label("Remove ${chosen.size} items from Saved and all folders? Their notes will be permanently lost.", Modifier.padding(Gutter))
                        Entry("Keep items") { sheet = "Organize" }
                        Entry("Remove permanently", tint = accent) { apply { library.bulk(chosen, delete = true) } }
                    } else {
                        for (category in library.folders) {
                            val id = category.text("id")
                            Entry("Add to " + category.text("name")) { apply { library.bulk(chosen, add = id) } }
                            if (library.entries.any { it.text("itemId") in chosen && id in it.folderIds() }) {
                                Entry("Remove from " + category.text("name"), "Keep in Saved") { apply { library.bulk(chosen, detach = id) } }
                            }
                        }
                        Entry("Remove from Saved", tint = accent) { sheet = "Remove saved items?" }
                    }
                    if (error.isNotBlank()) Label(error, Modifier.padding(Gutter), color = accent)
                }
                Notice(library.removed != null, "Removed from Saved.") {
                    Action("Undo", tone = Tone.PLAIN) { change { library.undo(); library.list() } }
                }
                Divider()
                val waiting = !loaded || listing
                Pull(false, Modifier.weight(1f).fillMaxWidth().background(card), { retry++ }) {
                    LazyColumn(Modifier.fillMaxSize(), if (waiting) rememberLazyListState() else reader.scroll, PaddingValues(bottom = end)) {
                        if (waiting) { if (error.isEmpty()) item { Loading { repeat(6) { StoryBones(it) } } } }
                        else if (library.entries.isEmpty() && error.isEmpty()) item {
                            if (library.query.isEmpty()) Empty(Art.ARCH, "No saved stories here", "Tap the bookmark under a story to save it here.")
                            else Empty(Art.STILL, "No matches", "Try other words.")
                        }
                        items(library.entries, key = { it.getString("itemId") }) { record ->
                            val row = remember(record) { runCatching { record.story() }.getOrNull() }
                            val names = record.folderIds().let { ids -> library.folders.filter { it.text("id") in ids }.map { it.text("name") } }
                            Box(Modifier.animateItem()) {
                                if (row != null && selecting) {
                                    val id = record.getString("itemId")
                                    Entry(row.text("title"), if (id in chosen) "Selected" else "Select", chosen = id in chosen) {
                                        when {
                                            id in chosen -> chosen -= id
                                            chosen.size < 100 -> chosen += id
                                            else -> error = "Select up to 100 items at a time."
                                        }
                                    }
                                } else if (row != null) Story(row, reader, listOf(names.joinToString(", "), record.savedNote())
                                    .filter { it.isNotBlank() }.joinToString(" · ")) { remove(record) }
                                else Label("Unsupported bookmark", Modifier.padding(Gutter), color = muted)
                            }
                        }
                        if (library.after.isNotEmpty()) item {
                            Action("More", Modifier.fillMaxWidth().padding(Gutter)) { change { library.list(true) } }
                        }
                    }
                }
            }
            else -> Column(Modifier.weight(1f).verticalScroll(rememberScrollState())
                .padding(start = Gutter, end = Gutter, top = 12.dp, bottom = 24.dp + end), Arrangement.spacedBy(20.dp)) {
                if (loaded) {
                    ImportLists(reader)
                    LibraryFiles(library) { retry++ }
                }
                NewFolder(if (folder == null) name else "", { name = it }) { change { library.folder(null, name.trim()); name = "" } }
                if (!loaded) { if (error.isEmpty()) Group { Loading { repeat(3) { EntryBones() } } } }
                else if (library.folders.isEmpty()) Empty(Art.ARCH, "No folders yet", "Folders keep saved stories together on this device.")
                else Group {
                    val centers = remember(library.folders) { mutableMapOf<Int, Float>() }
                    for ((index, item) in library.folders.withIndex()) key(item.text("id")) {
                        val count = library.counts.optInt(item.text("id"), item.optInt("count"))
                        var drag by remember { mutableFloatStateOf(0f) }
                        Box(Modifier.fillMaxWidth().onGloballyPositioned {
                            centers[index] = it.positionInParent().y + it.size.height / 2f
                        }.zIndex(if (drag == 0f) 0f else 1f).graphicsLayer { translationY = drag }
                            .background(card).pointerInput(library.folders, busy) {
                                if (!busy) detectDragGesturesAfterLongPress(
                                    onDragCancel = { drag = 0f },
                                    onDragEnd = {
                                        val y = (centers[index] ?: 0f) + drag
                                        val target = centers.minByOrNull { kotlin.math.abs(it.value - y) }?.key ?: index
                                        drag = 0f
                                        if (target != index) change { library.reorder(item, target - index) }
                                    }
                                ) { event, delta -> event.consume(); drag += delta.y }
                            }) {
                            Entry(item.text("name"), "$count " + if (count == 1) "story" else "stories", "Folder", arrow = true) {
                                folder = item; name = item.text("name"); folderColor = item.text("color"); deleting = false
                            }
                        }
                    }
                }
            }
        }
    }
    fun close() { folder = null; name = ""; deleting = false }
    Sheet(folder, ::close) { item ->
        SheetTitle(item.text("name"))
        Column(Modifier.padding(horizontal = Gutter), Arrangement.spacedBy(12.dp)) {
            if (deleting) Label("Delete this folder? Its stories stay in Saved.")
            else {
                Input(name, "Folder name", Modifier.fillMaxWidth(), "Folder") { name = it }
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(folderColors.keys.toList()) { choice ->
                        Chip(choice.replaceFirstChar { it.titlecase() }, folderColor == choice) { folderColor = choice }
                    }
                }
            }
            if (!deleting) {
                val position = library.folders.indexOf(item)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Action("Move up", enabled = position > 0) { change { library.reorder(item, -1); close() } }
                    Action("Move down", enabled = position in 0 until library.folders.lastIndex) { change { library.reorder(item, 1); close() } }
                }
                if (library.folders.size > 1) Entry("Move all items to…", "Keep other folder memberships") { moving = !moving }
                if (moving) for (to in library.folders) if (to.text("id") != item.text("id")) {
                    Entry(to.text("name")) { change { library.moveContents(item.text("id"), to.text("id")); close() } }
                }
            }
            if (error.isNotEmpty()) Label(error, color = accent)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (deleting) {
                    Action("Keep", Modifier.weight(1f)) { deleting = false }
                    Action("Confirm delete", Modifier.weight(1f), Tone.MAIN) { change { library.folder(item, null); close() } }
                } else {
                    Action("Delete", Modifier.weight(1f), Tone.DANGER) { deleting = true }
                    Action("Save changes", Modifier.weight(1f), Tone.MAIN, enabled = name.isNotBlank() && (name.trim() != item.text("name") || folderColor != item.text("color"))) {
                        change { library.folder(item, name.trim(), folderColor); close() }
                    }
                }
            }
        }
    }
}

@Composable
private fun NewFolder(name: String, edit: (String) -> Unit, create: () -> Unit) {
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        Input(name, "New folder", Modifier.weight(1f), "Folder", change = edit)
        Action("Create", enabled = name.isNotBlank(), description = "Create folder", action = create)
    }
}

@Composable
private fun EntryBones() {
    Row(Modifier.fillMaxWidth().height(54.dp).padding(horizontal = Gutter), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
        BoneShape(20.dp, 20.dp, shape = RoundedCornerShape(6.dp))
        Bone(.45f, size = 16)
    }
}

private val folderColors = mapOf(
    "red" to Color(0xffc64345), "orange" to Color(0xffb85d20), "yellow" to Color(0xffa57a15),
    "green" to Color(0xff36865c), "blue" to Color(0xff3976bf), "purple" to Color(0xff9058b3)
)
