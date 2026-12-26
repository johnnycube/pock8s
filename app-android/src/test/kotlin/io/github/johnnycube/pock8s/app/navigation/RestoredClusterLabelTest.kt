package io.github.johnnycube.pock8s.app.navigation

import android.Manifest
import android.app.Application
import android.os.Build
import androidx.activity.ComponentActivity
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performTouchInput
import androidx.lifecycle.SavedStateHandle
import androidx.test.core.app.ApplicationProvider
import dev.zacsweers.metro.createGraphFactory
import io.github.johnnycube.pock8s.app.AppGraph
import io.github.johnnycube.pock8s.app.RouteScreen
import io.github.johnnycube.pock8s.app.ShellHost
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.EventsState
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.ListState
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.ObjectState
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.WritePolicy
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
import io.github.johnnycube.pock8s.domain.usecase.access.ObserveAccessChanges
import io.github.johnnycube.pock8s.domain.usecase.browse.ListTextChanges
import io.github.johnnycube.pock8s.domain.usecase.browse.ObserveListPrefs
import io.github.johnnycube.pock8s.domain.usecase.browse.ObserveListTextChanges
import io.github.johnnycube.pock8s.domain.usecase.browse.ResolveDrill
import io.github.johnnycube.pock8s.domain.usecase.browse.SaveListPrefs
import io.github.johnnycube.pock8s.domain.usecase.browse.SwitchNamespace
import io.github.johnnycube.pock8s.domain.usecase.cluster.ObserveClusters
import io.github.johnnycube.pock8s.domain.usecase.cluster.RequestLocalNetworkAccess
import io.github.johnnycube.pock8s.domain.usecase.descriptor.ObserveDescribedList
import io.github.johnnycube.pock8s.domain.usecase.resource.DescribeField
import io.github.johnnycube.pock8s.domain.usecase.resource.GetObjectYaml
import io.github.johnnycube.pock8s.domain.usecase.resource.ObserveEvents
import io.github.johnnycube.pock8s.domain.usecase.resource.ObserveKinds
import io.github.johnnycube.pock8s.domain.usecase.resource.ObserveObject
import io.github.johnnycube.pock8s.domain.usecase.resource.ObserveResourceList
import io.github.johnnycube.pock8s.domain.usecase.write.PlanWrite
import io.github.johnnycube.pock8s.domain.usecase.write.PrepareAction
import io.github.johnnycube.pock8s.domain.usecase.write.ReadRolloutHistory
import io.github.johnnycube.pock8s.domain.usecase.write.RequestWriteWindow
import io.github.johnnycube.pock8s.feature.detail.DetailUseCases
import io.github.johnnycube.pock8s.feature.events.EventsUseCases
import io.github.johnnycube.pock8s.feature.resources.ResourceListUseCases
import io.github.johnnycube.pock8s.feature.shell.ShellState
import io.github.johnnycube.pock8s.feature.shell.ShellViewModel
import io.github.johnnycube.pock8s.navigation.DrillStack
import io.github.johnnycube.pock8s.navigation.Route
import io.github.johnnycube.pock8s.ui.action.ConfirmedWrites
import io.github.johnnycube.pock8s.ui.action.StandardActionUseCases
import io.github.johnnycube.pock8s.ui.layout.AdaptiveLayout
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.test.assertFalse

/**
 * Regression, seen on an emulator: Android ended the app behind a detail, and after the unlock the line under its title read
 * "shop" and the cluster's internal id, because the route was there before the cluster list. On the app's own screens: until
 * the list is there no cluster is named, then its code is, and the id is never in what is drawn or read out.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.BAKLAVA], application = Application::class, qualifiers = "w411dp-h891dp")
class RestoredClusterLabelTest {
    init {
        shadowOf(ApplicationProvider.getApplicationContext<Application>()).grantPermissions(Manifest.permission.HIDE_OVERLAY_WINDOWS)
    }

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val config = Fixtures.cluster(ID, "update", "UPC", Environment.STAGING, WritePolicy.OPEN)
    private val id = ClusterId(ID)
    private val shop = NamespaceScope.Named("shop")
    private val pod = ObjectRef(GroupKind.POD, "shop", "api-1")
    private val list = Route.ResourceList(id, GroupKind.POD, shop)

    private val time = TestTime()
    private val clusters = FakeClusterRepository()
    private val sessions = FakeClusterSessions()
    private val session = sessions.session(id).also { session ->
        session.discovery.ready(Fixtures.catalog)
        session.resources.table(GroupKind.POD, shop).value = ListState.Ready(Fixtures.podTable(Fixtures.podRow("api-1")))
        session.resources.obj(pod).value = ObjectState.Ready(Fixtures.deploymentDetail().copy(ref = pod))
        session.events.stream(shop).value = EventsState.Ready(listOf(Fixtures.event("BackOff", pod)))
    }
    private val verifier = FakeReauthProofVerifier()
    private val authority = TestWriteAuthority(time, verifier, FakeSha256, clusters)
    private val log = FakeActionLogStore()
    private val store = FakeNavigationStateStore()
    private val observeClusters = ObserveClusters(clusters)
    private val localNetwork = RequestLocalNetworkAccess(FakeLocalNetworkAccess(), sessions, clusters, FakeIdentityRepository())
    private val actions = StandardActionUseCases(
        ObserveObject(sessions, time),
        ReadRolloutHistory(sessions),
        PrepareAction(sessions, time, SequentialIds()),
        PlanWrite(clusters, authority.guard, FakeClusterSettingsStore()),
        authority.previewWrite(clusters, sessions, log, time, SequentialIds()),
        authority.writeGate(clusters, sessions, log, time, SequentialIds()),
        RequestWriteWindow(clusters, { purpose -> Outcome.Success(verifier.issue(purpose)) }, authority.openWriteWindow),
        observeClusters,
        ConfirmedWrites(CoroutineScope(Job())),
    )

    /** The app's graph, with the use cases of the three screens on the fake cluster. */
    private val graph: AppGraph = object : AppGraph by createGraphFactory<AppGraph.Factory>().create(
        ApplicationProvider.getApplicationContext(),
    ) {
        override val resourceListUseCases = ResourceListUseCases(
            observeDescribedList = ObserveDescribedList(sessions, FakeDescriptorRuntime(), ObserveResourceList(sessions, time)),
            observeListPrefs = ObserveListPrefs(store),
            saveListPrefs = SaveListPrefs(store),
            observeListTextChanges = ObserveListTextChanges(ListTextChanges()),
            resolveDrill = ResolveDrill(sessions),
            switchNamespace = SwitchNamespace(store),
            requestLocalNetworkAccess = localNetwork,
            observeClusters = this@RestoredClusterLabelTest.observeClusters,
            checkAccess = CheckAccess(sessions),
            standardActions = actions,
        )
        override val detailUseCases = DetailUseCases(
            observeObject = ObserveObject(sessions, time),
            observeEvents = ObserveEvents(sessions, time),
            getObjectYaml = GetObjectYaml(sessions),
            observeKinds = ObserveKinds(sessions),
            resolveDrill = ResolveDrill(sessions),
            switchNamespace = SwitchNamespace(store),
            requestLocalNetworkAccess = localNetwork,
            observeClusters = this@RestoredClusterLabelTest.observeClusters,
            checkAccess = CheckAccess(sessions),
            observeAccessChanges = ObserveAccessChanges(sessions),
            describeField = DescribeField(sessions),
            standardActions = actions,
        )
        override val eventsUseCases =
            EventsUseCases(ObserveEvents(sessions, time), localNetwork, this@RestoredClusterLabelTest.observeClusters)
    }

    /** Only its navigator is used: the state is the test's, with no cluster in it, as the shell's is before the list is there. */
    private val shell = ShellViewModel(SavedStateHandle(), graph.shellUseCases, CoroutineScope(Job()).also { it.cancel() })

    private fun show(route: Route) = compose.setContent {
        val state = ShellState(ready = true, stack = DrillStack(Route.Home, listOf(route)))
        val routes = rememberRouteViewModels()
        Pock8sTheme {
            AdaptiveLayout {
                ShellHost(
                    state,
                    onIntent = {},
                    routes = routes,
                    palette = {},
                    routeContent = { RouteScreen(it, graph, shell, state, routes) },
                )
            }
        }
    }

    /** Everything a node says, shows or is found by, of the whole tree. */
    private fun tree(): String = compose.onAllNodes(SemanticsMatcher("any") { true }, useUnmergedTree = true).fetchSemanticsNodes()
        .joinToString("\n") { node -> node.config.joinToString { (key, value) -> "${key.name}=$value" } }

    private fun waitFor(text: String) = compose.waitUntil(TIMEOUT) {
        compose.onAllNodes(hasText(text), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    }

    private fun namesTheClusterOnceTheListIsThere(before: String, after: String) {
        waitFor(before)
        assertFalse(ID in tree(), "the internal id before the list is there")
        clusters.clusters.value = mapOf(id to config)
        waitFor(after)
        assertFalse(ID in tree(), "the internal id after the list came")
    }

    @Test
    fun `a detail`() {
        show(Route.Detail(id, pod))
        namesTheClusterOnceTheListIsThere("shop", "shop · UPC")
    }

    @Test
    fun `the events`() {
        show(Route.Events(id, shop))
        namesTheClusterOnceTheListIsThere("  shop", "  shop · UPC")
    }

    @Test
    fun `a list, in the sheet of a row`() {
        show(list)
        waitFor("api-1")
        compose.onAllNodes(hasText("api-1", substring = true)).onFirst().performTouchInput { longClick() }
        namesTheClusterOnceTheListIsThere("shop", "shop · UPC")
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-land")
    fun `the pane of a tablet's list`() {
        show(list)
        waitFor("api-1")
        compose.onAllNodes(hasText("api-1", substring = true)).onFirst().performTouchInput { click(Offset(width - 24f, centerY)) }
        waitFor("pod/api-1")
        namesTheClusterOnceTheListIsThere("shop", "shop · UPC")
    }

    private companion object {
        const val ID = "e4379f9b-bc79-4fdc-b690-8314a68583d8"
        const val TIMEOUT = 10_000L
    }
}
