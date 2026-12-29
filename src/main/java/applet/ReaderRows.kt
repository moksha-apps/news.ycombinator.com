package applet

import computer.nirvana.moksha.contracts.Bounds
import computer.nirvana.moksha.contracts.Query
import computer.nirvana.moksha.sdk.FeedState
import computer.nirvana.moksha.sdk.Session
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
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
