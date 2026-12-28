package applet

import androidx.compose.runtime.*
import computer.nirvana.moksha.sdk.FeedState
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.json.JSONArray
import org.json.JSONObject

/** The signed-in person's own profile and settings, and the newest comment of whoever is on screen. */
internal class People(private val reader: Reader) {
    var mine by mutableStateOf<JSONObject?>(null)
        private set
    var failed by mutableStateOf(false)
        private set
    private var readAt = 0L
    private var work: Job? = null

    /** One of the settings the site keeps, or null when its form does not offer it. */
    fun setting(name: String): String? = mine?.optJSONObject("own")?.takeIf { it.has(name) }?.text(name)

    fun revoke() {
        work?.cancel()
        work = null
        mine = null
        failed = false
        readAt = 0
    }

    /** Reads the person's own profile, unless it was read a moment ago. */
    fun read(again: Boolean = false) {
        val owner = reader.account.ifEmpty { return }
        val now = android.os.SystemClock.elapsedRealtime()
        if (work?.isActive == true || !again && mine != null && now - readAt < 60_000) return
        failed = false
        work = reader.foreground()?.launch {
            try { mine = profile(owner); readAt = now }
            catch (stopped: CancellationException) { throw stopped }
            catch (_: Exception) { failed = true }
        }
    }

    suspend fun latest(name: String): JSONObject? = ask("latest", name).firstOrNull()

    private suspend fun profile(owner: String): JSONObject {
        check(reader.account == owner && reader.library.session.verifyAccount("primary") && reader.account == owner)
        val value = ask("profile", owner).single()
        check(reader.account == owner && value.text("name") == owner)
        return value
    }

    /** One item with its words, from a page that shows it was read as [owner]. Null when that failed. */
    internal suspend fun item(owner: String, id: String): JSONObject? = quietly(8000) { ask("item", id, owner).singleOrNull() }

    /** Whether the open page can be left without losing words typed there. Null when it does not say, which is no yes. */
    internal suspend fun formClean(): Boolean? = quietly(2000) { ask("form", "").single().getBoolean("clean") }

    private suspend fun <T> quietly(wait: Long, read: suspend () -> T): T? = withTimeoutOrNull(wait) {
        try { read() }
        catch (stopped: CancellationException) { throw stopped }
        catch (_: Exception) { null }
    }

    internal suspend fun ask(part: String, name: String, owner: String = ""): List<JSONObject> {
        val token = JSONArray(listOf(part, name, UUID.randomUUID().toString(), owner)).toString()
        val answer = withTimeoutOrNull(20_000) {
            reader.library.session.readerRows("primary", "person_source", token, 2).use { stream ->
                stream.states.first { it is FeedState.Failed || it is FeedState.Rows && it.complete && it.items.size == it.total }
            }
        }
        check(answer is FeedState.Rows && !answer.cached)
        return answer.items.map { it.value }
    }
}
