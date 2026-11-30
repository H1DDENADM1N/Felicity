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
class WordLrcParserTest {

    private val parser = WordLrcParser()

    @Test
    fun `canParse needs both outer and inline timestamps`() {
        assertTrue(parser.canParse("[00:01.00]<00:01.00>word"))
        assertFalse(parser.canParse("[00:01.00]plain line"))
        assertFalse(parser.canParse("<00:01.00>inline only"))
    }

    @Test
    fun `word boundaries skip the duplicated edge timestamps`() {
        val content = "[00:02.110]v1:<00:02.110>Deeper <00:04.756><00:04.756>cover <00:07.620>done"

        val entry = parser.parse(content).entries.single()

        assertEquals(2_110L, entry.timeInMillis)
        assertEquals("Deeper cover done", entry.text)
        assertTrue(entry.hasWordSync())
        assertEquals(listOf("Deeper ", "cover ", "done"), entry.words.map { it.text })
        assertEquals(listOf(2_110L, 4_756L, 7_620L), entry.words.map { it.startMs })
        assertEquals(listOf(4_756L, 7_620L, 8_120L), entry.words.map { it.endMs })
    }

    @Test
    fun `lines without inline timestamps fall back to plain lrc`() {
        val data = parser.parse("[00:01.00]plain line\n[00:02.00]<00:02.00>synced")

        assertEquals(2, data.size())
        assertFalse(data.entries[0].hasWordSync())
        assertEquals("plain line", data.entries[0].text)
        assertTrue(data.entries[1].hasWordSync())
        assertEquals("synced", data.entries[1].text)
    }

    @Test(expected = LyricsParseException::class)
    fun `empty content is rejected`() {
        parser.parse("")
    }
}
