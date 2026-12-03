package app.simple.felicity.repository.scanners

import app.simple.felicity.manager.SharedPreferences
import app.simple.felicity.preferences.LibraryPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.io.File

/**
 * Covers the java.io.File scanning path (extension matching, hidden files/folders,
 * recursion) plus the playlist extension rule the SAF walk shares. The SAF tree walk
 * itself needs a document provider and is out of scope here.
 */
@RunWith(RobolectricTestRunner::class)
class AudioScannerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val scanner = AudioScanner()

    @Before
    fun setUp() {
        SharedPreferences.init(RuntimeEnvironment.getApplication())
        SharedPreferences.getSharedPreferences().edit().clear().commit()
    }

    @Test
    fun `collects audio files recursively and case-insensitively`() {
        val root = tempFolder.newFolder("library")
        write(root, "song.mp3")
        write(root, "SONG.FLAC")
        write(root, "note.txt")
        write(root, "empty.ogg", "")

        val sub = File(root, "sub").apply { mkdirs() }
        write(sub, "nested.opus")

        val names = scanner.getAudioFiles(root).map { it.name }.toSet()
        assertEquals(setOf("song.mp3", "SONG.FLAC", "nested.opus"), names)
    }

    @Test
    fun `audiobook extensions are recognized`() {
        val root = tempFolder.newFolder("audiobooks")
        write(root, "book.m4b")
        write(root, "part.m4a")

        assertEquals(setOf("book.m4b", "part.m4a"), scanner.getAudioFiles(root).map { it.name }.toSet())
    }

    @Test
    fun `hidden files are skipped when the preference is on`() {
        LibraryPreferences.setSkipHiddenFiles(true)
        LibraryPreferences.setSkipHiddenFolders(false)
        val root = tempFolder.newFolder("hidden-files")
        write(root, ".hidden.mp3")
        write(root, "visible.mp3")

        assertEquals(listOf("visible.mp3"), scanner.getAudioFiles(root).map { it.name })
    }

    @Test
    fun `hidden files are scanned when the preference is off`() {
        LibraryPreferences.setSkipHiddenFiles(false)
        LibraryPreferences.setSkipHiddenFolders(false)
        val root = tempFolder.newFolder("hidden-files-off")
        write(root, ".hidden.mp3")
        write(root, "visible.mp3")

        assertEquals(setOf(".hidden.mp3", "visible.mp3"), scanner.getAudioFiles(root).map { it.name }.toSet())
    }

    @Test
    fun `hidden folders are skipped when the preference is on`() {
        LibraryPreferences.setSkipHiddenFiles(false)
        LibraryPreferences.setSkipHiddenFolders(true)
        val root = tempFolder.newFolder("hidden-folders")
        write(File(root, ".secret").apply { mkdirs() }, "inside.mp3")
        write(File(root, "open").apply { mkdirs() }, "ok.mp3")

        assertEquals(listOf("ok.mp3"), scanner.getAudioFiles(root).map { it.name })
    }

    @Test
    fun `hidden folders are walked when the preference is off`() {
        LibraryPreferences.setSkipHiddenFiles(false)
        LibraryPreferences.setSkipHiddenFolders(false)
        val root = tempFolder.newFolder("hidden-folders-off")
        write(File(root, ".secret").apply { mkdirs() }, "inside.mp3")

        assertEquals(listOf("inside.mp3"), scanner.getAudioFiles(root).map { it.name })
    }

    @Test
    fun `invalid root returns an empty list`() {
        assertTrue(scanner.getAudioFiles(File(tempFolder.root, "missing")).isEmpty())
    }

    @Test
    fun `aiff aif and aifc are scanned so the new extractor can be reached`() {
        // Upstream added AiffExtractor plus the "aif"/"aifc" extensions in the same merge.
        // Without these three cases a library of AIFF files simply stays empty, and nothing
        // else in the suite would notice.
        val root = tempFolder.newFolder("aiff")
        write(root, "song.aiff")
        write(root, "SONG.AIF")
        write(root, "compressed.AIFC")

        assertEquals(
                setOf("song.aiff", "SONG.AIF", "compressed.AIFC"),
                scanner.getAudioFiles(root).map { it.name }.toSet()
        )
    }

    @Test
    fun `m3u scan only accepts playlist extensions`() {
        // The File-based playlist walk is gone (the SAF tree walk is the only production
        // path), so pin the shared extension rule directly instead.
        with(scanner) {
            assertTrue("mix.m3u".isM3uFile())
            assertTrue("mix.M3U8".isM3uFile())
            assertTrue("MIX.M3u".isM3uFile())

            assertFalse("mix.mp3".isM3uFile())
            assertFalse("mix.txt".isM3uFile())
            assertFalse("m3u".isM3uFile())
            assertFalse("".isM3uFile())
        }
    }

    private fun write(dir: File, name: String, content: String = "x") {
        File(dir, name).writeText(content)
    }
}
