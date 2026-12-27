package app.simple.felicity.engine.services

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pins the pure rules the playback-session tracker uses to decide when a play / completion
 * should be written to the statistics database.
 */
class PlaybackSessionPolicyTest {

    @Test
    fun `threshold is 30 percent of duration clamped between 3 and 15 seconds`() {
        // Unknown durations fall back to the upper bound.
        assertThreshold(15_000L, 0L)
        assertThreshold(15_000L, -1L)
        // Very short tracks never go below 3 seconds.
        assertThreshold(3_000L, 5_000L)
        assertThreshold(3_000L, 9_999L)
        assertThreshold(3_000L, 10_000L)
        // The normal 30 percent window.
        assertThreshold(6_000L, 20_000L)
        assertThreshold(9_000L, 30_000L)
        // Long tracks are capped at 15 seconds.
        assertThreshold(15_000L, 50_000L)
        assertThreshold(15_000L, 60_000L)
        assertThreshold(15_000L, 3_600_000L)
    }

    @Test
    fun `completion requires the track to have actually been heard`() {
        // A track that failed to load transitions as "completed" without producing audio (#261).
        assertFalse(PlaybackSessionPolicy.isComplete(completed = true, heard = false, alreadyRecorded = false))
        assertFalse(PlaybackSessionPolicy.isComplete(completed = false, heard = false, alreadyRecorded = false))
        assertFalse(PlaybackSessionPolicy.isComplete(completed = false, heard = true, alreadyRecorded = false))

        assertTrue(PlaybackSessionPolicy.isComplete(completed = true, heard = true, alreadyRecorded = false))
        // Once recorded, the completion sticks even if a later flush reports completed = false.
        assertTrue(PlaybackSessionPolicy.isComplete(completed = false, heard = false, alreadyRecorded = true))
        assertTrue(PlaybackSessionPolicy.isComplete(completed = true, heard = false, alreadyRecorded = true))
    }

    @Test
    fun `play is recorded at the threshold or when the session completes`() {
        // 10 s track -> 3 s threshold.
        assertFalse(PlaybackSessionPolicy.shouldRecordPlay(listenedMs = 2_999L, durationMs = 10_000L, isComplete = false, alreadyRecorded = false))
        assertTrue(PlaybackSessionPolicy.shouldRecordPlay(listenedMs = 3_000L, durationMs = 10_000L, isComplete = false, alreadyRecorded = false))

        // Completion overrides a short listen.
        assertTrue(PlaybackSessionPolicy.shouldRecordPlay(listenedMs = 0L, durationMs = 10_000L, isComplete = true, alreadyRecorded = false))

        // Unknown duration -> 15 s threshold.
        assertFalse(PlaybackSessionPolicy.shouldRecordPlay(listenedMs = 14_999L, durationMs = 0L, isComplete = false, alreadyRecorded = false))
        assertTrue(PlaybackSessionPolicy.shouldRecordPlay(listenedMs = 15_000L, durationMs = 0L, isComplete = false, alreadyRecorded = false))

        // 60 s track -> capped at 15 s.
        assertFalse(PlaybackSessionPolicy.shouldRecordPlay(listenedMs = 14_999L, durationMs = 60_000L, isComplete = false, alreadyRecorded = false))
        assertTrue(PlaybackSessionPolicy.shouldRecordPlay(listenedMs = 15_000L, durationMs = 60_000L, isComplete = false, alreadyRecorded = false))
    }

    @Test
    fun `play is never recorded twice for the same session`() {
        assertFalse(PlaybackSessionPolicy.shouldRecordPlay(listenedMs = 60_000L, durationMs = 30_000L, isComplete = true, alreadyRecorded = true))
        assertFalse(PlaybackSessionPolicy.shouldRecordPlay(listenedMs = 0L, durationMs = 0L, isComplete = false, alreadyRecorded = true))
    }

    private fun assertThreshold(expected: Long, durationMs: Long) {
        org.junit.Assert.assertEquals("duration=$durationMs", expected, PlaybackSessionPolicy.recordPlayThresholdMs(durationMs))
    }
}
