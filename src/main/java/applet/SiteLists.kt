package applet

import android.content.SharedPreferences
import androidx.compose.runtime.*
import computer.nirvana.moksha.sdk.FeedState
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

internal data class ListBatch(val next: String, val items: List<JSONObject>)

/** How far a copy of someone's lists has come. */
internal data class Bringing(val stage: Stage, val added: Int = 0, val here: Int = 0, val failed: Int = 0, val reason: String = "") {
    enum class Stage { RUNNING, DONE, STOPPED, FAILED }
}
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
    fun options(owner: String, list: String, folder: String, auto: Boolean) {
        if (owner.isBlank() || reader.account != owner || busy) return
        val prefix = key(owner, list)
        val edit = store.edit().putString("$prefix.folder", folder).putBoolean("$prefix.auto", auto)
        if (destination(owner, list) != folder) edit.remove(prefix)
        edit.apply()
    }

    suspend fun page(owner: String, source: String, path: String): ListBatch {
        val session = reader.library.session
        check(reader.account == owner && session.verifyAccount("primary") && reader.account == owner)
        val token = JSONArray(listOf(owner, source, path, UUID.randomUUID().toString())).toString()
        val response = withTimeoutOrNull(20000) {
            session.readerRows("primary", "library_source", token, 101).use { stream ->
                stream.states.first { it is FeedState.Failed || it is FeedState.Rows && it.complete && it.items.size == it.total }
            }
        } ?: throw LibraryError("Hacker News took too long to answer.")
        if (response !is FeedState.Rows || response.cached || reader.account != owner) throw LibraryError("Check this list on Hacker News.")
        val header = response.items.first().value
        val items = response.items.drop(1).map { it.value }
        check(header.optInt("expected", -1) == items.size)
        return ListBatch(header.text("next"), items)
    }

    fun onLaunch(owner: String) {
        if (owner.isBlank() || owner == lastOwner) return
        lastOwner = owner
        val sources = listOf("favorites", "upvoted").filter { automatic(owner, it) }
        if (sources.isNotEmpty()) start(owner, sources, launch = true)
    }

    /** The category that arrivals go to, made when there is none yet. */
    private suspend fun arrivals(choice: String): Set<String> {
        val library = reader.library
        if (choice.isEmpty()) return emptySet()
        library.folders.find { if (choice == ARRIVALS) it.text("name").equals(ARRIVALS_NAME, true) else it.text("id") == choice }
            ?.let { return setOf(it.text("id")) }
        if (choice == ARRIVALS) return setOf(library.folder(null, ARRIVALS_NAME, hues[1].stored))
        // The chosen category is gone. The stories still belong in the saved list.
        return emptySet()
    }

    fun start(owner: String, sources: List<String>, launch: Boolean = false) {
        val scope = reader.foreground() ?: return
        if (busy || reader.account != owner || owner.isBlank()) return
        val library = reader.library
        val job = scope.launch(start = CoroutineStart.LAZY) {
            var added = 0
            var here = 0
            var failed = 0
            fun tell(stage: Bringing.Stage, reason: String = "") {
                if (!launch && reader.account == owner && running === coroutineContext.job)
                    progress = Bringing(stage, added, here, failed, reason)
            }
            try {
                tell(Bringing.Stage.RUNNING)
                if (launch) delay(1800)
                library.load()
                for (source in sources) {
                    val prefix = key(owner, source)
                    var folder: Set<String>? = null
                    val first = "/$source?id=$owner"
                    var path = if (launch) first else store.getString(prefix, first) ?: first
                    // A finished list is not read again when the other one stopped half way.
                    if (!launch && path == FINISHED) continue
                    val visited = mutableSetOf<String>()
                    do {
                        ensureActive()
                        check(reader.account == owner && visited.add(path))
                        if (!launch) store.edit().putString(prefix, path).apply()
                        val batch = page(owner, source, path)
                        for (story in batch.items) {
                            ensureActive()
                            check(reader.account == owner)
                            if (story.text("id") in library.ids) here++
                            else try {
                                val into = folder ?: arrivals(destination(owner, source)).also { folder = it }
                                library.save(story, null, "", into, refreshAfter = false)
                                added++
                            } catch (cancel: CancellationException) { throw cancel }
                            catch (_: Exception) { failed++ }
                            tell(Bringing.Stage.RUNNING)
                        }
                        ensureActive()
                        if (launch) break
                        path = batch.next
                        store.edit().putString(prefix, path.ifEmpty { FINISHED }).apply()
                        if (path.isNotEmpty()) delay(900)
                    } while (path.isNotEmpty())
                }
                if (!launch) store.edit().apply { sources.forEach { remove(key(owner, it)) } }.apply()
                tell(Bringing.Stage.DONE)
                if (!launch) reader.say("Added ${grouped(added)}." + (if (here > 0) " ${grouped(here)} ${if (here == 1) "was" else "were"} already here." else "") +
                    if (failed > 0) " ${grouped(failed)} couldn’t be saved." else "", "See them") { reader.open("@saved/all") }
            } catch (e: CancellationException) {
                tell(Bringing.Stage.STOPPED)
                throw e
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
