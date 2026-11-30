package app.simple.felicity.repository.utils

import app.simple.felicity.manager.SharedPreferences
import app.simple.felicity.repository.models.Audio
import app.simple.felicity.repository.utils.AudioUtils.getProperAlbum
import app.simple.felicity.repository.utils.AudioUtils.getProperArtists
import app.simple.felicity.repository.utils.AudioUtils.getProperBitrate
import app.simple.felicity.repository.utils.AudioUtils.getProperTitle
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * Runs under Robolectric because [AudioUtils] reads LibraryPreferences when the object
 * is first touched, which needs an initialized SharedPreferences manager.
 */
@RunWith(RobolectricTestRunner::class)
class AudioUtilsTest {

    private var originalAlbumArtistOverArtist = false

    @Before
    fun setUp() {
        SharedPreferences.init(RuntimeEnvironment.getApplication())
        originalAlbumArtistOverArtist = AudioUtils.albumArtistOverArtist
    }

    @After
    fun tearDown() {
        AudioUtils.albumArtistOverArtist = originalAlbumArtistOverArtist
    }

    @Test
    fun `title falls back to the file name from the path`() {
        val audio = Audio().apply {
            path = "/music/Album/01 - Song.mp3"
            name = ""
        }

        assertEquals("01 - Song.mp3", audio.getProperTitle())
    }

    @Test
    fun `blank title falls back to the file name`() {
        val audio = Audio().apply {
            title = "   "
            path = "/music/Album/song.flac"
            name = ""
        }

        assertEquals("song.flac", audio.getProperTitle())
    }

    @Test
    fun `title without any usable source becomes Unknown`() {
        val audio = Audio().apply { name = "" }

        assertEquals("Unknown", audio.getProperTitle())
    }

    @Test
    fun `album and artist fall back to Unknown when blank`() {
        val audio = Audio()

        assertEquals("Unknown", audio.getProperAlbum())
        assertEquals("Unknown", audio.getProperArtists())
    }

    @Test
    fun `artists prefer album artist when the preference is enabled`() {
        val audio = Audio().apply {
            artist = "Track Artist"
            albumArtist = "Album Artist"
        }

        AudioUtils.albumArtistOverArtist = true
        assertEquals("Album Artist", audio.getProperArtists())

        AudioUtils.albumArtistOverArtist = false
        assertEquals("Track Artist", audio.getProperArtists())
    }

    @Test
    fun `bitrate below one megabit uses kbps`() {
        assertEquals("128 kbps", Audio().apply { bitrate = 128 }.getProperBitrate())
        assertEquals("999 kbps", Audio().apply { bitrate = 999 }.getProperBitrate())
    }

    @Test
    fun `bitrate from one megabit uses one decimal`() {
        assertEquals("1.0 Mbps", Audio().apply { bitrate = 1000 }.getProperBitrate())
        assertEquals("1.4 Mbps", Audio().apply { bitrate = 1411 }.getProperBitrate())
    }

    @Test
    fun `missing bitrate becomes Unknown`() {
        assertEquals("Unknown", Audio().apply { bitrate = 0 }.getProperBitrate())
    }
}
