package app.simple.felicity.shared.utils

import app.simple.felicity.shared.utils.TimeUtils.toDynamicTimeString
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Pins the colon layout produced by [TimeUtils.toDynamicTimeString]: the leading unit is
 * unpadded, every lower unit is two digits, and trailing units only appear once a larger
 * unit exists.
 */
class TimeUtilsTest {

    @Test
    fun `zero renders as bare seconds`() {
        assertEquals("00", 0L.toDynamicTimeString())
    }

    @Test
    fun `seconds below a minute are zero padded`() {
        assertEquals("05", 5_000L.toDynamicTimeString())
        assertEquals("59", 59_000L.toDynamicTimeString())
    }

    @Test
    fun `minutes appear once a minute has elapsed`() {
        assertEquals("01:00", 60_000L.toDynamicTimeString())
        assertEquals("01:05", 65_000L.toDynamicTimeString())
    }

    @Test
    fun `hours appear once an hour has elapsed`() {
        assertEquals("01:00:00", 3_600_000L.toDynamicTimeString())
        assertEquals("12:34:56", ((12 * 3600 + 34 * 60 + 56) * 1000L).toDynamicTimeString())
    }

    @Test
    fun `days drop the zero padding of the leading unit`() {
        assertEquals("1:00:00:00", 86_400_000L.toDynamicTimeString())
        assertEquals("1:01:01:01", 90_061_000L.toDynamicTimeString())
        assertEquals("10:00:00:01", (10 * 86_400_000L + 1_000L).toDynamicTimeString())
    }
}
