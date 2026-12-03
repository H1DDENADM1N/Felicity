package app.simple.felicity.engine.audio

import androidx.test.ext.junit.runners.AndroidJUnit4
import app.simple.felicity.engine.processors.VisualizerProcessor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sin

/**
 * Verifies the native Kaiser-sinc resampler on real hardware.
 *
 * This is the one part of the upstream merge that the JVM suite cannot reach: [NativeResampler]
 * is a thin JNI wrapper whose library only exists as an arm64/x86_64 .so, and the whole
 * [SharedAudioMixer] path became untestable off-device once the resampler moved into C++.
 *
 * What is asserted here is the contract the mixer depends on: the frame count matches the rate
 * ratio over a stream, the gain argument actually scales the signal, silence stays silent, and a
 * released handle is inert instead of a use-after-free.
 */
@RunWith(AndroidJUnit4::class)
class NativeResamplerInstrumentedTest {

    @Before
    fun loadNativeLibrary() {
        // The resampler shares libfelicity_audio_engine with the visualizer, and only that
        // class' initializer calls System.loadLibrary.
        VisualizerProcessor()
    }

    @Test
    fun upsampling_keeps_the_rate_ratio() {
        val result = render(srcRate = 44_100, dstRate = 48_000, channels = 2)

        assertRatio(dstRate = 48_000, srcRate = 44_100, result)
        assertTrue("expected audible output, peak was ${result.peak}", result.peak > 0.1f)
    }

    @Test
    fun downsampling_keeps_the_rate_ratio() {
        val result = render(srcRate = 96_000, dstRate = 48_000, channels = 2)

        assertRatio(dstRate = 48_000, srcRate = 96_000, result)
    }

    @Test
    fun gain_argument_scales_the_output() {
        val unity = render(srcRate = 44_100, dstRate = 48_000, channels = 1, gain = 1f)
        val halved = render(srcRate = 44_100, dstRate = 48_000, channels = 1, gain = 0.5f)

        assertTrue("sine did not survive the filter, peak was ${unity.peak}", unity.peak > 0.5f)
        assertEquals(unity.peak * 0.5f, halved.peak, max(0.02f, unity.peak * 0.05f))
    }

    @Test
    fun silence_stays_silent() {
        val resampler = NativeResampler(44_100, 48_000, 2, 32)
        try {
            val input = FloatArray(4096 * 2)
            val maxOut = resampler.maxOutputFrames(4096)
            val output = FloatArray(maxOut * 2)

            var written = 0
            repeat(4) {
                written = resampler.process(input, 4096, output, 0, maxOut, 1f)
            }

            assertTrue("expected frames from a silent block", written > 0)
            assertTrue("silence leaked signal: ${output.maxOf { abs(it) }}", output.maxOf { abs(it) } < 1e-6f)
        } finally {
            resampler.release()
        }
    }

    @Test
    fun a_released_resampler_is_inert() {
        val resampler = NativeResampler(48_000, 44_100, 2, 32)
        resampler.release()

        // Every entry point guards on handle == 0, so a late buffer from the audio thread is dropped.
        assertEquals(0, resampler.maxOutputFrames(1024))
        assertEquals(0, resampler.process(FloatArray(2048), 1024, FloatArray(2048), 0, 1024, 1f))

        resampler.reset()
        resampler.release() // double release must not touch freed memory
    }

    // ---------------------------------------------------------------------------------------------

    private data class Result(val totalFrames: Int, val inputFrames: Int, val peak: Float)

    private fun assertRatio(dstRate: Int, srcRate: Int, result: Result) {
        // Output frames per input frame is dst/src, e.g. 1.088 for 44.1 -> 48 kHz.
        val expected = dstRate.toDouble() / srcRate
        val actual = result.totalFrames.toDouble() / result.inputFrames
        val tolerance = expected * 0.05

        assertTrue(
                "expected ratio $expected ±5%, got $actual (${result.totalFrames} / ${result.inputFrames})",
                abs(actual - expected) <= tolerance
        )
    }

    /** Streams a 440 Hz sine through the resampler and reports the produced frame count. */
    private fun render(
            srcRate: Int,
            dstRate: Int,
            channels: Int,
            gain: Float = 1f,
            blocks: Int = 16,
            blockFrames: Int = 4096
    ): Result {
        val resampler = NativeResampler(srcRate, dstRate, channels, 32)
        try {
            val input = FloatArray(blockFrames * channels)
            val maxOut = resampler.maxOutputFrames(blockFrames)
            val output = FloatArray(maxOut * channels)

            var phase = 0.0
            var total = 0
            var peak = 0f

            repeat(blocks) {
                for (frame in 0 until blockFrames) {
                    val sample = (0.9 * sin(phase)).toFloat()
                    phase += 2.0 * Math.PI * 440.0 / srcRate
                    for (c in 0 until channels) input[frame * channels + c] = sample
                }

                val written = resampler.process(input, blockFrames, output, 0, maxOut, gain)
                assertTrue("resampler stalled at block $it", written > 0)

                for (i in 0 until written * channels) {
                    peak = max(peak, abs(output[i]))
                }
                total += written
            }

            return Result(totalFrames = total, inputFrames = blocks * blockFrames, peak = peak)
        } finally {
            resampler.release()
        }
    }
}
