package app.simple.felicity.engine.extractors

import androidx.media3.common.C
import androidx.media3.common.DataReader
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.ParserException
import androidx.media3.common.util.ParsableByteArray
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorInput
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.PositionHolder
import androidx.media3.extractor.SeekMap
import androidx.media3.extractor.TrackOutput
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.math.BigInteger

/**
 * Covers the AIFF/AIFC container added by upstream #196 era (AiffExtractor).
 *
 * The interesting part is not that a plain 16-bit file parses: it is the encoding the extractor
 * declares, because [app.simple.felicity.engine.audio.VirtualAudioSink] decides from that whether
 * to byte-swap the PCM. A wrong ENCODING_PCM_*_BIG_ENDIAN here plays as loud white noise instead
 * of failing, so every path is pinned on the declared format and on the emitted sample bytes.
 */
@RunWith(RobolectricTestRunner::class)
class AiffExtractorTest {

    // ---------------------------------------------------------------------------------------------
    // sniff
    // ---------------------------------------------------------------------------------------------

    @Test
    fun `sniff accepts aiff and aifc only`() {
        assertTrue(AiffExtractor().sniff(FakeInput(aiff("AIFF", comm(1, 0, 16, 44_100)))))
        assertTrue(AiffExtractor().sniff(FakeInput(aiff("AIFC", comm(1, 0, 16, 44_100, "sowt")))))
        assertFalse(AiffExtractor().sniff(FakeInput(wavHeader())))
        assertFalse(AiffExtractor().sniff(FakeInput(ByteArray(4))))
    }

    // ---------------------------------------------------------------------------------------------
    // PCM encodings
    // ---------------------------------------------------------------------------------------------

    @Test
    fun `classic aiff 16-bit stereo is declared as big-endian pcm`() {
        val samples = ByteArray(16) { it.toByte() }
        val output = parse(aiff("AIFF", comm(2, 4, 16, 44_100), ssnd(samples)))

        assertEquals(MimeTypes.AUDIO_RAW, output.format.sampleMimeType)
        assertEquals("audio/aiff", output.format.containerMimeType)
        assertEquals(2, output.format.channelCount)
        assertEquals(44_100, output.format.sampleRate)
        assertEquals(C.ENCODING_PCM_16BIT_BIG_ENDIAN, output.format.pcmEncoding)

        // The extractor does not swap: that is the sink's job. Bytes must come out untouched.
        assertEquals(samples.toList(), output.track.samples.toByteArray().toList())

        // 4 frames at 44.1 kHz, truncated to whole microseconds.
        assertEquals(90L, output.seekMap.durationUs)
    }

    @Test
    fun `aifc sowt is declared as little-endian and keeps its container mime`() {
        val output = parse(aiff("AIFC", comm(1, 2, 16, 48_000, "sowt"), ssnd(ByteArray(4))))

        assertEquals("audio/aifc", output.format.containerMimeType)
        assertEquals(C.ENCODING_PCM_16BIT, output.format.pcmEncoding)
    }

    @Test
    fun `aifc none at 24-bit is declared as 24-bit big-endian`() {
        val output = parse(aiff("AIFC", comm(1, 1, 24, 96_000, "NONE"), ssnd(ByteArray(3))))

        assertEquals(C.ENCODING_PCM_24BIT_BIG_ENDIAN, output.format.pcmEncoding)
    }

    @Test
    fun `8-bit samples are converted to unsigned pcm`() {
        // Signed 8-bit: 0x00 (0), 0x7F (+127), 0x80 (-128), 0xFF (-1) -> flipped sign bit.
        val output = parse(aiff("AIFF", comm(1, 4, 8, 22_050), ssnd(byteArrayOf(0x00, 0x7F, 0x80.toByte(), 0xFF.toByte()))))

        assertEquals(C.ENCODING_PCM_8BIT, output.format.pcmEncoding)
        assertEquals(
                listOf(0x80, 0xFF, 0x00, 0x7F),
                output.track.samples.toByteArray().map { it.toInt() and 0xFF }
        )
    }

    @Test
    fun `ulaw is decoded to 16-bit pcm with one frame per byte`() {
        val output = parse(aiff("AIFC", comm(1, 2, 16, 8_000, "ulaw"), ssnd(byteArrayOf(0xFF.toByte(), 0x80.toByte()))))

        assertEquals(C.ENCODING_PCM_16BIT, output.format.pcmEncoding)
        // 2 bytes in -> 2 frames -> 4 bytes of 16-bit output.
        assertEquals(4, output.track.samples.size())
    }

    // ---------------------------------------------------------------------------------------------
    // Container structure
    // ---------------------------------------------------------------------------------------------

    @Test
    fun `odd sized chunks are padded to the next even offset`() {
        // 3-byte ANNO body must be followed by a pad byte, otherwise SSND is read 1 byte early.
        val file = aiff(
                "AIFF",
                Chunk("ANNO", byteArrayOf('a'.code.toByte(), 'b'.code.toByte(), 'c'.code.toByte())),
                comm(1, 1, 16, 44_100),
                ssnd(ByteArray(2))
        )

        val output = parse(file)

        assertEquals(44_100, output.format.sampleRate)
        assertEquals(2, output.track.samples.size())
    }

    @Test
    fun `ssnd offset skips leading alignment bytes`() {
        val output = parse(aiff("AIFF", comm(1, 1, 16, 44_100), ssnd(ByteArray(2), offset = 6)))

        // 6 padding bytes + one 16-bit frame.
        assertEquals(2, output.track.samples.size())
        assertEquals(22L, output.seekMap.durationUs)
    }

    @Test
    fun `seek points map time back to the sample offset`() {
        val samples = ByteArray(32) // 16 frames of mono 16-bit
        val file = aiff("AIFF", comm(1, 16, 16, 8_000), ssnd(samples))
        val output = parse(file)

        // SSND is the last chunk, so the first sample sits at the end minus the sample bytes.
        val sampleDataStart = file.size - samples.size

        val seekPoint = output.seekMap.getSeekPoints(1_000L).first
        assertEquals(1_000L, seekPoint.timeUs)                       // 8 frames at 8 kHz
        assertEquals(sampleDataStart + 8L * 2, seekPoint.position)   // 8 frames of 16-bit mono
    }

    // ---------------------------------------------------------------------------------------------
    // Failure modes
    // ---------------------------------------------------------------------------------------------

    @Test
    fun `unsupported compression type is rejected instead of being played as pcm`() {
        val thrown = runCatching {
            parse(aiff("AIFC", comm(1, 1, 16, 44_100, "MAC3"), ssnd(ByteArray(2))))
        }.exceptionOrNull()

        assertTrue("expected ParserException, got $thrown", thrown is ParserException)
    }

    @Test
    fun `missing ssnd chunk is reported as malformed`() {
        val thrown = runCatching {
            parse(aiff("AIFF", comm(1, 1, 16, 44_100)))
        }.exceptionOrNull()

        assertTrue("expected ParserException, got $thrown", thrown is ParserException)
    }

    // ---------------------------------------------------------------------------------------------
    // Fixtures
    // ---------------------------------------------------------------------------------------------

    private class Chunk(val id: String, val body: ByteArray)

    private class Parsed(
            val format: Format,
            val track: FakeTrackOutput,
            val seekMap: SeekMap,
    )

    private fun parse(file: ByteArray): Parsed {
        val extractor = AiffExtractor()
        val input = FakeInput(file)
        val track = FakeTrackOutput()
        val output = FakeExtractorOutput(track)
        val holder = PositionHolder()

        extractor.init(output)
        var guard = 0
        while (guard++ < 100) {
            when (extractor.read(input, holder)) {
                Extractor.RESULT_END_OF_INPUT -> break
                Extractor.RESULT_SEEK -> input.seekTo(holder.position)
            }
        }

        return Parsed(
                format = requireNotNull(track.format) { "extractor never declared a format" },
                track = track,
                seekMap = requireNotNull(output.seekMap) { "extractor never declared a seek map" },
        )
    }

    private fun aiff(formType: String, vararg chunks: Chunk): ByteArray {
        val body = ByteArrayOutputStream()
        for (chunk in chunks) {
            body.write(chunk.id.toByteArray(Charsets.US_ASCII))
            body.writeIntBe(chunk.body.size)
            body.write(chunk.body)
            if (chunk.body.size % 2 != 0) body.write(0)
        }
        val bytes = body.toByteArray()

        val file = ByteArrayOutputStream()
        file.write("FORM".toByteArray(Charsets.US_ASCII))
        file.writeIntBe(bytes.size + 4)
        file.write(formType.toByteArray(Charsets.US_ASCII))
        file.write(bytes)
        return file.toByteArray()
    }

    private fun comm(channels: Int, frames: Int, bits: Int, rate: Int, compression: String? = null): Chunk {
        val body = ByteArrayOutputStream()
        body.writeShortBe(channels)
        body.writeIntBe(frames)
        body.writeShortBe(bits)
        body.write(ieee80(rate))
        if (compression != null) {
            body.write(compression.toByteArray(Charsets.US_ASCII))
            body.write(0) // empty Pascal string compression name
            body.write(0) // pad to even length
        }
        return Chunk("COMM", body.toByteArray())
    }

    private fun ssnd(samples: ByteArray, offset: Int = 0): Chunk {
        val body = ByteArrayOutputStream()
        body.writeIntBe(offset)
        body.writeIntBe(0) // block size
        repeat(offset) { body.write(0) }
        body.write(samples)
        return Chunk("SSND", body.toByteArray())
    }

    private fun wavHeader(): ByteArray {
        val out = ByteArrayOutputStream()
        out.write("RIFF".toByteArray(Charsets.US_ASCII))
        out.writeIntBe(36)
        out.write("WAVE".toByteArray(Charsets.US_ASCII))
        out.write(ByteArray(32))
        return out.toByteArray()
    }

    /** 80-bit IEEE 754 extended precision, as stored in AIFF's COMM chunk. */
    private fun ieee80(value: Int): ByteArray {
        // floor(log2(value)) so the 64-bit mantissa lands in [2^63, 2^64).
        val binaryExponent = 63 - Integer.numberOfLeadingZeros(value)
        val mantissa = BigInteger.valueOf(value.toLong()).shiftLeft(63 - binaryExponent)

        val out = ByteArrayOutputStream()
        out.writeShortBe(16_383 + binaryExponent)
        out.writeIntBe(mantissa.shiftRight(32).toInt())
        out.writeIntBe(mantissa.toInt())
        return out.toByteArray()
    }

    private fun ByteArrayOutputStream.writeIntBe(value: Int) {
        write(value ushr 24)
        write(value ushr 16)
        write(value ushr 8)
        write(value)
    }

    private fun ByteArrayOutputStream.writeShortBe(value: Int) {
        write(value ushr 8)
        write(value)
    }

    // ---------------------------------------------------------------------------------------------
    // Fakes
    // ---------------------------------------------------------------------------------------------

    private class FakeExtractorOutput(private val track: FakeTrackOutput) : ExtractorOutput {
        var seekMap: SeekMap? = null

        override fun track(id: Int, type: Int): TrackOutput = track
        override fun endTracks() = Unit
        override fun seekMap(seekMap: SeekMap) {
            this.seekMap = seekMap
        }
    }

    private class FakeTrackOutput : TrackOutput {
        var format: Format? = null
        val samples = ByteArrayOutputStream()
        var metadataCount = 0

        override fun format(format: Format) {
            this.format = format
        }

        override fun sampleData(
                input: DataReader,
                length: Int,
                allowEndOfInput: Boolean,
                sampleDataPart: Int
        ): Int {
            val bytes = ByteArray(length)
            val read = input.read(bytes, 0, length)
            if (read == C.RESULT_END_OF_INPUT) {
                if (allowEndOfInput) return C.RESULT_END_OF_INPUT
                throw EOFException()
            }
            samples.write(bytes, 0, read)
            return read
        }

        override fun sampleData(data: ParsableByteArray, length: Int, sampleDataPart: Int) {
            samples.write(data.data, data.position, length)
            data.skipBytes(length)
        }

        override fun sampleMetadata(
                timeUs: Long,
                flags: Int,
                size: Int,
                offset: Int,
                cryptoData: TrackOutput.CryptoData?
        ) {
            metadataCount++
        }
    }

    private class FakeInput(private val data: ByteArray) : ExtractorInput {
        private var position = 0
        private var peekPosition = 0

        /** The extractor's first RESULT_SEEK target: the offset of the first sample. */
        var firstSeekPosition = -1L

        fun seekTo(newPosition: Long) {
            if (firstSeekPosition < 0) firstSeekPosition = newPosition
            position = newPosition.toInt()
            peekPosition = position
        }

        override fun read(target: ByteArray, offset: Int, length: Int): Int {
            if (position >= data.size) return C.RESULT_END_OF_INPUT
            val count = minOf(length, data.size - position)
            System.arraycopy(data, position, target, offset, count)
            position += count
            peekPosition = position
            return count
        }

        override fun readFully(target: ByteArray, offset: Int, length: Int, allowEndOfInput: Boolean): Boolean {
            if (data.size - position < length) {
                if (allowEndOfInput) return false
                throw EOFException("need $length bytes at $position, have ${data.size - position}")
            }
            System.arraycopy(data, position, target, offset, length)
            position += length
            peekPosition = position
            return true
        }

        override fun readFully(target: ByteArray, offset: Int, length: Int) {
            readFully(target, offset, length, false)
        }

        override fun skip(length: Int): Int {
            if (position >= data.size) return C.RESULT_END_OF_INPUT
            val count = minOf(length, data.size - position)
            position += count
            peekPosition = position
            return count
        }

        override fun skipFully(length: Int, allowEndOfInput: Boolean): Boolean {
            if (data.size - position < length) {
                if (allowEndOfInput) return false
                throw EOFException("skip $length at $position, have ${data.size - position}")
            }
            position += length
            peekPosition = position
            return true
        }

        override fun skipFully(length: Int) {
            skipFully(length, false)
        }

        override fun peek(target: ByteArray, offset: Int, length: Int): Int {
            if (peekPosition >= data.size) return C.RESULT_END_OF_INPUT
            val count = minOf(length, data.size - peekPosition)
            System.arraycopy(data, peekPosition, target, offset, count)
            peekPosition += count
            return count
        }

        override fun peekFully(target: ByteArray, offset: Int, length: Int, allowEndOfInput: Boolean): Boolean {
            if (data.size - peekPosition < length) {
                if (allowEndOfInput) return false
                throw EOFException("peek $length at $peekPosition")
            }
            System.arraycopy(data, peekPosition, target, offset, length)
            peekPosition += length
            return true
        }

        override fun peekFully(target: ByteArray, offset: Int, length: Int) {
            peekFully(target, offset, length, false)
        }

        override fun advancePeekPosition(length: Int, allowEndOfInput: Boolean): Boolean {
            if (data.size - peekPosition < length) {
                if (allowEndOfInput) return false
                throw EOFException("advance peek $length at $peekPosition")
            }
            peekPosition += length
            return true
        }

        override fun advancePeekPosition(length: Int) {
            advancePeekPosition(length, false)
        }

        override fun resetPeekPosition() {
            peekPosition = position
        }

        override fun getPeekPosition(): Long = peekPosition.toLong()
        override fun getPosition(): Long = position.toLong()
        override fun getLength(): Long = data.size.toLong()

        override fun <E : Throwable> setRetryPosition(position: Long, e: E) {
            throw e
        }
    }
}
