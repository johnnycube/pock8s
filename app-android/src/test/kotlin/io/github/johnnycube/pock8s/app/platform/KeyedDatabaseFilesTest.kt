package io.github.johnnycube.pock8s.app.platform

import app.cash.sqldelight.Query
import app.cash.sqldelight.Transacter
import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlCursor
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.db.SqlPreparedStatement
import io.github.johnnycube.pock8s.data.vault.DatabaseKeyStore
import io.github.johnnycube.pock8s.data.vault.InsecureKeystoreException
import io.github.johnnycube.pock8s.data.vault.KeySecurityLevel
import io.github.johnnycube.pock8s.data.vault.KeystoreUnavailableException
import io.github.johnnycube.pock8s.data.vault.WrappingKey
import io.github.johnnycube.pock8s.data.vault.WrappingKeyInvalidatedException
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The clusters go only with a key that is lost for certain, and then the database moves aside, never deleted. The key
 * store is the real one, on a software key; the database is a file whose first line names the key it opens with.
 */
class KeyedDatabaseFilesTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val wrapping = SoftwareKey()
    private val keyFile get() = folder.root.resolve("database.key")
    private val note get() = folder.root.resolve("cluster-list-lost")
    private val database by lazy { FileDatabase(folder.root) }

    private fun files() = KeyedDatabaseFiles(DatabaseKeyStore(keyFile, wrapping), note, database)

    private fun givenAListOfClusters() {
        files().open()
        database.rows += listOf("lab", "prod")
        database.save()
    }

    @Test
    fun `a decryption that fails once for a while keeps the clusters, and the next try opens them`() {
        givenAListOfClusters()
        wrapping.failures += KeystoreUnavailableException("busy")

        val files = files()
        val error = assertFailsWith<KeystoreUnavailableException> { files.open() }
        assertTrue(files.mayPass(error), "Try again, no reset offered at first")
        assertFalse(files.replacedInThisProcess)
        assertFalse(note.exists())
        assertFalse(database.asideFile.exists(), "nothing moved aside")

        files.open()
        assertEquals(listOf("lab", "prod"), database.rows)
    }

    /** A release build on an emulator: the key that a first start makes is refused. */
    @Test
    fun `software keys only are told apart, and nothing is written or moved`() {
        wrapping.createFailures += InsecureKeystoreException("software")
        val files = files()
        val error = assertFailsWith<InsecureKeystoreException> { files.open() }
        assertTrue(files.softwareKeysOnly(error))
        assertFalse(files.mayPass(error))
        assertFalse(files.keyWithheld(error))
        assertEquals(emptyList(), folder.root.list()!!.toList())

        givenAListOfClusters()
        wrapping.failures += InsecureKeystoreException("software")
        assertTrue(files.softwareKeysOnly(assertFailsWith<InsecureKeystoreException> { files.open() }))
        assertFalse(database.asideFile.exists(), "nothing moved aside")
        assertFalse(note.exists())
        files.open()
        assertEquals(listOf("lab", "prod"), database.rows)
    }

    @Test
    fun `every other failure is no matter of software keys`() {
        listOf(
            KeystoreUnavailableException("busy"),
            WrappingKeyInvalidatedException("gone"),
            IOException("disk"),
            IllegalStateException("?"),
        ).forEach { assertFalse(files().softwareKeysOnly(it), "$it") }
    }

    @Test
    fun `a key file that cannot be read keeps the database where it is`() {
        givenAListOfClusters()
        assertTrue(keyFile.setReadable(false, false))
        val files = files()
        try {
            assertTrue(files.mayPass(assertFailsWith<IOException> { files.open() }))
        } finally {
            keyFile.setReadable(true, false)
        }
        assertFalse(database.asideFile.exists())
        files.open()
        assertEquals(listOf("lab", "prod"), database.rows)
    }

    @Test
    fun `a lost key notes the loss, moves the old database aside and starts an empty one`() {
        givenAListOfClusters()
        val old = database.file.readText()
        wrapping.invalidate()

        val files = files()
        files.open()

        assertTrue(files.replacedInThisProcess, "the sweep must not run in this process")
        assertTrue(files.listLost(), "the user is told")
        assertEquals(old, database.asideFile.readText(), "the old file is kept, not deleted")
        assertEquals(emptyList(), database.rows)
        files.forgetLoss()
        assertFalse(files.listLost())
    }

    @Test
    fun `a reset moves the database aside, keeps only one copy, and a new key opens an empty one`() {
        givenAListOfClusters()
        val files = files()
        files.moveAside()
        files.open()
        database.rows += "dev"
        database.save()
        val second = database.file.readText()

        files.moveAside()

        assertEquals(second, database.asideFile.readText(), "the newer copy replaced the older one")
        assertEquals(listOf("pock8s.db.aside"), folder.root.list()!!.filter { "aside" in it })
        files.open()
        assertEquals(emptyList(), database.rows)
        assertFalse(files.replacedInThisProcess, "a reset is no lost key")
    }

    @Test
    fun `a database that cannot be moved aside keeps the old key, so the next start proves the loss again`() {
        givenAListOfClusters()
        wrapping.invalidate()
        val blob = keyFile.readBytes()
        database.stuck = true
        assertFailsWith<IOException> { files().open() }
        assertTrue(blob.contentEquals(keyFile.readBytes()), "no new key beside the old database")
        database.stuck = false
        files().open()
        assertEquals(emptyList(), database.rows)
    }

    /** Regression: a reset that kept the key kept the failure, and the screen came back after every reset. */
    @Test
    fun `a key file that keeps failing to read is replaced by a reset, which then opens an empty database`() {
        givenAListOfClusters()
        assertTrue(keyFile.setReadable(false, false))
        val files = files()
        try {
            assertFailsWith<IOException> { files.open() }
            files.moveAside()
            files.open()
        } finally {
            keyFile.setReadable(true, false)
        }
        assertEquals(emptyList(), database.rows)
        assertFalse(files.listLost(), "a reset is no loss to tell")
        assertFalse(files.replacedInThisProcess, "a reset is no lost key")
    }

    @Test
    fun `a Keystore that always fails on the key's alias is started over by a reset`() {
        givenAListOfClusters()
        wrapping.broken = true
        val files = files()
        assertFailsWith<KeystoreUnavailableException> { files.open() }
        assertFailsWith<KeystoreUnavailableException> { files.open() }

        files.moveAside()

        files.open()
        assertEquals(emptyList(), database.rows)
        assertFalse(wrapping.broken, "the alias was deleted too")
    }

    /** A reset cut off after the move: the old key and no database. */
    @Test
    fun `a key without a database opens an empty one and tells no loss`() {
        givenAListOfClusters()
        database.moveAside()
        val files = files()
        files.open()
        assertEquals(emptyList(), database.rows)
        assertFalse(files.listLost())
        assertFalse(files.replacedInThisProcess)
    }

    /** A key file that went missing beside a database also leaves the vault without its list. */
    @Test
    fun `a missing key file beside a database counts as a lost key for the sweep`() {
        givenAListOfClusters()
        assertTrue(keyFile.delete())
        val files = files()
        files.open()
        assertTrue(files.listLost())
        assertTrue(files.replacedInThisProcess, "the sweep must not run in this process")
        assertTrue(database.asideFile.exists())
    }

    /** Regression: the second try after a cut-off loss deleted the only copy and moved nothing. */
    @Test
    fun `a loss whose new key fails keeps the old database aside through the next try`() {
        givenAListOfClusters()
        val old = database.file.readText()
        wrapping.invalidate()
        wrapping.createFailures += KeystoreUnavailableException("busy generating")

        assertFailsWith<KeystoreUnavailableException> { files().open() }
        assertEquals(old, database.asideFile.readText())

        files().open()
        assertEquals(old, database.asideFile.readText(), "the one copy is kept")
        assertEquals(emptyList(), database.rows)
    }

    @Test
    fun `a second reset without a database keeps the copy aside`() {
        givenAListOfClusters()
        val old = database.file.readText()
        val files = files()
        files.moveAside()
        files.moveAside()
        assertEquals(old, database.asideFile.readText())
    }

    /** Regression: the database moved and its WAL stayed, where the next database would take it up. */
    @Test
    fun `a side file that cannot be moved keeps the database and its WAL together`() {
        givenAListOfClusters()
        val wal = folder.root.resolve("pock8s.db-wal").apply { writeText("frames") }
        val shm = folder.root.resolve("pock8s.db-shm").apply { writeText("index") }
        database.stuckSuffixes += "-shm"
        val files = files()

        assertFailsWith<IOException> { files.moveAside() }

        assertTrue(database.file.exists(), "the database is back in its place")
        assertTrue(wal.exists(), "the WAL moved before the failure and is put back")
        assertTrue(shm.exists())
        assertFalse(database.asideFile.exists())
        database.stuckSuffixes.clear()
        files.moveAside()
        assertFalse(wal.exists())
        assertEquals("frames", folder.root.resolve("pock8s.db.aside-wal").readText())
    }

    @Test
    fun `what a database left behind without its file goes, and the copy aside stays`() {
        givenAListOfClusters()
        val old = database.file.readText()
        val files = files()
        files.moveAside()
        val stray = folder.root.resolve("pock8s.db-wal").apply { writeText("frames") }
        files.moveAside()
        assertFalse(stray.exists())
        assertEquals(old, database.asideFile.readText())
    }

    /** A file whose first line is the hex of the key that opens it, then one row per line. */
    private class FileDatabase(directory: File) : KeyedDatabase {
        val file: File = directory.resolve("pock8s.db")
        val asideFile: File = directory.resolve("pock8s.db.aside")

        /** Files whose rename fails, by suffix. */
        val stuckSuffixes = mutableSetOf<String>()
        private val aside = DatabaseAside(directory, "pock8s.db") { from, to ->
            stuckSuffixes.none { from.name == "pock8s.db$it" } && from.renameTo(to)
        }
        private var header = ""
        val rows = mutableListOf<String>()
        var stuck = false

        override fun open(key: ByteArray): SqlDriver {
            val hex = key.joinToString("") { "%02x".format(it) }
            rows.clear()
            if (file.exists()) {
                val lines = file.readLines()
                if (lines.firstOrNull() != hex) throw IllegalStateException("file is not a database")
                rows += lines.drop(1)
            }
            header = hex
            save()
            return NoDriver
        }

        fun save() = file.writeText((listOf(header) + rows).joinToString("\n"))

        override fun exists() = aside.exists()

        override fun moveAside() {
            if (stuck) throw IOException("cannot move the database aside")
            aside.move()
        }

        override fun mayPass(error: Throwable) = false
    }

    private object NoDriver : SqlDriver {
        override fun <R> executeQuery(
            identifier: Int?,
            sql: String,
            mapper: (SqlCursor) -> QueryResult<R>,
            parameters: Int,
            binders: (SqlPreparedStatement.() -> Unit)?,
        ): QueryResult<R> = error("no statements here")

        override fun execute(
            identifier: Int?,
            sql: String,
            parameters: Int,
            binders: (SqlPreparedStatement.() -> Unit)?,
        ): QueryResult<Long> = error("no statements here")

        override fun newTransaction(): QueryResult<Transacter.Transaction> = error("no statements here")

        override fun currentTransaction(): Transacter.Transaction? = null

        override fun addListener(vararg queryKeys: String, listener: Query.Listener) = Unit

        override fun removeListener(vararg queryKeys: String, listener: Query.Listener) = Unit

        override fun notifyListeners(vararg queryKeys: String) = Unit

        override fun close() = Unit
    }

    /**
     * AES-GCM in the JVM in place of the Keystore. [failures] are thrown by the next calls, one each, [createFailures] by the
     * next creations. A [broken] alias fails every decryption until it is deleted, as an OEM Keystore can.
     */
    private class SoftwareKey : WrappingKey {
        private var key: SecretKey? = null
        private var invalidated = false
        val failures: ArrayDeque<Exception> = ArrayDeque()
        val createFailures: ArrayDeque<Exception> = ArrayDeque()
        var broken = false

        fun invalidate() {
            invalidated = true
        }

        override fun createCipher(): Cipher {
            failures.removeFirstOrNull()?.let { throw it }
            createFailures.removeFirstOrNull()?.let { throw it }
            val fresh = SecretKeySpec(ByteArray(32).also(SecureRandom()::nextBytes), "AES")
            key = fresh
            invalidated = false
            return Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, fresh) }
        }

        override fun encryptCipher(): Cipher = error("not used by the database key")

        override fun decryptCipher(iv: ByteArray): Cipher {
            failures.removeFirstOrNull()?.let { throw it }
            if (broken) throw KeystoreUnavailableException("this alias always fails")
            val current = key
            if (invalidated || current == null) throw WrappingKeyInvalidatedException("invalidated")
            return Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, current, GCMParameterSpec(128, iv)) }
        }

        override fun securityLevel(): KeySecurityLevel? = key?.let { KeySecurityLevel.TRUSTED_ENVIRONMENT }

        override fun delete() {
            key = null
            broken = false
        }
    }
}
