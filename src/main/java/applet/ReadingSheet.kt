package applet

import android.os.SystemClock
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import org.json.JSONArray

/** Public texts open over the current screen. Closing one leaves the draft or list in place. */
internal class ReadingTarget(val kind: String, val name: String, val title: String) {
    val reusable = kind == "guide" && name in setOf("/showhn.html", "/newsguidelines.html", "/newsfaq.html")
}

/** A separate read-only copy of each of the three public guides. No comments or page callbacks. */
internal class GuideCopies {
    private class Copy(val text: JSONArray, val saved: Long)
    private val pages = mutableMapOf<String, Copy>()
    var generation by mutableIntStateOf(0)
        private set

    private fun prune() {
        val now = SystemClock.elapsedRealtime()
        pages.values.removeAll { now - it.saved !in 0L until 300_000L }
    }

    fun count(): Int { prune(); return pages.size }
    fun clear() { pages.clear(); generation++ }
    fun find(target: ReadingTarget): JSONArray? {
        if (!target.reusable) return null
        prune()
        return pages[target.name]?.text
    }
    fun keep(target: ReadingTarget, copy: JSONArray?) {
        if (target.reusable && copy != null) pages[target.name] = Copy(copy, SystemClock.elapsedRealtime())
    }
}

/** Built by the batch reader off the UI thread. Cap object count as well as encoded text size. */
private class PageText(target: ReadingTarget, val words: JSONArray) {
    val copy = if (target.reusable && words.length() in 1..1000)
        words.toString().takeIf { it.length <= 98_304 && it.toByteArray().size <= 98_304 }?.let { JSONArray(it) }
    else null
}

internal fun Reader.guide(path: String) {
    val title = siteText(path)?.first ?: return
    document = ReadingTarget("guide", path, title)
}

@Composable
internal fun ReadingSheet(reader: Reader) {
    fun close(target: ReadingTarget) { if (reader.document === target) reader.document = null }
    fun original(target: ReadingTarget) {
        if (reader.document !== target) return
        close(target)
        if (target.kind == "comment") reader.originalComment(target.name) else reader.site(target.name)
    }
    val requested = reader.document
    Sheet(requested, { requested?.let(::close) }, reader.documents::tap, header = { target ->
        Bar(target.title, detail = "Hacker News", back = { close(target) }, close = true) {
            IconAction("Website", "Open on Hacker News") { original(target) }
        }
    }, footer = { target ->
        Foot { Action("Done", Modifier.fillMaxWidth(), Tone.MAIN) { close(target) } }
    }) { target ->
        var retry by remember(target) { mutableIntStateOf(0) }
        val generation = if (target.reusable) reader.guides.generation else null
        var words by remember(target, generation) { mutableStateOf(reader.guides.find(target)) }
        var failed by remember(target) { mutableStateOf(false) }
        val foreground = reader.foreground()
        LaunchedEffect(target, reader.document, retry, foreground, generation) {
            fun current() = reader.document === target && foreground != null && reader.foreground() === foreground &&
                (generation == null || generation == reader.guides.generation) && !reader.siteBreak
            if (!current() || words != null) return@LaunchedEffect
            failed = false
            try {
                val result = reader.sidePages.load(target.kind, target.name, ::current) { rows ->
                    require(rows.isNotEmpty())
                    val parts = JSONArray()
                    rows.forEachIndexed { index, row ->
                        require(row.getInt("count") == rows.size && row.getInt("index") == index)
                        val section = row.getJSONArray("parts")
                        for (i in 0 until section.length()) parts.put(section.getJSONObject(i))
                    }
                    PageText(target, parts)
                }
                if (result != null && current()) {
                    reader.guides.keep(target, result.copy)
                    words = result.words
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { if (current()) failed = true }
        }
        val minimum = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() * .6f }
        Column(Modifier.fillMaxWidth().heightIn(min = minimum).padding(horizontal = Gutter, vertical = 16.dp)) {
            when {
                words != null -> Rich(words, reader, onLink = { url ->
                    if (reader.document === target) {
                        close(target)
                        reader.link(url)
                    }
                })
                failed -> {
                    Label("Couldn’t load the full text.", size = 16)
                    Spacer(Modifier.height(12.dp))
                    Action("Try again", Modifier.fillMaxWidth(), Tone.MAIN) { retry++ }
                    Action("Open on Hacker News", Modifier.fillMaxWidth(), Tone.PLAIN, "Website") { original(target) }
                }
                else -> Loading { repeat(12) { Bone(if (it % 4 == 3) .6f else 1f, size = 16) } }
            }
        }
    }
}
