package app.simple.felicity.repository.models

import android.os.Parcel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * `Audio` crosses configuration changes and process boundaries through [Parcel], so its
 * constructor and `writeToParcel` are a hand-maintained pair of column lists.
 *
 * The five `*_normalized` columns were added to both lists in one go; a single missing
 * `writeString` would not crash — the field would quietly come back as null after a rotation
 * and that song would stop matching searches until the next full scan. This pins the pair,
 * including the hazard case of a legitimate null.
 */
@RunWith(RobolectricTestRunner::class)
class AudioParcelableRoundTripTest {

    @Test
    fun `round trip keeps the normalised search columns`() {
        val original = Audio().apply {
            id = 21L
            hash = 53_000_001L
            track = 7
            title = "Björk"
            titleNormalized = "bjork"
            artist = "Sigur Rós"
            artistNormalized = "sigur ros"
            album = "Ágætis byrjun"
            albumNormalized = "agaetis byrjun"
            genre = "Post-Róck"
            genreNormalized = "post-rock"
            composer = "Jón Þór Birgisson"
            composerNormalized = "jon por birgisson"
        }

        val restored = roundTrip(original)

        assertEquals("Björk", restored.title)
        assertEquals("bjork", restored.titleNormalized)
        assertEquals("Sigur Rós", restored.artist)
        assertEquals("sigur ros", restored.artistNormalized)
        assertEquals("Ágætis byrjun", restored.album)
        assertEquals("agaetis byrjun", restored.albumNormalized)
        assertEquals("Post-Róck", restored.genre)
        assertEquals("post-rock", restored.genreNormalized)
        assertEquals("Jón Þór Birgisson", restored.composer)
        assertEquals("jon por birgisson", restored.composerNormalized)
        // A field that is not part of the five still has to survive, which is what catches a
        // missing or duplicated entry anywhere in the middle of the pair.
        assertEquals(7, restored.track)
    }

    @Test
    fun `a missing normalised column stays null`() {
        val original = Audio().apply {
            id = 22L
            hash = 53_000_002L
            title = null
            titleNormalized = null
        }

        val restored = roundTrip(original)

        assertNull(restored.title)
        assertNull(restored.titleNormalized)
    }

    private fun roundTrip(audio: Audio): Audio {
        val parcel = Parcel.obtain()
        try {
            audio.writeToParcel(parcel, 0)
            parcel.setDataPosition(0)
            return Audio.CREATOR.createFromParcel(parcel)
        } finally {
            parcel.recycle()
        }
    }
}
