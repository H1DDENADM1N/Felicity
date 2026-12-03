package app.simple.felicity.repository.constants

import app.simple.felicity.repository.scanners.AudioScanner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The format name shown in the UI comes from [FileConstants], while "is this file audio at all"
 * comes from the extension set inside [AudioScanner]. They are two hand-maintained tables and the
 * upstream AIFF merge had to touch both — if only one is updated, files are either scanned but
 * shown nameless, or named but never scanned.
 */
class FileConstantsTest {

    @Test
    fun `aifc is named like the other aiff containers`() = with(FileConstants) {
        assertEquals("Audio Interchange File Format", "track.aifc".getAudioFormat())
        assertEquals("Audio Interchange File Format", "track.aif".getAudioFormat())
        assertEquals("Audio Interchange File Format", "track.aiff".getAudioFormat())
    }

    @Test
    fun `format lookup is case insensitive and extension based`() = with(FileConstants) {
        assertEquals("Audio Interchange File Format", File("Some Dir/TRACK.AIFC").getAudioFormat())
        assertEquals("Free Lossless Audio Codec", "track.FLAC".getAudioFormat())
        assertNull("track".getAudioFormat())
        assertNull("track.unknownext".getAudioFormat())
    }

    @Test
    fun `every scannable extension has a display name`() {
        // "ts" is the one documented gap: the scanner accepts MPEG transport streams, but the map
        // has no friendly name for them. Anything else appearing here means a new extension was
        // added to the scanner without a description.
        assertEquals(
                setOf("ts"),
                with(FileConstants) {
                    scannableExtensions()
                            .filter { File("track.$it").getAudioFormat() == null }
                            .toSet()
                }
        )
    }

    @Test
    fun `the scanner set contains the aiff family`() {
        assertTrue(scannableExtensions().containsAll(listOf("aiff", "aif", "aifc")))
    }

    private fun scannableExtensions(): Set<String> {
        // AUDIO_EXTENSIONS is private inside AudioScanner's companion; reading it beats
        // duplicating the list in the test, which would defeat the purpose of the check.
        // Kotlin compiles a non-const companion val into a static field on the outer class.
        val field = AudioScanner::class.java.getDeclaredField("AUDIO_EXTENSIONS")
        field.isAccessible = true

        @Suppress("UNCHECKED_CAST")
        return (field.get(null) as Set<String>).map { it.lowercase() }.toSet()
    }
}
