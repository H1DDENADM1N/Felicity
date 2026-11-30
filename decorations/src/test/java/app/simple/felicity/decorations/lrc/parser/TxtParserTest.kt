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
class TxtParserTest {

    private val parser = TxtParser()

    @Test
    fun `every line becomes an untimed entry including blanks`() {
        val data = parser.parse("line one\n\nline three")

        assertEquals(3, data.size())
        assertEquals(listOf("line one", "", "line three"), data.entries.map { it.text })
        assertTrue(data.entries.all { it.timeInMillis == TxtParser.NO_TIMESTAMP })
    }

    @Test
    fun `canParse accepts prose but not lrc`() {
        assertTrue(parser.canParse("just some lyrics"))
        assertFalse(parser.canParse("[00:01.00]lyric"))
        assertFalse(parser.canParse(""))
    }

    @Test(expected = LyricsParseException::class)
    fun `empty content is rejected`() {
        parser.parse("")
    }
}
