package applet

import computer.nirvana.moksha.contracts.Bounds
import computer.nirvana.moksha.contracts.Query
import computer.nirvana.moksha.sdk.BatchReader
import computer.nirvana.moksha.sdk.FeedState
import computer.nirvana.moksha.sdk.Session
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject

// Everything the applet reads from a page comes through this file. Only [Session.liveRows] keeps what a row says about
// the person, and the Reader alone uses it, for it compares each row with the proof. Every other way in is public.

private fun query(context: String, name: String, key: String) =
    Query(context, name, mapOf("feedKey" to key), policy(name), emptyList(), policy(name))

private fun policy(name: String) = if (name == "front_stories") "public" else "memory"

/** Rows of the page on screen as they come, with votes and controls. The Reader checks for whom they were read. */
internal suspend fun Session.liveRows(context: String, name: String, key: String, limit: Int) =
    observeObjects(query(context, name, key), Bounds(0, limit))

/** What a separate read came to: its [rows], or null when the page refused. */
internal class Answer(val rows: List<JSONObject>?)

internal class ArchivePage(val counts: JSONObject, val rows: List<JSONObject>)

/** Side reads must not replace the document that owns a story, draft or website form. */
internal class ReadingPages(client: Session) {
    private val pages = BatchReader(client, parallelism = 1, rows = 16, timeoutMs = 12_000)

    suspend fun <T : Any> load(kind: String, name: String, current: () -> Boolean, decode: (List<JSONObject>) -> T): T? {
        val key = JSONArray(listOf(kind, name, UUID.randomUUID().toString())).toString()
        return pages.read(sequenceOf(query("primary", "reading_source", key)), current) { items ->
            decode(items.map { publicRow(it.value) })
        }?.single()
    }
}

/** Each archive response is one immutable page, including its counts. Never combine two attempts. */
internal class ArchivePages(client: Session) {
    // One reader for the search document, shared with earlier discussions and saved-search checks.
    private val pages = BatchReader(client, parallelism = 2, rows = 51, timeoutMs = 15_000)

    suspend fun fetch(request: Search, current: () -> Boolean): ArchivePage? {
        val key = request.requestKey(UUID.randomUUID().toString())
        return pages.read(sequenceOf(query("search", "search_hits", key)), current) { items ->
            require(items.size in 1..request.size + 1)
            val counts = items.first().value.getJSONObject("meta")
            val rows = items.drop(1).map { item ->
                publicRow(item.value.optJSONObject("story") ?: item.value.getJSONObject("comment"))
            }
            ArchivePage(counts, rows)
        }?.single()
    }
}

/**
 * Reads something beside the page on screen, once, and keeps only what anyone may read of it. Such a document is not
 * the one whose reader was proven, so nothing it says about the person may count. Null means no answer within [wait].
 */
internal suspend fun Session.publicRows(context: String, name: String, key: String, limit: Int, wait: Long): Answer? =
    answer(context, name, key, limit, wait)?.let { Answer(it.rows?.map(::publicRow)) }

/**
 * The one separate read that is about the person: their own profile and settings. The page that fetches it checks the
 * account before and after, and the caller has to do the same.
 */
internal suspend fun Session.ownProfile(key: String, wait: Long): Answer? = answer("primary", "person_source", key, 2, wait)

private suspend fun Session.answer(context: String, name: String, key: String, limit: Int, wait: Long): Answer? {
    val state = withTimeoutOrNull(wait) {
        observeObjects(query(context, name, key), Bounds(0, limit)).use { stream ->
            stream.states.first { it is FeedState.Failed || it is FeedState.Rows && it.complete && it.total == it.items.size }
        }
    } ?: return null
    return Answer((state as? FeedState.Rows)?.takeIf { !it.cached }?.items?.map { it.value })
}
