package applet

import androidx.compose.runtime.*
import java.util.UUID
import kotlinx.coroutines.*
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

    /** Points of the first leaders by name, as their profiles showed them, and when the first of these was read. */
    val top = mutableStateMapOf<String, Int>()
    var topAt by mutableLongStateOf(0L)
        private set
    private var topRead = 0L
    /** The last reading was refused. */
    var topRefused by mutableStateOf(false)
        private set
    private var topWait = 0L

    /**
     * Reads the points of a few people one after another. The first one that fails ends it, for the site may be busy, and
     * nothing is asked again for a while, however often the list is opened.
     */
    suspend fun points(names: List<String>) {
        if (topRefused && android.os.SystemClock.elapsedRealtime() < topWait) return
        topRefused = false
        if (top.isNotEmpty() && android.os.SystemClock.elapsedRealtime() - topRead > HALF_HOUR) { top.clear(); topAt = 0 }
        for (name in names.take(LEADERS_WITHOUT_POINTS)) {
            if (top.containsKey(name)) continue
            val points = quietly(15_000) { ask("points", name).single().let { check(it.text("name") == name); it.text("karma").toInt() } }
            if (points == null) { topRefused = true; topWait = android.os.SystemClock.elapsedRealtime() + PAUSE; return }
            if (top.isEmpty()) { topRead = android.os.SystemClock.elapsedRealtime(); topAt = System.currentTimeMillis() }
            top[name] = points
            delay(400)
        }
    }

    suspend fun latest(name: String): JSONObject? = ask("latest", name).firstOrNull()

    private suspend fun profile(owner: String): JSONObject {
        check(reader.account == owner && reader.library.session.verifyAccount("primary") && reader.account == owner)
        val value = ask("profile", owner, own = true).single()
        check(reader.account == owner && value.text("name") == owner)
        return value
    }

    /** One item with its words, from a page that shows it was read as [owner]. Null when that failed. */
    internal suspend fun item(owner: String, id: String): JSONObject? = quietly(8000) { ask("item", id, owner).singleOrNull() }

    /** One document of the site, and whether it can be left without losing words typed there. */
    internal data class OpenPage(val page: String, val clean: Boolean)

    /** What the open page says about the words on it. Null when it does not say, which is no yes. */
    internal suspend fun openPage(): OpenPage? = quietly(3500) {
        ask("form", "").single().let { OpenPage(it.text("page").also { page -> check(page.isNotEmpty()) }, it.getBoolean("clean")) }
    }

    private suspend fun <T> quietly(wait: Long, read: suspend () -> T): T? = withTimeoutOrNull(wait) {
        try { read() }
        catch (stopped: CancellationException) { throw stopped }
        catch (_: Exception) { null }
    }

    /** Only the person's [own] profile says anything about them. Every other answer is what anyone may read. */
    private suspend fun ask(part: String, name: String, owner: String = "", own: Boolean = false): List<JSONObject> {
        val token = JSONArray(listOf(part, name, UUID.randomUUID().toString(), owner)).toString()
        val session = reader.library.session
        val answer = if (own) session.ownProfile(token, 20_000)
            else session.publicRows("primary", "person_source", token, 2, 20_000)
        return checkNotNull(answer?.rows)
    }

    private companion object { const val HALF_HOUR = 30 * 60_000L; const val PAUSE = 10 * 60_000L }
}
