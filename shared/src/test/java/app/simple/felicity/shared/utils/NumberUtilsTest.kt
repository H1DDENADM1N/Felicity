package app.simple.felicity.shared.utils

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NumberUtilsTest {

    @Test
    fun `rounds to the requested decimal places`() {
        assertEquals(123.46, NumberUtils.round(123.456, 2), 0.0)
        assertEquals(123.5, NumberUtils.round(123.456, 1), 0.0)
        assertEquals(123.0, NumberUtils.round(123.456, 0), 0.0)
    }

    @Test
    fun `ties round towards positive infinity`() {
        assertEquals(2.0, NumberUtils.round(1.5, 0), 0.0)
        assertEquals(-1.0, NumberUtils.round(-1.5, 0), 0.0)
    }

    @Test
    fun `zero places keeps the value integral`() {
        assertEquals(7.0, NumberUtils.round(7.0, 0), 0.0)
    }

    @Test
    fun `negative places yields NaN instead of throwing`() {
        assertTrue(NumberUtils.round(1.0, -1).isNaN())
    }
}
