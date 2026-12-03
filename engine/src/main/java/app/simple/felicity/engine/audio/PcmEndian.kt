package app.simple.felicity.engine.audio

import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Big-endian PCM handling shared by the AIFF/AIFC path.
 *
 * [VirtualAudioSink] receives whatever encoding the extractor declared, and AIFF declares
 * `ENCODING_PCM_*_BIG_ENDIAN`. Everything downstream — the processor chain and [convert] —
 * works on little-endian bytes, so the swap has to happen exactly once, before the processors.
 *
 * Kept as a pure object instead of private methods on the sink because the sink cannot be
 * instantiated outside a device (its mixer pulls in a JNI-loaded processor), which used to leave
 * this conversion completely untested.
 */
@UnstableApi
object PcmEndian {

    /** The little-endian encoding equivalent to [encoding], or [encoding] itself. */
    fun toLittleEndian(encoding: Int): Int = when (encoding) {
        C.ENCODING_PCM_16BIT_BIG_ENDIAN -> C.ENCODING_PCM_16BIT
        C.ENCODING_PCM_24BIT_BIG_ENDIAN -> C.ENCODING_PCM_24BIT
        C.ENCODING_PCM_32BIT_BIG_ENDIAN -> C.ENCODING_PCM_32BIT
        else -> encoding
    }

    /** Bytes per sample for a little-endian [encoding]; 0 when it is not a known PCM encoding. */
    fun bytesPerSample(encoding: Int): Int = when (encoding) {
        C.ENCODING_PCM_8BIT -> 1
        C.ENCODING_PCM_16BIT -> 2
        C.ENCODING_PCM_24BIT -> 3
        C.ENCODING_PCM_32BIT, C.ENCODING_PCM_FLOAT -> 4
        else -> 0
    }

    /**
     * Byte-swaps every whole sample of [buffer] and consumes the whole buffer.
     *
     * Trailing bytes that do not form a complete sample are dropped: the sink splits buffers on
     * sample boundaries, so a partial sample can only come from a malformed stream and there is
     * nothing sensible to emit for it.
     */
    fun swap(buffer: ByteBuffer, bytesPerSample: Int): ByteBuffer {
        require(bytesPerSample > 1) { "bytesPerSample must be > 1, was $bytesPerSample" }

        val samples = buffer.remaining() / bytesPerSample
        val out = ByteBuffer.allocate(samples * bytesPerSample).order(ByteOrder.LITTLE_ENDIAN)
        var p = buffer.position()
        for (i in 0 until samples) {
            for (b in bytesPerSample - 1 downTo 0) {
                out.put(buffer.get(p + b))
            }
            p += bytesPerSample
        }
        buffer.position(buffer.limit())
        out.flip()
        return out
    }
}
