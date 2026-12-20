package io.github.johnnycube.pock8s.domain.usecase.lock

import app.cash.turbine.test
import io.github.johnnycube.pock8s.domain.model.CaFingerprint
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.ListQuery
import io.github.johnnycube.pock8s.domain.model.ListState
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.ProbeResult
import io.github.johnnycube.pock8s.domain.session.DefaultClusterSessions
import io.github.johnnycube.pock8s.domain.testing.FakeClusterRepository
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSessionFactory
import io.github.johnnycube.pock8s.domain.testing.FakeConnectionPool
import io.github.johnnycube.pock8s.domain.testing.FakeConnectionProbe
import io.github.johnnycube.pock8s.domain.testing.FakeCredentialVault
import io.github.johnnycube.pock8s.domain.testing.FakeIdentityConsentStore
import io.github.johnnycube.pock8s.domain.testing.FakeLocalNetworkAccess
import io.github.johnnycube.pock8s.domain.testing.FakeSecurityLog
import io.github.johnnycube.pock8s.domain.testing.FakeTokenRefreshes
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.testing.TestTime
import io.github.johnnycube.pock8s.domain.testing.TestWriteAuthority
import io.github.johnnycube.pock8s.domain.testing.idlePortForwards
import io.github.johnnycube.pock8s.domain.usecase.cluster.CheckLocalNetwork
import io.github.johnnycube.pock8s.domain.usecase.resource.ObserveResourceList
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A list on screen across a lock and an unlock, with the real session registry: it waits while locked and shows its
 * rows again after the unlock, with no retry and no "vault locked" state in between (the owner's report after v0.1.0).
 */
class LockRecoveryTest {
    private val time = TestTime()
    private val shop = NamespaceScope.Named("shop")
    private val table = Fixtures.podTable(Fixtures.podRow("api-1"))
    private val cluster = Fixtures.cluster(endpoint = Fixtures.endpoint().withPin(CaFingerprint("aa".repeat(32))))
    private val vault = FakeCredentialVault()

    /** Every new session serves the same pods, as the cluster would after a reconnect. */
    private val factory = FakeClusterSessionFactory { session ->
        session.discovery.ready(Fixtures.catalog)
        session.resources.table(GroupKind.POD, shop).value = ListState.Ready(table)
    }
    private val sessions = DefaultClusterSessions(
        factory,
        FakeClusterRepository(listOf(cluster)),
        FakeIdentityConsentStore(),
        vault,
        FakeConnectionProbe(Outcome.Success(ProbeResult(null))),
        FakeSecurityLog(),
        time,
        time,
        CheckLocalNetwork(FakeLocalNetworkAccess()),
    )
    private val refreshes = FakeTokenRefreshes()
    private val lockApp = LockApp(sessions, FakeConnectionPool(), vault, idlePortForwards(), TestWriteAuthority().window, refreshes)
    private val unlockApp = UnlockApp(vault, sessions, refreshes)
    private val pods = ObserveResourceList(sessions, time)(cluster.id, ListQuery(GroupKind.POD, shop))

    @Test
    fun aListOnScreenWaitsThroughTheLockAndShowsItsRowsAfterTheUnlock() = runTest {
        pods.test {
            assertEquals(ListState.Ready(table), awaitItem())
            lockApp()
            expectNoEvents()
            unlockApp()
            assertEquals(ListState.Ready(table), awaitItem())
            assertEquals(2, factory.created.size)
        }
    }

    @Test
    fun aListThatStartsWhileLockedOpensNothingUntilTheUnlock() = runTest {
        lockApp()
        // The screen collects again on return before the lock screen replaces it.
        pods.test {
            expectNoEvents()
            assertEquals(0, factory.created.size)
            unlockApp()
            assertEquals(ListState.Ready(table), awaitItem())
        }
    }
}
