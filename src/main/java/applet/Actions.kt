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
    UPVOTE("setVoted", "vote:", false, "Tap the arrow to vote"),
    UNVOTE("setVoted", "unvote:", false, "Tap unvote to take it back"),
    POST("preparePost", "post", false, "Check it and tap submit"),
    SUBMIT("submit", "submit", false, "Check it and tap submit"),
    SIGN_OUT("signOut", "session", false, "Tap logout to sign out"),
    CHOOSE("setVoted", "vote:", false, "Vote for your choice here"),
    REPLY("prepareReply", "reply:", false, "Your words are copied. Paste them here"),
    FAVORITE("setFavorite", "favorite:", false, "Tap favorite to add it"),
    UNFAVORITE("setFavorite", "unfavorite:", false, "Tap un‑favorite to remove it"),
    HIDE("setHidden", "hide:", false, "It’s hidden once the link says un‑hide"),
    UNHIDE("setHidden", "unhide:", false, "It’s back once the link says hide"),
    FLAG("setFlagged", "flag:", false, "Tap flag to flag it"),
    DOWNVOTE("setDownvoted", "downvote:", false, "Vote on the comment here"),
    UNDOWN("setDownvoted", "undown:", false, "Take back your vote here"),
    FLAG_COMMENT("setCommentFlagged", "flag-comment:", false, "Tap flag to flag it"),
    UNFLAG_COMMENT("setCommentFlagged", "unflag-comment:", false, "Tap unflag to take it back"),
    VOUCH("setVouched", "vouch:", false, "Tap vouch to vouch for it"),
    UNVOUCH("setVouched", "unvouch:", false, "Take back your vouch here");

    /** Said on the button that opens the site's page instead. */
    val note get() = if (on) "" else "Finish on Hacker News"

    /** What this change to [id] is called in a record. */
    fun at(id: String) = target + id

    /** The change that takes this one back. */
    val inverse get() = when (this) {
        UPVOTE, CHOOSE -> UNVOTE
        UNVOTE -> UPVOTE
        FAVORITE -> UNFAVORITE
        UNFAVORITE -> FAVORITE
        HIDE -> UNHIDE
        UNHIDE -> HIDE
        DOWNVOTE -> UNDOWN
        UNDOWN -> DOWNVOTE
        FLAG_COMMENT -> UNFLAG_COMMENT
        UNFLAG_COMMENT -> FLAG_COMMENT
        VOUCH -> UNVOUCH
        UNVOUCH -> VOUCH
        POST, SUBMIT, SIGN_OUT, REPLY, FLAG -> null
    }

    /** What to look for on that page when an earlier try may have worked. It never says to do it again. */
    val check get() = when (this) {
        HIDE -> "Only look: un‑hide here means it’s hidden"
        UNHIDE -> "Only look: hide here means it’s back"
        UPVOTE, CHOOSE -> "Only look: unvote here means it counted"
        else -> "Only look at what your last try did"
    }

    /** Said on a button for this change while it is not known whether an earlier one was made. It only offers to look. */
    val look get() = when (this) {
        UPVOTE, UNVOTE, CHOOSE, DOWNVOTE, UNDOWN -> "Check your vote"
        FAVORITE, UNFAVORITE -> "Check if it’s a favorite"
        HIDE, UNHIDE -> "Check if it’s hidden"
        FLAG, FLAG_COMMENT, UNFLAG_COMMENT -> "Check if you flagged it"
        VOUCH, UNVOUCH -> "Check if you vouched for it"
        SIGN_OUT -> "Check who is signed in"
        POST, SUBMIT, REPLY -> "Check what was sent"
    }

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
                    val effect: Effect? = Effect.of(command, target), val permit: Permit? = null)

/** What one press may do: one change to one story, for one account, in the one document the person saw it in. */
internal data class Permit(val owner: String, val page: String, val story: String, val effect: Effect) {
    val args get() = JSONObject().put("id", story).put("undo", false).put("page", page)

    /** True only for exactly this change, down to each thing that is sent along. */
    fun allows(choice: Decision) = effect == Effect.HIDE && choice.permit == this && choice.effect == effect &&
        choice.command == "setHidden" && choice.target == "hide:$story" && choice.owner == owner && choice.page == null &&
        choice.args.keys().asSequence().toSet() == setOf("id", "undo", "page") &&
        choice.args.opt("id") == story && choice.args.opt("undo") == false && choice.args.opt("page") == page
}

/**
 * A job takes no votes, so there is none to look up either. The site gives it no points, no comments and nobody who
 * posted it. The search service says so itself, for there a job can have both points and a name. A saved row does not
 * always say how many comments there are, so there the missing name decides.
 */
internal val JSONObject.jobRow get() = optBoolean("job") || text("title").isNotEmpty() && text("score").isBlank() &&
    text("comments").isBlank() && (has("comments") || text("submitter").isBlank() && text("author").isBlank())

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
    internal val decisions = Opened<Decision?>(null)
    internal var decision by decisions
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
    val unread get() = unreadAt != null
    /** Which writing of that record the person was told about. Only that one is theirs to put aside. */
    private var unreadAt by mutableStateOf<String?>(null)
    /** An earlier action has to be looked at first. */
    val blocked get() = review != null || unread
    /** What the person last chose, shown before the site answers and taken back if it does not agree. */
    private val wishes = mutableStateMapOf<String, Wish>()
    private val queue = ArrayDeque<Decision>()
    /**
     * The one Hide that may be tried. There is none at every start, it is stored nowhere, and no button in the applet
     * gives one. The next try takes it away, whether or not it matches and whatever comes of it.
     */
    private var armed: Permit? = null
    /** The document the open action was sent in. Empty when that is not known. */
    private var sentIn = ""

    /** An action left the site on another page than the one the list came from. */
    private var astray = false

    /** What the site says the person did. It counts only while they are verified in the document it was read in. */
    private fun marked(row: JSONObject, field: String) = reader.stands(row) && row.optBoolean(field)

    /** The vote as the screen should show it. [Vote.act] is null where this row cannot take one. */
    internal fun voteOf(row: JSONObject, done: String = "Upvoted"): Vote {
        val id = row.text("id")
        val wish = wishes["vote:$id"]
        // A row from an earlier page, from search or from Saved does not prove whether the person voted.
        val known = wish != null || reader.signedOut || reader.stands(row) && row.has("voted")
        val on = wish?.on ?: marked(row, "voted")
        val score = count(row.text("score")).toIntOrNull()
        // The site leaves its number alone until the page loads again, so the person's own vote is counted here.
        val shown = if (score != null && wish != null && wish.score == score && wish.on != wish.was) score + (if (on) 1 else -1) else score
        // Such a row is voted on at its own page. One that may be a job waits until that page was read.
        val away = row.optBoolean("earlier") || reader.path.startsWith("@")
        val own = reader.account.isNotEmpty() && reader.account in listOf(row.text("submitter"), row.text("author"))
        val possible = !own && !row.jobRow && !row.optBoolean("maybeJob") && (reader.signedOut || !known || on || away || row.optBoolean("canVote"))
        val open = tried(if (on) Effect.UNVOTE else Effect.UPVOTE, id)
        return Vote(on, known, shown, open != null, !known || unclear, if (!possible) null else ({
            if (!known) reader.site("/item?id=$id", when {
                open != null -> open.check
                unclear -> MAYBE
                else -> "Your vote shows here. Change it here too"
            })
            else mark(if (on) Effect.UNVOTE else Effect.UPVOTE, Wish("vote:$id", !on, wish?.was ?: on, wish?.score ?: score, if (!on) done else if (reader.route == "/item") "Vote removed" else "Vote taken back"),
                "vote", "setVoted", (if (on) "unvote:" else "vote:") + id, JSONObject().put("id", id).put("voted", !on),
                if (away) "/item?id=$id" else null, known) { voteOf(row, done).act?.invoke() }
        }))
    }

    fun favoriteOf(row: JSONObject) = wishes["favorite:" + row.text("id")]?.on ?: marked(row, "canUnfavorite")
    fun hidden(id: String) = wishes["hide:$id"]?.on

    fun favorite(row: JSONObject, on: Boolean) {
        val id = row.text("id")
        val here = row.optBoolean("canFavorite") || row.optBoolean("canUnfavorite")
        mark(if (on) Effect.FAVORITE else Effect.UNFAVORITE, Wish("favorite:$id", on, !on, null, if (on) "Added to your public favorites" else "Removed from your favorites"),
            "keep favorites", "setFavorite", (if (on) "favorite:" else "unfavorite:") + id, JSONObject().put("id", id).put("undo", !on),
            if (here) null else "/item?id=$id", proven(row)) { favorite(row, !on) }
    }

    /**
     * Allows one Hide, named in full by whoever watches the trial. It has to be on offer at this moment. Nothing in the
     * applet calls this, and it does nothing while Hide is off.
     */
    internal fun arm(permit: Permit): Boolean {
        val row = reader.rows?.singleOrNull { it.text("id") == permit.story }
        armed = permit.takeIf {
            Effect.HIDE.on && !held && !blocked && !busy && permit.owner.isNotEmpty() && permit.owner == reader.account &&
                row != null && offersHide(row) && permitFor(row) == permit
        }
        return armed != null
    }

    private fun permitFor(row: JSONObject) =
        Permit(reader.account, row.text("seenBy").substringBefore(' '), row.text("id"), Effect.HIDE)

    private fun offersHide(row: JSONObject) = reader.path == "/" && reader.stands(row) && row.optBoolean("canHide")

    /**
     * The site has two Hide links. The one on the front page is made to work in place, and only that one may be pressed
     * here. The one on a story's own page leads away, so there and everywhere else the site opens at the story. A row
     * that disappears from a list proves nothing. It never waits behind another action and offers no Undo.
     */
    fun hide(row: JSONObject, on: Boolean) {
        val id = row.text("id")
        val effect = if (on) Effect.HIDE else Effect.UNHIDE
        val permit = permitFor(row)
        when {
            reader.signedOut -> reader.needs = "hide stories"
            held -> hold()
            // One that is not exactly the armed one ends the trial. The person can still hide it on the site.
            !on || !effect.on || permit != armed || !offersHide(row) -> { armed = null; there(effect, id, proven(row)) }
            blocked || busy -> reader.say(waiting)
            else -> {
                val wish = Wish("hide:$id", true, false, null, "Story hidden")
                wishes[wish.key] = wish
                run(Decision(wish.done, "setHidden", "hide:$id", permit.args,
                    permit.owner, wish, effect = effect, permit = permit), false, current = { offersHide(row) && permitFor(row) == permit })
            }
        }
    }

    fun flag(row: JSONObject) {
        val id = row.text("id")
        mark(Effect.FLAG, Wish("flag:$id", true, false, null, "Flagged"), "flag", "setFlagged", "flag:$id",
            JSONObject().put("id", id).put("undo", false), null, proven(row), null)
    }

    /** One of the marks a reader can leave on a comment, as the screen should show it. */
    internal fun has(kind: CommentMark, row: JSONObject) = wishes[kind.on + ":" + row.text("id")]?.on ?: marked(row, kind.seen)

    internal fun set(kind: CommentMark, row: JSONObject, on: Boolean) {
        val id = row.text("id")
        // In a thread the site shows only some of its controls. The comment's own page has them all.
        val here = !reader.path.startsWith("@") && (if (on) row.optBoolean(kind.offered) else row.optBoolean(kind.seen))
        mark(kind.effect(on), Wish(kind.on + ":" + id, on, !on, null, if (on) kind.done else kind.undone), kind.purpose, kind.command,
            (if (on) kind.on else kind.off) + ":" + id, JSONObject().put("id", id).put("undo", !on),
            if (here) null else "/item?id=$id", proven(row)) { set(kind, row, !on) }
    }

    /** A choice in a poll is voted on at the poll's own page. */
    fun choose(poll: String) {
        if (reader.signedOut) reader.needs = "vote" else there(Effect.CHOOSE, poll, reader.threadStory?.let(::proven) == true)
    }

    /** Opens the page of the item [id], where the person makes the change themselves. */
    private fun there(effect: Effect, id: String, sure: Boolean) { reader.site("/item?id=$id", guide(effect, id, sure)) }

    /** What [row] offers is what the site offers this person now. Any other row can’t tell what they did before. */
    internal fun proven(row: JSONObject) = reader.signedOut || reader.stands(row)

    /** The last try that has no clear end, if it was [effect] on [id] or the way back from it. Either one says what to look for. */
    private fun tried(effect: Effect, id: String) = review?.let { open -> listOfNotNull(effect, effect.inverse).firstOrNull { it.at(id) == open.target } }

    /**
     * What the site's header says there. Where the last try at this same change, or at taking it back, has no clear end,
     * it may have worked, so the person is told what to look for and not to do it once more. Unless the row is [sure],
     * it may have been done long ago.
     */
    internal fun guide(effect: Effect, id: String = "", sure: Boolean = true) = tried(effect, id)?.check
        ?: if (unclear || !sure) MAYBE else effect.there

    /**
     * It can't be told whether something was sent before and is still open: nobody is proven at this moment, or the
     * record of the last action was not read. Until that is settled, nothing here offers a change as if it were new.
     */
    internal val unclear get() = !reader.signedOut && (reader.account.isEmpty() || unread || unsure)

    /** What a button for [effect] on [id] says, and what stands under it. As a rule that is [line] and [note]. */
    internal fun words(effect: Effect, id: String, line: String, note: String = effect.note, sure: Boolean = true) = when {
        tried(effect, id) != null -> CHECK to TRIED
        !effect.on && (unclear || !sure) -> effect.look to THERE
        else -> line to note
    }

    /** The same for a change that the applet never makes itself. */
    internal fun words(look: String, line: String, note: String) = if (unclear) look to THERE else line to note
    /** What the site's header says over such a page. */
    internal val caution get() = if (unclear) MAYBE else ""

    /**
     * The site's page is needed as it is: a change is on its way there, or it is not known yet whether one still is.
     * [Reader.site] asks this before it opens anything. Moving the page is no change. An action that has ended without
     * a clear answer holds nothing back but another action, for its story may never be readable again.
     */
    internal val held get() = unsure || flying || queue.isNotEmpty() || busy && changing ||
        gap != 0L && !reader.signedOut && android.os.SystemClock.elapsedRealtime() < gap
    /**
     * Until when the page may still be at something that was open when the account's proof was lost, on the phone's
     * clock. It says nothing about whose it was or what. The next proof looks the record up and decides from there.
     */
    private var gap by mutableLongStateOf(0L)

    private fun bridge() {
        val end = android.os.SystemClock.elapsedRealtime() + FLIGHT
        gap = end
        // The clock alone ends it. This only lets a waiting button know.
        reader.foreground()?.launch {
            delay(FLIGHT)
            if (gap == end) gap = 0L
        }
    }
    private var changing by mutableStateOf(false)
    /** The record of the last action was not read yet for this account, or could not be. */
    private var unsure by mutableStateOf(false)
    /** Reading that record failed. The person can ask for it again. */
    internal val unlooked get() = unsure && !busy
    /** The phone's record says that the page is still at it. The session gives every action at most this long. */
    private var flying by mutableStateOf(false)
    private var flight: Job? = null

    private fun fly() {
        flight?.cancel()
        flying = true
        flight = reader.foreground()?.launch {
            delay(FLIGHT)
            flying = false
        }
        if (flight == null) flying = false
    }

    private fun land() {
        flight?.cancel()
        flight = null
        flying = false
    }

    /** Says why the site was not opened. */
    internal fun hold() = when {
        unlooked -> reader.say("Your last action has to be checked first.", "Try again") { recover() }
        unsure -> reader.say("Your last action is being checked. Try again in a moment.")
        else -> reader.say("Another action isn’t finished yet. Try again in a moment.")
    }

    /** Whether words for [targets] have to wait: something is on its way, or one of these was sent before without an answer. */
    internal fun stops(vararg targets: String) = held || unread || review?.target in targets

    private val waiting get() = if (blocked && !busy) "Check the last action first. It is waiting above."
        else "Another action isn’t finished yet. Nothing was sent."

    private fun mark(effect: Effect, wish: Wish, purpose: String, command: String, target: String, args: JSONObject, page: String?, sure: Boolean, undo: (() -> Unit)?) {
        when {
            reader.signedOut -> { reader.needs = purpose; return }
            !effect.on -> return there(effect, args.text("id"), sure)
            reader.account.isEmpty() -> { reader.say("Still checking your account. Try again in a moment."); return }
            blocked -> { reader.say("Check the last action first. It is waiting above."); return }
        }
        val choice = Decision(wish.done, command, target, args, reader.account, wish, page, undo, effect = effect)
        // The mark is made on another page, which takes the place of a form that is open.
        if (page != null && reader.holdsForm) return reader.leaveForm { mark(effect, wish, purpose, command, target, args, page, sure, undo) }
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

    fun verifiedHidden(): Boolean {
        val operation = review ?: return false
        if (operation.command != "setHidden" || !operation.target.startsWith("hide:") || reader.account.isEmpty()) return false
        val id = operation.target.substringAfter(':')
        if (reader.path != "/hidden?id=" + reader.account) return storyOn(id)?.optBoolean("canUnhide") == true
        return reader.rows?.singleOrNull { it.text("id") == id }?.let { reader.stands(it) && it.optBoolean("canUnhide") } == true
    }

    /** The story [id] as its own page shows it to the account that is proven now. */
    private fun storyOn(id: String): JSONObject? {
        val page = reader.detail ?: return null
        val story = page.optJSONObject("head")?.optJSONObject("story") ?: return null
        return story.takeIf { reader.path == "/item?id=$id" && it.text("id") == id && reader.stands(page) }
    }

    /**
     * The open action can be put aside. For Hide that takes the story's own page, opened since then by the same account,
     * because a row that is gone looks the same whether or not it worked. It never says that the action succeeded.
     */
    val looked: Boolean get() {
        val operation = review ?: return false
        if (operation.command != "setHidden") return true
        storyOn(operation.target.substringAfter(':')) ?: return false
        return reader.detail?.text("seenBy")?.substringBefore(' ') != sentIn
    }

    fun verifiedUnhidden(): Boolean {
        val operation = review ?: return false
        if (operation.command != "setHidden" || !operation.target.startsWith("unhide:") ||
            reader.account.isEmpty()) return false
        val id = operation.target.substringAfter(':')
        val story = storyOn(id) ?: return false
        return story.optBoolean("canHide") && !story.optBoolean("canUnhide")
    }

    fun invalidate() {
        generation++
        if (unsure || flying || busy && changing) bridge()
        armed = null
        wishes.clear()
        queue.clear()
        astray = false
        prepared = ""
        failedReply = ""
        job?.cancel()
        decision = null
        review = null
        unreadAt = null
        unsure = false
        land()
        message = ""
        busy = false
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
    fun acknowledge() {
        if (review == null || looked) run(null, true) else reader.say("Open the story first. Its page shows whether this worked.")
    }

    fun undoVerifiedHide() {
        if (Effect.UNHIDE.on && verifiedHidden() && looked) run(null, true, undoHide = true)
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
        // A Hide also needs the one that was armed. It is taken here, long before the press, so nothing can use it twice.
        val passes = if (show != null) choice?.command in movements && choice?.target == "scroll"
            else choice?.effect?.on == true && (choice.command != "setHidden" || armed.also { armed = null }?.allows(choice) == true)
        if (choice != null && !passes) {
            choice.wish?.let { wishes.remove(it.key) }
            if (show != null) return show(false)
            message = "This is done on Hacker News’s own page. Nothing was sent."
            return
        }
        val owner = reader.account
        val scope = reader.foreground()
        if (busy || owner.isEmpty() || scope == null) {
            choice?.wish?.let { wishes.remove(it.key) }
            return
        }
        val stamp = generation
        fun ensureCurrent() {
            if (stamp != generation || owner != reader.account) throw CancellationException()
        }
        // Automatic receipt lookup should never hold the UI open.
        val showUntil = if (show == null && choice?.wish == null && (choice != null || acknowledge)) android.os.SystemClock.elapsedRealtime() + 800 else 0L
        var pendingUndo: Decision? = null
        busy = true
        changing = show == null && choice != null
        // Looking the last one up at the start. Until that has an answer, the page may still be at it.
        if (choice == null && !acknowledge) { unsure = true; gap = 0L }
        quiet = show != null || choice?.wish != null || (choice == null && !acknowledge)
        message = ""
        job = scope.launch {
            var scrolled = false
            // Whether the record of the last action was read, and with it what became of that action.
            var known = false
            // The press was handed over, and nothing has said yet that the page is done with it.
            var pressing = false
            fun know() { known = true; unsure = false }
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
                    sentIn = ""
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
                if (previous == null) know()
                if (old != null && old.length() > 0 && previous == null) {
                    choice?.wish?.let { wishes.remove(it.key) }
                    if (acknowledge && unreadAt == stored.revision) {
                        // The person has looked. The record moves aside as it is, for no later one to replace.
                        client.put("operations", key("$owner:unread:" + UUID.randomUUID()), old, null, Json)
                        ensureCurrent()
                        client.put("operations", address, JSONObject(), stored.revision, Json)
                        ensureCurrent()
                        unreadAt = null
                        return@launch
                    }
                    unreadAt = stored.revision
                    message = "$owner: the record of your last action can’t be read. It may have been sent. Check it on Hacker News first."
                    return@launch
                }
                unreadAt = null
                if (old != null && previous != null) {
                    // One from before may still be open, so the page waits for that too.
                    if (previous.target != "scroll") changing = true
                    sentIn = old.text("page")
                    // What was chosen now waits for the record that is in the way, so it does not look done.
                    choice?.wish?.let {
                        wishes.remove(it.key)
                        reader.say("That wasn’t sent. An earlier action came first. Try again.")
                    }
                    if (old.optInt("version") != RECORD && previous.target != "scroll") {
                        know()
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
                        know()
                        finish(previous, old, stored.revision)
                        return@launch
                    }
                    val receipt = client.lookup(previous)
                    ensureCurrent()
                    know()
                    if (receipt?.status == "dispatched" && previous.target != "scroll") fly() else land()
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
                        message = if (over) "" else "Reviewed"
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
                        message = outcome(receipt.status, previous.command)
                    }
                    return@launch
                }
                if (choice == null) return@launch
                if (choice.page != null) {
                    astray = true
                    if (!reader.bring(choice.page)) {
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
                if (baseline != "0") {
                    // The site already shows it, or says neither. What the screen promised is taken back.
                    if (choice.wish != null) {
                        wishes.remove(choice.wish.key)
                        queue.removeAll { it.wish?.key == choice.wish.key }
                        reader.say("Hacker News shows this differently now. Nothing was sent.")
                    } else if (choice.command == "prepareReply") {
                        failedReply = choice.target
                        message = "Check the existing reply before replacing it."
                    } else message = "This item changed. Refresh before trying again."
                    return@launch
                }
                val operation = Submission("primary", choice.command, choice.target, UUID.randomUUID().toString(),
                    UUID.randomUUID().toString(), baseline)
                if (!current()) {
                    choice.wish?.let { wishes.remove(it.key) }
                    return@launch
                }
                val record = JSONObject().put("version", RECORD).put("context", operation.context)
                    .put("submission", operation.submissionId).put("attempt", operation.attemptId)
                    .put("command", operation.command).put("target", operation.target).put("revision", baseline)
                choice.permit?.let { record.put("page", it.page) }
                val revision = client.put("operations", address, record, stored?.revision, Json)
                ensureCurrent()
                // Nothing waits between this and the press being handed over.
                if (!current() || choice.permit?.allows(choice) == false) {
                    choice.wish?.let { wishes.remove(it.key) }
                    client.put("operations", address, JSONObject(), revision, Json)
                    return@launch
                }
                if (show == null) { review = operation; sentIn = choice.permit?.page.orEmpty() }
                val args = if (show != null) choice.args else JSONObject(choice.args.toString()).put("account", owner)
                pressing = show == null
                val result = client.perform(operation, args, Json).await()
                pressing = pressing && result.status == "dispatched"
                ensureCurrent()
                if (show != null) {
                    scrolled = result.status == "confirmed"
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
                if (choice.command == "prepareReply" && result.status != "confirmed") failedReply = choice.target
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
                if (stamp == generation && !known) unsure = true
                if (stamp == generation && choice?.command == "prepareReply") failedReply = choice.target
                if (stamp == generation) wishes.remove(choice?.wish?.key)
                if (stamp == generation && !known) message = "This phone couldn’t look up your last action. Nothing is sent again."
                else if (stamp == generation && show == null) message = "Couldn’t verify this action. Check Hacker News before trying again."
            } finally {
                try {
                    if (stamp == generation && showUntil > 0) delay(showUntil - android.os.SystemClock.elapsedRealtime())
                } finally {
                    if (stamp == generation) {
                        if (pressing) fly()
                        busy = false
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
            "setVoted" -> "Your vote isn’t confirmed. Check it on Hacker News before trying again."
            "signOut" -> "Sign-out isn’t confirmed. Check your account before trying again."
            "setHidden" -> if (review?.target?.startsWith("unhide:") == true)
                "Check the story to verify Unhide. A missing row alone cannot confirm a change."
                else "Open the story to see whether it is hidden. A missing row alone cannot confirm a change."
            else -> "Outcome unknown. Check Hacker News before trying again."
        }
    }
}

/** The end of an action is known, but its record could not be closed. */
private class Unclosed : Exception()

/** How long the page may still be at an action, in milliseconds. The session ends every one after 15 seconds. */
private const val FLIGHT = 16_000L

/** Said on the site's page while the record of the last action can't be read. */
private const val MAYBE = "It may be done already. Look before you tap"
private const val CHECK = "Check on Hacker News"
private const val TRIED = "Your last try may have worked"
private const val THERE = "On Hacker News"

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

/**
 * [known] is false where nothing proves whether the person voted. Then [act] opens the item's own page, which shows it.
 * The last try at this vote is still [open], or it is [unclear] whether there was one. Then the arrow only offers to look.
 */
internal class Vote(val on: Boolean, val known: Boolean, val score: Int?, private val open: Boolean, unclear: Boolean, val act: (() -> Unit)?) {
    val effect get() = if (on) Effect.UNVOTE else Effect.UPVOTE
    /** Pressing it can be offered as a change. */
    val plain = !open && (!unclear || known && effect.on)
    /** Said to someone who can't see the arrow. */
    val spoken get() = when {
        act == null && !known -> "Open the story to vote"
        act != null && !plain -> (if (on) "Upvoted. " else "") + "Check your vote on Hacker News"
        else -> (if (on) "Upvoted" else "Upvote") + if (effect.on) "" else ", on Hacker News"
    }
    /** The line in a menu, and what stands under it. */
    val line get() = if (open) CHECK else if (!plain) effect.look else if (on) "Take back your vote" else "Upvote"
    val note get() = if (open) TRIED else if (plain) effect.note else "Shown on Hacker News"

    companion object {
        /** Two votes that a row shows and offers in the same way. */
        val looks = object : SnapshotMutationPolicy<Vote> {
            override fun equivalent(a: Vote, b: Vote) = a.on == b.on && a.known == b.known && a.score == b.score && a.line == b.line && (a.act == null) == (b.act == null)
        }
    }
}

@Composable
fun ActionStatus(reader: Reader) {
    val actions = reader.actions
    Sheet(actions.decision, { actions.decision = null }, actions.decisions::tap) { choice ->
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
        actions.verifiedHidden() -> "Hacker News shows this story as hidden."
        reader.form?.optBoolean("rejected") == true && actions.review?.command == "submit" ->
            "Hacker News returned the form. Review the website message."
        else -> actions.message
    }
    val open = actions.review
    // It names the account and what it did.
    Notice(text.isNotEmpty(), if (open == null || actions.busy || text.isEmpty()) text else "${reader.account}: ${named(open)}. $text", modifier = Modifier.unpictured()) {
        if (actions.busy) Unit
        else if (actions.unlooked) {
            Action("Try again", tone = Tone.PLAIN) { actions.recover() }
            Action("Check website", tone = Tone.PLAIN) { reader.site(review = true) }
        }
        else if (actions.unread) {
            Action("Check website", tone = Tone.PLAIN) { reader.site(review = true) }
            Action("I’ve checked it", tone = Tone.PLAIN) { actions.acknowledge() }
        }
        else if (actions.review != null) {
            if (Effect.UNHIDE.on && actions.verifiedHidden()) {
                Action("Undo hide", tone = Tone.PLAIN) { actions.undoVerifiedHide() }
            } else if (actions.review?.target?.startsWith("hide:") == true) {
                Action("Check Hidden", tone = Tone.PLAIN) { reader.open("/hidden?id=" + reader.account) }
            }
            val target = actions.review?.target.orEmpty()
            // The reply editor records the review warning before revealing this form.
            if (actions.review?.command != "prepareReply")
                Action("Check website", tone = Tone.PLAIN) {
                    val id = target.substringAfter(':', "")
                    reader.site(if (id.matches(Regex("[1-9][0-9]{0,19}"))) "/item?id=$id" else null, review = true)
                }
            if (actions.looked) Action("I’ve reviewed this", tone = Tone.PLAIN) { actions.acknowledge() }
            else Action("Open the story", tone = Tone.PLAIN) { reader.item(target.substringAfter(':')) }
        } else Action("Dismiss", tone = Tone.PLAIN) { actions.message = "" }
    }
}
