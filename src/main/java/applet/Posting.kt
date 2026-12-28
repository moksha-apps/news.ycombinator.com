package applet

import android.net.Uri
import androidx.compose.runtime.*
import computer.nirvana.moksha.sdk.FeedState
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.json.JSONObject
import java.util.UUID

/**
 * Sends a post and finds out whether Hacker News took it. A post is sent once for each tap. Whether it arrived is
 * read from the person's own submissions, never guessed from the page the site shows next.
 */
internal class Posting(private val reader: Reader) {
    enum class Stage {
        WRITING, CHECKING, SENDING,
        /** Nothing left the phone. */
        FAILED,
        /** The site sent the form back. */
        RETURNED,
        /** The site does not name the account on its form, so the last step is on its page. */
        HANDOVER,
        /** It may have been sent. */
        UNSURE, LOOKING,
        /** Looked for, and not among the person's submissions. */
        UNLISTED,
    }

    var stage by mutableStateOf(Stage.WRITING)
        private set
    /** A story that already has this link. */
    var twin by mutableStateOf<JSONObject?>(null)
    val busy get() = stage == Stage.CHECKING || stage == Stage.SENDING || stage == Stage.LOOKING

    private class Sent(val owner: String, val post: JSONObject, val before: Set<String>, val done: () -> Unit)
    private var sent: Sent? = null
    private var visiting = false
    /** Words the site's own link cannot carry. */
    val text get() = sent?.post?.text("text").orEmpty()

    /** [done] clears the draft once the story is on Hacker News. */
    fun submit(editor: Draft, anyway: Boolean = false, done: () -> Unit) {
        val owner = reader.account
        if (busy || owner.isEmpty()) return
        twin = null
        var launched = false
        work(Stage.CHECKING, { if (launched) Stage.UNSURE else Stage.FAILED }) {
            editor.finishWrite()
            if (editor.pending || editor.conflict) return@work Stage.FAILED
            val post = JSONObject().apply { for (field in listOf("title", "url", "text")) put(field, editor.value.text(field).trim()) }
            if (!anyway && post.text("url").isNotEmpty()) {
                twin = earlier(post.text("url"))
                if (twin != null) return@work Stage.WRITING
            }
            stage = Stage.SENDING
            reader.actions.settle()
            val attempt = Sent(owner, post, mine(owner).mapTo(HashSet()) { it.text("id") }, done)
            sent = attempt
            val form = reader.submitForm() ?: return@work Stage.FAILED
            if (form.text("owner") != owner) return@work Stage.HANDOVER
            if (!named(owner, 5000)) return@work Stage.HANDOVER
            if (reader.actions.carry("preparePost", "post", post) != Fate.DONE) return@work Stage.FAILED
            launched = true
            val fate = reader.actions.carry("submit", "submit", post) { find(attempt) != null }
            reader.actions.prepared = ""
            when (fate) {
                Fate.DONE -> arrived(attempt)
                Fate.NOT_SENT -> Stage.FAILED
                Fate.UNSURE -> if (reader.submitForm(load = false)?.optBoolean("rejected") == true) {
                    reader.actions.settle()
                    Stage.RETURNED
                } else Stage.UNSURE
            }
        }
    }

    /** Opens the site's own form with the link and the title filled in, the way its bookmarklet does. */
    fun finishThere() {
        val post = sent?.post ?: return
        visiting = true
        reader.site("/submitlink?u=" + Uri.encode(post.text("url")) + "&t=" + Uri.encode(post.text("title")))
    }

    /** The website closed. If the last step was taken there, the submissions show it. */
    fun returned() {
        if (visiting) look()
        visiting = false
    }

    fun look() {
        val attempt = sent ?: return
        work(Stage.LOOKING, { Stage.UNSURE }) {
            if (!known(attempt.owner)) return@work Stage.UNSURE
            if (find(attempt) != null) {
                reader.actions.settle()
                arrived(attempt)
            } else Stage.UNLISTED
        }
    }

    /** Back to the text, on a page of the site that shows who is signed in. */
    fun write() {
        val owner = sent?.owner
        stage = Stage.WRITING
        if (owner != null && reader.account.isEmpty()) reader.foreground()?.launch { known(owner) }
    }

    fun leave() {
        if (busy) return
        stage = Stage.WRITING
        twin = null
        sent = null
        visiting = false
    }

    private fun work(first: Stage, stopped: () -> Stage, step: suspend () -> Stage) {
        val scope = reader.foreground() ?: return
        stage = first
        scope.launch {
            var end: Stage? = null
            try { end = step() }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { }
            finally { stage = end ?: stopped() }
        }
    }

    fun with(step: suspend () -> Unit) { reader.foreground()?.launch { step() } }

    /** Saved holds stories from Hacker News, so a link is saved through the story that has it. */
    fun saveShared(link: String) = with {
        reader.say("Looking for it on Hacker News…")
        val story = earlier(link)
        if (story != null) reader.keep(story)
        else reader.say("Nobody has posted this link, so there is no story to save.", "Submit it") { reader.sharedPost = SharedPost(link, "") }
    }

    private suspend fun named(owner: String, wait: Long) =
        withTimeoutOrNull(wait) { snapshotFlow { reader.account }.first { it == owner } } != null

    private suspend fun known(owner: String): Boolean =
        named(owner, 2500) || reader.library.session.loadPath("primary", "/newest") && named(owner, 10000)

    private suspend fun mine(owner: String) =
        requireNotNull(reader.siteLists).page(owner, "submitted", "/submitted?id=$owner").items

    private var found = ""
    private suspend fun find(attempt: Sent): String? = mine(attempt.owner).firstOrNull {
        val link = attempt.post.text("url")
        it.text("id") !in attempt.before &&
            (link.isNotEmpty() && sameLink(link, it.text("articleUrl")) || it.text("title").trim() == attempt.post.text("title"))
    }?.text("id")?.also { found = it }

    private fun arrived(attempt: Sent): Stage {
        attempt.done()
        sent = null
        reader.submitted(found)
        return Stage.WRITING
    }

    /** A story with the same link, looked up in the archive. No answer in time does not hold the post back. */
    private suspend fun earlier(link: String): JSONObject? {
        reader.mountArchive()
        return reader.archivePage(Search(link.take(200), prefix = false, body = false, usernames = false, typo = false), UUID.randomUUID().toString())
            ?.filter { sameLink(link, it.text("articleUrl")) }?.maxByOrNull { it.optLong("publishedAt") }
    }
}

/** The site's submit form as it stands. With [load] the page is opened first, which leaves it empty. */
private suspend fun Reader.submitForm(load: Boolean = true): JSONObject? {
    val session = library.session
    if (load && !session.loadPath("primary", "/submit")) return null
    return withTimeoutOrNull(if (load) 12000 else 1500) {
        session.readerRows("primary", "submit_form", "/submit", 1).use { stream ->
            val state = stream.states.first {
                it is FeedState.Failed || it is FeedState.Rows && !it.cached && it.items.firstOrNull()?.value?.optJSONObject("value") != null
            }
            (state as? FeedState.Rows)?.items?.first()?.value?.optJSONObject("value")
        }
    }
}

/** Two addresses of one page. The scheme, "www." and a closing slash make no difference. */
internal fun sameLink(first: String, second: String): Boolean {
    fun plain(link: String) = articleUri(link.trim())?.let {
        it.host.orEmpty().lowercase().removePrefix("www.") + it.rawPath.orEmpty().trimEnd('/') + "?" + it.rawQuery.orEmpty()
    }
    return plain(first).let { it != null && it == plain(second) }
}
