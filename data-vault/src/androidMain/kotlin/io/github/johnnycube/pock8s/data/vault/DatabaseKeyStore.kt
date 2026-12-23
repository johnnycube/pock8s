package io.github.johnnycube.pock8s.data.vault

import java.io.File
import java.io.IOException
import java.security.SecureRandom
import javax.crypto.AEADBadTagException

/**
 * The SQLCipher key: 32 random bytes, stored only wrapped by an AES-256-GCM Keystore key without per-use
 * authentication but with `setUnlockedDeviceRequired` (owner decision, docs/decisions/0001 and 0003). The blob lives in
 * `noBackupFilesDir` and is written atomically.
 *
 * The database holds the clusters with their CA pins and consents, the user's descriptors and the log of the writes, so its
 * key is replaced only when it is lost for certain: there is no blob, the blob is malformed, its tag does not fit, or the
 * wrapping key is gone for good (spec, "Persistence"). A blob that cannot be read now and a Keystore that gives no answer
 * throw, and nothing is changed.
 */
class DatabaseKeyStore internal constructor(
    private val file: File,
    private val wrappingKey: WrappingKey,
    private val random: SecureRandom,
) {
    constructor(file: File, wrappingKey: WrappingKey) : this(file, wrappingKey, SecureRandom())

    sealed interface Result {
        /** 32 bytes. The caller hands them to the driver and overwrites its copy when the driver is closed. */
        val key: ByteArray

        class Existing(override val key: ByteArray) : Result

        /**
         * A new key. `beforeReplacing` has put whatever database there was out of the way. [replacedUnreadable] says an
         * older key existed and can never be unwrapped again: the clusters it kept are gone.
         */
        class Created(override val key: ByteArray, val replacedUnreadable: Boolean) : Result
    }

    /**
     * Unwraps or creates the key. Throws an `IOException` when the blob cannot be read now and [KeystoreUnavailableException]
     * when the Keystore gives no answer, as while the device is locked: neither is a reason to give the database up.
     *
     * [beforeReplacing] runs when there is no key to read, before a new one is written; its argument says that there was
     * one. Whatever database file there is can never be opened with the new key and must be gone when it returns: a new key
     * beside the old file would be a database that never opens. When it throws, the old blob stays, and the next call
     * proves the loss again.
     */
    @Synchronized
    fun obtain(beforeReplacing: (hadKey: Boolean) -> Unit): Result {
        // Read errors are thrown as they are: an IOException, not a loss.
        val bytes = if (file.exists()) file.readBytes() else null
        bytes?.let(::sealed)?.let(::unwrapped)?.let { return Result.Existing(it) }
        beforeReplacing(bytes != null)
        return Result.Created(create(), replacedUnreadable = bytes != null)
    }

    /**
     * Forgets the key, for a reset; the database has been moved aside before. Throws when the blob stays: a key that cannot
     * be read now would stop the next open as it stopped this one. The Keystore's half alone opens nothing, and the next
     * key replaces it, so a Keystore that gives no answer here does not stop the reset.
     */
    @Synchronized
    fun delete() {
        File(file.absoluteFile.parentFile, "${file.name}.tmp").delete()
        if (!file.delete() && file.exists()) throw IOException("the database key cannot be deleted")
        file.absoluteFile.parentFile?.let(AtomicFiles::syncDirectory)
        try {
            wrappingKey.delete()
        } catch (_: KeystoreUnavailableException) {
            // The next key replaces it.
        }
    }

    /** Null when the key is lost for certain; throws [KeystoreUnavailableException] when nothing is known. */
    private fun unwrapped(sealed: Sealed): ByteArray? = try {
        keystoreAnswer {
            val cipher = wrappingKey.decryptCipher(sealed.iv)
            cipher.updateAAD(VaultAad.databaseKey())
            cipher.doFinal(sealed.ciphertext)
        }.takeIf { it.size == Aead.KEY_BYTES }
    } catch (_: WrappingKeyInvalidatedException) {
        null
    } catch (_: AEADBadTagException) {
        null
    }

    private fun create(): ByteArray {
        val key = Aead.newKey(random)
        // A new Keystore key too: nothing else is wrapped by the database key, and the blob below replaces the old one.
        val sealed = keystoreAnswer {
            val cipher = wrappingKey.createCipher()
            cipher.updateAAD(VaultAad.databaseKey())
            Sealed(cipher.iv, cipher.doFinal(key))
        }
        AtomicFiles.write(file, byteArrayOf(sealed.iv.size.toByte()) + sealed.iv + sealed.ciphertext)
        return key
    }

    /** Null for a blob that no key of this class could have written. */
    private fun sealed(bytes: ByteArray): Sealed? {
        val ivSize = bytes.firstOrNull()?.toInt() ?: return null
        if (ivSize !in 1..MAX_IV_BYTES || bytes.size <= 1 + ivSize) return null
        return Sealed(bytes.copyOfRange(1, 1 + ivSize), bytes.copyOfRange(1 + ivSize, bytes.size))
    }

    private companion object {
        const val MAX_IV_BYTES = 32
    }
}
