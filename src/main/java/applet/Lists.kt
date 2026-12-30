package applet

import android.text.format.DateFormat
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.*
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.temporal.WeekFields
import java.util.Date
import java.util.Locale

// Every list the site keeps, under names that say what they are.

internal class Place(val path: String, val symbol: String, val title: String, val detail: String = "",
                     val heading: String = title, val sub: String = "")

internal val places = listOf(
    Place("/front", "Calendar", "Front page by day", "What was on the front page on any date", "Front page"),
    Place("/active", "Active", "Active", "Most discussed right now", sub = "Most discussed right now"),
    Place("/highlights", "Highlight", "Highlights", "Notable comments picked by the site", sub = "Picked by the site"),
    Place("/pool", "Refresh", "Second chance pool", "Good stories given another go", sub = "Chosen by moderators and readers"),
    Place("/shownew", "News", "Show HN, newest", "Everything, not just what rose"),
    Place("/asknew", "Help", "Ask HN, newest"),
    Place("/newcomments", "Discussion", "New comments", sub = "Everything, as it’s posted"),
    Place("/bestcomments", "Favorite", "Best comments", sub = "Most upvoted lately"),
    Place("/noobstories", "Me", "Stories from new accounts", heading = "From new accounts", sub = "Accounts under two weeks old"),
    Place("/noobcomments", "Chat", "Comments from new accounts"),
    Place("/classic", "Clock", "Classic", "Ranked by early members’ votes", sub = "Ranked by early members’ votes"),
    Place(HIRING, "Job", "Who is hiring?", "The monthly thread, made searchable", sub = "Choose a month"),
    Place("/launches", "Flag", "Launches", "Launch HN posts", sub = "Launch HN posts"),
    Place("/leaders", "Leader", "Leaders", "Most points"),
    Place("/topcolors", "Palette", "Top colours", "Colours people chose for the bar", sub = "The bar colour people picked"),
)
internal val extraLists = places.associate { it.path to it.heading }
internal val commentLists = listOf("/newcomments", "/threads", "/bestcomments", "/noobcomments", "/highlights")
internal fun placeOf(path: String) = places.firstOrNull { it.path == path || it.path == path.substringBefore('?') }

@Composable
internal fun MoreLists(reader: Reader, end: Dp) = LazyColumn(Modifier.fillMaxSize().background(page), contentPadding = PaddingValues(bottom = end)) {
    items(places) { place ->
        Entry(place.title, place.detail, arrow = true, lead = {
            Box(Modifier.size(42.dp).background(surface, Corner), Alignment.Center) { Symbol(place.symbol, accent, 20) }
        }) { if (place.path == HIRING) reader.openHiring() else reader.open(place.path) }
    }
}

// ---- Front page by day ----------------------------------------------------

private val firstDay = LocalDate.of(2006, 10, 9)
internal fun dayOf(path: String): LocalDate = path.substringAfter("day=", "").take(10)
    .let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: LocalDate.now().minusDays(1)
internal fun longDay(day: LocalDate): String = day.format(DateTimeFormatter.ofPattern("EEEE, d MMMM yyyy", Locale.UK))

@Composable
internal fun DayBar(reader: Reader) {
    val day = dayOf(reader.path)
    val dates = remember { Opened(false) }
    var choosing by dates
    fun show(next: LocalDate) = reader.replace("/front?day=$next")
    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        IconAction("Previous", "Day before", enabled = day > firstDay) { show(day.minusDays(1)) }
        Action(day.format(DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.UK)), tone = Tone.PLAIN, symbol = "Calendar", small = true) { choosing = true }
        IconAction("Next", "Day after", enabled = day < LocalDate.now()) { show(day.plusDays(1)) }
    }
    Divider()
    Sheet(day.takeIf { choosing }, { choosing = false }, dates::tap) { from ->
        var picked by remember { mutableStateOf(from) }
        var month by remember { mutableStateOf(YearMonth.from(from)) }
        val first = YearMonth.from(firstDay)
        SheetTitle("Go to a day")
        Month(month, picked..picked, { month = it }) { picked = it }
        Column(Modifier.padding(horizontal = Gutter)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Action("Month before", Modifier.weight(1f), small = true, enabled = month > first) { month = month.minusMonths(1) }
                Action("Year before", Modifier.weight(1f), small = true, enabled = month > first) { month = month.minusYears(1).coerceAtLeast(first) }
            }
            // The chosen day stays chosen while other months are on screen, so then the button says which one it is.
            Action(if (YearMonth.from(picked) == month) "Show this day" else "Show " + picked.format(DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.UK)), Modifier.padding(top = 12.dp).fillMaxWidth(), Tone.MAIN) { choosing = false; show(picked) }
        }
    }
}

@Composable
internal fun Month(month: YearMonth, picked: ClosedRange<LocalDate>, turn: (YearMonth) -> Unit, pick: (LocalDate) -> Unit) {
    val start = WeekFields.of(Locale.getDefault()).firstDayOfWeek
    val lead = (month.atDay(1).dayOfWeek.value - start.value + 7) % 7
    val today = LocalDate.now()
    Column(Modifier.padding(horizontal = 10.dp, vertical = 10.dp)) {
        Row(Modifier.padding(bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconAction("Previous", "Month before", enabled = month > YearMonth.from(firstDay)) { turn(month.minusMonths(1)) }
            Label(month.format(DateTimeFormatter.ofPattern("MMMM yyyy")), 16f, Modifier.weight(1f), weight = FontWeight.Bold, align = TextAlign.Center)
            IconAction("Next", "Month after", enabled = month < YearMonth.now()) { turn(month.plusMonths(1)) }
        }
        Row { for (day in 0..6) Label(start.plus(day.toLong()).getDisplayName(java.time.format.TextStyle.NARROW, Locale.getDefault()), 12f,
            Modifier.weight(1f).clearAndSetSemantics { }, muted, align = TextAlign.Center, mono = true) }
        // Six weeks every time, so another month never moves the buttons below.
        for (week in 0..5) Row {
            for (place in 0..6) {
                val number = week * 7 + place - lead + 1
                val day = if (number in 1..month.lengthOfMonth()) month.atDay(number) else null
                val open = day != null && day in firstDay..today
                val chosen = day != null && day in picked
                val end = day == picked.start || day == picked.endInclusive
                Box(Modifier.weight(1f).height(44.dp).padding(2.dp).clip(Corner)
                    .background(if (chosen && end) accent else if (chosen) accent.copy(alpha = .16f) else card)
                    .then(if (day == today && !chosen) Modifier.border(1.dp, edge, Corner) else Modifier)
                    .then(if (!open) Modifier else Modifier.selectable(chosen, role = Role.RadioButton) { pick(day) }
                        .semantics { contentDescription = longDay(day) }), Alignment.Center) {
                    if (day != null) Label("$number", 15f, Modifier.clearAndSetSemantics { },
                        if (chosen && end) onAccent else if (open) ink else muted.copy(alpha = .5f), if (chosen) FontWeight.Bold else FontWeight.Normal)
                }
            }
        }
    }
}

// ---- Leaders and colours --------------------------------------------------

/** The rows of the two information pages that are lists, or null for one that is text. */
internal fun infoRows(info: JSONObject): List<JSONObject>? {
    info.optJSONArray("leaders")?.let { people ->
        return List(people.length()) { index ->
            val person = people.getJSONObject(index)
            JSONObject().put("id", person.text("name")).put("rank", index + 1).put("karma", person.text("karma"))
                .put("lastTop", index == minOf(LEADERS_WITHOUT_POINTS, people.length()) - 1)
        }.distinctBy { it.text("id") }
    }
    return info.optJSONArray("colors")?.let { codes ->
        List(codes.length()) { JSONObject().put("id", codes.getString(it)).put("colour", true) }.distinctBy { it.text("id") }
    }
}

/** The list says nothing about the points of the first ten. Their profiles do, and anyone may read those. */
internal const val LEADERS_WITHOUT_POINTS = 10

/** Says where the points of the first ten come from, and never more than was read. */
internal fun pointsRead(known: Int, all: Int, refused: Boolean, since: String) = when {
    known == 0 -> if (refused) "The list leaves out the points of the first $all, and their profiles couldn’t be read just now." else ""
    known < all -> "Points of $known of the first $all come from their profiles, read from $since on." +
        if (refused) " The others couldn’t be read just now." else ""
    else -> "Points of the first $all come from their profiles, read from $since on."
}

/** Reads the missing points while the list is on screen. */
@Composable
internal fun TopPoints(reader: Reader, rows: List<JSONObject>) {
    val names = remember(rows) { rows.filter { it.optInt("rank") <= LEADERS_WITHOUT_POINTS && it.text("karma").isBlank() }.map { it.text("id") } }
    LaunchedEffect(names) {
        val work = reader.foreground()?.launch { reader.people.points(names) } ?: return@LaunchedEffect
        try { work.join() } finally { work.cancel() }
    }
}

@Composable
internal fun Leader(row: JSONObject, reader: Reader) = Column {
    val karma = row.text("karma").toIntOrNull() ?: reader.people.top[row.text("id")]
    Entry(row.text("id"), lead = {
        Label("${row.optInt("rank")}", Modifier.widthIn(min = 22.dp), color = muted, weight = FontWeight.Bold)
    }, trail = {
        if (karma != null) Label(grouped(karma), 14.5f, Modifier.padding(end = Gutter), weight = FontWeight.Bold)
    }) { reader.user(row.text("id")) }
    if (row.optBoolean("lastTop")) {
        val people = reader.people
        // The ones whose points the list itself does not give.
        val without = reader.rows.orEmpty().filter { it.optInt("rank") in 1..LEADERS_WITHOUT_POINTS && it.text("karma").isBlank() }.map { it.text("id") }
        val note = pointsRead(without.count(people.top::containsKey), without.size, people.topRefused,
            DateFormat.getTimeFormat(LocalContext.current).format(Date(people.topAt)))
        if (without.isNotEmpty() && note.isNotEmpty())
            Label(note, 13.5f, Modifier.padding(horizontal = Gutter, vertical = 10.dp), muted, height = 1.4f)
    }
}

@Composable
internal fun Colour(row: JSONObject) {
    val code = row.text("id")
    val colour = remember(code) { Color(android.graphics.Color.parseColor(code)) }
    Entry(code, lead = { Box(Modifier.size(40.dp).background(colour, Corner).border(1.dp, line, Corner)) })
}
