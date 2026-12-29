package applet

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import kotlinx.coroutines.delay
import androidx.compose.ui.platform.LocalWindowInfo

// The frame every page sits in: insets, the four places at the foot, and what floats over a page.

@Composable
fun News(reader: Reader, settings: Appearance) = CompositionLocalProvider(LocalProof provides reader.searcher) {
    val density = LocalDensity.current
    val keyboard = WindowInsets.ime
    val bars = WindowInsets.navigationBars
    val typing by remember(density) { derivedStateOf { keyboard.getBottom(density) > bars.getBottom(density) } }
    // Saved keeps the places in reach inside its lists. Choosing several stories takes the whole page.
    val saved = reader.path.substringBefore('/') == "@saved" && reader.shelf.ticked == null
    val root = (!reader.pushed || saved) && !reader.reading
    val window = LocalWindowInfo.current
    val sides = WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)
    // What stands beside a title: the margin, the button for the link and the edge of the row.
    val rowRoom by remember(density, window) { derivedStateOf {
        window.containerSize.width - sides.getLeft(density, LayoutDirection.Ltr) - sides.getRight(density, LayoutDirection.Ltr) - with(density) { (Gutter + 48.dp).roundToPx() }
    } }
    CompositionLocalProvider(LocalRowRoom provides rowRoom) { Box(Modifier.fillMaxSize()) {
        // The list behind the first page is not there yet for a screen reader.
        Places(reader, settings, if (reader.welcoming) Modifier.clearAndSetSemantics {} else Modifier, root, typing)
        FirstOpen(reader)
    } }
    Overlays(reader)
    PageOptions(reader)
    Folds(reader)
    LaunchedEffect(reader.rows, reader.partsLoaded, reader.path) { reader.land() }
}

@Composable
private fun Places(reader: Reader, settings: Appearance, modifier: Modifier, root: Boolean, typing: Boolean) {
    Column(modifier.fillMaxSize()
        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Top)).imePadding()) {
        // Without the places at the foot, each page keeps its own end clear of the system's navigation bar.
        val end = if (root || typing) 0.dp else WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
        Box(Modifier.weight(1f)) {
            Column(Modifier.fillMaxSize()) { Screen(reader, settings, end) }
            Passing(reader.said, reader.said?.text.orEmpty(), { reader.said = null }, reader.said?.offer.orEmpty(),
                Modifier.align(Alignment.BottomCenter).padding(bottom = end + 14.dp)) { reader.said = null; it.act() }
        }
        if (root && !typing) Navigation(reader)
    }
}

@Composable
private fun ColumnScope.Screen(reader: Reader, settings: Appearance, end: Dp) {
    val body = Modifier.weight(1f).fillMaxWidth()
    if (reader.onMainList) return Feed(reader, body)
    if (reader.path.startsWith("@saved")) return SavedPages(reader, end)
    if (reader.siteNotice == null) {
        if (reader.path in listOf("/submit", "@post")) return SubmitPage(reader, end)
        if (reader.path.startsWith("@reply:")) return ReplyPage(reader, end)
    }
    if (reader.personal) return PersonalPages(reader, settings, end)
    if (reader.route == "/user" && reader.siteNotice == null) return PersonPage(reader, end)
    Top(reader)
    Status(reader)
    Box(body) {
        when {
            reader.siteNotice != null -> Interruption(reader)
            reader.searchHidden -> HiddenSearch(reader)
            reader.reading -> PostReader(reader, settings, end)
            reader.seekingHiring -> HiringSearch(reader)
            reader.path.startsWith("@earlier:") -> EarlierDiscussions(reader, end)
            reader.path == "@lists" -> MoreLists(reader, end)
            reader.path == "@search-settings" -> SearchSettings(reader, end)
            reader.path == "@search-help" -> BetterSearch(reader, end)
            reader.path == "@search-years" -> OtherYears(reader, end)
            reader.searching && reader.search.idle && !reader.typing -> SearchHome(reader, end)
            else -> Listing(reader, end)
        }
    }
}

/** The header of every page but the main lists. */
@Composable
private fun Top(reader: Reader) {
    if (reader.route == "/item" && !reader.reading) return ThreadBar(reader)
    if (reader.searching) return SearchTop(reader)
    val back: (() -> Unit)? = if (reader.pushed || reader.reading) ({ reader.back() }) else null
    val place = placeOf(reader.path)
    val listed = if (reader.listOwner.isNotEmpty() && !reader.reading) reader.listName() else null
    val title = if (reader.reading) "Reader view" else listed?.first ?: place?.heading ?: reader.screenTitle()
    val detail = when {
        reader.route == "/front" -> dayOf(reader.path).let(::longDay)
        reader.route == "/from" -> "Stories from this site"
        reader.path.startsWith("@earlier:") -> "Same link or same title"
        else -> if (reader.seekingHiring) "" else listed?.second ?: place?.sub.orEmpty()
    }
    Bar(title, detail = detail, back = back, big = back == null) {
        if (reader.route == "/from") IconAction("Search", "Search this site") { reader.findStories(reader.path.substringAfter("site=")) }
        val local = reader.path.startsWith("@")
        if (!reader.reading && !local && reader.path != "/submit") IconAction("More", "Page options") { reader.options = true }
    }
    if (reader.route == "/front") DayBar(reader)
    ListKinds(reader)
}

/** What is going on with the page or the account, directly under the header. */
@Composable
internal fun Status(reader: Reader) {
    Working(reader.refreshing || reader.previewAge != null && reader.failure.isEmpty(), rail = false)
    ActionStatus(reader)
    Notice(reader.accountUnavailable, "Couldn’t check your account.") {
        Action("Try again", tone = Tone.PLAIN) { reader.retryAccount() }
    }
    Notice(reader.notice.isNotEmpty(), reader.notice) {
        Action("Dismiss", tone = Tone.PLAIN) { reader.notice = "" }
        if (reader.offerReload) Action("Refresh", tone = Tone.PLAIN) { reader.refresh() }
    }
    val arrivals = reader.arrivals
    var last by remember { mutableIntStateOf(0) }
    if (arrivals != null) last = arrivals
    LaunchedEffect(arrivals) { if (arrivals != null) { delay(2600); reader.arrivals = null } }
    Reveal(arrivals != null) {
        Column(Modifier.fillMaxWidth().background(surface).semantics { liveRegion = LiveRegionMode.Polite }) {
            Row(Modifier.fillMaxWidth().heightIn(min = 40.dp).padding(horizontal = Gutter),
                Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), Alignment.CenterVertically) {
                Symbol("Check", accent, 16)
                Label("Updated just now" + if (last > 0) " · $last new on the page" else "", 13.5f, color = accent, weight = FontWeight.Medium)
            }
            Divider()
        }
    }
}

@Composable
private fun PageOptions(reader: Reader) = Sheet(if (reader.options) reader else null, { reader.options = false }) {
    SheetTitle(reader.screenTitle())
    Entry("Refresh", symbol = "Refresh") { reader.refresh() }
    Entry("Open the original page", symbol = "Website") { reader.options = false; reader.site() }
    Entry("Settings", symbol = "Settings") { reader.open("@settings") }
}

/** The four places. The line above them slides to the one you are in. */
@Composable
private fun Navigation(reader: Reader) {
    val places = listOf(Triple("Stories", "Stories", reader.home.takeIf { it.startsWith("/") } ?: "/"), Triple("Search", "Search", "@search"),
        Triple("Saved", "Saved", "@saved"), Triple("Me", "You", "@me"))
    val current = places.indexOfFirst { it.third == reader.path.substringBefore('/') && it.third.startsWith("@") }.let { if (it < 0) 0 else it }
    val glide = animateFloatAsState(current.toFloat(), Motion.quick(), label = "place")
    val mark = accent
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    Column(Modifier.fillMaxWidth().background(card)) {
        Divider()
        Row(Modifier.fillMaxWidth().navigationBarsPadding().drawBehind {
            val width = size.width / places.size
            val at = if (rtl) places.size - 1 - glide.value else glide.value
            drawRect(mark, Offset(width * at, 0f), Size(width, 2.dp.toPx()))
        }) {
            places.forEachIndexed { index, (symbol, title, target) ->
                val chosen = index == current
                val replies = if (index == 3) reader.newReplies else 0
                val tint by androidx.compose.animation.animateColorAsState(if (chosen) accent else muted, Motion.quick(), label = "place")
                val fill by animateFloatAsState(if (chosen) .14f else 0f, Motion.quick(), label = "place")
                Column(Modifier.weight(1f).heightIn(min = 56.dp)
                    .selectable(chosen, role = Role.Tab) { reader.tab(target) }
                    // The words below belong to the tab, so a screen reader meets one tab and nothing inside it.
                    .clearAndSetSemantics {
                        text = AnnotatedString(title)
                        role = Role.Tab
                        selected = chosen
                        onClick { reader.tab(target); true }
                        if (replies > 0) contentDescription = "$title, " + if (replies == 1) "1 new reply" else "$replies new replies"
                    }
                    .padding(top = 9.dp, bottom = 7.dp), Arrangement.spacedBy(3.dp), Alignment.CenterHorizontally) {
                    Box {
                        Symbol(symbol, tint.copy(alpha = fill), 23, filled = true)
                        Symbol(symbol, tint, 23)
                        if (replies > 0) Box(Modifier.align(Alignment.TopEnd).offset(10.dp, (-5).dp).defaultMinSize(16.dp, 16.dp)
                            .background(danger, Corner).padding(horizontal = 4.dp), Alignment.Center) {
                            Label(if (replies > 99) "99+" else "$replies", 10.5f, color = paper, weight = FontWeight.Bold, lines = 1)
                        }
                    }
                    Label(title, 11.5f, color = tint, weight = if (chosen) FontWeight.Bold else FontWeight.Medium, lines = 1)
                }
            }
        }
    }
}

@Composable
internal fun BrowserSettingsButton() {
    val activity = LocalContext.current as? android.app.Activity ?: return
    IconAction("Settings", "Moksha Settings") { computer.nirvana.moksha.runtime.MokshaSettings.show(activity) }
}

@Composable
fun Recovery(reason: String, retry: () -> Unit) {
    Column(Modifier.fillMaxSize().background(paper).safeDrawingPadding(), Arrangement.Center) {
        Empty(Art.PEAK, "The page stopped", "Couldn’t keep Hacker News open ($reason). Your saved stories and drafts are safe.") {
            Action("Reopen Hacker News", tone = Tone.MAIN, action = retry)
            BrowserSettingsButton()
        }
    }
}
