package applet

import android.content.SharedPreferences
import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val MINUTE = 60_000L
private val minutes = 1..99_999

/** One optional timer for this installation. The account's own limit has a separate notice and setting. */
internal class VisitLimit(private val prefs: SharedPreferences) {
    var enabled by mutableStateOf(prefs.flag("limitReading"))
        private set
    var visit by mutableIntStateOf(prefs.amount("minutesPerVisit", 20).takeIf { it in minutes } ?: 20)
        private set
    var away by mutableIntStateOf(prefs.amount("minutesAway", 180).takeIf { it in minutes } ?: 180)
        private set
    var editing by mutableStateOf(false)
    var resumesAt by mutableLongStateOf(0L)
        private set

    private val allowance get() = visit * MINUTE
    private val rest get() = away * MINUTE
    // The first part counts visible time. Once the visit ends, the break continues even with the app closed.
    private var used = prefs.moment("visitUsed").coerceIn(0L, allowance + rest)
    private var running = prefs.flag("visitRunning")
    private var checkpoint: Long? = null
    private var foreground: CoroutineScope? = null
    private var next: Job? = null

    fun visible(scope: CoroutineScope?) {
        foreground = scope
        if (enabled) update()
    }

    fun save(on: Boolean, visitMinutes: Int, awayMinutes: Int) {
        if (visitMinutes !in minutes || awayMinutes !in minutes) return
        if (enabled) advance()
        // Changing a break applies its new length to the time already spent away.
        used = when {
            !enabled || !on -> 0L
            used >= allowance -> visitMinutes * MINUTE + (used - allowance)
            else -> minOf(used, visitMinutes * MINUTE)
        }
        enabled = on
        visit = visitMinutes
        away = awayMinutes
        editing = false
        schedule()
    }

    private fun update() {
        advance()
        schedule()
    }

    private fun advance() {
        // Only a fresh process needs wall time. Ordinary pauses and clock changes use elapsed time.
        val elapsed = checkpoint?.let { SystemClock.elapsedRealtime() - it }
            ?: (System.currentTimeMillis() - prefs.moment("visitSavedAt").coerceAtLeast(0))
        val delta = elapsed.coerceIn(0L, allowance + rest)
        if (running || used >= allowance) used += delta
        else if (delta >= rest) used = 0
        if (used >= allowance + rest) used = 0
    }

    private fun schedule() {
        next?.cancel()
        val now = SystemClock.elapsedRealtime()
        checkpoint = now
        running = enabled && foreground != null
        if (used >= allowance + rest) used = 0
        val resting = enabled && used >= allowance
        val left = (if (resting) allowance + rest else allowance) - used
        resumesAt = if (resting) now + left else 0
        prefs.edit().putBoolean("limitReading", enabled)
            .putInt("minutesPerVisit", visit).putInt("minutesAway", away)
            .putLong("visitUsed", used).putBoolean("visitRunning", running)
            .putLong("visitSavedAt", System.currentTimeMillis()).apply()
        if (running) next = foreground?.launch {
            delay(left)
            next = null
            update()
        }
    }
}

/** Leave the underlying list, draft or article mounted. Closing the editor during a break returns to the break. */
@Composable
internal fun VisitLimitScreen(limit: VisitLimit, leave: () -> Unit) {
    val resumes = limit.resumesAt
    if (!limit.editing && resumes == 0L) return
    fun back() { if (limit.editing) limit.editing = false else leave() }
    Dialog(::back, DialogProperties(dismissOnClickOutside = false, usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Column(Modifier.fillMaxSize().background(page).safeDrawingPadding()) {
            if (limit.editing) LimitForm(limit, ::back)
            else {
                var remaining by remember(resumes) { mutableLongStateOf(resumes - SystemClock.elapsedRealtime()) }
                LaunchedEffect(resumes) {
                    while (remaining > 0) {
                        delay((remaining - 1) % MINUTE + 1)
                        remaining = resumes - SystemClock.elapsedRealtime()
                    }
                }
                Bar("Hacker News", detail = "On this phone")
                Alone {
                    Empty(Art.ARCH, "Get back to work",
                        "You set a limit of " + plural(limit.visit, "minute") + " in this applet. Stories come back in " + span(remaining) + ".",
                        tone = 4) {
                        Action("Change the limit") { limit.editing = true }
                    }
                }
            }
        }
    }
}

@Composable
private fun ColumnScope.LimitForm(limit: VisitLimit, close: () -> Unit) {
    var enabled by remember { mutableStateOf(limit.enabled) }
    var visit by remember { mutableStateOf(limit.visit.toString()) }
    var away by remember { mutableStateOf(limit.away.toString()) }
    val duration = visit.toIntOrNull()?.takeIf { it in minutes }
    val pause = away.toIntOrNull()?.takeIf { it in minutes }
    Bar("Time limit", detail = "On this phone", back = close, close = true) {
        Action("Save", Modifier.padding(end = 12.dp), tone = Tone.MAIN, enabled = !enabled || duration != null && pause != null) {
            limit.save(enabled, duration ?: limit.visit, pause ?: limit.away)
        }
    }
    Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())) {
        Label("This timer counts time in this applet. It leaves your Hacker News account settings unchanged.",
            15f, Modifier.padding(Gutter), muted)
        Entry("Limit my time", on = enabled) { enabled = !enabled }
        if (enabled) {
            Minutes("Minutes per visit", visit, duration == null, ImeAction.Next) { visit = it }
            Minutes("Minutes away before the next visit", away, pause == null, ImeAction.Done) { away = it }
        }
    }
}

@Composable
private fun Minutes(title: String, text: String, invalid: Boolean, next: ImeAction, change: (String) -> Unit) {
    Field(title, Modifier.padding(horizontal = Gutter, vertical = 10.dp),
        error = if (invalid) "Enter 1 to 99,999 minutes." else "") {
        Input(text, title, Modifier.fillMaxWidth(), error = invalid,
            keyboard = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = next)) {
            if (it.length <= 5 && it.all { digit -> digit in '0'..'9' }) change(it)
        }
    }
}
