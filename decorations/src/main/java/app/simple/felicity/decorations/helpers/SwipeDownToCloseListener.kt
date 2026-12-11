package app.simple.felicity.decorations.helpers

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.view.MotionEvent
import android.view.View
import androidx.fragment.app.Fragment
import androidx.interpolator.view.animation.FastOutSlowInInterpolator
import kotlin.math.roundToInt

/**
 * Pure transform rules for the swipe-down gesture, kept separate from [View] so they
 * can be regression-tested on the JVM.
 */
internal object SwipeDownTransform {

    /**
     * Translation for a drag of [deltaY]. Only downward movement is honoured, and the
     * result is snapped to whole device pixels.
     *
     * The fragment root must keep its full size: scaling it exposes the container
     * underneath along all four edges, and the anti-aliased boundary shows up as a
     * thin bright hairline once the home screen has been restored behind the player.
     *
     * Snapping matters just as much. Motion events report fractional coordinates, so the
     * drag used to place the player on a half pixel. Any view in the subtree that renders
     * through an offscreen layer — notably the album-art pager's directional fade, which
     * is `saveLayer` + a `DST_IN` gradient mask in Faded mode — is then composited at a
     * sub-pixel offset, and the outermost scanline of that layer escapes the mask. Over a
     * bright cover it reads as a one-pixel light line that flickers with the finger and
     * vanishes the moment the drag stops (integer offset again).
     *
     * @param deltaY finger travel since the gesture started, in pixels
     * @return whole-pixel downward translation, or `0` for an upward drag
     */
    fun translationY(deltaY: Float): Float = if (deltaY > 0f) snap(deltaY) else 0f

    /**
     * Rounds [value] to the nearest whole device pixel so a view — and every offscreen
     * layer inside it — is always composited pixel-aligned.
     */
    fun snap(value: Float): Float = value.roundToInt().toFloat()

    /** The root scale is deliberately pinned to identity; see [translationY]. */
    const val SCALE = 1f

    /** Duration of the snap-back / slide-out animation, in milliseconds. */
    const val SETTLE_DURATION_MS = 200L
}

class SwipeDownToCloseListener(
        private val fragment: Fragment,
        private val view: View
) : View.OnTouchListener {

    private var initialY = 0f
    private val dismissThreshold = 100f // How far down they need to swipe
    private var isDragging = false

    /**
     * Drives the snap-back and slide-out runs. It is a plain [ValueAnimator] rather than
     * a [ViewPropertyAnimator] because every frame is written through
     * [SwipeDownTransform.snap] — an interpolated value is fractional by nature, and a
     * fractional offset re-introduces the offscreen-layer seam the drag path already
     * avoids. See [SwipeDownTransform.translationY].
     */
    private var settleAnimator: ValueAnimator? = null

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouch(v: View, event: MotionEvent): Boolean {
        when (event.action) {
            MotionEvent.ACTION_DOWN -> {
                // A new gesture wins over an in-flight snap-back. Without cancelling it,
                // the old animator keeps writing translationY and fights the drag.
                cancelSettle()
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
                // The whole-pixel snap is what keeps the pager's fade layer from being
                // composited between pixels — see SwipeDownTransform.translationY.
                view.translationY = SwipeDownTransform.translationY(deltaY)
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                isDragging = false
                val deltaY = event.rawY - initialY

                if (deltaY > dismissThreshold) {
                    dismiss()
                } else {
                    settle()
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
     *                         Pass `event.rawY - totalDeltaY` when calling from a
     *                         [app.simple.felicity.decorations.pager.FelicityPager.OnVerticalDragListener].
     */
    fun passExternalDrag(event: MotionEvent, gestureStartRawY: Float) {
        if (!isDragging) {
            // The pager consumed ACTION_DOWN, so cancel any in-flight snap-back ourselves
            // before bootstrapping this externally driven gesture.
            cancelSettle()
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
            dismiss()
        } else {
            settle()
        }
    }

    /**
     * Commits the pop first so the screen underneath is restored and laid out while this one
     * slides away. Popping afterwards leaves the window empty for the whole exit animation,
     * because the restored screen does not exist yet when the player is already off screen.
     */
    private fun dismiss() {
        fragment.parentFragmentManager.popBackStack()
        animateTranslationTo(view.height.toFloat())
    }

    /** Snap-backs to the resting position after a dismissed-threshold miss. */
    private fun settle() {
        animateTranslationTo(0f)
    }

    /**
     * Animates [View.getTranslationY] to [target] in whole-pixel steps.
     *
     * @param target destination translation, in pixels
     */
    private fun animateTranslationTo(target: Float) {
        cancelSettle()
        val start = view.translationY
        if (start == target) {
            view.translationY = target
            return
        }
        settleAnimator = ValueAnimator.ofFloat(start, target).apply {
            duration = SwipeDownTransform.SETTLE_DURATION_MS
            interpolator = FastOutSlowInInterpolator()
            addUpdateListener {
                view.translationY = SwipeDownTransform.snap(it.animatedValue as Float)
            }
            start()
        }
    }

    /** Stops any in-flight settle animation so a new gesture owns the translation. */
    private fun cancelSettle() {
        settleAnimator?.cancel()
        settleAnimator = null
        view.animate().cancel()
    }
}
