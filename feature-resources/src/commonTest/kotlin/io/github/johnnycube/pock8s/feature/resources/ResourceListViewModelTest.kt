package io.github.johnnycube.pock8s.feature.resources

import io.github.johnnycube.pock8s.domain.action.StandardAction
import io.github.johnnycube.pock8s.domain.guard.Confirmation
import io.github.johnnycube.pock8s.domain.guard.Friction
import io.github.johnnycube.pock8s.domain.guard.StandardChange
import io.github.johnnycube.pock8s.domain.model.DetailTab
import io.github.johnnycube.pock8s.domain.model.Field
import io.github.johnnycube.pock8s.domain.model.FieldNode
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.GroupVersionKind
import io.github.johnnycube.pock8s.domain.model.IdentityId
import io.github.johnnycube.pock8s.domain.model.KindCatalog
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.LabelSelector
import io.github.johnnycube.pock8s.domain.model.ListFilter
import io.github.johnnycube.pock8s.domain.model.ListState
import io.github.johnnycube.pock8s.domain.model.LocalNetworkPermission
import io.github.johnnycube.pock8s.domain.model.LogTarget
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.model.ObjectDetail
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.ObjectState
import io.github.johnnycube.pock8s.domain.model.QuickFilter
import io.github.johnnycube.pock8s.domain.model.ResourceType
import io.github.johnnycube.pock8s.domain.model.SelectorProblem
import io.github.johnnycube.pock8s.domain.model.Selectors
import io.github.johnnycube.pock8s.domain.model.ServerOrigin
import io.github.johnnycube.pock8s.domain.model.ServerScheme
import io.github.johnnycube.pock8s.domain.model.SortKey
import io.github.johnnycube.pock8s.domain.model.SortOrder
import io.github.johnnycube.pock8s.domain.model.ValueProblem
import io.github.johnnycube.pock8s.domain.rbac.AccessAnswer
import io.github.johnnycube.pock8s.domain.rbac.AccessQuery
import io.github.johnnycube.pock8s.domain.rbac.AccessRules
import io.github.johnnycube.pock8s.domain.rbac.AccessSubject
import io.github.johnnycube.pock8s.domain.rbac.ActionPermissions
import io.github.johnnycube.pock8s.domain.rbac.MissingPermission
import io.github.johnnycube.pock8s.domain.rbac.ResourceRule
import io.github.johnnycube.pock8s.domain.status.HealthState
import io.github.johnnycube.pock8s.domain.testing.AccessRoles
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.testing.actAs
import io.github.johnnycube.pock8s.navigation.DrillStack
import io.github.johnnycube.pock8s.navigation.Route
import io.github.johnnycube.pock8s.ui.action.ActionEvent
import io.github.johnnycube.pock8s.ui.action.ActionNotice
import io.github.johnnycube.pock8s.ui.action.ActionStep
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

@OptIn(ExperimentalCoroutinesApi::class)
class ResourceListViewModelTest {
    private val dispatcher = UnconfinedTestDispatcher()
    private val harness = ListHarness()

    @BeforeTest
    fun setUp() = Dispatchers.setMain(dispatcher)

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    private fun TestScope.listOf(kind: GroupKind = GroupKind.POD, args: ResourceListArgs? = null): ResourceListViewModel {
        val viewModel = if (args == null) {
            harness.viewModel(kind, computation = dispatcher)
        } else {
            harness.viewModel(
                computation = dispatcher,
                args = args,
            )
        }
        backgroundScope.launch(dispatcher) { viewModel.state.collect {} }
        return viewModel
    }

    @Test
    fun syncingFirstThenRows() = runTest(dispatcher) {
        val viewModel = listOf()
        assertEquals(ListContent.Syncing, viewModel.state.value.content)

        harness.table(GroupKind.POD).value = ListState.Ready(Fixtures.podTable(Fixtures.podRow("api-1"), Fixtures.podRow("web-1")))

        val state = viewModel.state.value
        assertEquals(ListContent.Rows, state.content)
        assertEquals(listOf("api-1", "web-1"), state.rows.map { it.ref.name })
        assertEquals("pods", state.kindLabel)
    }

    /**
     * PodMetrics, which the server lists but does not watch, is a list that is listed at an interval and says so, never
     * "Reconnecting" or unreachable; Refresh lists it again at once.
     */
    @Test
    fun aKindThatCannotBeWatchedSaysSoAndRefreshes() = runTest(dispatcher) {
        harness.session.discovery.ready(KindCatalog(Fixtures.catalog.types + POD_METRICS))
        val viewModel = listOf(POD_METRICS.groupKind)
        harness.table(POD_METRICS.groupKind).value = ListState.Ready(Fixtures.podTable(Fixtures.podRow("api-1")), refreshEvery = 30.seconds)

        val state = viewModel.state.value
        assertEquals(ListContent.Rows, state.content)
        assertEquals(30.seconds, state.refreshEvery)
        assertNull(state.activity, "nothing runs and nothing reconnects")
        viewModel.onIntent(ListIntent.Refresh)
        assertEquals(1, harness.session.resources.refreshRequests.size)
        assertEquals(POD_METRICS.groupKind, harness.session.resources.refreshRequests.single().kind)

        // While the refresh runs, and while the cluster cannot be reached, the note stays: no jump of the rows.
        harness.table(POD_METRICS.groupKind).value = ListState.Syncing(Fixtures.podTable(Fixtures.podRow("api-1")))
        assertEquals(30.seconds, viewModel.state.value.refreshEvery)
        harness.table(POD_METRICS.groupKind).value =
            ListState.Unreachable(Fixtures.podTable(Fixtures.podRow("api-1")), Instant.fromEpochSeconds(0), KubeFailure.Unreachable())
        assertEquals(30.seconds, viewModel.state.value.refreshEvery)

        // A watched list has no note.
        harness.table(POD_METRICS.groupKind).value = ListState.Ready(Fixtures.podTable(Fixtures.podRow("api-1")))
        assertNull(viewModel.state.value.refreshEvery)
    }

    /** A 405 is a failed list in its own words: no reconnecting, no "cannot be reached". */
    @Test
    fun aVerbTheServerDoesNotAllowIsAFailureNotAnOutage() = runTest(dispatcher) {
        harness.session.discovery.ready(KindCatalog(Fixtures.catalog.types + POD_METRICS))
        val viewModel = listOf(POD_METRICS.groupKind)
        val refused = KubeFailure.NotAllowed("watch", "PodMetrics", "watch is not supported on resources of kind pods.metrics.k8s.io")
        harness.table(POD_METRICS.groupKind).value = ListState.Failed(refused)

        val state = viewModel.state.value
        assertEquals(ListContent.Failed(refused), state.content)
        assertNull(state.activity)
        assertNull(state.refreshEvery)
        // Retry collects the list again, which lists a failed one again.
        val before = harness.session.resources.watchRequests.size
        viewModel.onIntent(ListIntent.Retry)
        assertTrue(harness.session.resources.watchRequests.size > before)
    }

    /**
     * Seen on a weak connection: the first list of PodMetrics failed, and Retry must list it again at once, not wait
     * for the interval. The refresh comes from the list collected anew, so the restart of the old one cannot drop it.
     */
    @Test
    fun retryOfAListThatCouldNotBeReachedListsItAgainAtOnce() = runTest(dispatcher) {
        harness.session.discovery.ready(KindCatalog(Fixtures.catalog.types + POD_METRICS))
        val viewModel = listOf(POD_METRICS.groupKind)
        harness.table(POD_METRICS.groupKind).value = ListState.Unreachable(null, Instant.fromEpochSeconds(0), KubeFailure.Unreachable())
        assertEquals(ListContent.UnreachableNoData(KubeFailure.Unreachable()), viewModel.state.value.content)
        // The first collection sends no refresh: the port lists a list when it starts.
        assertEquals(0, harness.session.resources.refreshRequests.size)
        val watches = harness.session.resources.watchRequests.size

        viewModel.onIntent(ListIntent.Retry)
        assertEquals(POD_METRICS.groupKind, harness.session.resources.refreshRequests.single().kind)
        assertTrue(harness.session.resources.refreshAfterWatches.single() > watches, "sent by the list collected anew")
    }

    /** The list reflects a change on the cluster as soon as the port emits it, with no delay of its own. */
    @Test
    fun listReflectsAChangeOnTheClusterWithoutDelay() = runTest(dispatcher) {
        val viewModel = listOf()
        val table = harness.table(GroupKind.POD)
        table.value = ListState.Ready(Fixtures.podTable(Fixtures.podRow("api-1", reason = "Running")))
        val before = testScheduler.currentTime

        table.value = ListState.Ready(
            Fixtures.podTable(Fixtures.podRow("api-1", state = HealthState.FAILED, reason = "CrashLoopBackOff"), Fixtures.podRow("api-2")),
        )

        val rows = viewModel.state.value.rows
        assertEquals(listOf("api-1", "api-2"), rows.map { it.ref.name })
        assertEquals(HealthState.FAILED, rows.first().health)
        assertEquals("CrashLoopBackOff", rows.first().reason)
        assertEquals(before, testScheduler.currentTime, "no virtual time may pass between the event and the state")
    }

    @Test
    fun emptyAndFilteredEmptyAreDistinct() = runTest(dispatcher) {
        val viewModel = listOf()
        harness.table(GroupKind.POD).value = ListState.Ready(Fixtures.podTable())
        assertEquals(ListContent.Empty, viewModel.state.value.content)

        harness.table(GroupKind.POD).value = ListState.Ready(Fixtures.podTable(Fixtures.podRow("api-1"), Fixtures.podRow("web-1")))
        viewModel.onIntent(ListIntent.FilterChanged("nothing-matches"))

        val state = viewModel.state.value
        assertEquals(ListContent.FilteredEmpty, state.content)
        assertEquals(2, state.hiddenByFilter)
    }

    @Test
    fun forbiddenNamesTheMissingPermission() = runTest(dispatcher) {
        val viewModel = listOf()
        val failure = KubeFailure.Forbidden(AccessQuery("list", "", "pods"), "shop")
        harness.table(GroupKind.POD).value = ListState.Forbidden(failure)

        assertEquals(ListContent.Forbidden(failure), viewModel.state.value.content)
        assertTrue(viewModel.state.value.rows.isEmpty())
        assertNull(failure.query.asKubectl("shop", failure.subject), "the server has not said who the credential is: no command")
    }

    /** The command next to a 403 is for the cluster admin, so it asks for the subject the list was denied to. */
    @Test
    fun aForbiddenListSaysWhomItWasDeniedToForTheCommandToCopy() = runTest(dispatcher) {
        harness.session.access.subject = Fixtures.ada
        val viewModel = listOf()
        harness.table(GroupKind.POD).value = ListState.Forbidden(KubeFailure.Forbidden(AccessQuery("list", "", "pods"), "shop"))

        val failure = assertIs<ListContent.Forbidden>(viewModel.state.value.content).failure
        assertEquals(Fixtures.ada, failure.subject)
        assertEquals(
            "kubectl auth can-i list pods -n shop --as=ada@example.com --as-group=platform",
            failure.query.asKubectl(failure.namespace, failure.subject),
        )

        // A subject that is not a plain word gets the permission and no command, like every other word of the cluster.
        harness.session.access.subject = Fixtures.ada.copy(username = "ada; id")
        harness.table(GroupKind.POD).value = ListState.Forbidden(KubeFailure.Forbidden(AccessQuery("get", "", "pods"), "shop"))
        val hostile = assertIs<ListContent.Forbidden>(viewModel.state.value.content).failure
        assertEquals("ada; id", hostile.subject?.username)
        assertNull(hostile.query.asKubectl(hostile.namespace, hostile.subject))
    }

    @Test
    fun unreachableKeepsTheLastRowsWithTheirAge() = runTest(dispatcher) {
        val viewModel = listOf()
        val table = harness.table(GroupKind.POD)
        table.value = ListState.Ready(Fixtures.podTable(Fixtures.podRow("api-1")))
        harness.time.advanceBy(3.minutes)

        table.value = ListState.Failed(KubeFailure.Unreachable("no route to host"))

        val state = viewModel.state.value
        val phase = assertIs<ListPhase.Unreachable>(state.phase)
        assertEquals(harness.time.now(), phase.since)
        assertEquals(ListContent.Rows, state.content)
        assertEquals(listOf("api-1"), state.rows.map { it.ref.name })
    }

    @Test
    fun unreachableWithoutDataIsItsOwnState() = runTest(dispatcher) {
        val viewModel = listOf()
        harness.table(GroupKind.POD).value = ListState.Failed(KubeFailure.Timeout)

        assertEquals(ListContent.UnreachableNoData(KubeFailure.Timeout), viewModel.state.value.content)
    }

    @Test
    fun failedIsNotEmpty() = runTest(dispatcher) {
        val viewModel = listOf()
        harness.table(GroupKind.POD).value = ListState.Failed(KubeFailure.Server(500, "etcd timeout"))

        assertEquals(ListContent.Failed(KubeFailure.Server(500, "etcd timeout")), viewModel.state.value.content)
    }

    @Test
    fun relistKeepsRowsOnScreenWhileSyncing() = runTest(dispatcher) {
        val viewModel = listOf()
        val table = harness.table(GroupKind.POD)
        table.value = ListState.Ready(Fixtures.podTable(Fixtures.podRow("api-1")))

        table.value = ListState.Syncing()

        val state = viewModel.state.value
        assertTrue(state.refreshing)
        assertEquals(ListContent.Rows, state.content)
    }

    @Test
    fun textFilterIsSavedPerKindAndInverts() = runTest(dispatcher) {
        val viewModel = listOf()
        harness.table(GroupKind.POD).value = ListState.Ready(Fixtures.podTable(Fixtures.podRow("api-1"), Fixtures.podRow("web-1")))

        viewModel.onIntent(ListIntent.FilterChanged("api"))
        assertEquals(listOf("api-1"), viewModel.state.value.rows.map { it.ref.name })
        assertEquals(ListFilter.Text("api"), harness.store.prefsOf(harness.cluster, GroupKind.POD).value.text)

        viewModel.onIntent(ListIntent.FilterChanged("!api"))
        assertEquals(listOf("web-1"), viewModel.state.value.rows.map { it.ref.name })
        assertTrue(viewModel.state.value.filter.inverse)

        viewModel.onIntent(ListIntent.RemoveTextFilter)
        assertEquals(2, viewModel.state.value.rows.size)
        assertEquals("", viewModel.state.value.filter.draft)
    }

    private val unfiltered = Route.ResourceList(harness.cluster, GroupKind.POD, ListHarness.shop)

    /** `-l` typed in the filter field becomes the list's label filter, pushed as a tapped label is. */
    @Test
    fun aTypedSelectorFiltersTheListAsATappedLabelDoes() = runTest(dispatcher) {
        harness.navigator.reset(unfiltered)
        val viewModel = listOf(args = ResourceListArgs.of(unfiltered))
        harness.table(GroupKind.POD).value = ListState.Ready(Fixtures.podTable(Fixtures.podRow("api-1"), Fixtures.podRow("web-1")))

        viewModel.onIntent(ListIntent.FilterChanged("-l app=api"))
        assertEquals(2, viewModel.state.value.rows.size, "a selector draft is not a text filter")
        assertTrue(viewModel.state.value.filter.draftHasSelector)

        viewModel.onIntent(ListIntent.FilterSubmitted)

        val filtered = unfiltered.copy(labelFilter = LabelSelector.of("app=api"))
        assertEquals(DrillStack(unfiltered, listOf(filtered)), harness.navigator.stack.value)
        assertEquals(listOf(Selectors.None), harness.session.resources.watchRequests.map { it.selectors }, "this list's watch is unchanged")

        val shown = listOf(args = ResourceListArgs.of(filtered))
        assertEquals(Selectors(labels = "app=api"), harness.session.resources.watchRequests.last().selectors)
        assertEquals(LabelSelector.of("app=api"), shown.state.value.filter.labelFilter)

        shown.onIntent(ListIntent.RemoveLabelFilter)
        assertEquals(DrillStack(unfiltered), harness.navigator.stack.value, "its chip goes back to the list it was pushed onto")
    }

    /** The `-l` part becomes the chip and the rest stays as the text filter, wherever `-l` stands in the line. */
    @Test
    fun aSelectorAndFreeTextSplit() = runTest(dispatcher) {
        harness.navigator.reset(unfiltered)
        val viewModel = listOf(args = ResourceListArgs.of(unfiltered))

        viewModel.onIntent(ListIntent.FilterChanged("!canary -l env in (prod, staging),tier=web"))
        viewModel.onIntent(ListIntent.FilterSubmitted)

        val selector = LabelSelector.of("env in (prod,staging),tier=web")
        assertEquals(unfiltered.copy(labelFilter = selector), harness.navigator.stack.value.top)
        assertEquals(ListFilter.Text("canary", inverse = true), harness.store.prefsOf(harness.cluster, GroupKind.POD).value.text)
        assertEquals("!canary", viewModel.state.value.filter.draft)
    }

    /** An invalid selector stays in the field with the reason and is never sent; the next edit clears the reason. */
    @Test
    fun anInvalidSelectorIsShownWithItsReasonAndNeverSent() = runTest(dispatcher) {
        harness.navigator.reset(unfiltered)
        val viewModel = listOf(args = ResourceListArgs.of(unfiltered))

        viewModel.onIntent(ListIntent.FilterChanged("-l app=-api crash"))
        viewModel.onIntent(ListIntent.FilterSubmitted)

        val filter = viewModel.state.value.filter
        assertEquals(SelectorProblem.InvalidValue("-api", ValueProblem.CHARACTERS), filter.selectorProblem)
        assertEquals("-l app=-api crash", filter.draft, "the line stays to be corrected")
        assertEquals(DrillStack(unfiltered), harness.navigator.stack.value)
        assertEquals(listOf(Selectors.None), harness.session.resources.watchRequests.map { it.selectors })
        assertNull(harness.store.prefsOf(harness.cluster, GroupKind.POD).value.text, "the text waits for the selector")

        viewModel.onIntent(ListIntent.FilterChanged("-l app=api crash"))
        assertNull(viewModel.state.value.filter.selectorProblem)

        viewModel.onIntent(ListIntent.FilterChanged("-l"))
        viewModel.onIntent(ListIntent.FilterSubmitted)
        assertEquals(SelectorProblem.Empty, viewModel.state.value.filter.selectorProblem)
    }

    /**
     * The palette's `/text` on this list replaces the text the route came with and what the field shows; the field's
     * own edits, even one that saves no text, stay as typed, and the list and its stack stay.
     */
    @Test
    fun aTextFromThePaletteReplacesTheFieldsText() = runTest(dispatcher) {
        val fromPalette = unfiltered.copy(filter = ListFilter.Text("web"))
        harness.navigator.reset(fromPalette)
        val viewModel = listOf(args = ResourceListArgs.of(fromPalette))
        harness.table(GroupKind.POD).value = ListState.Ready(Fixtures.podTable(Fixtures.podRow("api-1"), Fixtures.podRow("web-1")))
        assertEquals(listOf("web-1"), viewModel.state.value.rows.map { it.ref.name })

        harness.paletteText(ListFilter.Text("api"))

        assertEquals(listOf("api-1"), viewModel.state.value.rows.map { it.ref.name })
        assertEquals("api", viewModel.state.value.filter.draft)

        viewModel.onIntent(ListIntent.FilterChanged("!"))
        assertEquals("!", viewModel.state.value.filter.draft, "the field's own edit saved no text and stays as typed")
        viewModel.onIntent(ListIntent.FilterChanged("!api"))
        assertEquals(listOf("web-1"), viewModel.state.value.rows.map { it.ref.name })

        harness.paletteText(ListFilter.Text("web-1", inverse = true))

        assertEquals("!web-1", viewModel.state.value.filter.draft)
        assertEquals(listOf("api-1"), viewModel.state.value.rows.map { it.ref.name })
        assertEquals(fromPalette, harness.navigator.stack.value.top, "the list and its stack stay")
    }

    /**
     * The field's own saves run one at a time, in the order typed, so a slow store ends with the last text typed;
     * nothing the store shows back while they run changes the field.
     */
    @Test
    fun ownSavesRunInOrderAndTheLastTextTypedIsStored() = runTest(dispatcher) {
        val prefs = harness.store.prefsOf(harness.cluster, GroupKind.POD)
        val viewModel = listOf()
        harness.holdSaves = true

        listOf("a", "ab", "a").forEach { viewModel.onIntent(ListIntent.FilterChanged(it)) }

        assertEquals(1, harness.heldSaveCount, "one save at a time")
        while (harness.heldSaveCount > 0) {
            harness.releaseSave(harness.heldSaveCount - 1) // the newest first, as a store that finishes out of order
            assertEquals("a", viewModel.state.value.filter.draft, "after ${prefs.value.text} was stored")
            assertTrue(harness.heldSaveCount <= 1)
        }
        assertEquals(ListFilter.Text("a"), prefs.value.text)
    }

    /** A palette text while the field's saves still wait replaces the draft at once and is what the store ends with. */
    @Test
    fun aTextFromThePaletteOutlastsOwnSavesStillWaiting() = runTest(dispatcher) {
        val prefs = harness.store.prefsOf(harness.cluster, GroupKind.POD)
        val viewModel = listOf()
        harness.holdSaves = true
        viewModel.onIntent(ListIntent.FilterChanged("a"))
        viewModel.onIntent(ListIntent.FilterChanged("ab"))

        harness.paletteText(ListFilter.Text("b"))

        assertEquals("b", viewModel.state.value.filter.draft)
        while (harness.heldSaveCount > 0) {
            harness.releaseSave(harness.heldSaveCount - 1) // the newest first, as a store that finishes out of order
            assertEquals("b", viewModel.state.value.filter.draft)
        }
        assertEquals(ListFilter.Text("b"), prefs.value.text)
    }

    /** A recreated list, or one after process death, reads the text filter from the store. */
    @Test
    fun aRecreatedListReadsTheStoredText() = runTest(dispatcher) {
        harness.table(GroupKind.POD).value = ListState.Ready(Fixtures.podTable(Fixtures.podRow("api-1"), Fixtures.podRow("web-1")))
        listOf().onIntent(ListIntent.FilterChanged("!api"))
        harness.paletteText(ListFilter.Text("web"), GroupKind.DEPLOYMENT)

        val recreated = listOf()

        assertEquals("!api", recreated.state.value.filter.draft)
        assertEquals(listOf("web-1"), recreated.state.value.rows.map { it.ref.name })
    }

    /** A list has one label filter: a typed one replaces a tapped one, and one Back still returns to the list unfiltered. */
    @Test
    fun aTypedSelectorReplacesATappedOne() = runTest(dispatcher) {
        val tapped = unfiltered.copy(labelFilter = LabelSelector.of("team=shop"))
        harness.navigator.reset(unfiltered)
        harness.navigator.drill(tapped)
        val viewModel = listOf(args = ResourceListArgs.of(tapped))

        viewModel.onIntent(ListIntent.FilterChanged("-l tier=web"))
        viewModel.onIntent(ListIntent.FilterSubmitted)

        val retyped = unfiltered.copy(labelFilter = LabelSelector.of("tier=web"))
        assertEquals(DrillStack(unfiltered, listOf(retyped)), harness.navigator.stack.value)
        harness.navigator.back()
        assertEquals(DrillStack(unfiltered), harness.navigator.stack.value)
    }

    @Test
    fun drillSelectorAndLabelFilterCombine() = runTest(dispatcher) {
        val args = ResourceListArgs(
            harness.cluster,
            GroupKind.POD,
            ListHarness.shop,
            filter = ListFilter.Label("app=api"),
            labelFilter = LabelSelector.of("tier in (web,cache)"),
        )
        val viewModel = listOf(args = args)

        assertEquals(Selectors(labels = "app=api,tier in (web,cache)"), harness.session.resources.watchRequests.last().selectors)
        assertEquals("app=api", viewModel.state.value.filter.routeSelector)
    }

    /**
     * A label tapped in a detail filters the list it opens; the chip is the way back out besides Back, and both mean the
     * same: the list without the filter, in place.
     */
    @Test
    fun aTappedLabelFiltersOnTheServerAndItsChipGoesBackToTheUnfilteredList() = runTest(dispatcher) {
        val route = Route.ResourceList(harness.cluster, GroupKind.POD, ListHarness.shop, labelFilter = LabelSelector.of("team=shop"))
        harness.navigator.reset(Route.ResourceList(harness.cluster, GroupKind.POD, ListHarness.shop))
        harness.navigator.drill(route)
        val viewModel = listOf(args = ResourceListArgs.of(route))

        assertEquals(Selectors(labels = "team=shop"), harness.session.resources.watchRequests.last().selectors)
        assertEquals(LabelSelector.of("team=shop"), viewModel.state.value.filter.labelFilter)
        assertTrue(viewModel.state.value.filter.active)

        viewModel.onIntent(ListIntent.RemoveLabelFilter)

        assertEquals(DrillStack(route.copy(labelFilter = null)), harness.navigator.stack.value, "the list it was pushed onto, once")
    }

    /** Beside a detail, Back would close the detail; the chip drops the filter where the list is and keeps the detail. */
    @Test
    fun theChipOfAListBesideADetailUnfiltersItInPlace() = runTest(dispatcher) {
        val route = Route.ResourceList(harness.cluster, GroupKind.POD, ListHarness.shop, labelFilter = LabelSelector.of("team=shop"))
        val detail = Route.Detail(harness.cluster, ObjectRef(GroupKind.POD, "shop", "api-1"))
        harness.navigator.reset(route)
        harness.navigator.drill(detail)
        val viewModel = listOf(args = ResourceListArgs.of(route))

        viewModel.onIntent(ListIntent.RemoveLabelFilter)

        assertEquals(DrillStack(route.copy(labelFilter = null), listOf(detail)), harness.navigator.stack.value)
    }

    @Test
    fun quickFilterFailingCountsAndFilters() = runTest(dispatcher) {
        val viewModel = listOf()
        harness.table(GroupKind.POD).value = ListState.Ready(
            Fixtures.podTable(
                Fixtures.podRow("api-1"),
                Fixtures.podRow("api-2", state = HealthState.FAILED, reason = "CrashLoopBackOff"),
                Fixtures.podRow("api-3", state = HealthState.WARNING, reason = "Restarting"),
            ),
        )
        assertEquals(1, viewModel.state.value.filter.failing)
        assertEquals(2, viewModel.state.value.filter.warnings)

        viewModel.onIntent(ListIntent.ToggleQuickFilter(QuickFilter.FAILING))

        assertEquals(listOf("api-2"), viewModel.state.value.rows.map { it.ref.name })
        viewModel.onIntent(ListIntent.ClearFilters)
        assertEquals(3, viewModel.state.value.rows.size)
    }

    /** Regression: the chip said "Warnings 0" above an event of type Warning. */
    @Test
    fun theWarningsOfAListOfEventsAreCountedByTheirType() = runTest(dispatcher) {
        val viewModel = listOf(GroupKind.EVENT)
        assertEquals(setOf(QuickFilter.WARNINGS), viewModel.state.value.filter.offered, "before the first rows")
        harness.table(GroupKind.EVENT).value =
            ListState.Ready(Fixtures.eventTable("pulled" to "Normal", "backoff" to "Warning", "created" to "Normal"))
        assertEquals(1, viewModel.state.value.filter.warnings)
        assertEquals(setOf(QuickFilter.WARNINGS), viewModel.state.value.filter.offered)

        viewModel.onIntent(ListIntent.ToggleQuickFilter(QuickFilter.WARNINGS))
        assertEquals(listOf("backoff"), viewModel.state.value.rows.map { it.ref.name })
    }

    @Test
    fun sortByColumnTogglesDirectionAndIsSaved() = runTest(dispatcher) {
        val viewModel = listOf()
        harness.table(GroupKind.POD).value = ListState.Ready(
            Fixtures.podTable(Fixtures.podRow("a", restarts = 5), Fixtures.podRow("b", restarts = 1), Fixtures.podRow("c", restarts = 9)),
        )

        viewModel.onIntent(ListIntent.SortBy(SortKey.Column("Restarts")))
        assertEquals(listOf("b", "a", "c"), viewModel.state.value.rows.map { it.ref.name })

        viewModel.onIntent(ListIntent.SortBy(SortKey.Column("Restarts")))
        assertEquals(listOf("c", "a", "b"), viewModel.state.value.rows.map { it.ref.name })
        assertEquals(
            SortOrder(SortKey.Column("Restarts"), descending = true),
            harness.store.prefsOf(harness.cluster, GroupKind.POD).value.sort,
        )
    }

    @Test
    fun liveUpdatesWaitWithReorderingWhileAFingerRestsOnTheList() = runTest(dispatcher) {
        val viewModel = listOf()
        val table = harness.table(GroupKind.POD)
        table.value = ListState.Ready(Fixtures.podTable(Fixtures.podRow("a"), Fixtures.podRow("b"), Fixtures.podRow("c")))
        viewModel.onIntent(ListIntent.SortBy(SortKey.Health))
        viewModel.onIntent(ListIntent.HoldOrder(true))

        table.value = ListState.Ready(
            Fixtures.podTable(
                Fixtures.podRow("a"),
                Fixtures.podRow("b"),
                Fixtures.podRow("c", state = HealthState.FAILED),
                Fixtures.podRow("d"),
            ),
        )
        assertEquals(listOf("a", "b", "c", "d"), viewModel.state.value.rows.map { it.ref.name })
        assertEquals(HealthState.FAILED, viewModel.state.value.rows[2].health, "content updates while the order holds")

        viewModel.onIntent(ListIntent.HoldOrder(false))
        assertEquals("c", viewModel.state.value.rows.first().ref.name)
    }

    @Test
    fun drillOnADeploymentOpensItsPods() = runTest(dispatcher) {
        val viewModel = listOf(GroupKind.DEPLOYMENT)
        harness.table(GroupKind.DEPLOYMENT).value = ListState.Ready(ListHarness.deploymentTable(ListHarness.deploymentRow("api")))
        harness.session.resources.obj(Fixtures.deploymentDetail().ref).value = ObjectState.Ready(Fixtures.deploymentDetail())
        assertTrue(viewModel.state.value.drills)

        viewModel.onIntent(ListIntent.Drill(viewModel.state.value.rows.single().key))

        val route = assertIs<Route.ResourceList>(harness.navigator.drilled.single())
        assertEquals(GroupKind.POD, route.kind)
        assertEquals(ListFilter.Label("app=api,tier in (web)"), route.filter)
    }

    @Test
    fun drillOnAPodOpensItsContainers() = runTest(dispatcher) {
        val viewModel = listOf()
        harness.table(GroupKind.POD).value = ListState.Ready(Fixtures.podTable(Fixtures.podRow("api-1")))

        viewModel.onIntent(ListIntent.Drill(viewModel.state.value.rows.single().key))

        val route = assertIs<Route.Detail>(harness.navigator.drilled.single())
        assertEquals(DetailTab.CONTAINERS, route.tab)
    }

    @Test
    fun drillOnANamespaceSwitchesTheNamespaceWithoutAStackEntry() = runTest(dispatcher) {
        val viewModel = listOf(GroupKind.NAMESPACE)
        harness.table(GroupKind.NAMESPACE, NamespaceScope.ClusterWide).value = ListState.Ready(Fixtures.namespaceTable("payments"))

        viewModel.onIntent(ListIntent.Drill(viewModel.state.value.rows.single().key))

        assertEquals(NamespaceScope.Named("payments"), harness.store.state(harness.cluster).value.namespace)
        assertTrue(harness.navigator.drilled.isEmpty())
    }

    @Test
    fun aFailedDrillIsShownNotSwallowed() = runTest(dispatcher) {
        val viewModel = listOf(GroupKind.DEPLOYMENT)
        harness.table(GroupKind.DEPLOYMENT).value = ListState.Ready(ListHarness.deploymentTable(ListHarness.deploymentRow("api")))
        val failure = KubeFailure.Forbidden(AccessQuery("get", "apps", "deployments"), "shop")
        harness.session.resources.obj(Fixtures.deploymentDetail().ref).value = ObjectState.Forbidden(failure)

        viewModel.onIntent(ListIntent.Drill(viewModel.state.value.rows.single().key))

        assertEquals(ListMessage.DrillFailed(failure), viewModel.state.value.message)
        viewModel.onIntent(ListIntent.DismissMessage)
        assertNull(viewModel.state.value.message)
    }

    @Test
    fun leafKindsHaveNoInfoZoneAndCrdsWithScaleDo() = runTest(dispatcher) {
        val configMaps = listOf(GroupKind.CONFIG_MAP)
        harness.table(GroupKind.CONFIG_MAP).value = ListState.Ready(ListHarness.configMapTable("settings"))
        assertFalse(configMaps.state.value.drills)

        val widgets = listOf(Fixtures.widgets.groupKind)
        harness.table(Fixtures.widgets.groupKind).value = ListState.Ready(
            io.github.johnnycube.pock8s.domain.model.ResourceTable(Fixtures.widgets, Fixtures.podColumns, emptyList()),
        )
        assertTrue(widgets.state.value.drills)
    }

    @Test
    fun infoZoneOpensTheDetail() = runTest(dispatcher) {
        val viewModel = listOf()
        harness.table(GroupKind.POD).value = ListState.Ready(Fixtures.podTable(Fixtures.podRow("api-1")))

        viewModel.onIntent(ListIntent.OpenDetail(viewModel.state.value.rows.single().key))

        assertEquals(Route.Detail(harness.cluster, Fixtures.podRow("api-1").ref), harness.navigator.drilled.single())
    }

    @Test
    fun actionSheetListsWritesDisabledWithTheMissingPermission() = runTest(dispatcher) {
        harness.session.access.rules["shop"] = AccessRules(
            listOf(
                ResourceRule(
                    setOf("get", "list", "watch", "patch", "update"),
                    setOf("apps"),
                    setOf("deployments"),
                ),
            ),
        )
        harness.session.access.subject = Fixtures.ada
        val viewModel = listOf(GroupKind.DEPLOYMENT)
        harness.table(GroupKind.DEPLOYMENT).value = ListState.Ready(ListHarness.deploymentTable(ListHarness.deploymentRow("api")))
        val key = viewModel.state.value.rows.single().key

        viewModel.onIntent(ListIntent.ShowActions(key))

        val sheet = viewModel.state.value.sheet!!
        assertTrue(sheet.drill)
        assertEquals(DEPLOYMENT_WRITES, sheet.writes.map { it.action })
        val delete = sheet.writes.last()
        // The question names the object, so a grant by `resourceNames` would be seen; the command asks about it too.
        // It also says whom it was denied to: the command is for an admin, who asks for that subject.
        assertEquals(MissingPermission(AccessQuery("delete", "apps", "deployments", name = "api"), "shop", Fixtures.ada), delete.missing)
        assertEquals(
            "kubectl auth can-i delete deployments.apps/api -n shop --as=ada@example.com --as-group=platform",
            delete.missing?.kubectl(),
        )
        assertTrue(sheet.writes.first { it.action == null }.enabled, "the YAML edit is allowed")
        assertTrue(sheet.writes.first { it.action == StandardAction.RESTART }.enabled)
        assertFalse(sheet.checking, "the access review has answered")

        viewModel.onIntent(ListIntent.Read(key, ReadAction.YAML))
        assertNull(viewModel.state.value.sheet)
        assertEquals(DetailTab.YAML, assertIs<Route.Detail>(harness.navigator.drilled.single()).tab)
    }

    /**
     * The three test roles on the action sheet of a deployment: the answers come from the permission cache of the
     * session, as in the app, and every action stays listed.
     */
    @Test
    fun theSheetOfTheThreeRolesDisablesWhatEachMayNotDo() = runTest(dispatcher) {
        val denied = mapOf(
            AccessRoles.clusterAdmin to emptySet(),
            AccessRoles.namespaceViewer to DEPLOYMENT_WRITES.map(::nameOf).toSet(),
            // Partial verbs: the role scales (patch on deployments/scale) but may not patch or delete the deployment.
            AccessRoles.narrow to DEPLOYMENT_WRITES.filter { it != StandardAction.SCALE }.map(::nameOf).toSet() + "logs",
        )
        for ((role, expected) in denied) {
            val harness = ListHarness().apply { session.actAs(role, "shop") }
            val viewModel = harness.viewModel(GroupKind.DEPLOYMENT, computation = dispatcher)
            backgroundScope.launch(dispatcher) { viewModel.state.collect {} }
            harness.table(GroupKind.DEPLOYMENT).value = ListState.Ready(ListHarness.deploymentTable(ListHarness.deploymentRow("api")))

            viewModel.onIntent(ListIntent.ShowActions(viewModel.state.value.rows.single().key))

            val sheet = assertNotNull(viewModel.state.value.sheet)
            assertFalse(sheet.checking, role.name)
            assertEquals(DEPLOYMENT_WRITES, sheet.writes.map { it.action })
            val actual = buildSet {
                if (sheet.logs?.enabled == false) add("logs")
                sheet.writes.filter { it.missing != null }.forEach { add(nameOf(it.action)) }
            }
            assertEquals(expected, actual, role.name)
            assertEquals(1, harness.session.access.rulesCalls, "${role.name}: one rules review answers the whole sheet")
        }
    }

    /**
     * One rule for every copied command (spec, "RBAC-aware UI"): a command is offered only when every word of the
     * cluster in it is plain. The API server accepted Roles with these names (seen on k3s v1.37); pasted into a shell,
     * an unquoted one runs `id`, and quoting does not help against a leading dash or a control character.
     */
    @Test
    fun anObjectWhoseNameIsNotPlainGetsNoCommandToCopy() = runTest(dispatcher) {
        val hostile = listOf(
            "x;id",
            "a b $(id) `id`",
            "q'uote",
            "-rf",
            "--server=https:evil.example",
            "line\nbreak",
            "ctrl\u0003c",
            "caf\u00e9",
        )
        harness.session.actAs(AccessRoles.narrow, "shop")
        val viewModel = listOf(GroupKind.DEPLOYMENT)
        val rows = (hostile + "api").map { ListHarness.deploymentRow(it) }
        harness.table(GroupKind.DEPLOYMENT).value = ListState.Ready(ListHarness.deploymentTable(*rows.toTypedArray()))
        fun sheetOf(name: String): ActionSheetModel {
            viewModel.onIntent(ListIntent.ShowActions(viewModel.state.value.rows.first { it.ref.name == name }.key))
            return assertNotNull(viewModel.state.value.sheet)
        }

        val plain = sheetOf("api")
        assertEquals("kubectl get deployment.apps api -n shop", plain.kubectl)
        val asScaler = "--as=system:serviceaccount:shop:scaler"
        assertEquals("kubectl auth can-i delete deployments.apps/api -n shop $asScaler", plain.writes.last().missing?.kubectl())
        for (name in hostile) {
            val sheet = sheetOf(name)
            assertNull(sheet.kubectl, name)
            val denied = sheet.writes.mapNotNull { it.missing }
            assertEquals(8, denied.size, "$name: the permission is still named")
            assertTrue(denied.all { it.kubectl() == null }, "$name: without a command")
            // The log of the deployment's pods names no object, so its command stays.
            assertEquals("kubectl auth can-i get pods --subresource=log -n shop $asScaler", sheet.logs?.missing?.kubectl())
        }
    }

    /**
     * The command is for an admin and asks for the subject (`--as`). When the server has not said who the credential
     * is there is nobody to ask for, so there is no command: one without `--as` would answer for whoever pastes it.
     */
    @Test
    fun aDenialWithoutAKnownSubjectOrWithOneThatIsNotPlainHasNoCommand() = runTest(dispatcher) {
        harness.session.actAs(AccessRoles.narrow, "shop")
        val viewModel = listOf(GroupKind.DEPLOYMENT)
        harness.table(GroupKind.DEPLOYMENT).value = ListState.Ready(ListHarness.deploymentTable(ListHarness.deploymentRow("api")))
        suspend fun commands(subject: AccessSubject?): List<String?> {
            harness.session.access.subject = subject
            viewModel.onIntent(ListIntent.ShowActions(viewModel.state.value.rows.single().key))
            val sheet = assertNotNull(viewModel.state.value.sheet)
            val denied = sheet.writes.mapNotNull { it.missing } + listOfNotNull(sheet.logs?.missing)
            assertEquals(9, denied.size, "the permissions are named whoever asks")
            assertEquals("kubectl get deployment.apps api -n shop", sheet.kubectl, "the user's own command needs no subject")
            return denied.map { it.kubectl() }
        }
        assertEquals(List(9) { null }, commands(null))
        assertEquals(List(9) { null }, commands(AccessSubject("x;id", listOf("system:authenticated"))))
        assertEquals(List(9) { null }, commands(AccessSubject("ada@example.com", listOf("a b", "system:authenticated"))))
        assertEquals(List(9) { null }, commands(AccessSubject("-rf", listOf("system:authenticated"))))
        assertTrue(commands(Fixtures.ada).all { it != null && it.endsWith(" --as=ada@example.com --as-group=platform") })
    }

    @Test
    fun aNamespaceThatIsNotPlainGetsNoCommandToCopy() = runTest(dispatcher) {
        val namespace = "shop; id"
        val args = ResourceListArgs(harness.cluster, GroupKind.DEPLOYMENT, NamespaceScope.Named(namespace))
        val access = ActionAccess { ns, query -> AccessAnswer.Denied(MissingPermission(query, ns, Fixtures.ada)) }
        val viewModel = harness.viewModel(GroupKind.DEPLOYMENT, computation = dispatcher, access = access, args = args)
        backgroundScope.launch(dispatcher) { viewModel.state.collect {} }
        val row = ListHarness.deploymentRow("api").let { it.copy(ref = it.ref.copy(namespace = namespace)) }
        harness.session.resources.table(GroupKind.DEPLOYMENT, NamespaceScope.Named(namespace)).value =
            ListState.Ready(ListHarness.deploymentTable(row))

        viewModel.onIntent(ListIntent.ShowActions(viewModel.state.value.rows.single().key))

        val sheet = assertNotNull(viewModel.state.value.sheet)
        assertNull(sheet.kubectl)
        assertEquals(namespace, sheet.logs?.missing?.namespace, "the permission is named with the namespace as it is")
        assertNull(sheet.logs?.missing?.kubectl())
        assertEquals(9, sheet.writes.count { it.missing != null && it.missing?.kubectl() == null })
    }

    /**
     * A permission granted by `resourceNames` holds for the named object and no other (seen on k3s v1.37: `can-i
     * delete configmaps` no, `can-i delete configmaps/app-config` yes). The sheet asks about the object it is for.
     */
    @Test
    fun aPermissionGrantedByNameHoldsForThatObjectOnly() = runTest(dispatcher) {
        harness.session.access.rules["shop"] = AccessRules(
            listOf(
                ResourceRule(setOf("get", "list", "watch"), setOf(""), setOf("configmaps", "pods")),
                ResourceRule(
                    setOf("get", "delete", "patch", "update"),
                    setOf(""),
                    setOf("configmaps"),
                    resourceNames = setOf("app-config"),
                ),
                ResourceRule(setOf("get"), setOf(""), setOf("pods/log"), resourceNames = setOf("db-0")),
            ),
        )
        suspend fun deniedFor(kind: GroupKind, name: String, table: ListState): Set<String> {
            val viewModel = listOf(kind)
            harness.table(kind).value = table
            viewModel.onIntent(ListIntent.ShowActions(viewModel.state.value.rows.first { it.ref.name == name }.key))
            val sheet = assertNotNull(viewModel.state.value.sheet)
            return buildSet {
                if (sheet.logs?.enabled == false) add("logs")
                sheet.writes.filter { it.missing != null }.forEach { add(nameOf(it.action)) }
            }
        }
        val configMaps = ListState.Ready(ListHarness.configMapTable("app-config", "other"))
        assertEquals(emptySet(), deniedFor(ListHarness.configMaps.groupKind, "app-config", configMaps))
        assertEquals(PATCHES_AND_DELETE, deniedFor(ListHarness.configMaps.groupKind, "other", configMaps))

        val pods = ListState.Ready(Fixtures.podTable(Fixtures.podRow("db-0"), Fixtures.podRow("web-1")))
        assertEquals(PATCHES_AND_DELETE, deniedFor(GroupKind.POD, "db-0", pods), "the log of db-0 is granted by name")
        assertEquals(PATCHES_AND_DELETE + "logs", deniedFor(GroupKind.POD, "web-1", pods))
    }

    @Test
    fun theNarrowRolesSheetNamesEachMissingPermissionWithItsCommand() = runTest(dispatcher) {
        harness.session.actAs(AccessRoles.narrow, "shop")
        val viewModel = listOf(GroupKind.DEPLOYMENT)
        harness.table(GroupKind.DEPLOYMENT).value = ListState.Ready(ListHarness.deploymentTable(ListHarness.deploymentRow("api")))

        viewModel.onIntent(ListIntent.ShowActions(viewModel.state.value.rows.single().key))

        val sheet = assertNotNull(viewModel.state.value.sheet)
        // The pods of the deployment are not known here, so the log is asked for without a name.
        val scaler = AccessRoles.narrow.subject
        val asScaler = "--as=system:serviceaccount:shop:scaler"
        val logs = MissingPermission(AccessQuery("get", "", "pods", "log", anyName = true), "shop", scaler)
        assertEquals(LogsActionModel(logs), sheet.logs)
        assertEquals("kubectl auth can-i get pods --subresource=log -n shop $asScaler", logs.kubectl())
        val patch = MissingPermission(AccessQuery("patch", "apps", "deployments", name = "api"), "shop", scaler)
        val update = MissingPermission(AccessQuery("update", "apps", "deployments", name = "api"), "shop", scaler)
        val delete = MissingPermission(AccessQuery("delete", "apps", "deployments", name = "api"), "shop", scaler)
        assertEquals(
            DEPLOYMENT_WRITES.map { action ->
                when (action) {
                    StandardAction.SCALE -> WriteActionModel(action)
                    StandardAction.DELETE -> WriteActionModel(action, delete)
                    // The YAML edit updates the deployment.
                    null -> WriteActionModel(null, update)
                    // Restart, pause, undo, labels and annotations patch it.
                    else -> WriteActionModel(action, patch)
                }
            },
            sheet.writes,
        )
        assertEquals("kubectl auth can-i patch deployments.apps/api -n shop $asScaler", patch.kubectl())
        assertEquals("kubectl auth can-i delete deployments.apps/api -n shop $asScaler", delete.kubectl())
    }

    /**
     * The questions of a sheet are asked at once. On a cluster whose rules review is incomplete (a webhook
     * authorizer) each is a review of its own, and one after another they would add up.
     */
    @Test
    fun theQuestionsOfASheetAreAskedAtOnce() = runTest(dispatcher) {
        val asked = mutableListOf<AccessQuery>()
        val answer = CompletableDeferred<Unit>()
        val slow = ActionAccess { _, query ->
            asked += query
            answer.await()
            AccessAnswer.Allowed
        }
        val viewModel = harness.viewModel(GroupKind.DEPLOYMENT, computation = dispatcher, access = slow)
        backgroundScope.launch(dispatcher) { viewModel.state.collect {} }
        harness.table(GroupKind.DEPLOYMENT).value = ListState.Ready(ListHarness.deploymentTable(ListHarness.deploymentRow("api")))

        viewModel.onIntent(ListIntent.ShowActions(viewModel.state.value.rows.single().key))

        assertEquals(10, asked.size, "the nine writes and the logs are all on their way before one has answered")
        assertTrue(viewModel.state.value.sheet!!.checking)
        answer.complete(Unit)
        assertFalse(viewModel.state.value.sheet!!.checking)
    }

    @Test
    fun theSheetOpensTheLogsOfAPodOrAWorkloadAndNamesADeniedPermission() = runTest(dispatcher) {
        var denyLogs = true
        val access = ActionAccess { ns, query ->
            if (query.subresource == "log" && denyLogs) AccessAnswer.Denied(MissingPermission(query, ns)) else AccessAnswer.Allowed
        }
        val viewModel = harness.viewModel(GroupKind.DEPLOYMENT, computation = dispatcher, access = access)
        backgroundScope.launch(dispatcher) { viewModel.state.collect {} }
        harness.table(GroupKind.DEPLOYMENT).value = ListState.Ready(ListHarness.deploymentTable(ListHarness.deploymentRow("api")))
        val key = viewModel.state.value.rows.single().key

        viewModel.onIntent(ListIntent.ShowActions(key))
        val logs = assertNotNull(viewModel.state.value.sheet?.logs)
        assertFalse(logs.enabled)
        assertEquals(MissingPermission(ActionPermissions.logs(ListHarness.deploymentRow("api").ref), "shop"), logs.missing)

        denyLogs = false
        viewModel.onIntent(ListIntent.ShowActions(key))
        assertEquals(LogsActionModel(), viewModel.state.value.sheet?.logs)
        viewModel.onIntent(ListIntent.Read(key, ReadAction.LOGS))

        assertNull(viewModel.state.value.sheet)
        val deployment = ListHarness.deploymentRow("api").ref
        assertEquals(Route.Logs(harness.cluster, LogTarget.Workload(deployment)), harness.navigator.drilled.single())
    }

    /** Spec, "Loading and waiting": the bar runs while the list syncs or reconnects, never for a running watch. */
    @Test
    fun activityIsLoadingWhileSyncingAndNothingOnceTheWatchRuns() = runTest(dispatcher) {
        val viewModel = listOf()
        assertEquals(ListActivity.LOADING, viewModel.state.value.activity)

        val table = harness.table(GroupKind.POD)
        table.value = ListState.Ready(Fixtures.podTable(Fixtures.podRow("api-1")))
        assertNull(viewModel.state.value.activity)

        // A relist keeps the rows and runs the bar above them.
        table.value = ListState.Syncing()
        assertEquals(ListActivity.LOADING, viewModel.state.value.activity)
        assertEquals(ListContent.Rows, viewModel.state.value.content)
    }

    @Test
    fun aReconnectingWatchIsActivityAndOneThatGaveUpWaitsForRetry() = runTest(dispatcher) {
        val viewModel = listOf()
        val table = harness.table(GroupKind.POD)
        val pods = Fixtures.podTable(Fixtures.podRow("api-1"))

        table.value = ListState.Unreachable(pods, harness.time.now(), KubeFailure.Unreachable("no route to host"))
        assertEquals(ListActivity.RECONNECTING, viewModel.state.value.activity)
        assertEquals("LAB", viewModel.state.value.cluster, "for \"Reconnecting to LAB\"")

        table.value = ListState.Failed(KubeFailure.Unreachable("no route to host"))
        assertFalse(assertIs<ListPhase.Unreachable>(viewModel.state.value.phase).reconnecting)
        assertNull(viewModel.state.value.activity)
    }

    @Test
    fun theHandoffKeyIsClusterAndKindSoOnlyANamespaceSwitchReusesRows() = runTest(dispatcher) {
        val shop = listOf()
        val system = listOf(args = ResourceListArgs(harness.cluster, GroupKind.POD, NamespaceScope.Named("kube-system")))
        val deployments = listOf(GroupKind.DEPLOYMENT)

        assertEquals(shop.handoffKey, system.handoffKey)
        assertTrue(shop.handoffKey != deployments.handoffKey)
    }

    @Test
    fun theSheetSaysWhileTheAccessReviewRuns() = runTest(dispatcher) {
        val answer = CompletableDeferred<Unit>()
        val slow = ActionAccess { ns, query ->
            answer.await()
            harness.access.check(ns, query)
        }
        val viewModel = harness.viewModel(GroupKind.DEPLOYMENT, computation = dispatcher, access = slow)
        backgroundScope.launch(dispatcher) { viewModel.state.collect {} }
        harness.table(GroupKind.DEPLOYMENT).value = ListState.Ready(ListHarness.deploymentTable(ListHarness.deploymentRow("api")))

        viewModel.onIntent(ListIntent.ShowActions(viewModel.state.value.rows.single().key))
        assertTrue(viewModel.state.value.sheet!!.checking)

        answer.complete(Unit)
        assertFalse(viewModel.state.value.sheet!!.checking)
    }

    private val listRoute = Route.ResourceList(harness.cluster, GroupKind.POD, ListHarness.shop)
    private val loginRequired = KubeFailure.LoginRequired(IdentityId("i1"))
    private val pods = Fixtures.podTable(Fixtures.podRow("api-1"))

    /** The session a renewal or an unlock opened, serving [pods] like the cluster would after a reconnect. */
    private fun scriptReopenedSession() = harness.sessions.session(harness.cluster).apply {
        discovery.ready(Fixtures.catalog)
        resources.table(GroupKind.POD, ListHarness.shop).value = ListState.Ready(pods)
    }

    /** Regression after 0.1.0: "login expired" and silence, instead of the login. */
    @Test
    fun aLoginRequiredOpensTheLoginOnceAndOffersItAfterBack() = runTest(dispatcher) {
        harness.navigator.navigate(listRoute)
        val viewModel = listOf()
        harness.table(GroupKind.POD).value = ListState.Failed(loginRequired)
        assertEquals(listOf<Route>(Route.ClusterLogin(harness.cluster)), harness.navigator.drilled)

        harness.navigator.back()
        viewModel.onIntent(ListIntent.Retry)
        assertEquals(1, harness.navigator.drilled.size, "backing out of the login does not bounce into it again")
        assertEquals(ListContent.Failed(loginRequired), viewModel.state.value.content)

        viewModel.onIntent(ListIntent.Resolve)
        assertEquals(List<Route>(2) { Route.ClusterLogin(harness.cluster) }, harness.navigator.drilled)
    }

    @Test
    fun aChangedCaOpensTheServerTrust() = runTest(dispatcher) {
        harness.navigator.navigate(listRoute)
        listOf()
        harness.table(GroupKind.POD).value = ListState.Failed(KubeFailure.TlsUntrusted())
        assertEquals(listOf<Route>(Route.ServerTrust(harness.cluster)), harness.navigator.drilled)
    }

    /** The session gate refuses a cluster never pinned, and the list opens its First connection. */
    @Test
    fun aClusterNeverPinnedOpensItsFirstConnection() = runTest(dispatcher) {
        harness.navigator.navigate(listRoute)
        harness.sessions.failures[harness.cluster] = KubeFailure.TlsUntrusted(notPinnedYet = true)
        val viewModel = listOf()
        assertEquals(listOf<Route>(Route.ServerTrust(harness.cluster)), harness.navigator.drilled)
        assertEquals(ListContent.Failed(KubeFailure.TlsUntrusted(notPinnedYet = true)), viewModel.state.value.content)
    }

    private val lanDenied = KubeFailure.LocalNetworkDenied(
        ServerOrigin(ServerScheme.HTTPS, "192.168.10.100", 6443),
        LocalNetworkPermission.NOT_ASKED,
    )

    /** Android 17: the list explains and waits for the tap; no screen opens and no system dialog shows by itself. */
    @Test
    fun aBlockedLocalNetworkIsExplainedInPlaceAndAskedOnlyOnTheTap() = runTest(dispatcher) {
        harness.navigator.navigate(listRoute)
        val viewModel = listOf()
        harness.localNetwork.permission = LocalNetworkPermission.NOT_ASKED
        harness.sessions.failures[harness.cluster] = lanDenied
        harness.sessions.renew(kotlin.collections.listOf(harness.cluster))
        assertEquals(ListContent.Failed(lanDenied), viewModel.state.value.content)
        assertTrue(harness.navigator.drilled.isEmpty())
        assertEquals(0, harness.localNetwork.requests)

        // The user allows it in the system dialog: the gate lets the cluster through from now on.
        harness.sessions.failures.remove(harness.cluster)
        viewModel.onIntent(ListIntent.Resolve)
        scriptReopenedSession()

        assertEquals(1, harness.localNetwork.requests)
        assertEquals(ListContent.Rows, viewModel.state.value.content, "the list reconnects without a retry")
    }

    @Test
    fun afterTheLoginTheListComesBackWithoutAnIntent() = runTest(dispatcher) {
        harness.navigator.navigate(listRoute)
        val viewModel = listOf()
        harness.table(GroupKind.POD).value = ListState.Failed(loginRequired)

        // What a successful login does: the cluster's session is renewed.
        harness.sessions.renew(kotlin.collections.listOf(harness.cluster))
        scriptReopenedSession()

        assertEquals(ListContent.Rows, viewModel.state.value.content)
        assertEquals(kotlin.collections.listOf("api-1"), viewModel.state.value.rows.map { it.ref.name })
    }

    /** Regression after 0.1.0: after an unlock the list said "the vault is locked" until Retry. */
    @Test
    fun aLockAndUnlockBringTheListBackWithoutAnIntentAndWithoutAFailure() = runTest(dispatcher) {
        val viewModel = listOf()
        harness.table(GroupKind.POD).value = ListState.Ready(pods)
        val seen = mutableListOf<ListContent>()
        backgroundScope.launch(dispatcher) { viewModel.state.collect { seen += it.content } }

        harness.sessions.disposeAll()
        harness.sessions.resume()
        scriptReopenedSession()

        assertEquals(ListContent.Rows, viewModel.state.value.content)
        assertTrue(seen.none { it is ListContent.Failed }, "no failure between lock and unlock: $seen")
    }

    /** A deployment read as paused offers resume, not pause: the object picks the side of the toggle. */
    @Test
    fun aPausedDeploymentOffersResumeAndNotPause() = runTest(dispatcher) {
        val viewModel = listOf(GroupKind.DEPLOYMENT)
        harness.table(GroupKind.DEPLOYMENT).value = ListState.Ready(ListHarness.deploymentTable(ListHarness.deploymentRow("api")))
        harness.session.resources.obj(ObjectRef(GroupKind.DEPLOYMENT, "shop", "api")).value =
            ObjectState.Ready(paused(Fixtures.deploymentDetail()))

        viewModel.onIntent(ListIntent.ShowActions(viewModel.state.value.rows.single().key))

        val writes = assertNotNull(viewModel.state.value.sheet).writes.map { it.action }
        assertTrue(StandardAction.RESUME_ROLLOUT in writes, "$writes")
        assertFalse(StandardAction.PAUSE_ROLLOUT in writes, "$writes")
    }

    /** A kind whose discovery lists no `update` cannot be saved by an edit: the sheet offers no Edit YAML. */
    @Test
    fun aKindWithoutUpdateOffersNoYamlEditInTheSheet() = runTest(dispatcher) {
        val readOnly = Fixtures.deployments.copy(verbs = setOf("get", "list", "watch", "patch", "delete"))
        harness.session.discovery.ready(KindCatalog(Fixtures.catalog.types.map { if (it == Fixtures.deployments) readOnly else it }))
        val viewModel = listOf(GroupKind.DEPLOYMENT)
        // The list's table carries the type as discovery described it.
        val table = ListHarness.deploymentTable(ListHarness.deploymentRow("api")).copy(type = readOnly)
        harness.table(GroupKind.DEPLOYMENT).value = ListState.Ready(table)
        viewModel.onIntent(ListIntent.ShowActions(viewModel.state.value.rows.single().key))

        val writes = assertNotNull(viewModel.state.value.sheet).writes
        assertTrue(writes.isNotEmpty(), "the standard actions stay")
        assertTrue(writes.none { it.action == null }, "no Edit YAML")
    }

    /** Edit YAML from the sheet opens the edit screen of the row's object; the sheet closes. */
    @Test
    fun editYamlFromTheSheetOpensTheEditor() = runTest(dispatcher) {
        val viewModel = listOf(GroupKind.DEPLOYMENT)
        harness.table(GroupKind.DEPLOYMENT).value = ListState.Ready(ListHarness.deploymentTable(ListHarness.deploymentRow("api")))
        harness.session.resources.obj(ObjectRef(GroupKind.DEPLOYMENT, "shop", "api")).value = ObjectState.Ready(Fixtures.deploymentDetail())
        val key = viewModel.state.value.rows.single().key
        viewModel.onIntent(ListIntent.ShowActions(key))
        assertTrue(viewModel.state.value.sheet!!.writes.single { it.action == null }.enabled)

        viewModel.onIntent(ListIntent.Act(key, null))

        assertNull(viewModel.state.value.sheet)
        assertEquals(Route.Edit(harness.cluster, ObjectRef(GroupKind.DEPLOYMENT, "shop", "api")), harness.navigator.drilled.last())
        assertTrue(harness.session.writes.sent.isEmpty())
    }

    /**
     * A restart from the sheet closes the sheet, asks for the write window of a cluster that is read-only, and once it
     * is open and the sheet held, sends one patch through the gate, which logs it.
     */
    @Test
    fun aRestartFromTheSheetOpensTheWindowAndGoesThroughTheGate() = runTest(dispatcher) {
        val viewModel = listOf(GroupKind.DEPLOYMENT)
        harness.table(GroupKind.DEPLOYMENT).value = ListState.Ready(ListHarness.deploymentTable(ListHarness.deploymentRow("api")))
        harness.session.resources.obj(ObjectRef(GroupKind.DEPLOYMENT, "shop", "api")).value = ObjectState.Ready(Fixtures.deploymentDetail())
        val key = viewModel.state.value.rows.single().key
        viewModel.onIntent(ListIntent.ShowActions(key))

        viewModel.onIntent(ListIntent.Act(key, StandardAction.RESTART))

        assertNull(viewModel.state.value.sheet)
        assertIs<ActionStep.ReadOnly>(viewModel.state.value.action.step)
        assertTrue(harness.session.writes.sent.isEmpty(), "nothing is sent while the cluster is read-only")

        viewModel.onIntent(ListIntent.Action(ActionEvent.OpenWindow))
        // A restart is T1; on a cluster behind a write window it is held to confirm, not undone from a snackbar.
        val confirm = assertIs<ActionStep.Confirm>(viewModel.state.value.action.step)
        assertEquals(Friction.ConfirmSheet(holdToConfirm = true), confirm.friction)
        viewModel.onIntent(ListIntent.Action(ActionEvent.Confirmed(Confirmation.Sheet(held = true))))

        val sent = assertNotNull(harness.session.writes.sent.singleOrNull(), "${viewModel.state.value.action}")
        assertEquals(GroupKind.DEPLOYMENT, sent.target)
        assertEquals(kotlin.collections.listOf("api"), sent.names)
        assertIs<StandardChange.Restart>(sent.change)
        assertIs<ActionNotice.Done>(viewModel.state.value.action.notice)
        assertTrue(harness.log.entries.isNotEmpty(), "the gate logs the write")
    }

    /** While a detail covers the list, the shell shows how the list's confirmed write went. */
    @Test
    fun aCoveredListHandsItsWritesToTheShell() = runTest(dispatcher) {
        val viewModel = listOf(GroupKind.DEPLOYMENT)
        harness.table(GroupKind.DEPLOYMENT).value = ListState.Ready(ListHarness.deploymentTable(ListHarness.deploymentRow("api")))
        harness.session.resources.obj(ObjectRef(GroupKind.DEPLOYMENT, "shop", "api")).value = ObjectState.Ready(Fixtures.deploymentDetail())
        val key = viewModel.state.value.rows.single().key
        viewModel.onIntent(ListIntent.ShowActions(key))
        viewModel.onIntent(ListIntent.Act(key, StandardAction.RESTART))
        viewModel.onIntent(ListIntent.Action(ActionEvent.OpenWindow))
        viewModel.onIntent(ListIntent.Action(ActionEvent.Confirmed(Confirmation.Sheet(held = true))))
        assertIs<ActionNotice.Done>(viewModel.state.value.action.notice)

        assertTrue(harness.writes.left.first().isEmpty())
        viewModel.onIntent(ListIntent.OnScreen(false))
        assertEquals(harness.cluster, harness.writes.left.first().single().cluster)
        viewModel.onIntent(ListIntent.OnScreen(true))
        assertTrue(harness.writes.left.first().isEmpty())
    }

    /** A role that may not patch the deployment sees restart disabled: the sheet never starts it. */
    @Test
    fun aDeniedActionIsNeverStarted() = runTest(dispatcher) {
        harness.session.actAs(AccessRoles.narrow, "shop")
        val viewModel = listOf(GroupKind.DEPLOYMENT)
        harness.table(GroupKind.DEPLOYMENT).value = ListState.Ready(ListHarness.deploymentTable(ListHarness.deploymentRow("api")))
        viewModel.onIntent(ListIntent.ShowActions(viewModel.state.value.rows.single().key))

        val restart = assertNotNull(viewModel.state.value.sheet).writes.first { it.action == StandardAction.RESTART }

        assertFalse(restart.enabled)
        assertEquals("patch", restart.missing?.query?.verb)
    }

    /**
     * Until the cluster answered the access review, the sheet's writes are disabled, and an Act that arrives anyway (a
     * fast tap, a stale screen) starts nothing; nor does one for an action the sheet does not offer.
     */
    @Test
    fun aWriteIsNotStartedWhileItsPermissionIsUnchecked() = runTest(dispatcher) {
        val viewModel = listOf(GroupKind.DEPLOYMENT)
        harness.table(GroupKind.DEPLOYMENT).value = ListState.Ready(ListHarness.deploymentTable(ListHarness.deploymentRow("api")))
        harness.session.resources.obj(ObjectRef(GroupKind.DEPLOYMENT, "shop", "api")).value = ObjectState.Ready(Fixtures.deploymentDetail())
        val key = viewModel.state.value.rows.single().key
        val answer = CompletableDeferred<Unit>()
        harness.session.access.gate = answer
        viewModel.onIntent(ListIntent.ShowActions(key))
        val pending = assertNotNull(viewModel.state.value.sheet).writes.first { it.action == StandardAction.RESTART }
        assertFalse(pending.enabled, "disabled while the review is pending")

        viewModel.onIntent(ListIntent.Act(key, StandardAction.RESTART))
        assertNull(viewModel.state.value.action.step)

        answer.complete(Unit)
        viewModel.onIntent(ListIntent.ShowActions(key))
        assertTrue(assertNotNull(viewModel.state.value.sheet).writes.first { it.action == StandardAction.RESTART }.enabled)
        viewModel.onIntent(ListIntent.Act(key, StandardAction.CORDON))
        assertNull(viewModel.state.value.action.step, "not an action of this sheet")
        viewModel.onIntent(ListIntent.ShowActions(key))
        viewModel.onIntent(ListIntent.Act(key, StandardAction.RESTART))
        assertIs<ActionStep.ReadOnly>(viewModel.state.value.action.step)
    }

    private fun paused(detail: ObjectDetail): ObjectDetail = detail.copy(
        content = FieldNode.Fields(
            detail.content.entries.map { field ->
                val spec = field.value as? FieldNode.Fields
                if (field.name != "spec" ||
                    spec == null
                ) {
                    field
                } else {
                    Field("spec", FieldNode.Fields(spec.entries + Field("paused", FieldNode.Bool(true))))
                }
            },
        ),
    )

    private companion object {
        /** A deployment nobody read yet: both sides of the pause toggle, the YAML edit (null) before delete. */
        val DEPLOYMENT_WRITES: List<StandardAction?> = kotlin.collections.listOf(
            StandardAction.SCALE, StandardAction.RESTART, StandardAction.PAUSE_ROLLOUT, StandardAction.RESUME_ROLLOUT,
            StandardAction.UNDO_ROLLOUT, StandardAction.EDIT_LABELS, StandardAction.EDIT_ANNOTATIONS, null, StandardAction.DELETE,
        )

        /** What a kind without scale or rollout offers, the YAML edit included: all patch, but delete. */
        val PATCHES_AND_DELETE = setOf("edit_labels", "edit_annotations", "edit", "delete")

        fun nameOf(action: StandardAction?): String = action?.name?.lowercase() ?: "edit"

        /** As metrics-server's discovery says it: `get` and `list`, no `watch`. */
        val POD_METRICS = ResourceType(
            GroupVersionKind(GroupKind("metrics.k8s.io", "PodMetrics"), "v1beta1"),
            "pods",
            namespaced = true,
            verbs = setOf("get", "list"),
        )
    }

    /** One clock for the ages, a second at a time, beside the state and only while the screen looks. */
    @Test
    fun theClockOfTheAgesRunsWhileTheScreenCollectsItAndNeverMovesTheState() = runTest(dispatcher) {
        val viewModel = listOf()
        harness.table(GroupKind.POD).value = ListState.Ready(Fixtures.podTable(Fixtures.podRow("api-1")))
        val state = viewModel.state.value
        val start = harness.time.now()
        val screen = launch { viewModel.now.collect {} }
        repeat(3) {
            harness.time.advanceBy(1.seconds)
            advanceTimeBy(1.seconds)
            runCurrent()
        }
        assertEquals(start + 3.seconds, viewModel.now.value)
        assertSame(state, viewModel.state.value)

        screen.cancel()
        harness.time.advanceBy(10.seconds)
        advanceTimeBy(10.seconds)
        runCurrent()
        assertEquals(start + 3.seconds, viewModel.now.value, "nothing ticks behind a screen that is not shown")
    }

    /**
     * A link opens the pods of one Deployment, the pods of a node or the jobs of a CronJob: all of them, whatever text the
     * kind's list was last filtered by. That text stays saved for the list it was typed on, until the user types another.
     */
    @Test
    fun aListOpenedByALinkStartsWithoutTheSavedText() = runTest(dispatcher) {
        harness.table(GroupKind.POD).value = ListState.Ready(Fixtures.podTable(Fixtures.podRow("api-1"), Fixtures.podRow("web-1")))
        listOf().onIntent(ListIntent.FilterChanged("worker"))
        val saved = harness.store.prefsOf(harness.cluster, GroupKind.POD)
        assertEquals(ListFilter.Text("worker"), saved.value.text)

        val plain = ResourceListArgs(harness.cluster, GroupKind.POD, ListHarness.shop)
        val links = listOf(
            plain.copy(filter = ListFilter.Label("app=api")),
            plain.copy(fieldSelector = "spec.nodeName=node-1"),
            plain.copy(ownerUid = "uid-1"),
        )
        for (args in links) {
            val filter = listOf(args = args).state.value.filter
            assertEquals("" to null, filter.draft to filter.text, "$args")
        }
        assertEquals(ListFilter.Text("worker"), saved.value.text, "opening a link saves nothing")
        assertEquals("worker", listOf(args = plain).state.value.filter.text, "the kind's own list keeps it")

        harness.table(GroupKind.POD, selectors = Selectors(labels = "app=api")).value = harness.table(GroupKind.POD).value
        val linked = listOf(args = links.first())
        assertEquals(2, linked.state.value.rows.size)
        linked.onIntent(ListIntent.FilterChanged("api"))
        assertEquals(listOf("api-1"), linked.state.value.rows.map { it.ref.name })
        assertEquals(ListFilter.Text("api"), saved.value.text)
    }
}
