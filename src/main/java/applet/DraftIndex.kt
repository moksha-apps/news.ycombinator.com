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
    // The site shortens a long link in the text and keeps all of it in its address.
    val wanted = listOf(spelled(draft) { it.text("href") }, spelled(draft) { slashed(it.text("href")) })
    return listOf(spelled(shown) { it.text("text") }, spelled(shown) { it.text("href") }).any { it != null && it in wanted }
}

/** The one complete reply by [owner] with these words that was not there [before]. */
internal fun replyCandidate(rows: List<JSONObject>, owner: String, text: String, before: Set<String> = emptySet()): String? {
    if (!validUser(owner) || text.isBlank()) return null
    return rows.singleOrNull {
        it.optInt("depth", -1) == 0 && it.text("author") == owner && !it.optBoolean("tooLong") &&
            it.text("id") !in before && publishedAs(text, it.optJSONArray("parts"))
    }?.text("id")
}
