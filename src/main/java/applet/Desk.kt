package applet

import androidx.compose.runtime.*
import kotlin.reflect.KProperty

/**
 * What a person is in the middle of: a search, a sheet with a note in it, a saved search being changed. It outlives a
 * turn of the phone and a stay in another app, and nothing here is ever written to the phone or handed to Android.
 */
internal class Desk {
    /** Whose searches these are: "user:name", "guest", or null until the site first said who is here. */
    var owner by mutableStateOf<String?>(null)
        private set

    /** The site said [next] is here. True when these were somebody else's, whose searches are gone now. */
    fun meet(next: String): Boolean {
        if (owner == next) return false
        val changed = owner != null
        owner = next
        if (changed) { searches = null; page = ""; edit = null }
        return changed
    }

    /** Where search stood when the screen was taken down, with every search that Back leads to. */
    class Searches(val now: Search, val asker: String?, val words: String, val typing: Boolean, val trail: List<Search?>)
    var searches: Searches? = null

    val pages = Opened("")
    private var sheet by pages
    /** The sheet of choices open over the results. */
    var page
        get() = sheet
        set(value) { sheet = value; filters = null }
    private var filters: Pair<String, ArchiveFilters>? = null
    /** The filters for [query], with what was typed into them so far. */
    fun filtersOf(query: String) = filters?.takeIf { it.first == query }?.second
        ?: ArchiveFilters(query).also { filters = query to it }
    val edits = Opened<SearchEdit?>(null)
    var edit by edits

    // Saved stories belong to the phone, not to an account, so these stay when somebody else signs in.
    val shelves = Opened<ShelfSheet?>(null)
    var shelf by shelves
    /** Why the last change of that sheet did not happen. It stays with the sheet when the screen is turned. */
    var problem by mutableStateOf("")
    var words by mutableStateOf("")
    var recent by mutableStateOf(emptyList<String>())
}

/** A saved search as the person is writing it. [was] is the one they opened, or null for a new one. */
internal class SearchEdit(val entry: SavedSearch, val was: SavedSearch?) {
    var name by mutableStateOf(entry.name)
    var query by mutableStateOf(entry.search.query)
    /** What the person chose here about new results. Null while they left it as it was. */
    var tell by mutableStateOf<Boolean?>(null)
}

/** Something made for whoever is here now. It is out of sight while nobody is verified, and back only for them. */
internal class Owned<T : Any>(private val who: () -> String?) {
    private val opened = Opened<T?>(null)
    private var value by opened
    val tap get() = opened.tap
    private var owner by mutableStateOf<String?>(null)
    operator fun getValue(at: Any?, property: KProperty<*>) = value?.takeIf { owner == null || owner == who() }
    operator fun setValue(at: Any?, property: KProperty<*>, next: T?) = open(next)
    fun open(next: T?, by: Tap? = pressed()) { opened.open(next, by); owner = who().takeIf { next != null } }
    /** Retire only this value, even if a temporary loss of proof has hidden it. */
    fun dismiss(expected: T) { if (value === expected) open(null) }
}

/** Who is verified. What floats over a page leaves without its closing movement when this changes. */
internal val LocalProof = compositionLocalOf<String?> { null }
