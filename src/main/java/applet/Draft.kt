package applet

import androidx.compose.runtime.*
import computer.nirvana.moksha.sdk.Session
import kotlinx.coroutines.*
import org.json.JSONObject

/** Keep unsaved edits across configuration changes without serializing them into a Bundle. */
class DraftStore : androidx.lifecycle.ViewModel() {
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

/** A draft with its fields in one order, so two copies can be compared as text. */
private fun canonical(source: JSONObject) = JSONObject().apply {
    for (field in listOf("title", "url", "text")) put(field, source.text(field))
    if (source.optBoolean("reviewed")) put("reviewed", true)
    if (source.text("to").isNotEmpty()) put("to", source.text("to"))
}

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

    private var revision: String? = null
    var value by mutableStateOf(JSONObject())
        private set
    var failure by mutableStateOf("")
        private set
    var saved by mutableStateOf("")
        private set
    var ready by mutableStateOf(false)
        private set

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
        value = canonical(JSONObject(value.toString()).put(field, text))
        save()
    }

    suspend fun markReviewed(): Boolean {
        if (!ready || conflict || pending) return false
        value = canonical(JSONObject(value.toString()).put("reviewed", true))
        finishWrite()
        return !pending && !conflict && value.optBoolean("reviewed")
    }

    fun resumeEditing() {
        value = JSONObject(value.toString()).apply { remove("reviewed") }
        save()
    }

    /** Remembers whom a reply is for, so the list of drafts can say it. */
    fun address(author: String) {
        if (author.isNotEmpty() && value.text("to") != author) edit("to", author)
    }

    /** Brings back what [discard] took away. */
    fun restore(earlier: JSONObject) {
        if (!ready) return
        value = canonical(earlier)
        save()
    }

    fun discard() {
        value = JSONObject().put("title", "").put("url", "").put("text", "")
        save()
    }

    fun resolve(useStored: Boolean) {
        val stored = alternative ?: return
        alternative = null
        if (useStored) value = stored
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
