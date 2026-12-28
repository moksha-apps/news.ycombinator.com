package applet

import android.net.Uri
import android.content.Context
import androidx.compose.ui.platform.LocalContext
import org.json.JSONArray
import org.json.JSONObject
import android.os.Bundle
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.*
import androidx.compose.ui.focus.*
import androidx.compose.ui.geometry.*
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import java.time.*
import kotlinx.coroutines.delay

private val types = linkedMapOf("all" to "All", "story" to "Stories", "comment" to "Comments",
    "ask_hn" to "Ask HN", "show_hn" to "Show HN", "launch_hn" to "Launch HN", "job" to "Jobs", "poll" to "Polls")
private val dates = linkedMapOf("all" to "All time", "last24h" to "Last 24h", "pastWeek" to "Past week",
    "pastMonth" to "Past month", "pastYear" to "Past year", "custom" to "Custom range")
private val sorts = linkedMapOf("byPopularity" to "Popularity", "byDate" to "Date")

data class Search(val query: String = "", val type: String = "story", val sort: String = "byPopularity",
                  val period: String = "all", val page: Int = 0, val prefix: Boolean = true,
                  val start: Long = 0, val end: Long = 0) {
    fun snapshot() = Bundle().apply {
        putString("query", query)
        putString("type", type)
        putString("sort", sort)
        putString("period", period)
        putInt("page", page)
        putBoolean("prefix", prefix)
        putLong("start", start)
        putLong("end", end)
    }
    companion object {
        fun restore(state: Bundle) = with(state) {
            Search(getString("query", ""), getString("type", "story"), getString("sort", "byPopularity"),
                getString("period", "all"), getInt("page"), getBoolean("prefix"), getLong("start"), getLong("end"))
        }
    }
    private val range get() = if (period == "custom") "$start-$end" else period
    val key get() = "search:$type:$sort:$range:" + (if (prefix) "1:" else "0:") + "$page:" + query.trim()
    val path get() = "/?dateRange=$period&page=$page&prefix=$prefix&query=" + Uri.encode(query.trim()) +
        "&sort=$sort&type=$type" + if (period == "custom") "&dateStart=$start&dateEnd=$end" else ""
}

@Composable
fun Tabs(reader: Reader) = Column(Modifier.fillMaxWidth().background(card)) {
    Divider()
    Row(Modifier.fillMaxWidth().navigationBarsPadding()) {
        for ((title, target) in listOf("Home" to reader.home, "Search" to "@search", "Saved" to "@saved", "Me" to "@me")) {
            val chosen = reader.path == target
            val tint by animateColorAsState(if (chosen) accent else muted, Motion.quick())
            val pill by animateFloatAsState(if (chosen) 1f else 0f, Motion.quick())
            val glow = accent
            Column(Modifier.heightIn(min = 64.dp).weight(1f).clip(RoundedCornerShape(18.dp))
                .selectable(chosen, role = Role.Tab) { reader.tab(target) },
                Arrangement.Center, Alignment.CenterHorizontally) {
                Box(Modifier.size(56.dp, 28.dp).drawBehind {
                    val width = size.width * (.6f + .4f * pill)
                    drawRoundRect(glow, Offset((size.width - width) / 2, 0f), Size(width, size.height), CornerRadius(size.height / 2), alpha = .15f * pill)
                }, Alignment.Center) { Symbol(title, tint) }
                Label(when (title) { "Home" -> "Stories"; "Me" -> "You"; else -> title }, Modifier.padding(top = 3.dp), 12, tint, if (chosen) FontWeight.Bold else FontWeight.Medium)
            }
        }
    }
}

@Composable
fun SearchHeader(reader: Reader) {
    val request = reader.search
    val context = LocalContext.current
    val owner = reader.account.takeIf { it.isNotEmpty() }?.let { "user:$it" } ?: "guest".takeIf { reader.signedOut }
    val history = remember(owner) { owner?.let { SearchHistory(context, it) } }
    var draft by remember { mutableStateOf(request.query) }
    var filter by remember { mutableStateOf("") }
    val focus = LocalFocusManager.current
    val field = remember { FocusRequester() }
    val initialFocus = remember { reader.focusSearch }
    LaunchedEffect(reader.focusSearch) {
        if (reader.focusSearch != initialFocus) field.requestFocus()
    }
    LaunchedEffect(draft) {
        if (draft.trim() != reader.search.query) {
            delay(320)
            // IME Search may already have submitted this exact query during the delay.
            if (draft.trim() != reader.search.query) {
                reader.searchFor(reader.search.copy(query = draft.trim(), page = 0, prefix = true))
            }
        }
    }
    Column(Modifier.padding(top = 4.dp)) {
        Input(draft, "Search Hacker News", Modifier.fillMaxWidth().padding(horizontal = Gutter).focusRequester(field), "Search", submit = {
            focus.clearFocus()
            val submitted = request.copy(query = draft.trim(), page = 0, prefix = false)
            history?.submitted(submitted)
            reader.searchFor(submitted)
        }) { draft = it.take(200) }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = Gutter, vertical = 4.dp),
            Arrangement.spacedBy(8.dp)) {
            fun choose(name: String) { focus.clearFocus(); filter = name }
            Chip("Search tools", menu = true, role = Role.Button) { choose("Search tools") }
            Chip(types.getValue(request.type), menu = true, role = Role.DropdownList) { choose("Type") }
            Chip(sorts.getValue(request.sort), menu = true, role = Role.DropdownList) { choose("Sort by") }
            Chip(dates.getValue(request.period), menu = true, role = Role.DropdownList) { choose("Period") }
        }
    }
    Sheet(filter.ifEmpty { null }, { filter = "" }) { shown ->
        SheetTitle(shown)
        if (shown == "Search tools") {
            val current = request.copy(query = draft.trim(), page = 0, prefix = false)
            fun choose(search: Search) {
                draft = search.query
                reader.searchFor(search)
                filter = ""
            }
            Entry("Clear filters") { choose(Search(query = draft.trim(), prefix = false)) }
            Entry("Open search website") { filter = ""; reader.site() }
            Entry("Share search") { filter = ""; share(context, "https://hn.algolia.com" + current.path) }
            if (history != null) {
                if (current.query.isNotEmpty()) {
                    val exists = current in history.saved
                    Entry(if (exists) "Remove saved search" else "Save search") {
                        history.toggle(current)
                    }
                }
                Entry("Saved searches", history.saved.size.toString(), arrow = true) { filter = "Saved searches" }
                Entry("Remember recent searches", if (history.enabled) "On" else "Off") { history.setRetention(!history.enabled) }
                if (history.enabled) Entry("Recent searches", history.recent.size.toString(), arrow = true) { filter = "Recent searches" }
            }
            Label("Combine a content type with a date range. Choose Custom range for exact dates.", Modifier.padding(Gutter), color = muted)
        } else if (shown == "Saved searches" || shown == "Recent searches") {
            if (history != null) {
                val recent = shown == "Recent searches"
                val items = if (recent) history.recent else history.saved
                if (items.isEmpty()) Label("No searches yet", Modifier.padding(Gutter))
                if (recent && items.isNotEmpty()) Entry("Clear recent searches") { history.clear() }
                for (search in items) {
                    Entry(search.query, listOf(types[search.type], sorts[search.sort], dates[search.period]).joinToString(" · ")) {
                        draft = search.query
                        reader.searchFor(search)
                        filter = ""
                    }
                }
            }
        } else if (shown == "Custom range") Range(request) { start, end ->
            reader.searchFor(request.copy(period = "custom", start = start, end = end, page = 0))
            filter = ""
        } else {
            val options = when (shown) { "Type" -> types; "Sort by" -> sorts; else -> dates }
            val current = when (shown) { "Type" -> request.type; "Sort by" -> request.sort; else -> request.period }
            for ((id, label) in options) Entry(label, chosen = id == current) {
                if (id == "custom") filter = "Custom range"
                else {
                    reader.searchFor(when (shown) {
                        "Type" -> request.copy(type = id, page = 0)
                        "Sort by" -> request.copy(sort = id, page = 0)
                        else -> request.copy(period = id, page = 0)
                    })
                    filter = ""
                }
            }
        }
    }
}

@Composable
private fun Range(request: Search, apply: (Long, Long) -> Unit) {
    val zone = ZoneId.systemDefault()
    val custom = request.period == "custom" && request.end > request.start
    fun day(seconds: Long) = Instant.ofEpochSecond(seconds).atZone(zone).toLocalDate()
    var from by remember { mutableStateOf((if (custom) day(request.start) else LocalDate.now().minusDays(7)).toString()) }
    var to by remember { mutableStateOf((if (custom) day(request.end).minusDays(1) else LocalDate.now()).toString()) }
    var invalid by remember { mutableStateOf(false) }
    Column(Modifier.padding(horizontal = Gutter), Arrangement.spacedBy(12.dp)) {
        Input(from, "From (YYYY-MM-DD)", Modifier.fillMaxWidth(), "Clock", invalid) { from = it.take(10) }
        Input(to, "Through (YYYY-MM-DD)", Modifier.fillMaxWidth(), "Clock", invalid) { to = it.take(10) }
        if (invalid) Label("Enter a valid date range", size = 14, color = accent)
        Action("Apply", Modifier.fillMaxWidth(), Tone.MAIN) {
            val start = runCatching { LocalDate.parse(from).atStartOfDay(zone).toEpochSecond() }.getOrNull()
            val end = runCatching { LocalDate.parse(to).plusDays(1).atStartOfDay(zone).toEpochSecond() }.getOrNull()
            invalid = start == null || end == null || start < 0 || end <= start || end > 253402300799L
            if (!invalid) apply(start!!, end!!)
        }
    }
}

@Composable
fun SearchPages(reader: Reader) {
    val query = reader.search
    val page = query.page
    val count = reader.results?.optInt("pages") ?: 0
    val next = page + 1 < count || reader.results?.optJSONObject("more") != null
    if (page == 0 && !next) return
    Row(Modifier.fillMaxWidth().padding(Gutter), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        Action("Previous", Modifier.weight(1f), enabled = page > 0) { reader.searchFor(query.copy(page = page - 1), true) }
        Label("Page ${page + 1}" + if (count > page) " of $count" else "", Modifier.weight(1f), 14, muted, align = TextAlign.Center)
        Action("Next", Modifier.weight(1f), enabled = next) { reader.searchFor(query.copy(page = page + 1), true) }
    }
}


private class SearchHistory(context: Context, owner: String) {
    private val store = context.getSharedPreferences("archive-search", Context.MODE_PRIVATE)
    private val savedKey = "saved:$owner"
    private val recentKey = "recent:$owner"
    private val enabledKey = "retain:$owner"
    var saved by mutableStateOf(load(savedKey))
        private set
    var enabled by mutableStateOf(store.getBoolean(enabledKey, false))
        private set
    var recent by mutableStateOf(if (enabled) load(recentKey) else emptyList())
        private set

    fun setRetention(on: Boolean) {
        enabled = on
        if (!on) clear()
        store.edit().putBoolean(enabledKey, on).apply()
    }

    fun clear() {
        recent = emptyList()
        store.edit().remove(recentKey).apply()
    }

    fun submitted(search: Search) {
        if (!enabled || search.query.isBlank()) return
        recent = (listOf(search) + recent).distinct().take(20)
        write(recentKey, recent)
    }

    fun toggle(search: Search) {
        saved = if (search in saved) saved - search else listOf(search) + saved
        write(savedKey, saved)
    }

    private fun write(key: String, searches: List<Search>) {
        val rows = JSONArray()
        for (s in searches) rows.put(JSONObject().put("q", s.query).put("type", s.type)
            .put("sort", s.sort).put("period", s.period).put("start", s.start).put("end", s.end))
        store.edit().putString(key, rows.toString()).apply()
    }

    private fun load(key: String): List<Search> {
        val rows = runCatching { JSONArray(store.getString(key, "[]")) }.getOrNull() ?: return emptyList()
        return (0 until rows.length()).mapNotNull { index ->
            val row = rows.optJSONObject(index) ?: return@mapNotNull null
            Search(row.text("q"), row.text("type"), row.text("sort"), row.text("period"),
                prefix = false, start = row.optLong("start"), end = row.optLong("end"))
                .takeIf { it.query.isNotBlank() && it.type in types && it.sort in sorts && it.period in dates }
        }
    }
}
