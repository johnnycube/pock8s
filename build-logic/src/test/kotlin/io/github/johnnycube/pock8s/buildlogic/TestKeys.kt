package io.github.johnnycube.pock8s.buildlogic

import java.io.File
import java.nio.file.Files
import java.security.KeyStore
import java.security.MessageDigest
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/** Keystores made for one run of the tests, in a folder of its own, with keytool. None of them signs anything outside. */
internal object TestKeys {
    const val PASSWORD = "throw-away-3"
    private val folder: File = Files.createTempDirectory("test-keys").toFile().apply { deleteOnExit() }

    val release: File by lazy { make("release", "pock8s", "-keyalg", "EC", "-groupname", "secp384r1") }
    val otherRelease: File by lazy { make("other-release", "pock8s", "-keyalg", "EC", "-groupname", "secp384r1") }
    val upload: File by lazy { make("upload", "pock8s-upload", "-keyalg", "RSA", "-keysize", "2048") }
    val ec: File by lazy { make("ec", "pock8s-upload", "-keyalg", "EC", "-groupname", "secp384r1") }
    val shortRsa: File by lazy { make("short-rsa", "pock8s-upload", "-keyalg", "RSA", "-keysize", "1024") }

    /** What stands in the place of [ReleaseSigning.RELEASE_CERTIFICATE]. */
    val releaseCertificate: String by lazy { certificate(release, "pock8s") }

    fun certificate(keystore: File, alias: String): String {
        val certificate = KeyStore.getInstance(keystore, PASSWORD.toCharArray()).getCertificate(alias)
        return MessageDigest.getInstance("SHA-256").digest(certificate.encoded).joinToString(":") { "%02X".format(it) }
    }

    fun entry(keystore: File): KeyStore.PrivateKeyEntry =
        assertNotNull(ReleaseSigning.entry(ReleaseSigning.Key(ReleaseSigning.Use.PLAY_UPLOAD, keystore, PASSWORD, "pock8s-upload")))

    private fun make(name: String, alias: String, vararg algorithm: String): File {
        val file = File(folder, "$name.jks").apply { deleteOnExit() }
        val keytool = ProcessBuilder(
            File(System.getProperty("java.home"), "bin/keytool").path, "-genkeypair", "-storetype", "PKCS12", "-keystore", file.path,
            "-storepass", PASSWORD, "-alias", alias, "-dname", "CN=$name of a test", "-validity", "2", *algorithm,
        ).redirectErrorStream(true).start()
        val output = keytool.inputStream.bufferedReader().readText()
        assertEquals(0, keytool.waitFor(), output)
        return file
    }
}
