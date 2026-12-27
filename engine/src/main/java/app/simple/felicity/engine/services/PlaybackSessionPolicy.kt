package app.simple.felicity.engine.services

/**
 * Pure decision rules for the playback-statistics session tracker that lives in
 * [FelicityPlayerService]. Kept outside the service so the thresholds and completion
 * gating can be unit tested without a player, coroutine scope or database.
 */
object PlaybackSessionPolicy {

    /**
     * How long a track must actually have been heard before a play is recorded:
     * 30% of the track duration, capped at 15 seconds and never below 3 seconds.
     * Unknown durations fall back to the upper bound.
     */
    fun recordPlayThresholdMs(durationMs: Long): Long {
        return minOf(15_000L, if (durationMs > 0) (durationMs * 0.30).toLong() else 15_000L)
                .coerceAtLeast(3_000L)
    }

    /**
     * A session counts as complete only when playback reached the end of a track that
     * actually produced audio at least once, or when a previous flush already recorded it.
     */
    fun isComplete(completed: Boolean, heard: Boolean, alreadyRecorded: Boolean): Boolean {
        return (completed && heard) || alreadyRecorded
    }

    /**
     * Whether the session should record a play: it must not have been recorded yet and either
     * the listened time crossed [recordPlayThresholdMs] or the session already counts as complete.
     */
    fun shouldRecordPlay(
            listenedMs: Long,
            durationMs: Long,
            isComplete: Boolean,
            alreadyRecorded: Boolean
    ): Boolean {
        return !alreadyRecorded && (listenedMs >= recordPlayThresholdMs(durationMs) || isComplete)
    }
}

/**
 * Guards the decoder-failure fallback loop against spinning forever when every item in the
 * queue fails (for example, storage unmounted). Mirrors the historical behaviour of the
 * failure counter previously inlined in [FelicityPlayerService]:
 *
 * - while paused, failures neither advance the counter nor trigger a skip;
 * - every track that reaches `STATE_READY` resets the counter;
 * - once `mediaItemCount` consecutive tracks have failed, the caller is told to pause and the
 *   counter resets so a later attempt starts from zero.
 */
class PlaybackFailureGuard {

    var consecutiveFailures: Int = 0
        private set

    /** A track became ready, so the previous failures no longer form a run. */
    fun onTrackReady() {
        consecutiveFailures = 0
    }

    /**
     * Records a failure. Returns true when the whole queue has failed and playback should be
     * paused instead of skipping to another item. A paused player is left untouched.
     */
    fun onFailure(playWhenReady: Boolean, mediaItemCount: Int): Boolean {
        if (!playWhenReady) return false
        if (++consecutiveFailures >= mediaItemCount) {
            consecutiveFailures = 0
            return true
        }
        return false
    }
}
