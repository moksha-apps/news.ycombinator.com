package applet

import android.net.Uri
import androidx.compose.runtime.*
import computer.nirvana.moksha.sdk.FeedState
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.json.JSONObject

/**
 * Sends a post and finds out whether Hacker News took it. One tap on Submit is for the exact words on the page at that
 * moment, once, as the account that was verified then. Any later change calls it off. Whether it arrived is read from
 * the person's own submissions, never guessed from the page the site shows next. Until that is known the attempt stays
 * beside the draft, and nothing else is sent.
 */
internal class Posting(private val reader: Reader) {
    enum class Stage {
        WRITING, CHECKING, SENDING,
        /** The site's own form is about to cover the page. */
        OPENING,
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
    /** The site's form is known to name nobody, so the button says where the last step is before it is tapped. */
    var unnamed by mutableStateOf<Boolean?>(null)
        private set
    /** On the way back to a page that shows who is signed in. */
    var coming by mutableStateOf(false)
        private set
    val busy get() = stage == Stage.CHECKING || stage == Stage.SENDING || stage == Stage.OPENING || stage == Stage.LOOKING
    /** Whether Submit may send. While an attempt is open it may not. */
    val open get() = (stage == Stage.WRITING || stage == Stage.FAILED || stage == Stage.RETURNED) && reader.actions.review == null
    /** Nobody knows yet how the attempt ended. */
    val unsettled get() = stage == Stage.UNSURE || stage == Stage.UNLISTED
    /** Set when a post has just ended without an answer, so the question comes up once. */
    var fresh by mutableStateOf(false)

    /** The words of one tap. [after] is the newest submission there was before it, or empty when that is not known. */
    private class Attempt(val id: String, val owner: String, val fields: JSONObject, val after: String, val editor: Draft,
                          val edits: Int, val copy: (String) -> Unit, val tidy: () -> Unit) {
        val post = wordsOf(fields)
        val record get() = JSONObject(fields.toString()).put("id", id).put("after", after)
        /** The words on the page are still the ones that were tapped. */
        val same get() = editor.edits == edits && !editor.conflict
        fun since(newest: String) = Attempt(id, owner, fields, newest, editor, edits, copy, tidy)
    }
    private var attempt by mutableStateOf<Attempt?>(null)
    private var job: Job? = null
    /** Whether the last step belongs to the account that is verified now. */
    val mayFinish get() = attempt.let { it != null && it.owner == reader.account }
    /** The action that needs a review is this post, and the page already asks about it. */
    val asks get() = attempt.let { it != null && reader.actions.review?.submissionId == it.id }
    /** Whether the words of the last step hold some that the site's own link cannot carry. */
    val hasText get() = attempt?.post?.text("text").orEmpty().isNotEmpty()

    /** Finds out what the button will do, while the person is still writing. */
    suspend fun learn(owner: String) {
        if (unnamed != null || owner.isEmpty()) return
        val named = reader.siteLists?.formNamed(owner) ?: return
        if (reader.account == owner) unnamed = !named
    }

    /**
     * Only a tap calls this. [anyway] is the tap after the warning about a link that was posted before, and it counts
     * for that link alone. [copy] puts text where the person can paste it on the site, and [tidy] brings the list of
     * drafts up to date.
     */
    fun submit(editor: Draft, anyway: Boolean = false, copy: (String) -> Unit, tidy: () -> Unit) {
        val owner = reader.account
        if (busy || !open || owner.isEmpty() || anyway && twin == null) return
        val next = Attempt(UUID.randomUUID().toString(), owner, fieldsOf(editor.value), "", editor, editor.edits, copy, tidy)
        val allowed = if (anyway) warned else ""
        twin = null
        warned = ""
        // Every way from here opens another page of the site. The person may have worked on the one that is there.
        reader.leaveForm { if (reader.account == owner && open) dispatch(next, allowed) }
    }

    private fun changed(next: Attempt): Stage {
        if (attempt === next) attempt = null
        reader.say("You changed your post while it was being checked. Tap again to send it as it is now.")
        return Stage.WRITING
    }

    private fun dispatch(tapped: Attempt, allowed: String) {
        val actions = reader.actions
        val owner = tapped.owner
        val editor = tapped.editor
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
            if (!tapped.same) return@work changed(tapped)
            val link = tapped.post.text("url")
            val (posted, newest) = coroutineScope {
                val other = async { if (link.isEmpty() || link == allowed) null else withTimeoutOrNull(4000) { earlier(link) } }
                val before = async { reader.siteLists?.proof(owner, "submitted", 4000)?.newest }
                val form = async { learn(owner) }
                form.await()
                other.await() to before.await()
            }
            if (reader.account != owner) return@work Stage.FAILED
            if (!tapped.same) return@work changed(tapped)
            if (posted != null) {
                warned = link
                twin = posted
                return@work Stage.WRITING
            }
            val next = tapped.since(newest.orEmpty())
            attempt = next
            when (unnamed) {
                true -> return@work handOver(next)
                null -> return@work Stage.HANDOVER
                else -> Unit
            }
            // The applet sends only what it can look for afterwards.
            if (next.after.isEmpty()) return@work Stage.FAILED
            stage = Stage.SENDING
            val form = reader.submitForm() ?: return@work Stage.FAILED
            val name = form.text("owner")
            if (name.isNotEmpty() && name != owner) return@work Stage.FAILED
            if (name.isEmpty() || !named(owner, 5000)) {
                unnamed = true
                return@work if (known(owner)) Stage.HANDOVER else Stage.FAILED
            }
            // The account came back with this page, and an older action may have come back with it.
            actions.idle()
            if (actions.review != null) return@work Stage.WRITING
            if (!next.same) return@work changed(next)
            if (actions.carry(owner, "preparePost", "post", next.post, still = { next.same }) != Fate.DONE)
                return@work if (next.same) Stage.FAILED else changed(next)
            if (!editor.record(next.record)) return@work Stage.FAILED
            launched = true
            val fate = actions.carry(owner, "submit", "submit", next.post, next.id, still = { next.same }) { look(next).id != null }
            actions.prepared = ""
            if (fate == Fate.NOT_SENT) {
                launched = false
                close(next)
                return@work if (next.same) Stage.FAILED else changed(next)
            }
            if (fate != Fate.DONE && reader.submitForm(load = false)?.optBoolean("rejected") == true)
                return@work Stage.RETURNED.also { close(next) }
            look(next).id?.let { arrived(next, it) } ?: Stage.UNSURE.also { fresh = true }
        }
    }

    /** Opens the site's own form with the link and the title filled in, the way its bookmarklet does. */
    private suspend fun handOver(next: Attempt): Stage {
        if (!next.same) return changed(next)
        // Kept before the site opens, so a post sent there is looked for even if the applet closes meanwhile.
        if (!next.editor.record(next.record)) {
            reader.say("Couldn’t keep a record of this post, so the site was not opened. Try again.")
            return Stage.FAILED
        }
        if (reader.account != next.owner || !next.same) {
            next.editor.settle(next.id, false)
            return if (reader.account != next.owner) Stage.FAILED else changed(next)
        }
        val text = next.post.text("text")
        if (text.isNotEmpty()) next.copy(text)
        reader.site("/submitlink?u=" + Uri.encode(next.post.text("url")) + "&t=" + Uri.encode(next.post.text("title")),
            if (text.isEmpty()) "Check it and tap submit" else "Your text is copied. Paste it there.") { loaded ->
            if (attempt === next && stage == Stage.OPENING) {
                stage = Stage.UNSURE
                // The form never came up, so nothing can have been sent from it.
                if (loaded) look() else work(Stage.CHECKING, { Stage.UNSURE }) { close(next); Stage.FAILED }
            }
        }
        return Stage.OPENING
    }

    /** The button of the page that explains the last step. */
    fun finishThere() {
        val next = attempt ?: return
        if (stage != Stage.HANDOVER || next.owner != reader.account) return
        if (reader.holdsForm) return reader.leaveForm { finishThere() }
        work(Stage.CHECKING, { if (next.editor.sent == null) Stage.HANDOVER else Stage.UNSURE }) {
            handOver(if (next.after.isNotEmpty()) next else next.since(reader.siteLists?.proof(next.owner, "submitted", 4000)?.newest.orEmpty()).also { attempt = it })
        }
    }

    /** Brings back an attempt whose end nobody knows, after the page or the whole applet was closed. */
    fun resume(editor: Draft, copy: (String) -> Unit, tidy: () -> Unit) {
        val owner = reader.account
        val sent = editor.sent ?: return
        if (stage != Stage.WRITING || owner.isEmpty()) return
        attempt = Attempt(sent.text("id"), owner, fieldsOf(sent), sent.text("after"), editor, editor.edits, copy, tidy)
        stage = Stage.UNSURE
        look()
    }

    /** The website closed. If the last step was taken there, the submissions show it. */
    fun returned() {
        if (stage == Stage.OPENING) stage = Stage.UNSURE
        if (unsettled) look()
    }

    /** Back to the site's page as it was left. */
    fun reopen() {
        val owner = attempt?.owner
        if (owner == null || reader.account == owner) return reader.site()
        with {
            // The page names nobody. It is only shown again to the one who was on it.
            if (reader.siteLists?.proof(owner, "submitted", 5000) != null) reader.site()
            else reader.say("Couldn’t check who is signed in. Try again.")
        }
    }

    /** Looks for the post among the person's submissions. It opens no page, and it ends within a limit. */
    fun look() {
        val next = attempt ?: return
        if (busy) return
        fresh = false
        work(Stage.LOOKING, { Stage.UNSURE }) {
            val seen = look(next)
            if (seen.id != null) arrived(next, seen.id) else if (seen.whole) Stage.UNLISTED else Stage.UNSURE
        }
    }

    /** The person says that this post did not arrive. Only this attempt is closed. */
    fun absent() {
        val next = attempt ?: return
        if (!unsettled) return
        val from = stage
        work(Stage.CHECKING, { from }) {
            close(next)
            attempt = null
            Stage.WRITING
        }
        if (reader.account.isEmpty()) write(next.owner)
    }

    /** Back to the text, on a page of the site that shows who is signed in. An open attempt stays open. */
    fun write() { attempt?.let { write(it.owner) } }

    private fun write(owner: String) {
        if (coming) return
        fun back() {
            if (stage == Stage.HANDOVER || stage == Stage.RETURNED) { stage = Stage.WRITING; attempt = null }
        }
        if (reader.account.isNotEmpty()) return back()
        reader.leaveForm {
            coming = true
            with {
                try { if (known(owner)) back() else reader.say("Couldn’t check who is signed in. Try again.") }
                finally { coming = false }
            }
        }
    }

    fun leave() {
        if (busy) return
        stage = Stage.WRITING
        twin = null
        attempt = null
        fresh = false
    }

    /** Someone else is signed in, or nobody. The draft and its open attempt stay stored with the one who wrote them. */
    fun forget() {
        job?.cancel()
        job = null
        stage = Stage.WRITING
        twin = null
        warned = ""
        unnamed = null
        coming = false
        attempt = null
        fresh = false
    }

    private fun work(first: Stage, stopped: () -> Stage, step: suspend () -> Stage) {
        val scope = reader.foreground() ?: return
        if (busy) return
        stage = first
        val next = scope.launch(start = CoroutineStart.LAZY) {
            var end: Stage? = null
            try { end = step() }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { }
            finally {
                // A job that was dropped has nothing more to say.
                if (job === coroutineContext.job) {
                    stage = end ?: stopped()
                    if (reader.path != "@post") when (stage) {
                        Stage.UNSURE, Stage.UNLISTED -> reader.say("Your post may not have been sent", "Look") { reader.open("@post") }
                        Stage.HANDOVER, Stage.RETURNED, Stage.FAILED -> reader.say("Your post was not sent", "Look") { reader.open("@post") }
                        else -> Unit
                    }
                }
            }
        }
        // It can end before it returns here, and then it has to know itself already.
        job = next
        next.start()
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
        named(owner, 800) || reader.library.session.loadPath("primary", "/newest") && named(owner, 10000)

    /** The new submission that is this post, and whether everything it could be was read. */
    private class Sight(val id: String?, val whole: Boolean)

    private suspend fun look(next: Attempt): Sight = withTimeoutOrNull(15000) {
        val first = seek(next)
        // The site can take a moment to list a post.
        if (first.id != null || !first.whole) first else { delay(1500); seek(next) }
    } ?: Sight(null, false)

    /** The exact link proves it. Without one, a title is not enough and the text has to match. */
    private suspend fun seek(next: Attempt): Sight {
        val before = next.after.toBigIntegerOrNull() ?: return Sight(null, false)
        val list = reader.siteLists?.proof(next.owner, "submitted") ?: return Sight(null, false)
        val later = list.items.filter { it.text("submitter") == next.owner && (it.text("id").toBigIntegerOrNull() ?: before) > before }
        val link = next.post.text("url")
        val title = next.post.text("title")
        var whole = list.whole
        if (link.isNotEmpty()) later.firstOrNull { exactLink(link, it.text("articleUrl")) }?.let { return Sight(it.text("id"), true) }
        else for (story in later.filter { it.text("title").trim() == title }.take(3)) {
            val page = reader.people.item(next.owner, story.text("id"))
            if (page == null) whole = false
            else if (page.optJSONObject("story")?.text("submitter") == next.owner && publishedAs(next.post.text("text"), page.optJSONArray("text")))
                return Sight(story.text("id"), true)
        }
        return Sight(null, whole)
    }

    /** Takes this attempt off the draft and off the record of actions. The words stay. */
    private suspend fun close(next: Attempt) {
        next.editor.settle(next.id, false)
        reader.actions.clear(next.id)
    }

    private suspend fun arrived(next: Attempt, id: String): Stage {
        // One write closes the attempt and clears the words that were sent. Anything written since stays.
        next.editor.settle(next.id, true)
        attempt = null
        next.tidy()
        withTimeoutOrNull(5000) { reader.actions.clear(next.id) }
        reader.submitted(id, next.editor.words)
        return Stage.WRITING
    }

    /** A story with the same link, looked up in the archive. No answer in time does not hold the post back. */
    private suspend fun earlier(link: String): JSONObject? =
        reader.postsLike(link) { sameLink(link, it.text("articleUrl")) }?.maxByOrNull { it.optLong("publishedAt") }
}

/**
 * One and the same address, letter for letter. Only the slash after a bare host may differ, which means nothing.
 * [sameLink] is looser. It may warn about a link, but it proves nothing.
 */
internal fun exactLink(first: String, second: String): Boolean {
    fun whole(link: String) = articleUri(link)?.let {
        if (it.rawPath.isNullOrEmpty() && it.rawQuery == null && it.rawFragment == null) "$link/" else link
    }
    return whole(first.trim()).let { it != null && it == whole(second.trim()) }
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
