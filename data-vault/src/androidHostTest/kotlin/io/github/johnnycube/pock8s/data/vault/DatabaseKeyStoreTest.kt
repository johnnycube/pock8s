package io.github.johnnycube.pock8s.data.vault

import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException
import java.security.ProviderException
import java.security.SecureRandom
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class DatabaseKeyStoreTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val wrapping = SoftwareWrappingKey()
    private val file get() = folder.root.resolve("database.key")

    /** What `beforeReplacing` was told, one entry per call. */
    private val replacing = mutableListOf<Boolean>()

    private fun store() = DatabaseKeyStore(file, wrapping, SecureRandom())

    private fun obtain(): DatabaseKeyStore.Result = store().obtain { hadKey -> replacing += hadKey }

    @Test
    fun `the key is created once, stored wrapped and unwrapped on every later start`() {
        val created = assertIs<DatabaseKeyStore.Result.Created>(obtain())
        assertEquals(32, created.key.size)
        assertFalse(created.replacedUnreadable)
        assertEquals(listOf(false), replacing, "the first start had no key")
        assertFalse(file.readBytes().toList().windowed(32).any { it == created.key.toList() }, "key stored in the clear")

        val existing = assertIs<DatabaseKeyStore.Result.Existing>(obtain())
        assertContentEquals(created.key, existing.key)
        assertEquals(listOf(false), replacing, "an existing key replaces nothing")
    }

    @Test
    fun `a key that can never be unwrapped again is replaced and reported`() {
        val first = obtain().key
        wrapping.invalidate()
        wrapping.delete()
        val second = assertIs<DatabaseKeyStore.Result.Created>(obtain())
        assertTrue(second.replacedUnreadable)
        assertEquals(listOf(false, true), replacing)
        assertFalse(first.contentEquals(second.key))
    }

    /** The Keystore that does not answer once says nothing about the key: the next start reads the same one. */
    @Test
    fun `a decryption that fails once for a while keeps the key and the blob`() {
        val first = obtain().key
        val blob = file.readBytes()
        wrapping.failures += KeystoreUnavailableException("busy")
        assertFailsWith<KeystoreUnavailableException> { obtain() }
        assertContentEquals(blob, file.readBytes())

        // Android's own runtime exceptions of a service that is gone are no proof of a loss either.
        wrapping.failures += ProviderException("keystore service died")
        assertFailsWith<KeystoreUnavailableException> { obtain() }
        assertContentEquals(blob, file.readBytes())

        val again = assertIs<DatabaseKeyStore.Result.Existing>(obtain())
        assertContentEquals(first, again.key)
        assertEquals(listOf(false), replacing, "nothing was replaced after the first start")
    }

    /** A blob that cannot be read now (storage fault, wrong owner after a restore) is no lost key. */
    @Test
    fun `a key file that cannot be read throws and replaces nothing`() {
        val first = obtain().key
        val blob = file.readBytes()
        assertTrue(file.setReadable(false, false), "the test needs a file it cannot read")
        try {
            assertFailsWith<IOException> { obtain() }
        } finally {
            file.setReadable(true, false)
        }
        assertContentEquals(blob, file.readBytes())
        assertEquals(1, wrapping.created, "no new Keystore key")
        assertContentEquals(first, assertIs<DatabaseKeyStore.Result.Existing>(obtain()).key)
    }

    @Test
    fun `a blob that no key could have written is a lost key`() {
        obtain()
        file.writeBytes(byteArrayOf(40, 1, 2, 3))
        val created = assertIs<DatabaseKeyStore.Result.Created>(obtain())
        assertTrue(created.replacedUnreadable)
        assertEquals(listOf(false, true), replacing)
    }

    @Test
    fun `a blob sealed by another key is a lost key`() {
        obtain()
        val bytes = file.readBytes()
        bytes[bytes.size - 1] = (bytes[bytes.size - 1] + 1).toByte()
        file.writeBytes(bytes)
        assertTrue(assertIs<DatabaseKeyStore.Result.Created>(obtain()).replacedUnreadable)
    }

    /** The database must be out of the way before a new key stands beside it; when it cannot be, the old blob stays. */
    @Test
    fun `a failure before replacing keeps the old blob, so the next start proves the loss again`() {
        obtain()
        wrapping.invalidate()
        val blob = file.readBytes()
        assertFailsWith<IOException> { store().obtain { throw IOException("cannot move the database aside") } }
        assertContentEquals(blob, file.readBytes())
        assertTrue(assertIs<DatabaseKeyStore.Result.Created>(obtain()).replacedUnreadable)
    }

    /** A reset starts the key over too, also one whose file cannot be read; a Keystore without an answer does not stop it. */
    @Test
    fun `delete forgets the blob and the Keystore key, and the next start makes a new key`() {
        val first = obtain().key
        assertTrue(file.setReadable(false, false))
        wrapping.deleteFailures = 1
        try {
            store().delete()
        } finally {
            file.setReadable(true, false)
        }
        assertFalse(file.exists())
        val next = assertIs<DatabaseKeyStore.Result.Created>(obtain())
        assertFalse(next.replacedUnreadable)
        assertFalse(first.contentEquals(next.key))

        store().delete()
        assertFalse(file.exists())
        assertEquals(2, wrapping.created)
    }
}
