package applet

import org.json.JSONArray
import org.json.JSONObject

/**
 * What the site says about the person reading, next to the "can…" fields: votes, poll choices, flags and vouches, and
 * for whom and in which document it was read.
 */
private val marks = setOf("voted", "downvoted", "flagged", "vouched", "own", "seenBy")

/** Runs for every field of a long discussion while the person waits for the next page. */
private fun control(key: String) = key in marks || key.length > 3 && key.startsWith("can") && key[3] in 'A'..'Z'

// Feed values are read-only. Copy each row, but share its text and link trees when
// no descendant needs filtering. A later live update replaces the entire row.
internal fun previewRow(row: JSONObject): JSONObject = JSONObject().apply {
    for (key in row.keys()) if (!control(key) && key != "publicView") {
        val value = row.get(key)
        put(key, if (hasControls(value)) filtered(value) else value)
    }
}

/** What anyone may read of a live row. The row itself when it says nothing about the person. */
internal fun publicRow(row: JSONObject): JSONObject {
    if (!hasControls(row)) return row
    return JSONObject().apply {
        for (key in row.keys()) if (!control(key)) {
            val value = row.get(key)
            put(key, if (hasControls(value)) filtered(value) else value)
        }
    }
}

/** A discussion says once where it was read. Its story or comment says it too, for a menu keeps only that part. */
internal fun stamped(row: JSONObject): JSONObject {
    val head = row.optJSONObject("head") ?: return row
    val from = row.text("seenBy")
    fun JSONObject.with(key: String, value: Any) = JSONObject().also { copy ->
        for (name in keys()) copy.put(name, get(name))
        copy.put(key, value)
    }
    val signed = listOf("story", "comment").fold(head) { all, part ->
        all.optJSONObject(part)?.let { all.with(part, it.with("seenBy", from)) } ?: all
    }
    return row.with("head", signed)
}

private fun hasControls(value: Any): Boolean = when (value) {
    is JSONObject -> value.keys().asSequence().any { control(it) || hasControls(value.get(it)) }
    is JSONArray -> (0 until value.length()).any { hasControls(value.get(it)) }
    else -> false
}

private fun filtered(value: Any): Any = when (value) {
    is JSONObject -> JSONObject().apply {
        for (key in value.keys()) if (!control(key)) put(key, filtered(value.get(key)))
    }
    is JSONArray -> JSONArray().apply { for (i in 0 until value.length()) put(filtered(value.get(i))) }
    else -> value
}
