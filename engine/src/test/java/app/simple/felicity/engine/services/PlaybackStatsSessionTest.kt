package app.simple.felicity.engine.services

import android.os.Looper
import app.simple.felicity.repository.repositories.SongStatRepository
import io.mockk.Runs
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.coVerifyOrder
import io.mockk.just
import io.mockk.mockk
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.lang.reflect.Field
import java.lang.reflect.Method

/**
 * Exercises the playback-session tracker inside [FelicityPlayerService] with a mocked
 * [SongStatRepository] and an Unsafe-allocated service (constructing it would load the native
 * audio engine). Flushes are invoked through the blocking entry point so every assertion runs
 * deterministically on the test thread.
 */
@RunWith(RobolectricTestRunner::class)
class PlaybackStatsSessionTest {

    private lateinit var service: FelicityPlayerService
    private lateinit var repository: SongStatRepository
    private val failures = mutableListOf<Throwable>()

    @Before
    fun setUp() {
        service = allocateWithoutConstructor()

        val scope = CoroutineScope(
                Dispatchers.Main.immediate + SupervisorJob() + CoroutineExceptionHandler { _, throwable ->
                    failures.add(throwable)
                }
        )
        field("serviceScope").set(service, scope)

        repository = mockk()
        field("songStatRepository").set(service, repository)
        coEvery { repository.recordComplete(any()) } just Runs
        coEvery { repository.recordPlay(any()) } returns 7L
        coEvery { repository.recordReplay(any()) } just Runs
        coEvery { repository.addPlayDuration(any(), any()) } just Runs
        coEvery { repository.updatePlayHistorySession(any(), any(), any()) } just Runs
    }

    @After
    fun tearDown() {
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue("Coroutine failures: $failures", failures.isEmpty())
        failures.clear()
    }

    @Test
    fun `flush below the threshold records nothing`() {
        setSession(hash = 501L, listenedMs = 8_999L, durationMs = 30_000L)

        invokeFlush(completed = false)

        coVerify(exactly = 0) { repository.recordPlay(any()) }
        coVerify(exactly = 0) { repository.updatePlayHistorySession(any(), any(), any()) }
        coVerify(exactly = 0) { repository.addPlayDuration(any(), any()) }
        assertFalse(booleanField("sessionPlayRecorded"))
    }

    @Test
    fun `flush at the threshold records the play and the history session`() {
        setSession(hash = 502L, listenedMs = 9_000L, durationMs = 30_000L)
        coEvery { repository.recordPlay(502L) } returns 21L

        invokeFlush(completed = false)

        coVerify(exactly = 1) { repository.recordPlay(502L) }
        coVerify(exactly = 1) { repository.updatePlayHistorySession(21L, 9_000L, false) }
        assertTrue(booleanField("sessionPlayRecorded"))
    }

    @Test
    fun `flush below the threshold still adds already measured duration`() {
        setSession(hash = 503L, listenedMs = 2_000L, durationMs = 30_000L, unflushedMs = 2_000L)

        invokeFlush(completed = false)

        coVerify(exactly = 1) { repository.addPlayDuration(503L, 2_000L) }
        coVerify(exactly = 0) { repository.recordPlay(any()) }
    }

    @Test
    fun `completed track that was never heard records neither play nor completion`() {
        setSession(hash = 504L, listenedMs = 0L, durationMs = 30_000L, heard = false)

        invokeFlush(completed = true)

        coVerify(exactly = 0) { repository.recordComplete(any()) }
        coVerify(exactly = 0) { repository.recordPlay(any()) }
        coVerify(exactly = 0) { repository.updatePlayHistorySession(any(), any(), any()) }
        assertFalse(booleanField("sessionCompleteRecorded"))
        assertFalse(booleanField("sessionPlayRecorded"))
    }

    @Test
    fun `heard completed track records completion play and history exactly once per session`() {
        setSession(hash = 505L, listenedMs = 10_000L, durationMs = 30_000L)
        coEvery { repository.recordPlay(505L) } returns 31L

        invokeFlush(completed = true)
        // A repeated flush of the same session must not duplicate any stat.
        invokeFlush(completed = true)

        coVerify(exactly = 1) { repository.recordComplete(505L) }
        coVerify(exactly = 1) { repository.recordPlay(505L) }
        coVerify(exactly = 1) { repository.updatePlayHistorySession(31L, 10_000L, true) }
        assertTrue(booleanField("sessionCompleteRecorded"))
        assertTrue(booleanField("sessionPlayRecorded"))
    }

    @Test
    fun `pending replay is recorded alongside the first qualified play`() {
        setSession(hash = 506L, listenedMs = 9_000L, durationMs = 30_000L, pendingReplay = true)
        coEvery { repository.recordPlay(506L) } returns 41L

        invokeFlush(completed = false)

        coVerifyOrder {
            repository.recordPlay(506L)
            repository.recordReplay(506L)
            repository.updatePlayHistorySession(41L, 9_000L, false)
        }
        assertFalse(booleanField("sessionPendingReplay"))
    }

    @Test
    fun `suppressed play write skips replay and history update`() {
        // SongStatRepository returns -1 when the activity is paused and the write was skipped.
        setSession(hash = 507L, listenedMs = 9_000L, durationMs = 30_000L, pendingReplay = true)
        coEvery { repository.recordPlay(507L) } returns -1L

        invokeFlush(completed = false)

        coVerify(exactly = 1) { repository.recordPlay(507L) }
        coVerify(exactly = 0) { repository.recordReplay(any()) }
        coVerify(exactly = 0) { repository.updatePlayHistorySession(any(), any(), any()) }
    }

    @Test
    fun `rebuilding the player suppresses the flush entirely`() {
        field("isRebuildingPlayer").setBoolean(service, true)
        setSession(hash = 508L, listenedMs = 20_000L, durationMs = 30_000L, unflushedMs = 20_000L)

        invokeFlush(completed = true)

        coVerify(exactly = 0) { repository.recordComplete(any()) }
        coVerify(exactly = 0) { repository.recordPlay(any()) }
        coVerify(exactly = 0) { repository.addPlayDuration(any(), any()) }
        assertFalse(booleanField("sessionPlayRecorded"))
        assertFalse(booleanField("sessionCompleteRecorded"))
    }

    @Test
    fun `finalizeSession clears the active session so a later finalize cannot record again`() {
        setSession(hash = 509L, listenedMs = 0L, durationMs = 30_000L, heard = false)

        invokeFinalize(completed = false)
        assertEquals(0L, field("sessionAudioHash").getLong(service))

        // The session is gone now, so even a completed finalize is a no-op.
        invokeFinalize(completed = true)
        coVerify(exactly = 0) { repository.recordComplete(any()) }
        coVerify(exactly = 0) { repository.recordPlay(any()) }
        coVerify(exactly = 0) { repository.updatePlayHistorySession(any(), any(), any()) }
    }

    private fun setSession(
            hash: Long,
            listenedMs: Long,
            durationMs: Long,
            heard: Boolean = true,
            pendingReplay: Boolean = false,
            unflushedMs: Long = 0L
    ) {
        field("sessionAudioHash").setLong(service, hash)
        field("sessionListenedMs").setLong(service, listenedMs)
        field("currentItemDurationMs").setLong(service, durationMs)
        field("sessionHeard").setBoolean(service, heard)
        field("sessionPendingReplay").setBoolean(service, pendingReplay)
        field("sessionUnflushedDurationMs").setLong(service, unflushedMs)
    }

    private fun invokeFlush(completed: Boolean) {
        val method: Method = FelicityPlayerService::class.java.getDeclaredMethod(
                "flushSessionDurationAndCheckThreshold",
                Boolean::class.javaPrimitiveType,
                Boolean::class.javaPrimitiveType
        )
        method.isAccessible = true
        method.invoke(service, completed, true)
    }

    private fun invokeFinalize(completed: Boolean) {
        val method: Method = FelicityPlayerService::class.java.getDeclaredMethod(
                "finalizeSession",
                Boolean::class.javaPrimitiveType
        )
        method.isAccessible = true
        method.invoke(service, completed)
    }

    private fun booleanField(name: String): Boolean {
        return field(name).getBoolean(service)
    }

    private fun field(name: String): Field {
        return FelicityPlayerService::class.java.getDeclaredField(name).apply { isAccessible = true }
    }

    private fun allocateWithoutConstructor(): FelicityPlayerService {
        val unsafeClass = Class.forName("sun.misc.Unsafe")
        val theUnsafe = unsafeClass.getDeclaredField("theUnsafe").apply { isAccessible = true }.get(null)
        val allocateInstance = unsafeClass.getMethod("allocateInstance", Class::class.java)
        return allocateInstance.invoke(theUnsafe, FelicityPlayerService::class.java) as FelicityPlayerService
    }
}
