package applet

import android.content.Context
import androidx.compose.runtime.*
import kotlinx.coroutines.*
import org.json.JSONObject
import java.util.UUID

/** Something new on the person's own stories or saved searches. Two of them can have the same [name], never the same [row]. */
internal data class ActivityNotice(val row: String, val name: String, val detail: String, val symbol: String, val open: () -> Unit)

internal fun directReplies(rows: List<JSONObject>, owner: String): List<Pair<JSONObject, JSONObject>> {
    val own = rows.filter { it.text("author") == owner }.associateBy { it.text("id") }
    return rows.mapNotNull { reply ->
        val parent = own[reply.text("parent")] ?: return@mapNotNull null
        if (reply.text("author").isBlank() || reply.text("author") == owner) return@mapNotNull null
        parent to reply
    }.sortedByDescending { it.second.optLong("publishedAt") }
}

/**
 * A saved search may be sent right now: its owner is verified, it is still saved, and it was told to look. With an
 * account the switch for saved searches has to be on as well. Asked again before every single request.
 */
internal fun Reader.mayLook(history: SearchHistory, entry: SavedSearch) = history.current(this) && looksFor(history, entry)

/** What the two switches of a saved search add up to. */
internal fun Reader.looksFor(history: SearchHistory, entry: SavedSearch) = history.saved.any { it.same(entry) && it.tell } &&
    (history.owner == "guest" || activityChecks?.enabled(history.owner.removePrefix("user:"), "saved") == true)

/** The switch that covers all saved searches of an account is off, so a yes to one of them turns it on. */
internal fun Reader.turnsOnAll() = account.isNotEmpty() && activityChecks?.enabled(account, "saved") == false

/**
 * The person said yes or no to [entry]. A yes also needs the switch that covers all of them. When that was off, the
 * others stay quiet, whatever was chosen for them before.
 */
internal fun Reader.lookFor(history: SearchHistory, entry: SavedSearch, on: Boolean, before: SavedSearch? = entry) {
    if (!history.current(this)) return
    val all = on && turnsOnAll()
    if (history.keep(entry.copy(tell = on), before, alone = all) && all) activityChecks?.configure(account, "saved", true)
}

/**
 * Looks for answers, comments and search results the site never announces. It runs only while the
 * applet is open, and only for what the person turned on.
 */
internal class ActivityChecks(private val reader: Reader, private val context: Context) {
    private val store = context.getSharedPreferences("activity-checks", Context.MODE_PRIVATE)
    private var work: Job? = null
    private var timer: Job? = null
    /** Goes up with every change to what is checked, so the pages that show it read it again. */
    private var revision by mutableIntStateOf(0)
    var notices by mutableStateOf<List<ActivityNotice>>(emptyList())
        private set
    var busy by mutableStateOf(false)
        private set

    /** Every comment by the person with the answers under it, newest answers first. Null until they were read. */
    var answers by mutableStateOf<List<Pair<JSONObject, JSONObject>>?>(null)
        private set
    var comments by mutableStateOf<List<JSONObject>>(emptyList())
        private set
    var failed by mutableStateOf(false)
        private set
    private var answersAt = 0L
    /** Whose checks ran since the applet opened, for those that asked for one look each time. */
    private var opened = ""
    /** Whose the answers and notices on screen are. */
    private var holder = ""
    /** Puts back what was found for one person, once the same one is proven again. */
    private var kept: Pair<String, () -> Unit>? = null
    /** When the person last looked at their replies, in seconds. */
    var seen by mutableLongStateOf(0L)
        private set
    val unseen get() = if (seen == 0L) 0 else answers.orEmpty().count { it.second.optLong("publishedAt") > seen }

    private fun key(owner: String, kind: String) = reader.actions.draftKey(owner, "checks:$kind")
    fun enabled(owner: String, kind: String) = revision >= 0 && store.flag(key(owner, kind))
    fun watching(owner: String) = owner.isNotBlank() && kinds.any { enabled(owner, it) }
    /**
     * How often to look, in minutes. Zero means once, when the applet opens. An earlier version looked every six hours
     * unless told otherwise and never wrote that down, so checks without a stored time go on like that.
     */
    fun minutes(owner: String) = chosen(owner) ?: if (watching(owner)) EARLIER else HOUR
    private fun chosen(owner: String) =
        store.amount(key(owner, "minutes"), -1).takeIf { revision >= 0 && (it == 0 || it in HOUR..24 * HOUR) }
    /** Checks are on, but nothing says how often this person wanted them. */
    fun unsure(owner: String) = watching(owner) && chosen(owner) == null
    fun configure(owner: String, kind: String, on: Boolean) {
        if (owner != reader.account || owner.isBlank()) return
        store.edit().apply {
            // Someone who starts now gets the time that the page shows them.
            if (on && !watching(owner) && chosen(owner) == null) putInt(key(owner, "minutes"), HOUR)
            putBoolean(key(owner, kind), on)
            // What was just asked for is looked up now, not when the others are due.
            if (on) remove(key(owner, "last"))
        }.apply()
        if (on) opened = ""
        revision++
        schedule(owner)
    }
    /** True once, for the first reply of someone who has not turned the check on. */
    fun firstReply(owner: String): Boolean {
        val asked = "asked:" + key(owner, "threads")
        if (owner.isBlank() || enabled(owner, "threads") || store.flag(asked)) return false
        store.edit().putBoolean(asked, true).apply()
        return true
    }
    fun frequency(owner: String, minutes: Int) {
        if (owner != reader.account || owner.isBlank()) return
        store.edit().putInt(key(owner, "minutes"), minutes).apply()
        revision++
        schedule(owner)
    }

    /** The person is looking at their replies now. Returns the moment they last did. */
    fun look(owner: String): Long {
        val before = seen
        if (owner == reader.account && answers != null) {
            seen = System.currentTimeMillis() / 1000
            store.edit().putLong(key(owner, "seen"), seen).apply()
        }
        return before
    }

    fun clear() { notices = emptyList() }
    /** The account is gone for good, so nothing of it waits for it to come back. */
    fun forget() {
        kept = null
        opened = ""
    }
    /**
     * Nobody is proven any more. What was found leaves the screen. It comes back only for the same person, because
     * a check that runs once for each opening would not run again.
     */
    fun revoke() {
        if (holder.isNotEmpty()) {
            val (found, said, told) = Triple(answers, comments, notices)
            val (whose, at, look, bad) = listOf(holder, answersAt, seen, failed)
            kept = holder to {
                answers = found; comments = said; notices = told
                holder = whose as String; answersAt = at as Long; seen = look as Long; failed = bad as Boolean
            }
        }
        holder = ""
        timer?.cancel()
        timer = null
        work?.cancel()
        work = null
        busy = false
        answers = null
        comments = emptyList()
        failed = false
        answersAt = 0
        seen = 0
        clear()
    }

    private fun pause() {
        timer?.cancel()
        timer = null
        work?.cancel()
        work = null
        busy = false
    }

    fun schedule(owner: String) {
        pause()
        kept?.let { (whose, back) -> kept = null; if (whose == owner && owner == reader.account) back() else opened = "" }
        if (!watching(owner)) return
        timer = reader.foreground()?.launch {
            delay(4500)
            if (minutes(owner) == 0) return@launch if (opened != owner) lookAround(owner) else Unit
            while (isActive && owner == reader.account) {
                val interval = minutes(owner) * 60_000L
                val elapsed = System.currentTimeMillis() - store.moment(key(owner, "last"))
                if (elapsed !in 0 until interval) {
                    lookAround(owner)
                    delay(interval)
                } else delay(interval - elapsed)
            }
        }
    }

    /** Reads the newest comments of the person and what was said under them. */
    fun readAnswers(again: Boolean = false) {
        val owner = reader.account.ifEmpty { return }
        val now = android.os.SystemClock.elapsedRealtime()
        if (busy || !again && answers != null && now - answersAt < 60_000) return
        run(owner) { findAnswers(owner) }
    }

    private suspend fun findAnswers(owner: String) {
        val site = reader.siteLists ?: return
        try {
            val page = site.page(owner, "threads", "/threads?id=$owner").items
            check(reader.account == owner)
            // An earlier version kept the moment of its last look under another name.
            if (seen == 0L) seen = store.moment(key(owner, "seen"))
            if (seen == 0L) seen = store.moment(key(owner, "threadsSince"))
            // The first look sets the mark. Nothing before it counts as new.
            if (seen == 0L) {
                seen = System.currentTimeMillis() / 1000
                store.edit().putLong(key(owner, "seen"), seen).apply()
            }
            holder = owner
            comments = page.filter { it.text("author") == owner }
            answers = directReplies(page, owner)
            answersAt = android.os.SystemClock.elapsedRealtime()
            failed = false
        } catch (stopped: CancellationException) { throw stopped }
        catch (_: Exception) { if (reader.account == owner) failed = true }
    }

    private fun lookAround(owner: String) = run(owner) {
        if (enabled(owner, "threads")) findAnswers(owner)
        try {
            if (enabled(owner, "submitted")) onStories(owner)
            if (enabled(owner, "saved")) onSearches(owner)
            check(reader.account == owner)
            store.edit().putLong(key(owner, "last"), System.currentTimeMillis()).apply()
            opened = owner
        } catch (stopped: CancellationException) { throw stopped }
        catch (_: Exception) { }
    }

    /**
     * Shows what was found, newest first. It comes with the note that it was found, so that a later look that fails or
     * is stopped can't lose it.
     */
    private fun publish(owner: String, found: List<ActivityNotice>) {
        if (found.isEmpty() || reader.account != owner) return
        holder = owner
        notices = (found + notices).distinctBy { it.row }.take(30)
    }

    private suspend fun onStories(owner: String) {
        val page = reader.siteLists?.page(owner, "submitted", "/submitted?id=$owner") ?: return
        check(reader.account == owner)
        val place = key(owner, "counts")
        val before = runCatching { JSONObject(store.text(place) ?: "{}") }.getOrDefault(JSONObject())
        val now = JSONObject()
        val found = page.items.mapNotNull { story ->
            val id = story.text("id")
            val comments = count(story.text("comments")).toIntOrNull() ?: 0
            now.put(id, comments)
            val added = comments - before.optInt(id, comments)
            if (added <= 0) null else ActivityNotice("story:$id", story.text("title"), if (added == 1) "1 new comment" else "$added new comments", "Discussion") { reader.item(id) }
        }
        store.edit().putString(place, now.toString()).apply()
        publish(owner, found)
    }

    private suspend fun onSearches(owner: String) {
        val history = SearchHistory.of(context, "user:$owner")
        // An earlier version kept one moment for all rows that look for the same thing.
        for (entry in history.saved) {
            val before = store.moment(key(owner, "seen:" + entry.search.archiveKey))
            if (entry.told == 0L && before > 0) history.found(entry) { it.copy(told = before) }
        }
        if (!history.failed) store.edit().apply { for (entry in history.saved) remove(key(owner, "seen:" + entry.search.archiveKey)) }.apply()
        val watched = history.saved.filter { reader.mayLook(history, it) }
        if (watched.isNotEmpty()) reader.mountArchive()
        for (entry in watched) {
            check(reader.account == owner)
            val search = entry.search
            // It can be deleted or silenced while an earlier one is still being looked up.
            if (!reader.mayLook(history, entry)) continue
            val asked = System.currentTimeMillis() / 1000
            val hits = reader.archivePage(search.copy(sort = "byDate", page = 0), UUID.randomUUID().toString()) { reader.mayLook(history, entry) }
            // Changed or silenced while it was looked up. The next look asks again.
            if (!reader.mayLook(history, entry)) continue
            hits ?: throw LibraryError("Couldn’t check a saved search")
            val since = entry.told
            val added = hits.count { since > 0 && it.optLong("publishedAt") > since }
            val newest = hits.maxOfOrNull { it.optLong("publishedAt") }?.coerceIn(1, asked) ?: asked
            history.found(entry) { now ->
                now.copy(fresh = hits.count { it.optLong("publishedAt") > now.seen }, told = maxOf(newest, now.told))
            }
            if (added > 0) publish(owner, listOf(ActivityNotice("search:" + entry.row, entry.name, if (added == 1) "1 new result" else "$added new results", "Search") {
                if (history.current(reader)) {
                    val row = history.saved.firstOrNull { it.same(entry) }
                    if (row == null) reader.say("“${entry.name}” was changed or deleted since.") else reader.findStories(row.opened)
                }
            }))
            delay(600)
        }
    }

    private fun run(owner: String, task: suspend () -> Unit) {
        if (owner.isBlank() || reader.account != owner || busy) return
        val job = (reader.foreground() ?: return).launch(start = CoroutineStart.LAZY) {
            try { task() } finally {
                if (work === coroutineContext.job) {
                    busy = false
                    work = null
                }
            }
        }
        busy = true
        work = job
        job.start()
    }

    companion object {
        val kinds = listOf("threads", "submitted", "saved")
        private const val HOUR = 60
        private const val EARLIER = 6 * HOUR
    }
}
