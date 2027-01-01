package applet

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import org.json.JSONArray

/** Public texts open over the current screen. Closing one leaves the draft or list in place. */
internal class ReadingTarget(val kind: String, val name: String, val title: String)

internal fun Reader.guide(path: String) {
    val title = siteText(path)?.first ?: return
    document = ReadingTarget("guide", path, title)
}

@Composable
internal fun ReadingSheet(reader: Reader) {
    fun close() { reader.document = null }
    fun original(target: ReadingTarget) {
        if (reader.document !== target) return
        close()
        if (target.kind == "comment") reader.originalComment(target.name) else reader.site(target.name)
    }
    Sheet(reader.document, ::close, reader.documents::tap, header = { target ->
        Bar(target.title, detail = "Hacker News", back = ::close, close = true) {
            IconAction("Website", "Open on Hacker News") { original(target) }
        }
    }, footer = {
        Foot { Action("Done", Modifier.fillMaxWidth(), Tone.MAIN) { close() } }
    }) { target ->
        var retry by remember(target) { mutableIntStateOf(0) }
        var words by remember(target) { mutableStateOf<JSONArray?>(null) }
        var failed by remember(target) { mutableStateOf(false) }
        val foreground = reader.foreground()
        LaunchedEffect(target, reader.document, retry, foreground) {
            fun current() = reader.document === target && foreground != null && reader.foreground() === foreground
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
                    parts
                }
                if (current()) words = result
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { if (current()) failed = true }
        }
        val minimum = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() * .6f }
        Column(Modifier.fillMaxWidth().heightIn(min = minimum).padding(horizontal = Gutter, vertical = 16.dp)) {
            when {
                words != null -> Rich(words, reader, onLink = { url ->
                    if (reader.document === target) {
                        close()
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
