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
            reader.browse(releases)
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

internal const val releases = "https://github.com/moksha-apps/news.ycombinator.com/releases"
