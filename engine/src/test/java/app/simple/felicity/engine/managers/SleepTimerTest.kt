package app.simple.felicity.engine.managers

import android.os.Looper
import app.simple.felicity.manager.SharedPreferences
import app.simple.felicity.preferences.PlayerPreferences
import app.simple.felicity.repository.models.Audio
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

/**
 * Covers the `finish_last_song` upgrade of the sleep timer (upstream #216).
 *
 * The countdown used to fire its action the moment it reached zero. With the toggle on, it now
 * arms [MediaPlaybackManager.pauseAfterCurrentSong] and lets the queue advance once more before
 * pausing. Two properties matter and neither is visible without a test:
 *
 *  - the flag has to count as "timer running", otherwise the UI forgets a pending stop;
 *  - cancelling the timer has to clear it, otherwise the app stops playback later for no reason.
 *
 * No player is attached here: the natural-advance branch only reads the queue list and calls a
 * null-safe pause.
 */
@RunWith(RobolectricTestRunner::class)
class SleepTimerTest {

    @Before
    fun setUp() {
        SharedPreferences.init(RuntimeEnvironment.getApplication())
        SharedPreferences.getSharedPreferences().edit().clear().commit()
        PlayerPreferences.setSleepTimerAction(PlayerPreferences.SLEEP_TIMER_ACTION_PAUSE)
        resetManager()
    }

    @After
    fun tearDown() {
        resetManager()
    }

    @Test
    fun `a pending stop after the current song counts as a running timer`() {
        MediaPlaybackManager.pauseAfterCurrentSong = true

        assertTrue(MediaPlaybackManager.isSleepTimerRunning())
        assertTrue(MediaPlaybackManager.sleepTimerStateFlow.value)
    }

    @Test
    fun `cancelling the timer clears the pending stop`() {
        MediaPlaybackManager.pauseAfterCurrentSong = true

        MediaPlaybackManager.stopSleepTimer()

        assertFalse(MediaPlaybackManager.pauseAfterCurrentSong)
        assertFalse(MediaPlaybackManager.isSleepTimerRunning())
        assertFalse(MediaPlaybackManager.sleepTimerStateFlow.value)
    }

    @Test
    fun `stop at the end of this song arms the same pending stop`() {
        MediaPlaybackManager.setSleepTimerSyncedWithSong(true)

        assertTrue(MediaPlaybackManager.isSleepTimerSyncedWithSong)
        assertTrue(MediaPlaybackManager.pauseAfterCurrentSong)
        assertTrue(MediaPlaybackManager.isSleepTimerRunning())

        MediaPlaybackManager.setSleepTimerSyncedWithSong(false)

        assertFalse(MediaPlaybackManager.isSleepTimerSyncedWithSong)
        assertFalse(MediaPlaybackManager.pauseAfterCurrentSong)
    }

    @Test
    fun `a zero length countdown does not start a timer`() {
        MediaPlaybackManager.setSleepTimer(0, 0, 0)

        assertFalse(MediaPlaybackManager.isSleepTimerRunning())
        assertEquals(0L, MediaPlaybackManager.sleepTimerRemainingMs)
    }

    @Test
    fun `a running countdown keeps the timer armed`() {
        MediaPlaybackManager.setSleepTimer(0, 1, 0)

        assertTrue(MediaPlaybackManager.isSleepTimerRunning())

        MediaPlaybackManager.stopSleepTimer()

        assertFalse(MediaPlaybackManager.isSleepTimerRunning())
    }

    @Test
    fun `a user seek keeps the pending stop armed`() {
        // Only the natural-advance callback may consume the flag; seekTo must not.
        MediaPlaybackManager.setSongs(listOf(song(1), song(2)))
        MediaPlaybackManager.pauseAfterCurrentSong = true

        MediaPlaybackManager.seekTo(0L)
        MediaPlaybackManager.seekTo(1L)

        assertTrue(MediaPlaybackManager.pauseAfterCurrentSong)
        assertTrue(MediaPlaybackManager.isSleepTimerRunning())
    }

    // ---------------------------------------------------------------------------------------------

    private fun resetManager() {
        MediaPlaybackManager.stopSleepTimer()
        MediaPlaybackManager.pauseAfterCurrentSong = false
        MediaPlaybackManager.setSongs(emptyList())
        drain()
    }

    /** Runs the Default half of setSongs, then whatever it posted back to the main looper. */
    private fun drain() {
        runBlocking { withContext(Dispatchers.Default) { } }
        shadowOf(Looper.getMainLooper()).idle()
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun song(id: Long) = Audio().apply {
        this.id = id
        hash = id * 1_000L
        name = "Song $id"
        title = "Song $id"
        uri = "content://track/$id"
    }
}
