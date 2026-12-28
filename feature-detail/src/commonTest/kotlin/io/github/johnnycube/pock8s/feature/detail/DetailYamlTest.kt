package io.github.johnnycube.pock8s.feature.detail

import io.github.johnnycube.pock8s.domain.action.StandardAction
import io.github.johnnycube.pock8s.domain.guard.Confirmation
import io.github.johnnycube.pock8s.domain.model.DetailTab
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.ObjectState
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.rbac.AccessQuery
import io.github.johnnycube.pock8s.feature.detail.DetailHarness.Companion.deployment
import io.github.johnnycube.pock8s.feature.detail.DetailHarness.Companion.deploymentDetail
import io.github.johnnycube.pock8s.feature.detail.DetailHarness.Companion.secret
import io.github.johnnycube.pock8s.feature.detail.edit.EditArgs
import io.github.johnnycube.pock8s.feature.detail.edit.EditCluster
import io.github.johnnycube.pock8s.feature.detail.edit.EditIntent
import io.github.johnnycube.pock8s.feature.detail.edit.EditStep
import io.github.johnnycube.pock8s.feature.detail.edit.EditViewModelTest.Companion.useCases
import io.github.johnnycube.pock8s.feature.detail.edit.TextEditor
import io.github.johnnycube.pock8s.ui.action.ActionEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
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
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/** The YAML tab follows the object: whoever changed it, with no more requests than an open tab needs. */
@OptIn(ExperimentalCoroutinesApi::class)
class DetailYamlTest {
    private val dispatcher = UnconfinedTestDispatcher()
    private val harness = DetailHarness()
    private val reads get() = harness.session.resources.yamlMasking.size

    @BeforeTest
    fun setUp() = Dispatchers.setMain(dispatcher)

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    private fun TestScope.shown(viewModel: DetailViewModel): Job = backgroundScope.launch(dispatcher) { viewModel.state.collect {} }

    private fun TestScope.detailOf(ref: ObjectRef = deployment, tab: DetailTab = DetailTab.YAML): DetailViewModel =
        harness.viewModel(ref, dispatcher, DetailArgs(harness.cluster, ref, tab)).also { shown(it) }

    private val DetailViewModel.text: String get() = assertIs<YamlTabState.Ready>(state.value.yaml).text

    private fun textAt(version: Int) = "kind: Deployment\nmetadata:\n  name: api\n  resourceVersion: \"$version\"\n"

    /** The server has the object at [version]: a read gives it, and the watch says so when [watched]. */
    private fun serve(version: Int, watched: Boolean = true, ref: ObjectRef = deployment) {
        harness.session.resources.yamls[ref] = Outcome.Success(textAt(version))
        if (watched) harness.obj(ref).value = ObjectState.Ready(deploymentDetail.copy(ref = ref, resourceVersion = version.toString()))
    }

    /** The reported case, with the real editor and detail on one cluster: the tab kept the text from before the save. */
    @Test
    fun aSaveInEditYamlShowsOnTheTabWhenTheUserComesBack() = runTest(dispatcher) {
        val server = EditCluster()
        val harness = DetailHarness(sessions = server.rig.sessions)
        val resources = harness.session.resources
        fun publish() {
            val now = server.server
            resources.yamls[server.ref] = Outcome.Success(EditCluster.text(now.version, now.replicas, now.image))
            harness.obj(server.ref).value =
                ObjectState.Ready(deploymentDetail.copy(ref = server.ref, resourceVersion = now.version.toString()))
        }
        publish()
        val detail = harness.viewModel(server.ref, dispatcher, DetailArgs(server.cluster, server.ref, DetailTab.YAML))
        val screen = shown(detail)
        assertTrue("replicas: 2" in detail.text)
        detail.onIntent(DetailIntent.Edit)
        // The editor covers the detail: nothing collects it.
        screen.cancel()
        advanceTimeBy(30.seconds)

        val editors = TextEditor.Companion.Factory()
        val scope = CoroutineScope(dispatcher)
        val args = EditArgs(server.cluster, server.ref)
        val edit = useCases(server.rig).viewModel(args, harness.navigator, editors = editors, computation = dispatcher, scope = scope)
        editors.last!!.replace("replicas: 2", "replicas: 3")
        edit.onIntent(EditIntent.Review)
        val review = assertIs<EditStep.Review>(edit.state.value.step)
        edit.onIntent(EditIntent.Confirm(Confirmation.DiffAccepted(review.preview.receipt)))
        assertIs<EditStep.Saved>(edit.state.value.step)
        publish()
        assertEquals(1, resources.yamlMasking.size, "a covered detail reads nothing")

        shown(detail)

        assertEquals(EditCluster.text(8, 3, "nginx:1.25"), detail.text)
        assertEquals(2, resources.yamlMasking.size)
        // The editor opened again starts from the saved object, whatever the tab showed.
        val again = useCases(server.rig).viewModel(args, harness.navigator, editors = editors, computation = dispatcher, scope = scope)
        assertIs<EditStep.Editing>(again.state.value.step)
        assertEquals(EditCluster.text(8, 3, "nginx:1.25"), editors.last!!.text)
        scope.cancel()
    }

    /** A standard action on the open tab, and a change by someone else: both come by the watch. */
    @Test
    fun aChangeOnTheOpenTabIsReadAtOnceAndTheTextStaysUntilThen() = runTest(dispatcher) {
        serve(42)
        val viewModel = detailOf()
        harness.session.writes.onSend = { if (harness.session.writes.sent.isNotEmpty()) serve(43) }
        viewModel.onIntent(DetailIntent.Act(StandardAction.RESTART))
        viewModel.onIntent(DetailIntent.Action(ActionEvent.OpenWindow))
        val yamls = mutableListOf<YamlTabState>()
        backgroundScope.launch(dispatcher) { viewModel.state.collect { yamls += it.yaml } }
        viewModel.onIntent(DetailIntent.Action(ActionEvent.Confirmed(Confirmation.Sheet(held = true))))

        assertEquals(textAt(43), viewModel.text)
        assertTrue(yamls.all { it is YamlTabState.Ready }, "no placeholder in between: $yamls")
    }

    @Test
    fun aChangeBehindAnotherTabIsReadWhenTheYamlTabOpens() = runTest(dispatcher) {
        serve(1)
        val viewModel = detailOf()
        viewModel.onIntent(DetailIntent.SelectTab(DetailTab.OVERVIEW))
        serve(2)
        serve(3)
        advanceTimeBy(60.seconds)
        assertEquals(1, reads, "nothing is read for a tab that is not open")

        viewModel.onIntent(DetailIntent.SelectTab(DetailTab.YAML))
        assertEquals(textAt(3), viewModel.text)
        assertEquals(2, reads)
        viewModel.onIntent(DetailIntent.SelectTab(DetailTab.OVERVIEW))
        viewModel.onIntent(DetailIntent.SelectTab(DetailTab.YAML))
        advanceTimeBy(60.seconds)
        assertEquals(2, reads, "an unchanged object is not read again")
    }

    /** An object that changes every second: one read at once, then one per interval, and the last change is not missed. */
    @Test
    fun anObjectThatKeepsChangingIsReadOncePerInterval() = runTest(dispatcher) {
        serve(100)
        val viewModel = detailOf()
        repeat(20) { second ->
            serve(101 + second)
            advanceTimeBy(1.seconds)
        }
        assertTrue(reads in 5..6, "the first read and one per 5 seconds, not $reads")

        advanceTimeBy(5.seconds + 1.milliseconds)
        assertEquals(textAt(120), viewModel.text)
        val settled = reads
        advanceTimeBy(60.seconds)
        assertEquals(settled, reads, "it ends with the changes")
    }

    /** The read may be ahead of the watch. The watch's older version is then no reason to read again, nor is its catching up. */
    @Test
    fun aTextNewerThanTheWatchIsNotReadAgain() = runTest(dispatcher) {
        serve(1)
        val viewModel = detailOf()
        serve(3, watched = false)
        harness.obj(deployment).value = ObjectState.Ready(deploymentDetail.copy(resourceVersion = "2"))
        assertEquals(textAt(3), viewModel.text)
        advanceTimeBy(60.seconds)
        serve(3)
        advanceTimeBy(60.seconds)
        assertEquals(2, reads)
    }

    /** The tab opened before the watch answered: the same version is not read twice, a newer one is. */
    @Test
    fun theFirstTextIsComparedByItsOwnVersion() = runTest(dispatcher) {
        serve(1, watched = false)
        val viewModel = detailOf()
        serve(1)
        advanceTimeBy(60.seconds)
        assertEquals(1, reads)
        serve(2)
        assertEquals(textAt(2), viewModel.text)
    }

    @Test
    fun aLostConnectionKeepsTheTextAndTheNextRoundReadsIt() = runTest(dispatcher) {
        serve(1)
        val viewModel = detailOf()
        serve(2)
        advanceTimeBy(6.seconds)
        serve(3, watched = false)
        harness.session.resources.yamls[deployment] = Outcome.Failure(KubeFailure.Timeout)
        harness.obj(deployment).value = ObjectState.Ready(deploymentDetail.copy(resourceVersion = "3"))
        assertEquals(textAt(2), viewModel.text)
        // While the watch is down as well, nothing is tried.
        harness.obj(deployment).value = ObjectState.Unreachable(null, harness.time.now(), KubeFailure.Timeout)
        advanceTimeBy(6.seconds)
        val before = reads
        advanceTimeBy(60.seconds)
        assertEquals(before, reads)

        serve(3)
        runCurrent()
        assertEquals(textAt(3), viewModel.text)
    }

    @Test
    fun aServerThatFailsForAMomentKeepsTheTextAndTheNextRoundReadsIt() = runTest(dispatcher) {
        serve(1)
        val viewModel = detailOf()
        serve(2)
        advanceTimeBy(6.seconds)
        harness.session.resources.yamls[deployment] = Outcome.Failure(KubeFailure.Server(SERVICE_UNAVAILABLE, null))
        harness.obj(deployment).value = ObjectState.Ready(deploymentDetail.copy(resourceVersion = "3"))
        advanceTimeBy(6.seconds)
        assertEquals(textAt(2), viewModel.text)

        serve(3)
        advanceTimeBy(6.seconds)
        assertEquals(textAt(3), viewModel.text)
    }

    @Test
    fun aDeletedObjectKeepsItsLastText() = runTest(dispatcher) {
        serve(1)
        val viewModel = detailOf()
        harness.session.resources.yamls.clear()
        // The last event before the deletion, then the deletion.
        harness.obj(deployment).value = ObjectState.Ready(deploymentDetail.copy(resourceVersion = "2"))
        advanceTimeBy(60.seconds)
        harness.obj(deployment).value = ObjectState.Deleted(deploymentDetail)
        advanceTimeBy(60.seconds)
        assertEquals(textAt(1), viewModel.text)
        assertEquals(2, reads)
    }

    /** A denial is said, once, with its Retry: not an old text as if it were the object's, and no repeated request. */
    @Test
    fun aDenialReplacesTheOldText() = runTest(dispatcher) {
        serve(1)
        val viewModel = detailOf()
        val denied = KubeFailure.Forbidden(AccessQuery("get", "apps", "deployments"), "shop")
        harness.session.resources.yamls[deployment] = Outcome.Failure(denied)
        harness.obj(deployment).value = ObjectState.Ready(deploymentDetail.copy(resourceVersion = "2"))
        assertIs<YamlTabState.Failed>(viewModel.state.value.yaml)
        advanceTimeBy(60.seconds)
        assertEquals(2, reads)

        serve(2)
        viewModel.onIntent(DetailIntent.ReloadYaml)
        assertEquals(textAt(2), viewModel.text)
    }

    /** A Secret is read again under the same masking as the first time, and no value is asked for. */
    @Test
    fun aSecretIsReadAgainMasked() = runTest(dispatcher) {
        serve(1, ref = secret)
        val viewModel = detailOf(secret)
        serve(2, ref = secret)
        assertEquals(textAt(2), viewModel.text)
        val masking = harness.session.resources.yamlMasking
        assertEquals(2, masking.size)
        assertEquals(1, masking.toSet().size)
        assertEquals(setOf("data", "stringData"), masking.last().maskedFields)
        assertTrue(harness.secretValues.reads.isEmpty() && harness.prompted.isEmpty())
    }
}

private const val SERVICE_UNAVAILABLE = 503
