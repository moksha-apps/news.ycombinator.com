package applet

import org.json.JSONArray
import org.json.JSONObject
import java.net.URI

private val inlineMarkup = Regex("""https?://[^\s<>]+|\*[^*\n]+\*""")

// Build the same plain text runs as the reader. Never render a draft as HTML.
internal fun previewDraft(text: String): JSONArray {
    val result = JSONArray()
    fun append(text: String, style: String = "", value: Any = true) {
        if (text.isEmpty()) return
        val part = JSONObject().put("text", text)
        if (style.isNotEmpty()) part.put(style, value)
        result.put(part)
    }
    var previous = ""
    for (line in text.lineSequence()) {
        val code = line.startsWith("  ")
        if (previous.isNotEmpty()) append(if (previous == "prose" && !code && line.isNotBlank()) " " else "\n")
        previous = when {
            line.isBlank() -> "blank"
            code -> "code"
            else -> "prose"
        }
        if (code) { append(line.drop(2), "code"); continue }
        var at = 0
        for (match in inlineMarkup.findAll(line)) {
            append(line.substring(at, match.range.first))
            val raw = match.value
            if (raw.startsWith('*')) append(raw.drop(1).dropLast(1), "em")
            else {
                val url = raw.trimEnd('.', ',', '!', '?')
                val valid = runCatching { URI(url).let { it.host != null && it.userInfo == null } }.getOrDefault(false)
                if (valid) append(url, "href", url) else append(url)
                append(raw.drop(url.length))
            }
            at = match.range.last + 1
        }
        append(line.substring(at))
    }
    return result
}

internal fun suggestTitle(url: String): String? {
    val uri = runCatching { URI(url.trim()) }.getOrNull() ?: return null
    if (uri.host == null || uri.userInfo != null || uri.scheme !in setOf("http", "https")) return null
    val slug = uri.path.orEmpty().trimEnd('/').substringAfterLast('/').substringBeforeLast('.')
        .replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()
    return slug.takeIf { it.length in 4..80 && it.any(Char::isLetter) }
        ?.replaceFirstChar { it.titlecase() }
}

internal fun limitTitle(input: String): String =
    if (input.length <= 80) input else input.take(if (input[79].isHighSurrogate()) 79 else 80)
