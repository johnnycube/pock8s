package io.github.johnnycube.pock8s.domain.usecase.browse

import app.cash.turbine.test
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.ListState
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.model.NamespaceSource
import io.github.johnnycube.pock8s.domain.rbac.AccessQuery
import io.github.johnnycube.pock8s.domain.testing.FakeClusterRepository
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSessions
import io.github.johnnycube.pock8s.domain.testing.FakeNavigationStateStore
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Instant

class ObserveNamespacesTest {
    private val lab = Fixtures.cluster(defaultNamespace = "apps")
    private val sessions = FakeClusterSessions()
    private val navigation = FakeNavigationStateStore()
    private val observe = ObserveNamespaces(sessions, FakeClusterRepository(listOf(lab)), navigation)
    private val listing = sessions.session(lab.id).resources.table(ObserveNamespaces.NAMESPACES.groupKind, NamespaceScope.ClusterWide)

    @Test
    fun listsNamespacesSorted() = runTest {
        listing.value = ListState.Ready(Fixtures.namespaceTable("shop", "default", "apps"))
        observe(lab.id).test {
            val choices = awaitItem()
            assertEquals(listOf("apps", "default", "shop"), choices.names)
            assertEquals(NamespaceSource.LISTED, choices.source)
            assertFalse(choices.manualEntry)
        }
    }

    @Test
    fun withoutListPermissionItFallsBackToKnownNamesAndManualEntry() = runTest {
        navigation.favouriteList(lab.id, io.github.johnnycube.pock8s.domain.model.HistoryType.NAMESPACE).value = listOf("payments")
        navigation.state(lab.id).value = navigation.state(lab.id).value.withNamespace(NamespaceScope.Named("shop"))
        val forbidden = KubeFailure.Forbidden(AccessQuery("list", "", "namespaces"), null)
        listing.value = ListState.Forbidden(forbidden)
        observe(lab.id).test {
            val choices = awaitItem()
            assertEquals(listOf("apps", "shop", "payments"), choices.names)
            assertEquals(NamespaceSource.FALLBACK, choices.source)
            assertTrue(choices.manualEntry)
            assertEquals(forbidden, choices.failure)
        }
    }

    @Test
    fun anUnreachableClusterKeepsTheStaleList() = runTest {
        val cause = KubeFailure.Unreachable("offline")
        listing.value = ListState.Unreachable(Fixtures.namespaceTable("shop"), Instant.parse("2026-12-05T09:00:00Z"), cause)
        observe(lab.id).test {
            val choices = awaitItem()
            assertEquals(listOf("shop"), choices.names)
            assertEquals(NamespaceSource.STALE, choices.source)
            assertEquals(cause, choices.failure)
        }
    }

    /** Nothing is known yet of what may be listed: that is no missing permission. */
    @Test
    fun aListThatStillLoadsIsNoFallback() = runTest {
        listing.value = ListState.Syncing(null)
        observe(lab.id).test {
            val choices = awaitItem()
            assertEquals("LOADING", choices.source.name)
            assertEquals(null, choices.failure)
            assertFalse(choices.manualEntry)
        }
    }

    /** Before the user chose one, the list is that of the cluster's own namespace, or of `default`. */
    @Test
    fun theNamespaceInUseIsTheCurrentOneBeforeAnyWasChosen() = runTest {
        listing.value = ListState.Ready(Fixtures.namespaceTable("default", "apps"))
        observe(lab.id).test { assertEquals(NamespaceScope.Named("apps"), awaitItem().current) }
        val plain = Fixtures.cluster(defaultNamespace = null)
        ObserveNamespaces(sessions, FakeClusterRepository(listOf(plain)), navigation)(plain.id).test {
            assertEquals(NamespaceScope.Named("default"), awaitItem().current)
        }
    }

    @Test
    fun aClosedGateIsAFallbackWithTheReason() = runTest {
        sessions.failures[lab.id] = KubeFailure.Timeout
        observe(lab.id).test {
            val choices = awaitItem()
            assertEquals(KubeFailure.Timeout, choices.failure)
            assertEquals(listOf("apps"), choices.names)
        }
    }
}
