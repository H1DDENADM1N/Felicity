package app.simple.felicity.decorations.seekbars

import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The lens mapping is what makes tapping or dragging a bar seek to the bar under the finger
 * (the "relative waveform seeking" pass), so these tests pin both directions of it: flat to
 * screen, and screen back to flat.
 */
class WaveformOpticsTest {

    private val halfWidth = 540f
    private val lensArc = 1.0471975f

    @Test
    fun `a disabled lens is the identity mapping`() {
        assertEquals(120f, WaveformOptics.curve(120f, halfWidth, 0f), 1e-4f)
        assertEquals(120f, WaveformOptics.uncurve(120f, halfWidth, 0f), 1e-4f)
        assertEquals(0f, WaveformOptics.lensAngle(120f, halfWidth, 0f), 1e-4f)
        assertEquals(1f, WaveformOptics.heightScale(120f, halfWidth, 0f, 1f), 1e-4f)
    }

    @Test
    fun `a view that has not been measured is left alone`() {
        assertEquals(200f, WaveformOptics.curve(200f, 0f, lensArc), 1e-4f)
        assertEquals(200f, WaveformOptics.uncurve(200f, 0f, lensArc), 1e-4f)
        assertEquals(0f, WaveformOptics.lensAngle(200f, 0f, lensArc), 1e-4f)
    }

    @Test
    fun `the center and the edges stay anchored`() {
        assertEquals(0f, WaveformOptics.curve(0f, halfWidth, lensArc), 1e-3f)
        // One half-width maps exactly to the view edge, which is what keeps the bars
        // sitting on the borders from jumping when optics changes.
        assertEquals(halfWidth, WaveformOptics.curve(halfWidth, halfWidth, lensArc), 1e-2f)
        assertEquals(-halfWidth, WaveformOptics.curve(-halfWidth, halfWidth, lensArc), 1e-2f)
    }

    @Test
    fun `the mapping is odd around the playhead`() {
        for (raw in floatArrayOf(30f, 120f, 400f, 900f)) {
            val right = WaveformOptics.curve(raw, halfWidth, lensArc)
            val left = WaveformOptics.curve(-raw, halfWidth, lensArc)
            assertEquals(-right, left, 1e-3f)
        }
    }

    @Test
    fun `the mapping stays monotonic past the lens edge`() {
        // Bars beyond the view still have to move outward: the sine section is clamped and
        // the remainder continues linearly, otherwise far bars would fold onto the center
        // and draw duplicate copies of the waveform.
        var previous = WaveformOptics.curve(0f, halfWidth, lensArc)
        var raw = 10f
        while (raw <= 3_000f) {
            val current = WaveformOptics.curve(raw, halfWidth, lensArc)
            assertTrue("curve($raw) = $current did not advance past $previous", current > previous)
            previous = current
            raw += 10f
        }
    }

    @Test
    fun `uncurve inverts curve across the visible range`() {
        var raw = -halfWidth
        while (raw <= halfWidth) {
            val curved = WaveformOptics.curve(raw, halfWidth, lensArc)
            val restored = WaveformOptics.uncurve(curved, halfWidth, lensArc)
            assertTrue("round trip drifted at $raw: $restored", abs(restored - raw) < 0.05f)
            raw += 5f
        }
    }

    @Test
    fun `uncurve saturates instead of throwing outside the lens`() {
        // The lens domain ends at the aperture's sine, so the widest flat offset it can
        // answer for is (pi / 2) / lensArc half-widths — past that the answer stays there.
        val saturated = halfWidth * (Math.PI.toFloat() / 2f) / lensArc

        assertEquals(saturated, WaveformOptics.uncurve(halfWidth * 4f, halfWidth, lensArc), 0.5f)
        assertEquals(saturated, WaveformOptics.uncurve(halfWidth * 40f, halfWidth, lensArc), 0.5f)
    }

    @Test
    fun `lens angle is clamped to the aperture`() {
        assertEquals(lensArc, WaveformOptics.lensAngle(halfWidth * 3f, halfWidth, lensArc), 1e-4f)
        assertEquals(-lensArc, WaveformOptics.lensAngle(-halfWidth * 3f, halfWidth, lensArc), 1e-4f)
        assertEquals(lensArc / 2f, WaveformOptics.lensAngle(halfWidth / 2f, halfWidth, lensArc), 1e-4f)
    }

    @Test
    fun `height shrinks towards the edges and only there`() {
        assertEquals(1f, WaveformOptics.heightScale(0f, halfWidth, lensArc, 1f), 1e-4f)
        assertTrue(WaveformOptics.heightScale(halfWidth, halfWidth, lensArc, 1f) < 0.7f)
        assertTrue(WaveformOptics.heightScale(halfWidth / 2f, halfWidth, lensArc, 1f) < 1f)
        // Symmetric on both sides.
        assertEquals(
                WaveformOptics.heightScale(300f, halfWidth, lensArc, 1f),
                WaveformOptics.heightScale(-300f, halfWidth, lensArc, 1f),
                1e-4f
        )
    }
}
