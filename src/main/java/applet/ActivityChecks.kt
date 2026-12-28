package applet

import android.content.Context
import androidx.compose.runtime.*
import kotlinx.coroutines.*
import org.json.JSONObject
import java.util.UUID

/** Something new on the person's own stories or saved searches. */
internal data class ActivityNotice(val name: String, val detail: String, val symbol: String, val open: () -> Unit)

internal fun directReplies(rows: List<JSONObject>, owner: String): List<Pair<JSONObject, JSONObject>> {
    val own = rows.filter { it.text("author") == owner }.associateBy { it.text("id") }
    return rows.mapNotNull { reply ->
        val parent = own[reply.text("parent")] ?: return@mapNotNull null
        if (reply.text("author").isBlank() || reply.text("author") == owner) return@mapNotNull null
        parent to reply
    }.sortedByDescending { it.second.optLong("publishedAt") }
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
    /** When the person last looked at their replies, in seconds. */
    var seen by mutableLongStateOf(0L)
        private set
    val unseen get() = if (seen == 0L) 0 else answers.orEmpty().count { it.second.optLong("publishedAt") > seen }

    private fun key(owner: String, kind: String) = reader.actions.draftKey(owner, "checks:$kind")
    fun enabled(owner: String, kind: String) = revision >= 0 && store.getBoolean(key(owner, kind), false)
    fun watching(owner: String) = owner.isNotBlank() && kinds.any { enabled(owner, it) }
    /** How often to look, in minutes. Zero means once, when the applet opens. */
    fun minutes(owner: String): Int {
        val stored = if (revision < 0) 60 else store.getInt(key(owner, "minutes"), 60)
        return if (stored == 0) 0 else if (stored <= 60) 60 else 240
    }
    fun configure(owner: String, kind: String, on: Boolean) {
        if (owner != reader.account || owner.isBlank()) return
        store.edit().putBoolean(key(owner, kind), on).apply()
        revision++
        schedule(owner)
    }
    /** True once, for the first reply of someone who has not turned the check on. */
    fun firstReply(owner: String): Boolean {
        val asked = "asked:" + key(owner, "threads")
        if (owner.isBlank() || enabled(owner, "threads") || store.getBoolean(asked, false)) return false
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
    fun revoke() {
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
        if (!watching(owner)) return
        timer = reader.foreground()?.launch {
            delay(4500)
            if (minutes(owner) == 0) return@launch lookAround(owner)
            while (isActive && owner == reader.account) {
                val interval = minutes(owner) * 60_000L
                val elapsed = System.currentTimeMillis() - store.getLong(key(owner, "last"), 0L)
                // What an earlier start found is gone with it, so the first look of a start always happens.
                if (answers == null || elapsed !in 0 until interval) {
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
            if (seen == 0L) seen = store.getLong(key(owner, "seen"), 0L)
            // The first look sets the mark. Nothing before it counts as new.
            if (seen == 0L) {
                seen = System.currentTimeMillis() / 1000
                store.edit().putLong(key(owner, "seen"), seen).apply()
            }
            comments = page.filter { it.text("author") == owner }
            answers = directReplies(page, owner)
            answersAt = android.os.SystemClock.elapsedRealtime()
            failed = false
        } catch (stopped: CancellationException) { throw stopped }
        catch (_: Exception) { if (reader.account == owner) failed = true }
    }

    private fun lookAround(owner: String) = run(owner) {
        if (enabled(owner, "threads")) findAnswers(owner)
        val found = mutableListOf<ActivityNotice>()
        try {
            if (enabled(owner, "submitted")) found += onStories(owner)
            if (enabled(owner, "saved")) found += onSearches(owner)
            check(reader.account == owner)
            store.edit().putLong(key(owner, "last"), System.currentTimeMillis()).apply()
        } catch (stopped: CancellationException) { throw stopped }
        catch (_: Exception) { }
        if (reader.account == owner) notices = (found + notices).distinctBy { it.name }.take(30)
    }

    private suspend fun onStories(owner: String): List<ActivityNotice> {
        val page = reader.siteLists?.page(owner, "submitted", "/submitted?id=$owner") ?: return emptyList()
        val place = key(owner, "counts")
        val before = runCatching { JSONObject(store.getString(place, "{}").orEmpty()) }.getOrDefault(JSONObject())
        val now = JSONObject()
        val found = page.items.mapNotNull { story ->
            val id = story.text("id")
            val comments = count(story.text("comments")).toIntOrNull() ?: 0
            now.put(id, comments)
            val added = comments - before.optInt(id, comments)
            if (added <= 0) null else ActivityNotice(story.text("title"), if (added == 1) "1 new comment" else "$added new comments", "Discussion") { reader.item(id) }
        }
        store.edit().putString(place, now.toString()).apply()
        return found
    }

    private suspend fun onSearches(owner: String): List<ActivityNotice> {
        val history = SearchHistory.of(context, "user:$owner")
        val watched = history.saved.filter { it.tell }
        if (watched.isNotEmpty()) reader.mountArchive()
        val found = mutableListOf<ActivityNotice>()
        for (entry in watched) {
            check(reader.account == owner)
            val search = entry.search
            val hits = reader.archivePage(search.copy(sort = "byDate", page = 0), UUID.randomUUID().toString())
                ?: throw LibraryError("Couldn’t check a saved search")
            val place = key(owner, "seen:" + search.archiveKey)
            val since = store.getLong(place, 0)
            val added = hits.count { since > 0 && it.optLong("publishedAt") > since }
            history.saved.firstOrNull { it.search == search }?.let { now ->
                history.keep(now.copy(fresh = hits.count { it.optLong("publishedAt") > now.seen }), now)
            }
            if (added > 0) found += ActivityNotice(entry.name, if (added == 1) "1 new result" else "$added new results", "Search") {
                reader.search = search.copy(sort = "byDate", page = 0)
                reader.tab("@search")
            }
            store.edit().putLong(place, System.currentTimeMillis() / 1000).apply()
            delay(600)
        }
        return found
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

    companion object { val kinds = listOf("threads", "submitted", "saved") }
}
