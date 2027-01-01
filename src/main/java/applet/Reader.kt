package applet

import android.animation.ValueAnimator
import android.os.Bundle
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.ScrollState
import androidx.compose.runtime.*
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.AndroidUiDispatcher
import computer.nirvana.moksha.client.PageMove
import computer.nirvana.moksha.contracts.Bounds
import computer.nirvana.moksha.contracts.Query
import computer.nirvana.moksha.client.SessionSignal
import computer.nirvana.moksha.runtime.LinkPanel
import computer.nirvana.moksha.runtime.WebsiteSheet
import computer.nirvana.moksha.runtime.DebugLayer
import computer.nirvana.moksha.runtime.DebugRuns
import computer.nirvana.moksha.runtime.DebugStage
import computer.nirvana.moksha.client.ClientFailure
import computer.nirvana.moksha.sdk.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import org.json.JSONObject
import kotlinx.coroutines.selects.select

/** Words typed before anyone was verified, on a screen that is gone. Only the next proof can give them an owner. */
private const val UNCLAIMED = "?"

/** How long a page that was left may stand in for the live one, and a public list read without an account. */
private const val KEPT = 900_000L
private const val RECENT = 300_000L
/** Keep a recently read archive page when returning from a story or another tab. */
private const val FRESH_SEARCH = 120_000L
/** After this many next pages in a row without a new row, the person has to ask for the next one. */
private const val BARREN = 2

class Reader(private val drafts: DraftStore = DraftStore(), private val debugOwner: String? = null) {
    private fun recordFailure(error: Exception) {
        val code = (error as? ClientFailure)?.code ?: return
        DebugRuns.current(debugOwner ?: return)?.event(DebugLayer.UI, DebugStage.ERROR, code = code)
    }

    fun draft(address: String): Draft = drafts.editor(address)
    /** The draft of [owner] for [target], which keeps its own name in [index]. */
    internal fun draft(owner: String, target: String, index: DraftIndex) =
        draft(actions.draftKey(owner, target)).also { it.listIn(index, target) }

    internal fun relistDrafts(list: DraftIndex) = drafts.relist(list)

    /** Whether something is stored for this draft. What can't be read may be somebody's words, so it counts. */
    internal suspend fun holdsDraft(owner: String, target: String): Boolean {
        val client = session
        return try { client.get("drafts", actions.draftKey(owner, target), Json)?.value?.let(::holdsWords) == true }
        catch (stopped: CancellationException) { throw stopped }
        catch (_: Exception) { true }
    }

    private lateinit var session: Session
    private var active by mutableStateOf<CoroutineScope?>(null)
    private var watch: Job? = null
    /** Animates the change from the page on screen to the next one. Call it before the state changes. */
    var turn: (PageMove) -> Unit = {}
    /** One page is taking the place of another right now. */
    internal var turning by mutableStateOf(false)
    private fun move(move: PageMove) {
        if (website != null) return
        // While the account is checked again, the page on screen is still that of whoever was here.
        val owner = account.ifEmpty { known }
        val own = owner.isNotEmpty() && (listOwner == owner || route == "/user" && android.net.Uri.parse(path).getQueryParameter("id") == owner)
        // Search shows recent and saved searches.
        if (own || path.startsWith("@") || route in listOf("/hidden", "/upvoted", "/submit")) picturedOwn = true
        turn(move)
    }
    /** A picture kept for the back gesture shows a page that belongs to the account. */
    private var picturedOwn = false
    /** Takes the pictures of other pages off the screen. The one of the page just left shows somebody's votes. */
    var hidePages: () -> Unit = {}

    /**
     * Rows as they came, with the document and the person that were proven then. Votes, flags and controls are about
     * that person, so a row keeps them only if it names the same document and person itself, and shows them only while
     * both are proven. Any other row loses them here for good. A later read under the proof brings them back.
     */
    private inner class Read(rows: List<JSONObject>, private val by: String? = proof,
                             private val from: Set<String> = rows.mapNotNullTo(HashSet()) { it.text("seenBy").ifEmpty { null } }) {
        private val raw = rows.map { row ->
            val from = row.text("seenBy")
            if (from.isNotEmpty() && from != by) stripped = true
            if (from.isNotEmpty() && from == by) stamped(row) else publicRow(row)
        }
        // Unproven rows were already stripped above. Do not visit every nested comment twice.
        private val plain by lazy { if (by == null || by !in from) raw else raw.map(::publicRow) }
        val shown get() = if (by != null && by == proof) raw else plain
        /** The same rows, as an earlier part of a list that grew. */
        fun earlier() = if (raw.all { it.optBoolean("earlier") }) this else
            Read(raw.map { JSONObject().apply { for (key in it.keys()) put(key, it.get(key)) }.put("earlier", true) }, by, from)
        fun without(exclude: Set<String>) = if (exclude.isEmpty() || ids.none { it in exclude }) this else
            Read(raw.filter { it.text("id") !in exclude }, by, from)
        /** The document these rows were read in. Empty when they do not say. */
        val page get() = pageOf(from.firstOrNull().orEmpty())
        /** The one reading of the page that all of this came from. Empty when it does not say, or says two. */
        val reading = rows.mapTo(HashSet()) { it.text("reading") }.singleOrNull().orEmpty()
        /** The same rows of the same reading, for the same person. There is nothing to draw again. */
        fun repeats(other: Read) = reading.isNotEmpty() && reading == other.reading && by == other.by && from == other.from && ids == other.ids
        /** It names another document or person than [now], which is proven. */
        fun strange(now: String) = from.any { it != now }
        val ids = raw.map { it.text("id") }
    }
    /** The document whose reader was proven last and that reader, as its rows name them. Empty without a proof. */
    private var seen by mutableStateOf("")
    private val proof get() = seen.takeIf { it.isNotEmpty() && searcher != null }
    /** Rows arrived that the proof did not cover, so the next proof has to read them again. */
    private var stripped = false
    private var proofs by mutableIntStateOf(0)
    private fun prove(page: String, name: String) {
        seen = if (page.isEmpty()) "" else "$page $name"
        if (stripped) { stripped = false; proofs++ }
    }
    private fun pageOf(stamp: String) = stamp.substringBefore(' ')
    /** What was accepted for one page since it was last loaded: the document, and those it replaced. */
    private class Accepted(val target: String) {
        var page = ""
        val replaced = HashSet<String>()
    }
    /** The highest reading of each document. A document counts on, also when the applet leaves it and comes back. */
    private val readings = object : LinkedHashMap<String, Int>(16, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Int>) = size > 60
    }
    private var accepted = Accepted("")

    /**
     * A page can be read twice, and one document again and again, and any of that can arrive late. [reading] names the
     * document and counts its readings. A lower count is dropped, and so is a document that another one replaced. Of two
     * documents the proven one is newer. Only without a proof the moment in their names decides, because a clock can be
     * set back and two moments can be equal. What does not say where it was read passes.
     */
    private fun outdated(key: String, reading: String): Boolean {
        val target = key.substringBefore('#')
        if (accepted.target != target) accepted = Accepted(target)
        val page = reading.substringBefore('.')
        val count = reading.substringAfter('.', "").toIntOrNull()
        val last = accepted
        if (page.isEmpty()) return false
        if (count != null && count < (readings[page] ?: 0)) return true
        if (page in last.replaced && page != pageOf(seen)) return true
        if (page == last.page) {
            if (count != null) readings[page] = count
            return false
        }
        if (last.page.isNotEmpty()) {
            val newer = when (pageOf(seen)) {
                page -> true
                last.page -> false
                else -> page.take(8) > last.page.take(8)
            }
            // Should it be the newer one after all, its proof reads it again.
            if (!newer) { stripped = true; return true }
            last.replaced.remove(page)
            last.replaced.add(last.page)
        }
        last.page = page
        if (count != null) readings[page] = count
        return false
    }
    /** The votes and controls of [row] are those of whoever is proven now, in the page that proved it. */
    internal fun stands(row: JSONObject) = row.text("seenBy").let { it.isNotEmpty() && it == proof }
    /** A row that a menu kept. Once its proof is gone it says only what anyone may read. */
    private fun current(row: JSONObject) = if (row.has("seenBy") && !stands(row)) publicRow(row) else row

    /** The page on screen came from another document than the one that is proven, so its votes can't be shown. */
    private val misread get() = proof.let { now ->
        now != null && !refreshing && (reads.orEmpty().drop(older.size) + listOfNotNull(detailRead)).any { it.strange(now) }
    }
    /** That page was already asked for once more in this visit. */
    private var mended by mutableStateOf(false)

    /**
     * Reads a page once more when its rows and the proof belong to different documents, whichever came first. Once for
     * each time the page is opened, refreshed or grown, so a page that never agrees shows no votes and is left alone.
     */
    private suspend fun mend() {
        fun due() = misread && !mended && !inWebsite && !formShown && !actions.busy
        while (true) {
            snapshotFlow { due() }.first { it }
            // The other half of a page that just opened may still be on its way.
            delay(2000)
            if (!due()) continue
            mended = true
            bring(if (route == "/item") path else tail)
        }
    }
    /** The colours and reading size now on screen, for the header that stays above a website. */
    internal var look: Palette? = null

    // What a page showed when the person left it, so Back has it at once. It lives in memory only, for this
    // account, without vote, reply or moderation controls. The live page replaces it.
    private class SearchVisit(val key: String, val position: LazyListState, val counts: JSONObject, val extra: ExtraHits)
    private class Kept(val path: String, val owner: String, val saved: Long, val rows: List<JSONObject>, val detail: JSONObject?,
                       val search: SearchVisit?, val more: String, val parts: Int, val collapsed: Map<String, Boolean>,
                       val older: List<Read>, val tail: String, val passed: Set<String>, val barren: Int, val filter: DiscussionFilter)
    private class Destination(val path: String, val readerOffset: Int, kept: Kept? = null, var search: Search? = null) {
        var kept by mutableStateOf(kept)
    }
    private var returning: Kept? = null
    /** The kept page on screen, until live rows replace it. */
    private var displayed: Kept? = null

    private fun keep(): Kept? {
        val source = rows?.takeIf { it.isNotEmpty() || detail != null || searching && results != null } ?: return null
        if (route in listOf("/hidden", "/upvoted", "/submit") || path.startsWith("@") && !searching) return null
        val visit = if (searching) {
            if (!searchProven || search.idle) return null
            SearchVisit(search.archiveKey, searchPosition, results ?: return null, extra)
        } else null
        // Repeated visits to a page that never became live must not make it look newer.
        val saved = if (searching) searchAt else android.os.SystemClock.elapsedRealtime() - (previewAge ?: 0)
        return Kept(path, known, saved, if (searching) source else source.map(::previewRow), detail?.let(::previewRow),
            visit, more, parts, collapsed.toMap(), older, tail, passed, barren, threadFilter)
    }

    private fun restoreKept(): Boolean {
        val kept = returning ?: return false
        returning = null
        val age = android.os.SystemClock.elapsedRealtime() - kept.saved
        if (kept.path != path || age !in 0L..KEPT || known != kept.owner) return false
        if (searching) {
            val visit = kept.search ?: return false
            if (searchHidden || visit.key != search.archiveKey) return false
            results = visit.counts
            searchPosition = visit.position
            searchAt = kept.saved
            extra = visit.extra
        }
        reads = listOf(Read(kept.rows))
        older = kept.older
        tail = kept.tail
        passed = kept.passed
        barren = kept.barren
        detail = kept.detail
        more = kept.more
        parts = kept.parts
        threadFilter = kept.filter
        collapsed.putAll(kept.collapsed)
        previewAge = age
        displayed = kept
        return true
    }

    /** Someone else is here now, or nobody. What was offered to the last person must not act for the next. */
    private fun forgetPerson() {
        said = null
        asking = null
        sharing = null
        storyMenu = null
        commentMenu = null
        unsaved = null
        offerReplies = false
        posting.forget()
        answers.forget()
    }

    private fun forgetKept() {
        returning = null
        lists.clear()
        forgetPages()
        for (index in history.indices) history[index].kept = null
        pages.forEach { it.kept = null }
    }

    /** The main lists as they were left, for a swipe back to them. */
    private val lists = mutableStateMapOf<String, Kept>()
    /** What [path] will show when a swipe to it ends, by the same rules, or null when it has to be read first. */
    internal fun peek(path: String): List<JSONObject>? {
        val now = android.os.SystemClock.elapsedRealtime()
        val kept = lists[path]?.takeIf { it.owner == known && now - it.saved in 0L..KEPT }?.rows
            ?: recent[path]?.takeIf { account.isEmpty() && now - it.saved in 0L..RECENT }?.stories
        return kept?.let(::wanted)
    }
    /** [peek] has something for [path] that is still recent enough. */
    internal fun keeps(path: String): Boolean {
        val now = android.os.SystemClock.elapsedRealtime()
        return lists[path]?.let { it.owner == known && now - it.saved in 0L..KEPT } == true ||
            account.isEmpty() && recent[path]?.let { now - it.saved in 0L..RECENT } == true
    }
    /** Changes with every proof, and with the loss of one. */
    internal val standing: Any get() = generation to seen
    /** Whose lists these are, also while the next page still has to prove it. Empty for a reader without an account. */
    internal fun listsOf() = if (signedOut) "" else known
    /** Drops the pictures of earlier pages that a back gesture would show. */
    var forgetPages: () -> Unit = {}

    /** A long list grows in place. [tail] is the page of it that the site shows now, and [older] came before that. */
    private var older: List<Read> = emptyList()
    private var tail = "/"
    /** The names of the pages in [older]. */
    private var passed = emptySet<String>()
    val listPage get() = Regex("[?&]p=(\\d+)").find(tail)?.groupValues?.get(1)?.toIntOrNull() ?: 1
    var extending by mutableStateOf(false)
        private set
    /** The next page was asked for and did not come. What is there stays, and the person can ask again. */
    var late by mutableStateOf(false)
        private set
    /** The site named a page as the next one that is in the list already. Going there would never end. */
    var repeated by mutableStateOf(false)
        private set
    /** The page on screen has said itself what comes after it. Until then [more] may be what an earlier reading said. */
    private var linked = false
    /** What an earlier reading said was put aside, so it can't be told yet whether this is the end. */
    internal var unsaid by mutableStateOf(false)
        private set
    private fun unlink() {
        if (linked) return
        more = ""
        unsaid = true
    }
    /** How many pages in a row brought nothing that was not in the list already. */
    private var barren by mutableIntStateOf(0)
    /** The next page is no longer asked for by itself. The person can still ask for it. */
    internal val tiring get() = barren >= BARREN
    private fun grow(page: Read) {
        val fresh = if (older.isEmpty()) page else page.without(older.flatMapTo(HashSet()) { it.ids })
        // Reading the last page again after Back is no reason to go on by itself. Rows that were not there before are.
        if (extending) barren = if (fresh.ids.isEmpty()) barren + 1 else 0
        else if (barren != 0) {
            val had = reads.orEmpty().flatMapTo(HashSet()) { it.ids }
            if (fresh.ids.any { it !in had }) barren = 0
        }
        unlink()
        place(older + fresh)
    }
    private fun follow(key: String, link: String?) {
        linked = true
        unsaid = false
        val next = nextPage(key, link)
        repeated = next.isNotEmpty() && pageName(next).let { it == pageName(key) || it in passed }
        more = if (repeated || '?' !in next) "" else next
    }
    /** The next page can be asked for now. A list that waits for this has to hear when it changes. */
    internal val mayExtend get() = !extending && !refreshing && more.isNotEmpty() && previewAge == null && !actions.busy && !inWebsite && reads != null
    fun extend() {
        if (!mayExtend) return
        if (formShown) return leaveForm { extend() }
        val shown = reads ?: return
        extending = true
        older = shown.map { it.earlier() }
        passed = passed + pageName(tail)
        tail = more
        more = ""
        watch?.cancel()
        failure = ""
        load(true)
    }
    /** Reads the last page once more, where the next one did not come or could not be told. */
    fun again() {
        if (refreshing || actions.busy || inWebsite || reads == null) return
        if (formShown) return leaveForm { again() }
        late = false
        repeated = false
        extending = true
        more = ""
        watch?.cancel()
        failure = ""
        load(true)
    }
    /** Brings the site back to the list after an action on another page. What is on screen stays. */
    internal fun reload() {
        if (path.startsWith("@") || inWebsite || formShown) return
        val target = tail
        val prior = watch
        val opened = visit
        active?.launch {
            if (watch !== prior || visit != opened || target != tail || inWebsite || formShown) return@launch
            try { bring(target) }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) { recordFailure(error) }
        }
    }

    /** What just happened, with one step such as Undo. */
    class Said(val text: String, val offer: String, val act: () -> Unit, val savedId: String? = null)
    private val messages = Owned<Said> { searcher }
    var said: Said? by messages
    fun say(text: String, offer: String = "", act: () -> Unit = {}) { said = Said(text, offer, act) }
    internal val questions = Owned<Question> { searcher }
    var asking: Question? by questions
    /** What the person wanted to do when it turned out to need an account. */
    internal val needing = Opened("")
    var needs by needing
    internal val shares = Owned<JSONObject> { searcher }
    var sharing: JSONObject? by shares
    /** How many stories a refresh brought, for a moment after it. */
    var arrivals by mutableStateOf<Int?>(null)
    private var before: Set<String> = emptySet()
    /** When the list on screen was read, on the phone's clock. */
    var readAt = 0L
        private set
    /** The site ended a session that this visit had. */
    var lapsed by mutableStateOf(false)
        private set
    /** Until when a verified account is the result of a sign-in the person just did, on the phone's clock. */
    private var signingIn = 0L
    /** The person went to the site to sign out, so the end of the session is no surprise. */
    private var signingOut = false

    /** The last account this process saw. An unverified moment between two pages does not change it. */
    private var known = ""
        set(value) {
            if (field == value) return
            if (field.isNotEmpty()) forgetPerson()
            field = value
            forgetKept()
            // The page on screen was kept for someone else. The read in progress brings the live one.
            val old = displayed ?: return
            if (detail === old.detail) detail = null
            if (searching && results === old.search?.counts) results = null
            more = ""
            rows = null
            restorePublicFeed()
        }
    private val history = mutableStateListOf<Destination>()
    var path by mutableStateOf("/")
        private set
    /**
     * The main list that everything else was opened from, or that is on screen now. It stays laid out under those pages,
     * so going back only has to uncover it. A main list opened as a page of its own has nothing under it.
     */
    internal val floor: String? by derivedStateOf {
        val first = history.firstOrNull()?.path
        (first ?: path).takeIf { it in mainLists && (first == null && !reading || first != null && path !in mainLists) }
    }
    /** Another page lies over [floor]. */
    internal val covered by derivedStateOf { floor != null && history.isNotEmpty() }
    /** The rows of [floor] may still be shown when the page over it goes. They go with what was kept of that list. */
    internal val floorKept by derivedStateOf { history.firstOrNull()?.kept != null }
    var surface: suspend (Boolean) -> Unit = {}
    /** Puts search, or the main layer, in front at once. */
    var raise: (Boolean) -> Unit = {}
    /** Every row asks this. It answers from memory, so another list does not draw the rows of this one again. */
    val searching by derivedStateOf { path == "@search" }
    var search by mutableStateOf(Search())
    var results by mutableStateOf<JSONObject?>(null)
    var account by mutableStateOf("")
        private set
    var signedOut by mutableStateOf(false)
        private set
    val actions = Actions(this)
    fun foreground() = active
    private var guard: java.io.Closeable? = null
    private var epoch = ""
    private var generation by mutableLongStateOf(0L)
    private fun revoke() {
        generation++
        cancelMoreResults()
        // An open menu or question was made for the account that was verified a moment ago.
        if (account.isNotEmpty()) { storyMenu = null; commentMenu = null }
        if (asking?.owner?.isNotEmpty() == true) asking = null
        account = ""
        seen = ""
        if (picturedOwn) { picturedOwn = false; forgetPages() } else hidePages()
        actions.invalidate()
        siteLists?.revoke()
        activityChecks?.revoke()
        people.revoke()
        form = null
        if (route in listOf("/hidden", "/upvoted")) {
            rows = null
            more = ""
            storyMenu = null
        }
    }
    val library = Library()
    internal var mountArchive: suspend () -> Unit = {}
    internal var activityChecks: ActivityChecks? = null
    internal var siteLists: SiteLists? = null
    internal var preferences: Reading? = null
    internal var browse: (String) -> Unit = {}
    internal var articlePanel: ((JSONObject, ArticleReader, LeaveArticle) -> LinkPanel)? = null
    internal var articleTextSize: () -> Int = { 20 }
    private var opening by mutableStateOf<Pair<Job, String>?>(null)
    internal val openingLink get() = opening?.second.orEmpty()
    internal var offerDiscussion by mutableStateOf("")
        private set
    private var firstTextPost = false
    internal val storyMenus = Opened<JSONObject?>(null)
    private var storyRow by storyMenus
    private val shownStory by derivedStateOf { storyRow?.let(::current) }
    var storyMenu: JSONObject?
        get() = shownStory
        set(value) { storyRow = value }
    internal val shelf = Shelf(this)
    internal val people = People(this)
    internal val posting = Posting(this)
    internal val answers = Replying(this)
    /** Asked once, after the first reply went through. */
    var offerReplies by mutableStateOf(false)
    /** What to ask before the page is left with changes that were not saved. */
    internal var unsaved by mutableStateOf<Question?>(null)
    internal val savedFiles = SavedFiles(this)
    /** Saves at once. A story that is already saved opens its categories instead. */
    fun keep(story: JSONObject) { storyMenu = null; shelf.keep(story) }
    /** Asks which categories a story goes to. */
    fun save(story: JSONObject) { storyMenu = null; shelf.choose(story) }
    internal fun defaultFolders() = library.folders.map { it.text("id") }
        .filter { it == preferences?.defaultFolder }.toSet()

    internal val sharedPosts = Opened<SharedPost?>(null)
    internal var sharedPost by sharedPosts
    var home = "/"
    private class Visit(val page: Int, val position: LazyListState, var kept: Kept? = null)
    private val pages = mutableListOf<Visit>()
    private var searchPosition by mutableStateOf(LazyListState())

    private lateinit var archive: ArchivePages
    internal lateinit var sidePages: ReadingPages
        private set
    internal val guides = GuideCopies()
    internal val documents = Opened<ReadingTarget?>(null)
    internal var document by documents
    private var searchAt = 0L
    private var past by mutableStateOf<List<JSONObject>>(emptyList())
    /** Repeating a query after editing it is a new attempt, even if the words are identical. */
    private class Attempt(val request: Search)
    private data class Demand(val attempt: Attempt?, val generation: Long, val proven: Boolean)
    private var pending by mutableStateOf<Attempt?>(null)
    /** Rows of the search before this one. They fill the page only while the new one is on its way. */
    val previousResults get() = if (pending != null && failure.isEmpty()) past else emptyList()

    /** The person's usual type, order and dates. */
    var searchDefault = Search()
    /** The field has the keyboard: suggestions show, and results follow the words after a pause. */
    var typing
        get() = focused
        set(value) {
            // Words that are out of sight stay with whoever wrote them.
            if (value && !focused && !searchHidden) asker = searcher
            focused = value
        }
    private var focused by mutableStateOf(false)
    /** What stands in the field, also before it is searched for. */
    var words by mutableStateOf("")
    internal val desk get() = drafts.desk
    /** Who asked for the search on screen. Null when nobody was verified yet, [UNCLAIMED] when that was before a restart. */
    private var asker by mutableStateOf<String?>(null)
    /** The search on screen was made by someone who is not verified now, so it stays out of sight. */
    val searchHidden get() = searching && (focused || !search.idle || words.isNotBlank()) && asker != searcher
    /** Words may leave the phone: whoever asked for this search is the one verified right now. */
    private val searchProven get() = searcher != null && asker == searcher
    /** Android ended the applet. The words of a search are private, so nothing it kept can bring one back. */
    private var wordsLost = false

    /** The site said who is here. The searches of anyone else go, with their places in Back. */
    private fun meet(next: String) {
        publisher?.identity?.confirm(next)
        if (desk.meet(next)) {
            publisher?.shortcut?.let(messages::dismiss)
            guides.clear()
            dropSearches()
        }
        if (asker == null || asker == UNCLAIMED) asker = next
    }

    private fun dropSearches() {
        history.forEach { if (it.path == "@search") { it.search = searchDefault; it.kept = null } }
        newSearch()
    }

    /** Puts the start page of search where the last search was. */
    fun newSearch() {
        focused = false
        words = ""
        pages.clear()
        lists.remove("@search")
        extra = ExtraHits()
        past = emptyList()
        search = searchDefault
        searchPosition = LazyListState()
        asker = searcher
        if (!searching) return
        results = null
        rows = null
        read(true)
    }

    /** The cross in the field. It takes back the search itself, with its filters, and not only the words. */
    fun clearSearch() {
        words = ""
        past = emptyList()
        searchFor(searchDefault)
    }

    /** Update suggestions and disable old hits immediately. Only the network read waits for typing to pause. */
    internal fun editSearch(text: String) {
        if (!searching || searchHidden) return
        words = text
        if (text.trim() != search.query) searchFor(search.copy(query = text.trim(), page = 0, prefix = true, row = ""))
    }

    private class ExtraHits(val pages: Int = 0, val rows: List<JSONObject> = emptyList())
    private var extra by mutableStateOf(ExtraHits())
    private var extendingSearch: Job? = null
    private val nextPage get() = search.page + 1 + extra.pages
    val moreResults get() = (results?.optInt("pages") ?: 0) > nextPage && nextPage * search.size < 1000

    fun findStories(query: String) = findStories(Search(query.take(200), prefix = false))
    internal fun findStories(next: Search) {
        if (formShown) return leaveForm { findStories(next) }
        go("@search", true, PageMove.FORWARD) {
            search = next
            asker = searcher
            typing = false
            words = next.query
            pages.clear()
            extra = ExtraHits()
            searchPosition = LazyListState()
        }
    }

    fun searchFor(next: Search, push: Boolean = false) {
        if (!searching || searchHidden || next == search && failure.isEmpty()) return
        // The archive treats a prefix exactly like the same submitted words and filters.
        if (!push && !next.idle && !search.idle && next.archiveKey == search.archiveKey &&
            failure.isEmpty() && (pending != null || results != null)) {
            search = next
            return
        }
        // The start page and a first search are two pages to the eye, but one place in the history.
        if (push) {
            if (pages.size == 24) pages.removeAt(0)
            pages.add(Visit(search.page, searchPosition, keep()))
            move(PageMove.FORWARD)
        } else {
            pages.clear()
        }
        storyMenu = null
        commentMenu = null
        cancelMoreResults()
        extra = ExtraHits()
        lists.remove("@search")
        // Without words there is nothing on its way that old rows could stand in for.
        past = if (next.idle) emptyList() else rows?.take(60) ?: past
        results = null
        rows = null
        failure = ""
        notice = ""
        refreshRead = false
        searchPosition = LazyListState()
        search = next
        asker = searcher
        if (watch?.isActive == true) pending = if (search.idle) null else Attempt(next)
        else read(true)
    }

    /** The screen owns the subscription. A change of query or proof cancels its outstanding page. */
    private suspend fun followSearch() {
        fun current(demand: Demand) = active != null && searching && pending === demand.attempt &&
            demand.attempt != null && generation == demand.generation && demand.proven == searchProven
        snapshotFlow { Demand(pending, generation, searchProven) }.reconcileLatest(
            quietMs = 0,
            wanted = ::current,
            read = { demand, wanted ->
                val request = checkNotNull(demand.attempt).request
                if (!demand.proven) {
                    delay(15_000)
                    null
                } else {
                    failure = ""
                    // The keyboard's Search action accepts the query and skips the remaining pause.
                    if (request.prefix && typing) withTimeoutOrNull(240) {
                        snapshotFlow { typing && search.prefix }.first { !it }
                    }
                    archive.fetch(request, wanted)
                }
            },
            failed = { _, error ->
                recordFailure(error)
                pending = null
                failure = "Couldn’t read these search results"
            },
            publish = { demand, page ->
                if (!demand.proven) {
                    // Still pending. When the site confirms the same person, try this request.
                    failure = "We couldn’t check your account, so nothing was searched"
                } else if (page != null) {
                    pending = null
                    searchAt = android.os.SystemClock.elapsedRealtime()
                    past = emptyList()
                    results = page.counts
                    rows = if (extra.pages == 0) page.rows else (page.rows + extra.rows).distinctBy { it.text("id") }
                    failure = ""
                }
            }
        )
    }

    /** A separate read for paging, earlier discussions or a saved-search check. */
    internal suspend fun archivePage(request: Search, allowed: () -> Boolean): List<JSONObject>? {
        val owner = generation
        fun current() = active != null && generation == owner && allowed()
        if (!current()) return null
        return try {
            archive.fetch(request, ::current)?.rows?.takeIf { current() }
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (error: Exception) {
            recordFailure(error)
            null
        }
    }

    private fun cancelMoreResults() {
        extendingSearch?.cancel()
        extendingSearch = null
        if (searching) extending = false
    }

    fun showMoreResults() {
        val scope = active ?: return
        if (!searching || !searchProven || extending || pending != null || !moreResults) return
        val request = search.copy(page = nextPage)
        val owner = generation
        extending = true
        val job = scope.launch(start = CoroutineStart.LAZY) {
            val thisPage = coroutineContext.job
            fun current() = extendingSearch === thisPage && generation == owner && searching && searchProven
            try {
                val found = archivePage(request, ::current)
                if (!current()) return@launch
                if (found == null) say("Couldn’t load more results")
                else {
                    extra = ExtraHits(extra.pages + 1, extra.rows + found)
                    rows = (rows.orEmpty() + found).distinctBy { it.text("id") }
                }
            } finally {
                if (extendingSearch === thisPage) {
                    extendingSearch = null
                    extending = false
                }
            }
        }
        extendingSearch = job
        job.start()
    }

    var focusSearch by mutableIntStateOf(0)
        private set

    /** Scrolls the page to a row, or jumps there when animations are off on the phone. */
    private fun glide(target: Int) {
        val scope = active
        if (scope == null || !ValueAnimator.areAnimatorsEnabled()) scroll.requestScrollToItem(target)
        // The session scope has no frame clock, which an animation needs.
        else scope.launch(AndroidUiDispatcher.Main) { scroll.animateScrollToItem(target) }
    }

    fun tab(destination: String) {
        if (destination == path && !pushed) {
            when (destination) {
                "@search" -> when {
                    search.idle || typing -> focusSearch++
                    scroll.firstVisibleItemIndex == 0 -> { typing = false; searchFor(searchDefault) }
                    else -> glide(0)
                }
                else -> glide(0)
            }
            return
        }
        go(destination, false, PageMove.SWAP) {
            history.clear()
            pages.clear()
        }
    }

    val route get() = path.substringBefore('?')
    private var detailRead by mutableStateOf<Read?>(null)
    var detail: JSONObject?
        get() = detailRead?.shown?.first()
        set(value) { detailRead = value?.let { Read(listOf(it)) } }
    private val profiles = linkedMapOf<String, JSONObject>()
    var profile by mutableStateOf<JSONObject?>(null)
    var reading by mutableStateOf(false)
        private set
    var articleScroll by mutableStateOf(ScrollState(0))
        private set
    private val readerOffset get() = if (reading && route == "/item") articleScroll.value else -1
    fun openArticle() {
        move(PageMove.FORWARD)
        resumeArticle(0)
    }
    fun closeArticle() {
        if (reading) move(PageMove.BACK)
        resumeArticle(-1)
    }

    private fun resumeArticle(offset: Int) {
        reading = offset >= 0 && route == "/item"
        articleScroll = ScrollState(offset.coerceAtLeast(0))
    }
    internal var threadFilter by mutableStateOf(DiscussionFilter())
    internal fun displayedRows(source: List<JSONObject>): List<JSONObject> {
        val rules = preferences
        if (onBoard) return threadFilter.apply(source, emptyMap()).filter { rules?.accepts(it) != false }
        if (route == "/item") return threadFilter.apply(source,
            if (rules?.muted(Mute.AUTHOR).isNullOrEmpty()) collapsed else source.filter(::folded).associate { it.text("id") to true })
        // The site shows the answers of others in between. This list is what one person wrote.
        val entries = if (route == "/threads" && listOwner.isNotEmpty()) source.filter { it.text("author") == listOwner }
            .map { if (it.optInt("depth") == 0) it else JSONObject(it.toString()).put("depth", 0) } else source
        if (rules == null) return entries
        if (route == "/hidden") return entries.filter { actions.hidden(it.text("id")) != false }
        if (route in setOf("/upvoted", "/submitted", "/favorites", "/threads")) return entries
        return wanted(entries)
    }
    /** Without what the person muted or hid. */
    private fun wanted(source: List<JSONObject>) = preferences?.let { rules ->
        source.filter { rules.accepts(it) && actions.hidden(it.text("id")) != true }
    } ?: source

    /** The months of the hiring threads, newest first, once they have been listed. */
    /** The months to choose from. They outlive the page they were read on, so they are public. */
    internal var hiringThreads by mutableStateOf<List<JSONObject>>(emptyList())
    /** The latest hiring thread is being looked up. */
    internal var seekingHiring by mutableStateOf(false)
    var parts by mutableIntStateOf(1)
    var partsLoaded by mutableIntStateOf(0)
    val collapsed = mutableStateMapOf<String, Boolean>()
    /** Comments of muted people that were opened all the same. */
    private val opened = mutableStateMapOf<String, Boolean>()
    internal fun folded(row: JSONObject): Boolean {
        val id = row.text("id")
        return collapsed.containsKey(id) || !opened.containsKey(id) && row.text("author").lowercase() in preferences?.muted(Mute.AUTHOR).orEmpty()
    }
    internal fun fold(id: String, on: Boolean) {
        if (on) { collapsed[id] = true; opened.remove(id) } else { collapsed.remove(id); opened[id] = true }
    }
    private val positions = linkedMapOf<String, LazyListState>()
    val scroll get() = if (searching) searchPosition else placeIn(path)
    internal fun placeIn(path: String) = positions.getOrPut(path) {
        // The list that is laid out under the other pages holds on to its place.
        if (positions.size >= 24) positions.keys.firstOrNull { it != floor }?.let(positions::remove)
        LazyListState()
    }
    internal val pageMenus = Opened(false)
    var options by pageMenus
    internal val orders = Opened(false)
    var ordering by orders
    /** The first page after installing is open. */
    var welcoming by mutableStateOf(false)
        internal set
    internal var onWelcomed: () -> Unit = {}
    internal fun welcomed() {
        if (!welcoming) return
        welcoming = false
        onWelcomed()
    }
    internal var earlier by mutableStateOf<EarlierPosts?>(null)
    /** The comment whose menu is open. */
    internal val commentMenus = Opened<JSONObject?>(null)
    private var commentRow by commentMenus
    private val shownComment by derivedStateOf { commentRow?.let(::current) }
    var commentMenu: JSONObject?
        get() = shownComment
        set(value) { commentRow = value }
    var previewAge by mutableStateOf<Long?>(null)
        private set
    private var openingRead by mutableStateOf<Read?>(null)
    var openingStory: JSONObject?
        get() = openingRead?.shown?.first()
        private set(value) { openingRead = value?.let { Read(listOf(it)) } }
    // Only the seven public story feeds can enter this short-lived preview.
    // Never retain a personalized order, action flags, forms or private routes.
    private data class Preview(val saved: Long, val stories: List<JSONObject>)
    private val recent = mutableStateMapOf<String, Preview>()

    private fun rememberPublicFeed() {
        val source = rows ?: return
        if (previewAge != null || chosen?.path != path || route == "/newcomments") return
        if (source.isEmpty() || source.any { !it.optBoolean("publicView") }) {
            recent.remove(path)
            return
        }
        val fields = listOf("id", "title", "domain", "articleUrl", "rank", "submitter", "age", "score", "comments")
        recent[path] = Preview(android.os.SystemClock.elapsedRealtime(), source.take(60).map { row ->
            JSONObject().apply { for (field in fields) put(field, row.text(field)) }
        })
    }

    private fun restorePublicFeed() {
        val saved = recent[path] ?: return
        val age = android.os.SystemClock.elapsedRealtime() - saved.saved
        if (age !in 0L..RECENT || account.isNotEmpty()) {
            recent.remove(path)
            return
        }
        reads = listOf(Read(saved.stories))
        previewAge = age
    }

    private var cachedRows = false
    private var reads by mutableStateOf<List<Read>?>(null)
    private val currentRows by derivedStateOf {
        reads?.let { all -> all.singleOrNull()?.shown ?: all.flatMap { it.shown }.distinctBy { it.text("id") } }
    }
    var rows: List<JSONObject>?
        get() = currentRows
        set(value) = place(value?.let { listOf(Read(it)) })
    private fun place(value: List<Read>?) {
        reads = value
        if (value != null) {
            readAt = System.currentTimeMillis()
            slowed = 0
            if (refreshRead && refreshing && before.isNotEmpty()) arrivals = value.sumOf { part -> part.ids.count { it !in before } }
        }
        displayed = null
        previewAge = null
        cachedRows = false
        refreshing = false
    }
    var more by mutableStateOf("")
    private var noticeText by mutableStateOf("")
    var notice: String
        get() = noticeText
        set(value) {
            noticeText = value
            offerReload = false
            offerDiscussion = ""
        }
    var offerReload by mutableStateOf(false)
        private set
    private var refreshRead = false
    /** The last failure came from the shape of the page, not from the connection. */
    var unreadable by mutableStateOf(false)
        private set
    /** Replies nobody has looked at yet, counted by the checks the person turned on. */
    val newReplies get() = activityChecks?.unseen ?: 0
    var accountUnavailable by mutableStateOf(false)
        private set
    /** How often the site asked to slow down since it last answered. Each wait is twice as long as the one before. */
    internal var slowed = 0
    internal var siteNotice by mutableStateOf<JSONObject?>(null)
        private set
    internal val siteBreak get() = siteNotice?.text("kind") == "break"

    internal fun clearPreviews() {
        forgetKept()
        guides.clear()
        profiles.clear()
        library.forgetIndex()
        recent.clear()
        past = emptyList()
    }

    internal fun previewCount() = library.cachedPages + profiles.size + recent.size + guides.count() + history.count { it.kept != null } +
        pages.count { it.kept != null } + if (returning != null) 1 else 0

    private var problem by mutableStateOf("")
    var failure: String
        get() = problem
        set(value) {
            problem = if (refreshRead && value.isNotEmpty()) "Couldn’t refresh. $value" else value
            if (value.isNotEmpty()) refreshing = false
        }
    val chosen get() = feeds.firstOrNull { it.path == path.substringBefore('?') }
    val pushed get() = history.isNotEmpty()

    // Android may persist this bundle. Never include account names from private
    // lists, proof, form contents, drafts, the words of a search, page snapshots or pending operations.
    private var reloadAfterRestore = false
    private fun restorable(key: String) = when (key.substringBefore('?')) {
        "/hidden", "/upvoted" -> "@me"
        "/submit" -> "@post"
        // An earlier version had a page of its own for this text of the site.
        "/showhn.html" -> "/show"
        else -> key
    }

    fun snapshot() = Bundle().apply {
        putString("path", restorable(path))
        putString("home", home)
        putStringArrayList("history", ArrayList(history.map { restorable(it.path) }))
        putIntArray("articles", history.map { it.readerOffset }.toIntArray())
        putInt("readerOffset", readerOffset)
        // All visits share one query. Persist only page and anchor per visit.
        val visits = pages + Visit(search.page, searchPosition)
        putIntArray("visits", visits.flatMap {
            listOf(it.page, it.position.firstVisibleItemIndex, it.position.firstVisibleItemScrollOffset)
        }.toIntArray())
        desk.searches = Desk.Searches(search, asker, words, typing, history.map { it.search })
        putInt("parts", parts)
        putBoolean("siteForm", formShown)
        for ((key, position) in positions) if (key == restorable(key)) {
            putIntArray("scroll:$key", intArrayOf(position.firstVisibleItemIndex, position.firstVisibleItemScrollOffset))
        }
    }

    internal fun canFollowLink() = !siteBreak && !inWebsite && !formShown && !actions.busy && actions.decision == null &&
        !actions.held && !actions.unread && actions.review?.target !in listOf("post", "submit") && actions.prepared.isEmpty() && actions.failedReply.isEmpty() &&
        path !in listOf("/submit", "@post") && !path.startsWith("@reply:")

    internal fun followLink(destination: String) {
        document = null
        storyMenu = null
        commentMenu = null
        if (destination == path) return
        if (active == null) reloadAfterRestore = true
        open(destination)
    }

    internal fun startAt(destination: String) {
        check(active == null && history.isEmpty())
        path = destination
        reloadAfterRestore = true
    }

    fun restore(state: Bundle) {
        path = restorable(state.getString("path", "/"))
        home = state.getString("home", "/")
        history.clear()
        val offsets = state.getIntArray("articles")
        state.getStringArrayList("history").orEmpty().forEachIndexed { index, route ->
            history.add(Destination(restorable(route), offsets?.getOrNull(index) ?: -1))
        }
        resumeArticle(state.getInt("readerOffset", -1))
        pages.clear()
        state.getIntArray("visits")?.asList()?.chunked(3)?.forEach { (page, index, offset) ->
            pages.add(Visit(page, LazyListState(index, offset)))
        }
        if (pages.isNotEmpty()) searchPosition = pages.removeAt(pages.lastIndex).position
        val left = desk.searches?.takeIf { it.trail.size == history.size }
        if (left != null) {
            search = left.now
            focused = left.typing
            words = left.words
            asker = left.asker ?: UNCLAIMED
            history.forEachIndexed { index, place -> place.search = left.trail[index] }
        } else {
            // An earlier version left the words of a search in here. Nothing says whose they were, so none are read.
            search = Search(page = state.getIntArray("visits")?.let { it.getOrNull(it.size - 3) } ?: 0)
            wordsLost = true
        }
        parts = state.getInt("parts", 1)
        formShown = state.getBoolean("siteForm")
        for (key in state.keySet().filter { it.startsWith("scroll:") }) {
            val anchor = state.getIntArray(key) ?: continue
            positions[key.removePrefix("scroll:")] = LazyListState(anchor[0], anchor[1])
        }
        reloadAfterRestore = path != "/"
    }

    fun attach(client: Session, scope: CoroutineScope) {
        session = client
        archive = ArchivePages(client)
        sidePages = ReadingPages(client)
        library.session = client
        actions.client = client
        // Keep listening while stopped. A renderer failure may cover the website
        // after the foreground subscriptions have already been cancelled.
        active = scope
        if (guard == null) guard = client.onSignal { signal ->
            if (signal is SessionSignal.Website) {
                if (signal.visible) website = signal.context
                else if (website == signal.context) website = null
            }
            if (signal is SessionSignal.Website && signal.context == "primary") {
                inWebsite = signal.visible
                if (signal.visible) {
                    // Whatever brought it up, words can be typed there from now on. What was known about the page
                    // before is void, and so is a wait for the account that an earlier opening left behind.
                    visit++
                    formShown = true
                    regaining?.cancel()
                }
                if (!signal.visible && signingIn == Long.MAX_VALUE) signingIn = android.os.SystemClock.elapsedRealtime() + 15_000
                if (signal.visible) {
                    if (searching) active?.launch(start = CoroutineStart.UNDISPATCHED) { lend(true) }
                    // The account can change on the website.
                    forgetKept()
                    accountWatch?.cancel()
                    signedOut = false
                    revoke()
                } else {
                    active?.let { foreground ->
                        if (searching) foreground.launch { lend(false) }
                        // Nothing is typed there while it is covered, so a page without changes needs no more care.
                        if (formShown) foreground.launch { if (formLeft() == true) formShown = false }
                        observeAccount(foreground)
                        val elsewhere = strayed
                        val bare = nameless
                        strayed = false
                        nameless = false
                        mended = false
                        if (path == "@post") posting.returned()
                        if (path.startsWith("@reply:")) { answers.returned(); read(false) }
                        else if (path == "/submit" || route in listOf("/hidden", "/upvoted")) read(false)
                        // The website left the page this screen shows. Load it again behind the rows on screen.
                        else if (elsewhere && !path.startsWith("@")) refresh()
                        if (bare || !posting.waiting) regain(foreground, if (bare) 0 else 2500)
                    }
                }
            }
            if (signal is SessionSignal.Account && signal.context == "primary") {
                if (!signal.verified || account.isNotEmpty() && epoch.isNotEmpty() && signal.epoch != epoch) revoke()
                epoch = signal.epoch
            }
        }
        if (wordsLost) { wordsLost = false; dropSearches() }
        if (!inWebsite) observeAccount(scope)
        if (reloadAfterRestore && formShown) {
            // The site was in front before this screen was made again. Its page is asked before another takes its place.
            read(false)
            scope.launch { reopen() }
        } else read(reloadAfterRestore)
        reloadAfterRestore = false
        scope.launch {
            snapshotFlow { rows != null }.first { it }
            startingUp = false
            try {
                library.load()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Saved and the editor offer explicit retries. Keep the feed readable.
            }
        }
    }

    private var accountWatch: Job? = null
    private var pendingAccountRecovery = false
    private var verifyingAccount = false
    private var inWebsite by mutableStateOf(false)
    /**
     * The main website's layer draws search from the moment a page there starts to open, so that its
     * progress, its failure and its cancel control are in view. The next search takes it back.
     */
    var lent by mutableStateOf(false)
        private set

    private suspend fun lend(on: Boolean) {
        if (lent != on) {
            lent = on
            Snapshot.sendApplyNotifications()
            // Both layers draw their new content in this frame, so search never blinks.
            withContext(AndroidUiDispatcher.Main) { withFrameNanos { raise(searching && !lent) } }
        }
        surface(searching && !lent)
    }
    /** Counts each opening of the site and each page brought there, so what was learned about one is never used for another. */
    private var visit = 0
    /** Brings the site to another page. Whoever calls this has made sure that no words there are lost. */
    internal suspend fun bring(target: String): Boolean {
        currentCoroutineContext().ensureActive()
        visit++
        val loaded = session.loadPath("primary", target)
        currentCoroutineContext().ensureActive()
        return loaded
    }

    /**
     * Whether the page the site has open holds nothing the person typed. Two answers have to come from one document,
     * with nothing opened in between, and what follows from them has to be done before anything else can run. Null when
     * that can't be said, and then the person decides.
     */
    private suspend fun formLeft(): Boolean? {
        val here = visit
        val first = people.openPage() ?: return null
        val again = if (first.clean) people.openPage() else first
        return first.clean.takeIf { again == first && here == visit && !inWebsite }
    }

    /** The site left the page that this screen shows. */
    private var strayed = false
    /** The page opened there is one that never says who is signed in. */
    private var nameless = false
    /** Only the page asked for last may open, whichever browser it is in. */
    private var leaving: Job? = null
    /** Outside pages do not send an account website signal. Keep their owning request and layer together. */
    private class Publisher(val request: Job, val context: String, val identity: ArticleReader) {
        var shortcut: Said? = null
    }
    private var publisher: Publisher? = null
        set(value) {
            field?.shortcut?.let(messages::dismiss)
            field = value
        }

    private fun endRequest() {
        publisher = null
        leaving?.cancel()
        leaving = null
    }
    private var asked: String? = null

    /** A page still opening in the other browser, or retried there, must not come up over this one. */
    private suspend fun ask(context: String) {
        asked?.takeIf { it != context }?.let { session.showWebsite(it, false) }
        asked = context
    }
    /** The context whose website covers the applet's screens. */
    private var website by mutableStateOf<String?>(null)
    internal val canOfferShare get() = active != null && website == null && !inWebsite && !siteBreak
    /** The site's own page was in front, so a form on it may hold words that the applet does not have. */
    private var formShown by mutableStateOf(false)
    internal val holdsForm get() = formShown
    private var leavingForm: Job? = null
    /** How Back goes on once the form may be left. It can also close the applet. */
    internal var backAgain: () -> Unit = { back() }

    /** Loads this screen's page after the applet was closed behind the site's own page. */
    private suspend fun reopen() {
        val source = path
        // The site may still be starting, and until then its page says nothing.
        val clean = withTimeoutOrNull(8000) {
            var answer = formLeft()
            while (answer == null) { delay(400); answer = formLeft() }
            answer
        }
        if (path != source || inWebsite) return
        leaveForm {
            read(true)
            if (!posting.waiting) active?.let { regain(it, 2500) }
            if (clean == true) say("Hacker News was opened again. Words you had not sent there may be gone.")
        }
    }

    /**
     * Does [act], which opens another page of the site. A form the person worked on there would be lost, so the page
     * has to say that every form is as it came. Without that answer the person decides.
     */
    internal fun leaveForm(act: () -> Unit) {
        val scope = active
        if (!formShown || scope == null) return act()
        if (inWebsite) return
        val source = path
        val by = pressed()
        leavingForm?.cancel()
        leavingForm = scope.launch {
            val here = visit
            var clean = formLeft()
            // Another page was on its way there. That one is asked instead.
            if (clean == null && here != visit) clean = formLeft()
            if (path != source || inWebsite) return@launch
            fun leave() { formShown = false; act() }
            if (clean == true || !formShown) return@launch leave()
            val asked = visit
            questions.open(Question("Leave the form on Hacker News?",
                if (clean == false) "You changed something there and did not send it. Leaving throws it away."
                else "The page does not say whether something is still written there. Leaving would throw it away.",
                "Go back to it", "Cancel", other = "Discard it", loses = true,
                // The answer is about the page it was asked for.
                otherwise = { if (path == source && !inWebsite) { if (asked == visit) leave() else leaveForm(act) } }) { if (path == source) site() }, by)
        }
    }
    var form by mutableStateOf<JSONObject?>(null)
        private set

    private fun observeAccount(scope: CoroutineScope) {
        accountWatch?.cancel()
        accountUnavailable = false
        accountWatch = scope.launch {
            val query = Query("primary", "session", emptyMap(), "memory", emptyList(), "memory")
            try {
                session.observeObjects(query, Bounds(0, 1)).use { subscription ->
                    subscription.states.collect { state ->
                        signedOut = false
                        // A failed watch will never produce another account. Close it
                        // so the next explicit refresh can acquire a new subscription.
                        if (state is FeedState.Failed) throw state.failure
                        if (state is FeedState.Rows) {
                            val value = state.items.singleOrNull()?.value?.optJSONObject("value")
                            val page = value?.text("page").orEmpty()
                            signedOut = value?.optBoolean("guest") == true
                            if (signedOut) pendingAccountRecovery = false
                            val name = value?.text("name").orEmpty()
                            if (account.isNotEmpty() && account != name) revoke()
                            if (!validUser(name)) {
                                revoke()
                                if (signedOut) {
                                    activityChecks?.forget()
                                    if (known.isNotEmpty() && !signingOut) lapsed = true
                                    known = ""
                                    meet("guest")
                                    prove(page, "")
                                    signingOut = false
                                }
                                return@collect
                            }
                            // Switching users revokes the previous proof during verification.
                            // Discard that answer and challenge again only for the same publication.
                            repeat(2) {
                                val stamp = generation
                                verifyingAccount = true
                                val verified = try {
                                    session.verifyAccount("primary")
                                } finally {
                                    verifyingAccount = false
                                }
                                currentCoroutineContext().ensureActive()
                                if (subscription.states.value !== state) return@collect
                                if (stamp == generation) {
                                    pendingAccountRecovery = !verified
                                    if (!verified) revoke()
                                    else if (account != name) {
                                        // A public preview stays readable until the live page replaces it.
                                        recent.clear()
                                        known = name
                                        account = name
                                        meet("user:$name")
                                        prove(page, name)
                                        lapsed = false
                                        signingOut = false
                                        if (android.os.SystemClock.elapsedRealtime() <= signingIn) say("Signed in as $name")
                                        signingIn = 0
                                        siteLists?.onLaunch(name)
                                        activityChecks?.schedule(name)
                                        actions.recover()
                                    } else prove(page, name)
                                    return@collect
                                }
                            }
                            revoke()
                        } else revoke()
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (error: Exception) {
                currentCoroutineContext().ensureActive()
                recordFailure(error)
                revoke()
                accountUnavailable = true
            }
        }
    }

    fun retryAccount() {
        val scope = active ?: return
        if (inWebsite || !accountUnavailable) return
        val own = loadsNothing && !posting.waiting
        // The page may have to be replaced to find out, and then a form on it goes first.
        if (own && formShown) return leaveForm { retryAccount() }
        observeAccount(scope)
        if (own) regain(scope, 2500)
    }

    /** A screen of the applet's own, which never brings the site to another page by itself. */
    private val loadsNothing get() = path.startsWith("@") && !path.startsWith("@reply:")
    private var regaining: Job? = null

    /**
     * The guidelines and a few other pages name nobody. When the site is left on one of them, a screen that opens no
     * page would wait forever for the account. So if nobody is proven after [wait], and nothing is written on that page,
     * a page that names the reader takes its place. Otherwise the screen says that it doesn't know, with a way to retry.
     */
    private fun regain(scope: CoroutineScope, wait: Long) {
        regaining?.cancel()
        regaining = scope.launch {
            suspend fun proven(limit: Long) =
                withTimeoutOrNull(limit) { snapshotFlow { account.isNotEmpty() || signedOut }.first { it } } == true
            if (wait > 0 && proven(wait)) return@launch
            actions.idle()
            val here = visit
            val clean = !formShown || formLeft() == true
            // Any other screen loads a page of its own, and so does whoever opens the site meanwhile.
            if (here != visit || !loadsNothing || inWebsite || account.isNotEmpty() || signedOut) return@launch
            if (clean) {
                formShown = false
                // A late word from the page that goes away must not count for the next one.
                revoke()
                signedOut = false
                val loaded = try { bring("/") }
                    catch (cancelled: CancellationException) { throw cancelled }
                    catch (error: Exception) { recordFailure(error); false }
                if (loaded && !proven(2500) && loadsNothing && !inWebsite && !verifyingAccount) observeAccount(scope)
                if (loaded && proven(8000) || !loadsNothing || inWebsite) return@launch
            }
            accountUnavailable = true
        }
    }

    fun close() {
        guard?.close()
        guard = null
        detach()
    }

    fun detach() {
        rememberPublicFeed()
        returning = keep()
        accountWatch?.cancel()
        accountWatch = null
        asked = null
        active = null
        pending = null
        past = emptyList()
        revoke()
        signedOut = false
        rows = null
        more = ""
    }

    /** True while [back] would turn to the page before this one, so a gesture may show it. The order is the same. */
    val canPeel get() = when {
        // The picture beneath was taken for an account that has to be verified again first.
        searcher == null || siteBreak -> false
        website != null || formShown && !searching || welcoming || actions.decision != null || storyMenu != null || shelf.ticked != null || options || unsaved != null -> false
        threadFilter.open && route == "/item" && !threadFilter.jobs -> false
        reading -> true
        searching && typing -> false
        else -> searching && pages.isNotEmpty() || pushed && !formShown
    }

    fun back(): Boolean {
        val showing = website
        val scope = active
        if (showing != null && scope != null) scope.launch {
            // Same as Return to applet. The applet's own history stays behind the website.
            try { session.showWebsite(showing, false) }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) { recordFailure(error) }
        }
        else if (welcoming || siteBreak && !formShown) return false
        else if (actions.decision != null) actions.decision = null
        else if (storyMenu != null) storyMenu = null
        else if (shelf.ticked != null) shelf.ticked = null
        else if (options) options = false
        else if (unsaved != null) asking = unsaved
        else if (threadFilter.open && route == "/item" && !threadFilter.jobs) threadFilter.closeSearch()
        else if (reading) closeArticle()
        else if (searching && typing) typing = false
        else if (searching && pages.isNotEmpty()) {
            val previous = pages.removeAt(pages.lastIndex)
            move(PageMove.BACK)
            returning = previous.kept
            searchPosition = previous.position
            search = search.copy(page = previous.page)
            read(true)
        } else if (searching && !pushed && !search.idle) searchFor(searchDefault)
        else if (formShown && scope != null) leaveForm { backAgain() }
        else if (pushed) {
            val previous = history.removeAt(history.lastIndex)
            go(previous.path, false, PageMove.BACK) {
                returning = previous.kept
                previous.search?.let {
                    search = it
                    words = it.query
                    asker = desk.owner
                }
            }
            resumeArticle(previous.readerOffset)
        } else if (path != home) tab(home)
        else return false
        return true
    }

    fun open(next: String, push: Boolean = true) =
        go(next, push, if (push) PageMove.FORWARD else if (next != path) PageMove.SWAP else null)

    /** Shows another main list. The lists sit side by side, so nothing slides over the page. */
    fun choose(next: String) = go(next, false, null)
    /** The same page with another choice, such as the next day. Back still leaves the page. */
    fun replace(next: String) = go(next, false, PageMove.SWAP)

    private fun go(next: String, push: Boolean, change: PageMove?, prepare: () -> Unit = {}) {
        if (formShown) return leaveForm { go(next, push, change, prepare) }
        if (change != null) move(change)
        endRequest()
        if (next != path) {
            landing = null
            document = null
            past = emptyList()
            rememberPublicFeed()
        }
        returning = null
        if (push) {
            if (history.size == 48) history.removeAt(0)
            val kept = keep()
            if (searching && kept != null) lists[path] = kept
            history.add(Destination(path, readerOffset, kept, search.takeIf { searching }))
            // Older pages load again. Only the nearest ones are worth the memory.
            history.getOrNull(history.size - 9)?.kept = null
        }
        else if (next != path && history.isEmpty() && (chosen?.path == path || searching)) keep()?.let { lists[path] = it }
        prepare()
        if (!push && history.isEmpty() && returning == null) returning = lists[next]
        resumeArticle(-1)
        if (next != path) {
            shelf.ticked = null
            if (path == "@post") posting.leave()
            if (path.startsWith("@reply:")) answers.leave()
            form = null
            collapsed.clear()
            opened.clear()
            pointed = ""
            firstTextPost = false
            threadFilter = DiscussionFilter()
            parts = 1
            seekingHiring = false
        }
        profile?.let { profiles[it.text("name")] = it }
        if (profiles.size > 48) profiles.remove(profiles.keys.first())
        profile = if (next.startsWith("/user?")) profiles[next.substringAfter("id=")] else null
        if (!push && history.isEmpty() && feeds.any { it.path == next }) home = next
        val leftInfo = route in barePages || next == "@search" && route == "/submit"
        path = next
        options = false
        commentMenu = null
        read(true, leftInfo = leftInfo)
    }

    fun fullComment(id: String) {
        if (!id.matches(Regex("[1-9][0-9]{0,19}"))) return
        document = ReadingTarget("comment", id, "Comment")
    }

    internal fun originalComment(id: String) {
        if (!id.matches(Regex("[1-9][0-9]{0,19}"))) return
        revealOnSite("showComment", JSONObject().put("id", id), "/item?id=$id")
    }

    /** Shows the form under the comment or story that is answered here, and under no other. */
    fun showCommentForm(detail: String) {
        val parent = path.substringAfter("@reply:", "")
        if (parent.matches(Regex("[1-9][0-9]{0,19}")))
            revealOnSite("showCommentForm", JSONObject().put("parent", parent), "/item?id=$parent", detail)
    }

    fun showRest(after: String) {
        revealOnSite("showRest", JSONObject().put("after", after.ifEmpty { null }), null)
    }

    private fun revealOnSite(command: String, args: JSONObject, fallback: String?, detail: String = "") {
        val stamp = generation
        val source = path
        // The page is not moved about under an action. Whether the site opens at all is decided there.
        if (account.isEmpty() || searching || actions.busy || actions.blocked) {
            site(fallback, detail)
            return
        }
        endRequest()
        val request = Job().also { leaving = it }
        actions.scroll(command, args, current = {
            request.isActive && stamp == generation && path == source
        }) { scrolled -> site(if (scrolled) null else fallback, detail) }
    }

    /** Opens another website over the applet. It shares nothing with the Hacker News session. */
    fun visit(url: String, title: String = "", detail: String = "", story: JSONObject? = null) {
        if (preferences?.external == true) return browse(url)
        val source = path
        val verified = searcher
        val identity = ArticleReader(verified ?: desk.owner)
        val sourceStory = if (verified == null) story?.let(::publicRow) else story
        val id = story?.text("id").orEmpty()
        val scope = active ?: return
        signingIn = 0
        endRequest()
        notice = ""
        val context = if (searching) "search" else "primary"
        val request = scope.launch(start = CoroutineStart.LAZY) {
            val visit = coroutineContext.job
            // A public story opened during verification can still lead to its public discussion.
            // Panel controls always require a non-null, matching proof below.
            fun canRead() = searcher == identity.owner ||
                searcher == null && verified == null && identity.owner == desk.owner
            fun current() = leaving === visit && source == path && canRead()
            fun failed() {
                if (!current()) return
                notice = if (story == null) "Couldn’t open this link." else "The page didn’t open. You can still read the discussion."
                offerDiscussion = id
            }
            val progress = launch {
                delay(300)
                if (id.isNotEmpty() && current()) opening = visit to id
            }
            // The browser itself explains a page that cannot be reached.
            try {
                if (searching) lend(false)
                ask(context)
                ensureActive()
                if (!current()) return@launch
                val header = if (preferences?.showSource == false) null else sheet(title, detail)
                val panel = if (header == null || sourceStory == null) null else articlePanel?.invoke(sourceStory, identity) { action ->
                    val owner = identity.owner
                    if (owner != null && owner == searcher && current() && !inWebsite) {
                        returnFromLink(context, source, owner, action)
                    }
                }
                // False includes Back and Stop. The runtime explains failed loads and owns their Retry.
                val opened = when {
                    story != null && preferences?.articleReader == true && pdfContext(url) == null ->
                        session.openLink(context, url, header, panel, articleTextSize())
                    panel != null -> session.openLink(context, url, header, panel)
                    else -> session.openLink(context, url, header)
                }
                if (!opened && current() && sourceStory != null && id.isNotEmpty() && !sourceStory.jobRow &&
                    threadStory?.text("id") != id && said == null) {
                    offerComments(source, id, sourceStory.text("comments").ifBlank { "Hacker News" }, ::canRead)
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) {
                recordFailure(error)
                failed()
            } finally {
                progress.cancel()
                if (opening?.first === visit) opening = null
            }
        }
        leaving = request
        publisher = Publisher(request, context, identity)
        request.start()
    }

    /** Retry can be opening this page again after openLink returned false. */
    private fun offerComments(source: String, id: String, label: String, canRead: () -> Boolean) {
        val page = publisher ?: return
        fun current() = page === publisher && leaving === page.request && source == path && canRead()
        fun read() {
            val foreground = active ?: return
            foreground.launch {
                if (active !== foreground || !current() || !canOfferShare) return@launch
                if (!closePublisher()) {
                    if (current() && canOfferShare && said == null) say("Close the article and tap the comments again.")
                    return@launch
                }
                if (active !== foreground || source != path || !canOfferShare) return@launch
                if (!canRead()) explainAccountCheck()
                else if (threadStory?.text("id") != id) item(id)
            }
        }
        val shortcut = Said(label, "Read the discussion", ::read)
        page.shortcut = shortcut
        said = shortcut
    }

    /** Incoming links, shares and discussion shortcuts wait for any publisher retry to leave. */
    internal suspend fun closePublisher(): Boolean {
        val page = publisher ?: return true
        val source = path
        fun current() = page === publisher && leaving === page.request && path == source && canOfferShare
        if (!current()) return false
        try {
            page.request.cancelAndJoin()
            if (!current() || !session.showWebsite(page.context, false)) return false
            currentCoroutineContext().ensureActive()
            if (!current()) return false
            publisher = null
            leaving = null
            return true
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (error: Exception) { recordFailure(error); return false }
    }

    private fun explainAccountCheck() {
        if (said == null) say(if (searcher == null) "Check your account and try again."
            else "Your account changed. Open the story again.")
    }

    /** Close the same publisher page before navigating the applet. A second tap cannot run another action. */
    private fun returnFromLink(context: String, source: String, owner: String, action: () -> Unit) {
        val scope = active ?: return
        val panel = leaving ?: return
        val returning = scope.launch(start = CoroutineStart.LAZY) {
            try {
                if (!session.showWebsite(context, false)) return@launch
                ensureActive()
                if (leaving !== coroutineContext.job || path != source || inWebsite) return@launch
                leaving = null
                publisher = null
                if (owner == searcher) action() else explainAccountCheck()
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) { recordFailure(error) }
            finally {
                // A failed close leaves the same panel on the screen. Its next tap must still work.
                if (leaving === coroutineContext.job && path == source && publisher?.request === panel) leaving = panel
            }
        }
        leaving = returning
        returning.start()
    }

    /** The site goes to the page in `goto` once the person has signed in, and then the applet comes back. */
    private fun signIn(target: String): WebsiteSheet? {
        if (!target.startsWith("/login?goto=")) return null
        return WebsiteSheet("Sign in", "Hacker News", look?.card?.toArgb(), look?.accent?.toArgb(),
            "/" + android.net.Uri.decode(target.substringAfter('=')))
    }

    private fun sheet(title: String, detail: String): WebsiteSheet {
        val story = detail.isEmpty() && title.isEmpty()
        val head = this.detail?.optJSONObject("head")?.optJSONObject("story").takeIf { story && route == "/item" }
        return WebsiteSheet(title.ifEmpty { head?.text("title") ?: screenTitle() },
            if (head != null) facts(head) else detail.ifEmpty { "Hacker News" },
            look?.card?.let { it.toArgb() }, look?.accent?.let { it.toArgb() })
    }

    fun signIn() {
        site("/login?goto=" + android.net.Uri.encode(path.takeIf { !it.startsWith("@") }?.drop(1)?.ifEmpty { "news" } ?: "news"))
    }

    /** Opens the person's own page there. The site's logout link stands at the top of it. */
    fun signOut() {
        if (account.isEmpty()) return
        if (formShown) return leaveForm { signOut() }
        if (site("/user?id=$account", actions.guide(Effect.SIGN_OUT))) signingOut = true
    }

    /**
     * Opens the site itself, on the page [target] or the one behind this screen. [detail] says in its header what to
     * do there. [ended] is called when it did not come up, and tells whether the page was loaded all the same.
     *
     * Every way to the site's own page comes through here, so this is where it waits for an action that may still need
     * that page. Only [review], the look at that very action, goes ahead. Returns false when nothing was opened yet.
     */
    fun site(target: String? = null, detail: String = "", review: Boolean = false, ended: ((loaded: Boolean) -> Unit)? = null): Boolean {
        if (!review && (target != null || !searching) && actions.held) {
            actions.hold()
            ended?.invoke(false)
            return false
        }
        if (target != null && formShown) {
            leaveForm { site(target, detail, review, ended) }
            return false
        }
        val source = path
        visit++
        nameless = false
        signingIn = 0
        signingOut = false
        endRequest()
        // Started at once, so that even one that is replaced right away says how it ended.
        leaving = active?.launch(start = CoroutineStart.UNDISPATCHED) {
            var loaded = false
            var shown = false
            fun unavailable() {
                if (path != source) return
                notice = "Website unavailable"
                offerReload = loaded
            }
            try {
                val context = if (searching && target == null) "search" else "primary"
                ask(context)
                if (context == "search" && !session.loadPath(context, search.path)) {
                    unavailable()
                    return@launch
                }
                if (target != null && !bring(target)) {
                    unavailable()
                    return@launch
                }
                loaded = target != null
                if (searching) lend(context == "primary")
                // False means the person cancelled it, or the browser already explains the failure.
                // A retry there can still bring the page up later, so the screen counts as left already.
                strayed = strayed || target != null
                nameless = target?.substringBefore('?').let { it in barePages || it in staticPages }
                if (target?.startsWith("/login") == true) signingIn = Long.MAX_VALUE
                if (context == "primary") formShown = true
                shown = session.showWebsite(context, target?.let(::signIn)
                    ?: (target ?: route).let(::siteText).let { sheet(it?.first.orEmpty(), detail.ifEmpty { it?.second.orEmpty() }) })
                if (!shown) signingIn = 0
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) { signingIn = 0; recordFailure(error); unavailable() }
            finally { if (!shown && !inWebsite) ended?.invoke(loaded) }
        }
        return true
    }

    /** Reads a feed, and reads it again under a new proof when rows had come without one. */
    private suspend fun observe(name: String, key: String, limit: Int, update: (Read) -> Unit) =
        observe(name, key, limit, { it }, update)

    /** The same for a feed that holds one value. */
    private suspend fun observe(name: String, key: String, update: (JSONObject?) -> Unit) =
        observeRead(name, key) { update(it?.shown?.first()) }
    /** One value with where it was read, for a story whose votes the next proof can bring back. */
    private suspend fun observeRead(name: String, key: String, update: (Read?) -> Unit) =
        observe(name, key, 1, { it.optJSONObject("value") }) { update(it.takeIf { read -> read.shown.isNotEmpty() }) }

    private suspend fun observe(name: String, key: String, limit: Int, open: (JSONObject) -> JSONObject?, update: (Read) -> Unit) {
        snapshotFlow { proofs }.collectLatest { follow(name, key, limit, open, update) }
    }

    /** Every live row passes here, and [Read] compares it with the proof before anything else sees it. */
    private suspend fun follow(name: String, key: String, limit: Int, open: (JSONObject) -> JSONObject?, update: (Read) -> Unit) {
        session.liveRows("primary", name, key, limit).use { sub ->
            sub.states.collect { state ->
                currentCoroutineContext().ensureActive()
                when (state) {
                    is FeedState.Rows -> {
                        val current = when {
                            name in listOf("item_head", "item_thread", "site_notice") && path.startsWith("@reply:") ->
                                key == "/item?id=" + path.substringAfter(':')
                            else -> key.substringBefore('#') == if (route == "/item") path else tail
                        }
                        if (current) {
                            if (state.cached && (rows != null || account.isNotEmpty())) return@collect
                            val items = state.items.mapNotNull { open(it.value) }
                            if (!state.cached && outdated(key, items.firstNotNullOfOrNull { row ->
                                row.text("reading").ifEmpty { pageOf(row.text("seenBy")) }.ifEmpty { null } }.orEmpty())) return@collect
                            update(Read(items))
                            if (state.cached) {
                                previewAge = state.ageMs
                                cachedRows = true
                            }
                        }
                    }
                    is FeedState.Failed -> {
                        if (name == "front_stories" && previewAge != null && cachedRows) {
                            rows = null
                            restorePublicFeed()
                        }
                        if (name in listOf("item_head", "item_thread") && path.startsWith("@reply:")) detail = null
                        else {
                            unreadable = true
                            failure = "Couldn’t read this page"
                        }
                    }
                    else -> Unit
                }
            }
        }
    }

    var refreshing by mutableStateOf(false)
        private set

    fun refresh() {
        retryAccount()
        if (refreshing) return
        if (formShown && !searching) return leaveForm { refresh() }
        options = false
        read(true, retain = route !in listOf("/hidden", "/upvoted") && rows != null)
    }

    private fun read(load: Boolean, retain: Boolean = false, leftInfo: Boolean = false) {
        watch?.cancel()
        pending = null
        cancelMoreResults()
        siteNotice = null
        openingStory = null
        unreadable = false
        extending = false
        late = false
        repeated = false
        more = ""
        unsaid = retain
        barren = 0
        passed = emptySet()
        arrivals = null
        before = if (retain) rows.orEmpty().mapTo(HashSet()) { it.text("id") } else emptySet()
        older = emptyList()
        tail = path
        notice = ""
        refreshRead = retain
        refreshing = retain
        if (!retain) {
            // Keep the Reader offset, but reload account-dependent vote controls.
            detail = null
            rows = null
            if (!restoreKept()) restorePublicFeed()
        }
        failure = ""
        load(load, leftInfo)
    }

    private fun load(load: Boolean, leftInfo: Boolean = false) {
        linked = false
        if (load) {
            mended = false
            strayed = false
            accepted = Accepted("")
        }
        val key = if (path.startsWith("@") || route == "/item") path else tail
        val route = key.substringBefore('?')
        if (searching) {
            val kept = displayed?.search
            if (kept == null && !refreshing) {
                results = null
                extra = ExtraHits()
            }
            val fresh = kept != null && !refreshing && searchProven && previewAge?.let { it <= FRESH_SEARCH } == true
            if (fresh) previewAge = null
            pending = if (search.idle || fresh || active == null) null else Attempt(search)
        }
        watch = active?.launch {
            try {
                if (inWebsite) surface(searching && !lent) else lend(false)
                if (!key.startsWith("@") || key.startsWith("@reply:")) {
                    val target = if (key.startsWith("@reply:")) "/item?id=" + key.substringAfter(':') else key
                    launch {
                        observe("site_notice", target) { notice ->
                            if (notice == null) return@observe
                            if (notice.text("kind") !in setOf("break", "rate", "flagged")) return@observe
                            siteNotice = notice
                            if (notice.text("kind") == "rate") slowed++
                            refreshing = false
                            storyMenu = null
                            options = false
                            closeArticle()
                            clearPreviews()
                            rows = null
                            detail = null
                            activityChecks?.revoke()
                            siteLists?.stop()
                        }
                    }
                }
                if (key.startsWith("@reply:") || key == "/submit") {
                    val target = if (key == "/submit") key else "/item?id=" + key.substringAfter(':')
                    if (load) {
                        revoke()
                        if (!bring(target)) failure = "Couldn’t reach the form"
                    }
                    if (key.startsWith("@reply:") && failure.isEmpty()) {
                        // After a reply is posted the site can show another page. The thread is opened again then,
                        // unless a form with the person's changes is still there.
                        if (!load) launch {
                            delay(5000)
                            if (detail != null || inWebsite || path != key || actions.busy) return@launch
                            val clean = formLeft()
                            if (detail != null || inWebsite || path != key) return@launch
                            if (clean == true) active?.launch { if (path == key && !inWebsite) { formShown = false; read(true) } }
                            else failure = "Hacker News shows another page now"
                        }
                        observeRead("item_head", target) { detailRead = it }
                    } else if (key == "/submit" && failure.isEmpty()) {
                        observe("submit_form", key) { form = it }
                    }
                    return@launch
                }
                if (key.startsWith("@")) {
                    // A search is not sent before the site said who is here, so it waits for that answer too.
                    val owned = key == "@post" || personal || searching
                    // Only replace documents known to lack a top bar. On resume the
                    // mounted page can contain an unsaved form or a rejection.
                    if (load && leftInfo && owned) {
                        if (inWebsite || path != key) return@launch
                        // FAQ, guidelines and formatting help have no account bar.
                        // Do not let a late signal from the previous page skip the live read.
                        revoke()
                        signedOut = false
                        pendingAccountRecovery = true
                        if (!bring("/")) {
                            failure = "Couldn’t check the current account"
                            return@launch
                        }
                    }
                    if (load && (pendingAccountRecovery || accountUnavailable) && owned && account.isEmpty() && !signedOut) {
                        // Restart the fallback on re-entry if navigating away cancelled it.
                        // A quiet page may never send a second update after a failed proof.
                        // Replace only the account subscription, never reload a form or retry a write.
                        delay(2500)
                        if (path == key && !inWebsite && !verifyingAccount && account.isEmpty() && !signedOut) {
                            pendingAccountRecovery = false
                            active?.let { observeAccount(it) }
                        }
                    }
                    if (!searching) return@launch
                }
                if (searching) {
                    followSearch()
                    return@launch
                }
                val restricted = route in listOf("/hidden", "/upvoted")
                if (restricted && load) revoke()
                // A vote sent a moment ago finishes on its own page first.
                if (load && actions.busy) withTimeoutOrNull(4500) { snapshotFlow { actions.busy }.first { !it } }
                if (load && !bring(key)) {
                    if (extending) late = true else failure = "This page can’t be opened"
                    return@launch
                }
                launch { mend() }
                coroutineScope {
                    launch {
                        delay(15000)
                        if (extending) late = true
                        else if (rows == null || refreshing || previewAge != null) failure = "Hacker News is taking longer than usual"
                    }
                    when (route) {
                        "/item" -> {
                            discussion(key)
                            return@coroutineScope
                        }
                        "/user" -> {
                            observe("user_profile", key) { user ->
                                profile = user?.takeIf { validUser(it.text("name")) && it.text("name") == key.substringAfter("id=") }
                                rows = emptyList()
                                failure = ""
                            }
                            return@coroutineScope
                        }
                        in barePages, "/lists", "/leaders", "/topcolors" -> {
                            observe("info_page", key) { info ->
                                val listed = info?.let(::infoRows)
                                detail = info.takeIf { listed == null }
                                rows = listed.orEmpty()
                            }
                            return@coroutineScope
                        }
                    }
                    if (restricted) {
                        val owner = android.net.Uri.parse(key).getQueryParameter("id")
                        if (owner == null || !validUser(owner)) {
                            failure = "Invalid account"
                            return@coroutineScope
                        }
                        snapshotFlow { account to generation }.collectLatest { (name, stamp) ->
                            rows = null
                            more = ""
                            if (name == owner) coroutineScope {
                                fun current() = account == owner && generation == stamp && key == path && !inWebsite
                                launch {
                                    observe("list_paging", key) { paging ->
                                        val link = paging?.optJSONObject("more")?.text("url")
                                        if (current()) follow(key, link)
                                    }
                                }
                                observe(if (listsComments) "list_comments" else "list_stories", key, 60) {
                                    if (current()) {
                                        unlink()
                                        place(listOf(it))
                                        failure = ""
                                    }
                                }
                            } else if (name.isNotBlank()) failure = "This list belongs to another account."
                        }
                        return@coroutineScope
                    }
                    launch {
                        observe("list_paging", key) { paging ->
                            val link = paging?.optJSONObject("more")?.text("url")
                            follow(key, link)
                        }
                    }
                    val feed = when {
                        listsComments -> "list_comments"
                        feeds.any { it.path == key } && older.isEmpty() -> "front_stories"
                        else -> "list_stories"
                    }
                    observe(feed, key, 60) { page ->
                        grow(page)
                        extending = false
                        late = false
                        failure = ""
                    }
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) {
                ensureActive()
                recordFailure(error)
                if (searching) pending = null
                if (extending && !searching) late = true else { failure = "Couldn’t open this feed"; extending = false }
            }
        }
    }

    fun user(name: String) {
        if (validUser(name)) open("/user?id=" + name)
    }

    /** A review can pause while the site still has unsaved edits. Recheck the owner after that question. */
    internal fun reviewContributions(owner: String, comments: Boolean = false) {
        if (account != owner || !validUser(owner)) return
        if (formShown) return leaveForm { reviewContributions(owner, comments) }
        val list = if (comments) "/threads" else "/submitted"
        open("$list?id=$owner")
    }

    /** The comment a link, a jump or a search points at. It is marked for a moment. */
    var pointed by mutableStateOf("")
    /** How many rows of the list stand above the first comment. */
    private val rowsStart get() = (if (detail == null || threadFilter.open || onBoard) 0 else 1) + (if (failure.isEmpty()) 0 else 1)

    fun pointAt(id: String): Boolean {
        val index = displayedRows(rows ?: return false).indexOfFirst { it.text("id") == id }
        if (index < 0) return false
        pointed = id
        val target = index + rowsStart
        if (kotlin.math.abs(target - scroll.firstVisibleItemIndex) < 40) glide(target) else scroll.requestScrollToItem(target)
        return true
    }

    fun nextRoot() {
        val comments = displayedRows(rows ?: return)
        val roots = comments.indices.filter { comments[it].optInt("depth") == 0 }
        if (roots.isEmpty()) return
        val current = scroll.firstVisibleItemIndex - rowsStart
        val next = if (scroll.canScrollForward) roots.firstOrNull { it > current } else null
        pointAt(comments[next ?: roots.first()].text("id"))
    }

    fun revealComment(id: String): Boolean {
        if (route != "/item" || id.isBlank()) return false
        val comments = rows ?: return false
        val target = comments.indexOfFirst { it.text("id") == id }
        if (target == -1) return false
        closeArticle()
        threadFilter.clear()
        var depth = comments[target].optInt("depth")
        fold(id, false)
        for (index in target - 1 downTo 0) {
            if (depth == 0) break
            val row = comments[index]
            if (row.optInt("depth") < depth) {
                depth = row.optInt("depth")
                fold(row.text("id"), false)
            }
        }
        return pointAt(id)
    }

    internal var landing by mutableStateOf<Pair<String, String>?>(null)
        private set
    /** The page is about to stop at one comment, which can only be found among all of them. */
    internal val lands get() = landing != null
    /** Opens the thread a comment belongs to and stops at that comment. */
    fun wholeThread(story: String, comment: String, page: String? = null) {
        if (formShown) return leaveForm { wholeThread(story, comment, page) }
        if (!story.matches(Regex("[1-9][0-9]{0,19}"))) return
        val further = page?.takeIf { it != "1" && it.matches(Regex("[1-9][0-9]{0,4}")) }
        val target = "/item?id=$story" + if (further == null) "" else "&p=$further"
        if (path != target) {
            if (further == null) item(story) else open(target)
        }
        seekComment(comment)
    }

    /** Keep the fragment out of the network request and find its comment in the loaded thread. */
    internal fun seekComment(comment: String) {
        if (route != "/item" || !comment.matches(Regex("[1-9][0-9]{0,19}")) || path == "/item?id=$comment") return
        landing = path to comment
        landBy = android.os.SystemClock.elapsedRealtime() + 20_000
    }
    /** After this the person is reading something else, whatever still arrives. */
    private var landBy = 0L
    /**
     * Called as comments arrive, and new ones start it again. The comment may stand in a later part of the thread. It is
     * over once the list shows it, once a finger moves the list, or when the time is up, also while a part is on its way.
     */
    suspend fun land() {
        val target = landing ?: return
        val (page, comment) = target
        val left = landBy - android.os.SystemClock.elapsedRealtime()
        val list = scroll
        if (path != page || left <= 0 || list.isScrollInProgress) { landing = null; return }
        var missing = false
        val over = withTimeoutOrNull(left) {
            coroutineScope {
                val moved = async(start = CoroutineStart.UNDISPATCHED) { list.interactionSource.interactions.first { it is DragInteraction.Start } }
                val search = launch {
                    if (rows == null) awaitCancellation()
                    if (revealComment(comment)) {
                        val seen = snapshotFlow { list.layoutInfo.visibleItemsInfo.any { it.key == comment } }
                        if (withTimeoutOrNull(2000) { seen.first { it } } == null) {
                            val index = displayedRows(rows.orEmpty()).indexOfFirst { it.text("id") == comment }
                            if (index >= 0) list.requestScrollToItem(index + rowsStart)
                            withTimeoutOrNull(2000) { seen.first { it } }
                        }
                        return@launch
                    }
                    val all = detail?.optInt("parts")?.coerceIn(1, 12) ?: 1
                    if (parts < all) loadNextPart() else if (partsLoaded >= minOf(parts, all)) {
                        missing = true
                        return@launch
                    }
                    awaitCancellation()
                }
                select { moved.onAwait { }; search.onJoin { } }
                moved.cancel()
                search.cancel()
            }
        }
        if (landing !== target) return
        landing = null
        if (path == page && !list.isScrollInProgress && (over == null || missing) &&
            rows?.none { it.text("id") == comment } == true) {
            say("Couldn’t find that comment in the loaded thread.", "Open comment") { if (path == page) item(comment) }
        }
    }

    /** Leaves the finished post for the new stories, where it stands first. Words written since are [kept] as a draft. */
    internal fun submitted(id: String, kept: Boolean) {
        if (formShown && path == "@post" && !kept) return leaveForm { submitted(id, false) }
        if (kept) return say("Submitted. What you wrote since is still on this phone.", if (path == "@post") "" else "View") { open("@post") }
        if (path != "@post") return say("Submitted", "View") { item(id) }
        unsaved = null
        tab("/newest")
        pointed = id
        say("Submitted")
    }

    /** Leaves the finished comment for its thread and stops there. */
    internal fun answered(story: String, id: String, kept: Boolean) {
        if (formShown) return leaveForm { answered(story, id, kept) }
        unsaved = null
        val form = path
        val page = "/item?id=$story"
        // The page behind was read before the comment existed.
        if (history.lastOrNull()?.path == page) { history.last().kept = null; back() } else open(page, false)
        seekComment(id)
        if (kept) say("Posted. What you wrote since is still on this phone.", "View") { open(form) }
        else say("Posted", "Edit") { site("/edit?id=$id") }
        if (activityChecks?.firstReply(account) == true) offerReplies = true
    }

    fun item(id: String) {
        if (!id.matches(Regex("[1-9][0-9]{0,19}"))) return
        if (formShown) return leaveForm { item(id) }
        val story = rows?.firstOrNull { it.text("id") == id && it.text("title").isNotBlank() }
        val readFirst = preferences?.readerFirst == true && story != null && story.text("articleUrl").isBlank()
        open("/item?id=" + id)
        firstTextPost = readFirst
        if (detail == null && story != null) openingStory = JSONObject(story.toString()).put("earlier", true)
    }

    /**
     * One reading of the page delivers the story and up to twelve parts of its comments one by one. They name that
     * reading, and only what belongs together is shown together: while comments are on the page, a newer story waits
     * for as many comments of its own.
     */
    private suspend fun discussion(key: String) = coroutineScope {
        partsLoaded = 0
        val restoredParts = parts.coerceIn(1, 12)
        val loaded = mutableMapOf<Int, Read>()
        var requested = 0
        /** The newest story, until its comments are here. */
        var waiting: Read? = null
        /** Each new number asks for everything once more. */
        val round = MutableStateFlow(0)
        var timer: Job? = null
        var timed = ""

        fun open(value: Read?) {
            waiting = null
            openingStory = null
            if (value == null || detailRead?.repeats(value) != true) detailRead = value
            val head = detail?.optJSONObject("head")
            head?.optJSONObject("story")?.let { story ->
                val prefs = preferences ?: return@let
                if (threadFilter.since == null) threadFilter.since = prefs.lastVisit(story.text("id"))
                prefs.mark(story)
            }
            // A hiring thread is a list of posts first, unless a link points at one comment in it.
            if (!threadFilter.settled && head != null) {
                threadFilter.settled = true
                if (isHiring) threadFilter.jobs = landing?.first != path
            }
            if (firstTextPost && (head?.optJSONArray("text")?.length() ?: 0) > 0) openArticle()
            firstTextPost = false
        }
        /** What is still missing gets one more request and then a word about it, whatever arrived before. */
        fun expect(what: String) {
            if (what == timed) return
            timed = what
            timer?.cancel()
            timer = if (what.isEmpty()) null else launch {
                delay(7000)
                round.value++
                delay(8000)
                failure = "Comments are taking longer than usual"
            }
        }
        fun publishLoaded() {
            // Comments can arrive first. They belong under their own story, never under the kept copy of it.
            val next = waiting ?: detailRead?.takeIf { detail !== displayed?.detail } ?: return
            val head = next.shown.first()
            val total = head.optInt("parts", 1).coerceAtLeast(1)
            // A thread can get shorter, and a part of another reading does not belong to this one.
            val contiguous = (0 until minOf(requested, total)).takeWhile { index ->
                // An empty part can't say which reading it is from. The story says that there is nothing.
                if (head.optInt("total") == 0) true
                else loaded[index]?.let { part ->
                    if (part.ids.isEmpty()) false
                    else if (next.reading.isEmpty()) part.page == next.page else part.reading == next.reading
                } == true
            }
            val whole = contiguous.size == minOf(requested, total)
            expect(if (whole && waiting == null) "" else next.reading + "/" + minOf(requested, total))
            // What is on screen stays until as much of the new reading is here.
            if (contiguous.size < minOf(maxOf(restoredParts, partsLoaded), total)) return
            if (waiting != null) open(waiting)
            if (whole) expect("")
            partsLoaded = contiguous.size
            if (contiguous.size >= total) follow(key, head.optJSONObject("more")?.text("url")) else more = ""
            val shown = reads.orEmpty()
            if (head.optInt("total") == 0) loaded.clear()
            place(contiguous.map { index -> (loaded[index] ?: Read(emptyList())).let { part -> shown.getOrNull(index)?.takeIf(part::repeats) ?: part } })
            failure = ""
        }
        launch {
            round.collectLatest {
                observeRead("item_head", key) { value ->
                    // Without comments on the page there is nothing that could belong to another reading.
                    if (rows == null) { open(value); more = "" } else if (value != null) waiting = value
                    publishLoaded()
                }
            }
        }
        snapshotFlow { parts }.collect { count ->
            while (requested < count.coerceAtMost(12)) {
                val index = requested++
                launch {
                    round.collectLatest {
                        observe("item_thread", if (index == 0) key else "$key#$index", 200) { comments ->
                            if (comments.ids.isNotEmpty() || loaded[index] == null) loaded[index] = comments
                            publishLoaded()
                        }
                    }
                }
            }
            publishLoaded()
        }
    }


}
