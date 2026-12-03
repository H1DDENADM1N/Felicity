package app.simple.felicity.preferences

import app.simple.felicity.manager.SharedPreferences
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * Pins the queue drag-lock preference added by upstream #200. The default matters:
 * a queue that was never locked has to stay drag-to-reorder friendly, and the toggle
 * has to survive leaving and re-entering the queue panel.
 */
@RunWith(RobolectricTestRunner::class)
class PlayerPreferencesTest {

    @Before
    fun setUp() {
        val context = RuntimeEnvironment.getApplication()
        SharedPreferences.init(context)
        SharedPreferences.getSharedPreferences().edit().clear().commit()
    }

    @Test
    fun `queue is unlocked until the user locks it`() {
        assertFalse(PlayerPreferences.isQueueLocked())
    }

    @Test
    fun `lock toggle round trips`() {
        PlayerPreferences.setQueueLocked(true)
        assertTrue(PlayerPreferences.isQueueLocked())

        PlayerPreferences.setQueueLocked(false)
        assertFalse(PlayerPreferences.isQueueLocked())
    }

    @Test
    fun `lock is persisted under its own key`() {
        PlayerPreferences.setQueueLocked(true)

        val persisted = SharedPreferences.getSharedPreferences()
                .getBoolean(PlayerPreferences.QUEUE_LOCKED, false)

        assertTrue(persisted)
    }

    @Test
    fun `clearing unrelated preferences does not unlock the queue`() {
        PlayerPreferences.setQueueLocked(true)
        PlayerPreferences.setRepeatMode(2)

        assertTrue(PlayerPreferences.isQueueLocked())

        PlayerPreferences.setRepeatMode(0)

        assertTrue(PlayerPreferences.isQueueLocked())
    }

    @Test
    fun `finish last song is off until the sleep timer opts in`() {
        // Default false matters: a countdown must stop on time until the user asks otherwise.
        assertFalse(PlayerPreferences.isFinishLastSong())
    }

    @Test
    fun `finish last song toggles independently of the other player preferences`() {
        PlayerPreferences.setFinishLastSong(true)
        assertTrue(PlayerPreferences.isFinishLastSong())

        PlayerPreferences.setRepeatMode(2)
        PlayerPreferences.setQueueLocked(true)
        assertTrue(PlayerPreferences.isFinishLastSong())

        PlayerPreferences.setFinishLastSong(false)
        assertFalse(PlayerPreferences.isFinishLastSong())
        assertTrue(PlayerPreferences.isQueueLocked())
    }
}
