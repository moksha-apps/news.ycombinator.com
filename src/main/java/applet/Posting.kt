package applet

import android.net.Uri
import androidx.compose.runtime.*
import computer.nirvana.moksha.sdk.FeedState
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.json.JSONObject

/**
 * Sends a post and finds out whether Hacker News took it. One tap on Submit sends one post, once, as the account
 * that was verified when it was tapped. Whether it arrived is read from the person's own submissions, never guessed
 * from the page the site shows next. Until that is known the attempt stays with the draft, and nothing else is sent.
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
    private var warned = ""
    val busy get() = stage == Stage.CHECKING || stage == Stage.SENDING || stage == Stage.LOOKING
    /** Whether Submit may send. While an attempt is open it may not. */
    val open get() = (stage == Stage.WRITING || stage == Stage.FAILED || stage == Stage.RETURNED) && reader.actions.review == null
    /** Set when a post has just ended without an answer, so the question comes up once. */
    var fresh by mutableStateOf(false)

    private class Attempt(val id: String, val owner: String, val post: JSONObject, val before: Set<String>,
                          val editor: Draft, val done: () -> Unit) {
        val record get() = JSONObject(post.toString()).put("id", id).put("before", before.joinToString(" "))
    }
    private var attempt by mutableStateOf<Attempt?>(null)
    private var job: Job? = null
    private var visiting = false
    /** Whether the last step belongs to the account that is verified now. */
    val mayFinish get() = attempt.let { it != null && it.owner == reader.account }
    /** The action that needs a review is this post, and the page already asks about it. */
    val asks get() = attempt.let { it != null && reader.actions.review?.submissionId == it.id }
    /** Words the site's own link cannot carry. */
    val text get() = attempt?.takeIf { it.owner == reader.account }?.post?.text("text").orEmpty()

    /**
     * Only a tap calls this. [anyway] is the tap after the warning about a link that was posted before, and it counts
     * for that link alone. [done] clears the draft once the story is on Hacker News.
     */
    fun submit(editor: Draft, anyway: Boolean = false, done: () -> Unit) {
        val owner = reader.account
        if (busy || !open || owner.isEmpty() || anyway && twin == null) return
        val allowed = if (anyway) warned else ""
        val returned = stage == Stage.RETURNED
        twin = null
        warned = ""
        if (returned) with {
            // The site's page still holds the form it sent back, and the person may have worked on it there.
            if (reader.submitForm(load = false)?.optBoolean("changed") != true) dispatch(editor, owner, allowed, done)
            else ask(owner, "Submit from here") { dispatch(editor, owner, allowed, done) }
        } else dispatch(editor, owner, allowed, done)
    }

    private fun dispatch(editor: Draft, owner: String, allowed: String, done: () -> Unit) {
        val actions = reader.actions
        var launched = false
        work(Stage.CHECKING, { if (launched) Stage.UNSURE else Stage.FAILED }) {
            actions.idle()
            // An action that still needs its review says so on the page. It is not this post's to answer.
            if (reader.account != owner) return@work Stage.FAILED
            if (actions.review != null) return@work Stage.WRITING
            editor.finishWrite()
            if (editor.pending || editor.conflict) return@work Stage.FAILED
            // An earlier attempt is still open. The page brings it back.
            if (editor.sent != null) return@work Stage.WRITING
            val post = wordsOf(editor.value)
            val link = post.text("url")
            if (link.isNotEmpty() && link != allowed) {
                val posted = earlier(link)
                if (posted != null) {
                    if (reader.account == owner) { warned = link; twin = posted }
                    return@work Stage.WRITING
                }
            }
            stage = Stage.SENDING
            found = ""
            val next = Attempt(UUID.randomUUID().toString(), owner, post, mine(owner).mapTo(HashSet()) { it.text("id") }, editor, done)
            attempt = next
            val form = reader.submitForm() ?: return@work Stage.FAILED
            val name = form.text("owner")
            if (name.isNotEmpty() && name != owner) return@work Stage.FAILED
            if (name.isEmpty() || !named(owner, 5000)) return@work if (known(owner)) Stage.HANDOVER else Stage.FAILED
            // The account came back with this page, and an older action may have come back with it.
            actions.idle()
            if (actions.review != null) return@work Stage.WRITING
            if (actions.carry(owner, "preparePost", "post", post) != Fate.DONE) return@work Stage.FAILED
            if (!editor.record(next.record)) { editor.record(null); return@work Stage.FAILED }
            if (!sameWords(editor.value, post)) {
                editor.record(null)
                reader.say("You changed your post while it was being checked. Tap Submit again.")
                return@work Stage.WRITING
            }
            launched = true
            val fate = actions.carry(owner, "submit", "submit", post, next.id) { find(next) != null }
            actions.prepared = ""
            when {
                fate == Fate.DONE -> arrived(next)
                fate == Fate.NOT_SENT -> Stage.FAILED.also { launched = false; close(next) }
                reader.submitForm(load = false)?.optBoolean("rejected") == true -> Stage.RETURNED.also { close(next) }
                known(owner) && find(next) != null -> arrived(next)
                else -> Stage.UNSURE.also { fresh = true }
            }
        }
    }

    /** Brings back an attempt whose end nobody knows, after the page or the whole applet was closed. */
    fun resume(editor: Draft, done: () -> Unit) {
        val owner = reader.account
        val sent = editor.sent ?: return
        if (stage != Stage.WRITING || owner.isEmpty()) return
        attempt = Attempt(sent.text("id"), owner, wordsOf(sent), sent.text("before").split(' ').filterTo(HashSet()) { it.isNotEmpty() }, editor, done)
        stage = Stage.UNSURE
    }

    /** Opens the site's own form with the link and the title filled in, the way its bookmarklet does. */
    fun finishThere() {
        val next = attempt ?: return
        if (stage != Stage.HANDOVER || visiting || next.owner != reader.account) return
        visiting = true
        with {
            // Kept before the site opens, so a post sent there is looked for even if the applet closes meanwhile.
            if (next.editor.record(next.record) && attempt === next && reader.account == next.owner)
                reader.site("/submitlink?u=" + Uri.encode(next.post.text("url")) + "&t=" + Uri.encode(next.post.text("title")))
            else {
                visiting = false
                if (attempt === next) reader.say("Couldn’t keep a record of this post, so the site was not opened. Try again.")
            }
        }
    }

    /** The website closed. If the last step was taken there, the submissions show it. */
    fun returned() {
        val next = attempt
        if (!visiting || next == null) return
        visiting = false
        with {
            // Looking opens another page. A form that is still there with the person's words in it is not thrown away for that.
            if (reader.submitForm(load = false)?.optBoolean("changed") != true) look()
            else if (attempt === next) ask(next.owner, "Leave it") { look() }
        }
    }

    /** Back to the site's page as it was left. */
    fun reopen() {
        if (stage != Stage.HANDOVER) return
        visiting = true
        reader.site()
    }

    private fun ask(owner: String, leave: String, act: () -> Unit) {
        fun mine() = reader.account.isEmpty() || reader.account == owner
        reader.asking = Question("Leave the form on Hacker News?", "You changed something in it, and that isn’t in your draft here. Leaving throws it away there.",
            "Go back to it", if (leave == "Leave it") "" else "Cancel", other = leave, loses = true, otherwise = { if (mine()) act() }) {
            if (mine()) { if (stage == Stage.HANDOVER) reopen() else reader.site() }
        }
    }

    fun look() {
        val next = attempt ?: return
        if (busy) return
        fresh = false
        work(Stage.LOOKING, { Stage.UNSURE }) {
            if (!known(next.owner)) Stage.UNSURE
            else if (find(next) != null) arrived(next)
            else Stage.UNLISTED
        }
    }

    /** The person looked and says that this post did not arrive. Only this attempt is closed. */
    fun absent() {
        val next = attempt ?: return
        if (stage != Stage.UNLISTED || next.owner != reader.account) return
        work(Stage.CHECKING, { Stage.UNLISTED }) {
            close(next)
            if (next.editor.sent == null) Stage.WRITING else Stage.UNLISTED
        }
    }

    /** Back to the text, on a page of the site that shows who is signed in. */
    fun write() {
        val owner = attempt?.owner
        if (stage != Stage.HANDOVER && stage != Stage.RETURNED) return
        // The site was already opened for this post, so it may be there.
        if (attempt?.editor?.sent != null) { stage = Stage.UNSURE; return }
        stage = Stage.WRITING
        attempt = null
        if (owner != null && reader.account.isEmpty()) with { known(owner) }
    }

    fun leave() {
        if (busy) return
        stage = Stage.WRITING
        twin = null
        attempt = null
        visiting = false
        fresh = false
    }

    /** Someone else is signed in, or nobody. The draft and its open attempt stay stored with the one who wrote them. */
    fun forget() {
        job?.cancel()
        job = null
        stage = Stage.WRITING
        twin = null
        warned = ""
        attempt = null
        visiting = false
        fresh = false
    }

    private fun work(first: Stage, stopped: () -> Stage, step: suspend () -> Stage) {
        val scope = reader.foreground() ?: return
        if (busy) return
        stage = first
        job = scope.launch(start = CoroutineStart.LAZY) {
            var end: Stage? = null
            try { end = step() }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { }
            finally {
                // A job that was dropped has nothing more to say.
                if (job === coroutineContext.job) {
                    stage = end ?: stopped()
                    if (reader.path != "@post" && (stage == Stage.UNSURE || stage == Stage.HANDOVER || stage == Stage.RETURNED || stage == Stage.FAILED))
                        reader.say(if (stage == Stage.UNSURE) "Your post may not have been sent" else "Your post was not sent", "Look") { reader.open("@post") }
                }
            }
        }.also { it.start() }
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

    /** The new submission that is this post. The link proves it. Without one, a title is not enough and the text has to match. */
    private suspend fun find(next: Attempt): String? = seek(next)?.also { found = it }
    private var found = ""

    private suspend fun seek(next: Attempt): String? {
        val link = next.post.text("url")
        val later = mine(next.owner).filter { it.text("id") !in next.before }
        if (link.isNotEmpty()) return later.firstOrNull { sameLink(link, it.text("articleUrl")) }?.text("id")
        for (story in later.filter { it.text("title").trim() == next.post.text("title") }.take(3)) {
            val page = reader.people.ask("item", story.text("id")).singleOrNull() ?: continue
            if (reader.account != next.owner) return null
            if (page.optJSONObject("story")?.text("submitter") == next.owner && publishedAs(next.post.text("text"), page.optJSONArray("text")))
                return story.text("id")
        }
        return null
    }

    /** Takes this attempt off the draft and off the record of actions. */
    private suspend fun close(next: Attempt) {
        next.editor.record(null)
        reader.actions.clear(next.id)
    }

    private suspend fun arrived(next: Attempt): Stage {
        // What was written after the tap was not sent, so it stays.
        val newer = next.editor.conflict || !sameWords(next.editor.value, next.post)
        close(next)
        if (!newer) next.done()
        attempt = null
        reader.submitted(found, newer)
        return Stage.WRITING
    }

    /** A story with the same link, looked up in the archive. No answer in time does not hold the post back. */
    private suspend fun earlier(link: String): JSONObject? =
        reader.postsLike(link) { sameLink(link, it.text("articleUrl")) }?.maxByOrNull { it.optLong("publishedAt") }
}

/** The site's submit form as it stands. With [load] the page is opened first, which leaves it empty. */
internal suspend fun Reader.submitForm(load: Boolean = true): JSONObject? {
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

/** Two addresses of one page. The scheme, "www." and a closing slash make no difference. A port and a fragment do. */
internal fun sameLink(first: String, second: String): Boolean {
    fun plain(link: String) = articleUri(link.trim())?.let {
        val port = if (it.port == -1 || it.port == (if (it.scheme == "http") 80 else 443)) "" else ":" + it.port
        it.host.orEmpty().lowercase().removePrefix("www.") + port + it.rawPath.orEmpty().trimEnd('/') +
            "?" + it.rawQuery.orEmpty() + "#" + it.rawFragment.orEmpty()
    }
    return plain(first).let { it != null && it == plain(second) }
}
