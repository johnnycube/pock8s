package io.github.johnnycube.pock8s.app.platform

import android.content.Context
import app.cash.sqldelight.db.SqlDriver
import io.github.johnnycube.pock8s.data.db.DatabaseFiles
import io.github.johnnycube.pock8s.data.db.SqlCipherDatabases
import io.github.johnnycube.pock8s.data.db.SqlLocalDatabase
import io.github.johnnycube.pock8s.data.vault.AtomicFiles
import io.github.johnnycube.pock8s.data.vault.DatabaseKeyStore
import io.github.johnnycube.pock8s.data.vault.InsecureKeystoreException
import io.github.johnnycube.pock8s.data.vault.KeystoreUnavailableException
import io.github.johnnycube.pock8s.data.vault.KeystoreWrappingKey
import io.github.johnnycube.pock8s.data.vault.SoftwareKeyPolicy
import kotlinx.coroutines.Dispatchers
import java.io.File
import java.io.IOException

/** Where the app keeps its encrypted files. All in `noBackupFilesDir`, credential-encrypted storage, never backed up. */
object Storage {
    fun vaultFile(context: Context): File = context.noBackupFilesDir.resolve("vault/credentials.bin")

    fun databaseKeyFile(context: Context): File = context.noBackupFilesDir.resolve("database.key")

    /** Theme and lock timeout: readable before the unlock, no secret (`FileAppSettingsStore`). */
    fun appSettingsFile(context: Context): File = context.noBackupFilesDir.resolve("settings/app.properties")

    /** There while a cluster list lost with its key was not told to the user. Empty. */
    fun lossNoteFile(context: Context): File = context.noBackupFilesDir.resolve("cluster-list-lost")

    /**
     * The SQLCipher database: the clusters with their CA pins and consents, the user's descriptors, the action and security
     * logs and the document cache. Opened after the unlock (`DatabaseGate`), or by the first statement.
     */
    fun database(context: Context): SqlLocalDatabase = SqlLocalDatabase(databaseFiles(context), Dispatchers.IO)

    internal fun databaseFiles(context: Context): KeyedDatabaseFiles = KeyedDatabaseFiles(
        keys = DatabaseKeyStore(
            databaseKeyFile(context),
            KeystoreWrappingKey(
                context,
                KeystoreWrappingKey.DATABASE_ALIAS,
                userAuthentication = false,
                softwareKeys = SoftwareKeyPolicy.allowWhenDebuggable(context),
            ),
        ),
        lossNote = lossNoteFile(context),
        database = object : KeyedDatabase {
            private val aside = DatabaseAside(context.noBackupFilesDir, SqlCipherDatabases.FILE_NAME)

            override fun open(key: ByteArray): SqlDriver = SqlCipherDatabases.open(context, key)

            override fun exists(): Boolean = aside.exists()

            override fun moveAside() = aside.move()

            override fun mayPass(error: Throwable): Boolean = SqlCipherDatabases.mayPass(error)
        },
    )
}

/** The database file as its key's owner needs it. A test plays it on the JVM. */
internal interface KeyedDatabase {
    fun open(key: ByteArray): SqlDriver

    /** True also when that cannot be told. */
    fun exists(): Boolean

    fun moveAside()

    fun mayPass(error: Throwable): Boolean
}

/**
 * The database, its key and the note of a lost list, in an order in which the process may end anywhere (spec, "Persistence").
 *
 * A lost key: the note, then the database moves aside, then the new key is written (`DatabaseKeyStore.obtain`). Until that
 * last step the old blob is there and the next start proves the loss again, so no new key ever stands beside an old database.
 * A key file that cannot be read now, or a Keystore that gives no answer, throws before any of it: nothing moves.
 *
 * A reset (`ResetLocalData`): the database moves aside, then the key goes, then the note of an earlier loss. A key that
 * keeps failing is part of what the reset starts over, so the next open makes a new key and an empty database. A process
 * that ends after the move finds the old key without a database, and that opens an empty one too.
 */
internal class KeyedDatabaseFiles(
    private val keys: DatabaseKeyStore,
    private val lossNote: File,
    private val database: KeyedDatabase,
) : DatabaseFiles {
    @Volatile
    override var replacedInThisProcess: Boolean = false
        private set

    override fun open(): SqlDriver {
        var movedAside = false
        val result = keys.obtain { hadKey ->
            // Neither a key nor a database: the first start, or a reset that was cut off after the move.
            if (hadKey || database.exists()) {
                AtomicFiles.write(lossNote, ByteArray(0))
                database.moveAside()
                movedAside = true
            }
        }
        // Also for a key file that went missing beside a database: the vault's entries lost their list all the same.
        if (movedAside) replacedInThisProcess = true
        return try {
            database.open(result.key)
        } finally {
            result.key.fill(0)
        }
    }

    override fun moveAside() {
        database.moveAside()
        keys.delete()
        forgetLoss()
    }

    override fun listLost(): Boolean = lossNote.exists()

    override fun forgetLoss() {
        if (lossNote.exists() && !lossNote.delete()) throw IOException("cannot delete the note of the lost list")
    }

    override fun mayPass(error: Throwable): Boolean = when (error) {
        is KeystoreUnavailableException, is IOException -> true
        else -> database.mayPass(error)
    }

    override fun keyWithheld(error: Throwable): Boolean = error is KeystoreUnavailableException

    override fun softwareKeysOnly(error: Throwable): Boolean = error is InsecureKeystoreException
}

/**
 * The SQLite files of [name] in [directory] and the one copy of them kept aside: `<name>.aside`, with the same suffixes.
 * Moving aside replaces an older copy, so there is never more than one. Nothing in the app reads the copy; it stays
 * encrypted, in `noBackupFilesDir`, until the next move or until the app's data is cleared (spec, "Persistence").
 */
internal class DatabaseAside(
    private val directory: File,
    private val name: String,
    private val rename: (File, File) -> Boolean = File::renameTo,
) {
    fun exists(): Boolean = SUFFIXES.any { file(it).exists() }

    /**
     * Throws when a file stays where it was, or an older copy cannot go. Without a database file there is nothing to keep:
     * the copy aside stays as it is, and what the database left beside it goes, so that a new database does not take it up.
     * With one, its journal and WAL move first and the database last, and a move that fails puts back what it moved, so a
     * new database never starts beside the old one's WAL.
     */
    fun move() {
        try {
            if (file("").exists()) replaceCopy() else dropStrays()
        } finally {
            AtomicFiles.syncDirectory(directory)
        }
    }

    private fun dropStrays() {
        SIDE_FILES.forEach { suffix ->
            val stray = file(suffix)
            if (stray.exists() && !stray.delete()) throw IOException("cannot delete what the database left behind")
        }
    }

    private fun replaceCopy() {
        SUFFIXES.forEach { suffix ->
            val old = asideOf(suffix)
            if (old.exists() && !old.delete()) throw IOException("cannot delete the older copy of the database")
        }
        val moved = mutableListOf<String>()
        try {
            (SIDE_FILES + "").filter { file(it).exists() }.forEach { suffix ->
                if (!rename(file(suffix), asideOf(suffix))) throw IOException("cannot move the database aside")
                moved += suffix
            }
        } catch (e: IOException) {
            moved.forEach { rename(asideOf(it), file(it)) }
            throw e
        }
    }

    private fun file(suffix: String): File = directory.resolve(name + suffix)

    private fun asideOf(suffix: String): File = directory.resolve("$name$ASIDE$suffix")

    private companion object {
        const val ASIDE = ".aside"
        val SIDE_FILES = listOf("-journal", "-wal", "-shm")
        val SUFFIXES = listOf("") + SIDE_FILES
    }
}
