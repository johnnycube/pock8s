package io.github.johnnycube.pock8s.data.demo

import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.ListState
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.ResourceTable
import io.github.johnnycube.pock8s.domain.model.ResourceType
import io.github.johnnycube.pock8s.domain.model.Selectors
import io.github.johnnycube.pock8s.domain.port.ClusterSession
import io.github.johnnycube.pock8s.domain.session.DefaultClusterSessions
import io.github.johnnycube.pock8s.domain.testing.FakeClusterRepository
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSessionFactory
import io.github.johnnycube.pock8s.domain.testing.FakeCredentialVault
import io.github.johnnycube.pock8s.domain.testing.FakeIdentityConsentStore
import io.github.johnnycube.pock8s.domain.testing.FakeLocalNetworkAccess
import io.github.johnnycube.pock8s.domain.usecase.cluster.CheckLocalNetwork
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlin.test.assertIs
import kotlin.time.Clock
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Instant

/** The wall clock of a test, moved by its scheduler, as the durations are. */
@OptIn(ExperimentalCoroutinesApi::class)
internal class SchedulerClock(private val scope: TestScope, private val start: Instant = Instant.parse("2026-12-05T10:00:00Z")) : Clock {
    override fun now(): Instant = start + scope.testScheduler.currentTime.milliseconds
}

/** The demo behind the app's real session gate, over the test's time. */
@OptIn(ExperimentalCoroutinesApi::class)
internal class DemoKit(scope: TestScope) {
    val clock = SchedulerClock(scope)
    val time = scope.testScheduler.timeSource
    val row = DemoClusterRow().addedAt(clock.now())
    val clusters = FakeClusterRepository(listOf(row))
    val vault = FakeCredentialVault()
    val network = FakeLocalNetworkAccess()
    val gateway = FakeClusterSessionFactory()
    val factory = DemoSessionFactory(gateway, clock, time)
    val sessions = DefaultClusterSessions(factory, clusters, FakeIdentityConsentStore(), vault, time, CheckLocalNetwork(network))

    suspend fun session(): ClusterSession = sessions.open(ClusterId.DEMO).value()
}

internal fun <T> Outcome<T>.value(): T = assertIs<Outcome.Success<T>>(this).value

internal val KINDS: List<ResourceType> = DemoCatalog.kinds.types

internal fun typeOf(kind: GroupKind): ResourceType = checkNotNull(DemoCatalog.kinds.find(kind))

internal val SHOP = NamespaceScope.Named("shop")
internal val API = ObjectRef(GroupKind.DEPLOYMENT, "shop", "api")
internal val HEALTHY_API_POD = ObjectRef(GroupKind.POD, "shop", "api-7f6d5c9b84-x2k4q")
internal val CRASHING_POD = ObjectRef(GroupKind.POD, "shop", "api-7f6d5c9b84-9mz7t")

/** The first thing a list says, which has to be the whole table. */
internal suspend fun ClusterSession.table(
    kind: GroupKind,
    scope: NamespaceScope = NamespaceScope.All,
    selectors: Selectors = Selectors.None,
): ResourceTable = assertIs<ListState.Ready>(resources.watchTable(typeOf(kind), scope, selectors).first()).table
