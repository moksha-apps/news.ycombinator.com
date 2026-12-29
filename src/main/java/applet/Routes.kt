package applet

import android.content.Intent
import org.json.JSONObject

data class Feed(val label: String, val title: String, val path: String)
val feeds = listOf(
    Feed("Top", "Top stories", "/"), Feed("New", "New stories", "/newest"),
    Feed("Best", "Best stories", "/best"), Feed("Ask", "Ask HN", "/ask"),
    Feed("Show", "Show HN", "/show"), Feed("Jobs", "Jobs", "/jobs"),
    Feed("Past", "Past stories", "/front"), Feed("Comments", "Comments", "/newcomments")
)

fun JSONObject.text(name: String): String = if (isNull(name)) "" else optString(name)

// Treat incoming links as public navigation only. Never pass through unknown paths or query parameters.
internal fun publicDestination(intent: Intent): String? {
    if (intent.action != Intent.ACTION_VIEW) return null
    val value = intent.dataString ?: return null
    if (value.length > 256) return null
    val origin = "https://news.ycombinator.com"
    if (!value.startsWith(origin)) return null
    val path = value.removePrefix(origin)
    return when {
        path.matches(Regex("/item[?]id=[1-9][0-9]{0,19}(#[1-9][0-9]{0,19})?")) -> path.substringBefore('#')
        path.matches(Regex("/user[?]id=[A-Za-z0-9_-]{1,64}")) -> path
        else -> null
    }
}

internal fun validUser(name: String) = name.matches(Regex("[A-Za-z0-9_-]{1,64}"))

internal fun nextPage(key: String, url: String?): String {
    val page = runCatching { java.net.URI(url ?: return "") }.getOrNull() ?: return ""
    if (page.scheme != "https" || page.rawAuthority != "news.ycombinator.com" ||
        page.rawPath !in setOf(key.substringBefore('?'), "/news".takeIf { key == "/" })) return ""
    // Without a query it is the first page of the list.
    val query = page.rawQuery ?: return page.rawPath
    if (query.split('&').any { it.substringBefore('=') !in setOf("p", "next", "n", "day", "id", "site", "comments") }) return ""
    return page.rawPath + "?" + query
}

/** Two addresses of the same page of a list have the same name. */
internal fun pageName(path: String): String {
    val route = path.substringBefore('?')
    val query = path.substringAfter('?', "").split('&').filter { it.isNotEmpty() && it != "p=1" }.sorted().joinToString("&")
    return (if (route == "/news") "/" else route) + "?" + query
}

internal data class SharedPost(val url: String, val title: String)

internal fun sharedPost(intent: Intent): SharedPost? {
    if (intent.action != Intent.ACTION_SEND || intent.type != "text/plain") return null
    val text = intent.getStringExtra(Intent.EXTRA_TEXT)?.takeIf { it.length <= 4096 } ?: return null
    val link = text.split(Regex("\\s+")).firstOrNull {
        it.length <= 2048 && runCatching {
            val uri = java.net.URI(it)
            uri.scheme in setOf("http", "https") && uri.host != null && uri.rawUserInfo == null
        }.getOrDefault(false)
    } ?: return null
    val subject = intent.getStringExtra(Intent.EXTRA_SUBJECT)?.take(256)?.trim().orEmpty()
    val title = limitTitle(subject.ifBlank { text.substringBefore(link).trim() }.lineSequence().first())
    return SharedPost(link, title)
}

internal fun articleUri(url: String): java.net.URI? = runCatching { java.net.URI(url) }.getOrNull()?.takeIf {
    url.length <= 2048 && it.scheme in setOf("https", "http") && it.host != null && it.rawUserInfo == null
}

internal fun pdfContext(url: String): String? {
    val uri = articleUri(url) ?: return null
    val name = uri.path.substringAfterLast('/').takeIf { it.endsWith(".pdf", true) } ?: return null
    val page = uri.fragment?.split('&')?.firstOrNull { it.matches(Regex("page=[1-9][0-9]{0,6}")) }
    return name.filterNot { it.isISOControl() }.takeLast(96) + (page?.let { " · Page " + it.substringAfter('=') } ?: "")
}

// The archive receives only public-looking addresses, never fragments, credentials or query tokens.
internal fun archiveLookup(url: String): String? {
    val uri = articleUri(url) ?: return null
    val host = uri.host.lowercase()
    if (uri.rawQuery != null || uri.port != -1 || !host.matches(Regex("[a-z0-9.-]+[.][a-z]{2,}")) ||
        host.endsWith(".local") || host.endsWith(".internal") || host.endsWith(".localhost")) return null
    return "https://web.archive.org/web/*/" + url.substringBefore('#')
}
