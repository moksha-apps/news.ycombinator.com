package applet

import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.util.UUID

// The times a story was posted before, by its link or by its title.

internal class EarlierPosts(val id: String, val title: String, val link: String) {
    /** Null until the archive has answered. */
    var rows by mutableStateOf<List<JSONObject>?>(null)
    var failed by mutableStateOf(false)

    suspend fun look(reader: Reader) {
        failed = false
        val answers = try {
            coroutineScope {
                val byLink = async { if (link.isEmpty()) emptyList() else reader.postsLike(link) { sameLink(link, it.text("articleUrl")) } }
                val byTitle = async { reader.postsLike(title) { it.text("title").trim().equals(title, ignoreCase = true) } }
                listOf(byLink.await(), byTitle.await())
            }
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { listOf(null) }
        // Half an answer could read as "never posted before", so both have to arrive.
        if (answers.any { it == null }) failed = true
        else rows = answers.flatMap { it.orEmpty() }.distinctBy { it.text("id") }.filter { it.text("id") != id }
            .sortedByDescending { it.optLong("publishedAt") }
    }
}

/** Stories in the archive that match, or null when it did not answer. */
internal suspend fun Reader.postsLike(words: String, matches: (JSONObject) -> Boolean): List<JSONObject>? {
    // The title of a post can be a draft of whoever is here, so the question goes out only while they are.
    val owner = withTimeoutOrNull(15000) { snapshotFlow { searcher }.first { it != null } } ?: return null
    mountArchive()
    return archivePage(Search(words.take(200), prefix = false, size = 50, body = false, usernames = false, typo = false),
        UUID.randomUUID().toString()) { searcher == owner }?.filter(matches)
}

internal fun Reader.openEarlier(story: JSONObject) {
    val id = story.text("id")
    if (earlier?.id != id) earlier = EarlierPosts(id, story.text("title").trim(), story.text("articleUrl").takeIf { articleUri(it) != null }.orEmpty())
    open("@earlier:$id")
}

@Composable
internal fun EarlierDiscussions(reader: Reader, end: Dp) {
    val id = reader.path.substringAfter(':')
    // Another thread's list may have taken its place meanwhile, or the applet was closed.
    val posts = reader.earlier?.takeIf { it.id == id } ?: return Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Middle {
            Empty(Art.STILL, "This list was closed", "Open it again from the story’s menu.") {
                Action("Open the story", tone = Tone.MAIN) { reader.item(id) }
            }
        }
    }
    var attempt by remember(posts) { mutableIntStateOf(0) }
    LaunchedEffect(posts, attempt) { if (posts.rows == null) posts.look(reader) }
    val rows = posts.rows
    when {
        rows == null && posts.failed -> Empty(Art.ORBIT, "The archive didn’t answer", "Earlier discussions come from the search archive at Algolia.") {
            Action("Try again", tone = Tone.MAIN) { posts.failed = false; attempt++ }
        }
        rows == null -> Loading { repeat(4) { StoryBones(it) } }
        rows.isEmpty() -> Empty(Art.STILL, "No earlier discussions", "Nobody has posted this link or this title before.")
        else -> LazyColumn(Modifier.fillMaxSize().background(page), reader.scroll, contentPadding = PaddingValues(bottom = end + 16.dp)) {
            items(rows, { it.text("id") }) { Story(it, reader) }
        }
    }
}
