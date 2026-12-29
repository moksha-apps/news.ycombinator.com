package applet

import androidx.compose.runtime.*
import computer.nirvana.moksha.sdk.Session
import kotlinx.coroutines.*
import org.json.JSONObject

/** Keep unsaved edits across configuration changes without serializing them into a Bundle. */
class DraftStore : androidx.lifecycle.ViewModel() {
    internal val desk = Desk()
    private val drafts = linkedMapOf<String, Draft>()
    private var session: Session? = null
    private var lifetime: CoroutineScope? = null

    fun bind(client: Session, scope: CoroutineScope) {
        session = client
        lifetime = scope
        drafts.values.forEach { it.bind(client, scope) }
    }

    fun unbind() {
        drafts.values.forEach { it.unbind() }
        lifetime = null
        session = null
    }

    fun editor(address: String): Draft = drafts.getOrPut(address) {
        if (drafts.size >= 8) {
            drafts.entries.firstOrNull { !it.value.pending }?.let { drafts.remove(it.key) }
        }
        Draft(address).apply { bind(requireNotNull(session), requireNotNull(lifetime)) }
    }

    suspend fun flush(): Boolean {
        for (draft in drafts.values.toList()) draft.finishWrite()
        return drafts.values.none { it.pending }
    }
}

private val WORDS = listOf("title", "url", "text")
private val SENT = listOf("id") + WORDS + "after"

/** A draft with its fields in one order, so two copies can be compared as text. */
private fun canonical(source: JSONObject) = JSONObject().apply {
    for (field in WORDS) put(field, source.text(field))
    if (source.optBoolean("reviewed")) put("reviewed", true)
    if (source.optBoolean("touched")) put("touched", true)
    if (source.text("to").isNotEmpty()) put("to", source.text("to"))
    source.optJSONObject("sent")?.let { sent ->
        put("sent", JSONObject().apply {
            for (field in SENT) put(field, sent.text(field))
            // An earlier version kept this. It proves nothing here, and it stays until the attempt is closed.
            sent.opt("before")?.let { put("before", it) }
        })
    }
}

/** The words of a draft exactly as they stand. */
internal fun fieldsOf(draft: JSONObject) = JSONObject().apply { for (field in WORDS) put(field, draft.text(field)) }
/** The words of a draft as they are sent. */
internal fun wordsOf(draft: JSONObject) = fieldsOf(draft).apply {
    put("title", text("title").trim())
    put("url", text("url").trim())
    if (text("text").isBlank()) put("text", "")
}
private fun written(draft: JSONObject) = WORDS.any { draft.text(it).isNotBlank() }
private fun kept(draft: JSONObject) = written(draft) || draft.optJSONObject("sent") != null || draft.optBoolean("reviewed")

/**
 * The words someone is working on, and beside them the one attempt to send them that has no known end. They are kept
 * in one record so that one write can settle both, but nothing done to the words ever removes the attempt.
 */
class Draft(private val address: String) {
    private var client: Session? = null
    private var scope: CoroutineScope? = null
    private var writer: Job? = null
    private var inFlight: String? = null
    private var interrupted: String? = null
    var alternative by mutableStateOf<JSONObject?>(null)
        private set
    /** The title another app gave with its link, as long as this draft is in memory. */
    var shared = ""
    val conflict get() = alternative != null
    val pending get() = ready && (saved != value.toString() || writer?.isActive == true || conflict)

    fun bind(session: Session, lifetime: CoroutineScope) {
        client = session
        scope = lifetime
        if (pending || inFlight != null) save()
    }

    fun unbind() {
        interrupted = inFlight ?: interrupted
        writer?.cancel()
        writer = null
        client = null
        scope = null
    }

    suspend fun finishWrite() {
        if (pending) save()
        writer?.join()
    }

    /** Whether the phone has these words now. It waits for that, but not for ever. */
    suspend fun confirmed(): Boolean {
        withTimeoutOrNull(5000) { finishWrite() }
        return ready && !pending
    }

    /** Throws the words away. If the phone can't store that they come back, for they would at the next start anyway. */
    suspend fun discarded(): Boolean {
        val before = value
        discard()
        val empty = value
        if (confirmed()) return true
        if (value === empty) restore(before)
        return false
    }

    private var revision: String? = null
    var value by mutableStateOf(JSONObject())
        private set
    var failure by mutableStateOf("")
        private set
    var saved by mutableStateOf("")
        private set
    var ready by mutableStateOf(false)
        private set
    /** Counts every change to the words, so a tap can tell whether they are still the ones it was for. */
    var edits by mutableIntStateOf(0)
        private set
    /** There is something to go on writing. */
    val words get() = written(value)
    /** There are words, or a question about sending them that is still open. */
    val kept get() = kept(value)
    /** The same, for what the phone has stored. */
    val stored get() = saved.isNotEmpty() && kept(JSONObject(saved))

    suspend fun load() {
        if (ready) return
        try {
            val record = requireNotNull(client).get("drafts", address, Json)
            revision = record?.revision
            val source = record?.value ?: JSONObject()
            value = canonical(source)
            saved = value.toString()
            ready = true
            failure = ""
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { failure = "Couldn’t read the draft. Reopen to try again." }
    }

    fun edit(field: String, text: String) {
        if (!ready) return
        value = canonical(JSONObject(value.toString()).apply {
            // The question about what was handed over steps aside for new words. The attempt itself stays.
            // What an earlier version asked about has no attempt beside it, so only an answer ends that question.
            if (field in WORDS && text(field) != text) {
                if (sent != null) { remove("reviewed"); put("touched", true) }
                edits++
            }
            put(field, text)
        })
        save()
    }

    /**
     * What was handed to the site and is not settled yet: the words, and the newest item the person had there before
     * it. That is empty when it could not be read, and then nothing found later proves that this was sent.
     */
    val sent: JSONObject? get() = value.optJSONObject("sent")
    /** An earlier version opened the site with these words and kept no attempt. Whether they were sent is not known. */
    val unknown get() = sent == null && value.optBoolean("reviewed")

    /** Keeps [attempt] with the draft. Returns whether it is stored, which comes before anything is sent. */
    internal suspend fun record(attempt: JSONObject): Boolean {
        if (!ready || conflict || sent != null || unknown) return false
        value = canonical(JSONObject(value.toString()).put("sent", attempt).put("reviewed", true))
        finishWrite()
        val id = attempt.text("id")
        if (!conflict && saved.isNotEmpty() && JSONObject(saved).optJSONObject("sent")?.text("id") == id) return true
        // Nothing is sent without a record, so there is nothing to look for either.
        drop(id, false)
        save()
        return false
    }

    private fun drop(id: String, gone: Boolean) {
        val attempt = sent?.takeIf { it.text("id") == id } ?: return
        value = canonical(JSONObject(value.toString()).apply {
            remove("sent")
            remove("reviewed")
            // Only the words that were sent leave. Whoever worked on them since may have ended up with the same ones,
            // and those are theirs to keep, also when the applet was closed in between.
            val worked = remove("touched") == true
            if (gone && !worked && fieldsOf(this).toString() == fieldsOf(attempt).toString()) {
                for (field in WORDS) put(field, "")
                remove("to")
                edits++
            }
        })
        alternative?.let { other ->
            if (other.optJSONObject("sent")?.text("id") == id)
                alternative = canonical(JSONObject(other.toString()).apply { remove("sent"); remove("reviewed"); remove("touched") })
        }
    }

    /**
     * Closes the attempt [id] in one write. When it is [gone] to the site its words leave with it, but only if nobody
     * worked on them since. Returns whether this very attempt was open and that is stored. If it is not, it is open again.
     */
    internal suspend fun settle(id: String, gone: Boolean): Boolean {
        val before = value
        // No attempt here has that name, so nothing was closed.
        val open = sent?.takeIf { it.text("id") == id } ?: return false
        drop(id, gone)
        val after = value.toString()
        finishWrite()
        if (!pending) return true
        if (sent == null) {
            value = if (value.toString() == after) before
            else canonical(JSONObject(value.toString()).put("sent", open).put("reviewed", true).put("touched", true))
            edits++
        }
        return false
    }

    /** Asks again about the attempt that is still open. */
    internal fun remind() {
        if (sent == null || value.optBoolean("reviewed")) return
        value = canonical(JSONObject(value.toString()).put("reviewed", true))
        save()
    }

    suspend fun markReviewed(): Boolean {
        if (!ready || conflict || pending) return false
        value = canonical(JSONObject(value.toString()).put("reviewed", true))
        finishWrite()
        return !pending && !conflict && value.optBoolean("reviewed")
    }

    /** The person answered the question. An attempt that is still open stays beside the words. */
    fun resumeEditing() {
        value = JSONObject(value.toString()).apply { remove("reviewed") }
        save()
    }

    /** Remembers whom a reply is for, so the list of drafts can say it. */
    fun address(author: String) {
        if (author.isNotEmpty() && value.text("to") != author) edit("to", author)
    }

    /** Puts [earlier] words back, or other ones in. An attempt that is open now stays as it is. */
    fun restore(earlier: JSONObject) {
        if (!ready) return
        val asked = unknown || earlier.optBoolean("reviewed") && earlier.optJSONObject("sent") == null
        value = canonical(JSONObject(earlier.toString()).also { hold(it, sent); if (asked) it.put("reviewed", true) })
        edits++
        save()
    }

    /** Throws the words away. An open question about sending them stays, for only an answer ends that. */
    fun discard() {
        val open = sent
        val asked = unknown
        value = canonical(JSONObject().also {
            if (open != null || asked) it.put("to", value.text("to"))
            hold(it, open)
            if (asked) it.put("reviewed", true)
        })
        edits++
        save()
    }

    private fun hold(draft: JSONObject, open: JSONObject?) {
        draft.remove("reviewed")
        draft.remove("sent")
        draft.remove("touched")
        if (open != null) draft.put("sent", open).put("reviewed", true).put("touched", true)
    }

    fun resolve(useStored: Boolean) {
        val stored = alternative ?: return
        val open = sent ?: stored.optJSONObject("sent")
        alternative = null
        val asked = value.optBoolean("reviewed") || stored.optBoolean("reviewed")
        val worked = value.optBoolean("touched") || stored.optBoolean("touched") || fieldsOf(value).toString() != fieldsOf(stored).toString()
        value = canonical(JSONObject((if (useStored) stored else value).toString()).put("sent", open).put("reviewed", asked)
            .put("touched", open != null && worked))
        edits++
        failure = ""
        save()
    }

    private suspend fun reconcile(session: Session) {
        val record = session.get("drafts", address, Json)
        currentCoroutineContext().ensureActive()
        // Storage may reorder object fields. Compare a canonical draft, never raw JSON.
        val source = record?.value ?: JSONObject()
        val stored = canonical(source)
        val encoded = stored.toString()
        revision = record?.revision
        if (encoded != saved && encoded != value.toString() && encoded != inFlight && encoded != interrupted) {
            alternative = stored
            failure = "Another edit was saved. Choose which draft to keep."
        }
        saved = encoded
        inFlight = null
    }

    fun save() {
        if (writer?.isActive == true || !ready || conflict) return
        val session = client ?: return
        writer = scope?.launch {
            try {
                if (inFlight != null) reconcile(session)
                var retried = false
                while (!conflict && saved != value.toString()) {
                    val copy = value
                    inFlight = copy.toString()
                    try {
                        revision = session.put("drafts", address, copy, revision, Json)
                        ensureActive()
                        saved = copy.toString()
                        inFlight = null
                        interrupted = null
                    } catch (e: CancellationException) { throw e }
                    catch (e: Exception) {
                        ensureActive()
                        if (retried) throw e
                        retried = true
                        reconcile(session)
                    }
                }
                if (!conflict) failure = ""
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { failure = "Draft not saved. Copy it before leaving." }
        }
    }
}
