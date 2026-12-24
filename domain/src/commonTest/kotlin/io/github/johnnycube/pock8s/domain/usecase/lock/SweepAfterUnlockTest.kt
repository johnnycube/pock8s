package io.github.johnnycube.pock8s.domain.usecase.lock

import io.github.johnnycube.pock8s.domain.model.SecretValue
import io.github.johnnycube.pock8s.domain.model.VaultRef
import io.github.johnnycube.pock8s.domain.model.VaultSecret
import io.github.johnnycube.pock8s.domain.testing.FakeClusterRepository
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSessions
import io.github.johnnycube.pock8s.domain.testing.FakeCredentialVault
import io.github.johnnycube.pock8s.domain.testing.FakeIdentityConsentStore
import io.github.johnnycube.pock8s.domain.testing.FakeIdentityRepository
import io.github.johnnycube.pock8s.domain.testing.FakeLocalDatabase
import io.github.johnnycube.pock8s.domain.testing.FakeOidcLogin
import io.github.johnnycube.pock8s.domain.testing.FakeSecurityLog
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.testing.TestTime
import io.github.johnnycube.pock8s.domain.usecase.cluster.ClusterStore
import io.github.johnnycube.pock8s.domain.usecase.cluster.JoinSameLogins
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Gap item 3b: a lost database key must not take the vault's credentials in the same moment as the list. */
class SweepAfterUnlockTest {
    private val clusters = FakeClusterRepository()
    private val vault = FakeCredentialVault()
    private val store = ClusterStore(clusters, FakeIdentityRepository(), FakeIdentityConsentStore(), vault)
    private val join = JoinSameLogins(store, FakeOidcLogin(), FakeClusterSessions(), TestTime(), FakeSecurityLog())
    private val orphan = VaultRef.forCluster(Fixtures.cluster("gone").id, VaultRef.Purpose.TOKEN)

    private fun givenAnOrphan() {
        vault.entries[orphan] = VaultSecret.BearerToken(SecretValue("t"))
    }

    /** One unlock as the app runs it: the lock starts the sweep, then the database gate opens the database. */
    private fun TestScope.unlock(database: FakeLocalDatabase) {
        val sweeping = launch { SweepAfterUnlock(database, store, join)() }
        runCurrent()
        launch { database.open() }
        runCurrent()
        assertTrue(sweeping.isCompleted, "the sweep follows the gate's open")
    }

    @Test
    fun anOpenDatabaseIsSwept() = runTest {
        givenAnOrphan()
        val database = FakeLocalDatabase()
        unlock(database)
        assertEquals(1, database.openCount, "the gate opens it, the sweep does not try again")
        assertTrue(vault.entries.isEmpty())
    }

    /** A later unlock in the same process: the database is open already, and the sweep does not wait. */
    @Test
    fun aDatabaseOpenSinceAnEarlierUnlockIsSweptAtOnce() = runTest {
        val database = FakeLocalDatabase()
        database.open()
        givenAnOrphan()
        val sweeping = launch { SweepAfterUnlock(database, store, join)() }
        runCurrent()
        assertTrue(sweeping.isCompleted)
        assertTrue(vault.entries.isEmpty())
    }

    /** Until the gate opens, the sweep waits; a lock cancels it. */
    @Test
    fun theSweepWaitsForTheGate() = runTest {
        givenAnOrphan()
        val database = FakeLocalDatabase()
        val sweeping = launch { SweepAfterUnlock(database, store, join)() }
        runCurrent()
        assertFalse(sweeping.isCompleted)
        assertEquals(0, database.openCount)
        sweeping.cancel()
    }

    @Test
    fun anEmptyListAfterALostKeyKeepsTheCredentials() = runTest {
        givenAnOrphan()
        unlock(FakeLocalDatabase(replaced = true))
        assertEquals(setOf(orphan), vault.entries.keys)
    }

    /** A later process, before the user read of the loss: still not. */
    @Test
    fun aLossNotToldYetKeepsTheCredentials() = runTest {
        givenAnOrphan()
        unlock(FakeLocalDatabase(lost = true))
        assertEquals(setOf(orphan), vault.entries.keys)
    }

    /** Review finding dbkey-2: a failure counts once per unlock. */
    @Test
    fun aDatabaseThatDoesNotOpenIsNotSweptAndCountsOneTry() = runTest {
        givenAnOrphan()
        val database = FakeLocalDatabase().apply { opens += false }
        unlock(database)
        assertEquals(setOf(orphan), vault.entries.keys)
        assertEquals(1, database.openCount)
    }
}
