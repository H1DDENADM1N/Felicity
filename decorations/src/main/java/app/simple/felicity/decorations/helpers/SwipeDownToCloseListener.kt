package app.simple.felicity.decorations.helpers

import android.annotation.SuppressLint
import android.view.MotionEvent
import android.view.View
import androidx.fragment.app.Fragment

/**
 * Pure transform rules for the swipe-down gesture, kept separate from [View] so they
 * can be regression-tested on the JVM.
 */
internal object SwipeDownTransform {

    /**
     * Translation for a drag of [deltaY]. Only downward movement is honoured.
     *
     * The fragment root must keep its full size: scaling it exposes the container
     * underneath along all four edges, and the anti-aliased boundary shows up as a
     * thin bright hairline once the home screen has been restored behind the player.
     */
    fun translationY(deltaY: Float): Float = if (deltaY > 0f) deltaY else 0f

    /** The root scale is deliberately pinned to identity; see [translationY]. */
    const val SCALE = 1f
}

class SwipeDownToCloseListener(
        private val fragment: Fragment,
        private val view: View
) : View.OnTouchListener {

    private var initialY = 0f
    private val dismissThreshold = 100f // How far down they need to swipe
    private var isDragging = false

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouch(v: View, event: MotionEvent): Boolean {
        when (event.action) {
            MotionEvent.ACTION_DOWN -> {
                // A new gesture wins over an in-flight snap-back. Without cancelling it,
                // the old animator keeps writing translationY and fights the drag.
                view.animate().cancel()
                resetTransform()
                initialY = event.rawY
                isDragging = true
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (!isDragging) return false
                val deltaY = event.rawY - initialY

                // Only allow swiping downwards. Never scale the fragment root here:
                // shrinking a full-screen view leaves the parent visible along all four
                // edges, and the anti-aliased boundary shows up as a thin bright hairline
                // once the home screen has been restored underneath (the pop is committed
                // before the slide-out). Any sideways drift of the finger used to move the
                // album-art pager as well, making that seam flash along the left/right edge.
                view.translationY = SwipeDownTransform.translationY(deltaY)
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                isDragging = false
                val deltaY = event.rawY - initialY

                if (deltaY > dismissThreshold) {
                    // Threshold met: commit the pop first so the screen underneath is restored
                    // and laid out while this one slides away. Popping afterwards leaves the
                    // window empty for the whole exit animation, because the restored screen
                    // does not exist yet when the player is already off screen.
                    fragment.parentFragmentManager.popBackStack()
                    view.animate()
                        .translationY(view.height.toFloat())
                        .setDuration(200)
                        .start()
                } else {
                    // Threshold not met: Snap back to original position
                    view.animate()
                        .translationY(0f)
                        .scaleX(SwipeDownTransform.SCALE)
                        .scaleY(SwipeDownTransform.SCALE)
                        .setDuration(200)
                        .start()
                }
                return true
            }
        }
        return false
    }

    /**
     * Restores the root to a full-screen, axis-aligned state.
     *
     * The dismiss gesture only ever moves the view vertically; any leftover scale or
     * horizontal translation would expose the container behind the player and produce
     * the bright edge seam this listener used to have.
     */
    private fun resetTransform() {
        view.scaleX = SwipeDownTransform.SCALE
        view.scaleY = SwipeDownTransform.SCALE
        view.translationX = 0f
    }

    fun passOnTouchEvent(event: MotionEvent): Boolean {
        return onTouch(view, event)
    }

    /**
     * Passes a continuous [MotionEvent.ACTION_MOVE] event that originates from a child view's
     * vertical-drag delegate (e.g. [app.simple.felicity.decorations.pager.FelicityPager]).
     *
     * Because [MotionEvent.ACTION_DOWN] is consumed by the child, this listener never receives
     * it directly. This method bootstraps [initialY] and [isDragging] on the first call so
     * that subsequent move events are processed correctly.
     *
     * @param event            The current [MotionEvent.ACTION_MOVE] event.
     * @param gestureStartRawY The raw screen Y coordinate at which the drag gesture began.
     *                         Pass `event.rawY - totalDeltaY` when calling from an
     *                         [app.simple.felicity.decorations.pager.FelicityPager.OnVerticalDragListener].
     */
    fun passExternalDrag(event: MotionEvent, gestureStartRawY: Float) {
        if (!isDragging) {
            // The pager consumed ACTION_DOWN, so cancel any in-flight snap-back ourselves
            // before bootstrapping this externally driven gesture.
            view.animate().cancel()
            resetTransform()
            initialY = gestureStartRawY
            isDragging = true
        }
        onTouch(view, event)
    }

    /**
     * Finalizes an externally-driven drag gesture, applying the same dismiss-or-snap-back
     * logic that would normally be triggered by [MotionEvent.ACTION_UP].
     *
     * Call this from
     * [app.simple.felicity.decorations.pager.FelicityPager.OnVerticalDragListener.onVerticalDragEnd]
     * so that releasing the finger over the pager region correctly closes or restores the fragment.
     *
     * @param finalRawY The **raw screen** Y coordinate at the moment the finger was lifted.
     *                  Do not reconstruct it from the pager's local delta: once the root is
     *                  translated the two coordinate spaces differ, which would inflate the
     *                  delta and trigger a dismiss the user did not ask for.
     */
    fun endExternalDrag(finalRawY: Float) {
        isDragging = false
        val deltaY = finalRawY - initialY

        if (deltaY > dismissThreshold) {
            // See onTouch(ACTION_UP): pop before animating so the restored screen is already
            // there while this one slides away.
            fragment.parentFragmentManager.popBackStack()
            view.animate()
                .translationY(view.height.toFloat())
                .setDuration(200)
                .start()
        } else {
            view.animate()
                .translationY(0f)
                .scaleX(1f)
                .scaleY(1f)
                .setDuration(200)
                .start()
        }
    }
}