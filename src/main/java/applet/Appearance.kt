package applet

import android.content.SharedPreferences
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density

// Moksha's own cream-and-wine reading theme: the warm orange is reserved for the upvote alone.
private val moksha = Palette(false, 0xffffffff, 0xfffbf7ef, 0xfff1e8da, 0xff1e1419, 0xff65585e, 0x1f3c1828, 0xff5e1a14, 0xffb4491f,
    placeholder = 0xffe9e1d1, warning = 0xffa0322f, eyebrow = 0xffa0322f, mark = 0xffecc6a0, sheet = 0xffffffff)
// Classic Light reads like Hacker News on paper: warm off-white, near-black text, one burnt orange
// standing in for the site's own, used for both the main action and the vote.
private val light = Palette(false, 0xfff6f6ef, 0xffffffff, 0xffeceae1, 0xff1b1a17, 0xff6b6760, 0x14000000, 0xffc2410c)
// Classic Dark keeps that single orange on a neutral near-black, lifted bars over darker content.
private val black = Palette(true, 0xff1b1b1d, 0xff121214, 0xff2a2a2e, 0xfff3f3f1, 0xff9b968d, 0x1fffffff, 0xfffb8b3c)
internal val themes = linkedMapOf("Moksha theme" to moksha, "Classic Light" to light, "Classic Dark" to black)
internal val readingScale = staticCompositionLocalOf { 1f }
class Appearance(private val prefs: SharedPreferences) {
    internal val limit = VisitLimit(prefs)
    var theme by mutableStateOf(when (val saved = prefs.text("theme")) {
        "Light" -> "Classic Light"
        "Lights out", "Dimmed" -> "Classic Dark"
        else -> saved?.takeIf { it in themes } ?: "Moksha theme"
    })
    var openingList by mutableStateOf(prefs.text("openingList")?.takeIf { path -> path == "@saved" || feeds.any { it.path == path } } ?: "/")
    var size by mutableStateOf(prefs.text("size") ?: "Default")
    /** The chosen size also holds for titles, menus and buttons. */
    var everywhere by mutableStateOf(prefs.flag("sizeEverywhere"))
    /** The first page was answered. */
    var welcomed: Boolean
        get() = prefs.flag("welcomed")
        set(value) = prefs.edit().putBoolean("welcomed", value).apply()
    fun persist() {
        prefs.edit().putString("theme", theme).putString("openingList", openingList).putString("size", size)
            .putBoolean("sizeEverywhere", everywhere).apply()
    }
    internal val palette get() = themes.getValue(theme)
}

@Composable
internal fun ComponentActivity.ThemedNews(reader: Reader, settings: Appearance) {
    val palette = settings.palette
    LaunchedEffect(palette) {
        val bars = if (palette.dark) SystemBarStyle.dark(0) else SystemBarStyle.light(0, 0)
        enableEdgeToEdge(bars, bars)
    }
    SideEffect { reader.look = palette }
    NewsStyle(settings) {
        News(reader, settings)
        VisitLimitScreen(settings.limit) { moveTaskToBack(true) }
    }
}

@Composable
internal fun NewsStyle(settings: Appearance, content: @Composable () -> Unit) {
    val scale = when (settings.size) { "Large" -> 1.2f; "Small" -> 0.9f; else -> 1f }
    val density = LocalDensity.current
    Themed(settings.palette) {
        CompositionLocalProvider(readingScale provides if (settings.everywhere) 1f else scale,
            LocalDensity provides if (settings.everywhere) Density(density.density, density.fontScale * scale) else density, content = content)
    }
}
