package io.github.johnnycube.pock8s.feature.resources

import io.github.johnnycube.pock8s.domain.guard.WriteWindow
import io.github.johnnycube.pock8s.domain.model.CellValue
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.LabelSelector
import io.github.johnnycube.pock8s.domain.model.ListFilter
import io.github.johnnycube.pock8s.domain.model.ListPrefs
import io.github.johnnycube.pock8s.domain.model.ListState
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.ResourceRow
import io.github.johnnycube.pock8s.domain.model.ResourceTable
import io.github.johnnycube.pock8s.domain.model.ResourceType
import io.github.johnnycube.pock8s.domain.model.RowKey
import io.github.johnnycube.pock8s.domain.model.Selectors
import io.github.johnnycube.pock8s.domain.model.TableColumn
import io.github.johnnycube.pock8s.domain.port.NavigationStateStore
import io.github.johnnycube.pock8s.domain.status.HealthState
import io.github.johnnycube.pock8s.domain.status.HealthVerdict
import io.github.johnnycube.pock8s.domain.testing.FakeActionLogStore
import io.github.johnnycube.pock8s.domain.testing.FakeClusterRepository
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSessions
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSettingsStore
import io.github.johnnycube.pock8s.domain.testing.FakeDescriptorRuntime
import io.github.johnnycube.pock8s.domain.testing.FakeIdentityRepository
import io.github.johnnycube.pock8s.domain.testing.FakeLocalNetworkAccess
import io.github.johnnycube.pock8s.domain.testing.FakeNavigationStateStore
import io.github.johnnycube.pock8s.domain.testing.FakeReauthProofVerifier
import io.github.johnnycube.pock8s.domain.testing.FakeSha256
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.testing.SequentialIds
import io.github.johnnycube.pock8s.domain.testing.TestTime
import io.github.johnnycube.pock8s.domain.testing.TestWriteAuthority
import io.github.johnnycube.pock8s.domain.usecase.access.CheckAccess
import io.github.johnnycube.pock8s.domain.usecase.browse.ListTextChanges
import io.github.johnnycube.pock8s.domain.usecase.browse.ObserveListPrefs
import io.github.johnnycube.pock8s.domain.usecase.browse.ObserveListTextChanges
import io.github.johnnycube.pock8s.domain.usecase.browse.ResolveDrill
import io.github.johnnycube.pock8s.domain.usecase.browse.SaveListPrefs
import io.github.johnnycube.pock8s.domain.usecase.browse.SaveListText
import io.github.johnnycube.pock8s.domain.usecase.browse.SwitchNamespace
import io.github.johnnycube.pock8s.domain.usecase.cluster.ObserveClusters
import io.github.johnnycube.pock8s.domain.usecase.cluster.RequestLocalNetworkAccess
import io.github.johnnycube.pock8s.domain.usecase.descriptor.ObserveDescribedList
import io.github.johnnycube.pock8s.domain.usecase.resource.ObserveObject
import io.github.johnnycube.pock8s.domain.usecase.resource.ObserveResourceList
import io.github.johnnycube.pock8s.domain.usecase.write.PlanWrite
import io.github.johnnycube.pock8s.domain.usecase.write.PrepareAction
import io.github.johnnycube.pock8s.domain.usecase.write.ReadRolloutHistory
import io.github.johnnycube.pock8s.domain.usecase.write.RequestWriteWindow
import io.github.johnnycube.pock8s.navigation.DrillStack
import io.github.johnnycube.pock8s.navigation.Navigator
import io.github.johnnycube.pock8s.navigation.Route
import io.github.johnnycube.pock8s.ui.action.ConfirmedWrites
import io.github.johnnycube.pock8s.ui.action.StandardActionUseCases
import io.github.johnnycube.pock8s.ui.metrics.UsageFeed
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOf
import kotlin.time.Instant

/** Records every move instead of keeping a real back stack. */
class RecordingNavigator(root: Route = Route.Home) : Navigator {
    private val mutableStack = MutableStateFlow(DrillStack(root))
    override val stack: StateFlow<DrillStack> = mutableStack
    val drilled: MutableList<Route> = mutableListOf()
    val navigated: MutableList<Route> = mutableListOf()

    override fun navigate(route: Route) {
        navigated += route
        mutableStack.value = DrillStack(route)
    }

    override fun drill(route: Route) {
        drilled += route
        mutableStack.value = mutableStack.value.push(route)
    }

    override fun back(): Boolean {
        val canGoBack = mutableStack.value.canGoBack
        mutableStack.value = mutableStack.value.back()
        return canGoBack
    }

    override fun setLabelFilter(list: Route.ResourceList, selector: LabelSelector?) {
        mutableStack.value = mutableStack.value.withLabelFilter(list, selector)
    }

    override fun reset(root: Route) {
        mutableStack.value = DrillStack(root)
    }
}

/** One cluster with discovery ready, a prefs store and the list use cases wired to fakes. */
class ListHarness(val time: TestTime = TestTime()) {
    val cluster: ClusterId = ClusterId("lab")
    val sessions: FakeClusterSessions = FakeClusterSessions()
    val session = sessions.session(cluster).also { it.discovery.ready(Fixtures.catalog.copy(types = Fixtures.catalog.types + configMaps)) }
    val store: FakeNavigationStateStore = FakeNavigationStateStore()

    /** While true, a save of the list's prefs waits for [releaseSave], as a slow store does. */
    var holdSaves: Boolean = false
    private class HeldSave(val cluster: ClusterId, val kind: GroupKind, val prefs: ListPrefs, val done: CompletableDeferred<Unit>)

    private val heldSaves = ArrayDeque<HeldSave>()

    /** Saves the list started that wait for [releaseSave]. */
    val heldSaveCount: Int get() = heldSaves.size

    /** Ends the held save at [index], the oldest by default: the store writes it and the save returns. */
    fun releaseSave(index: Int = 0) {
        val save = heldSaves.removeAt(index)
        store.prefsOf(save.cluster, save.kind).value = save.prefs
        save.done.complete(Unit)
    }

    private val textChanges = ListTextChanges()

    /** The palette's `/text` on the list of [kind]: stored at once, not held, and told to the list on screen. */
    suspend fun paletteText(text: ListFilter.Text?, kind: GroupKind = GroupKind.POD) = SaveListText(store, textChanges)(cluster, kind, text)

    private val saves = object : NavigationStateStore by store {
        override suspend fun saveListPrefs(cluster: ClusterId, kind: GroupKind, prefs: ListPrefs) {
            if (!holdSaves) return store.saveListPrefs(cluster, kind, prefs)
            val done = CompletableDeferred<Unit>()
            heldSaves.addLast(HeldSave(cluster, kind, prefs, done))
            done.await()
        }
    }
    val navigator: RecordingNavigator = RecordingNavigator()

    /** The app's descriptors: none loaded until a test publishes a catalog. */
    val descriptors: FakeDescriptorRuntime = FakeDescriptorRuntime()
    val localNetwork: FakeLocalNetworkAccess = FakeLocalNetworkAccess()
    val clusters: FakeClusterRepository = FakeClusterRepository(listOf(Fixtures.cluster(id = "lab")))
    private val checkAccess = CheckAccess(sessions)

    /** The standard actions as the app wires them, on the harness's fake sessions: plan, dry run and gate. */
    val log: FakeActionLogStore = FakeActionLogStore()
    private val verifier = FakeReauthProofVerifier()
    private val authority = TestWriteAuthority(time, verifier, FakeSha256, clusters)
    val writeWindow: WriteWindow = authority.window

    /** The app's owner of confirmed writes, on the main dispatcher as in the app. */
    val writes: ConfirmedWrites by lazy { ConfirmedWrites(CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)) }
    val standardActions: StandardActionUseCases by lazy {
        val guard = authority.guard
        StandardActionUseCases(
            ObserveObject(sessions, time),
            ReadRolloutHistory(sessions),
            PrepareAction(sessions, time, SequentialIds()),
            PlanWrite(clusters, guard, FakeClusterSettingsStore()),
            authority.previewWrite(clusters, sessions, log, time, SequentialIds()),
            authority.writeGate(clusters, sessions, log, time, SequentialIds()),
            RequestWriteWindow(clusters, { purpose -> Outcome.Success(verifier.issue(purpose)) }, authority.openWriteWindow),
            ObserveClusters(clusters),
            writes,
        )
    }

    /** What the list asks by default, for a test that wraps it. */
    val access: ActionAccess = ActionAccess { ns, q -> checkAccess(cluster, ns, q) }

    fun table(kind: GroupKind, scope: NamespaceScope = shop, selectors: Selectors = Selectors.None): MutableStateFlow<ListState> =
        session.resources.table(kind, scope, selectors)

    /** metrics-server's usage, off unless a test sets it: rows then show none. */
    var usage: UsageFeed? = null

    fun viewModel(
        kind: GroupKind = GroupKind.POD,
        scope: NamespaceScope = shop,
        computation: CoroutineDispatcher,
        args: ResourceListArgs = ResourceListArgs(cluster, kind, scope),
        ages: Flow<Instant> = flowOf(time.now()),
        viewModelScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
        access: ActionAccess? = null,
    ): ResourceListViewModel = ResourceListUseCases(
        observeDescribedList = ObserveDescribedList(sessions, descriptors, ObserveResourceList(sessions, time)),
        observeListPrefs = ObserveListPrefs(store),
        saveListPrefs = SaveListPrefs(saves),
        observeListTextChanges = ObserveListTextChanges(textChanges),
        resolveDrill = ResolveDrill(sessions),
        switchNamespace = SwitchNamespace(store),
        requestLocalNetworkAccess = RequestLocalNetworkAccess(localNetwork, sessions, clusters, FakeIdentityRepository()),
        observeClusters = ObserveClusters(clusters),
        checkAccess = checkAccess,
        standardActions = standardActions,
        observeUsage = usage,
    ).let { useCases ->
        // Without an answer of its own the list asks the session's permission cache, as the app does.
        if (access == null) {
            useCases.viewModel(args, navigator, clock = time, ages = ages, computation = computation, scope = viewModelScope)
        } else {
            useCases.viewModel(args, navigator, access, time, ages, computation, viewModelScope)
        }
    }

    companion object {
        val shop: NamespaceScope.Named = NamespaceScope.Named("shop")

        /** A leaf kind: no drill rule, no info zone. */
        val configMaps: ResourceType = ResourceType(
            Fixtures.gvk("", "v1", "ConfigMap"),
            "configmaps",
            namespaced = true,
            verbs = setOf("delete", "get", "list", "patch", "update", "watch"),
            singular = "configmap",
            shortNames = listOf("cm"),
        )

        val deploymentColumns: List<TableColumn> = listOf(
            TableColumn("Name", "string"),
            TableColumn("Ready", "string"),
            TableColumn("Up-to-date", "integer"),
            TableColumn("Available", "integer"),
            TableColumn("Age", "string"),
            TableColumn("Containers", "string", priority = 1),
            TableColumn("Images", "string", priority = 1),
        )

        fun deploymentRow(name: String, ready: Int = 3, desired: Int = 3, state: HealthState = HealthState.HEALTHY): ResourceRow {
            val ref = ObjectRef(GroupKind.DEPLOYMENT, "shop", name)
            return ResourceRow(
                key = RowKey.of("uid-deploy-$name", ref),
                ref = ref,
                uid = "uid-deploy-$name",
                cells = listOf(
                    CellValue.Text(name),
                    CellValue.Text("$ready/$desired"),
                    CellValue.Integer(ready.toLong()),
                    CellValue.Integer(ready.toLong()),
                    CellValue.Text("14d"),
                    CellValue.Text(name),
                    CellValue.Text("registry.example.com/$name:1.4.2"),
                ),
                health = HealthVerdict(state, if (state == HealthState.HEALTHY) "Available" else "MinimumReplicasUnavailable"),
                labels = mapOf("app" to name),
            )
        }

        fun deploymentTable(vararg rows: ResourceRow): ResourceTable = ResourceTable(Fixtures.deployments, deploymentColumns, rows.toList())

        fun configMapTable(vararg names: String): ResourceTable = ResourceTable(
            configMaps,
            listOf(TableColumn("Name", "string"), TableColumn("Data", "integer"), TableColumn("Age", "string")),
            names.map { name ->
                val ref = ObjectRef(GroupKind.CONFIG_MAP, "shop", name)
                ResourceRow(
                    RowKey.of("uid-cm-$name", ref),
                    ref,
                    "uid-cm-$name",
                    listOf(CellValue.Text(name), CellValue.Integer(2), CellValue.Text("3d")),
                    HealthVerdict(HealthState.HEALTHY),
                )
            },
        )

        /** A list of [count] pods with a mix of states, as a busy namespace has. */
        fun manyPods(count: Int): ResourceTable = Fixtures.podTable(
            *Array(count) { index ->
                val state = when {
                    index % 97 == 0 -> HealthState.FAILED
                    index % 31 == 0 -> HealthState.WARNING
                    index % 13 == 0 -> HealthState.PROGRESSING
                    else -> HealthState.HEALTHY
                }
                val reason = when (state) {
                    HealthState.FAILED -> "CrashLoopBackOff"
                    HealthState.WARNING -> "Restarting"
                    HealthState.PROGRESSING -> "ContainerCreating"
                    else -> "Running"
                }
                Fixtures.podRow("api-${index.toString().padStart(5, '0')}", state = state, reason = reason, restarts = (index % 7).toLong())
            },
        )
    }
}
