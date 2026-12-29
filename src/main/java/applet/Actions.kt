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

/**
 * Every change the applet can ask Hacker News for, and whether it may press the site's own control to make it. It may
 * when [on], which takes having seen the exact control on the site itself. Otherwise the person makes the change on
 * the site's page, and nothing is sent. This list is the only switch, and [Actions] reads it before anything else.
 */
internal enum class Effect(private val command: String, private val target: String, val on: Boolean,
                           /** What to do on the site's page. */
                           val there: String = "") {
    UPVOTE("setVoted", "vote:", true),
    UNVOTE("setVoted", "unvote:", true),
    POST("preparePost", "post", true),
    SUBMIT("submit", "submit", true),
    SIGN_OUT("signOut", "session", true),
    CHOOSE("setVoted", "vote:", false, "Vote for your choice here"),
    REPLY("prepareReply", "reply:", false, "Your words are copied. Paste them here"),
    FAVORITE("setFavorite", "favorite:", false, "Tap favorite to add it"),
    UNFAVORITE("setFavorite", "unfavorite:", false, "Tap un‑favorite to remove it"),
    HIDE("setHidden", "hide:", false, "Tap hide to hide it"),
    UNHIDE("setHidden", "unhide:", false, "Tap un‑hide to bring it back"),
    FLAG("setFlagged", "flag:", false, "Tap flag to flag it"),
    DOWNVOTE("setDownvoted", "downvote:", false, "Vote on the comment here"),
    UNDOWN("setDownvoted", "undown:", false, "Take back your vote here"),
    FLAG_COMMENT("setCommentFlagged", "flag-comment:", false, "Tap flag to flag it"),
    UNFLAG_COMMENT("setCommentFlagged", "unflag-comment:", false, "Tap unflag to take it back"),
    VOUCH("setVouched", "vouch:", false, "Tap vouch to vouch for it"),
    UNVOUCH("setVouched", "unvouch:", false, "Take back your vouch here");

    /** Said on the button that opens the site's page instead. */
    val note get() = if (on) "" else "Finish on Hacker News"

    companion object {
        /** The change that [command] makes to [target]. Null for one that is not on the list, which is never sent. */
        fun of(command: String, target: String) = entries.firstOrNull {
            it.command == command && if (it.target.endsWith(":")) target.startsWith(it.target) else target == it.target
        }
    }
}

/** The form of a stored record. One in any other form was left by an earlier version, and nothing acts on it. */
private const val RECORD = 2

internal data class Decision(val label: String, val command: String, val target: String, val args: JSONObject, val owner: String,
                    val wish: Wish? = null, val page: String? = null, val undo: (() -> Unit)? = null,
                    val proof: Proof? = null,
                    val effect: Effect? = Effect.of(command, target),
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
    VOUCH("vouch", "unvouch", "setVouched", "canVouch", "vouched", "You vouched for this comment", "Vouch taken back", "vouch");

    fun effect(giving: Boolean) = when (this) {
        DOWNVOTE -> if (giving) Effect.DOWNVOTE else Effect.UNDOWN
        FLAG -> if (giving) Effect.FLAG_COMMENT else Effect.UNFLAG_COMMENT
        VOUCH -> if (giving) Effect.VOUCH else Effect.UNVOUCH
    }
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
    /** A record is there that can't be read. It may be of something that was sent, so it is kept and stops the next action. */
    var unread by mutableStateOf(false)
        private set
    /** An earlier action has to be looked at first. */
    val blocked get() = review != null || unread
    /** What the person last chose, shown before the site answers and taken back if it does not agree. */
    private val wishes = mutableStateMapOf<String, Wish>()
    private val queue = ArrayDeque<Decision>()
    /** An action left the site on another page than the one the list came from. */
    private var astray = false

    /** What the site says the person did. It counts only while they are verified, also in a row kept by a menu. */
    private fun marked(row: JSONObject, field: String) = reader.searcher != null && row.optBoolean(field)

    /** The vote as the screen should show it. [Vote.act] is null where this row cannot take one. */
    internal fun voteOf(row: JSONObject, done: String = "Upvoted"): Vote {
        val id = row.text("id")
        val wish = wishes["vote:$id"]
        val on = wish?.on ?: marked(row, "voted")
        val score = count(row.text("score")).toIntOrNull()
        // The site leaves its number alone until the page loads again, so the person's own vote is counted here.
        val shown = if (score != null && wish != null && wish.score == score && wish.on != wish.was) score + (if (on) 1 else -1) else score
        // A row from another page of the list, from search or from Saved is voted on at its own page.
        val away = row.optBoolean("earlier") || reader.path.startsWith("@")
        val own = reader.account.isNotEmpty() && reader.account in listOf(row.text("submitter"), row.text("author"))
        val possible = !own && (reader.signedOut || reader.account.isEmpty() || on || away || row.optBoolean("canVote"))
        return Vote(on, shown, if (!possible) null else ({
            mark(if (on) Effect.UNVOTE else Effect.UPVOTE, Wish("vote:$id", !on, wish?.was ?: on, wish?.score ?: score, if (!on) done else if (reader.route == "/item") "Vote removed" else "Vote taken back"),
                "vote", "setVoted", (if (on) "unvote:" else "vote:") + id, JSONObject().put("id", id).put("voted", !on),
                if (away) "/item?id=$id" else null) { voteOf(row, done).act?.invoke() }
        }))
    }

    fun favoriteOf(row: JSONObject) = wishes["favorite:" + row.text("id")]?.on ?: marked(row, "canUnfavorite")
    fun hidden(id: String) = wishes["hide:$id"]?.on

    fun favorite(row: JSONObject, on: Boolean) {
        val id = row.text("id")
        val here = row.optBoolean("canFavorite") || row.optBoolean("canUnfavorite")
        mark(if (on) Effect.FAVORITE else Effect.UNFAVORITE, Wish("favorite:$id", on, !on, null, if (on) "Added to your public favorites" else "Removed from your favorites"),
            "keep favorites", "setFavorite", (if (on) "favorite:" else "unfavorite:") + id, JSONObject().put("id", id).put("undo", !on),
            if (here) null else "/item?id=$id") { favorite(row, !on) }
    }

    /** The story's own page shows whether it is hidden. In a list the row only disappears, which proves nothing. */
    fun hide(row: JSONObject, on: Boolean) {
        val id = row.text("id")
        mark(if (on) Effect.HIDE else Effect.UNHIDE, Wish("hide:$id", on, !on, null, if (on) "Story hidden" else "Story is back in your lists"), "hide stories", "setHidden",
            (if (on) "hide:" else "unhide:") + id, JSONObject().put("id", id).put("undo", !on),
            if (reader.path == "/item?id=$id") null else "/item?id=$id") { hide(row, !on) }
    }

    fun flag(row: JSONObject) {
        val id = row.text("id")
        mark(Effect.FLAG, Wish("flag:$id", true, false, null, "Flagged"), "flag", "setFlagged", "flag:$id",
            JSONObject().put("id", id).put("undo", false), null, null)
    }

    /** One of the marks a reader can leave on a comment, as the screen should show it. */
    internal fun has(kind: CommentMark, row: JSONObject) = wishes[kind.on + ":" + row.text("id")]?.on ?: marked(row, kind.seen)

    internal fun set(kind: CommentMark, row: JSONObject, on: Boolean) {
        val id = row.text("id")
        // In a thread the site shows only some of its controls. The comment's own page has them all.
        val here = !reader.path.startsWith("@") && (if (on) row.optBoolean(kind.offered) else row.optBoolean(kind.seen))
        mark(kind.effect(on), Wish(kind.on + ":" + id, on, !on, null, if (on) kind.done else kind.undone), kind.purpose, kind.command,
            (if (on) kind.on else kind.off) + ":" + id, JSONObject().put("id", id).put("undo", !on),
            if (here) null else "/item?id=$id") { set(kind, row, !on) }
    }

    /** A choice in a poll is voted on at the poll's own page. */
    fun choose(poll: String) {
        if (reader.signedOut) reader.needs = "vote" else there(Effect.CHOOSE, poll)
    }

    /** Opens the page of the item [id], where the person makes the change themselves. */
    private fun there(effect: Effect, id: String) = reader.site("/item?id=$id", effect.there)

    private fun mark(effect: Effect, wish: Wish, purpose: String, command: String, target: String, args: JSONObject, page: String?, undo: (() -> Unit)?) {
        when {
            reader.signedOut -> { reader.needs = purpose; return }
            !effect.on -> return there(effect, args.text("id"))
            reader.account.isEmpty() -> { reader.say("Still checking your account. Try again in a moment."); return }
            blocked -> { reader.say("Check the last action first. It is waiting above."); return }
        }
        val choice = Decision(wish.done, command, target, args, reader.account, wish, page, undo, effect = effect)
        // The mark is made on another page, which takes the place of a form that is open.
        if (page != null && reader.holdsForm) return reader.leaveForm { mark(effect, wish, purpose, command, target, args, page, undo) }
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
        unread = false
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
        if (busy || blocked || owner.isEmpty() || reader.account != owner || reader.foreground() == null) return Fate.NOT_SENT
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

    fun ask(label: String, command: String, target: String, args: JSONObject = JSONObject()) {
        if (busy || blocked || reader.account.isEmpty()) return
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
        // The one place that sends anything to the page. A change that is off, or not on the list, stops here.
        // Moving the page changes nothing on the site, but only these three commands do no more than that.
        val passes = if (show != null) choice?.command in movements && choice?.target == "scroll" else choice?.effect?.on == true
        if (choice != null && !passes) {
            if (show != null) return show(false)
            choice.proof?.told?.invoke(Fate.NOT_SENT)
            message = "This is done on Hacker News’s own page. Nothing was sent."
            return
        }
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
                try {
                    val saved = if (record.optBoolean("reviewed")) revision else
                        client.put("operations", address, record.put("reviewed", true), revision, Json)
                    ensureCurrent()
                    client.markReviewed(operation)
                    ensureCurrent()
                    client.put("operations", address, JSONObject(), saved, Json)
                } catch (stopped: CancellationException) { throw stopped }
                catch (_: Exception) {
                    ensureCurrent()
                    // The record keeps its name, so the same acknowledgement can be tried again and nothing else goes before it.
                    if (operation.target != "scroll") review = operation
                    throw Unclosed()
                }
                ensureCurrent()
                review = null
            }
            try {
                val stored = client.get("operations", address, Json)
                ensureCurrent()
                val old = stored?.value
                val previous = old?.let(::submissionOf)
                if (old != null && old.length() > 0 && previous == null) {
                    choice?.wish?.let { wishes.remove(it.key) }
                    if (acknowledge && unread) {
                        // The person has looked. The record moves aside as it is, for no later one to replace.
                        client.put("operations", key("$owner:unread:" + UUID.randomUUID()), old, null, Json)
                        ensureCurrent()
                        client.put("operations", address, JSONObject(), stored.revision, Json)
                        ensureCurrent()
                        unread = false
                        return@launch
                    }
                    unread = true
                    message = "$owner: the record of your last action can’t be read. It may have been sent. Check it on Hacker News first."
                    return@launch
                }
                unread = false
                if (old != null && previous != null) {
                    // What was chosen now waits for the record that is in the way, so it does not look done.
                    choice?.wish?.let {
                        wishes.remove(it.key)
                        reader.say("That wasn’t sent. An earlier action came first. Try again.")
                    }
                    if (old.optInt("version") != RECORD && previous.target != "scroll") {
                        // Whatever an earlier version decided about it, the person is asked again.
                        if (!acknowledge || previous != review) {
                            review = previous
                            message = "An action from an earlier version was never confirmed. Check it on Hacker News."
                            return@launch
                        }
                        finish(previous, old, stored.revision)
                        message = "Reviewed"
                        return@launch
                    }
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
                val record = JSONObject().put("version", RECORD).put("context", operation.context)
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
                    if (result.status == "confirmed") { if (wishes[wish.key] === wish) reader.say(wish.done, if (choice.undo == null) "" else "Undo") {
                        when {
                            reader.account != choice.owner -> reader.say("Still checking your account. Try again in a moment.")
                            // It takes back this one change. After another tap or another answer there is nothing left of it.
                            wishes[wish.key] === wish -> choice.undo?.invoke()
                            else -> reader.say("That has changed since. Nothing was undone.")
                        }
                    } }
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
            } catch (_: Unclosed) {
                if (stamp == generation && show == null) message = "The answer is known, but this phone couldn’t store that. Nothing is sent again. Try again."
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
            "signOut" -> "Sign-out isn’t confirmed. Check your account before trying again."
            "setHidden" -> if (review?.target?.startsWith("unhide:") == true)
                "Check the story to verify Unhide. A missing row alone cannot confirm a change."
                else "Check Hidden to verify this story. A missing row alone cannot confirm a change."
            else -> "Outcome unknown. Check Hacker News before trying again."
        }
    }
}

/** The end of an action is known, but its record could not be closed. */
private class Unclosed : Exception()

/** The commands that scroll the site's page and change nothing on it. */
private val movements = listOf("showComment", "showCommentForm", "showRest")

/** The action a stored record is about, or null when any part of its name is missing. */
private fun submissionOf(record: JSONObject): Submission? {
    fun part(name: String) = (record.opt(name) as? String)?.takeIf { it.isNotEmpty() }
    return Submission(if (record.has("context")) part("context") ?: return null else "primary", part("command") ?: return null,
        part("target") ?: return null, part("submission") ?: return null, part("attempt") ?: return null, part("revision") ?: return null)
}

/** What an action does, and to which item. */
private fun named(operation: Submission): String {
    val id = operation.target.substringAfter(':', "")
    val effect = when (operation.target.substringBefore(':')) {
        "vote" -> "upvote"
        "unvote" -> "vote taken back"
        "favorite" -> "favorite"
        "unfavorite" -> "favorite removed"
        "hide" -> "hide"
        "unhide" -> "unhide"
        "flag", "flag-comment" -> "flag"
        "unflag-comment" -> "flag removed"
        "downvote" -> "downvote"
        "undown" -> "downvote removed"
        "vouch" -> "vouch"
        "unvouch" -> "vouch taken back"
        "reply" -> "reply"
        "post" -> "post form"
        "submit" -> "post"
        "session" -> "sign out"
        else -> operation.command
    }
    return if (id.isEmpty()) effect else "$effect, item $id"
}

internal class Vote(val on: Boolean, val score: Int?, val act: (() -> Unit)?)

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
    val open = actions.review
    Notice(text.isNotEmpty(), if (open == null || actions.busy || text.isEmpty()) text else "${reader.account}: ${named(open)}. $text") {
        if (actions.busy) Unit
        else if (actions.unread) {
            Action("Check website", tone = Tone.PLAIN) { reader.site() }
            Action("I’ve checked it", tone = Tone.PLAIN) { actions.acknowledge() }
        }
        else if (actions.review != null) {
            if (Effect.UNHIDE.on && actions.verifiedHidden()) {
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
                Action("Check website", tone = Tone.PLAIN) {
                    val id = target.substringAfter(':', "")
                    reader.site(if (id.matches(Regex("[1-9][0-9]{0,19}"))) "/item?id=$id" else null)
                }
            Action("I’ve reviewed this", tone = Tone.PLAIN) { actions.acknowledge() }
        } else Action("Dismiss", tone = Tone.PLAIN) { actions.message = "" }
    }
}
