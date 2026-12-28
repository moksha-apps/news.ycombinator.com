package applet

import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import computer.nirvana.moksha.sdk.FeedState
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.json.JSONObject
import java.util.UUID

internal data class ActivityNotice(val name: String, val detail: String, val reply: Boolean = false, val open: () -> Unit)

internal fun directReplies(rows: List<JSONObject>, owner: String): List<Pair<JSONObject, JSONObject>> {
    val own = rows.filter { it.text("author") == owner }.associateBy { it.text("id") }
    return rows.mapNotNull { reply ->
        val parent = own[reply.text("parent")] ?: return@mapNotNull null
        if (reply.text("author").isBlank() || reply.text("author") == owner) return@mapNotNull null
        parent to reply
    }.sortedByDescending { it.second.optLong("publishedAt") }
}

internal class ActivityChecks(private val reader: Reader, private val context: Context) {
    private val store = context.getSharedPreferences("activity-checks", Context.MODE_PRIVATE)
    private var work: Job? = null
    private var timer: Job? = null
    var notices by mutableStateOf<List<ActivityNotice>>(emptyList())
        private set
    var status by mutableStateOf("")
        private set
    var busy by mutableStateOf(false)
        private set

    private fun key(owner: String, kind: String) = reader.actions.draftKey(owner, "checks:$kind")
    fun enabled(owner: String, kind: String) = store.getBoolean(key(owner, kind), false)
    fun minutes(owner: String) = store.getInt(key(owner, "minutes"), 360)
    fun configure(owner: String, kind: String, on: Boolean) {
        if (owner != reader.account || owner.isBlank()) return
        store.edit().putBoolean(key(owner, kind), on).apply()
        schedule(owner)
    }
    fun frequency(owner: String, minutes: Int) {
        if (owner != reader.account || owner.isBlank()) return
        store.edit().putInt(key(owner, "minutes"), minutes).apply()
        schedule(owner)
    }

    fun clear() { notices = emptyList() }
    fun revoke() {
        timer?.cancel()
        timer = null
        work?.cancel()
        work = null
        busy = false
        status = ""
        clear()
    }

    fun schedule(owner: String) {
        revoke()
        if (owner.isBlank() || listOf("threads", "submitted", "saved").none { enabled(owner, it) }) return
        timer = reader.foreground()?.launch {
            delay(4500)
            while (isActive && owner == reader.account) {
                val interval = minutes(owner) * 60000L
                val elapsed = System.currentTimeMillis() - store.getLong(key(owner, "last"), 0L)
                if (elapsed !in 0 until interval) {
                    refresh(owner)
                    delay(interval)
                } else delay(interval - elapsed)
            }
        }
    }

    fun refresh(owner: String, showAllReplies: Boolean = false) {
        if (owner.isBlank() || reader.account != owner || busy) return
        val scope = reader.foreground() ?: return
        val site = reader.siteLists ?: return
        val session = reader.library.session
        val job = scope.launch(start = CoroutineStart.LAZY) {
            val now = System.currentTimeMillis()
            val results = mutableListOf<ActivityNotice>()
            val edit = store.edit()
            try {
                if (showAllReplies || enabled(owner, "threads")) {
                    val since = store.getLong(key(owner, "threadsSince"), 0L)
                    val pairs = directReplies(site.page(owner, "threads", "/threads?id=$owner").items, owner)
                    for ((parent, reply) in pairs) {
                        val fresh = since != 0L && reply.optLong("publishedAt") > since
                        if (!showAllReplies && !fresh) continue
                        val heading = parent.text("title").ifBlank { "Reply to your comment" }
                        val detail = parent.text("excerpt").take(100) + "\n" + reply.text("author") + " · " + reply.text("excerpt")
                        results.add(ActivityNotice(if (fresh) "New · $heading" else heading, detail, fresh) { reader.item(reply.text("id")) })
                    }
                    if (!showAllReplies) edit.putLong(key(owner, "threadsSince"), now / 1000)
                }
                if (!showAllReplies && enabled(owner, "submitted")) {
                    val page = site.page(owner, "submitted", "/submitted?id=$owner")
                    val previous = runCatching { JSONObject(store.getString(key(owner, "counts"), "{}").orEmpty()) }.getOrDefault(JSONObject())
                    val counts = JSONObject()
                    for (story in page.items) {
                        val id = story.text("id")
                        val count = count(story.text("comments")).toIntOrNull() ?: 0
                        counts.put(id, count)
                        val added = count - previous.optInt(id, count)
                        if (added > 0) results.add(ActivityNotice(story.text("title"), "$added new comments") { reader.item(id) })
                    }
                    edit.putString(key(owner, "counts"), counts.toString())
                }
                if (!showAllReplies && enabled(owner, "saved")) {
                    val saved = SearchHistory(context, "user:$owner").saved
                    if (saved.isNotEmpty()) reader.mountArchive()
                    for (search in saved) {
                        ensureActive()
                        check(reader.account == owner)
                        val token = search.copy(sort = "byDate", page = 0).requestKey(UUID.randomUUID().toString())
                        val response = withTimeoutOrNull(15000) {
                            session.readerRows("search", "search_hits", token, search.size + 1).use { stream ->
                                stream.states.first { it is FeedState.Failed || it is FeedState.Rows && it.complete && it.total == it.items.size }
                            }
                        }
                        if (response !is FeedState.Rows || response.cached || response.items.firstOrNull()?.value?.has("meta") != true)
                            throw LibraryError("Couldn’t check a saved search")
                        val sinceKey = key(owner, "seen:" + search.archiveKey)
                        val since = store.getLong(sinceKey, 0)
                        val found = response.items.count { row ->
                            val hit = row.value.optJSONObject("story") ?: row.value.optJSONObject("comment")
                            since > 0 && (hit?.optLong("publishedAt") ?: 0) > since
                        }
                        if (found > 0) results.add(ActivityNotice(search.query, "$found new matches on the first page") {
                            reader.search = search.copy(sort = "byDate", page = 0)
                            reader.tab("@search")
                        })
                        edit.putLong(sinceKey, now / 1000)
                        delay(600)
                    }
                }
                ensureActive()
                check(reader.account == owner)
                if (!showAllReplies) edit.putLong(key(owner, "last"), now).apply()
                notices = if (showAllReplies) results else (results + notices).distinctBy { it.name to it.detail }.take(60)
                status = when {
                    notices.isNotEmpty() -> "Latest activity"
                    showAllReplies -> "No direct replies on the latest page"
                    else -> "No changes since the previous check"
                }
            } catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) {
                if (reader.account == owner) status = "Couldn’t finish checking. Try again."
            } finally {
                if (work === coroutineContext.job) {
                    busy = false
                    work = null
                }
            }
        }
        busy = true
        status = "Checking activity…"
        work = job
        job.start()
    }
}

@Composable
internal fun ReaderChecks(reader: Reader, settings: Boolean) {
    val owner = reader.account
    if (owner.isBlank()) return
    val checks = reader.activityChecks ?: return
    var revision by remember(owner) { mutableIntStateOf(0) }
    Group(if (settings) "Activity checks" else "Replies and updates") {
        if (settings) {
            Label("Checks run on this phone while the applet is open. The first check sets a baseline. Updates cover the latest page of each list.",
                Modifier.padding(Gutter), size = 14, color = muted)
            for ((key, label) in listOf("threads" to "Replies to me", "submitted" to "Comments on my stories", "saved" to "Saved searches")) {
                val enabled = remember(owner, revision, key) { checks.enabled(owner, key) }
                Entry(label, if (enabled) "On" else "Off") { checks.configure(owner, key, !enabled); revision++ }
            }
            val interval = remember(owner, revision) { checks.minutes(owner) }
            Entry("Frequency", "Every ${interval / 60} hours") {
                checks.frequency(owner, when (interval) { 120 -> 360; 360 -> 720; else -> 120 })
                revision++
            }
        } else {
            Entry("My comments and replies", arrow = true) { checks.refresh(owner, true) }
            if (checks.notices.isNotEmpty()) Entry("Dismiss activity") { checks.clear() }
        }
        if (!checks.busy && listOf("threads", "submitted", "saved").any { checks.enabled(owner, it) })
            Entry("Check for updates") { checks.refresh(owner) }
        if (checks.status.isNotBlank()) Label(checks.status, Modifier.padding(Gutter), color = muted)
        if (!settings) for (item in checks.notices) Entry(item.name, item.detail, arrow = true, action = item.open)
    }
}
