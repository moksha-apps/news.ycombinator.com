package applet

import android.os.Bundle
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.statusBarsPadding
import android.content.Intent
import android.widget.FrameLayout
import android.view.View
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.activity.SystemBarStyle
import androidx.activity.OnBackPressedCallback
import androidx.compose.runtime.*
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.graphics.toArgb
import computer.nirvana.moksha.runtime.DebugControls
import computer.nirvana.moksha.sdk.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first

open class MainActivity : ComponentActivity() {
    protected open val configurationHash: String get() = Bindings.CONFIG
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var session: Session? = null
    internal val files = LibraryPicker(this)
    private val drafts by lazy { androidx.lifecycle.ViewModelProvider(this)[DraftStore::class.java] }
    internal val reader by lazy { Reader(drafts, packageName) }
    private val settings by lazy { Appearance(getSharedPreferences("appearance", MODE_PRIVATE)) }
    private var started = false
    private var foreground: Job? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val restored = savedInstanceState?.getBundle("reader")
        files.recall(savedInstanceState?.getBundle("files"))
        reader.articlePanel = { story, leave -> ArticlePanel(this, reader, settings, story, leave) }
        reader.articleTextSize = { when (settings.size) { "Small" -> 18; "Large" -> 24; else -> 20 } }
        reader.activityChecks = ActivityChecks(reader, applicationContext)
        reader.siteLists = SiteLists(reader, getSharedPreferences("site-lists", MODE_PRIVATE))
        reader.preferences = Reading(getSharedPreferences("reading", MODE_PRIVATE))
        reader.browse = { link ->
            val intent = Intent(Intent.ACTION_VIEW, android.net.Uri.parse(link)).addCategory(Intent.CATEGORY_BROWSABLE)
            try { startActivity(intent) } catch (_: android.content.ActivityNotFoundException) {
                reader.notice = "No browser available."
            }
        }
        reader.searchDefault = searchDefaults()
        if (restored != null) reader.restore(restored)
        else {
            reader.search = reader.searchDefault
            reader.home = settings.openingList
            sharedPost(intent)?.let(::offerShare)
            val destination = publicDestination(intent)
            val start = destination ?: reader.home
            if (start != "/") reader.startAt(start)
            if (destination != null) intent.data?.fragment?.let(reader::seekComment)
        }
        // An update, or a link from another app, goes straight to what the person came for.
        reader.onWelcomed = { settings.welcomed = true }
        reader.welcoming = !settings.welcomed && intent.action == Intent.ACTION_MAIN &&
            packageManager.getPackageInfo(packageName, 0).run { firstInstallTime == lastUpdateTime }
        val palette = settings.palette
        val background = palette.paper.toArgb()
        val bars = if (palette.dark) SystemBarStyle.dark(0) else SystemBarStyle.light(0, 0)
        enableEdgeToEdge(bars, bars)
        window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(background))
        DebugControls.install(this)
        val root = Stage(this).apply { setBackgroundColor(background) }
        setContentView(root)
        val primary = FrameLayout(this)
        val search = FrameLayout(this).apply { visibility = View.INVISIBLE }
        root.live.addView(primary)
        root.live.addView(search)
        fun screen(searching: Boolean) = ComposeView(this).apply {
            // An opaque host lets the browser skip drawing behind the active screen.
            setBackgroundColor(background)
            setContent {
                if (searching == (reader.searching && !reader.lent)) {
                    val paper = settings.palette.paper.toArgb()
                    SideEffect { setBackgroundColor(paper) }
                    ThemedNews(reader, settings)
                }
            }
        }
        val view = screen(false)
        // Show the screen's shape while the session opens. Nothing in it reacts until then.
        startingUp = restored == null
        if (restored == null) {
            view.setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            view.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            primary.descendantFocusability = FrameLayout.FOCUS_BLOCK_DESCENDANTS
            primary.addView(view)
            primary.addView(View(this).apply { isClickable = true })
        }
        val startupSettings = ComposeView(this).apply {
            setContent {
                Themed(palette) {
                    androidx.compose.foundation.layout.Box(
                        androidx.compose.ui.Modifier.fillMaxWidth().statusBarsPadding(),
                        contentAlignment = androidx.compose.ui.Alignment.TopEnd
                    ) { BrowserSettingsButton() }
                }
            }
        }
        root.addView(startupSettings, FrameLayout.LayoutParams(-1, -2))
        var results: View? = null
        reader.turn = { move -> root.turn(move, results?.takeIf { reader.searching && !reader.lent } ?: view) }
        root.turning = { reader.turning = it }
        root.personal = { reader.account.isNotEmpty() }
        reader.forgetPages = root::forget
        reader.hidePages = root::conceal
        turned = root::forget
        reader.backAgain = { onBackPressedDispatcher.onBackPressed() }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            private var closing = false
            override fun handleOnBackProgressed(backEvent: androidx.activity.BackEventCompat) {
                if (reader.canPeel) root.pull(backEvent.progress)
            }
            override fun handleOnBackCancelled() = root.release()
            override fun handleOnBackPressed() {
                val stays = closing || reader.back()
                // Back may have closed a menu or the keyboard, so nothing took over the page the gesture moved.
                root.release()
                if (stays) return
                closing = true
                scope.launch {
                    val progress = launch {
                        delay(250)
                        android.widget.Toast.makeText(this@MainActivity, "Saving draft…", android.widget.Toast.LENGTH_SHORT).show()
                    }
                    val saved = try { drafts.flush() } finally { progress.cancel() }
                    if (saved) finish()
                    else if (!isDestroyed && !isFinishing) {
                        android.app.AlertDialog.Builder(this@MainActivity)
                            .setMessage("A draft has unsaved changes. Leaving now will lose them.")
                            .setNegativeButton("Stay", null)
                            .setOnDismissListener { closing = false }
                            .setPositiveButton("Leave anyway") { _, _ -> finish() }
                            .show()
                    }
                }
            }
        })
        scope.launch {
            try {
                val opened = Session.open(this@MainActivity, configurationHash, Bindings.MODULE)
                session = opened
                drafts.bind(opened, scope)
                primary.removeAllViews()
                primary.descendantFocusability = FrameLayout.FOCUS_BEFORE_DESCENDANTS
                view.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
                opened.mount("primary", primary, view, background) {
                    if (!reader.searching) reader.failure = "Couldn’t read the website"
                }
                reader.raise = { searching ->
                    // Keep the covered primary browser eligible for account checks.
                    // The opaque search layer is above it and owns accessibility focus.
                    primary.importantForAccessibility = if (searching) View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
                        else View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
                    search.visibility = if (searching) View.VISIBLE else View.INVISIBLE
                }
                reader.mountArchive = {
                    if (search.childCount == 0) {
                        opened.mount("search", search, screen(true).also { results = it }, background) {
                            if (reader.searching) reader.failure = "Couldn’t read search results"
                        }
                    }
                }
                reader.surface = { searching ->
                    if (searching) reader.mountArchive()
                    reader.raise(searching)
                }
                root.removeView(startupSettings)
                resumeReader()
                opened.failure.collect { error ->
                    if (error != null && !isDestroyed) {
                        reader.turn = {}
                        reader.detach()
                        foreground?.cancel()
                        root.post {
                            if (!isDestroyed && session === opened) {
                                root.removeAllViews()
                                view.disposeComposition()
                                root.addView(ComposeView(this@MainActivity).apply {
                                    setContent {
                                        Themed(settings.palette) { Recovery(error.code.name) { recreate() } }
                                    }
                                })
                            }
                        }
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (!isDestroyed) {
                    root.removeAllViews()
                    view.disposeComposition()
                    root.addView(ComposeView(this@MainActivity).apply {
                        setContent { Themed(settings.palette) { Recovery("Startup failed") { recreate() } } }
                    })
                }
            }
        }
    }

    private var turned: () -> Unit = {}

    /** The site's page stays as it is when the phone is turned, with what was typed there. Pictures of pages do not fit any more. */
    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        turned()
    }

    private var incoming: Job? = null

    /** A sheet can come up a moment after the press that asked for it. Whatever is touched here in between counts too. */
    override fun dispatchTouchEvent(event: android.view.MotionEvent): Boolean {
        if (event.actionMasked == android.view.MotionEvent.ACTION_DOWN || event.actionMasked == android.view.MotionEvent.ACTION_POINTER_DOWN) landed()
        return super.dispatchTouchEvent(event)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        sharedPost(intent)?.let { offerShare(it); return }
        val destination = publicDestination(intent) ?: return
        val fragment = intent.data?.fragment
        if (limited()) {
            android.widget.Toast.makeText(this, "Finish the break or close Time limit before opening a link.",
                android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        incoming?.cancel()
        incoming = scope.launch {
            snapshotFlow { reader.foreground() }.first { it != null }
            val source = reader.path
            val foreground = reader.foreground()
            fun ready() = foreground === reader.foreground() && reader.path == source && !limited() && reader.canFollowLink()
            if (ready() && drafts.flush() && ready() && reader.closePublisher() && ready()) {
                if (source != destination) reader.followLink(destination)
                fragment?.let(reader::seekComment)
            } else if (!isFinishing && !isDestroyed) {
                android.widget.Toast.makeText(this@MainActivity, "Finish the current edit or action before opening this link.",
                    android.widget.Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun limited() = reader.siteBreak || settings.limit.resumesAt != 0L || settings.limit.editing

    /** Hold only the parsed suggestion in memory. The reader still decides what to do with it. */
    private fun offerShare(shared: SharedPost) {
        incoming?.cancel()
        incoming = scope.launch {
            fun ready() = reader.canOfferShare && !limited()
            snapshotFlow { ready() }.first { it }
            val source = reader.path
            if (reader.closePublisher() && reader.path == source) {
                snapshotFlow { ready() }.first { it }
                if (reader.path == source) {
                    reader.sharedPost = shared
                    return@launch
                }
            }
            if (!isFinishing && !isDestroyed) android.widget.Toast.makeText(this@MainActivity,
                "Close the current page and share the link again.", android.widget.Toast.LENGTH_LONG).show()
        }
    }

    private fun resumeReader() {
        val client = session ?: return
        // A failed session shows Recovery. Attaching it again would let Back wait on a closed website.
        if (!started || foreground != null || client.failure.value != null) return
        foreground = scope.launch {
            reader.attach(client, this)
            awaitCancellation()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBundle("reader", reader.snapshot())
        outState.putBundle("files", files.snapshot())
        super.onSaveInstanceState(outState)
    }

    override fun onStart() {
        super.onStart()
        settings.limit.visible(scope)
        started = true
        resumeReader()
    }

    override fun onStop() {
        started = false
        settings.limit.visible(null)
        foreground?.cancel()
        foreground = null
        reader.detach()
        super.onStop()
    }

    override fun onDestroy() {
        drafts.unbind()
        scope.cancel()
        reader.close()
        session?.close()
        super.onDestroy()
    }
}
