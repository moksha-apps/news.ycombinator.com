package applet

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import computer.nirvana.moksha.runtime.Submission
import computer.nirvana.moksha.sdk.Session
import java.security.MessageDigest
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.json.JSONObject

internal data class Decision(val label: String, val command: String, val target: String, val args: JSONObject, val owner: String,
                    val wish: Wish? = null, val page: String? = null, val undo: (() -> Unit)? = null,
                    val proof: Proof? = null,
                    /** Names the one attempt this decision may become, so its record can be found again. */
                    val id: String = UUID.randomUUID().toString())

/** How an action ended. UNSURE means it may have reached the site, so it must not simply be sent again. */
internal enum class Fate { DONE, NOT_SENT, UNSURE }

/** For an action that leaves the page: [seen] reads the site to find out whether it took hold, [told] hears the answer. */
internal class Proof(val seen: (suspend () -> Boolean)?, val told: (Fate) -> Unit)

/** A mark turned on or off, with the state and score it had before. */
internal class Wish(val key: String, val on: Boolean, val was: Boolean, val score: Int?, val done: String)

internal enum class CommentMark(val on: String, val off: String, val command: String, val offered: String, val seen: String,
                                val done: String, val undone: String, val purpose: String) {
    DOWNVOTE("downvote", "undown", "setDownvoted", "canDownvote", "downvoted", "Downvoted", "Downvote removed", "vote"),
    FLAG("flag-comment", "unflag-comment", "setCommentFlagged", "canFlagComment", "flagged", "Flagged", "Flag removed", "flag"),
    VOUCH("vouch", "unvouch", "setVouched", "canVouch", "vouched", "You vouched for this comment", "Vouch taken back", "vouch"),
}

/** Persist only the identifiers for receipt lookup, never website controls or draft text. */
class Actions(private val reader: Reader) {
    lateinit var client: Session
    internal var decision by mutableStateOf<Decision?>(null)
    var prepared by mutableStateOf("")
    var failedReply by mutableStateOf("")
        private set
    private var preparedDigest = ""
    fun matchesReply(target: String, text: String) = prepared == target && preparedDigest == key(text)
    fun draftKey(owner: String, target: String) = key("$owner/$target")
    var busy by mutableStateOf(false)
    /** True while a receipt is only looked up. The person asked for nothing, so nothing is shown. */
    var quiet by mutableStateOf(false)
        private set
    var message by mutableStateOf("")
    var review by mutableStateOf<Submission?>(null)
    /** What the person last chose, shown before the site answers and taken back if it does not agree. */
    private val wishes = mutableStateMapOf<String, Wish>()
    private val queue = ArrayDeque<Decision>()
    /** An action left the site on another page than the one the list came from. */
    private var astray = false

    /** The vote as the screen should show it. [Vote.act] is null where this row cannot take one. */
    internal fun voteOf(row: JSONObject, done: String = "Upvoted"): Vote {
        val id = row.text("id")
        val wish = wishes["vote:$id"]
        val on = wish?.on ?: row.optBoolean("voted")
        val score = count(row.text("score")).toIntOrNull()
        // The site leaves its number alone until the page loads again, so the person's own vote is counted here.
        val shown = if (score != null && wish != null && wish.score == score && wish.on != wish.was) score + (if (on) 1 else -1) else score
        // A row from another page of the list, from search or from Saved is voted on at its own page.
        val away = row.optBoolean("earlier") || reader.path.startsWith("@")
        val own = reader.account.isNotEmpty() && reader.account in listOf(row.text("submitter"), row.text("author"))
        val possible = !own && (reader.signedOut || reader.account.isEmpty() || on || away || row.optBoolean("canVote"))
        return Vote(on, shown, if (!possible) null else ({
            mark(Wish("vote:$id", !on, wish?.was ?: on, wish?.score ?: score, if (!on) done else if (reader.route == "/item") "Vote removed" else "Vote taken back"),
                "vote", "setVoted", (if (on) "unvote:" else "vote:") + id, JSONObject().put("id", id).put("voted", !on),
                if (away) "/item?id=$id" else null) { voteOf(row, done).act?.invoke() }
        }))
    }

    fun favoriteOf(row: JSONObject) = wishes["favorite:" + row.text("id")]?.on ?: row.optBoolean("canUnfavorite")
    fun hidden(id: String) = wishes["hide:$id"]?.on

    fun favorite(row: JSONObject, on: Boolean) {
        val id = row.text("id")
        val here = row.optBoolean("canFavorite") || row.optBoolean("canUnfavorite")
        mark(Wish("favorite:$id", on, !on, null, if (on) "Added to your public favorites" else "Removed from your favorites"),
            "keep favorites", "setFavorite", (if (on) "favorite:" else "unfavorite:") + id, JSONObject().put("id", id).put("undo", !on),
            if (here) null else "/item?id=$id") { favorite(row, !on) }
    }

    /** The story's own page shows whether it is hidden. In a list the row only disappears, which proves nothing. */
    fun hide(row: JSONObject, on: Boolean) {
        val id = row.text("id")
        mark(Wish("hide:$id", on, !on, null, if (on) "Story hidden" else "Story is back in your lists"), "hide stories", "setHidden",
            (if (on) "hide:" else "unhide:") + id, JSONObject().put("id", id).put("undo", !on),
            if (reader.path == "/item?id=$id") null else "/item?id=$id") { hide(row, !on) }
    }

    fun flag(row: JSONObject) {
        val id = row.text("id")
        mark(Wish("flag:$id", true, false, null, "Flagged"), "flag", "setFlagged", "flag:$id",
            JSONObject().put("id", id).put("undo", false), null, null)
    }

    /** One of the marks a reader can leave on a comment, as the screen should show it. */
    internal fun has(kind: CommentMark, row: JSONObject) = wishes[kind.on + ":" + row.text("id")]?.on ?: row.optBoolean(kind.seen)

    internal fun set(kind: CommentMark, row: JSONObject, on: Boolean) {
        val id = row.text("id")
        // In a thread the site shows only some of its controls. The comment's own page has them all.
        val here = !reader.path.startsWith("@") && (if (on) row.optBoolean(kind.offered) else row.optBoolean(kind.seen))
        mark(Wish(kind.on + ":" + id, on, !on, null, if (on) kind.done else kind.undone), kind.purpose, kind.command,
            (if (on) kind.on else kind.off) + ":" + id, JSONObject().put("id", id).put("undo", !on),
            if (here) null else "/item?id=$id") { set(kind, row, !on) }
    }

    private fun mark(wish: Wish, purpose: String, command: String, target: String, args: JSONObject, page: String?, undo: (() -> Unit)?) {
        when {
            reader.signedOut -> { reader.needs = purpose; return }
            reader.account.isEmpty() -> { reader.say("Still checking your account. Try again in a moment."); return }
            review != null -> { reader.say("Check the last action first. It is waiting above."); return }
        }
        val choice = Decision(wish.done, command, target, args, reader.account, wish, page, undo)
        // The mark is made on another page, which takes the place of a form that is open.
        if (page != null && reader.holdsForm) return reader.leaveForm { mark(wish, purpose, command, target, args, page, undo) }
        wishes[wish.key] = wish
        // Changing your mind before the first tap was sent leaves nothing to send.
        if (queue.removeAll { it.wish?.key == wish.key }) return
        if (busy) queue.addLast(choice) else run(choice, false)
    }

    private fun next() {
        if (review != null) {
            queue.forEach { wishes.remove(it.wish?.key) }
            queue.clear()
        }
        val choice = queue.removeFirstOrNull()
        if (choice != null) run(choice, false)
        else if (astray) {
            astray = false
            reader.reload()
        }
    }
    private var generation = 0L
    private var job: Job? = null

    private var logout: Submission? = null
    /** True while the person is signing out, so the end of the session is no surprise. */
    val leaving get() = logout != null && android.os.SystemClock.elapsedRealtime() <= logoutDeadline
    private var logoutDeadline = 0L
    private var observedLogout: String? = null

    fun signedOutObserved() {
        val operation = logout ?: return
        logout = null
        if (android.os.SystemClock.elapsedRealtime() > logoutDeadline) return
        observedLogout = operation.submissionId
        message = "Signed out of Hacker News"
    }

    fun verifiedHidden(): Boolean {
        val operation = review ?: return false
        if (operation.command != "setHidden" || !operation.target.startsWith("hide:") ||
            reader.account.isEmpty() || reader.path != "/hidden?id=" + reader.account) return false
        val id = operation.target.substringAfter(':')
        return reader.rows?.singleOrNull { it.text("id") == id }?.optBoolean("canUnhide") == true
    }

    fun verifiedUnhidden(): Boolean {
        val operation = review ?: return false
        if (operation.command != "setHidden" || !operation.target.startsWith("unhide:") ||
            reader.account.isEmpty()) return false
        val id = operation.target.substringAfter(':')
        val story = reader.detail?.optJSONObject("head")?.optJSONObject("story") ?: return false
        return reader.path == "/item?id=$id" && story.text("id") == id &&
            story.optBoolean("canHide") && !story.optBoolean("canUnhide")
    }

    fun invalidate() {
        generation++
        wishes.clear()
        queue.clear()
        astray = false
        prepared = ""
        failedReply = ""
        job?.cancel()
        decision = null
        review = null
        message = ""
        busy = false
        tell(Fate.UNSURE)
    }

    /** Who waits to hear how the running action ends. */
    private var waiting: ((Fate) -> Unit)? = null
    private fun tell(fate: Fate) {
        val hears = waiting ?: return
        waiting = null
        hears(fate)
    }

    /**
     * One step of a longer task, such as filling in a form or sending it. Returns once its end is known. [still] is
     * asked once more right before the step reaches the page, and a no sends nothing.
     */
    internal suspend fun carry(owner: String, command: String, target: String, args: JSONObject,
                               id: String = UUID.randomUUID().toString(), still: () -> Boolean = { true },
                               seen: (suspend () -> Boolean)? = null): Fate {
        if (busy || review != null || owner.isEmpty() || reader.account != owner || reader.foreground() == null) return Fate.NOT_SENT
        val answer = CompletableDeferred<Fate>()
        run(Decision("", command, target, args, owner, proof = Proof(seen) { answer.complete(it) }, id = id), false, current = still)
        return answer.await()
    }

    /** Waits until nothing is running. It answers for nothing: an action that needs a review still needs it. */
    internal suspend fun idle() { snapshotFlow { busy }.first { !it } }

    /** Attempts whose end is known, by their own names. Nothing else is ever closed without being asked about. */
    private val settled = HashSet<String>()

    /**
     * Closes the record of the attempt [id], once the person or the site has said how it ended. Without an account
     * on the page it closes when the account is back. The record of any other action stays.
     */
    internal suspend fun clear(id: String) {
        settled += id
        idle()
        if (reader.account.isEmpty() || review?.submissionId != id) return
        acknowledge()
        idle()
    }

    /** Whether the site's form for [target] holds words already. A page that can't say may hold some. */
    internal suspend fun occupied(target: String, command: String): Boolean = prepared == target || failedReply == target ||
        try { client.actionRevision("primary", command, target) != "0" }
        catch (stopped: CancellationException) { throw stopped }
        catch (_: Exception) { true }

    /** Fills and sends the site's own profile form. [told] hears whether the site shows the new values. */
    internal fun saveProfile(changes: Map<String, String>, proof: suspend () -> Boolean, told: (Boolean) -> Unit): Boolean {
        if (busy || review != null || reader.account.isEmpty()) return false
        val args = JSONObject().apply { changes.forEach { (name, value) -> put(name, value) } }
        run(Decision("Save profile", "saveProfile", "profile", args, reader.account, page = "/user?id=" + reader.account,
            proof = Proof(proof) { told(it == Fate.DONE) }), false)
        return true
    }

    fun ask(label: String, command: String, target: String, args: JSONObject = JSONObject()) {
        if (busy || review != null || reader.account.isEmpty()) return
        reader.storyMenu = null
        decision = Decision(label, command, target, args, reader.account)
    }

    private fun key(name: String) = MessageDigest.getInstance("SHA-256").digest(name.toByteArray())
        .joinToString("") { "%02x".format(it) }

    fun recover() = run(null, false)
    fun acknowledge() = run(null, true)

    fun undoVerifiedHide() {
        if (verifiedHidden()) run(null, true, undoHide = true)
    }
    internal fun confirm(choice: Decision) {
        if (choice != decision || choice.owner != reader.account) return
        decision = null
        run(choice, false)
    }

    fun scroll(command: String, args: JSONObject, current: () -> Boolean, show: (Boolean) -> Unit) {
        run(Decision("", command, "scroll", args, reader.account), false, current = current, show = show)
    }

    private fun run(
        choice: Decision?, acknowledge: Boolean, undoHide: Boolean = false,
        current: () -> Boolean = { true }, show: ((Boolean) -> Unit)? = null
    ) {
        if (busy) return
        val owner = reader.account.ifEmpty { return }
        val scope = reader.foreground() ?: return
        val stamp = generation
        fun ensureCurrent() {
            if (stamp != generation || owner != reader.account) throw CancellationException()
        }
        // Automatic receipt lookup should never hold the UI open.
        val showUntil = if (show == null && choice?.wish == null && choice?.proof == null && (choice != null || acknowledge)) android.os.SystemClock.elapsedRealtime() + 800 else 0L
        var pendingUndo: Decision? = null
        var proved = false
        var sent = false
        // Filling in a form sends nothing.
        val fills = choice?.command in listOf("preparePost", "prepareReply")
        busy = true
        quiet = show != null || choice?.wish != null || choice?.proof != null && fills || (choice == null && !acknowledge)
        message = ""
        waiting = choice?.proof?.told
        job = scope.launch {
            var scrolled = false
            val address = key(owner)
            // Save the decision before releasing the receipt. Recovery retries only the acknowledgement.
            suspend fun finish(operation: Submission, record: JSONObject, revision: String) {
                val saved = if (record.optBoolean("reviewed")) revision else
                    client.put("operations", address, record.put("reviewed", true), revision, Json)
                ensureCurrent()
                client.markReviewed(operation)
                ensureCurrent()
                client.put("operations", address, JSONObject(), saved, Json)
                ensureCurrent()
                review = null
            }
            try {
                val stored = client.get("operations", address, Json)
                ensureCurrent()
                val old = stored?.value
                if (old != null && old.has("submission")) {
                    val previous = Submission(old.optString("context", "primary"), old.getString("command"), old.getString("target"),
                        old.getString("submission"), old.getString("attempt"), old.getString("revision"))
                    if (old.optBoolean("reviewed")) {
                        finish(previous, old, stored.revision)
                        return@launch
                    }
                    val receipt = client.lookup(previous)
                    ensureCurrent()
                    if (receipt == null) {
                        client.put("operations", address, JSONObject(), stored.revision, Json)
                        ensureCurrent()
                        review = null
                        return@launch
                    }
                    if (previous.target == "scroll") {
                        // An interrupted reveal only moves the page. Never repeat the movement.
                        if (receipt.status != "dispatched") finish(previous, old, stored.revision)
                        return@launch
                    }
                    val observed = previous.command == "signOut" && previous.submissionId == observedLogout
                    val over = previous.submissionId in settled
                    if (acknowledge && previous == review || over) {
                        if (undoHide && !verifiedHidden()) {
                            message = "Check Hidden before undoing."
                            return@launch
                        }
                        if (receipt.status == "dispatched") {
                            message = "Hacker News is still working on this. Try again in a moment."
                            return@launch
                        }
                        finish(previous, old, stored.revision)
                        if (observed) observedLogout = null
                        message = if (observed || over) "" else "Reviewed"
                        if (undoHide) {
                            val id = previous.target.substringAfter(':')
                            if (reader.path == "/hidden?id=$owner" &&
                                reader.rows?.singleOrNull { it.text("id") == id }?.optBoolean("canUnhide") == true) {
                                pendingUndo = Decision("Unhide", "setHidden", "unhide:$id",
                                    JSONObject().put("id", id).put("undo", true), owner)
                            } else message = "Open Hidden to unhide this story."
                        }
                    } else {
                        review = previous
                        message = if (observed) "You signed out earlier. Review that session change."
                            else outcome(receipt.status, previous.command)
                    }
                    return@launch
                }
                if (choice == null) return@launch
                if (choice.page != null) {
                    astray = true
                    if (!client.loadPath("primary", choice.page)) {
                        wishes.remove(choice.wish?.key)
                        reader.say("Couldn’t reach Hacker News. Nothing was changed.")
                        return@launch
                    }
                    ensureCurrent()
                }
                if (!client.verifyAccount("primary")) error("Account changed")
                ensureCurrent()
                val baseline = if (choice.command in listOf("setFavorite", "setVoted", "setHidden", "setFlagged",
                        "setDownvoted", "setCommentFlagged", "setVouched", "preparePost", "prepareReply"))
                    client.actionRevision("primary", choice.command, choice.target) else "0"
                ensureCurrent()
                if (baseline != "0" && choice.wish == null) {
                    if (choice.command == "prepareReply") {
                        failedReply = choice.target
                        message = "Check the existing reply before replacing it."
                    } else message = "This item changed. Refresh before trying again."
                    return@launch
                }
                val operation = Submission("primary", choice.command, choice.target, choice.id,
                    UUID.randomUUID().toString(), baseline)
                if (!current()) return@launch
                val record = JSONObject().put("context", operation.context)
                    .put("submission", operation.submissionId).put("attempt", operation.attemptId)
                    .put("command", operation.command).put("target", operation.target).put("revision", baseline)
                val revision = client.put("operations", address, record, stored?.revision, Json)
                ensureCurrent()
                if (!current()) {
                    client.put("operations", address, JSONObject(), revision, Json)
                    return@launch
                }
                if (show == null) review = operation
                if (operation.command == "signOut") {
                    logout = operation
                    logoutDeadline = android.os.SystemClock.elapsedRealtime() + 5000
                }
                val args = if (show != null) choice.args else JSONObject(choice.args.toString()).put("account", owner)
                sent = !fills
                val result = client.perform(operation, args, Json).await()
                if (result.status in listOf("rejected", "cancelled")) sent = false
                ensureCurrent()
                if (show != null) {
                    scrolled = result.status == "confirmed"
                    if (result.status != "dispatched") finish(operation, record, revision)
                    return@launch
                }
                if (choice.proof?.seen != null && result.status !in listOf("rejected", "cancelled")) {
                    for (attempt in 0..2) {
                        if (attempt > 0) delay(1500)
                        proved = try { choice.proof.seen() } catch (stopped: CancellationException) { throw stopped } catch (_: Exception) { false }
                        ensureCurrent()
                        if (proved) break
                    }
                    if (proved && result.status != "dispatched") {
                        finish(operation, record, revision)
                        return@launch
                    }
                }
                if (choice.proof != null && fills) {
                    // The form on the page is what counts, and nothing has left the phone yet.
                    proved = result.status == "confirmed"
                    if (choice.command == "prepareReply") failedReply = if (proved) "" else choice.target
                    if (proved) { prepared = choice.target; preparedDigest = key(choice.args.text("text")) }
                    if (result.status != "dispatched") finish(operation, record, revision)
                    return@launch
                }
                val wish = choice.wish
                if (wish != null) {
                    if (result.status == "confirmed") { if (wishes[wish.key] === wish) reader.say(wish.done, if (choice.undo == null) "" else "Undo") { if (reader.account == choice.owner) choice.undo?.invoke() else reader.say("Still checking your account. Try again in a moment.") } }
                    else {
                        wishes.remove(wish.key)
                        queue.removeAll { it.wish?.key == wish.key }
                        if (result.status in listOf("rejected", "cancelled")) {
                            finish(operation, record, revision)
                            reader.say("Hacker News didn’t offer that here. Nothing was changed.")
                            return@launch
                        }
                    }
                }
                message = if (wish != null && result.status == "confirmed") "" else outcome(result.status, operation.command)
                if (result.status in listOf("rejected", "cancelled") && operation == logout) logout = null
                if (choice.command == "prepareReply" && result.status != "confirmed") failedReply = choice.target
                if (choice.proof != null && result.status in listOf("rejected", "cancelled")) finish(operation, record, revision)
                if (result.status == "confirmed") {
                    if (choice.command == "preparePost" || choice.command == "prepareReply") {
                        failedReply = ""
                        preparedDigest = key(choice.args.text("text"))
                        prepared = choice.target
                        message = "Draft copied. Nothing submitted."
                    }
                    finish(operation, record, revision)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (stamp == generation && choice?.command == "prepareReply") failedReply = choice.target
                if (stamp == generation) wishes.remove(choice?.wish?.key)
                if (stamp == generation && show == null) message = "Couldn’t verify this action. Check Hacker News before trying again."
            } finally {
                try {
                    if (stamp == generation) delay(showUntil - android.os.SystemClock.elapsedRealtime())
                } finally {
                    if (stamp == generation) {
                        busy = false
                        tell(if (proved) Fate.DONE else if (sent) Fate.UNSURE else Fate.NOT_SENT)
                        if (show != null && current() && reader.account == owner) show(scrolled)
                        if (reader.path == "/hidden?id=$owner" && pendingUndo != null) decision = pendingUndo
                        next()
                    }
                }
            }
        }
    }

    private fun outcome(status: String?, command: String) = when (status) {
        "confirmed" -> "Confirmed by Hacker News"
        "cancelled" -> "Cancelled before sending"
        "rejected" -> "Hacker News rejected the action."
        else -> when (command) {
            "submit" -> "Posting isn’t confirmed. A redirect can lead to an existing story. Your draft is saved."
            "preparePost", "prepareReply" -> "Your words may not have reached the form. Nothing was sent."
            "saveProfile" -> "Hacker News hasn’t shown the change yet. Look at your profile there before saving again."
            "signOut" -> "Sign-out isn’t confirmed. Check your account before trying again."
            "setHidden" -> if (review?.target?.startsWith("unhide:") == true)
                "Check the story to verify Unhide. A missing row alone cannot confirm a change."
                else "Check Hidden to verify this story. A missing row alone cannot confirm a change."
            else -> "Outcome unknown. Check Hacker News before trying again."
        }
    }
}

internal class Vote(val on: Boolean, val score: Int?, val act: (() -> Unit)?)
internal fun voteOn(row: JSONObject, reader: Reader) = reader.actions.voteOf(row).act

@Composable
fun ActionStatus(reader: Reader) {
    val actions = reader.actions
    Sheet(actions.decision, { actions.decision = null }) { choice ->
        SheetTitle(choice.label + "?", "As " + choice.owner + " on Hacker News")
        Row(Modifier.fillMaxWidth().padding(horizontal = Gutter, vertical = 8.dp), Arrangement.spacedBy(12.dp)) {
            Action("Cancel", Modifier.weight(1f)) { actions.decision = null }
            Action(choice.label, Modifier.weight(1f), Tone.MAIN) { actions.confirm(choice) }
        }
    }
    val text = when {
        actions.busy -> if (actions.quiet) "" else "Checking Hacker News…"
        // An open record stops every other action, so it is never without words.
        actions.message.isEmpty() -> if (actions.review == null) "" else "Check the last action on Hacker News before the next one."
        actions.verifiedUnhidden() -> "The story now offers Hide. It is no longer hidden."
        actions.verifiedHidden() -> "This story is in your Hidden list."
        reader.form?.optBoolean("rejected") == true && actions.review?.command == "submit" ->
            "Hacker News returned the form. Review the website message."
        else -> actions.message
    }
    Notice(text.isNotEmpty(), text) {
        if (actions.busy) Unit
        else if (actions.review != null) {
            if (actions.verifiedHidden()) {
                Action("Undo hide", tone = Tone.PLAIN) { actions.undoVerifiedHide() }
            } else if (actions.review?.target?.startsWith("hide:") == true) {
                Action("Check Hidden", tone = Tone.PLAIN) { reader.open("/hidden?id=" + reader.account) }
            }
            val target = actions.review?.target.orEmpty()
            if (target.startsWith("unhide:") && !actions.verifiedUnhidden()) {
                Action("Check story", tone = Tone.PLAIN) { reader.item(target.substringAfter(':')) }
            }
            // The reply editor records the review warning before revealing this form.
            if (actions.review?.command != "prepareReply")
                Action("Check website", tone = Tone.PLAIN) { reader.site() }
            Action("I’ve reviewed this", tone = Tone.PLAIN) { actions.acknowledge() }
        } else Action("Dismiss", tone = Tone.PLAIN) { actions.message = "" }
    }
}
