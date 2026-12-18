package app.simple.felicity.engine.managers

import app.simple.felicity.repository.constants.MediaConstants
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Pure state-machine assertions for the engine transitions that #191 had to
 * verify by ear. No player, decoder or media file is involved: the only signals
 * under test are the intent flag and the reported state held by
 * [MediaPlaybackManager].
 *
 * This fork keeps playback intent independent of the instantaneous engine state
 * (see `27a0328d`): a track change pushes the reported state to BUFFERING, but the
 * user never paused, so every rebuild path must consult
 * [MediaPlaybackManager.resolvePlayWhenReady]. Upstream's original version of this
 * test drove intent through [MediaPlaybackManager.notifyPlaybackState], which no
 * longer writes the intent flag here — hence the split below: `setUserWantsPlayback`
 * drives intent, `notifyPlaybackState` drives the readiness signal.
 */
@RunWith(RobolectricTestRunner::class)
class PlaybackStateMachineTest {

    @Before
    fun setUp() {
        MediaPlaybackManager.setUserWantsPlayback(false)
        MediaPlaybackManager.setOriginKey(null)
        MediaPlaybackManager.notifyPlaybackState(MediaConstants.PLAYBACK_STOPPED)
    }

    @After
    fun tearDown() {
        MediaPlaybackManager.stopSeekPositionUpdates()
        MediaPlaybackManager.setUserWantsPlayback(false)
        MediaPlaybackManager.setOriginKey(null)
        MediaPlaybackManager.notifyPlaybackState(MediaConstants.PLAYBACK_STOPPED)
    }

    @Test
    fun `playing intent carries playback active`() {
        MediaPlaybackManager.setUserWantsPlayback(true)

        assertTrue(MediaPlaybackManager.isPlaybackActive())
    }

    @Test
    fun `rebuild resumes when intent is playing even if the old player reports paused`() {
        // The #191 regression: after an aborted crossfade the outgoing slot's
        // playWhenReady is false, but the user never paused. The rebuild decision the
        // service consults must therefore resume.
        MediaPlaybackManager.setUserWantsPlayback(true)

        assertTrue(MediaPlaybackManager.resolvePlayWhenReady(playerPlayWhenReady = false))
    }

    @Test
    fun `rebuild stays paused when the user paused and the old player reports paused`() {
        MediaPlaybackManager.setUserWantsPlayback(false)

        assertFalse(MediaPlaybackManager.resolvePlayWhenReady(playerPlayWhenReady = false))
    }

    @Test
    fun `rebuild honours an explicit play request from the old player`() {
        // playWhenReady on the outgoing player wins even if the stored intent is stale,
        // so an in-flight start is never dropped by the rebuild.
        MediaPlaybackManager.setUserWantsPlayback(false)

        assertTrue(MediaPlaybackManager.resolvePlayWhenReady(playerPlayWhenReady = true))
    }

    @Test
    fun `buffering during a decoder swap does not erase playback intent`() {
        // BUFFERING is what the service reports while a decoder swap rebuilds the
        // player at the saved position. It is not a user pause: the intent flag must
        // survive it, and the rebuild reads that intent. This is the whole reason the
        // fork decoupled userWantsPlayback from lastKnownPlaybackState.
        MediaPlaybackManager.setUserWantsPlayback(true)
        MediaPlaybackManager.notifyPlaybackState(MediaConstants.PLAYBACK_BUFFERING)

        assertTrue(MediaPlaybackManager.isPlaybackActive())
        assertTrue(MediaPlaybackManager.resolvePlayWhenReady(playerPlayWhenReady = false))
    }

    @Test
    fun `readiness follows the reported state, not the intent flag`() {
        // READY / PLAYING / PAUSED mean the decoder finished buffering and it is safe
        // to open the file (e.g. for waveform extraction). BUFFERING/STOPPED do not.
        MediaPlaybackManager.setUserWantsPlayback(false)

        MediaPlaybackManager.notifyPlaybackState(MediaConstants.PLAYBACK_BUFFERING)
        assertFalse(MediaPlaybackManager.isPlayerReady())

        MediaPlaybackManager.notifyPlaybackState(MediaConstants.PLAYBACK_PLAYING)
        assertTrue(MediaPlaybackManager.isPlayerReady())

        MediaPlaybackManager.notifyPlaybackState(MediaConstants.PLAYBACK_PAUSED)
        assertTrue(MediaPlaybackManager.isPlayerReady())
    }

    @Test
    fun `pause and resume across a rebuild follow the user intent`() {
        MediaPlaybackManager.setUserWantsPlayback(true)
        MediaPlaybackManager.setUserWantsPlayback(false)
        assertFalse(MediaPlaybackManager.isPlaybackActive())

        MediaPlaybackManager.setUserWantsPlayback(true)
        assertTrue(MediaPlaybackManager.isPlaybackActive())
    }

    @Test
    fun `origin key round-trips and can be cleared`() {
        assertNull(MediaPlaybackManager.getOriginKey())

        MediaPlaybackManager.setOriginKey("album:42")
        assertTrue(MediaPlaybackManager.getOriginKey() == "album:42")

        // Ordinary queue changes pass null, which must drop the attribution.
        MediaPlaybackManager.setOriginKey(null)
        assertNull(MediaPlaybackManager.getOriginKey())
    }
}
