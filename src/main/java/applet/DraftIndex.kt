package applet

import android.content.Context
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

internal fun replyCandidate(rows: List<JSONObject>, owner: String, text: String): String? {
    if (!validUser(owner) || text.isBlank()) return null
    fun normalize(value: String) = value.trim().replace(Regex("\\s+"), " ")
    val wanted = normalize(text)
    return rows.singleOrNull {
        it.optInt("depth", -1) == 0 && it.text("author") == owner && !it.optBoolean("tooLong") &&
            normalize(it.commentText()) == wanted
    }?.text("id")
}
