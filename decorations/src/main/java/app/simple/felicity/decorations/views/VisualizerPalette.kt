package app.simple.felicity.decorations.views

import androidx.core.graphics.ColorUtils
import kotlin.math.sqrt

/**
 * Color math for the visualizer's frequency palette.
 *
 * <p>Bands are colored by sampling a fixed multi-stop gradient: linear sampling keeps the
 * spectrum stripes even, while the smoothstep variant makes neighbouring bands flow into
 * each other instead of sitting in flat plateaus. Hit energy then punches a band from the
 * accent color towards its zone color through [punchyWeight].</p>
 *
 * <p>Kept out of the view so the palette can be verified without a running visualizer.</p>
 *
 * @author Hamza417
 */
internal object VisualizerPalette {

    /** Square-rooted hit energy at which a band starts to leave the accent color. */
    private const val PUNCH_START = 0.12f

    /** Square-rooted hit energy at which a band shows the pure zone color. */
    private const val PUNCH_END = 0.75f

    /**
     * Samples a multi-stop gradient at [fraction] without building a shader.
     *
     * @param colors   ARGB stops spread evenly from 0 to 1 (at least two).
     * @param fraction Position along the gradient, clamped to [0..1].
     */
    fun sample(colors: IntArray, fraction: Float): Int {
        require(colors.size >= 2) { "A gradient needs at least two stops" }
        val scaled = fraction.coerceIn(0f, 1f) * (colors.size - 1)
        val index = scaled.toInt().coerceAtMost(colors.size - 2)
        return ColorUtils.blendARGB(colors[index], colors[index + 1], scaled - index)
    }

    /**
     * Samples [palette] with a smoothstep blend across each full segment, so neighboring
     * bands always differ slightly and the colors flow into each other without plateaus.
     */
    fun sampleSmooth(palette: IntArray, fraction: Float): Int {
        require(palette.size >= 2) { "A palette needs at least two stops" }
        val scaled = fraction.coerceIn(0f, 1f) * (palette.size - 1)
        val index = scaled.toInt().coerceAtMost(palette.size - 2)
        val t = scaled - index
        return ColorUtils.blendARGB(palette[index], palette[index + 1], t * t * (3f - 2f * t))
    }

    /**
     * Maps a hit energy to a blend weight that avoids washed-out in-between tones. Weak hits
     * stay on the accent color, and anything past the midpoint snaps close to the pure zone
     * color. Expects the square-rooted energy the engine reports.
     */
    fun punchyWeight(energy: Float): Float {
        val t = ((sqrt(energy) - PUNCH_START) / (PUNCH_END - PUNCH_START)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }
}
