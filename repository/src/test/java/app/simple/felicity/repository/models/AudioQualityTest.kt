package app.simple.felicity.repository.models

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * `getAudioQuality()` decides the badge on every list row. The AIFF merge added `aif`/`aifc` to
 * its lossless string matching, and a miss here is invisible: a lossless file just shows up as
 * "Low Quality" instead of failing.
 */
class AudioQualityTest {

    @Test
    fun `aiff family is lossless at cd quality`() {
        for (mime in listOf("audio/aiff", "audio/x-aiff", "audio/aifc")) {
            assertEquals(
                    "$mime should be lossless",
                    Audio.AUDIO_QUALITY_LOSSLESS,
                    quality(mime, bitPerSample = 16, sampleRate = 44_100)
            )
        }
    }

    @Test
    fun `aiff family becomes hi-res above cd quality`() {
        assertEquals(
                Audio.AUDIO_QUALITY_HI_RES,
                quality("audio/aifc", bitPerSample = 24, sampleRate = 44_100)
        )
        assertEquals(
                Audio.AUDIO_QUALITY_HI_RES,
                quality("audio/aiff", bitPerSample = 16, sampleRate = 96_000)
        )
    }

    @Test
    fun `other lossless containers keep their classification`() {
        assertEquals(Audio.AUDIO_QUALITY_LOSSLESS, quality("audio/flac", 16, 44_100))
        assertEquals(Audio.AUDIO_QUALITY_LOSSLESS, quality("audio/x-wav", 16, 44_100))
    }

    @Test
    fun `lossy formats are graded by bitrate only`() {
        // A lossy file upsampled to 96 kHz must not be promoted to hi-res.
        assertEquals(Audio.AUDIO_QUALITY_HQ, quality("audio/mpeg", 16, 96_000, bitrate = 320))
        assertEquals(Audio.AUDIO_QUALITY_MQ, quality("audio/mpeg", 16, 44_100, bitrate = 192))
        assertEquals(Audio.AUDIO_QUALITY_LQ, quality("audio/mpeg", 16, 44_100, bitrate = 128))
    }

    @Test
    fun `missing mime type falls back to the bitrate heuristic`() {
        assertEquals(Audio.AUDIO_QUALITY_LOSSLESS, quality(null, 16, 44_100, bitrate = 1_411))
        assertEquals(Audio.AUDIO_QUALITY_HI_RES, quality(null, 24, 96_000, bitrate = 4_608))
    }

    private fun quality(
            mimeType: String?,
            bitPerSample: Long,
            sampleRate: Long,
            bitrate: Long = 800
    ): Int = Audio().apply {
        this.mimeType = mimeType
        this.bitPerSample = bitPerSample
        this.sampleRate = sampleRate
        this.bitrate = bitrate
    }.audioQuality
}
