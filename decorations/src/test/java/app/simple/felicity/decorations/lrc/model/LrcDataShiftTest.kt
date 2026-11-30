package app.simple.felicity.decorations.lrc.model

import app.simple.felicity.decorations.lrc.parser.LrcParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Covers the timestamp shifting and serialization that back the lyrics sync
 * adjustment in LyricsManager.persistSyncAdjustment(). Runs under Robolectric
 * because the round-trip check goes through LrcParser (android.text.TextUtils).
 */
@RunWith(RobolectricTestRunner::class)
class LrcDataShiftTest {

    @Test
    fun `shift moves every line by the delta`() {
        val data = dataOf(1_000L to "first", 2_000L to "second")

        val shifted = data.shiftTimestamps(500)

        assertEquals(listOf(1_500L, 2_500L), shifted.entries.map { it.timeInMillis })
        assertEquals(listOf("first", "second"), shifted.entries.map { it.text })
    }

    @Test
    fun `shift clamps timestamps at zero`() {
        val data = dataOf(100L to "early")

        assertEquals(listOf(0L), data.shiftTimestamps(-500).entries.map { it.timeInMillis })
    }

    @Test
    fun `shift keeps metadata`() {
        val data = dataOf(1_000L to "line")
        data.addMetadata("ti", "Title")

        assertEquals("Title", data.shiftTimestamps(-100).title)
    }

    @Test
    fun `shift moves word timestamps along with the line`() {
        val data = LrcData()
        data.addEntry(LrcEntry(2_000, "word", listOf(WordEntry(2_000, 2_500, "word "))))

        val shifted = data.shiftTimestamps(100).entries.single()

        assertEquals(2_100L, shifted.timeInMillis)
        assertEquals(2_100L, shifted.words.single().startMs)
        assertEquals(2_600L, shifted.words.single().endMs)
        assertEquals("word ", shifted.words.single().text)
    }

    @Test
    fun `word timestamps clamp independently`() {
        val data = LrcData()
        data.addEntry(LrcEntry(100, "w", listOf(WordEntry(100, 200, "w"))))

        val word = data.shiftTimestamps(-500).entries.single().words.single()

        assertEquals(0L, word.startMs)
        assertEquals(0L, word.endMs)
    }

    @Test
    fun `toLrcString round-trips through the parser`() {
        val data = dataOf(1_000L to "Alpha", 2_100L to "Beta")
        data.addMetadata("ti", "Song")

        val parsed = LrcParser().parse(data.toLrcString())

        assertEquals("Song", parsed.title)
        assertEquals(listOf(1_000L, 2_100L), parsed.entries.map { it.timeInMillis })
        assertEquals(listOf("Alpha", "Beta"), parsed.entries.map { it.text })
    }

    @Test
    fun `toLrcString writes bracketed timestamps`() {
        assertTrue(dataOf(1_000L to "A").toLrcString().contains("[00:01.000]A"))
    }

    private fun dataOf(vararg entries: Pair<Long, String>): LrcData {
        val data = LrcData()
        entries.forEach { (time, text) -> data.addEntry(LrcEntry(time, text)) }
        return data
    }
}
