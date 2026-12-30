package applet

import android.content.Context
import android.content.SharedPreferences
import android.util.Xml
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.Collections
import kotlin.coroutines.ContinuationInterceptor
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.xmlpull.v1.XmlPullParser

/**
 * Which drafts one person has. Only the names of their targets are kept here. The words have records of their own, and
 * [holds] says whether there is anything in the one for a target, or whether that can't be told.
 *
 * The records can't be listed, so a lost name would hide somebody's words. There are two copies of the list. A name
 * that only one of them has is looked up before it goes from there. The platform opens a file it can't read as an
 * empty one, and the next write would replace it. So nothing is written to such a file until the person asks for its
 * repair. That sets it aside as it is first, and looks up every name that can be read in it as well. When there is no
 * room to set it aside, it stays where it is.
 */
internal class DraftIndex(private val context: Context, private val namespace: String, private val holds: suspend (String) -> Boolean = { true }) {
    private val store = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
    private val spare = context.getSharedPreferences(SPARE, Context.MODE_PRIVATE)
    private val target = Regex("post|reply:[1-9][0-9]{0,19}")
    private val checked = "checked:$namespace"

    /**
     * How the list stands. With [DAMAGED], nobody has asked for the repair yet. With [FULL], somebody did, and a
     * damaged file is still there, as there is no room to keep it.
     */
    enum class Mended { YES, DAMAGED, NO, FULL }

    /** Whether [other] is the list of the same person. */
    fun same(other: DraftIndex) = namespace == other.namespace

    fun entries(): Set<String> = (store.names(namespace) + spare.names(namespace)).filter { it.matches(target) }.toSet()

    /** The list, or what the second copy says when it has one, did not reach the phone's storage. */
    private val behind get() = late.isNotEmpty() || spare.contains(namespace) && spare.names(namespace) != store.names(namespace)

    /**
     * Whether either copy can't be read. This only looks. It waits for a write that is on its way, because a look
     * that comes between reading the names and looking for the file would seem to be damage.
     */
    suspend fun damaged() = one.withLock { withContext(Dispatchers.IO) { damaged(store, FILE) || damaged(spare, SPARE) } }

    /**
     * Finds the names that are missing, as long as both copies can be read. Beside a damaged one nothing is written,
     * and nothing is written either when both are whole and agree.
     */
    suspend fun look(): Mended {
        if (damaged()) return Mended.DAMAGED
        val found = found()
        val known = found.isEmpty() || store.flag(checked) && found == store.names(FOUND)
        return if (known && !behind) Mended.YES else write { it }.first
    }

    /** Repairs a damaged list. Only for a press that asks for it. */
    suspend fun mend(): Mended = look().let { if (it == Mended.DAMAGED) write(repair = true) { names -> names }.first else it }

    /**
     * Whether the phone has stored now that [name] is on the list, or no longer is. Null when a damaged list was in the
     * way, as that same write saw it.
     */
    suspend fun update(name: String, present: Boolean): Boolean? {
        if (!name.matches(target)) return false
        val (state, stored) = write { if (present) it + name else it - name }
        return if (stored) true else if (state == Mended.DAMAGED) null else false
    }

    /**
     * Whether a list on this phone was damaged before. What was set aside then may have lost names that nothing else
     * knows. A folder that can't be read proves nothing.
     */
    suspend fun repaired() = withContext(Dispatchers.IO) { context.filesDir.list()?.any { it.startsWith("$FILE-damaged-") } ?: true }

    /** Names from a damaged file, of whoever used this phone. */
    private fun found() = store.names(FOUND) + spare.names(FOUND)

    // Every draft writes for itself, and each write replaces the whole list.
    // Without [repair] a damaged copy stays as it is, and only the other one takes the change.
    private suspend fun write(repair: Boolean = false, change: (Set<String>) -> Set<String>): Pair<Mended, Boolean> {
        val caller = currentCoroutineContext()[ContinuationInterceptor] ?: EmptyCoroutineContext
        val done = one.withLock { withContext(Dispatchers.IO) {
            val torn = damaged(store, FILE)
            val tornSpare = damaged(spare, SPARE)
            fun care(torn: Boolean, name: String) = if (!torn) Kept() else if (repair) aside(name) else Kept(Mended.DAMAGED)
            val first = care(torn, FILE)
            val second = care(tornSpare, SPARE)
            val mended = maxOf(first.state, second.state)
            if (first.state != Mended.YES) {
                // The damaged list stays as it is. The other copy can still name what is written now.
                val names = spare.names(namespace)
                return@withContext mended to (!tornSpare && (change(names) == names && SPARE !in late || spare.edit().putStringSet(namespace, change(names)).kept(SPARE)))
            }
            val own = store.names(namespace)
            val found = found() + first.names + second.names
            val fresh = found != store.names(FOUND)
            val again = (spare.names(namespace) + if (fresh || !store.flag(checked)) found else emptySet())
                .filter { it !in own && it.matches(target) }
            val next = change(own + if (again.isEmpty()) again else withContext(caller) { again.filter { holds(it) } })
            var stored = true
            if (torn || fresh || next != own || FILE in late || found.isNotEmpty() && !store.flag(checked)) {
                val edit = store.edit()
                // Whose names these are was lost with the file. Everyone else who writes here looks them up too.
                if (fresh) {
                    store.all.keys.filter { it.startsWith("checked:") }.forEach(edit::remove)
                    edit.putStringSet(FOUND, found)
                }
                if (found.isNotEmpty()) edit.putBoolean(checked, true)
                stored = edit.putStringSet(namespace, next).kept(FILE)
            }
            // A damaged second copy that was not set aside may know a name that nothing else does.
            // The list is whole without the second one. When that isn't stored, the next write or [mend] stores it.
            if (stored && second.state == Mended.YES) copy()
            (if (stored) mended else Mended.NO) to stored
        } }
        changes++
        return done
    }

    /**
     * The second copy says what the first does about this person. What it says about anyone else stays beside what the
     * first says, until they are here to have it looked up.
     */
    private fun copy() {
        val edit = spare.edit().putStringSet(namespace, store.names(namespace))
        for ((key, value) in store.all) if (key != namespace && value is Set<*>) edit.putStringSet(key, store.names(key) + spare.names(key))
        edit.kept(SPARE)
    }

    /** Stores this, and remembers when it failed. The platform goes on showing what it could not store. */
    private fun SharedPreferences.Editor.kept(name: String) = commit().also { if (it) late -= name else late += name }

    private fun file(name: String) = File(context.dataDir, "shared_prefs/$name.xml")

    /** Something is stored there that can't be read as a list of names. A file that was never written is not there. */
    private fun damaged(copy: SharedPreferences, name: String) =
        listOf(namespace, FOUND).any { key -> copy.all[key].let { it != null && it !is Set<*> } } ||
            copy.all.isEmpty() && file(name).let { it.exists() && !blank(it) }

    /** The file is whole and there is nothing in it. Anything short of that may be what is left of a list. */
    private fun blank(file: File) = file.length() <= ROOM && try {
        file.inputStream().buffered().use { source ->
            val reader = Xml.newPullParser().apply { setInput(source, null) }
            var lists = 0
            var closed = 0
            var empty = true
            while (reader.next() != XmlPullParser.END_DOCUMENT) when (reader.eventType) {
                XmlPullParser.START_TAG -> { lists++; empty = empty && reader.name == "map" }
                // An end that is missing is no error to the parser.
                XmlPullParser.END_TAG -> closed++
                XmlPullParser.TEXT -> empty = empty && reader.isWhitespace
            }
            empty && lists == 1 && closed == 1
        }
    } catch (_: Exception) { false }

    private class Kept(val state: Mended = Mended.YES, val names: Set<String> = emptySet())

    /** Keeps the damaged file [name] under another name, and says every draft that can be read in it. */
    private fun aside(name: String): Kept = try {
        val file = file(name)
        val others = context.filesDir.listFiles { it: File -> it.name.startsWith("$FILE-damaged-") }
        if (!file.exists()) Kept()
        else if (file.length() > ROOM) Kept(Mended.FULL)
        else {
            val damaged = file.readBytes()
            val kept = File(context.filesDir, "$FILE-damaged-" + MessageDigest.getInstance("SHA-256").digest(damaged).take(6).joinToString("") { "%02x".format(it) })
            // A copy that is missing has no length either, like a damaged file with nothing in it.
            val there = kept.isFile && kept.length() == damaged.size.toLong() && kept.readBytes().contentEquals(damaged)
            // What an interrupted copy left is of a file that is still in its place. It takes room until it is gone.
            val taken = others?.filterNot { it.name.endsWith(".new") && it.delete() }?.sumOf { it.length() }
            if (!there && taken == null) Kept(Mended.NO)
            else if (!there && taken!! + damaged.size > ROOM) Kept(Mended.FULL)
            else {
                if (!there) {
                    val copy = File(context.filesDir, kept.name + ".new")
                    copy.outputStream().use { it.write(damaged); it.fd.sync() }
                    if (!copy.renameTo(kept)) throw IOException("The damaged list was not kept")
                }
                Kept(names = Regex("(?<=>)(?:post|reply:[1-9][0-9]{0,19})(?=</string>)").findAll(String(damaged)).map { it.value }.toSet())
            }
        }
    } catch (_: IOException) { Kept(Mended.NO) }

    companion object {
        private const val FILE = "draft-index"
        private const val SPARE = "$FILE-spare"
        /** Names from a damaged file, for each person to look up once. */
        private const val FOUND = "found"
        /** How many bytes of damaged files are kept at most, all together. A thousand drafts take a twentieth of it. */
        private const val ROOM = 1L shl 20
        private val one = Mutex()
        /** The files whose last write failed. */
        private val late: MutableSet<String> = Collections.synchronizedSet(HashSet())
        /** Goes up with every change to a list, for the pages that show one. */
        var changes by mutableIntStateOf(0)
            private set
    }
}

private val gaps = Regex("\\s+")

/**
 * Formatted text as one line of comparison: italics and links are marked, a new paragraph differs from a space, and
 * [link] says how a link is written. Null when there is code in it. Its indentation matters, and how the site prints
 * that is not recorded, so code never proves anything.
 */
private fun spelled(parts: JSONArray?, link: (JSONObject) -> String): String? {
    val text = StringBuilder()
    for (index in 0 until (parts?.length() ?: 0)) {
        val part = parts?.optJSONObject(index) ?: return null
        if (part.optBoolean("code") || part.optBoolean("strong")) return null
        val words = if (part.text("href").isEmpty()) part.text("text") else "\u0003" + link(part) + "\u0003"
        text.append(if (part.optBoolean("em")) "\u0001" + words + "\u0002" else words)
    }
    return text.toString().replace("\u0002\u0001", "")
        .replace(gaps) { gap -> if (gap.value.count { it == '\n' } > 1) "\n\n" else " " }.trim()
}

/** The site adds a slash to a bare host. */
private fun slashed(link: String) = if (exactLink(link, "$link/")) "$link/" else link

/**
 * Whether [shown] is what the site makes of [written], with the same paragraphs, italics and links. Only runs of
 * spaces may differ, which a page never shows. When this says no, the person is asked.
 */
internal fun publishedAs(written: String, shown: JSONArray?): Boolean {
    val draft = previewDraft(written)
    // Only the address says where a link goes. Its text can be shortened, or name another page.
    val wanted = listOf(spelled(draft) { it.text("href") }, spelled(draft) { slashed(it.text("href")) })
    return spelled(shown) { it.text("href") }.let { it != null && it in wanted }
}

/** The one complete reply by [owner] with these words that was not there [before]. */
internal fun replyCandidate(rows: List<JSONObject>, owner: String, text: String, before: Set<String> = emptySet()): String? {
    if (!validUser(owner) || text.isBlank()) return null
    return rows.singleOrNull {
        it.optInt("depth", -1) == 0 && it.text("author") == owner && !it.optBoolean("tooLong") &&
            it.text("id") !in before && publishedAs(text, it.optJSONArray("parts"))
    }?.text("id")
}
