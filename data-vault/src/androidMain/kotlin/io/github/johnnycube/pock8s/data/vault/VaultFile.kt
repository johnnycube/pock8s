package io.github.johnnycube.pock8s.data.vault

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.channels.FileChannel
import java.nio.file.StandardOpenOption

/**
 * The vault file is damaged: wrong magic, unknown version, truncated, or a ref of bytes that are no modified UTF-8. A plain
 * [IOException] instead says the file gave no answer now, which proves nothing about it.
 */
class VaultFileCorruptedException(message: String, cause: Throwable? = null) : IOException(message, cause)

/**
 * The vault's file: the content key wrapped by the Keystore key, and one sealed entry per vault ref.
 *
 * Refs stay in the clear on purpose. They name owners by random ids and purposes, nothing secret, and keeping them
 * readable lets `delete` work while the vault is locked, which removing a cluster needs.
 */
internal class VaultDocument(val wrappedKey: Sealed?, val entries: Map<String, Sealed>) {
    fun with(ref: String, sealed: Sealed): VaultDocument = VaultDocument(wrappedKey, entries + (ref to sealed))

    fun without(ref: String): VaultDocument = VaultDocument(wrappedKey, entries - ref)

    companion object {
        val Empty: VaultDocument = VaultDocument(null, emptyMap())
    }
}

/** Reads and writes [VaultDocument]s in one file, never leaving a half-written one behind. */
internal class VaultFileStore(private val file: File) {
    fun read(): VaultDocument {
        if (!file.exists()) return VaultDocument.Empty
        // A failure to read the file proves nothing about it; one while parsing its bytes in memory is damage.
        val input = DataInputStream(ByteArrayInputStream(file.readBytes()))
        try {
            if (input.readInt() != MAGIC) throw VaultFileCorruptedException("not a vault file")
            val version = input.readInt()
            if (version != VaultAad.FORMAT_VERSION) throw VaultFileCorruptedException("unknown vault format $version")
            val wrapped = if (input.readBoolean()) input.readSealed() else null
            val count = input.readInt()
            if (count !in 0..MAX_ENTRIES) throw VaultFileCorruptedException("bad entry count")
            val entries = LinkedHashMap<String, Sealed>(count)
            repeat(count) { entries[input.readUTF()] = input.readSealed() }
            return VaultDocument(wrapped, entries)
        } catch (e: IOException) {
            // Truncated (`EOFException`), or a ref of bytes that are no modified UTF-8 (`UTFDataFormatException`).
            throw e as? VaultFileCorruptedException ?: VaultFileCorruptedException("truncated vault file or a ref that is no text", e)
        }
    }

    fun write(document: VaultDocument) {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).use { out ->
            out.writeInt(MAGIC)
            out.writeInt(VaultAad.FORMAT_VERSION)
            out.writeBoolean(document.wrappedKey != null)
            document.wrappedKey?.let { out.writeSealed(it) }
            out.writeInt(document.entries.size)
            document.entries.forEach { (ref, sealed) ->
                out.writeUTF(ref)
                out.writeSealed(sealed)
            }
        }
        AtomicFiles.write(file, bytes.toByteArray())
    }

    /**
     * Deletes the file and a temporary one a write left behind. Throws when the file is still there afterwards: a reset
     * must not report success and then delete the key while the old file waits for it.
     */
    fun delete() {
        File(file.absoluteFile.parentFile, "${file.name}.tmp").delete()
        if (!file.delete() && file.exists()) throw IOException("the vault file cannot be deleted")
    }

    /**
     * Every IV here came from AES-GCM, which draws 12 bytes, the Keystore's included. Any other length is damage, and must
     * be told as such here: the cipher would refuse it with an error that reads like a Keystore that gave no answer.
     */
    private fun DataInputStream.readSealed(): Sealed {
        val iv = readBlock()
        if (iv.size != GCM_IV_BYTES) throw VaultFileCorruptedException("bad IV length")
        return Sealed(iv, readBlock())
    }

    private fun DataInputStream.readBlock(): ByteArray {
        val size = readInt()
        if (size !in 0..MAX_BLOCK) throw VaultFileCorruptedException("bad block size")
        return ByteArray(size).also(::readFully)
    }

    private fun DataOutputStream.writeSealed(sealed: Sealed) {
        writeInt(sealed.iv.size)
        write(sealed.iv)
        writeInt(sealed.ciphertext.size)
        write(sealed.ciphertext)
    }

    private companion object {
        /** "P8VT". */
        const val MAGIC = 0x50385654
        const val MAX_ENTRIES = 10_000
        const val MAX_BLOCK = 1 shl 20
        const val GCM_IV_BYTES = 12
    }
}

/**
 * Atomic replacement of a small file (security review, Vault 4): write a temporary file next to the target, fsync it,
 * rename it over the target, then fsync the directory. A crash leaves either the old or the new file, never a mix, so
 * a power cut during a put cannot lose the wrapped content key and with it every credential.
 */
object AtomicFiles {
    fun write(target: File, bytes: ByteArray) {
        val directory = target.absoluteFile.parentFile ?: throw IOException("no parent directory for the vault file")
        if (!directory.isDirectory && !directory.mkdirs()) throw IOException("cannot create the vault directory")
        val temporary = File(directory, "${target.name}.tmp")
        FileOutputStream(temporary).use { out ->
            out.write(bytes)
            out.flush()
            out.fd.sync()
        }
        if (!temporary.renameTo(target)) {
            temporary.delete()
            throw IOException("cannot replace the vault file")
        }
        syncDirectory(directory)
    }

    /**
     * Makes a rename or a deletion in [directory] durable. Not every platform lets a directory be opened for this; then the
     * rename alone stands.
     */
    fun syncDirectory(directory: File) {
        try {
            FileChannel.open(directory.toPath(), StandardOpenOption.READ).use { it.force(true) }
        } catch (_: IOException) {
            // Best effort: the rename is atomic either way, only its durability across a power cut is weaker.
        } catch (_: UnsupportedOperationException) {
            // Same as above on file systems that cannot open directories.
        }
    }
}
