package io.github.johnnycube.pock8s.domain.edit

import io.github.johnnycube.pock8s.domain.guard.Sha256
import java.security.MessageDigest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

/** On the JVM for a real SHA-256: the fingerprints are HMAC-SHA-256 (RFC 2104) under a key of the process. */
class MaskFingerprintsTest {
    private val sha256 = Sha256 { input -> MessageDigest.getInstance("SHA-256").digest(input) }

    private fun fingerprints(seed: Int) = MaskFingerprints(sha256) { count -> ByteArray(count) { (seed + it).toByte() } }

    @Test
    fun theHmacIsRfc4231s() {
        val hmac = fingerprints(0)
        // RFC 4231, test cases 2 and 6 (a key longer than the block).
        assertEquals(
            "5bdcc146bf60754e6a042426089575c75a003f089d2739839dec58b964ec3843",
            hmac.hmac("Jefe".encodeToByteArray(), "what do ya want for nothing?".encodeToByteArray()).hex(),
        )
        assertEquals(
            "60e431591ee0b67f0d8a26aacbf5b77f8e0bc6213728c5140546040f0ee37f54",
            hmac.hmac(ByteArray(131) { 0xaa.toByte() }, "Test Using Larger Than Block-Size Key - Hash Key First".encodeToByteArray()).hex(),
        )
    }

    @Test
    fun fingerprintsAreStableInAProcessAndDifferAcrossKeys() {
        val one = fingerprints(0)
        assertEquals(one.of("hunter2"), one.of("hunter2".encodeToByteArray()))
        assertNotEquals(one.of("hunter2"), one.of("hunter3"))
        assertNotEquals(one.of("hunter2"), fingerprints(7).of("hunter2"), "a fingerprint means nothing outside its process")
    }

    private fun ByteArray.hex() = joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }
}
