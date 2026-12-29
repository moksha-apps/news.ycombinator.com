package applet

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * Which drafts one person has. Only the names of their targets are kept here. The words have records of their own, and
 * [holds] says whether there is anything in the one for a target.
 *
 * The records can't be listed, so a lost name would hide somebody's words. The platform opens a file it can't read as
 * an empty one, and the next write would replace it. So an empty list is compared with the file and with a second copy.
 * If one of them knows more, the file is set aside as it is, and every name found in either is looked up before
 * anything is written here again.
 */
internal class DraftIndex(private val context: Context, private val namespace: String, private val holds: suspend (String) -> Boolean = { true }) {
    private val store = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
    private val spare = context.getSharedPreferences("$FILE-spare", Context.MODE_PRIVATE)
    private val target = Regex("post|reply:[1-9][0-9]{0,19}")
    private val checked = "checked:$namespace"

    fun entries(): Set<String> = (store.names(namespace) + if (hurt) spare.names(namespace) else emptySet()).filter { it.matches(target) }.toSet()

    /** Names may be missing here. [mend] looks for them. */
    val hurt get() = lost() || mislaid() || store.names(FOUND).isNotEmpty() && !store.flag(checked)

    /** The file is there, and nothing in it could be read. A file that was never written is not there. */
    private fun unreadable() = store.all.isEmpty() && file.exists() &&
        try { !Regex("<map\\s*/>|<map>\\s*</map>").containsMatchIn(file.readText()) } catch (_: IOException) { true }
    private val file get() = File(context.dataDir, "shared_prefs/$FILE.xml")
    /** The whole file is unreadable, or gone while the second copy still names drafts. */
    private fun lost() = store.all.isEmpty() && (unreadable() || spare.all.isNotEmpty())
    /** Only this person's entry is something else than a list of names. */
    private fun mislaid() = store.all[namespace].let { it != null && it !is Set<*> }

    /** Finds the names that are missing. Returns false when that was not possible or not stored. */
    suspend fun mend() = !hurt || write { it }

    /** Whether the phone has stored now that [name] is on the list, or no longer is. */
    suspend fun update(name: String, present: Boolean) = name.matches(target) && write { if (present) it + name else it - name }

    // Every draft writes for itself, and each write replaces the whole list.
    private suspend fun write(change: (Set<String>) -> Set<String>): Boolean {
        val stored = one.withLock {
            val broken = lost() || mislaid()
            val known = withContext(Dispatchers.IO) { if (broken) aside()?.plus(copied()) else store.names(FOUND) } ?: return@withLock false
            val own = store.names(namespace)
            val again = if (broken || known.isNotEmpty() && !store.flag(checked)) known.filter { it !in own && holds(it) } else emptyList()
            withContext(Dispatchers.IO) {
                val edit = store.edit()
                // Whose names these are was lost with the file. Everyone else who writes here looks them up too.
                if (broken) {
                    store.all.keys.filter { it.startsWith("checked:") }.forEach(edit::remove)
                    edit.putStringSet(FOUND, known)
                }
                if (known.isNotEmpty()) edit.putBoolean(checked, true)
                edit.putStringSet(namespace, change(own + again)).commit().also { if (it) copy() }
            }
        }
        changes++
        return stored
    }

    /** The second copy says what the first does. When it can't be stored there is still the first. */
    private fun copy() {
        val edit = spare.edit().clear()
        for ((key, value) in store.all) if (value is Set<*>) edit.set(key, value)
        edit.commit()
    }

    private fun copied() = spare.all.values.filterIsInstance<Set<*>>().flatten().filterIsInstance<String>().filter { it.matches(target) }

    /** Keeps the damaged file under another name and returns every name that can be read in it. Null when it can't be kept. */
    private fun aside(): Set<String>? = if (!file.exists()) emptySet() else try {
        val damaged = file.readBytes()
        val name = "$FILE-damaged-" + MessageDigest.getInstance("SHA-256").digest(damaged).take(6).joinToString("") { "%02x".format(it) }
        val kept = File(context.filesDir, name)
        if (!kept.exists() || !kept.readBytes().contentEquals(damaged)) {
            val copy = File(context.filesDir, "$name.new")
            copy.outputStream().use { it.write(damaged); it.fd.sync() }
            if (!copy.renameTo(kept)) throw IOException("The damaged list was not kept")
        }
        Regex("(?<=>)(?:post|reply:[1-9][0-9]{0,19})(?=</string>)").findAll(String(damaged)).map { it.value }.toSet()
    } catch (_: IOException) { null }

    companion object {
        private const val FILE = "draft-index"
        /** Names from a damaged file, for each person to look up once. */
        private const val FOUND = "found"
        private val one = Mutex()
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
