package io.github.johnnycube.pock8s.domain.usecase.resource

import app.cash.turbine.test
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.ListQuery
import io.github.johnnycube.pock8s.domain.model.ListState
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.OwnerRef
import io.github.johnnycube.pock8s.domain.model.Selectors
import io.github.johnnycube.pock8s.domain.model.UnsupportedAuth
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSessions
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.testing.TestTime
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.minutes

class ObserveResourceListTest {
    private val time = TestTime()
    private val sessions = FakeClusterSessions()
    private val cluster = Fixtures.cluster().id
    private val session = sessions.session(cluster)
    private val observe = ObserveResourceList(sessions, time)
    private val shop = NamespaceScope.Named("shop")
    private val table = Fixtures.podTable(Fixtures.podRow("api-1"))

    @Test
    fun waitsForDiscoveryThenWatchesTheServerTable() = runTest {
        val pods = session.resources.table(GroupKind.POD, shop)
        observe(cluster, ListQuery(GroupKind.POD, shop)).test {
            assertEquals(ListState.Syncing(), awaitItem())
            session.discovery.ready(Fixtures.catalog)
            assertEquals(ListState.Syncing(), awaitItem())
            pods.value = ListState.Ready(table)
            assertEquals(ListState.Ready(table), awaitItem())
        }
    }

    @Test
    fun clusterScopedKindsIgnoreTheNamespaceAndUnknownKindsFail() = runTest {
        session.discovery.ready(Fixtures.catalog)
        val nodes = session.resources.table(GroupKind.NODE, NamespaceScope.ClusterWide)
        nodes.value = ListState.Ready(Fixtures.namespaceTable())
        observe(cluster, ListQuery(GroupKind.NODE, shop)).test {
            assertEquals(ListState.Ready(Fixtures.namespaceTable()), awaitItem())
        }
        val gadget = GroupKind("example.com", "Gadget")
        observe(cluster, ListQuery(gadget, shop)).test {
            assertEquals(ListState.Failed(KubeFailure.UnknownKind(gadget.toString())), awaitItem())
        }
    }

    @Test
    fun aConnectionLossKeepsTheLastTableWithItsAge() = runTest {
        session.discovery.ready(Fixtures.catalog)
        val pods = session.resources.table(GroupKind.POD, shop)
        pods.value = ListState.Ready(table)
        observe(cluster, ListQuery(GroupKind.POD, shop)).test {
            assertEquals(ListState.Ready(table), awaitItem())
            pods.value = ListState.Failed(KubeFailure.Unreachable("offline"))
            val since = time.now()
            // A failed watch does not retry by itself, so nothing claims to reconnect.
            assertEquals(ListState.Unreachable(table, since, KubeFailure.Unreachable("offline"), reconnecting = false), awaitItem())
            time.advanceBy(2.minutes)
            pods.value = ListState.Failed(KubeFailure.Timeout)
            assertEquals(ListState.Unreachable(table, since, KubeFailure.Timeout, reconnecting = false), awaitItem())
            // The informer retrying with backoff: the same outage, now reconnecting.
            pods.value = ListState.Unreachable(null, time.now(), KubeFailure.Timeout)
            assertEquals(ListState.Unreachable(table, since, KubeFailure.Timeout, reconnecting = true), awaitItem())
            pods.value = ListState.Syncing()
            assertEquals(ListState.Syncing(table), awaitItem())
        }
    }

    @Test
    fun selectorsGoToTheServerAndOwnersAreFilteredHere() = runTest {
        session.discovery.ready(Fixtures.catalog)
        val owner = OwnerRef(ObjectRef(GroupKind.JOB, "shop", "nightly-1"), "uid-job", controller = true)
        val owned = Fixtures.podRow("nightly-1-abc", owners = listOf(owner))
        val selectors = Selectors(labels = "app=nightly")
        session.resources.table(GroupKind.POD, shop, selectors).value = ListState.Ready(Fixtures.podTable(owned, Fixtures.podRow("other")))
        observe(cluster, ListQuery(GroupKind.POD, shop, selectors, ownerUid = "uid-job")).test {
            assertEquals(ListState.Ready(Fixtures.podTable(owned)), awaitItem())
        }
    }

    @Test
    fun gateFailuresAreStates() = runTest {
        val unsupported = KubeFailure.CredentialUnsupported(UnsupportedAuth.ExecPlugin("aws"))
        sessions.failures[cluster] = unsupported
        observe(cluster, ListQuery(GroupKind.POD, shop)).test {
            assertEquals(ListState.Failed(unsupported), awaitItem())
        }
    }

    @Test
    fun aLockedVaultIsNoFailureStateTheListWaitsForTheUnlock() = runTest {
        session.discovery.ready(Fixtures.catalog)
        session.resources.table(GroupKind.POD, shop).value = ListState.Ready(table)
        observe(cluster, ListQuery(GroupKind.POD, shop)).test {
            assertEquals(ListState.Ready(table), awaitItem())
            sessions.disposeAll()
            expectNoEvents()
            sessions.session(cluster).apply {
                discovery.ready(Fixtures.catalog)
                resources.table(GroupKind.POD, shop).value = ListState.Ready(table)
            }
            sessions.resume()
            assertEquals(ListState.Ready(table), awaitItem())
        }
    }

    @Test
    fun aClosedSessionIsShownNotFrozen() = runTest {
        session.discovery.ready(Fixtures.catalog)
        session.resources.table(GroupKind.POD, shop).value = ListState.Ready(table)
        observe(cluster, ListQuery(GroupKind.POD, shop)).test {
            assertEquals(ListState.Ready(table), awaitItem())
            sessions.dispose(cluster)
            assertEquals(ListState.Failed(KubeFailure.SessionClosed), awaitItem())
        }
    }
}
