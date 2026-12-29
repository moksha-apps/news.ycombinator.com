package applet

import android.content.SharedPreferences
import androidx.compose.runtime.*
import computer.nirvana.moksha.sdk.FeedState
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * One page of a list. [newest] is the highest item number on it, or empty when a row has none, and [whole] says that
 * there are rows and every one could be read.
 */
internal data class ListBatch(val next: String, val items: List<JSONObject>, val newest: String, val whole: Boolean) {
    /** Whether everything after item [before] is on this page. The site lists the newest first. */
    fun covers(before: java.math.BigInteger) =
        whole && (next.isEmpty() || items.any { row -> row.text("id").toBigIntegerOrNull()?.let { it <= before } == true })
}

/** How far a copy of someone's lists has come. */
internal data class Bringing(val stage: Stage, val added: Int = 0, val here: Int = 0, val failed: Int = 0, val reason: String = "") {
    /** PARTLY is the end of the lists with stories that could not be saved. NOWHERE means that their category is gone. */
    enum class Stage { RUNNING, DONE, PARTLY, STOPPED, FAILED, NOWHERE }
}
/** The category that someone chose for the copies is gone. Another place is theirs to choose. */
private class Nowhere : Exception()

/** Stands for a category that is made when the first story arrives. */
internal const val ARRIVALS = "new"
private const val ARRIVALS_NAME = "From Hacker News"

internal class SiteLists(private val reader: Reader, private val store: SharedPreferences) {
    private var running: Job? = null
    private var lastOwner = ""
    /** The copy that someone asked for. Null when there is none to show. */
    var progress by mutableStateOf<Bringing?>(null)
        private set
    var busy by mutableStateOf(false)
        private set

    fun stop() { running?.cancel() }
    fun forget() { if (!busy) progress = null }
    fun revoke() {
        stop()
        running = null
        busy = false
        progress = null
    }

    private fun key(owner: String, list: String) = reader.actions.draftKey(owner, "list:$list")
    fun destination(owner: String, list: String) = store.getString(key(owner, list) + ".folder", "").orEmpty()
    fun automatic(owner: String, list: String) = store.getBoolean(key(owner, list) + ".auto", false)
    fun resume(owner: String, list: String) = store.contains(key(owner, list))
    /** Stories of a list that could not be saved yet. */
    private fun missing(owner: String, list: String) = store.getStringSet(key(owner, list) + ".missing", null).orEmpty().toSet()
    fun unsaved(owner: String, lists: List<String>) = lists.flatMap { missing(owner, it) }.toSet().size
    private var askedAt = 0L
    fun options(owner: String, list: String, folder: String, auto: Boolean) {
        if (owner.isBlank() || reader.account != owner || busy) return
        val prefix = key(owner, list)
        val edit = store.edit().putString("$prefix.folder", folder).putBoolean("$prefix.auto", auto)
        if (destination(owner, list) != folder) edit.remove(prefix).remove("$prefix.missing")
        edit.apply()
    }

    suspend fun page(owner: String, source: String, path: String): ListBatch {
        val session = reader.library.session
        check(reader.account == owner && session.verifyAccount("primary") && reader.account == owner)
        val batch = fetch(owner, source, path) ?: throw LibraryError("Hacker News took too long to answer.")
        if (reader.account != owner) throw LibraryError("Check this list on Hacker News.")
        return batch.second
    }

    private suspend fun fetch(owner: String, source: String, path: String): Pair<JSONObject, ListBatch>? {
        val token = JSONArray(listOf(owner, source, path, UUID.randomUUID().toString())).toString()
        val response = withTimeoutOrNull(20000) {
            reader.library.session.readerRows("primary", "library_source", token, 101).use { stream ->
                stream.states.first { it is FeedState.Failed || it is FeedState.Rows && it.complete && it.items.size == it.total }
            }
        } ?: return null
        if (response !is FeedState.Rows || response.cached) throw LibraryError("Check this list on Hacker News.")
        val header = response.items.first().value
        val items = response.items.drop(1).map { it.value }
        check(header.optInt("expected", -1) == items.size)
        return header to ListBatch(header.text("next"), items, header.text("newest"), header.optBoolean("whole"))
    }

    private fun mayBe(owner: String) = reader.account.isEmpty() || reader.account == owner

    /** Reads beside the open page and leaves it alone. Null means that there was no answer within [wait]. */
    private suspend fun <T> beside(owner: String, wait: Long, read: suspend () -> T): T? {
        if (!validUser(owner) || !mayBe(owner)) return null
        val answer = withTimeoutOrNull(wait) {
            try { read() }
            catch (stopped: CancellationException) { throw stopped }
            catch (_: Exception) { null }
        }
        return answer.takeIf { mayBe(owner) }
    }

    /**
     * The first page of a list of [owner]'s. The page that is read has to show that name itself, so this also works
     * while the open page names nobody, as the submit pages do.
     */
    suspend fun proof(owner: String, source: String, wait: Long = 8000): ListBatch? =
        beside(owner, wait) { fetch(owner, source, "/$source?id=$owner")?.second }

    /** Whether the site's submit form says that it is [owner]'s. Null when it can't be read. */
    suspend fun formNamed(owner: String): Boolean? = beside(owner, 5000) { fetch(owner, "submit", "/submit")?.first?.optBoolean("named") }

    fun onLaunch(owner: String) {
        if (owner.isBlank() || owner == lastOwner) return
        lastOwner = owner
        val sources = listOf("favorites", "upvoted").filter { automatic(owner, it) }
        if (sources.isNotEmpty()) start(owner, sources, launch = true)
    }

    /** The category that arrivals go to, made when there is none yet. Throws [Nowhere] when the chosen one is gone. */
    private suspend fun arrivals(choice: String): Set<String> {
        val library = reader.library
        if (choice.isEmpty()) return emptySet()
        library.folders.find { if (choice == ARRIVALS) it.text("name").equals(ARRIVALS_NAME, true) else it.text("id") == choice }
            ?.let { return setOf(it.text("id")) }
        if (choice == ARRIVALS) return setOf(library.folder(null, ARRIVALS_NAME, hues[1].stored))
        throw Nowhere()
    }

    fun start(owner: String, sources: List<String>, launch: Boolean = false) {
        val scope = reader.foreground() ?: return
        if (busy || reader.account != owner || owner.isBlank()) return
        val library = reader.library
        val job = scope.launch(start = CoroutineStart.LAZY) {
            var added = 0
            var here = 0
            fun tell(stage: Bringing.Stage, reason: String = "") {
                if (!launch && reader.account == owner && running === coroutineContext.job)
                    progress = Bringing(stage, added, here, unsaved(owner, sources), reason)
            }
            try {
                tell(Bringing.Stage.RUNNING)
                if (launch) delay(1800)
                library.load()
                // Nothing is read for a category that is gone.
                for (source in sources) destination(owner, source).let { if (it != ARRIVALS) arrivals(it) }
                for (source in sources) {
                    val prefix = key(owner, source)
                    var folder: Set<String>? = null
                    val first = "/$source?id=$owner"
                    var path = if (launch) first else store.getString(prefix, first) ?: first
                    // A finished list is not read again when the other one stopped half way.
                    val left = missing(owner, source).toMutableSet()
                    if (!launch && path == FINISHED) { if (left.isEmpty()) continue else path = first }
                    val fromStart = path == first
                    val visited = mutableSetOf<String>()
                    val failed = mutableSetOf<String>()
                    fun keepLeft() { store.edit().putStringSet("$prefix.missing", left.toSet()).apply() }
                    // The stored place stays at the first page with a story that could not be saved.
                    var whole = true
                    do {
                        ensureActive()
                        check(reader.account == owner && visited.add(path))
                        if (!launch && whole) store.edit().putString(prefix, path).apply()
                        // The same pause before every page, also between the two lists and after a stop.
                        val now = android.os.SystemClock.elapsedRealtime()
                        if (askedAt > 0) delay((askedAt + 900 - now).coerceIn(0, 900))
                        askedAt = android.os.SystemClock.elapsedRealtime()
                        val batch = page(owner, source, path)
                        askedAt = android.os.SystemClock.elapsedRealtime()
                        for (story in batch.items) {
                            ensureActive()
                            check(reader.account == owner)
                            val id = story.text("id")
                            if (id in library.ids) { here++; if (left.remove(id)) keepLeft() }
                            else try {
                                val into = folder?.takeIf { it.all { id -> library.folders.any { known -> known.text("id") == id } } } ?: arrivals(destination(owner, source)).also { folder = it }
                                library.save(story, null, "", into, refreshAfter = false)
                                added++
                                if (left.remove(id)) keepLeft()
                            } catch (cancel: CancellationException) { throw cancel }
                            catch (gone: Nowhere) { throw gone }
                            catch (_: Exception) { failed += id; whole = false; if (left.add(id)) keepLeft() }
                            tell(Bringing.Stage.RUNNING)
                        }
                        ensureActive()
                        if (launch) break
                        path = batch.next
                        if (whole) store.edit().putString(prefix, path.ifEmpty { FINISHED }).apply()
                    } while (path.isNotEmpty())
                    // A story that failed before and was not seen now has left the list, or sits on a page before
                    // the one this began with. Only a reading from the first page can tell.
                    if (!launch && left.any { it !in failed }) {
                        if (fromStart) { left.retainAll(failed); keepLeft() } else store.edit().putString(prefix, first).apply()
                    }
                }
                val done = launch || unsaved(owner, sources) == 0
                if (!launch && done) store.edit().apply { sources.forEach { remove(key(owner, it)); remove(key(owner, it) + ".missing") } }.apply()
                tell(if (done) Bringing.Stage.DONE else Bringing.Stage.PARTLY)
                if (!launch && done) reader.say("Added ${grouped(added)}." + (if (here > 0) " ${grouped(here)} ${if (here == 1) "was" else "were"} already here." else ""), "See them") { reader.open("@saved/all") }
            } catch (e: CancellationException) {
                tell(Bringing.Stage.STOPPED)
                throw e
            } catch (_: Nowhere) {
                tell(Bringing.Stage.NOWHERE)
                if (launch) reader.say("New stories weren’t copied. The category you chose for them is gone.", "Choose another") { reader.open("@saved-import") }
            } catch (e: Exception) {
                tell(Bringing.Stage.FAILED, (e as? LibraryError)?.message.orEmpty())
            } finally {
                if (running === coroutineContext.job) {
                    busy = false
                    running = null
                }
                if (added > 0) withContext(NonCancellable) { runCatching { library.reload() } }
            }
        }
        running = job
        busy = true
        job.start()
    }

    private companion object { const val FINISHED = "done" }
}
