package app.simple.felicity.shared.utils

import android.animation.ValueAnimator
import android.graphics.Color
import androidx.appcompat.widget.AppCompatTextView
import app.simple.felicity.shared.R
import app.simple.felicity.shared.utils.ColorUtils.animateColorChange
import app.simple.felicity.shared.utils.ColorUtils.animateDrawableColorChange
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * A themed TextView animates two different properties: its text colour and its compound
 * drawable tint. Both fades used to be parked under the same view tag, and a reused
 * animator keeps the listener it was created with — so the drawable fade ran through
 * `setTextColor()` and dragged the label to the tint colour. With an album-art accent
 * that happened on every skip, turning white labels accent-coloured.
 */
@RunWith(RobolectricTestRunner::class)
class ColorUtilsAnimatorTagTest {

    private val accent = 0xFFE91E63.toInt()

    @Test
    fun `drawable tint fade leaves the text colour alone`() {
        val textView = AppCompatTextView(RuntimeEnvironment.getApplication())
        textView.setTextColor(Color.WHITE)

        // The order onAccentChanged() uses: text colour first, then the drawable tint.
        textView.animateColorChange(Color.WHITE)
        textView.animateDrawableColorChange(Color.BLACK, accent)

        endAnimator(textView, R.id.tag_text_color_animator)
        endAnimator(textView, R.id.tag_drawable_color_animator)

        assertEquals(Color.WHITE, textView.currentTextColor)
    }

    @Test
    fun `text colour fade leaves the drawable tint alone`() {
        val textView = AppCompatTextView(RuntimeEnvironment.getApplication())
        textView.setTextColor(Color.BLACK)

        // Reverse order: the tint is faded first, then the text colour.
        textView.animateDrawableColorChange(Color.BLACK, accent)
        textView.animateColorChange(Color.WHITE)

        endAnimator(textView, R.id.tag_text_color_animator)
        endAnimator(textView, R.id.tag_drawable_color_animator)

        assertEquals(Color.WHITE, textView.currentTextColor)
    }

    private fun endAnimator(textView: AppCompatTextView, tag: Int) {
        (textView.getTag(tag) as? ValueAnimator)?.end()
    }
}
