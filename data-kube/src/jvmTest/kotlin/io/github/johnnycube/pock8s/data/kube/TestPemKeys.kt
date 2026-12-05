package io.github.johnnycube.pock8s.data.kube

import java.io.ByteArrayInputStream
import java.security.GeneralSecurityException
import java.security.KeyFactory
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Base64

// A copy of data-vault's PemKeys for the live tests, which build the key manager the vault's Keystore would hold from
// the test cluster's kubeconfig. data-kube may not depend on data-vault; keep the two in step.

internal class UnsupportedClientKeyException(message: String) : GeneralSecurityException(message)

/**
 * Test copy. Reads the PEM blocks of a kubeconfig's `client-certificate-data` and `client-key-data`.
 *
 * Kubeconfigs carry PKCS#8 (`PRIVATE KEY`), PKCS#1 (`RSA PRIVATE KEY`, kubeadm) and SEC1 (`EC PRIVATE KEY`, k3s)
 * keys. The Keystore imports PKCS#8 only, so the other two are wrapped into PKCS#8 here with a few lines of DER rather
 * than a crypto library. Encrypted keys are refused: a kubeconfig has no place for the passphrase.
 */
internal object TestPemKeys {
    private val block = Regex("-----BEGIN ([A-Z0-9 ]+)-----([A-Za-z0-9+/=\\s]+)-----END \\1-----")

    fun certificates(pem: String): List<X509Certificate> {
        val factory = CertificateFactory.getInstance("X.509")
        val certificates = block.findAll(pem).filter { it.groupValues[1] == "CERTIFICATE" }.map { match ->
            factory.generateCertificate(ByteArrayInputStream(decode(match.groupValues[2]))) as X509Certificate
        }.toList()
        if (certificates.isEmpty()) throw UnsupportedClientKeyException("no certificate in the client certificate data")
        return certificates
    }

    fun privateKey(pem: String): PrivateKey {
        val match = block.findAll(pem).firstOrNull { it.groupValues[1].endsWith("PRIVATE KEY") }
            ?: throw UnsupportedClientKeyException("no private key in the client key data")
        val der = decode(match.groupValues[2])
        try {
            return when (match.groupValues[1]) {
                "PRIVATE KEY" -> pkcs8(der)
                "RSA PRIVATE KEY" -> wrap(der, TestDer.sequence(TestDer.oid(RSA_ENCRYPTION), TestDer.NULL)).let { generate("RSA", it) }
                "EC PRIVATE KEY" -> wrap(der, TestDer.sequence(TestDer.oid(EC_PUBLIC_KEY), ecCurve(der))).let { generate("EC", it) }
                else -> throw UnsupportedClientKeyException("unsupported private key type ${match.groupValues[1].lowercase()}")
            }
        } finally {
            der.fill(0)
        }
    }

    /** True when [key] signs what the certificate's public key verifies, so a mismatched pair never reaches the Keystore. */
    fun matches(key: PrivateKey, certificate: X509Certificate): Boolean {
        val algorithm = when (key.algorithm) {
            "RSA" -> "SHA256withRSA"
            "EC" -> "SHA256withECDSA"
            else -> return false
        }
        val challenge = ByteArray(32).also(SecureRandom()::nextBytes)
        val signature = Signature.getInstance(algorithm).run {
            initSign(key)
            update(challenge)
            sign()
        }
        return try {
            Signature.getInstance(algorithm).run {
                initVerify(certificate.publicKey)
                update(challenge)
                verify(signature)
            }
        } catch (_: GeneralSecurityException) {
            false
        }
    }

    private fun pkcs8(der: ByteArray): PrivateKey = listOf("RSA", "EC").firstNotNullOfOrNull { algorithm ->
        try {
            generate(algorithm, der)
        } catch (_: GeneralSecurityException) {
            null
        }
    } ?: throw UnsupportedClientKeyException("only RSA and EC client keys are supported")

    private fun generate(algorithm: String, pkcs8: ByteArray): PrivateKey =
        KeyFactory.getInstance(algorithm).generatePrivate(PKCS8EncodedKeySpec(pkcs8))

    /** PrivateKeyInfo { version 0, algorithm, OCTET STRING { the original key } }. */
    private fun wrap(key: ByteArray, algorithm: ByteArray): ByteArray =
        TestDer.sequence(TestDer.integerZero(), algorithm, TestDer.tlv(TestDer.OCTET_STRING, key))

    /** The named curve of a SEC1 ECPrivateKey: the OID inside its `[0] parameters` field. */
    private fun ecCurve(sec1: ByteArray): ByteArray {
        val outer = TestDer.read(sec1, 0)
        if (outer.tag != TestDer.SEQUENCE) throw UnsupportedClientKeyException("malformed EC private key")
        var offset = outer.contentStart
        while (offset < outer.end) {
            val element = TestDer.read(sec1, offset)
            if (element.tag == PARAMETERS_TAG) {
                val oid = TestDer.read(sec1, element.contentStart)
                if (oid.tag != TestDer.OBJECT_IDENTIFIER) break
                return sec1.copyOfRange(element.contentStart, oid.end)
            }
            offset = element.end
        }
        throw UnsupportedClientKeyException("EC private key without a named curve")
    }

    private fun decode(base64: String): ByteArray = try {
        Base64.getMimeDecoder().decode(base64)
    } catch (_: IllegalArgumentException) {
        throw UnsupportedClientKeyException("malformed PEM data")
    }

    private val RSA_ENCRYPTION = intArrayOf(1, 2, 840, 113549, 1, 1, 1)
    private val EC_PUBLIC_KEY = intArrayOf(1, 2, 840, 10045, 2, 1)
    private const val PARAMETERS_TAG = 0xA0
}

/** The handful of DER encodings the key wrapping needs. */
internal object TestDer {
    const val SEQUENCE: Int = 0x30
    const val OCTET_STRING: Int = 0x04
    const val OBJECT_IDENTIFIER: Int = 0x06
    val NULL: ByteArray = byteArrayOf(0x05, 0x00)

    class Element(val tag: Int, val contentStart: Int, val end: Int)

    fun read(bytes: ByteArray, offset: Int): Element {
        if (offset + 2 > bytes.size) throw UnsupportedClientKeyException("truncated DER")
        val tag = bytes[offset].toInt() and 0xff
        var length = bytes[offset + 1].toInt() and 0xff
        var start = offset + 2
        if (length and 0x80 != 0) {
            val count = length and 0x7f
            if (count !in 1..3 || start + count > bytes.size) throw UnsupportedClientKeyException("bad DER length")
            length = 0
            repeat(count) { length = (length shl 8) or (bytes[start++].toInt() and 0xff) }
        }
        if (start + length > bytes.size) throw UnsupportedClientKeyException("truncated DER")
        return Element(tag, start, start + length)
    }

    fun tlv(tag: Int, content: ByteArray): ByteArray = byteArrayOf(tag.toByte()) + length(content.size) + content

    fun sequence(vararg parts: ByteArray): ByteArray = tlv(SEQUENCE, parts.fold(ByteArray(0)) { acc, part -> acc + part })

    fun integerZero(): ByteArray = byteArrayOf(0x02, 0x01, 0x00)

    fun oid(arcs: IntArray): ByteArray {
        val body = mutableListOf((arcs[0] * 40 + arcs[1]).toByte())
        arcs.drop(2).forEach { arc ->
            val chunks = mutableListOf<Byte>()
            var value = arc
            chunks += (value and 0x7f).toByte()
            value = value ushr 7
            while (value > 0) {
                chunks += ((value and 0x7f) or 0x80).toByte()
                value = value ushr 7
            }
            body += chunks.reversed()
        }
        return tlv(OBJECT_IDENTIFIER, body.toByteArray())
    }

    private fun length(size: Int): ByteArray = when {
        size < 0x80 -> byteArrayOf(size.toByte())
        size < 0x100 -> byteArrayOf(0x81.toByte(), size.toByte())
        size < 0x10000 -> byteArrayOf(0x82.toByte(), (size ushr 8).toByte(), size.toByte())
        else -> byteArrayOf(0x83.toByte(), (size ushr 16).toByte(), (size ushr 8).toByte(), size.toByte())
    }
}
