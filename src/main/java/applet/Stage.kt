package applet

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Picture
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import computer.nirvana.moksha.client.PageMove

/**
 * Holds the live screens and turns between pages. The page being left is a picture that fades while
 * it recedes, and the live page comes in from the other side. Going back runs the same move in reverse,
 * and a back gesture pulls the page away from the picture of the one beneath it.
 */
internal class Stage(context: Context) : FrameLayout(context) {
    val live = FrameLayout(context)
    /** Hears when a turn starts and when it is over, so the pages can leave until then what need not happen meanwhile. */
    var turning: (Boolean) -> Unit = {}
    private val beneath = Print(context)
    private val leaving = Print(context)
    private val trail = ArrayDeque<Picture>()
    private var running: ValueAnimator? = null
    /** Whether the page on screen may say something about the person who reads it. */
    var personal: () -> Boolean = { true }
    /** The live page was told to drop what it said about the person, and has not drawn that yet. */
    private var behind = false
    private var pull = 0f
    /** A gesture was let go, and the page it moved is on its way back to its place. */
    private var settling = false
    private val calm = PathInterpolator(.2f, 0f, 0f, 1f)
    private val away = PathInterpolator(.3f, 0f, 1f, 1f)
    private val direction get() = if (layoutDirection == LAYOUT_DIRECTION_RTL) -1 else 1
    private val travel get() = width * .09f * direction

    init {
        for (view in listOf(beneath, live, leaving)) addView(view, LayoutParams(-1, -1))
    }

    fun turn(move: PageMove, showing: View) {
        // Where a gesture has the page by now, or still has it on the way back. A turn that is over begins at rest.
        val from = if (settling || running == null) live.translationX else 0f
        val pulled = if (move == PageMove.BACK) pull else 0f
        finish()
        pull = 0f
        if (width == 0 || height == 0 || showing.width == 0 || showing.height == 0) return rest()
        // Drawn for the screen first, so nothing on it is still waiting to be drawn when the public one is written down.
        var picture = picture(showing)
        val public = if (behind || move == PageMove.FORWARD && personal()) picture(showing, true) else picture
        if (behind) picture = public
        when (move) {
            PageMove.FORWARD -> {
                trail.addLast(public)
                if (trail.size > 6) trail.removeFirst()
            }
            PageMove.BACK -> trail.removeLastOrNull()
            PageMove.SWAP -> trail.clear()
        }
        beneath.picture = null
        if (!ValueAnimator.areAnimatorsEnabled()) { live.translationX = 0f; return }
        leaving.picture = picture
        val side = when (move) { PageMove.FORWARD -> 1f; PageMove.BACK -> -1f; PageMove.SWAP -> 0f }
        leaving.translationX = from
        leaving.alpha = 1f
        val start = if (pulled > 0) -travel * (1 - pulled) else travel * side
        live.translationX = start
        val animator = ValueAnimator.ofFloat(0f, 1f)
        running = animator
        turning(true)
        // Under the picture of the last page, a screen reader would act on a page nobody has seen yet.
        live.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        animator.interpolator = null
        animator.duration = when (move) {
            PageMove.FORWARD -> Motion.PAGE
            PageMove.BACK -> Motion.PAGE_OUT
            PageMove.SWAP -> Motion.QUICK
        }.toLong()
        animator.addUpdateListener {
            val t = it.animatedValue as Float
            live.translationX = start * (1 - calm.getInterpolation(t))
            leaving.translationX = from + (-travel * side - from) * calm.getInterpolation(t)
            // The old page is gone by the middle, so two texts never sit on each other for long.
            leaving.alpha = 1 - away.getInterpolation((t / .6f).coerceAtMost(1f))
        }
        animator.addListener(object : android.animation.AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: android.animation.Animator) {
                if (running === animator) rest()
            }
        })
        // The next page draws its first frame under the picture before anything moves.
        postOnAnimation { postOnAnimation { if (running === animator) animator.start() } }
    }

    /** Follows a back gesture. Returns false when there is no page beneath to show. */
    fun pull(progress: Float): Boolean {
        val page = trail.lastOrNull() ?: return false
        if (!ValueAnimator.areAnimatorsEnabled()) return false
        // A new gesture may start while the last one still settles.
        if (pull == 0f || running != null) {
            finish()
            beneath.picture = page
        }
        pull = progress.coerceIn(.001f, 1f)
        live.translationX = width * .22f * pull * direction
        beneath.translationX = -travel * (1 - pull)
        beneath.alpha = .5f + .5f * pull
        return true
    }

    /** The gesture was let go before it counted. */
    fun release() {
        if (pull == 0f) return
        val animator = ValueAnimator.ofFloat(pull, 0f).setDuration(Motion.QUICK.toLong())
        running = animator
        settling = true
        animator.interpolator = calm
        animator.addUpdateListener {
            val t = it.animatedValue as Float
            pull = t
            live.translationX = width * .22f * t * direction
            beneath.translationX = -travel * (1 - t)
        }
        animator.addListener(object : android.animation.AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: android.animation.Animator) {
                if (running === animator) { settling = false; pull = 0f; rest() }
            }
        })
        animator.start()
    }

    /** Drops every picture at once, also in the middle of a turn or a gesture. They may belong to another account. */
    fun forget() {
        trail.clear()
        finish()
        pull = 0f
        rest()
    }

    /**
     * Takes every picture off the screen. The live page goes on moving. The trail holds only what anyone may see, and
     * waits for the same account.
     */
    fun conceal() {
        behind = true
        postOnAnimation { postOnAnimation { behind = false } }
        leaving.picture = null
        beneath.picture = null
    }

    private fun finish() {
        val animator = running ?: return
        running = null
        if (settling) { settling = false; pull = 0f }
        animator.cancel()
        rest()
    }

    private fun rest() {
        running = null
        live.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_AUTO
        live.translationX = 0f
        leaving.picture = null
        beneath.picture = null
        turning(false)
    }

    /** Only the drawing steps are written down here. Nothing is painted until the page is shown. */
    private fun picture(view: View, public: Boolean = false) = Picture().apply {
        picturing = public
        try { view.draw(beginRecording(view.width, view.height)) } finally { picturing = false }
        endRecording()
    }

    /** Shows a picture of a page. It is painted once, and then only moved and faded. */
    private class Print(context: Context) : View(context) {
        var picture: Picture? = null
            set(value) {
                if (field === value) return
                field = value
                setLayerType(if (value == null) LAYER_TYPE_NONE else LAYER_TYPE_HARDWARE, null)
                visibility = if (value == null) GONE else VISIBLE
                invalidate()
            }
        init { visibility = GONE }
        override fun onDraw(canvas: Canvas) { picture?.let(canvas::drawPicture) }
    }

    /** Letters still reach a field that opened with the page. No other key acts on what is not there to see yet. */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (running == null || event.keyCode == KeyEvent.KEYCODE_BACK || event.isSystem) return super.dispatchKeyEvent(event)
        val written = event.isPrintingKey || event.keyCode == KeyEvent.KEYCODE_SPACE || event.keyCode == KeyEvent.KEYCODE_DEL
        return !(written && findFocus()?.onCheckIsTextEditor() == true) || super.dispatchKeyEvent(event)
    }
    override fun onInterceptTouchEvent(event: MotionEvent) = running != null || super.onInterceptTouchEvent(event)
    override fun onTouchEvent(event: MotionEvent) = running != null || super.onTouchEvent(event)
}
