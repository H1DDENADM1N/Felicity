package app.simple.felicity.repository.loader

import android.net.Uri
import app.simple.felicity.manager.SharedPreferences
import app.simple.felicity.repository.database.instances.AudioDatabase
import app.simple.felicity.repository.models.Audio
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.text.Normalizer

/**
 * End-to-end M3U import against the real database, covering the semantics introduced by
 * upstream #205: entries that match nothing are skipped (no placeholder rows are invented),
 * and a playlist that ends up with zero resolvable tracks is not kept around.
 *
 * <p>This is the replacement for the retired `M3uRepositoryImportTest`. Upstream confirmed in
 * the #205 thread that `M3uRepository` was only a leftover of the SAF migration — every import
 * now goes through [PlaylistDatabaseLoader] — so the coverage moved here instead of the class
 * coming back. The two cases the old suite owned still exist, aimed at the SAF path:</p>
 *
 * <ul>
 *   <li>`imports relative paths and links library tracks by uri` →
 *       [imports bare filenames and links them by uri] and
 *       [relative sub folder entries are resolved against the m3u parent].</li>
 *   <li>`ghost entries use the EXTINF title` → deleted on purpose: #205 removed the ghost
 *       placeholder mechanism, and [unmatched entries are skipped instead of becoming
 *       placeholders] now pins the replacement behaviour.</li>
 * </ul>
 *
 * <p>The import entry point takes the file text directly, so the SAF tree permission that
 * normally gates [PlaylistDatabaseLoader.processM3uFiles] is not needed here.</p>
 */
@RunWith(RobolectricTestRunner::class)
class PlaylistDatabaseLoaderM3uImportTest {

    private lateinit var db: AudioDatabase
    private lateinit var loader: PlaylistDatabaseLoader

    private val playlists = "primary:Music/Playlists"

    @Before
    fun setUp() {
        val context = RuntimeEnvironment.getApplication()
        SharedPreferences.init(context)
        SharedPreferences.getSharedPreferences().edit().clear().commit()
        db = AudioDatabase.getInstance(context)
        runBlocking { withContext(Dispatchers.IO) { db.clearAllTables() } }
        loader = PlaylistDatabaseLoader(context)
    }

    @Test
    fun `imports bare filenames and links them by uri`() = onDb {
        insertSongs(
                song(11, "$playlists/next-door.mp3"),
                song(12, "$playlists/second.mp3")
        )

        import("mix.m3u", "#PLAYLIST:Road Trip\nnext-door.mp3\nsecond.mp3\n")

        val playlist = onlyPlaylist()
        assertEquals("Road Trip", playlist.name)
        assertTrue(playlist.isM3UPlaylist)
        assertEquals(listOf(11L, 12L), linkedHashes(playlist.id))
    }

    @Test
    fun `relative sub folder entries are resolved against the m3u parent`() = onDb {
        insertSongs(
                song(11, "$playlists/next-door.mp3"),
                song(12, "$playlists/Rock/hard.mp3")
        )

        import("mix.m3u", "next-door.mp3\nRock/hard.mp3\n")

        assertEquals(listOf(11L, 12L), linkedHashes(onlyPlaylist().id))
    }

    @Test
    fun `unmatched entries are skipped instead of becoming placeholders`() = onDb {
        insertSongs(song(11, "$playlists/next-door.mp3"))

        import("mix.m3u", "next-door.mp3\ndeleted.mp3\n")

        val playlist = onlyPlaylist()
        assertEquals(listOf(11L), linkedHashes(playlist.id))
        // No ghost row was invented for the missing track.
        assertEquals(1, db.audioDao()!!.getAllAudioListAll().size)
    }

    @Test
    fun `a playlist with no resolvable songs is not created`() = onDb {
        insertSongs(song(11, "primary:Music/Elsewhere/other.mp3"))

        import("mix.m3u", "deleted.mp3\n")

        assertTrue(db.playlistDao().getAllM3uPlaylists().isEmpty())
        assertEquals(0, db.playlistDao().getAllPlaylists().first().size)
    }

    @Test
    fun `refreshing replaces the previous membership`() = onDb {
        insertSongs(
                song(11, "$playlists/next-door.mp3"),
                song(12, "$playlists/second.mp3")
        )
        val uri = m3uUri("mix.m3u")
        import("mix.m3u", "next-door.mp3\nsecond.mp3\n", uri = uri)
        val playlistId = onlyPlaylist().id

        import("mix.m3u", "second.mp3\n", uri = uri, lastModified = 2_000L)

        val playlist = onlyPlaylist()
        assertEquals(playlistId, playlist.id)
        assertEquals(2_000L, playlist.dateModified)
        assertEquals(listOf(12L), linkedHashes(playlistId))
    }

    @Test
    fun `an existing playlist is dropped once nothing resolves`() = onDb {
        insertSongs(song(11, "$playlists/next-door.mp3"))
        val uri = m3uUri("mix.m3u")
        import("mix.m3u", "next-door.mp3\n", uri = uri)

        import("mix.m3u", "deleted.mp3\n", uri = uri, lastModified = 2_000L)

        assertNull(db.playlistDao().getM3uPlaylistByFilePath(uri.toString()))
        assertTrue(db.playlistDao().getAllM3uPlaylists().isEmpty())
    }

    @Test
    fun `playlist name falls back to the file name without its extension`() = onDb {
        insertSongs(song(11, "$playlists/next-door.mp3"))

        import("Road Trip.m3u", "next-door.mp3\n")

        assertEquals("Road Trip", onlyPlaylist().name)
    }

    @Test
    fun `a decomposed entry links to the composed library row`() = onDb {
        // macOS-authored playlists store accents decomposed; storage answers composed.
        insertSongs(song(11, "$playlists/02. Después de la Playa.m4a"))
        val decomposed = Normalizer.normalize("02. Después de la Playa.m4a", Normalizer.Form.NFD)

        import("mac.m3u", "#PLAYLIST:Mac\n$decomposed\n")

        assertEquals(listOf(11L), linkedHashes(onlyPlaylist().id))
    }

    @Test
    fun `nfc and nfd twins both import to their own rows`() = onDb {
        // Two real files that fold onto one key must not lose one another: each entry
        // resolves by its original spelling, so both tracks land in the playlist.
        insertSongs(
                song(41, "$playlists/Café.m4a"),
                song(42, "$playlists/Cafe\u0301.m4a")
        )

        import("collision.m3u", "#PLAYLIST:Twins\nCafé.m4a\nCafe\u0301.m4a\n")

        assertEquals(listOf(41L, 42L), linkedHashes(onlyPlaylist().id))
    }

    // ---- helpers -------------------------------------------------------------------------

    /**
     * Room refuses to touch SQLite from the Robolectric main thread, and so does any
     * DAO call the loader makes, so every test body runs on the IO dispatcher.
     */
    private fun onDb(block: suspend () -> Unit) = runBlocking {
        withContext(Dispatchers.IO) { block() }
    }

    private suspend fun import(
            fileName: String,
            content: String,
            uri: Uri = m3uUri(fileName),
            lastModified: Long = 1_000L
    ) {
        val index = M3uTrackIndex.build(db.audioDao()!!.getAllAudioListAll())
        loader.importM3uFile(uri, fileName, lastModified, content, index)
    }

    private fun m3uUri(fileName: String): Uri = Uri.parse(safUri("$playlists/$fileName"))

    private fun safUri(documentId: String): String =
            "content://com.android.externalstorage.documents/document/" + Uri.encode(documentId)

    private suspend fun onlyPlaylist() = db.playlistDao().getAllM3uPlaylists().single().also {
        assertNotNull(it.m3uFilePath)
    }

    private suspend fun linkedHashes(playlistId: Long): List<Long> =
            db.playlistDao().getSongsInPlaylistOrdered(playlistId).first().map { it.hash }

    private suspend fun insertSongs(vararg songs: Audio) {
        db.audioDao()!!.insertBatch(songs.toList())
    }

    private fun song(hash: Long, documentId: String) = Audio().apply {
        this.hash = hash
        name = documentId.substringAfterLast('/')
        title = "Song $hash"
        uri = safUri(documentId)
        duration = 180_000L
        size = 5_000_000L
    }
}
