package applet

import androidx.compose.runtime.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/** What a sheet about saved stories is for. */
internal sealed interface ShelfSheet {
    /** Saving [story], or changing where it sits when [record] is there. What was picked survives the steps in between. */
    class Save(val story: JSONObject, record: JSONObject?, chosen: Set<String>) : ShelfSheet {
        /** What is saved already, as the person last saw it. */
        var record = record
        var chosen by mutableStateOf(chosen)
        var note by mutableStateOf(record?.savedNote().orEmpty())
        var words by mutableStateOf("")
    }
    class Saved(val record: JSONObject) : ShelfSheet
    class Category(val folder: JSONObject) : ShelfSheet
    /** A new category, or [folder] with another name or colour. [then] gets its ID. */
    class Naming(val folder: JSONObject?, name: String = "", val back: ShelfSheet? = null, val then: (String) -> Unit = {}) : ShelfSheet {
        var name by mutableStateOf(folder?.text("name") ?: name)
        var hue by mutableStateOf(if (folder == null) hues[1] else hueOf(folder.text("color")))
        /** The category as the person last saw it. A change goes to this one or to none. */
        var base = folder
        /** What it became elsewhere in the meantime, for the person to choose from. */
        var other by mutableStateOf<JSONObject?>(null)
    }
    class Moving(val folder: JSONObject) : ShelfSheet
    /** Which categories [records] sit in. */
    class Sorting(val records: List<JSONObject>) : ShelfSheet {
        var add by mutableStateOf(emptySet<String>())
        var detach by mutableStateOf(emptySet<String>())
        val ids = records.map { it.getString("itemId") }.toSet()
        fun inside(folder: String) = records.count { folder in it.folderIds() }
        /** True when every story is in, null when only some are. */
        fun state(folder: String): Boolean? = when {
            folder in add -> true
            folder in detach -> false
            else -> when (inside(folder)) { 0 -> false; records.size -> true; else -> null }
        }
        fun flip(folder: String) {
            val on = state(folder) != true
            val inside = inside(folder)
            add = if (on && inside < records.size) add + folder else add - folder
            detach = if (!on && inside > 0) detach + folder else detach - folder
        }
    }
    /** The note of [form], or without one the note of the saved story [record]. */
    class Noting(text: String, val form: Save? = null, val record: JSONObject? = null) : ShelfSheet {
        /** The story as the person last saw it. Its note is replaced only while it is that one. */
        var seen = record
        val had = text.isNotEmpty()
        var text by mutableStateOf(text)
    }
    class Copying(val folder: JSONObject?) : ShelfSheet
    class Listed(val title: String) : ShelfSheet
    data object Order : ShelfSheet
    data object Kind : ShelfSheet
    data object Usual : ShelfSheet
}

/** What a person does with saved stories, from any page. */
internal class Shelf(private val reader: Reader) {
    private val library get() = reader.library
    var sheet by reader.desk::shelf
    var busy by mutableStateOf(false)
        private set
    /** Why the last change did not happen, for the sheet that asked for it. */
    var problem by reader.desk::problem
    /** The stories ticked in a list, or null when nobody is choosing. */
    var ticked by mutableStateOf<Map<String, JSONObject>?>(null)

    /** How the list on screen is sorted and narrowed. Another list starts plain. */
    var asked by mutableStateOf(Ask())
    fun askOf(place: String) = if (asked.folder == place) asked else Ask(place)
    val here get() = askOf(reader.path.substringAfter('/', "all"))
    /** What was looked for in saved stories. It stays until the applet closes. */
    var words by reader.desk::words
    var recent by reader.desk::recent
    fun looked() {
        val clean = words.trim()
        if (clean.isNotEmpty()) recent = (listOf(clean) + recent.filterNot { it.equals(clean, true) }).take(8)
    }

    fun show(next: ShelfSheet?, by: Tap? = pressed()) { problem = ""; reader.desk.shelves.open(next, by) }

    /** Closes the sheet, or goes back to the one that opened it. */
    fun close() = show(when (val now = sheet) {
        is ShelfSheet.Naming -> now.back
        is ShelfSheet.Noting -> now.form
        else -> null
    })

    /** Only a result for this story or one of its comments may appear over an outside article. */
    private fun receipt(id: String?, text: String, offer: String = "", action: () -> Unit = {}) {
        reader.said = Reader.Said(text, offer, action, id)
    }

    /**
     * Runs one change at a time. A sheet stays open and says why when it fails. [change] gets the press that asked for
     * it, for what it opens at its end.
     */
    fun act(by: Tap? = pressed(), itemId: String? = null, change: suspend (Tap?) -> Unit) {
        if (busy) return
        val scope = reader.foreground() ?: return
        busy = true
        problem = ""
        val from = sheet
        scope.launch {
            try {
                change(by)
            } catch (stopped: CancellationException) {
                throw stopped
            } catch (error: Exception) {
                val reason = (error as? LibraryError)?.message ?: "Couldn’t reach your saved stories. Try again."
                // Another sheet may be open by now, and the reason is not about that one.
                if (from == null || sheet !== from) receipt(itemId, reason) else problem = reason
            } finally { busy = false }
        }
    }

    /** The bookmark under a story. One tap saves it, and a saved one opens its categories. */
    fun keep(story: JSONObject, by: Tap? = pressed()) {
        val id = story.text("id")
        if (reader.preferences?.prompt == true || library.has(id)) return choose(story, by)
        act(by, id) {
            library.load()
            if (!library.has(id)) library.save(reader.whole(story), null, "", reader.defaultFolders())
            receipt(id, "Saved", "Add to category") { choose(story) }
        }
    }

    fun choose(story: JSONObject, by: Tap? = pressed()) = act(by, story.text("id")) {
        library.load()
        val record = library.find(story.getString("id"))
        show(if (record != null) ShelfSheet.Sorting(listOf(record)) else ShelfSheet.Save(story, null, reader.defaultFolders()), it)
    }

    fun save(form: ShelfSheet.Save) = act(itemId = form.story.text("id")) {
        val note = form.note
        val chosen = form.chosen
        try { library.save(reader.whole(form.story), form.record, note.trim(), chosen) }
        catch (error: LibraryError) {
            if (error.status != 409) throw error
            // Someone saved it in the meantime. Only a tap after reading this may replace that.
            val now = library.find(form.story.getString("id"))
            form.record = now
            throw LibraryError(if (now == null) "This changed a moment ago. Save it again." else
                "This story was saved in the meantime" + now.savedNote().let { if (it.isBlank()) "." else ", with the note “${it.brief().trimEnd('.')}”." } +
                    " Save again to replace its note and categories.")
        }
        // Whatever was changed while this was being stored is not in it yet, so the sheet stays for that.
        form.record = library.find(form.story.getString("id"))
        if (sheet === form) {
            if (form.note != note || form.chosen != chosen) throw LibraryError("Saved as it was when you tapped. Save again to keep what you changed since.")
            show(null)
        }
        val names = library.names(chosen)
        receipt(form.story.text("id"), if (names.isEmpty()) "Saved" else "Saved to " + names.joined(),
            if (names.isEmpty()) "Add to category" else "Change") { choose(form.story) }
    }

    fun sort(form: ShelfSheet.Sorting) {
        if (form.add.isEmpty() && form.detach.isEmpty()) return show(null)
        act(itemId = form.ids.singleOrNull()) {
            val add = form.add
            val detach = form.detach
            form.ids.chunked(100).forEach { library.bulk(it.toSet(), add, detach) }
            if (sheet === form) {
                if (form.add != add || form.detach != detach) throw LibraryError("Sorted as it was when you tapped. Tap Done again for what you changed since.")
                show(null)
            }
            val one = form.records.singleOrNull()
            val now = library.names((one?.folderIds().orEmpty() + add) - detach)
            receipt(form.ids.singleOrNull(), when {
                one == null -> stories(form.ids.size) + " sorted"
                now.isEmpty() -> "In no category. Still in saved."
                else -> "In " + now.joined()
            })
            ticked = null
        }
    }

    fun note(record: JSONObject) = show(ShelfSheet.Noting(record.savedNote(), record = record))

    /** Keeps [text] as the note of [form]. The screen may have been turned since the sheet opened. */
    fun write(form: ShelfSheet.Noting, text: String) {
        val record = form.record
        if (record == null) {
            form.form?.note = text
            return show(form.form)
        }
        // Categories may have changed since the person saw it, and they stay as they are now.
        suspend fun put(seen: JSONObject) = library.save(seen.story(), seen, text, seen.folderIds(), savedAt = seen.getLong("savedAtMs"))
        val typed = form.text
        act {
            val seen = form.seen ?: record
            try { put(seen) } catch (error: LibraryError) {
                if (error.status != 409) throw error
                val now = library.find(record.getString("itemId"))
                    ?: throw LibraryError("This story isn’t saved any more, so the note has no place. Copy it if you need it.")
                form.seen = now
                if (now.savedNote() != seen.savedNote()) throw LibraryError((if (now.savedNote().isBlank()) "The note was deleted in the meantime."
                    else "The note changed in the meantime. It now says “${now.savedNote().brief().trimEnd('.')}”.") + " Save again to replace it.")
                put(now)
            }
            form.seen = library.find(record.getString("itemId"))
            if (sheet === form) {
                if (form.text != typed) throw LibraryError((if (text.isEmpty()) "The note was deleted" else "The note was saved") +
                    " as it was when you tapped. Save again to keep what you wrote since.")
                show(null)
            }
            reader.say(if (text.isEmpty()) "Note deleted" else "Note saved")
        }
    }

    /** Removes a story. One with a note or categories asks first, because they go too. */
    fun remove(record: JSONObject, done: () -> Unit = {}) = remove(record, false, pressed(), done)

    /** [changed] when another window changed the story since the first question. */
    private fun remove(record: JSONObject, changed: Boolean, by: Tap?, done: () -> Unit) {
        show(null)
        val places = record.folderIds().size
        val note = record.savedNote().isNotBlank()
        fun go() = act {
            // Only what the person saw goes. A newer one may hold a note they never read.
            val now = library.removeAll(listOf(record)).firstOrNull()
            if (now != null) return@act remove(now, true, it, done)
            done()
            reader.say("Removed from saved", "Undo") { act { library.restore(record) } }
        }
        if (places == 0 && !note && !changed) return go()
        val inside = "It’s in " + if (places == 1) "1 category" else "$places categories"
        reader.questions.open(Question(if (changed) "This changed. Still remove it?" else "Remove from saved?", when {
            places > 0 && note -> "$inside and has a note. Both go too."
            places > 0 -> "$inside."
            !note -> "It has no note and is in no category now."
            else -> "It has a note. That goes too."
        }, "Remove", "Keep", harmful = true, act = ::go), by)
    }

    fun takeOut(record: JSONObject, folder: JSONObject) {
        show(null)
        val item = setOf(record.getString("itemId"))
        val from = setOf(folder.getString("id"))
        act {
            library.bulk(item, detach = from)
            reader.say("Taken out of ${folder.text("name")}. Still in saved.", "Undo") { act { library.bulk(item, add = from) } }
        }
    }

    fun removeTicked() {
        val records = ticked?.values?.toList().orEmpty()
        if (records.isEmpty()) return
        val one = records.size == 1
        reader.asking = Question(if (one) "Remove 1 story?" else "Remove ${records.size} stories?",
            if (one) "It leaves your saved list and every category. Its note goes too." else "They leave your saved list and every category. Notes go too.",
            "Remove", harmful = true) {
            act {
                val newer = library.removeAll(records)
                // Those stay selected with what they hold now, so removing them is a new decision.
                ticked = newer.associateBy { it.getString("itemId") }.ifEmpty { null }
                reader.say(if (newer.isEmpty()) "${stories(records.size)} removed from saved"
                    else "${stories(newer.size)} changed since you selected ${if (newer.size == 1) "it, so it stays" else "them, so they stay"}. Look before you remove ${if (newer.size == 1) "it" else "them"}.")
            }
        }
    }

    /** Asks before everything saved goes. */
    fun clear() = act { askToClear(false, it) }

    private suspend fun askToClear(changed: Boolean, by: Tap?) {
        fun waits() = (reader.savedFiles.working.isNotEmpty() || reader.siteLists?.busy == true).also { if (it) reader.say("Stories are still being copied. Wait or stop that first.") }
        if (waits()) return
        // The answer holds for exactly what is counted here. Whatever arrives later has to be asked about again.
        val stock = library.stock()
        if (stock.stories == 0 && stock.folders == 0) return reader.say("Nothing is saved")
        reader.questions.open(Question(if (changed) "This changed. Delete everything saved?" else "Delete everything saved?",
            stories(stock.stories) + when (stock.folders) { 0 -> ""; 1 -> ", 1 category"; else -> ", ${stock.folders} categories" } +
                " and all notes go from this phone. This can’t be undone.", "Delete all", harmful = true) {
            act {
                if (waits()) return@act
                if (library.clearLibrary(stock)) reader.say("Everything saved is deleted") else askToClear(true, it)
            }
        }, by)
    }

    fun discard(folder: JSONObject, done: () -> Unit = {}) {
        show(null)
        val name = folder.text("name")
        val count = library.count(folder.text("id"))
        reader.asking = Question("Delete “$name”?", when (count) {
            0 -> "It has no stories in it."
            1 -> "Its story stays in your saved list."
            else -> "The $count stories stay in your saved list."
        }, "Delete", harmful = true) {
            act {
                val undo = library.discard(folder)
                done()
                reader.say("“$name” deleted", "Undo") { act { undo() } }
            }
        }
    }

    fun move(from: JSONObject, to: JSONObject) = act {
        val count = library.count(from.text("id"))
        library.moveContents(from.getString("id"), to.getString("id"))
        show(null)
        reader.say("${stories(count)} moved to ${to.text("name")}")
    }

    fun name(form: ShelfSheet.Naming) = act {
        val before = form.folder
        val name = form.name
        val hue = form.hue
        val id = try { library.folder(form.base, name, hue.stored) } catch (error: LibraryError) {
            if (error.status != 409 || before == null) throw error
            library.load()
            val now = library.folders.find { it.text("id") == before.text("id") }
                ?: throw LibraryError("This category was deleted in the meantime.")
            // Choosing between the two is the answer that this newer one may be replaced.
            form.base = now
            form.other = now
            return@act
        }
        val same = form.name == name && form.hue == hue
        if (sheet === form && same) show(form.back, it)
        form.then(id)
        if (sheet !== form || same) return@act
        // It exists now, so what was typed since changes it and makes no second one.
        form.base = library.folders.find { it.text("id") == id }
        form.other = null
        throw LibraryError("Saved as it was when you tapped. Save again to keep what you changed since.")
    }

    fun tick(record: JSONObject) {
        val id = record.getString("itemId")
        val now = ticked.orEmpty()
        ticked = if (id in now) now - id else now + (id to record)
    }
}

private fun String.brief() = if (length > 160) take(160).trimEnd() + "…" else this
internal fun stories(count: Int) = grouped(count) + if (count == 1) " story" else " stories"
internal fun List<String>.joined() = if (size < 2) joinToString() else dropLast(1).joinToString(", ") + " and " + last()

/** The story with its own text when its thread is on screen, so a copy survives if the site deletes it. */
internal fun Reader.whole(story: JSONObject): JSONObject {
    val head = detail?.optJSONObject("head") ?: return story
    val text: JSONArray = head.optJSONArray("text")?.takeIf { it.length() > 0 } ?: return story
    if (threadStory?.text("id") != story.text("id")) return story
    return JSONObject(story.toString()).put("text", text)
}

/** The six colours of a category, with the word the service stores for each. */
internal class Hue(val name: String, val stored: String, val argb: Long)
internal val hues = listOf(Hue("Wine", "red", 0xff5e1a14), Hue("Ember", "orange", 0xffb4491f), Hue("Gold", "yellow", 0xffd9a443),
    Hue("Plum", "purple", 0xff6e1b3f), Hue("Slate", "blue", 0xff4e4a78), Hue("Sand", "green", 0xffa47f70))
/** Older categories may have no colour, or one that is no longer offered. */
internal fun hueOf(stored: String) = hues.find { it.stored == stored } ?: when (stored) {
    "pink" -> hues[3]
    "gray" -> hues[5]
    else -> hues[0]
}
