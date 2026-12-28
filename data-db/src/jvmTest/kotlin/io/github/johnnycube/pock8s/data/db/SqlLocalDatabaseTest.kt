package io.github.johnnycube.pock8s.data.db

import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import io.github.johnnycube.pock8s.domain.model.DatabaseState
import io.github.johnnycube.pock8s.domain.model.SecretValue
import io.github.johnnycube.pock8s.domain.model.VaultRef
import io.github.johnnycube.pock8s.domain.model.VaultSecret
import io.github.johnnycube.pock8s.domain.testing.FakeClusterRepository
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSessions
import io.github.johnnycube.pock8s.domain.testing.FakeCredentialVault
import io.github.johnnycube.pock8s.domain.testing.FakeIdentityConsentStore
import io.github.johnnycube.pock8s.domain.testing.FakeIdentityRepository
import io.github.johnnycube.pock8s.domain.testing.FakeOidcLogin
import io.github.johnnycube.pock8s.domain.testing.FakeSecurityLog
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.testing.TestTime
import io.github.johnnycube.pock8s.domain.usecase.cluster.ClusterStore
import io.github.johnnycube.pock8s.domain.usecase.cluster.JoinSameLogins
import io.github.johnnycube.pock8s.domain.usecase.lock.SweepAfterUnlock
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import java.io.File
import java.io.IOException
import java.nio.file.Files
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** On a real SQLite file: a database that does not open is a state with a screen, never a crash. */
class SqlLocalDatabaseTest {
    private val directory: File = Files.createTempDirectory("pock8s-db").toFile()
    private val file = directory.resolve("pock8s.db")
    private val aside = directory.resolve("pock8s.db.aside")

    @AfterTest
    fun cleanUp() {
        directory.deleteRecursively()
    }

    /** The platform's files, on the JVM: no key, a plain SQLite file. */
    private inner class PlainFiles(var failure: Exception? = null) : DatabaseFiles {
        var opens = 0
        override val replacedInThisProcess: Boolean = false

        override fun open(): SqlDriver {
            opens++
            failure?.let { throw it }
            return JdbcSqliteDriver("jdbc:sqlite:${file.absolutePath}").also { driver ->
                if (driver.version() == 0L) {
                    Pock8sDatabase.Schema.create(driver)
                    driver.execute(null, "PRAGMA user_version = ${Pock8sDatabase.Schema.version}", 0)
                }
            }
        }

        var withheld = false

        override fun keyWithheld(error: Throwable): Boolean = withheld

        override fun moveAside() {
            aside.delete()
            if (file.exists() && !file.renameTo(aside)) throw IOException("cannot move the database aside")
        }

        override fun listLost() = false

        override fun forgetLoss() = Unit

        override fun mayPass(error: Throwable) = error is IOException

        override fun softwareKeysOnly(error: Throwable) = error is SecurityException
    }

    private fun SqlDriver.version(): Long = executeQuery(
        null,
        "PRAGMA user_version",
        { app.cash.sqldelight.db.QueryResult.Value(if (it.next().value) it.getLong(0)!! else 0L) },
        0,
    ).value

    @Test
    fun `a corrupt file fails the open with a lasting failure, throws nothing and stays as it was`() = runTest {
        val garbage = ByteArray(8192) { (it * 31).toByte() }
        file.writeBytes(garbage)
        val local = SqlLocalDatabase(PlainFiles(), EmptyCoroutineContext)

        local.open()

        assertEquals(DatabaseState.Failed(mayPass = false), local.state.value)
        assertContentEquals(garbage, file.readBytes(), "nothing deleted or rewritten")
        assertTrue(local.state.value.let { it is DatabaseState.Failed && it.offersReset })
    }

    /** No try and no reset gives the device secure hardware, so neither is offered, however often it fails. */
    @Test
    fun `software keys only are a failure of their own that never offers the reset, and the file stays`() = runTest {
        val content = ByteArray(64) { it.toByte() }
        file.writeBytes(content)
        val local = SqlLocalDatabase(PlainFiles(failure = SecurityException("software")), EmptyCoroutineContext)
        local.open()
        assertEquals(DatabaseState.Failed(mayPass = false, softwareKeys = true), local.state.value)
        repeat(DatabaseState.Failed.TRIES_BEFORE_RESET) {
            local.deviceLocked()
            local.open()
            assertFalse((local.state.value as DatabaseState.Failed).offersReset)
        }
        assertContentEquals(content, file.readBytes())
        assertFalse(aside.exists())
    }

    /** The Keystore gives the key again after a lock of the phone, so a reset is not offered before one. */
    @Test
    fun `a withheld key gets the reset only when it stays withheld across a lock of the phone`() = runTest {
        val files = PlainFiles(failure = IOException("no key")).apply { withheld = true }
        val local = SqlLocalDatabase(files, EmptyCoroutineContext)
        fun failed() = local.state.value as DatabaseState.Failed
        local.deviceLocked()
        repeat(4) { local.open() }
        assertFalse(failed().acrossDeviceLock, "a lock before the first failure says nothing")
        assertFalse(failed().offersReset)
        local.deviceLocked()
        local.open()
        assertTrue(failed().offersReset)
    }

    @Test
    fun `a failure that may pass counts the tries in a row and the reset comes after the third`() = runTest {
        val files = PlainFiles(failure = IOException("storage busy"))
        val local = SqlLocalDatabase(files, EmptyCoroutineContext)
        local.open()
        assertEquals(DatabaseState.Failed(mayPass = true, inARow = 1), local.state.value)
        assertFalse((local.state.value as DatabaseState.Failed).offersReset)
        local.open()
        local.open()
        assertTrue((local.state.value as DatabaseState.Failed).offersReset)

        files.failure = null
        local.open()
        assertEquals(DatabaseState.Open, local.state.value)
        local.open()
        assertEquals(4, files.opens, "an open database is not opened again")
        assertEquals(1, local.openings.value, "only the one that worked")
    }

    @Test
    fun `moving aside closes it, keeps one old file and the next open starts empty`() = runTest {
        val local = SqlLocalDatabase(PlainFiles(), EmptyCoroutineContext)
        local.open()
        val repository = SqlClusterRepository(local.database, EmptyCoroutineContext)
        repository.save(Fixtures.cluster())
        assertEquals(1, repository.observeAll().first().size)
        assertEquals(1, local.openings.value)

        local.moveAside()
        assertEquals(DatabaseState.Closed, local.state.value)
        assertTrue(aside.exists())
        assertFalse(file.exists())

        local.open()
        assertEquals(DatabaseState.Open, local.state.value)
        assertEquals(2, local.openings.value, "the new database is told from the old one")
        assertEquals(emptyList(), repository.observeAll().first())
    }

    /** A rotation or the lock that the reset brings may cancel the caller; the open finishes and its state stands. */
    @Test
    fun `an open that is cancelled finishes`() = runTest {
        val local = SqlLocalDatabase(PlainFiles(), EmptyCoroutineContext)
        val job = launch { local.open() }
        job.cancel()
        runCurrent()
        local.open()
        assertEquals(DatabaseState.Open, local.state.value)
    }

    /**
     * Regression: the sweep after the unlock and `DatabaseGate` both opened the database, so one unlock counted two
     * failed tries and Reset local data came after one unlock and one Try again. AppLock starts the sweep as the app
     * shows; the gate opens once it is composed.
     */
    @Test
    fun `one unlock counts one try, though the sweep and the database screen both follow it`() = runTest {
        val files = PlainFiles(failure = IOException("storage busy"))
        val local = SqlLocalDatabase(files, EmptyCoroutineContext)
        val vault = FakeCredentialVault()
        val orphan = VaultRef.forCluster(Fixtures.cluster("gone").id, VaultRef.Purpose.TOKEN)
        vault.entries[orphan] = VaultSecret.BearerToken(SecretValue("t"))
        val store = ClusterStore(FakeClusterRepository(), FakeIdentityRepository(), FakeIdentityConsentStore(), vault)
        val sweep =
            SweepAfterUnlock(local, store, JoinSameLogins(store, FakeOidcLogin(), FakeClusterSessions(), TestTime(), FakeSecurityLog()))

        val sweeping = launch { sweep() }
        runCurrent()
        local.open()
        runCurrent()

        assertEquals(DatabaseState.Failed(mayPass = true, inARow = 1), local.state.value)
        assertEquals(1, files.opens)
        assertTrue(sweeping.isCompleted, "the sweep ends with the failure, without a try of its own")
        assertEquals(setOf(orphan), vault.entries.keys, "nothing is swept without the list")

        // The next unlock: the database screen tries again, the sweep follows its open.
        files.failure = null
        val next = launch { sweep() }
        runCurrent()
        local.open()
        runCurrent()
        assertEquals(DatabaseState.Open, local.state.value)
        assertEquals(2, files.opens)
        assertTrue(next.isCompleted)
        assertTrue(vault.entries.isEmpty(), "swept once open")
    }
}
