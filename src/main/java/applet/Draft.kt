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

    /** [list] is whole. The drafts of that person which it could not name before go on it now, and none of them left here. */
    internal fun relist(list: DraftIndex) = drafts.values.forEach { if (it.isOn(list)) it.relist() }

    fun editor(address: String): Draft = drafts.getOrPut(address) {
        if (drafts.size >= 8) {
            drafts.entries.firstOrNull { !it.value.pending && !it.value.unlisted }?.let { drafts.remove(it.key) }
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
    // Only an attempt that says so itself has words nobody worked on since. Earlier versions kept no such history,
    // so what they left without this mark may hold words that were written again.
    if (source.optBoolean("untouched") && source.optJSONObject("sent") != null) put("untouched", true)
    if (source.text("to").isNotEmpty()) put("to", source.text("to"))
    source.optJSONObject("sent")?.let { sent ->
        put("sent", JSONObject().apply {
            for (field in SENT) put(field, sent.text(field))
            // An earlier version kept this. It proves nothing here, and it stays until the attempt is closed.
            sent.opt("before")?.let { put("before", it) }
        })
    }
}

/**
 * Whether a stored record is a draft this version understands. One that isn't would look empty here, and an empty draft
 * leaves the list and is written over.
 */
private fun understood(record: JSONObject): Boolean {
    for (key in record.keys()) {
        val value = record.get(key)
        val fits = when (key) {
            in WORDS, "to" -> value is String
            "reviewed", "untouched" -> value is Boolean
            "sent" -> value is JSONObject
            else -> true
        }
        if (!fits) return false
    }
    return kept(canonical(record)) || record.keys().asSequence().all { it in WORDS || it in listOf("to", "reviewed", "untouched") }
}

/** What a record says that was read, for the person who has to know whether a draft is there. */
internal fun holdsWords(record: JSONObject) = !understood(record) || kept(canonical(record))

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

internal enum class ReplyTarget(val title: String, val place: String) {
    STORY("Comment", "Comment on this same story"),
    COMMENT("Reply", "Reply on this same comment"),
    UNKNOWN("Draft", "The original item")
}

/**
 * The words someone is working on, and beside them the one attempt to send them that has no known end. They are kept
 * in one record so that one write can settle both, but nothing done to the words ever removes the attempt.
 */
class Draft(private val address: String) {
    private var client: Session? = null
    private var scope: CoroutineScope? = null
    private var writer: Job? = null
    /** The write whose end is not known. It may have arrived, also after it failed, until storage was read again. */
    private var inFlight by mutableStateOf<String?>(null)
    private var interrupted: String? = null
    var alternative by mutableStateOf<JSONObject?>(null)
        private set
    /** The title another app gave with its link, as long as this draft is in memory. */
    var shared = ""
    val conflict get() = alternative != null
    val pending get() = ready && (saved != value.toString() || writer?.isActive == true || inFlight != null || conflict || hidden)

    private var index: DraftIndex? = null
    private var name = ""
    /** The phone has stored that this draft is on the list of drafts. */
    internal var listed by mutableStateOf(false)
        private set
    /**
     * The list is damaged and can't take this name until the person has it repaired. The words are stored all the same,
     * and the pages say what is wrong.
     */
    private var apart by mutableStateOf(false)
    /** The write that is running has asked the list already. After a repair it asks again. */
    private var asked = false
    /** The words are stored, and only the page they were written on leads to them. */
    internal val unlisted get() = apart && stored && !listed
    /** The words that were kept here while the list could not take their name. */
    private var parted by mutableStateOf<String?>(null)
    /** Someone kept these very words, and they are stored, but no list leads to them. Newer words have to be kept again. */
    internal val stranded get() = parted != null && unlisted && saved == value.toString() && fieldsOf(value).toString() == parted
    /** How often that was said. */
    internal var strands by mutableIntStateOf(0)
        private set
    internal fun strand() {
        if (!unlisted || pending) return
        parted = fieldsOf(value).toString()
        strands++
    }
    /** The words are stored, but the list of drafts would not lead to them. */
    private val hidden get() = index != null && stored && !listed && !apart

    internal fun isOn(list: DraftIndex) = index?.same(list) == true

    /** Asks the list again. A damaged one stays as it is. */
    internal fun relist() {
        asked = false
        if (apart) save()
    }

    /** From now on [list] names this draft as [target] for as long as there is something in it. */
    internal fun listIn(list: DraftIndex, target: String) {
        if (index != null) return
        listed = target in list.entries()
        name = target
        index = list
        if (hidden) save()
    }

    private suspend fun list(present: Boolean): Boolean {
        asked = true
        val done = index?.update(name, present)
        if (present) apart = done == null
        listed = done == true && present
        return listed == present
    }

    /** The words someone chose to keep, or found here. Closing the page asks about others only. */
    private var agreed by mutableStateOf("")
    /** There is something here that nobody has decided about, or that the phone hasn't stored. */
    val undecided get() = fieldsOf(value).toString() != agreed || saved != value.toString() || writing || inFlight != null || conflict || hidden

    /** The person keeps the words that stand here. While it is not known what is stored, there is nothing to agree to. */
    internal fun agree() { if (!pending) agreed = fieldsOf(value).toString() }

    fun bind(session: Session, lifetime: CoroutineScope) {
        client = session
        scope = lifetime
        if (pending || leaving != null) save()
    }

    fun unbind() {
        interrupted = inFlight ?: interrupted
        writer?.cancel()
        writer = null
        writing = false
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

    /**
     * The words someone threw away, until the phone's storage has said whether they are gone. Nothing is written or
     * undone in between, because either could still happen after it.
     */
    var leaving by mutableStateOf<JSONObject?>(null)
        private set
    /** What the page shows: the words someone is working on, or those on their way out, which can't be changed. */
    val shown get() = leaving ?: value
    private var verdict = CompletableDeferred(true)
    /** Storage takes unusually long over [leaving]. */
    var overdue by mutableStateOf(false)
        private set
    /** Storage is being asked right now. */
    var writing by mutableStateOf(false)
        private set

    /**
     * Throws the words away and returns once storage has answered: true when they are gone, false when they are still
     * stored, and then they are back here too. [late] is called when that answer takes long.
     */
    suspend fun discarded(late: () -> Unit): Boolean {
        if (!ready || conflict || leaving != null) return false
        val answer = CompletableDeferred<Boolean>()
        verdict = answer
        overdue = false
        leaving = value
        discard()
        return withTimeoutOrNull(5000) { answer.await() } ?: run {
            if (!answer.isCompleted) { overdue = true; late() }
            answer.await()
        }
    }

    /** What storage holds is known, so the words that were thrown away are either gone or back. */
    private fun answered() {
        val before = leaving ?: return
        if (!conflict && inFlight != null) return
        // With somebody else's edit there now, the choice is between that and these words, not an empty page.
        val gone = !conflict && saved == value.toString()
        if (!gone) { value = before; edits++ }
        if (saved == value.toString()) failure = ""
        leaving = null
        verdict.complete(gone)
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
            val source = record?.value ?: JSONObject()
            check(understood(source))
            revision = record?.revision
            value = canonical(source)
            saved = value.toString()
            agreed = fieldsOf(value).toString()
            ready = true
            failure = ""
            // A list that was not stored in time, or names a draft that is empty by now, is put right.
            if (index != null && listed != stored) save()
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { failure = "Couldn’t read the draft. Reopen to try again." }
    }

    fun edit(field: String, text: String) {
        if (!ready || leaving != null) return
        value = canonical(JSONObject(value.toString()).apply {
            // The question about what was handed over steps aside for new words. The attempt itself stays.
            // What an earlier version asked about has no attempt beside it, so only an answer ends that question.
            if (field in WORDS && text(field) != text) {
                if (sent != null) { remove("reviewed"); remove("untouched") }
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
        if (!ready || conflict || leaving != null || sent != null || unknown) return false
        value = canonical(JSONObject(value.toString()).put("sent", attempt).put("reviewed", true).put("untouched", true))
        finishWrite()
        val id = attempt.text("id")
        if (!conflict && inFlight == null && saved.isNotEmpty() && JSONObject(saved).optJSONObject("sent")?.text("id") == id) return true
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
            // and those are theirs to keep, also when the applet was closed in between or nobody noted it down.
            val untouched = remove("untouched") == true
            if (gone && untouched && fieldsOf(this).toString() == fieldsOf(attempt).toString()) {
                for (field in WORDS) put(field, "")
                remove("to")
                edits++
            }
        })
        alternative?.let { other ->
            if (other.optJSONObject("sent")?.text("id") == id)
                alternative = canonical(JSONObject(other.toString()).apply { remove("sent"); remove("reviewed"); remove("untouched") })
        }
    }

    /**
     * Closes the attempt [id] in one write. When it is [gone] to the site its words leave with it, but only if it is
     * on record that nobody worked on them since. Returns whether this very attempt was open and that is stored. If it is not, it is open again.
     */
    internal suspend fun settle(id: String, gone: Boolean): Boolean {
        // Its words are being thrown away, and how that ends decides what stands here.
        if (leaving != null) return false
        val before = value
        // No attempt here has that name, so nothing was closed.
        val open = sent?.takeIf { it.text("id") == id } ?: return false
        drop(id, gone)
        val after = value.toString()
        finishWrite()
        if (!pending) return true
        if (sent == null) {
            value = if (value.toString() == after) before
            else canonical(JSONObject(value.toString()).put("sent", open).put("reviewed", true).apply { remove("untouched") })
            edits++
        }
        return false
    }

    /** Asks again about the attempt that is still open. */
    internal fun remind() {
        if (sent == null || leaving != null || value.optBoolean("reviewed")) return
        value = canonical(JSONObject(value.toString()).put("reviewed", true))
        save()
    }

    suspend fun markReviewed(): Boolean {
        if (!ready || conflict || pending || leaving != null) return false
        value = canonical(JSONObject(value.toString()).put("reviewed", true))
        finishWrite()
        return !pending && !conflict && value.optBoolean("reviewed")
    }

    /** The person answered the question. An attempt that is still open stays beside the words. */
    fun resumeEditing() {
        if (leaving != null) return
        value = JSONObject(value.toString()).apply { remove("reviewed") }
        save()
    }

    /** Older drafts without an author can belong to either a story or a comment. */
    val whom get() = (leaving ?: if (words) value else sent ?: value).text("to").ifEmpty { value.text("to") }

    /** The matching item page tells this editor what it answers. Keep the existing storage format. */
    internal var parent by mutableStateOf(ReplyTarget.UNKNOWN)
    internal val replyTarget get() = if (parent == ReplyTarget.UNKNOWN && whom.isNotEmpty()) ReplyTarget.COMMENT else parent

    /** Remembers whom a reply is for, so the list of drafts can say it. */
    fun address(author: String) {
        if (author.isNotEmpty() && value.text("to") != author) edit("to", author)
    }

    /**
     * Puts [earlier] words back, or other ones in. An attempt that is open now stays as it is. Words the person had
     * already [decided] to keep are not asked about again.
     */
    fun restore(earlier: JSONObject, decided: Boolean = false) {
        if (!ready || leaving != null) return
        val asked = unknown || earlier.optBoolean("reviewed") && earlier.optJSONObject("sent") == null
        value = canonical(JSONObject(earlier.toString()).also { hold(it, sent); if (asked) it.put("reviewed", true) })
        if (decided) agreed = fieldsOf(value).toString()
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
        draft.remove("untouched")
        if (open != null) draft.put("sent", open).put("reviewed", true)
    }

    fun resolve(useStored: Boolean) {
        val stored = alternative ?: return
        val open = sent ?: stored.optJSONObject("sent")
        alternative = null
        val asked = value.optBoolean("reviewed") || stored.optBoolean("reviewed")
        fun JSONObject.attempt() = optJSONObject("sent")?.text("id")
        val untouched = value.optBoolean("untouched") && stored.optBoolean("untouched") &&
            value.attempt() == stored.attempt() && fieldsOf(value).toString() == fieldsOf(stored).toString()
        value = canonical(JSONObject((if (useStored) stored else value).toString()).put("sent", open).put("reviewed", asked)
            .put("untouched", untouched))
        edits++
        failure = ""
        save()
    }

    private suspend fun reconcile(session: Session) {
        val record = session.get("drafts", address, Json)
        currentCoroutineContext().ensureActive()
        // Storage may reorder object fields. Compare a canonical draft, never raw JSON.
        val source = record?.value ?: JSONObject()
        check(understood(source))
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
        val lifetime = scope ?: return
        val next = lifetime.launch(start = CoroutineStart.LAZY) {
            try {
                if (inFlight != null) reconcile(session)
                var retried = false
                var wrote = false
                asked = false
                while (!conflict && (saved != value.toString() || index != null && listed != stored && !(apart && asked))) {
                    if (saved == value.toString()) {
                        // Nobody changed anything here. Opening a draft leaves a damaged list as it is.
                        asked = true
                        if (!wrote && index?.damaged() == true) { apart = true; continue }
                        // A name too many costs the list of drafts one look. A missing one hides somebody's words.
                        if (!list(stored) && stored && !apart) throw IllegalStateException("The list of drafts was not stored")
                        continue
                    }
                    // The name comes first, so the process can end anywhere after it and the words are still found.
                    if (index != null && kept(value) && !listed && !list(true) && !apart) throw IllegalStateException("The list of drafts was not stored")
                    val copy = value
                    inFlight = copy.toString()
                    try {
                        revision = session.put("drafts", address, copy, revision, Json)
                        ensureActive()
                        saved = copy.toString()
                        wrote = true
                        inFlight = null
                        interrupted = null
                    } catch (e: CancellationException) { throw e }
                    catch (e: Exception) {
                        ensureActive()
                        // Read back what is there, also after the last try. A write that failed can have arrived.
                        reconcile(session)
                        if (retried && !conflict && saved != value.toString()) throw e
                        retried = true
                    }
                }
                if (!conflict) failure = ""
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { failure = "Draft not saved. Copy it before leaving." }
            finally {
                // A job that was dropped knows nothing. The next one asks storage first.
                if (writer === coroutineContext.job) { writing = false; if (!coroutineContext.job.isCancelled) answered() }
            }
        }
        // It can end before it returns here, and then it has to know itself already.
        writer = next
        writing = true
        next.start()
    }
}
