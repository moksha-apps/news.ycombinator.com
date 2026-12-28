package applet

import android.net.Uri
import androidx.compose.runtime.*
import computer.nirvana.moksha.client.Codec
import computer.nirvana.moksha.sdk.Session
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import java.util.PriorityQueue

internal object Json : Codec<JSONObject> {
    override fun encode(value: JSONObject) = value.toString()
    override fun decode(json: String) = JSONObject(json)
}

private const val BASE = "/v1/namespaces/hn"
private fun JSONArray.objects() = List(length()) { getJSONObject(it) }
private fun JSONArray.strings() = List(length()) { getString(it) }

internal enum class LibraryOrder(val label: String) {
    SAVED("Save date"), PUBLISHED("Story date"), POINTS("Points"), AUTHOR("Author")
}

// Keep only ranking metadata while scanning the local index. Never hold all private notes in memory.
internal class SavedRank(row: JSONObject) {
    val id = row.getString("itemId")
    private val published: Long
    private val points: Int
    private val author: String
    init {
        val story = row.getJSONObject("snapshot")
        published = story.optLong("publishedAt")
        points = count(story.text("score")).toIntOrNull() ?: -1
        author = story.text("submitter").lowercase().ifEmpty { "\uffff" }
    }
    companion object {
        fun orderBy(order: LibraryOrder): Comparator<SavedRank> = when (order) {
            LibraryOrder.PUBLISHED -> compareByDescending { it.published }
            LibraryOrder.POINTS -> compareByDescending { it.points }
            LibraryOrder.AUTHOR -> compareBy { it.author }
            LibraryOrder.SAVED -> error("Use the service order")
        }
    }
}

// Keep the first page of each order during a single pass over the local
// service. The other entries retain just their sort keys, never their notes.
internal class SavedIndex(val folder: String, val query: String) {
    private class Item(val rank: SavedRank, val position: Int, val record: JSONObject)
    private val keys = ArrayList<SavedRank>()
    private val pages = LibraryOrder.entries.filter { it != LibraryOrder.SAVED }.associateWith { order ->
        val compare = SavedRank.orderBy(order)
        PriorityQueue<Item>(21) { a, b ->
            val byKey = compare.compare(b.rank, a.rank)
            if (byKey != 0) byKey else b.position.compareTo(a.position)
        }
    }

    fun add(row: JSONObject) {
        val item = Item(SavedRank(row), keys.size, row)
        keys.add(item.rank)
        for (page in pages.values) {
            if (page.size == 20 && page.comparator().compare(item, page.peek()) <= 0) continue
            page.add(item)
            if (page.size > 20) page.remove()
        }
    }

    fun ordered(order: LibraryOrder) = keys.sortedWith(SavedRank.orderBy(order)).map { it.id }
    fun firstPage(order: LibraryOrder) = pages.getValue(order).associate { it.rank.id to it.record }
}

// Import one record at a time without copying the entire library on every write.
// Hand callers an immutable snapshot so selection and confirmation use stable IDs.
internal class SavedIds {
    private var values by mutableStateOf(mutableStateSetOf<String>(), referentialEqualityPolicy())
    val snapshot: Set<String> get() = values.toSet()

    fun replace(items: Set<String>) {
        values = mutableStateSetOf<String>().apply { addAll(items) }
    }
    fun add(id: String) { values.add(id) }
    fun remove(id: String) { values.remove(id) }
    fun removeAll(items: Set<String>) { values.removeAll(items) }
    fun clear() { values.clear() }
}

class Library {
    lateinit var session: Session
    private val gate = Mutex()
    private var ready = false
    private var indexed = false
    var folders by mutableStateOf<List<JSONObject>>(emptyList())
    private val savedIds = SavedIds()
    val ids: Set<String> get() = savedIds.snapshot
    var entries by mutableStateOf<List<JSONObject>>(emptyList())
    var after by mutableStateOf("")
    internal var order by mutableStateOf(LibraryOrder.SAVED)
    private var ranking = emptyList<String>()
    private var index by mutableStateOf<SavedIndex?>(null)
    internal val cachedPages get() = if (index == null) 0 else 1

    internal fun forgetIndex() { index = null }
    var filter by mutableStateOf("all")
    var query by mutableStateOf("")
    var removed by mutableStateOf<JSONObject?>(null)
    var counts by mutableStateOf(JSONObject())

    private suspend fun request(method: String, path: String, body: JSONObject? = null, optional: Boolean = false): JSONObject? {
        // Invalidate even if the service applies a change but the reply is lost.
        if (method != "GET") forgetIndex()
        val args = JSONObject().put("method", method).put("path", BASE + path).put("body", body)
        val reply = session.call("library", "request", args, Json, Json, 30000)
        val status = reply.getInt("status")
        if (optional && status == 404) return null
        if (status !in 200..299) throw LibraryError(when (status) {
            400 -> "Check the name, folders or note."
            409 -> "This entry changed or the name is taken. Reload before editing."
            else -> "Couldn’t open this record. Try again."
        })
        return reply.optJSONObject("body")
    }

    private suspend fun refresh() {
        if (!ready) {
            request("PUT", "", JSONObject().put("label", "Hacker News"))
            ready = true
        }
        val result = requireNotNull(request("GET", ""))
        folders = result.getJSONArray("folders").objects()
        counts = result.getJSONObject("counts")
        if (filter !in listOf("all", "unfiled") && folders.none { it.text("id") == filter }) filter = "all"
    }

    suspend fun load() = gate.withLock {
        refresh()
        // This install is the sole writer. Save and remove update ids under the same lock.
        if (indexed && counts.getInt("all") == ids.size) return@withLock
        forgetIndex()
        val seen = mutableSetOf<String>()
        var cursor = ""
        do {
            val page = requireNotNull(request("GET", "/bookmark-ids?limit=500" +
                if (cursor.isEmpty()) "" else "&after=" + Uri.encode(cursor)))
            seen.addAll(page.getJSONArray("itemIds").strings())
            val next = page.text("next")
            check(next.isEmpty() || next > cursor)
            cursor = next
        } while (cursor.isNotEmpty() && seen.size < 50000)
        savedIds.replace(seen)
        indexed = true
    }

    suspend fun list(append: Boolean = false) = gate.withLock {
        val selected = filter
        val text = query
        val sort = order
        fun current() = selected == filter && text == query && sort == order
        suspend fun readPage(cursor: String, limit: Int): JSONObject {
            val url = Uri.Builder().appendQueryParameter("limit", limit.toString())
            if (selected != "all") url.appendQueryParameter("folder", selected)
            if (text.isNotBlank()) url.appendQueryParameter("q", text.trim())
            if (cursor.isNotEmpty()) url.appendQueryParameter("after", cursor)
            return requireNotNull(request("GET", "/bookmarks?" + url.build().encodedQuery))
        }
        val rows: List<JSONObject>
        val next: String
        if (sort == LibraryOrder.SAVED) {
            ranking = emptyList()
            val page = readPage(if (append) after else "", 20)
            rows = page.getJSONArray("bookmarks").objects()
            next = page.text("next")
        } else {
            var buffer = emptyMap<String, JSONObject>()
            if (!append) {
                val normalized = text.trim()
                val cached = index?.takeIf { it.folder == selected && it.query == normalized }
                val build = cached ?: SavedIndex(selected, normalized)
                if (cached == null) {
                    var cursor = ""
                    do {
                        val page = readPage(cursor, 100)
                        if (!current()) return@withLock
                        withContext(Dispatchers.Default) {
                            page.getJSONArray("bookmarks").objects().forEach(build::add)
                        }
                        val following = page.text("next")
                        check(following.isEmpty() || following != cursor)
                        cursor = following
                    } while (cursor.isNotEmpty())
                    index = build
                }
                buffer = build.firstPage(sort)
                ranking = withContext(Dispatchers.Default) { build.ordered(sort) }
            }
            val start = if (append) after.toIntOrNull() ?: return@withLock else 0
            val end = minOf(start + 20, ranking.size)
            rows = ranking.subList(start, end).mapNotNull { id ->
                if (!current()) return@withLock
                buffer[id] ?: request("GET", "/bookmarks/" + Uri.encode(id), optional = true)
            }
            next = if (end == ranking.size) "" else end.toString()
        }
        if (!current()) return@withLock
        entries = if (append) (entries + rows).distinctBy { it.text("itemId") } else rows
        after = next
    }

    suspend fun find(id: String) = gate.withLock {
        request("GET", "/bookmarks/" + Uri.encode(id), optional = true)
    }

    suspend fun folder(old: JSONObject?, name: String?, color: String = old?.text("color").orEmpty()) = gate.withLock {
        val path = "/folders"
        val clean = name?.trim()?.replace(Regex("\\s+"), " ")
        if (clean != null) {
            if (clean.isBlank() || clean.codePointCount(0, clean.length) > 80)
                throw LibraryError("Choose a name between 1 and 80 characters.")
            if (folders.any { it.text("id") != old?.text("id") && it.text("name").equals(clean, ignoreCase = true) })
                throw LibraryError("A folder already has this name.")
        }
        val id = old?.getString("id") ?: UUID.randomUUID().toString()
        when {
            old == null -> request("POST", path, JSONObject().put("name", clean).put("color", color).put("id", id))
            name == null -> request("DELETE", path + "/" + Uri.encode(old.getString("id")) + "?revision=" + old.getLong("revision"))
            else -> request("PUT", path + "/" + Uri.encode(old.getString("id")), JSONObject()
                .put("name", clean).put("color", color).put("revision", old.getLong("revision")))
        }
        refresh()
        id
    }

    suspend fun reorder(folder: JSONObject, step: Int) = gate.withLock {
        val order = folders.map { it.getString("id") }.toMutableList()
        val from = order.indexOf(folder.getString("id"))
        if (from !in order.indices || from + step !in order.indices) return@withLock
        order.add(from + step, order.removeAt(from))
        request("POST", "/folder-order", JSONObject().put("folderIds", JSONArray(order)))
        refresh()
    }

    suspend fun bulk(items: Set<String>, add: String? = null, detach: String? = null, delete: Boolean = false) = gate.withLock {
        require(items.size in 1..100 && items.all { it in ids })
        require(if (delete) add == null && detach == null else add != null || detach != null)
        val operation = JSONObject().put("itemIds", JSONArray(items.toList()))
        if (add != null) operation.put("addFolderIds", JSONArray(listOf(add)))
        if (detach != null) operation.put("removeFolderIds", JSONArray(listOf(detach)))
        if (delete) operation.put("remove", true)
        request("POST", "/bookmarks/batch", operation)
        if (delete) savedIds.removeAll(items)
        removed = null
        refresh()
    }

    suspend fun forEachPage(folder: String? = null, consume: suspend (List<JSONObject>) -> Unit) {
        var cursor = ""
        do {
            val url = Uri.Builder().appendQueryParameter("limit", "100")
            if (folder != null) url.appendQueryParameter("folder", folder)
            if (cursor.isNotEmpty()) url.appendQueryParameter("after", cursor)
            val page = gate.withLock { requireNotNull(request("GET", "/bookmarks?" + url.build().encodedQuery)) }
            val next = page.text("next")
            check(next.isEmpty() || next != cursor)
            consume(page.getJSONArray("bookmarks").objects())
            cursor = next
        } while (cursor.isNotEmpty())
    }

    suspend fun moveContents(from: String, to: String) {
        require(from != to)
        val selected = mutableSetOf<String>()
        forEachPage(from) { page -> page.mapTo(selected) { it.getString("itemId") } }
        selected.chunked(100).forEach { bulk(it.toSet(), add = to, detach = from) }
    }

    suspend fun clearLibrary() = gate.withLock {
        val library = requireNotNull(request("GET", ""))
        val revision = library.getJSONObject("namespace").getLong("revision")
        request("DELETE", "?revision=$revision")
        ready = false
        indexed = false
        savedIds.clear()
        entries = emptyList()
        folders = emptyList()
        removed = null
        filter = "all"
        query = ""
        after = ""
        refresh()
    }

    suspend fun remove(entry: JSONObject) = gate.withLock {
        val id = entry.getString("itemId")
        request("DELETE", "/bookmarks/" + Uri.encode(id) + "?revision=" + entry.getLong("revision"))
        savedIds.remove(id)
        removed = entry
        refresh()
    }

    suspend fun save(story: JSONObject, previous: JSONObject?, note: String, folderIds: Set<String>,
                     restore: JSONObject? = null, savedAt: Long? = restore?.getLong("savedAtMs"),
                     refreshAfter: Boolean = true) = gate.withLock {
        val id = story.getString("id")
        require(id.matches(Regex("[1-9][0-9]{0,19}")))
        val discussion = "https://news.ycombinator.com/item?id=" + id
        val snapshot = restore?.getJSONObject("snapshot") ?: previous?.getJSONObject("snapshot") ?: JSONObject()
            .put("kind", "hn.story").put("v", 1).put("itemId", id).put("discussionUrl", discussion)
            .put("articleUrl", story.opt("articleUrl") ?: JSONObject.NULL).put("submitter", story.opt("submitter") ?: JSONObject.NULL)
            .put("publishedAt", story.optLong("publishedAt")).put("score", story.text("score")).put("comment", story.optBoolean("comment"))
            .put("title", story.getString("title")).put("truncated", false).put("capturedAtMs", System.currentTimeMillis())
        val length = note.codePointCount(0, note.length)
        if (length > NOTE_LIMIT) throw LibraryError("Shorten your note to $NOTE_LIMIT characters.")
        // Older records use the service note field. Keep larger notes in the same atomic snapshot.
        val extended = length > 280
        val updated = JSONObject(snapshot.toString()).put("longNote", if (extended) note else null)
        val metadata = listOf("title", "submitter", "articleUrl").joinToString(" ") { updated.text(it) }
        val searchable = if (extended) "$note $metadata" else metadata
        val body = JSONObject().put("url", discussion).put("snapshot", updated)
            .put("searchText", searchable.utf8Prefix(4096))
            .put("folderIds", JSONArray(folderIds.toList())).put("note", if (extended) "" else note)
            .put("revision", previous?.getLong("revision") ?: JSONObject.NULL)
        if (savedAt != null) body.put("savedAtMs", savedAt)
        request("PUT", "/bookmarks/" + id, body)
        savedIds.add(id)
        removed = null
        if (refreshAfter) refresh()
    }

    suspend fun undo() {
        val old = removed ?: return
        val valid = folders.map { it.text("id") }.toSet()
        save(old.story(), null, old.savedNote(), old.folderIds().intersect(valid), old)
    }
}

fun JSONObject.folderIds() = optJSONArray("folderIds")?.strings()?.toSet().orEmpty()
fun JSONObject.story(): JSONObject {
    val snapshot = getJSONObject("snapshot")
    require(snapshot.text("kind") == "hn.story" && snapshot.optInt("v") == 1 && snapshot.text("itemId") == text("itemId"))
    val story = JSONObject(snapshot.toString()).put("id", getString("itemId"))
    story.remove("longNote")
    // Snapshots keep the link but not its domain.
    if (story.text("domain").isEmpty()) runCatching { java.net.URI(story.text("articleUrl")).host }.getOrNull()
        ?.let { story.put("domain", it.removePrefix("www.")) }
    return story
}

class LibraryError(message: String) : Exception(message)

internal const val NOTE_LIMIT = 1000

internal fun JSONObject.savedNote(): String =
    optJSONObject("snapshot")?.text("longNote")?.takeIf { it.isNotEmpty() } ?: text("note")

private fun String.utf8Prefix(limit: Int): String {
    val bytes = toByteArray()
    if (bytes.size <= limit) return this
    var end = limit
    while (end > 0 && (bytes[end].toInt() and 0xc0) == 0x80) end--
    return String(bytes, 0, end, Charsets.UTF_8)
}
