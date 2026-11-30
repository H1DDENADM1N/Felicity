package app.simple.felicity.repository.database.dao

import androidx.room.Room
import app.simple.felicity.repository.database.instances.AudioDatabase
import app.simple.felicity.repository.models.Audio
import app.simple.felicity.repository.models.AudioStat
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * Pins the SQL contracts behind the "Recently played", "Most played", "Most skipped"
 * and "Never played" sections, against an in-memory database.
 */
@RunWith(RobolectricTestRunner::class)
class SongStatDaoTest {

    private lateinit var db: AudioDatabase

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), AudioDatabase::class.java)
                .allowMainThreadQueries()
                .build()
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun `recently played orders by last played and ignores zero timestamps`() = runBlocking {
        seed()

        val ids = db.songStatDao().getRecentlyPlayedAudio().first().map { it.id }

        assertEquals(listOf(1L, 2L), ids)
    }

    @Test
    fun `most played orders by play count and excludes unavailable songs`() = runBlocking {
        seed()

        val ids = db.songStatDao().getMostPlayedAudio().first().map { it.id }

        assertEquals(listOf(1L, 2L), ids)
    }

    @Test
    fun `never played includes songs without a stat row`() = runBlocking {
        seed()

        val ids = db.songStatDao().getNeverPlayedAudio().first().map { it.id }.toSet()

        assertEquals(setOf(3L, 4L), ids)
    }

    @Test
    fun `most skipped orders by skip count`() = runBlocking {
        seed()

        val ids = db.songStatDao().getMostSkippedAudio().first().map { it.id }

        assertEquals(listOf(2L, 3L), ids)
    }

    @Test
    fun `stat projection fills zeros for songs without stats`() = runBlocking {
        seed()

        val byId = db.songStatDao().getAllAudioWithStat().first().associateBy { it.audio.id }

        assertEquals(setOf(1L, 2L, 3L, 4L), byId.keys)
        assertEquals(5, byId.getValue(1L).playCount)
        assertEquals(0, byId.getValue(4L).playCount)
        assertEquals(0, byId.getValue(4L).lastPlayed)
    }

    private suspend fun seed() {
        db.audioDao()!!.insertBatch(listOf(
                audio(1),
                audio(2),
                audio(3),
                audio(4),
                audio(5).apply { isAvailable = false }
        ))

        val dao = db.songStatDao()
        dao.insertStat(AudioStat(audioHash = hashOf(1), lastPlayed = 300, playCount = 5))
        dao.insertStat(AudioStat(audioHash = hashOf(2), lastPlayed = 100, playCount = 2, skipCount = 7))
        dao.insertStat(AudioStat(audioHash = hashOf(3), lastPlayed = 0, playCount = 0, skipCount = 1))
        // Unavailable song with the most activity of all — must never show up in lists.
        dao.insertStat(AudioStat(audioHash = hashOf(5), lastPlayed = 900, playCount = 99, skipCount = 50))
    }

    private fun audio(id: Long) = Audio().apply {
        this.id = id
        hash = hashOf(id)
        name = "song-$id.mp3"
        title = "Song $id"
        uri = "content://track/$id"
        duration = 100_000L
        size = 1_000_000L
    }

    private fun hashOf(id: Long) = 62_000_000L + id
}
