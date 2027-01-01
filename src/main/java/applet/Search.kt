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
/** The last second of the year 9999. No calendar here goes further. */
private const val LAST_SECOND = 253402300799L

data class Search(val query: String = "", val type: String = "story", val sort: String = "byPopularity",
                  val period: String = "all", val page: Int = 0, val prefix: Boolean = true,
                  val start: Long = 0, val end: Long = 0, val size: Int = 20,
                  val body: Boolean = true, val usernames: Boolean = true, val typo: Boolean = true,
                  /** The saved search this was opened from. It counts only while it still asks for the same as this one. */
                  val row: String = "") {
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

/** Its own days, if it has any, are days that a calendar can show. */
internal val Search.dated get() = period != "custom" || start in 0 until end && end <= LAST_SECOND

/** Read links from the archive's search screen, without opening an unrelated page for a partial match. */
internal fun archiveSearch(url: java.net.URI): Search? {
    if (!url.host.equals("hn.algolia.com", ignoreCase = true) || url.rawPath !in setOf("", "/") ||
        url.rawUserInfo != null || url.rawFragment != null || url.port != -1 || url.scheme !in setOf("http", "https")) return null
    val raw = url.rawQuery ?: return Search()
    val allowed = setOf("query", "type", "sort", "dateRange", "dateStart", "dateEnd", "page", "prefix")
    val params = mutableMapOf<String, String>()
    for (part in raw.split('&')) {
        val key = part.substringBefore('=')
        if (key !in allowed || key in params || '=' !in part) return null
        params[key] = Uri.decode(part.substringAfter('=').replace('+', ' '))
    }
    val words = params["query"]?.takeIf { it.length <= 200 && it.none(Char::isISOControl) } ?: return null
    val type = params["type"] ?: "story"
    val order = params["sort"] ?: "byPopularity"
    val period = params["dateRange"] ?: "all"
    if (type !in searchTypes || order !in searchOrders || period !in searchDates) return null
    if (period != "custom" && ("dateStart" in params || "dateEnd" in params)) return null
    val start = if (period == "custom") params["dateStart"]?.toLongOrNull() ?: return null else 0L
    val end = if (period == "custom") params["dateEnd"]?.toLongOrNull() ?: return null else 0L
    val page = (params["page"] ?: "0").toIntOrNull()?.takeIf { it in 0..10_000 } ?: return null
    val prefix = (params["prefix"] ?: "true").toBooleanStrictOrNull() ?: return null
    return Search(words, type, order, period, page, prefix && words.isNotBlank(), start, end).takeIf { it.dated }
}

/** The chosen days of a search, first and last included. */
internal fun Search.days(): ClosedRange<LocalDate>? {
    if (period != "custom" || !dated) return null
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

/**
 * A search kept by name. [seen] is when its results were last opened, and [fresh] how many came after that. [told] is
 * the newest result a check has found so far, in seconds. Only what came after it is worth a notice.
 */
internal data class SavedSearch(val search: Search, val name: String, val tell: Boolean = false, val seen: Long = 0, val fresh: Int = 0,
                                val told: Long = 0) {
    /** One row of the list. Two rows can look for the same thing under different names. */
    val row get() = search.archiveKey + "\n" + search.query + "\n" + name
    fun same(other: SavedSearch) = row == other.row
    /** The search as it is opened from this row, so that the results know which one they belong to. */
    val opened get() = search.copy(row = row)
}

/** Recent and saved searches of one account, or of a reader without one. They never leave the phone. */
internal class SearchHistory private constructor(context: Context, val owner: String) {
    private val store = context.getSharedPreferences("archive-search", Context.MODE_PRIVATE)
    /** Changes that did not get into [store] wait here, so that a restart does not lose them. */
    private val spare = context.getSharedPreferences("archive-search-spare", Context.MODE_PRIVATE)
    private val savedKey = "saved:$owner"
    private val recentKey = "recent:$owner"
    private val enabledKey = "retain:$owner"
    /** Counts the writes in both files. The one with the higher count is newer. */
    private val turnKey = "turn:$owner"
    private var turn = maxOf(store.moment(turnKey), spare.moment(turnKey))
    /** What [store] still has to take over. Null removes a key. */
    private val owed = linkedMapOf<String, Any?>().apply {
        if (spare.moment(turnKey) > store.moment(turnKey)) {
            for (key in listOf(savedKey, recentKey)) spare.text(key)?.takeIf { listed(it) != null }?.let { put(key, it) }
            (spare.all[enabledKey] as? Boolean)?.let { put(enabledKey, it) }
        }
    }
    /** What the person deleted and [store] still has. The other file remembers it, so a restart can't bring it back. */
    private val gone = spare.names(GONE + owner).filter { it.startsWith(recentKey) }.toMutableSet().apply {
        if (spare.moment(turnKey) <= store.moment(turnKey)) clear()
        for (key in this) if (key !in owed) owed[key] = null
    }
    /** Rows of a list that this version can’t read. They go back as they were with every change to it. */
    private val strays = mutableMapOf<String, List<Any>>()
    /** Something saved earlier can’t be read. It stays on the phone. */
    var unread by mutableStateOf(false)
        private set
    /** The phone stored the last change nowhere, so it is gone once the applet closes. */
    var failed by mutableStateOf(false)
        private set
    /** Lists that can’t be read and could not be moved aside. Nothing is written over them. */
    private val held = mutableSetOf<String>()
    var saved by mutableStateOf(load(savedKey))
        private set
    var enabled by mutableStateOf(owed[enabledKey] as? Boolean ?: store.flag(enabledKey))
        private set
    var recent by mutableStateOf(if (enabled) load(recentKey).map { it.search } else emptyList())
        private set

    init { if (owed.isNotEmpty()) flush() }

    /** True while these belong to whoever is verified now. A menu or a message may outlive that. */
    fun current(reader: Reader) = owner == reader.searcher

    fun setRetention(on: Boolean) {
        if (!on) clear()
        else if (!enabled) recent = load(recentKey).map { it.search }
        enabled = on
        put(enabledKey, on)
    }

    /** Every change goes through here. One that is not stored goes along with the next until it is. */
    private fun put(key: String, value: Any?): Boolean {
        owed[key] = value
        return flush()
    }

    /** Returns whether everything shown would survive a restart. */
    private fun flush(): Boolean {
        turn++
        val stored = store.edit().apply {
            for ((key, value) in owed) if (key !in held) set(key, value)
            // The other file stays the newer one while it has something that could not go here.
            if (owed.keys.none { it in held }) putLong(turnKey, turn)
        }.commit()
        if (stored) { owed.keys.retainAll(held); gone.clear() }
        val kept = listOf(savedKey, recentKey, enabledKey, GONE + owner, turnKey)
        // Nothing the person deleted is left behind there.
        if (owed.isEmpty() && kept.any(spare::contains)) spare.edit().apply { kept.forEach(::remove) }.apply()
        failed = owed.isNotEmpty() && !spare.edit().apply {
            kept.forEach(::remove)
            for ((key, value) in owed) if (!key.contains(UNREAD)) set(key, value ?: "[]")
            if (gone.isNotEmpty()) putStringSet(GONE + owner, gone.toSet())
            putLong(turnKey, turn)
        }.commit()
        return !failed
    }

    /** Stores what is shown once more. */
    fun retry() {
        for (key in held.toList()) store.all[key].let { if (it == null || aside(key, it)) held -= key }
        flush()
    }

    fun clear() {
        recent = emptyList()
        strays.remove(recentKey)
        held -= recentKey
        gone += recentKey
        for (key in store.all.keys) if (key.startsWith(recentKey + UNREAD)) { owed[key] = null; gone += key }
        put(recentKey, null)
        unread = strays.values.any { it.isNotEmpty() } || setAside(savedKey)
    }

    fun submitted(search: Search) {
        if (!enabled || search.query.isBlank()) return
        val kept = search.copy(page = 0, prefix = false, row = "")
        recent = (listOf(kept) + recent.filter { it.query != kept.query }).take(20)
        writeRecent()
    }

    fun forget(search: Search) {
        recent = recent - search
        writeRecent()
    }

    /** The rows that look for what [search] does. Only one when it was opened from that one. */
    fun matching(search: Search): List<SavedSearch> {
        val key = search.copy(page = 0).archiveKey
        val rows = saved.filter { it.search.archiveKey == key }
        return rows.filter { it.row == search.row }.ifEmpty { rows }
    }

    /** The one row that [search] stands for. Null when two could be meant, or when the one it was opened from is gone. */
    fun find(search: Search) = matching(search).singleOrNull()?.takeIf { search.row.isEmpty() || it.row == search.row }

    /** Another row that [entry] would be taken for. A row that shared its name before may keep it. */
    fun clash(entry: SavedSearch, was: SavedSearch?) = saved.filterNot { was?.same(it) == true }
        .firstOrNull { it.same(entry) || entry.name != was?.name && it.name.equals(entry.name, true) }

    /** [title], with a number behind it when another row has that name. */
    fun freeName(title: String) = generateSequence(1) { it + 1 }.map { if (it == 1) title else "$title $it" }
        .first { name -> saved.none { it.name.equals(name, true) } }

    /**
     * Adds a search, or puts the changed one where the old one was. Rows that look for the same thing under other names
     * stay. With [alone] no other one tells about new results any more. Returns whether the phone stored it.
     */
    fun keep(entry: SavedSearch, before: SavedSearch? = null, alone: Boolean = false): Boolean {
        // The one to change was deleted meanwhile, so there is nothing to change.
        val now = if (before == null) null else saved.firstOrNull(before::same) ?: return false
        val plain = entry.copy(search = entry.search.copy(page = 0, prefix = false, row = ""))
        val clean = when {
            now == null -> plain
            // Another question starts with its own first look.
            now.search.archiveKey != entry.search.archiveKey -> plain.copy(told = 0)
            // A check may have looked while the name was being changed. What it noted counts, not what was there before.
            else -> plain.copy(told = now.told, seen = now.seen, fresh = now.fresh)
        }
        // It would be taken for another row, and neither may disappear in the other.
        if (before != null && saved.any { it.same(clean) && !it.same(before) }) return false
        val rest = saved.filter { before?.same(it) == true || !it.same(clean) }
        saved = if (before == null) listOf(clean) + rest else rest.map { if (it.same(before)) clean else it }
        if (alone) saved = saved.map { if (it.same(clean)) it else it.copy(tell = false) }
        return writeSaved()
    }

    /** The results of [entry] were read. No other row hears of it, also when it looks for the same. */
    fun found(entry: SavedSearch, change: (SavedSearch) -> SavedSearch) {
        val next = saved.map { if (it.same(entry)) change(it) else it }
        if (next == saved) return
        saved = next
        writeSaved()
    }

    /** Returns whether the phone stored it. */
    fun remove(entry: SavedSearch): Boolean {
        saved = saved.filterNot(entry::same)
        return writeSaved()
    }

    /** Puts a deleted row back where it was. Returns whether the phone stored it. */
    fun putBack(entry: SavedSearch, place: Int): Boolean {
        if (saved.any(entry::same)) return true
        saved = saved.toMutableList().apply { add(place.coerceIn(0, size), entry) }
        return writeSaved()
    }

    private fun writeRecent() = write(recentKey, recent.map { SavedSearch(it, "") })
    private fun writeSaved() = write(savedKey, saved)

    private fun write(key: String, searches: List<SavedSearch>): Boolean {
        val rows = JSONArray()
        for (entry in searches) {
            val s = entry.search
            rows.put(JSONObject().put("q", s.query).put("type", s.type)
                .put("sort", s.sort).put("period", s.period).put("start", s.start).put("end", s.end)
                .put("size", s.size).put("body", s.body).put("users", s.usernames).put("typo", s.typo)
                .put("name", entry.name).put("tell", entry.tell).put("seen", entry.seen).put("fresh", entry.fresh).put("told", entry.told))
        }
        strays[key].orEmpty().forEach { rows.put(it) }
        return put(key, rows.toString())
    }

    private fun setAside(key: String) = store.all.keys.any { it.startsWith(key + UNREAD) && it !in gone }

    /** Moves [value] out of the way, next to any earlier one. If that can’t be stored, it stays where it was. */
    private fun aside(key: String, value: Any): Boolean {
        var place = key + UNREAD
        while (store.contains(place)) place += "+"
        if (store.edit().set(place, value).remove(key).commit()) return true
        store.edit().set(key, value).remove(place).commit()
        return false
    }

    private fun load(key: String): List<SavedSearch> {
        // The next change writes over the list, so what can’t be read moves aside first, unless the person deleted it.
        store.all[key]?.takeIf { key !in gone }?.takeIf { (it as? String)?.let(::listed) == null }?.let { if (!aside(key, it)) held += key }
        if (key in held || setAside(key)) unread = true
        val text = if (key in owed) owed[key] as? String else if (key in held) null else store.text(key)
        val rows = listed(text ?: "[]") ?: return emptyList()
        val odd = mutableListOf<Any>()
        fun <T> stray(index: Int): T? { odd += rows.get(index); return null }
        return (0 until rows.length()).mapNotNull { index ->
            val row = rows.optJSONObject(index) ?: return@mapNotNull stray(index)
            val search = Search(row.text("q"), row.text("type"), row.text("sort"), row.text("period"),
                prefix = false, start = row.optLong("start"), end = row.optLong("end"),
                size = row.optInt("size", 20).takeIf { it in searchSizes } ?: 20, body = row.optBoolean("body", true),
                usernames = row.optBoolean("users", true), typo = row.optBoolean("typo", true))
            if (search.type !in searchTypes || search.sort !in searchOrders || search.period !in searchDates || !search.dated) return@mapNotNull stray(index)
            SavedSearch(search, row.text("name").ifBlank { search.title() }, row.optBoolean("tell"), row.optLong("seen").coerceIn(0, LAST_SECOND), row.optInt("fresh"),
                row.optLong("told").coerceIn(0, LAST_SECOND))
        }.groupBy { it.row }.values.map { copies ->
            copies.first().copy(tell = copies.any { it.tell }, seen = copies.maxOf { it.seen }, fresh = copies.minOf { it.fresh },
                told = copies.maxOf { it.told })
        }.also {
            strays[key] = odd
            if (odd.isNotEmpty()) unread = true
        }
    }

    companion object {
        private const val UNREAD = ":unread"
        private const val GONE = "gone:"
        private fun listed(text: String) = runCatching { JSONArray(text) }.getOrNull()
        private val opened = mutableMapOf<String, SearchHistory>()
        /** One copy for each owner, so every page shows the same rows. */
        fun of(context: Context, owner: String) = opened.getOrPut(owner) { SearchHistory(context.applicationContext, owner) }
    }
}

private fun Context.archiveDefaults() = getSharedPreferences("archive-defaults", Context.MODE_PRIVATE)

internal fun Context.searchDefaults(): Search {
    val prefs = archiveDefaults()
    return Search(type = prefs.text("type")?.takeIf { it in searchTypes } ?: "story",
        sort = prefs.text("sort")?.takeIf { it in searchOrders } ?: "byPopularity",
        period = prefs.text("period")?.takeIf { it in searchDates && it != "custom" } ?: "all",
        size = prefs.amount("size", 20).takeIf { it in searchSizes } ?: 20, body = prefs.flag("body", true),
        usernames = prefs.flag("users", true), typo = prefs.flag("typo", true))
}

internal fun Context.saveDefaults(search: Search) = archiveDefaults().edit()
    .putString("type", search.type).putString("sort", search.sort).putString("period", search.period)
    .putInt("size", search.size).putBoolean("body", search.body)
    .putBoolean("users", search.usernames).putBoolean("typo", search.typo).apply()
