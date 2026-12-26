package io.github.johnnycube.pock8s.feature.helm

import io.github.johnnycube.pock8s.domain.model.HelmChart
import io.github.johnnycube.pock8s.domain.model.HelmStatus
import io.github.johnnycube.pock8s.domain.model.IdentityId
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.status.HealthState
import io.github.johnnycube.pock8s.domain.testing.HelmFixtures
import io.github.johnnycube.pock8s.navigation.Route
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.job
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

/** The release list: from labels only, every state a screen draws, Refresh and the failures. */
@OptIn(ExperimentalCoroutinesApi::class)
class HelmListViewModelTest {
    private val dispatcher = UnconfinedTestDispatcher()
    private val harness = HelmHarness()

    @BeforeTest
    fun setUp() = Dispatchers.setMain(dispatcher)

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    private fun TestScope.list(scope: NamespaceScope = NamespaceScope.Named("team-a")): HelmListViewModel =
        harness.listViewModel(CoroutineScope(backgroundScope.coroutineContext + SupervisorJob(backgroundScope.coroutineContext.job)), scope)

    @Test
    fun theListShowsEachReleaseFromItsLabelsAndCountsWhatItCouldNotRead() = runTest(dispatcher) {
        harness.release(3)
        harness.storage.entries += HelmFixtures.entry("api", 1, status = HelmStatus.FAILED)
        harness.storage.unreadable = 2

        val state = list().state.value

        assertEquals(HelmListPhase.Ready, state.phase)
        assertEquals(listOf("api" to 1, "web" to 3), state.releases.map { it.name to it.latest.revision }.sortedBy { it.first })
        assertEquals(2, state.unreadable)
        assertTrue(state.listed)
        assertTrue(harness.storage.reads.isEmpty(), "the list reads no Secret's value")
        assertTrue(harness.decoder.payloads.isEmpty())
        assertEquals(listOf<Pair<String?, String?>>("team-a" to null), harness.storage.lists)
    }

    @Test
    fun allNamespacesListsWithoutANamespace() = runTest(dispatcher) {
        harness.release(1)
        val state = list(NamespaceScope.All).state.value
        assertEquals(null, state.namespace)
        assertEquals(listOf<Pair<String?, String?>>(null to null), harness.storage.lists)
    }

    @Test
    fun aCutListSaysSoAndMarksTheReleasesThatMayGoOn() = runTest(dispatcher) {
        harness.release(2)
        harness.storage.more = true
        val state = list().state.value
        assertTrue(state.more)
        assertTrue(state.releases.single().mayBeIncomplete, "web's newest revision may lie past the cut")
    }

    @Test
    fun noReleasesIsAnAnswerNotALoad() = runTest(dispatcher) {
        val state = list().state.value
        assertEquals(HelmListPhase.Ready, state.phase)
        assertTrue(state.listed && state.releases.isEmpty())
    }

    @Test
    fun aFailureIsShownAndRefreshAsksAgain() = runTest(dispatcher) {
        harness.storage.failure = KubeFailure.Unreachable("connection refused")
        val viewModel = list()
        assertEquals(HelmListPhase.Failed(KubeFailure.Unreachable("connection refused")), viewModel.state.value.phase)
        assertFalse(viewModel.state.value.listed)

        harness.storage.failure = null
        harness.release(1)
        viewModel.onIntent(HelmListIntent.Refresh)

        assertEquals(HelmListPhase.Ready, viewModel.state.value.phase)
        assertEquals(1, viewModel.state.value.releases.size)
        assertEquals(2, harness.storage.lists.size)
    }

    /** The age is that of the releases on screen: kept while a refresh runs, gone with the rows when it fails. */
    @Test
    fun theListKnowsWhenItWasAnswered() = runTest(dispatcher) {
        harness.release(1)
        val viewModel = list()
        val first = harness.time.now()
        assertEquals(first, viewModel.state.value.answeredAt)

        harness.time.advanceBy(12.minutes)
        assertEquals(first, viewModel.state.value.answeredAt)
        viewModel.onIntent(HelmListIntent.Refresh)
        assertEquals(first + 12.minutes, viewModel.state.value.answeredAt)

        harness.storage.failure = KubeFailure.Timeout
        viewModel.onIntent(HelmListIntent.Refresh)
        assertNull(viewModel.state.value.answeredAt)
    }

    @Test
    fun rowsDrawnReadNoSecretUntilTheUserAsksForTheCharts() = runTest(dispatcher) {
        harness.release(3)
        harness.storage.entries += HelmFixtures.entry("api", 2)
        val viewModel = list()
        val web = HelmRowKey("team-a", "web", 3)
        val api = HelmRowKey("team-a", "api", 2)

        // Decided: the list comes from the labels alone; drawing or scrolling rows reads no value.
        viewModel.onIntent(HelmListIntent.RowShown(web))
        viewModel.onIntent(HelmListIntent.RowShown(api))
        viewModel.onIntent(HelmListIntent.RowHidden(api))
        viewModel.onIntent(HelmListIntent.Refresh)
        assertTrue(harness.storage.reads.isEmpty(), "a drawn row reads no storage Secret")
        assertTrue(harness.decoder.payloads.isEmpty(), "nothing is decoded")
        assertFalse(viewModel.state.value.chartsAsked)
        assertTrue(viewModel.state.value.charts.isEmpty())

        // Only the user's own tap reads the charts, of the rows drawn now.
        viewModel.onIntent(HelmListIntent.ShowCharts)
        assertTrue(viewModel.state.value.chartsAsked)
        assertEquals(listOf(Triple("team-a", "web", 3)), harness.storage.reads, "api scrolled away before the tap: not read")
    }

    @Test
    fun eachRowDrawnReadsTheChartOfItsNewestRevisionOnce() = runTest(dispatcher) {
        harness.release(3)
        harness.storage.entries += HelmFixtures.entry("api", 2)
        // api's Secret holds a release of another name: refused, the row says the chart was not read.
        harness.storage.store(HelmFixtures.entry("api", 2), byteArrayOf(2))
        harness.storage.entries += HelmFixtures.entry("db", 1)
        val viewModel = list()
        val web = HelmRowKey("team-a", "web", 3)
        val api = HelmRowKey("team-a", "api", 2)
        viewModel.onIntent(HelmListIntent.ShowCharts)
        assertTrue(harness.storage.reads.isEmpty(), "nothing is read before a row is drawn")

        viewModel.onIntent(HelmListIntent.RowShown(web))
        assertEquals(HelmChartCell.Read(HelmChart("web", "0.1.0", "1.0")), viewModel.state.value.chart(viewModel.summary("web")))
        viewModel.onIntent(HelmListIntent.RowHidden(web))
        viewModel.onIntent(HelmListIntent.RowShown(web))
        viewModel.onIntent(HelmListIntent.RowShown(api))

        assertEquals(HelmChartCell.NotRead, viewModel.state.value.charts[api])
        assertEquals(listOf(Triple("team-a", "web", 3), Triple("team-a", "api", 2)), harness.storage.reads, "once per row drawn, db never")
        assertTrue(harness.navigator.drilled.isEmpty(), "a row's chart prompts nothing")

        // Refresh keeps a chart read and reads again one that was not.
        viewModel.onIntent(HelmListIntent.Refresh)
        val rows = harness.storage.reads.map { (namespace, release, revision) -> HelmRowKey(namespace, release, revision) }
        assertEquals(listOf(web, api, api), rows)
        assertEquals(HelmChartCell.Read(HelmChart("web", "0.1.0", "1.0")), viewModel.state.value.charts[web])

        // A new revision is another row's chart; the old one is dropped.
        harness.storage.entries += HelmFixtures.entry("web", 4)
        harness.storage.store(HelmFixtures.entry("web", 4), byteArrayOf(4))
        viewModel.onIntent(HelmListIntent.Refresh)
        assertFalse(web in viewModel.state.value.charts)
        viewModel.onIntent(HelmListIntent.RowShown(HelmRowKey("team-a", "web", 4)))
        assertEquals(Triple("team-a", "web", 4), harness.storage.reads.last())
    }

    private fun HelmListViewModel.summary(release: String) = state.value.releases.single { it.name == release }

    @Test
    fun aRowOpensItsRelease() = runTest(dispatcher) {
        harness.release(1)
        list().onIntent(HelmListIntent.Open("team-a", "web"))
        assertEquals(listOf<Route>(Route.HelmRelease(harness.cluster, "team-a", "web")), harness.navigator.drilled)
    }

    @Test
    fun aLoginFailureOffersTheLogin() = runTest(dispatcher) {
        harness.storage.failure = KubeFailure.LoginRequired(IdentityId("oidc"))
        val viewModel = list()
        assertIs<HelmListPhase.Failed>(viewModel.state.value.phase)
        // The prompt drills only from a cluster screen on top; here the Resolve action opens the login.
        viewModel.onIntent(HelmListIntent.Resolve)
        assertEquals<Route>(Route.ClusterLogin(harness.cluster), harness.navigator.drilled.last())
    }

    @Test
    fun everyStatusHasOneOfTheSixStates() {
        assertEquals(HealthState.HEALTHY, HelmStatus.DEPLOYED.health())
        assertEquals(HealthState.FAILED, HelmStatus.FAILED.health())
        assertEquals(HealthState.PROGRESSING, HelmStatus.PENDING_UPGRADE.health())
        assertEquals(HealthState.SUSPENDED, HelmStatus.SUPERSEDED.health())
        assertEquals(HealthState.UNKNOWN, HelmStatus.OTHER.health())
        assertEquals(HelmStatus.entries.size, HelmStatus.entries.map { it.health() }.size)
    }

    /** Restored after the process died: the route is there before the cluster list has loaded. */
    @Test
    fun theClusterIsNamedByItsCodeOnceTheListIsThereAndNeverByItsId() = runTest(dispatcher) {
        val saved = harness.clusters.clusters.value
        harness.clusters.clusters.value = emptyMap()
        val viewModel = list()
        assertNull(viewModel.state.value.clusterLabel)
        harness.clusters.clusters.value = saved
        assertEquals("LAB", viewModel.state.value.clusterLabel)
    }
}
