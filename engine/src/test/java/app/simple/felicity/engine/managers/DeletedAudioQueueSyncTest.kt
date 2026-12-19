package app.simple.felicity.engine.managers

import android.os.Looper
import app.simple.felicity.manager.SharedPreferences
import app.simple.felicity.preferences.ShufflePreferences
import app.simple.felicity.repository.database.instances.AudioDatabase
import app.simple.felicity.repository.models.Audio
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

/**
 * P0 coverage for upstream `ae4e99d3` ("sync deleted entries with active queue").
 *
 * The upstream change made [MediaPlaybackManager] collect
 * [AudioDatabase.deletedAudioFlow] in its `init` block and call
 * [MediaPlaybackManager.removeQueueItemSilently] for every deleted id. That is a
 * cross-module event chain (loader emits -> manager removes) with no player involved,
 * so it is fully testable with Robolectric: emit an id list, drain the main looper so
 * the collector's `songs.indices.reversed()` loop runs, and assert the resulting queue.
 *
 * Isolation: the collector lives in the `MediaPlaybackManager` object and the flow is a
 * companion-level singleton, both shared across test methods in this class. Every test
 * therefore starts and ends with an empty queue, shuffle is forced off so `setSongs`
 * keeps the supplied order, and [setUp] performs a real deletion handshake to prove the
 * collector is subscribed before the test body runs. Assertions use [drainUntil] rather
 * than a fixed sleep so they are deterministic under full-suite ordering.
 */
@RunWith(RobolectricTestRunner::class)
class DeletedAudioQueueSyncTest {

    @Before
    fun setUp() {
        SharedPreferences.init(RuntimeEnvironment.getApplication())
        SharedPreferences.getSharedPreferences().edit().clear().commit()
        ShufflePreferences.setShuffleEnabled(false)
        // First touch of the object starts the deletedAudioFlow collector on the main looper.
        MediaPlaybackManager.setSongs(emptyList())
        drain(3)

        // Handshake: a real delete must take effect, otherwise the collector is not
        // subscribed yet and every assertion below would race it.
        setQueue(1, 2)
        emitDeleted(2L)
        awaitQueue(1L)
    }

    @After
    fun tearDown() {
        MediaPlaybackManager.setSongs(emptyList())
        drain(3)
        SharedPreferences.getSharedPreferences().edit().clear().commit()
    }

    @Test
    fun `a deleted id is removed from the middle of the queue`() {
        setQueue(1, 2, 3)

        emitDeleted(2L)
        awaitQueue(1, 3)
    }

    @Test
    fun `multiple deleted ids are removed without shifting indices`() {
        setQueue(1, 2, 3, 4, 5)

        // Upstream iterates songs.indices.reversed() precisely so two removals in one
        // emission cannot shift the second target out from under the loop.
        emitDeleted(2L, 4L)
        awaitQueue(1, 3, 5)
    }

    @Test
    fun `deleting the current song keeps the position on the next track`() {
        setQueue(1, 2, 3)
        MediaPlaybackManager.setSongs(listOf(song(1), song(2), song(3)), position = 1)
        drain(3)
        assertEquals(2L, MediaPlaybackManager.getCurrentSongId())

        emitDeleted(2L)
        awaitQueue(1, 3)
        assertEquals(3L, MediaPlaybackManager.getCurrentSongId())
        assertEquals(1, MediaPlaybackManager.getCurrentSongPosition())
    }

    @Test
    fun `an unknown deleted id leaves the queue intact`() {
        setQueue(1, 2, 3)

        emitDeleted(99L)
        // The handshake in setUp already proved the collector is live, so a stable queue
        // here means the unknown id was genuinely ignored.
        drain(3)
        awaitQueue(1, 2, 3)
    }

    @Test
    fun `deleting every song empties the queue`() {
        setQueue(1, 2)

        emitDeleted(1L, 2L)
        awaitQueue() // empty
        assertEquals(0, MediaPlaybackManager.getCurrentSongPosition())
    }

    private fun queueIds() = MediaPlaybackManager.getSongs().map { it.id }

    private fun setQueue(vararg ids: Long) {
        MediaPlaybackManager.setSongs(ids.map { song(it) })
        drain(3)
    }

    /**
     * Emits from a background coroutine and drives the main looper until emit() returns.
     * Emitting from the test thread directly would suspend the test thread waiting for the
     * Main.immediate collector while that same thread is the one responsible for idling
     * the looper — a deadlock. emit() returning only means the value reached the flow;
     * [awaitQueue] / [drainUntil] are what guarantee the collector actually processed it.
     */
    private fun emitDeleted(vararg ids: Long) {
        var failure: Throwable? = null
        val done = CompletableDeferred<Unit>()
        val emitter = CoroutineScope(SupervisorJob() + Dispatchers.Default).launch {
            try {
                AudioDatabase.emitDeletedAudio(ids.toList())
                done.complete(Unit)
            } catch (t: Throwable) {
                failure = t
                done.completeExceptionally(t)
            }
        }
        val deadline = System.currentTimeMillis() + 2_000L
        while (!done.isCompleted && System.currentTimeMillis() < deadline) {
            Thread.sleep(5)
            shadowOf(Looper.getMainLooper()).idle()
        }
        if (failure != null) throw AssertionError("emitDeletedAudio threw", failure)
        check(done.isCompleted) { "emitDeletedAudio did not complete" }
        emitter.cancel()
    }

    /** Drives the main looper until [predicate] holds or a timeout, then asserts it holds. */
    private fun drainUntil(timeoutMs: Long = 2_000L, predicate: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!predicate() && System.currentTimeMillis() < deadline) {
            Thread.sleep(5)
            shadowOf(Looper.getMainLooper()).idle()
        }
        check(predicate()) { "condition not met within ${timeoutMs}ms" }
    }

    private fun awaitQueue(vararg expected: Long) {
        val exp = expected.toList()
        drainUntil { queueIds() == exp }
        assertEquals(exp, queueIds())
    }

    private fun song(id: Long) = Audio().apply {
        this.id = id
        hash = id * 1_000L
        name = "Song $id"
        title = "Song $id"
        uri = "content://track/$id"
    }

    /** Lets Default-dispatcher prep finish, then drives the main-looper collector and its launches. */
    private fun drain(rounds: Int = 3) {
        repeat(rounds) {
            runBlocking { kotlinx.coroutines.withContext(Dispatchers.Default) { } }
            shadowOf(Looper.getMainLooper()).idle()
        }
        shadowOf(Looper.getMainLooper()).idle()
    }
}
