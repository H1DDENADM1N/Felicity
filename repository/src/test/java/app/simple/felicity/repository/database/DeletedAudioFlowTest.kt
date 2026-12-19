package app.simple.felicity.repository.database

import app.simple.felicity.repository.database.instances.AudioDatabase
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.onSubscription
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * P1 contract for the deleted-audio event bus added by upstream `ae4e99d3`.
 *
 * [AudioDatabase.deletedAudioFlow] is a companion-level (process-wide) `SharedFlow`
 * with `replay = 0` and `extraBufferCapacity = 1`. The engine's queue sync depends on
 * one property that matters here:
 *
 *  - whatever id list the loader emits is delivered to an active subscriber unchanged,
 *    including an empty list (nothing to delete).
 *
 * Isolation: the flow outlives any single test because it lives in the companion object.
 * Every test therefore uses a fresh collector started on [Dispatchers.Default], waits for
 * the [onSubscription] handshake so the emitter never races the subscriber, and cancels
 * the collector in a `finally` so no orphan subscriber leaks into the next test.
 */
class DeletedAudioFlowTest {

    @Test
    fun `emitted ids reach an active collector unchanged`() = runBlocking {
        val subscribed = CompletableDeferred<Unit>()
        val events = Channel<List<Long>>(Channel.UNLIMITED)
        val collector = launch(Dispatchers.Default) {
            AudioDatabase.deletedAudioFlow
                    .onSubscription { subscribed.complete(Unit) }
                    .collect { events.send(it) }
        }

        try {
            subscribed.await()

            val ids = listOf(11L, 22L, 33L)
            AudioDatabase.emitDeletedAudio(ids)

            assertEquals(ids, withTimeout(1_000L) { events.receive() })
        } finally {
            collector.cancel()
        }
    }

    @Test
    fun `an empty id list is delivered as an empty list`() = runBlocking {
        val subscribed = CompletableDeferred<Unit>()
        val events = Channel<List<Long>>(Channel.UNLIMITED)
        val collector = launch(Dispatchers.Default) {
            AudioDatabase.deletedAudioFlow
                    .onSubscription { subscribed.complete(Unit) }
                    .collect { events.send(it) }
        }

        try {
            subscribed.await()

            AudioDatabase.emitDeletedAudio(emptyList())

            assertEquals(emptyList<Long>(), withTimeout(1_000L) { events.receive() })
        } finally {
            collector.cancel()
        }
    }
}
