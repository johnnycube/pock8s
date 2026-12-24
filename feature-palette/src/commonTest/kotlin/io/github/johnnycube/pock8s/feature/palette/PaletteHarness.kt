package io.github.johnnycube.pock8s.feature.palette

import androidx.lifecycle.SavedStateHandle
import io.github.johnnycube.pock8s.domain.model.CaFingerprint
import io.github.johnnycube.pock8s.domain.model.ClusterConfig
import io.github.johnnycube.pock8s.domain.model.ClusterSelection
import io.github.johnnycube.pock8s.domain.model.Endpoint
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.KindCatalog
import io.github.johnnycube.pock8s.domain.model.LabelSelector
import io.github.johnnycube.pock8s.domain.model.ListState
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.model.WritePolicy
import io.github.johnnycube.pock8s.domain.rbac.AccessRules
import io.github.johnnycube.pock8s.domain.rbac.ResourceRule
import io.github.johnnycube.pock8s.domain.testing.AccessRole
import io.github.johnnycube.pock8s.domain.testing.FakeClusterRepository
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSessions
import io.github.johnnycube.pock8s.domain.testing.FakeDescriptorRuntime
import io.github.johnnycube.pock8s.domain.testing.FakeNavigationStateStore
import io.github.johnnycube.pock8s.domain.testing.FakeSha256
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.testing.TestTime
import io.github.johnnycube.pock8s.domain.testing.TestWriteAuthority
import io.github.johnnycube.pock8s.domain.testing.actAs
import io.github.johnnycube.pock8s.domain.usecase.access.CheckAccess
import io.github.johnnycube.pock8s.domain.usecase.browse.CheckPaletteVerb
import io.github.johnnycube.pock8s.domain.usecase.browse.ListTextChanges
import io.github.johnnycube.pock8s.domain.usecase.browse.ObserveBrowseContext
import io.github.johnnycube.pock8s.domain.usecase.browse.ObserveHistory
import io.github.johnnycube.pock8s.domain.usecase.browse.ObserveNamespaces
import io.github.johnnycube.pock8s.domain.usecase.browse.ObservePaletteSuggestions
import io.github.johnnycube.pock8s.domain.usecase.browse.RecordPaletteCommand
import io.github.johnnycube.pock8s.domain.usecase.browse.ResolvePaletteCommand
import io.github.johnnycube.pock8s.domain.usecase.browse.SaveListText
import io.github.johnnycube.pock8s.domain.usecase.browse.SetFavourite
import io.github.johnnycube.pock8s.domain.usecase.browse.SwitchCluster
import io.github.johnnycube.pock8s.domain.usecase.browse.SwitchKind
import io.github.johnnycube.pock8s.domain.usecase.browse.SwitchNamespace
import io.github.johnnycube.pock8s.domain.usecase.cluster.ObserveClusters
import io.github.johnnycube.pock8s.domain.usecase.descriptor.ObserveDescribedList
import io.github.johnnycube.pock8s.domain.usecase.descriptor.ObserveKindAliases
import io.github.johnnycube.pock8s.domain.usecase.resource.ObserveKinds
import io.github.johnnycube.pock8s.domain.usecase.resource.ObserveResourceList
import io.github.johnnycube.pock8s.domain.usecase.search.SearchAcrossClusters
import io.github.johnnycube.pock8s.navigation.DrillStack
import io.github.johnnycube.pock8s.navigation.Navigator
import io.github.johnnycube.pock8s.navigation.Route
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The palette over the domain-testing fakes: two clusters, the fixture catalog with its CRD, pods in `default`, and
 * namespace listings on both clusters.
 */
class PaletteHarness(catalog: KindCatalog = Fixtures.catalog) {
    val lab = Fixtures.cluster(
        writePolicy = WritePolicy.OPEN,
        defaultNamespace = "default",
        endpoint = pinned("https://lab.example.com:6443"),
    )
    val prod = Fixtures.cluster(
        id = "prod",
        name = "prod-eu-1",
        code = "PRD",
        environment = Environment.PRODUCTION,
        endpoint = pinned("https://prod-eu-1.example.com:6443"),
    )
    val repository = FakeClusterRepository(listOf(lab, prod))
    val navigation = FakeNavigationStateStore().apply { selection.value = ClusterSelection(active = lab.id) }
    val sessions = FakeClusterSessions()
    val navigator = TestNavigator()

    /** The app's descriptors: none loaded until a test publishes a catalog. */
    val descriptors = FakeDescriptorRuntime()

    val useCases = PaletteUseCases(
        resolve = ResolvePaletteCommand(TestWriteAuthority(sha256 = FakeSha256).guard),
        checkVerb = CheckPaletteVerb(CheckAccess(sessions)),
        suggest = ObservePaletteSuggestions(sessions, repository, navigation),
        observeBrowseContext = ObserveBrowseContext(repository, navigation),
        observeClusters = ObserveClusters(repository),
        observeKinds = ObserveKinds(sessions),
        observeDescribedList = ObserveDescribedList(sessions, descriptors, ObserveResourceList(sessions, TestTime())),
        observeHistory = ObserveHistory(navigation),
        recordCommand = RecordPaletteCommand(navigation),
        setFavourite = SetFavourite(navigation),
        switchCluster = SwitchCluster(repository, navigation),
        switchNamespace = SwitchNamespace(navigation),
        switchKind = SwitchKind(navigation),
        saveListText = SaveListText(navigation, ListTextChanges()),
        observeKindAliases = ObserveKindAliases(sessions, descriptors),
        searchClusters = SearchAcrossClusters(sessions, repository, navigation, TestTime()),
    )

    init {
        listOf(lab, prod).forEach { config ->
            val session = sessions.session(config.id)
            session.discovery.ready(catalog)
            listOf("default", "kube-system", "shop").forEach { session.access.rules[it] = ALL_READ }
        }
        namespaces(lab).value = ListState.Ready(Fixtures.namespaceTable("default", "kube-public", "kube-system", "shop"))
        namespaces(prod).value = ListState.Ready(Fixtures.namespaceTable("kube-system", "prod-apps"))
        sessions.session(lab.id).resources.table(Fixtures.pods.groupKind, NamespaceScope.Named("default")).value = ListState.Ready(
            Fixtures.podTable(
                Fixtures.podRow("api-7d9f8-x2k4q", namespace = "default"),
                Fixtures.podRow("api-7d9f8-9mzt1", namespace = "default"),
                Fixtures.podRow("worker-55c6-ql8vp", namespace = "default"),
            ),
        )
    }

    /** The namespace listing of [cluster]; `Ready` with a few names unless a test changes it. */
    fun namespaces(cluster: ClusterConfig): MutableStateFlow<ListState> =
        sessions.session(cluster.id).resources.table(ObserveNamespaces.NAMESPACES.groupKind, NamespaceScope.ClusterWide)

    /** Makes the active cluster answer as one of the three test roles (backlog M4-3) in the namespace in view. */
    fun actAs(role: AccessRole) = sessions.session(lab.id).actAs(role, "default")

    fun viewModel(scope: CoroutineScope, savedState: SavedStateHandle = SavedStateHandle()): PaletteViewModel =
        PaletteViewModel(savedState, useCases, navigator, computation = Dispatchers.Unconfined, scope = scope)

    companion object {
        /** A server the user has opened once: its CA is pinned, so the search across clusters reads it. */
        fun pinned(server: String): Endpoint = Fixtures.endpoint(server).withPin(CaFingerprint("aa".repeat(32)))

        val ALL_READ = AccessRules(listOf(ResourceRule(setOf("get", "list", "watch"), setOf("*"), setOf("*"))))
    }
}

/** A navigator that keeps its stack, as the shell's does, without the shell. */
class TestNavigator : Navigator {
    private val mutableStack = MutableStateFlow(DrillStack(Route.Home))
    override val stack: StateFlow<DrillStack> = mutableStack.asStateFlow()

    override fun navigate(route: Route) {
        if (mutableStack.value.root == route && !mutableStack.value.canPop) return
        mutableStack.value = DrillStack(route)
    }

    override fun drill(route: Route) {
        mutableStack.value = mutableStack.value.push(route)
    }

    override fun back(): Boolean = mutableStack.value.canPop.also { if (it) mutableStack.value = mutableStack.value.pop() }

    override fun setLabelFilter(list: Route.ResourceList, selector: LabelSelector?) {
        mutableStack.value = mutableStack.value.withLabelFilter(list, selector)
    }

    override fun reset(root: Route) {
        mutableStack.value = DrillStack(root)
    }
}
