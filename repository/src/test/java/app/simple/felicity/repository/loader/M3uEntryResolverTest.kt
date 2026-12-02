package app.simple.felicity.repository.loader

import android.net.Uri
import app.simple.felicity.repository.models.Audio
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.text.Normalizer

/**
 * Pins the three M3U entry-matching strategies plus the path normalization that runs
 * in front of them. An entry that matches nothing must return null — the loader turns
 * that into "skip the line" (upstream #205), never into a placeholder row.
 */
@RunWith(RobolectricTestRunner::class)
class M3uEntryResolverTest {

    private val playlists = "primary:Music/Playlists"

    private val index = M3uTrackIndex.build(listOf(
            audio(hash = 11, documentId = "primary:Music/Playlists/next-door.mp3"),
            audio(hash = 12, documentId = "primary:Music/Playlists/Rock/hard.mp3"),
            audio(hash = 13, documentId = "primary:Music/Elsewhere/moved.mp3"),
            audio(hash = 14, documentId = "primary:Music/Playlists/Upper.MP3")
    ))

    @Test
    fun `same directory entry wins over the same filename elsewhere`() {
        val resolved = index.resolve("next-door.mp3", playlists)

        assertEquals(11L, resolved?.hash)
    }

    @Test
    fun `filename match ignores case`() {
        assertEquals(14L, index.resolve("upper.mp3", playlists)?.hash)
        assertEquals(14L, index.resolve("UPPER.MP3", playlists)?.hash)
    }

    @Test
    fun `relative sub folder is resolved against the m3u parent`() {
        assertEquals(12L, index.resolve("Rock/hard.mp3", playlists)?.hash)
    }

    @Test
    fun `windows backslashes are normalized before matching`() {
        assertEquals(12L, index.resolve("Rock\\hard.mp3", playlists)?.hash)
    }

    @Test
    fun `entry from another folder falls back to a filename match anywhere`() {
        assertEquals(13L, index.resolve("Elsewhere/moved.mp3", playlists)?.hash)
    }

    @Test
    fun `absolute path from another device only uses the filename`() {
        assertEquals(13L, index.resolve("/storage/emulated/0/Music/Elsewhere/moved.mp3", playlists)?.hash)
    }

    @Test
    fun `unknown entry resolves to null instead of a placeholder`() {
        assertNull(index.resolve("deleted.mp3", playlists))
    }

    @Test
    fun `decomposed entry matches a composed library name`() {
        // macOS writes "Después" as "e" + U+0301 while storage reports "é" (U+00E9).
        val composed = "primary:Music/Playlists/02. Después de la Playa.m4a"
        val accented = M3uTrackIndex.build(listOf(audio(hash = 31, documentId = composed)))

        assertEquals(31L, accented.resolve(nfd("02. Después de la Playa.m4a"), playlists)?.hash)
    }

    @Test
    fun `composed entry matches a decomposed library name`() {
        // The mismatch can point either way, so both sides get folded.
        val decomposed = nfd("primary:Music/Playlists/06. Telephone (feat. Beyoncé).m4a")
        val accented = M3uTrackIndex.build(listOf(audio(hash = 32, documentId = decomposed)))

        assertEquals(32L, accented.resolve("06. Telephone (feat. Beyoncé).m4a", playlists)?.hash)
    }

    @Test
    fun `decomposed sub folder segment still resolves`() {
        val composed = "primary:Music/Playlists/Bad Bunny/02. Después de la Playa.m4a"
        val accented = M3uTrackIndex.build(listOf(audio(hash = 33, documentId = composed)))

        assertEquals(
                33L,
                accented.resolve(nfd("Bad Bunny/02. Después de la Playa.m4a"), playlists)?.hash
        )
    }

    @Test
    fun `entry without a filename resolves to null`() {
        assertNull(index.resolve("", playlists))
        assertNull(index.resolve("Rock/", playlists))
    }

    @Test
    fun `resolution still works without a parent document id`() {
        assertEquals(13L, index.resolve("moved.mp3", null)?.hash)
        // The same-directory strategy is the only one that needs the parent, and it is
        // skipped here, so a neighbour track still resolves through the filename fallback.
        assertEquals(11L, index.resolve("next-door.mp3", null)?.hash)
    }

    @Test
    fun `rows without a saf document id never enter the index`() {
        val mixed = M3uTrackIndex.build(listOf(
                audio(hash = 21, documentId = "primary:Music/Playlists/real.mp3"),
                Audio().apply {
                    hash = 22
                    name = "loose.mp3"
                    uri = "content://media/external/audio/media/22"
                }
        ))

        assertEquals(1, mixed.directoryCount)
        assertEquals(21L, mixed.resolve("real.mp3", playlists)?.hash)
        assertNull(mixed.resolve("loose.mp3", playlists))
    }

    @Test
    fun `nfc and nfd files in the same folder both stay reachable`() {
        // Both names normalize to the same key; without the raw-spelling tie-break one
        // of the two real files would be unreachable from its own playlist entry.
        val collision = M3uTrackIndex.build(listOf(
                audio(hash = 41, documentId = "primary:Music/Playlists/Café.m4a"),
                audio(hash = 42, documentId = "primary:Music/Playlists/Cafe\u0301.m4a")
        ))

        assertEquals(41L, collision.resolve("Café.m4a", playlists)?.hash)
        assertEquals(42L, collision.resolve("Cafe\u0301.m4a", playlists)?.hash)
    }

    @Test
    fun `nfc and nfd files in different folders both stay reachable`() {
        // Strategy 3 uses the library-wide bucket, where the same collision also occurs.
        val collision = M3uTrackIndex.build(listOf(
                audio(hash = 43, documentId = "primary:Music/NFC/Café.m4a"),
                audio(hash = 44, documentId = "primary:Music/NFD/Cafe\u0301.m4a")
        ))

        assertEquals(43L, collision.resolve("Café.m4a", playlists)?.hash)
        assertEquals(44L, collision.resolve("Cafe\u0301.m4a", playlists)?.hash)
    }

    @Test
    fun `pre-folded parent key gives the same result`() {
        assertEquals(index.resolve("Rock/hard.mp3", playlists)?.hash,
                index.resolveWithKey("Rock/hard.mp3", playlists.matchKey())?.hash)
        assertEquals(index.resolve("next-door.mp3", null)?.hash,
                index.resolveWithKey("next-door.mp3", null)?.hash)
    }

    @Test
    fun `saf document id is extracted only from document uris`() {
        assertEquals("primary:Music/Playlists/mix.m3u", safDocumentId(safUri("primary:Music/Playlists/mix.m3u")))
        assertNull(safDocumentId("content://media/external/audio/media/7"))
        assertNull(safDocumentId(null))
        assertNull(safDocumentId(""))
    }

    private fun safUri(documentId: String): String =
            "content://com.android.externalstorage.documents/document/" + Uri.encode(documentId)

    /** Decomposed form (NFD), the way macOS-authored playlists store accented names. */
    private fun nfd(value: String): String {
        val decomposed = Normalizer.normalize(value, Normalizer.Form.NFD)
        require(decomposed != value) { "'$value' has no accent to decompose" }
        return decomposed
    }

    private fun audio(hash: Long, documentId: String) = Audio().apply {
        this.hash = hash
        name = documentId.substringAfterLast('/')
        title = name
        uri = safUri(documentId)
        duration = 180_000L
        size = 5_000_000L
    }
}
