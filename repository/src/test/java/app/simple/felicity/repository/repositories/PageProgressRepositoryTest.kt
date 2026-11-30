package app.simple.felicity.repository.repositories

import app.simple.felicity.manager.SharedPreferences
import app.simple.felicity.repository.database.instances.AudioDatabase
import app.simple.felicity.repository.models.Audio
import app.simple.felicity.repository.models.PagePlaybackProgress
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * Covers the per-page resume store: writes hit the cache immediately, survive a new
 * repository instance, and cleanup drops orphaned and excess rows.
 */
@RunWith(RobolectricTestRunner::class)
class PageProgressRepositoryTest {

    private lateinit var context: android.content.Context
    private lateinit var db: AudioDatabase
    private lateinit var repository: PageProgressRepository

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        SharedPreferences.init(context)
        SharedPreferences.getSharedPreferences().edit().clear().commit()
        db = AudioDatabase.getInstance(context)
        runBlocking { withContext(Dispatchers.IO) { db.clearAllTables() } }
        repository = PageProgressRepository(context)
    }

    @Test
    fun `records are visible immediately and survive a new instance`() = runBlocking {
        val key = PagePlaybackKeys.of(PagePlaybackKeys.ALBUM, 1)

        repository.record(key, audioHash = 81_001L, positionMs = 5_000L)

        assertEquals(5_000L, repository.get(key)?.positionMs)

        val second = PageProgressRepository(context)
        second.ensureLoaded()
        assertNotNull(second.get(key))
        assertEquals(5_000L, second.get(key)?.positionMs)
    }

    @Test
    fun `negative positions are clamped to zero`() = runBlocking {
        val key = PagePlaybackKeys.of(PagePlaybackKeys.PLAYLIST, 2)

        repository.record(key, audioHash = 81_002L, positionMs = -500L)

        assertEquals(0L, repository.get(key)?.positionMs)
    }

    @Test
    fun `recording the same page overwrites the record`() = runBlocking {
        val key = PagePlaybackKeys.of(PagePlaybackKeys.FOLDER, 3)

        repository.record(key, audioHash = 81_003L, positionMs = 100L)
        repository.record(key, audioHash = 81_003L, positionMs = 200L)

        assertEquals(200L, repository.get(key)?.positionMs)
        assertEquals(1, db.pagePlaybackProgressDao().getAll().size)
    }

    @Test
    fun `clear forgets both cache and database`() = runBlocking {
        val key = PagePlaybackKeys.of(PagePlaybackKeys.GENRE, 4)
        repository.record(key, audioHash = 81_004L, positionMs = 1_000L)

        repository.clear(key)

        assertNull(repository.get(key))
        assertNull(db.pagePlaybackProgressDao().get(key))
    }

    @Test
    fun `cleanup drops records whose song left the library`() = runBlocking {
        insertAudio(81_005L)
        val liveKey = PagePlaybackKeys.of(PagePlaybackKeys.ALBUM, 5)
        val orphanKey = PagePlaybackKeys.of(PagePlaybackKeys.ALBUM, 6)
        repository.record(liveKey, audioHash = 81_005L, positionMs = 1_000L)
        repository.record(orphanKey, audioHash = 99_999L, positionMs = 2_000L)

        repository.cleanup()

        assertNull(repository.get(orphanKey))
        assertNotNull(repository.get(liveKey))
        assertEquals(1, db.pagePlaybackProgressDao().getAll().size)
    }

    @Test
    fun `cleanup prunes the least recently updated rows`() = runBlocking {
        insertAudio(81_006L)
        val total = PageProgressRepository.MAX_ENTRIES + 5
        for (i in 0 until total) {
            db.pagePlaybackProgressDao().upsert(
                    PagePlaybackProgress(
                            pageKey = "p$i",
                            audioHash = 81_006L,
                            positionMs = 0L,
                            updatedAt = i.toLong()
                    )
            )
        }

        repository.cleanup()

        val rows = db.pagePlaybackProgressDao().getAll()
        assertEquals(PageProgressRepository.MAX_ENTRIES, rows.size)
        assertEquals(5L, rows.minOf { it.updatedAt })
    }

    private suspend fun insertAudio(hash: Long) {
        db.audioDao()!!.insertBatch(listOf(Audio().apply {
            id = hash
            this.hash = hash
            name = "song-$hash.mp3"
            title = "Song $hash"
            uri = "content://track/$hash"
            duration = 100_000L
            size = 1_000_000L
        }))
    }
}
