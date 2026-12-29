package applet

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import androidx.compose.ui.zIndex
import androidx.compose.animation.core.animate
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.json.JSONObject

// The Saved tab: everything, what has no category, the categories, and the order they come in.

/** Every page under Saved. The part after the slash says which list. */
@Composable
internal fun ColumnScope.SavedPages(reader: Reader, end: Dp) {
    val body = Modifier.weight(1f).fillMaxWidth()
    val place = reader.path.substringAfter('/', "")
    when (reader.path.substringBefore('/')) {
        "@saved" -> if (place.isEmpty()) SavedHome(reader, body) else SavedList(reader, place, body)
        "@saved-order" -> CategoryOrder(reader, body, end)
        "@saved-search" -> SavedSearch(reader, place.ifEmpty { "all" }, body, end)
        "@saved-settings" -> SavedSettings(reader, body, end)
        "@saved-import" -> BringOver(reader, body, end)
        "@saved-copy" -> SavedCopy(reader, place, body, end)
    }
}

/** The colour and folder that stand for a category. */
@Composable
internal fun Tile(folder: JSONObject, size: Int = 44) {
    val hue = hueOf(folder.text("color"))
    Box(Modifier.size(size.dp).clip(Corner).background(Color(hue.argb)), Alignment.Center) {
        Symbol("Folder", if (hue.name == "Gold") Color(0xff22100c) else Color(0xfffbf7ef), if (size > 40) 20 else 18)
    }
}

/** Reads the counts, and says so in the page when that fails. */
@Composable
internal fun loadedLibrary(reader: Reader): Pair<Boolean, () -> Unit> {
    var failed by remember { mutableStateOf(false) }
    var attempt by remember { mutableIntStateOf(0) }
    LaunchedEffect(attempt) {
        failed = false
        try { reader.library.load() } catch (stopped: kotlinx.coroutines.CancellationException) { throw stopped } catch (_: Exception) { failed = true }
    }
    return failed to { attempt++ }
}

@Composable
internal fun LibraryTrouble(retry: () -> Unit) = Empty(Art.PEAK, "Couldn’t open your saved stories", "They are still on this phone. Try again.") {
    Action("Try again", tone = Tone.MAIN, symbol = "Refresh", action = retry)
}

/** A file on its way in or out, on any Saved page. */
@Composable
internal fun FileWork(reader: Reader) = Notice(reader.savedFiles.working.isNotEmpty(), reader.savedFiles.working, "Device") {
    Action("Stop", tone = Tone.PLAIN) { reader.savedFiles.stop() }
}

@Composable
private fun SavedHome(reader: Reader, body: Modifier) {
    val library = reader.library
    val (failed, retry) = loadedLibrary(reader)
    val bare = library.known && library.count("all") == 0 && library.folders.isEmpty()
    Bar("Saved", back = { reader.back() }) {
        if (!bare) IconAction("Search", "Search saved") { reader.open("@saved-search") }
        IconAction("Settings", "Saved settings") { reader.open("@saved-settings") }
    }
    Status(reader)
    FileWork(reader)
    LazyColumn(body.background(page), reader.scroll, PaddingValues(bottom = 24.dp)) {
        when {
            failed && !library.known -> item { LibraryTrouble(retry) }
            !library.known -> item { HomeBones() }
            bare -> item {
                Middle { Empty(Art.STILL, "Nothing saved yet", "Tap the bookmark on any story. Or bring over what you already keep on Hacker News.") {
                    Action("Bring them over", tone = Tone.MAIN) { reader.open("@saved-import") }
                    Action("New category") { reader.shelf.show(ShelfSheet.Naming(null)) }
                } }
            }
            else -> {
                item("shelves") {
                    Row(Modifier.padding(start = Gutter, end = Gutter, top = 14.dp, bottom = 4.dp).height(IntrinsicSize.Min), Arrangement.spacedBy(10.dp)) {
                        Shelf("All", "Saved", library.count("all"), Modifier.weight(1f)) { reader.open("@saved/all") }
                        Shelf("No category", "Inbox", library.count("unfiled"), Modifier.weight(1f)) { reader.open("@saved/unfiled") }
                    }
                }
                item("categories") {
                    if (library.folders.size > 1) Heading("Categories", action = "Reorder") { reader.open("@saved-order") } else Heading("Categories")
                }
                items(library.folders, { it.text("id") }) { folder ->
                    val name = folder.text("name")
                    Box(Modifier.animateItem(Motion.quick(), Motion.page(), Motion.quickOut()).held("Options for $name") { reader.shelf.show(ShelfSheet.Category(folder)) }) {
                        Entry(name, stories(library.count(folder.text("id"))), lead = { Tile(folder) }, trail = {
                            IconAction("More", "Options for $name", muted) { reader.shelf.show(ShelfSheet.Category(folder)) }
                        }) { reader.open("@saved/" + folder.text("id")) }
                    }
                }
                item("new") { Entry("New category", symbol = "Add") { reader.shelf.show(ShelfSheet.Naming(null)) } }
                item("site") {
                    Group("From Hacker News") {
                        Entry("Favorites and upvoted", if (reader.siteLists?.progress?.stage == Bringing.Stage.RUNNING) "Bringing them over now" else "Bring in what you already keep on the site",
                            symbol = "Import", arrow = true) { reader.open("@saved-import") }
                    }
                }
            }
        }
    }
}

@Composable
private fun Shelf(title: String, symbol: String, count: Int, modifier: Modifier, open: () -> Unit) {
    Column(modifier.fillMaxHeight().clip(Corner).background(card).border(1.dp, edge, Corner).clickable(role = Role.Button, onClick = open)
        .clearAndSetSemantics { contentDescription = "$title, ${stories(count)}"; role = Role.Button; onClick { open(); true } }
        .padding(horizontal = 14.dp, vertical = 14.dp), Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Symbol(symbol, accent, 20)
            Spacer(Modifier.weight(1f))
            Rolling(count, grouped(count), 20f, ink, FontWeight.Bold)
        }
        Label(title, 14f, weight = FontWeight.Bold)
    }
}

@Composable
private fun HomeBones() = Loading {
    Row(Modifier.padding(start = Gutter, end = Gutter, top = 14.dp, bottom = 32.dp), Arrangement.spacedBy(10.dp)) {
        repeat(2) { BoneShape(0.dp, 82.dp, Modifier.weight(1f)) }
    }
    repeat(4) { index ->
        Row(Modifier.padding(horizontal = Gutter, vertical = 11.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
            BoneShape(44.dp, 44.dp)
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) { Bone(floatArrayOf(.5f, .62f, .4f, .56f)[index]); Bone(.24f, size = 12) }
        }
        Divider()
    }
}

/** Dragging puts the categories in order. The same is there for a screen reader as actions. */
@Composable
private fun CategoryOrder(reader: Reader, body: Modifier, end: Dp) {
    val library = reader.library
    var order by remember { mutableStateOf(library.folders.map { it.text("id") }) }
    /** The order when the one in hand was picked up. */
    var before by remember { mutableStateOf(order) }
    var held by remember { mutableStateOf<String?>(null) }
    /** How far the one in hand is from its place in the list. */
    var shift by remember { mutableFloatStateOf(0f) }
    /** The one just let go of, on its way into its place. */
    var landing by remember { mutableStateOf<String?>(null) }
    var fall by remember { mutableStateOf<Job?>(null) }
    LaunchedEffect(library.folders) {
        val known = library.folders.map { it.text("id") }
        order = order.filter { it in known } + (known - order.toSet())
        if (held != null && held !in known) held = null
    }
    Bar("Reorder categories", back = { reader.back() }, close = true) {
        Action("Done", Modifier.padding(end = 8.dp), Tone.MAIN, small = true, enabled = !reader.shelf.busy && held == null) {
            reader.shelf.act { library.arrange(order); reader.back() }
        }
    }
    val list = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val folders = library.folders.associateBy { it.text("id") }
    val near = with(LocalDensity.current) { 56.dp.toPx() }
    fun move(id: String, to: Int) {
        val from = order.indexOf(id)
        if (from >= 0 && to in order.indices && to != from) order = order.toMutableList().apply { add(to, removeAt(from)) }
    }
    /** Trades places with the row under the middle of the one in hand. */
    fun settle() {
        val rows = list.layoutInfo.visibleItemsInfo
        val mine = rows.find { it.key == held } ?: return
        // The list has not laid out the last trade yet.
        if (order.getOrNull(mine.index) != held) return
        val middle = mine.offset + shift + mine.size / 2
        val over = rows.find { it.key != held && it.index in order.indices && middle >= it.offset && middle < it.offset + it.size } ?: return
        val next = if (over.index > mine.index) over.offset + over.size - mine.size else over.offset
        // Hold the page still when the row at its top is one of the two.
        list.requestScrollToItem(list.firstVisibleItemIndex, list.firstVisibleItemScrollOffset)
        move(held!!, over.index)
        shift += mine.offset - next
    }
    /** The hand is off it from here on, so nothing scrolls or trades places while it falls into its place. */
    fun letGo(id: String) {
        if (held != id) return
        held = null
        landing = id
        fall = scope.launch {
            animate(shift, 0f, animationSpec = Motion.quick()) { now, _ -> shift = now }
            landing = null
        }
    }
    fun pickUp(id: String) {
        if (held != null) return
        fall?.cancel()
        landing = null
        before = order
        shift = 0f
        held = id
    }
    /** Nobody let go of it here, so it goes back to where it was. */
    fun putBack(id: String) {
        if (held != id) return
        order = before.filter { it in order } + (order - before.toSet())
        val rows = list.layoutInfo.visibleItemsInfo
        val now = rows.find { it.key == id }
        val then = rows.find { it.index == order.indexOf(id) }
        // The way back is measured from where it is on the screen.
        shift = if (now == null || then == null) 0f else shift + now.offset - then.offset
        letGo(id)
    }
    LaunchedEffect(held) {
        while (held != null) {
            withFrameNanos { }
            val mine = list.layoutInfo.visibleItemsInfo.find { it.key == held } ?: continue
            val top = mine.offset + shift
            val speed = when {
                top < near / 2 -> -near / 8
                top + mine.size > list.layoutInfo.viewportEndOffset - near / 2 -> near / 8
                else -> 0f
            }
            if (speed != 0f) {
                val moved = list.scrollBy(speed)
                if (moved != 0f && held != null) { shift += moved; settle() }
            }
        }
    }
    LazyColumn(body.background(page), list, PaddingValues(bottom = end + 24.dp)) {
        items(order, { it }) { id ->
            val folder = folders[id] ?: return@items
            val name = folder.text("name")
            val mine = held == id
            Box((if (mine || landing == id) Modifier.zIndex(1f).graphicsLayer { translationY = shift }.background(card)
                else Modifier.animateItem(Motion.quick(), Motion.quick(), Motion.quickOut())).semantics(mergeDescendants = true) {
                customActions = listOf(CustomAccessibilityAction("Move up") { move(id, order.indexOf(id) - 1); true },
                    CustomAccessibilityAction("Move down") { move(id, order.indexOf(id) + 1); true })
            }) {
                Entry(name, stories(library.count(id)), lead = {
                    // The grip reaches into the margin, so it is wide enough for a thumb without moving the name.
                    Box(Modifier.width(32.dp).wrapContentWidth(Alignment.End, true).size(48.dp).pointerInput(id) {
                        detectDragGestures(onDragStart = { pickUp(id) }, onDragEnd = { letGo(id) }, onDragCancel = { putBack(id) }) { change, by ->
                            change.consume()
                            if (held == id) { shift += by.y; settle() }
                        }
                    }.padding(start = 16.dp), Alignment.CenterStart) { Symbol("Drag", if (mine) accent else muted, 20) }
                    Tile(folder)
                }, trail = { IconAction("Delete", "Delete $name", danger) { reader.shelf.discard(folder) } })
            }
        }
    }
}
