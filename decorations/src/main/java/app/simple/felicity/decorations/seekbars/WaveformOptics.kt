package app.simple.felicity.decorations.seekbars

import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.sin

/**
 * The math behind the waveform's fish-eye lens.
 *
 * <p>Every bar is placed by shifting its flat ("raw") offset from the playhead through
 * [curve], which stretches bars near the view center and squeezes them towards the edges.
 * Touch input runs the opposite way through [uncurve], because a finger lands on the
 * *curved* position and the seek has to answer with the flat one — get that inversion
 * wrong and tapping a bar seeks to a neighbouring position instead.</p>
 *
 * <p>Kept free of the view so the mapping can be verified without inflating a seekbar.</p>
 *
 * @author Hamza417
 */
internal object WaveformOptics {

    /**
     * Bends a flat offset into its on-screen position.
     *
     * <p>The sine bend is only monotonic for `|u| <= 1`, so the curved part is clamped to
     * that domain and the remainder continues linearly. Without the split, far-away bars
     * would fold back and map onto the center, drawing duplicate copies of the waveform.</p>
     *
     * @param rawOffset Flat distance from the playhead, in pixels.
     * @param halfWidth Half of the view width, i.e. the lens radius.
     * @param lensArc   Lens aperture in radians; 0 keeps the waveform flat.
     */
    fun curve(rawOffset: Float, halfWidth: Float, lensArc: Float): Float {
        if (lensArc <= 0f || halfWidth <= 0f) return rawOffset

        val u = rawOffset / halfWidth
        val uClamped = u.coerceIn(-1f, 1f)
        val curved = sin(uClamped * lensArc) / sin(lensArc) * halfWidth
        val overshoot = (u - uClamped) * halfWidth
        return curved + overshoot
    }

    /**
     * Inverse of [curve]: converts an on-screen horizontal offset back into flat waveform
     * space so a tap or drag seeks to the bar actually under the finger.
     */
    fun uncurve(curvedOffset: Float, halfWidth: Float, lensArc: Float): Float {
        if (lensArc <= 0f || halfWidth <= 0f) return curvedOffset

        val u = curvedOffset / halfWidth
        return asin((u * sin(lensArc)).coerceIn(-1f, 1f)) / lensArc * halfWidth
    }

    /**
     * Position of a bar on the lens expressed as an angle in radians from the center axis.
     * Both the vertical foreshortening and the visual yaw are derived from this, so the two
     * effects always agree on how far "around the cylinder" a bar sits.
     */
    fun lensAngle(rawOffset: Float, halfWidth: Float, lensArc: Float): Float {
        if (lensArc <= 0f || halfWidth <= 0f) return 0f
        return (rawOffset / halfWidth).coerceIn(-1f, 1f) * lensArc
    }

    /**
     * Vertical scale for a bar tilted away from the viewer: 1 in the center, shrinking
     * towards the edges by the cosine of its [lensAngle].
     */
    fun heightScale(rawOffset: Float, halfWidth: Float, lensArc: Float, optics: Float): Float {
        if (optics <= 0f) return 1f
        val theta = lensAngle(rawOffset, halfWidth, lensArc)
        return 1f - optics * (1f - cos(theta))
    }
}
