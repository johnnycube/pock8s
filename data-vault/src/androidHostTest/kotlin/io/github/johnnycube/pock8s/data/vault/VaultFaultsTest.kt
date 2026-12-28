package io.github.johnnycube.pock8s.data.vault

import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.SecretValue
import io.github.johnnycube.pock8s.domain.model.VaultRef
import io.github.johnnycube.pock8s.domain.model.VaultSecret
import io.github.johnnycube.pock8s.domain.model.VaultState
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.DataOutputStream
import java.io.IOException
import java.security.ProviderException
import java.security.SecureRandom
import javax.crypto.Cipher
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * What the vault does when the Keystore or its file fails. Regression: a runtime error of the Keystore and a ref of bad
 * bytes escaped the unlock and ended the process, and a damaged file was an `Unexpected` that the lock screen offered
 * no way out of.
 */
class VaultFaultsTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val file get() = folder.root.resolve("vault/credentials.bin")
    private val key = SoftwareWrappingKey()
    private val clientKeys = FakeClientKeyStore()
    private val authenticator = FakeAuthenticator()
    private val token = VaultRef.forCluster(ClusterId("lab"), VaultRef.Purpose.TOKEN)

    private fun vault(key: WrappingKey = this.key) = KeystoreCredentialVault(
        VaultFileStore(file),
        key,
        clientKeys,
        authenticator,
        AuthPrompt("x"),
        EmptyCoroutineContext,
        SecureRandom(),
    )

    /** A Keystore whose service is gone: every use throws what Android throws then, unsorted. */
    private class Raw(val error: () -> Exception) : WrappingKey {
        override fun createCipher(): Cipher = throw error()

        override fun encryptCipher(): Cipher = throw error()

        override fun decryptCipher(iv: ByteArray): Cipher = throw error()

        override fun securityLevel(): KeySecurityLevel? = throw error()

        override fun delete() = throw error()
    }

    private suspend fun storedVault() {
        val vault = vault()
        assertEquals(Outcome.Success(Unit), vault.unlock())
        vault.put(token, VaultSecret.BearerToken(SecretValue("t")))
        vault.lock()
    }

    private fun writeDamaged(ref: ByteArray) {
        file.parentFile!!.mkdirs()
        DataOutputStream(file.outputStream()).use {
            it.writeInt(0x50385654)
            it.writeInt(VaultAad.FORMAT_VERSION)
            it.writeBoolean(false)
            it.writeInt(1)
            it.writeShort(ref.size)
            it.write(ref)
        }
    }

    @Test
    fun `a keystore that gives no answer is no lost key, and the next unlock works`() = runTest {
        storedVault()
        val prompts = authenticator.prompts.size
        listOf(KeystoreUnavailableException("busy"), ProviderException("gone"), IllegalStateException("gone")).forEach { error ->
            key.failures += error
            val vault = vault()
            assertEquals(Outcome.Failure(KubeFailure.KeystoreUnavailable), vault.unlock(), "$error")
            assertEquals(VaultState.Locked, vault.state.value)
        }
        // Sorted at the source in KeystoreWrappingKey; a raw runtime error that reaches the vault still ends no process.
        listOf<() -> Exception>({ ProviderException("gone") }, { IllegalStateException("gone") }).forEach { error ->
            assertIs<Outcome.Failure>(vault(Raw(error)).unlock())
        }
        assertEquals(prompts, authenticator.prompts.size, "no prompt for a key that gave no answer")
        assertTrue(file.exists(), "nothing deleted")
        val vault = vault()
        assertEquals(Outcome.Success(Unit), vault.unlock())
        assertIs<Outcome.Success<VaultSecret>>(vault.get(token))
    }

    /** An emulator. No reset can help there, so the reason has a name of its own and is no failure that may pass. */
    @Test
    fun `a device with software keys only is told so, and nothing is written, asked or deleted`() = runTest {
        key.failures += InsecureKeystoreException("software")
        assertEquals(Outcome.Failure(KubeFailure.SoftwareKeysOnly), vault().unlock())
        assertTrue(authenticator.prompts.isEmpty())
        assertFalse(file.exists())

        // The same for a vault that is there: its file, its key and the client keys stay as they were.
        storedVault()
        val before = file.readBytes()
        key.failures += InsecureKeystoreException("software")
        val vault = vault()
        assertEquals(Outcome.Failure(KubeFailure.SoftwareKeysOnly), vault.unlock())
        assertEquals(VaultState.Locked, vault.state.value)
        assertContentEquals(before, file.readBytes())
        assertEquals(Outcome.Success(Unit), vault.unlock())
        assertIs<Outcome.Success<VaultSecret>>(vault.get(token))
    }

    /** It is only shown in the settings; it used to be read outside the unlock's try. */
    @Test
    fun `a security level that cannot be read does not stop the unlock`() = runTest {
        key.levelFailures += KeystoreUnavailableException("busy")
        val vault = vault()
        assertEquals(Outcome.Success(Unit), vault.unlock())
        assertEquals(null, vault.securityLevel.value)
    }

    @Test
    fun `a damaged file, a ref of bad bytes and an unknown format are told as damaged`() = runTest {
        listOf(byteArrayOf(0xC0.toByte(), 0x20), byteArrayOf(0xED.toByte(), 0x20)).forEach { bad ->
            writeDamaged(bad)
            val vault = vault()
            assertEquals(Outcome.Failure(KubeFailure.VaultDamaged), vault.unlock())
            vault.delete(token)
            assertEquals(emptySet(), vault.refs())
        }
        file.writeBytes(byteArrayOf(0x50, 0x38, 0x56, 0x54, 0, 0, 0, 99))
        assertEquals(Outcome.Failure(KubeFailure.VaultDamaged), vault().unlock())
        file.writeBytes(byteArrayOf(1, 2))
        assertEquals(Outcome.Failure(KubeFailure.VaultDamaged), vault().unlock())
        assertTrue(authenticator.prompts.isEmpty())
    }

    @Test
    fun `a content key that the vault key does not open is damaged`() = runTest {
        storedVault()
        val document = VaultFileStore(file).read()
        val wrapped = document.wrappedKey!!
        val changed = wrapped.ciphertext.copyOf().also { it[0] = (it[0].toInt() xor 1).toByte() }
        VaultFileStore(file).write(VaultDocument(Sealed(wrapped.iv, changed), document.entries))
        assertEquals(Outcome.Failure(KubeFailure.VaultDamaged), vault().unlock())
    }

    /** A bit flip in a length field: the cipher refused the IV with an error that read like a Keystore that gave no answer. */
    @Test
    fun `an IV of the wrong length is damage, not a keystore that gave no answer`() = runTest {
        storedVault()
        val document = VaultFileStore(file).read()
        val wrapped = document.wrappedKey!!
        listOf(0, 13).forEach { length ->
            VaultFileStore(file).write(VaultDocument(Sealed(ByteArray(length), wrapped.ciphertext), document.entries))
            assertEquals(Outcome.Failure(KubeFailure.VaultDamaged), vault().unlock(), "IV of $length bytes")
        }
        val entry = document.entries.getValue(token.value)
        VaultFileStore(file).write(VaultDocument(wrapped, mapOf(token.value to Sealed(ByteArray(13), entry.ciphertext))))
        assertEquals(Outcome.Failure(KubeFailure.VaultDamaged), vault().unlock())
    }

    /**
     * A file that stays makes the reset fail, before the vault key goes: otherwise the reset said it worked and the next
     * unlock met the old file without its key, as if the screen lock had been removed.
     */
    @Test
    fun `a reset that cannot delete the file fails and keeps the vault key`() = runTest {
        storedVault()
        file.delete()
        // A directory with something in it cannot be deleted as a file.
        file.resolve("stuck").apply { parentFile!!.mkdirs() }.writeBytes(byteArrayOf(1))
        val vault = vault()
        assertIs<IOException>(runCatching { vault.reset() }.exceptionOrNull())
        assertTrue(file.exists())
        assertEquals(KeySecurityLevel.TRUSTED_ENVIRONMENT, key.securityLevel(), "the vault key was kept")
    }

    @Test
    fun `a reset also takes the temporary file a write left behind`() = runTest {
        storedVault()
        val temporary = file.resolveSibling("credentials.bin.tmp").apply { writeBytes(byteArrayOf(1)) }
        vault().reset()
        assertFalse(file.exists())
        assertFalse(temporary.exists())
    }

    @Test
    fun `a file that cannot be read now is no damage, and reading entries says so too`() = runTest {
        storedVault()
        val vault = vault()
        assertEquals(Outcome.Success(Unit), vault.unlock())
        val bytes = file.readBytes()
        file.delete()
        // A directory in its place: reading it throws a plain IOException, as a file system error would.
        file.mkdirs()
        assertEquals(Outcome.Failure(KubeFailure.VaultFileUnavailable), vault.get(token))
        assertEquals(Outcome.Failure(KubeFailure.VaultFileUnavailable), vault.put(token, VaultSecret.BearerToken(SecretValue("u"))))
        vault.delete(token)
        assertEquals(emptySet(), vault.refs())
        vault.lock()
        assertEquals(Outcome.Failure(KubeFailure.VaultFileUnavailable), vault.unlock())

        file.delete()
        file.writeBytes(bytes)
        assertEquals(Outcome.Success(Unit), vault.unlock())
        assertIs<Outcome.Success<VaultSecret>>(vault.get(token))
    }

    @Test
    fun `an entry of a file damaged while unlocked is told as damaged`() = runTest {
        storedVault()
        val vault = vault()
        vault.unlock()
        writeDamaged(byteArrayOf(0xC0.toByte(), 0x20))
        assertEquals(Outcome.Failure(KubeFailure.VaultDamaged), vault.get(token))
    }

    @Test
    fun `a reset works on a damaged file and a keystore that will not delete, and takes every client key`() = runTest {
        writeDamaged(byteArrayOf(0xC0.toByte(), 0x20))
        key.deleteFailures = 1
        val vault = vault()
        assertEquals(Outcome.Failure(KubeFailure.VaultDamaged), vault.unlock())

        vault.reset()
        assertFalse(file.exists())
        assertEquals(1, clientKeys.deletedAll)
        assertEquals(VaultState.Locked, vault.state.value)
        assertEquals(Outcome.Success(Unit), vault.unlock())
        assertEquals(Outcome.Failure(KubeFailure.NotFound(null)), vault.get(token))
    }

    @Test
    fun `an unlocked vault that is reset is locked and empty`() = runTest {
        storedVault()
        val vault = vault()
        vault.unlock()
        vault.reset()
        assertEquals(VaultState.Locked, vault.state.value)
        assertEquals(Outcome.Failure(KubeFailure.VaultLocked), vault.get(token))
        assertEquals(null, vault.securityLevel.value)
        assertEquals(emptySet(), vault.refs())
    }
}
