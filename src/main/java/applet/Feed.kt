package applet

import android.text.format.DateFormat
import androidx.compose.animation.*
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.*
import java.util.Date
import kotlin.math.abs
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject

// The six main lists, and the one list every other page of rows uses.

private val main = feeds.take(6)
internal val Reader.onMainList get() = !pushed && !reading && main.any { it.path == path }

/** Six lists side by side. The line under the tabs follows the finger, and each list keeps its place. */
@Composable
internal fun Feed(reader: Reader, modifier: Modifier) {
    val current = main.indexOfFirst { it.path == reader.path }.coerceAtLeast(0)
    val pager = rememberPagerState(current) { main.size }
    val latest by rememberUpdatedState(current)
    LaunchedEffect(current) { if (pager.currentPage != current) pager.animateScrollToPage(current, animationSpec = Motion.page()) }
    LaunchedEffect(pager) {
        snapshotFlow { pager.settledPage }.drop(1).collect { if (it != latest && reader.onMainList) reader.choose(main[it].path) }
    }
    Bar("Hacker News", big = true, divided = false) {
        IconAction("Post", "Submit a story") { if (reader.signedOut) reader.needs = "submit" else reader.open("@post") }
        IconAction("Menu", "More lists") { reader.open("@lists") }
    }
    Tabs(main.map { it.label }, current, fit = androidx.compose.ui.platform.LocalDensity.current.fontScale <= 1.15f,
        place = { pager.currentPage + pager.currentPageOffsetFraction }) {
        if (it == current) reader.tab(reader.path) else reader.choose(main[it].path)
    }
    Status(reader)
    HorizontalPager(pager, modifier, beyondViewportPageCount = 1, key = { main[it].path }) { index ->
        val path = main[index].path
        val near by remember(index) { derivedStateOf { abs(pager.currentPage + pager.currentPageOffsetFraction - index) < 1f } }
        val ready = prepared(reader, pager, index, near) || near
        if (path == reader.path && reader.siteNotice != null) Interruption(reader)
        else if (ready) Beside({ path != reader.path }, { pager.isScrollInProgress }) { Listing(reader, 0.dp, path, near) { pager.isScrollInProgress } }
        else Spacer(Modifier.fillMaxSize())
    }
}

/**
 * Laying out a whole list takes longer than a frame, so the lists on both sides are laid out one after the other while
 * nothing moves, sideways or up and down. One that was never read has nothing to lay out. Once there, a list stays
 * while it is beside, also after a swipe that turned back.
 */
@Composable
private fun prepared(reader: Reader, pager: PagerState, index: Int, near: Boolean): Boolean {
    var done by remember { mutableStateOf(near) }
    LaunchedEffect(near) {
        if (near) done = true
        val rests = snapshotFlow { !pager.isScrollInProgress && !reader.scroll.isScrollInProgress && reader.rows != null && reader.keeps(main[index].path) }
        while (!done) {
            rests.first { it }
            // It has to stay so for a moment.
            done = withTimeoutOrNull(if (index < pager.currentPage) 300 else 600) { rests.first { !it } } == null
        }
    }
    return done
}

/** The rows a list showed last, for whom, and what was proven about them then. */
private class Drawn(var rows: List<JSONObject>? = null, var owner: String = "", var proof: Any? = null)

/**
 * A list that a swipe brings into view only shows what is there. Until it is the one in front it takes no taps and has
 * nothing for the keyboard or a screen reader. A drag still turns the page.
 */
@Composable
private fun Beside(beside: () -> Boolean, moving: () -> Boolean, content: @Composable () -> Unit) {
    val asked by rememberUpdatedState(beside)
    val inert = remember { { asked() } }
    Box(Modifier.still(moving, inert).then(if (beside()) Modifier.clearAndSetSemantics { } else Modifier)) {
        CompositionLocalProvider(LocalInert provides inert, content = content)
    }
}

/** The line some lists start with. */
@Composable
private fun ListTop(path: String, reader: Reader) {
    when (path) {
        "/show" -> Strip("Info", "Rules for Show HN") { reader.site("/showhn.html") }
        "/jobs" -> Strip("Job", "Open the monthly “Who is hiring?” thread") { reader.openHiring() }
        else -> Spacer(Modifier.height(0.dp))
    }
}

@Composable
private fun Strip(symbol: String, text: String, open: () -> Unit) = Column(Modifier.background(surface)) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button, onClick = open).padding(horizontal = Gutter),
        Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        Symbol(symbol, accent, 17)
        Label(text, 14.5f, Modifier.weight(1f).padding(vertical = 8.dp), accent, FontWeight.Medium)
    }
    Divider()
}

/** Fades loaded content in where its placeholders were. Content that was there from the start does not fade. */
@Composable
private fun arrival(waiting: Boolean): Animatable<Float, *> {
    val shown = remember { Animatable(1f) }
    val before = remember { booleanArrayOf(waiting) }
    LaunchedEffect(waiting) {
        if (before[0] && !waiting) { shown.snapTo(0f); shown.animateTo(1f, Motion.quick()) }
        before[0] = waiting
    }
    return shown
}

/**
 * One list of rows. A main list beside the one in front shows what it showed last. Going from one to the other keeps
 * what is drawn, because that happens while both are moving.
 */
@Composable
internal fun Listing(reader: Reader, end: Dp, path: String = reader.path, near: Boolean = true, moving: () -> Boolean = { false }) = Column(Modifier.fillMaxSize()) {
    key(path, reader.search) {
        val front = path == reader.path
        val scroll = if (front) reader.scroll else reader.placeIn(path)
        val drawn = remember { Drawn() }
        // New copies of the same rows would all be drawn again in the middle of a swipe. They wait until it ends, unless
        // the account or its proof changes, whatever the finger does. A list that comes into view is asked again whether
        // it is still recent enough, because time alone draws nothing again.
        val rows by remember(reader, near) { derivedStateOf {
            val ahead = path == reader.path
            if (moving() && drawn.rows != null && drawn.owner == reader.listsOf() && drawn.proof == reader.standing)
                drawn.rows.takeIf { ahead || reader.keeps(path) }
            else if (ahead) reader.rows?.let(reader::displayedRows) else reader.peek(path)
        } }
        SideEffect { drawn.rows = rows; drawn.owner = reader.listsOf(); drawn.proof = reader.standing }
        val waiting = rows == null
        // A list follows the row at its top by key. At the very top, new stories should show instead.
        val first = rows?.firstOrNull()?.text("id")
        val leading = remember { arrayOf(first) }
        SideEffect {
            if (first != leading[0] && scroll.firstVisibleItemIndex == 0 && scroll.firstVisibleItemScrollOffset == 0) scroll.requestScrollToItem(0)
            leading[0] = first
        }
        val stale = front && waiting && reader.previousResults.isNotEmpty()
        val arrived = arrival(waiting && !stale)
        val room = roomFor(waiting && !stale, rows?.size ?: 0, scroll)
        val grows = front && !reader.searching && reader.route !in listOf("/item", "/hidden", "/upvoted")
        if (front && path == "/leaders") rows?.let { TopPoints(reader, it) }
        if (grows) LaunchedEffect(scroll) {
            // The next page is asked for while a few rows are still below the screen.
            snapshotFlow {
                val seen = scroll.layoutInfo
                scroll.firstVisibleItemIndex > 0 && reader.more.isNotEmpty() && !reader.extending &&
                    (seen.visibleItemsInfo.lastOrNull()?.index ?: 0) >= seen.totalItemsCount - 6
            }.collect { if (it) reader.extend() }
        }
        // Rows that are still fading in are not there to be tapped.
        val faint = remember(arrived) { { arrived.value < .5f } }
        Box(Modifier.weight(1f).fillMaxWidth().background(page)) {
            Pull(front && reader.refreshing, Modifier.fillMaxSize(), { reader.refresh() }) {
                LazyColumn(Modifier.fillMaxSize().still(inert = faint), if (waiting) rememberLazyListState() else scroll,
                    PaddingValues(bottom = end + if (front && reader.route == "/item") 72.dp else 0.dp), userScrollEnabled = front) {
                    if (!front || reader.onMainList) item(key = "top") {
                        Column {
                            ListTop(path, reader)
                            Notice(reader.signedOut, if (reader.lapsed) "Hacker News signed you out." else "Reading without an account.",
                                if (reader.lapsed) "Lock" else "Me") {
                                Action("Sign in", tone = Tone.PLAIN) { reader.signIn() }
                            }
                        }
                    }
                    if (!front) {
                        val list = rows
                        // Out of sight there is nothing to animate.
                        if (list == null) { if (near) item(key = "loading") { Loading { repeat(9) { StoryBones(it) } } } }
                        else items(list.take(room), key = { it.getString("id") }, contentType = { it.has("parts") }) { Placed(it, reader, arrived) }
                        return@LazyColumn
                    }
                    if (reader.searching && reader.typing) item(key = "suggestions") { Suggestions(reader) }
                    if (reader.searching && reader.results != null && !rows.isNullOrEmpty()) item(key = "total") { ResultLine(reader) }
                    if (reader.detail == null) reader.openingStory?.let { item(key = "opening") { Head(it, null, reader) } }
                    if (!reader.threadFilter.open && !reader.onBoard) reader.detail?.let { item(key = "detail") { Detail(it, reader) } }
                    if (reader.failure.isNotEmpty()) item(key = "failure") {
                        Centred(rows == null && reader.detail == null) { if (reader.searching) SearchFailure(reader) else Failure(reader) }
                    }
                    val list = rows
                    if (list == null) {
                        if (stale) items(reader.previousResults) { Past { Record(it, reader) } }
                        else if (reader.failure.isEmpty() && !(reader.searching && reader.search.idle)) item(key = "loading") { Waiting(reader) }
                    } else if (list.isEmpty()) item(key = "empty") {
                        // Under a story's head it takes what the head leaves, on its own page the whole of it.
                        Middle(if (reader.detail == null || reader.threadStory == null || reader.onBoard) .72f else .46f) { Nothing(reader) }
                    }
                    else items(list.take(room), key = { it.getString("id") }, contentType = { it.has("parts") }) { Placed(it, reader, arrived) }
                    if (list != null && room < list.size) return@LazyColumn
                    if (reader.searching && list != null) item(key = "pages") { if (list.isNotEmpty()) MoreResults(reader) }
                    if (reader.route == "/item") item(key = "rest") { ThreadFooter(reader) }
                    if (reader.more.isNotEmpty() && !grows) item(key = "more") {
                        Action(if (reader.route == "/item") "Next page of comments" else "Next page",
                            Modifier.fillMaxWidth().padding(Gutter)) { reader.open(reader.more) }
                    }
                    if (grows && !list.isNullOrEmpty()) item(key = "end") { ListEnd(reader) }
                }
            }
            if (front) NextComment(reader, Modifier.align(Alignment.BottomEnd).padding(end = 14.dp, bottom = end + 18.dp))
        }
    }
}

/**
 * How many rows of a list that just arrived are laid out by now. A screen full of new rows takes far longer than one
 * frame, and until it is done nothing else on the screen moves. So a few come with each frame, from the top, while they
 * fade in. A list that opens further down needs all of them to find its place.
 */
@Composable
private fun roomFor(waiting: Boolean, size: Int, scroll: LazyListState): Int {
    var room by remember { mutableIntStateOf(if (waiting && scroll.firstVisibleItemIndex == 0) FIRST_ROWS else Int.MAX_VALUE) }
    LaunchedEffect(waiting) {
        if (waiting) return@LaunchedEffect
        while (room < SCREEN_ROWS) { withFrameNanos { }; room += 2 }
        room = Int.MAX_VALUE
    }
    return minOf(room, size)
}
private const val FIRST_ROWS = 3
/** More rows than fit on a phone. */
private const val SCREEN_ROWS = 14

/** A message that has the page to itself sits in the middle of it. */
@Composable
private fun Centred(alone: Boolean, content: @Composable () -> Unit) {
    val window = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() }
    Box(Modifier.fillMaxWidth().heightIn(min = if (alone) window * .72f else 0.dp), Alignment.CenterStart) { content() }
}

/** Results of the search before this one. They show where the new ones will be, nothing more. */
@Composable
private fun Past(content: @Composable () -> Unit) =
    Box(Modifier.graphicsLayer { alpha = .45f }.clearAndSetSemantics { }.still { true }) { CompositionLocalProvider(LocalInert provides { true }, content = content) }

/** The next page on its way, or the end of the list. */
@Composable
private fun ListEnd(reader: Reader) {
    if (reader.more.isNotEmpty() || reader.extending) {
        if (reader.failure.isEmpty()) Loading { StoryBones(0); StoryBones(1) }
        return
    }
    val index = main.indexOfFirst { it.path == reader.path }
    if (index < 0 || reader.previewAge != null || reader.refreshing || reader.listPage == 1) return
    Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 26.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Label("That’s page ${reader.listPage}, and the end of ${main[index].label}.", 15f, weight = FontWeight.Medium, align = TextAlign.Center)
        val next = main[if (index == 0) 2 else 0]
        Action("Go to ${next.label}", Modifier.padding(top = 12.dp).fillMaxWidth()) { reader.choose(next.path) }
    }
}

@Composable
private fun NextComment(reader: Reader, modifier: Modifier) {
    val scroll = reader.scroll
    val useful by remember(scroll) {
        derivedStateOf {
            reader.route == "/item" && !reader.onBoard && scroll.firstVisibleItemIndex > 0 &&
                reader.rows.orEmpty().count { it.optInt("depth") == 0 } > 1
        }
    }
    AnimatedVisibility(useful, modifier, enter = fadeIn(Motion.quick()) + scaleIn(Motion.quick(), .8f),
        exit = fadeOut(Motion.quickOut()) + scaleOut(Motion.quickOut(), .8f)) {
        Leaving(useful) {
            Box(Modifier.size(48.dp).clip(Corner).background(accent).clickable(role = Role.Button) { reader.nextRoot() }
                .semantics { contentDescription = "Next top comment" }, contentAlignment = Alignment.Center) {
                Symbol("Down", onAccent, 24)
            }
        }
    }
}

@Composable
private fun LazyItemScope.Placed(row: JSONObject, reader: Reader, arrived: Animatable<Float, *>) =
    Box(Modifier.animateItem(Motion.quick(), Motion.page(), Motion.quickOut()).graphicsLayer { alpha = arrived.value }) { Record(row, reader) }

@Composable
private fun Record(row: JSONObject, reader: Reader) {
    when {
        reader.onBoard -> JobRow(row, reader)
        row.has("karma") -> Leader(row, reader)
        row.has("colour") -> Colour(row)
        row.has("parts") -> Comment(row, reader)
        reader.route == "/hidden" -> HiddenStory(row, reader)
        else -> Story(row, reader)
    }
}

// ---- Nothing to list ------------------------------------------------------

@Composable
internal fun Failure(reader: Reader) {
    if (!reader.rows.isNullOrEmpty()) {
        val time = DateFormat.getTimeFormat(LocalContext.current).format(Date(reader.readAt - (reader.previewAge ?: 0)))
        return Note(if (reader.route == "/item") "Couldn’t load more. This is the thread from $time."
            else "Hacker News can’t be reached. This is the list from $time.", symbol = "Offline") {
            Action("Retry", tone = Tone.PLAIN) { reader.refresh() }
        }
    }
    // The page answered in a shape this version does not know.
    if (reader.unreadable) Empty(Art.ORBIT, "Hacker News changed its pages",
        "This version can’t read them yet. An update usually follows within a day.", tone = 1) {
        Action("Check for update", tone = Tone.MAIN) { reader.browse(releases) }
        Action("Open original page") { reader.site() }
    } else Empty(Art.PEAK, "Hacker News didn’t answer", "It may be down for a moment. Check the connection too.") {
        Action("Try again", tone = Tone.MAIN, symbol = "Refresh") { reader.refresh() }
        Action("Open original page") { reader.site() }
    }
}

/** The site itself stopped the reading: a time limit the person set, too many requests, or a flagged item. */
@Composable
internal fun Interruption(reader: Reader) {
    val notice = reader.siteNotice ?: return
    val until = notice.optLong("until")
    Column(Modifier.fillMaxSize().background(page).verticalScroll(rememberScrollState())) {
        when (notice.text("kind")) {
            "break" -> {
                var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
                LaunchedEffect(until) { while (until > now) { delay(minOf(until - now, 30_000L) + 50); now = System.currentTimeMillis() } }
                Empty(Art.ARCH, "Get back to work", if (until > now) "You set a limit on your visits. Stories come back in ${span(until - now)}."
                    else "You set a limit on your visits. The break is over.", tone = 4) {
                    if (until <= now) Action("Back to the stories", tone = Tone.MAIN) { reader.refresh() }
                    if (reader.account.isNotEmpty()) Action("Change the limit on Hacker News") { reader.site("/user?id=" + reader.account, "Change it here, then save it") }
                }
            }
            "rate" -> {
                val wait = 30L shl (reader.slowed - 1).coerceIn(0, 3)
                val again = reader.slowed <= 4
                // Somebody else, or another page, starts a wait of its own.
                val where = reader.path
                LaunchedEffect(notice, reader.account, where) {
                    if (!again) return@LaunchedEffect
                    delay(wait * 1000)
                    if (reader.path == where && reader.siteNotice === notice) reader.refresh()
                }
                Empty(Art.STILL, "Too many requests", "Hacker News asked this phone to slow down. " +
                    if (again) "It tries again by itself in ${if (wait < 60) "$wait seconds" else plural((wait / 60).toInt(), "minute")}." else "Wait a while before you try again.", tone = 4) {
                    Action("Try now") { reader.refresh() }
                }
            }
            else -> Empty(Art.STILL, "This item was flagged", "Hacker News doesn’t show it here.") {
                Action("Open original page") { reader.site() }
                Action("Back") { if (!reader.back()) reader.tab(reader.home) }
            }
        }
    }
}

private fun span(millis: Long): String {
    val minutes = (millis / 60_000 + 1).toInt()
    return if (minutes < 60) "$minutes min" else "${minutes / 60} h ${minutes % 60} min"
}

@Composable
private fun Nothing(reader: Reader) {
    when {
        reader.onBoard -> NoJobs(reader)
        reader.route == "/item" -> NothingSaid(reader)
        reader.rows.orEmpty().isNotEmpty() -> Empty(Art.STILL, "Everything here is hidden", "Your muted people and sites cover this whole page.") {
            Action("Look at the mute list") { reader.open("@settings/muted") }
        }
        reader.searching -> NoResults(reader)
        reader.listOwner.isNotEmpty() -> NothingListed(reader)
        reader.detail == null -> Empty(Art.STILL, "Nothing here now", "This list fills up a few times a week.")
    }
}

// ---- Loading shapes -------------------------------------------------------

@Composable
private fun Waiting(reader: Reader) {
    val route = reader.route
    when {
        route == "/item" -> Loading {
            if (reader.detail == null) HeadBones(reader.openingStory == null)
            repeat(6) { CommentBones(intArrayOf(0, 1, 2, 0, 1, 0)[it]) }
        }
        reader.listsComments || reader.searching && reader.search.type == "comment" -> Loading { repeat(6) { CommentBones(0) } }
        route in listOf("/leaders", "/topcolors") -> Loading {
            repeat(9) {
                Row(Modifier.fillMaxWidth().padding(horizontal = Gutter, vertical = 12.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
                    BoneShape(40.dp, 40.dp)
                    Bone(.3f + it % 3 * .1f, size = 16)
                }
                Divider()
            }
        }
        route in barePages || route == "/lists" -> Loading {
            Column(Modifier.padding(Gutter)) {
                repeat(4) { block ->
                    Bone(.5f, size = 18)
                    Spacer(Modifier.height(8.dp))
                    repeat(4) { Bone(if (it == 3) .6f - block * .08f else 1f, size = 17) }
                    Spacer(Modifier.height(20.dp))
                }
            }
        }
        else -> Loading { repeat(9) { StoryBones(it) } }
    }
}

@Composable
internal fun CommentBones(depth: Int) {
    if (depth == 0) Divider()
    Column(Modifier.padding(start = Gutter + (depth * 13).dp, end = Gutter, top = 14.dp, bottom = 16.dp)) {
        Bone(.35f, size = 14)
        Spacer(Modifier.height(8.dp))
        Bone(1f, size = 16)
        Bone(.94f, size = 16)
        Bone(.6f, size = 16)
    }
}

@Composable
private fun HeadBones(title: Boolean) {
    Column(Modifier.padding(start = Gutter, end = Gutter, top = if (title) Gutter else 10.dp, bottom = Gutter)) {
        if (title) {
            Bone(1f, size = 21)
            Bone(.7f, size = 21)
            Bone(.45f, Modifier.padding(top = 10.dp), 14)
            Spacer(Modifier.height(14.dp))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { repeat(3) { BoneShape(86.dp, 44.dp) } }
    }
}
