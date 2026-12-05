package io.github.johnnycube.pock8s.app

import io.github.johnnycube.pock8s.domain.model.ClusterNavState
import io.github.johnnycube.pock8s.domain.model.ClusterSelection
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.HistoryType
import io.github.johnnycube.pock8s.domain.model.ListState
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.model.WritePolicy
import io.github.johnnycube.pock8s.domain.rbac.AccessRules
import io.github.johnnycube.pock8s.domain.rbac.ResourceRule
import io.github.johnnycube.pock8s.domain.status.HealthState
import io.github.johnnycube.pock8s.domain.testing.FakeClusterRepository
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSessions
import io.github.johnnycube.pock8s.domain.testing.FakeCredentialVault
import io.github.johnnycube.pock8s.domain.testing.FakeNavigationStateStore
import io.github.johnnycube.pock8s.domain.testing.Fixtures

/**
 * Debug builds run on the hand-written fakes of `domain-testing`, seeded so every part of the shell has something to
 * show: three clusters of different environments, the fixture catalog with its CRD, namespaces and a few pods. Only
 * the debug classpath has `domain-testing`; build-logic fails any release configuration that reaches it.
 */
internal object Environments {
    fun create(): AppEnvironment = FakeEnvironment()
}

internal class FakeEnvironment : AppEnvironment {
    private val prod = Fixtures.cluster(
        id = "prod",
        name = "prod-eu-1",
        code = "PRD",
        environment = Environment.PRODUCTION,
        writePolicy = WritePolicy.WRITE_WINDOW,
        endpoint = Fixtures.endpoint("https://prod-eu-1.example.com:6443"),
        defaultNamespace = "payments",
    )
    private val staging = Fixtures.cluster(
        id = "staging",
        name = "staging",
        code = "STG",
        environment = Environment.STAGING,
        writePolicy = WritePolicy.OPEN,
        endpoint = Fixtures.endpoint("https://staging.example.com:6443"),
    )
    private val lab = Fixtures.cluster(writePolicy = WritePolicy.OPEN, defaultNamespace = "default")

    override val clusters = FakeClusterRepository(listOf(prod, staging, lab))
    override val navigation = FakeNavigationStateStore()
    override val sessions = FakeClusterSessions()
    override val vault = FakeCredentialVault(unlocked = true)

    init {
        val namespaces = listOf("cert-manager", "default", "ingress-nginx", "kube-system", "monitoring", "payments", "shop")
        val readAll = AccessRules(listOf(ResourceRule(setOf("get", "list", "watch"), setOf("*"), setOf("*"))))
        listOf(prod, staging, lab).forEach { config ->
            val session = sessions.session(config.id)
            session.discovery.ready(Fixtures.catalog)
            namespaces.forEach { session.access.rules[it] = readAll }
            session.resources.table(GroupKind.NAMESPACE, NamespaceScope.ClusterWide).value =
                ListState.Ready(Fixtures.namespaceTable(*namespaces.toTypedArray()))
            namespaces.forEach { namespace ->
                session.resources.table(GroupKind.POD, NamespaceScope.Named(namespace)).value = ListState.Ready(
                    Fixtures.podTable(
                        Fixtures.podRow("api-7d9f8-x2k4q", namespace = namespace),
                        Fixtures.podRow("api-7d9f8-9mzt1", namespace = namespace, state = HealthState.FAILED, reason = "CrashLoopBackOff"),
                        Fixtures.podRow("worker-55c6-ql8vp", namespace = namespace, state = HealthState.PROGRESSING, reason = "Pending"),
                    ),
                )
            }
        }
        navigation.selection.value = ClusterSelection(active = prod.id, previous = lab.id)
        navigation.state(prod.id).value = ClusterNavState(namespace = NamespaceScope.Named("payments"), kind = GroupKind.DEPLOYMENT)
        navigation.favouriteList(prod.id, HistoryType.NAMESPACE).value = listOf("payments", "monitoring")
        navigation.favouriteList(prod.id, HistoryType.KIND).value = listOf("Widget.example.com")
        navigation.recentList(prod.id, HistoryType.COMMAND).value = listOf("po -A", "deploy kube-system")
    }
}
