package io.github.johnnycube.pock8s.data.helm

import java.io.ByteArrayInputStream
import java.io.IOException
import java.util.zip.GZIPInputStream

/**
 * Inflates with java.util.zip into a buffer of its own that grows by doubling, never beyond the cap, and stops once the
 * output would pass the cap: the stream is never inflated whole before its size is known, and the buffer is handed out as
 * it is, without a copy. A buffer left behind by a growth is zeroed. `GZIPInputStream` checks the trailer's CRC and
 * length, and reads a stream of several members as Helm's reader (Go's gzip) does. A cut stream ends in an
 * `EOFException`, a broken one in a `ZipException`; both are [Inflated.Broken], without their message.
 */
object GzipInflate : HelmInflate {
    private const val CHUNK = 64 * 1024

    override fun inflate(gzip: ByteArray, max: Int): Inflated = inflate(gzip, max) {}

    /** [inflate], telling [allocated] the size of every buffer it makes, for a test of its memory. */
    internal fun inflate(gzip: ByteArray, max: Int, allocated: (Int) -> Unit): Inflated {
        var buffer = ByteArray(minOf(max, CHUNK).also(allocated))
        return try {
            GZIPInputStream(ByteArrayInputStream(gzip), CHUNK).use { input -> fill(input, max, allocated, buffer) { buffer = it } }
        } catch (_: IOException) {
            // A stream broken halfway leaves what it inflated so far: zeroed, as every buffer left behind.
            buffer.fill(0)
            Inflated.Broken
        }
    }

    /** Reads [input] into [first], growing it by doubling up to [max]; [grown] learns every new buffer. */
    private fun fill(input: GZIPInputStream, max: Int, allocated: (Int) -> Unit, first: ByteArray, grown: (ByteArray) -> Unit): Inflated {
        var buffer = first
        var size = 0
        while (true) {
            if (size == buffer.size) {
                if (size >= max) {
                    // Full at the cap: the stream must end here, which also checks its trailer.
                    if (input.read() < 0) break
                    buffer.fill(0)
                    return Inflated.TooLarge
                }
                val larger = ByteArray(minOf(max, buffer.size * 2).also(allocated))
                buffer.copyInto(larger, endIndex = size)
                buffer.fill(0)
                buffer = larger
                grown(larger)
            }
            val read = input.read(buffer, size, buffer.size - size)
            if (read < 0) break
            size += read
        }
        return Inflated.Done(buffer, size)
    }
}
