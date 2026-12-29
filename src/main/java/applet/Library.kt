package applet

import android.net.Uri
import androidx.compose.runtime.*
import computer.nirvana.moksha.client.Codec
import computer.nirvana.moksha.sdk.Session
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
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
    SAVED("Newest saved"), OLDEST("Oldest saved"), PUBLISHED("Newest story"), POINTS("Most points"), AUTHOR("Author A to Z")
}

/** Kinds of saved posts. A bookmark keeps no kind of its own, so the title and the link tell. */
internal enum class SavedKind(val label: String) {
    ANY("Any type"), LINK("Links"), ASK("Ask HN"), SHOW("Show HN"), COMMENT("Comments");

    fun matches(snapshot: JSONObject): Boolean {
        val title = snapshot.text("title")
        val comment = snapshot.optBoolean("comment")
        return when (this) {
            ANY -> true
            COMMENT -> comment
            ASK -> !comment && title.startsWith("Ask HN", true)
            SHOW -> !comment && title.startsWith("Show HN", true)
            LINK -> !comment && snapshot.text("articleUrl").isNotEmpty() && !title.startsWith("Show HN", true)
        }
    }
}

/** What one list of saved stories shows. [folder] is "all", "unfiled" or a category. */
internal data class Ask(val folder: String = "all", val query: String = "", val order: LibraryOrder = LibraryOrder.SAVED,
                        val kind: SavedKind = SavedKind.ANY, val notes: Boolean = false) {
    val narrowed get() = kind != SavedKind.ANY || notes
    fun accepts(row: JSONObject) = (!notes || row.savedNote().isNotBlank()) && kind.matches(row.getJSONObject("snapshot"))
}

// Keep only ranking metadata while scanning the local index. Never hold all private notes in memory.
internal class SavedRank(row: JSONObject) {
    val id = row.getString("itemId")
    private val saved = row.optLong("savedAtMs")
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
            LibraryOrder.OLDEST -> compareBy { it.saved }
            LibraryOrder.PUBLISHED -> compareByDescending { it.published }
            LibraryOrder.POINTS -> compareByDescending { it.points }
            LibraryOrder.AUTHOR -> compareBy { it.author }
            LibraryOrder.SAVED -> error("Use the service order")
        }
    }
}

// Keep the first page of each order during a single pass over the local
// service. The other entries retain just their sort keys, never their notes.
internal class SavedIndex(val folder: String, val query: String, val kind: SavedKind = SavedKind.ANY, val notes: Boolean = false) {
    private class Item(val rank: SavedRank, val position: Int, val record: JSONObject)
    private val keys = ArrayList<SavedRank>()
    private val newest = LinkedHashMap<String, JSONObject>()
    val size get() = keys.size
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
        if (newest.size < 20) newest[item.rank.id] = row
        for (page in pages.values) {
            if (page.size == 20 && page.comparator().compare(item, page.peek()) <= 0) continue
            page.add(item)
            if (page.size > 20) page.remove()
        }
    }

    // The service already gives the newest first.
    fun ordered(order: LibraryOrder) = (if (order == LibraryOrder.SAVED) keys else keys.sortedWith(SavedRank.orderBy(order))).map { it.id }
    fun firstPage(order: LibraryOrder): Map<String, JSONObject> = if (order == LibraryOrder.SAVED) newest else pages.getValue(order).associate { it.rank.id to it.record }
}

// Import one record at a time without copying the entire library on every write.
// Hand callers an immutable snapshot so selection and confirmation use stable IDs.
internal class SavedIds {
    private var values by mutableStateOf(mutableStateSetOf<String>(), referentialEqualityPolicy())
    val snapshot: Set<String> get() = values.toSet()

    /** Asks about one story without copying the rest. */
    operator fun contains(id: String) = id in values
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
        private set
    private val savedIds = SavedIds()
    val ids: Set<String> get() = savedIds.snapshot
    fun has(id: String) = id in savedIds
    /** The rows of [ask], or null until the first of them are read. */
    var entries by mutableStateOf<List<JSONObject>?>(null)
        private set
    var after by mutableStateOf("")
        private set
    internal var ask by mutableStateOf(Ask())
        private set
    /** How many rows a narrowed or sorted list has. Null when nobody counted. */
    var found by mutableStateOf<Int?>(null)
        private set
    /** Grows with every change, so a list on screen knows to read again. */
    var changes by mutableIntStateOf(0)
        private set
    private var ranking = emptyList<String>()
    private var index by mutableStateOf<SavedIndex?>(null)
    internal val cachedPages get() = if (index == null) 0 else 1

    internal fun forgetIndex() { index = null }
    private var counts by mutableStateOf(JSONObject())
    /** Grows with every change to anything saved. It belongs to [folders] and the counts, which came in the same answer. */
    private var revision = 0L
    /** False until the service has answered once. */
    var known by mutableStateOf(false)
        private set

    fun count(folder: String) = counts.optInt(folder, folders.find { it.text("id") == folder }?.optInt("count") ?: 0)
    fun names(ids: Set<String>) = folders.filter { it.text("id") in ids }.map { it.text("name") }

    private suspend fun request(method: String, path: String, body: JSONObject? = null, optional: Boolean = false): JSONObject? {
        // Invalidate even if the service applies a change but the reply is lost.
        if (method != "GET") forgetIndex()
        val args = JSONObject().put("method", method).put("path", BASE + path).put("body", body)
        val reply = session.call("library", "request", args, Json, Json, 30000)
        val status = reply.getInt("status")
        if (optional && status == 404) return null
        if (status !in 200..299) throw LibraryError(when (status) {
            400 -> "Check the name, categories or note."
            409 -> "This changed a moment ago. Open it again before editing."
            else -> "Couldn’t reach your saved stories. Try again."
        }, status)
        return reply.optJSONObject("body")
    }

    private suspend fun refresh() {
        if (!ready) {
            request("PUT", "", JSONObject().put("label", "Hacker News"))
            ready = true
        }
        val result = requireNotNull(request("GET", ""))
        revision = result.getJSONObject("namespace").getLong("revision")
        folders = result.getJSONArray("folders").objects()
        counts = result.getJSONObject("counts")
        known = true
    }

    private suspend fun changed() {
        refresh()
        changes++
    }

    /** Reads the counts again after many saves that did not, and tells the lists. */
    suspend fun reload() {
        load()
        changes++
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

    /**
     * Reads [next], or the page after what is shown with [append]. Reading the same list again keeps
     * its rows and its length on screen until the new ones are there.
     */
    internal suspend fun list(next: Ask = ask, append: Boolean = false) {
        val clean = next.copy(query = next.query.trim())
        val again = clean == ask
        if (!again) {
            ask = clean
            entries = null
            after = ""
            found = null
        }
        gate.withLock { if (clean == ask) read(clean, append && again, if (again) entries.orEmpty().size.coerceIn(20, 200) else 20) }
    }

    private suspend fun read(ask: Ask, append: Boolean, wanted: Int) {
        suspend fun readPage(cursor: String, limit: Int): JSONObject {
            val url = Uri.Builder().appendQueryParameter("limit", limit.toString())
            if (ask.folder != "all") url.appendQueryParameter("folder", ask.folder)
            if (ask.query.isNotEmpty()) url.appendQueryParameter("q", ask.query)
            if (cursor.isNotEmpty()) url.appendQueryParameter("after", cursor)
            return requireNotNull(request("GET", "/bookmarks?" + url.build().encodedQuery))
        }
        val rows = mutableListOf<JSONObject>()
        var cursor = if (append) after else ""
        var total: Int? = null
        if (ask.order == LibraryOrder.SAVED && !ask.narrowed) {
            ranking = emptyList()
            do {
                val page = readPage(cursor, 20)
                rows += page.getJSONArray("bookmarks").objects()
                cursor = page.text("next")
            } while (!append && cursor.isNotEmpty() && rows.size < wanted)
            if (!append && cursor.isEmpty()) total = rows.size
        } else {
            var buffer = emptyMap<String, JSONObject>()
            if (!append) {
                val cached = index?.takeIf { it.folder == ask.folder && it.query == ask.query && it.kind == ask.kind && it.notes == ask.notes }
                val build = cached ?: SavedIndex(ask.folder, ask.query, ask.kind, ask.notes)
                if (cached == null) {
                    do {
                        val page = readPage(cursor, 100)
                        if (ask != this.ask) return
                        withContext(Dispatchers.Default) {
                            page.getJSONArray("bookmarks").objects().filter(ask::accepts).forEach(build::add)
                        }
                        val following = page.text("next")
                        check(following.isEmpty() || following != cursor)
                        cursor = following
                    } while (cursor.isNotEmpty())
                    index = build
                }
                buffer = build.firstPage(ask.order)
                ranking = withContext(Dispatchers.Default) { build.ordered(ask.order) }
            }
            total = ranking.size
            val start = if (append) after.toIntOrNull() ?: return else 0
            val end = minOf(start + if (append) 20 else wanted, ranking.size)
            for (id in ranking.subList(start, end)) {
                if (ask != this.ask) return
                (buffer[id] ?: request("GET", "/bookmarks/" + Uri.encode(id), optional = true))?.let(rows::add)
            }
            cursor = if (end == ranking.size) "" else end.toString()
        }
        if (ask != this.ask) return
        entries = if (append) (entries.orEmpty() + rows).distinctBy { it.text("itemId") } else rows
        after = cursor
        if (!append) found = total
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
                throw LibraryError("You already have “$clean”. Pick another name.")
        }
        val id = old?.getString("id") ?: UUID.randomUUID().toString()
        when {
            old == null -> request("POST", path, JSONObject().put("name", clean).put("color", color).put("id", id))
            name == null -> request("DELETE", path + "/" + Uri.encode(old.getString("id")) + "?revision=" + old.getLong("revision"))
            else -> request("PUT", path + "/" + Uri.encode(old.getString("id")), JSONObject()
                .put("name", clean).put("color", color).put("revision", old.getLong("revision")))
        }
        changed()
        id
    }

    /** Puts the categories in the order of [ids]. */
    suspend fun arrange(ids: List<String>) = gate.withLock {
        val known = folders.map { it.getString("id") }
        val order = ids.filter { it in known }.let { it + (known - it.toSet()) }
        if (order != known) {
            request("POST", "/folder-order", JSONObject().put("folderIds", JSONArray(order)))
            changed()
        }
    }

    suspend fun bulk(items: Set<String>, add: Set<String> = emptySet(), detach: Set<String> = emptySet(), delete: Boolean = false) = gate.withLock {
        require(items.size in 1..100 && items.all { it in ids })
        require(if (delete) add.isEmpty() && detach.isEmpty() else add.isNotEmpty() || detach.isNotEmpty())
        val operation = JSONObject().put("itemIds", JSONArray(items.toList()))
        if (add.isNotEmpty()) operation.put("addFolderIds", JSONArray(add.toList()))
        if (detach.isNotEmpty()) operation.put("removeFolderIds", JSONArray(detach.toList()))
        if (delete) operation.put("remove", true)
        request("POST", "/bookmarks/batch", operation)
        if (delete) savedIds.removeAll(items)
        changed()
    }

    private suspend fun contents(folder: String): Set<String> {
        val items = mutableSetOf<String>()
        forEachPage(folder) { page -> page.mapTo(items) { it.getString("itemId") } }
        return items
    }

    /** Deletes a category and gives back what undoes it. */
    suspend fun discard(folder: JSONObject): suspend () -> Unit {
        val id = folder.getString("id")
        val items = contents(id)
        val place = folders.map { it.getString("id") }
        folder(folder, null)
        return {
            val new = folder(null, folder.text("name"), folder.text("color"))
            items.filter { it in ids }.chunked(100).forEach { bulk(it.toSet(), add = setOf(new)) }
            arrange(place.map { if (it == id) new else it })
        }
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
        contents(from).chunked(100).forEach { bulk(it.toSet(), add = setOf(to), detach = setOf(from)) }
    }

    /** Everything saved, counted at one [revision]. */
    class Stock(val revision: Long, val stories: Int, val folders: Int)

    suspend fun stock(): Stock = gate.withLock {
        refresh()
        Stock(revision, count("all"), folders.size)
    }

    /** Deletes everything if it is still what [stock] counted. False when it changed since, and then nothing goes. */
    suspend fun clearLibrary(stock: Stock): Boolean = gate.withLock {
        try { request("DELETE", "?revision=${stock.revision}") }
        catch (error: LibraryError) { if (error.status == 409) return@withLock false else throw error }
        ready = false
        indexed = false
        savedIds.clear()
        entries = null
        folders = emptyList()
        ask = Ask()
        after = ""
        found = null
        changed()
        true
    }

    /** Deletes these exact revisions. Gives back the ones that changed since they were read, as they are now. */
    suspend fun removeAll(entries: Collection<JSONObject>): List<JSONObject> = gate.withLock {
        val newer = mutableListOf<JSONObject>()
        try {
            for (entry in entries) {
                val id = entry.getString("itemId")
                val path = "/bookmarks/" + Uri.encode(id)
                try { request("DELETE", path + "?revision=" + entry.getLong("revision"), optional = true) }
                catch (error: LibraryError) {
                    if (error.status != 409) throw error
                    val now = request("GET", path, optional = true)
                    if (now != null) { newer += now; continue }
                }
                savedIds.remove(id)
            }
        } finally { withContext(NonCancellable) { changed() } }
        newer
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
            .put("publishedAt", story.optLong("publishedAt")).put("score", story.text("score"))
            .put("comment", story.optBoolean("comment")).put("job", story.jobRow)
            .put("title", story.getString("title")).put("comments", story.text("comments"))
            .put("text", story.optJSONArray("text")?.takeIf { it.toString().toByteArray().size <= TEXT_LIMIT })
            .put("truncated", (story.optJSONArray("text")?.toString()?.toByteArray()?.size ?: 0) > TEXT_LIMIT).put("capturedAtMs", System.currentTimeMillis())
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
        if (refreshAfter) changed()
    }

    /** Puts a removed story back as it was, in the categories that still exist. */
    suspend fun restore(entry: JSONObject) {
        val valid = folders.map { it.text("id") }.toSet()
        save(entry.story(), null, entry.savedNote(), entry.folderIds().intersect(valid), entry)
    }

    /** How much the saved stories, notes and categories take, before the database's own overhead. */
    suspend fun bytes(): Long {
        var total = JSONArray(folders).toString().toByteArray().size.toLong()
        forEachPage { records -> total += withContext(Dispatchers.Default) { records.sumOf { it.toString().toByteArray().size.toLong() } } }
        return total
    }
}

fun JSONObject.folderIds() = optJSONArray("folderIds")?.strings()?.toSet().orEmpty()
fun JSONObject.story(): JSONObject {
    val snapshot = getJSONObject("snapshot")
    require(snapshot.text("kind") == "hn.story" && snapshot.optInt("v") == 1 && snapshot.text("itemId") == text("itemId"))
    val story = JSONObject(snapshot.toString()).put("id", getString("itemId"))
    story.remove("longNote")
    // An earlier version kept an unknown number of comments as an empty text. That says nothing about the story.
    if (story.text("comments").isBlank()) story.remove("comments")
    // An earlier version did not write down that a story is a job. A job found by the search can have points and a name.
    if (!snapshot.has("job") && !snapshot.optBoolean("comment") && !story.jobRow) story.put("maybeJob", true)
    // Snapshots keep the link but not its domain.
    if (story.text("domain").isEmpty()) runCatching { java.net.URI(story.text("articleUrl")).host }.getOrNull()
        ?.let { story.put("domain", it.removePrefix("www.")) }
    return story
}

class LibraryError(message: String, val status: Int = 0) : Exception(message)

internal const val NOTE_LIMIT = 1000
/** The service takes 32 KB for one story. The note and the facts need some of it. */
private const val TEXT_LIMIT = 20000

internal fun JSONObject.savedNote(): String =
    optJSONObject("snapshot")?.text("longNote")?.takeIf { it.isNotEmpty() } ?: text("note")

private fun String.utf8Prefix(limit: Int): String {
    val bytes = toByteArray()
    if (bytes.size <= limit) return this
    var end = limit
    while (end > 0 && (bytes[end].toInt() and 0xc0) == 0x80) end--
    return String(bytes, 0, end, Charsets.UTF_8)
}
