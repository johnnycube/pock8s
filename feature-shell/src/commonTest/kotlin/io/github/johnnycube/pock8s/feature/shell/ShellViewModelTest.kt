package io.github.johnnycube.pock8s.feature.shell

import androidx.lifecycle.SavedStateHandle
import io.github.johnnycube.pock8s.domain.guard.Confirmation
import io.github.johnnycube.pock8s.domain.guard.ReauthPurpose
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.ClusterNavState
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.HistoryType
import io.github.johnnycube.pock8s.domain.model.LabelSelector
import io.github.johnnycube.pock8s.domain.model.LogTarget
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.PortForwardTarget
import io.github.johnnycube.pock8s.domain.testing.AccessRole
import io.github.johnnycube.pock8s.domain.testing.AccessRoles
import io.github.johnnycube.pock8s.domain.testing.FakeActionLogStore
import io.github.johnnycube.pock8s.domain.testing.FakeSha256
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.testing.SequentialIds
import io.github.johnnycube.pock8s.domain.testing.TestTime
import io.github.johnnycube.pock8s.domain.testing.TestWriteAuthority
import io.github.johnnycube.pock8s.domain.testing.actAs
import io.github.johnnycube.pock8s.domain.usecase.cluster.AddDemoCluster
import io.github.johnnycube.pock8s.domain.usecase.cluster.OpenDemoCluster
import io.github.johnnycube.pock8s.domain.usecase.portforward.PortForwardStart
import io.github.johnnycube.pock8s.domain.usecase.portforward.StartPortForward
import io.github.johnnycube.pock8s.domain.usecase.portforward.StopPortForward
import io.github.johnnycube.pock8s.feature.shell.picker.PickerValue
import io.github.johnnycube.pock8s.feature.shell.picker.SectionKind
import io.github.johnnycube.pock8s.feature.shell.picker.WriteWindowRow
import io.github.johnnycube.pock8s.navigation.DrillStack
import io.github.johnnycube.pock8s.navigation.Route
import io.github.johnnycube.pock8s.ui.context.ContextSlot
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.last
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.descriptors.elementNames
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

@OptIn(ExperimentalCoroutinesApi::class)
class ShellViewModelTest {
    /** One dispatcher for the test and the harness's forwards, so a forward's start and stop are done when the test looks. */
    private val dispatcher = UnconfinedTestDispatcher()
    private val harness = ShellHarness(forwardsContext = dispatcher)
    private val lab = ShellHarness.LAB.id

    private fun shellTest(savedState: SavedStateHandle = SavedStateHandle(), block: suspend TestScope.(ShellViewModel) -> Unit) =
        runTest(dispatcher) {
            val viewModel = harness.viewModel(backgroundScope, savedState)
            backgroundScope.launch { viewModel.state.collect {} }
            block(viewModel)
        }

    private fun list(kind: GroupKind, scope: NamespaceScope, cluster: ClusterId = lab) = Route.ResourceList(cluster, kind, scope)

    @Test
    fun `the bar shows the active cluster and its namespace and the kind with its discovery short name`() = shellTest { viewModel ->
        val bar = viewModel.state.value.bar
        assertTrue(viewModel.state.value.ready)
        assertEquals("LAB", bar.cluster?.code)
        assertEquals(Environment.LAB, bar.cluster?.environment)
        assertEquals(NamespaceScope.Named("default"), bar.namespace)
        assertEquals("po", bar.kind?.shortName)
        assertEquals(listOf("PRD", "LAB", "STG"), viewModel.state.value.rail.clusters.map { it.code }.sortedBy { it != "PRD" })
    }

    /** A forward runs on in the background; the activity button counts it, so it is never out of sight. */
    @Test
    fun `a running port-forward is counted in the chrome until it stops`() = shellTest { viewModel ->
        assertEquals(0, viewModel.state.value.bar.activityCount)
        val authority = TestWriteAuthority(harness.time, sha256 = FakeSha256, clusters = harness.repository)
        val gate = authority.writeGate(harness.repository, harness.sessions, FakeActionLogStore(), TestTime(), SequentialIds())
        val target = PortForwardTarget(ObjectRef(GroupKind.POD, "default", "api-1"), 8080)
        val active =
            assertIs<PortForwardStart.Active>(StartPortForward(gate, harness.forwards)(lab, target, Confirmation.Implicit()).last())
        assertEquals(1, viewModel.state.value.bar.activityCount)
        StopPortForward(harness.forwards)(active.id)
        assertEquals(0, viewModel.state.value.bar.activityCount)
    }

    @Test
    fun `a cluster behind a write window is read-only in the chrome`() = shellTest { viewModel ->
        val prod = viewModel.state.value.rail.clusters.single { it.code == "PRD" }
        assertTrue(prod.readOnly)
        assertFalse(viewModel.state.value.rail.clusters.single { it.code == "LAB" }.readOnly)
    }

    @Test
    fun `an open write window shows its countdown instead of the lock and closing it makes the cluster read-only again`() =
        shellTest { viewModel ->
            val prod = ShellHarness.PROD.id
            viewModel.onIntent(ShellIntent.SelectCluster(prod))
            viewModel.onIntent(ShellIntent.OpenPicker(ContextSlot.CLUSTER))
            val row = assertNotNull(viewModel.state.value.picker?.writeWindow)
            assertEquals(WriteWindowRow(prod, "PRD", left = null), row)

            viewModel.onIntent(ShellIntent.OpenWriteWindow(prod))
            assertEquals(listOf<ReauthPurpose>(ReauthPurpose.OpenWriteWindow(prod)), harness.prompt.asked)
            val chip = assertNotNull(viewModel.state.value.bar.cluster)
            assertEquals(10.minutes, chip.writeWindowLeft)
            assertFalse(chip.readOnly)
            assertNull(viewModel.state.value.picker, "the picker closes once the window is open")

            harness.time += 4.minutes
            advanceTimeBy(1_100)
            assertEquals(6.minutes, viewModel.state.value.bar.cluster?.writeWindowLeft)

            viewModel.onIntent(ShellIntent.OpenPicker(ContextSlot.CLUSTER))
            assertEquals(6.minutes, viewModel.state.value.picker?.writeWindow?.left)
            viewModel.onIntent(ShellIntent.CloseWriteWindow(prod))
            assertTrue(assertNotNull(viewModel.state.value.bar.cluster).readOnly)
            assertNull(viewModel.state.value.bar.cluster?.writeWindowLeft)
            assertFalse(harness.writeWindow.isOpen(prod))
        }

    @Test
    fun `a window that cannot open leaves the cluster read-only and says so but a dismissed prompt is silent`() = shellTest { viewModel ->
        val prod = ShellHarness.PROD.id
        harness.prompt.cancel = true
        viewModel.onIntent(ShellIntent.OpenWriteWindow(prod))
        assertNull(viewModel.state.value.notice)

        harness.prompt.cancel = false
        viewModel.onIntent(ShellIntent.OpenWriteWindow(ClusterId("removed")))
        assertEquals(ShellNotice.WRITE_WINDOW_NOT_OPENED, viewModel.state.value.notice)
        assertFalse(harness.writeWindow.isOpen(prod))
    }

    @Test
    fun `a cluster without a write window policy has no window row`() = shellTest { viewModel ->
        viewModel.onIntent(ShellIntent.OpenPicker(ContextSlot.CLUSTER))
        assertNull(assertNotNull(viewModel.state.value.picker).writeWindow)
    }

    @Test
    fun `picking a namespace closes the picker and shows the list of the new context`() = shellTest { viewModel ->
        viewModel.onIntent(ShellIntent.OpenPicker(ContextSlot.NAMESPACE))
        val picker = assertNotNull(viewModel.state.value.picker)
        assertEquals(ShellHarness.NAMESPACES, picker.sections.single { it.kind == SectionKind.ALL }.rows.map { it.label })

        viewModel.onIntent(ShellIntent.SelectNamespace(NamespaceScope.Named("payments")))

        assertNull(viewModel.state.value.picker)
        assertEquals(NamespaceScope.Named("payments"), viewModel.state.value.bar.namespace)
        assertEquals(DrillStack(list(GroupKind.POD, NamespaceScope.Named("payments"))), viewModel.state.value.stack)
    }

    /** For each of the three roles the kind picker keeps what RBAC denies behind its counter row. */
    @Test
    fun `the kind picker of each role keeps the kinds it may not list behind the counter`() = shellTest { viewModel ->
        val session = harness.sessions.session(lab)
        viewModel.onIntent(ShellIntent.OpenPicker(ContextSlot.KIND))
        suspend fun restricted(role: AccessRole): List<String> {
            session.actAs(role, "default")
            session.accessCache.invalidateAll()
            return assertNotNull(viewModel.state.value.picker).restricted.map { it.label }
        }

        assertEquals(emptyList(), restricted(AccessRoles.clusterAdmin))
        assertEquals(listOf("nodes", "secrets", "widgets"), restricted(AccessRoles.namespaceViewer))
        assertEquals(
            listOf("events", "namespaces", "nodes", "secrets", "services", "cronjobs", "jobs", "widgets"),
            restricted(AccessRoles.narrow),
        )
        val picker = assertNotNull(viewModel.state.value.picker)
        assertTrue(picker.restricted.all { it.restricted })
        assertEquals(listOf("pods", "deployments"), picker.sections.single { it.kind == SectionKind.ALL }.rows.map { it.label })
    }

    @Test
    fun `my access opens above what is shown for the active cluster and namespace`() = shellTest { viewModel ->
        viewModel.onIntent(ShellIntent.SelectNamespace(NamespaceScope.Named("payments")))
        viewModel.onIntent(ShellIntent.OpenPicker(ContextSlot.NAMESPACE))
        assertEquals("payments", viewModel.state.value.picker?.accessNamespace)

        viewModel.onIntent(ShellIntent.OpenAccess)

        assertNull(viewModel.state.value.picker)
        val payments = list(GroupKind.POD, NamespaceScope.Named("payments"))
        assertEquals(DrillStack(payments).push(Route.Access(lab, "payments")), viewModel.state.value.stack)
        assertEquals(listOf("access"), viewModel.state.value.bar.crumbs.map { it.label })

        viewModel.onIntent(ShellIntent.OpenAccess)
        assertEquals(2, viewModel.state.value.stack.routes.size, "a second My Access does not stack on the first")

        viewModel.onIntent(ShellIntent.Back)
        assertEquals(DrillStack(payments), viewModel.state.value.stack)
    }

    /** One of each route; its serializer says whether one is missing here. */
    @OptIn(ExperimentalSerializationApi::class)
    @Test
    fun `no crumb is a route's class`() = shellTest { viewModel ->
        val pod = ObjectRef(GroupKind.POD, "default", "api-1")
        val routes = listOf(
            Route.Home, Route.Clusters, Route.ImportCluster, Route.Settings, Route.Licences, Route.LicenceText("slf4j"),
            Route.Descriptors, Route.Lock, Route.Activity, list(GroupKind.POD, NamespaceScope.All), Route.Detail(lab, pod),
            Route.Logs(lab, LogTarget.Pod(pod)), Route.Terminal(lab, pod, "api"), Route.PortForward(lab, pod), Route.Edit(lab, pod),
            Route.Apply(lab, "default"), Route.HelmReleases(lab, NamespaceScope.All), Route.HelmRelease(lab, "default", "shop"),
            Route.ClusterSettings(lab), Route.ServerTrust(lab), Route.ClusterLogin(lab), Route.ConfirmIdentity(lab),
            Route.ClusterCredential(lab), Route.Access(lab, "default"),
        )
        val names = routes.map { Json.encodeToJsonElement(Route.serializer(), it).jsonObject.getValue("type").jsonPrimitive.content }
        assertEquals(Route.serializer().descriptor.getElementDescriptor(1).elementNames.toSet(), names.toSet(), "every route")

        val classes = routes.map { it::class.simpleName }
        for (route in routes) {
            viewModel.navigator.navigate(list(GroupKind.POD, NamespaceScope.All))
            viewModel.navigator.drill(Route.Licences)
            viewModel.navigator.drill(route)
            for (label in viewModel.state.value.bar.crumbs.map { it.label }) {
                assertTrue(label.isNotBlank() && '(' !in label && classes.none { it!! in label }, "$route: $label")
            }
        }
        viewModel.navigator.navigate(list(GroupKind.POD, NamespaceScope.All))
        viewModel.navigator.drill(Route.Licences)
        viewModel.navigator.drill(Route.LicenceText("slf4j"))
        assertEquals(listOf("licences", "slf4j"), viewModel.state.value.bar.crumbs.map { it.label })
    }

    @Test
    fun `helm releases open above what is shown for the active cluster and namespace`() = shellTest { viewModel ->
        viewModel.onIntent(ShellIntent.SelectNamespace(NamespaceScope.Named("payments")))
        viewModel.onIntent(ShellIntent.OpenPicker(ContextSlot.NAMESPACE))

        viewModel.onIntent(ShellIntent.OpenHelm)

        assertNull(viewModel.state.value.picker)
        val payments = list(GroupKind.POD, NamespaceScope.Named("payments"))
        assertEquals(DrillStack(payments).push(Route.HelmReleases(lab, NamespaceScope.Named("payments"))), viewModel.state.value.stack)
        assertEquals(listOf("helm"), viewModel.state.value.bar.crumbs.map { it.label })

        viewModel.onIntent(ShellIntent.OpenHelm)
        assertEquals(2, viewModel.state.value.stack.routes.size, "a second list does not stack on the first")
    }

    /** A rules review describes one namespace: all namespaces show the context's, as kubectl does without `-n`. */
    @Test
    fun `my access of all namespaces is the namespace of the kubeconfig context`() = shellTest { viewModel ->
        viewModel.onIntent(ShellIntent.SelectNamespace(NamespaceScope.All))
        viewModel.onIntent(ShellIntent.OpenPicker(ContextSlot.KIND))
        assertEquals("default", viewModel.state.value.picker?.accessNamespace)

        viewModel.onIntent(ShellIntent.OpenAccess)

        assertEquals(Route.Access(lab, "default"), viewModel.state.value.stack.top)
    }

    @Test
    fun `the cluster picker does not lead to my access`() = shellTest { viewModel ->
        viewModel.onIntent(ShellIntent.OpenPicker(ContextSlot.CLUSTER))
        assertNull(assertNotNull(viewModel.state.value.picker).accessNamespace)
    }

    @Test
    fun `picking a kind from Home opens its list even when the kind does not change`() = shellTest { viewModel ->
        assertEquals(Route.Home, viewModel.state.value.stack.top)
        viewModel.onIntent(ShellIntent.OpenPicker(ContextSlot.KIND))
        viewModel.onIntent(ShellIntent.SelectKind(GroupKind.POD))
        assertEquals(list(GroupKind.POD, NamespaceScope.Named("default")), viewModel.state.value.stack.top)
    }

    @Test
    fun `the kind picker lists the CRD with its short name and marks the current kind`() = shellTest { viewModel ->
        viewModel.onIntent(ShellIntent.OpenPicker(ContextSlot.KIND))
        val rows = assertNotNull(viewModel.state.value.picker).sections.single { it.kind == SectionKind.ALL }.rows
        val widgets = rows.single { it.label == "widgets" }
        assertEquals("wd", widgets.shortNames)
        assertEquals("example.com", widgets.detail)
        assertTrue(rows.single { it.label == "pods" }.selected)
        val groups = rows.map { it.detail.orEmpty() }
        assertEquals(
            groups.sortedBy {
                if (it.isEmpty()) {
                    0
                } else if (it.contains('.')) {
                    2
                } else {
                    1
                }
            },
            groups,
            "core, then built-in groups, then CRDs",
        )
        assertEquals("widgets", rows.last().label)
    }

    @Test
    fun `a context change from anywhere returns to the list root and drops the drill stack`() = shellTest { viewModel ->
        viewModel.onIntent(ShellIntent.SelectKind(GroupKind.DEPLOYMENT))
        viewModel.navigator.drill(Route.Detail(lab, ObjectRef(GroupKind.DEPLOYMENT, "default", "api")))
        assertEquals(2, viewModel.state.value.stack.size)

        // Another caller (the palette, a key) switches through the store, not through the shell's intents.
        harness.navigation.state(lab).value = harness.navigation.state(lab).value.copy(namespace = NamespaceScope.Named("shop"))

        assertEquals(DrillStack(list(GroupKind.DEPLOYMENT, NamespaceScope.Named("shop"))), viewModel.state.value.stack)
    }

    @Test
    fun `previous goes back to the last value and says so when there is none`() = shellTest { viewModel ->
        viewModel.onIntent(ShellIntent.Previous(ContextSlot.NAMESPACE))
        assertEquals(ShellNotice.NO_PREVIOUS, viewModel.state.value.notice)
        viewModel.onIntent(ShellIntent.DismissNotice)

        viewModel.onIntent(ShellIntent.SelectNamespace(NamespaceScope.Named("payments")))
        viewModel.onIntent(ShellIntent.SelectNamespace(NamespaceScope.Named("shop")))
        assertTrue(ContextSlot.NAMESPACE in viewModel.state.value.bar.hasPrevious)
        viewModel.onIntent(ShellIntent.Previous(ContextSlot.NAMESPACE))

        assertEquals(NamespaceScope.Named("payments"), viewModel.state.value.bar.namespace)
        assertNull(viewModel.state.value.notice)
    }

    @Test
    fun `switching cluster restores that cluster's own namespace and kind`() = shellTest { viewModel ->
        val staging = ShellHarness.STAGING.id
        harness.navigation.state(staging).value = ClusterNavState(namespace = NamespaceScope.Named("shop"), kind = GroupKind.DEPLOYMENT)

        viewModel.onIntent(ShellIntent.SelectCluster(staging))

        val bar = viewModel.state.value.bar
        assertEquals("STG", bar.cluster?.code)
        assertEquals(NamespaceScope.Named("shop"), bar.namespace)
        assertEquals("deploy", bar.kind?.shortName)
        assertEquals(list(GroupKind.DEPLOYMENT, NamespaceScope.Named("shop"), staging), viewModel.state.value.stack.top)
        viewModel.onIntent(ShellIntent.Previous(ContextSlot.CLUSTER))
        assertEquals("LAB", viewModel.state.value.bar.cluster?.code)
    }

    @Test
    fun `Ctrl with a digit picks the cluster at that position of the list`() = shellTest { viewModel ->
        viewModel.onIntent(ShellIntent.SelectClusterAt(0))
        assertEquals("LAB", viewModel.state.value.bar.cluster?.code, "the fake repository sorts by name: homelab first")
        viewModel.onIntent(ShellIntent.SelectClusterAt(1))
        assertEquals("PRD", viewModel.state.value.bar.cluster?.code)
        viewModel.onIntent(ShellIntent.SelectClusterAt(8))
        assertEquals("PRD", viewModel.state.value.bar.cluster?.code)
    }

    @Test
    fun `a cluster-scoped kind shows the cluster-wide dash and keeps the chosen namespace for the next kind`() = shellTest { viewModel ->
        viewModel.onIntent(ShellIntent.SelectKind(GroupKind.NODE))
        assertEquals(NamespaceScope.ClusterWide, viewModel.state.value.bar.namespace)
        viewModel.onIntent(ShellIntent.SelectKind(GroupKind.POD))
        assertEquals(NamespaceScope.Named("default"), viewModel.state.value.bar.namespace)
    }

    @Test
    fun `a favourite kind is starred in the picker and joins the rail`() = shellTest { viewModel ->
        viewModel.onIntent(ShellIntent.ToggleFavourite(ContextSlot.KIND, "Widget.example.com", favourite = true))
        viewModel.onIntent(ShellIntent.OpenPicker(ContextSlot.KIND))

        val favourites = assertNotNull(viewModel.state.value.picker).sections.single { it.kind == SectionKind.FAVOURITES }
        assertEquals(listOf(PickerValue.Kind(GroupKind("example.com", "Widget"))), favourites.rows.map { it.value })
        assertEquals(true, favourites.rows.single().favourite)
        assertTrue(viewModel.state.value.rail.kinds.any { it.shortName == "wd" })
        assertEquals(listOf("Widget.example.com"), harness.navigation.favouriteList(lab, HistoryType.KIND).value)
    }

    @Test
    fun `back closes the palette then the picker then pops then goes Home then belongs to the platform`() = shellTest { viewModel ->
        viewModel.onIntent(ShellIntent.SelectKind(GroupKind.DEPLOYMENT))
        viewModel.navigator.drill(Route.Detail(lab, ObjectRef(GroupKind.DEPLOYMENT, "default", "api")))
        viewModel.onIntent(ShellIntent.OpenPicker(ContextSlot.KIND))
        viewModel.onIntent(ShellIntent.OpenPalette())
        assertNull(viewModel.state.value.picker, "one overlay at a time")

        assertTrue(viewModel.back())
        assertNull(viewModel.state.value.palette)
        assertTrue(viewModel.back())
        assertEquals(1, viewModel.state.value.stack.size)
        assertTrue(viewModel.back())
        assertEquals(Route.Home, viewModel.state.value.stack.top)
        assertFalse(viewModel.back())
    }

    /**
     * On the path the app's system back gesture takes (`BackHandler` calls [ShellViewModel.back]) and after process
     * death: a list a tapped label filtered loses the filter first and stays.
     */
    @Test
    fun `back on a list a tapped label filtered drops the filter first and also after process death`() {
        val saved = SavedStateHandle()
        val api = Route.Detail(lab, ObjectRef(GroupKind.DEPLOYMENT, "default", "api"))
        val filtered =
            Route.ResourceList(lab, GroupKind.DEPLOYMENT, NamespaceScope.Named("default"), labelFilter = LabelSelector.of("team=shop"))
        shellTest(saved) { viewModel ->
            viewModel.onIntent(ShellIntent.SelectKind(GroupKind.DEPLOYMENT))
            viewModel.navigator.drill(api)
            viewModel.navigator.drill(filtered)
        }
        val restoredState = SavedStateHandle(saved.keys().associateWith { saved.get<Any?>(it) })
        shellTest(restoredState) { restored ->
            assertEquals(filtered, restored.state.value.stack.top)

            assertTrue(restored.back())
            assertEquals(filtered.copy(labelFilter = null), restored.state.value.stack.top, "the same list without the filter")
            assertEquals(3, restored.state.value.stack.size)
            assertTrue(restored.back())
            assertEquals(api, restored.state.value.stack.top, "then Back goes where it went before")
        }
    }

    /**
     * On the app's own navigator: a typed selector of several requirements is the route's, so it survives process
     * death, and the first Back after the restore shows the list without it.
     */
    @Test
    fun `a typed selector survives process death and Back drops it first`() {
        val saved = SavedStateHandle()
        val typed = LabelSelector.of("env in (prod,staging),tier!=cache,!canary")
        lateinit var list: Route.ResourceList
        shellTest(saved) { viewModel ->
            viewModel.onIntent(ShellIntent.SelectKind(GroupKind.DEPLOYMENT))
            list = viewModel.state.value.stack.top as Route.ResourceList
            viewModel.navigator.setLabelFilter(list, typed)
        }
        val restoredState = SavedStateHandle(saved.keys().associateWith { saved.get<Any?>(it) })
        shellTest(restoredState) { restored ->
            assertEquals(DrillStack(list, listOf(list.copy(labelFilter = typed))), restored.state.value.stack)
            assertTrue(restored.back())
            assertEquals(DrillStack(list), restored.state.value.stack)
        }
    }

    /**
     * On a tablet the detail is the list's pane, not a route: a label tapped there pushes the filtered list onto the
     * same list, and Back returns to it once, not to a copy of it.
     */
    @Test
    fun `back on a label filter tapped in the list's pane returns to the list once`() = shellTest { viewModel ->
        viewModel.onIntent(ShellIntent.SelectKind(GroupKind.DEPLOYMENT))
        val list = viewModel.state.value.stack.top as Route.ResourceList
        viewModel.navigator.drill(list.copy(labelFilter = LabelSelector.of("team=shop")))

        assertTrue(viewModel.back())
        assertEquals(DrillStack(list), viewModel.state.value.stack)
        assertTrue(viewModel.back())
        assertEquals(Route.Home, viewModel.state.value.stack.top)
    }

    @Test
    fun `l opens the log of the object on screen and otherwise lets the palette explain the verb`() = shellTest { viewModel ->
        viewModel.onIntent(ShellIntent.OpenLogs)
        assertEquals("logs", assertNotNull(viewModel.state.value.palette).prefill)
        viewModel.onIntent(ShellIntent.ClosePalette)

        val api = ObjectRef(GroupKind.DEPLOYMENT, "default", "api")
        viewModel.navigator.drill(Route.Detail(lab, api))
        viewModel.onIntent(ShellIntent.OpenLogs)
        assertEquals(Route.Logs(lab, LogTarget.Workload(api)), viewModel.state.value.stack.top)
        assertNull(viewModel.state.value.palette)

        viewModel.onIntent(ShellIntent.OpenLogs)
        assertEquals(Route.Logs(lab, LogTarget.Workload(api)), viewModel.state.value.stack.top, "l on the log does nothing")
        assertNull(viewModel.state.value.palette)
    }

    @Test
    fun `each palette request has a new id so the palette knows a new opening from a restored one`() = shellTest { viewModel ->
        viewModel.onIntent(ShellIntent.OpenPalette())
        val first = assertNotNull(viewModel.state.value.palette)
        viewModel.onIntent(ShellIntent.ClosePalette)
        viewModel.onIntent(ShellIntent.OpenPalette(prefill = "/"))
        val second = assertNotNull(viewModel.state.value.palette)
        assertTrue(second.id > first.id)
        assertEquals("/", second.prefill)
    }

    @Test
    fun `the stack and the open picker and the open palette survive process death`() {
        val saved = SavedStateHandle()
        shellTest(saved) { viewModel ->
            viewModel.onIntent(ShellIntent.SelectKind(GroupKind.DEPLOYMENT))
            viewModel.navigator.drill(Route.Detail(lab, ObjectRef(GroupKind.DEPLOYMENT, "default", "api")))
            viewModel.onIntent(ShellIntent.OpenPalette(prefill = "deploy "))
        }
        val restoredState = SavedStateHandle(saved.keys().associateWith { saved.get<Any?>(it) })
        shellTest(restoredState) { restored ->
            assertEquals(2, restored.state.value.stack.size)
            assertEquals(Route.Detail(lab, ObjectRef(GroupKind.DEPLOYMENT, "default", "api")), restored.state.value.stack.top)
            assertEquals("deploy ", restored.state.value.palette?.prefill)
            assertEquals(listOf("deploy/api"), restored.state.value.bar.crumbs.map { it.label })
        }
    }

    @Test
    fun `removing the shown cluster drops its routes`() = shellTest { viewModel ->
        viewModel.onIntent(ShellIntent.SelectKind(GroupKind.POD))
        assertEquals(lab, (viewModel.state.value.stack.top as Route.ResourceList).cluster)
        harness.navigation.selection.value = harness.navigation.selection.value.copy(active = null)
        harness.repository.remove(lab)
        assertEquals(DrillStack(Route.Home), viewModel.state.value.stack)
    }

    @Test
    fun `without clusters the shell is ready and empty`() = runTest(UnconfinedTestDispatcher()) {
        val empty = ShellHarness(clusters = emptyList(), active = null)
        val viewModel = empty.viewModel(backgroundScope)
        backgroundScope.launch { viewModel.state.collect {} }
        assertTrue(viewModel.state.value.ready)
        assertTrue(viewModel.state.value.clusters.isEmpty())
        assertNull(viewModel.state.value.bar.cluster)
    }

    @Test
    fun `an object of another cluster opens above Home with its cluster and namespace and kind in the bar`() = shellTest { viewModel ->
        val prod = ShellHarness.PROD.id
        val deployment = ObjectRef(GroupKind.DEPLOYMENT, "payments", "api")

        viewModel.onIntent(ShellIntent.OpenObject(prod, deployment))

        val state = viewModel.state.value
        assertEquals(DrillStack(Route.Home, listOf(Route.Detail(prod, deployment))), state.stack, "no list in between")
        assertEquals(listOf("PRD", "deploy"), listOf(state.bar.cluster?.code, state.bar.kind?.shortName))
        assertEquals(NamespaceScope.Named("payments"), state.bar.namespace)
        assertEquals(listOf("deploy/api"), state.bar.crumbs.map { it.label })

        viewModel.onIntent(ShellIntent.Back)
        assertEquals(DrillStack(Route.Home), viewModel.state.value.stack, "one Back returns to Home")
        assertEquals("PRD", viewModel.state.value.bar.cluster?.code, "and the cluster stays the active one")
    }

    @Test
    fun `an object of the context that is already set opens too and later switches still show their list`() = shellTest { viewModel ->
        val pod = ObjectRef(GroupKind.POD, "default", "api-7d9f8-x2k4q")
        viewModel.onIntent(ShellIntent.OpenObject(lab, pod))
        assertEquals(DrillStack(Route.Home, listOf(Route.Detail(lab, pod))), viewModel.state.value.stack)

        harness.navigation.saveClusterState(lab, harness.navigation.state(lab).value.withKind(GroupKind.DEPLOYMENT))
        assertEquals(DrillStack(list(GroupKind.DEPLOYMENT, NamespaceScope.Named("default"))), viewModel.state.value.stack)
        harness.navigation.saveClusterState(lab, harness.navigation.state(lab).value.withKind(GroupKind.POD))
        assertEquals(DrillStack(list(GroupKind.POD, NamespaceScope.Named("default"))), viewModel.state.value.stack)
    }

    @Test
    fun `a node opens with the cluster-wide dash and an open picker closes`() = shellTest { viewModel ->
        val node = ObjectRef(GroupKind.NODE, null, "node-3")
        viewModel.onIntent(ShellIntent.OpenPicker(ContextSlot.CLUSTER))

        viewModel.onIntent(ShellIntent.OpenObject(ShellHarness.STAGING.id, node))

        val state = viewModel.state.value
        assertNull(state.picker)
        assertEquals(DrillStack(Route.Home, listOf(Route.Detail(ShellHarness.STAGING.id, node))), state.stack)
        assertEquals(listOf<Any?>("STG", NamespaceScope.ClusterWide), listOf(state.bar.cluster?.code, state.bar.namespace))
    }

    @Test
    fun `an object of a cluster that is gone opens nothing and says so`() = shellTest { viewModel ->
        viewModel.onIntent(ShellIntent.OpenObject(ClusterId("gone"), ObjectRef(GroupKind.POD, "default", "api")))
        assertEquals(DrillStack(Route.Home), viewModel.state.value.stack)
        assertEquals(ShellNotice.SWITCH_FAILED, viewModel.state.value.notice)
        assertEquals("LAB", viewModel.state.value.bar.cluster?.code)
    }

    @Test
    fun `a pinned cluster is starred in the picker and listed among the favourites`() = shellTest { viewModel ->
        viewModel.onIntent(ShellIntent.OpenPicker(ContextSlot.CLUSTER))
        val all = assertNotNull(viewModel.state.value.picker).sections.single { it.kind == SectionKind.ALL }
        assertEquals(listOf(false, false, false), all.rows.map { it.favourite })

        viewModel.onIntent(ShellIntent.ToggleFavourite(ContextSlot.CLUSTER, "staging", favourite = true))

        val picker = assertNotNull(viewModel.state.value.picker)
        assertEquals(
            listOf(PickerValue.Cluster(ShellHarness.STAGING.id)),
            picker.sections.single { it.kind == SectionKind.FAVOURITES }.rows.map { it.value },
        )
        assertEquals(true, picker.sections.single { it.kind == SectionKind.ALL }.rows.single { it.label == "staging" }.favourite)
        assertEquals(DrillStack(Route.Home), viewModel.state.value.stack, "pinning switches nothing")

        viewModel.onIntent(ShellIntent.ToggleFavourite(ContextSlot.CLUSTER, "staging", favourite = false))
        assertTrue(assertNotNull(viewModel.state.value.picker).sections.none { it.kind == SectionKind.FAVOURITES })
    }

    @Test
    fun `a refused copy is said until it is dismissed`() = shellTest { viewModel ->
        viewModel.onIntent(ShellIntent.CopyRefused)
        assertEquals(ShellNotice.COPY_REFUSED, viewModel.state.value.notice)
        viewModel.onIntent(ShellIntent.DismissNotice)
        assertNull(viewModel.state.value.notice)
    }

    /** From an empty Home or the add-cluster screen: once the demo is added and active, the shell shows its Deployments in shop. */
    @Test
    fun `the demo cluster opens on its deployments`() = runTest(UnconfinedTestDispatcher()) {
        for (from in listOf(Route.Home, Route.ImportCluster, Route.Clusters)) {
            val empty = ShellHarness(clusters = emptyList(), active = null)
            val viewModel = empty.viewModel(backgroundScope)
            backgroundScope.launch { viewModel.state.collect {} }
            viewModel.onIntent(ShellIntent.Navigate(from))
            assertEquals(from, viewModel.state.value.stack.top)
            assertTrue(empty.repository.clusters.value.isEmpty(), "nothing is added before the user asks")

            AddDemoCluster(empty.repository, { ShellHarness.DEMO.copy(addedAt = it) }, TestTime())()
            OpenDemoCluster(empty.repository, empty.navigation)()

            val shown = viewModel.state.value
            val deployments = Route.ResourceList(ClusterId.DEMO, GroupKind.DEPLOYMENT, NamespaceScope.Named("shop"))
            assertEquals(DrillStack(deployments), shown.stack, "from $from")
            assertEquals(true, shown.bar.cluster?.demo)
            assertEquals(listOf(true), shown.rail.clusters.map { it.demo })
        }
    }

    /** Only its id makes a cluster the demo, not its name, its code or its server. */
    @Test
    fun `a cluster that only looks like the demo has no mark`() {
        assertTrue(ShellBadges.cluster(ShellHarness.DEMO).demo)
        val alike = Fixtures.cluster(id = "c1", name = "demo", code = "DEMO", endpoint = ShellHarness.DEMO.endpoint)
        assertFalse(ShellBadges.cluster(alike).demo)
    }
}
