package app.simple.felicity.decorations.lrc.parser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Runs under Robolectric because the parsers use android.text.TextUtils.
 */
@RunWith(RobolectricTestRunner::class)
class LrcParserTest {

    private val parser = LrcParser()

    @Test
    fun `entries are sorted by timestamp`() {
        val data = parser.parse("[00:02.00]second\n[00:01.00]first")

        assertEquals(listOf("first", "second"), data.entries.map { it.text })
        assertEquals(listOf(1_000L, 2_000L), data.entries.map { it.timeInMillis })
    }

    @Test
    fun `two digit milliseconds are scaled by ten`() {
        assertEquals(1_500L, parser.parse("[00:01.50]half").entries.single().timeInMillis)
    }

    @Test
    fun `three digit milliseconds are exact`() {
        assertEquals(1_500L, parser.parse("[00:01.500]exact").entries.single().timeInMillis)
    }

    @Test
    fun `multiple time tags duplicate the line`() {
        val data = parser.parse("[00:01.00][00:02.00]chorus")

        assertEquals(listOf(1_000L, 2_000L), data.entries.map { it.timeInMillis })
        assertEquals(listOf("chorus", "chorus"), data.entries.map { it.text })
    }

    @Test
    fun `metadata does not become an entry`() {
        val data = parser.parse("[ti:Song]\n[ar:Artist]\n[offset:250]\n[00:01.00]line")

        assertEquals(1, data.size())
        assertEquals("Song", data.title)
        assertEquals("Artist", data.artist)
        assertEquals(250L, data.offset)
    }

    @Test
    fun `non bracket lines and inline word tags are dropped`() {
        val data = parser.parse("Copyright notice\n[00:01.00]<00:01.00>Hello")

        assertEquals("Hello", data.entries.single().text)
    }

    @Test
    fun `canParse only accepts timed lrc`() {
        assertTrue(parser.canParse("[00:01.00]lyric"))
        assertFalse(parser.canParse("just some prose"))
        assertFalse(parser.canParse(""))
    }

    @Test(expected = LyricsParseException::class)
    fun `empty content is rejected`() {
        parser.parse("")
    }
}
