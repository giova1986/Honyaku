package eu.kanade.tachiyomi.ui.reader.viewer.webtoon

import android.os.SystemClock
import android.view.Choreographer
import android.view.MotionEvent
import androidx.recyclerview.widget.RecyclerView

/**
 * Scrolls a long strip down on its own at [speed], pausing while the menu is open and while the reader touches the
 * strip, going on a moment after.
 */
class WebtoonAutoScroller(private val recycler: RecyclerView) : Choreographer.FrameCallback {

    /** From 0, off, to [MAX_SPEED]. */
    var speed = 0
        set(value) {
            field = value
            update()
        }

    var menuVisible = false
        set(value) {
            field = value
            update()
        }

    private var touchedAt = 0L
    private var lastFrameNanos = 0L
    private var pending = 0f
    private var running = false

    init {
        recycler.addOnItemTouchListener(
            object : RecyclerView.SimpleOnItemTouchListener() {
                // Not every gesture ends with an event reaching here, so it pauses after the latest one instead
                override fun onInterceptTouchEvent(rv: RecyclerView, e: MotionEvent): Boolean {
                    touchedAt = SystemClock.uptimeMillis()
                    return false
                }
            },
        )
    }

    fun stop() {
        speed = 0
    }

    private fun update() {
        val shouldRun = speed > 0 && !menuVisible
        if (shouldRun == running) return
        running = shouldRun
        val choreographer = Choreographer.getInstance()
        if (running) {
            lastFrameNanos = 0L
            choreographer.postFrameCallback(this)
        } else {
            choreographer.removeFrameCallback(this)
        }
    }

    override fun doFrame(frameTimeNanos: Long) {
        if (!running) return
        val elapsed = if (lastFrameNanos == 0L) 0f else (frameTimeNanos - lastFrameNanos) / 1e9f
        lastFrameNanos = frameTimeNanos
        val touched = SystemClock.uptimeMillis() - touchedAt < RESUME_DELAY_MILLIS
        if (!touched && recycler.scrollState == RecyclerView.SCROLL_STATE_IDLE) {
            // Whole pixels only, so slow speeds keep the remainder for the next frames
            pending += recycler.height * speed * SCREENS_PER_SECOND_PER_STEP * elapsed
            val step = pending.toInt()
            if (step > 0) {
                pending -= step
                recycler.scrollBy(0, step)
            }
        }
        Choreographer.getInstance().postFrameCallback(this)
    }

    companion object {
        const val MAX_SPEED = 10
        private const val SCREENS_PER_SECOND_PER_STEP = 0.025f
        private const val RESUME_DELAY_MILLIS = 1500L
    }
}
