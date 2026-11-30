package app.simple.felicity.shared.utils

import android.text.style.ForegroundColorSpan
import app.simple.felicity.shared.utils.TimeUtils.toHighlightedTimeString
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Runs under Robolectric because the result is a real [android.text.SpannableString].
 * The layout is always "dd:hh:mm:ss"; a unit's two-digit segment is highlighted only
 * when that unit is non-zero.
 */
@RunWith(RobolectricTestRunner::class)
class TimeUtilsSpansTest {

    private val color = 0xFF00FF00.toInt()

    @Test
    fun `zero highlights nothing`() {
        val spans = spansOf(0L.toHighlightedTimeString(color))

        assertEquals("00:00:00:00", 0L.toHighlightedTimeString(color).toString())
        assertEquals(0, spans.size)
    }

    @Test
    fun `seconds only highlight the seconds segment`() {
        val spannable = 33_000L.toHighlightedTimeString(color)

        assertEquals("00:00:00:33", spannable.toString())
        val spans = spansOf(spannable)
        assertEquals(1, spans.size)
        assertEquals(9, spannable.getSpanStart(spans[0]))
        assertEquals(11, spannable.getSpanEnd(spans[0]))
    }

    @Test
    fun `hours only highlight the hours segment`() {
        val spannable = 3_600_000L.toHighlightedTimeString(color)

        assertEquals("00:01:00:00", spannable.toString())
        val spans = spansOf(spannable)
        assertEquals(1, spans.size)
        assertEquals(3, spannable.getSpanStart(spans[0]))
        assertEquals(5, spannable.getSpanEnd(spans[0]))
        assertEquals(color, spans[0].foregroundColor)
    }

    @Test
    fun `every non-zero unit is highlighted`() {
        val spannable = 90_061_000L.toHighlightedTimeString(color)

        assertEquals("01:01:01:01", spannable.toString())
        val starts = spansOf(spannable).map { spannable.getSpanStart(it) }.sorted()
        assertEquals(listOf(0, 3, 6, 9), starts)
    }

    private fun spansOf(spannable: android.text.SpannableString): List<ForegroundColorSpan> {
        return spannable.getSpans(0, spannable.length, ForegroundColorSpan::class.java).toList()
    }
}
