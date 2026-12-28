package applet

import android.content.Context
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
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

@Composable
internal fun DraftList(reader: Reader, owner: String) {
    val context = LocalContext.current
    var expanded by remember(owner) { mutableStateOf(false) }
    val items = remember(owner, expanded) { DraftIndex(context, reader.actions.draftKey(owner, "index")).entries() }
    if (items.isEmpty()) return
    Entry("Drafts", items.size.toString(), arrow = true) { expanded = !expanded }
    if (expanded) for (name in items.sortedDescending()) key(owner, name) {
        val draft = remember(owner, name) { reader.draft(reader.actions.draftKey(owner, name)) }
        LaunchedEffect(draft) { draft.load() }
        val body = draft.value
        val post = name == "post"
        val preview = body.text("title").ifBlank { body.text("text") }.ifBlank { body.text("url") }
        if (draft.ready && preview.isNotBlank()) Entry(if (post) "Unfinished post" else "Reply to item " + name.substringAfter(':'),
            preview.take(100), arrow = true) {
            if (reader.account == owner) reader.open("@$name")
        }
        if (draft.failure.isNotEmpty()) Label(draft.failure, Modifier.padding(Gutter), color = muted)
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
