package io.github.johnnycube.pock8s.feature.detail

import androidx.lifecycle.SavedStateHandle
import io.github.johnnycube.pock8s.domain.model.DetailTab
import io.github.johnnycube.pock8s.domain.model.FieldLookup
import io.github.johnnycube.pock8s.domain.model.FieldPath
import io.github.johnnycube.pock8s.domain.model.FieldPosition
import io.github.johnnycube.pock8s.domain.model.FieldStep
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.LabelSelector
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.ObjectState
import io.github.johnnycube.pock8s.domain.model.SchemaUnavailable
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.testing.SchemaFixtures
import io.github.johnnycube.pock8s.domain.testing.SchemaFixtures.path
import io.github.johnnycube.pock8s.feature.detail.DetailHarness.Companion.deployment
import io.github.johnnycube.pock8s.feature.detail.DetailHarness.Companion.deploymentDetail
import io.github.johnnycube.pock8s.feature.detail.DetailHarness.Companion.secret
import io.github.johnnycube.pock8s.feature.detail.DetailHarness.Companion.widget
import io.github.johnnycube.pock8s.navigation.Route
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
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
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** Field descriptions in the detail (backlog M3-5, the 0.2 part): asked for by the user, one field at a time. */
@OptIn(ExperimentalCoroutinesApi::class)
class DetailFieldTest {
    private val dispatcher = UnconfinedTestDispatcher()
    private val harness = DetailHarness()
    private val schema = harness.session.schema.also(SchemaFixtures::describe)
    private val replicas = path("spec.replicas")

    @BeforeTest
    fun setUp() = Dispatchers.setMain(dispatcher)

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    private fun TestScope.detailOf(ref: ObjectRef, savedState: SavedStateHandle = SavedStateHandle()): DetailViewModel {
        val viewModel = harness.viewModel(ref, dispatcher, savedState = savedState)
        backgroundScope.launch(dispatcher) { viewModel.state.collect {} }
        return viewModel
    }

    private fun DetailViewModel.described() =
        assertIs<FieldLookup.Described>(assertIs<FieldContent.Answered>(assertNotNull(state.value.field).content).lookup).description

    @Test
    fun openingADetailReadsNoSchema() = runTest(dispatcher) {
        val viewModel = detailOf(deployment)
        harness.obj(deployment).value = ObjectState.Ready(deploymentDetail)
        viewModel.onIntent(DetailIntent.SelectTab(DetailTab.YAML))
        viewModel.onIntent(DetailIntent.SelectTab(DetailTab.OVERVIEW))

        assertNotNull(viewModel.state.value.overview)
        assertNull(viewModel.state.value.field)
        assertEquals(emptyList(), schema.asked, "a schema is read when a description is asked for, not before")
    }

    /** Labels are tappable everywhere and filter (spec, "Lists and drill-down"): from a detail, the list of its kind. */
    @Test
    fun aLabelOpensTheListOfTheKindFilteredByIt() = runTest(dispatcher) {
        val viewModel = detailOf(deployment)
        harness.obj(deployment).value = ObjectState.Ready(deploymentDetail)

        viewModel.onIntent(DetailIntent.FilterByLabel("app.kubernetes.io/name", "api"))

        val list = Route.ResourceList(
            harness.cluster,
            GroupKind.DEPLOYMENT,
            NamespaceScope.Named(deployment.namespace!!),
            labelFilter = LabelSelector.of("app.kubernetes.io/name=api"),
        )
        assertEquals(listOf<Route>(list), harness.navigator.drilled)
        assertNull(viewModel.state.value.field)
    }

    @Test
    fun aFieldIsDescribedWhenTheUserAsks() = runTest(dispatcher) {
        val viewModel = detailOf(deployment)
        harness.obj(deployment).value = ObjectState.Ready(deploymentDetail)
        val download = CompletableDeferred<Unit>().also { schema.gate = it }

        viewModel.onIntent(DetailIntent.DescribeField(replicas))

        assertEquals(FieldSheet(replicas, FieldContent.Loading), viewModel.state.value.field, "the sheet is open while the schema loads")
        download.complete(Unit)
        val described = viewModel.described()
        assertEquals("integer", described.type)
        assertEquals("int32", described.format)
        assertEquals(listOf(GroupKind.DEPLOYMENT to replicas), schema.asked)
    }

    @Test
    fun anotherFieldReplacesTheOpenOneAndALateAnswerDoesNotComeBack() = runTest(dispatcher) {
        val viewModel = detailOf(deployment)
        val slow = CompletableDeferred<Unit>().also { schema.gate = it }
        viewModel.onIntent(DetailIntent.DescribeField(replicas))
        schema.gate = null

        viewModel.onIntent(DetailIntent.DescribeField(path("spec.selector")))
        slow.complete(Unit)

        assertEquals(path("spec.selector"), viewModel.state.value.field?.path)
        assertEquals("LabelSelector", viewModel.described().type)
    }

    @Test
    fun closingForgetsTheField() = runTest(dispatcher) {
        val saved = SavedStateHandle()
        val viewModel = detailOf(deployment, saved)
        viewModel.onIntent(DetailIntent.DescribeField(replicas))

        viewModel.onIntent(DetailIntent.CloseField)

        assertNull(viewModel.state.value.field)
        assertNull(detailOf(deployment, saved).state.value.field, "a closed description does not reopen after a restart")
    }

    /** Rotation keeps the ViewModel; process death keeps only the saved state, which names the field. */
    @Test
    fun theOpenDescriptionSurvivesProcessDeath() = runTest(dispatcher) {
        val saved = SavedStateHandle()
        val labels = FieldPath("metadata", "labels", "app.kubernetes.io/name")
        detailOf(deployment, saved).onIntent(DetailIntent.DescribeField(labels))

        val recreated = detailOf(deployment, saved)

        assertEquals(labels, recreated.state.value.field?.path, "a key with dots and a slash comes back as one step")
        assertEquals(FieldPosition.MAP_ENTRY, recreated.described().position)
        assertEquals(2, schema.asked.size, "the recreated screen asks again; nothing of the schema is in saved state")
    }

    @Test
    fun aHiddenValueIsDescribedAndStaysHidden() = runTest(dispatcher) {
        val viewModel = detailOf(secret)
        harness.obj(secret).value = ObjectState.Ready(Fixtures.secretDetail())

        viewModel.onIntent(DetailIntent.DescribeField(FieldPath("data", "password")))

        val described = viewModel.described()
        assertEquals("byte", described.format)
        assertEquals(FieldPosition.MAP_ENTRY, described.position)
        val state = viewModel.state.value
        assertIs<TreeValue.Hidden>(assertNotNull(state.overview).other.single { it.id == "data.password" }.value)
        assertFalse("aHVudGVyMg==" in state.toString(), "the description carries the field's path, never its value")
    }

    @Test
    fun aFieldTheSchemaDoesNotNameSaysSo() = runTest(dispatcher) {
        val viewModel = detailOf(deployment)

        viewModel.onIntent(DetailIntent.DescribeField(path("spec.madeUp.deeper")))

        assertEquals(
            FieldContent.Answered(FieldLookup.NotInSchema(SchemaFixtures.deployment, path("spec"), nearestKeepsUnknownFields = false)),
            viewModel.state.value.field?.content,
        )
    }

    @Test
    fun aClusterWithoutSchemasSaysWhyAndTheDetailStaysAsItIs() = runTest(dispatcher) {
        val viewModel = detailOf(widget)
        harness.obj(widget).value = ObjectState.Ready(Fixtures.widgetDetail())
        val before = viewModel.state.value

        listOf(
            SchemaUnavailable.NoOpenApiV3,
            SchemaUnavailable.Forbidden("/openapi/v3"),
            SchemaUnavailable.NotPublished(Fixtures.widgets.gvk),
        ).forEach { reason ->
            schema.unavailable = reason
            viewModel.onIntent(DetailIntent.DescribeField(path("spec.size")))
            val state = viewModel.state.value
            assertEquals(FieldContent.Answered(FieldLookup.Unavailable(reason)), state.field?.content)
            assertEquals(before, state.copy(field = null), "nothing else on the detail changes")
        }
    }

    @Test
    fun aFailedRequestCanBeRetried() = runTest(dispatcher) {
        val viewModel = detailOf(deployment)
        schema.failure = KubeFailure.Timeout
        viewModel.onIntent(DetailIntent.DescribeField(replicas))
        assertEquals(FieldSheet(replicas, FieldContent.Failed(KubeFailure.Timeout)), viewModel.state.value.field)

        schema.failure = null
        viewModel.onIntent(DetailIntent.RetryField)

        assertEquals(replicas, viewModel.described().path)
        // Without an open description there is nothing to retry.
        viewModel.onIntent(DetailIntent.CloseField)
        viewModel.onIntent(DetailIntent.RetryField)
        assertNull(viewModel.state.value.field)
        assertEquals(2, schema.asked.size)
    }

    @Test
    fun anotherTabClosesTheDescription() = runTest(dispatcher) {
        val viewModel = detailOf(deployment)
        viewModel.onIntent(DetailIntent.DescribeField(replicas))

        viewModel.onIntent(DetailIntent.SelectTab(DetailTab.EVENTS))

        assertNull(viewModel.state.value.field)
    }

    @Test
    fun aTreeLineKnowsItsPathFromTheLinesAboveIt() {
        val lines = FieldTree.lines(deploymentDetail.spec)
        fun pathOf(id: String) = FieldTree.path(lines, lines.single { it.id == id }).text

        assertEquals("replicas", pathOf("replicas"))
        assertEquals("selector.matchLabels.app", pathOf("selector.matchLabels.app"))
        assertEquals("selector.matchExpressions", pathOf("selector.matchExpressions"))
        assertEquals("selector.matchExpressions[]", pathOf("selector.matchExpressions.[0]"))
        assertEquals("selector.matchExpressions[].values[]", pathOf("selector.matchExpressions.[0].values.[0]"))
        assertEquals(
            listOf(FieldStep.Key("selector"), FieldStep.Key("matchExpressions"), FieldStep.Item, FieldStep.Key("operator")),
            FieldTree.path(lines, lines.single { it.id == "selector.matchExpressions.[0].operator" }).steps,
        )
    }

    /** A key is one step whatever it holds: the line's id joins keys with dots, the path does not split them again. */
    @Test
    fun aKeyWithDotsStaysOneStep() {
        val labels = Fixtures.fields("labels" to Fixtures.fields("app.kubernetes.io/name" to Fixtures.text("api")))
        val lines = FieldTree.lines(labels)

        assertEquals(FieldPath("labels", "app.kubernetes.io/name"), FieldTree.path(lines, lines.last()))
        assertEquals(FieldPath(), FieldTree.path(lines, TreeLine("gone", 0, "gone", TreeValue.Scalar("", ScalarKind.TEXT))))
    }
}
