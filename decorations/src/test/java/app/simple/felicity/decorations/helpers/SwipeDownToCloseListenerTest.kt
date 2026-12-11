package app.simple.felicity.decorations.helpers

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Pins the transform contract of the swipe-down-to-close gesture.
 *
 * Two hairline leaks were reported on the player edges. The first one came from scaling the
 * full-screen root while the home screen was being restored behind it, so the root must stay
 * at identity scale and any small sideways drift of the finger must never produce a
 * horizontal translation.
 *
 * The second one survived that fix and shows up only in the Faded player interface: a
 * one-pixel light line along the bottom edge of the waveform area that flickers while the
 * finger moves and disappears at rest. Faded is the only variant whose album-art pager runs
 * its content through an offscreen `saveLayer` + `DST_IN` fade mask, and a fractional
 * translation composites that layer between pixels, letting its outermost scanline escape
 * the mask. So the drag must always land on whole device pixels.
 */
class SwipeDownToCloseListenerTest {

    @Test
    fun downwardDragOnlyMovesVertically() {
        assertEquals(120f, SwipeDownTransform.translationY(120f), 0f)
        assertEquals(1f, SwipeDownTransform.SCALE, 0f)
    }

    @Test
    fun upwardDragIsIgnored() {
        assertEquals(0f, SwipeDownTransform.translationY(-12f), 0f)
        assertEquals(0f, SwipeDownTransform.translationY(0f), 0f)
    }

    @Test
    fun fractionalDragIsSnappedToWholePixels() {
        assertEquals(120f, SwipeDownTransform.translationY(120.4f), 0f)
        assertEquals(121f, SwipeDownTransform.translationY(120.6f), 0f)
        assertEquals(1f, SwipeDownTransform.translationY(0.7f), 0f)
        assertEquals(0f, SwipeDownTransform.translationY(0.2f), 0f)
    }

    @Test
    fun snappedTranslationNeverLandsBetweenPixels() {
        // Every reachable translation must be an integer, otherwise the pager's fade layer
        // is composited at a sub-pixel offset and its bottom scanline leaks a light line.
        var deltaY = 0.05f
        while (deltaY < 600f) {
            val translation = SwipeDownTransform.translationY(deltaY)
            assertEquals(translation, translation.toInt().toFloat(), 0f)
            deltaY += 0.37f
        }
    }

    @Test
    fun snapRoundsRegardlessOfSign() {
        assertEquals(12f, SwipeDownTransform.snap(11.51f), 0f)
        assertEquals(11f, SwipeDownTransform.snap(11.49f), 0f)
        assertEquals(-12f, SwipeDownTransform.snap(-11.51f), 0f)
    }
}
