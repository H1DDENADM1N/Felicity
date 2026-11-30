package app.simple.felicity.repository.repositories

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * Pins the on-disk page key format used for per-page resume records; these strings
 * outlive the process, so a typo in a single page would silently break its resume.
 */
class PagePlaybackKeysTest {

    @Test
    fun `keys are kind colon id`() {
        assertEquals("album:42", PagePlaybackKeys.of(PagePlaybackKeys.ALBUM, 42))
        assertEquals("playlist:5", PagePlaybackKeys.of(PagePlaybackKeys.PLAYLIST, 5))
        assertEquals("genre:3", PagePlaybackKeys.of(PagePlaybackKeys.GENRE, 3))
    }

    @Test
    fun `artist and album artist pages keep separate keys`() {
        assertNotEquals(
                PagePlaybackKeys.of(PagePlaybackKeys.ARTIST, 7),
                PagePlaybackKeys.of(PagePlaybackKeys.ALBUM_ARTIST, 7)
        )
    }

    @Test
    fun `different entities of the same kind never collide`() {
        assertNotEquals(
                PagePlaybackKeys.of(PagePlaybackKeys.FOLDER, 1_234),
                PagePlaybackKeys.of(PagePlaybackKeys.FOLDER, 1_235)
        )
    }
}
