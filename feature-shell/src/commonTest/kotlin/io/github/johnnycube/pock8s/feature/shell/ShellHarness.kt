package io.github.johnnycube.pock8s.feature.shell

import androidx.lifecycle.SavedStateHandle
import io.github.johnnycube.pock8s.domain.forward.PortForwards
import io.github.johnnycube.pock8s.domain.model.ClusterConfig
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.ClusterSelection
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.ListState
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.model.WritePolicy
import io.github.johnnycube.pock8s.domain.rbac.AccessRules
import io.github.johnnycube.pock8s.domain.rbac.ResourceRule
import io.github.johnnycube.pock8s.domain.session.ClusterOpenRequests
import io.github.johnnycube.pock8s.domain.testing.FakeClusterRepository
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSessions
import io.github.johnnycube.pock8s.domain.testing.FakeNavigationStateStore
import io.github.johnnycube.pock8s.domain.testing.FakeReauthPrompt
import io.github.johnnycube.pock8s.domain.testing.FakeReauthProofVerifier
import io.github.johnnycube.pock8s.domain.testing.FakeTimeToAct
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.testing.TestWriteAuthority
import io.github.johnnycube.pock8s.domain.usecase.browse.ObserveBrowseContext
import io.github.johnnycube.pock8s.domain.usecase.browse.ObserveHistory
import io.github.johnnycube.pock8s.domain.usecase.browse.ObserveNamespaces
import io.github.johnnycube.pock8s.domain.usecase.browse.SetFavourite
import io.github.johnnycube.pock8s.domain.usecase.browse.SwitchCluster
import io.github.johnnycube.pock8s.domain.usecase.browse.SwitchKind
import io.github.johnnycube.pock8s.domain.usecase.browse.SwitchNamespace
import io.github.johnnycube.pock8s.domain.usecase.browse.SwitchToObject
import io.github.johnnycube.pock8s.domain.usecase.cluster.FindClustersByServer
import io.github.johnnycube.pock8s.domain.usecase.cluster.ObserveClusterOpens
import io.github.johnnycube.pock8s.domain.usecase.cluster.ObserveClusters
import io.github.johnnycube.pock8s.domain.usecase.cluster.OpenRequestedCluster
import io.github.johnnycube.pock8s.domain.usecase.cluster.PinCluster
import io.github.johnnycube.pock8s.domain.usecase.portforward.ObservePortForwards
import io.github.johnnycube.pock8s.domain.usecase.resource.ObserveKinds
import io.github.johnnycube.pock8s.domain.usecase.write.CloseWriteWindow
import io.github.johnnycube.pock8s.domain.usecase.write.ObserveWriteWindows
import io.github.johnnycube.pock8s.domain.usecase.write.RequestWriteWindow
import io.github.johnnycube.pock8s.ui.action.ConfirmedWrites
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.time.TestTimeSource
import kotlin.time.TimeSource

/**
 * The shell over the domain-testing fakes: three clusters (production, staging, lab), the fixture catalog with its
 * CRD, a few namespaces, and full read rights. Tests script the fakes further where they need to.
 */
class ShellHarness(
    clusters: List<ClusterConfig> = listOf(PROD, STAGING, LAB),
    active: ClusterConfig? = LAB,
    /**
     * Where the port-forward registry runs its forwards. A test that starts one passes its test dispatcher: on the default
     * one, the forward's state changed on another thread, after the test had looked (the flake of `a running
     * port-forward is counted in the chrome until it stops`).
     */
    forwardsContext: CoroutineContext = EmptyCoroutineContext,
    /** The app's owner of confirmed writes; a test that uses it hands in one on its own scope. */
    val writes: ConfirmedWrites = ConfirmedWrites(CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)),
) {
    val repository = FakeClusterRepository(clusters)
    val navigation = FakeNavigationStateStore().apply { selection.value = ClusterSelection(active = active?.id) }
    val sessions = FakeClusterSessions()
    val time = TestTimeSource()
    val verifier = FakeReauthProofVerifier()
    private val authority = TestWriteAuthority(time, verifier, clusters = repository)
    val writeWindow = authority.window
    val prompt = FakeReauthPrompt(verifier)
    val forwards = PortForwards(TimeSource.Monotonic, forwardsContext)

    /** Another app's requests; locked until a test calls `unlocked()`, as the app lock reports it. */
    val clusterOpens = ClusterOpenRequests(time, FakeTimeToAct())

    val useCases = ShellUseCases(
        observeBrowseContext = ObserveBrowseContext(repository, navigation),
        observeClusters = ObserveClusters(repository),
        observeNamespaces = ObserveNamespaces(sessions, repository, navigation),
        observeKinds = ObserveKinds(sessions),
        observeHistory = ObserveHistory(navigation),
        switchCluster = SwitchCluster(repository, navigation),
        switchNamespace = SwitchNamespace(navigation),
        switchKind = SwitchKind(navigation),
        setFavourite = SetFavourite(navigation),
        switchToObject = SwitchToObject(repository, navigation),
        pinCluster = PinCluster(repository),
        observeWriteWindows = ObserveWriteWindows(writeWindow),
        requestWriteWindow = RequestWriteWindow(repository, prompt, authority.openWriteWindow),
        closeWriteWindow = CloseWriteWindow(writeWindow),
        observePortForwards = ObservePortForwards(forwards),
        observeClusterOpens = ObserveClusterOpens(clusterOpens),
        openRequestedCluster = OpenRequestedCluster(clusterOpens, FindClustersByServer(repository)),
        writes = writes,
    )

    init {
        clusters.forEach { config ->
            val session = sessions.session(config.id)
            session.discovery.ready(Fixtures.catalog)
            NAMESPACES.forEach { session.access.rules[it] = ALL_READ }
            session.resources.table(Fixtures.namespaces.groupKind, NamespaceScope.ClusterWide).value =
                ListState.Ready(Fixtures.namespaceTable(*NAMESPACES.toTypedArray()))
        }
    }

    fun viewModel(scope: CoroutineScope, savedState: SavedStateHandle = SavedStateHandle()): ShellViewModel =
        ShellViewModel(savedState, useCases, scope)

    companion object {
        val NAMESPACES = listOf("default", "kube-system", "payments", "shop")
        val ALL_READ = AccessRules(listOf(ResourceRule(setOf("get", "list", "watch"), setOf("*"), setOf("*"))))
        val PROD = Fixtures.cluster(
            id = "prod",
            name = "prod-eu-1",
            code = "PRD",
            environment = Environment.PRODUCTION,
            writePolicy = WritePolicy.WRITE_WINDOW,
            endpoint = Fixtures.endpoint("https://prod-eu-1.example.com:6443"),
        )
        val STAGING = Fixtures.cluster(
            id = "staging",
            name = "staging",
            code = "STG",
            environment = Environment.STAGING,
            writePolicy = WritePolicy.OPEN,
            endpoint = Fixtures.endpoint("https://staging.example.com:6443"),
        )

        /** The demo cluster's row as the app adds it. */
        val DEMO = Fixtures.cluster(
            id = ClusterId.DEMO.value,
            name = "demo",
            code = "DEMO",
            environment = Environment.PRODUCTION,
            writePolicy = WritePolicy.WRITE_WINDOW,
            endpoint = Fixtures.endpoint("https://demo.pock8s.invalid:6443"),
            defaultNamespace = "shop",
        )
        val LAB = Fixtures.cluster(writePolicy = WritePolicy.OPEN, defaultNamespace = "default")
    }
}
