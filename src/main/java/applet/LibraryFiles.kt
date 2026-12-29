package applet

import android.content.ContentResolver
import android.net.Uri
import android.os.Bundle
import android.text.TextUtils
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.*
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader

internal enum class ExportFormat(val mime: String, val filename: String) {
    BACKUP("application/octet-stream", "Hacker-News.jsonl"),
    TABLE("text/csv", "Hacker-News.csv"),
    PAGE("text/html", "Hacker-News.html")
}

internal fun csvCell(text: String): String {
    val safe = if (text.trimStart().firstOrNull() in listOf('=', '-', '+', '@')) "'$text" else text
    return "\"" + safe.replace("\"", "\"\"") + "\""
}

internal fun exportRow(record: JSONObject, names: Map<String, String>, notes: Boolean, format: ExportFormat): String {
    val story = record.story()
    val id = story.text("id")
    require(id.matches(Regex("[1-9][0-9]{0,19}")))
    val url = "https://news.ycombinator.com/item?id=$id"
    val folders = record.folderIds().mapNotNull { names[it] }
    val title = story.text("title")
    val note = if (notes) record.savedNote() else ""
    return when (format) {
        ExportFormat.BACKUP -> JSONObject().put("item", story).put("note", note)
            .put("saved", record.getLong("savedAtMs")).put("folders", JSONArray(folders)).toString()
        ExportFormat.TABLE -> listOf(title, url, story.text("articleUrl"), story.text("submitter"),
            folders.joinToString(", "), note).joinToString(",", transform = ::csvCell)
        ExportFormat.PAGE -> "<article><h2><a href=\"$url\">" + TextUtils.htmlEncode(title) +
            "</a></h2><small>" + TextUtils.htmlEncode(folders.joinToString(", ")) +
            "</small><p>" + TextUtils.htmlEncode(note) + "</p></article>"
    }
}

private suspend fun Library.exportFile(resolver: ContentResolver, uri: Uri, format: ExportFormat,
                                       notes: Boolean, folder: String?, progress: (Int) -> Unit) {
    // A copy of one category names only that one.
    if (folder != null && folders.none { it.text("id") == folder }) throw LibraryError("That category is gone, so no copy was made.")
    val names = folders.filter { folder == null || it.text("id") == folder }.associate { it.text("id") to it.text("name") }
    val categories = JSONArray()
    folders.filter { folder == null || it.text("id") == folder }.forEach { categories.put(JSONObject().put("name", it.text("name")).put("color", it.text("color"))) }
    withContext(Dispatchers.IO) {
        require(uri.scheme == "content")
        requireNotNull(resolver.openOutputStream(uri, "wt")).bufferedWriter().use { writer ->
            writer.appendLine(when (format) {
                ExportFormat.BACKUP -> JSONObject().put("format", "hn-bookmarks").put("folders", categories).toString()
                ExportFormat.TABLE -> "Title,Discussion,Article,Author,Categories,Note"
                ExportFormat.PAGE -> "<!doctype html><meta charset=utf-8><title>Saved on Hacker News</title><h1>Saved on Hacker News</h1>"
            })
            var count = 0
            forEachPage(folder) { rows ->
                rows.forEach { writer.appendLine(exportRow(it, names, notes, format)) }
                count += rows.size
                withContext(Dispatchers.Main) { progress(count) }
            }
            if (format == ExportFormat.BACKUP) writer.appendLine(JSONObject().put("count", count).toString())
        }
    }
}

// Read one bounded record at a time, including when a selected file has no newlines.
private fun BufferedReader.readObject(): JSONObject {
    val line = StringBuilder()
    while (line.length <= 65536) {
        val ch = read()
        if (ch == -1 || ch == 10) return JSONObject(line.toString())
        line.append(ch.toChar())
    }
    throw LibraryError("The backup contains an oversized record.")
}

internal fun restoredStory(source: JSONObject): JSONObject {
    val id = source.getString("id")
    require(id.matches(Regex("[1-9][0-9]{0,19}")))
    val title = source.getString("title")
    require(title.isNotBlank() && title.length <= 4096)
    val story = JSONObject().put("id", id).put("title", title).put("comment", source.optBoolean("comment"))
        .put("publishedAt", source.optLong("publishedAt").takeIf { it in 1..253402300799L })
        .put("score", source.text("score").take(40)).put("submitter", source.text("submitter").takeIf(::validUser))
    val link = source.text("articleUrl")
    if (link.isNotBlank()) {
        val uri = java.net.URI(link)
        require(link.length <= 2048 && uri.scheme in setOf("https", "http") && uri.host != null && uri.userInfo == null)
        story.put("articleUrl", link)
    }
    val comments = source.text("comments")
    if (comments.isNotEmpty()) story.put("comments", comments.take(40))
    source.optJSONArray("text")?.let(::safeText)?.let { story.put("text", it) }
    return story
}

/** A file can say anything, so only plain words and web links come back from it. */
private fun safeText(parts: JSONArray): JSONArray? {
    if (parts.length() !in 1..2000) return null
    val clean = JSONArray()
    for (i in 0 until parts.length()) {
        val part = parts.optJSONObject(i) ?: return null
        val kept = JSONObject().put("text", part.text("text"))
        for (style in listOf("code", "strong", "em")) if (part.optBoolean(style)) kept.put(style, true)
        part.text("href").takeIf { it.length <= 2048 && articleUri(it) != null }?.let { kept.put("href", it) }
        clean.put(kept)
    }
    return clean
}

private suspend fun Library.importFile(resolver: ContentResolver, uri: Uri, progress: (Int, Int) -> Unit) {
    require(uri.scheme == "content")
    val colors = setOf("", "red", "orange", "yellow", "green", "blue", "purple", "pink", "gray")
    withContext(Dispatchers.IO) {
        requireNotNull(resolver.openInputStream(uri)).bufferedReader().use { input ->
            val header = input.readObject()
            require(header.getString("format") == "hn-bookmarks")
            val categories = header.getJSONArray("folders")
            require(categories.length() <= 200)
            val folderMap = mutableMapOf<String, String>()
            for (i in 0 until categories.length()) {
                val category = categories.getJSONObject(i)
                val name = category.getString("name")
                val color = category.getString("color")
                require(color in colors)
                folderMap[name] = withContext(Dispatchers.Main) {
                    folders.find { it.text("name").equals(name, true) }?.getString("id") ?: folder(null, name, color)
                }
            }
            var added = 0
            var duplicates = 0
            while (true) {
                ensureActive()
                val row = input.readObject()
                if (row.has("count")) {
                    require(row.getInt("count") == added + duplicates)
                    break
                }
                require(added + duplicates < 50000)
                val story = restoredStory(row.getJSONObject("item"))
                val note = row.text("note")
                val groups = row.getJSONArray("folders")
                require(groups.length() <= 20)
                val assigned = (0 until groups.length()).map { folderMap.getValue(groups.getString(it)) }.toSet()
                val saved = row.getLong("saved")
                require(saved > 0)
                withContext(Dispatchers.Main) {
                    if (story.text("id") in ids) duplicates++
                    else {
                        // SavedFiles reloads counts on completion, cancellation or failure.
                        save(story, null, note, assigned, savedAt = saved, refreshAfter = false)
                        added++
                    }
                    progress(added, duplicates)
                }
            }
        }
    }
}

/** The one file being written or read. It carries on while someone looks at other pages. */
internal class SavedFiles(private val reader: Reader) {
    private var job: Job? = null
    /** What is going on, or empty. */
    var working by mutableStateOf("")
        private set

    fun stop() { job?.cancel() }

    fun take(chosen: LibraryPicker.Selected, resolver: ContentResolver) {
        val scope = reader.foreground() ?: return
        if (job?.isActive == true) return reader.say("Another file is still open. Wait for it, or stop it.")
        val library = reader.library
        working = if (chosen.format == null) "Reading the file" else "Writing the file"
        job = scope.launch {
            var added = 0
            var here = 0
            try {
                library.load()
                if (chosen.format == null) {
                    library.importFile(resolver, chosen.uri) { new, old -> added = new; here = old; working = "${grouped(new + old)} read so far" }
                    reader.say("Added ${grouped(added)}." + if (here > 0) " ${grouped(here)} ${if (here == 1) "was" else "were"} already here." else "", "See them") {
                        reader.open("@saved/all")
                    }
                } else {
                    var written = 0
                    library.exportFile(resolver, chosen.uri, chosen.format, chosen.notes, chosen.folder) { written = it; working = "${grouped(it)} written so far" }
                    reader.say("Saved a copy of ${stories(written)}")
                }
            } catch (stopped: CancellationException) {
                reader.say(if (chosen.format == null) "Stopped. ${grouped(added)} were added." else "Stopped. The file is not complete.")
                throw stopped
            } catch (error: Exception) {
                reader.say(when {
                    chosen.format != null -> (error as? LibraryError)?.message ?: "Couldn’t finish the file. Try again."
                    added + here > 0 -> "Stopped after ${grouped(added + here)}. Bring the file in again to carry on."
                    else -> "This isn’t a full backup from this applet."
                })
            } finally {
                working = ""
                withContext(NonCancellable) { runCatching { library.reload() } }
            }
        }
    }
}

internal class LibraryPicker(activity: ComponentActivity) {
    class Selected(val uri: Uri, val format: ExportFormat?, val notes: Boolean, val folder: String?)
    var result by mutableStateOf<Selected?>(null)
    /** What to say when a file came back, but what it was for is not known any more. */
    var lost by mutableStateOf("")
    /**
     * What the file is for: a copy in [format], or bringing one in when that is null. It outlives this screen, because
     * the phone may close it behind the file picker, but not this build of the applet.
     */
    private class Asked(val format: ExportFormat?, val notes: Boolean, val folder: String?)
    private var asked: Asked? = null
    private val build by lazy { activity.packageManager.getPackageInfo(activity.packageName, 0).run { "$firstInstallTime/$lastUpdateTime" } }
    private val open = activity.registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val known = asked?.takeIf { it.format == null }
        asked = null
        if (uri != null) { if (known == null) lost = CHOOSE else result = Selected(uri, null, false, null) }
    }
    private val create = ExportFormat.entries.associateWith { format ->
        activity.registerForActivityResult(ActivityResultContracts.CreateDocument(format.mime)) { uri ->
            val known = asked?.takeIf { it.format == format }
            asked = null
            if (uri != null) {
                if (known == null) lost = SAVE else result = Selected(uri, format, known.notes, known.folder)
            }
        }
    }

    fun snapshot() = Bundle().apply {
        // A chosen file that is still waiting for the library goes along too.
        val chosen = result
        val now = asked
        if (chosen == null && now == null) return@apply
        putString("build", build)
        putString("uri", chosen?.uri?.toString())
        putString("format", (if (chosen != null) chosen.format else now?.format)?.name ?: BRING)
        putBoolean("notes", (if (chosen != null) chosen.notes else now?.notes) == true)
        putString("folder", if (chosen != null) chosen.folder else now?.folder)
    }
    /** Call before the activity starts, which is when an answer from the file picker arrives. */
    fun recall(state: Bundle?) {
        if (state == null) return
        val name = state.getString("format")
        val format = ExportFormat.entries.find { it.name == name }
        val uri = state.getString("uri")
        // Another build may have meant something else by it, and an unknown purpose is not a wish to bring a file in.
        if (state.getString("build") != build || format == null && name != BRING) {
            if (uri != null) lost = if (format != null) SAVE else CHOOSE
            return
        }
        val notes = state.getBoolean("notes")
        val folder = state.getString("folder")
        if (uri != null) result = Selected(Uri.parse(uri), format, notes, folder)
        else asked = Asked(format, notes, folder)
    }

    fun restore() {
        asked = Asked(null, false, null)
        open.launch(arrayOf("*/*"))
    }
    fun export(format: ExportFormat, notes: Boolean, folder: String?) {
        asked = Asked(format, notes, folder)
        create.getValue(format).launch(format.filename)
    }

    private companion object {
        const val BRING = "bring"
        const val SAVE = "That copy was not written. Save it again."
        const val CHOOSE = "That file was not used. Choose it again."
    }
}
