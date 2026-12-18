package app.simple.felicity.viewmodels.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pins the placeholder decision that the upstream merge combined: the fork's
 * `.m4b` audiobook check and upstream's 15-minute duration cap. Both must route
 * to a lightweight placeholder — a full native decode of a multi-hour file keeps
 * the CPU busy for minutes and produces a hundred thousand sub-pixel bars.
 *
 * These are pure functions: no Amplituda decoder, player or database is involved.
 */
class WaveformPolicyTest {

    @Test
    fun `m4b audiobook always uses a placeholder regardless of duration`() {
        assertTrue(WaveformPolicy.shouldUsePlaceholder("content://media/audio/book.m4b", 60_000L))
        assertTrue(WaveformPolicy.shouldUsePlaceholder("content://media/audio/book.M4B", 10L))
        assertTrue(WaveformPolicy.shouldUsePlaceholder("file:///sdcard/a.m4b", 20L * 60 * 60 * 1000))
    }

    @Test
    fun `ordinary short audio is decoded for real`() {
        assertFalse(WaveformPolicy.shouldUsePlaceholder("content://media/audio/song.mp3", 4L * 60 * 1000))
        assertFalse(WaveformPolicy.shouldUsePlaceholder("content://media/audio/song.flac", 14L * 60 * 1000))
    }

    @Test
    fun `non-book files over the duration cap use a placeholder`() {
        // Upstream's half of the merge: long podcasts and recordings that are not
        // named like audiobooks must still avoid a full decode.
        assertTrue(WaveformPolicy.shouldUsePlaceholder("content://media/audio/podcast.mp3", 16L * 60 * 1000))
        assertTrue(WaveformPolicy.shouldUsePlaceholder("content://media/audio/lecture.opus", 3L * 60 * 60 * 1000))
    }

    @Test
    fun `duration cap boundary is exclusive`() {
        // Exactly 15 minutes is still decoded; only strictly longer files are capped.
        assertFalse(WaveformPolicy.shouldUsePlaceholder("content://media/audio/song.mp3", WaveformPolicy.MAX_WAVEFORM_DURATION))
        assertTrue(WaveformPolicy.shouldUsePlaceholder("content://media/audio/song.mp3", WaveformPolicy.MAX_WAVEFORM_DURATION + 1))
    }

    @Test
    fun `placeholder bar count is one per second for normal files`() {
        assertEquals(1, WaveformPolicy.ghostBarCount(1L))
        assertEquals(4 * 60, WaveformPolicy.ghostBarCount(4L * 60 * 1000))
        assertEquals(14 * 60, WaveformPolicy.ghostBarCount(14L * 60 * 1000))
    }

    @Test
    fun `placeholder bar count is capped for long files`() {
        assertEquals(
                WaveformPolicy.AUDIOBOOK_WAVEFORM_BARS,
                WaveformPolicy.ghostBarCount(20L * 60 * 60 * 1000, WaveformPolicy.AUDIOBOOK_WAVEFORM_BARS)
        )
        assertEquals(
                WaveformPolicy.AUDIOBOOK_WAVEFORM_BARS,
                WaveformPolicy.ghostBarCount(40L * 60 * 60 * 1000, WaveformPolicy.AUDIOBOOK_WAVEFORM_BARS)
        )
    }

    @Test
    fun `placeholder bar count never drops below one`() {
        assertEquals(1, WaveformPolicy.ghostBarCount(0L))
        assertEquals(1, WaveformPolicy.ghostBarCount(-500L))
        assertEquals(1, WaveformPolicy.ghostBarCount(999L))
    }
}
