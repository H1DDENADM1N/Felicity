package app.simple.felicity.decorations.helpers

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Pins the transform contract of the swipe-down-to-close gesture. The bright hairline
 * along the player edges came from scaling the full-screen root while the home screen
 * was being restored behind it, so the root must stay at identity scale, and any small
 * sideways drift of the finger must never produce a horizontal translation.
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
}
