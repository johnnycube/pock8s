package io.github.johnnycube.pock8s.feature.palette

import androidx.lifecycle.SavedStateHandle
import io.github.johnnycube.pock8s.domain.descriptor.ComfortCatalog
import io.github.johnnycube.pock8s.domain.descriptor.ComfortEntry
import io.github.johnnycube.pock8s.domain.descriptor.ComfortReading
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorOrigin
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.HistoryType
import io.github.johnnycube.pock8s.domain.model.KindCatalog
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.LabelSelector
import io.github.johnnycube.pock8s.domain.model.ListFilter
import io.github.johnnycube.pock8s.domain.model.ListState
import io.github.johnnycube.pock8s.domain.model.LogTarget
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.SelectorProblem
import io.github.johnnycube.pock8s.domain.model.ValueProblem
import io.github.johnnycube.pock8s.domain.palette.Destination
import io.github.johnnycube.pock8s.domain.palette.GrammarPart
import io.github.johnnycube.pock8s.domain.palette.PaletteEdit
import io.github.johnnycube.pock8s.domain.rbac.AccessQuery
import io.github.johnnycube.pock8s.domain.rbac.AccessRules
import io.github.johnnycube.pock8s.domain.rbac.AccessSubject
import io.github.johnnycube.pock8s.domain.rbac.MissingPermission
import io.github.johnnycube.pock8s.domain.rbac.ResourceRule
import io.github.johnnycube.pock8s.domain.status.HealthState
import io.github.johnnycube.pock8s.domain.status.HealthVerdict
import io.github.johnnycube.pock8s.domain.testing.AccessRoles
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.usecase.browse.Unavailable
import io.github.johnnycube.pock8s.navigation.DrillStack
import io.github.johnnycube.pock8s.navigation.Route
import io.github.johnnycube.pock8s.ui.context.ContextSlot
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** M3-3 acceptance: `po`, `deploy` and a CRD short name resolve, through the palette, on the active cluster. */
@OptIn(ExperimentalCoroutinesApi::class)
class PaletteViewModelTest {
    private class Run(val viewModel: PaletteViewModel, val effects: MutableList<PaletteEffect>)

    private fun paletteTest(harness: PaletteHarness = PaletteHarness(), block: suspend TestScope.(PaletteHarness, Run) -> Unit) =
        runTest(UnconfinedTestDispatcher()) {
            val viewModel = harness.viewModel(backgroundScope)
            val effects = mutableListOf<PaletteEffect>()
            backgroundScope.launch { viewModel.state.collect {} }
            backgroundScope.launch { viewModel.effects.collect { effects += it } }
            block(harness, Run(viewModel, effects))
        }

    private fun Run.type(line: String): PaletteRow.Command? {
        viewModel.onIntent(PaletteIntent.Type(line))
        return viewModel.state.value.rows.firstOrNull() as? PaletteRow.Command
    }

    private fun Run.command(): PaletteRow.Command? = viewModel.state.value.rows.firstOrNull() as? PaletteRow.Command

    private fun Run.runTop() = viewModel.onIntent(PaletteIntent.Run(viewModel.state.value.rows.first()))

    private fun PaletteHarness.kind() = navigation.state(lab.id).value.kind

    private fun assertGoesTo(word: String, kind: GroupKind, plural: String) = paletteTest { harness, run ->
        val preview = assertIs<Preview.GoTo>(run.type(word)?.preview)
        assertEquals(kind, preview.kind)
        assertEquals(plural, preview.plural)

        run.runTop()

        assertEquals(kind, harness.kind())
        assertEquals(Route.ResourceList(harness.lab.id, kind, NamespaceScope.Named("default")), harness.navigator.stack.value.top)
        assertEquals(listOf<PaletteEffect>(PaletteEffect.Close), run.effects)
        assertEquals(listOf(word), harness.navigation.recentList(harness.lab.id, HistoryType.COMMAND).value)
    }

    @Test fun `po goes to pods`() = assertGoesTo("po", GroupKind.POD, "pods")

    @Test fun `deploy goes to deployments`() = assertGoesTo("deploy", GroupKind.DEPLOYMENT, "deployments")

    @Test fun `a CRD short name goes to the CRD`() = assertGoesTo("wd", GroupKind("example.com", "Widget"), "widgets")

    /** M6-2: a descriptor's alias joins the kind index once the descriptors are loaded; a core kind keeps its words. */
    @Test
    fun `a descriptor alias goes to its kind and core keeps po`() = paletteTest(
        PaletteHarness().apply {
            val widget = GroupKind("example.com", "Widget")
            descriptors.publish(
                ComfortCatalog(
                    listOf(ComfortEntry(widget, "widget", DescriptorOrigin.BUILT_IN, "pack", aliases = listOf("wdg", "po"))),
                    revision = 1,
                ),
            )
        },
    ) { _, run ->
        assertEquals(GroupKind("example.com", "Widget"), assertIs<Preview.GoTo>(run.type("wdg")?.preview).kind)
        assertEquals(GroupKind.POD, assertIs<Preview.GoTo>(run.type("po")?.preview).kind)
    }

    @Test
    fun `a kind with a namespace and a filter sets both and opens the filtered list`() = paletteTest { harness, run ->
        val preview = assertIs<Preview.GoTo>(run.type("deploy kube-system /api")?.preview)
        assertEquals(NamespaceScope.Named("kube-system"), preview.namespace)
        run.runTop()
        assertEquals(NamespaceScope.Named("kube-system"), harness.navigation.state(harness.lab.id).value.namespace)
        val list = assertIs<Route.ResourceList>(harness.navigator.stack.value.top)
        assertEquals(ListFilter.Text("api"), list.filter)
    }

    /** A selector typed after a kind is the list's label filter, so the first Back shows the list without it. */
    @Test
    fun `a selector after a kind opens the list with a label filter that Back drops first`() = paletteTest { harness, run ->
        val selector = LabelSelector.of("env in (prod,staging),tier=web")
        val preview = assertIs<Preview.GoTo>(run.type("po -l env in (prod, staging), tier=web")?.preview)
        assertEquals(selector, preview.labels)

        run.runTop()

        val list = Route.ResourceList(harness.lab.id, GroupKind.POD, NamespaceScope.Named("default"))
        assertEquals(DrillStack(list.copy(labelFilter = selector)), harness.navigator.stack.value)
        assertEquals(DrillStack(list), harness.navigator.stack.value.back())
        assertEquals(listOf<PaletteEffect>(PaletteEffect.Close), run.effects)
    }

    /** `/-l` filters the list on screen as a label tapped in its pane does: pushed, so Back returns to it unfiltered. */
    @Test
    fun `a selector after a slash filters the list on screen`() = paletteTest { harness, run ->
        val list = Route.ResourceList(harness.lab.id, GroupKind.POD, NamespaceScope.Named("default"))
        harness.navigator.navigate(list)
        val selector = LabelSelector.of("app=api")
        assertEquals(Preview.Filter(labels = selector), run.type("/-l app=api")?.preview)

        run.runTop()

        assertEquals(DrillStack(list, listOf(list.copy(labelFilter = selector))), harness.navigator.stack.value)
        assertEquals(DrillStack(list), harness.navigator.stack.value.back())
    }

    /**
     * `/text -l selector` on a list a drill opened keeps the drill's filter and the stack: the text goes where the list's
     * own filter field puts it, and the selector is pushed onto the list, as one typed in that field.
     */
    @Test
    fun `a filter after a slash keeps the drill filter and the stack`() = paletteTest { harness, run ->
        val deployments = Route.ResourceList(harness.lab.id, GroupKind.DEPLOYMENT, NamespaceScope.Named("default"))
        val pods = Route.ResourceList(harness.lab.id, GroupKind.POD, NamespaceScope.Named("default"), ListFilter.Label("app=api"))
        harness.navigator.navigate(deployments)
        harness.navigator.drill(pods)
        val selector = LabelSelector.of("tier=web")
        assertEquals(Preview.Filter(ListFilter.Text("crash", inverse = true), selector), run.type("/!crash -l tier=web")?.preview)

        run.runTop()

        assertEquals(DrillStack(deployments, listOf(pods, pods.copy(labelFilter = selector))), harness.navigator.stack.value)
        assertEquals(ListFilter.Text("crash", inverse = true), harness.navigation.prefsOf(harness.lab.id, GroupKind.POD).value.text)
        assertEquals(listOf<PaletteEffect>(PaletteEffect.Close), run.effects)

        run.type("/api")
        run.runTop()

        assertEquals(DrillStack(deployments, listOf(pods, pods.copy(labelFilter = selector))), harness.navigator.stack.value)
        assertEquals(ListFilter.Text("api"), harness.navigation.prefsOf(harness.lab.id, GroupKind.POD).value.text)
    }

    /**
     * An invalid selector shows its reason in place of what the line would do, quietly while typing. Enter runs and
     * records nothing and marks the reason refused, so it is announced once; the next keystroke makes it quiet again.
     */
    @Test
    fun `an invalid selector says why and runs nothing`() = paletteTest { harness, run ->
        val before = harness.navigator.stack.value
        val problem = SelectorProblem.InvalidValue("-x", ValueProblem.CHARACTERS)
        val row = run.type("po -l app=-x")
        assertEquals(Preview.InvalidSelector(problem), row?.preview)
        assertFalse(row!!.runnable)

        run.runTop()

        assertEquals(Preview.InvalidSelector(problem, refused = true), run.command()?.preview)
        assertEquals(before, harness.navigator.stack.value)
        assertTrue(run.effects.isEmpty())
        assertEquals(emptyList(), harness.navigation.recentList(harness.lab.id, HistoryType.COMMAND).value)

        val typedOn = SelectorProblem.InvalidValue("-xy", ValueProblem.CHARACTERS)
        assertEquals(Preview.InvalidSelector(typedOn), run.type("po -l app=-xy")?.preview)
    }

    /** A pin or recent line that no longer runs is put into the line, so its reason shows instead of nothing happening. */
    @Test
    fun `an invalid pinned or recent line is put into the line with its reason`() = paletteTest { harness, run ->
        harness.navigation.favouriteList(harness.lab.id, HistoryType.COMMAND).value = listOf("po -l app=-x")
        harness.navigation.recentList(harness.lab.id, HistoryType.COMMAND).value = listOf("po @nowhere")
        val before = harness.navigator.stack.value
        run.type("")

        run.viewModel.onIntent(PaletteIntent.Run(run.row<PaletteRow.Pin>()))

        assertEquals("po -l app=-x", run.viewModel.state.value.input)
        val refused = Preview.InvalidSelector(SelectorProblem.InvalidValue("-x", ValueProblem.CHARACTERS), refused = true)
        assertEquals(refused, run.command()?.preview)

        run.type("")
        run.viewModel.onIntent(PaletteIntent.Run(run.row<PaletteRow.Recent>()))

        assertEquals("po @nowhere", run.viewModel.state.value.input)
        assertIs<Preview.Invalid>(run.command()?.preview)
        assertEquals(before, harness.navigator.stack.value)
        assertTrue(run.effects.isEmpty())
    }

    @Test
    fun `a kind on another cluster switches the cluster first`() = paletteTest { harness, run ->
        val preview = assertIs<Preview.GoTo>(run.type("po @PRD")?.preview)
        assertEquals("PRD", preview.cluster?.code)
        run.runTop()
        assertEquals(harness.prod.id, harness.navigation.selection.value.active)
        assertEquals(GroupKind.POD, harness.navigation.state(harness.prod.id).value.kind)
    }

    @Test
    fun `the first word is completed with kinds by a name that extends it`() = paletteTest { _, run ->
        run.type("dep")
        val kinds = run.viewModel.state.value.rows.filterIsInstance<PaletteRow.Kind>()
        assertEquals("deployments", kinds.first().plural)
        assertEquals(PaletteEdit("deployments ", 12), kinds.first().edit)
        assertEquals("loyments", kinds.first().ghost)
        run.type("w")
        assertEquals("widgets", run.viewModel.state.value.rows.filterIsInstance<PaletteRow.Kind>().single().edit.line)
    }

    @Test
    fun `an ambiguous word offers the qualified kinds and never guesses`() {
        val gadgets = Fixtures.widgets.copy(gvk = Fixtures.gvk("other.io", "v1", "Widget"))
        val harness = PaletteHarness(KindCatalog(Fixtures.catalog.types + gadgets))
        paletteTest(harness) { _, run ->
            assertIs<Preview.Choose>(run.type("wd")?.preview)
            val choices = run.viewModel.state.value.rows.filterIsInstance<PaletteRow.Choice>()
            assertEquals(listOf("widgets.example.com", "widgets.other.io"), choices.map { it.qualifiedName })
            assertTrue(run.viewModel.state.value.rows.none { it is PaletteRow.Kind }, "choices are not repeated as completions")

            run.runTop()
            assertTrue(run.effects.isEmpty(), "nothing runs on an ambiguous word")

            run.viewModel.onIntent(PaletteIntent.Complete(choices.last()))
            assertEquals("widgets.other.io ", run.viewModel.state.value.input)
            assertTrue(run.effects.isEmpty(), "completing a choice keeps the palette open")

            run.type("wd")
            run.viewModel.onIntent(PaletteIntent.Run(choices.last()))
            assertEquals(GroupKind("other.io", "Widget"), harness.kind())
        }
    }

    @Test
    fun `import opens the add-cluster flow`() = paletteTest { harness, run ->
        assertEquals(Preview.Open(Destination.ADD_CLUSTER), run.type("import")?.preview)
        run.runTop()
        assertEquals(Route.ImportCluster, harness.navigator.stack.value.top)
        assertEquals(listOf<PaletteEffect>(PaletteEffect.Close), run.effects)
    }

    @Test
    fun `write verbs say they do not run from the palette and do nothing`() = paletteTest { harness, run ->
        listOf("delete", "restart", "scale 3").forEach { line ->
            val preview = assertIs<Preview.NotAvailable>(run.type(line)?.preview, line)
            assertEquals(Unavailable.WRITE_NOT_IN_PALETTE, preview.reason)
            assertEquals(false, run.type(line)?.runnable)
            run.runTop()
        }
        assertTrue(run.effects.isEmpty())
        assertEquals(Route.Home, harness.navigator.stack.value.top)
    }

    @Test
    fun `logs open the log of the object on screen one level deeper`() = paletteTest { harness, run ->
        assertEquals(Unavailable.NEEDS_SELECTION, assertIs<Preview.NotAvailable>(run.type("logs")?.preview).reason)
        val deployment = ObjectRef(GroupKind.DEPLOYMENT, "default", "api")
        val detail = Route.Detail(harness.lab.id, deployment)
        harness.navigator.drill(detail)

        assertEquals(Preview.OpenLogs(deployment), run.type("logs")?.preview)
        run.runTop()

        assertEquals(Route.Logs(harness.lab.id, LogTarget.Workload(deployment)), harness.navigator.stack.value.top)
        assertEquals(detail, harness.navigator.stack.value.routes.dropLast(1).last(), "Back returns to the detail")
        assertEquals(listOf<PaletteEffect>(PaletteEffect.Close), run.effects)
    }

    /** Acceptance M4-3 for the palette verb: the role without `get pods/log` sees why, ahead of time, and Enter does nothing. */
    @Test
    fun `denied logs are named with the permission and the command and do not run`() {
        val pod = ObjectRef(GroupKind.POD, "default", "api-7d9f8-x2k4q")
        for (role in AccessRoles.all) {
            val harness = PaletteHarness().apply { actAs(role) }
            paletteTest(harness) { _, run ->
                val detail = Route.Detail(harness.lab.id, pod)
                harness.navigator.drill(detail)
                val row = run.type("logs")
                if (role == AccessRoles.narrow) {
                    // The log of a pod is asked for by the pod's name, and so is the command.
                    // It says whom it was denied to: the command is for an admin, who asks for that subject.
                    val missing = MissingPermission(AccessQuery("get", "", "pods", "log", pod.name), "default", role.subject)
                    assertEquals(Preview.Denied(verb = "logs", missing), row?.preview)
                    assertEquals(
                        "kubectl auth can-i get pods/api-7d9f8-x2k4q --subresource=log -n default --as=system:serviceaccount:shop:scaler",
                        missing.kubectl(),
                    )
                    assertEquals(false, row?.runnable)
                    run.runTop()
                    run.viewModel.onIntent(PaletteIntent.Type("logs"))
                    assertEquals(detail, harness.navigator.stack.value.top, "nothing opened")
                    assertTrue(run.effects.isEmpty())
                } else {
                    assertEquals(Preview.OpenLogs(pod), row?.preview, role.name)
                    run.runTop()
                    assertEquals(Route.Logs(harness.lab.id, LogTarget.Pod(pod)), harness.navigator.stack.value.top, role.name)
                }
            }
        }
    }

    /** One rule for every copied command (spec, "RBAC-aware UI"): no command when a word of the cluster is not plain. */
    @Test
    fun `a denied verb on an object whose name is not plain has no command to copy`() {
        val hostile = listOf("x;id", "a b $(id) `id`", "q'uote", "-rf", "--server=https:evil.example", "line\nbreak", "ctrl\u0003c")
        for (name in hostile) {
            val harness = PaletteHarness().apply { actAs(AccessRoles.narrow) }
            paletteTest(harness) { _, run ->
                harness.navigator.drill(Route.Detail(harness.lab.id, ObjectRef(GroupKind.POD, "default", name)))
                val denied = assertIs<Preview.Denied>(run.type("logs")?.preview, name)
                assertEquals(name, denied.missing.query.name)
                assertEquals(null, denied.missing.kubectl(), name)
            }
        }
    }

    /** The command asks for the subject. Unknown, or not a plain word, there is none; the permission is still named. */
    @Test
    fun `a denied verb has no command to copy when the subject is unknown or not plain`() {
        val pod = ObjectRef(GroupKind.POD, "default", "api-1")
        val subjects = listOf(null, AccessSubject("x;id", listOf("system:authenticated")), Fixtures.ada.copy(groups = listOf("a b")))
        for (subject in subjects) {
            val harness = PaletteHarness().apply { actAs(AccessRoles.narrow) }
            harness.sessions.session(harness.lab.id).access.subject = subject
            paletteTest(harness) { _, run ->
                harness.navigator.drill(Route.Detail(harness.lab.id, pod))
                val denied = assertIs<Preview.Denied>(run.type("logs")?.preview, "$subject")
                assertEquals(MissingPermission(AccessQuery("get", "", "pods", "log", "api-1"), "default", subject), denied.missing)
                assertEquals(null, denied.missing.kubectl(), "$subject")
            }
        }
    }

    /** A log granted for one pod by `resourceNames` runs on that pod; on a workload nobody knows the pods, so it runs too. */
    @Test
    fun `logs granted by name run on that pod and are denied on another`() {
        val harness = PaletteHarness()
        harness.sessions.session(harness.lab.id).access.rules["default"] = AccessRules(
            listOf(ResourceRule(setOf("get"), setOf(""), setOf("pods/log"), resourceNames = setOf("db-0"))),
        )
        paletteTest(harness) { _, run ->
            harness.navigator.drill(Route.Detail(harness.lab.id, ObjectRef(GroupKind.POD, "default", "db-0")))
            assertIs<Preview.OpenLogs>(run.type("logs")?.preview)
            harness.navigator.drill(Route.Detail(harness.lab.id, ObjectRef(GroupKind.POD, "default", "web-1")))
            assertIs<Preview.Denied>(run.type("logs")?.preview)
            harness.navigator.drill(Route.Detail(harness.lab.id, ObjectRef(GroupKind.DEPLOYMENT, "default", "db")))
            assertIs<Preview.OpenLogs>(run.type("logs")?.preview)
        }
    }

    /**
     * Enter does not hang on a permission review that does not answer: after a short wait the answer counts as unknown,
     * the line runs and the server decides.
     */
    @Test
    fun `a verb whose permission review does not answer runs after a short wait`() {
        val harness = PaletteHarness()
        val pod = ObjectRef(GroupKind.POD, "default", "api-7d9f8-x2k4q")
        paletteTest(harness) { _, run ->
            // The server stops answering reviews, and what the app knew has expired.
            val session = harness.sessions.session(harness.lab.id)
            session.access.gate = CompletableDeferred()
            session.accessCache.invalidateAll()
            val detail = Route.Detail(harness.lab.id, pod)
            harness.navigator.drill(detail)
            assertEquals(Preview.OpenLogs(pod), run.type("logs")?.preview, "the preview does not wait either")

            run.runTop()
            assertEquals(detail, harness.navigator.stack.value.top, "still asking")
            testScheduler.advanceTimeBy(PaletteViewModel.VERB_CHECK_TIMEOUT.inWholeMilliseconds + 1)

            assertEquals(Route.Logs(harness.lab.id, LogTarget.Pod(pod)), harness.navigator.stack.value.top)
        }
    }

    /** Acceptance M4-3 for kinds: the palette finds what the picker keeps behind its counter row, and says so. */
    @Test
    fun `restricted kinds are found and labelled for each role`() {
        val expected = mapOf(
            AccessRoles.clusterAdmin to listOf("secrets" to false, "deployments" to false, "pods" to false),
            AccessRoles.namespaceViewer to listOf("secrets" to true, "deployments" to false, "pods" to false),
            AccessRoles.narrow to listOf("secrets" to true, "deployments" to false, "pods" to false, "services" to true),
        )
        for ((role, kinds) in expected) {
            val harness = PaletteHarness().apply { actAs(role) }
            paletteTest(harness) { _, run ->
                for ((plural, restricted) in kinds) {
                    // A prefix that is no alias of its own lists the kinds; an exact word shows only what it does.
                    run.type(plural.take(if (plural == "pods") 1 else 3))
                    assertEquals(restricted, run.row<PaletteRow.Kind> { it.plural == plural }.restricted, "${role.name} $plural")
                    val preview = assertIs<Preview.GoTo>(run.type(plural)?.preview, "${role.name} $plural still goes there")
                    assertEquals(restricted, preview.restricted, "${role.name} $plural")
                }
                // Another namespace has its own rules: nothing is known about it here, so nothing is labelled.
                assertEquals(false, assertIs<Preview.GoTo>(run.type("secrets kube-system")?.preview).restricted)
            }
        }
    }

    @Test
    fun `a restricted kind still opens its list which names the permission`() {
        val harness = PaletteHarness().apply { actAs(AccessRoles.narrow) }
        paletteTest(harness) { _, run ->
            assertEquals(true, run.type("secrets")?.runnable)
            run.runTop()
            assertEquals(
                Route.ResourceList(harness.lab.id, GroupKind("", "Secret"), NamespaceScope.Named("default")),
                harness.navigator.stack.value.top,
            )
        }
    }

    @Test
    fun `access opens My Access of the namespace in view above the screen and only once`() = paletteTest { harness, run ->
        val list = Route.ResourceList(harness.lab.id, GroupKind.POD, NamespaceScope.Named("default"))
        harness.navigator.navigate(list)
        assertEquals(Preview.Open(Destination.ACCESS), run.type("access")?.preview)
        run.runTop()
        val access = Route.Access(harness.lab.id, "default")
        assertEquals(listOf(list, access), harness.navigator.stack.value.routes)
        assertEquals(listOf<PaletteEffect>(PaletteEffect.Close), run.effects)

        run.type("access")
        run.runTop()
        assertEquals(listOf(list, access), harness.navigator.stack.value.routes, "a second one does not stack")
    }

    @Test
    fun `a hit of the list in view shows the health its row shows`() = paletteTest { harness, run ->
        val table = harness.sessions.session(harness.lab.id).resources.table(GroupKind.POD, NamespaceScope.Named("default"))
        fun hits() = run.viewModel.state.value.rows.filterIsInstance<PaletteRow.Object>().map { it.health }
        val none = Fixtures.podRow("api-1", namespace = "default").copy(health = HealthVerdict.None)
        run.type("api")

        table.value = ListState.Ready(Fixtures.podTable(none))
        assertEquals(listOf<HealthState?>(null), hits(), "no object of the list has health")

        table.value = ListState.Ready(Fixtures.podTable(none, Fixtures.podRow("api-2", namespace = "default")))
        assertEquals(listOf<HealthState?>(HealthState.UNKNOWN, HealthState.HEALTHY), hits(), "its sibling has health")
    }

    /** A CloudNativePG Backup has no Ready condition; its descriptor reads the failure from its phase, as for its row. */
    @Test
    fun `a hit shows the health the descriptor of its kind gives`() = paletteTest { harness, run ->
        val widget = Fixtures.widgets.groupKind
        val entry = ComfortEntry(widget, "widget", DescriptorOrigin.BUILT_IN, "pack")
        harness.descriptors.publish(ComfortCatalog(listOf(entry), revision = 1))
        harness.descriptors.readings[widget] = ComfortReading(health = HealthState.FAILED)
        harness.sessions.session(harness.lab.id).resources.table(widget, NamespaceScope.Named("default")).value =
            ListState.Ready(Fixtures.widgetTable(Fixtures.widgetRow("blue", namespace = "default").copy(health = HealthVerdict.None)))
        run.type("wd")
        run.runTop()

        run.type("blu")
        assertEquals(HealthState.FAILED, run.viewModel.state.value.rows.filterIsInstance<PaletteRow.Object>().single().health)
    }

    @Test
    fun `plain text finds objects of the list in view and one match opens directly`() = paletteTest { harness, run ->
        assertIs<Preview.Search>(run.type("api-7d9f8")?.preview)
        assertEquals(2, run.viewModel.state.value.rows.filterIsInstance<PaletteRow.Object>().size)

        assertIs<Preview.Search>(run.type("worker")?.preview)
        run.runTop()

        val detail = assertIs<Route.Detail>(harness.navigator.stack.value.top)
        assertEquals(ObjectRef(GroupKind.POD, "default", "worker-55c6-ql8vp"), detail.ref)
        assertEquals(PaletteEffect.Close, run.effects.single())
    }

    @Test
    fun `recent lines come back and can be pinned`() = paletteTest { harness, run ->
        run.type("deploy")
        run.runTop()
        run.type("")
        val recent = run.viewModel.state.value.rows.filterIsInstance<PaletteRow.Recent>().single()
        assertEquals("deploy", recent.input)

        run.viewModel.onIntent(PaletteIntent.Pin("deploy", pinned = true))

        assertEquals(listOf("deploy"), run.viewModel.state.value.rows.filterIsInstance<PaletteRow.Pin>().map { it.input })
        assertTrue(run.viewModel.state.value.rows.none { it is PaletteRow.Recent })
        assertEquals(listOf("deploy"), harness.navigation.favouriteList(harness.lab.id, HistoryType.COMMAND).value)
    }

    @Test
    fun `ns alone asks the shell for the namespace picker`() = paletteTest { _, run ->
        assertEquals(Preview.OpenPicker(ContextSlot.NAMESPACE), run.type("ns")?.preview)
        run.runTop()
        assertEquals(listOf<PaletteEffect>(PaletteEffect.OpenPicker(ContextSlot.NAMESPACE)), run.effects)
    }

    @Test
    fun `a new opening starts from its prefill and a restored one keeps the typed line`() = paletteTest { _, run ->
        run.viewModel.onIntent(PaletteIntent.Open(requestId = 1, prefill = "/"))
        assertEquals("/", run.viewModel.state.value.input)
        run.type("/crash")
        run.viewModel.onIntent(PaletteIntent.Open(requestId = 1, prefill = "/"))
        assertEquals("/crash", run.viewModel.state.value.input)
        run.viewModel.onIntent(PaletteIntent.Open(requestId = 2, prefill = ""))
        assertEquals("", run.viewModel.state.value.input)
    }

    @Test
    fun `the typed line and its caret survive process death`() {
        val saved = SavedStateHandle()
        runTest(UnconfinedTestDispatcher()) {
            PaletteHarness().viewModel(backgroundScope, saved).onIntent(PaletteIntent.Type("deploy kube @PRD", caret = 11))
        }
        runTest(UnconfinedTestDispatcher()) {
            val restored = PaletteHarness().viewModel(backgroundScope, SavedStateHandle(saved.keys().associateWith { saved.get<Any?>(it) }))
            backgroundScope.launch { restored.state.collect {} }
            assertEquals("deploy kube @PRD", restored.state.value.input)
            assertEquals(11, restored.state.value.caret)
        }
    }

    // Completion (spec, "Command palette", "Completion"): a tap acts, a completion fills the line and stays open.

    private fun Run.rows(): List<PaletteRow> = viewModel.state.value.rows

    private inline fun <reified T : PaletteRow> Run.row(predicate: (T) -> Boolean = { true }): T =
        rows().filterIsInstance<T>().first(predicate)

    private fun Run.namespaceRows(): List<String> = rows().filterIsInstance<PaletteRow.Namespace>().map { it.name }

    @Test
    fun `the owner's flow - dep then complete deployments then kub then tap kube-system`() = paletteTest { harness, run ->
        run.type("dep")
        run.viewModel.onIntent(PaletteIntent.Complete(run.row<PaletteRow.Kind> { it.kind == GroupKind.DEPLOYMENT }))

        assertEquals("deployments ", run.viewModel.state.value.input)
        assertEquals(12, run.viewModel.state.value.caret)
        assertEquals(listOf("default", "kube-public", "kube-system", "shop"), run.namespaceRows())
        assertTrue(run.rows().any { it is PaletteRow.AllNamespaces } && run.rows().any { it is PaletteRow.NamespacePicker })
        assertEquals(Preview.GoTo(GroupKind.DEPLOYMENT, "deployments"), (run.rows().first() as PaletteRow.Command).preview)
        assertTrue(run.effects.isEmpty(), "completing keeps the palette open")

        run.type("deployments kub")
        assertEquals(listOf("kube-public", "kube-system"), run.namespaceRows())
        run.viewModel.onIntent(PaletteIntent.Run(run.row<PaletteRow.Namespace> { it.name == "kube-system" }))

        assertEquals(GroupKind.DEPLOYMENT, harness.kind())
        assertEquals(NamespaceScope.Named("kube-system"), harness.navigation.state(harness.lab.id).value.namespace)
        assertEquals(listOf<PaletteEffect>(PaletteEffect.Close), run.effects)
        assertEquals(listOf("deployments kube-system"), harness.navigation.recentList(harness.lab.id, HistoryType.COMMAND).value)
    }

    @Test
    fun `the top hit runs the best listed namespace so Enter on a partial word goes there`() = paletteTest { harness, run ->
        harness.navigation.recentList(harness.lab.id, HistoryType.NAMESPACE).value = listOf("kube-system")
        val top = run.type("deploy kub")

        assertEquals("deploy kube-system", top?.input)
        assertEquals(NamespaceScope.Named("kube-system"), assertIs<Preview.GoTo>(top?.preview).namespace)
        assertEquals("e-system", run.viewModel.state.value.ghost)

        run.runTop()
        assertEquals(NamespaceScope.Named("kube-system"), harness.navigation.state(harness.lab.id).value.namespace)
    }

    @Test
    fun `Tab takes the best match and after a complete kind only adds the space`() = paletteTest { _, run ->
        run.type("dep")
        run.viewModel.onIntent(PaletteIntent.Complete())
        assertEquals("deployments ", run.viewModel.state.value.input)

        run.type("deploy")
        run.viewModel.onIntent(PaletteIntent.Complete())
        assertEquals("deploy ", run.viewModel.state.value.input)

        run.type("deploy kube-s")
        run.viewModel.onIntent(PaletteIntent.Complete())
        assertEquals("deploy kube-system ", run.viewModel.state.value.input)
        assertIs<PaletteRow.Grammar>(run.rows()[1], "after the namespace, the parts that may follow")

        // Nothing typed in the slot: nothing to take.
        run.viewModel.onIntent(PaletteIntent.Complete())
        assertEquals("deploy kube-system ", run.viewModel.state.value.input)
        assertTrue(run.effects.isEmpty())
    }

    @Test
    fun `a kind row runs on tap and completes on long-press`() = paletteTest { harness, run ->
        run.type("dep")
        val kind = run.row<PaletteRow.Kind> { it.kind == GroupKind.DEPLOYMENT }
        run.viewModel.onIntent(PaletteIntent.Complete(kind))
        assertEquals("deployments ", run.viewModel.state.value.input)
        assertEquals(null, harness.kind(), "completing changes nothing on the cluster")

        run.type("dep")
        run.viewModel.onIntent(PaletteIntent.Run(run.row<PaletteRow.Kind> { it.kind == GroupKind.DEPLOYMENT }))
        assertEquals(GroupKind.DEPLOYMENT, harness.kind())
        val list = Route.ResourceList(harness.lab.id, GroupKind.DEPLOYMENT, NamespaceScope.Named("default"))
        assertEquals(list, harness.navigator.stack.value.top)
        assertEquals(listOf<PaletteEffect>(PaletteEffect.Close), run.effects)
    }

    @Test
    fun `a namespace row completes on long-press and keeps the rest of the line`() = paletteTest { _, run ->
        run.viewModel.onIntent(PaletteIntent.Type("po kub @PRD", caret = 6))
        assertEquals(listOf("kube-system"), run.namespaceRows(), "namespaces of the cluster the line names")

        run.viewModel.onIntent(PaletteIntent.Complete(run.row<PaletteRow.Namespace>()))
        assertEquals("po kube-system @PRD", run.viewModel.state.value.input)
        assertEquals(15, run.viewModel.state.value.caret)
        assertTrue(run.effects.isEmpty())
    }

    @Test
    fun `all namespaces is offered and runs as -A`() = paletteTest { harness, run ->
        run.type("deploy ")
        run.viewModel.onIntent(PaletteIntent.Complete(run.row<PaletteRow.AllNamespaces>()))
        assertEquals("deploy -A ", run.viewModel.state.value.input)

        run.type("deploy ")
        run.viewModel.onIntent(PaletteIntent.Run(run.row<PaletteRow.AllNamespaces>()))
        assertEquals(NamespaceScope.All, harness.navigation.state(harness.lab.id).value.namespace)
    }

    @Test
    fun `a cluster row completes the context on long-press and switches on tap`() = paletteTest { harness, run ->
        run.type("po @pr")
        val prod = run.row<PaletteRow.Cluster>()
        assertEquals("PRD", prod.cluster.code)
        assertEquals("od-eu-1", run.viewModel.state.value.ghost)

        run.viewModel.onIntent(PaletteIntent.Complete(prod))
        assertEquals("po @prod-eu-1 ", run.viewModel.state.value.input)
        assertEquals(listOf("kube-system", "prod-apps"), run.namespaceRows(), "the next slot lists that cluster's namespaces")

        run.type("po @pr")
        run.viewModel.onIntent(PaletteIntent.Run(run.row<PaletteRow.Cluster>()))
        assertEquals(harness.prod.id, harness.navigation.selection.value.active)
        assertEquals(GroupKind.POD, harness.navigation.state(harness.prod.id).value.kind)
    }

    @Test
    fun `a lone at sign shows the clusters and no line that is not a command yet`() = paletteTest { _, run ->
        run.type("po kube-system @")
        assertTrue(run.rows().none { it is PaletteRow.Command })
        assertEquals(listOf("homelab", "prod-eu-1"), run.rows().filterIsInstance<PaletteRow.Cluster>().map { it.cluster.name })

        // A finished mistake still says so.
        assertIs<Preview.Invalid>(run.type("po kube-system kube-public")?.preview)
    }

    @Test
    fun `a grammar row inserts its token on tap as on long-press`() = paletteTest { _, run ->
        run.type("po kube-system ")
        run.viewModel.onIntent(PaletteIntent.Run(run.row<PaletteRow.Grammar> { it.part == GrammarPart.CONTEXT }))
        assertEquals("po kube-system @", run.viewModel.state.value.input)
        assertTrue(run.rows().any { it is PaletteRow.Cluster }, "the context slot lists the clusters")

        run.type("po kube-system ")
        run.viewModel.onIntent(PaletteIntent.Complete(run.row<PaletteRow.Grammar> { it.part == GrammarPart.SELECTOR }))
        assertEquals("po kube-system -l ", run.viewModel.state.value.input)
        assertTrue(run.effects.isEmpty())
    }

    @Test
    fun `a recent line runs on tap and is put into the line to edit on long-press`() = paletteTest { harness, run ->
        harness.navigation.recentList(harness.lab.id, HistoryType.COMMAND).value = listOf("deploy shop")
        run.type("")
        val recent = run.row<PaletteRow.Recent>()

        run.viewModel.onIntent(PaletteIntent.Complete(recent))
        assertEquals("deploy shop ", run.viewModel.state.value.input)
        assertTrue(run.effects.isEmpty())

        run.type("")
        run.viewModel.onIntent(PaletteIntent.Run(run.row<PaletteRow.Recent>()))
        assertEquals(NamespaceScope.Named("shop"), harness.navigation.state(harness.lab.id).value.namespace)
    }

    @Test
    fun `the namespace picker row goes to the kind and opens the full picker`() = paletteTest { harness, run ->
        run.type("deploy zz")
        run.viewModel.onIntent(PaletteIntent.Run(run.row<PaletteRow.NamespacePicker>()))

        assertEquals(GroupKind.DEPLOYMENT, harness.kind())
        assertEquals(listOf<PaletteEffect>(PaletteEffect.OpenPicker(ContextSlot.NAMESPACE)), run.effects)
    }

    @Test
    fun `without list permission typed names still run and remembered ones are offered with a notice`() {
        val harness = PaletteHarness()
        harness.namespaces(harness.lab).value = ListState.Forbidden(KubeFailure.Forbidden(AccessQuery("list", "", "namespaces"), null))
        harness.navigation.recentList(harness.lab.id, HistoryType.NAMESPACE).value = listOf("team-a")
        paletteTest(harness) { _, run ->
            run.type("deploy ")
            assertEquals(PaletteNotice.FORBIDDEN, run.viewModel.state.value.notice)
            assertEquals(listOf("team-a", "default"), run.namespaceRows())

            // A partial word is never swapped for a remembered name: the list is not the cluster's.
            val top = run.type("deploy team")
            assertEquals("deploy team", top?.input)
            assertEquals("-a", run.viewModel.state.value.ghost)

            run.type("deploy my-namespace")
            run.runTop()
            assertEquals(NamespaceScope.Named("my-namespace"), harness.navigation.state(harness.lab.id).value.namespace)
        }
    }

    @Test
    fun `an unreachable cluster gets the same fallback and its own notice`() {
        val harness = PaletteHarness()
        harness.namespaces(harness.lab).value = ListState.Failed(KubeFailure.Unreachable("offline"))
        paletteTest(harness) { _, run ->
            run.type("deploy ")
            assertEquals(PaletteNotice.UNAVAILABLE, run.viewModel.state.value.notice)
            assertEquals(listOf("default"), run.namespaceRows())
        }
    }

    @Test
    fun `the loading notice waits before it shows and leaves when the list arrives`() {
        val harness = PaletteHarness()
        harness.namespaces(harness.lab).value = ListState.Syncing()
        paletteTest(harness) { _, run ->
            run.type("deploy ")
            assertEquals(null, run.viewModel.state.value.notice)
            assertEquals(listOf("default"), run.namespaceRows(), "remembered names show at once")

            advanceTimeBy(PaletteViewModel.LOADING_NOTICE_DELAY_MILLIS - 1)
            assertEquals(null, run.viewModel.state.value.notice)
            advanceTimeBy(2)
            assertEquals(PaletteNotice.LOADING, run.viewModel.state.value.notice)

            harness.namespaces(harness.lab).value = ListState.Ready(Fixtures.namespaceTable("default", "shop"))
            assertEquals(null, run.viewModel.state.value.notice)
            assertEquals(listOf("default", "shop"), run.namespaceRows())
        }
    }

    @Test
    fun `verbs get no namespace suggestions`() = paletteTest { harness, run ->
        listOf("logs ", "scale ", "delete ", "yaml ").forEach { line ->
            run.type(line)
            assertTrue(run.rows().none { it is PaletteRow.Namespace || it is PaletteRow.AllNamespaces }, line)
        }
        assertTrue(harness.sessions.session(harness.lab.id).resources.watchRequests.none { it.kind == GroupKind.NAMESPACE })
    }
}
