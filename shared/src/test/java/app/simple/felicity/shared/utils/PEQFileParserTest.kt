package app.simple.felicity.shared.utils

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Runs on the JVM via Robolectric because [PEQFileParser] depends on Android's org.json.
 * Each test pins one of the interchangeable preset formats the parser advertises.
 */
@RunWith(RobolectricTestRunner::class)
class PEQFileParserTest {

    private val fallbackColor = 0x123456

    @Test
    fun `empty input yields null`() {
        assertNull(PEQFileParser.parse("   ", "empty.txt"))
    }

    @Test
    fun `prose is not mistaken for a preset`() {
        assertNull(PEQFileParser.parse("hello world\nthis is not an equalizer preset", "notes.txt"))
    }

    @Test
    fun `parses AutoEQ parametric text and skips OFF and unsupported filters`() {
        val text = """
            Preamp: -3.5 dB
            Filter 1: ON PK Fc 80 Hz Gain 4.2 dB Q 0.8
            Filter 2: ON LSC Fc 30 Hz Gain -5.0 dB Q 0.7
            Filter 3: ON HSC Fc 8000 Hz Gain -2.5 dB Q 0.7
            Filter 4: OFF PK Fc 400 Hz Gain 0.0 dB Q 1.0
            Filter 5: ON LP Fc 100 Hz Gain 0.0 dB Q 2.0
        """.trimIndent()

        val preset = PEQFileParser.parse(text, "crinacle.txt", fallbackColor)

        assertNotNull(preset)
        preset!!
        assertEquals("crinacle", preset.name)
        assertEquals(-3.5f, preset.preampDb, 0.001f)
        assertTrue(preset.isPeq)
        assertEquals(3, preset.bands.size)

        with(preset.bands[0]) {
            assertEquals(4.2f, gain, 0.001f)
            assertEquals(0.8f, q, 0.001f)
            assertEquals(80f, frequencyHz, 0.001f)
            assertEquals(0, type)
            assertEquals(fallbackColor, color)
        }
        assertEquals(1, preset.bands[1].type)
        assertEquals(2, preset.bands[2].type)
    }

    @Test
    fun `parametric text is parsed case-insensitively`() {
        val text = """
            preamp: 1.5 dB
            filter 1: on pk fc 250 hz gain 2.0 db q 1.4
        """.trimIndent()

        val preset = PEQFileParser.parse(text, "lower.txt", fallbackColor)!!

        assertEquals(1.5f, preset.preampDb, 0.001f)
        assertEquals(1, preset.bands.size)
        assertEquals(250f, preset.bands[0].frequencyHz, 0.001f)
        assertEquals(1.4f, preset.bands[0].q, 0.001f)
    }

    @Test
    fun `graphic EQ curve is downsampled to the band cap`() {
        val curve = (0 until 100).joinToString("; ") { i -> "${20 + i} ${i % 5 - 2}.0" }

        val preset = PEQFileParser.parse("Preamp: -4.5 dB\nGraphicEQ: $curve", "graphic.txt", fallbackColor)!!

        assertFalse(preset.isPeq)
        assertEquals(-4.5f, preset.preampDb, 0.001f)
        assertEquals(24, preset.bands.size)
        assertEquals(preset.bands.map { it.frequencyHz }.sorted(), preset.bands.map { it.frequencyHz })
        assertTrue(preset.bands.all { it.q == 1.0f })
    }

    @Test
    fun `json preset understands key aliases and skips disabled bands`() {
        val json = """
            {
              "presetName": "Bass Boost",
              "globalGain": -6.0,
              "bands": [
                {"fc": 105, "gain": 5.5, "q": 1.0},
                {"freq": 1000, "gain": -2.0, "enabled": false},
                {"hz": 8000, "gain": 2.0, "type": "HS"}
              ]
            }
        """.trimIndent()

        val preset = PEQFileParser.parse(json, "ignored.json", fallbackColor)!!

        assertEquals("Bass Boost", preset.name)
        assertEquals(-6.0f, preset.preampDb, 0.001f)
        assertEquals(2, preset.bands.size)
        assertEquals(105f, preset.bands[0].frequencyHz, 0.001f)
        assertEquals(2, preset.bands[1].type)
    }

    @Test
    fun `bare json band array falls back to the file name`() {
        val json = """[{"freq": 100, "gain": 1.0}, {"fc": 2000, "gain": -1.0}]"""

        val preset = PEQFileParser.parse(json, "MyPreset.json", fallbackColor)!!

        assertEquals("MyPreset", preset.name)
        assertEquals(2, preset.bands.size)
    }

    @Test
    fun `array of presets uses the first entry`() {
        val json = """
            [
              {"name": "First", "bands": [{"freq": 100, "gain": 1.0}]},
              {"name": "Second", "bands": [{"freq": 200, "gain": 2.0}]}
            ]
        """.trimIndent()

        val preset = PEQFileParser.parse(json, "ignored.json", fallbackColor)!!

        assertEquals("First", preset.name)
        assertEquals(1, preset.bands.size)
        assertEquals(100f, preset.bands[0].frequencyHz, 0.001f)
    }

    @Test
    fun `plain numeric rows are parsed as a csv fallback`() {
        val text = """
            20,1.0
            1000,-2.5,1.2
            20000,3.0
        """.trimIndent()

        val preset = PEQFileParser.parse(text, "response.csv", fallbackColor)!!

        assertEquals("response", preset.name)
        assertEquals(3, preset.bands.size)
        assertEquals(1.0f, preset.bands[0].q, 0.001f)
        assertEquals(1.2f, preset.bands[1].q, 0.001f)
        assertEquals(-2.5f, preset.bands[1].gain, 0.001f)
    }
}
