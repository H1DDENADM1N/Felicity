package app.simple.felicity.dialogs.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The knob mappings used to be reachable only through `VolumeKnobInstrumentedTest`, i.e. only on a
 * device, and the device suite is not part of CI. They are pure arithmetic with no [android.view.View]
 * in sight, so they belong here where every pull request runs them.
 *
 * This matters more after the upstream volume-control toggle was removed (`abbc56cb`): the volume
 * sheet is now the *only* way to reach volume, speed, pitch and balance - the volume keys always open
 * it - so a wrong constant here is a wrong constant for the only path a user has.
 *
 * What is pinned:
 *
 *  - the centre (50) is neutral for every mapping, which is what keeps an untouched preference
 *    sounding untouched;
 *  - speed is logarithmic, not linear, and stays inside the 0.5x-2.0x range ExoPlayer accepts;
 *  - pitch follows the standard 2^(n/12) formula, so -12 st is exactly one octave down;
 *  - every mapping clamps instead of returning a value the engine cannot take;
 *  - the knob and the stored preference round trip, so reopening the sheet shows where you left it.
 */
class VolumeKnobMappingTest {

    private val delta = 1e-4f

    // ---------------------------------------------------------------------------------------------
    // Neutral centre
    // ---------------------------------------------------------------------------------------------

    @Test
    fun `the knob centre is neutral for every mapping`() {
        assertEquals("speed at the centre must be normal speed", 1f, VolumeKnob.knobValueToSpeed(50f), delta)
        assertEquals("pitch at the centre must be no shift", 0f, VolumeKnob.knobValueToPitchSemitones(50f), delta)
        assertEquals("pan at the centre must be balanced", 0f, VolumeKnob.knobValueToPan(50f), delta)
        assertEquals("bass at the centre must be flat", 0f, VolumeKnob.knobValueToBassDb(50f), delta)
        assertEquals("treble at the centre must be flat", 0f, VolumeKnob.knobValueToTrebleDb(50f), delta)
    }

    @Test
    fun `a neutral preference opens the knob at the centre`() {
        assertEquals(50f, VolumeKnob.speedToKnobValue(1f), delta)
        assertEquals(50f, VolumeKnob.pitchSemitonesToKnobValue(0f), delta)
        assertEquals(50f, VolumeKnob.panToKnobValue(0f), delta)
        assertEquals(50f, VolumeKnob.bassDbToKnobValue(0f), delta)
        assertEquals(50f, VolumeKnob.trebleDbToKnobValue(0f), delta)
    }

    // ---------------------------------------------------------------------------------------------
    // Speed
    // ---------------------------------------------------------------------------------------------

    @Test
    fun `speed follows the documented logarithmic curve`() {
        // speed = 2^((knob - 50) / 50): a quarter turn each way is a factor of sqrt(2).
        assertEquals(1.4142135f, VolumeKnob.knobValueToSpeed(75f), 1e-4f)
        assertEquals(0.70710677f, VolumeKnob.knobValueToSpeed(25f), 1e-4f)
        assertEquals(2f, VolumeKnob.knobValueToSpeed(100f), delta)
        assertEquals(0.5f, VolumeKnob.knobValueToSpeed(0f), delta)
    }

    @Test
    fun `speed is not linear`() {
        // The linear mapping would put a quarter turn at 1.5x; the log curve keeps the two halves
        // perceptually equal instead, and that is the point of the curve.
        assertNotEquals(1.5f, VolumeKnob.knobValueToSpeed(75f), 0.05f)
        assertEquals(
                "the two halves must mirror each other around 1x",
                1f / VolumeKnob.knobValueToSpeed(75f),
                VolumeKnob.knobValueToSpeed(25f),
                1e-4f
        )
    }

    @Test
    fun `speed clamps to the range the engine accepts`() {
        assertEquals(0.5f, VolumeKnob.knobValueToSpeed(-40f), delta)
        assertEquals(2f, VolumeKnob.knobValueToSpeed(140f), delta)
        // Speeds outside the band land on the end stops of the knob, not on a fractional stop.
        assertEquals(0f, VolumeKnob.speedToKnobValue(0.1f), delta)
        assertEquals(100f, VolumeKnob.speedToKnobValue(4f), delta)
    }

    @Test
    fun `speed and knob position round trip`() {
        var speed = 0.5f
        while (speed <= 2.0f) {
            val knob = VolumeKnob.speedToKnobValue(speed)
            assertEquals("speed $speed did not survive the round trip", speed, VolumeKnob.knobValueToSpeed(knob), 1e-3f)
            speed += 0.05f
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Pitch
    // ---------------------------------------------------------------------------------------------

    @Test
    fun `pitch is linear so each degree means the same number of semitones`() {
        assertEquals(12f, VolumeKnob.knobValueToPitchSemitones(100f), delta)
        assertEquals(-12f, VolumeKnob.knobValueToPitchSemitones(0f), delta)
        assertEquals(3f, VolumeKnob.knobValueToPitchSemitones(62.5f), delta)
        assertEquals(-12f, VolumeKnob.knobValueToPitchSemitones(-20f), delta)
        assertEquals(12f, VolumeKnob.knobValueToPitchSemitones(120f), delta)
    }

    @Test
    fun `pitch semitones and knob position round trip`() {
        var semitones = -12f
        while (semitones <= 12f) {
            val knob = VolumeKnob.pitchSemitonesToKnobValue(semitones)
            assertEquals(
                    "$semitones st did not survive the round trip",
                    semitones,
                    VolumeKnob.knobValueToPitchSemitones(knob),
                    1e-3f
            )
            semitones += 0.5f
        }
    }

    @Test
    fun `pitch multiplier follows the standard formula`() {
        // multiplier = 2^(n/12), the value ExoPlayer's PlaybackParameters wants.
        assertEquals(0.5f, VolumeKnob.pitchSemitonesToMultiplier(-12f), delta)
        assertEquals(1f, VolumeKnob.pitchSemitonesToMultiplier(0f), delta)
        assertEquals(2f, VolumeKnob.pitchSemitonesToMultiplier(12f), delta)
        assertEquals("7 st is a perfect fifth", 1.4983071f, VolumeKnob.pitchSemitonesToMultiplier(7f), 1e-3f)
    }

    @Test
    fun `pitch multiplier clamps two octaves beyond the knob range`() {
        assertEquals(2f, VolumeKnob.pitchSemitonesToMultiplier(24f), delta)
        assertEquals(0.5f, VolumeKnob.pitchSemitonesToMultiplier(-24f), delta)
    }

    // ---------------------------------------------------------------------------------------------
    // Balance / pan
    // ---------------------------------------------------------------------------------------------

    @Test
    fun `pan is symmetric around the centre`() {
        assertEquals(70f, VolumeKnob.panToKnobValue(0.4f), delta)
        assertEquals(30f, VolumeKnob.panToKnobValue(-0.4f), delta)
        assertEquals(100f, VolumeKnob.panToKnobValue(1f), delta)
        assertEquals(0f, VolumeKnob.panToKnobValue(-1f), delta)
        assertEquals(0.4f, VolumeKnob.knobValueToPan(70f), delta)
        assertEquals(-0.4f, VolumeKnob.knobValueToPan(30f), delta)
    }

    @Test
    fun `pan clamps to a hard left or hard right`() {
        assertEquals(1f, VolumeKnob.knobValueToPan(180f), delta)
        assertEquals(-1f, VolumeKnob.knobValueToPan(-80f), delta)
        assertEquals(100f, VolumeKnob.panToKnobValue(3f), delta)
        assertEquals(0f, VolumeKnob.panToKnobValue(-3f), delta)
    }

    @Test
    fun `pan and knob position round trip`() {
        var pan = -1f
        while (pan <= 1f) {
            val knob = VolumeKnob.panToKnobValue(pan)
            assertEquals("pan $pan did not survive the round trip", pan, VolumeKnob.knobValueToPan(knob), 1e-3f)
            pan += 0.1f
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Bass / treble
    // ---------------------------------------------------------------------------------------------

    @Test
    fun `bass and treble share the same dB curve`() {
        var knob = 0f
        while (knob <= 100f) {
            assertEquals(
                    "bass and treble diverged at knob $knob",
                    VolumeKnob.knobValueToBassDb(knob),
                    VolumeKnob.knobValueToTrebleDb(knob),
                    delta
            )
            assertEquals(
                    "bass and treble diverged coming back at knob $knob",
                    VolumeKnob.bassDbToKnobValue(knob),
                    VolumeKnob.trebleDbToKnobValue(knob),
                    delta
            )
            knob += 5f
        }
    }

    @Test
    fun `the dB curve spans the full plus minus twelve range`() {
        assertEquals(12f, VolumeKnob.knobValueToBassDb(100f), delta)
        assertEquals(-12f, VolumeKnob.knobValueToBassDb(0f), delta)
        assertEquals(6f, VolumeKnob.knobValueToTrebleDb(75f), delta)
        assertEquals(100f, VolumeKnob.bassDbToKnobValue(12f), delta)
        assertEquals(0f, VolumeKnob.bassDbToKnobValue(-12f), delta)
    }

    @Test
    fun `the dB curve clamps beyond the band edges`() {
        // The engine's tone controls top out at +-12 dB, so the knob must not hand it more.
        assertEquals(12f, VolumeKnob.knobValueToBassDb(160f), delta)
        assertEquals(-12f, VolumeKnob.knobValueToBassDb(-60f), delta)
        assertEquals(100f, VolumeKnob.bassDbToKnobValue(20f), delta)
        assertEquals(0f, VolumeKnob.trebleDbToKnobValue(-20f), delta)
    }

    @Test
    fun `bass and knob position round trip`() {
        var db = -12f
        while (db <= 12f) {
            val knob = VolumeKnob.bassDbToKnobValue(db)
            assertEquals("$db dB did not survive the round trip", db, VolumeKnob.knobValueToBassDb(knob), 1e-3f)
            db += 0.5f
        }
    }

    // ---------------------------------------------------------------------------------------------

    @Test
    fun `every mapping increases monotonically`() {
        val mappings = mapOf<String, (Float) -> Float>(
                "speed" to VolumeKnob::knobValueToSpeed,
                "pitch" to VolumeKnob::knobValueToPitchSemitones,
                "pan" to VolumeKnob::knobValueToPan,
                "bass" to VolumeKnob::knobValueToBassDb,
                "treble" to VolumeKnob::knobValueToTrebleDb
        )

        for ((name, mapping) in mappings) {
            var previous = mapping(0f)
            var knob = 1f
            while (knob <= 100f) {
                val current = mapping(knob)
                assertTrue("$name went backwards at knob $knob: $current <= $previous", current > previous)
                previous = current
                knob += 1f
            }
        }
    }
}
