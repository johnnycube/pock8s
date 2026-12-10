package io.github.johnnycube.pock8s.domain.edit

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.github.johnnycube.pock8s.domain.guard.Sha256
import io.github.johnnycube.pock8s.domain.port.SecureRandomBytes

/**
 * Fingerprints of masked values (M4-1 design 3.5): HMAC-SHA-256 under a random key of this process, which never leaves
 * memory. Both gateways, the read side and the write channel, mask with the same instance, so the diff of an edit can say
 * "unchanged" or "changed by the server" about a Secret value it never holds. A fingerprint reveals whether two values
 * are equal within one run of the app, as the length already says something about them; without the key it cannot be
 * computed for a guess, and the key is gone when the process ends.
 */
@SingleIn(AppScope::class)
@Inject
class MaskFingerprints(private val sha256: Sha256, random: SecureRandomBytes) {
    private val key: ByteArray = random.next(KEY_SIZE).also { require(it.size == KEY_SIZE) { "a key of $KEY_SIZE bytes" } }

    /** The fingerprint of [value], in hex. */
    fun of(value: ByteArray): String = hex(hmac(key, value))

    fun of(value: String): String = of(value.encodeToByteArray())

    /** RFC 2104 over [sha256]: the domain has no crypto of its own, only the platform's hash. */
    internal fun hmac(key: ByteArray, message: ByteArray): ByteArray {
        val block = (if (key.size > BLOCK_SIZE) sha256.digest(key) else key).copyOf(BLOCK_SIZE)
        val inner = ByteArray(BLOCK_SIZE) { (block[it].toInt() xor INNER_PAD).toByte() }
        val outer = ByteArray(BLOCK_SIZE) { (block[it].toInt() xor OUTER_PAD).toByte() }
        return sha256.digest(outer + sha256.digest(inner + message))
    }

    override fun toString(): String = "MaskFingerprints"

    private companion object {
        const val KEY_SIZE = 32
        const val BLOCK_SIZE = 64
        const val INNER_PAD = 0x36
        const val OUTER_PAD = 0x5c

        fun hex(bytes: ByteArray): String = bytes.joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }
    }
}
