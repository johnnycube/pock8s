package io.github.johnnycube.pock8s.data.helm

/**
 * Inflates a gzip stream, stopping at a cap: the platform's part of the decoder. The JVM's is [GzipInflate] (java.util.zip,
 * which Android has as well); iOS gets one after 1.0.
 */
fun interface HelmInflate {
    /**
     * The bytes [gzip] inflates to, if they are at most [max]. Inflating stops as soon as the output would pass [max], so a
     * stream that would inflate to gigabytes costs at most [max] in the buffer. A broken or cut stream is [Inflated.Broken].
     */
    fun inflate(gzip: ByteArray, max: Int): Inflated
}

/** What inflating gave. Neither failure carries a byte of the input. */
sealed interface Inflated {
    /** The first [size] bytes of [bytes]: the inflater's own buffer, handed out without a copy. Zero it when done. */
    class Done(val bytes: ByteArray, val size: Int) : Inflated {
        override fun toString(): String = "Done($size bytes)"
    }

    /** The output passed the cap; inflating stopped there. */
    data object TooLarge : Inflated

    /** Not gzip, a checksum that does not match, or a stream cut short. */
    data object Broken : Inflated
}
