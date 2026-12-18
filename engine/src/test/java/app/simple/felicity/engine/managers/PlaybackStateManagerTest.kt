package app.simple.felicity.engine.managers

import android.content.Context
import androidx.room.Room
import app.simple.felicity.repository.database.instances.AudioDatabase
import app.simple.felicity.repository.models.Audio
import app.simple.felicity.repository.models.PlaybackState
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * Exercises the five-slot queue persistence against an in-memory Room database.
 * No player is attached here, so MediaPlaybackManager has no active queue and the
 * archive step of switchToQueue is a no-op; restore and clamping still run for real.
 */
@RunWith(RobolectricTestRunner::class)
class PlaybackStateManagerTest {

    private lateinit var context: Context
    private lateinit var db: AudioDatabase

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        db = Room.inMemoryDatabaseBuilder(context, AudioDatabase::class.java)
                .allowMainThreadQueries()
                .build()
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun `save stores queue order, scalars and the archived slot`() = runBlocking {
        insertSongs(1, 2, 3)

        PlaybackStateManager.savePlaybackState(
                db = db,
                queueHash = hashesOf(1, 2, 3),
                index = 1,
                position = 5_000L,
                shuffle = true,
                repeat = 1,
                activeQueueId = 2
        )

        assertEquals(hashesOf(1, 2, 3), db.playbackQueueDao().getQueue().map { it.audioHash })

        val state = db.playbackStateDao().get()!!
        assertEquals(1, state.index)
        assertEquals(5_000L, state.position)
        assertTrue(state.shuffle)
        assertEquals(1, state.repeatMode)
        assertEquals(hashOf(2), state.currentHash)
        assertEquals(2, state.activeQueueId)

        val archived = db.savedQueueDao().getQueue(2)
        assertEquals(3, archived.size)
        assertTrue(archived.all { it.lastPosition == 1 && it.lastSeek == 5_000L })
    }

    @Test
    fun `saving a shorter queue drops the stale rows`() = runBlocking {
        insertSongs(1, 2, 3)
        saveQueue(listOf(1, 2, 3))

        saveQueue(listOf(1, 2))

        assertEquals(hashesOf(1, 2), db.playbackQueueDao().getQueue().map { it.audioHash })
        assertEquals(2, db.savedQueueDao().getQueue(0).size)
    }

    @Test
    fun `empty queue save is ignored`() = runBlocking {
        PlaybackStateManager.savePlaybackState(
                db = db,
                queueHash = emptyList(),
                index = 0,
                position = 0L,
                shuffle = false,
                repeat = 0
        )

        assertTrue(db.playbackQueueDao().getQueue().isEmpty())
        assertNull(db.playbackStateDao().get())
    }

    @Test
    fun `restored audios follow the saved order`() = runBlocking {
        insertSongs(1, 2, 3)

        assertNull(PlaybackStateManager.getAudiosFromQueueIDs(db))

        saveQueue(listOf(3, 2, 1))

        assertEquals(
                listOf("Song 3", "Song 2", "Song 1"),
                PlaybackStateManager.getAudiosFromQueueIDs(db)?.map { it.title }
        )
    }

    @Test
    fun `archiving a slot replaces its previous contents`() = runBlocking {
        insertSongs(1, 2, 3)

        PlaybackStateManager.saveQueueToSlot(db, 0, hashesOf(1, 2, 3), position = 1, seek = 100L)
        PlaybackStateManager.saveQueueToSlot(db, 0, hashesOf(2), position = 0, seek = 0L)

        val archived = db.savedQueueDao().getQueue(0)
        assertEquals(listOf(hashOf(2)), archived.map { it.audioHash })
    }

    @Test
    fun `loading an empty slot returns null`() = runBlocking {
        insertSongs(1)

        assertNull(PlaybackStateManager.loadQueueFromSlot(db, 3))

        PlaybackStateManager.saveQueueToSlot(db, 3, hashesOf(1))

        assertEquals(listOf("Song 1"), PlaybackStateManager.loadQueueFromSlot(db, 3)?.map { it.title })
    }

    @Test
    fun `switching queues restores the slot and clamps the position`() = runBlocking {
        insertSongs(1, 2, 3)
        PlaybackStateManager.saveQueueToSlot(db, 1, hashesOf(1, 2), position = 5, seek = 700L)

        val result = PlaybackStateManager.switchToQueue(
                db = db,
                currentQueueId = 0,
                targetQueueId = 1
        )

        assertEquals(listOf("Song 1", "Song 2"), result.songs.map { it.title })
        assertEquals(1, result.lastPosition)
        assertEquals(700L, result.lastSeek)
        assertEquals(1, PlaybackStateManager.getActiveQueueId(db))
        assertEquals(hashesOf(1, 2), db.playbackQueueDao().getQueue().map { it.audioHash })
    }

    @Test
    fun `switching to an empty slot returns an empty result but records the slot`() = runBlocking {
        val result = PlaybackStateManager.switchToQueue(
                db = db,
                currentQueueId = 0,
                targetQueueId = 9
        )

        assertTrue(result.songs.isEmpty())
        assertEquals(9, PlaybackStateManager.getActiveQueueId(db))
    }

    @Test
    fun `first empty slot skips the excluded queue`() = runBlocking {
        insertSongs(1)
        PlaybackStateManager.saveQueueToSlot(db, 0, hashesOf(1))

        assertEquals(1, PlaybackStateManager.findFirstEmptySlot(db))
        assertEquals(2, PlaybackStateManager.findFirstEmptySlot(db, excludeQueueId = 1))
    }

    @Test
    fun `full slots fall back to the oldest queue`() = runBlocking {
        insertSongs(1)
        for (slot in 0 until PlaybackStateManager.QUEUE_COUNT) {
            PlaybackStateManager.saveQueueToSlot(db, slot, hashesOf(1))
        }

        assertEquals(0, PlaybackStateManager.findFirstEmptySlot(db, excludeQueueId = 5))
    }

    @Test
    fun `active queue id defaults to zero and follows the state row`() = runBlocking {
        assertEquals(0, PlaybackStateManager.getActiveQueueId(db))

        db.playbackStateDao().save(PlaybackState(activeQueueId = 4, updatedAt = 1L))

        assertEquals(4, PlaybackStateManager.getActiveQueueId(db))
    }

    @Test
    fun `save persists the origin page key so a cold restore keeps page attribution`() = runBlocking {
        insertSongs(1, 2, 3)

        PlaybackStateManager.savePlaybackState(
                db = db,
                queueHash = hashesOf(1, 2, 3),
                index = 0,
                position = 1_200L,
                shuffle = false,
                repeat = 0,
                activeQueueId = 1,
                originPageKey = "album:77"
        )

        val state = PlaybackStateManager.fetchPlaybackState(db)!!
        assertEquals("album:77", state.originPageKey)
    }

    @Test
    fun `an empty origin page key is persisted for queues started outside a page`() = runBlocking {
        insertSongs(1, 2)

        PlaybackStateManager.savePlaybackState(
                db = db,
                queueHash = hashesOf(1, 2),
                index = 0,
                position = 0L,
                shuffle = false,
                repeat = 0
        )

        // Ordinary queue changes pass the default empty string; it must round-trip as
        // empty rather than null so a restore can tell "no page" apart from legacy rows.
        assertEquals("", PlaybackStateManager.fetchPlaybackState(db)!!.originPageKey)
    }

    @Test
    fun `save archives the active slot in the same pass as the live queue`() = runBlocking {
        // Upstream's app-clear fix (#1f40b042) moved the queue write and the archive
        // mirror into one transaction. If the archive is skipped, switching slots later
        // loses the queue the user was listening to. Pin that both are written together.
        insertSongs(1, 2, 3)
        val slot = 3

        PlaybackStateManager.savePlaybackState(
                db = db,
                queueHash = hashesOf(1, 2, 3),
                index = 2,
                position = 9_000L,
                shuffle = false,
                repeat = 0,
                activeQueueId = slot
        )

        // Live queue and archived slot must agree, including the resume position.
        assertEquals(hashesOf(1, 2, 3), db.playbackQueueDao().getQueue().map { it.audioHash })
        val archived = db.savedQueueDao().getQueue(slot)
        assertEquals(3, archived.size)
        assertTrue(archived.all { it.lastPosition == 2 && it.lastSeek == 9_000L })
    }

    private suspend fun saveQueue(ids: List<Long>) {
        PlaybackStateManager.savePlaybackState(
                db = db,
                queueHash = ids.map { hashOf(it) },
                index = 0,
                position = 0L,
                shuffle = false,
                repeat = 0
        )
    }

    private fun insertSongs(vararg ids: Long) {
        ids.forEach { db.audioDao()!!.insert(song(it)) }
    }

    private fun song(id: Long) = Audio().apply {
        this.id = id
        hash = hashOf(id)
        name = "Song $id"
        title = "Song $id"
        uri = "content://track/$id"
    }

    private fun hashOf(id: Long) = id * 1_000L

    private fun hashesOf(vararg ids: Long) = ids.map { hashOf(it) }
}
