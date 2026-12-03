package app.simple.felicity.engine.factories

import android.net.Uri
import androidx.media3.extractor.Extractor
import app.simple.felicity.engine.extractors.AiffExtractor
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The default extractor set is what ExoPlayer sniffs with. AiffExtractor is appended after it,
 * so the two things worth pinning are that it is actually present (otherwise AIFF silently falls
 * back to "unrecognized format") and that it comes last (a preceding extractor that sniffs too
 * eagerly would swallow the file first).
 */
@RunWith(RobolectricTestRunner::class)
class AppExtractorsFactoryTest {

    private val factory = AppExtractorsFactory()

    @Test
    fun `the default extractor set ends with the aiff extractor`() {
        val extractors = factory.createExtractors()

        assertTrue("expected an AiffExtractor in ${extractors.size} extractors", extractors.any { it is AiffExtractor })
        assertTrue("AiffExtractor must be the last sniffer", extractors.last() is AiffExtractor)
    }

    @Test
    fun `the per uri variant also carries the aiff extractor`() {
        val extractors = factory.createExtractors(Uri.parse("content://track/1"), emptyMap())

        assertTrue(extractors.any { it is AiffExtractor })
        assertTrue(extractors.last() is AiffExtractor)
    }

    @Test
    fun `the default media3 extractors are kept`() {
        // Dropping them would break mp3/flac/ogg/opus playback, which is a much louder failure
        // than a missing AIFF, but it is the same one-line mistake.
        val extractors: Array<Extractor> = factory.createExtractors()

        assertTrue("default extractors were dropped", extractors.size > 1)
        assertNotNull(extractors.first())
    }
}
