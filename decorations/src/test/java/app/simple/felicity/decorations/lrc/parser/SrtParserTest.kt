package app.simple.felicity.decorations.lrc.parser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Runs under Robolectric because the parser uses android.text.TextUtils.
 */
@RunWith(RobolectricTestRunner::class)
class SrtParserTest {

    private val parser = SrtParser()

    @Test
    fun `parses cues and skips the index lines`() {
        val srt = """
            1
            00:00:01,000 --> 00:00:02,000
            Hello

            2
            00:00:03,500 --> 00:00:04,500
            World
        """.trimIndent()

        val data = parser.parse(srt)

        assertEquals(listOf(1_000L, 3_500L), data.entries.map { it.timeInMillis })
        assertEquals(listOf("Hello", "World"), data.entries.map { it.text })
    }

    @Test
    fun `hour group is optional`() {
        assertEquals(1_250L, parser.parse("1\n00:01,250 --> 00:02,000\nShort").entries.single().timeInMillis)
    }

    @Test
    fun `dot separated millis are accepted`() {
        assertEquals(1_250L, parser.parse("1\n00:00:01.250 --> 00:00:02.000\nDot").entries.single().timeInMillis)
    }

    @Test
    fun `one digit millis are scaled to hundreds`() {
        assertEquals(1_500L, parser.parse("1\n00:00:01,5 --> 00:00:02,0\nRough").entries.single().timeInMillis)
    }

    @Test
    fun `markup and entities are stripped`() {
        val srt = "1\n00:00:01,000 --> 00:00:02,000\n<i>Hello</i> {\\an8}&amp;"

        assertEquals("Hello &", parser.parse(srt).entries.single().text)
    }

    @Test
    fun `multi line cue keeps its line break`() {
        val srt = "1\n00:00:01,000 --> 00:00:02,000\nFirst line\nSecond line"

        assertEquals("First line\nSecond line", parser.parse(srt).entries.single().text)
    }

    @Test
    fun `cues without a blank separator still split`() {
        val srt = "1\n00:00:01,000 --> 00:00:02,000\nOne\n2\n00:00:03,000 --> 00:00:04,000\nTwo"

        val data = parser.parse(srt)

        assertEquals(listOf("One", "Two"), data.entries.map { it.text })
    }

    @Test
    fun `canParse only accepts srt timing lines`() {
        assertTrue(parser.canParse("00:00:01,000 --> 00:00:02,000"))
        assertFalse(parser.canParse("[00:01.00]lyric"))
        assertFalse(parser.canParse(""))
    }

    @Test(expected = LyricsParseException::class)
    fun `empty content is rejected`() {
        parser.parse("")
    }
}
