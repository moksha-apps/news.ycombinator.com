package applet

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import org.json.JSONObject

// The sheets and questions that any page can open.

@Composable
internal fun Overlays(reader: Reader) {
    ReadingSheet(reader)
    StoryMenu(reader)
    CommentMenu(reader)
    OrderSheet(reader)
    ShareSheet(reader)
    AccountSheet(reader)
    SharedSheet(reader)
    RepliesSheet(reader)
    SavedSheets(reader)
    val activity = LocalContext.current as? MainActivity
    LaunchedEffect(activity?.files?.result) {
        val chosen = activity?.files?.result ?: return@LaunchedEffect
        // The file picker answers before the applet is connected again.
        while (reader.foreground() == null) delay(100)
        activity.files.result = null
        reader.savedFiles.take(chosen, activity.contentResolver)
    }
    LaunchedEffect(activity?.files?.lost) {
        val words = activity?.files?.lost.orEmpty()
        if (words.isEmpty()) return@LaunchedEffect
        activity?.files?.lost = ""
        reader.say(words)
    }
    Asking(reader.asking, reader.questions::tap) { reader.asking = null }
}

@Composable
private fun StoryMenu(reader: Reader) = Sheet(reader.storyMenu, { reader.storyMenu = null }, reader.storyMenus::tap) { row ->
    val id = row.text("id")
    fun close() { reader.storyMenu = null }
    val article = row.text("articleUrl").takeIf { articleUri(it) != null }
    val actions = reader.actions
    val local = reader.path.startsWith("@") && !reader.searching
    val sure = actions.proven(row)
    // Inside a thread the head already shows the title, the vote and the way to share.
    val inThread = reader.route == "/item" && row.text("id") == reader.threadStory?.text("id")
    SheetTitle(if (inThread) "This story" else row.text("title"))
    val author = row.text("submitter")
    val left = 7200 - (System.currentTimeMillis() / 1000 - row.optLong("publishedAt"))
    val editable = reader.account.isNotEmpty() && author == reader.account && left > 0
    if (editable) {
        val (line, note) = actions.words("Check your story", "Edit title", timeToEdit(left))
        Entry(line, note, symbol = "Edit") { close(); reader.site("/edit?id=$id", actions.caution) }
    }
    val vote = actions.voteOf(row)
    if (!local && !inThread && vote.act != null) Entry(vote.line, vote.note, symbol = "Vote") { close(); vote.act.invoke() }
    Entry(if (reader.library.has(id)) "Saved, change categories" else "Save", symbol = "Saved") { close(); reader.keep(row) }
    if (!local) {
        val favorite = actions.favoriteOf(row)
        FavoriteEntry(actions, row, favorite, if (inThread) "Public" else "Anyone can see your favorites") { close(); actions.favorite(row, !favorite) }
        if (row.optBoolean("canUnhide")) Handoff(actions, Effect.UNHIDE, id, "Stop hiding", "Show", sure = sure) { close(); actions.hide(row, false) }
        else Handoff(actions, Effect.HIDE, id, "Hide", "Hide", sure = sure) { close(); actions.hide(row, true) }
    }
    if (!inThread) Entry("Share", symbol = "Share") { close(); reader.sharing = row }
    if (row.text("title").isNotBlank()) Entry("Earlier discussions", symbol = "Clock") { close(); reader.openEarlier(row) }
    if (author.isNotBlank()) Entry(author, symbol = "Me") { close(); reader.user(author) }
    val domain = row.text("domain")
    if (domain.matches(Regex("[A-Za-z0-9./_-]{1,253}"))) Entry("More from $domain", symbol = "Globe") { close(); reader.open("/from?site=$domain") }
    if (article != null) {
        archiveLookup(article)?.let { archive ->
            Entry("Find an archived copy", symbol = "Archive") { close(); reader.visit(archive, row.text("title"), "Archived copy", row) }
        }
    }
    reader.preferences?.let { rules ->
        if (author.isNotBlank() && author != reader.account) Entry("Mute $author", symbol = "Mute") {
            close(); reader.mutePerson(author)
        }
        val site = domain.substringBefore('/')
        if (site.isNotBlank()) Entry("Mute $site", symbol = "Mute") {
            close(); rules.mute(Mute.DOMAIN, site)
            reader.say("Stories from $site are muted", "Undo") { rules.mute(Mute.DOMAIN, site, true) }
        }
    }
    if (inThread) {
        if (reader.rows.orEmpty().size > 1) Entry("Order of comments", symbol = "Sort") { close(); reader.ordering = true }
        Entry("Open original page", symbol = "Website") { close(); reader.site() }
    }
    if (editable) {
        if (row.text("comments").firstOrNull()?.isDigit() != true) {
            val (line, note) = actions.words("Check if it’s still there", "Delete", "While nobody has commented, on Hacker News")
            Entry(line, note, symbol = "Delete", tint = danger) { close(); reader.site("/item?id=$id", actions.caution) }
        }
    }
    if (row.optBoolean("canFlag")) Handoff(actions, Effect.FLAG, id, "Flag", "Flag", danger, sure = sure) {
        close()
        // The site's page is where it is decided then, so there is nothing to ask first.
        if (!Effect.FLAG.on) actions.flag(row) else reader.asking = Question("Flag this story?",
            "Flags are for posts that break the guidelines, not for ones you disagree with.", "Flag", harmful = true) { actions.flag(row) }
    }
}

/** A row for a change to the item [id]. While an earlier try may have worked, or nothing is [sure], it offers to look and nothing else. */
@Composable
internal fun Handoff(actions: Actions, effect: Effect, id: String, line: String, symbol: String, tint: Color = ink, note: String = effect.note, sure: Boolean = true, act: () -> Unit) {
    val (words, under) = actions.words(effect, id, line, note, sure)
    Entry(words, under, symbol = symbol, tint = tint, action = act)
}

@Composable
internal fun FavoriteEntry(actions: Actions, row: JSONObject, on: Boolean, who: String, act: () -> Unit) {
    val effect = if (on) Effect.UNFAVORITE else Effect.FAVORITE
    Handoff(actions, effect, row.text("id"), if (on) "Remove from favorites" else "Favorite on Hacker News", "Favorite",
        note = listOf(who, effect.note).filter { it.isNotEmpty() }.joinToString(". "), sure = actions.proven(row), act = act)
}

@Composable
private fun ShareSheet(reader: Reader) = Sheet(reader.sharing, { reader.sharing = null }, reader.shares::tap) { row ->
    val context = LocalContext.current
    fun close() { reader.sharing = null }
    val article = row.text("articleUrl").takeIf { articleUri(it) != null }
    val link = "https://news.ycombinator.com/item?id=" + row.text("id")
    SheetTitle("Share")
    if (article != null) Group("The story") {
        Entry("Copy link to the page", row.text("domain"), symbol = "Link") { close(); context.copy(article); reader.say("Link copied") }
        Entry("Send the page with another app", symbol = "Share") { close(); share(context, article) }
    }
    Group("The discussion") {
        Entry("Copy link to the comments", symbol = "Link") { close(); context.copy(link); reader.say("Link copied") }
        Entry("Send the comments with another app", symbol = "Share") { close(); share(context, link) }
    }
}

/** [left] is in seconds. Hacker News closes its form two hours after a post. */
internal fun timeToEdit(left: Long) =
    "For another " + (if (left >= 3600) "${left / 3600} h " else "") + "${left % 3600 / 60} min, on Hacker News"

/** What an account is for, at the moment someone reaches for it. */
@Composable
private fun AccountSheet(reader: Reader) = Sheet(reader.needs.takeIf { it.isNotEmpty() }, { reader.needs = "" }, reader.needing::tap) { purpose ->
    SheetTitle("Sign in to $purpose")
    Column(Modifier.padding(horizontal = Gutter, vertical = 12.dp), Arrangement.spacedBy(8.dp)) {
        Label("Voting, commenting, submitting and hiding need a Hacker News account. Saving works without one, on this phone.", 15.5f,
            Modifier.padding(bottom = 8.dp), height = 1.5f)
        Action("Sign in", Modifier.fillMaxWidth(), Tone.MAIN) { reader.needs = ""; reader.signIn() }
        Action("Create account", Modifier.fillMaxWidth()) { reader.needs = ""; reader.signIn() }
    }
}

internal fun Context.copy(text: String) =
    getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("link", text))

internal fun share(context: Context, text: String) = context.startActivity(Intent.createChooser(
    Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), null))
