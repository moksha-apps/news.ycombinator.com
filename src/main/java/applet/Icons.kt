package applet

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.dp

// One set of line icons on a 24 by 24 grid with a 1.8 stroke. Filled marks a state that is on.
private val shapes = mapOf(
    "Home" to "M4 11l8-7 8 7v8.5a1 1 0 0 1-1 1h-4.5V14h-5v6.5H5a1 1 0 0 1-1-1z",
    "Search" to "M4.5 11a6.5 6.5 0 1 0 13 0a6.5 6.5 0 1 0 -13 0M20 20l-4.2-4.2",
    "Saved" to "M6.5 4.5h11V20L12 16l-5.5 4z",
    "Me" to "M8.2 8a3.8 3.8 0 1 0 7.6 0a3.8 3.8 0 1 0 -7.6 0M4.5 20c.7-4 3.5-6 7.5-6s6.8 2 7.5 6",
    "Discussion" to "M4 5h16v11.5h-8L7.5 20v-3.5H4z",
    "Post" to "M4 20l1-4L16.5 4.5l3 3L8 19zM14 7l3 3",
    "Add" to "M12 5v14M5 12h14",
    "Remove" to "M5 12h14",
    "Options" to "M4 7h9M17 7h3M4 17h3M11 17h9M13 7a2 2 0 1 0 4 0a2 2 0 1 0 -4 0M7 17a2 2 0 1 0 4 0a2 2 0 1 0 -4 0",
    "Back" to "M19 12H5M11 6l-6 6 6 6",
    "Forward" to "M5 12h14M13 6l6 6-6 6",
    "Next" to "m9 6 6 6-6 6",
    "Previous" to "m15 6-6 6 6 6",
    "Down" to "m6 9 6 6 6-6",
    "Up" to "m6 15 6-6 6 6",
    "Check" to "m5 12.5 4.5 4.5L19 7.5",
    "Close" to "M6 6l12 12M18 6 6 18",
    "Vote" to "M12 4l7 8h-4v7.5H9V12H5z",
    "Downvote" to "M12 20l7-8h-4V4.5H9V12H5z",
    "Share" to "M12 15V4M8 8l4-4 4 4M5 12v6.5A1.5 1.5 0 0 0 6.5 20h11a1.5 1.5 0 0 0 1.5-1.5V12",
    "Copy" to "M9.5 8h9A1.5 1.5 0 0 1 20 9.5v9a1.5 1.5 0 0 1-1.5 1.5h-9A1.5 1.5 0 0 1 8 18.5v-9A1.5 1.5 0 0 1 9.5 8zM16 8V5.5A1.5 1.5 0 0 0 14.5 4h-9A1.5 1.5 0 0 0 4 5.5v9A1.5 1.5 0 0 0 5.5 16H8",
    "Website" to "M13 4h7v7M20 4l-9 9M18 14v6H4V6h6",
    "Link" to "M10 14a4 4 0 0 0 5.7 0l3-3A4 4 0 0 0 13 5.3l-1 1M14 10a4 4 0 0 0-5.7 0l-3 3A4 4 0 0 0 11 18.7l1-1",
    "Globe" to "M4 12a8 8 0 1 0 16 0a8 8 0 1 0 -16 0M4 12h16M12 4c-5 5-5 11 0 16M12 4c5 5 5 11 0 16",
    "Reply" to "M10 7 4.5 12l5.5 5v-3.2c5 0 7.5 1.2 9.5 4.2 0-6-3.5-9-9.5-9z",
    "More" to "M11.4 5.5a0.6 0.6 0 1 0 1.2 0a0.6 0.6 0 1 0 -1.2 0M11.4 12a0.6 0.6 0 1 0 1.2 0a0.6 0.6 0 1 0 -1.2 0M11.4 18.5a0.6 0.6 0 1 0 1.2 0a0.6 0.6 0 1 0 -1.2 0",
    "Menu" to "M4 7h16M4 12h16M4 17h16",
    "Stories" to "M8.5 6H20M8.5 12H20M8.5 18H20M4 6h.01M4 12h.01M4 18h.01",
    "Settings" to "M9 12a3 3 0 1 0 6 0a3 3 0 1 0 -6 0M12 3.5v3M12 17.5v3M3.5 12h3M17.5 12h3M6 6l2.1 2.1M15.9 15.9 18 18M6 18l2.1-2.1M15.9 8.1 18 6",
    "Folder" to "M3.5 7.5A1.5 1.5 0 0 1 5 6h4l2 2h8a1.5 1.5 0 0 1 1.5 1.5v8A1.5 1.5 0 0 1 19 19H5a1.5 1.5 0 0 1-1.5-1.5z",
    "Inbox" to "M4 13l2.5-8h11L20 13v5.5a1 1 0 0 1-1 1H5a1 1 0 0 1-1-1zM4 13h4.5a3.5 3.5 0 0 0 7 0H20",
    "Refresh" to "M19 9a7.5 7.5 0 1 0 .5 5M19.5 4.5V9H15",
    "Info" to "M4 12a8 8 0 1 0 16 0a8 8 0 1 0 -16 0M12 11v5M12 8v.01",
    "Help" to "M4 12a8 8 0 1 0 16 0a8 8 0 1 0 -16 0M9.7 9.7a2.3 2.3 0 1 1 3.3 2.2c-.7.4-1 .8-1 1.6M12 16v.01",
    "Clock" to "M4 12a8 8 0 1 0 16 0a8 8 0 1 0 -16 0M12 7.5V12l3 2",
    "Guide" to "M6 3.5h8l4 4v13H6zM14 3.5v4h4M9 12h6M9 15.5h4",
    "Hide" to "M9.5 5.9A9 9 0 0 1 12 5.5c3.5 0 6.5 2 9 6.5a17 17 0 0 1-2.6 3.5M6 7.5A16 16 0 0 0 3 12c2.5 4.5 5.5 6.5 9 6.5 1.5 0 2.9-.4 4.2-1.1M4 4l16 16",
    "Show" to "M3 12c2.5-4.5 5.5-6.5 9-6.5s6.5 2 9 6.5c-2.5 4.5-5.5 6.5-9 6.5S5.5 16.5 3 12zM9.4 12a2.6 2.6 0 1 0 5.2 0a2.6 2.6 0 1 0 -5.2 0",
    "Flag" to "M6 21V4.5h11l-2 4 2 4H6",
    "Favorite" to "m12 3.8 2.5 5.1 5.6.8-4 4 .9 5.6-5-2.7-5 2.7.9-5.6-4-4 5.6-.8z",
    "Exit" to "M14 5H5v14h9M10 12h10M17 9l3 3-3 3",
    "Enter" to "M8.2 8a3.8 3.8 0 1 0 7.6 0a3.8 3.8 0 1 0 -7.6 0M4.5 20c.7-4 3.5-6 7.5-6s6.8 2 7.5 6",
    "Delete" to "M5 7h14M9.5 7V4.5h5V7M7 7l.8 13h8.4L17 7M10.5 10.5v6M13.5 10.5v6",
    "Edit" to "M4 20l1-4L16.5 4.5l3 3L8 19zM14 7l3 3",
    "Text" to "M5 6h14M12 6v13M9 19h6",
    "Italic" to "M10 5h7M7 19h7M14 5l-4 14",
    "Code" to "M9 7l-5 5 5 5M15 7l5 5-5 5",
    "Calendar" to "M4 6h16v14H4zM4 10.5h16M8.5 3.5V8M15.5 3.5V8",
    "Active" to "M4 16l5-5 4 4 7-8M15 7h5v5",
    "Highlight" to "M12 4l1.8 6.2L20 12l-6.2 1.8L12 20l-1.8-6.2L4 12l6.2-1.8z",
    "News" to "M4 5h13v14H5.5A1.5 1.5 0 0 1 4 17.5zM17 9h3v8.5a1.5 1.5 0 0 1-3 0M7 9h7M7 12.5h7M7 16h4",
    "Chat" to "M4 5h12v9H9l-3 3v-3H4zM18.5 9H20v9h-2v2.5L15 18h-4.5",
    "Job" to "M4 8h16v11.5H4zM9 8V5h6v3M4 13h16",
    "Leader" to "M4 8l4 4 4-6 4 6 4-4-1.5 10.5h-13z",
    "Palette" to "M12 4a8 8 0 1 0 0 16c1.5 0 1.5-1.5 1-2.5s0-2 1.5-2H17a3 3 0 0 0 3-3C20 7.5 16.5 4 12 4zM8 11v.01M11 8v.01M15 8.5v.01",
    "Sort" to "M7 5v14M4 16l3 3 3-3M13 7h7M13 12h5M13 17h3",
    "Filter" to "M4 7h16M7 12h10M10 17h4",
    "Tune" to "M4 7h9M17 7h3M4 17h3M11 17h9M13 7a2 2 0 1 0 4 0a2 2 0 1 0 -4 0M7 17a2 2 0 1 0 4 0a2 2 0 1 0 -4 0",
    "Mute" to "M4 10v4h3.5L12 18V6L7.5 10zM15.5 10l4 4M19.5 10l-4 4",
    "Alerts" to "M6 16.5V11a6 6 0 0 1 12 0v5.5l1.5 1.5h-15zM10 20.5h4",
    "Quiet" to "M6 16.5V11c0-1.3.4-2.4 1-3.4M9.5 5.5A6 6 0 0 1 18 11v4M4.5 18H17M10 20.5h4M4 4l16 16",
    "Lock" to "M6 11h12v9H6zM8.5 11V8a3.5 3.5 0 0 1 7 0v3",
    "Warning" to "M12 4.5 21 19.5H3zM12 10v4.5M12 17v.01",
    "Offline" to "M4 4l16 16M7.5 12.5a6.5 6.5 0 0 1 3-1.7M4.5 9.5a11 11 0 0 1 3.8-2.3M12 7a11 11 0 0 1 7.5 2.5M15.5 11.8l1 .7M12 17.5v.01",
    "Archive" to "M4 5h16v4H4zM5.5 9v10.5h13V9M10 13h4",
    "Full" to "M4 9V4h5M15 4h5v5M20 15v5h-5M9 20H4v-5",
    "Parent" to "M12 3v6M9 6l3 3 3-3M12 21v-6M9 18l3-3 3 3M4 12h16",
    "Drag" to "M5 9.5h14M5 14.5h14",
    "Merge" to "M6 4v5c0 3 6 3 6 6v5M18 4v5c0 3-6 3-6 6",
    "Import" to "M12 4v11M8 11l4 4 4-4M5 19.5h14",
    "Export" to "M12 20V9M8 13l4-4 4 4M5 4.5h14",
    "Device" to "M6 4h12v16H6zM9.2 14.5a2.8 2.8 0 1 0 5.6 0a2.8 2.8 0 1 0 -5.6 0M12 8v.01",
    "Mail" to "M4 6.5h16v11.5H4zM4 7l8 6 8-6",
    "Key" to "M4.5 15a3.5 3.5 0 1 0 7 0a3.5 3.5 0 1 0 -7 0M10.5 12.5 19 4M15 8l3 3",
)

/** The outlines read so far. A list shows the same few icons in every row. */
private val paths = java.util.concurrent.ConcurrentHashMap<String, Path>()
private val outline = Stroke(1.8f, cap = StrokeCap.Round, join = StrokeJoin.Round)

@Composable
fun Symbol(name: String, color: Color, size: Int = 20, filled: Boolean = false) {
    val path = paths.getOrPut(name) { PathParser().parsePathString(shapes.getValue(name)).toPath() }
    Canvas(Modifier.size(size.dp)) {
        scale(this.size.width / 24f, Offset.Zero) {
            if (filled) drawPath(path, color)
            drawPath(path, color, style = outline)
        }
    }
}
