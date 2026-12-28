package applet

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.text.format.DateFormat
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import java.util.Date

@Composable
internal fun SitePreferences(reader: Reader) {
    val name = reader.account
    Group("On Hacker News") {
        if (name.isBlank()) Entry("Sign in to change time limits and comment delay", arrow = true) {
            reader.site("/login?goto=news")
        } else {
            fun profile() {
                if (reader.account == name) reader.site("/user?id=$name")
            }
            Entry("Time limit", "Set noprocrast, maxvisit and minaway on your profile.", arrow = true, action = ::profile)
            Entry("Comment delay", "Set delay on your profile to wait before others see a comment.", arrow = true, action = ::profile)
        }
    }
}

@Composable
internal fun SiteInterruption(reader: Reader) {
    val notice = reader.siteNotice ?: return
    val pause = notice.text("kind") == "break"
    val until = notice.optLong("until")
    val context = LocalContext.current
    var waiting by remember(until) { mutableStateOf(until > System.currentTimeMillis()) }
    LaunchedEffect(until) {
        if (waiting) delay((until - System.currentTimeMillis()).coerceAtLeast(0))
        waiting = false
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(Gutter), Arrangement.spacedBy(16.dp)) {
        Spacer(Modifier.height(36.dp))
        Heading(when {
            pause -> "Get back to work"
            notice.text("kind") == "rate" -> "Slow down"
            else -> "This item was flagged"
        })
        Label(when {
            waiting -> "Check again at " + DateFormat.getTimeFormat(context).format(Date(until)) + "."
            pause -> "Hacker News has paused reading for this visit."
            notice.text("kind") == "rate" -> "Hacker News is limiting requests. Give it a moment before trying again."
            else -> "Hacker News has restricted this item."
        })
        val name = reader.account
        if (pause && name.isNotEmpty()) Action("Change time limit") { reader.site("/user?id=$name") }
        if (!waiting) Action("Check again", tone = Tone.MAIN) { reader.refresh() }
        Action("View site notice") { reader.site() }
        if (!pause) Action("Back") { if (!reader.back()) reader.tab("@me") }
    }
}

@Composable
internal fun AppletStorage(reader: Reader) {
    var confirm by remember { mutableStateOf(false) }
    var cleared by remember { mutableStateOf(false) }
    val count = reader.previewCount()
    Group("Storage") {
        Entry("Saved stories and notes", "Manage folders, measure saved data or export a backup", arrow = true) {
            reader.open("@folders")
        }
        if (count > 0 && !confirm) Entry("Clear recent page previews", "$count in memory") { confirm = true }
        else if (confirm) {
            Entry("Clear $count previews", "Keeps bookmarks, notes, drafts and reading history.", tint = accent) {
                reader.clearPreviews()
                confirm = false
                cleared = true
            }
            Entry("Cancel") { confirm = false }
        } else Entry(if (cleared) "Previews cleared" else "No page previews in memory")
    }
}

@Composable
internal fun About(reader: Reader) {
    val context = LocalContext.current
    val version = remember(context) {
        context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty()
    }
    Group("About Hacker News") {
        Entry("Check for updates", "Version $version · View releases", arrow = true) {
            reader.browse("https://github.com/moksha-apps/news.ycombinator.com/releases")
        }
        Entry("Guidelines", symbol = "Guide", arrow = true) { reader.open("/newsguidelines.html") }
        Entry("FAQ", symbol = "Help", arrow = true) { reader.open("/newsfaq.html") }
        Entry("Contact Hacker News", "hn@ycombinator.com", arrow = true) {
            try {
                context.startActivity(Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:hn@ycombinator.com")))
            } catch (_: ActivityNotFoundException) {
                reader.notice = "No email app available."
            }
        }
        Entry("Original page", symbol = "Website", arrow = true) { reader.site("/") }
    }
}
