package app.simple.felicity.decorations.views

import androidx.core.graphics.ColorUtils
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The spectrum palette is what makes the visualizer readable: bands must sweep from the bass
 * red to the treble violet without flat plateaus, and a hit has to punch a band from the
 * accent color towards its own zone color. These tests pin that mapping.
 */
@RunWith(RobolectricTestRunner::class)
class VisualizerPaletteTest {

    private val red = 0xFFFF1744.toInt()
    private val green = 0xFF00E676.toInt()
    private val blue = 0xFF2979FF.toInt()
    private val gradient = intArrayOf(red, green, blue)

    @Test
    fun `both ends of the gradient are the stops themselves`() {
        assertEquals(red, VisualizerPalette.sample(gradient, 0f))
        assertEquals(blue, VisualizerPalette.sample(gradient, 1f))
        assertEquals(red, VisualizerPalette.sampleSmooth(gradient, 0f))
        assertEquals(blue, VisualizerPalette.sampleSmooth(gradient, 1f))
    }

    @Test
    fun `stop positions land on the stop colors`() {
        // Three stops spread evenly: 0, 0.5, 1.
        assertEquals(green, VisualizerPalette.sample(gradient, 0.5f))
        assertEquals(green, VisualizerPalette.sampleSmooth(gradient, 0.5f))
    }

    @Test
    fun `fraction is clamped instead of wrapping`() {
        assertEquals(red, VisualizerPalette.sample(gradient, -2f))
        assertEquals(blue, VisualizerPalette.sample(gradient, 4f))
        assertEquals(red, VisualizerPalette.sampleSmooth(gradient, -2f))
        assertEquals(blue, VisualizerPalette.sampleSmooth(gradient, 4f))
    }

    @Test
    fun `linear sampling blends evenly inside a segment`() {
        assertEquals(
                ColorUtils.blendARGB(red, green, 0.25f),
                VisualizerPalette.sample(gradient, 0.125f)
        )
    }

    @Test
    fun `smooth sampling eases instead of blending linearly`() {
        // At a quarter into the segment smoothstep weighs 0.15625, not 0.25.
        val expected = ColorUtils.blendARGB(red, green, 0.15625f)
        val linear = ColorUtils.blendARGB(red, green, 0.25f)

        assertEquals(expected, VisualizerPalette.sampleSmooth(gradient, 0.125f))
        assertTrue("smooth step should not match the linear blend", expected != linear)
    }

    @Test
    fun `a two stop palette only exposes the end colors`() {
        val pair = intArrayOf(red, blue)

        assertEquals(red, VisualizerPalette.sample(pair, 0f))
        assertEquals(blue, VisualizerPalette.sample(pair, 1f))
        assertEquals(ColorUtils.blendARGB(red, blue, 0.5f), VisualizerPalette.sampleSmooth(pair, 0.5f))
    }

    @Test
    fun `weak hits keep the accent color`() {
        // Energies are square-rooted by the engine, so 0.12^2 is the very start of the punch.
        assertEquals(0f, VisualizerPalette.punchyWeight(0f), 1e-4f)
        assertEquals(0f, VisualizerPalette.punchyWeight(0.0144f), 1e-3f)
    }

    @Test
    fun `strong hits reach the pure zone color and clamp there`() {
        assertEquals(1f, VisualizerPalette.punchyWeight(0.5625f), 1e-3f) // 0.75^2
        assertEquals(1f, VisualizerPalette.punchyWeight(1f), 1e-4f)
    }

    @Test
    fun `the punch weight grows monotonically`() {
        var previous = VisualizerPalette.punchyWeight(0f)
        var energy = 0.01f
        while (energy <= 1f) {
            val current = VisualizerPalette.punchyWeight(energy)
            assertTrue("weight fell back at $energy", current >= previous - 1e-5f)
            previous = current
            energy += 0.01f
        }
    }

    @Test
    fun `a single stop palette is rejected`() {
        val failed = runCatching { VisualizerPalette.sample(intArrayOf(red), 0.5f) }.isFailure

        assertTrue(failed)
    }
}
