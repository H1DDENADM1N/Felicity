package app.simple.felicity.engine.services

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Covers the decoder-failure fallback guard so a queue where every item fails (e.g. storage
 * unmounted) stops cycling instead of skipping forever, while a paused player is left alone.
 */
class PlaybackFailureGuardTest {

    @Test
    fun `paused player failures neither count nor trigger a pause`() {
        val guard = PlaybackFailureGuard()

        repeat(5) {
            assertFalse(guard.onFailure(playWhenReady = false, mediaItemCount = 3))
        }
        assertEquals(0, guard.consecutiveFailures)
    }

    @Test
    fun `failure on the last remaining track asks the caller to pause and resets the count`() {
        val guard = PlaybackFailureGuard()

        assertFalse(guard.onFailure(playWhenReady = true, mediaItemCount = 3))
        assertEquals(1, guard.consecutiveFailures)
        assertFalse(guard.onFailure(playWhenReady = true, mediaItemCount = 3))
        assertEquals(2, guard.consecutiveFailures)

        assertTrue("third failure exhausts a three-track queue", guard.onFailure(playWhenReady = true, mediaItemCount = 3))
        assertEquals("counter restarts after the queue is exhausted", 0, guard.consecutiveFailures)

        // A later retry starts from zero again.
        assertFalse(guard.onFailure(playWhenReady = true, mediaItemCount = 3))
        assertEquals(1, guard.consecutiveFailures)
    }

    @Test
    fun `a ready track resets the consecutive failure run`() {
        val guard = PlaybackFailureGuard()

        guard.onFailure(playWhenReady = true, mediaItemCount = 4)
        guard.onFailure(playWhenReady = true, mediaItemCount = 4)
        assertEquals(2, guard.consecutiveFailures)

        guard.onTrackReady()
        assertEquals(0, guard.consecutiveFailures)

        assertFalse(guard.onFailure(playWhenReady = true, mediaItemCount = 4))
        assertEquals(1, guard.consecutiveFailures)
    }

    @Test
    fun `single item queue pauses on its first failed attempt`() {
        val guard = PlaybackFailureGuard()

        assertTrue(guard.onFailure(playWhenReady = true, mediaItemCount = 1))
        assertEquals(0, guard.consecutiveFailures)
    }

    @Test
    fun `two item queue pauses on the second consecutive failure`() {
        val guard = PlaybackFailureGuard()

        assertFalse(guard.onFailure(playWhenReady = true, mediaItemCount = 2))
        assertTrue(guard.onFailure(playWhenReady = true, mediaItemCount = 2))
    }
}
