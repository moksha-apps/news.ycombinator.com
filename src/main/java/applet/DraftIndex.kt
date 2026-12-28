package applet

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

// Store only target identifiers here. Draft text belongs to the existing revisioned store.
internal class DraftIndex(context: Context, private val namespace: String) {
    private val store = context.getSharedPreferences("draft-index", Context.MODE_PRIVATE)
    private val target = Regex("post|reply:[1-9][0-9]{0,19}")
    fun entries() = store.getStringSet(namespace, emptySet()).orEmpty().filter { it.matches(target) }
    fun update(name: String, present: Boolean) {
        if (!name.matches(target)) return
        val records = entries().toMutableSet()
        if (if (present) records.add(name) else records.remove(name)) store.edit().putStringSet(namespace, records).apply()
    }
}

private fun plain(words: String) = words.trim().replace(Regex("\\s+"), " ")

/** The words of formatted text, with links as they are shown and in full. The site shortens long ones. */
private fun spellings(parts: JSONArray?): Set<String> {
    val list = (0 until (parts?.length() ?: 0)).mapNotNull { parts?.optJSONObject(it) }
    return setOf(plain(list.joinToString("") { it.text("text") }), plain(list.joinToString("") { it.text("href").ifEmpty { it.text("text") } }))
}

/** Whether [shown] is what the site makes of [written]. It takes the stars off italics and the indent off code. */
internal fun publishedAs(written: String, shown: JSONArray?): Boolean {
    val wanted = spellings(previewDraft(written)) + plain(written)
    return spellings(shown).any { it in wanted }
}

/** The one complete reply by [owner] with these words that was not there [before]. */
internal fun replyCandidate(rows: List<JSONObject>, owner: String, text: String, before: Set<String> = emptySet()): String? {
    if (!validUser(owner) || text.isBlank()) return null
    return rows.singleOrNull {
        it.optInt("depth", -1) == 0 && it.text("author") == owner && !it.optBoolean("tooLong") &&
            it.text("id") !in before && publishedAs(text, it.optJSONArray("parts"))
    }?.text("id")
}
