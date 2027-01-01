package applet

import android.content.SharedPreferences
import androidx.compose.runtime.*
import org.json.JSONObject

internal enum class Mute(val label: String) { AUTHOR("Person"), DOMAIN("Domain"), TITLE("Title word") }

internal class Reading(private val store: SharedPreferences) {
    var dim by mutableStateOf(store.flag("dimRead", true))
    var showReplies by mutableStateOf(store.flag("replyCount", true))
    var external by mutableStateOf(store.flag("external"))
    var readerFirst by mutableStateOf(store.flag("first"))
    var articleReader by mutableStateOf(store.flag("articleReader"))
    var showSource by mutableStateOf(store.flag("source", true))
    var prompt by mutableStateOf(store.flag("prompt"))
    var defaultFolder by mutableStateOf(store.text("defaultFolder").orEmpty())
    private val history = mutableStateMapOf<String, Int>()
    private val mutedValues = mutableStateMapOf<Mute, Set<String>>()
    private val order = linkedSetOf<String>()

    init {
        for (entry in store.text("recentStories").orEmpty().split(',')) {
            val value = entry.substringAfter(':').toIntOrNull() ?: continue
            val id = entry.substringBefore(':')
            order.add(id)
            history[id] = value
        }
        for (key in Mute.entries) {
            mutedValues[key] = store.names(key.name)
            // The next word muted writes over this, so what can't be read keeps a copy.
            store.all[key.name]?.takeIf { it !is Set<*> }?.let { store.edit().putString(key.name + ":unread", it.toString()).apply() }
        }
    }

    fun persist() {
        store.edit().putBoolean("dimRead", dim).putBoolean("replyCount", showReplies)
            .putBoolean("external", external).putBoolean("first", readerFirst)
            .putBoolean("articleReader", articleReader)
            .putBoolean("source", showSource).putBoolean("prompt", prompt)
            .putString("defaultFolder", defaultFolder).apply()
    }

    fun muted(kind: Mute) = mutedValues[kind].orEmpty()

    fun mute(kind: Mute, input: String, remove: Boolean = false) {
        val text = input.trim().lowercase()
        if (text.isEmpty() || text.length > 253) return
        val values = if (remove) muted(kind) - text else muted(kind) + text
        mutedValues[kind] = values
        store.edit().putStringSet(kind.name, values).apply()
    }

    fun accepts(row: JSONObject): Boolean {
        if (row.text("author").ifEmpty { row.text("submitter") }.lowercase() in muted(Mute.AUTHOR)) return false
        val domain = row.text("domain").substringBefore('/').lowercase()
        if (domain in muted(Mute.DOMAIN)) return false
        return muted(Mute.TITLE).none { row.text("title").contains(it, ignoreCase = true) }
    }

    fun clearHistory() {
        order.clear()
        history.clear()
        val editor = store.edit().remove("recentStories").remove("folded")
        for (key in store.all.keys) if (key.startsWith("visited:") || key.startsWith("folds:")) editor.remove(key)
        editor.apply()
    }

    fun seen(id: String) = history.containsKey(id)
    fun newCount(story: JSONObject): Int {
        if (!showReplies) return 0
        val before = history[story.text("id")] ?: return 0
        return ((count(story.text("comments")).toIntOrNull() ?: 0) - before).coerceAtLeast(0)
    }

    /** The comments folded in each thread. They stay on this phone. */
    fun folds(thread: String) = store.text("folds:$thread").orEmpty().split(',').filter { it.isNotEmpty() }
    fun fold(thread: String, ids: Set<String>) {
        val order = store.text("folded").orEmpty().split(',').filter { it.isNotEmpty() && it != thread }
        val edit = store.edit()
        if (ids.isEmpty()) edit.remove("folds:$thread").putString("folded", order.joinToString(","))
        else {
            for (old in order.dropLast(99)) edit.remove("folds:$old")
            edit.putString("folds:$thread", ids.take(400).joinToString(","))
                .putString("folded", (order.takeLast(99) + thread).joinToString(","))
        }
        edit.apply()
    }

    fun lastVisit(id: String): Long = store.moment("visited:$id")
    fun mark(story: JSONObject, now: Long = System.currentTimeMillis() / 1000) {
        val id = story.text("id")
        if (id.isEmpty()) return
        val current = count(story.text("comments")).toIntOrNull() ?: history[id] ?: 0
        val edit = store.edit().putLong("visited:$id", now)
        history[id] = current
        order.remove(id)
        order.add(id)
        if (order.size > 500) {
            val oldest = order.first()
            order.remove(oldest)
            history.remove(oldest)
            edit.remove("visited:$oldest")
        }
        edit.putString("recentStories", order.joinToString(",") { it + ":" + history[it] }).apply()
    }
}
