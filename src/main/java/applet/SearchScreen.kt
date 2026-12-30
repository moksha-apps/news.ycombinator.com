package applet

import androidx.compose.animation.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.*
import java.time.*
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.delay
import org.json.JSONObject

/** Whose searches these are. Null while nobody is verified. */
internal val Reader.searcher get() = account.takeIf { it.isNotEmpty() }?.let { "user:$it" } ?: "guest".takeIf { signedOut }

/** Recent and saved searches of whoever is reading. Null until the site has said who that is. */
@Composable
internal fun searchesOf(reader: Reader): SearchHistory? {
    val context = LocalContext.current
    val owner = reader.searcher
    return remember(owner) { owner?.let { SearchHistory.of(context, it) } }
}

/**
 * Leaves the field and shows the results of [next]. With [browse] it was picked as it is, so it runs without words and
 * also when it asks for nothing but the usual.
 */
internal fun Reader.submit(next: Search, history: SearchHistory?, browse: Boolean = false) {
    val asked = next.copy(query = next.query.trim().take(200), page = 0, prefix = false)
    typing = false
    // An empty field without filters asks for nothing.
    if (!browse && asked.query.isEmpty() && asked.copy(row = "") == searchDefault.copy(prefix = false)) return searchFor(searchDefault)
    history?.takeIf { it.current(this) }?.submitted(asked)
    searchFor(asked)
}

internal val Search.link get() = "https://hn.algolia.com$path"

/**
 * The field and what surrounds it. On the start page it rests under the title. Touching it folds the title away,
 * so the same field moves up into the bar.
 */
@Composable
internal fun SearchTop(reader: Reader) {
    if (reader.searchHidden) return Bar("Search", back = if (reader.pushed) ({ reader.back() }) else null, big = !reader.pushed)
    val request = reader.search
    val history = searchesOf(reader)
    val home = request.idle && !reader.typing && !reader.pushed
    var words by reader::words
    var sheet by reader.desk::page
    val focus = LocalFocusManager.current
    val field = rememberCaret()
    val asked = remember { reader.focusSearch }
    LaunchedEffect(reader.focusSearch) { if (reader.focusSearch != asked) field.take { reader.searching } }
    // The field had the keyboard before the phone was turned, or before the account was checked again.
    LaunchedEffect(Unit) { if (reader.typing) field.take { reader.typing } }
    LaunchedEffect(request.query, reader.typing) {
        if (!reader.typing) { words = request.query; focus.clearFocus() }
    }
    LaunchedEffect(words, reader.typing) {
        if (!reader.typing || words.trim() == reader.search.query) return@LaunchedEffect
        delay(320)
        // The keyboard's Search key may have sent this very query during the pause.
        if (reader.typing && words.trim() != reader.search.query)
            reader.searchFor(reader.search.copy(query = words.trim(), page = 0, prefix = true))
    }
    Column(Modifier.fillMaxWidth()) {
        Reveal(home) {
            Bar("Search", big = true, divided = false) { IconAction("Settings", "Search settings") { reader.open("@search-settings") } }
        }
        Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            AnimatedVisibility(!home, enter = expandHorizontally(Motion.quick()) + fadeIn(Motion.quick()),
                exit = shrinkHorizontally(Motion.quick()) + fadeOut(Motion.quickOut())) {
                Leaving(!home) { Row { Spacer(Modifier.width(4.dp)); IconAction("Back") { reader.back() } } }
            }
            // There is nothing to do with a search before the first answer.
            val more = !home && !reader.typing && (reader.results != null || reader.failure.isNotEmpty())
            Input(words, "Stories, comments, people", Modifier.weight(1f)
                .padding(start = if (home) Gutter else 4.dp, end = if (more) 0.dp else Gutter)
                .caret(field).onFocusChanged { if (it.isFocused) reader.typing = true }, "Search",
                submit = { reader.submit(reader.search.copy(query = words), history) }, clear = { reader.clearSearch() }) { words = fitting(words, it, 200) }
            AnimatedVisibility(more, enter = expandHorizontally(Motion.quick()) + fadeIn(Motion.quick()),
                exit = shrinkHorizontally(Motion.quick()) + fadeOut(Motion.quickOut())) { Leaving(more) { IconAction("More", "This search") { sheet = "This search" } } }
        }
        if (!home) Divider()
        Reveal(!home && !reader.typing) {
            val usual = reader.searchDefault
            Chips(Modifier.padding(bottom = 4.dp)) {
                Chip(searchTypes.getValue(request.type), request.type != "story", true, Role.DropdownList) { sheet = "Search in" }
                Chip(searchOrders.getValue(request.sort), request.sort != "byPopularity", true, Role.DropdownList) { sheet = "Order" }
                Chip(request.dateLabel(), request.period != "all", true, Role.DropdownList) { sheet = "When" }
                Chip("More", request.limits().isNotEmpty(), role = Role.Button, symbol = "Tune", description = "More filters") { sheet = "More filters" }
                if (request.copy(query = "", prefix = true, page = 0) != usual)
                    Chip("Clear filters", role = Role.Button) { reader.submit(usual.copy(query = ArchiveFilters(request.query).keywords), null) }
            }
        }
    }
    val saved = history?.find(request)
    // Opening a saved search counts as having seen what it finds.
    LaunchedEffect(saved?.row, reader.results) {
        if (saved != null && reader.results != null && (saved.fresh > 0 || saved.seen == 0L))
            history.found(saved) { it.copy(seen = System.currentTimeMillis() / 1000, fresh = 0) }
    }
    Sheet(sheet.takeIf { it.isNotEmpty() }, { sheet = "" }, reader.desk.pages::tap) { name -> SearchSheet(reader, name, { sheet = it }, history) }
    Sheet(reader.desk.edit.takeIf { history != null }, { reader.desk.edit = null }, reader.desk.edits::tap) { SaveSearch(reader, it, history) }
}

@Composable
internal fun SearchSheet(reader: Reader, name: String, show: (String) -> Unit, history: SearchHistory?) {
    val context = LocalContext.current
    val request = reader.search
    fun choose(next: Search) { show(""); reader.submit(next, null, browse = true) }
    when (name) {
        "Search in" -> Choices(name, searchTypes, request.type) { choose(request.copy(type = it)) }
        "Order" -> OrderChoice(request.sort) { choose(request.copy(sort = it)) }
        "When" -> WhenChoice(request, { show("dates") }) { choose(request.copy(period = it, start = 0, end = 0)) }
        "dates" -> DateRange(request) { choose(request.between(it)) }
        "More filters" -> MoreFilters(reader.desk, request) { choose(it) }
        else -> {
            SheetTitle(name)
            val rows = history?.matching(request).orEmpty()
            if (history != null && rows.isEmpty()) Entry("Save this search", symbol = "Alerts") {
                show("")
                reader.desk.edit = SearchEdit(SavedSearch(request, history.freeName(request.title())), null)
            }
            // Two names can look for the same. Only the row these results were opened from goes without saying which.
            val meant = history?.find(request)
            for (row in rows) Entry(if (meant != null) "Stop saving this search" else "Stop saving “${row.name}”", symbol = "Saved") {
                show("")
                reader.drop(history!!, row)
            }
            Entry("Copy link to results", symbol = "Link") { show(""); context.copy(request.link); reader.say("Link copied") }
            Entry("Share", symbol = "Share") { show(""); share(context, request.link) }
            Entry("Open on hn.algolia.com", symbol = "Website") { show(""); reader.site() }
            Entry("Ways to search better", symbol = "Help") { show(""); reader.open("@search-help") }
            Entry("Search settings", symbol = "Settings") { show(""); reader.open("@search-settings") }
        }
    }
}

// ---- The start page -------------------------------------------------------

@Composable
internal fun SearchHome(reader: Reader, end: Dp) {
    val history = searchesOf(reader)
    // It closes when somebody else is here, or nobody is verified.
    val menus = remember(history) { Opened<SavedSearch?>(null) }
    var menu by menus
    fun change(act: SearchHistory.() -> Unit) { if (history != null && history.current(reader)) history.act() }
    val plain = reader.searchDefault
    fun top(next: Search) = reader.submit(next.copy(query = "", type = "story", sort = "byPopularity"), null, browse = true)
    if (history != null) NewMatches(reader, history)
    LazyColumn(Modifier.fillMaxSize().background(page), reader.scroll, PaddingValues(bottom = end + 16.dp)) {
        item("kinds") {
            Chips(Modifier.padding(top = 2.dp)) {
                for (kind in listOf("ask_hn", "show_hn", "launch_hn", "job", "poll"))
                    Chip(searchTypes.getValue(kind), role = Role.Button) { reader.submit(plain.copy(type = kind, query = ""), null, browse = true) }
            }
        }
        if (history?.failed == true) item("failed") { NotStored(history, reader) }
        if (history?.unread == true) item("unread") {
            Notice(true, "Some of your saved or recent searches can’t be read by this version. They are kept on this phone.", "Warning")
        }
        if (history != null && history.recent.isNotEmpty()) {
            item("recent") {
                Heading("Recent", action = "Clear") {
                    reader.asking = Question("Clear recent searches?", "Saved searches stay.", "Clear", harmful = true) { change { clear() } }
                }
            }
            items(history.recent.take(8), key = { "r" + it.archiveKey }) { recent ->
                Box(Modifier.animateItem(Motion.quick(), Motion.page(), Motion.quickOut())) {
                    Entry(recent.query, symbol = "Clock", trail = {
                        IconAction("Close", "Forget ${recent.query}", muted) { change { forget(recent) } }
                    }) { reader.submit(recent, history) }
                }
            }
        }
        if (history != null && history.saved.isNotEmpty()) {
            item("saved") { Heading("Saved searches") }
            items(history.saved, key = { "s" + it.row }) { entry ->
                Box(Modifier.animateItem(Motion.quick(), Motion.page(), Motion.quickOut())) {
                    Entry(entry.name, if (entry.fresh > 0) "${entry.fresh} new since ${sinceDay(entry.seen)}" else entry.search.brief(),
                        symbol = if (reader.looksFor(history, entry)) "Alerts" else "Saved", tint = if (entry.fresh > 0) accent else ink,
                        trail = { IconAction("More", "Options for ${entry.name}", muted) { menu = entry } }) { reader.submit(entry.opened, null, browse = true) }
                }
            }
        }
        item("back") {
            Group("Look back") {
                Entry("Top stories, past 24 hours", symbol = "Active") { top(plain.copy(period = "last24h")) }
                Entry("Top stories, past week", symbol = "Calendar") { top(plain.copy(period = "pastWeek")) }
                Entry("This week in another year", symbol = "Calendar") { reader.open("@search-years") }
                Entry("Ways to search better", symbol = "Help") { reader.open("@search-help") }
            }
        }
    }
    Sheet(menu, { menu = null }, menus::tap) { entry ->
        val telling = history != null && reader.looksFor(history, entry)
        SheetTitle(entry.name)
        Entry("Rename or change", symbol = "Edit") { menu = null; reader.desk.edit = SearchEdit(entry, entry) }
        val all = !telling && reader.turnsOnAll()
        Entry(if (telling) "Stop telling me" else "Tell me about new results", if (all) TURNS_ON_ALL else "", symbol = if (telling) "Quiet" else "Alerts") {
            menu = null
            change {
                reader.lookFor(this, entry, !telling)
                if (all && reader.looksFor(this, entry)) reader.say("Alerts for saved searches are on. Only this search uses them.")
            }
        }
        Entry("Delete", symbol = "Delete", tint = danger) {
            menu = null
            change { reader.drop(this, entry) }
        }
    }
}

/** Deletes one saved search. Undo puts it back as it was, with its own choice about new results. */
private fun Reader.drop(history: SearchHistory, entry: SavedSearch) {
    if (!history.current(this)) return
    val place = history.saved.indexOfFirst(entry::same)
    val now = history.saved.getOrNull(place) ?: return
    val stored = history.remove(now)
    say(if (stored) "Search deleted" else NOT_STORED, "Undo") {
        if (history.current(this) && !history.putBack(now, place)) say(NOT_STORED)
    }
}

private const val TURNS_ON_ALL = "This also turns on the Saved searches switch in Settings. Your other searches stay quiet."

private const val NOT_STORED = "This phone couldn’t save that. It is lost if you close the applet now."

@Composable
private fun NotStored(history: SearchHistory, reader: Reader) =
    Notice(history.failed, "This phone couldn’t save your searches. The last changes are lost if you close the applet now.", "Warning") {
        Action("Try again", tone = Tone.PLAIN, small = true) { if (history.current(reader)) history.retry() }
    }

/** "Stories, newest first, past week" under a saved search with nothing new. */
private fun Search.brief() = listOf(searchTypes.getValue(type), searchOrders.getValue(sort).lowercase(),
    if (period == "all") "" else dateLabel().replaceFirstChar { it.lowercase() }).filter { it.isNotEmpty() }.joinToString(", ")

internal fun sinceDay(seconds: Long): String {
    val day = Instant.ofEpochSecond(seconds).atZone(ZoneId.systemDefault()).toLocalDate()
    return when (day) {
        LocalDate.now() -> "earlier today"
        LocalDate.now().minusDays(1) -> "yesterday"
        else -> day.format(DateTimeFormatter.ofPattern(if (day > LocalDate.now().minusDays(7)) "EEEE" else "d MMMM", Locale.UK))
    }
}

/** Looks for new matches of the searches that asked for it, while the start page is open. One look every half hour is plenty. */
@Composable
private fun NewMatches(reader: Reader, history: SearchHistory) = LaunchedEffect(history) {
    delay(1500)
    for (entry in history.saved.filter { it.seen > 0 }) {
        val place = history.owner to entry.row
        val looked = looks[place] ?: 0
        if (System.currentTimeMillis() - looked < 1_800_000 || !reader.mayLook(history, entry)) continue
        val hits = reader.archivePage(entry.search.copy(sort = "byDate"), entry.seen.toString()) { reader.mayLook(history, entry) }
        if (hits == null) { if (reader.mayLook(history, entry)) return@LaunchedEffect else continue }
        looks[place] = System.currentTimeMillis()
        history.found(entry) { now -> now.copy(fresh = hits.count { it.optLong("publishedAt") > now.seen }) }
        delay(600)
    }
}
/** When each owner’s searches were last looked up here. */
private val looks = mutableMapOf<Pair<String, String>, Long>()

// ---- While typing ---------------------------------------------------------

/** What the words so far could mean, above the results that already follow them. */
@Composable
internal fun Suggestions(reader: Reader) {
    val history = searchesOf(reader)
    val words = reader.search.query
    val known = (history?.recent.orEmpty().map { it to "Clock" } + history?.saved.orEmpty().map { it.search to "Saved" })
        .filter { (search) -> search.query.isNotBlank() && search.query != words && search.query.contains(words, true) }
        .distinctBy { it.first.query }.take(if (words.isEmpty()) 8 else 3)
    Column(Modifier.fillMaxWidth()) {
        if (words.isNotEmpty() || known.isNotEmpty()) Heading(if (words.isEmpty()) "Recent" else "Searches")
        if (words.isNotEmpty()) Entry(words, symbol = "Search") { reader.submit(reader.search, history) }
        for ((search, symbol) in known) Entry(search.query, symbol = symbol) { reader.submit(search, history) }
        if (words.isNotEmpty() && ' ' !in words && ':' !in words && '>' !in words) {
            Heading("People and sites")
            if (validUser(words)) Entry("Posts by “$words”", symbol = "Me") {
                reader.submit(reader.search.copy(query = "by:$words", type = "all"), history)
            }
            if (words.matches(Regex("[A-Za-z0-9.-]+"))) Entry("Posts from sites named “$words”", symbol = "Globe") {
                reader.submit(reader.search.copy(query = "site:${words.lowercase()}", type = "story"), history)
            }
        }
    }
}

// ---- Results --------------------------------------------------------------

@Composable
internal fun ResultLine(reader: Reader) {
    val found = reader.results ?: return
    val request = reader.search
    val site = found.text("site")
    val total = found.optInt("hits")
    val limits = request.limits().filterNot { site.isNotEmpty() && it.startsWith("from ") }
    val text = when {
        // The search site cannot count one site's posts, so only what is on the page is counted.
        site.isNotEmpty() -> "${reader.rows.orEmpty().size} from $site so far"
        request.query.isBlank() -> "Everything, " + searchOrders.getValue(request.sort).replaceFirstChar { it.lowercase() }
        request.type == "comment" -> plural(total, "comment")
        else -> plural(total, "result")
    }
    FlowRow(Modifier.fillMaxWidth().padding(horizontal = Gutter, vertical = 11.dp), Arrangement.SpaceBetween, Arrangement.spacedBy(4.dp),
        itemVerticalAlignment = Alignment.CenterVertically) {
        Label((listOf(text) + limits).joinToString(" · "), 13.5f, Modifier.padding(end = 10.dp).semantics { liveRegion = LiveRegionMode.Polite }, muted, weight = FontWeight.Medium)
        Eyebrow("Powered by Algolia")
    }
}

@Composable
internal fun MoreResults(reader: Reader) {
    val total = reader.results?.optInt("hits") ?: 0
    Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 22.dp), Arrangement.spacedBy(14.dp), Alignment.CenterHorizontally) {
        if (reader.moreResults) Action(if (reader.extending) "Loading…" else "Show ${reader.search.size} more", Modifier.fillMaxWidth(),
            enabled = !reader.extending) { reader.showMoreResults() }
        if (total > 1000) Label("Search stops at 1,000 results. Narrow the dates to go deeper.", 13.5f, color = muted, align = TextAlign.Center)
        else if (!reader.moreResults && total > 8) Label("That’s everything it found.", 13.5f, color = muted, align = TextAlign.Center)
    }
}

@Composable
internal fun NoResults(reader: Reader) {
    val request = reader.search
    val history = searchesOf(reader)
    val kind = when (request.type) { "comment" -> "comments"; "all" -> "posts"; "job" -> "jobs"; "poll" -> "polls"; else -> "stories" }
    val narrowed = request.period != "all" || request.limits().isNotEmpty()
    Empty(Art.STILL, "No $kind match", if (narrowed) "Check the spelling, try fewer words, or widen the filters."
        else "Check the spelling, try fewer words, or look in " + if (request.type == "comment") "stories." else "comments.") {
        if (request.type == "comment") Action("Search stories", tone = Tone.MAIN) { reader.submit(request.copy(type = "story"), history) }
        else Action("Search comments", tone = Tone.MAIN) { reader.submit(request.copy(type = "comment"), history) }
        if (!request.typo) Action("Turn on typo help") { reader.submit(request.copy(typo = true), history) }
    }
}

/** The search site is separate from Hacker News, so one can be down while the other works. What is saved here still counts. */
@Composable
internal fun SearchFailure(reader: Reader) {
    if (!reader.rows.isNullOrEmpty()) return Note("Couldn’t refresh these results.", symbol = "Offline") {
        Action("Retry", tone = Tone.PLAIN) { reader.refresh() }
    }
    val words = ArchiveFilters(reader.search.query).keywords.lowercase()
    var saved by remember(words) { mutableStateOf<List<JSONObject>>(emptyList()) }
    LaunchedEffect(words) {
        if (words.length < 2) return@LaunchedEffect
        val found = mutableListOf<JSONObject>()
        try {
            reader.library.forEachPage { entries ->
                entries.map { it.story() }.filterTo(found) { words in it.text("title").lowercase() || words in it.text("domain").lowercase() }
            }
        } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
        // The library has its own page for its own trouble. Here it only had something to add.
        catch (_: Exception) { return@LaunchedEffect }
        saved = found
    }
    Column {
        if (saved.isNotEmpty()) {
            Note("No answer from search. Showing what’s saved on this phone.", symbol = "Offline") {
                Action("Try again", tone = Tone.PLAIN) { reader.refresh() }
            }
            for (story in saved.take(30)) Story(story, reader)
            Label(if (saved.size == 1) "1 of your saved stories matches." else "${saved.size} of your saved stories match.", 13.5f,
                Modifier.fillMaxWidth().padding(24.dp), muted, align = TextAlign.Center)
        } else Empty(Art.PEAK, "Search didn’t answer", "Hacker News itself is fine. Search runs on another service.", tone = 2) {
            Action("Try again", tone = Tone.MAIN, symbol = "Refresh") { reader.refresh() }
        }
    }
}

// ---- Sheets ---------------------------------------------------------------

@Composable
internal fun Choices(title: String, options: Map<String, String>, current: String, choose: (String) -> Unit) {
    SheetTitle(title)
    Column(Modifier.choices()) { for ((id, label) in options) Entry(label, chosen = id == current) { choose(id) } }
}

private fun Modifier.choices() = semantics { selectableGroup() }

@Composable
internal fun OrderChoice(current: String, choose: (String) -> Unit) {
    SheetTitle("Order")
    Entry("Popular first", "Points, comments and how well it matches", chosen = current == "byPopularity") { choose("byPopularity") }
    Entry("Newest first", chosen = current == "byDate") { choose("byDate") }
}

@Composable
internal fun WhenChoice(request: Search, range: (() -> Unit)?, choose: (String) -> Unit) {
    SheetTitle("When")
    for ((id, label) in searchDates) if (id != "custom") Entry(label, chosen = id == request.period) { choose(id) }
    if (range != null) Entry("Choose dates", request.days()?.short().orEmpty(), symbol = "Calendar", arrow = true, action = range)
}

@Composable
private fun DateRange(request: Search, apply: (ClosedRange<LocalDate>) -> Unit) {
    val today = LocalDate.now()
    var range by remember { mutableStateOf(request.days() ?: (today.minusDays(6)..today)) }
    // The next tap ends the range that the last one began.
    var open by remember { mutableStateOf(false) }
    var month by remember { mutableStateOf(YearMonth.from(range.start)) }
    val long = DateTimeFormatter.ofPattern(if (range.start.year == today.year && range.endInclusive.year == today.year) "d MMMM" else "d MMMM yyyy", Locale.UK)
    val sameMonth = YearMonth.from(range.start) == YearMonth.from(range.endInclusive)
    SheetTitle(when {
        open -> "From ${range.start.format(long)}"
        range.start == range.endInclusive -> range.start.format(long)
        else -> "From ${if (sameMonth) "${range.start.dayOfMonth}" else range.start.format(long)} to ${range.endInclusive.format(long)}"
    }, if (open) "Now the last day" else "")
    Month(month, range, { month = it }) { day ->
        range = if (open && day >= range.start) range.start..day else day..day
        open = !open || day < range.start
    }
    Action("Show these dates", Modifier.padding(horizontal = Gutter).fillMaxWidth(), Tone.MAIN) { apply(range) }
}

private val digits = KeyboardOptions(keyboardType = KeyboardType.Number)

@Composable
private fun MoreFilters(desk: Desk, request: Search, apply: (Search) -> Unit) {
    val fields = remember(request.query) { desk.filtersOf(request.query) }
    SheetTitle("More filters")
    Column(Modifier.fillMaxWidth().padding(start = Gutter, end = Gutter, top = 14.dp), Arrangement.spacedBy(14.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Field("Points, at least", Modifier.weight(1f)) { Input(fields.points, "Any", Modifier.fillMaxWidth(), keyboard = digits) { fields.points = it.filter(Char::isDigit).take(9) } }
            Field("Comments, at least", Modifier.weight(1f)) { Input(fields.comments, "Any", Modifier.fillMaxWidth(), keyboard = digits) { fields.comments = it.filter(Char::isDigit).take(9) } }
        }
        val name = fields.name.trim()
        Field("By this person", error = if (name.isEmpty() || validUser(name)) "" else "That isn’t a Hacker News username.") {
            Input(fields.name, "Username", Modifier.fillMaxWidth(), keyboard = exact) { fields.name = fitting(fields.name, it, 64) }
        }
        Field("From this site") { Input(fields.site, "example.com", Modifier.fillMaxWidth(), keyboard = exact) { fields.site = fitting(fields.site, it, 200) } }
        Field("Inside this story") { Input(fields.story, "Story number or link", Modifier.fillMaxWidth(), keyboard = exact) { fields.story = fitting(fields.story, it, 128) } }
        val query = fields.build()
        Reveal(query == null) { Wrong("Check the site and the story, and keep it short.") }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Action("Clear", Modifier.weight(1f)) { apply(request.copy(query = fields.keywords)) }
            Action("Show results", Modifier.weight(1f), Tone.MAIN, enabled = query != null) {
                if (query != null) apply(request.copy(query = query, type = if (fields.story.isBlank()) request.type else "comment"))
            }
        }
    }
}

private val exact = KeyboardOptions(capitalization = KeyboardCapitalization.None,
    autoCorrectEnabled = false, keyboardType = KeyboardType.Uri)

@Composable
private fun SaveSearch(reader: Reader, edit: SearchEdit, history: SearchHistory?) {
    val was = edit.was
    val next = edit.entry.search.copy(query = edit.query.trim())
    val changed = was != null && next.archiveKey != was.search.archiveKey
    val taken = if (changed) history?.matching(next)?.firstOrNull { it.row != was?.row }?.name else null
    val clash = history?.clash(edit.entry.copy(search = next, name = edit.name.trim()), was)
    // The choice stays the stored one until it is changed here, also while the switch for all of them is off.
    val shown = was != null && history != null && reader.looksFor(history, was)
    val telling = edit.tell ?: shown
    SheetTitle(if (was == null) "Save this search" else "Change this search")
    Column(Modifier.padding(start = Gutter, end = Gutter, top = 14.dp, bottom = 6.dp), Arrangement.spacedBy(14.dp)) {
        Field("Name", error = if (clash == null) "" else "Another saved search is called “${clash.name}”.") { Input(edit.name, "Name", Modifier.fillMaxWidth()) { edit.name = fitting(edit.name, it, 80) } }
        if (was != null) Field("Looks for", error = if (taken == null) "" else "“$taken” already looks for this.") {
            Input(edit.query, "Words", Modifier.fillMaxWidth(), keyboard = exact) { edit.query = fitting(edit.query, it, 200) }
        }
    }
    Entry("Tell me about new results", if (reader.turnsOnAll()) TURNS_ON_ALL else "Checked while the applet is open", on = telling) { edit.tell = (!telling).takeIf { it != shown } }
    Action("Save", Modifier.padding(start = Gutter, end = Gutter, top = 12.dp).fillMaxWidth(), Tone.MAIN, enabled = edit.name.isNotBlank() && taken == null && clash == null) {
        reader.desk.edit = null
        if (history == null || !history.current(reader)) return@Action
        var entry = edit.entry.copy(search = next, name = edit.name.trim())
        // What counted as new belongs to the words it was found with.
        if (was == null || changed) entry = entry.copy(seen = System.currentTimeMillis() / 1000, fresh = 0)
        val tell = edit.tell
        if (tell == null) history.keep(entry, was) else reader.lookFor(history, entry, tell, was)
        if (history.failed) reader.say(NOT_STORED)
        else if (was == null) reader.say("Search saved", "View") { reader.searchFor(reader.searchDefault) }
    }
}

/** In place of a search while the site has not said that the one who made it is here. */
@Composable
internal fun HiddenSearch(reader: Reader) {
    var late by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { delay(4000); late = true }
    if (!late && !reader.accountUnavailable) Loading { repeat(9) { StoryBones(it) } }
    else Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Middle {
            Empty(Art.ARCH, "Your search is hidden", "It shows again once Hacker News says you are the one signed in.") {
                Action("Start a new search", tone = Tone.MAIN) { reader.newSearch() }
            }
        }
    }
}

// ---- Pages that belong to Search ------------------------------------------

private val ways = listOf(
    "“paper notebook”" to "These words, in this order",
    "radio -music" to "Leave out a word",
    "by:priyar" to "Written by one person",
    "story:4129" to "Only comments on that story",
    "points>100" to "More than that many points",
    "comments>20" to "More than that many comments",
    "date>1772000000" to "After a moment in time, as a number",
)

@Composable
internal fun BetterSearch(reader: Reader, end: Dp) = Column(Modifier.fillMaxSize().background(page).verticalScroll(rememberScrollState()).padding(bottom = end)) {
    Label("Put these in the search box, on their own or together.", 15f, Modifier.padding(start = Gutter, end = Gutter, top = 14.dp, bottom = 6.dp), muted)
    for ((example, meaning) in ways) {
        Row(Modifier.fillMaxWidth().padding(start = Gutter, end = 6.dp, top = 10.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Label(example, 15.5f, weight = FontWeight.Medium)
                Label(meaning, 13.5f, Modifier.padding(top = 3.dp), muted)
            }
            Action("Use", tone = Tone.PLAIN, small = true, description = "Use $example") {
                reader.findStories(reader.searchDefault.copy(query = example.replace('“', '"').replace('”', '"'),
                    type = if (example.startsWith("story:")) "comment" else reader.searchDefault.type, prefix = false))
            }
        }
        Divider()
    }
}

/** The same week, year by year. */
@Composable
internal fun OtherYears(reader: Reader, end: Dp) {
    val today = LocalDate.now()
    LazyColumn(Modifier.fillMaxSize().background(page), contentPadding = PaddingValues(bottom = end)) {
        items((today.year - 1 downTo 2007).toList()) { year ->
            val last = today.withYear(year)
            Entry("This week in $year", (last.minusDays(6)..last).short(), arrow = true) {
                reader.findStories(reader.searchDefault.copy(query = "", type = "story", sort = "byPopularity").between(last.minusDays(6)..last))
            }
        }
    }
}

@Composable
internal fun SearchSettings(reader: Reader, end: Dp) {
    val context = LocalContext.current
    val history = searchesOf(reader)
    var usual by remember { mutableStateOf(reader.searchDefault) }
    val choices = remember { Opened("") }
    var choosing by choices
    fun set(next: Search) {
        choosing = ""
        usual = next
        context.saveDefaults(next)
        if (reader.search.idle) reader.search = next
        reader.searchDefault = next
    }
    Column(Modifier.fillMaxSize().background(page).verticalScroll(rememberScrollState()).padding(bottom = end + 16.dp)) {
        Entry("Search in", value = searchTypes.getValue(usual.type), arrow = true) { choosing = "type" }
        Entry("Order", value = searchOrders.getValue(usual.sort), arrow = true) { choosing = "order" }
        Entry("When", value = searchDates.getValue(usual.period), arrow = true) { choosing = "when" }
        Entry("Results at a time", value = usual.size.toString(), arrow = true) { choosing = "size" }
        Group("Matching") {
            Entry("Look inside story text", "Not only titles", on = usual.body) { set(usual.copy(body = !usual.body)) }
            Entry("Let a username match too", on = usual.usernames) { set(usual.copy(usernames = !usual.usernames)) }
            Entry("Allow small typing mistakes", on = usual.typo) { set(usual.copy(typo = !usual.typo)) }
        }
        if (history != null) Group("Kept on this phone") {
            Entry("Remember recent searches", on = history.enabled) { if (history.current(reader)) history.setRetention(!history.enabled) }
            Entry("Clear recent searches", symbol = "Delete", enabled = history.recent.isNotEmpty()) {
                reader.asking = Question("Clear recent searches?", "Saved searches stay.", "Clear", harmful = true) { if (history.current(reader)) history.clear() }
            }
        }
    }
    Sheet(choosing.ifEmpty { null }, { choosing = "" }, choices::tap) { name ->
        when (name) {
            "type" -> Choices("Search in", searchTypes, usual.type) { set(usual.copy(type = it)) }
            "order" -> OrderChoice(usual.sort) { set(usual.copy(sort = it)) }
            "when" -> WhenChoice(usual, null) { set(usual.copy(period = it)) }
            else -> Choices("Results at a time", searchSizes.associate { "$it" to "$it" }, "${usual.size}") { set(usual.copy(size = it.toInt())) }
        }
    }
}
