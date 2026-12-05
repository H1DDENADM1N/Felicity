package app.simple.felicity.repository.utils

import app.simple.felicity.constants.CommonPreferencesConstants
import app.simple.felicity.manager.SharedPreferences
import app.simple.felicity.preferences.UserInterfacePreferences
import app.simple.felicity.repository.models.Audio
import app.simple.felicity.repository.utils.AudioUtils.getDisplayTitle
import app.simple.felicity.repository.utils.AudioUtils.getFileName
import app.simple.felicity.repository.utils.AudioUtils.getProperAlbum
import app.simple.felicity.repository.utils.AudioUtils.getProperArtists
import app.simple.felicity.repository.utils.AudioUtils.getProperBitrate
import app.simple.felicity.repository.utils.AudioUtils.getProperTitle
import app.simple.felicity.repository.utils.AudioUtils.isPathNameTitleEnabled
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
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

    @Test
    fun `file name drops the directory and the audio extension`() {
        val audio = Audio().apply {
            path = "/storage/Music/EnglishPod 365/0001 - englishpod_B0001dg.mp3"
            name = ""
        }

        assertEquals("0001 - englishpod_B0001dg", audio.getFileName())
    }

    @Test
    fun `file name keeps a dot that is not an audio extension`() {
        val audio = Audio().apply {
            path = "/storage/Music/song.v2"
            name = ""
        }

        assertEquals("song.v2", audio.getFileName())
    }

    @Test
    fun `display title switches between tag title and file name`() {
        val audio = Audio().apply {
            title = "EnglishPod 0001"
            path = "/storage/Music/EnglishPod 365/0001 - englishpod_B0001dg.mp3"
            name = ""
        }

        assertEquals("EnglishPod 0001", audio.getDisplayTitle(false))
        assertEquals("0001 - englishpod_B0001dg", audio.getDisplayTitle(true))
    }

    @Test
    fun `path name display is only enabled when sorting by path`() {
        UserInterfacePreferences.setPathSortNameDisplay(UserInterfacePreferences.PATH_SORT_NAME_DISPLAY_PATH)
        try {
            assertTrue(isPathNameTitleEnabled(CommonPreferencesConstants.BY_PATH))
            assertFalse(isPathNameTitleEnabled(CommonPreferencesConstants.BY_TITLE))
        } finally {
            UserInterfacePreferences.setPathSortNameDisplay(UserInterfacePreferences.PATH_SORT_NAME_DISPLAY_NAME)
        }
        assertFalse(isPathNameTitleEnabled(CommonPreferencesConstants.BY_PATH))
    }
}
