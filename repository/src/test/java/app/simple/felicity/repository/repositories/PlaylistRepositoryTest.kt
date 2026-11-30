package app.simple.felicity.repository.repositories

import app.simple.felicity.manager.SharedPreferences
import app.simple.felicity.repository.database.instances.AudioDatabase
import app.simple.felicity.repository.models.Audio
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * Covers the playlist membership and ordering semantics against the real database:
 * append order, REPLACE-on-duplicate behaviour, full reorders, clearing, and the
 * cascade on deletion.
 */
@RunWith(RobolectricTestRunner::class)
class PlaylistRepositoryTest {

    private lateinit var db: AudioDatabase
    private lateinit var repository: PlaylistRepository

    @Before
    fun setUp() {
        val context = RuntimeEnvironment.getApplication()
        SharedPreferences.init(context)
        SharedPreferences.getSharedPreferences().edit().clear().commit()
        db = AudioDatabase.getInstance(context)
        runBlocking { withContext(Dispatchers.IO) { db.clearAllTables() } }
        repository = PlaylistRepository(context)
    }

    @Test
    fun `createPlaylist persists name and description`() = runBlocking {
        val id = repository.createPlaylist("Road Trip", "Summer drives")

        val playlist = repository.getPlaylistByIdFlow(id).first()!!
        assertEquals("Road Trip", playlist.name)
        assertEquals("Summer drives", playlist.description)
    }

    @Test
    fun `songs append in the order they are added`() = runBlocking {
        insertSongs(1, 2, 3)
        val id = repository.createPlaylist("Order")

        repository.addSongs(id, hashesOf(1, 2))
        repository.addSong(id, hashOf(3))

        assertEquals(hashesOf(1, 2, 3), orderedHashes(id))
    }

    @Test
    fun `membership flag follows adds and removals`() = runBlocking {
        insertSongs(1)
        val id = repository.createPlaylist("Membership")

        assertFalse(repository.isSongInPlaylist(id, hashOf(1)))

        repository.addSong(id, hashOf(1))
        assertTrue(repository.isSongInPlaylist(id, hashOf(1)))

        repository.removeSong(id, hashOf(1))
        assertFalse(repository.isSongInPlaylist(id, hashOf(1)))
    }

    @Test
    fun `removing a song keeps the remaining order`() = runBlocking {
        insertSongs(1, 2, 3)
        val id = repository.createPlaylist("Remove")
        repository.addSongs(id, hashesOf(1, 2, 3))

        repository.removeSong(id, hashOf(2))

        assertEquals(hashesOf(1, 3), orderedHashes(id))
    }

    @Test
    fun `adding an existing song replaces and moves it to the end`() = runBlocking {
        insertSongs(1, 2)
        val id = repository.createPlaylist("Duplicate")
        repository.addSongs(id, hashesOf(1, 2))

        repository.addSong(id, hashOf(1))

        assertEquals(hashesOf(2, 1), orderedHashes(id))
    }

    @Test
    fun `reorderSongs replaces the whole order`() = runBlocking {
        insertSongs(1, 2, 3)
        val id = repository.createPlaylist("Reorder")
        repository.addSongs(id, hashesOf(1, 2, 3))

        repository.reorderSongs(id, hashesOf(3, 2))

        assertEquals(hashesOf(3, 2), orderedHashes(id))
        assertFalse(repository.isSongInPlaylist(id, hashOf(1)))
    }

    @Test
    fun `updateSongPosition only touches the requested row`() = runBlocking {
        insertSongs(1, 2)
        val id = repository.createPlaylist("Move")
        repository.addSongs(id, hashesOf(1, 2))

        repository.updateSongPosition(id, hashOf(2), 0)

        // Other rows are not re-numbered; callers use reorderSongs for a full reorder.
        val positions = db.playlistDao().getCrossRefsByPlaylistId(id).first()
                .associate { it.audioHash to it.position }
        assertEquals(0, positions[hashOf(2)])
        assertEquals(0, positions[hashOf(1)])
    }

    @Test
    fun `clearPlaylist drops the songs but keeps the playlist`() = runBlocking {
        insertSongs(1)
        val id = repository.createPlaylist("Clear")
        repository.addSong(id, hashOf(1))

        repository.clearPlaylist(id)

        assertNotNull(repository.getPlaylistByIdFlow(id).first())
        assertTrue(orderedHashes(id).isEmpty())
    }

    @Test
    fun `deletePlaylist removes the playlist and its membership rows`() = runBlocking {
        insertSongs(1)
        val id = repository.createPlaylist("Delete")
        val playlist = repository.getPlaylistByIdFlow(id).first()!!
        repository.addSong(id, hashOf(1))

        repository.deletePlaylist(playlist)

        assertNull(repository.getPlaylistByIdFlow(id).first())
        assertFalse(repository.isSongInPlaylist(id, hashOf(1)))
    }

    private suspend fun orderedHashes(playlistId: Long): List<Long> {
        return repository.getSongsInPlaylistOrdered(playlistId).first().map { it.hash }
    }

    private suspend fun insertSongs(vararg ids: Long) {
        db.audioDao()!!.insertBatch(ids.map { song(it) })
    }

    private fun song(id: Long) = Audio().apply {
        this.id = id
        hash = hashOf(id)
        name = "song-$id.mp3"
        title = "Song $id"
        uri = "content://track/$id"
        duration = 200_000L
        size = 4_000_000L
    }

    private fun hashOf(id: Long) = 61_000_000L + id

    private fun hashesOf(vararg ids: Long) = ids.map { hashOf(it) }
}
