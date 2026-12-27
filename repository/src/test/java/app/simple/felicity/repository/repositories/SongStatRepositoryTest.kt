package app.simple.felicity.repository.repositories

import android.content.Context
import app.simple.felicity.manager.SharedPreferences
import app.simple.felicity.preferences.LibraryPreferences
import app.simple.felicity.repository.database.instances.AudioDatabase
import app.simple.felicity.repository.models.Audio
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * Covers the version 25/26 playback statistics model: the stat counters, the append-only
 * [app.simple.felicity.repository.models.PlayHistory] rows and the joined projections that
 * feed Recently Played / Most Played / Most Skipped.
 */
@RunWith(RobolectricTestRunner::class)
class SongStatRepositoryTest {

    private lateinit var context: Context
    private lateinit var repository: SongStatRepository

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        resetSharedPreferences()
        resetDatabaseSingleton()
        repository = SongStatRepository(context)
        LibraryPreferences.setActivityPaused(false)
    }

    @After
    fun tearDown() {
        LibraryPreferences.setActivityPaused(false)
        resetDatabaseSingleton()
    }

    @Test
    fun `unknown hash has no stat row`() = runBlocking {
        assertNull(repository.getStatByHash(41_000_001L))
    }

    @Test
    fun `recordPlay creates a stat row and appends one play history row`() = runBlocking {
        val before = System.currentTimeMillis()
        val rowId = repository.recordPlay(1001L)
        val after = System.currentTimeMillis()

        assertTrue(rowId > 0)
        val stat = repository.getStatByHash(1001L)!!
        assertEquals(1, stat.playCount)
        assertTrue(stat.lastPlayed in before..after)
        assertEquals(stat.lastPlayed, stat.firstPlayed)
        assertEquals(0L, stat.totalPlayDuration)
        assertEquals(0, stat.completeCount)
        assertEquals(0L, stat.lastSkipped)

        val history = repository.getPlayHistoryByHash(1001L)
        assertEquals(1, history.size)
        assertEquals(rowId, history[0].id)
        assertEquals(1001L, history[0].audioHash)
        assertEquals(stat.lastPlayed, history[0].timestamp)
        assertEquals(0L, history[0].durationMs)
        assertFalse(history[0].completed)
    }

    @Test
    fun `recordPlay increments play count but keeps the first-played timestamp`() = runBlocking {
        val firstRow = repository.recordPlay(1002L)
        val first = repository.getStatByHash(1002L)!!

        val secondRow = repository.recordPlay(1002L)
        val second = repository.getStatByHash(1002L)!!

        assertNotEquals(firstRow, secondRow)
        assertEquals(2, second.playCount)
        assertEquals(first.firstPlayed, second.firstPlayed)
        assertTrue(second.lastPlayed >= first.lastPlayed)
        assertEquals(2, repository.getPlayHistoryByHash(1002L).size)
        assertEquals(listOf(secondRow, firstRow).toSet(), repository.getPlayHistoryByHash(1002L).map { it.id }.toSet())
    }

    @Test
    fun `skip replay and complete accumulate their own counters`() = runBlocking {
        repository.recordSkip(1003L)
        val afterFirstSkip = repository.getStatByHash(1003L)!!
        assertEquals(1, afterFirstSkip.skipCount)
        assertTrue(afterFirstSkip.lastSkipped > 0L)
        assertEquals(0, afterFirstSkip.playCount)

        repository.recordSkip(1003L)
        val afterSecondSkip = repository.getStatByHash(1003L)!!
        assertEquals(2, afterSecondSkip.skipCount)
        assertTrue(afterSecondSkip.lastSkipped >= afterFirstSkip.lastSkipped)

        repository.recordReplay(1003L)
        repository.recordComplete(1003L)
        val stat = repository.getStatByHash(1003L)!!
        assertEquals(2, stat.skipCount)
        assertEquals(1, stat.replayCount)
        assertEquals(1, stat.completeCount)
        assertEquals(afterSecondSkip.lastSkipped, stat.lastSkipped)
    }

    @Test
    fun `complete and replay create a stat row when none exists`() = runBlocking {
        repository.recordComplete(1004L)
        val completeStat = repository.getStatByHash(1004L)!!
        assertEquals(1, completeStat.completeCount)
        assertEquals(0, completeStat.playCount)
        assertEquals(0L, completeStat.lastPlayed)

        repository.recordReplay(1005L)
        val replayStat = repository.getStatByHash(1005L)!!
        assertEquals(1, replayStat.replayCount)
        assertEquals(0, replayStat.playCount)
    }

    @Test
    fun `updatePlayHistorySession only updates the requested history row`() = runBlocking {
        val firstRow = repository.recordPlay(1006L)
        val secondRow = repository.recordPlay(1006L)

        repository.updatePlayHistorySession(firstRow, 4321L, true)

        val history = repository.getPlayHistoryByHash(1006L).associateBy { it.id }
        val updated = history.getValue(firstRow)
        assertEquals(4321L, updated.durationMs)
        assertTrue(updated.completed)
        val untouched = history.getValue(secondRow)
        assertEquals(0L, untouched.durationMs)
        assertFalse(untouched.completed)
    }

    @Test
    fun `play history range query is inclusive on both ends and ordered newest first`() = runBlocking {
        repository.insertPlayHistory(2001L, 100L, 10L, false)
        repository.insertPlayHistory(2001L, 200L, 20L, false)
        repository.insertPlayHistory(2001L, 300L, 30L, true)

        val range = repository.getPlayHistoryBetween(200L, 300L)
        assertEquals(listOf(300L, 200L), range.map { it.timestamp })
        assertTrue(range.first().completed)
        assertEquals(30L, range.first().durationMs)

        assertEquals(listOf(300L, 200L, 100L), repository.getPlayDates(2001L))
        assertEquals(listOf(300L, 200L, 100L), repository.getPlayHistoryByHash(2001L).map { it.timestamp })
    }

    @Test
    fun `addPlayDuration only adds to an existing stat row and ignores non-positive deltas`() = runBlocking {
        repository.recordPlay(1007L)

        repository.addPlayDuration(1007L, 1500L)
        assertEquals(1500L, repository.getStatByHash(1007L)!!.totalPlayDuration)

        repository.addPlayDuration(1007L, 0L)
        repository.addPlayDuration(1007L, -250L)
        assertEquals(1500L, repository.getStatByHash(1007L)!!.totalPlayDuration)

        repository.addPlayDuration(9999L, 500L)
        assertNull(repository.getStatByHash(9999L))
    }

    @Test
    fun `clearStats removes both the stat row and the play history for that hash`() = runBlocking {
        repository.recordPlay(3001L)
        repository.recordSkip(3001L)
        assertTrue(repository.getPlayHistoryByHash(3001L).isNotEmpty())

        repository.clearStats(3001L)

        assertNull(repository.getStatByHash(3001L))
        assertTrue(repository.getPlayHistoryByHash(3001L).isEmpty())
    }

    @Test
    fun `wipeStats clears every stat row and every play history row`() = runBlocking {
        repository.recordPlay(3002L)
        repository.recordPlay(3003L)

        repository.wipeStats()

        assertNull(repository.getStatByHash(3002L))
        assertNull(repository.getStatByHash(3003L))
        assertTrue(repository.getPlayHistoryByHash(3002L).isEmpty())
        assertTrue(repository.getPlayHistoryByHash(3003L).isEmpty())
    }

    @Test
    fun `paused activity suppresses every statistics mutation`() = runBlocking {
        LibraryPreferences.setActivityPaused(true)

        val rowId = repository.recordPlay(4001L)
        repository.recordSkip(4001L)
        repository.recordReplay(4001L)
        repository.recordComplete(4001L)
        repository.insertPlayHistory(4001L, 500L, 100L, true)
        repository.addPlayDuration(4001L, 700L)
        repository.updatePlayHistorySession(1L, 100L, true)

        assertEquals(-1L, rowId)
        assertNull(repository.getStatByHash(4001L))
        assertTrue(repository.getPlayHistoryByHash(4001L).isEmpty())
    }

    @Test
    fun `with-stat projections zero-fill songs without a stat row`() = runBlocking {
        insertAudio(7001L, "Played")
        insertAudio(7002L, "Unplayed")

        repository.recordPlay(7001L)
        repository.recordPlay(7001L)
        repository.recordSkip(7001L)

        val all = repository.getAllAudioWithStat().first()
        assertEquals(2, all.size)

        val played = all.first { it.audio.hash == 7001L }
        assertEquals(2, played.playCount)
        assertEquals(1, played.skipCount)
        assertTrue(played.lastPlayed > 0L)
        assertTrue(played.firstPlayed > 0L)
        assertTrue(played.lastSkipped > 0L)

        val unplayed = all.first { it.audio.hash == 7002L }
        assertEquals(0L, unplayed.lastPlayed)
        assertEquals(0, unplayed.playCount)
        assertEquals(0, unplayed.skipCount)
        assertEquals(0, unplayed.replayCount)
        assertEquals(0L, unplayed.totalPlayDuration)
        assertEquals(0, unplayed.completeCount)
        assertEquals(0L, unplayed.firstPlayed)
        assertEquals(0L, unplayed.lastSkipped)

        val mostPlayed = repository.getMostPlayedWithStat().first()
        assertEquals(listOf(7001L), mostPlayed.map { it.audio.hash })
        assertEquals(2, mostPlayed.first().playCount)

        val mostSkipped = repository.getMostSkippedWithStat().first()
        assertEquals(listOf(7001L), mostSkipped.map { it.audio.hash })
        assertEquals(1, mostSkipped.first().skipCount)

        val recentlyPlayed = repository.getRecentlyPlayedWithStat().first()
        assertEquals(listOf(7001L), recentlyPlayed.map { it.audio.hash })
    }

    private suspend fun insertAudio(hash: Long, title: String) {
        val audio = Audio().apply {
            this.hash = hash
            this.title = title
            this.duration = 1000L
            this.uri = "content://test/$hash"
            setAvailable(true)
        }
        withContext(Dispatchers.IO) {
            AudioDatabase.getInstance(context).audioDao()!!.insert(audio)
        }
    }

    /**
     * Clears the process-wide preference singleton so each Robolectric test starts from a
     * clean SharedPreferences instance instead of the previous test's application.
     */
    private fun resetSharedPreferences() {
        SharedPreferences::class.java.getDeclaredField("sharedPreferences").apply { isAccessible = true }.set(SharedPreferences, null)
        SharedPreferences.init(context)
    }

    /**
     * Room's singleton and the preference singleton outlive a single Robolectric test method;
     * close and forget them so each test opens a fresh database file.
     */
    private fun resetDatabaseSingleton() {
        val instanceField = AudioDatabase::class.java.getDeclaredField("instance").apply { isAccessible = true }
        (instanceField.get(null) as AudioDatabase?)?.let { db -> runCatching { db.close() } }
        instanceField.set(null, null)
        context.deleteDatabase("audio.db")
    }
}
