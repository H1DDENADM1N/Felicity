package app.simple.felicity.core.m3u

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class M3uParserTest {

    @Test
    fun `plain path lines become entries in order`() {
        val playlist = M3uParser.parse("a.mp3\nmusic/b.flac")

        assertNull(playlist.name)
        assertEquals(listOf("a.mp3", "music/b.flac"), playlist.entries.map { it.path })
        assertEquals(listOf(-1L, -1L), playlist.entries.map { it.durationSeconds })
        assertEquals(listOf(null, null), playlist.entries.map { it.title })
    }

    @Test
    fun `EXTINF adds title and truncates fractional seconds`() {
        val entry = M3uParser.parse("#EXTM3U\n#EXTINF:237.9,Artist - Song\nsong.mp3").entries.single()

        assertEquals(237L, entry.durationSeconds)
        assertEquals("Artist - Song", entry.title)
    }

    @Test
    fun `EXTINF without a comma keeps only the duration`() {
        val entry = M3uParser.parse("#EXTINF:42\nsong.mp3").entries.single()

        assertEquals(42L, entry.durationSeconds)
        assertNull(entry.title)
    }

    @Test
    fun `malformed duration falls back to minus one`() {
        val entry = M3uParser.parse("#EXTINF:abc,Title\nsong.mp3").entries.single()

        assertEquals(-1L, entry.durationSeconds)
        assertEquals("Title", entry.title)
    }

    @Test
    fun `titles may contain commas`() {
        val entry = M3uParser.parse("#EXTINF:10,Artist, Song, Remix\nsong.mp3").entries.single()

        assertEquals("Artist, Song, Remix", entry.title)
    }

    @Test
    fun `metadata does not leak onto the following track`() {
        val playlist = M3uParser.parse("#EXTINF:100,First\nfirst.mp3\nsecond.mp3")

        assertEquals("First", playlist.entries[0].title)
        assertEquals(100L, playlist.entries[0].durationSeconds)
        assertNull(playlist.entries[1].title)
        assertEquals(-1L, playlist.entries[1].durationSeconds)
    }

    @Test
    fun `comments, other directives and blank lines are ignored`() {
        val content = "#EXTM3U\n\n# just a comment\n#EXT-X-VERSION:3\n\nsong.mp3\n"

        assertEquals(listOf("song.mp3"), M3uParser.parse(content).entries.map { it.path })
    }

    @Test
    fun `PLAYLIST directive names the playlist`() {
        assertEquals("Road Trip", M3uParser.parse("#PLAYLIST:Road Trip\nsong.mp3").name)
    }

    @Test
    fun `blank PLAYLIST name is treated as absent`() {
        assertNull(M3uParser.parse("#PLAYLIST:   \nsong.mp3").name)
    }

    @Test
    fun `utf8 BOM is stripped before parsing`() {
        val playlist = M3uParser.parse("\uFEFF#EXTM3U\nsong.mp3")

        assertEquals(listOf("song.mp3"), playlist.entries.map { it.path })
    }

    @Test
    fun `line sequence overload matches the string parser`() {
        val content = "#PLAYLIST:List\n#EXTINF:5,A\nx.mp3"

        assertEquals(M3uParser.parse(content), M3uParser.parse(content.lineSequence()))
    }
}
