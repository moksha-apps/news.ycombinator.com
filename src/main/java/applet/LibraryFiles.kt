package applet

import android.content.ContentResolver
import android.net.Uri
import android.text.TextUtils
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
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
                                       notes: Boolean, progress: (Int) -> Unit) {
    val names = folders.associate { it.text("id") to it.text("name") }
    val categories = JSONArray()
    folders.forEach { categories.put(JSONObject().put("name", it.text("name")).put("color", it.text("color"))) }
    withContext(Dispatchers.IO) {
        require(uri.scheme == "content")
        requireNotNull(resolver.openOutputStream(uri, "wt")).bufferedWriter().use { writer ->
            writer.appendLine(when (format) {
                ExportFormat.BACKUP -> JSONObject().put("format", "hn-bookmarks").put("folders", categories).toString()
                ExportFormat.TABLE -> "Title,Discussion,Article,Author,Folders,Note"
                ExportFormat.PAGE -> "<!doctype html><meta charset=utf-8><title>Saved on Hacker News</title><h1>Saved on Hacker News</h1>"
            })
            var count = 0
            forEachPage { rows ->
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
    return story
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
                        // LibraryFiles reloads counts on completion, cancellation or failure.
                        save(story, null, note, assigned, savedAt = saved, refreshAfter = false)
                        added++
                    }
                    progress(added, duplicates)
                }
            }
        }
    }
}

@Composable
internal fun LibraryFiles(library: Library, reload: () -> Unit) {
    var menu by remember { mutableStateOf("") }
    val files = (LocalContext.current as MainActivity).files
    var notes by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var work by remember { mutableStateOf<Job?>(null) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    fun run(name: String, action: suspend () -> Unit) {
        if (work != null) return
        menu = ""
        work = scope.launch(start = CoroutineStart.LAZY) {
            status = name
            try {
                action()
                status = "$status · Done"
            } catch (e: CancellationException) {
                status = "$status · Stopped"
                throw e
            } catch (_: Exception) {
                status = "$status · Incomplete. Check the file and try again."
            } finally {
                work = null
                reload()
            }
        }
        work?.start()
    }
    LaunchedEffect(files.result) {
        val result = files.result ?: return@LaunchedEffect
        files.result = null
        val format = result.format
        if (format == null) run("Restoring") {
            library.importFile(context.contentResolver, result.uri) { count, skipped -> status = "$count restored · $skipped already saved" }
        } else run("Exporting") {
            library.exportFile(context.contentResolver, result.uri, format, result.notes) { status = "$it exported" }
        }
    }
    if (status.isNotEmpty()) Notice(true, status) {
        if (work != null) Action("Stop") { work?.cancel() } else Action("Dismiss") { status = "" }
    }
    Entry("Files and storage", "${library.ids.size} saved · ${library.folders.size} folders", arrow = true) {
        if (work == null) menu = "Files and storage"
    }
    Sheet(menu.takeIf { it.isNotEmpty() }, { menu = "" }) { title ->
        SheetTitle(title)
        if (title == "Clear Saved?") {
            Label("Permanently remove all ${library.ids.size} saved items, notes and folders from this phone? You cannot undo this. Your Hacker News favorites are unchanged.", Modifier.padding(Gutter))
            Entry("Keep everything") { menu = "" }
            Entry("Clear Saved permanently", tint = accent) { run("Cleared Saved") { library.clearLibrary() } }
        } else {
            Label("Uninstalling erases Saved. A backup can restore items and folders. Files are readable by anyone with access.", Modifier.padding(Gutter))
            Entry("Estimate storage", "Size of saved items and folders before database overhead") {
                run("Measuring") {
                    var bytes = JSONArray(library.folders).toString().toByteArray().size.toLong()
                    library.forEachPage { records ->
                        bytes += withContext(Dispatchers.Default) { records.sumOf { it.toString().toByteArray().size.toLong() } }
                    }
                    status = android.text.format.Formatter.formatShortFileSize(context, bytes) + " of saved data"
                }
            }
            Entry("Include notes in exports", if (notes) "Yes" else "No") { notes = !notes }
            for (format in ExportFormat.entries) Entry(when (format) {
                ExportFormat.BACKUP -> "Export backup"
                ExportFormat.PAGE -> "Export web page"
                ExportFormat.TABLE -> "Export CSV"
            }) {
                menu = ""
                files.export(format, notes)
            }
            Entry("Restore backup", "Keeps existing items. If interrupted, select the file again to resume.") {
                menu = ""
                files.restore()
            }
            Entry("Clear Saved", tint = accent) { menu = "Clear Saved?" }
        }
    }
}

internal class LibraryPicker(activity: ComponentActivity) {
    data class Selected(val uri: Uri, val format: ExportFormat?, val notes: Boolean)
    var result by mutableStateOf<Selected?>(null)
    private var includeNotes = false
    private val open = activity.registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) result = Selected(uri, null, false)
    }
    private val create = ExportFormat.entries.associateWith { format ->
        activity.registerForActivityResult(ActivityResultContracts.CreateDocument(format.mime)) { uri ->
            if (uri != null) result = Selected(uri, format, includeNotes)
            includeNotes = false
        }
    }
    fun restore() = open.launch(arrayOf("*/*"))
    fun export(format: ExportFormat, notes: Boolean) {
        includeNotes = notes
        create.getValue(format).launch(format.filename)
    }
}
