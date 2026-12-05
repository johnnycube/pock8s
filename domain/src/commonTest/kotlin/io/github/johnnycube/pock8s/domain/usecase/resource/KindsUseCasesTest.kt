package io.github.johnnycube.pock8s.domain.usecase.resource

import app.cash.turbine.test
import io.github.johnnycube.pock8s.domain.model.DiscoveryState
import io.github.johnnycube.pock8s.domain.model.KindCatalog
import io.github.johnnycube.pock8s.domain.model.KindsState
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.rbac.AccessRules
import io.github.johnnycube.pock8s.domain.rbac.ResourceRule
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSessions
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class ObserveKindsTest {
    private val sessions = FakeClusterSessions()
    private val cluster = Fixtures.cluster().id
    private val session = sessions.session(cluster)
    private val observe = ObserveKinds(sessions)

    @Test
    fun splitsKindsByOneRulesReviewPerNamespace() = runTest {
        session.access.rules["shop"] = AccessRules(listOf(ResourceRule(setOf("list"), setOf(""), setOf("pods", "services"))))
        session.discovery.ready(Fixtures.catalog)
        observe(cluster, NamespaceScope.Named("shop")).test {
            val ready = assertIs<KindsState.Ready>(awaitItem())
            assertTrue(Fixtures.pods in ready.listable)
            assertTrue(Fixtures.deployments in ready.restricted)
            assertFalse(Fixtures.widgetsV1beta1 in ready.listable + ready.restricted)
            assertTrue(ready.rulesKnown)
        }
        assertEquals(1, session.access.rulesCalls)
    }

    @Test
    fun aFailedReviewHidesNothing() = runTest {
        session.discovery.ready(Fixtures.catalog)
        observe(cluster, NamespaceScope.Named("shop")).test {
            val ready = assertIs<KindsState.Ready>(awaitItem())
            assertTrue(ready.restricted.isEmpty())
            assertFalse(ready.rulesKnown)
        }
        observe(cluster, NamespaceScope.All).test {
            assertEquals(Fixtures.catalog.preferred.filter { it.canList }, assertIs<KindsState.Ready>(awaitItem()).listable)
        }
    }

    @Test
    fun followsDiscovery() = runTest {
        observe(cluster, NamespaceScope.All).test {
            assertEquals(KindsState.Loading, awaitItem())
            session.discovery.state.value = DiscoveryState.Failed(KubeFailure.Timeout)
            assertEquals(KindsState.Failed(KubeFailure.Timeout), awaitItem())
        }
    }
}

class ResolveKindTest {
    private val sessions = FakeClusterSessions()
    private val cluster = Fixtures.cluster().id
    private val resolve = ResolveKind(sessions)

    @Test
    fun resolvesAliasesWithThePaletteRules() = runTest {
        sessions.session(cluster).discovery.ready(KindCatalog(Fixtures.catalog.types + Fixtures.potatoes))
        assertEquals(Outcome.Success(Fixtures.pods), resolve(cluster, "po"))
        assertEquals(Outcome.Success(Fixtures.deployments), resolve(cluster, "deployments.apps"))
        assertEquals(Outcome.Success(Fixtures.widgets), resolve(cluster, "wd"))
        assertEquals(Outcome.Success(Fixtures.potatoes), resolve(cluster, "po.farm.example.com"))
        assertEquals(Outcome.Failure(KubeFailure.UnknownKind("nope")), resolve(cluster, "nope"))
    }

    @Test
    fun clashesOutsideTheCoreGroupAreAmbiguous() = runTest {
        val gadgets = Fixtures.widgets.copy(gvk = Fixtures.gvk("other.example.org", "v1", "Widget"))
        sessions.session(cluster).discovery.ready(KindCatalog(Fixtures.catalog.types + gadgets))
        assertEquals(
            Outcome.Failure(KubeFailure.AmbiguousKind("wd", listOf("widgets.example.com", "widgets.other.example.org"))),
            resolve(cluster, "wd"),
        )
    }

    @Test
    fun discoveryAndGateFailuresPassThrough() = runTest {
        sessions.session(cluster).discovery.state.value = DiscoveryState.Failed(KubeFailure.Timeout)
        assertEquals(Outcome.Failure(KubeFailure.Timeout), resolve(cluster, "po"))
        sessions.failures[cluster] = KubeFailure.VaultLocked
        assertEquals(Outcome.Failure(KubeFailure.VaultLocked), resolve(cluster, "po"))
    }
}
