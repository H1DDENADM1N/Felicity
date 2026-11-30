package app.simple.felicity.repository.repositories

import app.simple.felicity.manager.SharedPreferences
import app.simple.felicity.repository.database.instances.AudioDatabase
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * Exercises the counters through the real repository against the app database.
 * Each test uses its own audio hash so the shared singleton database does not
 * leak rows between cases.
 */
@RunWith(RobolectricTestRunner::class)
class SongStatRepositoryTest {

    private lateinit var repository: SongStatRepository

    @Before
    fun setUp() {
        val context = RuntimeEnvironment.getApplication()
        SharedPreferences.init(context)
        SharedPreferences.getSharedPreferences().edit().clear().commit()
        AudioDatabase.getInstance(context)
        repository = SongStatRepository(context)
    }

    @Test
    fun `unknown hash has no stat row`() = runBlocking {
        assertNull(repository.getStatByHash(41_000_001L))
    }

    @Test
    fun `play events insert once and then increment`() = runBlocking {
        val hash = 41_000_002L

        repository.recordPlay(hash)
        val first = repository.getStatByHash(hash)!!
        assertEquals(1, first.playCount)
        assertTrue(first.lastPlayed > 0L)

        repository.recordPlay(hash)
        assertEquals(2, repository.getStatByHash(hash)!!.playCount)
    }

    @Test
    fun `skip and replay counters accumulate independently`() = runBlocking {
        val hash = 41_000_003L

        repository.recordSkip(hash)
        repository.recordSkip(hash)
        repository.recordReplay(hash)

        val stat = repository.getStatByHash(hash)!!
        assertEquals(2, stat.skipCount)
        assertEquals(1, stat.replayCount)
        assertEquals(0, stat.playCount)
    }

    @Test
    fun `clearStats removes the row`() = runBlocking {
        val hash = 41_000_004L
        repository.recordPlay(hash)

        repository.clearStats(hash)

        assertNull(repository.getStatByHash(hash))
    }
}
