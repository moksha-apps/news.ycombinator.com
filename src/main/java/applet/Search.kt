package applet

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import android.os.Bundle
import androidx.compose.runtime.*
import org.json.JSONArray
import org.json.JSONObject
import java.time.*
import java.time.format.DateTimeFormatter
import java.util.Locale

internal val searchTypes = linkedMapOf("all" to "All", "story" to "Stories", "comment" to "Comments",
    "ask_hn" to "Ask HN", "show_hn" to "Show HN", "launch_hn" to "Launch HN", "job" to "Jobs", "poll" to "Polls")
internal val searchOrders = linkedMapOf("byPopularity" to "Popular first", "byDate" to "Newest first")
internal val searchDates = linkedMapOf("all" to "All time", "last24h" to "Last 24 hours", "pastWeek" to "Past week",
    "pastMonth" to "Past month", "pastYear" to "Past year", "custom" to "Choose dates")
internal val searchSizes = listOf(10, 20, 30, 50)

data class Search(val query: String = "", val type: String = "story", val sort: String = "byPopularity",
                  val period: String = "all", val page: Int = 0, val prefix: Boolean = true,
                  val start: Long = 0, val end: Long = 0, val size: Int = 20,
                  val body: Boolean = true, val usernames: Boolean = true, val typo: Boolean = true) {
    /** Nothing was asked for yet, so Search shows its start page. Looking back has no words either, but asks for something. */
    val idle get() = query.isBlank() && prefix
    val archiveKey by lazy { requestKey() }
    fun requestKey(visit: String? = null): String {
        val args = JSONArray(listOf(query.trim(), type, sort, period, start, end, page, size, body, usernames, typo))
        if (visit != null) args.put(visit)
        return "archive:$args"
    }
    fun snapshot() = Bundle().apply {
        putString("query", query)
        putString("type", type)
        putString("sort", sort)
        putString("period", period)
        putInt("page", page)
        putBoolean("prefix", prefix)
        putLong("start", start)
        putLong("end", end)
        putInt("size", size)
        putBoolean("body", body)
        putBoolean("users", usernames)
        putBoolean("typo", typo)
    }
    companion object {
        fun restore(state: Bundle) = with(state) {
            Search(getString("query", ""), getString("type", "story"), getString("sort", "byPopularity"),
                getString("period", "all"), getInt("page"), getBoolean("prefix"), getLong("start"), getLong("end"),
                getInt("size", 20), getBoolean("body", true), getBoolean("users", true), getBoolean("typo", true))
        }
    }
    private val range get() = if (period == "custom") "$start-$end" else period
    val key get() = "search:$type:$sort:$range:" + (if (prefix) "1:" else "0:") + "$page:" + query.trim()
    val path get() = "/?dateRange=$period&page=$page&prefix=$prefix&query=" + Uri.encode(query.trim()) +
        "&sort=$sort&type=$type" + if (period == "custom") "&dateStart=$start&dateEnd=$end" else ""
}

/** The chosen days of a search, first and last included. */
internal fun Search.days(): ClosedRange<LocalDate>? {
    if (period != "custom" || end <= start) return null
    fun day(seconds: Long) = Instant.ofEpochSecond(seconds).atZone(ZoneId.systemDefault()).toLocalDate()
    return day(start)..day(end - 1)
}

internal fun Search.between(days: ClosedRange<LocalDate>): Search {
    val zone = ZoneId.systemDefault()
    return copy(period = "custom", page = 0, prefix = false, start = days.start.atStartOfDay(zone).toEpochSecond(),
        end = days.endInclusive.plusDays(1).atStartOfDay(zone).toEpochSecond())
}

/** "8–14 Mar 2027", with only the parts that differ said twice. */
internal fun ClosedRange<LocalDate>.short(): String {
    val last = endInclusive.format(DateTimeFormatter.ofPattern("d MMM yyyy", Locale.UK))
    return when {
        start == endInclusive -> last
        YearMonth.from(start) == YearMonth.from(endInclusive) -> "${start.dayOfMonth}–$last"
        start.year == endInclusive.year -> start.format(DateTimeFormatter.ofPattern("d MMM", Locale.UK)) + " – $last"
        else -> start.format(DateTimeFormatter.ofPattern("d MMM yyyy", Locale.UK)) + " – $last"
    }
}

internal fun Search.dateLabel() = days()?.short() ?: searchDates.getValue(period)

/** The limits typed or picked, in words. */
internal fun Search.limits(): List<String> = with(ArchiveFilters(query)) {
    listOf(if (points.isEmpty()) "" else "$points points or more", if (comments.isEmpty()) "" else "$comments comments or more",
        if (name.isEmpty()) "" else "by $name", if (site.isEmpty()) "" else "from $site", if (story.isEmpty()) "" else "inside one story")
        .filter { it.isNotEmpty() }
}

/** What to call a search nobody has named. */
internal fun Search.title(): String {
    val words = ArchiveFilters(query).keywords
    val rest = limits().joinToString(", ")
    return when {
        words.isNotEmpty() -> words + if (rest.isEmpty()) "" else ", $rest"
        rest.isNotEmpty() -> searchTypes.getValue(type) + " " + rest
        else -> "Top " + (if (type == "all") "of everything" else searchTypes.getValue(type).replaceFirstChar { if (type in listOf("story", "comment", "poll", "job")) it.lowercase() else it.toString() }) +
            if (period == "all") "" else ", " + dateLabel().replaceFirstChar { it.lowercase() }
    }
}

/** A search kept by name. [seen] is when its results were last opened, and [fresh] how many came after that. */
internal data class SavedSearch(val search: Search, val name: String, val tell: Boolean = false, val seen: Long = 0, val fresh: Int = 0)

/** Recent and saved searches of one account, or of a reader without one. They never leave the phone. */
internal class SearchHistory private constructor(context: Context, val owner: String) {
    private val store = context.getSharedPreferences("archive-search", Context.MODE_PRIVATE)
    private val savedKey = "saved:$owner"
    private val recentKey = "recent:$owner"
    private val enabledKey = "retain:$owner"
    /** Rows of a list that this version can’t read. They go back as they were with every change to it. */
    private val strays = mutableMapOf<String, List<Any>>()
    /** Something saved earlier can’t be read. It stays on the phone. */
    var unread by mutableStateOf(false)
        private set
    /** The phone did not store the last change, so it may be gone once the applet closes. */
    var failed by mutableStateOf(false)
        private set
    /** Lists that can’t be read and could not be moved aside. Nothing is written over them. */
    private val held = mutableSetOf<String>()
    var saved by mutableStateOf(load(savedKey))
        private set
    var enabled by mutableStateOf(store.getBoolean(enabledKey, false))
        private set
    var recent by mutableStateOf(if (enabled) load(recentKey).map { it.search } else emptyList())
        private set

    /** True while these belong to whoever is verified now. A menu or a message may outlive that. */
    fun current(reader: Reader) = owner == reader.searcher

    /** Changes that the phone did not store. */
    private val owed = linkedMapOf<String, SharedPreferences.Editor.() -> Unit>()

    fun setRetention(on: Boolean) {
        enabled = on
        if (!on) clear()
        put(enabledKey) { putBoolean(enabledKey, on) }
    }

    /** Every change to [key] goes through here. One that is not stored is told, and goes along with the next until it is. */
    private fun put(key: String, change: SharedPreferences.Editor.() -> Unit): Boolean {
        owed[key] = change
        val stored = store.edit().apply { owed.values.forEach { it() } }.commit()
        if (stored) owed.clear()
        failed = !stored || held.isNotEmpty()
        return stored
    }

    /** Stores what is shown once more. */
    fun retry() {
        for (key in held.toList()) store.getString(key, null)?.let { if (aside(key, it)) held -= key }
        put(enabledKey) { putBoolean(enabledKey, enabled) }
        if (enabled) writeRecent()
        writeSaved()
    }

    fun clear() {
        recent = emptyList()
        strays.remove(recentKey)
        held -= recentKey
        put(recentKey) { remove(recentKey).remove("$recentKey:unread") }
        unread = strays.values.any { it.isNotEmpty() } || store.contains("$savedKey:unread")
    }

    fun submitted(search: Search) {
        if (!enabled || search.query.isBlank()) return
        val kept = search.copy(page = 0, prefix = false)
        recent = (listOf(kept) + recent.filter { it.query != kept.query }).take(20)
        writeRecent()
    }

    fun forget(search: Search) {
        recent = recent - search
        writeRecent()
    }

    fun find(search: Search) = saved.firstOrNull { it.search.archiveKey == search.copy(page = 0).archiveKey }

    /**
     * Adds a search, or puts the changed one where the old one was. Each search is there once, whatever its name. With
     * [alone] no other one tells about new results any more. Returns whether the phone stored it.
     */
    fun keep(entry: SavedSearch, before: SavedSearch? = null, alone: Boolean = false): Boolean {
        val clean = entry.copy(search = entry.search.copy(page = 0, prefix = false))
        val old = before?.search?.archiveKey
        // The one to change was deleted meanwhile, so there is nothing to change.
        if (old != null && saved.none { it.search.archiveKey == old }) return false
        val rest = saved.filter { it.search.archiveKey == old || it.search.archiveKey != clean.search.archiveKey }
        saved = if (old == null) listOf(clean) + rest else rest.map { if (it.search.archiveKey == old) clean else it }
        if (alone) saved = saved.map { if (it.search.archiveKey == clean.search.archiveKey) it else it.copy(tell = false) }
        return writeSaved()
    }

    fun remove(entry: SavedSearch) {
        saved = saved.filter { it.search.archiveKey != entry.search.archiveKey }
        writeSaved()
    }

    private fun writeRecent() = write(recentKey, recent.map { SavedSearch(it, "") })
    private fun writeSaved() = write(savedKey, saved)

    private fun write(key: String, searches: List<SavedSearch>): Boolean {
        if (key in held) { failed = true; return false }
        val rows = JSONArray()
        for (entry in searches) {
            val s = entry.search
            rows.put(JSONObject().put("q", s.query).put("type", s.type)
                .put("sort", s.sort).put("period", s.period).put("start", s.start).put("end", s.end)
                .put("size", s.size).put("body", s.body).put("users", s.usernames).put("typo", s.typo)
                .put("name", entry.name).put("tell", entry.tell).put("seen", entry.seen).put("fresh", entry.fresh))
        }
        strays[key].orEmpty().forEach { rows.put(it) }
        return put(key) { putString(key, rows.toString()) }
    }

    /** Moves [text] out of the way, next to any earlier one. If that can’t be stored, it stays where it was. */
    private fun aside(key: String, text: String): Boolean {
        val place = "$key:unread"
        val earlier = store.getString(place, null)
        if (store.edit().putString(place, earlier?.let { it + "\n" }.orEmpty() + text).remove(key).commit()) return true
        store.edit().putString(key, text).putString(place, earlier).commit()
        return false
    }

    private fun load(key: String): List<SavedSearch> {
        val text = store.getString(key, null) ?: "[]"
        val rows = runCatching { JSONArray(text) }.getOrNull()
        if (rows == null) {
            // The next change writes over the list, so what can’t be read moves aside first.
            if (!aside(key, text)) { held += key; failed = true }
        }
        if (rows == null || store.contains("$key:unread")) unread = true
        if (rows == null) return emptyList()
        val odd = mutableListOf<Any>()
        fun <T> stray(index: Int): T? { odd += rows.get(index); return null }
        return (0 until rows.length()).mapNotNull { index ->
            val row = rows.optJSONObject(index) ?: return@mapNotNull stray(index)
            val search = Search(row.text("q"), row.text("type"), row.text("sort"), row.text("period"),
                prefix = false, start = row.optLong("start"), end = row.optLong("end"),
                size = row.optInt("size", 20).takeIf { it in searchSizes } ?: 20, body = row.optBoolean("body", true),
                usernames = row.optBoolean("users", true), typo = row.optBoolean("typo", true))
            if (search.type !in searchTypes || search.sort !in searchOrders || search.period !in searchDates) return@mapNotNull stray(index)
            SavedSearch(search, row.text("name").ifBlank { search.title() }, row.optBoolean("tell"), row.optLong("seen"), row.optInt("fresh"))
        }.distinctBy { it.search.archiveKey }.also {
            strays[key] = odd
            if (odd.isNotEmpty()) unread = true
        }
    }

    companion object {
        private val opened = mutableMapOf<String, SearchHistory>()
        /** One copy for each owner, so every page shows the same rows. */
        fun of(context: Context, owner: String) = opened.getOrPut(owner) { SearchHistory(context.applicationContext, owner) }
    }
}

private fun Context.archiveDefaults() = getSharedPreferences("archive-defaults", Context.MODE_PRIVATE)

internal fun Context.searchDefaults(): Search {
    val prefs = archiveDefaults()
    return Search(type = prefs.getString("type", null)?.takeIf { it in searchTypes } ?: "story",
        sort = prefs.getString("sort", null)?.takeIf { it in searchOrders } ?: "byPopularity",
        period = prefs.getString("period", null)?.takeIf { it in searchDates && it != "custom" } ?: "all",
        size = prefs.getInt("size", 20).takeIf { it in searchSizes } ?: 20, body = prefs.getBoolean("body", true),
        usernames = prefs.getBoolean("users", true), typo = prefs.getBoolean("typo", true))
}

internal fun Context.saveDefaults(search: Search) = archiveDefaults().edit()
    .putString("type", search.type).putString("sort", search.sort).putString("period", search.period)
    .putInt("size", search.size).putBoolean("body", search.body)
    .putBoolean("users", search.usernames).putBoolean("typo", search.typo).apply()
