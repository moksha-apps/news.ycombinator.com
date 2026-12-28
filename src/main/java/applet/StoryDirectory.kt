package applet

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import java.time.LocalDate

internal val extraLists = linkedMapOf(
    "/submitted?id=whoishiring" to "Who is hiring?",
    "/active" to "Active stories", "/pool" to "Second chance",
    "/asknew" to "All Ask HN", "/shownew" to "All Show HN",
    "/noobstories" to "New contributors", "/noobcomments" to "New contributors’ comments",
    "/classic" to "Classic", "/launches" to "Launches",
    "/newcomments" to "New comments", "/bestcomments" to "Best comments",
    "/leaders" to "Leaders"
)

@Composable
internal fun StoryDirectory(reader: Reader, close: () -> Unit) {
    var day by remember { mutableStateOf(LocalDate.now().minusDays(1).toString()) }
    val date = runCatching { LocalDate.parse(day) }.getOrNull()
    fun open(path: String) { close(); reader.open(path) }
    Sheet(true, close) {
        SheetTitle("More lists")
        Input(day, "YYYY-MM-DD", Modifier.padding(Gutter)) { day = it.take(10) }
        if (date != null && !date.isAfter(LocalDate.now()) && date.year >= 2006) {
            Entry("Front page on $date") { open("/front?day=$date") }
        } else Label("Choose a date from 2006 through today.", Modifier.padding(Gutter), color = muted)
        for ((path, title) in extraLists) Entry(title) { open(path) }
        Entry("Highlights") { close(); reader.site("/highlights") }
        Entry("Top colors") { close(); reader.site("/topcolors") }
        Entry("All lists on Hacker News") { close(); reader.site("/lists") }
    }
}
