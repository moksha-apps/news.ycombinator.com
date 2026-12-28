package applet

import android.content.SharedPreferences
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import computer.nirvana.moksha.sdk.FeedState
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

internal data class ListBatch(val next: String, val items: List<JSONObject>)

internal class SiteLists(private val reader: Reader, private val store: SharedPreferences) {
    private var running: Job? = null
    private var lastOwner = ""
    var status by mutableStateOf("")
        private set
    var busy by mutableStateOf(false)
        private set

    fun stop() { running?.cancel() }
    fun revoke() {
        stop()
        running = null
        busy = false
        status = ""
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
        } ?: throw LibraryError("Timed out. Resume to try this page again.")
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

    fun start(owner: String, sources: List<String>, launch: Boolean = false) {
        val scope = reader.foreground() ?: return
        if (busy || reader.account != owner || owner.isBlank()) return
        val library = reader.library
        val job = scope.launch(start = CoroutineStart.LAZY) {
            var added = 0
            var duplicates = 0
            var failed = 0
            fun progress(message: String) {
                if (reader.account == owner && running === coroutineContext.job)
                    status = "$message · $added added · $duplicates already saved · $failed failed"
            }
            try {
                progress("Checking lists")
                if (launch) delay(1800)
                library.load()
                for (source in sources) {
                    val prefix = key(owner, source)
                    val folder = destination(owner, source)
                    if (folder.isNotEmpty() && library.folders.none { it.text("id") == folder })
                        throw LibraryError("Choose a new import folder.")
                    val first = "/$source?id=$owner"
                    var path = if (launch) first else store.getString(prefix, first) ?: first
                    val visited = mutableSetOf<String>()
                    do {
                        ensureActive()
                        check(reader.account == owner && visited.add(path))
                        if (!launch) store.edit().putString(prefix, path).apply()
                        val batch = page(owner, source, path)
                        for (story in batch.items) {
                            ensureActive()
                            check(reader.account == owner)
                            if (story.text("id") in library.ids) duplicates++
                            else try {
                                library.save(story, null, "", if (folder.isEmpty()) emptySet() else setOf(folder), refreshAfter = false)
                                added++
                            } catch (cancel: CancellationException) { throw cancel }
                            catch (_: Exception) { failed++ }
                            progress("Importing $source")
                        }
                        ensureActive()
                        if (launch) break
                        path = batch.next
                        if (path.isEmpty()) store.edit().remove(prefix).apply()
                        else { store.edit().putString(prefix, path).apply(); delay(900) }
                    } while (path.isNotEmpty())
                }
                library.load()
                progress(if (launch) "Checked latest items" else "Import finished")
            } catch (e: CancellationException) {
                progress("Stopped. Completed saves are kept")
                throw e
            } catch (e: Exception) {
                progress((e as? LibraryError)?.message ?: "Import paused. Check the account and try again")
            } finally {
                if (running === coroutineContext.job) {
                    busy = false
                    running = null
                }
            }
        }
        running = job
        busy = true
        job.start()
    }
}

@Composable
internal fun ImportLists(reader: Reader) {
    val owner = reader.account
    val lists = reader.siteLists ?: return
    if (owner.isBlank()) return
    var menu by remember(owner) { mutableStateOf("") }
    var revision by remember { mutableIntStateOf(0) }
    Group("Copy from Hacker News") {
        Label("Saved is shared on this phone, even after sign-out. Importing never changes the website. Existing saves and notes are kept.",
            Modifier.padding(Gutter), size = 14, color = muted)
        if (lists.status.isNotEmpty()) Label(lists.status, Modifier.padding(Gutter))
        if (lists.busy) Entry("Stop import") { lists.stop() }
        else {
            Entry("Public favorites", arrow = true) { menu = "favorites" }
            Entry("Private upvotes", arrow = true) { menu = "upvoted" }
        }
    }
    Sheet(menu.takeIf { it.isNotEmpty() }, { menu = "" }) { list ->
        val current = remember(owner, list, revision) { lists.destination(owner, list) }
        val auto = remember(owner, list, revision) { lists.automatic(owner, list) }
        SheetTitle(if (list == "upvoted") "Copy private upvotes" else "Copy public favorites",
            "Choose a folder. Copies remain in Saved when you sign out.")
        Entry("Check first page on launch", if (auto) "On" else "Off") {
            lists.options(owner, list, current, !auto)
            revision++
        }
        Entry("Unfiled", chosen = current.isEmpty()) { lists.options(owner, list, "", auto); revision++ }
        for (folder in reader.library.folders) {
            val id = folder.text("id")
            Entry(folder.text("name"), chosen = current == id) { lists.options(owner, list, id, auto); revision++ }
        }
        Entry(if (lists.resume(owner, list)) "Resume import" else "Import stories", tint = accent) {
            menu = ""
            lists.start(owner, listOf(list))
        }
    }
}
