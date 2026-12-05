package io.github.johnnycube.pock8s.data.vault

import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PemKeysTest {
    @Test
    fun `PKCS#1 and PKCS#8 RSA keys and SEC1 EC keys are read and match their certificates`() {
        val rsaCertificate = PemKeys.certificates(TestPems.RSA_CERTIFICATE).single()
        val ecCertificate = PemKeys.certificates(TestPems.EC_CERTIFICATE).single()
        val pkcs1 = PemKeys.privateKey(TestPems.RSA_PKCS1_KEY)
        val pkcs8 = PemKeys.privateKey(TestPems.RSA_PKCS8_KEY)
        val sec1 = PemKeys.privateKey(TestPems.EC_SEC1_KEY)

        assertEquals("RSA", pkcs1.algorithm)
        assertEquals(pkcs8, pkcs1)
        assertEquals("EC", sec1.algorithm)
        assertTrue(PemKeys.matches(pkcs1, rsaCertificate))
        assertTrue(PemKeys.matches(sec1, ecCertificate))
    }

    @Test
    fun `a key that does not belong to the certificate is caught before import`() {
        val certificate = PemKeys.certificates(TestPems.RSA_CERTIFICATE).single()
        assertFalse(PemKeys.matches(PemKeys.privateKey(TestPems.OTHER_RSA_KEY), certificate))
        assertFalse(PemKeys.matches(PemKeys.privateKey(TestPems.EC_SEC1_KEY), certificate))
    }

    @Test
    fun `unsupported and malformed keys are refused with a reason and without key material`() {
        val inputs = listOf(
            TestPems.ED25519_KEY,
            "-----BEGIN ENCRYPTED PRIVATE KEY-----\nAAAA\n-----END ENCRYPTED PRIVATE KEY-----",
            "-----BEGIN EC PRIVATE KEY-----\nMAA=\n-----END EC PRIVATE KEY-----",
            "no key at all",
        )
        inputs.forEach { input ->
            val error = assertFailsWith<UnsupportedClientKeyException>(input.take(40)) { PemKeys.privateKey(input) }
            assertFalse(error.message.orEmpty().contains("MII"), "message leaks key material")
        }
        assertFailsWith<UnsupportedClientKeyException> { PemKeys.certificates("nothing") }
    }

    @Test
    fun `object identifiers encode like DER`() {
        // 1.2.840.113549.1.1.1 rsaEncryption
        assertEquals("06092a864886f70d010101", Der.oid(intArrayOf(1, 2, 840, 113549, 1, 1, 1)).toHex())
        // 1.2.840.10045.2.1 ecPublicKey
        assertEquals("06072a8648ce3d0201", Der.oid(intArrayOf(1, 2, 840, 10045, 2, 1)).toHex())
    }

    private fun ByteArray.toHex(): String = joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }
}
