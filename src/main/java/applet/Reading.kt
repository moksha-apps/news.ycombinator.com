package applet

import android.content.SharedPreferences
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import org.json.JSONObject

internal enum class Mute(val label: String) { AUTHOR("Person"), DOMAIN("Domain"), TITLE("Title word") }

internal class Reading(private val store: SharedPreferences) {
    var dim by mutableStateOf(store.getBoolean("dimRead", true))
    var showReplies by mutableStateOf(store.getBoolean("replyCount", true))
    var external by mutableStateOf(store.getBoolean("external", false))
    var readerFirst by mutableStateOf(store.getBoolean("first", false))
    var showSource by mutableStateOf(store.getBoolean("source", true))
    var prompt by mutableStateOf(store.getBoolean("prompt", false))
    var defaultFolder by mutableStateOf(store.getString("defaultFolder", "").orEmpty())
    private val history = mutableStateMapOf<String, Int>()
    private val mutedValues = mutableStateMapOf<Mute, Set<String>>()
    private val order = linkedSetOf<String>()

    init {
        for (entry in store.getString("recentStories", "").orEmpty().split(',')) {
            val value = entry.substringAfter(':').toIntOrNull() ?: continue
            val id = entry.substringBefore(':')
            order.add(id)
            history[id] = value
        }
        for (key in Mute.entries) mutedValues[key] = store.getStringSet(key.name, emptySet()).orEmpty().toSet()
    }

    fun persist() {
        store.edit().putBoolean("dimRead", dim).putBoolean("replyCount", showReplies)
            .putBoolean("external", external).putBoolean("first", readerFirst)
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
    fun folds(thread: String) = store.getString("folds:$thread", "").orEmpty().split(',').filter { it.isNotEmpty() }
    fun fold(thread: String, ids: Set<String>) {
        val order = store.getString("folded", "").orEmpty().split(',').filter { it.isNotEmpty() && it != thread }
        val edit = store.edit()
        if (ids.isEmpty()) edit.remove("folds:$thread").putString("folded", order.joinToString(","))
        else {
            for (old in order.dropLast(99)) edit.remove("folds:$old")
            edit.putString("folds:$thread", ids.take(400).joinToString(","))
                .putString("folded", (order.takeLast(99) + thread).joinToString(","))
        }
        edit.apply()
    }

    fun lastVisit(id: String): Long = store.getLong("visited:$id", 0)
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

@Composable
internal fun ReadingPreferences(settings: Reading, library: Library) {
    @Composable fun toggle(label: String, state: Boolean, change: (Boolean) -> Unit) {
        Entry(label, if (state) "On" else "Off") { change(!state); settings.persist() }
    }
    Group("Reading") {
        toggle("Dim read titles", settings.dim) { settings.dim = it }
        toggle("New comment counts", settings.showReplies) { settings.showReplies = it }
        toggle("Open links in the system browser", settings.external) { settings.external = it }
        toggle("Read text posts first", settings.readerFirst) { settings.readerFirst = it }
        toggle("Show story context over links", settings.showSource) { settings.showSource = it }
        var clearing by remember { mutableStateOf(false) }
        if (!clearing) Entry("Clear reading history") { clearing = true }
        else {
            Entry("Clear read marks and reply counts", tint = accent) { settings.clearHistory(); clearing = false }
            Entry("Cancel") { clearing = false }
        }
    }
    Group("Save privately") {
        toggle("Ask for a folder and note", settings.prompt) { settings.prompt = it }
        val favorite = library.folders.find { it.text("id") == settings.defaultFolder }
        var expanded by remember { mutableStateOf(false) }
        Entry("Default folder", favorite?.text("name") ?: "Unfiled") { expanded = !expanded }
        if (expanded) {
            fun choose(id: String) { settings.defaultFolder = id; settings.persist(); expanded = false }
            Entry("Unfiled", chosen = favorite == null) { choose("") }
            for (folder in library.folders) Entry(folder.text("name"), chosen = favorite == folder) { choose(folder.text("id")) }
        }
    }
    Group("Muted on this device") {
        var kind by remember { mutableStateOf(Mute.AUTHOR) }
        var text by remember { mutableStateOf("") }
        Segments(Mute.entries.map { it.label }, kind.label) { label ->
            kind = Mute.entries.first { it.label == label }
            text = ""
        }
        Input(text, kind.label, Modifier.fillMaxWidth().padding(horizontal = Gutter)) { text = it.take(253) }
        Entry("Mute", tint = accent) { settings.mute(kind, text); text = "" }
        for (word in settings.muted(kind).sorted()) Entry(word, "Unmute") { settings.mute(kind, word, true) }
    }
}
