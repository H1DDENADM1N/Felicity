package app.simple.felicity.engine.audio

import androidx.media3.common.C
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Pins the big-endian -> little-endian conversion that used to be private to
 * [VirtualAudioSink]. It is the only thing standing between an AIFF/AIFC file and
 * white noise: the extractor declares `ENCODING_PCM_*_BIG_ENDIAN`, and every processor
 * plus `convert()` reads little-endian.
 *
 * The sink itself cannot be constructed off-device (its mixer pulls in a JNI-loaded
 * processor), which is why the conversion lives in [PcmEndian] as a pure object.
 */
class PcmEndianTest {

    @Test
    fun `big-endian encodings map to their little-endian counterpart`() {
        assertEquals(C.ENCODING_PCM_16BIT, PcmEndian.toLittleEndian(C.ENCODING_PCM_16BIT_BIG_ENDIAN))
        assertEquals(C.ENCODING_PCM_24BIT, PcmEndian.toLittleEndian(C.ENCODING_PCM_24BIT_BIG_ENDIAN))
        assertEquals(C.ENCODING_PCM_32BIT, PcmEndian.toLittleEndian(C.ENCODING_PCM_32BIT_BIG_ENDIAN))
    }

    @Test
    fun `already little-endian encodings pass through untouched`() {
        for (encoding in intArrayOf(
                        C.ENCODING_PCM_8BIT,
                        C.ENCODING_PCM_16BIT,
                        C.ENCODING_PCM_24BIT,
                        C.ENCODING_PCM_32BIT,
                        C.ENCODING_PCM_FLOAT
                )) {
            assertEquals(encoding, PcmEndian.toLittleEndian(encoding))
        }
    }

    @Test
    fun `bytes per sample follows the little-endian encoding`() {
        assertEquals(1, PcmEndian.bytesPerSample(C.ENCODING_PCM_8BIT))
        assertEquals(2, PcmEndian.bytesPerSample(C.ENCODING_PCM_16BIT))
        assertEquals(3, PcmEndian.bytesPerSample(C.ENCODING_PCM_24BIT))
        assertEquals(4, PcmEndian.bytesPerSample(C.ENCODING_PCM_32BIT))
        assertEquals(4, PcmEndian.bytesPerSample(C.ENCODING_PCM_FLOAT))
    }

    @Test
    fun `16-bit samples are swapped pairwise`() {
        val swapped = PcmEndian.swap(buffer(0x01, 0x02, 0x03, 0x04), 2)

        assertArrayEquals(byteArrayOf(0x02, 0x01, 0x04, 0x03), bytes(swapped))
    }

    @Test
    fun `24-bit samples are reversed as three-byte groups`() {
        val swapped = PcmEndian.swap(buffer(0x01, 0x02, 0x03, 0x04, 0x05, 0x06), 3)

        assertArrayEquals(byteArrayOf(0x03, 0x02, 0x01, 0x06, 0x05, 0x04), bytes(swapped))
    }

    @Test
    fun `32-bit samples are reversed as four-byte groups`() {
        val swapped = PcmEndian.swap(buffer(0x01, 0x02, 0x03, 0x04), 4)

        assertArrayEquals(byteArrayOf(0x04, 0x03, 0x02, 0x01), bytes(swapped))
    }

    @Test
    fun `a trailing partial sample is dropped instead of shifting the stream`() {
        // 5 bytes of 16-bit audio: two whole samples plus one leftover byte.
        val swapped = PcmEndian.swap(buffer(0x01, 0x02, 0x03, 0x04, 0x05), 2)

        assertArrayEquals(byteArrayOf(0x02, 0x01, 0x04, 0x03), bytes(swapped))
    }

    @Test
    fun `the source buffer is consumed so the renderer never re-reads it`() {
        val source = buffer(0x01, 0x02, 0x03, 0x04)

        PcmEndian.swap(source, 2)

        assertEquals(source.limit(), source.position())
    }

    @Test
    fun `the swapped buffer starts at its first sample`() {
        val swapped = PcmEndian.swap(buffer(0x01, 0x02), 2)

        assertEquals(0, swapped.position())
        assertEquals(2, swapped.remaining())
        assertEquals(ByteOrder.LITTLE_ENDIAN, swapped.order())
    }

    @Test(expected = IllegalArgumentException::class)
    fun `single byte samples have nothing to swap`() {
        PcmEndian.swap(buffer(0x01, 0x02), 1)
    }

    private fun buffer(vararg values: Int): ByteBuffer {
        val buffer = ByteBuffer.allocate(values.size).order(ByteOrder.BIG_ENDIAN)
        values.forEach { buffer.put(it.toByte()) }
        buffer.flip()
        return buffer
    }

    private fun bytes(buffer: ByteBuffer): ByteArray {
        val copy = ByteArray(buffer.remaining())
        buffer.duplicate().get(copy)
        return copy
    }
}
